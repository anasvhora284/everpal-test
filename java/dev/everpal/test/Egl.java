package dev.everpal.test;

import android.opengl.*;
import android.view.Surface;

/** A small ES 3 context on the current thread, for a pbuffer or a window. */
final class Egl implements AutoCloseable {
    final EGLDisplay display;
    final EGLConfig config;
    final EGLSurface surface;
    private final EGLContext context;

    static final String QUAD = "#version 300 es\nvoid main(){vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);gl_Position=vec4(p*2.0-1.0,0,1);}";

    /** window == null: off screen. bufferSize > 0 prefers a config with that EGL_BUFFER_SIZE. recordable: for a video encoder. */
    Egl(Surface window, int w, int h, int bufferSize, boolean recordable) {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw fail("eglInitialize");
        int[] want = {
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, window == null ? EGL14.EGL_PBUFFER_BIT : EGL14.EGL_WINDOW_BIT,
                recordable ? 0x3142 /* EGL_RECORDABLE_ANDROID */ : EGL14.EGL_NONE, recordable ? 1 : EGL14.EGL_NONE,
                EGL14.EGL_NONE};
        EGLConfig[] all = new EGLConfig[256];
        int[] n = new int[1];
        if (!EGL14.eglChooseConfig(display, want, 0, all, 0, all.length, n, 0) || n[0] == 0) throw fail("no EGL config");
        EGLConfig pick = all[0];
        for (int i = 0; i < n[0]; i++) {
            if (attr(all[i], EGL14.EGL_RED_SIZE) != 8 || attr(all[i], EGL14.EGL_GREEN_SIZE) != 8) continue;
            if (attr(all[i], EGL14.EGL_DEPTH_SIZE) != 0 || attr(all[i], EGL14.EGL_SAMPLES) != 0) continue;
            if (bufferSize > 0 && attr(all[i], EGL14.EGL_BUFFER_SIZE) != bufferSize) continue;
            pick = all[i];
            break;
        }
        config = pick;
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE}, 0);
        if (context == EGL14.EGL_NO_CONTEXT) throw fail("eglCreateContext (no OpenGL ES 3?)");
        surface = window == null
                ? EGL14.eglCreatePbufferSurface(display, config, new int[]{EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE}, 0)
                : EGL14.eglCreateWindowSurface(display, config, window, new int[]{EGL14.EGL_NONE}, 0);
        if (surface == EGL14.EGL_NO_SURFACE) throw fail("eglCreateSurface");
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) throw fail("eglMakeCurrent");
    }

    int attr(EGLConfig c, int what) {
        int[] v = new int[1];
        EGL14.eglGetConfigAttrib(display, c, what, v, 0);
        return v[0];
    }

    void swap() {
        if (!EGL14.eglSwapBuffers(display, surface)) throw fail("eglSwapBuffers");
    }

    private static RuntimeException fail(String what) {
        return new RuntimeException(what + ": EGL error 0x" + Integer.toHexString(EGL14.eglGetError()));
    }

    static int program(String fragment) { return program(QUAD, fragment); }

    static int program(String vertex, String fragment) {
        int p = GLES30.glCreateProgram();
        int[] ok = new int[1];
        for (String[] s : new String[][]{{"v", vertex}, {"f", "#version 300 es\nprecision highp float;precision highp int;\n" + fragment}}) {
            int sh = GLES30.glCreateShader(s[0].equals("v") ? GLES30.GL_VERTEX_SHADER : GLES30.GL_FRAGMENT_SHADER);
            GLES30.glShaderSource(sh, s[1]);
            GLES30.glCompileShader(sh);
            GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new RuntimeException("shader compile: " + GLES30.glGetShaderInfoLog(sh));
            GLES30.glAttachShader(p, sh);
        }
        GLES30.glLinkProgram(p);
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) throw new RuntimeException("shader link: " + GLES30.glGetProgramInfoLog(p));
        return p;
    }

    @Override public void close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
        EGL14.eglDestroySurface(display, surface);
        EGL14.eglDestroyContext(display, context);
        EGL14.eglReleaseThread();
    }
}
