package com.localmusic.importer;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import org.jaudiotagger.tag.FieldKey;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;

final class ManualTags {
    // Key by verified audio bytes so renames and archival moves carry the same choices.
    static String key(File audio) throws Exception {
        try (FileInputStream in = new FileInputStream(audio)) {
            return Base64.encodeToString(AudioFolders.digest(in), Base64.NO_WRAP);
        }
    }

    static EnumSet<FieldKey> load(Context ctx, File audio) throws Exception {
        SharedPreferences prefs = ctx.getSharedPreferences("manual_tags", Context.MODE_PRIVATE);
        EnumSet<FieldKey> result = EnumSet.noneOf(FieldKey.class);
        if (prefs.contains("active")) {
            for (String name : prefs.getStringSet(key(audio), Collections.emptySet())) result.add(FieldKey.valueOf(name));
        }
        return result;
    }

    static void remember(Context ctx, File audio, Set<FieldKey> locked) throws Exception {
        if (locked.isEmpty()) return;
        SharedPreferences prefs = ctx.getSharedPreferences("manual_tags", Context.MODE_PRIVATE);
        String key = key(audio);
        Set<String> previous = prefs.getStringSet(key, Collections.emptySet());
        Set<String> names = new HashSet<>(previous);
        for (FieldKey field : locked) names.add(field.name());
        if (!names.equals(previous) && !prefs.edit().putBoolean("active", true).putStringSet(key, names).commit())
            throw new IOException("无法保存手动标签的保护设置");
    }

    private ManualTags() {}
}
