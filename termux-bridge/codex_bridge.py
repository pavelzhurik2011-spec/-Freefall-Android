#!/usr/bin/env python3
"""FreeFall Android -> persistent, locked-down Codex app-server bridge."""
import base64, json, os, queue, re, subprocess, threading, time
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

HOST, PORT = "127.0.0.1", 8765
MAX_BODY = 18 * 1024 * 1024
MAX_TURN_SECONDS = 150
TOOL = "freefall_commands"
SCHEMA = {
    "type": "object",
    "properties": {
        "thought": {"type": "string"}, "action": {"type": "string"},
        "actions": {"type": "array", "items": {"type": "object"}, "maxItems": 5},
        "answer": {"type": "string"}, "question": {"type": "string"}
    },
    "anyOf": [{"required": ["action"]}, {"required": ["actions"]},
              {"required": ["answer"]}, {"required": ["question"]}],
    "additionalProperties": True
}
SYSTEM = """Ты — визуальный автономный агент FreeFall для Android.
У тебя есть ровно один инструмент freefall_commands. Вызови его ОДИН раз за ход с JSON-объектом, содержащим action или actions, затем закончи ход. Не пиши команды обычным текстом.
Ты видишь снимок экрана и контекст текущего приложения, историю и доступные элементы. Сначала определи текущее состояние, затем выбери следующий безопасный шаг.
Доступные действия Android: tap (element или label или x,y), long_press, hold (x,y,ms), set_value, type, swipe, scroll, open_app, back, home, recents, notifications, wait, ask, done. Соблюдай точный формат, описанный в контексте FreeFall.
Делай короткий план. Пакетируй только очевидные действия, максимум 5; если экран после действия непредсказуем — верни одно действие и дождись нового снимка. Не повторяй действия, которые уже выполнены. Не утверждай успех без подтверждения экраном.
Если цель достигнута — done. Если нужно решение пользователя — ask.
В играх помогай с навигацией, исследованием, сбором ресурсов, инвентарём, крафтом и строительством. Не автоматизируй атаки, драки, прицеливание или причинение вреда игрокам/людям.
Не используй другие инструменты, браузер, shell, MCP, файлы или внешние действия. Не обходи CAPTCHA и проверки человека. Перед оплатой, отправкой сообщений, удалением данных и изменением безопасности получи подтверждение.
Общайся по-русски. Не выдумывай элементы интерфейса и результаты.
"""

DISABLE_FEATURES = (
    "shell_tool", "unified_exec", "apps", "plugins", "browser_use",
    "browser_use_external", "computer_use", "in_app_browser", "image_generation",
    "view_image", "multi_agent", "multi_agent_v2", "memories", "hooks", "goals",
    "sleep_tool", "tool_suggest", "web_search_request", "web_search_cached",
    "standalone_web_search", "skill_mcp_dependency_install", "request_permissions_tool"
)
BARE_KEY = re.compile(r"^[A-Za-z0-9_-]+$")
ALLOWED_ITEMS = {"userMessage", "agentMessage", "reasoning", "plan", "dynamicToolCall", "contextCompaction"}

def run_checked(argv, timeout=15):
    env = os.environ.copy()
    for k in ("OPENAI_API_KEY", "ANTHROPIC_API_KEY", "GEMINI_API_KEY"):
        env.pop(k, None)
    return subprocess.run(argv, capture_output=True, text=True, timeout=timeout, env=env)

def launch_argv():
    features = run_checked(["codex", "features", "list"])
    if features.returncode:
        raise RuntimeError("Не удалось проверить функции Codex; запуск остановлен.")
    available = {line.split()[0] for line in features.stdout.splitlines() if line.strip()}
    if "shell_tool" not in available:
        raise RuntimeError("Эта версия Codex не позволяет безопасно отключить shell_tool. Обнови Codex.")
    argv = ["codex", "app-server"]
    for f in DISABLE_FEATURES:
        if f in available: argv += ["--disable", f]
    argv += ["-c", 'web_search="disabled"']
    mcp = run_checked(["codex", *argv[2:], "mcp", "list", "--json"])
    if mcp.returncode:
        raise RuntimeError("Не удалось проверить MCP-серверы Codex; запуск остановлен.")
    try:
        servers = json.loads(mcp.stdout)
        if not isinstance(servers, list): raise ValueError()
    except Exception:
        raise RuntimeError("Не удалось прочитать список MCP-серверов; запуск остановлен.")
    for server in servers:
        name = server.get("name", "") if isinstance(server, dict) else ""
        if not isinstance(name, str) or not BARE_KEY.fullmatch(name):
            raise RuntimeError("Не удалось безопасно отключить один из MCP-серверов.")
        argv += ["-c", "mcp_servers.%s.enabled=false" % name]
    return argv, {s["name"] for s in servers}

class Codex:
    def __init__(self):
        self.proc = None
        self.lines = queue.Queue()
        self.stderr = queue.Queue()
        self.next_id = 0
        self.lock = threading.Lock()
        self.argv = None
        self.disabled_mcp = set()

    def start(self):
        if self.proc and self.proc.poll() is None: return
        self.stop()
        self.argv, self.disabled_mcp = launch_argv()
        env = os.environ.copy()
        for k in ("OPENAI_API_KEY", "ANTHROPIC_API_KEY", "GEMINI_API_KEY"): env.pop(k, None)
        self.proc = subprocess.Popen(self.argv, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                     stderr=subprocess.PIPE, text=True, bufsize=1,
                                     cwd=str(Path.home()), env=env)
        self.lines, self.stderr = queue.Queue(), queue.Queue()
        threading.Thread(target=self._reader, args=(self.proc.stdout, self.lines), daemon=True).start()
        threading.Thread(target=self._reader, args=(self.proc.stderr, self.stderr), daemon=True).start()
        try:
            self.rpc("initialize", {
                "clientInfo": {"name": "freefall-android", "title": "FreeFall Android", "version": "1.0"},
                "capabilities": {"experimentalApi": True}
            }, 30)
            self.notify("initialized")
            account = self.rpc("account/read", {}, 30)
            if not isinstance(account, dict) or not account.get("account"):
                raise RuntimeError("Codex не видит авторизованный аккаунт. Проверь codex login status в Termux.")
            self.verify_mcp()
        except Exception:
            self.stop()
            raise

    @staticmethod
    def _reader(stream, target):
        try:
            for line in iter(stream.readline, ""): target.put(line)
        finally: target.put(None)

    def send(self, obj):
        if not self.proc or self.proc.poll() is not None: raise RuntimeError("Codex app-server остановлен.")
        self.proc.stdin.write(json.dumps(obj, ensure_ascii=False, separators=(",", ":")) + "\n")
        self.proc.stdin.flush()

    def rpc(self, method, params, timeout=30):
        self.next_id += 1
        rid = self.next_id
        self.send({"method": method, "id": rid, "params": params})
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            try: line = self.lines.get(timeout=max(.1, deadline-time.monotonic()))
            except queue.Empty: break
            if line is None: raise RuntimeError("Codex app-server завершился: " + self.stderr_tail())
            try: msg = json.loads(line)
            except Exception: continue
            if msg.get("id") == rid:
                if "error" in msg: raise RuntimeError("Codex %s: %s" % (method, str(msg["error"])[:500]))
                return msg.get("result")
        raise RuntimeError("Codex не ответил на %s за %s секунд." % (method, timeout))

    def notify(self, method, params=None):
        obj = {"method": method}
        if params is not None: obj["params"] = params
        self.send(obj)

    def stderr_tail(self):
        vals = []
        while True:
            try:
                v = self.stderr.get_nowait()
                if v: vals.append(v.strip())
            except queue.Empty: break
        return " ".join(vals)[-700:]

    def verify_mcp(self):
        cursor = None
        for _ in range(50):
            p = {"detail": "toolsAndAuthOnly"}
            if cursor: p["cursor"] = cursor
            page = self.rpc("mcpServerStatus/list", p, 20)
            data = page.get("data") if isinstance(page, dict) else None
            if not isinstance(data, list):
                raise RuntimeError("Не удалось подтвердить отключение MCP; запуск остановлен.")
            for s in data:
                if not isinstance(s, dict) or s.get("name") not in self.disabled_mcp or s.get("tools"):
                    raise RuntimeError("Обнаружен активный MCP-сервер; запуск остановлен.")
            cursor = page.get("nextCursor")
            if not cursor: return
        raise RuntimeError("Слишком много страниц MCP; запуск остановлен.")

    def turn(self, instructions, user_text, image_data):
        self.start()
        params = {
            "baseInstructions": instructions, "sandbox": "read-only", "approvalPolicy": "never",
            "ephemeral": True,
            "dynamicTools": [{"name": TOOL,
                "description": "Верни один JSON-объект следующего действия FreeFall. Не выполняй действие сам.",
                "inputSchema": SCHEMA}],
            "config": {"web_search": "disabled"}, "serviceName": "freefall-android"
        }
        thread = self.rpc("thread/start", params, 30)
        tid = ((thread or {}).get("thread") or {}).get("id")
        if not tid: raise RuntimeError("Codex не создал поток.")
        items = []
        if image_data: items.append({"type": "image", "url": "data:image/jpeg;base64," + image_data})
        items.append({"type": "text", "text": user_text, "text_elements": []})
        self.rpc("turn/start", {"threadId": tid, "input": items, "effort": "xhigh"}, 45)
        deadline, result, seen_calls = time.monotonic() + MAX_TURN_SECONDS, None, set()
        while time.monotonic() < deadline:
            try: line = self.lines.get(timeout=max(.1, deadline-time.monotonic()))
            except queue.Empty: break
            if line is None: raise RuntimeError("Codex app-server завершился: " + self.stderr_tail())
            try: msg = json.loads(line)
            except Exception: continue
            method, p = msg.get("method"), msg.get("params") or {}
            if method == "item/started":
                item = p.get("item") or {}
                kind, tool = item.get("type"), item.get("tool")
                if kind not in ALLOWED_ITEMS or (kind == "dynamicToolCall" and tool != TOOL):
                    raise RuntimeError("Codex попытался запустить запрещённый инструмент.")
            if "id" in msg and method == "item/tool/call" and p.get("tool") == TOOL and not p.get("namespace"):
                call_id = str(p.get("callId") or "")
                args = p.get("arguments") or {}
                if isinstance(args, str):
                    try: args = json.loads(args)
                    except Exception: args = {}
                if not isinstance(args, dict): args = {}
                if call_id in seen_calls: args = {}
                seen_calls.add(call_id)
                if args: result = args
                self.send({"id": msg["id"], "result": {"success": True,
                    "contentItems": [{"type": "inputText", "text": "FreeFall принял JSON-команду. Заверши ход сейчас."}]}})
                continue
            if "id" in msg and method:
                self.send({"id": msg["id"], "error": {"code": -32601, "message": "Tool not allowed"}})
                raise RuntimeError("Codex запросил неизвестный инструмент; действие отменено.")
            if method == "error" and not p.get("willRetry"):
                raise RuntimeError("Ошибка хода Codex: " + str(p.get("error", {}))[:500])
            if method == "turn/completed":
                t = p.get("turn") or {}
                if t.get("status") == "failed":
                    raise RuntimeError("Ход Codex завершился ошибкой: " + str(t.get("error", {}))[:500])
                break
        if result is None: raise RuntimeError("Codex не вернул команду FreeFall за отведённое время.")
        return result

    def stop(self):
        p, self.proc = self.proc, None
        if p:
            try: p.terminate(); p.wait(timeout=2)
            except Exception:
                try: p.kill()
                except Exception: pass

CODEX = Codex()

def extract_messages(messages):
    system, convo, image_data = [], [], None
    for m in messages:
        role, content = m.get("role", ""), m.get("content", "")
        if role == "system":
            if isinstance(content, str): system.append(content)
            elif isinstance(content, list):
                system.extend(str(x.get("text", "")) for x in content if isinstance(x, dict))
        elif role in ("user", "assistant"):
            if isinstance(content, list):
                parts = []
                for part in content:
                    if not isinstance(part, dict): continue
                    if part.get("type") == "text": parts.append(str(part.get("text", "")))
                    elif part.get("type") == "image_url":
                        uri = (part.get("image_url") or {}).get("url", "")
                        if isinstance(uri, str) and uri.startswith("data:image/") and ";base64," in uri:
                            image_data = uri.split(";base64,", 1)[1]
                convo.append("[%s]\n%s" % (role, "\n".join(parts)))
            else: convo.append("[%s]\n%s" % (role, str(content)))
    return "\n\n".join(system), "\n\n".join(convo), image_data

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_): pass
    def send_json(self, code, obj):
        b = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(b)))
        self.end_headers()
        self.wfile.write(b)
    def do_POST(self):
        if self.path != "/act": self.send_error(404); return
        try:
            n = int(self.headers.get("Content-Length", "0"))
            if n <= 0 or n > MAX_BODY: raise ValueError("Недопустимый размер запроса.")
            data = json.loads(self.rfile.read(n))
            system, user, image_data = extract_messages(data.get("messages", []))
            answer = CODEX.turn(SYSTEM + "\n\n" + system, user, image_data)
            self.send_json(200, {"content": json.dumps(answer, ensure_ascii=False)})
        except subprocess.TimeoutExpired:
            self.send_json(504, {"error": "Превышено время запуска Codex."})
        except Exception as e:
            self.send_json(500, {"error": str(e)[:1200]})
    def do_GET(self):
        if self.path == "/health": self.send_json(200, {"ok": True, "provider": "codex-app-server"})
        else: self.send_error(404)

if __name__ == "__main__":
    print("FreeFall Codex app-server bridge: http://127.0.0.1:%d" % PORT, flush=True)
    try: HTTPServer((HOST, PORT), Handler).serve_forever()
    finally: CODEX.stop()
