package com.localmusic.importer;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

final class AudioFolders {
    static final long MAX_FILE = Network.MAX_AUDIO + 16 * 1024 * 1024;

    static final class Item {
        final Uri uri;
        final String name, relativeName, extension, parentId;
        List<String> coverParents = java.util.Collections.emptyList();
        Item(Uri uri, String name, String relativeName) {
            this(uri, name, relativeName, null);
        }
        Item(Uri uri, String name, String relativeName, String parentId) {
            this.uri = uri;
            this.name = name;
            this.relativeName = relativeName;
            this.parentId = parentId;
            int dot = name.lastIndexOf('.');
            extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        }

        boolean supported() {
            return mime(extension) != null;
        }
    }

    private static final class Directory {
        final String id, prefix;
        List<String> ancestors = java.util.Collections.emptyList();
        Directory(String id, String prefix) { this.id = id; this.prefix = prefix; }
    }

    static String directoryId(Uri directory) {
        return directory.getPathSegments().size() == 2 ? DocumentsContract.getTreeDocumentId(directory)
                : DocumentsContract.getDocumentId(directory);
    }

    static boolean sameGrant(Uri first, Uri second) {
        return first != null && second != null && first.getAuthority().equals(second.getAuthority())
                && DocumentsContract.getTreeDocumentId(first).equals(DocumentsContract.getTreeDocumentId(second));
    }

    static boolean same(Uri first, Uri second) {
        return first != null && second != null && first.getAuthority().equals(second.getAuthority())
                && directoryId(first).equals(directoryId(second));
    }

    static Uri ensureDirectory(ContentResolver resolver, Uri tree, String name) throws IOException {
        String root = directoryId(tree);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, root);
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
        try (Cursor rows = resolver.query(children, columns, null, null, null)) {
            if (rows == null) throw new IOException("无法读取所选文件夹");
            while (rows.moveToNext()) {
                if (!name.equals(rows.getString(1))) continue;
                if (!Document.MIME_TYPE_DIR.equals(rows.getString(2))) throw new IOException("已有同名文件：" + name);
                return DocumentsContract.buildDocumentUriUsingTree(tree, rows.getString(0));
            }
        }
        Uri created = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, root),
                Document.MIME_TYPE_DIR, name);
        if (created == null) throw new IOException("无法创建文件夹：" + name);
        return created;
    }

    static String label(Uri tree) {
        if (tree == null) return "未选择";
        String id = directoryId(tree);
        if (id.startsWith("primary:")) return id.substring("primary:".length());
        String path = id.substring(id.indexOf(':') + 1);
        return path.isEmpty() ? id : path;
    }

    static List<Item> scan(ContentResolver resolver, Uri tree, Uri... outputs) throws IOException {
        return scan(resolver, tree, false, false, outputs);
    }

    static List<Item> scanPending(ContentResolver resolver, Uri tree, Uri... outputs) throws IOException {
        return scan(resolver, tree, false, true, outputs);
    }

    static List<Item> scanDownloads(ContentResolver resolver, Uri tree, boolean includeZip, Uri... outputs) throws IOException {
        return tree == null ? scanPublicDownloads(includeZip, outputs) : scan(resolver, tree, includeZip, false, outputs);
    }

    private static List<Item> scan(ContentResolver resolver, Uri tree, boolean includeZip, boolean pruneEmpty, Uri... outputs) throws IOException {
        ArrayDeque<Directory> pending = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        Set<String> excluded = new HashSet<>();
        for (Uri output : outputs) {
            if (output != null && tree.getAuthority().equals(output.getAuthority())) {
                excluded.add(directoryId(output));
            }
        }
        pending.add(new Directory(directoryId(tree), ""));
        List<Item> found = new ArrayList<>();
        List<Directory> directories = new ArrayList<>();
        while (!pending.isEmpty()) {
            LocalLibrary.checkInterrupted();
            Directory dir = pending.removeFirst();
            if (excluded.contains(dir.id) || !visited.add(dir.id)) continue;
            Uri uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir.id);
            String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
            try (Cursor cursor = resolver.query(uri, columns, null, null, null)) {
                if (cursor == null) throw new IOException("无法读取扫描目录，请重新选择文件夹");
                if (pruneEmpty && !dir.prefix.isEmpty()) directories.add(dir);
                while (cursor.moveToNext()) {
                    LocalLibrary.checkInterrupted();
                    String id = cursor.getString(0), name = cursor.getString(1), type = cursor.getString(2);
                    if (id == null || name == null || name.startsWith(".")) continue;
                    if (Document.MIME_TYPE_DIR.equals(type)) {
                        if (AlbumZip.staging(name)) continue;
                        Directory child = new Directory(id, dir.prefix + name + "/");
                        child.ancestors = new ArrayList<>();
                        if (!dir.prefix.isEmpty() || !DocumentsContract.getTreeDocumentId(tree).equals(directoryId(tree)))
                            child.ancestors.add(dir.id);
                        child.ancestors.addAll(dir.ancestors);
                        pending.add(child);
                    } else {
                        Item item = new Item(DocumentsContract.buildDocumentUriUsingTree(tree, id),
                                name, dir.prefix + name, dir.id);
                        item.coverParents = dir.ancestors;
                        if (item.supported() || includeZip && item.extension.equals("zip")) found.add(item);
                    }
                }
            }
        }
        if (pruneEmpty && !directories.isEmpty()) {
            directories.sort((a, b) -> Integer.compare(b.prefix.length(), a.prefix.length()));
            for (Directory dir : directories) {
                LocalLibrary.checkInterrupted();
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dir.id);
                try (Cursor cursor = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
                    if (cursor == null || cursor.getCount() != 0) continue;
                    android.os.Bundle extras = cursor.getExtras();
                    if (extras != null && (extras.getBoolean(DocumentsContract.EXTRA_LOADING)
                            || extras.getString(DocumentsContract.EXTRA_ERROR) != null)) continue;
                    DocumentsContract.deleteDocument(resolver,
                            DocumentsContract.buildDocumentUriUsingTree(tree, dir.id));
                } catch (RuntimeException | IOException ignored) {
                    // Providers may deny deleting otherwise empty directories.
                }
            }
        }
        found.sort(Comparator.comparing(item -> item.relativeName, String.CASE_INSENSITIVE_ORDER));
        return found;
    }

    private static final String EXTERNAL_DOCUMENTS = "com.android.externalstorage.documents";

    static File publicDownloads() {
        return Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
    }

    private static File primaryFolder(Uri tree) throws IOException {
        if (tree == null || !EXTERNAL_DOCUMENTS.equals(tree.getAuthority())) return null;
        String id = directoryId(tree);
        if (!id.startsWith("primary:")) return null;
        return new File(Environment.getExternalStorageDirectory(), id.substring("primary:".length()))
                .getCanonicalFile();
    }

    static boolean sameDownloadFolder(Uri source, Uri destination) throws IOException {
        return source != null ? same(source, destination)
                : publicDownloads().getCanonicalFile().equals(primaryFolder(destination));
    }

    static boolean sameDownloadFolderUnchecked(Uri source, Uri destination) {
        try {
            return sameDownloadFolder(source, destination);
        } catch (IOException invalid) {
            return false;
        }
    }

    private static List<Item> scanPublicDownloads(boolean includeZip, Uri... outputs) throws IOException {
        File root = publicDownloads().getCanonicalFile();
        Set<File> excluded = new HashSet<>();
        for (Uri output : outputs) excluded.add(primaryFolder(output));
        List<Item> found = new ArrayList<>();
        if (!root.exists() || excluded.contains(root)) return found;
        ArrayDeque<File> pending = new ArrayDeque<>();
        pending.add(root);
        String prefix = root.getPath() + File.separator;
        while (!pending.isEmpty()) {
            LocalLibrary.checkInterrupted();
            File directory = pending.removeFirst();
            File[] children = directory.listFiles();
            if (children == null) {
                if (directory.equals(root)) throw new IOException("无法读取本机下载目录，请检查文件访问权限");
                continue;
            }
            for (File child : children) {
                LocalLibrary.checkInterrupted();
                if (child.getName().startsWith(".") || !child.equals(child.getCanonicalFile())
                        || excluded.contains(child)) continue;
                if (child.isDirectory()) {
                    if (!AlbumZip.staging(child.getName())) pending.add(child);
                }
                else if (child.isFile() && child.length() > 0) {
                    Item item = new Item(Uri.fromFile(child), child.getName(), child.getPath().substring(prefix.length()));
                    if (item.supported() || includeZip && item.extension.equals("zip")) found.add(item);
                }
            }
        }
        found.sort(Comparator.comparing(item -> item.relativeName, String.CASE_INSENSITIVE_ORDER));
        return found;
    }

    static final class DownloadMove {
        final Uri destination;
        final boolean removed;

        DownloadMove(Uri destination, boolean removed) {
            this.destination = destination;
            this.removed = removed;
        }
    }

    static String fingerprint(ContentResolver resolver, Item item) throws IOException {
        if (ContentResolver.SCHEME_FILE.equals(item.uri.getScheme())) {
            File file = new File(item.uri.getPath());
            if (!file.isFile() || file.length() <= 0) throw new IOException("音频尚未下载完成");
            return file.length() + ":" + file.lastModified();
        }
        String[] columns = {Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
        try (Cursor cursor = resolver.query(item.uri, columns, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("找不到音频文件");
            if (!cursor.isNull(0) && cursor.getLong(0) == 0) throw new IOException("音频文件为空");
            return (cursor.isNull(0) ? "?" : cursor.getLong(0)) + ":"
                    + (cursor.isNull(1) ? "?" : cursor.getLong(1));
        }
    }

    static DownloadMove moveDownload(ContentResolver resolver, Item source, Uri target) throws IOException {
        return moveDownload(resolver, source, target, source.name);
    }

    static DownloadMove archiveOriginal(ContentResolver resolver, Item source, Uri archive, Uri library) throws IOException {
        String name = source.name;
        if (same(archive, library)) {
            int dot = name.lastIndexOf('.');
            name = name.substring(0, dot) + "（原始）" + name.substring(dot);
        }
        return moveDownload(resolver, source, archive, name);
    }

    private static DownloadMove moveDownload(ContentResolver resolver, Item source, Uri target, String name) throws IOException {
        File file = null;
        if (ContentResolver.SCHEME_FILE.equals(source.uri.getScheme())) {
            file = new File(source.uri.getPath());
            File root = publicDownloads().getCanonicalFile();
            if (!file.equals(file.getCanonicalFile()) || !file.getPath().startsWith(root.getPath() + File.separator)
                    || !file.isFile()) throw new IOException("下载文件已变动，请重新扫描");
            if (file.getParentFile().equals(primaryFolder(target))) throw new IOException("该文件已在入库目录");
        } else if (target.getAuthority().equals(source.uri.getAuthority())
                && directoryId(target).equals(source.parentId)) {
            throw new IOException("该文件已在入库目录");
        }
        String before = fingerprint(resolver, source);
        java.security.MessageDigest originalHash = sha256();
        Uri saved;
        try (InputStream in = file == null ? resolver.openInputStream(source.uri) : new FileInputStream(file)) {
            if (in == null) throw new IOException("无法读取下载文件");
            saved = copyVerified(resolver, new java.security.DigestInputStream(in, originalHash),
                    target, name, mime(source.extension), before.split(":", 2)[0]);
        }
        try {
            try (InputStream current = file == null ? resolver.openInputStream(source.uri) : new FileInputStream(file)) {
                if (!java.security.MessageDigest.isEqual(originalHash.digest(), digest(current))
                        || !before.equals(fingerprint(resolver, source))) throw new IOException("原文件仍在写入");
            }
        } catch (IOException | RuntimeException changed) {
            throw new IOException("来源已变更或暂时无法核实，已保留目标副本，请检查两个目录", changed);
        }
        boolean removed = false;
        try {
            removed = file != null ? file.delete() : DocumentsContract.deleteDocument(resolver, source.uri);
        } catch (IOException | RuntimeException ignored) {
            // The destination is complete even when the provider declines deletion.
        }
        return new DownloadMove(saved, removed);
    }

    static boolean exists(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            return cursor != null && cursor.moveToFirst();
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    static boolean deletePendingAudio(ContentResolver resolver, Uri tree, Item item) throws IOException {
        if (item.parentId == null || !item.supported() || !DocumentsContract.isTreeUri(item.uri)
                || !sameGrant(tree, item.uri) || directoryId(tree).equals(DocumentsContract.getDocumentId(item.uri))) {
            throw new IOException("文件位置已变更，请重新扫描");
        }
        if (!directoryId(tree).equals(DocumentsContract.getTreeDocumentId(tree))
                && !directoryId(tree).equals(item.parentId) && !DocumentsContract.isChildDocument(resolver, tree, item.uri))
            throw new IOException("文件不在临时目录内");
        String[] columns = {Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE};
        try (Cursor row = resolver.query(item.uri, columns, null, null, null)) {
            if (row == null) throw new IOException("无法核对音频文件");
            if (!row.moveToFirst()) {
                if (missingOutputCopy(resolver, item.uri, item.parentId)) return false;
                throw new IOException("无法核对音频文件");
            }
            if (!item.name.equals(row.getString(0)) || row.isNull(1) || Document.MIME_TYPE_DIR.equals(row.getString(1))) {
                throw new IOException("文件已变更，请重新扫描");
            }
        }
        if (!DocumentsContract.deleteDocument(resolver, item.uri)) throw new IOException("文件夹未允许删除此音频");
        return true;
    }

    static Item fromUri(ContentResolver resolver, Uri uri) throws IOException {
        return fromUri(resolver, uri, null);
    }

    static Item fromUri(ContentResolver resolver, Uri uri, String parentId) throws IOException {
        if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) throw new IOException("该文件无法读取");
        String name;
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor == null || !cursor.moveToFirst()) throw new IOException("无法读取音频文件信息");
            name = cursor.getString(0);
        }
        if (name == null || name.isEmpty()) throw new IOException("无法读取音频文件名");
        Item item = new Item(uri, name, name, parentId);
        if (!item.supported()) throw new IOException("不支持此音频格式");
        return item;
    }

    static boolean missingOutputCopy(ContentResolver resolver, Uri output, String parentId) throws IOException {
        if (!DocumentsContract.isTreeUri(output)) return false;
        String id = DocumentsContract.getDocumentId(output);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(output,
                parentId == null ? DocumentsContract.getTreeDocumentId(output) : parentId);
        return missingChildren(resolver, children, java.util.Collections.singleton(id)).contains(id);
    }

    static boolean receiptExists(ContentResolver resolver, Uri output, String parentId) throws IOException {
        if (exists(resolver, output)) return true;
        if (missingOutputCopy(resolver, output, parentId)) return false;
        throw new IOException("暂时无法核实已入库副本，请恢复目录访问后重试");
    }

    static Set<Uri> missingDocuments(ContentResolver resolver, Map<Uri, String> parents) {
        Map<Uri, Map<String, Uri>> directories = new HashMap<>();
        for (Uri uri : parents.keySet()) {
            if (!DocumentsContract.isTreeUri(uri)) continue;
            try {
                String parent = parents.get(uri);
                Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(uri,
                        parent == null ? DocumentsContract.getTreeDocumentId(uri) : parent);
                directories.computeIfAbsent(children, ignored -> new HashMap<>())
                        .put(DocumentsContract.getDocumentId(uri), uri);
            } catch (IllegalArgumentException invalid) { /* Keep records whose location cannot be verified. */ }
        }
        Set<Uri> missing = new HashSet<>();
        for (Map.Entry<Uri, Map<String, Uri>> directory : directories.entrySet()) {
            if (Thread.currentThread().isInterrupted()) break;
            try {
                for (String id : missingChildren(resolver, directory.getKey(), directory.getValue().keySet()))
                    missing.add(directory.getValue().get(id));
            } catch (IOException | RuntimeException unavailable) { /* A failed listing cannot confirm deletion. */ }
        }
        return missing;
    }

    static Set<String> missingChildren(ContentResolver resolver, Uri children, Set<String> candidates) throws IOException {
        Set<String> missing = new HashSet<>(candidates);
        try (Cursor rows = resolver.query(children, new String[]{Document.COLUMN_DOCUMENT_ID}, null, null, null)) {
            if (rows == null || rows.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)
                    || rows.getExtras().getString(DocumentsContract.EXTRA_ERROR) != null) return java.util.Collections.emptySet();
            while (rows.moveToNext()) {
                LocalLibrary.checkInterrupted();
                if (rows.isNull(0)) return java.util.Collections.emptySet();
                missing.remove(rows.getString(0));
                if (missing.isEmpty()) break;
            }
            return missing;
        } catch (IllegalArgumentException unavailable) {
            throw new IOException("暂时无法读取歌曲库，请重新选择目录后重试", unavailable);
        }
    }

    static Uri saveVerified(ContentResolver resolver, File audio, Uri tree, String name, String extension) throws Exception {
        try (InputStream input = new FileInputStream(audio)) {
            return copyVerified(resolver, input, tree, name, "lrc".equals(extension) ? "application/octet-stream" : mime(extension),
                    String.valueOf(audio.length()));
        }
    }

    private static Uri copyVerified(ContentResolver resolver, InputStream input, Uri tree, String name, String type,
                                    String sourceSize) throws IOException {
        java.security.MessageDigest hash = sha256();
        Uri result = write(resolver, new java.security.DigestInputStream(input, hash), tree, name, type);
        byte[] expected = hash.digest();
        try (InputStream in = resolver.openInputStream(result)) {
            if (in == null) throw new IOException("无法校验写出的音频");
            byte[] buffer = new byte[64 * 1024];
            int read;
            long size = 0;
            while ((read = in.read(buffer)) != -1) {
                LocalLibrary.checkInterrupted();
                size += read;
                hash.update(buffer, 0, read);
            }
            if (!java.security.MessageDigest.isEqual(expected, hash.digest())
                    || !"?".equals(sourceSize) && !String.valueOf(size).equals(sourceSize))
                throw new IOException("目标文件校验失败，已保留来源文件");
            return result;
        } catch (IOException | RuntimeException failure) {
            try { DocumentsContract.deleteDocument(resolver, result); }
            catch (IOException | RuntimeException ignored) {}
            throw failure;
        }
    }

    static void replaceVerified(Context context, Uri uri, File original, File edited, String name) throws Exception {
        ContentResolver resolver = context.getContentResolver();
        byte[] before;
        try (InputStream in = new FileInputStream(original)) { before = digest(in); }
        try (InputStream in = resolver.openInputStream(uri)) {
            if (!java.util.Arrays.equals(before, digest(in))) throw new IOException("文件已变更，请重新打开编辑");
        }
        LocalLibrary.checkInterrupted();
        File backup = RecoveryCopies.retain(context, original, name);
        try {
            overwrite(resolver, uri, edited);
            try (InputStream local = new FileInputStream(edited); InputStream stored = resolver.openInputStream(uri)) {
                if (!java.util.Arrays.equals(digest(local), digest(stored))) throw new IOException("写入校验失败");
            }
        } catch (Exception failed) {
            boolean interrupted = Thread.interrupted();
            try {
                overwrite(resolver, uri, backup);
                try (InputStream stored = resolver.openInputStream(uri)) {
                    if (!java.util.Arrays.equals(before, digest(stored))) throw new IOException("原文件恢复校验失败");
                }
            } catch (Exception recovery) {
                throw new IOException("自动恢复未能验证，请到「设置 → 恢复备份」导出原文件", recovery);
            } finally {
                if (interrupted) Thread.currentThread().interrupt();
            }
            backup.delete();
            throw failed;
        }
        backup.delete();
    }

    private static void overwrite(ContentResolver resolver, Uri uri, File source) throws IOException {
        try (InputStream in = new FileInputStream(source); OutputStream out = resolver.openOutputStream(uri, "rwt")) {
            if (out == null) throw new IOException("文件无法写入");
            Network.copy(in, out, MAX_FILE);
        }
    }

    private static java.security.MessageDigest sha256() {
        try { return java.security.MessageDigest.getInstance("SHA-256"); }
        catch (java.security.NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static byte[] digest(InputStream in) throws IOException {
        if (in == null) throw new IOException("文件无法读取");
        java.security.MessageDigest sha = sha256();
        byte[] buf = new byte[65536];
        int count;
        while ((count = in.read(buf)) != -1) {
            LocalLibrary.checkInterrupted();
            sha.update(buf, 0, count);
        }
        return sha.digest();
    }

    static Uri save(ContentResolver resolver, InputStream input, Uri tree, String name, String extension) throws IOException {
        return write(resolver, input, tree, name, mime(extension));
    }

    static Uri saveTrack(ContentResolver resolver, InputStream input, Uri tree, Item track, long size) throws IOException {
        return write(resolver, input, tree, null, track.name, mime(track.extension), size);
    }

    static boolean writeLyrics(ContentResolver resolver, Uri tree, String parentId, String audioName, String lyrics)
            throws IOException {
        if (lyricsExists(resolver, tree, parentId, audioName)) return false;
        try (InputStream input = new ByteArrayInputStream((lyrics + "\n").getBytes(StandardCharsets.UTF_8))) {
            write(resolver, input, tree, parentId, lyricsName(audioName), "application/octet-stream");
        }
        return true;
    }

    static boolean lyricsExists(ContentResolver resolver, Uri tree, String parentId, String audioName) throws IOException {
        return lyricsUri(resolver, tree, parentId, audioName) != null;
    }

    static Uri lyricsUri(ContentResolver resolver, Uri tree, String parentId, String audioName) throws IOException {
        return sibling(resolver, tree, parentId, lyricsName(audioName));
    }

    static Uri sibling(ContentResolver resolver, Uri tree, String parentId, String... names) throws IOException {
        String directory = parentId == null ? directoryId(tree) : parentId;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory);
        try (Cursor cursor = resolver.query(children, new String[]{Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_DOCUMENT_ID},
                null, null, null)) {
            if (cursor == null || cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)
                    || cursor.getExtras().getString(DocumentsContract.EXTRA_ERROR) != null)
                throw new IOException("暂时无法完整读取保存目录");
            for (String name : names) {
                cursor.moveToPosition(-1);
                while (cursor.moveToNext()) {
                    if (!name.equalsIgnoreCase(cursor.getString(0))) continue;
                    if (Document.MIME_TYPE_DIR.equals(cursor.getString(1))) throw new IOException("存在同名文件夹 " + name);
                    return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(2));
                }
            }
        }
        return null;
    }

    private static String lyricsName(String audioName) {
        return audioName.substring(0, audioName.lastIndexOf('.')) + ".lrc";
    }

    private static Uri write(ContentResolver resolver, InputStream input, Uri tree, String name, String mimeType)
            throws IOException {
        return write(resolver, input, tree, null, name, mimeType);
    }

    private static Uri write(ContentResolver resolver, InputStream input, Uri tree, String parentId, String name, String mimeType)
            throws IOException {
        return write(resolver, input, tree, parentId, name, mimeType, MAX_FILE);
    }

    static Uri write(ContentResolver resolver, InputStream input, Uri tree, String parentId, String name, String mimeType,
                             long limit) throws IOException {
        LocalLibrary.checkInterrupted();
        Uri folder = DocumentsContract.buildDocumentUriUsingTree(tree,
                parentId == null ? directoryId(tree) : parentId);
        Uri target = DocumentsContract.createDocument(resolver, folder, mimeType, name);
        if (target == null) throw new IOException("无法在所选目录创建文件");
        boolean completed = false;
        try {
            try (OutputStream out = resolver.openOutputStream(target)) {
                if (out == null) throw new IOException("所选目录无法写入，请重新授权");
                Network.copy(input, out, limit);
            }
            LocalLibrary.checkInterrupted();
            completed = true;
            return target;
        } finally {
            if (!completed) {
                try { DocumentsContract.deleteDocument(resolver, target); }
                catch (IOException | RuntimeException ignored) {}
            }
        }
    }

    private static String mime(String extension) {
        switch (extension) {
            case "flac": return "audio/flac";
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            default: return null;
        }
    }

    private AudioFolders() {}
}
