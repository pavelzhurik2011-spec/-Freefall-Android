package com.freefall.agent;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Privacy-preserving action feedback memory.
 * Stores only aggregate success/failure counts by app package and action type:
 * never task text, screenshots, coordinates, typed text, or account data.
 */
public final class ExperienceMemory {
    private static final String PREFS = "experience_memory";
    private static final String KEY = "stats";
    private static final int MAX_ITEMS = 100;

    private ExperienceMemory() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static synchronized void record(Context c, String pkg, String action, boolean success) {
        if (c == null || pkg == null || pkg.length() == 0 || action == null || action.length() == 0) return;
        String kind = action.trim().toLowerCase(java.util.Locale.ROOT);
        if (!kind.matches("tap|click|long_press|hold|type|set_value|swipe|scroll|open_app|back|home|recents|notifications|wait")) return;
        JSONArray old;
        try { old = new JSONArray(prefs(c).getString(KEY, "[]")); }
        catch (Exception e) { old = new JSONArray(); }
        JSONArray out = new JSONArray();
        JSONObject match = null;
        for (int i = 0; i < old.length(); i++) {
            JSONObject item = old.optJSONObject(i);
            if (item == null) continue;
            if (pkg.equals(item.optString("pkg")) && kind.equals(item.optString("action"))) match = item;
            else out.put(item);
        }
        try {
            if (match == null) match = new JSONObject().put("pkg", pkg).put("action", kind).put("ok", 0).put("fail", 0);
            String count = success ? "ok" : "fail";
            match.put(count, match.optInt(count, 0) + 1);
            match.put("updated", System.currentTimeMillis());
            out.put(match);
            while (out.length() > MAX_ITEMS) out.remove(0);
            prefs(c).edit().putString(KEY, out.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static synchronized String hints(Context c, String pkg) {
        if (c == null || pkg == null || pkg.length() == 0) return "";
        JSONArray all;
        try { all = new JSONArray(prefs(c).getString(KEY, "[]")); }
        catch (Exception e) { return ""; }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < all.length(); i++) {
            JSONObject item = all.optJSONObject(i);
            if (item == null || !pkg.equals(item.optString("pkg"))) continue;
            int ok = item.optInt("ok", 0), fail = item.optInt("fail", 0);
            if (ok + fail < 2) continue;
            if (out.length() > 0) out.append("\n");
            out.append("- ").append(item.optString("action")).append(": успешно ")
                    .append(ok).append(", неудачно ").append(fail).append(" раз(а).");
            if (fail > ok) out.append(" Не повторяй этот способ вслепую; сначала проверь причину.");
            else if (ok > fail) out.append(" Этот тип действия раньше срабатывал чаще, но сверяйся с текущим экраном.");
        }
        return out.toString();
    }
}
