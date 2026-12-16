"""
DashKotlin Telemetry & Remote Control Server v2.4.1
Python 3.12 | CustomTkinter GUI | WebSocket | LibreHardwareMonitor | Wake-on-LAN
"""

import os
import sys
import json
import locale
import time
import math
import re
import uuid
import struct
import hashlib
import hmac
import secrets
import asyncio
import threading
import subprocess
import webbrowser
import atexit
import ctypes
import ctypes.wintypes as wintypes
import socket
import urllib.error
import urllib.request
import winreg
from datetime import datetime

import customtkinter as ctk
import tkinter as tk
import websockets

PORT = 5069
VERSION = "2.4.1"

# ─── Localization (RU/EN) ───────────────────────────────────────────
# Выбор языка интерфейса сервера: хранится в %APPDATA%\DashKotlin\config.json,
# по умолчанию — язык системы (русский интерфейс Windows -> ru, иначе en).
# Сообщения отдельному клиенту (ответы на его запросы) отправляются на языке,
# который клиент прислал в поле "lang", либо на языке интерфейса сервера.

def _system_language() -> str:
    try:
        lang_id = ctypes.windll.kernel32.GetUserDefaultUILanguage()
        return "ru" if (lang_id & 0x3FF) == 0x19 else "en"
    except Exception:
        loc = (locale.getlocale()[0] or "").lower()
        return "ru" if loc.startswith("ru") else "en"


def _config_path() -> str:
    base = os.environ.get("APPDATA") or os.path.expanduser("~")
    cfg_dir = os.path.join(base, "DashKotlin")
    os.makedirs(cfg_dir, exist_ok=True)
    return os.path.join(cfg_dir, "config.json")


def _load_config() -> dict:
    try:
        with open(_config_path(), encoding="utf-8") as f:
            data = json.load(f)
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


# Единый конфиг: язык, защита PIN и т.п. Раньше язык писался отдельным
# json.dump({"lang": ...}) и затирал бы остальные ключи, поэтому теперь
# все настройки читаются/пишутся через _CONFIG целиком.
_CONFIG: dict = _load_config()


def _save_config() -> None:
    try:
        with open(_config_path(), "w", encoding="utf-8") as f:
            json.dump(_CONFIG, f)
    except Exception:
        pass


def _load_saved_language() -> str:
    lang = _CONFIG.get("lang")
    return lang if lang in ("ru", "en") else _system_language()


def _save_language(lang: str) -> None:
    _CONFIG["lang"] = lang
    _save_config()


_LANG = _load_saved_language()

# ─── Обновления с GitHub ────────────────────────────────────────────
# Сервер проверяет последний GitHub-релиз проекта и скачивает MSI-ассет.
# Настройка хранится в общем _CONFIG: update_interval (every_launch по
# умолчанию, daily, weekly, monthly, never) и update_last_checked_at.

GITHUB_REPOSITORY = "blvckjxck/Dashkotlin"
GITHUB_LATEST_RELEASE_URL = (
    f"https://api.github.com/repos/{GITHUB_REPOSITORY}/releases/latest"
)
GITHUB_RELEASES_PAGE_URL = f"https://github.com/{GITHUB_REPOSITORY}/releases/latest"

UPDATE_INTERVALS: dict[str, int | None] = {
    "every_launch": 0,
    "daily": 24 * 60 * 60,
    "weekly": 7 * 24 * 60 * 60,
    "monthly": 30 * 24 * 60 * 60,
    "never": None,
}
UPDATE_INTERVAL_CODES = tuple(UPDATE_INTERVALS)


def _update_interval_code() -> str:
    code = _CONFIG.get("update_interval")
    return code if code in UPDATE_INTERVALS else "every_launch"


def _update_last_checked_at() -> int:
    try:
        return int(_CONFIG.get("update_last_checked_at") or 0)
    except (TypeError, ValueError):
        return 0


def _update_is_due(now: float | None = None) -> bool:
    interval = UPDATE_INTERVALS[_update_interval_code()]
    if interval is None:
        return False
    if interval == 0:
        return True
    last_checked = _update_last_checked_at()
    if last_checked <= 0:
        return True
    return (time.time() if now is None else now) - last_checked >= interval


def _parse_version_parts(value: str) -> tuple[int, ...]:
    match = re.search(r"\d+(?:\.\d+)*", value or "")
    if not match:
        return ()
    return tuple(int(part) for part in match.group(0).split("."))


def _compare_versions(candidate: str, current: str) -> int:
    candidate_parts = _parse_version_parts(candidate)
    current_parts = _parse_version_parts(current)
    length = max(len(candidate_parts), len(current_parts))
    for index in range(length):
        candidate_part = candidate_parts[index] if index < len(candidate_parts) else 0
        current_part = current_parts[index] if index < len(current_parts) else 0
        if candidate_part != current_part:
            return -1 if candidate_part < current_part else 1
    return 0


def _version_is_newer(candidate: str, current: str) -> bool:
    return _compare_versions(candidate, current) > 0


def _select_server_asset(assets) -> dict | None:
    candidates = []
    if isinstance(assets, list):
        for asset in assets:
            if not isinstance(asset, dict):
                continue
            name = str(asset.get("name") or "")
            url = str(asset.get("browser_download_url") or "")
            if name.lower().endswith(".msi") and url:
                candidates.append(asset)
    if not candidates:
        return None
    return (
        next((a for a in candidates
              if str(a.get("name") or "").lower().startswith("dashkotlinserver-")), None)
        or candidates[0]
    )


def _parse_github_release(payload: dict) -> dict | None:
    if not isinstance(payload, dict):
        return None
    asset = _select_server_asset(payload.get("assets"))
    if not asset:
        return None

    name = str(asset.get("name") or "")
    match = re.search(r"DashKotlinServer-(\d+(?:\.\d+)*)-x64\.msi", name, re.IGNORECASE)
    version = match.group(1) if match else str(payload.get("tag_name") or "").lstrip("vV")
    digest = str(asset.get("digest") or "")
    if digest.lower().startswith("sha256:"):
        digest = digest[7:]

    try:
        size = int(asset.get("size") or 0)
    except (TypeError, ValueError):
        size = 0

    return {
        "version": version,
        "tag": str(payload.get("tag_name") or ""),
        "name": str(payload.get("name") or payload.get("tag_name") or ""),
        "body": str(payload.get("body") or ""),
        "html_url": str(payload.get("html_url") or GITHUB_RELEASES_PAGE_URL),
        "download_url": str(asset.get("browser_download_url") or ""),
        "asset_name": name,
        "size": size,
        "sha256": digest or None,
    }


def _fetch_latest_server_release() -> dict:
    request = urllib.request.Request(
        GITHUB_LATEST_RELEASE_URL,
        headers={
            "Accept": "application/vnd.github+json",
            "User-Agent": f"DashKotlinServer/{VERSION}",
        },
    )
    with urllib.request.urlopen(request, timeout=20) as response:
        payload = json.load(response)
    release = _parse_github_release(payload)
    if not release:
        raise RuntimeError("MSI asset not found in the latest GitHub release")
    return release


def _updates_dir() -> str:
    path = os.path.join(os.path.dirname(_config_path()), "updates")
    os.makedirs(path, exist_ok=True)
    return path


def _file_sha256(path: str) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 128), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _download_update_file(
    url: str,
    destination: str,
    cancel_event: threading.Event,
    progress_cb=None,
) -> str:
    request = urllib.request.Request(
        url,
        headers={"User-Agent": f"DashKotlinServer/{VERSION}"},
    )
    downloaded = 0
    with urllib.request.urlopen(request, timeout=60) as response:
        total = int(response.headers.get("Content-Length") or 0)
        with open(destination, "wb") as out:
            while True:
                if cancel_event.is_set():
                    raise InterruptedError("update download cancelled")
                chunk = response.read(1024 * 128)
                if not chunk:
                    break
                out.write(chunk)
                downloaded += len(chunk)
                if progress_cb:
                    progress_cb(downloaded / total if total > 0 else None)
    return destination

STRINGS = {
    "ru": {
        "status_stopped": "● Остановлен",
        "status_running": "● Запущен",
        "clients": "Клиентов: {0}",
        "tab_telemetry": "Телеметрия",
        "tab_settings": "Настройки",
        "tab_log": "Журнал событий",
        "tab_about": "О программе",
        "start": "Запустить",
        "stop": "Остановить",
        "ram_physical": "RAM (Физ.)",
        "vram_used_label": "VRAM Использовано:",
        "local_control": "Локальное управление:",
        "lock_btn": "Заблокировать",
        "cancel_shutdown_btn": "Отменить выключение",
        "admin_ok": "✓ Запущено от Администратора",
        "admin_no": "⚠ Нет прав Администратора (датчики могут быть ограничены)",
        "language_label": "Язык",
        "client_word": "клиент",
        "cpu_load_label": "Загрузка CPU:",
        "threads_label": "Логические потоки ({0})",
        "game_card_title": "Игровой монитор",
        "game_not_running": "Игра не запущена",
        "pm_started_log": "Встроенный захват FPS запущен (PresentMon)",
        "pm_failed_log": "Встроенный захват FPS завершился (код {code})",
        "pm_missing_log": "PresentMon.exe не найден в пакете сервера",
        "pm_samples_log": "Захват FPS: получены кадры от {proc}",
        "pm_nosamples_log": "PresentMon запущен, но кадры не поступают",
        "dup_started_log": "Запасной захват FPS запущен (DXGI)",
        "dup_frames_log": "Запасной захват FPS: кадры поступают",
        "dup_failed_log": "Запасной захват FPS завершился: {error}",
        "autostart_label": "Автозапуск",
        "autostart_enabled_log": "Автозапуск включён",
        "autostart_disabled_log": "Автозапуск выключён",
        "autostart_failed_log": "Не удалось изменить автозапуск",
        "support_author": "Поддержать автора: Ko-fi — https://ko-fi.com/blvckjxck",
        "update_title": "Обновления",
        "update_frequency_label": "Автопроверка обновлений:",
        "update_interval_every_launch": "При каждом запуске",
        "update_interval_daily": "Каждый день",
        "update_interval_weekly": "Каждую неделю",
        "update_interval_monthly": "Каждый месяц",
        "update_interval_never": "Отключено",
        "update_check_now_btn": "Проверить сейчас",
        "update_download_btn": "Скачать обновление",
        "update_install_btn": "Установить обновление",
        "update_open_github_btn": "Открыть на GitHub",
        "update_checking_status": "Проверяем обновления…",
        "update_downloading_status": "Скачивание обновления…",
        "update_available_status": "Доступна версия {version}",
        "update_never_checked_status": "Обновления ещё не проверялись",
        "update_last_checked_status": "Последняя проверка: {time}",
        "update_check_failed_status": "Не удалось проверить обновления",
        "update_checking_log": "Проверяем обновления на GitHub…",
        "update_available_log": "Доступно обновление: {version}",
        "update_up_to_date_log": "Установлена последняя версия ({version})",
        "update_check_failed_log": "Не удалось проверить обновления: {error}",
        "update_download_started_log": "Скачивание обновления {version}…",
        "update_download_failed_log": "Не удалось скачать обновление: {error}",
        "update_download_ready_log": "Обновление {version} скачано и готово к установке",
        "update_installer_launched_log": "Запущен установщик обновления",
        "update_installer_failed_log": "Не удалось запустить установщик: {error}",
        "update_dialog_title": "Доступно обновление {version}",
        "update_dialog_text": "Текущая версия: {current}. Новая версия уже доступна на GitHub.",
        "update_release_notes_title": "Что нового",
        "update_no_release_notes": "Описание релиза не указано.",
        "update_later_btn": "Позже",
        "update_cancel_btn": "Отменить",
        "update_interval_changed_log": "Автопроверка обновлений: {value}",
        "tray_open": "Открыть окно",
        "tray_exit": "Выйти",
        "about_text": (
            "DashKotlin Server v{version}\n\n"
            "Программа отправляет телеметрию компьютера напрямую на ваш телефон: температуру "
            "процессора и видеокарты, загрузку, память, а в играх — ещё и FPS.\n\n"
            "С телефона можно открыть терминал, посмотреть запущенные процессы, заблокировать "
            "или выключить ПК и разбудить его по сети.\n\n"
            "Для обратной связи: Discord — @blvckjxck"
        ),
        "about_admin_note": "Запуск от администратора нужен для того, чтобы датчик процессора отдавал температуру.",
        "lib_not_found": (
            "Папка 'lib' с LibreHardwareMonitorLib.dll не найдена!\n"
            "Ожидаемый путь: {path}\n"
            "Переустановите DashKotlin Server через MSI-установщик из раздела Releases."
        ),
        "log_mac_wol": "MAC для Wake-on-LAN: {mac}",
        "log_sensors_ok": "Датчики LibreHardwareMonitor инициализированы ✓",
        "log_sensors_error": "ОШИБКА инициализации датчиков: {error}",
        "server_started_log": "WebSocket сервер запущен на ws://{ip}:{port}",
        "server_stopped_log": "Сервер остановлен",
        "loop_error_log": "Сбой цикла сервера: {error}",
        "client_connected": "Подключился: {addr}",
        "client_disconnected": "Отключился: {addr}",
        "conn_error_log": "Ошибка соединения {addr}: {error}",
        "exec_log": "Команда [{shell}] от {addr}: {cmd}",
        "power_log": "Питание [{action}] от {addr}",
        "kill_log": "Завершение процесса PID={pid} от {addr}",
        "sensor_poll_error": "Ошибка опроса датчиков: {error}",
        "exec_timeout": "Превышено время ожидания ({timeout} сек)",
        "power_shutdown_msg": "ПК выключится через 5 секунд",
        "power_restart_msg": "ПК перезагрузится через 5 секунд",
        "power_lock_msg": "ПК заблокирован",
        "power_cancelled_msg": "Выключение/перезагрузка отменена",
        "power_unknown": "Неизвестное действие: {action}",
        "shutdown_comment": "DashKotlin: выключение по запросу с телефона",
        "restart_comment": "DashKotlin: перезагрузка по запросу с телефона",
        "kill_invalid_pid": "Некорректный PID процесса",
        "kill_system_pid": "Нельзя завершить системный процесс (PID {pid})",
        "kill_self": "Нельзя завершить сам сервер DashKotlin",
        "kill_done_fallback": "Процесс (PID {pid}) завершен",
        "kill_error_fallback": "Ошибка завершения (код {code})",
        "kill_timeout": "Таймаут завершения процесса PID {pid}",
        "thread_name": "Поток {n}",
        "settings_general_title": "Общие",
        "pin_header_label": "PIN: ",
        "pin_title": "Защита подключения (PIN)",
        "pin_status_random": "Случайный PIN — новый при каждом запуске сервера",
        "pin_status_custom": "Установлен ваш собственный PIN",
        "pin_status_off": "Защита выключена — PIN не требуется",
        "pin_required_label": "Требовать PIN при подключении",
        "pin_required_warning": (
            "Менее безопасно: если защита выключена, любой в локальной сети, "
            "кто знает IP и порт, сможет подключаться, выполнять команды "
            "и управлять ПК без PIN."
        ),
        "pin_custom_label": "Свой PIN (4 цифры):",
        "pin_set_btn": "Установить PIN",
        "pin_random_btn": "Случайный PIN",
        "pin_set_ok_log": "Установлен собственный PIN подключения",
        "pin_set_invalid_log": "PIN должен быть ровно из 4 цифр",
        "pin_random_log": "Сгенерирован новый случайный PIN",
        "pin_on_log": "Защита подключений PIN включена",
        "pin_off_log": "Защита подключений PIN выключена (менее безопасно)",
        "devices_title": "Запомненные устройства",
        "devices_empty": "Нет запомненных устройств — каждый телефон подключается по PIN",
        "device_forget_btn": "Забыть",
        "devices_forget_all_btn": "Забыть все устройства",
        "device_forgot_log": "Устройство «{name}» забыто (при следующем подключении понадобится PIN)",
        "devices_forgot_all_log": "Все запомненные устройства забыты",
        "auth_pending_log": "Подключение без авторизации: {addr} (ожидается PIN)",
        "auth_blocked_log": "Запрос от неавторизованного клиента {addr} ({type}) — требуется PIN",
        "auth_ok_pin_log": "Клиент {addr} авторизован по PIN",
        "auth_ok_token_log": "Клиент {addr} авторизован по токену устройства («{name}»)",
        "auth_bad_token_log": "Недействительный токен устройства от {addr}",
        "auth_wrong_log": "Неверный PIN от {addr}",
        "auth_lockout_log": "Перебор PIN от {addr}: IP временно заблокирован на {sec} сек",
        "auth_timeout_log": "Клиент {addr} не ввёл PIN за {sec} сек — соединение закрыто",
    },
    "en": {
        "status_stopped": "● Stopped",
        "status_running": "● Running",
        "clients": "Clients: {0}",
        "tab_telemetry": "Telemetry",
        "tab_settings": "Settings",
        "tab_log": "Event log",
        "tab_about": "About",
        "start": "Start",
        "stop": "Stop",
        "ram_physical": "RAM (physical)",
        "vram_used_label": "VRAM used:",
        "local_control": "Local controls:",
        "lock_btn": "Lock",
        "cancel_shutdown_btn": "Cancel shutdown",
        "admin_ok": "✓ Running as Administrator",
        "admin_no": "⚠ Not running as Administrator (sensors may be limited)",
        "language_label": "Language",
        "client_word": "client",
        "cpu_load_label": "CPU load:",
        "threads_label": "Logical threads ({0})",
        "game_card_title": "Game monitor",
        "game_not_running": "No game running",
        "pm_started_log": "Built-in FPS capture started (PresentMon)",
        "pm_failed_log": "Built-in FPS capture exited (code {code})",
        "pm_missing_log": "PresentMon.exe not found in the server bundle",
        "pm_samples_log": "FPS capture receiving frames from {proc}",
        "pm_nosamples_log": "PresentMon started but no frames are arriving",
        "dup_started_log": "Fallback FPS capture started (DXGI)",
        "dup_frames_log": "Fallback FPS capture: frames are arriving",
        "dup_failed_log": "Fallback FPS capture exited: {error}",
        "autostart_label": "Autostart",
        "autostart_enabled_log": "Autostart enabled",
        "autostart_disabled_log": "Autostart disabled",
        "autostart_failed_log": "Failed to change autostart",
        "support_author": "Support the author: Ko-fi — https://ko-fi.com/blvckjxck",
        "update_title": "Updates",
        "update_frequency_label": "Automatic update checks:",
        "update_interval_every_launch": "Every launch",
        "update_interval_daily": "Every day",
        "update_interval_weekly": "Every week",
        "update_interval_monthly": "Every month",
        "update_interval_never": "Off",
        "update_check_now_btn": "Check now",
        "update_download_btn": "Download update",
        "update_install_btn": "Install update",
        "update_open_github_btn": "Open on GitHub",
        "update_checking_status": "Checking for updates…",
        "update_downloading_status": "Downloading update…",
        "update_available_status": "Version {version} is available",
        "update_never_checked_status": "Updates have not been checked yet",
        "update_last_checked_status": "Last checked: {time}",
        "update_check_failed_status": "Could not check for updates",
        "update_checking_log": "Checking GitHub for updates…",
        "update_available_log": "Update available: {version}",
        "update_up_to_date_log": "You are on the latest version ({version})",
        "update_check_failed_log": "Could not check for updates: {error}",
        "update_download_started_log": "Downloading update {version}…",
        "update_download_failed_log": "Could not download the update: {error}",
        "update_download_ready_log": "Update {version} downloaded and ready to install",
        "update_installer_launched_log": "Update installer launched",
        "update_installer_failed_log": "Could not launch the installer: {error}",
        "update_dialog_title": "Update {version} is available",
        "update_dialog_text": "Current version: {current}. The new version is available on GitHub.",
        "update_release_notes_title": "What's new",
        "update_no_release_notes": "No release notes provided.",
        "update_later_btn": "Later",
        "update_cancel_btn": "Cancel",
        "update_interval_changed_log": "Automatic update checks: {value}",
        "tray_open": "Open window",
        "tray_exit": "Exit",
        "about_text": (
            "DashKotlin Server v{version}\n\n"
            "This program sends your PC's telemetry straight to your phone: CPU and GPU "
            "temperatures, load, memory — plus FPS while gaming.\n\n"
            "From the phone you can open a terminal, see what's running, lock or shut down "
            "the PC, and wake it up over the network.\n\n"
            "For feedback: Discord — @blvckjxck"
        ),
        "about_admin_note": "Running as Administrator is needed for the CPU sensor to report its temperature.",
        "lib_not_found": (
            "The 'lib' folder with LibreHardwareMonitorLib.dll was not found!\n"
            "Expected path: {path}\n"
            "Reinstall DashKotlin Server using the MSI installer from the Releases section."
        ),
        "log_mac_wol": "MAC for Wake-on-LAN: {mac}",
        "log_sensors_ok": "LibreHardwareMonitor sensors initialized ✓",
        "log_sensors_error": "Sensor initialization error: {error}",
        "server_started_log": "WebSocket server started on ws://{ip}:{port}",
        "server_stopped_log": "Server stopped",
        "loop_error_log": "Server loop error: {error}",
        "client_connected": "Connected: {addr}",
        "client_disconnected": "Disconnected: {addr}",
        "conn_error_log": "Connection error {addr}: {error}",
        "exec_log": "Command [{shell}] from {addr}: {cmd}",
        "power_log": "Power [{action}] from {addr}",
        "kill_log": "Ending process PID={pid} from {addr}",
        "sensor_poll_error": "Sensor polling error: {error}",
        "exec_timeout": "Timed out after {timeout} s",
        "power_shutdown_msg": "PC will shut down in 5 seconds",
        "power_restart_msg": "PC will restart in 5 seconds",
        "power_lock_msg": "PC locked",
        "power_cancelled_msg": "Shutdown/restart cancelled",
        "power_unknown": "Unknown action: {action}",
        "shutdown_comment": "DashKotlin: shutdown requested from phone",
        "restart_comment": "DashKotlin: restart requested from phone",
        "kill_invalid_pid": "Invalid process PID",
        "kill_system_pid": "Cannot end a system process (PID {pid})",
        "kill_self": "Cannot end the DashKotlin server itself",
        "kill_done_fallback": "Process (PID {pid}) ended",
        "kill_error_fallback": "Failed to end process (code {code})",
        "kill_timeout": "Timed out ending process PID {pid}",
        "thread_name": "Thread {n}",
        "settings_general_title": "General",
        "pin_header_label": "PIN: ",
        "pin_title": "Connection protection (PIN)",
        "pin_status_random": "Random PIN — a new one on every server start",
        "pin_status_custom": "Your own PIN is set",
        "pin_status_off": "Protection is off — no PIN required",
        "pin_required_label": "Require a PIN on connect",
        "pin_required_warning": (
            "Less secure: with protection off, anyone on the local network who "
            "knows the IP and port can connect, run commands and control the PC "
            "without a PIN."
        ),
        "pin_custom_label": "Custom PIN (4 digits):",
        "pin_set_btn": "Set PIN",
        "pin_random_btn": "Random PIN",
        "pin_set_ok_log": "Custom connection PIN set",
        "pin_set_invalid_log": "PIN must be exactly 4 digits",
        "pin_random_log": "New random PIN generated",
        "pin_on_log": "PIN connection protection enabled",
        "pin_off_log": "PIN connection protection disabled (less secure)",
        "devices_title": "Remembered devices",
        "devices_empty": "No remembered devices — every phone connects with a PIN",
        "device_forget_btn": "Forget",
        "devices_forget_all_btn": "Forget all devices",
        "device_forgot_log": "Device “{name}” forgotten (a PIN will be needed next time)",
        "devices_forgot_all_log": "All remembered devices forgotten",
        "auth_pending_log": "Unauthenticated connection: {addr} (waiting for PIN)",
        "auth_blocked_log": "Request from unauthenticated client {addr} ({type}) — PIN required",
        "auth_ok_pin_log": "Client {addr} authenticated with a PIN",
        "auth_ok_token_log": "Client {addr} authenticated with a device token (“{name}”)",
        "auth_bad_token_log": "Invalid device token from {addr}",
        "auth_wrong_log": "Wrong PIN from {addr}",
        "auth_lockout_log": "PIN guessing from {addr}: IP locked for {sec} s",
        "auth_timeout_log": "Client {addr} did not enter a PIN within {sec} s — connection closed",
    },
}


def _strings(lang: str | None = None) -> dict:
    return STRINGS.get(lang or _LANG) or STRINGS["en"]


# ─── PIN-защита подключения ─────────────────────────────────────────
# Пока клиент не авторизован, сервер не отдаёт ему телеметрию и не выполняет
# его команды. Авторизация — сообщением {"type": "auth", ...}:
#   pin       — 4 цифры, показанные в окне сервера (случайные при старте
#               или заданные пользователем), с опцией remember=true;
#   token     — токен запомненного устройства (выдаётся после PIN+remember).
# Свой PIN хранится в конфиге только как PBKDF2-хэш с солью, токены устройств
# — как SHA-256 хэши в trusted_devices.json. Неверные PIN ограничиваются
# по IP: 5 попыток за минуту — и IP заблокирован на минуту, иначе 4-значный
# PIN перебирается за минуты. Неавторизованный сокет закрывается через 60 с.

_PIN_ITERATIONS = 100_000
_AUTH_TIMEOUT_SEC = 60
_PIN_MAX_ATTEMPTS = 5
_PIN_LOCKOUT_SEC = 60

_devices_lock = threading.Lock()


def _generate_random_pin() -> str:
    return f"{secrets.randbelow(10_000):04d}"


# Случайный PIN живёт только в памяти процесса и виден в окне сервера;
# при каждом запуске генерируется новый.
_pin_random: str = _generate_random_pin()


def _devices_path() -> str:
    return os.path.join(os.path.dirname(_config_path()), "trusted_devices.json")


def _load_trusted_devices() -> dict:
    try:
        with open(_devices_path(), encoding="utf-8") as f:
            data = json.load(f)
        return data if isinstance(data, dict) else {}
    except Exception:
        return {}


_trusted_devices: dict = _load_trusted_devices()


def _save_trusted_devices() -> None:
    try:
        with open(_devices_path(), "w", encoding="utf-8") as f:
            json.dump(_trusted_devices, f)
    except Exception:
        pass


def _pin_enabled() -> bool:
    return bool(_CONFIG.get("pin_enabled", True))


def _pin_custom_hash() -> dict | None:
    custom = _CONFIG.get("pin_custom")
    if isinstance(custom, dict) and custom.get("salt") and custom.get("hash"):
        return custom
    return None


def _pin_is_custom() -> bool:
    return _pin_custom_hash() is not None


def _pin_hash(pin: str, salt: bytes) -> str:
    return hashlib.pbkdf2_hmac("sha256", pin.encode("utf-8"), salt, _PIN_ITERATIONS).hex()


def _pin_matches(candidate: str) -> bool:
    custom = _pin_custom_hash()
    if custom:
        try:
            salt = bytes.fromhex(custom["salt"])
        except Exception:
            return False
        return hmac.compare_digest(_pin_hash(candidate, salt), custom["hash"])
    return hmac.compare_digest(candidate, _pin_random)


def _set_custom_pin(pin: str) -> None:
    salt = secrets.token_bytes(16)
    _CONFIG["pin_custom"] = {"salt": salt.hex(), "hash": _pin_hash(pin, salt)}
    _save_config()


def _clear_custom_pin() -> None:
    _CONFIG.pop("pin_custom", None)
    _save_config()


def _token_hash(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def _issue_device_token(device_id: str, device_name: str) -> str:
    token = secrets.token_hex(32)
    now = int(time.time() * 1000)
    with _devices_lock:
        _trusted_devices[device_id] = {
            "name": device_name or device_id,
            "tokenHash": _token_hash(token),
            "createdAt": now,
            "lastSeenAt": now,
        }
        _save_trusted_devices()
    return token


def _check_device_token(device_id: str, token: str) -> bool:
    with _devices_lock:
        dev = _trusted_devices.get(device_id)
        if not dev or not dev.get("tokenHash"):
            return False
        if not hmac.compare_digest(_token_hash(token), dev["tokenHash"]):
            return False
        dev["lastSeenAt"] = int(time.time() * 1000)
        _save_trusted_devices()
        return True


def _forget_device(device_id: str) -> None:
    with _devices_lock:
        if _trusted_devices.pop(device_id, None) is not None:
            _save_trusted_devices()


_pin_attempts: dict[str, list[float]] = {}
_pin_locked_until: dict[str, float] = {}


def _pin_lock_remaining(ip: str) -> float:
    remaining = _pin_locked_until.get(ip, 0.0) - time.monotonic()
    if remaining <= 0:
        _pin_locked_until.pop(ip, None)
        return 0.0
    return remaining


def _pin_record_failure(ip: str) -> float:
    """Зафиксировать неверный PIN; вернуть длительность блокировки (0 — нет)."""
    now = time.monotonic()
    attempts = [t for t in _pin_attempts.get(ip, []) if now - t < 60]
    attempts.append(now)
    _pin_attempts[ip] = attempts
    if len(attempts) >= _PIN_MAX_ATTEMPTS:
        _pin_locked_until[ip] = now + _PIN_LOCKOUT_SEC
        return float(_PIN_LOCKOUT_SEC)
    return 0.0


def _pin_record_success(ip: str) -> None:
    _pin_attempts.pop(ip, None)
    _pin_locked_until.pop(ip, None)


# ─── Helpers ────────────────────────────────────────────────────────

def resource_path(relative: str) -> str:
    """Resolve path for both dev and PyInstaller frozen bundle."""
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, relative)


def get_local_ip() -> str:
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


def get_mac_address() -> str:
    """Get active network adapter physical MAC address."""
    try:
        node = uuid.getnode()
        return ":".join(f"{(node >> 8 * i) & 0xFF:02X}" for i in reversed(range(6)))
    except Exception:
        return "00:00:00:00:00:00"


def is_admin() -> bool:
    try:
        return ctypes.windll.shell32.IsUserAnAdmin() != 0
    except Exception:
        return False


def get_base_cpu_clock() -> float:
    """Read nominal CPU clock from Windows registry (in MHz)."""
    try:
        key = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0")
        mhz, _ = winreg.QueryValueEx(key, "~MHz")
        return float(mhz)
    except Exception:
        return 3800.0


def get_physical_ram() -> tuple[float, float, float]:
    """
    Get strictly PHYSICAL RAM metrics via Win32 GlobalMemoryStatusEx.
    Excludes Virtual Memory / Committed PageFile so values match Physical RAM exactly.
    """
    try:
        class MEMORYSTATUSEX(ctypes.Structure):
            _fields_ = [
                ("dwLength", ctypes.c_ulong),
                ("dwMemoryLoad", ctypes.c_ulong),
                ("ullTotalPhys", ctypes.c_ulonglong),
                ("ullAvailPhys", ctypes.c_ulonglong),
                ("ullTotalPageFile", ctypes.c_ulonglong),
                ("ullAvailPageFile", ctypes.c_ulonglong),
                ("ullTotalVirtual", ctypes.c_ulonglong),
                ("ullAvailVirtual", ctypes.c_ulonglong),
                ("sullAvailExtendedVirtual", ctypes.c_ulonglong),
            ]
        stat = MEMORYSTATUSEX()
        stat.dwLength = ctypes.sizeof(MEMORYSTATUSEX)
        ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(stat))

        total_gb = round(stat.ullTotalPhys / (1024**3), 1)
        used_gb = round((stat.ullTotalPhys - stat.ullAvailPhys) / (1024**3), 1)
        pct = round((used_gb / total_gb) * 100, 1) if total_gb > 0 else float(stat.dwMemoryLoad)
        return used_gb, total_gb, pct
    except Exception:
        return 0.0, 0.0, 0.0


def decode_bytes(data: bytes) -> str:
    """Decode process output with fallback across standard Russian Windows encodings."""
    if not data:
        return ""
    for enc in ("utf-8", "cp866", "cp1251", "latin-1"):
        try:
            return data.decode(enc)
        except (UnicodeDecodeError, LookupError):
            continue
    return data.decode("utf-8", errors="replace")


# ─── Hardware Monitor ───────────────────────────────────────────────

_computer = None
_HardwareType = None
_SensorType = None


def init_monitor():
    global _computer, _HardwareType, _SensorType
    try:
        from pythonnet import load
        load("netfx")
    except Exception:
        pass

    import clr

    dll_dir = resource_path("lib")
    if not os.path.isdir(dll_dir):
        raise FileNotFoundError(_strings()["lib_not_found"].format(path=dll_dir))

    if dll_dir not in sys.path:
        sys.path.insert(0, dll_dir)
    clr.AddReference("LibreHardwareMonitorLib")

    from LibreHardwareMonitor.Hardware import Computer, HardwareType, SensorType
    _HardwareType = HardwareType
    _SensorType = SensorType

    comp = Computer()
    comp.IsCpuEnabled = True
    comp.IsGpuEnabled = True
    comp.IsMemoryEnabled = True
    comp.IsMotherboardEnabled = True
    comp.Open()
    _computer = comp
    return comp


# ─── Game & FPS Telemetry ──────────────────────────────────────────

_fps_history_buf = []
_frametime_history_buf = []

def get_foreground_window_info() -> tuple[str, str]:
    """Get title and executable name of active foreground window."""
    try:
        user32 = ctypes.windll.user32
        k32 = ctypes.windll.kernel32
        hwnd = user32.GetForegroundWindow()
        if not hwnd:
            return "", ""
        length = user32.GetWindowTextLengthW(hwnd)
        title_buf = ctypes.create_unicode_buffer(length + 1)
        user32.GetWindowTextW(hwnd, title_buf, length + 1)
        title = title_buf.value.strip()

        pid = ctypes.c_ulong()
        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
        proc_name = ""
        if pid.value > 0:
            hProc = k32.OpenProcess(0x1000, False, pid.value)
            if hProc:
                exe_buf = ctypes.create_unicode_buffer(1024)
                sz = ctypes.c_ulong(1024)
                if k32.QueryFullProcessImageNameW(hProc, 0, exe_buf, ctypes.byref(sz)):
                    proc_name = os.path.basename(exe_buf.value)
                k32.CloseHandle(hProc)
        return title, proc_name
    except Exception:
        return "", ""


# ─── Встроенный захват FPS (PresentMon) ─────────────────────────────
# RTSS/Afterburner выше — необязательные: если их нет, FPS считаем сами.
# PresentMon (Intel, MIT) захватывает события Present через ETW и стримит CSV
# по всем процессам в stdout; мы считаем FPS из интервалов между Present для
# процесса игры. Файл не используем: PresentMon держит CSV так, что прочитать
# его на лету нельзя. Запуск без --process_name надёжнее: имя процесса из
# фокуса окна может не совпасть с тем, кто на самом деле презентит кадры
# (лаунчеры, оверлеи, Vulkan-игры с отдельным GPU-процессом и т.п.).
# Сервер запускается от администратора, прав на ETW хватает.

_pm_proc = None
_pm_thread = None
_pm_lock = threading.Lock()
_pm_header: dict[str, int] | None = None
_pm_by_process: dict[str, list[float]] = {}
_pm_started_at = 0.0
_pm_cooldown_until = 0.0
_pm_status: tuple[str, object] = ("", None)
_pm_stderr_tail: list[str] = []


def _fps_log(msg: str) -> None:
    """Диагностический лог захвата FPS в %APPDATA%\\DashKotlin\\fps.log (кап 256 КБ)."""
    try:
        path = os.path.join(os.path.dirname(_config_path()), "fps.log")
        if os.path.isfile(path) and os.path.getsize(path) > 256 * 1024:
            os.remove(path)
        stamp = datetime.now().strftime("%H:%M:%S")
        with open(path, "a", encoding="utf-8") as f:
            f.write(f"[{stamp}] {msg}\n")
    except Exception:
        pass

_PM_EXCLUDE = {
    "dwm.exe", "explorer.exe", "csrss.exe", "winlogon.exe", "fontdrvhost.exe",
    "dashkotlinserver.exe", "presentmon.exe", "sihost.exe", "ctfmon.exe",
    "conhost.exe", "searchhost.exe", "startmenuexperiencehost.exe",
    "textinputhost.exe", "widgets.exe", "widgetservice.exe",
    "chrome.exe", "msedge.exe", "firefox.exe", "windowsterminal.exe",
    "code.exe", "spotify.exe", "discord.exe",
}


def _pm_stop():
    global _pm_proc, _pm_header, _pm_by_process
    if _pm_proc is not None:
        try:
            _pm_proc.terminate()
        except Exception:
            pass
        try:
            _pm_proc.wait(timeout=3)
        except Exception:
            try:
                _pm_proc.kill()
            except Exception:
                pass
        _pm_proc = None
    _pm_header = None
    with _pm_lock:
        _pm_by_process = {}


def _pm_start() -> bool:
    global _pm_proc, _pm_thread, _pm_header, _pm_by_process, _pm_started_at, _pm_status
    exe = resource_path(os.path.join("lib", "PresentMon.exe"))
    if not os.path.isfile(exe):
        _pm_status = ("missing", None)
        return False
    _pm_stop()
    _pm_stderr_tail.clear()
    try:
        _pm_proc = subprocess.Popen(
            [exe, "--session_name", "DashKotlinPM", "--stop_existing_session",
             "--output_stdout",
             "--no_console_stats", "--exclude_dropped",
             "--no_track_display", "--no_track_input", "--no_track_gpu"],
            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
            creationflags=0x08000000,  # CREATE_NO_WINDOW
        )
    except Exception:
        _pm_proc = None
        _pm_status = ("failed", "spawn-error")
        _fps_log("PM spawn failed")
        return False
    _pm_header = None
    with _pm_lock:
        _pm_by_process = {}
    _pm_started_at = time.monotonic()
    _pm_status = ("started", None)
    # Отдельный поток непрерывно читает CSV из пайпа, иначе буфер пайпа
    # забьётся и PresentMon встанет на записи.
    _pm_thread = threading.Thread(
        target=_pm_reader_thread, args=(_pm_proc.stdout,), daemon=True
    )
    _pm_thread.start()
    threading.Thread(
        target=_pm_stderr_reader, args=(_pm_proc.stderr,), daemon=True
    ).start()
    _fps_log("PM started (stdout mode)")
    return True


def _pm_stderr_reader(stream) -> None:
    try:
        for raw in stream:
            line = raw.decode("utf-8", "replace").strip()
            if line:
                _pm_stderr_tail.append(line)
                del _pm_stderr_tail[:-8]
                _fps_log(f"PM stderr: {line}")
    except Exception:
        pass


def _pm_pump():
    """CSV читает отдельный поток; здесь только следим, что PresentMon жив."""
    global _pm_proc, _pm_cooldown_until, _pm_status
    if _pm_proc is None:
        return
    code = _pm_proc.poll()
    if code is not None:
        _pm_proc = None
        _pm_status = ("failed", code)
        _fps_log(f"PM exited code={code} stderr_tail={_pm_stderr_tail[-3:]}")
        # Упал сразу после старта (нет прав на ETW и т.п.) — не спавнить каждую секунду
        if time.monotonic() - _pm_started_at < 2:
            _pm_cooldown_until = time.monotonic() + 10
        return
    if _pm_status[0] == "started" and time.monotonic() - _pm_started_at > 15:
        with _pm_lock:
            has_candidate = any(
                len(v) >= 10 for k, v in _pm_by_process.items() if k not in _PM_EXCLUDE
            )
        if not has_candidate:
            _pm_status = ("nosamples", None)
            _fps_log(f"PM nosamples: no candidate process with >=10 frames; stderr_tail={_pm_stderr_tail[-3:]}")


def _pm_parse_line(raw_line) -> None:
    global _pm_header, _pm_status
    if isinstance(raw_line, bytes):
        raw_line = raw_line.decode("utf-8", errors="replace")
    line = raw_line.strip()
    if not line:
        return
    parts = line.split(",")
    if _pm_header is None:
        low = [p.strip().lower() for p in parts]
        if "msbetweenpresents" in low and ("application" in low or "processname" in low):
            _pm_header = {name: i for i, name in enumerate(low)}
            return
        if parts[0].strip().lower().endswith(".exe"):
            # Заголовок пропущен — формат PresentMon 2.x по умолчанию:
            # Application=0, MsBetweenPresents=11
            _pm_header = {"application": 0, "msbetweenpresents": 11}
        else:
            return
    idx_app = _pm_header.get("application", _pm_header.get("processname", 0))
    idx_between = _pm_header.get("msbetweenpresents")
    if idx_between is None or len(parts) <= max(idx_app, idx_between):
        return
    app_name = parts[idx_app].strip().lower()
    if not app_name.endswith(".exe"):
        return
    raw = parts[idx_between].strip()
    if raw in ("", "NA"):
        return
    try:
        val = float(raw)
    except ValueError:
        return
    if not (0 < val < 1000):
        return
    with _pm_lock:
        samples = _pm_by_process.setdefault(app_name, [])
        samples.append(val)
        while len(samples) > 240:
            samples.pop(0)
        count = len(samples)
        if len(_pm_by_process) > 64:
            # Процессы без кадров вымываем, чтобы словарь не рос бесконечно
            for stale in [k for k, v in _pm_by_process.items() if len(v) < 10]:
                del _pm_by_process[stale]
    if count == 10 and app_name not in _PM_EXCLUDE and _pm_status[0] != "samples":
        _pm_status = ("samples", app_name)
        _fps_log(f"PM first frames from {app_name}")


def _pm_reader_thread(stream) -> None:
    try:
        while True:
            raw_line = stream.readline()
            if not raw_line:
                break
            try:
                _pm_parse_line(raw_line)
            except Exception:
                pass
    except Exception:
        pass


def _pm_stats_for(proc_lower: str):
    """(fps, frametime_ms, fps1_low, fps01_low) по PresentMon для процесса, или None."""
    with _pm_lock:
        samples = list(_pm_by_process.get(proc_lower) or [])
    if len(samples) < 10:
        return None
    recent = samples[-60:]
    avg = sum(recent) / len(recent)
    if avg <= 0:
        return None
    srt = sorted(samples)

    def _low(pct: float):
        v = srt[min(len(srt) - 1, int(len(srt) * pct))]
        return round(1000.0 / v, 1) if v > 0 else None

    return round(1000.0 / avg, 1), round(avg, 1), _low(0.99), _low(0.999)


def _pm_ensure():
    if _pm_proc is not None:
        _pm_pump()
        return
    if time.monotonic() < _pm_cooldown_until:
        return
    if _pm_start():
        _pm_pump()


atexit.register(_pm_stop)


# ─── Запасной захват FPS: DXGI Output Duplication ───────────────────
# Меряет кадры на выходе монитора, поэтому работает для любых API
# (DX/OpenGL/Vulkan), в отличие от событий Present. Запускается отдельным
# процессом (--fps-helper), чтобы падение COM-вызовов не уронило сервер:
# хелпер раз в секунду печатает в stdout "fps frametime low1 low01".

_dup_proc = None
_dup_thread = None
_dup_latest = (0.0, 0.0, 0.0, 0.0, 0.0)  # fps, frametime, low1, low01, monotonic
_dup_started_at = 0.0
_dup_cooldown_until = 0.0
_dup_status: tuple[str, object] = ("", None)


def _dup_reader(stream) -> None:
    global _dup_latest, _dup_status
    try:
        while True:
            line = stream.readline()
            if not line:
                break
            try:
                parts = line.decode("utf-8", "replace").split()
                if len(parts) == 4:
                    fps, ft, l1, l01 = (float(x) for x in parts)
                    _dup_latest = (fps, ft, l1, l01, time.monotonic())
                    if _dup_status[0] != "frames":
                        _dup_status = ("frames", None)
                        _fps_log("dup helper: first frames")
            except Exception:
                pass
    except Exception:
        pass


def _dup_stderr_reader(stream) -> None:
    global _dup_status
    last = ""
    repeat = 0
    try:
        for raw in stream:
            line = raw.decode("utf-8", "replace").strip()
            if not line:
                continue
            if line == last:
                repeat += 1
                continue
            if repeat:
                _fps_log(f"dup helper stderr: repeat x{repeat} of {last!r}")
                repeat = 0
            last = line
            _fps_log(f"dup helper stderr: {line}")
            if "failed" in line and _dup_status[0] != "frames":
                _dup_status = ("failed", line)
    except Exception:
        pass


def _dup_ensure():
    global _dup_proc, _dup_thread, _dup_started_at, _dup_cooldown_until, _dup_status
    if _dup_proc is not None and _dup_proc.poll() is None:
        # Watchdog: хелпер жив, но не печатает строки дольше 10 секунд —
        # COM-сессия зависла (например, после DEVICE_REMOVED). Убиваем
        # процесс целиком: свежий стартует с чистым состоянием.
        last_seen = _dup_latest[4] or _dup_started_at
        if time.monotonic() - _dup_started_at <= 10 or time.monotonic() - last_seen <= 10:
            return
        _fps_log("dup helper silent >10s, restarting process")
        _dup_status = ("failed", "silent restart")
        try:
            _dup_proc.terminate()
        except Exception:
            pass
        try:
            _dup_proc.wait(timeout=2)
        except Exception:
            try:
                _dup_proc.kill()
            except Exception:
                pass
        _dup_proc = None
    elif _dup_proc is not None:
        dead_code = _dup_proc.poll()
        _dup_proc = None
        if _dup_status[0] != "failed":
            _dup_status = ("failed", f"code {dead_code}")
        _fps_log(f"dup helper exited code={dead_code}")
        if time.monotonic() - _dup_started_at < 2:
            _dup_cooldown_until = time.monotonic() + 10
    if time.monotonic() < _dup_cooldown_until:
        return
    if getattr(sys, "frozen", False):
        cmd = [sys.executable, "--fps-helper"]
    else:
        cmd = [sys.executable, os.path.abspath(__file__), "--fps-helper"]
    try:
        _dup_proc = subprocess.Popen(
            cmd, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
            stderr=subprocess.PIPE, creationflags=0x08000000,
        )
    except Exception as exc:
        _dup_proc = None
        _dup_status = ("failed", f"spawn: {exc}")
        _fps_log(f"dup helper spawn failed: {exc!r}")
        return
    _dup_started_at = time.monotonic()
    _dup_status = ("started", None)
    _fps_log("dup helper spawned")
    _dup_thread = threading.Thread(target=_dup_reader, args=(_dup_proc.stdout,), daemon=True)
    _dup_thread.start()
    threading.Thread(target=_dup_stderr_reader, args=(_dup_proc.stderr,), daemon=True).start()


def _dup_stop():
    global _dup_proc
    if _dup_proc is not None:
        try:
            _dup_proc.terminate()
        except Exception:
            pass
        try:
            _dup_proc.wait(timeout=3)
        except Exception:
            try:
                _dup_proc.kill()
            except Exception:
                pass
        _dup_proc = None


def _dup_stats():
    fps, ft, l1, l01, ts = _dup_latest
    if fps <= 0 or time.monotonic() - ts > 3:
        return None
    return (
        round(fps, 1), round(ft, 1),
        round(l1, 1) if l1 > 0 else None,
        round(l01, 1) if l01 > 0 else None,
    )


atexit.register(_dup_stop)


def _fps_helper_attempt() -> None:
    """Одна попытка DXGI Output Duplication; при DEVICE_REMOVED завершается,
    и враппер _fps_helper_main пересоздаёт устройство целиком."""
    import ctypes

    debug = bool(os.environ.get("DASHKOTLIN_FPS_DEBUG"))

    def err(msg):
        print(msg, file=sys.stderr, flush=True)

    def vcall(ptr, index, restype, argtypes, *args):
        vtable = ctypes.cast(ptr, ctypes.POINTER(ctypes.c_void_p))[0]
        fn_addr = ctypes.cast(vtable, ctypes.POINTER(ctypes.c_void_p))[index]
        fn = ctypes.CFUNCTYPE(restype, *argtypes)(fn_addr)
        return fn(ptr, *args)

    def release(ptr):
        if ptr:
            try:
                vcall(ptr, 2, ctypes.c_ulong, [ctypes.c_void_p])
            except Exception:
                pass

    try:
        ctypes.windll.ole32.CoInitializeEx(None, 2)  # COINIT_MULTITHREADED
    except Exception:
        pass

    GUID = ctypes.c_ubyte * 16
    dxgi = ctypes.WinDLL("dxgi.dll")
    dxgi.CreateDXGIFactory1.restype = ctypes.c_long
    dxgi.CreateDXGIFactory1.argtypes = [ctypes.POINTER(GUID), ctypes.POINTER(ctypes.c_void_p)]
    iid_factory1 = GUID()
    ctypes.memmove(iid_factory1, uuid.UUID("7b7166ec-21c7-44ae-b21a-c9ae321ae369").bytes_le, 16)
    factory = ctypes.c_void_p()
    hr = dxgi.CreateDXGIFactory1(ctypes.byref(iid_factory1), ctypes.byref(factory))
    if hr != 0 or not factory:
        err(f"CreateDXGIFactory1 failed: {hr:#x}")
        return

    # Устройство и выход обязаны быть на одном адаптере, иначе DuplicateOutput
    # возвращает DXGI_ERROR_INVALID_CALL (гибридная графика iGPU+dGPU).
    # Ищем адаптер с выходом, подключённым к рабочему столу.
    adapter = ctypes.c_void_p()
    output = ctypes.c_void_p()
    desc_buf = ctypes.create_string_buffer(256)
    chosen = False
    for idx in range(8):
        cand_adapter = ctypes.c_void_p()
        hr = vcall(factory, 12, ctypes.c_long,  # IDXGIFactory1::EnumAdapters1
                   [ctypes.c_void_p, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p)],
                   idx, ctypes.byref(cand_adapter))
        if hr != 0 or not cand_adapter:
            break
        cand_output = ctypes.c_void_p()
        hr = vcall(cand_adapter, 7, ctypes.c_long,  # IDXGIAdapter::EnumOutputs
                   [ctypes.c_void_p, ctypes.c_uint, ctypes.POINTER(ctypes.c_void_p)],
                   0, ctypes.byref(cand_output))
        if hr == 0 and cand_output:
            # DXGI_OUTPUT_DESC: DeviceName[32] (64 байта) + RECT (16) + AttachedToDesktop
            vcall(cand_output, 7, ctypes.c_long,  # IDXGIOutput::GetDesc
                  [ctypes.c_void_p, ctypes.c_void_p],
                  ctypes.addressof(desc_buf))
            attached = struct.unpack_from("<i", desc_buf.raw, 80)[0]
            if attached:
                adapter = cand_adapter
                output = cand_output
                chosen = True
                break
            release(cand_output)
        release(cand_adapter)
    if not chosen:
        err("No attached desktop output found")
        release(factory)
        return

    d3d11 = ctypes.WinDLL("d3d11.dll")
    d3d11.D3D11CreateDevice.restype = ctypes.c_long
    d3d11.D3D11CreateDevice.argtypes = [
        ctypes.c_void_p, ctypes.c_int, ctypes.c_void_p, ctypes.c_uint,
        ctypes.c_void_p, ctypes.c_uint, ctypes.c_uint,
        ctypes.POINTER(ctypes.c_void_p), ctypes.POINTER(ctypes.c_int),
        ctypes.POINTER(ctypes.c_void_p),
    ]
    device = ctypes.c_void_p()
    context = ctypes.c_void_p()
    feature = ctypes.c_int()
    fl = (ctypes.c_uint * 1)(0xB000)  # D3D_FEATURE_LEVEL_11_0
    # С явным адаптером DriverType обязан быть D3D_DRIVER_TYPE_UNKNOWN (0),
    # с HARDWARE создание устройства возвращает ERROR_INVALID_PARAMETER.
    hr = d3d11.D3D11CreateDevice(
        adapter, 0, None, 0, ctypes.cast(fl, ctypes.c_void_p), 1, 7,
        ctypes.byref(device), ctypes.byref(feature), ctypes.byref(context),
    )
    if hr != 0 or not device:
        err(f"D3D11CreateDevice failed: {hr:#x}")
        release(output)
        release(adapter)
        release(factory)
        return

    dup = ctypes.c_void_p()
    # IDXGIOutput1: после 12 методов IDXGIOutput идут GetDisplayModeList1,
    # FindClosestMatchingMode1, GetDisplaySurfaceData1 и только потом DuplicateOutput — слот 22.
    hr = vcall(output, 22, ctypes.c_long,  # IDXGIOutput1::DuplicateOutput
               [ctypes.c_void_p, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)],
               device, ctypes.byref(dup))
    if hr != 0 or not dup:
        err(f"DuplicateOutput failed: {hr:#x}")
        release(context)
        release(device)
        release(output)
        release(adapter)
        release(factory)
        return

    k32 = ctypes.windll.kernel32
    qpf = ctypes.c_int64(0)
    k32.QueryPerformanceFrequency(ctypes.byref(qpf))
    qpfreq = qpf.value or 10_000_000

    WAIT_TIMEOUT = -2005270521    # DXGI_ERROR_WAIT_TIMEOUT
    ACCESS_LOST = -2005270522    # DXGI_ERROR_ACCESS_LOST

    buf = ctypes.create_string_buffer(256)
    accum = 0
    window_start = time.perf_counter()
    last_present_qpc = None
    intervals: list[float] = []
    debug_frames = 0
    dup_failures = 0

    while True:
        if not dup:
            hr = vcall(output, 22, ctypes.c_long,
                       [ctypes.c_void_p, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)],
                       device, ctypes.byref(dup))
            if hr != 0 or not dup:
                dup_failures += 1
                if dup_failures > 10:
                    # Устройство мертво (DEVICE_REMOVED и т.п.) — выходим,
                    # враппер пересоздаст устройство с нуля.
                    err(f"DuplicateOutput keeps failing ({hr:#x}), recreating device")
                    release(context)
                    release(device)
                    release(output)
                    release(adapter)
                    release(factory)
                    return
                time.sleep(0.5)
                continue
            dup_failures = 0
            accum = 0
            window_start = time.perf_counter()
            last_present_qpc = None

        res = ctypes.c_void_p()
        hr = vcall(dup, 8, ctypes.c_long,  # IDXGIOutputDuplication::AcquireNextFrame
                   [ctypes.c_void_p, ctypes.c_uint, ctypes.c_void_p, ctypes.POINTER(ctypes.c_void_p)],
                   100, ctypes.addressof(buf), ctypes.byref(res))

        if hr == WAIT_TIMEOUT:
            pass
        elif hr == ACCESS_LOST:
            release(dup)
            dup = ctypes.c_void_p()
            continue
        elif hr != 0:
            err(f"AcquireNextFrame failed: {hr:#x}")
            break
        else:
            raw = buf.raw
            last_present = struct.unpack_from("<q", raw, 0)[0]
            count = struct.unpack_from("<I", raw, 16)[0]  # AccumulatedFrames (после LastPresentTime и LastMouseUpdateTime)
            if debug and debug_frames < 8:
                err(f"frameinfo qwords={struct.unpack_from('<8q', raw, 0)} "
                    f"dwords={struct.unpack_from('<16i', raw, 0)}")
                debug_frames += 1
            if not (0 < count <= 1000):
                count = 1
            accum += count
            if last_present_qpc is not None and last_present > last_present_qpc:
                per_frame_ms = (last_present - last_present_qpc) * 1000.0 / qpfreq / count
                if 0 < per_frame_ms < 1000:
                    intervals.extend([per_frame_ms] * count)
                    while len(intervals) > 600:
                        del intervals[:len(intervals) - 600]
            last_present_qpc = last_present
            if res:
                release(res)
            vcall(dup, 14, ctypes.c_long, [ctypes.c_void_p])  # ReleaseFrame (после GetFrame*Rects/Map/Unmap)

        now = time.perf_counter()
        if now - window_start >= 1.0:
            elapsed = now - window_start
            fps = accum / elapsed if elapsed > 0 else 0.0
            if fps > 0:
                ft = 1000.0 / fps
                if intervals:
                    srt = sorted(intervals)

                    def _low(pct):
                        v = srt[min(len(srt) - 1, int(len(srt) * pct))]
                        return 1000.0 / v if v > 0 else 0.0

                    l1 = _low(0.99)
                    l01 = _low(0.999)
                else:
                    l1 = l01 = fps
                print(f"{fps:.1f} {ft:.1f} {l1:.1f} {l01:.1f}", flush=True)
            else:
                print("0.0 0.0 0.0 0.0", flush=True)
            accum = 0
            window_start = now

    # Цикл покидается только по жёсткой ошибке AcquireNextFrame (например,
    # DEVICE_REMOVED при смене режима дисплея). Отпускаем всё явно: утечённый
    # объект дублирования блокирует следующие попытки E_INVALIDARG.
    if dup:
        release(dup)
    release(context)
    release(device)
    release(output)
    release(adapter)
    release(factory)


def _fps_helper_main() -> None:
    """Вечный ретрай: любая ошибка попытки (DEVICE_REMOVED, смена режима
    дисплея, ACCESS_LOST-цикл) не убивает хелпер — процесс живёт до kill от родителя."""
    while True:
        try:
            _fps_helper_attempt()
        except Exception as exc:  # ctypes COM-вызовы могут бросать исключения
            print(f"fps helper attempt crashed: {exc!r}", file=sys.stderr, flush=True)
        time.sleep(1.0)


def read_game_telemetry() -> dict:
    global _fps_history_buf, _frametime_history_buf

    k32 = ctypes.windll.kernel32
    k32.OpenFileMappingA.restype = ctypes.c_void_p
    k32.MapViewOfFile.restype = ctypes.c_void_p

    fps_val = None
    frametime_val = None
    fps_1_low = None
    fps_01_low = None
    game_name = ""
    proc_name = ""
    is_active = False

    # 1. Check RTSS Shared Memory (RTSSSharedMemoryV2)
    try:
        hMapRTSS = k32.OpenFileMappingA(4, False, b"RTSSSharedMemoryV2")
        if hMapRTSS:
            pBuf = k32.MapViewOfFile(hMapRTSS, 4, 0, 0, 0)
            if pBuf:
                sig, ver, appEntrySize, appArrOffset, appArrSize = struct.unpack_from("IIIII", ctypes.string_at(pBuf, 20))
                for i in range(appArrSize):
                    entry_ptr = pBuf + appArrOffset + i * appEntrySize
                    pid = struct.unpack_from("I", ctypes.string_at(entry_ptr, 4))[0]
                    if pid > 0:
                        name_raw = ctypes.string_at(entry_ptr + 4, 260).split(b"\x00")[0]
                        app_name = name_raw.decode("utf-8", errors="replace")
                        if app_name and app_name.lower() not in ("dwm.exe", "explorer.exe"):
                            proc_name = app_name
                            game_name = os.path.splitext(app_name)[0]
                            dwFrameTime, dwStatFramerate = struct.unpack_from("II", ctypes.string_at(entry_ptr + 280, 8))
                            if dwStatFramerate > 0 or dwFrameTime > 0:
                                fps_val = float(dwStatFramerate) if dwStatFramerate < 10000 else float(dwStatFramerate) / 1000.0
                                frametime_val = float(dwFrameTime) / 1000.0 if dwFrameTime > 0 else (1000.0 / fps_val if fps_val > 0 else None)
                                is_active = True

                                buf_count = struct.unpack_from("I", ctypes.string_at(entry_ptr + 4400, 4))[0]
                                if buf_count > 10:
                                    sample_count = min(buf_count, 1024)
                                    buf_raw = ctypes.string_at(entry_ptr + 288, sample_count * 4)
                                    ft_samples = [x / 1000.0 for x in struct.unpack(f"{sample_count}I", buf_raw) if x > 0]
                                    if len(ft_samples) >= 10:
                                        sorted_ft = sorted(ft_samples)
                                        idx_99 = int(len(sorted_ft) * 0.99)
                                        idx_999 = int(len(sorted_ft) * 0.999)
                                        t_99 = sorted_ft[min(idx_99, len(sorted_ft) - 1)]
                                        t_999 = sorted_ft[min(idx_999, len(sorted_ft) - 1)]
                                        if t_99 > 0:
                                            fps_1_low = round(1000.0 / t_99, 1)
                                        if t_999 > 0:
                                            fps_01_low = round(1000.0 / t_999, 1)
                                break
                k32.UnmapViewOfFile(ctypes.c_void_p(pBuf))
            k32.CloseHandle(ctypes.c_void_p(hMapRTSS))
    except Exception:
        pass

    # 2. Check MAHM (MSI Afterburner) if FPS not found from RTSS
    if fps_val is None:
        try:
            hMapMAHM = k32.OpenFileMappingA(4, False, b"MAHMSharedMemory")
            if hMapMAHM:
                pBuf = k32.MapViewOfFile(hMapMAHM, 4, 0, 0, 0)
                if pBuf:
                    raw = ctypes.string_at(pBuf, 32)
                    sig, ver, hSize, numEntries, entrySize, ts = struct.unpack_from("IIIIII", raw)
                    for i in range(numEntries):
                        off = hSize + i * entrySize
                        ent = ctypes.string_at(pBuf + off, entrySize)
                        name = ent[:260].split(b"\x00")[0].decode("latin-1", errors="ignore").strip()
                        val = struct.unpack_from("f", ent, 1300)[0]
                        if not math.isnan(val) and val > 0:
                            n_lower = name.lower()
                            if "framerate 1% low" in n_lower or "1% low" in n_lower:
                                fps_1_low = round(val, 1)
                            elif "framerate 0.1% low" in n_lower or "0.1% low" in n_lower:
                                fps_01_low = round(val, 1)
                            elif "frametime" in n_lower:
                                frametime_val = round(val, 1)
                            elif "framerate" in n_lower or n_lower == "fps":
                                fps_val = round(val, 1)
                                is_active = True
                    k32.UnmapViewOfFile(ctypes.c_void_p(pBuf))
                k32.CloseHandle(ctypes.c_void_p(hMapMAHM))
        except Exception:
            pass

    # 3. Detect Active Foreground Window
    fg_title, fg_proc = get_foreground_window_info()
    if fg_proc and fg_proc.lower() not in ("explorer.exe", "dashkotlinserver.exe", "cmd.exe", "powershell.exe", "taskmgr.exe"):
        if not proc_name:
            proc_name = fg_proc
        if not game_name:
            game_name = fg_title if fg_title else os.path.splitext(fg_proc)[0]

    # 4. Встроенный захват PresentMon, если RTSS/Afterburner не дали FPS
    if fps_val is None:
        _pm_ensure()
        pm = _pm_stats_for(proc_name.lower()) if proc_name else None
        has_candidate = False
        if pm is None and _pm_by_process:
            # Фокус мог быть у оверлея/лаунчера: берём самый активный по кадрам
            # процесс, кроме заведомо не-игровых (dwm, браузеры и т.п.).
            with _pm_lock:
                candidates = [(len(v), k) for k, v in _pm_by_process.items() if k not in _PM_EXCLUDE]
            if candidates:
                has_candidate = True
                _count, best = max(candidates)
                pm = _pm_stats_for(best)
                # Атрибуция: самый активный процесс даже до порога выборки —
                # по нему же назовём кадры DXGI-хелпера, если PM не дотянул.
                proc_name = best
                if fg_proc and fg_proc.lower() == best and fg_title:
                    game_name = fg_title
                else:
                    game_name = os.path.splitext(best)[0]
        if pm is None and ((proc_name and proc_name.lower() not in _PM_EXCLUDE) or has_candidate):
            # PresentMon кадров не дал — запасной путь через Output Duplication
            _dup_ensure()
            pm = _dup_stats()
            if pm is not None and not proc_name:
                # Фокус у не-игрового окна, а процесс не определился — кадр
                # дисплея всё равно честный, но без имени не показываем.
                pm = None
        if pm is not None:
            fps_val, frametime_val, fps_1_low, fps_01_low = pm
            is_active = True

    # If FPS is present, record history
    if fps_val is not None and fps_val > 0:
        is_active = True
        if frametime_val is None and fps_val > 0:
            frametime_val = round(1000.0 / fps_val, 1)

        _fps_history_buf.append(round(fps_val, 1))
        while len(_fps_history_buf) > 60:
            _fps_history_buf.pop(0)

        if frametime_val is not None:
            _frametime_history_buf.append(round(frametime_val, 1))
            while len(_frametime_history_buf) > 60:
                _frametime_history_buf.pop(0)

        # Approximate 1% low and 0.1% low from buffer if not provided by hardware monitor
        if fps_1_low is None and len(_frametime_history_buf) >= 5:
            sorted_ft = sorted(_frametime_history_buf)
            idx99 = max(0, int(len(sorted_ft) * 0.95))
            if sorted_ft[idx99] > 0:
                fps_1_low = round(1000.0 / sorted_ft[idx99], 1)
        if fps_01_low is None and len(_frametime_history_buf) >= 5:
            sorted_ft = sorted(_frametime_history_buf)
            idx999 = len(sorted_ft) - 1
            if sorted_ft[idx999] > 0:
                fps_01_low = round(1000.0 / sorted_ft[idx999], 1)

    return {
        "active": is_active,
        "name": game_name,
        "process": proc_name,
        "fps": round(fps_val, 1) if fps_val is not None else None,
        "frametimeMs": round(frametime_val, 1) if frametime_val is not None else None,
        "fps1PercentLow": round(fps_1_low, 1) if fps_1_low is not None else None,
        "fps01PercentLow": round(fps_01_low, 1) if fps_01_low is not None else None,
        "frametimeHistory": list(_frametime_history_buf),
        "fpsHistory": list(_fps_history_buf)
    }


def read_telemetry() -> dict | None:
    if _computer is None:
        return None

    HT = _HardwareType
    ST = _SensorType

    # Physical RAM directly from Win32 API
    phys_used, phys_total, phys_pct = get_physical_ram()
    base_mhz = get_base_cpu_clock()

    data = {
        "timestamp": int(time.time() * 1000),
        "macAddress": get_mac_address(),
        "cpu": {
            "name": "",
            "temperature": None,
            "frequency": None,
            "cores": []
        },
        "ram": {
            "usedGb": phys_used,
            "totalGb": phys_total,
            "usagePercent": phys_pct
        },
        "gpu": {
            "name": "",
            "temperature": None,
            "hotspotTemperature": None,
            "vramTemperature": None,
            "usagePercent": None,
            "vramUsedMb": None,
            "vramTotalMb": None,
        },
        "game": {
            "active": False,
            "name": "",
            "process": "",
            "fps": None,
            "frametimeMs": None,
            "fps1PercentLow": None,
            "fps01PercentLow": None,
            "frametimeHistory": [],
            "fpsHistory": []
        }
    }

    try:
        total_threads = os.cpu_count() or 8
        cores_dict = {}
        for i in range(1, total_threads + 1):
            cores_dict[i] = {
                "id": i,
                "name": _strings()["thread_name"].format(n=i),
                "frequency": None,
                "temperature": None,
                "load": None
            }
        cpu_pkg_temp = None

        for hw in _computer.Hardware:
            hw.Update()
            for sub in hw.SubHardware:
                sub.Update()

            t = hw.HardwareType

            # ── CPU ──
            if t == HT.Cpu:
                data["cpu"]["name"] = str(hw.Name)
                core_freqs: list[float] = []

                for s in hw.Sensors:
                    if s.Value is None:
                        continue
                    v = float(s.Value)
                    if math.isnan(v):
                        continue
                    n = str(s.Name)

                    # Temperatures
                    if s.SensorType == ST.Temperature:
                        if any(k in n for k in ("Tctl", "Tdie", "Package", "CCD")):
                            cpu_pkg_temp = round(v, 1)
                            data["cpu"]["temperature"] = cpu_pkg_temp
                        elif data["cpu"]["temperature"] is None and "Core" in n:
                            data["cpu"]["temperature"] = round(v, 1)

                        # Per-core / thread temp
                        m = re.search(r"Core #?(\d+)", n)
                        if m:
                            cid = int(m.group(1))
                            if cid in cores_dict and v > 0:
                                cores_dict[cid]["temperature"] = round(v, 1)

                    # Clocks
                    elif s.SensorType == ST.Clock:
                        m = re.search(r"Core #?(\d+)", n)
                        if m:
                            cid = int(m.group(1))
                            if cid in cores_dict and v > 100:
                                cores_dict[cid]["frequency"] = round(v, 0)
                            # Map physical core clock to logical sibling threads
                            th1 = (cid - 1) * 2 + 1
                            th2 = (cid - 1) * 2 + 2
                            if th1 in cores_dict and v > 100:
                                cores_dict[th1]["frequency"] = round(v, 0)
                            if th2 in cores_dict and v > 100:
                                cores_dict[th2]["frequency"] = round(v, 0)

                        if "Core" in n and v > 100:
                            core_freqs.append(v)

                    # Loads
                    elif s.SensorType == ST.Load:
                        m = re.search(r"CPU Core #?(\d+)", n)
                        if m:
                            cid = int(m.group(1))
                            if cid not in cores_dict:
                                cores_dict[cid] = {
                                    "id": cid,
                                    "name": _strings()["thread_name"].format(n=cid),
                                    "frequency": None,
                                    "temperature": None,
                                    "load": None
                                }
                            cores_dict[cid]["load"] = round(v, 0)

                # Общая частота — средняя по физическим ядрам, а не максимум:
                # максимум почти всегда равен турбо-пределу, потому что на нём
                # в каждый момент времени находится хотя бы одно ядро.
                known_freqs = [fr for fr in core_freqs if fr > 100]
                avg_freq = round(sum(known_freqs) / len(known_freqs), 0) if known_freqs else None

                # Set package temp and frequency fallbacks to all threads
                for cid, cdata in cores_dict.items():
                    if cdata["temperature"] is None and cpu_pkg_temp is not None:
                        cdata["temperature"] = cpu_pkg_temp
                    if cdata["frequency"] is None:
                        cdata["frequency"] = avg_freq if avg_freq is not None else base_mhz

                data["cpu"]["frequency"] = avg_freq if avg_freq is not None else base_mhz
                data["cpu"]["cores"] = [cores_dict[k] for k in sorted(cores_dict.keys())]

            # ── GPU ──
            elif t in (HT.GpuNvidia, HT.GpuAmd, HT.GpuIntel):
                data["gpu"]["name"] = str(hw.Name)
                for s in hw.Sensors:
                    if s.Value is None:
                        continue
                    v = float(s.Value)
                    if math.isnan(v):
                        continue
                    n = str(s.Name)

                    if s.SensorType == ST.Temperature:
                        if "Hot Spot" in n or "Hotspot" in n:
                            data["gpu"]["hotspotTemperature"] = round(v, 1)
                        elif any(k in n for k in ("Memory Junction", "VRAM", "Memory")):
                            data["gpu"]["vramTemperature"] = round(v, 1)
                        elif data["gpu"]["temperature"] is None and ("Core" in n or "GPU" in n):
                            data["gpu"]["temperature"] = round(v, 1)

                    elif s.SensorType == ST.Load:
                        if "GPU Core" in n:
                            data["gpu"]["usagePercent"] = round(v, 1)

                    elif s.SensorType == ST.SmallData:
                        if "GPU Memory Used" in n:
                            data["gpu"]["vramUsedMb"] = round(v, 0)
                        elif "GPU Memory Total" in n:
                            data["gpu"]["vramTotalMb"] = round(v, 0)

        # Game and FPS telemetry
        data["game"] = read_game_telemetry()

    except Exception as e:
        print(f"Error reading sensors: {e}")

    return data


# ─── Remote Execution & Power Control ──────────────────────────────

def execute_command(shell: str, command: str, timeout: int = 30, lang: str | None = None) -> dict:
    """Execute CMD or PowerShell command with encoding handling."""
    creation_flags = 0x08000000  # CREATE_NO_WINDOW
    try:
        if shell.lower() == "powershell":
            args = ["powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-Command", command]
        else:
            args = ["cmd", "/c", command]

        proc = subprocess.Popen(
            args,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            creationflags=creation_flags
        )
        try:
            stdout_bytes, stderr_bytes = proc.communicate(timeout=timeout)
            out = decode_bytes(stdout_bytes)
            err = decode_bytes(stderr_bytes)
            return {"output": out, "error": err, "exitCode": proc.returncode}
        except subprocess.TimeoutExpired:
            proc.kill()
            return {"output": "", "error": _strings(lang)["exec_timeout"].format(timeout=timeout), "exitCode": -1}
    except Exception as e:
        return {"output": "", "error": str(e), "exitCode": -1}


def power_action(action: str, lang: str | None = None) -> dict:
    """Execute PC power management action."""
    s = _strings(lang)
    action = action.lower().strip()
    try:
        if action == "shutdown":
            subprocess.run(["shutdown", "/s", "/t", "5", "/c", s["shutdown_comment"]],
                           creationflags=0x08000000)
            return {"action": action, "success": True, "message": s["power_shutdown_msg"]}
        elif action == "restart":
            subprocess.run(["shutdown", "/r", "/t", "5", "/c", s["restart_comment"]],
                           creationflags=0x08000000)
            return {"action": action, "success": True, "message": s["power_restart_msg"]}
        elif action == "lock":
            ctypes.windll.user32.LockWorkStation()
            return {"action": action, "success": True, "message": s["power_lock_msg"]}
        elif action == "cancel_shutdown":
            subprocess.run(["shutdown", "/a"], creationflags=0x08000000)
            return {"action": action, "success": True, "message": s["power_cancelled_msg"]}
        else:
            return {"action": action, "success": False, "message": s["power_unknown"].format(action=action)}
    except Exception as e:
        return {"action": action, "success": False, "message": str(e)}


# ─── Task Manager (Processes) ──────────────────────────────────────

class _PROCESSENTRY32W(ctypes.Structure):
    _fields_ = [
        ("dwSize", wintypes.DWORD),
        ("cntUsage", wintypes.DWORD),
        ("th32ProcessID", wintypes.DWORD),
        ("th32DefaultHeapID", ctypes.c_size_t),
        ("th32ModuleID", wintypes.DWORD),
        ("cntThreads", wintypes.DWORD),
        ("th32ParentProcessID", wintypes.DWORD),
        ("pcPriClassBase", wintypes.LONG),
        ("dwFlags", wintypes.DWORD),
        ("szExeFile", wintypes.WCHAR * 260),
    ]


class _PROCESS_MEMORY_COUNTERS(ctypes.Structure):
    _fields_ = [
        ("cb", wintypes.DWORD),
        ("PageFaultCount", wintypes.DWORD),
        ("PeakWorkingSetSize", ctypes.c_size_t),
        ("WorkingSetSize", ctypes.c_size_t),
        ("QuotaPeakPagedPoolUsage", ctypes.c_size_t),
        ("QuotaPagedPoolUsage", ctypes.c_size_t),
        ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t),
        ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
        ("PagefileUsage", ctypes.c_size_t),
        ("PeakPagefileUsage", ctypes.c_size_t),
    ]


_proc_cpu_cache: dict[int, tuple[int, float]] = {}
_proc_cpu_lock = threading.Lock()


def _get_window_titles_by_pid() -> dict[int, str]:
    """Map PID -> primary visible window title."""
    titles: dict[int, str] = {}
    try:
        user32 = ctypes.windll.user32
        WNDENUMPROC = ctypes.WINFUNCTYPE(wintypes.BOOL, wintypes.HWND, wintypes.LPARAM)

        def _enum_cb(hwnd, _lparam):
            if user32.IsWindowVisible(hwnd):
                length = user32.GetWindowTextLengthW(hwnd)
                if length > 0:
                    buf = ctypes.create_unicode_buffer(length + 1)
                    user32.GetWindowTextW(hwnd, buf, length + 1)
                    title = buf.value.strip()
                    if title:
                        pid = ctypes.c_ulong()
                        user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
                        if pid.value > 0 and pid.value not in titles:
                            titles[pid.value] = title
            return True

        cb = WNDENUMPROC(_enum_cb)
        user32.EnumWindows(cb, 0)
    except Exception:
        pass
    return titles


def get_processes_list() -> list[dict]:
    """Enumerate active Windows processes with RAM, CPU%, and visible window title."""
    k32 = ctypes.windll.kernel32
    TH32CS_SNAPPROCESS = 0x00000002
    PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
    PROCESS_VM_READ = 0x0010

    snap = k32.CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0)
    if snap == ctypes.c_void_p(-1).value or snap == -1:
        return []

    window_titles = _get_window_titles_by_pid()
    now = time.monotonic()
    cpu_count = os.cpu_count() or 1
    results: list[dict] = []
    seen_pids: set[int] = set()

    try:
        pe = _PROCESSENTRY32W()
        pe.dwSize = ctypes.sizeof(_PROCESSENTRY32W)
        if not k32.Process32FirstW(snap, ctypes.byref(pe)):
            return []

        while True:
            pid = int(pe.th32ProcessID)
            name = pe.szExeFile
            if pid > 0 and name:
                seen_pids.add(pid)
                mem_mb = 0.0
                cpu_pct = 0.0

                h_proc = k32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION | PROCESS_VM_READ, False, pid)
                if not h_proc:
                    h_proc = k32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, False, pid)

                if h_proc:
                    try:
                        pmc = _PROCESS_MEMORY_COUNTERS()
                        pmc.cb = ctypes.sizeof(_PROCESS_MEMORY_COUNTERS)
                        if k32.K32GetProcessMemoryInfo(h_proc, ctypes.byref(pmc), pmc.cb):
                            mem_mb = round(pmc.WorkingSetSize / (1024 * 1024), 1)

                        ft_c, ft_e, ft_k, ft_u = (
                            wintypes.FILETIME(),
                            wintypes.FILETIME(),
                            wintypes.FILETIME(),
                            wintypes.FILETIME(),
                        )
                        if k32.GetProcessTimes(h_proc, ctypes.byref(ft_c), ctypes.byref(ft_e), ctypes.byref(ft_k), ctypes.byref(ft_u)):
                            k_100ns = (ft_k.dwHighDateTime << 32) | ft_k.dwLowDateTime
                            u_100ns = (ft_u.dwHighDateTime << 32) | ft_u.dwLowDateTime
                            total_100ns = k_100ns + u_100ns

                            with _proc_cpu_lock:
                                prev = _proc_cpu_cache.get(pid)
                                _proc_cpu_cache[pid] = (total_100ns, now)

                            if prev is not None:
                                prev_100ns, prev_t = prev
                                dt = now - prev_t
                                if dt > 0.05 and total_100ns >= prev_100ns:
                                    cpu_sec = (total_100ns - prev_100ns) / 10_000_000.0
                                    cpu_pct = round(min(100.0, max(0.0, (cpu_sec / (dt * cpu_count)) * 100.0)), 1)
                    finally:
                        k32.CloseHandle(h_proc)

                title = window_titles.get(pid, "")
                results.append({
                    "pid": pid,
                    "name": name,
                    "title": title,
                    "memoryMb": mem_mb,
                    "cpuPercent": cpu_pct,
                    "hasWindow": bool(title),
                })

            if not k32.Process32NextW(snap, ctypes.byref(pe)):
                break
    finally:
        k32.CloseHandle(snap)

    with _proc_cpu_lock:
        stale = [p for p in _proc_cpu_cache if p not in seen_pids]
        for p in stale:
            _proc_cpu_cache.pop(p, None)

    results.sort(key=lambda p: (-p["memoryMb"], p["name"].lower()))
    return results


def kill_process_by_pid(pid: int, lang: str | None = None) -> dict:
    """Terminate a process by PID using taskkill."""
    s = _strings(lang)
    try:
        pid_int = int(pid)
    except (TypeError, ValueError):
        return {"pid": 0, "success": False, "message": s["kill_invalid_pid"]}

    if pid_int <= 4:
        return {"pid": pid_int, "success": False, "message": s["kill_system_pid"].format(pid=pid_int)}
    if pid_int == os.getpid():
        return {"pid": pid_int, "success": False, "message": s["kill_self"]}

    try:
        proc = subprocess.Popen(
            ["taskkill", "/PID", str(pid_int), "/F"],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            creationflags=0x08000000,
        )
        stdout_b, stderr_b = proc.communicate(timeout=10)
        out = decode_bytes(stdout_b).strip()
        err = decode_bytes(stderr_b).strip()
        if proc.returncode == 0:
            return {"pid": pid_int, "success": True, "message": out or s["kill_done_fallback"].format(pid=pid_int)}
        return {"pid": pid_int, "success": False, "message": err or out or s["kill_error_fallback"].format(code=proc.returncode)}
    except subprocess.TimeoutExpired:
        return {"pid": pid_int, "success": False, "message": s["kill_timeout"].format(pid=pid_int)}
    except Exception as e:
        return {"pid": pid_int, "success": False, "message": str(e)}


# ─── Автозапуск и системный трей ────────────────────────────────────
# Автозапуск: значение в HKCU\...\Run — запись без администратора. EXE собран
# с манифестом --uac-admin, поэтому при входе в Windows будет запрос UAC.
# Трей: отдельное скрытое окно в собственном Win32-потоке (Shell_NotifyIcon),
# команды главному окну передаются списком, который Tk опрашивает по таймеру.

_AUTOSTART_VALUE = "DashKotlinServer"
_AUTOSTART_KEY = r"Software\Microsoft\Windows\CurrentVersion\Run"


def _autostart_command() -> str:
    if getattr(sys, "frozen", False):
        return f'"{sys.executable}"'
    return f'"{sys.executable}" "{os.path.abspath(__file__)}"'


def _autostart_is_enabled() -> bool:
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, _AUTOSTART_KEY) as key:
            winreg.QueryValueEx(key, _AUTOSTART_VALUE)
        return True
    except Exception:
        return False


def _autostart_set(enabled: bool) -> bool:
    try:
        with winreg.OpenKey(winreg.HKEY_CURRENT_USER, _AUTOSTART_KEY, 0, winreg.KEY_SET_VALUE) as key:
            if enabled:
                winreg.SetValueEx(key, _AUTOSTART_VALUE, 0, winreg.REG_SZ, _autostart_command())
            else:
                try:
                    winreg.DeleteValue(key, _AUTOSTART_VALUE)
                except FileNotFoundError:
                    pass
        return True
    except Exception:
        return False


_WM_TRAYICON = 0x0401
_WM_LBUTTONUP = 0x0202
_WM_LBUTTONDBLCLK = 0x0203
_WM_RBUTTONUP = 0x0205
_WM_CONTEXTMENU = 0x007B


class _NOTIFYICONDATAW(ctypes.Structure):
    _fields_ = [
        ("cbSize", wintypes.DWORD), ("hWnd", wintypes.HWND), ("uID", wintypes.UINT),
        ("uFlags", wintypes.DWORD), ("uCallbackMessage", wintypes.UINT),
        ("hIcon", wintypes.HICON),
        ("szTip", wintypes.WCHAR * 128),
        ("dwState", wintypes.DWORD), ("dwStateMask", wintypes.DWORD),
        ("szInfo", wintypes.WCHAR * 256),
        ("uTimeout", wintypes.UINT),
        ("szInfoTitle", wintypes.WCHAR * 64),
        ("dwInfoFlags", wintypes.DWORD),
        ("guidItem", ctypes.c_ubyte * 16),
        ("hBalloonIcon", wintypes.HICON),
    ]


class _TrayIcon:
    """Иконка в трее в отдельном Win32-потоке; команды GUI — через список."""

    def __init__(self, commands: list, texts_cb):
        self.commands = commands
        self._texts_cb = texts_cb  # () -> (open_text, exit_text) на текущем языке
        self._hwnd = None
        self._wndproc_cb = None
        self._ready = threading.Event()

    @property
    def ok(self) -> bool:
        return bool(self._hwnd)

    def start(self):
        threading.Thread(target=self._thread_main, daemon=True).start()
        self._ready.wait(timeout=3)

    def stop(self):
        if self._hwnd:
            ctypes.windll.user32.PostMessageW(self._hwnd, 0x0010, 0, 0)  # WM_CLOSE

    def _thread_main(self):
        user32 = ctypes.windll.user32
        kernel32 = ctypes.windll.kernel32
        shell32 = ctypes.windll.shell32
        user32.DefWindowProcW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
        user32.DefWindowProcW.restype = ctypes.c_ssize_t
        user32.CreateWindowExW.argtypes = [
            wintypes.DWORD, wintypes.LPCWSTR, wintypes.LPCWSTR, wintypes.DWORD,
            ctypes.c_int, ctypes.c_int, ctypes.c_int, ctypes.c_int,
            wintypes.HWND, wintypes.HMENU, wintypes.HINSTANCE, ctypes.c_void_p,
        ]
        user32.CreateWindowExW.restype = wintypes.HWND

        wndproc_type = ctypes.WINFUNCTYPE(
            ctypes.c_ssize_t, wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM)
        self._wndproc_cb = wndproc_type(self._wndproc)

        class WNDCLASSW(ctypes.Structure):
            _fields_ = [
                ("style", wintypes.UINT), ("lpfnWndProc", wndproc_type),
                ("cbClsExtra", ctypes.c_int), ("cbWndExtra", ctypes.c_int),
                ("hInstance", wintypes.HINSTANCE), ("hIcon", wintypes.HICON),
                ("hCursor", wintypes.HANDLE), ("hbrBackground", wintypes.HBRUSH),
                ("lpszMenuName", wintypes.LPCWSTR), ("lpszClassName", wintypes.LPCWSTR),
            ]

        wc = WNDCLASSW()
        wc.lpfnWndProc = self._wndproc_cb
        wc.hInstance = kernel32.GetModuleHandleW(None)
        wc.lpszClassName = "DashKotlinServerTray"
        user32.RegisterClassW(ctypes.byref(wc))
        hwnd = user32.CreateWindowExW(
            0, "DashKotlinServerTray", "DashKotlinServerTray", 0, 0, 0, 0, 0,
            None, None, wc.hInstance, None)
        if not hwnd:
            self._ready.set()
            return
        self._hwnd = hwnd

        shell32.Shell_NotifyIconW.argtypes = [wintypes.DWORD, ctypes.c_void_p]
        shell32.Shell_NotifyIconW.restype = wintypes.BOOL
        nid = _NOTIFYICONDATAW()
        nid.cbSize = ctypes.sizeof(nid)
        nid.hWnd = hwnd
        nid.uID = 1
        nid.uFlags = 0x1 | 0x2 | 0x4  # NIF_MESSAGE | NIF_ICON | NIF_TIP
        nid.uCallbackMessage = _WM_TRAYICON
        nid.hIcon = self._load_icon()
        nid.szTip = f"DashKotlin Server v{VERSION}"
        shell32.Shell_NotifyIconW(0, ctypes.byref(nid))  # NIM_ADD
        self._ready.set()

        msg = wintypes.MSG()
        while user32.GetMessageW(ctypes.byref(msg), None, 0, 0) > 0:
            user32.TranslateMessage(ctypes.byref(msg))
            user32.DispatchMessageW(ctypes.byref(msg))
        shell32.Shell_NotifyIconW(2, ctypes.byref(nid))  # NIM_DELETE
        self._hwnd = None

    def _load_icon(self):
        user32 = ctypes.windll.user32
        user32.LoadImageW.argtypes = [
            wintypes.HINSTANCE, wintypes.LPCWSTR, wintypes.UINT,
            ctypes.c_int, ctypes.c_int, wintypes.UINT,
        ]
        user32.LoadImageW.restype = wintypes.HICON
        user32.LoadIconW.argtypes = [wintypes.HINSTANCE, ctypes.c_void_p]
        user32.LoadIconW.restype = wintypes.HICON
        for path in (resource_path("icon.ico"), os.path.join(resource_path(".."), "icon.ico")):
            if os.path.isfile(path):
                hicon = user32.LoadImageW(None, path, 1, 0, 0, 0x0010)  # IMAGE_ICON, LR_LOADFROMFILE
                if hicon:
                    return hicon
        return user32.LoadIconW(None, ctypes.c_void_p(32512))  # IDI_APPLICATION

    def _wndproc(self, hwnd, msg, wparam, lparam):
        user32 = ctypes.windll.user32
        try:
            if msg == _WM_TRAYICON:
                mouse = lparam & 0xFFFF
                if mouse in (_WM_LBUTTONUP, _WM_LBUTTONDBLCLK):
                    self.commands.append("restore")
                elif mouse in (_WM_RBUTTONUP, _WM_CONTEXTMENU):
                    self._show_menu(hwnd)
                return 0
            if msg == 0x0010:  # WM_CLOSE
                user32.DestroyWindow(hwnd)
                return 0
            if msg == 0x0002:  # WM_DESTROY
                user32.PostQuitMessage(0)
                return 0
        except Exception:
            pass
        return user32.DefWindowProcW(hwnd, msg, wparam, lparam)

    def _show_menu(self, hwnd):
        user32 = ctypes.windll.user32
        user32.CreatePopupMenu.restype = wintypes.HMENU
        user32.AppendMenuW.argtypes = [wintypes.HMENU, wintypes.UINT, ctypes.c_void_p, wintypes.LPCWSTR]
        user32.TrackPopupMenu.argtypes = [
            wintypes.HMENU, wintypes.UINT, ctypes.c_int, ctypes.c_int,
            ctypes.c_int, wintypes.HWND, ctypes.c_void_p,
        ]
        user32.TrackPopupMenu.restype = wintypes.UINT
        user32.GetCursorPos.argtypes = [ctypes.c_void_p]
        open_text, exit_text = self._texts_cb()
        menu = user32.CreatePopupMenu()
        if not menu:
            return
        user32.AppendMenuW(menu, 0x0000, 1, open_text)  # MF_STRING
        user32.AppendMenuW(menu, 0x0000, 2, exit_text)
        pt = wintypes.POINT()
        user32.GetCursorPos(ctypes.byref(pt))
        user32.SetForegroundWindow(hwnd)
        chosen = user32.TrackPopupMenu(menu, 0x0100 | 0x0002, pt.x, pt.y, 0, hwnd, None)  # TPM_RETURNCMD | TPM_RIGHTBUTTON
        user32.DestroyMenu(menu)
        if chosen == 1:
            self.commands.append("restore")
        elif chosen == 2:
            self.commands.append("exit")


# ─── GUI Application ───────────────────────────────────────────────

class DashKotlinApp(ctk.CTk):
    def __init__(self):
        super().__init__()

        self.title(f"DashKotlin Server v{VERSION}")
        self.geometry("820x640")
        self.minsize(700, 540)

        # Иконка окна: встроена в EXE, при запуске из исходников лежит в корне проекта
        for icon in (resource_path("icon.ico"), os.path.join(resource_path(".."), "icon.ico")):
            if os.path.exists(icon):
                try:
                    self.iconbitmap(icon)
                except Exception:
                    pass
                break

        ctk.set_appearance_mode("dark")
        ctk.set_default_color_theme("blue")

        self.clients: set = set()
        self.authed_clients: set = set()
        self._auth_tasks: dict = {}
        self.server_running = False
        self.loop: asyncio.AbstractEventLoop | None = None
        self.monitor_ok = False
        self.lang = _LANG
        self._log_lines: list[str] = []
        self._tray_commands: list[str] = []
        self._exiting = False
        self._hist: dict[str, list[float]] = {"cpu_temp": [], "gpu_temp": [], "ram_pct": [], "fps": []}
        self._update_checking = False
        self._update_downloading = False
        self._update_available: dict | None = None
        self._update_downloaded_path: str | None = None
        self._update_download_cancel: threading.Event | None = None
        self._update_last_error: str | None = None
        self._update_progress_fraction: float | None = None
        self._update_dialog = None

        self._build_ui()
        self.protocol("WM_DELETE_WINDOW", self._on_close)
        self._tray = _TrayIcon(
            self._tray_commands,
            lambda: (self._t("tray_open"), self._t("tray_exit")),
        )
        self._tray.start()
        self.after(200, self._poll_tray)

        # Init sensors and auto-start server
        self.after(200, self._init_monitor)
        self.after(600, self._start_server)
        self.after(1500, self._check_for_updates_auto)

    def _t(self, key: str) -> str:
        return _strings(self.lang)[key]

    def _build_ui(self):
        self.grid_columnconfigure(0, weight=1)
        self.grid_rowconfigure(2, weight=1)

        # ── Header ──
        header = ctk.CTkFrame(self, fg_color="transparent")
        header.grid(row=0, column=0, sticky="ew", padx=16, pady=(12, 4))
        header.grid_columnconfigure(1, weight=1)

        ctk.CTkLabel(
            header,
            text="DashKotlin Server",
            font=ctk.CTkFont(size=22, weight="bold")
        ).grid(row=0, column=0, sticky="w")

        self.status_label = ctk.CTkLabel(
            header,
            text=self._t("status_stopped"),
            text_color="#F44336",
            font=ctk.CTkFont(size=14, weight="bold")
        )
        self.status_label.grid(row=0, column=1, padx=16, sticky="w")

        self.clients_label = ctk.CTkLabel(
            header,
            text=self._t("clients").format(0),
            font=ctk.CTkFont(size=14)
        )
        self.clients_label.grid(row=0, column=2, sticky="e")

        # ── Controls Bar ──
        ctrl = ctk.CTkFrame(self, fg_color="transparent")
        ctrl.grid(row=1, column=0, sticky="ew", padx=16, pady=6)
        ctrl.grid_columnconfigure(0, weight=1)

        ip_box = ctk.CTkFrame(ctrl)
        ip_box.grid(row=0, column=0, sticky="w")

        ctk.CTkLabel(
            ip_box,
            text=" IP: ",
            font=ctk.CTkFont(size=13)
        ).pack(side="left", padx=(8, 2), pady=6)

        self.ip_entry = ctk.CTkEntry(
            ip_box,
            width=140,
            font=ctk.CTkFont(family="Consolas", size=13, weight="bold")
        )
        self.ip_entry.insert(0, get_local_ip())
        self.ip_entry.configure(state="readonly")
        self.ip_entry.pack(side="left", padx=2, pady=6)

        ctk.CTkLabel(
            ip_box,
            text=f":{PORT}  |  MAC: ",
            font=ctk.CTkFont(family="Consolas", size=12)
        ).pack(side="left", padx=2, pady=6)

        self.mac_entry = ctk.CTkEntry(
            ip_box,
            width=160,
            font=ctk.CTkFont(family="Consolas", size=12)
        )
        self.mac_entry.insert(0, get_mac_address())
        self.mac_entry.configure(state="readonly")
        self.mac_entry.pack(side="left", padx=(0, 8), pady=6)

        # Текущий PIN виден сразу в шапке: он понадобится при вводе на телефоне
        ctk.CTkLabel(
            ip_box,
            text=self._t("pin_header_label"),
            font=ctk.CTkFont(size=13)
        ).pack(side="left", padx=(2, 0), pady=6)

        self.pin_header_lbl = ctk.CTkLabel(
            ip_box,
            text="----",
            font=ctk.CTkFont(family="Consolas", size=15, weight="bold"),
            text_color="#FFCA28",
        )
        self.pin_header_lbl.pack(side="left", padx=(0, 8), pady=6)

        btn_box = ctk.CTkFrame(ctrl, fg_color="transparent")
        btn_box.grid(row=0, column=1, sticky="e")

        self.start_btn = ctk.CTkButton(
            btn_box,
            text=self._t("start"),
            command=self._start_server,
            fg_color="#4CAF50",
            hover_color="#388E3C",
            width=100
        )
        self.start_btn.pack(side="left", padx=4)

        self.stop_btn = ctk.CTkButton(
            btn_box,
            text=self._t("stop"),
            command=self._stop_server,
            fg_color="#F44336",
            hover_color="#D32F2F",
            width=100,
            state="disabled"
        )
        self.stop_btn.pack(side="left", padx=4)

        # ── TabView ──
        self.tabview = ctk.CTkTabview(self)
        self.tabview.grid(row=2, column=0, sticky="nsew", padx=16, pady=(0, 8))

        tab_hw = self.tabview.add(self._t("tab_telemetry"))
        tab_settings = self.tabview.add(self._t("tab_settings"))
        tab_log = self.tabview.add(self._t("tab_log"))
        tab_help = self.tabview.add(self._t("tab_about"))

        # ── Telemetry Tab UI ──
        tab_hw.grid_columnconfigure(0, weight=1)
        tab_hw.grid_rowconfigure(0, weight=1)
        hw_scroll = ctk.CTkScrollableFrame(tab_hw)
        hw_scroll.grid(row=0, column=0, sticky="nsew")
        hw_scroll.grid_columnconfigure(0, weight=1)

        # CPU Card
        cpu_frame = ctk.CTkFrame(hw_scroll)
        cpu_frame.grid(row=0, column=0, sticky="ew", pady=(0, 6))
        cpu_frame.grid_columnconfigure(1, weight=1)

        ctk.CTkLabel(
            cpu_frame, text="CPU", font=ctk.CTkFont(size=14, weight="bold"), text_color="#80CBC4"
        ).grid(row=0, column=0, padx=12, pady=6, sticky="w")

        self.cpu_name_lbl = ctk.CTkLabel(cpu_frame, text="CPU", font=ctk.CTkFont(size=12))
        self.cpu_name_lbl.grid(row=0, column=1, padx=4, sticky="w")

        self.cpu_temp_lbl = ctk.CTkLabel(
            cpu_frame, text="— °C", font=ctk.CTkFont(family="Consolas", size=18, weight="bold")
        )
        self.cpu_temp_lbl.grid(row=0, column=2, padx=12, sticky="e")

        self.cpu_freq_lbl = ctk.CTkLabel(
            cpu_frame, text="— MHz", font=ctk.CTkFont(family="Consolas", size=14)
        )
        self.cpu_freq_lbl.grid(row=0, column=3, padx=12, sticky="e")

        # Средняя загрузка CPU по всем потокам
        ctk.CTkLabel(
            cpu_frame, text=self._t("cpu_load_label"), font=ctk.CTkFont(size=12), text_color="#80CBC4"
        ).grid(row=1, column=0, padx=12, pady=(0, 2), sticky="w")
        self.cpu_load_lbl = ctk.CTkLabel(
            cpu_frame, text="—%", font=ctk.CTkFont(family="Consolas", size=14, weight="bold")
        )
        self.cpu_load_lbl.grid(row=1, column=1, padx=4, pady=(0, 2), sticky="w")

        # График температуры CPU (60 секунд)
        self.cpu_spark = tk.Canvas(cpu_frame, height=36, bg="#161A23", highlightthickness=0, bd=0)
        self.cpu_spark.grid(row=2, column=0, columnspan=4, padx=12, pady=(2, 6), sticky="ew")

        # Детализация по логическим потокам
        self.threads_hdr_lbl = ctk.CTkLabel(
            cpu_frame, text=self._t("threads_label").format(0), font=ctk.CTkFont(size=12, weight="bold")
        )
        self.threads_hdr_lbl.grid(row=3, column=0, columnspan=4, padx=12, pady=(2, 2), sticky="w")
        self.threads_text = ctk.CTkTextbox(
            cpu_frame, height=128, font=ctk.CTkFont(family="Consolas", size=12), state="disabled", wrap="none"
        )
        self.threads_text.grid(row=4, column=0, columnspan=4, padx=12, pady=(0, 8), sticky="ew")

        # RAM Card (Физическая память)
        ram_frame = ctk.CTkFrame(hw_scroll)
        ram_frame.grid(row=1, column=0, sticky="ew", pady=(0, 6))
        ram_frame.grid_columnconfigure(1, weight=1)

        ctk.CTkLabel(
            ram_frame, text=self._t("ram_physical"), font=ctk.CTkFont(size=14, weight="bold"), text_color="#80CBC4"
        ).grid(row=0, column=0, padx=12, pady=6, sticky="w")

        self.ram_lbl = ctk.CTkLabel(ram_frame, text="— / — GB", font=ctk.CTkFont(family="Consolas", size=14))
        self.ram_lbl.grid(row=0, column=1, padx=4, sticky="w")

        self.ram_pct_lbl = ctk.CTkLabel(
            ram_frame, text="—%", font=ctk.CTkFont(family="Consolas", size=18, weight="bold")
        )
        self.ram_pct_lbl.grid(row=0, column=2, padx=12, sticky="e")

        self.ram_bar = ctk.CTkProgressBar(ram_frame, height=8)
        self.ram_bar.grid(row=1, column=0, columnspan=3, padx=12, pady=(0, 8), sticky="ew")
        self.ram_bar.set(0)

        # График загрузки RAM (60 секунд)
        self.ram_spark = tk.Canvas(ram_frame, height=36, bg="#161A23", highlightthickness=0, bd=0)
        self.ram_spark.grid(row=2, column=0, columnspan=3, padx=12, pady=(0, 8), sticky="ew")

        # GPU Card
        gpu_frame = ctk.CTkFrame(hw_scroll)
        gpu_frame.grid(row=2, column=0, sticky="ew", pady=(0, 6))
        gpu_frame.grid_columnconfigure(1, weight=1)

        ctk.CTkLabel(
            gpu_frame, text="GPU", font=ctk.CTkFont(size=14, weight="bold"), text_color="#80CBC4"
        ).grid(row=0, column=0, padx=12, pady=6, sticky="w")

        self.gpu_name_lbl = ctk.CTkLabel(gpu_frame, text="GPU", font=ctk.CTkFont(size=12))
        self.gpu_name_lbl.grid(row=0, column=1, padx=4, sticky="w")

        self.gpu_load_lbl = ctk.CTkLabel(
            gpu_frame, text="—%", font=ctk.CTkFont(family="Consolas", size=18, weight="bold")
        )
        self.gpu_load_lbl.grid(row=0, column=2, padx=12, sticky="e")

        temp_row = ctk.CTkFrame(gpu_frame, fg_color="transparent")
        temp_row.grid(row=1, column=0, columnspan=3, padx=12, sticky="ew")
        self.gpu_temp_lbl = ctk.CTkLabel(temp_row, text="Core: —°C", font=ctk.CTkFont(family="Consolas", size=13))
        self.gpu_temp_lbl.pack(side="left", padx=(0, 16))
        self.gpu_hs_lbl = ctk.CTkLabel(temp_row, text="Hotspot: —°C", font=ctk.CTkFont(family="Consolas", size=13))
        self.gpu_hs_lbl.pack(side="left", padx=(0, 16))
        self.gpu_vt_lbl = ctk.CTkLabel(temp_row, text="VRAM Temp: —°C", font=ctk.CTkFont(family="Consolas", size=13))
        self.gpu_vt_lbl.pack(side="left")

        self.gpu_bar = ctk.CTkProgressBar(gpu_frame, height=8)
        self.gpu_bar.grid(row=2, column=0, columnspan=3, padx=12, pady=4, sticky="ew")
        self.gpu_bar.set(0)

        vram_row = ctk.CTkFrame(gpu_frame, fg_color="transparent")
        vram_row.grid(row=3, column=0, columnspan=3, padx=12, pady=(0, 8), sticky="ew")
        ctk.CTkLabel(vram_row, text=self._t("vram_used_label"), font=ctk.CTkFont(size=12)).pack(side="left")
        self.vram_lbl = ctk.CTkLabel(vram_row, text="— / — MB", font=ctk.CTkFont(family="Consolas", size=13))
        self.vram_lbl.pack(side="left", padx=6)

        # График температуры GPU (60 секунд)
        self.gpu_spark = tk.Canvas(gpu_frame, height=36, bg="#161A23", highlightthickness=0, bd=0)
        self.gpu_spark.grid(row=4, column=0, columnspan=3, padx=12, pady=(0, 8), sticky="ew")

        # Quick local action buttons
        quick_frame = ctk.CTkFrame(hw_scroll, fg_color="transparent")
        quick_frame.grid(row=3, column=0, sticky="ew", pady=(10, 0))
        ctk.CTkLabel(quick_frame, text=self._t("local_control"), font=ctk.CTkFont(size=12, weight="bold")).pack(side="left", padx=4)
        ctk.CTkButton(quick_frame, text=self._t("lock_btn"), width=120, command=lambda: power_action("lock", self.lang)).pack(side="left", padx=4)
        ctk.CTkButton(quick_frame, text=self._t("cancel_shutdown_btn"), width=160, fg_color="#607D8B", hover_color="#455A64",
                      command=lambda: power_action("cancel_shutdown", self.lang)).pack(side="left", padx=4)

        # Game / FPS Card
        game_frame = ctk.CTkFrame(hw_scroll)
        game_frame.grid(row=4, column=0, sticky="ew", pady=(8, 0))
        game_frame.grid_columnconfigure(1, weight=1)
        ctk.CTkLabel(
            game_frame, text=self._t("game_card_title"), font=ctk.CTkFont(size=14, weight="bold"), text_color="#80CBC4"
        ).grid(row=0, column=0, padx=12, pady=6, sticky="w")
        self.game_info_lbl = ctk.CTkLabel(game_frame, text=self._t("game_not_running"), font=ctk.CTkFont(size=13))
        self.game_info_lbl.grid(row=0, column=1, padx=4, sticky="w")
        self.fps_spark = tk.Canvas(game_frame, height=36, bg="#161A23", highlightthickness=0, bd=0)
        self.fps_spark.grid(row=1, column=0, columnspan=2, padx=12, pady=(2, 8), sticky="ew")

        # ── Log Tab ──
        self.log_text = ctk.CTkTextbox(
            tab_log,
            font=ctk.CTkFont(family="Consolas", size=12),
            state="disabled",
            wrap="word"
        )
        self.log_text.pack(fill="both", expand=True)

        # ── Settings Tab ──
        tab_settings.grid_columnconfigure(0, weight=1)
        tab_settings.grid_rowconfigure(0, weight=1)
        set_scroll = ctk.CTkScrollableFrame(tab_settings)
        set_scroll.grid(row=0, column=0, sticky="nsew")
        set_scroll.grid_columnconfigure(1, weight=1)
        set_row = 0

        def _set_title(text: str):
            nonlocal set_row
            ctk.CTkLabel(
                set_scroll, text=text,
                font=ctk.CTkFont(size=16, weight="bold"), text_color="#80CBC4",
            ).grid(row=set_row, column=0, columnspan=3, padx=12, pady=(14, 8), sticky="w")
            set_row += 1

        # Общие: язык и автозапуск (раньше жили в верхней панели)
        _set_title(self._t("settings_general_title"))

        ctk.CTkLabel(
            set_scroll, text=self._t("language_label"), font=ctk.CTkFont(size=13),
        ).grid(row=set_row, column=0, padx=12, pady=6, sticky="w")

        self.lang_btn = ctk.CTkSegmentedButton(
            set_scroll,
            values=["Русский", "English"],
            command=self._on_language_change,
            width=170,
        )
        self.lang_btn.grid(row=set_row, column=1, padx=4, pady=6, sticky="w")
        self.lang_btn.set("Русский" if self.lang == "ru" else "English")
        set_row += 1

        self.autostart_switch = ctk.CTkSwitch(
            set_scroll,
            text=self._t("autostart_label"),
            command=self._on_autostart_toggle,
            onvalue=1, offvalue=0,
            width=70,
        )
        self.autostart_switch.grid(row=set_row, column=0, columnspan=2, padx=12, pady=6, sticky="w")
        if _autostart_is_enabled():
            self.autostart_switch.select()
        set_row += 1

        # Обновления с GitHub
        _set_title(self._t("update_title"))

        ctk.CTkLabel(
            set_scroll, text=self._t("update_frequency_label"), font=ctk.CTkFont(size=13),
        ).grid(row=set_row, column=0, padx=12, pady=6, sticky="w")

        self.update_interval_combo = ctk.CTkComboBox(
            set_scroll,
            values=[label for _code, label in self._update_interval_options()],
            command=self._on_update_interval_change,
            width=190,
            state="readonly",
        )
        self.update_interval_combo.grid(row=set_row, column=1, padx=4, pady=6, sticky="w")
        set_row += 1

        self.update_status_lbl = ctk.CTkLabel(
            set_scroll, text="", font=ctk.CTkFont(size=13), text_color="gray",
        )
        self.update_status_lbl.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(0, 6), sticky="w")
        set_row += 1

        update_btn_row = ctk.CTkFrame(set_scroll, fg_color="transparent")
        update_btn_row.grid(row=set_row, column=0, columnspan=3, padx=12, pady=6, sticky="w")
        set_row += 1

        self.update_check_btn = ctk.CTkButton(
            update_btn_row, text=self._t("update_check_now_btn"), width=150,
            command=lambda: self._start_update_check(manual=True),
        )
        self.update_check_btn.pack(side="left", padx=(0, 6))
        self.update_download_btn = ctk.CTkButton(
            update_btn_row, text=self._t("update_download_btn"), width=190,
            fg_color="#4CAF50", hover_color="#388E3C",
            command=self._start_update_download, state="disabled",
        )
        self.update_download_btn.pack(side="left", padx=6)
        self.update_open_btn = ctk.CTkButton(
            update_btn_row, text=self._t("update_open_github_btn"), width=170,
            fg_color="#607D8B", hover_color="#455A64",
            command=self._open_update_release,
        )
        self.update_open_btn.pack(side="left", padx=6)

        self.update_progress = ctk.CTkProgressBar(set_scroll, width=520)
        self.update_progress.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(2, 6), sticky="ew")
        self.update_progress.set(0)
        self.update_progress.grid_remove()
        set_row += 1

        self.support_btn = ctk.CTkButton(
            set_scroll, text=self._t("support_author"), width=520,
            fg_color="#AD1457", hover_color="#880E4F",
            command=lambda: webbrowser.open("https://ko-fi.com/blvckjxck"),
        )
        self.support_btn.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(4, 10), sticky="w")
        set_row += 1

        # PIN-защита подключения
        _set_title(self._t("pin_title"))

        self.pin_status_lbl = ctk.CTkLabel(
            set_scroll, text="", font=ctk.CTkFont(size=13), text_color="gray",
        )
        self.pin_status_lbl.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(0, 2), sticky="w")
        set_row += 1

        self.pin_big_lbl = ctk.CTkLabel(
            set_scroll, text="----",
            font=ctk.CTkFont(family="Consolas", size=36, weight="bold"),
            text_color="#FFCA28",
        )
        self.pin_big_lbl.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(0, 8), sticky="w")
        set_row += 1

        self.pin_switch = ctk.CTkSwitch(
            set_scroll,
            text=self._t("pin_required_label"),
            command=self._on_pin_toggle,
            onvalue=1, offvalue=0,
            width=70,
        )
        self.pin_switch.grid(row=set_row, column=0, columnspan=3, padx=12, pady=4, sticky="w")
        set_row += 1

        self.pin_warning_lbl = ctk.CTkLabel(
            set_scroll,
            text=self._t("pin_required_warning"),
            font=ctk.CTkFont(size=12),
            text_color="#FF9800",
            justify="left",
            wraplength=640,
        )
        self.pin_warning_lbl.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(0, 6), sticky="w")
        set_row += 1

        pin_row = ctk.CTkFrame(set_scroll, fg_color="transparent")
        pin_row.grid(row=set_row, column=0, columnspan=3, padx=12, pady=6, sticky="w")
        set_row += 1

        ctk.CTkLabel(pin_row, text=self._t("pin_custom_label"), font=ctk.CTkFont(size=13)).pack(side="left", padx=(0, 6))
        self.pin_entry = ctk.CTkEntry(
            pin_row, width=90,
            font=ctk.CTkFont(family="Consolas", size=15, weight="bold"),
            justify="center",
        )
        self.pin_entry.pack(side="left", padx=4)
        self.pin_set_btn = ctk.CTkButton(
            pin_row, text=self._t("pin_set_btn"), width=130, command=self._on_pin_set,
        )
        self.pin_set_btn.pack(side="left", padx=4)
        self.pin_random_btn = ctk.CTkButton(
            pin_row, text=self._t("pin_random_btn"), width=130,
            fg_color="#607D8B", hover_color="#455A64", command=self._on_pin_random,
        )
        self.pin_random_btn.pack(side="left", padx=4)
        self.pin_entry.bind("<Return>", lambda _e: self._on_pin_set())

        # Запомненные устройства
        _set_title(self._t("devices_title"))

        self.devices_box = ctk.CTkFrame(set_scroll, fg_color="transparent")
        self.devices_box.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(0, 6), sticky="ew")
        set_row += 1

        self.devices_forget_all_btn = ctk.CTkButton(
            set_scroll, text=self._t("devices_forget_all_btn"), width=200,
            fg_color="#B71C1C", hover_color="#8E0000", command=self._on_forget_all_devices,
        )
        self.devices_forget_all_btn.grid(row=set_row, column=0, columnspan=3, padx=12, pady=(0, 12), sticky="w")
        set_row += 1

        # ── Help Tab ──
        help_box = ctk.CTkFrame(tab_help, fg_color="transparent")
        help_box.pack(fill="both", expand=True, padx=16, pady=16)

        help_text = self._t("about_text").format(version=VERSION)
        self.about_lbl = ctk.CTkLabel(
            help_box,
            text=help_text,
            justify="left",
            wraplength=680,
            font=ctk.CTkFont(size=13),
        )
        self.about_lbl.pack(anchor="w")

        github_lbl = ctk.CTkLabel(
            help_box,
            text="GitHub: https://github.com/blvckjxck",
            justify="left",
            wraplength=680,
            font=ctk.CTkFont(size=13, underline=True),
            text_color="#4FC3F7",
            cursor="hand2",
        )
        github_lbl.pack(anchor="w", pady=(6, 0))
        github_lbl.bind("<Button-1>", lambda _e: webbrowser.open("https://github.com/blvckjxck"))

        kofi_lbl = ctk.CTkLabel(
            help_box,
            text=self._t("support_author"),
            justify="left",
            wraplength=680,
            font=ctk.CTkFont(size=13, underline=True),
            text_color="#F48FB1",
            cursor="hand2",
        )
        kofi_lbl.pack(anchor="w", pady=(4, 0))
        kofi_lbl.bind("<Button-1>", lambda _e: webbrowser.open("https://ko-fi.com/blvckjxck"))

        self.about_note_lbl = ctk.CTkLabel(
            help_box,
            text=self._t("about_admin_note"),
            justify="left",
            wraplength=680,
            font=ctk.CTkFont(size=12),
            text_color="gray",
        )
        self.about_note_lbl.pack(anchor="w", pady=(10, 0))

        # Длинный текст в CTkLabel сам не переносится: без wraplength строки
        # уезжают за края окна. Подгоняем ширину переноса под размер вкладки.
        # Событие приходит на внутренний canvas фрейма, поэтому не проверяем
        # event.widget, а просто берём его ширину.
        def _wrap_about(event):
            if event.width > 40:
                width = event.width - 8
                self.about_lbl.configure(wraplength=width)
                github_lbl.configure(wraplength=width)
                kofi_lbl.configure(wraplength=width)
                self.about_note_lbl.configure(wraplength=width)

        help_box.bind("<Configure>", _wrap_about)

        # ── Footer ──
        footer = ctk.CTkFrame(self, fg_color="transparent", height=28)
        footer.grid(row=3, column=0, sticky="ew", padx=16, pady=(0, 8))
        admin_text = self._t("admin_ok") if is_admin() else self._t("admin_no")
        admin_color = "#4CAF50" if is_admin() else "#FF9800"
        ctk.CTkLabel(footer, text=admin_text, text_color=admin_color, font=ctk.CTkFont(size=11)).pack(side="left")
        ctk.CTkLabel(footer, text=f"Python {sys.version.split()[0]}", font=ctk.CTkFont(size=11), text_color="gray").pack(side="right")

        self._refresh_pin_ui()
        self._refresh_devices_ui()
        self._refresh_update_ui()

    # ── Logging ──

    def _on_language_change(self, value: str):
        global _LANG
        lang = "ru" if value == "Русский" else "en"
        if lang == self.lang:
            return
        self.lang = lang
        _LANG = lang
        _save_language(lang)
        self._rebuild_ui()

    def _rebuild_ui(self):
        """Перестроить окно на новом языке, сохранив состояние сервера и журнал."""
        was_running = self.server_running
        log_lines = list(self._log_lines)
        for child in self.winfo_children():
            child.destroy()
        self._build_ui()
        if was_running:
            self.start_btn.configure(state="disabled")
            self.stop_btn.configure(state="normal")
            self.status_label.configure(text=self._t("status_running"), text_color="#4CAF50")
        self._update_clients_ui()
        if log_lines:
            self.log_text.configure(state="normal")
            for line in log_lines:
                self.log_text.insert("end", line)
            self.log_text.see("end")
            self.log_text.configure(state="disabled")

    def _log(self, text: str):
        ts = datetime.now().strftime("%H:%M:%S")
        line = f"[{ts}] {text}\n"
        self._log_lines.append(line)
        if len(self._log_lines) > 1000:
            self._log_lines.pop(0)

        def _do():
            self.log_text.configure(state="normal")
            self.log_text.insert("end", line)
            self.log_text.see("end")
            self.log_text.configure(state="disabled")

        if threading.current_thread() is threading.main_thread():
            _do()
        else:
            self.after(0, _do)

    # ── Hardware Init ──

    def _init_monitor(self):
        try:
            init_monitor()
            self.monitor_ok = True
            data = read_telemetry()
            if data:
                cpu_n = data['cpu'].get('name') or "CPU"
                gpu_n = data['gpu'].get('name') or "GPU"
                self._log(f"CPU: {cpu_n}")
                self._log(f"GPU: {gpu_n}")
                self._update_hw_ui(data)
            self._log(self._t("log_mac_wol").format(mac=get_mac_address()))
            self._log(self._t("log_sensors_ok"))
        except Exception as e:
            self.monitor_ok = False
            self._log(self._t("log_sensors_error").format(error=e))

    # ── Server Start/Stop ──

    def _start_server(self):
        if self.server_running:
            return
        self.server_running = True
        self.start_btn.configure(state="disabled")
        self.stop_btn.configure(state="normal")
        self.status_label.configure(text=self._t("status_running"), text_color="#4CAF50")

        ip = get_local_ip()
        self._log(self._t("server_started_log").format(ip=ip, port=PORT))

        t = threading.Thread(target=self._server_thread, daemon=True)
        t.start()

    def _stop_server(self):
        if not self.server_running:
            return
        self.server_running = False
        if self.loop:
            self.loop.call_soon_threadsafe(self.loop.stop)
        self.start_btn.configure(state="normal")
        self.stop_btn.configure(state="disabled")
        self.status_label.configure(text=self._t("status_stopped"), text_color="#F44336")
        self._log(self._t("server_stopped_log"))

    def _server_thread(self):
        self.loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self.loop)
        try:
            self.loop.run_until_complete(self._run_ws())
        except Exception as e:
            self._log(self._t("loop_error_log").format(error=e))
        finally:
            self.loop.close()
            self.loop = None

    async def _run_ws(self):
        async with websockets.serve(self._ws_handler, "0.0.0.0", PORT):
            broadcast_task = asyncio.create_task(self._broadcast_loop())
            try:
                while self.server_running:
                    await asyncio.sleep(0.5)
            finally:
                broadcast_task.cancel()
                for task in self._auth_tasks.values():
                    task.cancel()
                self._auth_tasks.clear()
                for ws in list(self.clients):
                    await ws.close()
                self.clients.clear()
                self.authed_clients.clear()

    async def _send_telemetry(self, ws):
        try:
            initial_data = read_telemetry()
            if initial_data:
                await ws.send(json.dumps({"type": "telemetry", "data": initial_data}))
        except Exception:
            pass

    def _mark_authenticated(self, ws):
        self.authed_clients.add(ws)
        task = self._auth_tasks.pop(ws, None)
        if task:
            task.cancel()
        self.after(0, self._update_clients_ui)

    async def _auth_timeout(self, ws, addr):
        try:
            await asyncio.sleep(_AUTH_TIMEOUT_SEC)
        except asyncio.CancelledError:
            return
        if ws in self.clients and ws not in self.authed_clients:
            self._log(self._t("auth_timeout_log").format(addr=addr, sec=_AUTH_TIMEOUT_SEC))
            try:
                await ws.close(code=4002, reason="PIN timeout")
            except Exception:
                pass

    async def _ws_handler(self, ws):
        remote = ws.remote_address
        addr = f"{remote[0]}:{remote[1]}" if remote else self._t("client_word")
        self.clients.add(ws)

        if _pin_enabled():
            # До авторизации ничего не отдаём: ни телеметрии, ни выполнения команд
            self._log(self._t("auth_pending_log").format(addr=addr))
            try:
                await ws.send(json.dumps({"type": "auth_required"}))
            except Exception:
                pass
            self._auth_tasks[ws] = asyncio.create_task(self._auth_timeout(ws, addr))
        else:
            self.authed_clients.add(ws)
            self._log(self._t("client_connected").format(addr=addr))
            await self._send_telemetry(ws)

        self.after(0, self._update_clients_ui)

        try:
            async for raw in ws:
                await self._handle_client_message(ws, raw, addr)
        except websockets.exceptions.ConnectionClosed:
            pass
        except Exception as e:
            self._log(self._t("conn_error_log").format(addr=addr, error=e))
        finally:
            was_authed = ws in self.authed_clients
            self.clients.discard(ws)
            self.authed_clients.discard(ws)
            task = self._auth_tasks.pop(ws, None)
            if task:
                task.cancel()
            if was_authed:
                self._log(self._t("client_disconnected").format(addr=addr))
            self.after(0, self._update_clients_ui)

    async def _handle_auth(self, ws, msg, addr):
        remote = ws.remote_address
        ip = remote[0] if remote else addr

        if ws in self.authed_clients:
            await ws.send(json.dumps({"type": "auth_result", "success": True}))
            return

        if not _pin_enabled():
            self._mark_authenticated(ws)
            await ws.send(json.dumps({"type": "auth_result", "success": True}))
            await self._send_telemetry(ws)
            return

        token = str(msg.get("token") or "")
        device_id = str(msg.get("deviceId") or "")
        if token:
            if device_id and _check_device_token(device_id, token):
                self._mark_authenticated(ws)
                name = (_trusted_devices.get(device_id) or {}).get("name", device_id)
                self._log(self._t("auth_ok_token_log").format(addr=addr, name=name))
                self.after(0, self._refresh_devices_ui)
                await ws.send(json.dumps({"type": "auth_result", "success": True}))
                await self._send_telemetry(ws)
            else:
                self._log(self._t("auth_bad_token_log").format(addr=addr))
                await ws.send(json.dumps(
                    {"type": "auth_result", "success": False, "reason": "token_invalid"}))
            return

        remaining = _pin_lock_remaining(ip)
        if remaining > 0:
            await ws.send(json.dumps({
                "type": "auth_result", "success": False,
                "reason": "too_many_attempts", "retryAfterSec": int(remaining) + 1,
            }))
            return

        pin = str(msg.get("pin") or "").strip()
        if re.fullmatch(r"\d{4}", pin) and _pin_matches(pin):
            _pin_record_success(ip)
            self._mark_authenticated(ws)
            self._log(self._t("auth_ok_pin_log").format(addr=addr))
            result = {"type": "auth_result", "success": True}
            if msg.get("remember") and device_id:
                result["token"] = _issue_device_token(
                    device_id, str(msg.get("deviceName") or device_id))
                self.after(0, self._refresh_devices_ui)
            await ws.send(json.dumps(result))
            await self._send_telemetry(ws)
        else:
            lock_for = _pin_record_failure(ip)
            self._log(self._t("auth_wrong_log").format(addr=addr))
            if lock_for > 0:
                self._log(self._t("auth_lockout_log").format(addr=addr, sec=int(lock_for)))
                reason = "too_many_attempts"
            else:
                reason = "wrong_pin"
            await ws.send(json.dumps({
                "type": "auth_result", "success": False,
                "reason": reason, "retryAfterSec": int(lock_for),
            }))

    async def _handle_client_message(self, ws, raw: str, addr: str):
        try:
            msg = json.loads(raw)
        except json.JSONDecodeError:
            return

        msg_type = msg.get("type", "")
        lang = msg.get("lang") if msg.get("lang") in STRINGS else self.lang

        if msg_type == "auth":
            await self._handle_auth(ws, msg, addr)
            return

        if ws not in self.authed_clients:
            self._log(self._t("auth_blocked_log").format(addr=addr, type=msg_type or "?"))
            try:
                await ws.send(json.dumps({"type": "auth_required"}))
            except Exception:
                pass
            return

        if msg_type == "exec":
            shell = msg.get("shell", "cmd")
            command = msg.get("command", "")
            self._log(self._t("exec_log").format(shell=shell, addr=addr, cmd=command[:80]))
            loop = asyncio.get_running_loop()
            result = await loop.run_in_executor(None, execute_command, shell, command, 30, lang)
            response = json.dumps({"type": "exec_result", **result})
            await ws.send(response)

        elif msg_type == "power":
            action = msg.get("action", "")
            self._log(self._t("power_log").format(action=action, addr=addr))
            result = power_action(action, lang)
            response = json.dumps({"type": "power_result", **result})
            await ws.send(response)

        elif msg_type == "get_processes":
            loop = asyncio.get_running_loop()
            procs = await loop.run_in_executor(None, get_processes_list)
            response = json.dumps({
                "type": "processes_list",
                "processes": procs,
                "totalCount": len(procs),
                "timestamp": int(time.time() * 1000),
            })
            await ws.send(response)

        elif msg_type == "kill_process":
            pid = msg.get("pid")
            self._log(self._t("kill_log").format(pid=pid, addr=addr))
            loop = asyncio.get_running_loop()
            result = await loop.run_in_executor(None, kill_process_by_pid, pid, lang)
            response = json.dumps({"type": "kill_process_result", **result})
            await ws.send(response)

    async def _broadcast_loop(self):
        # Телеметрия опрашивается всегда, даже без подключённых клиентов:
        # окно сервера показывает те же данные, что и приложение на телефоне.
        # Клиентам рассылаем только если они есть.
        pm_status_logged = ("", None)
        dup_status_logged = ("", None)
        while self.server_running:
            try:
                data = read_telemetry()
                if data:
                    if self.authed_clients:
                        msg = json.dumps({"type": "telemetry", "data": data})
                        dead = []
                        for ws in list(self.authed_clients):
                            try:
                                await ws.send(msg)
                            except Exception:
                                dead.append(ws)
                        for ws in dead:
                            self.authed_clients.discard(ws)

                    self.after(0, lambda d=data: self._update_hw_ui(d))

                    if _pm_status != pm_status_logged:
                        kind, code = _pm_status
                        if kind == "started":
                            self._log(self._t("pm_started_log"))
                        elif kind == "missing":
                            self._log(self._t("pm_missing_log"))
                        elif kind == "failed":
                            self._log(self._t("pm_failed_log").format(code=code))
                        elif kind == "samples":
                            self._log(self._t("pm_samples_log").format(proc=code))
                        elif kind == "nosamples":
                            self._log(self._t("pm_nosamples_log"))
                        if kind:
                            pm_status_logged = _pm_status

                    if _dup_status != dup_status_logged:
                        kind, code = _dup_status
                        if kind == "started":
                            self._log(self._t("dup_started_log"))
                        elif kind == "frames":
                            self._log(self._t("dup_frames_log"))
                        elif kind == "failed":
                            self._log(self._t("dup_failed_log").format(error=code))
                        if kind:
                            dup_status_logged = _dup_status
            except Exception as e:
                self._log(self._t("sensor_poll_error").format(error=e))
            await asyncio.sleep(1)

    # ── GUI Updates ──

    def _update_clients_ui(self):
        # В шапке считаем только авторизованных: ожидающие PIN ещё не клиенты
        self.clients_label.configure(text=self._t("clients").format(len(self.authed_clients)))

    def _push_hist(self, key: str, value):
        if value is None:
            return
        hist = self._hist.setdefault(key, [])
        hist.append(float(value))
        while len(hist) > 60:
            hist.pop(0)

    def _draw_spark(self, canvas, data, color, vmin: float, vmax: float):
        try:
            canvas.delete("all")
            if len(data) < 2:
                return
            w = canvas.winfo_width()
            h = canvas.winfo_height()
            if w < 10:
                w = 300
            if h < 10:
                h = 36
            rng = max(vmax - vmin, 1.0)
            step = w / (len(data) - 1)
            points = []
            for i, v in enumerate(data):
                y = h - 3 - ((v - vmin) / rng) * (h - 6)
                points += [i * step, max(2.0, min(h - 2.0, y))]
            canvas.create_line(*points, fill=color, width=2)
        except Exception:
            pass

    def _set_readonly_text(self, widget, text: str):
        widget.configure(state="normal")
        widget.delete("1.0", "end")
        widget.insert("1.0", text)
        widget.configure(state="disabled")

    def _update_hw_ui(self, d: dict):
        cpu = d.get("cpu", {})
        ram = d.get("ram", {})
        gpu = d.get("gpu", {})
        game = d.get("game", {})

        # CPU
        if cpu.get("name"):
            self.cpu_name_lbl.configure(text=cpu.get("name"))
        t = cpu.get("temperature")
        self.cpu_temp_lbl.configure(
            text=f"{t:.0f} °C" if t is not None else "— °C",
            text_color=_temp_color(t)
        )
        f = cpu.get("frequency")
        if f and f >= 1000:
            self.cpu_freq_lbl.configure(text=f"{f / 1000:.2f} GHz")
        elif f:
            self.cpu_freq_lbl.configure(text=f"{f:.0f} MHz")

        # Потоки CPU: средняя загрузка + детализация по каждому потоку
        cores = cpu.get("cores") or []
        loads = [c.get("load") for c in cores if c.get("load") is not None]
        avg_load = (sum(loads) / len(loads)) if loads else None
        self.cpu_load_lbl.configure(
            text=f"{avg_load:.0f}%" if avg_load is not None else "—%",
            text_color=_load_color(avg_load),
        )
        self.threads_hdr_lbl.configure(text=self._t("threads_label").format(len(cores)))
        lines = []
        for c in cores:
            ct, cf, cl = c.get("temperature"), c.get("frequency"), c.get("load")
            t_s = f"{ct:.0f}°C" if ct is not None else "—"
            f_s = f"{cf:.0f} MHz" if cf is not None else "—"
            l_s = f"{cl:.0f}%" if cl is not None else "—"
            lines.append(f"{c.get('name', '')}:  {t_s:<6} {f_s:<10} {l_s}")
        self._set_readonly_text(self.threads_text, "\n".join(lines))

        self._push_hist("cpu_temp", t)
        self._draw_spark(self.cpu_spark, self._hist["cpu_temp"], _temp_color(t), 20, 100)

        # Physical RAM
        u = ram.get("usedGb")
        total = ram.get("totalGb")
        p = ram.get("usagePercent")
        self.ram_lbl.configure(text=f"{u or 0:.1f} / {total or 0:.1f} GB")
        self.ram_pct_lbl.configure(text=f"{p or 0:.0f}%", text_color=_load_color(p))
        self.ram_bar.set((p or 0) / 100)
        self._push_hist("ram_pct", p)
        self._draw_spark(self.ram_spark, self._hist["ram_pct"], _load_color(p), 0, 100)

        # GPU
        if gpu.get("name"):
            self.gpu_name_lbl.configure(text=gpu.get("name"))
        gl = gpu.get("usagePercent")
        self.gpu_load_lbl.configure(text=f"{gl or 0:.0f}%", text_color=_load_color(gl))
        self.gpu_bar.set((gl or 0) / 100)

        gt = gpu.get("temperature")
        gh = gpu.get("hotspotTemperature")
        gv = gpu.get("vramTemperature")
        self.gpu_temp_lbl.configure(text=f"Core: {gt or 0:.0f}°C", text_color=_temp_color(gt))
        self.gpu_hs_lbl.configure(text=f"Hotspot: {gh or 0:.0f}°C", text_color=_temp_color(gh))
        self.gpu_vt_lbl.configure(text=f"VRAM: {gv or 0:.0f}°C", text_color=_temp_color(gv))

        vu = gpu.get("vramUsedMb")
        vt = gpu.get("vramTotalMb")
        self.vram_lbl.configure(text=f"{vu or 0:.0f} / {vt or 0:.0f} MB")
        self._push_hist("gpu_temp", gt)
        self._draw_spark(self.gpu_spark, self._hist["gpu_temp"], _temp_color(gt), 20, 100)

        # Игра / FPS
        fps = None
        if game.get("active"):
            fps = game.get("fps")
            ft = game.get("frametimeMs")
            l1 = game.get("fps1PercentLow")
            l01 = game.get("fps01PercentLow")
            name = game.get("name") or game.get("process") or "FPS"
            parts = [
                name,
                f"FPS: {fps:.0f}" if fps is not None else "FPS: —",
                f"{ft:.1f} ms" if ft is not None else "— ms",
                f"1% Low: {l1:.0f}" if l1 is not None else "1% Low: —",
                f"0.1% Low: {l01:.0f}" if l01 is not None else "0.1% Low: —",
            ]
            self.game_info_lbl.configure(text="   •   ".join(parts), text_color="#81C784")
        else:
            self.game_info_lbl.configure(text=self._t("game_not_running"), text_color="gray")
        self._push_hist("fps", fps)
        hist = self._hist["fps"]
        self._draw_spark(
            self.fps_spark, hist, "#66BB6A", 0,
            max(60.0, max(hist) * 1.15 if hist else 60.0),
        )

    def _on_close(self):
        # Крестик сворачивает окно в трей, сервер продолжает работу.
        # Полный выход — пункт «Выйти» в меню иконки трея.
        if self._tray.ok:
            self.withdraw()
        else:
            self._exit_app()

    def _restore_from_tray(self):
        self.deiconify()
        self.lift()
        try:
            self.focus_force()
        except Exception:
            pass

    def _poll_tray(self):
        if self._exiting:
            return
        while self._tray_commands:
            cmd = self._tray_commands.pop(0)
            if cmd == "restore":
                self._restore_from_tray()
            elif cmd == "exit":
                self._exit_app()
                return
        self.after(200, self._poll_tray)

    def _exit_app(self):
        if self._exiting:
            return
        self._exiting = True
        self.server_running = False
        _pm_stop()
        _dup_stop()
        try:
            self._tray.stop()
        except Exception:
            pass
        if self.loop:
            self.loop.call_soon_threadsafe(self.loop.stop)
        if _computer:
            try:
                _computer.Close()
            except Exception:
                pass
        self.destroy()

    def _on_autostart_toggle(self):
        enabled = self.autostart_switch.get() == 1
        if _autostart_set(enabled):
            self._log(self._t("autostart_enabled_log" if enabled else "autostart_disabled_log"))
        else:
            # Откатить переключатель к фактическому состоянию реестра
            if _autostart_is_enabled():
                self.autostart_switch.select()
            else:
                self.autostart_switch.deselect()
            self._log(self._t("autostart_failed_log"))

    # ── GitHub Updates ──

    def _update_interval_options(self):
        return [
            (code, self._t(f"update_interval_{code}"))
            for code in UPDATE_INTERVAL_CODES
        ]

    def _on_update_interval_change(self, value: str):
        labels = {label: code for code, label in self._update_interval_options()}
        code = labels.get(value)
        if code is None:
            return
        _CONFIG["update_interval"] = code
        _save_config()
        self._refresh_update_ui()
        self._log(self._t("update_interval_changed_log").format(value=value))
        if _update_is_due():
            self._check_for_updates_auto()

    def _update_status_text(self) -> str:
        if self._update_downloading:
            return self._t("update_downloading_status")
        if self._update_checking:
            return self._t("update_checking_status")
        if self._update_available:
            return self._t("update_available_status").format(
                version=self._update_available.get("version") or ""
            )
        if self._update_last_error:
            return self._t("update_check_failed_status")
        last_checked = _update_last_checked_at()
        if last_checked > 0:
            checked_text = datetime.fromtimestamp(last_checked).strftime("%d.%m.%Y %H:%M")
            return self._t("update_last_checked_status").format(time=checked_text)
        return self._t("update_never_checked_status")

    def _refresh_update_ui(self):
        if not hasattr(self, "update_status_lbl"):
            return
        options = dict(self._update_interval_options())
        current_label = options.get(_update_interval_code())
        if current_label:
            self.update_interval_combo.set(current_label)
        self.update_status_lbl.configure(text=self._update_status_text())

        busy = self._update_checking or self._update_downloading
        self.update_check_btn.configure(state="disabled" if busy else "normal")
        self.update_download_btn.configure(
            text=self._t(
                "update_install_btn" if self._update_downloaded_path
                else "update_download_btn"
            ),
            state="normal" if self._update_available and not busy else "disabled",
        )
        self.update_open_btn.configure(
            state="disabled" if self._update_downloading else "normal"
        )
        if self._update_downloading:
            self.update_progress.set(self._update_progress_fraction or 0)
            self.update_progress.grid()
        else:
            self.update_progress.grid_remove()

    def _check_for_updates_auto(self):
        if _update_is_due():
            self._start_update_check(manual=False)
        else:
            self._refresh_update_ui()

    def _start_update_check(self, manual: bool):
        if self._update_checking or self._update_downloading:
            return
        self._update_checking = True
        self._update_last_error = None
        self._refresh_update_ui()
        if manual:
            self._log(self._t("update_checking_log"))
        threading.Thread(
            target=self._update_check_worker, args=(manual,), daemon=True
        ).start()

    def _update_check_worker(self, manual: bool):
        try:
            release = _fetch_latest_server_release()
        except Exception as e:
            self.after(0, lambda err=str(e): self._update_check_failed(err))
            return
        self.after(0, lambda rel=release, man=manual: self._update_check_succeeded(rel, man))

    def _update_check_succeeded(self, release: dict, manual: bool):
        self._update_checking = False
        self._update_last_error = None
        _CONFIG["update_last_checked_at"] = int(time.time())
        _save_config()

        if _version_is_newer(str(release.get("version") or ""), VERSION):
            self._update_available = release
            self._log(
                self._t("update_available_log").format(
                    version=release.get("version") or ""
                )
            )
            self._refresh_update_ui()
            self._show_update_dialog()
        else:
            self._update_available = None
            self._update_downloaded_path = None
            if manual:
                self._log(self._t("update_up_to_date_log").format(version=VERSION))
            self._refresh_update_ui()

    def _update_check_failed(self, error: str):
        self._update_checking = False
        self._update_last_error = error
        self._refresh_update_ui()
        self._log(self._t("update_check_failed_log").format(error=error))

    def _open_update_release(self):
        url = GITHUB_RELEASES_PAGE_URL
        if self._update_available:
            url = str(self._update_available.get("html_url") or url)
        webbrowser.open(url)

    def _downloaded_update_matches(self, release: dict, path: str | None) -> bool:
        if not path or not os.path.isfile(path):
            return False
        expected_size = int(release.get("size") or 0)
        if expected_size > 0 and os.path.getsize(path) != expected_size:
            return False
        expected_hash = str(release.get("sha256") or "")
        if expected_hash:
            try:
                return _file_sha256(path).lower() == expected_hash.lower()
            except Exception:
                return False
        return True

    def _start_update_download(self):
        release = self._update_available
        if not release or self._update_checking or self._update_downloading:
            return
        if self._downloaded_update_matches(release, self._update_downloaded_path):
            self._launch_update_installer(self._update_downloaded_path or "")
            return

        asset_name = re.sub(
            r"[^A-Za-z0-9._-]", "_",
            str(release.get("asset_name") or "DashKotlinServer.msi").replace("\\", "/").split("/")[-1],
        )
        destination = os.path.join(_updates_dir(), asset_name)
        cancel_event = threading.Event()
        self._update_download_cancel = cancel_event
        self._update_downloading = True
        self._update_progress_fraction = 0.0
        self._close_update_dialog()
        self._refresh_update_ui()
        self._show_update_progress_dialog()
        self._log(
            self._t("update_download_started_log").format(
                version=release.get("version") or ""
            )
        )
        threading.Thread(
            target=self._update_download_worker,
            args=(release, destination, cancel_event),
            daemon=True,
        ).start()

    def _update_download_worker(
        self, release: dict, destination: str, cancel_event: threading.Event
    ):
        def progress(fraction):
            try:
                self.after(0, lambda f=fraction: self._set_update_download_progress(f))
            except Exception:
                pass

        try:
            if not self._downloaded_update_matches(release, destination):
                if os.path.exists(destination):
                    os.remove(destination)
                _download_update_file(
                    str(release.get("download_url") or ""),
                    destination,
                    cancel_event,
                    progress,
                )
                expected_size = int(release.get("size") or 0)
                if expected_size > 0 and os.path.getsize(destination) != expected_size:
                    raise RuntimeError("Downloaded MSI has unexpected size")
                expected_hash = str(release.get("sha256") or "")
                if expected_hash and _file_sha256(destination).lower() != expected_hash.lower():
                    raise RuntimeError("Downloaded MSI checksum mismatch")
            self.after(
                0,
                lambda rel=release, path=destination: self._update_download_succeeded(rel, path),
            )
        except InterruptedError:
            try:
                if os.path.exists(destination):
                    os.remove(destination)
            except Exception:
                pass
            self.after(0, self._update_download_cancelled)
        except Exception as e:
            try:
                if os.path.exists(destination):
                    os.remove(destination)
            except Exception:
                pass
            self.after(0, lambda err=str(e): self._update_download_failed(err))

    def _set_update_download_progress(self, fraction):
        self._update_progress_fraction = fraction
        if hasattr(self, "update_progress"):
            self.update_progress.set(fraction or 0)
        label = getattr(self, "_update_progress_lbl", None)
        if label is not None:
            try:
                if label.winfo_exists():
                    text = (
                        f"{int((fraction or 0) * 100)}%"
                        if fraction is not None
                        else self._t("update_downloading_status")
                    )
                    label.configure(text=text)
            except Exception:
                pass
        dialog_progress = getattr(self, "_update_progress_bar", None)
        if dialog_progress is not None:
            try:
                if dialog_progress.winfo_exists():
                    dialog_progress.set(fraction or 0)
            except Exception:
                pass

    def _update_download_succeeded(self, release: dict, path: str):
        self._update_downloading = False
        self._update_download_cancel = None
        self._update_progress_fraction = 1.0
        self._update_downloaded_path = path
        self._close_update_dialog()
        self._refresh_update_ui()
        self._log(
            self._t("update_download_ready_log").format(
                version=release.get("version") or ""
            )
        )
        self._launch_update_installer(path)

    def _update_download_cancelled(self):
        self._update_downloading = False
        self._update_download_cancel = None
        self._update_progress_fraction = None
        self._close_update_dialog()
        self._refresh_update_ui()

    def _update_download_failed(self, error: str):
        self._update_downloading = False
        self._update_download_cancel = None
        self._update_progress_fraction = None
        self._update_last_error = error
        self._close_update_dialog()
        self._refresh_update_ui()
        self._log(self._t("update_download_failed_log").format(error=error))

    def _cancel_update_download(self):
        if self._update_download_cancel is not None:
            self._update_download_cancel.set()

    def _launch_update_installer(self, path: str):
        if not path or not os.path.isfile(path):
            return
        self._close_update_dialog()
        try:
            subprocess.Popen(
                ["msiexec.exe", "/i", path],
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
            )
        except Exception:
            try:
                os.startfile(path)  # noqa: S606 - локальный скачанный MSI из GitHub-релиза
            except Exception as e:
                self._log(self._t("update_installer_failed_log").format(error=e))
                self._refresh_update_ui()
                return
        self._log(self._t("update_installer_launched_log"))

    def _close_update_dialog(self):
        dialog = self._update_dialog
        self._update_dialog = None
        self._update_progress_lbl = None
        self._update_progress_bar = None
        if dialog is not None:
            try:
                if dialog.winfo_exists():
                    dialog.destroy()
            except Exception:
                pass

    def _show_update_dialog(self):
        release = self._update_available
        if not release:
            return
        if self._update_dialog is not None:
            try:
                if self._update_dialog.winfo_exists():
                    self._update_dialog.lift()
                    self._update_dialog.focus_force()
                    return
            except Exception:
                pass

        dialog = ctk.CTkToplevel(self)
        self._update_dialog = dialog
        self._update_progress_lbl = None
        self._update_progress_bar = None
        dialog.title(
            self._t("update_dialog_title").format(version=release.get("version") or "")
        )
        dialog.geometry("560x430")
        dialog.minsize(460, 340)
        dialog.transient(self)
        try:
            dialog.attributes("-topmost", True)
        except Exception:
            pass

        ctk.CTkLabel(
            dialog,
            text=self._t("update_dialog_text").format(
                current=VERSION,
                version=release.get("version") or "",
            ),
            font=ctk.CTkFont(size=13),
            justify="left",
            wraplength=520,
        ).pack(fill="x", padx=16, pady=(16, 10))

        ctk.CTkLabel(
            dialog, text=self._t("update_release_notes_title"),
            font=ctk.CTkFont(size=13, weight="bold"),
        ).pack(anchor="w", padx=16, pady=(0, 4))

        notes = ctk.CTkTextbox(dialog, height=170, wrap="word")
        notes.pack(fill="both", expand=True, padx=16, pady=(0, 12))
        notes.insert(
            "1.0",
            str(release.get("body") or self._t("update_no_release_notes"))[:8000],
        )
        notes.configure(state="disabled")

        buttons = ctk.CTkFrame(dialog, fg_color="transparent")
        buttons.pack(fill="x", padx=16, pady=(0, 16))
        ctk.CTkButton(
            buttons, text=self._t("update_download_btn"), width=190,
            fg_color="#4CAF50", hover_color="#388E3C",
            command=self._start_update_download,
        ).pack(side="left", padx=(0, 8))
        ctk.CTkButton(
            buttons, text=self._t("update_open_github_btn"), width=170,
            fg_color="#607D8B", hover_color="#455A64",
            command=self._open_update_release,
        ).pack(side="left", padx=8)
        ctk.CTkButton(
            buttons, text=self._t("update_later_btn"), width=100,
            fg_color="transparent", text_color="#B0BEC5",
            command=self._close_update_dialog,
        ).pack(side="right")
        dialog.lift()
        try:
            dialog.focus_force()
        except Exception:
            pass

    def _show_update_progress_dialog(self):
        if self._update_dialog is not None:
            try:
                if self._update_dialog.winfo_exists():
                    return
            except Exception:
                pass

        dialog = ctk.CTkToplevel(self)
        self._update_dialog = dialog
        dialog.title(self._t("update_downloading_status"))
        dialog.geometry("460x170")
        dialog.minsize(380, 140)
        dialog.transient(self)
        try:
            dialog.attributes("-topmost", True)
        except Exception:
            pass
        dialog.protocol("WM_DELETE_WINDOW", self._cancel_update_download)

        self._update_progress_lbl = ctk.CTkLabel(
            dialog, text=self._t("update_downloading_status"),
            font=ctk.CTkFont(size=13),
        )
        self._update_progress_lbl.pack(anchor="w", padx=16, pady=(16, 8))
        self._update_progress_bar = ctk.CTkProgressBar(dialog, width=420)
        self._update_progress_bar.pack(fill="x", padx=16, pady=(0, 14))
        self._update_progress_bar.set(self._update_progress_fraction or 0)
        ctk.CTkButton(
            dialog, text=self._t("update_cancel_btn"), width=110,
            fg_color="#607D8B", hover_color="#455A64",
            command=self._cancel_update_download,
        ).pack(anchor="e", padx=16, pady=(0, 16))
        dialog.lift()

    # ── PIN Settings ──

    def _refresh_pin_ui(self):
        enabled = _pin_enabled()
        custom = _pin_is_custom()
        if not enabled:
            shown, status = "----", self._t("pin_status_off")
            header = "—"
        elif custom:
            shown, status = "••••", self._t("pin_status_custom")
            header = "••••"
        else:
            shown, status = _pin_random, self._t("pin_status_random")
            header = _pin_random
        self.pin_header_lbl.configure(text=header)
        self.pin_big_lbl.configure(text=shown)
        self.pin_status_lbl.configure(text=status)
        if enabled:
            self.pin_switch.select()
            self.pin_warning_lbl.grid_remove()
            self.pin_entry.configure(state="normal")
            self.pin_set_btn.configure(state="normal")
            self.pin_random_btn.configure(state="normal")
        else:
            self.pin_switch.deselect()
            self.pin_warning_lbl.grid()
            self.pin_entry.configure(state="disabled")
            self.pin_set_btn.configure(state="disabled")
            self.pin_random_btn.configure(state="disabled")

    def _refresh_devices_ui(self):
        for child in self.devices_box.winfo_children():
            child.destroy()
        if not _trusted_devices:
            ctk.CTkLabel(
                self.devices_box, text=self._t("devices_empty"),
                font=ctk.CTkFont(size=12), text_color="gray",
            ).pack(anchor="w", pady=2)
            self.devices_forget_all_btn.configure(state="disabled")
            return
        self.devices_forget_all_btn.configure(state="normal")
        ordered = sorted(
            _trusted_devices.items(),
            key=lambda kv: kv[1].get("lastSeenAt", 0), reverse=True,
        )
        for device_id, dev in ordered:
            row = ctk.CTkFrame(self.devices_box, fg_color="transparent")
            row.pack(fill="x", pady=2)
            last_seen = dev.get("lastSeenAt") or 0
            seen_text = (
                datetime.fromtimestamp(last_seen / 1000).strftime("%d.%m.%Y %H:%M")
                if last_seen else ""
            )
            label = dev.get("name") or device_id
            if seen_text:
                label = f"{label}  ({seen_text})"
            ctk.CTkLabel(row, text=label, font=ctk.CTkFont(size=13)).pack(side="left", padx=(0, 8))
            ctk.CTkButton(
                row, text=self._t("device_forget_btn"), width=90,
                fg_color="#607D8B", hover_color="#455A64",
                command=lambda did=device_id: self._on_forget_device(did),
            ).pack(side="left")

    def _on_pin_toggle(self):
        global _pin_random
        enabled = self.pin_switch.get() == 1
        _CONFIG["pin_enabled"] = enabled
        _save_config()
        if enabled:
            if _pin_is_custom():
                pass  # действует сохранённый свой PIN
            else:
                _pin_random = _generate_random_pin()
            self._log(self._t("pin_on_log"))
        else:
            self._log(self._t("pin_off_log"))
            # Ожидающие сокеты сразу получают доступ (защита выключена)
            for ws in list(self.clients):
                self.authed_clients.add(ws)
                task = self._auth_tasks.pop(ws, None)
                if task:
                    task.cancel()
            self.after(0, self._update_clients_ui)
        self._refresh_pin_ui()

    def _on_pin_set(self):
        pin = self.pin_entry.get().strip()
        if not re.fullmatch(r"\d{4}", pin):
            self._log(self._t("pin_set_invalid_log"))
            return
        _set_custom_pin(pin)
        self.pin_entry.delete(0, "end")
        self._log(self._t("pin_set_ok_log"))
        self._refresh_pin_ui()

    def _on_pin_random(self):
        global _pin_random
        _pin_random = _generate_random_pin()
        _clear_custom_pin()
        self._log(self._t("pin_random_log"))
        self._refresh_pin_ui()

    def _on_forget_device(self, device_id: str):
        dev = _trusted_devices.get(device_id) or {}
        name = dev.get("name") or device_id
        _forget_device(device_id)
        self._log(self._t("device_forgot_log").format(name=name))
        self._refresh_devices_ui()

    def _on_forget_all_devices(self):
        with _devices_lock:
            _trusted_devices.clear()
            _save_trusted_devices()
        self._log(self._t("devices_forgot_all_log"))
        self._refresh_devices_ui()


def _temp_color(val):
    if val is None:
        return "gray"
    if val < 50:
        return "#4FC3F7"
    if val < 65:
        return "#66BB6A"
    if val < 80:
        return "#FFCA28"
    return "#EF5350"


def _load_color(val):
    if val is None:
        return "gray"
    if val < 60:
        return "#66BB6A"
    if val < 85:
        return "#FFCA28"
    return "#EF5350"


# ─── Entry Point ────────────────────────────────────────────────────

if __name__ == "__main__":
    if "--fps-helper" in sys.argv:
        _fps_helper_main()
        sys.exit(0)

    if not is_admin():
        try:
            ctypes.windll.shell32.ShellExecuteW(
                None, "runas", sys.executable, " ".join(f'"{arg}"' for arg in sys.argv), None, 1
            )
            sys.exit(0)
        except Exception:
            pass

    app = DashKotlinApp()
    app.mainloop()
