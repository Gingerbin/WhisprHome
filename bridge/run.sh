#!/usr/bin/env bash
# Start the WhisprHome Whisper bridge (macOS / Linux)
set -euo pipefail
cd "$(dirname "$0")"

if [[ ! -d .venv ]]; then
  python3 -m venv .venv
fi

echo "Installing / updating Python packages (first run downloads the Whisper model)..."
./.venv/bin/python -m pip install --upgrade pip
./.venv/bin/pip install -r requirements.txt

# Optional: export WHISPER_MODEL=base   # tiny | base | small | medium | large-v3
# Optional: export WHISPR_API_KEY=your-secret
./.venv/bin/python server.py
