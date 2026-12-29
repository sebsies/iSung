// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.app.Activity;
import android.graphics.Insets;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.DisplayCutout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Reusable One UI 8.5 / 9 screen scaffold: collapsible extended reachability header ("viewing
 * area"), floating translucent circular back/action chrome, scroll-edge fade scrims, optional
 * floating glass bottom dock/search/navigation capsule, and edge-to-edge WindowInsets handling.
 */
final class OneUiScaffold extends FrameLayout {
    private final Activity activity;
    private final Ui ui;
    private final boolean edgeToEdge;

    final ScrollView scroll;
    final LinearLayout contentRoot;
    final LinearLayout body;

    private final LinearLayout expandedHeader;
    private final FrameLayout headerIconSlot;
    private final TextView expandedTitle;
    private final FrameLayout headerSubtitleSlot;

    private final View topScrim;
    private final View bottomScrim;
    private final LinearLayout topBar;
    private final ImageButton backButton;
    private final TextView collapsedTitle;
    private final LinearLayout rightActions;
    private final FrameLayout bottomSlot;

    private boolean startCollapsed;
    private int insetTop;
    private int insetBottom;
    private int insetLeft;
    private int insetRight;
    private int insetIme;
    private int bottomBarHeight;
    private int collapseRange;

    OneUiScaffold(Activity activity, Ui ui, boolean edgeToEdge) {
        super(activity);
        this.activity = activity;
        this.ui = ui;
        this.edgeToEdge = edgeToEdge;
        setBackgroundColor(ui.bg);

        // Layer 1: Scroll container extending under floating bars and scrims.
        scroll = new ScrollView(activity);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_ALWAYS);
        scroll.setVerticalScrollBarEnabled(false);

        contentRoot = new LinearLayout(activity);
        contentRoot.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(contentRoot, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ui.column(contentRoot);

        // Collapsible One UI extended header block.
        expandedHeader = new LinearLayout(activity);
        expandedHeader.setOrientation(LinearLayout.VERTICAL);
        expandedHeader.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        expandedHeader.setPadding(ui.dp(24), ui.dp(56), ui.dp(24), ui.dp(20));

        headerIconSlot = new FrameLayout(activity);
        headerIconSlot.setVisibility(View.GONE);
        LinearLayout.LayoutParams iconSlotLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iconSlotLp.bottomMargin = ui.dp(12);
        expandedHeader.addView(headerIconSlot, iconSlotLp);

        expandedTitle = new TextView(activity);
        expandedTitle.setTextColor(ui.textPrimary);
        expandedTitle.setTypeface(OneUi.font(600));
        expandedTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, OneUi.cappedSp(activity, 34));
        expandedTitle.setGravity(Gravity.CENTER_HORIZONTAL);
        expandedTitle.setLetterSpacing(0f);
        expandedHeader.addView(expandedTitle, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        headerSubtitleSlot = new FrameLayout(activity);
        headerSubtitleSlot.setVisibility(View.GONE);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = ui.dp(8);
        expandedHeader.addView(headerSubtitleSlot, subLp);

        contentRoot.addView(expandedHeader, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ui.dp(16), ui.dp(4), ui.dp(16), ui.dp(28));
        contentRoot.addView(body, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addView(scroll, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Layer 2: Softened top & bottom scroll-edge fade scrims.
        topScrim = new View(activity);
        topScrim.setBackground(OneUi.edgeScrim(ui.bg, true));
        topScrim.setAlpha(0.35f);
        addView(topScrim, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(78), Gravity.TOP));

        bottomScrim = new View(activity);
        bottomScrim.setBackground(OneUi.edgeScrim(ui.bg, false));
        bottomScrim.setVisibility(View.GONE);
        addView(bottomScrim, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(92), Gravity.BOTTOM));

        // Layer 3: Compact floating top bar with circular glass back & right action buttons.
        topBar = new LinearLayout(activity);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(ui.dp(14), ui.dp(6), ui.dp(14), ui.dp(6));
        topBar.setMinimumHeight(ui.dp(56));

        backButton = OneUi.floatingIconButton(activity, R.drawable.ic_oneui_back,
                ui.textPrimary, activity.getString(R.string.back), null);
        backButton.setVisibility(View.GONE);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44));
        backLp.setMarginEnd(ui.dp(10));
        topBar.addView(backButton, backLp);

        collapsedTitle = new TextView(activity);
        collapsedTitle.setTextColor(ui.textPrimary);
        collapsedTitle.setTypeface(OneUi.font(700));
        collapsedTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        collapsedTitle.setSingleLine(true);
        collapsedTitle.setEllipsize(TextUtils.TruncateAt.END);
        collapsedTitle.setLetterSpacing(0f);
        collapsedTitle.setAlpha(0f);
        LinearLayout.LayoutParams ctLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ctLp.setMarginStart(ui.dp(4));
        ctLp.setMarginEnd(ui.dp(8));
        topBar.addView(collapsedTitle, ctLp);

        rightActions = new LinearLayout(activity);
        rightActions.setOrientation(LinearLayout.HORIZONTAL);
        rightActions.setGravity(Gravity.CENTER_VERTICAL);
        topBar.addView(rightActions, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        addView(topBar, new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Layer 4: Floating glass bottom bar / search pill / wizard nav capsule.
        bottomSlot = new FrameLayout(activity);
        bottomSlot.setVisibility(View.GONE);
        bottomSlot.setClipChildren(false);
        bottomSlot.setClipToPadding(false);
        LayoutParams bsLp = new LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        addView(bottomSlot, bsLp);

        collapseRange = ui.dp(116);
        scroll.getViewTreeObserver().addOnScrollChangedListener(this::updateCollapse);

        if (edgeToEdge) {
            installInsetsListener();
        } else {
            applyLayoutMetrics();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (edgeToEdge) {
            OneUi.applyEdgeToEdge(activity);
            requestApplyInsets();
        }
    }

    @SuppressWarnings("deprecation")
    private void installInsetsListener() {
        setOnApplyWindowInsetsListener((v, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                Insets ime = insets.getInsets(WindowInsets.Type.ime());
                insetTop = bars.top;
                insetLeft = bars.left;
                insetRight = bars.right;
                insetBottom = bars.bottom;
                insetIme = ime.bottom;
            } else {
                insetTop = insets.getSystemWindowInsetTop();
                insetLeft = insets.getSystemWindowInsetLeft();
                insetRight = insets.getSystemWindowInsetRight();
                int sysBottom = insets.getSystemWindowInsetBottom();
                int stableBottom = insets.getStableInsetBottom();
                if (sysBottom > stableBottom + ui.dp(48)) {
                    insetBottom = stableBottom;
                    insetIme = sysBottom;
                } else {
                    insetBottom = sysBottom;
                    insetIme = 0;
                }
                if (Build.VERSION.SDK_INT >= 28) {
                    DisplayCutout cut = insets.getDisplayCutout();
                    if (cut != null) {
                        insetTop = Math.max(insetTop, cut.getSafeInsetTop());
                        insetLeft = Math.max(insetLeft, cut.getSafeInsetLeft());
                        insetRight = Math.max(insetRight, cut.getSafeInsetRight());
                        insetBottom = Math.max(insetBottom, cut.getSafeInsetBottom());
                    }
                }
            }
            applyLayoutMetrics();
            return insets;
        });
        requestApplyInsets();
    }

    private void applyLayoutMetrics() {
        int effectiveTop = edgeToEdge ? insetTop : 0;
        int effectiveLeft = edgeToEdge ? insetLeft : 0;
        int effectiveRight = edgeToEdge ? insetRight : 0;
        int effectiveBottom = edgeToEdge ? Math.max(insetBottom, insetIme) : 0;

        LayoutParams topBarLp = (LayoutParams) topBar.getLayoutParams();
        topBarLp.topMargin = effectiveTop;
        topBarLp.leftMargin = effectiveLeft;
        topBarLp.rightMargin = effectiveRight;
        topBar.setLayoutParams(topBarLp);

        LayoutParams topScrimLp = (LayoutParams) topScrim.getLayoutParams();
        topScrimLp.height = effectiveTop + ui.dp(72);
        topScrim.setLayoutParams(topScrimLp);

        int bottomMargin = effectiveBottom + ui.dp(14);
        LayoutParams bottomLp = (LayoutParams) bottomSlot.getLayoutParams();
        bottomLp.bottomMargin = bottomMargin;
        bottomLp.leftMargin = effectiveLeft + ui.dp(16);
        bottomLp.rightMargin = effectiveRight + ui.dp(16);
        bottomSlot.setLayoutParams(bottomLp);

        boolean hasBar = bottomSlot.getVisibility() == View.VISIBLE && bottomSlot.getChildCount() > 0;
        bottomScrim.setVisibility(hasBar ? View.VISIBLE : View.GONE);
        if (hasBar) {
            LayoutParams scrimLp = (LayoutParams) bottomScrim.getLayoutParams();
            scrimLp.height = bottomMargin + Math.max(bottomBarHeight, ui.dp(56)) + ui.dp(30);
            bottomScrim.setLayoutParams(scrimLp);
        }

        int screenW = getResources().getConfiguration().screenWidthDp;
        int horizPad = screenW > 600 ? ui.dp(20) : ui.dp(16);
        int extraBottom = hasBar
                ? bottomMargin + Math.max(bottomBarHeight, ui.dp(56)) + ui.dp(28)
                : (edgeToEdge ? Math.max(insetBottom, insetIme) + ui.dp(28) : ui.dp(24));

        contentRoot.setPadding(effectiveLeft, effectiveTop, effectiveRight, extraBottom);
        body.setPadding(horizPad, startCollapsed ? ui.dp(62) : ui.dp(4), horizPad, ui.dp(8));

        int headerTop = startCollapsed ? ui.dp(56) : ui.dp(68);
        expandedHeader.setPadding(ui.dp(24), headerTop, ui.dp(24), ui.dp(18));
        int minH = (headerIconSlot.getVisibility() == View.VISIBLE) ? ui.dp(196)
                : (headerSubtitleSlot.getVisibility() == View.VISIBLE ? ui.dp(156) : ui.dp(136));
        expandedHeader.setMinimumHeight(startCollapsed ? 0 : minH);
        collapseRange = Math.max(ui.dp(72), minH - ui.dp(56));
        updateCollapse();
    }

    /** Updates the large collapsible title, optional subtitle/chip, and optional leading icon. */
    void setHeader(CharSequence title, View subtitleOrChip, View optionalIcon) {
        expandedTitle.setText(title);
        collapsedTitle.setText(title);

        headerSubtitleSlot.removeAllViews();
        if (subtitleOrChip != null) {
            headerSubtitleSlot.addView(subtitleOrChip);
            headerSubtitleSlot.setVisibility(View.VISIBLE);
        } else {
            headerSubtitleSlot.setVisibility(View.GONE);
        }

        headerIconSlot.removeAllViews();
        if (optionalIcon != null) {
            headerIconSlot.addView(optionalIcon);
            headerIconSlot.setVisibility(View.VISIBLE);
        } else {
            headerIconSlot.setVisibility(View.GONE);
        }

        float sizeSp = (subtitleOrChip != null || optionalIcon != null) ? 30f : 34f;
        expandedTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, OneUi.cappedSp(getContext(), sizeSp));
        applyLayoutMetrics();
    }

    /** Keeps the expanded header hidden and collapsed bar title fully visible (e.g. text viewer). */
    void setStartCollapsed(boolean collapsed) {
        startCollapsed = collapsed;
        expandedHeader.setVisibility(collapsed ? View.GONE : View.VISIBLE);
        topBar.setVisibility(View.VISIBLE);
        applyLayoutMetrics();
    }

    /** Sets or hides the floating circular glass Back button in the top-left corner. */
    void setBackAction(View.OnClickListener click) {
        backButton.setOnClickListener(click);
        backButton.setVisibility(click != null ? View.VISIBLE : View.GONE);
    }

    /** Replaces the top-right floating action button slot. */
    void clearRightActions() {
        rightActions.removeAllViews();
    }

    /** Adds a floating action control to the top-right of the compact toolbar. */
    void addRightAction(View action, int sizePx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(sizePx, sizePx);
        lp.setMarginStart(ui.dp(8));
        rightActions.addView(action, lp);
    }

    /** Installs or removes the floating bottom glass bar and reserves matching scroll padding. */
    void setBottomBar(View bar) {
        bottomSlot.removeAllViews();
        if (bar == null) {
            bottomSlot.setVisibility(View.GONE);
            bottomBarHeight = 0;
            applyLayoutMetrics();
            return;
        }
        int maxW = ui.dp(568);
        LayoutParams lp = new LayoutParams(
                getResources().getConfiguration().screenWidthDp > 600
                        ? maxW : ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL);
        bottomSlot.addView(bar, lp);
        bottomSlot.setVisibility(View.VISIBLE);
        bottomSlot.post(() -> {
            int measured = bar.getHeight();
            if (measured > 0 && measured != bottomBarHeight) {
                bottomBarHeight = measured;
                applyLayoutMetrics();
            }
        });
        applyLayoutMetrics();
    }

    void scrollToTop() {
        scroll.scrollTo(0, 0);
        updateCollapse();
    }

    private void updateCollapse() {
        if (startCollapsed) {
            collapsedTitle.setAlpha(1f);
            collapsedTitle.setTranslationY(0f);
            topScrim.setAlpha(1f);
            return;
        }
        int sy = scroll.getScrollY();
        float t = Math.max(0f, Math.min(1f, sy / (float) Math.max(1, collapseRange)));

        float headerAlpha = 1f - Math.min(1f, t / 0.62f);
        expandedHeader.setAlpha(headerAlpha);
        expandedHeader.setTranslationY(sy * 0.24f);

        float titleProgress = Math.max(0f, Math.min(1f, (t - 0.50f) / 0.36f));
        collapsedTitle.setAlpha(titleProgress);
        collapsedTitle.setTranslationY((1f - titleProgress) * ui.dp(8));

        topScrim.setAlpha(0.32f + 0.68f * t);
    }
}
