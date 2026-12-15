// SPDX-License-Identifier: GPL-3.0-or-later

package dev.idroid.panel;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.hardware.display.DisplayManager;
import android.net.Uri;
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
 * Samsung One UI-styled launcher hub for iSung. Gives direct in-app access to launch/resume
 * the guest OS, open Settings, install IPA packages, and inspect host device status without
 * needing to long-press the launcher icon.
 */
public final class HomeActivity extends Activity {
    static final String PREFS = "isung_hub";
    static final String KEY_AUTO_LAUNCH = "auto_launch";
    static final String EXTRA_STAY = "dev.idroid.panel.STAY_ON_HUB";
    private static final int REQ_PICK_IPA = 1001;

    private Ui ui;
    private SharedPreferences hubPrefs;
    private SharedPreferences panelPrefs;

    private View statusDot;
    private TextView statusText;
    private TextView deviceTitle;
    private TextView deviceSubtitle;
    private Button primaryAction;
    private LinearLayout runningActionsRow;
    private Switch autoLaunchSwitch;
    private Switch quickButtonSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Setup.needed(this)) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        hubPrefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        panelPrefs = getSharedPreferences("panel", MODE_PRIVATE);

        boolean stay = getIntent().getBooleanExtra(EXTRA_STAY, false);
        if (!stay && hubPrefs.getBoolean(KEY_AUTO_LAUNCH, false)) {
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
        if (Setup.needed(this)) {
            startActivity(new Intent(this, SetupActivity.class));
            finish();
            return;
        }
        refreshState();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(ui.bg);
        scroll.setFillViewport(true);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(ui.dp(18), ui.dp(16), ui.dp(18), ui.dp(32));
        scroll.addView(body, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ui.column(body);

        // Top toolbar row with direct Settings icon button (One UI style)
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        body.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ImageButton gear = new ImageButton(this);
        gear.setImageResource(android.R.drawable.ic_menu_preferences);
        gear.setColorFilter(ui.textPrimary);
        gear.setBackground(roundRipple(ui.dp(22), Color.TRANSPARENT));
        gear.setContentDescription(getString(R.string.hub_settings_title));
        gear.setTooltipText(getString(R.string.hub_settings_title));
        gear.setOnClickListener(v -> openSettings());
        topBar.addView(gear, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(44)));

        // One UI large header block: icon + bold "iSung" title + tagline
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        headerLp.topMargin = ui.dp(8);
        headerLp.bottomMargin = ui.dp(22);
        body.addView(header, headerLp);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(ui.dp(60), ui.dp(60));
        iconLp.rightMargin = ui.dp(16);
        header.addView(icon, iconLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        header.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        TextView appTitle = new TextView(this);
        appTitle.setText("iSung");
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 30);
        appTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        appTitle.setTextColor(ui.textPrimary);
        titleCol.addView(appTitle);

        TextView tagline = new TextView(this);
        tagline.setText(R.string.hub_tagline);
        tagline.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tagline.setTextColor(ui.textSecondary);
        titleCol.addView(tagline);

        // Hero One UI card: guest OS status + primary Launch/Resume pill + Restart/Shut down
        LinearLayout hero = oneUiCard(body, null);
        hero.setPadding(ui.dp(20), ui.dp(20), ui.dp(20), ui.dp(20));

        LinearLayout badgeRow = new LinearLayout(this);
        badgeRow.setOrientation(LinearLayout.HORIZONTAL);
        badgeRow.setGravity(Gravity.CENTER_VERTICAL);
        hero.addView(badgeRow);

        statusDot = new View(this);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(ui.dp(9), ui.dp(9));
        dotLp.rightMargin = ui.dp(8);
        badgeRow.addView(statusDot, dotLp);

        statusText = new TextView(this);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        badgeRow.addView(statusText);

        deviceTitle = new TextView(this);
        deviceTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        deviceTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        deviceTitle.setTextColor(ui.textPrimary);
        LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dtLp.topMargin = ui.dp(10);
        hero.addView(deviceTitle, dtLp);

        deviceSubtitle = new TextView(this);
        deviceSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        deviceSubtitle.setTextColor(ui.textSecondary);
        LinearLayout.LayoutParams dsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dsLp.topMargin = ui.dp(2);
        hero.addView(deviceSubtitle, dsLp);

        primaryAction = pillButton(ui.accent, Color.WHITE);
        primaryAction.setOnClickListener(v -> launchGuest());
        LinearLayout.LayoutParams paLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ui.dp(50));
        paLp.topMargin = ui.dp(18);
        hero.addView(primaryAction, paLp);

        runningActionsRow = new LinearLayout(this);
        runningActionsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams raLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        raLp.topMargin = ui.dp(10);
        hero.addView(runningActionsRow, raLp);

        Button restartBtn = pillButton(0xFF26262A, ui.textPrimary);
        restartBtn.setText(R.string.hub_restart);
        restartBtn.setOnClickListener(v -> doRestart());
        LinearLayout.LayoutParams rbLp = new LinearLayout.LayoutParams(0, ui.dp(44), 1);
        rbLp.rightMargin = ui.dp(8);
        runningActionsRow.addView(restartBtn, rbLp);

        Button shutdownBtn = pillButton(0xFF2B1C1E, ui.error);
        shutdownBtn.setText(R.string.hub_shutdown);
        shutdownBtn.setOnClickListener(v -> confirmShutdown());
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(0, ui.dp(44), 1);
        runningActionsRow.addView(shutdownBtn, sbLp);

        // Controls card (One UI grouped card)
        LinearLayout controls = oneUiCard(body, getString(R.string.hub_section_controls));
        ui.row(controls, getString(R.string.hub_settings_title),
                getString(R.string.hub_settings_detail), v -> openSettings());
        ui.row(controls, getString(R.string.hub_install_ipa_title),
                getString(R.string.hub_install_ipa_detail), v -> pickIpa());
        ui.row(controls, getString(R.string.hub_setup_title),
                getString(R.string.hub_setup_detail),
                v -> startActivity(new Intent(this, SetupActivity.class)));

        // Device & Preferences card
        LinearLayout deviceCard = oneUiCard(body, getString(R.string.hub_section_device));

        TextView hostValue = infoValue(hostDeviceLabel());
        ui.controlRow(deviceCard, getString(R.string.hub_device_host), null, hostValue, null);

        TextView displayValue = infoValue(displayRefreshLabel());
        ui.controlRow(deviceCard, getString(R.string.hub_device_display), null, displayValue, null);

        autoLaunchSwitch = styledSwitch();
        autoLaunchSwitch.setOnCheckedChangeListener((btn, checked) ->
                hubPrefs.edit().putBoolean(KEY_AUTO_LAUNCH, checked).apply());
        ui.controlRow(deviceCard, getString(R.string.hub_auto_launch_title),
                getString(R.string.hub_auto_launch_detail), autoLaunchSwitch,
                v -> autoLaunchSwitch.toggle());

        quickButtonSwitch = styledSwitch();
        quickButtonSwitch.setOnCheckedChangeListener((btn, checked) ->
                panelPrefs.edit().putBoolean(QuickButton.ENABLED, checked).apply());
        ui.controlRow(deviceCard, getString(R.string.hub_quick_button_title),
                getString(R.string.hub_quick_button_detail), quickButtonSwitch,
                v -> quickButtonSwitch.toggle());

        setContentView(scroll);
        refreshState();
    }

    private void refreshState() {
        if (primaryAction == null) return;
        Device d = Device.current(this);
        boolean running = Kernel.isRunning();

        deviceTitle.setText(d.name);
        deviceSubtitle.setText(d.system + " " + d.version + " (" + d.build + ")");

        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(running ? ui.ok : ui.accent);
        statusDot.setBackground(dot);

        statusText.setText(running ? R.string.hub_status_running : R.string.hub_status_ready);
        statusText.setTextColor(running ? ui.ok : ui.accent);

        primaryAction.setText(getString(running ? R.string.hub_resume : R.string.hub_launch, d.system));
        runningActionsRow.setVisibility(running ? View.VISIBLE : View.GONE);

        autoLaunchSwitch.setChecked(hubPrefs.getBoolean(KEY_AUTO_LAUNCH, false));
        quickButtonSwitch.setChecked(panelPrefs.getBoolean(QuickButton.ENABLED, false));
    }

    private void launchGuest() {
        startActivity(new Intent(this, MainActivity.class));
    }

    private void openSettings() {
        startActivity(new Intent(this, SettingsActivity.class));
    }

    private void pickIpa() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        pick.setType("*/*");
        try {
            startActivityForResult(pick, REQ_PICK_IPA);
        } catch (RuntimeException e) {
            Toast.makeText(this, e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK_IPA && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            Intent install = new Intent(this, InstallActivity.class);
            install.setAction(Intent.ACTION_VIEW);
            install.setData(uri);
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(install);
        }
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
        Dialogs.builder(this)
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
                .show();
    }

    private LinearLayout oneUiCard(LinearLayout body, String heading) {
        if (heading != null) {
            TextView h = new TextView(this);
            h.setText(heading);
            h.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            h.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            h.setTextColor(ui.textSecondary);
            h.setPadding(ui.dp(18), ui.dp(22), ui.dp(18), ui.dp(8));
            body.addView(h);
        }
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ui.card);
        bg.setCornerRadius(ui.dp(26));
        g.setBackground(bg);
        g.setClipToOutline(true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        if (heading == null) lp.topMargin = ui.dp(4);
        body.addView(g, lp);
        return g;
    }

    private Button pillButton(int fillColor, int textColor) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextColor(textColor);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        b.setStateListAnimator(null);
        b.setBackground(roundRipple(ui.dp(25), fillColor));
        return b;
    }

    private RippleDrawable roundRipple(int radiusPx, int fillColor) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fillColor);
        shape.setCornerRadius(radiusPx);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(radiusPx);
        return new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF), shape, mask);
    }

    private TextView infoValue(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTextColor(ui.textSecondary);
        return tv;
    }

    private Switch styledSwitch() {
        Switch sw = new Switch(this);
        ColorStateList track = new ColorStateList(
                new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                new int[]{ui.accent, 0xFF3A3A3E});
        sw.setTrackTintList(track);
        sw.setThumbTintList(ColorStateList.valueOf(Color.WHITE));
        return sw;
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
