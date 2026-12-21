package com.freefall.agent;

import android.app.Activity;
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

        root.addView(Ui.bold(this, "设置", 22, Ui.TEXT));
        TextView intro = Ui.text(this, "Freefall 支持所有兼容 OpenAI 接口的 AI。先选一家平台，再填 API Key 和模型名。模型需要能看图片（视觉/多模态），否则请关闭“发送截图”。", 13, Ui.SUB);
        intro.setPadding(0, dp(6), 0, dp(14));
        root.addView(intro);

        root.addView(label("AI 平台"));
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

        root.addView(label("接口地址 Base URL"));
        baseUrl = field("https://…/v1", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(baseUrl);

        root.addView(label("API Key"));
        apiKey = field("sk-…（本地模型可留空）", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(apiKey);

        root.addView(label("模型名"));
        model = field("在平台文档里找一个支持图片输入的模型名", InputType.TYPE_CLASS_TEXT);
        root.addView(model);

        shot = toggle("发送截图给 AI（更准确，费用更高）");
        root.addView(shot);
        tts = toggle("语音播报 AI 的回复（开启语音唤醒时会自动播报）");
        root.addView(tts);
        voiceAnswer = toggle("AI 提问时可以直接用语音回答（需要开启语音唤醒）");
        root.addView(voiceAnswer);
        root.addView(label("唤醒词「" + SpeechCore.WAKE_WORD + "」的灵敏度"));
        wakeSens = new Spinner(this);
        ArrayAdapter<String> wa = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item,
                new String[]{"严格（不容易误唤醒）", "标准", "灵敏（喊一声就醒，可能偶尔误唤醒）"}) {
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
        routes = toggle("记住成功的操作路线（同样的任务第二次会快很多、几乎不花 API 费用）");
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

        root.addView(label("每个任务最多执行步数（购物这类复杂任务建议 40～50）"));
        maxSteps = field("30", InputType.TYPE_CLASS_NUMBER);
        root.addView(maxSteps);

        root.addView(label("给 AI 的补充经验（可选，每次都会告诉 AI）"));
        userTips = field("例如：我的淘宝购物车在「我的淘宝」里；给奶奶发消息用微信", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        userTips.setSingleLine(false);
        userTips.setMinLines(3);
        userTips.setMaxLines(8);
        userTips.setGravity(android.view.Gravity.TOP);
        root.addView(userTips);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(20), 0, 0);
        TextView save = Ui.button(this, "保存", Ui.ACCENT, 0xFFFFFFFF);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
                finish();
            }
        });
        row.addView(save);
        TextView test = Ui.button(this, "测试连接", Ui.CARD2, Ui.TEXT);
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
                "说明：任务执行时，当前屏幕截图和屏幕上的文字会发送给你选择的 AI 平台。API Key 只保存在这台手机上。"
              + "预设的接口地址如果有变化，以平台官方文档为准。", 12, Ui.SUB);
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
        clearRoutes.setText(n == 0 ? "还没有记住的路线" : "清除已记住的 " + n + " 条路线（界面改版或路线出错时用）");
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
            testResult.setText("请先填写接口地址和模型名。");
            return;
        }
        testResult.setTextColor(Ui.SUB);
        testResult.setText("连接中…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                String msg;
                int color;
                try {
                    JSONArray m = new JSONArray();
                    m.put(new JSONObject().put("role", "user").put("content", "这是连接测试，请只回复：OK"));
                    String r = LlmClient.chat(SettingsActivity.this, m);
                    msg = "✓ 连接成功，AI 回复：" + Ui.cut(r, 120);
                    color = Ui.GREEN;
                    try {
                        String bal = Balance.fetch(SettingsActivity.this);
                        if (bal != null) msg += "\nAPI 余额：" + bal;
                    } catch (Exception be) {
                        msg += "\n" + be.getMessage();
                    }
                } catch (Exception e) {
                    msg = "✗ 连接失败：" + e.getMessage();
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
