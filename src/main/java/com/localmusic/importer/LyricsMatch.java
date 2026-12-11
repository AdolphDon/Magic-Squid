package com.localmusic.importer;

import java.util.List;

final class LyricsMatch {
    static final class Candidate {
        final int index;
        final String title, artist, album, lyrics;
        final double duration;

        Candidate(int index, String title, String artist, String album, double duration, String lyrics) {
            this.index = index;
            this.title = title;
            this.artist = artist;
            this.album = album;
            this.duration = duration;
            this.lyrics = lyrics;
        }
    }

    // Identity strings are normalized by the provider adapter before selection.
    static int select(List<Candidate> candidates, String title, String artist, String album, int seconds) {
        Candidate best = null;
        double distance = Double.MAX_VALUE;
        for (Candidate item : candidates) {
            if (!eligible(item, title, artist, album, seconds)) continue;
            double delta = Math.abs(item.duration - seconds);
            if (delta < distance) {
                best = item;
                distance = delta;
            }
        }
        if (best == null) return -1;
        for (Candidate item : candidates) {
            if (item == best || !eligible(item, title, artist, album, seconds)) continue;
            if (Math.abs(item.duration - seconds) - distance < 0.75 && !item.lyrics.equals(best.lyrics)) return -1;
        }
        return best.index;
    }

    private static boolean eligible(Candidate item, String title, String artist, String album, int seconds) {
        return seconds > 0 && !title.isEmpty() && !artist.isEmpty()
                && sameName(title, item.title) && sameName(artist, item.artist)
                && (album.isEmpty() || album.equals(item.album))
                && Double.isFinite(item.duration) && Math.abs(item.duration - seconds) <= 2
                && LyricsText.usableTiming(item.lyrics, seconds);
    }

    static boolean sameName(String expected, String actual) {
        if (expected.equals(actual)) return !expected.isEmpty();
        // Accept an explicit bilingual alias, but retain version words such as Live or Remix.
        String left = expected.replaceFirst("^\\p{IsHan}+\\s+", "").replaceFirst("\\s+\\p{IsHan}+$", "");
        String right = actual.replaceFirst("^\\p{IsHan}+\\s+", "").replaceFirst("\\s+\\p{IsHan}+$", "");
        return left.matches(".*[a-z].*") && !left.matches(".*\\p{IsHan}.*") && left.equals(right);
    }

    private LyricsMatch() {}
}
