#!/usr/bin/env python3
"""Local FreeFall -> Codex CLI bridge. Binds only to 127.0.0.1."""
import base64, json, os, subprocess, tempfile
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

PORT = 8765
MAX_BODY = 18 * 1024 * 1024
SCHEMA = {
    "type": "object",
    "properties": {
        "thought": {"type": "string"}, "action": {"type": "string"},
        "actions": {"type": "array", "items": {"type": "object"}},
        "answer": {"type": "string"}, "question": {"type": "string"}
    },
    "anyOf": [{"required": ["action"]}, {"required": ["actions"]},
              {"required": ["answer"]}, {"required": ["question"]}],
    "additionalProperties": True
}
SYSTEM = """You are FreeFall, an Android visual assistant. Return ONLY one JSON object matching the schema.
Use only the Android action protocol described in the supplied system prompt. Never use shell commands, tools,
MCP, browser, or attempt to access files. Inspect only the provided screenshot and screen text.
For games, assist with navigation, exploration, gathering resources, inventory, crafting and building only.
Do not automate attacks, fighting, targeting or harming other players or people.
Never claim an action succeeded unless the screen/history confirms it. Ask before purchases, payments,
sending messages, deleting data or changing account/security settings. Batch only predictable actions.
"""
def text_content(v):
    if isinstance(v, str): return v
    if isinstance(v, list):
        return "\n".join(str(x.get("text", "")) for x in v if isinstance(x, dict))
    return ""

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
        if self.path != "/act":
            self.send_error(404); return
        try:
            n = int(self.headers.get("Content-Length", "0"))
            if n <= 0 or n > MAX_BODY: raise ValueError("Invalid request size")
            data = json.loads(self.rfile.read(n))
            system, user, image_data = "", "", None
            for m in data.get("messages", []):
                role, content = m.get("role", ""), m.get("content", "")
                if role == "system": system += text_content(content) + "\n"
                elif role == "user":
                    if isinstance(content, list):
                        for part in content:
                            if part.get("type") == "text": user += part.get("text", "") + "\n"
                            elif part.get("type") == "image_url":
                                uri = part.get("image_url", {}).get("url", "")
                                if uri.startswith("data:image/") and ";base64," in uri:
                                    image_data = uri.split(";base64,", 1)[1]
                    else: user += text_content(content) + "\n"
            prompt = SYSTEM + "\n" + system + "\n\nCURRENT TURN:\n" + user
            with tempfile.TemporaryDirectory(prefix="freefall-") as td:
                root = Path(td); schema = root / "schema.json"; output = root / "answer.json"
                schema.write_text(json.dumps(SCHEMA), encoding="utf-8")
                # Match the original FreeFall security model: disable every known
                # execution/integration feature and explicitly turn off configured MCP servers.
                features = subprocess.run(["codex", "features", "list"], text=True,
                                          capture_output=True, timeout=15)
                if features.returncode != 0:
                    raise RuntimeError("Не удалось проверить возможности Codex; запуск заблокирован.")
                available = {line.split()[0] for line in features.stdout.splitlines() if line.strip()}
                if "shell_tool" not in available:
                    raise RuntimeError("Эта версия Codex не позволяет отключить shell_tool; обнови Codex.")
                disabled = ["shell_tool", "unified_exec", "apps", "plugins", "browser_use",
                            "browser_use_external", "computer_use", "in_app_browser",
                            "image_generation", "multi_agent", "multi_agent_v2", "memories",
                            "hooks", "goals", "web_search_request", "web_search_cached",
                            "standalone_web_search", "skill_mcp_dependency_install",
                            "request_permissions_tool"]
                cmd = ["codex", "exec", "--ephemeral", "--sandbox", "read-only",
                       "--ask-for-approval", "never", "--json", "--skip-git-repo-check",
                       "--output-schema", str(schema), "--output-last-message", str(output)]
                for feature in disabled:
                    if feature in available:
                        cmd += ["--disable", feature]
                mcp = subprocess.run(["codex", "mcp", "list", "--json"], text=True,
                                     capture_output=True, timeout=15)
                if mcp.returncode != 0:
                    raise RuntimeError("Не удалось проверить MCP-серверы Codex; запуск заблокирован.")
                servers = json.loads(mcp.stdout)
                import re
                for server in servers:
                    name = server.get("name", "") if isinstance(server, dict) else ""
                    if not re.fullmatch(r"[A-Za-z0-9_-]+", name):
                        raise RuntimeError("Не удалось безопасно отключить MCP-сервер Codex.")
                    cmd += ["--config", "mcp_servers.%s.enabled=false" % name]
                if image_data:
                    image = root / "screen.jpg"
                    image.write_bytes(base64.b64decode(image_data, validate=True))
                    cmd += ["--image", str(image)]
                cmd += ["-"]
                env = os.environ.copy()
                env.pop("OPENAI_API_KEY", None); env.pop("ANTHROPIC_API_KEY", None)
                proc = subprocess.run(cmd, input=prompt, text=True, capture_output=True,
                                       timeout=165, cwd=td, env=env)
                if proc.returncode != 0:
                    raise RuntimeError((proc.stderr or proc.stdout or "Codex CLI failed")[-1500:])
                if not output.exists(): raise RuntimeError("Codex не создал JSON-ответ")
                answer = output.read_text(encoding="utf-8").strip()
                json.loads(answer)
            self.send_json(200, {"content": answer})
        except subprocess.TimeoutExpired:
            self.send_json(504, {"error": "Codex превысил лимит ожидания 165 секунд"})
        except Exception as e:
            self.send_json(500, {"error": str(e)[:1600]})

if __name__ == "__main__":
    print("FreeFall Codex bridge слушает только 127.0.0.1:%d" % PORT, flush=True)
    HTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
