package de.schroeter.stichtag;

import android.content.Context;
import android.graphics.Bitmap;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.GLUtils;
import android.opengl.Matrix;
import android.view.MotionEvent;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/** 3D-Koerper (Mann/Frau), drehbar, mit aufgelegtem Tattoo (Projektion auf die Haut). */
public class KoerperView extends GLSurfaceView implements GLSurfaceView.Renderer {
    interface Bild { void da(Bitmap b); }
    interface Meldung { void los(String s); }

    // Ansicht
    volatile float yaw = 0, pitch = 0, dist = 4.6f, manX = 0, manY = 0;
    volatile boolean tattooModus = false;
    volatile int hautton = 0;
    volatile float deckkraft = 0.85f;
    volatile boolean radieren = false;
    volatile boolean dehnen = false;
    volatile boolean warpModus = false;
    volatile float pinsel = 0.05f;
    private Bitmap maske;
    private final java.util.ArrayList<Object[]> undo = new java.util.ArrayList<>();
    private boolean merkenOffen = false;
    Meldung meldung;

    // Koerper
    private float[] pos, nrm;
    private short[] idx;
    private FloatBuffer posB, nrmB;
    private ShortBuffer idxB;
    private volatile boolean meshNeu = false;
    private int indexAnzahl = 0;

    // Tattoo
    private Bitmap motivBmp;
    private volatile boolean texNeu = false;
    private int tex = 0;
    private volatile boolean hat = false;
    private final float[] ort = new float[3];
    private final float[] baseR = {1, 0, 0}, baseU = {0, 1, 0}, vor = {0, 0, -1};
    private volatile float groesse = 0.55f, winkel = 0f, seitenv = 1f;

    // OpenGL
    private int prog = 0, aPos, aNrm, uVP, uSkin, uLight, uTex, uHas, uOp, uO, uR, uU, uF, uRahmen, uWarp, uWarpOn;
    private int breite = 1, hoehe = 1;
    private volatile Bild grab;

    private static final float[][] HAUT = {
            {0.93f, 0.76f, 0.65f}, {0.85f, 0.65f, 0.50f}, {0.66f, 0.47f, 0.34f}, {0.40f, 0.27f, 0.20f}};

    private static final String VS =
            "uniform mat4 uVP; attribute vec3 aPos; attribute vec3 aNrm; varying vec3 vPos; varying vec3 vNrm;\n"
          + "void main(){ vPos=aPos; vNrm=aNrm; gl_Position=uVP*vec4(aPos,1.0); }";
    private static final String FS =
            "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n"
          + "varying vec3 vPos; varying vec3 vNrm;\n"
          + "uniform vec3 uSkin; uniform vec3 uLight; uniform sampler2D uTex; uniform float uHas; uniform float uOp; uniform float uRahmen; uniform sampler2D uWarp; uniform float uWarpOn;\n"
          + "uniform vec3 uO; uniform vec3 uR; uniform vec3 uU; uniform vec3 uF;\n"
          + "void main(){\n"
          + " vec3 n=normalize(vNrm);\n"
          + " float d=max(dot(n,normalize(uLight)),0.0);\n"
          + " float light=0.38+0.62*d;\n"
          + " vec3 col=uSkin*light;\n"
          + " if(uHas>0.5){\n"
          + "  vec3 p=vPos-uO;\n"
          + "  vec2 t=vec2(dot(p,uR)+0.5, 0.5-dot(p,uU));\n"
          + "  if(t.x>0.0&&t.x<1.0&&t.y>0.0&&t.y<1.0){\n"
          + "   float face=smoothstep(0.05,0.4,-dot(n,uF));\n"
          + "   vec2 ts=t;\n"
          + "   if(uWarpOn>0.5){ vec2 wo=(texture2D(uWarp,t).rg-0.5)*0.5; ts=t-wo; }\n"
          + "   float ins=(ts.x>0.0&&ts.x<1.0&&ts.y>0.0&&ts.y<1.0)?1.0:0.0;\n"
          + "   vec4 tx=texture2D(uTex,ts);\n"
          + "   float a=clamp(tx.a,0.0,1.0)*face*uOp*ins;\n"
          + "   vec3 c=tx.a>0.003 ? tx.rgb/tx.a : vec3(0.0);\n"
          + "   c=mix(c,c*uSkin*1.4,0.25)*light;\n"
          + "   col=mix(col,c,a);\n"
          + "   if(uRahmen>0.5){\n"
          + "    float ex=min(t.x,1.0-t.x), ey=min(t.y,1.0-t.y);\n"
          + "    bool rand=ex<0.012||ey<0.012||(ex<0.07&&ey<0.07)||(abs(t.x-0.5)<0.05&&ey<0.03)||(abs(t.y-0.5)<0.05&&ex<0.03);\n"
          + "    if(rand) col=mix(col,vec3(0.96,0.78,0.30),0.92*face);\n"
          + "   }\n"
          + "  }\n"
          + " }\n"
          + " gl_FragColor=vec4(col,1.0);\n"
          + "}";

    public KoerperView(Context c) {
        super(c);
        setEGLContextClientVersion(2);
        setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        setRenderer(this);
        setRenderMode(RENDERMODE_WHEN_DIRTY);
    }

    // ------------------------------------------------------------------ Daten
    boolean koerperLaden(boolean mann) { return koerperLaden(mann, false); }

    /** Tattoo-Platzierung, Verformung und Radierer zuruecksetzen (beim Wechsel zwischen Koerper und Arm). */
    void platzierungLoeschen() {
        hat = false; tattooModus = false; radieren = false; dehnen = false; warpModus = false;
        java.util.Arrays.fill(wx, 0f); java.util.Arrays.fill(wy, 0f);
        warpAktiv = false; warpNeu = true;
        undo.clear();
        synchronized (this) { maske = null; texNeu = true; }
        manX = 0; manY = 0; yaw = 0; pitch = 0;
        requestRender();
    }

    boolean koerperLaden(boolean mann, boolean arm) {
        String datei = (arm ? "koerper_arm_" : "koerper_") + (mann ? "mann.bin" : "frau.bin");
        try (InputStream in = getContext().getAssets().open(datei)) {
            byte[] roh = new byte[in.available() > 0 ? in.available() : 600000];
            int n = 0, r;
            while ((r = in.read(roh, n, roh.length - n)) > 0) {
                n += r;
                if (n == roh.length) roh = java.util.Arrays.copyOf(roh, roh.length * 2);
            }
            ByteBuffer bb = ByteBuffer.wrap(roh, 0, n).order(ByteOrder.LITTLE_ENDIAN);
            int nv = bb.getInt(), ni = bb.getInt();
            float[] p = new float[nv * 3], q = new float[nv * 3];
            short[] ix = new short[ni];
            for (int i = 0; i < p.length; i++) p[i] = bb.getFloat();
            for (int i = 0; i < q.length; i++) q[i] = bb.getFloat();
            for (int i = 0; i < ni; i++) ix[i] = bb.getShort();
            synchronized (this) { pos = p; nrm = q; idx = ix; meshNeu = true; }
            requestRender();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    void motivSetzen(Bitmap b) {
        synchronized (this) {
            if (maske != null && b != null && (maske.getWidth() != b.getWidth() || maske.getHeight() != b.getHeight())) { maske = null; undo.clear(); }
            motivBmp = b; texNeu = true;
        }
        requestRender();
    }

    void setHautton(int h) { hautton = ((h % HAUT.length) + HAUT.length) % HAUT.length; requestRender(); }

    void setZoom(int p) {
        dist = 7f - p / 100f * 5.4f;
        float f = p / 100f;
        if (hat) {
            // Kamera wandert beim Zoomen zum Tattoo
            float[] m = new float[16], v = new float[4];
            Matrix.setIdentityM(m, 0);
            Matrix.rotateM(m, 0, pitch, 1, 0, 0);
            Matrix.rotateM(m, 0, yaw, 0, 1, 0);
            Matrix.multiplyMV(v, 0, m, 0, new float[]{ort[0], ort[1], ort[2], 1f}, 0);
            manX = -f * v[0]; manY = -f * v[1];
        } else { manX = 0; manY = 0; }
        requestRender();
    }

    void setDeckkraft(float d) { deckkraft = d; requestRender(); }

    void ansicht(float gier, float nick) { yaw = gier; pitch = nick; requestRender(); }

    // ------------------------------------------------------------------ Matrizen
    private float[] vp() {
        float[] proj = new float[16], view = new float[16], out = new float[16];
        float asp = (float) breite / Math.max(1, hoehe);
        Matrix.perspectiveM(proj, 0, 30f, asp, 0.1f, 20f);
        Matrix.setIdentityM(view, 0);
        Matrix.translateM(view, 0, manX, manY, 0);
        Matrix.translateM(view, 0, 0, 0, -dist);
        Matrix.rotateM(view, 0, pitch, 1, 0, 0);
        Matrix.rotateM(view, 0, yaw, 0, 1, 0);
        Matrix.multiplyMM(out, 0, proj, 0, view, 0);
        return out;
    }

    /** Kamera-Achsen im Koerperraum: rechts, oben, Blickrichtung. */
    private void kameraAchsen(float[] re, float[] ob, float[] bl) {
        float[] v = new float[16];
        Matrix.setIdentityM(v, 0);
        Matrix.rotateM(v, 0, pitch, 1, 0, 0);
        Matrix.rotateM(v, 0, yaw, 0, 1, 0);
        // Zeilen der Drehmatrix (Spaltenreihenfolge von android.opengl.Matrix)
        re[0] = v[0]; re[1] = v[4]; re[2] = v[8];
        ob[0] = v[1]; ob[1] = v[5]; ob[2] = v[9];
        bl[0] = -v[2]; bl[1] = -v[6]; bl[2] = -v[10];
    }

    // ------------------------------------------------------------------ Treffer auf der Haut
    private float[] treffer(float sx, float sy) {
        float[] p; short[] ix;
        synchronized (this) { p = pos; ix = idx; }
        if (p == null || ix == null) return null;
        float[] m = vp(), inv = new float[16];
        if (!Matrix.invertM(inv, 0, m, 0)) return null;
        float nx = 2f * sx / Math.max(1, breite) - 1f, ny = 1f - 2f * sy / Math.max(1, hoehe);
        float[] a = {nx, ny, -1f, 1f}, b = {nx, ny, 1f, 1f}, wa = new float[4], wb = new float[4];
        Matrix.multiplyMV(wa, 0, inv, 0, a, 0);
        Matrix.multiplyMV(wb, 0, inv, 0, b, 0);
        for (int i = 0; i < 3; i++) { wa[i] /= wa[3]; wb[i] /= wb[3]; }
        float ox = wa[0], oy = wa[1], oz = wa[2];
        float dx = wb[0] - ox, dy = wb[1] - oy, dz = wb[2] - oz;
        float len = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= len; dy /= len; dz /= len;
        float best = Float.MAX_VALUE;
        for (int t = 0; t + 2 < ix.length; t += 3) {
            int i0 = (ix[t] & 0xFFFF) * 3, i1 = (ix[t + 1] & 0xFFFF) * 3, i2 = (ix[t + 2] & 0xFFFF) * 3;
            float e1x = p[i1] - p[i0], e1y = p[i1 + 1] - p[i0 + 1], e1z = p[i1 + 2] - p[i0 + 2];
            float e2x = p[i2] - p[i0], e2y = p[i2 + 1] - p[i0 + 1], e2z = p[i2 + 2] - p[i0 + 2];
            float hx = dy * e2z - dz * e2y, hy = dz * e2x - dx * e2z, hz = dx * e2y - dy * e2x;
            float det = e1x * hx + e1y * hy + e1z * hz;
            if (det > -1e-9f && det < 1e-9f) continue;
            float f = 1f / det;
            float sxv = ox - p[i0], syv = oy - p[i0 + 1], szv = oz - p[i0 + 2];
            float u = f * (sxv * hx + syv * hy + szv * hz);
            if (u < 0 || u > 1) continue;
            float qx = syv * e1z - szv * e1y, qy = szv * e1x - sxv * e1z, qz = sxv * e1y - syv * e1x;
            float v = f * (dx * qx + dy * qy + dz * qz);
            if (v < 0 || u + v > 1) continue;
            float tt = f * (e2x * qx + e2y * qy + e2z * qz);
            if (tt > 0 && tt < best) best = tt;
        }
        if (best == Float.MAX_VALUE) return null;
        return new float[]{ox + dx * best, oy + dy * best, oz + dz * best};
    }

    // ------------------------------------------------------------------ Tattoo-Modus
    void radieren(boolean an) {
        radieren = an;
        if (an) { dehnen = false; warpModus = false; }
        if (an) tattooModus = false;
        requestRender();
    }

    /** Merkt den aktuellen Stand fuer "Rueckgaengig". */
    private void merke(boolean mitMaske) {
        Bitmap mk = null;
        synchronized (this) { if (mitMaske && maske != null) mk = maske.copy(Bitmap.Config.ALPHA_8, true); }
        undo.add(new Object[]{ort.clone(), groesse, winkel, seitenv, wx.clone(), wy.clone(), warpAktiv, mk, mitMaske});
        if (undo.size() > 25) undo.remove(0);
    }

    private void lazyMerke() { if (merkenOffen) { merkenOffen = false; merke(false); } }

    void rueckgaengig() {
        if (undo.isEmpty()) { if (meldung != null) meldung.los("NICHTS ZUM RÜCKGÄNGIG MACHEN"); return; }
        Object[] a = undo.remove(undo.size() - 1);
        float[] o = (float[]) a[0];
        System.arraycopy(o, 0, ort, 0, 3);
        groesse = (Float) a[1]; winkel = (Float) a[2]; seitenv = (Float) a[3];
        System.arraycopy((float[]) a[4], 0, wx, 0, GN * GN);
        System.arraycopy((float[]) a[5], 0, wy, 0, GN * GN);
        warpAktiv = (Boolean) a[6];
        warpNeu = true;
        if ((Boolean) a[8]) { synchronized (this) { maske = (Bitmap) a[7]; texNeu = true; } }
        requestRender();
    }

    void radierZurueck() { rueckgaengig(); }

    private float[] texKoord(float[] h) {
        double w = Math.toRadians(winkel);
        float c = (float) Math.cos(w), s = (float) Math.sin(w);
        float sz = groesse, sh = groesse * seitenv;
        float px = h[0] - ort[0], py = h[1] - ort[1], pz = h[2] - ort[2];
        float rx = (baseR[0] * c + baseU[0] * s) / sz, ry = (baseR[1] * c + baseU[1] * s) / sz, rz = (baseR[2] * c + baseU[2] * s) / sz;
        float ux = (-baseR[0] * s + baseU[0] * c) / sh, uy = (-baseR[1] * s + baseU[1] * c) / sh, uz = (-baseR[2] * s + baseU[2] * c) / sh;
        return new float[]{px * rx + py * ry + pz * rz + 0.5f, 0.5f - (px * ux + py * uy + pz * uz)};
    }

    private float lastTx = -1, lastTy = -1;

    private void radiere(float sx, float sy, boolean neuerStrich) {
        float[] h = treffer(sx, sy);
        if (h == null) { lastTx = -1; return; }
        float[] t = texKoord(h);
        synchronized (this) {
            if (motivBmp == null) return;
            int W = motivBmp.getWidth(), H = motivBmp.getHeight();
            if (maske == null || maske.getWidth() != W || maske.getHeight() != H) maske = Bitmap.createBitmap(W, H, Bitmap.Config.ALPHA_8);
            if (neuerStrich) { synchronized (this) { } merke(true); }
            android.graphics.Canvas cv = new android.graphics.Canvas(maske);
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(0xFF000000);
            float r = Math.max(1.5f, pinsel / groesse * W);
            float x = t[0] * W, y = t[1] * H;
            if (lastTx >= 0 && !neuerStrich) {
                float x0 = lastTx * W, y0 = lastTy * H;
                float dist = (float) Math.hypot(x - x0, y - y0);
                int n = Math.max(1, (int) (dist / (r * 0.5f)));
                for (int i = 1; i <= n; i++) cv.drawCircle(x0 + (x - x0) * i / n, y0 + (y - y0) * i / n, r, p);
            } else cv.drawCircle(x, y, r, p);
            lastTx = t[0]; lastTy = t[1];
            texNeu = true;
        }
    }

    void dehnen(boolean an) {
        dehnen = an && hat;
        if (dehnen) { tattooModus = false; radieren = false; warpModus = false; }
        requestRender();
    }

    // ------------------------------------------------------------------ Ziehen (einzelne Stellen verformen)
    private static final int GN = 64;
    private final float[] wx = new float[GN * GN], wy = new float[GN * GN];
    private volatile boolean warpNeu = false, warpAktiv = false;
    private int warpTex = 0;
    private float wlx = -1, wly = -1;

    void warpModus(boolean an) {
        warpModus = an && hat;
        if (warpModus) { tattooModus = false; radieren = false; dehnen = false; }
        requestRender();
    }

    private void warpTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                wlx = -1;
                float[] h = treffer(e.getX(), e.getY());
                if (h != null) {
                    float[] t = texKoord(h);
                    wlx = t[0]; wly = t[1];
                    merkenOffen = true;
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (e.getPointerCount() >= 2 || wlx < 0) break;
                float[] h = treffer(e.getX(), e.getY());
                if (h == null) { wlx = -1; break; }
                float[] t = texKoord(h);
                lazyMerke();
                float dx = t[0] - wlx, dy = t[1] - wly;
                float W = groesse, Hh = groesse * seitenv;
                float R = Math.max(0.03f, pinsel * 3f);
                for (int gy = 0; gy < GN; gy++) for (int gx = 0; gx < GN; gx++) {
                    float rx = (gx / (GN - 1f) - wlx) * W, ry = (gy / (GN - 1f) - wly) * Hh;
                    float r2 = (rx * rx + ry * ry) / (R * R);
                    if (r2 >= 1f) continue;
                    float f = (1f - r2) * (1f - r2);
                    int i = gy * GN + gx;
                    wx[i] = Math.max(-0.24f, Math.min(0.24f, wx[i] + dx * f));
                    wy[i] = Math.max(-0.24f, Math.min(0.24f, wy[i] + dy * f));
                }
                wlx = t[0]; wly = t[1];
                warpAktiv = true; warpNeu = true;
                break;
            }
            default: wlx = -1; break;
        }
    }

    private void warpHochladen() {
        if (warpTex == 0) {
            int[] a = new int[1];
            GLES20.glGenTextures(1, a, 0);
            warpTex = a[0];
        }
        ByteBuffer bb = ByteBuffer.allocateDirect(GN * GN * 4);
        for (int i = 0; i < GN * GN; i++) {
            bb.put((byte) Math.round((wx[i] / 0.5f + 0.5f) * 255f));
            bb.put((byte) Math.round((wy[i] / 0.5f + 0.5f) * 255f));
            bb.put((byte) 0);
            bb.put((byte) 255);
        }
        bb.position(0);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, warpTex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, GN, GN, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, bb);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        warpNeu = false;
    }

    // Dehnen: am Rand oder an der Ecke des Tattoos ziehen
    private int dhx = 0, dhy = 0;
    private boolean dAktiv = false;

    private float[] schirm(float[] w) {
        float[] r = new float[4];
        Matrix.multiplyMV(r, 0, vp(), 0, new float[]{w[0], w[1], w[2], 1f}, 0);
        return new float[]{(r[0] / r[3] * 0.5f + 0.5f) * breite, (0.5f - r[1] / r[3] * 0.5f) * hoehe};
    }

    private void dehnenTouch(MotionEvent e) {
        double wk = Math.toRadians(winkel);
        float c = (float) Math.cos(wk), s = (float) Math.sin(wk);
        float[] rw = new float[3], uw = new float[3];
        for (int i = 0; i < 3; i++) { rw[i] = baseR[i] * c + baseU[i] * s; uw[i] = -baseR[i] * s + baseU[i] * c; }
        float W = groesse, Hh = groesse * seitenv;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                lx = e.getX(); ly = e.getY(); dAktiv = false;
                float best = getResources().getDisplayMetrics().density * 56f;
                best *= best;
                for (int hx = -1; hx <= 1; hx++) for (int hy = -1; hy <= 1; hy++) {
                    if (hx == 0 && hy == 0) continue;
                    float[] w = new float[3];
                    for (int i = 0; i < 3; i++) w[i] = ort[i] + rw[i] * hx * W / 2f + uw[i] * hy * Hh / 2f;
                    float[] sp = schirm(w);
                    float dd = (sp[0] - lx) * (sp[0] - lx) + (sp[1] - ly) * (sp[1] - ly);
                    if (dd < best) { best = dd; dhx = hx; dhy = hy; dAktiv = true; merkenOffen = true; }
                }
                break;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!dAktiv || e.getPointerCount() >= 2) break;
                lazyMerke();
                float dx = e.getX() - lx, dy = e.getY() - ly;
                lx = e.getX(); ly = e.getY();
                float[] o0 = schirm(ort);
                float[] pr = {ort[0] + rw[0], ort[1] + rw[1], ort[2] + rw[2]};
                float[] pu = {ort[0] + uw[0], ort[1] + uw[1], ort[2] + uw[2]};
                float[] a = schirm(pr), b = schirm(pu);
                float rx = a[0] - o0[0], ry = a[1] - o0[1], ux = b[0] - o0[0], uy = b[1] - o0[1];
                float nr = rx * rx + ry * ry, nu = ux * ux + uy * uy;
                if (dhx != 0 && nr > 1f) {
                    float amt = (dx * rx + dy * ry) / nr;
                    float nW = Math.max(0.05f, Math.min(2.5f, W + dhx * amt));
                    float dW = nW - W;
                    for (int i = 0; i < 3; i++) ort[i] += rw[i] * dhx * dW / 2f;
                    W = nW;
                }
                if (dhy != 0 && nu > 1f) {
                    float amt = (dx * ux + dy * uy) / nu;
                    float nH = Math.max(0.05f, Math.min(3.5f, Hh + dhy * amt));
                    float dH = nH - Hh;
                    for (int i = 0; i < 3; i++) ort[i] += uw[i] * dhy * dH / 2f;
                    Hh = nH;
                }
                groesse = W; seitenv = Hh / W;
                break;
            }
            case MotionEvent.ACTION_POINTER_DOWN: case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                dAktiv = false; break;
            default: break;
        }
    }

    void modus(boolean tattoo) {
        radieren = false;
        dehnen = false;
        warpModus = false;
        tattooModus = tattoo;
        if (tattoo) {
            kameraAchsen(baseR, baseU, vor);
            if (!hat && motivBmp != null) {
                float[] h = treffer(breite / 2f, hoehe / 2f);
                if (h == null) h = new float[]{0, 0, 0.3f};
                ort[0] = h[0]; ort[1] = h[1]; ort[2] = h[2];
                hat = true;
                if (meldung != null) meldung.los("TATTOO LIEGT · MIT DEM FINGER VERSCHIEBEN");
            }
        }
        requestRender();
    }

    boolean hatTattoo() { return hat; }

    // ------------------------------------------------------------------ Beruehrung
    private float lx, ly, ld, la, pcx, pcy;
    private float offX, offY, offZ;
    private boolean ziehen = false;

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        if ((dehnen || warpModus) && hat && e.getPointerCount() < 2 && e.getActionMasked() != MotionEvent.ACTION_POINTER_UP) {
            if (dehnen) dehnenTouch(e); else warpTouch(e);
            requestRender();
            return true;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lx = e.getX(); ly = e.getY(); ld = 0; ziehen = false;
                if (radieren && hat) { lastTx = -1; radiere(lx, ly, true); }
                if (tattooModus && hat) {
                    float[] h = treffer(lx, ly);
                    if (h != null) { merkenOffen = true; offX = ort[0] - h[0]; offY = ort[1] - h[1]; offZ = ort[2] - h[2]; ziehen = true; }
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                ziehen = false; dAktiv = false; wlx = -1;
                if (e.getPointerCount() == 2) {
                    ld = abstand(e); la = ang(e);
                    pcx = (e.getX(0) + e.getX(1)) / 2f; pcy = (e.getY(0) + e.getY(1)) / 2f;
                    if (tattooModus && hat) merkenOffen = true;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() >= 2) {
                    float d = abstand(e), a = ang(e);
                    if (ld > 0) {
                        if (tattooModus) {
                            lazyMerke();
                            groesse = Math.max(0.05f, Math.min(2.0f, groesse * d / ld));
                            float da = a - la;
                            while (da > 180) da -= 360;
                            while (da < -180) da += 360;
                            winkel -= da;
                        } else {
                            dist = Math.max(1.6f, Math.min(7f, dist * ld / d));
                            float cx2 = (e.getX(0) + e.getX(1)) / 2f, cy2 = (e.getY(0) + e.getY(1)) / 2f;
                            float upp = dist * 0.5359f / Math.max(1, hoehe);
                            manX = Math.max(-3f, Math.min(3f, manX + (cx2 - pcx) * upp));
                            manY = Math.max(-3f, Math.min(3f, manY - (cy2 - pcy) * upp));
                            pcx = cx2; pcy = cy2;
                        }
                    }
                    ld = d; la = a;
                } else if (radieren) {
                    if (hat) radiere(e.getX(), e.getY(), false);
                } else if (tattooModus) {
                    if (hat) {
                        float[] h = treffer(e.getX(), e.getY());
                        if (h != null) {
                            if (!ziehen) { offX = ort[0] - h[0]; offY = ort[1] - h[1]; offZ = ort[2] - h[2]; ziehen = true; }
                            lazyMerke();
                            ort[0] = h[0] + offX; ort[1] = h[1] + offY; ort[2] = h[2] + offZ;
                        } else ziehen = false;
                    }
                } else {
                    yaw += (e.getX() - lx) * 0.4f;
                    pitch = Math.max(-70f, Math.min(70f, pitch + (e.getY() - ly) * 0.3f));
                    lx = e.getX(); ly = e.getY();
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (e.getPointerCount() == 2) {
                    int rest = e.getActionIndex() == 0 ? 1 : 0;
                    lx = e.getX(rest); ly = e.getY(rest); ld = 0; ziehen = false;
                }
                break;
            default: break;
        }
        requestRender();
        return true;
    }

    private float abstand(MotionEvent e) { return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); }

    private float ang(MotionEvent e) { return (float) Math.toDegrees(Math.atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0))); }

    // ------------------------------------------------------------------ Bild fuer Speichern/Teilen
    void bildHolen(Bild b) { grab = b; requestRender(); }

    // ------------------------------------------------------------------ Renderer
    private static int shader(int typ, String src) {
        int s = GLES20.glCreateShader(typ);
        GLES20.glShaderSource(s, src);
        GLES20.glCompileShader(s);
        return s;
    }

    @Override public void onSurfaceCreated(GL10 gl, EGLConfig cfg) {
        int vs = shader(GLES20.GL_VERTEX_SHADER, VS), fs = shader(GLES20.GL_FRAGMENT_SHADER, FS);
        prog = GLES20.glCreateProgram();
        GLES20.glAttachShader(prog, vs);
        GLES20.glAttachShader(prog, fs);
        GLES20.glLinkProgram(prog);
        aPos = GLES20.glGetAttribLocation(prog, "aPos");
        aNrm = GLES20.glGetAttribLocation(prog, "aNrm");
        uVP = GLES20.glGetUniformLocation(prog, "uVP");
        uSkin = GLES20.glGetUniformLocation(prog, "uSkin");
        uLight = GLES20.glGetUniformLocation(prog, "uLight");
        uTex = GLES20.glGetUniformLocation(prog, "uTex");
        uHas = GLES20.glGetUniformLocation(prog, "uHas");
        uOp = GLES20.glGetUniformLocation(prog, "uOp");
        uRahmen = GLES20.glGetUniformLocation(prog, "uRahmen");
        uWarp = GLES20.glGetUniformLocation(prog, "uWarp");
        uWarpOn = GLES20.glGetUniformLocation(prog, "uWarpOn");
        warpTex = 0; warpNeu = true;
        uO = GLES20.glGetUniformLocation(prog, "uO");
        uR = GLES20.glGetUniformLocation(prog, "uR");
        uU = GLES20.glGetUniformLocation(prog, "uU");
        uF = GLES20.glGetUniformLocation(prog, "uF");
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        tex = 0;
        synchronized (this) { meshNeu = pos != null; texNeu = motivBmp != null; }
    }

    @Override public void onSurfaceChanged(GL10 gl, int w, int h) {
        breite = w; hoehe = h;
        GLES20.glViewport(0, 0, w, h);
    }

    private void texHochladen() {
        Bitmap b;
        synchronized (this) {
            b = motivBmp; texNeu = false;
            if (b != null && maske != null) {
                Bitmap m = b.copy(Bitmap.Config.ARGB_8888, true);
                android.graphics.Paint pp = new android.graphics.Paint();
                pp.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT));
                new android.graphics.Canvas(m).drawBitmap(maske, 0, 0, pp);
                b = m;
            }
        }
        if (b == null) return;
        int[] t = new int[1];
        if (tex != 0) { t[0] = tex; GLES20.glDeleteTextures(1, t, 0); }
        GLES20.glGenTextures(1, t, 0);
        tex = t[0];
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, b, 0);
        seitenv = b.getWidth() > 0 ? (float) b.getHeight() / b.getWidth() : 1f;
    }

    @Override public void onDrawFrame(GL10 gl) {
        synchronized (this) {
            if (meshNeu && pos != null) {
                posB = ByteBuffer.allocateDirect(pos.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
                posB.put(pos).position(0);
                nrmB = ByteBuffer.allocateDirect(nrm.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
                nrmB.put(nrm).position(0);
                idxB = ByteBuffer.allocateDirect(idx.length * 2).order(ByteOrder.nativeOrder()).asShortBuffer();
                idxB.put(idx).position(0);
                indexAnzahl = idx.length;
                meshNeu = false;
            }
        }
        if (texNeu) texHochladen();
        GLES20.glClearColor(0.07f, 0.06f, 0.06f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);
        if (posB != null && prog != 0) {
            GLES20.glUseProgram(prog);
            GLES20.glUniformMatrix4fv(uVP, 1, false, vp(), 0);
            float[] h = HAUT[hautton];
            GLES20.glUniform3f(uSkin, h[0], h[1], h[2]);
            float[] re = new float[3], ob = new float[3], bl = new float[3];
            kameraAchsen(re, ob, bl);
            // Licht kommt von der Kamera, leicht von oben-links
            GLES20.glUniform3f(uLight, -bl[0] + 0.3f * ob[0] - 0.2f * re[0], -bl[1] + 0.3f * ob[1] - 0.2f * re[1], -bl[2] + 0.3f * ob[2] - 0.2f * re[2]);
            boolean zeigen = hat && tex != 0;
            GLES20.glUniform1f(uHas, zeigen ? 1f : 0f);
            GLES20.glUniform1f(uOp, deckkraft);
            GLES20.glUniform1f(uRahmen, (dehnen || warpModus) ? 1f : 0f);
            if (warpNeu) warpHochladen();
            GLES20.glUniform1f(uWarpOn, (warpAktiv && warpTex != 0) ? 1f : 0f);
            if (warpTex != 0) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE1);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, warpTex);
                GLES20.glUniform1i(uWarp, 1);
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            }
            if (zeigen) {
                double w = Math.toRadians(winkel);
                float c = (float) Math.cos(w), s = (float) Math.sin(w);
                float sz = groesse, sh = groesse * seitenv;
                float[] R = new float[3], U = new float[3];
                for (int i = 0; i < 3; i++) {
                    R[i] = (baseR[i] * c + baseU[i] * s) / sz;
                    U[i] = (-baseR[i] * s + baseU[i] * c) / sh;
                }
                GLES20.glUniform3f(uO, ort[0], ort[1], ort[2]);
                GLES20.glUniform3f(uR, R[0], R[1], R[2]);
                GLES20.glUniform3f(uU, U[0], U[1], U[2]);
                GLES20.glUniform3f(uF, vor[0], vor[1], vor[2]);
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex);
                GLES20.glUniform1i(uTex, 0);
            }
            GLES20.glEnableVertexAttribArray(aPos);
            GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 12, posB);
            GLES20.glEnableVertexAttribArray(aNrm);
            GLES20.glVertexAttribPointer(aNrm, 3, GLES20.GL_FLOAT, false, 12, nrmB);
            GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexAnzahl, GLES20.GL_UNSIGNED_SHORT, idxB);
            GLES20.glDisableVertexAttribArray(aPos);
            GLES20.glDisableVertexAttribArray(aNrm);
        }
        final Bild g = grab;
        if (g != null) {
            grab = null;
            ByteBuffer pix = ByteBuffer.allocateDirect(breite * hoehe * 4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(0, 0, breite, hoehe, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pix);
            pix.position(0);
            Bitmap raw = Bitmap.createBitmap(breite, hoehe, Bitmap.Config.ARGB_8888);
            raw.copyPixelsFromBuffer(pix);
            android.graphics.Matrix fl = new android.graphics.Matrix();
            fl.postScale(1, -1);
            final Bitmap out = Bitmap.createBitmap(raw, 0, 0, breite, hoehe, fl, false);
            post(() -> g.da(out));
        }
    }
}
