package ru.lemon.otto;

import android.content.Context;

import org.json.JSONObject;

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

    static String names(Context c) {
        StringBuilder b = new StringBuilder();
        Iterator<String> it = all(c).keys();
        while (it.hasNext()) { if (b.length() > 0) b.append(", "); b.append(it.next()); }
        return b.toString();
    }

    private Channels() { }
}
