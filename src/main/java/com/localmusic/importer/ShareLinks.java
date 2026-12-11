package com.localmusic.importer;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Set;

final class ShareLinks {
    static final URI DEFAULT_WEBSITE = URI.create("https://arcod.xyz/");
    static final String DEFAULT_HEAD = "Listen to {歌名} by {歌手} on Qobuz";

    static URI website(String input) {
        String address = input.trim();
        if (address.isEmpty()) throw new IllegalArgumentException("请输入网页地址");
        if (!address.contains("://")) address = "https://" + address;
        try {
            URI uri = new URI(address);
            if (("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    && uri.getHost() != null && uri.getRawUserInfo() == null
                    && uri.getPort() != 0 && uri.getPort() <= 65535) {
                return uri;
            }
        } catch (URISyntaxException ignored) {}
        throw new IllegalArgumentException("请输入有效的 HTTP 或 HTTPS 网页地址");
    }

    static List<URI> tracks(String input, String head) {
        if (input.length() > 32000) throw new IllegalArgumentException("链接文本过长");
        Set<URI> links = new LinkedHashSet<>();
        for (String line : input.split("\\r\\n|\\r|\\n", -1)) {
            String part = line.replace("\\://", "://").replace('\u00a0', ' ').trim();
            if (DEFAULT_HEAD.equals(head) && part.startsWith("Listen to ")) {
                int artist = part.indexOf(" by ", "Listen to ".length());
                int end = part.lastIndexOf(" on Qobuz ");
                if (artist > "Listen to ".length() && end > artist + " by ".length())
                    part = part.substring(end + " on Qobuz ".length()).trim();
            } else if (!head.isEmpty() && part.startsWith(head)) {
                part = part.substring(head.length()).trim();
            }
            if (!part.regionMatches(true, 0, "https://", 0, 8) && !part.regionMatches(true, 0, "http://", 0, 7)) continue;
            for (String token : part.split("\\s+")) {
                try {
                    URI link = new URI(token);
                    if ("open.qobuz.com".equalsIgnoreCase(link.getHost())) links.addAll(QobuzTrackLinks.extract(token));
                    else if (link.isAbsolute() && link.getHost() != null) links.add(website(token));
                } catch (URISyntaxException | IllegalArgumentException invalid) { /* Ignore non-link tokens. */ }
            }
        }
        return new ArrayList<>(links);
    }

    private ShareLinks() {}
}
