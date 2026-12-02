@echo off
title DABUL's Override - Windows porn filter
echo.
echo   L = Turn on the porn filter (guardian, first time)
echo   U = Remove it (needs the guardian's password)
echo.
set /p CHOICE=Type L or U and press Enter: 
if /I "%CHOICE%"=="U" (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0Override-Lock.ps1" -Undo
) else (
  powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0Override-Lock.ps1"
)
