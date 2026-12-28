package dev.everpal.test;

/** Native code. Text results: a line starting with "FAIL " is a failure. */
final class N {
    static { System.loadLibrary("everpal"); }
    static native String vulkan(android.view.Surface s);
    static native String ram();
    static native int hog(int mb);
    static native long hogCheck();
    static native void hogFree();
    static native void dropCache(int fd);
}
