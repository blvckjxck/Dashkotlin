package com.dashkotlin.data

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Профиль компьютера для мульти-управления.
 */
data class PcProfile(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String = "",
    val ip: String = "",
    val macAddress: String = "",
    val icon: PcIcon = PcIcon.COMPUTER,
    val accentColor: Long = 0xFF2196F3,
    val createdAt: Long = System.currentTimeMillis(),
    val lastConnectedAt: Long = 0L,
    /** Токен запомненного устройства: с ним сервер пускает без PIN. */
    val authToken: String = ""
) {
    companion object {
        fun buildDefault(name: String, ip: String, mac: String): PcProfile {
            return PcProfile(
                name = name,
                ip = ip,
                macAddress = mac,
                accentColor = PcIcon.avoidColors[0]
            )
        }
    }

    /** Краткое имя для отображения (макс. 12 символов). */
    val displayName: String
        get() = if (name.length > 12) "${name.take(12)}…" else name

    /** IP без ведущего нуля (для визуального отличия). */
    val shortIp: String
        get() = ip.takeIf { it.isNotBlank() } ?: "—"
}

// ─── Выбор иконок и цветов ─────────────────────────────────────────

enum class PcIcon(val resId: Int) {
    COMPUTER(1), MONITOR(2), DESKTOP(3), SERVER(4), GAMING(5),
    WORK(6), HOME(7), LAPTOP(8);

    companion object {
        val all = values()

        /** Набор палитрных цветов, которые чередуются при добавлении ПК. */
        val avoidColors = listOf(
            0xFF2196F3, // Blue
            0xFF4CAF50, // Green
            0xFF9C27B0, // Purple
            0xFFFF9800, // Orange
            0xFF00BCD4, // Cyan
            0xFFE91E63, // Pink
            0xFF607D8B, // BlueGray
            0xFF795548, // Brown
        )

        fun randomColor(): Long = avoidColors.random()
    }
}

/** Получить ImageVector по enum. */
fun PcIcon.toImageVector(): ImageVector = when (this) {
    PcIcon.COMPUTER  -> Icons.Default.Computer
    PcIcon.MONITOR   -> Icons.Default.Monitor
    PcIcon.DESKTOP   -> Icons.Default.Dashboard
    PcIcon.SERVER    -> Icons.Default.Storage
    PcIcon.GAMING    -> Icons.Default.Gamepad
    PcIcon.WORK      -> Icons.Default.Work
    PcIcon.HOME      -> Icons.Default.Home
    PcIcon.LAPTOP    -> Icons.Default.Laptop
}
