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
import android.view.View;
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
    private boolean foreground = false, pageReady = false;
    private String pendingHeard = null;

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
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
        web = new WebView(this);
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
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && voice.available()
                && Keys.prefs(this).getBoolean("listen", true)) voice.setEnabled(true);
    }

    // ---------- жизненный цикл ----------
    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        immersive();
        voice.setListener(this);
        voice.setMuteMusic(true);
        js("window.__otto&&__otto._fg(true)");
    }

    @Override protected void onPause() {
        super.onPause();
        foreground = false;
        voice.setMuteMusic(false);
        js("window.__otto&&__otto._fg(false)");
    }

    @Override protected void onDestroy() {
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
        if (foreground) { heardToJs(text, fin, false); return; }
        if (!fin || !WAKE.matcher(text).find()) return;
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
        if (!"start".equals(state)) voice.setPaused(false);
        js("window.__otto&&__otto._tts(" + JSONObject.quote(id) + "," + JSONObject.quote(state) + ")");
    }

    private void js(final String code) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(code, null); });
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
                case "web":
                    launch(view("https://yandex.ru/search/?text=" + URLEncoder.encode(a, "UTF-8")));
                    return "ok";
                case "app": {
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

    /** Ищет установленное приложение по названию: «кион», «KION», «ютуб»... */
    private Intent findApp(String name) {
        String n = name.toLowerCase(Locale.ROOT).replace("ё", "е");
        if (n.contains("ютуб") || n.contains("youtube")) n = "youtube";
        if (n.contains("кион") || n.contains("kion")) n = "kion";
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(main, 0);
        for (ResolveInfo r : apps) {
            String label = String.valueOf(r.loadLabel(pm)).toLowerCase(Locale.ROOT).replace("ё", "е");
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(getPackageName())) continue;
            if (label.contains(n) || n.contains(label) && label.length() > 2) {
                Intent i = pm.getLaunchIntentForPackage(pkg);
                if (i != null) return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
        }
        return null;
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
                if (!speaker.speak(id, text, pitch, rate)) onSpeech(id, "error");
            });
            return true;
        }

        @JavascriptInterface public void stopSpeak() { speaker.stop(); voice.setPaused(false); }

        @JavascriptInterface public void listen(boolean on) {
            Keys.prefs(MainActivity.this).edit().putBoolean("listen", on).apply();
            voice.setEnabled(on);
        }

        @JavascriptInterface public void pauseListen(boolean p) { voice.setPaused(p); }

        @JavascriptInterface public String action(String kind, String arg) { return doAction(kind, arg); }

        @JavascriptInterface public void setKey(String key) { Keys.save(MainActivity.this, key); }

        @JavascriptInterface public String status() {
            try {
                String where = Keys.where(MainActivity.this);
                return new JSONObject()
                        .put("key", !where.isEmpty())
                        .put("keyWhere", where)
                        .put("keyMask", Keys.mask(Keys.zaiKey(MainActivity.this)))
                        .put("keyPath", Keys.mainFile().getAbsolutePath())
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
