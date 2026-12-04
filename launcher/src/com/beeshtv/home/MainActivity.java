package com.beeshtv.home;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.role.RoleManager;
import android.app.NotificationManager;
import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothClass;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Outline;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.location.LocationManager;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.net.wifi.ScanResult;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.text.InputType;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.format.DateUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

/**
 * BEESH Launcher. A landscape that follows the time of day, under a soft vignette. Across the top:
 * a world clock and HOME / APPS on the left; Wi-Fi, Bluetooth, Inputs, Notifications, Settings and RAM,
 * then the time, date and local weather, on the right. Below, three
 * sections of tiles: YOUR APPS, OTHER APPS (everything else, A–Z) and INPUTS. The Apps tab is a
 * full-screen A–Z list. Everything that opens is a borderless blur panel.
 *
 * All D-pad movement is handled here, never by the scroll views (their arrow handling page-scrolls
 * instead of focusing an off-screen item). Input switching and the package refresh are adapted from
 * tv-home by Mihir Gupta (MIT), see licenses/tv-home-MIT.txt.
 */
public class MainActivity extends Activity {

    // INSET: the header icon and its gap, so tiles line up with the header text, not its icon.
    static final int EDGE = 40, INSET = 24, GAP = 5, BAR_H = 128, CONTENT_TOP = 244, SECTION_GAP = 68;
    static final float FOCUS_SCALE = 1.18f;
    /**
     * Tiles growing and making room. A softer start than Ui.EASE: a key press often costs the first
     * frame, and a curve that covers a third of the way in its first step reads as a jump after it.
     */
    static final android.view.animation.Interpolator FOCUS_EASE = new android.view.animation.PathInterpolator(0.3f, 0.6f, 0.2f, 1f);
    static final int SEC_YOURS = 0, SEC_OTHER = 1, SEC_INPUTS = 2;

    static final class App {
        String pkg, label;
        ComponentName component;
        Drawable art, icon;
        boolean isBanner, removable;
    }

    /** An input tile: id null means Google TV (this home screen). */
    static final class Input {
        String id, label;
        TvInputInfo info;
    }

    /** One group of tiles on Home, with its own column count for D-pad movement. */
    static final class Section {
        final int kind;
        final List<View> cards = new ArrayList<>();
        int cols = Integer.MAX_VALUE;
        Section(int kind) { this.kind = kind; }
    }

    private Prefs prefs;
    private Weather weather;
    private Here here;
    private Updater updater;
    private Suite suite;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private FrameLayout root;
    private ImageView wallBack, wallFront;
    private String wallKey;
    /** The wallpaper blurred, once per photo, for the frosted glass (pills, panels' fallback, name). */
    private Bitmap wallBlur;
    private final List<BlurView> blurs = new ArrayList<>();
    private boolean firstWallpaper = true;

    // Menu bar
    private FrameLayout topBar;
    private final List<View> topItems = new ArrayList<>();
    private TextView homeTab, appsTab, updateTab, clock, date, ram, localWeather;
    private ImageView localIcon, powerBtn, wifiBtn, btBtn, inputsBtn, settingsBtn;
    private BadgeView bellBtn;
    private ClockItem worldClock;
    private View worldRule;
    private View localWeatherRow;

    // Home
    private FrameLayout homeBox;
    private ScrollView homeScroll;
    private LinearLayout homeList;
    private final List<Section> sections = new ArrayList<>();
    private final Map<View, int[]> cardPos = new HashMap<>();
    private int[] lastPos;
    /** The layout and icon size Home was last built with (Prefs.LAYOUTS, Prefs.SIZES). */
    private int look, size;

    // Apps
    private FrameLayout libBox;
    private ScrollView libScroll;
    private LinearLayout libList, libIndex;
    private final List<View> rows = new ArrayList<>();
    private final List<App> rowApps = new ArrayList<>();
    private final List<String> rowLetters = new ArrayList<>();
    private final Map<String, TextView> indexViews = new HashMap<>();
    private int lastRow;

    private int page;
    private Panel panel;
    private final Map<String, App> apps = new HashMap<>();
    private int packageSeq;
    private boolean firstShow = true, longPressed;

    private final Runnable ramTick = new Runnable() {
        @Override public void run() { updateRam(); handler.postDelayed(this, 5000); }
    };

    private final BroadcastReceiver tick = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            updateClocks();
            updateWifiIcon();
            // Fetches only when the last answer is an hour old, so Home left on screen stays current.
            if (Intent.ACTION_TIME_TICK.equals(i.getAction())) refreshWeather(false);
        }
    };
    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            loadApps();
            buildPages();
            // A BEESH TV Suite app just went in (or out): setup's list says so.
            if (panel != null && "setup".equals(panel.kind)) panel.refill();
        }
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        weather = new Weather(prefs.raw());
        here = new Here(this, prefs.raw());
        updater = new Updater(this, prefs.raw());
        updater.onChange = this::onUpdateChanged;
        suite = new Suite(this);
        suite.onChange = () -> { if (panel != null && "setup".equals(panel.kind)) panel.refill(); };
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        setContentView(buildUi());
        loadApps();
        applySettings();
        NotificationsService.onChange = () -> {
            updateBadge();
            if (panel != null && "notifications".equals(panel.kind)) panel.refill();
        };

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        registerReceiver(packages, pf);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IntentFilter tf = new IntentFilter(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        tf.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        tf.addAction(WifiManager.RSSI_CHANGED_ACTION);
        registerReceiver(tick, tf);
        updateClocks();
        updateWifiIcon();
        updateBadge();
        handler.post(ramTick);
        // After an update Android doesn't always reconnect the notification listener by itself.
        if (!NotificationsService.connected()) {
            try {
                android.service.notification.NotificationListenerService.requestRebind(
                        new ComponentName(this, NotificationsService.class));
            } catch (RuntimeException ignored) { }
        }
        // Rebuild only when apps changed while another app was in front; rebuilding is what stutters.
        if (getPackageManager().getChangedPackages(packageSeq) != null) { loadApps(); buildPages(); }
        // Posted: on a cold start the window hands out default focus after onResume.
        handler.post(() -> { if (panel == null) focusContent(); });
        if (panel != null && "setup".equals(panel.kind)) panel.refill();
        // Keep asking while Home isn't ours; the rest once per new thing to allow (setup_shown_2 added
        // installing updates), and it stays under Settings → Permissions.
        // Once, too, to offer the BEESH TV Suite apps that aren't on the TV yet.
        boolean offerSuite = !prefs.raw().getBoolean("suite_offered", false) && !suite.missing().isEmpty();
        if (!homeKept() || offerSuite || (!prefs.raw().getBoolean("setup_shown_2", false) && !setupComplete())) {
            prefs.raw().edit().putBoolean("setup_shown_2", true).putBoolean("suite_offered", true).apply();
            handler.postDelayed(() -> { if (panel == null) openSetup(); }, 900);
        }
        if (firstShow) { firstShow = false; playEntrance(); }
        if (wallKey == null) showChosenWallpaper();
        here.refreshIfDue(() -> { applyClocks(); refreshWeather(true); });
        refreshWeather(false);
        updater.check(false);
        onUpdateChanged();
    }

    @Override
    protected void onPause() {
        // A small picture of Home as you leave it, for BEESH Browser's frosted background.
        ShareProvider.rememberScreen(this, root);
        super.onPause();
        handler.removeCallbacks(ramTick);
        unregisterReceiver(tick);
    }

    @Override
    protected void onDestroy() {
        NotificationsService.onChange = null;
        unregisterReceiver(packages);
        super.onDestroy();
    }

    /** When Home was last pressed, to tell a double press (recent apps) from a single one. */
    private long lastHomeAt;
    private static final long DOUBLE_HOME_MS = 600;
    private Recents recents;

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && intent.hasCategory(Intent.CATEGORY_HOME)) {
            long now = SystemClock.uptimeMillis();
            boolean twice = now - lastHomeAt < DOUBLE_HOME_MS;
            lastHomeAt = twice ? 0 : now;
            // Home with recent apps open just closes them; Home twice opens them, like a phone's.
            if (recents != null) { closeRecents(); lastHomeAt = 0; return; }
            if (twice) { openRecents(); return; }
        }
        if (recents != null) closeRecents();
        // Home pressed while already home: close any panel, back to the first app.
        if (panel != null) closePanel(false);
        showPage(0);
        glide(homeScroll, 0, 0);
        lastPos = null;
        focusContent();
    }

    @Override
    public void onBackPressed() {
        if (panel != null) { closePanel(true); return; }
        if (page != 0) { showPage(0); focusContent(); return; }
        glide(homeScroll, 0, 0);
        lastPos = null;
        focusContent();
    }

    // ---------------------------------------------------------------- layout

    private View buildUi() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF0B0D14);
        wallBack = wallpaperLayer();
        wallFront = wallpaperLayer();
        root.addView(wallBack, new FrameLayout.LayoutParams(-1, -1));
        root.addView(wallFront, new FrameLayout.LayoutParams(-1, -1));
        root.addView(buildHome(), new FrameLayout.LayoutParams(-1, -1));
        root.addView(buildLibrary(), new FrameLayout.LayoutParams(-1, -1));
        libBox.setVisibility(View.GONE);
        root.addView(buildTopBar(), lp(-1, dp(104), Gravity.TOP, dp(EDGE), dp(14), dp(EDGE), 0));
        return root;
    }

    private BlurView blur(float radiusDp, float darken) {
        BlurView v = new BlurView(this, dp(radiusDp));
        v.setDarken(darken);
        blurs.add(v);
        return v;
    }

    /**
     * Left: the world clock (when on), then HOME / APPS. Right: status icons with RAM under them, then
     * the main clock. The middle stays clear for the photo.
     */
    private View buildTopBar() {
        topBar = new FrameLayout(this);

        LinearLayout left = new LinearLayout(this);
        left.setGravity(Gravity.CENTER_VERTICAL);
        worldClock = new ClockItem(this, Gravity.START);
        left.addView(worldClock);
        worldRule = rule();
        left.addView(worldRule, llp(dp(1), dp(36), dp(18), 0, dp(14), 0));
        homeTab = tab("Home", R.drawable.ic_home);
        appsTab = tab("Apps", R.drawable.ic_grid);
        homeTab.setOnClickListener(v -> focusContent());
        appsTab.setOnClickListener(v -> focusContent());
        left.addView(homeTab, llp(-2, dp(32), 0, 0, dp(2), 0));
        left.addView(appsTab, llp(-2, dp(32), 0, 0, 0, 0));
        updateTab = updateChip();
        left.addView(updateTab, llp(-2, dp(32), dp(10), 0, 0, 0));
        topBar.addView(left, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));

        // Status icons, with RAM in a quiet line underneath.
        LinearLayout statusCol = new LinearLayout(this);
        statusCol.setOrientation(LinearLayout.VERTICAL);
        statusCol.setGravity(Gravity.END);
        LinearLayout status = new LinearLayout(this);
        status.setGravity(Gravity.CENTER_VERTICAL);
        ram = Ui.onGlass(Ui.text(this, 13, 600, Ui.TEXT_2));
        ram.setLetterSpacing(-0.01f);
        ram.setCompoundDrawables(Ui.icon(this, R.drawable.ic_memory, Ui.TEXT_2, 14), null, null, null);
        ram.setCompoundDrawablePadding(dp(5));
        // Standby, Restart and Shut down.
        powerBtn = iconButton(R.drawable.ic_power, v -> openPanel("power", powerBtn, 300, this::fillPower));
        wifiBtn = iconButton(R.drawable.ic_wifi_3, v -> openWifi());
        btBtn = iconButton(R.drawable.ic_bluetooth, v -> openBluetooth());
        inputsBtn = iconButton(R.drawable.ic_input, v -> openInputs());
        bellBtn = new BadgeView(this);
        styleIconButton(bellBtn, R.drawable.ic_bell, v -> openNotifications());
        settingsBtn = iconButton(R.drawable.ic_settings, v -> openSettings());
        for (View v : new View[]{powerBtn, wifiBtn, btBtn, inputsBtn, bellBtn, settingsBtn}) status.addView(v, llp(dp(34), dp(34), dp(2), 0, 0, 0));
        statusCol.addView(status, new LinearLayout.LayoutParams(-2, -2));
        statusCol.addView(ram, llp(-2, -2, 0, dp(4), dp(8), 0));

        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.addView(statusCol);
        right.addView(rule(), llp(dp(1), dp(36), dp(16), 0, dp(18), 0));
        right.addView(buildMainClock());
        topBar.addView(right, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL));
        for (View v : new View[]{homeTab, appsTab, updateTab, powerBtn, wifiBtn, btBtn, inputsBtn, bellBtn, settingsBtn}) topItems.add(v);
        return topBar;
    }

    private View rule() {
        View r = new View(this);
        r.setBackgroundColor(0x40FFFFFF);
        return r;
    }

    /** Two lines, right-aligned: the big time, then "☀ 28° · 31 Oct, Sat". */
    private View buildMainClock() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.END);
        clock = Ui.onGlass(Ui.text(this, 40, 700, Ui.TEXT));
        clock.setLetterSpacing(0.02f);
        col.addView(clock, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout w = new LinearLayout(this);
        w.setGravity(Gravity.CENTER_VERTICAL);
        localIcon = new ImageView(this);
        localIcon.setImageTintList(ColorStateList.valueOf(Ui.TEXT_2));
        w.addView(localIcon, llp(dp(15), dp(15), 0, 0, dp(5), 0));
        localWeather = Ui.onGlass(Ui.text(this, 14, 600, Ui.TEXT_2));
        w.addView(localWeather);
        date = Ui.onGlass(Ui.text(this, 14, 600, Ui.TEXT));
        w.addView(date);
        localWeatherRow = w;
        col.addView(w, llp(-2, -2, 0, -dp(3), 0, 0));
        return col;
    }

    /** The world clock, top left: flag and time, the weather under it. */
    final class ClockItem extends LinearLayout {
        final TextView name, time, temp;
        final ImageView icon;

        ClockItem(Context c, int gravity) {
            super(c);
            setOrientation(VERTICAL);
            setGravity(gravity);
            LinearLayout top = new LinearLayout(c);
            top.setGravity(Gravity.CENTER_VERTICAL);
            name = Ui.onGlass(Ui.text(c, 15, 700, Ui.TEXT));
            time = Ui.onGlass(Ui.text(c, 18, 700, Ui.TEXT));
            top.addView(name, llp(-2, -2, 0, 0, dp(6), 0));
            top.addView(time);
            addView(top, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout line = new LinearLayout(c);
            line.setGravity(Gravity.CENTER_VERTICAL);
            icon = new ImageView(c);
            icon.setImageTintList(ColorStateList.valueOf(Ui.TEXT_2));
            temp = Ui.onGlass(Ui.text(c, 12, 500, Ui.TEXT_2));
            line.addView(icon, llp(dp(14), dp(14), 0, 0, dp(5), 0));
            line.addView(temp);
            addView(line, llp(-2, -2, 0, dp(2), 0, 0));
        }
    }

    private TextView tab(String label, int icon) {
        TextView t = Ui.onGlass(Ui.caps(Ui.text(this, 13, 700, Ui.TEXT), 0.06f));
        t.setText(label);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(12), 0, dp(14), 0);
        t.setFocusable(true);
        t.setId(View.generateViewId());
        t.setCompoundDrawables(Ui.icon(this, icon, Ui.TEXT, 15), null, null, null);
        t.setCompoundDrawablePadding(dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(Color.TRANSPARENT);
        t.setBackground(bg);
        // Only the Apps tab (and the list under it) shows the Apps page; anything else shows Home.
        t.setOnFocusChangeListener((v, has) -> {
            if (has) showPage(v == appsTab ? 1 : 0);
            styleTabs();
        });
        return t;
    }

    private void styleTabs() {
        for (TextView t : new TextView[]{homeTab, appsTab}) {
            boolean current = (t == homeTab && page == 0) || (t == appsTab && page == 1);
            ((GradientDrawable) t.getBackground()).setColor(t.hasFocus() ? Ui.FOCUS : current ? Ui.CURRENT : Color.TRANSPARENT);
            t.setTextColor(t.hasFocus() || current ? Ui.TEXT : Ui.TEXT_2);
        }
    }

    /** "Update 1.2" next to HOME / APPS, once a new release has downloaded. */
    private TextView updateChip() {
        TextView t = Ui.onGlass(Ui.caps(Ui.text(this, 13, 700, Ui.TEXT), 0.06f));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(12), 0, dp(14), 0);
        t.setFocusable(true);
        t.setId(View.generateViewId());
        t.setCompoundDrawables(Ui.icon(this, R.drawable.ic_update, Ui.TEXT, 15), null, null, null);
        t.setCompoundDrawablePadding(dp(7));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0x660A84FF);
        t.setBackground(bg);
        t.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xE60A84FF : 0x660A84FF);
            if (has) showPage(0);
        });
        t.setOnClickListener(v -> installUpdate());
        t.setVisibility(View.GONE);
        return t;
    }

    private void onUpdateChanged() {
        if (updateTab == null) return;
        boolean ready = updater.state() == Updater.State.READY;
        updateTab.setText("Update " + updater.latest());
        if (!ready && updateTab.hasFocus()) homeTab.requestFocus();
        updateTab.setVisibility(ready ? View.VISIBLE : View.GONE);
        if (panel != null && "updates".equals(panel.kind)) panel.refill();
    }

    /** Installs the downloaded update, first asking Android to let BeeshTV install apps if needed. */
    private void installUpdate() {
        if (!updater.canInstall()) {
            Toast.makeText(this, "Allow BeeshTV to install apps, then press Back and choose Update again",
                    Toast.LENGTH_LONG).show();
            launch(updater.installPermissionScreen());
            return;
        }
        if (updater.state() == Updater.State.READY) updater.install(); else updater.download();
    }

    private void fillPower(Panel p) {
        p.header("Power", null);
        p.row(R.drawable.ic_standby, "Standby", null, 0, () -> shellAction("input keyevent KEYCODE_SLEEP"));
        p.row(R.drawable.ic_restart, "Restart", null, 0, () -> shellAction("svc power reboot"));
        p.row(R.drawable.ic_power, "Shut down", null, 0, () -> shellAction("svc power shutdown"));
    }

    /**
     * Runs a shell command through the TV's own network debugging (see Adb): Android only lets the
     * system switch Wi-Fi and Bluetooth, sleep or restart the TV, but the shell may. The first time,
     * the TV asks to allow BeeshTV. Then calls done (on the main thread), if given.
     */
    private void shellAction(String command) {
        closePanel(false);
        runShell(command, null);
    }

    private void runShell(String command, Runnable done) {
        Context app = getApplicationContext();
        new Thread(() -> {
            boolean ok = Adb.shell(app, command) != null;
            handler.post(() -> {
                if (!ok) Toast.makeText(app, "network debugging is off".equals(Adb.error)
                        ? "Turn on Network debugging in Developer options to use this"
                        : "The TV didn't allow it (" + Adb.error + ")", Toast.LENGTH_LONG).show();
                if (done != null) done.run();
            });
        }).start();
    }

    private ImageView iconButton(int icon, View.OnClickListener click) {
        ImageView b = new ImageView(this);
        styleIconButton(b, icon, click);
        return b;
    }

    private void styleIconButton(ImageView b, int icon, View.OnClickListener click) {
        b.setImageResource(icon);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        b.setFocusable(true);
        b.setId(View.generateViewId());
        b.setOnClickListener(click);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(Color.TRANSPARENT);
        b.setBackground(bg);
        b.setImageTintList(ColorStateList.valueOf(Ui.TEXT));
        b.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? Ui.FOCUS : Color.TRANSPARENT);
            if (has) showPage(0);
        });
    }

    private View buildHome() {
        homeBox = new FrameLayout(this);
        homeScroll = new HomeScrollView(this);
        homeScroll.setVerticalScrollBarEnabled(false);
        homeScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // Room on every side for a focused tile to grow without being cut off.
        homeScroll.setClipToPadding(false);
        homeScroll.setClipChildren(false);
        homeScroll.setPadding(dp(EDGE + INSET), dp(BAR_H), dp(EDGE + INSET), dp(56));
        // Rows scrolled up under the menu bar fade out instead of stopping at a hard edge.
        ((HomeScrollView) homeScroll).fadeUnder(dp(100), dp(176));
        ((HomeScrollView) homeScroll).photo = () -> wallFront;
        homeList = new LinearLayout(this);
        homeList.setOrientation(LinearLayout.VERTICAL);
        homeList.setClipChildren(false);
        homeList.setClipToPadding(false);
        homeScroll.addView(homeList, new FrameLayout.LayoutParams(-1, -2));
        homeBox.addView(homeScroll, new FrameLayout.LayoutParams(-1, -1));
        // A slight darkening towards the bottom edge, so rows further down read as "more below".
        View fade = new View(this);
        fade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0x2E000000}));
        homeBox.addView(fade, new FrameLayout.LayoutParams(-1, dp(80), Gravity.BOTTOM));
        nameTip = new NameTip(this);
        nameTip.setBackdrop(wallBlur);
        nameTip.setAlpha(0f);
        // Over every tile, the grown one included (they're raised to stack).
        nameTip.setTranslationZ(dp(8));
        nameTip.setOutlineProvider(null);
        homeBox.addView(nameTip, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        // Every frame something moves (the tile growing, a row sliding, Home scrolling), the name follows.
        homeBox.getViewTreeObserver().addOnPreDrawListener(() -> { placeName(); return true; });
        return homeBox;
    }

    /** Set like the HOME / APPS tabs: small caps with open tracking. */
    private TextView sectionHeader(int icon, String title) {
        TextView t = Ui.caps(Ui.text(this, 13, 700, Ui.TEXT), 0.06f);
        t.setText(title);
        t.setCompoundDrawables(Ui.icon(this, icon, Ui.TEXT, 15), null, null, null);
        t.setCompoundDrawablePadding(dp(INSET - 15));
        t.setShadowLayer(dp(8), 0, dp(1), 0x99000000);
        t.setGravity(Gravity.CENTER_VERTICAL);
        return t;
    }

    /** The Apps tab: the whole screen blurred, an A–Z list and a letter index, like the iOS App Library. */
    private View buildLibrary() {
        libBox = new FrameLayout(this);
        libBox.addView(blur(0, 0.30f), new FrameLayout.LayoutParams(-1, -1));
        libScroll = new HomeScrollView(this);
        libScroll.setVerticalScrollBarEnabled(false);
        libScroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        libScroll.setPadding(dp(EDGE), dp(BAR_H), dp(EDGE + 48), dp(24));
        libList = new LinearLayout(this);
        libList.setOrientation(LinearLayout.VERTICAL);
        libScroll.addView(libList, new FrameLayout.LayoutParams(-1, -2));
        libBox.addView(libScroll, new FrameLayout.LayoutParams(-1, -1));
        libIndex = new LinearLayout(this);
        libIndex.setOrientation(LinearLayout.VERTICAL);
        libIndex.setGravity(Gravity.CENTER_HORIZONTAL);
        libBox.addView(libIndex, lp(dp(28), -2, Gravity.END | Gravity.CENTER_VERTICAL, 0, dp(56), dp(EDGE - 8), 0));
        return libBox;
    }

    // ---------------------------------------------------------------- settings applied to the layout

    private void applySettings() {
        applyClocks();
        applyBlur();
        buildPages();
        showPage(page);
        updateRam();
    }

    /** The world clock's city (or none), and the weather for here and there. */
    private void applyClocks() {
        String[] c = prefs.city(0);
        worldClock.setVisibility(c == null ? View.GONE : View.VISIBLE);
        worldRule.setVisibility(c == null ? View.GONE : View.VISIBLE);
        if (c != null) worldClock.name.setText(Prefs.flag(c[4]));
        showWeather(weather.cached(places()));
        updateClocks();
    }

    /** Here first, then the side clocks that are on. */
    private String[][] places() {
        List<String[]> p = new ArrayList<>();
        p.add(here.get());
        if (prefs.city(0) != null) p.add(prefs.city(0));
        return p.toArray(new String[0][]);
    }

    /** The App Library blur, at its softest setting, on every blurred surface. */
    private void applyBlur() {
        for (BlurView v : blurs) {
            v.setAmount(0f);
            v.setBackdrop(wallBlur);
        }
        if (nameTip != null) nameTip.setBackdrop(wallBlur);
    }

    private void showPage(int i) {
        boolean changed = page != i;
        page = i;
        View in = i == 0 ? homeBox : libBox, out = i == 0 ? libBox : homeBox;
        if (changed) {
            out.animate().cancel();
            in.animate().cancel();
            int keep = i;
            out.animate().alpha(0f).setDuration(160).setInterpolator(Ui.EASE).withLayer()
                    .withEndAction(() -> { if (page == keep) out.setVisibility(View.GONE); }).start();
            in.setAlpha(0f);
            in.setVisibility(View.VISIBLE);
            in.animate().alpha(1f).setDuration(220).setInterpolator(Ui.EASE).withLayer().start();
        } else {
            in.setAlpha(1f);
            in.setVisibility(View.VISIBLE);
            out.setVisibility(View.GONE);
        }
        styleTabs();
    }

    private void focusContent() {
        if (page == 0) {
            View v = cardAt(lastPos);
            if (v == null) v = firstCard();
            if (v != null) v.requestFocus();
        } else if (!rows.isEmpty()) {
            rows.get(clamp(lastRow, rows.size())).requestFocus();
        }
    }

    private View cardAt(int[] pos) {
        if (pos == null || pos[0] >= sections.size()) return null;
        List<View> c = sections.get(pos[0]).cards;
        return c.isEmpty() ? null : c.get(Math.min(pos[1], c.size() - 1));
    }

    private View firstCard() {
        for (Section s : sections) if (!s.cards.isEmpty()) return s.cards.get(0);
        return null;
    }

    private static int clamp(int i, int n) { return Math.max(0, Math.min(i, n - 1)); }

    // ---------------------------------------------------------------- apps

    private void loadApps() {
        PackageManager pm = getPackageManager();
        android.content.pm.ChangedPackages changed = pm.getChangedPackages(packageSeq);
        if (changed != null) packageSeq = changed.getSequenceNumber();
        apps.clear();
        // The largest anything is drawn, zoom included, whatever the size settings: an icon in the
        // biggest pill under focus, a banner across the biggest tile under focus.
        int iconMax = dp(PILL_H[PILL_H.length - 1] * 1.1f);
        int bannerW = Math.round(availWidth() / (float) TILE_COLS[TILE_COLS.length - 1] * FOCUS_SCALE);
        android.content.res.Resources res = getResources();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            ActivityInfo ai = ri.activityInfo;
            if (Prefs.HIDDEN.contains(ai.packageName) || apps.containsKey(ai.packageName)) continue;
            App a = new App();
            a.pkg = ai.packageName;
            a.label = String.valueOf(ri.loadLabel(pm));
            a.component = new ComponentName(ai.packageName, ai.name);
            Drawable banner = ai.loadBanner(pm);
            if (banner == null) banner = ai.applicationInfo.loadBanner(pm);
            a.isBanner = banner != null;
            a.removable = (ai.applicationInfo.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) == 0;
            a.icon = Ui.flatten(res, ri.loadIcon(pm), iconMax, iconMax);
            a.art = banner != null ? Ui.flatten(res, banner, bannerW, bannerW) : a.icon;
            apps.put(a.pkg, a);
        }
        // The full-size originals are garbage now, but their pixels sit outside the small Java heap,
        // so nothing prompts a collection: Home could idle for hours holding them. One collection,
        // once the screen is up, hands them back.
        handler.removeCallbacks(collect);
        handler.postDelayed(collect, 3000);
    }

    private final Runnable collect = () -> Runtime.getRuntime().gc();

    /** Letters A–Z, then names starting with anything else, like iOS. */
    private static final Comparator<App> AZ = (x, y) -> {
        boolean ax = Character.isLetter(x.label.charAt(0)), ay = Character.isLetter(y.label.charAt(0));
        if (ax != ay) return ax ? -1 : 1;
        return x.label.compareToIgnoreCase(y.label);
    };

    private void buildPages() {
        List<App> all = new ArrayList<>(apps.values());
        Collections.sort(all, AZ);
        List<App> yours = new ArrayList<>();
        for (String p : prefs.favourites()) if (apps.containsKey(p)) yours.add(apps.get(p));
        List<App> others = new ArrayList<>(all);
        others.removeAll(yours);
        fillHome(yours, others);
        fillLibrary(all);
    }

    /** Width the tiles can use, between the side margins. */
    private int availWidth() {
        return getResources().getDisplayMetrics().widthPixels - 2 * dp(EDGE + INSET);
    }

    private void fillHome(List<App> yours, List<App> others) {
        homeList.removeAllViews();
        sections.clear();
        cardPos.clear();
        look = prefs.layout();
        size = prefs.iconSize();
        homeList.addView(new View(this), new LinearLayout.LayoutParams(1, dp(CONTENT_TOP - BAR_H)));
        addSection(SEC_YOURS, R.drawable.ic_grid, "Your Apps", yours, 0);
        addSection(SEC_OTHER, R.drawable.ic_grid, "Other Apps", others, dp(SECTION_GAP));
        addSection(SEC_INPUTS, R.drawable.ic_input, "Inputs", inputs(), dp(SECTION_GAP));
    }

    private void addSection(int kind, int icon, String title, List<?> items, int top) {
        Section s = new Section(kind);
        int index = sections.size();
        sections.add(s);
        if (items.isEmpty()) return;
        homeList.addView(sectionHeader(icon, title), llp(-2, -2, -dp(INSET), top, 0, dp(14)));
        // The section's tiles, straight on the photo. The padding gives a grown tile room; the block
        // reaches out by it, so tiles stay aligned under the header.
        int pad = dp(WRAP_PAD);
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.setClipChildren(false);
        block.setClipToPadding(false);
        block.setPadding(pad, pad, pad, pad);
        homeList.addView(block, llp(-1, -2, -pad, -pad, -pad, -pad));
        for (int i = 0; i < items.size(); i++) {
            View card = tileFor(items.get(i), kind, i);
            s.cards.add(card);
            cardPos.put(card, new int[]{index, i});
        }
        grid(block, s);
    }

    /** One tile in the current layout. */
    private View tileFor(Object item, int kind, int i) {
        if (look == Prefs.PILLS) return pill(item);
        return item instanceof App ? tile((App) item) : inputTile((Input) item);
    }

    // ---- Tiles and Pills, the two layouts: a plain grid

    // Per icon size: tiny, small, medium, large.
    private static final int[] TILE_COLS = {10, 8, 6, 5}, PILL_COLS = {7, 6, 5, 4}, PILL_H = {40, 48, 56, 66};

    private void grid(LinearLayout block, Section s) {
        boolean pills = look == Prefs.PILLS;
        int cols = (pills ? PILL_COLS : TILE_COLS)[size];
        int gap = dp(pills ? 12 : prefs.tileGapX()), down = dp(pills ? 12 : prefs.tileGapY());
        int w = (availWidth() - (cols - 1) * gap) / cols, h = pills ? dp(PILL_H[size]) : -2;
        s.cols = cols;
        LinearLayout row = null;
        for (int i = 0; i < s.cards.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                block.addView(row, llp(-2, -2, 0, i == 0 ? 0 : down, 0, 0));
            }
            row.addView(s.cards.get(i), llp(w, h, i % cols == 0 ? 0 : gap, 0, 0, 0));
        }
    }

    /**
     * A capsule of frosted glass: the wallpaper, blurred once when it's shown, lined up with the screen
     * under a faint white, with a thin edge. Its left end is a lighter part of the same capsule, the
     * same height and with the same rounded end, wrapping the app's icon; the name follows. Focus
     * turns the capsule white.
     */
    final class Pill extends FrameLayout {
        final GradientDrawable bg = new GradientDrawable(), cap = new GradientDrawable();
        final LinearLayout row = new LinearLayout(MainActivity.this);
        final FrameLayout end = new FrameLayout(MainActivity.this);
        final ImageView icon = new ImageView(MainActivity.this);
        final TextView name;
        final boolean tint;
        private final Paint frost = new Paint(Paint.FILTER_BITMAP_FLAG), white = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path shape = new Path();
        private final RectF box = new RectF(), dst = new RectF();
        private final int[] at = new int[2];
        private final float radius;

        Pill(Drawable d, boolean tint, String label) {
            super(MainActivity.this);
            this.tint = tint;
            setWillNotDraw(false);
            int h = PILL_H[size], inner = Math.round(h * 0.6f);
            radius = dp(h / 2f);
            // The original frost: the blurred photo over most of the real one, then a faint white.
            frost.setAlpha(150);
            white.setColor(0x2EFFFFFF);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, 0, dp(14), 0);
            bg.setCornerRadius(radius);
            row.setBackground(bg);
            cap.setCornerRadius(radius);
            end.setBackground(cap);
            icon.setImageDrawable(d);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            if (!tint) {
                // An app icon is a square picture: softened to a rounded square.
                icon.setClipToOutline(true);
                icon.setOutlineProvider(roundOutline(inner * 0.24f));
            }
            end.addView(icon, new FrameLayout.LayoutParams(dp(inner), dp(inner), Gravity.CENTER));
            // Full height, a little wider than tall, so its far end curves like the capsule's.
            row.addView(end, llp(dp(h + 6), -1, 0, 0, dp(10), 0));
            name = Ui.text(MainActivity.this, 12 + size, 600, Ui.TEXT);
            name.setText(label);
            name.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
            addView(row, new FrameLayout.LayoutParams(-1, -1));
            paint(false);
        }

        @Override
        protected void onDraw(Canvas c) {
            Bitmap b = wallBlur;
            if (b == null || b.isRecycled()) return;
            box.set(0, 0, getWidth(), getHeight());
            shape.reset();
            shape.addRoundRect(box, radius, radius, Path.Direction.CW);
            int save = c.save();
            c.clipPath(shape);
            getLocationInWindow(at);
            View root = getRootView();
            // Undo the pill's own zoom (focus grows it) so the photo stays lined up with the screen.
            float sx = getScaleX() == 0 ? 1 : 1 / getScaleX(), sy = getScaleY() == 0 ? 1 : 1 / getScaleY();
            dst.set(-at[0] * sx, -at[1] * sy, (root.getWidth() - at[0]) * sx, (root.getHeight() - at[1]) * sy);
            c.drawBitmap(b, null, dst, frost);
            c.drawRect(box, white);
            c.restoreToCount(save);
        }

        void paint(boolean on) {
            bg.setColor(on ? 0xF2FFFFFF : Color.TRANSPARENT);
            // A faint edge keeps the capsule's shape on dark photos.
            bg.setStroke(on ? 0 : Math.max(1, dp(0.75f)), 0x33FFFFFF);
            cap.setColor(on ? 0x14000000 : 0x40FFFFFF);
            name.setTextColor(on ? 0xFF111111 : Ui.TEXT);
            // A soft shadow so a white name still reads where the photo behind it is white too.
            name.setShadowLayer(on ? 0 : dp(6), 0, on ? 0 : dp(1), 0x99000000);
            if (tint) icon.setImageTintList(ColorStateList.valueOf(on ? 0xFF111111 : Ui.TEXT));
        }
    }

    private View pill(Object item) {
        Pill p;
        if (item instanceof App) {
            App a = (App) item;
            p = new Pill(a.icon, false, a.label);
            p.setOnClickListener(v -> launchApp(a));
        } else {
            Input in = (Input) item;
            p = new Pill(getDrawable(in.id == null ? R.drawable.ic_home : R.drawable.ic_input), true, in.label);
            p.setOnClickListener(v -> switchInput(in));
        }
        p.setTag(item);
        p.setId(View.generateViewId());
        p.setFocusable(true);
        addFocus(p);
        return p;
    }

    // ---- shared by the layouts

    private Section sectionOf(View v) {
        int[] pos = cardPos.get(v);
        return pos == null ? null : sections.get(pos[0]);
    }

    private void scaleTo(View v, float scale) {
        if (scale == 1f) v.setTranslationZ(0);
        v.animate().scaleX(scale).scaleY(scale).setInterpolator(Ui.EASE).setDuration(220).withLayer().start();
    }

    /** Centre of a tile in Home's coordinates, ignoring zoom but following sideways scrolling. */
    private float[] centre(View v) {
        android.graphics.Rect r = new android.graphics.Rect(0, 0, v.getWidth(), v.getHeight());
        homeList.offsetDescendantRectToMyCoords(v, r);
        return new float[]{r.exactCenterX(), r.exactCenterY()};
    }

    private ViewOutlineProvider oval() {
        return new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setOval(0, 0, v.getWidth(), v.getHeight()); }
        };
    }

    private FrameLayout card() {
        FrameLayout card = new AspectFrame(this, 0.5f, dp(1));
        card.setId(View.generateViewId());
        card.setFocusable(true);
        card.setClipToOutline(true);
        card.setOutlineProvider(roundOutline(12));
        // Z order only, so the grown tile sits above its neighbours; no shadow to render.
        card.setOutlineAmbientShadowColor(Color.TRANSPARENT);
        card.setOutlineSpotShadowColor(Color.TRANSPARENT);
        card.setBackgroundColor(0xFF1C1C1E);
        return card;
    }

    /** Focus: the tile zooms and the rest of its section dims; keeps its row in view. */
    private void addFocus(View card) {
        card.setOnFocusChangeListener((v, has) -> {
            if (look == Prefs.PILLS) { ((Pill) v).paint(has); pushFocus(v, has, 1.1f); }
            else pushFocus(v, has, FOCUS_SCALE);
            // Focus left the tiles (menu bar, a panel): bring every section back to full brightness.
            if (!has) handler.post(() -> {
                if (!cardPos.containsKey(getCurrentFocus())) { spotlight(null); showName(null); }
            });
            else spotlight(v);
            // The app's name over it; Pills show the name on the tile already.
            if (has) showName(look == Prefs.PILLS ? null : v);
            if (!has) return;
            int[] pos = cardPos.get(v);
            lastPos = pos;
            // The first row of Your apps keeps the photo in view; anything lower scrolls up.
            View first = firstCard();
            if (pos != null && pos[0] == 0 && first != null && centre(v)[1] - centre(first)[1] < dp(8)) glide(homeScroll, 0, 0);
            else ensureVisible(homeScroll, (View) v.getParent(), dp(64));
        });
    }

    private NameTip nameTip;
    /** The tile the name pill is over; null while it's hidden. */
    private View named;

    /** Shows the tile's name over it (null hides it). */
    private void showName(View v) {
        if (nameTip == null) return;
        named = v;
        if (v == null) { nameTip.animate().alpha(0f).setDuration(120).start(); return; }
        Object t = v.getTag();
        CharSequence name = t instanceof App ? ((App) t).label : t instanceof Input ? ((Input) t).label : v.getContentDescription();
        if (name == null) { showName(null); return; }
        nameTip.setText(name);
        nameTip.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        nameTip.layout(nameTip.getLeft(), nameTip.getTop(), nameTip.getLeft() + nameTip.getMeasuredWidth(),
                nameTip.getTop() + nameTip.getMeasuredHeight());
        nameTip.requestLayout();
        placeName();
        nameTip.animate().alpha(1f).setDuration(160).start();
    }

    /** Centred just above the tile as it looks this frame: grown, slid aside, scrolled. */
    private void placeName() {
        View v = named;
        if (v == null || nameTip == null || !v.isAttachedToWindow()) return;
        int[] at = new int[2], box = new int[2];
        v.getLocationInWindow(at);
        homeBox.getLocationInWindow(box);
        float w = nameTip.getMeasuredWidth(), h = nameTip.getMeasuredHeight();
        float x = at[0] - box[0] + v.getWidth() * v.getScaleX() / 2f - w / 2f;
        float y = at[1] - box[1] - h - dp(6);
        x = Math.max(dp(8), Math.min(homeBox.getWidth() - w - dp(8), x));
        if (nameTip.getTranslationX() == x && nameTip.getTranslationY() == y) return;
        nameTip.setTranslationX(x);
        nameTip.setTranslationY(y);
    }

    /** How dark the other tiles of the focused one's section go: a black veil at this alpha (of 255). */
    static final int VEIL = 26;
    static final int WRAP_PAD = 10;

    /** In the focused tile's section every other tile dims; other sections stay as they are. */
    private void spotlight(View focused) {
        int[] fp = focused == null ? null : cardPos.get(focused);
        for (int k = 0; k < sections.size(); k++) {
            for (View c : sections.get(k).cards) {
                if (c != focused) veil(c, fp != null && fp[0] == k);
            }
        }
    }

    /**
     * Dims a tile with a black veil over it. Not with its opacity: a see-through view with a picture over
     * its background is drawn through an offscreen layer of its own, every frame, which made moving
     * between tiles stutter with a whole section dimmed.
     */
    private void veil(View c, boolean on) {
        // Pills have no box of their own to darken; a veil would show as a dark rectangle.
        if (look == Prefs.PILLS) return;
        Drawable fg = c.getForeground();
        android.graphics.drawable.ColorDrawable v;
        if (fg instanceof android.graphics.drawable.ColorDrawable) v = (android.graphics.drawable.ColorDrawable) fg;
        else {
            if (!on) return;
            v = new android.graphics.drawable.ColorDrawable(Color.BLACK);
            v.setAlpha(0);
            c.setForeground(v);
        }
        int to = on ? VEIL : 0;
        Object running = c.getTag(R.id.veil);
        if (running instanceof android.animation.Animator) ((android.animation.Animator) running).cancel();
        if (v.getAlpha() == to) return;
        android.animation.ObjectAnimator a = android.animation.ObjectAnimator.ofInt(v, "alpha", v.getAlpha(), to);
        a.setInterpolator(Ui.EASE);
        a.setDuration(220);
        c.setTag(R.id.veil, a);
        a.start();
    }

    /**
     * Focus, like the macOS Dock: the tile grows, its neighbours in the row grow a little, and the rest
     * of the row moves aside to make room. Leaving the section puts everything back.
     */
    private void pushFocus(View v, boolean has, float focusScale) {
        Section s = sectionOf(v);
        if (s == null) return;
        if (!has) {
            // Moving to another tile of the same section re-arranges it from there instead.
            handler.post(() -> {
                View f = getCurrentFocus();
                if (f == null || sectionOf(f) != s) relax(s);
            });
            return;
        }
        // Focused before its first layout (a cold start): try again once the tiles have a size.
        if (v.getWidth() == 0) { v.post(() -> { if (v.hasFocus()) pushFocus(v, true, focusScale); }); return; }
        pushRow(s, v, focusScale);
    }

    /** How much a tile beside the focused one grows, by how far away it is. */
    private static float neighbourScale(float focusScale, int away) {
        return away == 0 ? focusScale : away == 1 ? 1f + (focusScale - 1f) * 0.45f : away == 2 ? 1f + (focusScale - 1f) * 0.12f : 1f;
    }

    private void pushRow(Section s, View v, float focusScale) {
        int at = s.cards.indexOf(v), cols = Math.max(1, s.cols);
        int row = at / cols, start = row * cols, n = Math.min(s.cards.size(), start + cols) - start, f = at - start;
        float[] left = new float[n], width = new float[n], scale = new float[n], cx = new float[n];
        for (int k = 0; k < n; k++) {
            View c = s.cards.get(start + k);
            left[k] = c.getLeft();
            width[k] = c.getWidth();
            scale[k] = neighbourScale(focusScale, Math.abs(k - f));
        }
        // The focused tile stays where it is; each side is laid out outwards from it at the usual gap,
        // the gaps closing up (never below touching) where the row would spill past the section's edge.
        float slack = dp(INSET), edgeL = -slack, edgeR = availWidth() + slack;
        cx[f] = left[f] + width[f] / 2f;
        if (f < n - 1) {
            float gap = left[f + 1] - (left[f] + width[f]), from = cx[f] + width[f] * scale[f] / 2f, need = 0;
            for (int k = f + 1; k < n; k++) need += width[k] * scale[k];
            int gaps = n - 1 - f;
            if (from + need + gaps * gap > edgeR) gap = Math.max(0f, (edgeR - from - need) / gaps);
            float x = from;
            for (int k = f + 1; k < n; k++) { x += gap; cx[k] = x + width[k] * scale[k] / 2f; x += width[k] * scale[k]; }
        }
        if (f > 0) {
            float gap = left[f] - (left[f - 1] + width[f - 1]), from = cx[f] - width[f] * scale[f] / 2f, need = 0;
            for (int k = 0; k < f; k++) need += width[k] * scale[k];
            if (from - need - f * gap < edgeL) gap = Math.max(0f, (from - need - edgeL) / f);
            float x = from;
            for (int k = f - 1; k >= 0; k--) { x -= gap; cx[k] = x - width[k] * scale[k] / 2f; x -= width[k] * scale[k]; }
        }
        // Only the focused row moves; the rest of the section stays where it is.
        for (int i = 0; i < s.cards.size(); i++) {
            View c = s.cards.get(i);
            if (i / cols == row) {
                int k = i - start;
                move(c, scale[k], cx[k] - (left[k] + width[k] / 2f), 0f, k == f ? 2 : scale[k] > 1f ? 1 : 0);
            } else {
                move(c, 1f, 0f, 0f, 0);
            }
        }
    }

    /** Everything in the section back to where it was. */
    private void relax(Section s) {
        for (View c : s.cards) move(c, 1f, 0f, 0f, 0);
    }

    private void move(View c, float scale, float x, float y, int z) {
        c.setTranslationZ(z);
        if (c.getScaleX() == scale && c.getTranslationX() == x && c.getTranslationY() == y) return;
        c.animate().scaleX(scale).scaleY(scale).translationX(x).translationY(y)
                .setInterpolator(FOCUS_EASE).setDuration(300).start();
    }

    private View tile(App app) {
        FrameLayout card = card();
        card.setTag(app);
        if (app.isBanner) {
            ImageView img = new ImageView(this);
            img.setImageDrawable(app.art);
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(img, new FrameLayout.LayoutParams(-1, -1));
        } else {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            ImageView img = new ImageView(this);
            img.setImageDrawable(app.art);
            box.addView(img, llp(dp(28), dp(28), 0, 0, 0, dp(4)));
            TextView name = Ui.text(this, 11, 500, Ui.TEXT);
            name.setText(app.label);
            name.setEllipsize(TextUtils.TruncateAt.END);
            box.addView(name);
            card.addView(box, new FrameLayout.LayoutParams(-1, -1));
        }
        addFocus(card);
        card.setOnClickListener(v -> launchApp(app));
        return card;
    }

    // ---------------------------------------------------------------- inputs

    /**
     * Google TV (this home screen) first, then HDMI 1, 2, 3… in order, then any other passthrough input
     * such as AV. The TV's Live TV app isn't listed: on these sets it opens the same AV/tuner screen.
     */
    private List<Input> inputs() {
        List<Input> out = new ArrayList<>();
        Input gtv = new Input();
        gtv.label = "Google TV";
        out.add(gtv);
        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        List<Input> found = new ArrayList<>();
        if (tim != null) for (TvInputInfo t : tim.getTvInputList()) {
            if (!t.isPassthroughInput() || t.isHidden(this)) continue;
            Input in = new Input();
            in.id = t.getId();
            in.info = t;
            in.label = inputLabel(t);
            found.add(in);
        }
        Collections.sort(found, (a, b) -> {
            boolean ha = systemLabel(a.info).toUpperCase(Locale.ROOT).startsWith("HDMI");
            boolean hb = systemLabel(b.info).toUpperCase(Locale.ROOT).startsWith("HDMI");
            if (ha != hb) return ha ? -1 : 1;
            return systemLabel(a.info).compareToIgnoreCase(systemLabel(b.info));
        });
        out.addAll(found);
        return out;
    }

    /** Your name for it on the launcher, else the name given in the TV's settings, else e.g. "HDMI 2". */
    private String inputLabel(TvInputInfo t) {
        String mine = prefs.inputName(t.getId());
        if (mine != null) return mine;
        CharSequence c = t.loadCustomLabel(this);
        if (c != null && c.length() > 0) return c.toString();
        return systemLabel(t);
    }

    private String systemLabel(TvInputInfo t) {
        return t == null ? "" : String.valueOf(t.loadLabel(this));
    }

    private View inputTile(Input in) {
        FrameLayout card = card();
        card.setTag(in);
        card.setBackgroundColor(0xD92C2C2E);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        ImageView img = new ImageView(this);
        img.setImageResource(in.id == null ? R.drawable.ic_home : R.drawable.ic_input);
        img.setImageTintList(ColorStateList.valueOf(Ui.TEXT));
        box.addView(img, llp(dp(22), dp(22), 0, 0, 0, dp(6)));
        TextView name = Ui.caps(Ui.text(this, 12, 700, Ui.TEXT), 0.04f);
        name.setText(in.label);
        name.setGravity(Gravity.CENTER);
        name.setEllipsize(TextUtils.TruncateAt.END);
        box.addView(name, llp(-1, -2, dp(8), 0, dp(8), 0));
        card.addView(box, new FrameLayout.LayoutParams(-1, -1));
        addFocus(card);
        card.setOnClickListener(v -> switchInput(in));
        return card;
    }

    private void switchInput(Input in) {
        if (in.id == null) {
            // Google TV is this screen: go to the top of Home.
            glide(homeScroll, 0, 0);
            lastPos = null;
            focusContent();
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(in.id));
        if (!launch(i)) openPackage("com.tcl.suspension");
    }

    private static final String[] INPUT_NAMES = {"PlayStation", "Xbox", "Nintendo Switch", "Apple TV", "Chromecast",
            "Fetch", "Foxtel", "Set-top box", "Soundbar", "Blu-ray", "PC", "Laptop", "Camera"};

    private void openRename(Input in, View anchor) {
        openPanel("rename", anchor, 260, p -> {
            p.header("Rename " + systemLabel(in.info), null);
            p.row(0, "Type a name", null, R.drawable.ic_chevron, () -> typeName(in));
            for (String n : INPUT_NAMES) p.row(0, n, null, 0, () -> renameInput(in, n));
            p.gap();
            p.row(0, "Use the TV's name", null, 0, () -> renameInput(in, null));
        });
    }

    private void typeName(Input in) {
        closePanel(false);
        EditText field = new EditText(this);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        field.setText(in.label);
        field.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Name for " + systemLabel(in.info))
                .setView(field)
                .setPositiveButton("Save", (d, w) -> renameInput(in, field.getText().toString()))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void renameInput(Input in, String name) {
        prefs.setInputName(in.id, name);
        closePanel(false);
        buildPages();
        for (View v : sections.get(SEC_INPUTS).cards) {
            Input t = (Input) v.getTag();
            if (t.id != null && t.id.equals(in.id)) focusAfterLayout(v);
        }
    }

    // ---------------------------------------------------------------- library

    private void fillLibrary(List<App> all) {
        libList.removeAllViews();
        rows.clear();
        rowApps.clear();
        rowLetters.clear();
        String section = null;
        for (App a : all) {
            String letter = letterOf(a);
            if (!letter.equals(section)) {
                section = letter;
                TextView h = Ui.onGlass(Ui.text(this, 24, 700, Ui.TEXT));
                h.setText(letter);
                libList.addView(h, llp(-2, -2, dp(12), dp(rows.isEmpty() ? 4 : 24), 0, dp(8)));
            }
            libList.addView(libRow(a, rows.size()), new LinearLayout.LayoutParams(-1, dp(68)));
            View sep = new View(this);
            sep.setBackgroundColor(Ui.SEPARATOR);
            // From where the names start to the edge, as on iOS.
            libList.addView(sep, llp(-1, Math.max(1, dp(0.75f)), dp(12 + 48 + 20), 0, 0, 0));
            rowLetters.add(letter);
        }
        libIndex.removeAllViews();
        indexViews.clear();
        for (char ch = 'A'; ch <= 'Z' + 1; ch++) {
            String s = ch > 'Z' ? "#" : String.valueOf(ch);
            TextView t = Ui.onGlass(Ui.text(this, 12, 600, Ui.TEXT));
            t.setText(s);
            t.setGravity(Gravity.CENTER);
            libIndex.addView(t, new LinearLayout.LayoutParams(dp(20), dp(15)));
            indexViews.put(s, t);
        }
        lastRow = clamp(lastRow, Math.max(1, rows.size()));
    }

    private static String letterOf(App a) {
        char c = Character.toUpperCase(a.label.charAt(0));
        return c >= 'A' && c <= 'Z' ? String.valueOf(c) : "#";
    }

    private View libRow(App app, int index) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(12), 0, dp(12), 0);
        r.setFocusable(true);
        r.setId(View.generateViewId());
        r.setTag(app);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(Color.TRANSPARENT);
        r.setBackground(bg);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(app.icon);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setClipToOutline(true);
        icon.setOutlineProvider(roundOutline(11));
        r.addView(icon, llp(dp(48), dp(48), 0, 0, dp(20), 0));
        TextView name = Ui.onGlass(Ui.text(this, 19, 400, Ui.TEXT));
        name.setText(app.label);
        name.setEllipsize(TextUtils.TruncateAt.END);
        r.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
        r.setOnClickListener(v -> launchApp(app));
        r.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? Ui.FOCUS : Color.TRANSPARENT);
            if (has) {
                lastRow = index;
                ensureVisible(libScroll, v, dp(56));
                markIndex(rowLetters.get(index));
            }
        });
        rows.add(r);
        rowApps.add(app);
        return r;
    }

    private void markIndex(String letter) {
        for (Map.Entry<String, TextView> e : indexViews.entrySet()) {
            e.getValue().setTextColor(e.getKey().equals(letter) ? Ui.BLUE : Ui.TEXT);
        }
    }

    private static void ensureVisible(ScrollView scroll, View v, int margin) {
        int top = 0;
        for (View p = v; p != null && p != scroll; p = (View) p.getParent()) top += p.getTop();
        top -= scroll.getPaddingTop();
        int bottom = top + v.getHeight();
        int y = scroll.getScrollY(), h = scroll.getHeight() - scroll.getPaddingTop() - scroll.getPaddingBottom();
        if (top - margin < y) glide(scroll, 0, Math.max(0, top - margin));
        else if (bottom + margin > y + h) glide(scroll, 0, bottom + margin - h);
    }

    /**
     * Scrolls to (x, y) on a spring, as TV home screens do: it gathers speed from rest instead of jumping
     * on the first frame, and a new target while it's moving (the D-pad held down) bends its path without
     * losing speed. Critically damped, so it settles without bouncing: most of the way in a quarter of a
     * second, all of it in about two fifths.
     */
    static void glide(View sv, int x, int y) {
        // Only as far as it can go, so the spring doesn't press against the end.
        if (sv instanceof ScrollView && ((ScrollView) sv).getChildCount() > 0) {
            int range = ((ScrollView) sv).getChildAt(0).getHeight() - (sv.getHeight() - sv.getPaddingTop() - sv.getPaddingBottom());
            y = Math.max(0, Math.min(y, Math.max(0, range)));
        } else if (sv instanceof HorizontalScrollView && ((HorizontalScrollView) sv).getChildCount() > 0) {
            int range = ((HorizontalScrollView) sv).getChildAt(0).getWidth() - (sv.getWidth() - sv.getPaddingLeft() - sv.getPaddingRight());
            x = Math.max(0, Math.min(x, Math.max(0, range)));
        }
        Object o = sv.getTag(R.id.glide);
        Spring g = o instanceof Spring ? (Spring) o : new Spring(sv);
        sv.setTag(R.id.glide, g);
        g.to(x, y);
    }

    /** A scroll view's glide: position and speed on each axis, stepped once a frame. */
    static final class Spring implements android.animation.TimeAnimator.TimeListener {
        /** Stiffness as a natural frequency, per second: higher settles sooner. */
        private static final float OMEGA = 18f;
        private final View sv;
        private final android.animation.TimeAnimator clock = new android.animation.TimeAnimator();
        private float px, py, vx, vy;
        private int tx, ty;

        Spring(View sv) {
            this.sv = sv;
            clock.setTimeListener(this);
        }

        void to(int x, int y) {
            // Starting from rest: from wherever the view is now (it may have been scrolled another way).
            if (!clock.isRunning()) { px = sv.getScrollX(); py = sv.getScrollY(); vx = vy = 0; }
            tx = x;
            ty = y;
            if (Math.round(px) == tx && Math.round(py) == ty && vx == 0 && vy == 0) return;
            if (!clock.isRunning()) clock.start();
        }

        @Override
        public void onTimeUpdate(android.animation.TimeAnimator a, long total, long delta) {
            // Small steps, so a slow frame can't make the spring overshoot.
            float left = Math.min(delta, 50) / 1000f;
            while (left > 0) {
                float dt = Math.min(left, 0.004f);
                left -= dt;
                vx += (OMEGA * OMEGA * (tx - px) - 2 * OMEGA * vx) * dt;
                vy += (OMEGA * OMEGA * (ty - py) - 2 * OMEGA * vy) * dt;
                px += vx * dt;
                py += vy * dt;
            }
            boolean done = Math.abs(tx - px) < 0.5f && Math.abs(ty - py) < 0.5f && Math.abs(vx) < 8 && Math.abs(vy) < 8;
            if (done) { px = tx; py = ty; vx = vy = 0; a.end(); }
            sv.scrollTo(Math.round(px), Math.round(py));
        }
    }

    // ---------------------------------------------------------------- keys

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (recents != null) {
            int k = e.getKeyCode();
            if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_MENU) {
                if (e.getAction() == KeyEvent.ACTION_UP) closeRecents();
            } else {
                recents.key(e);
            }
            return true;
        }
        if (panel != null) {
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                // One level at a time: a Settings page goes back to Settings, Settings closes.
                if (e.getAction() == KeyEvent.ACTION_UP) {
                    if (panel.back != null) panel.back.run(); else closePanel(true);
                }
                return true;
            }
            panel.key(e);
            return true;
        }
        View f = getCurrentFocus();
        int code = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean onCard = f != null && cardPos.containsKey(f);
        int row = f == null ? -1 : rows.indexOf(f);
        boolean hasMenu = onCard && (f.getTag() instanceof App || (f.getTag() instanceof Input && ((Input) f.getTag()).id != null))
                || row >= 0;

        if (code == KeyEvent.KEYCODE_MENU) {
            if (!down) { if (hasMenu) openItemMenu(f, false); else openInputs(); }
            return true;
        }
        // OK on a tile: tap opens it, hold opens its menu.
        if ((code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) && (onCard || row >= 0)) {
            if (down) {
                if (e.getRepeatCount() == 0) longPressed = false;
                else if (!longPressed && hasMenu) { longPressed = true; openItemMenu(f, true); }
            } else if (!longPressed) {
                f.performClick();
            }
            return true;
        }
        if (!down || f == null) return super.dispatchKeyEvent(e);

        int top = topItems.indexOf(f);
        if (top >= 0) {
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_LEFT: focusTopItem(top, -1); return true;
                case KeyEvent.KEYCODE_DPAD_RIGHT: focusTopItem(top, 1); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: showPage(f == appsTab ? 1 : 0); focusContent(); return true;
                case KeyEvent.KEYCODE_DPAD_UP: return true;
            }
        }
        if (onCard) {
            moveOnHome(f, code);
            return true;
        }
        if (row >= 0) { moveInLibrary(row, code); return true; }
        return super.dispatchKeyEvent(e);
    }

    /** Within a section by rows and columns; past its top or bottom row into the next non-empty section. */
    private void moveOnHome(View f, int code) {
        int[] pos = cardPos.get(f);
        List<View> s = sections.get(pos[0]).cards;
        int i = pos[1], n = s.size(), cols = sections.get(pos[0]).cols, col = i % cols;
        View target = null;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT: if (col > 0) target = s.get(i - 1); break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: if (col < cols - 1 && i + 1 < n) target = s.get(i + 1); break;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (i >= cols) { target = s.get(i - cols); break; }
                for (int k = pos[0] - 1; k >= 0 && target == null; k--) {
                    List<View> p = sections.get(k).cards;
                    if (p.isEmpty()) continue;
                    int lastRowStart = (p.size() - 1) / cols * cols;
                    target = p.get(Math.min(lastRowStart + col, p.size() - 1));
                }
                if (target == null) homeTab.requestFocus();
                break;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (i + cols < n) { target = s.get(i + cols); break; }
                if (i / cols < (n - 1) / cols) { target = s.get(n - 1); break; }
                for (int k = pos[0] + 1; k < sections.size() && target == null; k++) {
                    List<View> nx = sections.get(k).cards;
                    if (!nx.isEmpty()) target = nx.get(Math.min(col, nx.size() - 1));
                }
                break;
        }
        if (target != null) target.requestFocus();
    }

    /** The next menu-bar item that's showing (the update chip is only there when there's an update). */
    private void focusTopItem(int from, int dir) {
        for (int i = from + dir; i >= 0 && i < topItems.size(); i += dir) {
            if (topItems.get(i).getVisibility() == View.VISIBLE) { topItems.get(i).requestFocus(); return; }
        }
    }

    /** Up/Down move a row; Left/Right jump to the previous/next letter. */
    private void moveInLibrary(int i, int code) {
        int n = rows.size(), target = -1;
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP: if (i > 0) target = i - 1; else appsTab.requestFocus(); break;
            case KeyEvent.KEYCODE_DPAD_DOWN: if (i < n - 1) target = i + 1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                for (int k = i + 1; k < n; k++) if (!rowLetters.get(k).equals(rowLetters.get(i))) { target = k; break; }
                break;
            case KeyEvent.KEYCODE_DPAD_LEFT: {
                String cur = rowLetters.get(i);
                int k = i;
                while (k > 0 && rowLetters.get(k - 1).equals(cur)) k--;   // start of this letter
                if (k != i) { target = k; break; }
                if (k > 0) {                                              // start of the previous letter
                    String prev = rowLetters.get(k - 1);
                    while (k > 0 && rowLetters.get(k - 1).equals(prev)) k--;
                    target = k;
                }
                break;
            }
        }
        if (target >= 0) rows.get(target).requestFocus();
    }

    // ---------------------------------------------------------------- panels

    /** A blur panel listing rows. The selection is drawn by the panel, not by view focus. */
    /**
     * Text on the panels' clear glass, in three strengths plus the selection: dark where what's behind
     * is bright, white (with a faint shadow) where it's dark, so it reads either way.
     */
    private int ink = Ui.TEXT, ink2 = Ui.TEXT_2, ink3 = Ui.TEXT_3, inkFocus = Ui.FOCUS;
    private boolean inkLight = true;

    private void setInk(boolean overBright) {
        inkLight = !overBright;
        ink = overBright ? 0xFF1C1C1E : Ui.TEXT;
        ink2 = overBright ? 0x99000000 : Ui.TEXT_2;
        ink3 = overBright ? 0x73000000 : Ui.TEXT_3;
        inkFocus = overBright ? 0x1F000000 : Ui.FOCUS;
    }

    /** White text on glass gets the faint shadow; dark text doesn't need one. */
    private TextView inked(TextView t) { return inkLight ? Ui.onGlass(t) : t; }

    final class Panel {
        final BlurView view;
        final ScrollView scroll;
        final LinearLayout list;
        final List<Row> items = new ArrayList<>();
        final View returnFocus;
        final String kind;
        Consumer<Panel> fill;
        Runnable onClose;
        int sel;
        boolean ignoreNextUp;
        /** Opened from a button in the menu bar (not a Settings page or a tile). */
        boolean fromBar;
        /** Where Back goes from here (a Settings page goes back to Settings); null closes the panel. */
        Runnable back;

        Panel(String kind, View returnFocus) {
            this.kind = kind;
            this.returnFocus = returnFocus;
            view = new BlurView(MainActivity.this, dp(28));
            scroll = new HomeScrollView(MainActivity.this);
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
            list = new LinearLayout(MainActivity.this);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(dp(8), dp(8), dp(8), dp(8));
            scroll.addView(list, new FrameLayout.LayoutParams(-1, -2));
            view.addView(scroll, new FrameLayout.LayoutParams(-1, -2));
        }

        void refill() {
            int keep = sel;
            list.removeAllViews();
            items.clear();
            fill.accept(this);
            select(Math.min(keep, items.size() - 1));
        }

        void header(String title, String status) {
            LinearLayout h = new LinearLayout(MainActivity.this);
            h.setGravity(Gravity.CENTER_VERTICAL);
            h.setPadding(dp(12), dp(8), dp(12), dp(8));
            TextView t = inked(Ui.text(MainActivity.this, 17, 600, ink));
            t.setText(title);
            h.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
            if (status != null) {
                TextView s = inked(Ui.text(MainActivity.this, 13, 500, ink2));
                s.setText(status);
                h.addView(s);
            }
            list.addView(h);
        }

        void section(String title) {
            TextView t = inked(Ui.caps(Ui.text(MainActivity.this, 11, 700, ink3), 0.1f));
            t.setText(title);
            list.addView(t, llp(-2, -2, dp(12), dp(14), 0, dp(4)));
        }

        void gap() {
            list.addView(new View(MainActivity.this), new LinearLayout.LayoutParams(-1, dp(8)));
        }

        void note(String text) {
            TextView t = inked(Ui.text(MainActivity.this, 13, 500, ink2));
            t.setSingleLine(false);
            t.setLineSpacing(dp(3), 1f);
            t.setText(text);
            list.addView(t, llp(-1, -2, dp(12), dp(8), dp(12), dp(8)));
        }

        Row row(int icon, String label, String value, int trail, Runnable click) {
            return add(new Row(icon == 0 ? null : getDrawable(icon), true, label, null, value, trail), click);
        }

        /** A two-line row with the app's own icon, for notifications. */
        Row notice(Drawable icon, String title, String text, String time, Runnable click) {
            return add(new Row(icon, false, title, text, time, 0), click);
        }

        private Row add(Row r, Runnable click) {
            r.click = click;
            items.add(r);
            list.addView(r.view, new LinearLayout.LayoutParams(-1, dp(r.sub == null ? 40 : 60)));
            return r;
        }

        /** A setting changed with Left/Right (OK steps forward). */
        void value(String label, Supplier<String> value, IntConsumer change) {
            Row r = row(0, label, "‹  " + value.get() + "  ›", 0, null);
            r.change = d -> { change.accept(d); r.value.setText("‹  " + value.get() + "  ›"); };
            r.click = () -> r.change.accept(1);
        }

        /** An on/off switch, flipped with OK only; Left and Right leave it alone. */
        void toggle(String label, Supplier<Boolean> on, Consumer<Boolean> set) {
            Row r = row(0, label, null, 0, null);
            Switch sw = new Switch(on.get());
            r.view.addView(sw, llp(dp(38), dp(22), dp(12), 0, 0, 0));
            r.click = () -> {
                boolean want = !sw.on;
                sw.set(want);
                set.accept(want);
            };
        }

        /** -1 selects nothing: a menu-bar panel opens that way, with the bar's button still the one in use. */
        void select(int i) {
            if (items.isEmpty()) return;
            sel = Math.max(fromBar ? -1 : 0, Math.min(i, items.size() - 1));
            for (int k = 0; k < items.size(); k++) items.get(k).paint(k == sel);
            if (sel < 0) { glide(scroll, 0, 0); return; }
            View v = items.get(sel).view;
            int y = scroll.getScrollY(), h = scroll.getHeight();
            if (h > 0) {
                if (v.getTop() - dp(8) < y) glide(scroll, 0, Math.max(0, v.getTop() - dp(48)));
                else if (v.getBottom() + dp(8) > y + h) glide(scroll, 0, v.getBottom() + dp(8) - h);
            }
        }

        void key(KeyEvent e) {
            int code = e.getKeyCode();
            if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
                // Act on release, so the press that opened the panel (hold OK) doesn't pick a row.
                if (e.getAction() == KeyEvent.ACTION_UP) {
                    if (ignoreNextUp) { ignoreNextUp = false; return; }
                    // Nothing chosen yet: OK on the bar's button again closes its panel, as a menu does.
                    if (sel < 0) { closePanel(true); return; }
                    Row r = items.isEmpty() ? null : items.get(sel);
                    if (r != null && r.click != null) r.click.run();
                }
                return;
            }
            if (code == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP) { closePanel(true); return; }
            if (e.getAction() != KeyEvent.ACTION_DOWN) return;
            switch (code) {
                case KeyEvent.KEYCODE_DPAD_UP: select(sel - 1); break;
                case KeyEvent.KEYCODE_DPAD_DOWN: select(sel + 1); break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    int dir = code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                    Row r = items.isEmpty() || sel < 0 ? null : items.get(sel);
                    if (r != null && r.change != null) { r.change.accept(dir); break; }
                    // A menu-bar panel: sideways goes on to the next item in the bar, as on a Mac.
                    int at = topItems.indexOf(returnFocus);
                    if (at >= 0) { closePanel(false); focusTopItem(at, dir); }
                    break;
            }
        }
    }

    /** A small on/off switch: green with the knob right when on, grey with it left when off. */
    final class Switch extends View {
        boolean on;
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), knob = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();

        Switch(boolean on) {
            super(MainActivity.this);
            this.on = on;
            knob.setColor(Color.WHITE);
            knob.setShadowLayer(dp(1.5f), 0, dp(0.5f), 0x40000000);
            setLayerType(LAYER_TYPE_SOFTWARE, null);
        }

        void set(boolean v) {
            on = v;
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = h / 2f, pad = dp(2);
            track.setColor(on ? 0xFF34C759 : inkLight ? 0x59FFFFFF : 0x33000000);
            box.set(0, 0, w, h);
            c.drawRoundRect(box, r, r, track);
            float cx = on ? w - r : r;
            c.drawCircle(cx, r, r - pad, knob);
        }
    }

    final class Row {
        final LinearLayout view;
        final TextView label, sub, value;
        final GradientDrawable bg = new GradientDrawable();
        Runnable click;
        IntConsumer change;

        Row(Drawable icon, boolean tint, String text, String subText, String val, int trailIcon) {
            view = new LinearLayout(MainActivity.this);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(dp(12), 0, dp(12), 0);
            bg.setCornerRadius(dp(14));
            view.setBackground(bg);
            if (icon != null) {
                ImageView lead = new ImageView(MainActivity.this);
                lead.setImageDrawable(icon);
                if (tint) lead.setImageTintList(ColorStateList.valueOf(ink));
                else { lead.setClipToOutline(true); lead.setOutlineProvider(roundOutline(8)); }
                int s = subText == null ? 18 : 32;
                view.addView(lead, llp(dp(s), dp(s), 0, 0, dp(12), 0));
            }
            LinearLayout words = new LinearLayout(MainActivity.this);
            words.setOrientation(LinearLayout.VERTICAL);
            label = inked(Ui.text(MainActivity.this, 14, 500, ink));
            label.setText(text);
            label.setEllipsize(TextUtils.TruncateAt.END);
            words.addView(label);
            sub = subText == null ? null : inked(Ui.text(MainActivity.this, 12, 400, ink2));
            if (sub != null) {
                sub.setText(subText);
                sub.setEllipsize(TextUtils.TruncateAt.END);
                words.addView(sub, llp(-2, -2, 0, dp(4), 0, 0));
            }
            view.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
            value = inked(Ui.text(MainActivity.this, 13, 500, ink2));
            if (val != null) {
                value.setText(val);
                view.addView(value, llp(-2, -2, dp(12), 0, 0, 0));
            }
            if (trailIcon != 0) {
                ImageView trail = new ImageView(MainActivity.this);
                trail.setImageResource(trailIcon);
                trail.setImageTintList(ColorStateList.valueOf(ink2));
                view.addView(trail, llp(dp(16), dp(16), dp(10), 0, 0, 0));
            }
        }

        void paint(boolean selected) {
            bg.setColor(selected ? inkFocus : Color.TRANSPARENT);
        }
    }

    /**
     * Opens a panel under its anchor (a menu-bar button or a tile), or down the right side when anchor
     * is null. It blurs a snapshot of the screen taken just before it opens.
     */
    private Panel openPanel(String kind, View anchor, int widthDp, Consumer<Panel> fill) {
        View returnFocus = panel != null ? panel.returnFocus : getCurrentFocus();
        if (panel != null) {
            // Going from one panel to the next (a Settings page, say): the old one goes at once, so the
            // picture behind the new glass doesn't catch it fading out and show its rows through.
            View old = panel.view;
            closePanel(false);
            old.animate().cancel();
            root.removeView(old);
        }
        Panel p = new Panel(kind, returnFocus);
        p.fill = fill;
        p.fromBar = anchor != null && topItems.contains(anchor) && topItems.contains(returnFocus);
        Bitmap shot = snapshot(4);
        int w = dp(widthDp), screenW = root.getWidth(), screenH = root.getHeight();
        FrameLayout.LayoutParams lp;
        if (anchor == null) {
            lp = new FrameLayout.LayoutParams(w, screenH - dp(48), Gravity.TOP | Gravity.START);
            lp.leftMargin = screenW - w - dp(EDGE);
            lp.topMargin = dp(24);
            p.scroll.getLayoutParams().height = -1;
        } else {
            int[] at = new int[2];
            anchor.getLocationInWindow(at);
            int x = at[0] + anchor.getWidth() / 2 - w / 2;
            x = Math.max(dp(EDGE), Math.min(x, screenW - w - dp(EDGE)));
            int y = at[1] + anchor.getHeight() + dp(12);
            if (y + dp(160) > screenH) y = Math.max(dp(24), at[1] - dp(240));
            lp = new FrameLayout.LayoutParams(w, -2, Gravity.TOP | Gravity.START);
            lp.leftMargin = x;
            lp.topMargin = y;
            ((HomeScrollView) p.scroll).max = screenH - y - dp(24);
        }
        root.addView(p.view, lp);
        panel = p;
        // How bright it is behind where the panel sits decides the glass's veil and the text colour.
        float sx = shot.getWidth() / (float) Math.max(1, screenW), sy = shot.getHeight() / (float) Math.max(1, screenH);
        int ph = Math.min(screenH - lp.topMargin, dp(360));
        boolean bright = Ui.brightness(shot, Math.round(lp.leftMargin * sx), Math.round(lp.topMargin * sy),
                Math.round(w * sx), Math.round(ph * sy)) > 0.55f;
        setInk(bright);
        p.view.lightGlass(bright);
        p.view.setBackdrop(Ui.clearBlur(shot));
        fill.accept(p);
        p.select(p.fromBar ? -1 : 0);
        // A fade only: sliding it in as a frozen layer drew the glass where the panel started and then
        // jumped it to where it ended up.
        p.view.setAlpha(0f);
        p.view.animate().alpha(1f).setInterpolator(Ui.EASE).setDuration(200).start();
        return p;
    }

    private void closePanel(boolean restoreFocus) {
        Panel p = panel;
        if (p == null) return;
        panel = null;
        if (p.onClose != null) p.onClose.run();
        p.view.animate().alpha(0f).setInterpolator(Ui.EASE).setDuration(160)
                .withEndAction(() -> root.removeView(p.view)).start();
        if (restoreFocus && p.returnFocus != null && p.returnFocus.isAttachedToWindow()) p.returnFocus.requestFocus();
        else if (restoreFocus) focusContent();
    }

    // ---- Recent apps (Home twice)

    private void openRecents() {
        if (recents != null) return;
        if (panel != null) closePanel(false);
        Bitmap backdrop = Ui.blur(snapshot(), 0f);
        recents = new Recents(this, new Recents.Host() {
            @Override public App app(String pkg) { return apps.get(pkg); }
            @Override public void open(App a) { launchApp(a); }
            @Override public void dismissed() { closeRecents(); }
        }, prefs.raw(), backdrop);
        root.addView(recents, new FrameLayout.LayoutParams(-1, -1));
        recents.setAlpha(0f);
        recents.animate().alpha(1f).setInterpolator(Ui.EASE).setDuration(180).start();
    }

    private void closeRecents() {
        Recents r = recents;
        if (r == null) return;
        recents = null;
        r.animate().alpha(0f).setInterpolator(Ui.EASE).setDuration(140).withEndAction(() -> root.removeView(r)).start();
        focusContent();
    }

    /** A 1/8-scale picture of the screen, for the panel's blur. */
    private Bitmap snapshot() { return snapshot(8); }

    /** A picture of the screen at 1/scale of its size. */
    private Bitmap snapshot(int scale) {
        int w = Math.max(1, root.getWidth() / scale), h = Math.max(1, root.getHeight() / scale);
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(w / (float) root.getWidth(), h / (float) root.getHeight());
        root.draw(c);
        return b;
    }

    // ---- Wi-Fi

    private BroadcastReceiver scanReceiver;

    private void openWifi() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        Panel p = openPanel("wifi", wifiBtn, 320, x -> fillWifi(x, wm));
        try { wm.startScan(); } catch (RuntimeException ignored) { }
        scanReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { if (panel == p) p.refill(); }
        };
        registerReceiver(scanReceiver, new IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION));
        p.onClose = () -> { unregisterReceiver(scanReceiver); scanReceiver = null; };
    }

    private void fillWifi(Panel p, WifiManager wm) {
        Runnable settings = () -> { closePanel(false); launch(new Intent(Settings.ACTION_WIFI_SETTINGS)); };
        p.header("Wi-Fi", wm.isWifiEnabled() ? "On" : "Off");
        p.toggle("Wi-Fi", wm::isWifiEnabled, on -> runShell("cmd wifi set-wifi-enabled " + (on ? "enabled" : "disabled"),
                () -> handler.postDelayed(() -> { if (panel == p) p.refill(); updateWifiIcon(); }, 1500)));
        WifiInfo info = wm.getConnectionInfo();
        String current = info == null || info.getNetworkId() == -1 ? null : ssid(info.getSSID());
        if (current != null) {
            String band = info.getFrequency() >= 5000 ? "5 GHz" : "2.4 GHz";
            p.row(wifiLevelIcon(wm, info.getRssi()), current, band, R.drawable.ic_check, settings);
        } else {
            p.row(R.drawable.ic_wifi_0, wm.isWifiEnabled() ? "Not connected" : "Wi-Fi is off", null, 0, settings);
        }
        List<ScanResult> others = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (current != null) seen.add(current);
        List<ScanResult> results;
        try { results = wm.getScanResults(); } catch (SecurityException e) { results = new ArrayList<>(); }
        Collections.sort(results, (a, b) -> Integer.compare(b.level, a.level));
        for (ScanResult r : results) {
            String name = r.SSID;
            if (name == null || name.isEmpty() || !seen.add(name)) continue;
            others.add(r);
            if (others.size() == 6) break;
        }
        if (!others.isEmpty()) {
            p.section("Other networks");
            for (ScanResult r : others) {
                boolean locked = r.capabilities != null && (r.capabilities.contains("WPA") || r.capabilities.contains("WEP") || r.capabilities.contains("SAE"));
                p.row(wifiLevelIcon(wm, r.level), r.SSID, null, locked ? R.drawable.ic_lock : 0, settings);
            }
        }
        p.gap();
        p.row(0, "Wi-Fi settings", null, R.drawable.ic_chevron, settings);
    }

    private static String ssid(String raw) {
        if (raw == null || raw.contains("unknown ssid")) return "Wi-Fi";
        return raw.replace("\"", "");
    }

    private int wifiLevelIcon(WifiManager wm, int rssi) {
        // Android 11 on says how many levels the TV has; before that, five.
        int max, lvl;
        if (Build.VERSION.SDK_INT >= 30) { max = Math.max(1, wm.getMaxSignalLevel()); lvl = wm.calculateSignalLevel(rssi); }
        else { max = 4; lvl = WifiManager.calculateSignalLevel(rssi, 5); }
        int bars = 1 + Math.round(2f * lvl / max);
        return bars >= 3 ? R.drawable.ic_wifi_3 : bars == 2 ? R.drawable.ic_wifi_2 : R.drawable.ic_wifi_1;
    }

    private void updateWifiIcon() {
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        WifiInfo info = wm == null ? null : wm.getConnectionInfo();
        wifiBtn.setImageResource(info == null || info.getNetworkId() == -1 ? R.drawable.ic_wifi_0 : wifiLevelIcon(wm, info.getRssi()));
    }

    // ---- Bluetooth

    private void openBluetooth() {
        openPanel("bluetooth", btBtn, 320, this::fillBluetooth);
    }

    private void fillBluetooth(Panel p) {
        Runnable settings = () -> { closePanel(false); launch(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); };
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        boolean on = bt != null && bt.isEnabled();
        p.header("Bluetooth", bt == null ? "Unavailable" : on ? "On" : "Off");
        if (bt != null) p.toggle("Bluetooth", bt::isEnabled, want -> runShell("svc bluetooth " + (want ? "enable" : "disable"),
                () -> handler.postDelayed(() -> { if (panel == p) p.refill(); }, 2000)));
        if (on) p.note("Off also disconnects a Bluetooth remote; turn it back on with the TV's buttons or Settings.");
        if (!bluetoothAllowed()) {
            p.note("BeeshTV needs permission to see your paired devices.");
            p.row(0, "Allow", null, R.drawable.ic_chevron, this::requestBluetooth);
            p.gap();
            p.row(0, "Bluetooth settings", null, R.drawable.ic_chevron, settings);
            return;
        }
        List<BluetoothDevice> devices = new ArrayList<>();
        try { if (on) devices.addAll(bt.getBondedDevices()); } catch (SecurityException ignored) { }
        Collections.sort(devices, (a, b) -> Boolean.compare(connected(b), connected(a)));
        if (!devices.isEmpty()) p.section("Devices");
        for (BluetoothDevice d : devices) {
            String name = d.getName() == null ? d.getAddress() : d.getName();
            p.row(deviceIcon(d, name), name, connected(d) ? "Connected" : "Not connected", 0, settings);
        }
        if (devices.isEmpty()) p.note(on ? "No paired devices" : "Bluetooth is off");
        p.gap();
        p.row(0, "Pair new device", null, R.drawable.ic_chevron, settings);
    }

    private static boolean connected(BluetoothDevice d) {
        try {
            return (Boolean) d.getClass().getMethod("isConnected").invoke(d);
        } catch (Exception e) {
            return false;
        }
    }

    private static int deviceIcon(BluetoothDevice d, String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.contains("controller") || n.contains("gamepad") || n.contains("xbox") || n.contains("dualsense")
                || n.contains("dualshock")) return R.drawable.ic_gamepad;
        BluetoothClass c = d.getBluetoothClass();
        int major = c == null ? 0 : c.getMajorDeviceClass();
        if (major == BluetoothClass.Device.Major.AUDIO_VIDEO) return R.drawable.ic_headphones;
        if (major == BluetoothClass.Device.Major.PERIPHERAL || n.contains("remote")) return R.drawable.ic_remote;
        return R.drawable.ic_bluetooth;
    }

    // ---- Inputs panel

    private void openInputs() {
        View anchor = inputsBtn.getVisibility() == View.VISIBLE ? inputsBtn : settingsBtn;
        openPanel("inputs", anchor, 260, this::fillInputs);
    }

    private void fillInputs(Panel p) {
        p.header("Inputs", null);
        for (Input in : inputs()) {
            p.row(in.id == null ? R.drawable.ic_home : R.drawable.ic_input, in.label, null, 0,
                    () -> { closePanel(false); switchInput(in); });
        }
    }

    // ---- Notifications

    private void updateBadge() {
        bellBtn.badge = !NotificationsService.visible().isEmpty();
        bellBtn.invalidate();
    }

    private void openNotifications() {
        openPanel("notifications", bellBtn, 380, this::fillNotifications);
    }

    private void fillNotifications(Panel p) {
        List<StatusBarNotification> list = NotificationsService.visible();
        p.header("Notifications", list.isEmpty() ? null : String.valueOf(list.size()));
        if (!NotificationsService.connected()) {
            p.note("Notification access is off. Allow BEESH Launcher under "
                    + "Settings → Apps → Special app access → Notification access.");
            p.row(0, "Open settings", null, R.drawable.ic_chevron, () -> { closePanel(false); openListenerSettings(); });
            return;
        }
        if (list.isEmpty()) { p.note("No new notifications"); return; }
        p.row(0, "Clear all", null, 0, () -> { NotificationsService.clearAll(); closePanel(true); });
        p.gap();
        PackageManager pm = getPackageManager();
        long now = System.currentTimeMillis();
        for (StatusBarNotification n : list) {
            Notification no = n.getNotification();
            CharSequence title = no.extras.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = no.extras.getCharSequence(Notification.EXTRA_TEXT);
            Drawable icon;
            String appName;
            try {
                icon = pm.getApplicationIcon(n.getPackageName());
                appName = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(n.getPackageName(), 0)));
            } catch (PackageManager.NameNotFoundException e) {
                icon = getDrawable(R.drawable.ic_bell);
                appName = n.getPackageName();
            }
            String head = title == null || title.length() == 0 ? appName : title.toString();
            String body = text == null || text.length() == 0 ? appName : text.toString();
            String when = String.valueOf(DateUtils.getRelativeTimeSpanString(n.getPostTime(), now, DateUtils.MINUTE_IN_MILLIS,
                    DateUtils.FORMAT_ABBREV_RELATIVE));
            p.notice(icon, head, body, when, () -> {
                closePanel(false);
                PendingIntent pi = no.contentIntent;
                try { if (pi != null) pi.send(); } catch (PendingIntent.CanceledException ignored) { }
                if ((no.flags & Notification.FLAG_AUTO_CANCEL) != 0) NotificationsService.dismiss(n);
            });
        }
    }

    // ---- Settings and About

    private void openSettings() {
        openPanel("settings", settingsBtn, 380, this::fillSettings);
    }

    /** One row per page, each with what it's set to now. */
    private void fillSettings(Panel p) {
        p.header("Settings", null);
        p.row(R.drawable.ic_settings, "TV settings", null, R.drawable.ic_chevron,
                () -> { closePanel(false); launch(new Intent(Settings.ACTION_SETTINGS)); });
        p.gap();
        p.row(R.drawable.ic_grid, "Look", Prefs.LAYOUTS[prefs.layout()] + " · " + Prefs.SIZES[prefs.iconSize()],
                R.drawable.ic_chevron, () -> openPage("look", this::fillLook));
        String[] wall = Wallpapers.chosen(this, prefs);
        p.row(R.drawable.ic_w_sun, "Wallpaper", wall == null ? null : wall[0], R.drawable.ic_chevron,
                () -> openPage("wallpaper", this::fillWallpaper));
        p.row(R.drawable.ic_w_moon, "World clock", prefs.cityName(0), R.drawable.ic_chevron,
                () -> openPage("clock", this::fillClock));
        p.row(R.drawable.ic_update, "Updates", updateSummary(), R.drawable.ic_chevron,
                () -> openPage("updates", this::fillUpdates));
        int suiteHave = Suite.APPS.length - suite.missing().size();
        p.row(R.drawable.ic_suite, "BEESH TV Suite", suiteHave == Suite.APPS.length ? "All installed"
                : suiteHave + " of " + Suite.APPS.length + " installed", R.drawable.ic_chevron, this::openSuite);
        p.row(R.drawable.ic_lock, "Permissions", setupComplete() ? "All set" : "Needs attention", R.drawable.ic_chevron,
                this::openSetup);
        p.row(R.drawable.ic_info, "About", null, R.drawable.ic_chevron, this::openAbout);
    }

    private void openPage(String kind, Consumer<Panel> fill) {
        Panel page = openPanel(kind, settingsBtn, 380, p -> {
            fill.accept(p);
            p.gap();
            p.row(0, "Back to Settings", null, R.drawable.ic_chevron, this::openSettings);
        });
        page.back = this::openSettings;
        // A page is a step inside Settings, not the bar's menu: its first row is ready to use.
        page.fromBar = false;
        page.select(0);
    }

    private void fillLook(Panel p) {
        p.header("Look", null);
        p.value("Layout", () -> Prefs.LAYOUTS[prefs.layout()], d -> {
            prefs.setLayout(prefs.layout() + d);
            relayout();
            // The spacing rows are only there for Tiles.
            if (panel != null && "look".equals(panel.kind)) panel.refill();
        });
        p.value("Icon size", () -> Prefs.SIZES[prefs.iconSize()], d -> {
            prefs.setIconSize(prefs.iconSize() + d);
            relayout();
        });
        if (prefs.layout() == Prefs.TILES) {
            p.value("Spacing across", () -> prefs.tileGapX() + " dp",
                    d -> { prefs.setTileGapX(Prefs.nextOf(Prefs.TILE_GAPS, prefs.tileGapX(), d)); relayout(); });
            p.value("Spacing down", () -> prefs.tileGapY() + " dp",
                    d -> { prefs.setTileGapY(Prefs.nextOf(Prefs.TILE_GAPS, prefs.tileGapY(), d)); relayout(); });
        }
    }

    private void fillWallpaper(Panel p) {
        p.header("Wallpaper", null);
        p.value("Photo", () -> { String[] w = Wallpapers.chosen(this, prefs); return w == null ? "" : w[0]; }, d -> {
            int n = Math.max(1, Wallpapers.available(this).size());
            prefs.setWallpaper(Math.floorMod(prefs.wallpaper() + d, n));
            showChosenWallpaper();
        });
        p.note("Built into the launcher; it stays until you pick another.");
    }

    private void fillClock(Panel p) {
        p.header("World clock", null);
        p.value("City", () -> prefs.cityName(0), d -> { prefs.stepCity(0, d); applyClocks(); refreshWeather(true); });
    }

    /** The same words as BEESH Browser's Updates page. */
    private String updateSummary() {
        if (Updater.PLAY) return "From Google Play";
        switch (updater.state()) {
            case CHECKING: return "Checking";
            case DOWNLOADING: return "Downloading " + updater.progress() + "%";
            case READY: return updater.latest() + " ready to install";
            case UP_TO_DATE: return "Up to date";
            case FAILED: return updater.error();
            default: return "Not checked yet";
        }
    }

    /** Laid out the same as BEESH Browser's Updates page. */
    private void fillUpdates(Panel p) {
        p.header("Updates", null);
        Updater.State st = updater.state();
        p.row(0, "Version", updater.installed(), 0, null);
        if (Updater.PLAY) {
            p.note("Google Play keeps BeeshTV up to date, along with your other apps.");
            return;
        }
        p.row(0, "Status", updateSummary(), 0, null);
        if (st == Updater.State.READY || st == Updater.State.IDLE && updater.latest() != null
                && Updater.isNewer(updater.latest(), updater.installed())) {
            p.row(R.drawable.ic_update, "Download and install " + updater.latest(), null, R.drawable.ic_chevron,
                    () -> { closePanel(false); installUpdate(); });
        }
        p.row(0, "Check for updates", null, 0, () -> updater.check(true));
        p.toggle("Download updates automatically", updater::autoDownload, updater::setAutoDownload);
        if (!updater.canInstall()) p.row(0, "Allow installing updates", "Allow", R.drawable.ic_chevron,
                () -> launch(updater.installPermissionScreen()));
        p.note("New versions come from github.com/" + Updater.REPO + ". The TV asks you to confirm before "
                + "it installs one.");
    }

    /** Rebuilds Home in the new layout behind the open Settings panel, back at the top. */
    private void relayout() {
        lastPos = null;
        buildPages();
        homeScroll.scrollTo(0, 0);
    }

    private void openAbout() {
        openPanel("about", settingsBtn, 380, this::fillAbout);
    }

    private void fillAbout(Panel p) {
        String version = "";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) { }
        p.header("BEESH Launcher", "Version " + version);
        p.note("A quiet home screen for Android TV: your apps, the time where your people are, and a "
                + "landscape that changes with the time of day.");
        p.row(0, "Made by Bishwo Bhusal", "github.com/bishwofic", R.drawable.ic_chevron, () -> {
            closePanel(false);
            launch(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/bishwofic")));
        });

        p.section("This TV");
        String maker = Build.MANUFACTURER.isEmpty() ? "" : Character.toUpperCase(Build.MANUFACTURER.charAt(0)) + Build.MANUFACTURER.substring(1);
        p.row(0, "Model", maker + " " + Build.MODEL.replace('_', ' '), 0, null);
        p.row(0, "Android", Build.VERSION.RELEASE, 0, null);
        p.row(0, "Memory", ramText(), 0, null);
        p.row(0, "Apps", String.valueOf(apps.size()), 0, null);

        p.section("Credits");
        p.row(0, "Photos", "wallhaven.cc", 0, null);
        p.row(0, "Weather", "Open-Meteo.com", 0, null);
        p.row(0, "Typeface", "Schibsted Grotesk", 0, null);
        p.gap();
        p.row(0, "Back to Settings", null, R.drawable.ic_chevron, this::openSettings);
    }

    // ---- First run: permissions and Home

    static final int REQ_LOCATION = 41, REQ_HOME = 42, REQ_BLUETOOTH = 43;

    private boolean hasLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean locationOn() {
        LocationManager lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        return lm != null && lm.isLocationEnabled();
    }

    private boolean notificationsAllowed() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        return nm != null && nm.isNotificationListenerAccessGranted(new ComponentName(this, NotificationsService.class));
    }

    private boolean isHome() {
        // Roles are Android 10 on; before that, whichever app answers Home is the Home app.
        RoleManager rm = Build.VERSION.SDK_INT >= 29 ? getSystemService(RoleManager.class) : null;
        if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) return rm.isRoleHeld(RoleManager.ROLE_HOME);
        ResolveInfo r = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY);
        return r != null && getPackageName().equals(r.activityInfo.packageName);
    }

    /** Home goes to BeeshTV: it's the Home app and, where Google TV would take it back, the guard is on. */
    private boolean homeKept() {
        return isHome() && (!HomeGuard.stockEnabled(this) || HomeGuard.enabled(this));
    }

    private boolean setupComplete() {
        return hasLocation() && locationOn() && notificationsAllowed() && homeKept() && updater.canInstall()
                && bluetoothAllowed() && Recents.allowed(this);
    }

    /** Paired devices and their names need this from Android 12 on. */
    private boolean bluetoothAllowed() {
        return Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestBluetooth() {
        if (Build.VERSION.SDK_INT >= 31) requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BLUETOOTH);
    }

    private void openSetup() {
        openPanel("setup", settingsBtn, 400, this::fillSetup);
    }

    /** What the launcher needs, each with its state; selecting one opens the TV's own screen for it. */
    private void fillSetup(Panel p) {
        p.header("Set up BeeshTV", null);
        p.note("Allow these so the weather, Wi-Fi panel and notifications work. Each opens the TV's own "
                + "screen; press Back to come back here. The time zone comes from the TV.");
        boolean loc = hasLocation(), on = locationOn(), notes = notificationsAllowed(), home = isHome();
        p.row(0, "Location, for local weather", loc ? "Allowed" : "Allow", loc ? R.drawable.ic_check : R.drawable.ic_chevron,
                loc ? null : () -> requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION));
        if (loc && !on) p.row(0, "Turn Location on", "Off", R.drawable.ic_chevron, () -> {
            if (!launch(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))) launch(new Intent(Settings.ACTION_SETTINGS));
        });
        p.row(0, "Notifications, for the bell", notes ? "Allowed" : "Allow", notes ? R.drawable.ic_check : R.drawable.ic_chevron,
                notes ? null : this::openListenerSettings);
        boolean bt = bluetoothAllowed();
        p.row(0, "Bluetooth, for paired devices", bt ? "Allowed" : "Allow", bt ? R.drawable.ic_check : R.drawable.ic_chevron,
                bt ? null : this::requestBluetooth);
        boolean usage = Recents.allowed(this);
        p.row(0, "Usage access, for recent apps", usage ? "Allowed" : "Allow", usage ? R.drawable.ic_check : R.drawable.ic_chevron,
                usage ? null : () -> { if (!launch(Recents.permissionScreen(this))) launch(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); });
        p.row(0, "Use as Home screen", home ? "Yes" : "Set", home ? R.drawable.ic_check : R.drawable.ic_chevron,
                home ? null : this::requestHome);
        if (HomeGuard.stockEnabled(this)) {
            boolean guard = HomeGuard.enabled(this);
            p.row(0, "Keep the Home button", guard ? "On" : "Turn on", guard ? R.drawable.ic_check : R.drawable.ic_chevron,
                    guard ? null : this::openAccessibilitySettings);
            if (!guard) p.note("Google TV takes the Home button back for its own home screen. This uses an "
                    + "accessibility service that only catches the Home key: it reads nothing on screen and sends "
                    + "nothing anywhere. In the list that opens, choose " + getString(R.string.home_guard_label)
                    + " and turn it on. If the TV says the setting is restricted, open App info for BeeshTV, allow restricted settings, then try again.");
        }
        if (!Updater.PLAY) {
            boolean installs = updater.canInstall();
            p.row(0, "Install updates from GitHub", installs ? "Allowed" : "Allow", installs ? R.drawable.ic_check : R.drawable.ic_chevron,
                    installs ? null : () -> launch(updater.installPermissionScreen()));
        }
        fillSuite(p);
        p.row(R.drawable.ic_settings, "Open Launcher Settings", null, R.drawable.ic_chevron, this::openSettings);
        p.gap();
        p.row(0, "Done", null, 0, () -> closePanel(true));
    }

    /** The BEESH TV Suite list opened under its row. */
    private boolean suiteOpen;
    /** Where the suite's row is in setup's list, to land on it from Settings. */
    private int suiteRow;

    /** Setup, scrolled to BEESH TV Suite with its list open. */
    private void openSuite() {
        suiteOpen = true;
        openSetup();
        if (panel != null) panel.select(suiteRow);
    }
    /** Suite apps unticked in the list; everything is ticked to begin with. */
    private final java.util.Set<String> suiteSkip = new java.util.HashSet<>();

    /**
     * BEESH TV Suite: the other BEESH apps, offered in setup. Its row opens a list of them, each ticked;
     * Install fetches the ticked ones from GitHub and the TV asks to confirm each.
     */
    private void fillSuite(Panel p) {
        List<Suite.App> missing = suite.missing();
        int total = Suite.APPS.length;
        suiteRow = p.items.size();
        if (missing.isEmpty()) {
            p.row(0, "BEESH TV Suite", "All installed", R.drawable.ic_check, null);
            return;
        }
        p.row(0, "BEESH TV Suite", (total - missing.size()) + " of " + total + " installed",
                suiteOpen ? R.drawable.ic_collapse : R.drawable.ic_expand, () -> { suiteOpen = !suiteOpen; p.refill(); });
        if (suiteOpen) {
            for (Suite.App a : Suite.APPS) {
                boolean have = suite.installed(a), on = have || !suiteSkip.contains(a.pkg);
                p.row(on ? R.drawable.ic_box_checked : R.drawable.ic_box, a.name, have ? "Installed" : null, 0,
                        have ? null : () -> { if (!suiteSkip.remove(a.pkg)) suiteSkip.add(a.pkg); p.refill(); });
            }
        }
        List<Suite.App> picked = new ArrayList<>();
        for (Suite.App a : missing) if (!suiteSkip.contains(a.pkg)) picked.add(a);
        boolean busy = suite.state() == Suite.State.DOWNLOADING || suite.state() == Suite.State.INSTALLING;
        String status = suite.state() == Suite.State.DOWNLOADING ? "Downloading " + suite.current() + " · " + suite.progress() + "%"
                : suite.state() == Suite.State.INSTALLING ? "Installing " + suite.current()
                : suite.state() == Suite.State.FAILED ? suite.error() : null;
        // The Play build can't install apps itself: it opens the first ticked one's Play Store page.
        String label = picked.isEmpty() ? "Nothing ticked"
                : Updater.PLAY ? "Get " + picked.get(0).name + " on Google Play"
                : picked.size() == 1 ? "Install " + picked.get(0).name
                : "Install " + picked.size() + " apps";
        p.row(R.drawable.ic_update, label, status, busy || picked.isEmpty() ? 0 : R.drawable.ic_chevron,
                busy || picked.isEmpty() ? null : () -> {
                    // Installing apps needs the same permission as updates; the TV's switch for it first.
                    if (!Updater.PLAY && !updater.canInstall()) { launch(updater.installPermissionScreen()); return; }
                    suite.install(picked);
                });
    }

    private void openListenerSettings() {
        String component = new ComponentName(this, NotificationsService.class).flattenToString();
        Intent detail = new Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS")
                .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME", component);
        if (launch(detail) || launch(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))) return;
        launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    private void openAccessibilitySettings() {
        if (!launch(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) launch(new Intent(Settings.ACTION_SETTINGS));
    }

    private void requestHome() {
        // Roles are Android 10 on; before that, whichever app answers Home is the Home app.
        RoleManager rm = Build.VERSION.SDK_INT >= 29 ? getSystemService(RoleManager.class) : null;
        try {
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME)) {
                startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_HOME), REQ_HOME);
                return;
            }
        } catch (RuntimeException ignored) { }
        if (!launch(new Intent(Settings.ACTION_HOME_SETTINGS))) launch(new Intent(Settings.ACTION_SETTINGS));
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_BLUETOOTH) {
            if (panel != null && ("setup".equals(panel.kind) || "bluetooth".equals(panel.kind))) panel.refill();
            return;
        }
        if (code != REQ_LOCATION) return;
        // Now that location is allowed, find where the TV is and fetch its weather.
        here.forceRefresh(() -> { applyClocks(); refreshWeather(true); });
        if (panel != null && "setup".equals(panel.kind)) panel.refill();
    }

    // ---- Per-tile menu

    private void openItemMenu(View anchor, boolean fromLongPress) {
        Object tag = anchor.getTag();
        Panel p;
        if (tag instanceof Input) {
            Input in = (Input) tag;
            p = openPanel("input", anchor, 240, x -> {
                x.header(in.label, null);
                x.row(0, "Switch to " + in.label, null, 0, () -> { closePanel(false); switchInput(in); });
                x.row(0, "Rename", null, R.drawable.ic_chevron, () -> openRename(in, anchor));
            });
        } else {
            App app = (App) tag;
            int[] pos = cardPos.get(anchor);
            boolean inYours = prefs.favourites().contains(app.pkg);
            boolean onHomeYours = page == 0 && pos != null && pos[0] == SEC_YOURS;
            p = openPanel("app", anchor, 240, x -> {
                x.header(app.label, null);
                x.row(0, "Open", null, 0, () -> { closePanel(false); launchApp(app); });
                if (onHomeYours) {
                    x.row(0, "Move left", null, 0, () -> moveFavourite(app, -1));
                    x.row(0, "Move right", null, 0, () -> moveFavourite(app, 1));
                }
                x.row(0, inYours ? "Move to Other apps" : "Move to Your apps", null, 0, () -> moveSection(app));
                if (app.removable) x.row(0, "Uninstall", null, 0, () -> {
                    closePanel(false);
                    launch(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + app.pkg)));
                });
                x.row(0, "App info", null, R.drawable.ic_chevron, () -> {
                    closePanel(false);
                    launch(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + app.pkg)));
                });
            });
        }
        p.ignoreNextUp = fromLongPress;
    }

    /** Your apps ⇄ Other apps. Focus follows the app to where it landed. */
    private void moveSection(App app) {
        List<String> f = prefs.favourites();
        boolean toYours = !f.contains(app.pkg);
        if (toYours) f.add(app.pkg); else f.remove(app.pkg);
        prefs.setFavourites(f);
        closePanel(false);
        buildPages();
        if (page == 1) { lastRow = Math.max(0, rowApps.indexOf(app)); focusContent(); return; }
        Section s = sections.get(toYours ? SEC_YOURS : SEC_OTHER);
        for (View v : s.cards) if (v.getTag() == app) { focusAfterLayout(v); return; }
        focusContent();
    }

    private void moveFavourite(App app, int dir) {
        List<String> f = prefs.favourites();
        // Skip over apps that aren't installed, so every press visibly moves the tile.
        int i = f.indexOf(app.pkg), j = i + dir;
        while (j >= 0 && j < f.size() && !apps.containsKey(f.get(j))) j += dir;
        if (i < 0 || j < 0 || j >= f.size()) return;
        f.remove(i);
        f.add(j, app.pkg);
        prefs.setFavourites(f);
        buildPages();
        for (View v : sections.get(SEC_YOURS).cards) if (v.getTag() == app) { focusAfterLayout(v); break; }
    }

    /** Focus a freshly built tile once it has a position, so scrolling to it lands in the right place. */
    private void focusAfterLayout(View v) {
        lastPos = cardPos.get(v);
        homeList.post(() -> { if (v.isAttachedToWindow()) v.requestFocus(); });
    }

    // ---------------------------------------------------------------- clocks, RAM and weather

    private static CharSequence timeText(Date now, TimeZone tz, boolean is24, float suffix) {
        SimpleDateFormat t = new SimpleDateFormat(is24 ? "H:mm" : "h:mm", Locale.getDefault());
        t.setTimeZone(tz);
        SpannableStringBuilder s = new SpannableStringBuilder(t.format(now));
        if (!is24) {
            SimpleDateFormat a = new SimpleDateFormat("a", Locale.ENGLISH);
            a.setTimeZone(tz);
            int start = s.length();
            s.append(" ").append(a.format(now).toLowerCase(Locale.ROOT));
            s.setSpan(new RelativeSizeSpan(suffix), start, s.length(), 0);
            s.setSpan(new ForegroundColorSpan(Ui.TEXT_2), start, s.length(), 0);
        }
        return s;
    }

    private void updateClocks() {
        Date now = new Date();
        boolean is24 = android.text.format.DateFormat.is24HourFormat(this);
        clock.setText(timeText(now, TimeZone.getDefault(), is24, 0.45f));
        date.setText(new SimpleDateFormat("d MMM, EEE", Locale.getDefault()).format(now));
        String[] c = prefs.city(0);
        if (c != null) worldClock.time.setText(timeText(now, TimeZone.getTimeZone(c[1]), is24, 0.65f));
    }

    /** "0.9/1.8 GB": memory in use out of what Android can use. */
    private String ramText() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        double gb = 1024.0 * 1024 * 1024;
        return String.format(Locale.US, "%.1f/%.1f GB", (mi.totalMem - mi.availMem) / gb, mi.totalMem / gb);
    }

    private void updateRam() {
        if (ram.getVisibility() == View.VISIBLE) ram.setText(ramText());
    }

    private void refreshWeather(boolean force) {
        weather.refreshIfDue(places(), force, this::showWeather);
    }

    /** Index 0 is here (under the main clock), then the world clock when it's on. */
    private void showWeather(Weather.Now[] now) {
        Weather.Now h = now == null || now.length == 0 ? null : now[0];
        if (h != null) ShareProvider.remember(this, null, h);
        localWeatherRow.setVisibility(View.VISIBLE);
        localIcon.setVisibility(h == null ? View.GONE : View.VISIBLE);
        localIcon.setImageDrawable(h == null ? null : getDrawable(Weather.icon(h.code, h.day)));
        localWeather.setText(h == null ? "" : h.temp + "°  ·  ");
        if (prefs.city(0) != null) {
            Weather.Now n = now == null || now.length < 2 ? null : now[1];
            worldClock.icon.setImageDrawable(n == null ? null : getDrawable(Weather.icon(n.code, n.day)));
            worldClock.temp.setText(n == null ? "" : n.temp + "°  " + Weather.label(n.code));
        }
    }

    // ---------------------------------------------------------------- wallpaper

    private ImageView wallpaperLayer() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return v;
    }

    /** The photo chosen under Settings → Wallpaper. */
    private void showChosenWallpaper() {
        String[] w = Wallpapers.chosen(this, prefs);
        if (w != null) showWallpaper(w[1]);
    }

    /** Decode off the main thread, then crossfade the new photo in. */
    private void showWallpaper(String key) {
        if (key == null) return;
        wallKey = key;
        ShareProvider.remember(this, key, null);
        new Thread(() -> {
            Bitmap raw = Wallpapers.decode(this, key);
            // A light blur over the whole photo so the tiles and clock sit forward of it.
            Bitmap full = raw == null ? null : Ui.soften(raw);
            if (raw != null && full != raw) raw.recycle();
            Bitmap shown = null, blurred = null;
            if (full != null) {
                Bitmap small = Bitmap.createScaledBitmap(full, Math.max(1, full.getWidth() / 4), Math.max(1, full.getHeight() / 4), true);
                blurred = Ui.blur(small, 0f);
                if (blurred != small) small.recycle();
                android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
                shown = Vignette.bake(full, dm.widthPixels, dm.heightPixels);
                if (shown != full) full.recycle();
            }
            Bitmap b = shown, bb = blurred;
            runOnUiThread(() -> { wallBlur = bb; applyBlur(); repaintPills(); crossfade(b); });
        }).start();
    }

    private void repaintPills() {
        for (Section sec : sections) for (View v : sec.cards) if (v instanceof Pill) v.invalidate();
    }

    private void crossfade(Bitmap bm) {
        if (bm == null || isDestroyed()) return;
        ImageView old = wallFront;
        wallFront = wallBack;
        wallBack = old;
        root.removeView(wallFront);
        root.addView(wallFront, 1, new FrameLayout.LayoutParams(-1, -1));
        wallFront.setImageBitmap(bm);
        wallFront.setAlpha(0f);
        // No layer: a lone ImageView fades the same without one, and a full-screen layer stays in the
        // GPU's cache long after the fade (8 MB at 1080p).
        wallFront.animate().alpha(1f).setDuration(firstWallpaper ? 500 : 1600).setInterpolator(Ui.EASE)
                .withEndAction(() -> {
                    wallBack.setImageDrawable(null);
                    // The photo covers the whole screen now: the plain colour under it needn't be painted.
                    root.setBackground(null);
                    getWindow().setBackgroundDrawable(null);
                    // A panel open over it (Settings → Wallpaper) shows the new photo through its glass.
                    refreshPanelGlass();
                }).start();
        firstWallpaper = false;
    }

    /**
     * The open panel's glass is a picture of what's behind it; when that changes (a new wallpaper),
     * take it again, and switch the text between dark and white if the brightness behind has flipped.
     */
    private void refreshPanelGlass() {
        Panel p = panel;
        if (p == null || root.getWidth() == 0 || p.view.getWidth() == 0) return;
        p.view.setVisibility(View.INVISIBLE);
        Bitmap shot = snapshot(4);
        p.view.setVisibility(View.VISIBLE);
        float sx = shot.getWidth() / (float) root.getWidth(), sy = shot.getHeight() / (float) root.getHeight();
        boolean bright = Ui.brightness(shot, Math.round(p.view.getLeft() * sx), Math.round(p.view.getTop() * sy),
                Math.round(p.view.getWidth() * sx), Math.round(p.view.getHeight() * sy)) > 0.55f;
        boolean wasBright = !inkLight;
        p.view.lightGlass(bright);
        p.view.setBackdrop(Ui.clearBlur(shot));
        if (bright != wasBright) {
            setInk(bright);
            p.refill();
        }
    }

    // ---------------------------------------------------------------- entrance and helpers

    private void playEntrance() {
        View[] parts = {topBar, homeBox};
        for (int i = 0; i < parts.length; i++) {
            View v = parts[i];
            v.setAlpha(0f);
            v.setTranslationY(dp(10));
            v.animate().alpha(1f).translationY(0).setInterpolator(Ui.EASE).setDuration(500)
                    .setStartDelay(80 + i * 80L).withLayer().start();
        }
    }

    private void launchApp(App app) {
        // BeeshTV's own tile: it's already open, so show setup instead.
        if (getPackageName().equals(app.pkg)) { openSetup(); return; }
        launch(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                .setComponent(app.component).addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    private boolean launch(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private void openPackage(String pkg) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) launch(i);
    }

    private ViewOutlineProvider roundOutline(float radiusDp) {
        float r = dp(radiusDp);
        return new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), r); }
        };
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private static FrameLayout.LayoutParams lp(int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static LinearLayout.LayoutParams llp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    /** A container with a fixed height-to-width ratio. */
    static final class AspectFrame extends FrameLayout {
        private final float ratio;
        private final int extra;
        AspectFrame(Context c, float ratio, int extra) { super(c); this.ratio = ratio; this.extra = extra; }
        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(Math.round(width * ratio) + extra, MeasureSpec.EXACTLY));
        }
    }

    /**
     * ScrollView that never auto-scrolls to focus (we scroll ourselves), can cap its height, and can fade
     * its content out towards the top edge once it has scrolled, so rows slip under the menu bar.
     */
    static class HomeScrollView extends ScrollView {
        int max = Integer.MAX_VALUE;
        private int fadeStart, fadeEnd;
        private Paint fadePaint;
        private LinearGradient fadeShader;
        private final Matrix fadeMatrix = new Matrix();
        /** The photo on screen behind this view, at the same place; the fade paints it back over rows. */
        java.util.function.Supplier<ImageView> photo;
        private Bitmap photoBitmap;
        private Matrix photoMatrix;
        private final Paint photoPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private ComposeShader photoShader;
        HomeScrollView(Context c) { super(c); }

        /** Fully hidden above solidUntil, fading back in by clearAt (both from the top edge). */
        void fadeUnder(int solidUntil, int clearAt) {
            fadeStart = solidUntil;
            fadeEnd = clearAt;
            fadeShader = new LinearGradient(0, solidUntil, 0, clearAt, 0xFF000000, 0x00000000, Shader.TileMode.CLAMP);
            fadePaint = new Paint();
            fadePaint.setShader(fadeShader);
            fadePaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
        }

        @Override protected void dispatchDraw(Canvas c) {
            int y = getScrollY(), w = getWidth();
            if (fadeEnd <= 0 || y <= 0) { super.dispatchDraw(c); return; }
            // The rows as usual, then the photo's own strip over the band, solid at the top and clearing
            // downwards: the rows fade into the photo in one pass, with no offscreen layer.
            if (photoUnder()) {
                super.dispatchDraw(c);
                // In the screen's own coordinates, where the photo is.
                int save = c.save();
                c.translate(0, y);
                c.drawRect(0, 0, w, fadeEnd, photoPaint);
                c.restoreToCount(save);
                return;
            }
            // Below the band: draw as usual. Inside it: draw into a small layer and erase towards the top.
            c.save();
            c.clipRect(-w, y + fadeEnd, 2 * w, y + getHeight() + w);
            super.dispatchDraw(c);
            c.restore();
            int sc = c.saveLayer(0, y, w, y + fadeEnd, null);
            super.dispatchDraw(c);
            fadeMatrix.setTranslate(0, y);
            fadeShader.setLocalMatrix(fadeMatrix);
            c.drawRect(0, y, w, y + fadeEnd, fadePaint);
            c.restoreToCount(sc);
        }
        /** Gets the photo's strip ready to paint over the band; false while there's no photo yet. */
        private boolean photoUnder() {
            ImageView v = photo == null ? null : photo.get();
            android.graphics.drawable.Drawable d = v == null ? null : v.getDrawable();
            if (!(d instanceof android.graphics.drawable.BitmapDrawable) || v.getAlpha() < 1f) return false;
            Bitmap b = ((android.graphics.drawable.BitmapDrawable) d).getBitmap();
            Matrix m = v.getImageMatrix();
            if (b != photoBitmap || photoMatrix == null || !photoMatrix.equals(m)) {
                photoBitmap = b;
                photoMatrix = new Matrix(m);
                BitmapShader image = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                image.setLocalMatrix(photoMatrix);
                // Its own gradient: the one for the layer below is moved about as it scrolls.
                LinearGradient keep = new LinearGradient(0, fadeStart, 0, fadeEnd, 0xFF000000, 0x00000000, Shader.TileMode.CLAMP);
                photoShader = new ComposeShader(image, keep, PorterDuff.Mode.DST_IN);
                photoPaint.setShader(photoShader);
            }
            return true;
        }

        @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect r) { return 0; }
        @Override protected void onMeasure(int w, int h) {
            if (max != Integer.MAX_VALUE) h = MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST);
            super.onMeasure(w, h);
        }
    }

    /** An icon button that can show a small dot, for unread notifications. */
    static final class BadgeView extends ImageView {
        boolean badge;
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);

        BadgeView(Context c) {
            super(c);
            dot.setColor(Ui.BLUE);
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (!badge) return;
            float r = Ui.dp(getContext(), 3.5f);
            c.drawCircle(getWidth() * 0.7f, getHeight() * 0.28f, r, dot);
        }
    }
}
