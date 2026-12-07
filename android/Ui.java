package de.schroeter.stichtag;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.RectF;
import android.graphics.Shader;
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
    static final int BG = 0xFF0A0A0A, PN = 0xFF151413, LN = 0xFF3B3224, TX = 0xFFF3EEE4, GR = 0xFF9A9286;
    static final int EM = 0xFFE5B24A, EM2 = 0xFFF4D07A, DUNKELGOLD = 0xFF1A1405, GRUEN = 0xFF3CDC8C, DUNKEL = 0xFF1B1717;
    static float dichte = 2f;

    static void init(Context c) { dichte = c.getResources().getDisplayMetrics().density; }

    static int dp(float v) { return Math.round(v * dichte); }

    /** Abgerundete Form (Gold-Fuellung bekommt einen Farbverlauf). */
    static class Cut extends Drawable {
        final int fuell, rand;
        final float strich, ecke;
        final Paint f = new Paint(Paint.ANTI_ALIAS_FLAG), s = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF rf = new RectF();

        Cut(int fuell, int rand, float strichDp, float eckeDp) {
            this.fuell = fuell; this.rand = rand; this.strich = dp(strichDp); this.ecke = dp(eckeDp) * 1.15f;
            f.setColor(fuell); f.setStyle(Paint.Style.FILL);
            s.setColor(rand); s.setStyle(Paint.Style.STROKE); s.setStrokeWidth(strich);
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float h = strich / 2f;
            rf.set(b.left + h, b.top + h, b.right - h, b.bottom - h);
            float r = Math.min(ecke, Math.min(rf.width(), rf.height()) / 2f);
            if (fuell == EM) f.setShader(new LinearGradient(0, rf.top, 0, rf.bottom, 0xFFF6D585, 0xFFD39A33, Shader.TileMode.CLAMP));
            else f.setShader(null);
            if (fuell != 0) c.drawRoundRect(rf, r, r, f);
            if (strich > 0 && rand != 0) c.drawRoundRect(rf, r, r, s);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static Drawable karte() { return new Cut(0xFF131211, 0xFF3B3224, 1, 12); }
    static Drawable karteHot() { return new Cut(0xFF1C1710, EM, 1.5f, 12); }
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
        if (fuell == EM) textFarbe = DUNKELGOLD;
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

    // ---------- Neues goldenes Logo: Krone ueber zwei gekreuzten Tattoo-Maschinen ----------
    static class Logo extends Drawable {
        final Paint g = new Paint(Paint.ANTI_ALIAS_FLAG), l = new Paint(Paint.ANTI_ALIAS_FLAG);
        Logo() { g.setStyle(Paint.Style.FILL); l.setStyle(Paint.Style.STROKE); l.setStrokeCap(Paint.Cap.ROUND); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float w = b.width(), h = b.height(), s = Math.min(w, h);
            float cx = b.exactCenterX(), top = b.top + (h - s) / 2f;
            g.setShader(new LinearGradient(0, top, 0, top + s, 0xFFF6D585, 0xFFC9902C, Shader.TileMode.CLAMP));
            l.setShader(g.getShader());
            // Krone
            Path k = new Path();
            float kb = top + s * 0.32f, kh = top + s * 0.06f, kw = s * 0.34f;
            k.moveTo(cx - kw, kb); k.lineTo(cx - kw * 1.05f, kh + s * 0.04f); k.lineTo(cx - kw * 0.5f, kb - s * 0.12f);
            k.lineTo(cx, kh); k.lineTo(cx + kw * 0.5f, kb - s * 0.12f); k.lineTo(cx + kw * 1.05f, kh + s * 0.04f); k.lineTo(cx + kw, kb); k.close();
            c.drawPath(k, g);
            c.drawRoundRect(new RectF(cx - kw, kb + s * 0.02f, cx + kw, kb + s * 0.08f), s * 0.02f, s * 0.02f, g);
            for (int i = -1; i <= 1; i++) c.drawCircle(cx + i * kw * 1.05f * (i == 0 ? 0 : 1), i == 0 ? kh - s * 0.02f : kh + s * 0.03f, s * 0.025f, g);
            // gekreuzte Maschinen
            float my = top + s * 0.72f;
            for (int sg = -1; sg <= 1; sg += 2) {
                c.save();
                c.rotate(sg * 38f, cx, my);
                float bw = s * 0.07f, lang = s * 0.46f;
                c.drawRoundRect(new RectF(cx - bw, my - lang * 0.55f, cx + bw, my + lang * 0.08f), bw * 0.5f, bw * 0.5f, g);
                c.drawRoundRect(new RectF(cx - bw * 1.7f, my - lang * 0.55f, cx + bw * 1.7f, my - lang * 0.40f), bw * 0.4f, bw * 0.4f, g);
                Path n = new Path();
                n.moveTo(cx - bw * 0.55f, my + lang * 0.08f); n.lineTo(cx + bw * 0.55f, my + lang * 0.08f); n.lineTo(cx, my + lang * 0.50f); n.close();
                c.drawPath(n, g);
                c.restore();
            }
            Paint dunkel = new Paint(Paint.ANTI_ALIAS_FLAG); dunkel.setColor(0xFF0A0A0A);
            c.drawCircle(cx, my, s * 0.035f, dunkel);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Einfache Linien-Symbole fuer die Leiste und Kacheln. 0 Haus, 1 Kalender, 2 Palette, 3 Personen, 4 Balken, 5 Zahnrad, 6 Plus, 7 Uhr, 8 Muenzen, 9 Sprechblase, 10 Haken */
    static class Icon extends Drawable {
        final int typ; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Icon(int typ, int farbe) { this.typ = typ; p.setColor(farbe); p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeJoin(Paint.Join.ROUND); }
        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            float s = Math.min(b.width(), b.height());
            float x = b.exactCenterX() - s / 2f, y = b.exactCenterY() - s / 2f;
            p.setStrokeWidth(s * 0.085f);
            p.setStyle(Paint.Style.STROKE);
            switch (typ) {
                case 0: { Path h = new Path(); h.moveTo(x + s * .12f, y + s * .48f); h.lineTo(x + s * .5f, y + s * .14f); h.lineTo(x + s * .88f, y + s * .48f);
                    h.moveTo(x + s * .24f, y + s * .42f); h.lineTo(x + s * .24f, y + s * .86f); h.lineTo(x + s * .76f, y + s * .86f); h.lineTo(x + s * .76f, y + s * .42f);
                    h.moveTo(x + s * .42f, y + s * .86f); h.lineTo(x + s * .42f, y + s * .6f); h.lineTo(x + s * .58f, y + s * .6f); h.lineTo(x + s * .58f, y + s * .86f); c.drawPath(h, p); break; }
                case 1: c.drawRoundRect(new RectF(x + s * .14f, y + s * .2f, x + s * .86f, y + s * .86f), s * .1f, s * .1f, p);
                    c.drawLine(x + s * .14f, y + s * .42f, x + s * .86f, y + s * .42f, p);
                    c.drawLine(x + s * .34f, y + s * .1f, x + s * .34f, y + s * .28f, p); c.drawLine(x + s * .66f, y + s * .1f, x + s * .66f, y + s * .28f, p);
                    p.setStyle(Paint.Style.FILL); for (int i = 0; i < 3; i++) c.drawCircle(x + s * (.32f + i * .18f), y + s * .62f, s * .04f, p); break;
                case 2: c.drawCircle(x + s * .5f, y + s * .5f, s * .38f, p);
                    p.setStyle(Paint.Style.FILL); c.drawCircle(x + s * .34f, y + s * .42f, s * .05f, p); c.drawCircle(x + s * .5f, y + s * .3f, s * .05f, p);
                    c.drawCircle(x + s * .66f, y + s * .42f, s * .05f, p); c.drawCircle(x + s * .36f, y + s * .62f, s * .05f, p); break;
                case 3: c.drawCircle(x + s * .5f, y + s * .32f, s * .15f, p);
                    c.drawArc(new RectF(x + s * .2f, y + s * .56f, x + s * .8f, y + s * 1.1f), 200, 140, false, p); break;
                case 4: p.setStyle(Paint.Style.FILL);
                    c.drawRoundRect(new RectF(x + s * .16f, y + s * .56f, x + s * .32f, y + s * .86f), s * .03f, s * .03f, p);
                    c.drawRoundRect(new RectF(x + s * .42f, y + s * .36f, x + s * .58f, y + s * .86f), s * .03f, s * .03f, p);
                    c.drawRoundRect(new RectF(x + s * .68f, y + s * .14f, x + s * .84f, y + s * .86f), s * .03f, s * .03f, p); break;
                case 5: c.drawCircle(x + s * .5f, y + s * .5f, s * .16f, p);
                    for (int i = 0; i < 8; i++) { double a = Math.PI * i / 4; c.drawLine(x + s * (.5f + .27f * (float) Math.cos(a)), y + s * (.5f + .27f * (float) Math.sin(a)), x + s * (.5f + .38f * (float) Math.cos(a)), y + s * (.5f + .38f * (float) Math.sin(a)), p); } break;
                case 6: c.drawLine(x + s * .5f, y + s * .2f, x + s * .5f, y + s * .8f, p); c.drawLine(x + s * .2f, y + s * .5f, x + s * .8f, y + s * .5f, p); break;
                case 7: c.drawCircle(x + s * .5f, y + s * .5f, s * .38f, p); c.drawLine(x + s * .5f, y + s * .28f, x + s * .5f, y + s * .5f, p); c.drawLine(x + s * .5f, y + s * .5f, x + s * .66f, y + s * .6f, p); break;
                case 8: for (int i = 0; i < 3; i++) c.drawOval(new RectF(x + s * .2f, y + s * (.5f - i * .16f), x + s * .8f, y + s * (.7f - i * .16f)), p); break;
                case 9: c.drawRoundRect(new RectF(x + s * .12f, y + s * .18f, x + s * .88f, y + s * .66f), s * .14f, s * .14f, p);
                    Path z = new Path(); z.moveTo(x + s * .32f, y + s * .66f); z.lineTo(x + s * .28f, y + s * .86f); z.lineTo(x + s * .5f, y + s * .66f); c.drawPath(z, p); break;
                default: c.drawRoundRect(new RectF(x + s * .2f, y + s * .12f, x + s * .8f, y + s * .88f), s * .08f, s * .08f, p);
                    c.drawLine(x + s * .34f, y + s * .52f, x + s * .46f, y + s * .66f, p); c.drawLine(x + s * .46f, y + s * .66f, x + s * .68f, y + s * .38f, p); break;
            }
        }
        @Override public void setAlpha(int a) { p.setAlpha(a); }
        @Override public void setColorFilter(ColorFilter cf) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
