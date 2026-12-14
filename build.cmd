@echo off
cd /d "%~dp0"
setlocal
powershell.exe -NoProfile -File "%~dp0fetch-mpv.ps1"
if errorlevel 1 exit /b 1
set "PY=python"
if exist ".venv\Scripts\python.exe" set "PY=.venv\Scripts\python.exe"
"%PY%" -m PyInstaller --noconfirm FilmLibrary.spec
if errorlevel 1 exit /b 1
pause
