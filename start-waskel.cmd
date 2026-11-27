@echo off
setlocal EnableDelayedExpansion
cd /d "%~dp0"
title WASKEL Local Demo

set "DOCKER=C:\Program Files\Docker\Docker\resources\bin\docker.exe"
if not exist "%DOCKER%" (
    where docker >nul 2>&1
    if errorlevel 1 (
        echo Docker Desktop was not found.
        pause
        exit /b 1
    )
    set "DOCKER=docker"
)

"%DOCKER%" info >nul 2>&1
if errorlevel 1 (
    echo Starting Docker Desktop...
    start "" "C:\Program Files\Docker\Docker\Docker Desktop.exe"
    set /a tries=0
:wait-docker
    ping -n 3 127.0.0.1 >nul
    "%DOCKER%" info >nul 2>&1
    if errorlevel 1 (
        set /a tries+=1
        if !tries! lss 60 goto wait-docker
        echo Docker Desktop did not become ready.
        pause
        exit /b 1
    )
)

echo Building and starting WASKEL...
"%DOCKER%" compose up --build -d
if errorlevel 1 (
    echo WASKEL could not start. Check Docker Desktop.
    pause
    exit /b 1
)

set /a tries=0
:wait-app
curl --fail --silent http://localhost:8080/actuator/health >nul
if not errorlevel 1 goto ready
set /a tries+=1
if !tries! lss 90 (
    ping -n 3 127.0.0.1 >nul
    goto wait-app
)
echo WASKEL is still starting. Open Docker Desktop logs for details.
pause
exit /b 1

:ready
start "" "http://localhost:8080/app/"
echo WASKEL is ready at http://localhost:8080/app/
ping -n 4 127.0.0.1 >nul
exit /b 0
