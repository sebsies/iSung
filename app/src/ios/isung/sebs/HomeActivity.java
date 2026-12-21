// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Samsung One UI 9-styled launcher hub for iSung. Gives quick access to launch/resume the guest
 * OS, jump directly to Settings or Diagnostics, install IPA packages, run Setup, and inspect
 * host device state.
 */
public final class HomeActivity extends Activity {
    static final String PREFS = "isung_hub";
    static final String KEY_AUTO_LAUNCH = "auto_launch";
    static final String EXTRA_STAY = "ios.isung.sebs.STAY_ON_HUB";

    private Ui ui;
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
    private Switch autoLaunchSwitch;
    private Switch quickButtonSwitch;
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
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.bg);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ui.dp(18), ui.dp(12), ui.dp(18), ui.dp(32));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ui.column(body);

        // Top toolbar: subtle version pill on the left, crisp Settings gear button on the right.
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView versionPill = new TextView(this);
        versionPill.setText(UpdateCheck.currentVersion(this));
        versionPill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        versionPill.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        versionPill.setTextColor(ui.textSecondary);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(ui.card);
        pillBg.setStroke(ui.dp(1), ui.cardStroke);
        pillBg.setCornerRadius(ui.dp(14));
        versionPill.setBackground(pillBg);
        versionPill.setPadding(ui.dp(12), ui.dp(5), ui.dp(12), ui.dp(5));
        topBar.addView(versionPill);

        topBar.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));

        ImageButton gear = new ImageButton(this);
        gear.setImageResource(R.drawable.ic_oneui_settings);
        gear.setColorFilter(ui.textPrimary);
        gear.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        gear.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10));
        gear.setBackground(ui.roundRipple(ui.dp(22), Color.TRANSPARENT));
        gear.setContentDescription(getString(R.string.hub_settings_title));
        gear.setTooltipText(getString(R.string.hub_settings_title));
        gear.setOnClickListener(v -> openSettings(null));
        topBar.addView(gear, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));

        // One UI 9 extended header block: rounded app icon + bold title + tagline.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.topMargin = ui.dp(20);
        headerLp.bottomMargin = ui.dp(22);
        headerLp.setMarginStart(ui.dp(4));
        body.addView(header, headerLp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        GradientDrawable iconClip = new GradientDrawable();
        iconClip.setCornerRadius(ui.dp(18));
        iconClip.setColor(ui.card);
        icon.setBackground(iconClip);
        icon.setClipToOutline(true);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(64), ui.dp(64));
        iconLp.setMarginEnd(ui.dp(16));
        header.addView(icon, iconLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView appTitle = new TextView(this);
        appTitle.setText("iSung");
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        appTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        appTitle.setTextColor(ui.textPrimary);
        titleCol.addView(appTitle);

        TextView tagline = new TextView(this);
        tagline.setText(R.string.hub_tagline);
        tagline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tagline.setTextColor(ui.textSecondary);
        titleCol.addView(tagline);

        // Hero status card: dynamic border tint, status chip, guest info, primary & power pills.
        heroCard = new LinearLayout(this);
        heroCard.setOrientation(LinearLayout.VERTICAL);
        heroCard.setPadding(ui.dp(22), ui.dp(22), ui.dp(22), ui.dp(22));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        body.addView(heroCard, heroLp);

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
        statusText.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        statusChip.addView(statusText);

        deviceTitle = new TextView(this);
        deviceTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        deviceTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        deviceTitle.setTextColor(ui.textPrimary);
        LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dtLp.topMargin = ui.dp(14);
        heroCard.addView(deviceTitle, dtLp);

        deviceSubtitle = new TextView(this);
        deviceSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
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

        Button shutdownBtn = ui.pillButton(0xFF2D1B1E, ui.error);
        shutdownBtn.setText(R.string.hub_shutdown);
        shutdownBtn.setOnClickListener(v -> confirmShutdown());
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ui.dp(46), 1);
        runningActionsRow.addView(shutdownBtn, sbLp);

        // 2x2 Quick Actions Grid (One UI 9 dashboard tiles).
        TextView quickHeading = new TextView(this);
        quickHeading.setText(R.string.hub_section_controls);
        quickHeading.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        quickHeading.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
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

        // Device & Preferences card.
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

        setContentView(scroll);
        refreshState();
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
        tile.setMinimumHeight(ui.dp(92));
        tile.setGravity(Gravity.CENTER_VERTICAL);

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.card);
        bg.setStroke(ui.dp(1), ui.cardStroke);
        bg.setCornerRadius(ui.dp(22));
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(ui.dp(22));
        tile.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x28FFFFFF), bg, mask));
        tile.setOnClickListener(click);

        View badge = ui.iconBadge(iconRes, badgeColor);
        LinearLayout.LayoutParams badgeLp = new LinearLayout.LayoutParams(ui.dp(36), ui.dp(36));
        tile.addView(badge, badgeLp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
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

        GradientDrawable heroBg = new GradientDrawable();
        heroBg.setColor(ui.card);
        heroBg.setCornerRadius(ui.dp(26));
        heroBg.setStroke(ui.dp(1), (statusColor & 0x00FFFFFF) | 0x44000000);
        heroCard.setBackground(heroBg);

        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor((statusColor & 0x00FFFFFF) | 0x22000000);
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
