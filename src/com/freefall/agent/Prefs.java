package com.freefall.agent;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;

public class Prefs {
    /** name, base URL, note */
    public static final String[][] PROVIDERS = {
            {"Свой / локальная модель", "", "Любой сервис с совместимым API OpenAI, например Ollama в локальной сети."},
            {"OpenAI", "https://api.openai.com/v1", "Укажите модель OpenAI с поддержкой изображений."},
            {"Anthropic Claude", "https://api.anthropic.com/v1", "Укажите идентификатор модели Claude и совместимый API-адрес."},
            {"Google Gemini (есть бесплатный лимит)", "https://generativelanguage.googleapis.com/v1beta/openai", "Бесплатный тариф Gemini API доступен при соблюдении лимитов аккаунта. Нужен ключ Google AI Studio; безлимитной бесплатной работы нет."},
            {"QwenCloud · Qwen4-Max (зрение + рассуждение)", "https://ap-southeast-1.maas.qwencloudapi.com/compatible-mode/v1", "Регион API-ключа должен быть Singapore. Модель qwen4-max понимает изображения и поддерживает сложные рассуждения. Бесплатная квота доступна только подходящим аккаунтам; после её исчерпания возможна оплата — не включайте платный режим."},
            {"Doubao · Volcano Engine", "https://ark.cn-beijing.volces.com/api/v3", "Укажите ID модели или точки доступа с поддержкой изображений."},
            {"Zhipu GLM", "https://open.bigmodel.cn/api/paas/v4", "Выберите модель GLM с поддержкой изображений."},
            {"Kimi", "https://api.moonshot.cn/v1", "Выберите модель Kimi с поддержкой изображений. При необходимости отключите отправку снимков экрана."},
            {"DeepSeek", "https://api.deepseek.com/v1", "Укажите модель DeepSeek с поддержкой изображений. Если она не принимает изображения, отключите отправку снимков экрана."},
            {"OpenRouter", "https://openrouter.ai/api/v1", "Укажите имя модели в формате провайдер/модель."},
            {"ChatGPT (Codex через Termux)", "http://127.0.0.1:8765", "Использует ваш вход ChatGPT через Codex CLI в Termux. Сначала запустите локальный мост командой из файла termux-bridge/README-RU.md. API Key не нужен."},
    };

    /** Default model to fill in when the provider is picked (empty = user fills it). */
    public static String defaultModel(int provider) {
        if (PROVIDERS[provider][0].startsWith("Google Gemini")) return "gemini-2.5-flash";
        if (PROVIDERS[provider][0].startsWith("QwenCloud")) return "qwen4-max";
        if (PROVIDERS[provider][0].startsWith("ChatGPT")) return "default";
        return "";
    }

    static SharedPreferences p(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    public static int provider(Context c) { return p(c).getInt("provider", 3); }
    public static String baseUrl(Context c) { return p(c).getString("baseUrl", "https://generativelanguage.googleapis.com/v1beta/openai"); }
    public static String apiKey(Context c) { return p(c).getString("apiKey", ""); }
    public static String model(Context c) { return p(c).getString("model", "gemini-2.5-flash"); }
    public static boolean sendShot(Context c) { return p(c).getBoolean("shot", true); }
    public static boolean tts(Context c) { return p(c).getBoolean("tts", false); }
    public static int maxSteps(Context c) { return p(c).getInt("maxSteps", 30); }
    public static boolean wakeEnabled(Context c) { return p(c).getBoolean("wake", false); }
    public static void setWakeEnabled(Context c, boolean on) { p(c).edit().putBoolean("wake", on).apply(); }
    /** 0 strict, 1 normal, 2 easy */
    public static int wakeSensitivity(Context c) { return p(c).getInt("wakeSens", 1); }
    public static void setWakeSensitivity(Context c, int v) { p(c).edit().putInt("wakeSens", Math.max(0, Math.min(2, v))).apply(); }
    public static boolean voiceAnswer(Context c) { return p(c).getBoolean("voiceAnswer", true); }
    public static void setVoiceAnswer(Context c, boolean on) { p(c).edit().putBoolean("voiceAnswer", on).apply(); }
    public static String userTips(Context c) { return p(c).getString("userTips", "").trim(); }
    public static void setUserTips(Context c, String t) { p(c).edit().putString("userTips", t.trim()).apply(); }

    public static void save(Context c, int provider, String baseUrl, String apiKey, String model,
                            boolean shot, boolean tts, int maxSteps) {
        p(c).edit()
                .putInt("provider", provider)
                .putString("baseUrl", baseUrl.trim())
                .putString("apiKey", apiKey.trim())
                .putString("model", model.trim())
                .putBoolean("shot", shot)
                .putBoolean("tts", tts)
                .putInt("maxSteps", Math.max(3, Math.min(100, maxSteps)))
                .apply();
    }

    public static boolean configured(Context c) {
        return baseUrl(c).trim().length() > 0 && model(c).trim().length() > 0;
    }

    public static boolean accessibilityOn(Context c) {
        String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(c.getPackageName() + "/");
    }
}
