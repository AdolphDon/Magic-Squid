package com.localmusic.importer;

import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

final class TagAudit {
    static void album(Tag tag, int seconds, List<String> updated, List<String> notes, java.util.Set<FieldKey> locked) throws Exception {
        String barcode = tag.getFirst(FieldKey.BARCODE).trim();
        if (!barcode.matches("[0-9]{12,14}")) { notes.add("缺少专辑条码，未核实发行资料"); return; }
        JSONArray rows = Network.catalogJson("https://itunes.apple.com/lookup?country=TW&entity=song&upc=" + barcode).optJSONArray("results");
        JSONObject album = null, track = null;
        for (int i = 0; rows != null && i < rows.length(); i++) {
            JSONObject row = rows.getJSONObject(i);
            if ("collection".equals(row.optString("wrapperType"))) {
                if (album != null) { notes.add("条码对应多个发行版本"); return; }
                album = row;
            }
            if (!"song".equals(row.optString("kind")) || Math.abs(row.optLong("trackTimeMillis") - 1000L * seconds) > 2500
                    || !MusicMetadata.same(tag.getFirst(FieldKey.TITLE), MusicMetadata.value(row,"trackName"))
                    || !ArtistNames.sameArtist(String.join(" / ", ArtistNames.values(tag, FieldKey.ARTIST)), MusicMetadata.value(row, "artistName"))) continue;
            if (track != null) { notes.add("专辑中有多个相同曲目"); return; }
            track = row;
        }
        if (album == null || track == null || album.optLong("collectionId") <= 0
                || album.optLong("collectionId") != track.optLong("collectionId")) {
            notes.add("未核实对应的专辑曲目"); return;
        }
        String albumName = MusicMetadata.value(album, "collectionName");
        boolean chineseRelease = album.optString("primaryGenreName").matches(".*(?:華語|华语|粵語|粤语|國語|国语).*");
        if (chineseRelease) albumName = MusicMetadata.chineseForm(albumName, false);
        String oldAlbum = tag.getFirst(FieldKey.ALBUM);
        boolean localized = chineseRelease && oldAlbum.matches("[\\p{IsLatin}0-9 \\p{Punct}]+") && albumName.matches(".*\\p{IsHan}.*");
        compare(tag, TagEdit.Field.ALBUM, albumName, localized, updated, notes, locked);
        String albumArtist = MusicMetadata.value(album, "artistName");
        if (chineseRelease && ArtistNames.knownChineseArtist(albumArtist)) albumArtist = MusicMetadata.chineseForm(albumArtist, false);
        compare(tag, TagEdit.Field.ALBUM_ARTIST, albumArtist, false, updated, notes, locked);
        String date = MusicMetadata.value(album, "releaseDate");
        if (date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}T.*")) {
            String old = tag.getFirst(FieldKey.YEAR);
            compare(tag, TagEdit.Field.YEAR, date.substring(0,10), old.matches("[0-9]{4}") && date.startsWith(old + "-"), updated, notes, locked);
        }
        for (TagEdit.Field field : new TagEdit.Field[]{TagEdit.Field.TRACK, TagEdit.Field.DISC}) {
            int position = track.optInt(field == TagEdit.Field.TRACK ? "trackNumber" : "discNumber");
            if (position > 0) compare(tag, field, Integer.toString(position), false, updated, notes, locked);
        }
        String genre = MusicMetadata.value(track, "primaryGenreName");
        if (chineseRelease) genre = MusicMetadata.chineseForm(genre, false);
        compare(tag, TagEdit.Field.GENRE, genre, tag.getFirst(FieldKey.GENRE).matches("(?i)asia|asian|other|unknown"), updated, notes, locked);
        notes.add("已核对专辑曲目");
    }

    static void compare(Tag tag, TagEdit.Field field, String expected, boolean replace, List<String> updated, List<String> notes, java.util.Set<FieldKey> locked) throws Exception {
        if (locked.contains(field.key) || expected.isEmpty()) return;
        String old = ArtistNames.isCredit(field) ? String.join(" / ", ArtistNames.values(tag,field.key)) : tag.getFirst(field.key);
        if (old.isEmpty() || replace && !old.equals(expected)) {
            tag.setField(field.key, expected);
            updated.add(field.label);
        } else if (!MusicMetadata.same(old, expected) && !(ArtistNames.isCredit(field) && ArtistNames.sameArtist(old,expected))
                && !((field == TagEdit.Field.TRACK || field == TagEdit.Field.DISC) && old.matches("0+" + expected))) {
            notes.add(field.label + "待核对（文件：" + old + "，目录：" + expected + "）");
        }
    }

    static EnumMap<TagEdit.Field,List<String>> snapshot(Tag tag) {
        EnumMap<TagEdit.Field,List<String>> fields = new EnumMap<>(TagEdit.Field.class);
        for (TagEdit.Field f : TagEdit.Field.values()) fields.put(f, new ArrayList<>(ArtistNames.values(tag,f.key)));
        return fields;
    }

    static void verify(EnumMap<TagEdit.Field,List<String>> expected, Tag actual) throws IOException {
        for (TagEdit.Field f : expected.keySet()) {
            if (!expected.get(f).equals(ArtistNames.values(actual,f.key))) throw new IOException("写回后" + f.label + "与预期不一致");
        }
    }

    private TagAudit() {}
}
