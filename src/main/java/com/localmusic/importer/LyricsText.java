package com.localmusic.importer;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class LyricsText {
    private static final String TIME_CODE = "\\[\\d{1,3}:[0-5]\\d(?:[.:]\\d{1,3})?\\]";
    private static final Pattern TIMESTAMP = Pattern.compile("(?m)^\\s*" + TIME_CODE);
    private static final Pattern TIME_VALUE = Pattern.compile("\\[(\\d{1,3}):([0-5]\\d)(?:[.:](\\d{1,3}))?\\]");
    private static final Pattern OFFSET = Pattern.compile("(?im)^\\s*\\[offset:([+-]?\\d{1,9})\\]\\s*$");
    private static final Pattern METADATA = Pattern.compile("(?i)^\\[(?:ar|al|ti|au|by|re|ve|length|offset):.*\\]$");
    private static final Pattern TIMED_LINE_BREAK = Pattern.compile("n(?=" + TIME_CODE + ")");
    private static final Pattern CHINESE_LINE_BREAK = Pattern.compile(
            "(?<=\\p{IsHan})n(?=[\\p{IsHan}A-Z])|(?<=[a-z])n(?=\\p{IsHan})");

    static String normalize(String text) {
        String clean = text.replace("\ufeff", "").replace("\u0000", "")
                .replace("\\r\\n", "\n").replace("\\n", "\n").replace("\\r", "\n")
                .replace("\r\n", "\n").replace('\r', '\n').trim();
        if (clean.startsWith("```")) {
            int firstLine = clean.indexOf('\n');
            if (firstLine >= 0 && clean.endsWith("```")) clean = clean.substring(firstLine + 1, clean.length() - 3).trim();
        }
        Matcher timedBreaks = TIMED_LINE_BREAK.matcher(clean);
        if (TIMESTAMP.matcher(clean).find() && timedBreaks.find() && timedBreaks.find()) {
            return timedBreaks.replaceAll("\n");
        }
        if (clean.indexOf('\n') < 0 && !timed(clean)) {
            Matcher broken = CHINESE_LINE_BREAK.matcher(clean);
            if (broken.find() && broken.find() && broken.find()) return broken.replaceAll("\n");
        }
        return clean;
    }

    static boolean timed(String text) {
        return usableTiming(text, 0);
    }

    static boolean usableTiming(String text, int duration) {
        long offset = 0;
        Matcher offsetMatch = OFFSET.matcher(text);
        if (offsetMatch.find()) offset = Long.parseLong(offsetMatch.group(1));
        long first = Long.MAX_VALUE, last = -1;
        int points = 0, lines = 0;
        for (String raw : text.split("\\n")) {
            String line = raw.trim();
            if (line.isEmpty() || METADATA.matcher(line).matches()) continue;
            Matcher time = TIME_VALUE.matcher(line);
            int end = 0;
            while (time.find() && time.start() == end) {
                String fraction = time.group(3);
                long millis = (Long.parseLong(time.group(1)) * 60 + Long.parseLong(time.group(2))) * 1000;
                if (fraction != null) millis += Long.parseLong((fraction + "00").substring(0, 3));
                millis -= offset;
                if (duration > 0 && millis > duration * 1000L + 2000) return false;
                first = Math.min(first, millis);
                last = Math.max(last, millis);
                points++;
                end = time.end();
            }
            if (end == 0) return false;
            if (!line.substring(end).trim().isEmpty()) lines++;
        }
        return points >= 2 && lines >= 2 && last > Math.max(first, 0);
    }

    private static final Pattern CALIBRATION_TIME = Pattern.compile("(\\[|<)(\\d{1,3}):([0-5]\\d)(?:[.:](\\d{1,3}))?(\\]|>)");

    static String shift(String text, long delta, int seconds) {
        Matcher offset = OFFSET.matcher(text);
        if (offset.find()) delta -= Long.parseLong(offset.group(1));
        Matcher times = CALIBRATION_TIME.matcher(offset.replaceAll("").trim());
        StringBuffer result = new StringBuffer();
        while (times.find()) {
            long ms = milliseconds(times.group(2), times.group(3), times.group(4)) + delta;
            ms = Math.max(0, Math.min(seconds > 0 ? seconds * 1000L : 59999999L, ms));
            times.appendReplacement(result, String.format(java.util.Locale.ROOT, "%s%02d:%02d.%03d%s",
                    times.group(1), ms / 60000, ms / 1000 % 60, ms % 1000, times.group(5)));
        }
        return times.appendTail(result).toString();
    }

    static java.util.SortedMap<Integer,String> cues(String text) {
        java.util.SortedMap<Integer,String> result = new java.util.TreeMap<>();
        for (String line : text.split("\n")) {
            Matcher times = TIME_VALUE.matcher(line.trim());
            int end = 0;
            java.util.List<Integer> points = new java.util.ArrayList<>();
            while (times.find() && times.start() == end) {
                points.add(milliseconds(times.group(1), times.group(2), times.group(3)));
                end = times.end();
            }
            for (int point : points) result.merge(point, line.trim().substring(end).trim(), (a,b) -> a + " / " + b);
        }
        return result;
    }

    private static int milliseconds(String minutes, String seconds, String fraction) {
        return (Integer.parseInt(minutes) * 60 + Integer.parseInt(seconds)) * 1000
                + (fraction == null ? 0 : Integer.parseInt((fraction + "00").substring(0, 3)));
    }
    static boolean lyricLine(String line) {
        return !line.trim().isEmpty() && !METADATA.matcher(line.trim()).matches();
    }
    static String stamp(int ms) {
        return String.format(java.util.Locale.ROOT, "[%02d:%02d.%03d]", ms / 60000, ms / 1000 % 60, ms % 1000);
    }
    private LyricsText() {}
}
