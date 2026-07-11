# Build release artifacts: release\WhisprHomeBridge.zip + release\WhisprHome.apk
$ErrorActionPreference = "Stop"
$bridgeDir = $PSScriptRoot
$root = Split-Path $bridgeDir -Parent
$androidDir = Join-Path $root "android"
$releaseDir = Join-Path $root "release"
New-Item -ItemType Directory -Force -Path $releaseDir | Out-Null

Write-Host "==> Building Windows Bridge exe..."
Push-Location $bridgeDir
try {
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $bridgeDir "build-windows.ps1")
} finally {
    Pop-Location
}

$exeDir = Join-Path $bridgeDir "dist\WhisprHomeBridge"
if (-not (Test-Path (Join-Path $exeDir "WhisprHomeBridge.exe"))) {
    throw "Windows build missing: $exeDir"
}

$zipPath = Join-Path $releaseDir "WhisprHomeBridge.zip"
if (Test-Path $zipPath) { Remove-Item $zipPath -Force }
Compress-Archive -Path (Join-Path $exeDir "*") -DestinationPath $zipPath -Force
Write-Host "Wrote $zipPath"

Write-Host "==> Building Android APK..."
Push-Location $androidDir
try {
    & .\gradlew.bat assembleDebug
} finally {
    Pop-Location
}

$apkSrc = Join-Path $androidDir "app\build\outputs\apk\debug\app-debug.apk"
$apkDst = Join-Path $releaseDir "WhisprHome.apk"
if (-not (Test-Path $apkSrc)) {
    throw "APK missing: $apkSrc"
}
Copy-Item $apkSrc $apkDst -Force
Write-Host "Wrote $apkDst"

Write-Host ""
Write-Host "Release artifacts ready in: $releaseDir"
Get-ChildItem $releaseDir | Format-Table Name, Length, LastWriteTime
