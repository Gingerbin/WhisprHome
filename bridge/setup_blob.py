"""Phone setup blob shared between Bridge GUI and Android app."""

from __future__ import annotations

from urllib.parse import parse_qs, quote, unquote, urlparse

SETUP_HEADER = "whisprhome-setup:1"


def build_setup_blob(url: str, api_key: str) -> str:
    url = (url or "").strip()
    api_key = (api_key or "").strip()
    return f"{SETUP_HEADER}\nurl={url}\nkey={api_key}\n"


def build_setup_deeplink(url: str, api_key: str) -> str:
    url = (url or "").strip()
    api_key = (api_key or "").strip()
    return f"whisprhome://setup?url={quote(url, safe='')}&key={quote(api_key, safe='')}"


def parse_setup_blob(raw: str) -> tuple[str, str] | None:
    """Return (url, key) or None if not a recognized setup payload."""
    text = (raw or "").strip()
    if not text:
        return None

    if text.lower().startswith("whisprhome://"):
        parsed = urlparse(text)
        if parsed.scheme.lower() != "whisprhome":
            return None
        qs = parse_qs(parsed.query)
        url = (qs.get("url") or [""])[0]
        key = (qs.get("key") or [""])[0]
        url, key = unquote(url).strip(), unquote(key).strip()
        if url or key:
            return url, key
        return None

    lines = [ln.strip() for ln in text.replace("\r\n", "\n").split("\n") if ln.strip()]
    if not lines:
        return None

    # Accept with or without header for resilience
    if lines[0].lower().startswith("whisprhome-setup"):
        lines = lines[1:]

    url = ""
    key = ""
    for line in lines:
        lower = line.lower()
        if lower.startswith("url="):
            url = line.split("=", 1)[1].strip()
        elif lower.startswith("key="):
            key = line.split("=", 1)[1].strip()

    if url or key:
        return url, key
    return None
