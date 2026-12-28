package dev.everpal.test;

import android.media.*;
import android.media.audiofx.AutomaticGainControl;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/** Speaker, microphone, earpiece, call echo. */
final class Audio {
    private static final int RATE = 48000;

    /* ---------- leave the phone as it was found, even after a crash ---------- */

    private static void remember(Main m) {
        AudioManager am = m.getSystemService(AudioManager.class);
        if (m.prefs().contains("audio")) return;
        m.prefs().edit().putString("audio", am.getStreamVolume(AudioManager.STREAM_MUSIC) + " " + am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)).commit();
    }

    static void restore(Main m) {
        String s = m.prefs().getString("audio", null);
        if (s == null) return;
        AudioManager am = m.getSystemService(AudioManager.class);
        try {
            String[] v = s.split(" ");
            am.setStreamVolume(AudioManager.STREAM_MUSIC, Integer.parseInt(v[0]), 0);
            am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, Integer.parseInt(v[1]), 0);
        } catch (SecurityException e) { android.util.Log.w("everpal", e); }   // do-not-disturb
        am.clearCommunicationDevice();
        am.setMode(AudioManager.MODE_NORMAL);
        m.prefs().edit().remove("audio").commit();
    }

    private static boolean noMic(Main m, Res r) {
        if (m.has(android.Manifest.permission.RECORD_AUDIO)) return false;
        r.skip("microphone permission not given");
        return true;
    }

    private static void noHeadset(Main m, Res r) {
        for (AudioDeviceInfo d : m.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                    || t == AudioDeviceInfo.TYPE_USB_HEADSET) r.warn("headphones are connected; unplug them and run again");
        }
    }

    private static short[] sine(double seconds) {
        short[] s = new short[(int) (seconds * RATE)];
        for (int i = 0; i < s.length; i++) s[i] = (short) (16000 * Math.sin(2 * Math.PI * 1000 * i / RATE));
        return s;
    }

    /** Noise with syllable-like loudness changes and pauses, always the same. */
    private static short[] speech(double seconds) {
        short[] s = new short[(int) (seconds * RATE)];
        Random rnd = new Random(5);
        double low = 0, amp = 0, target = 0;
        for (int i = 0; i < s.length; i++) {
            if (i % (RATE / 8) == 0) target = rnd.nextInt(5) == 0 ? 0 : .3 + rnd.nextDouble() * .7;
            amp += (target - amp) * .002;
            low += .25 * (rnd.nextGaussian() - low);
            s[i] = (short) Math.max(-32000, Math.min(32000, low * amp * 22000));
        }
        return s;
    }

    private static AudioTrack track(short[] s, int usage) {
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(usage)
                        .setContentType(usage == AudioAttributes.USAGE_MEDIA ? AudioAttributes.CONTENT_TYPE_MUSIC : AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(s.length * 2).build();
        t.write(s, 0, s.length);
        return t;
    }

    private static final class Take {
        short[] rec;
        int playedAt;
        boolean played;
    }

    /** Records `total` seconds; starts playing `sound` after `before` seconds. */
    private static Take take(int source, short[] sound, int usage, double before, double total, boolean noAgc, Res r) throws Exception {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord rec = new AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, RATE / 5) * 4);
        AudioTrack out = null;
        AutomaticGainControl agc = null;
        try {
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new IOException("microphone cannot be opened (source " + source + ")");
            if (noAgc) {
                agc = AutomaticGainControl.isAvailable() ? AutomaticGainControl.create(rec.getAudioSessionId()) : null;
                if (agc == null) r.info("automatic gain control cannot be switched on this ROM");
                else { agc.setEnabled(false); r.info("automatic gain control now " + (agc.getEnabled() ? "STILL ON" : "off")); }
            }
            out = track(sound, usage);
            Take t = new Take();
            t.rec = new short[(int) (total * RATE)];
            rec.startRecording();
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IOException("recording does not start");
            int n = 0, chunk = RATE / 20;
            boolean started = false;
            while (n < t.rec.length) {
                if (!started && n >= before * RATE) { out.play(); t.playedAt = n; started = true; }
                int k = rec.read(t.rec, n, Math.min(chunk, t.rec.length - n));
                if (k <= 0) throw new IOException("recording stopped, code " + k);
                n += k;
                if (Thread.interrupted()) throw new InterruptedException();
            }
            t.played = out.getPlaybackHeadPosition() > RATE / 4;
            return t;
        } finally {
            if (agc != null) agc.release();
            if (out != null) out.release();
            rec.release();
        }
    }

    private static boolean silent(short[] s) {
        for (short v : s) if (v != 0) return false;
        return true;
    }

    private static void wav(Main m, String name, short[] s) throws IOException {
        ByteBuffer b = ByteBuffer.allocate(44 + s.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + s.length * 2).put("WAVEfmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16).put("data".getBytes()).putInt(s.length * 2);
        for (short v : s) b.putShort(v);
        try (OutputStream o = new FileOutputStream(new File(Main.wavDir(m), name + ".wav"))) { o.write(b.array()); }
    }

    static void speakerMic(Main m, Res r) throws Exception {
        if (noMic(m, r)) return;
        AudioManager am = m.getSystemService(AudioManager.class);
        remember(m);
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 7 / 10, 0);
            noHeadset(m, r);
            String[] names = {"MIC", "CAMCORDER"};
            int[] sources = {MediaRecorder.AudioSource.MIC, MediaRecorder.AudioSource.CAMCORDER};
            for (int i = 0; i < 2; i++) {
                m.say("Playing a tone, recording with " + names[i] + "...");
                Take t = take(sources[i], sine(1.5), AudioAttributes.USAGE_MEDIA, 1, 3, false, r);
                wav(m, "tone-" + names[i], t.rec);
                if (silent(t.rec)) { r.fail(names[i] + ": microphone gives only silence"); continue; }
                double quiet = Calc.tone(t.rec, RATE / 4, RATE * 9 / 10, 1000, RATE);
                double loud = Calc.tone(t.rec, RATE * 14 / 10, RATE * 22 / 10, 1000, RATE);
                String s = String.format(Locale.US, "%s: tone %.0f dB, before it %.0f dB, all sound %.0f dB", names[i], Calc.db(loud), Calc.db(quiet),
                        Calc.db(Calc.rms(t.rec, 0, t.rec.length)));
                if (!t.played) r.warn(s + " - the tone did not play");
                else if (loud > quiet * 8 && loud > .002) r.pass(s);
                else r.warn(s + " - the microphone did not clearly hear the speaker");
            }
        } finally {
            restore(m);
        }
    }

    private static AudioDeviceInfo comm(AudioManager am, int type) {
        for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) if (d.getType() == type) return d;
        return null;
    }

    /** Call mode, routed to the given built-in device, at full call volume. */
    private static boolean call(Main m, Res r, int type) throws InterruptedException {
        AudioManager am = m.getSystemService(AudioManager.class);
        am.setMode(AudioManager.MODE_IN_COMMUNICATION);
        AudioDeviceInfo d = comm(am, type);
        String what = type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE ? "earpiece" : "speaker";
        if (d == null || !am.setCommunicationDevice(d)) { r.fail("cannot switch call audio to the " + what); return false; }
        am.setStreamVolume(AudioManager.STREAM_VOICE_CALL, am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL), 0);
        Thread.sleep(1000);
        AudioDeviceInfo now = am.getCommunicationDevice();
        if (now == null || now.getType() != type) r.warn("call audio did not move to the " + what);
        return true;
    }

    static void earpiece(Main m, Res r) throws Exception {
        remember(m);
        AudioTrack t = null;
        try {
            noHeadset(m, r);
            m.prompt("Next: a tone from the EARPIECE (top of the phone). Put the phone to your ear after you tap.", "Play");
            if (!call(m, r, AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)) return;
            short[] s = sine(1);
            t = track(s, AudioAttributes.USAGE_VOICE_COMMUNICATION);
            t.setLoopPoints(0, s.length, -1);
            t.play();
            r.person(m.ask("Do you hear the tone from the top earpiece, and NOT from the loud speaker?"), "tone from earpiece", "earpiece is wrong or silent");
        } finally {
            if (t != null) t.release();
            restore(m);
        }
    }

    static void echo(Main m, Res r) throws Exception {
        if (noMic(m, r)) return;
        remember(m);
        try {
            noHeadset(m, r);
            m.prompt("Call echo test. Put the phone on a table in a quiet room. Do not talk. The phone plays noise 3 times, about 7 s each.", "Start");
            short[] sound = speech(5);
            wav(m, "echo-played", sound);
            String[] names = {"speaker", "speaker, gain control off", "earpiece"};
            String[] files = {"echo-speaker", "echo-speaker-noagc", "echo-earpiece"};
            int good = 0;
            for (int i = 0; i < 3; i++) {
                m.say("Take " + (i + 1) + " of 3: " + names[i] + ". Stay quiet.");
                if (!call(m, r, i == 2 ? AudioDeviceInfo.TYPE_BUILTIN_EARPIECE : AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)) continue;
                Take t = take(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sound, AudioAttributes.USAGE_VOICE_COMMUNICATION, 1, 7, i == 1, r);
                wav(m, files[i], t.rec);
                if (silent(t.rec)) { r.warn(names[i] + ": the microphone gave only silence, echo not measured"); continue; }
                if (!t.played) { r.warn(names[i] + ": the sound did not play, echo not measured"); continue; }
                // Only the second half: the echo canceller needs a moment to adapt.
                int from = t.playedAt + RATE * 5 / 2, to = t.playedAt + RATE * 5;
                double quiet = Calc.db(Calc.rms(t.rec, RATE / 5, RATE * 95 / 100)), level = Calc.db(Calc.rms(t.rec, from, to));
                if (level < -100) { r.warn(names[i] + ": the microphone gave digital silence while the sound played, echo not measured"); continue; }
                double[] match = Calc.match(Arrays.copyOfRange(sound, RATE * 5 / 2, sound.length),
                        Arrays.copyOfRange(t.rec, from, Math.min(t.rec.length, to + RATE / 2)), 6, RATE / 2);
                String s = String.format(Locale.US, "%s: recorded %.0f dB (quiet room %.0f dB), match with played sound %.2f, delay %.0f ms",
                        names[i], level, quiet, match[0], match[1] * 1000 / RATE);
                // Guessed thresholds, so never FAIL.
                int e = Calc.echo(level, quiet, match[0]);
                if (e == 2) r.warn(s + " - echo is clearly audible");
                else if (e == 1) r.warn(s + " - loud, but it does not match the played sound: not clear, maybe room noise. Listen to the recording");
                else { r.info(s); good++; }
            }
            if (good > 0) r.pass("no clear echo in " + good + " of 3 takes (recordings are in the report)");
        } finally {
            restore(m);
        }
    }
}
