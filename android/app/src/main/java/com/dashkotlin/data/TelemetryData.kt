package com.dashkotlin.data

// ── Outgoing Requests ──

data class ExecCommandRequest(
    val type: String = "exec",
    val shell: String,
    val command: String,
    val lang: String? = null
)

data class PowerActionRequest(
    val type: String = "power",
    val action: String,
    val lang: String? = null
)

data class GetProcessesRequest(
    val type: String = "get_processes",
    val lang: String? = null
)

data class KillProcessRequest(
    val type: String = "kill_process",
    val pid: Int,
    val lang: String? = null
)

/** Авторизация: PIN с опцией «запомнить» либо токен запомненного устройства. */
data class AuthRequest(
    val type: String = "auth",
    val pin: String? = null,
    val token: String? = null,
    val deviceId: String? = null,
    val deviceName: String? = null,
    val remember: Boolean? = null,
    val lang: String? = null
)

// ── Incoming Messages ──

data class ServerMessage(
    val type: String? = null,
    val macAddress: String? = null,
    // Telemetry payload
    val data: TelemetryData? = null,
    // Exec result payload
    val output: String? = null,
    val error: String? = null,
    val exitCode: Int? = null,
    // Power result payload
    val action: String? = null,
    val success: Boolean? = null,
    val message: String? = null,
    // Auth payload
    val reason: String? = null,
    val token: String? = null,
    val retryAfterSec: Int? = null,
    // Task Manager payload
    val processes: List<ProcessInfo>? = null,
    val totalCount: Int? = null,
    val pid: Int? = null,
    val timestamp: Long? = null
)

data class ProcessInfo(
    val pid: Int = 0,
    val name: String = "",
    val title: String = "",
    val memoryMb: Float = 0f,
    val cpuPercent: Float = 0f,
    val hasWindow: Boolean = false
)

data class TelemetryData(
    val timestamp: Long = 0L,
    val macAddress: String? = null,
    val cpu: CpuData = CpuData(),
    val ram: RamData = RamData(),
    val gpu: GpuData = GpuData(),
    val game: GameData = GameData()
)

data class GameData(
    val active: Boolean = false,
    val name: String = "",
    val process: String = "",
    val fps: Float? = null,
    val frametimeMs: Float? = null,
    val fps1PercentLow: Float? = null,
    val fps01PercentLow: Float? = null,
    val frametimeHistory: List<Float> = emptyList(),
    val fpsHistory: List<Float> = emptyList()
)

data class CpuCoreData(
    val id: Int = 0,
    val name: String = "",
    val frequency: Float? = null,
    val temperature: Float? = null,
    val load: Float? = null
)

data class CpuData(
    val temperature: Float? = null,
    val frequency: Float? = null,
    val name: String = "",
    val cores: List<CpuCoreData> = emptyList()
)

data class RamData(
    val usedGb: Float? = null,
    val totalGb: Float? = null,
    val usagePercent: Float? = null
)

data class GpuData(
    val name: String = "",
    val temperature: Float? = null,
    val hotspotTemperature: Float? = null,
    val vramTemperature: Float? = null,
    val usagePercent: Float? = null,
    val vramUsedMb: Float? = null,
    val vramTotalMb: Float? = null
) {
    val vramUsagePercent: Float?
        get() = if (vramUsedMb != null && vramTotalMb != null && vramTotalMb > 0f) {
            (vramUsedMb / vramTotalMb * 100f).coerceIn(0f, 100f)
        } else null
}

data class ConsoleOutputEntry(
    val timestamp: Long = System.currentTimeMillis(),
    val shell: String,
    val command: String,
    val output: String,
    val error: String,
    val exitCode: Int
)
