# DashKotlin Server v2.0

Сервер мониторинга ПК и удаленного управления для связки с Android-приложением.

## Возможности
- **Сенсоры ПК**: AMD Ryzen 5800X (Tctl/Tdie, частота), Zotac RTX 3080 10GB (GPU Core, Hotspot, VRAM Temp, GPU Load, VRAM), RAM (GB и %).
- **Графический интерфейс**: Написан на CustomTkinter (темная тема, статус, IP, лог подключений).
- **Удаленный Терминал**: Выполнение CMD и PowerShell команд прямо с телефона.
- **Управление питанием**: Блокировка Windows, перезагрузка, выключение и отмена таймера.
- **Автономный EXE**: Собран в `dist\DashKotlinServer.exe` с автозапросом прав Администратора.

## Установка и запуск

### Вариант 1: Запуск готового EXE
Просто запустите созданный ярлык **«DashKotlin Server»** на Рабочем столе (или файл `dist\DashKotlinServer.exe`).

### Вариант 2: Полная автоустановка
Запустите `installer.bat` от имени Администратора. Он автоматически:
1. Проверит Python 3.12+
2. Установит все pip-библиотеки (`customtkinter`, `websockets`, `pythonnet`, `pyinstaller`)
3. Скачает и распакует `LibreHardwareMonitorLib.dll` и `HidSharp.dll` в `lib\`
4. Добавит правило в Брандмауэр Windows для порта 5069
5. Соберет `DashKotlinServer.exe` и создаст ярлык на Рабочем столе.
