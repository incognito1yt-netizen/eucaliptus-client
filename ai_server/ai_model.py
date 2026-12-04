"""
ai_model.py – lightweight local AI model.
"""

from __future__ import annotations
import os, json, math, re
import numpy as np
from pathlib import Path
from intents import MODULES, INTENTS, normalize

# ---------------------------------------------------------------------------
# Vocabulary & vectoriser
# ---------------------------------------------------------------------------

class BagOfWordsVectoriser:
    def __init__(self, vocab: list[str]):
        self.vocab = vocab
        self.idx = {w: i for i, w in enumerate(vocab)}

    def transform(self, text: str) -> np.ndarray:
        words = normalize(text).split()
        vec = np.zeros(len(self.vocab), dtype=np.float32)
        for w in words:
            if w in self.idx:
                vec[self.idx[w]] += 1.0
        n = np.linalg.norm(vec)
        if n > 0:
            vec /= n
        return vec

    @classmethod
    def build(cls, corpus: list[str]) -> "BagOfWordsVectoriser":
        vocab_set: set[str] = set()
        for text in corpus:
            vocab_set.update(normalize(text).split())
        vocab = sorted(vocab_set)
        return cls(vocab)


# ---------------------------------------------------------------------------
# MLP
# ---------------------------------------------------------------------------

def relu(x: np.ndarray) -> np.ndarray:
    return np.maximum(0, x)

def softmax(x: np.ndarray) -> np.ndarray:
    e = np.exp(x - x.max())
    return e / e.sum()

class MLP:
    def __init__(self, n_in: int, n_hidden1: int, n_hidden2: int, n_out: int):
        rng = np.random.default_rng(42)
        self.W1 = rng.standard_normal((n_in, n_hidden1)).astype(np.float32) * math.sqrt(2 / n_in)
        self.b1 = np.zeros(n_hidden1, dtype=np.float32)
        self.W2 = rng.standard_normal((n_hidden1, n_hidden2)).astype(np.float32) * math.sqrt(2 / n_hidden1)
        self.b2 = np.zeros(n_hidden2, dtype=np.float32)
        self.W3 = rng.standard_normal((n_hidden2, n_out)).astype(np.float32) * math.sqrt(2 / n_hidden2)
        self.b3 = np.zeros(n_out, dtype=np.float32)

    def forward(self, x: np.ndarray) -> np.ndarray:
        h1 = relu(x @ self.W1 + self.b1)
        h2 = relu(h1 @ self.W2 + self.b2)
        return softmax(h2 @ self.W3 + self.b3)

    def save(self, path: str):
        np.savez(path, W1=self.W1, b1=self.b1,
                 W2=self.W2, b2=self.b2,
                 W3=self.W3, b3=self.b3)

    @classmethod
    def load(cls, path: str) -> "MLP":
        d = np.load(path + ".npz")
        n_in, n_h1 = d["W1"].shape
        _, n_h2 = d["W2"].shape
        _, n_out = d["W3"].shape
        m = cls(n_in, n_h1, n_h2, n_out)
        m.W1 = d["W1"]; m.b1 = d["b1"]
        m.W2 = d["W2"]; m.b2 = d["b2"]
        m.W3 = d["W3"]; m.b3 = d["b3"]
        return m


# ---------------------------------------------------------------------------
# Training corpus
# ---------------------------------------------------------------------------

TRAINING_CORPUS: list[tuple[str, str]] = [
    # preset_visuals
    ("zrob mi config z ladnymi visualsami", "preset_visuals"),
    ("ladne visualsy", "preset_visuals"),
    ("zrob ladne visualsy", "preset_visuals"),
    ("visualsy", "preset_visuals"),
    ("piekne visualsy", "preset_visuals"),
    ("ustaw visualsy", "preset_visuals"),
    ("visuals pastel", "preset_visuals"),
    ("visuals neon", "preset_visuals"),
    ("fajne visualsy i wyglad", "preset_visuals"),
    ("kolorowy render", "preset_visuals"),
    ("config pod visualsy", "preset_visuals"),
    ("wlacz mi visualsy", "preset_visuals"),
    ("wyglad i visualsy", "preset_visuals"),
    ("zrob mi ladny wyglad", "preset_visuals"),

    # enable_module
    ("włącz killaura", "enable_module"),
    ("odpal aure", "enable_module"),
    ("uruchom sprint", "enable_module"),
    ("aktywuj scaffold", "enable_module"),
    ("włącz sky", "enable_module"),
    ("odpal sky", "enable_module"),
    ("enable killaura", "enable_module"),
    ("odpal worldtime", "enable_module"),
    ("włącz velocity", "enable_module"),
    ("aktywuj autotrap", "enable_module"),
    ("uruchom autototem", "enable_module"),
    ("włącz esp", "enable_module"),
    ("odpal niebo", "enable_module"),
    ("włącz criticals", "enable_module"),
    ("aktywuj bieganie", "enable_module"),
    ("enable auto trap", "enable_module"),
    ("odpal klatke", "enable_module"),
    ("włącz crits", "enable_module"),
    ("uruchom aure", "enable_module"),
    ("enable sprint", "enable_module"),
    ("włącz scaffold walk", "enable_module"),

    # disable_module
    ("wyłącz killaura", "disable_module"),
    ("zatrzymaj aure", "disable_module"),
    ("disable scaffold", "disable_module"),
    ("wyłącz velocity", "disable_module"),
    ("wyłącz sky", "disable_module"),
    ("zatrzymaj sprint", "disable_module"),
    ("deaktywuj autotrap", "disable_module"),
    ("wyłącz esp", "disable_module"),
    ("disable killaura", "disable_module"),
    ("wyłącz autototem", "disable_module"),
    ("zatrzymaj worldtime", "disable_module"),
    ("wyłącz criticals", "disable_module"),
    ("disable sprint", "disable_module"),
    ("wyłącz klatke", "disable_module"),
    ("zatrzymaj aure killaura", "disable_module"),

    # tune_improve
    ("polepsz ustawienia", "tune_improve"),
    ("zmień ustawienia aury", "tune_improve"),
    ("popraw killaura", "tune_improve"),
    ("ulepsz scaffold", "tune_improve"),
    ("ustaw lepsze ustawienia", "tune_improve"),
    ("zmień settingi", "tune_improve"),
    ("popraw velocity", "tune_improve"),
    ("ulepsz aure", "tune_improve"),
    ("zmień range na 3.5", "tune_improve"),
    ("zmień czas na 6000", "tune_improve"),
    ("ustaw delay na 15", "tune_improve"),
    ("popraw ustawienia trapu", "tune_improve"),
    ("zmień ustawienia sky", "tune_improve"),
    ("polepsz autotrap", "tune_improve"),

    # preset_rage
    ("rage setup", "preset_rage"),
    ("hvh mode", "preset_rage"),
    ("full rage", "preset_rage"),
    ("anarchy setup", "preset_rage"),
    ("anarchia", "preset_rage"),
    ("config rage", "preset_rage"),
    ("hvh config", "preset_rage"),

    # preset_legit
    ("legit setup", "preset_legit"),
    ("closet setup", "preset_legit"),
    ("legit aura config", "preset_legit"),
    ("closet safe", "preset_legit"),
    ("config legit", "preset_legit"),

    # preset_fullbox
    ("fullbox setup", "preset_fullbox"),
    ("instant fullbox", "preset_fullbox"),
    ("full box config", "preset_fullbox"),
    ("fullbox craftcube", "preset_fullbox"),
    ("instant box", "preset_fullbox"),

    # query_status
    ("status modulow", "query_status"),
    ("jakie mam wlaczone", "query_status"),
    ("co mam aktywne", "query_status"),
    ("lista modulow", "query_status"),
    ("stan klienta", "query_status"),
    ("what is enabled", "query_status"),
]

INTENT_IDS = [i["id"] for i in INTENTS]


class IntentClassifier:
    def __init__(self, retrain: bool = False):
        texts = [t for t, _ in TRAINING_CORPUS]
        self.vectoriser = BagOfWordsVectoriser.build(texts)
        n_in = len(self.vectoriser.vocab)
        n_out = len(INTENT_IDS)

        weights_path = Path(__file__).parent / "model_weights"
        if not retrain and (weights_path.with_suffix(".npz")).exists():
            try:
                self.mlp = MLP.load(str(weights_path))
                if self.mlp.W1.shape[0] == n_in and self.mlp.W3.shape[1] == n_out:
                    return
            except Exception:
                pass

        self.mlp = MLP(n_in, 128, 64, n_out)
        self._train()
        self.mlp.save(str(weights_path))

    def _train(self):
        texts = [t for t, _ in TRAINING_CORPUS]
        labels_raw = [l for _, l in TRAINING_CORPUS]
        label_map = {lid: i for i, lid in enumerate(INTENT_IDS)}
        labels = np.array([label_map[l] for l in labels_raw], dtype=np.int32)
        X = np.stack([self.vectoriser.transform(t) for t in texts])

        lr = 0.05
        epochs = 400
        n = len(X)

        for epoch in range(epochs):
            perm = np.random.permutation(n)
            X, labels = X[perm], labels[perm]
            total_loss = 0.0

            for i in range(n):
                x = X[i]
                y = labels[i]

                h1_pre = x @ self.mlp.W1 + self.mlp.b1
                h1 = relu(h1_pre)
                h2_pre = h1 @ self.mlp.W2 + self.mlp.b2
                h2 = relu(h2_pre)
                logits = h2 @ self.mlp.W3 + self.mlp.b3
                probs = softmax(logits)

                total_loss -= math.log(probs[y] + 1e-9)

                d_logits = probs.copy()
                d_logits[y] -= 1.0

                dW3 = np.outer(h2, d_logits)
                db3 = d_logits
                d_h2 = d_logits @ self.mlp.W3.T
                d_h2 *= (h2_pre > 0)

                dW2 = np.outer(h1, d_h2)
                db2 = d_h2
                d_h1 = d_h2 @ self.mlp.W2.T
                d_h1 *= (h1_pre > 0)

                dW1 = np.outer(x, d_h1)
                db1 = d_h1

                self.mlp.W3 -= lr * dW3; self.mlp.b3 -= lr * db3
                self.mlp.W2 -= lr * dW2; self.mlp.b2 -= lr * db2
                self.mlp.W1 -= lr * dW1; self.mlp.b1 -= lr * db1

    def predict(self, text: str) -> tuple[str, float]:
        vec = self.vectoriser.transform(text)
        probs = self.mlp.forward(vec)
        idx = int(np.argmax(probs))
        return INTENT_IDS[idx], float(probs[idx])


def resolve_module(text: str) -> str | None:
    norm = normalize(text)
    for mod_name, info in MODULES.items():
        for alias in sorted(info["aliases"], key=len, reverse=True):
            if normalize(alias) in norm:
                return mod_name
    return None

_NUMBER_RE = re.compile(r"(\d+(?:[.,]\d+)?)")

def extract_number(text: str) -> float | None:
    m = _NUMBER_RE.search(text)
    if m:
        return float(m.group(1).replace(",", "."))
    return None

def extract_choice(text: str, options: list[str]) -> str | None:
    norm = normalize(text)
    for opt in options:
        if normalize(opt) in norm:
            return opt
    return None
