package com.freefall.agent;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.IBinder;
import android.os.Vibrator;

/**
 * Foreground service that keeps the microphone open and listens, fully on-device, for the wake word
 * "свободное падение". After the wake word it records one sentence, recognises it, and hands it to the agent.
 * It also serves push-to-talk requests and voice answers to the agent's questions.
 */
public class WakeService extends Service {
    public static volatile WakeService instance;
    static final int NOTE_ID = 7;

    volatile boolean running;
    volatile boolean micOk;
    volatile Voice.Result pendingCb;
    volatile Voice.Progress pendingProgress;
    volatile boolean pendingAnswer;
    Thread loop;

    public static void start(Context c) {
        Intent i = new Intent(c, WakeService.class);
        try {
            Context.class.getMethod("startForegroundService", Intent.class).invoke(c, i);
        } catch (Throwable t) {
            c.startService(i);
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, WakeService.class));
    }

    public static boolean isRunning() {
        WakeService w = instance;
        return w != null && w.running;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        KeepAlive.installCrashLogger(this);
        instance = this;
        if (!startFg("Подготовка голосового режима…")) {
            Bus.post(Bus.ERROR, "Не удалось включить голосовое пробуждение: Android не разрешил запуск микрофона в фоне. Включи голосовой режим на главном экране FreeFall.");
            stopSelf();
            return;
        }
        running = true;
        loop = new Thread(new Runnable() {
            @Override
            public void run() {
                listenLoop();
            }
        }, "freefall-wake");
        loop.start();
        Bus.state();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Not sticky: Android 14 forbids restarting a microphone service from the background.
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (instance == this) instance = null;
        Voice.Result cb = pendingCb;
        pendingCb = null;
        if (cb != null) cb.done("", "Голосовое пробуждение выключено");
        Bus.state();
        super.onDestroy();
    }

    public boolean isListeningForWake() {
        return running && micOk;
    }

    /** Push-to-talk while this service owns the microphone. */
    public void listenNow(Voice.Progress p, Voice.Result cb) {
        pendingProgress = p;
        pendingCb = cb;
    }

    /** The agent asked the user something: listen for the spoken answer once it has finished speaking. */
    public void listenForAnswer() {
        pendingAnswer = true;
    }

    // ---------------- main loop ----------------

    void listenLoop() {
        Voice.Mic mic = null;
        try {
            SpeechCore sc = Voice.engine(this, new Voice.Progress() {
                @Override
                public void status(String s) {
                    updateNote(s);
                }
            });
            updateNote("Загрузка модели пробуждения…");
            sc.loadKws(Prefs.wakeSensitivity(this));
            updateNote("Загрузка распознавания речи…");
            sc.loadAsr();
            mic = new Voice.Mic();
            if (!mic.start()) {
                Bus.post(Bus.ERROR, "Голосовое пробуждение: микрофон занят другим приложением. Попробуй включить его позже на главном экране.");
                return;
            }
            micOk = true;
            updateNote("Скажи «" + SpeechCore.WAKE_WORD + "», чтобы разбудить меня");
            Bus.state();
            while (running) {
                // 1) explicit request: push-to-talk
                Voice.Result cb = pendingCb;
                if (cb != null) {
                    pendingCb = null;
                    String t = Voice.captureAndRecognize(sc, mic, pendingProgress);
                    cb.done(t, null);
                    sc.resetKws();
                    continue;
                }
                // 2) the agent asked a question: answer by voice once it stopped talking
                if (pendingAnswer && !ttsSpeaking() && Agent.waitingForAnswer()) {
                    pendingAnswer = false;
                    beep();
                    overlay("Ответь…");
                    String t = Voice.captureAndRecognize(sc, mic, overlayProgress());
                    if (t.length() > 0) handleUtterance(t);
                    else overlay("Не расслышал. Повтори фразу «" + SpeechCore.WAKE_WORD + "» ещё раз");
                    sc.resetKws();
                    continue;
                }
                if (pendingAnswer && !Agent.waitingForAnswer()) pendingAnswer = false;

                // 3) wake word
                float[] f = mic.read();
                if (f == null) {
                    AgentService.sleep(50);
                    continue;
                }
                if (ttsSpeaking()) {
                    sc.resetKws(); // don't wake up on our own voice
                    continue;
                }
                if (sc.feedKws(f)) onWake(sc, mic);
            }
        } catch (Throwable t) {
            Bus.post(Bus.ERROR, "Ошибка голосового пробуждения: " + t);
        } finally {
            micOk = false;
            if (mic != null) mic.close();
            if (running) stopSelf();
        }
    }

    void onWake(SpeechCore sc, Voice.Mic mic) {
        beep();
        overlay("Я слушаю. Говори…");
        updateNote("Слушаю…");
        String t = Voice.captureAndRecognize(sc, mic, overlayProgress());
        updateNote("Ожидаю следующую голосовую команду…");
        sc.resetKws();
        if (t.length() == 0) {
            overlay("Не расслышал");
            AgentService s = AgentService.instance;
            if (s != null && !Agent.running()) s.hideOverlayLater(1500);
            return;
        }
        handleUtterance(t);
    }

    void handleUtterance(String raw) {
        String t = raw.replace(SpeechCore.WAKE_WORD, "").replaceAll("^[，,。.\\s]+", "").trim();
        if (t.length() == 0) return;
        Bus.post(Bus.USER, "🎤 " + t);
        if (Agent.running() && !Agent.waitingForAnswer() && t.matches("^(停止|停下|停|别做了|取消|算了)[。！!]?$")) {
            Agent.stopAll();
            say("Хорошо, остановил.");
            return;
        }
        if (!Agent.running()) {
            if (!Prefs.configured(this)) {
                say("ИИ-модель ещё не настроена. Сначала выбери её в настройках.");
                Bus.post(Bus.ERROR, "ИИ-модель не выбрана. Команда не выполнена: " + t);
                return;
            }
            if (AgentService.instance == null) {
                Bus.post(Bus.ERROR, "Управление телефоном (спец. возможности) не включено. Команда не выполнена: " + t);
                return;
            }
        }
        overlay("Распознано: " + Ui.cut(t, 20));
        Agent.submitVoice(getApplicationContext(), t);
    }

    // ---------------- helpers ----------------

    boolean ttsSpeaking() {
        AgentService s = AgentService.instance;
        return s != null && s.isSpeaking();
    }

    void say(String s) {
        AgentService a = AgentService.instance;
        if (a != null) a.speakAlways(s);
    }

    void overlay(String s) {
        AgentService a = AgentService.instance;
        if (a != null) a.overlayStatus("🎤 " + s);
    }

    Voice.Progress overlayProgress() {
        return new Voice.Progress() {
            @Override
            public void status(String s) {
                overlay(s);
            }
        };
    }

    void beep() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 70);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            AgentService.sleep(170);
            tg.release();
        } catch (Throwable ignored) {
        }
        try {
            ((Vibrator) getSystemService(VIBRATOR_SERVICE)).vibrate(40);
        } catch (Throwable ignored) {
        }
    }

    // ---------------- foreground notification (API 26+/29+ via reflection) ----------------

    Notification buildNote(String text) throws Exception {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Class<?> chC = Class.forName("android.app.NotificationChannel");
        Object ch = chC.getConstructor(String.class, CharSequence.class, int.class)
                .newInstance("wake", "Голосовое пробуждение", 2 /* IMPORTANCE_LOW: silent */);
        NotificationManager.class.getMethod("createNotificationChannel", chC).invoke(nm, ch);
        Notification.Builder b = (Notification.Builder) Notification.Builder.class
                .getConstructor(Context.class, String.class).newInstance(this, "wake");
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        b.setSmallIcon(R.drawable.ic_mic)
                .setContentTitle("FreeFall: голосовое ожидание")
                .setContentText(text)
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE));
        return b.build();
    }

    boolean startFg(String text) {
        try {
            Notification n = buildNote(text);
            try {
                Service.class.getMethod("startForeground", int.class, Notification.class, int.class)
                        .invoke(this, NOTE_ID, n, 128 /* FOREGROUND_SERVICE_TYPE_MICROPHONE */);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
            } catch (NoSuchMethodException e) {
                startForeground(NOTE_ID, n);
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    void updateNote(String text) {
        try {
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(NOTE_ID, buildNote(text));
        } catch (Throwable ignored) {
        }
    }
}
