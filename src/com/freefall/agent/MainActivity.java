package com.freefall.agent;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.speech.RecognizerIntent;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;

public class MainActivity extends Activity implements Bus.Listener {
    static final int REQ_VOICE = 7;

    LinearLayout list, banner;
    ScrollView scroll;
    EditText input;
    TextView statusTv, sendBtn, stopBtn, balanceTv, wakeChip;
    boolean testing;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        KeepAlive.installCrashLogger(this);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.CARD);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);

        // ---- header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(14), dp(14), dp(10));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(Ui.bold(this, "Freefall", 22, Ui.TEXT));
        statusTv = Ui.text(this, "", 12, Ui.SUB);
        titles.addView(statusTv);
        balanceTv = Ui.text(this, "", 12, Ui.SUB);
        balanceTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                loadBalance(true);
            }
        });
        titles.addView(balanceTv);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        TextView gear = Ui.button(this, "Настройки", Ui.CARD2, Ui.TEXT);
        gear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        header.addView(gear);
        root.addView(header);

        banner = new LinearLayout(this);
        banner.setOrientation(LinearLayout.VERTICAL);
        banner.setPadding(dp(14), 0, dp(14), 0);
        root.addView(banner);

        // ---- conversation
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(6), dp(14), dp(12));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // ---- quick chips
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setPadding(dp(12), dp(4), dp(12), dp(6));
        wakeChip = chip("Голосовое пробуждение: выкл.", new Runnable() {
            @Override
            public void run() {
                toggleWake();
            }
        });
        chips.addView(wakeChip);
        chips.addView(chip("Проверить управление", new Runnable() {
            @Override
            public void run() {
                testControl();
            }
        }));
        chips.addView(chip("Не отключать в фоне", new Runnable() {
            @Override
            public void run() {
                showKeepAlive();
            }
        }));
        chips.addView(chip("Копировать журнал", new Runnable() {
            @Override
            public void run() {
                String log = getSharedPreferences("cfg", 0).getString("lastLog", null);
                if (log == null) {
                    Toast.makeText(MainActivity.this, "Журнал пока пуст. Сначала выполните задачу", Toast.LENGTH_SHORT).show();
                    return;
                }
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Freefall 运行记录", log));
                Toast.makeText(MainActivity.this, "Журнал скопирован（" + log.length() + " 字），可以直接粘贴发出去", Toast.LENGTH_LONG).show();
            }
        }));
        chips.addView(chip("Очистить диалог", new Runnable() {
            @Override
            public void run() {
                Bus.clear();
                list.removeAllViews();
                addWelcome();
            }
        }));
        String[] examples = {"打开Настройки，把屏幕亮度调到最大", "打开哔哩哔哩，搜索“AI 教程”", "打开相机", "看看通知栏有什么"};
        for (final String ex : examples) {
            chips.addView(chip(ex, new Runnable() {
                @Override
                public void run() {
                    input.setText(ex);
                    input.setSelection(ex.length());
                }
            }));
        }
        hs.addView(chips);
        root.addView(hs);

        // ---- input bar
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.BOTTOM);
        bar.setBackgroundColor(Ui.CARD);
        bar.setPadding(dp(10), dp(10), dp(10), dp(10));

        TextView mic = Ui.button(this, "🎤", Ui.CARD2, Ui.TEXT);
        micBtn = mic;
        mic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                voice();
            }
        });
        bar.addView(mic, new LinearLayout.LayoutParams(dp(46), dp(42)));

        input = new EditText(this);
        input.setHint("Что нужно сделать на телефоне?");
        input.setHintTextColor(Ui.SUB);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(15);
        input.setMaxLines(5);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setBackground(Ui.round(Ui.CARD2, dp(20)));
        input.setPadding(dp(14), dp(10), dp(14), dp(10));
        input.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    send();
                    return true;
                }
                return false;
            }
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, -2, 1);
        ilp.leftMargin = dp(8);
        ilp.rightMargin = dp(8);
        bar.addView(input, ilp);

        stopBtn = Ui.button(this, "Остановить", Ui.RED, 0xFFFFFFFF);
        stopBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Agent.stopAll();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, dp(42));
        slp.rightMargin = dp(6);
        bar.addView(stopBtn, slp);

        sendBtn = Ui.button(this, "Отправить", Ui.ACCENT, 0xFFFFFFFF);
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                send();
            }
        });
        bar.addView(sendBtn, new LinearLayout.LayoutParams(-2, dp(42)));
        root.addView(bar);

        setContentView(root);

        if (Bus.log.isEmpty()) addWelcome();
        else for (Bus.Msg m : new ArrayList<Bus.Msg>(Bus.log)) addBubble(m);
    }

    @Override
    protected void onResume() {
        super.onResume();
        Bus.add(this);
        if (KeepAlive.tryReenable(this)) Bus.post(Bus.INFO, "检测到手机控制被系统关闭，已自动重新开启");
        loadBalance(false);
        if (Prefs.wakeEnabled(this) && !WakeService.isRunning() && Voice.hasMicPermission(this)) WakeService.start(this);
        String crash = KeepAlive.takeLastCrash(this);
        if (crash != null) Bus.post(Bus.ERROR, "上次运行时 Freefall 崩溃了（这会导致手机控制被系统关掉）。把下面这段发给开发者可以帮助修复：\n\n" + Ui.cut2(crash, 1200));
        refresh();
    }

    @Override
    protected void onPause() {
        Bus.remove(this);
        super.onPause();
    }

    int dp(float v) {
        return Ui.dp(this, v);
    }

    TextView chip(String s, final Runnable r) {
        TextView t = Ui.text(this, s, 13, Ui.TEXT);
        t.setBackground(Ui.roundStroke(Ui.BG, Ui.LINE, dp(1), dp(16)));
        t.setPadding(dp(12), dp(7), dp(12), dp(7));
        t.setClickable(true);
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        t.setLayoutParams(lp);
        return t;
    }

    // ---------------- state ----------------

    void refresh() {
        updateStatus();
        if (wakeChip != null) {
            boolean on = WakeService.isRunning();
            wakeChip.setText(on ? "🎤 语音唤醒：开" : "Голосовое пробуждение: выкл.");
            wakeChip.setTextColor(on ? Ui.GREEN : Ui.TEXT);
            wakeChip.setBackground(Ui.roundStroke(Ui.BG, on ? Ui.GREEN : Ui.LINE, dp(1), dp(16)));
        }
        stopBtn.setVisibility(Agent.running() ? View.VISIBLE : View.GONE);
        sendBtn.setText(Agent.running() ? (Agent.waitingForAnswer() ? "Ответить" : "Дополнить") : "Отправить");
    }

    boolean keepAliveShown;

    void updateStatus() {
        boolean running = AgentService.instance != null;
        boolean enabled = Prefs.accessibilityOn(this);
        boolean cfg = Prefs.configured(this);
        String s = (running ? "● Управление телефоном включено" : enabled ? "◐ 手机控制正在连接" : "○ 手机控制未开启") + "  ·  "
                + (cfg ? "模型 " + Ui.cut(Prefs.model(this), 22) : "ИИ не выбран");
        if (Agent.running()) s = "● Выполняю задачу…";
        statusTv.setText(s);
        statusTv.setTextColor(Agent.running() ? Ui.ACCENT : (running && cfg ? Ui.GREEN : Ui.AMBER));

        banner.removeAllViews();
        SharedPrefsFlag flag = new SharedPrefsFlag();
        if (running) flag.markEverOn();
        if (!running && enabled) {
            banner.addView(card("手机控制的开关是开着的，但服务没有运行",
                    "通常是 Freefall 被系统清理掉了。到无障碍Настройки里把开关关掉再重新打开即可。\n为了不再发生，请按「Не отключать в фоне」里的步骤Настройки一次。",
                    "去重新开启", new Runnable() {
                        @Override
                        public void run() {
                            KeepAlive.openAccessibility(MainActivity.this);
                        }
                    }, "Не отключать в фоне", new Runnable() {
                        @Override
                        public void run() {
                            showKeepAlive();
                        }
                    }));
        } else if (!running) {
            boolean wasOn = flag.everOn();
            banner.addView(card(wasOn ? "手机控制被系统关掉了" : "第一步：开启手机控制",
                    (wasOn
                            ? "小米/红米的省电和清理功能会把无障碍服务关掉。重新开启后，请务必按「Не отключать в фоне」Настройки一次。"
                            : "Freefall 通过系统的「无障碍」服务看屏幕、点击和输入。\n点下面按钮 → 找到「已下载的应用 / 已安装的服务」里的「Freefall 手机智能体」→ 打开。\n\n"
                            + "如果提示「受限Настройки」或开关是灰色：先点「应用信息」，在右上角 ⋮ 菜单里选「允许受限Настройки」，再回来开启。"),
                    "去开启", new Runnable() {
                        @Override
                        public void run() {
                            KeepAlive.openAccessibility(MainActivity.this);
                        }
                    }, wasOn ? "Не отключать в фоне" : "应用信息", new Runnable() {
                        @Override
                        public void run() {
                            if (flag2()) showKeepAlive();
                            else KeepAlive.openAppDetails(MainActivity.this);
                        }
                    }));
        }
        if (keepAliveShown) banner.addView(keepAliveCard());
        if (!cfg) {
            banner.addView(card("第二步：选一个 AI",
                    "还没选 AI 也没关系，可以先点下面的「Проверить управление」确认手机控制正常。选好后在Настройки里填入接口地址、API Key 和模型名。",
                    "去Настройки", new Runnable() {
                        @Override
                        public void run() {
                            startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                        }
                    }, null, null));
        }
    }

    boolean flag2() {
        return new SharedPrefsFlag().everOn();
    }

    class SharedPrefsFlag {
        boolean everOn() {
            return getSharedPreferences("cfg", 0).getBoolean("everOn", false);
        }

        void markEverOn() {
            if (!everOn()) getSharedPreferences("cfg", 0).edit().putBoolean("everOn", true).apply();
        }
    }

    void showKeepAlive() {
        keepAliveShown = !keepAliveShown;
        updateStatus();
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.smoothScrollTo(0, 0);
            }
        });
    }

    View keepAliveCard() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.roundStroke(Ui.CARD, Ui.ACCENT, dp(1), dp(16)));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.addView(Ui.bold(this, "防止手机控制被自动关闭（Настройки一次即可）", 15, Ui.TEXT));
        TextView t = Ui.text(this,
                "小米/红米会把后台应用清理掉，无障碍服务也会跟着被关闭。按顺序做：", 13, Ui.SUB);
        t.setPadding(0, dp(6), 0, dp(4));
        c.addView(t);

        boolean batt = KeepAlive.ignoringBattery(this);
        c.addView(step("1. 允许后台运行" + (batt ? "  ✓ 已完成" : ""), "弹窗里选「允许」。", batt ? null : "去允许", new Runnable() {
            @Override
            public void run() {
                KeepAlive.requestIgnoreBattery(MainActivity.this);
            }
        }));
        c.addView(step("2. 省电策略设为「无限制」", "在 Freefall 的省电策略页面选「无限制」。", "去Настройки", new Runnable() {
            @Override
            public void run() {
                KeepAlive.openMiuiBattery(MainActivity.this);
            }
        }));
        c.addView(step("3. 打开「自启动」", "在自启动管理里找到 Freefall 并打开。", "去Настройки", new Runnable() {
            @Override
            public void run() {
                KeepAlive.openAutostart(MainActivity.this);
            }
        }));
        c.addView(step("4. 在最近任务里锁定 Freefall",
                "打开最近任务（屏幕底部上滑并停住），长按 Freefall 的卡片，点「锁定」图标。这样「一键清理」不会杀掉它。", null, null));
        c.addView(step("5. 高级（可选，彻底解决）",
                "如果以上都做了还是会被关：用电脑连接手机，开启 USB 调试，运行一次下面的命令。之后即使被系统关掉，打开 Freefall 就会自动重新开启。\n\n"
                        + "adb shell pm grant " + getPackageName() + " android.permission.WRITE_SECURE_SETTINGS"
                        + (KeepAlive.canWriteSecure(this) ? "\n\n✓ 已授权" : ""), null, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    View step(String title, String body, String btn, final Runnable r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(Ui.bold(this, title, 14, Ui.TEXT));
        TextView b = Ui.text(this, body, 12, Ui.SUB);
        b.setTextIsSelectable(true);
        col.addView(b);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        if (btn != null) {
            TextView bt = Ui.button(this, btn, Ui.CARD2, Ui.TEXT);
            bt.setTextSize(12);
            bt.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    r.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = dp(10);
            row.addView(bt, lp);
        }
        return row;
    }

    View card(String title, String body, String btn, final Runnable r, String btn2, final Runnable r2) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.roundStroke(Ui.CARD, Ui.LINE, dp(1), dp(16)));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        c.addView(Ui.bold(this, title, 15, Ui.TEXT));
        TextView t = Ui.text(this, body, 13, Ui.SUB);
        t.setPadding(0, dp(6), 0, dp(10));
        c.addView(t);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView b = Ui.button(this, btn, Ui.ACCENT, 0xFFFFFFFF);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                r.run();
            }
        });
        row.addView(b);
        if (btn2 != null) {
            TextView b2 = Ui.button(this, btn2, Ui.CARD2, Ui.TEXT);
            b2.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    r2.run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.leftMargin = dp(8);
            row.addView(b2, lp);
        }
        c.addView(row);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    @Override
    public void onState() {
        refresh();
        if (!Agent.running()) loadBalance(false);
    }

    boolean balanceLoading;

    /** Shows "余额 ¥xx · 累计 N tokens" under the title. Tap to refresh. */
    void loadBalance(boolean force) {
        if (!Prefs.configured(this)) {
            balanceTv.setVisibility(View.GONE);
            return;
        }
        balanceTv.setVisibility(View.VISIBLE);
        final String total = Balance.totalSummary(this);
        if (!Balance.supported(this)) {
            balanceTv.setText(total + "（这个平台不提供余额查询，请到官网控制台查看）");
            return;
        }
        String cached = Balance.cached;
        boolean fresh = cached != null && System.currentTimeMillis() - Balance.cachedAt < 60000;
        balanceTv.setText((cached != null ? cached : "余额 查询中…") + " · " + total + "  ↻");
        if ((fresh && !force) || balanceLoading) return;
        balanceLoading = true;
        final android.content.Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String text;
                try {
                    String b = Balance.fetch(app);
                    text = (b != null ? "余额 " + b : "余额 未知") + " · " + total + "  ↻";
                } catch (Exception e) {
                    text = Ui.cut(e.getMessage(), 60) + " · " + total;
                }
                final String t = text;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        balanceLoading = false;
                        balanceTv.setText(t);
                    }
                });
            }
        }).start();
    }

    @Override
    public void onMsg(Bus.Msg m) {
        addBubble(m);
        refresh();
    }

    // ---------------- conversation ----------------

    void addWelcome() {
        TextView t = Ui.text(this,
                "你好，我是 Freefall。\n\n"
              + "告诉我想在手机上做的事，我会看着屏幕一步步帮你操作，过程中你可以随时Дополнить指令，或者点顶部悬浮条上的「Остановить」。\n\n"
              + "涉及付款、发消息、删除等操作前，我会先问你；密码和验证码需要你自己输入。\n\n"
              + "🎤 语音：点下面的「语音唤醒」后，随时喊「高级搜索魔法」，听到“嘀”一声就可以说要做的事。也可以下拉控制中心添加「Freefall 说话」快捷开关，或者长按桌面图标选「说话」。\n\n"
              + "小提示：如果我打不开其他应用，到「应用信息 → 其他权限」里允许「后台弹出界面」。",
                14, Ui.SUB);
        t.setPadding(dp(4), dp(10), dp(4), dp(10));
        list.addView(t);
    }

    void addBubble(Bus.Msg m) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = dp(6);
        View v;
        switch (m.kind) {
            case Bus.USER: {
                TextView t = Ui.text(this, m.text, 15, 0xFFFFFFFF);
                t.setBackground(Ui.round(Ui.ACCENT, dp(18)));
                t.setPadding(dp(14), dp(9), dp(14), dp(9));
                lp.gravity = Gravity.END;
                lp.leftMargin = dp(48);
                lp.topMargin = dp(14);
                v = t;
                break;
            }
            case Bus.THOUGHT: {
                TextView t = Ui.text(this, m.text, 13, Ui.SUB);
                t.setPadding(dp(4), dp(2), dp(4), dp(2));
                v = t;
                break;
            }
            case Bus.ACTION: {
                TextView t = Ui.text(this, "▶ " + m.text, 13, Ui.ACTION);
                t.setTypeface(Typeface.MONOSPACE);
                t.setBackground(Ui.round(Ui.CARD, dp(10)));
                t.setPadding(dp(10), dp(6), dp(10), dp(6));
                v = t;
                break;
            }
            case Bus.ANSWER: {
                TextView t = Ui.text(this, m.text, 15, Ui.TEXT);
                t.setBackground(Ui.round(Ui.CARD2, dp(18)));
                t.setPadding(dp(14), dp(10), dp(14), dp(10));
                t.setTextIsSelectable(true);
                lp.rightMargin = dp(32);
                lp.topMargin = dp(8);
                v = t;
                break;
            }
            case Bus.ERROR: {
                TextView t = Ui.text(this, m.text, 14, Ui.RED);
                t.setBackground(Ui.round(0xFF2A1416, dp(14)));
                t.setPadding(dp(12), dp(9), dp(12), dp(9));
                t.setTextIsSelectable(true);
                v = t;
                break;
            }
            case Bus.IMAGE: {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setBackground(Ui.round(Ui.CARD, dp(14)));
                box.setPadding(dp(10), dp(10), dp(10), dp(10));
                if (m.img != null) {
                    ImageView iv = new ImageView(this);
                    iv.setImageBitmap(m.img);
                    iv.setAdjustViewBounds(true);
                    iv.setMaxHeight(dp(320));
                    box.addView(iv, new LinearLayout.LayoutParams(-2, -2));
                }
                TextView t = Ui.text(this, m.text, 13, Ui.TEXT);
                t.setPadding(0, dp(8), 0, 0);
                t.setTextIsSelectable(true);
                box.addView(t);
                v = box;
                break;
            }
            default: {
                TextView t = Ui.text(this, m.text, 12, Ui.SUB);
                t.setGravity(Gravity.CENTER);
                lp = new LinearLayout.LayoutParams(-1, -2);
                lp.topMargin = dp(6);
                v = t;
            }
        }
        list.addView(v, lp);
        scroll.post(new Runnable() {
            @Override
            public void run() {
                scroll.smoothScrollTo(0, list.getBottom());
            }
        });
    }

    void send() {
        String t = input.getText().toString().trim();
        if (t.length() == 0) return;
        input.setText("");
        Bus.post(Bus.USER, t);
        if (!Agent.running()) {
            if (!Prefs.configured(this)) {
                Bus.post(Bus.ERROR, "还没选 AI 模型。点右上角「Настройки」填好接口地址、API Key 和模型名后再试。");
                return;
            }
            if (AgentService.instance == null) {
                Bus.post(Bus.ERROR, "手机控制（无障碍服务）还没开启，点上方「去开启」。");
                return;
            }
        }
        Agent.submit(getApplicationContext(), t);
        refresh();
    }

    void testControl() {
        final AgentService s = AgentService.instance;
        if (s == null) {
            Bus.post(Bus.ERROR, "手机控制（无障碍服务）还没开启，点上方「去开启」。");
            return;
        }
        if (testing || Agent.running()) return;
        testing = true;
        Bus.post(Bus.INFO, "正在截图并读取屏幕…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AgentService.Screen sc = s.observe(true);
                    String[] lines = sc.elements.split("\n");
                    StringBuilder sb = new StringBuilder();
                    sb.append(sc.shot != null ? "✓ 截图正常（" + sc.sw + "×" + sc.sh + "）" : "✗ " + sc.shotNote).append('\n');
                    sb.append("✓ 识别到 ").append(sc.els.size()).append(" 个界面元素，前台：").append(sc.appLabel).append("\n\n");
                    for (int i = 0; i < Math.min(10, lines.length); i++) sb.append(lines[i]).append('\n');
                    if (lines.length > 10) sb.append("……");
                    Bus.post(Bus.IMAGE, sb.toString().trim(), sc.shot);
                    Bus.post(Bus.INFO, "手机控制正常。选好 AI 后就能下达任务了。");
                } catch (Throwable t) {
                    Bus.post(Bus.ERROR, "测试失败：" + t);
                } finally {
                    testing = false;
                }
            }
        }).start();
    }

    boolean listening;
    TextView micBtn;

    void voice() {
        if (listening) return;
        if (!Voice.hasMicPermission(this)) {
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQ_MIC_TALK);
            return;
        }
        listening = true;
        micBtn.setBackground(Ui.round(Ui.RED, dp(20)));
        input.setHint("请说…");
        Voice.listenOnce(getApplicationContext(), new Voice.Progress() {
            @Override
            public void status(final String st) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        input.setHint(st);
                    }
                });
            }
        }, new Voice.Result() {
            @Override
            public void done(final String text, final String error) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        listening = false;
                        micBtn.setBackground(Ui.round(Ui.CARD2, dp(20)));
                        input.setHint("Что нужно сделать на телефоне?");
                        if (error != null) {
                            Toast.makeText(MainActivity.this, error, Toast.LENGTH_LONG).show();
                        } else if (text.length() == 0) {
                            Toast.makeText(MainActivity.this, "没听清，再点一下话筒说一次", Toast.LENGTH_SHORT).show();
                        } else {
                            input.setText(text);
                            send();
                        }
                    }
                });
            }
        });
    }

    static final int REQ_MIC_TALK = 8, REQ_MIC_WAKE = 9;

    void toggleWake() {
        if (WakeService.isRunning()) {
            Prefs.setWakeEnabled(this, false);
            WakeService.stop(this);
            Toast.makeText(this, "语音唤醒已关闭", Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        java.util.ArrayList<String> need = new java.util.ArrayList<String>();
        if (!Voice.hasMicPermission(this)) need.add(android.Manifest.permission.RECORD_AUDIO);
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
            need.add("android.permission.POST_NOTIFICATIONS");
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_MIC_WAKE);
            return;
        }
        Prefs.setWakeEnabled(this, true);
        WakeService.start(this);
        Bus.post(Bus.INFO, "语音唤醒已打开：说「" + SpeechCore.WAKE_WORD + "」，听到“嘀”一声后说出要做的事。第一次需要约 10 秒准备语音模型。");
        statusTv.postDelayed(new Runnable() {
            @Override
            public void run() {
                refresh();
            }
        }, 1500);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (!Voice.hasMicPermission(this)) {
            Toast.makeText(this, "没有麦克风权限，无法使用语音", Toast.LENGTH_LONG).show();
            return;
        }
        if (req == REQ_MIC_WAKE) toggleWake();
        else if (req == REQ_MIC_TALK) voice();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_VOICE && res == RESULT_OK && data != null) {
            ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (r != null && !r.isEmpty()) {
                input.setText(r.get(0));
                send();
            }
        }
    }
}
