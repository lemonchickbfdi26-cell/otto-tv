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
        boolean hasGiga = !giga.isEmpty(), hasGroq = !groq.isEmpty(), hasBackup = hasGiga || hasGroq;
        StringBuilder errs = new StringBuilder();
        // {адрес, модель, имя}: Z.ai быстрый → GigaChat без очереди → запасные
        String[][] chain = {
                {ZAI, "glm-4.5-flash", "GLM-4.5"},
                {GROQ, "moonshotai/kimi-k2-instruct-0905", "Groq Kimi"},
                {GROQ, "llama-3.3-70b-versatile", "Groq Llama"},
                {GIGA, "GigaChat-2-Max", "GigaChat Max"},
                {GIGA, "GigaChat-2", "GigaChat Lite"},
                {ZAI, "glm-4.7-flash", "GLM-4.7"},
                {POLL, "openai", "Pollinations"}
        };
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
        h.setReadTimeout(zai ? 16000 : 20000);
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
