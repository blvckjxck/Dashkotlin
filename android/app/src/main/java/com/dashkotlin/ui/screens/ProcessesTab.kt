package com.dashkotlin.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dashkotlin.data.PcProfile
import com.dashkotlin.data.ProcessInfo
import com.dashkotlin.data.TelemetryData
import com.dashkotlin.data.toImageVector
import com.dashkotlin.ui.theme.loadColor
import com.dashkotlin.viewmodel.TelemetryViewModel
import kotlinx.coroutines.delay

private enum class ProcessFilter(val label: String) {
    ALL("Все"),
    APPS("Приложения"),
    BACKGROUND("Фоновые")
}

private enum class ProcessSort(val label: String) {
    MEMORY("Память"),
    CPU("CPU %"),
    NAME("Имя")
}

private val PROTECTED_PROCESS_NAMES = setOf(
    "system", "smss.exe", "csrss.exe", "wininit.exe", "services.exe",
    "lsass.exe", "svchost.exe", "winlogon.exe", "dwm.exe",
    "explorer.exe", "dashkotlinserver.exe"
)

@Composable
fun ProcessesTab(
    viewModel: TelemetryViewModel,
    telemetry: TelemetryData,
    currentProfile: PcProfile? = null
) {
    val processes by viewModel.selectedProcesses.collectAsState()
    val isLoading by viewModel.isLoadingProcesses.collectAsState()

    var searchQuery by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(ProcessFilter.ALL) }
    var sortBy by remember { mutableStateOf(ProcessSort.MEMORY) }
    var autoRefresh by remember { mutableStateOf(true) }
    var confirmKillProc by remember { mutableStateOf<ProcessInfo?>(null) }

    // Fetch processes immediately and periodically while on this tab
    LaunchedEffect(currentProfile?.id, autoRefresh) {
        viewModel.requestProcesses(showLoader = processes.isEmpty())
        if (autoRefresh) {
            while (true) {
                delay(3000)
                viewModel.requestProcesses(showLoader = false)
            }
        }
    }

    val filteredProcesses = remember(processes, searchQuery, filter, sortBy) {
        val q = searchQuery.trim().lowercase()
        processes
            .asSequence()
            .filter { proc ->
                when (filter) {
                    ProcessFilter.ALL -> true
                    ProcessFilter.APPS -> proc.hasWindow
                    ProcessFilter.BACKGROUND -> !proc.hasWindow
                }
            }
            .filter { proc ->
                if (q.isEmpty()) true
                else proc.name.lowercase().contains(q) ||
                    proc.title.lowercase().contains(q) ||
                    proc.pid.toString().contains(q)
            }
            .sortedWith(
                when (sortBy) {
                    ProcessSort.MEMORY -> compareByDescending<ProcessInfo> { it.memoryMb }
                        .thenByDescending { it.cpuPercent }
                        .thenBy { it.name.lowercase() }
                    ProcessSort.CPU -> compareByDescending<ProcessInfo> { it.cpuPercent }
                        .thenByDescending { it.memoryMb }
                        .thenBy { it.name.lowercase() }
                    ProcessSort.NAME -> compareBy<ProcessInfo> {
                        (it.title.ifBlank { it.name }).lowercase()
                    }.thenByDescending { it.memoryMb }
                }
            )
            .toList()
    }

    // Kill Confirmation Dialog
    confirmKillProc?.let { proc ->
        val isProtected = proc.name.lowercase() in PROTECTED_PROCESS_NAMES
        AlertDialog(
            onDismissRequest = { confirmKillProc = null },
            icon = {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = { Text("Завершить процесс?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = proc.title.ifBlank { proc.name },
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Процесс: ${proc.name}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = "PID: ${proc.pid}  •  RAM: ${formatProcessMemory(proc.memoryMb)}  •  CPU: ${"%.1f".format(proc.cpuPercent)}%",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                        }
                    }
                    if (isProtected) {
                        Text(
                            text = "Внимание: это системный процесс или компонент сервера. Его завершение может привести к нестабильности Windows или потере соединения.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    } else {
                        Text(
                            text = "Несохраненные данные в этом приложении могут быть потеряны.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.killProcess(proc.pid)
                        confirmKillProc = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Завершить")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmKillProc = null }) {
                    Text("Отмена")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Summary Card
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            ),
            shape = MaterialTheme.shapes.large
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        currentProfile?.let { pc ->
                            Icon(
                                imageVector = pc.icon.toImageVector(),
                                contentDescription = null,
                                tint = Color(pc.accentColor),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Column {
                            Text(
                                text = "Диспетчер задач",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            val appsCount = processes.count { it.hasWindow }
                            Text(
                                text = "Всего: ${processes.size} • Приложений: $appsCount",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FilterChip(
                            selected = autoRefresh,
                            onClick = { autoRefresh = !autoRefresh },
                            label = { Text("Авто", fontSize = 11.sp) },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (autoRefresh) Icons.Default.Sync else Icons.Default.SyncDisabled,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            modifier = Modifier.height(32.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        IconButton(
                            onClick = { viewModel.requestProcesses(showLoader = true) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            if (isLoading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Обновить список"
                                )
                            }
                        }
                    }
                }

                // Quick RAM summary bar
                val ramPct = telemetry.ram.usagePercent ?: 0f
                val ramUsed = telemetry.ram.usedGb ?: 0f
                val ramTotal = telemetry.ram.totalGb ?: 0f
                if (ramTotal > 0f) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "ОЗУ: %.1f / %.1f GB".format(ramUsed, ramTotal),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                        )
                        Text(
                            text = "%.0f%%".format(ramPct),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = loadColor(ramPct)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    LinearProgressIndicator(
                        progress = { (ramPct / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = loadColor(ramPct),
                        trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
                    )
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        // Search input
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Поиск по имени, окну или PID...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "Очистить", modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(6.dp))

        // Filter & Sort Chips Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProcessFilter.entries.forEach { item ->
                FilterChip(
                    selected = filter == item,
                    onClick = { filter = item },
                    label = { Text(item.label, style = MaterialTheme.typography.labelSmall) }
                )
            }

            VerticalDivider(
                modifier = Modifier
                    .height(22.dp)
                    .padding(horizontal = 2.dp)
            )

            ProcessSort.entries.forEach { item ->
                FilterChip(
                    selected = sortBy == item,
                    onClick = { sortBy = item },
                    leadingIcon = if (sortBy == item) {
                        {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Sort,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    } else null,
                    label = { Text(item.label, style = MaterialTheme.typography.labelSmall) }
                )
            }
        }

        Spacer(Modifier.height(6.dp))

        // Process List
        if (processes.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (isLoading) {
                        CircularProgressIndicator()
                        Text(
                            text = "Загрузка процессов...",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Memory,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                        )
                        Text(
                            text = "Список процессов пуст",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                        Text(
                            text = "Убедитесь, что запущена обновленная версия сервера DashKotlinServer.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
                        )
                        FilledTonalButton(onClick = { viewModel.requestProcesses(showLoader = true) }) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Запросить снова")
                        }
                    }
                }
            }
        } else if (filteredProcesses.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "По запросу «$searchQuery» ничего не найдено",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 12.dp)
            ) {
                items(filteredProcesses, key = { it.pid }) { proc ->
                    ProcessListItem(
                        process = proc,
                        onKillClick = { confirmKillProc = proc }
                    )
                }
            }
        }
    }
}

@Composable
private fun ProcessListItem(
    process: ProcessInfo,
    onKillClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (process.hasWindow) 0.55f else 0.35f),
        border = if (process.hasWindow) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f))
        } else null,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // App / background dot
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(
                        if (process.hasWindow) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (process.hasWindow) Icons.Default.WebAsset else Icons.Default.SettingsApplications,
                    contentDescription = null,
                    tint = if (process.hasWindow) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.width(10.dp))

            // Process Name & Title / PID
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = process.title.ifBlank { process.name },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (process.hasWindow) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (process.title.isNotBlank()) {
                        "${process.name} • PID ${process.pid}"
                    } else {
                        "PID ${process.pid}"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(Modifier.width(8.dp))

            // CPU & RAM stats
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = formatProcessMemory(process.memoryMb),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "CPU %.1f%%".format(process.cpuPercent),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = if (process.cpuPercent >= 5f) loadColor(process.cpuPercent)
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                )
            }

            Spacer(Modifier.width(4.dp))

            IconButton(
                onClick = onKillClick,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Завершить задачу",
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

fun formatProcessMemory(memoryMb: Float): String {
    return if (memoryMb >= 1024f) {
        "%.2f GB".format(memoryMb / 1024f)
    } else {
        "%.0f MB".format(memoryMb)
    }
}
