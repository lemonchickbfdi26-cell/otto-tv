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

    static String read(File f) {
        try {
            if (!f.exists()) return "";
            InputStream in = new FileInputStream(f);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[1024]; int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
            in.close();
            return clean(new String(out.toByteArray(), "UTF-8"));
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
            File r = new File(d, "ПРОЧТИ.txt");
            if (!r.exists()) {
                FileOutputStream o = new FileOutputStream(r);
                o.write(("Вставь ключ Z.ai одной строкой в key.txt и сохрани.\n"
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
