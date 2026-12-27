package de.mikebrot.nesthubos

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class DualLauncherState(
    val activeMode: String = MODE_CUSTOM_OS, // "custom_os" | "nest_hub_original"
    val defaultLauncher: String = DEFAULT_ASK, // "ask" | "custom_os" | "nest_hub_original"
    val chooserTimeoutSeconds: Int = 5, // 0 = direkter Dialog ohne Timeout, 1..30 = Auto-Auswahl
    val showSoftwareNavBar: Boolean = true,
    val systemHomeHookEnabled: Boolean = true,
    val switchCount: Int = 0,
    val lastSwitchAt: String = "",
    val lastSwitchReason: String = "Initialisiert",
    val revision: Long = 1L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("activeMode", activeMode)
        .put("defaultLauncher", defaultLauncher)
        .put("chooserTimeoutSeconds", chooserTimeoutSeconds.coerceIn(0, 30))
        .put("showSoftwareNavBar", showSoftwareNavBar)
        .put("systemHomeHookEnabled", systemHomeHookEnabled)
        .put("switchCount", switchCount)
        .put("lastSwitchAt", lastSwitchAt)
        .put("lastSwitchReason", lastSwitchReason)
        .put("revision", revision)

    companion object {
        const val MODE_CUSTOM_OS = "custom_os"
        const val MODE_ORIGINAL = "nest_hub_original"

        const val DEFAULT_ASK = "ask"
        const val DEFAULT_CUSTOM_OS = "custom_os"
        const val DEFAULT_ORIGINAL = "nest_hub_original"

        val VALID_MODES = listOf(MODE_CUSTOM_OS, MODE_ORIGINAL)
        val VALID_DEFAULTS = listOf(DEFAULT_ASK, DEFAULT_CUSTOM_OS, DEFAULT_ORIGINAL)

        fun fromJson(obj: JSONObject): DualLauncherState = DualLauncherState(
            activeMode = obj.optString("activeMode", MODE_CUSTOM_OS).takeIf { it in VALID_MODES } ?: MODE_CUSTOM_OS,
            defaultLauncher = obj.optString("defaultLauncher", DEFAULT_ASK).takeIf { it in VALID_DEFAULTS } ?: DEFAULT_ASK,
            chooserTimeoutSeconds = obj.optInt("chooserTimeoutSeconds", 5).coerceIn(0, 30),
            showSoftwareNavBar = obj.optBoolean("showSoftwareNavBar", true),
            systemHomeHookEnabled = obj.optBoolean("systemHomeHookEnabled", true),
            switchCount = obj.optInt("switchCount", 0).coerceAtLeast(0),
            lastSwitchAt = obj.optString("lastSwitchAt", ""),
            lastSwitchReason = obj.optString("lastSwitchReason", "Initialisiert"),
            revision = obj.optLong("revision", 1L),
        )
    }
}

/**
 * Runtime callbacks connecting DualLauncherManager to real Cast / DashHub / System launcher hooks
 * so switching between "Nest Hub Original" and "Nest Hub Custom OS" happens live without app restart.
 */
interface DualLauncherBridge {
    fun activateCustomOsOnDisplay(): String
    fun activateOriginalNestHubOnDisplay(): String
}

/**
 * Manages the Dual-Launcher system state (`dual_launcher.json`), parallel orchestration of
 * "Nest Hub Original" and "Nest Hub Custom OS", Software-Home-Bar preferences, and system HOME hook.
 */
class DualLauncherManager(
    private val stateFile: File,
    private val logger: DebugLogStore,
    private val bridge: DualLauncherBridge? = null,
) {
    private val lock = Any()
    private val listeners = mutableListOf<(DualLauncherState) -> Unit>()
    private val tsFmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)

    @Volatile
    private var state: DualLauncherState = loadFromDisk()

    fun getState(): DualLauncherState = state

    fun addListener(listener: (DualLauncherState) -> Unit) {
        synchronized(lock) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: (DualLauncherState) -> Unit) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    /**
     * Switches seamlessly between "custom_os" and "nest_hub_original" without restarting the app.
     */
    fun switchMode(targetMode: String, reason: String = "Benutzerauswahl"): DualLauncherState {
        val valid = targetMode.takeIf { it in DualLauncherState.VALID_MODES }
            ?: throw IllegalArgumentException("Ungültiger Launcher-Modus: $targetMode")

        val bridgeNote = try {
            when (valid) {
                DualLauncherState.MODE_CUSTOM_OS -> bridge?.activateCustomOsOnDisplay() ?: "Custom OS aktiv"
                DualLauncherState.MODE_ORIGINAL -> bridge?.activateOriginalNestHubOnDisplay() ?: "Nest Hub Original aktiv"
                else -> ""
            }
        } catch (e: Exception) {
            logger.log("Dual-Launcher Wechsel-Hinweis ($valid): ${e.message}", "WARN", "LAUNCHER")
            "Lokal umgeschaltet (${e.message})"
        }

        val now = synchronized(lock) { tsFmt.format(Date()) }
        val next = updateState("Dual-Launcher gewechselt -> $valid ($reason | $bridgeNote)") { cur ->
            cur.copy(
                activeMode = valid,
                switchCount = cur.switchCount + 1,
                lastSwitchAt = now,
                lastSwitchReason = "$reason · $bridgeNote",
            )
        }
        return next
    }

    fun updateSettings(
        defaultLauncher: String? = null,
        chooserTimeoutSeconds: Int? = null,
        showSoftwareNavBar: Boolean? = null,
        systemHomeHookEnabled: Boolean? = null,
    ): DualLauncherState {
        return updateState("Dual-Launcher Einstellungen aktualisiert") { cur ->
            cur.copy(
                defaultLauncher = defaultLauncher?.takeIf { it in DualLauncherState.VALID_DEFAULTS } ?: cur.defaultLauncher,
                chooserTimeoutSeconds = chooserTimeoutSeconds?.coerceIn(0, 30) ?: cur.chooserTimeoutSeconds,
                showSoftwareNavBar = showSoftwareNavBar ?: cur.showSoftwareNavBar,
                systemHomeHookEnabled = systemHomeHookEnabled ?: cur.systemHomeHookEnabled,
            )
        }
    }

    fun applySystemHomeAliasState(context: Context, enabled: Boolean) {
        runCatching {
            val pm = context.packageManager
            val comp = ComponentName(context.packageName, "${context.packageName}.DualLauncherHomeAlias")
            val newState = if (enabled) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
            pm.setComponentEnabledSetting(comp, newState, PackageManager.DONT_KILL_APP)
            updateSettings(systemHomeHookEnabled = enabled)
            logger.log("Android HOME-Launcher-Hook ${if (enabled) "aktiviert" else "deaktiviert"}.", "INFO", "LAUNCHER")
        }.onFailure { e ->
            logger.log("HOME-Launcher-Hook konnte nicht umgeschaltet werden: ${e.message}", "WARN", "LAUNCHER")
        }
    }

    /**
     * Finds and launches another installed Android HOME launcher (e.g. Stock Android / Google Home)
     * when the user explicitly wants to jump to the original Android OS launcher.
     */
    fun findExternalHomePackages(context: Context): List<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val matches = context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return matches
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != context.packageName }
            .distinct()
    }

    fun openExternalHomeLauncher(context: Context): Boolean {
        val others = findExternalHomePackages(context)
        val targetPkg = others.firstOrNull() ?: return false
        val launchIntent = context.packageManager.getLaunchIntentForPackage(targetPkg)
            ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                `package` = targetPkg
            }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            logger.log("Externer Original-Launcher gestartet: $targetPkg", "INFO", "LAUNCHER")
            true
        }.getOrDefault(false)
    }

    private fun updateState(
        logMsg: String,
        transform: (DualLauncherState) -> DualLauncherState,
    ): DualLauncherState {
        val next: DualLauncherState
        val notify: List<(DualLauncherState) -> Unit>
        synchronized(lock) {
            next = transform(state).copy(revision = state.revision + 1L)
            persistLocked(next)
            state = next
            notify = listeners.toList()
        }
        logger.log(logMsg, "INFO", "LAUNCHER")
        notify.forEach { runCatching { it(next) } }
        return next
    }

    fun reloadFromDisk(): DualLauncherState {
        val reloaded = loadFromDisk()
        val notify: List<(DualLauncherState) -> Unit>
        synchronized(lock) {
            state = reloaded.copy(revision = state.revision + 1L)
            notify = listeners.toList()
        }
        logger.log("Dual-Launcher-Status neu von Disk geladen (${state.activeMode}).", "INFO", "LAUNCHER")
        notify.forEach { runCatching { it(state) } }
        return state
    }

    private fun loadFromDisk(): DualLauncherState {
        synchronized(lock) {
            if (!stateFile.exists()) return DualLauncherState()
            return try {
                DualLauncherState.fromJson(JSONObject(stateFile.readText(Charsets.UTF_8)))
            } catch (_: Exception) {
                DualLauncherState()
            }
        }
    }

    private fun persistLocked(s: DualLauncherState) {
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(s.toJson().toString(2) + "\n", Charsets.UTF_8)
    }
}

/**
 * Persistent Android Foreground Service keeping DashHub HTTP server, Cast Keep-Alive,
 * Automation Schedules, and Dual-Launcher switching alive reliably across Android 8-15.
 */
class DualLauncherService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): DualLauncherService = this@DualLauncherService
    }

    private val binder = LocalBinder()

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val state = NestHubAppState.getInstance(applicationContext)
        val action = intent?.action
        if (action == ACTION_STOP_SERVICE) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        promoteToForeground(state)

        when (action) {
            ACTION_SWITCH_CUSTOM_OS -> state.bgExecutor.execute {
                state.dualLauncherManager.switchMode(DualLauncherState.MODE_CUSTOM_OS, "Notification-Service")
                promoteToForeground(state)
            }
            ACTION_SWITCH_ORIGINAL -> state.bgExecutor.execute {
                state.dualLauncherManager.switchMode(DualLauncherState.MODE_ORIGINAL, "Notification-Service")
                promoteToForeground(state)
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private fun ensureNotificationChannel() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            val channel = android.app.NotificationChannel(
                CHANNEL_ID,
                "Nest Hub Custom OS Dienst",
                android.app.NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Hält DashHub-Server, Cast Keep-Alive, Zeitpläne und Dual-Launcher stabil aktiv."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun promoteToForeground(state: NestHubAppState) {
        runCatching {
            val modeLabel = if (state.dualLauncherManager.getState().activeMode == DualLauncherState.MODE_ORIGINAL) {
                "Nest Hub Original"
            } else {
                "Custom OS"
            }
            val serverInfo = if (state.dashHubServer.isRunning) state.dashHubServer.lanUrl else "DashHub bereit"
            val openAppIntent = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val piFlags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
            val contentPi = android.app.PendingIntent.getActivity(this, 100, openAppIntent, piFlags)

            val customPi = android.app.PendingIntent.getService(
                this,
                101,
                Intent(this, DualLauncherService::class.java).setAction(ACTION_SWITCH_CUSTOM_OS),
                piFlags,
            )
            val origPi = android.app.PendingIntent.getService(
                this,
                102,
                Intent(this, DualLauncherService::class.java).setAction(ACTION_SWITCH_ORIGINAL),
                piFlags,
            )

            val notification = androidx.core.app.NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Nest Hub Custom OS · $modeLabel")
                .setContentText(serverInfo)
                .setOngoing(true)
                .setContentIntent(contentPi)
                .addAction(0, "Custom OS", customPi)
                .addAction(0, "Original", origPi)
                .build()

            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "nesthub_custom_os_service"
        const val NOTIFICATION_ID = 1901
        const val ACTION_SWITCH_CUSTOM_OS = "de.mikebrot.nesthubos.ACTION_SWITCH_CUSTOM_OS"
        const val ACTION_SWITCH_ORIGINAL = "de.mikebrot.nesthubos.ACTION_SWITCH_ORIGINAL"
        const val ACTION_STOP_SERVICE = "de.mikebrot.nesthubos.ACTION_STOP_SERVICE"
    }
}
