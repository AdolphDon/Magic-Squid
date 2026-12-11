package com.localmusic.importer;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Base64;
import java.io.*;
import java.nio.file.Files;
import java.util.UUID;
import org.json.JSONObject;

final class TagUndo {
    private final Context context;
    private final File dir;
    private final JSONObject data;
    private boolean committed;

    private TagUndo(Context c, File dir, JSONObject data) {
        context = c; this.dir = dir; this.data = data;
    }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("recent_overwrite", 0); }
    static String name(Context c) { return prefs(c).getString("name", ""); }
    static boolean usesGrant(Context c, Uri tree) {
        String data = prefs(c).getString("data",null);
        if (data == null) return false;
        try {
            Uri uri = Uri.parse(new JSONObject(data).getString("uri"));
            return DocumentsContract.isTreeUri(uri) && AudioFolders.sameGrant(tree,uri);
        } catch (org.json.JSONException | IllegalArgumentException invalid) { return false; }
    }

    static TagUndo prepare(Context c, AudioFolders.Item item, File before, File after) throws Exception {
        File dir = new File(c.getDir("tag_undo", 0), UUID.randomUUID().toString());
        if (!dir.mkdir()) throw new IOException("无法创建撤销备份");
        TagUndo undo = new TagUndo(c, dir, new JSONObject());
        try {
            Files.copy(before.toPath(), new File(dir,"audio").toPath());
            undo.data.put("uri",item.uri.toString()).put("name",item.name).put("after",hash(after));
            return undo;
        } catch (Exception failed) { undo.discard(); throw failed; }
    }

    void beforeLyrics(Uri existing) throws Exception {
        if (existing != null) snapshot(existing, new File(dir,"lyrics"), 10 * 1024 * 1024);
    }

    void changedLyrics(Uri uri, String text, String parent) throws Exception {
        byte[] bytes = (text + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        try (InputStream in = new ByteArrayInputStream(bytes)) {
            data.put("lrc", uri.toString()).put("lrcAfter", hash(in)).put("parent", parent);
        }
    }

    void commit() throws Exception {
        SharedPreferences store = prefs(context);
        String previous = store.getString("dir", "");
        if (!store.edit().putString("dir",dir.getName()).putString("data",data.toString())
                .putString("name",data.getString("name")).commit()) throw new IOException("无法记录撤销信息");
        committed = true;
        if (!previous.isEmpty()) clean(new File(dir.getParentFile(),previous));
    }

    void discard() { if (!committed) clean(dir); }
    private static void clean(File dir) {
        for (String name : new String[]{"audio","lyrics","current","current-lrc"}) new File(dir,name).delete();
        dir.delete();
    }
    private static String hash(InputStream in) throws Exception {
        return Base64.encodeToString(AudioFolders.digest(in), Base64.NO_WRAP);
    }
    private static String hash(File file) throws Exception {
        try (InputStream in = new FileInputStream(file)) { return hash(in); }
    }
    private void snapshot(Uri uri, File file, long limit) throws IOException {
        try (InputStream in = context.getContentResolver().openInputStream(uri); OutputStream out = new FileOutputStream(file)) {
            if (in == null) throw new IOException("文件已删除或无法读取");
            Network.copy(in,out,limit);
        }
    }
    private static boolean needsRestore(File current, String expected, File backup) throws Exception {
        String present = hash(current);
        if (backup.exists() && present.equals(hash(backup))) return false;
        if (!present.equals(expected)) throw new IOException("文件已被其他操作修改，已停止撤销");
        return true;
    }
    static void restore(Context c) throws Exception {
        SharedPreferences store = prefs(c);
        if (name(c).isEmpty()) throw new IOException("暂无可撤销的覆盖");
        File dir = new File(c.getDir("tag_undo",0), store.getString("dir",""));
        JSONObject data = new JSONObject(store.getString("data",""));
        TagUndo undo = new TagUndo(c, dir, data);
        Uri audio = Uri.parse(data.getString("uri"));
        String name = data.getString("name");
        File old = new File(dir,"audio"), current = new File(dir,"current");
        File oldLyrics = new File(dir,"lyrics"), currentLyrics = new File(dir,"current-lrc");
        try {
            if (!old.isFile()) throw new IOException("找不到撤销备份");
            undo.snapshot(audio,current,AudioFolders.MAX_FILE);
            boolean audioChanged = needsRestore(current,data.getString("after"),old);
            if (data.has("lrc")) {
                Uri lrc = AudioFolders.lyricsUri(c.getContentResolver(),audio,data.optString("parent",null),name);
                if (lrc == null || !lrc.toString().equals(data.getString("lrc")))
                    throw new IOException("同名 LRC 已移动或删除，已停止撤销");
                undo.snapshot(lrc,currentLyrics,10 * 1024 * 1024);
                if (needsRestore(currentLyrics,data.getString("lrcAfter"),oldLyrics)) {
                    if (oldLyrics.exists()) AudioFolders.replaceVerified(c,lrc,currentLyrics,oldLyrics,name + ".lrc");
                    // Delete a newly created sidecar only after the audio has been restored.
                }
                if (audioChanged) AudioFolders.replaceVerified(c,audio,current,old,name);
                if (!oldLyrics.exists()) {
                    try (InputStream in = c.getContentResolver().openInputStream(lrc)) {
                        if (!hash(in).equals(data.getString("lrcAfter"))) throw new IOException("同名 LRC 已变更");
                    }
                    if (!DocumentsContract.deleteDocument(c.getContentResolver(),lrc)) throw new IOException("无法移除新增 LRC");
                }
            } else if (audioChanged) AudioFolders.replaceVerified(c,audio,current,old,name);
            if (!store.edit().clear().commit()) throw new IOException("无法更新撤销记录");
            clean(dir);
        } finally { current.delete(); currentLyrics.delete(); }
    }
}
