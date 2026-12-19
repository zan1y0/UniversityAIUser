@echo off
cd /d "%~dp0"
docker compose --env-file runtime-university-ai-delivery.env -f compose.yml -f compose.learning.yml stop
pause
