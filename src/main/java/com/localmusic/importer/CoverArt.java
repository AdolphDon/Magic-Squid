package com.localmusic.importer;

import android.graphics.BitmapFactory;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.jaudiotagger.tag.images.AndroidArtwork;
import org.jaudiotagger.tag.images.Artwork;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

final class CoverArt {
    private static final String CAA = "https://coverartarchive.org/";
    private static final String MBID = "(?i)[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}";
    enum Outcome { FOUND, NO_MATCH, UNAVAILABLE }

    static Outcome find(Tag tag, MusicMetadata metadata) throws Exception {
        Set<String> exact = new LinkedHashSet<>(), groups = new LinkedHashSet<>();
        candidate(exact, "release", tag.getFirst(FieldKey.MUSICBRAINZ_RELEASEID));
        candidate(groups, "release-group", tag.getFirst(FieldKey.MUSICBRAINZ_RELEASE_GROUP_ID));
        if (metadata != null) {
            candidate(exact, "release", metadata.releaseId);
            candidate(groups, "release-group", metadata.groupId);
        }
        boolean unavailable = false;
        try {
            String url = AlbumCatalog.coverUrl(tag);
            if (!url.isEmpty() && fetch(tag, url)) return Outcome.FOUND;
        } catch (Exception error) {
            LocalLibrary.checkInterrupted();
            unavailable = !notFound(error);
        }
        String barcode = tag.getFirst(FieldKey.BARCODE).trim();
        if (barcode.matches("[0-9]{12,14}")) {
            try {
                JSONObject album = Network.catalogJson("https://api.deezer.com/album/upc:" + barcode);
                JSONObject error = album.optJSONObject("error");
                if (error != null && error.optInt("code") != 800) unavailable = true;
                if (sameBarcode(barcode, album.optString("upc"))) {
                    String image = album.optString("cover_big");
                    if ("cdn-images.dzcdn.net".equals(android.net.Uri.parse(image).getHost())
                            || "cdn-images.deezer.com".equals(android.net.Uri.parse(image).getHost())
                            || "api.deezer.com".equals(android.net.Uri.parse(image).getHost())
                            || "e-cdns-images.dzcdn.net".equals(android.net.Uri.parse(image).getHost())) {
                        if (fetch(tag, image)) return Outcome.FOUND;
                    }
                }
            } catch (Exception error) {
                LocalLibrary.checkInterrupted();
                unavailable |= !notFound(error);
            }
            if (exact.isEmpty()) {
                try {
                    JSONArray releases = MusicMetadata.request("release?fmt=json&limit=8&query=barcode:" + barcode)
                            .optJSONArray("releases");
                    if (releases != null) for (int i = 0; i < releases.length(); i++) {
                        JSONObject release = releases.optJSONObject(i);
                        if (release == null || !sameBarcode(barcode, release.optString("barcode"))) continue;
                        candidate(exact, "release", release.optString("id"));
                        candidate(groups, "release-group", MusicMetadata.value(release.optJSONObject("release-group"), "id"));
                    }
                } catch (Exception error) {
                    LocalLibrary.checkInterrupted();
                    unavailable |= !notFound(error);
                }
            }
        }
        exact.addAll(groups);
        for (String url : exact) {
            try {
                if (fetch(tag, url)) return Outcome.FOUND;
            } catch (IOException error) {
                LocalLibrary.checkInterrupted();
                unavailable |= !notFound(error);
            }
        }
        return unavailable ? Outcome.UNAVAILABLE : Outcome.NO_MATCH;
    }

    private static boolean sameBarcode(String left, String right) {
        return right.matches("[0-9]{12,14}") && left.replaceFirst("^0+", "").equals(right.replaceFirst("^0+", ""));
    }

    private static boolean notFound(Exception error) {
        return error instanceof Network.HttpError && (((Network.HttpError) error).status == 404
                || ((Network.HttpError) error).status == 410);
    }

    private static void candidate(Set<String> urls, String type, String id) {
        if (id != null && id.matches(MBID)) urls.add(CAA + type + "/" + id + "/front-500");
    }

    private static boolean fetch(Tag tag, String url) throws Exception {
        byte[] bytes;
        try (InputStream in = Network.open(url, TagEdit.MAX_COVER_BYTES, null)) {
            bytes = Network.bytes(in, TagEdit.MAX_COVER_BYTES);
        }
        tag.addField(artwork(bytes));
        return true;
    }

    static Artwork artwork(byte[] bytes) throws IOException {
        BitmapFactory.Options image = LocalLibrary.coverBounds(bytes);
        // FlacTag calls this hook. jaudiotagger's AndroidArtwork implementation throws.
        AndroidArtwork art = new AndroidArtwork() {
            @Override public boolean setImageFromData() { return true; }
        };
        art.setBinaryData(bytes);
        art.setMimeType(image.outMimeType);
        art.setWidth(image.outWidth);
        art.setHeight(image.outHeight);
        art.setPictureType(3);
        art.setDescription("");
        return art;
    }

    static boolean hasCover(Tag tag) {
        for (Artwork art : tag.getArtworkList()) {
            if (art.isLinked() || (art.getPictureType() > 0 && art.getPictureType() != 3)) continue;
            byte[] data = art.getBinaryData();
            if (data == null || data.length == 0) continue;
            BitmapFactory.Options image = new BitmapFactory.Options();
            image.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, image);
            if (image.outWidth > 0 && image.outHeight > 0) return true;
        }
        return false;
    }

    static List<byte[]> pictures(Tag tag) throws Exception {
        List<byte[]> result = new ArrayList<>();
        for (Artwork art : tag.getArtworkList()) {
            byte[] data = art.getBinaryData();
            if (!art.isLinked() && data != null && data.length > 0) {
                result.add(java.security.MessageDigest.getInstance("SHA-256").digest(data));
            }
        }
        return result;
    }

    static void verify(List<byte[]> expected, Tag written) throws Exception {
        List<byte[]> actual = pictures(written);
        for (byte[] picture : expected) {
            int i = 0;
            while (i < actual.size() && !Arrays.equals(picture, actual.get(i))) i++;
            if (i == actual.size()) throw new IOException("写回后未找到相同的内嵌封面，原音频已保留");
            actual.remove(i);
        }
    }

    private CoverArt() {}
}
