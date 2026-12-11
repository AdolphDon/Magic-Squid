package com.localmusic.importer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.util.*;
import org.json.*;

final class HostingJournal {
    final SharedPreferences store;
    HostingJournal(Context c) { store = c.getSharedPreferences("hosting_jobs",0); }

    void record(AudioFolders.Item item, String scope, boolean download, String version, String state, String detail) {
        try {
            JSONObject row = new JSONObject().put("uri",item.uri.toString()).put("name",item.name)
                    .put("scope",scope).put("download",download).put("version",version)
                    .put("state",state).put("detail",detail).put("time",System.currentTimeMillis());
            store.edit().putString(item.uri.toString(),row.toString()).apply();
            if ("完成".equals(state) && store.getAll().size() > 100) {
                List<JSONObject> rows = rows();
                for (int i = 100; i < rows.size(); i++)
                    if ("完成".equals(rows.get(i).optString("state"))) remove(rows.get(i).optString("uri"));
            }
        } catch (JSONException invalid) { throw new IllegalStateException(invalid); }
    }

    List<JSONObject> rows() {
        List<JSONObject> rows = new ArrayList<>();
        for (Object value : store.getAll().values()) {
            try { rows.add(new JSONObject((String)value)); } catch (JSONException ignored) {}
        }
        rows.sort((a,b) -> Long.compare(b.optLong("time"),a.optLong("time")));
        return rows;
    }
    boolean has(Uri uri) { return store.contains(uri.toString()); }
    void remove(String uri) { store.edit().remove(uri).apply(); }
}
