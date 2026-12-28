package dev.everpal.test;

import android.content.res.AssetFileDescriptor;
import android.graphics.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.media.*;
import android.opengl.EGLExt;
import android.opengl.GLES30;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Size;
import android.view.*;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.*;

/** Video decode, encode, playback, cameras. */
final class Media {
    private static final String[] ASSETS = {"avc.mp4", "hevc.mp4", "vp9.webm", "av1.mp4"};
    private static final int FRAMES = 90;

    private static List<String> hardware(String mime, boolean encoder) {
        List<String> out = new ArrayList<>();
        for (MediaCodecInfo c : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (c.isEncoder() != encoder || c.isAlias() || !c.isHardwareAccelerated()) continue;
            for (String t : c.getSupportedTypes()) if (t.equalsIgnoreCase(mime)) { out.add(c.getName()); break; }
        }
        return out;
    }

    static void decode(Main m, Res r) throws Exception {
        int ok = 0;
        for (String asset : ASSETS) {
            try (AssetFileDescriptor fd = m.getAssets().openFd(asset)) {
                MediaExtractor probe = new MediaExtractor();
                probe.setDataSource(fd);
                String mime = probe.getTrackFormat(0).getString(MediaFormat.KEY_MIME);
                probe.release();
                List<String> names = hardware(mime, false);
                if (names.isEmpty()) {
                    String s = asset + ": no hardware decoder, testing the default one";
                    if (asset.startsWith("av1")) r.info(s); else r.warn(s);   // MT6833 has no AV1 hardware
                    names = Collections.singletonList(null);
                }
                for (String name : names) {
                    m.say("Decoding " + asset + (name == null ? "" : " with " + name) + "...");
                    MediaExtractor ex = new MediaExtractor();
                    ex.setDataSource(fd);
                    if (check(m, r, ex, name, asset)) ok++;
                    if (Thread.interrupted()) throw new InterruptedException();
                }
            }
        }
        if (ok > 0) r.pass(ok + " decode runs correct");
    }

    /** Decodes track 0 to memory, checks frame count and the four quadrant colours. name == null: default decoder. */
    private static boolean check(Main m, Res r, MediaExtractor ex, String name, String label) throws InterruptedException {
        MediaCodec codec = null;
        try {
            MediaFormat f = ex.getTrackFormat(0);
            ex.selectTrack(0);
            codec = name == null ? MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)) : MediaCodec.createByCodecName(name);
            label += " [" + codec.getName() + "]";
            m.note(label);   // kept if the codec takes the whole app down
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            codec.configure(f, null, null, 0);
            codec.start();
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            int frames = 0, bad = 0;
            String firstBad = null;
            boolean inDone = false;
            long progress = SystemClock.elapsedRealtime(), began = progress;
            while (true) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                if (!inDone) {
                    int i = codec.dequeueInputBuffer(5000);
                    if (i >= 0) {
                        int n = ex.readSampleData(codec.getInputBuffer(i), 0);
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inDone = true;
                        } else {
                            codec.queueInputBuffer(i, 0, n, ex.getSampleTime(), 0);
                            ex.advance();
                        }
                    }
                }
                int o = codec.dequeueOutputBuffer(bi, 5000);
                if (o >= 0) {
                    progress = SystemClock.elapsedRealtime();
                    if (bi.size > 0) {
                        Image img = codec.getOutputImage(o);
                        if (img == null) { r.fail(label + ": decoder gives no readable picture"); return false; }
                        String colours = quadrants(img);
                        img.close();
                        if (colours != null) { bad++; if (firstBad == null) firstBad = "frame " + frames + " " + colours; }
                        frames++;
                    }
                    codec.releaseOutputBuffer(o, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                } else if (SystemClock.elapsedRealtime() - progress > 8000) {
                    r.fail(label + ": decoder stopped answering after " + frames + " frames");
                    return false;
                }
            }
            String stats = label + ": " + frames + " frames in " + (SystemClock.elapsedRealtime() - began) + " ms";
            if (bad > 0) { r.fail(stats + ", " + bad + " with wrong colours (" + firstBad + ")"); return false; }
            if (frames != FRAMES) { r.fail(stats + ", expected " + FRAMES); return false; }
            r.info(stats + ", colours correct");
            return true;
        } catch (InterruptedException e) {
            throw e;
        } catch (Exception e) {
            r.fail(label + ": " + e);
            return false;
        } finally {
            if (codec != null) try { codec.release(); } catch (RuntimeException ignored) { }
            ex.release();
        }
    }

    /** null if TL red, TR green, BL blue, BR grey; otherwise what was seen. */
    private static String quadrants(Image img) {
        android.graphics.Rect c = img.getCropRect();
        Image.Plane[] p = img.getPlanes();
        StringBuilder seen = new StringBuilder();
        boolean ok = true;
        for (int q = 0; q < 4; q++) {
            int x = c.left + c.width() * (q % 2 == 0 ? 1 : 3) / 4, y = c.top + c.height() * (q < 2 ? 1 : 3) / 4;
            int[] yuv = new int[3];
            for (int k = 0; k < 3; k++) {
                int px = k == 0 ? x : x / 2, py = k == 0 ? y : y / 2;
                yuv[k] = p[k].getBuffer().get(py * p[k].getRowStride() + px * p[k].getPixelStride()) & 255;
            }
            double l = 1.164 * (yuv[0] - 16), u = yuv[1] - 128, v = yuv[2] - 128;
            int red = clamp(l + 1.596 * v), green = clamp(l - .813 * v - .391 * u), blue = clamp(l + 2.018 * u);
            seen.append('(').append(red).append(',').append(green).append(',').append(blue).append(") ");
            if (q == 0) ok &= red > 170 && green < 90 && blue < 90;
            else if (q == 1) ok &= green > 170 && red < 90 && blue < 90;
            else if (q == 2) ok &= blue > 170 && red < 90 && green < 90;
            else ok &= Math.min(red, Math.min(green, blue)) > 90 && Math.max(red, Math.max(green, blue)) < 170;
        }
        return ok ? null : seen.toString();
    }

    private static int clamp(double v) { return (int) Math.max(0, Math.min(255, v)); }

    /* ---------- encode ---------- */

    static void encode(Main m, Res r) throws Exception {
        int ok = 0;
        for (String mime : new String[]{MediaFormat.MIMETYPE_VIDEO_AVC, MediaFormat.MIMETYPE_VIDEO_HEVC}) {
            String kind = mime.substring(6).toUpperCase(Locale.US);
            List<String> names = hardware(mime, true);
            if (names.isEmpty()) {
                r.warn(kind + ": no hardware encoder, testing the default one");
                names = Collections.singletonList(null);
            }
            for (String name : names) {
                m.say("Encoding " + kind + "...");
                File out = new File(m.getCacheDir(), "enc.mp4");
                try {
                    String used = record(m, mime, name, out);
                    MediaExtractor ex = new MediaExtractor();
                    ex.setDataSource(out.getPath());
                    if (ex.getTrackCount() == 0) { r.fail(used + ": the file has no video"); ex.release(); continue; }
                    r.info(used + ": " + out.length() / 1024 + " kB written");
                    if (check(m, r, ex, null, "encoded " + kind)) ok++;
                } catch (InterruptedException e) {
                    throw e;
                } catch (Exception e) {
                    r.fail(kind + " encoder " + (name == null ? "" : name) + ": " + e);
                } finally {
                    out.delete();
                }
            }
        }
        if (ok > 0) r.pass(ok + " encoded videos decode correctly");
    }

    private static String record(Main m, String mime, String name, File out) throws Exception {
        final int w = 1280, h = 720;
        MediaCodec codec = name == null ? MediaCodec.createEncoderByType(mime) : MediaCodec.createByCodecName(name);
        MediaMuxer mux = null;
        Surface surface = null;
        try {
            String used = codec.getName();
            m.note("encoding with " + used);
            MediaFormat f = MediaFormat.createVideoFormat(mime, w, h);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 6_000_000);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = codec.createInputSurface();
            codec.start();
            mux = new MediaMuxer(out.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int[] track = {-1};
            try (Egl e = new Egl(surface, 0, 0, 0, true)) {
                GLES30.glEnable(GLES30.GL_SCISSOR_TEST);
                for (int i = 0; i < FRAMES; i++) {
                    fill(0, h / 2, w / 2, h / 2, 1, 0, 0);
                    fill(w / 2, h / 2, w / 2, h / 2, 0, 1, 0);
                    fill(0, 0, w / 2, h / 2, 0, 0, 1);
                    fill(w / 2, 0, w / 2, h / 2, .5f, .5f, .5f);
                    fill(i * (w - 60) / FRAMES, h / 2 - 30, 60, 60, 1, 1, 1);
                    EGLExt.eglPresentationTimeANDROID(e.display, e.surface, i * 1_000_000_000L / 30);
                    e.swap();
                    drain(codec, mux, track, false);
                }
                codec.signalEndOfInputStream();
                drain(codec, mux, track, true);
            }
            if (track[0] < 0) throw new IllegalStateException("the encoder produced nothing");
            mux.stop();
            return used;
        } finally {
            if (mux != null) try { mux.release(); } catch (RuntimeException ignored) { }
            try { codec.release(); } catch (RuntimeException ignored) { }
            if (surface != null) surface.release();
        }
    }

    private static void fill(int x, int y, int w, int h, float r, float g, float b) {
        GLES30.glScissor(x, y, w, h);
        GLES30.glClearColor(r, g, b, 1);
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
    }

    private static void drain(MediaCodec c, MediaMuxer mux, int[] track, boolean toEnd) {
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        long until = SystemClock.elapsedRealtime() + 10000;
        while (true) {
            int o = c.dequeueOutputBuffer(bi, toEnd ? 10000 : 0);
            if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track[0] = mux.addTrack(c.getOutputFormat());
                mux.start();
            } else if (o >= 0) {
                ByteBuffer b = c.getOutputBuffer(o);
                if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && bi.size > 0 && track[0] >= 0) mux.writeSampleData(track[0], b, bi);
                c.releaseOutputBuffer(o, false);
                if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            } else if (!toEnd) {
                return;
            }
            if (toEnd && SystemClock.elapsedRealtime() > until) throw new IllegalStateException("the encoder did not finish");
        }
    }

    /* ---------- playback on screen ---------- */

    static void onScreen(Main m, Res r) throws Exception {
        List<MediaPlayer> players = new ArrayList<>();
        List<String> errors = new CopyOnWriteArrayList<>();
        int[] updates = {0};
        try {
            m.show(() -> {
                LinearLayout box = new LinearLayout(m);
                box.setOrientation(LinearLayout.VERTICAL);
                SurfaceView sv = new SurfaceView(m);
                TextureView tv = new TextureView(m);
                for (View v : new View[]{sv, tv}) {
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 0, 1);
                    p.setMargins(0, m.dp(4), 0, m.dp(4));
                    box.addView(v, p);
                }
                sv.getHolder().addCallback(new SurfaceHolder.Callback() {
                    @Override public void surfaceCreated(SurfaceHolder h) { play(m, h.getSurface(), "SurfaceView", players, errors); }
                    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int ht) { }
                    @Override public void surfaceDestroyed(SurfaceHolder h) { }
                });
                tv.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                    @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) { play(m, new Surface(t), "TextureView", players, errors); }
                    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) { }
                    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) { return true; }
                    @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { updates[0]++; }
                });
                return box;
            });
            m.say("Playing two videos...");
            Thread.sleep(3000);
            Boolean a = m.ask("Do BOTH videos play smoothly: red, green, blue, grey squares and a moving white box?");
            for (String e : errors) r.fail(e);
            if (players.size() < 2) r.fail("only " + players.size() + " of 2 players started");
            else if (updates[0] < 10) r.fail("TextureView video shows no frames");
            r.person(a, "both videos play correctly", "video on screen is wrong");
        } finally {
            Main.MAIN.post(() -> { for (MediaPlayer p : players) p.release(); players.clear(); });
        }
    }

    private static void play(Main m, Surface s, String where, List<MediaPlayer> players, List<String> errors) {
        MediaPlayer p = new MediaPlayer();
        try (AssetFileDescriptor fd = m.getAssets().openFd("avc.mp4")) {
            p.setDataSource(fd);
            p.setSurface(s);
            p.setLooping(true);
            p.setOnErrorListener((x, what, extra) -> { errors.add(where + " playback error " + what + "/" + extra); return true; });
            p.setOnPreparedListener(MediaPlayer::start);
            p.prepareAsync();
            players.add(p);
        } catch (Exception e) {
            p.release();
            errors.add(where + ": " + e);
        }
    }

    /* ---------- cameras ---------- */

    static void cameras(Main m, Res r) throws Exception {
        if (!m.has(android.Manifest.permission.CAMERA)) { r.skip("camera permission not given"); return; }
        CameraManager cm = m.getSystemService(CameraManager.class);
        String[] ids = cm.getCameraIdList();
        if (ids.length == 0) { r.fail("no cameras"); return; }
        r.info(ids.length + " cameras listed");
        HandlerThread ht = new HandlerThread("camera");
        ht.start();
        try {
            for (String id : ids) {
                m.note("camera " + id);
                try {
                    camera(m, r, cm, id, new Handler(ht.getLooper()));
                } catch (InterruptedException | Main.Abort e) {
                    throw e;
                } catch (Exception e) {
                    r.fail("camera " + id + ": " + e);
                }
            }
        } finally {
            ht.quitSafely();
        }
    }

    private static <T> T get(CompletableFuture<T> f, String what) throws Exception {
        try {
            return f.get(10, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new Exception("no answer when " + what);
        } catch (ExecutionException e) {
            throw new Exception(what + " failed: " + e.getCause().getMessage());
        }
    }

    private static void camera(Main m, Res r, CameraManager cm, String id, Handler h) throws Exception {
        CameraCharacteristics c = cm.getCameraCharacteristics(id);
        Integer facing = c.get(CameraCharacteristics.LENS_FACING);
        String name = "camera " + id + (facing == null ? "" : facing == 0 ? " (front)" : facing == 1 ? " (back)" : " (external)");
        android.hardware.camera2.params.StreamConfigurationMap map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Comparator<Size> area = Comparator.comparingLong(s -> (long) s.getWidth() * s.getHeight());
        Size jpeg = Collections.max(Arrays.asList(map.getOutputSizes(ImageFormat.JPEG)), area);
        Size preview = jpeg;
        for (Size s : map.getOutputSizes(SurfaceTexture.class))
            if (s.getWidth() <= 1920 && s.getWidth() * 3 == s.getHeight() * 4) { if (preview == jpeg || area.compare(s, preview) > 0) preview = s; }
        if (preview == jpeg) preview = map.getOutputSizes(SurfaceTexture.class)[0];

        m.say("Opening " + name + "...");
        CompletableFuture<SurfaceTexture> texture = new CompletableFuture<>();
        int[] shown = {0};
        int[] box = m.contentSize();
        Size pv = preview;
        m.show(() -> {
            FrameLayout f = new FrameLayout(m);
            TextureView t = new TextureView(m);
            t.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override public void onSurfaceTextureAvailable(SurfaceTexture s, int w, int ht) { texture.complete(s); }
                @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int ht) { }
                @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) { return true; }
                @Override public void onSurfaceTextureUpdated(SurfaceTexture s) { shown[0]++; }
            });
            int w = Math.min(box[0], box[1] * pv.getHeight() / pv.getWidth());
            f.addView(t, new FrameLayout.LayoutParams(w, w * pv.getWidth() / pv.getHeight(), Gravity.CENTER));
            return f;
        });
        SurfaceTexture st = get(texture, "making the preview");
        st.setDefaultBufferSize(preview.getWidth(), preview.getHeight());
        Surface surface = new Surface(st);
        ImageReader reader = ImageReader.newInstance(jpeg.getWidth(), jpeg.getHeight(), ImageFormat.JPEG, 2);
        CompletableFuture<CameraDevice> opened = new CompletableFuture<>();
        CameraDevice dev = null;
        try {
            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice d) { if (!opened.complete(d)) d.close(); }
                @Override public void onDisconnected(CameraDevice d) { opened.completeExceptionally(new Exception("disconnected")); d.close(); }
                @Override public void onError(CameraDevice d, int e) { opened.completeExceptionally(new Exception("camera error " + e)); d.close(); }
            }, h);
            dev = get(opened, "opening");
            CompletableFuture<CameraCaptureSession> ready = new CompletableFuture<>();
            dev.createCaptureSession(new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    Arrays.asList(new OutputConfiguration(surface), new OutputConfiguration(reader.getSurface())), h::post,
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession s) { ready.complete(s); }
                        @Override public void onConfigureFailed(CameraCaptureSession s) { ready.completeExceptionally(new Exception("configure failed")); }
                    }));
            CameraCaptureSession session = get(ready, "setting up");
            CaptureRequest.Builder pb = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            pb.addTarget(surface);
            session.setRepeatingRequest(pb.build(), null, h);
            m.say(name + ": preview...");
            Thread.sleep(2500);
            int previewFrames = shown[0];
            CompletableFuture<byte[]> photo = new CompletableFuture<>();
            reader.setOnImageAvailableListener(rd -> {
                try (Image img = rd.acquireLatestImage()) {
                    if (img == null) return;
                    ByteBuffer b = img.getPlanes()[0].getBuffer();
                    byte[] a = new byte[b.remaining()];
                    b.get(a);
                    photo.complete(a);
                }
            }, h);
            CaptureRequest.Builder sb = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            sb.addTarget(reader.getSurface());
            session.capture(sb.build(), null, h);
            byte[] bytes = get(photo, "taking a photo");
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = 16;
            Bitmap bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, o);   // never saved
            if (bm == null) { r.fail(name + ": photo cannot be decoded"); return; }
            long sum = 0;
            for (int y = 0; y < bm.getHeight(); y++) for (int x = 0; x < bm.getWidth(); x++) {
                int p = bm.getPixel(x, y);
                sum += (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10;
            }
            long mean = sum / ((long) bm.getWidth() * bm.getHeight());
            r.info(name + ": photo " + jpeg + ", brightness " + mean + "/255, " + previewFrames + " preview frames");
            if (previewFrames < 5) r.fail(name + ": no live preview");
            if (mean < 3) r.fail(name + ": photo is black"); else if (mean < 12) r.warn(name + ": photo is very dark (lens covered?)");
            r.person(m.ask(name + ": is the live picture correct (not black, not garbled)? Point it at something bright."),
                    name + " picture", name + " picture is wrong");
        } finally {
            opened.cancel(false);
            if (dev != null) dev.close();
            reader.close();
            surface.release();
        }
    }
}
