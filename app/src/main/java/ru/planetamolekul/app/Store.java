package ru.planetamolekul.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.json.JSONObject;

/**
 * Файлы игры. Основной набор лежит внутри APK (assets/site), список с хешами — assets/files.json.
 * Три больших дополнения (голос, музыка, большие картинки) в APK не входят: их скачивает игра, если человек согласился.
 * Дополнение — один архив (адрес в files.json, раздел «p»); чего в архиве не хватило, докачивается с сайта по одному файлу.
 * На сайте лежит такой же files.json: если он новее, докачиваем только изменившиеся файлы в files/upd/o/<sha1>.
 * Новая версия включается целиком и только когда всё скачано и проверено, поэтому «половины обновления» не бывает.
 */
final class Store {
    static final String SITE = "https://planeta-molekul.ru/";

    static final class Man {
        long b; int min; JSONObject p = new JSONObject(), a = new JSONObject(); final Map<String, String> f = new HashMap<>();
        /** Картинки по планетам: файл → дополнение (w0, w1…) и размер каждого дополнения. */
        final Map<String, String> g = new HashMap<>(); final Map<String, Long> gn = new TreeMap<>();
        static Man parse(String s) throws Exception {
            JSONObject o = new JSONObject(s), m = o.getJSONObject("f");
            Man r = new Man(); r.b = o.getLong("b"); r.min = o.optInt("min", 1); if (o.has("p")) r.p = o.getJSONObject("p"); if (o.has("a")) r.a = o.getJSONObject("a");
            for (Iterator<String> i = m.keys(); i.hasNext(); ) { String k = i.next(); r.f.put(k, m.getString(k)); }
            // «x» — маленькие картинки, которые лежат в самом APK. Отдельно от «f», чтобы версии до 1.7 их не качали
            JSONObject x = o.optJSONObject("x"); if (x != null) for (Iterator<String> i = x.keys(); i.hasNext(); ) { String k = i.next(); r.f.put(k, x.getString(k)); }
            JSONObject g = o.optJSONObject("g"); if (g != null) for (Iterator<String> i = g.keys(); i.hasNext(); ) {
                String k = i.next(); if (!k.matches("w\\d+")) continue; JSONObject w = g.getJSONObject(k); r.gn.put(k, w.getLong("n"));
                org.json.JSONArray l = w.getJSONArray("f"); for (int j = 0; j < l.length(); j++) r.g.put(l.getString(j), k);
            }
            if (!r.f.containsKey("index.html")) throw new IOException("no index");
            return r;
        }
    }

    private static List<String> names(Man m) { List<String> r = new ArrayList<>(Arrays.asList("voice", "music")); r.addAll(m.gn.keySet()); r.add("hd"); return r; }
    private static long size(Man m, String k) { JSONObject i = m.p.optJSONObject(k); Long n = m.gn.get(k); return n != null ? n : i == null ? 0 : i.optLong("n"); }
    /** К какому дополнению относится файл; null — лежит в самом APK. */
    static String pack(Man m, String p) {
        if (p.startsWith("voice/") && p.endsWith(".mp3")) return "voice";
        if (p.startsWith("music/") && p.endsWith(".mp3")) return "music";
        String g = m.g.get(p); if (g != null) return g;
        if (p.startsWith("images/sm/")) return "hd"; // не нужна ни одной планете
        if (p.startsWith("images/") && p.indexOf('/', 7) < 0 && m.f.containsKey("images/sm/" + p.substring(7))) return "hd";
        return null;
    }

    private final Context ctx;
    private final SharedPreferences pref;
    private final AssetManager am;
    private final File dir, obj, list;
    private final Man base;
    private volatile Man active, pending;
    private volatile boolean busy;
    private long last;
    String src = SITE;

    Store(Context c) throws Exception {
        ctx = c.getApplicationContext(); pref = ctx.getSharedPreferences("packs", 0); am = c.getAssets(); dir = new File(c.getFilesDir(), "upd"); obj = new File(dir, "o"); list = new File(dir, "files.json");
        base = Man.parse(text(am.open("files.json"))); active = base;
        try {
            if (list.exists()) { Man u = Man.parse(text(new FileInputStream(list))); if (u.b > base.b) active = u; else wipe(); }
        } catch (Exception e) { wipe(); }
    }

    /** Убрать скачанное обновление; дополнения, которые подходят и к версии из APK, остаются. */
    private void wipe() { list.delete(); clean(base); }
    private void clean(Man m) {
        Set<String> keep = new HashSet<>(m.f.values());
        File[] a = obj.listFiles(); if (a != null) for (File f : a) if (!keep.contains(f.getName())) f.delete();
    }

    /** Страница загружается заново — самое время включить скачанную версию и убрать ненужные файлы. */
    synchronized void onPage() {
        if (pending == null) return;
        active = pending; pending = null;
        clean(active);
    }

    /** Большой картинки нет — берём среднюю, если её докачали, иначе маленькую из APK. */
    String real(String path) {
        if (!path.startsWith("images/") || pack(active, path) == null || has(path)) return path;
        String n = path.substring(path.lastIndexOf('/') + 1), sm = "images/sm/" + n, xs = "images/xs/" + n;
        if (!path.equals(sm) && active.f.containsKey(sm) && has(sm)) return sm;
        return active.f.containsKey(xs) ? xs : path;
    }
    private boolean has(String path) { String h = active.f.get(path); return h != null && new File(obj, h).exists(); }

    /** null — такого файла в игре нет (например sync.php), пусть идёт в сеть. */
    InputStream open(String path) {
        String h = active.f.get(path); if (h == null) return null;
        String own = base.f.get(path);
        if (!h.equals(own) || pack(active, path) != null) try { return new FileInputStream(new File(obj, h)); } catch (IOException e) { /* файл пропал — берём из APK */ }
        if (own != null) try { return am.open("site/" + path, AssetManager.ACCESS_STREAMING); } catch (IOException e) { /* нет */ }
        return null;
    }

    /** Тот ли файл пришёл. У нескольких сотен файлов в списке хеш копии со служебной меткой, а на сайте лежит копия без неё: её хеш — в разделе «a». */
    private static boolean same(Man m, String p, String h, byte[] d) throws Exception { String x = sha(d); return x.equals(h) || x.equals(m.a.optString(p)); }

    private boolean have(String path, String h) { return h.equals(base.f.get(path)) && pack(base, path) == null || new File(obj, h).exists(); }

    /** Проверка обновления в фоне, не чаще раза в 10 минут. */
    void check(final Runnable ready) { check(ready, false); }
    /** Состояние для кнопки «Обновить»: busy, ready — скачано, last — новее нет, apk — нужно новое приложение, net — не вышло. */
    private volatile String st = ""; private volatile int todo, done;
    String state() { return "{\"s\":\"" + (pending != null ? "ready" : busy ? "busy" : st) + "\",\"g\":" + done + ",\"n\":" + todo + "}"; }

    synchronized void check(final Runnable ready, boolean now0) {
        long now = System.currentTimeMillis();
        if (busy || pending != null || !now0 && Math.abs(now - last) < 600_000) return;
        busy = true; todo = done = 0; st = "net";
        Thread t = new Thread(() -> {
            try {
                byte[] raw = get(src + "files.json", 3_000_000);
                last = System.currentTimeMillis();
                Man m = Man.parse(new String(raw, StandardCharsets.UTF_8));
                if (m.gn.isEmpty()) { st = "last"; return; } // на сайте список без маленьких картинок: он для прежних версий
                if (m.b <= active.b) { st = "last"; return; }
                if (m.min > BuildInfo.CODE) { st = "apk"; return; }
                obj.mkdirs(); List<Map.Entry<String, String>> go = new ArrayList<>();
                for (Map.Entry<String, String> e : m.f.entrySet()) { String k = pack(m, e.getKey()); if (!have(e.getKey(), e.getValue()) && (k == null || pref.getBoolean(k + "_ok", false))) go.add(e); } // дополнение не скачано — и обновлять его не нужно
                todo = go.size();
                for (Map.Entry<String, String> e : go) {
                    String p = e.getKey(), h = e.getValue();
                    if (!h.matches("[0-9a-f]{40}")) return;
                    byte[] d = get(src + p + "?h=" + h.substring(0, 8), 40_000_000);
                    done++;
                    if (!same(m, p, h, d)) { if (pack(m, p) != null) continue; return; } // на сайте файл ещё не тот — попробуем в другой раз; из-за одной реплики или картинки игру не задерживаем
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

    /* ---------- дополнения ---------- */

    private Thread job;
    private volatile String cur = "", err = "";
    private final Set<String> stop = java.util.concurrent.ConcurrentHashMap.newKeySet(); // от чего отказались, пока оно качалось
    private volatile long got;

    /** Состояние для страницы: w — нужно, ok — готово, n — размер, g — скачано, e — ошибка (net, space). */
    String packs() {
        JSONObject r = new JSONObject();
        try {
            for (String k : names(active)) {
                boolean me = k.equals(cur);
                r.put(k, new JSONObject().put("w", pref.getBoolean(k, false)).put("ok", pref.getBoolean(k + "_ok", false)).put("n", size(active, k)).put("g", me ? got : 0).put("e", pref.getBoolean(k, false) && !me ? err : ""));
            }
            android.content.pm.PackageInfo p = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            r.put("up", p.firstInstallTime != p.lastUpdateTime && !pref.contains("seen")); // обновились с версии, где всё лежало внутри
            android.net.ConnectivityManager c = (android.net.ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            r.put("cell", c != null && c.isActiveNetworkMetered());
        } catch (Exception e) { /* отдаём что есть */ }
        return r.toString();
    }

    void seen() { pref.edit().putBoolean("seen", true).apply(); }

    /** Страница просит скачать или удалить дополнение. */
    void want(final String k, boolean on) {
        if (!names(active).contains(k)) return;
        if (on) { pref.edit().putBoolean(k, true).apply(); work(); return; }
        pref.edit().putBoolean(k, false).putBoolean(k + "_ok", false).apply(); stop.add(k);
        new Thread(() -> { synchronized (obj) {
            if (pref.getBoolean(k, false)) return;
            Man m = active; for (Map.Entry<String, String> e : m.f.entrySet()) if (k.equals(pack(m, e.getKey()))) new File(obj, e.getValue()).delete();
            File[] a = dir.listFiles(); if (a != null) for (File f : a) if (f.getName().startsWith(k + "-")) f.delete();
        } }, "packdel").start();
    }

    /** Докачать всё, что просили и чего ещё нет. Можно звать сколько угодно раз. */
    synchronized void work() {
        if (job != null && job.isAlive()) return;
        job = new Thread(() -> {
            try {
                boolean again = true; Set<String> did = new HashSet<>();
                while (again) { again = false;
                    for (String k : names(active)) {
                        if (!pref.getBoolean(k, false) || did.contains(k)) continue;
                        stop.remove(k); synchronized (obj) { /* дождаться, пока удалится прежнее */ }
                        List<String> n = need(k); if (n.isEmpty()) { if (!pref.getBoolean(k + "_ok", false)) pref.edit().putBoolean(k + "_ok", true).apply(); continue; }
                        got = 0; err = ""; cur = k; load(k, n.size()); cur = ""; if (!stop.contains(k)) did.add(k);
                        if (pref.getBoolean(k, false) && !stop.contains(k)) pref.edit().putBoolean(k + "_ok", true).apply();
                        again = true;
                    }
                }
            } catch (Space e) { err = "space"; } catch (Exception e) { err = "net"; }
            finally { cur = ""; }
        }, "packs");
        job.setPriority(Thread.MIN_PRIORITY + 1); job.start();
    }

    private static final class Space extends IOException { }
    private static final class Stop extends IOException { }
    private void alive(String k) throws IOException { if (stop.contains(k)) throw new Stop(); }

    private List<String> need(String k) {
        Man m = active; List<String> r = new ArrayList<>();
        for (Map.Entry<String, String> e : m.f.entrySet()) if (k.equals(pack(m, e.getKey())) && !new File(obj, e.getValue()).exists()) r.add(e.getKey());
        return r;
    }

    private void load(String k, int miss) throws Exception {
        obj.mkdirs(); JSONObject i = active.p.optJSONObject(k); long n = size(active, k);
        try {
            if (dir.getUsableSpace() < n + 20_000_000) throw new Space();
            /* архив нужен, только когда не хватает многого; пара изменившихся файлов быстрее придёт с сайта */
            if (i != null && (miss > 40 || !k.equals("voice"))) {
                String h = i.getString("h"); File z = new File(dir, k + "-" + h + ".part");
                if (dir.getUsableSpace() < 2 * n - z.length() + 20_000_000) throw new Space();
                try { zip(k, i.getString("u"), z, n, h); } catch (Space | Stop e) { throw e; } catch (IOException e) { if (z.length() > 0 && z.length() < n && !online(src)) throw e; /* архив недоступен — берём с сайта по одному */ }
            }
            Man m = active; List<String> r = need(k); int all = Math.max(1, r.size()), j = 0, bad = 0; long from = got;
            for (String p : r) {
                String h = m.f.get(p); byte[] d = null;
                for (int t = 0; d == null; t++) { alive(k); try { d = get(src + p + "?h=" + h.substring(0, 8), 40_000_000); } catch (IOException e) { if (t >= 2) throw e; Thread.sleep(1500L * (t + 1)); } }
                if (same(m, p, h, d)) quick(new File(obj, h), d); else if (++bad > 3 + all / 50) throw new IOException("hash"); // пара разошедшихся файлов не повод бросать всё остальное
                got = from + (Math.max(n, from) - from) * ++j / all;
            }
        } catch (Stop e) { /* передумали */ }
    }

    private static boolean online(String u) { try { get(u + "robots.txt", 100_000); return true; } catch (IOException e) { return false; } }

    /** Архив с докачкой после обрыва. Внутри файлы названы своими хешами, каждый проверяется. */
    private void zip(String k, String u, File z, long n, String h) throws Exception {
        for (int t = 0; z.length() < n; t++) {
            alive(k); long at = z.length(); got = at;
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setUseCaches(false); c.setRequestProperty("Accept-Encoding", "identity");
            if (at > 0) c.setRequestProperty("Range", "bytes=" + at + "-");
            try {
                int code = c.getResponseCode(); if (code != 200 && code != 206) throw new IOException("http " + code);
                try (InputStream in = c.getInputStream(); FileOutputStream o = new FileOutputStream(z, code == 206)) {
                    if (code == 200) got = 0; byte[] b = new byte[65536]; int q;
                    while ((q = in.read(b)) > 0) { o.write(b, 0, q); got += q; if (got > n) throw new IOException("size"); alive(k); }
                }
            } catch (Stop e) { throw e; }
            catch (IOException e) { if (z.length() > n) z.delete(); if (t >= 4 || z.length() <= at && t >= 2) throw e; Thread.sleep(2000L * (t + 1)); }
            finally { c.disconnect(); }
        }
        MessageDigest md = MessageDigest.getInstance("SHA-1"); byte[] b = new byte[65536]; int q;
        try (FileInputStream in = new FileInputStream(z)) { while ((q = in.read(b)) > 0) md.update(b, 0, q); }
        if (!h.equals(hex(md.digest()))) { z.delete(); throw new IOException("zip hash"); }
        Set<String> ok = new HashSet<>(active.f.values());
        try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new BufferedInputStream(new FileInputStream(z), 65536))) {
            java.util.zip.ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                alive(k); String f = e.getName(); if (!ok.contains(f) || !f.matches("[0-9a-f]{40}") || new File(obj, f).exists()) continue;
                byte[] d = all(in, 40_000_000); if (f.equals(sha(d))) quick(new File(obj, f), d);
            }
        }
        z.delete(); got = n;
    }

    /** Без ожидания диска на каждом файле: их тысячи, а целость проверяется по списку при следующем запуске. */
    private static void quick(File f, byte[] d) throws IOException {
        File t = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(d); }
        if (!t.renameTo(f)) throw new IOException("rename");
    }

    private static void put(File f, byte[] d) throws IOException {
        File t = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(t)) { o.write(d); o.getFD().sync(); }
        if (!t.renameTo(f)) throw new IOException("rename");
    }

    private static byte[] get(String u, int max) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(30000); c.setUseCaches(false);
        try { // при успехе соединение не рвём: следующий файл придёт по нему же, это намного быстрее
            if (c.getResponseCode() != 200) throw new IOException("http " + c.getResponseCode());
            try (InputStream i = c.getInputStream()) { return all(i, max); }
        } catch (IOException e) { c.disconnect(); throw e; }
    }

    static byte[] all(InputStream i, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[65536]; int n;
        while ((n = i.read(b)) > 0) { o.write(b, 0, n); if (o.size() > max) throw new IOException("big"); }
        return o.toByteArray();
    }

    private static String text(InputStream i) throws IOException { try (InputStream s = i) { return new String(all(s, 5_000_000), StandardCharsets.UTF_8); } }

    private static String sha(byte[] d) throws Exception {
        return hex(MessageDigest.getInstance("SHA-1").digest(d));
    }
    private static String hex(byte[] d) { StringBuilder s = new StringBuilder(); for (byte x : d) { s.append(Character.forDigit(x >> 4 & 15, 16)).append(Character.forDigit(x & 15, 16)); } return s.toString(); }
}
