package ru.lemon.otto;

import android.os.Environment;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URL;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.UUID;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/**
 * GigaChat (Сбер): ключ авторизации → токен на 30 минут → запрос.
 * Сбер подписывает свои сайты сертификатом Минцифры, которого нет в Android, поэтому
 * для его адресов доверяем цепочке «Russian Trusted Root CA» (или файлу сертификата в папке R001).
 */
final class Giga {
    static final String OAUTH = "https://ngw.devices.sberbank.ru:9443/api/v2/oauth";
    static final String CHAT = "https://api.giga.chat/v1/chat/completions";

    private static String token = "", tokenFor = "";
    private static long tokenUntil = 0;
    private static SSLSocketFactory ssl;

    static String chat(String key, String model, JSONObject body) throws Exception {
        String t = token(key, false);
        body.put("model", model);
        try {
            return post(CHAT, "application/json", "Bearer " + t, body.toString(), null);
        } catch (AiClient.HttpErr e) {
            if (e.code != 401) throw e;
            t = token(key, true); // токен истёк — взять новый и повторить
            return post(CHAT, "application/json", "Bearer " + t, body.toString(), null);
        }
    }

    private static synchronized String token(String key, boolean force) throws Exception {
        long now = System.currentTimeMillis();
        if (!force && key.equals(tokenFor) && !token.isEmpty() && now < tokenUntil - 60000) return token;
        String r = post(OAUTH, "application/x-www-form-urlencoded", "Basic " + key,
                "scope=GIGACHAT_API_PERS", UUID.randomUUID().toString());
        JSONObject j = new JSONObject(r);
        token = j.getString("access_token");
        long exp = j.optLong("expires_at", 0);
        if (exp > 0 && exp < 100000000000L) exp *= 1000; // секунды → миллисекунды
        tokenUntil = exp > now ? exp : now + 25 * 60000;
        tokenFor = key;
        return token;
    }

    private static String post(String url, String type, String auth, String body, String rqUid) throws Exception {
        HttpsURLConnection h = (HttpsURLConnection) new URL(url).openConnection();
        h.setSSLSocketFactory(factory());
        h.setConnectTimeout(8000);
        h.setReadTimeout(25000);
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", type + "; charset=utf-8");
        h.setRequestProperty("Accept", "application/json");
        h.setRequestProperty("User-Agent", "otto-tv/1.0");
        h.setRequestProperty("Authorization", auth);
        if (rqUid != null) h.setRequestProperty("RqUID", rqUid);
        OutputStream o = h.getOutputStream();
        o.write(body.getBytes("UTF-8"));
        o.close();
        int code = h.getResponseCode();
        String text = readAll(code >= 400 ? h.getErrorStream() : h.getInputStream());
        h.disconnect();
        if (code >= 400) throw new AiClient.HttpErr(code, text.length() > 200 ? text.substring(0, 200) : text);
        return text;
    }

    private static synchronized SSLSocketFactory factory() throws Exception {
        if (ssl != null) return ssl;
        TrustManagerFactory tf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tf.init((KeyStore) null);
        final X509TrustManager sys = (X509TrustManager) tf.getTrustManagers()[0];
        final X509TrustManager extra = userCerts();
        TrustManager tm = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] c, String a) throws CertificateException { sys.checkClientTrusted(c, a); }
            @Override public X509Certificate[] getAcceptedIssuers() { return sys.getAcceptedIssuers(); }
            @Override public void checkServerTrusted(X509Certificate[] chain, String a) throws CertificateException {
                try { sys.checkServerTrusted(chain, a); return; } catch (CertificateException e) {
                    if (extra != null) { extra.checkServerTrusted(chain, a); return; }
                    if (russianChain(chain)) return;
                    throw e;
                }
            }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{tm}, new SecureRandom());
        ssl = ctx.getSocketFactory();
        return ssl;
    }

    /** Цепочка должна быть цельной (каждый подписан следующим), действующей и вести к «Russian Trusted Root CA». */
    private static boolean russianChain(X509Certificate[] chain) {
        if (chain == null || chain.length == 0) return false;
        try {
            for (int i = 0; i < chain.length; i++) {
                chain[i].checkValidity();
                if (i + 1 < chain.length) chain[i].verify(chain[i + 1].getPublicKey());
            }
            String top = chain[chain.length - 1].getIssuerX500Principal().getName();
            return top.contains("Russian Trusted Root CA");
        } catch (Exception e) {
            return false;
        }
    }

    /** Если положить сертификат Минцифры (.cer/.crt/.pem) в папку R001 — проверка будет полноценной. */
    private static X509TrustManager userCerts() {
        try {
            File d = new File(Environment.getExternalStorageDirectory(), Keys.DIR);
            File[] fs = d.listFiles();
            if (fs == null) return null;
            KeyStore ks = KeyStore.getInstance(KeyStore.getDefaultType());
            ks.load(null, null);
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            int n = 0;
            for (File f : fs) {
                String name = f.getName().toLowerCase();
                if (!(name.endsWith(".cer") || name.endsWith(".crt") || name.endsWith(".pem"))) continue;
                InputStream in = new FileInputStream(f);
                for (java.security.cert.Certificate c : cf.generateCertificates(in)) ks.setCertificateEntry("c" + (n++), c);
                in.close();
            }
            if (n == 0) return null;
            TrustManagerFactory tf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tf.init(ks);
            return (X509TrustManager) tf.getTrustManagers()[0];
        } catch (Exception e) {
            return null;
        }
    }

    private static String readAll(InputStream in) throws Exception {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[4096]; int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        return new String(out.toByteArray(), "UTF-8");
    }

    private Giga() { }
}
