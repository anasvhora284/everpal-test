package dev.everpal.test;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.ConsumerIrManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.media.MediaDrm;
import android.nfc.NfcAdapter;
import android.os.*;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyInfo;
import android.security.keystore.KeyProperties;
import java.io.*;
import java.nio.file.Files;
import java.security.*;
import java.util.*;

/** Info, CPU, RAM, storage, battery, small hardware, security. */
final class Sys {
    static String file(String path) {
        try { return new String(Files.readAllBytes(new File(path).toPath())).trim(); } catch (IOException e) { return ""; }
    }

    static long meminfoMb(String key) {
        for (String l : file("/proc/meminfo").split("\n"))
            if (l.startsWith(key + ":")) return Long.parseLong(l.replaceAll("[^0-9]", "")) / 1024;
        return -1;
    }

    static void info(Main m, Res r) {
        r.info("Model: " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.DEVICE + ")");
        r.info("ROM: " + Build.FINGERPRINT);
        r.info("Build: " + Build.DISPLAY + ", Android " + Build.VERSION.RELEASE + " (SDK " + Build.VERSION.SDK_INT + "), patch " + Build.VERSION.SECURITY_PATCH);
        r.info("Kernel: " + System.getProperty("os.version"));
        r.info("GPU: " + Gfx.gpuName());
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        m.getSystemService(ActivityManager.class).getMemoryInfo(mi);
        r.info("RAM: " + mi.totalMem / 1000000 + " MB total, " + mi.availMem / 1000000 + " MB free");
        long total = meminfoMb("SwapTotal"), free = meminfoMb("SwapFree");
        if (total < 0) r.warn("cannot read swap size");
        else if (total == 0) r.warn("no swap (zram) - apps will be killed early");
        else r.pass("Swap: " + total + " MB total, " + free + " MB free");
    }

    static void cpu(Main m, Res r) throws Exception {
        String present = file("/sys/devices/system/cpu/present");
        int n = present.isEmpty() ? Runtime.getRuntime().availableProcessors()
                : Integer.parseInt(present.substring(present.lastIndexOf('-') + 1)) + 1;
        m.say("Loading all " + n + " cores for 8 s...");
        long[] top = new long[n];
        boolean[] stop = {false};
        List<Thread> load = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Thread t = new Thread(() -> {
                double x = 1;
                while (!stop[0] && !Thread.currentThread().isInterrupted()) for (int k = 0; k < 100000; k++) x = Math.sqrt(x + k);
                if (x == 0) android.util.Log.d("everpal", "");
            });
            load.add(t);
            t.start();
        }
        int usable = 0;
        String online = "";
        try {
            for (int s = 0; s < 40; s++) {
                Thread.sleep(200);
                for (int c = 0; c < n; c++) {
                    String f = file("/sys/devices/system/cpu/cpu" + c + "/cpufreq/scaling_cur_freq");
                    if (!f.isEmpty()) top[c] = Math.max(top[c], Long.parseLong(f));
                }
                int now = Runtime.getRuntime().availableProcessors();
                if (now > usable) usable = now;
                if (s == 30) online = file("/sys/devices/system/cpu/online");
            }
        } finally {
            stop[0] = true;
            for (Thread t : load) t.interrupt();
        }
        r.info("Cores present: " + n + ", usable by apps: " + usable + (online.isEmpty() ? "" : ", online under load: " + online));
        if (usable < n) r.fail("only " + usable + " of " + n + " CPU cores are usable");
        else r.pass("all " + n + " cores usable");
        int unread = 0;
        for (int c = 0; c < n; c++) {
            String f = file("/sys/devices/system/cpu/cpu" + c + "/cpufreq/cpuinfo_max_freq");
            if (f.isEmpty() || top[c] == 0) { unread++; continue; }
            long max = Long.parseLong(f);
            String line = "cpu" + c + " top " + top[c] / 1000 + " of " + max / 1000 + " MHz";
            if (top[c] < max * 9 / 10) r.warn(line); else r.info(line);
        }
        if (unread > 0) r.info(unread + " cores: speed cannot be read");
        int th = m.getSystemService(PowerManager.class).getCurrentThermalStatus();
        if (th >= PowerManager.THERMAL_STATUS_SEVERE) r.warn("phone is overheating, thermal status " + th);
        else r.info("thermal status " + th);
    }

    static void ram(Main m, Res r) {
        m.say("Testing 256 MB of RAM...");
        String t = N.ram();
        if (r.nativeText(t)) r.pass("pattern correct");
    }

    static void storage(Main m, Res r) throws Exception {
        final int mb = 256;
        File f = new File(m.getCacheDir(), "storage.bin");
        long free = m.getCacheDir().getUsableSpace() >> 20;
        if (free < mb * 2) { r.warn("storage almost full (" + free + " MB free), not tested"); return; }
        byte[] a = new byte[1 << 20], b = new byte[1 << 20];
        try {
            m.say("Writing " + mb + " MB...");
            long t = System.nanoTime();
            try (FileOutputStream o = new FileOutputStream(f)) {
                Random rnd = new Random(7);
                for (int i = 0; i < mb; i++) { rnd.nextBytes(a); o.write(a); if (Thread.interrupted()) throw new InterruptedException(); }
                o.getFD().sync();
            }
            double w = mb / ((System.nanoTime() - t) / 1e9);
            m.say("Reading it back...");
            long bad = 0, spent = 0;
            try (FileInputStream in = new FileInputStream(f)) {
                try (android.os.ParcelFileDescriptor pfd = android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY)) {
                    N.dropCache(pfd.getFd());   // read from flash, not from RAM
                }
                Random rnd = new Random(7);
                for (int i = 0; i < mb; i++) {
                    long t0 = System.nanoTime();
                    if (in.readNBytes(b, 0, b.length) != b.length) { r.fail("file is shorter than written"); return; }
                    spent += System.nanoTime() - t0;
                    rnd.nextBytes(a);
                    if (!Arrays.equals(a, b)) bad++;
                    if (Thread.interrupted()) throw new InterruptedException();
                }
            }
            r.info(String.format(Locale.US, "write %.0f MB/s, read %.0f MB/s", w, mb / (spent / 1e9)));
            if (bad > 0) r.fail(bad + " of " + mb + " MB read back wrong"); else r.pass(mb + " MB read back correct");
        } finally {
            f.delete();
        }
    }

    static void battery(Main m, Res r) {
        Intent i = m.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (i == null) { r.fail("Android gives no battery state"); return; }
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int mv = i.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        double c = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1000) / 10.0;
        int pct = level < 0 || scale <= 0 ? -1 : level * 100 / scale;
        int ua = m.getSystemService(BatteryManager.class).getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
        r.info("level " + pct + " %, " + mv + " mV, " + c + " C, current " + (ua == Integer.MIN_VALUE ? "unknown" : ua + " uA"));
        boolean ok = true;
        if (pct < 0 || pct > 100) { r.fail("impossible level " + pct); ok = false; }
        if (mv < 2500 || mv > 5500) { r.fail("impossible voltage " + mv + " mV"); ok = false; }
        if (c < -20 || c > 80) { r.fail("impossible temperature " + c + " C"); ok = false; }
        if (ua == Integer.MIN_VALUE || ua == 0) r.warn("battery current is not reported");
        else if (Math.abs((long) ua) > 20_000_000) { r.fail("impossible current " + ua + " uA"); ok = false; }
        if (ok) r.pass("values are plausible");
    }

    static void extras(Main m, Res r) throws Exception {
        Vibrator v = m.getSystemService(Vibrator.class);
        if (!v.hasVibrator()) r.fail("no vibrator reported");
        else {
            String a;
            do {
                v.vibrate(VibrationEffect.createWaveform(new long[]{0, 500, 200, 500}, -1));
                a = m.choose("Did the phone vibrate twice?", "Yes", "No", "Again", "Skip");
            } while (a.equals("Again"));
            r.person(a.equals("Skip") ? null : a.equals("Yes"), "vibration", "no vibration");
        }

        CameraManager cm = m.getSystemService(CameraManager.class);
        String torch = null;
        for (String id : cm.getCameraIdList())
            if (Boolean.TRUE.equals(cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE))) { torch = id; break; }
        if (torch == null) r.fail("no flash reported");
        else {
            try {
                cm.setTorchMode(torch, true);
                r.person(m.ask("Is the flash light on the back ON now?"), "flash light", "flash light did not turn on");
            } catch (android.hardware.camera2.CameraAccessException e) {
                r.fail("flash light: " + e.getMessage());
            } finally {
                try { cm.setTorchMode(torch, false); } catch (Exception ignored) { }
            }
        }

        ConsumerIrManager ir = m.getSystemService(ConsumerIrManager.class);
        if (ir == null || !ir.hasIrEmitter()) r.info("IR blaster: none reported");
        else {
            try {
                ir.transmit(38000, new int[]{9000, 4500, 560, 560, 560, 1690, 560});
                r.info("IR blaster: signal sent without error (cannot check the light itself)");
            } catch (Exception e) { r.fail("IR transmit: " + e); }
        }
        NfcAdapter nfc = NfcAdapter.getDefaultAdapter(m);
        r.info("NFC: " + (nfc == null ? "none reported" : nfc.isEnabled() ? "present, on" : "present, off (not tested)"));
    }

    static void fingerprint(Main m, Res r) throws Exception {
        int can = m.getSystemService(BiometricManager.class).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK);
        if (can == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) {
            m.prompt("No fingerprint is saved. Add one in Android Settings, then run this test again.", "OK");
            r.skip("no fingerprint enrolled");
            return;
        }
        if (can != BiometricManager.BIOMETRIC_SUCCESS) { r.fail("fingerprint not available, code " + can); return; }
        m.say("Touch the fingerprint sensor.");
        CancellationSignal cancel = new CancellationSignal();
        int[] misses = {0};
        m.ui(() -> new BiometricPrompt.Builder(m)
                .setTitle("Touch the fingerprint sensor")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .setNegativeButton("Skip", m.getMainExecutor(), (d, w) -> m.answer("skip"))
                .build()
                .authenticate(cancel, m.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult x) { m.answer("ok"); }
                    @Override public void onAuthenticationFailed() { misses[0]++; }
                    @Override public void onAuthenticationError(int code, CharSequence s) { m.answer(code + " " + s); }
                }));
        try {
            String a = m.await(0);
            if (a.equals("ok")) r.pass("fingerprint accepted after " + misses[0] + " rejected touches");
            else if (a.equals("skip") || a.startsWith(BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED + " ")
                    || a.startsWith(BiometricPrompt.BIOMETRIC_ERROR_CANCELED + " ")) r.skip("cancelled, " + misses[0] + " rejected touches");
            else r.fail("fingerprint error " + a + ", " + misses[0] + " rejected touches");
        } finally {
            cancel.cancel();
        }
    }

    static void keystore(Main m, Res r) throws Exception {
        final String alias = "everpal-test";
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
            g.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN | KeyProperties.PURPOSE_VERIFY)
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
            KeyPair kp = g.generateKeyPair();
            byte[] data = "everpal".getBytes();
            Signature s = Signature.getInstance("SHA256withECDSA");
            s.initSign(kp.getPrivate());
            s.update(data);
            byte[] sig = s.sign();
            s.initVerify(kp.getPublic());
            s.update(data);
            if (!s.verify(sig)) { r.fail("signature does not verify"); return; }
            KeyInfo ki = KeyFactory.getInstance("EC", "AndroidKeyStore").getKeySpec(kp.getPrivate(), KeyInfo.class);
            int lvl = ki.getSecurityLevel();
            if (lvl == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT || lvl == KeyProperties.SECURITY_LEVEL_STRONGBOX)
                r.pass("sign and verify OK, hardware backed (level " + lvl + ")");
            else r.warn("sign and verify OK, but the key is NOT hardware backed (level " + lvl + ")");
        } finally {
            ks.deleteEntry(alias);
        }
    }

    static void widevine(Main m, Res r) throws Exception {
        UUID wv = new UUID(0xedef8ba979d64aceL, 0xa3c827dcd51d21edL);
        if (!MediaDrm.isCryptoSchemeSupported(wv)) { r.fail("Widevine is missing (protected video will not play)"); return; }
        try (MediaDrm d = new MediaDrm(wv)) {
            String level = d.getPropertyString("securityLevel");
            r.info("Widevine " + d.getPropertyString(MediaDrm.PROPERTY_VERSION) + ", security level " + level);
            try {
                byte[] s = d.openSession();
                d.closeSession(s);
                if ("L1".equals(level)) r.pass("L1, session opened");
                else r.warn("only " + level + ": streaming apps will play in low quality");
            } catch (android.media.NotProvisionedException e) {
                r.warn("Widevine is not provisioned yet (" + level + "); connect to the internet, play a protected video, run again");
            }
        }
    }
}
