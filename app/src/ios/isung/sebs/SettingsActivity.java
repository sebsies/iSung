// SPDX-License-Identifier: GPL-3.0-or-later

package ios.isung.sebs;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.window.OnBackInvokedDispatcher;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The app's settings organized into One UI 8.5 / 9 categories with collapsible reachability
 * headers, floating glass Back chrome, and a live bottom-anchored Search pill on the main page.
 * A task of its own (AndroidManifest.xml), so that opening it leaves iOS's where it is.
 */
public final class SettingsActivity extends Activity {
    static final String EXTRA_PAGE = "ios.isung.sebs.SETTINGS_PAGE";

    private enum Page {
        MAIN,
        CAT_DEVICE,
        CAT_DISPLAY,
        CAT_APPS,
        CAT_NAVIGATION,
        CAT_DIAGNOSTICS,
        ABOUT,
        LICENSES,
        TEXT,
        MAC_DESKTOP
    }

    private static final class SearchEntry {
        final String title;
        final String summary;
        final String keywords;
        final int iconRes;
        final int badgeColor;
        final boolean danger;
        final Runnable open;

        SearchEntry(String title, String summary, String keywords, int iconRes,
                    int badgeColor, boolean danger, Runnable open) {
            this.title = title;
            this.summary = summary;
            this.keywords = keywords == null ? "" : keywords;
            this.iconRes = iconRes;
            this.badgeColor = badgeColor;
            this.danger = danger;
            this.open = open;
        }
    }

    private Ui ui;
    private OneUiScaffold scaffold;
    private int WHITE, GREY, GREEN, RED;  // the palette (Ui), under the names the code reads
    static final String SOURCE = "https://github.com/" + UpdateCheck.REPO;

    private Page page = Page.MAIN;
    private String textAsset;  // the TEXT page's: an asset of the APK (the licenses)
    private String hint;       // a choice just made, said under the card it belongs to
    private String searchQuery = "";
    private boolean showDesktopSetup;
    private boolean resumedOnce;
    private boolean micEnabled;
    private boolean restartingMac;
    private String lastMacDisplayDesc = "";
    private CharSequence pageTitle = "";
    private View pageSubtitle;
    private View pageHeaderIcon;
    private LinearLayout searchBar;
    private EditText searchInput;
    private ImageButton searchClear;
    private boolean bindingSearch;
    private LinearLayout body;
    private ScrollView scroll;
    private TextView logsDetail, desktopDetail, macTouchDetail;
    private final BootDiagnostics diagnostics = new BootDiagnostics();
    private AlertDialog crashes;
    private static final int REQUEST_LAN = 37;
    private static final String LAN = android.Manifest.permission.ACCESS_LOCAL_NETWORK;
    private TextView lanDetail;
    private DisplayManager displayManager;
    private android.content.SharedPreferences panelPrefs;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener panelPrefListener =
            (prefs, key) -> {
                if (PanelView.MAC_TRACKPAD.equals(key)) refreshMacTouchIfVisible();
            };
    private final DisplayManager.DisplayListener desktopDisplayListener = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int displayId) { refreshDesktopIfVisible(); }
        @Override public void onDisplayRemoved(int displayId) { refreshDesktopIfVisible(); }
        @Override public void onDisplayChanged(int displayId) { refreshDesktopIfVisible(); }
    };

    private void refreshDesktopIfVisible() {
        if (isFinishing() || isDestroyed() || Device.current(this) != Device.MAC) return;
        if (page == Page.CAT_DEVICE) {
            if (desktopDetail != null) desktopDetail.setText(desktopSummary());
            return;
        }
        if (page == Page.MAC_DESKTOP) {
            String desc = describeDisplay(MacExternalDisplay.pickDisplay(this));
            if (!desc.equals(lastMacDisplayDesc)) render();
        }
    }

    private void refreshMacTouchIfVisible() {
        if (isFinishing() || isDestroyed() || Device.current(this) != Device.MAC) return;
        if (page == Page.CAT_DEVICE && macTouchDetail != null) {
            boolean trackpad = getSharedPreferences("panel", MODE_PRIVATE).getBoolean(PanelView.MAC_TRACKPAD, false);
            macTouchDetail.setText(trackpad ? R.string.settings_mac_trackpad : R.string.settings_mac_touchscreen);
        }
    }

    @Override protected void onStart() {
        super.onStart();
        diagnostics.resume();
        if (Device.current(this) == Device.MAC) {
            if (displayManager == null) displayManager = getSystemService(DisplayManager.class);
            if (displayManager != null) {
                displayManager.registerDisplayListener(desktopDisplayListener, new Handler(Looper.getMainLooper()));
            }
            if (panelPrefs == null) panelPrefs = getSharedPreferences("panel", MODE_PRIVATE);
            panelPrefs.registerOnSharedPreferenceChangeListener(panelPrefListener);
            refreshMacTouchIfVisible();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (resumedOnce && page == Page.CAT_NAVIGATION && Device.current(this) == Device.PHONE
                && micEnabled != MicLink.enabled(this)) render();
        if (resumedOnce && Device.current(this) == Device.MAC) {
            if (page == Page.CAT_DEVICE) {
                if (desktopDetail != null) desktopDetail.setText(desktopSummary());
                refreshMacTouchIfVisible();
            } else if (page == Page.MAC_DESKTOP && !isFinishing() && !isDestroyed()) render();
        }
        if (lanDetail != null) lanDetail.setText(lanSummary());
        resumedOnce = true;
    }

    @Override protected void onStop() {
        diagnostics.pause();
        if (displayManager != null) displayManager.unregisterDisplayListener(desktopDisplayListener);
        if (panelPrefs != null) panelPrefs.unregisterOnSharedPreferenceChangeListener(panelPrefListener);
        if (crashes != null) crashes.dismiss();
        super.onStop();
    }
    private boolean collecting, shuttingDown;

    @Override
    protected void onActivityResult(int request, int result, android.content.Intent data) {
        super.onActivityResult(request, result, data);
        InstallActivity.picked(this, request, result, data);
        AndroidFolder.picked(this, request, result, data);
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowBrightness.apply(this);
        ui = new Ui(this);
        WHITE = ui.textPrimary;
        GREY = ui.textSecondary;
        GREEN = ui.ok;
        RED = ui.error;

        scaffold = new OneUiScaffold(this, ui, true);
        scaffold.setBackAction(v -> goBack());
        scroll = scaffold.scroll;
        body = scaffold.body;
        searchBar = buildSearchBar();
        setContentView(scaffold);

        if (saved != null) {
            page = Page.valueOf(saved.getString("page", Page.MAIN.name()));
            textAsset = saved.getString("text");
            showDesktopSetup = saved.getBoolean("desktop_setup", false);
            searchQuery = saved.getString("search_query", "");
        } else {
            String requested = getIntent().getStringExtra(EXTRA_PAGE);
            if (requested != null) {
                try {
                    page = Page.valueOf(requested);
                } catch (IllegalArgumentException ignored) {
                    page = Page.MAIN;
                }
            }
        }
        syncSearchField();
        if (Build.VERSION.SDK_INT >= 33) takeBack();
        render();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("page", page.name());
        out.putString("text", textAsset);
        out.putBoolean("desktop_setup", showDesktopSetup);
        out.putString("search_query", searchQuery);
    }

    @android.annotation.TargetApi(33)
    private void takeBack() {
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {  // before Android 13
        goBack();
    }

    private void goBack() {
        if (page == Page.MAIN && !searchQuery.isEmpty()) {
            clearSearch();
            return;
        }
        switch (page) {
            case MAIN: finish(); return;
            case TEXT: go(Page.LICENSES); return;
            case LICENSES: go(Page.ABOUT); return;
            case MAC_DESKTOP: go(Page.CAT_DEVICE); return;
            default: go(Page.MAIN);
        }
    }

    private void go(Page p) {
        hideKeyboard();
        page = p;
        hint = null;  // a choice's note belongs to the page it was made on
        render();
        scaffold.scrollToTop();
    }

    private LinearLayout buildSearchBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(16), 0, dp(8), 0);
        bar.setMinimumHeight(dp(52));
        bar.setBackground(OneUi.glassPill(this, dp(26)));
        OneUi.applyGlassElevation(bar);

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_oneui_search);
        icon.setColorFilter(GREY);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(dp(20), dp(20));
        iconLp.setMarginEnd(dp(10));
        bar.addView(icon, iconLp);

        searchInput = new EditText(this);
        searchInput.setHint(R.string.settings_search_hint);
        searchInput.setHintTextColor(GREY);
        searchInput.setTextColor(WHITE);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        searchInput.setTypeface(OneUi.font(400));
        searchInput.setBackground(null);
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        searchInput.setPadding(0, dp(12), 0, dp(12));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) {
                if (bindingSearch) return;
                searchQuery = s == null ? "" : s.toString();
                if (searchClear != null) {
                    searchClear.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                }
                if (page == Page.MAIN) renderMainBody();
            }
        });
        bar.addView(searchInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        searchClear = new ImageButton(this);
        searchClear.setImageResource(R.drawable.ic_oneui_close);
        searchClear.setColorFilter(GREY);
        searchClear.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        searchClear.setPadding(dp(10), dp(10), dp(10), dp(10));
        searchClear.setBackground(ui.roundRipple(dp(18), Color.TRANSPARENT));
        searchClear.setContentDescription(getString(R.string.settings_search_clear));
        searchClear.setVisibility(View.GONE);
        searchClear.setOnClickListener(v -> clearSearch());
        bar.addView(searchClear, new LinearLayout.LayoutParams(dp(38), dp(38)));
        return bar;
    }

    private void syncSearchField() {
        if (searchInput == null) return;
        bindingSearch = true;
        searchInput.setText(searchQuery);
        searchInput.setSelection(searchQuery.length());
        if (searchClear != null) {
            searchClear.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
        }
        bindingSearch = false;
    }

    private void clearSearch() {
        searchQuery = "";
        syncSearchField();
        hideKeyboard();
        if (page == Page.MAIN) renderMainBody();
    }

    private void hideKeyboard() {
        if (searchInput == null) return;
        searchInput.clearFocus();
        InputMethodManager imm = getSystemService(InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
    }

    private void setPageTitle(int resId) {
        pageTitle = getString(resId);
    }

    private void render() {
        body.removeAllViews();
        logsDetail = desktopDetail = macTouchDetail = lanDetail = null;
        pageTitle = "";
        pageSubtitle = null;
        pageHeaderIcon = null;
        scaffold.setStartCollapsed(page == Page.TEXT);
        scaffold.setBottomBar(page == Page.MAIN ? searchBar : null);
        switch (page) {
            case MAIN: main(); break;
            case CAT_DEVICE: catDevice(); break;
            case CAT_DISPLAY: catDisplay(); break;
            case CAT_APPS: catApps(); break;
            case CAT_NAVIGATION: catNavigation(); break;
            case CAT_DIAGNOSTICS: catDiagnostics(); break;
            case ABOUT: about(); break;
            case LICENSES: licenses(); break;
            case TEXT: text(); break;
            case MAC_DESKTOP: macDesktop(); break;
        }
        scaffold.setHeader(pageTitle, pageSubtitle, pageHeaderIcon);
    }

    // ---- the pages ----

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == REQUEST_LAN && results.length > 0) {
            getSharedPreferences("panel", MODE_PRIVATE).edit().putBoolean("lanAsked", true).apply();
            if (lanDetail != null) lanDetail.setText(lanSummary());
        } else if (request == MicLink.REQUEST) {
            boolean granted = results.length > 0 &&
                    results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            MicLink.toggle(this, granted);
            render();
            if (!granted && results.length > 0 && !isFinishing() && !isDestroyed()
                    && !shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)) {
                Dialogs.builder(this).setTitle(R.string.mic_input).setMessage(R.string.mic_denied)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.settings_title, (dialog, which) -> {
                            try {
                                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.fromParts("package", getPackageName(), null)));
                            } catch (ActivityNotFoundException e) {
                                openSettingsAction(Settings.ACTION_SETTINGS);
                            }
                        }).show();
            }
        }
    }

    private void main() {
        setPageTitle(R.string.settings_title);
        Device current = Device.current(this);

        TextView chip = new TextView(this);
        chip.setText(current.name + " · " + current.system + " " + current.version);
        chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        chip.setTypeface(OneUi.font(500));
        chip.setTextColor(ui.accent);
        GradientDrawable chipBg = new GradientDrawable();
        chipBg.setColor(ui.accentContainer);
        chipBg.setCornerRadius(dp(12));
        chip.setBackground(chipBg);
        chip.setPadding(dp(12), dp(4), dp(12), dp(4));
        pageSubtitle = chip;

        // Clean up any leftover deletion trash from an interrupted session.
        if (!deleting && Kernel.trash(this).exists())
            finishDeleting(null);

        renderMainBody();
    }

    private void renderMainBody() {
        body.removeAllViews();
        Device current = Device.current(this);
        String query = searchQuery == null ? "" : searchQuery.trim().toLowerCase(Locale.ROOT);
        if (!query.isEmpty()) {
            List<SearchEntry> matches = new ArrayList<>();
            for (SearchEntry entry : buildSearchIndex(current)) {
                String haystack = (entry.title + " " + (entry.summary == null ? "" : entry.summary)
                        + " " + entry.keywords).toLowerCase(Locale.ROOT);
                if (haystack.contains(query)) matches.add(entry);
            }
            if (matches.isEmpty()) {
                TextView empty = label(body, getString(R.string.settings_search_empty), 15, GREY);
                empty.setTypeface(OneUi.font(500));
                empty.setGravity(Gravity.CENTER_HORIZONTAL);
                empty.setPadding(dp(24), dp(48), dp(24), dp(48));
                return;
            }
            LinearLayout card = group(null);
            for (SearchEntry entry : matches) {
                View.OnClickListener click = v -> {
                    hideKeyboard();
                    searchQuery = "";
                    syncSearchField();
                    entry.open.run();
                };
                if (entry.danger) {
                    ui.dangerRow(card, entry.iconRes, entry.title, entry.summary, click);
                } else {
                    ui.categoryRow(card, entry.iconRes, entry.badgeColor, entry.title, entry.summary, click);
                }
            }
            return;
        }

        // Card 1: primary One UI 8.5 / 9 categories.
        LinearLayout primary = group(null);
        String deviceSummary = current.name + " · " + current.system + " " + current.version;
        ui.categoryRow(primary, R.drawable.ic_oneui_device, getColor(R.color.badge_device),
                getString(R.string.settings_cat_device), deviceSummary, v -> go(Page.CAT_DEVICE));

        String displaySummary = displayCategorySummary(current);
        ui.categoryRow(primary, R.drawable.ic_oneui_display, getColor(R.color.badge_display),
                getString(R.string.settings_cat_display), displaySummary, v -> go(Page.CAT_DISPLAY));

        if (current.ios()) {
            String appsSummary = getString(current == Device.PAD
                    ? R.string.settings_cat_apps_summary_pad : R.string.settings_cat_apps_summary);
            ui.categoryRow(primary, R.drawable.ic_oneui_apps, getColor(R.color.badge_apps),
                    getString(R.string.settings_cat_apps), appsSummary, v -> go(Page.CAT_APPS));
        }

        if (current == Device.PHONE) {
            ui.categoryRow(primary, R.drawable.ic_oneui_navigation, getColor(R.color.badge_navigation),
                    getString(R.string.settings_cat_navigation),
                    getString(R.string.settings_cat_nav_summary), v -> go(Page.CAT_NAVIGATION));
        }

        // Card 2: diagnostics, support & about.
        LinearLayout support = group(null);
        ui.categoryRow(support, R.drawable.ic_oneui_diagnostics, getColor(R.color.badge_diagnostics),
                getString(R.string.settings_cat_diagnostics),
                getString(R.string.settings_cat_diag_summary), v -> go(Page.CAT_DIAGNOSTICS));
        ui.categoryRow(support, R.drawable.ic_oneui_about, getColor(R.color.badge_about),
                getString(R.string.settings_cat_about),
                getString(R.string.settings_version, version()), v -> go(Page.ABOUT));

        // Card 3: power action.
        LinearLayout power = group(getString(R.string.settings_section_power));
        ui.dangerRow(power, R.drawable.ic_oneui_power,
                getString(R.string.settings_shutdown_all),
                getString(R.string.settings_shutdown_all_detail), v -> confirmShutdownAll());
    }

    private List<SearchEntry> buildSearchIndex(Device current) {
        List<SearchEntry> list = new ArrayList<>();
        int cDev = getColor(R.color.badge_device);
        int cDisp = getColor(R.color.badge_display);
        int cApps = getColor(R.color.badge_apps);
        int cNav = getColor(R.color.badge_navigation);
        int cDiag = getColor(R.color.badge_diagnostics);
        int cAbout = getColor(R.color.badge_about);

        list.add(new SearchEntry(getString(R.string.settings_cat_device),
                current.name + " · " + current.system + " " + current.version,
                "system switch device firmware safe mode", R.drawable.ic_oneui_device, cDev, false,
                () -> go(Page.CAT_DEVICE)));
        list.add(new SearchEntry(getString(R.string.settings_serial),
                getString(R.string.settings_cat_device),
                "serial number identity model", R.drawable.ic_oneui_device, cDev, false,
                () -> go(Page.CAT_DEVICE)));
        if (current == Device.MAC) {
            list.add(new SearchEntry(getString(R.string.mac_desktop_title),
                    desktopSummary(), "mac desktop scrcpy display trackpad keyboard",
                    R.drawable.ic_oneui_device, cDev, false, () -> go(Page.MAC_DESKTOP)));
        }
        list.add(new SearchEntry(getString(R.string.settings_delete_system),
                getString(R.string.settings_delete_system_detail),
                "delete storage remove reset", R.drawable.ic_oneui_device, cDev, false,
                () -> go(Page.CAT_DEVICE)));

        list.add(new SearchEntry(getString(R.string.settings_cat_display),
                displayCategorySummary(current),
                "display graphics refresh hz resolution scale gpu turnip driver",
                R.drawable.ic_oneui_display, cDisp, false, () -> go(Page.CAT_DISPLAY)));
        list.add(new SearchEntry(getString(R.string.panel_brightness),
                getString(R.string.panel_brightness_follow),
                "brightness screen light dim", R.drawable.ic_oneui_display, cDisp, false,
                () -> go(Page.CAT_DISPLAY)));
        list.add(new SearchEntry(getString(R.string.settings_refresh),
                getString(Gpu.RefreshMode.current(this).label),
                "refresh rate fps 60 120 hz smooth", R.drawable.ic_oneui_display, cDisp, false,
                () -> go(Page.CAT_DISPLAY)));
        if (current == Device.PHONE) {
            list.add(new SearchEntry(getString(R.string.settings_dynamic_island),
                    getString(R.string.settings_cat_display),
                    "dynamic island notch pill activities", R.drawable.ic_oneui_display, cDisp, false,
                    () -> go(Page.CAT_DISPLAY)));
        }
        if (Gpu.carriesTurnip(this)) {
            list.add(new SearchEntry(getString(R.string.settings_gpu_driver),
                    getString(R.string.settings_advanced_graphics),
                    "gpu vulkan turnip mesa driver graphics", R.drawable.ic_oneui_display, cDisp, false,
                    () -> go(Page.CAT_DISPLAY)));
        }

        if (current.ios()) {
            list.add(new SearchEntry(getString(R.string.ipa_pick),
                    getString(R.string.ipa_pick_detail, current.system),
                    "install ipa tipa app sideload", R.drawable.ic_oneui_apps, cApps, false,
                    () -> go(Page.CAT_APPS)));
            list.add(new SearchEntry(getString(R.string.folder_title),
                    getString(R.string.folder_detail),
                    "files folder share documents android", R.drawable.ic_oneui_apps, cApps, false,
                    () -> go(Page.CAT_APPS)));
            list.add(new SearchEntry(getString(R.string.ipa_history),
                    getString(R.string.ipa_history_detail),
                    "install history status", R.drawable.ic_oneui_apps, cApps, false,
                    () -> go(Page.CAT_APPS)));
            if (current == Device.PHONE) {
                list.add(new SearchEntry(getString(R.string.clip_title),
                        getString(R.string.clip_detail),
                        "clipboard copy paste", R.drawable.ic_oneui_apps, cApps, false,
                        () -> go(Page.CAT_APPS)));
            }
        }

        if (current == Device.PHONE) {
            list.add(new SearchEntry(getString(R.string.settings_cat_navigation),
                    getString(R.string.settings_cat_nav_summary),
                    "navigation quick button pip bar camera mic microphone",
                    R.drawable.ic_oneui_navigation, cNav, false, () -> go(Page.CAT_NAVIGATION)));
            list.add(new SearchEntry(getString(R.string.nav_button),
                    getString(R.string.nav_button_detail),
                    "floating quick actions assistive", R.drawable.ic_oneui_navigation, cNav, false,
                    () -> go(Page.CAT_NAVIGATION)));
            list.add(new SearchEntry(getString(R.string.settings_camera),
                    getString(R.string.settings_camera_detail),
                    "camera photo video lens", R.drawable.ic_oneui_navigation, cNav, false,
                    () -> go(Page.CAT_NAVIGATION)));
            list.add(new SearchEntry(getString(R.string.mic_input),
                    getString(R.string.settings_section_hardware),
                    "microphone audio voice record", R.drawable.ic_oneui_navigation, cNav, false,
                    () -> go(Page.CAT_NAVIGATION)));
        }

        list.add(new SearchEntry(getString(R.string.settings_performance),
                getString(R.string.settings_performance_detail),
                "fps performance overlay hud stats", R.drawable.ic_oneui_diagnostics, cDiag, false,
                () -> go(Page.CAT_DIAGNOSTICS)));
        list.add(new SearchEntry(getString(R.string.settings_logs),
                getString(R.string.settings_logs_detail),
                "logs share bug report zip diagnostics", R.drawable.ic_oneui_diagnostics, cDiag, false,
                () -> go(Page.CAT_DIAGNOSTICS)));
        if (current.ios()) {
            list.add(new SearchEntry(getString(R.string.net_check),
                    getString(R.string.net_check_detail),
                    "network wifi dns internet check", R.drawable.ic_oneui_diagnostics, cDiag, false,
                    () -> go(Page.CAT_DIAGNOSTICS)));
            list.add(new SearchEntry(getString(R.string.crashes_title),
                    getString(R.string.crashes_detail),
                    "crash log exit report", R.drawable.ic_oneui_diagnostics, cDiag, false,
                    () -> go(Page.CAT_DIAGNOSTICS)));
        }

        list.add(new SearchEntry(getString(R.string.settings_cat_about),
                getString(R.string.settings_version, version()),
                "about version source github licenses", R.drawable.ic_oneui_about, cAbout, false,
                () -> go(Page.ABOUT)));
        list.add(new SearchEntry(getString(R.string.settings_licenses),
                getString(R.string.settings_cat_about),
                "open source gpl notices license", R.drawable.ic_oneui_about, cAbout, false,
                () -> go(Page.LICENSES)));

        list.add(new SearchEntry(getString(R.string.settings_shutdown_all),
                getString(R.string.settings_shutdown_all_detail),
                "power stop quit close exit shutdown", R.drawable.ic_oneui_power, 0, true,
                this::confirmShutdownAll));
        return list;
    }

    private String displayCategorySummary(Device current) {
        Gpu.RefreshMode refresh = Gpu.RefreshMode.current(this);
        String base = getString(refresh.label);
        if (current == Device.PHONE) {
            android.content.SharedPreferences prefs = getSharedPreferences(PhoneDisplay.PREFS, MODE_PRIVATE);
            PhoneDisplay display = Device.phoneDisplay(this, prefs.getInt(PhoneDisplay.WIDTH, 390),
                    prefs.getInt(PhoneDisplay.SCALE, 3));
            String summary = base + " · " + display.points + " pt · " + display.scale + "×";
            if (!"off".equals(getSharedPreferences("panel", MODE_PRIVATE).getString(Kernel.DYNAMIC_ISLAND, "off")))
                summary += " · " + getString(R.string.settings_dynamic_island);
            return summary;
        }
        return base;
    }

    private void catDevice() {
        setPageTitle(R.string.settings_cat_device);
        Device current = Device.current(this);

        LinearLayout systems = group(getString(R.string.settings_section_system));
        for (Device d : Device.listed()) {
            boolean now = d == current;
            String detail = d.system + " " + d.version + (now ? " · " + getString(R.string.settings_device_current) : "");
            row(systems, d.name, detail, v -> { if (!now) switchTo(d); });
        }

        if (current == Device.MAC) {
            LinearLayout desktop = group(getString(R.string.mac_desktop_title));
            desktopDetail = row(desktop, getString(R.string.mac_desktop_title), desktopSummary(), v -> go(Page.MAC_DESKTOP));
            android.content.SharedPreferences prefs = getSharedPreferences("panel", MODE_PRIVATE);
            String label = getString(R.string.settings_mac_touch);
            String[] modes = {getString(R.string.settings_mac_touchscreen), getString(R.string.settings_mac_trackpad)};
            macTouchDetail = row(desktop, label,
                    modes[prefs.getBoolean(PanelView.MAC_TRACKPAD, false) ? 1 : 0], v -> {
                        int currentSelected = prefs.getBoolean(PanelView.MAC_TRACKPAD, false) ? 1 : 0;
                        ui.choose(label, modes, currentSelected, which -> {
                            boolean wantTrackpad = which == 1;
                            if (wantTrackpad == prefs.getBoolean(PanelView.MAC_TRACKPAD, false)) return;
                            prefs.edit().putBoolean(PanelView.MAC_TRACKPAD, wantTrackpad).apply();
                            render();
                        });
                    });
            boolean kbButton = prefs.getBoolean(MacControls.PREF_KEYBOARD_BUTTON, true);
            ui.switchRow(desktop, getString(R.string.settings_mac_keyboard_button),
                    getString(R.string.settings_mac_keyboard_button_detail), kbButton,
                    (button, checked) -> prefs.edit().putBoolean(MacControls.PREF_KEYBOARD_BUTTON, checked).apply());
            ui.footer(desktop, getString(R.string.settings_mac_touch_external));
        }

        LinearLayout mgmt = group(getString(R.string.settings_section_storage));
        if (current == Device.PHONE && current.installed(this))
            row(mgmt, getString(R.string.safe_start), getString(R.string.safe_detail), v -> safeStart());
        boolean installed = false;
        for (Device d : Device.listed()) installed |= d.installed(this);
        if (installed)
            row(mgmt, getString(R.string.settings_delete_system), getString(R.string.settings_delete_system_detail),
                    v -> deleteSystem());
        if (current == Device.WATCH) {
            boolean on = BatteryLink.watchOnCharger(this);
            ui.switchRow(mgmt, getString(R.string.settings_watch_charger),
                    getString(on ? R.string.settings_watch_charger_on : R.string.settings_watch_charger_off), on,
                    (button, checked) -> {
                        BatteryLink.setWatchOnCharger(this, checked);
                        button.post(this::render);
                    });
        }
        String customSerial = Kernel.serial(this);
        String serialDetail = customSerial != null
                ? customSerial
                : getString(R.string.settings_serial_default, Kernel.defaultSerial(this));
        row(mgmt, getString(R.string.settings_serial), serialDetail, v -> editSerial());
    }

    private void catDisplay() {
        setPageTitle(R.string.settings_cat_display);
        Device current = Device.current(this);

        if (current == Device.PHONE) {
            android.content.SharedPreferences prefs = getSharedPreferences(PhoneDisplay.PREFS, MODE_PRIVATE);
            PhoneDisplay display = Device.phoneDisplay(this, prefs.getInt(PhoneDisplay.WIDTH, 390),
                    prefs.getInt(PhoneDisplay.SCALE, 3));
            LinearLayout screen = group(getString(R.string.phone_display));
            row(screen, getString(R.string.phone_zoom), getString(R.string.phone_points, display.points),
                    v -> chooseDisplay(prefs, display, true));
            row(screen, getString(R.string.phone_quality), qualityLabel(display),
                    v -> chooseDisplay(prefs, display, false));
            ui.switchRow(screen, getString(R.string.phone_pixel_perfect),
                    getString(R.string.phone_pixel_perfect_detail),
                    prefs.getBoolean(PhoneDisplay.PIXEL_PERFECT, false),
                    (button, checked) -> prefs.edit().putBoolean(PhoneDisplay.PIXEL_PERFECT, checked).apply());
            ui.footer(screen, hint != null ? hint : getString(R.string.display_next_boot));

            android.content.SharedPreferences panelPrefs = getSharedPreferences("panel", MODE_PRIVATE);
            String islandLabel = getString(R.string.settings_dynamic_island);
            String[] islandValues = {"off", "activities", "always"};
            String[] islandLabels = {
                    getString(R.string.settings_dynamic_island_off),
                    getString(R.string.settings_dynamic_island_activities),
                    getString(R.string.settings_dynamic_island_always)
            };
            String islandCurrent = panelPrefs.getString(Kernel.DYNAMIC_ISLAND, "off");
            int islandIndex = 0;
            for (int i = 0; i < islandValues.length; i++) {
                if (islandValues[i].equals(islandCurrent)) {
                    islandIndex = i;
                    break;
                }
            }
            LinearLayout islandGroup = group(islandLabel);
            final int selectedIsland = islandIndex;
            row(islandGroup, islandLabel, islandLabels[selectedIsland], v ->
                    ui.choose(islandLabel, islandLabels, selectedIsland, which -> {
                        String next = islandValues[which];
                        if (next.equals(panelPrefs.getString(Kernel.DYNAMIC_ISLAND, "off"))) return;
                        panelPrefs.edit().putString(Kernel.DYNAMIC_ISLAND, next).apply();
                        render();
                    }));
            ui.footer(islandGroup, getString(R.string.settings_dynamic_island_detail));
        }

        LinearLayout bright = group(getString(R.string.panel_brightness));
        android.widget.SeekBar brightness = new android.widget.SeekBar(this);
        OneUiSwitch follow = WindowBrightness.controls(this, null, brightness);
        ui.controlRow(bright, getString(R.string.panel_brightness_follow), null, follow,
                v -> follow.performClick());
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bar.setMarginStart(dp(12));
        bar.setMarginEnd(dp(12));
        bar.topMargin = dp(4);
        bar.bottomMargin = dp(16);
        bright.addView(brightness, bar);

        Gpu.RefreshMode refresh = Gpu.RefreshMode.current(this);
        LinearLayout rate = group(getString(R.string.settings_refresh));
        ui.row(rate, getString(R.string.settings_refresh), getString(refresh.detail),
                R.string.settings_refresh_help, v -> chooseRefreshMode(refresh));
        ui.footer(rate, current.words(getString(R.string.display_next_boot)));

        if (Gpu.carriesTurnip(this)) {
            Gpu.DriverMode driver = Gpu.DriverMode.current(this);
            Gpu.TurnipMode mode = Gpu.TurnipMode.current(this);
            LinearLayout gpu = group(getString(R.string.settings_advanced_graphics));
            row(gpu, getString(R.string.settings_gpu_driver), getString(driver.label),
                    v -> chooseDriverMode(driver));
            ui.row(gpu, getString(R.string.settings_turnip_mode),
                    getString(R.string.settings_turnip_detail, getString(mode.label)),
                    R.string.settings_turnip_help, v -> chooseTurnipMode(mode));
            ui.footer(gpu, current.words(getString(R.string.display_next_boot)));
        }
    }

    private void catApps() {
        setPageTitle(R.string.settings_cat_apps);
        Device current = Device.current(this);
        if (!current.ios()) {
            go(Page.MAIN);
            return;
        }
        LinearLayout apps = group(getString(R.string.settings_cat_apps));
        row(apps, getString(R.string.ipa_pick), getString(R.string.ipa_pick_detail, current.system),
                v -> InstallActivity.pick(this));
        row(apps, getString(R.string.share_install), getString(current == Device.PAD ? R.string.share_detail_pad : R.string.share_detail),
                v -> Installer.manageHelper(this, current));
        row(apps, getString(R.string.folder_title), getString(R.string.folder_detail),
                v -> AndroidFolder.choose(this, current));
        row(apps, getString(R.string.ipa_history), getString(R.string.ipa_history_detail),
                v -> { Installer.recover(this); InstallHistory.show(this); });
        if (current == Device.PHONE) {
            LinearLayout clip = group(null);
            row(clip, getString(R.string.clip_title), getString(R.string.clip_detail),
                    v -> GuestClipboard.menu(this));
        }
    }

    private void catNavigation() {
        setPageTitle(R.string.settings_cat_navigation);
        Device current = Device.current(this);
        if (current != Device.PHONE) {
            go(Page.MAIN);
            return;
        }
        android.content.SharedPreferences prefs = getSharedPreferences("panel", MODE_PRIVATE);

        LinearLayout nav = group(getString(R.string.nav_title));
        row(nav, getString(R.string.nav_title), getString(R.string.nav_detail), v -> {
            startActivity(new android.content.Intent(this, MainActivity.class)
                    .setAction(GuestQuickActions.ACTION)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                            | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                            | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
        });
        ui.switchRow(nav, getString(R.string.nav_button), getString(R.string.nav_button_detail),
                prefs.getBoolean(QuickButton.ENABLED, false),
                (button, checked) -> prefs.edit().putBoolean(QuickButton.ENABLED, checked).apply());
        if (MainActivity.hasPip(this)) {
            boolean on = prefs.getBoolean(MainActivity.PIP, false);
            ui.switchRow(nav, getString(R.string.settings_pip),
                    getString(on ? R.string.settings_pip_on : R.string.settings_pip_off, current.words(current.kind)), on,
                    (button, checked) -> {
                        prefs.edit().putBoolean(MainActivity.PIP, checked).apply();
                        button.post(this::render);
                    });
        }
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            boolean on = prefs.getBoolean(MainActivity.NAV_BAR, false);
            ui.switchRow(nav, getString(R.string.settings_nav_bar),
                    getString(on ? R.string.settings_nav_bar_on : R.string.settings_nav_bar_off), on,
                    (button, checked) -> {
                        prefs.edit().putBoolean(MainActivity.NAV_BAR, checked).apply();
                        button.post(this::render);
                    });
        }

        LinearLayout hardware = group(getString(R.string.settings_section_hardware));
        ui.switchRow(hardware, getString(R.string.settings_camera), getString(R.string.settings_camera_detail),
                prefs.getBoolean(CameraLink.ENABLED, true),
                (button, checked) -> prefs.edit().putBoolean(CameraLink.ENABLED, checked).apply());
        boolean optedIn = MicLink.optedIn(this);
        micEnabled = MicLink.enabled(this);
        ui.switchRow(hardware, getString(R.string.mic_input),
                getString(!optedIn ? R.string.mic_disabled :
                        micEnabled ? R.string.mic_enabled : R.string.mic_revoked), optedIn,
                (button, checked) -> {
                    MicLink.toggle(this, checked);
                    button.post(this::render);
                });
    }

    private void catDiagnostics() {
        setPageTitle(R.string.settings_cat_diagnostics);
        Device current = Device.current(this);

        LinearLayout checks = group(getString(R.string.settings_cat_diagnostics));
        ui.switchRow(checks, getString(R.string.settings_performance),
                getString(R.string.settings_performance_detail), PerformanceOverlay.enabled(this),
                (button, checked) -> PerformanceOverlay.setEnabled(this, checked));
        if (current.ios()) {
            row(checks, getString(R.string.net_check), getString(R.string.net_check_detail),
                    v -> NetworkCheck.show(this, current));
        }
        if (Build.VERSION.SDK_INT >= 37) {
            lanDetail = row(checks, getString(R.string.net_lan), getString(lanSummary()), v -> manageLan());
        }

        LinearLayout support = group(getString(R.string.settings_section_support));
        row(support, getString(R.string.settings_feedback), getString(R.string.settings_feedback_detail), v -> feedback());
        logsDetail = ui.row(support, getString(R.string.settings_logs), getString(R.string.settings_logs_detail),
                R.string.settings_logs_help, v -> shareLogs());
        if (collecting) logsDetail.setText(R.string.logs_collecting);

        LinearLayout dev = group(getString(R.string.settings_developer_diagnostics));
        row(dev, getString(R.string.diag_title), null, v -> diagnostics.show(this));
        row(dev, getString(R.string.exit_title), getString(R.string.exit_detail), v -> ExitReport.preview(this));
        if (current.ios())
            row(dev, getString(R.string.crashes_title), getString(R.string.crashes_detail), v -> showCrashes());
        if (Gpu.supportsHost()) {
            ui.switchRow(dev, getString(R.string.settings_gpu_verbose),
                    getString(R.string.settings_gpu_verbose_detail), Gpu.verboseLog(this),
                    (button, checked) -> Gpu.setVerboseLog(this, checked));
        }
    }

    private void chooseRefreshMode(Gpu.RefreshMode current) {
        Gpu.RefreshMode[] modes = Gpu.RefreshMode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = getString(modes[i].label);
        ui.choose(getString(R.string.settings_refresh), labels, current.ordinal(), which -> {
            modes[which].save(this);
            render();
        });
    }

    private void chooseDriverMode(Gpu.DriverMode current) {
        Gpu.DriverMode[] modes = Gpu.DriverMode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = getString(modes[i].label);
        ui.choose(getString(R.string.settings_gpu_driver), labels, current.ordinal(), which -> {
            modes[which].save(this);
            render();
        });
    }

    private void chooseTurnipMode(Gpu.TurnipMode current) {
        Gpu.TurnipMode[] modes = Gpu.TurnipMode.values();
        String[] labels = new String[modes.length];
        for (int i = 0; i < modes.length; i++) labels[i] = getString(modes[i].label);
        ui.choose(getString(R.string.settings_turnip_mode), labels, current.ordinal(), which -> {
            modes[which].save(this);
            render();
        });
    }

    /** Edits the serial number reported to the guest OS (Settings > General > About). */
    private void editSerial() {
        String system = Device.current(this).system;
        String defaultSerial = Kernel.defaultSerial(this);
        String current = Kernel.serial(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(8), dp(24), dp(4));
        label(content, getString(R.string.settings_serial_detail, system, defaultSerial), 14, GREY);
        android.widget.EditText edit = new android.widget.EditText(this);
        edit.setSingleLine(true);
        edit.setTypeface(Typeface.MONOSPACE);
        edit.setTextColor(WHITE);
        edit.setHintTextColor(GREY);
        edit.setHint(defaultSerial);
        edit.setBackgroundResource(R.drawable.dialog_input_bg);
        int fieldPad = dp(14);
        edit.setPadding(fieldPad, dp(12), fieldPad, dp(12));
        edit.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setFilters(new android.text.InputFilter[] {
                new android.text.InputFilter.LengthFilter(Kernel.MAX_SERIAL_LENGTH)
        });
        if (current != null) {
            edit.setText(current);
            edit.setSelection(current.length());
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        content.addView(edit, lp);

        AlertDialog dialog = Dialogs.builder(this)
                .setTitle(R.string.settings_serial)
                .setView(content)
                .setNegativeButton(android.R.string.cancel, null)
                .setNeutralButton(R.string.settings_serial_random, null)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        dialog.setOnShowListener(d -> {
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                String generated = Kernel.randomSerial();
                edit.setError(null);
                edit.setText(generated);
                edit.setSelection(generated.length());
            });
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                String raw = edit.getText().toString().trim();
                if (!raw.isEmpty() && !Kernel.isValidSerial(raw)) {
                    edit.setError(getString(R.string.settings_serial_invalid));
                    return;
                }
                String before = Kernel.effectiveSerial(this);
                try {
                    Kernel.setSerial(this, raw);
                } catch (IOException | IllegalArgumentException e) {
                    android.widget.Toast.makeText(this,
                            getString(R.string.settings_serial_failed, String.valueOf(e.getMessage())),
                            android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                String after = Kernel.effectiveSerial(this);
                dialog.dismiss();
                render();
                if (before.equals(after)) return;
                if (Kernel.hasFirmware(this) && !DownloadService.running() && !Installer.busy()) {
                    offerSerialRestart(system);
                } else {
                    android.widget.Toast.makeText(this, getString(R.string.settings_serial_saved, system),
                            android.widget.Toast.LENGTH_LONG).show();
                }
            });
        });
        dialog.show();
    }

    private void offerSerialRestart(String system) {
        Dialogs.danger(Dialogs.builder(this)
                .setTitle(getString(R.string.settings_serial_restart, system))
                .setMessage(getString(R.string.settings_serial_restart_detail, system))
                .setNegativeButton(R.string.update_later, null)
                .setPositiveButton(R.string.settings_serial_restart_now, (dialog, which) -> {
                    final android.content.Context app = getApplicationContext();
                    new Thread(() -> {
                        Kernel.restart(app);
                        runOnUiThread(() -> {
                            startActivity(new android.content.Intent(app, MainActivity.class)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                            | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK));
                            finish();
                        });
                    }, "restart guest").start();
                })
                .show());
    }

    /**
     * Stops every running iDroid system and closes the app so Android can reclaim all of its
     * memory. Not while a firmware is downloaded or installed, as for a switch.
     */
    private void confirmShutdownAll() {
        if (shuttingDown) return;
        if (DownloadService.running()) {
            android.widget.Toast.makeText(this, R.string.settings_device_busy, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Dialogs.danger(Dialogs.builder(this)
                .setTitle(R.string.settings_shutdown_all_confirm)
                .setMessage(R.string.settings_shutdown_all_confirm_detail)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.settings_shutdown_all_action, (dialog, which) -> shutdownAll())
                .show());
    }

    private void shutdownAll() {
        if (shuttingDown) return;
        shuttingDown = true;
        LocationLink.stop(this);
        new Thread(() -> {
            Kernel.shutdownAll();
            runOnUiThread(() -> {
                MainActivity.closeTask();
                if (!isFinishing() && !isDestroyed()) finishAndRemoveTask();
                // finishAndRemoveTask removes the tasks, but Android may keep the process
                // cached; end it after the activities are gone so no iDroid memory stays.
                new Handler(Looper.getMainLooper()).postDelayed(
                        () -> android.os.Process.killProcess(android.os.Process.myPid()), 300);
            });
        }, "shutdown-all").start();
    }

    /**
     * Makes the app the other device: the one that runs is powered off, and the app opens
     * again as the other, at the guide's firmware step if that one has none yet. Not while a
     * firmware is downloaded or installed: that is the current device's.
     */
    private void switchTo(Device d) {
        if (DownloadService.running()) {
            android.widget.Toast.makeText(this, R.string.settings_device_busy, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        Dialogs.builder(this)
                .setTitle(getString(R.string.settings_device_switch, d.name))
                .setMessage(getString(R.string.settings_device_switch_detail, Device.current(this).name))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    final android.content.Context app = getApplicationContext();
                    new Thread(() -> {
                        Kernel.switchTo(app, d);
                        runOnUiThread(() -> {
                            startActivity(new android.content.Intent(app, MainActivity.class)
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                            | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK));
                            finish();
                        });
                    }, "switch device").start();
                })
                .show();
    }

    /** Whether a system is being deleted (deleteSystem), on the main thread. */
    private static boolean deleting;

    /**
     * A device's system deleted, to free its storage (tiann/iDroid#1291): one of those
     * installed, after asking, since its apps and data go with it. Not while a firmware is
     * downloaded or installed, as for a switch.
     */
    private void deleteSystem() {
        if (deleting) return;  // it says when it is done
        if (DownloadService.running()) {
            android.widget.Toast.makeText(this, R.string.settings_device_busy, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (Installer.busy()) {  // an IPA unpacked into a root: the deletion would wait for it
            android.widget.Toast.makeText(this, R.string.settings_delete_system_installing, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        java.util.List<Device> installed = new java.util.ArrayList<>();
        for (Device d : Device.listed()) if (d.installed(this)) installed.add(d);
        String[] names = new String[installed.size()];
        for (int i = 0; i < names.length; i++) {
            Device d = installed.get(i);
            names[i] = d.name + " · " + d.system + " " + d.version;
        }
        Dialogs.builder(this)
                .setTitle(R.string.settings_delete_system_choose)
                .setItems(names, (dialog, which) -> confirmDelete(installed.get(which)))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void confirmDelete(Device d) {
        boolean now = d == Device.current(this);
        Dialogs.danger(Dialogs.builder(this)
                .setTitle(getString(R.string.settings_delete_system_confirm, d.system, d.name))
                .setMessage(getString(R.string.settings_delete_system_confirm_detail, d.name)
                        + (now ? "\n\n" + getString(R.string.settings_delete_system_running, d.name) : ""))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.settings_delete_system_delete, (dialog, which) -> {
                    if (DownloadService.running() || deleting) return;
                    if (Installer.busy()) {  // an IPA came while the dialog was open
                        android.widget.Toast.makeText(this, R.string.settings_delete_system_installing, android.widget.Toast.LENGTH_LONG).show();
                        return;
                    }
                    deleting = true;
                    final android.content.Context app = getApplicationContext();
                    new Thread(() -> {
                        // Between the IPA worker's tasks: none is unpacking into this root as it
                        // goes, and the ones after leave it alone.
                        boolean moved;
                        try {
                            moved = Installer.between(() -> Kernel.deleteSystem(app, d));
                        } catch (Exception e) {
                            android.util.Log.e("iDroid", "cannot delete the system of " + d.name, e);
                            moved = false;
                        }
                        final boolean all = moved;
                        runOnUiThread(() -> {
                            if (now) {
                                // The app opens again at the guide's firmware step: this device went
                                // through the steps before it already. A root that could not be moved
                                // is still there to boot, as after a switch.
                                android.content.Intent open = d.installed(app)
                                        ? new android.content.Intent(app, MainActivity.class)
                                        : new android.content.Intent(app, SetupActivity.class).putExtra(SetupActivity.FIRMWARE_STEP, true);
                                startActivity(open.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                                        | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK));
                                finish();
                            } else if (!isFinishing() && !isDestroyed()) {
                                render();
                            }
                            deleting = false;
                            finishDeleting(all ? null : app.getString(R.string.settings_delete_system_failed));
                        });
                    }, "delete system").start();
                })
                .show());
    }

    /**
     * Frees what Kernel.deleteSystem moved aside, in the background (some gigabytes of
     * files take a while), and says how much when it is done; `failed`, if not null, is said instead.
     */
    private void finishDeleting(String failed) {
        deleting = true;
        final android.content.Context app = getApplicationContext();
        final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            long before = Setup.freeStorage(app);
            boolean gone = Kernel.finishDeleting(app);
            long freed = Math.max(0, Setup.freeStorage(app) - before);
            main.post(() -> {
                deleting = false;
                String said = failed != null ? failed
                        : gone ? app.getString(R.string.settings_delete_system_done, Setup.bytes(freed))
                        : app.getString(R.string.settings_delete_system_failed);
                android.widget.Toast.makeText(app, said, android.widget.Toast.LENGTH_LONG).show();
            });
        }, "delete system files").start();
    }

    /** A backing scale and its pixels; at 2× iOS has no status-bar layout, so the clock is not shown. */
    private String qualityLabel(PhoneDisplay mode) {
        if (mode.quality == PhoneDisplay.AUTO) return getString(R.string.phone_quality_auto);
        String label = mode.scale + "× · " + mode.mode();
        return mode.scale == 2 ? label + " · " + getString(R.string.phone_quality_no_clock) : label;
    }

    private void chooseDisplay(android.content.SharedPreferences prefs, PhoneDisplay current, boolean zoom) {
        int[] choices = zoom ? PhoneDisplay.WIDTHS : new int[]{2, 3, PhoneDisplay.AUTO};
        String[] labels = new String[choices.length];
        int checked = 0;
        for (int i = 0; i < choices.length; i++) {
            int n = choices[i];
            if (n == (zoom ? current.points : current.quality)) checked = i;
            labels[i] = zoom ? getString(R.string.phone_points, n)
                    : qualityLabel(Device.phoneDisplay(this, current.points, n));
        }
        ui.choose(getString(zoom ? R.string.phone_zoom : R.string.phone_quality), labels, checked, which -> {
            prefs.edit().putInt(zoom ? PhoneDisplay.WIDTH : PhoneDisplay.SCALE, choices[which]).apply();
            hint = getString(R.string.phone_next_boot);
            render();
        });
    }

    // ---- Desktop on a computer ----

    private int[] currentTargetDisplayMetrics() {
        return Device.macTargetDisplayMetrics(this);
    }

    @SuppressWarnings("deprecation")
    private static String describeDisplay(Display d) {
        if (d == null) return "";
        DisplayMetrics dm = new DisplayMetrics();
        d.getRealMetrics(dm);
        String res = dm.widthPixels > 0 && dm.heightPixels > 0
                ? dm.widthPixels + "x" + dm.heightPixels
                : "";
        String name = d.getName();
        if (name != null) name = name.trim();
        if (name != null && !name.isEmpty() && !res.isEmpty()) return name + " (" + res + ")";
        if (!res.isEmpty()) return res;
        return name != null && !name.isEmpty() ? name : "External";
    }

    private String desktopSummary() {
        Display ext = MacExternalDisplay.pickDisplay(this);
        if (ext != null) return getString(R.string.mac_desktop_summary_connected, describeDisplay(ext));
        MacDesktop.Config cfg = MacDesktopPrefs.load(this);
        if (!cfg.enabled) return getString(R.string.mac_desktop_summary_off);
        int[] dm = currentTargetDisplayMetrics();
        return getString(R.string.mac_desktop_summary_on, MacDesktop.resolutionSummary(cfg, dm[0], dm[1], dm[2]));
    }

    private void macDesktop() {
        setPageTitle(R.string.mac_desktop_title);
        MacDesktop.Config cfg = MacDesktopPrefs.load(this);
        int[] dm = currentTargetDisplayMetrics();
        Display ext = MacExternalDisplay.pickDisplay(this);
        lastMacDisplayDesc = describeDisplay(ext);
        boolean devOn = Setup.developerOptions(this);
        boolean adbOn = MacDesktopPrefs.isUsbDebuggingEnabled(this);

        // 1. Live environment checklist
        LinearLayout envCard = group(getString(R.string.mac_desktop_status_heading));
        LinearLayout envBody = new LinearLayout(this);
        envBody.setOrientation(LinearLayout.VERTICAL);
        envBody.setPadding(dp(16), 0, dp(16), dp(16));
        envCard.addView(envBody);

        String androidFinding;
        int androidColor;
        if (Build.VERSION.SDK_INT >= 35) {
            androidFinding = getString(R.string.mac_desktop_check_android_uhid, Build.VERSION.RELEASE, Build.VERSION.SDK_INT);
            androidColor = GREEN;
        } else if (Build.VERSION.SDK_INT >= 30) {
            androidFinding = getString(R.string.mac_desktop_check_android_mirror, Build.VERSION.RELEASE, Build.VERSION.SDK_INT);
            androidColor = ui.warn;
        } else if (MacDesktop.Mode.supportsVirtualDisplay(Build.VERSION.SDK_INT)) {
            androidFinding = getString(R.string.mac_desktop_check_android_sdk, Build.VERSION.RELEASE, Build.VERSION.SDK_INT);
            androidColor = ui.warn;
        } else {
            androidFinding = getString(R.string.mac_desktop_check_android_mirror_sdk, Build.VERSION.RELEASE, Build.VERSION.SDK_INT);
            androidColor = ui.warn;
        }
        ui.check(envBody, getString(R.string.mac_desktop_check_android), androidFinding, androidColor);
        ui.check(envBody, getString(R.string.mac_desktop_check_dev),
                getString(devOn ? R.string.mac_desktop_check_dev_on : R.string.mac_desktop_check_dev_off),
                devOn ? GREEN : ui.warn);
        if (!devOn) {
            cardButton(envBody, getString(R.string.phantom_open_about),
                    v -> openSettingsAction(Settings.ACTION_DEVICE_INFO_SETTINGS));
        }
        ui.check(envBody, getString(R.string.mac_desktop_check_adb),
                getString(adbOn ? R.string.mac_desktop_check_adb_on : R.string.mac_desktop_check_adb_off),
                adbOn ? GREEN : ui.warn);
        if (devOn && !adbOn) {
            cardButton(envBody, getString(R.string.phantom_open_devoptions),
                    v -> openSettingsAction(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        }
        if (ext != null) {
            ui.check(envBody, getString(R.string.mac_desktop_check_display),
                    getString(R.string.mac_desktop_check_display_found, describeDisplay(ext)), GREEN);
        } else {
            neutralCheckRow(envBody, getString(R.string.mac_desktop_check_display),
                    getString(R.string.mac_desktop_check_display_none));
        }

        // 2. Computer setup guide (scrcpy)
        if (!cfg.setupDone || showDesktopSetup) {
            LinearLayout setupCard = group(getString(R.string.mac_desktop_setup_heading));
            LinearLayout setupBody = new LinearLayout(this);
            setupBody.setOrientation(LinearLayout.VERTICAL);
            setupBody.setPadding(dp(16), dp(12), dp(16), dp(16));
            setupCard.addView(setupBody);

            ui.label(setupBody, getString(R.string.mac_desktop_setup_body), 14, WHITE);
            codeBlockWithOs(setupBody, getString(R.string.mac_desktop_setup_install_label),
                    cfg.hostOs, cfg.hostOs.installCommand(), cfg);
            if (cfg.hostOs == MacDesktop.HostOs.LINUX) {
                TextView linuxNote = ui.label(setupBody, getString(R.string.mac_desktop_setup_linux_note), 13, GREY);
                linuxNote.setPadding(0, dp(8), 0, 0);
            }
            Button releasesBtn = cardButton(setupBody, getString(R.string.mac_desktop_setup_releases),
                    v -> UpdateCheck.open(this, MacDesktop.SCRCPY_RELEASES_URL));
            LinearLayout.LayoutParams relLp = (LinearLayout.LayoutParams) releasesBtn.getLayoutParams();
            relLp.width = LinearLayout.LayoutParams.MATCH_PARENT;
            relLp.topMargin = dp(12);
            relLp.rightMargin = 0;
            releasesBtn.setLayoutParams(relLp);

            Button doneBtn = ui.button(setupBody, getString(R.string.mac_desktop_setup_done), v -> {
                cfg.setupDone = true;
                showDesktopSetup = false;
                MacDesktopPrefs.save(this, cfg);
                render();
            });
            ui.primary(doneBtn);
            LinearLayout.LayoutParams doneLp = (LinearLayout.LayoutParams) doneBtn.getLayoutParams();
            doneLp.width = LinearLayout.LayoutParams.MATCH_PARENT;
            doneLp.topMargin = dp(8);
            doneLp.rightMargin = 0;
            doneBtn.setLayoutParams(doneLp);
        } else {
            LinearLayout setupRow = group(null);
            row(setupRow, getString(R.string.mac_desktop_setup_reopen),
                    getString(R.string.mac_desktop_setup_reopen_detail), v -> {
                        showDesktopSetup = true;
                        render();
                    });
        }

        // 3. Launch command & Start button
        LinearLayout launchCard = group(getString(R.string.mac_desktop_launch_heading));
        LinearLayout launchBody = new LinearLayout(this);
        launchBody.setOrientation(LinearLayout.VERTICAL);
        launchBody.setPadding(dp(16), dp(12), dp(16), dp(16));
        launchCard.addView(launchBody);

        if (cfg.mode.usesScrcpy()) {
            String cmd = MacDesktop.buildCommand(cfg, dm[0], dm[1], dm[2], Build.VERSION.SDK_INT);
            codeBlockWithOs(launchBody, getString(R.string.mac_desktop_launch_cmd_label),
                    cfg.hostOs, cmd, cfg);
            TextView tip = ui.label(launchBody,
                    getString(cfg.hostOs == MacDesktop.HostOs.MACOS
                            ? R.string.mac_desktop_launch_tip_macos : R.string.mac_desktop_launch_tip_pc),
                    13, GREY);
            tip.setPadding(0, dp(10), 0, 0);
        } else {
            ui.label(launchBody, getString(R.string.mac_desktop_launch_external_note), 14, GREY);
        }
        Button startBtn = ui.button(launchBody,
                getString(restartingMac ? R.string.mac_desktop_restarting : R.string.mac_desktop_start),
                v -> startMacDesktop(cfg));
        startBtn.setEnabled(!restartingMac);
        ui.primary(startBtn);
        LinearLayout.LayoutParams startLp = (LinearLayout.LayoutParams) startBtn.getLayoutParams();
        startLp.width = LinearLayout.LayoutParams.MATCH_PARENT;
        startLp.topMargin = dp(14);
        startLp.rightMargin = 0;
        startBtn.setLayoutParams(startLp);

        // 4. Display & input options
        LinearLayout opts = group(getString(R.string.mac_desktop_options_heading));
        ui.switchRow(opts, getString(R.string.mac_desktop_enable),
                getString(cfg.enabled ? R.string.mac_desktop_enable_on : R.string.mac_desktop_enable_off),
                cfg.enabled, (button, checked) -> {
                    cfg.enabled = checked;
                    MacDesktopPrefs.save(this, cfg);
                    button.post(this::render);
                });
        row(opts, getString(R.string.mac_desktop_resolution),
                presetDetail(cfg, dm[0], dm[1], dm[2]), v -> chooseDesktopPreset(cfg));
        row(opts, getString(R.string.mac_desktop_mode),
                modeLabel(cfg.mode), v -> chooseDesktopMode(cfg));
        boolean swapAltCmd = MacDesktopPrefs.swapAltCmd(this);
        ui.switchRow(opts, getString(R.string.mac_desktop_swap_alt_cmd),
                getString(swapAltCmd ? R.string.mac_desktop_swap_alt_cmd_on : R.string.mac_desktop_swap_alt_cmd_off),
                swapAltCmd, (button, checked) -> {
                    MacDesktopPrefs.setSwapAltCmd(this, checked);
                    button.post(this::render);
                });
        ui.switchRow(opts, getString(R.string.mac_desktop_natural_scroll),
                getString(cfg.naturalScroll ? R.string.mac_desktop_natural_scroll_on : R.string.mac_desktop_natural_scroll_off),
                cfg.naturalScroll, (button, checked) -> {
                    cfg.naturalScroll = checked;
                    MacDesktopPrefs.save(this, cfg);
                    button.post(this::render);
                });
        ui.switchRow(opts, getString(R.string.mac_desktop_hide_overlay),
                getString(cfg.hideOverlay ? R.string.mac_desktop_hide_overlay_on : R.string.mac_desktop_hide_overlay_off),
                cfg.hideOverlay, (button, checked) -> {
                    cfg.hideOverlay = checked;
                    MacDesktopPrefs.save(this, cfg);
                    button.post(this::render);
                });
        if (cfg.mode.usesScrcpy() && MacDesktop.Mode.supportsAudioForward(Build.VERSION.SDK_INT)) {
            ui.switchRow(opts, getString(R.string.mac_desktop_forward_audio),
                    getString(cfg.forwardAudio ? R.string.mac_desktop_forward_audio_on : R.string.mac_desktop_forward_audio_off),
                    cfg.forwardAudio, (button, checked) -> {
                        cfg.forwardAudio = checked;
                        MacDesktopPrefs.save(this, cfg);
                        button.post(this::render);
                    });
        }
        if (cfg.mode.usesMirror()) {
            ui.switchRow(opts, getString(R.string.mac_desktop_turn_screen_off),
                    getString(cfg.turnScreenOff ? R.string.mac_desktop_turn_screen_off_on : R.string.mac_desktop_turn_screen_off_off),
                    cfg.turnScreenOff, (button, checked) -> {
                        cfg.turnScreenOff = checked;
                        MacDesktopPrefs.save(this, cfg);
                        button.post(this::render);
                    });
        }
        ui.footer(opts, getString(R.string.mac_desktop_footer));
    }

    /** Secondary button placed inside a card: use surfacePill for clean contrast in Light & Dark. */
    private Button cardButton(LinearLayout parent, String label, View.OnClickListener click) {
        Button b = ui.button(parent, label, click);
        b.setBackground(ui.roundRipple(dp(26), ui.surfacePill));
        return b;
    }

    /** Neutral bullet row matching ui.check() alignment without showing a warning '!' mark. */
    private void neutralCheckRow(LinearLayout parent, String heading, String detail) {
        LinearLayout row = new LinearLayout(this);
        TextView mark = new TextView(this);
        mark.setText("\u2022");
        mark.setTextColor(GREY);
        mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        mark.setTypeface(OneUi.font(700));
        mark.setMinWidth(dp(28));
        row.addView(mark);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView l = new TextView(this);
        l.setText(heading);
        l.setTextColor(WHITE);
        l.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        l.setTypeface(OneUi.font(600));
        words.addView(l);
        TextView f = new TextView(this);
        f.setText(detail);
        f.setTextColor(GREY);
        f.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        f.setTypeface(OneUi.font(400));
        words.addView(f);
        row.addView(words, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        parent.addView(row, ui.wrap(dp(16)));
    }

    /**
     * Renders a code block with an OS switcher (macOS | Windows | Linux) pinned to its
     * top-right corner, plus Copy and Share actions below.
     */
    private void codeBlockWithOs(LinearLayout parent, String headerLabel, MacDesktop.HostOs selected,
                                 String command, MacDesktop.Config cfg) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable boxBg = new GradientDrawable();
        boxBg.setColor(ui.bg);
        boxBg.setCornerRadius(dp(14));
        boxBg.setStroke(Math.max(1, dp(0.75f)), ui.line);
        box.setBackground(boxBg);
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        parent.addView(box, ui.wrap(dp(10)));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView headTitle = ui.label(header, headerLabel, 12, GREY);
        headTitle.setSingleLine(true);
        headTitle.setEllipsize(TextUtils.TruncateAt.END);
        headTitle.setPadding(0, 0, dp(8), 0);
        headTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout osTabs = new LinearLayout(this);
        osTabs.setOrientation(LinearLayout.HORIZONTAL);
        GradientDrawable tabsBg = new GradientDrawable();
        tabsBg.setColor(ui.card);
        tabsBg.setCornerRadius(dp(10));
        osTabs.setBackground(tabsBg);
        osTabs.setPadding(dp(2), dp(2), dp(2), dp(2));

        for (MacDesktop.HostOs os : MacDesktop.HostOs.values()) {
            boolean active = os == selected;
            TextView pill = new TextView(this);
            pill.setText(os.label);
            pill.setSingleLine(true);
            pill.setTextSize(11);
            pill.setTypeface(OneUi.font(active ? 600 : 400));
            pill.setTextColor(active ? Color.WHITE : GREY);
            pill.setPadding(dp(8), dp(4), dp(8), dp(4));
            if (active) {
                GradientDrawable pillBg = new GradientDrawable();
                pillBg.setColor(ui.accent);
                pillBg.setCornerRadius(dp(8));
                pill.setBackground(pillBg);
            }
            pill.setOnClickListener(v -> {
                if (cfg.hostOs != os) {
                    cfg.hostOs = os;
                    MacDesktopPrefs.save(this, cfg);
                    render();
                }
            });
            osTabs.addView(pill);
        }
        header.addView(osTabs);
        box.addView(header, ui.wrap(0));

        TextView codeView = ui.label(box, command, 12, WHITE);
        codeView.setTypeface(Typeface.MONOSPACE);
        codeView.setTextIsSelectable(true);
        codeView.setPadding(0, dp(10), 0, dp(6));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button copyBtn = ui.button(actions, getString(R.string.mac_desktop_copy), null);
        copyBtn.setOnClickListener(v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("scrcpy", command));
            copyBtn.setText(R.string.mac_desktop_copied);
        });
        ui.button(actions, getString(R.string.mac_desktop_share), v -> {
            try {
                Intent share = new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TEXT, command);
                startActivity(Intent.createChooser(share, getString(R.string.mac_desktop_share_title)));
            } catch (ActivityNotFoundException ignored) { }
        });
        box.addView(actions);
    }

    private String presetDetail(MacDesktop.Config cfg, int dispW, int dispH, int dispDpi) {
        if (cfg.preset == MacDesktop.Preset.AUTO) {
            return getString(R.string.mac_desktop_resolution_auto_detail,
                    MacDesktop.resolutionSummary(cfg, dispW, dispH, dispDpi));
        }
        if (cfg.preset == MacDesktop.Preset.CUSTOM) {
            return getString(R.string.mac_desktop_resolution_custom_detail,
                    MacDesktop.resolutionSummary(cfg, dispW, dispH, dispDpi));
        }
        return cfg.preset.label;
    }

    private String modeLabel(MacDesktop.Mode mode) {
        switch (mode) {
            case VIRTUAL_UHID: return getString(R.string.mac_desktop_mode_virtual_uhid);
            case MIRROR_UHID: return getString(R.string.mac_desktop_mode_mirror_uhid);
            case VIRTUAL_SDK: return getString(R.string.mac_desktop_mode_virtual_sdk);
            case MIRROR_SDK: return getString(R.string.mac_desktop_mode_mirror_sdk);
            case EXTERNAL_DISPLAY: return getString(R.string.mac_desktop_mode_external);
            default: return mode.name();
        }
    }

    private String modeDetail(MacDesktop.Mode mode) {
        switch (mode) {
            case VIRTUAL_UHID: return getString(R.string.mac_desktop_mode_virtual_uhid_desc);
            case MIRROR_UHID: return getString(R.string.mac_desktop_mode_mirror_uhid_desc);
            case VIRTUAL_SDK: return getString(R.string.mac_desktop_mode_virtual_sdk_desc);
            case MIRROR_SDK: return getString(R.string.mac_desktop_mode_mirror_sdk_desc);
            case EXTERNAL_DISPLAY: return getString(R.string.mac_desktop_mode_external_desc);
            default: return "";
        }
    }

    private void chooseDesktopPreset(MacDesktop.Config cfg) {
        MacDesktop.Preset[] presets = MacDesktop.Preset.values();
        String[] labels = new String[presets.length];
        int[] dm = currentTargetDisplayMetrics();
        for (int i = 0; i < presets.length; i++) {
            if (presets[i] == MacDesktop.Preset.AUTO) {
                MacDesktop.Config autoCfg = new MacDesktop.Config();
                autoCfg.preset = MacDesktop.Preset.AUTO;
                labels[i] = getString(R.string.mac_desktop_resolution_auto_detail,
                        MacDesktop.resolutionSummary(autoCfg, dm[0], dm[1], dm[2]));
            } else if (presets[i] == MacDesktop.Preset.CUSTOM) {
                labels[i] = getString(R.string.mac_desktop_resolution_custom_detail,
                        cfg.customWidth + "\u00d7" + cfg.customHeight);
            } else {
                labels[i] = presets[i].label;
            }
        }
        ui.choose(getString(R.string.mac_desktop_resolution), labels, cfg.preset.ordinal(), which -> {
            MacDesktop.Preset picked = presets[which];
            if (picked == MacDesktop.Preset.CUSTOM) {
                promptCustomResolution(cfg);
            } else {
                cfg.preset = picked;
                MacDesktopPrefs.save(this, cfg);
                render();
            }
        });
    }

    private void promptCustomResolution(MacDesktop.Config cfg) {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), dp(8), dp(24), dp(4));

        TextView note = new TextView(this);
        note.setText(R.string.mac_desktop_custom_hint);
        note.setTextColor(GREY);
        note.setTextSize(13);
        form.addView(note);

        int fieldPad = dp(14);
        EditText widthInput = new EditText(this);
        widthInput.setHint(R.string.mac_desktop_custom_width);
        widthInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        widthInput.setTextColor(WHITE);
        widthInput.setHintTextColor(GREY);
        widthInput.setText(String.valueOf(cfg.customWidth));
        widthInput.setBackgroundResource(R.drawable.dialog_input_bg);
        widthInput.setPadding(fieldPad, dp(12), fieldPad, dp(12));
        form.addView(widthInput, ui.wrap(dp(12)));

        EditText heightInput = new EditText(this);
        heightInput.setHint(R.string.mac_desktop_custom_height);
        heightInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        heightInput.setTextColor(WHITE);
        heightInput.setHintTextColor(GREY);
        heightInput.setText(String.valueOf(cfg.customHeight));
        heightInput.setBackgroundResource(R.drawable.dialog_input_bg);
        heightInput.setPadding(fieldPad, dp(12), fieldPad, dp(12));
        form.addView(heightInput, ui.wrap(dp(8)));

        Dialogs.builder(this)
                .setTitle(R.string.mac_desktop_custom_title)
                .setView(form)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    int parsedW = cfg.customWidth;
                    int parsedH = cfg.customHeight;
                    try { parsedW = Integer.parseInt(widthInput.getText().toString().trim()); }
                    catch (NumberFormatException ignored) { }
                    try { parsedH = Integer.parseInt(heightInput.getText().toString().trim()); }
                    catch (NumberFormatException ignored) { }
                    cfg.preset = MacDesktop.Preset.CUSTOM;
                    cfg.customWidth = MacDesktop.clampWidth(Math.max(parsedW, parsedH));
                    cfg.customHeight = MacDesktop.clampHeight(Math.min(parsedW, parsedH));
                    MacDesktopPrefs.save(this, cfg);
                    render();
                })
                .show();
    }

    private void chooseDesktopMode(MacDesktop.Config cfg) {
        MacDesktop.Mode[] modes = MacDesktop.Mode.supportedModesForApi(Build.VERSION.SDK_INT);
        String[] labels = new String[modes.length];
        int checked = 0;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == cfg.mode) checked = i;
            labels[i] = modeLabel(modes[i]) + " — " + modeDetail(modes[i]);
        }
        ui.choose(getString(R.string.mac_desktop_mode), labels, checked, which -> {
            cfg.mode = modes[which];
            MacDesktopPrefs.save(this, cfg);
            render();
        });
    }

    private void startMacDesktop(MacDesktop.Config cfg) {
        if (restartingMac) return;
        cfg.enabled = true;
        MacDesktopPrefs.save(this, cfg);
        final String desiredSpec = MacDesktop.panelSpec(Device.macPanelGeometry(this));
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            final String runningSpec = Kernel.probeRunningMacPanelSpec(app);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (runningSpec == null || runningSpec.equals(desiredSpec)) {
                    openMainActivity();
                    return;
                }
                String body = runningSpec.isEmpty()
                        ? getString(R.string.mac_desktop_restart_body_unknown, desiredSpec)
                        : getString(R.string.mac_desktop_restart_body, runningSpec);
                Dialogs.danger(Dialogs.builder(this)
                        .setTitle(getString(R.string.mac_desktop_restart_title, desiredSpec))
                        .setMessage(body)
                        .setNegativeButton(R.string.mac_desktop_open_without_restart, (d, w) -> openMainActivity())
                        .setPositiveButton(R.string.mac_desktop_restart_now, (d, w) -> {
                            if (restartingMac) return;
                            restartingMac = true;
                            render();
                            new Thread(() -> {
                                Kernel.restartMac(app);
                                runOnUiThread(() -> {
                                    restartingMac = false;
                                    if (!isFinishing() && !isDestroyed()) reopenMainActivityAfterRestart();
                                });
                            }, "restart-mac").start();
                        })
                        .show());
            });
        }, "probe-mac").start();
    }

    private boolean startingSafe;

    private void safeStart() {
        if (startingSafe || deleting) return;
        if (DownloadService.running()) {
            android.widget.Toast.makeText(this, R.string.settings_device_busy, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (Installer.busy()) {
            android.widget.Toast.makeText(this, R.string.settings_delete_system_installing, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (Setup.needed(this)) {
            startActivity(new Intent(this, SetupActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            finish();
            return;
        }
        Dialogs.builder(this).setTitle(R.string.safe_start).setMessage(R.string.safe_detail)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    if (startingSafe || deleting) return;
                    startingSafe = true;
                    final android.content.Context app = getApplicationContext();
                    new Thread(() -> {
                        String failure = null;
                        try {
                            if (Kernel.safeBoot(app) != Kernel.State.RUNNING)
                                failure = getString(R.string.safe_failed);
                        } catch (java.io.IOException | RuntimeException e) {
                            failure = getString(R.string.safe_failed) + " " + e.getMessage();
                        }
                        String error = failure;
                        runOnUiThread(() -> {
                            startingSafe = false;
                            if (isDestroyed() || isFinishing()) return;
                            if (error == null) reopenMainActivityAfterRestart();
                            else android.widget.Toast.makeText(this, error, android.widget.Toast.LENGTH_LONG).show();
                        });
                    }, "safe boot").start();
                }).show();
    }

    private void openMainActivity() {
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP));
    }

    private void reopenMainActivityAfterRestart() {
        startActivity(new Intent(this, MainActivity.class)
                .setAction(MainActivity.ACTION_MAC_RESTARTED)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
    }

    private boolean lanAllowed() {
        return checkSelfPermission(LAN) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private int lanSummary() {
        return lanAllowed() ? R.string.net_lan_on : R.string.net_lan_off;
    }

    private void manageLan() {
        if (!lanAllowed() && (shouldShowRequestPermissionRationale(LAN)
                || !getSharedPreferences("panel", MODE_PRIVATE).getBoolean("lanAsked", false))) {
            requestPermissions(new String[]{LAN}, REQUEST_LAN);
            return;
        }
        // Users can revoke access here, or enable it after Android stops prompting.
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", getPackageName(), null)));
        } catch (ActivityNotFoundException e) {
            openSettingsAction(Settings.ACTION_SETTINGS);
        }
    }

    private void openSettingsAction(String action) {
        try {
            startActivity(new Intent(action));
        } catch (ActivityNotFoundException e) {
            android.widget.Toast.makeText(this, action, android.widget.Toast.LENGTH_SHORT).show();
        }
    }

    private void about() {
        setPageTitle(R.string.settings_cat_about);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        GradientDrawable iconClip = new GradientDrawable();
        iconClip.setCornerRadius(dp(22));
        iconClip.setColor(ui.card);
        icon.setBackground(iconClip);
        icon.setClipToOutline(true);
        icon.setLayoutParams(new ViewGroup.LayoutParams(dp(76), dp(76)));
        if (!ui.isDark) icon.setElevation(dp(4));
        pageHeaderIcon = icon;

        TextView ver = new TextView(this);
        ver.setText(getString(R.string.settings_version, version()));
        ver.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        ver.setTypeface(OneUi.font(500));
        ver.setTextColor(ui.accent);
        GradientDrawable verBg = new GradientDrawable();
        verBg.setColor(ui.accentContainer);
        verBg.setCornerRadius(dp(12));
        ver.setBackground(verBg);
        ver.setPadding(dp(12), dp(4), dp(12), dp(4));
        pageSubtitle = ver;

        paragraph(getString(R.string.about_body));
        LinearLayout g = group(null);
        row(g, getString(R.string.about_source), "github.com/" + UpdateCheck.REPO, v -> UpdateCheck.open(this, SOURCE));
        row(g, getString(R.string.about_releases), null, v -> UpdateCheck.open(this, SOURCE + "/releases"));
        row(g, getString(R.string.settings_licenses), null, v -> go(Page.LICENSES));
        paragraph(getString(R.string.about_firmware));
        paragraph(getString(R.string.about_trademark));
    }

    private void licenses() {
        setPageTitle(R.string.settings_licenses);
        paragraph(getString(R.string.licenses_body));
        LinearLayout g = group(null);
        row(g, getString(R.string.licenses_gpl), "GPL-3.0-or-later", v -> showText("LICENSE"));
        if (hasAsset("NOTICES.txt"))
            row(g, getString(R.string.licenses_notices), null, v -> showText("NOTICES.txt"));

        g = group(getString(R.string.licenses_components));
        row(g, "reims-vgpu", "GPL-2.0-or-later OR LGPL-3.0-or-later",
                v -> UpdateCheck.open(this, "https://github.com/steelbrain/reims-vgpu"));
        row(g, "metal2vulkan", "GPL-2.0-or-later OR LGPL-3.0-or-later",
                v -> UpdateCheck.open(this, "https://github.com/steelbrain/metal2vulkan"));
        row(g, "go-apfs", "Apache-2.0", v -> UpdateCheck.open(this, "https://github.com/blacktop/go-apfs"));
        row(g, "lzfse-cgo (LZFSE)", "MIT, BSD-3-Clause", v -> UpdateCheck.open(this, "https://github.com/blacktop/lzfse-cgo"));
        row(g, "go-plist", "BSD", v -> UpdateCheck.open(this, "https://github.com/blacktop/go-plist"));
        row(g, "golang-lru", "MPL-2.0", v -> UpdateCheck.open(this, "https://github.com/hashicorp/golang-lru"));
        row(g, "Go", "BSD-3-Clause", v -> UpdateCheck.open(this, "https://go.dev/LICENSE"));
        row(g, getString(R.string.licenses_robot), "CC BY 3.0",
                v -> UpdateCheck.open(this, "https://developer.android.com/distribute/marketing-tools/brand-guidelines"));
    }

    private void showText(String asset) {
        textAsset = asset;
        go(Page.TEXT);
    }

    private void text() {
        setPageTitle("LICENSE".equals(textAsset) ? R.string.licenses_gpl : R.string.licenses_notices);
        TextView t = label(body, reflow(readAsset(textAsset)), 13, WHITE);
        t.setTextIsSelectable(true);
    }

    /**
     * A license file's lines, broken for a terminal's 80 columns, made into paragraphs that the
     * screen breaks: a line goes on the one before it unless it is blank, or indented (a
     * paragraph's or a section's start), or the one before is blank or a part's heading
     * ("== name", scripts/build-apk.sh).
     */
    static String reflow(String text) {
        StringBuilder out = new StringBuilder();
        String before = "";
        for (String line : text.replace("\r\n", "\n").split("\n", -1)) {
            boolean joins = !before.trim().isEmpty() && !line.trim().isEmpty() && !line.startsWith(" ")
                    && !line.startsWith("\t") && !line.startsWith("==") && !before.startsWith("==");
            if (joins) out.append(' ').append(line.trim());
            else out.append(out.length() > 0 ? "\n" : "").append(line.trim());
            before = line;
        }
        return out.toString();
    }

    // ---- what the rows do ----

    /** Read only when opened. No archive, saved history or share intent. */
    private void showCrashes() {
        Device device = Device.current(this);
        if (!device.ios() || crashes != null) return;
        AlertDialog dialog = Dialogs.builder(this).setTitle(R.string.crashes_title)
                .setMessage(R.string.crashes_reading).setPositiveButton(android.R.string.ok, null).show();
        crashes = dialog;
        dialog.setOnDismissListener(d -> crashes = null);
        new Thread(() -> {
            java.util.List<AppCrashes.Entry> entries;
            try {
                entries = AppCrashes.read(new java.io.File(device.home(this), "ikernel.log"));
            } catch (IOException | SecurityException | UnsupportedOperationException e) {
                entries = null;
            }
            final java.util.List<AppCrashes.Entry> found = entries;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed() || !dialog.isShowing()) return;
                if (device != Device.current(this)) { dialog.dismiss(); return; }
                if (found == null) { dialog.setMessage(getString(R.string.crashes_failed)); return; }
                StringBuilder message = new StringBuilder(getString(R.string.crashes_scope,
                        AppCrashes.GROUPS, AppCrashes.LIMIT / 1024));
                if (found.isEmpty()) message.append("\n\n").append(getString(R.string.crashes_empty));
                for (AppCrashes.Entry e : found) {
                    message.append("\n\n").append(getString(e.extension ? R.string.crashes_extension
                            : R.string.crashes_app, e.process, e.signal, e.count));
                }
                dialog.setMessage(message);
            });
        }, "app-crashes").start();
    }

    /** The logs in an archive (LogShare), made on a thread of its own, then the share sheet. */
    private void shareLogs() {
        if (collecting) return;
        collecting = true;
        if (logsDetail != null) {
            logsDetail.setText(R.string.logs_collecting);
            logsDetail.setTextColor(GREY);
        }
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            java.io.File zip = null;
            String error = null;
            try {
                zip = LogShare.collect(app);
            } catch (IOException | RuntimeException e) {
                error = String.valueOf(e.getMessage());
            }
            final java.io.File z = zip;
            final String err = error;
            runOnUiThread(() -> {
                collecting = false;
                if (isFinishing() || isDestroyed()) return;
                if (logsDetail != null) {
                    logsDetail.setText(z != null ? getString(R.string.settings_logs_detail) : getString(R.string.logs_failed, err));
                    logsDetail.setTextColor(z != null ? GREY : RED);
                }
                if (z != null) LogShare.share(this, z);
            });
        }, "logs").start();
    }

    /**
     * GitHub's chooser of what to open: the bug form (ISSUE_TEMPLATE/bug.yml), or Discussions
     * for a question or an idea. Not issues/new with a text, which opens a blank issue past the
     * form. The device's facts reach the report in the logs' device.txt.
     */
    private void feedback() {
        UpdateCheck.open(this, SOURCE + "/issues/new/choose");
    }

    /** This device and app, as a Markdown list: the logs' device.txt. */
    static String device(android.content.Context c) {
        StringBuilder s = new StringBuilder();
        s.append("- iSung: ").append(UpdateCheck.currentVersion(c)).append('\n');
        s.append("- Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(" (").append(Build.DEVICE).append(")\n");
        if (Build.VERSION.SDK_INT >= 31) s.append("- SoC: ").append(Build.SOC_MANUFACTURER).append(' ').append(Build.SOC_MODEL).append('\n');
        else s.append("- Hardware: ").append(Build.HARDWARE).append('\n');
        s.append("- Android: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        s.append("- ROM: ").append(Build.DISPLAY).append('\n');
        s.append("- Kernel: ").append(Setup.kernelRelease()).append('\n');
        s.append("- Memory: ").append(Setup.bytes(Setup.totalMemory(c))).append('\n');
        Setup.CpuCheck cpu = Setup.checkCpu();
        String missing = cpu.missingRequired;
        s.append("- CPU: ").append(missing == null ? "ok" : missing.isEmpty() ? "not arm64" : "missing " + missing)
                .append(cpu.emulated == null ? "" : ", in software: " + cpu.emulated).append('\n');
        s.append("- Setup: ").append(Setup.needed(c) ? "not done" : "done")
                .append(", firmware ").append(Kernel.hasFirmware(c) ? "installed" : "not installed").append('\n');
        return s.toString();
    }

    private String version() {
        return UpdateCheck.currentVersion(this);
    }

    // ---- the pieces ----

    private int dp(float v) {
        return ui.dp(v);
    }

    private TextView label(LinearLayout parent, CharSequence s, float sp, int color) {
        return ui.label(parent, s, sp, color);
    }

    private void paragraph(CharSequence s) {
        ui.paragraph(body, s);
    }

    /** A card of rows, with a heading above it if one is given. */
    private LinearLayout group(String heading) {
        return ui.card(body, heading);
    }

    /** A row of a card: its label, a line under it if given (returned, to change), and a chevron. */
    private TextView row(LinearLayout group, String label, String detail, View.OnClickListener click) {
        return ui.row(group, label, detail, click);
    }

    private boolean hasAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    private String readAsset(String name) {
        try (InputStream in = getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (IOException e) {
            return getString(R.string.licenses_missing, name);
        }
    }
}
