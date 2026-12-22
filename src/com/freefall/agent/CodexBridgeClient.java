package com.freefall.agent;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Local-only bridge to the user's already authenticated Codex CLI in Termux. */
public final class CodexBridgeClient {
    private CodexBridgeClient() {}
    public static String chat(JSONArray messages) throws Exception {
        JSONObject body = new JSONObject().put("messages", messages);
        byte[] data = body.toString().getBytes("UTF-8");
        HttpURLConnection c = (HttpURLConnection) new URL("http://127.0.0.1:8765/act").openConnection();
        c.setConnectTimeout(5000);
        c.setReadTimeout(180000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setFixedLengthStreamingMode(data.length);
        OutputStream out = c.getOutputStream();
        out.write(data);
        out.close();
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        if (in != null) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            in.close();
        }
        c.disconnect();
        String response = b.toString("UTF-8");
        if (code >= 400) throw new LlmClient.HttpError(code, "Codex Bridge HTTP " + code + ": " + Ui.cut(response, 250));
        JSONObject j = new JSONObject(response);
        String content = j.optString("content", "");
        if (content.length() == 0) throw new java.io.IOException("Codex Bridge вернул пустой ответ: " + Ui.cut(response, 200));
        return content;
    }
}
