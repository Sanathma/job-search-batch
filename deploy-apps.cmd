@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0deploy-apps.ps1" %*
set code=%errorlevel%
if not %code%==0 pause
exit /b %code%
