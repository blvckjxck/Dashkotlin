package com.dashkotlin.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewQuilt
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import com.dashkotlin.ui.theme.MonoFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dashkotlin.data.*
import com.dashkotlin.ui.theme.loadColor
import com.dashkotlin.ui.theme.tempColor
import com.dashkotlin.viewmodel.ConnectionState
import com.dashkotlin.viewmodel.TelemetryViewModel
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun DeskModeScreen(
    viewModel: TelemetryViewModel,
    profiles: List<PcProfile>,
    currentProfile: PcProfile?,
    connectionState: ConnectionState,
    telemetry: TelemetryData,
    cpuTempHistory: List<Float>,
    gpuTempHistory: List<Float>,
    gpuLoadHistory: List<Float>,
    ramHistory: List<Float>,
    deskSettings: DeskModeSettings,
    onExitDeskMode: () -> Unit
) {
    val s = LocalAppStrings.current
    var controlsVisible by remember { mutableStateOf(true) }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var currentTime by remember { mutableStateOf(LocalDateTime.now()) }

    val processes by viewModel.selectedProcesses.collectAsState()
    var confirmKillProc by remember { mutableStateOf<ProcessInfo?>(null) }

    // Live clock ticker
    LaunchedEffect(Unit) {
        while (true) {
            currentTime = LocalDateTime.now()
            delay(1000)
        }
    }

    // Poll processes when SYSTEM_AND_PROCESSES layout is active
    LaunchedEffect(deskSettings.layoutStyle, connectionState, currentProfile?.id) {
        if (deskSettings.layoutStyle == DeskLayoutStyle.SYSTEM_AND_PROCESSES &&
            connectionState == ConnectionState.CONNECTED
        ) {
            while (true) {
                viewModel.requestProcesses(showLoader = false)
                delay(3000)
            }
        }
    }

    val bgColor = if (deskSettings.oledPureBlack) Color(0xFF000000) else Color(0xFF0B0E14)
    val panelColor = if (deskSettings.oledPureBlack) Color(0xFF0D1017) else Color(0xFF141923)
    val accentColor = currentProfile?.let { Color(it.accentColor) } ?: MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                controlsVisible = !controlsVisible
            }
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Overlay Strip
            AnimatedVisibility(
                visible = controlsVisible,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                DeskTopStrip(
                    profiles = profiles,
                    currentProfile = currentProfile,
                    connectionState = connectionState,
                    telemetry = telemetry,
                    deskSettings = deskSettings,
                    panelColor = panelColor,
                    accentColor = accentColor,
                    onCyclePc = {
                        if (profiles.size > 1 && currentProfile != null) {
                            val idx = profiles.indexOfFirst { it.id == currentProfile.id }
                            val next = profiles[(idx + 1) % profiles.size]
                            viewModel.selectProfile(next.id, autoConnect = true)
                        }
                    },
                    onCycleLayout = { viewModel.cycleDeskLayout() },
                    onOpenSettings = { showSettingsDialog = true },
                    onExit = onExitDeskMode
                )
            }

            if (controlsVisible) {
                Spacer(Modifier.height(8.dp))
            }

            // Main Desk HUD Content
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (currentProfile == null) {
                    DeskEmptyState(
                        title = s.noPcsTitle,
                        subtitle = s.deskNoPcsSubtitle,
                        panelColor = panelColor,
                        onExit = onExitDeskMode
                    )
                } else if (connectionState != ConnectionState.CONNECTED) {
                    DeskDisconnectedState(
                        profile = currentProfile,
                        connectionState = connectionState,
                        currentTime = currentTime,
                        showSeconds = deskSettings.showSeconds,
                        panelColor = panelColor,
                        accentColor = accentColor,
                        onConnect = { viewModel.connectPc(currentProfile.id) },
                        onWakeOnLan = { viewModel.sendWakeOnLan(currentProfile.id) },
                        onExit = onExitDeskMode
                    )
                } else {
                    when (deskSettings.layoutStyle) {
                        DeskLayoutStyle.CLASSIC_HUD -> ClassicDeskHud(
                            telemetry = telemetry,
                            cpuTempHistory = cpuTempHistory,
                            gpuTempHistory = gpuTempHistory,
                            ramHistory = ramHistory,
                            currentTime = currentTime,
                            showSeconds = deskSettings.showSeconds,
                            panelColor = panelColor,
                            accentColor = accentColor
                        )
                        DeskLayoutStyle.GAMING_HUD -> GamingDeskHud(
                            telemetry = telemetry,
                            cpuTempHistory = cpuTempHistory,
                            gpuTempHistory = gpuTempHistory,
                            currentTime = currentTime,
                            showSeconds = deskSettings.showSeconds,
                            panelColor = panelColor,
                            accentColor = accentColor
                        )
                        DeskLayoutStyle.MINIMAL_CLOCK -> MinimalClockDeskHud(
                            telemetry = telemetry,
                            profile = currentProfile,
                            currentTime = currentTime,
                            showSeconds = deskSettings.showSeconds,
                            panelColor = panelColor,
                            accentColor = accentColor
                        )
                        DeskLayoutStyle.SYSTEM_AND_PROCESSES -> SystemAndProcessesDeskHud(
                            telemetry = telemetry,
                            processes = processes,
                            currentTime = currentTime,
                            showSeconds = deskSettings.showSeconds,
                            panelColor = panelColor,
                            accentColor = accentColor,
                            onKillRequest = { confirmKillProc = it }
                        )
                    }
                }
            }
        }
    }

    // Kill Process Confirmation in Desk Mode
    confirmKillProc?.let { proc ->
        AlertDialog(
            onDismissRequest = { confirmKillProc = null },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(s.killProcessTitle) },
            text = {
                Text("${proc.title.ifBlank { proc.name }} (${proc.name}, PID ${proc.pid})")
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.killProcess(proc.pid)
                        confirmKillProc = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(s.kill)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmKillProc = null }) {
                    Text(s.cancel)
                }
            }
        )
    }

    // Desk Settings Dialog
    if (showSettingsDialog) {
        DeskSettingsDialog(
            settings = deskSettings,
            onDismiss = { showSettingsDialog = false },
            onUpdate = { updated ->
                viewModel.updateDeskSettings(updated)
            },
            onSelectLanguage = { language ->
                viewModel.setUiLanguage(language)
            }
        )
    }
}

// ──────────────────── Top Strip ──────────────────────────────────────

@Composable
private fun DeskTopStrip(
    profiles: List<PcProfile>,
    currentProfile: PcProfile?,
    connectionState: ConnectionState,
    telemetry: TelemetryData,
    deskSettings: DeskModeSettings,
    panelColor: Color,
    accentColor: Color,
    onCyclePc: () -> Unit,
    onCycleLayout: () -> Unit,
    onOpenSettings: () -> Unit,
    onExit: () -> Unit
) {
    val s = LocalAppStrings.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: PC Badge & Game indicator
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (currentProfile != null) {
                Surface(
                    onClick = onCyclePc,
                    shape = RoundedCornerShape(20.dp),
                    color = panelColor,
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when (connectionState) {
                                        ConnectionState.CONNECTED -> Color(0xFF4CAF50)
                                        ConnectionState.CONNECTING -> Color(0xFFFFC107)
                                        ConnectionState.DISCONNECTED -> Color(0xFFEF5350)
                                    }
                                )
                        )
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            imageVector = currentProfile.icon.toImageVector(),
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = currentProfile.name,
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (profiles.size > 1) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Default.SwapHoriz,
                                contentDescription = s.switchPcDesc,
                                tint = Color.White.copy(alpha = 0.55f),
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
            }

            if (connectionState == ConnectionState.CONNECTED && telemetry.game.active) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFF4CAF50).copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, Color(0xFF4CAF50).copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Gamepad,
                            contentDescription = null,
                            tint = Color(0xFF66BB6A),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = telemetry.game.name.ifBlank { telemetry.game.process },
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF81C784),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Right: Layout Switcher, Settings, Exit
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = onCycleLayout,
                shape = RoundedCornerShape(20.dp),
                color = panelColor,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ViewQuilt,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = deskSettings.layoutStyle.titleFor(s.language),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.9f),
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Surface(
                onClick = onOpenSettings,
                shape = CircleShape,
                color = panelColor,
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
            ) {
                Box(modifier = Modifier.padding(7.dp)) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = s.deskModeSettings,
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Surface(
                onClick = onExit,
                shape = RoundedCornerShape(20.dp),
                color = Color(0xFFEF5350).copy(alpha = 0.16f),
                border = BorderStroke(1.dp, Color(0xFFEF5350).copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.FullscreenExit,
                        contentDescription = s.exit,
                        tint = Color(0xFFEF5350),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = s.exit,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFEF5350),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

// ──────────────────── Layout 1: Classic 3-Column HUD ─────────────────

@Composable
private fun ClassicDeskHud(
    telemetry: TelemetryData,
    cpuTempHistory: List<Float>,
    gpuTempHistory: List<Float>,
    ramHistory: List<Float>,
    currentTime: LocalDateTime,
    showSeconds: Boolean,
    panelColor: Color,
    accentColor: Color
) {
    val s = LocalAppStrings.current
    val avgCpuLoad = remember(telemetry.cpu.cores) {
        val loads = telemetry.cpu.cores.mapNotNull { it.load }
        if (loads.isNotEmpty()) loads.average().toFloat() else null
    }

    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. CPU Column
        DeskCard(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            panelColor = panelColor,
            borderColor = tempColor(telemetry.cpu.temperature).copy(alpha = 0.3f)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "CPU",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = telemetry.cpu.name.ifBlank { s.cpuFallbackName },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.5f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.Default.Memory,
                    contentDescription = null,
                    tint = tempColor(telemetry.cpu.temperature),
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                RadialGauge(
                    value = telemetry.cpu.temperature ?: 0f,
                    maxValue = 100f,
                    centerText = telemetry.cpu.temperature?.let { "%.0f°".format(it) } ?: "—",
                    subText = telemetry.cpu.frequency?.let {
                        if (it >= 1000f) "%.2f GHz".format(it / 1000f) else "%.0f MHz".format(it)
                    } ?: "— MHz",
                    accentColor = tempColor(telemetry.cpu.temperature),
                    size = 128.dp
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = s.fmt(s.threadsCount, telemetry.cpu.cores.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.55f)
                )
                Text(
                    text = avgCpuLoad?.let { s.fmt(s.cpuLoadLabel, "%.0f%%".format(it)) } ?: s.fmt(s.cpuLoadLabel, "—"),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = loadColor(avgCpuLoad)
                )
            }

            Spacer(Modifier.height(6.dp))

            DeskMiniSparkline(
                data = cpuTempHistory,
                lineColor = tempColor(telemetry.cpu.temperature),
                minValue = 20f,
                maxValue = 100f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
            )
        }

        // 2. GPU Column
        DeskCard(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            panelColor = panelColor,
            borderColor = tempColor(telemetry.gpu.temperature).copy(alpha = 0.3f)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "GPU",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = telemetry.gpu.name.ifBlank { s.gpuFallbackName },
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.5f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = telemetry.gpu.usagePercent?.let { "%.0f%%".format(it) } ?: "—%",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    fontFamily = MonoFontFamily,
                    color = loadColor(telemetry.gpu.usagePercent)
                )
            }

            Spacer(Modifier.height(6.dp))

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                RadialGauge(
                    value = telemetry.gpu.temperature ?: 0f,
                    maxValue = 100f,
                    centerText = telemetry.gpu.temperature?.let { "%.0f°".format(it) } ?: "—",
                    subText = buildString {
                        telemetry.gpu.hotspotTemperature?.let { append("HS ${it.toInt()}°") }
                        if (telemetry.gpu.hotspotTemperature != null && telemetry.gpu.vramTemperature != null) {
                            append(" • ")
                        }
                        telemetry.gpu.vramTemperature?.let { append("Mem ${it.toInt()}°") }
                    }.ifBlank { "Core Temp" },
                    accentColor = tempColor(telemetry.gpu.temperature),
                    size = 128.dp
                )
            }

            val usedMb = telemetry.gpu.vramUsedMb
            val totalMb = telemetry.gpu.vramTotalMb
            if (usedMb != null && totalMb != null && totalMb > 0f) {
                val pct = (usedMb / totalMb * 100f).coerceIn(0f, 100f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "VRAM",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.55f)
                    )
                    Text(
                        text = "%.1f / %.1f GB".format(usedMb / 1024f, totalMb / 1024f),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = loadColor(pct)
                    )
                }
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { pct / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = loadColor(pct),
                    trackColor = Color.White.copy(alpha = 0.1f)
                )
                Spacer(Modifier.height(6.dp))
            }

            DeskMiniSparkline(
                data = gpuTempHistory,
                lineColor = tempColor(telemetry.gpu.temperature),
                minValue = 20f,
                maxValue = 100f,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
            )
        }

        // 3. RAM + Game / Clock Column
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Top: RAM
            DeskCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                panelColor = panelColor,
                borderColor = loadColor(telemetry.ram.usagePercent).copy(alpha = 0.25f)
            ) {
                val used = telemetry.ram.usedGb ?: 0f
                val total = telemetry.ram.totalGb ?: 0f
                val pct = telemetry.ram.usagePercent ?: 0f

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "RAM",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "%.0f%%".format(pct),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        fontFamily = MonoFontFamily,
                        color = loadColor(pct)
                    )
                }

                Spacer(Modifier.height(4.dp))
                Text(
                    text = "%.1f / %.1f GB".format(used, total),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = MonoFontFamily,
                    color = Color.White.copy(alpha = 0.75f)
                )
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = loadColor(pct),
                    trackColor = Color.White.copy(alpha = 0.1f)
                )
                Spacer(Modifier.weight(1f))
                DeskMiniSparkline(
                    data = ramHistory,
                    lineColor = loadColor(pct),
                    minValue = 0f,
                    maxValue = 100f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                )
            }

            // Bottom: Active Game FPS OR Desk Clock
            DeskCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                panelColor = panelColor,
                borderColor = if (telemetry.game.active) Color(0xFF4CAF50).copy(alpha = 0.45f)
                else accentColor.copy(alpha = 0.25f)
            ) {
                if (telemetry.game.active) {
                    val fps = telemetry.game.fps ?: 0f
                    val fpsColor = when {
                        fps >= 60f -> Color(0xFF4CAF50)
                        fps >= 30f -> Color(0xFFFFC107)
                        else -> Color(0xFFEF5350)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = telemetry.game.name.ifBlank { "FPS" },
                            style = MaterialTheme.typography.labelMedium.copy(fontSize = 13.sp),
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF81C784),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = telemetry.game.frametimeMs?.let { "%.1f ms".format(it) } ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = Color.White.copy(alpha = 0.7f)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = telemetry.game.fps?.let { "%.0f".format(it) } ?: "—",
                                fontSize = 44.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = MonoFontFamily,
                                color = fpsColor
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "FPS",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = fpsColor,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "1% Low: ${telemetry.game.fps1PercentLow?.toInt() ?: "—"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = Color(0xFFFFB74D)
                        )
                        Text(
                            text = "0.1% Low: ${telemetry.game.fps01PercentLow?.toInt() ?: "—"}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = Color(0xFFEF5350)
                        )
                    }
                } else {
                    DeskClockBlock(
                        currentTime = currentTime,
                        showSeconds = showSeconds,
                        accentColor = accentColor,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

// ──────────────────── Layout 2: Gaming HUD ───────────────────────────

@Composable
private fun GamingDeskHud(
    telemetry: TelemetryData,
    cpuTempHistory: List<Float>,
    gpuTempHistory: List<Float>,
    currentTime: LocalDateTime,
    showSeconds: Boolean,
    panelColor: Color,
    accentColor: Color
) {
    val s = LocalAppStrings.current
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Left Hero: FPS + Sparkline (or Clock if idle)
        DeskCard(
            modifier = Modifier
                .weight(1.25f)
                .fillMaxHeight(),
            panelColor = panelColor,
            borderColor = if (telemetry.game.active) Color(0xFF4CAF50).copy(alpha = 0.45f)
            else accentColor.copy(alpha = 0.25f)
        ) {
            if (telemetry.game.active) {
                val fps = telemetry.game.fps ?: 0f
                val fpsColor = when {
                    fps >= 60f -> Color(0xFF4CAF50)
                    fps >= 30f -> Color(0xFFFFC107)
                    else -> Color(0xFFEF5350)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = s.gamingMonitor,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF81C784),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = telemetry.game.name.ifBlank { telemetry.game.process },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White.copy(alpha = 0.06f)
                    ) {
                        Text(
                            text = telemetry.game.frametimeMs?.let { "%.1f ms".format(it) } ?: "— ms",
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF29B6F6),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = telemetry.game.fps?.let { "%.0f".format(it) } ?: "—",
                            fontSize = 68.sp,
                            fontWeight = FontWeight.ExtraBold,
                            fontFamily = MonoFontFamily,
                            color = fpsColor,
                            lineHeight = 68.sp
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "FPS",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            color = fpsColor,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "1% Low: ${telemetry.game.fps1PercentLow?.toInt() ?: "—"}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFFFB74D)
                        )
                        Text(
                            text = "0.1% Low: ${telemetry.game.fps01PercentLow?.toInt() ?: "—"}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFEF5350)
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                DeskMiniSparkline(
                    data = telemetry.game.fpsHistory,
                    lineColor = fpsColor,
                    minValue = 0f,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    DeskClockBlock(
                        currentTime = currentTime,
                        showSeconds = showSeconds,
                        accentColor = accentColor,
                        large = true,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color.White.copy(alpha = 0.05f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Gamepad,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.45f),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = s.gameWaitingDesk,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.55f)
                            )
                        }
                    }
                }
            }
        }

        // Right Column: Compact CPU, GPU, RAM
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CompactDeskSensorTile(
                title = "CPU",
                subtitle = telemetry.cpu.frequency?.let { "%.2f GHz".format(it / 1000f) } ?: "—",
                primaryValue = telemetry.cpu.temperature?.let { "%.1f°C".format(it) } ?: "—",
                primaryColor = tempColor(telemetry.cpu.temperature),
                history = cpuTempHistory,
                panelColor = panelColor,
                modifier = Modifier.weight(1f)
            )

            CompactDeskSensorTile(
                title = "GPU",
                subtitle = "Load ${telemetry.gpu.usagePercent?.toInt() ?: 0}% • VRAM ${
                    telemetry.gpu.vramUsedMb?.let { "%.1fG".format(it / 1024f) } ?: "—"
                }",
                primaryValue = telemetry.gpu.temperature?.let { "%.1f°C".format(it) } ?: "—",
                primaryColor = tempColor(telemetry.gpu.temperature),
                history = gpuTempHistory,
                panelColor = panelColor,
                modifier = Modifier.weight(1f)
            )

            DeskCard(
                modifier = Modifier
                    .weight(0.75f)
                    .fillMaxWidth(),
                panelColor = panelColor,
                borderColor = loadColor(telemetry.ram.usagePercent).copy(alpha = 0.25f)
            ) {
                val pct = telemetry.ram.usagePercent ?: 0f
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("RAM", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(
                        text = "%.1f / %.1f GB (%.0f%%)".format(
                            telemetry.ram.usedGb ?: 0f,
                            telemetry.ram.totalGb ?: 0f,
                            pct
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = loadColor(pct)
                    )
                }
                Spacer(Modifier.weight(1f))
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = loadColor(pct),
                    trackColor = Color.White.copy(alpha = 0.1f)
                )
            }
        }
    }
}

// ──────────────────── Layout 3: Minimal OLED Clock ───────────────────

@Composable
private fun MinimalClockDeskHud(
    telemetry: TelemetryData,
    profile: PcProfile,
    currentTime: LocalDateTime,
    showSeconds: Boolean,
    panelColor: Color,
    accentColor: Color
) {
    val s = LocalAppStrings.current
    val timePattern = if (showSeconds) "HH:mm:ss" else "HH:mm"
    val timeStr = currentTime.format(DateTimeFormatter.ofPattern(timePattern))
    val dateStr = currentTime.format(
        DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", s.locale)
    ).replaceFirstChar { it.uppercase() }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(4.dp))

        // Giant Digital Clock
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = timeStr,
                fontSize = 86.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = MonoFontFamily,
                color = Color.White,
                letterSpacing = 2.sp
            )
            Text(
                text = dateStr,
                style = MaterialTheme.typography.titleMedium,
                color = accentColor.copy(alpha = 0.9f),
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${profile.name} • ${profile.shortIp}",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.4f),
                fontFamily = MonoFontFamily
            )
        }

        // Bottom Telemetry Pills
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricPill(
                label = "CPU",
                value = telemetry.cpu.temperature?.let { "%.0f°C".format(it) } ?: "—",
                subValue = telemetry.cpu.frequency?.let { "%.2f GHz".format(it / 1000f) } ?: "—",
                valueColor = tempColor(telemetry.cpu.temperature),
                panelColor = panelColor,
                modifier = Modifier.weight(1f)
            )
            MetricPill(
                label = "GPU",
                value = telemetry.gpu.temperature?.let { "%.0f°C".format(it) } ?: "—",
                subValue = telemetry.gpu.usagePercent?.let { "Load %.0f%%".format(it) } ?: "—",
                valueColor = tempColor(telemetry.gpu.temperature),
                panelColor = panelColor,
                modifier = Modifier.weight(1f)
            )
            MetricPill(
                label = "RAM",
                value = telemetry.ram.usagePercent?.let { "%.0f%%".format(it) } ?: "—",
                subValue = "%.1f / %.1f GB".format(telemetry.ram.usedGb ?: 0f, telemetry.ram.totalGb ?: 0f),
                valueColor = loadColor(telemetry.ram.usagePercent),
                panelColor = panelColor,
                modifier = Modifier.weight(1f)
            )
            if (telemetry.game.active) {
                val fps = telemetry.game.fps ?: 0f
                MetricPill(
                    label = telemetry.game.name.ifBlank { "FPS" },
                    value = "${fps.toInt()} FPS",
                    subValue = telemetry.game.frametimeMs?.let { "%.1f ms".format(it) } ?: "—",
                    valueColor = Color(0xFF4CAF50),
                    panelColor = panelColor,
                    modifier = Modifier.weight(1f)
                )
            } else {
                val vramPct = telemetry.gpu.vramUsagePercent
                MetricPill(
                    label = "VRAM",
                    value = telemetry.gpu.vramUsedMb?.let { "%.1f GB".format(it / 1024f) } ?: "—",
                    subValue = telemetry.gpu.vramTotalMb?.let { s.fmt(s.ofGb, it / 1024f) } ?: "—",
                    valueColor = loadColor(vramPct),
                    panelColor = panelColor,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ──────────────────── Layout 4: System + Processes ───────────────────

@Composable
private fun SystemAndProcessesDeskHud(
    telemetry: TelemetryData,
    processes: List<ProcessInfo>,
    currentTime: LocalDateTime,
    showSeconds: Boolean,
    panelColor: Color,
    accentColor: Color,
    onKillRequest: (ProcessInfo) -> Unit
) {
    val s = LocalAppStrings.current
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Left: Hardware & Clock Summary
        Column(
            modifier = Modifier
                .weight(0.95f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DeskCard(
                modifier = Modifier.fillMaxWidth(),
                panelColor = panelColor,
                borderColor = accentColor.copy(alpha = 0.25f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val timePattern = if (showSeconds) "HH:mm:ss" else "HH:mm"
                    Text(
                        text = currentTime.format(DateTimeFormatter.ofPattern(timePattern)),
                        style = MaterialTheme.typography.headlineMedium,
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    if (telemetry.game.active) {
                        Text(
                            text = "${telemetry.game.fps?.toInt() ?: "--"} FPS",
                            style = MaterialTheme.typography.titleLarge,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF4CAF50)
                        )
                    } else {
                        Text(
                            text = currentTime.format(DateTimeFormatter.ofPattern("d MMM", s.locale)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = accentColor
                        )
                    }
                }
            }

            DeskCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                panelColor = panelColor,
                borderColor = tempColor(telemetry.cpu.temperature).copy(alpha = 0.25f)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("CPU", style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp), color = Color.White.copy(alpha = 0.6f))
                        Text(
                            text = telemetry.cpu.temperature?.let { "%.1f°C".format(it) } ?: "—",
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = tempColor(telemetry.cpu.temperature)
                        )
                    }
                    Text(
                        text = telemetry.cpu.frequency?.let { "%.2f GHz".format(it / 1000f) } ?: "—",
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = MonoFontFamily,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }

            DeskCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                panelColor = panelColor,
                borderColor = tempColor(telemetry.gpu.temperature).copy(alpha = 0.25f)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("GPU", style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp), color = Color.White.copy(alpha = 0.6f))
                        Text(
                            text = telemetry.gpu.temperature?.let { "%.1f°C".format(it) } ?: "—",
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = tempColor(telemetry.gpu.temperature)
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = telemetry.gpu.usagePercent?.let { "%.0f%%".format(it) } ?: "—",
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = loadColor(telemetry.gpu.usagePercent)
                        )
                        Text(
                            text = telemetry.gpu.vramUsedMb?.let { "VRAM %.1fG".format(it / 1024f) } ?: "",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = MonoFontFamily,
                            color = Color.White.copy(alpha = 0.55f)
                        )
                    }
                }
            }

            DeskCard(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                panelColor = panelColor,
                borderColor = loadColor(telemetry.ram.usagePercent).copy(alpha = 0.25f)
            ) {
                val pct = telemetry.ram.usagePercent ?: 0f
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("RAM", style = MaterialTheme.typography.labelMedium.copy(fontSize = 14.sp), color = Color.White.copy(alpha = 0.6f))
                        Text(
                            text = "%.0f%%".format(pct),
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = MonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = loadColor(pct)
                        )
                    }
                    Text(
                        text = "%.1f / %.1f GB".format(telemetry.ram.usedGb ?: 0f, telemetry.ram.totalGb ?: 0f),
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = MonoFontFamily,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                }
            }
        }

        // Right: Active Processes List
        DeskCard(
            modifier = Modifier
                .weight(1.25f)
                .fillMaxHeight(),
            panelColor = panelColor,
            borderColor = Color.White.copy(alpha = 0.1f)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = s.fmt(s.activeProcessesCount, processes.size),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = "RAM / CPU",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.5f),
                    fontFamily = MonoFontFamily
                )
            }

            Spacer(Modifier.height(8.dp))

            if (processes.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = s.fetchingProcesses,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.5f)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    items(processes.take(30), key = { it.pid }) { proc ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = Color.White.copy(alpha = if (proc.hasWindow) 0.07f else 0.03f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (proc.hasWindow) accentColor else Color.Gray.copy(alpha = 0.5f))
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = proc.title.ifBlank { proc.name },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White,
                                    fontWeight = if (proc.hasWindow) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = formatProcessMemory(proc.memoryMb),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = MonoFontFamily,
                                    color = Color.White.copy(alpha = 0.85f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "%.1f%%".format(proc.cpuPercent),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = MonoFontFamily,
                                    color = if (proc.cpuPercent >= 5f) loadColor(proc.cpuPercent) else Color.White.copy(alpha = 0.5f),
                                    modifier = Modifier.width(42.dp)
                                )
                                IconButton(
                                    onClick = { onKillRequest(proc) },
                                    modifier = Modifier.size(26.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = s.kill,
                                        tint = Color(0xFFEF5350).copy(alpha = 0.85f),
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ──────────────────── Reusable Desk Components ───────────────────────

@Composable
private fun DeskCard(
    modifier: Modifier = Modifier,
    panelColor: Color,
    borderColor: Color = Color.White.copy(alpha = 0.1f),
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = panelColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            content = content
        )
    }
}

@Composable
private fun RadialGauge(
    value: Float,
    maxValue: Float,
    centerText: String,
    subText: String,
    accentColor: Color,
    size: Dp = 128.dp
) {
    val targetFraction = (value / maxValue).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 450),
        label = "gauge_sweep"
    )

    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 11.dp.toPx()
            val startAngle = 145f
            val totalSweep = 250f

            drawArc(
                color = Color.White.copy(alpha = 0.08f),
                startAngle = startAngle,
                sweepAngle = totalSweep,
                useCenter = false,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            drawArc(
                color = accentColor,
                startAngle = startAngle,
                sweepAngle = totalSweep * animatedFraction,
                useCenter = false,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = centerText,
                fontSize = 30.sp,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = MonoFontFamily,
                color = accentColor
            )
            Text(
                text = subText,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFontFamily,
                color = Color.White.copy(alpha = 0.65f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DeskMiniSparkline(
    data: List<Float>,
    lineColor: Color,
    minValue: Float? = null,
    maxValue: Float? = null,
    modifier: Modifier = Modifier
) {
    val s = LocalAppStrings.current
    if (data.size < 2) {
        Box(
            modifier = modifier
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.03f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = s.collectingData,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.3f)
            )
        }
        return
    }

    Canvas(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.White.copy(alpha = 0.03f))
    ) {
        val w = size.width
        val h = size.height
        val padY = 4f
        val dMin = minValue ?: (data.minOrNull() ?: 0f)
        val dMax = maxValue ?: ((data.maxOrNull() ?: 100f) + 1f)
        val range = (dMax - dMin).coerceAtLeast(1f)
        val stepX = w / (data.size - 1).toFloat()

        val linePath = Path()
        val fillPath = Path()
        fillPath.moveTo(0f, h)

        data.forEachIndexed { i, v ->
            val x = i * stepX
            val norm = ((v - dMin) / range).coerceIn(0f, 1f)
            val y = h - padY - (norm * (h - padY * 2))
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
                startY = 0f,
                endY = h
            )
        )
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

@Composable
private fun DeskClockBlock(
    currentTime: LocalDateTime,
    showSeconds: Boolean,
    accentColor: Color,
    large: Boolean = false,
    modifier: Modifier = Modifier
) {
    val s = LocalAppStrings.current
    val timePattern = if (showSeconds) "HH:mm:ss" else "HH:mm"
    val timeStr = currentTime.format(DateTimeFormatter.ofPattern(timePattern))
    val dateStr = currentTime.format(
        DateTimeFormatter.ofPattern("EEE, d MMM", s.locale)
    ).replaceFirstChar { it.uppercase() }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start
    ) {
        Text(
            text = timeStr,
            fontSize = if (large) 56.sp else 36.sp,
            fontWeight = FontWeight.ExtraBold,
            fontFamily = MonoFontFamily,
            color = Color.White
        )
        Text(
            text = dateStr,
            style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            color = accentColor,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun CompactDeskSensorTile(
    title: String,
    subtitle: String,
    primaryValue: String,
    primaryColor: Color,
    history: List<Float>,
    panelColor: Color,
    modifier: Modifier = Modifier
) {
    DeskCard(
        modifier = modifier.fillMaxWidth(),
        panelColor = panelColor,
        borderColor = primaryColor.copy(alpha = 0.25f)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = MonoFontFamily,
                    color = Color.White.copy(alpha = 0.6f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = primaryValue,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = MonoFontFamily,
                color = primaryColor
            )
        }
        Spacer(Modifier.height(6.dp))
        DeskMiniSparkline(
            data = history,
            lineColor = primaryColor,
            minValue = 20f,
            maxValue = 100f,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        )
    }
}

@Composable
private fun MetricPill(
    label: String,
    value: String,
    subValue: String,
    valueColor: Color,
    panelColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = panelColor,
        border = BorderStroke(1.dp, valueColor.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                fontFamily = MonoFontFamily,
                color = valueColor,
                maxLines = 1
            )
            Text(
                text = subValue,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = MonoFontFamily,
                color = Color.White.copy(alpha = 0.6f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DeskDisconnectedState(
    profile: PcProfile,
    connectionState: ConnectionState,
    currentTime: LocalDateTime,
    showSeconds: Boolean,
    panelColor: Color,
    accentColor: Color,
    onConnect: () -> Unit,
    onWakeOnLan: () -> Unit,
    onExit: () -> Unit
) {
    val s = LocalAppStrings.current
    Row(
        modifier = Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        DeskCard(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            panelColor = panelColor,
            borderColor = accentColor.copy(alpha = 0.25f)
        ) {
            DeskClockBlock(
                currentTime = currentTime,
                showSeconds = showSeconds,
                accentColor = accentColor,
                large = true,
                modifier = Modifier.fillMaxSize()
            )
        }

        DeskCard(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            panelColor = panelColor,
            borderColor = Color.White.copy(alpha = 0.1f)
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = profile.icon.toImageVector(),
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(40.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = if (connectionState == ConnectionState.CONNECTING) s.fmt(s.connectingToPc, profile.shortIp)
                    else s.fmt(s.noConnectionToPc, profile.shortIp),
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.6f)
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onConnect) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(s.connect)
                    }
                    FilledTonalButton(onClick = onWakeOnLan) {
                        Icon(Icons.Default.SettingsPower, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("WoL")
                    }
                    OutlinedButton(onClick = onExit) {
                        Text(s.exit)
                    }
                }
            }
        }
    }
}

@Composable
private fun DeskEmptyState(
    title: String,
    subtitle: String,
    panelColor: Color,
    onExit: () -> Unit
) {
    val s = LocalAppStrings.current
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = panelColor,
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.12f))
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleLarge, color = Color.White, fontWeight = FontWeight.Bold)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.6f))
                Button(onClick = onExit) {
                    Text(s.back)
                }
            }
        }
    }
}

// ──────────────────── Desk Settings Dialog ───────────────────────────

@Composable
private fun DeskSettingsDialog(
    settings: DeskModeSettings,
    onDismiss: () -> Unit,
    onUpdate: (DeskModeSettings) -> Unit,
    onSelectLanguage: (AppLanguage) -> Unit
) {
    val s = LocalAppStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.DesktopWindows,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text(s.deskModeSettings, fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = s.deskLayoutLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )
                DeskLayoutStyle.entries.forEach { style ->
                    val chosen = settings.layoutStyle == style
                    Surface(
                        onClick = { onUpdate(settings.copy(layoutStyle = style)) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        border = if (chosen) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = chosen,
                                onClick = { onUpdate(settings.copy(layoutStyle = style)) }
                            )
                            Spacer(Modifier.width(6.dp))
                            Column {
                                Text(style.titleFor(s.language), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    style.subtitleFor(s.language),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                DeskSwitchRow(
                    title = s.oledTitle,
                    subtitle = s.oledSubtitle,
                    checked = settings.oledPureBlack,
                    onCheckedChange = { onUpdate(settings.copy(oledPureBlack = it)) }
                )

                DeskSwitchRow(
                    title = s.keepScreenTitle,
                    subtitle = s.keepScreenSubtitle,
                    checked = settings.keepScreenOn,
                    onCheckedChange = { onUpdate(settings.copy(keepScreenOn = it)) }
                )

                DeskSwitchRow(
                    title = s.showSecondsTitle,
                    subtitle = s.showSecondsSubtitle,
                    checked = settings.showSeconds,
                    onCheckedChange = { onUpdate(settings.copy(showSeconds = it)) }
                )

                DeskSwitchRow(
                    title = s.autoFlipTitle,
                    subtitle = s.autoFlipSubtitle,
                    checked = settings.autoEnterOnLandscape,
                    onCheckedChange = { onUpdate(settings.copy(autoEnterOnLandscape = it)) }
                )

                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                Text(
                    text = s.languageLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
                )
                AppLanguage.entries.forEach { language ->
                    val chosen = s.language == language
                    Surface(
                        onClick = { onSelectLanguage(language) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (chosen) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        border = if (chosen) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = chosen,
                                onClick = { onSelectLanguage(language) }
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                language.nativeName,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(s.done)
            }
        }
    )
}

@Composable
private fun DeskSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
