package dev.everpal.test;

import android.graphics.*;
import android.opengl.GLES30;
import android.opengl.GLSurfaceView;
import android.os.SystemClock;
import android.view.*;
import android.widget.FrameLayout;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** OpenGL, Vulkan, UI drawing, display. */
final class Gfx {
    static String gpuName() {
        String[] out = {"unknown"};
        Thread t = new Thread(() -> {
            try (Egl e = new Egl(null, 16, 16, 0, false)) {
                out[0] = GLES30.glGetString(GLES30.GL_RENDERER) + " (" + GLES30.glGetString(GLES30.GL_VENDOR) + "), " + GLES30.glGetString(GLES30.GL_VERSION);
            } catch (RuntimeException x) { out[0] = "error: " + x.getMessage(); }
        });
        t.start();
        try { t.join(10000); } catch (InterruptedException ignored) { }
        return out[0];
    }

    /* ---------- off screen OpenGL ES, checked against the CPU ---------- */

    private static final int S = 256;

    private static ByteBuffer read() {
        ByteBuffer b = ByteBuffer.allocateDirect(S * S * 4).order(ByteOrder.nativeOrder());
        GLES30.glReadPixels(0, 0, S, S, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, b);
        return b;
    }

    private static int[] rgb(ByteBuffer b, int x, int y) {
        int i = (y * S + x) * 4;
        return new int[]{b.get(i) & 255, b.get(i + 1) & 255, b.get(i + 2) & 255};
    }

    private static int wrong(ByteBuffer b, boolean inverted) {
        int bad = 0;
        for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
            int[] want = {x, y, (x * 7 + y * 13) & 255}, got = rgb(b, x, y);
            for (int c = 0; c < 3; c++) if (Math.abs(got[c] - (inverted ? 255 - want[c] : want[c])) > 1) { bad++; break; }
        }
        return bad;
    }

    static void gles(Main m, Res r) {
        m.say("Drawing and reading back...");
        try (Egl e = new Egl(null, S, S, 0, false)) {
            GLES30.glViewport(0, 0, S, S);
            // 1. shader maths
            GLES30.glUseProgram(Egl.program("out vec4 o;void main(){ivec2 p=ivec2(gl_FragCoord.xy);o=vec4(p.x,p.y,(p.x*7+p.y*13)&255,255)/255.0;}"));
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
            ByteBuffer first = read();
            int bad = wrong(first, false);
            if (bad > 0) r.fail("drawing: " + bad + " wrong pixels"); else r.info("drawing correct");
            // 2. texture: upload that picture, draw it inverted
            int[] tex = new int[1];
            GLES30.glGenTextures(1, tex, 0);
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex[0]);
            first.position(0);
            GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, S, S, 0, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, first);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST);
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST);
            GLES30.glUseProgram(Egl.program("uniform sampler2D t;out vec4 o;void main(){o=vec4(1.0-texelFetch(t,ivec2(gl_FragCoord.xy),0).rgb,1);}"));
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
            bad = wrong(read(), true);
            if (bad > 0) r.fail("texture: " + bad + " wrong pixels"); else r.info("texture correct");
            // 3. multisample: a diagonal edge resolved to a normal buffer
            int[] max = new int[1], fb = new int[2], rb = new int[2];
            GLES30.glGetIntegerv(GLES30.GL_MAX_SAMPLES, max, 0);
            GLES30.glGenFramebuffers(2, fb, 0);
            GLES30.glGenRenderbuffers(2, rb, 0);
            for (int i = 0; i < 2; i++) {
                GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, rb[i]);
                if (i == 0) GLES30.glRenderbufferStorageMultisample(GLES30.GL_RENDERBUFFER, Math.min(4, max[0]), GLES30.GL_RGBA8, S, S);
                else GLES30.glRenderbufferStorage(GLES30.GL_RENDERBUFFER, GLES30.GL_RGBA8, S, S);
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[i]);
                GLES30.glFramebufferRenderbuffer(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_RENDERBUFFER, rb[i]);
                if (GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) != GLES30.GL_FRAMEBUFFER_COMPLETE) { r.fail("multisample buffer cannot be created"); return; }
            }
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[0]);
            GLES30.glClearColor(0, 0, 0, 1);
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT);
            // one triangle with slanted edges
            GLES30.glUseProgram(Egl.program("#version 300 es\nvoid main(){int i=gl_VertexID;gl_Position=vec4(i==0?-1.0:i==1?1.0:-0.5,i==0?-1.0:i==1?-0.3:1.0,0.0,1.0);}",
                    "out vec4 o;void main(){o=vec4(1);}"));
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
            GLES30.glBindFramebuffer(GLES30.GL_READ_FRAMEBUFFER, fb[0]);
            GLES30.glBindFramebuffer(GLES30.GL_DRAW_FRAMEBUFFER, fb[1]);
            GLES30.glBlitFramebuffer(0, 0, S, S, 0, 0, S, S, GLES30.GL_COLOR_BUFFER_BIT, GLES30.GL_NEAREST);
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fb[1]);
            ByteBuffer b = read();
            int white = 0, black = 0, mixed = 0;
            for (int y = 0; y < S; y++) for (int x = 0; x < S; x++) {
                int v = rgb(b, x, y)[0];
                if (v > 250) white++; else if (v < 5) black++; else mixed++;
            }
            String msg = "multisample x" + Math.min(4, max[0]) + ": " + white + " inside, " + black + " outside, " + mixed + " edge pixels";
            if (white == 0 || black == 0) r.fail(msg); else if (mixed == 0) r.warn(msg + " (no smoothing)"); else r.info(msg);
            int err = GLES30.glGetError();
            if (err != GLES30.GL_NO_ERROR) r.fail("GL error 0x" + Integer.toHexString(err));
            r.pass("off screen drawing checked");
        }
    }

    /* ---------- on screen load ---------- */

    static void gpuLoad(Main m, Res r) throws Exception {
        int[] frames = {0};
        String[] error = {null};
        GLSurfaceView v = m.show(() -> {
            GLSurfaceView g = new GLSurfaceView(m);
            g.setEGLContextClientVersion(3);
            g.setRenderer(new GLSurfaceView.Renderer() {
                int program, time;
                final long start = SystemClock.elapsedRealtime();
                @Override public void onSurfaceCreated(GL10 x, EGLConfig c) {
                    try {
                        program = Egl.program("uniform float t;out vec4 o;void main(){vec2 p=gl_FragCoord.xy/400.0;vec3 c=vec3(0);"
                                + "for(int i=0;i<60;i++){float f=float(i);p+=0.04*vec2(sin(p.y*3.0+t+f),cos(p.x*3.0-t+f));c+=0.5+0.5*cos(vec3(0,2,4)+p.x+p.y+f*0.1);}"
                                + "o=vec4(clamp((c/60.0-0.5)*3.0+0.5,0.0,1.0),1);}");
                        time = GLES30.glGetUniformLocation(program, "t");
                    } catch (RuntimeException e) { error[0] = e.getMessage(); }
                }
                @Override public void onSurfaceChanged(GL10 x, int w, int h) { GLES30.glViewport(0, 0, w, h); }
                @Override public void onDrawFrame(GL10 x) {
                    GLES30.glUseProgram(program);
                    GLES30.glUniform1f(time, (SystemClock.elapsedRealtime() - start) / 1000f);
                    GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
                    frames[0]++;
                }
            });
            return g;
        });
        m.say("Watch the colours for 10 s. They should move without flashes, blocks or black areas.");
        Thread.sleep(1000);
        int from = frames[0];
        long t = SystemClock.elapsedRealtime();
        Thread.sleep(10000);
        double fps = (frames[0] - from) * 1000.0 / (SystemClock.elapsedRealtime() - t);
        if (error[0] != null) { r.fail(error[0]); return; }
        String rate = String.format(Locale.US, "heavy shader: %.0f fps", fps);
        // Mali-G57 MC2 does 9-10 fps here on every driver, the shader is meant to be too heavy
        if (fps < 8) r.warn(rate + " (slow, 9-10 is normal)"); else r.info(rate + " (9-10 is normal)");
        if (frames[0] == from) { r.fail("the GPU drew no frames"); return; }
        r.person(m.ask("Was the moving picture clean: no flashes, blocks or black areas?"), "clean picture under GPU load", "broken picture under GPU load");
    }

    /* ---------- the surface type that games such as BGMI use ---------- */

    /** A surface plus a latch that opens when it exists. */
    static SurfaceView surface(Main m, CountDownLatch ready, int w, int h, boolean full) {
        return m.show(() -> {
            SurfaceView s = new SurfaceView(m);
            if (w > 0) s.getHolder().setFixedSize(w, h);
            s.getHolder().addCallback(new SurfaceHolder.Callback() {
                @Override public void surfaceCreated(SurfaceHolder x) { }
                @Override public void surfaceChanged(SurfaceHolder x, int f, int nw, int nh) {
                    if (w == 0 || nw == w) ready.countDown();
                }
                @Override public void surfaceDestroyed(SurfaceHolder x) { }
            });
            return s;
        }, full);
    }

    private static final String PHOTO = "uniform float t;out vec4 o;"
            + "float h(vec2 p){return fract(sin(dot(p,vec2(127.1,311.7)))*43758.5453);}"
            + "float n(vec2 p){vec2 i=floor(p),f=fract(p);f=f*f*(3.0-2.0*f);return mix(mix(h(i),h(i+vec2(1,0)),f.x),mix(h(i+vec2(0,1)),h(i+vec2(1,1)),f.x),f.y);}"
            + "void main(){vec2 p=vec2(gl_FragCoord.x,1600.0-gl_FragCoord.y);vec2 q=p+vec2(t*40.0,0);"
            + "vec3 sky=mix(vec3(0.25,0.45,0.85),vec3(0.95,0.75,0.55),p.y/900.0);float cloud=n(q/140.0)*0.6+n(q/50.0)*0.3+n(q/18.0)*0.1;"
            + "vec3 c=mix(sky,vec3(1),smoothstep(0.55,0.85,cloud));"
            + "float hill=950.0+120.0*n(vec2(q.x/190.0,3.0));if(p.y>hill)c=mix(vec3(0.16,0.45,0.16),vec3(0.34,0.25,0.12),n(q/30.0))*(0.8+0.3*n(q/6.0));"
            + "if(p.y>1040.0&&p.y<1120.0)c=vec3(floor(p.x/90.0)/7.0);"
            + "if(p.y>1120.0&&p.y<1200.0){int k=int(p.x/120.0);c=k==0?vec3(1,0,0):k==1?vec3(0,1,0):k==2?vec3(0,0,1):k==3?vec3(1,1,0):k==4?vec3(0.93,0.72,0.6):vec3(1);}"
            + "if(p.y>1200.0&&p.y<1280.0)c=vec3(p.x/720.0);"
            + "o=vec4(c,1);}";

    static void bgmi(Main m, Res r) throws Exception {
        m.prompt("Next: a picture drawn the way some games (BGMI) draw it.\nLook at it with your EYES. A screenshot will look fine even when the screen is broken.", "Show it");
        CountDownLatch ready = new CountDownLatch(1);
        SurfaceView v = surface(m, ready, 720, 1600, true);
        if (!ready.await(10, TimeUnit.SECONDS)) { r.fail("no 720x1600 surface was created"); return; }
        boolean[] stop = {false};
        int[] frames = {0};
        String[] info = {null, null};   // description, error
        Thread draw = new Thread(() -> {
            try (Egl e = new Egl(v.getHolder().getSurface(), 0, 0, 24, false)) {
                int[] id = new int[1];
                android.opengl.EGL14.eglGetConfigAttrib(e.display, e.config, android.opengl.EGL14.EGL_NATIVE_VISUAL_ID, id, 0);
                info[0] = "EGL config R" + e.attr(e.config, android.opengl.EGL14.EGL_RED_SIZE) + "G" + e.attr(e.config, android.opengl.EGL14.EGL_GREEN_SIZE)
                        + "B" + e.attr(e.config, android.opengl.EGL14.EGL_BLUE_SIZE) + "A" + e.attr(e.config, android.opengl.EGL14.EGL_ALPHA_SIZE)
                        + ", buffer size " + e.attr(e.config, android.opengl.EGL14.EGL_BUFFER_SIZE) + ", native visual id " + id[0];
                int p = Egl.program(PHOTO), t = GLES30.glGetUniformLocation(p, "t");
                GLES30.glViewport(0, 0, 720, 1600);
                GLES30.glUseProgram(p);
                long start = SystemClock.elapsedRealtime();
                while (!stop[0]) {
                    GLES30.glUniform1f(t, (SystemClock.elapsedRealtime() - start) / 1000f);
                    GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
                    e.swap();
                    frames[0]++;
                }
            } catch (RuntimeException x) {
                info[1] = x.getMessage();
            }
        });
        draw.start();
        Boolean a;
        try {
            Thread.sleep(3000);
            a = m.ask("Is the picture clean: no blocks, grain, stripes or wrong colours? (Trust your eyes, not a screenshot.)");
        } finally {
            stop[0] = true;
            draw.join(3000);
        }
        if (info[0] != null) r.info(info[0]);
        r.info(frames[0] + " frames drawn at 720x1600");
        if (info[1] != null || frames[0] == 0) { r.fail("game surface: " + (info[1] == null ? "no frames" : info[1])); return; }
        r.person(a, "game-style surface looks clean", "game-style surface is shown broken (screenshot will not show this)");
    }

    static void vulkan(Main m, Res r) throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        SurfaceView v = surface(m, ready, 0, 0, false);
        if (!ready.await(10, TimeUnit.SECONDS)) { r.fail("no surface was created"); return; }
        m.say("Vulkan: computing, then red, green, blue on screen...");
        String t = N.vulkan(v.getHolder().getSurface());
        if (r.nativeText(t)) r.pass("Vulkan compute and screen output work");
    }

    static void ui(Main m, Res r) throws Exception {
        List<android.animation.ValueAnimator> anims = new ArrayList<>();
        int[] c = new int[2];   // frames, late
        android.os.HandlerThread ht = new android.os.HandlerThread("metrics");
        ht.start();
        Window.OnFrameMetricsAvailableListener l = (w, fm, dropped) -> {
            if (fm.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 1) return;
            c[0]++;
            if (fm.getMetric(FrameMetrics.TOTAL_DURATION) > fm.getMetric(FrameMetrics.DEADLINE)) c[1]++;
        };
        try {
            m.say("Animation and blur for 8 s...");
            m.show(() -> {
                FrameLayout box = new FrameLayout(m);
                FrameLayout moving = new FrameLayout(m);
                Random rnd = new Random(3);
                int w = m.getResources().getDisplayMetrics().widthPixels, h = m.getResources().getDisplayMetrics().heightPixels;
                for (int i = 0; i < 150; i++) {
                    View q = new View(m);
                    q.setBackgroundColor(0xff000000 | rnd.nextInt(0x1000000));
                    q.setElevation(m.dp(4));
                    moving.addView(q, new FrameLayout.LayoutParams(m.dp(56), m.dp(56)));
                    android.animation.ValueAnimator a = android.animation.ValueAnimator.ofFloat(0, 1);
                    float x0 = rnd.nextInt(w), y0 = rnd.nextInt(h * 2 / 3), x1 = rnd.nextInt(w), y1 = rnd.nextInt(h * 2 / 3);
                    a.setDuration(700 + rnd.nextInt(900));
                    a.setRepeatCount(-1);
                    a.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                    a.addUpdateListener(u -> {
                        float f = (float) u.getAnimatedValue();
                        q.setTranslationX(x0 + (x1 - x0) * f);
                        q.setTranslationY(y0 + (y1 - y0) * f);
                        q.setRotation(360 * f);
                    });
                    a.start();
                    anims.add(a);
                }
                moving.setRenderEffect(RenderEffect.createBlurEffect(8, 8, Shader.TileMode.CLAMP));
                box.addView(moving);
                m.getWindow().addOnFrameMetricsAvailableListener(l, new android.os.Handler(ht.getLooper()));
                return box;
            });
            Thread.sleep(8000);
        } finally {
            Main.MAIN.post(() -> {
                for (android.animation.ValueAnimator a : anims) a.cancel();
                try { m.getWindow().removeOnFrameMetricsAvailableListener(l); } catch (IllegalArgumentException ignored) { }
                ht.quitSafely();
            });
        }
        if (c[0] < 10) { r.warn("only " + c[0] + " frames measured (screen off?)"); return; }
        int late = c[1] * 100 / c[0];
        String msg = c[0] + " frames, " + late + " % late";
        if (late > 20) r.warn(msg + " (stutter)"); else r.pass(msg);
    }

    /* ---------- display ---------- */

    static void colours(Main m, Res r) throws Exception {
        Display d = m.getDisplay();
        Display.Mode mode = d.getMode();
        r.info("panel " + mode.getPhysicalWidth() + "x" + mode.getPhysicalHeight() + " @ " + Math.round(mode.getRefreshRate())
                + " Hz, HDR " + d.isHdr() + ", wide colour " + d.isWideColorGamut());
        String[] names = {"red", "green", "blue", "white", "black", "smooth grey and colour ramps"};
        int[] solid = {Color.RED, Color.GREEN, Color.BLUE, Color.WHITE, Color.BLACK};
        m.prompt("Next: full screen colours. Look for dead dots, lines, tint and uneven light. Tap the screen to go on.", "Start");
        for (int i = 0; i < names.length; i++) {
            int n = i;
            m.show(() -> {
                View x = new View(m) {
                    final Paint p = new Paint();
                    @Override protected void onDraw(Canvas c) {
                        int w = getWidth(), h = getHeight();
                        if (n < 5) c.drawColor(solid[n]);
                        else for (int k = 0; k < 4; k++) {
                            int end = new int[]{Color.WHITE, Color.RED, Color.GREEN, Color.BLUE}[k];
                            p.setShader(new LinearGradient(0, 0, w, 0, Color.BLACK, end, Shader.TileMode.CLAMP));
                            c.drawRect(0, h * k / 4f, w, h * (k + 1) / 4f, p);
                        }
                        p.setShader(null);
                        p.setColor(n == 3 || n == 1 ? Color.BLACK : Color.WHITE);
                        p.setTextSize(m.dp(16));
                        p.setTextAlign(Paint.Align.CENTER);
                        c.drawText(names[n] + " - tap", w / 2f, h / 2f, p);
                    }
                };
                x.setOnClickListener(y -> m.answer("next"));
                return x;
            }, true);
            m.panel(false);
            m.await(0);
        }
        m.clear();
        r.person(m.ask("Were all colours right, with no dead dots, lines, tint or steps?"), "display colours", "display colours are wrong");
    }

    static void refresh(Main m, Res r) throws Exception {
        Display d = m.getDisplay();
        Display.Mode now = d.getMode(), best = now;
        StringBuilder modes = new StringBuilder();
        for (Display.Mode x : d.getSupportedModes()) {
            modes.append(x.getPhysicalWidth()).append('x').append(x.getPhysicalHeight()).append('@').append(Math.round(x.getRefreshRate())).append(' ');
            if (x.getPhysicalWidth() == now.getPhysicalWidth() && x.getRefreshRate() > best.getRefreshRate()) best = x;
        }
        r.info("modes: " + modes);
        int id = best.getModeId();
        m.say("Measuring the refresh rate...");
        View spin = m.show(() -> {
            View v = new View(m) {
                float a;
                final Paint p = new Paint();
                @Override protected void onDraw(Canvas c) {
                    p.setColor(Color.WHITE);
                    c.rotate(a += 3, getWidth() / 2f, getHeight() / 2f);
                    c.drawRect(getWidth() / 2f - 10, getHeight() / 2f - m.dp(100), getWidth() / 2f + 10, getHeight() / 2f + m.dp(100), p);
                    postInvalidateOnAnimation();   // keeps adaptive screens at full rate
                }
            };
            WindowManager.LayoutParams p = m.getWindow().getAttributes();
            p.preferredDisplayModeId = id;
            m.getWindow().setAttributes(p);
            return v;
        });
        Thread.sleep(1500);
        long[] t = new long[2];
        int[] n = {0};
        CountDownLatch done = new CountDownLatch(1);
        Main.MAIN.post(() -> Choreographer.getInstance().postFrameCallback(new Choreographer.FrameCallback() {
            @Override public void doFrame(long ns) {
                if (t[0] == 0) t[0] = ns; else n[0]++;
                t[1] = ns;
                if (ns - t[0] < 3_000_000_000L) Choreographer.getInstance().postFrameCallback(this); else done.countDown();
            }
        }));
        if (!done.await(10, TimeUnit.SECONDS)) { r.fail("no frame callbacks"); return; }
        double hz = n[0] * 1e9 / (t[1] - t[0]), want = best.getRefreshRate();
        String msg = String.format(Locale.US, "highest mode %.0f Hz, measured %.1f Hz", want, hz);
        if (Math.abs(hz - want) > want * .05) r.fail(msg); else r.pass(msg);
    }
}
