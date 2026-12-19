@echo off
chcp 65001 >nul
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\launch-demo.ps1" -Mode Setup
if errorlevel 1 echo Setup failed. See the error above.
pause
