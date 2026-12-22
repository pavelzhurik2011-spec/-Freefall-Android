package com.freefall.agent;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Android glue for SpeechCore: model files, the shared engine, and one-shot listening. */
public class Voice {
    static final String MODEL_VERSION = "sv-int8-2024-07-17+kws-wenet-3.3M+silero";
    static SpeechCore core;
    static volatile boolean preparing;

    public interface Result {
        /** text is "" when nothing was heard; error is null on success */
        void done(String text, String error);
    }

    public interface Progress {
        void status(String s);
    }

    public static boolean hasMicPermission(Context c) {
        return c.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    /** Copy models out of the APK once (they must be real files for the native engine). Blocking. */
    public static synchronized SpeechCore engine(Context ctx, Progress p) throws Exception {
        if (core != null) return core;
        Context c = ctx.getApplicationContext();
        File dir = new File(c.getFilesDir(), "models");
        File marker = new File(dir, "version.txt");
        boolean ok = marker.exists() && MODEL_VERSION.equals(read(marker));
        if (!ok) {
            preparing = true;
            if (p != null) p.status("Первый запуск голосового ввода: подготовка модели (около 10 секунд)…");
            deleteAll(dir);
            copyAssetDir(c.getAssets(), "models", dir);
            FileOutputStream fo = new FileOutputStream(marker);
            fo.write(MODEL_VERSION.getBytes("UTF-8"));
            fo.close();
            preparing = false;
        }
        int cpus = Runtime.getRuntime().availableProcessors();
        core = new SpeechCore(dir.getAbsolutePath(), Math.max(2, Math.min(4, cpus / 2)));
        return core;
    }

    static void copyAssetDir(AssetManager am, String from, File to) throws Exception {
        String[] list = am.list(from);
        if (list == null || list.length == 0) {
            to.getParentFile().mkdirs();
            InputStream in = am.open(from);
            OutputStream out = new FileOutputStream(to);
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            in.close();
            out.close();
            return;
        }
        to.mkdirs();
        for (String name : list) copyAssetDir(am, from + "/" + name, new File(to, name));
    }

    static void deleteAll(File f) {
        if (f.isDirectory()) {
            File[] ch = f.listFiles();
            if (ch != null) for (File x : ch) deleteAll(x);
        }
        f.delete();
    }

    static String read(File f) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            byte[] b = new byte[(int) f.length()];
            int n = in.read(b);
            in.close();
            return new String(b, 0, Math.max(0, n), "UTF-8").trim();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------- microphone ----------------

    /** 16 kHz mono microphone reader producing 100 ms float chunks. */
    public static class Mic {
        final AudioRecord rec;
        final short[] buf = new short[1600];

        public Mic() {
            int min = AudioRecord.getMinBufferSize(SpeechCore.SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, SpeechCore.SR,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 3200 * 4));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) {
                r.release();
                r = new AudioRecord(MediaRecorder.AudioSource.MIC, SpeechCore.SR,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 3200 * 4));
            }
            rec = r;
        }

        public boolean start() {
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) return false;
            rec.startRecording();
            return rec.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING;
        }

        /** Returns null on error. */
        public float[] read() {
            int n = rec.read(buf, 0, buf.length);
            if (n <= 0) return null;
            float[] f = new float[n];
            for (int i = 0; i < n; i++) f[i] = buf[i] / 32768f;
            return f;
        }

        public void close() {
            try { rec.stop(); } catch (Throwable ignored) { }
            rec.release();
        }
    }

    /**
     * Listen for one utterance and recognise it. If the wake-word service is running it does the listening
     * (it already owns the microphone); otherwise a temporary microphone is used. Callback on a worker thread.
     */
    public static void listenOnce(final Context ctx, final Progress progress, final Result cb) {
        WakeService ws = WakeService.instance;
        if (ws != null && ws.isListeningForWake()) {
            ws.listenNow(progress, cb);
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                Mic mic = null;
                try {
                    if (!hasMicPermission(ctx)) {
                        cb.done("", "Нет разрешения на использование микрофона");
                        return;
                    }
                    SpeechCore sc = engine(ctx, progress);
                    if (!sc.asrLoaded()) {
                        if (progress != null) progress.status("Загрузка распознавания речи…");
                        sc.loadAsr();
                    }
                    mic = new Mic();
                    if (!mic.start()) {
                        cb.done("", "Микрофон занят другим приложением. Попробуй позже.");
                        return;
                    }
                    if (progress != null) progress.status("Говори…");
                    cb.done(captureAndRecognize(sc, mic, progress), null);
                } catch (Throwable t) {
                    cb.done("", "Ошибка распознавания речи: " + t.getMessage());
                } finally {
                    if (mic != null) mic.close();
                }
            }
        }, "freefall-listen").start();
    }

    /** Shared by push-to-talk and the wake-word service. */
    static String captureAndRecognize(SpeechCore sc, Mic mic, Progress progress) {
        SpeechCore.Capture cap = sc.newCapture(6, 0.9, 15);
        int st = SpeechCore.Capture.MORE;
        boolean announced = false;
        while (st == SpeechCore.Capture.MORE) {
            float[] f = mic.read();
            if (f == null) break;
            st = cap.feed(f);
            if (!announced && cap.heardSpeech() && progress != null) {
                progress.status("Слушаю…");
                announced = true;
            }
        }
        if (st == SpeechCore.Capture.NOTHING) return "";
        if (progress != null) progress.status("Распознаю речь…");
        return sc.recognize(cap.audio());
    }
}
