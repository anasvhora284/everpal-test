package dev.everpal.test;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.hardware.*;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import java.util.*;

/** Sensors, gyro, proximity, light, touch. */
final class Sense {
    private static final class Rec implements SensorEventListener {
        final List<double[]> rows = new ArrayList<>();
        public void onSensorChanged(SensorEvent e) {
            double[] v = new double[4];
            v[0] = e.timestamp / 1e9;
            for (int i = 0; i < 3 && i < e.values.length; i++) v[i + 1] = e.values[i];
            synchronized (rows) { if (rows.size() < 100000) rows.add(v); }
        }
        public void onAccuracyChanged(Sensor s, int a) { }
        List<double[]> copy() { synchronized (rows) { return new ArrayList<>(rows); } }
    }

    private static double[] meanStd(List<double[]> l, int c) {
        double s = 0, q = 0;
        for (double[] v : l) s += v[c];
        double mean = s / Math.max(1, l.size());
        for (double[] v : l) q += (v[c] - mean) * (v[c] - mean);
        return new double[]{mean, Math.sqrt(q / Math.max(1, l.size()))};
    }

    static double rate(List<double[]> l) {
        return l.size() < 2 ? 0 : (l.size() - 1) / (l.get(l.size() - 1)[0] - l.get(0)[0]);
    }

    static void sensors(Main m, Res r) throws Exception {
        SensorManager sm = m.getSystemService(SensorManager.class);
        List<Sensor> all = sm.getSensorList(Sensor.TYPE_ALL);
        if (all.isEmpty()) { r.fail("no sensors at all"); return; }
        r.info(all.size() + " sensors");
        HandlerThread ht = new HandlerThread("sensors");
        ht.start();
        int bad = 0, run = 0;
        try {
            for (Sensor s : all) {
                String name = s.getName() + " [" + s.getStringType().replace("android.sensor.", "") + (s.isWakeUpSensor() ? ", wake-up" : "") + "]";
                if (s.getReportingMode() != Sensor.REPORTING_MODE_CONTINUOUS) { r.info(name + ": listed (reports only on events)"); continue; }
                m.say("Sensor " + s.getName() + "...");
                Rec rec = new Rec();
                if (!sm.registerListener(rec, s, SensorManager.SENSOR_DELAY_GAME, new Handler(ht.getLooper()))) {
                    r.info(name + ": Android refused to start it (needs a permission the app does not have?)");
                    continue;
                }
                try { Thread.sleep(2000); } finally { sm.unregisterListener(rec); }
                List<double[]> l = rec.copy();
                run++;
                if (l.isEmpty()) {
                    bad++;
                    // Vendor-private sensors are often not meant for apps.
                    if (s.getType() >= Sensor.TYPE_DEVICE_PRIVATE_BASE) r.warn(name + ": sent no data"); else r.fail(name + ": sent no data");
                    continue;
                }
                StringBuilder b = new StringBuilder(String.format(Locale.US, "%s: %.0f Hz", name, rate(l)));
                for (int c = 1; c <= 3; c++) {
                    double[] ms = meanStd(l, c);
                    b.append(String.format(Locale.US, ", %.3f±%.3f", ms[0], ms[1]));
                }
                r.info(b.toString());
            }
        } finally {
            ht.quit();
        }
        if (run == 0) r.warn("no continuous sensor could be started");
        else if (bad == 0) r.pass("all " + run + " continuous sensors sent data");
    }

    /** Gyro and accelerometer together for ms. */
    private static List<double[]>[] record(Main m, int ms) throws InterruptedException {
        SensorManager sm = m.getSystemService(SensorManager.class);
        Rec gyro = new Rec(), acc = new Rec();
        HandlerThread ht = new HandlerThread("gyro");
        ht.start();
        try {
            Handler h = new Handler(ht.getLooper());
            sm.registerListener(gyro, sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE), 5000, h);
            sm.registerListener(acc, sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), 5000, h);
            for (int left = ms / 1000; left > 0; left--) {
                m.say("Measuring... " + left + " s");
                Thread.sleep(1000);
            }
        } finally {
            sm.unregisterListener(gyro);
            sm.unregisterListener(acc);
            ht.quit();
        }
        @SuppressWarnings("unchecked") List<double[]>[] out = new List[]{gyro.copy(), acc.copy()};
        return out;
    }

    private static boolean haveMotion(Main m, Res r) {
        SensorManager sm = m.getSystemService(SensorManager.class);
        if (sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE) == null) { r.fail("no gyroscope"); return false; }
        if (sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) == null) { r.fail("no accelerometer"); return false; }
        return true;
    }

    static void gyroStill(Main m, Res r) throws Exception {
        if (!haveMotion(m, r)) return;
        m.prompt("Put the phone flat on a table. Tap Start and do not touch it for 6 s.", "Start");
        m.say("Do not touch...");
        Thread.sleep(1000);
        List<double[]>[] d = record(m, 5000);
        List<double[]> g = d[0], a = d[1];
        if (g.size() < 20) { r.fail("gyro sent only " + g.size() + " values in 5 s"); return; }
        if (a.size() < 20) { r.fail("accelerometer sent only " + a.size() + " values in 5 s"); return; }
        double hz = rate(g), dx = meanStd(g, 1)[0], dy = meanStd(g, 2)[0], dz = meanStd(g, 3)[0];
        double grav = 0;
        for (double[] v : a) grav += Math.sqrt(v[1] * v[1] + v[2] * v[2] + v[3] * v[3]);
        grav /= a.size();
        r.info(String.format(Locale.US, "gyro %.0f Hz, drift x %.4f y %.4f z %.4f rad/s, gravity %.2f m/s2", hz, dx, dy, dz, grav));
        boolean ok = true;
        if (grav < 9.3 || grav > 10.3) { r.fail(String.format(Locale.US, "gravity reads %.2f, must be 9.3 to 10.3", grav)); ok = false; }
        if (Math.max(Math.abs(dx), Math.max(Math.abs(dy), Math.abs(dz))) > .05) { r.warn("gyro drifts while still"); ok = false; }
        if (hz < 90) { r.warn("gyro is slow for games"); ok = false; }
        if (ok) r.pass("still values are good");
    }

    static void gyroMove(Main m, Res r) throws Exception {
        if (!haveMotion(m, r)) return;
        String ask = "Hold the phone. After Start, SLOWLY tilt it every way for 10 s:\nforward and back, left and right, "
                + "and turn it like a steering wheel. No shaking.";
        for (int tries = 1; tries <= 3; tries++) {
            m.prompt(ask, "Start");
            List<double[]>[] d = record(m, 10000);
            List<double[]> g = d[0], a = d[1];
            double[] fit = Calc.gyroFit(a, g);
            if (fit == null) { r.fail("not enough sensor data: " + g.size() + " gyro, " + a.size() + " accelerometer values"); return; }
            double[] rms = new double[3];
            for (double[] v : g) for (int c = 0; c < 3; c++) rms[c] += v[c + 1] * v[c + 1];
            for (int c = 0; c < 3; c++) rms[c] = Math.sqrt(rms[c] / g.size());
            if (Math.min(rms[0], Math.min(rms[1], rms[2])) < .3) {
                if (tries < 3) { ask = "Not enough movement on every axis. Try again: tilt forward/back, left/right, and turn like a steering wheel."; continue; }
                r.skip(String.format(Locale.US, "not enough movement (rms x %.2f y %.2f z %.2f rad/s); if you did move, one gyro axis is dead", rms[0], rms[1], rms[2]));
                return;
            }
            judge(r, fit, rate(g));
            return;
        }
    }

    private static void judge(Res r, double[] f, double hz) {
        int[] p = Calc.PERM[(int) f[2]];
        int sign = (int) f[3];
        StringBuilder map = new StringBuilder();
        for (int c = 0; c < 3; c++) map.append("XYZ".charAt(c)).append('=').append((sign >> c & 1) != 0 ? "-" : "+").append("XYZ".charAt(p[c])).append(' ');
        r.info(String.format(Locale.US, "%.0f Hz, match %.2f, best match %.2f with %sdelay %.0f ms, scale %.2f", hz, f[0], f[1], map, f[4] * 1000, f[5]));
        if (((int) f[2] != 0 || sign != 0) && f[1] - f[0] > .2 && f[1] > .6) { r.fail("gyro axes are wrong: they should be " + map); return; }
        if (f[1] < .7) { r.warn("gyro does not agree with the accelerometer (moved too fast, or a gyro problem). Try again slowly."); return; }
        boolean ok = true;
        if (f[4] > .04) { r.warn(String.format(Locale.US, "gyro is late by %.0f ms", f[4] * 1000)); ok = false; }
        if (Math.abs(f[5] - 1) > .1) { r.warn(String.format(Locale.US, "gyro scale is off: %.2f (1.00 is correct)", f[5])); ok = false; }
        if (ok) r.pass("axes, delay and scale are good");
    }

    static void proxLight(Main m, Res r) throws Exception {
        SensorManager sm = m.getSystemService(SensorManager.class);
        Handler h = Main.MAIN;
        Sensor prox = sm.getDefaultSensor(Sensor.TYPE_PROXIMITY), light = sm.getDefaultSensor(Sensor.TYPE_LIGHT);
        if (prox == null) r.fail("no proximity sensor");
        else {
            boolean[] seen = new boolean[2];
            int[] count = {0};
            float near = Math.min(prox.getMaximumRange(), 5f);
            SensorEventListener l = new SensorEventListener() {
                public void onSensorChanged(SensorEvent e) {
                    boolean n = e.values[0] < near;
                    count[0]++;
                    if (n) seen[0] = true; else if (seen[0]) seen[1] = true;
                    m.status((seen[0] ? "Near seen. Now take your hand away." : "Cover the TOP of the screen with your hand.") + "\nSensor: " + (n ? "NEAR" : "far"));
                    if (seen[1]) m.answer("ok");
                }
                public void onAccuracyChanged(Sensor s, int a) { }
            };
            m.options("Cover the TOP of the screen with your hand.", "It does not react", "Skip");
            sm.registerListener(l, prox, SensorManager.SENSOR_DELAY_NORMAL, h);
            try {
                String a = m.await(0);
                if (a.equals("ok")) r.pass("proximity: near and far seen");
                else if (a.equals("Skip")) r.skip("proximity");
                else r.fail("proximity does not react (" + count[0] + " events, near seen: " + seen[0] + ")");
            } finally {
                sm.unregisterListener(l);
            }
        }
        if (light == null) { r.fail("no light sensor"); return; }
        float[] lux = {-1, -1};   // highest, latest
        boolean[] changed = {false};
        SensorEventListener l = new SensorEventListener() {
            public void onSensorChanged(SensorEvent e) {
                float v = e.values[0];
                lux[0] = Math.max(lux[0], v);
                lux[1] = v;
                m.status("Point the screen at a lamp or window, then cover the top of the screen.\nLight: " + Math.round(v) + " lux");
                if (lux[0] >= 5 && v < lux[0] * .4f) { changed[0] = true; m.answer("ok"); }
            }
            public void onAccuracyChanged(Sensor s, int a) { }
        };
        m.options("Point the screen at a lamp or window, then cover the top of the screen.", "It does not change", "Skip");
        sm.registerListener(l, light, SensorManager.SENSOR_DELAY_NORMAL, h);
        try {
            String a = m.await(0);
            String range = " (highest " + lux[0] + ", last " + lux[1] + " lux)";
            if (changed[0]) r.pass("light sensor changes when covered" + range);
            else if (a.equals("Skip")) r.skip("light sensor");
            else r.fail("light sensor does not change" + range);
        } finally {
            sm.unregisterListener(l);
        }
    }

    /* ---------- touch ---------- */

    private static final class Grid extends View {
        static final int W = 8, H = 18;
        final boolean[] hit = new boolean[W * H];
        int left = W * H;
        long lastNew = SystemClock.elapsedRealtime();
        final Runnable done;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        Grid(Main m, Runnable done) {
            super(m);
            this.done = done;
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(m.dp(18));
        }

        @Override protected void onLayout(boolean c, int l, int t, int r, int b) {
            setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, getWidth(), getHeight())));
        }

        @Override protected void onDraw(Canvas c) {
            float cw = getWidth() / (float) W, ch = getHeight() / (float) H;
            for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
                p.setColor(hit[y * W + x] ? 0xff2e7d32 : 0xff424242);
                c.drawRect(x * cw + 2, y * ch + 2, (x + 1) * cw - 2, (y + 1) * ch - 2, p);
            }
            p.setColor(Color.WHITE);
            c.drawText("Slide over every square.", getWidth() / 2f, getHeight() * .42f, p);
            c.drawText(left + " left", getWidth() / 2f, getHeight() * .47f, p);
        }

        private void mark(float x, float y) {
            int cx = (int) (x * W / getWidth()), cy = (int) (y * H / getHeight());
            if (cx < 0 || cy < 0 || cx >= W || cy >= H || hit[cy * W + cx]) return;
            hit[cy * W + cx] = true;
            lastNew = SystemClock.elapsedRealtime();
            if (--left == 0) done.run();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            for (int i = 0; i < e.getPointerCount(); i++) {
                for (int h = 0; h < e.getHistorySize(); h++) mark(e.getHistoricalX(i, h), e.getHistoricalY(i, h));
                mark(e.getX(i), e.getY(i));
            }
            invalidate();
            return true;
        }
    }

    static void touchGrid(Main m, Res r) throws Exception {
        // Full screen; the question panel appears at the bottom when progress stops.
        Grid g = m.show(() -> new Grid(m, () -> m.answer("done")), true);
        m.panel(false);
        long hideUntil = 0;
        boolean asking = false;
        while (true) {
            String a = m.await(500);
            if (a != null && a.equals("done")) { r.pass("all " + Grid.W * Grid.H + " squares respond"); return; }
            if (a != null && a.equals("Dead areas")) {
                r.fail(g.left + " of " + Grid.W * Grid.H + " squares do not respond (column,row from top left, of " + Grid.W + "x" + Grid.H + "): " + missing(g));
                return;
            }
            if (a != null && a.equals("Skip")) { r.skip(g.left + " squares not touched"); return; }
            long now = SystemClock.elapsedRealtime();
            if (a != null && a.equals("Keep trying")) {
                hideUntil = now + 8000;
                asking = false;
                m.panel(false);
            } else if (!asking && now - g.lastNew > 8000 && now > hideUntil) {
                asking = true;
                m.options(g.left + " squares left. Do some squares not react?", "Keep trying", "Dead areas", "Skip");
                m.panel(true);
            }
        }
    }

    private static String missing(Grid g) {
        StringBuilder b = new StringBuilder();
        int n = 0;
        for (int i = 0; i < g.hit.length && n < 40; i++)
            if (!g.hit[i]) { b.append('(').append(i % Grid.W + 1).append(',').append(i / Grid.W + 1).append(") "); n++; }
        return b.toString();
    }

    private static final class Fingers extends View {
        int max;
        final Runnable done;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final List<float[]> at = new ArrayList<>();

        Fingers(Main m, Runnable done) {
            super(m);
            this.done = done;
            p.setTextAlign(Paint.Align.CENTER);
            p.setTextSize(m.dp(48));
        }

        @Override protected void onDraw(Canvas c) {
            p.setColor(0xff1976d2);
            for (float[] f : at) c.drawCircle(f[0], f[1], getWidth() / 11f, p);
            p.setColor(Color.WHITE);
            c.drawText(at.size() + " now, most " + max, getWidth() / 2f, getHeight() / 5f, p);
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            at.clear();
            int a = e.getActionMasked();
            for (int i = 0; i < e.getPointerCount(); i++) {
                boolean lifting = a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL || (a == MotionEvent.ACTION_POINTER_UP && i == e.getActionIndex());
                if (!lifting) at.add(new float[]{e.getX(i), e.getY(i)});
            }
            if (at.size() > max) { max = at.size(); if (max >= 5) done.run(); }
            invalidate();
            return true;
        }
    }

    static void multiTouch(Main m, Res r) throws Exception {
        Fingers f = m.show(() -> new Fingers(m, () -> m.answer("done")));
        m.options("Put 5 fingers on the black area at the same time.", "Only fewer work", "Skip");
        String a = m.await(0);
        if (a.equals("done")) r.pass("5 fingers seen at once");
        else if (a.equals("Skip")) r.skip("multi-touch, most seen: " + f.max);
        else r.fail("only " + f.max + " fingers seen at once");
    }
}
