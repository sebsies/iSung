// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
import android.widget.TextView;

/**
 * The shared One UI 9 card-and-row kit used by HomeActivity, SettingsActivity, and SetupActivity.
 * Colours come from res/values/colors.xml so the whole app updates together.
 */
final class Ui {
    final Activity a;
    final int bg, card, cardStroke, surfacePill, line, textPrimary, textSecondary, accent, ok, info, warn, error;
    /** The One UI 9 card corner radius and minimum row height. */
    private final int radius, rowHeight;

    Ui(Activity a) {
        this.a = a;
        bg = a.getColor(R.color.bg);
        card = a.getColor(R.color.card);
        cardStroke = a.getColor(R.color.card_stroke);
        surfacePill = a.getColor(R.color.surface_pill);
        line = a.getColor(R.color.line);
        textPrimary = a.getColor(R.color.text_primary);
        textSecondary = a.getColor(R.color.text_secondary);
        accent = a.getColor(R.color.accent);
        ok = a.getColor(R.color.ok);
        info = a.getColor(R.color.info);
        warn = a.getColor(R.color.warn);
        error = a.getColor(R.color.error);
        radius = dp(26);
        rowHeight = dp(58);
    }

    int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()));
    }

    /**
     * Keeps a page's single column to a comfortable width on a large screen: a list stretched
     * over a tablet reads worse than one with margins. Below that width nothing changes.
     */
    void column(LinearLayout body) {
        if (a.getResources().getConfiguration().screenWidthDp <= 600) return;
        int width = dp(600);
        ViewGroup.LayoutParams existing = body.getLayoutParams();
        if (existing instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) existing;
            p.width = width;
            p.gravity = Gravity.CENTER_HORIZONTAL;
            body.setLayoutParams(p);
        } else if (existing instanceof LinearLayout.LayoutParams) {
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) existing;
            p.width = width;
            p.gravity = Gravity.CENTER_HORIZONTAL;
            body.setLayoutParams(p);
        } else {
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(
                    width, ViewGroup.LayoutParams.WRAP_CONTENT);
            p.gravity = Gravity.CENTER_HORIZONTAL;
            body.setLayoutParams(p);
        }
    }

    /** The guide's words, for the device the app is now (Device.words). */
    CharSequence words(CharSequence s) {
        return Device.current(a).words(s);
    }

    // ---- text ----

    /** A plain label in the given size and colour. */
    TextView label(LinearLayout parent, CharSequence s, float sp, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.18f);
        parent.addView(t);
        return t;
    }

    /** A line of the guide's prose, spaced from what is above it by {@code top}. */
    TextView text(LinearLayout parent, CharSequence s, float sp, int color, int top) {
        TextView t = new TextView(a);
        t.setText(words(s));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.22f);
        parent.addView(t, wrap(top));
        return t;
    }

    /** A grey paragraph under a card (the about and license pages). */
    void paragraph(LinearLayout parent, CharSequence s) {
        TextView t = label(parent, s, 14, textSecondary);
        t.setPadding(dp(8), dp(14), dp(8), 0);
    }

    // ---- One UI 9 visual primitives ----

    /** A soft tinted squircle badge holding a crisp white 20dp vector icon. */
    FrameLayout iconBadge(int iconRes, int badgeColor) {
        FrameLayout box = new FrameLayout(a);
        GradientDrawable bgDrawable = new GradientDrawable();
        bgDrawable.setColor(badgeColor);
        bgDrawable.setCornerRadius(dp(12));
        box.setBackground(bgDrawable);
        ImageView icon = new ImageView(a);
        icon.setImageResource(iconRes);
        icon.setColorFilter(Color.WHITE);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(20), dp(20));
        lp.gravity = Gravity.CENTER;
        box.addView(icon, lp);
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(dp(36), dp(36));
        outer.setMarginEnd(dp(14));
        box.setLayoutParams(outer);
        return box;
    }

    /** A soft tinted badge using a semi-transparent fill and matching tinted icon (e.g. danger rows). */
    FrameLayout softIconBadge(int iconRes, int tintColor) {
        FrameLayout box = new FrameLayout(a);
        GradientDrawable bgDrawable = new GradientDrawable();
        bgDrawable.setColor((tintColor & 0x00FFFFFF) | 0x26000000);
        bgDrawable.setCornerRadius(dp(12));
        box.setBackground(bgDrawable);
        ImageView icon = new ImageView(a);
        icon.setImageResource(iconRes);
        icon.setColorFilter(tintColor);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(20), dp(20));
        lp.gravity = Gravity.CENTER;
        box.addView(icon, lp);
        LinearLayout.LayoutParams outer = new LinearLayout.LayoutParams(dp(36), dp(36));
        outer.setMarginEnd(dp(14));
        box.setLayoutParams(outer);
        return box;
    }

    /** A One UI 9 pill switch matching the app's accent and surface palette. */
    Switch styledSwitch(boolean on) {
        Switch toggle = new Switch(a);
        ColorStateList track = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{accent, 0xFF3A3A42});
        toggle.setTrackTintList(track);
        toggle.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        toggle.setChecked(on);
        return toggle;
    }

    /** A rounded ripple drawable with the given fill colour and corner radius in px. */
    RippleDrawable roundRipple(int radiusPx, int fillColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fillColor);
        shape.setCornerRadius(radiusPx);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), shape, mask);
    }

    /** A One UI 9 pill button with no elevation shadow animator. */
    Button pillButton(int fillColor, int textColor) {
        Button b = new Button(a);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setStateListAnimator(null);
        b.setBackground(roundRipple(dp(28), fillColor));
        b.setPadding(dp(20), 0, dp(20), 0);
        return b;
    }

    // ---- cards and rows ----

    /** A card of rows, with a heading above it if one is given. Added to {@code body}. */
    LinearLayout card(LinearLayout body, String heading) {
        return card(body, heading, 0);
    }

    /**
     * The same card, its outline in {@code stroke} where that is not 0; otherwise a subtle
     * 1dp card_stroke hairline for crisp separation on OLED black.
     */
    LinearLayout card(LinearLayout body, String heading, int stroke) {
        if (heading != null) {
            TextView h = label(body, heading, 13, textSecondary);
            h.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            h.setPadding(dp(20), dp(22), dp(20), dp(8));
        }
        LinearLayout g = new LinearLayout(a);
        g.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bgDrawable = new GradientDrawable();
        bgDrawable.setColor(card);
        bgDrawable.setCornerRadius(radius);
        if (stroke != 0) bgDrawable.setStroke(dp(2), stroke);
        else bgDrawable.setStroke(dp(1), cardStroke);
        g.setBackground(bgDrawable);
        g.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(heading != null ? 0 : 16);
        body.addView(g, lp);
        return g;
    }

    /**
     * A One UI 9 category row: leading squircle icon badge, medium title, optional summary,
     * and trailing chevron, with a divider aligned to the text column.
     */
    TextView categoryRow(LinearLayout group, int iconRes, int badgeColor, String label, String detail,
                         View.OnClickListener click) {
        return iconRow(group, iconBadge(iconRes, badgeColor), label, detail, textPrimary, click);
    }

    /** A One UI 9 destructive/power row with a soft red icon badge and red title. */
    TextView dangerRow(LinearLayout group, int iconRes, String label, String detail,
                       View.OnClickListener click) {
        return iconRow(group, softIconBadge(iconRes, error), label, detail, error, click);
    }

    private TextView iconRow(LinearLayout group, View badge, String label, String detail,
                             int titleColor, View.OnClickListener click) {
        separator(group, dp(70));
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(20), dp(14), dp(16), dp(14));
        r.setMinimumHeight(dp(64));
        if (click != null) {
            r.setBackground(ripple());
            r.setOnClickListener(click);
        }
        r.addView(badge);
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = label(texts, label, 16, titleColor);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        TextView d = null;
        if (detail != null) {
            d = label(texts, detail, 13, textSecondary);
            d.setPadding(0, dp(2), 0, 0);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(chevron());
        group.addView(r);
        return d;
    }

    /**
     * A row of a card: its label, a line under it if given (returned, to change), a chevron
     * and a tap. The separator above a row after the first is the card's own hairline.
     */
    TextView row(LinearLayout group, String label, String detail, View.OnClickListener click) {
        return row(group, label, detail, 0, click);
    }

    /** An optional help message, opened independently of the row's action. */
    TextView row(LinearLayout group, String label, String detail, int help, View.OnClickListener click) {
        separator(group, dp(20));
        LinearLayout r = createRow(label, detail, chevron(), dp(13), dp(16), click);
        TextView d = detail != null ? (TextView) ((LinearLayout) r.getChildAt(0)).getChildAt(1) : null;
        if (help == 0) {
            group.addView(r);
        } else {
            LinearLayout actions = new LinearLayout(a);
            actions.setGravity(Gravity.CENTER_VERTICAL);
            actions.addView(r, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            ImageButton info = new ImageButton(a);
            info.setBackground(roundRipple(dp(22), Color.TRANSPARENT));
            info.setImageResource(android.R.drawable.ic_menu_info_details);
            info.setScaleType(ImageView.ScaleType.CENTER);
            info.setColorFilter(accent);
            info.setContentDescription(a.getString(R.string.settings_help_button, label));
            info.setTooltipText(info.getContentDescription());
            info.setOnClickListener(v -> Dialogs.builder(a)
                    .setTitle(label).setMessage(help).setPositiveButton(android.R.string.ok, null).show());
            LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(dp(44), dp(44));
            infoLp.setMarginEnd(dp(8));
            actions.addView(info, infoLp);
            group.addView(actions);
        }
        return d;
    }

    /**
     * A row that carries a view on its right instead of a chevron (a switch, a value): the
     * label on the left, the view on the right, the whole row tappable if asked.
     */
    void controlRow(LinearLayout group, String label, String detail, View control,
                    View.OnClickListener click) {
        separator(group, dp(20));
        group.addView(createRow(label, detail, control, dp(11), dp(20), click));
    }

    private LinearLayout createRow(String label, String detail, View trailing,
                                   int padV, int padRight, View.OnClickListener click) {
        LinearLayout r = new LinearLayout(a);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(20), padV, padRight, padV);
        r.setMinimumHeight(rowHeight);
        if (click != null) {
            r.setBackground(ripple());
            r.setOnClickListener(click);
        }
        LinearLayout texts = new LinearLayout(a);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView titleView = label(texts, label, 16, textPrimary);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (detail != null) {
            TextView d = label(texts, detail, 13, textSecondary);
            d.setPadding(0, dp(2), 0, 0);
        }
        r.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.addView(trailing);
        return r;
    }

    /**
     * A row that is on or off: the label and its explanation on the left, a One UI 9 switch on
     * the right, and a tap anywhere on the row flipping it.
     */
    Switch switchRow(LinearLayout group, String label, String detail, boolean on,
                     CompoundButton.OnCheckedChangeListener changed) {
        Switch toggle = styledSwitch(on);
        toggle.setOnCheckedChangeListener(changed);
        controlRow(group, label, detail, toggle, v -> toggle.toggle());
        return toggle;
    }

    /** A grey note at the foot of a card: what applies at the next boot, a default, a caveat. */
    void footer(LinearLayout card, CharSequence note) {
        TextView t = label(card, note, 13, textSecondary);
        t.setPadding(dp(20), dp(2), dp(20), dp(16));
    }

    /** A line of a check: a mark in the colour of the verdict, what was checked, the finding. */
    void check(LinearLayout body, CharSequence label, String finding, int color) {
        LinearLayout row = new LinearLayout(a);
        TextView mark = new TextView(a);
        mark.setText(color == ok ? "✓" : color == error ? "✕" : color == info ? "i" : "!");
        mark.setTextColor(color);
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        mark.setTypeface(Typeface.DEFAULT_BOLD);
        mark.setMinWidth(dp(28));
        row.addView(mark);
        LinearLayout words = new LinearLayout(a);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView l = new TextView(a);
        l.setText(words(label));
        l.setTextColor(textPrimary);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        l.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        words.addView(l);
        TextView f = new TextView(a);
        f.setText(words(finding));
        f.setTextColor(color == ok ? textSecondary : color);
        f.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        words.addView(f);
        row.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        body.addView(row, wrap(dp(16)));
    }

    /**
     * A row of a card that says something rather than going somewhere: its label and a line
     * under it, with no chevron and nothing to tap (the start notice's "what to expect").
     */
    void noteRow(LinearLayout group, CharSequence title, CharSequence detail) {
        separator(group, dp(20));
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(dp(20), dp(14), dp(20), dp(14));
        TextView l = label(r, title, 16, textPrimary);
        l.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        l.setText(words(title));
        if (detail != null) {
            TextView d = label(r, detail, 14, warn);
            d.setText(words(detail));
            d.setPadding(0, dp(2), 0, 0);
        }
        group.addView(r);
    }

    /** A block of code: monospaced, selectable, on the card's own colour. */
    TextView code(LinearLayout parent, String s) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTextColor(textPrimary);
        t.setLineSpacing(0, 1.25f);
        t.setTypeface(Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        GradientDrawable bgDrawable = new GradientDrawable();
        bgDrawable.setColor(card);
        bgDrawable.setStroke(dp(1), cardStroke);
        bgDrawable.setCornerRadius(dp(14));
        t.setBackground(bgDrawable);
        t.setPadding(dp(14), dp(12), dp(14), dp(12));
        parent.addView(t, wrap(dp(12)));
        return t;
    }

    /** A bar of progress, from 0 to 1000 (a permille), added to {@code parent}. */
    ProgressBar progress(LinearLayout parent, int top) {
        ProgressBar p = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
        p.setMax(1000);
        p.setProgressTintList(ColorStateList.valueOf(accent));
        p.setProgressBackgroundTintList(ColorStateList.valueOf(line));
        parent.addView(p, wrap(top));
        return p;
    }

    // ---- buttons (One UI 9 pill style) ----

    /** A secondary pill button: elevated surface pill with crisp primary text. */
    Button button(LinearLayout parent, String label, View.OnClickListener click) {
        Button b = new Button(a);
        b.setText(words(label));
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setOnClickListener(click);
        b.setBackground(roundRipple(dp(24), surfacePill));
        b.setTextColor(textPrimary);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setMinimumHeight(dp(42));
        b.setPadding(dp(18), 0, dp(18), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        lp.rightMargin = dp(8);
        parent.addView(b, lp);
        return b;
    }

    /** The guide's forward button: filled One UI 9 blue pill with white bold text. */
    void primary(Button b) {
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setBackground(roundRipple(dp(26), accent));
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setMinHeight(dp(46));
        b.setMinWidth(dp(128));
        b.setPadding(dp(22), 0, dp(22), 0);
    }

    /** The guide's back button: flat pill ripple in secondary grey. */
    void flat(Button b) {
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setBackground(roundRipple(dp(24), Color.TRANSPARENT));
        b.setTextColor(textSecondary);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setMinHeight(dp(44));
        b.setPadding(dp(16), 0, dp(16), 0);
    }

    // ---- the pieces both screens reach for ----

    /** A full-width layout parameter with a top margin. */
    LinearLayout.LayoutParams wrap(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = top;
        return lp;
    }

    /** The hairline above a row, inset from the card's edges, when the card already has one. */
    private void separator(LinearLayout group, int leftInset) {
        if (group.getChildCount() == 0) return;
        View v = new View(a);
        v.setBackgroundColor(line);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1);
        lp.setMarginStart(leftInset);
        lp.setMarginEnd(dp(20));
        group.addView(v, lp);
    }

    private ImageView chevron() {
        ImageView chevron = new ImageView(a);
        chevron.setImageResource(R.drawable.ic_oneui_chevron);
        chevron.setColorFilter(textSecondary);
        chevron.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(20), dp(20));
        lp.setMarginStart(dp(8));
        chevron.setLayoutParams(lp);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return chevron;
    }

    private Drawable ripple() {
        int rippleColor = (textPrimary & 0x00FFFFFF) | 0x20000000;
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), null,
                new ColorDrawable(textPrimary));
    }

    // ---- the glass sheet (the install history, the guest quick actions) ----

    /**
     * The rounded sheet a dialog floats on: the palette's glass, a hairline round it.
     */
    GradientDrawable sheet(int radius) {
        return glass(radius, a.getColor(R.color.glass_top), a.getColor(R.color.glass_bottom),
                a.getColor(R.color.glass_line));
    }

    /**
     * A rounded sheet of the two colours (top then bottom): a tile, a card, a dialog's back.
     */
    static GradientDrawable glass(int radius, int top, int bottom) {
        return glass(radius, top, bottom, 0x55ffffff);
    }

    private static GradientDrawable glass(int radius, int top, int bottom, int stroke) {
        GradientDrawable bgDrawable = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        bgDrawable.setCornerRadius(radius);
        bgDrawable.setStroke(1, stroke);
        return bgDrawable;
    }

    /**
     * A single-choice list on the app's own dark card, its chosen item in the accent's colour.
     */
    AlertDialog choose(CharSequence title, String[] labels, int checked, ChoiceChoice picked) {
        AlertDialog.Builder b = Dialogs.builder(a);
        if (title != null) b.setTitle(title);
        b.setSingleChoiceItems(labels, checked, (dialog, which) -> {
            dialog.dismiss();
            picked.onChoice(which);
        });
        b.setNegativeButton(android.R.string.cancel, null);
        return b.show();
    }

    interface ChoiceChoice {
        void onChoice(int which);
    }
}
