package dev.everpal.test;

import android.app.ActivityManager;
import android.graphics.Bitmap;
import android.net.http.SslError;
import android.os.SystemClock;
import android.webkit.*;
import java.util.*;

/** Heavy web pages, and staying alive in the background with a game-sized memory use. */
final class Web {
    /** Reports a dead renderer as "gone" instead of letting it take the app down. */
    private static class Client extends WebViewClient {
        final Main m;
        volatile String error;
        volatile long loaded;
        Client(Main m) { this.m = m; }
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
            m.answer(d.didCrash() ? "gone: the web renderer CRASHED" : "gone: Android killed the web renderer (out of memory)");
            return true;
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest q) {
            String s = q.getUrl().getScheme();
            return !("http".equals(s) || "https".equals(s));   // no intents or app links
        }
        @Override public void onPageFinished(WebView v, String url) { if (loaded == 0) loaded = SystemClock.elapsedRealtime(); }
        @Override public void onReceivedError(WebView v, WebResourceRequest q, WebResourceError e) {
            if (q.isForMainFrame()) error = String.valueOf(e.getDescription());
        }
        @Override public void onReceivedSslError(WebView v, SslErrorHandler h, SslError e) {
            h.cancel();
            error = "certificate error (wrong date on the phone?)";
        }
    }

    private static void close(WebView w) {
        Main.MAIN.post(() -> {
            if (w.getParent() != null) ((android.view.ViewGroup) w.getParent()).removeView(w);
            w.destroy();
        });
    }

    static void heavy(Main m, Res r) throws Exception {
        int[] errors = {0};
        WebView w = m.show(() -> {
            WebView v = new WebView(m);
            v.getSettings().setJavaScriptEnabled(true);
            v.setWebViewClient(new Client(m));
            v.setWebChromeClient(new WebChromeClient() {
                @Override public boolean onConsoleMessage(ConsoleMessage c) {
                    if (c.messageLevel() == ConsoleMessage.MessageLevel.ERROR && errors[0]++ < 10) r.info("page console: " + c.message() + " (line " + c.lineNumber() + ")");
                    return true;
                }
            });
            // Only the page shipped inside the app gets this.
            v.addJavascriptInterface(new Object() {
                @JavascriptInterface public void report(String status, String text) {
                    m.note("web page, after: " + text);
                    switch (status) {
                        case "PASS": r.pass(text); break;
                        case "WARN": r.warn(text); break;
                        case "FAIL": r.fail(text); break;
                        default: r.info(text);
                    }
                }
                @JavascriptInterface public void step(String s) { m.note("web page: " + s); m.status("Web page test: " + s); }
                @JavascriptInterface public void done() { m.answer("done"); }
            }, "Android");
            v.loadUrl("file:///android_asset/heavy.html");
            return v;
        });
        m.say("Web page test, about 40 s...");
        try {
            String a = m.await(220000);
            if (a == null) r.fail("the web page did not finish");
            else if (!a.equals("done")) r.fail(a);
        } finally {
            close(w);
        }
    }

    /** GPU errors for decoded frames; the web view draws inside this process, so they are in our own log. */
    private static int frameErrors() throws Exception {
        java.lang.Process p = new ProcessBuilder("logcat", "-d", "-v", "brief", "--pid=" + android.os.Process.myPid()).redirectErrorStream(true).start();
        int n = 0;
        try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
            for (String s; (s = in.readLine()) != null; )
                if (s.contains("GpuAuxBlitAHardwareBuffer failed") || s.contains("Unable to initialize GrPromiseImageTexture")) n++;
        }
        return n;
    }

    /** Hardware-decoded video inside a web page takes another GPU path than video in an app. */
    static void video(Main m, Res r) throws Exception {
        int before = frameErrors();
        WebView w = m.show(() -> {
            WebView v = new WebView(m);
            v.getSettings().setJavaScriptEnabled(true);
            v.getSettings().setMediaPlaybackRequiresUserGesture(false);
            v.setWebViewClient(new Client(m));
            v.loadUrl("file:///android_asset/video.html");
            return v;
        });
        try {
            m.say("Video in a web page...");
            String gone = m.await(8000);
            if (gone != null) { r.fail(gone.replace("gone: ", "")); return; }
            m.ui(() -> w.evaluateJavascript("(q=>q.totalVideoFrames+' '+q.droppedVideoFrames+' '+document.title)(v.getVideoPlaybackQuality())", m::answer));
            String q = m.await(5000);
            if (q != null && q.startsWith("gone")) { r.fail(q.replace("gone: ", "")); return; }
            String[] f = (q == null ? "" : q.replace("\"", "")).split(" ", 3);
            int frames = -1;
            try { frames = Integer.parseInt(f[0]); } catch (NumberFormatException e) { r.warn("the page did not say how many frames it played"); }
            int bad = Math.max(0, frameErrors() - before);
            if (frames >= 0) {
                String s = frames + " frames in 8 s, " + f[1] + " dropped" + (f.length > 2 && !f[2].isEmpty() ? ", " + f[2] : "");
                if (frames < 60) r.fail("video in a web page does not play: " + s); else r.info(s);
            }
            if (bad > 0) r.fail("the GPU driver refused " + bad + " video frames (seen on Mali r49p1 with a missing GpuAux helper)");
            r.person(m.ask("Do BOTH pictures move smoothly, with the right colours (not black, frozen or flickering)?"), "video in a web page", "broken video in a web page");
        } finally {
            close(w);
        }
    }

    private static final String[] SITES = {
            "https://en.wikipedia.org/wiki/World_War_II", "https://m.youtube.com", "https://www.theverge.com", "https://www.amazon.in",
            "https://timesofindia.indiatimes.com", "https://www.google.com/maps",
            "https://threejs.org/examples/webgl_animation_keyframes.html", "https://webglsamples.org/aquarium/aquarium.html"};

    static void sites(Main m, Res r) throws Exception {
        if (!m.prefs().getBoolean("sites", true)) { r.skip("\"Open heavy websites\" is switched off"); return; }
        int good = 0;
        for (String url : SITES) {
            String name = url.replace("https://", "").replaceAll("^www\\.|^m\\.|^en\\.", "");
            if (name.indexOf('/') > 0) name = name.substring(0, name.indexOf('/'));
            m.note("website " + name);
            Client c = new Client(m);
            WebView w = m.show(() -> {
                WebView v = new WebView(m);
                v.getSettings().setJavaScriptEnabled(true);   // no JavaScript interface for outside pages
                v.getSettings().setDomStorageEnabled(true);
                v.getSettings().setAllowFileAccess(false);
                v.getSettings().setAllowContentAccess(false);
                v.setWebViewClient(c);
                return v;
            });
            try {
                long start = SystemClock.elapsedRealtime();
                m.say("Loading " + name + "...");
                m.ui(() -> w.loadUrl(url));
                String gone = null;
                boolean counting = false;
                for (long t; (t = SystemClock.elapsedRealtime() - start) < 12000 && gone == null; ) {
                    gone = m.await(100);
                    if (gone != null) break;
                    if (!counting && (c.loaded != 0 && t > 3000 || t > 7000)) {
                        counting = true;
                        m.ui(() -> w.evaluateJavascript("window.__n=0;window.__t=performance.now();(function f(){window.__n++;requestAnimationFrame(f)})();", null));
                    }
                    if (t > 3000) m.ui(() -> w.scrollBy(0, m.dp(12)));
                }
                if (gone != null) { r.fail(name + ": " + gone.replace("gone: ", "")); continue; }
                m.ui(() -> w.evaluateJavascript("window.__n?Math.round(window.__n*1000/(performance.now()-window.__t)):-1", m::answer));
                String fps = m.await(5000);
                if (fps != null && fps.startsWith("gone")) { r.fail(name + ": " + fps.replace("gone: ", "")); continue; }
                if (c.error != null) { r.warn(name + ": " + c.error); continue; }
                String load = c.loaded == 0 ? "still loading after 12 s" : "loaded in " + String.format(Locale.US, "%.1f s", (c.loaded - start) / 1000.0);
                if (fps == null) { r.warn(name + ": " + load + ", the page stopped answering"); continue; }
                int f;
                try { f = Integer.parseInt(fps); } catch (NumberFormatException e) { f = -1; }
                String s = name + ": " + load + (f < 0 ? ", fps not measured" : ", " + f + " fps while scrolling");
                if (c.loaded == 0 || f >= 0 && f < 10) r.warn(s); else { r.info(s); good++; }
            } finally {
                close(w);
            }
        }
        if (good > 0) r.pass(good + " of " + SITES.length + " sites loaded and scrolled");
    }

    static void background(Main m, Res r) throws Exception {
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        m.getSystemService(ActivityManager.class).getMemoryInfo(mi);
        int mb = (int) Math.min(1400, (mi.totalMem >> 20) * 2 / 5);
        m.say("Filling " + mb + " MB of memory, like a big game...");
        try {
            int got = N.hog(mb);
            if (got < mb) r.warn("could only get " + got + " of " + mb + " MB");
            m.note("holding " + got + " MB while in the background");
            r.info("holding " + got + " MB");
            m.ui(() -> m.bars(true));
            String how = "Now do this:\n1. Press HOME.\n2. Open Settings and take a screenshot.\n3. Open 2 other apps.\n4. After 20 s or more, come back here.\nDo not swipe this app away.";
            Main.leftAt = 0;
            Main.backAt = 0;
            m.options(how, "Skip");
            while (true) {
                if ("Skip".equals(m.await(500))) { r.skip("background test"); return; }
                long left = Main.leftAt, back = Main.backAt;
                if (left == 0 || back == 0) continue;
                long away = (back - left) / 1000;
                Main.leftAt = 0;
                Main.backAt = 0;
                if (away < 15) { m.options("You were away only " + away + " s. Do it again, and stay away 20 s or more.\n\n" + how, "Skip"); continue; }
                m.say("Checking the memory...");
                long bad = N.hogCheck();
                if (bad == 0) r.pass("app stayed alive " + away + " s in the background with " + got + " MB, memory intact");
                else r.fail("memory was corrupted while in the background: " + bad + " bad pages");
                return;
            }
        } finally {
            N.hogFree();
        }
    }
}
