package dev.everpal.test;

import android.app.*;
import android.content.*;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

/** Single activity: home list, full screen stage, and the step runner. */
public class Main extends Activity {
    static final List<Step> STEPS = new ArrayList<>();
    static {
        add("info", "1. Phone info", 30, Sys::info);
        add("cpu", "2. CPU cores and speed", 40, Sys::cpu);
        add("ram", "3. RAM pattern", 90, Sys::ram);
        add("storage", "4. Storage write and read", 180, Sys::storage);
        add("battery", "5. Battery", 20, Sys::battery);
        add("sensors", "6. All sensors", 180, Sense::sensors);
        add("gyrostill", "7. Gyro, phone still", 0, Sense::gyroStill);
        add("gyromove", "8. Gyro, phone moving", 0, Sense::gyroMove);
        add("proxlight", "9. Proximity and light", 0, Sense::proxLight);
        add("gles", "10. OpenGL ES drawing", 60, Gfx::gles);
        add("gpuload", "11. GPU load", 0, Gfx::gpuLoad);
        add("bgmi", "12. Game colour (BGMI surface)", 0, Gfx::bgmi);
        add("vulkan", "13. Vulkan", 90, Gfx::vulkan);
        add("ui", "14. UI animation and blur", 40, Gfx::ui);
        add("decode", "15. Video decode", 300, Media::decode);
        add("encode", "16. Video encode", 180, Media::encode);
        add("video", "17. Video on screen", 0, Media::onScreen);
        add("colours", "18. Display colours", 0, Gfx::colours);
        add("refresh", "19. Refresh rate", 40, Gfx::refresh);
        add("touch", "20. Touch grid", 0, Sense::touchGrid);
        add("multitouch", "21. Five fingers", 0, Sense::multiTouch);
        add("speakermic", "22. Speaker and microphone", 60, Audio::speakerMic);
        add("earpiece", "23. Earpiece", 0, Audio::earpiece);
        add("echo", "24. Call echo", 0, Audio::echo);
        add("extras", "25. Vibration, flash, IR, NFC", 0, Sys::extras);
        add("camera", "26. Cameras", 0, Media::cameras);
        add("finger", "27. Fingerprint", 0, Sys::fingerprint);
        add("wifi", "28. Wi-Fi and internet", 90, Net::wifi);
        add("bluetooth", "29. Bluetooth", 0, Net::bluetooth);
        add("gps", "30. GPS", 0, Net::gps);
        add("sim", "31. SIM and signal", 30, Net::sim);
        add("keystore", "32. Secure key storage", 60, Sys::keystore);
        add("widevine", "33. Widevine (video DRM)", 60, Sys::widevine);
        add("webpage", "34. Heavy web page", 240, Web::heavy);
        add("webvideo", "35. Video in a web page", 0, Web::video);
        add("websites", "36. Heavy websites", 300, Web::sites);
        add("background", "37. Background RAM (run last)", 0, Web::background);
    }
    private static void add(String id, String title, int timeout, Step.Body b) { STEPS.add(new Step(id, title, timeout, b)); }

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    // Process-wide: they outlive an activity that Android recreates.
    static Main top;
    static volatile boolean busy, skip;
    private static volatile Thread stepThread;
    private static volatile String current;
    /** elapsedRealtime of the last onStop, and of the return after it. */
    static volatile long leftAt, backAt;

    /** Home list sections: name, icon, how many steps (STEPS is in this order). */
    private static final Object[][] GROUPS = {
            {"Basics", R.drawable.ic_memory, 5}, {"Sensors", R.drawable.ic_sensors, 4}, {"Graphics", R.drawable.ic_deployed_code, 5},
            {"Video", R.drawable.ic_movie, 3}, {"Screen", R.drawable.ic_palette, 4}, {"Sound", R.drawable.ic_volume_up, 3},
            {"Hardware", R.drawable.ic_fingerprint, 3}, {"Connections", R.drawable.ic_wifi, 4}, {"Security", R.drawable.ic_shield, 2},
            {"Web and memory", R.drawable.ic_language, 4}};
    /** These measure speed, so the loading shape must not animate next to them. */
    private static final Set<String> MEASURED = new HashSet<>(Arrays.asList("cpu", "ram", "storage", "gles", "gpuload", "bgmi", "vulkan",
            "ui", "decode", "encode", "video", "refresh", "webpage", "webvideo", "websites"));

    /** Answers that get the strong colour. An answer that reports a fault never does, so nobody taps it by habit. */
    private static final Set<String> GOOD = new HashSet<>(Arrays.asList("Yes", "Start", "Continue", "Show it", "OK", "Play", "Keep trying"));

    private Ui ui;
    private LinearLayout home, rows, banner, stage, header, panel, buttons, chips;
    private ScrollView homeScroll;
    private FrameLayout root, content;
    private TextView stageTitle, stageCount, message, headline;
    private Ui.Shape hero;
    private Ui.Wave heroWave, stageWave;
    private Step shown;
    private int runAt, runTotal;
    private final Set<String> open = new HashSet<>();
    private final LinkedBlockingQueue<String> answers = new LinkedBlockingQueue<>();

    SharedPreferences prefs() { return getSharedPreferences("p", 0); }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        top = this;
        getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setDecorFitsSystemWindows(false);
        ui = new Ui(this);
        buildViews();
        recover();
        refresh();
        requestPermissions(new String[]{
                android.Manifest.permission.CAMERA, android.Manifest.permission.RECORD_AUDIO,
                android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION,
                android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.READ_PHONE_STATE}, 1);
        autoRun(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); autoRun(i); }

    /** Test hook for build.sh DEBUG=1 builds only: am start ... --es run id[,id] (or "all"). */
    private void autoRun(Intent i) {
        String ids = i.getStringExtra("run");
        if (ids == null || (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        i.removeExtra("run");
        List<Step> l = new ArrayList<>();
        // A step that never ends and ignores interrupts, to prove the timeout.
        if (ids.startsWith("hang")) l.add(new Step("hang", "Hang test", 5, (m, r) -> {
            r.pass("started");
            while (stuck(8000)) { }
            r.pass("late write that must be ignored");
        }));
        if (ids.equals("all")) l.addAll(STEPS);
        else for (String id : ids.split(",")) for (Step s : STEPS) if (s.id.equals(id)) l.add(s);
        if (ids.equals("report")) Report.send(this);
        else run(l, ids.equals("all"));
    }

    private static boolean stuck(long ms) {
        long until = SystemClock.elapsedRealtime() + ms;
        while (SystemClock.elapsedRealtime() < until) try { Thread.sleep(200); } catch (InterruptedException ignored) { }
        return false;
    }

    @Override protected void onStop() { super.onStop(); leftAt = SystemClock.elapsedRealtime(); backAt = 0; }
    @Override protected void onStart() { super.onStart(); top = this; if (leftAt != 0 && backAt == 0) backAt = SystemClock.elapsedRealtime(); }

    @Override public void onConfigurationChanged(android.content.res.Configuration n) {
        super.onConfigurationChanged(n);
        boolean dark = (n.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        if (dark != ui.dark && !busy) recreate();
    }

    boolean has(String permission) { return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED; }

    /* ---------- screens ---------- */

    private static LinearLayout.LayoutParams lp(int w, int h, float weight, int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(left, top, right, bottom);
        return p;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private void buildViews() {
        root = new FrameLayout(this);
        root.setBackgroundColor(ui.surface);

        homeScroll = new ScrollView(this);
        homeScroll.setClipToPadding(false);
        homeScroll.setVerticalScrollBarEnabled(false);
        home = new LinearLayout(this);
        home.setOrientation(LinearLayout.VERTICAL);
        homeScroll.addView(home);
        homeScroll.setOnApplyWindowInsetsListener((v, in) -> {
            Insets s = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(s.left + dp(16), s.top + dp(24), s.right + dp(16), s.bottom + dp(24));
            return in;
        });
        TextView h = ui.text("Everpal Test", 42, 800, ui.on);
        h.setLetterSpacing(-.02f);
        h.setAccessibilityHeading(true);
        home.addView(h, lp(-1, -2, 0, dp(8), 0, dp(8), 0));
        home.addView(ui.text(Build.MODEL + "  \u00b7  Android " + Build.VERSION.RELEASE, 16, 500, ui.onVar), lp(-1, -2, 0, dp(8), 0, dp(8), dp(20)));

        banner = ui.new Box(ui.bad, 28, 28);
        banner.setPadding(dp(20), dp(16), dp(20), dp(16));
        banner.setVisibility(View.GONE);
        home.addView(banner, lp(-1, -2, 0, 0, 0, 0, dp(12)));

        LinearLayout card = ui.new Box(ui.primaryBox, 36, 36);
        card.setPadding(dp(20), dp(20), dp(20), dp(20));
        LinearLayout top = row();
        hero = ui.new Shape(Ui.cookie(12, .045f), ui.primary);
        top.addView(hero, lp(dp(124), dp(124), 0, 0, 0, dp(18), 0));
        headline = ui.text("", 28, 800, ui.onPrimaryBox);
        headline.setLetterSpacing(-.01f);
        top.addView(headline, lp(0, -2, 1, 0, 0, 0, 0));
        card.addView(top);
        heroWave = ui.new Wave(Ui.mix(ui.primaryBox, ui.primary, .3f), ui.primary);
        card.addView(heroWave, lp(-1, -2, 0, 0, dp(18), 0, 0));
        chips = row();
        card.addView(chips, lp(-1, -2, 0, 0, dp(12), 0, 0));
        LinearLayout go = row();
        go.setBaselineAligned(false);
        go.addView(ui.new Btn("Start all", R.drawable.ic_play_arrow, ui.primary, ui.onPrimary, 64, v -> run(STEPS, true)), lp(0, dp(64), 1, 0, 0, dp(8), 0));
        go.addView(ui.new Btn("Report", R.drawable.ic_send, ui.third, ui.onThird, 64, v -> Report.send(this)), lp(0, dp(64), 1, 0, 0, 0, 0));
        card.addView(go, lp(-1, -2, 0, 0, dp(18), 0, 0));
        home.addView(card);
        home.addView(ui.text("Tap Start all and follow the screen, then send the report. The zip holds device info, test results, a few seconds of "
                + "test audio from the microphone, and system logs. No photos.", 14, 400, ui.onVar), lp(-1, -2, 0, dp(12), dp(14), dp(12), dp(16)));

        home.addView(toggle("Open heavy websites", R.drawable.ic_public, "sites", true, 24, 6), lp(-1, -2, 0, 0, 0, 0, dp(2)));
        home.addView(toggle("Root logs in the report", R.drawable.ic_admin_panel_settings, "root", false, 6, 24));
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        home.addView(rows);

        stage = new LinearLayout(this);
        stage.setOrientation(LinearLayout.VERTICAL);
        stage.setBackgroundColor(ui.surface);
        stage.setVisibility(View.GONE);
        header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable hg = new android.graphics.drawable.GradientDrawable();
        hg.setColor(ui.surface);
        hg.setCornerRadii(Ui.radii(0, dp(32)));
        header.setBackground(hg);
        LinearLayout bar = row();
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        stageCount = ui.text("", 14, 600, ui.primary);
        names.addView(stageCount);
        stageTitle = ui.text("", 24, 800, ui.on);
        names.addView(stageTitle);
        bar.addView(names, lp(0, -2, 1, 0, 0, dp(12), 0));
        TextView x = ui.new Btn("Skip", 0, ui.tonal, ui.onTonal, 48, v -> onBackPressed());
        x.setPadding(dp(22), 0, dp(22), 0);
        bar.addView(x);
        header.addView(bar);
        stageWave = ui.new Wave(ui.tonal, ui.primary);
        header.addView(stageWave, lp(-1, -2, 0, 0, dp(10), 0, 0));
        content = new FrameLayout(this);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        message = ui.text("", 18, 500, ui.on);
        message.setGravity(Gravity.CENTER);
        message.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(message);
        buttons = row();
        buttons.setBaselineAligned(false);
        buttons.setPadding(0, dp(18), 0, 0);
        panel.addView(buttons);

        root.addView(homeScroll);
        root.addView(stage, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        hero.spinIn();
    }

    private View toggle(String label, int icon, String key, boolean def, int top, int bottom) {
        CompoundButton s = ui.new Toggle(label, icon, prefs().getBoolean(key, def), top, bottom);
        s.setOnCheckedChangeListener((v, on) -> prefs().edit().putBoolean(key, on).apply());
        return s;
    }

    /** {status, detail} or null if the step never ran. */
    String[] result(String id) {
        String v = prefs().getString("r_" + id, null);
        return v == null ? null : v.split("\n", 2);
    }

    private void save(String id, String[] r) {
        prefs().edit().putString("r_" + id, r[0] + "\n" + r[1]).commit();
    }

    void refresh() {
        Map<String, Integer> n = new HashMap<>();
        for (Step s : STEPS) { String[] r = result(s.id); if (r != null) n.merge(r[0], 1, Integer::sum); }
        int done = 0;
        for (int v : n.values()) done += v;
        int fail = n.getOrDefault("FAIL", 0), warn = n.getOrDefault("WARN", 0), total = STEPS.size();
        hero.label("" + done, "of " + total, ui.onPrimary);
        heroWave.set(done / (float) total);
        headline.setText(done == 0 ? "Ready to test" : fail > 0 ? fail + (fail == 1 ? " problem found" : " problems found")
                : warn > 0 ? warn + (warn == 1 ? " warning" : " warnings") : done < total ? "Good so far" : "All good");
        chips.removeAllViews();
        for (String k : new String[]{"PASS", "WARN", "FAIL", "INFO", "SKIP"}) {
            if (!n.containsKey(k)) continue;
            int[] col = ui.status(k);
            TextView t = ui.text("" + n.get(k), 14, 700, col[1]);
            t.setContentDescription(n.get(k) + " " + k);
            t.setCompoundDrawablesRelative(ui.icon(Ui.icon(k), col[1], 16), null, null, null);
            t.setCompoundDrawablePadding(dp(4));
            t.setPadding(dp(10), dp(6), dp(12), dp(6));
            android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
            g.setColor(col[0]); g.setCornerRadius(dp(16));
            t.setBackground(g);
            chips.addView(t, lp(-2, -2, 0, 0, 0, dp(6), 0));
        }
        rows.removeAllViews();
        int at = 0;
        for (Object[] g : GROUPS) {
            TextView h = ui.text((String) g[0], 18, 700, ui.primary);
            h.setAccessibilityHeading(true);
            rows.addView(h, lp(-1, -2, 0, dp(12), dp(26), dp(12), dp(10)));
            int count = (int) g[2];
            for (int i = 0; i < count; i++) rows.addView(item(STEPS.get(at++), (int) g[1], i == 0, i == count - 1), lp(-1, -2, 0, 0, 0, 0, dp(2)));
        }
    }

    /** "7. Gyro, phone still" without the number. */
    private static String name(Step s) { return s.title.replaceFirst("^\\d+\\. ", ""); }

    /** One test: tap for its details (or to run it the first time), round button to run it. */
    private View item(Step s, int groupIcon, boolean first, boolean last) {
        String[] r = result(s.id);
        int[] col = ui.status(r == null ? null : r[0]);
        LinearLayout b = ui.new Box(ui.box, first ? 24 : 6, last ? 24 : 6);
        LinearLayout line = row();
        line.setPadding(dp(16), dp(10), dp(8), dp(10));
        line.setMinimumHeight(dp(72));
        Ui.Shape badge = ui.new Shape(r == null ? Ui.poly(4, 5) : Ui.shape(r[0]), col[0]).icon(r == null ? groupIcon : Ui.icon(r[0]), col[1], 22);
        line.addView(badge, lp(dp(44), dp(44), 0, 0, 0, dp(16), 0));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.addView(ui.text(name(s), 16, 600, ui.on));
        TextView all = null;
        if (r != null) {
            String sum = "";
            for (String l : r[1].split("\n")) if (sum.isEmpty() || l.startsWith(r[0] + ": ")) { sum = l; if (l.startsWith(r[0] + ": ")) break; }
            sum = sum.replaceFirst("^(FAIL|WARN|SKIP): ", "");
            TextView t = ui.text(sum, 14, 400, ui.onVar);
            t.setSingleLine();
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            names.addView(t);
            all = ui.text(r[1].length() > 3000 ? r[1].substring(0, 3000) + "..." : r[1], 14, 400, ui.onVar);
            all.setPadding(dp(20), 0, dp(20), dp(18));
            all.setLineSpacing(0, 1.15f);
            all.setVisibility(open.contains(s.id) ? View.VISIBLE : View.GONE);
        }
        line.addView(names, lp(0, -2, 1, 0, 0, dp(8), 0));
        View go = ui.new Btn("", r == null ? R.drawable.ic_play_arrow : R.drawable.ic_replay, ui.tonal, ui.onTonal, 48, v -> run(Collections.singletonList(s), false));
        go.setPadding(0, 0, 0, 0);
        go.setContentDescription("Run " + name(s));
        line.addView(go, lp(dp(48), dp(48), 0, 0, 0, 0, 0));
        b.addView(line);
        b.setContentDescription(name(s) + ", " + (r == null ? "not run" : r[0]));
        View detail = all;
        if (detail != null) b.addView(detail);
        b.setOnClickListener(v -> {
            if (detail == null) { run(Collections.singletonList(s), false); return; }
            boolean show = open.add(s.id);
            if (!show) open.remove(s.id);
            android.transition.TransitionManager.beginDelayedTransition(rows, new android.transition.AutoTransition()
                    .setOrdering(android.transition.TransitionSet.ORDERING_TOGETHER).setDuration(250));
            detail.setVisibility(show ? View.VISIBLE : View.GONE);
        });
        return b;
    }

    private void showStage(Step s) {
        shown = s;
        homeScroll.setVisibility(View.GONE);
        stage.setVisibility(View.VISIBLE);
        layout(false);
        stageTitle.setText(name(s));
        boolean many = runTotal > 1;
        stageCount.setText("Test " + runAt + " of " + runTotal);
        stageCount.setVisibility(many ? View.VISIBLE : View.GONE);
        stageWave.setVisibility(many ? View.VISIBLE : View.GONE);
        stageWave.set(runAt / (float) runTotal);
        message.setText("Running...");
        buttons.removeAllViews();
        buttons.setVisibility(View.GONE);
        waiting();
        bars(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** Empty stage: the loading shape. */
    private void waiting() {
        content.removeAllViews();
        content.setBackgroundColor(0);
        stage.setBackgroundColor(ui.surface);
        if (shown == null) return;
        Ui.Shape l = ui.new Shape(Ui.LOADER[0], ui.primary);
        l.load(!MEASURED.contains(shown.id));
        FrameLayout f = new FrameLayout(this);
        Ui.Shape back = ui.new Shape(Ui.cookie(1, 0), ui.primaryBox);
        f.addView(back, new FrameLayout.LayoutParams(-1, -1));
        f.addView(l, new FrameLayout.LayoutParams(dp(104), dp(104), Gravity.CENTER));
        content.addView(f, new FrameLayout.LayoutParams(dp(168), dp(168), Gravity.CENTER));
    }

    private void showHome() {
        shown = null;
        content.removeAllViews();
        stage.setVisibility(View.GONE);
        homeScroll.setVisibility(View.VISIBLE);
        bars(true);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refresh();
        hero.spinIn();
    }

    void bars(boolean visible) {
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (visible) c.show(WindowInsets.Type.systemBars()); else c.hide(WindowInsets.Type.systemBars());
    }

    /**
     * Normal: title, content, then message and buttons below, so nothing is covered.
     * Full: content fills the screen and the message panel floats at the bottom.
     */
    private void layout(boolean full) {
        stage.removeAllViews();
        panel.setVisibility(View.VISIBLE);
        if (content.getParent() != null) ((ViewGroup) content.getParent()).removeView(content);
        if (panel.getParent() != null) ((ViewGroup) panel.getParent()).removeView(panel);
        int cut = dp(36);
        WindowInsets in = root.getRootWindowInsets();
        if (in != null && in.getDisplayCutout() != null) cut = Math.max(dp(8), in.getDisplayCutout().getSafeInsetTop());
        panel.setPadding(dp(20), dp(20), dp(20), dp(full ? 20 : 28));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(ui.boxHigh);
        g.setCornerRadii(Ui.radii(dp(32), full ? dp(32) : 0));
        panel.setBackground(g);
        if (full) {
            FrameLayout f = new FrameLayout(this);
            f.addView(content, new FrameLayout.LayoutParams(-1, -1));
            FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
            p.setMargins(dp(12), 0, dp(12), dp(24));
            f.addView(panel, p);
            stage.addView(f, new LinearLayout.LayoutParams(-1, -1));
        } else {
            header.setPadding(dp(24), cut + dp(8), dp(20), dp(16));
            stage.addView(header);
            stage.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
            stage.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    @Override public void onBackPressed() {
        if (busy) skip = true; else super.onBackPressed();
    }

    /* ---------- runner ---------- */

    void run(List<Step> list, boolean all) {
        if (busy) return;
        busy = true;
        banner.setVisibility(View.GONE);
        prefs().edit().putBoolean("all", all).commit();
        List<Step> todo = new ArrayList<>(list);
        new Thread(() -> {
            try {
                runTotal = todo.size();
                for (int i = 0; i < runTotal; i++) { runAt = i + 1; runOne(todo.get(i)); }
            } finally {
                busy = false;
                prefs().edit().putBoolean("all", false).commit();
                MAIN.post(() -> top.showHome());
            }
        }, "runner").start();
    }

    private void runOne(Step s) {
        Res r = new Res();
        skip = false;
        current = s.id;
        answers.clear();
        // Saved before the step starts: if the app dies in it, the next start finds this.
        prefs().edit().putString("running", s.id).putLong("since", System.currentTimeMillis()).remove("note").commit();
        ui(() -> { showStage(s); return null; });
        Thread t = new Thread(() -> {
            try {
                s.body.run(this, r);
            } catch (InterruptedException | Abort e) {
                // timeout or skip; the runner records it
            } catch (Throwable e) {
                StringWriter w = new StringWriter();
                e.printStackTrace(new PrintWriter(w));
                android.util.Log.e("everpal", s.id, e);
                String trace = w.toString();
                r.fail("crashed: " + (trace.length() > 1500 ? trace.substring(0, 1500) : trace));
            }
        }, "step-" + s.id);
        stepThread = t;
        long start = SystemClock.elapsedRealtime();
        t.start();
        boolean stop = false;
        while (t.isAlive() && !stop) {
            try { t.join(100); } catch (InterruptedException ignored) { }
            if (skip) { r.skip("skipped by the tester"); stop = true; }
            else if (s.timeout > 0 && SystemClock.elapsedRealtime() - start > s.timeout * 1000L) {
                r.fail("no answer after " + s.timeout + " s" + note());
                stop = true;
            }
        }
        String[] out = r.freeze();
        stepThread = null;
        if (t.isAlive()) {
            t.interrupt();
            try { t.join(4000); } catch (InterruptedException ignored) { }   // let finally blocks restore audio, close cameras
        }
        save(s.id, out);
        prefs().edit().remove("running").commit();
        ui(() -> { content.removeAllViews(); getWindow().setAttributes(normal()); return null; });
    }

    private WindowManager.LayoutParams normal() {
        WindowManager.LayoutParams p = getWindow().getAttributes();
        p.preferredDisplayModeId = 0;
        return p;
    }

    /** Extra detail kept across a crash, for example which codec was being used. */
    void note(String s) { prefs().edit().putString("note", s).commit(); }
    private String note() { String n = prefs().getString("note", null); return n == null ? "" : " (while: " + n + ")"; }

    /* ---------- recovery after the app died inside a step ---------- */

    private void recover() {
        SharedPreferences p = prefs();
        String id = p.getString("running", null);
        if (id == null || busy) return;
        Audio.restore(this);
        long since = p.getLong("since", 0);
        String why = "no exit record from Android (phone rebooted or froze?)";
        boolean swiped = false;
        ActivityManager am = getSystemService(ActivityManager.class);
        for (ApplicationExitInfo e : am.getHistoricalProcessExitReasons(getPackageName(), 0, 5)) {
            if (e.getTimestamp() < since - 1000 || !e.getProcessName().equals(getPackageName())) continue;
            swiped = e.getReason() == ApplicationExitInfo.REASON_USER_REQUESTED || e.getReason() == ApplicationExitInfo.REASON_USER_STOPPED;
            why = reason(e.getReason()) + ", status " + e.getStatus() + ", " + e.getDescription()
                    + ", memory pss " + e.getPss() / 1024 + " MB rss " + e.getRss() / 1024 + " MB, after "
                    + Math.max(0, e.getTimestamp() - since) / 1000 + " s";
            try (InputStream in = e.getTraceInputStream()) {
                if (in != null) {
                    File dir = new File(getFilesDir(), "traces");
                    dir.mkdirs();
                    Report.copy(in, new File(dir, "exit-" + id + "-" + e.getTimestamp() + ".bin"));
                }
            } catch (IOException x) { android.util.Log.w("everpal", x); }
            break;
        }
        Res r = new Res();
        String msg = (swiped ? "the app was closed by the user: " : "the app died during this test: ") + why + note();
        if (swiped) r.skip(msg); else r.fail(msg);
        save(id, r.freeze());
        int at = 0;
        while (at < STEPS.size() && !STEPS.get(at).id.equals(id)) at++;
        boolean all = p.getBoolean("all", false);
        p.edit().remove("running").commit();
        if (at >= STEPS.size()) return;
        List<Step> rest = new ArrayList<>(STEPS.subList(at + 1, STEPS.size()));
        banner.removeAllViews();
        banner.addView(ui.text("The app stopped during \"" + name(STEPS.get(at)) + "\"", 18, 700, ui.onBad));
        banner.addView(ui.text("Recorded as " + (swiped ? "SKIP" : "FAIL") + ". " + why, 14, 400, ui.onBad), lp(-1, -2, 0, 0, dp(4), 0, 0));
        banner.setVisibility(View.VISIBLE);
        if (all && !rest.isEmpty())
            banner.addView(ui.new Btn("Continue with the next test", R.drawable.ic_skip_next, ui.onBad, ui.bad, 56, v -> run(rest, true)),
                    lp(-1, -2, 0, 0, dp(14), 0, 0));
    }

    private static String reason(int r) {
        String[] n = {"unknown", "exit self", "signaled", "LOW MEMORY kill", "crash (Java)", "crash (native)", "ANR (not responding)",
                "init failure", "permission change", "excessive resource use", "user requested", "user stopped", "dependency died", "other",
                "freezer", "package state change", "package updated"};
        return r >= 0 && r < n.length ? n[r] : "reason " + r;
    }

    /* ---------- helpers for step threads ---------- */

    static final class Abort extends RuntimeException { }

    /** Stops a skipped or timed-out thread from touching the screen. */
    private void mine() {
        if (Thread.currentThread() != stepThread) throw new Abort();
    }

    <T> T ui(Callable<T> c) {
        try {
            if (Looper.myLooper() == Looper.getMainLooper()) return c.call();
            FutureTask<T> f = new FutureTask<>(c);
            MAIN.post(f);
            return f.get(20, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException("screen thread: " + e, e);
        }
    }

    void ui(Runnable r) { ui(Executors.callable(r, null)); }

    /** Show a message without buttons. */
    void say(String s) {
        mine();
        ui(() -> { message.setText(s); buttons.removeAllViews(); buttons.setVisibility(View.GONE); });
    }

    /** Change the message, keeping buttons. Safe from listeners. */
    void status(String s) {
        MAIN.post(() -> message.setText(s));
    }

    /** Message with buttons. Does not wait; take the answer with await(). */
    void options(String question, String... labels) {
        mine();
        answers.clear();
        ui(() -> {
            message.setText(question);
            buttons.removeAllViews();
            buttons.setVisibility(View.VISIBLE);
            for (int i = 0; i < labels.length; i++) {
                String l = labels[i];
                boolean main = GOOD.contains(l);
                View b = ui.new Btn(l, 0, main ? ui.primary : ui.tonal, main ? ui.onPrimary : ui.onTonal, 56, v -> answers.offer(l));
                b.setPadding(dp(10), dp(8), dp(10), dp(8));
                buttons.addView(b, lp(0, -1, 1, i == 0 ? 0 : dp(6), 0, 0, 0));
            }
        });
    }

    /** Next button label or answer(), or null after ms (0 = forever). */
    String await(long ms) throws InterruptedException {
        mine();
        return ms == 0 ? answers.take() : answers.poll(ms, TimeUnit.MILLISECONDS);
    }

    void answer(String s) { answers.offer(s); }

    String choose(String question, String... labels) throws InterruptedException {
        options(question, labels);
        String a = await(0);
        say("Running...");
        return a;
    }

    /** Yes = true, No = false, Skip = null. */
    Boolean ask(String question) throws InterruptedException {
        String a = choose(question, "Yes", "No", "Skip");
        return a.equals("Skip") ? null : a.equals("Yes");
    }

    void prompt(String s, String button) throws InterruptedException { choose(s, button); }

    /** Put a view on the stage. */
    <T extends View> T show(Callable<T> make) { return show(make, false); }

    <T extends View> T show(Callable<T> make, boolean full) {
        mine();
        return ui(() -> {
            layout(full);
            T v = make.call();
            content.removeAllViews();
            // Black behind a picture, also behind the round corners of the bars next to it.
            content.setBackgroundColor(Color.BLACK);
            stage.setBackgroundColor(Color.BLACK);
            content.addView(v, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            return v;
        });
    }

    /** Hide or show the message panel; every new view shows it again. */
    void panel(boolean visible) { ui(() -> panel.setVisibility(visible ? View.VISIBLE : View.GONE)); }

    void clear() { mine(); ui(() -> { waiting(); layout(false); }); }

    /** Width and height of the content area, after layout. */
    int[] contentSize() throws InterruptedException {
        for (int i = 0; i < 50 && (content.getWidth() == 0 || content.getHeight() == 0); i++) Thread.sleep(20);
        return new int[]{content.getWidth(), content.getHeight()};
    }

    static File wavDir(Context c) {
        File d = new File(c.getFilesDir(), "wav");
        d.mkdirs();
        return d;
    }

    static String time(long ms) { return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(ms)); }
}
