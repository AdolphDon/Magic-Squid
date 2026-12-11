package com.localmusic.importer;

import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

final class RecoveryCopies {
    private static File directory(Context ctx) { return new File(ctx.getFilesDir(), "recovery"); }

    static File retain(Context ctx, File original, String name) throws IOException {
        File dir = directory(ctx);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("无法创建恢复备份");
        String safe = new File(name).getName().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
        if (safe.length() > 64) safe = safe.substring(safe.length() - 64);
        File retained = new File(dir, UUID.randomUUID() + "_" + safe);
        Files.move(original.toPath(), retained.toPath(), StandardCopyOption.ATOMIC_MOVE);
        return retained;
    }

    static String displayName(File file) {
        String name = file.getName();
        return name.length() > 37 && name.charAt(36) == '_' ? name.substring(37) : name;
    }

    static List<File> list(Context ctx) {
        List<File> result = new ArrayList<>();
        File[] backups = directory(ctx).listFiles(File::isFile);
        if (backups != null) Collections.addAll(result, backups);
        File[] legacy = ctx.getCacheDir().listFiles(f -> f.isFile() && f.getName().startsWith("recovery-"));
        if (legacy != null) Collections.addAll(result, legacy);
        result.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return result;
    }

    static void export(Context ctx, File backup, Uri folder) throws Exception {
        String name = displayName(backup);
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        AudioFolders.saveVerified(ctx.getContentResolver(), backup, folder, name, ext);
        if (!backup.delete()) throw new IOException("原件已导出，应用内备份仍保留");
    }
}
