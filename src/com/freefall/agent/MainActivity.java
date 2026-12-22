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
                cm.setPrimaryClip(android.content.ClipData.newPlainText("Журнал FreeFall", log));
                Toast.makeText(MainActivity.this, "Журнал скопирован（" + log.length() + " символов). Его можно вставить в сообщение", Toast.LENGTH_LONG).show();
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
        String[] examples = {"Открой настройки и установи максимальную яркость экрана", "Открой приложение с видео и найди обучающий ролик про ИИ", "Открой камеру", "Покажи уведомления"};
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
        if (KeepAlive.tryReenable(this)) Bus.post(Bus.INFO, "Система отключила управление телефоном. Оно было включено повторно.");
        loadBalance(false);
        if (Prefs.wakeEnabled(this) && !WakeService.isRunning() && Voice.hasMicPermission(this)) WakeService.start(this);
        String crash = KeepAlive.takeLastCrash(this);
        if (crash != null) Bus.post(Bus.ERROR, "Во время прошлого запуска FreeFall произошёл сбой. Отправьте этот журнал разработчику:\n\n" + Ui.cut2(crash, 1200));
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
            wakeChip.setText(on ? "🎤 Голосовое пробуждение: выкл." : "Голосовое пробуждение: выкл.");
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
        String s = (running ? "● Управление телефоном включено" : enabled ? "◐ Подключение управления телефоном" : "○ Управление телефоном выключено") + "  ·  "
                + (cfg ? "Модель " + Ui.cut(Prefs.model(this), 22) : "ИИ не выбран");
        if (Agent.running()) s = "● Выполняю задачу…";
        statusTv.setText(s);
        statusTv.setTextColor(Agent.running() ? Ui.ACCENT : (running && cfg ? Ui.GREEN : Ui.AMBER));

        banner.removeAllViews();
        SharedPrefsFlag flag = new SharedPrefsFlag();
        if (running) flag.markEverOn();
        if (!running && enabled) {
            banner.addView(card("Управление телефоном включено в настройках, но служба не запущена",
                    "Возможно, система остановила FreeFall. Открой настройки специальных возможностей, выключи службу и включи её снова. Затем выполни рекомендации в разделе «Не отключать в фоне».",
                    "Включить снова", new Runnable() {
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
            banner.addView(card(wasOn ? "Система отключила управление телефоном" : "Шаг 1. Включи управление телефоном",
                    (wasOn
                            ? "На Xiaomi/Redmi энергосбережение может останавливать службу. После включения настрой ограничения фоновой работы."
                            : "FreeFall использует службу специальных возможностей Android для чтения экрана, нажатий и ввода. Нажми кнопку ниже, найди «FreeFall» в установленных службах и включи её.\n\n"
                            + "Если переключатель недоступен, открой сведения о приложении и разреши ограниченные настройки, затем вернись сюда."),
                    "Открыть настройки", new Runnable() {
                        @Override
                        public void run() {
                            KeepAlive.openAccessibility(MainActivity.this);
                        }
                    }, wasOn ? "Не отключать в фоне" : "О приложении", new Runnable() {
                        @Override
                        public void run() {
                            if (flag2()) showKeepAlive();
                            else KeepAlive.openAppDetails(MainActivity.this);
                        }
                    }));
        }
        if (keepAliveShown) banner.addView(keepAliveCard());
        if (!cfg) {
            banner.addView(card("Шаг 2. Выбери ИИ",
                    "Можно сначала проверить управление телефоном. Затем в настройках укажи адрес API, API Key и название модели.",
                    "Открыть настройки", new Runnable() {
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
        c.addView(Ui.bold(this, "Как не дать системе отключать FreeFall (настрой один раз)", 15, Ui.TEXT));
        TextView t = Ui.text(this,
                "На Xiaomi/Redmi система может останавливать фоновые приложения. Выполни шаги по порядку:", 13, Ui.SUB);
        t.setPadding(0, dp(6), 0, dp(4));
        c.addView(t);

        boolean batt = KeepAlive.ignoringBattery(this);
        c.addView(step("1. Разрешить работу в фоне" + (batt ? "  ✓ Готово" : ""), "В появившемся окне выбери «Разрешить».", batt ? null : "Разрешить", new Runnable() {
            @Override
            public void run() {
                KeepAlive.requestIgnoreBattery(MainActivity.this);
            }
        }));
        c.addView(step("2. Установить режим энергосбережения «Без ограничений»", "В настройках энергосбережения выбери «Без ограничений».", "Открыть настройки", new Runnable() {
            @Override
            public void run() {
                KeepAlive.openMiuiBattery(MainActivity.this);
            }
        }));
        c.addView(step("3. Включить автозапуск", "Найди FreeFall в разделе автозапуска и включи его.", "Открыть настройки", new Runnable() {
            @Override
            public void run() {
                KeepAlive.openAutostart(MainActivity.this);
            }
        }));
        c.addView(step("4. Закрепить FreeFall в списке последних приложений",
                "Открой список последних приложений, удерживай карточку FreeFall и нажми значок замка, если он доступен.", null, null));
        c.addView(step("5. Дополнительно (необязательно)",
                "Если система продолжает отключать службу, не меняй системные параметры без необходимости. Сначала проверь ограничения батареи и автозапуск.\n\n"
                        + "adb shell pm grant " + getPackageName() + " android.permission.WRITE_SECURE_SETTINGS"
                        + (KeepAlive.canWriteSecure(this) ? "\n\n✓ Разрешено" : ""), null, null));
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

    /** Shows "Баланс ¥xx · 累计 N tokens" under the title. Tap to refresh. */
    void loadBalance(boolean force) {
        if (!Prefs.configured(this)) {
            balanceTv.setVisibility(View.GONE);
            return;
        }
        balanceTv.setVisibility(View.VISIBLE);
        final String total = Balance.totalSummary(this);
        if (!Balance.supported(this)) {
            balanceTv.setText(total + "(этот сервис не предоставляет проверку баланса; смотри его официальный кабинет)");
            return;
        }
        String cached = Balance.cached;
        boolean fresh = cached != null && System.currentTimeMillis() - Balance.cachedAt < 60000;
        balanceTv.setText((cached != null ? cached : "Баланс: проверка…") + " · " + total + "  ↻");
        if ((fresh && !force) || balanceLoading) return;
        balanceLoading = true;
        final android.content.Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String text;
                try {
                    String b = Balance.fetch(app);
                    text = (b != null ? "Баланс " + b : "Баланс неизвестен") + " · " + total + "  ↻";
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
                "Привет! Я FreeFall.\n\n"
              + "Напиши, что нужно сделать на телефоне. Я буду смотреть на экран и выполнять задачу по шагам. Ты можешь дополнить команду или остановить выполнение.\n\n"
              + "Перед оплатой, отправкой и удалением я запрошу подтверждение. Пароли и коды вводи самостоятельно.\n\n"
              + "🎤 Голосовой ввод: нажми кнопку микрофона и произнеси команду по-русски. Распознавание выполняет системная служба Android.\n\n"
              + "Подсказка: если FreeFall не может открывать другие приложения, разрешите «Всплывающие окна в фоне» в разделе «О приложении → Другие разрешения».",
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
                Bus.post(Bus.ERROR, "Сначала выбери модель ИИ в настройках и укажи адрес API, API Key и название модели.");
                return;
            }
            if (AgentService.instance == null) {
                Bus.post(Bus.ERROR, "Управление телефоном (спец. возможности) ещё не включено. Нажмите «Открыть настройки» выше.");
                return;
            }
        }
        Agent.submit(getApplicationContext(), t);
        refresh();
    }

    void testControl() {
        final AgentService s = AgentService.instance;
        if (s == null) {
            Bus.post(Bus.ERROR, "Управление телефоном (специальные возможности) ещё не включено. Нажми «Открыть настройки» выше.");
            return;
        }
        if (testing || Agent.running()) return;
        testing = true;
        Bus.post(Bus.INFO, "Делаю снимок и читаю экран…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AgentService.Screen sc = s.observe(true);
                    String[] lines = sc.elements.split("\n");
                    StringBuilder sb = new StringBuilder();
                    sb.append(sc.shot != null ? "✓ Снимок экрана получен (" + sc.sw + "×" + sc.sh + "）" : "✗ " + sc.shotNote).append('\n');
                    sb.append("✓ Найдено элементов интерфейса: ").append(sc.els.size()).append("; открыто приложение: ").append(sc.appLabel).append("\n\n");
                    for (int i = 0; i < Math.min(10, lines.length); i++) sb.append(lines[i]).append('\n');
                    if (lines.length > 10) sb.append("……");
                    Bus.post(Bus.IMAGE, sb.toString().trim(), sc.shot);
                    Bus.post(Bus.INFO, "Управление телефоном работает. Выбери ИИ, чтобы начать.");
                } catch (Throwable t) {
                    Bus.post(Bus.ERROR, "Проверка не удалась:" + t);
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
        listening = true;
        try {
            startActivity(new Intent(this, ListenActivity.class));
        } catch (Throwable t) {
            Toast.makeText(this, "Не удалось открыть голосовой ввод: " + t.getMessage(), Toast.LENGTH_LONG).show();
        } finally {
            listening = false;
        }
    }

    static final int REQ_MIC_TALK = 8, REQ_MIC_WAKE = 9;

    void toggleWake() {
        Toast.makeText(this,
                "Постоянное пробуждение голосом пока отключено: исходная модель поддерживает китайский. Русские команды доступны через кнопку микрофона.",
                Toast.LENGTH_LONG).show();
        Prefs.setWakeEnabled(this, false);
        if (WakeService.isRunning()) WakeService.stop(this);
        refresh();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        if (!Voice.hasMicPermission(this)) {
            Toast.makeText(this, "Нет разрешения на использование микрофона", Toast.LENGTH_LONG).show();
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
