package de.schroeter.stichtag;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.Dialog;
import android.app.DownloadManager;
import android.app.TimePickerDialog;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.text.InputType;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static de.schroeter.stichtag.Ui.*;

public class MainActivity extends Activity {
    static final String REPO = "schroeterdino-jpg/Tattoo-Termine";
    static final String FP = "de.schroeter.stichtag.fp";
    static final String WA_STANDARD = "Hallo {name}, ich erinnere dich an deinen Tattoo-Termin am {datum} um {zeit} Uhr. Bis dahin! 🖤";
    static final int R_FOTO = 1, R_GALERIE = 2, R_ARM_GAL = 3, R_ARM_CAM = 4, R_MOTIV = 5, R_MOTIV_PLUS = 6, R_VORLAGE = 7;
    DesignView aktDv;

    FrameLayout inhalt;
    LinearLayout navLeiste;
    static final int[] NAV_TAB = {4, 0, -1, 2, 1, 5};
    static final int[] NAV_ICON = {0, 1, 6, 2, 3, 4};
    static final String[] NAV_NAME = {"Start", "Termine", "Neu", "Designs", "Kunden", "Finanzen"};
    final TextView[] navText = new TextView[6];
    final ImageView[] navBild = new ImageView[6];
    int tab = 4;
    Runnable zurueck;
    long gewaehlterTag;
    long designTermin = 0;
    SharedPreferences sp;
    final ExecutorService bg = Executors.newFixedThreadPool(3);
    LruCache<String, Bitmap> cache;
    String updUrl;
    TextView bUpd;
    long downloadId = -1;
    BroadcastReceiver downloadFertig;

    interface MitId { void los(long id); }

    // ------------------------------------------------------------------ Start
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.init(this);
        Store.init(this);
        sp = getSharedPreferences("stichtag", MODE_PRIVATE);
        cache = new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 1024 / 8)) {
            @Override protected int sizeOf(String k, Bitmap v) { return v.getByteCount() / 1024; }
        };
        Window w = getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(0xFF0E0E0F);
        gewaehlterTag = tagStart(System.currentTimeMillis());

        LinearLayout wurzel = new LinearLayout(this);
        wurzel.setOrientation(LinearLayout.VERTICAL);
        wurzel.setBackgroundColor(BG);
        inhalt = new FrameLayout(this);
        wurzel.addView(inhalt, new LinearLayout.LayoutParams(-1, 0, 1f));
        navLeiste = new LinearLayout(this);
        navLeiste.setBackgroundColor(0xFF0E0E0F);
        navLeiste.setGravity(Gravity.CENTER_VERTICAL);
        navLeiste.setPadding(0, dp(6), 0, dp(4));
        for (int i = 0; i < 6; i++) {
            final int n = i;
            LinearLayout z = new LinearLayout(this);
            z.setOrientation(LinearLayout.VERTICAL);
            z.setGravity(Gravity.CENTER_HORIZONTAL);
            z.setPadding(0, dp(4), 0, dp(4));
            ImageView ic = new ImageView(this);
            navBild[i] = ic;
            if (NAV_TAB[i] < 0) {
                android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF6D585, 0xFFD39A33});
                g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                ic.setBackground(g);
                ic.setPadding(dp(13), dp(13), dp(13), dp(13));
                ic.setImageDrawable(new Ui.Icon(6, DUNKELGOLD));
                z.addView(ic, new LinearLayout.LayoutParams(dp(50), dp(50)));
            } else {
                z.addView(ic, new LinearLayout.LayoutParams(dp(25), dp(25)));
            }
            TextView t = tv(this, NAV_NAME[i], 11, GR, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(3), 0, 0);
            t.setMaxLines(1);
            navText[i] = t;
            z.addView(t, new LinearLayout.LayoutParams(-1, -2));
            z.setOnClickListener(v -> {
                if (NAV_TAB[n] < 0) terminSeite(0, tagStart(System.currentTimeMillis()) + 10 * 3600000L, 0);
                else tabZeigen(NAV_TAB[n]);
            });
            navLeiste.addView(z, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        wurzel.addView(navLeiste, new LinearLayout.LayoutParams(-1, -2));
        setContentView(wurzel);
        tabZeigen(4);
        if (!importAusIntent(getIntent())) appUpdateSuchen(false);
    }

    @Override
    protected void onNewIntent(Intent in) {
        super.onNewIntent(in);
        setIntent(in);
        importAusIntent(in);
    }

    @Override
    public void onBackPressed() {
        if (zurueck != null) { Runnable r = zurueck; zurueck = null; r.run(); }
        else if (tab != 4) tabZeigen(4);
        else super.onBackPressed();
    }

    boolean importAusIntent(Intent in) {
        if (in == null || !Intent.ACTION_SEND.equals(in.getAction()) || in.getType() == null || !in.getType().startsWith("image/")) return false;
        final Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
        if (u == null) return false;
        motivImportieren(u);
        return true;
    }

    // ------------------------------------------------------------------ Hilfen
    void schalter(TextView b, boolean an) {
        b.setBackground(an ? new Ui.Cut(EM, 0, 0, 12) : new Ui.Cut(PN, LN, 2, 12));
        b.setTextColor(an ? DUNKELGOLD : TX);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    static Calendar kal(long ms) { Calendar c = Calendar.getInstance(); c.setTimeInMillis(ms); return c; }

    static long tagStart(long ms) {
        Calendar c = kal(ms);
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    static long tagPlus(long start, int n) { Calendar c = kal(start); c.add(Calendar.DAY_OF_MONTH, n); return c.getTimeInMillis(); }

    static String fmt(String muster, long ms) { return new SimpleDateFormat(muster, Locale.GERMAN).format(new Date(ms)); }

    static String eur(double v) {
        if (Math.abs(v - Math.round(v)) < 0.005) return String.format(Locale.GERMAN, "%d €", Math.round(v));
        return String.format(Locale.GERMAN, "%.2f €", v);
    }

    static String dauerText(int min) {
        if (min % 60 == 0) return (min / 60) + " Std.";
        if (min < 60) return min + " Min.";
        return String.format(Locale.GERMAN, "%.1f Std.", min / 60f);
    }

    static double zahl(String s) {
        try { return Double.parseDouble(s.trim().replace(',', '.')); } catch (Throwable t) { return 0; }
    }

    View raum(int h) { View v = new View(this); v.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(h))); return v; }

    LinearLayout.LayoutParams lp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    /** Spalte mit Kopf: kleine rote Zeile, grosse Ueberschrift, feine Linie. */
    LinearLayout spalte(String klein, String titel) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(20), dp(26), dp(20), dp(24));
        c.addView(tv(this, klein.toUpperCase(), 12, EM, true));
        TextView t = tv(this, titel, 36, TX, true);
        t.setPadding(0, dp(6), 0, dp(12));
        c.addView(t);
        View l = new View(this); l.setBackgroundColor(LN);
        c.addView(l, new LinearLayout.LayoutParams(-1, dp(1)));
        c.addView(raum(16));
        return c;
    }

    View alsSeite(LinearLayout c) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.setVerticalScrollBarEnabled(false);
        s.addView(c, new ViewGroup.LayoutParams(-1, -2));
        return s;
    }

    View mitPlus(View seite, final Runnable los) {
        FrameLayout f = new FrameLayout(this);
        f.addView(seite, new FrameLayout.LayoutParams(-1, -1));
        TextView p = tv(this, "+", 38, DUNKELGOLD, true);
        p.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable gg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFFF6D585, 0xFFD39A33});
        gg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        p.setBackground(gg);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(68), dp(68), Gravity.BOTTOM | Gravity.END);
        lp.setMargins(0, 0, dp(20), dp(20));
        p.setOnClickListener(v -> los.run());
        f.addView(p, lp);
        return f;
    }

    void zeige(View v, boolean mitNav) {
        inhalt.removeAllViews();
        inhalt.addView(v, new FrameLayout.LayoutParams(-1, -1));
        navLeiste.setVisibility(mitNav ? View.VISIBLE : View.GONE);
    }

    void navMarkieren() {
        for (int i = 0; i < 6; i++) {
            boolean an = NAV_TAB[i] == tab;
            navText[i].setTextColor(NAV_TAB[i] < 0 || an ? EM : GR);
            if (NAV_TAB[i] >= 0) navBild[i].setImageDrawable(new Ui.Icon(NAV_ICON[i], an ? EM : GR));
        }
    }

    void tabZeigen(int n) {
        tab = n; zurueck = null; navMarkieren();
        if (n == 0) tabTermine();
        else if (n == 1) tabKunden();
        else if (n == 2) tabDesign();
        else if (n == 4) tabStart();
        else if (n == 5) tabFinanzen();
        else tabMehr();
    }

    EditText eingabe(String hint, String wert, int typ) {
        EditText e = new EditText(this);
        e.setHint(hint); e.setText(wert);
        e.setTextColor(TX); e.setHintTextColor(0xFF5C5752);
        e.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17);
        e.setInputType(typ);
        e.setBackground(Ui.feld());
        e.setPadding(dp(14), dp(13), dp(14), dp(13));
        return e;
    }

    void feld(LinearLayout c, String label, View e) {
        TextView l = tv(this, label.toUpperCase(), 11, GR, true);
        c.addView(l, lp(-2, -2, 2, 14, 0, 6));
        c.addView(e, new LinearLayout.LayoutParams(-1, -2));
    }

    TextView feldKnopf(String text) {
        TextView t = tv(this, text, 17, TX, false);
        t.setBackground(Ui.feld());
        t.setPadding(dp(14), dp(14), dp(14), dp(14));
        t.setClickable(true);
        return t;
    }

    AlertDialog.Builder dialog() { return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert); }

    // ------------------------------------------------------------------ Bilder
    static Bitmap laden(File f, int max) {
        try {
            BitmapFactoryHelper h = new BitmapFactoryHelper();
            return h.lade(f, max);
        } catch (Throwable t) { return null; }
    }

    static class BitmapFactoryHelper {
        Bitmap lade(File f, int max) throws Exception {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= max || o.outHeight / (s * 2) >= max) s *= 2;
            o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap b = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (b == null) return null;
            int grad = 0;
            try {
                int ori = new ExifInterface(f.getAbsolutePath()).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
                if (ori == ExifInterface.ORIENTATION_ROTATE_90) grad = 90;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_180) grad = 180;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_270) grad = 270;
            } catch (Throwable ignored) { }
            if (grad != 0) {
                Matrix m = new Matrix(); m.postRotate(grad);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            }
            return b;
        }
    }

    void bild(final ImageView v, final File f, final int px) {
        final String key = f.getAbsolutePath() + "#" + px + "#" + f.lastModified();
        Bitmap b = cache.get(key);
        v.setTag(key);
        if (b != null) { v.setImageBitmap(b); return; }
        v.setImageDrawable(null);
        bg.execute(() -> {
            final Bitmap r = laden(f, px);
            if (r == null) return;
            cache.put(key, r);
            runOnUiThread(() -> { if (key.equals(v.getTag())) v.setImageBitmap(r); });
        });
    }

    /** Bild aus Galerie in eine eigene Datei kopieren (verkleinert, richtig gedreht). */
    boolean importiere(Uri u, File ziel, boolean png, int max) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(u)) { android.graphics.BitmapFactory.decodeStream(in, null, o); }
            int s = 1;
            while (o.outWidth / (s * 2) >= max || o.outHeight / (s * 2) >= max) s *= 2;
            o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap b;
            try (InputStream in = getContentResolver().openInputStream(u)) { b = android.graphics.BitmapFactory.decodeStream(in, null, o); }
            if (b == null) return false;
            int grad = 0;
            try (InputStream in = getContentResolver().openInputStream(u)) {
                int ori = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
                if (ori == ExifInterface.ORIENTATION_ROTATE_90) grad = 90;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_180) grad = 180;
                else if (ori == ExifInterface.ORIENTATION_ROTATE_270) grad = 270;
            } catch (Throwable ignored) { }
            if (grad != 0) {
                Matrix m = new Matrix(); m.postRotate(grad);
                b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            }
            try (FileOutputStream out = new FileOutputStream(ziel)) {
                b.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 92, out);
            }
            return true;
        } catch (Throwable t) { return false; }
    }

    File designDatei(String name) { return new File(new File(Store.dir, "design"), name); }

    Uri fpUri(File f) { return FileProvider.getUriForFile(this, FP, f); }

    // ------------------------------------------------------------------ Termine
    void tabTermine() {
        final long tag = gewaehlterTag;
        LinearLayout c = spalte(fmt("EEEE, d. MMMM", tag), "Termine");

        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        TextView zu = knopf(this, "‹", PN, LN, TX, 20);
        TextView vor = knopf(this, "›", PN, LN, TX, 20);
        TextView dat = knopf(this, "Datum wählen", PN, LN, EM2, 13);
        zu.setOnClickListener(v -> { gewaehlterTag = tagPlus(tag, -7); tabTermine(); });
        vor.setOnClickListener(v -> { gewaehlterTag = tagPlus(tag, 7); tabTermine(); });
        dat.setOnClickListener(v -> {
            Calendar k = kal(tag);
            new DatePickerDialog(this, android.R.style.Theme_DeviceDefault_Dialog_Alert, (dp, y, m, d) -> {
                Calendar n = Calendar.getInstance(); n.set(y, m, d, 0, 0, 0); n.set(Calendar.MILLISECOND, 0);
                gewaehlterTag = n.getTimeInMillis(); tabTermine();
            }, k.get(Calendar.YEAR), k.get(Calendar.MONTH), k.get(Calendar.DAY_OF_MONTH)).show();
        });
        nav.addView(zu, new LinearLayout.LayoutParams(dp(54), dp(48)));
        nav.addView(dat, weight(1f, 48, 8));
        nav.addView(vor, new LinearLayout.LayoutParams(dp(54), dp(48)));
        c.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        c.addView(raum(12));

        // Wochenleiste
        Calendar k = kal(tag);
        int diff = (k.get(Calendar.DAY_OF_WEEK) + 5) % 7; // Montag = 0
        long mo = tagPlus(tag, -diff);
        LinearLayout leiste = new LinearLayout(this);
        String[] wt = {"MO", "DI", "MI", "DO", "FR", "SA", "SO"};
        for (int i = 0; i < 7; i++) {
            final long d = tagPlus(mo, i);
            boolean sel = d == tag;
            boolean hat = !Store.termine(d, tagPlus(d, 1)).isEmpty();
            LinearLayout z = new LinearLayout(this);
            z.setOrientation(LinearLayout.VERTICAL);
            z.setGravity(Gravity.CENTER);
            z.setPadding(0, dp(10), 0, dp(10));
            z.setBackground(sel ? Ui.voll(EM) : new Ui.Cut(PN, LN, 1, 8));
            z.addView(tv(this, wt[i], 11, sel ? DUNKELGOLD : GR, true));
            TextView n = tv(this, String.valueOf(kal(d).get(Calendar.DAY_OF_MONTH)), 19, sel ? DUNKELGOLD : TX, true);
            n.setPadding(0, dp(4), 0, dp(2));
            z.addView(n);
            z.addView(tv(this, hat ? "●" : " ", 8, sel ? DUNKELGOLD : EM2, false));
            z.setOnClickListener(v -> { gewaehlterTag = d; tabTermine(); });
            leiste.addView(z, weight(1f, -2, 2));
        }
        c.addView(leiste, new LinearLayout.LayoutParams(-1, -2));
        c.addView(raum(18));

        List<JSONObject> liste = Store.termine(tag, tagPlus(tag, 1));
        long jetzt = System.currentTimeMillis();
        boolean hotVergeben = false;
        double summe = 0; int minuten = 0;
        for (JSONObject t : liste) {
            long ende = t.optLong("start") + t.optInt("dauer", 60) * 60000L;
            boolean hot = !hotVergeben && ende >= jetzt;
            if (hot) hotVergeben = true;
            c.addView(terminKarte(t, hot), lp(-1, -2, 0, 0, 0, 12));
            summe += t.optDouble("preis", 0); minuten += t.optInt("dauer", 60);
        }
        if (liste.isEmpty()) {
            LinearLayout leer = new LinearLayout(this);
            leer.setOrientation(LinearLayout.VERTICAL);
            leer.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView e = new ImageView(this);
            e.setImageDrawable(new Ui.Logo()); e.setAlpha(0.4f);
            leer.addView(e, new LinearLayout.LayoutParams(dp(150), dp(165)));
            TextView t = tv(this, "Keine Termine an diesem Tag", 16, GR, false);
            t.setPadding(0, dp(12), 0, 0);
            leer.addView(t);
            c.addView(leer, lp(-1, -2, 0, 30, 0, 0));
        } else {
            LinearLayout s = new LinearLayout(this);
            s.setGravity(Gravity.CENTER_VERTICAL);
            s.setPadding(dp(16), dp(14), dp(16), dp(14));
            s.setBackground(Ui.karte());
            LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL);
            l.addView(tv(this, "HEUTE ZUSAMMEN".replace("HEUTE", tag == tagStart(jetzt) ? "HEUTE" : "AN DIESEM TAG"), 11, GR, true));
            TextView sum = tv(this, eur(summe), 26, EM2, true); sum.setPadding(0, dp(4), 0, 0);
            l.addView(sum);
            s.addView(l, new LinearLayout.LayoutParams(0, -2, 1f));
            s.addView(tv(this, liste.size() + (liste.size() == 1 ? " Termin" : " Termine") + " · " + dauerText(minuten), 14, GR, false));
            c.addView(s, lp(-1, -2, 0, 4, 0, 90));
        }
        zeige(alsSeite(c), true);
    }

    LinearLayout.LayoutParams weight(float w, int hDp, int rand) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, hDp < 0 ? -2 : dp(hDp), w);
        p.setMargins(dp(rand), 0, dp(rand), 0);
        return p;
    }

    View terminKarte(final JSONObject t, boolean hot) {
        LinearLayout z = new LinearLayout(this);
        z.setGravity(Gravity.CENTER_VERTICAL);
        z.setPadding(dp(16), dp(14), dp(16), dp(14));
        z.setBackground(hot ? Ui.karteHot() : Ui.karte());
        LinearLayout zeit = new LinearLayout(this); zeit.setOrientation(LinearLayout.VERTICAL);
        zeit.addView(tv(this, fmt("HH:mm", t.optLong("start")), 24, hot ? EM2 : TX, true));
        TextView d = tv(this, dauerText(t.optInt("dauer", 60)), 13, GR, false); d.setPadding(0, dp(4), 0, 0);
        zeit.addView(d);
        z.addView(zeit, new LinearLayout.LayoutParams(dp(78), -2));
        View tr = new View(this); tr.setBackgroundColor(hot ? EM : LN);
        z.addView(tr, lp(dp(2), dp(46), 0, 0, 14, 0));
        LinearLayout mitte = new LinearLayout(this); mitte.setOrientation(LinearLayout.VERTICAL);
        TextView n = tv(this, Store.kundenName(t), 19, TX, true); n.setMaxLines(1); n.setEllipsize(TextUtils.TruncateAt.END);
        mitte.addView(n);
        String sub = t.optString("motiv");
        if (t.optString("stelle").length() > 0) sub += (sub.length() > 0 ? " · " : "") + t.optString("stelle");
        TextView s = tv(this, sub.length() > 0 ? sub : "Kein Motiv eingetragen", 14, GR, false); s.setMaxLines(1); s.setEllipsize(TextUtils.TruncateAt.END);
        s.setPadding(0, dp(4), 0, 0);
        mitte.addView(s);
        z.addView(mitte, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout rechts = new LinearLayout(this); rechts.setOrientation(LinearLayout.VERTICAL); rechts.setGravity(Gravity.END);
        if (t.optDouble("preis", 0) > 0) rechts.addView(tv(this, eur(t.optDouble("preis")), 17, EM2, true));
        rechts.addView(statusChip(t), lp(-2, -2, 0, 6, 0, 0));
        z.addView(rechts, new LinearLayout.LayoutParams(-2, -2));
        z.setOnClickListener(v -> terminSeite(t.optLong("id"), 0, 0));
        return z;
    }

    // ------------------------------------------------------------------ Termin ansehen / aendern
    void terminSeite(final long id, final long vorgabeStart, final long vorKunde) {
        final JSONObject alt = id != 0 ? Store.finde("termine", id) : null;
        final long[] kunde = {alt != null ? alt.optLong("kundeId") : vorKunde};
        final long[] start = {alt != null ? alt.optLong("start") : vorgabeStart};
        zurueck = () -> tabZeigen(0);
        LinearLayout c = spalte(id == 0 ? "Neu" : fmt("EEEE, d. MMMM", start[0]), id == 0 ? "Neuer Termin" : "Termin");

        final TextView kBtn = feldKnopf("");
        Runnable kText = () -> {
            JSONObject k = Store.finde("kunden", kunde[0]);
            kBtn.setText(k == null ? "Kunde wählen …" : k.optString("name"));
            kBtn.setTextColor(k == null ? EM2 : TX);
        };
        kText.run();
        kBtn.setOnClickListener(v -> kundeWaehlen(kid -> { kunde[0] = kid; kText.run(); }));
        feld(c, "Kunde", kBtn);

        LinearLayout dz = new LinearLayout(this);
        final TextView datBtn = feldKnopf(fmt("EEE, d. MMM yyyy", start[0]));
        final TextView zeitBtn = feldKnopf(fmt("HH:mm", start[0]) + " Uhr");
        datBtn.setOnClickListener(v -> {
            Calendar k = kal(start[0]);
            new DatePickerDialog(this, android.R.style.Theme_DeviceDefault_Dialog_Alert, (dp, y, m, d) -> {
                Calendar n = kal(start[0]); n.set(y, m, d);
                start[0] = n.getTimeInMillis(); datBtn.setText(fmt("EEE, d. MMM yyyy", start[0]));
            }, k.get(Calendar.YEAR), k.get(Calendar.MONTH), k.get(Calendar.DAY_OF_MONTH)).show();
        });
        zeitBtn.setOnClickListener(v -> {
            Calendar k = kal(start[0]);
            new TimePickerDialog(this, android.R.style.Theme_DeviceDefault_Dialog_Alert, (tp, h, m) -> {
                Calendar n = kal(start[0]); n.set(Calendar.HOUR_OF_DAY, h); n.set(Calendar.MINUTE, m); n.set(Calendar.SECOND, 0);
                start[0] = n.getTimeInMillis(); zeitBtn.setText(fmt("HH:mm", start[0]) + " Uhr");
            }, k.get(Calendar.HOUR_OF_DAY), k.get(Calendar.MINUTE), true).show();
        });
        LinearLayout l1 = new LinearLayout(this); l1.setOrientation(LinearLayout.VERTICAL);
        feld(l1, "Datum", datBtn);
        LinearLayout l2 = new LinearLayout(this); l2.setOrientation(LinearLayout.VERTICAL);
        feld(l2, "Uhrzeit", zeitBtn);
        dz.addView(l1, weight(1.4f, -2, 0));
        dz.addView(l2, lp(0, -2, 10, 0, 0, 0)); ((LinearLayout.LayoutParams) l2.getLayoutParams()).weight = 1f;
        c.addView(dz, new LinearLayout.LayoutParams(-1, -2));

        double dh = alt != null ? alt.optInt("dauer", 120) / 60.0 : 2;
        final EditText dauer = eingabe("z. B. 2,5", String.valueOf(dh).replace(".0", "").replace('.', ','), InputType.TYPE_CLASS_TEXT | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED);
        dauer.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText preis = eingabe("z. B. 180", alt != null && alt.optDouble("preis", 0) > 0 ? String.valueOf(alt.optDouble("preis")).replace(".0", "").replace('.', ',') : "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        final EditText motiv = eingabe("z. B. Rose, feine Linien", alt != null ? alt.optString("motiv") : "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        final EditText stelle = eingabe("z. B. Unterarm links", alt != null ? alt.optString("stelle") : "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        feld(c, "Motiv", motiv);
        feld(c, "Körperstelle", stelle);
        LinearLayout dp2 = new LinearLayout(this);
        LinearLayout a = new LinearLayout(this); a.setOrientation(LinearLayout.VERTICAL); feld(a, "Dauer (Stunden)", dauer);
        LinearLayout b = new LinearLayout(this); b.setOrientation(LinearLayout.VERTICAL); feld(b, "Preis (€)", preis);
        dp2.addView(a, weight(1f, -2, 0));
        dp2.addView(b, lp(0, -2, 10, 0, 0, 0)); ((LinearLayout.LayoutParams) b.getLayoutParams()).weight = 1f;
        c.addView(dp2, new LinearLayout.LayoutParams(-1, -2));

        final EditText anz = eingabe("z. B. 50", alt != null && alt.optDouble("anzahlung", 0) > 0 ? String.valueOf(alt.optDouble("anzahlung")).replace(".0", "").replace('.', ',') : "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        feld(c, "Anzahlung (€)", anz);
        final int[] stat = {alt != null && "anfrage".equals(alt.optString("status")) ? 1 : 0};
        final int[] bez = {alt != null && alt.optBoolean("bezahlt") ? 1 : 0};
        c.addView(tv(this, "STATUS", 11, GR, true), lp(-2, -2, 2, 14, 0, 6));
        c.addView(segment(new String[]{"Bestätigt", "Anfrage"}, stat, null), new LinearLayout.LayoutParams(-1, -2));
        c.addView(tv(this, "ZAHLUNG", 11, GR, true), lp(-2, -2, 2, 14, 0, 6));
        c.addView(segment(new String[]{"Offen", "Bezahlt"}, bez, null), new LinearLayout.LayoutParams(-1, -2));

        final long[] gespeichert = {id};
        class Sp {
            long tu() {
                if (kunde[0] == 0) { toast("Bitte zuerst einen Kunden wählen"); return 0; }
                try {
                    JSONObject t = gespeichert[0] != 0 ? Store.finde("termine", gespeichert[0]) : new JSONObject();
                    if (gespeichert[0] == 0) { gespeichert[0] = Store.neueId(); t.put("id", gespeichert[0]); Store.arr("termine").put(t); }
                    t.put("kundeId", kunde[0]);
                    t.put("start", start[0]);
                    t.put("dauer", Math.max(5, (int) Math.round(zahl(dauer.getText().toString()) * 60)));
                    t.put("motiv", motiv.getText().toString().trim());
                    t.put("stelle", stelle.getText().toString().trim());
                    t.put("preis", zahl(preis.getText().toString()));
                    t.put("anzahlung", zahl(anz.getText().toString()));
                    t.put("status", stat[0] == 1 ? "anfrage" : "bestaetigt");
                    t.put("bezahlt", bez[0] == 1);
                    for (JSONObject f : Store.fotosVonTermin(t.optLong("id"))) f.put("kundeId", kunde[0]);
                    Store.save();
                    gewaehlterTag = tagStart(start[0]);
                    return gespeichert[0];
                } catch (Throwable e) { toast("Speichern ging nicht"); return 0; }
            }
        }
        final Sp sp2 = new Sp();

        c.addView(raum(18));
        TextView sBtn = knopf(this, "Speichern", EM, 0, TX, 16);
        sBtn.setOnClickListener(v -> { if (sp2.tu() != 0) { toast("Gespeichert"); tabZeigen(0); } });
        c.addView(sBtn, new LinearLayout.LayoutParams(-1, -2));
        TextView wBtn = knopf(this, "WhatsApp-Erinnerung", 0, GRUEN, GRUEN, 16);
        wBtn.setOnClickListener(v -> { long i2 = sp2.tu(); if (i2 != 0) whatsapp(Store.finde("termine", i2)); });
        c.addView(wBtn, lp(-1, -2, 0, 12, 0, 0));

        if (id != 0) {
            TextView ft = tv(this, "FOTOS NACH DEM STECHEN", 12, EM, true);
            c.addView(ft, lp(-2, -2, 0, 30, 0, 12));
            c.addView(fotoGitter(Store.fotosVonTermin(id)), new LinearLayout.LayoutParams(-1, -2));
            LinearLayout fz = new LinearLayout(this);
            TextView fk = knopf(this, "Foto machen", PN, LN, TX, 14);
            fk.setOnClickListener(v -> { if (sp2.tu() != 0) fotoAufnehmen(gespeichert[0]); });
            TextView fg = knopf(this, "Aus Galerie", PN, LN, TX, 14);
            fg.setOnClickListener(v -> { if (sp2.tu() != 0) galerieFotos(gespeichert[0]); });
            fz.addView(fk, weight(1f, -2, 0)); fz.addView(fg, lp(0, -2, 10, 0, 0, 0)); ((LinearLayout.LayoutParams) fg.getLayoutParams()).weight = 1f;
            c.addView(fz, lp(-1, -2, 0, 12, 0, 0));

            TextView dg = knopf(this, "Design auf Haut legen", 0, EM, EM2, 16);
            dg.setOnClickListener(v -> { if (sp2.tu() != 0) { designTermin = gespeichert[0]; tab = 2; navMarkieren(); tabDesign(); } });
            c.addView(dg, lp(-1, -2, 0, 22, 0, 0));

            TextView del = tv(this, "Termin löschen", 14, GR, false);
            del.setGravity(Gravity.CENTER); del.setPadding(0, dp(24), 0, dp(10));
            del.setOnClickListener(v -> dialog().setTitle("Termin löschen?").setMessage("Der Termin und seine Fotos werden gelöscht.")
                    .setPositiveButton("Löschen", (d, w) -> { Store.loescheTermin(id); tabZeigen(0); })
                    .setNegativeButton("Abbrechen", null).show());
            c.addView(del, new LinearLayout.LayoutParams(-1, -2));
        }
        zeige(alsSeite(c), true);
    }

    void kundeWaehlen(final MitId cb) {
        final List<JSONObject> ks = Store.kundenSortiert();
        String[] items = new String[ks.size() + 1];
        items[0] = "+ Neuer Kunde";
        for (int i = 0; i < ks.size(); i++) items[i + 1] = ks.get(i).optString("name");
        dialog().setTitle("Kunde wählen").setItems(items, (d, w) -> {
            if (w == 0) neuerKundeDialog(cb);
            else cb.los(ks.get(w - 1).optLong("id"));
        }).show();
    }

    void neuerKundeDialog(final MitId cb) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText n = eingabe("Name", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        final EditText t = eingabe("Handynummer (für WhatsApp)", "", InputType.TYPE_CLASS_PHONE);
        l.addView(n, lp(-1, -2, 0, 0, 0, 10)); l.addView(t, new LinearLayout.LayoutParams(-1, -2));
        dialog().setTitle("Neuer Kunde").setView(l).setPositiveButton("Anlegen", (d, w) -> {
            String name = n.getText().toString().trim();
            if (name.isEmpty()) { toast("Name fehlt"); return; }
            try {
                JSONObject k = new JSONObject();
                k.put("id", Store.neueId()); k.put("name", name); k.put("tel", t.getText().toString().trim()); k.put("notiz", "");
                Store.arr("kunden").put(k); Store.save();
                cb.los(k.optLong("id"));
            } catch (Throwable e) { toast("Kunde konnte nicht angelegt werden"); }
        }).setNegativeButton("Abbrechen", null).show();
    }

    // ------------------------------------------------------------------ WhatsApp
    static String telNormal(String tel) {
        if (tel == null) return "";
        String s = tel.trim().replaceAll("[^0-9+]", "");
        if (s.startsWith("00")) s = s.substring(2);
        else if (s.startsWith("+")) s = s.substring(1);
        else if (s.startsWith("0")) s = "49" + s.substring(1);
        return s.replaceAll("[^0-9]", "");
    }

    void whatsapp(JSONObject t) {
        if (t == null) return;
        JSONObject k = Store.finde("kunden", t.optLong("kundeId"));
        String name = k == null ? "" : k.optString("name");
        String vor = name.contains(" ") ? name.substring(0, name.indexOf(' ')) : name;
        String text = sp.getString("wa", WA_STANDARD)
                .replace("{name}", vor).replace("{datum}", fmt("EEEE, d. MMMM", t.optLong("start"))).replace("{zeit}", fmt("HH:mm", t.optLong("start")));
        String nr = telNormal(k == null ? "" : k.optString("tel"));
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + nr + "?text=" + Uri.encode(text)));
        try { i.setPackage("com.whatsapp"); startActivity(i); return; } catch (Throwable ignored) { }
        try { i.setPackage("com.whatsapp.w4b"); startActivity(i); return; } catch (Throwable ignored) { }
        try { i.setPackage(null); startActivity(i); } catch (Throwable e) { toast("WhatsApp konnte nicht geöffnet werden"); }
    }

    // ------------------------------------------------------------------ Fotos
    View fotoGitter(List<JSONObject> fotos) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        int zelle = (getResources().getDisplayMetrics().widthPixels - dp(40) - dp(16)) / 3;
        LinearLayout reihe = null;
        for (int i = 0; i < fotos.size(); i++) {
            if (i % 3 == 0) {
                reihe = new LinearLayout(this);
                g.addView(reihe, lp(-1, -2, 0, 0, 0, 8));
            }
            final JSONObject f = fotos.get(i);
            FrameLayout fl = new FrameLayout(this);
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setBackgroundColor(PN);
            fl.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            if ("design".equals(f.optString("art"))) {
                TextView m = tv(this, "ENTWURF", 9, TX, true);
                m.setBackgroundColor(EM); m.setPadding(dp(5), dp(3), dp(5), dp(3));
                fl.addView(m, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
            }
            bild(iv, Store.fotoDatei(f), zelle);
            fl.setOnClickListener(v -> fotoAnsicht(f));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(zelle, zelle);
            p.setMargins(0, 0, i % 3 == 2 ? 0 : dp(8), 0);
            reihe.addView(fl, p);
        }
        if (fotos.isEmpty()) {
            LinearLayout l = new LinearLayout(this);
            l.setGravity(Gravity.CENTER_VERTICAL);
            l.setPadding(dp(14), dp(14), dp(14), dp(14));
            l.setBackground(Ui.karte());
            ImageView e = new ImageView(this); e.setImageDrawable(new Ui.Logo()); e.setAlpha(0.4f);
            l.addView(e, lp(dp(34), dp(38), 0, 0, 14, 0));
            l.addView(tv(this, "Noch keine Fotos", 15, GR, false));
            g.addView(l, new LinearLayout.LayoutParams(-1, -2));
        }
        return g;
    }

    void fotoAnsicht(final JSONObject f) {
        final Dialog d = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(0xFF000000);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        l.addView(iv, new LinearLayout.LayoutParams(-1, 0, 1f));
        bild(iv, Store.fotoDatei(f), 1800);
        LinearLayout r = new LinearLayout(this);
        r.setPadding(dp(14), dp(10), dp(14), dp(14));
        TextView te = knopf(this, "Teilen", PN, LN, TX, 14);
        TextView lo = knopf(this, "Löschen", PN, LN, EM2, 14);
        TextView zu = knopf(this, "Schließen", EM, 0, TX, 14);
        te.setOnClickListener(v -> teilen(Store.fotoDatei(f)));
        lo.setOnClickListener(v -> dialog().setTitle("Foto löschen?").setPositiveButton("Löschen", (x, w) -> {
            Store.loescheFoto(f.optLong("id")); d.dismiss();
            long tid = f.optLong("terminId");
            if (tid != 0 && Store.finde("termine", tid) != null) terminSeite(tid, 0, 0); else tabZeigen(tab);
        }).setNegativeButton("Abbrechen", null).show());
        zu.setOnClickListener(v -> d.dismiss());
        r.addView(te, weight(1f, -2, 4)); r.addView(lo, weight(1f, -2, 4)); r.addView(zu, weight(1f, -2, 4));
        l.addView(r, new LinearLayout.LayoutParams(-1, -2));
        d.setContentView(l);
        d.show();
    }

    void teilen(File datei) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/jpeg");
            i.putExtra(Intent.EXTRA_STREAM, fpUri(datei));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Teilen"));
        } catch (Throwable t) { toast("Teilen ging nicht"); }
    }

    void fotoEintragen(long terminId, File datei, String art) {
        try {
            JSONObject t = Store.finde("termine", terminId);
            JSONObject f = new JSONObject();
            f.put("id", Store.neueId()); f.put("terminId", terminId);
            f.put("kundeId", t == null ? 0 : t.optLong("kundeId"));
            f.put("datei", datei.getName()); f.put("art", art); f.put("zeit", System.currentTimeMillis());
            Store.arr("fotos").put(f); Store.save();
        } catch (Throwable ignored) { }
    }

    void fotoAufnehmen(long terminId) {
        try {
            File f = new File(new File(Store.dir, "fotos"), "f" + Store.neueId() + ".jpg");
            sp.edit().putLong("camTermin", terminId).putString("camDatei", f.getAbsolutePath()).apply();
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, fpUri(f));
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(i, R_FOTO);
        } catch (Throwable t) { toast("Kamera konnte nicht geöffnet werden"); }
    }

    void galerieFotos(long terminId) {
        sp.edit().putLong("galTermin", terminId).apply();
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(Intent.createChooser(i, "Fotos wählen"), R_GALERIE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK) return;
        if (req == R_FOTO) {
            final long tid = sp.getLong("camTermin", 0);
            File f = new File(sp.getString("camDatei", "-"));
            if (f.exists() && f.length() > 0) { fotoEintragen(tid, f, "foto"); toast("Foto gespeichert"); }
            if (Store.finde("termine", tid) != null) terminSeite(tid, 0, 0);
        } else if (req == R_GALERIE) {
            final long tid = sp.getLong("galTermin", 0);
            final List<Uri> uris = new ArrayList<>();
            if (data != null && data.getClipData() != null) {
                ClipData cd = data.getClipData();
                for (int i = 0; i < cd.getItemCount(); i++) uris.add(cd.getItemAt(i).getUri());
            } else if (data != null && data.getData() != null) uris.add(data.getData());
            bg.execute(() -> {
                int n = 0;
                for (Uri u : uris) {
                    File f = new File(new File(Store.dir, "fotos"), "f" + Store.neueId() + ".jpg");
                    if (importiere(u, f, false, 2600)) { fotoEintragen(tid, f, "foto"); n++; }
                }
                final int fertig = n;
                runOnUiThread(() -> { toast(fertig + " Foto(s) gespeichert"); if (Store.finde("termine", tid) != null) terminSeite(tid, 0, 0); });
            });
        } else if (req == R_ARM_GAL && data != null && data.getData() != null) {
            sp.edit().remove("koerperInfo").apply();
            final Uri u = data.getData();
            bg.execute(() -> {
                final boolean ok = importiere(u, designDatei("arm.jpg"), false, 2000);
                runOnUiThread(() -> { if (!ok) toast("Bild konnte nicht gelesen werden"); tab = 2; navMarkieren(); tabDesign(); });
            });
        } else if (req == R_ARM_CAM) {
            sp.edit().remove("koerperInfo").apply();
            tab = 2; navMarkieren(); tabDesign();
        } else if (req == R_MOTIV_PLUS && data != null && data.getData() != null) {
            final Uri u = data.getData();
            bg.execute(() -> {
                File f = designDatei("extra.png");
                final boolean ok = importiere(u, f, true, 1600);
                final Bitmap b = ok ? laden(f, 1400) : null;
                runOnUiThread(() -> {
                    if (b != null && aktDv != null) { aktDv.teilHinzu(b); toast("Motiv hinzugefügt"); }
                    else toast("Bild konnte nicht gelesen werden");
                });
            });
        } else if (req == R_MOTIV && data != null && data.getData() != null) {
            motivImportieren(data.getData());
        } else if (req == R_VORLAGE && data != null) {
            final List<Uri> us = new ArrayList<>();
            if (data.getClipData() != null) for (int i = 0; i < data.getClipData().getItemCount(); i++) us.add(data.getClipData().getItemAt(i).getUri());
            else if (data.getData() != null) us.add(data.getData());
            bg.execute(() -> {
                int ok = 0;
                for (Uri u : us) if (importiere(u, new File(vorlagenDir(), "v_" + System.nanoTime() + ".png"), true, 1400)) ok++;
                final int n = ok;
                runOnUiThread(() -> { toast(n + " Vorlage" + (n == 1 ? "" : "n") + " hinzugefügt"); if (vorlagenNeu != null) vorlagenNeu.run(); });
            });
        }
    }

    // ------------------------------------------------------------------ Vorlagen-Bibliothek
    Runnable vorlagenNeu;

    File vorlagenDir() {
        File d = new File(getFilesDir(), "vorlagen");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Speichert ein Motiv (zugeschnitten auf den sichtbaren Teil) in der Bibliothek. */
    void vorlageSpeichern(final Bitmap b) {
        bg.execute(() -> {
            try {
                Bitmap z = beschneiden(b);
                try (FileOutputStream o = new FileOutputStream(new File(vorlagenDir(), "v_" + System.nanoTime() + ".png"))) { z.compress(Bitmap.CompressFormat.PNG, 100, o); }
                runOnUiThread(() -> toast("In der Bibliothek gespeichert"));
            } catch (Throwable t) { runOnUiThread(() -> toast("Speichern ging nicht")); }
        });
    }

    static Bitmap beschneiden(Bitmap b) {
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) if ((px[y * w + x] >>> 24) > 10) {
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y;
        }
        if (x1 < 0) return b;
        return Bitmap.createBitmap(b, x0, y0, x1 - x0 + 1, y1 - y0 + 1);
    }

    /**
     * Bibliothek als Vollbild-Fenster. wahl != null: Tippen wählt die Vorlage aus (Werkstatt).
     * wahl == null: Verwaltung (als Motiv wählen oder löschen).
     */
    void vorlagenDialog(final java.util.function.Consumer<File> wahl) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setBackgroundColor(BG);
        w.setPadding(dp(16), dp(34), dp(16), dp(12));
        LinearLayout kopf = new LinearLayout(this);
        kopf.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout kt = new LinearLayout(this); kt.setOrientation(LinearLayout.VERTICAL);
        kt.addView(tv(this, "TIPPEN = GROSS ANSEHEN", 11, EM, true));
        kt.addView(tv(this, "Vorlagen", 28, TX, true));
        kopf.addView(kt, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView zu = knopf(this, "Schließen", PN, LN, TX, 13);
        zu.setOnClickListener(v -> dlg.dismiss());
        kopf.addView(zu, new LinearLayout.LayoutParams(dp(112), -2));
        w.addView(kopf, new LinearLayout.LayoutParams(-1, -2));
        TextView neu = knopf(this, "Aus der Galerie hinzufügen", EM, 0, TX, 14);
        neu.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT); i.setType("image/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(Intent.createChooser(i, "Bilder für die Bibliothek wählen"), R_VORLAGE);
        });
        w.addView(neu, lp(-1, -2, 0, 12, 0, 0));
        final LinearLayout raster = new LinearLayout(this);
        raster.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(raster);
        w.addView(sv, lp(-1, 0, 0, 12, 0, 0));
        ((LinearLayout.LayoutParams) sv.getLayoutParams()).weight = 1f;
        final Runnable fuellen = () -> {
            raster.removeAllViews();
            File[] fs = vorlagenDir().listFiles();
            if (fs == null || fs.length == 0) {
                raster.addView(tv(this, "Noch leer. Oben Bilder aus der Galerie hinzufügen, oder in der Werkstatt ein Teil wählen und „Als Vorlage“ tippen.", 15, GR, false));
                return;
            }
            java.util.Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            LinearLayout reihe = null;
            for (int i = 0; i < fs.length; i++) {
                if (i % 2 == 0) { reihe = new LinearLayout(this); raster.addView(reihe, lp(-1, -2, 0, 0, 0, 8)); }
                final File f = fs[i];
                FrameLayout fl = new FrameLayout(this);
                fl.setBackgroundColor(0xFFE9E5DA);
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setPadding(dp(6), dp(6), dp(6), dp(6));
                fl.addView(iv, new FrameLayout.LayoutParams(-1, -1));
                bild(iv, f, dp(340));
                fl.setOnClickListener(v -> vorlageGross(f, wahl, dlg));
                fl.setOnLongClickListener(v -> {
                    dialog().setTitle("Vorlage löschen?")
                            .setPositiveButton("Löschen", (d, q) -> { f.delete(); if (vorlagenNeu != null) vorlagenNeu.run(); })
                            .setNegativeButton("Behalten", null).show();
                    return true;
                });
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(170), 1f);
                p.setMargins(0, 0, i % 2 == 1 ? 0 : dp(8), 0);
                reihe.addView(fl, p);
                if (i == fs.length - 1) for (int k = i % 2 + 1; k < 2; k++) {
                    View leer = new View(this);
                    LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, dp(170), 1f);
                    p2.setMargins(0, 0, 0, 0);
                    reihe.addView(leer, p2);
                }
            }
        };
        vorlagenNeu = fuellen;
        dlg.setOnDismissListener(d -> vorlagenNeu = null);
        fuellen.run();
        dlg.setContentView(w);
        dlg.show();
    }


    /** Zoombares Bild (Zwei-Finger-Zoom, Verschieben) fuer die Grossansicht. */
    static class ZoomBild extends ImageView {
        final Matrix m = new Matrix();
        final android.view.ScaleGestureDetector sg;
        float lx, ly; boolean init; float min = 1f;
        ZoomBild(Context c) {
            super(c);
            setScaleType(ScaleType.MATRIX);
            sg = new android.view.ScaleGestureDetector(c, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScale(android.view.ScaleGestureDetector d) {
                    float[] v = new float[9]; m.getValues(v);
                    float ziel = Math.max(min, Math.min(min * 8f, v[Matrix.MSCALE_X] * d.getScaleFactor()));
                    float f = ziel / v[Matrix.MSCALE_X];
                    m.postScale(f, f, d.getFocusX(), d.getFocusY());
                    setImageMatrix(m); return true;
                }
            });
        }
        void passen() {
            if (getDrawable() == null || getWidth() == 0) return;
            float dw = getDrawable().getIntrinsicWidth(), dh = getDrawable().getIntrinsicHeight();
            min = Math.min(getWidth() / dw, getHeight() / dh);
            m.reset(); m.postScale(min, min);
            m.postTranslate((getWidth() - dw * min) / 2f, (getHeight() - dh * min) / 2f);
            setImageMatrix(m); init = true;
        }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { super.onSizeChanged(w, h, ow, oh); passen(); }
        @Override public void setImageBitmap(Bitmap b) { super.setImageBitmap(b); init = false; post(this::passen); }
        @Override public boolean onTouchEvent(android.view.MotionEvent e) {
            sg.onTouchEvent(e);
            if (e.getPointerCount() == 1 && !sg.isInProgress()) {
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) { lx = e.getX(); ly = e.getY(); }
                else if (e.getActionMasked() == android.view.MotionEvent.ACTION_MOVE) {
                    m.postTranslate(e.getX() - lx, e.getY() - ly); lx = e.getX(); ly = e.getY(); setImageMatrix(m);
                }
            } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_POINTER_UP || e.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                int i = e.getActionIndex() == 0 ? 1 : 0;
                if (e.getPointerCount() > 1) { lx = e.getX(i); ly = e.getY(i); }
            }
            return true;
        }
    }

    /** Eine Vorlage gross ansehen (zoomen), dann einfuegen, als Motiv waehlen oder loeschen. */
    /** Fenster mit Reglern: Hintergrund nicht abdunkeln und unten anzeigen, damit man die Aenderung sieht. */
    android.app.AlertDialog heller(android.app.AlertDialog d) {
        try {
            android.view.Window w = d.getWindow();
            w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setGravity(Gravity.BOTTOM);
            android.view.WindowManager.LayoutParams lp = w.getAttributes();
            lp.y = dp(8);
            w.setAttributes(lp);
        } catch (Throwable t) { }
        return d;
    }

    /** Das fertige Design gross ansehen, ohne Rahmen und Griffe; mit zwei Fingern zoomen. */
    void designVorschau(DesignView dv) {
        final Bitmap b;
        try { b = dv.rendern(); } catch (Throwable t) { toast("Vorschau ging nicht"); return; }
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setBackgroundColor(0xFF000000);
        ZoomBild zb = new ZoomBild(this);
        zb.setImageBitmap(b);
        w.addView(zb, new LinearLayout.LayoutParams(-1, 0, 1f));
        LinearLayout leiste = new LinearLayout(this);
        leiste.setBackgroundColor(BG);
        leiste.setPadding(dp(12), dp(10), dp(12), dp(14));
        TextView zu = knopf(this, "Zurück zum Bearbeiten", EM, 0, TX, 14);
        leiste.addView(zu, weight(1f, -2, 0));
        w.addView(leiste, new LinearLayout.LayoutParams(-1, -2));
        zu.setOnClickListener(v -> dlg.dismiss());
        dlg.setContentView(w);
        dlg.show();
    }

    void vorlageGross(final File f, final java.util.function.Consumer<File> wahl, final Dialog liste) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setBackgroundColor(0xFFE9E5DA);
        final ZoomBild zb = new ZoomBild(this);
        w.addView(zb, new LinearLayout.LayoutParams(-1, 0, 1f));
        bg.execute(() -> {
            final Bitmap b = laden(f, 2000);
            runOnUiThread(() -> { if (b != null) zb.setImageBitmap(b); });
        });
        LinearLayout leiste = new LinearLayout(this);
        leiste.setBackgroundColor(BG);
        leiste.setPadding(dp(12), dp(10), dp(12), dp(14));
        TextView ok = knopf(this, wahl != null ? "Einfügen" : "Als Motiv wählen", EM, 0, TX, 14);
        TextView lo = knopf(this, "Löschen", PN, LN, EM2, 14);
        TextView zu = knopf(this, "Zurück", PN, LN, TX, 14);
        leiste.addView(zu, weight(1f, -2, 4)); leiste.addView(lo, weight(1f, -2, 4)); leiste.addView(ok, weight(1.4f, -2, 0));
        w.addView(leiste, new LinearLayout.LayoutParams(-1, -2));
        zu.setOnClickListener(v -> dlg.dismiss());
        lo.setOnClickListener(v -> dialog().setTitle("Vorlage löschen?")
                .setPositiveButton("Löschen", (d, q) -> { f.delete(); dlg.dismiss(); if (vorlagenNeu != null) vorlagenNeu.run(); })
                .setNegativeButton("Behalten", null).show());
        ok.setOnClickListener(v -> {
            if (wahl != null) { dlg.dismiss(); liste.dismiss(); wahl.accept(f); return; }
            bg.execute(() -> {
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(f);
                    try (FileOutputStream o = new FileOutputStream(designDatei("motiv.png"))) {
                        byte[] buf = new byte[8192]; int n;
                        while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
                    } finally { in.close(); }
                    runOnUiThread(() -> { dlg.dismiss(); liste.dismiss(); toast("Als Motiv gewählt"); tab = 2; navMarkieren(); tabDesign(); });
                } catch (Throwable t) { runOnUiThread(() -> toast("Ging nicht")); }
            });
        });
        dlg.setContentView(w);
        dlg.show();
    }

    void motivImportieren(final Uri u) {
        bg.execute(() -> {
            final boolean ok = importiere(u, designDatei("motiv.png"), true, 1600);
            runOnUiThread(() -> {
                toast(ok ? "Motiv übernommen" : "Bild konnte nicht gelesen werden");
                tab = 2; navMarkieren(); tabDesign();
            });
        });
    }

    // ------------------------------------------------------------------ Kunden
    void tabKunden() {
        LinearLayout c = spalte(Store.liste("kunden").size() + " in der Kartei", "Kunden");
        final EditText such = eingabe("Suchen …", "", InputType.TYPE_CLASS_TEXT);
        c.addView(such, lp(-1, -2, 0, 0, 0, 14));
        final LinearLayout liste = new LinearLayout(this);
        liste.setOrientation(LinearLayout.VERTICAL);
        c.addView(liste, new LinearLayout.LayoutParams(-1, -2));
        final Runnable fuellen = () -> {
            liste.removeAllViews();
            String q = such.getText().toString().trim().toLowerCase(Locale.GERMAN);
            int n = 0;
            for (final JSONObject k : Store.kundenSortiert()) {
                if (!q.isEmpty() && !k.optString("name").toLowerCase(Locale.GERMAN).contains(q)) continue;
                n++;
                LinearLayout z = new LinearLayout(this);
                z.setGravity(Gravity.CENTER_VERTICAL);
                z.setPadding(dp(16), dp(14), dp(16), dp(14));
                z.setBackground(Ui.karte());
                LinearLayout m = new LinearLayout(this); m.setOrientation(LinearLayout.VERTICAL);
                m.addView(tv(this, k.optString("name"), 19, TX, true));
                String tel = k.optString("tel");
                TextView t = tv(this, tel.isEmpty() ? "Keine Nummer" : tel, 14, GR, false); t.setPadding(0, dp(4), 0, 0);
                m.addView(t);
                z.addView(m, new LinearLayout.LayoutParams(0, -2, 1f));
                int an = Store.termineVonKunde(k.optLong("id")).size();
                z.addView(tv(this, an + (an == 1 ? " Termin" : " Termine"), 14, EM2, true));
                z.setOnClickListener(v -> kundeSeite(k.optLong("id")));
                liste.addView(z, lp(-1, -2, 0, 0, 0, 12));
            }
            if (n == 0) liste.addView(tv(this, "Keine Kunden gefunden", 15, GR, false));
        };
        such.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c2) { }
            public void onTextChanged(CharSequence s, int a, int b, int c2) { fuellen.run(); }
            public void afterTextChanged(android.text.Editable e) { }
        });
        fuellen.run();
        c.addView(raum(90));
        zeige(mitPlus(alsSeite(c), () -> neuerKundeDialog(id -> kundeSeite(id))), true);
    }

    void kundeSeite(final long id) {
        final JSONObject k = Store.finde("kunden", id);
        if (k == null) { tabZeigen(1); return; }
        zurueck = () -> tabZeigen(1);
        tab = 1; navMarkieren();
        LinearLayout c = spalte("Kunde", k.optString("name"));
        final EditText n = eingabe("Name", k.optString("name"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        final EditText t = eingabe("Handynummer", k.optString("tel"), InputType.TYPE_CLASS_PHONE);
        final EditText no = eingabe("Notizen (z. B. Allergien, Wünsche)", k.optString("notiz"), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        no.setMinLines(3); no.setGravity(Gravity.TOP);
        feld(c, "Name", n); feld(c, "Handynummer", t); feld(c, "Notizen", no);
        TextView sBtn = knopf(this, "Speichern", EM, 0, TX, 16);
        sBtn.setOnClickListener(v -> {
            String name = n.getText().toString().trim();
            if (name.isEmpty()) { toast("Name fehlt"); return; }
            try { k.put("name", name); k.put("tel", t.getText().toString().trim()); k.put("notiz", no.getText().toString().trim()); Store.save(); toast("Gespeichert"); tabZeigen(1); }
            catch (Throwable e) { toast("Speichern ging nicht"); }
        });
        c.addView(sBtn, lp(-1, -2, 0, 20, 0, 0));
        TextView neu = knopf(this, "Neuer Termin für ihn", 0, EM, EM2, 15);
        neu.setOnClickListener(v -> terminSeite(0, tagStart(System.currentTimeMillis()) + 10 * 3600000L, id));
        c.addView(neu, lp(-1, -2, 0, 12, 0, 0));

        c.addView(tv(this, "TERMINE", 12, EM, true), lp(-2, -2, 0, 28, 0, 12));
        List<JSONObject> ts = Store.termineVonKunde(id);
        if (ts.isEmpty()) c.addView(tv(this, "Noch keine Termine", 15, GR, false));
        for (JSONObject tm : ts) {
            LinearLayout z = new LinearLayout(this);
            z.setGravity(Gravity.CENTER_VERTICAL);
            z.setPadding(dp(16), dp(12), dp(16), dp(12));
            z.setBackground(Ui.karte());
            LinearLayout m = new LinearLayout(this); m.setOrientation(LinearLayout.VERTICAL);
            m.addView(tv(this, fmt("EEE, d. MMM yyyy · HH:mm", tm.optLong("start")), 16, TX, true));
            TextView s = tv(this, tm.optString("motiv").isEmpty() ? "Kein Motiv" : tm.optString("motiv"), 14, GR, false); s.setPadding(0, dp(3), 0, 0);
            m.addView(s);
            z.addView(m, new LinearLayout.LayoutParams(0, -2, 1f));
            if (tm.optDouble("preis", 0) > 0) z.addView(tv(this, eur(tm.optDouble("preis")), 16, EM2, true));
            final long tid = tm.optLong("id");
            z.setOnClickListener(v -> terminSeite(tid, 0, 0));
            c.addView(z, lp(-1, -2, 0, 0, 0, 10));
        }
        c.addView(tv(this, "FOTOS", 12, EM, true), lp(-2, -2, 0, 24, 0, 12));
        c.addView(fotoGitter(Store.fotosVonKunde(id)), new LinearLayout.LayoutParams(-1, -2));

        TextView del = tv(this, "Kunde löschen", 14, GR, false);
        del.setGravity(Gravity.CENTER); del.setPadding(0, dp(28), 0, dp(10));
        del.setOnClickListener(v -> dialog().setTitle("Kunde löschen?").setMessage("Der Kunde, seine Termine und alle Fotos werden gelöscht.")
                .setPositiveButton("Löschen", (d, w) -> { Store.loescheKunde(id); tabZeigen(1); })
                .setNegativeButton("Abbrechen", null).show());
        c.addView(del, new LinearLayout.LayoutParams(-1, -2));
        zeige(alsSeite(c), true);
    }

    // ------------------------------------------------------------------ Design
    void tabDesign() {
        zurueck = null;
        LinearLayout c = spalte("Entwurf auf die Haut", "Design");
        c.addView(tv(this, "Motiv aus Gemini speichern oder dort auf „Teilen“ → Stichtag tippen. Dazu ein Foto von der Stelle, wo das Tattoo hin soll.", 14, GR, false), lp(-1, -2, 0, 0, 0, 16));

        // 1 Armfoto
        c.addView(schritt("1  ·  Foto der Körperstelle (Rücken, Arm, Bein …)", designDatei("arm.jpg"), false,
                "Foto machen", () -> {
                    try {
                        sp.edit().putLong("camTermin", 0).apply();
                        Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                        i.putExtra(MediaStore.EXTRA_OUTPUT, fpUri(designDatei("arm.jpg")));
                        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivityForResult(i, R_ARM_CAM);
                    } catch (Throwable t) { toast("Kamera konnte nicht geöffnet werden"); }
                },
                "Aus Galerie", () -> {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT); i.setType("image/*");
                    startActivityForResult(Intent.createChooser(i, "Foto der Körperstelle wählen"), R_ARM_GAL);
                }), lp(-1, -2, 0, 0, 0, 8));
        TextView kt = knopf(this, "Oder Körperteil-Vorlage wählen (Rücken, Arm, Bein, Kopf …)", PN, LN, EM2, 14);
        kt.setOnClickListener(v -> koerperteilDialog());
        c.addView(kt, lp(-1, -2, 0, 0, 0, 14));
        // 2 Motiv
        c.addView(schritt("2  ·  Motiv (das Design)", designDatei("motiv.png"), true,
                "Aus Galerie", () -> {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT); i.setType("image/*");
                    startActivityForResult(Intent.createChooser(i, "Motiv wählen"), R_MOTIV);
                }, null, null), lp(-1, -2, 0, 0, 0, 14));

        // 3 Termin
        LinearLayout z3 = new LinearLayout(this);
        z3.setOrientation(LinearLayout.VERTICAL);
        z3.setPadding(dp(16), dp(14), dp(16), dp(16));
        z3.setBackground(Ui.karte());
        z3.addView(tv(this, "3  ·  Termin (zum Ablegen)", 12, EM, true));
        JSONObject dt = designTermin != 0 ? Store.finde("termine", designTermin) : null;
        final TextView tb = feldKnopf(dt == null ? "Keiner – nur Bild erzeugen" : Store.kundenName(dt) + " · " + fmt("d. MMM, HH:mm", dt.optLong("start")));
        tb.setOnClickListener(v -> terminAuswahl(id -> { designTermin = id; tabDesign(); }));
        z3.addView(tb, lp(-1, -2, 0, 12, 0, 0));
        c.addView(z3, lp(-1, -2, 0, 0, 0, 18));

        boolean hatMotiv = designDatei("motiv.png").exists();
        TextView los = knopf(this, "Auf die Haut legen", hatMotiv ? EM : PN, hatMotiv ? 0 : LN, hatMotiv ? TX : GR, 16);
        los.setOnClickListener(v -> { if (designDatei("motiv.png").exists()) designEditor(false); else toast("Bitte zuerst ein Motiv wählen"); });
        c.addView(los, new LinearLayout.LayoutParams(-1, -2));
        TextView sk = knopf(this, "Nur skizzieren", 0, LN, TX, 15);
        sk.setOnClickListener(v -> designEditor(true));
        c.addView(sk, lp(-1, -2, 0, 12, 0, 0));
        TextView ws = knopf(this, "Tattoo-Werkstatt (Motive zusammenbauen)", 0, LN, EM2, 14);
        ws.setOnClickListener(v -> werkstattOeffnen());
        c.addView(ws, lp(-1, -2, 0, 12, 0, 0));
        TextView gd = knopf(this, "Gespeicherte Designs", PN, LN, TX, 14);
        gd.setOnClickListener(v -> designsSeite());
        c.addView(gd, lp(-1, -2, 0, 12, 0, 0));
        TextView vb = knopf(this, "Vorlagen-Bibliothek", PN, LN, EM2, 14);
        vb.setOnClickListener(v -> vorlagenDialog(null));
        c.addView(vb, lp(-1, -2, 0, 12, 0, 0));
        zeige(alsSeite(c), true);
    }


    // ------------------------------------------------------------------ Körperteil-Vorlagen
    // id, Beschriftung, Satz (null = nur ein Bild), Startbild (30-Grad-Schritte)
    static final String[][] KTEILE = {
        {"ganz_vorne", "Ganzer Körper vorne (Handrücken vorn)", "ganz", "0"}, {"ganz_hinten", "Ganzer Körper hinten (Handrücken vorn)", "ganz", "6"},
        {"ganz2_vorne", "Ganzer Körper vorne (Innenseite Arme)", "ganz2", "0"}, {"ganz2_hinten", "Ganzer Körper hinten (Innenseite Arme)", "ganz2", "6"},
        {"brust", "Brust / Bauch", null, "0"}, {"ruecken", "Rücken", null, "0"},
        {"arm_vorne", "Arm vorne (Innenseite)", "arm", "3"}, {"arm_hinten", "Arm hinten (Außenseite)", "arm", "9"},
        {"bein_vorne", "Bein vorne", "bein", "0"}, {"bein_hinten", "Bein hinten", "bein", "6"},
        {"kopf_vorne", "Kopf vorne", "kopf", "0"}, {"kopf_hinten", "Kopf hinten", "kopf", "6"}};
    static final String[] TON_NAME = {"Hell", "Mittel", "Dunkel"};
    static final int[] TON_MUL = {0xFFFFFF, 0xD9B88C, 0x8C664D};
    int hautTon = 0;

    static String koerperDatei(String id, String satz, int frame) {
        return satz == null ? "koerper_" + id + ".png" : "koerper_dreh_" + satz + "_" + ((frame % 12 + 12) % 12) + ".png";
    }

    /** Bild in Schritten von 15 Grad (u = 2) oder 30 Grad (u = 1); ungerade Nummern sind die Zwischenbilder. */
    static String koerperDateiH(String satz, int h, int u) {
        int n = 12 * u;
        h = ((h % n) + n) % n;
        if (u == 1) return koerperDatei(null, satz, h);
        return "koerper_dreh_" + satz + "_" + (h / 2) + (h % 2 == 1 ? "h" : "") + ".png";
    }

    Bitmap koerperAsset(String datei, int sample) {
        try (java.io.InputStream in = getAssets().open(datei)) {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable t) { return null; }
    }

    /** Rand ums Koerperbild: beim ganzen Koerper klein, damit er moeglichst gross im Editor steht. */
    static int koerperPad(String datei, int w, int h) {
        return Math.round(Math.max(w, h) * (datei != null && datei.contains("_ganz") ? 0.02f : 0.12f));
    }

    /** Koerperteil auf dunklen Grund legen, mit Rand und Hautton (immer gleiche Groesse pro Satz). */
    Bitmap koerperHintergrund(String datei, int ton) {
        Bitmap k = koerperAsset(datei, 1);
        if (k == null) return null;
        int pad = koerperPad(datei, k.getWidth(), k.getHeight());
        Bitmap o = Bitmap.createBitmap(k.getWidth() + 2 * pad, k.getHeight() + 2 * pad, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(o);
        cv.drawColor(0xFF2A2724);
        Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        pt.setColorFilter(new android.graphics.LightingColorFilter(0xFF000000 | TON_MUL[ton], 0));
        cv.drawBitmap(k, pad, pad, pt);
        return o;
    }

    void koerperteilDialog() {
        final LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12), dp(8), dp(12), dp(8));
        final TextView ton = knopf(this, "Hautton: " + TON_NAME[hautTon] + "  (tippen zum Wechseln)", PN, LN, TX, 13);
        box.addView(ton, lp(-1, -2, 0, 0, 0, 10));
        final LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        box.addView(grid, new LinearLayout.LayoutParams(-1, -2));
        final android.app.AlertDialog[] dlg = new android.app.AlertDialog[1];
        final Runnable[] fuellen = new Runnable[1];
        fuellen[0] = () -> {
            grid.removeAllViews();
            LinearLayout zeile = null;
            for (int i = 0; i < KTEILE.length; i++) {
                if (i % 2 == 0) {
                    zeile = new LinearLayout(this);
                    grid.addView(zeile, lp(-1, -2, 0, 0, 0, 10));
                }
                final String[] kt = KTEILE[i];
                LinearLayout zelle = new LinearLayout(this);
                zelle.setOrientation(LinearLayout.VERTICAL);
                zelle.setGravity(Gravity.CENTER_HORIZONTAL);
                zelle.setBackground(Ui.karte());
                zelle.setPadding(dp(6), dp(6), dp(6), dp(8));
                ImageView iv = new ImageView(this);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                Bitmap th = koerperAsset(koerperDatei(kt[0], kt[2], Integer.parseInt(kt[3])), 4);
                if (th != null) {
                    iv.setImageBitmap(th);
                    iv.setColorFilter(new android.graphics.LightingColorFilter(0xFF000000 | TON_MUL[hautTon], 0));
                }
                zelle.addView(iv, new LinearLayout.LayoutParams(-1, dp(130)));
                zelle.addView(tv(this, kt[1], 12, TX, false), lp(-2, -2, 0, 4, 0, 0));
                zelle.setOnClickListener(v -> { if (dlg[0] != null) dlg[0].dismiss(); koerperteilWaehlen(kt); });
                zeile.addView(zelle, new LinearLayout.LayoutParams(0, -2, 1f));
                if (i % 2 == 0) ((LinearLayout.LayoutParams) zelle.getLayoutParams()).rightMargin = dp(10);
            }
        };
        ton.setOnClickListener(v -> {
            hautTon = (hautTon + 1) % 3;
            ton.setText("Hautton: " + TON_NAME[hautTon] + "  (tippen zum Wechseln)");
            fuellen[0].run();
        });
        fuellen[0].run();
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        dlg[0] = dialog().setTitle("Körperteil wählen").setView(sv).setNegativeButton("Abbrechen", null).create();
        dlg[0].show();
    }

    /** Legt das Körperteil als Hintergrund-Foto ab (wie ein Foto der Körperstelle). */
    void koerperteilWaehlen(final String[] kt) {
        final int ton = hautTon;
        bg.execute(() -> {
            boolean ok = false;
            Bitmap o = koerperHintergrund(koerperDatei(kt[0], kt[2], Integer.parseInt(kt[3])), ton);
            if (o != null) {
                try (FileOutputStream fo = new FileOutputStream(designDatei("arm.jpg"))) {
                    ok = o.compress(Bitmap.CompressFormat.JPEG, 92, fo);
                } catch (Throwable t) { ok = false; }
                if (kt[2] != null) sp.edit().putString("koerperInfo", kt[2] + ";" + kt[3] + ";" + ton).putLong("koerperStempel", designDatei("arm.jpg").lastModified()).apply();
                else sp.edit().remove("koerperInfo").apply();
            }
            final boolean fin = ok;
            runOnUiThread(() -> { if (fin) tabDesign(); else toast("Körperteil konnte nicht geladen werden"); });
        });
    }

    /** 360-Grad-Ansicht: das Körperteil um sich selbst drehen (z. B. Arm von Innen- auf Außenseite). */
    void koerperDrehenDialog(final DesignView dv) {
        String info = sp.getString("koerperInfo", "");
        String[] z = info.split(";");
        if (z.length < 3) {
            // Nichts gemerkt: gleich hier fragen, was gedreht werden soll
            final String[] namen = {"Arm", "Bein", "Kopf", "Ganzer Körper (Handrücken vorn)", "Ganzer Körper (Innenseite Arme)"};
            final String[] saetze = {"arm", "bein", "kopf", "ganz", "ganz2"};
            final String[] start = {"3", "0", "0", "0", "0"};
            dialog().setTitle("Was soll sich drehen?").setItems(namen, (d, w) -> {
                sp.edit().putString("koerperInfo", saetze[w] + ";" + start[w] + ";" + hautTon).putLong("koerperStempel", designDatei("arm.jpg").lastModified()).apply();
                Bitmap o = koerperHintergrund(koerperDatei(null, saetze[w], Integer.parseInt(start[w])), hautTon);
                if (o != null) dv.armErsetzen(o);
                koerperDrehenDialog(dv);
            }).show();
            return;
        }
        final String satz = z[0]; final int ton = Integer.parseInt(z[2]);
        final int[] fr = {Integer.parseInt(z[1])};
        final LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(18), dp(10), dp(18), dp(6));
        final TextView grad = tv(this, (fr[0] * 30) + "°", 18, EM2, true);
        b.addView(grad);
        final SeekBar sb = new SeekBar(this);
        sb.setMax(11); sb.setProgress(fr[0]);
        sb.setProgressTintList(ColorStateList.valueOf(EM)); sb.setThumbTintList(ColorStateList.valueOf(TX));
        b.addView(sb, lp(-1, -2, 0, 8, 0, 8));
        final Runnable zeig = () -> {
            Bitmap o = koerperHintergrund(koerperDatei(null, satz, fr[0]), ton);
            if (o != null) { dv.armErsetzen(o); dv.wickelFrame(fr[0]); }
            grad.setText((fr[0] * 30) + "°");
            sp.edit().putString("koerperInfo", satz + ";" + fr[0] + ";" + ton).putLong("koerperStempel", designDatei("arm.jpg").lastModified()).apply();
        };
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { if (u && p != fr[0]) { fr[0] = p; zeig.run(); } }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        LinearLayout zz = new LinearLayout(this);
        TextView l = knopf(this, "⟲ 30°", PN, LN, TX, 14);
        TextView r = knopf(this, "⟳ 30°", PN, LN, TX, 14);
        l.setOnClickListener(v -> { fr[0] = (fr[0] + 11) % 12; sb.setProgress(fr[0]); zeig.run(); });
        r.setOnClickListener(v -> { fr[0] = (fr[0] + 1) % 12; sb.setProgress(fr[0]); zeig.run(); });
        zz.addView(l, weight(1f, -2, 6)); zz.addView(r, weight(1f, -2, 6));
        b.addView(zz, lp(-1, -2, 0, 4, 0, 4));
        heller(dialog().setTitle("Körperteil drehen (360°)").setView(b).setPositiveButton("Fertig", null).show());
    }

    View schritt(String titel, File datei, boolean motiv, String t1, final Runnable r1, String t2, final Runnable r2) {
        LinearLayout z = new LinearLayout(this);
        z.setOrientation(LinearLayout.VERTICAL);
        z.setPadding(dp(16), dp(14), dp(16), dp(16));
        z.setBackground(Ui.karte());
        z.addView(tv(this, titel.toUpperCase(), 12, EM, true));
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout vf = new FrameLayout(this);
        vf.setBackgroundColor(motiv ? 0xFFFFFFFF : PN);
        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        vf.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        if (datei.exists()) bild(iv, datei, dp(110));
        else {
            ImageView e = new ImageView(this); e.setImageDrawable(new Ui.Logo()); e.setAlpha(0.4f);
            vf.setBackgroundColor(PN);
            vf.addView(e, new FrameLayout.LayoutParams(-1, -1));
        }
        r.addView(vf, lp(dp(104), dp(104), 0, 12, 14, 0));
        LinearLayout b = new LinearLayout(this); b.setOrientation(LinearLayout.VERTICAL);
        TextView k1 = knopf(this, t1, PN, LN, TX, 14); k1.setOnClickListener(v -> r1.run());
        b.addView(k1, new LinearLayout.LayoutParams(-1, -2));
        if (t2 != null) {
            TextView k2 = knopf(this, t2, PN, LN, TX, 14); k2.setOnClickListener(v -> r2.run());
            b.addView(k2, lp(-1, -2, 0, 10, 0, 0));
        } else if (motiv) {
            b.addView(tv(this, "Oder aus Gemini teilen", 12, GR, false), lp(-2, -2, 2, 10, 0, 0));
        }
        r.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        z.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return z;
    }

    void terminAuswahl(final MitId cb) {
        long ab = tagPlus(tagStart(System.currentTimeMillis()), -3);
        final List<JSONObject> l = Store.termine(ab, Long.MAX_VALUE);
        final List<JSONObject> ls = l.size() > 40 ? l.subList(0, 40) : l;
        String[] items = new String[ls.size() + 1];
        items[0] = "Keiner";
        for (int i = 0; i < ls.size(); i++) items[i + 1] = fmt("EEE d.M. HH:mm", ls.get(i).optLong("start")) + " · " + Store.kundenName(ls.get(i));
        dialog().setTitle("Termin wählen").setItems(items, (d, w) -> cb.los(w == 0 ? 0 : ls.get(w - 1).optLong("id"))).show();
    }

    void designEditor(final boolean leer) {
        zurueck = () -> { tab = 2; navMarkieren(); tabDesign(); };
        TextView lade = tv(this, "Lade Bilder …", 16, GR, false);
        lade.setGravity(Gravity.CENTER);
        zeige(lade, false);
        bg.execute(() -> {
            final Bitmap arm = leer ? null : (designDatei("arm.jpg").exists() ? laden(designDatei("arm.jpg"), 2000) : null);
            final Bitmap mo = leer ? null : laden(designDatei("motiv.png"), 1400);
            runOnUiThread(() -> editorBauen(arm, mo, leer, false));
        });
    }

    /** Legt das Bild in der App ab (Bibliothek, bei Bedarf auch beim Termin) und bietet gleich WhatsApp an. */
    void designAblegen(final Bitmap b) {
        final long tid = designTermin;
        bg.execute(() -> {
            try {
                File dd = new File(Store.dir, "designs"); dd.mkdirs();
                final long id = Store.neueId();
                final File f = new File(dd, "d" + id + ".jpg");
                try (FileOutputStream o = new FileOutputStream(f)) { flach(b).compress(Bitmap.CompressFormat.JPEG, 92, o); }
                JSONObject o = new JSONObject();
                o.put("id", id); o.put("datei", f.getName()); o.put("zeit", System.currentTimeMillis());
                Store.arr("designs").put(o);
                boolean beiTermin = tid != 0 && Store.finde("termine", tid) != null;
                if (beiTermin) {
                    File f2 = new File(new File(Store.dir, "fotos"), "d" + Store.neueId() + ".jpg");
                    try (FileOutputStream o2 = new FileOutputStream(f2)) { flach(b).compress(Bitmap.CompressFormat.JPEG, 92, o2); }
                    fotoEintragen(tid, f2, "design");
                } else Store.save();
                final boolean bt = beiTermin;
                runOnUiThread(() -> dialog().setTitle("Gespeichert")
                        .setMessage(bt ? "Das Design liegt in „Gespeicherte Designs“ und beim Termin." : "Das Design liegt in „Gespeicherte Designs“.")
                        .setPositiveButton("Per WhatsApp teilen", (d, w) -> teilen(f))
                        .setNegativeButton("Fertig", null).show());
            } catch (Throwable t) { runOnUiThread(() -> toast("Speichern ging nicht")); }
        });
    }

    void designsSeite() {
        zurueck = () -> { tab = 2; navMarkieren(); tabDesign(); };
        LinearLayout c = spalte("Bibliothek", "Gespeicherte Designs");
        List<JSONObject> l = Store.liste("designs");
        java.util.Collections.reverse(l);
        if (l.isEmpty()) c.addView(tv(this, "Noch nichts gespeichert. Im Design oder 3D-Körper auf „Speichern“ tippen.", 15, GR, false));
        LinearLayout reihe = null;
        for (int i = 0; i < l.size(); i++) {
            if (i % 3 == 0) { reihe = new LinearLayout(this); c.addView(reihe, lp(-1, -2, 0, 0, 0, 8)); }
            final JSONObject o = l.get(i);
            final File f = new File(new File(Store.dir, "designs"), o.optString("datei"));
            FrameLayout fl = new FrameLayout(this);
            fl.setBackground(Ui.karte());
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            fl.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            bild(iv, f, dp(160));
            fl.setOnClickListener(v -> designAnsehen(o, f));
            fl.setOnLongClickListener(v -> { designLoeschenFrage(o, f, null); return true; });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(120), 1f);
            p.setMargins(0, 0, i % 3 == 2 ? 0 : dp(8), 0);
            reihe.addView(fl, p);
        }
        zeige(alsSeite(c), true);
    }

    void designAnsehen(final JSONObject o, final File f) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        ImageView iv = new ImageView(this);
        iv.setAdjustViewBounds(true);
        iv.setPadding(dp(12), dp(12), dp(12), 0);
        bild(iv, f, dp(700));
        box.addView(iv, new LinearLayout.LayoutParams(-1, -2));
        TextView weg = knopf(this, "Design löschen", PN, LN, EM2, 14);
        box.addView(weg, lp(-1, -2, 12, 10, 12, 4));
        final AlertDialog dlg = dialog().setTitle(fmt("d. MMM yyyy, HH:mm", o.optLong("zeit"))).setView(box)
                .setPositiveButton("Teilen", (d, w) -> teilen(f))
                .setNeutralButton("Umriss", (d, w) -> {
                    Bitmap b = laden(f, 1600);
                    if (b == null) { toast("Bild ging nicht auf"); return; }
                    stencilZeigen(b);
                })
                .setNegativeButton("Schließen", null).show();
        weg.setOnClickListener(v -> designLoeschenFrage(o, f, dlg));
    }

    void designLoeschenFrage(final JSONObject o, final File f, final AlertDialog offen) {
        dialog().setTitle("Design löschen?").setMessage("Dieses Design wird endgültig gelöscht.")
                .setPositiveButton("Löschen", (d, w) -> {
                    if (offen != null) offen.dismiss();
                    f.delete(); Store.entferne("designs", o.optLong("id")); Store.save(); designsSeite();
                    toast("Gelöscht");
                })
                .setNegativeButton("Abbrechen", null).show();
    }

    /** Schriftzug: Text eintippen, Schrift wählen, als Teil ins Design legen. */
    void schriftzugDialog(final DesignView dv) {
        final String[] namen = {"Block", "Gothic", "Fraktur", "Schreibschrift", "Schwung", "Marker", "Schmal", "Römisch", "Western", "Serife", "Schreibmaschine"};
        final String[] datei = {null, "schrift_gothic.ttf", "schrift_fraktur.ttf", "schrift_pinyon.ttf", "schrift_schwung.ttf", "schrift_marker.ttf", "schrift_schmal.ttf", "schrift_roemisch.ttf", "schrift_western.ttf", "schrift_serife.ttf", null};
        final Typeface[] tf = new Typeface[namen.length];
        for (int i = 0; i < namen.length; i++) {
            try { tf[i] = datei[i] != null ? Typeface.createFromAsset(getAssets(), datei[i]) : (i == 0 ? Typeface.create("sans-serif-black", Typeface.NORMAL) : Typeface.MONOSPACE); }
            catch (Throwable t) { tf[i] = Typeface.DEFAULT_BOLD; }
        }
        final int[] wahl = {0};
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        final EditText text = eingabe("Text, z. B. Familie", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        text.setTypeface(tf[0]);
        text.setTextSize(22);
        box.addView(text, new LinearLayout.LayoutParams(-1, -2));
        final TextView[] chips = new TextView[namen.length];
        LinearLayout reihe = null;
        for (int i = 0; i < namen.length; i++) {
            final int k = i;
            TextView c = knopf(this, namen[i], k == 0 ? EM : PN, k == 0 ? 0 : LN, k == 0 ? TX : TX, 13);
            c.setTypeface(tf[i]);
            chips[i] = c;
            c.setOnClickListener(v -> {
                wahl[0] = k;
                text.setTypeface(tf[k]);
                for (int j = 0; j < chips.length; j++) schalter(chips[j], j == k);
            });
            if (i % 2 == 0) { reihe = new LinearLayout(this); box.addView(reihe, lp(-1, -2, 0, 8, 0, 0)); }
            reihe.addView(c, weight(1f, -2, 3));
        }
        schalter(chips[0], true);
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        dialog().setTitle("Schriftzug").setView(sv)
                .setPositiveButton("Einfügen", (d, w) -> {
                    String t = text.getText().toString().trim();
                    if (t.isEmpty()) { toast("Erst einen Text eintippen"); return; }
                    Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                    p.setTypeface(tf[wahl[0]]);
                    p.setTextSize(300f);
                    p.setColor(Color.BLACK);
                    String[] zl = t.split("\n");
                    float br = 1; 
                    for (String z : zl) br = Math.max(br, p.measureText(z));
                    float lh = p.getFontSpacing();
                    int pad = 30;
                    Bitmap b = Bitmap.createBitmap(Math.round(br) + 2 * pad, Math.round(lh * zl.length) + 2 * pad, Bitmap.Config.ARGB_8888);
                    Canvas cv = new Canvas(b);
                    for (int i = 0; i < zl.length; i++) {
                        float x = pad + (br - p.measureText(zl[i])) / 2f;
                        cv.drawText(zl[i], x, pad - p.ascent() + i * lh, p);
                    }
                    dv.teilHinzu(b);
                    toast("Schriftzug eingefügt");
                })
                .setNegativeButton("Abbrechen", null).show();
    }

    /** Umriss-Zeichnung zum Ausdrucken: Vollbild-Fenster über dem aktuellen Bildschirm. */
    void stencilZeigen(final Bitmap quelle) {
        final Dialog dlg = new Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setBackgroundColor(BG);
        w.setPadding(dp(16), dp(34), dp(16), dp(12));
        LinearLayout kopf = new LinearLayout(this);
        kopf.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout kt = new LinearLayout(this); kt.setOrientation(LinearLayout.VERTICAL);
        kt.addView(tv(this, "NUR LINIEN · ZUM DRUCKEN", 11, EM, true));
        kt.addView(tv(this, "Umriss", 28, TX, true));
        kopf.addView(kt, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView zu = knopf(this, "Schließen", PN, LN, TX, 13);
        zu.setOnClickListener(v -> dlg.dismiss());
        kopf.addView(zu, new LinearLayout.LayoutParams(dp(112), -2));
        w.addView(kopf, new LinearLayout.LayoutParams(-1, -2));

        final ImageView vor = new ImageView(this);
        vor.setBackgroundColor(Color.WHITE);
        vor.setScaleType(ImageView.ScaleType.FIT_CENTER);
        vor.setPadding(dp(6), dp(6), dp(6), dp(6));
        w.addView(vor, lp(-1, 0, 0, 10, 0, 0));
        ((LinearLayout.LayoutParams) vor.getLayoutParams()).weight = 1f;

        final int[] wert = {50, 2, 40};
        final Bitmap[] ergebnis = {null};
        final int[] lauf = {0};
        final TextView hinweis = tv(this, "", 12, GR, false);
        final Runnable rechnen = () -> {
            final int nr = ++lauf[0];
            hinweis.setText("Rechne …");
            bg.execute(() -> {
                final Bitmap r = Stencil.umriss(quelle, wert[0], wert[1], wert[2]);
                runOnUiThread(() -> {
                    if (nr != lauf[0]) return;
                    ergebnis[0] = r; vor.setImageBitmap(r); hinweis.setText("");
                });
            });
        };

        final String[] namen = {"Details (mehr Linien)", "Linienstärke", "Körnung glätten"};
        final int[] maxw = {100, 5, 100};
        for (int k = 0; k < 3; k++) {
            final int kk = k;
            w.addView(tv(this, namen[k], 13, TX, false), lp(-1, -2, 0, 10, 0, 0));
            SeekBar sb = new SeekBar(this);
            sb.setMax(maxw[k]);
            sb.setProgress(k == 1 ? wert[1] - 1 : wert[k]);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s2, int p, boolean u) { }
                public void onStartTrackingTouch(SeekBar s2) { }
                public void onStopTrackingTouch(SeekBar s2) { wert[kk] = kk == 1 ? s2.getProgress() + 1 : s2.getProgress(); rechnen.run(); }
            });
            w.addView(sb, new LinearLayout.LayoutParams(-1, -2));
        }

        LinearLayout gr = new LinearLayout(this);
        gr.setGravity(Gravity.CENTER_VERTICAL);
        gr.addView(tv(this, "Höhe auf dem Papier (cm)", 13, TX, false), new LinearLayout.LayoutParams(0, -2, 1f));
        final EditText cm = eingabe("20", "15", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        gr.addView(cm, new LinearLayout.LayoutParams(dp(90), -2));
        w.addView(gr, lp(-1, -2, 0, 8, 0, 0));
        w.addView(tv(this, "Größer als A4? Dann wird es automatisch kleiner gedruckt.", 11, GR, false));
        w.addView(hinweis);

        LinearLayout az = new LinearLayout(this);
        TextView dr = knopf(this, "Drucken", EM, 0, TX, 16);
        TextView te = knopf(this, "Als Bild teilen", PN, LN, TX, 14);
        dr.setOnClickListener(v -> {
            if (ergebnis[0] == null) { toast("Einen Moment noch"); return; }
            float h = 15;
            try { h = Float.parseFloat(cm.getText().toString().trim().replace(',', '.')); } catch (Throwable t) { }
            if (h < 1) h = 1;
            try { Stencil.drucken(this, ergebnis[0], h); } catch (Throwable t) { toast("Drucken ging nicht"); }
        });
        te.setOnClickListener(v -> {
            final Bitmap b = ergebnis[0];
            if (b == null) { toast("Einen Moment noch"); return; }
            bg.execute(() -> {
                try {
                    File f = new File(getCacheDir(), "umriss.png");
                    try (FileOutputStream o = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
                    runOnUiThread(() -> teilen(f));
                } catch (Throwable t) { runOnUiThread(() -> toast("Teilen ging nicht")); }
            });
        });
        az.addView(dr, weight(1f, -2, 3)); az.addView(te, weight(1f, -2, 3));
        w.addView(az, lp(-1, -2, 0, 10, 0, 0));

        dlg.setContentView(w);
        dlg.show();
        rechnen.run();
    }

    void werkstattOeffnen() {
        zurueck = () -> { tab = 2; navMarkieren(); tabDesign(); };
        editorBauen(null, null, false, true);
    }

    void editorBauen(Bitmap arm, Bitmap motiv, boolean leer, final boolean werkstatt) {
        final DesignView dv = new DesignView(this);
        aktDv = dv;
        dv.setzen(arm, motiv);
        if (werkstatt) dv.deckkraft = 255;
        LinearLayout w = new LinearLayout(this);
        w.setOrientation(LinearLayout.VERTICAL);
        w.setBackgroundColor(BG);
        LinearLayout kopf = new LinearLayout(this);
        kopf.setGravity(Gravity.CENTER_VERTICAL);
        kopf.setPadding(dp(14), dp(10), dp(14), dp(6));
        LinearLayout kt = new LinearLayout(this); kt.setOrientation(LinearLayout.VERTICAL);
        final TextView hinweis = tv(this, (leer ? "SKIZZE" : werkstatt ? "MIT + MOTIV BILDER EINFÜGEN" : "ZIEHEN · DREHEN · ZOOMEN"), 10, EM, true);
        kt.addView(hinweis);
        kt.addView(tv(this, werkstatt ? "Werkstatt" : "Design", 22, TX, true));
        kopf.addView(kt, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView zu = knopf(this, "Schließen", PN, LN, TX, 12);
        zu.setOnClickListener(v -> { if (zurueck != null) { Runnable r = zurueck; zurueck = null; r.run(); } });
        w.addView(kopf, new LinearLayout.LayoutParams(-1, -2));
        final LinearLayout mitte = new LinearLayout(this);
        mitte.addView(dv, new LinearLayout.LayoutParams(0, -1, 1f));
        w.addView(mitte, new LinearLayout.LayoutParams(-1, 0, 1f));
        final boolean ohneMotivKopf = leer || (motiv == null && !werkstatt);

        LinearLayout reg = new LinearLayout(this);
        reg.setOrientation(LinearLayout.VERTICAL);
        reg.setPadding(dp(14), dp(6), dp(14), dp(10));

        // Durchsichtigkeit
        LinearLayout dz = new LinearLayout(this);
        dz.setGravity(Gravity.CENTER_VERTICAL);
        dz.addView(tv(this, "DURCHSICHTIG", 11, GR, true));
        SeekBar sb = new SeekBar(this);
        sb.setMax(100); sb.setProgress(70);
        sb.setProgressTintList(ColorStateList.valueOf(EM)); sb.setThumbTintList(ColorStateList.valueOf(TX));
        dz.addView(sb, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView pz = tv(this, "70 %", 14, EM2, true);
        dz.addView(pz);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { dv.deckkraft = 255 * Math.max(5, p) / 100; pz.setText(p + " %"); dv.invalidate(); }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        if (leer || motiv == null) dz.setVisibility(View.GONE);
        reg.addView(dz, new LinearLayout.LayoutParams(-1, -2));

        // Schalter
        final LinearLayout stifte = new LinearLayout(this);
        stifte.setVisibility(View.GONE);
        final LinearLayout kPanel = new LinearLayout(this);
        kPanel.setOrientation(LinearLayout.VERTICAL);
        kPanel.setVisibility(View.GONE);
        final TextView kol = knopf(this, "Kolorieren", PN, LN, EM2, 12);
        final java.util.ArrayList<View> kHide = new java.util.ArrayList<>();
        final java.util.ArrayList<Integer> kVis = new java.util.ArrayList<>();
        kHide.add(dz);
        final TextView weiss = knopf(this, "Weiß ausblenden", EM, 0, TX, 13);
        final TextView verf = knopf(this, "Ziehen", PN, LN, TX, 13);
        final TextView dehn = knopf(this, "Dehnen", PN, LN, TX, 13);
        final TextView rueck = knopf(this, "Rückgängig", PN, LN, EM2, 13);
        final TextView skizze = knopf(this, "Skizzieren", PN, LN, TX, 13);
        final TextView sch = knopf(this, "Ausschneiden", PN, LN, TX, 13);
        final TextView tl = knopf(this, "Teil löschen", PN, LN, EM2, 13);
        final TextView plus = knopf(this, "+ Motiv", PN, LN, TX, 13);
        final TextView rad = knopf(this, "Radieren", PN, LN, TX, 13);
        final TextView swb = knopf(this, "Schwarz-Weiß", PN, LN, TX, 13);
        final TextView rz = knopf(this, "Strich zurück", PN, LN, GR, 13);
        final TextView zoom = knopf(this, "Zoom", PN, LN, TX, 13);
        final LinearLayout rpz = new LinearLayout(this);
        rpz.setGravity(Gravity.CENTER_VERTICAL);
        rpz.setVisibility(View.GONE);
        final SeekBar rpin = new SeekBar(this);
        rpin.setMax(100); rpin.setProgress(25);
        rpin.setProgressTintList(ColorStateList.valueOf(EM)); rpin.setThumbTintList(ColorStateList.valueOf(TX));
        dv.pinsel = 1.5f + 25 / 100f * 25 / 100f * 45f;
        rpin.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s2, int p, boolean u) { dv.pinsel = 1.5f + (p / 100f) * (p / 100f) * 45f; }
            public void onStartTrackingTouch(SeekBar s2) { }
            public void onStopTrackingTouch(SeekBar s2) { }
        });
        rpz.addView(tv(this, "PINSEL", 11, GR, true));
        rpz.addView(rpin, new LinearLayout.LayoutParams(0, -2, 1f));
        rpz.addView(rz, new LinearLayout.LayoutParams(-2, -2));
        final TextView fsm = knopf(this, "Freistellen (Antippen)", PN, LN, EM2, 13);
        final TextView zh = knopf(this, "Teil zurückholen", PN, LN, EM2, 13);
        final LinearLayout mkz = new LinearLayout(this);
        mkz.setOrientation(LinearLayout.VERTICAL);
        mkz.setVisibility(View.GONE);
        final int[] mfarbe = {0};
        final int[] mgroesse = {1};
        final TextView mlos = knopf(this, "Fertig", EM, 0, TX, 14);
        final TextView mzu = knopf(this, "Tipp zurück", PN, LN, TX, 14);
        final TextView mab = knopf(this, "Abbrechen", PN, LN, TX, 14);
        mkz.addView(segment(new String[]{"Behalten", "Weg"}, mfarbe, () -> dv.markFarbe = mfarbe[0] == 0 ? 1 : 0), new LinearLayout.LayoutParams(-1, -2));
        mkz.addView(segment(new String[]{"Klein", "Mittel", "Groß"}, mgroesse, () -> dv.samVariante(mgroesse[0])), lp(-1, -2, 0, 6, 0, 0));
        LinearLayout mz = new LinearLayout(this);
        mz.addView(mlos, weight(1f, -2, 3)); mz.addView(mzu, weight(1f, -2, 3)); mz.addView(mab, weight(1f, -2, 3));
        mkz.addView(mz, lp(-1, -2, 0, 6, 0, 0));
        // Beim Freistellen alle anderen Knöpfe ausblenden, damit das Bild groß bleibt
        final boolean[] platzGespart = {false};
        final int[] altVis = new int[64];
        final java.util.function.Consumer<Boolean> markPlatz = an -> {
            if (an && !platzGespart[0]) {
                for (int i = 0; i < reg.getChildCount() && i < 64; i++) { altVis[i] = reg.getChildAt(i).getVisibility(); if (reg.getChildAt(i) != mkz) reg.getChildAt(i).setVisibility(View.GONE); }
                platzGespart[0] = true;
            } else if (!an && platzGespart[0]) {
                for (int i = 0; i < reg.getChildCount() && i < 64; i++) if (reg.getChildAt(i) != mkz) reg.getChildAt(i).setVisibility(altVis[i]);
                platzGespart[0] = false;
            }
            mkz.setVisibility(an ? View.VISIBLE : View.GONE);
        };
        final Runnable markAus = () -> { dv.markieren = false; dv.markierenLeeren(); schalter(fsm, false); markPlatz.accept(false); };
        fsm.setOnClickListener(v -> {
            if (dv.markieren) { markAus.run(); hinweis.setText("ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN"); return; }
            if (dv.aktivBild() == null) { toast("Erst ein Motiv wählen"); return; }
            if (!Sam.da(this)) {
                dialog().setTitle("Einmaliger Download")
                        .setMessage("Für das Freistellen lädt die App einmalig ein Modell (ca. 97 MB). Am besten im WLAN. Danach geht es ohne Internet.")
                        .setPositiveButton("Laden", (d, wq) -> {
                            fsm.setText("LADE 0 %");
                            new Thread(() -> {
                                try {
                                    Sam.laden(this, pr -> runOnUiThread(() -> fsm.setText("LADE " + pr + " %")));
                                    runOnUiThread(() -> { fsm.setText("FREISTELLEN (ANTIPPEN)"); toast("Geladen. Jetzt nochmal auf Freistellen tippen."); });
                                } catch (Throwable t) {
                                    runOnUiThread(() -> { fsm.setText("FREISTELLEN (ANTIPPEN)"); toast("Download ging nicht. Internet an? Nochmal versuchen."); });
                                }
                            }).start();
                        })
                        .setNegativeButton("Abbrechen", null).show();
                return;
            }
            dv.radieren = false; schalter(rad, false); rpz.setVisibility(View.GONE);
            dv.kolorieren = false; schalter(kol, false); kPanel.setVisibility(View.GONE);
            for (int zi = 0; zi < kVis.size(); zi++) kHide.get(zi).setVisibility(kVis.get(zi)); kVis.clear();
            dv.verformen = false; dv.skizzieren = false; dv.schneidenAbbruch();
            schalter(verf, false); schalter(dehn, false); schalter(skizze, false); schalter(sch, false); stifte.setVisibility(View.GONE);
            dv.markieren = true; dv.markFarbe = 1; mfarbe[0] = 0; mgroesse[0] = 1;
            schalter(fsm, true); markPlatz.accept(true);
            hinweis.setText("ANALYSIERE DAS BILD … EIN PAAR SEKUNDEN");
            dv.samStart(text -> hinweis.setText(text), () -> { });
            dv.invalidate();
        });
        mab.setOnClickListener(v -> { markAus.run(); hinweis.setText("ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN"); });
        mzu.setOnClickListener(v -> { if (!dv.samZurueck()) toast("Noch nichts angetippt"); });
        mlos.setOnClickListener(v -> {
            if (dv.samFertig()) {
                dv.markieren = false; schalter(fsm, false); markPlatz.accept(false);
                hinweis.setText("FREIGESTELLT · RÜCKGÄNGIG: RADIEREN, DANN „STRICH ZURÜCK“");
            } else toast("Erst auf den Vogel tippen");
        });
        zh.setOnClickListener(v -> { if (!dv.teilZurueckholen()) toast("Nichts zum Zurückholen"); else hinweis.setText("TEIL ZURÜCKGEHOLT"); });
        final Runnable radAus = () -> {
            dv.radieren = false; schalter(rad, false); rpz.setVisibility(View.GONE);
            dv.kolorieren = false; schalter(kol, false); kPanel.setVisibility(View.GONE);
            for (int zi = 0; zi < kVis.size(); zi++) kHide.get(zi).setVisibility(kVis.get(zi)); kVis.clear();
            markAus.run();
        };
        rad.setOnClickListener(v -> {
            markAus.run();
            if (dv.kolorieren) { dv.kolorieren = false; schalter(kol, false); kPanel.setVisibility(View.GONE); for (int zi = 0; zi < kVis.size(); zi++) kHide.get(zi).setVisibility(kVis.get(zi)); kVis.clear(); }
            if (dv.radieren) { radAus.run(); hinweis.setText("ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN"); return; }
            dv.radieren = true; dv.verformen = false; dv.skizzieren = false; dv.schneidenAbbruch();
            schalter(rad, true); schalter(verf, false); schalter(dehn, false); schalter(skizze, false); schalter(sch, false);
            stifte.setVisibility(View.GONE); rpz.setVisibility(View.VISIBLE);
            hinweis.setText("MIT DEM FINGER ÜBER DAS TEIL WISCHEN · ES WIRD DURCHSICHTIG");
            dv.invalidate();
        });
        rz.setOnClickListener(v -> dv.radierZurueck());
        swb.setOnClickListener(v -> { boolean an = dv.schwarzWeiss(); schalter(swb, an); });
        plus.setOnClickListener(v -> dialog().setTitle("Motiv hinzufügen")
                .setItems(new String[]{"Aus der Bibliothek", "Aus der Galerie"}, (d, which) -> {
                    if (which == 0) vorlagenDialog(f -> {
                        Bitmap b = laden(f, 1400);
                        if (b != null) { dv.teilHinzu(b); toast("Vorlage eingefügt"); } else toast("Vorlage ging nicht auf");
                    });
                    else {
                        Intent i = new Intent(Intent.ACTION_GET_CONTENT); i.setType("image/*");
                        startActivityForResult(Intent.createChooser(i, "Weiteres Motiv wählen"), R_MOTIV_PLUS);
                    }
                }).show());
        final String NORMAL = "ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN";
        dv.rueck = text -> runOnUiThread(() -> {
            hinweis.setText(text);
            if (!dv.schneiden) schalter(sch, false);
        });
        sch.setOnClickListener(v -> {
            radAus.run();
            if (dv.schneiden) {
                dv.schneidenAbbruch();
                schalter(sch, false);
                hinweis.setText(NORMAL);
            } else {
                dv.schneidenStart();
                schalter(sch, true);
                schalter(verf, false); schalter(dehn, false);
                schalter(skizze, false);
                stifte.setVisibility(View.GONE);
                hinweis.setText("EIN TEIL MIT DEM FINGER GANZ UMKREISEN");
            }
            dv.invalidate();
        });
        tl.setOnClickListener(v -> {
            if (!dv.teilLoeschen()) toast("Es gibt nur ein Teil");
            else hinweis.setText(NORMAL);
        });
        weiss.setOnClickListener(v -> {
            dv.weiss(!dv.weissWeg);
            schalter(weiss, dv.weissWeg);
        });
        verf.setOnClickListener(v -> {
            boolean an = !(dv.verformen && !dv.dehnenModus);
            radAus.run();
            dv.verformen = an; dv.dehnenModus = false;
            if (an) dv.skizzieren = false;
            dv.schneidenAbbruch();
            schalter(sch, false);
            schalter(verf, an); schalter(dehn, false);
            schalter(skizze, false);
            stifte.setVisibility(View.GONE);
            rpz.setVisibility(an ? View.VISIBLE : View.GONE);
            hinweis.setText(an ? "STELLE ANFASSEN UND ZIEHEN · REGLER = GRÖSSE DER STELLE · REST BLEIBT" : "ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN");
            dv.invalidate();
        });
        zoom.setOnClickListener(v -> {
            dv.ansichtModus = !dv.ansichtModus;
            if (dv.ansichtModus && !dv.ansichtGezoomt()) dv.ansichtAufMotiv(2.6f);
            schalter(zoom, dv.ansichtModus);
            if (!dv.ansichtModus && dv.ansichtGezoomt()) { /* Ansicht bleibt, Motiv wieder bearbeitbar */ }
            hinweis.setText(dv.ansichtModus ? "ZOOM: 2 FINGER = GRÖSSER · 1 FINGER = SCHIEBEN · NOCHMAL TIPPEN = FERTIG" : "ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN");
        });
        zoom.setOnLongClickListener(v -> { dv.ansichtZurueck(); toast("Ansicht zurückgesetzt"); return true; });
        dehn.setOnClickListener(v -> {
            boolean an = !(dv.verformen && dv.dehnenModus);
            radAus.run();
            dv.verformen = an; dv.dehnenModus = an;
            if (an) dv.skizzieren = false;
            dv.schneidenAbbruch();
            schalter(sch, false);
            schalter(dehn, an); schalter(verf, false);
            schalter(skizze, false);
            stifte.setVisibility(View.GONE);
            rpz.setVisibility(View.GONE);
            hinweis.setText(an ? "AM RAND ODER AN DER ECKE ZIEHEN · DIE GEGENSEITE BLEIBT" : "ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN");
            dv.invalidate();
        });
        rueck.setOnClickListener(v -> { if (!dv.rueckgaengig()) toast("Nichts zum Rückgängig machen"); else hinweis.setText("RÜCKGÄNGIG GEMACHT"); });
        skizze.setOnClickListener(v -> {
            radAus.run();
            dv.skizzieren = !dv.skizzieren;
            if (dv.skizzieren) dv.verformen = false;
            dv.schneidenAbbruch();
            schalter(sch, false);
            schalter(skizze, dv.skizzieren);
            schalter(verf, false); schalter(dehn, false);
            hinweis.setText("ZIEHEN \u00B7 DREHEN \u00B7 ZOOMEN");
            stifte.setVisibility(dv.skizzieren ? View.VISIBLE : View.GONE);
            dv.invalidate();
        });
        boolean ohneMotiv = leer || (motiv == null && !werkstatt);
        final TextView schrift = knopf(this, "Schriftzug", PN, LN, TX, 12);
        final TextView spieg = knopf(this, "Spiegeln", PN, LN, TX, 12);
        final TextView symm = knopf(this, "Symmetrie", PN, LN, TX, 12);
        schrift.setOnClickListener(v -> schriftzugDialog(dv));
        spieg.setOnClickListener(v -> { if (!dv.spiegeln()) toast("Erst ein Motiv wählen"); });
        symm.setOnClickListener(v -> { if (!dv.symmetrie()) toast("Erst ein Motiv wählen"); else toast("Spiegelkopie daneben gelegt"); });
        if (ohneMotiv) {
            LinearLayout sz2 = new LinearLayout(this);
            sz2.addView(skizze, weight(1f, -2, 3));
            sz2.addView(rueck, weight(1f, -2, 3));
            reg.addView(sz2, lp(-1, -2, 0, 10, 0, 0));
            kopf.addView(zu, new LinearLayout.LayoutParams(dp(104), -2));
        } else {
            kopf.addView(rueck, lp(dp(104), -2, 0, 0, 6, 0));
            kopf.addView(zu, new LinearLayout.LayoutParams(dp(104), -2));
            // Werkzeugleiste am rechten Rand (mit Wischen nach unten weitere Werkzeuge)
            LinearLayout leiste = new LinearLayout(this);
            leiste.setOrientation(LinearLayout.VERTICAL);
            leiste.setPadding(dp(4), dp(4), dp(8), dp(4));
            TextView[] wz = {verf, dehn, rad, fsm, sch, skizze, swb, zoom, weiss};
            String[] kurz = {"Ziehen", "Dehnen", "Radieren", "Freistellen", "Ausschneiden", "Skizzieren", "Schw.-Weiß", "Zoom", "Weiß weg"};
            for (int i = 0; i < wz.length; i++) {
                wz[i].setText(kurz[i].toUpperCase());
                wz[i].setPadding(dp(2), dp(10), dp(2), dp(10));
                wz[i].setAutoSizeTextTypeUniformWithConfiguration(8, 11, 1, TypedValue.COMPLEX_UNIT_DIP);
                leiste.addView(wz[i], lp(-1, -2, 0, i == 0 ? 0 : 6, 0, 0));
            }
            ScrollView ls = new ScrollView(this);
            ls.setVerticalScrollBarEnabled(false);
            ls.addView(leiste);
            mitte.addView(ls, new LinearLayout.LayoutParams(dp(78), -1));

            // Ebenen-Streifen: jedes Teil als kleines Bild
            final LinearLayout ebenen = new LinearLayout(this);
            ebenen.setGravity(Gravity.CENTER_VERTICAL);
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            hs.addView(ebenen);
            final Runnable ebenenNeu = () -> {
                ebenen.removeAllViews();
                for (int i = 0; i < dv.teileZahl(); i++) {
                    final int k = i;
                    ImageView iv = new ImageView(this);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setPadding(dp(3), dp(3), dp(3), dp(3));
                    iv.setImageBitmap(dv.teilThumb(i));
                    iv.setBackground(new Ui.Cut(PN, i == dv.auswahl() ? EM : LN, 2, 8));
                    iv.setOnClickListener(v -> dv.waehle(k));
                    ebenen.addView(iv, lp(dp(42), dp(42), 0, 0, 8, 0));
                }
                plus.setPadding(dp(6), dp(6), dp(6), dp(6));
                ebenen.addView(plus, lp(dp(42), dp(42), 0, 0, 0, 0));
            };
            dv.teileCb = ebenenNeu;
            plus.setText("+");
            plus.setAutoSizeTextTypeUniformWithConfiguration(9, 24, 1, TypedValue.COMPLEX_UNIT_DIP);
            ebenenNeu.run();
            reg.addView(hs, lp(-1, -2, 0, 4, 0, 0));
            kHide.add(hs);
            // Aktionen
            LinearLayout akt = new LinearLayout(this);
            final TextView alsV = knopf(this, "Als Vorlage", PN, LN, EM2, 12);
            alsV.setOnClickListener(v -> {
                Bitmap b = dv.aktivAnzeige();
                if (b == null) toast("Erst ein Motiv wählen"); else vorlageSpeichern(b);
            });
            final TextView umk = knopf(this, "Hell/Dunkel", PN, LN, TX, 12);
            umk.setOnClickListener(v -> dv.umkehren());
            final TextView tinte = knopf(this, "Schwarze Tinte", PN, LN, EM2, 12);
            tinte.setOnClickListener(v -> dv.tinte());
            final TextView kdn = knopf(this, "Für Kunden teilen", PN, LN, EM2, 12);
            kdn.setOnClickListener(v -> kundenAnsichtDialog(dv));
            final TextView wick = knopf(this, "Umwickeln", PN, LN, EM2, 12);
            wick.setOnClickListener(v -> umwickelnDialog(dv));
            final TextView hgd = knopf(this, "Bild drehen", PN, LN, TX, 12);
            final TextView k360 = knopf(this, "360° Ansicht", PN, LN, EM2, 12);
            k360.setOnClickListener(v -> koerperDrehenDialog(dv));
            hgd.setOnClickListener(v -> hintergrundDrehenDialog(dv));
            final TextView k3d = knopf(this, "Auf Körper legen", PN, LN, EM2, 12);
            k3d.setOnClickListener(v -> {
                if (dv.istDreid()) {
                    if (dv.dreidLoesen()) toast("Gelöst – du kannst das Tattoo wieder verschieben");
                    else toast("Dreh den Körper so, dass die Stelle zu sehen ist");
                } else if (dv.aufKoerper()) toast("Festgeklebt – jetzt kannst du den Körper drehen („360° Ansicht“)");
                else toast("Erst „Ganzer Körper“ wählen und das Tattoo auf einen Arm legen");
            });
            dv.uvLader = new DesignView.UvLader() {
                public String satz() {
                    String[] z = sp.getString("koerperInfo", "").split(";");
                    return (z.length >= 3 && (z[0].equals("ganz") || z[0].equals("ganz2"))) ? z[0] : "";
                }
                public int frame() {
                    String[] z = sp.getString("koerperInfo", "").split(";");
                    try { return ((Integer.parseInt(z[1]) % 12) + 12) % 12; } catch (Throwable t) { return 0; }
                }
                public Bitmap[] laden(String satz, int fr) {
                    String nr = (fr / 2) + (fr % 2 == 1 ? "h" : "");
                    return new Bitmap[]{koerperAsset("koerper_uv_" + satz + "_" + nr + ".png", 1), koerperAsset("koerper_lab_" + satz + "_" + nr + ".png", 1)};
                }
            };
            TextView[] ak = {k3d, k360, wick, kdn, tinte, kol, schrift, spieg, symm, umk, hgd, alsV, tl, zh};
            String[] akn = {"Auf Körper legen (3D)", "360° Ansicht", "Umwickeln", "Für Kunden teilen", "Schwarze Tinte", "Kolorieren", "Schriftzug", "Spiegeln", "Symmetrie", "Hell/Dunkel", "Bild drehen", "Als Vorlage", "Teil löschen", "Zurückholen"};
            LinearLayout[] zl = {new LinearLayout(this), new LinearLayout(this), new LinearLayout(this)};
            for (int i = 0; i < ak.length; i++) {
                ak[i].setText(akn[i].toUpperCase());
                ak[i].setPadding(dp(4), dp(4), dp(4), dp(4));
                ak[i].setGravity(Gravity.CENTER);
                ak[i].setMaxLines(2);
                ak[i].setAutoSizeTextTypeUniformWithConfiguration(8, 12, 1, TypedValue.COMPLEX_UNIT_DIP);
            }
            // Nur ein schmaler Knopf statt drei Reihen: Liste mit allen Werkzeugen
            final TextView menue = knopf(this, "Werkzeuge ▾", PN, LN, EM2, 14);
            menue.setGravity(Gravity.CENTER);
            final TextView[] akF = ak; final String[] aknF = akn;
            menue.setOnClickListener(v -> dialog().setTitle("Werkzeuge").setItems(aknF, (d, wi) -> akF[wi].performClick()).setNegativeButton("Abbrechen", null).show());
            zl[0].addView(menue, new LinearLayout.LayoutParams(-1, dp(34)));
            kHide.add(zl[0]); kHide.add(zl[1]); kHide.add(zl[2]);
            final TextView[] werk = new TextView[5];
            String[] wn = {"Füllen", "Pinsel", "Weich", "Sprühen", "Farbe weg"};
            LinearLayout kwz = new LinearLayout(this);
            final View kfv = new View(this);
            final android.graphics.drawable.GradientDrawable kfg = new android.graphics.drawable.GradientDrawable();
            kfg.setColor(dv.kFarbe); kfg.setCornerRadius(dp(8)); kfg.setStroke(dp(2), 0xFFFFFFFF);
            kfv.setBackground(kfg);
            final Runnable werkAnz = () -> { for (int i = 0; i < 5; i++) schalter(werk[i], dv.kWerk == i); };
            for (int i = 0; i < 5; i++) {
                final int wi = i;
                werk[i] = knopf(this, wn[i], PN, LN, TX, 11);
                werk[i].setPadding(dp(2), dp(4), dp(2), dp(4));
                werk[i].setOnClickListener(v -> {
                    dv.kWerk = wi; werkAnz.run();
                    hinweis.setText(wi == 0 ? "IN EINE FLÄCHE TIPPEN · SIE WIRD BIS ZU DEN LINIEN GEFÜLLT" : wi == 4 ? "MIT DEM FINGER ÜBER DIE FARBE WISCHEN · NUR DIE FARBE GEHT WEG" : "MIT DEM FINGER MALEN");
                });
                kwz.addView(werk[i], weight(1f, -2, 3));
            }
            kwz.addView(kfv, lp(dp(40), dp(36), 4, 0, 0, 0));
            kPanel.addView(kwz, new LinearLayout.LayoutParams(-1, -2));
            float[] hue = {0, 18, 42, 62, 110, 160, 190, 215, 255, 285, 325};
            float[][] sv = {{1f, 0.85f}, {0.45f, 1f}, {1f, 0.45f}};
            for (int r = 0; r < 3; r++) {
                LinearLayout zeile = new LinearLayout(this);
                for (int c = 0; c < 12; c++) {
                    final int f;
                    if (c < 11) f = android.graphics.Color.HSVToColor(new float[]{hue[c], sv[r][0], sv[r][1]});
                    else f = r == 0 ? 0xFF000000 : r == 1 ? 0xFFFFFFFF : 0xFF8A8A8A;
                    View sw = new View(this);
                    android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
                    gd.setColor(f); gd.setCornerRadius(dp(5)); gd.setStroke(dp(1), 0x66FFFFFF);
                    sw.setBackground(gd);
                    sw.setOnClickListener(v -> { dv.kFarbe = f; kfg.setColor(f); kfv.invalidate(); });
                    LinearLayout.LayoutParams q = new LinearLayout.LayoutParams(0, dp(30), 1f);
                    q.setMargins(dp(2), dp(2), dp(2), dp(2));
                    zeile.addView(sw, q);
                }
                kPanel.addView(zeile, lp(-1, -2, 0, r == 0 ? 6 : 0, 0, 0));
            }
            final TextView[] lbRef = new TextView[1];
            String[] sn = {"GRÖSSE", "STÄRKE"};
            int[] sstart = {20, 100};
            for (int k = 0; k < 2; k++) {
                final int kk = k;
                LinearLayout sz = new LinearLayout(this);
                sz.setGravity(Gravity.CENTER_VERTICAL);
                TextView lb = tv(this, k == 1 ? "STÄRKE 100 %" : sn[k], 11, GR, true);
                if (k == 1) lbRef[0] = lb;
                sz.addView(lb, new LinearLayout.LayoutParams(dp(100), -2));
                SeekBar sk = new SeekBar(this);
                sk.setMax(100); sk.setProgress(sstart[k]);
                sk.setProgressTintList(ColorStateList.valueOf(EM)); sk.setThumbTintList(ColorStateList.valueOf(TX));
                if (k == 0) dv.kGroesse = 3f + 0.37f * sstart[k]; else dv.kDeck = 0.04f + 0.96f * (sstart[k] / 100f) * (sstart[k] / 100f);
                sk.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    public void onProgressChanged(SeekBar s2, int p, boolean u) {
                        if (kk == 0) dv.kGroesse = 3f + 0.37f * p; else { dv.kDeck = 0.04f + 0.96f * (p / 100f) * (p / 100f); lbRef[0].setText("STÄRKE " + Math.round(dv.kDeck * 100) + " %"); }
                    }
                    public void onStartTrackingTouch(SeekBar s2) { }
                    public void onStopTrackingTouch(SeekBar s2) { }
                });
                sz.addView(sk, new LinearLayout.LayoutParams(0, -2, 1f));
                kPanel.addView(sz, lp(-1, -2, 0, 2, 0, 0));
            }
            final TextView kschutz = knopf(this, "Linien schützen: AN", PN, LN, TX, 13);
            kschutz.setOnClickListener(v -> {
                dv.kSchutz = !dv.kSchutz;
                kschutz.setText(dv.kSchutz ? "LINIEN SCHÜTZEN: AN" : "LINIEN SCHÜTZEN: AUS");
                schalter(kschutz, dv.kSchutz);
            });
            schalter(kschutz, true);
            kPanel.addView(kschutz, lp(-1, -2, 0, 6, 0, 0));
            TextView kfertig = knopf(this, "Fertig", EM, 0, TX, 14);
            kfertig.setOnClickListener(v -> { radAus.run(); hinweis.setText(NORMAL); });
            kPanel.addView(kfertig, lp(-1, -2, 0, 6, 0, 0));
            kol.setOnClickListener(v -> {
                if (!dv.hatMotiv()) { toast("Erst ein Motiv wählen"); return; }
                if (dv.kolorieren) { radAus.run(); hinweis.setText(NORMAL); return; }
                if (dv.wickelAn()) { toast("Zum Kolorieren erst „Umwickeln“ ausschalten"); return; }
                radAus.run();
                dv.verformen = false; dv.skizzieren = false; dv.schneidenAbbruch();
                schalter(verf, false); schalter(dehn, false); schalter(skizze, false); schalter(sch, false);
                stifte.setVisibility(View.GONE); rpz.setVisibility(View.GONE);
                dv.kolorieren = true; schalter(kol, true); kPanel.setVisibility(View.VISIBLE);
                kVis.clear(); for (View zz : kHide) { kVis.add(zz.getVisibility()); zz.setVisibility(View.GONE); }
                werkAnz.run();
                hinweis.setText("FARBE WÄHLEN · TIPPEN = FÜLLEN · ZWEI FINGER = ZOOMEN");
                dv.invalidate();
            });
            reg.addView(kPanel, lp(-1, -2, 0, 8, 0, 0));
            reg.addView(zl[0], lp(-1, -2, 0, 8, 0, 0));
            reg.addView(rpz, lp(-1, -2, 0, 6, 0, 0));
            reg.addView(mkz, lp(-1, -2, 0, 6, 0, 0));
        }

        // Stift: Farben, Zurueck, Loeschen
        stifte.setOrientation(LinearLayout.VERTICAL);
        final LinearLayout zeile1 = new LinearLayout(this);
        int[] farben = {0xFF111111, 0xFFFFFFFF, EM};
        for (final int f : farben) {
            View p = new View(this);
            p.setBackground(new Ui.Cut(f, TX, 2, 6));
            p.setOnClickListener(v -> dv.stiftFarbe = f);
            zeile1.addView(p, lp(dp(46), dp(40), 3, 0, 10, 0));
        }
        TextView zr = knopf(this, "Zurück", PN, LN, TX, 13); zr.setOnClickListener(v -> dv.strichZurueck());
        TextView lo = knopf(this, "Alles weg", PN, LN, EM2, 13); lo.setOnClickListener(v -> dv.skizzeLoeschen());
        zeile1.addView(zr, weight(1f, -2, 3)); zeile1.addView(lo, weight(1f, -2, 3));
        zeile1.setGravity(Gravity.CENTER_VERTICAL);
        stifte.addView(zeile1, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout zeile2 = new LinearLayout(this);
        zeile2.setGravity(Gravity.CENTER_VERTICAL);
        zeile2.addView(tv(this, "STRICHDICKE", 11, GR, true));
        final SeekBar dick = new SeekBar(this);
        dick.setMax(100); dick.setProgress(15);
        dick.setProgressTintList(ColorStateList.valueOf(EM)); dick.setThumbTintList(ColorStateList.valueOf(TX));
        dv.stiftBreite = 0.5f + 0.15f * 0.15f * 20f;
        dick.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s2, int p, boolean u) { dv.stiftBreite = 0.5f + (p / 100f) * (p / 100f) * 20f; }
            public void onStartTrackingTouch(SeekBar s2) { }
            public void onStopTrackingTouch(SeekBar s2) { }
        });
        zeile2.addView(dick, new LinearLayout.LayoutParams(0, -2, 1f));
        stifte.addView(zeile2, lp(-1, -2, 0, 8, 0, 0));
        reg.addView(stifte, lp(-1, -2, 0, 10, 0, 0));

        // Speichern / Teilen
        LinearLayout az = new LinearLayout(this);
        TextView sp1 = knopf(this, "Speichern", EM, 0, TX, 16);
        TextView wa = knopf(this, "Teilen / WhatsApp", 0, GRUEN, GRUEN, 14);
        sp1.setOnClickListener(v -> designSpeichern(dv));
        wa.setOnClickListener(v -> {
            final Bitmap b = dv.rendern();
            bg.execute(() -> {
                try {
                    File f = new File(getCacheDir(), "entwurf.jpg");
                    try (FileOutputStream o = new FileOutputStream(f)) { flach(b).compress(Bitmap.CompressFormat.JPEG, 92, o); }
                    runOnUiThread(() -> teilen(f));
                } catch (Throwable t) { runOnUiThread(() -> toast("Teilen ging nicht")); }
            });
        });
        TextView ans = knopf(this, "Ansehen", PN, LN, TX, 14);
        ans.setOnClickListener(v -> designVorschau(dv));
        az.addView(ans, weight(0.9f, -2, 3)); az.addView(sp1, weight(1f, -2, 3)); az.addView(wa, weight(1.2f, -2, 3));
        if (werkstatt) {
            TextView fertig = knopf(this, "Als Motiv übernehmen", EM, 0, TX, 14);
            fertig.setOnClickListener(v -> {
                final Bitmap b = dv.motivRendern();
                if (b == null) { toast("Noch kein Motiv da"); return; }
                bg.execute(() -> {
                    try {
                        try (FileOutputStream o = new FileOutputStream(designDatei("motiv.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
                        runOnUiThread(() -> { toast("Als Motiv übernommen"); tab = 2; navMarkieren(); tabDesign(); });
                    } catch (Throwable t) { runOnUiThread(() -> toast("Übernehmen ging nicht")); }
                });
            });
            TextView um = knopf(this, "Umriss", PN, LN, EM2, 14);
            um.setOnClickListener(v -> {
                Bitmap b = dv.motivRendern();
                if (b == null) { toast("Noch kein Motiv da"); return; }
                stencilZeigen(b);
            });
            LinearLayout fz = new LinearLayout(this);
            fz.addView(fertig, weight(1.4f, -2, 3)); fz.addView(um, weight(1f, -2, 3));
            reg.addView(fz, lp(-1, -2, 0, 10, 0, 0));
        } else
        reg.addView(az, lp(-1, -2, 0, 10, 0, 0));
        kHide.add(az);
        w.addView(reg, new LinearLayout.LayoutParams(-1, -2));
        zeige(w, false);
    }



    /** Rand (links/rechts) des Koerperteils je Bildzeile fuer alle 12 Ansichten. */
    int[][][] silhouetten(String satz) {
        int[][] L = new int[12][], R = new int[12][];
        for (int k = 0; k < 12; k++) {
            Bitmap b = koerperAsset(koerperDatei(null, satz, k), 1);
            if (b == null) return null;
            int w = b.getWidth(), h = b.getHeight();
            int pad = koerperPad(koerperDatei(null, satz, k), w, h);
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            L[k] = new int[h + 2 * pad]; R[k] = new int[h + 2 * pad];
            java.util.Arrays.fill(L[k], -1); java.util.Arrays.fill(R[k], -1);
            for (int y = 0; y < h; y++) {
                int l = -1, r = -1;
                for (int x = 0; x < w; x++) if ((px[y * w + x] >>> 24) > 110) { if (l < 0) l = x; r = x; }
                if (l >= 0) { L[k][y + pad] = l + pad; R[k][y + pad] = r + pad; }
            }
        }
        return new int[][][]{L, R};
    }


    // ------------------------------------------------------------------ 360-Grad fuer Kunden teilen
    void kundenAnsichtDialog(final DesignView dv) {
        if (!dv.hatMotiv()) { toast("Erst ein Motiv wählen"); return; }
        if (dv.wFoto && dv.wickelBereit()) {
            if (!dv.wickelAn()) { toast("Erst „Umwickeln“ einschalten"); return; }
            videoFoto(dv);
            return;
        }
        if (sp.getString("koerperInfo", "").split(";").length < 3) { toast("Zum Teilen zuerst ein drehbares Körperteil wählen (Arm, Bein, Kopf, ganzer Körper) oder ein Foto mit „Umwickeln“ nutzen"); return; }
        dialog().setTitle("Für Kunden teilen")
                .setItems(new String[]{"Video (dreht sich einmal rum)", "Collage (6 Ansichten in einem Bild)"}, (d, w) -> { if (w == 0) videoErzeugen(dv); else ansichtenErzeugen(dv, false); })
                .setNegativeButton("Abbrechen", null).show();
    }

    void ansichtenErzeugen(final DesignView dv, final boolean video) {
        String[] z = sp.getString("koerperInfo", "").split(";");
        final String satz = z[0]; final int k0 = Integer.parseInt(z[1]); final int ton = Integer.parseInt(z[2]);
        toast("Ansichten werden erstellt …");
        final Bitmap[] fr = new Bitmap[12];
        try {
            for (int i = 0; i < 12; i++) {
                int k = (k0 + i) % 12;
                Bitmap o = koerperHintergrund(koerperDatei(null, satz, k), ton);
                if (o == null) { toast("Ging nicht"); return; }
                dv.armErsetzen(o); dv.uvErzwinge(k * 2); dv.wickelFrame(k);
                Bitmap r = dv.rendern();
                float f = 1920f / Math.max(r.getWidth(), r.getHeight());
                fr[i] = f < 1f ? Bitmap.createScaledBitmap(r, Math.round(r.getWidth() * f), Math.round(r.getHeight() * f), true) : r;
            }
        } finally {
            dv.uvErzwinge(-1);
            Bitmap o = koerperHintergrund(koerperDatei(null, satz, k0), ton);
            if (o != null) { dv.armErsetzen(o); dv.wickelFrame(k0); }
        }
        bg.execute(() -> {
            boolean ok = false;
            File out = null;
            if (video) {
                try { out = videoSchreiben(fr); ok = out != null; } catch (Throwable t) { ok = false; }
                if (!ok) runOnUiThread(() -> toast("Video ging auf diesem Handy nicht – ich mache eine Collage"));
            }
            if (!ok) {
                try { out = collageSchreiben(fr); ok = out != null; } catch (Throwable t) { ok = false; }
            }
            final File fertig = out; final boolean isVideo = ok && out != null && out.getName().endsWith(".mp4");
            runOnUiThread(() -> {
                if (fertig == null) { toast("Ging nicht"); return; }
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType(isVideo ? "video/mp4" : "image/jpeg");
                    i.putExtra(Intent.EXTRA_STREAM, fpUri(fertig));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Teilen"));
                } catch (Throwable t) { toast("Teilen ging nicht"); }
            });
        });
    }


    /** Ein fertig gezeichnetes Bild vom Koerper in Stellung k (mit festgeklebtem Tattoo), auf dem Hauptthread gerendert. */
    Bitmap renderBild(final DesignView dv, String satz, int h, int u, int ton) throws InterruptedException {
        final Bitmap o = koerperHintergrund(koerperDateiH(satz, h, u), ton);
        if (o == null) return null;
        final int kk = h * (2 / u);
        final float kfl = h / (float) u;
        final Bitmap[] res = new Bitmap[1];
        final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
        runOnUiThread(() -> {
            try { dv.armErsetzen(o); dv.uvErzwinge(kk); dv.wickelFrame(kfl); res[0] = dv.rendern(); }
            catch (Throwable t) { res[0] = null; }
            finally { l.countDown(); }
        });
        l.await();
        return res[0];
    }

    /** Glattes 360-Grad-Video: 36 Zwischenbilder je Umdrehung (alle 10 Grad), Hintergrund weich ueberblendet. */
    void videoErzeugen(final DesignView dv) {
        String[] z = sp.getString("koerperInfo", "").split(";");
        final String satz = z[0]; final int k0 = Integer.parseInt(z[1]); final int ton = Integer.parseInt(z[2]);
        toast("Video wird erstellt – das dauert etwa eine Minute …");
        bg.execute(() -> {
            final int N = 72, W = 1080, H = 1920;
            byte[][] jp = new byte[N][];
            java.util.HashMap<Integer, Bitmap> cache = new java.util.HashMap<>();
            boolean ok = true;
            final boolean dreid = dv.hatDreid();
            final int U = (satz.equals("ganz") || satz.equals("ganz2")) ? 2 : 1;
            int lastKa = -1;
            Bitmap rCur = null, rNext = null;
            try {
                Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                for (int st = 0; st < N && ok; st++) {
                    final float kf = k0 + st / 6f;
                    final float pos = U * kf;
                    int ka = ((int) Math.floor(pos)) % (12 * U), kb = (ka + 1) % (12 * U);
                    float tt = pos - (float) Math.floor(pos);
                    if (dreid) {
                        // Festgeklebtes Tattoo: zwei echte Bilder (je mit eigener Hautkarte) ueberblenden
                        if (ka != lastKa) {
                            rCur = (rNext != null && lastKa >= 0) ? rNext : renderBild(dv, satz, ka, U, ton);
                            rNext = renderBild(dv, satz, kb, U, ton);
                            lastKa = ka;
                        }
                        if (rCur == null || rNext == null) { ok = false; break; }
                        Bitmap r = rCur.copy(Bitmap.Config.ARGB_8888, true);
                        if (tt > 0.02f) { Paint pa2 = new Paint(Paint.FILTER_BITMAP_FLAG); pa2.setAlpha(Math.round(tt * 255f)); new Canvas(r).drawBitmap(rNext, 0, 0, pa2); }
                        Bitmap fr = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
                        Canvas cv = new Canvas(fr);
                        cv.drawColor(0xFF2A2724);
                        float sc = Math.min((float) W / r.getWidth(), (float) H / r.getHeight());
                        float bw = r.getWidth() * sc, bh = r.getHeight() * sc;
                        cv.drawBitmap(r, null, new android.graphics.RectF((W - bw) / 2f, (H - bh) / 2f, (W + bw) / 2f, (H + bh) / 2f), pt);
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                        fr.compress(Bitmap.CompressFormat.JPEG, 92, bo);
                        jp[st] = bo.toByteArray();
                        fr.recycle(); r.recycle();
                        continue;
                    }
                    if (cache.size() > 3) cache.clear();
                    Bitmap A = cache.get(ka);
                    if (A == null) { A = koerperHintergrund(koerperDateiH(satz, ka, U), ton); cache.put(ka, A); }
                    Bitmap mix = A.copy(Bitmap.Config.ARGB_8888, true);
                    if (tt > 0.02f) {
                        Bitmap B = cache.get(kb);
                        if (B == null) { B = koerperHintergrund(koerperDateiH(satz, kb, U), ton); cache.put(kb, B); }
                        Paint pa = new Paint(Paint.FILTER_BITMAP_FLAG);
                        pa.setAlpha(Math.round(tt * 255f));
                        new Canvas(mix).drawBitmap(B, 0, 0, pa);
                    }
                    final Bitmap fm = mix; final Bitmap[] res = new Bitmap[1];
                    final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
                    runOnUiThread(() -> {
                        try { dv.armErsetzen(fm); dv.wickelFrame(kf); res[0] = dv.rendern(); }
                        catch (Throwable t) { res[0] = null; }
                        finally { l.countDown(); }
                    });
                    l.await();
                    Bitmap r = res[0];
                    if (r == null) { ok = false; break; }
                    Bitmap fr = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
                    Canvas cv = new Canvas(fr);
                    cv.drawColor(0xFF2A2724);
                    float sc = Math.min((float) W / r.getWidth(), (float) H / r.getHeight());
                    float bw = r.getWidth() * sc, bh = r.getHeight() * sc;
                    cv.drawBitmap(r, null, new android.graphics.RectF((W - bw) / 2f, (H - bh) / 2f, (W + bw) / 2f, (H + bh) / 2f), pt);
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    fr.compress(Bitmap.CompressFormat.JPEG, 92, bo);
                    jp[st] = bo.toByteArray();
                    fr.recycle();
                }
            } catch (Throwable t) { ok = false; }
            // Ansicht wie vorher herstellen
            final Bitmap zur = koerperHintergrund(koerperDatei(null, satz, k0), ton);
            runOnUiThread(() -> { dv.uvErzwinge(-1); if (zur != null) { dv.armErsetzen(zur); dv.wickelFrame(k0); } });
            File out = null;
            if (ok) { try { out = videoAusBildern(jp, W, H); } catch (Throwable t) { out = null; } }
            if (out == null) {
                runOnUiThread(() -> toast("Video ging auf diesem Handy nicht – ich mache eine Collage"));
                runOnUiThread(() -> ansichtenErzeugen(dv, false));
                return;
            }
            final File fertig = out;
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("video/mp4");
                    i.putExtra(Intent.EXTRA_STREAM, fpUri(fertig));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Teilen"));
                } catch (Throwable t) { toast("Teilen ging nicht"); }
            });
        });
    }

    /** Foto vom Arm: das umwickelte Motiv wandert einmal rund um den Arm (Arm bleibt still). */
    void videoFoto(final DesignView dv) {
        toast("Video wird erstellt – das dauert etwa eine Minute …");
        final float f0 = dv.wF;
        bg.execute(() -> {
            final int N = 72, W = 1080, H = 1920;
            byte[][] jp = new byte[N][];
            boolean ok = true;
            try {
                Paint pt = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                for (int st = 0; st < N && ok; st++) {
                    final float kf = f0 + 12f * st / N;
                    final Bitmap[] res = new Bitmap[1];
                    final Bitmap haut = dv.fotoGedreht(kf);
                    final java.util.concurrent.CountDownLatch l = new java.util.concurrent.CountDownLatch(1);
                    runOnUiThread(() -> {
                        try { if (haut != null) dv.armErsetzen(haut); dv.wickelFrame(kf); res[0] = dv.rendern(); }
                        catch (Throwable t) { res[0] = null; }
                        finally { l.countDown(); }
                    });
                    l.await();
                    Bitmap r = res[0];
                    if (r == null) { ok = false; break; }
                    Bitmap fr = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
                    Canvas cv = new Canvas(fr);
                    cv.drawColor(0xFF000000);
                    float sc = Math.min((float) W / r.getWidth(), (float) H / r.getHeight());
                    float bw = r.getWidth() * sc, bh = r.getHeight() * sc;
                    cv.drawBitmap(r, null, new android.graphics.RectF((W - bw) / 2f, (H - bh) / 2f, (W + bw) / 2f, (H + bh) / 2f), pt);
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    fr.compress(Bitmap.CompressFormat.JPEG, 92, bo);
                    jp[st] = bo.toByteArray();
                    fr.recycle();
                }
            } catch (Throwable t) { ok = false; }
            runOnUiThread(() -> dv.fotoDrehen(f0));
            File out = null;
            if (ok) { try { out = videoAusBildern(jp, W, H); } catch (Throwable t) { out = null; } }
            if (out == null) { runOnUiThread(() -> toast("Video ging auf diesem Handy nicht")); return; }
            final File fertig = out;
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND);
                    i.setType("video/mp4");
                    i.putExtra(Intent.EXTRA_STREAM, fpUri(fertig));
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i, "Teilen"));
                } catch (Throwable t) { toast("Teilen ging nicht"); }
            });
        });
    }

    File videoAusBildern(byte[][] jp, int W, int H) throws Exception {
        File out = new File(getCacheDir(), "ansicht_360.mp4");
        out.delete();
        android.media.MediaFormat fmt = android.media.MediaFormat.createVideoFormat("video/avc", W, H);
        fmt.setInteger(android.media.MediaFormat.KEY_COLOR_FORMAT, android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(android.media.MediaFormat.KEY_BIT_RATE, 9000000);
        fmt.setInteger(android.media.MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(android.media.MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        android.media.MediaCodec enc = android.media.MediaCodec.createEncoderByType("video/avc");
        enc.configure(fmt, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE);
        android.view.Surface surf = enc.createInputSurface();
        enc.start();
        android.media.MediaMuxer mux = new android.media.MediaMuxer(out.getAbsolutePath(), android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        android.media.MediaCodec.BufferInfo bi = new android.media.MediaCodec.BufferInfo();
        int[] track = {-1}; boolean[] gestartet = {false}; long[] basis = {-1};
        boolean ok = false;
        try {
            long start = System.nanoTime(); long nr = 0;
            for (int runde = 0; runde < 2; runde++) {
                for (int i = 0; i < jp.length; i++) {
                    Bitmap b = android.graphics.BitmapFactory.decodeByteArray(jp[i], 0, jp[i].length);
                    for (int rep = 0; rep < 4; rep++) {
                        long due = start + nr * 33333333L; nr++;
                        long warte = (due - System.nanoTime()) / 1000000L;
                        if (warte > 0) Thread.sleep(warte);
                        Canvas c = surf.lockCanvas(null);
                        c.drawBitmap(b, 0, 0, null);
                        surf.unlockCanvasAndPost(c);
                        videoLeeren(enc, mux, bi, track, gestartet, basis, false);
                    }
                    b.recycle();
                }
            }
            enc.signalEndOfInputStream();
            videoLeeren(enc, mux, bi, track, gestartet, basis, true);
            ok = gestartet[0];
        } finally {
            try { enc.stop(); } catch (Throwable ignored) { }
            enc.release();
            try { if (gestartet[0]) mux.stop(); } catch (Throwable ignored) { }
            mux.release();
            surf.release();
        }
        return ok ? out : null;
    }

    File collageSchreiben(Bitmap[] fr) throws Exception {
        int[] idx = {0, 2, 4, 6, 8, 10};
        int tw = 640, th = Math.round(640f * fr[0].getHeight() / fr[0].getWidth());
        Bitmap c = Bitmap.createBitmap(tw * 3, th * 2, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(c);
        cv.drawColor(0xFF2A2724);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        for (int n = 0; n < 6; n++) {
            Bitmap b = fr[idx[n]];
            cv.drawBitmap(b, null, new android.graphics.Rect((n % 3) * tw, (n / 3) * th, (n % 3 + 1) * tw, (n / 3 + 1) * th), p);
        }
        File f = new File(getCacheDir(), "ansicht_collage.jpg");
        try (FileOutputStream fo = new FileOutputStream(f)) { c.compress(Bitmap.CompressFormat.JPEG, 95, fo); }
        return f;
    }

    File videoSchreiben(Bitmap[] fr) throws Exception {
        final int W = 1080, H = 1920;
        File out = new File(getCacheDir(), "ansicht_360.mp4");
        out.delete();
        android.media.MediaFormat fmt = android.media.MediaFormat.createVideoFormat("video/avc", W, H);
        fmt.setInteger(android.media.MediaFormat.KEY_COLOR_FORMAT, android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        fmt.setInteger(android.media.MediaFormat.KEY_BIT_RATE, 9000000);
        fmt.setInteger(android.media.MediaFormat.KEY_FRAME_RATE, 30);
        fmt.setInteger(android.media.MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        android.media.MediaCodec enc = android.media.MediaCodec.createEncoderByType("video/avc");
        enc.configure(fmt, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE);
        android.view.Surface surf = enc.createInputSurface();
        enc.start();
        android.media.MediaMuxer mux = new android.media.MediaMuxer(out.getAbsolutePath(), android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        android.media.MediaCodec.BufferInfo bi = new android.media.MediaCodec.BufferInfo();
        int[] track = {-1}; boolean[] gestartet = {false}; long[] basis = {-1};
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        boolean ok = false;
        try {
            for (int runde = 0; runde < 2; runde++) {
                for (int i = 0; i < 12; i++) {
                    Bitmap b = fr[i];
                    float sc = Math.min((float) W / b.getWidth(), (float) H / b.getHeight());
                    float bw = b.getWidth() * sc, bh = b.getHeight() * sc;
                    for (int rep = 0; rep < 6; rep++) {
                        Canvas c = surf.lockCanvas(null);
                        c.drawColor(0xFF2A2724);
                        c.drawBitmap(b, null, new android.graphics.RectF((W - bw) / 2f, (H - bh) / 2f, (W + bw) / 2f, (H + bh) / 2f), p);
                        surf.unlockCanvasAndPost(c);
                        videoLeeren(enc, mux, bi, track, gestartet, basis, false);
                        Thread.sleep(33);
                    }
                }
            }
            enc.signalEndOfInputStream();
            videoLeeren(enc, mux, bi, track, gestartet, basis, true);
            ok = gestartet[0];
        } finally {
            try { enc.stop(); } catch (Throwable ignored) { }
            enc.release();
            try { if (gestartet[0]) mux.stop(); } catch (Throwable ignored) { }
            mux.release();
            surf.release();
        }
        return ok ? out : null;
    }

    void videoLeeren(android.media.MediaCodec enc, android.media.MediaMuxer mux, android.media.MediaCodec.BufferInfo bi,
                     int[] track, boolean[] gestartet, long[] basis, boolean ende) {
        int leer = 0;
        while (true) {
            int idx = enc.dequeueOutputBuffer(bi, 10000);
            if (idx == android.media.MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!ende || ++leer > 300) return;
                continue;
            } else if (idx == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                track[0] = mux.addTrack(enc.getOutputFormat()); mux.start(); gestartet[0] = true;
            } else if (idx >= 0) {
                java.nio.ByteBuffer buf = enc.getOutputBuffer(idx);
                if ((bi.flags & android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) bi.size = 0;
                if (bi.size > 0 && gestartet[0] && buf != null) {
                    if (basis[0] < 0) basis[0] = bi.presentationTimeUs;
                    bi.presentationTimeUs -= basis[0];
                    buf.position(bi.offset); buf.limit(bi.offset + bi.size);
                    mux.writeSampleData(track[0], buf, bi);
                }
                enc.releaseOutputBuffer(idx, false);
                if ((bi.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }
    }

    /** Motiv um Arm oder Bein legen (Zylinder): ein/aus und Breite. */
    void umwickelnDialog(final DesignView dv) {
        String[] z = sp.getString("koerperInfo", "").split(";");
        // Gilt nur, wenn das Hintergrundbild seit der Wahl nicht durch ein eigenes Foto ersetzt wurde
        final boolean vorlage = z.length >= 3 && (z[0].equals("arm") || z[0].equals("bein"))
                && Math.abs(sp.getLong("koerperStempel", 0L) - designDatei("arm.jpg").lastModified()) < 2000;
        if (!vorlage && !(dv.wFoto && dv.wickelBereit())) {
            if (dv.arm == null) { toast("Erst ein Hintergrundbild wählen"); return; }
            boolean koerperVorlage = z.length >= 3 && (z[0].equals("ganz") || z[0].equals("ganz2") || z[0].equals("kopf"))
                    && Math.abs(sp.getLong("koerperStempel", 0L) - designDatei("arm.jpg").lastModified()) < 2000;
            if (koerperVorlage) {
                Bitmap mk = (z[0].equals("ganz") || z[0].equals("ganz2")) ? koerperAsset("koerper_maske_" + z[0] + "_" + (((Integer.parseInt(z[1]) % 12) + 12) % 12) + ".png", 1) : null;
                int mp = Math.round(1800 * 0.02f);
                if (dv.armAuto(mk, 4, mp, () -> umwickelnDialog(dv))) return;
            }
            toast("Vier Punkte an die Körperkanten tippen");
            dv.armMarkieren(() -> umwickelnDialog(dv));
            return;
        }
        final String satz = vorlage ? z[0] : "arm"; final int frame = vorlage ? Integer.parseInt(z[1]) : 0;
        if (vorlage && (!dv.wickelBereit() || dv.wFoto)) {
            toast("Einen Moment …");
            bg.execute(() -> {
                final int[][][] si = silhouetten(satz);
                runOnUiThread(() -> {
                    if (si == null) { toast("Ging nicht"); return; }
                    dv.wickelDaten(si[0], si[1], frame);
                    umwickelnDialog(dv);
                });
            });
            return;
        }
        final LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(14), dp(6), dp(14), dp(2));
        final TextView an = knopf(this, dv.wickelAn() ? "Um den Körper gelegt: AN" : "Um den Körper gelegt: AUS", dv.wickelAn() ? EM : PN, dv.wickelAn() ? 0 : LN, TX, 14);
        b.addView(an, new LinearLayout.LayoutParams(-1, -2));
        b.addView(tv(this, "BREITE RUM UM DEN KÖRPER  (schmal = nur vorne)", 11, GR, true), lp(-2, -2, 0, 6, 0, 0));
        final SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(Math.max(0, Math.min(100, Math.round((dv.wickelBreite() - 0.3f) / 2.2f * 100f))));
        sb.setProgressTintList(ColorStateList.valueOf(EM)); sb.setThumbTintList(ColorStateList.valueOf(TX));
        b.addView(sb, lp(-1, -2, 0, 2, 0, 2));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { if (u) dv.wickelBreite(0.3f + 2.2f * p / 100f); }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { }
        });
        final android.app.AlertDialog[] dlgW = new android.app.AlertDialog[1];
        if (dv.wFoto) {
            final boolean dreh = false;   // Drehen am Foto entfaellt, das macht der 3D-Koerper
            final TextView dl = tv(this, "UM DEN ARM DREHEN", 11, GR, true);
            b.addView(dl, lp(-2, -2, 0, 4, 0, 0));
            final SeekBar sd = new SeekBar(this);
            if (!dreh) { dl.setVisibility(View.GONE); sd.setVisibility(View.GONE); }
            sd.setMax(360);
            sd.setProgressTintList(ColorStateList.valueOf(EM)); sd.setThumbTintList(ColorStateList.valueOf(TX));
            b.addView(sd, lp(-1, -2, 0, 2, 0, 2));
            sd.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onProgressChanged(SeekBar s, int p, boolean u) { if (u) dv.fotoDrehen(p / 30f); }
                public void onStartTrackingTouch(SeekBar s) { }
                public void onStopTrackingTouch(SeekBar s) { }
            });
            TextView neu = knopf(this, "Armkanten neu setzen", PN, LN, TX, 12);
            neu.setOnClickListener(v -> { if (dlgW[0] != null) dlgW[0].dismiss(); if (dv.wickelAn()) dv.wickelUmschalten(); dv.fotoDrehen(0); dv.armMarkieren(() -> umwickelnDialog(dv)); toast("Vier Punkte an die Armkanten tippen"); });
            b.addView(neu, lp(-1, -2, 0, 4, 0, 2));
        }
        an.setOnClickListener(v -> {
            boolean ein = dv.wickelUmschalten();
            an.setText(ein ? "Um den Körper gelegt: AN" : "Um den Körper gelegt: AUS");
        });
        final TextView fertigK = knopf(this, "Fertig", EM, 0, TX, 14);
        fertigK.setOnClickListener(v -> { if (dlgW[0] != null) dlgW[0].dismiss(); });
        b.addView(fertigK, lp(-1, -2, 0, 4, 0, 6));
        dlgW[0] = heller(dialog().setView(b).show());
    }

    /** Hintergrundbild drehen: 90-Grad-Knoepfe und feiner Regler. */
    void hintergrundDrehenDialog(final DesignView dv) {
        if (dv.armOrig == null) { toast("Kein Hintergrundbild vorhanden"); return; }
        final LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setPadding(dp(18), dp(10), dp(18), dp(6));
        final TextView grad = tv(this, Math.round(dv.armWinkel) + "°", 18, EM2, true);
        b.addView(grad);
        final SeekBar sb = new SeekBar(this);
        sb.setMax(360); sb.setProgress(Math.round(dv.armWinkel) % 361);
        sb.setProgressTintList(ColorStateList.valueOf(EM)); sb.setThumbTintList(ColorStateList.valueOf(TX));
        b.addView(sb, lp(-1, -2, 0, 8, 0, 8));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s, int p, boolean u) { if (u) grad.setText(p + "°"); }
            public void onStartTrackingTouch(SeekBar s) { }
            public void onStopTrackingTouch(SeekBar s) { dv.armDrehen(s.getProgress()); }
        });
        LinearLayout z = new LinearLayout(this);
        TextView l = knopf(this, "⟲ 90°", PN, LN, TX, 14);
        TextView r = knopf(this, "⟳ 90°", PN, LN, TX, 14);
        l.setOnClickListener(v -> { dv.armDrehen(dv.armWinkel - 90f); sb.setProgress(Math.round(dv.armWinkel)); grad.setText(Math.round(dv.armWinkel) + "°"); });
        r.setOnClickListener(v -> { dv.armDrehen(dv.armWinkel + 90f); sb.setProgress(Math.round(dv.armWinkel)); grad.setText(Math.round(dv.armWinkel) + "°"); });
        z.addView(l, weight(1f, -2, 6)); z.addView(r, weight(1f, -2, 6));
        b.addView(z, lp(-1, -2, 0, 4, 0, 4));
        heller(dialog().setTitle("Hintergrund drehen").setView(b).setPositiveButton("Fertig", null).show());
    }

    /** JPEG kennt keine Durchsichtigkeit: auf dunklen Grund legen. */
    static Bitmap flach(Bitmap b) {
        Bitmap o = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(o);
        c.drawColor(0xFF2A2321);
        c.drawBitmap(b, 0, 0, null);
        return o;
    }

    void designSpeichern(final DesignView dv) { designAblegen(dv.rendern()); }

    // ------------------------------------------------------------------ Mehr

    // ------------------------------------------------------------------ Gold-Bausteine
    View segment(final String[] n, final int[] sel, final Runnable ch) {
        final LinearLayout r = new LinearLayout(this);
        final TextView[] t = new TextView[n.length];
        final Runnable malen = () -> {
            for (int i = 0; i < t.length; i++) {
                t[i].setBackground(i == sel[0] ? Ui.voll(EM) : new Ui.Cut(PN, LN, 1, 10));
                t[i].setTextColor(i == sel[0] ? DUNKELGOLD : GR);
            }
        };
        for (int i = 0; i < n.length; i++) {
            final int k = i;
            t[i] = tv(this, n[i], 14, GR, true);
            t[i].setGravity(Gravity.CENTER);
            t[i].setPadding(0, dp(12), 0, dp(12));
            t[i].setOnClickListener(v -> { sel[0] = k; malen.run(); if (ch != null) ch.run(); });
            r.addView(t[i], weight(1f, -2, 3));
        }
        malen.run();
        return r;
    }

    View statusChip(JSONObject t) {
        String txt; int f;
        if ("anfrage".equals(t.optString("status"))) { txt = "Anfrage"; f = 0xFF5AB4FF; }
        else if (t.optBoolean("bezahlt")) { txt = "Bezahlt"; f = EM; }
        else { txt = "Bestätigt"; f = GRUEN; }
        TextView c = tv(this, txt, 11, f, true);
        c.setPadding(dp(10), dp(3), dp(10), dp(3));
        c.setBackground(new Ui.Cut((f & 0x00FFFFFF) | 0x26000000, f, 1, 8));
        return c;
    }

    View kachel(int icon, String label, String wert, String sub, int wertFarbe) {
        LinearLayout k = new LinearLayout(this);
        k.setOrientation(LinearLayout.VERTICAL);
        k.setPadding(dp(14), dp(14), dp(14), dp(14));
        k.setBackground(Ui.karte());
        LinearLayout o = new LinearLayout(this); o.setGravity(Gravity.CENTER_VERTICAL);
        ImageView iv = new ImageView(this); iv.setImageDrawable(new Ui.Icon(icon, EM));
        o.addView(iv, lp(dp(18), dp(18), 0, 0, 8, 0));
        TextView l = tv(this, label, 12, GR, true); l.setMaxLines(1);
        o.addView(l);
        k.addView(o);
        TextView w = tv(this, wert, 21, wertFarbe, true); w.setPadding(0, dp(10), 0, 0); w.setMaxLines(1);
        w.setSingleLine(true);
        k.addView(w);
        TextView sb = tv(this, sub, 12, GR, false); sb.setPadding(0, dp(3), 0, 0); sb.setMaxLines(2);
        k.addView(sb);
        return k;
    }

    View avatar(String name, int groesse) {
        String in = name != null && name.trim().length() > 0 ? name.trim().substring(0, 1).toUpperCase() : "?";
        TextView a = tv(this, in, groesse * 0.42f, EM, true);
        a.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        g.setColor(0xFF2A2214); g.setStroke(dp(1), 0xFF5A4720);
        a.setBackground(g);
        a.setLayoutParams(new LinearLayout.LayoutParams(dp(groesse), dp(groesse)));
        return a;
    }

    // ------------------------------------------------------------------ Start
    void tabStart() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(20), dp(24), dp(20), dp(24));
        LinearLayout kopf = new LinearLayout(this);
        kopf.setGravity(Gravity.CENTER_VERTICAL);
        ImageView lg = new ImageView(this); lg.setImageDrawable(new Ui.Logo());
        kopf.addView(lg, lp(dp(54), dp(54), 0, 0, 12, 0));
        LinearLayout nm = new LinearLayout(this); nm.setOrientation(LinearLayout.VERTICAL);
        nm.addView(tv(this, "STICHTAG", 24, EM, true));
        nm.addView(tv(this, fmt("EEEE, d. MMMM", System.currentTimeMillis()), 13, GR, false));
        kopf.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView zahn = new ImageView(this);
        zahn.setImageDrawable(new Ui.Icon(5, GR));
        zahn.setPadding(dp(8), dp(8), dp(8), dp(8));
        zahn.setOnClickListener(v -> { tab = 3; navMarkieren(); tabMehr(); });
        kopf.addView(zahn, new LinearLayout.LayoutParams(dp(44), dp(44)));
        c.addView(kopf);
        c.addView(raum(20));

        long jetzt = System.currentTimeMillis(), heute = tagStart(jetzt);
        List<JSONObject> alle = Store.termine(0, Long.MAX_VALUE);
        JSONObject next = null; int anfragen = 0;
        for (JSONObject t : alle) {
            long ende = t.optLong("start") + t.optInt("dauer", 60) * 60000L;
            if (ende < jetzt) continue;
            if ("anfrage".equals(t.optString("status"))) { anfragen++; continue; }
            if (next == null) next = t;
        }
        String nText = "–", nSub = "Keine Termine geplant";
        if (next != null) {
            boolean h = tagStart(next.optLong("start")) == heute;
            nText = (h ? "Heute " : fmt("EEE, d. MMM", next.optLong("start")) + " ") + fmt("HH:mm", next.optLong("start"));
            nSub = Store.kundenName(next);
        }
        double hEin = summeBezahlt(heute, tagPlus(heute, 1));
        int hAnz = Store.termine(heute, tagPlus(heute, 1)).size();
        double[] offen = offenSumme();

        LinearLayout r1 = new LinearLayout(this);
        r1.addView(kachel(7, "Nächster Termin", nText, nSub, TX), weight(1f, -2, 4));
        r1.addView(kachel(8, "Heutige Einnahmen", eur(hEin), hAnz + (hAnz == 1 ? " Termin heute" : " Termine heute"), EM2), weight(1f, -2, 4));
        c.addView(r1, new LinearLayout.LayoutParams(-1, -2));
        c.addView(raum(8));
        LinearLayout r2 = new LinearLayout(this);
        View ka = kachel(9, "Neue Anfragen", String.valueOf(anfragen), anfragen == 1 ? "Anfrage wartet" : "Anfragen warten", 0xFF5AB4FF);
        ka.setOnClickListener(v -> { tab = 0; navMarkieren(); tabTermine(); });
        r2.addView(ka, weight(1f, -2, 4));
        View ko = kachel(10, "Offene Zahlungen", eur(offen[0]), (int) offen[1] + (offen[1] == 1 ? " Termin" : " Termine"), TX);
        ko.setOnClickListener(v -> tabZeigen(5));
        r2.addView(ko, weight(1f, -2, 4));
        c.addView(r2, new LinearLayout.LayoutParams(-1, -2));

        c.addView(tv(this, "NÄCHSTE KUNDEN", 12, EM, true), lp(-2, -2, 2, 26, 0, 10));
        int n = 0;
        for (JSONObject t : alle) {
            if (n >= 3) break;
            long ende = t.optLong("start") + t.optInt("dauer", 60) * 60000L;
            if (ende < jetzt || "anfrage".equals(t.optString("status"))) continue;
            n++;
            LinearLayout z = new LinearLayout(this);
            z.setGravity(Gravity.CENTER_VERTICAL);
            z.setPadding(dp(14), dp(12), dp(14), dp(12));
            z.setBackground(Ui.karte());
            String kn = Store.kundenName(t);
            View av = avatar(kn, 44);
            z.addView(av, lp(dp(44), dp(44), 0, 0, 12, 0));
            LinearLayout m = new LinearLayout(this); m.setOrientation(LinearLayout.VERTICAL);
            TextView a = tv(this, kn, 17, TX, true); a.setMaxLines(1); a.setEllipsize(TextUtils.TruncateAt.END);
            m.addView(a);
            String sub = t.optString("motiv").length() > 0 ? t.optString("motiv") : "Kein Motiv eingetragen";
            TextView b = tv(this, sub, 13, GR, false); b.setMaxLines(1); b.setEllipsize(TextUtils.TruncateAt.END);
            m.addView(b);
            z.addView(m, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout rr = new LinearLayout(this); rr.setOrientation(LinearLayout.VERTICAL); rr.setGravity(Gravity.END);
            rr.addView(tv(this, fmt("HH:mm", t.optLong("start")), 17, EM2, true));
            rr.addView(tv(this, tagStart(t.optLong("start")) == heute ? "Heute" : fmt("EEE, d. MMM", t.optLong("start")), 12, GR, false));
            z.addView(rr);
            final long tid = t.optLong("id");
            z.setOnClickListener(v -> terminSeite(tid, 0, 0));
            c.addView(z, lp(-1, -2, 0, 0, 0, 8));
        }
        if (n == 0) c.addView(tv(this, "Keine kommenden Termine", 14, GR, false), lp(-2, -2, 2, 0, 0, 8));

        TextView neu = knopf(this, "+  Neuer Termin", EM, 0, DUNKELGOLD, 16);
        neu.setOnClickListener(v -> terminSeite(0, heute + 10 * 3600000L, 0));
        c.addView(neu, lp(-1, -2, 0, 18, 0, 0));
        zeige(alsSeite(c), true);
    }

    double summeBezahlt(long von, long bis) {
        double s = 0;
        for (JSONObject t : Store.termine(von, bis)) if (t.optBoolean("bezahlt")) s += t.optDouble("preis", 0);
        return s;
    }

    double[] offenSumme() {
        long jetzt = System.currentTimeMillis();
        double s = 0; int n = 0;
        for (JSONObject t : Store.termine(0, jetzt)) {
            if ("anfrage".equals(t.optString("status")) || t.optBoolean("bezahlt")) continue;
            double o = Math.max(0, t.optDouble("preis", 0) - t.optDouble("anzahlung", 0));
            if (o > 0) { s += o; n++; }
        }
        return new double[]{s, n};
    }

    // ------------------------------------------------------------------ Finanzen
    int finArt = 1;

    long periode(int art, int versatz) {
        Calendar k = kal(tagStart(System.currentTimeMillis()));
        if (art == 0) { k.add(Calendar.DAY_OF_YEAR, -((k.get(Calendar.DAY_OF_WEEK) + 5) % 7)); k.add(Calendar.WEEK_OF_YEAR, versatz); }
        else if (art == 1) { k.set(Calendar.DAY_OF_MONTH, 1); k.add(Calendar.MONTH, versatz); }
        else { k.set(Calendar.DAY_OF_YEAR, 1); k.add(Calendar.YEAR, versatz); }
        return k.getTimeInMillis();
    }

    static class Balken extends View {
        double[] w; String[] l; final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Balken(Context c, double[] w, String[] l) { super(c); this.w = w; this.l = l; }
        @Override protected void onDraw(Canvas c) {
            int W = getWidth(), H = getHeight();
            float unten = H - dp(20);
            double max = 1; for (double v : w) max = Math.max(max, v);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(1)); p.setColor(0xFF2A2318);
            for (int i = 0; i < 4; i++) { float y = unten * i / 3f + dp(2); c.drawLine(0, y, W, y, p); }
            p.setStyle(Paint.Style.FILL);
            float slot = W / (float) w.length, bw = Math.min(slot * 0.6f, dp(26));
            for (int i = 0; i < w.length; i++) {
                float x = slot * i + (slot - bw) / 2f;
                float h = (float) (w[i] / max) * (unten - dp(6));
                p.setShader(new android.graphics.LinearGradient(0, unten - h, 0, unten, 0xFFF6D585, 0xFFB98529, android.graphics.Shader.TileMode.CLAMP));
                if (h > 0) c.drawRoundRect(new android.graphics.RectF(x, unten - h, x + bw, unten), dp(4), dp(4), p);
                p.setShader(null);
                if (l[i] != null) { p.setColor(0xFF9A9286); p.setTextSize(dp(11)); p.setTextAlign(Paint.Align.CENTER); c.drawText(l[i], x + bw / 2f, H - dp(4), p); }
            }
        }
    }

    void tabFinanzen() {
        final LinearLayout c = spalte("Überblick", "Finanzen");
        final int[] art = {finArt};
        c.addView(segment(new String[]{"Woche", "Monat", "Jahr"}, art, () -> { finArt = art[0]; tabFinanzen(); }), new LinearLayout.LayoutParams(-1, -2));
        c.addView(raum(16));
        long von = periode(finArt, 0), bis = periode(finArt, 1), vVon = periode(finArt, -1);
        double ein = summeBezahlt(von, bis), vor = summeBezahlt(vVon, von);
        double aus = 0;
        for (JSONObject a : Store.liste("ausgaben")) { long d = a.optLong("datum"); if (d >= von && d < bis) aus += a.optDouble("betrag", 0); }
        double anz = 0;
        for (JSONObject t : Store.termine(von, bis)) if (!"anfrage".equals(t.optString("status"))) anz += t.optDouble("anzahlung", 0);
        double[] offen = offenSumme();

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(16), dp(16), dp(12));
        box.setBackground(Ui.karte());
        box.addView(tv(this, finArt == 0 ? "UMSATZ DIESE WOCHE" : finArt == 1 ? "UMSATZ " + fmt("MMMM", von).toUpperCase() : "UMSATZ " + fmt("yyyy", von), 12, GR, true));
        box.addView(tv(this, eur(ein), 34, EM2, true));
        String pr;
        if (vor > 0) { long pc = Math.round((ein - vor) / vor * 100); pr = (pc >= 0 ? "▲ +" : "▼ ") + pc + " % zur Vorperiode"; }
        else pr = "Vorperiode: " + eur(vor);
        box.addView(tv(this, pr, 13, vor > 0 && ein < vor ? EM : GRUEN, false));
        int nb = finArt == 0 ? 7 : finArt == 1 ? kal(von).getActualMaximum(Calendar.DAY_OF_MONTH) : 12;
        double[] w = new double[nb]; String[] lb = new String[nb];
        String[] wt = {"Mo", "Di", "Mi", "Do", "Fr", "Sa", "So"};
        String[] mn = {"J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D"};
        for (JSONObject t : Store.termine(von, bis)) {
            if (!t.optBoolean("bezahlt")) continue;
            Calendar k = kal(t.optLong("start"));
            int i = finArt == 0 ? (k.get(Calendar.DAY_OF_WEEK) + 5) % 7 : finArt == 1 ? k.get(Calendar.DAY_OF_MONTH) - 1 : k.get(Calendar.MONTH);
            if (i >= 0 && i < nb) w[i] += t.optDouble("preis", 0);
        }
        for (int i = 0; i < nb; i++) lb[i] = finArt == 0 ? wt[i] : finArt == 2 ? mn[i] : ((i + 1) % 5 == 0 || i == 0 ? String.valueOf(i + 1) : null);
        box.addView(new Balken(this, w, lb), lp(-1, dp(150), 0, 12, 0, 0));
        c.addView(box, new LinearLayout.LayoutParams(-1, -2));
        c.addView(raum(8));

        LinearLayout r = new LinearLayout(this);
        r.addView(kachel(8, "Ausgaben", eur(aus), "in dieser Zeit", TX), weight(1f, -2, 3));
        r.addView(kachel(7, "Anzahlungen", eur(anz), "angenommen", TX), weight(1f, -2, 3));
        r.addView(kachel(10, "Offen", eur(offen[0]), (int) offen[1] + " Termine", EM2), weight(1f, -2, 3));
        c.addView(r, new LinearLayout.LayoutParams(-1, -2));

        // Ausgaben
        LinearLayout ah = new LinearLayout(this); ah.setGravity(Gravity.CENTER_VERTICAL);
        ah.addView(tv(this, "AUSGABEN", 12, EM, true), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView ad = knopf(this, "+ Ausgabe", PN, LN, EM2, 12);
        ad.setOnClickListener(v -> ausgabeDialog());
        ah.addView(ad, new LinearLayout.LayoutParams(-2, dp(38)));
        c.addView(ah, lp(-1, -2, 2, 26, 0, 10));
        int na = 0;
        for (final JSONObject a : Store.liste("ausgaben")) {
            long d = a.optLong("datum");
            if (d < von || d >= bis) continue;
            na++;
            LinearLayout z = new LinearLayout(this); z.setGravity(Gravity.CENTER_VERTICAL);
            z.setPadding(dp(14), dp(12), dp(14), dp(12)); z.setBackground(Ui.karte());
            LinearLayout m = new LinearLayout(this); m.setOrientation(LinearLayout.VERTICAL);
            m.addView(tv(this, a.optString("titel"), 16, TX, true));
            m.addView(tv(this, fmt("d. MMM yyyy", d), 12, GR, false));
            z.addView(m, new LinearLayout.LayoutParams(0, -2, 1f));
            z.addView(tv(this, "−" + eur(a.optDouble("betrag", 0)), 16, TX, true));
            z.setOnLongClickListener(v -> {
                dialog().setTitle("Ausgabe löschen?").setPositiveButton("Löschen", (dd, ww) -> { Store.entferne("ausgaben", a.optLong("id")); Store.save(); tabFinanzen(); })
                        .setNegativeButton("Abbrechen", null).show();
                return true;
            });
            c.addView(z, lp(-1, -2, 0, 0, 0, 8));
        }
        if (na == 0) c.addView(tv(this, "Keine Ausgaben in dieser Zeit", 14, GR, false), lp(-2, -2, 2, 0, 0, 8));
        else c.addView(tv(this, "Lange drücken zum Löschen", 11, GR, false), lp(-2, -2, 2, 0, 0, 0));

        // Top Motive
        c.addView(tv(this, "TOP MOTIVE", 12, EM, true), lp(-2, -2, 2, 26, 0, 10));
        java.util.LinkedHashMap<String, double[]> mo = new java.util.LinkedHashMap<>();
        for (JSONObject t : Store.termine(von, bis)) {
            String m = t.optString("motiv").trim();
            if (m.length() == 0 || "anfrage".equals(t.optString("status"))) continue;
            String key = m.toLowerCase(Locale.GERMAN);
            double[] v = mo.get(key); if (v == null) { v = new double[2]; mo.put(key, v); }
            v[0] += 1; v[1] += t.optDouble("preis", 0);
        }
        List<java.util.Map.Entry<String, double[]>> es = new ArrayList<>(mo.entrySet());
        java.util.Collections.sort(es, (x, y) -> Double.compare(y.getValue()[1] + y.getValue()[0], x.getValue()[1] + x.getValue()[0]));
        for (int i = 0; i < Math.min(3, es.size()); i++) {
            String nm = es.get(i).getKey(); nm = nm.substring(0, 1).toUpperCase() + nm.substring(1);
            LinearLayout z = new LinearLayout(this); z.setGravity(Gravity.CENTER_VERTICAL);
            z.setPadding(dp(14), dp(12), dp(14), dp(12)); z.setBackground(Ui.karte());
            z.addView(tv(this, (i + 1) + "", 16, EM, true), lp(dp(24), -2, 0, 0, 6, 0));
            TextView a = tv(this, nm, 16, TX, true); a.setMaxLines(1); a.setEllipsize(TextUtils.TruncateAt.END);
            z.addView(a, new LinearLayout.LayoutParams(0, -2, 1f));
            z.addView(tv(this, (int) es.get(i).getValue()[0] + "× · " + eur(es.get(i).getValue()[1]), 14, GR, false));
            c.addView(z, lp(-1, -2, 0, 0, 0, 8));
        }
        if (es.isEmpty()) c.addView(tv(this, "Noch keine Motive in dieser Zeit", 14, GR, false), lp(-2, -2, 2, 0, 0, 8));
        zeige(alsSeite(c), true);
    }

    void ausgabeDialog() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(20), dp(10), dp(20), 0);
        final EditText t = eingabe("z. B. Farbe, Nadeln", "", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        final EditText b = eingabe("Betrag (€)", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        feld(l, "Bezeichnung", t);
        feld(l, "Betrag (€)", b);
        dialog().setTitle("Neue Ausgabe").setView(l).setPositiveButton("Speichern", (d, w) -> {
            double v = zahl(b.getText().toString());
            if (v <= 0) { toast("Bitte einen Betrag eingeben"); return; }
            try {
                JSONObject o = new JSONObject();
                o.put("id", Store.neueId());
                o.put("datum", System.currentTimeMillis());
                o.put("betrag", v);
                o.put("titel", t.getText().toString().trim().length() > 0 ? t.getText().toString().trim() : "Ausgabe");
                Store.arr("ausgaben").put(o);
                Store.save();
            } catch (Throwable e) { toast("Speichern ging nicht"); }
            tabFinanzen();
        }).setNegativeButton("Abbrechen", null).show();
    }

    void tabMehr() {
        LinearLayout c = spalte("Einstellungen", "Mehr");
        c.addView(tv(this, "TEXT FÜR DIE WHATSAPP-ERINNERUNG", 12, EM, true), lp(-2, -2, 0, 0, 0, 10));
        final EditText wa = eingabe("Text", sp.getString("wa", WA_STANDARD), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        wa.setMinLines(3); wa.setGravity(Gravity.TOP);
        c.addView(wa, new LinearLayout.LayoutParams(-1, -2));
        c.addView(tv(this, "Platzhalter: {name} {datum} {zeit}", 12, GR, false), lp(-2, -2, 2, 8, 0, 0));
        TextView sw = knopf(this, "Text speichern", PN, LN, TX, 14);
        sw.setOnClickListener(v -> { sp.edit().putString("wa", wa.getText().toString()).apply(); toast("Gespeichert"); });
        TextView st = knopf(this, "Standardtext", PN, LN, GR, 14);
        st.setOnClickListener(v -> { wa.setText(WA_STANDARD); sp.edit().remove("wa").apply(); });
        LinearLayout r = new LinearLayout(this);
        r.addView(sw, weight(1f, -2, 3)); r.addView(st, weight(1f, -2, 3));
        c.addView(r, lp(-1, -2, 0, 12, 0, 0));

        c.addView(tv(this, "APP", 12, EM, true), lp(-2, -2, 0, 34, 0, 10));
        bUpd = knopf(this, updUrl != null ? "Update installieren" : "Nach App-Update suchen", updUrl != null ? EM : PN, updUrl != null ? 0 : LN, TX, 15);
        bUpd.setOnClickListener(v -> { if (updUrl != null) updateLaden(updUrl); else appUpdateSuchen(true); });
        c.addView(bUpd, new LinearLayout.LayoutParams(-1, -2));
        String ver = "";
        try { ver = "Version " + getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode(); } catch (Throwable ignored) { }
        TextView vt = tv(this, "Stichtag · " + ver + "\nAlle Daten liegen nur auf diesem Handy.", 13, GR, false);
        vt.setPadding(0, dp(18), 0, 0);
        c.addView(vt);
        ImageView e = new ImageView(this);
        e.setImageDrawable(new Ui.Logo()); e.setAlpha(0.4f);
        c.addView(e, lp(dp(140), dp(155), 0, 30, 0, 0));
        zeige(alsSeite(c), true);
    }

    // ------------------------------------------------------------------ App-Update (neue APK von GitHub)
    void appUpdateSuchen(final boolean laut) {
        bg.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL("https://api.github.com/repos/" + REPO + "/releases/latest").openConnection();
                c.setConnectTimeout(15000); c.setReadTimeout(20000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                if (c.getResponseCode() != 200) throw new Exception("Server " + c.getResponseCode());
                StringBuilder sb = new StringBuilder();
                try (InputStream in = c.getInputStream()) {
                    byte[] b = new byte[8192]; int n;
                    while ((n = in.read(b)) > 0) sb.append(new String(b, 0, n, "UTF-8"));
                }
                JSONObject j = new JSONObject(sb.toString());
                final int neu = Integer.parseInt(j.getString("tag_name").replaceAll("\\D+", ""));
                final String url = j.getJSONArray("assets").getJSONObject(0).getString("browser_download_url");
                long mein = getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode();
                if (neu > mein) {
                    runOnUiThread(() -> {
                        updUrl = url;
                        if (bUpd != null) { bUpd.setText("UPDATE INSTALLIEREN (VERSION " + neu + ")"); schalter(bUpd, true); }
                        else toast("Neue Version " + neu + " da: unter „Mehr“ installieren");
                    });
                } else if (laut) {
                    runOnUiThread(() -> toast("Du hast die neueste Version"));
                }
            } catch (Throwable t) {
                if (laut) runOnUiThread(() -> toast("Update-Suche ging gerade nicht"));
            }
        });
    }

    void updateLaden(final String url) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
                startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
                toast("Bitte \"Installieren erlauben\" einschalten und dann noch einmal drücken");
                return;
            }
            final DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url))
                    .setTitle("Stichtag Update")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                    .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "Stichtag-" + System.currentTimeMillis() + ".apk");
            if (downloadFertig != null) { try { unregisterReceiver(downloadFertig); } catch (Throwable ignored) { } }
            downloadFertig = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent in) {
                    long id = in.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1);
                    if (id != downloadId) return;
                    try { unregisterReceiver(this); } catch (Throwable ignored) { }
                    downloadFertig = null;
                    Uri u = dm.getUriForDownloadedFile(id);
                    if (u == null) { toast("Update konnte nicht geladen werden"); return; }
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, "application/vnd.android.package-archive")
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Throwable t) { toast("Update konnte nicht installiert werden"); }
                }
            };
            IntentFilter f = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(downloadFertig, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(downloadFertig, f);
            downloadId = dm.enqueue(r);
            toast("Update wird geladen …");
        } catch (Throwable t) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); } catch (Throwable ignored) { }
        }
    }
}
