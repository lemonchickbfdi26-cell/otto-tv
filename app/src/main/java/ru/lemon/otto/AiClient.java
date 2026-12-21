package ru.lemon.otto;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Мозг Отто: по очереди пробует GLM-4.5-Flash, GLM-4.7-Flash (Z.ai, один ключ)
 * и Pollinations без ключа. Перегрузка, таймаут или ошибка — сразу следующий.
 */
final class AiClient {
    static final String ZAI = "https://api.z.ai/api/paas/v4/chat/completions";
    static final String POLL = "https://text.pollinations.ai/openai";
    static final String GIGA = "giga";
    static final String GROQ = "https://api.groq.com/openai/v1/chat/completions";

    static final class Result {
        boolean ok; String text = ""; String provider = ""; String error = "";
    }

    static Result ask(Context c, String prompt) {
        String key = Keys.zaiKey(c), giga = Keys.gigaKey(c), groq = Keys.groqKey(c);
        boolean hasGiga = !giga.isEmpty(), hasGroq = !groq.isEmpty(), hasBackup = hasGiga || hasGroq || Keys.local(c) != null;
        StringBuilder errs = new StringBuilder();
        // {адрес, модель, имя}: Z.ai быстрый → GigaChat без очереди → запасные
        java.util.List<String[]> list = new java.util.ArrayList<>();
        String[] local = Keys.local(c);
        if (local != null) list.add(new String[]{local[0], local[1], "Свой ИИ"});
        list.add(new String[]{ZAI, "glm-4.5-flash", "GLM-4.5"});
        if (hasGroq) {
            java.util.List<String> gm = groqModels(groq);
            if (gm.isEmpty()) errs.append("Groq: ").append(groqWhy.isEmpty() ? "моделей нет" : groqWhy).append("; ");
            for (String m : gm) list.add(new String[]{GROQ, m, "Groq " + m.replaceAll("^.*/", "")});
        }
        list.add(new String[]{GIGA, "GigaChat-2-Max", "GigaChat Max"});
        list.add(new String[]{GIGA, "GigaChat-2", "GigaChat Lite"});
        list.add(new String[]{ZAI, "glm-4.7-flash", "GLM-4.7"});
        list.add(new String[]{POLL, "openai", "Pollinations"});
        String[][] chain = list.toArray(new String[0][]);
        boolean badKey = key.isEmpty(), badGiga = !hasGiga, badGroq = !hasGroq;
        for (String[] p : chain) {
            boolean zai = p[0].equals(ZAI), gc = p[0].equals(GIGA), gq = p[0].equals(GROQ);
            if (zai && badKey || gc && badGiga || gq && badGroq) continue;
            try {
                Result r;
                try {
                    r = call(p[0], p[1], zai ? key : gc ? giga : gq ? groq : null, prompt);
                } catch (HttpErr e) {
                    // без GigaChat подождать и повторить; с ним — сразу к следующему, без ожидания
                    if (hasBackup || !zai || e.code != 429 && e.code < 500) throw e;
                    Thread.sleep(2500);
                    r = call(p[0], p[1], zai ? key : null, prompt);
                }
                r.provider = p[2];
                return r;
            } catch (HttpErr e) {
                errs.append(p[2]).append(": ").append(e.code).append(e.zaiCode.isEmpty() ? "" : "/" + e.zaiCode).append("; ");
                if (zai && e.code == 401) badKey = true;
                if (gq && (e.code == 401 || e.code == 403)) badGroq = true;
                if (gq && e.code == 404) groqCache = null; // модель убрали — в следующий раз спросим список заново
                if (gc && (e.code == 401 || e.code == 400 && p[1].equals("GigaChat-2"))) badGiga = true;
            } catch (Exception e) {
                errs.append(p[2]).append(": ").append(e.getClass().getSimpleName()).append("; ");
                if (gc && e instanceof javax.net.ssl.SSLException) badGiga = true;
            }
        }
        Result r = new Result();
        r.ok = false;
        r.error = key.isEmpty() && !hasBackup ? "нет ключей; " + errs : errs.toString();
        return r;
    }

    // ---------- Groq: какие модели есть прямо сейчас ----------
    private static java.util.List<String> groqCache;
    private static String groqCacheKey = "";
    private static long groqCacheAt = 0;
    static String groqWhy = "";
    private static final String[] GROQ_PREFER = {"kimi", "llama-4-maverick", "llama-3.3-70b", "llama-4", "qwen", "deepseek", "mistral", "gemma", "gpt-oss", "llama"};
    private static final String[] GROQ_SKIP = {"whisper", "tts", "guard", "playai", "orpheus", "embed", "compound", "distil", "safeguard", "8b", "instant"};

    static synchronized java.util.List<String> groqModels(String key) {
        long now = System.currentTimeMillis();
        if (groqCache != null && key.equals(groqCacheKey) && now - groqCacheAt < 6 * 3600000L) return groqCache;
        java.util.List<String> all = new java.util.ArrayList<>();
        try {
            HttpURLConnection h = (HttpURLConnection) new URL("https://api.groq.com/openai/v1/models").openConnection();
            h.setConnectTimeout(8000);
            h.setReadTimeout(10000);
            h.setRequestProperty("Authorization", "Bearer " + key);
            int code = h.getResponseCode();
            String text = readAll(code >= 400 ? h.getErrorStream() : h.getInputStream());
            h.disconnect();
            if (code >= 400) groqWhy = code + " " + (text.length() > 80 ? text.substring(0, 80) : text);
            if (code < 400) {
                JSONArray d = new JSONObject(text).getJSONArray("data");
                for (int i = 0; i < d.length(); i++) {
                    String id = d.getJSONObject(i).optString("id", "");
                    String low = id.toLowerCase(java.util.Locale.ROOT);
                    boolean skip = id.isEmpty();
                    for (String k : GROQ_SKIP) if (low.contains(k)) skip = true;
                    if (!skip) all.add(id);
                if (all.isEmpty() && i == d.length() - 1) groqWhy = "доступных моделей 0 (регион?)";
                }
            }
        } catch (Exception e) { groqWhy = e.getClass().getSimpleName(); }
        java.util.List<String> best = new java.util.ArrayList<>();
        for (String pref : GROQ_PREFER)
            for (String id : all)
                if (best.size() < 3 && !best.contains(id) && id.toLowerCase(java.util.Locale.ROOT).contains(pref)) best.add(id);
        groqCache = best; groqCacheKey = key; groqCacheAt = now;
        return best;
    }

    static final class HttpErr extends Exception {
        final int code;
        final String zaiCode;
        HttpErr(int code, String body) {
            super(code + " " + body);
            this.code = code;
            String z = "";
            try { z = new JSONObject(body).getJSONObject("error").optString("code", ""); } catch (Exception ignored) { }
            zaiCode = z;
        }
    }

    private static Result call(String url, String model, String key, String prompt) throws Exception {
        boolean zai = ZAI.equals(url);
        JSONObject body = new JSONObject();
        body.put("model", model);
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "user").put("content", prompt));
        body.put("messages", msgs);
        body.put("temperature", 0.85);
        body.put("max_tokens", 1400);
        if (GIGA.equals(url)) return parse(Giga.chat(key, model, body));
        body.put("response_format", new JSONObject().put("type", "json_object"));
        if (zai) body.put("thinking", new JSONObject().put("type", "disabled"));

        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        boolean mine = !zai && !GROQ.equals(url) && !POLL.equals(url);
        h.setReadTimeout(zai ? 12000 : mine ? 60000 : 20000);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (key != null) h.setRequestProperty("Authorization", "Bearer " + key);
        OutputStream o = h.getOutputStream();
        o.write(body.toString().getBytes("UTF-8"));
        o.close();

        int code = h.getResponseCode();
        String text = readAll(code >= 400 ? h.getErrorStream() : h.getInputStream());
        h.disconnect();
        if (code >= 400) throw new HttpErr(code, text.length() > 200 ? text.substring(0, 200) : text);
        return parse(text);
    }

    private static Result parse(String text) throws Exception {
        String content;
        try {
            content = new JSONObject(text).getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").optString("content", "");
        } catch (Exception e) {
            content = text; // Pollinations иногда отдаёт просто текст
        }
        if (content.indexOf('{') < 0) throw new HttpErr(422, "не JSON");
        Result r = new Result();
        r.ok = true;
        r.text = content;
        return r;
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[4096]; int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        return new String(out.toByteArray(), "UTF-8");
    }

    private AiClient() { }
}
