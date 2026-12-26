package de.mikebrot.nesthubos

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.google.android.material.button.MaterialButton
import com.google.android.material.navigation.NavigationView
import com.google.android.material.tabs.TabLayout
import java.io.File
import java.util.Locale
import java.util.UUID

class MainActivity : AppCompatActivity() {

    private lateinit var appState: NestHubAppState

    // Navigation & Help Chrome
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navView: NavigationView
    private lateinit var btnMenuDrawer: ImageButton
    private lateinit var btnToggleHelp: MaterialButton
    private var svLandscapeNavRail: ScrollView? = null
    private var llLandscapeNavRail: LinearLayout? = null
    private val landscapeNavButtons = mutableListOf<MaterialButton>()

    private lateinit var cardContextHelp: LinearLayout
    private lateinit var tvContextHelpTitle: TextView
    private lateinit var tvContextHelpBody: TextView

    // Manual views
    private lateinit var etManualFilter: EditText
    private lateinit var llManualContent: LinearLayout

    // Header & Navigation
    private lateinit var tvSubtitle: TextView
    private lateinit var tvUpdateBadge: TextView
    private lateinit var tabLayout: TabLayout
    private lateinit var svMainContent: ScrollView
    private lateinit var tabViews: List<View>

    // Software-Modus views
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

    // Responsive Editor views
    private lateinit var tvLayoutRev: TextView
    private lateinit var tvResponsiveStatus: TextView
    private lateinit var spPortraitColumns: Spinner
    private lateinit var spGridColumns: Spinner
    private lateinit var spOrientationMode: Spinner
    private lateinit var spDensityMode: Spinner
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

    // Visual Landscape Preview views
    private lateinit var tvPreviewUrl: TextView
    private lateinit var wvLandscapePreview: WebView

    // WLAN OS-Backup views
    private lateinit var spBackupMode: Spinner
    private lateinit var etBackupHost: EditText
    private lateinit var etBackupPort: EditText
    private lateinit var etBackupImageUrl: EditText
    private lateinit var etBackupDir: EditText
    private lateinit var btnStartBackup: MaterialButton
    private lateinit var pbBackup: ProgressBar
    private lateinit var tvBackupStatus: TextView
    private lateinit var llBackupList: LinearLayout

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
    private var activeTabIndex: Int = 0
    private var showContextHelp: Boolean = false
    private var landscapeRailVisible: Boolean = true
    private var suppressResponsiveSpinnerCallbacks = false
    private var suppressTabSelection = false
    private var previewLoaded = false

    private val navTitles = listOf(
        "Software-Modus",
        "Preview",
        "Editor",
        "Backup",
        "Skripte",
        "Diagnose",
        "Update",
        "Handbuch",
    )

    private val navMenuIds = listOf(
        R.id.nav_software,
        R.id.nav_preview,
        R.id.nav_editor,
        R.id.nav_backup,
        R.id.nav_scripts,
        R.id.nav_diagnostics,
        R.id.nav_update,
        R.id.nav_manual,
    )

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

        appState = NestHubAppState.getInstance(applicationContext)
        appState.uiCallbacks = object : NestHubAppState.RuntimeUiCallbacks {
            override fun onServerStateChanged(running: Boolean, url: String) {
                runOnUiThread { syncServerUi(running, url) }
            }

            override fun onCastConnectionChanged(connected: Boolean, host: String) {
                runOnUiThread { syncConnectionUi(connected, host) }
            }

            override fun getPreferredDashPort(): Int =
                etDashPort.text.toString().toIntOrNull() ?: 8765
        }

        bindViews()
        setupTabsAndLeftNav()
        setupEditorSpinners()
        setupScriptSpinners()
        setupPreviewWebView()
        setupBackupControls()
        loadPreferences()

        val savedLayout = appState.layoutStore.getLayout()
        activeTabIndex = savedInstanceState?.getInt(KEY_ACTIVE_TAB, savedLayout.lastActiveTab)
            ?: savedLayout.lastActiveTab
        editingWidgetId = savedInstanceState?.getString(KEY_EDIT_WIDGET_ID)
        editingScriptId = savedInstanceState?.getString(KEY_EDIT_SCRIPT_ID)
        val savedScrollY = savedInstanceState?.getInt(KEY_SCROLL_Y, 0) ?: 0
        if (savedInstanceState != null) {
            showContextHelp = savedInstanceState.getBoolean(KEY_SHOW_HELP, showContextHelp)
            landscapeRailVisible = savedInstanceState.getBoolean(KEY_RAIL_VISIBLE, landscapeRailVisible)
        }

        setupListeners()
        svLandscapeNavRail?.visibility = if (landscapeRailVisible) View.VISIBLE else View.GONE

        // Apply active view, context help banner, manual content, and live runtime state
        selectView(activeTabIndex.coerceIn(0, 7))
        updateContextHelpUi()
        renderManualContent("")
        syncServerUi(appState.dashHubServer.isRunning, appState.dashHubServer.lanUrl)
        val snap = appState.castClient.getStatusSnapshot()
        syncConnectionUi(snap.connected, snap.host)

        val recent = appState.logStore.readRecent(300)
        tvLogConsole.text = if (recent.isEmpty()) "" else recent.joinToString("\n") + "\n"
        svLog.post { svLog.fullScroll(View.FOCUS_DOWN) }
        appState.logStore.addListener(logListener)
        appState.layoutStore.addListener(layoutListener)
        appState.scriptManager.addListener(scriptsListener)

        renderEditorWidgetList(savedLayout)
        refreshScriptSpinners(appState.scriptManager.listScripts())
        refreshBackupList()

        editingWidgetId?.let { id ->
            savedLayout.widgets.firstOrNull { it.id == id }?.let { loadWidgetIntoForm(it) }
        }
        if (savedScrollY > 0) {
            svMainContent.post { svMainContent.scrollTo(0, savedScrollY) }
        }

        val profile = currentResponsiveProfile(savedLayout)
        appState.layoutStore.saveUiViewState(profile.orientation, activeTabIndex)
        tvSubtitle.text = profile.summaryLabel()

        if (appState.startupInitialized.compareAndSet(false, true)) {
            appState.logStore.log(
                "Nest Hub Custom OS Android v${BuildConfig.VERSION_NAME} gestartet — ${profile.summaryLabel()}.",
                "INFO",
                "GUI",
            )
            appState.bgExecutor.execute { appState.scriptManager.triggerEvent("on_app_start") }
            if (cbAutoUpdate.isChecked) {
                runUpdateCheck()
            }
        } else {
            appState.logStore.log(
                "Ausrichtung gewechselt -> ${profile.summaryLabel()} (SplitPane=${profile.useSplitPane}).",
                "INFO",
                "LAYOUT",
            )
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_ACTIVE_TAB, activeTabIndex)
        outState.putString(KEY_EDIT_WIDGET_ID, editingWidgetId)
        outState.putString(KEY_EDIT_SCRIPT_ID, editingScriptId)
        outState.putInt(KEY_SCROLL_Y, svMainContent.scrollY)
        outState.putBoolean(KEY_SHOW_HELP, showContextHelp)
        outState.putBoolean(KEY_RAIL_VISIBLE, landscapeRailVisible)
    }

    private fun currentResponsiveProfile(cfg: DashboardLayoutConfig): ResponsiveProfile {
        val conf = resources.configuration
        return ResponsiveLayoutPolicy.resolveProfile(
            widthDp = conf.screenWidthDp.coerceAtLeast(320),
            heightDp = conf.screenHeightDp.coerceAtLeast(320),
            config = cfg,
        )
    }

    private fun bindViews() {
        drawerLayout = findViewById(R.id.drawerLayout)
        navView = findViewById(R.id.navView)
        btnMenuDrawer = findViewById(R.id.btnMenuDrawer)
        btnToggleHelp = findViewById(R.id.btnToggleHelp)
        svLandscapeNavRail = findViewById(R.id.svLandscapeNavRail)
        llLandscapeNavRail = findViewById(R.id.llLandscapeNavRail)

        cardContextHelp = findViewById(R.id.cardContextHelp)
        tvContextHelpTitle = findViewById(R.id.tvContextHelpTitle)
        tvContextHelpBody = findViewById(R.id.tvContextHelpBody)
        etManualFilter = findViewById(R.id.etManualFilter)
        llManualContent = findViewById(R.id.llManualContent)

        tvSubtitle = findViewById(R.id.tvSubtitle)
        tvUpdateBadge = findViewById(R.id.tvUpdateBadge)
        tabLayout = findViewById(R.id.tabLayout)
        svMainContent = findViewById(R.id.svMainContent)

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
        tvResponsiveStatus = findViewById(R.id.tvResponsiveStatus)
        spPortraitColumns = findViewById(R.id.spPortraitColumns)
        spGridColumns = findViewById(R.id.spGridColumns)
        spOrientationMode = findViewById(R.id.spOrientationMode)
        spDensityMode = findViewById(R.id.spDensityMode)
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

        tvPreviewUrl = findViewById(R.id.tvPreviewUrl)
        wvLandscapePreview = findViewById(R.id.wvLandscapePreview)

        spBackupMode = findViewById(R.id.spBackupMode)
        etBackupHost = findViewById(R.id.etBackupHost)
        etBackupPort = findViewById(R.id.etBackupPort)
        etBackupImageUrl = findViewById(R.id.etBackupImageUrl)
        etBackupDir = findViewById(R.id.etBackupDir)
        btnStartBackup = findViewById(R.id.btnStartBackup)
        pbBackup = findViewById(R.id.pbBackup)
        tvBackupStatus = findViewById(R.id.tvBackupStatus)
        llBackupList = findViewById(R.id.llBackupList)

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

    private fun setupTabsAndLeftNav() {
        tabViews = listOf(
            findViewById(R.id.tabSoftware),
            findViewById(R.id.tabPreview),
            findViewById(R.id.tabEditor),
            findViewById(R.id.tabBackup),
            findViewById(R.id.tabScripts),
            findViewById(R.id.tabDiagnostics),
            findViewById(R.id.tabUpdate),
            findViewById(R.id.tabManual),
        )
        navTitles.forEach { title ->
            tabLayout.addTab(tabLayout.newTab().setText(title))
        }
        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                if (!suppressTabSelection) {
                    selectView(tab.position)
                }
            }

            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        // Left Drawer NavigationView handler
        navView.setNavigationItemSelectedListener { item ->
            val idx = navMenuIds.indexOf(item.itemId)
            if (idx >= 0) {
                selectView(idx)
            }
            drawerLayout.closeDrawer(GravityCompat.START)
            true
        }

        // Build collapsible Landscape Left Sidebar buttons when in Landscape layout
        llLandscapeNavRail?.let { rail ->
            rail.removeAllViews()
            landscapeNavButtons.clear()
            val density = resources.displayMetrics.density
            navTitles.forEachIndexed { idx, title ->
                val btn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "${idx + 1}. $title"
                    textSize = 11.5f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    isAllCaps = false
                    insetTop = 0
                    insetBottom = 0
                    setPadding((10 * density).toInt(), (6 * density).toInt(), (8 * density).toInt(), (6 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (38 * density).toInt(),
                    ).apply { bottomMargin = (5 * density).toInt() }
                    setOnClickListener { selectView(idx) }
                }
                landscapeNavButtons.add(btn)
                rail.addView(btn)
            }
        }
    }

    private fun selectView(index: Int) {
        val safeIdx = index.coerceIn(0, tabViews.lastIndex)
        activeTabIndex = safeIdx
        tabViews.forEachIndexed { idx, view ->
            view.visibility = if (idx == safeIdx) View.VISIBLE else View.GONE
        }

        // Sync TabLayout, NavigationView, and Landscape Left Sidebar highlight
        suppressTabSelection = true
        tabLayout.getTabAt(safeIdx)?.select()
        suppressTabSelection = false
        navView.setCheckedItem(navMenuIds[safeIdx])
        landscapeNavButtons.forEachIndexed { idx, btn ->
            if (idx == safeIdx) {
                btn.setBackgroundColor(getColor(R.color.primary_btn))
                btn.setTextColor(getColor(R.color.text_primary))
            } else {
                btn.setBackgroundColor(getColor(R.color.surface_dark))
                btn.setTextColor(getColor(R.color.text_muted))
            }
        }

        // View-specific hooks
        when (safeIdx) {
            HelpGuideCatalog.VIEW_PREVIEW -> ensureAndLoadLandscapePreview(forceReload = !previewLoaded)
            HelpGuideCatalog.VIEW_BACKUP -> {
                if (etBackupHost.text.isNullOrBlank() && !etHost.text.isNullOrBlank()) {
                    etBackupHost.setText(etHost.text.toString().trim())
                }
                refreshBackupList()
            }
            HelpGuideCatalog.VIEW_MANUAL -> renderManualContent(etManualFilter.text.toString())
        }

        updateContextHelpUi()
        val profile = currentResponsiveProfile(appState.layoutStore.getLayout())
        appState.layoutStore.saveUiViewState(profile.orientation, activeTabIndex)
    }

    private fun updateContextHelpUi() {
        val guide = HelpGuideCatalog.getGuide(activeTabIndex)
        if (showContextHelp) {
            cardContextHelp.visibility = View.VISIBLE
            tvContextHelpTitle.text = "ℹ Hilfe: ${guide.title}"
            tvContextHelpBody.text = guide.formatForContextBox()
            btnToggleHelp.text = "? Hilfe: AN"
            btnToggleHelp.setTextColor(getColor(R.color.status_ok))
        } else {
            cardContextHelp.visibility = View.GONE
            btnToggleHelp.text = "? Hilfe"
            btnToggleHelp.setTextColor(getColor(R.color.accent_blue))
        }
    }

    private fun renderManualContent(filterQuery: String) {
        val matches = HelpGuideCatalog.searchManual(filterQuery)
        llManualContent.removeAllViews()
        val density = resources.displayMetrics.density
        val pad = (10 * density).toInt()
        val gap = (8 * density).toInt()

        if (matches.isEmpty()) {
            llManualContent.addView(
                TextView(this).apply {
                    text = "Keine Treffer im Benutzerhandbuch für '$filterQuery'."
                    setTextColor(getColor(R.color.text_muted))
                    textSize = 12f
                },
            )
            return
        }

        matches.forEach { guide ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(getColor(R.color.surface_dark))
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = gap }
            }

            val hdrRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleTv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = "${guide.viewIndex + 1}. ${guide.title}"
                setTextColor(getColor(R.color.accent_blue))
                textSize = 13f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }
            hdrRow.addView(titleTv)

            if (guide.viewIndex != HelpGuideCatalog.VIEW_MANUAL) {
                val jumpBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "Öffnen"
                    textSize = 11f
                    minWidth = 0
                    minimumWidth = 0
                    insetTop = 0
                    insetBottom = 0
                    setPadding((8 * density).toInt(), (2 * density).toInt(), (8 * density).toInt(), (2 * density).toInt())
                    setTextColor(getColor(R.color.status_ok))
                    setOnClickListener { selectView(guide.viewIndex) }
                }
                hdrRow.addView(jumpBtn)
            }

            val bodyTv = TextView(this).apply {
                text = guide.formatForContextBox()
                setTextColor(getColor(R.color.text_primary))
                textSize = 12f
                setPadding(0, (6 * density).toInt(), 0, 0)
            }

            card.addView(hdrRow)
            card.addView(bodyTv)
            llManualContent.addView(card)
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun setupPreviewWebView() {
        wvLandscapePreview.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        wvLandscapePreview.webViewClient = WebViewClient()
        wvLandscapePreview.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    private fun ensureAndLoadLandscapePreview(forceReload: Boolean) {
        if (!appState.dashHubServer.isRunning) {
            appState.dashHubServer.title = etDashTitle.text.toString().ifBlank { "Nest Hub DashHub" }
            val port = etDashPort.text.toString().toIntOrNull() ?: 8765
            try {
                val url = appState.dashHubServer.start(port)
                syncServerUi(true, url)
                if (etCastUrl.text.isNullOrBlank()) etCastUrl.setText(url)
            } catch (e: Exception) {
                tvPreviewUrl.text = "Server-Fehler: ${e.message}"
                return
            }
        }
        val localEditorUrl = "http://127.0.0.1:${appState.dashHubServer.boundPort}/editor"
        val lanEditorUrl = "${appState.dashHubServer.lanUrl.trimEnd('/')}/editor"
        tvPreviewUrl.text = "Live-Editor: $lanEditorUrl (Drag & Drop synchronisiert sofort mit dem Nest Hub)"
        if (forceReload || wvLandscapePreview.url != localEditorUrl) {
            wvLandscapePreview.loadUrl(localEditorUrl)
            previewLoaded = true
        }
    }

    private fun setupBackupControls() {
        spBackupMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf(
                "WLAN OS-Snapshot (Stock Nest Hub Port 8008/8009 -> .zip)",
                "Custom-OS Image-Stream (LAN HTTP/HTTPS URL -> .img)",
            ),
        )
        etBackupDir.setText(appState.backupDir.absolutePath)
    }

    private fun setupEditorSpinners() {
        spPortraitColumns.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("1 Spalte", "2 Spalten", "3 Spalten"),
        )
        spGridColumns.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("2 Spalten", "3 Spalten", "4 Spalten"),
        )
        spOrientationMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            DashboardLayoutConfig.VALID_ORIENTATION_MODES,
        )
        spDensityMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            DashboardLayoutConfig.VALID_DENSITY_MODES,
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
        // 3-Bar Hamburger Menu Icon: toggles left sidebar in Landscape or opens Drawer in Portrait
        btnMenuDrawer.setOnClickListener {
            val rail = svLandscapeNavRail
            if (rail != null) {
                landscapeRailVisible = rail.visibility != View.VISIBLE
                rail.visibility = if (landscapeRailVisible) View.VISIBLE else View.GONE
            } else {
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    drawerLayout.openDrawer(GravityCompat.START)
                }
            }
        }

        // Per-view Context Help Toggle + Context Box buttons
        btnToggleHelp.setOnClickListener {
            showContextHelp = !showContextHelp
            updateContextHelpUi()
            savePreferences()
        }
        findViewById<MaterialButton>(R.id.btnHideContextHelp).setOnClickListener {
            showContextHelp = false
            updateContextHelpUi()
            savePreferences()
        }
        findViewById<MaterialButton>(R.id.btnOpenFullManual).setOnClickListener {
            selectView(HelpGuideCatalog.VIEW_MANUAL)
        }

        // Live search filter inside the User Manual view
        etManualFilter.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderManualContent(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        // Header & Log
        findViewById<MaterialButton>(R.id.btnHeaderUpdate).setOnClickListener { runUpdateCheck() }
        findViewById<MaterialButton>(R.id.btnCheckUpdate).setOnClickListener { runUpdateCheck() }
        findViewById<MaterialButton>(R.id.btnDownloadApk).setOnClickListener { onDownloadOrOpenUpdate() }
        findViewById<MaterialButton>(R.id.btnClearLog).setOnClickListener {
            appState.logStore.clear()
            tvLogConsole.text = ""
            appState.logStore.log("debug.log geleert.", "INFO", "GUI")
        }

        // Visual Preview listeners
        findViewById<MaterialButton>(R.id.btnPreviewReload).setOnClickListener {
            ensureAndLoadLandscapePreview(forceReload = true)
        }
        findViewById<MaterialButton>(R.id.btnPreviewPushCast).setOnClickListener {
            ensureAndLoadLandscapePreview(forceReload = false)
            val url = appState.dashHubServer.lanUrl
            etCastUrl.setText(url)
            appState.bgExecutor.execute {
                try {
                    appState.castClient.castDashboardUrl(url, force = true)
                } catch (e: Exception) {
                    appState.logStore.log("Live-Sync Cast fehlgeschlagen: ${e.message}", "ERROR", "CAST")
                }
            }
        }

        // WLAN Backup listeners
        btnStartBackup.setOnClickListener { onStartBackup() }
        findViewById<MaterialButton>(R.id.btnCancelBackup).setOnClickListener {
            appState.backupManager.cancel()
        }

        // Software-Modus (Cast & DashHub)
        spDevices.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position in discoveredDevices.indices) {
                    val dev = discoveredDevices[position]
                    etHost.setText(dev.host)
                    etPort.setText(dev.port.toString())
                    etBackupHost.setText(dev.host)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<MaterialButton>(R.id.btnScan).setOnClickListener {
            appState.discoveryManager.startDiscovery { found ->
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
                            etBackupHost.setText(first.host)
                        }
                    }
                    deviceAdapter.notifyDataSetChanged()
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnConnect).setOnClickListener {
            val host = etHost.text.toString().trim()
            val port = etPort.text.toString().toIntOrNull() ?: 8009
            if (etBackupHost.text.isNullOrBlank()) etBackupHost.setText(host)
            savePreferences()
            appState.bgExecutor.execute {
                try {
                    val snap = appState.castClient.connect(host, port)
                    runOnUiThread { syncConnectionUi(true, snap.host) }
                    appState.scriptManager.triggerEvent("on_connect")
                } catch (e: Exception) {
                    appState.logStore.log("Verbindung fehlgeschlagen: ${e.message}", "ERROR", "CAST")
                    runOnUiThread {
                        tvConnStatus.text = "Verbindungsfehler"
                        tvConnStatus.setTextColor(getColor(R.color.status_err))
                    }
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnDisconnect).setOnClickListener {
            appState.bgExecutor.execute {
                appState.castClient.disconnect()
                runOnUiThread { syncConnectionUi(false, "") }
            }
        }

        findViewById<MaterialButton>(R.id.btnRefreshStatus).setOnClickListener {
            appState.bgExecutor.execute {
                try {
                    if (appState.castClient.isConnected) appState.castClient.requestStatus()
                    val s = appState.castClient.getStatusSnapshot()
                    appState.logStore.log(
                        "Status: connected=${s.connected}, app=${s.displayName.ifEmpty { "Idle" }}, vol=${(s.volumeLevel * 100).toInt()}%, muted=${s.volumeMuted}",
                        "INFO",
                        "CAST",
                    )
                } catch (e: Exception) {
                    appState.logStore.log("Status-Fehler: ${e.message}", "WARN", "CAST")
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnSetVolume).setOnClickListener {
            val level = seekVolume.progress / 100.0
            appState.bgExecutor.execute {
                runCatching { appState.castClient.setVolume(level) }
                    .onFailure { appState.logStore.log("Lautstärke-Fehler: ${it.message}", "ERROR", "CAST") }
            }
        }

        findViewById<MaterialButton>(R.id.btnMute).setOnClickListener {
            muted = !muted
            appState.bgExecutor.execute {
                runCatching { appState.castClient.setMuted(muted) }
                    .onFailure { appState.logStore.log("Mute-Fehler: ${it.message}", "ERROR", "CAST") }
            }
        }

        findViewById<MaterialButton>(R.id.btnQuitApp).setOnClickListener {
            appState.bgExecutor.execute {
                runCatching { appState.castClient.stopActiveApp() }
                    .onFailure { appState.logStore.log("App-Stopp-Fehler: ${it.message}", "ERROR", "CAST") }
            }
        }

        btnToggleServer.setOnClickListener {
            if (appState.dashHubServer.isRunning) {
                appState.dashHubServer.stop()
                syncServerUi(false, "")
                return@setOnClickListener
            }

            appState.dashHubServer.title = etDashTitle.text.toString().ifBlank { "Nest Hub DashHub" }
            appState.dashHubServer.iframeUrl = etDashIframe.text.toString().trim()
            val port = etDashPort.text.toString().toIntOrNull() ?: 8765
            savePreferences()
            try {
                val url = appState.dashHubServer.start(port)
                syncServerUi(true, url)
                etCastUrl.setText(url)
                appState.bgExecutor.execute { appState.scriptManager.triggerEvent("on_server_start") }
            } catch (e: Exception) {
                appState.logStore.log("DashHub-Start fehlgeschlagen: ${e.message}", "ERROR", "DASHHUB")
                Toast.makeText(this, "Server-Fehler: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnCastUrl).setOnClickListener {
            val url = etCastUrl.text.toString().trim()
            val force = cbForceReload.isChecked
            val keepAlive = cbKeepAlive.isChecked
            val intervalSec = etKeepAliveSec.text.toString().toIntOrNull() ?: 480
            savePreferences()

            appState.bgExecutor.execute {
                try {
                    appState.castClient.castDashboardUrl(url, force = force)
                    if (keepAlive) {
                        appState.castClient.startKeepAlive(url, intervalSec)
                    }
                } catch (e: Exception) {
                    appState.logStore.log("Cast fehlgeschlagen: ${e.message}", "ERROR", "CAST")
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnStopKeepAlive).setOnClickListener {
            appState.castClient.stopKeepAlive()
        }

        // Responsive Editor listeners
        spPortraitColumns.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressResponsiveSpinnerCallbacks) return
                val cols = position + 1
                if (appState.layoutStore.getLayout().portraitColumns != cols) {
                    appState.layoutStore.setPortraitColumns(cols)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        spGridColumns.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressResponsiveSpinnerCallbacks) return
                val cols = position + 2
                if (appState.layoutStore.getLayout().landscapeColumns != cols) {
                    appState.layoutStore.setLandscapeColumns(cols)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        spOrientationMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressResponsiveSpinnerCallbacks) return
                val mode = DashboardLayoutConfig.VALID_ORIENTATION_MODES.getOrElse(position) { "auto" }
                if (appState.layoutStore.getLayout().orientationMode != mode) {
                    appState.layoutStore.setOrientationMode(mode)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        spDensityMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressResponsiveSpinnerCallbacks) return
                val density = DashboardLayoutConfig.VALID_DENSITY_MODES.getOrElse(position) { "auto" }
                if (appState.layoutStore.getLayout().densityMode != density) {
                    appState.layoutStore.setDensityMode(density)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<MaterialButton>(R.id.btnResetLayout).setOnClickListener {
            editingWidgetId = null
            tvWidgetFormTitle.text = "Kachel konfigurieren / neu anlegen"
            appState.layoutStore.resetToDefault()
        }

        findViewById<MaterialButton>(R.id.btnAddWidget).setOnClickListener {
            val w = readWidgetFromForm(newId = true)
            appState.layoutStore.addWidget(w)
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
            appState.layoutStore.updateWidget(updated)
            editingWidgetId = null
            tvWidgetFormTitle.text = "Kachel konfigurieren / neu anlegen"
            Toast.makeText(this, "Kachel '${updated.title}' gespeichert", Toast.LENGTH_SHORT).show()
        }

        // Scripts listeners
        spScripts.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val list = appState.scriptManager.listScripts()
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
            if (id != null && appState.scriptManager.deleteScript(id)) {
                editingScriptId = null
                Toast.makeText(this, "Skript gelöscht", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnRunScript).setOnClickListener {
            val scriptToRun = saveCurrentScriptFromForm()
            tvScriptStatus.text = "Führe '${scriptToRun.name}' aus..."
            tvScriptStatus.setTextColor(getColor(R.color.accent_blue))
            appState.bgExecutor.execute {
                val res = appState.scriptManager.execute(scriptToRun, sourceEvent = "button")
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
            appState.bgExecutor.execute {
                val rc = appState.diagnostics.runSequentialChecks(host, port)
                runOnUiThread {
                    tvDiagResult.text = "Letzter Rückgabewert: RC=$rc (${if (rc == 0) "OK" else "FEHLER"})"
                    tvDiagResult.setTextColor(
                        getColor(if (rc == 0) R.color.status_ok else R.color.status_err),
                    )
                }
            }
        }
    }

    // ---- WLAN Backup Handlers -----------------------------------------------

    private fun onStartBackup() {
        if (appState.backupManager.isRunning) {
            Toast.makeText(this, "Backup läuft bereits.", Toast.LENGTH_SHORT).show()
            return
        }
        val modeIdx = spBackupMode.selectedItemPosition
        val targetDir = File(etBackupDir.text.toString().trim().ifEmpty { appState.backupDir.absolutePath })
        val host = etBackupHost.text.toString().trim().ifEmpty { etHost.text.toString().trim() }
        val port = etBackupPort.text.toString().toIntOrNull() ?: 8008
        val imageUrl = etBackupImageUrl.text.toString().trim()

        btnStartBackup.isEnabled = false
        pbBackup.progress = 0
        tvBackupStatus.text = "Status: Starte WLAN-Backup..."
        tvBackupStatus.setTextColor(getColor(R.color.accent_blue))

        appState.bgExecutor.execute {
            val result = try {
                if (modeIdx == 0) {
                    appState.backupManager.createWifiDeviceSnapshot(
                        host = host,
                        eurekaPort = port,
                        targetDir = targetDir,
                    ) { p ->
                        runOnUiThread {
                            pbBackup.progress = p.percent
                            tvBackupStatus.text = "${p.percent}% · ${p.stepTitle} (${formatBytes(p.bytesWritten)})"
                        }
                    }
                } else {
                    appState.backupManager.streamCustomOsImage(
                        imageUrl = imageUrl,
                        targetDir = targetDir,
                    ) { p ->
                        runOnUiThread {
                            pbBackup.progress = p.percent
                            val speed = String.format(Locale.US, "%.2f MB/s", p.speedMbps)
                            tvBackupStatus.text = "${p.percent}% · ${p.stepTitle} (${formatBytes(p.bytesWritten)} · $speed)"
                        }
                    }
                }
            } catch (e: Exception) {
                BackupResult(false, "", "", 0L, "", emptyList(), "Fehler: ${e.message}")
            }

            runOnUiThread {
                btnStartBackup.isEnabled = true
                pbBackup.progress = if (result.success) 100 else 0
                tvBackupStatus.text = if (result.success) {
                    "Fertig (100%): ${result.fileName} (${formatBytes(result.sizeBytes)})"
                } else {
                    result.detail
                }
                tvBackupStatus.setTextColor(getColor(if (result.success) R.color.status_ok else R.color.status_err))
                refreshBackupList()
            }
        }
    }

    private fun refreshBackupList() {
        val dir = File(etBackupDir.text.toString().trim().ifEmpty { appState.backupDir.absolutePath })
        val backups = appState.backupManager.listBackups(dir)
        llBackupList.removeAllViews()
        val density = resources.displayMetrics.density
        val pad = (8 * density).toInt()

        if (backups.isEmpty()) {
            llBackupList.addView(
                TextView(this).apply {
                    text = "Noch keine lokalen Backups in ${dir.absolutePath}"
                    setTextColor(getColor(R.color.text_muted))
                    textSize = 11f
                },
            )
            return
        }

        backups.forEach { item ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(getColor(R.color.surface_dark))
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (6 * density).toInt() }
            }
            val tv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = "${item.file.name}\n${formatBytes(item.sizeBytes)} · ${item.modifiedAt}"
                setTextColor(getColor(R.color.text_primary))
                textSize = 11f
            }
            val delBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "✕"
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                setTextColor(getColor(R.color.status_err))
                setOnClickListener {
                    appState.backupManager.deleteBackup(item.file)
                    refreshBackupList()
                }
            }
            row.addView(tv)
            row.addView(delBtn)
            llBackupList.addView(row)
        }
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun syncServerUi(running: Boolean, url: String) {
        if (running) {
            btnToggleServer.text = "DashHub stoppen"
            tvServerUrl.text = url
        } else {
            btnToggleServer.text = "DashHub starten"
            tvServerUrl.text = "Server gestoppt"
        }
    }

    private fun syncConnectionUi(connected: Boolean, host: String) {
        if (connected) {
            tvConnStatus.text = "Verbunden ($host)"
            tvConnStatus.setTextColor(getColor(R.color.status_ok))
        } else {
            tvConnStatus.text = "Nicht verbunden"
            tvConnStatus.setTextColor(getColor(R.color.text_muted))
        }
    }

    // ---- Editor Helpers -----------------------------------------------------

    private fun renderEditorWidgetList(cfg: DashboardLayoutConfig) {
        val profile = currentResponsiveProfile(cfg)
        tvLayoutRev.text = "Rev ${cfg.revision} · ${cfg.widgets.size} Kacheln"
        tvResponsiveStatus.text = profile.summaryLabel()
        tvSubtitle.text = profile.summaryLabel()

        suppressResponsiveSpinnerCallbacks = true
        spPortraitColumns.setSelection((cfg.portraitColumns - 1).coerceIn(0, 2))
        spGridColumns.setSelection((cfg.landscapeColumns - 2).coerceIn(0, 2))
        spOrientationMode.setSelection(
            DashboardLayoutConfig.VALID_ORIENTATION_MODES.indexOf(cfg.orientationMode).coerceAtLeast(0),
        )
        spDensityMode.setSelection(
            DashboardLayoutConfig.VALID_DENSITY_MODES.indexOf(cfg.densityMode).coerceAtLeast(0),
        )
        suppressResponsiveSpinnerCallbacks = false

        llWidgetList.removeAllViews()
        val density = resources.displayMetrics.density
        val pad = ((profile.cardPaddingDp * 0.6f).toInt().coerceAtLeast(6) * density).toInt()
        val gap = ((profile.gridGapDp * 0.5f).toInt().coerceAtLeast(4) * density).toInt()

        cfg.widgets.forEachIndexed { idx, widget ->
            val clampedSpan = profile.clampColSpan(widget.colSpan)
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
                val sizeTag = "${clampedSpan}×${widget.rowSpan}"
                text = "${idx + 1}. ${widget.title}$statusTag\n[${widget.type}] · Größe $sizeTag"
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

            row.addView(smallBtn("▲", getColor(R.color.text_primary)) { appState.layoutStore.moveWidget(widget.id, -1) })
            row.addView(smallBtn("▼", getColor(R.color.text_primary)) { appState.layoutStore.moveWidget(widget.id, +1) })
            row.addView(smallBtn("✎", getColor(R.color.accent_blue)) { loadWidgetIntoForm(widget) })
            row.addView(smallBtn("✕", getColor(R.color.status_err)) {
                if (editingWidgetId == widget.id) editingWidgetId = null
                appState.layoutStore.removeWidget(widget.id)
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

        val scripts = appState.scriptManager.listScripts()
        val scriptIdx = scripts.indexOfFirst { it.id == widget.scriptId }
        spWidgetScript.setSelection(if (scriptIdx >= 0) scriptIdx + 1 else 0)
    }

    private fun readWidgetFromForm(newId: Boolean): DashboardWidget {
        val type = DashboardWidget.VALID_TYPES.getOrElse(spWidgetType.selectedItemPosition) { "note" }
        val span = (spWidgetSpan.selectedItemPosition + 1).coerceIn(1, 3)
        val color = accentColors.getOrElse(spWidgetColor.selectedItemPosition) { accentColors.first() }.first
        val scripts = appState.scriptManager.listScripts()
        val scriptPos = spWidgetScript.selectedItemPosition - 1
        val linkedScriptId = if (scriptPos in scripts.indices) scripts[scriptPos].id else ""

        return DashboardWidget(
            id = if (newId) "w-${UUID.randomUUID().toString().take(8)}" else (editingWidgetId ?: ""),
            type = type,
            title = etWidgetTitle.text.toString().trim().ifEmpty { type.uppercase(Locale.US) },
            subtitle = etWidgetSubtitle.text.toString().trim(),
            accentColor = color,
            colSpan = span,
            rowSpan = 1,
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
        val existing = editingScriptId?.let { appState.scriptManager.getScript(it) }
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
        val saved = appState.scriptManager.saveScript(draft)
        editingScriptId = saved.id
        return saved
    }

    // ---- Updater, Log & Lifecycle -------------------------------------------

    private fun runUpdateCheck() {
        tvUpdateBadge.text = "Prüfe..."
        appState.bgExecutor.execute {
            val res = appState.updater.checkForUpdates()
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
            appState.bgExecutor.execute {
                try {
                    appState.updater.downloadAndPromptInstall(this, apkUrl)
                } catch (e: Exception) {
                    appState.logStore.log("APK-Download fehlgeschlagen: ${e.message}", "ERROR", "UPDATER")
                }
            }
        } else {
            val repoUrl = "https://github.com/${BuildConfig.REPO_OWNER}/${BuildConfig.REPO_NAME}/releases"
            appState.logStore.log("Öffne Releases-Seite: $repoUrl", "INFO", "UPDATER")
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(repoUrl)))
        }
    }

    private fun appendLogLine(line: String) {
        tvLogConsole.append(line + "\n")
        svLog.post { svLog.fullScroll(View.FOCUS_DOWN) }
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences("nest_hub_os_prefs", MODE_PRIVATE)
        val savedHost = prefs.getString("host", "").orEmpty()
        etHost.setText(savedHost)
        etPort.setText(prefs.getInt("port", 8009).toString())
        etBackupHost.setText(prefs.getString("backup_host", savedHost))
        etBackupPort.setText(prefs.getInt("backup_port", 8008).toString())
        etBackupImageUrl.setText(prefs.getString("backup_image_url", ""))
        etDashTitle.setText(prefs.getString("dash_title", "Nest Hub DashHub"))
        etDashPort.setText(prefs.getInt("dash_port", 8765).toString())
        etDashIframe.setText(prefs.getString("dash_iframe", ""))
        etCastUrl.setText(prefs.getString("cast_url", appState.dashHubServer.lanUrl))
        cbKeepAlive.isChecked = prefs.getBoolean("keep_alive", true)
        etKeepAliveSec.setText(prefs.getInt("keep_alive_sec", 480).toString())
        cbAutoUpdate.isChecked = prefs.getBoolean("auto_update", true)
        showContextHelp = prefs.getBoolean("show_gui_help", false)
        landscapeRailVisible = prefs.getBoolean("landscape_rail_visible", true)
    }

    private fun savePreferences() {
        getSharedPreferences("nest_hub_os_prefs", MODE_PRIVATE).edit()
            .putString("host", etHost.text.toString().trim())
            .putInt("port", etPort.text.toString().toIntOrNull() ?: 8009)
            .putString("backup_host", etBackupHost.text.toString().trim())
            .putInt("backup_port", etBackupPort.text.toString().toIntOrNull() ?: 8008)
            .putString("backup_image_url", etBackupImageUrl.text.toString().trim())
            .putString("dash_title", etDashTitle.text.toString().trim())
            .putInt("dash_port", etDashPort.text.toString().toIntOrNull() ?: 8765)
            .putString("dash_iframe", etDashIframe.text.toString().trim())
            .putString("cast_url", etCastUrl.text.toString().trim())
            .putBoolean("keep_alive", cbKeepAlive.isChecked)
            .putInt("keep_alive_sec", etKeepAliveSec.text.toString().toIntOrNull() ?: 480)
            .putBoolean("auto_update", cbAutoUpdate.isChecked)
            .putBoolean("show_gui_help", showContextHelp)
            .putBoolean("landscape_rail_visible", landscapeRailVisible)
            .apply()
    }

    override fun onDestroy() {
        savePreferences()
        val profile = currentResponsiveProfile(appState.layoutStore.getLayout())
        appState.layoutStore.saveUiViewState(profile.orientation, activeTabIndex)
        appState.logStore.removeListener(logListener)
        appState.layoutStore.removeListener(layoutListener)
        appState.scriptManager.removeListener(scriptsListener)
        appState.uiCallbacks = null

        if (!isChangingConfigurations && isFinishing) {
            appState.discoveryManager.stopDiscovery()
            appState.castClient.disconnect()
            appState.dashHubServer.stop()
            appState.startupInitialized.set(false)
        }
        super.onDestroy()
    }

    companion object {
        private const val KEY_ACTIVE_TAB = "active_tab"
        private const val KEY_EDIT_WIDGET_ID = "edit_widget_id"
        private const val KEY_EDIT_SCRIPT_ID = "edit_script_id"
        private const val KEY_SCROLL_Y = "scroll_y"
        private const val KEY_SHOW_HELP = "show_help"
        private const val KEY_RAIL_VISIBLE = "rail_visible"
    }
}
