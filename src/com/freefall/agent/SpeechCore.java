package com.freefall.agent;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.KeywordSpotter;
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OnlineModelConfig;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;

/**
 * Offline speech: wake word ("高级搜索魔法"), voice activity detection and Mandarin/English recognition.
 * Pure Java (no Android classes) so it can be tested on a desktop JVM with the same native API.
 *
 * Model layout under root:
 *   kws/  encoder.onnx decoder.onnx joiner.onnx tokens.txt   (zipformer wenetspeech 3.3M, int8)
 *   asr/  model.onnx tokens.txt                              (SenseVoice int8)
 *   silero_vad.onnx
 */
public class SpeechCore {
    public static final int SR = 16000;
    public static final String WAKE_WORD = "свободное падение";
    // pinyin tokens for the wake word; the second line also accepts a mumbled "高级"
    static final String WAKE_TOKENS_FULL = "g āo j í s ōu s uǒ m ó f ǎ";
    static final String WAKE_TOKENS_SHORT = "s ōu s uǒ m ó f ǎ";

    public final String root;
    private KeywordSpotter kws;
    private OnlineStream kwsStream;
    private Vad vad;
    private OfflineRecognizer asr;
    private int threads;

    public SpeechCore(String root, int threads) {
        this.root = root;
        this.threads = Math.max(1, threads);
    }

    // ---------------- wake word ----------------

    /** sensitivity 0 (strict) … 2 (easy). */
    public synchronized void loadKws(int sensitivity) throws Exception {
        releaseKws();
        float score, th;
        switch (sensitivity) {
            case 0: score = 1.5f; th = 0.30f; break;
            case 2: score = 3.0f; th = 0.12f; break;
            default: score = 2.0f; th = 0.20f;
        }
        File kw = new File(root, "kws/keywords_runtime.txt");
        String text = WAKE_TOKENS_FULL + " :" + score + " #" + th + " @" + WAKE_WORD + "\n"
                + WAKE_TOKENS_SHORT + " :" + score + " #" + (th + 0.05f) + " @" + WAKE_WORD + "\n";
        FileOutputStream fo = new FileOutputStream(kw);
        fo.write(text.getBytes("UTF-8"));
        fo.close();

        OnlineModelConfig model = OnlineModelConfig.builder()
                .setTransducer(OnlineTransducerModelConfig.builder()
                        .setEncoder(path("kws/encoder.onnx"))
                        .setDecoder(path("kws/decoder.onnx"))
                        .setJoiner(path("kws/joiner.onnx"))
                        .build())
                .setTokens(path("kws/tokens.txt"))
                .setNumThreads(1)
                .setProvider("cpu")
                .setDebug(false)
                .setModelType("zipformer2")
                .build();
        KeywordSpotterConfig cfg = KeywordSpotterConfig.builder()
                .setFeatureConfig(FeatureConfig.builder().setSampleRate(SR).setFeatureDim(80).build())
                .setOnlineModelConfig(model)
                .setKeywordsFile(kw.getAbsolutePath())
                .setKeywordsScore(score)
                .setKeywordsThreshold(th)
                .setMaxActivePaths(4)
                .setNumTrailingBlanks(1)
                .build();
        kws = new KeywordSpotter(cfg);
        kwsStream = kws.createStream();
    }

    public synchronized boolean kwsLoaded() {
        return kws != null;
    }

    /** Feed 16 kHz mono samples; returns true once when the wake word is heard. */
    public synchronized boolean feedKws(float[] samples) {
        if (kws == null) return false;
        kwsStream.acceptWaveform(samples, SR);
        while (kws.isReady(kwsStream)) {
            kws.decode(kwsStream);
            String k = kws.getResult(kwsStream).getKeyword();
            if (k != null && k.length() > 0) {
                kws.reset(kwsStream);
                return true;
            }
        }
        return false;
    }

    /** Forget buffered audio (e.g. after the app itself spoke). */
    public synchronized void resetKws() {
        if (kws == null) return;
        kwsStream.release();
        kwsStream = kws.createStream();
    }

    public synchronized void releaseKws() {
        if (kwsStream != null) kwsStream.release();
        if (kws != null) kws.release();
        kwsStream = null;
        kws = null;
    }

    // ---------------- recognition ----------------

    public synchronized void loadAsr() throws Exception {
        if (asr != null) return;
        VadModelConfig vcfg = VadModelConfig.builder()
                .setSileroVadModelConfig(SileroVadModelConfig.builder()
                        .setModel(path("silero_vad.onnx"))
                        .setThreshold(0.5f)
                        .setMinSilenceDuration(0.5f)
                        .setMinSpeechDuration(0.25f)
                        .setMaxSpeechDuration(15f)
                        .setWindowSize(512)
                        .build())
                .setSampleRate(SR)
                .setNumThreads(1)
                .setDebug(false)
                .build();
        vad = new Vad(vcfg);
        OfflineModelConfig m = OfflineModelConfig.builder()
                .setSenseVoice(OfflineSenseVoiceModelConfig.builder()
                        .setModel(path("asr/model.onnx"))
                        .setLanguage("auto")
                        .setInverseTextNormalization(true)
                        .build())
                .setTokens(path("asr/tokens.txt"))
                .setNumThreads(threads)
                .setProvider("cpu")
                .setDebug(false)
                .build();
        asr = new OfflineRecognizer(OfflineRecognizerConfig.builder()
                .setFeatureConfig(FeatureConfig.builder().setSampleRate(SR).setFeatureDim(80).build())
                .setOfflineModelConfig(m)
                .setDecodingMethod("greedy_search")
                .build());
    }

    public synchronized boolean asrLoaded() {
        return asr != null;
    }

    public synchronized String recognize(float[] samples) {
        if (asr == null || samples == null || samples.length < SR / 5) return "";
        OfflineStream st = asr.createStream();
        st.acceptWaveform(samples, SR);
        asr.decode(st);
        String t = asr.getResult(st).getText();
        st.release();
        return t == null ? "" : t.trim();
    }

    /** Collects one spoken utterance using the VAD. */
    public class Capture {
        static final int WIN = 512;
        final ArrayList<float[]> segs = new ArrayList<float[]>();
        final float[] win = new float[WIN];
        int winFill;
        long fed;              // samples fed so far
        long lastVoice = -1;   // sample index when speech was last detected
        final long noSpeechLimit, maxLen, endSilence;

        /** waits up to noSpeechSec for speech to start; stops after endSilenceSec of silence or maxSec total. */
        Capture(double noSpeechSec, double endSilenceSec, double maxSec) {
            noSpeechLimit = (long) (noSpeechSec * SR);
            endSilence = (long) (endSilenceSec * SR);
            maxLen = (long) (maxSec * SR);
            synchronized (SpeechCore.this) {
                vad.reset();
            }
        }

        public static final int MORE = 0, DONE = 1, NOTHING = 2;

        public int feed(float[] samples) {
            synchronized (SpeechCore.this) {
                for (float v : samples) {
                    win[winFill++] = v;
                    if (winFill == WIN) {
                        vad.acceptWaveform(win.clone());
                        winFill = 0;
                        if (vad.isSpeechDetected()) lastVoice = fed;
                        drain();
                    }
                    fed++;
                }
            }
            if (lastVoice < 0 && segs.isEmpty()) return fed > noSpeechLimit ? NOTHING : MORE;
            if (fed > maxLen) return DONE;
            long silent = fed - Math.max(lastVoice, 0);
            return (!segs.isEmpty() && silent > endSilence) ? DONE : MORE;
        }

        public boolean heardSpeech() {
            return lastVoice >= 0 || !segs.isEmpty();
        }

        void drain() {
            while (!vad.empty()) {
                SpeechSegment sg = vad.front();
                segs.add(sg.getSamples());
                vad.pop();
            }
        }

        /** All speech collected (flushes the VAD). */
        public float[] audio() {
            synchronized (SpeechCore.this) {
                vad.flush();
                drain();
                vad.reset();
            }
            int n = 0;
            for (float[] s : segs) n += s.length;
            float[] out = new float[n];
            int o = 0;
            for (float[] s : segs) {
                System.arraycopy(s, 0, out, o, s.length);
                o += s.length;
            }
            return out;
        }
    }

    public Capture newCapture(double noSpeechSec, double endSilenceSec, double maxSec) {
        return new Capture(noSpeechSec, endSilenceSec, maxSec);
    }

    public synchronized void release() {
        releaseKws();
        if (asr != null) asr.release();
        if (vad != null) vad.release();
        asr = null;
        vad = null;
    }

    String path(String rel) {
        return new File(root, rel).getAbsolutePath();
    }
}
