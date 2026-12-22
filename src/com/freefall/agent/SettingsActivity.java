package com.freefall.agent;

import android.app.Activity;
import android.content.ClipboardManager;
import android.text.method.HideReturnsTransformationMethod;
import android.text.method.PasswordTransformationMethod;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

public class SettingsActivity extends Activity {
    Spinner provider;
    EditText baseUrl, apiKey, model, maxSteps, userTips;
    Switch shot, tts, routes, voiceAnswer;
    Spinner wakeSens;
    TextView clearRoutes;
    TextView note, testResult;
    boolean initializing = true;
    boolean apiKeyVisible = false;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Ui.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(40));
        sv.addView(root);

        root.addView(Ui.bold(this, "Настройки", 22, Ui.TEXT));
        TextView intro = Ui.text(this, "FreeFall поддерживает ИИ-сервисы с API, совместимым с OpenAI. Выберите сервис, укажите ключ API и модель с поддержкой изображений.", 13, Ui.SUB);
        intro.setPadding(0, dp(6), 0, dp(14));
        root.addView(intro);

        root.addView(label("ИИ-платформа"));
        provider = new Spinner(this);
        String[] names = new String[Prefs.PROVIDERS.length];
        for (int i = 0; i < names.length; i++) names[i] = Prefs.PROVIDERS[i][0];
        ArrayAdapter<String> ad = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, names) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) super.getView(position, convertView, parent);
                t.setTextColor(Ui.TEXT);
                t.setTextSize(15);
                return t;
            }
        };
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        provider.setAdapter(ad);
        provider.setBackground(Ui.round(Ui.CARD2, dp(12)));
        provider.setPadding(dp(6), dp(6), dp(6), dp(6));
        root.addView(provider, new LinearLayout.LayoutParams(-1, dp(48)));

        note = Ui.text(this, "", 12, Ui.AMBER);
        note.setPadding(dp(2), dp(6), 0, dp(4));
        root.addView(note);

        root.addView(label("Адрес API (Base URL)"));
        baseUrl = field("https://…/v1", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(baseUrl);

        root.addView(label("Ключ API"));
        LinearLayout keyRow = new LinearLayout(this);
        keyRow.setOrientation(LinearLayout.HORIZONTAL);
        keyRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        apiKey = field("Вставьте ключ выбранного сервиса", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        apiKey.setTransformationMethod(PasswordTransformationMethod.getInstance());
        apiKey.setLongClickable(true);
        keyRow.addView(apiKey, new LinearLayout.LayoutParams(0, dp(52), 1f));
        final TextView showKey = Ui.button(this, "Показать", Ui.CARD2, Ui.TEXT);
        showKey.setTextSize(12);
        showKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int cursor = apiKey.getSelectionStart();
                apiKeyVisible = !apiKeyVisible;
                apiKey.setTransformationMethod(apiKeyVisible
                        ? HideReturnsTransformationMethod.getInstance()
                        : PasswordTransformationMethod.getInstance());
                apiKey.setSelection(Math.max(0, Math.min(cursor, apiKey.length())));
                showKey.setText(apiKeyVisible ? "Скрыть" : "Показать");
            }
        });
        LinearLayout.LayoutParams showLp = new LinearLayout.LayoutParams(-2, dp(48));
        showLp.leftMargin = dp(6);
        keyRow.addView(showKey, showLp);
        TextView pasteKey = Ui.button(this, "Вставить", Ui.CARD2, Ui.TEXT);
        pasteKey.setTextSize(12);
        pasteKey.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip().getItemCount() == 0) {
                        Toast.makeText(SettingsActivity.this, "Буфер обмена пуст", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    CharSequence pasted = cm.getPrimaryClip().getItemAt(0).coerceToText(SettingsActivity.this);
                    if (pasted == null || pasted.length() == 0) {
                        Toast.makeText(SettingsActivity.this, "В буфере нет текста", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    apiKey.setText(pasted);
                    apiKey.setSelection(apiKey.length());
                    Toast.makeText(SettingsActivity.this, "Ключ вставлен", Toast.LENGTH_SHORT).show();
                } catch (Exception e) {
                    Toast.makeText(SettingsActivity.this, "Не удалось прочитать буфер обмена", Toast.LENGTH_SHORT).show();
                }
            }
        });
        LinearLayout.LayoutParams pasteLp = new LinearLayout.LayoutParams(-2, dp(48));
        pasteLp.leftMargin = dp(6);
        keyRow.addView(pasteKey, pasteLp);
        root.addView(keyRow);

        root.addView(label("Название модели"));
        model = field("Например: gemini-2.5-flash", InputType.TYPE_CLASS_TEXT);
        root.addView(model);

        shot = toggle("Отправлять снимки экрана ИИ (точнее, но может быть дороже)");
        root.addView(shot);
        tts = toggle("Озвучивать ответы ИИ");
        root.addView(tts);
        voiceAnswer = toggle("Отвечать голосом на вопросы ИИ");
        root.addView(voiceAnswer);
        root.addView(label("Чувствительность голосового распознавания"));
        wakeSens = new Spinner(this);
        ArrayAdapter<String> wa = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item,
                new String[]{"Низкая (меньше ложных срабатываний)", "Обычная", "Высокая (может срабатывать ошибочно)"}) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView t = (TextView) super.getView(position, convertView, parent);
                t.setTextColor(Ui.TEXT);
                t.setTextSize(15);
                return t;
            }
        };
        wa.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        wakeSens.setAdapter(wa);
        wakeSens.setBackground(Ui.round(Ui.CARD2, dp(12)));
        root.addView(wakeSens, new LinearLayout.LayoutParams(-1, dp(48)));
        routes = toggle("Запоминать успешные маршруты действий");
        root.addView(routes);
        clearRoutes = Ui.text(this, "", 13, Ui.ACCENT);
        clearRoutes.setPadding(dp(2), dp(10), 0, 0);
        clearRoutes.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Routes.clear(SettingsActivity.this);
                updateRoutesText();
            }
        });
        root.addView(clearRoutes);

        root.addView(label("Максимум шагов на задачу"));
        maxSteps = field("30", InputType.TYPE_CLASS_NUMBER);
        root.addView(maxSteps);

        root.addView(label("Дополнительные инструкции для ИИ (необязательно)"));
        userTips = field("Например: где находится нужный раздел в приложении", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        userTips.setSingleLine(false);
        userTips.setMinLines(3);
        userTips.setMaxLines(8);
        userTips.setGravity(android.view.Gravity.TOP);
        root.addView(userTips);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(20), 0, 0);
        TextView save = Ui.button(this, "Сохранить", Ui.ACCENT, 0xFFFFFFFF);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
                finish();
            }
        });
        row.addView(save);
        TextView test = Ui.button(this, "Проверить соединение", Ui.CARD2, Ui.TEXT);
        test.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
                testConnection();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(10);
        row.addView(test, lp);
        root.addView(row);

        testResult = Ui.text(this, "", 13, Ui.SUB);
        testResult.setPadding(0, dp(12), 0, 0);
        testResult.setTextIsSelectable(true);
        root.addView(testResult);

        TextView privacy = Ui.text(this,
                "Важно: во время выполнения задачи снимок экрана и видимый на нём текст отправляются выбранной ИИ-платформе. Ключ API хранится только на этом телефоне."
              + " Если адрес API изменится, проверь его в официальной документации сервиса.", 12, Ui.SUB);
        privacy.setPadding(0, dp(24), 0, 0);
        root.addView(privacy);

        setContentView(sv);
        load();
    }

    int dp(float v) {
        return Ui.dp(this, v);
    }

    TextView label(String s) {
        TextView t = Ui.text(this, s, 13, Ui.SUB);
        t.setPadding(dp(2), dp(14), 0, dp(6));
        return t;
    }

    EditText field(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xFF5D626C);
        e.setTextColor(Ui.TEXT);
        e.setTextSize(15);
        e.setSingleLine(true);
        e.setInputType(type);
        e.setBackground(Ui.round(Ui.CARD2, dp(12)));
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        return e;
    }

    Switch toggle(String s) {
        Switch sw = new Switch(this);
        sw.setText(s);
        sw.setTextColor(Ui.TEXT);
        sw.setTextSize(14);
        sw.setPadding(dp(2), dp(16), dp(2), 0);
        return sw;
    }

    void load() {
        int p = Math.max(0, Math.min(Prefs.PROVIDERS.length - 1, Prefs.provider(this)));
        provider.setSelection(p, false);
        note.setText(Prefs.PROVIDERS[p][2]);
        baseUrl.setText(Prefs.baseUrl(this));
        apiKey.setText(Prefs.apiKey(this));
        model.setText(Prefs.model(this));
        shot.setChecked(Prefs.sendShot(this));
        tts.setChecked(Prefs.tts(this));
        routes.setChecked(Routes.enabled(this));
        voiceAnswer.setChecked(Prefs.voiceAnswer(this));
        wakeSens.setSelection(Prefs.wakeSensitivity(this));
        userTips.setText(Prefs.userTips(this));
        updateRoutesText();
        maxSteps.setText(String.valueOf(Prefs.maxSteps(this)));
        provider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                note.setText(Prefs.PROVIDERS[pos][2]);
                if (initializing) {
                    initializing = false;
                    return;
                }
                String url = Prefs.PROVIDERS[pos][1];
                if (url.length() > 0) baseUrl.setText(url);
                model.setText(Prefs.defaultModel(pos));
                shot.setChecked(true);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
    }

    void updateRoutesText() {
        int n = Routes.count(this);
        clearRoutes.setText(n == 0 ? "Сохранённых маршрутов пока нет" : "Удалить сохранённые маршруты: " + n + " (если интерфейс изменился или маршруты работают неправильно)");
        clearRoutes.setTextColor(n == 0 ? Ui.SUB : Ui.ACCENT);
    }

    void save() {
        Routes.setEnabled(this, routes.isChecked());
        Prefs.setVoiceAnswer(this, voiceAnswer.isChecked());
        if (Prefs.wakeSensitivity(this) != wakeSens.getSelectedItemPosition()) {
            Prefs.setWakeSensitivity(this, wakeSens.getSelectedItemPosition());
            if (WakeService.isRunning()) { // reload with the new sensitivity
                WakeService.stop(this);
                WakeService.start(this);
            }
        }
        Prefs.setUserTips(this, userTips.getText().toString());
        int steps = 30;
        try {
            steps = Integer.parseInt(maxSteps.getText().toString().trim());
        } catch (Exception ignored) {
        }
        Prefs.save(this, provider.getSelectedItemPosition(), baseUrl.getText().toString(),
                apiKey.getText().toString(), model.getText().toString(), shot.isChecked(), tts.isChecked(), steps);
    }

    void testConnection() {
        if (!Prefs.configured(this)) {
            testResult.setTextColor(Ui.AMBER);
            testResult.setText("Сначала укажите адрес API и название модели.");
            return;
        }
        testResult.setTextColor(Ui.SUB);
        testResult.setText("Подключение…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String msg;
                int color;
                try {
                    JSONArray m = new JSONArray();
                    m.put(new JSONObject().put("role", "user").put("content", "Это проверка соединения. Ответь только: OK"));
                    String r = LlmClient.chat(SettingsActivity.this, m);
                    msg = "✓ Подключение успешно. Ответ ИИ:" + Ui.cut(r, 120);
                    color = Ui.GREEN;
                    try {
                        String bal = Balance.fetch(SettingsActivity.this);
                        if (bal != null) msg += "\nБаланс API: " + bal;
                    } catch (Exception be) {
                        msg += "\n" + be.getMessage();
                    }
                } catch (Exception e) {
                    msg = "✗ Ошибка подключения: " + e.getMessage();
                    color = Ui.RED;
                }
                final String fm = msg;
                final int fc = color;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        testResult.setTextColor(fc);
                        testResult.setText(fm);
                    }
                });
            }
        }).start();
    }
}
