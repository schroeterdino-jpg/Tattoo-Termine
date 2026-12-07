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

/** Legt ein Motiv (auch in mehreren Teilen) auf ein Foto: verschieben, drehen, zoomen, Weiss ausblenden, verformen, ausschneiden, skizzieren. */
public class DesignView extends View {
    interface Rueck { void los(String text); }

    static final int G = 9;

    static class Teil {
        Bitmap orig, anzeige;
        float cx, cy, sc = 1, rot = 0;
        boolean sw = false;
        final float[] gitter = new float[G * G * 2];
        boolean verzerrt = false;

        void gitterNeu() {
            float w = orig.getWidth(), h = orig.getHeight();
            for (int iy = 0; iy < G; iy++) for (int ix = 0; ix < G; ix++) {
                gitter[(iy * G + ix) * 2] = -w / 2f + w * ix / (G - 1f);
                gitter[(iy * G + ix) * 2 + 1] = -h / 2f + h * iy / (G - 1f);
            }
            verzerrt = false;
        }

        Matrix matrix() {
            Matrix m = new Matrix();
            m.setScale(sc, sc);
            m.postRotate(rot);
            m.postTranslate(cx, cy);
            return m;
        }
    }

    Bitmap arm;
    boolean radieren = false;
    boolean markieren = false;
    int markFarbe = 1;
    float pinsel = 16;
    boolean weissWeg = true, skizzieren = false, verformen = false, schneiden = false;
    Rueck rueck;
    private boolean exportKlar = false;
    final ArrayList<Teil> teile = new ArrayList<>();
    int sel = 0;
    private int ziehe = -1;
    private float[] g0;
    private float sx0, sy0;
    private float ansicht = 1f;
    private final Paint punkt = new Paint(Paint.ANTI_ALIAS_FLAG);
    int deckkraft = 178;
    int stiftFarbe = 0xFF111111;
    private boolean bereit = false;
    private final RectF bildR = new RectF();
    private final Paint bp = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint stift = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rand = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fuell = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lasso = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ArrayList<Strich> striche = new ArrayList<>();
    private ArrayList<float[]> schnitt;
    private Strich aktuell;
    private float lx, ly, ld, la;

    static class Strich { Path p = new Path(); int farbe; float breite; }

    public DesignView(Context c) {
        super(c);
        stift.setStyle(Paint.Style.STROKE); stift.setStrokeCap(Paint.Cap.ROUND); stift.setStrokeJoin(Paint.Join.ROUND);
        rand.setStyle(Paint.Style.STROKE); rand.setColor(0xFFFFFFFF); rand.setStrokeWidth(Ui.dp(2));
        rand.setPathEffect(new DashPathEffect(new float[]{Ui.dp(8), Ui.dp(6)}, 0));
        fuell.setColor(0xFFFFFFFF);
        punkt.setColor(0xFFE5B24A);
        lasso.setStyle(Paint.Style.STROKE); lasso.setStrokeCap(Paint.Cap.ROUND); lasso.setStrokeJoin(Paint.Join.ROUND);
        lasso.setColor(0xFF3CDC8C); lasso.setStrokeWidth(Ui.dp(3));
    }

    private Teil aktiv() { return (sel >= 0 && sel < teile.size()) ? teile.get(sel) : null; }

    boolean hatMotiv() { return !teile.isEmpty(); }

    private Bitmap anzeigeVon(Teil t) {
        Bitmap b = weissWeg ? weissEntfernen(t.orig) : t.orig;
        return t.sw ? grau(b) : b;
    }

    static Bitmap grau(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int g = Math.round(0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255));
            px[i] = (p & 0xFF000000) | (g << 16) | (g << 8) | g;
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    /** Gewaehltes Teil zwischen Farbe und Schwarz-Weiss umschalten. */
    boolean schwarzWeiss() {
        Teil t = aktiv();
        if (t == null) return false;
        t.sw = !t.sw;
        t.anzeige = anzeigeVon(t);
        invalidate();
        return t.sw;
    }

    // ---- Freistellen durch Markieren (gruen = behalten, rot = weg)
    private final ArrayList<float[]> markPunkte = new ArrayList<>();

    void markierenLeeren() { markPunkte.clear(); invalidate(); }

    private void markPunkt(Teil t, float x, float y, boolean neu) {
        Matrix inv = new Matrix();
        if (!t.matrix().invert(inv)) return;
        float[] q = {x, y};
        inv.mapPoints(q);
        float r = Ui.dp(10) / t.sc;
        if (!neu && !markPunkte.isEmpty()) {
            float[] l = markPunkte.get(markPunkte.size() - 1);
            if (Math.hypot(q[0] - l[0], q[1] - l[1]) < r * 0.5f && l[3] == markFarbe) return;
        }
        markPunkte.add(new float[]{q[0], q[1], r, markFarbe});
    }

    /** Rechnet im Hintergrund die Freistellung aus den Markierungen und setzt sie ein. */
    void markierenAnwenden(final Runnable fertig, final Rueck meldung) {
        final Teil t = aktiv();
        if (t == null) { fertig.run(); return; }
        final Bitmap src = t.orig.copy(Bitmap.Config.ARGB_8888, true);
        final ArrayList<float[]> pts = new ArrayList<>();
        for (float[] q : markPunkte) pts.add(new float[]{q[0] + src.getWidth() / 2f, q[1] + src.getHeight() / 2f, q[2], q[3]});
        new Thread(() -> {
            Bitmap res = null;
            try { res = freistellenMarkiert(src, pts); } catch (Throwable ignored) { }
            final Bitmap r = res;
            post(() -> {
                if (r == null) meldung.los("ES FEHLEN GRÜNE UND ROTE STRICHE · BEIDE FARBEN MALEN");
                else {
                    aktivErsetzen(r);
                    markPunkte.clear();
                    meldung.los("FREIGESTELLT · MIT „STRICH ZURÜCK“ RÜCKGÄNGIG · MIT DEM RADIERER NACHARBEITEN");
                }
                fertig.run();
            });
        }).start();
    }

    private static float[][] kmeans(float[][] s, int k) {
        k = Math.min(k, s.length);
        float[][] c = new float[k][3];
        for (int i = 0; i < k; i++) c[i] = s[(int) ((long) i * s.length / k)].clone();
        int[] z = new int[s.length];
        for (int it = 0; it < 8; it++) {
            for (int i = 0; i < s.length; i++) {
                float best = Float.MAX_VALUE;
                for (int j = 0; j < k; j++) {
                    float dr = s[i][0] - c[j][0], dg = s[i][1] - c[j][1], db = s[i][2] - c[j][2];
                    float dd = dr * dr + dg * dg + db * db;
                    if (dd < best) { best = dd; z[i] = j; }
                }
            }
            float[][] sum = new float[k][3]; int[] n = new int[k];
            for (int i = 0; i < s.length; i++) { for (int a = 0; a < 3; a++) sum[z[i]][a] += s[i][a]; n[z[i]]++; }
            for (int j = 0; j < k; j++) if (n[j] > 0) for (int a = 0; a < 3; a++) c[j][a] = sum[j][a] / n[j];
        }
        return c;
    }

    private static float abstandZu(float[][] c, float r, float g, float b) {
        float best = Float.MAX_VALUE;
        for (float[] m : c) {
            float dr = r - m[0], dg = g - m[1], db = b - m[2];
            best = Math.min(best, dr * dr + dg * dg + db * db);
        }
        return best;
    }

    static Bitmap freistellenMarkiert(Bitmap src, ArrayList<float[]> pts) {
        int W = src.getWidth(), H = src.getHeight();
        float f = Math.min(1f, 480f / Math.max(W, H));
        int w = Math.max(8, Math.round(W * f)), h = Math.max(8, Math.round(H * f));
        Bitmap sm = Bitmap.createScaledBitmap(src, w, h, true);
        int[] px = new int[w * h];
        sm.getPixels(px, 0, w, 0, 0, w, h);
        byte[] lab = new byte[w * h]; // 0 offen, 1 Vogel, 2 Hintergrund
        for (float[] q : pts) {
            float cx = q[0] * f, cy = q[1] * f, rr = Math.max(1.5f, q[2] * f);
            for (int y = Math.max(0, (int) (cy - rr)); y <= Math.min(h - 1, (int) (cy + rr)); y++)
                for (int x = Math.max(0, (int) (cx - rr)); x <= Math.min(w - 1, (int) (cx + rr)); x++)
                    if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= rr * rr) lab[y * w + x] = (byte) (q[3] > 0.5f ? 1 : 2);
        }
        int nf = 0, nb = 0;
        for (int i = 0; i < lab.length; i++) {
            if (lab[i] == 0 && (px[i] >>> 24) < 30) lab[i] = 2;
            if (lab[i] == 1) nf++; else if (lab[i] == 2) nb++;
        }
        if (nf < 5) return null;
        boolean hatRot = false;
        for (float[] q : pts) if (q[3] < 0.5f) hatRot = true;
        if (!hatRot && nb < 20) return null;
        float[] cr = new float[w * h], cg = new float[w * h], cb = new float[w * h];
        for (int i = 0; i < px.length; i++) { cr[i] = (px[i] >> 16) & 255; cg[i] = (px[i] >> 8) & 255; cb[i] = px[i] & 255; }
        ArrayList<float[]> sf = new ArrayList<>(), sb = new ArrayList<>();
        int stF = Math.max(1, nf / 3000), stB = Math.max(1, nb / 3000), cF = 0, cB = 0;
        for (int i = 0; i < lab.length; i++) {
            if (lab[i] == 1 && (cF++ % stF) == 0) sf.add(new float[]{cr[i], cg[i], cb[i]});
            else if (lab[i] == 2 && (px[i] >>> 24) >= 30 && (cB++ % stB) == 0) sb.add(new float[]{cr[i], cg[i], cb[i]});
        }
        if (sb.isEmpty()) return null;
        float[][] mf = kmeans(sf.toArray(new float[0][]), 5), mb = kmeans(sb.toArray(new float[0][]), 5);
        float[] pf = new float[w * h], p = new float[w * h];
        for (int i = 0; i < p.length; i++) {
            float dF = abstandZu(mf, cr[i], cg[i], cb[i]), dB = abstandZu(mb, cr[i], cg[i], cb[i]);
            pf[i] = (dB + 1f) / (dF + dB + 2f);
            p[i] = lab[i] == 1 ? 1f : lab[i] == 2 ? 0f : pf[i];
        }
        // Kantengewichte
        float[] wr = new float[w * h], wd = new float[w * h];
        double sum = 0; int cnt = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            if (x + 1 < w) { float dd = sq(cr[i] - cr[i + 1]) + sq(cg[i] - cg[i + 1]) + sq(cb[i] - cb[i + 1]); wr[i] = dd; sum += dd; cnt++; }
            if (y + 1 < h) { float dd = sq(cr[i] - cr[i + w]) + sq(cg[i] - cg[i + w]) + sq(cb[i] - cb[i + w]); wd[i] = dd; sum += dd; cnt++; }
        }
        float sig2 = (float) Math.max(50.0, sum / Math.max(1, cnt));
        for (int i = 0; i < wr.length; i++) { wr[i] = (float) Math.exp(-wr[i] / (2 * sig2)) + 0.01f; wd[i] = (float) Math.exp(-wd[i] / (2 * sig2)) + 0.01f; }
        final float lam = 0.9f;
        for (int it = 0; it < 120; it++) {
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if (lab[i] != 0) continue;
                float s = 0, ws = 0;
                if (x > 0) { s += wr[i - 1] * p[i - 1]; ws += wr[i - 1]; }
                if (x + 1 < w) { s += wr[i] * p[i + 1]; ws += wr[i]; }
                if (y > 0) { s += wd[i - w] * p[i - w]; ws += wd[i - w]; }
                if (y + 1 < h) { s += wd[i] * p[i + w]; ws += wd[i]; }
                p[i] = (1 - lam) * pf[i] + lam * (ws > 0 ? s / ws : pf[i]);
            }
        }
        byte[] m = new byte[w * h];
        for (int i = 0; i < m.length; i++) m[i] = (byte) ((lab[i] == 2 || (px[i] >>> 24) < 30) ? 0 : (lab[i] == 1 || p[i] > 0.5f ? 1 : 0));
        // nur was mit dem Vogel-Strich verbunden ist
        byte[] keep = new byte[w * h];
        int[] q = new int[w * h]; int qh = 0, qt = 0;
        for (int i = 0; i < m.length; i++) if (lab[i] == 1 && m[i] == 1) { keep[i] = 1; q[qt++] = i; }
        while (qh < qt) {
            int i = q[qh++], x = i % w, y = i / w;
            if (x > 0 && m[i - 1] == 1 && keep[i - 1] == 0) { keep[i - 1] = 1; q[qt++] = i - 1; }
            if (x + 1 < w && m[i + 1] == 1 && keep[i + 1] == 0) { keep[i + 1] = 1; q[qt++] = i + 1; }
            if (y > 0 && m[i - w] == 1 && keep[i - w] == 0) { keep[i - w] = 1; q[qt++] = i - w; }
            if (y + 1 < h && m[i + w] == 1 && keep[i + w] == 0) { keep[i + w] = 1; q[qt++] = i + w; }
        }
        // Loecher im Vogel fuellen: Hintergrund, der nicht den Rand oder einen roten Strich erreicht
        byte[] aussen = new byte[w * h];
        qh = 0; qt = 0;
        for (int i = 0; i < m.length; i++) {
            int x = i % w, y = i / w;
            if (keep[i] == 0 && (lab[i] == 2 || x == 0 || y == 0 || x == w - 1 || y == h - 1)) { aussen[i] = 1; q[qt++] = i; }
        }
        while (qh < qt) {
            int i = q[qh++], x = i % w, y = i / w;
            if (x > 0 && keep[i - 1] == 0 && aussen[i - 1] == 0) { aussen[i - 1] = 1; q[qt++] = i - 1; }
            if (x + 1 < w && keep[i + 1] == 0 && aussen[i + 1] == 0) { aussen[i + 1] = 1; q[qt++] = i + 1; }
            if (y > 0 && keep[i - w] == 0 && aussen[i - w] == 0) { aussen[i - w] = 1; q[qt++] = i - w; }
            if (y + 1 < h && keep[i + w] == 0 && aussen[i + w] == 0) { aussen[i + w] = 1; q[qt++] = i + w; }
        }
        float[] mk = new float[w * h];
        for (int i = 0; i < mk.length; i++) mk[i] = (keep[i] == 1 || (aussen[i] == 0 && (px[i] >>> 24) >= 30)) ? 1f : 0f;
        for (int pass = 0; pass < 2; pass++) {
            float[] t2 = new float[w * h];
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                float s = 0; int n = 0;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int xx = x + dx, yy = y + dy;
                    if (xx >= 0 && yy >= 0 && xx < w && yy < h) { s += mk[yy * w + xx]; n++; }
                }
                t2[y * w + x] = s / n;
            }
            mk = t2;
        }
        int[] o = new int[W * H];
        src.getPixels(o, 0, W, 0, 0, W, H);
        for (int y = 0; y < H; y++) {
            float fy = Math.min(h - 1f, y * (h - 1f) / Math.max(1, H - 1)), y0 = (int) fy, ty = fy - y0;
            int y1 = (int) Math.min(h - 1, y0 + 1);
            for (int x = 0; x < W; x++) {
                float fx = Math.min(w - 1f, x * (w - 1f) / Math.max(1, W - 1)), x0 = (int) fx, tx = fx - x0;
                int x1 = (int) Math.min(w - 1, x0 + 1);
                float v = (1 - ty) * ((1 - tx) * mk[(int) y0 * w + (int) x0] + tx * mk[(int) y0 * w + x1])
                        + ty * ((1 - tx) * mk[y1 * w + (int) x0] + tx * mk[y1 * w + x1]);
                float al = Math.max(0f, Math.min(1f, (v - 0.5f) * 3f + 0.5f));
                int pxl = o[y * W + x];
                o[y * W + x] = (((int) ((pxl >>> 24) * al)) << 24) | (pxl & 0xFFFFFF);
            }
        }
        return Bitmap.createBitmap(o, W, H, Bitmap.Config.ARGB_8888);
    }

    private static float sq(float v) { return v * v; }

    // ---- Radierer
    private final ArrayList<Object[]> radStapel = new ArrayList<>();
    private float rlx = -1, rly = -1;

    void radierZurueck() {
        if (radStapel.isEmpty()) return;
        Object[] o = radStapel.remove(radStapel.size() - 1);
        Teil t = (Teil) o[0];
        if (!teile.contains(t)) return;
        Bitmap alt = (Bitmap) o[1];
        boolean andere = alt.getWidth() != t.orig.getWidth() || alt.getHeight() != t.orig.getHeight();
        t.orig = alt;
        if (o.length > 2) { t.sc = (Float) o[2]; t.cx = (Float) o[3]; t.cy = (Float) o[4]; }
        if (andere) t.gitterNeu();
        t.anzeige = anzeigeVon(t);
        invalidate();
    }

    /** Kopie des Bildes vom gewaehlten Teil (fuer die Freistellung). */
    Bitmap aktivBild() {
        Teil t = aktiv();
        return t == null ? null : t.orig.copy(Bitmap.Config.ARGB_8888, true);
    }

    /** Ersetzt das Bild des gewaehlten Teils (z. B. freigestellt), schneidet auf das Motiv zu und macht es so gross wie vorher das ganze Bild. */
    void aktivErsetzen(Bitmap neu) {
        Teil t = aktiv();
        if (t == null || neu == null) return;
        int W = t.orig.getWidth(), H = t.orig.getHeight();
        if (neu.getWidth() != W || neu.getHeight() != H) neu = Bitmap.createScaledBitmap(neu, W, H, true);
        radStapel.add(new Object[]{t, t.orig.copy(Bitmap.Config.ARGB_8888, true), t.sc, t.cx, t.cy});
        if (radStapel.size() > 8) radStapel.remove(0);
        int[] px = new int[W * H];
        neu.getPixels(px, 0, W, 0, 0, W, H);
        int x0 = W, y0 = H, x1 = -1, y1 = -1;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            if ((px[y * W + x] >>> 24) > 24) {
                if (x < x0) x0 = x; if (x > x1) x1 = x;
                if (y < y0) y0 = y; if (y > y1) y1 = y;
            }
        }
        if (x1 < 0) { radStapel.remove(radStapel.size() - 1); return; }
        int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
        Bitmap neuOrig = Bitmap.createBitmap(neu, x0, y0, bw, bh).copy(Bitmap.Config.ARGB_8888, true);
        float k = Math.min((float) W / bw, (float) H / bh);
        k = Math.max(1f, Math.min(8f, k));
        t.orig = neuOrig;
        t.sc = t.sc * k;
        t.gitterNeu();
        t.anzeige = anzeigeVon(t);
        invalidate();
    }

    private void radiere(Teil t, float x, float y, boolean neu) {
        Matrix inv = new Matrix();
        if (!t.matrix().invert(inv)) return;
        float[] q = {x, y};
        inv.mapPoints(q);
        float px = q[0] + t.orig.getWidth() / 2f, py = q[1] + t.orig.getHeight() / 2f;
        if (neu) {
            radStapel.add(new Object[]{t, t.orig.copy(Bitmap.Config.ARGB_8888, true)});
            if (radStapel.size() > 8) radStapel.remove(0);
            if (!t.orig.isMutable()) t.orig = t.orig.copy(Bitmap.Config.ARGB_8888, true);
            if (t.anzeige == null || !t.anzeige.isMutable()) t.anzeige = t.anzeige == null ? anzeigeVon(t) : t.anzeige.copy(Bitmap.Config.ARGB_8888, true);
            if (!t.anzeige.isMutable()) t.anzeige = t.anzeige.copy(Bitmap.Config.ARGB_8888, true);
            rlx = -1;
        }
        float r = Math.max(2f, Ui.dp(pinsel) / t.sc);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        Canvas c1 = new Canvas(t.orig);
        Canvas c2 = t.anzeige == t.orig ? null : new Canvas(t.anzeige);
        float x0 = rlx < 0 ? px : rlx, y0 = rlx < 0 ? py : rly;
        float dist = (float) Math.hypot(px - x0, py - y0);
        int n = Math.max(1, (int) (dist / (r * 0.4f)));
        for (int i = 1; i <= n; i++) {
            float cx = x0 + (px - x0) * i / n, cy = y0 + (py - y0) * i / n;
            c1.drawCircle(cx, cy, r, p);
            if (c2 != null) c2.drawCircle(cx, cy, r, p);
        }
        rlx = px; rly = py;
    }

    void setzen(Bitmap arm, Bitmap motiv) {
        this.arm = arm;
        teile.clear();
        geloescht.clear();
        sel = 0;
        if (motiv != null) {
            Teil t = new Teil();
            t.orig = motiv.copy(Bitmap.Config.ARGB_8888, true);
            t.anzeige = anzeigeVon(t);
            t.gitterNeu();
            teile.add(t);
        }
        bereit = false;
        berechne();
        invalidate();
    }

    void weiss(boolean an) {
        weissWeg = an;
        for (Teil t : teile) t.anzeige = anzeigeVon(t);
        invalidate();
    }

    static Bitmap weissEntfernen(Bitmap src) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        // Papierfarbe aus den hellen Pixeln am Bildrand schaetzen (sonst reines Weiss)
        long sr = 0, sg = 0, sb = 0; int n = 0, gesamt = 0;
        int rand = Math.max(1, Math.min(w, h) / 100);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if (x >= rand && x < w - rand && y >= rand && y < h - rand) { x = Math.max(x, w - rand - 1); continue; }
            int p = px[y * w + x];
            if ((p >>> 24) < 200) continue;
            gesamt++;
            int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            if (0.299f * r + 0.587f * g + 0.114f * b < 200) continue;
            sr += r; sg += g; sb += b; n++;
        }
        float br = 255, bgn = 255, bb = 255;
        if (n > 0 && n * 10 >= gesamt) { br = sr / (float) n; bgn = sg / (float) n; bb = sb / (float) n; }
        float bl = 0.299f * br + 0.587f * bgn + 0.114f * bb;
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            int a = p >>> 24, r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
            float lum = 0.299f * r + 0.587f * g + 0.114f * b;
            float dl = bl - lum;
            float dc = (Math.abs((r - lum) - (br - bl)) + Math.abs((g - lum) - (bgn - bl)) + Math.abs((b - lum) - (bb - bl))) / 1.4f;
            float k = (Math.max(dl, dc) - 14f) / 46f;
            k = k < 0 ? 0 : (k > 1 ? 1 : k);
            px[i] = (((int) (a * k)) << 24) | (p & 0xFFFFFF);
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private void netzZeichnen(Canvas c, Teil t) {
        final int n = 32;
        float[] v = new float[(n + 1) * (n + 1) * 2];
        float[] gitter = t.gitter;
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
        c.drawBitmapMesh(t.anzeige, n, n, v, 0, null, 0, bp);
    }

    void strichZurueck() { if (!striche.isEmpty()) { striche.remove(striche.size() - 1); invalidate(); } }

    void skizzeLoeschen() { striche.clear(); invalidate(); }

    boolean hatSkizze() { return !striche.isEmpty(); }

    void schneidenStart() {
        schneiden = true; verformen = false; skizzieren = false; schnitt = null;
        invalidate();
    }

    void schneidenAbbruch() { schneiden = false; schnitt = null; invalidate(); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
        if (bereit && ow > 0 && oh > 0 && !teile.isEmpty()) {
            // Groesse der Flaeche hat sich geaendert (z. B. Pinsel-Leiste): Lage und Zoom der Teile beibehalten
            RectF alt = new RectF(bildR);
            berechne();
            float s = arm != null && alt.width() > 0 ? bildR.width() / alt.width() : 1f;
            for (Teil t : teile) {
                t.sc *= s;
                t.cx = bildR.centerX() + (t.cx - alt.centerX()) * s;
                t.cy = bildR.centerY() + (t.cy - alt.centerY()) * s;
            }
            invalidate();
            return;
        }
        bereit = false; berechne();
    }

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
        if (!bereit && !teile.isEmpty()) {
            Teil t = teile.get(0);
            t.sc = Math.min(bildR.width() * 0.6f / t.orig.getWidth(), bildR.height() * 0.6f / t.orig.getHeight());
            t.cx = bildR.centerX(); t.cy = bildR.centerY(); t.rot = 0;
            bereit = true;
        }
    }

    private void zeichne(Canvas c, boolean griffe) {
        c.save();
        c.clipRect(bildR);
        if (arm != null) c.drawBitmap(arm, null, bildR, bp);
        else if (!exportKlar) { fuell.setColor(0xFF2A2321); c.drawRect(bildR, fuell); fuell.setColor(0xFFFFFFFF); }
        // Beim Ausschneiden/Verformen: gewaehltes Teil ganz vorne und deckend, die anderen blass
        boolean hell = griffe && (schneiden || verformen) && teile.size() > 1;
        for (int pass = 0; pass < (hell ? 2 : 1); pass++)
        for (int i = 0; i < teile.size(); i++) {
            if (hell && ((pass == 0) == (i == sel))) continue;
            bp.setAlpha(hell ? (i == sel ? 255 : 70) : deckkraft);
            Teil t = teile.get(i);
            c.save();
            c.translate(t.cx, t.cy); c.rotate(t.rot); c.scale(t.sc, t.sc);
            netzZeichnen(c, t);
            if (griffe && i == sel && !verformen && !skizzieren && !schneiden) {
                RectF r = new RectF(-t.orig.getWidth() / 2f, -t.orig.getHeight() / 2f, t.orig.getWidth() / 2f, t.orig.getHeight() / 2f);
                rand.setStrokeWidth(Ui.dp(2) / t.sc);
                rand.setPathEffect(new DashPathEffect(new float[]{Ui.dp(8) / t.sc, Ui.dp(6) / t.sc}, 0));
                c.drawRect(r, rand);
            }
            c.restore();
        }
        bp.setAlpha(255);
        for (Strich s : striche) {
            stift.setColor(s.farbe); stift.setStrokeWidth(s.breite);
            c.drawPath(s.p, stift);
        }
        c.restore();
        Teil t = aktiv();
        if (griffe && verformen && !skizzieren && t != null) {
            float[] gitter = t.gitter;
            c.save();
            c.translate(t.cx, t.cy); c.rotate(t.rot); c.scale(t.sc, t.sc);
            rand.setStrokeWidth(Ui.dp(1f) / (t.sc * ansicht));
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
            float f = t.sc * ansicht;
            if (ziehe >= 0) {
                float rad = 0.22f * Math.max(t.orig.getWidth(), t.orig.getHeight());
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
        if (griffe && markieren && aktiv() != null && !markPunkte.isEmpty()) {
            Teil mt = aktiv();
            Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
            c.save();
            c.translate(mt.cx, mt.cy); c.rotate(mt.rot); c.scale(mt.sc, mt.sc);
            for (float[] q : markPunkte) {
                mp.setColor(q[3] > 0.5f ? 0xAA3CDC8C : 0xAAFF4A3C);
                c.drawCircle(q[0], q[1], q[2], mp);
            }
            c.restore();
        }
        if (griffe && schneiden && schnitt != null && schnitt.size() > 1) {
            Path p = new Path();
            p.moveTo(schnitt.get(0)[0], schnitt.get(0)[1]);
            for (int i = 1; i < schnitt.size(); i++) p.lineTo(schnitt.get(i)[0], schnitt.get(i)[1]);
            c.drawPath(p, lasso);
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

    // ------------------------------------------------------------------ Ausschneiden
    private void ausschneiden() {
        Teil t = aktiv();
        if (t == null || schnitt == null || schnitt.size() < 8) { meld("ZU KURZ \u00B7 TEIL GANZ UMKREISEN"); return; }
        if (t.verzerrt) { meld("ERST AUSSCHNEIDEN, DANN VERFORMEN"); return; }
        Matrix inv = new Matrix();
        if (!t.matrix().invert(inv)) return;
        int w = t.orig.getWidth(), h = t.orig.getHeight();
        Path poly = new Path();
        for (int i = 0; i < schnitt.size(); i++) {
            float[] q = {schnitt.get(i)[0], schnitt.get(i)[1]};
            inv.mapPoints(q);
            float px = q[0] + w / 2f, py = q[1] + h / 2f;
            if (i == 0) poly.moveTo(px, py); else poly.lineTo(px, py);
        }
        poly.close();
        Bitmap maske = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas mc = new Canvas(maske);
        Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
        mp.setColor(0xFFFFFFFF); mp.setStyle(Paint.Style.FILL);
        mc.drawPath(poly, mp);
        int[] m = new int[w * h], o = new int[w * h];
        maske.getPixels(m, 0, w, 0, 0, w, h);
        t.orig.getPixels(o, 0, w, 0, 0, w, h);
        maske.recycle();
        int minX = w, minY = h, maxX = -1, maxY = -1, anzahl = 0;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            if ((m[i] >>> 24) >= 128 && (o[i] >>> 24) > 30) {
                int p = o[i];
                int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
                float lum = 0.299f * r + 0.587f * g + 0.114f * b;
                if (weissWeg && lum >= 245) continue;
                anzahl++;
                if (x < minX) minX = x; if (x > maxX) maxX = x;
                if (y < minY) minY = y; if (y > maxY) maxY = y;
            }
        }
        if (anzahl < 50) { meld("NICHTS ERWISCHT \u00B7 DAS MOTIV UMKREISEN"); return; }
        int bw = maxX - minX + 1, bh = maxY - minY + 1;
        int[] kind = new int[bw * bh];
        for (int y = minY; y <= maxY; y++) for (int x = minX; x <= maxX; x++) {
            int i = y * w + x;
            if ((m[i] >>> 24) >= 128) { kind[(y - minY) * bw + (x - minX)] = o[i]; o[i] = 0x00FFFFFF; }
        }
        t.orig = Bitmap.createBitmap(o, w, h, Bitmap.Config.ARGB_8888);
        t.anzeige = anzeigeVon(t);
        Teil k = new Teil();
        k.orig = Bitmap.createBitmap(kind, bw, bh, Bitmap.Config.ARGB_8888);
        k.sw = t.sw;
        k.anzeige = anzeigeVon(k);
        k.gitterNeu();
        float[] mitte = {minX + bw / 2f - w / 2f, minY + bh / 2f - h / 2f};
        t.matrix().mapPoints(mitte);
        k.cx = mitte[0]; k.cy = mitte[1]; k.sc = t.sc; k.rot = t.rot;
        teile.add(k);
        sel = teile.size() - 1;
        schneiden = false; schnitt = null;
        meld("TEIL AUSGESCHNITTEN \u00B7 JETZT EINZELN VERSCHIEBEN");
    }

    /** Alle Teile zusammen als PNG mit durchsichtigem Hintergrund, zugeschnitten (fuer "Als Motiv uebernehmen"). */
    Bitmap motivRendern() {
        if (teile.isEmpty()) return null;
        int alt = deckkraft;
        deckkraft = 255; exportKlar = true;
        Bitmap voll;
        try { voll = rendern(); } finally { deckkraft = alt; exportKlar = false; }
        int w = voll.getWidth(), h = voll.getHeight();
        int[] px = new int[w * h];
        voll.getPixels(px, 0, w, 0, 0, w, h);
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if ((px[y * w + x] >>> 24) > 10) {
                if (x < x0) x0 = x; if (x > x1) x1 = x;
                if (y < y0) y0 = y; if (y > y1) y1 = y;
            }
        }
        if (x1 < 0) return null;
        return Bitmap.createBitmap(voll, x0, y0, x1 - x0 + 1, y1 - y0 + 1);
    }

    /** Weiteres Motiv als eigenes Teil in die Mitte des Fotos legen. */
    void teilHinzu(Bitmap b) {
        Teil t = new Teil();
        t.orig = b.copy(Bitmap.Config.ARGB_8888, true);
        t.anzeige = anzeigeVon(t);
        t.gitterNeu();
        t.sc = Math.min(bildR.width() * 0.4f / t.orig.getWidth(), bildR.height() * 0.4f / t.orig.getHeight());
        t.cx = bildR.centerX(); t.cy = bildR.centerY();
        teile.add(t);
        sel = teile.size() - 1;
        invalidate();
    }

    /** Loescht das gewaehlte Teil (nur wenn mehr als eines da ist). */
    private final ArrayList<Object[]> geloescht = new ArrayList<>();

    /** Holt das zuletzt geloeschte Teil zurueck. */
    boolean teilZurueckholen() {
        if (geloescht.isEmpty()) return false;
        Object[] o = geloescht.remove(geloescht.size() - 1);
        int i = Math.min((Integer) o[1], teile.size());
        teile.add(i, (Teil) o[0]);
        sel = i;
        invalidate();
        return true;
    }

    boolean teilLoeschen() {
        if (teile.size() < 2) return false;
        geloescht.add(new Object[]{teile.get(sel), sel});
        teile.remove(sel);
        sel = Math.max(0, sel - 1);
        invalidate();
        return true;
    }

    private void meld(String s) { if (rueck != null) rueck.los(s); }

    private int trefferRahmen(float x, float y) {
        for (int i = teile.size() - 1; i >= 0; i--) {
            Teil t = teile.get(i);
            Matrix inv = new Matrix();
            if (!t.matrix().invert(inv)) continue;
            float[] q = {x, y};
            inv.mapPoints(q);
            if (Math.abs(q[0]) <= t.orig.getWidth() / 2f && Math.abs(q[1]) <= t.orig.getHeight() / 2f) return i;
        }
        return -1;
    }

    private int treffer(float x, float y) {
        for (int i = teile.size() - 1; i >= 0; i--) {
            Teil t = teile.get(i);
            Matrix inv = new Matrix();
            if (!t.matrix().invert(inv)) continue;
            float[] q = {x, y};
            inv.mapPoints(q);
            int px = Math.round(q[0] + t.orig.getWidth() / 2f), py = Math.round(q[1] + t.orig.getHeight() / 2f);
            for (int dy = -6; dy <= 6; dy += 3) for (int dx = -6; dx <= 6; dx += 3) {
                int ax = px + dx, ay = py + dy;
                if (ax >= 0 && ay >= 0 && ax < t.anzeige.getWidth() && ay < t.anzeige.getHeight()
                        && (t.anzeige.getPixel(ax, ay) >>> 24) > 40) return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ Beruehrung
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
        if (schneiden) {
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    schnitt = new ArrayList<>(); schnitt.add(new float[]{x, y}); break;
                case MotionEvent.ACTION_MOVE:
                    if (schnitt != null) {
                        float[] l = schnitt.get(schnitt.size() - 1);
                        if (Math.hypot(x - l[0], y - l[1]) > Ui.dp(3)) schnitt.add(new float[]{x, y});
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    ausschneiden();
                    schnitt = null;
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
        if (markieren) {
            Teil t0 = aktiv();
            if (t0 == null) return false;
            if (e.getPointerCount() >= 2) return true;
            int ma = e.getActionMasked();
            if (ma == MotionEvent.ACTION_DOWN || ma == MotionEvent.ACTION_MOVE) markPunkt(t0, e.getX(), e.getY(), ma == MotionEvent.ACTION_DOWN);
            invalidate();
            return true;
        }
        if (radieren) {
            Teil t0 = aktiv();
            if (t0 == null) return false;
            if (e.getPointerCount() >= 2) { rlx = -1; return true; }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: radiere(t0, e.getX(), e.getY(), true); break;
                case MotionEvent.ACTION_MOVE: radiere(t0, e.getX(), e.getY(), false); break;
                default: rlx = -1;
            }
            invalidate();
            return true;
        }
        Teil t = aktiv();
        if (t == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lx = e.getX(); ly = e.getY(); ld = 0; ziehe = -1;
                if (verformen) {
                    Matrix m = t.matrix();
                    float best = Ui.dp(30) * Ui.dp(30);
                    for (int i = 0; i < G * G; i++) {
                        float[] q = {t.gitter[i * 2], t.gitter[i * 2 + 1]};
                        m.mapPoints(q);
                        float dd = (q[0] - lx) * (q[0] - lx) + (q[1] - ly) * (q[1] - ly);
                        if (dd < best) { best = dd; ziehe = i; }
                    }
                    if (ziehe >= 0) { g0 = t.gitter.clone(); sx0 = g0[ziehe * 2]; sy0 = g0[ziehe * 2 + 1]; }
                }
                if (ziehe < 0 && teile.size() > 1) {
                    int h = treffer(lx, ly);
                    if (h < 0) h = trefferRahmen(lx, ly);
                    if (h >= 0 && h != sel) { Teil v = teile.remove(h); teile.add(v); sel = teile.size() - 1; t = aktiv(); }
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
                    if (ld > 0) t.sc = Math.max(0.02f, Math.min(20f, t.sc * d / ld));
                    float da = a - la;
                    while (da > 180) da -= 360;
                    while (da < -180) da += 360;
                    t.rot += da;
                    t.cx += mx - lx; t.cy += my - ly;
                    ld = d; la = a; lx = mx; ly = my;
                } else if (ziehe >= 0) {
                    Matrix inv = new Matrix();
                    if (t.matrix().invert(inv)) {
                        float[] q = {e.getX(), e.getY()};
                        inv.mapPoints(q);
                        float dx = q[0] - sx0, dy = q[1] - sy0;
                        float rad = 0.22f * Math.max(t.orig.getWidth(), t.orig.getHeight());
                        for (int k = 0; k < G * G; k++) {
                            float ex = g0[k * 2] - sx0, ey = g0[k * 2 + 1] - sy0;
                            float tt = (ex * ex + ey * ey) / (rad * rad);
                            float wgt = (float) Math.exp(-tt);
                            t.gitter[k * 2] = g0[k * 2] + dx * wgt;
                            t.gitter[k * 2 + 1] = g0[k * 2 + 1] + dy * wgt;
                        }
                        t.verzerrt = true;
                    }
                } else {
                    t.cx += e.getX() - lx; t.cy += e.getY() - ly; lx = e.getX(); ly = e.getY();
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
