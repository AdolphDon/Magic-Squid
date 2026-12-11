package com.localmusic.importer;

import android.content.Context;
import android.util.Base64;
import org.jaudiotagger.tag.Tag;
import org.jaudiotagger.tag.images.Artwork;
import org.json.JSONObject;
import org.json.JSONArray;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

final class ReviewDraft {
    static File write(Context ctx, Tag tag, boolean newCover) throws Exception {
        JSONObject data = new JSONObject();
        for (TagEdit.Field field : TagEdit.Field.values()) {
            if (ArtistNames.isCredit(field)) data.put(field.name(), new JSONArray(ArtistNames.values(tag, field.key)));
            else data.put(field.name(), tag.getFirst(field.key));
        }
        if (newCover) {
            for (Artwork art : tag.getArtworkList()) {
                if (art.getPictureType() == 3 && art.getBinaryData() != null)
                    data.put("picture", Base64.encodeToString(art.getBinaryData(), Base64.NO_WRAP));
            }
        }
        File file = File.createTempFile("review-", ".json", ctx.getDir("review_drafts",0));
        Files.write(file.toPath(), data.toString().getBytes(StandardCharsets.UTF_8));
        return file;
    }

    static TagEdit load(File file, TagEdit.Snapshot original) throws Exception {
        JSONObject data = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        TagEdit edits = new TagEdit();
        for (TagEdit.Field field : TagEdit.Field.values()) {
            JSONArray array = data.optJSONArray(field.name());
            String value;
            if (array != null && ArtistNames.isCredit(field)) {
                List<String> names = new ArrayList<>();
                for (int i = 0; i < array.length(); i++) names.add(array.getString(i));
                value = String.join(" / ", names);
                if (!names.isEmpty()) edits.credits.put(field, names);
            } else value = data.optString(field.name(), "").trim();
            if (!value.isEmpty() && !value.equals(original.values.get(field))) edits.values.put(field, value);
        }
        if (data.has("picture")) edits.replacementCover = Base64.decode(data.getString("picture"), Base64.DEFAULT);
        return edits;
    }

    private ReviewDraft() {}
}
