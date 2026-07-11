# WhisprHome

Wispr Flow–style floating mic for Android. Your phone records audio and sends it over **Tailscale** to **NVIDIA Parakeet TDT v3** on your home PC, then inserts the transcript into the focused text field.

```
Phone mic → WhisprHome bubble → Tailscale → bridge (PC) → Parakeet ONNX → text inserted
```

## Quick start (recommended)

1. Install **[Tailscale](https://tailscale.com/download)** on the PC and phone (same account).
2. Install **ffmpeg** on the PC:
   ```powershell
   winget install --id Gyan.FFmpeg -e --accept-package-agreements --accept-source-agreements
   ```
3. Download the latest **GitHub Release**:
   - `WhisprHomeBridge.zip` — unzip and run `WhisprHomeBridge.exe`
   - `WhisprHome.apk` — install on the phone (allow unknown sources)
4. In the Bridge GUI:
   - Click **Start server** (first run without Spokenly may download the Parakeet model ~700MB)
   - Click **Copy phone setup**
5. In the Android app: tap **Paste setup**, grant overlay + accessibility + mic, then **Start floating mic**.

The phone URL defaults to `http://100.x.y.z:8787` (Tailscale IP). HTTPS MagicDNS only works if you configured Tailscale Serve.

## What’s in this repo

| Path | Role |
|------|------|
| `android/` | Android app — floating bubble, accessibility insert, Tailscale client |
| `bridge/` | Python FastAPI + onnx-asr — Parakeet STT + Windows GUI |
| `release/` | Built artifacts after `bridge\package-release.ps1` (gitignored) |

## 1. Home PC (Parakeet bridge)

### Option A — Release zip (no Python)

Unzip `WhisprHomeBridge.zip` and run `WhisprHomeBridge.exe`.

### Option B — From source

1. Model: either install **Spokenly** and download **Parakeet TDT 0.6B v3**, **or** click **Download model** in the GUI (saves under `%LOCALAPPDATA%\WhisprHome\models\…`).
2. Install **Tailscale** + **ffmpeg** (see above).
3. Start the bridge:

   ```powershell
   cd bridge
   .\run-gui.ps1
   ```

   Use **Copy phone setup**, then **Start server**.

   **Packaged exe from source**
   ```powershell
   cd bridge
   .\build-windows.ps1
   .\Create Desktop Shortcut.ps1
   ```

   **Release zip + APK**
   ```powershell
   cd bridge
   .\package-release.ps1
   ```

Health check:

```powershell
curl http://127.0.0.1:8787/health
```

You want `"ready": true`. With the default config, `"auth_required": true` means the Android app must include the Bridge API key.

## 2. Phone (Tailscale + app)

1. Install **Tailscale** on the phone (same account).
2. Install `WhisprHome.apk` from the release, or open `android/` in Android Studio / run `.\gradlew.bat assembleDebug`.
3. In WhisprHome:
   - Tap **Paste setup** (from the PC Bridge), or enter `http://<PC-TAILSCALE-IP>:8787` + API key manually
   - Grant overlay + accessibility + mic, then **Start floating mic**.

## 3. Use it

Focus a text field → tap the green mic → speak → tap again → Parakeet text is inserted.

## Bridge API

| Method | Path | Notes |
|--------|------|--------|
| `GET` | `/health` | Status + model readiness |
| `POST` | `/inference` | `multipart` field `file` → `{"text":"..."}` |
| `POST` | `/v1/audio/transcriptions` | OpenAI-compatible |

## Environment variables

| Variable | Default | Meaning |
|----------|---------|---------|
| `WHISPR_HOST` | `0.0.0.0` | Bind address |
| `WHISPR_PORT` | `8787` | Port |
| `WHISPR_API_KEY` | _(empty)_ | Optional shared secret |
| `PARAKEET_MODEL_DIR` | Spokenly or auto-download folder | Path to ONNX model directory |
| `PARAKEET_QUANTIZATION` | `int8` | Must match filenames (`*.int8.onnx`) |
| `PARAKEET_PROVIDERS` | `CUDAExecutionProvider,CPUExecutionProvider` | ONNX Runtime providers |

## Notes

- Spokenly is optional: WhisprHome reuses Spokenly’s Parakeet files when present, otherwise downloads `istupakov/parakeet-tdt-0.6b-v3-onnx` once.
- Prefer `http://100.x.y.z:8787` unless you set up Tailscale HTTPS/Serve.
- Keep the bridge on Tailscale only — do not port-forward to the public internet.
