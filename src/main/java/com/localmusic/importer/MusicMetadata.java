package com.localmusic.importer;

import android.icu.text.Transliterator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

final class MusicMetadata {
    private static final String API = "https://musicbrainz.org/ws/2/";
    private static final String UUID_PATTERN = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    private static final Transliterator TRADITIONAL = Transliterator.getInstance("Simplified-Traditional");
    private static final Transliterator SIMPLIFIED = Transliterator.getInstance("Traditional-Simplified");
    private static long lastRequest;

    String album = "", albumArtist = "", year = "", genre = "", track = "", disc = "", releaseId = "", groupId = "";
    String composer = "", lyricist = "";
    boolean creditsUnavailable;

    static MusicMetadata find(String title, String artist, String album, int seconds, boolean includeCredits)
            throws Exception {
        String query = term("recording", title) + " AND " + term("artist", artist);
        String parameters = "?fmt=json&limit=30&query=" + Network.encoded(query);
        JSONArray recordings = request("recording" + parameters).optJSONArray("recordings");
        Match match = bestMatch(recordings, title, artist, album, seconds);
        if (match == null) return null;

        String releaseId = value(match.release, "id");
        if (!releaseId.matches(UUID_PATTERN)) return null;
        JSONObject release = request("release/" + releaseId + "?fmt=json&inc=recordings%2Bartist-credits%2Bgenres%2Brelease-groups");
        MusicMetadata result = new MusicMetadata();
        result.album = value(release, "title");
        result.albumArtist = credits(release.optJSONArray("artist-credit"));
        String date = value(release, "date");
        if (date.matches("[0-9]{4}(?:-.*)?")) result.year = date.substring(0, 4);
        result.releaseId = releaseId;
        result.groupId = value(release.optJSONObject("release-group"), "id");
        JSONArray genres = release.optJSONArray("genres");
        if (genres != null) {
            int votes = 0;
            for (int i = 0; i < genres.length(); i++) {
                JSONObject genre = genres.optJSONObject(i);
                if (genre != null && genre.optInt("count") > votes) {
                    result.genre = value(genre, "name");
                    votes = genre.optInt("count");
                }
            }
        }
        result.applyPosition(release.optJSONArray("media"), match.recordingId);
        if (includeCredits) {
            try {
                result.applyCredits(match.recordingId);
            } catch (Exception unavailable) {
                LocalLibrary.checkInterrupted();
                result.creditsUnavailable = true;
            }
        }
        return result;
    }

    private void applyCredits(String recordingId) throws Exception {
        if (!recordingId.matches(UUID_PATTERN)) return;
        JSONObject recording = request("recording/" + recordingId
                + "?fmt=json&inc=work-rels%2Bwork-level-rels%2Bartist-rels");
        JSONArray relations = recording.optJSONArray("relations");
        JSONObject work = null;
        if (relations == null) return;
        for (int i = 0; i < relations.length(); i++) {
            JSONObject relation = relations.optJSONObject(i);
            if (!"performance".equals(value(relation, "type"))) continue;
            JSONObject candidate = relation.optJSONObject("work");
            if (candidate == null || value(candidate, "id").isEmpty()) continue;
            if (work != null && !value(work, "id").equals(value(candidate, "id"))) return;
            work = candidate;
        }
        if (work == null) return;
        JSONArray credits = work.optJSONArray("relations");
        if (credits == null) return;
        Set<String> composers = new LinkedHashSet<>();
        Set<String> lyricists = new LinkedHashSet<>();
        for (int i = 0; i < credits.length(); i++) {
            JSONObject relation = credits.optJSONObject(i);
            if (relation == null) continue;
            JSONObject artist = relation.optJSONObject("artist");
            if (artist == null) continue;
            String name = value(relation, "target-credit");
            if (name.isEmpty()) name = value(artist, "name");
            if (name.isEmpty()) continue;
            String type = value(relation, "type");
            if ("composer".equals(type)) composers.add(name);
            if ("lyricist".equals(type)) lyricists.add(name);
        }
        composer = String.join(" / ", composers);
        lyricist = String.join(" / ", lyricists);
    }

    static MusicMetadata verifiedCredits(String recordingId) throws Exception {
        MusicMetadata credits = new MusicMetadata();
        credits.applyCredits(recordingId);
        return credits;
    }

    static JSONObject request(String path) throws Exception {
        synchronized (MusicMetadata.class) {
            long now = android.os.SystemClock.elapsedRealtime();
            long wait = 1100 - (now - lastRequest);
            if (lastRequest != 0 && wait > 0) {
                try { Thread.sleep(wait); }
                catch (InterruptedException cancelled) {
                    Thread.currentThread().interrupt();
                    throw cancelled;
                }
            }
            lastRequest = android.os.SystemClock.elapsedRealtime();
        }
        return Network.catalogJson(API + path);
    }

    private static final class Match {
        final String recordingId;
        final JSONObject release;
        final long difference;

        Match(String recordingId, JSONObject release, long difference) {
            this.recordingId = recordingId;
            this.release = release;
            this.difference = difference;
        }
    }

    private static Match bestMatch(JSONArray recordings, String title, String artist, String album, int seconds) {
        if (recordings == null) return null;
        Match best = null;
        long second = Long.MAX_VALUE;
        for (int i = 0; i < recordings.length(); i++) {
            JSONObject recording = recordings.optJSONObject(i);
            if (recording == null || !same(title, value(recording, "title"))
                    || !matchesArtist(artist, recording.optJSONArray("artist-credit"))) continue;
            long length = recording.optLong("length", 0);
            long difference = Math.abs(length - seconds * 1000L);
            if (length <= 0 || difference > 3500) continue;
            String id = value(recording, "id");
            JSONObject release = chooseRelease(recording.optJSONArray("releases"), album);
            if (id.isEmpty() || release == null) continue;
            if (best == null || difference < best.difference) {
                if (best != null) second = best.difference;
                best = new Match(id, release, difference);
            } else {
                second = Math.min(second, difference);
            }
        }
        return best == null || second - best.difference < 1200 ? null : best;
    }

    private static JSONObject chooseRelease(JSONArray releases, String album) {
        if (releases == null) return null;
        JSONObject best = null;
        String bestDate = "9999";
        int bestRank = Integer.MAX_VALUE;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject release = releases.optJSONObject(i);
            if (!"Official".equals(value(release, "status"))) continue;
            if (!album.isEmpty() && !same(album, value(release, "title"))) continue;
            JSONObject group = release.optJSONObject("release-group");
            JSONArray types = group == null ? null : group.optJSONArray("secondary-types");
            if (album.isEmpty() && types != null && types.length() > 0) continue;
            String primary = value(group, "primary-type");
            int rank = "Album".equals(primary) ? 0 : ("EP".equals(primary) || "Single".equals(primary) ? 1 : 2);
            String date = value(release, "date");
            if (!date.matches("[0-9]{4}(?:-.*)?")) date = "9999";
            if (best == null || rank < bestRank || (rank == bestRank && date.compareTo(bestDate) < 0)) {
                best = release;
                bestRank = rank;
                bestDate = date;
            }
        }
        return best;
    }

    private void applyPosition(JSONArray media, String id) {
        if (media == null) return;
        boolean found = false;
        for (int i = 0; i < media.length(); i++) {
            JSONObject medium = media.optJSONObject(i);
            JSONArray tracks = medium == null ? null : medium.optJSONArray("tracks");
            if (tracks == null) continue;
            for (int j = 0; j < tracks.length(); j++) {
                JSONObject candidate = tracks.optJSONObject(j);
                if (candidate == null || !id.equals(value(candidate.optJSONObject("recording"), "id"))) continue;
                if (found) {
                    track = "";
                    disc = "";
                    return;
                }
                track = positive(candidate.optInt("position"));
                disc = positive(medium.optInt("position"));
                found = true;
            }
        }
    }

    private static boolean matchesArtist(String expected, JSONArray artists) {
        if (same(expected, credits(artists))) return true;
        if (artists == null || artists.length() != 1) return false;
        JSONObject credit = artists.optJSONObject(0);
        JSONObject artist = credit == null ? null : credit.optJSONObject("artist");
        return same(expected, value(artist, "name")) || same(expected, value(artist, "sort-name"));
    }

    private static String credits(JSONArray artists) {
        if (artists == null) return "";
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < artists.length(); i++) {
            JSONObject credit = artists.optJSONObject(i);
            if (credit == null) continue;
            String name = value(credit, "name");
            if (name.isEmpty()) name = value(credit.optJSONObject("artist"), "name");
            text.append(name).append(credit.optString("joinphrase", ""));
        }
        return text.toString().trim();
    }

    private static String term(String field, String value) {
        String alternate = TRADITIONAL.transliterate(value);
        String simplified = SIMPLIFIED.transliterate(value);
        String expression = field + ":" + quote(value);
        if (!value.equals(alternate)) expression += " OR " + field + ":" + quote(alternate);
        if (!simplified.equals(value) && !simplified.equals(alternate)) {
            expression += " OR " + field + ":" + quote(simplified);
        }
        return "(" + expression + ")";
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    static boolean same(String left, String right) {
        return !right.isEmpty() && normalized(left).equals(normalized(right));
    }

    static String chineseForm(String value, boolean traditional) {
        return (traditional ? TRADITIONAL : SIMPLIFIED).transliterate(value);
    }

    static String normalized(String value) {
        return SIMPLIFIED.transliterate(Normalizer.normalize(value, Normalizer.Form.NFKC))
                .toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    private static String positive(int position) {
        return position > 0 ? Integer.toString(position) : "";
    }

    static String value(JSONObject object, String field) {
        return object == null || object.isNull(field) ? "" : object.optString(field, "").trim();
    }

    private MusicMetadata() {}
}
