package com.localmusic.importer;

import java.util.Collections;

public final class ShareLinksCheck {
    public static void main(String[] args) {
        equal("https://arcod.xyz/", ShareLinks.DEFAULT_WEBSITE.toString());
        equal("https://example.com/search", ShareLinks.website(" example.com/search ").toString());
        equal("http://example.com:8080/music?mode=search",
                ShareLinks.website("http://example.com:8080/music?mode=search").toString());
        for (String invalid : new String[]{"", "https://", "https://user@example.com", "intent://example.com",
                "file:///sdcard/music", "https://example.com:65536", "https://example.com/a b"}) {
            try {
                ShareLinks.website(invalid);
                throw new AssertionError("Accepted invalid address: " + invalid);
            } catch (IllegalArgumentException expected) {}
        }

        String track = "https://open.qobuz.com/track/246029015";
        String wrapped = "分享：" + track;
        equal(Collections.singletonList(java.net.URI.create(track)), ShareLinks.tracks(wrapped, "分享："));
        equal(Collections.emptyList(), ShareLinks.tracks(wrapped, "歌曲："));
        equal(Collections.singletonList(java.net.URI.create(track)),
                ShareLinks.tracks("Listen to Nocturne by Jay Chou on Qobuz " + track + "\n" + track, ShareLinks.DEFAULT_HEAD));
        equal(Collections.emptyList(), ShareLinks.tracks("Listen to Nocturne by Jay Chou on Qobuz " + track, "分享："));
        String tidal = "https://tidal.com/browse/track/123";
        equal(Collections.singletonList(java.net.URI.create(tidal)), ShareLinks.tracks(tidal, ShareLinks.DEFAULT_HEAD));
        System.out.println("Website address and link rule checks passed");
    }

    private static void equal(Object expected, Object actual) {
        if (!expected.equals(actual)) throw new AssertionError("Expected " + expected + " but got " + actual);
    }
}
