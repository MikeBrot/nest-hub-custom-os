package de.mikebrot.nesthubos

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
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

    // Software-Modus & Web-Player views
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
    private lateinit var spMediaPreset: Spinner
    private lateinit var etMediaStreamUrl: EditText

    // Visual Landscape Preview views + Fullscreen Dialog
    private lateinit var tvPreviewUrl: TextView
    private lateinit var spPreviewMode: Spinner
    private lateinit var wvLandscapePreview: WebView
    private var fullscreenPreviewDialog: Dialog? = null

    // Flexible Launcher Editor & Multi-Select views
    private lateinit var tvLayoutRev: TextView
    private lateinit var tvResponsiveStatus: TextView
    private lateinit var spPortraitColumns: Spinner
    private lateinit var spGridColumns: Spinner
    private lateinit var spOrientationMode: Spinner
    private lateinit var spDensityMode: Spinner
    private lateinit var spEditorPage: Spinner
    private lateinit var etNewPageName: EditText
    private lateinit var cbSelectAllWidgets: CheckBox
    private lateinit var llWidgetList: LinearLayout
    private lateinit var tvWidgetFormTitle: TextView
    private lateinit var spWidgetType: Spinner
    private lateinit var spWidgetSpan: Spinner
    private lateinit var spWidgetShape: Spinner
    private lateinit var spWidgetBorder: Spinner
    private lateinit var etWidgetIcon: EditText
    private lateinit var seekWidgetOpacity: SeekBar
    private lateinit var etWidgetTitle: EditText
    private lateinit var etWidgetSubtitle: EditText
    private lateinit var spWidgetColor: Spinner
    private lateinit var cbWidgetEnabled: CheckBox
    private lateinit var etWidgetUrl: EditText
    private lateinit var spWidgetActionType: Spinner
    private lateinit var spWidgetScript: Spinner
    private lateinit var spWidgetIotTarget: Spinner
    private lateinit var etWidgetActionPayload: EditText

    // Smart Home & Local AI views
    private lateinit var llIotDeviceList: LinearLayout
    private lateinit var etIotName: EditText
    private lateinit var spIotProvider: Spinner
    private lateinit var spIotType: Spinner
    private lateinit var etIotHost: EditText
    private lateinit var etIotRemoteId: EditText
    private lateinit var etIotEndpointUrl: EditText
    private lateinit var etTuyaClientId: EditText
    private lateinit var etTuyaSecret: EditText
    private lateinit var etEwelinkToken: EditText
    private lateinit var etAlexaToken: EditText
    private lateinit var spAiProvider: Spinner
    private lateinit var spAvatarStyle: Spinner
    private lateinit var etAiBaseUrl: EditText
    private lateinit var etAiModel: EditText
    private lateinit var etAiApiKey: EditText
    private lateinit var cbAiTts: CheckBox
    private lateinit var cbFloatingAvatar: CheckBox
    private lateinit var etAiTestPrompt: EditText
    private lateinit var tvAiLastReply: TextView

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

    // Diagnostics, Permissions, Updater & Log views
    private lateinit var llPermissionsList: LinearLayout
    private lateinit var tvDiagResult: TextView
    private lateinit var tvLocalCommit: TextView
    private lateinit var tvRemoteCommit: TextView
    private lateinit var tvUpdateDetail: TextView
    private lateinit var cbAutoUpdate: CheckBox
    private lateinit var svLog: ScrollView
    private lateinit var tvLogConsole: TextView

    private val discoveredDevices = mutableListOf<DiscoveredCastDevice>()
    private val selectedWidgetIds = mutableSetOf<String>()
    private lateinit var deviceAdapter: ArrayAdapter<String>
    private lateinit var scriptSpinnerAdapter: ArrayAdapter<String>
    private lateinit var widgetScriptAdapter: ArrayAdapter<String>
    private lateinit var widgetIotAdapter: ArrayAdapter<String>
    private lateinit var editorPageAdapter: ArrayAdapter<String>

    private var muted = false
    private var latestApkUrl: String? = null
    private var latestApkSha256Url: String? = null
    private var selectedBackupTreeUri: Uri? = null
    private var editingWidgetId: String? = null
    private var editingScriptId: String? = null
    private var editingIotId: String? = null
    private var activeTabIndex: Int = 0
    private var showContextHelp: Boolean = false
    private var landscapeRailVisible: Boolean = true
    private var suppressResponsiveSpinnerCallbacks = false
    private var suppressTabSelection = false
    private var previewLoaded = false

    private val navTitles = listOf(
        "Dual-Launcher",
        "Preview",
        "Presets & Editor",
        "Smart Home & KI",
        "Backup",
        "Skripte",
        "Diagnose",
        "Update",
        "Handbuch",
        "App-Drawer",
    )

    private val navMenuIds = listOf(
        R.id.nav_software,
        R.id.nav_preview,
        R.id.nav_editor,
        R.id.nav_smarthome_ai,
        R.id.nav_backup,
        R.id.nav_scripts,
        R.id.nav_diagnostics,
        R.id.nav_update,
        R.id.nav_manual,
        R.id.nav_app_drawer,
    )

    private val pickBackupDirLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            selectedBackupTreeUri = uri
            val resolvedDir = resolveTreeUriToWritableDir(uri)
            etBackupDir.setText(resolvedDir.absolutePath)
            appState.logStore.log(
                "Backup-Ordner über SAF gewählt (URI=$uri · lokaler Arbeitsordner=${resolvedDir.absolutePath}).",
                "INFO",
                "BACKUP",
            )
            toast("SAF-Backup-Ziel gesetzt (Export direkt in gewählten Ordner aktiv)")
            refreshBackupList()
        }
    }

    private val pickBackupImageLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val cached = copyUriToCacheFile(uri, "custom_os.img")
            if (cached != null) {
                val port = etDashPort.text.toString().toIntOrNull() ?: 8765
                val baseUrl = if (appState.dashHubServer.isRunning) appState.dashHubServer.lanUrl else appState.dashHubServer.start(port)
                val token = appState.registerPickedLocalFile(cached)
                val localUrl = "${baseUrl.trimEnd('/')}/local-media/$token"
                etBackupImageUrl.setText(localUrl)
                appState.logStore.log("Image-Datei über File-Picker geladen: ${cached.name} -> $localUrl", "INFO", "BACKUP")
                toast("Datei gewählt: ${cached.name}")
            }
        }
    }

    private val pickMediaFileLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val cached = copyUriToCacheFile(uri, "media_stream")
            if (cached != null) {
                val port = etDashPort.text.toString().toIntOrNull() ?: 8765
                val baseUrl = if (appState.dashHubServer.isRunning) appState.dashHubServer.lanUrl else appState.dashHubServer.start(port)
                syncServerUi(true, baseUrl)
                val token = appState.registerPickedLocalFile(cached)
                val localUrl = "${baseUrl.trimEnd('/')}/local-media/$token"
                etMediaStreamUrl.setText(localUrl)
                appState.logStore.log("Lokale Medien-/Bilddatei über File-Picker bereitgestellt: $localUrl", "INFO", "MEDIA")
                toast("Lokale Datei bereit: ${cached.name}")
            }
        }
    }

    private val pickRestoreZipLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val cached = copyUriToCacheFile(uri, "snapshot_restore.zip")
            if (cached != null) {
                restoreFromSnapshotFile(cached)
            } else {
                toast("Konnte Snapshot-ZIP nicht lesen.")
            }
        }
    }

    private val dualLauncherListener: (DualLauncherState) -> Unit = { st ->
        runOnUiThread { syncDualLauncherUi(st) }
    }

    private val schedulesListener: (List<AutomationSchedule>) -> Unit = { items ->
        runOnUiThread { renderSchedulesList(items) }
    }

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

    private val iotListener: (List<SmartHomeDevice>) -> Unit = { list ->
        runOnUiThread { renderIotDevices(list) }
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
        setupMediaPresets()
        setupSmartHomeAndAiControls()
        setupPreviewWebView()
        setupBackupControls()
        loadPreferences()

        val savedLayout = appState.layoutStore.getLayout()
        activeTabIndex = savedInstanceState?.getInt(KEY_ACTIVE_TAB, savedLayout.lastActiveTab)
            ?: savedLayout.lastActiveTab
        editingWidgetId = savedInstanceState?.getString(KEY_EDIT_WIDGET_ID)
        editingScriptId = savedInstanceState?.getString(KEY_EDIT_SCRIPT_ID)
        editingIotId = savedInstanceState?.getString(KEY_EDIT_IOT_ID)
        val savedScrollY = savedInstanceState?.getInt(KEY_SCROLL_Y, 0) ?: 0
        if (savedInstanceState != null) {
            showContextHelp = savedInstanceState.getBoolean(KEY_SHOW_HELP, showContextHelp)
            landscapeRailVisible = savedInstanceState.getBoolean(KEY_RAIL_VISIBLE, landscapeRailVisible)
        }

        setupListeners()
        setupV17DualLauncherAndExtras()
        setupV18SchedulesAndRestore()
        runCatching {
            androidx.core.content.ContextCompat.startForegroundService(
                this,
                Intent(this, DualLauncherService::class.java),
            )
        }
        svLandscapeNavRail?.visibility = if (landscapeRailVisible) View.VISIBLE else View.GONE

        selectView(activeTabIndex.coerceIn(0, 9))
        updateContextHelpUi()
        renderManualContent("")
        renderPermissionsStatus()
        syncServerUi(appState.dashHubServer.isRunning, appState.dashHubServer.lanUrl)
        val snap = appState.castClient.getStatusSnapshot()
        syncConnectionUi(snap.connected, snap.host)

        val recent = appState.logStore.readRecent(300)
        tvLogConsole.text = if (recent.isEmpty()) "" else recent.joinToString("\n") + "\n"
        svLog.post { svLog.fullScroll(View.FOCUS_DOWN) }
        appState.logStore.addListener(logListener)
        appState.layoutStore.addListener(layoutListener)
        appState.scriptManager.addListener(scriptsListener)
        appState.smartHomeManager.addListener(iotListener)
        appState.dualLauncherManager.addListener(dualLauncherListener)

        renderEditorWidgetList(savedLayout)
        refreshScriptSpinners(appState.scriptManager.listScripts())
        renderIotDevices(appState.smartHomeManager.listDevices())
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

    override fun onResume() {
        super.onResume()
        renderPermissionsStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_ACTIVE_TAB, activeTabIndex)
        outState.putString(KEY_EDIT_WIDGET_ID, editingWidgetId)
        outState.putString(KEY_EDIT_SCRIPT_ID, editingScriptId)
        outState.putString(KEY_EDIT_IOT_ID, editingIotId)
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
        spMediaPreset = findViewById(R.id.spMediaPreset)
        etMediaStreamUrl = findViewById(R.id.etMediaStreamUrl)

        tvPreviewUrl = findViewById(R.id.tvPreviewUrl)
        spPreviewMode = findViewById(R.id.spPreviewMode)
        wvLandscapePreview = findViewById(R.id.wvLandscapePreview)

        tvLayoutRev = findViewById(R.id.tvLayoutRev)
        tvResponsiveStatus = findViewById(R.id.tvResponsiveStatus)
        spPortraitColumns = findViewById(R.id.spPortraitColumns)
        spGridColumns = findViewById(R.id.spGridColumns)
        spOrientationMode = findViewById(R.id.spOrientationMode)
        spDensityMode = findViewById(R.id.spDensityMode)
        spEditorPage = findViewById(R.id.spEditorPage)
        etNewPageName = findViewById(R.id.etNewPageName)
        cbSelectAllWidgets = findViewById(R.id.cbSelectAllWidgets)
        llWidgetList = findViewById(R.id.llWidgetList)
        tvWidgetFormTitle = findViewById(R.id.tvWidgetFormTitle)
        spWidgetType = findViewById(R.id.spWidgetType)
        spWidgetSpan = findViewById(R.id.spWidgetSpan)
        spWidgetShape = findViewById(R.id.spWidgetShape)
        spWidgetBorder = findViewById(R.id.spWidgetBorder)
        etWidgetIcon = findViewById(R.id.etWidgetIcon)
        seekWidgetOpacity = findViewById(R.id.seekWidgetOpacity)
        etWidgetTitle = findViewById(R.id.etWidgetTitle)
        etWidgetSubtitle = findViewById(R.id.etWidgetSubtitle)
        spWidgetColor = findViewById(R.id.spWidgetColor)
        cbWidgetEnabled = findViewById(R.id.cbWidgetEnabled)
        etWidgetUrl = findViewById(R.id.etWidgetUrl)
        spWidgetActionType = findViewById(R.id.spWidgetActionType)
        spWidgetScript = findViewById(R.id.spWidgetScript)
        spWidgetIotTarget = findViewById(R.id.spWidgetIotTarget)
        etWidgetActionPayload = findViewById(R.id.etWidgetActionPayload)

        llIotDeviceList = findViewById(R.id.llIotDeviceList)
        etIotName = findViewById(R.id.etIotName)
        spIotProvider = findViewById(R.id.spIotProvider)
        spIotType = findViewById(R.id.spIotType)
        etIotHost = findViewById(R.id.etIotHost)
        etIotRemoteId = findViewById(R.id.etIotRemoteId)
        etIotEndpointUrl = findViewById(R.id.etIotEndpointUrl)
        etTuyaClientId = findViewById(R.id.etTuyaClientId)
        etTuyaSecret = findViewById(R.id.etTuyaSecret)
        etEwelinkToken = findViewById(R.id.etEwelinkToken)
        etAlexaToken = findViewById(R.id.etAlexaToken)
        spAiProvider = findViewById(R.id.spAiProvider)
        spAvatarStyle = findViewById(R.id.spAvatarStyle)
        etAiBaseUrl = findViewById(R.id.etAiBaseUrl)
        etAiModel = findViewById(R.id.etAiModel)
        etAiApiKey = findViewById(R.id.etAiApiKey)
        cbAiTts = findViewById(R.id.cbAiTts)
        cbFloatingAvatar = findViewById(R.id.cbFloatingAvatar)
        etAiTestPrompt = findViewById(R.id.etAiTestPrompt)
        tvAiLastReply = findViewById(R.id.tvAiLastReply)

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

        llPermissionsList = findViewById(R.id.llPermissionsList)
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
            findViewById(R.id.tabSmartHomeAi),
            findViewById(R.id.tabBackup),
            findViewById(R.id.tabScripts),
            findViewById(R.id.tabDiagnostics),
            findViewById(R.id.tabUpdate),
            findViewById(R.id.tabManual),
            findViewById(R.id.tabAppDrawer),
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

        navView.setNavigationItemSelectedListener { item ->
            val idx = navMenuIds.indexOf(item.itemId)
            if (idx >= 0) selectView(idx)
            drawerLayout.closeDrawer(GravityCompat.START)
            true
        }

        llLandscapeNavRail?.let { rail ->
            rail.removeAllViews()
            landscapeNavButtons.clear()
            val density = resources.displayMetrics.density
            navTitles.forEachIndexed { idx, title ->
                val btn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = "${idx + 1}. $title"
                    textSize = 11f
                    gravity = Gravity.START or Gravity.CENTER_VERTICAL
                    isAllCaps = false
                    insetTop = 0
                    insetBottom = 0
                    setPadding((9 * density).toInt(), (5 * density).toInt(), (7 * density).toInt(), (5 * density).toInt())
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (36 * density).toInt(),
                    ).apply { bottomMargin = (4 * density).toInt() }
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

        when (safeIdx) {
            HelpGuideCatalog.VIEW_PREVIEW -> ensureAndLoadLandscapePreview(forceReload = !previewLoaded)
            HelpGuideCatalog.VIEW_EDITOR -> {
                refreshPresetSpinner()
                refreshEditorIotSpinner()
            }
            HelpGuideCatalog.VIEW_BACKUP -> {
                if (etBackupHost.text.isNullOrBlank() && !etHost.text.isNullOrBlank()) {
                    etBackupHost.setText(etHost.text.toString().trim())
                }
                refreshBackupList()
            }
            HelpGuideCatalog.VIEW_DIAGNOSTICS -> renderPermissionsStatus()
            HelpGuideCatalog.VIEW_MANUAL -> renderManualContent(etManualFilter.text.toString())
            HelpGuideCatalog.VIEW_APP_DRAWER -> renderAppDrawerGrid()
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

    private fun setupMediaPresets() {
        val titles = listOf("-- Webradio / YouTube Preset wählen --") +
            MediaStreamController.BUILTIN_PRESETS.map { "[${it.category.uppercase(Locale.US)}] ${it.title}" }
        spMediaPreset.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, titles)
        spMediaPreset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val idx = position - 1
                if (idx in MediaStreamController.BUILTIN_PRESETS.indices) {
                    etMediaStreamUrl.setText(MediaStreamController.BUILTIN_PRESETS[idx].url)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
    }

    private fun setupSmartHomeAndAiControls() {
        spIotProvider.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            SmartHomeDevice.VALID_PROVIDERS,
        )
        spIotType.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            SmartHomeDevice.VALID_DEVICE_TYPES,
        )
        spAiProvider.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            AiConfig.VALID_PROVIDERS,
        )
        spAvatarStyle.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            AiConfig.VALID_AVATAR_STYLES,
        )

        val creds = appState.smartHomeManager.getCredentials()
        etTuyaClientId.setText(creds.tuyaClientId)
        etTuyaSecret.setText(creds.tuyaClientSecret)
        etEwelinkToken.setText(creds.ewelinkAccessToken)
        etAlexaToken.setText(creds.alexaDefaultToken)

        val aiCfg = appState.aiManager.getConfig()
        spAiProvider.setSelection(AiConfig.VALID_PROVIDERS.indexOf(aiCfg.provider).coerceAtLeast(0))
        spAvatarStyle.setSelection(AiConfig.VALID_AVATAR_STYLES.indexOf(aiCfg.avatarStyle).coerceAtLeast(0))
        etAiBaseUrl.setText(aiCfg.baseUrl)
        etAiModel.setText(aiCfg.model)
        etAiApiKey.setText(aiCfg.apiKey)
        cbAiTts.isChecked = aiCfg.ttsEnabled
        cbFloatingAvatar.isChecked = appState.layoutStore.getLayout().floatingAvatarOpen
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun setupPreviewWebView() {
        spPreviewMode.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Drag&Drop-Editor (/editor)", "Live-Launcher (/ · Swipe & Overlay)"),
        )
        spPreviewMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (activeTabIndex == HelpGuideCatalog.VIEW_PREVIEW) {
                    ensureAndLoadLandscapePreview(forceReload = true)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        configureInteractiveWebView(wvLandscapePreview)
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun configureInteractiveWebView(webView: WebView) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mediaPlaybackRequiresUserGesture = false
        }
        webView.webViewClient = WebViewClient()
        webView.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    private fun currentPreviewPath(): String =
        if (spPreviewMode.selectedItemPosition == 1) "/" else "/editor"

    private fun ensureServerStartedForPreview(): Boolean {
        if (!appState.dashHubServer.isRunning) {
            appState.dashHubServer.title = etDashTitle.text.toString().ifBlank { "Nest Hub DashHub" }
            val port = etDashPort.text.toString().toIntOrNull() ?: 8765
            try {
                val url = appState.dashHubServer.start(port)
                syncServerUi(true, url)
                if (etCastUrl.text.isNullOrBlank()) etCastUrl.setText(url)
            } catch (e: Exception) {
                tvPreviewUrl.text = "Server-Fehler: ${e.message}"
                return false
            }
        }
        return true
    }

    private fun ensureAndLoadLandscapePreview(forceReload: Boolean) {
        if (!ensureServerStartedForPreview()) return
        val path = currentPreviewPath()
        val localUrl = "http://127.0.0.1:${appState.dashHubServer.boundPort}$path"
        val lanUrl = "${appState.dashHubServer.lanUrl.trimEnd('/')}$path"
        tvPreviewUrl.text = "Vorschau aktiv: $lanUrl"
        if (forceReload || wvLandscapePreview.url != localUrl) {
            wvLandscapePreview.loadUrl(localUrl)
            previewLoaded = true
        }
    }

    /**
     * Opens an expandable Fullscreen Landscape Preview Dialog with a prominent Close button (✕)
     * for direct tile editing, swipe testing, and overlay interaction.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun showExpandableFullscreenPreviewDialog() {
        if (!ensureServerStartedForPreview()) return
        fullscreenPreviewDialog?.dismiss()

        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val density = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.bg_dark))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(getColor(R.color.panel_dark))
            setPadding((12 * density).toInt(), (8 * density).toInt(), (12 * density).toInt(), (8 * density).toInt())
        }

        val titleTv = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            text = "⛶ DashHub Landscape-Vollbildvorschau (1024×600 Live)"
            setTextColor(getColor(R.color.accent_blue))
            textSize = 14f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

        val fullWebView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            setBackgroundColor(getColor(R.color.console_bg))
        }
        configureInteractiveWebView(fullWebView)

        val modeSwitchBtn = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            var inLauncher = spPreviewMode.selectedItemPosition == 1
            text = if (inLauncher) "→ Drag&Drop-Editor" else "→ Live-Launcher"
            textSize = 11f
            setTextColor(getColor(R.color.text_primary))
            setOnClickListener {
                inLauncher = !inLauncher
                val p = if (inLauncher) "/" else "/editor"
                text = if (inLauncher) "→ Drag&Drop-Editor" else "→ Live-Launcher"
                fullWebView.loadUrl("http://127.0.0.1:${appState.dashHubServer.boundPort}$p")
            }
        }

        val closeBtn = MaterialButton(this).apply {
            text = "✕ Schließen"
            textSize = 12f
            setBackgroundColor(getColor(R.color.status_err))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (38 * density).toInt(),
            ).apply { marginStart = (8 * density).toInt() }
            setOnClickListener {
                fullWebView.destroy()
                dialog.dismiss()
                ensureAndLoadLandscapePreview(forceReload = true)
            }
        }

        topBar.addView(titleTv)
        topBar.addView(modeSwitchBtn)
        topBar.addView(closeBtn)
        root.addView(topBar)
        root.addView(fullWebView)

        dialog.setContentView(root)
        dialog.setOnCancelListener {
            runCatching { fullWebView.destroy() }
            ensureAndLoadLandscapePreview(forceReload = true)
        }
        fullWebView.loadUrl("http://127.0.0.1:${appState.dashHubServer.boundPort}${currentPreviewPath()}")
        fullscreenPreviewDialog = dialog
        dialog.show()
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
        editorPageAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            mutableListOf("Hauptseite"),
        )
        spEditorPage.adapter = editorPageAdapter

        spWidgetType.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            DashboardWidget.VALID_TYPES,
        )
        spWidgetSpan.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            listOf("Breite 1", "Breite 2", "Breite 3", "Breite 4"),
        )
        spWidgetShape.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            DashboardWidget.VALID_SHAPES,
        )
        spWidgetBorder.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            DashboardWidget.VALID_BORDERS,
        )
        spWidgetColor.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            accentColors.map { it.second },
        )
        spWidgetActionType.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            DashboardWidget.VALID_UNIVERSAL_ACTIONS,
        )
        widgetScriptAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            mutableListOf("(kein Skript)"),
        )
        spWidgetScript.adapter = widgetScriptAdapter
        widgetIotAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            mutableListOf("(kein IoT-Gerät)"),
        )
        spWidgetIotTarget.adapter = widgetIotAdapter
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
        // 3-Bar Hamburger Menu Icon
        btnMenuDrawer.setOnClickListener {
            val rail = svLandscapeNavRail
            if (rail != null) {
                landscapeRailVisible = rail.visibility != View.VISIBLE
                rail.visibility = if (landscapeRailVisible) View.VISIBLE else View.GONE
                savePreferences()
            } else {
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    drawerLayout.openDrawer(GravityCompat.START)
                }
            }
        }

        // Context Help Toggle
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

        // Web-Player & Media Stream URL Controls
        findViewById<MaterialButton>(R.id.btnMediaOpenMini).setOnClickListener {
            val streamUrl = etMediaStreamUrl.text.toString().trim()
            if (streamUrl.isEmpty()) {
                Toast.makeText(this, "Bitte zuerst ein Preset wählen oder eine Stream-URL eingeben.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            ensureServerStartedForPreview()
            runCatching {
                val st = appState.mediaController.playStream(streamUrl, openMiniPlayer = true)
                Toast.makeText(this, "Mini-Player aktiv: ${st.title}", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this, "Stream-Fehler: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }

        findViewById<MaterialButton>(R.id.btnMediaDirectCast).setOnClickListener {
            val streamUrl = etMediaStreamUrl.text.toString().trim()
            if (streamUrl.isEmpty()) {
                Toast.makeText(this, "Bitte Stream-URL eingeben.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            appState.bgExecutor.execute {
                runCatching {
                    appState.castClient.castMediaStream(streamUrl)
                }.onFailure {
                    appState.logStore.log("Direkt-Cast Fehler: ${it.message}", "ERROR", "CAST")
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnMediaStop).setOnClickListener {
            appState.mediaController.stopStream(closeMini = true)
            if (appState.castClient.isConnected) {
                appState.bgExecutor.execute { runCatching { appState.castClient.stopActiveApp() } }
            }
        }

        // Visual Preview & Expandable Fullscreen Modal
        findViewById<MaterialButton>(R.id.btnPreviewExpand).setOnClickListener {
            showExpandableFullscreenPreviewDialog()
        }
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

        // Smart-Home & Local AI listeners
        findViewById<MaterialButton>(R.id.btnScanIot).setOnClickListener {
            Toast.makeText(this, "Suche LAN-Geräte (SSDP + Tuya UDP)...", Toast.LENGTH_SHORT).show()
            appState.bgExecutor.execute {
                val found = appState.smartHomeManager.discoverLanDevices()
                runOnUiThread {
                    Toast.makeText(this, "${found.size} neue(s) LAN-Gerät(e) erkannt", Toast.LENGTH_SHORT).show()
                }
            }
        }

        findViewById<MaterialButton>(R.id.btnSaveIotDevice).setOnClickListener {
            val saved = saveIotDeviceFromForm()
            Toast.makeText(this, "Smart-Home Gerät '${saved.name}' gespeichert", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnAddIotTile).setOnClickListener {
            val saved = saveIotDeviceFromForm()
            addIotWidgetToDashboard(saved)
        }

        findViewById<MaterialButton>(R.id.btnSaveIotCreds).setOnClickListener {
            val cur = appState.smartHomeManager.getCredentials()
            appState.smartHomeManager.saveCredentials(
                cur.copy(
                    tuyaClientId = etTuyaClientId.text.toString().trim(),
                    tuyaClientSecret = etTuyaSecret.text.toString().trim(),
                    ewelinkAccessToken = etEwelinkToken.text.toString().trim(),
                    alexaDefaultToken = etAlexaToken.text.toString().trim(),
                ),
            )
            Toast.makeText(this, "Smart-Home API-Zugangsdaten gespeichert", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnSaveAiConfig).setOnClickListener {
            saveAiConfigFromForm()
            Toast.makeText(this, "KI- & 3D-Avatar-Konfiguration gespeichert", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnAddAvatarTile).setOnClickListener {
            saveAiConfigFromForm()
            val cfg = appState.layoutStore.getLayout()
            appState.layoutStore.addWidget(
                DashboardWidget(
                    id = "w-${UUID.randomUUID().toString().take(8)}",
                    type = "ai_avatar",
                    title = appState.aiManager.getConfig().avatarName,
                    subtitle = "3D-Avatar Live-Assistent",
                    accentColor = "#A371F7",
                    colSpan = 2,
                    rowSpan = 1,
                    page = cfg.activePage,
                    shape = "rounded",
                    borderStyle = "glow",
                    icon = "🤖",
                ),
            )
            Toast.makeText(this, "3D-Avatar-Kachel zum Dashboard hinzugefügt", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnSendAiTest).setOnClickListener {
            saveAiConfigFromForm()
            val prompt = etAiTestPrompt.text.toString().trim()
            if (prompt.isEmpty()) return@setOnClickListener
            tvAiLastReply.text = "Sende an lokale KI..."
            appState.bgExecutor.execute {
                val st = appState.aiManager.sendPrompt(prompt)
                runOnUiThread {
                    tvAiLastReply.text = "[${st.status.uppercase(Locale.US)}] ${st.lastAssistantReply}"
                }
            }
        }

        // WLAN Backup listeners
        btnStartBackup.setOnClickListener { onStartBackup() }
        findViewById<MaterialButton>(R.id.btnCancelBackup).setOnClickListener {
            appState.backupManager.cancel()
        }

        // Permissions button
        findViewById<MaterialButton>(R.id.btnGrantInstallPerm).setOnClickListener {
            PermissionHelper.openInstallUnknownAppsSettings(this)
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

        // Responsive & Multi-Page Editor listeners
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

        spEditorPage.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (suppressResponsiveSpinnerCallbacks) return
                if (appState.layoutStore.getLayout().activePage != position) {
                    appState.layoutStore.setActivePage(position)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        findViewById<MaterialButton>(R.id.btnAddPage).setOnClickListener {
            val name = etNewPageName.text.toString().trim()
            val next = appState.layoutStore.addPage(name)
            etNewPageName.setText("")
            appState.layoutStore.setActivePage(next.pages.lastIndex)
        }

        // Multi-Select Batch Toolbar listeners
        cbSelectAllWidgets.setOnClickListener {
            val all = appState.layoutStore.getLayout().widgets.map { it.id }
            if (cbSelectAllWidgets.isChecked) {
                selectedWidgetIds.addAll(all)
            } else {
                selectedWidgetIds.clear()
            }
            renderEditorWidgetList(appState.layoutStore.getLayout())
        }

        findViewById<MaterialButton>(R.id.btnBatchApplyStyle).setOnClickListener {
            if (selectedWidgetIds.isEmpty()) {
                Toast.makeText(this, "Bitte zuerst Kacheln per Checkbox markieren.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val shape = DashboardWidget.VALID_SHAPES.getOrElse(spWidgetShape.selectedItemPosition) { "rounded" }
            val border = DashboardWidget.VALID_BORDERS.getOrElse(spWidgetBorder.selectedItemPosition) { "solid" }
            val color = accentColors.getOrElse(spWidgetColor.selectedItemPosition) { accentColors.first() }.first
            appState.layoutStore.batchStyleWidgets(
                ids = selectedWidgetIds.toSet(),
                shape = shape,
                borderStyle = border,
                accentColor = color,
            )
            Toast.makeText(this, "Form/Stil auf ${selectedWidgetIds.size} Kachel(n) angewendet", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnBatchMovePage).setOnClickListener {
            if (selectedWidgetIds.isEmpty()) {
                Toast.makeText(this, "Bitte zuerst Kacheln per Checkbox markieren.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val targetPage = spEditorPage.selectedItemPosition.coerceAtLeast(0)
            appState.layoutStore.batchStyleWidgets(ids = selectedWidgetIds.toSet(), page = targetPage)
            Toast.makeText(this, "${selectedWidgetIds.size} Kachel(n) auf Seite ${targetPage + 1} verschoben", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnBatchDelete).setOnClickListener {
            if (selectedWidgetIds.isEmpty()) {
                Toast.makeText(this, "Keine Kacheln ausgewählt.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val count = selectedWidgetIds.size
            appState.layoutStore.batchDeleteWidgets(selectedWidgetIds.toSet())
            selectedWidgetIds.clear()
            cbSelectAllWidgets.isChecked = false
            Toast.makeText(this, "$count Kachel(n) gelöscht", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnResetLayout).setOnClickListener {
            editingWidgetId = null
            selectedWidgetIds.clear()
            cbSelectAllWidgets.isChecked = false
            tvWidgetFormTitle.text = "Kachel / Universal-Button konfigurieren"
            appState.layoutStore.resetToDefault()
        }

        findViewById<MaterialButton>(R.id.btnAddWidget).setOnClickListener {
            val w = readWidgetFromForm(newId = true)
            appState.layoutStore.addWidget(w)
            editingWidgetId = null
            tvWidgetFormTitle.text = "Kachel / Universal-Button konfigurieren"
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
            tvWidgetFormTitle.text = "Kachel / Universal-Button konfigurieren"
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
            renderPermissionsStatus()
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

    // ---- Smart Home & AI Helpers --------------------------------------------

    private fun saveIotDeviceFromForm(): SmartHomeDevice {
        val provider = SmartHomeDevice.VALID_PROVIDERS.getOrElse(spIotProvider.selectedItemPosition) { "ewelink_diy" }
        val devType = SmartHomeDevice.VALID_DEVICE_TYPES.getOrElse(spIotType.selectedItemPosition) { "switch" }
        val existing = editingIotId?.let { appState.smartHomeManager.getDevice(it) }
        val draft = SmartHomeDevice(
            id = existing?.id ?: "iot-${UUID.randomUUID().toString().take(8)}",
            name = etIotName.text.toString().trim().ifEmpty { "Smart-Home Gerät" },
            provider = provider,
            deviceType = devType,
            host = etIotHost.text.toString().trim(),
            remoteDeviceId = etIotRemoteId.text.toString().trim(),
            endpointUrl = etIotEndpointUrl.text.toString().trim(),
            powerOn = existing?.powerOn ?: false,
            brightness = existing?.brightness ?: 100,
            targetTemp = existing?.targetTemp ?: 21.0,
            currentTemp = existing?.currentTemp ?: 20.5,
        )
        val saved = appState.smartHomeManager.saveDevice(draft)
        editingIotId = saved.id
        return saved
    }

    private fun addIotWidgetToDashboard(dev: SmartHomeDevice) {
        val cfg = appState.layoutStore.getLayout()
        val icon = when (dev.deviceType) {
            "dimmer" -> "💡"
            "thermostat" -> "🌡️"
            "routine" -> "🗣️"
            "sensor" -> "📟"
            else -> "🔌"
        }
        appState.layoutStore.addWidget(
            DashboardWidget(
                id = "w-${UUID.randomUUID().toString().take(8)}",
                type = "iot_device",
                title = dev.name,
                subtitle = "${dev.provider} · ${dev.deviceType}",
                accentColor = "#3FB950",
                colSpan = 1,
                rowSpan = 1,
                page = cfg.activePage,
                shape = "rounded",
                borderStyle = "glass",
                icon = icon,
                targetId = dev.id,
            ),
        )
        Toast.makeText(this, "Kachel '${dev.name}' zum Launcher hinzugefügt", Toast.LENGTH_SHORT).show()
    }

    private fun renderIotDevices(list: List<SmartHomeDevice>) {
        widgetIotAdapter.clear()
        widgetIotAdapter.add("(kein IoT-Gerät)")
        list.forEach { widgetIotAdapter.add("${it.name} [${it.provider}]") }
        widgetIotAdapter.notifyDataSetChanged()

        llIotDeviceList.removeAllViews()
        val density = resources.displayMetrics.density
        val pad = (8 * density).toInt()

        if (list.isEmpty()) {
            llIotDeviceList.addView(
                TextView(this).apply {
                    text = "Noch keine Smart-Home Geräte — nutze '🔍 LAN-Scan' oder füge unten Tuya / eWeLink / Alexa Geräte hinzu."
                    setTextColor(getColor(R.color.text_muted))
                    textSize = 11f
                },
            )
            return
        }

        list.forEach { dev ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(getColor(R.color.surface_dark))
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (5 * density).toInt() }
            }

            val tv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                val stateStr = if (dev.powerOn) "🟢 AN" else "⚪ AUS"
                text = "$stateStr · ${dev.name}\n[${dev.provider} / ${dev.deviceType}] ${dev.lastStatusText}"
                setTextColor(getColor(R.color.text_primary))
                textSize = 11.5f
            }
            row.addView(tv)

            fun iotBtn(txt: String, colorRes: Int, onClick: () -> Unit) =
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = txt
                    textSize = 10.5f
                    minWidth = 0
                    minimumWidth = 0
                    insetTop = 0
                    insetBottom = 0
                    setPadding((7 * density).toInt(), (3 * density).toInt(), (7 * density).toInt(), (3 * density).toInt())
                    setTextColor(getColor(colorRes))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (32 * density).toInt(),
                    ).apply { marginStart = (4 * density).toInt() }
                    setOnClickListener { onClick() }
                }

            val actName = if (dev.deviceType == "routine") "trigger" else "toggle"
            row.addView(iotBtn(if (dev.deviceType == "routine") "▶" else "⏻", R.color.status_ok) {
                appState.bgExecutor.execute {
                    runCatching { appState.smartHomeManager.executeAction(dev.id, actName) }
                        .onFailure { appState.logStore.log("IoT Fehler: ${it.message}", "ERROR", "IOT") }
                }
            })
            row.addView(iotBtn("+Kachel", R.color.accent_blue) { addIotWidgetToDashboard(dev) })
            row.addView(iotBtn("✎", R.color.text_primary) {
                editingIotId = dev.id
                etIotName.setText(dev.name)
                spIotProvider.setSelection(SmartHomeDevice.VALID_PROVIDERS.indexOf(dev.provider).coerceAtLeast(0))
                spIotType.setSelection(SmartHomeDevice.VALID_DEVICE_TYPES.indexOf(dev.deviceType).coerceAtLeast(0))
                etIotHost.setText(dev.host)
                etIotRemoteId.setText(dev.remoteDeviceId)
                etIotEndpointUrl.setText(dev.endpointUrl)
            })
            row.addView(iotBtn("✕", R.color.status_err) {
                if (editingIotId == dev.id) editingIotId = null
                appState.smartHomeManager.deleteDevice(dev.id)
            })
            llIotDeviceList.addView(row)
        }
    }

    private fun saveAiConfigFromForm() {
        val cur = appState.aiManager.getConfig()
        val provider = AiConfig.VALID_PROVIDERS.getOrElse(spAiProvider.selectedItemPosition) { "ollama" }
        val style = AiConfig.VALID_AVATAR_STYLES.getOrElse(spAvatarStyle.selectedItemPosition) { "holo_core" }
        appState.aiManager.saveConfig(
            cur.copy(
                provider = provider,
                avatarStyle = style,
                baseUrl = etAiBaseUrl.text.toString().trim().ifEmpty { "http://127.0.0.1:11434" },
                model = etAiModel.text.toString().trim().ifEmpty { "llama3.2" },
                apiKey = etAiApiKey.text.toString().trim(),
                ttsEnabled = cbAiTts.isChecked,
            ),
        )
        appState.layoutStore.setVisualEffects(floatingAvatarOpen = cbFloatingAvatar.isChecked)
    }

    private fun renderPermissionsStatus() {
        val perms = PermissionHelper.inspectPermissions(this)
        llPermissionsList.removeAllViews()
        val density = resources.displayMetrics.density
        perms.forEach { item ->
            val tv = TextView(this).apply {
                val icon = if (item.granted) "✓" else "⚠"
                text = "$icon ${item.label}: ${item.detail}"
                setTextColor(getColor(if (item.granted) R.color.status_ok else R.color.status_warn))
                textSize = 12f
                setPadding(0, (3 * density).toInt(), 0, (3 * density).toInt())
            }
            llPermissionsList.addView(tv)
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

            var safExportNote = ""
            if (result.success && result.filePath.isNotBlank()) {
                val treeUri = selectedBackupTreeUri
                if (treeUri != null) {
                    val exported = exportFileToSafTree(File(result.filePath), treeUri)
                    if (exported != null) {
                        safExportNote = " · SAF-Export ✓"
                        appState.logStore.log("Backup per SAF in gewählten Ordner exportiert: $exported", "INFO", "BACKUP")
                    }
                }
            }

            runOnUiThread {
                btnStartBackup.isEnabled = true
                pbBackup.progress = if (result.success) 100 else 0
                tvBackupStatus.text = if (result.success) {
                    "Fertig (100%): ${result.fileName} (${formatBytes(result.sizeBytes)})$safExportNote"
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

    // ---- Editor & Multi-Select Helpers --------------------------------------

    private fun renderEditorWidgetList(cfg: DashboardLayoutConfig) {
        val profile = currentResponsiveProfile(cfg)
        tvLayoutRev.text = "Rev ${cfg.revision} · ${cfg.widgets.size} Kacheln"
        tvResponsiveStatus.text = "${profile.summaryLabel()} · Seite ${cfg.activePage + 1}/${cfg.pages.size}"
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
        editorPageAdapter.clear()
        cfg.pages.forEachIndexed { i, pName -> editorPageAdapter.add("${i + 1}. $pName") }
        editorPageAdapter.notifyDataSetChanged()
        spEditorPage.setSelection(cfg.activePage.coerceIn(0, (cfg.pages.size - 1).coerceAtLeast(0)))
        suppressResponsiveSpinnerCallbacks = false

        // Clean stale selection IDs
        val validIds = cfg.widgets.map { it.id }.toSet()
        selectedWidgetIds.retainAll(validIds)

        llWidgetList.removeAllViews()
        val density = resources.displayMetrics.density
        val pad = ((profile.cardPaddingDp * 0.55f).toInt().coerceAtLeast(6) * density).toInt()
        val gap = ((profile.gridGapDp * 0.45f).toInt().coerceAtLeast(4) * density).toInt()

        cfg.widgets.forEach { widget ->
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

            // Multi-select checkbox
            val cb = CheckBox(this).apply {
                isChecked = widget.id in selectedWidgetIds
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedWidgetIds.add(widget.id) else selectedWidgetIds.remove(widget.id)
                }
            }
            row.addView(cb)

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
                text = "${widget.resolvedIcon()} ${widget.title}$statusTag\n[${widget.type} · ${widget.shape} · S${widget.page + 1}] $sizeTag"
                setTextColor(getColor(if (widget.enabled) R.color.text_primary else R.color.text_muted))
                textSize = 11.5f
            }
            row.addView(label)

            fun smallBtn(symbol: String, tint: Int, onClick: () -> Unit): MaterialButton =
                MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = symbol
                    textSize = 11.5f
                    minWidth = 0
                    minimumWidth = 0
                    insetTop = 0
                    insetBottom = 0
                    setPadding((7 * density).toInt(), (3 * density).toInt(), (7 * density).toInt(), (3 * density).toInt())
                    setTextColor(tint)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        (32 * density).toInt(),
                    ).apply { marginStart = (3 * density).toInt() }
                    setOnClickListener { onClick() }
                }

            row.addView(smallBtn("▲", getColor(R.color.text_primary)) { appState.layoutStore.moveWidget(widget.id, -1) })
            row.addView(smallBtn("▼", getColor(R.color.text_primary)) { appState.layoutStore.moveWidget(widget.id, +1) })
            row.addView(smallBtn("✎", getColor(R.color.accent_blue)) { loadWidgetIntoForm(widget) })
            row.addView(smallBtn("✕", getColor(R.color.status_err)) {
                if (editingWidgetId == widget.id) editingWidgetId = null
                selectedWidgetIds.remove(widget.id)
                appState.layoutStore.removeWidget(widget.id)
            })

            llWidgetList.addView(row)
        }
    }

    private fun loadWidgetIntoForm(widget: DashboardWidget) {
        editingWidgetId = widget.id
        tvWidgetFormTitle.text = "Bearbeite: ${widget.title} (${widget.id})"
        spWidgetType.setSelection(DashboardWidget.VALID_TYPES.indexOf(widget.type).coerceAtLeast(0))
        spWidgetSpan.setSelection((widget.colSpan - 1).coerceIn(0, 3))
        spWidgetShape.setSelection(DashboardWidget.VALID_SHAPES.indexOf(widget.shape).coerceAtLeast(0))
        spWidgetBorder.setSelection(DashboardWidget.VALID_BORDERS.indexOf(widget.borderStyle).coerceAtLeast(0))
        etWidgetIcon.setText(widget.icon)
        seekWidgetOpacity.progress = (widget.opacity * 100).toInt().coerceIn(35, 100)
        etWidgetTitle.setText(widget.title)
        etWidgetSubtitle.setText(widget.subtitle)
        val colorIdx = accentColors.indexOfFirst { it.first.equals(widget.accentColor, ignoreCase = true) }.coerceAtLeast(0)
        spWidgetColor.setSelection(colorIdx)
        cbWidgetEnabled.isChecked = widget.enabled
        etWidgetUrl.setText(widget.url)

        spWidgetActionType.setSelection(
            DashboardWidget.VALID_UNIVERSAL_ACTIONS.indexOf(widget.actionType).coerceAtLeast(0),
        )
        val scripts = appState.scriptManager.listScripts()
        val scriptIdx = scripts.indexOfFirst { it.id == widget.scriptId }
        spWidgetScript.setSelection(if (scriptIdx >= 0) scriptIdx + 1 else 0)

        val iots = appState.smartHomeManager.listDevices()
        val iotIdx = iots.indexOfFirst { it.id == widget.targetId }
        spWidgetIotTarget.setSelection(if (iotIdx >= 0) iotIdx + 1 else 0)
        etWidgetActionPayload.setText(widget.actionPayload)
    }

    private fun readWidgetFromForm(newId: Boolean): DashboardWidget {
        val type = DashboardWidget.VALID_TYPES.getOrElse(spWidgetType.selectedItemPosition) { "note" }
        val span = (spWidgetSpan.selectedItemPosition + 1).coerceIn(1, 4)
        val shape = DashboardWidget.VALID_SHAPES.getOrElse(spWidgetShape.selectedItemPosition) { "rounded" }
        val border = DashboardWidget.VALID_BORDERS.getOrElse(spWidgetBorder.selectedItemPosition) { "solid" }
        val opacity = (seekWidgetOpacity.progress.coerceIn(35, 100)) / 100.0
        val color = accentColors.getOrElse(spWidgetColor.selectedItemPosition) { accentColors.first() }.first
        val actionType = DashboardWidget.VALID_UNIVERSAL_ACTIONS.getOrElse(spWidgetActionType.selectedItemPosition) { "script" }

        val scripts = appState.scriptManager.listScripts()
        val scriptPos = spWidgetScript.selectedItemPosition - 1
        val linkedScriptId = if (scriptPos in scripts.indices) scripts[scriptPos].id else ""

        val iots = appState.smartHomeManager.listDevices()
        val iotPos = spWidgetIotTarget.selectedItemPosition - 1
        val linkedIotId = if (iotPos in iots.indices) iots[iotPos].id else ""

        val existing = editingWidgetId?.let { id -> appState.layoutStore.getLayout().widgets.firstOrNull { it.id == id } }
        val activePage = spEditorPage.selectedItemPosition.coerceAtLeast(0)

        return DashboardWidget(
            id = if (newId) "w-${UUID.randomUUID().toString().take(8)}" else (editingWidgetId ?: ""),
            type = type,
            title = etWidgetTitle.text.toString().trim().ifEmpty { type.uppercase(Locale.US) },
            subtitle = etWidgetSubtitle.text.toString().trim(),
            accentColor = color,
            colSpan = span,
            rowSpan = if (newId) 1 else (existing?.rowSpan ?: 1),
            url = etWidgetUrl.text.toString().trim(),
            scriptId = linkedScriptId,
            enabled = cbWidgetEnabled.isChecked,
            page = if (newId) activePage else (existing?.page ?: activePage),
            shape = shape,
            borderStyle = border,
            opacity = opacity,
            icon = etWidgetIcon.text.toString().trim(),
            targetId = linkedIotId,
            actionType = actionType,
            actionPayload = etWidgetActionPayload.text.toString().trim(),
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
            latestApkSha256Url = res.apkSha256Url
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
        val shaUrl = latestApkSha256Url
        if (!apkUrl.isNullOrBlank()) {
            appState.bgExecutor.execute {
                try {
                    appState.updater.downloadAndPromptInstall(this, apkUrl, shaUrl)
                } catch (e: Exception) {
                    val errMsg = "APK-Update fehlgeschlagen: ${e.message}"
                    appState.logStore.log(errMsg, "ERROR", "UPDATER")
                    runOnUiThread { toast(errMsg) }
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
        etMediaStreamUrl.setText(prefs.getString("media_stream_url", ""))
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
            .putString("media_stream_url", etMediaStreamUrl.text.toString().trim())
            .putBoolean("keep_alive", cbKeepAlive.isChecked)
            .putInt("keep_alive_sec", etKeepAliveSec.text.toString().toIntOrNull() ?: 480)
            .putBoolean("auto_update", cbAutoUpdate.isChecked)
            .putBoolean("show_gui_help", showContextHelp)
            .putBoolean("landscape_rail_visible", landscapeRailVisible)
            .apply()
    }

    // ---- v1.7.0: Dual-Launcher, Software-Home-Bar, App-Drawer, Presets, File-Picker & Context Tips ----

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            appState.logStore.log("System-Home-Taste erkannt -> öffne Dual-Launcher-Wechsler.", "INFO", "LAUNCHER")
            showLauncherChooserDialog()
        }
    }

    private fun setupV17DualLauncherAndExtras() {
        // Software Navigation Bar (Zurück · ● Home · ■ App-Drawer)
        findViewById<MaterialButton>(R.id.btnSoftBack).setOnClickListener {
            if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                drawerLayout.closeDrawer(GravityCompat.START)
            } else if (activeTabIndex != HelpGuideCatalog.VIEW_SOFTWARE) {
                selectView(HelpGuideCatalog.VIEW_SOFTWARE)
            } else {
                showLauncherChooserDialog()
            }
        }
        findViewById<MaterialButton>(R.id.btnSoftHome).setOnClickListener {
            showLauncherChooserDialog()
        }
        findViewById<MaterialButton>(R.id.btnSoftRecents).setOnClickListener {
            selectView(HelpGuideCatalog.VIEW_APP_DRAWER)
        }

        // Dual-Launcher Controls in tabSoftware
        val spDefaultLauncher = findViewById<Spinner>(R.id.spDefaultLauncher)
        val spLauncherTimeout = findViewById<Spinner>(R.id.spLauncherTimeout)
        val cbSystemHomeHook = findViewById<CheckBox>(R.id.cbSystemHomeHook)

        val defaultLabels = listOf(
            "Standard: Immer fragen",
            "Standard: Nest Hub Custom OS",
            "Standard: Nest Hub Original",
        )
        val defaultValues = listOf(
            DualLauncherState.DEFAULT_ASK,
            DualLauncherState.DEFAULT_CUSTOM_OS,
            DualLauncherState.DEFAULT_ORIGINAL,
        )
        spDefaultLauncher.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, defaultLabels)

        val timeoutLabels = listOf("Direkt (0s)", "Timeout: 3s", "Timeout: 5s", "Timeout: 10s")
        val timeoutValues = listOf(0, 3, 5, 10)
        spLauncherTimeout.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, timeoutLabels)

        val curState = appState.dualLauncherManager.getState()
        spDefaultLauncher.setSelection(defaultValues.indexOf(curState.defaultLauncher).coerceAtLeast(0))
        spLauncherTimeout.setSelection(timeoutValues.indexOf(curState.chooserTimeoutSeconds).let { if (it < 0) 2 else it })
        cbSystemHomeHook.isChecked = curState.systemHomeHookEnabled
        syncDualLauncherUi(curState)

        spDefaultLauncher.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val chosen = defaultValues.getOrElse(position) { DualLauncherState.DEFAULT_ASK }
                if (appState.dualLauncherManager.getState().defaultLauncher != chosen) {
                    appState.dualLauncherManager.updateSettings(defaultLauncher = chosen)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        spLauncherTimeout.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val sec = timeoutValues.getOrElse(position) { 5 }
                if (appState.dualLauncherManager.getState().chooserTimeoutSeconds != sec) {
                    appState.dualLauncherManager.updateSettings(chooserTimeoutSeconds = sec)
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        cbSystemHomeHook.setOnCheckedChangeListener { _, isChecked ->
            appState.dualLauncherManager.applySystemHomeAliasState(this, isChecked)
        }

        findViewById<MaterialButton>(R.id.btnOpenLauncherChooser).setOnClickListener {
            showLauncherChooserDialog()
        }
        findViewById<MaterialButton>(R.id.btnSwitchToOriginal).setOnClickListener {
            executeDualLauncherSwitch(DualLauncherState.MODE_ORIGINAL, "Schnell-Button Original", launchExternalHome = false)
        }
        findViewById<MaterialButton>(R.id.btnSwitchToCustomOs).setOnClickListener {
            executeDualLauncherSwitch(DualLauncherState.MODE_CUSTOM_OS, "Schnell-Button Custom OS", launchExternalHome = false)
        }

        // Native File Pickers (SAF OpenDocumentTree & OpenDocument)
        findViewById<MaterialButton>(R.id.btnPickBackupDir).setOnClickListener {
            runCatching { pickBackupDirLauncher.launch(null) }
                .onFailure { toast("Dateiauswahl nicht verfügbar: ${it.message}") }
        }
        findViewById<MaterialButton>(R.id.btnPickImageFile).setOnClickListener {
            runCatching { pickBackupImageLauncher.launch(arrayOf("*/*")) }
                .onFailure { toast("Dateiauswahl nicht verfügbar: ${it.message}") }
        }
        findViewById<MaterialButton>(R.id.btnPickMediaFile).setOnClickListener {
            runCatching { pickMediaFileLauncher.launch(arrayOf("audio/*", "video/*", "image/*", "*/*")) }
                .onFailure { toast("Dateiauswahl nicht verfügbar: ${it.message}") }
        }

        // Preset-Editor in tabEditor
        val spPresetScheme = findViewById<Spinner>(R.id.spPresetScheme)
        val schemes = listOf("dark_blue", "emerald", "purple_ai", "amber_warm")
        spPresetScheme.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, schemes)
        refreshPresetSpinner()

        findViewById<MaterialButton>(R.id.btnSavePreset).setOnClickListener {
            val etPresetName = findViewById<EditText>(R.id.etPresetName)
            val name = etPresetName.text.toString().trim()
            if (name.isEmpty()) {
                toast("Bitte einen Preset-Namen eingeben.")
                return@setOnClickListener
            }
            val scheme = schemes.getOrElse(spPresetScheme.selectedItemPosition) { "dark_blue" }
            val saved = appState.presetManager.saveCurrentAsPreset(name = name, colorScheme = scheme)
            etPresetName.setText("")
            refreshPresetSpinner(selectId = saved.id)
            toast("Preset '${saved.name}' gespeichert.")
        }
        findViewById<MaterialButton>(R.id.btnLoadPreset).setOnClickListener {
            val presets = appState.presetManager.listPresets()
            val idx = findViewById<Spinner>(R.id.spPresetList).selectedItemPosition
            val chosen = presets.getOrNull(idx) ?: return@setOnClickListener
            appState.presetManager.loadPreset(chosen.id)
            previewLoaded = false
            toast("Preset '${chosen.name}' geladen & live synchronisiert.")
        }
        findViewById<MaterialButton>(R.id.btnRenamePreset).setOnClickListener {
            val presets = appState.presetManager.listPresets()
            val idx = findViewById<Spinner>(R.id.spPresetList).selectedItemPosition
            val chosen = presets.getOrNull(idx) ?: return@setOnClickListener
            promptRenamePreset(chosen)
        }
        findViewById<MaterialButton>(R.id.btnDeletePreset).setOnClickListener {
            val presets = appState.presetManager.listPresets()
            val idx = findViewById<Spinner>(R.id.spPresetList).selectedItemPosition
            val chosen = presets.getOrNull(idx) ?: return@setOnClickListener
            if (appState.presetManager.deletePreset(chosen.id)) {
                refreshPresetSpinner()
                toast("Preset '${chosen.name}' gelöscht.")
            }
        }

        // Smart-Home (Tuya & eWeLink) Direct Tile-Editor Integration
        refreshEditorIotSpinner()
        findViewById<MaterialButton>(R.id.btnEditorIotScan).setOnClickListener {
            toast("Suche lokale Tuya/eWeLink/SSDP Smart-Home-Geräte...")
            appState.bgExecutor.execute {
                val found = appState.smartHomeManager.discoverLanDevices()
                runOnUiThread {
                    refreshEditorIotSpinner()
                    toast("IoT-Suche abgeschlossen: ${found.size} Gerät(e) erkannt.")
                }
            }
        }
        findViewById<MaterialButton>(R.id.btnEditorAddIotSwitch).setOnClickListener {
            addQuickIotTileFromEditor("switch")
        }
        findViewById<MaterialButton>(R.id.btnEditorAddIotDimmer).setOnClickListener {
            addQuickIotTileFromEditor("dimmer")
        }
        findViewById<MaterialButton>(R.id.btnEditorAddIotThermo).setOnClickListener {
            addQuickIotTileFromEditor("thermostat")
        }

        // App-Drawer Controls (VIEW_APP_DRAWER)
        val etAppSearch = findViewById<EditText>(R.id.etAppDrawerSearch)
        etAppSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                renderAppDrawerGrid()
            }
        })
        findViewById<CheckBox>(R.id.cbAppDrawerSystem).setOnCheckedChangeListener { _, _ ->
            renderAppDrawerGrid()
        }
        findViewById<MaterialButton>(R.id.btnAppDrawerRefresh).setOnClickListener {
            renderAppDrawerGrid()
            toast("App-Liste aktualisiert.")
        }

        // Contextual Info-Icon Buttons (ⓘ) -> Offline Manual Tooltips & Copyable Code Snippets
        findViewById<MaterialButton>(R.id.btnInfoDualLauncher).setOnClickListener {
            showContextualHelpTip("dual_launcher")
        }
        findViewById<MaterialButton>(R.id.btnInfoPresets).setOnClickListener {
            showContextualHelpTip("preset_editor")
        }
        findViewById<MaterialButton>(R.id.btnInfoEditorIot).setOnClickListener {
            showContextualHelpTip("smarthome_tile")
        }
        findViewById<MaterialButton>(R.id.btnInfoFilePicker).setOnClickListener {
            showContextualHelpTip("file_picker")
        }
        findViewById<MaterialButton>(R.id.btnInfoAppDrawer).setOnClickListener {
            showContextualHelpTip("app_drawer")
        }
    }

    private fun syncDualLauncherUi(state: DualLauncherState) {
        val tv = findViewById<TextView>(R.id.tvDualLauncherStatus)
        if (state.activeMode == DualLauncherState.MODE_ORIGINAL) {
            tv.text = "Original · #${state.switchCount}"
            tv.setTextColor(getColor(R.color.accent_yellow))
        } else {
            tv.text = "Custom OS · #${state.switchCount}"
            tv.setTextColor(getColor(R.color.accent_green))
        }
    }

    private fun executeDualLauncherSwitch(mode: String, reason: String, launchExternalHome: Boolean) {
        appState.bgExecutor.execute {
            val next = appState.dualLauncherManager.switchMode(mode, reason)
            runOnUiThread {
                syncDualLauncherUi(next)
                toast(
                    if (mode == DualLauncherState.MODE_ORIGINAL) {
                        "Gewechselt zu: Nest Hub Original"
                    } else {
                        "Gewechselt zu: Nest Hub Custom OS"
                    },
                )
                if (launchExternalHome && mode == DualLauncherState.MODE_ORIGINAL) {
                    appState.dualLauncherManager.openExternalHomeLauncher(this)
                }
            }
        }
    }

    private fun showLauncherChooserDialog() {
        val state = appState.dualLauncherManager.getState()
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var countdownRunnable: Runnable? = null

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.panel_dark))
            setPadding(pad, pad, pad, pad)
        }

        val tvTitle = TextView(this).apply {
            text = "● Launcher-Auswahl (Dual-Launcher)"
            setTextColor(getColor(R.color.accent_blue))
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val tvSub = TextView(this).apply {
            text = "Aktiver Modus: ${if (state.activeMode == DualLauncherState.MODE_ORIGINAL) "Nest Hub Original" else "Nest Hub Custom OS"}\nNahtloser Wechsel ohne App-Neustart:"
            setTextColor(getColor(R.color.text_muted))
            textSize = 12f
            setPadding(0, (6 * density).toInt(), 0, (10 * density).toInt())
        }
        val tvCountdown = TextView(this).apply {
            setTextColor(getColor(R.color.accent_yellow))
            textSize = 12f
            setPadding(0, 0, 0, (8 * density).toInt())
            visibility = View.GONE
        }

        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setView(root)
            .create()

        val btnCustomOs = MaterialButton(this).apply {
            text = "🚀 Nest Hub Custom OS (DashHub & Widgets)"
            setOnClickListener {
                countdownRunnable?.let { handler.removeCallbacks(it) }
                dialog.dismiss()
                executeDualLauncherSwitch(DualLauncherState.MODE_CUSTOM_OS, "Home-Dialog", launchExternalHome = false)
            }
        }
        val btnOriginal = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "🏠 Nest Hub Original (Google Oberfläche)"
            setOnClickListener {
                countdownRunnable?.let { handler.removeCallbacks(it) }
                dialog.dismiss()
                executeDualLauncherSwitch(DualLauncherState.MODE_ORIGINAL, "Home-Dialog", launchExternalHome = false)
            }
        }
        val btnStockAndroid = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "📱 Android System-Home-Launcher öffnen"
            textSize = 11f
            setOnClickListener {
                countdownRunnable?.let { handler.removeCallbacks(it) }
                dialog.dismiss()
                executeDualLauncherSwitch(DualLauncherState.MODE_ORIGINAL, "Home-Dialog + Android", launchExternalHome = true)
            }
        }
        val btnCancel = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Abbrechen"
            setTextColor(getColor(R.color.text_muted))
            setOnClickListener {
                countdownRunnable?.let { handler.removeCallbacks(it) }
                dialog.dismiss()
            }
        }

        root.addView(tvTitle)
        root.addView(tvSub)
        root.addView(tvCountdown)
        root.addView(btnCustomOs)
        root.addView(btnOriginal)
        root.addView(btnStockAndroid)
        root.addView(btnCancel)

        // Optional Auto-Select Countdown when a Default Launcher + Timeout > 0 is configured
        if (state.defaultLauncher != DualLauncherState.DEFAULT_ASK && state.chooserTimeoutSeconds > 0) {
            var remaining = state.chooserTimeoutSeconds
            val targetLabel = if (state.defaultLauncher == DualLauncherState.DEFAULT_ORIGINAL) "Nest Hub Original" else "Nest Hub Custom OS"
            tvCountdown.visibility = View.VISIBLE
            countdownRunnable = object : Runnable {
                override fun run() {
                    if (!dialog.isShowing) return
                    if (remaining <= 0) {
                        dialog.dismiss()
                        executeDualLauncherSwitch(state.defaultLauncher, "Standard-Timeout", launchExternalHome = false)
                    } else {
                        tvCountdown.text = "Automatische Wahl '$targetLabel' in ${remaining}s (antippen zum Ändern)..."
                        remaining--
                        handler.postDelayed(this, 1000L)
                    }
                }
            }
            dialog.setOnDismissListener { countdownRunnable?.let { handler.removeCallbacks(it) } }
            handler.post(countdownRunnable!!)
        }

        dialog.show()
    }

    private fun refreshPresetSpinner(selectId: String? = null) {
        val sp = findViewById<Spinner>(R.id.spPresetList)
        val presets = appState.presetManager.listPresets()
        val labels = presets.map { "${it.name} (${it.layout.widgets.size} Kacheln · ${it.colorScheme})" }
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        if (selectId != null) {
            val idx = presets.indexOfFirst { it.id == selectId }
            if (idx >= 0) sp.setSelection(idx)
        }
    }

    private fun promptRenamePreset(preset: DashboardLayoutPreset) {
        val input = EditText(this).apply {
            setText(preset.name)
            setTextColor(getColor(R.color.text_primary))
            setBackgroundColor(getColor(R.color.surface_dark))
            setPadding(24, 16, 24, 16)
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Preset umbenennen")
            .setView(input)
            .setPositiveButton("Speichern") { _, _ ->
                val nextName = input.text.toString().trim()
                if (nextName.isNotEmpty()) {
                    appState.presetManager.renamePreset(preset.id, nextName)
                    refreshPresetSpinner(selectId = preset.id)
                    toast("Preset umbenannt in '$nextName'.")
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun refreshEditorIotSpinner() {
        val sp = findViewById<Spinner>(R.id.spEditorIotDevices)
        val devices = appState.smartHomeManager.listDevices()
        val labels = if (devices.isEmpty()) {
            listOf("Noch keine Tuya/eWeLink-Geräte (🔍 Suchen oder Tab Smart Home)")
        } else {
            devices.map { "${it.name} [${it.provider} · ${it.deviceType}]" }
        }
        sp.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
    }

    private fun addQuickIotTileFromEditor(preferredType: String) {
        val devices = appState.smartHomeManager.listDevices()
        val sp = findViewById<Spinner>(R.id.spEditorIotDevices)
        val selected = devices.getOrNull(sp.selectedItemPosition)
        val targetDevice = selected ?: appState.smartHomeManager.saveDevice(
            SmartHomeDevice(
                id = "iot-${UUID.randomUUID().toString().take(8)}",
                name = when (preferredType) {
                    "dimmer" -> "eWeLink / Tuya Dimmer"
                    "thermostat" -> "Tuya Thermostat"
                    else -> "eWeLink / Tuya Schalter"
                },
                provider = if (preferredType == "thermostat") "tuya_cloud" else "ewelink_diy",
                deviceType = preferredType,
                host = "192.168.178.40:8081",
            ),
        )
        val icon = when (preferredType) {
            "dimmer" -> "💡"
            "thermostat" -> "🌡️"
            else -> "🔌"
        }
        val activePage = appState.layoutStore.getLayout().activePage
        appState.layoutStore.addWidget(
            DashboardWidget(
                id = "w-${UUID.randomUUID().toString().take(8)}",
                type = "iot_device",
                title = targetDevice.name,
                subtitle = "${targetDevice.provider} · ${preferredType}",
                accentColor = "#3FB950",
                colSpan = 1,
                rowSpan = 1,
                page = activePage,
                shape = "rounded",
                borderStyle = "glass",
                icon = icon,
                targetId = targetDevice.id,
            ),
        )
        refreshEditorIotSpinner()
        toast("Smart-Home Kachel '${targetDevice.name}' hinzugefügt!")
    }

    private fun renderAppDrawerGrid() {
        val grid = findViewById<android.widget.GridLayout>(R.id.glAppDrawerGrid)
        val countTv = findViewById<TextView>(R.id.tvAppDrawerCount)
        val query = findViewById<EditText>(R.id.etAppDrawerSearch).text.toString()
        val includeSys = findViewById<CheckBox>(R.id.cbAppDrawerSystem).isChecked

        val profile = currentResponsiveProfile(appState.layoutStore.getLayout())
        val cols = if (profile.orientation == "landscape") 4 else 3
        grid.columnCount = cols
        grid.removeAllViews()

        val apps = appState.appDrawerManager.queryInstalledApps(query = query, includeSystemApps = includeSys, loadIcons = true)
        countTv.text = "${apps.size} Apps"

        val density = resources.displayMetrics.density
        val pad = (8 * density).toInt()
        val iconPx = (40 * density).toInt()

        if (apps.isEmpty()) {
            grid.addView(
                TextView(this).apply {
                    text = "Keine installierten Apps für '$query' gefunden."
                    setTextColor(getColor(R.color.text_muted))
                    textSize = 12f
                    setPadding(pad, pad, pad, pad)
                },
            )
            return
        }

        apps.forEach { item ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(getColor(R.color.surface_dark))
                setPadding(pad, pad, pad, pad)
                layoutParams = android.widget.GridLayout.LayoutParams().apply {
                    width = 0
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                    columnSpec = android.widget.GridLayout.spec(android.widget.GridLayout.UNDEFINED, 1f)
                    setMargins((4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt())
                }
                setOnClickListener {
                    if (!appState.appDrawerManager.launchApp(item.packageName)) {
                        toast("Konnte ${item.label} nicht starten.")
                    }
                }
            }

            val iv = android.widget.ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
                if (item.icon != null) {
                    setImageDrawable(item.icon)
                } else {
                    setImageResource(R.mipmap.ic_launcher)
                }
            }
            val tvName = TextView(this).apply {
                text = item.label
                setTextColor(getColor(R.color.text_primary))
                textSize = 11f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(0, (4 * density).toInt(), 0, 0)
            }
            val btnPin = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "📌 Pin"
                textSize = 9.5f
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                insetTop = 0
                insetBottom = 0
                setPadding((6 * density).toInt(), (2 * density).toInt(), (6 * density).toInt(), (2 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    (26 * density).toInt(),
                ).apply { topMargin = (4 * density).toInt() }
                setOnClickListener {
                    val activePage = appState.layoutStore.getLayout().activePage
                    appState.layoutStore.addWidget(
                        DashboardWidget(
                            id = "w-app-${UUID.randomUUID().toString().take(8)}",
                            type = "app_shortcut",
                            title = item.label,
                            subtitle = "App öffnen",
                            accentColor = "#58A6FF",
                            colSpan = 1,
                            rowSpan = 1,
                            page = activePage,
                            shape = "circle_icon",
                            borderStyle = "glass",
                            icon = "📲",
                            targetId = item.packageName,
                        ),
                    )
                    toast("📌 '${item.label}' auf Launcher-Seite ${activePage + 1} angepinnt!")
                }
            }
            tile.addView(iv)
            tile.addView(tvName)
            tile.addView(btnPin)
            grid.addView(tile)
        }
    }

    private fun setupV18SchedulesAndRestore() {
        // Snapshot Restore (.zip) via Native File Picker
        findViewById<MaterialButton>(R.id.btnRestoreSnapshotZip).setOnClickListener {
            runCatching { pickRestoreZipLauncher.launch(arrayOf("application/zip", "*/*")) }
                .onFailure { toast("Dateiauswahl nicht verfügbar: ${it.message}") }
        }
        findViewById<MaterialButton>(R.id.btnInfoSnapshotRestore).setOnClickListener {
            showContextualHelpTip("snapshot_restore")
        }
        findViewById<MaterialButton>(R.id.btnInfoSchedules).setOnClickListener {
            showContextualHelpTip("schedules")
        }

        // Automation Schedules (Scheduler)
        val spDays = findViewById<Spinner>(R.id.spSchedDays)
        val dayLabels = listOf("Täglich", "Mo–Fr", "Sa–So")
        val dayValues = listOf("1,2,3,4,5,6,7", "1,2,3,4,5", "6,7")
        spDays.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, dayLabels)

        val spAction = findViewById<Spinner>(R.id.spSchedAction)
        val actionLabels = listOf(
            "Preset laden",
            "Dual-Launcher wechseln",
            "Skript / Makro starten",
            "Smart-Home Aktion",
            "Webradio / Media starten",
            "Media stoppen",
            "Lokale KI fragen",
            "OS-Snapshot erstellen",
        )
        val actionValues = AutomationSchedule.VALID_ACTIONS
        spAction.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, actionLabels)

        findViewById<MaterialButton>(R.id.btnSaveSchedule).setOnClickListener {
            val etName = findViewById<EditText>(R.id.etSchedName)
            val etTime = findViewById<EditText>(R.id.etSchedTime)
            val etTarget = findViewById<EditText>(R.id.etSchedTarget)
            val name = etName.text.toString().trim().ifEmpty { "Zeitplan ${etTime.text}" }
            val time = AutomationSchedule.normalizeTime(etTime.text.toString())
            val days = AutomationSchedule.parseDays(dayValues.getOrElse(spDays.selectedItemPosition) { "1,2,3,4,5,6,7" })
            val action = actionValues.getOrElse(spAction.selectedItemPosition) { "switch_preset" }
            val target = etTarget.text.toString().trim()
            val saved = appState.scheduleManager.saveSchedule(
                AutomationSchedule(
                    id = "",
                    name = name,
                    timeHHmm = time,
                    daysOfWeek = days,
                    actionType = action,
                    actionTarget = target,
                    enabled = true,
                ),
            )
            etName.setText("")
            etTarget.setText("")
            toast("Zeitplan '${saved.name}' (${saved.timeHHmm}) gespeichert.")
        }

        appState.scheduleManager.addListener(schedulesListener)
        renderSchedulesList(appState.scheduleManager.listSchedules())
    }

    private fun renderSchedulesList(items: List<AutomationSchedule>) {
        val list = findViewById<LinearLayout>(R.id.llSchedulesList)
        list.removeAllViews()
        val density = resources.displayMetrics.density
        val pad = (8 * density).toInt()
        if (items.isEmpty()) {
            list.addView(
                TextView(this).apply {
                    text = "Noch keine Zeitpläne angelegt."
                    setTextColor(getColor(R.color.text_muted))
                    textSize = 11.5f
                },
            )
            return
        }
        items.forEach { sched ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(getColor(R.color.panel_dark))
                setPadding(pad, pad, pad, pad)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = (5 * density).toInt() }
            }
            val cb = CheckBox(this).apply {
                isChecked = sched.enabled
                setOnCheckedChangeListener { _, checked ->
                    appState.scheduleManager.toggleSchedule(sched.id, checked)
                }
            }
            val info = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                text = "${sched.timeHHmm} (${sched.daysLabel()}) · ${sched.name}\n${sched.actionType} ${sched.actionTarget} · ${sched.lastResult}"
                setTextColor(getColor(R.color.text_primary))
                textSize = 11f
            }
            val btnRun = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "▶"
                textSize = 11f
                minWidth = 0
                minimumWidth = 0
                setPadding((8 * density).toInt(), 0, (8 * density).toInt(), 0)
                setOnClickListener {
                    appState.bgExecutor.execute {
                        val updated = appState.scheduleManager.executeNow(sched.id)
                        runOnUiThread { toast("${updated.name}: ${updated.lastResult}") }
                    }
                }
            }
            val btnDel = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "✕"
                textSize = 11f
                setTextColor(getColor(R.color.accent_red))
                minWidth = 0
                minimumWidth = 0
                setPadding((8 * density).toInt(), 0, (8 * density).toInt(), 0)
                setOnClickListener { appState.scheduleManager.deleteSchedule(sched.id) }
            }
            row.addView(cb)
            row.addView(info)
            row.addView(btnRun)
            row.addView(btnDel)
            list.addView(row)
        }
    }

    private fun restoreFromSnapshotFile(zipFile: File) {
        appState.bgExecutor.execute {
            val res = appState.backupManager.restoreFromZipSnapshot(zipFile)
            if (res.success) {
                appState.reloadAllManagersAfterRestore()
            }
            runOnUiThread {
                toast(res.detail)
                if (res.success) {
                    previewLoaded = false
                    refreshPresetSpinner()
                    refreshEditorIotSpinner()
                    renderEditorWidgetList(appState.layoutStore.getLayout())
                    refreshScriptSpinners(appState.scriptManager.listScripts())
                    renderIotDevices(appState.smartHomeManager.listDevices())
                    renderSchedulesList(appState.scheduleManager.listSchedules())
                    setupSmartHomeAndAiControls()
                }
            }
        }
    }

    private fun exportFileToSafTree(sourceFile: File, treeUri: Uri): Uri? {
        if (!sourceFile.exists() || !sourceFile.isFile) return null
        return runCatching {
            val treeDocId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
            val parentDocUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
            val mime = when {
                sourceFile.name.endsWith(".zip", ignoreCase = true) -> "application/zip"
                sourceFile.name.endsWith(".gz", ignoreCase = true) -> "application/gzip"
                else -> "application/octet-stream"
            }
            val createdUri = android.provider.DocumentsContract.createDocument(
                contentResolver,
                parentDocUri,
                mime,
                sourceFile.name,
            ) ?: return null
            contentResolver.openOutputStream(createdUri)?.use { out ->
                sourceFile.inputStream().use { input -> input.copyTo(out) }
            } ?: return null
            createdUri
        }.onFailure { e ->
            appState.logStore.log("SAF-Export fehlgeschlagen: ${e.message}", "WARN", "BACKUP")
        }.getOrNull()
    }

    private fun showContextualHelpTip(key: String) {
        val tip = HelpGuideCatalog.getTip(key)
        val density = resources.displayMetrics.density
        val pad = (14 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.panel_dark))
            setPadding(pad, pad, pad, pad)
        }
        container.addView(
            TextView(this).apply {
                text = tip.tooltip
                setTextColor(getColor(R.color.accent_green))
                textSize = 12.5f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            },
        )
        container.addView(
            TextView(this).apply {
                text = tip.details
                setTextColor(getColor(R.color.text_primary))
                textSize = 12f
                setPadding(0, (8 * density).toInt(), 0, (10 * density).toInt())
            },
        )
        container.addView(
            TextView(this).apply {
                text = "Code- / API-Schnipsel (Offline-Handbuch):"
                setTextColor(getColor(R.color.accent_blue))
                textSize = 11f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            },
        )
        container.addView(
            TextView(this).apply {
                text = tip.codeSnippet
                setTextColor(getColor(R.color.text_primary))
                setBackgroundColor(getColor(R.color.console_bg))
                typeface = android.graphics.Typeface.MONOSPACE
                textSize = 10.5f
                setTextIsSelectable(true)
                setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            },
        )

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("ⓘ ${tip.title}")
            .setView(container)
            .setPositiveButton("Code kopieren") { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText(tip.title, tip.codeSnippet))
                toast("Code-Schnipsel kopiert.")
            }
            .setNeutralButton("Handbuch öffnen") { _, _ ->
                selectView(HelpGuideCatalog.VIEW_MANUAL)
            }
            .setNegativeButton("Schließen", null)
            .show()
    }

    private fun copyUriToCacheFile(uri: Uri, fallbackName: String): File? {
        return runCatching {
            val outDir = File(cacheDir, "picked_media").apply { mkdirs() }
            val safeName = uri.lastPathSegment
                ?.substringAfterLast('/')
                ?.substringAfterLast(':')
                ?.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                ?.takeIf { it.isNotBlank() } ?: fallbackName
            val outFile = File(outDir, "${System.currentTimeMillis()}_$safeName")
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            outFile
        }.getOrNull()
    }

    private fun resolveTreeUriToWritableDir(uri: Uri): File {
        val docId = android.provider.DocumentsContract.getTreeDocumentId(uri)
        if (docId.startsWith("primary:")) {
            val rel = docId.removePrefix("primary:").trim('/')
            val candidate = File(android.os.Environment.getExternalStorageDirectory(), rel)
            if (candidate.exists() && candidate.canWrite()) return candidate
        }
        // App-scoped staging directory; final backups are mirrored into the SAF DocumentTree URI via exportFileToSafTree().
        val folderName = docId.substringAfterLast(':').substringAfterLast('/').replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "backups" }
        return File(appState.backupDir, folderName).apply { mkdirs() }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        fullscreenPreviewDialog?.dismiss()
        fullscreenPreviewDialog = null
        savePreferences()
        val profile = currentResponsiveProfile(appState.layoutStore.getLayout())
        appState.layoutStore.saveUiViewState(profile.orientation, activeTabIndex)
        appState.logStore.removeListener(logListener)
        appState.layoutStore.removeListener(layoutListener)
        appState.scriptManager.removeListener(scriptsListener)
        appState.smartHomeManager.removeListener(iotListener)
        appState.dualLauncherManager.removeListener(dualLauncherListener)
        appState.scheduleManager.removeListener(schedulesListener)
        appState.uiCallbacks = null

        if (!isChangingConfigurations && isFinishing) {
            appState.discoveryManager.stopDiscovery()
            appState.castClient.disconnect()
            appState.dashHubServer.stop()
            appState.scheduleManager.stop()
            runCatching {
                startService(
                    Intent(this, DualLauncherService::class.java).setAction(DualLauncherService.ACTION_STOP_SERVICE),
                )
            }
            appState.startupInitialized.set(false)
        }
        super.onDestroy()
    }

    companion object {
        private const val KEY_ACTIVE_TAB = "active_tab"
        private const val KEY_EDIT_WIDGET_ID = "edit_widget_id"
        private const val KEY_EDIT_SCRIPT_ID = "edit_script_id"
        private const val KEY_EDIT_IOT_ID = "edit_iot_id"
        private const val KEY_SCROLL_Y = "scroll_y"
        private const val KEY_SHOW_HELP = "show_help"
        private const val KEY_RAIL_VISIBLE = "rail_visible"
    }
}
