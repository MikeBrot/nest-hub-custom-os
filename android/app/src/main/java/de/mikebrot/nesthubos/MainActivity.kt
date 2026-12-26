package de.mikebrot.nesthubos

import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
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
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private val bgExecutor = Executors.newCachedThreadPool()

    private lateinit var logStore: DebugLogStore
    private lateinit var layoutStore: DashboardLayoutStore
    private lateinit var castClient: NestHubCastClient
    private lateinit var discoveryManager: CastDiscoveryManager
    private lateinit var scriptManager: ScriptManager
    private lateinit var dashHubServer: DashHubHttpServer
    private lateinit var updater: GitHubUpdater
    private lateinit var diagnostics: DiagnosticsRunner

    // Header & Software-Modus views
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

    // Editor views
    private lateinit var tvLayoutRev: TextView
    private lateinit var spGridColumns: Spinner
    private lateinit var llWidgetList: LinearLayout
    private lateinit var tvWidgetFormTitle: TextView
    private lateinit var spWidgetType: Spinner
    private lateinit var spWidgetSpan: Spinner
    private lateinit var etWidgetTitle: EditText
    private lateinit var etWidgetSubtitle: EditText
    private lateinit var spWidgetColor: Spinner
    private lateinit var cbWidgetEnabled: CheckBox
    private lateinit var etWidgetUrl: EditText
    private lateinit var spWidgetScript: Spinner

    // Scripts views
    private lateinit var spScripts: Spinner
    private lateinit var etScriptName: EditText
    private lateinit var spScriptType: Spinner
    private lateinit var spScriptTrigger: Spinner
    private lateinit var etScriptCode: EditText
    private lateinit var tvScriptStatus: TextView

    // Diagnostics, Updater & Log views
    private lateinit var tvDiagResult: TextView
    private lateinit var tvLocalCommit: TextView
    private lateinit var tvRemoteCommit: TextView
    private lateinit var tvUpdateDetail: TextView
    private lateinit var cbAutoUpdate: CheckBox
    private lateinit var svLog: ScrollView
    private lateinit var tvLogConsole: TextView

    private val discoveredDevices = mutableListOf<DiscoveredCastDevice>()
    private lateinit var deviceAdapter: ArrayAdapter<String>
    private lateinit var scriptSpinnerAdapter: ArrayAdapter<String>
    private lateinit var widgetScriptAdapter: ArrayAdapter<String>

    private var muted = false
    private var latestApkUrl: String? = null
    private var editingWidgetId: String? = null
    private var editingScriptId: String? = null
    private var suppressColumnCallback = false

    private val accentColors = listOf(
        "#58A6FF" to "Blau (#58A6FF)",
        "#3FB950" to "Grün (#3FB950)",
        "#D29922" to "Gelb (#D29922)",
        "#F85149" to "Rot (#F85149)",
        "#A371F7" to "Violett (#A371F7)",
    )

    private val logListener: (String) -> Unit = { line ->
        runOnUiThread { appendLogLine(line) }
    }

    private val layoutListener: (DashboardLayoutConfig) -> Unit = { cfg ->
        runOnUiThread { renderEditorWidgetList(cfg) }
    }

    private val scriptsListener: (List<UserScript>) -> Unit = { list ->
        runOnUiThread { refreshScriptSpinners(list) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        logStore = DebugLogStore(File(filesDir, "debug.log"))
        layoutStore = DashboardLayoutStore(File(filesDir, "dashboard_layout.json"), logStore)
        castClient = NestHubCastClient(logStore)
        discoveryManager = CastDiscoveryManager(this, logStore)

        val runtimeBridge = object : ScriptRuntimeBridge {
            override fun getDashHubUrl(): String = dashHubServer.lanUrl

            override fun startDashHubServer(port: Int?): String {
                val targetPort = port ?: (etDashPort.text.toString().toIntOrNull() ?: 8765)
                val url = dashHubServer.start(targetPort)
                runOnUiThread {
                    btnToggleServer.text = "DashHub stoppen"
                    tvServerUrl.text = url
                    etCastUrl.setText(url)
                }
                return url
            }

            override fun stopDashHubServer() {
                dashHubServer.stop()
                runOnUiThread {
                    btnToggleServer.text = "DashHub starten"
                    tvServerUrl.text = "Server gestoppt"
                }
            }

            override fun connectCast(host: String, port: Int) {
                val snap = castClient.connect(host, port)
                runOnUiThread {
                    tvConnStatus.text = "Verbunden (${snap.host})"
                    tvConnStatus.setTextColor(getColor(R.color.status_ok))
                }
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

        scriptManager = ScriptManager(
            scriptsFile = File(filesDir, "scripts.json"),
            workDir = filesDir,
            logger = logStore,
            runtimeBridge = runtimeBridge,
        )
        dashHubServer = DashHubHttpServer(
            logger = logStore,
            statsProvider = { buildAndroidStats() },
            layoutStore = layoutStore,
            scriptManager = scriptManager,
        )
        updater = GitHubUpdater(logStore)
        diagnostics = DiagnosticsRunner(logStore)

        bindViews()
        setupTabs()
        setupEditorSpinners()
        setupScriptSpinners()
        loadPreferences()
        setupListeners()

        // Populate live UI state from persistent local JSON stores
        val recent = logStore.readRecent(300)
        tvLogConsole.text = if (recent.isEmpty()) "" else recent.joinToString("\n") + "\n"
        logStore.addListener(logListener)
        layoutStore.addListener(layoutListener)
        scriptManager.addListener(scriptsListener)

        renderEditorWidgetList(layoutStore.getLayout())
        refreshScriptSpinners(scriptManager.listScripts())

        logStore.log(
            "Nest Hub Custom OS Android v${BuildConfig.VERSION_NAME} gestartet (DashHub + Live-Editor + Skript-Engine).",
            "INFO",
            "GUI",
        )

        // Trigger on_app_start user scripts asynchronously
        bgExecutor.execute { scriptManager.triggerEvent("on_app_start") }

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

        tvLayoutRev = findViewById(R.id.tvLayoutRev)
        spGridColumns = findViewById(R.id.spGridColumns)
        llWidgetList = findViewById(R.id.llWidgetList)
        tvWidgetFormTitle = findViewById(R.id.tvWidgetFormTitle)
        spWidgetType = findViewById(R.id.spWidgetType)
        spWidgetSpan = findViewById(R.id.spWidgetSpan)
        etWidgetTitle = findViewById(R.id.etWidgetTitle)
        etWidgetSubtitle = findViewById(R.id.etWidgetSubtitle)
        spWidgetColor = findViewById(R.id.spWidgetColor)
        cbWidgetEnabled = findViewById(R.id.cbWidgetEnabled)
        etWidgetUrl = findViewById(R.id.etWidgetUrl)
        spWidgetScript = findViewById(R.id.spWidgetScript)

        spScripts = findViewById(R.id.spScripts)
        etScriptName = findViewById(R.id.etScriptName)
        spScriptType = findViewById(R.id.spScriptType)
        spScriptTrigger = findViewById(R.id.spScriptTrigger)
        etScriptCode = findViewById(R.id.etScriptCode)
        tvScriptStatus = findViewById(R.id.tvScriptStatus)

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
        val tabViews = listOf<View>(
            findViewById(R.id.tabSoftware),
            findViewById(R.id.tabEditor),
            findViewById(R.id.tabScripts),
            findViewById(R.id.tabDiagnostics),
            findViewById(R.id.tabUpdate),
        )
        listOf("Software-Modus", "Editor", "Skripte", "Diagnose", "Update").forEach { title ->
            tabLayout.addTab(tabLayout.newTab().setText(title))
        }
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                tabViews.forEachIndexed { idx, view ->
                    view.visibility = if (idx == tab.position) View.VISIBLE else View.GONE
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
    }

    private fun setupEditorSpinners() {
        spGridColumns.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("2", "3", "4"),
        )
        spWidgetType.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            DashboardWidget.VALID_TYPES,
        )
        spWidgetSpan.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Breite 1", "Breite 2", "Breite 3"),
        )
        spWidgetColor.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            accentColors.map { it.second },
        )
        widgetScriptAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            mutableListOf("(kein Skript)"),
        )
        spWidgetScript.adapter = widgetScriptAdapter
    }

    private fun setupScriptSpinners() {
        scriptSpinnerAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            mutableListOf(),
        )
        spScripts.adapter = scriptSpinnerAdapter
        spScriptType.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            UserScript.VALID_TYPES,
        )
        spScriptTrigger.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            UserScript.VALID_TRIGGERS,
        )
    }

    private fun setupListeners() {
        // Header & Log
        findViewById<MaterialButton>(R.id.btnHeaderUpdate).setOnClickListener { runUpdateCheck() }
        findViewById<MaterialButton>(R.id.btnCheckUpdate).setOnClickListener { runUpdateCheck() }
        findViewById<MaterialButton>(R.id.btnDownloadApk).setOnClickListener { onDownloadOrOpenUpdate() }
        findViewById<MaterialButton>(R.id.btnClearLog).setOnClickListener {
            logStore.clear()
            tvLogConsole.text = ""
            logStore.log("debug.log geleert.", "INFO", "GUI")
        }

        // Software-Modus (Cast & DashHub)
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
                    scriptManager.triggerEvent("on_connect")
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
                runCatching { castClient.setVolume(level) }
                    .onFailure { logStore.log("Lautstärke-Fehler: ${it.message}", "ERROR", "CAST") }
            }
        }

        findViewById<MaterialButton>(R.id.btnMute).setOnClickListener {
            muted = !muted
            bgExecutor.execute {
                runCatching { castClient.setMuted(muted) }
                    .onFailure { logStore.log("Mute-Fehler: ${it.message}", "ERROR", "CAST") }
            }
        }

        findViewById<MaterialButton>(R.id.btnQuitApp).setOnClickListener {
            bgExecutor.execute {
                runCatching { castClient.stopActiveApp() }
                    .onFailure { logStore.log("App-Stopp-Fehler: ${it.message}", "ERROR", "CAST") }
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
                bgExecutor.execute { scriptManager.triggerEvent("on_server_start") }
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

        // Editor listeners
        spGridColumns.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressColumnCallback) return
                val cols = position + 2
                if (layoutStore.getLayout().columns != cols) {
                    layoutStore.setColumns(cols)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<MaterialButton>(R.id.btnResetLayout).setOnClickListener {
            editingWidgetId = null
            tvWidgetFormTitle.text = "Kachel konfigurieren / neu anlegen"
            layoutStore.resetToDefault()
        }

        findViewById<MaterialButton>(R.id.btnAddWidget).setOnClickListener {
            val w = readWidgetFromForm(newId = true)
            layoutStore.addWidget(w)
            editingWidgetId = null
            tvWidgetFormTitle.text = "Kachel konfigurieren / neu anlegen"
            Toast.makeText(this, "Kachel '${w.title}' hinzugefügt", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnSaveWidget).setOnClickListener {
            val id = editingWidgetId
            if (id == null) {
                Toast.makeText(this, "Bitte zuerst oben eine Kachel mit ✎ auswählen", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val updated = readWidgetFromForm(newId = false).copy(id = id)
            layoutStore.updateWidget(updated)
            editingWidgetId = null
            tvWidgetFormTitle.text = "Kachel konfigurieren / neu anlegen"
            Toast.makeText(this, "Kachel '${updated.title}' gespeichert", Toast.LENGTH_SHORT).show()
        }

        // Scripts listeners
        spScripts.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val list = scriptManager.listScripts()
                if (position in list.indices) {
                    loadScriptIntoForm(list[position])
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<MaterialButton>(R.id.btnNewScript).setOnClickListener {
            editingScriptId = null
            etScriptName.setText("Neues Makro")
            spScriptType.setSelection(0)
            spScriptTrigger.setSelection(0)
            etScriptCode.setText("LOG Hallo vom neuen Skript!\n")
            tvScriptStatus.text = "Status: Neues Skript (noch nicht gespeichert)"
        }

        findViewById<MaterialButton>(R.id.btnSaveScript).setOnClickListener {
            val saved = saveCurrentScriptFromForm()
            Toast.makeText(this, "Skript '${saved.name}' gespeichert", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnDeleteScript).setOnClickListener {
            val id = editingScriptId
            if (id != null && scriptManager.deleteScript(id)) {
                editingScriptId = null
                Toast.makeText(this, "Skript gelöscht", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnRunScript).setOnClickListener {
            val scriptToRun = saveCurrentScriptFromForm()
            tvScriptStatus.text = "Führe '${scriptToRun.name}' aus..."
            tvScriptStatus.setTextColor(getColor(R.color.accent_blue))
            bgExecutor.execute {
                val res = scriptManager.execute(scriptToRun, sourceEvent = "button")
                runOnUiThread {
                    val ok = res.exitCode == 0
                    tvScriptStatus.text = "Letzter Lauf (${res.executedAt}): RC=${res.exitCode} [${if (ok) "OK" else "FEHLER"}]"
                    tvScriptStatus.setTextColor(getColor(if (ok) R.color.status_ok else R.color.status_err))
                }
            }
        }

        // Diagnostics listener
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

    // ---- Editor Helpers -----------------------------------------------------

    private fun renderEditorWidgetList(cfg: DashboardLayoutConfig) {
        tvLayoutRev.text = "Rev ${cfg.revision} · ${cfg.widgets.size} Kacheln"
        suppressColumnCallback = true
        spGridColumns.setSelection((cfg.columns - 2).coerceIn(0, 2))
        suppressColumnCallback = false

        llWidgetList.removeAllViews()
        val density = resources.displayMetrics.density
        val pad = (8 * density).toInt()
        val gap = (6 * density).toInt()

        cfg.widgets.forEachIndexed { idx, widget ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(getColor(R.color.surface_dark))
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = gap }
            }

            // Color bar indicator
            val colorStrip = View(this).apply {
                layoutParams = LinearLayout.LayoutParams((4 * density).toInt(), (32 * density).toInt()).apply {
                    marginEnd = pad
                }
                setBackgroundColor(runCatching { Color.parseColor(widget.accentColor) }.getOrDefault(getColor(R.color.accent_blue)))
            }
            row.addView(colorStrip)

            val label = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                val statusTag = if (widget.enabled) "" else " [AUS]"
                text = "${idx + 1}. ${widget.title}$statusTag\n[${widget.type}] · Breite ${widget.colSpan}"
                setTextColor(getColor(if (widget.enabled) R.color.text_primary else R.color.text_muted))
                textSize = 12f
            }
            row.addView(label)

            fun smallBtn(symbol: String, tint: Int, onClick: () -> Unit): MaterialButton =
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = symbol
                    textSize = 12f
                    minWidth = 0
                    minimumWidth = 0
                    insetTop = 0
                    insetBottom = 0
                    setPadding((8 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
                    setTextColor(tint)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (34 * density).toInt(),
                    ).apply { marginStart = (4 * density).toInt() }
                    setOnClickListener { onClick() }
                }

            row.addView(smallBtn("▲", getColor(R.color.text_primary)) { layoutStore.moveWidget(widget.id, -1) })
            row.addView(smallBtn("▼", getColor(R.color.text_primary)) { layoutStore.moveWidget(widget.id, +1) })
            row.addView(smallBtn("✎", getColor(R.color.accent_blue)) { loadWidgetIntoForm(widget) })
            row.addView(smallBtn("✕", getColor(R.color.status_err)) {
                if (editingWidgetId == widget.id) editingWidgetId = null
                layoutStore.removeWidget(widget.id)
            })

            llWidgetList.addView(row)
        }
    }

    private fun loadWidgetIntoForm(widget: DashboardWidget) {
        editingWidgetId = widget.id
        tvWidgetFormTitle.text = "Bearbeite Kachel: ${widget.title} (${widget.id})"
        val typeIdx = DashboardWidget.VALID_TYPES.indexOf(widget.type).coerceAtLeast(0)
        spWidgetType.setSelection(typeIdx)
        spWidgetSpan.setSelection((widget.colSpan - 1).coerceIn(0, 2))
        etWidgetTitle.setText(widget.title)
        etWidgetSubtitle.setText(widget.subtitle)
        val colorIdx = accentColors.indexOfFirst { it.first.equals(widget.accentColor, ignoreCase = true) }.coerceAtLeast(0)
        spWidgetColor.setSelection(colorIdx)
        cbWidgetEnabled.isChecked = widget.enabled
        etWidgetUrl.setText(widget.url)

        val scripts = scriptManager.listScripts()
        val scriptIdx = scripts.indexOfFirst { it.id == widget.scriptId }
        spWidgetScript.setSelection(if (scriptIdx >= 0) scriptIdx + 1 else 0)
    }

    private fun readWidgetFromForm(newId: Boolean): DashboardWidget {
        val type = DashboardWidget.VALID_TYPES.getOrElse(spWidgetType.selectedItemPosition) { "note" }
        val span = (spWidgetSpan.selectedItemPosition + 1).coerceIn(1, 3)
        val color = accentColors.getOrElse(spWidgetColor.selectedItemPosition) { accentColors.first() }.first
        val scripts = scriptManager.listScripts()
        val scriptPos = spWidgetScript.selectedItemPosition - 1
        val linkedScriptId = if (scriptPos in scripts.indices) scripts[scriptPos].id else ""

        return DashboardWidget(
            id = if (newId) "w-${UUID.randomUUID().toString().take(8)}" else (editingWidgetId ?: ""),
            type = type,
            title = etWidgetTitle.text.toString().trim().ifEmpty { type.uppercase(Locale.US) },
            subtitle = etWidgetSubtitle.text.toString().trim(),
            accentColor = color,
            colSpan = span,
            url = etWidgetUrl.text.toString().trim(),
            scriptId = linkedScriptId,
            enabled = cbWidgetEnabled.isChecked,
        )
    }

    // ---- Scripts Helpers ----------------------------------------------------

    private fun refreshScriptSpinners(list: List<UserScript>) {
        val prevId = editingScriptId
        scriptSpinnerAdapter.clear()
        list.forEach { s ->
            val rcText = s.lastExitCode?.let { " · RC=$it" } ?: ""
            scriptSpinnerAdapter.add("[${s.type.uppercase(Locale.US)}] ${s.name} (${s.trigger}$rcText)")
        }
        scriptSpinnerAdapter.notifyDataSetChanged()

        widgetScriptAdapter.clear()
        widgetScriptAdapter.add("(kein Skript)")
        list.forEach { s -> widgetScriptAdapter.add("${s.name} [${s.type}]") }
        widgetScriptAdapter.notifyDataSetChanged()

        if (list.isNotEmpty()) {
            val targetIdx = list.indexOfFirst { it.id == prevId }.takeIf { it >= 0 } ?: 0
            spScripts.setSelection(targetIdx)
            if (prevId == null) {
                loadScriptIntoForm(list[targetIdx])
            }
        }
    }

    private fun loadScriptIntoForm(script: UserScript) {
        editingScriptId = script.id
        etScriptName.setText(script.name)
        spScriptType.setSelection(UserScript.VALID_TYPES.indexOf(script.type).coerceAtLeast(0))
        spScriptTrigger.setSelection(UserScript.VALID_TRIGGERS.indexOf(script.trigger).coerceAtLeast(0))
        etScriptCode.setText(script.code)
        val lastInfo = if (script.lastRunAt.isNotEmpty()) {
            "Letzter Lauf: ${script.lastRunAt} (RC=${script.lastExitCode})"
        } else {
            "Status: Bereit (${script.id})"
        }
        tvScriptStatus.text = lastInfo
        tvScriptStatus.setTextColor(getColor(R.color.accent_blue))
    }

    private fun saveCurrentScriptFromForm(): UserScript {
        val type = UserScript.VALID_TYPES.getOrElse(spScriptType.selectedItemPosition) { "macro" }
        val trigger = UserScript.VALID_TRIGGERS.getOrElse(spScriptTrigger.selectedItemPosition) { "manual" }
        val existing = editingScriptId?.let { scriptManager.getScript(it) }
        val draft = UserScript(
            id = existing?.id ?: "s-${UUID.randomUUID().toString().take(8)}",
            name = etScriptName.text.toString().trim().ifEmpty { "Benutzer-Skript" },
            description = existing?.description.orEmpty(),
            type = type,
            trigger = trigger,
            code = etScriptCode.text.toString(),
            lastRunAt = existing?.lastRunAt.orEmpty(),
            lastExitCode = existing?.lastExitCode,
        )
        val saved = scriptManager.saveScript(draft)
        editingScriptId = saved.id
        return saved
    }

    // ---- Updater, Stats, Log & Lifecycle ------------------------------------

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
            logStore.log("Öffne Releases-Seite: $repoUrl", "INFO", "UPDATER")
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
        layoutStore.removeListener(layoutListener)
        scriptManager.removeListener(scriptsListener)
        discoveryManager.stopDiscovery()
        castClient.disconnect()
        dashHubServer.stop()
        bgExecutor.shutdownNow()
        super.onDestroy()
    }
}
