@echo off
setlocal
cd /d "%~dp0"
if not exist "lib\injector-agent-0.1.0-agent.jar" (
  echo Missing agent JAR. Re-extract the complete Etherial Injector package.
  pause
  exit /b 1
)
call "bin\injector-gui.bat"
