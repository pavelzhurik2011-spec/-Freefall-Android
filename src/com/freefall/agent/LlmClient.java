package com.freefall.agent;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** OpenAI-compatible Chat Completions client. */
public class LlmClient {

    public static String chat(Context c, JSONArray messages) throws Exception {
        if (Prefs.provider(c) == 10) return CodexBridgeClient.chat(messages);

        String base = Prefs.baseUrl(c).trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        if (base.length() == 0) throw new IOException("Не указан Base URL API.");
        String model = Prefs.model(c).trim();
        if (model.length() == 0) throw new IOException("Не указана модель ИИ.");

        boolean responsesApi = base.toLowerCase(java.util.Locale.ROOT).contains("xingchiapi.com")
                || base.endsWith("/responses");
        String url;
        if (responsesApi) url = base.endsWith("/responses") ? base : base + "/responses";
        else url = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
        JSONObject body = new JSONObject();
        body.put("model", model);
        // Xingchi explicitly requires the OpenAI Responses API. Other providers keep Chat Completions.
        if (responsesApi) body.put("input", toResponsesInput(messages));
        else {
            body.put("messages", messages);
            body.put("stream", false);
        }
        // Keep routine Astra agent decisions fast when the gateway supports this hint.
        boolean lowEffort = model.toLowerCase(java.util.Locale.ROOT).startsWith("gpt-6.2-astra")
                || model.toLowerCase(java.util.Locale.ROOT).startsWith("gpt-6-astra");
        if (lowEffort) {
            if (responsesApi) body.put("reasoning", new JSONObject().put("effort", "low"));
            else body.put("reasoning_effort", "low");
        }
        byte[] payload = body.toString().getBytes("UTF-8");

        String key = Prefs.apiKey(c).trim();
        if (key.length() == 0) throw new IOException("Не указан API Key. Вставьте ключ выбранного ИИ-сервиса в настройках.");

        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(20000);
            con.setReadTimeout(150000);
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setUseCaches(false);
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            con.setRequestProperty("Accept", "application/json");
            con.setRequestProperty("User-Agent", "FreeFall-Android");
            con.setRequestProperty("Authorization", "Bearer " + key);
            if (url.contains("generativelanguage.googleapis.com")) con.setRequestProperty("x-goog-api-key", key);
            if (url.contains("anthropic.com")) con.setRequestProperty("x-api-key", key);
            if (url.contains("openrouter.ai")) con.setRequestProperty("X-Title", "Freefall");
            con.setFixedLengthStreamingMode(payload.length);

            OutputStream os = con.getOutputStream();
            try {
                os.write(payload);
                os.flush();
            } finally {
                os.close();
            }

            int code = con.getResponseCode();
            InputStream is = code >= 400 ? con.getErrorStream() : con.getInputStream();
            String resp = is == null ? "" : read(is);

            if (code >= 400) {
                String detail = errorText(resp);
                if (detail.length() == 0) detail = "Сервис не вернул описание ошибки.";
                String lower = detail.toLowerCase(java.util.Locale.ROOT);
                if (lowEffort && (lower.contains("reasoning_effort") || lower.contains("unsupported parameter")
                        || lower.contains("unknown parameter"))) {
                    con.disconnect();
                    con = null;
                    // Some OpenAI-compatible gateways do not forward this optional parameter.
                    return responsesApi ? responsesWithoutReasoningHint(c, messages) : chatWithoutReasoningHint(c, messages);
                }
                throw new HttpError(code, "HTTP " + code + ": " + Ui.cut(detail, 350));
            }
            if (resp.trim().length() == 0) throw new IOException("API вернул пустой ответ. Проверьте адрес и модель.");

            JSONObject result;
            try {
                result = new JSONObject(resp);
            } catch (JSONException e) {
                if (looksLikeHtml(resp)) {
                    throw new IOException("Сервис вернул HTML вместо JSON. Проверьте Base URL: нужен API-адрес, заканчивающийся на /v1, а не адрес сайта.");
                }
                throw new IOException("Не удалось разобрать ответ API как JSON: " + Ui.cut(resp, 220));
            }

            if (responsesApi) {
                JSONObject usage = result.optJSONObject("usage");
                if (usage != null) {
                    Balance.addUsage(c, usage.optLong("input_tokens", 0), usage.optLong("output_tokens", 0));
                }
                String answer = responsesText(result);
                if (answer.length() == 0) {
                    String status = result.optString("status", "");
                    throw new IOException("Responses API вернул пустой текст"
                            + (status.length() > 0 ? " (status: " + status + ")" : "")
                            + ". Проверьте модель и доступ к Responses API.");
                }
                return answer;
            }

            JSONObject usage = result.optJSONObject("usage");
            if (usage != null) {
                Balance.addUsage(c, usage.optLong("prompt_tokens", 0), usage.optLong("completion_tokens", 0));
            }

            JSONArray choices = result.optJSONArray("choices");
            if (choices == null || choices.length() == 0) {
                String detail = errorText(resp);
                throw new IOException(detail.length() > 0
                        ? "API не вернул choices: " + Ui.cut(detail, 250)
                        : "API ответил, но не вернул choices. Возможно, этот endpoint не поддерживает /chat/completions.");
            }

            JSONObject choice = choices.optJSONObject(0);
            if (choice == null) throw new IOException("API вернул пустой первый вариант ответа.");
            JSONObject msg = choice.optJSONObject("message");
            String answer = msg == null ? "" : readContent(msg.opt("content"));
            if (answer.length() == 0 && msg != null) {
                String refusal = msg.optString("refusal", "").trim();
                if (refusal.length() > 0) answer = refusal;
            }
            if (answer.length() == 0) {
                // Some compatible gateways return the legacy completion field.
                answer = choice.optString("text", "").trim();
            }
            if (answer.length() == 0) {
                String finish = choice.optString("finish_reason", "");
                throw new IOException("Модель вернула пустой текст ответа"
                        + (finish.length() > 0 ? " (finish_reason: " + finish + ")" : "")
                        + ". Проверьте, поддерживает ли модель Chat Completions.");
            }
            return answer;
        } finally {
            if (con != null) con.disconnect();
        }
    }


    private static String chatWithoutReasoningHint(Context c, JSONArray messages) throws Exception {
        String base = Prefs.baseUrl(c).trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String model = Prefs.model(c).trim();
        String url = base.endsWith("/chat/completions") ? base : base + "/chat/completions";
        JSONObject body = new JSONObject();
        body.put("model", model);
        body.put("messages", messages);
        body.put("stream", false);
        byte[] payload = body.toString().getBytes("UTF-8");
        String key = Prefs.apiKey(c).trim();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(20000);
            con.setReadTimeout(150000);
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setUseCaches(false);
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            con.setRequestProperty("Accept", "application/json");
            con.setRequestProperty("User-Agent", "FreeFall-Android");
            con.setRequestProperty("Authorization", "Bearer " + key);
            con.setFixedLengthStreamingMode(payload.length);
            OutputStream os = con.getOutputStream();
            try { os.write(payload); os.flush(); } finally { os.close(); }
            int code = con.getResponseCode();
            InputStream is = code >= 400 ? con.getErrorStream() : con.getInputStream();
            String resp = is == null ? "" : read(is);
            if (code >= 400) {
                String detail = errorText(resp);
                throw new HttpError(code, "HTTP " + code + ": " + Ui.cut(detail, 350));
            }
            JSONObject result = new JSONObject(resp);
            JSONObject usage = result.optJSONObject("usage");
            if (usage != null) Balance.addUsage(c, usage.optLong("prompt_tokens", 0), usage.optLong("completion_tokens", 0));
            JSONArray choices = result.optJSONArray("choices");
            if (choices == null || choices.length() == 0) throw new IOException("API не вернул choices.");
            JSONObject choice = choices.optJSONObject(0);
            JSONObject msg = choice == null ? null : choice.optJSONObject("message");
            String answer = msg == null ? "" : readContent(msg.opt("content"));
            if (answer.length() == 0 && msg != null) answer = msg.optString("refusal", "").trim();
            if (answer.length() == 0 && choice != null) answer = choice.optString("text", "").trim();
            if (answer.length() == 0) throw new IOException("Модель вернула пустой ответ.");
            return answer;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** Retry Responses API without the optional reasoning hint for gateways that reject it. */
    private static String responsesWithoutReasoningHint(Context c, JSONArray messages) throws Exception {
        String base = Prefs.baseUrl(c).trim();
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String url = base.endsWith("/responses") ? base : base + "/responses";
        JSONObject body = new JSONObject();
        body.put("model", Prefs.model(c).trim());
        body.put("input", toResponsesInput(messages));
        byte[] payload = body.toString().getBytes("UTF-8");
        String key = Prefs.apiKey(c).trim();
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(20000);
            con.setReadTimeout(150000);
            con.setRequestMethod("POST");
            con.setDoOutput(true);
            con.setUseCaches(false);
            con.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            con.setRequestProperty("Accept", "application/json");
            con.setRequestProperty("User-Agent", "FreeFall-Android");
            con.setRequestProperty("Authorization", "Bearer " + key);
            con.setFixedLengthStreamingMode(payload.length);
            OutputStream os = con.getOutputStream();
            try { os.write(payload); os.flush(); } finally { os.close(); }
            int code = con.getResponseCode();
            InputStream is = code >= 400 ? con.getErrorStream() : con.getInputStream();
            String resp = is == null ? "" : read(is);
            if (code >= 400) {
                String detail = errorText(resp);
                throw new HttpError(code, "HTTP " + code + ": " + Ui.cut(detail, 350));
            }
            JSONObject result = new JSONObject(resp);
            JSONObject usage = result.optJSONObject("usage");
            if (usage != null) Balance.addUsage(c, usage.optLong("input_tokens", 0), usage.optLong("output_tokens", 0));
            String answer = responsesText(result);
            if (answer.length() == 0) throw new IOException("Responses API вернул пустой текст.");
            return answer;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    /** Convert the app's Chat Completions message format to Responses API input items. */
    private static JSONArray toResponsesInput(JSONArray messages) throws JSONException {
        JSONArray input = new JSONArray();
        for (int i = 0; i < messages.length(); i++) {
            JSONObject source = messages.optJSONObject(i);
            if (source == null) continue;
            JSONObject item = new JSONObject();
            String role = source.optString("role", "user");
            item.put("role", role);
            Object content = source.opt("content");
            if (content instanceof JSONArray) {
                JSONArray parts = (JSONArray) content;
                JSONArray converted = new JSONArray();
                for (int j = 0; j < parts.length(); j++) {
                    JSONObject part = parts.optJSONObject(j);
                    if (part == null) continue;
                    String type = part.optString("type", "");
                    if ("text".equals(type) || "input_text".equals(type)) {
                        converted.put(new JSONObject().put("type", "input_text")
                                .put("text", part.optString("text", "")));
                    } else if ("image_url".equals(type) || "input_image".equals(type)) {
                        Object imageValue = part.opt("image_url");
                        String imageUrl = "";
                        if (imageValue instanceof JSONObject) imageUrl = ((JSONObject) imageValue).optString("url", "");
                        else if (imageValue instanceof String) imageUrl = (String) imageValue;
                        if (imageUrl.length() > 0) {
                            converted.put(new JSONObject().put("type", "input_image").put("image_url", imageUrl));
                        }
                    }
                }
                item.put("content", converted);
            } else if (content != null && content != JSONObject.NULL) {
                item.put("content", content.toString());
            } else {
                item.put("content", "");
            }
            input.put(item);
        }
        return input;
    }

    /** Read output_text blocks returned by the Responses API. */
    private static String responsesText(JSONObject result) {
        String direct = result.optString("output_text", "").trim();
        if (direct.length() > 0) return direct;
        JSONArray output = result.optJSONArray("output");
        if (output == null) return "";
        StringBuilder answer = new StringBuilder();
        for (int i = 0; i < output.length(); i++) {
            JSONObject item = output.optJSONObject(i);
            if (item == null) continue;
            JSONArray content = item.optJSONArray("content");
            if (content == null) continue;
            for (int j = 0; j < content.length(); j++) {
                JSONObject part = content.optJSONObject(j);
                if (part == null) continue;
                String type = part.optString("type", "");
                if ("output_text".equals(type) || "text".equals(type) || "refusal".equals(type)) {
                    String value = part.optString("text", "").trim();
                    if (value.length() > 0) {
                        if (answer.length() > 0) answer.append("\n");
                        answer.append(value);
                    }
                }
            }
        }
        return answer.toString().trim();
    }

    private static String readContent(Object content) {
        if (content == null || content == JSONObject.NULL) return "";
        if (content instanceof String) return ((String) content).trim();
        if (content instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray parts = (JSONArray) content;
            for (int i = 0; i < parts.length(); i++) {
                Object item = parts.opt(i);
                if (item instanceof JSONObject) {
                    JSONObject part = (JSONObject) item;
                    String type = part.optString("type", "");
                    if (type.length() == 0 || type.contains("text")) {
                        String value = part.optString("text", "");
                        if (value.length() == 0) value = part.optString("content", "");
                        if (value.length() > 0) {
                            if (sb.length() > 0) sb.append("\n");
                            sb.append(value);
                        }
                    }
                } else if (item instanceof String) {
                    if (sb.length() > 0) sb.append("\n");
                    sb.append((String) item);
                }
            }
            return sb.toString().trim();
        }
        if (content instanceof JSONObject) {
            JSONObject obj = (JSONObject) content;
            return obj.optString("text", obj.optString("content", "")).trim();
        }
        return content.toString().trim();
    }

    private static boolean looksLikeHtml(String value) {
        String s = value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
        return s.startsWith("<!doctype html") || s.startsWith("<html") || s.startsWith("<head")
                || s.startsWith("<body") || s.contains("<html>");
    }

    public static class HttpError extends IOException {
        public final int code;
        HttpError(int code, String msg) {
            super(msg);
            this.code = code;
        }
    }

    static String errorText(String resp) {
        if (resp == null || resp.trim().length() == 0) return "";
        try {
            JSONObject j = new JSONObject(resp);
            Object e = j.opt("error");
            if (e instanceof JSONObject) {
                JSONObject error = (JSONObject) e;
                String message = error.optString("message", "").trim();
                if (message.length() > 0) return message;
                String type = error.optString("type", "").trim();
                if (type.length() > 0) return type;
            }
            if (e != null && e != JSONObject.NULL) return e.toString();
            String message = j.optString("message", "").trim();
            if (message.length() > 0) return message;
        } catch (Exception ignored) {
        }
        if (looksLikeHtml(resp)) return "Сервер вернул HTML-страницу вместо JSON API.";
        return Ui.cut(resp.trim(), 350);
    }

    static String read(InputStream is) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        } finally {
            is.close();
        }
        return bo.toString("UTF-8");
    }
}
