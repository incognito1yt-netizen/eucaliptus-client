"""
resource_guard.py – RAM monitor for the AI sidecar.
Reads process RSS from /proc/self/status (Linux) or psutil (Windows).
Falls back to a no-op if neither is available.

Hard ceiling: 900 MB. If exceeded, shuts down the server immediately.
"""

from __future__ import annotations
import os
import sys
import threading

_MB = 1024 * 1024
CEILING_MB = 900  # hard limit


def ram_mb() -> float:
    """Return current process RSS in MB."""
    try:
        # Windows: use psutil if available
        import psutil
        return psutil.Process(os.getpid()).memory_info().rss / _MB
    except ImportError:
        pass
    try:
        # Linux fallback: /proc/self/status
        with open("/proc/self/status") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    return int(line.split()[1]) / 1024
    except Exception:
        pass
    return 0.0


def _monitor():
    import time
    while True:
        time.sleep(30)
        mb = ram_mb()
        if mb > CEILING_MB:
            print(f"[AI-Server] RAM {mb:.1f} MB exceeds ceiling {CEILING_MB} MB – shutting down.", flush=True)
            os._exit(1)


# Start monitor thread at import time
_t = threading.Thread(target=_monitor, daemon=True, name="ram-guard")
_t.start()
