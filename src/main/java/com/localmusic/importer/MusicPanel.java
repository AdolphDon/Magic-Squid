package com.localmusic.importer;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.*;

final class MusicPanel {
    static final int INK = 0xff202b36, MUTED = 0xff586773, TEAL = 0xff006c60, MINT = 0xffe7f4ef;
    static final int LINE = 0xffe2e8e9, AMBER = 0xff805414;
    static int dp(Context c, int amount) { return Math.round(c.getResources().getDisplayMetrics().density * amount); }
    static TextView label(Context c, String value, int size, int color, boolean bold) {
        TextView view = new TextView(c);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        return view;
    }
    static LinearLayout column(Context c, int horizontal, int vertical) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c,horizontal),dp(c,vertical),dp(c,horizontal),dp(c,vertical));
        return box;
    }
    static LinearLayout header(Context c,String title,String subtitle) {
        LinearLayout box = column(c,20,14);
        box.addView(label(c,title,20,INK,true));
        if (!subtitle.isEmpty()) {
            TextView sub = label(c,subtitle,13,MUTED,false);
            sub.setPadding(0,dp(c,3),0,0);
            sub.setMaxLines(2);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            box.addView(sub);
        }
        return box;
    }
    static void surface(android.view.View view,int color) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(view.getContext(),8));
        view.setBackground(shape);
    }
    static void style(AlertDialog dialog) {
        Context c = dialog.getContext();
        for (int role : new int[]{AlertDialog.BUTTON_NEGATIVE,AlertDialog.BUTTON_NEUTRAL,AlertDialog.BUTTON_POSITIVE}) {
            Button button = dialog.getButton(role);
            if (button == null || button.getVisibility() != android.view.View.VISIBLE) continue;
            button.setTextColor(new android.content.res.ColorStateList(
                    new int[][]{{-android.R.attr.state_enabled},{}},
                    new int[]{0xff707a80, role == AlertDialog.BUTTON_POSITIVE ? TEAL : MUTED}));
            button.setMinHeight(dp(c,48));
        }
    }
    static LinearLayout line(Context c, String left, String right, int color) {
        LinearLayout row = new LinearLayout(c);
        row.setPadding(0,dp(c,3),0,dp(c,3));
        row.setGravity(Gravity.TOP);
        TextView prefix = label(c,left,13,color,true);
        prefix.setTypeface(Typeface.MONOSPACE);
        row.addView(prefix,new LinearLayout.LayoutParams(dp(c,76),-2));
        row.addView(label(c,right,15,INK,false),new LinearLayout.LayoutParams(0,-2,1));
        return row;
    }
    static void divider(LinearLayout section) {
        android.view.View rule = new android.view.View(section.getContext());
        rule.setBackgroundColor(LINE);
        section.addView(rule,new LinearLayout.LayoutParams(-1,1));
    }
}
