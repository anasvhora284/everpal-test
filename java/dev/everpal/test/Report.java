package dev.everpal.test;

import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Toast;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.json.JSONArray;
import org.json.JSONObject;

/** Builds the zip, saves it in Downloads and opens the share sheet. */
final class Report {
    private static volatile boolean busy;
    private static final int LIMIT = 30 << 20;

    static void copy(InputStream in, File to) throws IOException {
        try (OutputStream o = new FileOutputStream(to)) { in.transferTo(o); }
    }

    /** Runs a command with a time limit; output goes to the file. Returns false on timeout or if it could not start. */
    static boolean sh(File out, int seconds, String... cmd) {
        out.delete();   // never show the previous command's output
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).redirectOutput(out).start();
            if (p.waitFor(seconds, TimeUnit.SECONDS)) return true;
            p.destroyForcibly();
        } catch (IOException | InterruptedException e) {
            android.util.Log.w("everpal", e);
        }
        return false;
    }

    static void send(Main m) {
        if (busy || Main.busy) return;
        busy = true;
        Toast.makeText(m, "Making the report...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                String name = "everpal-" + Build.DEVICE + "-" + new SimpleDateFormat("MMdd-HHmmss", Locale.US).format(new Date()) + ".zip";
                Uri uri = write(m, name);
                Main.MAIN.post(() -> {
                    Toast.makeText(m, "Saved in Downloads: " + name, Toast.LENGTH_LONG).show();
                    Intent i = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    i.setClipData(android.content.ClipData.newRawUri(name, uri));
                    m.startActivity(Intent.createChooser(i, "Send " + name));
                });
            } catch (Exception e) {
                android.util.Log.e("everpal", "report", e);
                Main.MAIN.post(() -> Toast.makeText(m, "Report failed: " + e, Toast.LENGTH_LONG).show());
            } finally {
                busy = false;
            }
        }, "report").start();
    }

    private static Uri write(Main m, String name) throws Exception {
        ContentValues v = new ContentValues();
        v.put(MediaStore.Downloads.DISPLAY_NAME, name);
        v.put(MediaStore.Downloads.MIME_TYPE, "application/zip");
        v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
        v.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri uri = m.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("cannot create a file in Downloads");
        File tmp = new File(m.getCacheDir(), "cmd.txt");
        try (ZipOutputStream z = new ZipOutputStream(m.getContentResolver().openOutputStream(uri))) {
            StringBuilder txt = new StringBuilder("Everpal Test 1.1, " + Main.time(System.currentTimeMillis()) + "\n"
                    + Build.MODEL + " (" + Build.DEVICE + "), Android " + Build.VERSION.RELEASE + "\n" + Build.FINGERPRINT + "\n\n");
            JSONArray all = new JSONArray();
            for (Step s : Main.STEPS) {
                String[] r = m.result(s.id);
                String status = r == null ? "NOT RUN" : r[0], detail = r == null ? "" : r[1];
                txt.append(status).append("  ").append(s.title).append('\n');
                if (!detail.isEmpty()) txt.append("    ").append(detail.replace("\n", "\n    ")).append('\n');
                all.put(new JSONObject().put("id", s.id).put("title", s.title).put("status", status).put("detail", detail));
            }

            boolean root = m.prefs().getBoolean("root", false);
            if (root) {
                sh(tmp, 20, "su", "-c", "id");
                root = read(tmp).contains("uid=0");
                txt.append(root ? "\nRoot logs: included\n" : "\nRoot logs: asked for, but no root (su not available or refused)\n");
            } else txt.append("\nRoot logs: not asked for\n");

            text(z, "results.json", all.toString(1));
            command(z, tmp, "getprop.txt", 20, "getprop");
            command(z, tmp, "logcat.txt", 30, "logcat", "-d", "-v", "threadtime");
            files(z, new File(m.getFilesDir(), "traces"), "traces/");
            files(z, Main.wavDir(m), "wav/");
            if (root) rootLogs(z, tmp, txt);
            text(z, "report.txt", txt.toString());
        } catch (Exception e) {
            m.getContentResolver().delete(uri, null, null);
            throw e;
        } finally {
            tmp.delete();
        }
        v.clear();
        v.put(MediaStore.Downloads.IS_PENDING, 0);
        m.getContentResolver().update(uri, v, null, null);
        return uri;
    }

    private static void rootLogs(ZipOutputStream z, File tmp, StringBuilder txt) throws IOException {
        String[][] cmds = {
                {"dmesg", "dmesg"}, {"logcat-all", "logcat -b all -d -v threadtime"}, {"surfaceflinger", "dumpsys SurfaceFlinger"},
                {"meminfo", "cat /proc/meminfo; dumpsys meminfo"}, {"sensorservice", "dumpsys sensorservice"},
                {"audio_flinger", "dumpsys media.audio_flinger"}, {"swaps", "cat /proc/swaps"},
                {"zram", "cat /sys/block/zram0/mm_stat"}, {"selinux", "getenforce"},
                {"tombstones", "ls -l /data/tombstones; f=$(ls -t /data/tombstones | grep -v '\\.pb$' | head -n 1); [ -n \"$f\" ] && cat /data/tombstones/$f"},
        };
        for (String[] c : cmds) {
            boolean done = sh(tmp, 20, "su", "-c", c[1]);
            if (!done) txt.append("root command timed out: ").append(c[0]).append('\n');
            entry(z, "root/" + c[0] + ".txt", tmp);
        }
    }

    private static String read(File f) throws IOException {
        if (!f.exists()) return "";   // no su at all
        try (InputStream in = new FileInputStream(f)) { return new String(in.readNBytes(4096), StandardCharsets.UTF_8); }
    }

    private static void command(ZipOutputStream z, File tmp, String name, int seconds, String... cmd) throws IOException {
        sh(tmp, seconds, cmd);
        entry(z, name, tmp);
    }

    private static void files(ZipOutputStream z, File dir, String prefix) throws IOException {
        File[] l = dir.listFiles();
        if (l != null) for (File f : l) entry(z, prefix + f.getName(), f);
    }

    /** Keeps the last 30 MB of very large logs. */
    private static void entry(ZipOutputStream z, String name, File f) throws IOException {
        if (!f.exists()) return;
        z.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            in.skipNBytes(Math.max(0, f.length() - LIMIT));
            in.transferTo(z);
        }
        z.closeEntry();
    }

    private static void text(ZipOutputStream z, String name, String s) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(s.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }
}
