package com.localmusic.importer;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;
import java.util.zip.*;

final class AlbumZip {
    private static final long MAX_ALBUM = 4L * 1024 * 1024 * 1024;
    private static final String STAGING = "MagicSquid-import-";
    private static final Map<String, Boolean> AUDIO_CHECKS = new LinkedHashMap<String, Boolean>(80, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > 128;
        }
    };

    static boolean staging(String name) {
        return name.startsWith(STAGING) && name.endsWith(".part");
    }

    private static String key(AudioFolders.Item zip, Uri target) {
        return zip.uri + "\n" + target;
    }

    static boolean imported(Context context, AudioFolders.Item zip, Uri target, String version) {
        return version.equals(context.getSharedPreferences("album_zip_imports", 0).getString(key(zip, target), null));
    }

    static boolean hasSupportedAudio(Context context, AudioFolders.Item source, String version) {
        String cacheKey = source.uri + "\n" + version;
        if (!version.startsWith("?:")) {
            synchronized (AUDIO_CHECKS) {
                Boolean cached = AUDIO_CHECKS.get(cacheKey);
                if (cached != null) return cached;
            }
        }
        boolean supported = inspect(context, source);
        if (!version.startsWith("?:")) {
            synchronized (AUDIO_CHECKS) { AUDIO_CHECKS.put(cacheKey, supported); }
        }
        return supported;
    }

    private static boolean inspect(Context context, AudioFolders.Item source) {
        File cache = null;
        try {
            File file;
            if ("file".equals(source.uri.getScheme())) {
                file = new File(source.uri.getPath()).getCanonicalFile();
            } else {
                cache = File.createTempFile("album-check-", ".zip", context.getCacheDir());
                try (InputStream in = context.getContentResolver().openInputStream(source.uri);
                     OutputStream out = new FileOutputStream(cache)) {
                    if (in == null) return false;
                    Network.copy(in, out, MAX_ALBUM);
                }
                file = cache;
            }
            if (!file.isFile() || file.length() <= 0 || file.length() > MAX_ALBUM) return false;
            try (ZipFile zip = new ZipFile(file)) {
                tracks(zip);
                return true;
            }
        } catch (IOException invalidOrUnreadable) {
            return false;
        } finally {
            if (cache != null) cache.delete();
        }
    }

    static Uri unpack(Context context, AudioFolders.Item source, Uri target, String version) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        if (imported(context, source, target, version)) return null;
        File cache = null;
        Uri stage = null;
        try {
            File file;
            if ("file".equals(source.uri.getScheme())) {
                file = new File(source.uri.getPath()).getCanonicalFile();
                if (!file.getPath().startsWith(AudioFolders.publicDownloads().getCanonicalPath() + File.separator))
                    throw new IOException("ZIP 已移出下载目录");
            } else {
                cache = File.createTempFile("album-", ".zip", context.getCacheDir());
                try (InputStream in = resolver.openInputStream(source.uri); OutputStream out = new FileOutputStream(cache)) {
                    if (in == null) throw new IOException("无法打开 ZIP");
                    Network.copy(in, out, MAX_ALBUM);
                }
                file = cache;
            }
            if (file.length() > MAX_ALBUM) throw new IOException("ZIP 超过 4 GiB");
            try (ZipFile zip = new ZipFile(file)) {
                List<ZipEntry> tracks = tracks(zip);
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(target, AudioFolders.directoryId(target));
                stage = DocumentsContract.createDocument(resolver, parent, Document.MIME_TYPE_DIR,
                        STAGING + UUID.randomUUID() + ".part");
                if (stage == null) throw new IOException("无法创建专辑目录");
                Map<String, Uri> dirs = new HashMap<>();
                for (ZipEntry entry : tracks) {
                    LocalLibrary.checkInterrupted();
                    String[] parts = entry.getName().split("/");
                    Uri folder = stage;
                    String path = "";
                    for (int i = 0; i < parts.length - 1; i++) {
                        path += "/" + parts[i];
                        Uri child = dirs.get(path);
                        if (child == null) {
                            child = AudioFolders.ensureDirectory(resolver, folder, parts[i]);
                            dirs.put(path, child);
                        }
                        folder = child;
                    }
                    String name = parts[parts.length - 1];
                    AudioFolders.Item track = new AudioFolders.Item(null, name, entry.getName());
                    try (CheckedInputStream in = new CheckedInputStream(zip.getInputStream(entry), new CRC32())) {
                        if (track.supported()) AudioFolders.saveTrack(resolver, in, folder, track, entry.getSize());
                        else AudioFolders.write(resolver, in, folder, null, name, "application/octet-stream", entry.getSize());
                        if (in.getChecksum().getValue() != entry.getCrc()) throw new IOException("曲目校验失败：" + name);
                    }
                }
                LocalLibrary.checkInterrupted();
                if (!version.equals(AudioFolders.fingerprint(resolver, source))) throw new IOException("ZIP 仍在写入，请稍后重试");
                String album = source.name.substring(0, source.name.length() - 4).trim();
                Uri published = DocumentsContract.renameDocument(resolver, stage, album.isEmpty() ? "音乐专辑" : album);
                if (published == null) throw new IOException("无法保存专辑目录");
                stage = null;
                context.getSharedPreferences("album_zip_imports", 0).edit().putString(key(source, target), version).apply();
                return published;
            } catch (ZipException invalid) {
                throw new IOException("无法解压，请检查 ZIP 是否完整或加密", invalid);
            }
        } finally {
            if (cache != null) cache.delete();
            if (stage != null) {
                try { DocumentsContract.deleteDocument(resolver, stage); }
                catch (IOException | RuntimeException ignored) {}
            }
        }
    }

    private static List<ZipEntry> tracks(ZipFile zip) throws IOException {
        if (zip.size() > 10000) throw new IOException("ZIP 中的文件过多");
        List<ZipEntry> result = new ArrayList<>();
        long bytes = 0;
        int audioCount = 0;
        Enumeration<? extends ZipEntry> entries = zip.entries();
        while (entries.hasMoreElements()) {
            LocalLibrary.checkInterrupted();
            ZipEntry entry = entries.nextElement();
            if (entry.isDirectory()) continue;
            String path = entry.getName();
            String[] parts = path.split("/", -1);
            String name = parts[parts.length - 1];
            boolean audio = new AudioFolders.Item(null, name, path).supported();
            boolean lrc = name.toLowerCase(Locale.ROOT).endsWith(".lrc");
            if (!audio && !lrc && !Arrays.asList(AlbumAssets.COVERS).contains(name.toLowerCase(Locale.ROOT))) continue;
            if (!audio && (entry.getSize() <= 0 || entry.getSize() >
                    (lrc ? AlbumAssets.MAX_LRC : TagEdit.MAX_COVER_BYTES))) continue;
            boolean hidden = false;
            if (parts.length > 32 || path.contains("\\") || path.indexOf(':') >= 0)
                throw new IOException("ZIP 中的曲目路径无效");
            for (String part : parts) {
                if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf('\0') >= 0)
                    throw new IOException("ZIP 中的曲目路径无效");
                hidden |= part.startsWith(".") || part.equals("__MACOSX");
            }
            if (hidden) continue;
            long size = entry.getSize();
            if (size <= 0 || size > AudioFolders.MAX_FILE || (bytes += size) > MAX_ALBUM)
                throw new IOException("专辑曲目为空或超出大小限制");
            result.add(entry);
            if (audio) audioCount++;
        }
        if (audioCount == 0) throw new IOException("ZIP 中没有 FLAC、MP3 或 M4A 曲目");
        return result;
    }
}
