package de.mikebrot.nesthubos

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Process-scoped runtime holder so rotating between Portrait and Landscape never disconnects
 * active Google Cast V2 TLS sessions, DashHub HTTP server, Media streams, Smart-Home state, or AI sessions.
 */
class NestHubAppState private constructor(appContext: Context) {

    val context: Context = appContext.applicationContext
    val bgExecutor: ExecutorService = Executors.newCachedThreadPool()
    val logStore = DebugLogStore(File(context.filesDir, "debug.log"))
    val layoutStore = DashboardLayoutStore(File(context.filesDir, "dashboard_layout.json"), logStore)
    val castClient = NestHubCastClient(logStore).also { client ->
        client.onConnectionLost = { _ ->
            uiCallbacks?.onCastConnectionChanged(false, "")
        }
    }
    val discoveryManager = CastDiscoveryManager(context, logStore)
    val updater = GitHubUpdater(logStore)
    val diagnostics = DiagnosticsRunner(logStore)
    val mediaController: MediaStreamController = MediaStreamController(
        stateFile = File(context.filesDir, "media_state.json"),
        logger = logStore,
    )
    val smartHomeManager: SmartHomeManager = SmartHomeManager(
        devicesFile = File(context.filesDir, "smarthome_devices.json"),
        credentialsFile = File(context.filesDir, "smarthome_credentials.json"),
        logger = logStore,
    )
    val aiManager: AiAssistantManager = AiAssistantManager(
        configFile = File(context.filesDir, "ai_config.json"),
        logger = logStore,
        actionBridge = { directive -> handleAiDirective(directive) },
    )
    val backupDir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "backups").apply { mkdirs() }
    val backupManager: NestHubBackupManager = NestHubBackupManager(
        defaultBackupDir = backupDir,
        appFilesDir = context.filesDir,
        logger = logStore,
        castStatusProvider = { castClient.getStatusSnapshot() },
    )
    val presetManager: LayoutPresetManager = LayoutPresetManager(
        presetsFile = File(context.filesDir, "layout_presets.json"),
        layoutStore = layoutStore,
        logger = logStore,
    )
    val appDrawerManager: LocalAppDrawerManager = LocalAppDrawerManager(
        context = context,
        logger = logStore,
    )
    private val pickedLocalFiles = java.util.concurrent.ConcurrentHashMap<String, File>()

    fun registerPickedLocalFile(file: File): String {
        val token = UUID.randomUUID().toString().take(10)
        pickedLocalFiles[token] = file
        return token
    }

    fun resolvePickedLocalFile(token: String): File? = pickedLocalFiles[token]

    private val dualLauncherBridge: DualLauncherBridge = object : DualLauncherBridge {
        override fun activateCustomOsOnDisplay(): String {
            val port = uiCallbacks?.getPreferredDashPort() ?: 8765
            val url = if (dashHubServer.isRunning) dashHubServer.lanUrl else dashHubServer.start(port)
            uiCallbacks?.onServerStateChanged(true, url)
            return if (castClient.isConnected) {
                castClient.castDashboardUrl(url, force = true)
                "Custom OS live auf Nest Hub ($url)"
            } else {
                "Custom OS lokal aktiv ($url)"
            }
        }

        override fun activateOriginalNestHubOnDisplay(): String {
            return if (castClient.isConnected) {
                castClient.stopActiveApp()
                "DashCast beendet -> Original Nest Hub aktiv"
            } else {
                "Original-Launcher-Modus aktiv"
            }
        }
    }

    val dualLauncherManager: DualLauncherManager = DualLauncherManager(
        stateFile = File(context.filesDir, "dual_launcher.json"),
        logger = logStore,
        bridge = dualLauncherBridge,
    )

    @Volatile var uiCallbacks: RuntimeUiCallbacks? = null
    val startupInitialized = AtomicBoolean(false)

    interface RuntimeUiCallbacks {
        fun onServerStateChanged(running: Boolean, url: String)
        fun onCastConnectionChanged(connected: Boolean, host: String)
        fun getPreferredDashPort(): Int
    }

    private fun handleAiDirective(directive: String): String? {
        val parts = directive.split(":", limit = 2).map { it.trim() }
        val kind = parts.getOrNull(0)?.uppercase(Locale.US) ?: return null
        val arg = parts.getOrNull(1).orEmpty()
        return when (kind) {
            "MEDIA" -> {
                mediaController.playStream(arg, openMiniPlayer = true)
                "Stream gestartet: $arg"
            }
            "IOT" -> {
                val sub = arg.split(Regex("\\s+"))
                val devId = sub.getOrNull(0).orEmpty()
                val act = sub.getOrNull(1) ?: "toggle"
                val dev = smartHomeManager.executeAction(devId, act)
                "IoT ${dev.name}: ${dev.lastStatusText}"
            }
            "NOTE" -> {
                val sub = arg.split("|", limit = 2)
                val title = sub[0].trim().ifEmpty { "KI-Notiz" }
                val body = sub.getOrNull(1)?.trim().orEmpty()
                layoutStore.addWidget(DashboardWidget("w-${UUID.randomUUID().toString().take(8)}", "note", title, body, "#A371F7"))
                "Kachel angelegt: $title"
            }
            "SCRIPT" -> {
                val res = scriptManager.executeById(arg, sourceEvent = "ai_assistant")
                "Skript ${res.scriptName}: RC=${res.exitCode}"
            }
            "LAUNCHER" -> {
                val target = if (arg.contains("orig", ignoreCase = true)) {
                    DualLauncherState.MODE_ORIGINAL
                } else {
                    DualLauncherState.MODE_CUSTOM_OS
                }
                val next = dualLauncherManager.switchMode(target, "KI-Befehl")
                "Launcher gewechselt: ${next.activeMode}"
            }
            else -> null
        }
    }

    private val runtimeBridge: ScriptRuntimeBridge = object : ScriptRuntimeBridge {
        override fun getDashHubUrl(): String = dashHubServer.lanUrl

        override fun startDashHubServer(port: Int?): String {
            val targetPort = port ?: (uiCallbacks?.getPreferredDashPort() ?: 8765)
            val url = dashHubServer.start(targetPort)
            uiCallbacks?.onServerStateChanged(true, url)
            return url
        }

        override fun stopDashHubServer() {
            dashHubServer.stop()
            uiCallbacks?.onServerStateChanged(false, "")
        }

        override fun connectCast(host: String, port: Int) {
            val snap = castClient.connect(host, port)
            uiCallbacks?.onCastConnectionChanged(true, snap.host)
        }

        override fun castUrl(url: String) {
            castClient.castDashboardUrl(url, force = true)
        }

        override fun setVolume(percent: Int) {
            castClient.setVolume(percent / 100.0)
        }

        override fun setMuted(muted: Boolean) {
            castClient.setMuted(muted)
        }

        override fun stopCastApp() {
            castClient.stopActiveApp()
        }

        override fun addDashboardNote(title: String, body: String) {
            layoutStore.addWidget(
                DashboardWidget(
                    id = "w-${UUID.randomUUID().toString().take(8)}",
                    type = "note",
                    title = title,
                    subtitle = body,
                    accentColor = "#3FB950",
                    colSpan = 1,
                    enabled = true,
                ),
            )
        }

        override fun playMediaStream(url: String) {
            mediaController.playStream(url, openMiniPlayer = true)
        }

        override fun stopMediaStream() {
            mediaController.stopStream(closeMini = false)
        }

        override fun triggerIotDevice(deviceId: String, action: String) {
            smartHomeManager.executeAction(deviceId, action)
        }

        override fun askLocalAi(prompt: String): String {
            return aiManager.sendPrompt(prompt).lastAssistantReply
        }
    }

    val scriptManager: ScriptManager = ScriptManager(
        scriptsFile = File(context.filesDir, "scripts.json"),
        workDir = context.filesDir,
        logger = logStore,
        runtimeBridge = runtimeBridge,
    )

    val scheduleManager: ScheduleManager = ScheduleManager(
        schedulesFile = File(context.filesDir, "schedules.json"),
        logger = logStore,
        actionExecutor = { sched -> executeScheduleAction(sched) },
    ).also { it.start() }

    private fun executeScheduleAction(sched: AutomationSchedule): String {
        return when (sched.actionType) {
            "switch_preset" -> {
                val targetId = sched.actionTarget.ifBlank { presetManager.listPresets().firstOrNull()?.id.orEmpty() }
                val cfg = presetManager.loadPreset(targetId)
                "Preset geladen (${cfg.widgets.size} Kacheln)"
            }
            "switch_launcher" -> {
                val mode = if (sched.actionTarget.contains("orig", ignoreCase = true)) {
                    DualLauncherState.MODE_ORIGINAL
                } else {
                    DualLauncherState.MODE_CUSTOM_OS
                }
                val st = dualLauncherManager.switchMode(mode, "Zeitplan: ${sched.name}")
                "Launcher -> ${st.activeMode}"
            }
            "run_script" -> {
                val res = scriptManager.executeById(sched.actionTarget, sourceEvent = "schedule:${sched.id}")
                "Skript ${res.scriptName} (RC=${res.exitCode})"
            }
            "iot_action" -> {
                val parts = sched.actionTarget.trim().split(Regex("\\s+"))
                val devId = parts.getOrNull(0).orEmpty()
                val act = parts.getOrNull(1) ?: "toggle"
                val dev = smartHomeManager.executeAction(devId, act)
                "IoT ${dev.name}: ${dev.lastStatusText}"
            }
            "media_play" -> {
                val url = sched.actionTarget.ifBlank { MediaStreamController.BUILTIN_PRESETS.first().url }
                val st = mediaController.playStream(url, openMiniPlayer = true)
                "Stream aktiv: ${st.title}"
            }
            "media_stop" -> {
                mediaController.stopStream(closeMini = true)
                "Media gestoppt"
            }
            "ai_prompt" -> {
                val prompt = sched.actionTarget.ifBlank { "Kurzes System- und Tages-Briefing." }
                val st = aiManager.sendPrompt(prompt)
                "KI: ${st.lastAssistantReply.take(70)}"
            }
            "create_snapshot" -> {
                val host = sched.actionTarget.ifBlank { castClient.getStatusSnapshot().host }.ifBlank { "127.0.0.1" }
                val res = backupManager.createWifiDeviceSnapshot(host = host)
                if (res.success) "Snapshot: ${res.fileName}" else res.detail
            }
            else -> "Unbekannte Aktion: ${sched.actionType}"
        }
    }

    fun reloadLayoutAfterRestore() {
        reloadAllManagersAfterRestore()
    }

    fun reloadAllManagersAfterRestore() {
        val layoutFile = File(context.filesDir, "dashboard_layout.json")
        if (layoutFile.exists()) {
            runCatching { layoutStore.replaceFromJson(layoutFile.readText(Charsets.UTF_8)) }
        }
        runCatching { presetManager.reloadFromDisk() }
        runCatching { scriptManager.reloadFromDisk() }
        runCatching { scheduleManager.reloadFromDisk() }
        runCatching { smartHomeManager.reloadFromDisk() }
        runCatching { aiManager.reloadFromDisk() }
        runCatching { dualLauncherManager.reloadFromDisk() }
        runCatching { mediaController.reloadFromDisk() }
        logStore.log("Alle Custom-OS-Manager nach Snapshot-Restore live neu geladen.", "INFO", "BACKUP")
    }

    val dashHubServer: DashHubHttpServer = DashHubHttpServer(
        logger = logStore,
        statsProvider = { buildAndroidStats() },
        layoutStore = layoutStore,
        scriptManager = scriptManager,
        mediaController = mediaController,
        smartHomeManager = smartHomeManager,
        aiManager = aiManager,
        dualLauncherManager = dualLauncherManager,
        presetManager = presetManager,
        appDrawerManager = appDrawerManager,
        localMediaFileProvider = { token -> resolvePickedLocalFile(token) },
        scheduleManager = scheduleManager,
        castClient = castClient,
    )

    private fun buildAndroidStats(): JSONObject {
        val now = Date()
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)
        val dateFmt = SimpleDateFormat("EEEE, dd.MM.yyyy", Locale.GERMANY)
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = if (level >= 0 && scale > 0) (level * 100) / scale else null

        return JSONObject()
            .put("hostname", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("os", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            .put("time", timeFmt.format(now))
            .put("date", dateFmt.format(now))
            .put("ram_used_mb", usedMb)
            .put("ram_total_mb", maxMb)
            .put("lan_ip", DashHubHttpServer.detectLanIpv4())
            .put("battery_percent", batteryPct)
    }

    companion object {
        @Volatile
        private var instance: NestHubAppState? = null

        fun getInstance(context: Context): NestHubAppState {
            return instance ?: synchronized(this) {
                instance ?: NestHubAppState(context).also { instance = it }
            }
        }
    }
}
