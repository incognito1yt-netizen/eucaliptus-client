"""
intents.py – knowledge base: modules, intent tokens, presets.
"""

DIACRITIC_MAP = str.maketrans(
    "ąćęłńóśźżĄĆĘŁŃÓŚŹŻ",
    "acelnoSZZACELNOSZZ"
)

def normalize(text: str) -> str:
    return text.lower().translate(DIACRITIC_MAP)

MODULES = {
    "Kill Aura": {
        "aliases": ["aura", "killaura", "ka", "bicie", "kill aura"],
        "settings": {
            "Range":           {"type": "float",  "min": 2.5, "max": 6.0, "default": 3.1},
            "Rotate":          {"type": "bool",   "default": True},
            "Rotation Mode":   {"type": "choice", "options": ["Legit","Silent","CraftCube"], "default": "Legit"},
            "Rotation Speed":  {"type": "float",  "min": 10.0, "max": 90.0, "default": 18.0},
            "Only Weapon":     {"type": "bool",   "default": True},
            "Auto Weapon":     {"type": "bool",   "default": True},
            "Through Walls":   {"type": "bool",   "default": False},
            "Hurt Delay (ticks)": {"type": "int", "min": 0, "max": 4, "default": 2},
        },
    },
    "Auto Trap": {
        "aliases": ["autotrap", "trap", "klatka"],
        "settings": {
            "Delay (ms)":     {"type": "int",   "min": 0,   "max": 500, "default": 50},
            "Blocks Per Tick":{"type": "int",   "min": 1,   "max": 6,   "default": 2},
            "Rotation":       {"type": "choice","options": ["Client","Server","None"], "default": "Server"},
            "Rotate Speed":   {"type": "float", "min": 10,  "max": 90,  "default": 60.0},
            "Auto Jump":      {"type": "bool",  "default": True},
            "Swing":          {"type": "bool",  "default": True},
        },
    },
    "Velocity": {
        "aliases": ["velocity", "antikb", "kb", "odrzut"],
        "settings": {
            "Mode": {"type": "choice", "options": ["Jump Reset", "Reduce", "Cancel"], "default": "Jump Reset"},
            "Horizontal (%)": {"type": "float", "min": 0.0, "max": 100.0, "default": 60.0},
            "Vertical (%)": {"type": "float", "min": 0.0, "max": 100.0, "default": 100.0},
            "Chance (%)": {"type": "int", "min": 0, "max": 100, "default": 100},
        },
    },
    "Sky": {
        "aliases": ["sky", "niebo", "skies", "customsky"],
        "settings": {
            "Clouds": {"type": "choice", "options": ["Hide","Vanilla"], "default": "Hide"},
        },
    },
    "World Time": {
        "aliases": ["worldtime", "time", "czas", "godzina"],
        "settings": {
            "Time": {"type": "int", "min": 0, "max": 23999, "default": 6000},
        },
    },
    "Sprint": {
        "aliases": ["sprint", "bieganie"],
        "settings": {
            "Mode": {"type": "choice", "options": ["Omni","Legit"], "default": "Omni"},
        },
    },
    "Scaffold": {
        "aliases": ["scaffold", "scaffold walk", "bridging"],
        "settings": {
            "Delay (ms)": {"type": "int", "min": 0, "max": 200, "default": 0},
            "Safe Walk":  {"type": "bool", "default": True},
        },
    },
    "ESP": {
        "aliases": ["esp", "boxesp", "entities"],
        "settings": {
            "Mode": {"type": "choice", "options": ["Box","Outline","Corner"], "default": "Box"},
        },
    },
    "Attack Ring": {
        "aliases": ["attackring", "ring", "pierscien", "pierscien ataku"],
        "settings": {},
    },
    "Target ESP": {
        "aliases": ["targetesp", "target"],
        "settings": {},
    },
    "China Hat": {
        "aliases": ["chinahat", "hat", "kapelusz"],
        "settings": {},
    },
    "Fullbright": {
        "aliases": ["fullbright", "jasnosc", "gamma"],
        "settings": {},
    },
    "Auto Totem": {
        "aliases": ["autototem", "totem"],
        "settings": {},
    },
    "Criticals": {
        "aliases": ["criticals", "crits", "krytyczne"],
        "settings": {},
    },
}

INTENTS = [
    {
        "id": "enable_module",
        "action": "enable_module",
    },
    {
        "id": "disable_module",
        "action": "disable_module",
    },
    {
        "id": "tune_improve",
        "action": "tune_improve",
    },
    {
        "id": "preset_visuals",
        "action": "preset_visuals",
    },
    {
        "id": "preset_rage",
        "action": "preset",
        "preset": "rage",
    },
    {
        "id": "preset_legit",
        "action": "preset",
        "preset": "legit",
    },
    {
        "id": "preset_fullbox",
        "action": "preset",
        "preset": "fullbox",
    },
    {
        "id": "query_status",
        "action": "query_status",
    },
]
