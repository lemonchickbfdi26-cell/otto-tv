package ru.lemon.otto;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;

/** Где искать ключ Z.ai: R001/key.txt на памяти устройства, папка приложения, настройки. */
final class Keys {
    static final String DIR = "R001";

    static File mainFile() {
        return new File(new File(Environment.getExternalStorageDirectory(), DIR), "key.txt");
    }

    static String clean(String s) {
        return s == null ? "" : s.replaceAll("[^A-Za-z0-9._-]", "");
    }

    static String read(File f) { return clean(raw(f)); }

    static String raw(File f) {
        try {
            if (!f.exists()) return "";
            InputStream in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[1024]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            in.close();
            return new String(out.toByteArray(), "UTF-8");
        } catch (Exception e) { return ""; }
    }

    static String zaiKey(Context c) {
        String k = read(mainFile());
        if (k.isEmpty()) {
            File own = c.getExternalFilesDir(null);
            if (own != null) k = read(new File(own, "key.txt"));
        }
        if (k.isEmpty()) k = prefs(c).getString("key", "");
        return k;
    }

    /** Ключ авторизации GigaChat (base64): R001/giga.txt, папка приложения или настройки. */
    static String gigaKey(Context c) {
        String k = cleanB64(raw(new File(new File(Environment.getExternalStorageDirectory(), DIR), "giga.txt")));
        if (k.isEmpty()) {
            File own = c.getExternalFilesDir(null);
            if (own != null) k = cleanB64(raw(new File(own, "giga.txt")));
        }
        if (k.isEmpty()) k = prefs(c).getString("giga", "");
        return k;
    }

    /** Ключ Groq: R001/groq.txt, папка приложения или настройки. */
    static String groqKey(Context c) {
        String k = read(new File(new File(Environment.getExternalStorageDirectory(), DIR), "groq.txt"));
        if (k.isEmpty()) {
            File own = c.getExternalFilesDir(null);
            if (own != null) k = read(new File(own, "groq.txt"));
        }
        if (k.isEmpty()) k = prefs(c).getString("groq", "");
        return k;
    }

    static void saveGroq(Context c, String key) {
        prefs(c).edit().putString("groq", clean(key)).apply();
    }

    /** Свой ИИ (Ollama и т.п.): R001/local.txt — «http://192.168.1.5:11434 qwen2.5:7b». */
    static String[] local(Context c) {
        String t = raw(new File(new File(Environment.getExternalStorageDirectory(), DIR), "local.txt")).trim();
        if (t.isEmpty()) t = prefs(c).getString("local", "").trim();
        if (t.isEmpty()) return null;
        String[] p = t.split("\\s+");
        String url = p[0];
        if (!url.startsWith("http")) url = "http://" + url;
        if (!url.contains("/v1/")) url = url.replaceAll("/+$", "") + "/v1/chat/completions";
        String model = p.length > 1 ? p[1] : "qwen2.5:7b";
        return new String[]{url, model};
    }

    static void saveLocal(Context c, String v) {
        prefs(c).edit().putString("local", v == null ? "" : v.trim()).apply();
    }

    static String cleanB64(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.toLowerCase().startsWith("basic ")) s = s.substring(6);
        return s.replaceAll("[^A-Za-z0-9+/=]", "");
    }

    static void saveGiga(Context c, String key) {
        prefs(c).edit().putString("giga", cleanB64(key)).apply();
    }

    static String where(Context c) {
        if (!read(mainFile()).isEmpty()) return mainFile().getAbsolutePath();
        File own = c.getExternalFilesDir(null);
        if (own != null && !read(new File(own, "key.txt")).isEmpty()) return new File(own, "key.txt").getAbsolutePath();
        if (!prefs(c).getString("key", "").isEmpty()) return "настройки приложения";
        return "";
    }

    static void save(Context c, String key) {
        prefs(c).edit().putString("key", clean(key)).apply();
    }

    /** Создаёт папку R001 с пустым key.txt и подсказкой, чтобы было куда вставить ключ. */
    static void prepareFolder() {
        try {
            File d = new File(Environment.getExternalStorageDirectory(), DIR);
            if (!d.exists()) d.mkdirs();
            File k = new File(d, "key.txt");
            if (!k.exists()) new FileOutputStream(k).close();
            File g = new File(d, "giga.txt");
            if (!g.exists()) new FileOutputStream(g).close();
            File q = new File(d, "groq.txt");
            if (!q.exists()) new FileOutputStream(q).close();
            File r = new File(d, "ПРОЧТИ.txt");
            if (!r.exists()) {
                FileOutputStream o = new FileOutputStream(r);
                o.write(("Вставь ключ Z.ai одной строкой в key.txt и сохрани.\n"
                        + "Ключ авторизации GigaChat — одной строкой в giga.txt.\n"
                        + "Ключ Groq (gsk_...) — одной строкой в groq.txt.\n"
                        + "Отто перечитывает файл при каждом запросе — перезапускать не нужно.\n").getBytes("UTF-8"));
                o.close();
            }
        } catch (Exception ignored) { }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("otto", Context.MODE_PRIVATE);
    }

    private Keys() { }
}
