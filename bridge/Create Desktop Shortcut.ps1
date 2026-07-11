# Creates a Desktop shortcut that double-click launches the WhisprHome Bridge GUI.
# Prefers a packaged exe (dist\WhisprHomeBridge\WhisprHomeBridge.exe) when present.
$ErrorActionPreference = "Stop"
$bridgeDir = $PSScriptRoot
$packagedExe = Join-Path $bridgeDir "dist\WhisprHomeBridge\WhisprHomeBridge.exe"
$vbsTarget = Join-Path $bridgeDir "Launch WhisprHome Bridge.vbs"
$desktop = [Environment]::GetFolderPath("Desktop")
$shortcutPath = Join-Path $desktop "WhisprHome Bridge.lnk"

$wsh = New-Object -ComObject WScript.Shell
$sc = $wsh.CreateShortcut($shortcutPath)

if (Test-Path $packagedExe) {
    $sc.TargetPath = $packagedExe
    $sc.Arguments = ""
    $sc.WorkingDirectory = (Split-Path $packagedExe -Parent)
    $sc.Description = "WhisprHome Bridge (packaged)"
    $sc.IconLocation = "$packagedExe,0"
} else {
    $sc.TargetPath = "wscript.exe"
    $sc.Arguments = "`"$vbsTarget`""
    $sc.WorkingDirectory = $bridgeDir
    $sc.Description = "Start the WhisprHome Parakeet bridge GUI"
    $sc.IconLocation = "$env:SystemRoot\System32\shell32.dll,168"
}

$sc.WindowStyle = 1
$sc.Save()

Write-Host "Desktop shortcut created:"
Write-Host "  $shortcutPath"
if (Test-Path $packagedExe) {
    Write-Host "  Target: $packagedExe"
} else {
    Write-Host "  Target: VBS launcher (run .\build-windows.ps1 for a standalone exe)"
}
Write-Host ""
Write-Host "Double-click 'WhisprHome Bridge' on your Desktop to launch."
