package ru.lemon.otto;

import android.content.Context;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Запомненные каналы и передачи: «название → ссылка».
 * Пополняется, когда в KION (или где угодно) нажимаешь «Поделиться» → otto.
 */
final class Channels {
    private static final Pattern URL = Pattern.compile("https?://\\S+");

    static JSONObject all(Context c) {
        JSONObject j;
        try { j = new JSONObject(Keys.prefs(c).getString("channels", "{}")); } catch (Exception e) { j = new JSONObject(); }
        try { // известные заранее
            if (!j.has("первый канал")) j.put("первый канал", "https://kion.ru/tv/channel/144562190");
            if (!j.has("россия 1")) j.put("россия 1", "https://kion.ru/tv/channel/319657382");
        } catch (Exception ignored) { }
        return j;
    }

    /** Разобрать «Поделиться»: найти ссылку и название. Вернёт название или null. */
    static String learn(Context c, String subject, String text) {
        String all = (subject == null ? "" : subject + " ") + (text == null ? "" : text);
        Matcher m = URL.matcher(all);
        if (!m.find()) return null;
        String url = m.group().replaceAll("[)\\].,»\"']+$", "");
        String name = subject != null && !subject.trim().isEmpty() ? subject : all.substring(0, m.start());
        name = clean(name);
        if (name.isEmpty()) name = clean(all.substring(m.end()));
        if (name.isEmpty()) return null;
        try {
            JSONObject j = all(c);
            j.put(name, url);
            Keys.prefs(c).edit().putString("channels", j.toString()).apply();
        } catch (Exception e) { return null; }
        return name;
    }

    static void forget(Context c, String name) {
        try {
            JSONObject j = all(c);
            j.remove(clean(name));
            Keys.prefs(c).edit().putString("channels", j.toString()).apply();
        } catch (Exception ignored) { }
    }

    /** Убрать из названия рекламные хвосты: «смотрите … онлайн в KION». */
    static String clean(String s) {
        String t = s.toLowerCase(Locale.ROOT).replace("ё", "е");
        t = t.replaceAll("(?i)(смотри(те)?|смотреть|онлайн|бесплатно|в хорошем качестве|прямой эфир|в kion|на kion|в кион|на кион|kion|кион|телеканал|сериал|фильм)", " ");
        t = t.replaceAll("[«»\"'|:—–\\-]+", " ").replaceAll("\\s+", " ").trim();
        if (t.length() > 40) t = t.substring(0, 40).trim();
        return t;
    }

    private static final Pattern LINK = Pattern.compile(
            "<a[^>]*href=\"([^\"]*/tv/channel/(\\d+)[^\"]*)\"[^>]*>(.*?)</a>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern ALT = Pattern.compile("(?:alt|title|aria-label)=\"([^\"]{2,60})\"", Pattern.CASE_INSENSITIVE);

    /** Скачать список телеканалов с kion.ru и запомнить все. Вернёт, сколько нашлось. */
    static int importKion(Context c) {
        String[] pages = {"https://kion.ru/tv/all-channels?genreID=AllChannels", "https://kion.ru/tv"};
        JSONObject j = all(c);
        int found = 0;
        for (String page : pages) {
            String html;
            try { html = get(page); } catch (Exception e) { continue; }
            Matcher m = LINK.matcher(html);
            while (m.find()) {
                String id = m.group(2), inner = m.group(3);
                String name = inner.replaceAll("<[^>]*>", " ").replaceAll("&nbsp;|&#160;", " ")
                        .replace("&amp;", "&").replace("&quot;", "\"").replaceAll("\\s+", " ").trim();
                if (name.length() < 2) { Matcher a = ALT.matcher(inner); if (a.find()) name = a.group(1); }
                name = halves(name);
                String key = clean(name);
                if (key.length() < 2) continue;
                try {
                    if (!j.has(key)) { j.put(key, "https://kion.ru/tv/channel/" + id); found++; }
                } catch (Exception ignored) { }
            }
        }
        Keys.prefs(c).edit().putString("channels", j.toString()).putLong("kionAt", System.currentTimeMillis()).apply();
        return found;
    }

    /** «Матч ТВ Матч ТВ» → «Матч ТВ» (картинка и подпись с одним названием). */
    private static String halves(String s) {
        String t = s.trim();
        int n = t.length();
        if (n % 2 == 1) {
            String a = t.substring(0, n / 2).trim(), b = t.substring(n / 2 + 1).trim();
            if (a.equalsIgnoreCase(b)) return a;
        }
        return t;
    }

    private static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(15000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 7.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/119.0 Mobile Safari/537.36");
        h.setRequestProperty("Accept-Language", "ru-RU,ru");
        InputStream in = h.getInputStream();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192]; int k;
        while ((k = in.read(b)) > 0) out.write(b, 0, k);
        in.close();
        h.disconnect();
        return new String(out.toByteArray(), "UTF-8");
    }

    static String names(Context c) {
        StringBuilder b = new StringBuilder();
        Iterator<String> it = all(c).keys();
        while (it.hasNext()) { if (b.length() > 0) b.append(", "); b.append(it.next()); }
        return b.toString();
    }

    private Channels() { }
}
