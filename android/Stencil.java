package de.schroeter.stichtag;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.PrintManager;
import android.print.pdf.PrintedPdfDocument;

import java.io.FileOutputStream;

/** Umriss-Zeichnung: nur schwarze Linien auf Weiß, zum Ausdrucken. */
public class Stencil {

    /**
     * Linienzeichnung aus einem Bild.
     * detail 0..100: wie viele feine Linien, rausch 0..100: wie stark Haut, Körnung und Flecken geglättet werden,
     * dick 1..6: Linienstärke. Ergebnis: schwarz auf weiß, auf den Inhalt zugeschnitten.
     */
    static Bitmap umriss(Bitmap quelle, int detail, int dick, int rausch) {
        int max = 1600;
        float s = Math.min(1f, max / (float) Math.max(quelle.getWidth(), quelle.getHeight()));
        int w = Math.max(8, Math.round(quelle.getWidth() * s)), h = Math.max(8, Math.round(quelle.getHeight() * s));
        Bitmap kl = Bitmap.createScaledBitmap(quelle, w, h, true);
        int[] px = new int[w * h];
        kl.getPixels(px, 0, w, 0, 0, w, h);
        float[] g = new float[w * h];
        float[] a = new float[w * h];
        int durchsichtig = 0;
        for (int i = 0; i < px.length; i++) {
            int p = px[i];
            float al = Color.alpha(p) / 255f;
            if (al < 0.98f) durchsichtig++;
            float gr = 0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p);
            g[i] = gr * al + 255f * (1 - al);
            a[i] = al * 255f;
        }
        float f = Math.max(0.7f, Math.max(w, h) / 1400f);
        float eff = 45f + 0.6f * detail;                       // Regler 0..100 -> 45..105
        float s1 = (0.8f + rausch / 100f * 1.8f) * f;           // Glättung gegen Körnung
        float s2 = (3f + (100f - eff) * 0.10f) * f;             // Größe der Umgebung
        float thr = 7f + (100f - eff) * 0.30f;                  // Mindest-Kontrast
        float[] g1 = gauss(g, w, h, s1);
        float[] loc = gauss(g1, w, h, s2);
        boolean[] schwach = new boolean[w * h];
        boolean[] stark = new boolean[w * h];
        for (int i = 0; i < g1.length; i++) {
            float d = loc[i] - g1[i];                           // > 0: dunkler als die Umgebung
            schwach[i] = d > thr * 0.6f || d < -thr * 1.8f;
            stark[i] = d > thr * 1.35f || d < -thr * 3.2f;
        }
        // Rand des Motivs (bei durchsichtigem Hintergrund) immer als Linie
        if (durchsichtig > w * h / 100) {
            for (int y = 1; y < h - 1; y++) for (int x = 1; x < w - 1; x++) {
                int i = y * w + x;
                float ax = a[i + 1] - a[i - 1], ay = a[i + w] - a[i - w];
                if (ax * ax + ay * ay > 100f * 100f) { schwach[i] = true; stark[i] = true; }
            }
        }
        // Hysterese: schwache Linienstücke bleiben nur, wenn sie an starke grenzen (ergibt durchgehende Linien)
        boolean[] kante = new boolean[w * h];
        int[] stapel = new int[w * h];
        for (int sIdx = 0; sIdx < stark.length; sIdx++) {
            if (!stark[sIdx] || kante[sIdx] || !schwach[sIdx]) continue;
            int sp = 0;
            stapel[sp++] = sIdx; kante[sIdx] = true;
            while (sp > 0) {
                int i = stapel[--sp];
                int x = i % w, y = i / w;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, ny = y + dy;
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int j = ny * w + nx;
                    if (schwach[j] && !kante[j]) { kante[j] = true; stapel[sp++] = j; }
                }
            }
        }
        int mn = Math.max(6, Math.round(w * (float) h / 90000f * (1f + rausch / 40f)));
        kante = flecken(kante, w, h, mn);
        int r = Math.round((dick - 1) * 0.7f * f);
        boolean[] d2 = r > 0 ? dilatieren(kante, w, h, r) : kante;
        int minX = w, minY = h, maxX = -1, maxY = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if (d2[y * w + x]) {
            if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y;
        }
        if (maxX < 0) { Bitmap leer = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888); leer.eraseColor(Color.WHITE); return leer; }
        int rand = 8;
        int ox = Math.max(0, minX - rand), oy = Math.max(0, minY - rand);
        int bw = Math.min(w, maxX + rand + 1) - ox, bh = Math.min(h, maxY + rand + 1) - oy;
        // weiche Kanten (Anti-Aliasing) für saubere Linien im Druck
        float[] m = new float[bw * bh];
        for (int y = 0; y < bh; y++) for (int x = 0; x < bw; x++) m[y * bw + x] = d2[(y + oy) * w + x + ox] ? 1f : 0f;
        m = boxen(m, bw, bh, 1);
        int[] out = new int[bw * bh];
        for (int i = 0; i < out.length; i++) {
            int v = 255 - Math.round(255f * Math.min(1f, m[i] * 1.7f));
            out[i] = Color.rgb(v, v, v);
        }
        Bitmap res = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
        res.setPixels(out, 0, bw, 0, 0, bw, bh);
        return res;
    }

    /** Annäherung an einen Gauß-Weichzeichner mit drei Kastenfiltern. */
    static float[] gauss(float[] src, int w, int h, float sigma) {
        int r = Math.max(1, Math.round(((float) Math.sqrt(4 * sigma * sigma + 1) - 1) / 2f));
        float[] a = src;
        for (int i = 0; i < 3; i++) a = boxen(a, w, h, r);
        return a;
    }

    /** Kastenfilter (Radius r, Rand wird verlängert), waagerecht und senkrecht. */
    static float[] boxen(float[] src, int w, int h, int r) {
        float[] t = new float[src.length], o = new float[src.length];
        float inv = 1f / (2 * r + 1);
        for (int y = 0; y < h; y++) {
            int row = y * w;
            float sum = 0;
            for (int k = -r; k <= r; k++) sum += src[row + Math.min(w - 1, Math.max(0, k))];
            for (int x = 0; x < w; x++) {
                t[row + x] = sum * inv;
                sum += src[row + Math.min(w - 1, x + r + 1)] - src[row + Math.max(0, x - r)];
            }
        }
        for (int x = 0; x < w; x++) {
            float sum = 0;
            for (int k = -r; k <= r; k++) sum += t[Math.min(h - 1, Math.max(0, k)) * w + x];
            for (int y = 0; y < h; y++) {
                o[y * w + x] = sum * inv;
                sum += t[Math.min(h - 1, y + r + 1) * w + x] - t[Math.max(0, y - r) * w + x];
            }
        }
        return o;
    }

    static float[] weich(float[] g, int w, int h) {
        float[] t = new float[g.length], o = new float[g.length];
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            t[i] = (g[x > 0 ? i - 1 : i] + 2 * g[i] + g[x < w - 1 ? i + 1 : i]) / 4f;
        }
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int i = y * w + x;
            o[i] = (t[y > 0 ? i - w : i] + 2 * t[i] + t[y < h - 1 ? i + w : i]) / 4f;
        }
        return o;
    }

    static boolean[] dilatieren(boolean[] k, int w, int h, int r) {
        boolean[] t = new boolean[k.length], o = new boolean[k.length];
        for (int y = 0; y < h; y++) {
            int letzte = -100000;
            for (int x = 0; x < w; x++) { if (k[y * w + x]) letzte = x; if (x - letzte <= r) t[y * w + x] = true; }
            letzte = 100000;
            for (int x = w - 1; x >= 0; x--) { if (k[y * w + x]) letzte = x; if (letzte - x <= r) t[y * w + x] = true; }
        }
        for (int x = 0; x < w; x++) {
            int letzte = -100000;
            for (int y = 0; y < h; y++) { if (t[y * w + x]) letzte = y; if (y - letzte <= r) o[y * w + x] = true; }
            letzte = 100000;
            for (int y = h - 1; y >= 0; y--) { if (t[y * w + x]) letzte = y; if (letzte - y <= r) o[y * w + x] = true; }
        }
        return o;
    }

    /** Entfernt zusammenhängende Kantenstücke mit weniger als minGroesse Punkten. */
    static boolean[] flecken(boolean[] k, int w, int h, int minGroesse) {
        boolean[] gesehen = new boolean[k.length];
        boolean[] o = new boolean[k.length];
        int[] stapel = new int[k.length];
        int[] liste = new int[k.length];
        for (int s = 0; s < k.length; s++) {
            if (!k[s] || gesehen[s]) continue;
            int sp = 0, n = 0;
            stapel[sp++] = s; gesehen[s] = true;
            while (sp > 0) {
                int i = stapel[--sp]; liste[n++] = i;
                int x = i % w, y = i / w;
                for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                    int nx = x + dx, ny = y + dy;
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue;
                    int j = ny * w + nx;
                    if (k[j] && !gesehen[j]) { gesehen[j] = true; stapel[sp++] = j; }
                }
            }
            if (n >= minGroesse) for (int q = 0; q < n; q++) o[liste[q]] = true;
        }
        return o;
    }

    /** Öffnet den Android-Druckdialog (auch "Als PDF speichern"). Bild wird hoehe cm hoch gedruckt, bei Bedarf auf die Seite verkleinert. */
    static void drucken(Context c, final Bitmap bild, final float hoeheCm) {
        PrintManager pm = (PrintManager) c.getSystemService(Context.PRINT_SERVICE);
        PrintAttributes attr = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS).build();
        pm.print("Stichtag Umriss", new PrintDocumentAdapter() {
            PrintedPdfDocument pdf;
            PrintAttributes aktuell;

            @Override public void onLayout(PrintAttributes alt, PrintAttributes neu, CancellationSignal cs, LayoutResultCallback cb, Bundle extras) {
                aktuell = neu;
                pdf = new PrintedPdfDocument(c, neu);
                if (cs.isCanceled()) { cb.onLayoutCancelled(); return; }
                cb.onLayoutFinished(new PrintDocumentInfo.Builder("umriss.pdf")
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(1).build(), true);
            }

            @Override public void onWrite(PageRange[] pages, ParcelFileDescriptor ziel, CancellationSignal cs, WriteResultCallback cb) {
                try {
                    PdfDocument.Page seite = pdf.startPage(0);
                    Canvas cv = seite.getCanvas();
                    cv.drawColor(Color.WHITE);
                    float pw = cv.getWidth(), ph = cv.getHeight(); // Punkte (1/72 Zoll)
                    float rand = 28.35f; // 1 cm Rand
                    float maxW = pw - 2 * rand, maxH = ph - 2 * rand;
                    float zielH = hoeheCm * 28.35f;
                    float zielW = zielH * bild.getWidth() / bild.getHeight();
                    float f = Math.min(1f, Math.min(maxW / zielW, maxH / zielH));
                    zielW *= f; zielH *= f;
                    float l = (pw - zielW) / 2f, t = rand;
                    Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
                    cv.drawBitmap(bild, null, new RectF(l, t, l + zielW, t + zielH), p);
                    pdf.finishPage(seite);
                    pdf.writeTo(new FileOutputStream(ziel.getFileDescriptor()));
                    cb.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
                } catch (Throwable e) {
                    cb.onWriteFailed(e.getMessage());
                } finally {
                    if (pdf != null) pdf.close();
                }
            }
        }, attr);
    }
}
