package com.localmusic.importer;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.os.SystemClock;

import org.jaudiotagger.audio.AudioFile;
import org.jaudiotagger.audio.AudioFileIO;
import org.jaudiotagger.audio.mp3.MP3File;
import org.jaudiotagger.tag.FieldKey;
import org.jaudiotagger.tag.Tag;
import org.jaudiotagger.tag.TagOptionSingleton;
import org.jaudiotagger.tag.flac.FlacTag;
import org.jaudiotagger.tag.id3.ID3v24Tag;
import org.jaudiotagger.tag.images.Artwork;
import org.json.JSONObject;
import org.json.JSONArray;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

final class LocalLibrary {
    interface Progress { void update(String message); }
    enum LyricsOutput { EXPORTED, EXISTS, MISSING }
    static final class Pending extends IOException {
        final boolean retry;
        File draft;
        String audit = "";
        String title = "", artist = "";
        Pending(String message, boolean retry) { super(message); this.retry = retry; }
    }
    private static final String[] FLAC_LYRIC_ALIASES = {
            "UNSYNCEDLYRICS", "UNSYNCED LYRICS", "SYLT", "USLT", "LYRIC", "LYRICSENG"
    };
    private static long lastLyricsRequest;
    private static long lyricsRetryAt;

    static final class Saved {
        final Uri uri;
        final String name;
        final String detail;
        final LyricsOutput lyricsOutput;
        final List<String> remaining = new ArrayList<>();
        boolean lookupUnavailable, instrumental;
        String parentId;

        Saved(Uri uri, String name, String detail) {
            this(uri, name, detail, null);
        }

        Saved(Uri uri, String name, String detail, LyricsOutput lyricsOutput) {
            this.uri = uri;
            this.name = name;
            this.detail = detail;
            this.lyricsOutput = lyricsOutput;
        }
    }

    static Saved enrich(Context context, AudioFolders.Item source, Uri output, boolean fetchLyrics,
                        boolean fetchMetadata, boolean infer, boolean lrcOnly, boolean beside, boolean hosted, Progress progress)
            throws Exception {
        ContentResolver resolver = context.getContentResolver();
        String parentId = beside ? source.parentId : null;
        if (lrcOnly && AudioFolders.lyricsExists(resolver, output, parentId, source.name)) {
            return new Saved(null, source.name, "已保留同名 LRC", LyricsOutput.EXISTS);
        }
        File temp = cacheAudio(context, source);
        try {
            AudioFile audio = readAudio(temp);
            Tag tag = audio.getTagOrCreateAndSetDefault();
            Set<FieldKey> locked = ManualTags.load(context, temp);
            List<String> updated = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            boolean serviceUnavailable = false;
            boolean coverAcquired = false;
            if (infer) {
                String basename = source.name.substring(0, source.name.lastIndexOf('.'));
                String[] parts = basename.split(" - ", 2);
                if (parts.length == 2 && !parts[0].trim().isEmpty() && !parts[1].trim().isEmpty()) {
                    String head = parts[0].trim();
                    if (head.matches("[0-9]{1,3}")) {
                        if (Integer.parseInt(head) > 0) {
                            fill(tag, FieldKey.TRACK, Integer.toString(Integer.parseInt(head)), "曲序", updated, locked);
                        }
                    } else {
                        fill(tag, FieldKey.ARTIST, head, "歌手", updated, locked);
                    }
                    fill(tag, FieldKey.TITLE, parts[1].trim(), "歌名", updated, locked);
                }
            }

            String title = first(tag, FieldKey.TITLE);
            String artist = first(tag, FieldKey.ARTIST);
            String sourceTitle = title;
            String sourceArtist = artist;
            int seconds = (int) Math.round(audio.getAudioHeader().getPreciseTrackLength());
            boolean identifiable = !title.isEmpty() && !artist.isEmpty() && seconds > 0;
            if (fetchMetadata && !lrcOnly && !locked.contains(FieldKey.COVER_ART) && !CoverArt.hasCover(tag)) {
                try {
                    byte[] picture = AlbumAssets.cover(resolver, source);
                    if (picture != null) {
                        tag.addField(CoverArt.artwork(picture));
                        coverAcquired = true;
                        updated.add("目录封面");
                    }
                } catch (Exception unavailable) { checkInterrupted(); notes.add("目录封面无法使用"); }
            }
            if (!lrcOnly && fetchMetadata && needsMetadata(tag, locked)) {
                MusicMetadata matched = null;
                if (identifiable) {
                    progress.update("正在匹配歌曲资料 · " + title);
                    try {
                        boolean credits = first(tag, FieldKey.COMPOSER).isEmpty() || first(tag, FieldKey.LYRICIST).isEmpty();
                        matched = MusicMetadata.find(title, artist, first(tag, FieldKey.ALBUM), seconds, credits);
                    } catch (Exception unavailable) {
                        checkInterrupted();
                        serviceUnavailable = true;
                        notes.add("歌曲资料服务暂不可用");
                    }
                    if (matched != null) {
                        supplement(tag, matched, updated, locked);
                        if (matched.creditsUnavailable) {
                            serviceUnavailable = true;
                            notes.add("词曲作者服务暂不可用");
                        }
                    } else if (!serviceUnavailable) notes.add("未匹配到明确版本");
                } else {
                    notes.add("缺少歌名、歌手或时长，未匹配歌曲资料");
                }
                if (!locked.contains(FieldKey.COVER_ART) && !CoverArt.hasCover(tag)) {
                    progress.update("正在查找专辑封面 · " + source.name);
                    CoverArt.Outcome cover = CoverArt.find(tag, matched);
                    if (cover == CoverArt.Outcome.FOUND) {
                        updated.add("封面");
                        coverAcquired = true;
                    }
                    else {
                        serviceUnavailable |= cover == CoverArt.Outcome.UNAVAILABLE;
                        String message = cover == CoverArt.Outcome.UNAVAILABLE ? "封面查询暂不可用" : "未匹配到本专辑的封面";
                        notes.add(message);
                    }
                }
            }
            if (fetchMetadata && !lrcOnly) {
                if (!locked.contains(FieldKey.ARTIST)) ArtistNames.localize(tag, TagEdit.Field.ARTIST, updated);
                if (!locked.contains(FieldKey.ALBUM_ARTIST)) ArtistNames.localize(tag, TagEdit.Field.ALBUM_ARTIST, updated);
                try {
                    JSONObject recording = RecordingTitles.find(tag, seconds);
                    String originalTitle = RecordingTitles.localTitle(tag, recording);
                    if (!locked.contains(FieldKey.TITLE) && !originalTitle.isEmpty() && !originalTitle.equals(title)) {
                        tag.setField(FieldKey.TITLE, originalTitle);
                        title = originalTitle;
                        updated.add("中文原曲名");
                    }
                    if (recording != null) {
                        MusicMetadata credits = MusicMetadata.verifiedCredits(recording.getString("id"));
                        TagAudit.compare(tag, TagEdit.Field.COMPOSER, credits.composer, false, updated, notes, locked);
                        TagAudit.compare(tag, TagEdit.Field.LYRICIST, credits.lyricist, false, updated, notes, locked);
                        if (credits.composer.isEmpty() || credits.lyricist.isEmpty()) notes.add("词曲署名资料不全");
                    } else notes.add("未核实录音与词曲署名");
                } catch (Exception unavailable) {
                    checkInterrupted();
                    notes.add("录音或词曲资料未能核实");
                }
                if (!locked.contains(FieldKey.COMPOSER)) ArtistNames.localize(tag, TagEdit.Field.COMPOSER, updated);
                if (!locked.contains(FieldKey.LYRICIST)) ArtistNames.localize(tag, TagEdit.Field.LYRICIST, updated);
                try { TagAudit.album(tag, seconds, updated, notes, locked); }
                catch (Exception unavailable) { checkInterrupted(); notes.add("专辑曲目服务暂不可用"); }
                artist = first(tag, FieldKey.ARTIST);
            }
            String lyrics = "";
            if ((fetchLyrics || lrcOnly) && locked.contains(FieldKey.LYRICS)) {
                lyrics = first(tag, FieldKey.LYRICS);
                notes.add("已保留手动歌词");
            } else if (fetchLyrics || lrcOnly) {
                lyrics = prepareLyrics(tag, updated);
                if (!LyricsText.usableTiming(lyrics, seconds)) {
                    try {
                        String local = AlbumAssets.lyrics(resolver, source);
                        if (!local.isEmpty() && (lyrics.isEmpty() || LyricsText.usableTiming(local, seconds))) {
                            tag.setField(FieldKey.LYRICS, local);
                            lyrics = local;
                            updated.add("同名歌词");
                        }
                    } catch (IOException | RuntimeException invalid) { checkInterrupted(); notes.add("同名歌词无法使用"); }
                }
                if (!LyricsText.usableTiming(lyrics, seconds) && !identifiable) {
                    notes.add("缺少歌曲资料，未匹配歌词");
                } else if (!LyricsText.usableTiming(lyrics, seconds)) {
                    progress.update("正在匹配带时间轴的歌词 · " + title);
                    try {
                        JSONObject match = lookup(title, artist, first(tag, FieldKey.ALBUM), seconds);
                        if ((match == null || !match.optBoolean("instrumental") && !LyricsText.usableTiming(
                                LyricsText.normalize(MusicMetadata.value(match, "syncedLyrics")), seconds))
                                && (!sourceTitle.equals(title) || !sourceArtist.equals(artist))) {
                            try {
                                JSONObject alternate = lookup(sourceTitle, sourceArtist, first(tag, FieldKey.ALBUM), seconds);
                                if (alternate != null && (match == null || LyricsText.usableTiming(
                                        LyricsText.normalize(MusicMetadata.value(alternate, "syncedLyrics")), seconds))) match = alternate;
                            } catch (IOException unavailable) {
                                checkInterrupted();
                                if (match == null) throw unavailable;
                            }
                        }
                        if (match != null && match.optBoolean("instrumental")) notes.add("纯音乐");
                        if (match != null && !match.optBoolean("instrumental")) {
                            String synced = LyricsText.normalize(MusicMetadata.value(match, "syncedLyrics"));
                            String plain = LyricsText.normalize(MusicMetadata.value(match, "plainLyrics"));
                            String preferred = LyricsText.usableTiming(synced, seconds) ? synced : lyrics.isEmpty() ? plain : lyrics;
                            if (!preferred.equals(lyrics)) {
                                lyrics = preferred;
                                tag.setField(FieldKey.LYRICS, lyrics);
                                updated.add("歌词");
                            }
                        }
                        if (lyrics.isEmpty() && (match == null || !match.optBoolean("instrumental"))) {
                            notes.add("未匹配到歌词");
                        }
                    } catch (IOException error) {
                        checkInterrupted();
                        serviceUnavailable = true;
                        notes.add("歌词服务暂不可用");
                    }
                }
            }
            if (lrcOnly) {
                if (lyrics.isEmpty()) {
                    return new Saved(null, source.name, String.join(" · ", notes), LyricsOutput.MISSING);
                }
                boolean exported = AudioFolders.writeLyrics(resolver, output, parentId, source.name, lyrics);
                if (!exported) return new Saved(null, source.name, "已保留同名 LRC", LyricsOutput.EXISTS);
                notes.add(0, LyricsText.usableTiming(lyrics, seconds) ? "已保存 LRC · 带时间轴" : "已保存 LRC · 无可靠时间轴");
                return new Saved(null, source.name, String.join(" · ", notes), LyricsOutput.EXPORTED);
            }
            List<String> gaps = importantGaps(tag, fetchMetadata, fetchLyrics, seconds, notes.contains("纯音乐"), locked);
            if (!gaps.isEmpty()) {
                Pending decision = new Pending(String.join("、", gaps), serviceUnavailable);
                decision.title = first(tag, FieldKey.TITLE);
                decision.artist = String.join(" / ", ArtistNames.values(tag, FieldKey.ARTIST));
                decision.audit = String.join(" · ", notes);
                decision.draft = ReviewDraft.write(context, tag, coverAcquired);
                throw decision;
            }
            checkInterrupted();
            if (!updated.isEmpty()) {
                List<byte[]> pictures = CoverArt.pictures(tag);
                java.util.EnumMap<TagEdit.Field,List<String>> expected = TagAudit.snapshot(tag);
                AudioFileIO.write(audio);
                tag = readAudio(temp).getTagOrCreateAndSetDefault();
                CoverArt.verify(pictures, tag);
                TagAudit.verify(expected, tag);
            }
            if (hosted && fetchMetadata && !locked.contains(FieldKey.COVER_ART) && !CoverArt.hasCover(tag))
                throw new Pending("写入后未读到专辑封面", false);
            if (!updated.isEmpty()) notes.add(0, "已更新 " + String.join("、", updated));
            if (notes.isEmpty() && lyrics.isEmpty()) notes.add("已保留现有标签");
            List<String> remaining = new ArrayList<>();
            List<String> missing = fetchMetadata ? missingFields(tag, fetchLyrics, locked) : new ArrayList<>();
            if (fetchLyrics && !fetchMetadata && !locked.contains(FieldKey.LYRICS) && lyrics.isEmpty()
                    && !notes.contains("纯音乐")) missing.add("歌词");
            if (notes.contains("纯音乐")) missing.remove("歌词");
            if (!missing.isEmpty()) {
                remaining.addAll(missing);
                notes.add("仍缺 " + String.join("、", missing));
            }
            progress.update("正在保存 · " + source.name);
            ManualTags.remember(context, temp, locked);
            Uri saved = AudioFolders.saveVerified(resolver, temp, output, source.name, source.extension);
            if (!lyrics.isEmpty()) {
                try {
                    String publishedName = AudioFolders.fromUri(resolver, saved).name;
                    boolean exported = AudioFolders.writeLyrics(resolver, output, null, publishedName, lyrics);
                    notes.add(!exported ? "已保留同名 LRC"
                            : LyricsText.usableTiming(lyrics, seconds) ? "同名 LRC · 带时间轴" : "同名 LRC · 无可靠时间轴");
                } catch (IOException | RuntimeException error) {
                    remaining.add("同名 LRC");
                    notes.add("未能保存同名 LRC");
                }
            }
            Saved result = new Saved(saved, source.name, String.join(" · ", notes));
            result.parentId = AudioFolders.directoryId(output);
            result.remaining.addAll(remaining);
            result.lookupUnavailable = serviceUnavailable;
            result.instrumental = notes.contains("纯音乐");
            return result;
        } finally {
            temp.delete();
        }
    }

    static boolean publishedCover(Context context, Uri uri) throws Exception {
        File temp = cacheAudio(context, AudioFolders.fromUri(context.getContentResolver(), uri));
        try {
            return ManualTags.load(context, temp).contains(FieldKey.COVER_ART)
                    || CoverArt.hasCover(readAudio(temp).getTagOrCreateAndSetDefault());
        } finally { temp.delete(); }
    }

    static List<String> importantGaps(Tag tag, boolean metadata, boolean lyrics, int seconds, boolean instrumental, Set<FieldKey> locked) throws Exception {
        List<String> missing = new ArrayList<>();
        if (metadata) {
            for (TagEdit.Field field : new TagEdit.Field[]{TagEdit.Field.TITLE, TagEdit.Field.ARTIST, TagEdit.Field.ALBUM}) {
                if (!locked.contains(field.key) && first(tag, field.key).isEmpty()) missing.add(field.label);
            }
            if (!locked.contains(FieldKey.COVER_ART) && !CoverArt.hasCover(tag)) missing.add("封面");
        }
        if (lyrics && !instrumental && !locked.contains(FieldKey.LYRICS)) {
            String value = LyricsText.normalize(first(tag, FieldKey.LYRICS));
            if (value.isEmpty()) missing.add("歌词");
            else if (!LyricsText.usableTiming(value, seconds)) missing.add("歌词时间轴");
        }
        return missing;
    }

    static List<String> savedGaps(Context context, AudioFolders.Item file, boolean metadata, boolean lyrics) throws Exception {
        return savedGaps(context, file, metadata, lyrics, false, false);
    }

    static List<String> savedGaps(Context context, AudioFolders.Item file, boolean metadata, boolean lyrics,
                                  boolean extended, boolean instrumental) throws Exception {
        File temp = cacheAudio(context, file);
        try {
            AudioFile audio = readAudio(temp);
            Tag tag = audio.getTagOrCreateAndSetDefault();
            Set<FieldKey> locked = ManualTags.load(context, temp);
            List<String> gaps = importantGaps(tag, metadata, lyrics,
                    (int)Math.round(audio.getAudioHeader().getPreciseTrackLength()), instrumental, locked);
            if (extended && metadata) {
                for (String field : missingFields(tag, lyrics && !instrumental, locked))
                    if (!gaps.contains(field)) gaps.add(field);
            }
            return gaps;
        } finally { temp.delete(); }
    }

    static TagEdit.Snapshot readTags(Context context, AudioFolders.Item source) throws Exception {
        File temp = cacheAudio(context, source);
        try {
            AudioFile audio = readAudio(temp);
            Tag tag = audio.getTagOrCreateAndSetDefault();
            TagEdit.Snapshot snapshot = new TagEdit.Snapshot();
            snapshot.sourceDigest = ManualTags.key(temp);
            snapshot.seconds = (int) Math.round(audio.getAudioHeader().getPreciseTrackLength());
            for (TagEdit.Field field : TagEdit.Field.values()) {
                String value = ArtistNames.isCredit(field) ? String.join(" / ", ArtistNames.values(tag, field.key)) : first(tag, field.key);
                snapshot.values.put(field, value);
            }
            snapshot.values.put(TagEdit.Field.LYRICS, prepareLyrics(tag, new ArrayList<>()));
            Artwork cover = tag.getFirstArtwork();
            if (cover != null && cover.getBinaryData() != null
                    && cover.getBinaryData().length <= TagEdit.MAX_COVER_BYTES) {
                snapshot.cover = cover.getBinaryData();
            }
            return snapshot;
        } finally {
            temp.delete();
        }
    }

    static Saved saveTags(Context context, AudioFolders.Item source, Uri output, TagEdit edits) throws Exception {
        return saveTags(context, source, output, edits, false);
    }

    static Saved saveTags(Context context, AudioFolders.Item source, Uri output, TagEdit edits, boolean inPlace) throws Exception {
        File temp = cacheAudio(context, source);
        File backup = null;
        TagUndo undo = null;
        try {
            if (edits.sourceDigest != null && !edits.sourceDigest.equals(ManualTags.key(temp)))
                throw new IOException("打开编辑器后原文件已变更，请重新读取标签");
            Set<FieldKey> locked = ManualTags.load(context, temp);
            locked.addAll(edits.manual);
            if (inPlace) {
                backup = File.createTempFile("original-", "." + source.extension, context.getCacheDir());
                java.nio.file.Files.copy(temp.toPath(), backup.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            AudioFile audio = readAudio(temp);
            Tag tag = audio.getTagOrCreateAndSetDefault();
            List<String> updated = new ArrayList<>();
            for (Map.Entry<TagEdit.Field, String> change : edits.values.entrySet()) {
                TagEdit.Field field = change.getKey();
                String value = field == TagEdit.Field.LYRICS ? LyricsText.normalize(change.getValue()) : change.getValue();
                if (field == TagEdit.Field.LYRICS && tag instanceof FlacTag) {
                    for (String alias : FLAC_LYRIC_ALIASES) tag.deleteField(alias);
                }
                List<String> credit = edits.credits.get(field);
                if (credit != null && value.equals(String.join(" / ", credit))) ArtistNames.write(tag, field.key, credit);
                else if (value.isEmpty()) tag.deleteField(field.key);
                else tag.setField(field.key, value);
                updated.add(value.isEmpty() ? "清空" + field.label : field.label);
            }
            if (edits.clearCover || edits.replacementCover != null) {
                Artwork cover = edits.replacementCover == null ? null : CoverArt.artwork(edits.replacementCover);
                tag.deleteArtworkField();
                if (cover != null) tag.addField(cover);
                updated.add(cover == null ? "清空封面" : "封面");
            }
            if (!locked.contains(FieldKey.LYRICS) && !edits.values.containsKey(TagEdit.Field.LYRICS)) prepareLyrics(tag, updated);
            checkInterrupted();
            List<byte[]> pictures = CoverArt.pictures(tag);
            java.util.EnumMap<TagEdit.Field,List<String>> expected = TagAudit.snapshot(tag);
            if (!updated.isEmpty()) AudioFileIO.write(audio);
            Tag written = readAudio(temp).getTagOrCreateAndSetDefault();
            CoverArt.verify(pictures, written);
            TagAudit.verify(expected, written);
            ContentResolver resolver = context.getContentResolver();
            ManualTags.remember(context, temp, locked);
            Uri saved;
            if (inPlace) {
                undo = TagUndo.prepare(context, source, backup, temp);
                AudioFolders.replaceVerified(context, source.uri, backup, temp, source.name);
                saved = source.uri;
            } else saved = AudioFolders.saveVerified(resolver, temp, output, source.name, source.extension);
            String detail = updated.isEmpty() ? "已保留现有标签" : "已更新 " + String.join("、", updated);
            String lyrics = LyricsText.normalize(first(tag, FieldKey.LYRICS));
            boolean changedLyrics = edits.values.containsKey(TagEdit.Field.LYRICS);
            String publishedName = source.name;
            String parentId = inPlace ? (source.parentId == null && DocumentsContract.isTreeUri(source.uri)
                    ? DocumentsContract.getTreeDocumentId(source.uri) : source.parentId) : AudioFolders.directoryId(output);
            if (!inPlace) {
                try { publishedName = AudioFolders.fromUri(resolver, saved).name; }
                catch (IOException | RuntimeException unreadable) { publishedName = null; }
            }
            Uri lyricsTree = inPlace ? source.uri : output;
            if (publishedName != null && (!lyrics.isEmpty() || inPlace && changedLyrics)) {
                try {
                    Uri existing = inPlace && changedLyrics
                            ? AudioFolders.lyricsUri(resolver, lyricsTree, parentId, publishedName) : null;
                    if (existing != null) {
                        undo.beforeLyrics(existing);
                        replaceLyrics(context, existing, lyrics, publishedName.substring(0, publishedName.lastIndexOf('.')) + ".lrc");
                        undo.changedLyrics(existing, lyrics, parentId);
                        detail += " · 已更新同名 LRC";
                    } else if (!lyrics.isEmpty()) {
                        boolean created = AudioFolders.writeLyrics(resolver, lyricsTree, parentId, publishedName, lyrics);
                        if (created && undo != null) undo.changedLyrics(AudioFolders.lyricsUri(resolver, lyricsTree, parentId, publishedName), lyrics, parentId);
                        detail += created ? " · 已保存同名 LRC" : " · 已保留同名 LRC";
                    }
                } catch (Exception failure) {
                    detail += " · 未能保存同名 LRC：" + failure.getMessage();
                }
            }
            if (publishedName == null && !lyrics.isEmpty()) detail += " · 无法核实副本名称并保存同名 LRC";
            if (undo != null) undo.commit();
            Saved result = new Saved(saved, publishedName == null ? source.name : publishedName,
                    (inPlace ? "已覆盖原副本 · " : "已添加新副本 · ") + detail);
            result.parentId = parentId;
            return result;
        } finally {
            temp.delete();
            if (backup != null) backup.delete();
            if (undo != null) undo.discard();
        }
    }

    private static void replaceLyrics(Context context, Uri uri, String lyrics, String name) throws Exception {
        File old = File.createTempFile("old-lyrics-", ".lrc", context.getCacheDir());
        File next = File.createTempFile("new-lyrics-", ".lrc", context.getCacheDir());
        try {
            try (InputStream in = context.getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(old)) {
                if (in == null) throw new IOException("无法读取 LRC");
                Network.copy(in, out, 10 * 1024 * 1024);
            }
            java.nio.file.Files.write(next.toPath(), (lyrics + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            AudioFolders.replaceVerified(context, uri, old, next, name);
        } finally { old.delete(); next.delete(); }
    }

    private static File cacheAudio(Context context, AudioFolders.Item source) throws IOException {
        File temp = File.createTempFile("tags-", "." + source.extension, context.getCacheDir());
        try {
            try (InputStream in = context.getContentResolver().openInputStream(source.uri);
                 FileOutputStream out = new FileOutputStream(temp)) {
                if (in == null) throw new IOException("无法读取音频文件");
                Network.copy(in, out, AudioFolders.MAX_FILE);
            }
            return temp;
        } catch (IOException | RuntimeException failure) {
            temp.delete();
            throw failure;
        }
    }

    private static AudioFile readAudio(File file) throws Exception {
        TagOptionSingleton.getInstance().setAndroid(true);
        AudioFile audio = AudioFileIO.read(file);
        if (audio instanceof MP3File) {
            MP3File mp3 = (MP3File) audio;
            if (!mp3.hasID3v2Tag()) {
                mp3.setID3v2Tag(mp3.hasID3v1Tag() ? new ID3v24Tag(mp3.getID3v1Tag()) : new ID3v24Tag());
            }
            audio.setTag(mp3.getID3v2Tag());
        }
        return audio;
    }

    private static String first(Tag tag, FieldKey field) throws Exception {
        String value = tag.getFirst(field);
        return value == null ? "" : value.trim();
    }

    private static void fill(Tag tag, FieldKey field, String value, String label, List<String> updated, Set<FieldKey> locked) throws Exception {
        if (locked.contains(field) || value.isEmpty() || !first(tag, field).isEmpty()) return;
        tag.setField(field, value);
        updated.add(label);
    }

    private static String prepareLyrics(Tag tag, List<String> updated) throws Exception {
        String original = tag.getFirst(FieldKey.LYRICS);
        if (original == null) original = "";
        String preferred = LyricsText.normalize(original);
        boolean changed = false;
        if (tag instanceof FlacTag) {
            FlacTag flac = (FlacTag) tag;
            for (String field : FLAC_LYRIC_ALIASES) {
                String value = flac.getFirst(field);
                if (value == null || value.isEmpty()) continue;
                String cleaned = LyricsText.normalize(value);
                if (!cleaned.isEmpty() && !value.equals(cleaned)) {
                    flac.setField(field, cleaned);
                    changed = true;
                }
                if (preferred.isEmpty() || !LyricsText.timed(preferred) && LyricsText.timed(cleaned)) preferred = cleaned;
            }
        }
        if (!preferred.isEmpty() && !preferred.equals(original)) {
            tag.setField(FieldKey.LYRICS, preferred);
            changed = true;
        }
        if (changed) updated.add("歌词排版");
        return preferred;
    }

    private static boolean needsMetadata(Tag tag, Set<FieldKey> locked) throws Exception {
        for (FieldKey key : new FieldKey[]{FieldKey.ALBUM, FieldKey.ALBUM_ARTIST, FieldKey.YEAR, FieldKey.TRACK,
                FieldKey.DISC_NO, FieldKey.GENRE, FieldKey.COMPOSER, FieldKey.LYRICIST}) {
            if (!locked.contains(key) && first(tag, key).isEmpty()) return true;
        }
        return !locked.contains(FieldKey.COVER_ART) && !CoverArt.hasCover(tag);
    }

    private static List<String> missingFields(Tag tag, boolean lyrics, Set<FieldKey> locked) throws Exception {
        List<String> missing = new ArrayList<>();
        for (TagEdit.Field field : TagEdit.Field.values()) {
            if (locked.contains(field.key) || field == TagEdit.Field.COMMENT || (!lyrics && field == TagEdit.Field.LYRICS)) continue;
            if (first(tag, field.key).isEmpty()) missing.add(field.label);
        }
        if (!locked.contains(FieldKey.COVER_ART) && !CoverArt.hasCover(tag)) missing.add("封面");
        return missing;
    }

    private static void supplement(Tag tag, MusicMetadata metadata, List<String> updated, Set<FieldKey> locked) throws Exception {
        fill(tag, FieldKey.ALBUM, metadata.album, "专辑", updated, locked);
        fill(tag, FieldKey.ALBUM_ARTIST, metadata.albumArtist, "专辑歌手", updated, locked);
        fill(tag, FieldKey.YEAR, metadata.year, "发行年份", updated, locked);
        fill(tag, FieldKey.TRACK, metadata.track, "曲序", updated, locked);
        fill(tag, FieldKey.DISC_NO, metadata.disc, "碟号", updated, locked);
        fill(tag, FieldKey.GENRE, metadata.genre, "流派", updated, locked);
        fill(tag, FieldKey.COMPOSER, metadata.composer, "作曲家", updated, locked);
        fill(tag, FieldKey.LYRICIST, metadata.lyricist, "作词家", updated, locked);
    }

    static BitmapFactory.Options coverBounds(byte[] bytes) throws IOException {
        BitmapFactory.Options image = new BitmapFactory.Options();
        image.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, image);
        if (image.outWidth <= 0 || image.outHeight <= 0
                || !("image/jpeg".equals(image.outMimeType) || "image/png".equals(image.outMimeType))) {
            throw new IOException("请选择 JPEG 或 PNG 封面");
        }
        return image;
    }

    private static JSONObject lookup(String title, String artist, String album, int duration) throws Exception {
        if (duration < 1 || duration > 3600) return null;
        List<String[]> forms = new ArrayList<>();
        forms.add(new String[]{title, artist, album});
        for (boolean traditional : new boolean[]{true, false}) {
            String alternateTitle = MusicMetadata.chineseForm(title, traditional);
            String alternateArtist = MusicMetadata.chineseForm(artist, traditional);
            String alternateAlbum = MusicMetadata.chineseForm(album, traditional);
            if (title.equals(alternateTitle) && artist.equals(alternateArtist) && album.equals(alternateAlbum)) continue;
            boolean duplicate = false;
            for (String[] form : forms) {
                if (form[0].equals(alternateTitle) && form[1].equals(alternateArtist) && form[2].equals(alternateAlbum)) duplicate = true;
            }
            if (!duplicate) forms.add(new String[]{alternateTitle, alternateArtist, alternateAlbum});
        }
        JSONObject fallback = null;
        try {
            for (String[] form : forms) {
                checkInterrupted();
                JSONObject match = lookupExact(form[0], form[1], form[2], duration);
                if (match == null) continue;
                if (LyricsText.usableTiming(LyricsText.normalize(MusicMetadata.value(match, "syncedLyrics")), duration)) return match;
                if (fallback == null || MusicMetadata.value(fallback, "plainLyrics").isEmpty()) fallback = match;
            }
            for (String[] form : forms) {
                checkInterrupted();
                JSONArray matches = (JSONArray) requestLyrics("https://lrclib.net/api/search?track_name="
                        + Network.encoded(form[0]) + "&artist_name=" + Network.encoded(form[1]), true);
                List<LyricsMatch.Candidate> candidates = new ArrayList<>();
                for (int i = 0; i < matches.length(); i++) {
                    JSONObject item = matches.optJSONObject(i);
                    if (item == null || item.optBoolean("instrumental")) continue;
                    candidates.add(new LyricsMatch.Candidate(i,
                            MusicMetadata.normalized(MusicMetadata.value(item, "trackName")),
                            MusicMetadata.normalized(MusicMetadata.value(item, "artistName")),
                            MusicMetadata.normalized(MusicMetadata.value(item, "albumName")),
                            item.optDouble("duration", -1000), LyricsText.normalize(MusicMetadata.value(item, "syncedLyrics"))));
                }
                int selected = LyricsMatch.select(candidates, MusicMetadata.normalized(title),
                        MusicMetadata.normalized(artist), MusicMetadata.normalized(album), duration);
                if (selected >= 0) return matches.getJSONObject(selected);
            }
        } catch (IOException unavailable) {
            checkInterrupted();
            if (fallback == null) throw unavailable;
        }
        return fallback;
    }

    private static JSONObject lookupExact(String title, String artist, String album, int duration) throws Exception {
        String address = "https://lrclib.net/api/get?track_name=" + Network.encoded(title)
                + "&artist_name=" + Network.encoded(artist) + "&album_name=" + Network.encoded(album)
                + "&duration=" + duration;
        JSONObject match;
        try {
            match = (JSONObject) requestLyrics(address, false);
        } catch (Network.HttpError error) {
            if (error.status == 404) return null;
            throw error;
        }
        return Math.abs(match.optDouble("duration", -1000) - duration) <= 2
                && LyricsMatch.sameName(MusicMetadata.normalized(title), MusicMetadata.normalized(MusicMetadata.value(match, "trackName")))
                && LyricsMatch.sameName(MusicMetadata.normalized(artist), MusicMetadata.normalized(MusicMetadata.value(match, "artistName")))
                && (album.isEmpty() || MusicMetadata.same(album, MusicMetadata.value(match, "albumName")))
                ? match : null;
    }

    private static synchronized Object requestLyrics(String address, boolean list) throws Exception {
        long now = SystemClock.elapsedRealtime();
        if (now < lyricsRetryAt) throw new IOException("歌词服务暂不可用");
        long wait = lastLyricsRequest == 0 ? 0 : lastLyricsRequest + 750 - now;
        if (wait > 0) {
            try {
                Thread.sleep(wait);
            } catch (InterruptedException cancelled) {
                Thread.currentThread().interrupt();
                checkInterrupted();
            }
        }
        checkInterrupted();
        lastLyricsRequest = SystemClock.elapsedRealtime();
        try {
            return list ? Network.jsonArray(address) : Network.json(address, null, null);
        } catch (Network.HttpError error) {
            if (error.status == 429 || error.status == 503) {
                long seconds = error.retryAfterSeconds > 0 ? error.retryAfterSeconds : error.status == 429 ? 60 : 1;
                long millis = seconds * 1000;
                lyricsRetryAt = SystemClock.elapsedRealtime() + millis
                        + ThreadLocalRandom.current().nextLong(millis / 5 + 1);
            }
            throw error;
        }
    }

    static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new IOException("任务已取消");
    }

    private LocalLibrary() {}
}
