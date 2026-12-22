package com.freefall.agent;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * The phone's "hands and eyes": reads the UI tree, takes screenshots, performs gestures,
 * and shows the floating status bar. Newer APIs (API 24/30) are called by reflection.
 */
public class AgentService extends AccessibilityService {
    public static volatile AgentService instance;

    final Handler main = new Handler(Looper.getMainLooper());
    TextToSpeech tts;
    boolean ttsReady;

    // ---------------- lifecycle ----------------

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        KeepAlive.installCrashLogger(this);
        instance = this;
        try {
            tts = new TextToSpeech(this, new TextToSpeech.OnInitListener() {
                @Override
                public void onInit(int status) {
                    if (status == TextToSpeech.SUCCESS) {
                        tts.setLanguage(new Locale("ru", "RU"));
                        tts.setSpeechRate(1.08f);
                        tts.setPitch(1.0f);
                        ttsReady = true;
                    }
                }
            });
        } catch (Throwable ignored) {
        }
        Bus.state();
    }

    // ---------------- transient feedback (toasts, popups) ----------------

    final ArrayList<String> feedback = new ArrayList<String>();
    volatile long lastEventAt;
    volatile Screen last;

    /**
     * Wait until the UI has been quiet (no window/content change events) for quietMs,
     * but at least minMs and at most maxMs. Replaces fixed sleeps.
     */
    public void waitForIdle(long minMs, long quietMs, long maxMs) {
        long start = android.os.SystemClock.uptimeMillis();
        sleep(minMs);
        while (true) {
            long now = android.os.SystemClock.uptimeMillis();
            if (now - start >= maxMs) return;
            if (now - lastEventAt >= quietMs) return;
            sleep(12);
        }
    }

    /** The most recent observed screen (label resolution may have refreshed it). */
    public Screen lastScreen(Screen fallback) {
        Screen l = last;
        return l != null ? l : fallback;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        try {
            CharSequence pk = e.getPackageName();
            if (pk != null && pk.toString().equals(getPackageName())) return;
            int t = e.getEventType();
            if (t == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                lastEventAt = android.os.SystemClock.uptimeMillis();
            if (Agent.current == null) return;
            if (t == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED) {
                if (e.getParcelableData() instanceof android.app.Notification) return; // real notifications
                addFeedback(eventText(e));                                          // toasts
            } else if (t == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                CharSequence cn = e.getClassName();
                String c = cn == null ? "" : cn.toString();
                if (c.contains("Toast") || c.contains("Dialog") || c.contains("Snackbar") || c.contains("Popup"))
                    addFeedback(eventText(e));
            }
        } catch (Throwable ignored) {
        }
    }

    static String eventText(AccessibilityEvent e) {
        StringBuilder sb = new StringBuilder();
        for (CharSequence cs : e.getText()) {
            if (cs == null) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(cs);
        }
        if (sb.length() == 0 && e.getContentDescription() != null) sb.append(e.getContentDescription());
        return sb.toString();
    }

    void addFeedback(String s) {
        if (s == null) return;
        s = Ui.cut(s, 50);
        if (s.length() < 2) return;
        synchronized (feedback) {
            if (!feedback.contains(s)) feedback.add(s);
            while (feedback.size() > 6) feedback.remove(0);
        }
    }

    public String drainFeedback() {
        synchronized (feedback) {
            if (feedback.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (String f : feedback) {
                if (sb.length() > 0) sb.append(" / ");
                sb.append(f);
            }
            feedback.clear();
            return sb.toString();
        }
    }

    /** All short texts currently visible (all windows), used to spot in-app toasts right after a tap. */
    public java.util.HashSet<String> visibleTexts() {
        java.util.HashSet<String> out = new java.util.HashSet<String>();
        try {
            List<AccessibilityWindowInfo> ws = getWindows();
            for (AccessibilityWindowInfo w : ws) {
                if (w.getType() == AccessibilityWindowInfo.TYPE_SYSTEM) continue; // status bar: clock, network speed
                AccessibilityNodeInfo r = w.getRoot();
                String rp = r == null ? "" : String.valueOf(r.getPackageName());
                if (r != null && !getPackageName().equals(rp) && !"com.android.systemui".equals(rp)) collectAll(r, out, 0);
            }
        } catch (Throwable ignored) {
        }
        if (out.isEmpty()) {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null) collectAll(r, out, 0);
        }
        return out;
    }

    static void collectAll(AccessibilityNodeInfo n, java.util.HashSet<String> out, int depth) {
        if (n == null || depth > 50 || out.size() > 500) return;
        if (!n.isVisibleToUser()) return;
        String l = label(n);
        if (l.length() >= 2) out.add(l);
        for (int i = 0; i < n.getChildCount(); i++) collectAll(n.getChild(i), out, depth + 1);
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        cleanup();
        super.onDestroy();
    }

    void cleanup() {
        Agent.stopAll();
        instance = null;
        removeOverlay();
        if (tts != null) {
            try { tts.shutdown(); } catch (Throwable ignored) { }
            tts = null;
        }
        Bus.state();
    }

    public void speak(String s) {
        if (Prefs.tts(this) || WakeService.isRunning()) speakAlways(s);
    }

    /** Speak even if voice replies are switched off (used for direct answers to voice commands). */
    public void speakAlways(String s) {
        if (tts != null && ttsReady) {
            tts.speak(s, TextToSpeech.QUEUE_FLUSH, null, "ff");
        }
    }

    public boolean isSpeaking() {
        try {
            return tts != null && ttsReady && tts.isSpeaking();
        } catch (Throwable t) {
            return false;
        }
    }

    // ---------------- observation ----------------

    public static class El {
        public int id;
        public Rect r;
        public AccessibilityNodeInfo node;
    }

    public static class Screen {
        public int sw, sh;          // real screen size
        public int w, h;            // size of the coordinate space given to the model
        public float scale;         // model coords = screen coords * scale
        public Bitmap shot;
        public String b64;
        public String shotNote = "";
        public String pkg = "";
        public String appLabel = "";
        public String elements = "";
        public ArrayList<El> els = new ArrayList<El>();
        public boolean keyboardUp;

        public El find(int id) {
            for (El e : els) if (e.id == id) return e;
            return null;
        }
    }

    public Screen observe(boolean wantShot) {
        Screen sc = new Screen();
        DisplayMetrics dm = new DisplayMetrics();
        ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(dm);
        sc.sw = dm.widthPixels;
        sc.sh = dm.heightPixels;

        Bitmap full = null;
        if (wantShot) {
            setOverlayVisible(false);
            // setOverlayVisible already waits for the UI thread; two display frames are enough here.
            try {
                full = capture();
            } catch (Exception e) {
                sc.shotNote = "Не удалось сделать снимок экрана: " + e.getMessage();
            } finally {
                setOverlayVisible(true);
            }
            if (full != null) {
                sc.sw = full.getWidth();
                sc.sh = full.getHeight();
            }
        }
        // Keep screenshots compact on both portrait and landscape screens.
        // The previous min-dimension rule left wide screens at full 1280+ px.
        sc.scale = Math.min(1f, 1100f / Math.max(sc.sw, sc.sh));
        sc.w = Math.round(sc.sw * sc.scale);
        sc.h = Math.round(sc.sh * sc.scale);
        if (full != null) {
            Bitmap sm = Bitmap.createScaledBitmap(full, sc.w, sc.h, true);
            if (sm != full) full.recycle();
            sc.shot = sm;
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            sm.compress(Bitmap.CompressFormat.JPEG, 62, bo);
            sc.b64 = Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
        }
        dumpNodes(sc);
        sc.keyboardUp = imeConnectionQuick() != null;
        last = sc;
        return sc;
    }

    /** Blocking screenshot via AccessibilityService.takeScreenshot (API 30+). */
    Bitmap capture() throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            final Object[] out = new Object[1];
            final CountDownLatch latch = new CountDownLatch(1);
            final Class<?> cbClass = Class.forName("android.accessibilityservice.AccessibilityService$TakeScreenshotCallback");
            Object cb = Proxy.newProxyInstance(cbClass.getClassLoader(), new Class<?>[]{cbClass}, new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    String n = method.getName();
                    if (method.getDeclaringClass() == Object.class) {
                        if (n.equals("hashCode")) return System.identityHashCode(proxy);
                        if (n.equals("equals")) return proxy == args[0];
                        return "ScreenshotCallback";
                    }
                    if (n.equals("onSuccess")) {
                        try {
                            Object res = args[0];
                            Object hb = res.getClass().getMethod("getHardwareBuffer").invoke(res);
                            Object cs = res.getClass().getMethod("getColorSpace").invoke(res);
                            Class<?> hbClass = Class.forName("android.hardware.HardwareBuffer");
                            Class<?> csClass = Class.forName("android.graphics.ColorSpace");
                            Method wrap = Bitmap.class.getMethod("wrapHardwareBuffer", hbClass, csClass);
                            Bitmap hw = (Bitmap) wrap.invoke(null, hb, cs);
                            Bitmap soft = hw.copy(Bitmap.Config.ARGB_8888, false);
                            hw.recycle();
                            hbClass.getMethod("close").invoke(hb);
                            out[0] = soft;
                        } catch (Throwable t) {
                            out[0] = new Exception("Ошибка обработки снимка экрана: " + t);
                        }
                    } else if (n.equals("onFailure")) {
                        out[0] = Integer.valueOf(args != null && args.length > 0 ? ((Number) args[0]).intValue() : -1);
                    }
                    latch.countDown();
                    return null;
                }
            });
            Executor direct = new Executor() {
                @Override
                public void execute(Runnable r) {
                    r.run();
                }
            };
            Method m = AccessibilityService.class.getMethod("takeScreenshot", int.class, Executor.class, cbClass);
            m.invoke(this, 0, direct, cb);
            if (!latch.await(6, TimeUnit.SECONDS)) {
                last = new Exception("Истекло время ожидания снимка экрана");
                continue;
            }
            if (out[0] instanceof Bitmap) return (Bitmap) out[0];
            if (out[0] instanceof Integer) {
                int code = (Integer) out[0];
                if (code == 3) { // interval too short
                    sleep(450);
                    last = new Exception("Слишком частые запросы снимка экрана");
                    continue;
                }
                if (code == 5) throw new Exception("Эта страница запрещает снимки экрана (например, оплата или ввод пароля)");
                throw new Exception("Система отклонила снимок экрана, код ошибки " + code);
            }
            if (out[0] instanceof Exception) throw (Exception) out[0];
        }
        throw last != null ? last : new Exception("Не удалось сделать снимок экрана");
    }

    void dumpNodes(Screen sc) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) {
            try {
                for (AccessibilityWindowInfo w : getWindows()) {
                    if (w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        root = w.getRoot();
                        if (root != null) break;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (root == null) {
            sc.elements = "(Не удалось прочитать элементы интерфейса — используйте снимок экрана)";
            return;
        }
        CharSequence pk = root.getPackageName();
        sc.pkg = pk == null ? "" : pk.toString();
        sc.appLabel = labelOf(sc.pkg);
        StringBuilder sb = new StringBuilder();
        walk(root, sc, sb, 0, false);
        if (sc.els.isEmpty()) sb.append("(Нет распознаваемых элементов — используйте снимок экрана)");
        sc.elements = sb.toString();
    }

    void walk(AccessibilityNodeInfo n, Screen sc, StringBuilder sb, int depth, boolean insideLabeled) {
        if (n == null || depth > 60 || sc.els.size() >= 180) return;
        if (!n.isVisibleToUser()) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        boolean clickable = n.isClickable() || n.isLongClickable();
        boolean edit = n.isEditable();
        boolean scroll = n.isScrollable();
        boolean check = n.isCheckable();
        AccessibilityNodeInfo.RangeInfo range = n.getRangeInfo();
        boolean interactive = clickable || edit || scroll || check || range != null;
        String own = label(n);
        boolean visible = r.intersect(0, 0, sc.sw, sc.sh) && r.width() > 2 && r.height() > 2;
        boolean include = visible && (interactive || (!insideLabeled && own.length() > 0));
        boolean labeledHere = false;
        if (include) {
            String lbl = own;
            if (lbl.length() == 0 && (clickable || check) && !scroll) lbl = childText(n);
            El e = new El();
            e.id = sc.els.size() + 1;
            e.r = r;
            e.node = n;
            sc.els.add(e);
            CharSequence cn = n.getClassName();
            String cls = cn == null ? "View" : cn.toString();
            cls = cls.substring(cls.lastIndexOf('.') + 1);
            int cx = Math.round(r.centerX() * sc.scale), cy = Math.round(r.centerY() * sc.scale);
            sb.append('[').append(e.id).append("] ").append(cls);
            if (lbl.length() > 0) sb.append(" \"").append(lbl).append('"');
            sb.append(" (").append(cx).append(',').append(cy).append(')');
            StringBuilder f = new StringBuilder();
            if (clickable) f.append("Можно нажать ");
            if (edit) f.append("Поле ввода ");
            if (scroll) f.append("Можно прокручивать ");
            if (check) f.append(n.isChecked() ? "Отмечено " : "Не отмечено ");
            if (range != null) f.append("Ползунок, значение=").append(fmt(range.getCurrent()))
                    .append(" диапазон=").append(fmt(range.getMin())).append('~').append(fmt(range.getMax())).append(' ');
            if (n.isSelected()) f.append("Выбрано ");
            if (n.isFocused()) f.append("В фокусе ");
            if (!n.isEnabled()) f.append("Недоступно ");
            if (f.length() > 0) sb.append(" [").append(f.toString().trim()).append(']');
            sb.append('\n');
            labeledHere = clickable && lbl.length() > 0;
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            walk(c, sc, sb, depth + 1, insideLabeled || labeledHere);
        }
    }

    static String fmt(float v) {
        return v == Math.round(v) ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.2f", v);
    }

    static String label(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        String s = t == null ? "" : t.toString();
        if (s.trim().length() == 0) {
            CharSequence d = n.getContentDescription();
            s = d == null ? "" : d.toString();
        }
        return Ui.cut(s, 40).replace('"', '\'');
    }

    static String childText(AccessibilityNodeInfo n) {
        StringBuilder sb = new StringBuilder();
        collectText(n, sb, 0);
        return Ui.cut(sb.toString(), 40).replace('"', '\'');
    }

    static void collectText(AccessibilityNodeInfo n, StringBuilder sb, int depth) {
        if (n == null || depth > 6 || sb.length() > 40) return;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            String l = label(c);
            if (l.length() > 0) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(l);
            }
            collectText(c, sb, depth + 1);
        }
    }

    String labelOf(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    // ---------------- actions ----------------

    public String execute(JSONObject a, Screen sc) {
        String act = a.optString("action", "");
        try {
            switch (act) {
                case "tap":
                case "click": {
                    float[] p = point(a, sc);
                    if (p == null) return "Ошибка: нет номера элемента или координат x/y";
                    if (tap(p[0], p[1])) return "Нажато";
                    El e = sc.find(a.optInt("element", -1));
                    if (e != null && e.node != null && e.node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                        return "Нажато через спец. возможности";
                    return "Не удалось нажать";
                }
                case "long_press": {
                    float[] p = point(a, sc);
                    if (p == null) return "Ошибка: нет номера элемента или координат x/y";
                    Path path = new Path();
                    path.moveTo(p[0], p[1]);
                    path.lineTo(p[0], p[1]);
                    return gesture(path, 900) ? "Долгое нажатие выполнено" : "Не удалось выполнить долгое нажатие";
                }
                case "hold": {
                    float[] p = point(a, sc);
                    if (p == null) return "Ошибка: для hold нужны координаты x/y или номер элемента";
                    long ms = Math.max(100, Math.min(3000, a.optLong("ms", 1000)));
                    Path path = new Path();
                    path.moveTo(p[0], p[1]);
                    path.lineTo(p[0], p[1]);
                    return gesture(path, ms) ? "Удержание выполнено (" + ms + " мс)" : "Не удалось удерживать нажатие";
                }
                case "type":
                    return typeText(a, sc);
                case "set_value":
                    return setValue(a, sc);
                case "swipe": {
                    float s = sc.scale;
                    float x1 = clampX(a.optDouble("x1", 0) / s, sc), y1 = clampY(a.optDouble("y1", 0) / s, sc);
                    float x2 = clampX(a.optDouble("x2", 0) / s, sc), y2 = clampY(a.optDouble("y2", 0) / s, sc);
                    long ms = Math.max(80, Math.min(3000, a.optLong("ms", 350)));
                    return swipe(x1, y1, x2, y2, ms) ? "Проведено свайпом" : "Не удалось выполнить свайп";
                }
                case "scroll":
                    return scroll(a, sc);
                case "open_app":
                    return openApp(a.optString("name", a.optString("app", "")));
                case "back":
                    return performGlobalAction(GLOBAL_ACTION_BACK) ? "Возврат выполнен" : "Не удалось вернуться";
                case "home":
                    return performGlobalAction(GLOBAL_ACTION_HOME) ? "Открыт главный экран" : "Не удалось открыть главный экран";
                case "recents":
                    return performGlobalAction(GLOBAL_ACTION_RECENTS) ? "Открыт список последних приложений" : "Не удалось открыть список приложений";
                case "notifications":
                    return performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ? "Открыта панель уведомлений" : "Не удалось открыть уведомления";
                case "wait": {
                    double sec = Math.max(0.25, Math.min(3, a.optDouble("seconds", 1)));
                    sleep((long) (sec * 1000));
                    return "Подождал " + sec + " сек.";
                }
                default:
                    return "Неизвестное действие: " + act;
            }
        } catch (Exception e) {
            return "Ошибка выполнения: " + e.getMessage();
        }
    }

    float clampX(double x, Screen sc) { return (float) Math.max(1, Math.min(sc.sw - 2, x)); }
    float clampY(double y, Screen sc) { return (float) Math.max(1, Math.min(sc.sh - 2, y)); }

    float[] point(JSONObject a, Screen sc) {
        if (a.has("element")) {
            El e = sc.find(a.optInt("element", -1));
            if (e != null) return new float[]{e.r.exactCenterX(), e.r.exactCenterY()};
        }
        if (a.has("x") && a.has("y")) {
            return new float[]{clampX(a.optDouble("x") / sc.scale, sc), clampY(a.optDouble("y") / sc.scale, sc)};
        }
        return null;
    }

    /** Accessibility click on the element (or its nearest clickable parent). Returns null if impossible. */
    public String clickNode(El e) {
        if (e == null || e.node == null) return null;
        AccessibilityNodeInfo n = e.node;
        n.refresh();
        for (int i = 0; i < 6 && n != null; i++) {
            if (n.isClickable()) return n.performAction(AccessibilityNodeInfo.ACTION_CLICK) ? "ok" : null;
            n = n.getParent();
        }
        return null;
    }

    public boolean tap(float x, float y) {
        Path p = new Path();
        p.moveTo(x, y);
        p.lineTo(x, y);
        return gesture(p, 60);
    }

    public boolean swipe(float x1, float y1, float x2, float y2, long ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return gesture(p, ms);
    }

    /** dispatchGesture via reflection (API 24). */
    boolean gesture(Path path, long durationMs) {
        setOverlayVisible(false);
        try {
            Class<?> sdC = Class.forName("android.accessibilityservice.GestureDescription$StrokeDescription");
            Constructor<?> sdCons = sdC.getConstructor(Path.class, long.class, long.class);
            Object stroke = sdCons.newInstance(path, 0L, durationMs);
            Class<?> bC = Class.forName("android.accessibilityservice.GestureDescription$Builder");
            Object b = bC.newInstance();
            bC.getMethod("addStroke", sdC).invoke(b, stroke);
            Object g = bC.getMethod("build").invoke(b);
            Class<?> gC = Class.forName("android.accessibilityservice.GestureDescription");
            Class<?> cbC = Class.forName("android.accessibilityservice.AccessibilityService$GestureResultCallback");
            Method m = AccessibilityService.class.getMethod("dispatchGesture", gC, cbC, Handler.class);
            boolean ok = (Boolean) m.invoke(this, g, null, null);
            sleep(durationMs + 60);
            return ok;
        } catch (Throwable t) {
            return false;
        } finally {
            setOverlayVisible(true);
        }
    }

    String scroll(JSONObject a, Screen sc) {
        String dir = a.optString("direction", "down");
        Rect r = null;
        El e = a.has("element") ? sc.find(a.optInt("element", -1)) : null;
        if (e != null) r = e.r;
        if (r == null || r.height() < 200) r = new Rect(0, sc.sh / 6, sc.sw, sc.sh * 5 / 6);
        float cx = r.exactCenterX(), cy = r.exactCenterY();
        float dy = r.height() * 0.32f, dx = r.width() * 0.35f;
        boolean ok;
        switch (dir) {
            case "up":
                ok = swipe(cx, cy - dy, cx, cy + dy, 400);
                break;
            case "left":
                ok = swipe(cx - dx, cy, cx + dx, cy, 350);
                break;
            case "right":
                ok = swipe(cx + dx, cy, cx - dx, cy, 350);
                break;
            default:
                dir = "down";
                ok = swipe(cx, cy + dy, cx, cy - dy, 400);
        }
        return ok ? "Прокрутка выполнена (" + dir + "）" : "Не удалось прокрутить";
    }

    /** Set a slider/SeekBar to a value: accessibility SET_PROGRESS first, else drag to the proportional position. */
    String setValue(JSONObject a, Screen sc) {
        El e = sc.find(a.optInt("element", -1));
        if (e == null || e.node == null) return "Ошибка: set_value требует номер элемента-ползунка";
        double target = a.optDouble("value", Double.NaN);
        if (Double.isNaN(target)) return "Ошибка: не указано значение";
        e.node.refresh();
        AccessibilityNodeInfo.RangeInfo ri = e.node.getRangeInfo();
        try {
            Object act = AccessibilityNodeInfo.AccessibilityAction.class.getField("ACTION_SET_PROGRESS").get(null);
            int id = ((AccessibilityNodeInfo.AccessibilityAction) act).getId();
            Bundle b = new Bundle();
            b.putFloat("android.view.accessibility.action.ARGUMENT_PROGRESS_VALUE", (float) target);
            if (e.node.performAction(id, b)) {
                sleep(300);
                e.node.refresh();
                AccessibilityNodeInfo.RangeInfo after = e.node.getRangeInfo();
                return "Установлено значение " + fmt((float) target) + (after != null ? " (текущее значение: " + fmt(after.getCurrent()) + ")" : "");
            }
        } catch (Throwable ignored) {
        }
        if (ri == null || ri.getMax() <= ri.getMin()) return "Ошибка: этому элементу нельзя задать значение напрямую — используйте свайп";
        float frac = (float) Math.max(0, Math.min(1, (target - ri.getMin()) / (ri.getMax() - ri.getMin())));
        Rect r = e.r;
        boolean vertical = r.height() > r.width();
        float pad = 0.04f;
        float f = pad + frac * (1 - 2 * pad);
        boolean ok = vertical
                ? tap(r.exactCenterX(), r.bottom - f * r.height())
                : tap(r.left + f * r.width(), r.exactCenterY());
        return ok ? "Ползунок установлен примерно на " + Math.round(frac * 100) + "%" : "Не удалось установить значение";
    }

    String typeText(JSONObject a, Screen sc) {
        String text = a.optString("text", "");
        if (text.length() == 0) return "Ошибка: нечего вводить";
        AccessibilityNodeInfo target = null;
        El e = a.has("element") ? sc.find(a.optInt("element", -1)) : null;
        if (e != null && e.node != null) {
            e.node.refresh();
            target = editableIn(e.node, 0);
        }
        if (target == null) target = findEditable();
        if (target == null && e != null) {          // tap what the model pointed at, then look again
            tap(e.r.exactCenterX(), e.r.exactCenterY());
            sleep(600);
            target = findEditable();
        }
        if (target == null) {
            // Some apps (e.g. WeChat) don't report their chat box as an input field at all.
            // If a keyboard is up, type straight into whatever has the cursor.
            if (imeCommit(text)) {
                sleep(300);
                String around = imeSurrounding();
                String r = "Введено «" + Ui.cut(text, 30) + "» (ввод с клавиатуры; проверьте по снимку экрана, что текст появился)";
                if (around != null && around.contains(text)) r = "Введено «" + Ui.cut(text, 30) + "» (ввод с клавиатуры подтверждён)";
                if (a.optBoolean("enter", false)) r += imeKeyEnter() ? " и нажата клавиша Enter" : "";
                return r;
            }
            return "Ошибка: поле ввода не найдено и клавиатура не открылась. Если видишь кнопку голосового ввода, переключи клавиатуру в текстовый режим. Иначе нажми поле ввода, дождись появления клавиатуры и повтори команду.";
        }

        // Give it real focus (some apps such as WeChat only accept input once the keyboard is up).
        if (!target.isFocused()) {
            Rect r = new Rect();
            target.getBoundsInScreen(r);
            if (r.width() > 0 && r.height() > 0) {
                tap(r.exactCenterX(), r.exactCenterY());
                sleep(500);
                AccessibilityNodeInfo f = findEditable();
                if (f != null) target = f;
            }
        }
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS);

        String how = null;
        boolean unverified = false;

        // 1) type like a keyboard (Android 13+ accessibility input method). Works where apps block SET_TEXT.
        if (imeCommit(text)) {
            sleep(300);
            String around = imeSurrounding();
            if (contains(target, text) || (around != null && around.contains(text))) {
                how = "ввод с клавиатуры";
            } else if (around == null && !hasText(target)) {
                unverified = true; // the app hides the field's content from accessibility; can't check
                how = "ввод с клавиатуры";
            }
        }

        // 2) standard SET_TEXT
        if (how == null) {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            sleep(250);
            if (contains(target, text)) how = "прямой ввод";
        }

        // 3) clipboard + PASTE
        if (how == null) {
            putClipboard(text);
            sleep(150);
            AccessibilityNodeInfo f = findEditable();
            if (f != null) target = f;
            if (hasText(target)) { // replace whatever the field holds
                Bundle sel = new Bundle();
                sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0);
                sel.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, textOf(target).length());
                target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, sel);
            }
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            sleep(350);
            if (contains(target, text)) how = "вставка";
        }
        if (how == null) {
            return "Ошибка: поле не принимает автоматический ввод. Текст «" + Ui.cut(text, 20)
                    + "» скопировано в буфер обмена. Нажми и удерживай поле ввода, затем выбери «Вставить».";
        }
        String r = unverified
                ? "Введено «" + Ui.cut(text, 30) + "» (" + how + "; это приложение не позволяет прочитать поле ввода — проверь по снимку экрана, что текст появился)"
                : "Введено «" + Ui.cut(text, 30) + "» (" + how + "; текст проверен в поле ввода)";
        if (a.optBoolean("enter", false)) {
            sleep(250);
            r += (imeEnter(target) || imeKeyEnter()) ? " и нажата клавиша Enter/Поиск" : "; Enter не сработал — нажмите кнопку отправки/поиска на экране";
        }
        return r;
    }

    // ---- Android 13+ accessibility input method (types like a real keyboard) ----

    Object imeConnection() {
        try {
            Object im = AccessibilityService.class.getMethod("getInputMethod").invoke(this);
            if (im == null) return null;
            Class<?> imC = Class.forName("android.accessibilityservice.InputMethod");
            Method conn = imC.getMethod("getCurrentInputConnection");
            for (int i = 0; i < 12; i++) {
                Object ic = conn.invoke(im);
                if (ic != null) return ic;
                sleep(100);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** Non-blocking check for an active input connection (keyboard up with a cursor somewhere). */
    Object imeConnectionQuick() {
        try {
            Object im = AccessibilityService.class.getMethod("getInputMethod").invoke(this);
            if (im == null) return null;
            return Class.forName("android.accessibilityservice.InputMethod").getMethod("getCurrentInputConnection").invoke(im);
        } catch (Throwable t) {
            return null;
        }
    }

    static Class<?> aicClass() throws ClassNotFoundException {
        return Class.forName("android.accessibilityservice.InputMethod$AccessibilityInputConnection");
    }

    /** Replace the focused field's content with text, the way a keyboard would. */
    boolean imeCommit(String text) {
        try {
            Object ic = imeConnection();
            if (ic == null) return false;
            Class<?> c = aicClass();
            try {
                c.getMethod("performContextMenuAction", int.class).invoke(ic, android.R.id.selectAll);
            } catch (Throwable ignored) {
            }
            Class<?> ta = Class.forName("android.view.inputmethod.TextAttribute");
            c.getMethod("commitText", CharSequence.class, int.class, ta).invoke(ic, text, 1, null);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Text around the cursor as the input connection sees it, or null if unavailable. */
    String imeSurrounding() {
        try {
            Object ic = imeConnection();
            if (ic == null) return null;
            Object st = aicClass().getMethod("getSurroundingText", int.class, int.class, int.class).invoke(ic, 2000, 2000, 0);
            if (st == null) return null;
            Object t = st.getClass().getMethod("getText").invoke(st);
            return t == null ? null : t.toString();
        } catch (Throwable t) {
            return null;
        }
    }

    boolean imeKeyEnter() {
        try {
            Object ic = imeConnection();
            if (ic == null) return false;
            Method send = aicClass().getMethod("sendKeyEvent", android.view.KeyEvent.class);
            send.invoke(ic, new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER));
            send.invoke(ic, new android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER));
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    AccessibilityNodeInfo findEditable() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        AccessibilityNodeInfo f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (f != null && f.isEditable()) return f;
        return editableIn(root, 0);
    }

    static String textOf(AccessibilityNodeInfo n) {
        n.refresh();
        CharSequence t = n.getText();
        return t == null ? "" : t.toString();
    }

    static boolean hasText(AccessibilityNodeInfo n) {
        return textOf(n).length() > 0;
    }

    static boolean contains(AccessibilityNodeInfo n, String text) {
        String t = textOf(n);
        if (t.contains(text)) return true;
        String key = text.trim();
        return key.length() > 6 && t.contains(key.substring(0, 6));
    }

    void putClipboard(final String text) {
        final CountDownLatch l = new CountDownLatch(1);
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Freefall", text));
                } catch (Throwable ignored) {
                }
                l.countDown();
            }
        });
        try {
            l.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
    }

    static AccessibilityNodeInfo editableIn(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 30) return null;
        if (n.isEditable() && n.isVisibleToUser()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo r = editableIn(n.getChild(i), depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    static boolean imeEnter(AccessibilityNodeInfo n) {
        try {
            Object act = AccessibilityNodeInfo.AccessibilityAction.class.getField("ACTION_IME_ENTER").get(null);
            int id = ((AccessibilityNodeInfo.AccessibilityAction) act).getId();
            return n.performAction(id);
        } catch (Throwable t) {
            return false;
        }
    }

    // Russian speech spellings and common names mapped to launcher labels.
    static final String[][] ALIASES = {
            {"геометри деш", "geometry dash"}, {"геометри дэш", "geometry dash"},
            {"геометридаш", "geometry dash"}, {"geometry dash", "geometry dash"},
            {"майнкрафт", "minecraft"}, {"телеграм", "telegram"}, {"телега", "telegram"}, {"тг", "telegram"},
            {"ютуб", "youtube"}, {"дискорд", "discord"}, {"роблокс", "roblox"},
            {"стендофф", "standoff 2"}, {"стендофф 2", "standoff 2"},
            {"геншин", "genshin impact"}, {"геншин импакт", "genshin impact"},
            {"браузер", "browser"}, {"интернет", "browser"}, {"камера", "camera"},
            {"галерея", "gallery"}, {"настройки", "settings"}, {"плей маркет", "play store"},
            {"билибили", "bilibili"}, {"твиттер", "x"}, {"икс", "x"},
    };

    /** Launch Android's system Settings directly without asking the model to find its icon. */
    public String openSystemSettings() {
        try {
            Intent i = new Intent(android.provider.Settings.ACTION_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            long until = android.os.SystemClock.uptimeMillis() + 2500;
            while (android.os.SystemClock.uptimeMillis() < until) {
                sleep(100);
                AccessibilityNodeInfo r = getRootInActiveWindow();
                if (r != null) {
                    String pkg = String.valueOf(r.getPackageName());
                    if (pkg.equals("com.android.settings")) return "Открыты системные настройки";
                }
            }
            // Some Android skins use a different package; the launch intent was still accepted.
            return "Открыты системные настройки (проверьте экран)";
        } catch (Throwable t) {
            return "Не удалось открыть системные настройки: " + Ui.cut(String.valueOf(t.getMessage()), 120);
        }
    }

    String openApp(String name) {
        if (name == null || name.trim().length() == 0) return "Ошибка: не указано название приложения";
        String q = normalizeAppName(name);
        String alt = null;
        for (String[] al : ALIASES) {
            if (normalizeAppName(al[0]).equals(q)) { alt = normalizeAppName(al[1]); break; }
        }
        PackageManager pm = getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> list = pm.queryIntentActivities(i, 0);
        ResolveInfo best = null;
        int bestScore = 0;
        StringBuilder names = new StringBuilder();
        for (ResolveInfo ri : list) {
            if (ri == null || ri.activityInfo == null) continue;
            CharSequence label = ri.loadLabel(pm);
            String lab = label == null ? ri.activityInfo.packageName : label.toString();
            if (names.length() < 900) names.append(lab).append(", ");
            int s = Math.max(score(lab, ri.activityInfo.packageName, q),
                    alt == null ? 0 : score(lab, ri.activityInfo.packageName, alt));
            if (s > bestScore) {
                bestScore = s;
                best = ri;
            }
        }
        if (best == null) return "Не найдено приложение «" + name + "». Установленные приложения: " + names;
        Intent li = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(best.activityInfo.packageName, best.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        startActivity(li);
        String target = best.activityInfo.packageName;
        long until = android.os.SystemClock.uptimeMillis() + 3500;
        boolean up = false;
        while (android.os.SystemClock.uptimeMillis() < until) {
            sleep(120);
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null && target.equals(String.valueOf(r.getPackageName()))) { up = true; break; }
        }
        if (up) {
            waitForIdle(180, 260, 1100);
            return "Открыто «" + best.loadLabel(pm) + "」";
        }
        return "Попытался открыть «" + best.loadLabel(pm) + "». Если экран не изменится, запуск мог быть заблокирован системой — попробуй открыть приложение с главного экрана.";
    }

    static String normalizeAppName(String value) {
        if (value == null) return "";
        String q = value.toLowerCase(Locale.ROOT).trim().replace('ё', 'е');
        return q.replaceAll("[^\\p{L}\\p{N}]+", "");
    }

    static int score(String label, String pkg, String q) {
        String l = normalizeAppName(label);
        String p = normalizeAppName(pkg);
        if (q.length() == 0) return 0;
        if (l.equals(q)) return 120;
        if (l.contains(q)) return 95 - Math.min(25, l.length() - q.length());
        if (q.contains(l) && l.length() >= 4) return 75;
        if (p.contains(q) && q.length() >= 3) return 65;
        return 0;
    }

    static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ignored) {
        }
    }

    // ---------------- floating overlay ----------------

    LinearLayout ov;
    TextView ovText;
    TextView ovOpen;
    WindowManager.LayoutParams ovLp;

    void ensureOverlay() {
        if (ov != null) return;
        final WindowManager wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        ov = new LinearLayout(this);
        ov.setOrientation(LinearLayout.HORIZONTAL);
        ov.setGravity(Gravity.CENTER_VERTICAL);
        int p = Ui.dp(this, 2);
        ov.setPadding(Ui.dp(this, 10), p, Ui.dp(this, 3), p);
        ov.setBackground(Ui.roundStroke(0xF0121418, 0xFF33384A, Ui.dp(this, 1), Ui.dp(this, 16)));
        ov.setElevation(Ui.dp(this, 6));

        TextView dot = Ui.text(this, "●", 9, Ui.ACCENT);
        dot.setPadding(0, 0, Ui.dp(this, 6), 0);
        ov.addView(dot);

        ovText = Ui.text(this, "", 11, Ui.TEXT);
        ovText.setMaxWidth(Ui.dp(this, 170));
        ovText.setMaxLines(1);
        ovText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        ov.addView(ovText);

        ovOpen = Ui.button(this, "Открыть", Ui.CARD2, Ui.TEXT);
        ovOpen.setTextSize(10);
        ovOpen.setPadding(Ui.dp(this, 8), Ui.dp(this, 2), Ui.dp(this, 8), Ui.dp(this, 2));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.leftMargin = Ui.dp(this, 8);
        ov.addView(ovOpen, blp);
        ovOpen.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(AgentService.this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                startActivity(i);
            }
        });

        TextView stop = Ui.button(this, "Остановить", Ui.RED, 0xFFFFFFFF);
        stop.setTextSize(10);
        stop.setPadding(Ui.dp(this, 10), Ui.dp(this, 2), Ui.dp(this, 10), Ui.dp(this, 2));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.leftMargin = Ui.dp(this, 4);
        ov.addView(stop, slp);
        stop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Agent.stopAll();
                ovText.setText("Остановлено");
                hideOverlayLater(1200);
            }
        });

        // Height = status bar height, placed at the very top: it covers the clock/icons, not page content.
        int sbId = getResources().getIdentifier("status_bar_height", "dimen", "android");
        int sbH = sbId > 0 ? getResources().getDimensionPixelSize(sbId) : Ui.dp(this, 28);
        sbH = Math.max(Ui.dp(this, 24), Math.min(sbH, Ui.dp(this, 40)));
        ovLp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, sbH,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        ovLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        ovLp.y = 0;

        // drag the pill by its text
        ovText.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = ovLp.x;
                        startY = ovLp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        ovLp.x = startX + Math.round(e.getRawX() - downX);
                        ovLp.y = Math.max(0, startY + Math.round(e.getRawY() - downY));
                        try { wm.updateViewLayout(ov, ovLp); } catch (Throwable ignored) { }
                        return true;
                }
                return false;
            }
        });
        try {
            wm.addView(ov, ovLp);
        } catch (Throwable t) {
            ov = null;
        }
    }

    final Runnable hideRunnable = new Runnable() {
        @Override
        public void run() {
            removeOverlay();
        }
    };

    public void overlayStatus(final String s) {
        main.post(new Runnable() {
            @Override
            public void run() {
                main.removeCallbacks(hideRunnable);
                ensureOverlay();
                if (ov == null) return;
                ovText.setText(s);
                ovOpen.setText("Открыть");
                ovOpen.setBackground(Ui.round(Ui.CARD2, Ui.dp(AgentService.this, 20)));
            }
        });
    }

    public void overlayAsk(final String q) {
        main.post(new Runnable() {
            @Override
            public void run() {
                ensureOverlay();
                if (ov == null) return;
                ovText.setText("Нужен ваш ответ: " + q);
                ovOpen.setText("Ответить");
                ovOpen.setBackground(Ui.round(Ui.ACCENT, Ui.dp(AgentService.this, 20)));
            }
        });
    }

    public void hideOverlayLater(long ms) {
        main.removeCallbacks(hideRunnable);
        main.postDelayed(hideRunnable, ms);
    }

    void removeOverlay() {
        final LinearLayout v = ov;
        ov = null;
        if (v == null) return;
        main.post(new Runnable() {
            @Override
            public void run() {
                try {
                    ((WindowManager) getSystemService(WINDOW_SERVICE)).removeView(v);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    /** Synchronously hide/show the overlay so it never ends up in screenshots or under taps. */
    void setOverlayVisible(final boolean visible) {
        if (ov == null) return;
        Runnable apply = new Runnable() {
            @Override
            public void run() {
                if (ov == null || ovLp == null) return;
                ov.setVisibility(visible ? View.VISIBLE : View.GONE);
                // while hidden the window must not swallow the agent's taps, whatever size it still has
                if (visible) ovLp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                else ovLp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                try {
                    ((WindowManager) getSystemService(WINDOW_SERVICE)).updateViewLayout(ov, ovLp);
                } catch (Throwable ignored) {
                }
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run();
            return;
        }
        final CountDownLatch l = new CountDownLatch(1);
        final Runnable r = apply;
        main.post(new Runnable() {
            @Override
            public void run() {
                r.run();
                l.countDown();
            }
        });
        try {
            l.await(1, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
        }
        if (!visible) sleep(34); // allow two display frames for the overlay to disappear
    }
}
