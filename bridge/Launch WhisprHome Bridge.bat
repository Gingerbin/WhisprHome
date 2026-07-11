@echo off
setlocal
cd /d "%~dp0"

if not exist ".venv\Scripts\python.exe" (
  echo Creating Python environment...
  python -m venv .venv
  if errorlevel 1 (
    echo Failed to create venv. Is Python installed?
    pause
    exit /b 1
  )
)

echo Checking dependencies...
".venv\Scripts\python.exe" -m pip install -q -r requirements.txt
if errorlevel 1 (
  echo Failed to install dependencies.
  pause
  exit /b 1
)

REM pythonw = no black console window behind the GUI
start "" ".venv\Scripts\pythonw.exe" "gui.py"
exit /b 0
