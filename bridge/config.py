"""Persistent WhisprHome bridge settings (API key, port, etc.)."""

from __future__ import annotations

import json
import os
import secrets
import sys
from pathlib import Path


def app_dir() -> Path:
    """Directory for config/logs — next to the exe when frozen, else this folder."""
    if getattr(sys, "frozen", False):
        return Path(sys.executable).resolve().parent
    return Path(__file__).resolve().parent


CONFIG_PATH = app_dir() / "config.json"

DEFAULTS = {
    "host": "0.0.0.0",
    "port": 8787,
    "api_key": "",
    "require_api_key": True,
    "parakeet_model_dir": "",
}


def generate_api_key(length: int = 32) -> str:
    return secrets.token_urlsafe(length)[:length]


def load_config() -> dict:
    data = dict(DEFAULTS)
    if CONFIG_PATH.exists():
        try:
            loaded = json.loads(CONFIG_PATH.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                data.update({k: loaded[k] for k in DEFAULTS if k in loaded})
        except (OSError, json.JSONDecodeError):
            pass

    # Environment overrides (useful for scripts / headless runs)
    if os.environ.get("WHISPR_HOST"):
        data["host"] = os.environ["WHISPR_HOST"].strip() or data["host"]
    if os.environ.get("WHISPR_PORT"):
        try:
            data["port"] = int(os.environ["WHISPR_PORT"])
        except ValueError:
            pass
    if "WHISPR_API_KEY" in os.environ:
        data["api_key"] = os.environ["WHISPR_API_KEY"].strip()
    if os.environ.get("PARAKEET_MODEL_DIR"):
        data["parakeet_model_dir"] = os.environ["PARAKEET_MODEL_DIR"].strip()

    return data


def save_config(data: dict) -> None:
    out = dict(DEFAULTS)
    out.update({k: data.get(k, DEFAULTS[k]) for k in DEFAULTS})
    out["port"] = int(out["port"])
    out["require_api_key"] = bool(out["require_api_key"])
    CONFIG_PATH.write_text(json.dumps(out, indent=2) + "\n", encoding="utf-8")


def ensure_api_key(data: dict | None = None) -> dict:
    """Load config and create a random API key if missing and required."""
    cfg = dict(data or load_config())
    if cfg.get("require_api_key") and not str(cfg.get("api_key") or "").strip():
        cfg["api_key"] = generate_api_key()
        save_config(cfg)
    return cfg
