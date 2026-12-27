// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * One UI 8.5 / 9 launcher hub for iSung. Features a collapsible extended header, floating glass
 * chrome, adaptive Light/OLED Dark surfaces, tactile 2x2 quick tiles, and a floating bottom
 * action dock for one-handed access to launch, IPA installation, and Settings.
 */
public final class HomeActivity extends Activity {
    static final String PREFS = "isung_hub";
    static final String KEY_AUTO_LAUNCH = "auto_launch";
    static final String EXTRA_STAY = "ios.isung.sebs.STAY_ON_HUB";

    private Ui ui;
    private OneUiScaffold scaffold;
    private SharedPreferences hubPrefs;
    private SharedPreferences panelPrefs;

    private LinearLayout heroCard;
    private LinearLayout statusChip;
    private View statusDot;
    private TextView statusText;
    private TextView deviceTitle;
    private TextView deviceSubtitle;
    private Button primaryAction;
    private LinearLayout runningActionsRow;
    private TextView refreshModeValue;
    private OneUiSwitch autoLaunchSwitch;
    private OneUiSwitch quickButtonSwitch;
    private TextView dockLaunchLabel;
    private boolean binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowBrightness.apply(this);
        hubPrefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        panelPrefs = getSharedPreferences("panel", MODE_PRIVATE);

        boolean stay = getIntent().getBooleanExtra(EXTRA_STAY, false);
        if (!stay && !Setup.needed(this) && hubPrefs.getBoolean(KEY_AUTO_LAUNCH, false)) {
            launchGuest();
            finish();
            return;
        }

        ui = new Ui(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshState();
    }

    private void buildUi() {
        scaffold = new OneUiScaffold(this, ui, true);

        // Floating circular glass Settings button on top-right.
        ImageButton gear = OneUi.floatingIconButton(this, R.drawable.ic_oneui_settings,
                ui.textPrimary, getString(R.string.hub_settings_title), v -> openSettings(null));
        scaffold.addRightAction(gear, ui.dp(44));

        // Collapsible One UI 8.5 / 9 extended header: app icon + title + tagline + version pill.
        ImageView appIcon = new ImageView(this);
        appIcon.setImageResource(R.mipmap.ic_launcher);
        GradientDrawable iconBg = new GradientDrawable();
        iconBg.setCornerRadius(ui.dp(20));
        iconBg.setColor(ui.card);
        appIcon.setBackground(iconBg);
        appIcon.setClipToOutline(true);
        appIcon.setLayoutParams(new ViewGroup.LayoutParams(ui.dp(68), ui.dp(68)));
        if (!ui.isDark) {
            appIcon.setElevation(ui.dp(4));
        }

        LinearLayout subCol = new LinearLayout(this);
        subCol.setOrientation(LinearLayout.VERTICAL);
        subCol.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView tagline = new TextView(this);
        tagline.setText(R.string.hub_tagline);
        tagline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tagline.setTypeface(OneUi.font(400));
        tagline.setTextColor(ui.textSecondary);
        tagline.setGravity(Gravity.CENTER_HORIZONTAL);
        subCol.addView(tagline);

        TextView versionPill = new TextView(this);
        versionPill.setText(UpdateCheck.currentVersion(this));
        versionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        versionPill.setTypeface(OneUi.font(500));
        versionPill.setTextColor(ui.accent);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(ui.accentContainer);
        pillBg.setCornerRadius(ui.dp(12));
        versionPill.setBackground(pillBg);
        versionPill.setPadding(ui.dp(11), ui.dp(3), ui.dp(11), ui.dp(3));
        LinearLayout.LayoutParams vpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vpLp.topMargin = ui.dp(8);
        subCol.addView(versionPill, vpLp);

        scaffold.setHeader("iSung", subCol, appIcon);

        LinearLayout body = scaffold.body;

        // Hero status card: dynamic status tint, guest info, primary CTA pill & power controls.
        heroCard = new LinearLayout(this);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(ui.dp(22), ui.dp(22), ui.dp(22), ui.dp(22));
        body.addView(heroCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusChip = new LinearLayout(this);
        statusChip.setOrientation(LinearLayout.HORIZONTAL);
        statusChip.setGravity(Gravity.CENTER_VERTICAL);
        statusChip.setPadding(ui.dp(11), ui.dp(5), ui.dp(12), ui.dp(5));
        heroCard.addView(statusChip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        statusDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(8), ui.dp(8));
        dotLp.setMarginEnd(ui.dp(8));
        statusChip.addView(statusDot, dotLp);

        statusText = new TextView(this);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusText.setTypeface(OneUi.font(600));
        statusChip.addView(statusText);

        deviceTitle = new TextView(this);
        deviceTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        deviceTitle.setTypeface(OneUi.font(600));
        deviceTitle.setLetterSpacing(0f);
        deviceTitle.setTextColor(ui.textPrimary);
        LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dtLp.topMargin = ui.dp(14);
        heroCard.addView(deviceTitle, dtLp);

        deviceSubtitle = new TextView(this);
        deviceSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        deviceSubtitle.setTypeface(OneUi.font(400));
        deviceSubtitle.setTextColor(ui.textSecondary);
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsLp.topMargin = ui.dp(2);
        heroCard.addView(deviceSubtitle, dsLp);

        primaryAction = ui.pillButton(ui.accent, Color.WHITE);
        primaryAction.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        primaryAction.setOnClickListener(v -> launchGuest());
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(52));
        paLp.topMargin = ui.dp(20);
        heroCard.addView(primaryAction, paLp);

        runningActionsRow = new LinearLayout(this);
        runningActionsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams raLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        raLp.topMargin = ui.dp(10);
        heroCard.addView(runningActionsRow, raLp);

        Button restartBtn = ui.pillButton(ui.surfacePill, ui.textPrimary);
        restartBtn.setText(R.string.hub_restart);
        restartBtn.setOnClickListener(v -> doRestart());
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(0, ui.dp(46), 1);
        rbLp.setMarginEnd(ui.dp(8));
        runningActionsRow.addView(restartBtn, rbLp);

        Button shutdownBtn = ui.pillButton(ui.dangerPill, ui.error);
        shutdownBtn.setText(R.string.hub_shutdown);
        shutdownBtn.setOnClickListener(v -> confirmShutdown());
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ui.dp(46), 1);
        runningActionsRow.addView(shutdownBtn, sbLp);

        // 2x2 Quick Actions Grid (One UI 8.5 / 9 squircle dashboard tiles).
        TextView quickHeading = new TextView(this);
        quickHeading.setText(R.string.hub_section_controls);
        quickHeading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        quickHeading.setTypeface(OneUi.font(600));
        quickHeading.setLetterSpacing(0f);
        quickHeading.setTextColor(ui.textSecondary);
        quickHeading.setPadding(ui.dp(20), ui.dp(22), ui.dp(20), ui.dp(8));
        body.addView(quickHeading);

        LinearLayout row1 = tileRow();
        row1.addView(quickTile(R.drawable.ic_oneui_settings, getColor(R.color.badge_device),
                getString(R.string.hub_tile_settings), v -> openSettings(null)), tileParams(true));
        row1.addView(quickTile(R.drawable.ic_oneui_install, getColor(R.color.badge_apps),
                getString(R.string.hub_tile_install), v -> pickIpa()), tileParams(false));
        body.addView(row1);

        LinearLayout row2 = tileRow();
        LinearLayout.LayoutParams row2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        row2Lp.topMargin = ui.dp(10);
        row2.addView(quickTile(R.drawable.ic_oneui_setup, getColor(R.color.badge_navigation),
                getString(R.string.hub_tile_setup),
                v -> startActivity(new Intent(this, SetupActivity.class))), tileParams(true));
        row2.addView(quickTile(R.drawable.ic_oneui_diagnostics, getColor(R.color.badge_diagnostics),
                getString(R.string.hub_tile_diagnostics),
                v -> openSettings("CAT_DIAGNOSTICS")), tileParams(false));
        body.addView(row2, row2Lp);

        // Device & Preferences grouped card.
        LinearLayout deviceCard = ui.card(body, getString(R.string.hub_section_device));

        ui.controlRow(deviceCard, getString(R.string.hub_device_host), null,
                infoValue(hostDeviceLabel()), null);

        ui.controlRow(deviceCard, getString(R.string.hub_device_display), null,
                infoValue(displayRefreshLabel()), null);

        refreshModeValue = infoValue("");
        ui.controlRow(deviceCard, getString(R.string.hub_device_refresh_mode), null,
                refreshModeValue, v -> openSettings("CAT_DISPLAY"));

        autoLaunchSwitch = ui.switchRow(deviceCard, getString(R.string.hub_auto_launch_title),
                getString(R.string.hub_auto_launch_detail),
                hubPrefs.getBoolean(KEY_AUTO_LAUNCH, false),
                (btn, checked) -> {
                    if (!binding) hubPrefs.edit().putBoolean(KEY_AUTO_LAUNCH, checked).apply();
                });

        quickButtonSwitch = ui.switchRow(deviceCard, getString(R.string.hub_quick_button_title),
                getString(R.string.hub_quick_button_detail),
                panelPrefs.getBoolean(QuickButton.ENABLED, false),
                (btn, checked) -> {
                    if (!binding) panelPrefs.edit().putBoolean(QuickButton.ENABLED, checked).apply();
                });

        scaffold.setBottomBar(buildFloatingDock());
        setContentView(scaffold);
        refreshState();
    }

    /** Signature One UI 8.5 / 9 floating translucent bottom action dock. */
    private LinearLayout buildFloatingDock() {
        LinearLayout dock = new LinearLayout(this);
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setPadding(ui.dp(6), ui.dp(5), ui.dp(6), ui.dp(5));
        dock.setBackground(OneUi.glassPill(this, ui.dp(32)));
        OneUi.applyGlassElevation(dock);

        LinearLayout launchTab = dockItem(R.drawable.ic_oneui_play,
                getString(R.string.hub_dock_launch), true, v -> launchGuest());
        dockLaunchLabel = (TextView) launchTab.getChildAt(1);
        dock.addView(launchTab, new LinearLayout.LayoutParams(0, ui.dp(52), 1.15f));

        dock.addView(dockItem(R.drawable.ic_oneui_install,
                getString(R.string.hub_tile_install), false, v -> pickIpa()),
                new LinearLayout.LayoutParams(0, ui.dp(52), 1f));

        dock.addView(dockItem(R.drawable.ic_oneui_settings,
                getString(R.string.hub_tile_settings), false, v -> openSettings(null)),
                new LinearLayout.LayoutParams(0, ui.dp(52), 1f));

        return dock;
    }

    private LinearLayout dockItem(int iconRes, String label, boolean highlighted,
                                  View.OnClickListener click) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(4));

        int tint = highlighted ? ui.accent : ui.textPrimary;
        int fill = highlighted ? ui.accentContainer : Color.TRANSPARENT;
        item.setBackground(ui.roundRipple(ui.dp(26), fill));
        item.setOnClickListener(click);
        OneUi.pressable(item, 0.94f);

        ImageView icon = new ImageView(this);
        icon.setImageResource(iconRes);
        icon.setColorFilter(tint);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        item.addView(icon, new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        tv.setTypeface(OneUi.font(highlighted ? 600 : 500));
        tv.setTextColor(tint);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.topMargin = ui.dp(2);
        item.addView(tv, tvLp);
        return item;
    }

    private LinearLayout tileRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private LinearLayout.LayoutParams tileParams(boolean marginEnd) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        if (marginEnd) lp.setMarginEnd(ui.dp(10));
        return lp;
    }

    private LinearLayout quickTile(int iconRes, int badgeColor, String label, View.OnClickListener click) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(16));
        tile.setMinimumHeight(ui.dp(98));
        tile.setGravity(Gravity.CENTER_VERTICAL);

        int radius = getResources().getDimensionPixelSize(R.dimen.tile_corner);
        OneUi.applyCardSurface(tile, ui.card, ui.cardStroke, radius, true);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radius);
        int rippleColor = ui.isDark ? 0x22FFFFFF : 0x14000000;
        tile.setForeground(new RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask));
        tile.setOnClickListener(click);
        OneUi.pressable(tile, 0.97f);

        View badge = ui.iconBadge(iconRes, badgeColor);
        tile.addView(badge, new LinearLayout.LayoutParams(ui.dp(38), ui.dp(38)));

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(OneUi.font(500));
        tv.setLetterSpacing(0f);
        tv.setTextColor(ui.textPrimary);
        LinearLayout.LayoutParams tvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tvLp.topMargin = ui.dp(12);
        tile.addView(tv, tvLp);
        return tile;
    }

    private void refreshState() {
        if (primaryAction == null) return;
        Device d = Device.current(this);
        boolean needsSetup = Setup.needed(this);
        boolean running = !needsSetup && Kernel.isRunning();
        int statusColor = needsSetup ? ui.warn : (running ? ui.ok : ui.accent);

        int heroRadius = getResources().getDimensionPixelSize(R.dimen.card_corner);
        int heroStroke = (statusColor & 0x00FFFFFF) | (ui.isDark ? 0x4A000000 : 0x38000000);
        OneUi.applyCardSurface(heroCard, ui.card, heroStroke, heroRadius, true);

        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor((statusColor & 0x00FFFFFF) | (ui.isDark ? 0x26000000 : 0x18000000));
        chipBg.setCornerRadius(ui.dp(14));
        statusChip.setBackground(chipBg);

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(statusColor);
        statusDot.setBackground(dot);

        statusText.setText(needsSetup ? R.string.hub_status_setup
                : (running ? R.string.hub_status_running : R.string.hub_status_ready));
        statusText.setTextColor(statusColor);

        deviceTitle.setText(d.name);
        deviceSubtitle.setText(d.system + " " + d.version + " (" + d.build + ")");

        primaryAction.setText(getString(
                needsSetup ? R.string.hub_setup_action
                        : (running ? R.string.hub_resume : R.string.hub_launch),
                d.system));
        if (dockLaunchLabel != null) {
            dockLaunchLabel.setText(needsSetup ? R.string.hub_dock_setup
                    : (running ? R.string.hub_dock_resume : R.string.hub_dock_launch));
        }
        runningActionsRow.setVisibility(running ? View.VISIBLE : View.GONE);

        Gpu.RefreshMode mode = Gpu.RefreshMode.current(this);
        refreshModeValue.setText(getString(mode.label));

        binding = true;
        autoLaunchSwitch.setChecked(hubPrefs.getBoolean(KEY_AUTO_LAUNCH, false));
        quickButtonSwitch.setChecked(panelPrefs.getBoolean(QuickButton.ENABLED, false));
        binding = false;
    }

    private void launchGuest() {
        if (Setup.needed(this)) {
            startActivity(new Intent(this, SetupActivity.class));
        } else {
            startActivity(new Intent(this, MainActivity.class));
        }
    }

    private void openSettings(String page) {
        Intent intent = new Intent(this, SettingsActivity.class);
        if (page != null) intent.putExtra(SettingsActivity.EXTRA_PAGE, page);
        startActivity(intent);
    }

    private void pickIpa() {
        InstallActivity.pick(this);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        InstallActivity.picked(this, requestCode, resultCode, data);
    }

    private void doRestart() {
        Toast.makeText(this, R.string.hub_restarting, Toast.LENGTH_SHORT).show();
        Context app = getApplicationContext();
        new Thread(() -> {
            Kernel.restart(app);
            runOnUiThread(this::refreshState);
        }, "isung-restart").start();
    }

    private void confirmShutdown() {
        Device d = Device.current(this);
        Dialogs.danger(Dialogs.builder(this)
                .setTitle(getString(R.string.hub_shutdown_confirm_title, d.system))
                .setMessage(R.string.hub_shutdown_confirm_body)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.hub_shutdown, (dlg, which) -> {
                    Toast.makeText(this, R.string.hub_shutting_down, Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        Kernel.shutdown();
                        runOnUiThread(this::refreshState);
                    }, "isung-shutdown").start();
                })
                .show());
    }

    private TextView infoValue(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(OneUi.font(400));
        tv.setTextColor(ui.textSecondary);
        return tv;
    }

    private String hostDeviceLabel() {
        String mfr = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        String model = Build.MODEL != null ? Build.MODEL : "";
        String name = model.toLowerCase().startsWith(mfr.toLowerCase()) ? model : (mfr + " " + model).trim();
        return name + " · Android " + Build.VERSION.RELEASE;
    }

    private String displayRefreshLabel() {
        DisplayManager dm = getSystemService(DisplayManager.class);
        Display d = dm == null ? null : dm.getDisplay(Display.DEFAULT_DISPLAY);
        if (d == null) return "60 Hz";
        float peak = d.getRefreshRate();
        for (Display.Mode m : d.getSupportedModes()) {
            if (m.getRefreshRate() > peak) peak = m.getRefreshRate();
        }
        return Math.round(peak) + " Hz";
    }
}
