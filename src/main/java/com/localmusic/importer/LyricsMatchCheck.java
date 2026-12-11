package com.localmusic.importer;

import java.util.Arrays;

public final class LyricsMatchCheck {
    private static final String SYNCED = "[00:01.00]one\n[00:02.00]two";

    public static void main(String[] args) {
        check(1, c(0, "song", "artist", "album", 180, "plain"), c(1, "song", "artist", "album", 181, SYNCED));
        check(-1, c(0, "song (live)", "artist", "album", 180, SYNCED));
        check(-1, c(0, "song", "other", "album", 180, SYNCED));
        check(-1, c(0, "song", "artist", "other album", 180, SYNCED));
        check(-1, c(0, "song", "artist", "album", 184, SYNCED));
        check(-1, c(0, "song", "artist", "album", Double.NaN, SYNCED));
        check(-1, c(0, "song", "artist", "album", 180, SYNCED), c(1, "song", "artist", "album", 180.2, "[00:10.00]one\n[00:12.00]two"));
        check(0, c(0, "song", "artist", "album", 180, SYNCED), c(1, "song", "artist", "album", 180, SYNCED));
        check(-1, c(0, "song", "artist", "album", 180, "[00:01.00]one\n[05:00.00]two"));
        if (!LyricsMatch.sameName("nocturne", "夜曲 nocturne")) throw new AssertionError("Bilingual title missed");
        if (!LyricsMatch.sameName("jay chou", "周杰伦 jay chou")) throw new AssertionError("Bilingual artist missed");
        if (LyricsMatch.sameName("nocturne", "夜曲 nocturne live")) throw new AssertionError("Live version accepted");
        if (LyricsMatch.sameName("song", "different song")) throw new AssertionError("Substring accepted");
        System.out.println("Thirteen candidate selection checks passed");
    }

    private static LyricsMatch.Candidate c(int index, String title, String artist, String album, double seconds, String lyrics) {
        return new LyricsMatch.Candidate(index, title, artist, album, seconds, lyrics);
    }

    private static void check(int expected, LyricsMatch.Candidate... items) {
        int actual = LyricsMatch.select(Arrays.asList(items), "song", "artist", "album", 180);
        if (actual != expected) throw new AssertionError("Expected " + expected + ", got " + actual);
    }
}
