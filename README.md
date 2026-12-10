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
  - [2. Установка Android-приложения](#2-установка-android-приложения)
- [Использование](#-использование)
- [Протокол WebSocket](#-протокол-websocket)
- [Структура проекта](#-структура-проекта)
- [Технологии](#-технологии)
- [Требования](#-требования)
- [Сборка из исходников](#-сборка-из-исходников)
- [Тестовая конфигурация](#-тестовая-конфигурация)
- [Известные ограничения](#-известные-ограничения)
- [Безопасность](#-безопасность)
- [Лицензия](#-лицензия)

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

Скачайте из раздела **Releases** файл **`DashKotlinServer-<версия>-x64.msi`** и запустите его двойным щелчком.

Установщик автоматически:
1. Скопирует сервер в `C:\Program Files\DashKotlin Server`
2. Создаст ярлыки в меню «Пуск» и на Рабочем столе
3. Откроет порт `5069/TCP` в **Брандмауэре Windows**
4. При обновлении корректно удалит предыдущую версию

**Python и зависимости не нужны** — только права Администратора (UAC).

После установки запустите **DashKotlin Server** с ярлыка на Рабочем столе или из меню «Пуск».

Удаление: «Параметры → Приложения → DashKotlin Server».

> Установщик не подписан сертификатом, поэтому Windows может показать предупреждение «Неизвестный издатель» — это нормально, нажмите «Да».

> Для разработчиков: запуск из исходников описан в разделе [Сборка из исходников](#-сборка-из-исходников).

### 2. Установка Android-приложения

Скачайте из раздела **Releases** файл `DashKotlin-<версия>.apk` и установите его на телефон (Android может попросить разрешить установку из неизвестного источника).

Если хотите собрать приложение самостоятельно (нужны JDK 17 и Android SDK):

```powershell
cd android
.\gradlew.bat assembleDebug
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

#### Список процессов
```json
{
  "type": "processes_list",
  "processes": [
    { "pid": 1234, "name": "example.exe", "title": "Example", "memoryMb": 512.0, "cpuPercent": 3.5, "hasWindow": true }
  ],
  "totalCount": 1,
  "timestamp": 1700000000000
}
```

#### Результат завершения процесса
```json
{
  "type": "kill_process_result",
  "pid": 1234,
  "success": true,
  "message": "Процесс завершён"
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

#### Запрос списка процессов
```json
{
  "type": "get_processes"
}
```

#### Завершить процесс
```json
{
  "type": "kill_process",
  "pid": 1234
}
```

---

## 📁 Структура проекта

```
DashKotlin/
├── README.md                          # Этот файл
├── LICENSE                            # Лицензия MIT
├── icon.ico                           # Иконка приложения (Windows/Android)
├── make_release.bat                   # Сборка файлов релиза (MSI + APK)
├── make_release.ps1                   # Логика сборки релиза
├── licenses/
│   └── JetBrainsMono-OFL.txt          # Лицензия шрифта JetBrains Mono (OFL 1.1)
│
├── android/                           # Android-приложение
│   ├── gradlew / gradlew.bat          # Gradle wrapper
│   ├── app/
│   │   ├── build.gradle.kts           # Зависимости и настройки сборки
│   │   └── src/main/
│   │       ├── AndroidManifest.xml    # Манифест (INTERNET, ACCESS_NETWORK_STATE)
│   │       ├── res/font/              # JetBrains Mono (Regular/Medium/Bold)
│   │       └── java/com/dashkotlin/
│   │           ├── MainActivity.kt    # Входная точка (Compose)
│   │           ├── data/
│   │           │   ├── PcProfile.kt       # Модель профиля ПК
│   │           │   ├── PcRepository.kt    # DataStore Preferences
│   │           │   ├── TabConfig.kt       # Конфигурация вкладок
│   │           │   ├── TelemetryData.kt   # Модели пакетов JSON
│   │           │   └── WebSocketClient.kt # OkHttp WS клиент
│   │           ├── ui/
│   │           │   ├── components/
│   │           │   │   └── MetricCard.kt  # Карточки + Sparkline
│   │           │   ├── screens/
│   │           │   │   ├── DashboardScreen.kt  # Основной экран, терминал, питание
│   │           │   │   ├── DeskModeScreen.kt   # Настольный режим (HUD)
│   │           │   │   ├── ProcessesTab.kt     # Диспетчер задач
│   │           │   │   └── TabEditorDialog.kt  # Редактор вкладок
│   │           │   └── theme/
│   │           │       ├── Color.kt       # Цветовая палитра
│   │           │       ├── Theme.kt       # Material 3 тема
│   │           │       └── Type.kt        # Типографика + MonoFontFamily
│   │           └── viewmodel/
│   │               └── TelemetryViewModel.kt # Состояние + WoL
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── gradle/libs.versions.toml      # Версии зависимостей
│
└── server/                            # Сервер для Windows
    ├── server.py                      # Основной код (GUI + WS)
    ├── requirements.txt               # Python-зависимости
    ├── build_exe.bat                  # Сборка EXE
    ├── build_msi.bat                  # Сборка MSI-установщика
    ├── build_msi.ps1                  # Логика сборки MSI
    ├── installer/
    │   └── DashKotlinServer.wxs      # Исходник MSI (WiX)
    ├── DashKotlinServer.spec          # Конфиг PyInstaller
    └── lib/                           # LibreHardwareMonitorLib.dll, HidSharp.dll
```

> Каталоги `server/dist/`, `server/build/`, `android/app/build/` и `release/`
> содержат сгенерированные артефакты сборки и не хранятся в репозитории
> (см. `.gitignore`); готовые файлы публикуются в разделе **Releases**.

---

## 🛠️ Технологии

| Компонент | Технологии |
|---|---|
| **Сервер** | Python 3.12, CustomTkinter, websockets, pythonnet, LibreHardwareMonitorLib |
| **Android** | Kotlin 2.0, Jetpack Compose, Material 3, OkHttp, Gson, DataStore, Coroutines/Flow, JetBrains Mono (цифры и терминал, OFL) |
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
- **Для сборки из исходников:** JDK 17+, Android SDK platform 34 (путь к SDK задаётся в `android/local.properties` — файл не хранится в репозитории)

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

Требуются JDK 17+ и Android SDK (platform 34). Gradle использовать через
wrapper из каталога `android/` — отдельная установка Gradle не нужна:

```powershell
cd android

# Сборка Debug APK
.\gradlew.bat assembleDebug

# Сборка Release APK
.\gradlew.bat assembleRelease

# Только компиляция Kotlin
.\gradlew.bat compileDebugKotlin
```

---

## 🧪 Тестовая конфигурация

Проект разрабатывался и тестировался на Windows 10/11 (64-bit) с правами
Администратора и Android-смартфоне в той же локальной сети Wi-Fi.
Значения сенсоров зависят от конкретного железа: температуру CPU
(LibreHardwareMonitor) поддерживают не все платформы.

---

## ⚠️ Известные ограничения

1. **Температура CPU** — требует прав Администратора (MSR-регистры процессора)
2. **Wake-on-LAN** — должен быть включён в BIOS и в настройках сетевого адаптера
3. **Брандмауэр** — порт `5069/TCP` должен быть открыт для входящих соединений (MSI-установщик добавляет правило автоматически)

## 🔒 Безопасность

> ⚠️ Сервер **не имеет аутентификации**: любой, кто может подключиться к
> порту `5069`, может выполнять команды на ПК (терминал), завершать процессы
> и управлять питанием. Используйте сервер **только в доверенной локальной
> сети**, не пробрасывайте порт в интернет и не открывайте его на
> публичных интерфейсах.

---

## 📄 Лицензия

Проект распространяется по лицензии [MIT](LICENSE).

---

*DashKotlin — мониторинг и управление ПК прямо с вашего телефона.*
