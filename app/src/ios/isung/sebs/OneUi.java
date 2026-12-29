// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.util.SparseArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.SeekBar;

/**
 * Clean-room One UI 8.5 / 9 design utilities for the app's plain-Java Android UI: typography
 * (One UI Sans where present with clean fallback), Light/OLED Dark chrome helpers, translucent
 * glass surfaces, tactile press-scale springs, 3D-tinted icon badges, and rounded pill sliders.
 */
final class OneUi {
    private static final SparseArray<Typeface> FONT_CACHE = new SparseArray<>();
    private static final DecelerateInterpolator PRESS_DOWN = new DecelerateInterpolator(1.6f);
    private static final PathInterpolator PRESS_UP = new PathInterpolator(0.22f, 1f, 0.36f, 1f);

    private OneUi() {
    }

    /** Returns true when the current configuration is in system dark mode. */
    static boolean isDark(Context c) {
        int mode = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    static int dp(Context c, float dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }

    /** Caps extended display title scaling at 1.0 so large system fonts never clip the header. */
    static float cappedSp(Context c, float sp) {
        float scale = c.getResources().getConfiguration().fontScale;
        return scale > 1f ? sp / scale : sp;
    }

    /**
     * One UI Sans ("sec" family on Galaxy firmware, graceful system sans fallback elsewhere)
     * at the requested CSS-style weight (400 regular, 500 medium, 600 semibold, 700 bold).
     */
    static Typeface font(int weight) {
        synchronized (FONT_CACHE) {
            Typeface cached = FONT_CACHE.get(weight);
            if (cached != null) return cached;
            Typeface tf;
            if (Build.VERSION.SDK_INT >= 28) {
                Typeface base = Typeface.create("sec", Typeface.NORMAL);
                tf = Typeface.create(base, weight, false);
            } else {
                String family = weight >= 500 ? "sans-serif-medium" : "sans-serif";
                int style = weight >= 700 ? Typeface.BOLD : Typeface.NORMAL;
                tf = Typeface.create(family, style);
            }
            FONT_CACHE.put(weight, tf);
            return tf;
        }
    }

    /** Configures edge-to-edge transparent system bars matching the current Light/Dark mode. */
    @SuppressWarnings("deprecation")
    static void applyEdgeToEdge(Activity a) {
        Window w = a.getWindow();
        if (w == null) return;
        boolean dark = isDark(a);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            w.setStatusBarContrastEnforced(false);
            w.setNavigationBarContrastEnforced(false);
        }
        // Always ensure PhoneWindow.mDecor exists before querying WindowInsetsController (API 30+
        // throws NullPointerException inside PhoneWindow.getInsetsController() if mDecor is null).
        View decor = w.getDecorView();
        if (Build.VERSION.SDK_INT >= 30) {
            w.setDecorFitsSystemWindows(false);
            WindowInsetsController ctrl = decor != null ? decor.getWindowInsetsController() : null;
            if (ctrl == null) ctrl = w.getInsetsController();
            if (ctrl != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                ctrl.setSystemBarsAppearance(dark ? 0 : mask, mask);
            }
        } else if (decor != null) {
            int flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!dark) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    /** Applies a rounded One UI card surface with soft light-mode elevation or dark hairline rim. */
    static void applyCardSurface(View v, int fillColor, int strokeColor, int radiusPx,
                                 boolean elevatedLight) {
        Context c = v.getContext();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fillColor);
        bg.setCornerRadius(radiusPx);
        if (strokeColor != 0) {
            bg.setStroke(Math.max(1, dp(c, 0.75f)), strokeColor);
        }
        v.setBackground(bg);
        v.setClipToOutline(true);
        if (elevatedLight && !isDark(c)) {
            v.setElevation(dp(c, 2));
            if (Build.VERSION.SDK_INT >= 28) {
                v.setOutlineAmbientShadowColor(0x16000000);
                v.setOutlineSpotShadowColor(0x1C000000);
            }
        } else {
            v.setElevation(0);
        }
    }

    /** Returns a translucent frosted glass capsule/pill drawable with ripple feedback. */
    static Drawable glassPill(Context c, int radiusPx) {
        boolean dark = isDark(c);
        int base = c.getColor(R.color.glass_bar_fill);
        int top = dark ? blend(base, Color.WHITE, 0.08f) : blend(base, Color.WHITE, 0.35f);
        int stroke = c.getColor(R.color.glass_bar_stroke);
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, base});
        bg.setCornerRadius(radiusPx);
        bg.setStroke(Math.max(1, dp(c, 0.9f)), stroke);
        return bg;
    }

    /** Returns a circular frosted glass drawable for floating toolbar buttons. */
    static Drawable glassCircle(Context c) {
        int radius = dp(c, 22);
        Drawable bg = glassPill(c, radius);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        int ripple = isDark(c) ? 0x26FFFFFF : 0x18000000;
        return new RippleDrawable(ColorStateList.valueOf(ripple), bg, mask);
    }

    /** Soft drop shadow tuned for floating One UI 8.5 / 9 glass capsules and icon circles. */
    static void applyGlassElevation(View v) {
        Context c = v.getContext();
        v.setElevation(dp(c, isDark(c) ? 10 : 8));
        if (Build.VERSION.SDK_INT >= 28) {
            if (isDark(c)) {
                v.setOutlineAmbientShadowColor(0x55000000);
                v.setOutlineSpotShadowColor(0x66000000);
            } else {
                v.setOutlineAmbientShadowColor(0x16000000);
                v.setOutlineSpotShadowColor(0x28000000);
            }
        }
    }

    /** Rich 3D-tinted squircle badge drawable with subtle vertical sheen and crisp inner rim. */
    static Drawable badgeGradient(int baseColor, int radiusPx) {
        int topColor = blend(baseColor, Color.WHITE, 0.20f);
        int bottomColor = blend(baseColor, Color.BLACK, 0.06f);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{topColor, bottomColor});
        g.setCornerRadius(radiusPx);
        g.setStroke(1, 0x2CFFFFFF);
        return g;
    }

    /** Three-stop vertical edge scrim for smooth One UI scroll-under fades. */
    static Drawable edgeScrim(int bgColor, boolean top) {
        int rgb = bgColor & 0x00FFFFFF;
        int solid = 0xFF000000 | rgb;
        int mid = 0xCC000000 | rgb;
        int clear = rgb;
        int[] colors = top ? new int[]{solid, mid, clear} : new int[]{clear, mid, solid};
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors);
    }

    /** Builds a One UI rounded pill progress drawable (track + clipped fill). */
    static Drawable pillProgressDrawable(Context c, int trackColor, int fillColor, int heightDp) {
        int height = dp(c, heightDp);
        int r = height / 2;

        GradientDrawable track = new GradientDrawable();
        track.setColor(trackColor);
        track.setCornerRadius(r);

        GradientDrawable fill = new GradientDrawable();
        fill.setColor(fillColor);
        fill.setCornerRadius(r);
        ClipDrawable clippedFill = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{track, clippedFill});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        if (Build.VERSION.SDK_INT >= 23) {
            layers.setLayerHeight(0, height);
            layers.setLayerGravity(0, Gravity.CENTER_VERTICAL);
            layers.setLayerHeight(1, height);
            layers.setLayerGravity(1, Gravity.CENTER_VERTICAL);
        }
        return layers;
    }

    /** Styles a SeekBar as a thick rounded One UI 8.5 / 9 pill slider with circular white thumb. */
    static void styleSeekBar(SeekBar bar, Ui ui) {
        Context c = bar.getContext();
        int trackHeight = dp(c, 10);
        int r = trackHeight / 2;

        GradientDrawable track = new GradientDrawable();
        track.setColor(ui.line);
        track.setCornerRadius(r);

        GradientDrawable fill = new GradientDrawable();
        fill.setColor(ui.accent);
        fill.setCornerRadius(r);
        ClipDrawable progress = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{track, progress});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        layers.setLayerHeight(0, trackHeight);
        layers.setLayerGravity(0, Gravity.CENTER_VERTICAL);
        layers.setLayerHeight(1, trackHeight);
        layers.setLayerGravity(1, Gravity.CENTER_VERTICAL);

        bar.setProgressDrawable(layers);
        bar.setSplitTrack(false);

        int thumbSize = dp(c, 22);
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL);
        thumb.setSize(thumbSize, thumbSize);
        thumb.setColor(Color.WHITE);
        thumb.setStroke(dp(c, 2), ui.accent);
        bar.setThumb(thumb);
        bar.setThumbOffset(dp(c, 1));
        int padV = dp(c, 8);
        bar.setPadding(dp(c, 12), padV, dp(c, 12), padV);
        bar.setMinimumHeight(dp(c, 38));
    }

    /** Styles a horizontal determinate ProgressBar as a clean rounded One UI pill bar. */
    static void styleProgressBar(ProgressBar bar, Ui ui) {
        Context c = bar.getContext();
        bar.setProgressDrawable(pillProgressDrawable(c, ui.line, ui.accent, 8));
        bar.setMinimumHeight(dp(c, 8));
    }

    /**
     * Attaches a subtle One UI tactile press-scale spring without intercepting clicks or ripples.
     */
    static void pressable(View v, final float targetScale) {
        v.setOnTouchListener((view, event) -> {
            if (!view.isEnabled()) return false;
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                view.animate().cancel();
                view.animate().scaleX(targetScale).scaleY(targetScale)
                        .setDuration(90).setInterpolator(PRESS_DOWN).start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                view.animate().cancel();
                view.animate().scaleX(1f).scaleY(1f)
                        .setDuration(220).setInterpolator(PRESS_UP).start();
            }
            return false;
        });
    }

    /** Builds a 44dp floating translucent circular icon button for One UI 8.5 / 9 toolbars. */
    static ImageButton floatingIconButton(Context c, int iconRes, int tintColor,
                                            CharSequence desc, View.OnClickListener click) {
        ImageButton btn = new ImageButton(c);
        btn.setImageResource(iconRes);
        btn.setColorFilter(tintColor);
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = dp(c, 11);
        btn.setPadding(pad, pad, pad, pad);
        btn.setBackground(glassCircle(c));
        applyGlassElevation(btn);
        btn.setContentDescription(desc);
        btn.setTooltipText(desc);
        btn.setOnClickListener(click);
        pressable(btn, 0.92f);
        return btn;
    }

    /** Picks a legible ripple color for a filled button or card based on its luminance. */
    static int adaptiveRippleColor(int fillColor) {
        if (Color.alpha(fillColor) < 40) return 0x20808088;
        int r = Color.red(fillColor);
        int g = Color.green(fillColor);
        int b = Color.blue(fillColor);
        double lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0;
        return lum > 0.62 ? 0x1A000000 : 0x30FFFFFF;
    }

    /** Linearly blends {@code color} toward {@code target} by {@code amount} in [0..1]. */
    static int blend(int color, int target, float amount) {
        float inv = 1f - amount;
        int a = Color.alpha(color);
        int r = Math.round(Color.red(color) * inv + Color.red(target) * amount);
        int g = Math.round(Color.green(color) * inv + Color.green(target) * amount);
        int b = Math.round(Color.blue(color) * inv + Color.blue(target) * amount);
        return Color.argb(a, r, g, b);
    }

    /** Linearly interpolates two ARGB colors including alpha. */
    static int lerpColor(int start, int end, float fraction) {
        float inv = 1f - fraction;
        int a = Math.round(Color.alpha(start) * inv + Color.alpha(end) * fraction);
        int r = Math.round(Color.red(start) * inv + Color.red(end) * fraction);
        int g = Math.round(Color.green(start) * inv + Color.green(end) * fraction);
        int b = Math.round(Color.blue(start) * inv + Color.blue(end) * fraction);
        return Color.argb(a, r, g, b);
    }
}
