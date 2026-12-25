package ru.planetamolekul.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.*;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

public class MainActivity extends Activity {
    private static final String HOST = "planeta-molekul.ru";
    private static final int PICK = 1, SAVE = 2;
    private FrameLayout root;
    private WebView web;
    private Store store;
    private ValueCallback<Uri[]> picker;
    private String saveText;
    private boolean shown;
    private long crash0; private int crashes;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        root = new FrameLayout(this); root.setBackgroundColor(Color.parseColor("#04080E")); setContentView(root);
        try { store = new Store(this); makeWeb(); }
        catch (Exception | LinkageError e) { message("Не получилось запустить игру.\nОбновите «Android System WebView» в магазине приложений и попробуйте снова."); return; }
        if (Build.VERSION.SDK_INT >= 33) getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::back);
        if (Build.VERSION.SDK_INT >= 30) root.setOnApplyWindowInsetsListener((v, in) -> { keyboard(in.isVisible(WindowInsets.Type.ime()) ? in.getInsets(WindowInsets.Type.ime()).bottom : 0); return in; });
        bars();
    }

    /** Старый движок страниц: объясняем и сразу открываем его обновление. */
    private void old() {
        String p = "com.google.android.webview";
        if (Build.VERSION.SDK_INT >= 26 && WebView.getCurrentWebViewPackage() != null) p = WebView.getCurrentWebViewPackage().packageName;
        final Uri u = Uri.parse("https://play.google.com/store/apps/details?id=" + p);
        message("Игре нужен более новый «Android System WebView» — это часть Android, которая рисует страницы.\nОбновите его и откройте игру снова.");
        Button b = new Button(this); b.setText("Обновить"); b.setOnClickListener(v -> external(u));
        FrameLayout.LayoutParams l = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM); l.bottomMargin = 80; root.addView(b, l);
    }

    private void message(String t) {
        root.removeAllViews(); TextView v = new TextView(this); v.setText(t); v.setTextColor(Color.WHITE); v.setTextSize(20); v.setGravity(Gravity.CENTER); v.setPadding(60, 40, 60, 40); root.addView(v);
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void makeWeb() {
        root.removeAllViews(); shown = false;
        if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) { // только отладочная сборка: проверка обновлений с тестового адреса
            WebView.setWebContentsDebuggingEnabled(true); String t = getIntent().getStringExtra("src"); if (t != null) store.src = t;
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#04080E"));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER); web.setVerticalScrollBarEnabled(false); web.setHorizontalScrollBarEnabled(false);
        web.setHapticFeedbackEnabled(false);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true); s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false); s.setTextZoom(100); s.setSupportZoom(false);
        s.setUseWideViewPort(true); s.setLoadWithOverviewMode(false);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false); s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        Matcher m = Pattern.compile("Chrome/(\\d+)").matcher(String.valueOf(s.getUserAgentString()));
        if (m.find() && Integer.parseInt(m.group(1)) < 88) { web.destroy(); web = null; old(); return; } // раньше 88 нет aspect-ratio — уровни рисуются криво
        web.addJavascriptInterface(new Bridge(), "PMApp");
        web.setWebViewClient(new Client()); web.setWebChromeClient(new Chrome());
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        web.setFocusable(true); web.setFocusableInTouchMode(true); web.requestFocus(); // телевизор: кнопки пульта сразу идут в игру
        ImageView logo = new ImageView(this); logo.setTag("logo"); logo.setImageResource(R.drawable.ic_fg); logo.setBackgroundColor(Color.parseColor("#04080E")); logo.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        root.addView(logo, new FrameLayout.LayoutParams(-1, -1));
        web.loadUrl(Store.SITE);
    }

    private void js(String code) { if (web != null) web.evaluateJavascript(code, null); }

    private final class Client extends WebViewClient {
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (!HOST.equals(u.getHost()) || !"GET".equals(r.getMethod())) return null;
            String p = u.getPath() == null ? "" : u.getPath(); while (p.startsWith("/")) p = p.substring(1);
            if (p.isEmpty()) p = "index.html";
            if (r.isForMainFrame() && p.equals("index.html")) store.onPage();
            String q = store.real(p); InputStream in = store.open(q);
            if (in == null) {
                if (p.endsWith(".php")) return null;
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(), new ByteArrayInputStream(new byte[0]));
            }
            Map<String, String> h = new HashMap<>(); h.put("Cache-Control", p.endsWith(".html") || p.endsWith(".json") || !q.equals(p) ? "no-store" : "max-age=600"); h.put("Access-Control-Allow-Origin", "*");
            String t = mime(p);
            return new WebResourceResponse(t, t.startsWith("text/") || t.endsWith("json") || t.endsWith("javascript") ? "utf-8" : null, 200, "OK", h, in);
        }
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
            Uri u = r.getUrl();
            if (!r.isForMainFrame() || HOST.equals(u.getHost()) && ("/".equals(u.getPath()) || "".equals(u.getPath()))) return false;
            external(u); return true;
        }
        @Override public void onPageCommitVisible(WebView v, String u) { reveal(); }
        @Override public void onPageFinished(WebView v, String u) { reveal(); store.check(() -> runOnUiThread(() -> js("window.appUpd&&appUpd()"))); store.work(); }
        /* на слабых устройствах система может закрыть процесс страницы: прогресс сохранён, просто открываем игру заново */
        @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) { root.removeAllViews(); v.destroy(); if (v == web) { web = null;
            long now = SystemClock.elapsedRealtime(); if (now - crash0 > 60_000) { crash0 = now; crashes = 0; }
            if (++crashes > 3) old(); else makeWeb(); } return true; }
    }

    private void reveal() {
        if (shown) return; shown = true; final View l = root.findViewWithTag("logo");
        if (l != null) l.animate().alpha(0).setDuration(350).setStartDelay(150).withEndAction(() -> root.removeView(l));
    }

    private static String mime(String p) {
        switch (p.substring(p.lastIndexOf('.') + 1)) {
            case "html": return "text/html"; case "js": return "application/javascript"; case "css": return "text/css"; case "json": return "application/json";
            case "webp": return "image/webp"; case "png": return "image/png"; case "mp3": return "audio/mpeg"; case "woff2": return "font/woff2"; default: return "application/octet-stream";
        }
    }

    private final class Chrome extends WebChromeClient {
        @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
            if (picker != null) picker.onReceiveValue(null); picker = cb;
            try { startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK); }
            catch (ActivityNotFoundException e) { picker = null; return false; }
            return true;
        }
    }

    private void external(Uri u) {
        String s = String.valueOf(u.getScheme()); if (!s.equals("https") && !s.equals("mailto")) return;
        try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (ActivityNotFoundException e) { toast("Не нашёлся браузер"); }
    }
    private void toast(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }

    /** То, что страница может попросить у приложения. */
    private final class Bridge {
        /** Из какого магазина эта сборка: «rustore» или пусто. */
        @JavascriptInterface public String store() { try (InputStream i = getAssets().open("store.txt")) { return new String(Store.all(i, 100), StandardCharsets.UTF_8).trim(); } catch (IOException e) { return ""; } }
        @JavascriptInterface public String ver() { return BuildInfo.NAME; }
        /* дополнения: состояние, скачать или удалить, «про обновление с полной версии знаю» */
        @JavascriptInterface public String packs() { return store.packs(); }
        @JavascriptInterface public void pack(String k, boolean on) { store.want(k, on); }
        @JavascriptInterface public void upd() { store.check(() -> runOnUiThread(() -> js("window.appUpd&&appUpd()")), true); }
        @JavascriptInterface public String updSt() { return store.state(); }
        @JavascriptInterface public void seen() { store.seen(); }
        @JavascriptInterface public void open(String u) { runOnUiThread(() -> external(Uri.parse(u))); }
        @JavascriptInterface public void exit() { runOnUiThread(MainActivity.this::finishAndRemoveTask); }
        @JavascriptInterface public void share(String title, String text) { runOnUiThread(() -> {
            try { startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text), title)); } catch (ActivityNotFoundException e) { toast("Нечем отправить"); } }); }
        @JavascriptInterface public void save(String name, String text) { runOnUiThread(() -> { saveText = text;
            try { startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE, name), SAVE); } catch (ActivityNotFoundException e) { toast("Не получилось сохранить файл"); } }); }
    }

    @Override protected void onActivityResult(int code, int res, Intent d) {
        Uri u = res == RESULT_OK && d != null ? d.getData() : null;
        if (code == PICK && picker != null) { picker.onReceiveValue(u == null ? null : new Uri[]{u}); picker = null; }
        if (code == SAVE && u != null && saveText != null) {
            try (OutputStream o = getContentResolver().openOutputStream(u)) { o.write(saveText.getBytes(StandardCharsets.UTF_8)); toast("Файл сохранён"); } catch (Exception e) { toast("Не получилось сохранить файл"); }
            saveText = null;
        }
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); if (i.getData() != null && "thanks".equals(i.getData().getHost())) js("window.appThanks&&appThanks()"); }

    private void back() {
        if (web == null) { finish(); return; }
        web.evaluateJavascript("window.appBack?appBack():0", r -> { if (!"1".equals(r)) moveTaskToBack(true); });
    }
    @SuppressWarnings("deprecation") @Override public void onBackPressed() { back(); }

    @Override protected void onPause() { js("window.appPause&&appPause(1)"); if (web != null) web.onPause(); super.onPause(); }
    @Override protected void onResume() {
        super.onResume(); if (web == null) return;
        web.onResume(); js("window.appPause&&appPause(0)");
        if (shown) { store.check(() -> runOnUiThread(() -> js("window.appUpd&&appUpd()"))); store.work(); }
    }
    @Override protected void onDestroy() { if (web != null) { root.removeAllViews(); web.destroy(); web = null; } super.onDestroy(); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) bars(); }

    /** Полный экран без панелей. */
    @SuppressWarnings("deprecation")
    private void bars() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false); WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) { c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); c.hide(WindowInsets.Type.systemBars()); }
        } else getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    /** Клавиатура не должна закрывать поле ввода: сдвигаем страницу вверх ровно настолько, чтобы его было видно. */
    private void keyboard(int h) {
        if (web == null) return;
        if (h <= 0) { web.setTranslationY(0); return; }
        web.evaluateJavascript("(()=>{const e=document.activeElement;return e&&e!==document.body?e.getBoundingClientRect().bottom/innerHeight:0})()", r -> {
            try { float b = Float.parseFloat(r) * web.getHeight() + 24; web.setTranslationY(-Math.max(0, b - (web.getHeight() - h))); } catch (Exception e) { /* поля нет */ }
        });
    }
}
