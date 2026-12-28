package dev.everpal.test;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;

/** Material 3 Expressive look, drawn with framework classes only: colours, shapes, buttons, switch, progress. */
final class Ui {
    final Context c;
    final boolean dark;
    final int surface, box, boxHigh, on, onVar, line, primary, onPrimary, primaryBox, onPrimaryBox, tonal, onTonal, third, onThird, bad, onBad;

    Ui(Context c) {
        this.c = c;
        dark = (c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        int n900 = c.getColor(android.R.color.system_neutral1_900), n800 = c.getColor(android.R.color.system_neutral1_800);
        surface = dark ? mix(n900, Color.BLACK, .3f) : c.getColor(android.R.color.system_neutral1_50);
        box = dark ? mix(n900, n800, .35f) : c.getColor(android.R.color.system_neutral1_10);
        boxHigh = dark ? n800 : c.getColor(android.R.color.system_neutral1_100);
        on = c.getColor(dark ? android.R.color.system_neutral1_100 : android.R.color.system_neutral1_900);
        onVar = c.getColor(dark ? android.R.color.system_neutral2_200 : android.R.color.system_neutral2_700);
        line = c.getColor(dark ? android.R.color.system_neutral2_600 : android.R.color.system_neutral2_500);
        primary = c.getColor(dark ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
        onPrimary = c.getColor(dark ? android.R.color.system_accent1_800 : android.R.color.system_accent1_0);
        primaryBox = c.getColor(dark ? android.R.color.system_accent1_700 : android.R.color.system_accent1_100);
        onPrimaryBox = c.getColor(dark ? android.R.color.system_accent1_100 : android.R.color.system_accent1_900);
        tonal = c.getColor(dark ? android.R.color.system_accent2_700 : android.R.color.system_accent2_100);
        onTonal = c.getColor(dark ? android.R.color.system_accent2_100 : android.R.color.system_accent2_900);
        third = c.getColor(dark ? android.R.color.system_accent3_200 : android.R.color.system_accent3_600);
        onThird = c.getColor(dark ? android.R.color.system_accent3_800 : android.R.color.system_accent3_0);
        bad = dark ? 0xff93000a : 0xffffdad6;
        onBad = dark ? 0xffffdad6 : 0xff93000a;
    }

    /** {container, content} colours of a test status; null = not run. */
    int[] status(String s) {
        if (s != null) switch (s) {
            case "PASS": return dark ? new int[]{0xff0f5223, 0xffb1f1b8} : new int[]{0xffb7f0bd, 0xff00210a};
            case "FAIL": return new int[]{bad, onBad};
            case "WARN": return dark ? new int[]{0xff5c4300, 0xffffdf9e} : new int[]{0xffffdf9e, 0xff261a00};
            case "INFO": return new int[]{tonal, onTonal};
        }
        return new int[]{boxHigh, onVar};
    }

    static int icon(String status) {
        switch (status) {
            case "PASS": return R.drawable.ic_check;
            case "FAIL": return R.drawable.ic_close;
            case "WARN": return R.drawable.ic_priority_high;
            case "INFO": return R.drawable.ic_info;
            default: return R.drawable.ic_skip_next;
        }
    }

    static float[] shape(String status) {
        switch (status) {
            case "PASS": return cookie(9, .06f);
            case "FAIL": return cookie(8, .13f);
            case "WARN": return poly(3, 5);
            case "INFO": return poly(6, 12);
            default: return cookie(4, .1f);
        }
    }

    int dp(float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static int mix(int a, int b, float f) {
        return Color.rgb(Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * f),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * f),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f));
    }

    static Typeface face(int weight) { return Typeface.create(Typeface.create("google-sans-flex", Typeface.NORMAL), weight, false); }

    TextView text(String s, float sp, int weight, int color) {
        TextView t = new TextView(c);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setTypeface(face(weight));
        return t;
    }

    Drawable icon(int id, int color, int size) {
        Drawable d = c.getDrawable(id).mutate();
        d.setTint(color);
        d.setBounds(0, 0, dp(size), dp(size));
        return d;
    }

    /* ---------- motion ---------- */

    /** The expressive spatial spring (damping 0.6): overshoots a little, then settles. */
    static final TimeInterpolator SPRING = x -> {
        double z = .6, w = 11, d = w * Math.sqrt(1 - z * z);
        return x >= 1 ? 1 : (float) (1 - Math.exp(-z * w * x) * (Math.cos(d * x) + z * w / d * Math.sin(d * x)));
    };

    /** Rounded background with a ripple; its corners change while the view is pressed. */
    static final class Skin {
        final GradientDrawable g = new GradientDrawable();
        final float[] rest, pressed, now;
        ValueAnimator anim;

        Skin(View v, int color, int ripple, float[] rest, float pressedRadius) {
            this.rest = rest;
            now = rest.clone();
            pressed = new float[8];
            java.util.Arrays.fill(pressed, pressedRadius);
            g.setColor(color);
            g.setCornerRadii(now);
            v.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple & 0xffffff | 0x22000000), g, null));
        }

        void press(boolean down) {
            if (anim != null) anim.cancel();
            float[] from = now.clone(), to = down ? pressed : rest;
            anim = ValueAnimator.ofFloat(0, 1).setDuration(down ? 200 : 450);
            anim.setInterpolator(SPRING);
            anim.addUpdateListener(a -> {
                float f = (float) a.getAnimatedValue();
                for (int i = 0; i < 8; i++) now[i] = Math.max(0, from[i] + (to[i] - from[i]) * f);
                g.setCornerRadii(now);
            });
            anim.start();
        }
    }

    static float[] radii(float top, float bottom) { return new float[]{top, top, top, top, bottom, bottom, bottom, bottom}; }

    /** Card or list item. Clickable ones change shape when pressed. */
    final class Box extends LinearLayout {
        private final Skin skin;
        private boolean down;
        Box(int color, float top, float bottom) {
            super(c);
            setOrientation(VERTICAL);
            skin = new Skin(this, color, on, radii(dp(top), dp(bottom)), dp(24));
        }
        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            if (skin != null && isClickable() && down != isPressed()) skin.press(down = isPressed());
        }
        @Override public CharSequence getAccessibilityClassName() { return isClickable() ? Button.class.getName() : super.getAccessibilityClassName(); }
    }

    /** Pill button: squares off when pressed, and takes room from its neighbours in a row. */
    final class Btn extends TextView {
        private final Skin skin;
        private boolean down;
        private ValueAnimator grow;
        Btn(String s, int iconId, int color, int content, int height, OnClickListener l) {
            super(c);
            setText(s); setTextSize(height >= 60 ? 18 : 16); setTypeface(face(600)); setTextColor(content);
            setGravity(Gravity.CENTER);
            setMinimumHeight(dp(height)); setMinHeight(dp(height));
            setPadding(dp(16), dp(8), dp(16), dp(8));
            setOnClickListener(l);
            skin = new Skin(this, color, content, radii(dp(height / 2f), dp(height / 2f)), dp(14));
            if (iconId != 0) icon = Ui.this.icon(iconId, content, 24);
        }
        private Drawable icon;
        // Icon and label are centred together; compound drawables would stick to the edge.
        @Override protected void onDraw(Canvas k) {
            if (icon == null) { super.onDraw(k); return; }
            boolean label = getText().length() > 0;
            int w = icon.getBounds().width(), gap = label ? dp(8) : 0;
            float tw = label && getLayout() != null ? getLayout().getLineWidth(0) : 0;
            k.save();
            k.translate((getWidth() - tw - gap - w) / 2f, (getHeight() - w) / 2f);
            icon.draw(k);
            k.restore();
            k.save();
            k.translate((w + gap) / 2f, 0);
            super.onDraw(k);
            k.restore();
        }
        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            if (skin == null || down == isPressed()) return;
            skin.press(down = isPressed());
            if (!(getLayoutParams() instanceof LinearLayout.LayoutParams)) return;
            LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) getLayoutParams();
            if (p.weight == 0 || ((ViewGroup) getParent()).getChildCount() < 2) return;
            if (grow == null) {
                float base = p.weight;
                grow = ValueAnimator.ofFloat(0, 1).setDuration(300);
                grow.setInterpolator(SPRING);
                grow.addUpdateListener(a -> { p.weight = base * (1 + .15f * (float) a.getAnimatedValue()); setLayoutParams(p); });
            }
            if (down) grow.start(); else grow.reverse();
        }
        @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
    }

    /** List item with a Material 3 switch at its end. */
    final class Toggle extends CompoundButton {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Skin skin;
        private final Drawable check;
        private boolean down;
        private float at;
        private ValueAnimator anim;
        Toggle(String s, int iconId, boolean checked, float top, float bottom) {
            super(c);
            setText(s); setTextSize(16); setTextColor(on); setTypeface(face(500));
            setButtonDrawable(null);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinHeight(dp(68));
            setPadding(dp(20), dp(8), dp(88), dp(8));
            setCompoundDrawablesRelative(icon(iconId, onVar, 24), null, null, null);
            setCompoundDrawablePadding(dp(16));
            check = icon(R.drawable.ic_check, dark ? c.getColor(android.R.color.system_accent1_100) : primary, 16);
            skin = new Skin(this, box, on, radii(dp(top), dp(bottom)), dp(24));
            setChecked(checked);
            if (anim != null) anim.end();
        }
        @Override public void setChecked(boolean b) {
            boolean was = isChecked();
            super.setChecked(b);
            if (p == null || was == b) return;   // p is null while the super constructor runs
            if (anim != null) anim.cancel();
            anim = ValueAnimator.ofFloat(at, b ? 1 : 0).setDuration(400);
            anim.setInterpolator(SPRING);
            anim.addUpdateListener(a -> { at = (float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            if (skin != null && down != isPressed()) skin.press(down = isPressed());
        }
        @Override protected void onDraw(Canvas k) {
            super.onDraw(k);
            float w = dp(52), h = dp(32), x = getWidth() - dp(20) - w, y = (getHeight() - h) / 2f, f = Math.max(0, Math.min(1, at));
            p.setStyle(Paint.Style.FILL);
            p.setColor(mix(boxHigh, primary, f));
            k.drawRoundRect(x, y, x + w, y + h, h / 2, h / 2, p);
            if (f < 1) {
                float o = dp(1);
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(2)); p.setColor(mix(line, primary, f));
                k.drawRoundRect(x + o, y + o, x + w - o, y + h - o, h / 2 - o, h / 2 - o, p);
                p.setStyle(Paint.Style.FILL);
            }
            float cx = x + h / 2 + (w - h) * at;
            p.setColor(mix(line, onPrimary, f));
            k.drawCircle(cx, y + h / 2, dp(8) + dp(4) * f, p);
            if (f > .5f) {
                k.save();
                k.translate(cx - dp(8), y + h / 2 - dp(8));
                check.setTint(primary);
                check.draw(k);
                k.restore();
            }
        }
        @Override public CharSequence getAccessibilityClassName() { return Switch.class.getName(); }
    }

    /* ---------- shapes ---------- */

    private static final int N = 180;

    /** Radius per angle, largest = 1. Any two shapes can be blended point by point. */
    private static float[] norm(float[] r) {
        float m = 0;
        for (float v : r) m = Math.max(m, v);
        for (int i = 0; i < N; i++) r[i] /= m;
        return r;
    }

    static float[] cookie(int bumps, float depth) {
        float[] r = new float[N];
        for (int i = 0; i < N; i++) r[i] = 1 + depth * (float) Math.cos(bumps * 2 * Math.PI * i / N);
        return norm(r);
    }

    /** Rounded polygon; a higher p gives sharper corners. */
    static float[] poly(int sides, double p) {
        float[] r = new float[N];
        for (int i = 0; i < N; i++) {
            double s = 0;
            for (int k = 0; k < sides; k++) s += Math.pow(Math.max(0, Math.cos(2 * Math.PI * i / N - Math.PI * (2 * k + 1) / sides)), p);
            r[i] = (float) Math.pow(s, -1 / p);
        }
        return norm(r);
    }

    static final float[][] LOADER = {cookie(10, .1f), cookie(9, .05f), poly(5, 9), cookie(2, .14f), cookie(8, .1f), cookie(4, .12f), poly(3, 4)};

    /** A shape with an icon or text inside. */
    final class Shape extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), tp = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float[] a, b;
        private float mixing = 1, turn;
        private Drawable icon;
        private String big, small;
        private int step;
        private ValueAnimator anim;
        private boolean live;
        private final Runnable next = this::step;

        Shape(float[] s, int color) { super(c); a = b = s; p.setColor(color); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }
        Shape icon(int id, int color, int size) { icon = Ui.this.icon(id, color, size); return this; }
        Shape label(String big, String small, int color) {
            this.big = big; this.small = small;
            tp.setColor(color); tp.setTextAlign(Paint.Align.CENTER);
            invalidate();
            return this;
        }

        /** Loading indicator. While something is being measured it only changes once a second, to stay out of the numbers. */
        void load(boolean smooth) { live = smooth; removeCallbacks(next); postDelayed(next, 300); }
        private void step() {
            if (!isAttachedToWindow()) return;
            a = b;
            b = LOADER[++step % LOADER.length];
            float from = turn;
            if (live) {
                anim = ValueAnimator.ofFloat(0, 1).setDuration(650);
                anim.setInterpolator(SPRING);
                anim.addUpdateListener(v -> { mixing = (float) v.getAnimatedValue(); turn = from + 90 * mixing; invalidate(); });
                anim.start();
            } else { mixing = 1; turn = from + 90; invalidate(); }
            postDelayed(next, live ? 650 : 1000);
        }
        @Override protected void onDetachedFromWindow() {
            removeCallbacks(next);
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }
        void spinIn() {
            setScaleX(.5f); setScaleY(.5f); setRotation(-90);
            animate().scaleX(1).scaleY(1).rotation(0).setDuration(900).setInterpolator(SPRING).start();
        }
        @Override protected void onDraw(Canvas k) {
            float cx = getWidth() / 2f, cy = getHeight() / 2f, R = Math.min(cx, cy);
            path.rewind();
            for (int i = 0; i < N; i++) {
                double t = 2 * Math.PI * i / N + Math.toRadians(turn);
                float r = R * Math.min(1, a[i] + (b[i] - a[i]) * mixing);
                float x = cx + r * (float) Math.sin(t), y = cy - r * (float) Math.cos(t);
                if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
            k.drawPath(path, p);
            if (icon != null) {
                Rect q = icon.getBounds();
                k.save();
                k.translate(cx - q.width() / 2f, cy - q.height() / 2f);
                icon.draw(k);
                k.restore();
            }
            if (big != null) {
                tp.setTypeface(face(800)); tp.setTextSize(R * .72f);
                k.drawText(big, cx, cy + R * .16f, tp);
                tp.setTypeface(face(600)); tp.setTextSize(R * .24f);
                k.drawText(small, cx, cy + R * .48f, tp);
            }
        }
    }

    /** Wavy linear progress. It stands still on purpose: no frames are drawn while a test measures. */
    final class Wave extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final int track, active;
        private float value;
        Wave(int track, int active) {
            super(c);
            this.track = track; this.active = active;
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(dp(5));
            setMinimumHeight(dp(16));
        }
        void set(float v) { value = Math.max(0, Math.min(1, v)); invalidate(); }
        @Override protected void onMeasure(int w, int h) { setMeasuredDimension(MeasureSpec.getSize(w), dp(16)); }
        @Override protected void onDraw(Canvas k) {
            float s = dp(5) / 2f, w = getWidth() - 2 * s, y = getHeight() / 2f, end = s + w * value;
            if (value < 1) {
                p.setColor(track);
                float from = value == 0 ? s : Math.min(end + dp(10), s + w);
                k.drawLine(from, y, s + w, y, p);
            }
            if (value > 0) {
                p.setColor(active);
                path.rewind();
                path.moveTo(s, y);
                for (float x = 0; x <= end - s; x += dp(1)) path.lineTo(s + x, y + dp(4) * (float) Math.sin(2 * Math.PI * x / dp(32)));
                k.drawPath(path, p);
            }
        }
    }
}
