package org.offlineconvert.android;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class NativeUi {
    private final Context context;
    static final int PINE = 0xff19352c;
    static final int LIME = 0xffe5f994;
    final int background, surface, text, muted, border, accent, accentSurface, onAccent, disabled;
    final boolean night;

    NativeUi(Context context) {
        this.context = context;
        night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        background = night ? 0xff121c17 : 0xfff3f2e9;
        surface = night ? 0xff202e26 : 0xfffffdf5;
        text = night ? 0xfff5f4e7 : 0xff1c3028;
        muted = night ? 0xffb5c6b9 : 0xff4d6257;
        border = night ? 0xff3d5145 : 0xffd5ddd0;
        accent = night ? LIME : PINE;
        accentSurface = night ? 0xff31473a : 0xffe4eee3;
        onAccent = night ? PINE : 0xfff6f7ec;
        disabled = night ? 0xff314039 : 0xffdadfd3;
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
        return action(title, primary ? accent : surface, primary ? onAccent : text,
            primary ? 0 : border, callback);
    }

    Button action(String title, int fill, int ink, int outline, Runnable callback) {
        Button button = new Button(context);
        button.setText(title);
        button.setTextSize(15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setMinHeight(dp(50));
        button.setMinimumHeight(dp(50));
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setPadding(dp(16), dp(8), dp(16), dp(8));
        button.setStateListAnimator(null);
        android.graphics.drawable.StateListDrawable frames = new android.graphics.drawable.StateListDrawable();
        frames.addState(new int[]{-android.R.attr.state_enabled}, shape(disabled, 14, outline));
        frames.addState(new int[]{}, shape(fill, 14, outline));
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[]{muted, ink}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33858e81), frames,
            shape(Color.WHITE, 14, 0)));
        button.setOnClickListener(view -> callback.run());
        return button;
    }

    Button icon(NativeGlyph.Mark mark, String description, Runnable callback) {
        Button button = action("", background, text, 0, callback);
        button.setContentDescription(description);
        button.setPadding(dp(13), 0, dp(13), 0);
        button.setCompoundDrawablesWithIntrinsicBounds(new NativeGlyph(mark, text, dp(22)), null, null, null);
        return button;
    }

    void trailing(Button button, NativeGlyph.Mark mark, int ink) {
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setCompoundDrawablePadding(dp(10));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, new NativeGlyph(mark, ink, dp(20)), null);
    }

    TextView fileBadge(String extension) {
        TextView badge = label(extension, 12, text, true);
        badge.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        badge.setGravity(Gravity.CENTER);
        badge.setMinWidth(dp(48));
        badge.setMinHeight(dp(40));
        badge.setPadding(dp(5), 0, dp(5), 0);
        badge.setBackground(shape(accentSurface, 12, 0));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return badge;
    }

    Dialog sheet(String title, String close, LinearLayout body) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        panel.setBackground(shape(surface, 24, 0));
        panel.setPadding(dp(18), dp(14), dp(18), dp(18));
        LinearLayout header = row();
        TextView heading = label(title, 21, text, true);
        heading.setAccessibilityHeading(true);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        Button dismiss = action("×", background, text, 0, dialog::dismiss);
        dismiss.setContentDescription(close);
        header.addView(dismiss);
        panel.addView(header);
        add(panel, body, 12);
        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        window.setBackgroundDrawableResource(android.R.color.transparent);
        window.setGravity(Gravity.BOTTOM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.show();
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        return dialog;
    }

    void add(LinearLayout parent, View view, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMargin);
        parent.addView(view, params);
    }
}
