package ru.lemon.otto;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.content.MutableContextWrapper;
import android.graphics.PixelFormat;
import android.media.AudioManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebViewAssetLoader;

import org.json.JSONObject;

import java.net.URLEncoder;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

public class MainActivity extends Activity implements VoiceLoop.Listener, Speaker.Listener {
    static final String START = "https://appassets.androidplatform.net/assets/www/index.html";
    static final Pattern WAKE = Pattern.compile("(^|[^а-яёa-z])(отто|ото|отта|атто|otto)([^а-яёa-z]|$)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    private WebView web;
    private Speaker speaker;
    private VoiceLoop voice;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private boolean foreground = false, pageReady = false, overlay = false;
    private MutableContextWrapper webCtx;
    private final AudioManager.OnAudioFocusChangeListener focusL = f -> { };
    private boolean ducking = false;
    private String pendingHeard = null;
    static MainActivity inst;

    /** Слушать ли микрофон, пока открыт KION/YouTube. Выкл: иначе распознаватель ставит видео на паузу. */
    private boolean bgListen() { return Keys.prefs(this).getBoolean("bgListen", false); }

    private boolean micAllowed() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && Keys.prefs(this).getBoolean("listen", true);
    }

    /** Кнопка в шторке: лицо поверх видео и слушает; если уже на экране — прячет. */
    void summon() {
        ui.post(() -> {
            if (foreground) return;
            if (overlay) { hideOverlay(false); return; }
            if (showOverlay()) {
                if (micAllowed()) voice.setEnabled(true);
                js("window.__otto&&__otto._summoned()");
            } else bringHome();
        });
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        inst = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) { // залезть под вырез камеры на телефонах
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }

        final WebViewAssetLoader loader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this)).build();
        webCtx = new MutableContextWrapper(this);
        web = new WebView(webCtx);
        web.setBackgroundColor(0xFF000000);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(false);
        s.setTextZoom(100);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                return loader.shouldInterceptRequest(r.getUrl());
            }
            @SuppressWarnings("deprecation")
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, String url) {
                return loader.shouldInterceptRequest(Uri.parse(url));
            }
            @Override public void onPageFinished(WebView v, String url) {
                pageReady = true;
                ui.postDelayed(() -> importKion(false), 20000); // пока лицо загружается — тихо подтянуть каналы
                if (pendingHeard != null) { heardToJs(pendingHeard, true, true); pendingHeard = null; }
            }
        });
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl(START);

        speaker = new Speaker(this, this);
        voice = VoiceLoop.get(this);
        voice.setListener(this);
        askPermissions();
        handleIntent(getIntent());
    }

    // ---------- разрешения ----------
    private void askPermissions() {
        String[] need = {Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE};
        boolean all = true;
        for (String p : need) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) all = false;
        if (all) afterPermissions(); else requestPermissions(need, 7);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        afterPermissions();
    }

    private void afterPermissions() {
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED)
            Keys.prepareFolder();
        try { OttoService.start(this); } catch (Exception ignored) { }
        askOverlayOnce();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && voice.available()
                && Keys.prefs(this).getBoolean("listen", true)) voice.setEnabled(true);
    }

    // ---------- жизненный цикл ----------
    @Override protected void onResume() {
        super.onResume();
        hideOverlay(true);
        try { OttoService.start(this); } catch (Exception ignored) { } // замок горизонтали, если разрешение уже дали
        foreground = true;
        immersive();
        voice.setListener(this);
        voice.setMuteMusic(true);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && Keys.prefs(this).getBoolean("listen", true)) voice.setEnabled(true);
        js("window.__otto&&__otto._fg(true)");
    }

    @Override protected void onPause() {
        super.onPause();
        foreground = false;
        voice.setMuteMusic(false);
        if (!overlay && !bgListen()) voice.setEnabled(false); // не мешаем видео
        js("window.__otto&&__otto._fg(false)");
    }

    @Override protected void onDestroy() {
        if (inst == this) inst = null;
        voice.shutdown();
        voice.unmute();
        speaker.shutdown();
        pool.shutdownNow();
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        handleIntent(i);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        if (Intent.ACTION_SEND.equals(i.getAction())) { // «Поделиться» → запомнить канал/передачу
            String name = Channels.learn(this, i.getStringExtra(Intent.EXTRA_SUBJECT), i.getStringExtra(Intent.EXTRA_TEXT));
            i.setAction(Intent.ACTION_MAIN);
            String ev = name == null ? "(событие) Зритель поделился с тобой чем-то, но ты не нашёл там ссылку."
                    : "(событие) Зритель показал тебе «" + name + "» — ты запомнил его и теперь включишь по просьбе «Отто, включи " + name + "». Коротко подтверди.";
            if (pageReady) js("window.__otto&&__otto._event(" + JSONObject.quote(ev) + ")");
            return;
        }
        String t = i.getStringExtra("heard");
        if (t == null) return;
        i.removeExtra("heard");
        if (pageReady) heardToJs(t, true, true); else pendingHeard = t;
    }

    @Override public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) immersive();
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        web.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        js("window.__otto&&__otto._panel()"); // «назад» открывает/закрывает служебную панель
    }

    // ---------- голос ----------
    @Override public void onHeard(String text, boolean fin) {
        if (foreground || overlay) { heardToJs(text, fin, false); return; }
        if (!fin || !WAKE.matcher(text).find()) return;
        if (showOverlay()) { heardToJs(text, true, true); return; } // лицо поверх KION/YouTube
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                .putExtra("heard", text);
        startActivity(i);
    }

    @Override public void onState(String state) {
        js("window.__otto&&__otto._mic(" + JSONObject.quote(state) + ")");
    }

    private void heardToJs(String text, boolean fin, boolean force) {
        js("window.__otto&&__otto._heard(" + JSONObject.quote(text) + "," + fin + "," + force + ")");
    }

    @Override public void onSpeech(String id, String state) {
        if (!"start".equals(state)) {
            voice.setPaused(false);
            if (ducking) { ducking = false; try { audio().abandonAudioFocus(focusL); } catch (Exception ignored) { } }
        }
        js("window.__otto&&__otto._tts(" + JSONObject.quote(id) + "," + JSONObject.quote(state) + ")");
    }

    private void js(final String code) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
    }

    // ---------- лицо поверх других приложений ----------
    private boolean canOverlay() {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
    }

    private void askOverlayOnce() {
        if (canOverlay() || Keys.prefs(this).getBoolean("askedOverlay", false)) return;
        Keys.prefs(this).edit().putBoolean("askedOverlay", true).apply();
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (Exception ignored) { }
    }

    @SuppressWarnings("deprecation")
    private boolean showOverlay() {
        if (overlay) return true;
        if (!canOverlay() || web == null) return false;
        try {
            ViewGroup parent = (ViewGroup) web.getParent();
            if (parent != null) parent.removeView(web);
            webCtx.setBaseContext(getApplicationContext());
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                    Build.VERSION.SDK_INT >= 26 ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : WindowManager.LayoutParams.TYPE_PHONE,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
                    PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.CENTER;
            web.setBackgroundColor(0x00000000);
            wm().addView(web, lp);
            overlay = true;
            js("window.__otto&&__otto._overlay(true)");
            return true;
        } catch (Exception e) {
            reattach();
            return false;
        }
    }

    private void hideOverlay(boolean toActivity) {
        if (!overlay) { if (toActivity && web != null && web.getParent() == null) reattach(); return; }
        overlay = false;
        try { wm().removeView(web); } catch (Exception ignored) { }
        js("window.__otto&&__otto._overlay(false)");
        reattach();
        if (!toActivity && !foreground && !bgListen()) voice.setEnabled(false);
    }

    private void reattach() {
        if (web == null) return;
        webCtx.setBaseContext(this);
        web.setBackgroundColor(0xFF000000);
        if (web.getParent() == null) setContentView(web);
    }

    private AudioManager audio() {
        return (AudioManager) getSystemService(AUDIO_SERVICE);
    }

    private WindowManager wm() {
        return (WindowManager) getApplicationContext().getSystemService(WINDOW_SERVICE);
    }

    private void bringHome() {
        Intent i = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        ui.post(() -> { try { startActivity(i); } catch (Exception ignored) { } });
    }

    /** Загрузить каналы KION: при запуске раз в день сам, по просьбе — сразу. */
    private void importKion(final boolean say) {
        long at = Keys.prefs(this).getLong("kionAt", 0);
        if (!say && System.currentTimeMillis() - at < 86400000L) return;
        new Thread(() -> {
            int n = Channels.importKion(MainActivity.this);
            String ev = n > 0 ? "(событие) Ты загрузил из KION " + n + " телеканалов — теперь зритель может просто сказать «Отто, включи …». Коротко похвастайся."
                    : "(событие) Ты попытался загрузить список каналов KION, но новых не нашёл (или сайт не ответил). Коротко скажи об этом.";
            if (say || n > 0) js("window.__otto&&__otto._event(" + JSONObject.quote(ev) + ")");
        }).start();
    }

    // ---------- действия ----------
    private String doAction(String kind, String arg) {
        String a = arg == null ? "" : arg.trim();
        try {
            switch (kind) {
                case "youtube": {
                    Intent i = new Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube")
                            .putExtra("query", a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if (i.resolveActivity(getPackageManager()) != null) { launch(i); return "ok"; }
                    launch(view("https://m.youtube.com/results?search_query=" + URLEncoder.encode(a, "UTF-8")));
                    return "ok";
                }
                case "url": { // открыть ссылку в KION, если он умеет такие ссылки, иначе в браузере
                    Intent v = view(a);
                    Intent k = findApp("kion");
                    if (k != null && k.getComponent() != null) {
                        Intent kv = view(a).setPackage(k.getComponent().getPackageName());
                        if (kv.resolveActivity(getPackageManager()) != null) v = kv;
                    }
                    launch(v);
                    return "ok";
                }
                case "home":
                    bringHome();
                    return "ok";
                case "web":
                    launch(view("https://yandex.ru/search/?text=" + URLEncoder.encode(a, "UTF-8")));
                    return "ok";
                case "app": {
                    String q = norm(a);
                    if (q.contains("ютуб") || q.contains("youtube")) return doAction("youtube", "");
                    Intent i = findApp(a);
                    if (i == null) return "notfound";
                    launch(i);
                    return "ok";
                }
                default:
                    return "unknown";
            }
        } catch (Exception e) {
            return "error";
        }
    }

    private Intent view(String url) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private void launch(final Intent i) {
        ui.post(() -> { try { startActivity(i); } catch (Exception ignored) { } });
    }

    /** Ищет установленное приложение по названию — и кириллицей, и латиницей: «кион» = «KION». */
    private Intent findApp(String name) {
        String n = norm(name);
        if (n.isEmpty()) return null;
        String[] want = {n, toLat(n)};
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        String bestPkg = null; int bestScore = 0;
        for (ResolveInfo r : apps) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            String label = norm(String.valueOf(r.loadLabel(pm)));
            String[] have = {label, toLat(label).replace("ks", "x"), pkg.toLowerCase(Locale.ROOT)};
            for (String w : want) for (String h : have) {
                if (w.length() < 2 || h.isEmpty()) continue;
                // похоже по-настоящему: совпало целиком или одно слово почти целиком содержит другое
                int score = h.equals(w) ? 3
                        : (h.contains(w) && w.length() >= 4 && w.length() * 10 >= h.length() * 6) ? 2
                        : (w.contains(h) && h.length() >= 4 && h.length() * 10 >= w.length() * 6) ? 1 : 0;
                if (score > bestScore) { bestScore = score; bestPkg = pkg; }
            }
        }
        if (bestPkg == null) return null;
        Intent i = pm.getLaunchIntentForPackage(bestPkg);
        return i == null ? null : i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replace("ё", "е").replaceAll("[^a-zа-я0-9]", "");
    }

    private static final String RU = "абвгдезийклмнопрстуфхцы";
    private static final String[] LAT = {"a", "b", "v", "g", "d", "e", "z", "i", "i", "k", "l", "m", "n", "o", "p", "r", "s", "t", "u", "f", "h", "c", "y"};

    /** Кириллица → латиница, грубо: «кион» → «kion», «ютуб» → «utub», «тикток» → «tiktok». */
    private static String toLat(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : s.toCharArray()) {
            int k = RU.indexOf(ch);
            if (k >= 0) b.append(LAT[k]);
            else if (ch == 'ж') b.append("zh"); else if (ch == 'ч') b.append("ch");
            else if (ch == 'ш' || ch == 'щ') b.append("sh"); else if (ch == 'ю') b.append("u");
            else if (ch == 'я') b.append("ya"); else if (ch == 'э') b.append("e");
            else if (ch == 'ъ' || ch == 'ь') { } else b.append(ch);
        }
        return b.toString().replace("ks", "x"); // «роблокс» = «roblox»
    }

    // ---------- мост для страницы ----------
    final class Bridge {
        @JavascriptInterface public void ai(final String id, final String prompt) {
            pool.execute(() -> {
                AiClient.Result r = AiClient.ask(MainActivity.this, prompt);
                String payload;
                try {
                    payload = new JSONObject().put("ok", r.ok).put("text", r.text)
                            .put("provider", r.provider).put("error", r.error).toString();
                } catch (Exception e) { payload = "{\"ok\":false,\"error\":\"json\"}"; }
                js("window.__otto&&__otto._ai(" + JSONObject.quote(id) + "," + payload + ")");
            });
        }

        @JavascriptInterface public boolean speak(final String id, final String text, final float pitch, final float rate) {
            ui.post(() -> {
                voice.pauseNow(); // сначала вернуть звук и выключить микрофон, потом говорить
                if (!foreground && !ducking) { // поверх KION/YouTube — приглушить их, пока Отто говорит
                    try { audio().requestAudioFocus(focusL, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK); ducking = true; } catch (Exception ignored) { }
                }
                if (!speaker.speak(id, text, pitch, rate)) onSpeech(id, "error");
            });
            return true;
        }

        @JavascriptInterface public void hideOverlay() { ui.post(() -> MainActivity.this.hideOverlay(false)); }

        @JavascriptInterface public void stopSpeak() { speaker.stop(); voice.setPaused(false); }

        @JavascriptInterface public void listen(boolean on) {
            Keys.prefs(MainActivity.this).edit().putBoolean("listen", on).apply();
            voice.setEnabled(on);
        }

        @JavascriptInterface public void pauseListen(boolean p) { voice.setPaused(p); }

        @JavascriptInterface public String action(String kind, String arg) { return doAction(kind, arg); }

        @JavascriptInterface public boolean hasApp(String name) { return findApp(name) != null; }

        @JavascriptInterface public void setLocal(String v) { Keys.saveLocal(MainActivity.this, v); }

        @JavascriptInterface public String memory() { return Keys.memory(MainActivity.this); }

        @JavascriptInterface public void saveMemory(String v) { Keys.saveMemory(MainActivity.this, v); }

        @JavascriptInterface public String channels() { return Channels.all(MainActivity.this).toString(); }

        @JavascriptInterface public void forget(String name) { Channels.forget(MainActivity.this, name); }

        @JavascriptInterface public void importKion() { MainActivity.this.importKion(true); }

        @JavascriptInterface public void bgListen(boolean on) { Keys.prefs(MainActivity.this).edit().putBoolean("bgListen", on).apply(); }

        @JavascriptInterface public void landscape(boolean on) {
            Keys.prefs(MainActivity.this).edit().putBoolean("landscape", on).apply();
            try { OttoService.start(MainActivity.this); } catch (Exception ignored) { }
        }

        @JavascriptInterface public String status() {
            try {
                String[] loc = Keys.local(MainActivity.this);
                return new JSONObject()
                        .put("local", loc == null ? "" : loc[0].replace("http://", "") + " " + loc[1])
                        .put("localPath", Keys.localFile().getAbsolutePath())
                        .put("landscape", Keys.prefs(MainActivity.this).getBoolean("landscape", true)).put("bgListen", MainActivity.this.bgListen())
                        .put("mic", voice.available())
                        .put("listen", voice.isEnabled())
                        .put("tts", speaker.ready())
                        .put("ttsRu", speaker.russian())
                        .put("android", Build.VERSION.RELEASE)
                        .toString();
            } catch (Exception e) { return "{}"; }
        }
    }
}
