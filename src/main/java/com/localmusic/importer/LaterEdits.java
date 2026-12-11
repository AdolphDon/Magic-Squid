package com.localmusic.importer;

import android.content.ContentResolver;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

final class LaterEdits {
    static final class Entry {
        final Uri uri;
        final String name, gaps, folder, parentId;

        Entry(String key, Object value) {
            uri = Uri.parse(key);
            JSONObject data;
            try { data = new JSONObject(String.valueOf(value)); }
            catch (JSONException invalid) { data = new JSONObject(); }
            name = data.optString("name", key);
            gaps = data.optString("gaps");
            parentId = data.optString("parent", null);
            folder = folderLabel(uri, parentId);
        }
    }

    private static String folderLabel(Uri uri, String parentId) {
        if (!DocumentsContract.isTreeUri(uri)) return uri.toString();
        String id = parentId == null ? DocumentsContract.getTreeDocumentId(uri) : parentId;
        if (id.startsWith("primary:")) return "内部存储/" + id.substring("primary:".length());
        if ("com.android.externalstorage.documents".equals(uri.getAuthority())) return id.replace(':', '/');
        return DocumentsContract.buildTreeDocumentUri(uri.getAuthority(), id).toString();
    }

    static List<Entry> entries(Map<String, ?> records) {
        List<Entry> rows = new ArrayList<>();
        for (Map.Entry<String, ?> value : records.entrySet()) rows.add(new Entry(value.getKey(), value.getValue()));
        rows.sort((a,b) -> {
            int byName = a.name.compareToIgnoreCase(b.name);
            return byName == 0 ? a.uri.compareTo(b.uri) : byName;
        });
        return rows;
    }

    static Set<String> missing(ContentResolver resolver, Map<String, ?> records) {
        Map<Uri, String> parents = new HashMap<>();
        for (Map.Entry<String, ?> record : records.entrySet()) {
            Entry entry = new Entry(record.getKey(), record.getValue());
            parents.put(entry.uri, entry.parentId);
        }
        Set<String> missing = new HashSet<>();
        for (Uri uri : AudioFolders.missingDocuments(resolver, parents)) missing.add(uri.toString());
        return missing;
    }

    private LaterEdits() {}
}
