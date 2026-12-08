# DashKotlin

<p align="center">
  <strong>Мониторинг ПК в реальном времени с Android-устройства</strong>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Android-Kotlin-3DDC84?style=for-the-badge&logo=android" alt="Android Kotlin"/>
  <img src="https://img.shields.io/badge/Python-3.12+-3776AB?style=for-the-badge&logo=python" alt="Python 3.12"/>
  <img src="https://img.shields.io/badge/Windows-Server-0078D6?style=for-the-badge&logo=windows" alt="Windows Server"/>
  <img src="https://img.shields.io/badge/Protocol-WebSocket-00B2FF?style=for-the-badge" alt="WebSocket Protocol"/>
</p>

DashKotlin — это система мониторинга и удалённого управления ПК, состоящая из **сервера для Windows** и **Android-приложения**. Приложение подключается к серверу через WebSocket и отображает телеметрию системы в реальном времени: температуру CPU/GPU, частоту, загрузку, VRAM, FPS из Steam, а также позволяет выполнять удалённые команды и управлять питанием.

---

## Содержание

- [Возможности](#-возможности)
- [Архитектура](#-архитектура)
- [Быстрый старт](#-быстрый-старт)
  - [1. Установка сервера (Windows)](#1-установка-сервера-windows)
  - [2. Сборка Android-приложения](#2-сборка-android-приложения)
- [Использование](#-использование)
- [Протокол WebSocket](#-протокол-websocket)
- [Структура проекта](#-структура-проекта)
- [Технологии](#-технологии)
- [Требования](#-требования)
- [Сборка из исходников](#-сборка-из-исходников)

---

## 🚀 Возможности

### Сервер (Windows)

| Возможность | Описание |
|---|---|
| **Телеметрия CPU** | Температура (Tctl/Tdie), частота, загрузка каждого ядра |
| **Телеметрия GPU** | Температура ядра, горячей точки, VRAM; загрузка; VRAM (используется/всего) |
| **Телеметрия RAM** | Использованная и общая память в ГБ, процент использования |
| **Steam FPS** | FPS, frametime, FPS 1% и 0.1% low для активных игр |
| **Удалённый терминал** | Выполнение CMD / PowerShell команд с телефона |
| **Диспетчер задач** | Получение списка активных процессов (CPU%, RAM, окна) и завершение задач |
| **Управление питанием** | Блокировка экрана, перезагрузка, выключение, отмена таймера выключения |
| **Wake-on-LAN** | Пробуждение ПК по сети |
| **Авто-запуск** | Ярлык на Рабочем столе, запуск от имени Администратора |

### Android-приложение

| Возможность | Описание |
|---|---|
| **Мульти-ПК** | Подключение к нескольким ПК с переключением в один тап |
| **Дашборд в реальном времени** | Карточки CPU/GPU/RAM с обновлением каждую секунду |
| **Настольный режим (Desk Mode)** | Горизонтальный полноэкранный HUD с 4 макетами (классический, игровой, часы, монитор + процессы) |
| **Редактирование вкладок** | Изменение порядка, видимости, названий и иконок вкладок нижней панели |
| **Диспетчер задач** | Поиск, фильтрация, сортировка процессов и завершение задач с подтверждением |
| **Графики (Sparkline)** | 60-секундные графики температуры, частоты и загрузки |
| **Тёмная тема** | Material 3 с кастомной цветовой палитрой |
| **Удалённый терминал** | Интерфейс для выполнения команд на ПК |
| **Управление питанием** | Кнопки блокировки, перезагрузки, выключения |
| **Wake-on-LAN** | Отправка WoL-пакета для пробуждения ПК |

---

## 🏗️ Архитектура

```
┌──────────────────────┐         WebSocket          ┌──────────────────────┐
│   Windows Server     │ ◄──────────────────────►   │  Android App        │
│   (Python 3.12)      │   Порт 5069 (TCP)         │  (Kotlin, Compose)  │
│                      │                             │                      │
│  LibreHardwareMonitor│                             │  DataStore          │
│  + Win32 API         │                             │  + OkHttp WS Client │
│  + pythonnet         │                             │                      │
│                      │                             │  StateFlow + MVVM   │
│  • CPU/GPU/RAM       │                             │  • Dashboard        │
│  • Steam FPS         │                             │  • Sparklines       │
│  • Terminal (CMD/PS) │                             │  • Remote exec      │
│  • Power management  │                             │  • Wake-on-LAN      │
└──────────────────────┘                             └──────────────────────┘
```

---

## 🏃 Быстрый старт

### 1. Установка сервера (Windows)

#### Вариант А: Готовый установщик MSI (рекомендуется)

Скачайте из раздела **Releases** репозитория файл **`DashKotlinServer-<версия>-x64.msi`** и запустите его двойным щелчком.

Установщик автоматически:
1. Скопирует сервер в `C:\Program Files\DashKotlin Server`
2. Создаст ярлыки в меню «Пуск» и на Рабочем столе
3. Откроет порт `5069/TCP` в **Брандмауэре Windows**
4. При обновлении корректно удалит предыдущую версию

**Python и зависимости не нужны** — только права Администратора (UAC).
Удаление: «Параметры → Приложения → DashKotlin Server».

> Установщик не подписан сертификатом, поэтому Windows может показать предупреждение «Неизвестный издатель» — это нормально, нажмите «Да».

#### Вариант Б: Автоматическая установка из исходников

Запустите `installer.bat` **от имени Администратора**:

```powershell
.\installer.bat
```

Скрипт автоматически:
1. Проверит наличие **Python 3.12+** (если нет — предложит установить)
2. Установит все pip-зависимости
3. Скачает `LibreHardwareMonitorLib.dll` и `HidSharp.dll` с GitHub
4. Добавит правило в **Брандмауэр Windows** для порта `5069/TCP`
5. Соберёт `DashKotlinServer.exe` через PyInstaller
6. Создаст ярлык **«DashKotlin Server»** на Рабочем столе

#### Вариант В: Ручной запуск из исходников

```powershell
# 1. Установите Python 3.12+ с https://www.python.org/downloads/
#    Обязательно отметьте "Add python.exe to PATH"

# 2. Установите зависимости
cd server
pip install -r requirements.txt

# 3. Скачайте LibreHardwareMonitor
#    https://github.com/LibreHardwareMonitor/LibreHardwareMonitor/releases/download/v0.9.4/LibreHardwareMonitor-net472.zip
#    Распакуйте LibreHardwareMonitorLib.dll и HidSharp.dll в папку lib\

# 4. Добавьте правило брандмауэра
netsh advfirewall firewall add rule name="DashKotlin Server" dir=in action=allow protocol=TCP localport=5069

# 5. Запустите сервер
python server.py
```

### 2. Сборка Android-приложения

Готовый APK также публикуется в разделе Releases под именем `DashKotlin-<версия>.apk` — его можно сразу установить на телефон.

Если хотите собрать приложение самостоятельно:

```powershell
# Сборка Debug APK
& "$env:USERPROFILE\.gradle\wrapper\dists\gradle-8.7-bin\bhs2wmbdwecv87pi65oeuq5iu\gradle-8.7\bin\gradle.bat" -p android assembleDebug

# Или через Gradle wrapper (если настроен)
# ./gradlew assembleDebug
```

Собранный APK будет доступен по пути:
```
android/app/build/outputs/apk/debug/app-debug.apk
```

---

## 📱 Использование

### Настройка

1. **Запустите сервер** на ПК, который хотите мониторить
2. **Убедитесь**, что Android-устройство и ПК находятся в **одной локальной сети**
3. **Откройте Android-приложение**
4. **Добавьте профиль ПК** в настройках приложения:
   - `IP-адрес` сервера (например, `192.168.1.100`)
   - `MAC-адрес` сетевого адаптера ПК (для Wake-on-LAN)
   - `Порт` сервера (по умолчанию `5069`)
5. **Выберите ПК** в списке и нажмите для подключения

### Умная обработка адресов

Приложение автоматически нормализует введённый адрес:
- Удаляет префиксы `http://`, `https://`, `ws://`, `wss://`
- Убирает концевые слеши и пробелы
- Если порт не указан, автоматически подставляется `:5069`

> Пример: `http://192.168.1.100:5069/` → `192.168.1.100:5069`

---

## 📡 Протокол WebSocket

### Порт: `5069` (TCP)

### Сервер → Клиент

#### Телеметрия
```json
{
  "type": "telemetry",
  "data": {
    "timestamp": 1700000000000,
    "macAddress": "AA:BB:CC:DD:EE:FF",
    "cpu": {
      "name": "Desktop CPU",
      "temperature": 54.2,
      "frequency": 4200.0,
      "cores": [
        { "id": 0, "name": "Ядро 0", "frequency": 4200.0, "temperature": 52.0, "load": 25.0 }
      ]
    },
    "ram": {
      "usedGb": 12.4,
      "totalGb": 31.9,
      "usagePercent": 38.8
    },
    "gpu": {
      "name": "Desktop GPU",
      "temperature": 58.0,
      "hotspotTemperature": 65.0,
      "vramTemperature": 68.0,
      "usagePercent": 42.0,
      "vramUsedMb": 4120.0,
      "vramTotalMb": 10240.0
    },
    "game": {
      "active": true,
      "name": "Counter-Strike 2",
      "process": "cs2.exe",
      "fps": 164.5,
      "frametimeMs": 6.1,
      "fps1PercentLow": 118.0,
      "fps01PercentLow": 94.0,
      "fpsHistory": [162.0, 164.5],
      "frametimeHistory": [6.2, 6.1]
    }
  }
}
```

#### Результат команды
```json
{
  "type": "exec_result",
  "output": "IPv4 Address . . . : 192.168.1.100",
  "error": "",
  "exitCode": 0
}
```

#### Результат действия питания
```json
{
  "type": "power_result",
  "action": "lock",
  "success": true,
  "message": "Экран заблокирован"
}
```

### Клиент → Сервер

#### Выполнение команды
```json
{
  "type": "exec",
  "shell": "powershell",
  "command": "ipconfig"
}
```

#### Действие питания
```json
{
  "type": "power",
  "action": "lock"
}
```

> **Доступные действия:** `lock` | `restart` | `shutdown` | `cancel_shutdown`

---

## 📁 Структура проекта

```
DashKotlin/
├── README.md                          # Этот файл
├── installer.bat                      # Корневой запуск установщика сервера
├── make_release.bat                   # Сборка файлов релиза (MSI + APK)
├── make_release.ps1                   # Логика сборки релиза
│
├── android/                           # Android-приложение
│   ├── app/
│   │   ├── build.gradle.kts           # Зависимости и настройки сборки
│   │   └── src/main/
│   │       ├── AndroidManifest.xml    # Манифест (INTERNET, ACCESS_NETWORK_STATE)
│   │       └── java/com/dashkotlin/
│   │           ├── MainActivity.kt    # Входная точка (Compose)
│   │           ├── data/
│   │           │   ├── PcProfile.kt       # Модель профиля ПК
│   │           │   ├── PcRepository.kt    # DataStore Preferences
│   │           │   ├── TelemetryData.kt   # Модели пакетов JSON
│   │           │   └── WebSocketClient.kt # OkHttp WS клиент
│   │           ├── ui/
│   │           │   ├── components/
│   │           │   │   └── MetricCard.kt  # Карточки + Sparkline
│   │           │   ├── screens/
│   │           │   │   └── DashboardScreen.kt # Основной экран
│   │           │   └── theme/
│   │           │       ├── Color.kt       # Цветовая палитра
│   │           │       ├── Theme.kt       # Material 3 тема
│   │           │       └── Type.kt        # Типографика
│   │           └── viewmodel/
│   │               └── TelemetryViewModel.kt # Состояние + WoL
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── gradle/libs.versions.toml      # Версии зависимостей
│
└── server/                            # Сервер для Windows
    ├── server.py                      # Основной код (GUI + WS)
    ├── requirements.txt               # Python-зависимости
    ├── installer.bat                  # Автоматическая установка
    ├── build_exe.bat                  # Сборка EXE
    ├── build_msi.bat                  # Сборка MSI-установщика
    ├── build_msi.ps1                  # Логика сборки MSI
    ├── installer/
    │   └── DashKotlinServer.wxs      # Исходник MSI (WiX)
    ├── setup.bat                      # Быстрый старт
    ├── DashKotlinServer.spec          # Конфиг PyInstaller
    ├── lib/                           # LibreHardwareMonitorLib.dll, HidSharp.dll
    └── dist/
        ├── DashKotlinServer.exe       # Готовый автономный EXE
        └── DashKotlinServer-2.0.0-x64.msi  # Готовый установщик
```

---

## 🛠️ Технологии

| Компонент | Технологии |
|---|---|
| **Сервер** | Python 3.12, CustomTkinter, websockets, pythonnet, LibreHardwareMonitorLib |
| **Android** | Kotlin 2.0, Jetpack Compose, Material 3, OkHttp, Gson, DataStore, Coroutines/Flow |
| **Протокол** | WebSocket (JSON), UDP (Wake-on-LAN) |
| **Сборка** | PyInstaller, Gradle 8.7, AGP 8.5 |

---

## ⚙️ Требования

### Сервер (Windows)
- **ОС:** Windows 10/11 (64-bit)
- **Установка:** готовый `DashKotlinServer-<версия>-x64.msi` из Releases (Python не требуется)
- **Права:** Администратор (для доступа к сенсорам CPU через MSR-регистры)
- **Для сборки из исходников:** Python 3.12+, библиотеки `customtkinter`, `websockets`, `pythonnet`, `pyinstaller`, `pillow`, DLL `LibreHardwareMonitorLib.dll`, `HidSharp.dll`

### Android-приложение
- **Минимальный Android:** 8.0 (API 26)
- **Целевой Android:** 14 (API 34)
- **IDE:** Android Studio (рекомендуется)
- **Сеть:** Локальная сеть с сервером

---

## 🔧 Сборка из исходников

### Сервер

```powershell
# Установка зависимостей
cd server
pip install -r requirements.txt

# Запуск из исходников
python server.py

# Сборка автономного EXE
pyinstaller --noconsole --onefile --uac-admin `
    --name "DashKotlinServer" `
    --add-data "lib;lib" `
    --collect-all customtkinter `
    server.py

# Сборка MSI-установщика (WiX Toolset подтянется автоматически)
.\server\build_msi.bat

# Подготовка файлов релиза (MSI + APK) в папку release\
.\make_release.bat -Version 2.0.0
```

### Android

```powershell
# Сборка Debug APK
& "$env:USERPROFILE\.gradle\wrapper\dists\gradle-8.7-bin\bhs2wmbdwecv87pi65oeuq5iu\gradle-8.7\bin\gradle.bat" -p android assembleDebug

# Сборка Release APK
& "$env:USERPROFILE\.gradle\wrapper\dists\gradle-8.7-bin\bhs2wmbdwecv87pi65oeuq5iu\gradle-8.7\bin\gradle.bat" -p android assembleRelease

# Только компиляция Kotlin
& "$env:USERPROFILE\.gradle\wrapper\dists\gradle-8.7-bin\bhs2wmbdwecv87pi65oeuq5iu\gradle-8.7\bin\gradle.bat" -p android compileDebugKotlin
```

---

## 🧪 Тестовая конфигурация

Проект тестировался и отлаживался на следующей конфигурации:
- **CPU:** AMD Ryzen 7 5800X
- **GPU:** Zotac GeForce RTX 3080 (10 GB)
- **ОЗУ:** 32 GB
- **ОС сервера:** Windows 10 (64-bit)
- **Клиент:** Android-смартфон в локальной сети Wi-Fi

---

## ⚠️ Известные ограничения

1. **Температура CPU** — требует прав Администратора (MSR-регистры процессора)
2. **Wake-on-LAN** — должен быть включён в BIOS и в настройках сетевого адаптера
3. **Брандмауэр** — порт `5069/TCP` должен быть открыт для входящих соединений
4. **Firewall** — правило для порта `5069/TCP` добавляется автоматически MSI-установщиком (или `installer.bat`)

---

## 📄 Лицензия

[Добавьте информацию о лицензии]

---

*DashKotlin — мониторинг и управление ПК прямо с вашего телефона.*
