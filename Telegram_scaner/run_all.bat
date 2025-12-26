@echo off
setlocal
cd /d %~dp0

REM shared volumes
set VOL_DATA=-v "%cd%\data:/app/data"
set VOL_LOGS=-v "%cd%\logs:/app/logs"

echo === BUILD IMAGE ===
docker compose build scanner || goto :err

REM 1) SEED: sync already joined channels + auto-mute (idempotent)
echo === SEED (seed_joined.py) ===
docker compose run --rm -T %VOL_DATA% %VOL_LOGS% scanner python -u seed_joined.py || goto :err

REM 2) SCAN + DB aggregations
echo === SCAN (app.py) ===
docker compose run --rm -T %VOL_DATA% %VOL_LOGS% scanner python -u app.py || goto :err

REM 3) DISCOVER: process candidate queue
echo === DISCOVER (discover.py) ===
docker compose run --rm -T %VOL_DATA% %VOL_LOGS% scanner python -u discover.py || goto :err

REM 4) JOIN: join new channels + auto-mute inside
echo === JOIN (joiner.py) ===
docker compose run --rm -T -e SKIP_MIGRATIONS=1 %VOL_DATA% %VOL_LOGS% scanner python -u joiner.py || goto :err

REM 5) MUTE PASS: mute the remainder just in case
echo === MUTE (mute_all.py) ===
docker compose run --rm -T -e SKIP_MIGRATIONS=1 %VOL_DATA% %VOL_LOGS% scanner python -u mute_all.py || goto :err

REM 6) REPORT: markdown report
echo === REPORT (report.py) ===
docker compose run --rm -T %VOL_LOGS% scanner python -u report.py || goto :err

echo === DONE ===
echo Logs are in .\logs\
exit /b 0

:err
echo [ERROR] Process stopped. Check the output above and files in .\logs\
exit /b 1
