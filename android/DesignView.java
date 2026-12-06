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
import java.util.Collections;
import java.util.Comparator;

/** Legt ein Motiv auf ein Foto: verschieben, drehen, zoomen, Weiss ausblenden, verformen, an den Koerper anpassen, skizzieren. */
public class DesignView extends View {
    interface Rueck { void los(String text); }

    static final int SP = 9;      // Punkte pro Zeile beim Verformen
    static final int ZEILEN = 25; // Zeilen nach "An Koerper anpassen"
    Bitmap arm, motivOrig, motiv;
    boolean weissWeg = true, skizzieren = false, verformen = false;
    int anpass = 0; // 0 aus, 1 linke Kante zeichnen, 2 rechte Kante zeichnen
    Rueck rueck;
    int deckkraft = 178;
    float cx, cy, sc = 1, rot = 0;
    int stiftFarbe = 0xFF111111;
    private int gc = SP, gr = SP;
    private final float[] gitter = new float[SP * ZEILEN * 2];
    private int ziehe = -1;
    private float ansicht = 1f;
    private boolean bereit = false;
    private final RectF bildR = new RectF();
    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint stift = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rand = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fuell = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint punkt = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint kante = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<Strich> striche = new ArrayList<>();
    private Strich aktuell;
    private ArrayList<float[]> linie, kanteL, kanteR;
    private float lx, ly, ld, la;

    static class Strich { Path p = new Path(); int farbe; float breite; }

    public DesignView(Context c) {
        super(c);
        stift.setStyle(Paint.Style.STROKE); stift.setStrokeCap(Paint.Cap.ROUND); stift.setStrokeJoin(Paint.Join.ROUND);
        rand.setStyle(Paint.Style.STROKE); rand.setColor(0xFFFFFFFF); rand.setStrokeWidth(Ui.dp(2));
        rand.setPathEffect(new DashPathEffect(new float[]{Ui.dp(8), Ui.dp(6)}, 0));
        fuell.setColor(0xFFFFFFFF);
        punkt.setColor(0xFFE23E26);
        kante.setStyle(Paint.Style.STROKE); kante.setStrokeCap(Paint.Cap.ROUND); kante.setStrokeJoin(Paint.Join.ROUND);
        kante.setColor(0xFF3CDC8C); kante.setStrokeWidth(Ui.dp(4));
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

    /** Regelmaessiges Gitter (SP x SP). */
    void gitterNeu() {
        gc = SP; gr = SP;
        if (motiv == null) return;
        float w = motiv.getWidth(), h = motiv.getHeight();
        for (int iy = 0; iy < gr; iy++) for (int ix = 0; ix < gc; ix++) {
            gitter[(iy * gc + ix) * 2] = -w / 2f + w * ix / (gc - 1f);
            gitter[(iy * gc + ix) * 2 + 1] = -h / 2f + h * iy / (gr - 1f);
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
        final int nx = 32, ny = 64;
        float[] v = new float[(nx + 1) * (ny + 1) * 2];
        int k = 0;
        for (int j = 0; j <= ny; j++) {
            float gv = j * (gr - 1f) / ny; int y0 = Math.min((int) gv, gr - 2); float fy = gv - y0;
            for (int i = 0; i <= nx; i++) {
                float gu = i * (gc - 1f) / nx; int x0 = Math.min((int) gu, gc - 2); float fx = gu - x0;
                int a = (y0 * gc + x0) * 2, b = (y0 * gc + x0 + 1) * 2, cc = ((y0 + 1) * gc + x0) * 2, d = ((y0 + 1) * gc + x0 + 1) * 2;
                v[k++] = (1 - fy) * ((1 - fx) * gitter[a] + fx * gitter[b]) + fy * ((1 - fx) * gitter[cc] + fx * gitter[d]);
                v[k++] = (1 - fy) * ((1 - fx) * gitter[a + 1] + fx * gitter[b + 1]) + fy * ((1 - fx) * gitter[cc + 1] + fx * gitter[d + 1]);
            }
        }
        c.drawBitmapMesh(motiv, nx, ny, v, 0, null, 0, bp);
    }

    void zurueckSetzen() {
        bereit = false; anpass = 0; kanteL = null; kanteR = null;
        gitterNeu(); berechne(); invalidate();
    }

    void strichZurueck() { if (!striche.isEmpty()) { striche.remove(striche.size() - 1); invalidate(); } }

    void skizzeLoeschen() { striche.clear(); invalidate(); }

    boolean hatSkizze() { return !striche.isEmpty(); }

    void anpassenStart() {
        anpass = 1; kanteL = null; kanteR = null; linie = null;
        verformen = false; skizzieren = false;
        invalidate();
    }

    void anpassenAbbruch() { anpass = 0; kanteL = null; kanteR = null; linie = null; invalidate(); }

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
            if (griffe && !verformen && !skizzieren && anpass == 0) {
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
            int sz = Math.max(1, (gr - 1) / (SP - 1)); // bei dichtem Gitter nur jede sz-te Zeile zeigen
            for (int a = 0; a < gr; a += sz) {
                Path zeile = new Path();
                for (int b = 0; b < gc; b++) {
                    float zx = gitter[(a * gc + b) * 2], zy = gitter[(a * gc + b) * 2 + 1];
                    if (b == 0) zeile.moveTo(zx, zy); else zeile.lineTo(zx, zy);
                }
                c.drawPath(zeile, rand);
            }
            for (int b = 0; b < gc; b++) {
                Path spalte = new Path();
                for (int a = 0; a < gr; a++) {
                    float sx = gitter[(a * gc + b) * 2], sy = gitter[(a * gc + b) * 2 + 1];
                    if (a == 0) spalte.moveTo(sx, sy); else spalte.lineTo(sx, sy);
                }
                c.drawPath(spalte, rand);
            }
            for (int a = 0; a < gr; a += sz) for (int b = 0; b < gc; b++) {
                int i = a * gc + b;
                c.drawCircle(gitter[i * 2], gitter[i * 2 + 1], Ui.dp(8) / (sc * ansicht), fuell);
                c.drawCircle(gitter[i * 2], gitter[i * 2 + 1], Ui.dp(5.5f) / (sc * ansicht), punkt);
            }
            c.restore();
        }
        if (griffe && anpass > 0) {
            zeichneLinie(c, kanteL); zeichneLinie(c, kanteR); zeichneLinie(c, linie);
        }
    }

    private void zeichneLinie(Canvas c, ArrayList<float[]> l) {
        if (l == null || l.size() < 2) return;
        Path p = new Path();
        p.moveTo(l.get(0)[0], l.get(0)[1]);
        for (int i = 1; i < l.size(); i++) p.lineTo(l.get(i)[0], l.get(i)[1]);
        c.drawPath(p, kante);
    }

    @Override protected void onDraw(Canvas c) {
        c.drawColor(0xFF120F0F);
        ansicht = (verformen && !skizzieren) ? 0.7f : 1f;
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

    // ------------------------------------------------------------------ An Koerper anpassen
    private static float interp(ArrayList<float[]> l, float y) {
        // l ist nach y sortiert (float[]{y, x})
        if (y <= l.get(0)[0]) return l.get(0)[1];
        if (y >= l.get(l.size() - 1)[0]) return l.get(l.size() - 1)[1];
        for (int i = 1; i < l.size(); i++) {
            if (y <= l.get(i)[0]) {
                float y0 = l.get(i - 1)[0], y1 = l.get(i)[0];
                float t = y1 - y0 < 1e-3f ? 0 : (y - y0) / (y1 - y0);
                return l.get(i - 1)[1] + t * (l.get(i)[1] - l.get(i - 1)[1]);
            }
        }
        return l.get(l.size() - 1)[1];
    }

    private ArrayList<float[]> inLokal(ArrayList<float[]> roh) {
        Matrix inv = new Matrix();
        matrix().invert(inv);
        ArrayList<float[]> l = new ArrayList<>();
        for (float[] p : roh) { float[] q = {p[0], p[1]}; inv.mapPoints(q); l.add(new float[]{q[1], q[0]}); }
        Collections.sort(l, new Comparator<float[]>() { public int compare(float[] a, float[] b) { return Float.compare(a[0], b[0]); } });
        return l;
    }

    /** Streckt das Motiv Zeile fuer Zeile zwischen die beiden gezeichneten Koerperkanten. */
    private void anpassen() {
        if (motivOrig == null || kanteL == null || kanteR == null) return;
        ArrayList<float[]> bl = inLokal(kanteL), br = inLokal(kanteR);
        // links/rechts richtig zuordnen
        if (bl.size() > 0 && br.size() > 0 && interp(bl, 0) > interp(br, 0)) { ArrayList<float[]> t = bl; bl = br; br = t; }
        Bitmap m = weissEntfernen(motivOrig);
        int w = m.getWidth(), h = m.getHeight();
        int[] px = new int[w * h];
        m.getPixels(px, 0, w, 0, 0, w, h);
        int rows = ZEILEN;
        float[] mL = new float[rows], mR = new float[rows];
        float band = h / (rows - 1f) / 2f;
        int[] spalte = new int[w];
        for (int j = 0; j < rows; j++) {
            int yc = Math.round(h * j / (rows - 1f));
            int y0 = Math.max(0, Math.round(yc - band * 1.5f)), y1 = Math.min(h - 1, Math.round(yc + band * 1.5f));
            java.util.Arrays.fill(spalte, 0);
            long summe = 0;
            for (int y = y0; y <= y1; y++) {
                int base = y * w;
                for (int x = 0; x < w; x++) {
                    int p = px[base + x];
                    int r = (p >> 16) & 255, g = (p >> 8) & 255, bl2 = p & 255;
                    float lum = 0.299f * r + 0.587f * g + 0.114f * bl2;
                    if ((p >>> 24) >= 200 && lum < 175) { spalte[x]++; summe++; }
                }
            }
            if (summe < Math.max(20, w / 10)) { mL[j] = Float.NaN; mR[j] = Float.NaN; continue; }
            long lim = Math.max(1, summe * 15 / 1000), acc = 0;
            int links = 0, rechts = w - 1;
            for (int x = 0; x < w; x++) { acc += spalte[x]; if (acc >= lim) { links = x; break; } }
            acc = 0;
            for (int x = w - 1; x >= 0; x--) { acc += spalte[x]; if (acc >= lim) { rechts = x; break; } }
            if (rechts - links < w * 0.05f) { mL[j] = Float.NaN; mR[j] = Float.NaN; }
            else { mL[j] = links - w / 2f; mR[j] = rechts - w / 2f; }
        }
        // leere Zeilen aus den Nachbarn fuellen
        for (int j = 0; j < rows; j++) {
            if (!Float.isNaN(mL[j])) continue;
            int lo = j - 1, hi = j + 1;
            while (lo >= 0 && Float.isNaN(mL[lo])) lo--;
            while (hi < rows && Float.isNaN(mL[hi])) hi++;
            if (lo >= 0 && hi < rows) { float t = (j - lo) / (float) (hi - lo); mL[j] = mL[lo] + t * (mL[hi] - mL[lo]); mR[j] = mR[lo] + t * (mR[hi] - mR[lo]); }
            else if (lo >= 0) { mL[j] = mL[lo]; mR[j] = mR[lo]; }
            else if (hi < rows) { mL[j] = mL[hi]; mR[j] = mR[hi]; }
            else { mL[j] = -w / 2f; mR[j] = w / 2f; }
        }
        for (int pass = 0; pass < 2; pass++) {
            float[] gl = mL.clone(), gR = mR.clone();
            for (int j = 1; j < rows - 1; j++) { mL[j] = (gl[j - 1] + gl[j] + gl[j + 1]) / 3f; mR[j] = (gR[j - 1] + gR[j] + gR[j + 1]) / 3f; }
        }
        gc = SP; gr = rows;
        for (int j = 0; j < rows; j++) {
            float ly = -h / 2f + h * j / (rows - 1f);
            float tl = interp(bl, ly), tr = interp(br, ly);
            float breite = mR[j] - mL[j];
            for (int i = 0; i < gc; i++) {
                float x0 = -w / 2f + w * i / (gc - 1f);
                float x = (tr - tl) < 4 || breite < 4 ? x0 : tl + (x0 - mL[j]) / breite * (tr - tl);
                gitter[(j * gc + i) * 2] = x;
                gitter[(j * gc + i) * 2 + 1] = ly;
            }
        }
    }

    // ------------------------------------------------------------------ Beruehrung
    @Override public boolean onTouchEvent(MotionEvent ev) {
        MotionEvent e = MotionEvent.obtain(ev);
        if (verformen && !skizzieren) {
            Matrix m = new Matrix();
            m.setScale(1f / 0.7f, 1f / 0.7f, getWidth() / 2f, getHeight() / 2f);
            e.transform(m);
        }
        try { return verarbeite(e); } finally { e.recycle(); }
    }

    private boolean verarbeite(MotionEvent e) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        if (anpass > 0) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    linie = new ArrayList<>(); linie.add(new float[]{x, y}); break;
                case MotionEvent.ACTION_MOVE:
                    if (linie != null) {
                        float[] l = linie.get(linie.size() - 1);
                        if (Math.hypot(x - l[0], y - l[1]) > Ui.dp(4)) linie.add(new float[]{x, y});
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (linie != null && linie.size() >= 3) {
                        if (anpass == 1) { kanteL = linie; anpass = 2; linie = null; if (rueck != null) rueck.los("2/2 · ANDERE KANTE NACHZEICHNEN"); }
                        else {
                            kanteR = linie; linie = null; anpass = 0;
                            anpassen(); kanteL = null; kanteR = null;
                            if (rueck != null) rueck.los("ANGEPASST · MIT VERFORMEN FEINSCHLIFF");
                        }
                    } else { linie = null; if (rueck != null) rueck.los("ZU KURZ · BITTE LÄNGER ZEICHNEN"); }
                    break;
                default: break;
            }
            invalidate();
            return true;
        }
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
                    int sz = Math.max(1, (gr - 1) / (SP - 1));
                    for (int a = 0; a < gr; a += sz) for (int b = 0; b < gc; b++) {
                        int i = a * gc + b;
                        float[] q = {gitter[i * 2], gitter[i * 2 + 1]};
                        m.mapPoints(q);
                        float dd = (q[0] - lx) * (q[0] - lx) + (q[1] - ly) * (q[1] - ly);
                        if (dd < best) { best = dd; ziehe = i; }
                    }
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
                        gitter[ziehe * 2] = q[0]; gitter[ziehe * 2 + 1] = q[1];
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
            default: break;
        }
        invalidate();
        return true;
    }

    private float abstand(MotionEvent e) { return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); }

    private float winkel(MotionEvent e) { return (float) Math.toDegrees(Math.atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0))); }
}
