package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import kotlin.io.path.createTempDirectory

class NestHubCoreTest {

    private class FakeRuntimeBridge(
        private val layoutStore: DashboardLayoutStore,
    ) : ScriptRuntimeBridge {
        val actions = mutableListOf<String>()
        override fun getDashHubUrl(): String = "http://127.0.0.1:8765/"
        override fun startDashHubServer(port: Int?): String {
            actions.add("DASHHUB_START:${port ?: 8765}")
            return "http://127.0.0.1:${port ?: 8765}/"
        }
        override fun stopDashHubServer() { actions.add("DASHHUB_STOP") }
        override fun connectCast(host: String, port: Int) { actions.add("CONNECT:$host:$port") }
        override fun castUrl(url: String) { actions.add("CAST:$url") }
        override fun setVolume(percent: Int) { actions.add("VOLUME:$percent") }
        override fun setMuted(muted: Boolean) { actions.add("MUTE:$muted") }
        override fun stopCastApp() { actions.add("STOP_APP") }
        override fun addDashboardNote(title: String, body: String) {
            actions.add("ADD_NOTE:$title|$body")
            layoutStore.addWidget(DashboardWidget("w-macro", "note", title, body))
        }
        override fun playMediaStream(url: String) {
            actions.add("MEDIA_PLAY:$url")
        }
        override fun stopMediaStream() {
            actions.add("MEDIA_STOP")
        }
        override fun triggerIotDevice(deviceId: String, action: String) {
            actions.add("IOT:$deviceId:$action")
        }
        override fun askLocalAi(prompt: String): String {
            actions.add("AI_ASK:$prompt")
            return "Antwort auf: $prompt"
        }
    }

    @Test
    fun testCastV2ProtoRoundTripAndFraming() {
        val payload = JSONObject()
            .put("url", "http://192.168.178.10:8765/")
            .put("force", true)
            .put("reload", false)
            .put("reload_time", 0)
            .toString()

        val original = CastV2Message(
            protocolVersion = CastV2Proto.PROTOCOL_VERSION_CASTV2_1_0,
            sourceId = "sender-0",
            destinationId = "dashcast-transport-1",
            namespace = NestHubCastClient.NS_DASHCAST,
            payloadType = CastV2Proto.PAYLOAD_TYPE_STRING,
            payloadUtf8 = payload,
        )

        val baos = ByteArrayOutputStream()
        CastV2Proto.writeFramed(DataOutputStream(baos), original)
        val decoded = CastV2Proto.readFramed(DataInputStream(ByteArrayInputStream(baos.toByteArray())))

        assertEquals(original.protocolVersion, decoded.protocolVersion)
        assertEquals(original.sourceId, decoded.sourceId)
        assertEquals(original.destinationId, decoded.destinationId)
        assertEquals(original.namespace, decoded.namespace)
        assertEquals(original.payloadType, decoded.payloadType)
        assertEquals(original.payloadUtf8, decoded.payloadUtf8)
    }

    @Test
    fun testDebugLogStorePersistsAndNotifies() {
        val dir = createTempDirectory("nesthub-log-test").toFile()
        try {
            val store = DebugLogStore(File(dir, "debug.log"))
            val received = mutableListOf<String>()
            store.addListener { received.add(it) }

            store.log("DashCast gestartet", "INFO", "CAST")
            assertEquals(1, received.size)
            assertTrue(received[0].contains("DashCast gestartet"))
            assertEquals(1, store.readRecent().size)

            store.clear()
            assertTrue(store.readRecent().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testDashboardLayoutStoreAddMoveUpdatePersistAcrossRestart() {
        val dir = createTempDirectory("nesthub-layout-test").toFile()
        try {
            val logger = DebugLogStore(File(dir, "debug.log"))
            val layoutFile = File(dir, "dashboard_layout.json")
            val store1 = DashboardLayoutStore(layoutFile, logger)

            assertEquals(6, store1.getLayout().widgets.size)
            store1.setColumns(4)
            store1.addWidget(
                DashboardWidget(
                    id = "w-custom",
                    type = "note",
                    title = "Wohnzimmer",
                    subtitle = "Temperatur 21°C",
                    accentColor = "#3FB950",
                    colSpan = 2,
                ),
            )
            store1.moveWidget("w-custom", -2)
            val movedIdx = store1.getLayout().widgets.indexOfFirst { it.id == "w-custom" }
            assertEquals(4, movedIdx)

            store1.updateWidget(
                store1.getLayout().widgets[movedIdx].copy(title = "Wohnzimmer Neu"),
            )

            // Simulate app restart by instantiating a brand-new store from disk
            val store2 = DashboardLayoutStore(layoutFile, logger)
            val reloaded = store2.getLayout()
            assertEquals(4, reloaded.columns)
            assertEquals(7, reloaded.widgets.size)
            assertEquals("Wohnzimmer Neu", reloaded.widgets[4].title)
            assertEquals(2, reloaded.widgets[4].colSpan)

            store2.removeWidget("w-custom")
            assertFalse(store2.getLayout().widgets.any { it.id == "w-custom" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testScriptManagerMacroShellAndEventsPersistence() {
        val dir = createTempDirectory("nesthub-script-test").toFile()
        try {
            val logger = DebugLogStore(File(dir, "debug.log"))
            val layoutStore = DashboardLayoutStore(File(dir, "dashboard_layout.json"), logger)
            val bridge = FakeRuntimeBridge(layoutStore)
            val scriptsFile = File(dir, "scripts.json")
            val mgr1 = ScriptManager(scriptsFile, dir, logger, bridge)

            // Save & run a custom Macro script
            val macro = mgr1.saveScript(
                UserScript(
                    id = "s-test-macro",
                    name = "Test Makro",
                    type = "macro",
                    trigger = "on_connect",
                    code = """
                        LOG Makro läuft
                        VOLUME 65
                        CAST ${'$'}DASHHUB_URL
                        ADD_NOTE Makro-Notiz | Alles aktiv
                    """.trimIndent(),
                ),
            )
            val macroRes = mgr1.executeById(macro.id)
            assertEquals(0, macroRes.exitCode)
            assertTrue(bridge.actions.contains("VOLUME:65"))
            assertTrue(bridge.actions.contains("CAST:http://127.0.0.1:8765/"))
            assertTrue(layoutStore.getLayout().widgets.any { it.title == "Makro-Notiz" })

            // Save & run a real Shell script directly without recompiling
            val shell = mgr1.saveScript(
                UserScript(
                    id = "s-test-shell",
                    name = "Shell Echo Test",
                    type = "shell",
                    trigger = "manual",
                    code = "echo HELLO_FROM_SHELL_SCRIPT\nexit 0",
                ),
            )
            val shellRes = mgr1.executeById(shell.id)
            assertEquals(0, shellRes.exitCode)
            assertTrue(shellRes.outputLines.any { it.contains("HELLO_FROM_SHELL_SCRIPT") })

            // Trigger event and verify persistence across restart
            val eventResults = mgr1.triggerEvent("on_connect")
            assertTrue(eventResults.any { it.scriptId == "s-test-macro" && it.exitCode == 0 })

            val mgr2 = ScriptManager(scriptsFile, dir, logger, bridge)
            assertEquals("Shell Echo Test", mgr2.getScript("s-test-shell")?.name)
            assertEquals(0, mgr2.getScript("s-test-shell")?.lastExitCode)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testDashHubHttpServerDynamicLayoutAndScriptRunApi() {
        val dir = createTempDirectory("nesthub-http-test").toFile()
        val logger = DebugLogStore(File(dir, "debug.log"))
        val layoutStore = DashboardLayoutStore(File(dir, "dashboard_layout.json"), logger)
        val bridge = FakeRuntimeBridge(layoutStore)
        val scriptMgr = ScriptManager(File(dir, "scripts.json"), dir, logger, bridge)
        val customScript = scriptMgr.saveScript(
            UserScript(
                id = "s-api-run",
                name = "API Trigger",
                type = "macro",
                trigger = "manual",
                code = "LOG Ausgelöst über DashHub API",
            ),
        )
        layoutStore.addWidget(
            DashboardWidget(
                id = "w-btn",
                type = "action_button",
                title = "Szene Starten",
                subtitle = "Makro starten",
                scriptId = customScript.id,
            ),
        )

        val server = DashHubHttpServer(
            logger = logger,
            layoutStore = layoutStore,
            scriptManager = scriptMgr,
        )
        server.title = "Android DashHub Editor Test"
        server.start(0)
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            val htmlConn = URL("$base/").openConnection() as HttpURLConnection
            assertEquals(200, htmlConn.responseCode)
            val html = htmlConn.inputStream.bufferedReader().readText()
            assertTrue(html.contains("Android DashHub Editor Test"))
            assertTrue(html.contains("Szene Starten"))
            assertTrue(html.contains("runScript('s-api-run'"))

            // GET /api/layout
            val layoutConn = URL("$base/api/layout").openConnection() as HttpURLConnection
            assertEquals(200, layoutConn.responseCode)
            val layoutJson = JSONObject(layoutConn.inputStream.bufferedReader().readText())
            assertTrue(layoutJson.getJSONArray("widgets").length() >= 7)

            // GET /api/scripts
            val scriptsConn = URL("$base/api/scripts").openConnection() as HttpURLConnection
            assertEquals(200, scriptsConn.responseCode)
            val scriptsArr = JSONArray(scriptsConn.inputStream.bufferedReader().readText())
            assertTrue(scriptsArr.length() >= 4)

            // POST /api/scripts/s-api-run/run
            val runConn = (URL("$base/api/scripts/s-api-run/run").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
            }
            runConn.outputStream.use { it.write(ByteArray(0)) }
            assertEquals(200, runConn.responseCode)
            val runJson = JSONObject(runConn.inputStream.bufferedReader().readText())
            assertEquals(0, runJson.getInt("exitCode"))
            assertTrue(runJson.getJSONArray("output").toString().contains("Ausgelöst über DashHub API"))
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun testResponsiveLayoutPolicyBreakpointsAndStatePersistence() {
        val dir = createTempDirectory("nesthub-responsive-test").toFile()
        try {
            val logger = DebugLogStore(File(dir, "debug.log"))
            val layoutFile = File(dir, "dashboard_layout.json")
            val store = DashboardLayoutStore(layoutFile, logger)

            store.setPortraitColumns(2)
            store.setLandscapeColumns(4)
            store.setOrientationMode("auto")
            store.setDensityMode("comfortable")
            store.saveUiViewState("landscape", 1)

            val cfg = store.getLayout()

            // Breakpoint 1: Compact Portrait phone (360x780dp) -> clamps to 1 column on narrow phones
            val narrowPortrait = ResponsiveLayoutPolicy.resolveProfile(360, 780, cfg)
            assertEquals(ResponsiveBreakpoint.COMPACT_PORTRAIT, narrowPortrait.breakpoint)
            assertEquals("portrait", narrowPortrait.orientation)
            assertEquals(1, narrowPortrait.effectiveColumns)
            assertEquals(1, narrowPortrait.clampColSpan(3))
            assertFalse(narrowPortrait.useSplitPane)

            // Breakpoint 2: Standard Portrait phone (412x915dp) -> 2 columns
            val stdPortrait = ResponsiveLayoutPolicy.resolveProfile(412, 915, cfg)
            assertEquals(ResponsiveBreakpoint.COMPACT_PORTRAIT, stdPortrait.breakpoint)
            assertEquals(2, stdPortrait.effectiveColumns)
            assertEquals(2, stdPortrait.clampColSpan(3))

            // Breakpoint 3: Tablet Portrait (720x1024dp)
            val medPortrait = ResponsiveLayoutPolicy.resolveProfile(720, 1024, cfg)
            assertEquals(ResponsiveBreakpoint.MEDIUM_PORTRAIT, medPortrait.breakpoint)
            assertEquals(2, medPortrait.effectiveColumns)

            // Breakpoint 4: Compact Landscape phone (780x360dp) -> split pane active, max 3 cols
            val compactLand = ResponsiveLayoutPolicy.resolveProfile(780, 360, cfg)
            assertEquals(ResponsiveBreakpoint.COMPACT_LANDSCAPE, compactLand.breakpoint)
            assertEquals("landscape", compactLand.orientation)
            assertEquals(3, compactLand.effectiveColumns)
            assertTrue(compactLand.useSplitPane)

            // Breakpoint 5: Nest Hub 2nd Gen Landscape (1024x600dp) -> full 4 cols, split pane
            val nestHubLand = ResponsiveLayoutPolicy.resolveProfile(1024, 600, cfg)
            assertEquals(ResponsiveBreakpoint.NEST_HUB_LANDSCAPE, nestHubLand.breakpoint)
            assertEquals(4, nestHubLand.effectiveColumns)
            assertTrue(nestHubLand.useSplitPane)
            assertTrue(nestHubLand.clockTextSp >= 44)

            // Verify persistence across cold app restart
            val reloaded = DashboardLayoutStore(layoutFile, logger).getLayout()
            assertEquals(2, reloaded.portraitColumns)
            assertEquals(4, reloaded.landscapeColumns)
            assertEquals("auto", reloaded.orientationMode)
            assertEquals("comfortable", reloaded.densityMode)
            assertEquals("landscape", reloaded.lastOrientation)
            assertEquals(1, reloaded.lastActiveTab)

            // Verify rendered DashHub HTML contains Portrait & Landscape CSS media queries
            val html = DashHubHttpServer.renderDashboardHtml("Responsive Hub", "", reloaded)
            assertTrue(html.contains("--cols-portrait:2"))
            assertTrue(html.contains("--cols-landscape:4"))
            assertTrue(html.contains("@media (orientation: portrait)"))
            assertTrue(html.contains("@media (orientation: landscape) and (min-width: 840px)"))
            assertTrue(html.contains("data-density=\"comfortable\""))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testVisualLandscapeEditorReorderResizeAndLiveRoute() {
        val dir = createTempDirectory("nesthub-editor-v14-test").toFile()
        val logger = DebugLogStore(File(dir, "debug.log"))
        val layoutStore = DashboardLayoutStore(File(dir, "dashboard_layout.json"), logger)

        val firstId = layoutStore.getLayout().widgets[0].id
        layoutStore.reorderWidget(0, 2)
        assertEquals(firstId, layoutStore.getLayout().widgets[2].id)

        layoutStore.resizeWidget(firstId, colSpan = 2, rowSpan = 2)
        val resized = layoutStore.getLayout().widgets.first { it.id == firstId }
        assertEquals(2, resized.colSpan)
        assertEquals(2, resized.rowSpan)

        // Verify persistence across reload
        val reloaded = DashboardLayoutStore(File(dir, "dashboard_layout.json"), logger).getLayout()
        assertEquals(2, reloaded.widgets.first { it.id == firstId }.rowSpan)

        val server = DashHubHttpServer(logger = logger, layoutStore = layoutStore)
        server.start(0)
        try {
            val editorConn = URL("http://127.0.0.1:${server.boundPort}/editor").openConnection() as HttpURLConnection
            assertEquals(200, editorConn.responseCode)
            val editorHtml = editorConn.inputStream.bufferedReader().readText()
            assertTrue(editorHtml.contains("1024×600 Landscape Preview"))
            assertTrue(editorHtml.contains("attachDragHandlers"))
            assertTrue(editorHtml.contains("attachResizeHandler"))
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun testWlanBackupManagerSnapshotAndImageStream() {
        val dir = createTempDirectory("nesthub-backup-v14-test").toFile()
        val backupDir = File(dir, "backups")
        val logger = DebugLogStore(File(dir, "debug.log"))
        File(dir, "dashboard_layout.json").writeText("""{"columns":3}""", Charsets.UTF_8)
        File(dir, "scripts.json").writeText("""[]""", Charsets.UTF_8)

        // Start a real local mock HTTP server simulating Cast Eureka port + OS image endpoint
        val mockPayload = ByteArray(128 * 1024) { (it % 251).toByte() }
        val ss = java.net.ServerSocket(0)
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val serverThread = Thread {
            while (running.get()) {
                try {
                    ss.accept().use { sock ->
                        val br = java.io.BufferedReader(java.io.InputStreamReader(sock.getInputStream()))
                        val reqLine = br.readLine() ?: return@use
                        while (true) {
                            val h = br.readLine() ?: break
                            if (h.isEmpty()) break
                        }
                        val path = reqLine.split(" ").getOrElse(1) { "/" }
                        val (contentType, body) = when {
                            path.startsWith("/setup/eureka_info") ->
                                "application/json" to """{"name":"Wohnzimmer Hub","build_version":"1.56.395125","cast_build_revision":"1.56"}""".toByteArray()
                            path.startsWith("/ssdp/device-desc.xml") ->
                                "application/xml" to "<root><friendlyName>Wohnzimmer Hub</friendlyName></root>".toByteArray()
                            path == "/os-backup.img" ->
                                "application/octet-stream" to mockPayload
                            else ->
                                "text/plain" to "Not Found".toByteArray()
                        }
                        val status = if (body.contentEquals("Not Found".toByteArray())) "404 Not Found" else "200 OK"
                        val hdr = "HTTP/1.1 $status\r\nContent-Type: $contentType\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        sock.getOutputStream().write(hdr.toByteArray())
                        sock.getOutputStream().write(body)
                        sock.getOutputStream().flush()
                    }
                } catch (_: Exception) {
                }
            }
        }.apply { isDaemon = true; start() }

        try {
            val mgr = NestHubBackupManager(
                defaultBackupDir = backupDir,
                appFilesDir = dir,
                logger = logger,
                castStatusProvider = { CastStatusSnapshot(true, "127.0.0.1", 8009, "DashCast") },
            )

            // 1) Test WLAN Device & OS Snapshot (.zip)
            val snapPercents = mutableListOf<Int>()
            val snapRes = mgr.createWifiDeviceSnapshot(
                host = "127.0.0.1",
                eurekaPort = ss.localPort,
                httpsFallbackPort = 0,
            ) { p -> snapPercents.add(p.percent) }

            assertTrue(snapRes.success)
            assertEquals(100, snapPercents.last())
            assertTrue(File(snapRes.filePath).exists())
            assertTrue(snapRes.collectedItems.contains("device/eureka_info.json"))
            assertTrue(snapRes.collectedItems.contains("custom_os/dashboard_layout.json"))
            assertTrue(snapRes.collectedItems.contains("manifest.json"))
            assertEquals(64, snapRes.sha256.length)

            // 2) Test Custom-OS Image Stream (.img)
            val imgPercents = mutableListOf<Int>()
            val imgRes = mgr.streamCustomOsImage(
                imageUrl = "http://127.0.0.1:${ss.localPort}/os-backup.img",
            ) { p -> imgPercents.add(p.percent) }

            assertTrue(imgRes.success)
            assertEquals(100, imgPercents.last())
            assertEquals(mockPayload.size.toLong(), imgRes.sizeBytes)
            assertTrue(File(imgRes.filePath).readBytes().contentEquals(mockPayload))
            assertEquals(2, mgr.listBackups().size)
        } finally {
            running.set(false)
            runCatching { ss.close() }
            serverThread.join(1000)
            dir.deleteRecursively()
        }
    }

    @Test
    fun testHelpGuideCatalogAndManualSearch() {
        // Every single view (0..9) in v1.7.0 must have a non-empty guide and button explanations
        assertEquals(10, HelpGuideCatalog.allGuides.size)
        for (idx in 0..9) {
            val guide = HelpGuideCatalog.getGuide(idx)
            assertEquals(idx, guide.viewIndex)
            assertTrue(guide.title.isNotBlank())
            assertTrue(guide.controls.isNotEmpty())
            val formatted = guide.formatForContextBox()
            assertTrue(formatted.contains("• "))
        }

        // Manual keyword search must locate relevant chapters accurately
        val castHits = HelpGuideCatalog.searchManual("DashCast")
        assertTrue(castHits.any { it.viewIndex == HelpGuideCatalog.VIEW_SOFTWARE })

        val backupHits = HelpGuideCatalog.searchManual("Snapshot")
        assertTrue(backupHits.any { it.viewIndex == HelpGuideCatalog.VIEW_BACKUP })

        val dragHits = HelpGuideCatalog.searchManual("Drag & Drop")
        assertTrue(dragHits.any { it.viewIndex == HelpGuideCatalog.VIEW_PREVIEW })

        val tuyaHits = HelpGuideCatalog.searchManual("Tuya")
        assertTrue(tuyaHits.any { it.viewIndex == HelpGuideCatalog.VIEW_SMARTHOME_AI })

        val ewelinkHits = HelpGuideCatalog.searchManual("eWeLink")
        assertTrue(ewelinkHits.any { it.viewIndex == HelpGuideCatalog.VIEW_SMARTHOME_AI })

        val alexaHits = HelpGuideCatalog.searchManual("Alexa")
        assertTrue(alexaHits.any { it.viewIndex == HelpGuideCatalog.VIEW_SMARTHOME_AI })

        val drawerHits = HelpGuideCatalog.searchManual("PackageManager")
        assertTrue(drawerHits.any { it.viewIndex == HelpGuideCatalog.VIEW_APP_DRAWER })

        val miniHits = HelpGuideCatalog.searchManual("Mini-Player")
        assertTrue(miniHits.isNotEmpty())

        assertEquals(10, HelpGuideCatalog.searchManual("").size)

        // Verify v1.7 contextual Info-Icon tips & code snippets
        for (key in listOf("dual_launcher", "app_drawer", "preset_editor", "file_picker", "smarthome_tile", "local_ai", "script_macro")) {
            val tip = HelpGuideCatalog.getTip(key)
            assertEquals(key, tip.key)
            assertTrue(tip.tooltip.isNotBlank())
            assertTrue(tip.codeSnippet.isNotBlank())
        }
    }

    @Test
    fun testV16MultiPageShapesBordersUniversalButtonsAndMultiSelect() {
        val dir = createTempDirectory("nesthub-v16-launcher-test").toFile()
        try {
            val logger = DebugLogStore(File(dir, "debug.log"))
            val layoutFile = File(dir, "dashboard_layout.json")
            val store = DashboardLayoutStore(layoutFile, logger)

            assertEquals(3, store.getLayout().pages.size)
            store.addPage("Kino & Szene")
            store.setActivePage(3)
            store.setVisualEffects(animationsEnabled = true, glassmorphismEnabled = true, floatingAvatarOpen = true)

            store.addWidget(
                DashboardWidget(
                    id = "w-univ-ai",
                    type = "universal_button",
                    title = "Guten Morgen KI",
                    subtitle = "Tagesbriefing starten",
                    accentColor = "#A371F7",
                    colSpan = 2,
                    rowSpan = 1,
                    page = 3,
                    shape = "pill",
                    borderStyle = "glow",
                    opacity = 0.85,
                    icon = "🤖",
                    actionType = "ai_prompt",
                    actionPayload = "Gib mir ein kurzes Morgen-Briefing.",
                ),
            )
            store.addWidget(
                DashboardWidget(
                    id = "w-icon-radio",
                    type = "media_player",
                    title = "SomaFM",
                    url = "https://ice2.somafm.com/groovesalad-128-mp3",
                    page = 1,
                    shape = "circle_icon",
                    borderStyle = "glass",
                    opacity = 0.9,
                ),
            )

            // Multi-select batch style update
            store.batchStyleWidgets(
                ids = setOf("w-clock", "w-host"),
                shape = "rect",
                borderStyle = "dashed",
                accentColor = "#3FB950",
                page = 2,
            )
            val clockAfterBatch = store.getLayout().widgets.first { it.id == "w-clock" }
            assertEquals("rect", clockAfterBatch.shape)
            assertEquals("dashed", clockAfterBatch.borderStyle)
            assertEquals("#3FB950", clockAfterBatch.accentColor)
            assertEquals(2, clockAfterBatch.page)

            // Persist across cold reload
            val reloaded = DashboardLayoutStore(layoutFile, logger)
            val cfg = reloaded.getLayout()
            assertEquals(4, cfg.pages.size)
            assertEquals("Kino & Szene", cfg.pages[3])
            assertEquals(3, cfg.activePage)
            assertTrue(cfg.floatingAvatarOpen)

            val univ = cfg.widgets.first { it.id == "w-univ-ai" }
            assertEquals("pill", univ.shape)
            assertEquals("glow", univ.borderStyle)
            assertEquals(0.85, univ.opacity, 0.001)
            assertEquals("ai_prompt", univ.actionType)
            assertEquals("Gib mir ein kurzes Morgen-Briefing.", univ.actionPayload)

            // Verify rendered Launcher HTML includes v1.6 swipe, settings overlay, mini-player, and 3D avatar
            val html = DashHubHttpServer.renderDashboardHtml("Launcher v1.6", "", cfg)
            assertTrue(html.contains("settingsOverlay"))
            assertTrue(html.contains("miniPlayer"))
            assertTrue(html.contains("avatarCanvas"))
            assertTrue(html.contains("toggleEditMode()"))

            // Multi-select batch delete
            reloaded.batchDeleteWidgets(setOf("w-univ-ai", "w-icon-radio"))
            assertFalse(reloaded.getLayout().widgets.any { it.id == "w-univ-ai" || it.id == "w-icon-radio" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun testV16MediaStreamControllerAndDashHubMediaApi() {
        val dir = createTempDirectory("nesthub-v16-media-test").toFile()
        val logger = DebugLogStore(File(dir, "debug.log"))
        val mediaFile = File(dir, "media_state.json")
        val mediaCtrl = MediaStreamController(mediaFile, logger)

        // YouTube watch & short URL -> privacy-enhanced embed extraction
        val (ytKind, ytEmbed) = MediaStreamController.resolvePlayerKindAndEmbedUrl("https://www.youtube.com/watch?v=jfKfPfyJRdk")
        assertEquals("youtube", ytKind)
        assertEquals("https://www.youtube-nocookie.com/embed/jfKfPfyJRdk?autoplay=1&rel=0", ytEmbed)

        val (shortKind, shortEmbed) = MediaStreamController.resolvePlayerKindAndEmbedUrl("https://youtu.be/dQw4w9WgXcQ")
        assertEquals("youtube", shortKind)
        assertTrue(shortEmbed.contains("youtube-nocookie.com/embed/dQw4w9WgXcQ"))

        val (radioKind, _) = MediaStreamController.resolvePlayerKindAndEmbedUrl("https://st01.sslstream.dlf.de/dlf/01/128/mp3/stream.mp3")
        assertEquals("audio", radioKind)

        mediaCtrl.playStream("https://www.youtube.com/watch?v=jfKfPfyJRdk", "Lofi Stream", openMiniPlayer = true)
        mediaCtrl.setVolume(60)
        val reloaded = MediaStreamController(mediaFile, logger).getState()
        assertTrue(reloaded.active)
        assertTrue(reloaded.playing)
        assertTrue(reloaded.miniPlayerOpen)
        assertEquals(60, reloaded.volumePercent)
        assertEquals("youtube", reloaded.playerKind)

        val server = DashHubHttpServer(logger = logger, mediaController = mediaCtrl)
        server.start(0)
        try {
            val base = "http://127.0.0.1:${server.boundPort}"
            val getConn = URL("$base/api/media").openConnection() as HttpURLConnection
            assertEquals(200, getConn.responseCode)
            val getJson = JSONObject(getConn.inputStream.bufferedReader().readText())
            assertEquals("Lofi Stream", getJson.getString("title"))
            assertTrue(getJson.getJSONArray("presets").length() >= 5)

            val postConn = (URL("$base/api/media").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            val cmd = JSONObject()
                .put("action", "play")
                .put("url", "https://ice2.somafm.com/defcon-128-mp3")
                .put("title", "DEF CON Radio")
                .toString()
            postConn.outputStream.use { it.write(cmd.toByteArray(Charsets.UTF_8)) }
            assertEquals(200, postConn.responseCode)
            val postJson = JSONObject(postConn.inputStream.bufferedReader().readText())
            assertEquals("DEF CON Radio", postJson.getString("title"))
            assertEquals("audio", postJson.getString("playerKind"))
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun testV16SmartHomeTuyaEwelinkAlexaAndDashHubIotApi() {
        val dir = createTempDirectory("nesthub-v16-iot-test").toFile()
        val logger = DebugLogStore(File(dir, "debug.log"))

        // 1) Verify Tuya OpenAPI HMAC-SHA256 signature & Tuya UDP 0x000055AA frame parser
        val sig = SmartHomeManager.computeTuyaSignature(
            clientId = "cid123",
            secret = "sec456",
            accessToken = "tok789",
            timestamp = "1700000000000",
            nonce = "nonce001",
            method = "POST",
            body = """{"commands":[{"code":"switch_1","value":true}]}""",
            pathAndQuery = "/v1.0/devices/dev1/commands",
        )
        assertEquals(64, sig.length)
        assertTrue(sig.all { it in '0'..'9' || it in 'A'..'F' })

        val udpJson = """{"ip":"192.168.178.55","gwId":"tuya_gw_9988","version":"3.3"}""".toByteArray(Charsets.UTF_8)
        val frame = ByteArray(20 + udpJson.size + 8)
        frame[0] = 0x00; frame[1] = 0x00; frame[2] = 0x55; frame[3] = 0xAA.toByte()
        System.arraycopy(udpJson, 0, frame, 20, udpJson.size)
        val parsedFrame = SmartHomeManager.parseTuyaUdpFrame(frame, frame.size)
        assertEquals("tuya_gw_9988", parsedFrame?.optString("gwId"))

        // 2) Start real local HTTP mock server for eWeLink DIY, Tuya OpenAPI, and Alexa Routine
        val receivedPaths = java.util.Collections.synchronizedList(mutableListOf<String>())
        val ss = java.net.ServerSocket(0)
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val mockThread = Thread {
            while (running.get()) {
                try {
                    ss.accept().use { sock ->
                        val input = sock.getInputStream()
                        val reqLine = buildString {
                            while (true) {
                                val c = input.read()
                                if (c == -1 || c == '\n'.code) break
                                if (c != '\r'.code) append(c.toChar())
                            }
                        }
                        if (reqLine.isEmpty()) return@use
                        var contentLen = 0
                        while (true) {
                            val hdr = buildString {
                                while (true) {
                                    val c = input.read()
                                    if (c == -1 || c == '\n'.code) break
                                    if (c != '\r'.code) append(c.toChar())
                                }
                            }
                            if (hdr.isEmpty()) break
                            if (hdr.lowercase().startsWith("content-length:")) {
                                contentLen = hdr.substringAfter(":").trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val buf = ByteArray(contentLen)
                            var off = 0
                            while (off < contentLen) {
                                val r = input.read(buf, off, contentLen - off)
                                if (r <= 0) break
                                off += r
                            }
                        }
                        val path = reqLine.split(" ").getOrElse(1) { "/" }
                        receivedPaths.add(path)
                        val respJson = when {
                            path == "/zeroconf/switch" || path == "/zeroconf/dimmable" ->
                                """{"seq":1,"error":0}"""
                            path == "/zeroconf/info" ->
                                """{"seq":2,"error":0,"data":{"switch":"on","brightness":80}}"""
                            path.startsWith("/v1.0/token") ->
                                """{"success":true,"result":{"access_token":"tuya_tok_live","expire_time":3600}}"""
                            path.endsWith("/commands") ->
                                """{"success":true,"result":true}"""
                            path.endsWith("/status") ->
                                """{"success":true,"result":[{"code":"switch_1","value":true}]}"""
                            path == "/alexa/trigger" ->
                                """{"triggered":true}"""
                            else ->
                                """{"error":0}"""
                        }.toByteArray(Charsets.UTF_8)
                        val hdrBytes = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respJson.size}\r\nConnection: close\r\n\r\n".toByteArray()
                        sock.getOutputStream().write(hdrBytes)
                        sock.getOutputStream().write(respJson)
                        sock.getOutputStream().flush()
                    }
                } catch (_: Exception) {
                }
            }
        }.apply { isDaemon = true; start() }

        val dashServer = run {
            val iotMgr = SmartHomeManager(
                devicesFile = File(dir, "smarthome_devices.json"),
                credentialsFile = File(dir, "smarthome_credentials.json"),
                logger = logger,
            )
            iotMgr.saveCredentials(
                SmartHomeCredentials(
                    tuyaRegion = "custom",
                    tuyaCustomBaseUrl = "http://127.0.0.1:${ss.localPort}",
                    tuyaClientId = "tuya_cid",
                    tuyaClientSecret = "tuya_secret",
                ),
            )
            iotMgr.saveDevice(
                SmartHomeDevice(
                    id = "dev-sonoff",
                    name = "SONOFF Wohnzimmer",
                    provider = "ewelink_diy",
                    deviceType = "dimmer",
                    host = "127.0.0.1:${ss.localPort}",
                    remoteDeviceId = "1000abcdef",
                ),
            )
            iotMgr.saveDevice(
                SmartHomeDevice(
                    id = "dev-tuya",
                    name = "Tuya Stehlampe",
                    provider = "tuya_cloud",
                    deviceType = "switch",
                    remoteDeviceId = "bf99112233",
                ),
            )
            iotMgr.saveDevice(
                SmartHomeDevice(
                    id = "dev-alexa",
                    name = "Kinoabend Routine",
                    provider = "alexa_routine",
                    deviceType = "routine",
                    endpointUrl = "http://127.0.0.1:${ss.localPort}/alexa/trigger",
                ),
            )

            // Direct execution tests
            val sonoffAfter = iotMgr.executeAction("dev-sonoff", "set_brightness", 75.0)
            assertTrue(sonoffAfter.powerOn)
            assertEquals(75, sonoffAfter.brightness)
            val sonoffSynced = iotMgr.refreshDeviceStatus("dev-sonoff")
            assertEquals(80, sonoffSynced.brightness)

            val tuyaAfter = iotMgr.executeAction("dev-tuya", "on")
            assertTrue(tuyaAfter.powerOn)

            val alexaAfter = iotMgr.executeAction("dev-alexa", "trigger")
            assertTrue(alexaAfter.lastStatusText.contains("Alexa-Routine ausgelöst"))

            DashHubHttpServer(logger = logger, smartHomeManager = iotMgr).also { it.start(0) }
        }

        try {
            val base = "http://127.0.0.1:${dashServer.boundPort}"
            val listConn = URL("$base/api/iot/devices").openConnection() as HttpURLConnection
            assertEquals(200, listConn.responseCode)
            val arr = JSONArray(listConn.inputStream.bufferedReader().readText())
            assertEquals(3, arr.length())

            val actConn = (URL("$base/api/iot/devices/dev-tuya/action").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            actConn.outputStream.use { it.write("""{"action":"off"}""".toByteArray(Charsets.UTF_8)) }
            assertEquals(200, actConn.responseCode)
            val actRes = JSONObject(actConn.inputStream.bufferedReader().readText())
            assertFalse(actRes.getBoolean("powerOn"))

            assertTrue(receivedPaths.contains("/zeroconf/dimmable"))
            assertTrue(receivedPaths.any { it.startsWith("/v1.0/token") })
            assertTrue(receivedPaths.contains("/v1.0/devices/bf99112233/commands"))
            assertTrue(receivedPaths.contains("/alexa/trigger"))
        } finally {
            dashServer.stop()
            running.set(false)
            runCatching { ss.close() }
            mockThread.join(1000)
            dir.deleteRecursively()
        }
    }

    @Test
    fun testV16LocalAiAssistantActionBridgeAndMacroCommands() {
        val dir = createTempDirectory("nesthub-v16-ai-test").toFile()
        val logger = DebugLogStore(File(dir, "debug.log"))

        val ss = java.net.ServerSocket(0)
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val aiServerThread = Thread {
            while (running.get()) {
                try {
                    ss.accept().use { sock ->
                        val input = sock.getInputStream()
                        val reqLine = buildString {
                            while (true) {
                                val c = input.read()
                                if (c == -1 || c == '\n'.code) break
                                if (c != '\r'.code) append(c.toChar())
                            }
                        }
                        if (reqLine.isEmpty()) return@use
                        var contentLen = 0
                        while (true) {
                            val hdr = buildString {
                                while (true) {
                                    val c = input.read()
                                    if (c == -1 || c == '\n'.code) break
                                    if (c != '\r'.code) append(c.toChar())
                                }
                            }
                            if (hdr.isEmpty()) break
                            if (hdr.lowercase().startsWith("content-length:")) {
                                contentLen = hdr.substringAfter(":").trim().toIntOrNull() ?: 0
                            }
                        }
                        if (contentLen > 0) {
                            val buf = ByteArray(contentLen)
                            var off = 0
                            while (off < contentLen) {
                                val r = input.read(buf, off, contentLen - off)
                                if (r <= 0) break
                                off += r
                            }
                        }
                        val path = reqLine.split(" ").getOrElse(1) { "/" }
                        val respJson = when {
                            path == "/api/tags" ->
                                """{"models":[{"name":"llama3.2:latest"},{"name":"qwen2.5:7b"}]}"""
                            path == "/api/chat" ->
                                """{"message":{"role":"assistant","content":"Licht im Wohnzimmer eingeschaltet! [ACTION:IOT:dev-lamp:on]"}}"""
                            path == "/v1/chat/completions" ->
                                """{"choices":[{"message":{"role":"assistant","content":"OpenAI-kompatibler lokaler Server bereit."}}]}"""
                            else ->
                                """{}"""
                        }.toByteArray(Charsets.UTF_8)
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${respJson.size}\r\nConnection: close\r\n\r\n".toByteArray()
                        sock.getOutputStream().write(hdr)
                        sock.getOutputStream().write(respJson)
                        sock.getOutputStream().flush()
                    }
                } catch (_: Exception) {
                }
            }
        }.apply { isDaemon = true; start() }

        val bridgedDirectives = mutableListOf<String>()
        val aiMgr = AiAssistantManager(
            configFile = File(dir, "ai_config.json"),
            logger = logger,
            actionBridge = { directive ->
                bridgedDirectives.add(directive)
                "Ausgeführt:$directive"
            },
        )
        aiMgr.saveConfig(
            AiConfig(
                provider = "ollama",
                baseUrl = "http://127.0.0.1:${ss.localPort}",
                model = "llama3.2:latest",
                avatarName = "Nexus 3D",
                avatarStyle = "cyber_orb",
            ),
        )

        val dashServer = DashHubHttpServer(logger = logger, aiManager = aiMgr).also { it.start(0) }
        try {
            val models = aiMgr.listAvailableModels()
            assertEquals(listOf("llama3.2:latest", "qwen2.5:7b"), models)

            val state = aiMgr.sendPrompt("Schalte das Licht im Wohnzimmer ein")
            assertEquals("speaking", state.status)
            assertEquals("Licht im Wohnzimmer eingeschaltet!", state.lastAssistantReply)
            assertEquals(listOf("IOT:dev-lamp:on"), bridgedDirectives)
            assertEquals(listOf("Ausgeführt:IOT:dev-lamp:on"), state.executedActions)

            // Switch to OpenAI-compatible local server mode and test via DashHub /api/ai/chat
            aiMgr.saveConfig(aiMgr.getConfig().copy(provider = "openai_compat"))
            val base = "http://127.0.0.1:${dashServer.boundPort}"
            val chatConn = (URL("$base/api/ai/chat").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            chatConn.outputStream.use { it.write("""{"prompt":"Systemstatus?"}""".toByteArray(Charsets.UTF_8)) }
            assertEquals(200, chatConn.responseCode)
            val chatJson = JSONObject(chatConn.inputStream.bufferedReader().readText())
            assertEquals("OpenAI-kompatibler lokaler Server bereit.", chatJson.getString("lastAssistantReply"))
            assertEquals("cyber_orb", chatJson.getString("avatarStyle"))

            // Also verify v1.6 ScriptManager macro commands (MEDIA_PLAY, MEDIA_STOP, IOT_ACTION, AI_ASK)
            val layoutStore = DashboardLayoutStore(File(dir, "dashboard_layout.json"), logger)
            val bridge = FakeRuntimeBridge(layoutStore)
            val scriptMgr = ScriptManager(File(dir, "scripts.json"), dir, logger, bridge)
            val v16Macro = scriptMgr.saveScript(
                UserScript(
                    id = "s-v16-all",
                    name = "v1.6 Super-Makro",
                    type = "macro",
                    code = """
                        MEDIA_PLAY https://ice2.somafm.com/groovesalad-128-mp3
                        IOT_ACTION dev-sonoff on
                        AI_ASK Wie wird das Wetter?
                        MEDIA_STOP
                    """.trimIndent(),
                ),
            )
            val res = scriptMgr.executeById(v16Macro.id)
            assertEquals(0, res.exitCode)
            assertTrue(bridge.actions.contains("MEDIA_PLAY:https://ice2.somafm.com/groovesalad-128-mp3"))
            assertTrue(bridge.actions.contains("IOT:dev-sonoff:on"))
            assertTrue(bridge.actions.contains("AI_ASK:Wie wird das Wetter?"))
            assertTrue(bridge.actions.contains("MEDIA_STOP"))
        } finally {
            dashServer.stop()
            running.set(false)
            runCatching { ss.close() }
            aiServerThread.join(1000)
            dir.deleteRecursively()
        }
    }

    @Test
    fun testV17DualLauncherPresetsAndLocalMediaApi() {
        val dir = createTempDirectory("nesthub-v17-test").toFile()
        val logger = DebugLogStore(File(dir, "debug.log"))
        val layoutStore = DashboardLayoutStore(File(dir, "dashboard_layout.json"), logger)
        val presetMgr = LayoutPresetManager(File(dir, "layout_presets.json"), layoutStore, logger)

        val bridgeEvents = mutableListOf<String>()
        val launcherMgr = DualLauncherManager(
            stateFile = File(dir, "dual_launcher.json"),
            logger = logger,
            bridge = object : DualLauncherBridge {
                override fun activateCustomOsOnDisplay(): String {
                    bridgeEvents.add("CUSTOM_OS")
                    return "Custom OS aktiv"
                }
                override fun activateOriginalNestHubOnDisplay(): String {
                    bridgeEvents.add("ORIGINAL")
                    return "Original Nest Hub aktiv"
                }
            },
        )

        // 1) Dual-Launcher live switching & persistence without restart
        launcherMgr.updateSettings(defaultLauncher = DualLauncherState.DEFAULT_CUSTOM_OS, chooserTimeoutSeconds = 3)
        val s1 = launcherMgr.switchMode(DualLauncherState.MODE_ORIGINAL, "UnitTest")
        assertEquals(DualLauncherState.MODE_ORIGINAL, s1.activeMode)
        assertEquals(1, s1.switchCount)
        assertEquals(listOf("ORIGINAL"), bridgeEvents)

        val reloadedLauncher = DualLauncherManager(File(dir, "dual_launcher.json"), logger)
        assertEquals(DualLauncherState.MODE_ORIGINAL, reloadedLauncher.getState().activeMode)
        assertEquals(DualLauncherState.DEFAULT_CUSTOM_OS, reloadedLauncher.getState().defaultLauncher)
        assertEquals(3, reloadedLauncher.getState().chooserTimeoutSeconds)

        // 2) Layout Presets: defaults, save, rename, load, delete
        assertTrue(presetMgr.listPresets().size >= 3)
        layoutStore.addWidget(DashboardWidget("w-preset-marker", "note", "Mein Preset-Marker", "Test"))
        val savedPreset = presetMgr.saveCurrentAsPreset("Wohnzimmer Abend", "Gemütlich", "amber_warm")
        val renamed = presetMgr.renamePreset(savedPreset.id, "Wohnzimmer Kino")
        assertEquals("Wohnzimmer Kino", renamed.name)

        presetMgr.loadPreset("preset-media-cinema")
        assertFalse(layoutStore.getLayout().widgets.any { it.id == "w-preset-marker" })
        presetMgr.loadPreset(savedPreset.id)
        assertTrue(layoutStore.getLayout().widgets.any { it.id == "w-preset-marker" })

        // 3) Local picked file streaming + REST API (/api/launcher/*, /api/presets/*, /local-media/*)
        val sampleImg = File(dir, "banner.png").apply { writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)) }
        val server = DashHubHttpServer(
            logger = logger,
            layoutStore = layoutStore,
            dualLauncherManager = launcherMgr,
            presetManager = presetMgr,
            localMediaFileProvider = { token -> if (token == "tok123") sampleImg else null },
        )
        server.start(0)
        try {
            val base = "http://127.0.0.1:${server.boundPort}"

            // Verify Software-Home-Bar & Launcher Chooser in rendered DashHub HTML
            val html = URL("$base/").readText()
            assertTrue(html.contains("openLauncherChooser()"))
            assertTrue(html.contains("launcherChooserOverlay"))
            assertTrue(html.contains("switchDualLauncher('nest_hub_original')"))

            // POST /api/launcher/switch -> custom_os
            val swConn = (URL("$base/api/launcher/switch").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            swConn.outputStream.use { it.write("""{"mode":"custom_os","reason":"API-Test"}""".toByteArray(Charsets.UTF_8)) }
            assertEquals(200, swConn.responseCode)
            val swJson = JSONObject(swConn.inputStream.bufferedReader().readText())
            assertEquals("custom_os", swJson.getString("activeMode"))
            assertTrue(bridgeEvents.contains("CUSTOM_OS"))

            // GET /api/presets & POST /api/presets/{id}/load
            val pArr = JSONArray(URL("$base/api/presets").readText())
            assertTrue(pArr.length() >= 4)

            val loadConn = (URL("$base/api/presets/preset-smarthome-ai/load").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
            }
            loadConn.outputStream.use { it.write(ByteArray(0)) }
            assertEquals(200, loadConn.responseCode)
            assertEquals(4, layoutStore.getLayout().landscapeColumns)

            // GET /local-media/tok123
            val mediaConn = URL("$base/local-media/tok123").openConnection() as HttpURLConnection
            assertEquals(200, mediaConn.responseCode)
            assertEquals("image/png", mediaConn.contentType)
            assertEquals(4, mediaConn.inputStream.readBytes().size)

            assertTrue(presetMgr.deletePreset(savedPreset.id))
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun testV18AppPinSnapshotRestoreAndSchedulesApi() {
        val dir = createTempDirectory("nesthub-v18-test").toFile()
        val backupDir = File(dir, "backups")
        val logger = DebugLogStore(File(dir, "debug.log"))
        val layoutFile = File(dir, "dashboard_layout.json")
        val layoutStore = DashboardLayoutStore(layoutFile, logger)

        // 1) Pin an installed Android app directly onto the Launcher dashboard (`app_shortcut`)
        layoutStore.addWidget(
            DashboardWidget(
                id = "w-app-spotify",
                type = "app_shortcut",
                title = "Spotify",
                subtitle = "App öffnen",
                targetId = "com.spotify.music",
                shape = "circle_icon",
                borderStyle = "glass",
            ),
        )
        val html = DashHubHttpServer.renderDashboardHtml("v1.8 Hub", "", layoutStore.getLayout())
        assertTrue(html.contains("launchPinnedApp('com.spotify.music'"))

        // 2) Create a .zip snapshot, mutate local layout, then restore from .zip snapshot
        File(dir, "scripts.json").writeText("""[{"id":"s1","name":"KeepMe"}]""", Charsets.UTF_8)
        File(dir, "schedules.json").writeText("""[]""", Charsets.UTF_8)
        val backupMgr = NestHubBackupManager(
            defaultBackupDir = backupDir,
            appFilesDir = dir,
            logger = logger,
        )
        val snap = backupMgr.createWifiDeviceSnapshot(host = "127.0.0.1", eurekaPort = 1, httpsFallbackPort = 0)
        assertTrue(snap.success)
        assertTrue(snap.collectedItems.contains("custom_os/dashboard_layout.json"))

        // Mutate layout on disk, then restore from snapshot ZIP
        layoutStore.removeWidget("w-app-spotify")
        assertFalse(layoutStore.getLayout().widgets.any { it.id == "w-app-spotify" })

        val restoreRes = backupMgr.restoreFromZipSnapshot(File(snap.filePath))
        assertTrue(restoreRes.success)
        assertTrue(restoreRes.restoredItems.contains("dashboard_layout.json"))
        val restoredStore = DashboardLayoutStore(layoutFile, logger)
        assertTrue(restoredStore.getLayout().widgets.any { it.id == "w-app-spotify" && it.targetId == "com.spotify.music" })

        // 3) Automation Schedules: save, evaluate at matching minute (once-per-minute guard), & REST API
        val executedIds = mutableListOf<String>()
        val schedMgr = ScheduleManager(
            schedulesFile = File(dir, "schedules.json"),
            logger = logger,
            actionExecutor = { s ->
                executedIds.add("${s.id}:${s.actionType}:${s.actionTarget}")
                "OK:${s.actionType}"
            },
        )
        val morning = schedMgr.saveSchedule(
            AutomationSchedule(
                id = "sched-test-0730",
                name = "Morgen-Test",
                timeHHmm = "07:30",
                daysOfWeek = setOf(1, 2, 3, 4, 5, 6, 7),
                actionType = "switch_preset",
                actionTarget = "preset-media-cinema",
                enabled = true,
            ),
        )
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 7)
            set(java.util.Calendar.MINUTE, 30)
        }
        val firstRun = schedMgr.evaluateNow(cal)
        assertEquals(1, firstRun.size)
        assertEquals("sched-test-0730", firstRun[0].id)
        // Duplicate evaluation in the same minute must not re-fire
        assertEquals(0, schedMgr.evaluateNow(cal).size)

        val server = DashHubHttpServer(
            logger = logger,
            layoutStore = restoredStore,
            scheduleManager = schedMgr,
        )
        server.start(0)
        try {
            val base = "http://127.0.0.1:${server.boundPort}"
            val listArr = JSONArray(URL("$base/api/schedules").readText())
            assertTrue(listArr.length() >= 1)

            val runConn = (URL("$base/api/schedules/${morning.id}/run").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
            }
            runConn.outputStream.use { it.write(ByteArray(0)) }
            assertEquals(200, runConn.responseCode)
            val runJson = JSONObject(runConn.inputStream.bufferedReader().readText())
            assertEquals("OK:switch_preset", runJson.getString("lastResult"))
            assertTrue(executedIds.size == 2)

            // Verify v1.8 contextual tips exist
            assertTrue(HelpGuideCatalog.getTip("schedules").codeSnippet.contains("/api/schedules"))
            assertTrue(HelpGuideCatalog.getTip("snapshot_restore").codeSnippet.contains("dashboard_layout.json"))
        } finally {
            server.stop()
            schedMgr.stop()
            dir.deleteRecursively()
        }
    }

    @Test
    fun testV19RealStreamingRestoreCastMediaSmartHomeAndUpdater() {
        val dir = createTempDirectory("nesthub-v19-test").toFile()
        val backupDir = File(dir, "backups")
        val logger = DebugLogStore(File(dir, "debug.log"))

        // 1) Verified ZIP snapshot restore: valid restore + tamper SHA-256 rejection + invalid JSON rejection
        val layoutStore = DashboardLayoutStore(File(dir, "dashboard_layout.json"), logger)
        val presetMgr = LayoutPresetManager(File(dir, "layout_presets.json"), layoutStore, logger)
        val schedMgr = ScheduleManager(File(dir, "schedules.json"), logger) { "OK" }
        val aiMgr = AiAssistantManager(File(dir, "ai_config.json"), logger)
        val launcherMgr = DualLauncherManager(File(dir, "dual_launcher.json"), logger)
        val mediaCtrl = MediaStreamController(File(dir, "media_state.json"), logger)

        presetMgr.saveCurrentAsPreset("v1.9 Abend-Preset", "Verifiziert", "purple_ai")
        aiMgr.saveConfig(AiConfig(provider = "ollama", model = "qwen2.5:7b", avatarStyle = "assistant_face"))
        launcherMgr.updateSettings(showSoftwareNavBar = false)
        mediaCtrl.playStream("https://ice2.somafm.com/groovesalad-128-mp3", "SomaFM Test", openMiniPlayer = true)
        schedMgr.saveSchedule(
            AutomationSchedule(
                id = "sched-v19",
                name = "v1.9 Test-Plan",
                timeHHmm = "08:15",
                actionType = "switch_preset",
                actionTarget = "preset-default-hub",
                enabled = true,
            ),
        )

        val backupMgr = NestHubBackupManager(backupDir, dir, logger)
        val snap = backupMgr.createWifiDeviceSnapshot(host = "127.0.0.1", eurekaPort = 1, httpsFallbackPort = 0)
        assertTrue(snap.success)
        assertTrue(snap.collectedItems.contains("custom_os/media_state.json"))

        // Mutate all managers in memory and on disk
        aiMgr.saveConfig(AiConfig(provider = "ollama", model = "mutated", avatarStyle = "holo_core"))
        launcherMgr.updateSettings(showSoftwareNavBar = true)
        schedMgr.deleteSchedule("sched-v19")
        assertNull(schedMgr.getSchedule("sched-v19"))

        // Restore and reload ALL managers from disk (v1.9 fix)
        val restoreRes = backupMgr.restoreFromZipSnapshot(File(snap.filePath))
        assertTrue(restoreRes.success)
        assertTrue(restoreRes.restoredItems.contains("ai_config.json"))
        assertTrue(restoreRes.restoredItems.contains("schedules.json"))
        assertTrue(restoreRes.restoredItems.contains("dual_launcher.json"))
        assertTrue(restoreRes.restoredItems.contains("media_state.json"))

        aiMgr.reloadFromDisk()
        launcherMgr.reloadFromDisk()
        schedMgr.reloadFromDisk()
        presetMgr.reloadFromDisk()
        mediaCtrl.reloadFromDisk()

        assertEquals("assistant_face", aiMgr.getConfig().avatarStyle)
        assertEquals("qwen2.5:7b", aiMgr.getConfig().model)
        assertFalse(launcherMgr.getState().showSoftwareNavBar)
        assertNotNull(schedMgr.getSchedule("sched-v19"))

        // Tampered ZIP (SHA-256 mismatch) must be rejected cleanly
        val tamperedZip = File(dir, "tampered.zip")
        java.util.zip.ZipOutputStream(tamperedZip.outputStream()).use { zos ->
            zos.putNextEntry(java.util.zip.ZipEntry("manifest.json"))
            zos.write("""{"sha256ByEntry":{"custom_os/ai_config.json":"0000000000000000000000000000000000000000000000000000000000000000"}}""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(java.util.zip.ZipEntry("custom_os/ai_config.json"))
            zos.write("""{"provider":"ollama","model":"evil"}""".toByteArray())
            zos.closeEntry()
        }
        val tamperRes = backupMgr.restoreFromZipSnapshot(tamperedZip)
        assertFalse(tamperRes.success)
        assertTrue(tamperRes.detail.contains("SHA-256"))

        // 2) Cast V2 MEDIA_STATUS tracking
        val castClient = NestHubCastClient(logger)
        castClient.handleIncoming(
            NestHubCastClient.NS_RECEIVER,
            """{"type":"RECEIVER_STATUS","status":{"applications":[{"appId":"CC1AD845","displayName":"Default Media Receiver","transportId":"tr-media-1","sessionId":"sess-1"}]}}""",
        )
        castClient.handleIncoming(
            NestHubCastClient.NS_MEDIA,
            """{"type":"MEDIA_STATUS","status":[{"mediaSessionId":42,"playerState":"PLAYING","media":{"metadata":{"title":"DLF Live"}}}]}""",
        )
        val castSnap = castClient.getStatusSnapshot()
        assertEquals(42L, castSnap.mediaSessionId)
        assertEquals("PLAYING", castSnap.mediaPlayerState)
        assertEquals("DLF Live", castSnap.mediaTitle)

        // 3) Smart-Home: Home Assistant Bearer Auth header + offline marking on unreachable device
        var seenAuthHeader = ""
        val haServer = ServerSocket(0)
        val haThread = Thread {
            runCatching {
                haServer.accept().use { s ->
                    val reader = s.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            seenAuthHeader = line.substringAfter(":").trim()
                        }
                    }
                    val resp = """{"state":"on","temperature":22.5}"""
                    val out = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${resp.length}\r\n\r\n$resp"
                    s.getOutputStream().write(out.toByteArray())
                    s.getOutputStream().flush()
                }
            }
        }.apply { isDaemon = true; start() }

        val iotMgr = SmartHomeManager(File(dir, "iot.json"), File(dir, "iot_creds.json"), logger)
        iotMgr.saveCredentials(SmartHomeCredentials(homeAssistantToken = "ha-secret-token-19"))
        val haDev = iotMgr.saveDevice(
            SmartHomeDevice(
                id = "ha-lamp",
                name = "HA Wohnzimmer",
                provider = "http_iot",
                deviceType = "switch",
                endpointUrl = "http://127.0.0.1:${haServer.localPort}/api/states/light.living",
                remoteDeviceId = "light.living",
            ),
        )
        val syncedHa = iotMgr.refreshDeviceStatus(haDev.id)
        haThread.join(1500)
        runCatching { haServer.close() }
        assertEquals("Bearer ha-secret-token-19", seenAuthHeader)
        assertTrue(syncedHa.powerOn)
        assertEquals(22.5, syncedHa.currentTemp, 0.01)

        // Unreachable device must be marked offline = false
        val deadDev = iotMgr.saveDevice(
            SmartHomeDevice(
                id = "dead-iot",
                name = "Offline Plug",
                provider = "http_iot",
                deviceType = "switch",
                endpointUrl = "http://127.0.0.1:1/unreachable",
                online = true,
            ),
        )
        var threw = false
        try {
            iotMgr.executeAction(deadDev.id, "on")
        } catch (_: Exception) {
            threw = true
        }
        assertTrue(threw)
        assertFalse(iotMgr.getDevice(deadDev.id)!!.online)

        // 4) DashHub HTTP Range (206 Partial Content), CORS DELETE, /health revisions & v1.9 rendered UI
        val mediaFile = File(dir, "sample.mp4").apply { writeBytes("0123456789ABCDEFGHIJ".toByteArray(Charsets.US_ASCII)) }
        val dashServer = DashHubHttpServer(
            logger = logger,
            layoutStore = layoutStore,
            smartHomeManager = iotMgr,
            aiManager = aiMgr,
            dualLauncherManager = launcherMgr,
            mediaController = mediaCtrl,
            localMediaFileProvider = { token -> if (token == "vid19") mediaFile else null },
            scheduleManager = schedMgr,
            castClient = castClient,
        ).also { it.start(0) }

        try {
            val base = "http://127.0.0.1:${dashServer.boundPort}"

            // Partial Content Range request
            val rangeConn = (URL("$base/local-media/vid19").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=4-9")
            }
            assertEquals(206, rangeConn.responseCode)
            assertEquals("video/mp4", rangeConn.contentType)
            assertEquals("bytes", rangeConn.getHeaderField("Accept-Ranges"))
            assertEquals("bytes 4-9/20", rangeConn.getHeaderField("Content-Range"))
            assertEquals("456789", rangeConn.inputStream.bufferedReader().readText())

            // CORS preflight must include DELETE
            val optConn = (URL("$base/api/schedules/sched-v19").openConnection() as HttpURLConnection).apply {
                requestMethod = "OPTIONS"
            }
            assertEquals(204, optConn.responseCode)
            assertTrue(optConn.getHeaderField("Access-Control-Allow-Methods").orEmpty().contains("DELETE"))

            // /health exposes v1.9.1 and all revisions + showSoftwareNavBar
            val health = JSONObject(URL("$base/health").readText())
            assertEquals("1.9.1", health.getString("version"))
            assertEquals(false, health.getBoolean("showSoftwareNavBar"))
            assertTrue(health.getLong("iotRevision") >= 1L)
            assertEquals("PLAYING", health.getString("castMediaState"))

            // Rendered HTML includes v1.9 real App-Drawer fetch, 3D avatar styles, and softNavGroup
            val html = URL("$base/").readText()
            assertTrue(html.contains("softNavGroup"))
            assertTrue(html.contains("loadInstalledAppsForDrawer"))
            assertTrue(html.contains("style === 'cyber_orb'"))
            assertTrue(html.contains("style === 'assistant_face'"))
            assertTrue(html.contains("Dual-Launcher v1.9"))

            // 5) GitHubUpdater SemVer, SHA-256, release-body URL extraction & raw/main/releases fallback
            assertTrue(GitHubUpdater.compareSemVer("v1.9.1", "1.9.0") > 0)
            assertEquals(0, GitHubUpdater.compareSemVer("v1.9.1", "1.9.1"))
            assertTrue(GitHubUpdater.compareSemVer("v1.8.0", "1.9.1") < 0)
            assertEquals(
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                GitHubUpdater.parseSha256Hex("0123456789ABCDEF0123456789abcdef0123456789abcdef0123456789abcdef  app.apk\n"),
            )
            assertNull(GitHubUpdater.parseSha256Hex("not-a-hash"))

            val sampleBody = """
                - **APK:** [apk](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.9.1.apk)
                - **SHA-256:** [sha](https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.9.1.apk.sha256)
            """.trimIndent()
            assertEquals(
                "https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.9.1.apk",
                GitHubUpdater.extractUrlFromReleaseBody(sampleBody, ".apk"),
            )
            assertEquals(
                "https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.9.1.apk.sha256",
                GitHubUpdater.extractUrlFromReleaseBody(sampleBody, ".apk.sha256"),
            )
            assertEquals(
                "https://github.com/MikeBrot/nest-hub-custom-os/raw/main/releases/nest-hub-custom-os-v1.9.1.apk",
                GitHubUpdater.buildRawReleaseUrl("MikeBrot", "nest-hub-custom-os", "main", "v1.9.1", ".apk"),
            )
            assertNull(GitHubUpdater.buildRawReleaseUrl("MikeBrot", "nest-hub-custom-os", "main", "", ".apk"))
        } finally {
            dashServer.stop()
            schedMgr.stop()
            dir.deleteRecursively()
        }
    }
}



