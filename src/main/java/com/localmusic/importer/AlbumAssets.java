package com.localmusic.importer;

import android.content.ContentResolver;
import android.net.Uri;
import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;

final class AlbumAssets {
    static final int MAX_LRC = 512 * 1024;
    static final String[] COVERS = {"cover.jpg","cover.jpeg","cover.png","folder.jpg","folder.jpeg","folder.png",
            "front.jpg","front.jpeg","front.png"};

    static String lyrics(ContentResolver resolver, AudioFolders.Item item) throws IOException {
        if (item.parentId == null) return "";
        Uri uri = AudioFolders.lyricsUri(resolver, item.uri, item.parentId, item.name);
        if (uri == null) return "";
        byte[] bytes = read(resolver, uri, MAX_LRC);
        String text;
        if (bytes.length >= 2 && ((bytes[0] == -1 && bytes[1] == -2) || (bytes[0] == -2 && bytes[1] == -1))) {
            text = StandardCharsets.UTF_16.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } else {
            try { text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(); }
            catch (CharacterCodingException legacy) {
                text = Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            }
        }
        if (text.indexOf('\0') >= 0) throw new IOException("歌词编码无法识别");
        return LyricsText.normalize(text);
    }

    static byte[] cover(ContentResolver resolver, AudioFolders.Item item) throws IOException {
        if (item.parentId == null) return null;
        List<String> folders = new ArrayList<>();
        folders.add(item.parentId);
        folders.addAll(item.coverParents);
        for (String folder : folders) {
            Uri uri = AudioFolders.sibling(resolver, item.uri, folder, COVERS);
            if (uri != null) {
                byte[] bytes = read(resolver, uri, TagEdit.MAX_COVER_BYTES);
                LocalLibrary.coverBounds(bytes);
                return bytes;
            }
        }
        return null;
    }

    private static byte[] read(ContentResolver resolver, Uri uri, int limit) throws IOException {
        try (InputStream input = resolver.openInputStream(uri)) {
            if (input == null) throw new IOException("无法读取专辑资料");
            return Network.bytes(input, limit);
        }
    }
}
