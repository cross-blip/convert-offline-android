package org.offlineconvert.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class NativeUi {
    private final Context context;
    final int background, surface, text, muted, border, accent, accentSurface, onAccent, disabled;

    NativeUi(Context context) {
        this.context = context;
        boolean night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        background = night ? 0xff121418 : 0xfff5f7fa;
        surface = night ? 0xff1c2027 : Color.WHITE;
        text = night ? 0xfff0f3f8 : 0xff152237;
        muted = night ? 0xffb0bccd : 0xff50617a;
        border = night ? 0xff3b4658 : 0xffdbe3ee;
        accent = night ? 0xffa7c8ff : 0xff174cae;
        accentSurface = night ? 0xff21334e : 0xffe8f0ff;
        onAccent = night ? 0xff102a50 : Color.WHITE;
        disabled = night ? 0xff313d4e : 0xffdce4f0;
    }

    int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    GradientDrawable shape(int color, int radius, int outline) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (outline != 0) shape.setStroke(dp(1), outline);
        return shape;
    }

    LinearLayout column() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    LinearLayout row() {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    LinearLayout card(LinearLayout parent, int topMargin) {
        LinearLayout card = column();
        card.setBackground(shape(surface, 20, border));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMargin);
        parent.addView(card, params);
        return card;
    }

    TextView label(String value, int size, int color, boolean strong) {
        TextView label = new TextView(context);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        if (strong) label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return label;
    }

    Button action(String title, boolean primary, Runnable callback) {
        Button button = new Button(context);
        button.setText(title);
        button.setTextSize(15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setMinHeight(dp(48));
        button.setMinimumHeight(dp(48));
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setPadding(dp(14), dp(8), dp(14), dp(8));
        button.setStateListAnimator(null);
        android.graphics.drawable.StateListDrawable frames = new android.graphics.drawable.StateListDrawable();
        frames.addState(new int[]{-android.R.attr.state_enabled}, shape(primary ? disabled : surface, 14, primary ? 0 : border));
        frames.addState(new int[]{}, shape(primary ? accent : surface, 14, primary ? 0 : border));
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[]{muted, primary ? onAccent : accent}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(primary ? 0x33ffffff : 0x223578dd),
            frames, shape(Color.WHITE, 14, 0)));
        button.setOnClickListener(view -> callback.run());
        return button;
    }

    void add(LinearLayout parent, View view, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMargin);
        parent.addView(view, params);
    }
}
