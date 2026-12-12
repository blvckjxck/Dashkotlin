package com.dashkotlin.data

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * Доступные вкладки нижней панели навигации.
 */
enum class AppTabId(
    val defaultTitle: String,
    val defaultIcon: TabIconOption
) {
    TELEMETRY("Датчики", TabIconOption.SPEED),
    PROCESSES("Процессы", TabIconOption.LIST_ALT),
    TERMINAL("Терминал", TabIconOption.TERMINAL),
    POWER("Питание", TabIconOption.POWER)
}

/**
 * Набор иконок для кастомизации вкладок.
 */
enum class TabIconOption(val label: String) {
    SPEED("Спидометр"),
    MEMORY("Чип"),
    MONITOR("Монитор"),
    LIST_ALT("Диспетчер"),
    APPS("Задачи"),
    TERMINAL("Терминал"),
    CODE("Консоль"),
    POWER("Питание"),
    BOLT("Энергия"),
    TUNE("Параметры");

    fun toImageVector(): ImageVector = when (this) {
        SPEED -> Icons.Default.Speed
        MEMORY -> Icons.Default.Memory
        MONITOR -> Icons.Default.MonitorHeart
        LIST_ALT -> Icons.AutoMirrored.Filled.ListAlt
        APPS -> Icons.Default.Apps
        TERMINAL -> Icons.Default.Terminal
        CODE -> Icons.Default.Code
        POWER -> Icons.Default.PowerSettingsNew
        BOLT -> Icons.Default.Bolt
        TUNE -> Icons.Default.Tune
    }
}

/**
 * Настройка отдельной вкладки (порядок, заголовок, иконка, видимость).
 */
data class TabConfig(
    val id: AppTabId,
    val title: String = id.defaultTitle,
    val icon: TabIconOption = id.defaultIcon,
    val visible: Boolean = true
) {
    companion object {
        fun defaults(): List<TabConfig> = AppTabId.entries.map {
            TabConfig(
                id = it,
                title = it.defaultTitle,
                icon = it.defaultIcon,
                visible = true
            )
        }

        /**
         * Гарантирует наличие всех системных вкладок (при обновлении приложения)
         * и то, что хотя бы одна вкладка видима.
         */
        fun normalize(saved: List<TabConfig>): List<TabConfig> {
            val seen = mutableSetOf<AppTabId>()
            val merged = mutableListOf<TabConfig>()
            for (item in saved) {
                if (seen.add(item.id)) {
                    merged.add(
                        item.copy(
                            title = item.title.ifBlank { item.id.defaultTitle }
                        )
                    )
                }
            }
            for (id in AppTabId.entries) {
                if (seen.add(id)) {
                    merged.add(
                        TabConfig(
                            id = id,
                            title = id.defaultTitle,
                            icon = id.defaultIcon,
                            visible = true
                        )
                    )
                }
            }
            if (merged.none { it.visible } && merged.isNotEmpty()) {
                merged[0] = merged[0].copy(visible = true)
            }
            return merged
        }
    }
}

/**
 * Макеты горизонтального настольного режима (Desk Mode).
 */
enum class DeskLayoutStyle(val title: String, val subtitle: String) {
    CLASSIC_HUD("Классический HUD", "CPU, GPU, RAM и часы/игра в 3 колонки"),
    GAMING_HUD("Игровой HUD", "Крупный счётчик FPS, фреймтайм и компактные датчики"),
    MINIMAL_CLOCK("Часы и датчики", "Крупные настольные часы с полосой ключевых метрик"),
    SYSTEM_AND_PROCESSES("Монитор + Задачи", "Датчики слева и активные процессы справа")
}

// ─── Localized labels ─────────────────────────────────────────────────
// defaultTitle/label/title/subtitle выше хранят русские строки как значения
// по умолчанию для уже сохранённых настроек; в UI используем эти хелперы,
// чтобы при английском языке не показывались русские подписи.

fun AppTabId.titleFor(language: AppLanguage): String = when (language) {
    AppLanguage.RU -> defaultTitle
    AppLanguage.EN -> when (this) {
        AppTabId.TELEMETRY -> "Sensors"
        AppTabId.PROCESSES -> "Processes"
        AppTabId.TERMINAL -> "Terminal"
        AppTabId.POWER -> "Power"
    }
}

fun TabIconOption.labelFor(language: AppLanguage): String = when (language) {
    AppLanguage.RU -> label
    AppLanguage.EN -> when (this) {
        TabIconOption.SPEED -> "Speedometer"
        TabIconOption.MEMORY -> "Chip"
        TabIconOption.MONITOR -> "Monitor"
        TabIconOption.LIST_ALT -> "Manager"
        TabIconOption.APPS -> "Tasks"
        TabIconOption.TERMINAL -> "Terminal"
        TabIconOption.CODE -> "Console"
        TabIconOption.POWER -> "Power"
        TabIconOption.BOLT -> "Energy"
        TabIconOption.TUNE -> "Settings"
    }
}

fun DeskLayoutStyle.titleFor(language: AppLanguage): String = when (language) {
    AppLanguage.RU -> title
    AppLanguage.EN -> when (this) {
        DeskLayoutStyle.CLASSIC_HUD -> "Classic HUD"
        DeskLayoutStyle.GAMING_HUD -> "Gaming HUD"
        DeskLayoutStyle.MINIMAL_CLOCK -> "Clock & sensors"
        DeskLayoutStyle.SYSTEM_AND_PROCESSES -> "Monitor + tasks"
    }
}

fun DeskLayoutStyle.subtitleFor(language: AppLanguage): String = when (language) {
    AppLanguage.RU -> subtitle
    AppLanguage.EN -> when (this) {
        DeskLayoutStyle.CLASSIC_HUD -> "CPU, GPU, RAM and clock/game in 3 columns"
        DeskLayoutStyle.GAMING_HUD -> "Big FPS counter, frametime and compact sensors"
        DeskLayoutStyle.MINIMAL_CLOCK -> "Large desk clock with a row of key metrics"
        DeskLayoutStyle.SYSTEM_AND_PROCESSES -> "Sensors on the left, active processes on the right"
    }
}

/**
 * Заголовок вкладки для отображения: если пользователь не менял название
 * (оно равно дефолтному на любом языке), показываем дефолт текущего языка.
 */
fun TabConfig.displayTitle(language: AppLanguage): String =
    if (title == id.defaultTitle || title == id.titleFor(AppLanguage.EN)) {
        id.titleFor(language)
    } else {
        title
    }

fun TabConfig.isDefaultTitle(): Boolean =
    title == id.defaultTitle || title == id.titleFor(AppLanguage.EN)

/**
 * Настройки настольного режима.
 */
data class DeskModeSettings(
    val layoutStyle: DeskLayoutStyle = DeskLayoutStyle.CLASSIC_HUD,
    val oledPureBlack: Boolean = true,
    val autoEnterOnLandscape: Boolean = false,
    val keepScreenOn: Boolean = true,
    val showSeconds: Boolean = true
)
