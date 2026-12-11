package com.localmusic.importer;

import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.time.ZoneId;

final class AlbumCatalog {
    private static final ZoneId CATALOG_ZONE = ZoneId.of("Asia/Shanghai");

    static String coverUrl(Tag tag) throws Exception {
        String barcode = tag.getFirst(FieldKey.BARCODE).trim();
        String artist = tag.getFirst(FieldKey.ALBUM_ARTIST).trim();
        if (artist.isEmpty()) artist = tag.getFirst(FieldKey.ARTIST).trim();
        String album = tag.getFirst(FieldKey.ALBUM).trim();
        String date = tag.getFirst(FieldKey.YEAR).trim();
        int tracks = 0;
        Exception lookupFailure = null;
        if (barcode.matches("[0-9]{12,14}")) {
            JSONArray results = null;
            try {
                results = Network.catalogJson("https://itunes.apple.com/lookup?country=TW&upc=" + barcode).getJSONArray("results");
            } catch (Exception failure) {
                LocalLibrary.checkInterrupted();
                lookupFailure = failure;
            }
            if (results != null && results.length() == 1) {
                JSONObject record = results.getJSONObject(0);
                String release = record.optString("releaseDate");
                if ("collection".equals(record.optString("wrapperType")) && "Album".equals(record.optString("collectionType"))
                        && release.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T.*") && record.optInt("trackCount") > 0) {
                    artist = MusicMetadata.value(record, "artistName");
                    album = MusicMetadata.value(record, "collectionName");
                    date = release.substring(0, 10);
                    tracks = record.optInt("trackCount");
                }
            }
        }
        if (!artist.isEmpty() && !album.isEmpty() && date.matches("[0-9]{4}(-[0-9]{2}-[0-9]{2})?")) {
            String query = MusicMetadata.chineseForm(artist + " " + album, false);
            JSONObject response = Network.catalogJson("https://music.163.com/api/search/get?type=10&limit=20&s="
                    + Network.encoded(query));
            if (response.optInt("code") != 200) throw new IOException("暂时无法查询专辑目录");
            JSONObject result = response.optJSONObject("result");
            JSONArray albums = result == null ? null : result.optJSONArray("albums");
            String cover = select(albums, album, artist, date, tracks);
            if (!cover.isEmpty()) return cover;
        }
        if (lookupFailure != null) throw lookupFailure;
        return "";
    }

    static String select(JSONArray albums, String album, String artist, String date, int tracks) throws Exception {
        long id = 0;
        String cover = "";
        for (int i = 0; albums != null && i < albums.length(); i++) {
            JSONObject item = albums.optJSONObject(i);
            if (item == null || !named(item, album) || !named(item.optJSONObject("artist"), artist)) continue;
            long published = item.optLong("publishTime");
            if (published <= 0 || (tracks > 0 && tracks != item.optInt("size"))) continue;
            String day = Instant.ofEpochMilli(published).atZone(CATALOG_ZONE).toLocalDate().toString();
            if (!(day.equals(date) || (date.length() == 4 && day.startsWith(date + "-")))) continue;
            long candidate = item.optLong("id");
            if (candidate <= 0) continue;
            if (id != 0 && id != candidate) return "";
            id = candidate;
            cover = MusicMetadata.value(item, "picUrl");
        }
        if (cover.isEmpty()) return "";
        URI image = new URI(cover);
        if (!("http".equals(image.getScheme()) || "https".equals(image.getScheme())) || image.getHost() == null
                || !image.getHost().matches("p[0-9]+\\.music\\.126\\.net") || image.getUserInfo() != null
                || image.getPort() != -1 || image.getRawPath().isEmpty()) return "";
        return "https://" + image.getHost() + image.getRawPath() + "?param=600y600";
    }

    private static boolean named(JSONObject object, String expected) {
        if (object == null || expected.isEmpty()) return false;
        if (MusicMetadata.same(expected, MusicMetadata.value(object, "name"))) return true;
        JSONArray aliases = object.optJSONArray("alias");
        for (int i = 0; aliases != null && i < aliases.length(); i++) {
            if (MusicMetadata.same(expected, aliases.optString(i))) return true;
        }
        return false;
    }

    private AlbumCatalog() {}
}
