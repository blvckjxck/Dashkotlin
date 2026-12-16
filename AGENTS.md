# 🤖 AGENTS.md — Руководство для AI-агентов и разработчиков

Этот файл содержит архитектурные соглашения, описание протокола, структуру проекта, правила разработки и команды сборки для продуктивной работы над проектом **DashKotlin**.

---

## 🧭 Обзор проекта

DashKotlin состоит из двух независимых частей:
1. **Windows Server (`server/`)**: Python 3.12 приложение с GUI на `customtkinter`, слушающее WebSocket на порту `5069 TCP`. Собирает телеметрию через `.NET` библиотеку `LibreHardwareMonitorLib.dll` и системные вызовы Win32.
2. **Android App (`android/`)**: Клиент на Kotlin 2.0+ с UI на Jetpack Compose (Material 3). Поддерживает мульти-ПК конфигурацию, мониторинг в реальном времени, 60-секундные графики, удаленный терминал (CMD / PowerShell) и Wake-on-LAN.

---

## 📂 Структура репозитория

```
Dashkotlin/
├── AGENTS.md                          # Данное руководство для агентов
├── README.md                          # Пользовательская документация (EN)
├── README.ru.md                       # Та же документация (RU)
├── LICENSE                            # Лицензия GPL-3.0
├── icon.ico                           # Иконка приложения (общая для сервера и Android)
├── make_release.bat                   # Сборка файлов релиза (MSI + APK)
├── make_release.ps1                   # Логика сборки релиза
│
├── android/                           # Android-проект
│   ├── app/
│   │   ├── build.gradle.kts           # Зависимости и сборка Android
│   │   └── src/main/
│   │       ├── AndroidManifest.xml    # Манифест (INTERNET, ACCESS_NETWORK_STATE)
│   │       └── java/com/dashkotlin/
│   │           ├── MainActivity.kt    # Входная точка Activity
│   │           ├── data/
│   │           │   ├── PcProfile.kt       # Модель профиля ПК, иконки PcIcon, палитра цветов
│   │           │   ├── PcRepository.kt    # DataStore Preferences (хранение профилей и active ID)
│   │           │   ├── TelemetryData.kt   # Модели пакетов JSON протокола
│   │           │   └── WebSocketClient.kt # OkHttp WebSocket клиент с генерациями
│   │           ├── ui/
│   │           │   ├── components/
│   │           │   │   └── MetricCard.kt  # Карточки CPU/GPU/RAM и Sparkline графики
│   │           │   ├── screens/
│   │           │   │   └── DashboardScreen.kt # Основной экран, диалоги, дашборд, терминал, питание
│   │           │   └── theme/
│   │           │       ├── Color.kt       # Цветовая палитра и хелперы tempColor / loadColor
│   │           │       ├── Theme.kt       # Тема Material 3
│   │           │       └── Type.kt        # Типографика
│   │           └── viewmodel/
│   │               └── TelemetryViewModel.kt # Оркестрация состояния, реактивные StateFlow, WoL
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   └── gradle/libs.versions.toml      # Каталог версий зависимостей
│
└── server/                            # Сервер для Windows
    ├── server.py                      # Основной код сервера с CustomTkinter GUI и WebSocket
    ├── requirements.txt               # Зависимости (customtkinter, websockets, pythonnet, pyinstaller)
    ├── build_msi.bat                  # Сборка MSI-установщика (WiX)
    ├── build_msi.ps1                  # Логика сборки MSI
    ├── installer/
    │   └── DashKotlinServer.wxs      # Исходник MSI-установщика (WiX)
    ├── lib/                           # Библиотеки LibreHardwareMonitorLib.dll, HidSharp.dll
    └── dist/
        ├── DashKotlinServer.exe       # Скомпилированный автономный EXE
        └── DashKotlinServer-2.4.1-x64.msi  # Собранный установщик
```

---

## 📡 Протокол взаимодействия (WebSocket JSON, порт 5069)

### 1. Сообщения Сервер -> Клиент

#### А. Телеметрия (`type: "telemetry"`)
Отправляется сервером каждую секунду, а также сразу при подключении:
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
      "frametimeHistory": [6.2, 6.1, 5.9, 6.5],
      "fpsHistory": [162.0, 164.5]
    }
  }
}
```

#### Б. Результат команды (`type: "exec_result"`)
```json
{
  "type": "exec_result",
  "output": "IPv4 Address . . . : 192.168.1.100\n",
  "error": "",
  "exitCode": 0
}
```

#### В. Результат действия по питанию (`type: "power_result"`)
```json
{
  "type": "power_result",
  "action": "lock",
  "success": true,
  "message": "Экран заблокирован"
}
```

### 2. Сообщения Клиент -> Сервер

#### А. Выполнение команды в консоли
```json
{
  "type": "exec",
  "shell": "powershell", // или "cmd"
  "command": "ipconfig"
}
```

#### Б. Действие по питанию
```json
{
  "type": "power",
  "action": "lock" // "restart" | "shutdown" | "cancel_shutdown"
}
```

#### В. Авторизация (`type: "auth"`) — обязательна до любых других запросов
```json
{ "type": "auth", "pin": "1234", "remember": true, "deviceId": "<uuid>", "deviceName": "Pixel 8" }
{ "type": "auth", "token": "<hex>", "deviceId": "<uuid>" }
```
Сервер при включённом PIN (`pin_enabled` в конфиге, по умолчанию вкл.) шлёт новому сокету `{"type":"auth_required"}`, телеметрию не отдаёт и команды не выполняет (`_handle_client_message` режет всё, кроме `auth`, пока сокет не в `authed_clients`), а через 60 с закрывает неавторизованный сокет. Ответ — `{"type":"auth_result","success":bool,"reason":"wrong_pin"|"too_many_attempts"|"token_invalid","retryAfterSec":N}`; при `remember=true` в ответе приходит `token` (сервер хранит только SHA-256 хэш в `%APPDATA%\DashKotlin\trusted_devices.json`, телефон хранит токен в поле `authToken` профиля). PIN случайный при каждом старте (`_pin_random`, виден в шапке окна и во вкладке «Настройки») или свой из настроек (в конфиге только PBKDF2-хэш с солью). Неверные PIN: 5 попыток с IP за минуту → блокировка IP на 60 с. Настройка «PIN выключен» — менее безопасно, любой с IP+портом подключается сразу.

---

## 🏛️ Ключевые архитектурные правила и инварианты

1. **Реактивные StateFlow в ViewModel**:
   * Для выбора данных активного ПК (`selectedTelemetry`, `selectedCpuTempHistory`, `selectedGpuTempHistory` и т.д.) **всегда** используйте оператор `combine(selectedPcId, pcConnections)`.
   * **Никогда** не используйте `flatMapLatest` с синхронными проверками `pcConnections.value[pcId] == null`, так как в момент первого вызова соединение еще не создано, что приводит к зависанию на заглушке `defaultTelemetry`.

2. **Жизненный цикл WebSocket и Concurrency**:
   * В [WebSocketClient.kt](android/app/src/main/java/com/dashkotlin/data/WebSocketClient.kt) реализован механизм поколений соединений (`currentGeneration`). При любом новом вызове `connect()` или `disconnect()` счетчик инкрементируется. Все коллбэки от устаревших сокетов проверяют `gen == currentGeneration` и игнорируются при несовпадении.
   * При принудительном отключении сокета вызывайте `webSocket.cancel()`, а не `webSocket.close(1000)`. Метод `close()` требует сетевого подтверждения от сервера и может зависнуть при мертвом соединении.
   * Не вызывайте `client.dispatcher.executorService.shutdown()`, так как это уничтожает разделяемый пул потоков для всех последующих соединений.
   * Таймеры повторного подключения запускаются через `Handler(Looper.getMainLooper())` с `postDelayed`, что позволяет отменять их мгновенно без создания неконтролируемых потоков (`Thread`).

3. **Сетевые операции и Android UI Thread**:
   * Отправка UDP-пакетов (Wake-on-LAN через `DatagramSocket`) **обязана** выполняться на диспетчере `Dispatchers.IO`. Запуск сокетов на главном потоке на Android вызывает `NetworkOnMainThreadException`.
   * Коллбэки WebSocket (`onConnected`, `onMessage`, `onDisconnected`, `onError`) доставляются в главный поток (`mainHandler.post`), чтобы Compose State обновлялся без межпоточных гонок.

4. **Хранение профилей ПК (DataStore)**:
   * Профили сохраняются в DataStore Preferences в виде JSON-массива под ключом `profile_list`.
   * Активный профиль сохраняется под ключом `active_profile_id`.
   * При старте приложения блок `init` в `TelemetryViewModel` автоматически восстанавливает выбранный ПК и запускает подключение к нему.
   * Добавлена обратная совместимость: если профили пусты, проверяются старые ключи `last_ip` и `last_mac` из `dashkotlin_prefs` и мигрируются в профиль «Основной ПК».

5. **Нормализация сетевых адресов**:
   * Функция `normalizeUrl` в `WebSocketClient` удаляет префиксы `http://`, `https://`, `ws://`, `wss://`, концевые слеши и пробелы.
   * Если пользователь ввел IP без порта (например, `192.168.1.50`), автоматически подставляется порт по умолчанию `:5069`.

6. **Язык интерфейса (RU/EN)**:
   * Android: все строки — в `data/AppStrings.kt` (data class, компилятор требует русскую и английскую версии каждого поля), доступ в Compose через `LocalAppStrings.current`. Выбор хранится в DataStore (`ui_language`), по умолчанию — язык системы. Дефолтные названия вкладок/макетов в `TabConfig.kt` исторически хранятся по-русски; в UI показывайте их через `titleFor`/`displayTitle`/`labelFor`.
   * Сервер (`server.py`): словарь `STRINGS` (ключи ru/en должны совпадать), выбор хранится в `%APPDATA%\DashKotlin\config.json`. Клиент может прислать необязательное поле `"lang"` (`"ru"`/`"en"`) в запросах `exec`/`power`/`get_processes`/`kill_process` — тогда ответы о питании и процессах придут на языке клиента, иначе — на языке интерфейса сервера.

7. **Обновления с GitHub**:
   * Оба клиента проверяют `https://api.github.com/repos/blvckjxck/Dashkotlin/releases/latest` и сравнивают версию тега/ассета с текущей. По умолчанию проверка при каждом запуске; интервал (`every_launch`, `daily`, `weekly`, `monthly`, `never`) и время последней проверки хранятся на Android в DataStore (`update_check_interval`, `last_update_check_at`), на сервере — в общем `_CONFIG` (`update_interval`, `update_last_checked_at`).
   * Android скачивает APK в `cacheDir/updates` (проверка размера и SHA-256 из GitHub `digest`, установка через FileProvider и системный установщик; для этого нужны `REQUEST_INSTALL_PACKAGES` и разрешение «установка из неизвестных источников» для приложения). Сервер скачивает MSI в `%APPDATA%\DashKotlin\updates` и запускает `msiexec /i`; установщик сам завершает запущенный сервер перед заменой.
   * Если прямой загрузки/установки нет или она не удалась, UI всегда предлагает открыть страницу релиза на GitHub. Имена релизных файлов не менять: `DashKotlin-<версия>.apk` и `DashKotlinServer-<версия>-x64.msi`.

---

## 🛠️ Сборка и проверка

### Сборка Android-приложения:

Для компиляции Kotlin:
```powershell
& .\android\gradlew.bat -p android compileDebugKotlin
```

Для полной сборки Debug APK:
```powershell
& .\android\gradlew.bat -p android assembleDebug
```
Собранный файл будет находиться по пути:
`android/app/build/outputs/apk/debug/app-debug.apk`

### Запуск и тестирование сервера:

Для запуска из исходников:
```powershell
python server\server.py
```

Для пересборки EXE-файла сервера через PyInstaller:
```powershell
cd server
pyinstaller --noconsole --onefile --uac-admin --name "DashKotlinServer" --add-data "lib;lib" --collect-all customtkinter server.py
```

Для сборки MSI-установщика (WiX Toolset скачивается автоматически в `server/tools/`):
```powershell
server\build_msi.bat
```
Готовый файл: `server\dist\DashKotlinServer-<версия>-x64.msi`

Для подготовки файлов релиза (MSI + APK) в папку `release\`:
```powershell
make_release.bat
```

---

## ⚠️ Известные подводные камни (Pitfalls)

1. **`loadColor` в Compose**:
   * Хелпер `loadColor` определен в `com.dashkotlin.ui.theme.Color.kt`.
   * Не объявляйте одноименную функцию в других файлах (например, в `MetricCard.kt`), иначе компилятор Kotlin выдаст `Overload resolution ambiguity`.
2. **`Divider` в Material 3**:
   * Стандартный компонент `Divider` устарел в Compose Material 3. Используйте `HorizontalDivider`.
3. **Права Администратора для сервера**:
   * LibreHardwareMonitor требует привилегий Администратора для опроса сенсоров процессора (MSR регистры) и материнской платы. Без прав Администратора значения CPU температуры могут возвращать `None`.
4. **Wake-on-LAN в Windows**:
   * В BIOS компьютера должна быть включена опция `Wake-on-LAN` (или `PCI-E Device Power On`).
   * В свойствах сетевого адаптера в диспетчере устройств Windows на вкладке «Управление электропитанием» должна стоять галочка «Разрешить этому устройству выводить компьютер из ждущего режима».
