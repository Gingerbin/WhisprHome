"""Resolve / download the Parakeet ONNX model without requiring Spokenly."""

from __future__ import annotations

from pathlib import Path

SPOKENLY_MODEL_DIR = (
    Path.home() / "AppData/Local/app.spokenly.windows/models/parakeet-tdt-0.6b-v3-int8"
)
WHISPR_MODEL_DIR = Path.home() / "AppData/Local/WhisprHome/models/parakeet-tdt-0.6b-v3-int8"
HF_REPO_ID = "istupakov/parakeet-tdt-0.6b-v3-onnx"
HF_ALLOW_PATTERNS = [
    "config.json",
    "vocab.txt",
    "nemo128.onnx",
    "encoder-model.int8.onnx",
    "encoder-model.int8.onnx.data",
    "decoder_joint-model.int8.onnx",
    "decoder_joint-model.int8.onnx.data",
]


def model_dir_ready(path: Path | None) -> bool:
    if path is None or not path.is_dir():
        return False
    has_encoder = any(path.glob("encoder-model*.onnx"))
    has_decoder = any(path.glob("decoder_joint-model*.onnx"))
    has_vocab = (path / "vocab.txt").exists()
    return has_encoder and has_decoder and has_vocab


def candidate_model_dirs(configured: str | None = None) -> list[Path]:
    out: list[Path] = []
    configured = (configured or "").strip()
    if configured:
        out.append(Path(configured).expanduser())
    out.append(SPOKENLY_MODEL_DIR)
    out.append(WHISPR_MODEL_DIR)
    # Deduplicate while preserving order
    seen: set[str] = set()
    unique: list[Path] = []
    for path in out:
        key = str(path.resolve()) if path.exists() else str(path)
        if key in seen:
            continue
        seen.add(key)
        unique.append(path)
    return unique


def find_existing_model_dir(configured: str | None = None) -> Path | None:
    for path in candidate_model_dirs(configured):
        if model_dir_ready(path):
            return path
    return None


def download_parakeet_model(
    dest: Path | None = None,
    *,
    progress_callback=None,
) -> Path:
    """Download int8 Parakeet TDT v3 ONNX into a local WhisprHome folder."""
    dest = dest or WHISPR_MODEL_DIR
    dest.mkdir(parents=True, exist_ok=True)
    if model_dir_ready(dest):
        if progress_callback:
            progress_callback(f"Model already present at {dest}")
        return dest

    if progress_callback:
        progress_callback(f"Downloading {HF_REPO_ID} (one-time, ~700MB)…")

    from huggingface_hub import snapshot_download

    snapshot_download(
        repo_id=HF_REPO_ID,
        local_dir=str(dest),
        allow_patterns=HF_ALLOW_PATTERNS,
    )
    if not model_dir_ready(dest):
        raise FileNotFoundError(
            f"Download finished but model files are incomplete in {dest}. "
            f"Check network access to Hugging Face ({HF_REPO_ID}).",
        )
    if progress_callback:
        progress_callback(f"Model ready at {dest}")
    return dest


def ensure_model_dir(configured: str | None = None, *, allow_download: bool = True) -> Path:
    """
    Prefer Spokenly / configured path; otherwise use or download into WhisprHome's folder.
    Existing installs with Spokenly are unchanged.
    """
    existing = find_existing_model_dir(configured)
    if existing is not None:
        return existing
    if not allow_download:
        raise FileNotFoundError(
            "Parakeet model folder not found. Install Spokenly and download Parakeet TDT 0.6B v3, "
            f"or set the model path. Expected e.g. {SPOKENLY_MODEL_DIR}",
        )
    return download_parakeet_model(WHISPR_MODEL_DIR)
