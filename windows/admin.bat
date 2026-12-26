@echo off
setlocal
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0admin.ps1" %*
set "result=%errorlevel%"
if not "%result%"=="0" pause
exit /b %result%
