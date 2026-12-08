package com.dashkotlin.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.WindowManager
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dashkotlin.data.*
import com.dashkotlin.ui.components.*
import com.dashkotlin.ui.theme.*
import com.dashkotlin.viewmodel.ConnectionState
import com.dashkotlin.viewmodel.PcConnectionState
import com.dashkotlin.viewmodel.TelemetryViewModel
import kotlinx.coroutines.launch

// ─────────────────────────── Main Screen ─────────────────────────────

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(viewModel: TelemetryViewModel) {
    val profiles by viewModel.profiles.collectAsState()
    val activeProfileId by viewModel.activeProfileId.collectAsState()
    val pcConnections by viewModel.pcConnections.collectAsState()
    val selectedPcId by viewModel.selectedPcId.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    val telemetry by viewModel.telemetry.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val powerStatus by viewModel.powerStatus.collectAsState()
    val processActionStatus by viewModel.processActionStatus.collectAsState()

    val cpuTempHistory by viewModel.selectedCpuTempHistory.collectAsState()
    val cpuFreqHistory by viewModel.selectedCpuFreqHistory.collectAsState()
    val ramHistory by viewModel.selectedRamHistory.collectAsState()
    val gpuTempHistory by viewModel.selectedGpuTempHistory.collectAsState()
    val gpuLoadHistory by viewModel.selectedGpuLoadHistory.collectAsState()

    val tabConfigs by viewModel.tabConfigs.collectAsState()
    val visibleTabs by viewModel.visibleTabs.collectAsState()
    val selectedTabId by viewModel.selectedTabId.collectAsState()
    val isDeskMode by viewModel.isDeskMode.collectAsState()
    val deskSettings by viewModel.deskSettings.collectAsState()

    var showAddPcDialog by remember { mutableStateOf(false) }
    var showManagePcDialog by remember { mutableStateOf<String?>(null) }
    var showPcSelectorDialog by remember { mutableStateOf(false) }
    var showTabEditorDialog by remember { mutableStateOf(false) }
    var dashboardMode by remember { mutableStateOf(false) }
    var suppressedAutoDeskInLandscape by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val context = LocalContext.current
    val view = LocalView.current
    val configuration = LocalConfiguration.current

    // Ensure selectedPcId is assigned if profiles exist
    val currentProfile = remember(profiles, selectedPcId) {
        profiles.find { it.id == selectedPcId } ?: profiles.firstOrNull()
    }

    // Apply orientation, keep-screen-on, and immersive fullscreen when Desk Mode is active
    DisposableEffect(isDeskMode, deskSettings.keepScreenOn) {
        val activity = context.findActivity()
        if (activity != null) {
            val window = activity.window
            val controller = WindowCompat.getInsetsController(window, view)
            if (isDeskMode) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                if (deskSettings.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
                controller.hide(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            val act = context.findActivity()
            if (act != null && isDeskMode) {
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                WindowCompat.getInsetsController(act.window, view)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Optional auto-enter Desk Mode when device rotates to landscape
    LaunchedEffect(configuration.orientation, deskSettings.autoEnterOnLandscape) {
        val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!isLandscape) {
            suppressedAutoDeskInLandscape = false
        } else if (deskSettings.autoEnterOnLandscape && !isDeskMode && !suppressedAutoDeskInLandscape) {
            viewModel.setDeskMode(true)
        }
    }

    LaunchedEffect(currentProfile?.id, selectedPcId) {
        if (selectedPcId == null && currentProfile != null) {
            viewModel.selectProfile(currentProfile.id, autoConnect = false)
        }
    }

    LaunchedEffect(powerStatus) {
        powerStatus?.let {
            scope.launch {
                snackbarHostState.showSnackbar(it)
                viewModel.dismissPowerStatus()
            }
        }
    }

    LaunchedEffect(processActionStatus) {
        processActionStatus?.let {
            scope.launch {
                snackbarHostState.showSnackbar(it)
                viewModel.dismissProcessActionStatus()
            }
        }
    }

    LaunchedEffect(profiles.size) {
        if (profiles.isEmpty()) {
            dashboardMode = false
        }
    }

    if (isDeskMode) {
        Box(modifier = Modifier.fillMaxSize()) {
            DeskModeScreen(
                viewModel = viewModel,
                profiles = profiles,
                currentProfile = currentProfile,
                connectionState = connectionState,
                telemetry = telemetry,
                cpuTempHistory = cpuTempHistory,
                gpuTempHistory = gpuTempHistory,
                gpuLoadHistory = gpuLoadHistory,
                ramHistory = ramHistory,
                deskSettings = deskSettings,
                onExitDeskMode = {
                    suppressedAutoDeskInLandscape = true
                    viewModel.setDeskMode(false)
                }
            )
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(16.dp)
            )
        }
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            PcTopBar(
                profiles = profiles,
                currentProfile = currentProfile,
                connectionState = connectionState,
                dashboardMode = dashboardMode,
                onOpenSelector = { showPcSelectorDialog = true },
                onAddPc = { showAddPcDialog = true },
                onToggleDashboard = { dashboardMode = !dashboardMode },
                onEnterDeskMode = { viewModel.setDeskMode(true) },
                onOpenTabEditor = { showTabEditorDialog = true },
                onManageCurrentPc = { currentProfile?.let { showManagePcDialog = it.id } },
                onConnectCurrent = {
                    currentProfile?.let { viewModel.connectPc(it.id) }
                },
                onDisconnectCurrent = {
                    currentProfile?.let { viewModel.disconnectPc(it.id) }
                }
            )
        },
        bottomBar = {
            if (!dashboardMode && connectionState == ConnectionState.CONNECTED && currentProfile != null) {
                NavigationBar {
                    visibleTabs.forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTabId == tab.id,
                            onClick = { viewModel.selectTab(tab.id) },
                            icon = { Icon(tab.icon.toImageVector(), contentDescription = null) },
                            label = {
                                Text(
                                    text = tab.title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        )
                    }
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
        ) {
            if (profiles.isEmpty()) {
                EmptyPcListScreen(onAddPc = { showAddPcDialog = true })
            } else if (dashboardMode && profiles.size > 1) {
                DashboardView(
                    viewModel = viewModel,
                    profiles = profiles,
                    pcConnections = pcConnections,
                    onOpenPc = { pcId ->
                        viewModel.selectProfile(pcId, autoConnect = true)
                        dashboardMode = false
                    },
                    onManagePc = { showManagePcDialog = it }
                )
            } else {
                if (connectionState != ConnectionState.CONNECTED) {
                    EmptyConnectionScreen(
                        profile = currentProfile,
                        connectionState = connectionState,
                        errorMessage = errorMessage,
                        onConnect = {
                            currentProfile?.let { viewModel.connectPc(it.id) }
                        },
                        onDisconnect = {
                            currentProfile?.let { viewModel.disconnectPc(it.id) }
                        },
                        onWakeOnLan = {
                            currentProfile?.let { viewModel.sendWakeOnLan(it.id) }
                        },
                        onManagePc = {
                            currentProfile?.let { showManagePcDialog = it.id }
                        },
                        onDismissError = {
                            viewModel.dismissErrorMessage()
                        }
                    )
                } else {
                    // Active PC banner
                    if (currentProfile != null) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = Color(currentProfile.accentColor).copy(alpha = 0.08f),
                            tonalElevation = 1.dp
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = currentProfile.icon.toImageVector(),
                                        contentDescription = null,
                                        tint = Color(currentProfile.accentColor),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = currentProfile.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = Color(currentProfile.accentColor),
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = currentProfile.shortIp,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF4CAF50))
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "В сети",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF4CAF50),
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    // Tabs
                    when (selectedTabId) {
                        AppTabId.TELEMETRY -> TelemetryTab(
                            viewModel = viewModel,
                            telemetry = telemetry,
                            tempHistory = cpuTempHistory,
                            freqHistory = cpuFreqHistory,
                            ramHistory = ramHistory,
                            gpuTempHistory = gpuTempHistory,
                            gpuLoadHistory = gpuLoadHistory
                        )
                        AppTabId.PROCESSES -> ProcessesTab(
                            viewModel = viewModel,
                            telemetry = telemetry,
                            currentProfile = currentProfile
                        )
                        AppTabId.TERMINAL -> TerminalTab(
                            viewModel = viewModel,
                            currentProfile = currentProfile
                        )
                        AppTabId.POWER -> PowerTab(
                            viewModel = viewModel,
                            currentProfile = currentProfile
                        )
                    }
                }
            }
        }
    }

    // Dialogs
    if (showTabEditorDialog) {
        TabEditorDialog(
            initialTabs = tabConfigs,
            onDismiss = { showTabEditorDialog = false },
            onSave = { updated ->
                viewModel.saveTabConfigs(updated)
                showTabEditorDialog = false
            },
            onReset = {
                viewModel.resetTabConfigs()
            }
        )
    }

    if (showAddPcDialog) {
        AddPcDialog(
            onDismiss = { showAddPcDialog = false },
            onAdd = { name, ip, mac, icon, color ->
                viewModel.addProfile(name, ip, mac, icon, color)
                showAddPcDialog = false
            }
        )
    }

    if (showPcSelectorDialog) {
        PcSelectorDialog(
            profiles = profiles,
            selectedPcId = selectedPcId,
            pcConnections = pcConnections,
            dashboardMode = dashboardMode,
            onDismiss = { showPcSelectorDialog = false },
            onSelectPc = { id ->
                viewModel.selectProfile(id, autoConnect = true)
                dashboardMode = false
                showPcSelectorDialog = false
            },
            onToggleDashboard = {
                dashboardMode = !dashboardMode
                showPcSelectorDialog = false
            },
            onAddPc = {
                showPcSelectorDialog = false
                showAddPcDialog = true
            },
            onManagePc = { id ->
                showPcSelectorDialog = false
                showManagePcDialog = id
            }
        )
    }

    showManagePcDialog?.let { pcId ->
        val profile = profiles.find { it.id == pcId }
        if (profile != null) {
            val isConnected = pcConnections[pcId]?.isConnected == true
            ManagePcDialog(
                profile = profile,
                isConnected = isConnected,
                onDismiss = { showManagePcDialog = null },
                onUpdate = { updated ->
                    viewModel.updateProfile(updated)
                    showManagePcDialog = null
                },
                onToggleConnection = {
                    viewModel.togglePcConnection(pcId)
                },
                onWakeOnLan = {
                    viewModel.sendWakeOnLan(pcId)
                },
                onDelete = {
                    viewModel.removeProfile(pcId)
                    showManagePcDialog = null
                }
            )
        }
    }
}

// ─────────────────── Top Bar ─────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PcTopBar(
    profiles: List<PcProfile>,
    currentProfile: PcProfile?,
    connectionState: ConnectionState,
    dashboardMode: Boolean,
    onOpenSelector: () -> Unit,
    onAddPc: () -> Unit,
    onToggleDashboard: () -> Unit,
    onEnterDeskMode: () -> Unit,
    onOpenTabEditor: () -> Unit,
    onManageCurrentPc: () -> Unit,
    onConnectCurrent: () -> Unit,
    onDisconnectCurrent: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }

    TopAppBar(
        title = {
            if (profiles.isNotEmpty()) {
                Surface(
                    onClick = onOpenSelector,
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.padding(vertical = 4.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (dashboardMode) {
                            Icon(
                                imageVector = Icons.Default.Dashboard,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Дашборд (${profiles.size} ПК)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        } else if (currentProfile != null) {
                            val pcColor = Color(currentProfile.accentColor)
                            Icon(
                                imageVector = currentProfile.icon.toImageVector(),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = pcColor
                            )
                            Spacer(Modifier.width(8.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = currentProfile.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(
                                                when (connectionState) {
                                                    ConnectionState.CONNECTED -> Color(0xFF4CAF50)
                                                    ConnectionState.CONNECTING -> Color(0xFFFFC107)
                                                    else -> Color(0xFFF44336)
                                                }
                                            )
                                    )
                                }
                                Text(
                                    text = currentProfile.shortIp,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Выбрать ПК",
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                        )
                    }
                }
            } else {
                Text(
                    text = "DashKotlin",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleLarge
                )
            }
        },
        actions = {
            if (profiles.isNotEmpty()) {
                if (!dashboardMode && currentProfile != null) {
                    when (connectionState) {
                        ConnectionState.CONNECTED -> {
                            IconButton(onClick = onDisconnectCurrent) {
                                Icon(
                                    imageVector = Icons.Default.LinkOff,
                                    contentDescription = "Отключить",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        ConnectionState.CONNECTING -> {
                            Box(
                                modifier = Modifier.size(48.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        ConnectionState.DISCONNECTED -> {
                            IconButton(onClick = onConnectCurrent) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Подключить",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                IconButton(onClick = onEnterDeskMode) {
                    Icon(
                        imageVector = Icons.Default.DesktopWindows,
                        contentDescription = "Настольный режим",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }

                IconButton(onClick = onOpenTabEditor) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = "Редактировать вкладки"
                    )
                }

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Меню"
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Настольный режим (горизонт.)") },
                            leadingIcon = { Icon(Icons.Default.DesktopWindows, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEnterDeskMode()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Редактировать вкладки") },
                            leadingIcon = { Icon(Icons.Default.Tune, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onOpenTabEditor()
                            }
                        )
                        if (profiles.size > 1) {
                            DropdownMenuItem(
                                text = { Text(if (dashboardMode) "Обычный режим" else "Дашборд (все ПК)") },
                                leadingIcon = {
                                    Icon(
                                        if (dashboardMode) Icons.Default.ViewAgenda else Icons.Default.Dashboard,
                                        contentDescription = null
                                    )
                                },
                                onClick = {
                                    menuExpanded = false
                                    onToggleDashboard()
                                }
                            )
                        }
                        if (currentProfile != null) {
                            DropdownMenuItem(
                                text = { Text("Настройки ПК") },
                                leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onManageCurrentPc()
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Добавить ПК") },
                            leadingIcon = { Icon(Icons.Default.Add, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onAddPc()
                            }
                        )
                    }
                }
            } else {
                IconButton(onClick = onAddPc) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Добавить ПК"
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    )
}

// ─────────────────── PC Selector Dialog ──────────────────────────────

@Composable
private fun PcSelectorDialog(
    profiles: List<PcProfile>,
    selectedPcId: String?,
    pcConnections: Map<String, PcConnectionState>,
    dashboardMode: Boolean,
    onDismiss: () -> Unit,
    onSelectPc: (String) -> Unit,
    onToggleDashboard: () -> Unit,
    onAddPc: () -> Unit,
    onManagePc: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Компьютеры (${profiles.size})",
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                profiles.forEach { profile ->
                    val isSelected = !dashboardMode && selectedPcId == profile.id
                    val conn = pcConnections[profile.id]
                    val pcColor = Color(profile.accentColor)

                    Surface(
                        onClick = { onSelectPc(profile.id) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) pcColor.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                        border = if (isSelected) BorderStroke(1.5.dp, pcColor) else null,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(pcColor.copy(alpha = 0.2f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = profile.icon.toImageVector(),
                                        contentDescription = null,
                                        tint = pcColor,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = profile.name,
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    when (conn?.connectionState) {
                                                        ConnectionState.CONNECTED -> Color(0xFF4CAF50)
                                                        ConnectionState.CONNECTING -> Color(0xFFFFC107)
                                                        else -> Color(0xFFF44336)
                                                    }
                                                )
                                        )
                                    }
                                    Text(
                                        text = profile.shortIp,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { onManagePc(profile.id) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = "Настройки",
                                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Выбран",
                                        tint = pcColor,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (profiles.size > 1) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    Surface(
                        onClick = onToggleDashboard,
                        shape = RoundedCornerShape(12.dp),
                        color = if (dashboardMode) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Dashboard,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = "Дашборд (все ПК одновременно)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onAddPc) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Добавить ПК")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Закрыть")
            }
        }
    )
}

// ─────────────────── Empty State: No PCs ─────────────────────────────

@Composable
private fun EmptyPcListScreen(onAddPc: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Computer,
                contentDescription = null,
                modifier = Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            )
            Text(
                text = "Нет добавленных ПК",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Добавьте ваш компьютер, чтобы следить за температурой, нагрузкой и управлять им удаленно.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Button(
                onClick = onAddPc,
                modifier = Modifier.padding(top = 8.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Добавить компьютер")
            }
        }
    }
}

// ─────────────── Empty State: PC Disconnected / Connecting ───────────

@Composable
private fun EmptyConnectionScreen(
    profile: PcProfile?,
    connectionState: ConnectionState,
    errorMessage: String?,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
    onWakeOnLan: () -> Unit,
    onManagePc: () -> Unit,
    onDismissError: () -> Unit
) {
    val pcColor = profile?.let { Color(it.accentColor) } ?: MaterialTheme.colorScheme.primary

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.widthIn(max = 400.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(pcColor.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = profile?.icon?.toImageVector() ?: Icons.Default.Computer,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = pcColor
                )
            }

            Text(
                text = profile?.name ?: "Компьютер не выбран",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = pcColor
            )

            Text(
                text = profile?.let { "IP-адрес: ${it.shortIp}" } ?: "",
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
            )

            // Status message / Connecting progress
            if (connectionState == ConnectionState.CONNECTING) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Подключение к серверу...",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Отмена")
                }
            } else {
                // Error card if any
                if (!errorMessage.isNullOrBlank()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.2f)
                        ),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f))
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Ошибка подключения",
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.titleSmall
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = errorMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Убедитесь, что DashKotlinServer запущен на ПК и оба устройства подключены к одной локальной сети (Wi-Fi).",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        }
                    }
                }

                // Connect / Wake-on-LAN buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onConnect,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Подключить")
                    }

                    FilledTonalButton(
                        onClick = onWakeOnLan,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.SettingsPower, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Wake-on-LAN")
                    }
                }

                TextButton(onClick = onManagePc) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Настройки компьютера")
                }
            }
        }
    }
}

// ─────────────────── Dashboard View (Multi-PC) ───────────────────────

@Composable
private fun DashboardView(
    viewModel: TelemetryViewModel,
    profiles: List<PcProfile>,
    pcConnections: Map<String, PcConnectionState>,
    onOpenPc: (String) -> Unit,
    onManagePc: (String) -> Unit
) {
    val onlineCount = profiles.count { pcConnections[it.id]?.isConnected == true }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = "Дашборд компьютеров",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "В сети: $onlineCount из ${profiles.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
            }
        }

        profiles.forEach { profile ->
            val conn = pcConnections[profile.id]
            val isConnected = conn?.isConnected == true
            val isConnecting = conn?.isConnecting == true
            val telemetry = conn?.telemetry ?: TelemetryData()
            val pcColor = Color(profile.accentColor)

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                ),
                border = BorderStroke(1.dp, pcColor.copy(alpha = 0.3f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .background(pcColor.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = profile.icon.toImageVector(),
                                    contentDescription = null,
                                    tint = pcColor,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = profile.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = profile.shortIp,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                                )
                            }
                        }

                        // Status Badge
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = when {
                                isConnected -> Color(0xFF4CAF50).copy(alpha = 0.15f)
                                isConnecting -> Color(0xFFFFC107).copy(alpha = 0.15f)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isConnected -> Color(0xFF4CAF50)
                                                isConnecting -> Color(0xFFFFC107)
                                                else -> Color(0xFF9E9E9E)
                                            }
                                        )
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = when {
                                        isConnected -> "В сети"
                                        isConnecting -> "Подключение"
                                        else -> "Не в сети"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when {
                                        isConnected -> Color(0xFF4CAF50)
                                        isConnecting -> Color(0xFFFFC107)
                                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                    },
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    if (isConnected) {
                        // Game active indicator if in game
                        if (telemetry.game.active) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color(0xFF4CAF50).copy(alpha = 0.15f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Gamepad,
                                        contentDescription = null,
                                        tint = Color(0xFF4CAF50),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "${telemetry.game.fps?.toInt() ?: "--"} FPS • ${telemetry.game.name.ifBlank { telemetry.game.process }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF4CAF50)
                                    )
                                }
                            }
                        }

                        // Live telemetry metrics preview
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            // CPU Metric
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text("CPU", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                                    Text(
                                        text = telemetry.cpu.temperature?.let { "${it.toInt()}°C" } ?: "--",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = tempColor(telemetry.cpu.temperature),
                                        fontFamily = FontFamily.Monospace
                                    )
                                    LinearProgressIndicator(
                                        progress = { (telemetry.cpu.temperature?.div(100f) ?: 0f).coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .padding(top = 4.dp),
                                        color = tempColor(telemetry.cpu.temperature)
                                    )
                                }
                            }

                            // GPU Metric
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text("GPU", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                                    Text(
                                        text = telemetry.gpu.usagePercent?.let { "${it.toInt()}%" } ?: "--",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = loadColor(telemetry.gpu.usagePercent),
                                        fontFamily = FontFamily.Monospace
                                    )
                                    LinearProgressIndicator(
                                        progress = { ((telemetry.gpu.usagePercent ?: 0f) / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .padding(top = 4.dp),
                                        color = loadColor(telemetry.gpu.usagePercent)
                                    )
                                }
                            }

                            // RAM Metric
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                                modifier = Modifier.weight(1f)
                            ) {
                                Column(modifier = Modifier.padding(8.dp)) {
                                    Text("RAM", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f))
                                    Text(
                                        text = telemetry.ram.usagePercent?.let { "${it.toInt()}%" } ?: "--",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = loadColor(telemetry.ram.usagePercent),
                                        fontFamily = FontFamily.Monospace
                                    )
                                    LinearProgressIndicator(
                                        progress = { ((telemetry.ram.usagePercent ?: 0f) / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .padding(top = 4.dp),
                                        color = loadColor(telemetry.ram.usagePercent)
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onOpenPc(profile.id) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Открыть")
                            }
                            OutlinedButton(
                                onClick = { viewModel.disconnectPc(profile.id) }
                            ) {
                                Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }
                    } else if (isConnecting) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("Идет подключение...", style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = { viewModel.disconnectPc(profile.id) }) {
                                Text("Отмена")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { viewModel.connectPc(profile.id) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Подключить")
                            }
                            FilledTonalButton(
                                onClick = { viewModel.sendWakeOnLan(profile.id) }
                            ) {
                                Icon(Icons.Default.SettingsPower, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("WoL")
                            }
                            IconButton(onClick = { onManagePc(profile.id) }) {
                                Icon(Icons.Default.Settings, contentDescription = "Настройки")
                            }
                        }
                    }
                }
            }
        }
    }
}

// ─────────────────── Add PC Dialog ───────────────────────────────────

@Composable
private fun AddPcDialog(
    onDismiss: () -> Unit,
    onAdd: (name: String, ip: String, mac: String, icon: PcIcon, color: Long) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var ip by remember { mutableStateOf("") }
    var mac by remember { mutableStateOf("") }
    var selectedIcon by remember { mutableStateOf(PcIcon.COMPUTER) }
    var selectedColor by remember { mutableStateOf(PcIcon.avoidColors[0]) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = selectedIcon.toImageVector(),
                contentDescription = null,
                tint = Color(selectedColor),
                modifier = Modifier.size(32.dp)
            )
        },
        title = { Text("Добавить новый ПК") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Имя ПК") },
                    placeholder = { Text("Домашний ПК") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it },
                    label = { Text("IP-адрес компьютера") },
                    placeholder = { Text("192.168.1.100") },
                    supportingText = { Text("Порт 5069 подставляется автоматически") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Text,
                        imeAction = ImeAction.Next
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = mac,
                    onValueChange = { mac = it },
                    label = { Text("MAC-адрес (для Wake-on-LAN)") },
                    placeholder = { Text("Необязательно (определится сам)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Icon Picker
                Text(
                    text = "Иконка",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(PcIcon.values()) { icon ->
                        val isChosen = icon == selectedIcon
                        Surface(
                            onClick = { selectedIcon = icon },
                            shape = CircleShape,
                            color = if (isChosen) Color(selectedColor).copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            border = if (isChosen) BorderStroke(2.dp, Color(selectedColor)) else null,
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon.toImageVector(),
                                    contentDescription = null,
                                    tint = if (isChosen) Color(selectedColor) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                // Color Picker
                Text(
                    text = "Цвет профиля",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(PcIcon.avoidColors) { colorLong ->
                        val isChosen = colorLong == selectedColor
                        val color = Color(colorLong)
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable { selectedColor = colorLong }
                                .padding(2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isChosen) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.isBlank() || ip.isBlank()) return@Button
                    onAdd(name.trim(), ip.trim(), mac.trim(), selectedIcon, selectedColor)
                },
                enabled = name.isNotBlank() && ip.isNotBlank()
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Добавить и подключить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Отмена")
            }
        }
    )
}

// ─────────────────── Manage PC Dialog ────────────────────────────────

@Composable
private fun ManagePcDialog(
    profile: PcProfile,
    isConnected: Boolean,
    onDismiss: () -> Unit,
    onUpdate: (PcProfile) -> Unit,
    onToggleConnection: () -> Unit,
    onWakeOnLan: () -> Unit,
    onDelete: () -> Unit
) {
    var editName by remember { mutableStateOf(profile.name) }
    var editIp by remember { mutableStateOf(profile.ip) }
    var editMac by remember { mutableStateOf(profile.macAddress) }
    var editIcon by remember { mutableStateOf(profile.icon) }
    var editColor by remember { mutableStateOf(profile.accentColor) }
    var showRemoveConfirm by remember { mutableStateOf(false) }

    if (showRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            icon = { Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Удалить компьютер?") },
            text = { Text("Вы уверены, что хотите удалить «${profile.name}»? Все сохраненные настройки будут стерты.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete()
                        showRemoveConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Удалить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirm = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = editIcon.toImageVector(),
                contentDescription = null,
                tint = Color(editColor),
                modifier = Modifier.size(32.dp)
            )
        },
        title = { Text("Настройки ПК") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = editName,
                    onValueChange = { editName = it },
                    label = { Text("Имя ПК") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = editIp,
                    onValueChange = { editIp = it },
                    label = { Text("IP-адрес") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = editMac,
                    onValueChange = { editMac = it },
                    label = { Text("MAC-адрес") },
                    placeholder = { Text("AA:BB:CC:DD:EE:FF") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Icon Picker
                Text(
                    text = "Иконка",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(PcIcon.values()) { icon ->
                        val isChosen = icon == editIcon
                        Surface(
                            onClick = { editIcon = icon },
                            shape = CircleShape,
                            color = if (isChosen) Color(editColor).copy(alpha = 0.2f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                            border = if (isChosen) BorderStroke(2.dp, Color(editColor)) else null,
                            modifier = Modifier.size(38.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = icon.toImageVector(),
                                    contentDescription = null,
                                    tint = if (isChosen) Color(editColor) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                // Color Picker
                Text(
                    text = "Цвет",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(PcIcon.avoidColors) { colorLong ->
                        val isChosen = colorLong == editColor
                        val color = Color(colorLong)
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(color)
                                .clickable { editColor = colorLong },
                            contentAlignment = Alignment.Center
                        ) {
                            if (isChosen) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                // Actions inside dialog
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalButton(
                        onClick = onWakeOnLan,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.SettingsPower, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Wake-on-LAN", fontSize = 12.sp)
                    }

                    Button(
                        onClick = onToggleConnection,
                        modifier = Modifier.weight(1f),
                        colors = if (isConnected) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                        else ButtonDefaults.buttonColors()
                    ) {
                        Text(if (isConnected) "Отключить" else "Подключить", fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (editName.isNotBlank() && editIp.isNotBlank()) {
                        onUpdate(
                            profile.copy(
                                name = editName.trim(),
                                ip = editIp.trim(),
                                macAddress = editMac.trim(),
                                icon = editIcon,
                                accentColor = editColor
                            )
                        )
                    }
                }
            ) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = { showRemoveConfirm = true }) {
                Text("Удалить ПК", color = MaterialTheme.colorScheme.error)
            }
        }
    )
}

// ───────────── TelemetryTab (wrapper with histories) ─────────────────

@Composable
fun TelemetryTab(
    viewModel: TelemetryViewModel,
    telemetry: TelemetryData,
    tempHistory: List<Float>,
    freqHistory: List<Float>,
    ramHistory: List<Float>,
    gpuTempHistory: List<Float>,
    gpuLoadHistory: List<Float>
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Gaming / FPS Monitor Card
        GameFpsCard(telemetry = telemetry)

        // CPU Card (collapsible threads, charts under metrics)
        CpuCard(telemetry, tempHistory, freqHistory)

        // GPU Card (VRAM %used/%total, charts under metrics)
        GpuCard(telemetry, gpuTempHistory, gpuLoadHistory)

        // RAM Card (RAM chart under metrics)
        RamCard(telemetry, ramHistory)

        Spacer(modifier = Modifier.height(16.dp))
    }
}

// ───────────── TerminalTab & PowerTab ───────────────────────────────

@Composable
fun TerminalTab(
    viewModel: TelemetryViewModel,
    currentProfile: PcProfile? = null
) {
    val selectedShell by viewModel.selectedShell.collectAsState()
    val consoleHistory by viewModel.consoleHistory.collectAsState()
    val isExecuting by viewModel.isExecuting.collectAsState()

    var commandText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(consoleHistory.size) {
        if (consoleHistory.isNotEmpty()) {
            listState.animateScrollToItem(consoleHistory.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Target PC chip
        currentProfile?.let { pc ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(pc.accentColor).copy(alpha = 0.08f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = pc.icon.toImageVector(),
                        contentDescription = null,
                        tint = Color(pc.accentColor),
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Выполнение на: ${pc.name} (${pc.shortIp})",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(pc.accentColor),
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = selectedShell == "powershell",
                    onClick = { viewModel.setShell("powershell") },
                    label = { Text("PowerShell") }
                )
                FilterChip(
                    selected = selectedShell == "cmd",
                    onClick = { viewModel.setShell("cmd") },
                    label = { Text("CMD") }
                )
            }

            IconButton(onClick = { viewModel.clearConsole() }) {
                Icon(Icons.Default.DeleteOutline, contentDescription = "Очистить")
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val presets = listOf(
                "ipconfig",
                "ping 8.8.8.8 -n 3",
                "tasklist | findstr /i chrome",
                "Get-Process | Select -First 8",
                "systeminfo"
            )
            presets.forEach { preset ->
                SuggestionChip(
                    onClick = {
                        commandText = preset
                        viewModel.executeCommand(preset)
                    },
                    label = { Text(preset, style = MaterialTheme.typography.bodySmall) }
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))

        Card(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF0F111A)),
            shape = RoundedCornerShape(12.dp)
        ) {
            if (consoleHistory.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        "Терминал готов к командам",
                        color = Color.Gray,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                ) {
                    items(consoleHistory) { item ->
                        ConsoleItemView(item)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = commandText,
                onValueChange = { commandText = it },
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(
                        if (selectedShell == "powershell") "PS > команда..." else "C:\\> команда...",
                        fontFamily = FontFamily.Monospace
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (commandText.isNotBlank()) {
                        viewModel.executeCommand(commandText)
                        commandText = ""
                    }
                })
            )

            Button(
                onClick = {
                    if (commandText.isNotBlank()) {
                        viewModel.executeCommand(commandText)
                        commandText = ""
                    }
                },
                enabled = !isExecuting && commandText.isNotBlank()
            ) {
                if (isExecuting) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Выполнить")
                }
            }
        }
    }
}

@Composable
fun ConsoleItemView(item: ConsoleOutputEntry) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "${item.shell.uppercase()} > ",
                color = Color(0xFF4FC3F7),
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            )
            Text(
                text = item.command,
                color = Color.White,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp
            )
        }

        if (item.output.isNotBlank()) {
            Text(
                text = item.output,
                color = Color(0xFFE0E0E0),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 12.dp, top = 2.dp)
            )
        }

        if (item.error.isNotBlank()) {
            Text(
                text = item.error,
                color = Color(0xFFEF5350),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 12.dp, top = 2.dp)
            )
        }
    }
}

@Composable
fun PowerTab(
    viewModel: TelemetryViewModel,
    currentProfile: PcProfile? = null
) {
    val macAddress = currentProfile?.macAddress?.takeIf { it.isNotBlank() }
        ?: viewModel.macAddress.collectAsState().value
    var confirmAction by remember { mutableStateOf<Pair<String, String>?>(null) }
    var showEditMacDialog by remember { mutableStateOf(false) }
    var editedMac by remember(macAddress) { mutableStateOf(macAddress) }

    // Shutdown / Restart Confirmation
    confirmAction?.let { (action, label) ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            icon = { Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Подтверждение действия") },
            text = { Text("Вы уверены, что хотите выполнить «$label» для ${currentProfile?.name ?: "компьютера"}?") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.sendPowerAction(action)
                        confirmAction = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Выполнить")
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmAction = null }) {
                    Text("Отмена")
                }
            }
        )
    }

    // Edit MAC Dialog
    if (showEditMacDialog) {
        AlertDialog(
            onDismissRequest = { showEditMacDialog = false },
            title = { Text("MAC-адрес для Wake-on-LAN") },
            text = {
                Column {
                    Text(
                        "Введите физический MAC-адрес сетевой карты ПК:",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.Gray
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editedMac,
                        onValueChange = { editedMac = it },
                        singleLine = true,
                        placeholder = { Text("AA:BB:CC:DD:EE:FF") }
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.updateMac(editedMac)
                    showEditMacDialog = false
                }) {
                    Text("Сохранить")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditMacDialog = false }) {
                    Text("Отмена")
                }
            }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        currentProfile?.let { pc ->
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(pc.accentColor).copy(alpha = 0.08f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = pc.icon.toImageVector(),
                        contentDescription = null,
                        tint = Color(pc.accentColor),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Управление питанием: ${pc.name} (${pc.shortIp})",
                        style = MaterialTheme.typography.titleSmall,
                        color = Color(pc.accentColor),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Wake-on-LAN
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
            shape = MaterialTheme.shapes.large
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Wake-on-LAN", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = if (macAddress.isNotBlank()) "MAC: $macAddress" else "MAC не указан (определится при подключении)",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    IconButton(onClick = { showEditMacDialog = true }) {
                        Icon(Icons.Default.Edit, contentDescription = "Изменить MAC", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = { viewModel.sendWakeOnLan(currentProfile?.id) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.SettingsPower, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Разбудить ПК")
                }
            }
        }

        // Lock
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
            shape = MaterialTheme.shapes.large
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Заблокировать экран", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("Мгновенная блокировка (Win + L)", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
                FilledTonalButton(onClick = { viewModel.sendPowerAction("lock") }) {
                    Icon(Icons.Default.Lock, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Блокировать")
                }
            }
        }

        // Restart
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
            shape = MaterialTheme.shapes.large
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Перезагрузить ПК", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("Перезагрузка с 5-секундным таймером", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
                Button(
                    onClick = { confirmAction = Pair("restart", "Перезагрузить ПК") },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFFFA000))
                ) {
                    Icon(Icons.Default.RestartAlt, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Рестарт")
                }
            }
        }

        // Shutdown
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
            shape = MaterialTheme.shapes.large
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Выключить ПК", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("Выключение с 5-секундным таймером", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
                Button(
                    onClick = { confirmAction = Pair("shutdown", "Выключить ПК") },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF5350))
                ) {
                    Icon(Icons.Default.PowerSettingsNew, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Выкл.")
                }
            }
        }

        // Cancel Timer
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
            shape = MaterialTheme.shapes.large
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp)
            ) {
                Text(
                    text = "Отменить выключение / перезагрузку",
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Отменяет активный таймер (shutdown /a)",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.Gray
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { viewModel.sendPowerAction("cancel_shutdown") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Cancel, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("Отменить таймер")
                }
            }
        }
    }
}
