@echo off
cd /d "%~dp0"
runtime\bin\java.exe -Dfile.encoding=UTF-8 -jar township-incentive.jar %*
pause
