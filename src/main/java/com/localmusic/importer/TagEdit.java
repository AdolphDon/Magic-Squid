package com.localmusic.importer;

import org.jaudiotagger.tag.FieldKey;

import java.util.EnumMap;
import java.util.List;

final class TagEdit {
    enum Field {
        TITLE(FieldKey.TITLE, "标题"),
        ARTIST(FieldKey.ARTIST, "艺术家"),
        ALBUM(FieldKey.ALBUM, "专辑"),
        YEAR(FieldKey.YEAR, "年份"),
        TRACK(FieldKey.TRACK, "音轨号"),
        DISC(FieldKey.DISC_NO, "碟号"),
        GENRE(FieldKey.GENRE, "风格"),
        ALBUM_ARTIST(FieldKey.ALBUM_ARTIST, "专辑艺术家"),
        COMPOSER(FieldKey.COMPOSER, "作曲家"),
        LYRICIST(FieldKey.LYRICIST, "作词家"),
        COMMENT(FieldKey.COMMENT, "注释"),
        LYRICS(FieldKey.LYRICS, "歌词");

        final FieldKey key;
        final String label;

        Field(FieldKey key, String label) {
            this.key = key;
            this.label = label;
        }
    }

    static final int MAX_COVER_BYTES = 5 * 1024 * 1024;
    final EnumMap<Field, String> values = new EnumMap<>(Field.class);
    final EnumMap<Field, List<String>> credits = new EnumMap<>(Field.class);
    final java.util.EnumSet<FieldKey> manual = java.util.EnumSet.noneOf(FieldKey.class);
    byte[] replacementCover;
    String sourceDigest;
    boolean clearCover;

    boolean isEmpty() {
        return values.isEmpty() && replacementCover == null && !clearCover;
    }

    static final class Snapshot {
        final EnumMap<Field, String> values = new EnumMap<>(Field.class);
        byte[] cover;
        String sourceDigest;
        int seconds;
    }
}
