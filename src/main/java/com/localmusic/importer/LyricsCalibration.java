package com.localmusic.importer;

import android.app.Activity;
import android.app.AlertDialog;
import android.media.MediaPlayer;
import android.net.Uri;
import android.widget.*;
import java.util.*;

final class LyricsCalibration {
    private final String original;
    private final int seconds;
    private final EditText editor;
    private final Activity activity;
    private final MediaPlayer player = new MediaPlayer();
    private final List<Integer> positions = new ArrayList<>();
    private final ArrayAdapter<String> rows;
    private final TextView status;
    private int delta;
    private boolean ready;
    private final List<Integer> lyricLines = new ArrayList<>();
    private final String[] rawLines;
    private final List<Integer> marks = new ArrayList<>();
    private final boolean recording;
    private AlertDialog dialog;

    LyricsCalibration(Activity activity, EditText editor, int seconds) {
        this.activity = activity;
        this.editor = editor;
        this.seconds = seconds;
        original = LyricsText.normalize(editor.getText().toString());
        rawLines = original.split("\n",-1);
        for (int i=0; i<rawLines.length; i++) if (LyricsText.lyricLine(rawLines[i])) lyricLines.add(i);
        recording = LyricsText.cues(original).isEmpty();
        rows = new ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1) {
            @Override public android.view.View getView(int index, android.view.View recycled, android.view.ViewGroup parent) {
                String[] parts = getItem(index).split("   ",2);
                LinearLayout row = MusicPanel.line(activity,parts[0],parts.length > 1 ? parts[1] : "",MusicPanel.TEAL);
                int vertical = MusicPanel.dp(activity,12);
                row.setPadding(MusicPanel.dp(activity,8),vertical,MusicPanel.dp(activity,8),vertical);
                if (recording && marks.size() == index) MusicPanel.surface(row,MusicPanel.MINT);
                return row;
            }
        };
        status = new TextView(activity);
        status.setGravity(android.view.Gravity.CENTER);
        status.setTextSize(16);
        status.setTextColor(MusicPanel.TEAL);
        status.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
        status.setPadding(0,MusicPanel.dp(activity,12),0,MusicPanel.dp(activity,12));
        MusicPanel.surface(status,MusicPanel.MINT);
    }

    void show(Uri uri, String name) {
        LinearLayout form = MusicPanel.column(activity,16,0);
        form.addView(status);
        LinearLayout controls = new LinearLayout(activity);
        form.addView(controls);
        Button earlier = control(controls, recording ? "撤回打点" : "提前 0.5 秒");
        Button play = control(controls, "试听");
        Button later = control(controls, recording ? "本句打点" : "延后 0.5 秒");
        play.setEnabled(false);
        ListView list = new ListView(activity);
        list.setDivider(new android.graphics.drawable.ColorDrawable(MusicPanel.LINE));
        list.setDividerHeight(1);
        list.setAdapter(rows);
        render();
        int available = activity.getResources().getDisplayMetrics().heightPixels;
        form.addView(list, new LinearLayout.LayoutParams(-1, Math.min((int)(available * 0.43),
                MusicPanel.dp(activity,Math.max(2,Math.min(rows.getCount(),12)) * 52))));
        earlier.setOnClickListener(v -> {
            if (recording) {
                if (!marks.isEmpty()) marks.remove(marks.size()-1);
            } else delta -= 500;
            render();
        });
        later.setOnClickListener(v -> {
            if (recording) {
                if (!ready || marks.size() >= lyricLines.size()) return;
                if (!player.isPlaying()) { Toast.makeText(activity,"请先点击试听",Toast.LENGTH_SHORT).show(); return; }
                int ms = player.getCurrentPosition();
                if (!marks.isEmpty() && ms <= marks.get(marks.size()-1)) {
                    Toast.makeText(activity,"时间点须晚于上一句",Toast.LENGTH_SHORT).show(); return;
                }
                marks.add(ms);
                list.smoothScrollToPosition(Math.min(marks.size(),lyricLines.size()-1));
            } else delta += 500;
            render();
        });
        list.setOnItemClickListener((p,v,i,id) -> {
            if (ready && i < positions.size()) {
                player.seekTo(positions.get(i), MediaPlayer.SEEK_CLOSEST);
                player.start();
                play.setText("暂停");
            }
        });
        play.setOnClickListener(v -> {
            if (!ready) return;
            if (player.isPlaying()) { player.pause(); play.setText("试听"); }
            else { player.start(); play.setText("暂停"); }
        });
        dialog = new AlertDialog.Builder(activity).setCustomTitle(MusicPanel.header(activity,"歌词校准",name)).setView(form)
                .setNegativeButton("返回", null).setPositiveButton("应用到草稿", (d,w) -> {
                    if (recording && !marks.isEmpty()) {
                        String[] timed = rawLines.clone();
                        for (int i=0; i<marks.size(); i++) timed[lyricLines.get(i)] = LyricsText.stamp(marks.get(i)) + timed[lyricLines.get(i)];
                        editor.setText(String.join("\n",timed));
                    } else if (delta != 0) editor.setText(LyricsText.shift(original, delta, seconds));
                }).create();
        dialog.setOnDismissListener(d -> { ready = false; player.release(); });
        dialog.show();
        MusicPanel.style(dialog);
        if (recording) dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
        android.util.DisplayMetrics display = activity.getResources().getDisplayMetrics();
        dialog.getWindow().setLayout(Math.min(MusicPanel.dp(activity,520),display.widthPixels - MusicPanel.dp(activity,20)),
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        try {
            player.setOnPreparedListener(p -> { ready = true; play.setEnabled(true); });
            player.setOnCompletionListener(p -> play.setText("试听"));
            player.setOnErrorListener((p,a,b) -> { ready = false; play.setEnabled(false); play.setText("无法试听"); return true; });
            player.setDataSource(activity, uri);
            player.prepareAsync();
        } catch (Exception unavailable) { play.setText("无法试听"); }
    }

    void close() { if (dialog != null && dialog.isShowing()) dialog.dismiss(); }

    private Button control(LinearLayout bar, String label) {
        Button button = new Button(activity, null, android.R.attr.borderlessButtonStyle);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(MusicPanel.TEAL);
        button.setMinimumWidth(0);
        button.setMinWidth(0);
        bar.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    private void render() {
        positions.clear();
        rows.clear();
        if (recording) {
            status.setText("逐行打点   " + marks.size() + " / " + lyricLines.size());
            positions.addAll(marks);
            for (int i=0; i<lyricLines.size(); i++) rows.add((i < marks.size() ? LyricsText.stamp(marks.get(i))
                    : i == marks.size() ? "当前句" : "待打点") + "   " + rawLines[lyricLines.get(i)]);
            if (dialog != null) dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(!marks.isEmpty() && marks.size() == lyricLines.size());
            return;
        }
        status.setText(String.format(Locale.ROOT, "整体偏移  %+.1f 秒", delta / 1000.0));
        for (Map.Entry<Integer,String> cue : LyricsText.cues(LyricsText.shift(original, delta, seconds)).entrySet()) {
            int ms = cue.getKey();
            positions.add(ms);
            rows.add(String.format(Locale.ROOT, "%02d:%02d.%03d   %s", ms/60000, ms/1000%60, ms%1000, cue.getValue()));
        }
    }
}
