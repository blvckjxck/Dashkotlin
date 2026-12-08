"""
DashKotlin Telemetry & Remote Control Server v2.1
Python 3.12 | CustomTkinter GUI | WebSocket | LibreHardwareMonitor | Wake-on-LAN
"""

import os
import sys
import json
import time
import math
import re
import uuid
import struct
import asyncio
import threading
import subprocess
import ctypes
import ctypes.wintypes as wintypes
import socket
import winreg
from datetime import datetime

import customtkinter as ctk
import websockets

PORT = 5069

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
        raise FileNotFoundError(
            f"Папка 'lib' с LibreHardwareMonitorLib.dll не найдена!\n"
            f"Ожидаемый путь: {dll_dir}\n"
            "Переустановите DashKotlin Server через MSI-установщик из раздела Releases."
        )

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
                "name": f"Поток {i}",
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
                max_freq = 0.0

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

                        if "Core" in n and v > max_freq:
                            max_freq = v

                    # Loads
                    elif s.SensorType == ST.Load:
                        m = re.search(r"CPU Core #?(\d+)", n)
                        if m:
                            cid = int(m.group(1))
                            if cid not in cores_dict:
                                cores_dict[cid] = {
                                    "id": cid,
                                    "name": f"Поток {cid}",
                                    "frequency": None,
                                    "temperature": None,
                                    "load": None
                                }
                            cores_dict[cid]["load"] = round(v, 0)

                # Set package temp and frequency fallbacks to all threads
                for cid, cdata in cores_dict.items():
                    if cdata["temperature"] is None and cpu_pkg_temp is not None:
                        cdata["temperature"] = cpu_pkg_temp
                    if cdata["frequency"] is None and max_freq > 100:
                        cdata["frequency"] = round(max_freq, 0)
                    elif cdata["frequency"] is None:
                        cdata["frequency"] = base_mhz

                data["cpu"]["frequency"] = round(max_freq, 0) if max_freq > 100 else base_mhz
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

def execute_command(shell: str, command: str, timeout: int = 30) -> dict:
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
            return {"output": "", "error": f"Превышено время ожидания ({timeout} сек)", "exitCode": -1}
    except Exception as e:
        return {"output": "", "error": str(e), "exitCode": -1}


def power_action(action: str) -> dict:
    """Execute PC power management action."""
    action = action.lower().strip()
    try:
        if action == "shutdown":
            subprocess.run(["shutdown", "/s", "/t", "5", "/c", "DashKotlin: выключение по запросу с телефона"],
                           creationflags=0x08000000)
            return {"action": action, "success": True, "message": "ПК выключится через 5 секунд"}
        elif action == "restart":
            subprocess.run(["shutdown", "/r", "/t", "5", "/c", "DashKotlin: перезагрузка по запросу с телефона"],
                           creationflags=0x08000000)
            return {"action": action, "success": True, "message": "ПК перезагрузится через 5 секунд"}
        elif action == "lock":
            ctypes.windll.user32.LockWorkStation()
            return {"action": action, "success": True, "message": "ПК заблокирован"}
        elif action == "cancel_shutdown":
            subprocess.run(["shutdown", "/a"], creationflags=0x08000000)
            return {"action": action, "success": True, "message": "Выключение/перезагрузка отменена"}
        else:
            return {"action": action, "success": False, "message": f"Неизвестное действие: {action}"}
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


def kill_process_by_pid(pid: int) -> dict:
    """Terminate a process by PID using taskkill."""
    try:
        pid_int = int(pid)
    except (TypeError, ValueError):
        return {"pid": 0, "success": False, "message": "Некорректный PID процесса"}

    if pid_int <= 4:
        return {"pid": pid_int, "success": False, "message": f"Нельзя завершить системный процесс (PID {pid_int})"}
    if pid_int == os.getpid():
        return {"pid": pid_int, "success": False, "message": "Нельзя завершить сам сервер DashKotlin"}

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
            return {"pid": pid_int, "success": True, "message": out or f"Процесс (PID {pid_int}) завершен"}
        return {"pid": pid_int, "success": False, "message": err or out or f"Ошибка завершения (код {proc.returncode})"}
    except subprocess.TimeoutExpired:
        return {"pid": pid_int, "success": False, "message": f"Таймаут завершения процесса PID {pid_int}"}
    except Exception as e:
        return {"pid": pid_int, "success": False, "message": str(e)}


# ─── GUI Application ───────────────────────────────────────────────

class DashKotlinApp(ctk.CTk):
    def __init__(self):
        super().__init__()

        self.title("DashKotlin Server v2.1")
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
        self.server_running = False
        self.loop: asyncio.AbstractEventLoop | None = None
        self.monitor_ok = False

        self._build_ui()
        self.protocol("WM_DELETE_WINDOW", self._on_close)

        # Init sensors and auto-start server
        self.after(200, self._init_monitor)
        self.after(600, self._start_server)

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
            text="● Остановлен",
            text_color="#F44336",
            font=ctk.CTkFont(size=14, weight="bold")
        )
        self.status_label.grid(row=0, column=1, padx=16, sticky="w")

        self.clients_label = ctk.CTkLabel(
            header,
            text="Клиентов: 0",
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

        btn_box = ctk.CTkFrame(ctrl, fg_color="transparent")
        btn_box.grid(row=0, column=1, sticky="e")

        self.start_btn = ctk.CTkButton(
            btn_box,
            text="Запустить",
            command=self._start_server,
            fg_color="#4CAF50",
            hover_color="#388E3C",
            width=100
        )
        self.start_btn.pack(side="left", padx=4)

        self.stop_btn = ctk.CTkButton(
            btn_box,
            text="Остановить",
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

        tab_hw = self.tabview.add("Телеметрия")
        tab_log = self.tabview.add("Журнал событий")
        tab_help = self.tabview.add("О программе")

        # ── Telemetry Tab UI ──
        tab_hw.grid_columnconfigure(0, weight=1)

        # CPU Card
        cpu_frame = ctk.CTkFrame(tab_hw)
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

        # RAM Card (Физическая память)
        ram_frame = ctk.CTkFrame(tab_hw)
        ram_frame.grid(row=1, column=0, sticky="ew", pady=(0, 6))
        ram_frame.grid_columnconfigure(1, weight=1)

        ctk.CTkLabel(
            ram_frame, text="RAM (Физ.)", font=ctk.CTkFont(size=14, weight="bold"), text_color="#80CBC4"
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

        # GPU Card
        gpu_frame = ctk.CTkFrame(tab_hw)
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
        ctk.CTkLabel(vram_row, text="VRAM Использовано:", font=ctk.CTkFont(size=12)).pack(side="left")
        self.vram_lbl = ctk.CTkLabel(vram_row, text="— / — MB", font=ctk.CTkFont(family="Consolas", size=13))
        self.vram_lbl.pack(side="left", padx=6)

        # Quick local action buttons
        quick_frame = ctk.CTkFrame(tab_hw, fg_color="transparent")
        quick_frame.grid(row=3, column=0, sticky="ew", pady=(10, 0))
        ctk.CTkLabel(quick_frame, text="Локальное управление:", font=ctk.CTkFont(size=12, weight="bold")).pack(side="left", padx=4)
        ctk.CTkButton(quick_frame, text="Заблокировать", width=120, command=lambda: power_action("lock")).pack(side="left", padx=4)
        ctk.CTkButton(quick_frame, text="Отменить выключение", width=160, fg_color="#607D8B", hover_color="#455A64",
                      command=lambda: power_action("cancel_shutdown")).pack(side="left", padx=4)

        # ── Log Tab ──
        self.log_text = ctk.CTkTextbox(
            tab_log,
            font=ctk.CTkFont(family="Consolas", size=12),
            state="disabled",
            wrap="word"
        )
        self.log_text.pack(fill="both", expand=True)

        # ── Help Tab ──
        help_box = ctk.CTkFrame(tab_help, fg_color="transparent")
        help_box.pack(fill="both", expand=True, padx=16, pady=16)

        help_text = (
            "DashKotlin Server v2.1\n\n"
            "• Порт WebSocket: 5069\n"
            f"• MAC-адрес (Wake-on-LAN): {get_mac_address()}\n\n"
            "• Возможности:\n"
            "   - Физическая память ОЗУ (без учета файла подкачки)\n"
            "   - Детализация по ядрам/потокам CPU (частота, температура, нагрузка)\n"
            "   - Сенсоры GPU (Core, Hotspot, VRAM Temp, Load, VRAM)\n"
            "   - Диспетчер задач (просмотр активных процессов и завершение задач)\n"
            "   - Удаленный терминал CMD и PowerShell с телефона\n"
            "   - Управление питанием ПК (Win+L замок, рестарт, выключение)\n"
            "   - Поддержка включения ПК по сети (Wake-on-LAN)\n\n"
            "Запущено от Администратора: автоматически собирает все низкоуровневые сенсоры."
        )
        ctk.CTkLabel(help_box, text=help_text, justify="left", font=ctk.CTkFont(size=13)).pack(anchor="w")

        # ── Footer ──
        footer = ctk.CTkFrame(self, fg_color="transparent", height=28)
        footer.grid(row=3, column=0, sticky="ew", padx=16, pady=(0, 8))
        admin_text = "✓ Запущено от Администратора" if is_admin() else "⚠ Нет прав Администратора (датчики могут быть ограничены)"
        admin_color = "#4CAF50" if is_admin() else "#FF9800"
        ctk.CTkLabel(footer, text=admin_text, text_color=admin_color, font=ctk.CTkFont(size=11)).pack(side="left")
        ctk.CTkLabel(footer, text=f"Python {sys.version.split()[0]}", font=ctk.CTkFont(size=11), text_color="gray").pack(side="right")

    # ── Logging ──

    def _log(self, text: str):
        ts = datetime.now().strftime("%H:%M:%S")
        line = f"[{ts}] {text}\n"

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
            self._log(f"MAC для Wake-on-LAN: {get_mac_address()}")
            self._log("Датчики LibreHardwareMonitor инициализированы ✓")
        except Exception as e:
            self.monitor_ok = False
            self._log(f"ОШИБКА инициализации датчиков: {e}")

    # ── Server Start/Stop ──

    def _start_server(self):
        if self.server_running:
            return
        self.server_running = True
        self.start_btn.configure(state="disabled")
        self.stop_btn.configure(state="normal")
        self.status_label.configure(text="● Запущен", text_color="#4CAF50")

        ip = get_local_ip()
        self._log(f"WebSocket сервер запущен на ws://{ip}:{PORT}")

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
        self.status_label.configure(text="● Остановлен", text_color="#F44336")
        self._log("Сервер остановлен")

    def _server_thread(self):
        self.loop = asyncio.new_event_loop()
        asyncio.set_event_loop(self.loop)
        try:
            self.loop.run_until_complete(self._run_ws())
        except Exception as e:
            self._log(f"Сбой цикла сервера: {e}")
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
                for ws in list(self.clients):
                    await ws.close()
                self.clients.clear()

    async def _ws_handler(self, ws):
        remote = ws.remote_address
        addr = f"{remote[0]}:{remote[1]}" if remote else "клиент"
        self.clients.add(ws)
        self._log(f"Подключился: {addr}")
        self.after(0, self._update_clients_ui)

        try:
            initial_data = read_telemetry()
            if initial_data:
                await ws.send(json.dumps({"type": "telemetry", "data": initial_data}))
        except Exception:
            pass

        try:
            async for raw in ws:
                await self._handle_client_message(ws, raw, addr)
        except websockets.exceptions.ConnectionClosed:
            pass
        except Exception as e:
            self._log(f"Ошибка соединения {addr}: {e}")
        finally:
            self.clients.discard(ws)
            self._log(f"Отключился: {addr}")
            self.after(0, self._update_clients_ui)

    async def _handle_client_message(self, ws, raw: str, addr: str):
        try:
            msg = json.loads(raw)
        except json.JSONDecodeError:
            return

        msg_type = msg.get("type", "")

        if msg_type == "exec":
            shell = msg.get("shell", "cmd")
            command = msg.get("command", "")
            self._log(f"Команда [{shell}] от {addr}: {command[:80]}")
            loop = asyncio.get_running_loop()
            result = await loop.run_in_executor(None, execute_command, shell, command)
            response = json.dumps({"type": "exec_result", **result})
            await ws.send(response)

        elif msg_type == "power":
            action = msg.get("action", "")
            self._log(f"Питание [{action}] от {addr}")
            result = power_action(action)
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
            self._log(f"Завершение процесса PID={pid} от {addr}")
            loop = asyncio.get_running_loop()
            result = await loop.run_in_executor(None, kill_process_by_pid, pid)
            response = json.dumps({"type": "kill_process_result", **result})
            await ws.send(response)

    async def _broadcast_loop(self):
        while self.server_running:
            if self.clients:
                try:
                    data = read_telemetry()
                    if data:
                        msg = json.dumps({"type": "telemetry", "data": data})
                        dead = []
                        for ws in list(self.clients):
                            try:
                                await ws.send(msg)
                            except Exception:
                                dead.append(ws)
                        for ws in dead:
                            self.clients.discard(ws)

                        self.after(0, lambda d=data: self._update_hw_ui(d))
                except Exception as e:
                    self._log(f"Ошибка опроса датчиков: {e}")
            await asyncio.sleep(1)

    # ── GUI Updates ──

    def _update_clients_ui(self):
        self.clients_label.configure(text=f"Клиентов: {len(self.clients)}")

    def _update_hw_ui(self, d: dict):
        cpu = d.get("cpu", {})
        ram = d.get("ram", {})
        gpu = d.get("gpu", {})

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

        # Physical RAM
        u = ram.get("usedGb")
        total = ram.get("totalGb")
        p = ram.get("usagePercent")
        self.ram_lbl.configure(text=f"{u or 0:.1f} / {total or 0:.1f} GB")
        self.ram_pct_lbl.configure(text=f"{p or 0:.0f}%", text_color=_load_color(p))
        self.ram_bar.set((p or 0) / 100)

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

    def _on_close(self):
        self.server_running = False
        if self.loop:
            self.loop.call_soon_threadsafe(self.loop.stop)
        if _computer:
            try:
                _computer.Close()
            except Exception:
                pass
        self.destroy()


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
