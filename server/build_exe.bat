@echo off
chcp 65001 >nul
title Сборка DashKotlin Server EXE

echo.
echo ========================================================
echo   DashKotlin - Сборка исполняемого файла (.exe)
echo ========================================================
echo.

cd /d "%~dp0"

if not exist "lib\LibreHardwareMonitorLib.dll" (
    echo [!] Ошибка: lib\LibreHardwareMonitorLib.dll не найден!
    echo     Библиотеки датчиков должны лежать в папке lib\ - они есть в репозитории.
    pause
    exit /b 1
)

echo [1/2] Проверка зависимостей...
pip install -r requirements.txt

echo.
echo [2/2] Компиляция через PyInstaller...
echo       (Это может занять 1-2 минуты)
echo.

pyinstaller --noconsole ^
    --onefile ^
    --uac-admin ^
    --name "DashKotlinServer" ^
    --icon "..\icon.ico" ^
    --add-data "lib;lib" ^
    --add-data "..\icon.ico;." ^
    --collect-all customtkinter ^
    server.py

if errorlevel 1 (
    echo.
    echo [!] Ошибка при сборке EXE.
    pause
    exit /b 1
)

echo.
echo ========================================================
echo   ✓ Сборка завершена успешно!
echo   Файл находится в: dist\DashKotlinServer.exe
echo ========================================================
echo.
pause
