package dev.everpal.test;
import java.util.*;

/** Runs on the PC: java -ea. Fails if the gyro or audio maths is wrong. */
public class CalcCheck {
    static double[] turn(double[] g, double[] w, double dt) { // dg = -(w x g) dt
        return new double[]{g[0] - (w[1] * g[2] - w[2] * g[1]) * dt, g[1] - (w[2] * g[0] - w[0] * g[2]) * dt, g[2] - (w[0] * g[1] - w[1] * g[0]) * dt};
    }
    static double[] sim(int[] perm, int sign, double delay, double scale) {
        List<double[]> a = new ArrayList<>(), y = new ArrayList<>(); double[] g = {0, 3, 9.3}; Random r = new Random(1); double dt = .001;
        for (int i = 0; i < 10000; i++) {
            double t = i * dt; double[] w = {1.2 * Math.sin(1.7 * t), 1.0 * Math.sin(2.3 * t + 1), 1.4 * Math.sin(1.1 * t + 2)}; g = turn(g, w, dt);
            if (i % 5 == 0) {
                a.add(new double[]{t, g[0] + r.nextGaussian() * .1, g[1] + r.nextGaussian() * .1, g[2] + r.nextGaussian() * .1});
                double[] o = new double[3]; for (int c = 0; c < 3; c++) o[perm[c]] = w[c] * ((sign >> c & 1) != 0 ? -1 : 1) * scale;
                y.add(new double[]{t + delay, o[0] + r.nextGaussian() * .01, o[1] + r.nextGaussian() * .01, o[2] + r.nextGaussian() * .01});
            }
        }
        return Calc.gyroFit(a, y);
    }
    static void is(boolean b, Object m) { if (!b) throw new AssertionError(m); }
    public static void main(String[] z) {
        double[] f = sim(Calc.PERM[0], 0, 0, 1); System.out.println("good    " + Arrays.toString(f)); is(f[0] > .95 && f[2] == 0 && f[3] == 0 && Math.abs(f[4]) <= .01 && Math.abs(f[5] - 1) < .05, "good gyro");
        f = sim(Calc.PERM[0], 2, 0, 1); System.out.println("y flip  " + Arrays.toString(f)); is(f[0] < .6 && f[1] > .95 && f[2] == 0 && f[3] == 2, "flipped y");
        f = sim(Calc.PERM[2], 0, 0, 1); System.out.println("x<->y   " + Arrays.toString(f)); is(f[0] < .6 && f[1] > .95 && f[2] == 2 && f[3] == 0, "swapped axes");
        f = sim(Calc.PERM[0], 0, .08, 1); System.out.println("80 ms   " + Arrays.toString(f)); is(Math.abs(f[4] - .08) <= .011, "delay");
        f = sim(Calc.PERM[0], 0, 0, .7); System.out.println("0.7x    " + Arrays.toString(f)); is(Math.abs(f[5] - .7) < .05, "scale");
        short[] s = new short[48000]; for (int i = 0; i < s.length; i++) s[i] = (short) (16384 * Math.sin(2 * Math.PI * 1000 * i / 48000));
        is(Math.abs(Calc.tone(s, 0, 48000, 1000, 48000) - .5) < .01 && Calc.tone(s, 0, 48000, 2000, 48000) < .01, "tone");
        Random r = new Random(2); short[] ref = new short[48000], rec = new short[96000]; for (int i = 0; i < ref.length; i++) ref[i] = (short) (r.nextGaussian() * 3000);
        for (int i = 0; i < ref.length; i++) rec[i + 4800] = (short) (ref[i] / 4); double[] m = Calc.match(ref, rec, 6, 24000); is(m[0] > .9 && Math.abs(m[1] - 4800) <= 6, Arrays.toString(m));
        List<double[]> few = new ArrayList<>(); for (int i = 0; i < 30; i++) few.add(new double[]{i * .01, 0, 0, 9.8});
        is(Calc.gyroFit(few, few) == null && Calc.gyroFit(new ArrayList<>(), few) == null, "too little data is not a pass");
        assert Calc.echo(-30, -70, .5) == 2 && Calc.echo(-30, -70, .05) == 1 && Calc.echo(-65, -90, .5) == 0 && Calc.echo(-55, -60, .5) == 0;
        System.out.println("CalcCheck ok");
    }
}
