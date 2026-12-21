package com.freefall.agent;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A small "speak now" sheet over whatever app is open. Used by the quick-settings tile and the home-screen shortcut. */
public class ListenActivity extends Activity {
    TextView status, mic;
    boolean listening, done;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        KeepAlive.installCrashLogger(this);
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setGravity(Gravity.BOTTOM);
        outer.setBackgroundColor(0x66000000);
        outer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(Ui.round(Ui.CARD, Ui.dp(this, 28)));
        card.setPadding(Ui.dp(this, 24), Ui.dp(this, 28), Ui.dp(this, 24), Ui.dp(this, 36));
        card.setClickable(true);

        mic = Ui.text(this, "🎤", 54, 0xFFFFFFFF);
        mic.setGravity(Gravity.CENTER);
        mic.setBackground(Ui.round(Ui.ACCENT, Ui.dp(this, 70)));
        card.addView(mic, new LinearLayout.LayoutParams(Ui.dp(this, 140), Ui.dp(this, 140)));
        mic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!listening) start();
            }
        });

        status = Ui.text(this, "", 22, Ui.TEXT);
        status.setTypeface(Typeface.DEFAULT_BOLD);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, Ui.dp(this, 20), 0, 0);
        card.addView(status, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.leftMargin = clp.rightMargin = Ui.dp(this, 10);
        clp.bottomMargin = Ui.dp(this, 10);
        outer.addView(card, clp);
        setContentView(outer);
        start();
    }

    void set(final String s) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                status.setText(s);
            }
        });
    }

    void start() {
        if (!Voice.hasMicPermission(this)) {
            set("需要麦克风权限");
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 5);
            return;
        }
        listening = true;
        set("请说…");
        mic.setBackground(Ui.round(Ui.RED, Ui.dp(this, 70)));
        Voice.listenOnce(getApplicationContext(), new Voice.Progress() {
            @Override
            public void status(String s) {
                set(s);
            }
        }, new Voice.Result() {
            @Override
            public void done(final String text, final String error) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        listening = false;
                        mic.setBackground(Ui.round(Ui.ACCENT, Ui.dp(ListenActivity.this, 70)));
                        if (error != null) {
                            status.setText(error);
                            return;
                        }
                        if (text.length() == 0) {
                            status.setText("没听清，点话筒再说一次");
                            return;
                        }
                        status.setText("收到：" + text);
                        submit(text);
                        status.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                finish();
                            }
                        }, 900);
                    }
                });
            }
        });
    }

    void submit(String text) {
        if (done) return;
        done = true;
        Bus.post(Bus.USER, "🎤 " + text);
        if (!Agent.running()) {
            if (!Prefs.configured(this)) {
                Bus.post(Bus.ERROR, "还没选 AI 模型，听到的话没有执行：" + text);
                return;
            }
            if (AgentService.instance == null) {
                Bus.post(Bus.ERROR, "手机控制（无障碍服务）没有开启，听到的话没有执行：" + text);
                return;
            }
        }
        Agent.submit(getApplicationContext(), text);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (Voice.hasMicPermission(this)) start();
        else set("没有麦克风权限，无法语音输入");
    }
}
