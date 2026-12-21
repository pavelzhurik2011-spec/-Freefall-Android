package com.freefall.agent;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** Remembered action sequences ("routes") for tasks that finished successfully. */
public class Routes {
    static final int MAX_ROUTES = 50;

    static SharedPreferences p(Context c) {
        return c.getSharedPreferences("routes", Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return c.getSharedPreferences("cfg", 0).getBoolean("routes", true);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences("cfg", 0).edit().putBoolean("routes", on).apply();
    }

    /** Same task text (ignoring spaces and punctuation) → same key. */
    public static String key(String task) {
        StringBuilder sb = new StringBuilder();
        for (char ch : task.trim().toLowerCase(java.util.Locale.ROOT).toCharArray()) {
            if (Character.isLetterOrDigit(ch)) sb.append(ch);
        }
        return sb.toString();
    }

    static JSONArray all(Context c) {
        try {
            return new JSONArray(p(c).getString("list", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    public static int count(Context c) {
        return all(c).length();
    }

    public static JSONArray get(Context c, String task) {
        String k = key(task);
        if (k.length() == 0) return null;
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && k.equals(o.optString("key"))) return o.optJSONArray("steps");
        }
        return null;
    }

    public static void put(Context c, String task, JSONArray steps) {
        String k = key(task);
        if (k.length() == 0 || steps == null || steps.length() == 0) return;
        JSONArray a = all(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !k.equals(o.optString("key"))) out.put(o);
        }
        try {
            out.put(new JSONObject().put("key", k).put("task", task).put("t", System.currentTimeMillis()).put("steps", steps));
        } catch (Exception ignored) {
        }
        while (out.length() > MAX_ROUTES) out.remove(0);
        p(c).edit().putString("list", out.toString()).apply();
    }

    public static void remove(Context c, String task) {
        String k = key(task);
        JSONArray a = all(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && !k.equals(o.optString("key"))) out.put(o);
        }
        p(c).edit().putString("list", out.toString()).apply();
    }

    public static void clear(Context c) {
        p(c).edit().remove("list").apply();
    }
}
