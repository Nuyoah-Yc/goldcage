@echo off
setlocal
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0goldcage.ps1" -Action stop
set "result=%errorlevel%"
if not "%result%"=="0" pause
if "%result%"=="0" timeout /t 3 >nul
exit /b %result%
