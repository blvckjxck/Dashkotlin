package com.dashkotlin.viewmodel

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dashkotlin.data.*
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.TimeUnit

// ── Connection states enum ──────────────────────────────────────────

enum class ConnectionState {
    DISCONNECTED, CONNECTING, CONNECTED
}

// ── Per-PC connection state data class ──────────────────────────────

data class PcConnectionState(
    val pcId: String,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val telemetry: TelemetryData = TelemetryData(),
    val cpuTempHistory: List<Float> = emptyList(),
    val gpuTempHistory: List<Float> = emptyList(),
    val ramHistory: List<Float> = emptyList(),
    val gpuLoadHistory: List<Float> = emptyList(),
    val cpuFreqHistory: List<Float> = emptyList(),
    val processes: List<ProcessInfo> = emptyList(),
    val processesUpdatedAt: Long = 0L,
    /** Сервер ждёт PIN: сокет открыт, но телеметрии ещё нет. */
    val needsPin: Boolean = false,
    /** Локализованная ошибка PIN/токена для диалога ввода. */
    val pinErrorMsg: String? = null
) {
    val isConnected: Boolean get() = connectionState == ConnectionState.CONNECTED
    val isConnecting: Boolean get() = connectionState == ConnectionState.CONNECTING
}

// ── ViewModel ──────────────────────────────────────────────────────

@OptIn(ExperimentalCoroutinesApi::class)
class TelemetryViewModel(application: Application) : AndroidViewModel(application) {

    private val gson = Gson()
    private val prefs = application.getSharedPreferences("dashkotlin_prefs", Context.MODE_PRIVATE)
    private val pcRepo = PcRepository(application)

    // ── PC Profiles ─────────────────────────────────────────────────
    val profiles: StateFlow<List<PcProfile>> = pcRepo.getProfiles()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val activeProfileId: StateFlow<String?> = pcRepo.getActiveProfileId()
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    // ── Per-PC Connection States ────────────────────────────────────
    private val _pcConnections = MutableStateFlow<Map<String, PcConnectionState>>(emptyMap())
    val pcConnections: StateFlow<Map<String, PcConnectionState>> = _pcConnections.asStateFlow()

    private val _selectedPcId = MutableStateFlow<String?>(null)
    val selectedPcId: StateFlow<String?> = _selectedPcId.asStateFlow()

    // ── Selected PC's Telemetry & Histories (Fully Reactive) ─────────
    private val defaultTelemetry = TelemetryData()
    private val defaultEmptyList = emptyList<Float>()
    private val defaultConnectionState = ConnectionState.DISCONNECTED

    val selectedTelemetry: StateFlow<TelemetryData> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.telemetry ?: defaultTelemetry else defaultTelemetry
    }.stateIn(viewModelScope, SharingStarted.Eagerly, defaultTelemetry)

    val selectedCpuTempHistory: StateFlow<List<Float>> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.cpuTempHistory ?: defaultEmptyList else defaultEmptyList
    }.stateIn(viewModelScope, SharingStarted.Eagerly, defaultEmptyList)

    val selectedGpuTempHistory: StateFlow<List<Float>> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.gpuTempHistory ?: defaultEmptyList else defaultEmptyList
    }.stateIn(viewModelScope, SharingStarted.Eagerly, defaultEmptyList)

    val selectedRamHistory: StateFlow<List<Float>> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.ramHistory ?: defaultEmptyList else defaultEmptyList
    }.stateIn(viewModelScope, SharingStarted.Eagerly, defaultEmptyList)

    val selectedGpuLoadHistory: StateFlow<List<Float>> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.gpuLoadHistory ?: defaultEmptyList else defaultEmptyList
    }.stateIn(viewModelScope, SharingStarted.Eagerly, defaultEmptyList)

    val selectedCpuFreqHistory: StateFlow<List<Float>> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.cpuFreqHistory ?: defaultEmptyList else defaultEmptyList
    }.stateIn(viewModelScope, SharingStarted.Eagerly, defaultEmptyList)

    val connectionState: StateFlow<ConnectionState> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.connectionState ?: defaultConnectionState else defaultConnectionState
    }.stateIn(viewModelScope, SharingStarted.Eagerly, defaultConnectionState)

    val selectedProcesses: StateFlow<List<ProcessInfo>> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.processes ?: emptyList() else emptyList()
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val selectedProcessesUpdatedAt: StateFlow<Long> = combine(selectedPcId, pcConnections) { pcId, conns ->
        if (pcId != null) conns[pcId]?.processesUpdatedAt ?: 0L else 0L
    }.stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    // ── Tab Customization & Navigation ─────────────────────────────
    val tabConfigs: StateFlow<List<TabConfig>> = pcRepo.getTabConfigs()
        .stateIn(viewModelScope, SharingStarted.Eagerly, TabConfig.defaults())

    val visibleTabs: StateFlow<List<TabConfig>> = tabConfigs
        .map { list ->
            val visible = list.filter { it.visible }
            visible.ifEmpty { listOf(TabConfig(AppTabId.TELEMETRY)) }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, TabConfig.defaults())

    private val _selectedTabId = MutableStateFlow(AppTabId.TELEMETRY)
    val selectedTabId: StateFlow<AppTabId> = _selectedTabId.asStateFlow()

    // ── Desk Mode (Horizontal Stand Mode) ──────────────────────────
    private val _isDeskMode = MutableStateFlow(false)
    val isDeskMode: StateFlow<Boolean> = _isDeskMode.asStateFlow()

    val deskSettings: StateFlow<DeskModeSettings> = pcRepo.getDeskModeSettings()
        .stateIn(viewModelScope, SharingStarted.Eagerly, DeskModeSettings())

    // ── Interface Language ─────────────────────────────────────────
    val uiLanguage: StateFlow<AppLanguage> = pcRepo.getUiLanguage()
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppLanguage.systemDefault())

    private fun strings(): AppStrings = AppStrings.forLanguage(uiLanguage.value)

    fun setUiLanguage(language: AppLanguage) {
        viewModelScope.launch {
            pcRepo.setUiLanguage(language)
        }
    }

    // ── GitHub Updates ───────────────────────────────────────────────
    val updateSettings: StateFlow<UpdateSettings> = pcRepo.getUpdateSettings()
        .stateIn(viewModelScope, SharingStarted.Eagerly, UpdateSettings())

    private val _availableUpdate = MutableStateFlow<AppUpdateInfo?>(null)
    val availableUpdate: StateFlow<AppUpdateInfo?> = _availableUpdate.asStateFlow()

    private val _updatePromptDismissedVersion = MutableStateFlow<String?>(null)
    val updatePromptDismissedVersion: StateFlow<String?> =
        _updatePromptDismissedVersion.asStateFlow()

    private val _isCheckingForUpdate = MutableStateFlow(false)
    val isCheckingForUpdate: StateFlow<Boolean> = _isCheckingForUpdate.asStateFlow()

    private val _isDownloadingUpdate = MutableStateFlow(false)
    val isDownloadingUpdate: StateFlow<Boolean> = _isDownloadingUpdate.asStateFlow()

    private val _updateDownloadProgress = MutableStateFlow<Float?>(null)
    val updateDownloadProgress: StateFlow<Float?> = _updateDownloadProgress.asStateFlow()

    private val _downloadedUpdatePath = MutableStateFlow<String?>(null)
    val downloadedUpdatePath: StateFlow<String?> = _downloadedUpdatePath.asStateFlow()

    private val _updateStatusMessage = MutableStateFlow<String?>(null)
    val updateStatusMessage: StateFlow<String?> = _updateStatusMessage.asStateFlow()

    private val updateHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
    private val githubUpdateClient = GithubUpdateClient(updateHttpClient)
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null

    val currentAppVersion: String by lazy {
        try {
            @Suppress("DEPRECATION")
            getApplication<Application>().packageManager
                .getPackageInfo(getApplication<Application>().packageName, 0)
                .versionName ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    // ── Task Manager State ─────────────────────────────────────────
    private val _isLoadingProcesses = MutableStateFlow(false)
    val isLoadingProcesses: StateFlow<Boolean> = _isLoadingProcesses.asStateFlow()

    private val _processActionStatus = MutableStateFlow<String?>(null)
    val processActionStatus: StateFlow<String?> = _processActionStatus.asStateFlow()

    // Legacy single-PC alias flows (backward compatibility)
    val telemetry: StateFlow<TelemetryData> = selectedTelemetry
    val cpuTempHistory = selectedCpuTempHistory
    val gpuTempHistory = selectedGpuTempHistory
    val ramHistory = selectedRamHistory
    val gpuLoadHistory = selectedGpuLoadHistory
    val cpuFreqHistory = selectedCpuFreqHistory

    // Legacy serverIp / macAddress
    private val _serverIp = MutableStateFlow(prefs.getString("last_ip", "") ?: "")
    val serverIp: StateFlow<String> = _serverIp.asStateFlow()

    private val _macAddress = MutableStateFlow(prefs.getString("last_mac", "") ?: "")
    val macAddress: StateFlow<String> = _macAddress.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    // ── Remote Console ─────────────────────────────────────────────
    private val _selectedShell = MutableStateFlow("powershell")
    val selectedShell: StateFlow<String> = _selectedShell.asStateFlow()

    private val _consoleHistory = MutableStateFlow<List<ConsoleOutputEntry>>(emptyList())
    val consoleHistory: StateFlow<List<ConsoleOutputEntry>> = _consoleHistory.asStateFlow()

    private val _isExecuting = MutableStateFlow(false)
    val isExecuting: StateFlow<Boolean> = _isExecuting.asStateFlow()

    private var pendingShell = "powershell"
    private var pendingCmd = ""

    // ── Power Control & WoL ────────────────────────────────────────
    private val _powerStatus = MutableStateFlow<String?>(null)
    val powerStatus: StateFlow<String?> = _powerStatus.asStateFlow()

    // ── WebSocket clients per PC ───────────────────────────────────
    private val webSocketClients = mutableMapOf<String, TelemetryWebSocketClient>()

    // ── Initialization & Auto-Connect ──────────────────────────────
    init {
        viewModelScope.launch {
            // Check legacy migration
            val legacyIp = prefs.getString("last_ip", null)
            val legacyMac = prefs.getString("last_mac", null)
            pcRepo.checkAndMigrateLegacy(legacyIp, legacyMac)

            // Keep selectedPcId in sync with profiles and activeProfileId
            combine(profiles, activeProfileId) { list, activeId ->
                Pair(list, activeId)
            }.collect { (list, activeId) ->
                if (list.isEmpty()) {
                    _selectedPcId.value = null
                } else {
                    val currentSelected = _selectedPcId.value
                    val targetId = when {
                        currentSelected != null && list.any { it.id == currentSelected } -> currentSelected
                        activeId != null && list.any { it.id == activeId } -> activeId
                        else -> list.first().id
                    }
                    if (_selectedPcId.value != targetId) {
                        _selectedPcId.value = targetId
                    }
                }
            }
        }

        // Auto-connect to selected PC upon launch
        viewModelScope.launch {
            val initialPcId = selectedPcId.filterNotNull().first()
            if (_pcConnections.value[initialPcId]?.isConnected != true) {
                connectPc(initialPcId)
            }
        }

        // Keep selectedTabId always pointing to a visible tab
        viewModelScope.launch {
            visibleTabs.collect { visible ->
                if (visible.isNotEmpty() && visible.none { it.id == _selectedTabId.value }) {
                    _selectedTabId.value = visible.first().id
                }
            }
        }

        // Автопроверка GitHub-релиза по сохранённому интервалу (по умолчанию — при каждом запуске)
        viewModelScope.launch {
            val settings = pcRepo.getUpdateSettings().first()
            if (settings.interval.isDue(settings.lastCheckedAt)) {
                checkForUpdates(manual = false)
            }
        }
    }

    // ── PC Profile Management ──────────────────────────────────────

    fun addProfile(
        name: String,
        ip: String,
        mac: String = "",
        icon: PcIcon = PcIcon.COMPUTER,
        accentColor: Long? = null
    ) {
        viewModelScope.launch {
            val color = accentColor ?: pcRepo.nextColor()
            val profile = PcProfile(
                name = name.trim(),
                ip = ip.trim(),
                macAddress = mac.trim(),
                icon = icon,
                accentColor = color
            )
            pcRepo.addProfile(profile)
            _selectedPcId.value = profile.id
            connectPc(profile.id)
        }
    }

    fun updateProfile(profile: PcProfile) {
        viewModelScope.launch {
            pcRepo.updateProfile(profile)
            // If the IP of the currently connected PC changed, reconnect
            val client = webSocketClients[profile.id]
            if (client?.isConnected == true) {
                connectPc(profile.id)
            }
        }
    }

    fun removeProfile(id: String) {
        viewModelScope.launch {
            disconnectPc(id)
            pcRepo.removeProfile(id)
        }
    }

    fun selectProfile(id: String?, autoConnect: Boolean = true) {
        viewModelScope.launch {
            _selectedPcId.value = id
            if (id != null) {
                pcRepo.setActiveProfileId(id)
                if (autoConnect && _pcConnections.value[id]?.isConnected != true) {
                    connectPc(id)
                }
            }
        }
    }

    fun togglePcConnection(pcId: String) {
        val conn = _pcConnections.value[pcId]
        if (conn?.isConnected == true || conn?.isConnecting == true) {
            disconnectPc(pcId)
        } else {
            connectPc(pcId)
        }
    }

    fun retryConnection() {
        _selectedPcId.value?.let { connectPc(it) }
    }

    // ── Connection per PC ────────────────────────────────────────────

    fun connectPc(pcId: String) {
        viewModelScope.launch {
            val profile = profiles.value.find { it.id == pcId } ?: return@launch
            _errorMessage.value = null

            // Set state to CONNECTING immediately for responsive UI
            val currentConn = _pcConnections.value[pcId] ?: PcConnectionState(pcId = pcId)
            _pcConnections.value = _pcConnections.value + (pcId to currentConn.copy(
                connectionState = ConnectionState.CONNECTING,
                needsPin = false,
                pinErrorMsg = null
            ))

            // Clean up existing client if present
            webSocketClients.remove(pcId)?.disconnect()

            val client = TelemetryWebSocketClient(
                onMessage = { msg -> handleIncomingMessage(pcId, msg) },
                onConnected = {
                    // Сокет открыт — это ещё не авторизация: CONNECTED выставляем
                    // только после auth_result/телеметрии. Если устройство запомнено,
                    // сразу предъявляем токен. Если токена нет — диалог PIN показываем
                    // сразу, не дожидаясь auth_required: сервер без PIN (или старый)
                    // пришлёт телеметрию, и needsPin сам сбросится в её обработчике,
                    // а с PIN-сервером диалог просто подтвердится сообщением auth_required.
                    val prof = profiles.value.find { it.id == pcId }
                    if (prof != null && prof.authToken.isNotBlank()) {
                        val req = AuthRequest(
                            token = prof.authToken,
                            deviceId = prof.id,
                            deviceName = deviceName(),
                            lang = uiLanguage.value.code
                        )
                        webSocketClients[pcId]?.send(gson.toJson(req))
                    } else {
                        val conn = (_pcConnections.value[pcId]
                            ?: PcConnectionState(pcId = pcId, connectionState = ConnectionState.CONNECTING))
                        _pcConnections.value = _pcConnections.value + (pcId to conn.copy(needsPin = true))
                    }
                },
                onDisconnected = {
                    val conn = (_pcConnections.value[pcId] ?: PcConnectionState(pcId = pcId))
                        .copy(
                            connectionState = ConnectionState.DISCONNECTED,
                            needsPin = false,
                            pinErrorMsg = null
                        )
                    _pcConnections.value = _pcConnections.value + (pcId to conn)
                },
                onError = { error ->
                    _errorMessage.value = error
                    val conn = (_pcConnections.value[pcId] ?: PcConnectionState(pcId = pcId))
                        .copy(
                            connectionState = ConnectionState.DISCONNECTED,
                            needsPin = false,
                            pinErrorMsg = null
                        )
                    _pcConnections.value = _pcConnections.value + (pcId to conn)
                },
                languageProvider = { uiLanguage.value }
            )
            webSocketClients[pcId] = client
            client.connect(profile.ip)
        }
    }

    fun disconnectPc(pcId: String) {
        val client = webSocketClients.remove(pcId)
        client?.disconnect()
        val conn = (_pcConnections.value[pcId] ?: PcConnectionState(pcId = pcId))
            .copy(
                connectionState = ConnectionState.DISCONNECTED,
                needsPin = false,
                pinErrorMsg = null
            )
        _pcConnections.value = _pcConnections.value + (pcId to conn)
    }

    private fun deviceName(): String =
        "${Build.MANUFACTURER ?: ""} ${Build.MODEL ?: ""}".trim().ifBlank { "Android" }

    /** Отправить PIN от пользователя; remember — запомнить устройство токеном. */
    fun submitPin(pcId: String, pin: String, remember: Boolean) {
        val trimmed = pin.trim()
        if (trimmed.length != 4) return
        val conn = _pcConnections.value[pcId] ?: return
        _pcConnections.value = _pcConnections.value + (pcId to conn.copy(pinErrorMsg = null))
        val req = AuthRequest(
            pin = trimmed,
            deviceId = pcId,
            deviceName = deviceName(),
            remember = remember,
            lang = uiLanguage.value.code
        )
        webSocketClients[pcId]?.send(gson.toJson(req))
    }

    /** Отмена ввода PIN — явное отключение без автопереподключения. */
    fun cancelPin(pcId: String) {
        disconnectPc(pcId)
    }

    fun clearPinError(pcId: String) {
        val conn = _pcConnections.value[pcId] ?: return
        if (conn.pinErrorMsg != null) {
            _pcConnections.value = _pcConnections.value + (pcId to conn.copy(pinErrorMsg = null))
        }
    }

    // ── Message Handling per PC ───────────────────────────────────────

    private fun handleIncomingMessage(pcId: String, raw: String) {
        try {
            val packet = gson.fromJson(raw, ServerMessage::class.java)
            val currentConn = _pcConnections.value[pcId] ?: PcConnectionState(pcId = pcId, connectionState = ConnectionState.CONNECTED)

            when (packet.type) {
                "auth_required" -> {
                    val final = currentConn.copy(
                        connectionState = ConnectionState.CONNECTING,
                        needsPin = true
                    )
                    _pcConnections.value = _pcConnections.value + (pcId to final)
                }
                "auth_result" -> {
                    if (packet.success == true) {
                        val token = packet.token
                        if (!token.isNullOrBlank()) {
                            // Только атомарная правка: перезапись снимка профиля
                            // могла затереть токен параллельной записью MAC.
                            viewModelScope.launch {
                                pcRepo.updateProfileTransform(pcId) { it.copy(authToken = token) }
                            }
                        }
                        val final = currentConn.copy(
                            connectionState = ConnectionState.CONNECTED,
                            needsPin = false,
                            pinErrorMsg = null
                        )
                        _pcConnections.value = _pcConnections.value + (pcId to final)
                        viewModelScope.launch { pcRepo.updateLastConnected(pcId) }
                    } else {
                        val s = strings()
                        val errMsg = when (packet.reason) {
                            "too_many_attempts" -> s.fmt(
                                s.pinTooManyAttempts, packet.retryAfterSec ?: 60
                            )
                            "token_invalid" -> {
                                // Токен больше не доверен — забываем его и просим PIN
                                viewModelScope.launch {
                                    pcRepo.updateProfileTransform(pcId) { it.copy(authToken = "") }
                                }
                                s.pinExpired
                            }
                            else -> s.pinWrong
                        }
                        val final = currentConn.copy(
                            connectionState = ConnectionState.CONNECTING,
                            needsPin = true,
                            pinErrorMsg = errMsg
                        )
                        _pcConnections.value = _pcConnections.value + (pcId to final)
                    }
                }
                "telemetry" -> {
                    packet.data?.let { data ->
                        val h = updateHistories(currentConn, data)
                        val final = currentConn.copy(
                            connectionState = ConnectionState.CONNECTED,
                            needsPin = false,
                            pinErrorMsg = null,
                            telemetry = data,
                            cpuTempHistory = h.cpuTempHistory,
                            gpuTempHistory = h.gpuTempHistory,
                            ramHistory = h.ramHistory,
                            gpuLoadHistory = h.gpuLoadHistory,
                            cpuFreqHistory = h.cpuFreqHistory
                        )
                        _pcConnections.value = _pcConnections.value + (pcId to final)

                        // Auto-learn MAC address from telemetry for WoL.
                        // Атомарная правка текущего сохранённого профиля: снимок из
                        // profiles.value мог не включать только что выданный токен,
                        // и перезапись им затирала authToken (баг «помнить устройство»).
                        data.macAddress?.let { mac ->
                            if (mac.isNotBlank() && mac != "00:00:00:00:00:00") {
                                viewModelScope.launch {
                                    pcRepo.updateProfileTransform(pcId) { cur ->
                                        if (cur.macAddress.isBlank() || cur.macAddress != mac) {
                                            cur.copy(macAddress = mac)
                                        } else {
                                            cur
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                "exec_result" -> {
                    _isExecuting.value = false
                    val entry = ConsoleOutputEntry(
                        shell = pendingShell,
                        command = pendingCmd,
                        output = packet.output ?: "",
                        error = packet.error ?: "",
                        exitCode = packet.exitCode ?: 0
                    )
                    _consoleHistory.value = _consoleHistory.value + entry
                }
                "power_result" -> {
                    _powerStatus.value = packet.message ?: (if (packet.success == true) strings().actionDone else strings().actionError)
                }
                "processes_list" -> {
                    _isLoadingProcesses.value = false
                    val final = currentConn.copy(
                        connectionState = ConnectionState.CONNECTED,
                        needsPin = false,
                        pinErrorMsg = null,
                        processes = packet.processes ?: emptyList(),
                        processesUpdatedAt = packet.timestamp ?: System.currentTimeMillis()
                    )
                    _pcConnections.value = _pcConnections.value + (pcId to final)
                }
                "kill_process_result" -> {
                    val ok = packet.success == true
                    _processActionStatus.value = packet.message
                        ?: if (ok) strings().processEnded else strings().processEndFailed
                    if (ok && pcId == _selectedPcId.value) {
                        requestProcesses(showLoader = false)
                    }
                }
                else -> {
                    // Fallback for direct telemetry JSON without type
                    if (raw.contains("\"cpu\"") && raw.contains("\"gpu\"")) {
                        val direct = gson.fromJson(raw, TelemetryData::class.java)
                        val h = updateHistories(currentConn, direct)
                        val final = currentConn.copy(
                            connectionState = ConnectionState.CONNECTED,
                            needsPin = false,
                            pinErrorMsg = null,
                            telemetry = direct,
                            cpuTempHistory = h.cpuTempHistory,
                            gpuTempHistory = h.gpuTempHistory,
                            ramHistory = h.ramHistory,
                            gpuLoadHistory = h.gpuLoadHistory,
                            cpuFreqHistory = h.cpuFreqHistory
                        )
                        _pcConnections.value = _pcConnections.value + (pcId to final)
                    }
                }
            }
        } catch (_: Exception) {}
    }

    // ── Command and Power Execution ───────────────────────────────────

    fun executeCommand(command: String) {
        val cmd = command.trim()
        if (cmd.isEmpty()) return
        val activePc = _selectedPcId.value ?: return
        val conns = _pcConnections.value[activePc]
        if (conns?.isConnected != true) return

        val shell = _selectedShell.value
        pendingShell = shell
        pendingCmd = cmd
        _isExecuting.value = true

        val req = ExecCommandRequest(shell = shell, command = cmd, lang = uiLanguage.value.code)
        webSocketClients[activePc]?.send(gson.toJson(req))
    }

    fun sendPowerAction(action: String) {
        val activePc = _selectedPcId.value ?: return
        val conns = _pcConnections.value[activePc]
        if (conns?.isConnected != true) return
        val req = PowerActionRequest(action = action, lang = uiLanguage.value.code)
        webSocketClients[activePc]?.send(gson.toJson(req))
    }

    fun sendWakeOnLan(targetPcId: String? = null) {
        val s = strings()
        viewModelScope.launch(Dispatchers.IO) {
            val pcId = targetPcId ?: _selectedPcId.value
            val profile = profiles.value.find { it.id == pcId }
            val mac = profile?.macAddress?.takeIf { it.isNotBlank() } ?: _macAddress.value

            if (mac.isBlank() || mac == "00:00:00:00:00:00") {
                _powerStatus.value = s.macNotSpecified
                return@launch
            }

            try {
                val cleanMac = mac.replace("[:-]".toRegex(), "")
                if (cleanMac.length != 12) {
                    _powerStatus.value = s.fmt(s.macInvalidFormat, mac)
                    return@launch
                }

                val macBytes = ByteArray(6)
                for (i in 0 until 6) {
                    macBytes[i] = cleanMac.substring(i * 2, i * 2 + 2).toInt(16).toByte()
                }

                val bytes = ByteArray(6 + 16 * macBytes.size)
                for (i in 0 until 6) {
                    bytes[i] = 0xff.toByte()
                }
                for (i in 6 until bytes.size step macBytes.size) {
                    System.arraycopy(macBytes, 0, bytes, i, macBytes.size)
                }

                val broadcastIp = InetAddress.getByName("255.255.255.255")
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    val packet9 = DatagramPacket(bytes, bytes.size, broadcastIp, 9)
                    socket.send(packet9)
                    val packet7 = DatagramPacket(bytes, bytes.size, broadcastIp, 7)
                    socket.send(packet7)
                }
                val name = profile?.displayName ?: mac
                _powerStatus.value = s.fmt(s.wolSent, name)
            } catch (e: Exception) {
                _powerStatus.value = s.fmt(s.wolError, e.message)
            }
        }
    }

    fun updateIp(ip: String) {
        _serverIp.value = ip
    }

    fun updateMac(mac: String) {
        _macAddress.value = mac.trim()
        prefs.edit().putString("last_mac", mac.trim()).apply()
        _selectedPcId.value?.let { pcId ->
            viewModelScope.launch {
                pcRepo.updateProfileTransform(pcId) { it.copy(macAddress = mac.trim()) }
            }
        }
    }

    fun setShell(shell: String) {
        _selectedShell.value = shell
    }

    fun clearConsole() {
        _consoleHistory.value = emptyList()
    }

    fun dismissPowerStatus() {
        _powerStatus.value = null
    }

    fun dismissErrorMessage() {
        _errorMessage.value = null
    }

    // ── Task Manager Actions ────────────────────────────────────────

    fun requestProcesses(showLoader: Boolean = false) {
        val activePc = _selectedPcId.value ?: return
        val conns = _pcConnections.value[activePc]
        if (conns?.isConnected != true) return
        if (showLoader) {
            _isLoadingProcesses.value = true
        }
        val req = GetProcessesRequest(lang = uiLanguage.value.code)
        val sent = webSocketClients[activePc]?.send(gson.toJson(req)) ?: false
        if (!sent) {
            _isLoadingProcesses.value = false
        }
    }

    fun killProcess(pid: Int) {
        val activePc = _selectedPcId.value ?: return
        val conns = _pcConnections.value[activePc]
        if (conns?.isConnected != true) return
        val req = KillProcessRequest(pid = pid, lang = uiLanguage.value.code)
        webSocketClients[activePc]?.send(gson.toJson(req))
    }

    fun dismissProcessActionStatus() {
        _processActionStatus.value = null
    }

    // ── Tab Editing Actions ─────────────────────────────────────────

    fun selectTab(tabId: AppTabId) {
        _selectedTabId.value = tabId
    }

    fun saveTabConfigs(tabs: List<TabConfig>) {
        viewModelScope.launch {
            pcRepo.saveTabConfigs(tabs)
        }
    }

    fun resetTabConfigs() {
        viewModelScope.launch {
            pcRepo.saveTabConfigs(TabConfig.defaults())
        }
    }

    // ── Desk Mode Actions ───────────────────────────────────────────

    fun setDeskMode(enabled: Boolean) {
        _isDeskMode.value = enabled
    }

    fun toggleDeskMode() {
        _isDeskMode.value = !_isDeskMode.value
    }

    fun updateDeskSettings(settings: DeskModeSettings) {
        viewModelScope.launch {
            pcRepo.saveDeskModeSettings(settings)
        }
    }

    fun cycleDeskLayout() {
        val styles = DeskLayoutStyle.entries
        val current = deskSettings.value
        val nextIdx = (styles.indexOf(current.layoutStyle) + 1) % styles.size
        updateDeskSettings(current.copy(layoutStyle = styles[nextIdx]))
    }

    // ── GitHub Update Actions ───────────────────────────────────────

    fun setUpdateCheckInterval(interval: UpdateCheckInterval) {
        viewModelScope.launch {
            pcRepo.setUpdateCheckInterval(interval)
            val settings = pcRepo.getUpdateSettings().first()
            if (settings.interval.isDue(settings.lastCheckedAt)) {
                checkForUpdates(manual = false)
            }
        }
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_isDownloadingUpdate.value || updateCheckJob?.isActive == true) return
        updateCheckJob = viewModelScope.launch {
            _isCheckingForUpdate.value = true
            try {
                val info = withContext(Dispatchers.IO) {
                    githubUpdateClient.fetchLatestApkRelease()
                } ?: throw IllegalStateException("APK asset not found in the latest GitHub release")

                pcRepo.saveLastUpdateCheckAt(System.currentTimeMillis())
                if (GithubUpdateClient.isNewerVersion(info.version, currentAppVersion)) {
                    _availableUpdate.value = info
                    if (manual) {
                        _updatePromptDismissedVersion.value = null
                    }
                    _downloadedUpdatePath.value = existingDownloadedApk(info)?.absolutePath
                } else {
                    _availableUpdate.value = null
                    _downloadedUpdatePath.value = null
                    if (manual) {
                        _updateStatusMessage.value =
                            strings().fmt(strings().updateUpToDate, currentAppVersion)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (manual) {
                    _updateStatusMessage.value = strings().updateCheckFailed
                }
            } finally {
                _isCheckingForUpdate.value = false
            }
        }
    }

    fun dismissUpdatePrompt(info: AppUpdateInfo) {
        _updatePromptDismissedVersion.value = info.version
    }

    fun showAvailableUpdateAgain() {
        _availableUpdate.value?.let { _updatePromptDismissedVersion.value = null }
    }

    fun clearUpdateStatusMessage() {
        _updateStatusMessage.value = null
    }

    fun downloadAvailableUpdate() {
        val info = _availableUpdate.value ?: return
        if (_isDownloadingUpdate.value) return
        val target = updateApkFile(info)
        updateDownloadJob = viewModelScope.launch {
            _isDownloadingUpdate.value = true
            _updateDownloadProgress.value = 0f
            try {
                val existing = withContext(Dispatchers.IO) {
                    if (downloadedApkMatches(target, info)) target else null
                }
                val downloaded = existing ?: withContext(Dispatchers.IO) {
                    if (target.exists()) target.delete()
                    githubUpdateClient.downloadApk(info, target) { progress ->
                        _updateDownloadProgress.value = progress
                    }
                }
                _downloadedUpdatePath.value = downloaded.absolutePath
                _updateStatusMessage.value = strings().updateDownloadedReady
            } catch (e: CancellationException) {
                target.delete()
                throw e
            } catch (_: Exception) {
                target.delete()
                _updateStatusMessage.value = strings().updateDownloadFailed
            } finally {
                _isDownloadingUpdate.value = false
                _updateDownloadProgress.value = null
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
    }

    fun installDownloadedUpdate() {
        val path = _downloadedUpdatePath.value
        if (path.isNullOrBlank()) {
            downloadAvailableUpdate()
            return
        }

        val app = getApplication<Application>()
        val file = File(path)
        if (!file.isFile) {
            _downloadedUpdatePath.value = null
            downloadAvailableUpdate()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !app.packageManager.canRequestPackageInstalls()
        ) {
            _updateStatusMessage.value = strings().updateInstallPermission
            try {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${app.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                app.startActivity(intent)
            } catch (_: Exception) {
                // Статус выше уже объясняет, что нужно сделать вручную.
            }
            return
        }

        try {
            val uri = FileProvider.getUriForFile(
                app,
                "${app.packageName}.fileprovider",
                file
            )
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            app.startActivity(intent)
            _availableUpdate.value?.let { _updatePromptDismissedVersion.value = it.version }
        } catch (_: Exception) {
            _updateStatusMessage.value = strings().updateDownloadFailed
        }
    }

    private fun updateApkFile(info: AppUpdateInfo): File {
        val app = getApplication<Application>()
        val dir = File(app.cacheDir, "updates").apply { mkdirs() }
        val safeName = info.assetName.substringAfterLast('/')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .ifBlank { "DashKotlin.apk" }
        return File(dir, safeName)
    }

    private fun existingDownloadedApk(info: AppUpdateInfo): File? {
        val file = updateApkFile(info)
        return if (downloadedApkMatches(file, info)) file else null
    }

    private fun downloadedApkMatches(file: File, info: AppUpdateInfo): Boolean {
        if (!file.isFile) return false
        if (info.sizeBytes > 0 && file.length() != info.sizeBytes) return false
        val expected = info.sha256?.takeIf { it.isNotBlank() } ?: return true
        return try {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
                .equals(expected, ignoreCase = true)
        } catch (_: Exception) {
            false
        }
    }

    private fun updateHistories(
        conn: PcConnectionState,
        data: TelemetryData
    ): PcConnectionState {
        val cpuTemp = conn.cpuTempHistory.toMutableList()
        val gpuTemp = conn.gpuTempHistory.toMutableList()
        val ram = conn.ramHistory.toMutableList()
        val gpuLoad = conn.gpuLoadHistory.toMutableList()
        val cpuFreq = conn.cpuFreqHistory.toMutableList()

        data.cpu.temperature?.let { addH(cpuTemp, it) }
        data.cpu.frequency?.let { addH(cpuFreq, it) }
        data.gpu.temperature?.let { addH(gpuTemp, it) }
        data.gpu.usagePercent?.let { addH(gpuLoad, it) }
        data.ram.usagePercent?.let { addH(ram, it) }

        return conn.copy(
            cpuTempHistory = cpuTemp,
            gpuTempHistory = gpuTemp,
            ramHistory = ram,
            gpuLoadHistory = gpuLoad,
            cpuFreqHistory = cpuFreq
        )
    }

    private fun addH(list: MutableList<Float>, value: Float, maxSize: Int = 60) {
        list.add(value)
        while (list.size > maxSize) list.removeAt(0)
    }

    override fun onCleared() {
        super.onCleared()
        webSocketClients.values.forEach { it.disconnect() }
        webSocketClients.clear()
    }
}
