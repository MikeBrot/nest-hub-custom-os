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
 * the active Google Cast V2 TLS session, Keep-Alive loop, or running DashHub HTTP server.
 */
class NestHubAppState private constructor(appContext: Context) {

    val context: Context = appContext.applicationContext
    val bgExecutor: ExecutorService = Executors.newCachedThreadPool()
    val logStore = DebugLogStore(File(context.filesDir, "debug.log"))
    val layoutStore = DashboardLayoutStore(File(context.filesDir, "dashboard_layout.json"), logStore)
    val castClient = NestHubCastClient(logStore)
    val discoveryManager = CastDiscoveryManager(context, logStore)
    val updater = GitHubUpdater(logStore)
    val diagnostics = DiagnosticsRunner(logStore)
    val backupDir: File = File(context.getExternalFilesDir(null) ?: context.filesDir, "backups").apply { mkdirs() }
    val backupManager: NestHubBackupManager = NestHubBackupManager(
        defaultBackupDir = backupDir,
        appFilesDir = context.filesDir,
        logger = logStore,
        castStatusProvider = { castClient.getStatusSnapshot() },
    )

    @Volatile var uiCallbacks: RuntimeUiCallbacks? = null
    val startupInitialized = AtomicBoolean(false)

    interface RuntimeUiCallbacks {
        fun onServerStateChanged(running: Boolean, url: String)
        fun onCastConnectionChanged(connected: Boolean, host: String)
        fun getPreferredDashPort(): Int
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
    }

    val scriptManager: ScriptManager = ScriptManager(
        scriptsFile = File(context.filesDir, "scripts.json"),
        workDir = context.filesDir,
        logger = logStore,
        runtimeBridge = runtimeBridge,
    )

    val dashHubServer: DashHubHttpServer = DashHubHttpServer(
        logger = logStore,
        statsProvider = { buildAndroidStats() },
        layoutStore = layoutStore,
        scriptManager = scriptManager,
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
