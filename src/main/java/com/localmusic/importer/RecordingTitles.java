package com.localmusic.importer;

import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class RecordingTitles {
    private static final Pattern VERSION = Pattern.compile("(?i)(?:[\\[(（【]|\\b(?:live|remix|instrumental|karaoke|acoustic|demo|remaster(?:ed)?|edit|version|feat|featuring)\\b|现场|現場|伴奏|混音)");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Pattern NON_CHINESE_SCRIPT = Pattern.compile("[\\p{IsHiragana}\\p{IsKatakana}\\p{IsHangul}]");
    private static final String UUID = "(?i)[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";

    static String localTitle(Tag tag, JSONObject recording) {
        if (recording == null) return "";
        String title = tag.getFirst(FieldKey.TITLE).trim();
        if (!title.matches(".*[a-zA-Z].*") || HAN.matcher(title).find()
                || NON_CHINESE_SCRIPT.matcher(title).find() || VERSION.matcher(title).find()) return "";
        String language = tag.getFirst(FieldKey.LANGUAGE).trim().toLowerCase(Locale.ROOT);
        if (!language.isEmpty() && !language.matches("(?:zh(?:[-_].*)?|zho|chi|cmn|yue|chinese|mandarin|cantonese|中文|国语|國語|粤语|粵語|und)")) return "";
        JSONArray credits = recording.optJSONArray("artist-credit");
        boolean domestic = false;
        for (int j = 0; credits != null && j < credits.length(); j++) {
            JSONObject credit = credits.optJSONObject(j);
            JSONObject artist = credit == null ? null : credit.optJSONObject("artist");
            domestic |= MusicMetadata.value(artist, "country").matches("CN|TW|HK|MO")
                    || ArtistNames.knownChineseArtist(MusicMetadata.value(artist, "name"));
        }
        String name = MusicMetadata.value(recording, "title");
        if (!domestic || !HAN.matcher(name).find() || NON_CHINESE_SCRIPT.matcher(name).find() || VERSION.matcher(name).find()) return "";
        return MusicMetadata.chineseForm(name, false);
    }

    static JSONObject find(Tag tag, int seconds) throws Exception {
        List<String> artists = ArtistNames.values(tag, FieldKey.ARTIST);
        if (seconds <= 0 || artists.isEmpty()) return null;
        String id = tag.getFirst(FieldKey.MUSICBRAINZ_TRACK_ID).trim();
        String isrc = tag.getFirst(FieldKey.ISRC).trim().replace("-", "").toUpperCase(Locale.ROOT);
        String includes = "?fmt=json&inc=artist-credits";
        if (id.matches(UUID)) {
            JSONObject record = MusicMetadata.request("recording/" + id + includes);
            if (!id.equalsIgnoreCase(record.optString("id"))) return null;
            return select(new JSONArray().put(record), artists, seconds);
        }
        if (isrc.matches("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")) {
            JSONObject response = MusicMetadata.request("isrc/" + isrc + includes);
            if (!isrc.equalsIgnoreCase(response.optString("isrc"))) return null;
            return select(response.optJSONArray("recordings"), artists, seconds);
        }
        // Older rips may carry an album barcode and track position instead of a recording identifier.
        String barcode = tag.getFirst(FieldKey.BARCODE).trim();
        String track = tag.getFirst(FieldKey.TRACK).trim();
        String disc = tag.getFirst(FieldKey.DISC_NO).trim();
        if (!barcode.matches("[0-9]{12,14}") || !track.matches("[1-9][0-9]{0,2}") || !disc.matches("(?:|[1-9][0-9]?)")) return null;
        JSONObject found = MusicMetadata.request("release?fmt=json&limit=2&query=barcode:" + barcode);
        JSONArray releases = found.optJSONArray("releases");
        if (found.optInt("count") != 1 || releases == null || releases.length() != 1) return null;
        JSONObject release = releases.getJSONObject(0);
        String releaseId = release.optString("id");
        if (!barcode.equals(release.optString("barcode")) || !releaseId.matches(UUID)) return null;
        JSONObject details = MusicMetadata.request("release/" + releaseId + "?fmt=json&inc=recordings%2Bartist-credits");
        JSONArray media = details.optJSONArray("media");
        if (media == null || (disc.isEmpty() && media.length() != 1)) return null;
        JSONArray candidates = new JSONArray();
        for (int i = 0; i < media.length(); i++) {
            JSONObject medium = media.getJSONObject(i);
            if (!disc.isEmpty() && !disc.equals(medium.optString("position"))) continue;
            JSONArray tracks = medium.optJSONArray("tracks");
            for (int j = 0; tracks != null && j < tracks.length(); j++) {
                JSONObject row = tracks.getJSONObject(j);
                if (track.equals(row.optString("position"))) candidates.put(row.optJSONObject("recording"));
            }
        }
        return select(candidates, artists, seconds);
    }

    static JSONObject select(JSONArray rows, List<String> artists, int seconds) {
        JSONObject selected = null;
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null || r.optBoolean("video") || r.optLong("length") <= 0
                    || Math.abs(r.optLong("length") - seconds * 1000L) > 2500) continue;
            JSONArray credits = r.optJSONArray("artist-credit");
            if (credits == null || credits.length() != artists.size() || artists.isEmpty()) continue;
            boolean identified = true;
            for (int j = 0; j < credits.length(); j++) {
                JSONObject credit = credits.optJSONObject(j);
                JSONObject artist = credit == null ? null : credit.optJSONObject("artist");
                String canonical = MusicMetadata.value(artist, "name");
                String credited = MusicMetadata.value(credit, "name");
                identified &= ArtistNames.sameArtist(artists.get(j), canonical) || ArtistNames.sameArtist(artists.get(j), credited);
            }
            if (!identified || !r.optString("id").matches(UUID)) continue;
            if (selected != null && !selected.optString("id").equals(r.optString("id"))) return null;
            selected = r;
        }
        return selected;
    }

    private RecordingTitles() {}
}
