@echo off
chcp 65001 >nul
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\launch-demo.ps1" -Mode Start
if errorlevel 1 echo Startup failed. See the error above.
pause
