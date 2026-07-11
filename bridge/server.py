"""
WhisprHome bridge — NVIDIA Parakeet TDT v3 over Tailscale.

Reuses the same ONNX Parakeet model Spokenly already installed on this PC
(under AppData\\Local\\app.spokenly.windows\\models\\parakeet-tdt-0.6b-v3-int8).
"""

from __future__ import annotations

import os
import shutil
import subprocess
import tempfile
import threading
import uuid
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse, PlainTextResponse

from config import ensure_api_key, load_config
from model_resolve import ensure_model_dir, find_existing_model_dir

APP_NAME = "WhisprHome Parakeet Bridge"
VERSION = "3.2.0"

_cfg = ensure_api_key()
DEFAULT_PORT = int(_cfg.get("port", 8787))
API_KEY = str(_cfg.get("api_key") or "").strip()
REQUIRE_API_KEY = bool(_cfg.get("require_api_key", True))

DEFAULT_MODEL_DIR = Path.home() / "AppData/Local/app.spokenly.windows/models/parakeet-tdt-0.6b-v3-int8"
_model_dir_override = str(_cfg.get("parakeet_model_dir") or "").strip()
_env_model = os.environ.get("PARAKEET_MODEL_DIR", "").strip()
_initial = find_existing_model_dir(_env_model or _model_dir_override) or Path(
    _env_model or _model_dir_override or str(DEFAULT_MODEL_DIR),
).expanduser()
PARAKEET_MODEL_DIR = _initial
PARAKEET_MODEL_TYPE = os.environ.get("PARAKEET_MODEL_TYPE", "nemo-conformer-tdt").strip()
PARAKEET_QUANTIZATION = os.environ.get("PARAKEET_QUANTIZATION", "int8").strip() or None
PARAKEET_PROVIDERS = [
    p.strip()
    for p in os.environ.get(
        "PARAKEET_PROVIDERS",
        "CUDAExecutionProvider,CPUExecutionProvider",
    ).split(",")
    if p.strip()
]

app_state: dict = {
    "model": None,
    "error": None,
    "providers": [],
}
_model_lock = threading.Lock()


def reload_runtime_config() -> None:
    """Refresh API key / port-related settings from disk (used by GUI)."""
    global API_KEY, REQUIRE_API_KEY, DEFAULT_PORT, PARAKEET_MODEL_DIR, _cfg
    _cfg = load_config()
    API_KEY = str(_cfg.get("api_key") or "").strip()
    REQUIRE_API_KEY = bool(_cfg.get("require_api_key", True))
    DEFAULT_PORT = int(_cfg.get("port", 8787))
    override = str(_cfg.get("parakeet_model_dir") or "").strip()
    env_override = os.environ.get("PARAKEET_MODEL_DIR", "").strip()
    found = find_existing_model_dir(env_override or override)
    PARAKEET_MODEL_DIR = found or Path(env_override or override or str(DEFAULT_MODEL_DIR)).expanduser()


def effective_api_key() -> str:
    if REQUIRE_API_KEY:
        return API_KEY
    return API_KEY  # still accepted if present


def _require_auth(authorization: str | None, x_api_key: str | None) -> None:
    key = effective_api_key()
    if not REQUIRE_API_KEY and not key:
        return
    if REQUIRE_API_KEY and not key:
        raise HTTPException(
            status_code=503,
            detail="Server API key is not configured. Open the WhisprHome bridge GUI and generate one.",
        )
    token = None
    if authorization and authorization.lower().startswith("bearer "):
        token = authorization[7:].strip()
    elif x_api_key:
        token = x_api_key.strip()
    if token != key:
        raise HTTPException(status_code=401, detail="Invalid or missing API key")


def _load_model():
    global PARAKEET_MODEL_DIR
    if app_state["model"] is not None:
        return app_state["model"]
    with _model_lock:
        if app_state["model"] is not None:
            return app_state["model"]
        try:
            PARAKEET_MODEL_DIR = ensure_model_dir(
                str(PARAKEET_MODEL_DIR),
                allow_download=True,
            )
        except Exception as exc:  # noqa: BLE001
            raise FileNotFoundError(
                f"Parakeet model not available ({exc}). "
                "Open the Bridge GUI and click Download model, or install Spokenly's Parakeet.",
            ) from exc
        import onnx_asr

        print(
            f"Loading Parakeet from {PARAKEET_MODEL_DIR} "
            f"(type={PARAKEET_MODEL_TYPE}, quantization={PARAKEET_QUANTIZATION})…",
        )
        model = onnx_asr.load_model(
            PARAKEET_MODEL_TYPE,
            str(PARAKEET_MODEL_DIR),
            quantization=PARAKEET_QUANTIZATION,
            providers=PARAKEET_PROVIDERS,
        )
        app_state["model"] = model
        app_state["error"] = None
        app_state["providers"] = list(PARAKEET_PROVIDERS)
        print("Parakeet model ready.")
        return model


def _suffix_for_upload(filename: str | None, content_type: str | None) -> str:
    name = (filename or "").lower()
    ctype = (content_type or "").lower()
    for ext in (".m4a", ".mp3", ".wav", ".webm", ".ogg", ".flac", ".aac", ".mp4", ".caf"):
        if name.endswith(ext):
            return ext
    if "webm" in ctype:
        return ".webm"
    if "ogg" in ctype:
        return ".ogg"
    if "wav" in ctype:
        return ".wav"
    if "mpeg" in ctype or "mp3" in ctype:
        return ".mp3"
    if "mp4" in ctype or "m4a" in ctype or "aac" in ctype:
        return ".m4a"
    return ".m4a"


def _ensure_wav(audio_path: Path) -> Path:
    if audio_path.suffix.lower() == ".wav":
        return audio_path
    if shutil.which("ffmpeg") is None:
        raise HTTPException(
            status_code=503,
            detail="ffmpeg not found on PATH (needed to decode phone recordings)",
        )
    out = audio_path.with_suffix(".wav")
    cmd = [
        "ffmpeg",
        "-y",
        "-i",
        str(audio_path),
        "-ac",
        "1",
        "-ar",
        "16000",
        "-sample_fmt",
        "s16",
        str(out),
    ]
    completed = subprocess.run(cmd, capture_output=True, text=True, check=False)
    if completed.returncode != 0 or not out.exists():
        err = (completed.stderr or completed.stdout or "").strip()[-500:]
        raise HTTPException(status_code=502, detail=f"ffmpeg conversion failed: {err}")
    return out


def _transcribe(audio_path: Path) -> str:
    try:
        model = _load_model()
    except Exception as exc:  # noqa: BLE001
        app_state["error"] = str(exc)
        raise HTTPException(status_code=503, detail=f"Parakeet model failed to load: {exc}") from exc

    wav_path = _ensure_wav(audio_path)
    try:
        result = model.recognize(str(wav_path))
    except Exception as exc:  # noqa: BLE001
        raise HTTPException(status_code=502, detail=f"Transcription failed: {exc}") from exc
    finally:
        if wav_path != audio_path:
            wav_path.unlink(missing_ok=True)

    text = (result if isinstance(result, str) else str(result)).strip()
    if not text:
        raise HTTPException(status_code=502, detail="Parakeet returned empty transcript")
    return text


async def _save_upload(upload: UploadFile) -> Path:
    suffix = _suffix_for_upload(upload.filename, upload.content_type)
    tmp = Path(tempfile.gettempdir()) / f"whisprhome-{uuid.uuid4().hex}{suffix}"
    data = await upload.read()
    if not data:
        raise HTTPException(status_code=400, detail="Empty audio upload")
    tmp.write_bytes(data)
    return tmp


@asynccontextmanager
async def lifespan(_app: FastAPI):
    reload_runtime_config()
    try:
        _load_model()
    except Exception as exc:  # noqa: BLE001
        app_state["error"] = str(exc)
        print(f"WARNING: Parakeet model not ready yet: {exc}")
    yield


app = FastAPI(title=APP_NAME, version=VERSION, lifespan=lifespan)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)


@app.get("/")
@app.get("/health")
def health() -> dict:
    ready = app_state["model"] is not None and app_state["error"] is None
    return {
        "ok": True,
        "service": APP_NAME,
        "version": VERSION,
        "engine": "parakeet-tdt-0.6b-v3",
        "model": "parakeet-tdt-0.6b-v3-int8",
        "model_dir": str(PARAKEET_MODEL_DIR),
        "device": ",".join(app_state["providers"]) or "unknown",
        "ready": ready,
        "whisper_ready": ready,
        "spokenly": ready,
        "error": app_state["error"],
        "auth_required": bool(REQUIRE_API_KEY and API_KEY),
    }


@app.post("/inference")
async def inference(
    file: UploadFile = File(...),
    authorization: str | None = Header(default=None),
    x_api_key: str | None = Header(default=None),
) -> JSONResponse:
    _require_auth(authorization, x_api_key)
    path = await _save_upload(file)
    try:
        text = _transcribe(path)
        return JSONResponse({"text": text})
    finally:
        path.unlink(missing_ok=True)


@app.post("/v1/audio/transcriptions")
async def openai_transcriptions(
    file: UploadFile = File(...),
    model: str | None = Form(default=None),
    response_format: str = Form(default="json"),
    language: str | None = Form(default=None),
    authorization: str | None = Header(default=None),
    x_api_key: str | None = Header(default=None),
):
    _require_auth(authorization, x_api_key)
    _ = model, language
    path = await _save_upload(file)
    try:
        text = _transcribe(path)
        fmt = (response_format or "json").lower()
        if fmt == "text":
            return PlainTextResponse(text)
        return JSONResponse({"text": text})
    finally:
        path.unlink(missing_ok=True)


def main() -> None:
    import uvicorn

    cfg = ensure_api_key()
    reload_runtime_config()
    host = str(cfg.get("host") or "0.0.0.0")
    port = int(cfg.get("port") or 8787)
    print(f"{APP_NAME} v{VERSION}")
    print(f"Listening on http://{host}:{port}")
    print(f"Model dir: {PARAKEET_MODEL_DIR}")
    if REQUIRE_API_KEY and API_KEY:
        print("API key auth: enabled (see bridge/config.json or the GUI)")
    elif API_KEY:
        print("API key auth: optional key present")
    else:
        print("API key auth: disabled")
    print("Point the Android app at your Tailscale URL + paste the same API key.")
    uvicorn.run(app, host=host, port=port, log_level="info")


if __name__ == "__main__":
    main()
