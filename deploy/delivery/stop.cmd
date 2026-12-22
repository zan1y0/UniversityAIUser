@echo off
cd /d "%~dp0"
if exist compose.data.yml (
    docker compose --project-name university-ai-data-delivery --env-file runtime-university-ai-data-delivery.env -f compose.yml -f compose.learning.yml -f compose.data.yml stop
) else (
    docker compose --env-file runtime-university-ai-delivery.env -f compose.yml -f compose.learning.yml stop
)
pause
