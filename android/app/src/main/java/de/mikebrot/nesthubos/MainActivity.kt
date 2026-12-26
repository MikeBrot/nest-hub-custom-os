package de.mikebrot.nesthubos

import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.tabs.TabLayout
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val bgExecutor = Executors.newCachedThreadPool()

    private lateinit var logStore: DebugLogStore
    private lateinit var castClient: NestHubCastClient
    private lateinit var discoveryManager: CastDiscoveryManager
    private lateinit var dashHubServer: DashHubHttpServer
    private lateinit var updater: GitHubUpdater
    private lateinit var diagnostics: DiagnosticsRunner

    private lateinit var tvUpdateBadge: TextView
    private lateinit var tvConnStatus: TextView
    private lateinit var spDevices: Spinner
    private lateinit var etHost: EditText
    private lateinit var etPort: EditText
    private lateinit var seekVolume: SeekBar
    private lateinit var etDashTitle: EditText
    private lateinit var etDashPort: EditText
    private lateinit var etDashIframe: EditText
    private lateinit var btnToggleServer: MaterialButton
    private lateinit var tvServerUrl: TextView
    private lateinit var etCastUrl: EditText
    private lateinit var cbForceReload: CheckBox
    private lateinit var cbKeepAlive: CheckBox
    private lateinit var etKeepAliveSec: EditText
    private lateinit var tvDiagResult: TextView
    private lateinit var tvLocalCommit: TextView
    private lateinit var tvRemoteCommit: TextView
    private lateinit var tvUpdateDetail: TextView
    private lateinit var cbAutoUpdate: CheckBox
    private lateinit var svLog: ScrollView
    private lateinit var tvLogConsole: TextView

    private val discoveredDevices = mutableListOf<DiscoveredCastDevice>()
    private lateinit var deviceAdapter: ArrayAdapter<String>
    private var muted = false
    private var latestApkUrl: String? = null

    private val logListener: (String) -> Unit = { line ->
        runOnUiThread {
            appendLogLine(line)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        logStore = DebugLogStore(File(filesDir, "debug.log"))
        castClient = NestHubCastClient(logStore)
        discoveryManager = CastDiscoveryManager(this, logStore)
        dashHubServer = DashHubHttpServer(logStore) { buildAndroidStats() }
        updater = GitHubUpdater(logStore)
        diagnostics = DiagnosticsRunner(logStore)

        bindViews()
        setupTabs()
        loadPreferences()
        setupListeners()

        // Populate existing debug.log and subscribe live
        val recent = logStore.readRecent(300)
        tvLogConsole.text = if (recent.isEmpty()) "" else recent.joinToString("\n") + "\n"
        logStore.addListener(logListener)

        logStore.log(
            "Nest Hub Custom OS Android v${BuildConfig.VERSION_NAME} gestartet (Software-Modus: DashHub / Cast V2).",
            "INFO",
            "GUI",
        )

        if (cbAutoUpdate.isChecked) {
            runUpdateCheck()
        }
    }

    private fun bindViews() {
        tvUpdateBadge = findViewById(R.id.tvUpdateBadge)
        tvConnStatus = findViewById(R.id.tvConnStatus)
        spDevices = findViewById(R.id.spDevices)
        etHost = findViewById(R.id.etHost)
        etPort = findViewById(R.id.etPort)
        seekVolume = findViewById(R.id.seekVolume)
        etDashTitle = findViewById(R.id.etDashTitle)
        etDashPort = findViewById(R.id.etDashPort)
        etDashIframe = findViewById(R.id.etDashIframe)
        btnToggleServer = findViewById(R.id.btnToggleServer)
        tvServerUrl = findViewById(R.id.tvServerUrl)
        etCastUrl = findViewById(R.id.etCastUrl)
        cbForceReload = findViewById(R.id.cbForceReload)
        cbKeepAlive = findViewById(R.id.cbKeepAlive)
        etKeepAliveSec = findViewById(R.id.etKeepAliveSec)
        tvDiagResult = findViewById(R.id.tvDiagResult)
        tvLocalCommit = findViewById(R.id.tvLocalCommit)
        tvRemoteCommit = findViewById(R.id.tvRemoteCommit)
        tvUpdateDetail = findViewById(R.id.tvUpdateDetail)
        cbAutoUpdate = findViewById(R.id.cbAutoUpdate)
        svLog = findViewById(R.id.svLog)
        tvLogConsole = findViewById(R.id.tvLogConsole)

        tvLocalCommit.text = "Lokaler Build-Commit: ${BuildConfig.GIT_COMMIT_SHA.take(12)}"
        deviceAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            mutableListOf("Noch keine Cast-Geräte gescannt"),
        )
        spDevices.adapter = deviceAdapter
    }

    private fun setupTabs() {
        val tabLayout = findViewById<TabLayout>(R.id.tabLayout)
        val tabSoftware = findViewById<LinearLayout>(R.id.tabSoftware)
        val tabDiagnostics = findViewById<LinearLayout>(R.id.tabDiagnostics)
        val tabUpdate = findViewById<LinearLayout>(R.id.tabUpdate)

        tabLayout.addTab(tabLayout.newTab().setText("Software-Modus"))
        tabLayout.addTab(tabLayout.newTab().setText("Diagnose"))
        tabLayout.addTab(tabLayout.newTab().setText("GitHub Update"))

        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                tabSoftware.visibility = if (tab.position == 0) View.VISIBLE else View.GONE
                tabDiagnostics.visibility = if (tab.position == 1) View.VISIBLE else View.GONE
                tabUpdate.visibility = if (tab.position == 2) View.VISIBLE else View.GONE
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun setupListeners() {
        findViewById<MaterialButton>(R.id.btnHeaderUpdate).setOnClickListener { runUpdateCheck() }
        findViewById<MaterialButton>(R.id.btnCheckUpdate).setOnClickListener { runUpdateCheck() }
        findViewById<MaterialButton>(R.id.btnDownloadApk).setOnClickListener { onDownloadOrOpenUpdate() }
        findViewById<MaterialButton>(R.id.btnClearLog).setOnClickListener {
            logStore.clear()
            tvLogConsole.text = ""
            logStore.log("debug.log geleert.", "INFO", "GUI")
        }

        spDevices.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position in discoveredDevices.indices) {
                    val dev = discoveredDevices[position]
                    etHost.setText(dev.host)
                    etPort.setText(dev.port.toString())
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<MaterialButton>(R.id.btnScan).setOnClickListener {
            discoveryManager.startDiscovery { found ->
                runOnUiThread {
                    discoveredDevices.clear()
                    discoveredDevices.addAll(found)
                    deviceAdapter.clear()
                    if (found.isEmpty()) {
                        deviceAdapter.add("Kein Cast-Gerät gefunden")
                    } else {
                        deviceAdapter.addAll(found.map { it.toString() })
                        val first = found.first()
                        if (etHost.text.isNullOrBlank()) {
                            etHost.setText(first.host)
                            etPort.setText(first.port.toString())
                        }
                    }
                    deviceAdapter.notifyDataSetChanged()
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnConnect).setOnClickListener {
            val host = etHost.text.toString().trim()
            val port = etPort.text.toString().toIntOrNull() ?: 8009
            savePreferences()
            bgExecutor.execute {
                try {
                    val snap = castClient.connect(host, port)
                    runOnUiThread {
                        tvConnStatus.text = "Verbunden (${snap.host})"
                        tvConnStatus.setTextColor(getColor(R.color.status_ok))
                    }
                } catch (e: Exception) {
                    logStore.log("Verbindung fehlgeschlagen: ${e.message}", "ERROR", "CAST")
                    runOnUiThread {
                        tvConnStatus.text = "Verbindungsfehler"
                        tvConnStatus.setTextColor(getColor(R.color.status_err))
                    }
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnDisconnect).setOnClickListener {
            bgExecutor.execute {
                castClient.disconnect()
                runOnUiThread {
                    tvConnStatus.text = "Nicht verbunden"
                    tvConnStatus.setTextColor(getColor(R.color.text_muted))
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnRefreshStatus).setOnClickListener {
            bgExecutor.execute {
                try {
                    if (castClient.isConnected) castClient.requestStatus()
                    val s = castClient.getStatusSnapshot()
                    logStore.log(
                        "Status: connected=${s.connected}, app=${s.displayName.ifEmpty { "Idle" }}, vol=${(s.volumeLevel * 100).toInt()}%, muted=${s.volumeMuted}",
                        "INFO",
                        "CAST",
                    )
                } catch (e: Exception) {
                    logStore.log("Status-Fehler: ${e.message}", "WARN", "CAST")
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnSetVolume).setOnClickListener {
            val level = seekVolume.progress / 100.0
            bgExecutor.execute {
                try {
                    castClient.setVolume(level)
                } catch (e: Exception) {
                    logStore.log("Lautstärke-Fehler: ${e.message}", "ERROR", "CAST")
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnMute).setOnClickListener {
            muted = !muted
            bgExecutor.execute {
                try {
                    castClient.setMuted(muted)
                } catch (e: Exception) {
                    logStore.log("Mute-Fehler: ${e.message}", "ERROR", "CAST")
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnQuitApp).setOnClickListener {
            bgExecutor.execute {
                try {
                    castClient.stopActiveApp()
                } catch (e: Exception) {
                    logStore.log("App-Stopp-Fehler: ${e.message}", "ERROR", "CAST")
                }
            }
        }

        btnToggleServer.setOnClickListener {
            if (dashHubServer.isRunning) {
                dashHubServer.stop()
                btnToggleServer.text = "DashHub starten"
                tvServerUrl.text = "Server gestoppt"
                return@setOnClickListener
            }

            dashHubServer.title = etDashTitle.text.toString().ifBlank { "Nest Hub DashHub" }
            dashHubServer.iframeUrl = etDashIframe.text.toString().trim()
            val port = etDashPort.text.toString().toIntOrNull() ?: 8765
            savePreferences()
            try {
                val url = dashHubServer.start(port)
                btnToggleServer.text = "DashHub stoppen"
                tvServerUrl.text = url
                etCastUrl.setText(url)
            } catch (e: Exception) {
                logStore.log("DashHub-Start fehlgeschlagen: ${e.message}", "ERROR", "DASHHUB")
                Toast.makeText(this, "Server-Fehler: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnCastUrl).setOnClickListener {
            val url = etCastUrl.text.toString().trim()
            val force = cbForceReload.isChecked
            val keepAlive = cbKeepAlive.isChecked
            val intervalSec = etKeepAliveSec.text.toString().toIntOrNull() ?: 480
            savePreferences()

            bgExecutor.execute {
                try {
                    castClient.castDashboardUrl(url, force = force)
                    if (keepAlive) {
                        castClient.startKeepAlive(url, intervalSec)
                    }
                } catch (e: Exception) {
                    logStore.log("Cast fehlgeschlagen: ${e.message}", "ERROR", "CAST")
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnStopKeepAlive).setOnClickListener {
            castClient.stopKeepAlive()
        }

        findViewById<MaterialButton>(R.id.btnRunDiagnostics).setOnClickListener {
            val host = etHost.text.toString().trim().ifEmpty { null }
            val port = etPort.text.toString().toIntOrNull() ?: 8009
            tvDiagResult.text = "Diagnose läuft..."
            bgExecutor.execute {
                val rc = diagnostics.runSequentialChecks(host, port)
                runOnUiThread {
                    tvDiagResult.text = "Letzter Rückgabewert: RC=$rc (${if (rc == 0) "OK" else "FEHLER"})"
                    tvDiagResult.setTextColor(
                        getColor(if (rc == 0) R.color.status_ok else R.color.status_err),
                    )
                }
            }
        }
    }

    private fun runUpdateCheck() {
        tvUpdateBadge.text = "Prüfe..."
        bgExecutor.execute {
            val res = updater.checkForUpdates()
            latestApkUrl = res.apkDownloadUrl
            runOnUiThread {
                tvRemoteCommit.text = if (res.remoteSha.isNotEmpty()) {
                    "Remote Commit (main): ${res.remoteSha.take(12)} — ${res.remoteMessage}"
                } else {
                    "Remote Commit (main): nicht erreichbar"
                }
                tvUpdateDetail.text = "Status (${res.status}): ${res.detail}"
                tvUpdateBadge.text = when (res.status) {
                    "up_to_date" -> "Aktuell ✓"
                    "update_available" -> "Update verfügbar"
                    else -> "Offline"
                }
            }
        }
    }

    private fun onDownloadOrOpenUpdate() {
        val apkUrl = latestApkUrl
        if (!apkUrl.isNullOrBlank()) {
            bgExecutor.execute {
                try {
                    updater.downloadAndPromptInstall(this, apkUrl)
                } catch (e: Exception) {
                    logStore.log("APK-Download fehlgeschlagen: ${e.message}", "ERROR", "UPDATER")
                }
            }
        } else {
            val repoUrl = "https://github.com/${BuildConfig.REPO_OWNER}/${BuildConfig.REPO_NAME}/releases"
            logStore.log("Kein direktes APK-Release-Asset verknüpft — öffne $repoUrl", "INFO", "UPDATER")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)))
        }
    }

    private fun buildAndroidStats(): JSONObject {
        val now = Date()
        val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)
        val dateFmt = SimpleDateFormat("EEEE, dd.MM.yyyy", Locale.GERMANY)
        val rt = Runtime.getRuntime()
        val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
        val maxMb = rt.maxMemory() / (1024 * 1024)

        val batteryIntent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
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

    private fun appendLogLine(line: String) {
        tvLogConsole.append(line + "\n")
        svLog.post { svLog.fullScroll(View.FOCUS_DOWN) }
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences("nest_hub_os_prefs", MODE_PRIVATE)
        etHost.setText(prefs.getString("host", ""))
        etPort.setText(prefs.getInt("port", 8009).toString())
        etDashTitle.setText(prefs.getString("dash_title", "Nest Hub DashHub"))
        etDashPort.setText(prefs.getInt("dash_port", 8765).toString())
        etDashIframe.setText(prefs.getString("dash_iframe", ""))
        etCastUrl.setText(prefs.getString("cast_url", dashHubServer.lanUrl))
        cbKeepAlive.isChecked = prefs.getBoolean("keep_alive", true)
        etKeepAliveSec.setText(prefs.getInt("keep_alive_sec", 480).toString())
        cbAutoUpdate.isChecked = prefs.getBoolean("auto_update", true)
    }

    private fun savePreferences() {
        getSharedPreferences("nest_hub_os_prefs", MODE_PRIVATE).edit()
            .putString("host", etHost.text.toString().trim())
            .putInt("port", etPort.text.toString().toIntOrNull() ?: 8009)
            .putString("dash_title", etDashTitle.text.toString().trim())
            .putInt("dash_port", etDashPort.text.toString().toIntOrNull() ?: 8765)
            .putString("dash_iframe", etDashIframe.text.toString().trim())
            .putString("cast_url", etCastUrl.text.toString().trim())
            .putBoolean("keep_alive", cbKeepAlive.isChecked)
            .putInt("keep_alive_sec", etKeepAliveSec.text.toString().toIntOrNull() ?: 480)
            .putBoolean("auto_update", cbAutoUpdate.isChecked)
            .apply()
    }

    override fun onDestroy() {
        savePreferences()
        logStore.removeListener(logListener)
        discoveryManager.stopDiscovery()
        castClient.disconnect()
        dashHubServer.stop()
        bgExecutor.shutdownNow()
        super.onDestroy()
    }
}
