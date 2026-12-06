package de.schroeter.stichtag;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;

/** Legt ein Motiv auf ein Armfoto: verschieben, drehen, zoomen, Weiss ausblenden, skizzieren. */
public class DesignView extends View {
    Bitmap arm, motivOrig, motiv;
    boolean weissWeg = true, skizzieren = false, verformen = false;
    static final int G = 9;
    final float[] gitter = new float[G * G * 2];
    private int ziehe = -1;
    private float[] g0;
    private float sx0, sy0;
    private float ansicht = 1f;
    private final Paint punkt = new Paint(Paint.ANTI_ALIAS_FLAG);
    int deckkraft = 178;
    float cx, cy, sc = 1, rot = 0;
    int stiftFarbe = 0xFF111111;
    private boolean bereit = false;
    private final RectF bildR = new RectF();
    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint stift = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rand = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fuell = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<Strich> striche = new ArrayList<>();
    private Strich aktuell;
    private float lx, ly, ld, la;

    static class Strich { Path p = new Path(); int farbe; float breite; }

    public DesignView(Context c) {
        super(c);
        stift.setStyle(Paint.Style.STROKE); stift.setStrokeCap(Paint.Cap.ROUND); stift.setStrokeJoin(Paint.Join.ROUND);
        rand.setStyle(Paint.Style.STROKE); rand.setColor(0xFFFFFFFF); rand.setStrokeWidth(Ui.dp(2));
        rand.setPathEffect(new DashPathEffect(new float[]{Ui.dp(8), Ui.dp(6)}, 0));
        fuell.setColor(0xFFFFFFFF);
        punkt.setColor(0xFFE23E26);
    }

    void setzen(Bitmap arm, Bitmap motiv) {
        this.arm = arm;
        this.motivOrig = motiv;
        this.motiv = (motiv != null && weissWeg) ? weissEntfernen(motiv) : motiv;
        bereit = false;
        gitterNeu();
        berechne();
        invalidate();
    }

    void gitterNeu() {
        if (motiv == null) return;
        float w = motiv.getWidth(), h = motiv.getHeight();
        for (int iy = 0; iy < G; iy++) for (int ix = 0; ix < G; ix++) {
            gitter[(iy * G + ix) * 2] = -w / 2f + w * ix / (G - 1f);
            gitter[(iy * G + ix) * 2 + 1] = -h / 2f + h * iy / (G - 1f);
        }
    }

    Matrix matrix() {
        Matrix m = new Matrix();
        m.setScale(sc, sc);
        m.postRotate(rot);
        m.postTranslate(cx, cy);
        return m;
    }

    private void netzZeichnen(Canvas c) {
        final int n = 32;
        float[] v = new float[(n + 1) * (n + 1) * 2];
        int k = 0;
        for (int j = 0; j <= n; j++) {
            float gv = j * (G - 1f) / n; int y0 = Math.min((int) gv, G - 2); float fy = gv - y0;
            for (int i = 0; i <= n; i++) {
                float gu = i * (G - 1f) / n; int x0 = Math.min((int) gu, G - 2); float fx = gu - x0;
                int a = (y0 * G + x0) * 2, b = (y0 * G + x0 + 1) * 2, cc = ((y0 + 1) * G + x0) * 2, d = ((y0 + 1) * G + x0 + 1) * 2;
                v[k++] = (1 - fy) * ((1 - fx) * gitter[a] + fx * gitter[b]) + fy * ((1 - fx) * gitter[cc] + fx * gitter[d]);
                v[k++] = (1 - fy) * ((1 - fx) * gitter[a + 1] + fx * gitter[b + 1]) + fy * ((1 - fx) * gitter[cc + 1] + fx * gitter[d + 1]);
            }
        }
        c.drawBitmapMesh(motiv, n, n, v, 0, null, 0, bp);
    }

    void weiss(boolean an) {
        weissWeg = an;
        if (motivOrig != null) motiv = an ? weissEntfernen(motivOrig) : motivOrig;
        invalidate();
    }

    static Bitmap weissEntfernen(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int a = p >>> 24, r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            float lum = 0.299f * r + 0.587f * g + 0.114f * b;
            float k = lum >= 245 ? 0f : (lum <= 195 ? 1f : (245 - lum) / 50f);
            px[i] = (((int) (a * k)) << 24) | (p & 0xFFFFFF);
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    void zurueckSetzen() { bereit = false; gitterNeu(); berechne(); invalidate(); }

    void strichZurueck() { if (!striche.isEmpty()) { striche.remove(striche.size() - 1); invalidate(); } }

    void skizzeLoeschen() { striche.clear(); invalidate(); }

    boolean hatSkizze() { return !striche.isEmpty(); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { bereit = false; berechne(); }

    private void berechne() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        if (arm != null) {
            float s = Math.min((float) w / arm.getWidth(), (float) h / arm.getHeight());
            float aw = arm.getWidth() * s, ah = arm.getHeight() * s;
            bildR.set((w - aw) / 2f, (h - ah) / 2f, (w + aw) / 2f, (h + ah) / 2f);
        } else {
            bildR.set(0, 0, w, h);
        }
        if (!bereit && motiv != null) {
            sc = Math.min(bildR.width() * 0.6f / motiv.getWidth(), bildR.height() * 0.6f / motiv.getHeight());
            cx = bildR.centerX(); cy = bildR.centerY(); rot = 0;
            bereit = true;
        }
    }

    private void zeichne(Canvas c, boolean griffe) {
        c.save();
        c.clipRect(bildR);
        if (arm != null) c.drawBitmap(arm, null, bildR, bp);
        else { fuell.setColor(0xFF2A2321); c.drawRect(bildR, fuell); fuell.setColor(0xFFFFFFFF); }
        if (motiv != null) {
            bp.setAlpha(deckkraft);
            c.save();
            c.translate(cx, cy); c.rotate(rot); c.scale(sc, sc);
            netzZeichnen(c);
            if (griffe && !verformen && !skizzieren) {
                RectF r = new RectF(-motiv.getWidth() / 2f, -motiv.getHeight() / 2f, motiv.getWidth() / 2f, motiv.getHeight() / 2f);
                rand.setStrokeWidth(Ui.dp(2) / sc);
                rand.setPathEffect(new DashPathEffect(new float[]{Ui.dp(8) / sc, Ui.dp(6) / sc}, 0));
                c.drawRect(r, rand);
            }
            c.restore();
            bp.setAlpha(255);
        }
        for (Strich s : striche) {
            stift.setColor(s.farbe); stift.setStrokeWidth(s.breite);
            c.drawPath(s.p, stift);
        }
        c.restore();
        if (griffe && verformen && !skizzieren && motiv != null) {
            c.save();
            c.translate(cx, cy); c.rotate(rot); c.scale(sc, sc);
                rand.setStrokeWidth(Ui.dp(1f) / (sc * ansicht));
                rand.setPathEffect(null);
                rand.setAlpha(ziehe >= 0 ? 70 : 110);
                for (int a = 0; a < G; a++) {
                    Path zeile = new Path(), spalte = new Path();
                    for (int b = 0; b < G; b++) {
                        float zx = gitter[(a * G + b) * 2], zy = gitter[(a * G + b) * 2 + 1];
                        float sx = gitter[(b * G + a) * 2], sy = gitter[(b * G + a) * 2 + 1];
                        if (b == 0) { zeile.moveTo(zx, zy); spalte.moveTo(sx, sy); } else { zeile.lineTo(zx, zy); spalte.lineTo(sx, sy); }
                    }
                    c.drawPath(zeile, rand); c.drawPath(spalte, rand);
                }
                rand.setAlpha(255);
                float f = sc * ansicht;
                if (ziehe >= 0) {
                    // nur der gezogene Punkt und sein Einflussbereich
                    float rad = 0.22f * Math.max(motiv.getWidth(), motiv.getHeight());
                    rand.setAlpha(150);
                    c.drawCircle(gitter[ziehe * 2], gitter[ziehe * 2 + 1], rad, rand);
                    rand.setAlpha(255);
                    c.drawCircle(gitter[ziehe * 2], gitter[ziehe * 2 + 1], Ui.dp(7) / f, fuell);
                    c.drawCircle(gitter[ziehe * 2], gitter[ziehe * 2 + 1], Ui.dp(5) / f, punkt);
                } else {
                    for (int i = 0; i < G * G; i++) {
                        c.drawCircle(gitter[i * 2], gitter[i * 2 + 1], Ui.dp(4.5f) / f, fuell);
                        c.drawCircle(gitter[i * 2], gitter[i * 2 + 1], Ui.dp(3f) / f, punkt);
                    }
                }
            c.restore();
        }
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xFF120F0F);
        ansicht = (verformen && !skizzieren) ? 0.8f : 1f;
        c.save();
        c.scale(ansicht, ansicht, getWidth() / 2f, getHeight() / 2f);
        zeichne(c, true);
        c.restore();
    }

    /** Das fertige Bild (nur Foto-Ausschnitt, ohne Rahmen) fuers Speichern und Teilen. */
    Bitmap rendern() {
        float lang = Math.max(bildR.width(), bildR.height());
        float f = Math.min(2.5f, 2200f / lang);
        Bitmap b = Bitmap.createBitmap(Math.round(bildR.width() * f), Math.round(bildR.height() * f), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(f, f);
        c.translate(-bildR.left, -bildR.top);
        zeichne(c, false);
        return b;
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        MotionEvent e = MotionEvent.obtain(ev);
        if (verformen && !skizzieren) {
            Matrix m = new Matrix();
            m.setScale(1f / 0.8f, 1f / 0.8f, getWidth() / 2f, getHeight() / 2f);
            e.transform(m);
        }
        try { return verarbeite(e); } finally { e.recycle(); }
    }

    private boolean verarbeite(MotionEvent e) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        if (skizzieren) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    aktuell = new Strich(); aktuell.farbe = stiftFarbe; aktuell.breite = Ui.dp(4);
                    aktuell.p.moveTo(x, y); aktuell.p.lineTo(x + 0.1f, y + 0.1f);
                    striche.add(aktuell); lx = x; ly = y; break;
                case MotionEvent.ACTION_MOVE:
                    if (aktuell != null) { aktuell.p.quadTo(lx, ly, (x + lx) / 2f, (y + ly) / 2f); lx = x; ly = y; }
                    break;
                default: aktuell = null;
            }
            invalidate();
            return true;
        }
        if (motiv == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lx = e.getX(); ly = e.getY(); ld = 0; ziehe = -1;
                if (verformen) {
                    Matrix m = matrix();
                    float best = Ui.dp(30) * Ui.dp(30);
                    for (int i = 0; i < G * G; i++) {
                        float[] q = {gitter[i * 2], gitter[i * 2 + 1]};
                        m.mapPoints(q);
                        float dd = (q[0] - lx) * (q[0] - lx) + (q[1] - ly) * (q[1] - ly);
                        if (dd < best) { best = dd; ziehe = i; }
                    }
                    if (ziehe >= 0) { g0 = gitter.clone(); sx0 = g0[ziehe * 2]; sy0 = g0[ziehe * 2 + 1]; }
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                ziehe = -1;
                if (e.getPointerCount() == 2) { ld = abstand(e); la = winkel(e); lx = (e.getX(0) + e.getX(1)) / 2f; ly = (e.getY(0) + e.getY(1)) / 2f; }
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() >= 2) {
                    float d = abstand(e), a = winkel(e);
                    float mx = (e.getX(0) + e.getX(1)) / 2f, my = (e.getY(0) + e.getY(1)) / 2f;
                    if (ld > 0) sc = Math.max(0.02f, Math.min(20f, sc * d / ld));
                    float da = a - la;
                    while (da > 180) da -= 360;
                    while (da < -180) da += 360;
                    rot += da;
                    cx += mx - lx; cy += my - ly;
                    ld = d; la = a; lx = mx; ly = my;
                } else if (ziehe >= 0) {
                    Matrix inv = new Matrix();
                    if (matrix().invert(inv)) {
                        float[] q = {e.getX(), e.getY()};
                        inv.mapPoints(q);
                        // weiche Verformung: Nachbarpunkte folgen sanft, weiter entfernte kaum
                        float dx = q[0] - sx0, dy = q[1] - sy0;
                        float rad = 0.22f * Math.max(motiv.getWidth(), motiv.getHeight());
                        for (int k = 0; k < G * G; k++) {
                            float ex = g0[k * 2] - sx0, ey = g0[k * 2 + 1] - sy0;
                            float t = (ex * ex + ey * ey) / (rad * rad);
                            float wgt = (float) Math.exp(-t);
                            gitter[k * 2] = g0[k * 2] + dx * wgt;
                            gitter[k * 2 + 1] = g0[k * 2 + 1] + dy * wgt;
                        }
                    }
                } else {
                    cx += e.getX() - lx; cy += e.getY() - ly; lx = e.getX(); ly = e.getY();
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (e.getPointerCount() == 2) {
                    int rest = e.getActionIndex() == 0 ? 1 : 0;
                    lx = e.getX(rest); ly = e.getY(rest); ld = 0;
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                ziehe = -1; break;
            default: break;
        }
        invalidate();
        return true;
    }

    private float abstand(MotionEvent e) { return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); }

    private float winkel(MotionEvent e) { return (float) Math.toDegrees(Math.atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0))); }
}
