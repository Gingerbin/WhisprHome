# Build a standalone Windows folder: dist\WhisprHomeBridge\WhisprHomeBridge.exe
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Test-Path ".venv")) {
    python -m venv .venv
}

$py = ".\.venv\Scripts\python.exe"
& $py -m pip install --upgrade pip
& $py -m pip install -r requirements.txt
& $py -m pip install "pyinstaller>=6.3"

$distRoot = Join-Path $PSScriptRoot "dist"
$workRoot = Join-Path $PSScriptRoot "build"
if (Test-Path $distRoot) { Remove-Item $distRoot -Recurse -Force }
if (Test-Path $workRoot) { Remove-Item $workRoot -Recurse -Force }

Write-Host "Packaging WhisprHomeBridge.exe (this can take several minutes)..."
& .\.venv\Scripts\pyinstaller.exe `
    --noconfirm `
    --clean `
    --windowed `
    --name WhisprHomeBridge `
    --onedir `
    --paths $PSScriptRoot `
    --collect-all onnxruntime `
    --collect-all onnx_asr `
    --collect-all soundfile `
    --collect-all huggingface_hub `
    --hidden-import model_resolve `
    --hidden-import setup_blob `
    --hidden-import config `
    --hidden-import server `
    --hidden-import uvicorn.logging `
    --hidden-import uvicorn.loops `
    --hidden-import uvicorn.loops.auto `
    --hidden-import uvicorn.protocols `
    --hidden-import uvicorn.protocols.http `
    --hidden-import uvicorn.protocols.http.auto `
    --hidden-import uvicorn.protocols.websockets `
    --hidden-import uvicorn.protocols.websockets.auto `
    --hidden-import uvicorn.lifespan `
    --hidden-import uvicorn.lifespan.on `
    --hidden-import multipart `
    --copy-metadata onnx-asr `
    gui.py

$exe = Join-Path $distRoot "WhisprHomeBridge\WhisprHomeBridge.exe"
if (-not (Test-Path $exe)) {
    throw "Build failed - exe not found at $exe"
}

Copy-Item (Join-Path $PSScriptRoot "config.example.json") `
    (Join-Path $distRoot "WhisprHomeBridge\config.example.json") -Force

Write-Host ""
Write-Host "Built:"
Write-Host "  $exe"
Write-Host ""
Write-Host "Ship the whole dist\WhisprHomeBridge\ folder (not just the exe)."
Write-Host "Users still need: Tailscale, ffmpeg on PATH, and the Parakeet model folder."
