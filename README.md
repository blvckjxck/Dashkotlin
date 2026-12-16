# DashKotlin

> **Support the author:** [Ko-fi](https://ko-fi.com/blvckjxck) — optional, but appreciated.

**English** | [Русский](README.ru.md)

DashKotlin lets you keep an eye on your Windows PC from an Android phone. The server
part runs on the PC, reads the hardware sensors and sends them to the phone once a
second. From the phone you can also run commands in a terminal, end processes,
lock or shut down the PC, and wake it up over the network.

There are two parts: a Windows server (Python, `server/`) and an Android app
(Kotlin, `android/`). They talk over WebSocket on port 5069.

## What you get

- CPU, GPU and RAM temperatures/load right on the dashboard, with a per-core
  breakdown for the CPU and a 60-second chart for each sensor.
- Game FPS, frametime and 1% / 0.1% lows. If RTSS or MSI Afterburner is
  running, the numbers come from there; otherwise the server captures FPS
  itself with the bundled PresentMon — nothing extra to install.
- Several PCs in one app, switchable with a tap. If you have more than one, a
  dashboard shows all of them at a glance.
- A desk mode for when the phone lies on the table next to the PC: four
  landscape layouts, one of them a big FPS counter, another a clock with the
  key numbers underneath (there's also one with a process list).
- A terminal (CMD or PowerShell), a task manager, and power controls
  (lock, restart, shut down, cancel a pending shutdown).
- Wake-on-LAN: send a magic packet to wake a sleeping PC.
- Tabs at the bottom can be renamed, reordered, hidden, and given different icons.

## Installation

Download both files from the Releases page.

1. Run `DashKotlinServer-<version>-x64.msi` on the PC. You will need
   administrator rights; the installer copies the server to
   `C:\Program Files\DashKotlin Server`, creates shortcuts, and opens port
   5069 in the Windows Firewall. Python is not required.
2. Install the APK on the phone. Android may ask you to allow installation
   from an unknown source — that's expected for an app installed this way.

The installer is not code-signed, so Windows may show an "Unknown publisher"
warning. Click through it.

To uninstall the server later, use Settings → Apps → DashKotlin Server.

To update, just run the newer MSI over the installed one — the old version is
removed automatically, including a rebuild with the same version number. If the
server is running at that moment, the installer closes it first so the
executable can be replaced.

Both the app and the server check GitHub for newer releases automatically. By
default the check runs on every launch; the interval — daily, weekly, monthly,
or off — can be changed in the app's **Updates** dialog and in the server's
Settings tab. When a newer version is found, the MSI or APK can be downloaded
and installed directly, or the release page can be opened on GitHub.

## Connecting the phone

1. Start DashKotlin Server on the PC (shortcut on the desktop or in the Start menu).
2. Make sure the phone and the PC are on the same local network.
3. In the app, add the PC: its IP address (shown in the server window), and
   optionally the MAC address. The port can be left out — 5069 is filled in
   automatically. The MAC is also detected on its own after the first
   connection, it is only needed for Wake-on-LAN before that.
4. Select the PC and tap Connect. The app asks for the 4-digit PIN shown in
   the server window (in the header, or in the Settings tab) — enter it once,
   ideally with the "Remember this device" box ticked. After that the phone
   reconnects on its own and telemetry starts arriving.

You can paste the address in any common form — `192.168.1.50`,
`http://192.168.1.50:5069/` and so on — the app cleans it up itself.

If the connection fails, the app shows the reason. Most often the server is
not running, or the two devices are not on the same network.

## Language

On first launch both the app and the server use the system language: Russian
systems get the Russian interface, everything else gets English. After that,
the choice is yours and it is remembered:

- In the app: the language icon in the top bar (before the first PC is added),
  or Menu → Interface language. The same switcher is also in the desk mode
  settings.
- In the server window: the Русский/English toggle in the Settings tab. The
  window rebuilds in the new language right away, nothing needs restarting.

The phone can also ask the server to reply in its own language: requests may
carry an optional `"lang": "ru"` / `"lang": "en"` field, and the power and
process messages come back in that language. Clients that don't send it get
replies in the server's language. Telemetry is not affected by this.

## Things to know

- The CPU temperature needs administrator rights (the sensors are read from
  MSR registers). The server shortcut already requests them.
- Wake-on-LAN has to be enabled in the PC's BIOS and in the network adapter
  settings ("Allow this device to wake the computer").
- **The connection is protected by a PIN.** Without the 4-digit PIN from the
  server window the server hands out no telemetry and ignores commands — IP
  and port alone are not enough. The PIN is random on every server start, or
  your own if you set one in the server Settings tab; remembered devices are
  listed there too and can be forgotten. Protection can be turned off in the
  same tab, but that is less secure: anyone who can reach port 5069 could
  then connect and control the PC. Keep the server on a trusted home network,
  and never forward this port to the internet.

## Building from source

Server (runs on Windows, needs Python 3.12+):

```powershell
cd server
pip install -r requirements.txt
python server.py
```

Android app (needs JDK 17 and the Android SDK; the SDK path goes into
`android/local.properties`):

```powershell
cd android
.\gradlew.bat assembleDebug
```

The APK ends up in `android/app/build/outputs/apk/debug/app-debug.apk`.

For a release build there is a single script that produces the MSI installer
and the APK and puts both into `release\`:

```powershell
.\make_release.bat
```

## How it works

```
Phone (Android app)  <-- WebSocket, JSON, port 5069 -->  PC (server)
                            sensors: LibreHardwareMonitor
```

The server polls the sensors every second and broadcasts telemetry to every
connected client. Requests from the phone are answered one by one.

Server → client:

- `telemetry` — CPU/GPU/RAM readings, plus the game block when a game is detected
- `exec_result` — output of a terminal command
- `power_result` — result of a power action
- `processes_list` — the current process list
- `kill_process_result` — result of ending a process
- `auth_required` — the connection is not authenticated yet, a PIN is needed
- `auth_result` — result of a PIN/device-token check (`token` is included when
  the device asked to be remembered)

Client → server:

- `auth` — authenticate with `pin` (4 digits, plus `remember`, `deviceId` and
  `deviceName`) or with a remembered device `token` + `deviceId`
- `exec` — run a command (`shell`: `cmd` or `powershell`)
- `power` — `lock`, `restart`, `shutdown` or `cancel_shutdown`
- `get_processes` — ask for the process list
- `kill_process` — end a process by `pid`

Nothing works before `auth`: an unauthenticated client gets no telemetry and
its commands are ignored. Wrong PINs are rate-limited per IP (five attempts
lock the IP for a minute), and a socket that never authenticates is closed
after 60 seconds. With PIN protection turned off in the server Settings tab,
clients are trusted immediately.

Every request may include `"lang": "ru"` or `"lang": "en"` (see "Language" above).

Abridged telemetry example:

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
      "cores": [{ "id": 0, "name": "Thread 0", "frequency": 4200.0, "temperature": 52.0, "load": 25.0 }]
    },
    "ram": { "usedGb": 12.4, "totalGb": 31.9, "usagePercent": 38.8 },
    "gpu": {
      "name": "Desktop GPU",
      "temperature": 58.0,
      "hotspotTemperature": 65.0,
      "usagePercent": 42.0,
      "vramUsedMb": 4120.0,
      "vramTotalMb": 10240.0
    },
    "game": {
      "active": true, "name": "Counter-Strike 2", "process": "cs2.exe",
      "fps": 164.5, "frametimeMs": 6.1, "fps1PercentLow": 118.0, "fps01PercentLow": 94.0
    }
  }
}
```

## Project layout

```
android/   the phone app (Kotlin, Jetpack Compose)
server/    the PC part (Python, CustomTkinter GUI, LibreHardwareMonitor)
make_release.bat / .ps1   build both release files
licenses/  third-party licenses (JetBrains Mono font, OFL)
```

Build outputs (`server/dist`, `android/app/build`, `release`) are not kept in
the repo; finished files live in Releases.

## License

GPL-3.0 — see [LICENSE](LICENSE). The JetBrains Mono font used for digits and the
terminal is under the OFL 1.1 license, see `licenses/JetBrainsMono-OFL.txt`.
FPS capture uses PresentMon by Intel (MIT, see `licenses/PresentMon-MIT.txt`).

Questions and ideas are welcome on Discord: @blvckjxck. Support the author on [Ko-fi](https://ko-fi.com/blvckjxck).
