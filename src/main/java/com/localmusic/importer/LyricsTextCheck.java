package com.localmusic.importer;

public final class LyricsTextCheck {
    public static void main(String[] args) {
        check("[00:01.25]\u7532n[00:02.00]\u4e59n[00:03.75]\u4e19",
                "[00:01.25]\u7532\n[00:02.00]\u4e59\n[00:03.75]\u4e19");
        check("\u7532n\u4e59nRainien\u4e19n\u4e01", "\u7532\n\u4e59\nRainie\n\u4e19\n\u4e01");
        check("\u7532\\r\\n\u4e59\\n\u4e19", "\u7532\n\u4e59\n\u4e19");
        check("\u7532n\u4e59", "\u7532n\u4e59");
        check("[00:01.00]rain\n[00:02.00]again", "[00:01.00]rain\n[00:02.00]again");
        check("```lrc\n[00:01.00]one\n[00:02.00]two\n```", "[00:01.00]one\n[00:02.00]two");
        timing("[00:01.00]one\n[00:02.00]two", 10, true);
        timing("[00:01.00]one\nplain line", 10, false);
        timing("[00:00.00]one\n[00:00.00]two", 10, false);
        timing("[00:61.00]one\n[00:62.00]two", 90, false);
        timing("[00:01.00]one\n[03:02.00]two", 10, false);
        timing("[ar:test]\n[offset:1000]\n[00:01.00]one\n[00:09.00]two", 10, true);
        timing("[offset:10000]\n[00:01.00]one\n[00:09.00]two", 10, false);
        timing("[00:01.00][00:03.00]one\n[00:02.00][00:04.00]two", 10, true);
        timing("[00:01.00]", 10, false);
        String shifted = LyricsText.shift("[offset:100]\n[00:00.1][00:02:34]甲\n[00:05.001]乙", -500, 4);
        if (!"[00:00.000][00:01.740]甲\n[00:04.000]乙".equals(shifted) || LyricsText.cues(shifted).size() != 3)
            throw new AssertionError(shifted);
        System.out.println("Lyrics formatting and timestamp checks passed");
    }

    private static void check(String input, String expected) {
        if (!expected.equals(LyricsText.normalize(input))) throw new AssertionError("Unexpected normalized lyrics");
    }

    private static void timing(String input, int seconds, boolean expected) {
        if (LyricsText.usableTiming(input, seconds) != expected) throw new AssertionError("Unexpected timeline classification: " + input);
    }
}
