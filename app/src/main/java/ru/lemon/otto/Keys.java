package ru.lemon.otto;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

/** Где взять адрес своего ИИ: панель (в приоритете) или файл R001/local.txt. */
final class Keys {
    static final String DIR = "R001";
    static final String DEFAULT_MODEL = "qwen3.5:4b";

    static File localFile() {
        return new File(new File(Environment.getExternalStorageDirectory(), DIR), "local.txt");
    }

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

    /** «192.168.1.5:11434 qwen3.5:4b» → {«http://192.168.1.5:11434», «qwen3.5:4b»}. */
    static String[] local(Context c) {
        String t = prefs(c).getString("local", "").trim();
        if (t.isEmpty()) t = raw(localFile()).trim();
        if (t.isEmpty()) return null;
        String[] p = t.split("\\s+");
        String url = p[0];
        if (!url.startsWith("http")) url = "http://" + url;
        url = url.replaceAll("^(https?://[^/]+).*$", "$1");      // только адрес, без пути
        if (!url.matches("^https?://[^/]+:\\d+$")) url = url + ":11434"; // порт Ollama по умолчанию
        String model = p.length > 1 ? p[1] : DEFAULT_MODEL;
        return new String[]{url, model};
    }

    static void saveLocal(Context c, String v) {
        prefs(c).edit().putString("local", v == null ? "" : v.trim()).apply();
    }

    /** Создаёт папку R001 с пустым local.txt и подсказкой. */
    static void prepareFolder() {
        try {
            File d = new File(Environment.getExternalStorageDirectory(), DIR);
            if (!d.exists()) d.mkdirs();
            File k = localFile();
            if (!k.exists()) new FileOutputStream(k).close();
            File r = new File(d, "ПРОЧТИ.txt");
            FileOutputStream o = new FileOutputStream(r);
            o.write(("Мозг Отто — свой ИИ на ноутбуке (Ollama).\n"
                    + "Впиши в local.txt одной строкой адрес ноутбука и модель, например:\n"
                    + "192.168.1.5:11434 qwen3.5:4b\n"
                    + "Отто перечитывает файл при каждом запросе — перезапускать не нужно.\n").getBytes("UTF-8"));
            o.close();
        } catch (Exception ignored) { }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("otto", Context.MODE_PRIVATE);
    }

    private Keys() { }
}
