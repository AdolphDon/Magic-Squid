package com.localmusic.importer;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Formats Qobuz track links pasted from share text for a download queue. */
public final class QobuzTrackLinks {
    private static final String TRACK_HOST = "open.qobuz.com";
    private static final Pattern WEB_LINK = Pattern.compile(
            "(?<![A-Za-z0-9_/:@])https?://[^\\s\\p{Z}<>\"'()\\[\\]{}"
                    + "\\u3002\\uFF0C\\uFF1B\\uFF01\\uFF1F\\u3001\\u201C\\u201D"
                    + "\\uFF08\\uFF09]+",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TRAILING_PUNCTUATION = Pattern.compile("[.,;!]+$");
    private static final Pattern TRACK_PATH = Pattern.compile("/track/([0-9]+)/?");

    private QobuzTrackLinks() {}

    /** Returns distinct HTTPS track URLs in their order of appearance. */
    public static List<URI> extract(CharSequence shareText) {
        Matcher links = WEB_LINK.matcher(shareText.toString().replace("\\://", "://"));
        Set<URI> tracks = new LinkedHashSet<>();
        while (links.find()) {
            String candidate = TRAILING_PUNCTUATION.matcher(links.group()).replaceFirst("");
            URI link;
            try {
                link = new URI(candidate);
            } catch (URISyntaxException invalidLink) {
                continue;
            }
            if (!"https".equalsIgnoreCase(link.getScheme())
                    || !TRACK_HOST.equalsIgnoreCase(link.getRawAuthority())) {
                continue;
            }
            Matcher track = TRACK_PATH.matcher(link.getRawPath());
            if (track.matches()) {
                tracks.add(URI.create("https://" + TRACK_HOST + "/track/" + track.group(1)));
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(tracks));
    }
}
