package ru.planetamolekul.app;

import android.content.Context;
import android.content.res.AssetManager;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.JSONObject;

/**
 * Файлы игры. Полный набор лежит внутри APK (assets/site), список с хешами — assets/files.json.
 * На сайте лежит такой же files.json: если он новее, докачиваем только изменившиеся файлы в files/upd/o/<sha1>.
 * Новая версия включается целиком и только когда всё скачано и проверено, поэтому «половины обновления» не бывает.
 */
final class Store {
    static final String SITE = "https://planeta-molekul.ru/";

    static final class Man {
        long b; int min; final Map<String, String> f = new HashMap<>();
        static Man parse(String s) throws Exception {
            JSONObject o = new JSONObject(s), m = o.getJSONObject("f");
            Man r = new Man(); r.b = o.getLong("b"); r.min = o.optInt("min", 1);
            for (Iterator<String> i = m.keys(); i.hasNext(); ) { String k = i.next(); r.f.put(k, m.getString(k)); }
            if (!r.f.containsKey("index.html")) throw new IOException("no index");
            return r;
        }
    }

    private final AssetManager am;
    private final File dir, obj, list;
    private final Man base;
    private volatile Man active, pending;
    private volatile boolean busy;
    private long last;
    String src = SITE;

    Store(Context c) throws Exception {
        am = c.getAssets(); dir = new File(c.getFilesDir(), "upd"); obj = new File(dir, "o"); list = new File(dir, "files.json");
        base = Man.parse(text(am.open("files.json"))); active = base;
        try {
            if (list.exists()) { Man u = Man.parse(text(new FileInputStream(list))); if (u.b > base.b) active = u; else wipe(); }
        } catch (Exception e) { wipe(); }
    }

    private void wipe() { File[] a = obj.listFiles(); if (a != null) for (File f : a) f.delete(); list.delete(); }

    /** Страница загружается заново — самое время включить скачанную версию и убрать ненужные файлы. */
    synchronized void onPage() {
        if (pending == null) return;
        active = pending; pending = null;
        Set<String> keep = new HashSet<>(active.f.values());
        File[] a = obj.listFiles(); if (a != null) for (File f : a) if (!keep.contains(f.getName())) f.delete();
    }

    /** null — такого файла в игре нет (например sync.php), пусть идёт в сеть. */
    InputStream open(String path) {
        String h = active.f.get(path); if (h == null) return null;
        String own = base.f.get(path);
        if (!h.equals(own)) try { return new FileInputStream(new File(obj, h)); } catch (IOException e) { /* файл пропал — берём из APK */ }
        if (own != null) try { return am.open("site/" + path, AssetManager.ACCESS_STREAMING); } catch (IOException e) { /* нет */ }
        return null;
    }

    private boolean have(String path, String h) { return h.equals(base.f.get(path)) || new File(obj, h).exists(); }

    /** Проверка обновления в фоне, не чаще раза в 10 минут. */
    void check(final Runnable ready) {
        long now = System.currentTimeMillis();
        if (busy || pending != null || Math.abs(now - last) < 600_000) return;
        busy = true;
        Thread t = new Thread(() -> {
            try {
                byte[] raw = get(src + "files.json", 3_000_000);
                last = System.currentTimeMillis();
                Man m = Man.parse(new String(raw, StandardCharsets.UTF_8));
                if (m.b <= active.b || m.min > BuildInfo.CODE) return;
                obj.mkdirs();
                for (Map.Entry<String, String> e : m.f.entrySet()) {
                    String p = e.getKey(), h = e.getValue();
                    if (!h.matches("[0-9a-f]{40}")) return;
                    if (have(p, h)) continue;
                    byte[] d = get(src + p + "?h=" + h.substring(0, 8), 40_000_000);
                    if (!h.equals(sha(d))) return; // на сайте файл ещё не тот — попробуем в другой раз
                    put(new File(obj, h), d);
                }
                put(list, raw);
                pending = m;
                ready.run();
            } catch (Exception e) { /* нет сети — играем с тем, что есть */ }
            finally { busy = false; }
        }, "upd");
        t.setPriority(Thread.MIN_PRIORITY); t.start();
    }

    private static void put(File f, byte[] d) throws IOException {
        File t = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(d); o.getFD().sync(); }
        if (!t.renameTo(f)) throw new IOException("rename");
    }

    private static byte[] get(String u, int max) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setUseCaches(false);
        try {
            if (c.getResponseCode() != 200) throw new IOException("http " + c.getResponseCode());
            try (InputStream i = c.getInputStream()) { return all(i, max); }
        } finally { c.disconnect(); }
    }

    static byte[] all(InputStream i, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[65536]; int n;
        while ((n = i.read(b)) > 0) { o.write(b, 0, n); if (o.size() > max) throw new IOException("big"); }
        return o.toByteArray();
    }

    private static String text(InputStream i) throws IOException { try (InputStream s = i) { return new String(all(s, 5_000_000), StandardCharsets.UTF_8); } }

    private static String sha(byte[] d) throws Exception {
        StringBuilder s = new StringBuilder(); for (byte x : MessageDigest.getInstance("SHA-1").digest(d)) s.append(String.format("%02x", x)); return s.toString();
    }
}
