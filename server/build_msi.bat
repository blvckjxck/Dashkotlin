@echo off
chcp 65001 >nul
setlocal
title Сборка установщика DashKotlin Server (MSI)

echo.
echo ========================================================
echo   DashKotlin Server - сборка установщика (.msi)
echo ========================================================
echo.

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build_msi.ps1" %*
if errorlevel 1 (
    echo.
    echo [!] Сборка MSI завершилась с ошибкой.
    pause
    exit /b 1
)

echo.
pause
