package com.freefall.agent;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/** API balance for platforms that expose it, plus local token usage for everyone. */
public class Balance {
    static volatile String cached;      // e.g. "Баланс ¥18.52"
    static volatile long cachedAt;

    /** Returns null when the platform has no balance API. Blocking: call off the main thread. */
    public static String fetch(Context c) throws Exception {
        String base = Prefs.baseUrl(c).toLowerCase(Locale.ROOT);
        String key = Prefs.apiKey(c).trim();
        if (key.length() == 0) return null;
        String out = null;
        if (base.contains("api.deepseek.com")) {
            JSONObject j = get("https://api.deepseek.com/user/balance", key);
            JSONArray arr = j.optJSONArray("balance_infos");
            if (arr != null && arr.length() > 0) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject b = arr.getJSONObject(i);
                    if (sb.length() > 0) sb.append(" / ");
                    sb.append(sym(b.optString("currency"))).append(b.optString("total_balance", "?"));
                }
                out = sb.toString();
            }
            if (!j.optBoolean("is_available", true)) out = (out == null ? "" : out + " ") + "(недостаточно средств)";
        } else if (base.contains("moonshot.cn") || base.contains("moonshot.ai")) {
            String host = base.contains("moonshot.cn") ? "https://api.moonshot.cn" : "https://api.moonshot.ai";
            JSONObject d = get(host + "/v1/users/me/balance", key).optJSONObject("data");
            if (d != null) out = (base.contains("moonshot.cn") ? "¥" : "$") + money(d.optDouble("available_balance"));
        } else if (base.contains("openrouter.ai")) {
            JSONObject d = get("https://openrouter.ai/api/v1/credits", key).optJSONObject("data");
            if (d != null) out = "$" + money(d.optDouble("total_credits") - d.optDouble("total_usage"));
        }
        if (out != null) {
            cached = "Баланс " + out;
            cachedAt = System.currentTimeMillis();
        }
        return out;
    }

    public static boolean supported(Context c) {
        String b = Prefs.baseUrl(c).toLowerCase(Locale.ROOT);
        return b.contains("api.deepseek.com") || b.contains("moonshot.") || b.contains("openrouter.ai");
    }

    static String sym(String cur) {
        if ("CNY".equals(cur)) return "¥";
        if ("USD".equals(cur)) return "$";
        return cur + " ";
    }

    static String money(double v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    static JSONObject get(String url, String key) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setConnectTimeout(15000);
        con.setReadTimeout(20000);
        con.setRequestProperty("Authorization", "Bearer " + key);
        con.setRequestProperty("Accept", "application/json");
        int code = con.getResponseCode();
        InputStream is = code >= 400 ? con.getErrorStream() : con.getInputStream();
        String body = is == null ? "" : LlmClient.read(is);
        con.disconnect();
        if (code >= 400) throw new IOException("Не удалось проверить баланс, HTTP " + code + ": " + Ui.cut(LlmClient.errorText(body), 120));
        return new JSONObject(body);
    }

    // ---------- local token usage ----------

    static long taskIn, taskOut;

    public static synchronized void addUsage(Context c, long in, long out) {
        taskIn += in;
        taskOut += out;
        android.content.SharedPreferences p = c.getSharedPreferences("cfg", 0);
        p.edit().putLong("usedIn", p.getLong("usedIn", 0) + in)
                .putLong("usedOut", p.getLong("usedOut", 0) + out).apply();
    }

    public static synchronized void resetTask() {
        taskIn = 0;
        taskOut = 0;
    }

    public static synchronized String taskSummary() {
        if (taskIn + taskOut == 0) return "";
        return "Ввод " + k(taskIn) + " + вывод " + k(taskOut) + " токенов";
    }

    public static String totalSummary(Context c) {
        android.content.SharedPreferences p = c.getSharedPreferences("cfg", 0);
        long in = p.getLong("usedIn", 0), out = p.getLong("usedOut", 0);
        if (in + out == 0) return "Пока нет данных об использовании";
        return "Всего использовано " + k(in + out) + " токенов";
    }

    public static void resetTotal(Context c) {
        c.getSharedPreferences("cfg", 0).edit().remove("usedIn").remove("usedOut").apply();
    }

    static String k(long n) {
        if (n < 1000) return String.valueOf(n);
        if (n < 1000000) return String.format(Locale.ROOT, "%.1fk", n / 1000.0);
        return String.format(Locale.ROOT, "%.2fM", n / 1000000.0);
    }
}
