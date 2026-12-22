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
    static final String DEFAULT_MODEL = "qwen2.5:7b";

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

    /** «192.168.1.5:11434 qwen2.5:7b» → {«http://192.168.1.5:11434», «qwen2.5:7b»}. */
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
                    + "192.168.1.5:11434 qwen2.5:7b\n"
                    + "Отто перечитывает файл при каждом запросе — перезапускать не нужно.\n"
                    + "memory.txt — что Отто помнит о тебе, по одному факту в строке. Можно править руками.\n").getBytes("UTF-8"));
            o.close();
        } catch (Exception ignored) { }
    }

    static File memoryFile() {
        return new File(new File(Environment.getExternalStorageDirectory(), DIR), "memory.txt");
    }

    /** Память Отто: по факту в строке. Файл главнее — его можно править руками; без доступа к файлам живёт в настройках. */
    static String memory(Context c) {
        File f = memoryFile();
        String t = f.canRead() ? raw(f) : prefs(c).getString("memory", "");
        return t.startsWith("\uFEFF") ? t.substring(1) : t;
    }

    static void saveMemory(Context c, String v) {
        String t = v == null ? "" : v;
        prefs(c).edit().putString("memory", t).apply();
        try {
            FileOutputStream o = new FileOutputStream(memoryFile());
            o.write(t.getBytes("UTF-8"));
            o.close();
        } catch (Exception ignored) { }
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("otto", Context.MODE_PRIVATE);
    }

    private Keys() { }
}
