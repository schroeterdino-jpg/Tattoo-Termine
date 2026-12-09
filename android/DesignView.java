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

    static final int G = 17;

    static class Teil {
        Bitmap orig, anzeige, farbe;
        float cx, cy, sc = 1, rot = 0;
        boolean sw = false;
        final float[] gitter = new float[G * G * 2];
        boolean verzerrt = false;
        boolean wickel = false;
        float th0 = 0f, wLast = -1e9f, wb = 1f;
        // fest auf dem 3D-Koerper
        boolean dreid = false;
        int dLimb, dK = 1; float dTh, dTv, dS, dRot, dU, dFk = 1f;
        int[] dPix, dFPix; int dw, dh;
        Bitmap dBmp; String dKey = ""; int dX0, dY0, dW2, dH2;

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
    Bitmap armOrig;
    float armWinkel = 0f;
    boolean radieren = false;
    boolean markieren = false;
    int markFarbe = 1;
    float pinsel = 16;
    float stiftBreite = 2f;
    boolean weissWeg = true, skizzieren = false, verformen = false, schneiden = false, dehnenModus = false;
    Rueck rueck;
    private boolean exportKlar = false;
    final ArrayList<Teil> teile = new ArrayList<>();
    int sel = 0;
    private int ziehe = -1;
    private float[] g0;
    private float sx0, sy0;
    private int dhx = 0, dhy = 0;
    private float[] bb0;

    /** Rahmen um alle Gitterpunkte: minX, minY, maxX, maxY (Teil-Koordinaten). */
    private static float[] gitterRahmen(float[] g) {
        float x0 = 1e9f, y0 = 1e9f, x1 = -1e9f, y1 = -1e9f;
        for (int i = 0; i < G * G; i++) { x0 = Math.min(x0, g[i * 2]); x1 = Math.max(x1, g[i * 2]); y0 = Math.min(y0, g[i * 2 + 1]); y1 = Math.max(y1, g[i * 2 + 1]); }
        return new float[]{x0, y0, x1, y1};
    }
    private float ansicht = 1f;
    /** Ansicht zoomen: Foto vergroessern und verschieben (zwei Finger), ohne das Motiv anzufassen. */
    boolean ansichtModus = false;
    private float vz = 1f, vx = 0f, vy = 0f, vld = 0f, vlx, vly;

    void ansichtZurueck() { vz = 1f; vx = 0f; vy = 0f; invalidate(); }
    /** Vergroessert die Ansicht und zentriert das gewaehlte Motiv. */
    void ansichtAufMotiv(float z) {
        Teil t = aktiv();
        if (t == null || getWidth() == 0) return;
        vz = z;
        vx = getWidth() / 2f - t.cx * vz;
        vy = getHeight() / 2f - t.cy * vz;
        ansichtKlemmen();
        invalidate();
    }
    boolean ansichtGezoomt() { return vz > 1.01f; }

    private void ansichtKlemmen() {
        if (vz <= 1.01f) { vz = 1f; vx = 0f; vy = 0f; return; }
        vx = Math.max(getWidth() * (1 - vz), Math.min(0f, vx));
        vy = Math.max(getHeight() * (1 - vz), Math.min(0f, vy));
    }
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

    /** Tauscht das Hintergrundbild (gleiche Groesse), z. B. bei der 360-Grad-Ansicht; das Motiv bleibt. */
    void armErsetzen(Bitmap b) {
        arm = b; armOrig = b; armWinkel = 0f;
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            float sc = Math.min((float) w / arm.getWidth(), (float) h / arm.getHeight());
            float aw = arm.getWidth() * sc, ah = arm.getHeight() * sc;
            bildR.set((w - aw) / 2f, (h - ah) / 2f, (w + aw) / 2f, (h + ah) / 2f);
        }
        invalidate();
    }

    /** Dreht das Hintergrundbild (Arm, Bein …) auf den gegebenen Winkel; das Motiv bleibt stehen. */
    void armDrehen(float winkel) {
        if (armOrig == null) return;
        armWinkel = ((winkel % 360f) + 360f) % 360f;
        wC = null; for (Teil tt : teile) tt.wickel = false;
        if (armWinkel == 0f) arm = armOrig;
        else {
            double a = Math.toRadians(armWinkel);
            float cs = (float) Math.abs(Math.cos(a)), sn = (float) Math.abs(Math.sin(a));
            int w = armOrig.getWidth(), h = armOrig.getHeight();
            int nw = Math.round(w * cs + h * sn), nh = Math.round(w * sn + h * cs);
            Bitmap o = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(o);
            c.drawColor(0xFF2A2724);
            Matrix m = new Matrix();
            m.postTranslate(-w / 2f, -h / 2f);
            m.postRotate(armWinkel);
            m.postTranslate(nw / 2f, nh / 2f);
            Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
            c.drawBitmap(armOrig, m, pt);
            arm = o;
        }
        int w = getWidth(), h = getHeight();
        if (w > 0 && h > 0) {
            float sc = Math.min((float) w / arm.getWidth(), (float) h / arm.getHeight());
            float aw = arm.getWidth() * sc, ah = arm.getHeight() * sc;
            bildR.set((w - aw) / 2f, (h - ah) / 2f, (w + aw) / 2f, (h + ah) / 2f);
        }
        invalidate();
    }

    /** Macht aus dem Motiv schwarze Tinte: loest auch ein Tattoo vom Foto der Haut (Haut und Untergrund werden durchsichtig). */
    void tinte() {
        Teil t = aktiv();
        if (t == null) return;
        merke();
        int w = t.orig.getWidth(), h = t.orig.getHeight();
        int[] px = new int[w * h];
        t.orig.getPixels(px, 0, w, 0, 0, w, h);
        float[] lum = new float[w * h];
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            lum[i] = (0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255)) / 255f;
        }
        int bs = Math.max(4, Math.round(Math.max(w, h) / 150f));
        int bw = (w + bs - 1) / bs, bh = (h + bs - 1) / bs;
        float[] mx = new float[bw * bh], mn = new float[bw * bh];
        java.util.Arrays.fill(mx, 0f); java.util.Arrays.fill(mn, 1f);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            if ((px[y * w + x] >>> 24) < 128) continue;
            int bi = (y / bs) * bw + (x / bs);
            float l = lum[y * w + x];
            if (l > mx[bi]) mx[bi] = l;
            if (l < mn[bi]) mn[bi] = l;
        }
        // 5x5 Bloecke ausbreiten: so gross ist die "Umgebung"
        float[] mx2 = new float[bw * bh], mn2 = new float[bw * bh];
        for (int by = 0; by < bh; by++) for (int bx = 0; bx < bw; bx++) {
            float a = 0f, b = 1f;
            for (int dy = -2; dy <= 2; dy++) for (int dx = -2; dx <= 2; dx++) {
                int yy = Math.max(0, Math.min(bh - 1, by + dy)), xx = Math.max(0, Math.min(bw - 1, bx + dx));
                a = Math.max(a, mx[yy * bw + xx]); b = Math.min(b, mn[yy * bw + xx]);
            }
            mx2[by * bw + bx] = a; mn2[by * bw + bx] = b;
        }
        float[] dd = new float[w * h], dl = new float[w * h];
        int cD = 0, cL = 0;
        for (int y = 0; y < h; y++) {
            float fy = Math.max(0f, Math.min(bh - 1f, (y + 0.5f) / bs - 0.5f)); int y0 = (int) fy, y1 = Math.min(bh - 1, y0 + 1); float ty = fy - y0;
            for (int x = 0; x < w; x++) {
                float fx = Math.max(0f, Math.min(bw - 1f, (x + 0.5f) / bs - 0.5f)); int x0 = (int) fx, x1 = Math.min(bw - 1, x0 + 1); float tx = fx - x0;
                float bmx = (mx2[y0 * bw + x0] * (1 - tx) + mx2[y0 * bw + x1] * tx) * (1 - ty) + (mx2[y1 * bw + x0] * (1 - tx) + mx2[y1 * bw + x1] * tx) * ty;
                float bmn = (mn2[y0 * bw + x0] * (1 - tx) + mn2[y0 * bw + x1] * tx) * (1 - ty) + (mn2[y1 * bw + x0] * (1 - tx) + mn2[y1 * bw + x1] * tx) * ty;
                int i = y * w + x;
                dd[i] = bmx - lum[i]; dl[i] = lum[i] - bmn;
                if ((px[i] >>> 24) < 128) continue;
                if (dd[i] > 0.25f) cD++;
                if (dl[i] > 0.25f) cL++;
            }
        }
        // Tinte ist immer die kleinere Flaeche: dunkle Linien auf heller Haut oder helle Linien auf dunklem Grund
        boolean dunkel = cD <= cL;
        float[] sort = lum.clone();
        java.util.Arrays.sort(sort);
        float med = sort[sort.length / 2];
        float[] d = dunkel ? dd : dl;
        // Rand des Ausschnitts wegnehmen: nur Pixel, die rundherum ganz sichtbar sind
        int rr = Math.max(2, Math.round(Math.max(w, h) / 70f));
        float[] am = new float[w * h], tmp = new float[w * h];
        for (int i = 0; i < px.length; i++) am[i] = (px[i] >>> 24) >= 128 ? 1f : 0f;
        for (int y = 0; y < h; y++) {
            float sum = 0f;
            for (int x = -rr; x <= rr; x++) sum += am[y * w + Math.max(0, Math.min(w - 1, x))];
            for (int x = 0; x < w; x++) {
                tmp[y * w + x] = sum / (2 * rr + 1);
                sum += am[y * w + Math.min(w - 1, x + rr + 1)] - am[y * w + Math.max(0, x - rr)];
            }
        }
        for (int x = 0; x < w; x++) {
            float sum = 0f;
            for (int y = -rr; y <= rr; y++) sum += tmp[Math.max(0, Math.min(h - 1, y)) * w + x];
            for (int y = 0; y < h; y++) {
                am[y * w + x] = sum / (2 * rr + 1);
                sum += tmp[Math.min(h - 1, y + rr + 1) * w + x] - tmp[Math.max(0, y - rr) * w + x];
            }
        }
        for (int i = 0; i < px.length; i++) {
            float rand = Math.max(0f, Math.min(1f, (am[i] - 0.80f) / 0.18f));
            float loc = Math.max(0f, Math.min(1f, (d[i] - 0.10f) / 0.35f));
            float ab = dunkel
                    ? Math.max(0f, Math.min(1f, (med * 0.55f - lum[i]) / (med * 0.3f)))
                    : Math.max(0f, Math.min(1f, (lum[i] - (med + (1f - med) * 0.45f)) / ((1f - med) * 0.3f)));
            float ink = Math.max(loc, ab) * rand;
            int al = Math.round(ink * (px[i] >>> 24));
            px[i] = al << 24;
        }
        t.orig = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        t.anzeige = anzeigeVon(t);
        invalidate();
    }

    /** Hell und Dunkel des gewaehlten Motivs tauschen (weisse Linien werden schwarz). */
    void umkehren() {
        Teil t = aktiv();
        if (t == null) return;
        merke();
        int w = t.orig.getWidth(), h = t.orig.getHeight();
        int[] px = new int[w * h];
        t.orig.getPixels(px, 0, w, 0, 0, w, h);
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            px[i] = (p & 0xFF000000) | (0xFFFFFF - (p & 0xFFFFFF));
        }
        t.orig = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
        t.anzeige = anzeigeVon(t);
        invalidate();
    }

    /** Gewaehltes Teil zwischen Farbe und Schwarz-Weiss umschalten. */
    boolean schwarzWeiss() {
        Teil t = aktiv();
        if (t == null) return false;
        merke();
        t.sw = !t.sw;
        t.anzeige = anzeigeVon(t);
        invalidate();
        return t.sw;
    }

    // ---- Freistellen durch Antippen (SAM 2.1 Tiny, auf dem Handy)
    private final ArrayList<float[]> markPunkte = new ArrayList<>();   // {x, y, radius, farbe} in Teil-Koordinaten (Mitte = 0)
    private final ArrayList<float[][]> samMasken = new ArrayList<>();  // je Tipp: 3 Masken (klein, mittel, gross)
    private Sam.Merkmale samM;
    private Bitmap samOrig;
    private Teil samTeil;
    private Rueck samMeldung;
    private int samVariante = 1;
    private boolean samBusy, mtap;
    private float mx, my;

    void samVariante(int v) { samVariante = v; samVorschau(); }

    /** Verlaesst den Antipp-Modus und stellt das Original wieder her (falls nicht uebernommen). */
    void markierenLeeren() {
        markPunkte.clear(); samMasken.clear(); samM = null;
        if (samOrig != null && samTeil != null && teile.contains(samTeil)) { samTeil.orig = samOrig; samTeil.anzeige = anzeigeVon(samTeil); }
        samOrig = null; samTeil = null;
        invalidate();
    }

    /** Analysiert das Bild des gewaehlten Teils im Hintergrund. */
    void samStart(final Rueck meldung, final Runnable bereit) {
        final Teil t = aktiv();
        if (t == null) { bereit.run(); return; }
        samTeil = t; samMeldung = meldung;
        samOrig = t.orig.copy(Bitmap.Config.ARGB_8888, true);
        markPunkte.clear(); samMasken.clear(); samM = null; samBusy = true;
        final Bitmap src = samOrig;
        new Thread(() -> {
            Sam.Merkmale m = null; Throwable fe = null;
            try { m = Sam.analysiere(getContext(), src); } catch (Throwable e) { fe = e; }
            final Sam.Merkmale mm = m; final Throwable ff = fe;
            post(() -> {
                samBusy = false;
                if (mm == null) meldung.los("ANALYSE GING NICHT: " + (ff == null ? "?" : ff.getClass().getSimpleName()));
                else { samM = mm; meldung.los("TIPPE AUF DEN VOGEL (GRÜN) · AUF STÖRENDES MIT „WEG“"); }
                bereit.run();
            });
        }).start();
    }

    private void samTipp(final Teil t, float x, float y) {
        if (samM == null || samOrig == null || samBusy) return;
        Matrix inv = new Matrix();
        if (!t.matrix().invert(inv)) return;
        final float[] q = {x, y};
        inv.mapPoints(q);
        final int W = samOrig.getWidth(), H = samOrig.getHeight();
        final float px = q[0] + W / 2f, py = q[1] + H / 2f;
        if (px < 0 || py < 0 || px >= W || py >= H) return;
        final float fb = markFarbe;
        samBusy = true;
        if (samMeldung != null) samMeldung.los("RECHNE …");
        new Thread(() -> {
            float[][] r = null;
            try { r = Sam.tippen(getContext(), samM, px / W, py / H); } catch (Throwable ignored) { }
            final float[][] rr = r;
            post(() -> {
                samBusy = false;
                if (rr == null) { if (samMeldung != null) samMeldung.los("DAS GING NICHT · NOCHMAL TIPPEN"); }
                else {
                    markPunkte.add(new float[]{q[0], q[1], Ui.dp(7) / t.sc, fb});
                    samMasken.add(rr);
                    samVorschau();
                    if (samMeldung != null) samMeldung.los("NOCH EIN TIPP FÜR FEHLENDES · ODER „KLEIN/MITTEL/GROSS“ WÄHLEN · DANN „FERTIG“");
                }
                invalidate();
            });
        }).start();
    }

    /** Rechnet aus den Tipps das Bild mit Durchsichtigkeit. */
    private Bitmap samErgebnis() {
        int W = samOrig.getWidth(), H = samOrig.getHeight(), M = Sam.M;
        float[] c = new float[M * M];
        boolean gruen = false;
        for (float[] pt : markPunkte) if (pt[3] > 0.5f) gruen = true;
        for (int i = 0; i < c.length; i++) {
            float g = -10f, r = -1e9f;
            for (int k = 0; k < markPunkte.size(); k++) {
                float l = samMasken.get(k)[samVariante][i];
                if (markPunkte.get(k)[3] > 0.5f) g = Math.max(g, l); else r = Math.max(r, l);
            }
            c[i] = gruen ? g : -10f;
            if (r > -1e8f) c[i] = Math.min(c[i], -r);
        }
        // lose Flecken entfernen: nur zusammenhaengende Bereiche behalten, die mindestens 4 % vom groessten sind
        int[] lab = new int[M * M];
        ArrayList<int[]> teileL = new ArrayList<>();
        int[] qq = new int[M * M];
        int nl = 0, groesster = 0;
        for (int i0 = 0; i0 < c.length; i0++) {
            if (c[i0] <= 0 || lab[i0] != 0) continue;
            nl++;
            int qh = 0, qt = 0;
            qq[qt++] = i0; lab[i0] = nl;
            while (qh < qt) {
                int i = qq[qh++], x = i % M, y = i / M;
                if (x > 0 && c[i - 1] > 0 && lab[i - 1] == 0) { lab[i - 1] = nl; qq[qt++] = i - 1; }
                if (x + 1 < M && c[i + 1] > 0 && lab[i + 1] == 0) { lab[i + 1] = nl; qq[qt++] = i + 1; }
                if (y > 0 && c[i - M] > 0 && lab[i - M] == 0) { lab[i - M] = nl; qq[qt++] = i - M; }
                if (y + 1 < M && c[i + M] > 0 && lab[i + M] == 0) { lab[i + M] = nl; qq[qt++] = i + M; }
            }
            teileL.add(new int[]{nl, qt});
            groesster = Math.max(groesster, qt);
        }
        boolean[] ok = new boolean[nl + 1];
        for (int[] tl : teileL) ok[tl[0]] = tl[1] >= groesster * 0.04f;
        for (int i = 0; i < c.length; i++) if (c[i] > 0 && !ok[lab[i]]) c[i] = -10f;
        int[] o = new int[W * H];
        samOrig.getPixels(o, 0, W, 0, 0, W, H);
        for (int y = 0; y < H; y++) {
            float fy = Math.max(0f, Math.min(M - 1f, (y + 0.5f) * M / H - 0.5f));
            int y0 = (int) fy, y1 = Math.min(M - 1, y0 + 1);
            float ty = fy - y0;
            for (int x = 0; x < W; x++) {
                float fx = Math.max(0f, Math.min(M - 1f, (x + 0.5f) * M / W - 0.5f));
                int x0 = (int) fx, x1 = Math.min(M - 1, x0 + 1);
                float tx = fx - x0;
                float v = (1 - ty) * ((1 - tx) * c[y0 * M + x0] + tx * c[y0 * M + x1]) + ty * ((1 - tx) * c[y1 * M + x0] + tx * c[y1 * M + x1]);
                float al = Math.max(0f, Math.min(1f, (v - 0.4f) / 0.6f));   // scharfe Kante, etwas nach innen: kein dunkler Saum
                int p = o[y * W + x];
                o[y * W + x] = (((int) ((p >>> 24) * al)) << 24) | (p & 0xFFFFFF);
            }
        }
        return Bitmap.createBitmap(o, W, H, Bitmap.Config.ARGB_8888);
    }

    private void samVorschau() {
        if (samTeil == null || samOrig == null || !teile.contains(samTeil)) return;
        samTeil.orig = markPunkte.isEmpty() ? samOrig : samErgebnis();
        samTeil.anzeige = anzeigeVon(samTeil);
        invalidate();
    }

    /** Letzten Tipp zuruecknehmen. */
    boolean samZurueck() {
        if (markPunkte.isEmpty()) return false;
        markPunkte.remove(markPunkte.size() - 1);
        samMasken.remove(samMasken.size() - 1);
        samVorschau();
        return true;
    }

    /** Uebernimmt das Ergebnis (zugeschnitten und gross), Rueckgaengig bleibt moeglich. */
    boolean samFertig() {
        if (samTeil == null || samOrig == null || markPunkte.isEmpty() || !teile.contains(samTeil)) return false;
        Bitmap fertig = samErgebnis();
        Teil t = samTeil;
        t.orig = samOrig;
        samOrig = null; samTeil = null;
        markPunkte.clear(); samMasken.clear(); samM = null;
        sel = teile.indexOf(t);
        aktivErsetzen(fertig);
        return true;
    }

    // ---- Rueckgaengig (ganzer Stand: Teile, Lage, Form, Skizze)
    private final ArrayList<Object[]> stand = new ArrayList<>();
    private boolean merkenOffen = false;

    void merke() {
        ArrayList<Object[]> l = new ArrayList<>();
        for (Teil t : teile) l.add(new Object[]{t, t.orig, t.anzeige, t.cx, t.cy, t.sc, t.rot, t.sw, t.gitter.clone(), t.verzerrt, t.farbe, new Object[]{t.dreid, t.dLimb, t.dK, t.dTh, t.dS, t.dRot, t.dU, t.dPix, t.dFPix, t.dw, t.dh, t.dFk, t.dTv}});
        stand.add(new Object[]{l, sel, new ArrayList<>(striche)});
        if (stand.size() > 30) stand.remove(0);
    }

    private void lazyMerke() { if (merkenOffen) { merkenOffen = false; merke(); } }

    @SuppressWarnings("unchecked")
    boolean rueckgaengig() {
        if (stand.isEmpty()) return false;
        Object[] s0 = stand.remove(stand.size() - 1);
        teile.clear();
        for (Object[] o : (ArrayList<Object[]>) s0[0]) {
            Teil t = (Teil) o[0];
            t.orig = (Bitmap) o[1]; t.anzeige = (Bitmap) o[2];
            t.cx = (Float) o[3]; t.cy = (Float) o[4]; t.sc = (Float) o[5]; t.rot = (Float) o[6];
            t.sw = (Boolean) o[7];
            System.arraycopy((float[]) o[8], 0, t.gitter, 0, t.gitter.length);
            t.verzerrt = (Boolean) o[9];
            t.farbe = (Bitmap) o[10];
            Object[] d = (Object[]) o[11];
            t.dreid = (Boolean) d[0]; t.dLimb = (Integer) d[1]; t.dK = (Integer) d[2];
            t.dTh = (Float) d[3]; t.dS = (Float) d[4]; t.dRot = (Float) d[5]; t.dU = (Float) d[6];
            t.dPix = (int[]) d[7]; t.dFPix = (int[]) d[8]; t.dw = (Integer) d[9]; t.dh = (Integer) d[10]; t.dFk = (Float) d[11]; t.dTv = (Float) d[12];
            t.dBmp = null; t.dKey = "";
            teile.add(t);
        }
        sel = Math.min((Integer) s0[1], Math.max(0, teile.size() - 1));
        striche.clear();
        striche.addAll((ArrayList<Strich>) s0[2]);
        invalidate();
        return true;
    }

    // ---- Kolorieren: Farbe auf einer eigenen Ebene unter den Linien des Motivs
    boolean kolorieren = false;
    int kWerk = 0;                 // 0 Fuellen, 1 Pinsel hart, 2 weich, 3 Spruehen, 4 Farbe weg
    int kFarbe = 0xFFD0202A;
    float kGroesse = 10f, kDeck = 1f;
    private float kLx = -1, kLy = -1, kx0, ky0;
    private boolean kDown, kMoved;
    private final java.util.Random kRnd = new java.util.Random();

    private float[] kLokal(Teil t, float x, float y) {
        Matrix inv = new Matrix();
        if (!t.matrix().invert(inv)) return null;
        float[] q = {x, y};
        inv.mapPoints(q);
        return new float[]{q[0] + t.orig.getWidth() / 2f, q[1] + t.orig.getHeight() / 2f};
    }

    private boolean kPend = false;
    boolean kSchutz = true;
    private boolean[] kMask; private int[] kBasis;

    private boolean kTouch(MotionEvent e) {
        Teil t0 = aktiv();
        if (t0 == null) return false;
        float x = e.getX(), y = e.getY();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                kDown = true; kMoved = false; kPend = true; kx0 = x; ky0 = y; kLx = -1;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!kDown) break;
                if (kPend && Math.hypot(x - kx0, y - ky0) > Ui.dp(kWerk == 0 ? 20 : 6)) {
                    kMoved = true; kPend = false;
                    if (kWerk != 0) { malen(t0, kx0, ky0, true); malen(t0, x, y, false); }
                } else if (!kPend && kWerk != 0) malen(t0, x, y, false);
                break;
            case MotionEvent.ACTION_UP:
                if (kDown && kPend) {
                    if (kWerk == 0) fuellen(t0, kx0, ky0); else malen(t0, kx0, ky0, true);
                }
                kDown = false; kPend = false; kLx = -1; kMask = null; kBasis = null; kLayer = null;
                break;
            default: kLx = -1; kDown = false; kPend = false; kMask = null; kBasis = null;
        }
        invalidate();
        return true;
    }

    private void farbeBereit(Teil t) {
        int w = t.orig.getWidth(), h = t.orig.getHeight();
        if (t.farbe == null || t.farbe.getWidth() != w || t.farbe.getHeight() != h) t.farbe = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        else t.farbe = t.farbe.copy(Bitmap.Config.ARGB_8888, true);   // alte Ebene bleibt fuer Rueckgaengig
    }

    private Bitmap kLayer;
    private Bitmap fcAnz; private boolean[] fcBlk; private boolean[][] fcBd = new boolean[4][]; private boolean[] fcBd1;
    private boolean kMaskFail;
    private int kMaskTry;
    private static final String G_LINIE = "Auf die Linie getippt. Bitte in die Fläche tippen.";

    private void kReach(Teil t, float cx, float cy, float R) {
        int w = t.orig.getWidth(), h = t.orig.getHeight();
        boolean[] bd = fcBd1;
        if (bd == null || kMask == null) return;
        int sx = Math.round(cx - 0.5f), sy = Math.round(cy - 0.5f);
        if (sx < 0 || sy < 0 || sx >= w || sy >= h) return;
        if (bd[sy * w + sx]) {
            boolean ok = false;
            for (int dy = -2; dy <= 2 && !ok; dy++) for (int dx = -2; dx <= 2 && !ok; dx++) {
                int x2 = sx + dx, y2 = sy + dy;
                if (x2 >= 0 && y2 >= 0 && x2 < w && y2 < h && !bd[y2 * w + x2]) { sx = x2; sy = y2; ok = true; }
            }
            if (!ok) return;
        }
        int Ri = (int) Math.ceil(R), bw = 2 * Ri + 1;
        int ox = sx - Ri, oy = sy - Ri;
        boolean[] vis = new boolean[bw * bw];
        int[] st = new int[bw * bw];
        int sp = 0;
        st[sp++] = sy * w + sx; vis[(sy - oy) * bw + (sx - ox)] = true;
        float R2 = R * R;
        while (sp > 0) {
            int i = st[--sp];
            int x = i % w, y = i / w;
            kMask[i] = true;
            for (int k = 0; k < 4; k++) {
                int x2 = x + (k == 0 ? -1 : k == 1 ? 1 : 0), y2 = y + (k == 2 ? -1 : k == 3 ? 1 : 0);
                if (x2 < 0 || y2 < 0 || x2 >= w || y2 >= h) continue;
                int j = y2 * w + x2;
                if ((x2 - sx) * (x2 - sx) + (y2 - sy) * (y2 - sy) > R2) continue;
                int vi = (y2 - oy) * bw + (x2 - ox);
                if (vis[vi]) continue;
                vis[vi] = true;
                if (bd[j]) { kMask[j] = true; continue; }   // Linienrand: Farbe darf bis unter die Linie
                st[sp++] = j;
            }
        }
    }

    private void malen(Teil t, float x, float y, boolean neu) {
        float[] q = kLokal(t, x, y);
        if (q == null) return;
        int w = t.orig.getWidth(), h = t.orig.getHeight();
        if (neu) {
            merke(); farbeBereit(t); kLx = -1;
            kMask = null; kBasis = null; kLayer = null;
            if (kWerk != 4) {
                kBasis = new int[w * h];
                t.farbe.getPixels(kBasis, 0, w, 0, 0, w, h);
                kLayer = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                if (kSchutz && cacheBereit(t)) kMask = new boolean[w * h];
            }
        }
        if (t.farbe == null) return;
        float r = Math.max(0.8f, Ui.dp(kGroesse) / (t.sc * vz));
        float x0 = kLx < 0 ? q[0] : kLx, y0 = kLx < 0 ? q[1] : kLy;
        // Linien schuetzen: an jeder Pinselstelle nur die Pixel freigeben, die ohne Ueberqueren einer Linie erreichbar sind
        if (kMask != null) {
            float stp = Math.max(0.8f, r * 0.4f);
            int ns = Math.max(1, (int) (Math.hypot(q[0] - x0, q[1] - y0) / stp));
            for (int i = 1; i <= ns; i++) kReach(t, x0 + (q[0] - x0) * i / ns, y0 + (q[1] - y0) * i / ns, r * 1.12f + 1f);
        }
        Canvas c = new Canvas(kWerk == 4 ? t.farbe : kLayer);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        int rgb = kFarbe & 0xFFFFFF;
        float dist = (float) Math.hypot(q[0] - x0, q[1] - y0);
        float step = Math.max(0.6f, r * (kWerk == 2 ? 0.2f : kWerk == 3 ? 0.5f : 0.25f));
        int n = Math.max(1, (int) (dist / step));
        if (kWerk == 1 || kWerk == 4) {
            if (kWerk == 4) p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
            else p.setColor(0xFF000000 | rgb);
            p.setStyle(Paint.Style.STROKE); p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(2f * r);
            if (dist < 0.01f) { p.setStyle(Paint.Style.FILL); c.drawCircle(q[0], q[1], r, p); }
            else c.drawLine(x0, y0, q[0], q[1], p);
        } else {
            for (int i = 1; i <= n; i++) {
                float cx = x0 + (q[0] - x0) * i / n, cy = y0 + (q[1] - y0) * i / n;
                if (kWerk == 2) {
                    int c1 = (56 << 24) | rgb;
                    p.setShader(new android.graphics.RadialGradient(cx, cy, r, new int[]{c1, rgb}, null, android.graphics.Shader.TileMode.CLAMP));
                    c.drawCircle(cx, cy, r, p);
                } else {
                    p.setShader(null); p.setColor(0xFF000000 | rgb);
                    int k = Math.max(4, Math.min(40, Math.round(r * 0.9f)));
                    for (int j = 0; j < k; j++) {
                        double ang = kRnd.nextDouble() * Math.PI * 2, d = Math.sqrt(kRnd.nextDouble()) * r;
                        float rr = Math.max(0.6f, r * 0.07f * (0.5f + kRnd.nextFloat()));
                        c.drawCircle(cx + (float) (Math.cos(ang) * d), cy + (float) (Math.sin(ang) * d), rr, p);
                    }
                }
            }
        }
        if (kWerk != 4 && kLayer != null && kBasis != null) {
            // Strich mit der gewaehlten Staerke auftragen: ein Strich wird nie dunkler als die Staerke (wie beim Fuellen)
            int bx0 = Math.max(0, (int) Math.floor(Math.min(x0, q[0]) - r * 1.15f - 4)), bx1 = Math.min(w - 1, (int) Math.ceil(Math.max(x0, q[0]) + r * 1.15f + 4));
            int by0 = Math.max(0, (int) Math.floor(Math.min(y0, q[1]) - r * 1.15f - 4)), by1 = Math.min(h - 1, (int) Math.ceil(Math.max(y0, q[1]) + r * 1.15f + 4));
            int bw = bx1 - bx0 + 1, bh = by1 - by0 + 1;
            if (bw > 0 && bh > 0) {
                int[] lp = new int[bw * bh];
                kLayer.getPixels(lp, 0, bw, bx0, by0, bw, bh);
                int deck = Math.round(255f * kDeck);
                for (int yy = 0; yy < bh; yy++) for (int xx = 0; xx < bw; xx++) {
                    int gi = (by0 + yy) * w + bx0 + xx, ix = yy * bw + xx;
                    int base = kBasis[gi], l = lp[ix];
                    int la = ((l >>> 24) * deck + 127) / 255;
                    if (la == 0 || (kMask != null && !kMask[gi])) { lp[ix] = base; continue; }
                    int ba = base >>> 24;
                    int oa = la + ba * (255 - la) / 255;
                    if (oa <= 0) { lp[ix] = base; continue; }
                    int out = oa << 24;
                    for (int sh = 0; sh <= 16; sh += 8) {
                        int lc = (l >> sh) & 255, bc = (base >> sh) & 255;
                        int v = (lc * la + bc * ba * (255 - la) / 255) / oa;
                        out |= Math.min(255, v) << sh;
                    }
                    lp[ix] = out;
                }
                t.farbe.setPixels(lp, 0, bw, bx0, by0, bw, bh);
            }
        }
        kLx = q[0]; kLy = q[1];
    }

    private static boolean[] erweitern(boolean[] m, int w, int h, int r) {
        boolean[] t = new boolean[w * h], o = new boolean[w * h];
        for (int y = 0; y < h; y++) {
            int cnt = 0;
            for (int x = 0; x <= Math.min(w - 1, r); x++) if (m[y * w + x]) cnt++;
            for (int x = 0; x < w; x++) {
                t[y * w + x] = cnt > 0;
                int add = x + r + 1, del = x - r;
                if (add < w && m[y * w + add]) cnt++;
                if (del >= 0 && m[y * w + del]) cnt--;
            }
        }
        for (int x = 0; x < w; x++) {
            int cnt = 0;
            for (int y = 0; y <= Math.min(h - 1, r); y++) if (t[y * w + x]) cnt++;
            for (int y = 0; y < h; y++) {
                o[y * w + x] = cnt > 0;
                int add = y + r + 1, del = y - r;
                if (add < h && t[add * w + x]) cnt++;
                if (del >= 0 && t[del * w + x]) cnt--;
            }
        }
        return o;
    }

    private void meldung(String t) {
        if (rueck != null) rueck.los(t.toUpperCase());
        try { android.widget.Toast.makeText(getContext(), t, android.widget.Toast.LENGTH_SHORT).show(); } catch (Throwable x) { }
    }

    /** Die Flaeche um einen Punkt, begrenzt von den dunklen Linien des Motivs (etwas unter die Linie hinein). null = keine geschlossene Flaeche. */
    /** Linien des Motivs einmal pro Bild berechnen (Zwischenspeicher). */
    private boolean cacheBereit(Teil t) {
        int w = t.anzeige.getWidth(), h = t.anzeige.getHeight();
        if (fcAnz != t.anzeige || fcBlk == null) {
        int[] ap = new int[w * h];
        t.anzeige.getPixels(ap, 0, w, 0, 0, w, h);
        boolean[] blk0 = new boolean[w * h];
        float[] lm = new float[w * h];
        for (int i = 0; i < ap.length; i++) {
            int p = ap[i];
            lm[i] = (0.299f * ((p >> 16) & 255) + 0.587f * ((p >> 8) & 255) + 0.114f * (p & 255)) / 255f;
        }
        // Mittlere Helligkeit der Umgebung (Summentabelle): so werden auch helle, feine Linien auf Haut erkannt
        double[] ig = new double[(w + 1) * (h + 1)];
        for (int y = 0; y < h; y++) {
            double rs = 0;
            for (int x = 0; x < w; x++) { rs += lm[y * w + x]; ig[(y + 1) * (w + 1) + x + 1] = ig[y * (w + 1) + x + 1] + rs; }
        }
        int wr = Math.max(4, Math.max(w, h) / 60);
        for (int y = 0; y < h; y++) {
            int ya = Math.max(0, y - wr), yb = Math.min(h, y + wr + 1);
            for (int x = 0; x < w; x++) {
                int i = y * w + x;
                if ((ap[i] >>> 24) < 110) continue;
                int xa = Math.max(0, x - wr), xb = Math.min(w, x + wr + 1);
                double sum = ig[yb * (w + 1) + xb] - ig[ya * (w + 1) + xb] - ig[yb * (w + 1) + xa] + ig[ya * (w + 1) + xa];
                float mean = (float) (sum / ((xb - xa) * (yb - ya)));
                blk0[i] = lm[i] < 0.45f || lm[i] < mean - 0.07f;
            }
        }
            fcBlk = blk0; fcBd = new boolean[4][]; fcBd1 = null; fcAnz = t.anzeige;
        }
        if (fcBd1 == null) fcBd1 = erweitern(fcBlk, w, h, 1);
        return fcBlk != null;
    }

    private boolean[] flaeche(Teil t, int sx, int sy, String[] grund, boolean strikt) {
        int w = t.anzeige.getWidth(), h = t.anzeige.getHeight();
        if (sx < 0 || sy < 0 || sx >= w || sy >= h) { if (grund != null) grund[0] = "Da ist kein Motiv. In das Motiv tippen."; return null; }
        if (!cacheBereit(t)) return null;
        final boolean[] blk = fcBlk;
        // Erst genau, dann immer grosszuegiger Luecken in den Linien schliessen
        float[] teiler = {500f, 220f, 110f, 65f};
        String letzter = "Die Fläche ist nicht geschlossen (Lücke in der Linie).";
        for (int li = 0; li < teiler.length; li++) {
            int rr = Math.max(1, Math.round(Math.max(w, h) / teiler[li]));
            if (fcBd[li] == null) fcBd[li] = erweitern(blk, w, h, rr);
            boolean[] bd = fcBd[li];
            int px0 = sx, py0 = sy;
            if (bd[py0 * w + px0] && strikt) {
                if (li == 0) { if (grund != null) grund[0] = G_LINIE; return null; }   // wirklich auf der Linie
                break;                                                              // sonst: Fläche war offen
            }
            if (bd[py0 * w + px0]) {
                boolean ok = false;
                int R = 4 * rr + 4;
                for (int d = 1; d <= R && !ok; d++) for (int dy = -d; dy <= d && !ok; dy++) for (int dx = -d; dx <= d && !ok; dx++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != d) continue;
                    int x2 = sx + dx, y2 = sy + dy;
                    if (x2 >= 0 && y2 >= 0 && x2 < w && y2 < h && !bd[y2 * w + x2]) { px0 = x2; py0 = y2; ok = true; }
                }
                if (!ok) { letzter = G_LINIE; continue; }
            }
            boolean[] fill = new boolean[w * h];
            int[] stack = new int[w * h];
            int sp0 = 0, cnt = 0;
            stack[sp0++] = py0 * w + px0; fill[py0 * w + px0] = true;
            while (sp0 > 0) {
                int i = stack[--sp0];
                cnt++;
                int xx = i % w, yy = i / w;
                if (xx > 0 && !fill[i - 1] && !bd[i - 1]) { fill[i - 1] = true; stack[sp0++] = i - 1; }
                if (xx < w - 1 && !fill[i + 1] && !bd[i + 1]) { fill[i + 1] = true; stack[sp0++] = i + 1; }
                if (yy > 0 && !fill[i - w] && !bd[i - w]) { fill[i - w] = true; stack[sp0++] = i - w; }
                if (yy < h - 1 && !fill[i + w] && !bd[i + w]) { fill[i + w] = true; stack[sp0++] = i + w; }
            }
            if (cnt > 0.4f * w * h) { letzter = "Die Fläche ist nicht geschlossen (Lücke in der Linie)."; continue; }
            return erweitern(fill, w, h, rr);
        }
        if (grund != null) grund[0] = letzter;
        return null;
    }

    /** Fuer kleine oder offene Flaechen: Fuellen nur im Umkreis R um den Punkt, begrenzt von den (fein erkannten) Linien. */
    private boolean[] flaecheNah(Teil t, int sx, int sy, float R) {
        int w = t.anzeige.getWidth(), h = t.anzeige.getHeight();
        if (fcBd1 == null) fcBd1 = erweitern(fcBlk, w, h, 1);
        boolean[] bd = fcBd1;
        boolean[] fill = new boolean[w * h];
        int px0 = sx, py0 = sy;
        if (bd[sy * w + sx]) {
            float best = 1e9f; boolean ok = false;
            for (int dy = -8; dy <= 8; dy++) for (int dx = -8; dx <= 8; dx++) {
                int x2 = sx + dx, y2 = sy + dy;
                if (x2 < 0 || y2 < 0 || x2 >= w || y2 >= h || bd[y2 * w + x2]) continue;
                float d = dx * dx + dy * dy;
                if (d < best) { best = d; px0 = x2; py0 = y2; ok = true; }
            }
            if (!ok) {
                // mitten in dichter Zeichnung: eine Scheibe Farbe unter die Linien legen
                float rr = 0.7f * R;
                for (int y = Math.max(0, (int) (sy - rr)); y <= Math.min(h - 1, (int) (sy + rr)); y++)
                    for (int x = Math.max(0, (int) (sx - rr)); x <= Math.min(w - 1, (int) (sx + rr)); x++)
                        if ((x - sx) * (x - sx) + (y - sy) * (y - sy) <= rr * rr) fill[y * w + x] = true;
                return fill;
            }
        }
        float R2 = R * R;
        int[] stack = new int[w * h];
        int sp0 = 0;
        stack[sp0++] = py0 * w + px0; fill[py0 * w + px0] = true;
        while (sp0 > 0) {
            int i = stack[--sp0];
            int xx = i % w, yy = i / w;
            for (int k = 0; k < 4; k++) {
                int x2 = xx + (k == 0 ? -1 : k == 1 ? 1 : 0), y2 = yy + (k == 2 ? -1 : k == 3 ? 1 : 0);
                if (x2 < 0 || y2 < 0 || x2 >= w || y2 >= h) continue;
                int j = y2 * w + x2;
                if (fill[j] || bd[j]) continue;
                if ((x2 - sx) * (x2 - sx) + (y2 - sy) * (y2 - sy) > R2) continue;
                fill[j] = true; stack[sp0++] = j;
            }
        }
        return erweitern(fill, w, h, 1);
    }

    /** Antippen: die Flaeche bis zu den dunklen Linien des Motivs fuellen. */
    private void fuellen(Teil t, float x, float y) {
        float[] q = kLokal(t, x, y);
        if (q == null) return;
        String[] grund = new String[1];
        int sx = Math.round(q[0] - 0.5f), sy = Math.round(q[1] - 0.5f);
        boolean[] fd = flaeche(t, sx, sy, grund, false);
        if (fd == null && fcBlk != null && fcAnz == t.anzeige && sx >= 0 && sy >= 0 && sx < t.anzeige.getWidth() && sy < t.anzeige.getHeight()) {
            // offene oder winzige Flaeche: nur im Umkreis (Pinselgroesse) bis zu den Linien fuellen
            float R = Math.max(10f, 1.5f * Ui.dp(kGroesse) / (t.sc * vz));
            fd = flaecheNah(t, sx, sy, R);
            if (fd != null) meldung("Kleine oder offene Fläche: gefüllt im Umkreis der Pinselgröße");
        }
        if (fd == null) { meldung(grund[0] == null ? "Hier ging das Füllen nicht." : grund[0]); return; }
        int w = t.anzeige.getWidth(), h = t.anzeige.getHeight();
        merke();
        farbeBereit(t);
        int[] fp = new int[w * h];
        t.farbe.getPixels(fp, 0, w, 0, 0, w, h);
        int col = (Math.round(255f * kDeck) << 24) | (kFarbe & 0xFFFFFF);
        for (int i = 0; i < fp.length; i++) if (fd[i]) fp[i] = col;
        t.farbe = Bitmap.createBitmap(fp, w, h, Bitmap.Config.ARGB_8888);
    }

    // ---- Radierer
    private float rlx = -1, rly = -1;

    void radierZurueck() { rueckgaengig(); }

    /** Kopie des Bildes vom gewaehlten Teil, so wie es angezeigt wird (z. B. mit ausgeblendetem Weiss). */
    Bitmap aktivAnzeige() {
        Teil t = aktiv();
        if (t == null) return null;
        if (t.farbe != null && t.farbe.getWidth() == t.anzeige.getWidth() && t.farbe.getHeight() == t.anzeige.getHeight()) {
            Bitmap o = Bitmap.createBitmap(t.anzeige.getWidth(), t.anzeige.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(o);
            c.drawBitmap(t.farbe, 0, 0, null);
            c.drawBitmap(t.anzeige, 0, 0, null);
            return o;
        }
        return t.anzeige.copy(Bitmap.Config.ARGB_8888, true);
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
        merke();
        int[] px = new int[W * H];
        neu.getPixels(px, 0, W, 0, 0, W, H);
        int x0 = W, y0 = H, x1 = -1, y1 = -1;
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            if ((px[y * W + x] >>> 24) > 24) {
                if (x < x0) x0 = x; if (x > x1) x1 = x;
                if (y < y0) y0 = y; if (y > y1) y1 = y;
            }
        }
        if (x1 < 0) { if (!stand.isEmpty()) stand.remove(stand.size() - 1); return; }
        int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
        Bitmap neuOrig = Bitmap.createBitmap(neu, x0, y0, bw, bh).copy(Bitmap.Config.ARGB_8888, true);
        float k = Math.min((float) W / bw, (float) H / bh);
        k = Math.max(1f, Math.min(8f, k));
        t.orig = neuOrig;
        t.farbe = null;
        t.sc = t.sc * k;
        t.gitterNeu();
        t.anzeige = anzeigeVon(t);
        invalidate();
    }

    private void radiere(Teil t, float x, float y, boolean neu) {
        if (t.dreid) { radiereDreid(t, x, y, neu); return; }
        Matrix inv = new Matrix();
        if (!t.matrix().invert(inv)) return;
        float[] q = {x, y};
        inv.mapPoints(q);
        float px = q[0] + t.orig.getWidth() / 2f, py = q[1] + t.orig.getHeight() / 2f;
        if (neu) {
            merke();
            t.orig = t.orig.copy(Bitmap.Config.ARGB_8888, true);   // das alte Bild bleibt fuer Rueckgaengig unveraendert
            t.anzeige = anzeigeVon(t);
            if (!t.anzeige.isMutable()) t.anzeige = t.anzeige.copy(Bitmap.Config.ARGB_8888, true);
            if (t.farbe != null) t.farbe = t.farbe.copy(Bitmap.Config.ARGB_8888, true);
            rlx = -1;
        }
        float r = Math.max(0.8f, Ui.dp(pinsel) / (t.sc * vz));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        Canvas c1 = new Canvas(t.orig);
        Canvas c2 = t.anzeige == t.orig ? null : new Canvas(t.anzeige);
        Canvas c3 = t.farbe == null ? null : new Canvas(t.farbe);
        float x0 = rlx < 0 ? px : rlx, y0 = rlx < 0 ? py : rly;
        float dist = (float) Math.hypot(px - x0, py - y0);
        int n = Math.max(1, (int) (dist / (r * 0.4f)));
        for (int i = 1; i <= n; i++) {
            float cx = x0 + (px - x0) * i / n, cy = y0 + (py - y0) * i / n;
            c1.drawCircle(cx, cy, r, p);
            if (c2 != null) c2.drawCircle(cx, cy, r, p);
            if (c3 != null) c3.drawCircle(cx, cy, r, p);
        }
        rlx = px; rly = py;
    }

    void setzen(Bitmap arm, Bitmap motiv) {
        this.arm = arm;
        this.armOrig = arm;
        this.armWinkel = 0f;
        wC = null; wFoto = false; armMarke = false;
        teile.clear();
        geloescht.clear();
        stand.clear();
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


    // ------------------------------------------------------------------ Um den Arm wickeln
    float[][] wC, wR; float[] wRef; float wF = 0f;

    boolean wickelBereit() { return wC != null && arm != null; }

    private static void fuellen(float[] a) {
        int n = a.length, erst = -1;
        for (int i = 0; i < n; i++) if (a[i] > 0) { erst = i; break; }
        if (erst < 0) return;
        for (int i = 0; i < erst; i++) a[i] = a[erst];
        for (int i = erst + 1; i < n; i++) if (a[i] <= 0) a[i] = a[i - 1];
    }

    /** L/R: je Ansicht und Bildzeile der linke/rechte Rand des Koerpers in Bildpunkten (-1 = leer). */
    void wickelDaten(int[][] L, int[][] R, int frame) {
        int k = L.length, rows = L[0].length;
        wFoto = false; wAl = 0f;
        wC = new float[k][rows]; wR = new float[k][rows]; wRef = new float[rows];
        int[] cnt = new int[rows];
        for (int f = 0; f < k; f++) for (int y = 0; y < rows; y++) {
            if (L[f][y] >= 0) {
                wC[f][y] = (L[f][y] + R[f][y]) / 2f; wR[f][y] = Math.max(1f, (R[f][y] - L[f][y]) / 2f);
                wRef[y] += wR[f][y]; cnt[y]++;
            }
        }
        for (int y = 0; y < rows; y++) if (cnt[y] > 0) wRef[y] /= cnt[y];
        for (int f = 0; f < k; f++) { fuellen(wC[f]); fuellen(wR[f]); }
        fuellen(wRef);
        wF = frame;
    }

    // Schraeger Arm: Wickeln in einem gedrehten Rahmen, in dem die Armachse senkrecht steht
    private float wAl = 0f, wPx, wPy;
    boolean wickelGeneigt() { return Math.abs(wAl) > 0.12f; }
    private float[] wFwd(float x, float y) {
        if (wAl == 0f) return new float[]{x, y};
        float cx = bildR.centerX(), cy = bildR.centerY(), dx = x - wPx, dy = y - wPy;
        float co = (float) Math.cos(wAl), si = (float) Math.sin(wAl);
        return new float[]{cx + dx * co - dy * si, cy + dx * si + dy * co};
    }
    private float[] wInv(float x, float y) {
        if (wAl == 0f) return new float[]{x, y};
        float cx = bildR.centerX(), cy = bildR.centerY(), dx = x - cx, dy = y - cy;
        float co = (float) Math.cos(wAl), si = (float) Math.sin(wAl);
        return new float[]{wPx + dx * co + dy * si, wPy - dx * si + dy * co};
    }

    private float[] wCR(float ys) {
        float sf = bildR.width() / arm.getWidth();
        int yb = Math.max(0, Math.min(wC[0].length - 1, Math.round((ys - bildR.top) / bildR.height() * arm.getHeight())));
        int n = wC.length;
        float ff = ((wF % n) + n) % n;
        int f0 = (int) Math.floor(ff) % n, f1 = (f0 + 1) % n;
        float tt = ff - (float) Math.floor(ff);
        float c = wC[f0][yb] * (1f - tt) + wC[f1][yb] * tt;
        float r = wR[f0][yb] * (1f - tt) + wR[f1][yb] * tt;
        return new float[]{bildR.left + c * sf, r * sf, Math.max(1f, wRef[yb] * sf)};
    }

    private static float norm(float a) { return (float) Math.atan2(Math.sin(a), Math.cos(a)); }

    boolean wickelUmschalten() {
        Teil t = aktiv();
        if (t == null || !wickelBereit()) return false;
        t.wickel = !t.wickel;
        if (t.wickel) {
            float[] q = wFwd(t.cx, t.cy);
            float[] cr = wCR(q[1]);
            float sn = Math.max(-1f, Math.min(1f, (q[0] - cr[0]) / cr[1]));
            t.th0 = norm((float) Math.asin(sn) - (float) Math.toRadians(30 * wF));
            t.wLast = t.cx;
        }
        invalidate();
        return t.wickel;
    }

    // ---- Umwickeln auf einem eigenen Foto: vier Punkte an die Armkanten
    boolean wFoto = false, armMarke = false;
    private Bitmap wQuelle; private int wY0, wY1;
    private final ArrayList<float[]> armPunkte = new ArrayList<>();
    private Runnable armFertig;
    private float mDx, mDy; private boolean mDown;

    void armMarkieren(Runnable fertig) { armPunkte.clear(); armMarke = true; armFertig = fertig; invalidate(); }
    void armMarkeAbbrechen() { armMarke = false; armPunkte.clear(); invalidate(); }

    private boolean markTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: mDx = e.getX(); mDy = e.getY(); mDown = true; break;
            case MotionEvent.ACTION_UP:
                if (mDown && Math.hypot(e.getX() - mDx, e.getY() - mDy) < Ui.dp(24)) {
                    armPunkte.add(new float[]{e.getX(), e.getY()});
                    if (armPunkte.size() >= 4) {
                        armMarke = false;
                        Runnable r = armFertig;
                        if (wickelFoto() && r != null) post(r);
                        armPunkte.clear();
                    }
                }
                mDown = false; break;
            case MotionEvent.ACTION_CANCEL: mDown = false; break;
        }
        invalidate();
        return true;
    }

    private void markZeichnen(Canvas c) {
        Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float z = 1f / vz;
        mp.setStrokeWidth(Ui.dp(2) * z); mp.setStyle(Paint.Style.STROKE); mp.setColor(0xFFD4AF37);
        if (armPunkte.size() >= 3) c.drawLine(armPunkte.get(0)[0], armPunkte.get(0)[1], armPunkte.get(2)[0], armPunkte.get(2)[1], mp);
        if (armPunkte.size() >= 4) c.drawLine(armPunkte.get(1)[0], armPunkte.get(1)[1], armPunkte.get(3)[0], armPunkte.get(3)[1], mp);
        mp.setStyle(Paint.Style.FILL);
        for (float[] q : armPunkte) { mp.setColor(0xFFD4AF37); c.drawCircle(q[0], q[1], Ui.dp(7) * z, mp); }
        String[] tx = {"1/4: linke Armkante OBEN antippen", "2/4: rechte Armkante OBEN antippen", "3/4: linke Armkante UNTEN antippen", "4/4: rechte Armkante UNTEN antippen"};
        String t = tx[Math.min(3, armPunkte.size())];
        mp.setTextSize(Ui.dp(15) * z); mp.setFakeBoldText(true);
        float tw = mp.measureText(t);
        float bx = Math.max(bildR.left, -vx / vz), by = Math.max(bildR.top, -vy / vz);
        mp.setColor(0xCC000000);
        c.drawRect(bx + Ui.dp(6) * z, by + Ui.dp(6) * z, bx + Ui.dp(18) * z + tw, by + Ui.dp(40) * z, mp);
        mp.setColor(0xFFD4AF37);
        c.drawText(t, bx + Ui.dp(12) * z, by + Ui.dp(29) * z, mp);
    }

    /** Sucht die Koerperkanten an beiden Enden des Motivs selbst (fuer Koerper-Vorlagen). */
    boolean armAuto(Bitmap mask, int ms, int mpad, Runnable fertig) {
        Teil t = aktiv();
        if (t == null || arm == null || bildR.width() < 1f) return false;
        final float sf = bildR.width() / arm.getWidth();
        int bgc = arm.getPixel(2, 2);
        float w = t.orig.getWidth(), h = t.orig.getHeight();
        Matrix m = t.matrix();
        float[] o = {0, 0, 1, 0, 0, -h * 0.45f, 0, h * 0.45f};
        m.mapPoints(o);
        float cx0 = o[0], cy0 = o[1];
        float ux = o[2] - o[0], uy = o[3] - o[1], ul = (float) Math.hypot(ux, uy);
        if (ul < 1e-3f) return false;
        ux /= ul; uy /= ul;
        float maxD = w * t.sc * 0.5f * (mask != null ? 2f : 1.25f);
        float[][] ende = {{o[4], o[5]}, {o[6], o[7]}};
        if (ende[0][1] > ende[1][1]) { float[] x = ende[0]; ende[0] = ende[1]; ende[1] = x; }
        int lab = 0;
        if (mask != null) {
            float[][] kand = {{cx0, cy0}, ende[0], ende[1]};
            for (float[] kd : kand) { lab = maskLabel(mask, ms, mpad, sf, kd[0], kd[1]); if (lab != 0) break; }
            if (lab == 0) return false;
        }
        ArrayList<float[]> pk = new ArrayList<>();
        for (int e = 0; e < 2; e++) {
            float sx = ende[e][0], sy = ende[e][1];
            if (mask != null) {
                // Startpunkt ggf. zur Mitte hin auf den Arm schieben
                float dx = cx0 - sx, dy = cy0 - sy, dl = (float) Math.hypot(dx, dy);
                int tries = 0;
                while (maskLabel(mask, ms, mpad, sf, sx, sy) != lab && tries < 80 && dl > 1f) { sx += dx / dl * 4f; sy += dy / dl * 4f; tries++; }
                if (maskLabel(mask, ms, mpad, sf, sx, sy) != lab) return false;
            }
            float[] r = new float[2];
            for (int sg = 0; sg < 2; sg++) {
                float dir = sg == 0 ? -1f : 1f, d;
                boolean ok = true;
                for (d = 0; d < maxD; d += 1f) {
                    float px = sx + dir * ux * d, py = sy + dir * uy * d;
                    if (mask != null) {
                        if (maskLabel(mask, ms, mpad, sf, px, py) != lab) break;
                    } else {
                        int ax = Math.round((px - bildR.left) / sf), ay = Math.round((py - bildR.top) / sf);
                        if (ax < 0 || ay < 0 || ax >= arm.getWidth() || ay >= arm.getHeight()) break;
                        int pc = arm.getPixel(ax, ay);
                        int df = Math.max(Math.abs(((pc >> 16) & 255) - ((bgc >> 16) & 255)), Math.max(Math.abs(((pc >> 8) & 255) - ((bgc >> 8) & 255)), Math.abs((pc & 255) - (bgc & 255))));
                        if (d == 0 && df < 35) { ok = false; break; }
                        if (df < 35) break;
                    }
                }
                if (!ok) return false;
                r[sg] = d;
            }
            float xa = sx - ux * r[0], ya = sy - uy * r[0], xb = sx + ux * r[1], yb = sy + uy * r[1];
            if (xb < xa) { float tx = xa, ty = ya; xa = xb; ya = yb; xb = tx; yb = ty; }
            pk.add(new float[]{xa, ya}); pk.add(new float[]{xb, yb});
        }
        // Motiv genau auf die Armmitte legen (sonst dreht es sich zu frueh um die Seite weg)
        {
            float m1x = (pk.get(0)[0] + pk.get(1)[0]) / 2f, m1y = (pk.get(0)[1] + pk.get(1)[1]) / 2f;
            float m2x = (pk.get(2)[0] + pk.get(3)[0]) / 2f, m2y = (pk.get(2)[1] + pk.get(3)[1]) / 2f;
            float ax = m2x - m1x, ay = m2y - m1y, al2 = ax * ax + ay * ay;
            if (al2 > 1f) {
                float tt = ((cx0 - m1x) * ax + (cy0 - m1y) * ay) / al2;
                t.cx = m1x + ax * tt; t.cy = m1y + ay * tt;
                t.wickel = false;
            }
        }
        armPunkte.clear();
        armPunkte.add(pk.get(0)); armPunkte.add(pk.get(1)); armPunkte.add(pk.get(2)); armPunkte.add(pk.get(3));
        armMarke = false;
        float rad = ((float) Math.hypot(pk.get(1)[0] - pk.get(0)[0], pk.get(1)[1] - pk.get(0)[1]) + (float) Math.hypot(pk.get(3)[0] - pk.get(2)[0], pk.get(3)[1] - pk.get(2)[1])) / 4f;
        boolean ok = wickelFoto();
        // Breite so, dass das Motiv bis an beide Armkanten reicht
        if (ok && rad > 1f) t.wb = Math.max(0.3f, Math.min(2.5f, 1.75f * rad / Math.max(1f, w * t.sc / 2f)));
        armPunkte.clear();
        if (ok && fertig != null) post(fertig);
        invalidate();
        return ok;
    }

    /** Welcher Arm (1 = links im Bild, 2 = rechts) liegt an dieser Stelle vorne? 0 = keiner. */
    private int maskLabel(Bitmap mask, int ms, int mpad, float sf, float x, float y) {
        int mx = Math.round(((x - bildR.left) / sf - mpad) / ms), my = Math.round(((y - bildR.top) / sf - mpad) / ms);
        if (mx < 0 || my < 0 || mx >= mask.getWidth() || my >= mask.getHeight()) return 0;
        int pc = mask.getPixel(mx, my);
        if ((pc >>> 24) < 128) return 0;
        return ((pc >> 16) & 255) > 128 ? 1 : (((pc >> 8) & 255) > 128 ? 2 : 0);
    }

    /** Aus den vier Punkten (links oben, rechts oben, links unten, rechts unten) die Armform fuers Foto bauen. */
    boolean wickelFoto() {
        if (arm == null || armPunkte.size() < 4) return false;
        float[] o1 = armPunkte.get(0), o2 = armPunkte.get(1), o3 = armPunkte.get(2), o4 = armPunkte.get(3);
        // Achse = von der Mitte oben zur Mitte unten
        float mx1 = (o1[0] + o2[0]) / 2f, my1 = (o1[1] + o2[1]) / 2f, mx2 = (o3[0] + o4[0]) / 2f, my2 = (o3[1] + o4[1]) / 2f;
        float adx = mx2 - mx1, ady = my2 - my1;
        if (ady < 0) { adx = -adx; ady = -ady; }
        wAl = 0f;
        float ang = (float) (Math.PI / 2 - Math.atan2(ady, adx));
        if (Math.abs(ang) > 0.05f) {
            wPx = (o1[0] + o2[0] + o3[0] + o4[0]) / 4f; wPy = (o1[1] + o2[1] + o3[1] + o4[1]) / 4f;
            wAl = ang;
        }
        float[] p1 = wFwd(o1[0], o1[1]), p2 = wFwd(o2[0], o2[1]), p3 = wFwd(o3[0], o3[1]), p4 = wFwd(o4[0], o4[1]);
        int rows = arm.getHeight();
        float sf = bildR.width() / arm.getWidth();
        int[][] L = new int[1][rows], R = new int[1][rows];
        for (int yb = 0; yb < rows; yb++) {
            float yv = bildR.top + (yb + 0.5f) * bildR.height() / rows;
            float dl = p3[1] - p1[1], dr = p4[1] - p2[1];
            float tl = Math.abs(dl) < 1f ? 0f : Math.max(0f, Math.min(1f, (yv - p1[1]) / dl));
            float tr = Math.abs(dr) < 1f ? 0f : Math.max(0f, Math.min(1f, (yv - p2[1]) / dr));
            float xl = p1[0] + (p3[0] - p1[0]) * tl, xr = p2[0] + (p4[0] - p2[0]) * tr;
            if (xr < xl) { float tmp = xl; xl = xr; xr = tmp; }
            int a = Math.max(1, Math.round((xl - bildR.left) / sf)), b = Math.round((xr - bildR.left) / sf);
            if (b < a + 2) b = a + 2;
            L[0][yb] = a; R[0][yb] = b;
        }
        final float alNeu = wAl;
        wickelDaten(L, R, 0);
        wAl = alNeu;
        if (!wFoto || wQuelle == null) wQuelle = arm;
        float yA = Math.min(Math.min(o1[1], o2[1]), Math.min(o3[1], o4[1])), yB = Math.max(Math.max(o1[1], o2[1]), Math.max(o3[1], o4[1]));
        wY0 = Math.max(0, Math.round((yA - bildR.top) / bildR.height() * rows));
        wY1 = Math.min(rows - 1, Math.round((yB - bildR.top) / bildR.height() * rows));
        wFoto = true;
        Teil t = aktiv();
        if (t != null && !t.wickel) wickelUmschalten();
        return true;
    }

    /** Foto vom Arm: die Haut dreht sich wie auf einem Zylinder um den Arm (Rueckseite = gespiegelte Vorderseite). */
    Bitmap fotoGedreht(float wf) {
        Bitmap q = wQuelle;
        if (q == null || wC == null) return null;
        int w = q.getWidth(), h = q.getHeight();
        int[] src = new int[w * h];
        q.getPixels(src, 0, w, 0, 0, w, h);
        int[] dst = src.clone();
        float phi = (float) Math.toRadians(30 * wf);
        int fade = Math.max(4, (wY1 - wY0) / 10);
        for (int y = Math.max(0, wY0); y <= Math.min(h - 1, wY1); y++) {
            float c = wC[0][y], r = wR[0][y];
            float vf = Math.min(1f, Math.min((y - wY0) / (float) fade, (wY1 - y) / (float) fade));
            vf = Math.max(0f, vf); vf = vf * vf * (3f - 2f * vf);
            int xa = Math.max(0, (int) Math.floor(c - r)), xb = Math.min(w - 1, (int) Math.ceil(c + r));
            for (int x = xa; x <= xb; x++) {
                float sn = (x + 0.5f - c) / r;
                if (sn < -1f || sn > 1f) continue;
                float al = norm((float) Math.asin(sn) - phi);
                float xs = c + r * (float) Math.sin(al) - 0.5f;
                int x0 = Math.max(0, Math.min(w - 2, (int) Math.floor(xs))); float tx = Math.max(0f, Math.min(1f, xs - x0));
                int p0 = src[y * w + x0], p1 = src[y * w + x0 + 1], po = src[y * w + x];
                int out = 0;
                for (int sh = 0; sh <= 16; sh += 8) {
                    float a = ((p0 >> sh) & 255) * (1 - tx) + ((p1 >> sh) & 255) * tx;
                    float b = ((po >> sh) & 255) * (1 - vf) + a * vf;
                    out |= Math.round(b) << sh;
                }
                dst[y * w + x] = 0xFF000000 | out;
            }
        }
        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888);
    }

    /** Foto-Arm auf einen Drehwinkel (in 30-Grad-Schritten) bringen: Haut und Motiv drehen zusammen. */
    void fotoDrehen(float wf) {
        if (wFoto && wQuelle != null) {
            Bitmap b = fotoGedreht(wf);
            if (b != null) { arm = b; armOrig = b; }
        }
        wF = wf; invalidate();
    }

    boolean wickelAn() { Teil t = aktiv(); return t != null && t.wickel; }

    void wickelBreite(float b) { Teil t = aktiv(); if (t != null) { t.wb = b; invalidate(); } }

    float wickelBreite() { Teil t = aktiv(); return t == null ? 1f : t.wb; }

    void wickelFrame(float f) { wF = f; invalidate(); }

    private void wickelZeichnen(Canvas c, Teil t) {
        final int n = 48;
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
        t.matrix().mapPoints(v);
        float phi = (float) Math.toRadians(30 * wF);
        int[] col = new int[(n + 1) * (n + 1)];
        float cxr = wFwd(t.cx, t.cy)[0];
        for (int q = 0; q < col.length; q++) {
            float[] fw = wFwd(v[2 * q], v[2 * q + 1]);
            float xs = fw[0], ys = fw[1];
            float[] cr = wCR(ys);
            float al = t.th0 + (xs - cxr) * t.wb / cr[2];
            float be = norm(al + phi);
            float cb = (float) Math.cos(be);
            float bec = cb > 0 ? be : (be >= 0 ? (float) Math.PI / 2f : -(float) Math.PI / 2f);
            float[] bk = wInv(cr[0] + cr[1] * (float) Math.sin(bec), ys);
            v[2 * q] = bk[0]; v[2 * q + 1] = bk[1];
            float shade = 0.55f + 0.45f * Math.max(0f, (float) Math.cos(bec));
            float alpha = Math.max(0f, Math.min(1f, cb * 6f));
            int g = Math.round(shade * 255f), a = Math.round(alpha * 255f);
            col[q] = (a << 24) | (g << 16) | (g << 8) | g;
        }
        if (t.farbe != null && t.farbe.getWidth() == t.anzeige.getWidth() && t.farbe.getHeight() == t.anzeige.getHeight()) c.drawBitmapMesh(t.farbe, n, n, v, 0, col, 0, bp);
        c.drawBitmapMesh(t.anzeige, n, n, v, 0, col, 0, bp);
    }

    /** Merkt, wohin das Motiv rund um den Koerper gehoert, und holt die sichtbare Mitte nach. */
    private void wickelSync(Teil t) {
        float[] q = wFwd(t.cx, t.cy);
        float[] cr = wCR(q[1]);
        float phi = (float) Math.toRadians(30 * wF);
        if (Math.abs(t.cx - t.wLast) > 0.01f) {
            float sn = Math.max(-1f, Math.min(1f, (q[0] - cr[0]) / cr[1]));
            t.th0 = norm((float) Math.asin(sn) - phi);
        }
        float[] bk = wInv(cr[0] + cr[1] * (float) Math.sin(norm(t.th0 + phi)), q[1]);
        t.cx = bk[0]; t.cy = bk[1];
        t.wLast = t.cx;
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
        if (t.farbe != null && t.farbe.getWidth() == t.anzeige.getWidth() && t.farbe.getHeight() == t.anzeige.getHeight()) c.drawBitmapMesh(t.farbe, n, n, v, 0, null, 0, bp);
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
        if (vz > 1f) ansichtKlemmen();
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


    // ================================================================== 3D: Tattoo fest auf dem Koerpermodell
    interface UvLader { String satz(); int frame(); Bitmap[] laden(String satz, int frame); }
    UvLader uvLader;
    private int[] uvPix, labPix; private int uvW, uvH; private String uvSatz = ""; private int uvFrame = -1;
    private final int[] uvBox = new int[24];   // je Teil (Arme, Rumpf, Beine, Kopf): minx, miny, maxx, maxy
    private float[] pU, pB, pP;                // Rumpf, Beine, Kopf: Bogenlaenge, Hoehe (nach unten), Umfang
    private static final int UV_PAD = 36;
    private static final int DECAL_SS = 4;   // Decal-Pixel je Hautkarten-Pixel und Richtung
    private static final float S_MIN = -0.05f, S_MAX = 0.80f, EINHEIT = 1800f / 2.1f;
    private static final float[] R_TAB = {0.040f, 0.045f, 0.056f, 0.054f, 0.0494f, 0.0475f, 0.0426f, 0.0386f, 0.0365f, 0.0326f, 0.033f, 0.040f};

    private static float armRadius(float s) {
        float x = Math.max(0f, Math.min(R_TAB.length - 1.001f, s / 0.05f));
        int i = (int) x; float f = x - i;
        return R_TAB[i] * (1f - f) + R_TAB[i + 1] * f;
    }

    private int uvErzwungen = -1;
    /** Fuer Video und Collage: die Hautkarte eines bestimmten Bildes (in 5-Grad-Schritten, 0 bis 71) benutzen (-1 = wie im Editor). */
    void uvErzwinge(int f) { uvErzwungen = f; invalidate(); }
    boolean hatDreid() { for (Teil t : teile) if (t.dreid) return true; return false; }

    private boolean uvPruefen() {
        if (uvLader == null) return false;
        String satz = uvLader.satz(); int fr = uvErzwungen >= 0 ? uvErzwungen : uvLader.frame() * 6;   // in 5-Grad-Schritten
        if (satz.isEmpty()) { uvPix = null; uvSatz = ""; return false; }
        if (uvPix == null || !satz.equals(uvSatz) || fr != uvFrame) {
            Bitmap[] b = uvLader.laden(satz, fr);
            if (b == null || b[0] == null || b[1] == null) { uvPix = null; return false; }
            uvW = b[0].getWidth(); uvH = b[0].getHeight();
            uvPix = new int[uvW * uvH]; labPix = new int[uvW * uvH];
            b[0].getPixels(uvPix, 0, uvW, 0, 0, uvW, uvH);
            b[1].getPixels(labPix, 0, uvW, 0, 0, uvW, uvH);
            for (int l = 0; l < 6; l++) { uvBox[l * 4] = uvW; uvBox[l * 4 + 1] = uvH; uvBox[l * 4 + 2] = -1; uvBox[l * 4 + 3] = -1; }
            if (pU == null || pU.length != uvW * uvH) { pU = new float[uvW * uvH]; pB = new float[uvW * uvH]; pP = new float[uvW * uvH]; }
            final double yaw = Math.toRadians(5.0 * fr), cy = Math.cos(yaw), sy = Math.sin(yaw);
            final float pxm = 2.1f / uvH;
            for (int y = 0; y < uvH; y++) for (int x = 0; x < uvW; x++) {
                int lb = limbVon(labPix[y * uvW + x] & 255);
                if (lb < 1) continue;
                int o = (lb - 1) * 4;
                if (x < uvBox[o]) uvBox[o] = x; if (y < uvBox[o + 1]) uvBox[o + 1] = y;
                if (x > uvBox[o + 2]) uvBox[o + 2] = x; if (y > uvBox[o + 3]) uvBox[o + 3] = y;
                if (lb >= 3) {
                    int i = y * uvW + x;
                    float yy = (uvH / 2f - (y + 0.5f)) * pxm, xs = ((x + 0.5f) - uvW / 2f) * pxm;
                    int pi = lb - 3;
                    float rf = Math.max(0f, Math.min(KoerperTab.XC[pi].length - 1.001f, (yy - KoerperTab.Y0[pi]) / KoerperTab.STEP));
                    int r0 = (int) rf; float rw = rf - r0;
                    float xc = KoerperTab.XC[pi][r0] * (1 - rw) + KoerperTab.XC[pi][r0 + 1] * rw, zc = KoerperTab.ZC[pi][r0] * (1 - rw) + KoerperTab.ZC[pi][r0 + 1] * rw;
                    float ea = KoerperTab.A[pi][r0] * (1 - rw) + KoerperTab.A[pi][r0 + 1] * rw, eb = KoerperTab.B[pi][r0] * (1 - rw) + KoerperTab.B[pi][r0 + 1] * rw;
                    double rhs = xs - xc * cy - zc * sy, R = Math.hypot(ea * cy, eb * sy), dl = Math.atan2(eb * sy, ea * cy);
                    double s1 = Math.asin(Math.max(-1.0, Math.min(1.0, rhs / R)));
                    double t1 = s1 - dl, t2 = Math.PI - s1 - dl;
                    double z1 = -(xc + ea * Math.sin(t1)) * sy + (zc + eb * Math.cos(t1)) * cy, z2 = -(xc + ea * Math.sin(t2)) * sy + (zc + eb * Math.cos(t2)) * cy;
                    double tt = z1 >= z2 ? t1 : t2;
                    tt = Math.atan2(Math.sin(tt), Math.cos(tt));
                    double at = Math.abs(tt); int n = 12; double h = at / n, sum = 0;
                    for (int k = 0; k <= n; k++) {
                        double ta = k * h, f = Math.sqrt(ea * ea * Math.cos(ta) * Math.cos(ta) + eb * eb * Math.sin(ta) * Math.sin(ta));
                        sum += (k == 0 || k == n) ? f : (k % 2 == 1 ? 4 * f : 2 * f);
                    }
                    double u = sum * h / 3.0;
                    pU[i] = (float) (tt < 0 ? -u : u); pB[i] = -yy;
                    double hh = Math.pow((ea - eb) / (ea + eb), 2);
                    pP[i] = (float) (Math.PI * (ea + eb) * (1 + 3 * hh / (10 + Math.sqrt(4 - 3 * hh))));
                }
            }
            uvSatz = satz; uvFrame = fr;
            for (Teil t : teile) t.dKey = "";
        }
        return true;
    }

    /** Teil-Nummer aus dem Wert der Teilekarte: 1 und 2 = Arme (100, 200), 3 bis 6 = Rumpf, Beine, Kopf (30 bis 60). */
    private static int limbVon(int v) {
        if (v >= 90) { int l = (v + 50) / 100; return l <= 2 ? l : 0; }
        if (v >= 25) { int l = (v + 5) / 10; return l >= 3 && l <= 6 ? l : 0; }
        return 0;
    }

    /** {Winkel oder Bogenlaenge, s oder Hoehe, Teil, Umfang} an dieser Stelle der Hautkarte, sonst null. */
    private float[] uvAt(int ux, int uy) {
        if (ux < 0 || uy < 0 || ux >= uvW || uy >= uvH) return null;
        int i = uy * uvW + ux;
        int lb = limbVon(labPix[i] & 255);
        if (lb < 1) return null;
        if (lb >= 3) return new float[]{pU[i], pB[i], lb, pP[i]};
        int p = uvPix[i];
        float c = (((p >> 16) & 255) - 127.5f) / 107f, sn = (((p >> 8) & 255) - 127.5f) / 107f;
        float s = S_MIN + ((p & 255) - 20f) / 215f * (S_MAX - S_MIN);
        return new float[]{(float) Math.atan2(sn, c), s, lb, 0f};
    }

    /** Flache Hautkoordinaten {rechts, unten, Umfang} relativ zur Klebestelle des Motivs.
     *  Das Motiv wird so aufgelegt, wie man es beim Festkleben von vorn sieht (Projektion): X = R * sin(Bogen / R).
     *  Dadurch reicht es genau so weit um den Arm, wie es vorher aussah; hinter dem Horizont ist es unsichtbar. */
    private float[] flach(float[] a, Teil t) {
        // Projektion aus der Blickrichtung beim Festkleben (dTv): das Motiv sieht dort genau so aus wie angelegt
        float x, per, rr, de;
        if ((int) a[2] <= 2) {
            rr = armRadius(a[1]); per = (float) (2 * Math.PI) * rr;
            de = wrapPi(a[0] - t.dTv);
            float dc = wrapPi(t.dTh - t.dTv);
            x = Math.abs(de) >= (float) (Math.PI / 2) ? (de < 0 ? -1e6f : 1e6f) : rr * ((float) Math.sin(de) - (float) Math.sin(dc));
        } else {
            float P = a[3];
            rr = P / (float) (2 * Math.PI); per = P;
            float d1 = a[0] - t.dTv, d2 = t.dTh - t.dTv;
            if (d1 > P / 2) d1 -= P; else if (d1 < -P / 2) d1 += P;
            if (d2 > P / 2) d2 -= P; else if (d2 < -P / 2) d2 += P;
            de = d1 / rr;
            x = Math.abs(de) >= (float) (Math.PI / 2) ? (de < 0 ? -1e6f : 1e6f) : rr * ((float) Math.sin(de) - (float) Math.sin(d2 / rr));
        }
        return new float[]{x, a[1] - t.dS, per, de};
    }

    private float wrapPeriod(float v, float r, int limb) {
        if (limb <= 2) return wrapPi(v);
        return Math.abs(v) > 0.2f ? 0f : v;   // Naht des Umfangs ueberspringen
    }

    private static float wrapPi(float v) {
        return (float) Math.atan2(Math.sin(v), Math.cos(v));
    }

    private float sfArm() { return bildR.width() / arm.getWidth(); }
    private float ux2x(float ux) { return bildR.left + (2f * ux + UV_PAD + 1f) * sfArm(); }
    private float uy2y(float uy) { return bildR.top + (2f * uy + UV_PAD + 1f) * sfArm(); }

    boolean istDreid() { Teil t = aktiv(); return t != null && t.dreid; }

    /** Klebt das gewaehlte Motiv an der aktuellen Stelle fest auf den Arm. */
    boolean aufKoerper() {
        Teil t = aktiv();
        if (t == null || arm == null || bildR.width() < 1f || armWinkel != 0f) return false;
        if (!uvPruefen()) return false;
        float sf = sfArm();
        int ux = Math.round(((t.cx - bildR.left) / sf - UV_PAD) / 2f - 0.5f), uy = Math.round(((t.cy - bildR.top) / sf - UV_PAD) / 2f - 0.5f);
        float[] a = uvAt(ux, uy);
        if (a == null) return false;
        merke();
        float[] sx0 = uvAt(ux - 4, uy), sx1 = uvAt(ux + 4, uy), sy0 = uvAt(ux, uy - 4), sy1 = uvAt(ux, uy + 4);
        float gx = (sx1 != null && sx0 != null) ? sx1[1] - sx0[1] : 0f, gy = (sy1 != null && sy0 != null) ? sy1[1] - sy0[1] : 0f;
        float gl = (float) Math.hypot(gx, gy);
        // Perspektivische Verkuerzung: zeigt der Arm zum Betrachter, ist er in echt laenger als er aussieht
        float fk = gl < 1e-6f ? 1f : Math.max(1f, Math.min(2.5f, gl / 16f * EINHEIT));
        if (gl < 1e-6f) { gx = 0f; gy = 1f; gl = 1f; }
        gx /= gl; gy /= gl;
        double rr = Math.toRadians(t.rot);
        float dx = (float) -Math.sin(rr), dy = (float) Math.cos(rr);
        t.dRot = (float) Math.atan2(gx * dy - gy * dx, gx * dx + gy * dy);
        t.dTh = a[0]; t.dS = a[1]; t.dLimb = (int) a[2];
        // Blickrichtung: Mitte des sichtbaren Koerperteils in dieser Zeile
        {
            int xl = -1, xr = -1;
            for (int xx = 0; xx < uvW; xx++) { float[] b = uvAt(xx, uy); if (b != null && (int) b[2] == t.dLimb) { if (xl < 0) xl = xx; xr = xx; } }
            float[] am = xl < 0 ? null : uvAt((xl + xr) / 2, uy);
            t.dTv = am != null ? am[0] : a[0];
        }
        t.dU = t.sc / (EINHEIT * sf) * fk; t.dFk = fk;
        dreidBacken(t);
        t.dreid = true; t.dKey = "";
        invalidate();
        return true;
    }

    /** Rechnet die glattgerechneten Motivpixel fuer den 3D-Aufkleber neu (nach dem Festkleben oder Radieren). */
    private void dreidBacken(Teil t) {
        int ow = t.anzeige.getWidth(), oh = t.anzeige.getHeight();
        int[] pa = new int[ow * oh]; t.anzeige.getPixels(pa, 0, ow, 0, 0, ow, oh);
        int[] pf = null;
        if (t.farbe != null && t.farbe.getWidth() == ow && t.farbe.getHeight() == oh) { pf = new int[ow * oh]; t.farbe.getPixels(pf, 0, ow, 0, 0, ow, oh); }
        // Das Motiv ist viel feiner als die Hautkarte: vorher glattrechnen, sonst flimmert es
        float pixE = 2f / (EINHEIT * DECAL_SS);
        int kf = Math.max(1, Math.round(pixE / t.dU));
        t.dK = kf;
        int nw = Math.max(2, ow / kf), nh = Math.max(2, oh / kf);
        t.dPix = kf > 1 ? runter(pa, ow, oh, kf, nw, nh) : pa;
        t.dFPix = pf == null ? null : (kf > 1 ? runter(pf, ow, oh, kf, nw, nh) : pf);
        t.dw = kf > 1 ? nw : ow; t.dh = kf > 1 ? nh : oh;
        t.dKey = "";
    }

    /** Radiert ein festgeklebtes Motiv dort, wo der Finger auf dem Koerper ist. */
    private void radiereDreid(Teil t, float x, float y, boolean neu) {
        if (arm == null || !uvPruefen()) return;
        if (neu) {
            merke();
            t.orig = t.orig.copy(Bitmap.Config.ARGB_8888, true);
            t.anzeige = anzeigeVon(t);
            if (!t.anzeige.isMutable()) t.anzeige = t.anzeige.copy(Bitmap.Config.ARGB_8888, true);
            if (t.farbe != null) t.farbe = t.farbe.copy(Bitmap.Config.ARGB_8888, true);
            rlx = -1;
        }
        float sf = sfArm();
        int ux = Math.round(((x - bildR.left) / sf - UV_PAD) / 2f - 0.5f), uy = Math.round(((y - bildR.top) / sf - UV_PAD) / 2f - 0.5f);
        float[] a = uvAt(ux, uy);
        if (a == null || (int) a[2] != t.dLimb) { rlx = -1; return; }
        float[] fl = flach(a, t);
        if (Math.abs(fl[0]) > 1e5f) { rlx = -1; return; }
        float aa = fl[0], bb = fl[1];
        float co = (float) Math.cos(t.dRot), si = (float) Math.sin(t.dRot);
        float X = aa * co + bb * si, Y = -aa * si + bb * co;
        float px = X / t.dU + t.anzeige.getWidth() / 2f, py = Y / t.dU + t.anzeige.getHeight() / 2f;
        float r = Math.max(0.8f, Ui.dp(pinsel) / (t.dU * EINHEIT * sf * vz));
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        Canvas c1 = new Canvas(t.orig);
        Canvas c2 = t.anzeige == t.orig ? null : new Canvas(t.anzeige);
        Canvas c3 = t.farbe == null ? null : new Canvas(t.farbe);
        float x0 = rlx < 0 ? px : rlx, y0 = rlx < 0 ? py : rly;
        float dist = (float) Math.hypot(px - x0, py - y0);
        int n = dist > r * 6 ? 1 : Math.max(1, (int) (dist / (r * 0.4f)));
        if (dist > r * 6) { x0 = px; y0 = py; }
        for (int i = 1; i <= n; i++) {
            float cx = x0 + (px - x0) * i / n, cy = y0 + (py - y0) * i / n;
            c1.drawCircle(cx, cy, r, p);
            if (c2 != null) c2.drawCircle(cx, cy, r, p);
            if (c3 != null) c3.drawCircle(cx, cy, r, p);
        }
        rlx = px; rly = py;
        dreidBacken(t);
    }

    /** Loest das Motiv wieder vom Koerper (an der sichtbaren Stelle), damit man es verschieben kann. */
    boolean dreidLoesen() {
        Teil t = aktiv();
        if (t == null || !t.dreid) return false;
        if (!uvPruefen()) return false;
        int o = (t.dLimb - 1) * 4;
        float best = 1e9f; int bx = -1, by = -1;
        for (int y = Math.max(0, uvBox[o + 1]); y <= uvBox[o + 3]; y += 2) for (int x = Math.max(0, uvBox[o]); x <= uvBox[o + 2]; x += 2) {
            float[] a = uvAt(x, y);
            if (a == null || (int) a[2] != t.dLimb) continue;
            float[] fl = flach(a, t);
            float d = fl[0] * fl[0] + fl[1] * fl[1];
            if (d < best) { best = d; bx = x; by = y; }
        }
        if (bx < 0 || best > 0.0009f) return false;
        merke();
        float[] sx0 = uvAt(bx - 4, by), sx1 = uvAt(bx + 4, by), sy0 = uvAt(bx, by - 4), sy1 = uvAt(bx, by + 4);
        float gx = (sx1 != null && sx0 != null) ? sx1[1] - sx0[1] : 0f, gy = (sy1 != null && sy0 != null) ? sy1[1] - sy0[1] : 0f;
        float gl = (float) Math.hypot(gx, gy);
        if (gl < 1e-6f) { gx = 0f; gy = 1f; gl = 1f; }
        gx /= gl; gy /= gl;
        double ph = t.dRot;
        float vx = (float) (gx * Math.cos(ph) - gy * Math.sin(ph)), vy = (float) (gx * Math.sin(ph) + gy * Math.cos(ph));
        t.rot = (float) Math.toDegrees(Math.atan2(-vx, vy));
        t.cx = ux2x(bx); t.cy = uy2y(by);
        t.sc = t.dU / t.dFk * EINHEIT * sfArm();
        t.dreid = false; t.dPix = null; t.dFPix = null; t.dBmp = null;
        invalidate();
        return true;
    }

    private void dreidZeichnen(Canvas c, Teil t) {
        if (arm == null || !uvPruefen() || t.dPix == null) return;
        float sf = sfArm();
        String key = uvSatz + uvFrame + "|" + t.dLimb + "|" + t.dTh + "|" + t.dS + "|" + t.dRot + "|" + t.dU + "|" + t.dK;
        if (t.dBmp == null || !key.equals(t.dKey)) {
            int o = (t.dLimb - 1) * 4;
            int bx0 = uvBox[o], by0 = uvBox[o + 1], bx1 = uvBox[o + 2], by1 = uvBox[o + 3];
            if (bx1 < bx0 || by1 < by0) return;
            float co = (float) Math.cos(t.dRot), si = (float) Math.sin(t.dRot);
            // Nur der Bereich, den das Motiv wirklich bedeckt
            int x0 = bx1 + 1, y0 = by1 + 1, x1 = bx0 - 1, y1 = by0 - 1;
            float mg = 3f * t.dK;
            for (int yy = by0; yy <= by1; yy++) for (int xx = bx0; xx <= bx1; xx++) {
                float[] a = uvAt(xx, yy);
                if (a == null || (int) a[2] != t.dLimb) continue;
                float[] fl = flach(a, t);
                float uu = (fl[0] * co + fl[1] * si) / (t.dU * t.dK) + t.dw / 2f, vv = (-fl[0] * si + fl[1] * co) / (t.dU * t.dK) + t.dh / 2f;
                if (uu < -mg || vv < -mg || uu > t.dw + mg || vv > t.dh + mg) continue;
                if (xx < x0) x0 = xx; if (xx > x1) x1 = xx; if (yy < y0) y0 = yy; if (yy > y1) y1 = yy;
            }
            if (x1 < x0 || y1 < y0) { t.dBmp = null; t.dKey = key; t.dW2 = 0; return; }
            x0 = Math.max(bx0, x0 - 1); y0 = Math.max(by0, y0 - 1); x1 = Math.min(bx1, x1 + 1); y1 = Math.min(by1, y1 + 1);
            int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
            int ow2 = bw * DECAL_SS, oh2 = bh * DECAL_SS;   // volle Aufloesung des Koerperbildes
            int[] out = new int[ow2 * oh2];
            int aw = arm.getWidth(), ah = arm.getHeight();
            for (int j = 0; j < oh2; j++) for (int i = 0; i < ow2; i++) {
                float fx = x0 + (i + 0.5f) / DECAL_SS - 0.5f, fy = y0 + (j + 0.5f) / DECAL_SS - 0.5f;
                int ix = (int) Math.floor(fx), iy = (int) Math.floor(fy);
                float wx = fx - ix, wy = fy - iy;
                float sAa = 0, sBb = 0, sw = 0, gmax = 0, mn = 1e9f, mx = -1e9f, per = 1e9f;
                float[] ca = new float[4], cr = new float[4]; boolean[] cn = new boolean[4];
                for (int q = 0; q < 4; q++) {
                    int qx = ix + (q & 1), qy = iy + (q >> 1);
                    float[] a = uvAt(qx, qy);
                    if (a == null || (int) a[2] != t.dLimb) continue;
                    float[] fl = flach(a, t);
                    float w = ((q & 1) == 1 ? wx : 1 - wx) * ((q >> 1) == 1 ? wy : 1 - wy);
                    sAa += w * fl[0]; sBb += w * fl[1]; sw += w; ca[q] = a[0]; cr[q] = (int) a[2] <= 2 ? armRadius(a[1]) : 1f; cn[q] = true;
                    mn = Math.min(mn, fl[0]); mx = Math.max(mx, fl[0]); per = Math.min(per, fl[2]);
                }
                if (sw < 0.45f || (mx - mn > per * 0.5f || mx > 1e5f || mn < -1e5f)) continue;
                float aa = sAa / sw, bb = sBb / sw;
                float X = aa * co + bb * si, Y = -aa * si + bb * co;
                float u = X / (t.dU * t.dK) + t.dw / 2f - 0.5f, v = Y / (t.dU * t.dK) + t.dh / 2f - 0.5f;
                if (u < 0 || v < 0 || u >= t.dw - 1 || v >= t.dh - 1) continue;
                int iu = (int) u, iv = (int) v; float fu = u - iu, fv = v - iv;
                int col = misch(t.dPix, t.dw, iu, iv, fu, fv);
                if (t.dFPix != null) {
                    int cf = misch(t.dFPix, t.dw, iu, iv, fu, fv);
                    col = ueber(col, cf);
                }
                int al = col >>> 24;
                if (al == 0) continue;
                // Zum Horizont hin weich ausblenden: je schraeger man auf die Haut schaut, desto groesser die Winkelaenderung pro Pixel
                float sm = 1f;
                if (cn[0] && cn[1] && cn[2]) {
                    float d1 = Math.abs(wrapPeriod(ca[1] - ca[0], cr[0], t.dLimb)), d2 = Math.abs(wrapPeriod(ca[2] - ca[0], cr[0], t.dLimb));
                    float dd = Math.max(d1, d2) * cr[0];
                    float cs = dd < 1e-9f ? 1f : Math.min(1f, (2.1f / 900f) / dd);
                    sm = Math.max(0f, Math.min(1f, (cs - 0.12f) / 0.35f));
                    sm = sm * sm * (3f - 2f * sm);
                }
                al = Math.round(al * sm);
                if (al == 0) continue;
                int ax = Math.max(0, Math.min(aw - 1, Math.round(2 * fx + UV_PAD + 1))), ay = Math.max(0, Math.min(ah - 1, Math.round(2 * fy + UV_PAD + 1)));
                int bp0 = arm.getPixel(ax, ay);
                // Tinte auf Haut: Farbe mit Hautton multiplizieren (Weiss zeigt die Haut)
                int r = ((col >> 16) & 255) * ((bp0 >> 16) & 255) / 255, g = ((col >> 8) & 255) * ((bp0 >> 8) & 255) / 255, b = (col & 255) * (bp0 & 255) / 255;
                out[j * ow2 + i] = (al << 24) | (r << 16) | (g << 8) | b;
            }
            if (t.dBmp == null || t.dBmp.getWidth() != ow2 || t.dBmp.getHeight() != oh2) t.dBmp = Bitmap.createBitmap(ow2, oh2, Bitmap.Config.ARGB_8888);
            t.dBmp.setPixels(out, 0, ow2, 0, 0, ow2, oh2);
            t.dX0 = x0; t.dY0 = y0; t.dW2 = bw; t.dH2 = bh; t.dKey = key;
        }
        RectF d = new RectF(ux2x(t.dX0) - sf, uy2y(t.dY0) - sf, ux2x(t.dX0 + t.dW2) - sf, uy2y(t.dY0 + t.dH2) - sf);
        c.drawBitmap(t.dBmp, null, d, bp);
    }

    /** Kleinrechnen mit Mittelwert (alpha-gewichtet), k x k Bloecke werden zu einem Pixel. */
    private static int[] runter(int[] src, int w, int h, int k, int nw, int nh) {
        int[] out = new int[nw * nh];
        for (int y = 0; y < nh; y++) for (int x = 0; x < nw; x++) {
            long sa = 0, sr = 0, sg = 0, sb = 0; int n = 0;
            for (int yy = y * k; yy < Math.min(h, y * k + k); yy++) for (int xx = x * k; xx < Math.min(w, x * k + k); xx++) {
                int c = src[yy * w + xx]; int a = c >>> 24;
                sa += a; sr += ((c >> 16) & 255) * a; sg += ((c >> 8) & 255) * a; sb += (c & 255) * a; n++;
            }
            if (n == 0 || sa == 0) continue;
            int a = (int) (sa / n);
            int r = (int) (sr / sa), g = (int) (sg / sa), b = (int) (sb / sa);
            out[y * nw + x] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        return out;
    }

    /** Bilinear gemischter Farbwert (nicht vormultipliziert genug fuer Rand, reicht hier). */
    private static int misch(int[] p, int w, int x, int y, float fx, float fy) {
        int c00 = p[y * w + x], c10 = p[y * w + x + 1], c01 = p[(y + 1) * w + x], c11 = p[(y + 1) * w + x + 1];
        int out = 0;
        for (int sh = 0; sh <= 24; sh += 8) {
            float v = (((c00 >>> sh) & 255) * (1 - fx) + ((c10 >>> sh) & 255) * fx) * (1 - fy) + (((c01 >>> sh) & 255) * (1 - fx) + ((c11 >>> sh) & 255) * fx) * fy;
            out |= (Math.min(255, Math.round(v)) & 255) << sh;
        }
        return out;
    }

    /** Farbe o ueber u (einfaches Aufeinanderlegen). */
    private static int ueber(int u, int o) {
        int ao = o >>> 24;
        if (ao == 0) return u;
        int au = u >>> 24;
        float fo = ao / 255f, fu = au / 255f * (1f - fo), sum = fo + fu;
        if (sum <= 0f) return 0;
        int r = Math.round((((o >> 16) & 255) * fo + ((u >> 16) & 255) * fu) / sum), g = Math.round((((o >> 8) & 255) * fo + ((u >> 8) & 255) * fu) / sum), b = Math.round(((o & 255) * fo + (u & 255) * fu) / sum);
        return (Math.round(sum * 255f) << 24) | (r << 16) | (g << 8) | b;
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
            if (t.dreid) { dreidZeichnen(c, t); continue; }
            boolean wk = t.wickel && wickelBereit();
            if (wk) { wickelSync(t); wickelZeichnen(c, t); }
            c.save();
            c.translate(t.cx, t.cy); c.rotate(t.rot); c.scale(t.sc, t.sc);
            if (!wk) netzZeichnen(c, t);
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
            float[] bb = gitterRahmen(t.gitter);
            float f = t.sc * ansicht;
            c.save();
            c.translate(t.cx, t.cy); c.rotate(t.rot); c.scale(t.sc, t.sc);
            rand.setStrokeWidth(Ui.dp(2f) / (t.sc * ansicht));
            rand.setPathEffect(null);
            rand.setColor(0xFFF5C84C);
            if (dehnenModus) {
                c.drawRect(bb[0], bb[1], bb[2], bb[3], rand);
                for (int hx = -1; hx <= 1; hx++) for (int hy = -1; hy <= 1; hy++) {
                    if (hx == 0 && hy == 0) continue;
                    float px = hx < 0 ? bb[0] : hx > 0 ? bb[2] : (bb[0] + bb[2]) / 2f, py = hy < 0 ? bb[1] : hy > 0 ? bb[3] : (bb[1] + bb[3]) / 2f;
                    c.drawCircle(px, py, Ui.dp(8) / f, fuell);
                    c.drawCircle(px, py, Ui.dp(6) / f, punkt);
                }
            } else if (ziehe >= 0 && bb0 != null) {
                float rad = Math.max(Ui.dp(pinsel * 4f) / t.sc, 1.5f * Math.max(bb0[2] - bb0[0], bb0[3] - bb0[1]) / (G - 1f));
                rand.setAlpha(150);
                c.drawCircle(sx0, sy0, rad, rand);
                rand.setAlpha(255);
            }
            rand.setColor(0xFFFFFFFF);
            rand.setPathEffect(new DashPathEffect(new float[]{Ui.dp(8), Ui.dp(6)}, 0));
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
        if (griffe && armMarke) markZeichnen(c);
        if (griffe && schneiden && schnitt != null && schnitt.size() > 1) {
            Path p = new Path();
            p.moveTo(schnitt.get(0)[0], schnitt.get(0)[1]);
            for (int i = 1; i < schnitt.size(); i++) p.lineTo(schnitt.get(i)[0], schnitt.get(i)[1]);
            c.drawPath(p, lasso);
        }
    }

    /** Wird (auf dem UI-Thread) gerufen, wenn sich Teile, Auswahl oder Bilder der Teile geaendert haben. */
    Runnable teileCb;
    private int teileSig = -1;
    int teileZahl() { return teile.size(); }
    int auswahl() { return sel; }
    void waehle(int i) { if (i >= 0 && i < teile.size()) { sel = i; invalidate(); } }
    Bitmap teilThumb(int i) {
        if (i < 0 || i >= teile.size()) return null;
        Bitmap b = teile.get(i).anzeige;
        float f = 120f / Math.max(b.getWidth(), b.getHeight());
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * f)), Math.max(1, Math.round(b.getHeight() * f)), true);
    }

    @Override protected void onDraw(Canvas c) {
        int sig = teile.size() * 31 + sel;
        for (Teil t : teile) sig = sig * 31 + System.identityHashCode(t.anzeige);
        if (sig != teileSig) { teileSig = sig; if (teileCb != null) post(teileCb); }
        c.drawColor(0xFF120F0F);
        ansicht = (verformen && !skizzieren) ? 0.8f : 1f;
        c.save();
        c.scale(ansicht, ansicht, getWidth() / 2f, getHeight() / 2f);
        c.translate(vx, vy);
        c.scale(vz, vz);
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
        if (t.verzerrt) { meld("ERST AUSSCHNEIDEN, DANN DEHNEN ODER ZIEHEN"); return; }
        merke();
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

    private static Bitmap gespiegelt(Bitmap b) {
        Matrix m = new Matrix();
        m.setScale(-1f, 1f);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    private static float[] gitterGespiegelt(float[] g) {
        float[] n = new float[g.length];
        for (int iy = 0; iy < G; iy++) for (int ix = 0; ix < G; ix++) {
            int a = (iy * G + ix) * 2, b = (iy * G + (G - 1 - ix)) * 2;
            n[a] = -g[b]; n[a + 1] = g[b + 1];
        }
        return n;
    }

    /** Gewaehltes Teil links/rechts umdrehen. */
    boolean spiegeln() {
        Teil t = aktiv();
        if (t == null) return false;
        merke();
        t.orig = gespiegelt(t.orig);
        if (t.farbe != null) t.farbe = gespiegelt(t.farbe);
        t.anzeige = anzeigeVon(t);
        float[] n = gitterGespiegelt(t.gitter);
        System.arraycopy(n, 0, t.gitter, 0, n.length);
        invalidate();
        return true;
    }

    /** Gespiegelte Kopie des gewaehlten Teils direkt daneben (Symmetrie, z. B. fuer Fluegel oder Ornamente). */
    boolean symmetrie() {
        Teil t = aktiv();
        if (t == null) return false;
        merke();
        Teil k = new Teil();
        k.orig = gespiegelt(t.orig);
        k.sw = t.sw;
        k.anzeige = anzeigeVon(k);
        float[] n = gitterGespiegelt(t.gitter);
        System.arraycopy(n, 0, k.gitter, 0, n.length);
        k.verzerrt = t.verzerrt;
        k.sc = t.sc;
        k.rot = -t.rot;
        double r = Math.toRadians(t.rot);
        float halb = (float) (t.orig.getWidth() * t.sc / 2f * Math.abs(Math.cos(r)) + t.orig.getHeight() * t.sc / 2f * Math.abs(Math.sin(r)));
        float achse = t.cx + halb;
        k.cx = 2 * achse - t.cx; k.cy = t.cy;
        teile.add(k);
        sel = teile.size() - 1;
        invalidate();
        return true;
    }

    /** Weiteres Motiv als eigenes Teil in die Mitte des Fotos legen. */
    void teilHinzu(Bitmap b) {
        merke();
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
        merke();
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
    private boolean kZoom = false, rPend = false;
    private float rx0, ry0;

    @Override public boolean onTouchEvent(MotionEvent ev) {
        if ((kolorieren || radieren) && !markieren && !ansichtModus) {
            if (ev.getPointerCount() >= 2) { kZoom = true; kDown = false; kPend = false; kLx = -1; rlx = -1; rPend = false; }
            if (kZoom) {
                MotionEvent z = MotionEvent.obtain(ev);
                int act = ev.getActionMasked();
                try { return ansichtTouch(z); } finally { z.recycle(); if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) kZoom = false; }
            }
        }
        MotionEvent e = MotionEvent.obtain(ev);
        float a = (verformen && !skizzieren) ? 0.8f : 1f;
        if (ansichtModus) {
            Matrix m0 = new Matrix();
            m0.setScale(1f / a, 1f / a, getWidth() / 2f, getHeight() / 2f);
            e.transform(m0);
            try { return ansichtTouch(e); } finally { e.recycle(); }
        }
        Matrix m = new Matrix();
        m.postScale(vz, vz);
        m.postTranslate(vx, vy);
        m.postScale(a, a, getWidth() / 2f, getHeight() / 2f);
        Matrix inv = new Matrix();
        if (m.invert(inv)) e.transform(inv);
        try { return verarbeite(e); } finally { e.recycle(); }
    }

    private boolean ansichtTouch(MotionEvent e) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        int n = e.getPointerCount();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                vlx = e.getX(); vly = e.getY(); vld = 0; break;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (n == 2) { vld = abstand(e); vlx = (e.getX(0) + e.getX(1)) / 2f; vly = (e.getY(0) + e.getY(1)) / 2f; }
                break;
            case MotionEvent.ACTION_MOVE:
                if (n >= 2) {
                    float d = abstand(e);
                    float fx = (e.getX(0) + e.getX(1)) / 2f, fy = (e.getY(0) + e.getY(1)) / 2f;
                    if (vld > 0) {
                        float nz = Math.max(1f, Math.min(8f, vz * d / vld));
                        float k = nz / vz;
                        vx = fx - (vlx - vx) * k;
                        vy = fy - (vly - vy) * k;
                        vz = nz;
                    }
                    vld = d; vlx = fx; vly = fy;
                } else if (vz > 1f) {
                    vx += e.getX() - vlx; vy += e.getY() - vly; vlx = e.getX(); vly = e.getY();
                }
                ansichtKlemmen();
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (n == 2) { int rest = e.getActionIndex() == 0 ? 1 : 0; vlx = e.getX(rest); vly = e.getY(rest); vld = 0; }
                break;
            default: break;
        }
        invalidate();
        return true;
    }

    private boolean verarbeite(MotionEvent e) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        if (armMarke) return markTouch(e);
        { Teil ta = aktiv(); if (ta != null && ta.dreid && !kolorieren && !radieren) return true; }
        if (kolorieren && !markieren) return kTouch(e);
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
                    merke();
                    aktuell = new Strich(); aktuell.farbe = stiftFarbe; aktuell.breite = Ui.dp(stiftBreite);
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
            int ma = e.getActionMasked();
            if (e.getPointerCount() >= 2) { mtap = false; return true; }
            if (ma == MotionEvent.ACTION_DOWN) { mtap = true; mx = e.getX(); my = e.getY(); }
            else if (ma == MotionEvent.ACTION_MOVE) { if (Math.hypot(e.getX() - mx, e.getY() - my) > Ui.dp(14)) mtap = false; }
            else if (ma == MotionEvent.ACTION_UP && mtap) { mtap = false; samTipp(t0, e.getX(), e.getY()); }
            return true;
        }
        if (radieren) {
            Teil t0 = aktiv();
            if (t0 == null) return false;
            if (e.getPointerCount() >= 2) { rlx = -1; return true; }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: rPend = true; rx0 = e.getX(); ry0 = e.getY(); rlx = -1; break;
                case MotionEvent.ACTION_MOVE:
                    if (rPend && Math.hypot(e.getX() - rx0, e.getY() - ry0) > Ui.dp(6)) {
                        rPend = false; radiere(t0, rx0, ry0, true); radiere(t0, e.getX(), e.getY(), false);
                    } else if (!rPend) radiere(t0, e.getX(), e.getY(), false);
                    break;
                case MotionEvent.ACTION_UP:
                    if (rPend) radiere(t0, rx0, ry0, true);
                    rPend = false; rlx = -1; break;
                default: rlx = -1; rPend = false;
            }
            invalidate();
            return true;
        }
        Teil t = aktiv();
        if (t == null) return false;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lx = e.getX(); ly = e.getY(); ld = 0; ziehe = -1; merkenOffen = true;
                if (verformen) {
                    Matrix m = t.matrix();
                    Matrix inv0 = new Matrix();
                    if (m.invert(inv0)) {
                        float[] q0 = {lx, ly};
                        inv0.mapPoints(q0);
                        float[] bb = gitterRahmen(t.gitter);
                        if (dehnenModus) {
                            float best = Ui.dp(56) * Ui.dp(56);
                            for (int hx = -1; hx <= 1; hx++) for (int hy = -1; hy <= 1; hy++) {
                                if (hx == 0 && hy == 0) continue;
                                float[] q = {hx < 0 ? bb[0] : hx > 0 ? bb[2] : (bb[0] + bb[2]) / 2f, hy < 0 ? bb[1] : hy > 0 ? bb[3] : (bb[1] + bb[3]) / 2f};
                                m.mapPoints(q);
                                float dd = (q[0] - lx) * (q[0] - lx) + (q[1] - ly) * (q[1] - ly);
                                if (dd < best) { best = dd; dhx = hx; dhy = hy; ziehe = 0; }
                            }
                        } else if (q0[0] >= bb[0] && q0[0] <= bb[2] && q0[1] >= bb[1] && q0[1] <= bb[3]) ziehe = 0;
                        if (ziehe >= 0) { g0 = t.gitter.clone(); sx0 = q0[0]; sy0 = q0[1]; bb0 = bb; }
                    }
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
                    lazyMerke();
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
                    lazyMerke();
                    Matrix inv = new Matrix();
                    if (t.matrix().invert(inv)) {
                        float[] q = {e.getX(), e.getY()};
                        inv.mapPoints(q);
                        float dx = q[0] - sx0, dy = q[1] - sy0;
                        if (dehnenModus) {
                            // Rand oder Ecke ziehen: das Teil wird in dieser Richtung gedehnt, die Gegenseite bleibt stehen
                            float w0 = Math.max(1f, bb0[2] - bb0[0]), h0 = Math.max(1f, bb0[3] - bb0[1]);
                            float kx = dhx == 0 ? 1f : Math.max(0.1f, Math.min(8f, (dhx > 0 ? w0 + dx : w0 - dx) / w0));
                            float ky = dhy == 0 ? 1f : Math.max(0.1f, Math.min(8f, (dhy > 0 ? h0 + dy : h0 - dy) / h0));
                            float ax = dhx > 0 ? bb0[0] : bb0[2], ay = dhy > 0 ? bb0[1] : bb0[3];
                            for (int k = 0; k < G * G; k++) {
                                t.gitter[k * 2] = dhx == 0 ? g0[k * 2] : ax + (g0[k * 2] - ax) * kx;
                                t.gitter[k * 2 + 1] = dhy == 0 ? g0[k * 2 + 1] : ay + (g0[k * 2 + 1] - ay) * ky;
                            }
                        } else {
                            // Ziehen: nur die Stelle unter dem Finger folgt, weiche Kante, weiter weg bleibt alles stehen
                            float rad = Math.max(Ui.dp(pinsel * 4f) / t.sc, 1.5f * Math.max(bb0[2] - bb0[0], bb0[3] - bb0[1]) / (G - 1f));
                            for (int k = 0; k < G * G; k++) {
                                float ex = g0[k * 2] - sx0, ey = g0[k * 2 + 1] - sy0;
                                float r2 = (ex * ex + ey * ey) / (rad * rad);
                                float wgt = r2 >= 1f ? 0f : (1f - r2) * (1f - r2);
                                t.gitter[k * 2] = g0[k * 2] + dx * wgt;
                                t.gitter[k * 2 + 1] = g0[k * 2 + 1] + dy * wgt;
                            }
                        }
                        t.verzerrt = true;
                    }
                } else {
                    lazyMerke();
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
