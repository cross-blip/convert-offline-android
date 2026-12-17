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
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ArrayAdapter;
import java.util.List;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class NativeUi {
    private final Context context;
    static final int BLUE = 0xff2656df;
    final int background, surface, text, muted, border, accent, accentSurface, onAccent, disabled;
    final int success, error;
    final boolean night;

    NativeUi(Context context) {
        this.context = context;
        boolean oled = NativeMain.usesOledTheme(context);
        night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
        background = oled ? Color.BLACK : night ? 0xff101521 : 0xfff5f7fc;
        surface = oled ? Color.BLACK : night ? 0xff1c2435 : Color.WHITE;
        text = night ? 0xfff3f6ff : 0xff14203a;
        muted = night ? 0xffb8c4dc : 0xff515f79;
        border = oled ? 0xff575b65 : night ? 0xff344158 : 0xffdce2ee;
        accent = night ? 0xffa6c1ff : BLUE;
        accentSurface = night ? 0xff243a61 : 0xffeaf0ff;
        onAccent = night ? 0xff0d265c : Color.WHITE;
        disabled = night ? 0xff2b3447 : 0xffe8ecf4;
        success = night ? 0xff79e1bb : 0xff087056;
        error = night ? 0xffffaa9e : 0xffb23528;
    }

    // Keep the reading column comfortable on tablets, including after a rotation.
    LinearLayout workspace() {
        LinearLayout view = new LinearLayout(context) {
            @Override protected void onMeasure(int width, int height) {
                int gutter = Math.max(0, (MeasureSpec.getSize(width) - dp(640)) / 2);
                if (getPaddingLeft() != gutter) setPadding(gutter, 0, gutter, 0);
                super.onMeasure(width, height);
            }
        };
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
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

    LinearLayout pair(Button first, Button second) {
        LinearLayout group = new LinearLayout(context) {
            @Override protected void onMeasure(int width, int height) {
                int available = MeasureSpec.getSize(width);
                boolean both = first.getVisibility() != GONE;
                boolean stack = both && available < dp(Math.round(278 * getResources().getConfiguration().fontScale));
                setOrientation(stack ? VERTICAL : HORIZONTAL);
                for (Button button : new Button[]{first, second}) {
                    LayoutParams params = (LayoutParams) button.getLayoutParams();
                    params.width = stack ? -1 : 0;
                    params.weight = stack ? 0 : 1;
                    params.setMarginStart(both && !stack && button == second ? dp(8) : 0);
                    params.topMargin = stack && button == second ? dp(8) : 0;
                }
                super.onMeasure(width, height);
            }
        };
        group.addView(first, new LinearLayout.LayoutParams(-1, -2));
        group.addView(second, new LinearLayout.LayoutParams(-1, -2));
        return group;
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
        button.setTextSize(16);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setMinHeight(dp(54));
        button.setMinimumHeight(dp(54));
        button.setMinWidth(dp(48));
        button.setMinimumWidth(dp(48));
        button.setPadding(dp(16), dp(12), dp(16), dp(12));
        button.setStateListAnimator(null);
        android.graphics.drawable.StateListDrawable frames = new android.graphics.drawable.StateListDrawable();
        frames.addState(new int[]{-android.R.attr.state_enabled}, shape(disabled, 14, outline));
        frames.addState(new int[]{}, shape(fill, 14, outline));
        int[][] states = {{-android.R.attr.state_enabled}, {}};
        button.setTextColor(new ColorStateList(states, new int[]{muted, ink}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x335b88ec), frames,
            shape(Color.WHITE, 14, 0)));
        button.setOnClickListener(view -> callback.run());
        return button;
    }

    Button icon(NativeGlyph.Mark mark, String description, Runnable callback) {
        Button button = action("", Color.TRANSPARENT, text, 0, callback);
        button.setMinimumHeight(dp(48));
        button.setMinHeight(dp(48));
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

    void leading(TextView label, NativeGlyph.Mark mark, int ink) {
        label.setCompoundDrawablePadding(dp(10));
        label.setCompoundDrawablesRelativeWithIntrinsicBounds(new NativeGlyph(mark, ink, dp(22)), null, null, null);
    }

    TextView heading(String value, int size) {
        TextView heading = label(value, size, text, true);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setLetterSpacing(-0.025f);
        heading.setAccessibilityHeading(true);
        return heading;
    }

    ArrayAdapter<String> rows(List<String> labels, boolean formats) {
        return new ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                TextView row = recycled instanceof TextView ? (TextView) recycled : label("", 16, text, false);
                row.setPadding(dp(8), dp(13), dp(8), dp(13));
                row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                row.setMinHeight(dp(56));
                String value = getItem(position);
                int split = value.indexOf(" · ");
                if (formats && split > 0) {
                    android.text.SpannableString line = new android.text.SpannableString(value);
                    line.setSpan(new android.text.style.StyleSpan(Typeface.BOLD), 0, split, 0);
                    line.setSpan(new android.text.style.ForegroundColorSpan(muted), split, value.length(), 0);
                    row.setText(line);
                } else row.setText(value);
                if (formats) row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null,
                    new NativeGlyph(NativeGlyph.Mark.ARROW, accent, dp(18)), null);
                return row;
            }
        };
    }

    TextView fileBadge(String extension) {
        TextView badge = label(extension, 13, accent, true);
        badge.setTypeface(Typeface.create("monospace", Typeface.BOLD));
        badge.setGravity(Gravity.CENTER);
        badge.setMinWidth(dp(48));
        badge.setMinHeight(dp(48));
        badge.setPadding(dp(5), 0, dp(5), 0);
        badge.setBackground(shape(accentSurface, 12, 0));
        badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return badge;
    }

    Dialog sheet(String title, String close, LinearLayout body) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        panel.setBackground(shape(surface, 24, surface == Color.BLACK ? border : 0));
        panel.setPadding(dp(18), dp(14), dp(18), dp(18));
        LinearLayout header = row();
        TextView heading = heading(title, 21);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        Button dismiss = icon(NativeGlyph.Mark.CLOSE, close, dialog::dismiss);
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
        window.setLayout(Math.min(dp(640), context.getResources().getDisplayMetrics().widthPixels),
            WindowManager.LayoutParams.WRAP_CONTENT);
        return dialog;
    }

    void add(LinearLayout parent, View view, int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(topMargin);
        parent.addView(view, params);
    }
}
