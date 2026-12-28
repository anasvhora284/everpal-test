package dev.everpal.test;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.*;
import android.content.Intent;
import android.location.*;
import android.net.*;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.telephony.*;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;

/** Wi-Fi, Bluetooth, GPS, SIM. No addresses, names or positions are written down. */
final class Net {
    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(10000);
        c.setUseCaches(false);
        return c;
    }

    @SuppressWarnings("deprecation")
    static void wifi(Main m, Res r) throws Exception {
        WifiManager wm = m.getSystemService(WifiManager.class);
        ConnectivityManager cm = m.getSystemService(ConnectivityManager.class);
        NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
        boolean onWifi = nc != null && nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        if (wm == null) r.fail("no Wi-Fi service");
        else if (!wm.isWifiEnabled()) r.warn("Wi-Fi is off; turn it on and run again");
        else if (!onWifi) r.warn("not connected to a Wi-Fi network");
        else {
            WifiInfo w = wm.getConnectionInfo();
            r.info("Wi-Fi link " + w.getLinkSpeed() + " Mbps, " + w.getFrequency() + " MHz, signal " + w.getRssi() + " dBm");
        }
        if (nc == null) { r.warn("no network connection, internet not tested"); return; }
        m.say("Testing internet...");
        try {
            HttpURLConnection c = open("https://www.google.com/generate_204");
            int code = c.getResponseCode();
            c.disconnect();
            if (code != 204) { r.warn("internet check answered " + code + " (login page?)"); return; }
            m.say("Testing download speed...");
            c = open("https://speed.cloudflare.com/__down?bytes=20000000");
            long t = SystemClock.elapsedRealtime(), n = 0;
            try (InputStream in = c.getInputStream()) {
                byte[] b = new byte[65536];
                for (int k; (k = in.read(b)) > 0 && SystemClock.elapsedRealtime() - t < 20000; ) n += k;
            }
            double mbps = n * 8.0 / 1000 / Math.max(1, SystemClock.elapsedRealtime() - t);
            String s = String.format(Locale.US, "internet works, download %.1f Mbps over %s", mbps, onWifi ? "Wi-Fi" : "mobile data");
            if (onWifi) r.pass(s); else r.info(s);
        } catch (java.io.IOException e) {
            r.warn("internet: " + e);
        }
    }

    static void bluetooth(Main m, Res r) throws Exception {
        BluetoothManager bm = m.getSystemService(BluetoothManager.class);
        BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (a == null) { r.fail("no Bluetooth adapter"); return; }
        if (!m.has(android.Manifest.permission.BLUETOOTH_SCAN) || !m.has(android.Manifest.permission.BLUETOOTH_CONNECT)) {
            r.skip("Bluetooth permission not given");
            return;
        }
        if (!a.isEnabled()) {
            m.ui(() -> m.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)));
            if (m.choose("Turn Bluetooth ON, then tap Continue.", "Continue", "Skip").equals("Skip")) { r.skip("Bluetooth is off"); return; }
            if (!a.isEnabled()) { r.fail("Bluetooth did not turn on"); return; }
        }
        r.info("Bluetooth is on");
        BluetoothLeScanner s = a.getBluetoothLeScanner();
        if (s == null) { r.fail("no BLE scanner"); return; }
        Set<String> seen = Collections.synchronizedSet(new HashSet<>());   // counted only, never written
        int[] error = {0};
        ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult x) { seen.add(x.getDevice().getAddress()); }
            @Override public void onScanFailed(int code) { error[0] = code; }
        };
        m.say("Scanning for Bluetooth devices for 8 s...");
        s.startScan(cb);
        try { Thread.sleep(8000); } finally { s.stopScan(cb); }
        if (error[0] != 0) r.fail("BLE scan failed, code " + error[0]);
        else if (seen.isEmpty()) r.warn("BLE scan found nothing (no devices near, or location is off)");
        else r.pass("BLE scan found " + seen.size() + " devices");
    }

    static void gps(Main m, Res r) throws Exception {
        if (!m.has(android.Manifest.permission.ACCESS_FINE_LOCATION)) { r.skip("location permission (precise) not given"); return; }
        LocationManager lm = m.getSystemService(LocationManager.class);
        if (lm == null || !lm.getAllProviders().contains(LocationManager.GPS_PROVIDER)) { r.fail("no GPS"); return; }
        if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            m.ui(() -> m.startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)));
            if (m.choose("Turn Location ON, come back, then tap Continue.", "Continue", "Skip").equals("Skip")) { r.skip("location is off"); return; }
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) { r.skip("location is still off"); return; }
        }
        int[] sats = {0, 0, 0};   // callbacks, seen, used
        float[] snr = {0};
        long start = SystemClock.elapsedRealtime();
        GnssStatus.Callback cb = new GnssStatus.Callback() {
            @Override public void onSatelliteStatusChanged(GnssStatus s) {
                sats[0]++;
                sats[1] = Math.max(sats[1], s.getSatelliteCount());
                int used = 0;
                for (int i = 0; i < s.getSatelliteCount(); i++) {
                    if (s.usedInFix(i)) used++;
                    snr[0] = Math.max(snr[0], s.getCn0DbHz(i));
                }
                sats[2] = Math.max(sats[2], used);
            }
        };
        float[] accuracy = {-1};
        LocationListener ll = new LocationListener() {
            @Override public void onLocationChanged(Location l) { accuracy[0] = l.getAccuracy(); m.answer("fix"); }
            @Override public void onStatusChanged(String p, int s, Bundle b) { }
            @Override public void onProviderEnabled(String p) { }
            @Override public void onProviderDisabled(String p) { }
        };
        m.options("Waiting for GPS, up to 60 s. Go near a window or outside.", "Skip");
        lm.registerGnssStatusCallback(m.getMainExecutor(), cb);
        lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, ll, android.os.Looper.getMainLooper());
        String a = null;
        try {
            while (a == null && SystemClock.elapsedRealtime() - start < 60000) {
                a = m.await(1000);
                m.status("Waiting for GPS, up to 60 s. Go near a window or outside.\n" + (SystemClock.elapsedRealtime() - start) / 1000
                        + " s, satellites seen: " + sats[1]);
            }
        } finally {
            lm.unregisterGnssStatusCallback(cb);
            lm.removeUpdates(ll);
        }
        String s = "satellites seen " + sats[1] + ", used " + sats[2] + ", best signal " + snr[0] + " dBHz";
        if ("fix".equals(a)) r.pass("fix after " + (SystemClock.elapsedRealtime() - start) / 1000 + " s, accuracy " + accuracy[0] + " m, " + s);
        else if ("Skip".equals(a)) r.skip("GPS, " + s);
        else if (sats[0] == 0) r.fail("the GPS chip never reported anything in 60 s");
        else r.warn("no fix in 60 s (normal indoors): " + s);
    }

    static void sim(Main m, Res r) throws Exception {
        TelephonyManager tm = m.getSystemService(TelephonyManager.class);
        if (tm == null || tm.getActiveModemCount() == 0) { r.fail("no phone radio reported"); return; }
        r.info("SIM slots: " + tm.getActiveModemCount() + ", radio firmware " + android.os.Build.getRadioVersion());
        int present = 0;
        for (int i = 0; i < tm.getActiveModemCount(); i++) {
            int st = tm.getSimState(i);
            r.info("slot " + (i + 1) + ": " + (st == TelephonyManager.SIM_STATE_READY ? "SIM ready" : st == TelephonyManager.SIM_STATE_ABSENT ? "no SIM" : "SIM state " + st));
            if (st != TelephonyManager.SIM_STATE_ABSENT && st != TelephonyManager.SIM_STATE_UNKNOWN) present++;
        }
        if (present == 0) { r.skip("no SIM card, network not tested"); return; }
        if (tm.getSimState() != TelephonyManager.SIM_STATE_READY) r.warn("default SIM is not ready (locked?)");
        String op = tm.getNetworkOperatorName();
        SignalStrength ss = tm.getSignalStrength();
        String data = m.has(android.Manifest.permission.READ_PHONE_STATE) ? ", data network type " + tm.getDataNetworkType() : "";
        r.info("network: " + op + data + ", signal " + (ss == null ? "unknown" : ss.getLevel() + " of 4"));
        if (op.isEmpty() || ss == null || ss.getLevel() == 0) r.warn("SIM is in, but there is no network signal");
        else r.pass("registered on a network with signal");
    }
}
