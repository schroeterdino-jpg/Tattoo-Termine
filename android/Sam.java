package de.schroeter.stichtag;

import android.content.Context;
import android.graphics.Bitmap;
import java.io.File;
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
import java.util.HashMap;
import java.util.Map;
import org.tensorflow.lite.Interpreter;

/** "Antippen und freistellen": SAM 2.1 Tiny (Meta, Apache-2.0) als LiteRT-Modell, laeuft komplett auf dem Handy. */
class Sam {
    static final String BASIS = "https://huggingface.co/litert-community/";
    static final String[][] DATEIEN = {
            {"sam_enc.tflite", BASIS + "SAM2.1-Hiera-Tiny-Image-Encoder/resolve/main/sam2_tiny_image_encoder_v2_fp16.tflite", "80000000"},
            {"sam_dec.tflite", BASIS + "SAM2.1-Hiera-Tiny-Mask-Decoder/resolve/main/sam2_tiny_mask_decoder_v2_fp16.tflite", "16900000"},
            {"sam_const.bin", BASIS + "SAM2.1-Hiera-Tiny-Mask-Decoder/resolve/main/prompt_encode_const.bin", "3072"}};
    static final int N = 1024, M = 256;

    interface Fortschritt { void prozent(int p); }

    /** Ergebnis der Bildanalyse (einmal pro Bild). */
    static class Merkmale {
        ByteBuffer emb, s1, s0;
    }

    static File datei(Context c, int i) { return new File(c.getFilesDir(), DATEIEN[i][0]); }

    static boolean da(Context c) {
        for (int i = 0; i < DATEIEN.length; i++) {
            File f = datei(c, i);
            if (!f.exists() || f.length() < Long.parseLong(DATEIEN[i][2])) return false;
        }
        return true;
    }

    /** Einmaliger Download (ca. 97 MB). Im Hintergrund-Thread aufrufen. */
    static void laden(Context c, Fortschritt fp) throws Exception {
        long gesamt = 97000000L, fertig = 0;
        int letzte = -1;
        for (int i = 0; i < DATEIEN.length; i++) {
            File ziel = datei(c, i);
            long min = Long.parseLong(DATEIEN[i][2]);
            if (ziel.exists() && ziel.length() >= min) { fertig += ziel.length(); continue; }
            File tmp = new File(c.getFilesDir(), "sam_laden.tmp");
            HttpURLConnection h = null;
            String u = DATEIEN[i][1];
            for (int k = 0; k < 6; k++) {
                h = (HttpURLConnection) new URL(u).openConnection();
                h.setInstanceFollowRedirects(false);
                h.setConnectTimeout(20000);
                h.setReadTimeout(30000);
                int code = h.getResponseCode();
                if (code >= 300 && code < 400) { u = new URL(new URL(u), h.getHeaderField("Location")).toString(); h.disconnect(); continue; }
                if (code != 200) throw new Exception("HTTP " + code);
                break;
            }
            InputStream in = h.getInputStream();
            OutputStream out = new FileOutputStream(tmp);
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                fertig += n;
                int p = (int) Math.min(99, fertig * 100 / gesamt);
                if (p != letzte) { letzte = p; if (fp != null) fp.prozent(p); }
            }
            out.close(); in.close(); h.disconnect();
            if (tmp.length() < min) { tmp.delete(); throw new Exception("Datei unvollstaendig"); }
            if (ziel.exists()) ziel.delete();
            if (!tmp.renameTo(ziel)) throw new Exception("Speichern ging nicht");
        }
        if (fp != null) fp.prozent(100);
    }

    private static MappedByteBuffer karte(File f) throws Exception {
        RandomAccessFile raf = new RandomAccessFile(f, "r");
        try { return raf.getChannel().map(FileChannel.MapMode.READ_ONLY, 0, raf.length()); } finally { raf.close(); }
    }

    private static ByteBuffer neu(int floats) { return ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder()); }

    /** Analysiert das Bild einmal (dauert ein paar Sekunden). Durchsichtige Stellen werden grau gefuellt. */
    static Merkmale analysiere(Context c, Bitmap b) throws Exception {
        int W = b.getWidth(), H = b.getHeight();
        int[] px = new int[W * H];
        b.getPixels(px, 0, W, 0, 0, W, H);
        for (int i = 0; i < px.length; i++) { int p = px[i]; px[i] = (p >>> 24) < 128 ? 0xFF808080 : (0xFF000000 | (p & 0xFFFFFF)); }
        Bitmap vor = Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888);
        px = null;
        Bitmap klein = Bitmap.createScaledBitmap(vor, N, N, true);
        if (klein != vor) vor.recycle();
        int[] kp = new int[N * N];
        klein.getPixels(kp, 0, N, 0, 0, N, N);
        klein.recycle();
        ByteBuffer in = neu(3 * N * N);
        float[] mean = {0.485f, 0.456f, 0.406f}, std = {0.229f, 0.224f, 0.225f};
        for (int ch = 0; ch < 3; ch++) {
            int sh = 16 - 8 * ch;
            for (int i = 0; i < kp.length; i++) in.putFloat((((kp[i] >> sh) & 0xFF) / 255f - mean[ch]) / std[ch]);
        }
        in.rewind(); kp = null;
        Interpreter.Options o = new Interpreter.Options();
        o.setNumThreads(4);
        Interpreter ip = new Interpreter(karte(datei(c, 0)), o);
        Merkmale m = new Merkmale();
        try {
            Map<Integer, Object> aus = new HashMap<>();
            for (int i = 0; i < ip.getOutputTensorCount(); i++) {
                int[] s = ip.getOutputTensor(i).shape();
                ByteBuffer bb = neu(s[1] * s[2] * s[3]);
                if (s[1] == 256) m.emb = bb; else if (s[1] == 64) m.s1 = bb; else m.s0 = bb;
                aus.put(i, bb);
            }
            ip.runForMultipleInputsOutputs(new Object[]{in}, aus);
        } finally { ip.close(); }
        return m;
    }

    /** Ein Tipp (x, y in Bildpunkten, bezogen auf Breite W und Hoehe H) -> 3 Masken (klein/mittel/gross nach Flaeche) als Logits 256x256. */
    static float[][] tippen(Context c, Merkmale m, float fx, float fy) throws Exception {
        float[] kon = new float[768];
        ByteBuffer kb = ByteBuffer.wrap(readAll(datei(c, 2))).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 768; i++) kon[i] = kb.getFloat();
        // Punkt im Modellraum 1024x1024
        float cx = 2f * ((fx * N) + 0.5f) / N - 1f, cy = 2f * ((fy * N) + 0.5f) / N - 1f;
        float[] tok0 = new float[256];
        for (int j = 0; j < 128; j++) {
            double co = 2 * Math.PI * (cx * kon[j] + cy * kon[128 + j]);
            tok0[j] = (float) Math.sin(co) + kon[256 + j];
            tok0[128 + j] = (float) Math.cos(co) + kon[256 + 128 + j];
        }
        ByteBuffer sp = neu(2 * 256);
        for (int j = 0; j < 256; j++) sp.putFloat(tok0[j]);
        for (int j = 0; j < 256; j++) sp.putFloat(kon[512 + j]);
        sp.rewind();
        m.emb.rewind(); m.s1.rewind(); m.s0.rewind();
        Interpreter.Options o = new Interpreter.Options();
        o.setNumThreads(4);
        Interpreter ip = new Interpreter(karte(datei(c, 1)), o);
        ByteBuffer masken = null;
        try {
            Object[] eing = new Object[ip.getInputTensorCount()];
            for (int i = 0; i < eing.length; i++) {
                int[] s = ip.getInputTensor(i).shape();
                eing[i] = s[1] == 256 ? m.emb : s[1] == 2 ? sp : s[1] == 64 ? m.s1 : m.s0;
            }
            Map<Integer, Object> aus = new HashMap<>();
            for (int i = 0; i < ip.getOutputTensorCount(); i++) {
                int[] s = ip.getOutputTensor(i).shape();
                if (s.length == 4) { masken = neu(s[1] * s[2] * s[3]); aus.put(i, masken); }
                else aus.put(i, neu(s[0] * s[1]));
            }
            ip.runForMultipleInputsOutputs(eing, aus);
        } finally { ip.close(); }
        masken.rewind();
        float[][] r = new float[3][M * M];
        for (int k = 0; k < 3; k++) for (int i = 0; i < M * M; i++) r[k][i] = masken.getFloat();
        // nach Flaeche sortieren: klein, mittel, gross
        int[] fl = new int[3];
        for (int k = 0; k < 3; k++) for (int i = 0; i < M * M; i++) if (r[k][i] > 0) fl[k]++;
        Integer[] idx = {0, 1, 2};
        java.util.Arrays.sort(idx, (a, b2) -> fl[a] - fl[b2]);
        return new float[][]{r[idx[0]], r[idx[1]], r[idx[2]]};
    }

    private static byte[] readAll(File f) throws Exception {
        byte[] b = new byte[(int) f.length()];
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        int o = 0, n;
        while (o < b.length && (n = in.read(b, o, b.length - o)) > 0) o += n;
        in.close();
        return b;
    }
}
