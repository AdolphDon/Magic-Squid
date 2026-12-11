package com.localmusic.importer;

import android.os.SystemClock;
import android.util.LruCache;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.jaudiotagger.tag.flac.FlacTag;
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ArtistNames {
    private static final Map<String, String> COMMON = new HashMap<>();
    static {
        alias("周杰伦", "Jay Chou", "周杰倫");
        alias("蔡依林", "Jolin Tsai");
        alias("陈奕迅", "Eason Chan", "陳奕迅");
        alias("王菲", "Faye Wong");
        alias("张学友", "Jacky Cheung", "張學友");
        alias("刘德华", "Andy Lau", "劉德華");
        alias("梁静茹", "Fish Leong", "梁靜茹");
        alias("孙燕姿", "Stefanie Sun", "孫燕姿");
        alias("林俊杰", "JJ Lin", "林俊傑");
        alias("王力宏", "Leehom Wang", "Wang Leehom");
        alias("邓紫棋", "G.E.M. 邓紫棋", "G.E.M. 鄧紫棋", "鄧紫棋");
        alias("萧敬腾", "Jam Hsiao", "蕭敬騰");
        alias("张韶涵", "Angela Chang", "張韶涵");
        alias("杨丞琳", "Rainie Yang", "楊丞琳");
        alias("方文山", "Vincent Fang");
    }
    private static final LruCache<String, String> CACHE = new LruCache<>(256);
    private static volatile long retryAfter;
    private static final Pattern JOIN = Pattern.compile("(?i)(?:\\s+(?:feat\\.?|ft\\.?|featuring|x)\\s+|\\s*[;/；、&＆]\\s*)");
    private static final Pattern HAN_NAME = Pattern.compile("[\\p{IsHan}·・\\s]+");

    private static void alias(String chinese, String... names) {
        COMMON.put(key(chinese), chinese);
        for (String name : names) COMMON.put(key(name), chinese);
    }

    private static String key(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFKC).trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    static boolean sameArtist(String left, String right) {
        String a = COMMON.getOrDefault(key(left), left);
        String b = COMMON.getOrDefault(key(right), right);
        return MusicMetadata.same(a, b);
    }

    static boolean knownChineseArtist(String name) {
        return COMMON.containsKey(key(name));
    }

    static boolean isCredit(TagEdit.Field field) {
        return field == TagEdit.Field.ARTIST || field == TagEdit.Field.ALBUM_ARTIST
                || field == TagEdit.Field.COMPOSER || field == TagEdit.Field.LYRICIST;
    }

    static List<String> values(Tag tag, FieldKey field) {
        List<String> values = tag.getAll(field);
        if (!values.isEmpty()) return values;
        String first = tag.getFirst(field);
        return first == null || first.isEmpty() ? Collections.emptyList() : Collections.singletonList(first);
    }

    static void write(Tag tag, FieldKey field, List<String> names) throws Exception {
        if (tag instanceof FlacTag || tag instanceof VorbisCommentTag) {
            tag.deleteField(field);
            tag.setField(field, names.get(0));
            for (int i = 1; i < names.size(); i++) tag.addField(field, names.get(i));
        } else {
            tag.setField(field, names.toArray(new String[0]));
        }
        if (!values(tag, field).equals(names)) throw new IOException("无法完整保存署名 " + names + "，读回 " + values(tag,field));
    }

    static void localize(Tag tag, TagEdit.Field field, List<String> updated) throws Exception {
        List<String> before = values(tag, field.key);
        if (before.isEmpty()) return;
        List<String> after = new ArrayList<>(before.size());
        for (String name : before) after.add(credit(name));
        if (after.equals(before)) return;
        write(tag, field.key, after);
        updated.add(field.label + "中文名");
    }

    private static String credit(String original) throws Exception {
        String known = COMMON.get(key(original));
        if (known != null) return known;
        Matcher joins = JOIN.matcher(original);
        if (!joins.find()) return resolve(original);
        StringBuilder result = new StringBuilder();
        int start = 0;
        do {
            String part = original.substring(start, joins.start());
            // A slash or ampersand can also be part of a group's name.
            result.append(COMMON.getOrDefault(key(part), part)).append(joins.group());
            start = joins.end();
        } while (joins.find());
        String last = original.substring(start);
        return result.append(COMMON.getOrDefault(key(last), last)).toString();
    }

    private static String resolve(String original) throws Exception {
        String name = key(original);
        if (name.length() < 3 || name.length() > 96 || !name.matches("[\\p{IsLatin}][\\p{IsLatin}\\p{M}0-9 .'’\\-]*")
                || name.equals("various artists") || name.equals("unknown artist")) return original;
        String cached = CACHE.get(name);
        if (cached != null) return cached.isEmpty() ? original : cached;
        if (SystemClock.elapsedRealtime() < retryAfter) return original;
        try {
            String query = "artist:\"" + name + "\" OR alias:\"" + name + "\"";
            JSONObject response = MusicMetadata.request("artist?fmt=json&limit=15&query=" + Network.encoded(query));
            String result = select(response, name);
            CACHE.put(name, result);
            return result.isEmpty() ? original : result;
        } catch (Exception unavailable) {
            LocalLibrary.checkInterrupted();
            retryAfter = SystemClock.elapsedRealtime() + 60000L;
            return original;
        }
    }

    static String select(JSONObject response, String name) {
        JSONArray artists = response.optJSONArray("artists");
        if (artists == null || response.optInt("count", -1) != artists.length()) return "";
        JSONObject matched = null;
        for (int i = 0; i < artists.length(); i++) {
            JSONObject candidate = artists.optJSONObject(i);
            if (candidate == null || !hasName(candidate, name)) continue;
            if (matched != null) return "";
            matched = candidate;
        }
        if (matched == null) return "";
        String country = MusicMetadata.value(matched, "country");
        if (!(country.equals("CN") || country.equals("HK") || country.equals("TW") || country.equals("MO"))) return "";
        String canonical = MusicMetadata.value(matched, "name");
        if (HAN_NAME.matcher(canonical).matches()) return MusicMetadata.chineseForm(canonical, false);
        JSONArray aliases = matched.optJSONArray("aliases");
        String result = "";
        for (int i = 0; aliases != null && i < aliases.length(); i++) {
            JSONObject a = aliases.optJSONObject(i);
            if (a == null || !"Artist name".equals(a.optString("type")) || !a.optBoolean("primary")
                    || !a.optString("locale").matches("(?i)zh(?:[-_].*)?")) continue;
            String chinese = MusicMetadata.value(a, "name");
            if (!HAN_NAME.matcher(chinese).matches()) continue;
            chinese = MusicMetadata.chineseForm(chinese, false);
            if (!result.isEmpty() && !result.equals(chinese)) return "";
            result = chinese;
        }
        return result;
    }

    private static boolean hasName(JSONObject artist, String name) {
        if (key(MusicMetadata.value(artist, "name")).equals(name)) return true;
        JSONArray aliases = artist.optJSONArray("aliases");
        for (int i = 0; aliases != null && i < aliases.length(); i++) {
            JSONObject alias = aliases.optJSONObject(i);
            if (alias != null && (alias.isNull("type") || "Artist name".equals(alias.optString("type")))
                    && key(MusicMetadata.value(alias, "name")).equals(name)) return true;
        }
        return false;
    }

    private ArtistNames() {}
}
