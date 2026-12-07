package de.schroeter.stichtag;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Alle Daten liegen in einer Datei auf dem Handy: Kunden, Termine, Fotos. */
final class Store {
    static File dir;
    static JSONObject root;
    private static long letzteId = 0;

    static void init(Context c) {
        dir = c.getFilesDir();
        new File(dir, "fotos").mkdirs();
        new File(dir, "design").mkdirs();
        load();
    }

    static synchronized long neueId() {
        long id = System.currentTimeMillis();
        if (id <= letzteId) id = letzteId + 1;
        letzteId = id;
        return id;
    }

    static void load() {
        root = null;
        try {
            File f = new File(dir, "daten.json");
            if (f.exists()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                try (FileInputStream in = new FileInputStream(f)) {
                    byte[] b = new byte[8192]; int n;
                    while ((n = in.read(b)) > 0) bo.write(b, 0, n);
                }
                root = new JSONObject(bo.toString("UTF-8"));
            }
        } catch (Throwable ignored) { }
        if (root == null) root = new JSONObject();
        try {
            for (String k : new String[]{"kunden", "termine", "fotos", "ausgaben", "designs"}) if (!root.has(k)) root.put(k, new JSONArray());
        } catch (Throwable ignored) { }
    }

    static synchronized void save() {
        try {
            File tmp = new File(dir, "daten.tmp");
            try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(root.toString().getBytes("UTF-8")); }
            File f = new File(dir, "daten.json");
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
        } catch (Throwable ignored) { }
    }

    static JSONArray arr(String k) { return root.optJSONArray(k); }

    static JSONObject finde(String k, long id) {
        JSONArray a = arr(k);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optLong("id") == id) return o;
        }
        return null;
    }

    static void entferne(String k, long id) {
        JSONArray a = arr(k);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optLong("id") == id) { a.remove(i); return; }
        }
    }

    static List<JSONObject> liste(String k) {
        List<JSONObject> l = new ArrayList<>();
        JSONArray a = arr(k);
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) l.add(o); }
        return l;
    }

    static List<JSONObject> kundenSortiert() {
        List<JSONObject> l = liste("kunden");
        Collections.sort(l, new Comparator<JSONObject>() {
            public int compare(JSONObject a, JSONObject b) {
                return a.optString("name").compareToIgnoreCase(b.optString("name"));
            }
        });
        return l;
    }

    /** Termine zwischen von (inklusive) und bis (exklusive), nach Uhrzeit sortiert. */
    static List<JSONObject> termine(long von, long bis) {
        List<JSONObject> l = new ArrayList<>();
        for (JSONObject t : liste("termine")) {
            long s = t.optLong("start");
            if (s >= von && s < bis) l.add(t);
        }
        sortStart(l, true);
        return l;
    }

    static List<JSONObject> termineVonKunde(long kundeId) {
        List<JSONObject> l = new ArrayList<>();
        for (JSONObject t : liste("termine")) if (t.optLong("kundeId") == kundeId) l.add(t);
        sortStart(l, false);
        return l;
    }

    static void sortStart(List<JSONObject> l, final boolean auf) {
        Collections.sort(l, new Comparator<JSONObject>() {
            public int compare(JSONObject a, JSONObject b) {
                long x = a.optLong("start"), y = b.optLong("start");
                return auf ? Long.compare(x, y) : Long.compare(y, x);
            }
        });
    }

    static List<JSONObject> fotosVonTermin(long terminId) {
        List<JSONObject> l = new ArrayList<>();
        for (JSONObject f : liste("fotos")) if (f.optLong("terminId") == terminId) l.add(f);
        Collections.reverse(l);
        return l;
    }

    static List<JSONObject> fotosVonKunde(long kundeId) {
        List<JSONObject> l = new ArrayList<>();
        for (JSONObject f : liste("fotos")) if (f.optLong("kundeId") == kundeId) l.add(f);
        Collections.reverse(l);
        return l;
    }

    static File fotoDatei(JSONObject f) { return new File(new File(dir, "fotos"), f.optString("datei")); }

    static void loescheFoto(long id) {
        JSONObject f = finde("fotos", id);
        if (f == null) return;
        fotoDatei(f).delete();
        entferne("fotos", id);
        save();
    }

    static void loescheTermin(long id) {
        for (JSONObject f : liste("fotos")) if (f.optLong("terminId") == id) { fotoDatei(f).delete(); entferne("fotos", f.optLong("id")); }
        entferne("termine", id);
        save();
    }

    static void loescheKunde(long id) {
        for (JSONObject t : termineVonKunde(id)) loescheTermin(t.optLong("id"));
        for (JSONObject f : fotosVonKunde(id)) { fotoDatei(f).delete(); entferne("fotos", f.optLong("id")); }
        entferne("kunden", id);
        save();
    }

    static String kundenName(JSONObject t) {
        JSONObject k = finde("kunden", t.optLong("kundeId"));
        return k == null ? "Ohne Kunde" : k.optString("name");
    }
}
