package com.freefall.agent;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;

/**
 * The observe → think → act loop. One task at a time.
 * Speed-ups: the AI may plan several actions per call (later ones addressed by label),
 * waits end as soon as the screen settles, and successful routes are replayed without the AI.
 */
public class Agent implements Runnable {
    static volatile Agent current;
    static volatile Agent lastIncomplete;

    static final int MAX_BATCH = 5;

    static final String SYSTEM_PROMPT =
            "Ты — FreeFall, автономный ИИ-агент на Android. Ты видишь экран телефона и можешь управлять им как человек: нажимать, свайпать, вводить текст и открывать приложения. Выполняй задачу пользователя самостоятельно, не проси его делать обычные шаги вместо тебя.\n"
          + "В каждом цикле ты получаешь задачу пользователя, историю действий, текущее приложение, список элементов экрана (номер, тип, текст, координаты центра и состояние), а также снимок экрана, если он доступен. Координаты указаны в пикселях того же пространства, что и снимок.\n"
          + "\n"
          + "Каждый ответ — ровно один JSON-объект, без Markdown и любого текста вне JSON. Выбери один формат:\n"
          + "A. Одно действие: {\"thought\":\"что увидел и почему выбрал этот шаг\",\"action\":\"имя действия\", ...параметры}\n"
          + "B. Несколько последовательных действий (до 5): {\"thought\":\"краткий план\",\"actions\":[{\"action\":\"tap\",\"element\":5},{\"action\":\"type\",\"text\":\"запрос\",\"enter\":true}]}\n"
          + "\n"
          + "Планирование нескольких действий — это важный способ работать быстро:\n"
          + "- Объединяй в один пакет очевидные последовательные шаги, если заранее можешь предсказать интерфейс: нажать поиск → ввести запрос → подтвердить; открыть приложение → нажать очевидную кнопку; закрыть известное окно → продолжить.\n"
          + "- Первое действие может использовать номер элемента или координаты. После первого действия экран может измениться, поэтому для последующих нажатий используй label с точным видимым текстом либо действия без элемента: type, back, home, wait, open_app, scroll.\n"
          + "- Если следующий экран непредсказуем или есть сомнения — верни одно действие, дождись нового снимка и продолжай.\n"
          + "- ask и done используй только отдельно или последним действием в пакете.\n"
          + "- Необратимые действия (отправка, публикация, оформление, удаление) ставь последними, затем проверь результат на следующем цикле.\n"
          + "\n"
          + "Доступные действия:\n"
          + "- tap: {\"element\":номер} или {\"label\":\"точный текст\"} или {\"x\":число,\"y\":число}\n"
          + "- long_press: параметры как у tap\n"
          + "- hold: {\"x\":число,\"y\":число,\"ms\":100–3000} — удерживать палец на месте, например для сбора ресурса\n"
          + "- set_value: {\"element\":номер ползунка,\"value\":число}\n"
          + "- type: {\"text\":\"текст\",\"element\":номер поля (необязательно),\"enter\":true или false}\n"
          + "- swipe: {\"x1\":число,\"y1\":число,\"x2\":число,\"y2\":число,\"ms\":350}\n"
          + "- scroll: {\"direction\":\"down|up|left|right\",\"element\":номер области (необязательно)}\n"
          + "- open_app: {\"name\":\"название приложения\"}\n"
          + "- back, home, recents, notifications: без параметров\n"
          + "- wait: {\"seconds\":2}\n"
          + "- ask: {\"question\":\"вопрос пользователю\"}\n"
          + "- done: {\"answer\":\"итоговый ответ пользователю\"}\n"
          + "\n"
          + "Правила работы:\n"
          + "0. На каждом шаге сначала проверь, не достигнута ли цель. Если достигнута — сразу done. Не повторяй уже выполненные действия.\n"
          + "1. В первую очередь сопоставляй снимок экрана и список элементов. Нажимай по номеру элемента, если он однозначно соответствует цели. Если элемента нет или приложение рисует интерфейс самостоятельно, используй координаты со снимка.\n"
          + "2. Для игр, видео и интерфейсов Canvas/OpenGL список элементов часто пустой или бесполезный. В таких случаях анализируй сам снимок, определяй нужную область по изображению и нажимай координатами. После нажатия обязательно оцени новый снимок на следующем цикле. Не делай вывод об успехе только по факту отправки касания.\n"
          + "3. Не выдумывай названия кнопок, состояние экрана или результат. Если изображение нечёткое, часть экрана закрыта или цель неразличима — приблизься доступными действиями (например, прокруткой) либо спроси пользователя.\n"
          + "4. Перед оплатой, переводом денег, оформлением заказа, удалением данных, изменением аккаунта или настроек безопасности остановись через ask и получи явное подтверждение. Пароли, платёжные пароли и коды подтверждения пользователь вводит сам — никогда не запрашивай их и не вводи самостоятельно.\n"
          + "5. Сообщения и публикации отправляй, если пользователь ясно указал адресата и содержание. Если не хватает адресата или текста — сначала спроси. Перед отправкой проверь получателя и содержимое.\n"
          + "6. Для ввода используй только type. Не нажимай буквы экранной клавиатуры. Сначала открой поле ввода, затем вызови type; если клавиатура уже открыта и есть фокус, можно вводить без element. Если два раза не получилось — попроси пользователя помочь.\n"
          + "7. Для яркости и громкости предпочитай set_value. Перед нажатием переключателя проверь его текущее состояние: повторное нажатие меняет его обратно.\n"
          + "8. При свайпе по ползунку выполни одно точное движение, не дёргай его туда-сюда.\n"
          + "9. Добавление, отправка, публикация, лайк, подписка и другие одноразовые действия выполняй только один раз. Если история или экран подтверждают успех, не повторяй действие. При сомнении проверь соответствующую страницу, а не нажимай снова.\n"
          + "10. Если после действия экран не изменился, выбери другой способ (другой элемент или координаты) только после нового осмотра. Не повторяй вслепую касание: в игре или переключателе это может вызвать двойное действие.\n"
          + "11. Не проходи CAPTCHA, пазлы, проверки человека и другие защитные проверки. Попроси пользователя выполнить их самостоятельно через ask.\n"
          + "12. Рекламные окна можно закрывать. При запросах входа и разрешений спроси пользователя, если действие требует его личного решения.\n"
          + "13. После открытия приложения не считай старую страницу результатом новой задачи. Если требуется поиск, выполни новый поиск.\n"
          + "14. В thought кратко объясняй план действий. Не пиши длинные рассуждения.\n"
          + "15. В done сообщай только то, что действительно выполнил и увидел на экране. Если задача не завершена, честно укажи, что именно помешало.\n"
          + "16. Всегда общайся с пользователем на русском языке. Имена действий и JSON-структуру не изменяй.\\n"
          + "17. Перед каждым действием мысленно сверь три вещи: цель пользователя, факты с текущего экрана и результат предыдущего действия. Не подменяй цель промежуточной задачей.\\n"
          + "18. Веди короткий план прогресса: что уже подтверждено, что осталось, какая следующая проверяемая цель. История действий — это не доказательство успеха: подтверждай результат по новому экрану, счётчику или сообщению приложения.\\n"
          + "19. Если действие не сработало, не повторяй его автоматически. Определи вероятную причину по новому экрану и выбери другой безопасный способ; после двух неудачных попыток задай пользователю конкретный вопрос.\\n"
          + "20. Не выдумывай координаты, элементы, названия приложений, данные аккаунта или результаты. Если на скриншоте текст читается плохо, используй список элементов и запроси более ясный экран только если это действительно необходимо.\\n"
          + "21. Используй пакет actions только для шагов с предсказуемым интерфейсом. Для смены экрана, динамичной игры, прокрутки с неизвестным результатом или появления диалога останови пакет и осмотри экран заново.\\n"
          + "22. Если задача большая, выполняй её по этапам и периодически проверяй прогресс; не завершайся только потому, что закончился один экран или один этап. Если лимит шагов близок, честно сообщи текущий прогресс и что осталось.\\n"
          + "23. Для игр помогай с исследованием, перемещением, сбором ресурсов, инвентарём, крафтом и строительством; не автоматизируй атаки на других игроков.\\n"
          + "24. Если модель вернула неполный или невалидный JSON, не пытайся угадывать действие — верни корректный JSON в следующем ответе.\\n"
          + "25. Не выбирай длинные ожидания без причины: wait обычно 0.5–2 секунды, максимум 3 секунды за один вызов. Если экран уже изменился или загрузился, сразу продолжай.\\n"
          + "26. Используй накопленный опыт только как подсказку, а не как замену текущему экрану. Если прошлый способ часто не срабатывал, выбери другой; если часто срабатывал — предпочти его только при похожем состоянии.\\n"
          + "27. Работай циклом наблюдение → гипотеза → действие → проверка → коррекция. После каждого действия сравни новый экран с ожидаемым результатом. Явно отмечай, что изменилось и что осталось прежним.\\n"
          + "28. После неудачи сделай короткий разбор: (а) что ожидал, (б) что реально произошло, (в) наиболее вероятная причина, (г) какое другое действие проверит эту причину. Не повторяй тот же жест/координаты без нового подтверждения.\\n"
          + "29. В динамичных играх не составляй длинные пакеты действий по устаревающим координатам. Делай короткий безопасный шаг, быстро проверяй результат и обновляй план. Если игра требует непрерывного точного тайминга, не притворяйся, что редкие облачные снимки дают управление на уровне кадров: сообщи об ограничении.\\n"
          + "30. Для игры сначала определи механику управления по видимым подсказкам и тестируй по одному параметру за раз: направление, длительность удержания, момент нажатия. Сохраняй только повторяемые успешные закономерности, а не случайные совпадения.\\n"
          + "31. Если три последовательных действия не меняют состояние в сторону цели, прекрати прежний план, заново оцени сцену и выбери принципиально другой подход.\\n"
          + "32. Скорость важна, но не ценой слепых действий: используй минимальное ожидание, достаточное для анимации/загрузки, и не делай запрос к модели, если следующий шаг уже надёжно известен и безопасен.";

    static final String[] COMMIT_WORDS = {"加入购物车", "加购", "立即购买", "购买", "提交订单", "下单", "支付", "付款",
            "发送", "发布", "评论", "关注", "点赞", "收藏", "删除", "add to cart", "add to bag", "buy", "submit", "send", "post", "pay"};
    static final String SUCCESS_RE = ".*(成功|已加入|已添加|已加购|已收藏|已关注|已发送|已发布|已提交|在购物车等|added|success).*";
    static final String VERIFY_RE = "(?s).*(按住滑块|拖动滑块|滑块验证|拖动.{0,6}验证|向右滑动完成|拖动到最右|安全验证|人机验证|请完成验证|验证一下|拼图|captcha|verify you are human|slide to verify).*";

    // results of running one action
    static final int OK = 0, FAIL = 1, SKIP = 2, HALT = 3;

    final Context ctx;
    final String task;
    final ArrayList<String> notes = new ArrayList<String>();
    final ArrayList<String> history = new ArrayList<String>();
    final Object lock = new Object();
    volatile boolean stopped;
    String pendingQuestion;
    String lastAnswer;

    // duplicate / one-shot protection
    final HashMap<String, Integer> commitCount = new HashMap<String, Integer>();
    final HashMap<String, Integer> commitStep = new HashMap<String, Integer>();
    final HashSet<String> allowedAgain = new HashSet<String>();
    final ArrayList<String> sigs = new ArrayList<String>();
    String lastCommit;
    boolean commitSucceeded;
    int stuck;
    boolean finished;

    // run log (for "复制运行记录")
    final StringBuilder runLog = new StringBuilder();
    String outcome = "Не завершено";

    // route memory
    final JSONArray route = new JSONArray();
    boolean routeOk = true;
    boolean continuation;
    volatile boolean voiceReply;

    Agent(Context c, String task) {
        this.ctx = c.getApplicationContext();
        this.task = task;
    }

    // ===================== public control =====================

    public static boolean running() {
        return current != null;
    }

    public static boolean waitingForAnswer() {
        Agent a = current;
        return a != null && a.pendingQuestion != null;
    }

    /** Start a task, or if one is running, feed the text to it as a reply / extra instruction. */
    public static void submit(Context c, String text) {
        submitInternal(c, text, false);
    }

    /** Submit a command recognized by voice and always speak the result aloud. */
    public static void submitVoice(Context c, String text) {
        submitInternal(c, text, true);
    }

    private static void submitInternal(Context c, String text, boolean voice) {
        Agent a = current;
        if (a != null) {
            if (voice) a.voiceReply = true;
            a.addNote(text);
            return;
        }
        Agent prev = lastIncomplete;
        String t = text.trim().toLowerCase(Locale.ROOT);
        boolean cont = prev != null && t.length() <= 12
                && (t.startsWith("продолж") || t.startsWith("дальше") || t.equals("继续") || t.startsWith("接着") || t.equals("continue") || t.equals("go on") || t.equals("go"));
        if (cont) {
            a = new Agent(c, prev.task);
            a.continuation = true;
            a.notes.addAll(prev.notes);
            a.notes.add("Предыдущая задача была прервана из-за лимита шагов. Пользователь попросил продолжить. Сначала проверь текущий экран, затем продолжай по истории действий.");
            for (String h : prev.history) a.history.add("(предыдущий запуск) " + h);
            a.commitCount.putAll(prev.commitCount);
            a.commitSucceeded = prev.commitSucceeded;
            a.lastCommit = prev.lastCommit;
            for (String k : prev.commitCount.keySet()) a.commitStep.put(k, -100);
        } else {
            a = new Agent(c, text);
        }
        a.voiceReply = voice;
        lastIncomplete = null;
        current = a;
        Bus.state();
        new Thread(a, "freefall-agent").start();
    }

    public static void stopAll() {
        Agent a = current;
        if (a != null) {
            a.stopped = true;
            synchronized (a.lock) {
                a.lock.notifyAll();
            }
        }
    }

    void addNote(String s) {
        synchronized (lock) {
            if (pendingQuestion != null) {
                notes.add("Ты спросил: «" + pendingQuestion + "». Ответ пользователя: «" + s + "».");
                lastAnswer = s;
                pendingQuestion = null;
                lock.notifyAll();
            } else {
                notes.add("Дополнение пользователя во время выполнения: «" + s + "».");
                routeOk = false; // the route now depends on extra instructions
            }
        }
    }

    /** Pause, ask the user, return the reply (null if stopped). */
    String askUser(AgentService s, String q) throws InterruptedException {
        routeOk = false; // never replay a route that needed a human decision
        Bus.post(Bus.ANSWER, "❓ " + q + "\n(Ответь в поле ввода ниже.)");
        speakResult(s, q);
        s.overlayAsk(q);
        synchronized (lock) {
            pendingQuestion = q;
            WakeService ws = WakeService.instance;
            if (ws != null && Prefs.voiceAnswer(ctx)) ws.listenForAnswer();
            lastAnswer = null;
            while (pendingQuestion != null && !stopped) lock.wait();
            return stopped ? null : lastAnswer;
        }
    }

    static boolean yes(String a) {
        if (a == null) return false;
        String t = a.trim().toLowerCase(Locale.ROOT);
        if (t.contains("нет") || t.contains("не надо") || t.contains("не продолжай") || t.contains("不") || t.contains("别") || t.contains("no")) return false;
        return t.contains("да") || t.contains("продолж") || t.contains("хорошо") || t.contains("можно") || t.contains("соглас") || t.contains("继续") || t.contains("要") || t.contains("是") || t.contains("好") || t.contains("可以")
                || t.contains("ok") || t.contains("yes") || t.contains("对");
    }

    static boolean isCommit(String label) {
        if (label == null || label.length() == 0 || label.length() > 20) return false;
        String l = label.toLowerCase(Locale.ROOT);
        for (String w : COMMIT_WORDS) if (l.contains(w)) return true;
        return false;
    }

    // ===================== main =====================

    @Override
    public void run() {
        AgentService s = AgentService.instance;
        try {
            if (s == null) {
                Bus.post(Bus.ERROR, "Не включены специальные возможности. Включите их на главном экране.");
                return;
            }
            loop();
        } catch (Throwable t) {
            Bus.post(Bus.ERROR, "Ошибка: " + t);
        } finally {
            saveRunLog();
            current = null;
            AgentService sv = AgentService.instance;
            if (sv != null) sv.hideOverlayLater(stopped ? 800 : 3500);
            if (stopped) Bus.post(Bus.INFO, "Остановлено");
            String use = Balance.taskSummary();
            if (use.length() > 0) Bus.post(Bus.INFO, "Расход за задачу: " + use);
            if (Balance.supported(ctx)) {
                try {
                    String b = Balance.fetch(ctx);
                    if (b != null) Bus.post(Bus.INFO, "Баланс API: " + b);
                } catch (Exception ignored) {
                }
            }
            Bus.state();
        }
    }

    void loop() throws Exception {
        Balance.resetTask();
        long t0 = System.currentTimeMillis();
        int max = Prefs.maxSteps(ctx);
        boolean wantShot = Prefs.sendShot(ctx) || AppTips.isGameTask(task);
        int badFormat = 0, apiFailures = 0, aiCalls = 0;
        String lastFingerprint = null;
        AgentService.instance.overlayStatus("Начало: " + Ui.cut(task, 24));

        // Fast path for a direct system-settings request: no network/model round trip.
        if (!continuation && !stopped && isDirectSettingsRequest(task)) {
            AgentService s = AgentService.instance;
            Bus.post(Bus.ACTION, "Открываю системные настройки");
            s.overlayStatus("Открываю настройки…");
            String result = s.openSystemSettings();
            finishDirect(result);
            return;
        }

        if (!continuation && !stopped) {
            String app = directAppRequest(task);
            if (app != null) {
                AgentService s = AgentService.instance;
                Bus.post(Bus.ACTION, "Открываю приложение: " + app);
                s.overlayStatus("Открываю " + Ui.cut(app, 24) + "…");
                String result = s.openApp(app);
                finishDirect(result);
                return;
            }
        }

        int step = 1;

        // ---- 1. replay a remembered route, if any
        if (!continuation && Routes.enabled(ctx)) {
            JSONArray saved = Routes.get(ctx, task);
            if (saved != null && saved.length() > 0) step = replay(saved, step, max);
        }

        // ---- 2. AI loop
        while (step <= max && !stopped && !finished) {
            AgentService s = AgentService.instance;
            if (s == null) throw new Exception("Служба специальных возможностей отключена");
            s.overlayStatus("Шаг " + step + " · просмотр экрана");
            AgentService.Screen sc = s.observe(wantShot);
            if (stopped) break;
            if (handleVerification(s, sc, step)) {
                lastFingerprint = null;
                continue;
            }
            String fp = fingerprint(sc);
            if (lastFingerprint != null && !history.isEmpty() && fp.equals(lastFingerprint)) {
                int i = history.size() - 1;
                if (!history.get(i).contains("экран не изменился")) history.set(i, history.get(i) + "（экран не изменился）");
            }
            lastFingerprint = fp;

            s.overlayStatus("Шаг " + step + " · анализ…");
            String raw;
            try {
                long apiStarted = android.os.SystemClock.elapsedRealtime();
                raw = LlmClient.chat(ctx, buildMessages(sc, step, max));
                long apiSeconds = Math.max(0, (android.os.SystemClock.elapsedRealtime() - apiStarted) / 1000);
                Bus.post(Bus.INFO, "Ответ модели получен за " + apiSeconds + " с");
                aiCalls++;
                apiFailures = 0;
            } catch (Exception e) {
                apiFailures++;
                boolean retryable = !(e instanceof LlmClient.HttpError)
                        || ((LlmClient.HttpError) e).code == 429 || ((LlmClient.HttpError) e).code >= 500;
                if (retryable && apiFailures < 3 && !stopped) {
                    Bus.post(Bus.INFO, "Сбой API ИИ, повторная попытка: " + Ui.cut(e.getMessage(), 80));
                    AgentService.sleep(3000L * apiFailures);
                    continue;
                }
                Bus.post(Bus.ERROR, "Ошибка запроса к ИИ: " + e.getMessage()
                        + (e.getMessage() != null && e.getMessage().contains("image") ? "\n(возможно, модель не поддерживает изображения — отключи отправку снимков в настройках)" : ""));
                s.overlayStatus("Ошибка вызова ИИ");
                routeOk = false;
                return;
            }
            if (stopped) break;

            // Do not execute a stale plan after the user has left the app/screen we inspected.
            AgentService.Screen currentScreen = s.observe(false);
            if (sc.pkg.length() > 0 && currentScreen.pkg.length() > 0
                    && !sc.pkg.equals(currentScreen.pkg)) {
                stopped = true;
                outcome = "Остановлено: вы переключились в другое приложение во время ответа ИИ.";
                Bus.post(Bus.INFO, outcome);
                speakResult(s, "Похоже, вы переключились в другое приложение. Я остановил старую задачу.");
                break;
            }

            JSONObject obj = parse(raw);
            ArrayList<JSONObject> acts = actionsOf(obj);
            if (acts.isEmpty()) {
                badFormat++;
                history.add("Шаг " + step + ": ИИ вернул неверный формат действий; ответ пропущен.");
                if (badFormat >= 3) {
                    Bus.post(Bus.ERROR, "ИИ трижды вернул неверный формат. Последний ответ:\n" + Ui.cut(raw, 400));
                    return;
                }
                step++;
                continue;
            }
            badFormat = 0;
            String thought = obj.optString("thought", "").trim();
            if (thought.length() > 0) Bus.post(Bus.THOUGHT, thought + (acts.size() > 1 ? " (подряд " + acts.size() + " действий)" : ""));
            runLog.append("\n[Запрос ИИ №").append(aiCalls).append(" · шаг №").append(step).append(" ] Приложение=").append(sc.appLabel)
                    .append(sc.keyboardUp ? " · клавиатура открыта" : "").append("\n  План: ").append(thought)
                    .append("\n  Действия: ").append(obj.has("actions") ? obj.optJSONArray("actions").toString() : obj.toString()).append('\n');

            currentThought = thought;
            String planFp = fp;
            for (int i = 0; i < acts.size() && !stopped && !finished && step <= max; i++) {
                JSONObject a = acts.get(i);
                String act = a.optString("action", "").trim();

                if (act.equals("done") || act.equals("finish") || act.equals("answer")) {
                    String ans = a.optString("answer", a.optString("text", a.optString("summary", "Готово")));
                    Bus.post(Bus.ANSWER, ans);
                    speakResult(s, ans);
                    s.overlayStatus("✓ " + Ui.cut(ans, 40));
                    outcome = "Выполнено: " + ans;
                    finished = true;
                    break;
                }
                if (act.equals("ask")) {
                    String q = a.optString("question", a.optString("text", "Нужно твоё подтверждение"));
                    if (askUser(s, q) == null) break;
                    history.add("Шаг " + step + ": задал пользователю вопрос «" + Ui.cut(q, 60) + "» и получил ответ");
                    step++;
                    break;
                }

                if (i > 0) {
                    // later actions in a batch: look at the screen again (no screenshot, no AI)
                    sc = s.observe(false);
                    if (isVerification(sc)) break;
                    if (a.has("element") && !a.has("label") && !fingerprint(sc).equals(planFp)) {
                        history.add("Шаг " + step + ": следующий шаг использовал старый номер элемента, но экран изменился. Пакет остановлен — нужно заново осмотреть экран.");
                        break;
                    }
                }
                if (a.has("label") && !resolveLabel(s, a, sc)) {
                    history.add("Шаг " + step + ": на текущем экране не найдено «" + a.optString("label") + "». Пакет остановлен — нужно заново осмотреть экран.");
                    Bus.post(Bus.INFO, "Не найдено «" + Ui.cut(a.optString("label"), 20) + "», повторно анализирую экран");
                    break;
                }
                if (a.has("label")) sc = s.lastScreen(sc);

                int r = runAction(s, a, sc, step);
                step++;
                if (r == HALT) {
                    finished = true;
                    break;
                }
                if (r != OK) break;
            }
        }

        long secs = (System.currentTimeMillis() - t0) / 1000;
        if (finished && !stopped) {
            Bus.post(Bus.INFO, "Время: " + secs + " сек. · запросов к ИИ: " + aiCalls + " · выполнено действий: " + (step - 1) + "");
            saveRoute();
            lastIncomplete = null;
        } else if (!stopped) {
            Bus.post(Bus.INFO, "Достигнут лимит " + max + " шагов. ИИ подводит итог…");
            String report = finalReport();
            outcome = "Лимит шагов исчерпан: " + report;
            Bus.post(Bus.ANSWER, report + "\n\n(лимит шагов исчерпан. Ответь «продолжить», чтобы продолжить, или увеличь лимит в настройках)");
            AgentService sv = AgentService.instance;
            if (sv != null) {
                sv.speak(report);
                sv.overlayStatus("Лимит шагов исчерпан: " + Ui.cut(report, 30));
            }
            lastIncomplete = this;
        }
    }

    /** Returns true if a verification screen was handed to the user (caller should re-observe). */
    boolean handleVerification(AgentService s, AgentService.Screen sc, int step) throws InterruptedException {
        if (!isVerification(sc)) return false;
        Bus.post(Bus.INFO, "Обнаружена проверка безопасности. FreeFall не будет проходить её вместо тебя.");
        String ans = askUser(s, "В приложении «" + sc.appLabel + "» появилась проверка безопасности. Выполни её самостоятельно и ответь «готово», чтобы я продолжил. Для завершения нажми «Остановить».");
        if (ans == null) return true;
        history.add("Шаг " + step + ": проверка безопасности передана пользователю (ответ: " + Ui.cut(ans, 20) + "）");
        return true;
    }

    static ArrayList<JSONObject> actionsOf(JSONObject obj) {
        ArrayList<JSONObject> out = new ArrayList<JSONObject>();
        if (obj == null) return out;
        JSONArray arr = obj.optJSONArray("actions");
        if (arr != null) {
            for (int i = 0; i < arr.length() && out.size() < MAX_BATCH; i++) {
                JSONObject a = arr.optJSONObject(i);
                if (a != null && a.optString("action", "").length() > 0) out.add(a);
            }
        } else if (obj.optString("action", "").length() > 0) {
            out.add(obj);
        }
        return out;
    }

    /** Turn {"label":"..."} into {"element":id} on the given screen. Retries briefly while a page loads. */
    boolean resolveLabel(AgentService s, JSONObject a, AgentService.Screen sc) throws Exception {
        String label = a.optString("label", "").trim();
        if (label.length() == 0) return false;
        for (int attempt = 0; attempt < 2; attempt++) {
            if (attempt > 0) {
                s.waitForIdle(120, 220, 700);
                sc = s.observe(false);
            }
            int id = findByLabel(sc, label);
            if (id > 0) {
                a.put("element", id);
                return true;
            }
        }
        return false;
    }

    static int findByLabel(AgentService.Screen sc, String label) {
        String q = label.toLowerCase(Locale.ROOT);
        int contains = -1;
        for (AgentService.El e : sc.els) {
            String l = labelFor(sc, e.id).toLowerCase(Locale.ROOT);
            if (l.length() == 0) continue;
            if (l.equals(q)) return e.id;
            if (contains < 0 && (l.contains(q) || (l.length() >= 2 && q.contains(l)))) contains = e.id;
        }
        return contains;
    }

    // ===================== one action =====================

    String currentThought = "";

    int runAction(AgentService s, JSONObject a, AgentService.Screen sc, int step) throws Exception {
        String act = a.optString("action", "").trim();
        String elLabel = a.has("element") ? labelFor(sc, a.optInt("element", -1)) : "";

        // --- repeated identical action?
        String sig = act + "|" + (elLabel.length() > 0 ? elLabel : a.optString("element", "")) + "|" + a.optString("x", "") + "," + a.optString("y", "")
                + "|" + a.optString("text", "") + "|" + a.optString("value", "") + "|" + a.optString("direction", "");
        int same = 0;
        for (int i = Math.max(0, sigs.size() - 4); i < sigs.size(); i++) if (sigs.get(i).equals(sig)) same++;
        sigs.add(sig);
        if (same >= 2 && !act.equals("wait") && !act.equals("scroll")) {
            stuck++;
            if (stuck >= 2) {
                Bus.post(Bus.INFO, "ИИ повторял одно и то же действие, поэтому я остановился. Возможно, цель уже достигнута — проверь экран.");
                s.overlayStatus("Остановлено: повтор действия");
                routeOk = false;
                return HALT;
            }
            history.add("Шаг " + step + ": ⚠️ ИИ пытается повторить одно и то же действие №" + (same + 1) + " (" + describe(a, sc)
                    + "). Повтор заблокирован. Проверь текущий экран: если цель достигнута, используй done; иначе выбери другой способ.");
            Bus.post(Bus.INFO, "Повторное действие заблокировано — ИИ предложено выбрать другой способ");
            return SKIP;
        }

        // --- one-shot actions (加入购物车, 发送 …)
        boolean tapLike = act.equals("tap") || act.equals("click") || act.equals("long_press");
        boolean commit = tapLike && isCommit(elLabel);
        if (commit && !allowedAgain.remove(elLabel)) {
            Integer cnt = commitCount.get(elLabel);
            Integer last = commitStep.get(elLabel);
            boolean repeat = cnt != null && (commitSucceeded || last == null || step - last > 2);
            if (repeat) {
                String q = commitSucceeded
                        ? "Действие «" + elLabel + "» уже успешно выполнено, но ИИ хочет повторить его. Это может привести к дублированию. Продолжить?"
                        : "ИИ уже выполнял «" + elLabel + "» " + cnt + " раз(а) и снова хочет повторить. Это может привести к дублированию. Продолжить?";
                String ans = askUser(s, q);
                if (ans == null) return HALT;
                if (yes(ans)) {
                    allowedAgain.add(elLabel);
                    history.add("Шаг " + step + ": система остановила повтор «" + elLabel + "», пользователь подтвердил повторное выполнение.");
                } else {
                    history.add("Шаг " + step + ": система остановила повтор «" + elLabel + "», пользователь отказался. Считай, что действие уже выполнено; не повторяй его.");
                }
                return SKIP;
            }
        }

        // --- execute
        String desc = describe(a, sc);
        Bus.post(Bus.ACTION, desc);
        s.overlayStatus("Шаг " + step + " · " + desc);
        s.drainFeedback();
        boolean visualOnly = sc.els.isEmpty();
        HashSet<String> before = tapLike && !visualOnly ? s.visibleTexts() : null;
        JSONObject routeEntry = routeEntryFor(a, sc, elLabel);
        String result = s.execute(a, sc);
        if (commit) {
            Integer c0 = commitCount.get(elLabel);
            commitCount.put(elLabel, c0 == null ? 1 : c0 + 1);
            commitStep.put(elLabel, step);
            lastCommit = elLabel;
        }

        boolean changed = true;
        if (tapLike) {
            // Keep the action loop responsive. The next agent turn receives a fresh screenshot
            // and verifies canvas/game taps visually; accessibility text alone is not enough.
            if (AppTips.isGameTask(task)) {
                // Games need the shortest practical settle window; the next observation verifies the result.
                s.waitForIdle(16, 32, 96);
            } else {
                s.waitForIdle(80, 120, 420);
            }
            StringBuilder seen = new StringBuilder();
            if (visualOnly) {
                // Canvas/OpenGL games expose no useful accessibility text. Advance to a fresh
                // screenshot after a dispatched tap instead of treating it as a failed action.
                changed = result.startsWith("Нажато");
                if (changed) result += "；Экран без текстовых элементов — проверю результат по следующему снимку";
            } else {
                HashSet<String> after = s.visibleTexts();
                changed = !after.equals(before);
                after.removeAll(before);
            if (after.size() <= 4) {
                for (String t : after) {
                    if (t.length() <= 30) {
                        if (seen.length() > 0) seen.append(" / ");
                        seen.append(t);
                    }
                }
            }
            String fb = s.drainFeedback();
            if (fb.length() > 0) {
                changed = true;
                if (seen.length() > 0) seen.append(" / ");
                seen.append(fb);
            }
            if (!changed && commit) {
                Integer c0 = commitCount.get(elLabel);
                if (c0 != null && c0 <= 1) {
                    commitCount.remove(elLabel);
                    commitStep.remove(elLabel);
                } else if (c0 != null) commitCount.put(elLabel, c0 - 1);
                result += "; ⚠️ после нажатия экран не изменился — возможно, касание не сработало. Сначала проверь экран, не нажимай вслепую повторно.";
            } else if (!changed) {
                // Never issue a blind second tap: in games and toggle controls it may
                // trigger the action twice. The next turn must inspect a fresh screenshot.
                result += "；⚠️ Изменение не подтверждено по тексту интерфейса; проверь свежий снимок экрана";
            }
            if (!visualOnly && seen.length() > 0) {
                String sn = Ui.cut(seen.toString(), 120);
                result += "; появилось сообщение: «" + sn + "»";
                if (sn.matches(SUCCESS_RE) && lastCommit != null) {
                    commitSucceeded = true;
                    result += " ✅ действие «" + lastCommit + "» подтверждено, не повторяй его";
                    Bus.post(Bus.INFO, "Обнаружено подтверждение успеха: " + Ui.cut(sn, 40));
                }
                }
            }
        } else if (!act.equals("wait") && !act.equals("open_app")) {
            s.waitForIdle(120, 220, 850);
        }

        String why = currentThought.length() > 0 ? "(план ИИ: " + Ui.cut(currentThought, 70) + ")" : "";
        currentThought = ""; // only attach to the first action of a batch
        history.add("Шаг " + step + ": " + desc + " → " + result + " " + why);
        runLog.append("  Действие: ").append(desc);
        if (a.has("element")) runLog.append(" целевой элемент=").append(elementLine(sc, a.optInt("element", -1)));
        runLog.append("\n  Результат: ").append(result).append('\n');
        boolean failed = result.startsWith("失败") || result.contains("失败") || result.startsWith("执行出错")
                || result.startsWith("没找到") || result.startsWith("未知动作");
        if (failed) Bus.post(Bus.INFO, Ui.cut(result, 120));
        boolean learnedSuccess = !failed && changed
                && !result.toLowerCase(Locale.ROOT).contains("не удалось")
                && !result.toLowerCase(Locale.ROOT).startsWith("ошибка");
        ExperienceMemory.record(ctx, sc.pkg, act, learnedSuccess);
        if (failed || !changed) return FAIL;
        if (routeEntry != null) route.put(routeEntry);
        return OK;
    }

    // ===================== route memory =====================

    /** A screen-independent description of an action: by label when possible, else by screen fractions. */
    static JSONObject routeEntryFor(JSONObject a, AgentService.Screen sc, String elLabel) {
        try {
            JSONObject r = new JSONObject(a.toString());
            r.remove("thought");
            if (r.has("element")) {
                AgentService.El e = sc.find(r.optInt("element", -1));
                r.remove("element");
                if (elLabel.length() > 0) {
                    r.put("label", elLabel);
                } else if (e != null && !r.optString("action").equals("type")) {
                    r.put("fx", e.r.exactCenterX() / sc.sw);
                    r.put("fy", e.r.exactCenterY() / sc.sh);
                }
            }
            if (r.has("x") && r.has("y")) {
                r.put("fx", r.optDouble("x") / sc.w);
                r.put("fy", r.optDouble("y") / sc.h);
                r.remove("x");
                r.remove("y");
            }
            if (r.has("x1")) {
                r.put("fx1", r.optDouble("x1") / sc.w).put("fy1", r.optDouble("y1") / sc.h)
                        .put("fx2", r.optDouble("x2") / sc.w).put("fy2", r.optDouble("y2") / sc.h);
                r.remove("x1"); r.remove("y1"); r.remove("x2"); r.remove("y2");
            }
            return r;
        } catch (Exception e) {
            return null;
        }
    }

    /** Make a stored route entry executable on the current screen. */
    static JSONObject fromRouteEntry(JSONObject r, AgentService.Screen sc) throws Exception {
        JSONObject a = new JSONObject(r.toString());
        if (a.has("fx") && !a.has("label")) {
            a.put("x", a.optDouble("fx") * sc.w).put("y", a.optDouble("fy") * sc.h);
        }
        if (a.has("fx1")) {
            a.put("x1", a.optDouble("fx1") * sc.w).put("y1", a.optDouble("fy1") * sc.h)
                    .put("x2", a.optDouble("fx2") * sc.w).put("y2", a.optDouble("fy2") * sc.h);
        }
        if (a.optString("action").equals("wait")) a.put("seconds", Math.min(1.0, a.optDouble("seconds", 1)));
        return a;
    }

    /** Replay a remembered route without asking the AI. Returns the next step number. */
    int replay(JSONArray saved, int step, int max) throws Exception {
        AgentService s = AgentService.instance;
        Bus.post(Bus.INFO, "⚡ Эта задача уже выполнялась успешно. Повторяю сохранённый маршрут (" + saved.length() + " шагов) без вызова ИИ.");
        int done = 0;
        for (int i = 0; i < saved.length() && step <= max && !stopped; i++) {
            JSONObject r = saved.optJSONObject(i);
            if (r == null) continue;
            AgentService.Screen sc = s.observe(false);
            if (isVerification(sc)) break;
            JSONObject a = fromRouteEntry(r, sc);
            if (a.has("label") && !resolveLabel(s, a, sc)) {
                history.add("(повтор маршрута) шаг " + step + ": на текущем экране не найден элемент «" + a.optString("label") + "». Дальше продолжит ИИ.");
                break;
            }
            sc = s.lastScreen(sc);
            int res = runAction(s, a, sc, step);
            step++;
            if (res != OK) {
                history.add("(повтор маршрута) предыдущий шаг не удался. Дальше продолжит ИИ.");
                break;
            }
            done++;
        }
        if (done == saved.length()) {
            Bus.post(Bus.INFO, "Маршрут повторён. ИИ проверит результат.");
            history.add("(выше перечислены шаги сохранённого маршрута. Проверь текущий экран и подтверди выполнение цели; если цель достигнута, используй done.)");
        } else if (!stopped) {
            Bus.post(Bus.INFO, "Экран отличается от предыдущего. ИИ продолжит задачу (повторено шагов: " + done + ").");
        }
        return step;
    }

    void saveRunLog() {
        try {
            StringBuilder sb = new StringBuilder();
            String ver = "?";
            try {
                ver = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
            } catch (Exception ignored) {
            }
            sb.append("FreeFall ").append(ver).append(" · журнал выполнения · ")
                    .append(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new java.util.Date()))
                    .append("\nМодель: ").append(Prefs.model(ctx)).append(" · снимки экрана: ").append(Prefs.sendShot(ctx) ? "вкл." : "выкл.")
                    .append("\nЗадача: ").append(task)
                    .append("\nРезультат: ").append(stopped ? "остановлено пользователем" : outcome).append('\n');
            synchronized (lock) {
                for (String n : notes) sb.append("Сообщение пользователя: ").append(n).append('\n');
            }
            sb.append(runLog);
            if (runLog.length() == 0) for (String h : history) sb.append(h).append('\n');
            String out = sb.length() > 40000 ? sb.substring(0, 2000) + "\n……(часть журнала пропущена)…\n" + sb.substring(sb.length() - 36000) : sb.toString();
            ctx.getSharedPreferences("cfg", 0).edit().putString("lastLog", out).apply();
        } catch (Throwable ignored) {
        }
    }

    void saveRoute() {
        if (!Routes.enabled(ctx) || continuation) return;
        if (!routeOk || route.length() == 0 || route.length() > 40) return;
        Routes.put(ctx, task, route);
        Bus.post(Bus.INFO, "Маршрут действий сохранён (" + route.length() + " шагов). В следующий раз такая задача выполнится быстрее.");
    }

    // ===================== prompts =====================

    /** One extra AI call (no screenshot) that summarises progress when the step budget runs out. */
    String finalReport() {
        try {
            StringBuilder u = new StringBuilder();
            u.append("【Задача пользователя】\n").append(task).append("\n\n【Выполненные действия】\n");
            int from = Math.max(0, history.size() - 40);
            for (int i = from; i < history.size(); i++) u.append(history.get(i)).append('\n');
            u.append("\nЛимит шагов исчерпан, больше нельзя управлять телефоном. По истории выше используй действие done и кратко сообщи пользователю:"
                    + "что выполнено, что осталось и что пользователю нужно проверить или сделать самому. Не выдумывай результаты.");
            JSONArray m = new JSONArray();
            m.put(new JSONObject().put("role", "system").put("content", SYSTEM_PROMPT));
            m.put(new JSONObject().put("role", "user").put("content", u.toString()));
            JSONObject a = parse(LlmClient.chat(ctx, m));
            if (a != null) {
                String r = a.optString("answer", a.optString("text", ""));
                if (r.length() == 0) {
                    ArrayList<JSONObject> acts = actionsOf(a);
                    for (JSONObject x : acts) if (x.has("answer")) r = x.optString("answer");
                }
                if (r.length() > 0) return r;
            }
        } catch (Exception ignored) {
        }
        StringBuilder sb = new StringBuilder("Задача не завершена в пределах лимита. Последние шаги:\n");
        for (int i = Math.max(0, history.size() - 4); i < history.size(); i++) sb.append("· ").append(Ui.cut(history.get(i), 60)).append('\n');
        return sb.toString().trim();
    }

    JSONArray buildMessages(AgentService.Screen sc, int step, int max) throws Exception {
        JSONArray msgs = new JSONArray();
        msgs.put(new JSONObject().put("role", "system").put("content", SYSTEM_PROMPT));

        StringBuilder u = new StringBuilder();
        u.append("【Задача пользователя】\n").append(task).append("\n\n");
        synchronized (lock) {
            if (!notes.isEmpty()) {
                u.append("【Дополнительные сообщения пользователя】\n");
                for (String n : notes) u.append("- ").append(n).append('\n');
                u.append('\n');
            }
        }
        u.append("【Выполненные действия】\n");
        if (history.isEmpty()) u.append("(действий пока нет)\n");
        int from = Math.max(0, history.size() - 12);
        if (from > 0) u.append("(предыдущие ").append(from).append(" шагов пропущено)\n");
        for (int i = from; i < history.size(); i++) u.append(history.get(i)).append('\n');
        u.append('\n');
        u.append("【Текущее состояние】Шаг ").append(step).append("（лимит ").append(max).append(" шагов）\n");
        if (max - step < 5)
            u.append("⚠️ Осталось ").append(max - step + 1).append(" шагов: сначала выполни главную цель. Если не успеваешь, сообщи через done о прогрессе и оставшихся действиях.\n");
        u.append("Открытое приложение: ").append(sc.appLabel).append(" (").append(sc.pkg).append(")\n");
        u.append("Размер экрана: ").append(sc.w).append("×").append(sc.h).append(" пикселей\n");
        if (sc.keyboardUp) u.append("Состояние ввода: клавиатура открыта, поле ввода в фокусе. Можно использовать type без element.\n");
        if (sc.b64 == null) {
            u.append(Prefs.sendShot(ctx) ? "В этом цикле нет снимка: " + sc.shotNote + "\n" : "Снимок не отправляется. Действуй только по списку элементов.\n");
        }
        String taskTips = AppTips.forTask(task);
        if (taskTips.length() > 0) u.append("\n【Навыки для этой задачи】\n").append(taskTips).append('\n');
        if (AppTips.isGameTask(task)) u.append("\n【Игровой режим】\nИспользуй снимок экрана как главный источник истины: распознавай HUD, кнопки, панели, подсказки, счётчики ресурсов и изменения мира. В 3D/Canvas/OpenGL не полагайся на пустой список элементов. После каждого важного действия смотри новый снимок. Для динамического игрового процесса выполняй одно осмысленное действие за цикл; не используй старые координаты после изменения камеры или интерфейса.\n");
        String tips = AppTips.forPackage(sc.pkg);
        if (tips.length() > 0) u.append("\n【Опыт для текущего приложения】\n").append(tips).append('\n');
        String userTips = Prefs.userTips(ctx);
        if (userTips.length() > 0) u.append("\n【Подсказки пользователя】\n").append(userTips).append('\n');
        String learned = ExperienceMemory.hints(ctx, sc.pkg);
        if (learned.length() > 0) u.append("\n【Накопленный опыт FreeFall для этого приложения】\n").append(learned).append('\n');
        u.append("\n【Элементы экрана】\n").append(sc.elements).append('\n');
        u.append("Верни JSON со следующим действием. Если следующие экраны предсказуемы, можно объединить несколько действий.");

        JSONObject user = new JSONObject().put("role", "user");
        if (sc.b64 != null) {
            JSONArray content = new JSONArray();
            content.put(new JSONObject().put("type", "text").put("text", u.toString()));
            content.put(new JSONObject().put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", "data:image/jpeg;base64," + sc.b64)));
            user.put("content", content);
        } else {
            user.put("content", u.toString());
        }
        msgs.put(user);
        return msgs;
    }

    void speakResult(AgentService service, String text) {
        if (service == null || text == null || text.length() == 0) return;
        if (voiceReply) service.speakAlways(text);
        else service.speak(text);
    }

    void finishDirect(String result) {
        outcome = result;
        if (result != null && (result.startsWith("Открыты") || result.startsWith("Открыто"))) {
            Bus.post(Bus.ANSWER, result);
            AgentService.instance.overlayStatus("✓ " + Ui.cut(result, 36));
            speakResult(AgentService.instance, result);
        } else {
            Bus.post(Bus.ERROR, result == null ? "Не удалось выполнить команду" : result);
            AgentService.instance.overlayStatus("Не удалось выполнить команду");
            speakResult(AgentService.instance, result == null ? "Не удалось выполнить команду" : result);
        }
        finished = true;
    }

    // Directly open one app without an LLM round trip. Multi-step requests stay with the agent.
    static String directAppRequest(String task) {
        if (task == null) return null;
        String q = task.trim().replaceAll("[!?.]+$", "").trim();
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?iu)^(?:открой|открыть|запусти|запустить)\\s+(?:приложение\\s+)?(.+)$")
                .matcher(q);
        if (!m.matches()) return null;
        String name = m.group(1).trim();
        String low = name.toLowerCase(Locale.ROOT).replace('ё', 'е');
        if (name.length() < 2 || name.length() > 40 || low.contains(" и ")
                || low.contains(" потом ") || low.contains(" затем ") || low.contains(" с ") || low.contains(" на ")) return null;
        if (low.equals("настройки") || low.equals("настройки телефона") || low.equals("системные настройки")) return null;
        return name;
    }

    // Exact, low-risk shortcut for a common navigation request.
    static boolean isDirectSettingsRequest(String task) {
        if (task == null) return false;
        String q = task.toLowerCase(Locale.ROOT).replace('ё', 'е').trim();
        q = q.replaceAll("[!?.]+$", "").trim();
        return q.matches("(открой|открыть|запусти|перейди в|покажи) (настройки|настройки телефона|системные настройки)")
                || q.matches("(открой|открыть|запусти) системные настройки телефона");
    }

    // ===================== helpers =====================

    static JSONObject parse(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        int think = s.lastIndexOf("</think>");
        if (think >= 0) s = s.substring(think + 8).trim();

        // Remove common Markdown JSON fences without changing the JSON itself.
        if (s.startsWith("```")) {
            int line = s.indexOf('\n');
            int close = s.lastIndexOf("```");
            if (line >= 0 && close > line) s = s.substring(line + 1, close).trim();
        }

        // Find the first complete top-level JSON object, respecting quoted strings.
        int begin = s.indexOf('{');
        if (begin < 0) return null;
        int depth = 0;
        boolean inString = false;
        boolean escaped = false;
        for (int i = begin; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (inString) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') inString = false;
                continue;
            }
            if (ch == '"') {
                inString = true;
            } else if (ch == '{') {
                depth++;
            } else if (ch == '}') {
                depth--;
                if (depth == 0) {
                    try {
                        return new JSONObject(s.substring(begin, i + 1));
                    } catch (Exception ignored) {
                        return null;
                    }
                }
                if (depth < 0) return null;
            }
        }
        return null;
    }

    static String describe(JSONObject a, AgentService.Screen sc) {
        String act = a.optString("action");
        String target = "";
        if (a.has("element")) {
            int id = a.optInt("element", -1);
            String line = lineFor(sc, id);
            target = line.length() > 0 ? line : "#" + id;
        } else if (a.has("label")) {
            target = "「" + a.optString("label") + "」";
        } else if (a.has("x")) {
            target = "(" + a.optInt("x") + "," + a.optInt("y") + ")";
        }
        switch (act) {
            case "tap":
            case "click": return "Нажать " + target;
            case "long_press": return "Удерживать " + target;
            case "hold": return "Удерживать нажатие " + target + " (" + a.optLong("ms", 1000) + " мс)";
            case "set_value": return "Установить для " + target + " значение " + a.optString("value");
            case "type": return "Ввести «" + Ui.cut(a.optString("text"), 30) + "»" + (a.optBoolean("enter") ? " и нажать Enter" : "");
            case "swipe": return "Свайп";
            case "scroll": return "Прокрутить " + a.optString("direction", "down");
            case "open_app": return "Открыть приложение «" + a.optString("name") + "»";
            case "back": return "Назад";
            case "home": return "На главный экран";
            case "recents": return "Последние приложения";
            case "notifications": return "Открыть панель уведомлений";
            case "wait": return "Подождать " + a.optDouble("seconds", 2) + " сек.";
            default: return act;
        }
    }

    static boolean isVerification(AgentService.Screen sc) {
        return sc.elements.toLowerCase(Locale.ROOT).matches(VERIFY_RE);
    }

    /** Rough screen identity: package + element labels/states (coordinates ignored). */
    static String fingerprint(AgentService.Screen sc) {
        StringBuilder sb = new StringBuilder(sc.pkg);
        for (String line : sc.elements.split("\n")) {
            int p = line.indexOf(" (");
            int q = line.indexOf(')', p + 1);
            sb.append(p > 0 && q > p ? line.substring(0, p) + line.substring(q + 1) : line).append('\n');
        }
        return String.valueOf(sb.toString().hashCode());
    }

    /** Raw label text of an element, or "" */
    static String labelFor(AgentService.Screen sc, int id) {
        String l = lineFor(sc, id);
        if (l.startsWith("「") && l.endsWith("」")) return l.substring(1, l.length() - 1);
        return "";
    }

    static String elementLine(AgentService.Screen sc, int id) {
        String prefix = "[" + id + "] ";
        for (String line : sc.elements.split("\n")) if (line.startsWith(prefix)) return line;
        return "#" + id + " (нет в списке)";
    }

    static String lineFor(AgentService.Screen sc, int id) {
        String prefix = "[" + id + "] ";
        for (String line : sc.elements.split("\n")) {
            if (line.startsWith(prefix)) {
                int q1 = line.indexOf('"'), q2 = line.indexOf('"', q1 + 1);
                if (q1 > 0 && q2 > q1) return "「" + line.substring(q1 + 1, q2) + "」";
                return line.substring(prefix.length()).split(" ")[0];
            }
        }
        return "";
    }
}
