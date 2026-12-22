package com.freefall.agent;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Minimal client for any OpenAI-compatible /chat/completions endpoint. */
public class LlmClient {

    public static String chat(Context c, JSONArray messages) throws Exception {
        if (Prefs.provider(c) == 10) return CodexBridgeClient.chat(messages);
        String base = Prefs.baseUrl(c).trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.length() == 0) throw new IOException("还没有填写接口地址（Base URL）");
        String url = base.endsWith("/chat/completions") ? base : base + "/chat/completions";

        JSONObject body = new JSONObject();
        body.put("model", Prefs.model(c).trim());
        body.put("messages", messages);
        body.put("stream", false);
        byte[] payload = body.toString().getBytes("UTF-8");

        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(20000);
        con.setReadTimeout(150000);
        con.setRequestMethod("POST");
        con.setDoOutput(true);
        con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        con.setRequestProperty("Accept", "application/json");
        String key = Prefs.apiKey(c).trim();
        if (key.length() == 0) throw new IOException("Не указан API Key. Вставьте ключ выбранного ИИ-сервиса в настройках.");
        con.setRequestProperty("Authorization", "Bearer " + key);
        // Google Gemini accepts its API key through x-goog-api-key as well.
        if (url.contains("generativelanguage.googleapis.com")) con.setRequestProperty("x-goog-api-key", key);
        if (url.contains("anthropic.com")) con.setRequestProperty("x-api-key", key);
        if (url.contains("openrouter.ai")) con.setRequestProperty("X-Title", "Freefall");
        con.setFixedLengthStreamingMode(payload.length);

        OutputStream os = con.getOutputStream();
        os.write(payload);
        os.close();

        int code = con.getResponseCode();
        InputStream is = code >= 400 ? con.getErrorStream() : con.getInputStream();
        String resp = is == null ? "" : read(is);
        con.disconnect();
        if (code >= 400) throw new HttpError(code, "HTTP " + code + "：" + Ui.cut(errorText(resp), 300));

        JSONObject j = new JSONObject(resp);
        JSONObject usage = j.optJSONObject("usage");
        if (usage != null) Balance.addUsage(c, usage.optLong("prompt_tokens", 0), usage.optLong("completion_tokens", 0));
        JSONArray choices = j.optJSONArray("choices");
        if (choices == null || choices.length() == 0)
            throw new IOException("返回里没有 choices：" + Ui.cut(resp, 200));
        JSONObject msg = choices.getJSONObject(0).getJSONObject("message");
        Object content = msg.opt("content");
        String text;
        if (content instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray arr = (JSONArray) content;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject part = arr.optJSONObject(i);
                if (part != null) sb.append(part.optString("text", ""));
            }
            text = sb.toString();
        } else {
            text = content == null || content == JSONObject.NULL ? "" : content.toString();
        }
        return text;
    }

    public static class HttpError extends IOException {
        public final int code;
        HttpError(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    static String errorText(String resp) {
        try {
            JSONObject j = new JSONObject(resp);
            Object e = j.opt("error");
            if (e instanceof JSONObject) return ((JSONObject) e).optString("message", resp);
            if (e != null) return e.toString();
            if (j.has("message")) return j.optString("message");
        } catch (Exception ignored) {
        }
        return resp;
    }

    static String read(InputStream is) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        return bo.toString("UTF-8");
    }
}
