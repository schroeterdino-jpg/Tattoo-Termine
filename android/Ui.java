package de.schroeter.stichtag;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

/** Farben, Formen und das Tribal-Zeichen. */
final class Ui {
    static final int BG = 0xFF0A0A0B, PN = 0xFF161618, LN = 0xFF38332F, TX = 0xFFF0ECE6, GR = 0xFF8F8984;
    static final int EM = 0xFFE23E26, EM2 = 0xFFFF8C28, GRUEN = 0xFF3CDC8C, DUNKEL = 0xFF1B1717;
    static float dichte = 2f;

    static void init(Context c) { dichte = c.getResources().getDisplayMetrics().density; }

    static int dp(float v) { return Math.round(v * dichte); }

    /** Eckige Form mit abgeschraegten Ecken (links oben und rechts unten). */
    static class Cut extends Drawable {
        final int fuell, rand;
        final float strich, ecke;
        final Paint f = new Paint(Paint.ANTI_ALIAS_FLAG), s = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path p = new Path();

        Cut(int fuell, int rand, float strichDp, float eckeDp) {
            this.fuell = fuell; this.rand = rand; this.strich = dp(strichDp); this.ecke = dp(eckeDp);
            f.setColor(fuell); f.setStyle(Paint.Style.FILL);
            s.setColor(rand); s.setStyle(Paint.Style.STROKE); s.setStrokeWidth(strich);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float h = strich / 2f;
            float l = b.left + h, t = b.top + h, r = b.right - h, u = b.bottom - h;
            p.reset();
            p.moveTo(l + ecke, t); p.lineTo(r, t); p.lineTo(r, u - ecke); p.lineTo(r - ecke, u); p.lineTo(l, u); p.lineTo(l, t + ecke); p.close();
            if (fuell != 0) c.drawPath(p, f);
            if (strich > 0 && rand != 0) c.drawPath(p, s);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static Drawable karte() { return new Cut(0xFF151517, 0xFF2C2826, 1, 12); }
    static Drawable karteHot() { return new Cut(0xFF1D1513, EM, 2, 12); }
    static Drawable voll(int farbe) { return new Cut(farbe, 0, 0, 12); }
    static Drawable rahmen(int farbe) { return new Cut(0, farbe, 2, 12); }
    static Drawable feld() { return new Cut(0xFF101012, 0xFF3A3532, 1, 8); }

    static TextView tv(Context c, String t, float dp, int farbe, boolean fett) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(TypedValue.COMPLEX_UNIT_DIP, dp);
        v.setTextColor(farbe);
        v.setTypeface(fett ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        v.setIncludeFontPadding(false);
        return v;
    }

    /** Knopf mit eckiger Form, Text passt sich der Groesse an. */
    static TextView knopf(Context c, String t, int fuell, int rand, int textFarbe, float dp) {
        TextView v = tv(c, t.toUpperCase(), dp, textFarbe, true);
        v.setGravity(Gravity.CENTER);
        v.setMaxLines(1);
        v.setPadding(dp(8), dp(14), dp(8), dp(14));
        v.setBackground(new Cut(fuell, rand, rand != 0 ? 2 : 0, 12));
        v.setClickable(true);
        v.setAutoSizeTextTypeUniformWithConfiguration(9, (int) dp, 1, TypedValue.COMPLEX_UNIT_DIP);
        return v;
    }

    // ---------- Tribal-Zeichen aus geschwungenen, spitzen Klingen ----------
    static float[][] kubisch(float[] a, float[] b, float[] c, float[] d, int n) {
        float[][] o = new float[n + 1][2];
        for (int i = 0; i <= n; i++) {
            float t = i / (float) n, u = 1 - t;
            o[i][0] = u * u * u * a[0] + 3 * u * u * t * b[0] + 3 * u * t * t * c[0] + t * t * t * d[0];
            o[i][1] = u * u * u * a[1] + 3 * u * u * t * b[1] + 3 * u * t * t * c[1] + t * t * t * d[1];
        }
        return o;
    }

    static void klinge(Canvas cv, float[][] pts, float w, float gipfel, Paint paint) {
        int n = pts.length;
        float[][] l = new float[n][2], r = new float[n][2];
        for (int i = 0; i < n; i++) {
            float[] a = pts[Math.max(i - 1, 0)], b = pts[Math.min(i + 1, n - 1)];
            float dx = b[0] - a[0], dy = b[1] - a[1];
            float len = (float) Math.hypot(dx, dy);
            if (len == 0) len = 1;
            float nx = -dy / len, ny = dx / len;
            float t = i / (float) (n - 1);
            float prof = t < gipfel ? (float) Math.pow(t / gipfel, 0.9) : (float) Math.pow((1 - t) / (1 - gipfel), 1.3);
            float h = w * Math.max(prof, 0) / 2f;
            l[i][0] = pts[i][0] + nx * h; l[i][1] = pts[i][1] + ny * h;
            r[i][0] = pts[i][0] - nx * h; r[i][1] = pts[i][1] - ny * h;
        }
        Path p = new Path();
        p.moveTo(l[0][0], l[0][1]);
        for (int i = 1; i < n; i++) p.lineTo(l[i][0], l[i][1]);
        for (int i = n - 1; i >= 0; i--) p.lineTo(r[i][0], r[i][1]);
        p.close();
        cv.drawPath(p, paint);
    }

    /** Zeichnet das Zeichen mittig in cx, cy; s = Massstab (1 = etwa 270 x 290 Pixel). */
    static void emblem(Canvas cv, float cx, float cy, float s, Paint paint) {
        float[][] mitte = new float[41][2];
        for (int i = 0; i <= 40; i++) { mitte[i][0] = cx; mitte[i][1] = cy + (-135 + i * 270f / 40f) * s; }
        klinge(cv, mitte, 26 * s, 0.35f, paint);
        for (int g = -1; g <= 1; g += 2) {
            klinge(cv, kubisch(pt(cx, cy, s, g * 8, 70), pt(cx, cy, s, g * 95, 75), pt(cx, cy, s, g * 125, -10), pt(cx, cy, s, g * 62, -105), 40), 24 * s, 0.25f, paint);
            klinge(cv, kubisch(pt(cx, cy, s, g * 8, 28), pt(cx, cy, s, g * 62, 30), pt(cx, cy, s, g * 74, -28), pt(cx, cy, s, g * 34, -62), 40), 17 * s, 0.25f, paint);
            klinge(cv, kubisch(pt(cx, cy, s, g * 8, 78), pt(cx, cy, s, g * 60, 118), pt(cx, cy, s, g * 108, 100), pt(cx, cy, s, g * 122, 152), 40), 18 * s, 0.25f, paint);
            klinge(cv, kubisch(pt(cx, cy, s, g * 14, -20), pt(cx, cy, s, g * 40, -48), pt(cx, cy, s, g * 50, -86), pt(cx, cy, s, g * 34, -122), 40), 11 * s, 0.3f, paint);
        }
        Path r = new Path();
        r.moveTo(cx - 16 * s, cy - 4 * s); r.lineTo(cx, cy - 30 * s); r.lineTo(cx + 16 * s, cy - 4 * s); r.lineTo(cx, cy + 30 * s); r.close();
        cv.drawPath(r, paint);
    }

    private static float[] pt(float cx, float cy, float s, float x, float y) { return new float[]{cx + x * s, cy + y * s}; }

    static class Tribal extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Tribal(int farbe) { p.setColor(farbe); p.setStyle(Paint.Style.FILL); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width() / 270f, b.height() / 300f);
            emblem(c, b.exactCenterX(), b.exactCenterY() - 8 * s, s, p);
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
