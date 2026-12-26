package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.HttpURLConnection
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
}
