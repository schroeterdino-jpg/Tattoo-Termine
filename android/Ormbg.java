package de.schroeter.stichtag;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import org.tensorflow.lite.Interpreter;

/** Freistellen mit dem offenen Modell ormbg (Apache-2.0), laeuft komplett auf dem Handy. */
class Ormbg {
    static final String URL = "https://huggingface.co/litert-community/ormbg-LiteRT/resolve/main/ormbg.tflite";
    static final long MIN_BYTES = 170000000L;
    static final int N = 1024;

    interface Fortschritt { void prozent(int p); }

    static File datei(Context c) { return new File(c.getFilesDir(), "ormbg.tflite"); }

    static boolean da(Context c) { File f = datei(c); return f.exists() && f.length() >= MIN_BYTES; }

    /** Einmaliger Download (ca. 176 MB). Muss in einem Hintergrund-Thread laufen. */
    static void laden(Context c, Fortschritt fp) throws Exception {
        File ziel = datei(c);
        File tmp = new File(c.getFilesDir(), "ormbg.tmp");
        HttpURLConnection h = null;
        String u = URL;
        for (int i = 0; i < 6; i++) {
            h = (HttpURLConnection) new URL(u).openConnection();
            h.setInstanceFollowRedirects(false);
            h.setConnectTimeout(20000);
            h.setReadTimeout(30000);
            int code = h.getResponseCode();
            if (code >= 300 && code < 400) { u = new URL(new URL(u), h.getHeaderField("Location")).toString(); h.disconnect(); continue; }
            if (code != 200) throw new Exception("HTTP " + code);
            break;
        }
        long total = h.getContentLengthLong();
        InputStream in = h.getInputStream();
        OutputStream out = new FileOutputStream(tmp);
        byte[] buf = new byte[1 << 16];
        long got = 0; int letzte = -1, n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            got += n;
            if (total > 0) { int p = (int) (got * 100 / total); if (p != letzte) { letzte = p; if (fp != null) fp.prozent(p); } }
        }
        out.close(); in.close(); h.disconnect();
        if (tmp.length() < MIN_BYTES) { tmp.delete(); throw new Exception("Datei unvollstaendig"); }
        if (ziel.exists()) ziel.delete();
        if (!tmp.renameTo(ziel)) throw new Exception("Speichern ging nicht");
    }

    /** Liefert das Bild mit Alpha-Kanal (nur das Motiv bleibt). Muss im Hintergrund-Thread laufen. */
    static Bitmap freistellen(Context c, Bitmap b) throws Exception {
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        // Fuer das Modell: durchsichtige Stellen mittelgrau fuellen
        Bitmap vor = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        int[] vp = new int[W * H];
        for (int i = 0; i < px.length; i++) {
            int p = px[i], a = p >>> 24;
            vp[i] = a < 128 ? 0xFF808080 : (0xFF000000 | (p & 0xFFFFFF));
        }
        vor.setPixels(vp, 0, W, 0, 0, W, H);
        Bitmap klein = Bitmap.createScaledBitmap(vor, N, N, true);
        vor.recycle(); vp = null;
        int[] kp = new int[N * N];
        klein.getPixels(kp, 0, N, 0, 0, N, N);
        klein.recycle();
        ByteBuffer in = ByteBuffer.allocateDirect(3 * N * N * 4).order(ByteOrder.nativeOrder());
        for (int ch = 0; ch < 3; ch++) {
            int sh = 16 - 8 * ch;
            for (int i = 0; i < kp.length; i++) in.putFloat(((kp[i] >> sh) & 0xFF) / 255f);
        }
        in.rewind(); kp = null;

        RandomAccessFile raf = new RandomAccessFile(datei(c), "r");
        MappedByteBuffer mm = raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, raf.length());
        Interpreter.Options o = new Interpreter.Options();
        o.setNumThreads(4);
        Interpreter ip = new Interpreter(mm, o);
        ByteBuffer out = ByteBuffer.allocateDirect(N * N * 4).order(ByteOrder.nativeOrder());
        try { ip.run(in, out); } finally { ip.close(); raf.close(); }
        out.rewind();
        float[] m = new float[N * N];
        float mn = 1e9f, mx = -1e9f;
        for (int i = 0; i < m.length; i++) { float v = out.getFloat(); m[i] = v; if (v < mn) mn = v; if (v > mx) mx = v; }
        float d = Math.max(1e-6f, mx - mn);
        int[] mp = new int[N * N];
        for (int i = 0; i < m.length; i++) {
            float t = (m[i] - mn) / d;
            t = Math.max(0f, Math.min(1f, (t - 0.1f) / 0.25f));   // Raender schaerfen
            t = t * t * (3 - 2 * t);
            int g = Math.round(t * 255);
            mp[i] = Color.argb(255, g, g, g);
        }
        Bitmap mk = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888);
        mk.setPixels(mp, 0, N, 0, 0, N, N);
        Bitmap gross = Bitmap.createScaledBitmap(mk, W, H, true);
        mk.recycle();
        int[] gp = new int[W * H];
        gross.getPixels(gp, 0, W, 0, 0, W, H);
        gross.recycle();
        for (int i = 0; i < px.length; i++) {
            int a = Math.min(px[i] >>> 24, (gp[i] >> 16) & 0xFF);
            px[i] = (a << 24) | (px[i] & 0xFFFFFF);
        }
        Bitmap r = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        r.setPixels(px, 0, W, 0, 0, W, H);
        return r;
    }
}
