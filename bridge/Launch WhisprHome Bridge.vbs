' Double-click launcher for WhisprHome Bridge GUI (no console window).
Option Explicit

Dim sh, fso, bridgeDir, venvPython, venvPythonw, guiPath, reqPath, cmd

Set sh = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")

bridgeDir = fso.GetParentFolderName(WScript.ScriptFullName)
venvPython = bridgeDir & "\.venv\Scripts\python.exe"
venvPythonw = bridgeDir & "\.venv\Scripts\pythonw.exe"
guiPath = bridgeDir & "\gui.py"
reqPath = bridgeDir & "\requirements.txt"

If Not fso.FileExists(venvPython) Then
  sh.Popup "Setting up WhisprHome Bridge for first run. This may take a minute...", 2, "WhisprHome Bridge", 64
  sh.CurrentDirectory = bridgeDir
  sh.Run "cmd /c python -m venv .venv", 1, True
  If Not fso.FileExists(venvPython) Then
    sh.Popup "Could not create the Python environment. Is Python installed and on PATH?", 0, "WhisprHome Bridge", 16
    WScript.Quit 1
  End If
End If

sh.CurrentDirectory = bridgeDir
sh.Run """" & venvPython & """ -m pip install -q -r """ & reqPath & """", 0, True

If Not fso.FileExists(venvPythonw) Then
  sh.Popup "pythonw.exe missing from the virtual environment.", 0, "WhisprHome Bridge", 16
  WScript.Quit 1
End If

cmd = """" & venvPythonw & """ """ & guiPath & """"
sh.Run cmd, 1, False
