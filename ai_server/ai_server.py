"""
ai_server.py – Eucaliptus Client local AI sidecar.
"""

from __future__ import annotations

import json
import os
import sys
import traceback
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))

import resource_guard
from ai_model import IntentClassifier, resolve_module, extract_number, extract_choice, MODULES, normalize
from intents import INTENTS

print("[AI-Server] Loading model...", flush=True)
CLASSIFIER = IntentClassifier()
print(f"[AI-Server] Model ready. Vocab size: {len(CLASSIFIER.vectoriser.vocab)}", flush=True)


def build_response(prompt: str) -> dict:
    norm = normalize(prompt)

    # Fast semantic rule matching for common compound expressions
    if "visual" in norm or "wyglad" in norm or "render" in norm:
        modules_out = _preset_visuals(norm)
        return {
            "summary": "Skonfigurowano estetyczny profil graficzny (Visuals / Render).",
            "modules": modules_out,
            "debug": {"intent": "preset_visuals", "confidence": 1.0, "module": None}
        }

    intent_id, confidence = CLASSIFIER.predict(prompt)
    module_name = resolve_module(prompt)

    modules_out: dict = {}
    summary = ""

    if intent_id == "preset_visuals":
        modules_out = _preset_visuals(norm)
        summary = "Skonfigurowano estetyczny profil graficzny (Visuals / Render)."

    elif intent_id == "enable_module":
        if module_name:
            modules_out[module_name] = {"enabled": True}
            summary = f"Włączono moduł {module_name}."
        else:
            summary = "Nie znaleziono modułu do włączenia."

    elif intent_id == "disable_module":
        if module_name:
            modules_out[module_name] = {"enabled": False}
            summary = f"Wyłączono moduł {module_name}."
        else:
            summary = "Nie znaleziono modułu do wyłączenia."

    elif intent_id == "tune_improve":
        if module_name:
            mod_info = MODULES.get(module_name, {})
            settings = mod_info.get("settings", {})
            change: dict = {"enabled": True}

            only_improve = not any(c.isdigit() for c in prompt)

            if only_improve:
                modules_out[module_name] = {"enabled": True}
                summary = f"Włączono {module_name} (ustawienia zachowane)."
            else:
                for sname, sinfo in settings.items():
                    if sinfo["type"] in ("float", "int"):
                        num = extract_number(prompt)
                        if num is not None:
                            lo = sinfo.get("min", -1e9)
                            hi = sinfo.get("max", 1e9)
                            val = max(lo, min(hi, num))
                            if sinfo["type"] == "int":
                                val = int(round(val))
                            change[sname] = val
                    elif sinfo["type"] == "choice":
                        ch = extract_choice(prompt, sinfo["options"])
                        if ch:
                            change[sinfo["options"][0]] = ch
                modules_out[module_name] = change
                summary = f"Zaktualizowano ustawienia {module_name}."
        else:
            summary = "Włączono aktywne moduły (ustawienia zachowane)."
            modules_out = {}

    elif intent_id == "preset_rage":
        modules_out = _preset_rage()
        summary = "Zastosowano preset Rage (HvH / Anarchy)."

    elif intent_id == "preset_legit":
        modules_out = _preset_legit()
        summary = "Zastosowano preset Legit (Closet Safe)."

    elif intent_id == "preset_fullbox":
        modules_out = _preset_fullbox()
        summary = "Zastosowano preset Instant Fullbox (CraftCube)."

    elif intent_id == "query_status":
        summary = "Zapytaj o status modułów bezpośrednio w kliencie."

    else:
        if module_name:
            modules_out[module_name] = {"enabled": True}
            summary = f"Włączono {module_name} (domyślna akcja)."
        else:
            summary = f"Niezrozumiane polecenie (intent={intent_id}, pewność={confidence:.2f})."

    return {
        "summary": summary,
        "modules": modules_out,
        "debug": {
            "intent": intent_id,
            "confidence": round(confidence, 4),
            "module": module_name,
        },
    }


def _preset_visuals(norm: str) -> dict:
    is_clean = "clean" in norm or "minimal" in norm or "czysty" in norm
    return {
        "ESP": {
            "enabled": True,
            "Mode": "Box",
            "Box Outline": True,
            "Health Bar": True,
            "Armor Bar": not is_clean,
            "Name Tag": True,
        },
        "Fullbright": {"enabled": True},
        "Attack Ring": {
            "enabled": not is_clean,
        },
        "Target ESP": {
            "enabled": not is_clean,
        },
        "China Hat": {
            "enabled": not is_clean,
        },
        "Sky": {
            "enabled": True,
            "Clouds": "Hide",
        },
        "World Time": {
            "enabled": True,
            "Time": 18000,
        },
    }


def _preset_rage() -> dict:
    return {
        "Kill Aura": {
            "enabled": True,
            "Range": 5.0,
            "Rotate": True,
            "Rotation Mode": "Silent",
            "Rotation Speed": 60.0,
            "Through Walls": True,
            "Hurt Delay (ticks)": 0,
            "Only Weapon": False,
        },
        "Auto Trap": {
            "enabled": True,
            "Delay (ms)": 15,
            "Blocks Per Tick": 4,
            "Rotation": "Server",
            "Rotate Speed": 75.0,
            "Auto Jump": True,
            "Swing": True,
        },
        "Velocity": {"enabled": True, "Mode": "Cancel"},
        "Auto Totem": {"enabled": True},
        "Sprint": {"enabled": True, "Mode": "Omni"},
    }


def _preset_legit() -> dict:
    return {
        "Kill Aura": {
            "enabled": True,
            "Range": 3.1,
            "Rotate": True,
            "Rotation Mode": "Legit",
            "Rotation Speed": 18.0,
            "Through Walls": False,
            "Hurt Delay (ticks)": 2,
            "Only Weapon": True,
            "Auto Weapon": True,
        },
        "Auto Trap": {
            "enabled": True,
            "Delay (ms)": 150,
            "Blocks Per Tick": 1,
            "Rotation": "Client",
            "Rotate Speed": 35.0,
            "Auto Jump": True,
        },
        "Velocity": {"enabled": False},
        "Sprint": {"enabled": True, "Mode": "Legit"},
    }


def _preset_fullbox() -> dict:
    return {
        "Kill Aura": {
            "enabled": True,
            "Range": 3.1,
            "Rotate": True,
            "Rotation Mode": "CraftCube",
            "Rotation Speed": 25.0,
            "Through Walls": False,
            "Hurt Delay (ticks)": 2,
            "Only Weapon": True,
            "Pause While Eating": True,
        },
        "Auto Trap": {
            "enabled": True,
            "Anti Flag": True,
            "Delay (ms)": 150,
            "Blocks Per Tick": 1,
            "Rotation": "CraftCube",
            "Rotate Speed": 35.0,
            "Auto Jump": True,
            "Pause While Eating": True,
            "Swing": True,
        },
        "Velocity": {"enabled": True, "Mode": "Jump Reset"},
        "Auto Totem": {"enabled": True, "Pause While Eating": True},
        "Sprint": {"enabled": True, "Mode": "Legit"},
    }


class AiHandler(BaseHTTPRequestHandler):
    def log_message(self, format, *args):
        pass

    def do_GET(self):
        if self.path == "/health":
            import resource_guard
            payload = json.dumps({"status": "ok", "ram_mb": resource_guard.ram_mb()}).encode()
            self._send(200, payload)
        else:
            self._send(404, b'{"error":"not found"}')

    def do_POST(self):
        if self.path != "/infer":
            self._send(404, b'{"error":"not found"}')
            return
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(length)
        try:
            data = json.loads(body)
            prompt = str(data.get("prompt", "")).strip()
            if not prompt:
                self._send(400, b'{"error":"empty prompt"}')
                return
            result = build_response(prompt)
            self._send(200, json.dumps(result, ensure_ascii=False).encode("utf-8"))
        except Exception:
            tb = traceback.format_exc()
            print(f"[AI-Server] Error: {tb}", flush=True)
            self._send(500, json.dumps({"error": tb}).encode())

    def _send(self, code: int, body: bytes):
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


PORT = int(os.environ.get("AI_SERVER_PORT", "19242"))

if __name__ == "__main__":
    server = HTTPServer(("127.0.0.1", PORT), AiHandler)
    print(f"[AI-Server] Listening on 127.0.0.1:{PORT}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("[AI-Server] Stopped.", flush=True)
