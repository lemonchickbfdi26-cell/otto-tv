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
 * Мозг Отто — свой ИИ на ноутбуке (Ollama) по домашнему Wi-Fi.
 * Без ключей, лимитов и очередей. Облачные ИИ убраны (лежат в истории git, если понадобятся).
 */
final class AiClient {
    static final class Result {
        boolean ok; String text = ""; String provider = ""; String error = "";
    }

    static Result ask(Context c, String prompt) {
        String[] loc = Keys.local(c);
        Result r = new Result();
        if (loc == null) {
            r.error = "свой ИИ не настроен — впиши адрес ноутбука в панели (кнопка «Назад»)";
            return r;
        }
        long t0 = System.currentTimeMillis();
        try {
            r = ollama(loc[0], loc[1], prompt, true);
            r.provider = loc[1];
            return r;
        } catch (HttpErr e) {
            r = new Result();
            if (e.code == 404) r.error = "на ноутбуке нет модели " + loc[1] + " — выполни там: ollama pull " + loc[1];
            else r.error = "ноутбук ответил " + e.code + ": " + e.getMessage();
        } catch (java.net.SocketTimeoutException e) {
            r = new Result();
            long sec = (System.currentTimeMillis() - t0) / 1000;
            r.error = sec < 30
                    ? "не могу достучаться до ноутбука " + loc[0].replace("http://", "") + " — Ollama запущена и открыта для сети? Проверь в браузере телефона этот адрес"
                    : "ноутбук думал " + sec + " с и не ответил — модель слишком медленная, попробуй модель поменьше";
        } catch (Exception e) {
            r = new Result();
            r.error = "ноутбук не отвечает (" + e.getClass().getSimpleName() + ") — он включён, Ollama запущен, вы в одном Wi-Fi?";
        }
        return r;
    }

    static final class HttpErr extends Exception {
        final int code;
        HttpErr(int code, String body) { super(body); this.code = code; }
    }

    /** Родной API Ollama: можно выключить «размышления» и задать длину контекста прямо в запросе. */
    private static Result ollama(String base, String model, String prompt, boolean noThink) throws Exception {
        JSONObject body = new JSONObject();
        body.put("model", model);
        JSONArray msgs = new JSONArray();
        int k = prompt.indexOf("<<<DYN>>>");
        if (k >= 0) { // правила — системным сообщением (не меняются и кэшируются), ситуация — от сэра
            msgs.put(new JSONObject().put("role", "system").put("content", prompt.substring(0, k)));
            msgs.put(new JSONObject().put("role", "user").put("content", prompt.substring(k + 9)));
        } else msgs.put(new JSONObject().put("role", "user").put("content", prompt));
        body.put("messages", msgs);
        body.put("stream", false);
        body.put("format", "json");
        body.put("keep_alive", "30m"); // держать модель в видеокарте полчаса — ответы быстрее
        if (noThink) body.put("think", false);
        // Окно постоянное: если менять num_ctx между запросами, Ollama каждый раз заново загружает модель
        int ctx = prompt.length() < 9000 ? 4096 : 8192;
        body.put("options", new JSONObject().put("num_ctx", ctx).put("temperature", 0.85).put("num_predict", prompt.length() < 6000 ? 300 : 1400));

        HttpURLConnection h = (HttpURLConnection) new URL(base + "/api/chat").openConnection();
        h.setConnectTimeout(5000);
        h.setReadTimeout(240000); // первый ответ после запуска долгий: модель грузится и читает все правила
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        OutputStream o = h.getOutputStream();
        o.write(body.toString().getBytes("UTF-8"));
        o.close();

        int code = h.getResponseCode();
        String text = readAll(code >= 400 ? h.getErrorStream() : h.getInputStream());
        h.disconnect();
        if (code >= 400) {
            // старые модели не знают про «размышления» — повторить без этого флага
            if (noThink && text.toLowerCase().contains("think")) return ollama(base, model, prompt, false);
            throw new HttpErr(code, text.length() > 160 ? text.substring(0, 160) : text);
        }
        String content = new JSONObject(text).getJSONObject("message").optString("content", "");
        if (content.indexOf('{') < 0) throw new HttpErr(422, "ответ не в JSON");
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
