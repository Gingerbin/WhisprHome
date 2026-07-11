# Start the WhisprHome Parakeet bridge (Windows, console / no GUI)
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot

if (-not (Test-Path ".venv")) {
    python -m venv .venv
}

Write-Host "Installing / updating Python packages..."
& .\.venv\Scripts\python.exe -m pip install --upgrade pip
& .\.venv\Scripts\python.exe -m pip install -r requirements.txt

# Settings (including API key) live in bridge\config.json — or use the GUI: .\run-gui.ps1
& .\.venv\Scripts\python.exe server.py
