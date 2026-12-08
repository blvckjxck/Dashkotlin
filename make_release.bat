@echo off
chcp 65001 >nul
setlocal
title Сборка релиза DashKotlin (MSI + APK)

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0make_release.ps1" %*
if errorlevel 1 (
    echo.
    echo [!] Сборка релиза завершилась с ошибкой.
    pause
    exit /b 1
)

echo.
pause
