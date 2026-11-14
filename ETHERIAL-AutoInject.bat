@echo off
setlocal
chcp 65001 >nul
title ETHERIAL Auto Injector

set "ROOT=%~dp0"
set "AGENT=%ROOT%injector-agent\build\libs\injector-agent-0.1.0-agent.jar"
set "MOD=%ROOT%etherial-live-mixin\build\libs\etherial-live-mixin-v4-0.1.0.jar"
set "BOOTSTRAP=%ROOT%injector-bootstrap\build\libs\injector-bootstrap-0.1.0.jar"

set "JAVA_EXE="
if defined JAVA_HOME if exist "%JAVA_HOME%\bin\java.exe" set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if not defined JAVA_EXE if exist "%USERPROFILE%\.jdks\temurin-21.0.10\bin\java.exe" set "JAVA_EXE=%USERPROFILE%\.jdks\temurin-21.0.10\bin\java.exe"
if not defined JAVA_EXE for /f "delims=" %%J in ('where java.exe 2^>nul') do if not defined JAVA_EXE set "JAVA_EXE=%%J"

if not defined JAVA_EXE (
  echo ERROR: Java 21 JDK was not found.
  goto :fail
)
if not exist "%BOOTSTRAP%" (
  echo ERROR: Bootstrap JAR is missing: %BOOTSTRAP%
  goto :fail
)
if not exist "%AGENT%" (
  echo ERROR: Agent JAR is missing: %AGENT%
  goto :fail
)
if not exist "%MOD%" (
  echo ERROR: Test mod JAR is missing: %MOD%
  goto :fail
)

echo ETHERIAL: searching for running Fabric Minecraft...
"%JAVA_EXE%" --add-modules jdk.attach -cp "%BOOTSTRAP%" etherial.injector.bootstrap.AutoInjectMain "%AGENT%" "%MOD%"
if errorlevel 1 goto :fail

echo.
echo Injection completed. You can close this window.
pause
exit /b 0

:fail
echo.
echo Injection failed. Start Fabric Minecraft and try again.
pause
exit /b 1
