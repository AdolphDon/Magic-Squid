package com.localmusic.importer;

import org.jaudiotagger.audio.AudioFile;
import org.jaudiotagger.audio.flac.FlacFileReader;
import org.jaudiotagger.audio.flac.FlacFileWriter;
import org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.flac.FlacTag;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

final class FlacTags {
    final AudioFile audio;
    final FlacTag tag;
    private boolean dirty;

    FlacTags(File file) throws Exception {
        try (RandomAccessFile stream = new RandomAccessFile(file, "r")) {
            if (stream.length() < 43 || stream.readInt() != 0x664C6143) {
                throw new IOException("文件不是有效的 FLAC");
            }
        }
        audio = new FlacFileReader().read(file);
        tag = (FlacTag) audio.getTag();
    }

    String get(FieldKey key) {
        return tag.getFirst(key).trim();
    }

    int duration() {
        return (int) Math.round(audio.getAudioHeader().getPreciseTrackLength());
    }

    void fill(TrackInfo data) throws Exception {
        fill(FieldKey.TITLE, data.title);
        fill(FieldKey.ARTIST, data.artist);
        fill(FieldKey.ALBUM, data.album);
        fill(FieldKey.ALBUM_ARTIST, data.albumArtist);
        fill(FieldKey.YEAR, data.date);
        if (data.track > 0) fill(FieldKey.TRACK, Integer.toString(data.track));
        if (data.disc > 0) fill(FieldKey.DISC_NO, Integer.toString(data.disc));
    }

    private void fill(FieldKey key, String value) throws Exception {
        if (get(key).isEmpty() && !value.isEmpty()) {
            tag.setField(key, value);
            dirty = true;
        }
    }

    boolean hasLyrics() {
        if (!get(FieldKey.LYRICS).isEmpty()) return true;
        // Read legacy spellings as Lyrico does before adding a new lyrics field.
        for (String name : new String[]{"UNSYNCED LYRICS", "USLT", "LYRIC", "LYRICSENG"}) {
            if (!tag.getFirst(name).trim().isEmpty()) return true;
        }
        return false;
    }

    void setLyrics(String lyrics) throws Exception {
        if (!hasLyrics()) fill(FieldKey.LYRICS, lyrics);
    }

    boolean hasCover() {
        for (MetadataBlockDataPicture picture : tag.getImages()) {
            if (picture.getPictureType() == 3) return true;
        }
        return false;
    }

    void setCover(byte[] data, String mime, int width, int height) {
        if (!hasCover()) {
            tag.getImages().add(new MetadataBlockDataPicture(data, 3, mime, "", width, height, 24, 0));
            dirty = true;
        }
    }

    void save() throws Exception {
        if (dirty) new FlacFileWriter().write(audio);
    }
}
