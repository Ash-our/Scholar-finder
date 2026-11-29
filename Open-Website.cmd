@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Open-Website.ps1" %*
if errorlevel 1 echo Could not open the website. See the error above.
pause
