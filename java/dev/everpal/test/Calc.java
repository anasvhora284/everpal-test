package dev.everpal.test;

/** Pure maths, no Android classes, so check/CalcCheck.java can run it on the PC. */
final class Calc {
    static double db(double x) { return 20 * Math.log10(Math.max(x, 1e-7)); }

    static double rms(short[] s, int from, int to) {
        double e = 0; from = Math.max(0, from); to = Math.min(s.length, to);
        for (int i = from; i < to; i++) e += (double) s[i] * s[i];
        return to > from ? Math.sqrt(e / (to - from)) / 32768 : 0;
    }

    /** Level of one frequency, 0..1. */
    static double tone(short[] s, int from, int to, double hz, int rate) {
        double re = 0, im = 0, w = 2 * Math.PI * hz / rate; to = Math.min(to, s.length); int n = to - from;
        if (n <= 0) return 0;
        for (int i = from; i < to; i++) { re += s[i] * Math.cos(w * i); im += s[i] * Math.sin(w * i); }
        return 2 * Math.hypot(re, im) / n / 32768;
    }

    /** Best match of ref inside rec: {correlation 0..1, lag in samples}. Both are thinned by step first. */
    static double[] match(short[] ref, short[] rec, int step, int maxLag) {
        float[] a = thin(ref, step), b = thin(rec, step); double best = 0; int at = 0;
        int n = Math.min(a.length, b.length - maxLag / step); if (n < 100) return new double[]{0, 0};
        double ea = 0; for (int i = 0; i < n; i++) ea += a[i] * a[i];
        for (int l = 0; l < maxLag / step; l++) {
            double x = 0, eb = 0; for (int i = 0; i < n; i++) { x += a[i] * b[i + l]; eb += b[i + l] * b[i + l]; }
            double c = Math.abs(x) / Math.sqrt(ea * eb + 1e-9); if (c > best) { best = c; at = l * step; }
        }
        return new double[]{best, at};
    }
    private static float[] thin(short[] s, int k) {
        float[] o = new float[s.length / k]; for (int i = 0; i < o.length; i++) { float t = 0; for (int j = 0; j < k; j++) t += s[i * k + j]; o[i] = t / k; } return o;
    }

    /** Resample x/y/z rows {tNs,x,y,z} to a fixed step. */
    static double[][] grid(java.util.List<double[]> in, double t0, double t1, double dt) {
        int n = (int) ((t1 - t0) / dt), k = 0; double[][] o = new double[n][3];
        for (int i = 0; i < n; i++) {
            double t = t0 + i * dt; while (k < in.size() - 2 && in.get(k + 1)[0] < t) k++;
            double[] a = in.get(k), b = in.get(k + 1); double f = b[0] > a[0] ? Math.max(0, Math.min(1, (t - a[0]) / (b[0] - a[0]))) : 0;
            for (int c = 0; c < 3; c++) o[i][c] = a[c + 1] + f * (b[c + 1] - a[c + 1]);
        }
        return o;
    }

    static final int[][] PERM = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};

    /**
     * Gyro against gravity: while the phone turns, gravity in phone axes changes by -(w x g) dt.
     * Returns {fit as is (1 = perfect), best fit, best permutation, best sign bits, best delay in s, scale}.
     */
    static double[] gyroFit(java.util.List<double[]> acc, java.util.List<double[]> gyr) {
        // null = under 2 s of common data: nothing can be measured (an empty comparison would look perfect).
        if (acc.size() < 20 || gyr.size() < 20 || Math.min(acc.get(acc.size() - 1)[0], gyr.get(gyr.size() - 1)[0]) - Math.max(acc.get(0)[0], gyr.get(0)[0]) < 2) return null;
        double dt = 0.01, t0 = Math.max(acc.get(0)[0], gyr.get(0)[0]) + .2, t1 = Math.min(acc.get(acc.size() - 1)[0], gyr.get(gyr.size() - 1)[0]) - .2;
        double[][] g = grid(acc, t0, t1, dt), w = grid(gyr, t0, t1, dt); g = smooth(g); w = smooth(w);
        double asIs = err(g, w, PERM[0], 0, 0, 1), best = asIs; int bp = 0, bs = 0;
        for (int p = 0; p < 6; p++) for (int s = 0; s < 8; s++) { double e = err(g, w, PERM[p], s, 0, 1); if (e < best) { best = e; bp = p; bs = s; } }
        int bl = 0; double be = err(g, w, PERM[bp], bs, 0, 1);
        for (int l = -15; l <= 15; l++) { double e = err(g, w, PERM[bp], bs, l, 1); if (e < be) { be = e; bl = l; } }
        double sc = 1, se = Double.MAX_VALUE; for (double k = .5; k <= 2; k += .02) { double e = err(g, w, PERM[bp], bs, bl, k); if (e < se) { se = e; sc = k; } }
        return new double[]{1 - asIs, 1 - best, bp, bs, bl * dt, 1 / sc};
    }
    private static double[][] smooth(double[][] a) {
        double[][] o = new double[a.length][3]; int r = 4;
        for (int i = 0; i < a.length; i++) for (int c = 0; c < 3; c++) { double s = 0; int n = 0; for (int j = Math.max(0, i - r); j <= Math.min(a.length - 1, i + r); j++) { s += a[j][c]; n++; } o[i][c] = s / n; }
        return o;
    }
    private static double err(double[][] g, double[][] w, int[] p, int sg, int lag, double scale) {
        int step = 10, m = 16; double e = 0, tot = 1e-9;
        for (int i = m; i + step + m < g.length; i += 3) {
            double[] s = new double[3];
            for (int j = 0; j < step; j++) {
                double[] v = w[i + j + lag], q = g[i + j];
                double x = v[p[0]] * ((sg & 1) != 0 ? -1 : 1) * scale, y = v[p[1]] * ((sg & 2) != 0 ? -1 : 1) * scale, z = v[p[2]] * ((sg & 4) != 0 ? -1 : 1) * scale;
                s[0] -= (y * q[2] - z * q[1]) * .01; s[1] -= (z * q[0] - x * q[2]) * .01; s[2] -= (x * q[1] - y * q[0]) * .01;
            }
            for (int c = 0; c < 3; c++) { double d = g[i + step][c] - g[i][c]; e += (d - s[c]) * (d - s[c]); tot += d * d; }
        }
        return e / tot;
    }

    /** 2 = echo, 1 = loud but not the played sound, 0 = clean. Loudness alone is no proof: room noise is loud too. */
    static int echo(double level, double quiet, double match) {
        if (level <= -60) return 0;
        if (match > .2 && level > quiet + 6) return 2;
        return level > quiet + 20 ? 1 : 0;
    }
}
