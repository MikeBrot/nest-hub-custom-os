package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Built-in multi-threaded LAN HTTP server serving the v1.9 Dynamic Launcher (1024x600),
 * Multi-Page Swipe navigation, On-Device Tile Editing, Settings Overlay, Web/Mini-Players,
 * HTTP Range local media streaming, Smart-Home (Tuya / eWeLink / Alexa / HTTP IoT) live controls,
 * and 3D Avatar AI Live Window.
 */
class DashHubHttpServer(
    private val logger: DebugLogStore,
    private val statsProvider: () -> JSONObject = { defaultStats() },
    private val layoutStore: DashboardLayoutStore? = null,
    private val scriptManager: ScriptManager? = null,
    private val mediaController: MediaStreamController? = null,
    private val smartHomeManager: SmartHomeManager? = null,
    private val aiManager: AiAssistantManager? = null,
    private val dualLauncherManager: DualLauncherManager? = null,
    private val presetManager: LayoutPresetManager? = null,
    private val appDrawerManager: LocalAppDrawerManager? = null,
    private val localMediaFileProvider: ((String) -> java.io.File?)? = null,
    private val scheduleManager: ScheduleManager? = null,
    private val castClient: NestHubCastClient? = null,
) {
    private val running = AtomicBoolean(false)
    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    @Volatile private var workers: ExecutorService? = null

    @Volatile var boundPort: Int = 8765
        private set
    @Volatile var title: String = "Nest Hub DashHub"
    @Volatile var iframeUrl: String = ""

    val isRunning: Boolean
        get() = running.get()

    val lanUrl: String
        get() = "http://${detectLanIpv4()}:$boundPort/"

    fun start(port: Int = 8765): String {
        if (running.get()) return lanUrl

        val ss = ServerSocket(port)
        ss.reuseAddress = true
        boundPort = ss.localPort
        serverSocket = ss
        workers = Executors.newCachedThreadPool()
        running.set(true)

        acceptThread = Thread({
            while (running.get()) {
                try {
                    val client = ss.accept()
                    workers?.execute { handleClient(client) }
                } catch (_: Exception) {
                    if (!running.get()) break
                }
            }
        }, "dashhub-http-accept").apply {
            isDaemon = true
            start()
        }

        val url = lanUrl
        logger.log("DashHub-Server v1.9.0 gestartet auf $url (Port: $boundPort).", "INFO", "DASHHUB")
        return url
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        workers?.shutdownNow()
        workers = null
        acceptThread = null
        logger.log("DashHub-Server gestoppt.", "INFO", "DASHHUB")
    }

    private fun readHttpLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (buf.size() == 0) null else buf.toString(Charsets.UTF_8.name())
            }
            if (b == '\n'.code) {
                val raw = buf.toString(Charsets.UTF_8.name())
                return raw.trimEnd('\r')
            }
            buf.write(b)
        }
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 30_000
            val input = BufferedInputStream(sock.getInputStream())
            val requestLine = readHttpLine(input) ?: return

            var contentLength = 0
            var rangeHeader: String? = null
            while (true) {
                val hdr = readHttpLine(input) ?: break
                if (hdr.isEmpty()) break
                val colon = hdr.indexOf(':')
                if (colon > 0) {
                    val key = hdr.substring(0, colon).trim().lowercase(Locale.US)
                    val value = hdr.substring(colon + 1).trim()
                    when (key) {
                        "content-length" -> contentLength = value.toIntOrNull()?.coerceIn(0, 1_048_576) ?: 0
                        "range" -> rangeHeader = value
                    }
                }
            }

            val bodyText = if (contentLength > 0) {
                val bodyBuf = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val read = input.read(bodyBuf, offset, contentLength - offset)
                    if (read <= 0) break
                    offset += read
                }
                String(bodyBuf, 0, offset, Charsets.UTF_8)
            } else {
                ""
            }

            val parts = requestLine.split(" ")
            val method = parts.getOrNull(0)?.uppercase(Locale.US) ?: "GET"
            val rawPath = parts.getOrNull(1) ?: "/"
            val path = rawPath.substringBefore("?")

            if (method == "OPTIONS") {
                val corsHdr = buildString {
                    append("HTTP/1.1 204 No Content\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Access-Control-Allow-Methods: GET, POST, DELETE, OPTIONS\r\n")
                    append("Access-Control-Allow-Headers: Content-Type, Range\r\n")
                    append("Connection: close\r\n\r\n")
                }
                sock.getOutputStream().write(corsHdr.toByteArray(Charsets.US_ASCII))
                sock.getOutputStream().flush()
                return
            }

            // Stream local media files with HTTP Range (206 Partial Content) support and constant memory
            if ((method == "GET" || method == "HEAD") && path.startsWith("/local-media/")) {
                val token = path.removePrefix("/local-media/").substringBefore("/").trim()
                val file = localMediaFileProvider?.invoke(token)
                if (file != null && file.exists() && file.isFile) {
                    streamLocalMediaFile(sock, file, rangeHeader, headOnly = (method == "HEAD"))
                    return
                }
            }

            val (status, contentType, bodyBytes) = routeRequest(method, path, bodyText)

            val responseHeader = buildString {
                append("HTTP/1.1 $status\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${bodyBytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }

            val out = sock.getOutputStream()
            out.write(responseHeader.toByteArray(Charsets.US_ASCII))
            if (method != "HEAD") {
                out.write(bodyBytes)
            }
            out.flush()
        }
    }

    private fun streamLocalMediaFile(
        sock: Socket,
        file: java.io.File,
        rangeHeader: String?,
        headOnly: Boolean,
    ) {
        val totalLen = file.length()
        val lower = file.name.lowercase(Locale.US)
        val mime = when {
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".gif") -> "image/gif"
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".webm") -> "video/webm"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".aac") -> "audio/aac"
            lower.endsWith(".ogg") -> "audio/ogg"
            lower.endsWith(".wav") -> "audio/wav"
            else -> "application/octet-stream"
        }

        var start = 0L
        var end = (totalLen - 1L).coerceAtLeast(0L)
        var partial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=", ignoreCase = true) && totalLen > 0L) {
            val spec = rangeHeader.substring(6).substringBefore(",").trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val startStr = spec.substring(0, dash).trim()
                val endStr = spec.substring(dash + 1).trim()
                val parsedStart = startStr.toLongOrNull()
                val parsedEnd = endStr.toLongOrNull()
                when {
                    parsedStart != null -> {
                        start = parsedStart
                        end = (parsedEnd ?: (totalLen - 1L)).coerceAtMost(totalLen - 1L)
                        partial = true
                    }
                    parsedEnd != null && parsedEnd > 0L -> {
                        val suffix = parsedEnd.coerceAtMost(totalLen)
                        start = totalLen - suffix
                        end = totalLen - 1L
                        partial = true
                    }
                }
            }
        }

        val out = sock.getOutputStream()
        if (partial && (start < 0L || start >= totalLen || start > end)) {
            val hdr = buildString {
                append("HTTP/1.1 416 Range Not Satisfiable\r\n")
                append("Content-Range: bytes */$totalLen\r\n")
                append("Content-Length: 0\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(hdr.toByteArray(Charsets.US_ASCII))
            out.flush()
            return
        }

        val contentLen = if (totalLen == 0L) 0L else (end - start + 1L)
        val statusLine = if (partial) "206 Partial Content" else "200 OK"
        val hdr = buildString {
            append("HTTP/1.1 $statusLine\r\n")
            append("Content-Type: $mime\r\n")
            append("Accept-Ranges: bytes\r\n")
            if (partial) {
                append("Content-Range: bytes $start-$end/$totalLen\r\n")
            }
            append("Content-Length: $contentLen\r\n")
            append("Cache-Control: no-store\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(hdr.toByteArray(Charsets.US_ASCII))
        if (!headOnly && contentLen > 0L) {
            java.io.RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                val buf = ByteArray(64 * 1024)
                var remaining = contentLen
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val n = raf.read(buf, 0, toRead)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    remaining -= n
                }
            }
        }
        out.flush()
    }

    private fun routeRequest(
        method: String,
        path: String,
        bodyText: String,
    ): Triple<String, String, ByteArray> {
        if (method == "GET" && (path == "/" || path == "/index.html")) {
            val layout = layoutStore?.getLayout() ?: DashboardLayoutConfig()
            val html = renderDashboardHtml(title, iframeUrl, layout)
            return Triple("200 OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
        }

        if (method == "GET" && path == "/editor") {
            val layout = layoutStore?.getLayout() ?: DashboardLayoutConfig()
            val html = renderVisualLandscapeEditorHtml(title, layout)
            return Triple("200 OK", "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
        }

        if (method == "GET" && path == "/api/stats") {
            return Triple(
                "200 OK",
                "application/json; charset=utf-8",
                statsProvider().toString().toByteArray(Charsets.UTF_8),
            )
        }

        if (method == "GET" && path == "/health") {
            val castSnap = castClient?.getStatusSnapshot()
            val launcherSt = dualLauncherManager?.getState()
            val payload = JSONObject()
                .put("status", "ok")
                .put("version", "1.9.1")
                .put("timestamp", System.currentTimeMillis() / 1000.0)
                .put("layoutRevision", layoutStore?.getLayout()?.revision ?: 1L)
                .put("mediaRevision", mediaController?.getState()?.revision ?: 1L)
                .put("aiRevision", aiManager?.getLiveState()?.revision ?: 1L)
                .put("iotRevision", smartHomeManager?.revision ?: 1L)
                .put("scriptsRevision", scriptManager?.revision ?: 1L)
                .put("launcherRevision", launcherSt?.revision ?: 1L)
                .put("launcherMode", launcherSt?.activeMode ?: DualLauncherState.MODE_CUSTOM_OS)
                .put("showSoftwareNavBar", launcherSt?.showSoftwareNavBar ?: true)
                .put("activeSchedules", scheduleManager?.listSchedules()?.count { it.enabled } ?: 0)
                .put("castConnected", castSnap?.connected ?: false)
                .put("castMediaState", castSnap?.mediaPlayerState ?: "IDLE")
                .toString()
            return Triple("200 OK", "application/json; charset=utf-8", payload.toByteArray(Charsets.UTF_8))
        }

        // ---- Cast V2 Media Session Control API (v1.9.0) ---------------------
        if (method == "POST" && path == "/api/cast/media") {
            val client = castClient
                ?: return jsonError("501 Not Implemented", "CastClient nicht aktiviert.")
            return try {
                val req = if (bodyText.isBlank()) JSONObject() else JSONObject(bodyText)
                when (req.optString("action", "status").lowercase(Locale.US)) {
                    "play" -> client.castMediaPlay()
                    "pause" -> client.castMediaPause()
                    "stop" -> client.castMediaStop()
                    "seek" -> client.castMediaSeek(req.optDouble("positionSeconds", 0.0))
                    else -> client.requestMediaStatus()
                }
                val snap = client.getStatusSnapshot()
                val res = JSONObject()
                    .put("connected", snap.connected)
                    .put("mediaSessionId", snap.mediaSessionId ?: JSONObject.NULL)
                    .put("mediaPlayerState", snap.mediaPlayerState)
                    .put("mediaTitle", snap.mediaTitle)
                Triple("200 OK", "application/json; charset=utf-8", res.toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("400 Bad Request", e.message ?: "Cast-Media-Befehl fehlgeschlagen.")
            }
        }

        // ---- Automation Schedules API (v1.8.0) ------------------------------
        if (method == "GET" && path == "/api/schedules") {
            val arr = scheduleManager?.toJsonArray() ?: JSONArray()
            return Triple("200 OK", "application/json; charset=utf-8", arr.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path == "/api/schedules") {
            val mgr = scheduleManager
                ?: return jsonError("501 Not Implemented", "ScheduleManager nicht aktiviert.")
            return try {
                val req = JSONObject(bodyText)
                val saved = mgr.saveSchedule(AutomationSchedule.fromJson(req))
                Triple("200 OK", "application/json; charset=utf-8", saved.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("400 Bad Request", e.message ?: "Zeitplan ungültig.")
            }
        }

        if (method == "POST" && path.startsWith("/api/schedules/") && path.endsWith("/run")) {
            val mgr = scheduleManager
                ?: return jsonError("501 Not Implemented", "ScheduleManager nicht aktiviert.")
            val schedId = path.removePrefix("/api/schedules/").removeSuffix("/run").trim('/')
            return try {
                val updated = mgr.executeNow(schedId)
                Triple("200 OK", "application/json; charset=utf-8", updated.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("404 Not Found", e.message ?: "Zeitplan nicht gefunden.")
            }
        }

        if (method == "DELETE" && path.startsWith("/api/schedules/")) {
            val mgr = scheduleManager
                ?: return jsonError("501 Not Implemented", "ScheduleManager nicht aktiviert.")
            val schedId = path.removePrefix("/api/schedules/").trim('/')
            val deleted = mgr.deleteSchedule(schedId)
            return Triple("200 OK", "application/json; charset=utf-8", JSONObject().put("deleted", deleted).toString().toByteArray(Charsets.UTF_8))
        }

        // ---- Dual-Launcher Mode & System Switcher API (v1.7.0) --------------
        if (method == "GET" && path == "/api/launcher/state") {
            val st = dualLauncherManager?.getState()?.toJson() ?: DualLauncherState().toJson()
            return Triple("200 OK", "application/json; charset=utf-8", st.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path == "/api/launcher/switch") {
            val mgr = dualLauncherManager
                ?: return jsonError("501 Not Implemented", "DualLauncherManager nicht aktiviert.")
            return try {
                val req = if (bodyText.isBlank()) JSONObject() else JSONObject(bodyText)
                val mode = req.optString("mode", DualLauncherState.MODE_CUSTOM_OS)
                val reason = req.optString("reason", "DashHub Web-API")
                val next = mgr.switchMode(mode, reason)
                Triple("200 OK", "application/json; charset=utf-8", next.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("400 Bad Request", e.message ?: "Launcher-Wechsel fehlgeschlagen.")
            }
        }

        if (method == "POST" && path == "/api/launcher/config") {
            val mgr = dualLauncherManager
                ?: return jsonError("501 Not Implemented", "DualLauncherManager nicht aktiviert.")
            return try {
                val req = JSONObject(bodyText)
                val next = mgr.updateSettings(
                    defaultLauncher = req.optString("defaultLauncher").takeIf { it.isNotBlank() },
                    chooserTimeoutSeconds = if (req.has("chooserTimeoutSeconds")) req.optInt("chooserTimeoutSeconds") else null,
                    showSoftwareNavBar = if (req.has("showSoftwareNavBar")) req.optBoolean("showSoftwareNavBar") else null,
                )
                Triple("200 OK", "application/json; charset=utf-8", next.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("400 Bad Request", e.message ?: "Konfigurationsfehler.")
            }
        }

        // ---- Layout Presets API (v1.7.0) ------------------------------------
        if (method == "GET" && path == "/api/presets") {
            val arr = presetManager?.toJsonArray() ?: JSONArray()
            return Triple("200 OK", "application/json; charset=utf-8", arr.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path == "/api/presets") {
            val mgr = presetManager
                ?: return jsonError("501 Not Implemented", "LayoutPresetManager nicht aktiviert.")
            return try {
                val req = JSONObject(bodyText)
                val saved = mgr.saveCurrentAsPreset(
                    name = req.optString("name", "Mein Preset"),
                    description = req.optString("description", ""),
                    colorScheme = req.optString("colorScheme", "dark_blue"),
                )
                Triple("200 OK", "application/json; charset=utf-8", saved.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("400 Bad Request", e.message ?: "Preset konnte nicht gespeichert werden.")
            }
        }

        if (method == "POST" && path.startsWith("/api/presets/") && path.endsWith("/load")) {
            val mgr = presetManager
                ?: return jsonError("501 Not Implemented", "LayoutPresetManager nicht aktiviert.")
            val presetId = path.removePrefix("/api/presets/").removeSuffix("/load").trim('/')
            return try {
                val applied = mgr.loadPreset(presetId)
                Triple("200 OK", "application/json; charset=utf-8", applied.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("404 Not Found", e.message ?: "Preset nicht gefunden.")
            }
        }

        if (method == "DELETE" && path.startsWith("/api/presets/")) {
            val mgr = presetManager
                ?: return jsonError("501 Not Implemented", "LayoutPresetManager nicht aktiviert.")
            val presetId = path.removePrefix("/api/presets/").trim('/')
            val deleted = mgr.deletePreset(presetId)
            return Triple("200 OK", "application/json; charset=utf-8", JSONObject().put("deleted", deleted).toString().toByteArray(Charsets.UTF_8))
        }

        // ---- Local App-Drawer API (v1.7.0) ----------------------------------
        if (method == "GET" && path == "/api/apps") {
            val arr = appDrawerManager?.toJsonArray() ?: JSONArray()
            return Triple("200 OK", "application/json; charset=utf-8", arr.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path == "/api/apps/launch") {
            val mgr = appDrawerManager
                ?: return jsonError("501 Not Implemented", "LocalAppDrawerManager nicht aktiviert.")
            return try {
                val req = JSONObject(bodyText)
                val pkg = req.optString("packageName", "").trim()
                val ok = mgr.launchApp(pkg)
                Triple("200 OK", "application/json; charset=utf-8", JSONObject().put("launched", ok).put("packageName", pkg).toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("400 Bad Request", e.message ?: "App-Start fehlgeschlagen.")
            }
        }

        // ---- Local File-Picker Media Stream Proxy (v1.7.0) ------------------
        if (method == "GET" && path.startsWith("/local-media/")) {
            val token = path.removePrefix("/local-media/").substringBefore("/").trim()
            val file = localMediaFileProvider?.invoke(token)
            if (file != null && file.exists() && file.isFile) {
                val lower = file.name.lowercase(Locale.US)
                val mime = when {
                    lower.endsWith(".png") -> "image/png"
                    lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
                    lower.endsWith(".webp") -> "image/webp"
                    lower.endsWith(".gif") -> "image/gif"
                    lower.endsWith(".mp4") -> "video/mp4"
                    lower.endsWith(".webm") -> "video/webm"
                    lower.endsWith(".mp3") -> "audio/mpeg"
                    lower.endsWith(".ogg") -> "audio/ogg"
                    else -> "application/octet-stream"
                }
                return Triple("200 OK", mime, file.readBytes())
            }
            return Triple("404 Not Found", "text/plain; charset=utf-8", "Local media not found".toByteArray(Charsets.UTF_8))
        }

        if (path == "/api/layout") {
            val store = layoutStore
                ?: return jsonError("501 Not Implemented", "LayoutStore nicht aktiviert.")
            return when (method) {
                "GET" -> Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    store.getLayout().toJson().toString().toByteArray(Charsets.UTF_8),
                )
                "POST" -> try {
                    val updated = store.replaceFromJson(bodyText)
                    Triple(
                        "200 OK",
                        "application/json; charset=utf-8",
                        updated.toJson().toString().toByteArray(Charsets.UTF_8),
                    )
                } catch (e: Exception) {
                    jsonError("400 Bad Request", "Ungültiges Layout-JSON: ${e.message}")
                }
                else -> jsonError("405 Method Not Allowed", "Nur GET/POST erlaubt.")
            }
        }

        // ---- Media & Mini-Player API ----------------------------------------
        if (path == "/api/media") {
            val mc = mediaController ?: MediaStreamController(
                java.io.File(System.getProperty("java.io.tmpdir"), "dashhub_media_tmp.json"),
                logger,
            )
            return when (method) {
                "GET" -> {
                    val json = mc.getState().toJson().put("presets", MediaStreamController.presetsJsonArray())
                    Triple("200 OK", "application/json; charset=utf-8", json.toString().toByteArray(Charsets.UTF_8))
                }
                "POST" -> try {
                    val req = if (bodyText.isBlank()) JSONObject() else JSONObject(bodyText)
                    val next = mc.handleControlJson(req)
                    val json = next.toJson().put("presets", MediaStreamController.presetsJsonArray())
                    Triple("200 OK", "application/json; charset=utf-8", json.toString().toByteArray(Charsets.UTF_8))
                } catch (e: Exception) {
                    jsonError("400 Bad Request", e.message ?: "Media-Steuerungsfehler")
                }
                else -> jsonError("405 Method Not Allowed", "Nur GET/POST erlaubt.")
            }
        }

        // ---- Smart-Home IoT API (Tuya / eWeLink / Alexa / HTTP IoT) ---------
        if (method == "GET" && path == "/api/iot/devices") {
            val arr = JSONArray()
            smartHomeManager?.listDevices()?.forEach { arr.put(it.toJson()) }
            return Triple("200 OK", "application/json; charset=utf-8", arr.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path == "/api/iot/discover") {
            val mgr = smartHomeManager
                ?: return jsonError("501 Not Implemented", "SmartHomeManager nicht aktiviert.")
            val found = mgr.discoverLanDevices()
            val arr = JSONArray()
            found.forEach { arr.put(it.toJson()) }
            return Triple("200 OK", "application/json; charset=utf-8", arr.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path.startsWith("/api/iot/devices/") && path.endsWith("/action")) {
            val mgr = smartHomeManager
                ?: return jsonError("501 Not Implemented", "SmartHomeManager nicht aktiviert.")
            val devId = path.removePrefix("/api/iot/devices/").removeSuffix("/action").trim('/')
            return try {
                val req = if (bodyText.isBlank()) JSONObject() else JSONObject(bodyText)
                val action = req.optString("action", "toggle")
                val value = if (req.has("value") && !req.isNull("value")) req.optDouble("value") else null
                val updated = mgr.executeAction(devId, action, value)
                Triple("200 OK", "application/json; charset=utf-8", updated.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: IllegalArgumentException) {
                jsonError("404 Not Found", e.message ?: "Gerät nicht gefunden.")
            } catch (e: Exception) {
                jsonError("502 Bad Gateway", e.message ?: "IoT-Befehl fehlgeschlagen.")
            }
        }

        if (method == "POST" && path.startsWith("/api/iot/devices/") && path.endsWith("/refresh")) {
            val mgr = smartHomeManager
                ?: return jsonError("501 Not Implemented", "SmartHomeManager nicht aktiviert.")
            val devId = path.removePrefix("/api/iot/devices/").removeSuffix("/refresh").trim('/')
            return try {
                val updated = mgr.refreshDeviceStatus(devId)
                Triple("200 OK", "application/json; charset=utf-8", updated.toJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("502 Bad Gateway", e.message ?: "Statusabfrage fehlgeschlagen.")
            }
        }

        // ---- Local AI & 3D Avatar API ---------------------------------------
        if (method == "GET" && path == "/api/ai/state") {
            val json = aiManager?.getStateJson() ?: JSONObject()
                .put("status", "idle")
                .put("avatarName", "Nexus KI")
                .put("avatarStyle", "holo_core")
                .put("lastAssistantReply", "KI-Modul bereit.")
                .put("revision", 1L)
            return Triple("200 OK", "application/json; charset=utf-8", json.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path == "/api/ai/chat") {
            val mgr = aiManager
                ?: return jsonError("501 Not Implemented", "AiAssistantManager nicht aktiviert.")
            return try {
                val req = JSONObject(bodyText)
                val prompt = req.optString("prompt", "").trim()
                mgr.sendPrompt(prompt)
                Triple("200 OK", "application/json; charset=utf-8", mgr.getStateJson().toString().toByteArray(Charsets.UTF_8))
            } catch (e: Exception) {
                jsonError("400 Bad Request", e.message ?: "KI-Anfrage fehlgeschlagen.")
            }
        }

        // ---- Scripts & Macros API -------------------------------------------
        if (method == "GET" && path == "/api/scripts") {
            val mgr = scriptManager
                ?: return jsonError("501 Not Implemented", "ScriptManager nicht aktiviert.")
            val arr = JSONArray()
            mgr.listScripts().forEach { arr.put(it.toJson()) }
            return Triple("200 OK", "application/json; charset=utf-8", arr.toString().toByteArray(Charsets.UTF_8))
        }

        if (method == "POST" && path.startsWith("/api/scripts/") && path.endsWith("/run")) {
            val mgr = scriptManager
                ?: return jsonError("501 Not Implemented", "ScriptManager nicht aktiviert.")
            val scriptId = path.removePrefix("/api/scripts/").removeSuffix("/run").trim('/')
            return try {
                val result = mgr.executeById(scriptId, sourceEvent = "dashhub_tile")
                Triple(
                    "200 OK",
                    "application/json; charset=utf-8",
                    result.toJson().toString().toByteArray(Charsets.UTF_8),
                )
            } catch (e: IllegalArgumentException) {
                jsonError("404 Not Found", e.message ?: "Skript nicht gefunden.")
            } catch (e: Exception) {
                jsonError("500 Internal Server Error", e.message ?: "Ausführungsfehler.")
            }
        }

        return Triple("404 Not Found", "text/plain; charset=utf-8", "Not Found".toByteArray(Charsets.UTF_8))
    }

    private fun jsonError(status: String, message: String): Triple<String, String, ByteArray> {
        val payload = JSONObject().put("error", message).toString()
        return Triple(status, "application/json; charset=utf-8", payload.toByteArray(Charsets.UTF_8))
    }

    companion object {
        fun detectLanIpv4(): String {
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return "127.0.0.1"
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress
                            if (!ip.isNullOrBlank()) return ip
                        }
                    }
                }
            } catch (_: Exception) {
            }
            return "127.0.0.1"
        }

        fun defaultStats(): JSONObject {
            val now = Date()
            val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)
            val dateFmt = SimpleDateFormat("EEEE, dd.MM.yyyy", Locale.GERMANY)
            val rt = Runtime.getRuntime()
            val usedMb = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024)
            val maxMb = rt.maxMemory() / (1024 * 1024)
            return JSONObject()
                .put("hostname", "Android DashHub")
                .put("os", "${System.getProperty("os.name") ?: "Android"} ${System.getProperty("os.version") ?: ""}".trim())
                .put("time", timeFmt.format(now))
                .put("date", dateFmt.format(now))
                .put("ram_used_mb", usedMb)
                .put("ram_total_mb", maxMb)
                .put("lan_ip", detectLanIpv4())
        }

        private fun escapeHtml(raw: String): String =
            raw.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")

        private fun escapeJsSingle(raw: String): String =
            raw.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")

        private fun safeColor(raw: String): String {
            val cleaned = raw.trim()
            return if (Regex("^#[0-9a-fA-F]{6}$").matches(cleaned)) cleaned else "#58A6FF"
        }

        /**
         * Renders the v1.6 Dynamic Launcher HTML for the Google Nest Hub (2nd Gen):
         * - Multi-Page Swipe (left/right pages, swipe up App Drawer, swipe down Settings Overlay)
         * - Direct On-Device Drag-and-Drop, Resize, Shape/Border customization
         * - Embedded & Floating Mini-Player (YouTube, YouTube Music, Webradio, HLS/MP3/MP4)
         * - Smart-Home tiles (Tuya, eWeLink, Alexa, HTTP IoT) with real-time state sync
         * - Universal Buttons & Interactive 3D Holographic AI Avatar Window
         */
        fun renderDashboardHtml(
            title: String,
            iframeUrl: String,
            layout: DashboardLayoutConfig = DashboardLayoutConfig(),
        ): String {
            val safeTitle = escapeHtml(title.ifBlank { "Nest Hub DashHub" })
            val safeIframe = escapeHtml(iframeUrl.trim())
            val portCols = layout.portraitColumns.coerceIn(1, 3)
            val landCols = layout.landscapeColumns.coerceIn(2, 4)
            val orientMode = escapeHtml(layout.orientationMode)
            val densityMode = escapeHtml(layout.densityMode)
            val refreshMs = layout.refreshSeconds.coerceIn(5, 300) * 1000
            val initialLayoutJson = layout.toJson().toString()

            val staticCardsFallback = layout.widgets.filter { it.enabled }.joinToString("\n") { w ->
                val span = w.colSpan.coerceIn(1, 4)
                val rspan = w.rowSpan.coerceIn(1, 3)
                val color = safeColor(w.accentColor)
                val wTitle = escapeHtml(w.title)
                val wSub = escapeHtml(w.subtitle)
                val wScript = escapeJsSingle(w.scriptId)
                val icon = escapeHtml(w.resolvedIcon())
                val actionHtml = when (w.type) {
                    "action_button" -> """<button class="action-btn" style="background:$color" onclick="runScript('$wScript', this)">▶ ${wSub.ifEmpty { "Skript ausführen" }}</button>"""
                    "app_shortcut" -> """<button class="action-btn" style="background:$color" onclick="launchPinnedApp('${escapeJsSingle(w.targetId)}', this)">📲 ${wSub.ifEmpty { "App öffnen" }}</button>"""
                    else -> """<div class="sub">$wSub</div>"""
                }
                """<section class="card shape-${w.shape} border-${w.borderStyle}" data-page="${w.page}" style="--span:$span; --rspan:$rspan; --accent:$color; opacity:${w.opacity}"><div class="label">$icon $wTitle</div>$actionHtml</section>"""
            }

            val mainArea = if (safeIframe.isNotEmpty()) {
                """<div class="iframe-wrap"><iframe src="$safeIframe" frameborder="0" allowfullscreen></iframe></div>"""
            } else {
                """
                <div id="pageBar" class="page-bar"></div>
                <main id="launcherGrid" class="grid">$staticCardsFallback</main>
                <div id="bottomDock" class="bottom-dock">
                  <span id="softNavGroup" style="display:inline-flex;gap:8px;align-items:center;">
                    <button class="dock-pill" onclick="softNavBack()" title="Zurück">◀</button>
                    <button class="dock-pill" style="background:#1f6feb;border-color:#58a6ff;color:#fff;font-weight:800;" onclick="openLauncherChooser()" title="Launcher-Wechsler">● Home</button>
                    <button class="dock-pill" onclick="toggleAppDrawer(true)" title="App-Drawer &amp; Übersicht">■ Apps</button>
                  </span>
                  <div id="pageDots" class="page-dots"></div>
                  <button class="dock-pill" onclick="toggleMiniPlayer(true)">🎵 Mini-Player</button>
                  <button class="dock-pill" onclick="toggleAvatarWindow()">🤖 KI-Avatar</button>
                </div>
                """.trimIndent()
            }

            return """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0,user-scalable=no"/>
<title>$safeTitle</title>
<style>
  :root{
    --bg:#080c14;--card:rgba(21,28,42,0.86);--border:#26344d;--text:#e6edf3;--muted:#8b949e;--accent:#58a6ff;--ok:#3fb950;--warn:#d29922;--err:#f85149;--purple:#a371f7;
    --cols-portrait:$portCols;--cols-landscape:$landCols;
    --cols:var(--cols-landscape);
    --pad:15px;--gap:13px;--clock-size:42px;--metric-size:23px;--label-size:11.5px;--min-card-h:138px;
  }
  body[data-density="compact"]{--pad:10px;--gap:9px;--clock-size:32px;--metric-size:19px;--min-card-h:108px;}
  body[data-density="comfortable"]{--pad:20px;--gap:17px;--clock-size:48px;--metric-size:26px;--min-card-h:162px;}
  body[data-glass="false"]{--card:#151c28;}

  /* Responsive Portrait & Landscape Breakpoints */
  @media (orientation: portrait) and (max-width: 599px) {
    body[data-orient-mode="auto"] {
      --cols: min(var(--cols-portrait), 2);
      --pad: 12px; --gap: 10px; --clock-size: 34px; --metric-size: 20px; --label-size: 11px; --min-card-h: 122px;
    }
  }
  @media (orientation: portrait) and (max-width: 399px) {
    body[data-orient-mode="auto"] { --cols: 1; }
  }
  @media (orientation: portrait) and (min-width: 600px) {
    body[data-orient-mode="auto"] {
      --cols: var(--cols-portrait);
      --pad: 16px; --gap: 14px; --clock-size: 40px; --metric-size: 24px; --label-size: 12px; --min-card-h: 150px;
    }
  }
  @media (orientation: landscape) and (max-width: 839px) {
    body[data-orient-mode="auto"] {
      --cols: min(var(--cols-landscape), 3);
      --pad: 10px; --gap: 10px; --clock-size: 32px; --metric-size: 19px; --label-size: 11px; --min-card-h: 110px;
    }
  }
  @media (orientation: landscape) and (min-width: 840px) {
    body[data-orient-mode="auto"] {
      --cols: var(--cols-landscape);
      --pad: 15px; --gap: 13px; --clock-size: 44px; --metric-size: 24px; --label-size: 12px; --min-card-h: 142px;
    }
  }
  body[data-orient-mode="portrait"] { --cols: var(--cols-portrait); }
  body[data-orient-mode="landscape"] { --cols: var(--cols-landscape); }

  @keyframes pulseLed {
    0%,100% { transform: scale(1); box-shadow: 0 0 0 0 rgba(63,185,80,0.65); }
    50% { transform: scale(1.18); box-shadow: 0 0 10px 3px rgba(63,185,80,0.28); }
  }
  @keyframes eqBounce {
    0%,100% { height: 5px; }
    50% { height: 18px; }
  }
  @keyframes cardFadeIn {
    from { opacity: 0; transform: translateY(6px); }
    to { opacity: 1; transform: translateY(0); }
  }

  *{box-sizing:border-box;margin:0;padding:0;}
  body{
    background: radial-gradient(circle at 18% 12%, #132038 0%, #080c14 60%);
    color:var(--text);font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;
    width:100vw;height:100vh;overflow:hidden;display:flex;flex-direction:column;
  }
  header{
    display:flex;justify-content:space-between;align-items:center;padding:9px 18px;
    border-bottom:1px solid var(--border);background:rgba(13,18,28,0.88);backdrop-filter:blur(12px);gap:10px;z-index:20;
  }
  .hdr-left{display:flex;align-items:center;gap:10px;min-width:0;}
  .live-dot{width:9px;height:9px;border-radius:50%;background:var(--ok);animation:pulseLed 2.2s infinite;flex-shrink:0;}
  body[data-anim="false"] .live-dot{animation:none;}
  header h1{font-size:18px;font-weight:700;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
  .badges{display:flex;align-items:center;gap:7px;flex-shrink:0;}
  .badge{font-size:11px;color:var(--ok);background:rgba(63,185,80,.13);border:1px solid rgba(63,185,80,.35);padding:4px 9px;border-radius:999px;}
  .badge-orient{font-size:11px;color:var(--accent);background:rgba(88,166,255,.12);border:1px solid rgba(88,166,255,.35);padding:4px 9px;border-radius:999px;}
  .hdr-btn{
    background:#1b2434;color:var(--text);border:1px solid var(--border);border-radius:9px;
    padding:6px 11px;font-size:12px;font-weight:600;cursor:pointer;display:inline-flex;align-items:center;gap:5px;
  }
  .hdr-btn.active{background:#1f6feb;border-color:#58a6ff;color:#fff;}

  .page-bar{display:flex;align-items:center;gap:6px;padding:6px 18px 0;overflow-x:auto;}
  .page-tab{
    background:rgba(25,33,48,.75);color:var(--muted);border:1px solid var(--border);
    border-radius:999px;padding:4px 13px;font-size:12px;font-weight:600;cursor:pointer;white-space:nowrap;
  }
  .page-tab.active{background:rgba(88,166,255,.2);color:var(--accent);border-color:var(--accent);}

  .grid{
    flex:1;display:grid;grid-template-columns:repeat(var(--cols), minmax(0, 1fr));
    grid-auto-flow:dense;gap:var(--gap);padding:10px 18px;overflow-y:auto;align-content:start;
  }
  .card{
    background:var(--card);backdrop-filter:blur(14px);-webkit-backdrop-filter:blur(14px);
    border:1px solid var(--border);border-top:3px solid var(--accent, #58a6ff);
    padding:var(--pad);display:flex;flex-direction:column;justify-content:space-between;gap:8px;
    min-height:var(--min-card-h);position:relative;
    grid-column:span min(var(--span, 1), var(--cols));grid-row:span var(--rspan, 1);
    transition:transform .18s ease, box-shadow .18s ease, border-color .18s ease;
    animation:cardFadeIn .24s ease;
  }
  body[data-glass="false"] .card{backdrop-filter:none;-webkit-backdrop-filter:none;}
  body[data-anim="false"] .card{animation:none;transition:none;}

  /* Tile Shapes */
  .card.shape-rounded{border-radius:16px;}
  .card.shape-rect{border-radius:4px;}
  .card.shape-pill{border-radius:34px;padding-left:20px;padding-right:20px;}
  .card.shape-circle_icon{
    border-radius:28px;align-items:center;text-align:center;justify-content:center;
  }
  .card.shape-circle_icon .icon-orb{
    width:58px;height:58px;border-radius:50%;display:flex;align-items:center;justify-content:center;
    font-size:27px;background:rgba(88,166,255,.16);border:2px solid var(--accent, #58a6ff);margin-bottom:4px;
  }

  /* Customizable Borders */
  .card.border-glow{box-shadow:0 0 18px -2px var(--accent, #58a6ff), inset 0 0 10px -6px var(--accent, #58a6ff);border-color:var(--accent, #58a6ff);}
  .card.border-dashed{border-style:dashed;border-width:2px;}
  .card.border-glass{background:rgba(28,39,59,0.52);border:1px solid rgba(255,255,255,0.16);box-shadow:0 8px 24px rgba(0,0,0,0.32);}
  .card.border-none{border-color:transparent;border-top-color:transparent;background:rgba(21,28,42,0.45);}

  .card.dragging{opacity:.42 !important;transform:scale(.96);border:2px dashed var(--accent) !important;}
  .card.drop-over{box-shadow:0 0 0 3px var(--ok) !important;}

  .label-row{display:flex;align-items:center;justify-content:space-between;gap:6px;width:100%;}
  .label{font-size:var(--label-size);color:var(--muted);letter-spacing:.8px;font-weight:700;text-transform:uppercase;display:flex;align-items:center;gap:6px;}
  .status-chip{font-size:10px;padding:2px 7px;border-radius:999px;background:rgba(63,185,80,.15);color:var(--ok);font-weight:700;}
  .status-chip.off{background:rgba(139,148,158,.16);color:var(--muted);}
  .clock{font-size:var(--clock-size);font-weight:800;font-variant-numeric:tabular-nums;line-height:1.08;}
  .metric{font-size:var(--metric-size);font-weight:700;word-break:break-word;}
  .note-text{font-size:16px;font-weight:500;line-height:1.35;white-space:pre-wrap;}
  .sub{font-size:12.5px;color:var(--muted);}
  .tile-frame{width:100%;flex:1;min-height:125px;border-radius:10px;background:#05070b;border:none;}
  .action-btn{
    border:none;color:#080c14;font-weight:800;font-size:14.5px;padding:11px 15px;min-height:46px;
    border-radius:12px;cursor:pointer;display:inline-flex;align-items:center;justify-content:center;gap:7px;width:100%;
  }
  .action-btn:active{transform:scale(.98);opacity:.9;}

  /* IoT Controls inside Tiles */
  .iot-controls{display:flex;flex-direction:column;gap:7px;width:100%;}
  .iot-row{display:flex;align-items:center;justify-content:space-between;gap:8px;}
  .iot-toggle{
    padding:8px 14px;border-radius:10px;border:1px solid var(--border);font-weight:700;font-size:13px;cursor:pointer;
    background:#1f2736;color:var(--text);min-width:86px;
  }
  .iot-toggle.on{background:var(--ok);color:#07110a;border-color:var(--ok);}
  .iot-slider{width:100%;accent-color:var(--accent);}
  .temp-btn{background:#1f2736;color:var(--text);border:1px solid var(--border);border-radius:8px;width:36px;height:36px;font-size:17px;font-weight:700;cursor:pointer;}

  /* On-Device Edit Toolbar on Tiles */
  .edit-bar{
    display:none;flex-wrap:wrap;gap:4px;padding-top:6px;border-top:1px dashed rgba(255,255,255,.14);width:100%;
  }
  body.edit-mode .edit-bar{display:flex;}
  body.edit-mode .card{cursor:grab;touch-action:none;}
  .ebtn{background:#1d2636;color:var(--text);border:1px solid #33415c;border-radius:6px;padding:3px 7px;font-size:10.5px;font-weight:700;cursor:pointer;}
  .ebtn.del{color:var(--err);}

  /* Bottom Dock & Equalizer */
  .bottom-dock{
    display:flex;align-items:center;justify-content:space-between;padding:7px 18px;
    background:rgba(12,17,27,0.9);border-top:1px solid var(--border);backdrop-filter:blur(12px);gap:10px;z-index:20;
  }
  .dock-pill{
    background:#192232;color:var(--text);border:1px solid var(--border);border-radius:999px;
    padding:5px 13px;font-size:12px;font-weight:600;cursor:pointer;
  }
  .page-dots{display:flex;align-items:center;gap:7px;}
  .pdot{width:9px;height:9px;border-radius:999px;background:#33415c;cursor:pointer;transition:width .2s,background .2s;}
  .pdot.active{width:24px;background:var(--accent);}
  .eq{display:inline-flex;align-items:flex-end;gap:2px;height:18px;}
  .eq span{width:3px;background:var(--ok);border-radius:2px;animation:eqBounce .8s infinite ease-in-out;}
  .eq span:nth-child(2){animation-delay:.2s;}
  .eq span:nth-child(3){animation-delay:.4s;}

  /* Overlays: Settings Menu, App Drawer, Floating Mini-Player, Floating 3D AI Avatar */
  .overlay-backdrop{
    position:fixed;inset:0;background:rgba(4,7,13,0.72);backdrop-filter:blur(10px);
    display:none;align-items:center;justify-content:center;z-index:60;padding:18px;
  }
  .overlay-backdrop.open{display:flex;}
  .overlay-panel{
    width:100%;max-width:760px;max-height:88vh;overflow-y:auto;background:#121926;
    border:1px solid #2e3e5c;border-radius:20px;padding:18px;display:flex;flex-direction:column;gap:12px;
    box-shadow:0 20px 50px rgba(0,0,0,.65);
  }
  .ov-hdr{display:flex;justify-content:space-between;align-items:center;border-bottom:1px solid var(--border);padding-bottom:10px;}
  .ov-close{background:#232d40;color:var(--text);border:1px solid var(--border);border-radius:10px;padding:6px 12px;font-size:14px;font-weight:800;cursor:pointer;}
  .ov-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:10px;}
  .ov-box{background:#182132;border:1px solid var(--border);border-radius:12px;padding:11px;display:flex;flex-direction:column;gap:7px;}
  .ov-box label{font-size:11px;color:var(--muted);font-weight:700;text-transform:uppercase;}
  .ov-input,.ov-select{background:#0d131f;color:var(--text);border:1px solid var(--border);border-radius:8px;padding:8px 10px;font-size:13px;width:100%;}

  /* Floating Mini-Player Window */
  .mini-player{
    position:fixed;right:18px;bottom:54px;width:350px;max-width:calc(100vw - 36px);
    background:rgba(17,24,38,0.95);backdrop-filter:blur(16px);border:1px solid var(--accent);
    border-radius:16px;padding:10px;z-index:45;display:none;flex-direction:column;gap:8px;
    box-shadow:0 14px 36px rgba(0,0,0,.65);
  }
  .mini-player.open{display:flex;}
  .mp-hdr{display:flex;align-items:center;justify-content:space-between;gap:6px;cursor:move;}
  .mp-title{font-size:12.5px;font-weight:700;color:var(--accent);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
  .mp-media-box iframe{width:100%;height:175px;border:none;border-radius:10px;background:#000;}
  .mp-media-box audio,.mp-media-box video{width:100%;border-radius:10px;}

  /* Floating 3D Avatar & AI Live Window */
  .avatar-win{
    position:fixed;left:18px;bottom:54px;width:340px;max-width:calc(100vw - 36px);
    background:rgba(16,22,36,0.95);backdrop-filter:blur(16px);border:1px solid var(--purple);
    border-radius:18px;padding:12px;z-index:46;display:none;flex-direction:column;gap:8px;
    box-shadow:0 14px 38px rgba(0,0,0,.68);
  }
  .avatar-win.open{display:flex;}
  .avatar-canvas{width:100%;height:135px;background:radial-gradient(circle,#1c1436 0%,#090d16 75%);border-radius:12px;border:1px solid rgba(163,113,247,.35);}
  .ai-reply{font-size:12px;color:var(--text);max-height:84px;overflow-y:auto;background:#0c111b;padding:8px;border-radius:8px;line-height:1.35;}
  .ai-input-row{display:flex;gap:5px;}
  .iframe-wrap{flex:1;width:100%;height:100%;}
  .iframe-wrap iframe{width:100%;height:100%;border:none;}
</style></head>
<body data-orient-mode="$orientMode" data-density="$densityMode" data-glass="${layout.glassmorphismEnabled}" data-anim="${layout.animationsEnabled}">
<header id="topHeader">
  <div class="hdr-left">
    <span class="live-dot"></span>
    <h1>$safeTitle</h1>
  </div>
  <div class="badges">
    <div id="orient-badge" class="badge-orient">NEST-HUB</div>
    <button id="btnEditToggle" class="hdr-btn" onclick="toggleEditMode()">✎ Bearbeiten</button>
    <button class="hdr-btn" onclick="toggleSettingsOverlay(true)">⚙ Menü</button>
    <div class="badge" id="revBadge">REV ${layout.revision}</div>
  </div>
</header>

$mainArea

<!-- Floating Mini-Player (YouTube / YouTube Music / Webradio / IP Streams) -->
<aside id="miniPlayer" class="mini-player">
  <div class="mp-hdr" id="mpDragHandle">
    <div style="display:flex;align-items:center;gap:6px;min-width:0;">
      <div class="eq" id="mpEq"><span></span><span></span><span></span></div>
      <span class="mp-title" id="mpTitle">Web-Player</span>
    </div>
    <div style="display:flex;gap:4px;">
      <button class="ebtn" onclick="mediaControl('toggle')">⏯</button>
      <button class="ebtn del" onclick="mediaControl('close_mini')">✕</button>
    </div>
  </div>
  <div id="mpBody" class="mp-media-box"></div>
  <div style="display:flex;gap:5px;">
    <select id="mpPreset" class="ov-select" style="font-size:11.5px;padding:5px;" onchange="if(this.value) playMediaUrl(this.value)"></select>
  </div>
  <div style="display:flex;gap:5px;">
    <input id="mpUrlInput" class="ov-input" style="font-size:11.5px;padding:5px 8px;" placeholder="Stream / YouTube / Radio URL..."/>
    <button class="ebtn" style="padding:5px 10px;background:#1f6feb;color:#fff;" onclick="playMediaUrl(document.getElementById('mpUrlInput').value)">▶</button>
  </div>
</aside>

<!-- Floating Interactive 3D Avatar & Local AI Assistant Window -->
<aside id="avatarWin" class="avatar-win">
  <div class="mp-hdr">
    <span class="mp-title" id="avTitle" style="color:#c297ff;">🤖 Nexus KI · 3D-Avatar</span>
    <div style="display:flex;gap:4px;">
      <span id="avStateBadge" class="status-chip">Bereit</span>
      <button class="ebtn del" onclick="toggleAvatarWindow(false)">✕</button>
    </div>
  </div>
  <canvas id="avatarCanvas" class="avatar-canvas" width="320" height="135"></canvas>
  <div id="aiReplyBox" class="ai-reply">Hallo! Tippe einen Befehl ein oder nutze das Mikrofon.</div>
  <div class="ai-input-row">
    <input id="aiPromptInput" class="ov-input" style="font-size:12px;padding:6px 9px;" placeholder="Frage oder Befehl an lokale KI..." onkeydown="if(event.key==='Enter')sendAiChat()"/>
    <button class="ebtn" style="padding:6px 9px;" onclick="startVoiceInput()" title="Spracheingabe">🎤</button>
    <button class="ebtn" style="padding:6px 11px;background:#8957e5;color:#fff;" onclick="sendAiChat()">➤</button>
  </div>
</aside>

<!-- Local On-Screen Settings & Configuration Overlay -->
<div id="settingsOverlay" class="overlay-backdrop">
  <div class="overlay-panel">
    <div class="ov-hdr">
      <h3>⚙ Lokales Nest Hub Einstellungs- &amp; Launcher-Menü</h3>
      <button class="ov-close" onclick="toggleSettingsOverlay(false)">✕ Schließen</button>
    </div>
    <div class="ov-grid">
      <div class="ov-box">
        <label>Layout &amp; Spalten (Querformat)</label>
        <div style="display:flex;gap:6px;">
          <button class="hdr-btn" onclick="quickSetCols(2)">2 Spalten</button>
          <button class="hdr-btn" onclick="quickSetCols(3)">3 Spalten</button>
          <button class="hdr-btn" onclick="quickSetCols(4)">4 Spalten</button>
        </div>
        <label style="margin-top:4px;">UI-Dichte</label>
        <select id="ovDensity" class="ov-select" onchange="quickSetDensity(this.value)">
          <option value="compact">Kompakt</option>
          <option value="auto">Automatisch (Optimal)</option>
          <option value="comfortable">Komfortabel (Groß)</option>
        </select>
      </div>
      <div class="ov-box">
        <label>Direkt-Interaktion &amp; Effekte</label>
        <button class="hdr-btn" onclick="toggleEditMode();toggleSettingsOverlay(false)">✎ Kacheln direkt auf Display verschieben</button>
        <div style="display:flex;gap:8px;margin-top:4px;">
          <button class="hdr-btn" onclick="toggleGlassEffect()">✨ Glas-Effekt</button>
          <button class="hdr-btn" onclick="toggleAnimEffect()">🎞 Animationen</button>
        </div>
      </div>
      <div class="ov-box">
        <label>Dashboard-Seiten (Swipe Links/Rechts)</label>
        <div style="display:flex;gap:6px;">
          <input id="ovNewPage" class="ov-input" placeholder="Name neuer Seite..."/>
          <button class="hdr-btn active" onclick="addNewPageFromOverlay()">+ Seite</button>
        </div>
        <label style="margin-top:4px;">Kachel auf aktuelle Seite legen</label>
        <div style="display:flex;gap:6px;">
          <select id="ovQuickTileType" class="ov-select">
            <option value="note">Notiz</option>
            <option value="media_player">Web-Player</option>
            <option value="iot_device">Smart-Home Gerät</option>
            <option value="ai_avatar">3D KI-Avatar</option>
            <option value="universal_button">Universal-Button</option>
            <option value="clock">Uhrzeit</option>
          </select>
          <button class="hdr-btn active" onclick="quickAddTileFromOverlay()">+ Kachel</button>
        </div>
      </div>
    </div>
  </div>
</div>

<!-- Swipe-Up App & Quick-Launch Drawer -->
<div id="appDrawerOverlay" class="overlay-backdrop">
  <div class="overlay-panel">
    <div class="ov-hdr">
      <h3>▲ App-Auszug · Installierte Apps · Streams · Makros</h3>
      <button class="ov-close" onclick="toggleAppDrawer(false)">✕ Schließen</button>
    </div>
    <div class="ov-grid" id="drawerContent"></div>
  </div>
</div>

<!-- Dual-Launcher System Chooser Overlay (Nest Hub Original vs. Custom OS) -->
<div id="launcherChooserOverlay" class="overlay-backdrop">
  <div class="overlay-panel" style="max-width:520px;">
    <div class="ov-hdr">
      <h3>● Launcher-Auswahl (Dual-Launcher v1.9)</h3>
      <button class="ov-close" onclick="closeLauncherChooser()">✕ Schließen</button>
    </div>
    <p style="font-size:12.5px;color:var(--muted);margin-bottom:12px;">Wähle nahtlos ohne App-Neustart zwischen dem originalen Google Nest Hub Interface und dem Nest Hub Custom OS:</p>
    <div style="display:flex;flex-direction:column;gap:10px;">
      <button class="action-btn" style="background:#58a6ff;" onclick="switchDualLauncher('custom_os')">🚀 Nest Hub Custom OS (Aktiv bleiben / Starten)</button>
      <button class="action-btn" style="background:#3fb950;" onclick="switchDualLauncher('nest_hub_original')">🏠 Nest Hub Original (Zurück zur Google Oberfläche)</button>
    </div>
    <div id="launcherSwitchStatus" style="font-size:11.5px;color:var(--muted);margin-top:10px;text-align:center;">Bereit</div>
  </div>
</div>

<script>
let layout = $initialLayoutJson;
let stats = {};
let iotDevices = [];
let scriptsList = [];
let installedApps = [];
let installedAppsLoaded = false;
let launcherState = {revision:0, activeMode:'custom_os', showSoftwareNavBar:true};
let lastRevs = {layout:layout.revision||0, media:0, ai:0, iot:0, scripts:0, launcher:0};
let mediaState = {revision:0};
let aiState = {revision:0, status:'idle', avatarStyle:'holo_core'};
let editMode = false;
let activeMediaRenderedKey = '';
let lastSpokenAiRev = 0;

function updateOrientBadge(){
  const el = document.getElementById('orient-badge');
  if(!el) return;
  const isLand = window.innerWidth >= window.innerHeight;
  const mode = document.body.getAttribute('data-orient-mode') || 'auto';
  const bp = isLand ? (window.innerWidth >= 840 ? 'NEST-HUB-LAND' : 'COMPACT-LAND')
                    : (window.innerWidth >= 600 ? 'TABLET-PORT' : 'COMPACT-PORT');
  el.textContent = bp + ' · ' + window.innerWidth + '×' + window.innerHeight + ' (' + mode + ')';
}

function esc(s){
  return String(s==null?'':s).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}

function resolveIcon(w){
  if(w.icon) return w.icon;
  const map = {clock:'🕒',host_info:'📱',network:'📡',memory:'🧠',battery:'🔋',status:'✨',note:'📝',iframe:'🌐',action_button:'⚡',media_player:'🎵',iot_device:'🏠',ai_avatar:'🤖',universal_button:'🎛️',app_shortcut:'📲'};
  return map[w.type] || '▣';
}

function renderLauncher(){
  const grid = document.getElementById('launcherGrid');
  if(!grid) return;
  document.body.setAttribute('data-density', layout.densityMode || 'auto');
  document.body.setAttribute('data-orient-mode', layout.orientationMode || 'auto');
  document.body.setAttribute('data-glass', String(layout.glassmorphismEnabled !== false));
  document.body.setAttribute('data-anim', String(layout.animationsEnabled !== false));
  document.body.style.setProperty('--cols-portrait', layout.portraitColumns || 2);
  document.body.style.setProperty('--cols-landscape', layout.landscapeColumns || layout.columns || 3);
  document.getElementById('revBadge').textContent = 'REV ' + (layout.revision || 1);
  const ovD = document.getElementById('ovDensity');
  if(ovD) ovD.value = layout.densityMode || 'auto';

  const pages = (layout.pages && layout.pages.length) ? layout.pages : ['Hauptseite'];
  const curPage = Math.max(0, Math.min(pages.length - 1, layout.activePage || 0));

  // Render Page Tabs & Dots
  const pageBar = document.getElementById('pageBar');
  const pageDots = document.getElementById('pageDots');
  if(pageBar){
    pageBar.innerHTML = pages.map((p, idx) =>
      '<button class="page-tab ' + (idx===curPage?'active':'') + '" onclick="switchPage(' + idx + ')">' + esc(p) + '</button>'
    ).join('');
  }
  if(pageDots){
    pageDots.innerHTML = pages.map((_, idx) =>
      '<span class="pdot ' + (idx===curPage?'active':'') + '" onclick="switchPage(' + idx + ')"></span>'
    ).join('');
  }

  grid.innerHTML = '';
  layout.widgets.forEach((w, idx) => {
    if(w.enabled === false && !editMode) return;
    const wPage = w.page || 0;
    if(wPage !== curPage && pages.length > 1) return;

    const card = document.createElement('section');
    const shape = w.shape || 'rounded';
    const border = w.borderStyle || 'solid';
    const color = w.accentColor || '#58A6FF';
    card.className = 'card shape-' + shape + ' border-' + border;
    card.dataset.index = String(idx);
    card.style.setProperty('--span', w.colSpan || 1);
    card.style.setProperty('--rspan', w.rowSpan || 1);
    card.style.setProperty('--accent', color);
    card.style.opacity = String(w.enabled === false ? 0.42 : (w.opacity || 1.0));

    card.innerHTML = buildWidgetInnerHtml(w, idx, color, shape) + buildEditToolbarHtml(w, idx);
    if(editMode){
      attachOnDeviceDrag(card, idx);
    }
    grid.appendChild(card);
  });

  if(layout.floatingAvatarOpen){
    document.getElementById('avatarWin').classList.add('open');
  }
  bindLiveStatsToDom();
}

function buildWidgetInnerHtml(w, idx, color, shape){
  const ic = esc(resolveIcon(w));
  const title = esc(w.title);
  const sub = esc(w.subtitle || '');

  if(shape === 'circle_icon' && (w.type === 'universal_button' || w.type === 'action_button' || w.type === 'note')){
    return '<div class="icon-orb" onclick="triggerTilePrimary(' + idx + ')" style="cursor:pointer;border-color:' + color + '">' + ic + '</div>' +
           '<div class="label" style="justify-content:center">' + title + '</div>' +
           (sub ? '<div class="sub">' + sub + '</div>' : '');
  }

  const hdr = '<div class="label-row"><div class="label"><span>' + ic + '</span><span>' + title + '</span></div></div>';
  switch(w.type){
    case 'clock':
      return hdr + '<div class="clock" data-bind="clock" style="color:' + color + '">--:--:--</div><div class="sub" data-bind="date">Lädt...</div>';
    case 'host_info':
      return hdr + '<div class="metric" data-bind="hostname" style="color:' + color + '">--</div><div class="sub" data-bind="os">--</div>';
    case 'network':
      return hdr + '<div class="metric" data-bind="lan" style="color:' + color + '">--</div><div class="sub">' + (sub || 'DashHub Server') + '</div>';
    case 'memory':
      return hdr + '<div class="metric" data-bind="ram" style="color:' + color + '">--</div><div class="sub">' + (sub || 'Live /api/stats') + '</div>';
    case 'battery':
      return hdr + '<div class="metric" data-bind="battery" style="color:' + color + '">--</div><div class="sub">' + (sub || 'Android Host') + '</div>';
    case 'status':
      return hdr + '<div class="metric" style="color:' + color + '">Launcher v1.9</div><div class="sub">' + (sub || 'Swipe · Player · IoT · KI') + '</div>';
    case 'iframe':
      return hdr + '<iframe class="tile-frame" src="' + esc(w.url) + '" allowfullscreen></iframe>';
    case 'media_player':
      return buildMediaTileHtml(w, hdr, color);
    case 'iot_device':
      return buildIotTileHtml(w, ic, title, color);
    case 'ai_avatar':
      return hdr +
        '<div style="font-size:12px;color:#c297ff;" id="tileAiReply">' + esc(aiState.lastAssistantReply || 'KI-Assistent bereit.') + '</div>' +
        '<div style="display:flex;gap:5px;">' +
          '<button class="action-btn" style="background:' + color + ';min-height:38px;padding:7px;" onclick="toggleAvatarWindow(true)">🤖 3D-Avatar Live-Fenster öffnen</button>' +
        '</div>';
    case 'universal_button':
      return hdr +
        '<button class="action-btn" style="background:' + color + '" onclick="triggerUniversalTile(' + idx + ')">' +
        ic + ' ' + (sub || 'Ausführen') + '</button>' +
        '<div class="sub">Modus: ' + esc(w.actionType || 'script') + '</div>';
    case 'action_button':
      return hdr +
        '<button class="action-btn" style="background:' + color + '" onclick="runScript(\'' + esc(w.scriptId) + '\', this)">▶ ' + (sub || 'Skript ausführen') + '</button>' +
        '<div class="sub" id="st-' + esc(w.scriptId) + '">Bereit</div>';
    case 'app_shortcut':
      return hdr +
        '<button class="action-btn" style="background:' + color + '" onclick="launchPinnedApp(\'' + esc(w.targetId) + '\', this)">📲 ' + (sub || 'App öffnen') + '</button>' +
        '<div class="sub">' + esc(w.targetId || 'Android App') + '</div>';
    default:
      return hdr + '<div class="note-text" style="color:' + color + '">' + (sub || 'Notiz') + '</div>';
  }
}

function buildMediaTileHtml(w, hdr, color){
  const streamUrl = w.url || mediaState.rawUrl || 'https://ice2.somafm.com/groovesalad-128-mp3';
  const ytMatch = streamUrl.match(/(?:v=|youtu\.be\/|embed\/)([a-zA-Z0-9_-]{6,})/);
  if(ytMatch){
    const emb = 'https://www.youtube-nocookie.com/embed/' + ytMatch[1] + '?rel=0';
    return hdr + '<iframe class="tile-frame" src="' + emb + '" allow="autoplay; encrypted-media" allowfullscreen></iframe>';
  }
  return hdr +
    '<div class="sub">' + esc(w.subtitle || streamUrl) + '</div>' +
    '<div style="display:flex;gap:6px;">' +
      '<button class="action-btn" style="background:' + color + ';min-height:40px;" onclick="playMediaUrl(\'' + esc(streamUrl) + '\',\'' + esc(w.title) + '\')">▶ Im Mini-Player starten</button>' +
    '</div>';
}

function buildIotTileHtml(w, ic, title, color){
  const dev = iotDevices.find(d => d.id === w.targetId) || iotDevices[0];
  if(!dev){
    return '<div class="label-row"><div class="label">' + ic + ' ' + title + '</div><span class="status-chip off">Kein Gerät</span></div>' +
           '<div class="sub">Im Tab „Smart Home &amp; KI“ Tuya / eWeLink / Alexa Gerät anlegen.</div>';
  }
  const isOn = !!dev.powerOn;
  const badge = '<span class="status-chip ' + (isOn?'':'off') + '">' + (isOn?'AN':'AUS') + ' · ' + esc(dev.provider) + '</span>';
  const top = '<div class="label-row"><div class="label">' + ic + ' ' + esc(dev.name) + '</div>' + badge + '</div>';

  if(dev.deviceType === 'thermostat'){
    return top +
      '<div class="iot-controls"><div class="iot-row">' +
        '<button class="temp-btn" onclick="iotAct(\'' + esc(dev.id) + '\',\'set_temperature\',' + ((dev.targetTemp||21)-0.5) + ')">−</button>' +
        '<div class="metric" style="color:' + color + '">' + (dev.targetTemp||21).toFixed(1) + ' °C</div>' +
        '<button class="temp-btn" onclick="iotAct(\'' + esc(dev.id) + '\',\'set_temperature\',' + ((dev.targetTemp||21)+0.5) + ')">+</button>' +
      '</div><div class="sub">Ist-Temperatur: ' + (dev.currentTemp||20.5).toFixed(1) + ' °C</div></div>';
  }
  if(dev.deviceType === 'dimmer'){
    return top +
      '<div class="iot-controls"><div class="iot-row">' +
        '<button class="iot-toggle ' + (isOn?'on':'') + '" onclick="iotAct(\'' + esc(dev.id) + '\',\'toggle\')">' + (isOn?'EIN':'AUS') + '</button>' +
        '<span class="sub">' + (dev.brightness||100) + '%</span>' +
      '</div>' +
      '<input type="range" min="1" max="100" value="' + (dev.brightness||100) + '" class="iot-slider" onchange="iotAct(\'' + esc(dev.id) + '\',\'set_brightness\',this.value)"/></div>';
  }
  if(dev.deviceType === 'routine'){
    return top +
      '<button class="action-btn" style="background:' + color + '" onclick="iotAct(\'' + esc(dev.id) + '\',\'trigger\')">▶ Alexa / Szene starten</button>' +
      '<div class="sub">' + esc(dev.lastStatusText || '') + '</div>';
  }
  return top +
    '<div class="iot-row">' +
      '<button class="iot-toggle ' + (isOn?'on':'') + '" style="width:100%" onclick="iotAct(\'' + esc(dev.id) + '\',\'toggle\')">' + (isOn?'● Eingeschaltet':'○ Ausgeschaltet') + '</button>' +
    '</div><div class="sub">' + esc(dev.lastStatusText || '') + '</div>';
}

function buildEditToolbarHtml(w, idx){
  return '<div class="edit-bar">' +
    '<button class="ebtn" onclick="modTile(' + idx + ',-1,0)">-W</button>' +
    '<button class="ebtn" onclick="modTile(' + idx + ',1,0)">+W</button>' +
    '<button class="ebtn" onclick="modTile(' + idx + ',0,-1)">-H</button>' +
    '<button class="ebtn" onclick="modTile(' + idx + ',0,1)">+H</button>' +
    '<button class="ebtn" onclick="cycleShape(' + idx + ')" title="Form">⬭</button>' +
    '<button class="ebtn" onclick="cycleBorder(' + idx + ')" title="Rahmen/Glas">◈</button>' +
    '<button class="ebtn del" onclick="removeTile(' + idx + ')">✕</button>' +
  '</div>';
}

/* ---- Direct On-Device Drag-and-Drop & Tile Modification ---- */
let dragSrc = -1, dragDst = -1;
function attachOnDeviceDrag(el, idx){
  el.addEventListener('pointerdown', (ev) => {
    if(ev.target.closest('button') || ev.target.closest('input') || ev.target.closest('select')) return;
    dragSrc = idx; dragDst = idx;
    el.classList.add('dragging');
    el.setPointerCapture(ev.pointerId);
  });
  el.addEventListener('pointermove', (ev) => {
    if(dragSrc !== idx) return;
    el.style.pointerEvents = 'none';
    const under = document.elementFromPoint(ev.clientX, ev.clientY);
    el.style.pointerEvents = '';
    document.querySelectorAll('.card.drop-over').forEach(c => c.classList.remove('drop-over'));
    const target = under ? under.closest('.card') : null;
    if(target && target !== el){
      dragDst = Number(target.dataset.index);
      target.classList.add('drop-over');
    } else {
      dragDst = idx;
    }
  });
  const endDrag = () => {
    if(dragSrc !== idx) return;
    el.classList.remove('dragging');
    document.querySelectorAll('.card.drop-over').forEach(c => c.classList.remove('drop-over'));
    const f = dragSrc, t = dragDst;
    dragSrc = -1; dragDst = -1;
    if(f >= 0 && t >= 0 && f !== t){
      const item = layout.widgets.splice(f, 1)[0];
      layout.widgets.splice(t, 0, item);
      saveLayoutLive();
    }
  };
  el.addEventListener('pointerup', endDrag);
  el.addEventListener('pointercancel', endDrag);
}

async function saveLayoutLive(){
  const r = await fetch('/api/layout', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify(layout),
  });
  if(r.ok){
    layout = await r.json();
    renderLauncher();
  }
}

function toggleEditMode(){
  editMode = !editMode;
  document.body.classList.toggle('edit-mode', editMode);
  document.getElementById('btnEditToggle').classList.toggle('active', editMode);
  renderLauncher();
}
function modTile(idx, dw, dh){
  const cols = layout.landscapeColumns || layout.columns || 3;
  const w = layout.widgets[idx];
  w.colSpan = Math.max(1, Math.min(cols, (w.colSpan||1) + dw));
  w.rowSpan = Math.max(1, Math.min(3, (w.rowSpan||1) + dh));
  saveLayoutLive();
}
function cycleShape(idx){
  const shapes = ['rounded','rect','pill','circle_icon'];
  const w = layout.widgets[idx];
  w.shape = shapes[(shapes.indexOf(w.shape||'rounded') + 1) % shapes.length];
  saveLayoutLive();
}
function cycleBorder(idx){
  const borders = ['solid','glow','glass','dashed','none'];
  const w = layout.widgets[idx];
  w.borderStyle = borders[(borders.indexOf(w.borderStyle||'solid') + 1) % borders.length];
  saveLayoutLive();
}
function removeTile(idx){
  layout.widgets.splice(idx, 1);
  saveLayoutLive();
}

/* ---- Swipe Gestures (Left/Right Pages, Up App Drawer, Down Settings Overlay) ---- */
let swipeX = 0, swipeY = 0, swiping = false;
document.addEventListener('pointerdown', (ev) => {
  if(editMode || ev.target.closest('input,select,button,iframe,.mini-player,.avatar-win,.overlay-panel')) return;
  swipeX = ev.clientX; swipeY = ev.clientY; swiping = true;
});
document.addEventListener('pointerup', (ev) => {
  if(!swiping) return;
  swiping = false;
  const dx = ev.clientX - swipeX;
  const dy = ev.clientY - swipeY;
  if(Math.abs(dx) > 75 && Math.abs(dx) > Math.abs(dy) * 1.3){
    const pages = (layout.pages && layout.pages.length) ? layout.pages : ['Hauptseite'];
    const next = (dx < 0) ? Math.min(pages.length - 1, (layout.activePage||0) + 1)
                          : Math.max(0, (layout.activePage||0) - 1);
    if(next !== (layout.activePage||0)) switchPage(next);
  } else if(dy < -85 && Math.abs(dy) > Math.abs(dx) * 1.3){
    toggleAppDrawer(true);
  } else if(dy > 85 && swipeY < 120 && Math.abs(dy) > Math.abs(dx) * 1.3){
    toggleSettingsOverlay(true);
  }
});

function switchPage(idx){
  layout.activePage = idx;
  saveLayoutLive();
}

/* ---- Settings Overlay & App Drawer Actions ---- */
function toggleSettingsOverlay(open){
  document.getElementById('settingsOverlay').classList.toggle('open', !!open);
}
function toggleAppDrawer(open){
  const el = document.getElementById('appDrawerOverlay');
  el.classList.toggle('open', !!open);
  if(open) renderDrawerContent();
}
function quickSetCols(c){ layout.landscapeColumns = c; layout.columns = c; saveLayoutLive(); }
function quickSetDensity(d){ layout.densityMode = d; saveLayoutLive(); }
function toggleGlassEffect(){ layout.glassmorphismEnabled = !(layout.glassmorphismEnabled !== false); saveLayoutLive(); }
function toggleAnimEffect(){ layout.animationsEnabled = !(layout.animationsEnabled !== false); saveLayoutLive(); }
function addNewPageFromOverlay(){
  const inp = document.getElementById('ovNewPage');
  const name = (inp.value || '').trim() || ('Seite ' + ((layout.pages||[]).length + 1));
  layout.pages = (layout.pages || ['Hauptseite']).concat([name]);
  layout.activePage = layout.pages.length - 1;
  inp.value = '';
  saveLayoutLive();
}
function quickAddTileFromOverlay(){
  const t = document.getElementById('ovQuickTileType').value;
  layout.widgets.push({
    id: 'w-' + Math.random().toString(36).slice(2,9),
    type: t, title: t.toUpperCase(), subtitle: t==='note'?'Neue Notiz':'Aktiv',
    accentColor: t==='ai_avatar'?'#A371F7':(t==='iot_device'?'#3FB950':'#58A6FF'),
    colSpan: t==='media_player'?2:1, rowSpan: 1, page: layout.activePage||0,
    shape: 'rounded', borderStyle: 'glass', opacity: 1.0, enabled: true
  });
  saveLayoutLive();
  toggleSettingsOverlay(false);
}

async function loadInstalledAppsForDrawer(){
  try{
    const r = await fetch('/api/apps', {cache:'no-store'});
    if(r.ok){
      installedApps = await r.json();
      installedAppsLoaded = true;
    }
  }catch(e){}
}

function filterDrawerApps(query){
  const list = document.getElementById('drawerAppsList');
  if(!list) return;
  const q = (query || '').trim().toLowerCase();
  const filtered = installedApps.filter(a =>
    !q || (a.label||'').toLowerCase().includes(q) || (a.packageName||'').toLowerCase().includes(q)
  ).slice(0, 24);
  if(!filtered.length){
    list.innerHTML = '<div class="sub">' + (installedAppsLoaded ? 'Keine passenden Apps gefunden.' : 'Lade installierte Apps...') + '</div>';
    return;
  }
  list.innerHTML = filtered.map(a =>
    '<button class="hdr-btn" onclick="launchPinnedApp(\'' + esc(a.packageName) + '\', this)">📲 ' + esc(a.label || a.packageName) + '</button>'
  ).join('');
}

async function renderDrawerContent(){
  const box = document.getElementById('drawerContent');
  if(!box) return;
  if(!installedAppsLoaded){
    await loadInstalledAppsForDrawer();
  }
  const presets = (mediaState.presets || []);
  let html = '<div class="ov-box"><label>📲 Installierte Android-Apps (' + installedApps.length + ')</label>' +
    '<input id="drawerAppFilter" class="ov-input" style="font-size:12px;padding:6px 8px;margin-bottom:6px;" placeholder="App filtern..." oninput="filterDrawerApps(this.value)"/>' +
    '<div id="drawerAppsList" style="display:flex;flex-wrap:wrap;gap:6px;max-height:170px;overflow-y:auto;"></div></div>';
  html += '<div class="ov-box"><label>🎵 Webradio &amp; Streams</label>';
  presets.forEach(p => {
    html += '<button class="hdr-btn" onclick="playMediaUrl(\'' + esc(p.url) + '\',\'' + esc(p.title) + '\');toggleAppDrawer(false)">▶ ' + esc(p.title) + '</button>';
  });
  html += '</div><div class="ov-box"><label>🏠 Smart-Home Schnellsteuerung</label>';
  if(!iotDevices.length) html += '<div class="sub">Keine Geräte konfiguriert.</div>';
  iotDevices.forEach(d => {
    const dot = d.online === false ? '🔴 ' : (d.powerOn ? '🟢 ' : '⚪ ');
    html += '<button class="hdr-btn" onclick="iotAct(\'' + esc(d.id) + '\',\'toggle\')">' + dot + esc(d.name) + '</button>';
  });
  html += '</div><div class="ov-box"><label>⚡ Skripte &amp; Makros</label>';
  scriptsList.forEach(s => {
    html += '<button class="hdr-btn" onclick="runScript(\'' + esc(s.id) + '\');toggleAppDrawer(false)">▶ ' + esc(s.name) + '</button>';
  });
  html += '</div>';
  box.innerHTML = html;
  filterDrawerApps('');
}

/* ---- Universal Button & Script Execution ---- */
function triggerTilePrimary(idx){
  const w = layout.widgets[idx];
  if(!w) return;
  if(w.type === 'universal_button') triggerUniversalTile(idx);
  else if(w.type === 'action_button') runScript(w.scriptId);
}
async function triggerUniversalTile(idx){
  const w = layout.widgets[idx];
  if(!w) return;
  const act = w.actionType || 'script';
  if(act === 'script' && w.scriptId) await runScript(w.scriptId);
  else if(act === 'iot' && w.targetId) await iotAct(w.targetId, w.actionPayload || 'toggle');
  else if(act === 'media') await playMediaUrl(w.actionPayload || w.url, w.title);
  else if(act === 'ai_prompt'){
    toggleAvatarWindow(true);
    document.getElementById('aiPromptInput').value = w.actionPayload || w.subtitle || 'Statusbericht';
    await sendAiChat();
  } else if(act === 'page'){
    switchPage(Number(w.targetId || w.actionPayload || 0) || 0);
  } else if(act === 'overlay'){
    toggleSettingsOverlay(true);
  } else if(w.url){
    window.open(w.url, '_blank');
  }
}

async function runScript(scriptId){
  if(!scriptId) return;
  const st = document.getElementById('st-'+scriptId);
  if(st) st.textContent = 'Läuft...';
  try{
    const r = await fetch('/api/scripts/'+encodeURIComponent(scriptId)+'/run',{method:'POST'});
    const d = await r.json();
    if(st) st.textContent = (d.exitCode===0) ? ('OK (RC=0) · ' + (d.executedAt||'')) : ('Fehler RC=' + d.exitCode);
  }catch(e){
    if(st) st.textContent = 'Netzwerkfehler';
  }
}

/* ---- Smart-Home IoT Control ---- */
async function iotAct(deviceId, action, val){
  try{
    const body = {action: action};
    if(val !== undefined) body.value = Number(val);
    const r = await fetch('/api/iot/devices/'+encodeURIComponent(deviceId)+'/action', {
      method:'POST', headers:{'Content-Type':'application/json'}, body: JSON.stringify(body)
    });
    await syncAllState(true);
    if(r.ok) renderLauncher();
  }catch(e){}
}

/* ---- Integrated Web-Player & Mini-Player ---- */
function toggleMiniPlayer(open){
  document.getElementById('miniPlayer').classList.toggle('open', open !== false);
}
async function playMediaUrl(url, title){
  if(!url) return;
  const r = await fetch('/api/media', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify({action:'play', url:url, title:title||'', openMini:true}),
  });
  if(r.ok){
    mediaState = await r.json();
    lastRevs.media = mediaState.revision || lastRevs.media;
    applyMediaState();
  }
}
async function mediaControl(action){
  const r = await fetch('/api/media', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify({action:action}),
  });
  if(r.ok){
    mediaState = await r.json();
    lastRevs.media = mediaState.revision || lastRevs.media;
    applyMediaState();
  }
}
function applyMediaState(){
  const mp = document.getElementById('miniPlayer');
  mp.classList.toggle('open', !!mediaState.miniPlayerOpen);
  document.getElementById('mpTitle').textContent = mediaState.title || 'Web-Player';
  document.getElementById('mpEq').style.opacity = mediaState.playing ? '1' : '0.25';

  const presetSel = document.getElementById('mpPreset');
  if(presetSel && !presetSel.options.length && mediaState.presets){
    presetSel.innerHTML = '<option value="">-- Sender / Stream wählen --</option>' +
      mediaState.presets.map(p => '<option value="'+esc(p.url)+'">'+esc(p.title)+'</option>').join('');
  }

  const key = (mediaState.active && mediaState.playing) ? (mediaState.playerKind + '|' + mediaState.embedUrl) : 'stopped';
  if(key === activeMediaRenderedKey) return;
  activeMediaRenderedKey = key;

  const box = document.getElementById('mpBody');
  if(!mediaState.active || !mediaState.playing){
    box.innerHTML = '<div class="sub" style="padding:8px;">Wiedergabe pausiert/gestoppt.</div>';
    return;
  }
  if(mediaState.playerKind === 'youtube' || mediaState.playerKind === 'iframe'){
    box.innerHTML = '<iframe src="' + esc(mediaState.embedUrl) + '" allow="autoplay; encrypted-media" allowfullscreen></iframe>';
  } else if(mediaState.playerKind === 'video'){
    box.innerHTML = '<video src="' + esc(mediaState.embedUrl) + '" controls autoplay></video>';
  } else {
    box.innerHTML = '<audio id="mpAudio" src="' + esc(mediaState.embedUrl) + '" controls autoplay></audio>';
    const aud = document.getElementById('mpAudio');
    if(aud && mediaState.volumePercent != null) aud.volume = Math.max(0, Math.min(1, mediaState.volumePercent/100));
  }
}

/* ---- Interactive 3D Holographic AI Avatar & Voice/Text Chat ---- */
function toggleAvatarWindow(force){
  const el = document.getElementById('avatarWin');
  const open = (force !== undefined) ? force : !el.classList.contains('open');
  el.classList.toggle('open', open);
}
async function sendAiChat(){
  const inp = document.getElementById('aiPromptInput');
  const prompt = (inp.value || '').trim();
  if(!prompt) return;
  inp.value = '';
  aiState.status = 'thinking';
  document.getElementById('avStateBadge').textContent = 'Denkt...';
  document.getElementById('aiReplyBox').textContent = 'Denke nach...';
  try{
    const r = await fetch('/api/ai/chat', {
      method:'POST',
      headers:{'Content-Type':'application/json'},
      body: JSON.stringify({prompt: prompt}),
    });
    const d = await r.json();
    if(d.error){
      document.getElementById('aiReplyBox').textContent = d.error;
      aiState.status = 'error';
    } else {
      applyAiState(d);
    }
  }catch(e){
    document.getElementById('aiReplyBox').textContent = 'Netzwerkfehler zur lokalen KI.';
    aiState.status = 'error';
  }
}
function applyAiState(d){
  aiState = d;
  document.getElementById('avTitle').textContent = '🤖 ' + (d.avatarName || 'Nexus KI') + ' · ' + (d.model || '');
  document.getElementById('avStateBadge').textContent = d.status === 'thinking' ? 'Denkt...' : (d.status === 'speaking' ? 'Aktiv' : 'Bereit');
  if(d.lastAssistantReply){
    document.getElementById('aiReplyBox').textContent = d.lastAssistantReply;
    const tileAi = document.getElementById('tileAiReply');
    if(tileAi) tileAi.textContent = d.lastAssistantReply;
  }
  if(d.ttsEnabled && d.revision && d.revision !== lastSpokenAiRev && d.lastUserPrompt && window.speechSynthesis){
    lastSpokenAiRev = d.revision;
    try{
      window.speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(d.lastAssistantReply);
      u.lang = 'de-DE';
      u.onend = () => { aiState.status = 'idle'; };
      window.speechSynthesis.speak(u);
    }catch(e){}
  }
}
function startVoiceInput(){
  const SR = window.SpeechRecognition || window.webkitSpeechRecognition;
  if(!SR){ document.getElementById('aiReplyBox').textContent = 'Browser unterstützt keine Web-Spracherkennung — bitte Textfeld nutzen.'; return; }
  const rec = new SR();
  rec.lang = 'de-DE';
  rec.onresult = (e) => {
    const txt = e.results[0][0].transcript;
    document.getElementById('aiPromptInput').value = txt;
    sendAiChat();
  };
  rec.start();
}

/* Real-time Multi-Style 3D Canvas Renderer (holo_core | cyber_orb | assistant_face) */
let avAngle = 0;
function animate3dAvatar(){
  const c = document.getElementById('avatarCanvas');
  if(c && document.getElementById('avatarWin').classList.contains('open')){
    const ctx = c.getContext('2d');
    const w = c.width, h = c.height, cx = w/2, cy = h/2;
    ctx.clearRect(0, 0, w, h);
    const speed = aiState.status === 'thinking' ? 0.07 : (aiState.status === 'speaking' ? 0.045 : 0.018);
    avAngle += speed;
    const pulse = 1 + (aiState.status === 'speaking' ? Math.sin(avAngle * 4) * 0.16 : Math.sin(avAngle * 2) * 0.05);
    const color = aiState.status === 'thinking' ? '#d29922' : (aiState.status === 'error' ? '#f85149' : '#a371f7');
    const style = aiState.avatarStyle || 'holo_core';

    if(style === 'cyber_orb'){
      // 3D Geodesic Wireframe Sphere + Audio Wave Rings
      const R = 42 * pulse;
      ctx.strokeStyle = 'rgba(88,166,255,0.28)';
      ctx.lineWidth = 1.2;
      for(let ring = 1; ring <= 2; ring++){
        ctx.beginPath();
        ctx.arc(cx, cy, R + ring * 10 + Math.sin(avAngle * 3 + ring) * 3, 0, Math.PI * 2);
        ctx.stroke();
      }
      ctx.strokeStyle = color;
      ctx.lineWidth = 1.5;
      for(let lat = -2; lat <= 2; lat++){
        const phi = (lat / 3) * (Math.PI / 2);
        const rLat = Math.cos(phi) * R;
        const yLat = cy + Math.sin(phi) * R * 0.82;
        ctx.beginPath();
        ctx.ellipse(cx, yLat, rLat, Math.max(4, rLat * 0.28), 0, 0, Math.PI * 2);
        ctx.stroke();
      }
      for(let lon = 0; lon < 6; lon++){
        const a = avAngle + (lon * Math.PI) / 6;
        ctx.beginPath();
        ctx.ellipse(cx, cy, Math.abs(Math.cos(a)) * R, R * 0.85, 0, 0, Math.PI * 2);
        ctx.stroke();
      }
      ctx.fillStyle = color;
      ctx.beginPath();
      ctx.arc(cx, cy, 7 * pulse, 0, Math.PI * 2);
      ctx.fill();
    } else if(style === 'assistant_face'){
      // Holographic Cyber-Visor with Blinking Eyes & Voice Waveform Mouth
      ctx.strokeStyle = color;
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.roundRect ? ctx.roundRect(cx - 64, cy - 42, 128, 84, 24) : ctx.rect(cx - 64, cy - 42, 128, 84);
      ctx.stroke();
      const blink = (Math.sin(avAngle * 0.7) > 0.96) ? 0.15 : 1.0;
      const eyeH = 11 * blink;
      const eyeOff = aiState.status === 'thinking' ? Math.sin(avAngle * 3) * 6 : 0;
      ctx.fillStyle = aiState.status === 'error' ? '#f85149' : '#58a6ff';
      ctx.beginPath();
      ctx.ellipse(cx - 24 + eyeOff, cy - 10, 9, Math.max(1.5, eyeH), 0, 0, Math.PI * 2);
      ctx.ellipse(cx + 24 + eyeOff, cy - 10, 9, Math.max(1.5, eyeH), 0, 0, Math.PI * 2);
      ctx.fill();
      // Reactive waveform mouth bars
      ctx.fillStyle = color;
      for(let b = -4; b <= 4; b++){
        const amp = aiState.status === 'speaking'
          ? (6 + Math.abs(Math.sin(avAngle * 5 + b * 0.8)) * 16)
          : (aiState.status === 'thinking' ? (4 + Math.abs(Math.cos(avAngle * 4 + b)) * 8) : 3);
        ctx.fillRect(cx + b * 10 - 3, cy + 20 - amp / 2, 6, amp);
      }
    } else {
      // Default: holo_core — Dual Orbital Rings + 3D Octahedron + Inner Glow
      ctx.strokeStyle = 'rgba(88,166,255,0.35)';
      ctx.lineWidth = 1.5;
      ctx.beginPath();
      ctx.ellipse(cx, cy, 52 * pulse, 20 * pulse, avAngle * 0.5, 0, Math.PI * 2);
      ctx.stroke();
      ctx.strokeStyle = 'rgba(163,113,247,0.3)';
      ctx.beginPath();
      ctx.ellipse(cx, cy, 46 * pulse, 16 * pulse, -avAngle * 0.4, 0, Math.PI * 2);
      ctx.stroke();

      const verts = [[0,1,0],[0,-1,0],[1,0,0],[-1,0,0],[0,0,1],[0,0,-1]];
      const edges = [[0,2],[0,3],[0,4],[0,5],[1,2],[1,3],[1,4],[1,5],[2,4],[4,3],[3,5],[5,2]];
      const cosY = Math.cos(avAngle), sinY = Math.sin(avAngle);
      const cosX = Math.cos(avAngle*0.6), sinX = Math.sin(avAngle*0.6);
      const proj = verts.map(v => {
        const x1 = v[0]*cosY - v[2]*sinY;
        const z1 = v[0]*sinY + v[2]*cosY;
        const y2 = v[1]*cosX - z1*sinX;
        const z2 = v[1]*sinX + z1*cosX + 3.2;
        const scale = (95 * pulse) / z2;
        return [cx + x1 * scale, cy + y2 * scale];
      });
      ctx.strokeStyle = color;
      ctx.lineWidth = 2;
      edges.forEach(e => {
        ctx.beginPath();
        ctx.moveTo(proj[e[0]][0], proj[e[0]][1]);
        ctx.lineTo(proj[e[1]][0], proj[e[1]][1]);
        ctx.stroke();
      });
    }
  }
  requestAnimationFrame(animate3dAvatar);
}

/* ---- Live Stats & Lightweight /health Revision Polling ---- */
function bindAll(key, value){
  document.querySelectorAll('[data-bind="'+key+'"]').forEach(el => { el.textContent = value; });
}
function bindLiveStatsToDom(){
  bindAll('clock', stats.time || new Date().toLocaleTimeString('de-DE'));
  bindAll('date', stats.date || '--');
  bindAll('hostname', stats.hostname || '--');
  bindAll('os', stats.os || '--');
  bindAll('lan', stats.lan_ip || '--');
  bindAll('ram', (stats.ram_used_mb!=null) ? (stats.ram_used_mb+' / '+stats.ram_total_mb+' MB') : '--');
  bindAll('battery', (stats.battery_percent!=null) ? (stats.battery_percent+'%') : 'Aktiv');
}

function applyLauncherState(st){
  launcherState = st || launcherState;
  const navGroup = document.getElementById('softNavGroup');
  if(navGroup){
    navGroup.style.display = (launcherState.showSoftwareNavBar === false) ? 'none' : 'inline-flex';
  }
}

async function refreshStats(){
  try{
    const r = await fetch('/api/stats',{cache:'no-store'});
    if(r.ok){ stats = await r.json(); bindLiveStatsToDom(); }
  }catch(e){}
}

async function syncAllState(forceAll){
  try{
    const hr = await fetch('/health', {cache:'no-store'});
    if(!hr.ok) return;
    const h = await hr.json();
    if(typeof h.showSoftwareNavBar === 'boolean'){
      applyLauncherState({
        revision: h.launcherRevision || launcherState.revision,
        activeMode: h.launcherMode || launcherState.activeMode,
        showSoftwareNavBar: h.showSoftwareNavBar,
      });
    }

    const tasks = [];
    let needRender = false;

    if(forceAll || (h.layoutRevision && h.layoutRevision !== lastRevs.layout && dragSrc < 0)){
      tasks.push(fetch('/api/layout',{cache:'no-store'}).then(r => r.ok ? r.json() : null).then(nextL => {
        if(nextL && dragSrc < 0){
          layout = nextL;
          lastRevs.layout = nextL.revision || h.layoutRevision;
          needRender = true;
        }
      }).catch(()=>{}));
    }
    if(forceAll || !lastRevs.iot || (h.iotRevision && h.iotRevision !== lastRevs.iot)){
      tasks.push(fetch('/api/iot/devices',{cache:'no-store'}).then(r => r.ok ? r.json() : null).then(nextIot => {
        if(nextIot){
          iotDevices = nextIot;
          lastRevs.iot = h.iotRevision || (lastRevs.iot + 1);
          needRender = true;
        }
      }).catch(()=>{}));
    }
    if(forceAll || !lastRevs.scripts || (h.scriptsRevision && h.scriptsRevision !== lastRevs.scripts)){
      tasks.push(fetch('/api/scripts',{cache:'no-store'}).then(r => r.ok ? r.json() : null).then(nextS => {
        if(nextS){
          scriptsList = nextS;
          lastRevs.scripts = h.scriptsRevision || (lastRevs.scripts + 1);
        }
      }).catch(()=>{}));
    }
    if(forceAll || !lastRevs.media || (h.mediaRevision && h.mediaRevision !== lastRevs.media)){
      tasks.push(fetch('/api/media',{cache:'no-store'}).then(r => r.ok ? r.json() : null).then(nextM => {
        if(nextM){
          mediaState = nextM;
          lastRevs.media = nextM.revision || h.mediaRevision;
          applyMediaState();
        }
      }).catch(()=>{}));
    }
    if(forceAll || !lastRevs.ai || (h.aiRevision && h.aiRevision !== lastRevs.ai)){
      tasks.push(fetch('/api/ai/state',{cache:'no-store'}).then(r => r.ok ? r.json() : null).then(nextA => {
        if(nextA){
          if(!lastSpokenAiRev) lastSpokenAiRev = nextA.revision;
          lastRevs.ai = nextA.revision || h.aiRevision;
          applyAiState(nextA);
        }
      }).catch(()=>{}));
    }

    if(tasks.length) await Promise.all(tasks);
    if(needRender) renderLauncher();
  }catch(e){}
}

/* ---- Dual-Launcher Software Navigation & Chooser (v1.9.0) ---- */
function softNavBack(){
  const lc = document.getElementById('launcherChooserOverlay');
  if(lc && lc.classList.contains('open')){ lc.classList.remove('open'); return; }
  const ov = document.getElementById('settingsOverlay');
  if(ov && ov.classList.contains('open')){ ov.classList.remove('open'); return; }
  const dr = document.getElementById('appDrawerOverlay');
  if(dr && dr.classList.contains('open')){ dr.classList.remove('open'); return; }
  if(layout && layout.activePage > 0){ switchPage(layout.activePage - 1); }
}
function openLauncherChooser(){
  const el = document.getElementById('launcherChooserOverlay');
  if(el) el.classList.add('open');
}
function closeLauncherChooser(){
  const el = document.getElementById('launcherChooserOverlay');
  if(el) el.classList.remove('open');
}
async function switchDualLauncher(mode){
  const st = document.getElementById('launcherSwitchStatus');
  if(st) st.textContent = 'Wechsle zu ' + (mode === 'nest_hub_original' ? 'Nest Hub Original...' : 'Nest Hub Custom OS...');
  try{
    const r = await fetch('/api/launcher/switch', {
      method:'POST',
      headers:{'Content-Type':'application/json'},
      body: JSON.stringify({mode: mode, reason: 'Nest Hub Software-Home-Taste'})
    });
    const j = await r.json();
    if(st) st.textContent = 'Aktiv: ' + (j.activeMode || mode) + ' (' + (j.lastSwitchReason || 'OK') + ')';
    setTimeout(closeLauncherChooser, 900);
  }catch(e){
    if(st) st.textContent = 'Wechsel-Fehler: ' + e;
  }
}

async function launchPinnedApp(pkg, btn){
  if(!pkg) return;
  const orig = btn ? btn.textContent : '';
  if(btn) btn.textContent = '⏳ Starte...';
  try{
    const r = await fetch('/api/apps/launch', {
      method:'POST',
      headers:{'Content-Type':'application/json'},
      body: JSON.stringify({packageName: pkg})
    });
    const j = await r.json();
    if(btn) btn.textContent = j.launched ? '✓ Gestartet' : '✕ Fehler';
  }catch(e){
    if(btn) btn.textContent = '✕ Fehler';
  }
  setTimeout(()=>{ if(btn) btn.textContent = orig; }, 1400);
}

updateOrientBadge();
window.addEventListener('resize', updateOrientBadge);
window.addEventListener('orientationchange', updateOrientBadge);
renderLauncher();
refreshStats();
syncAllState(true);
requestAnimationFrame(animate3dAvatar);
setInterval(refreshStats, $refreshMs);
setInterval(() => syncAllState(false), 1800);
setInterval(()=>{bindAll('clock', new Date().toLocaleTimeString('de-DE'));}, 1000);
</script>
</body></html>"""
        }

        /**
         * Interactive 1024x600 Landscape Preview & Touch/Mouse Drag-and-Drop / Resize / Multi-Select Editor
         * embedded inside Android Preview Tab (and Fullscreen Preview Modal) and accessible at /editor.
         */
        fun renderVisualLandscapeEditorHtml(
            title: String,
            layout: DashboardLayoutConfig = DashboardLayoutConfig(),
        ): String {
            val safeTitle = escapeHtml(title.ifBlank { "Nest Hub DashHub" })
            return """<!DOCTYPE html>
<html lang="de"><head><meta charset="utf-8"/><meta name="viewport" content="width=device-width,initial-scale=1.0,user-scalable=no"/>
<title>$safeTitle — Visual Landscape Editor v1.9</title>
<style>
  :root{--bg:#090c10;--panel:#161b22;--card:#151c28;--border:#30363d;--text:#e6edf3;--muted:#8b949e;--accent:#58a6ff;--ok:#3fb950;--err:#f85149;}
  *{box-sizing:border-box;margin:0;padding:0;user-select:none;-webkit-user-select:none;}
  body{background:var(--bg);color:var(--text);font-family:-apple-system,Roboto,sans-serif;padding:8px;display:flex;flex-direction:column;gap:8px;min-height:100vh;}
  .toolbar{display:flex;flex-wrap:wrap;align-items:center;gap:6px;background:var(--panel);border:1px solid var(--border);border-radius:10px;padding:8px;}
  .toolbar button,.toolbar select{background:#1f2633;color:var(--text);border:1px solid var(--border);border-radius:7px;padding:6px 10px;font-size:12px;font-weight:600;cursor:pointer;}
  .toolbar button.primary{background:#1f6feb;border-color:#388bfd;color:#fff;}
  .toolbar button.active{background:#238636;border-color:#3fb950;color:#fff;}
  .sync-pill{margin-left:auto;font-size:11px;color:var(--ok);background:rgba(63,185,80,.14);border:1px solid rgba(63,185,80,.35);padding:4px 9px;border-radius:999px;}
  .bezel{width:100%;max-width:1024px;aspect-ratio:1024 / 600;margin:0 auto;background:radial-gradient(circle at 20% 15%,#152238,#0c1018 70%);border:8px solid #2b313c;border-radius:18px;box-shadow:0 10px 28px rgba(0,0,0,.6);display:flex;flex-direction:column;overflow:hidden;position:relative;}
  .bezel-cam{position:absolute;top:3px;left:50%;transform:translateX(-50%);width:6px;height:6px;border-radius:50%;background:#3a4250;z-index:5;}
  .hub-hdr{display:flex;justify-content:space-between;align-items:center;padding:7px 14px;background:#101622;border-bottom:1px solid #243044;gap:8px;}
  .hub-hdr h2{font-size:13.5px;font-weight:600;}
  .hub-hdr .meta{font-size:11px;color:var(--accent);}
  .page-strip{display:flex;gap:5px;padding:5px 10px 0;overflow-x:auto;}
  .pchip{background:#1b2332;color:var(--muted);border:1px solid #2c3a52;border-radius:999px;padding:3px 10px;font-size:11px;cursor:pointer;}
  .pchip.active{background:rgba(88,166,255,.22);color:var(--accent);border-color:var(--accent);}
  .canvas-grid{flex:1;display:grid;grid-auto-flow:dense;gap:10px;padding:10px;overflow-y:auto;align-content:start;}
  .tile{background:var(--card);border:1px solid #243044;border-radius:14px;padding:10px;display:flex;flex-direction:column;justify-content:space-between;min-height:90px;position:relative;touch-action:none;transition:transform .12s,border-color .12s,opacity .12s;}
  .tile.shape-rect{border-radius:4px;}
  .tile.shape-pill{border-radius:30px;}
  .tile.shape-circle_icon{border-radius:26px;text-align:center;}
  .tile.border-glow{box-shadow:0 0 14px -2px var(--accent);}
  .tile.border-dashed{border-style:dashed;border-width:2px;}
  .tile.selected{outline:2px solid var(--ok);background:#1b2a22;}
  .tile.dragging{opacity:.45;transform:scale(.97);border:2px dashed var(--accent);}
  .tile.drop-target{border:2px solid var(--ok);box-shadow:0 0 0 2px rgba(63,185,80,.28);}
  .tile-top{display:flex;align-items:center;justify-content:space-between;gap:4px;}
  .drag-handle{font-size:12px;color:var(--muted);padding:2px 5px;cursor:grab;background:#1f2633;border-radius:5px;}
  .tile-tools{display:flex;gap:3px;}
  .tile-tools button{background:#1f2633;color:var(--text);border:1px solid #30363d;border-radius:5px;padding:2px 5px;font-size:10px;font-weight:700;cursor:pointer;}
  .tile-tools button.del{color:var(--err);}
  .tile-body{margin-top:6px;}
  .tile-label{font-size:10px;color:var(--muted);text-transform:uppercase;letter-spacing:.7px;font-weight:700;}
  .tile-val{font-size:15px;font-weight:700;margin-top:2px;word-break:break-word;}
  .tile-sub{font-size:10.5px;color:var(--muted);margin-top:2px;}
  .resize-grip{position:absolute;right:3px;bottom:2px;font-size:12px;color:var(--muted);padding:3px;cursor:nwse-resize;touch-action:none;}
  .hint{text-align:center;font-size:11px;color:var(--muted);}
</style></head>
<body>
  <div class="toolbar">
    <select id="addType">
      <option value="note">📝 Notiz</option>
      <option value="media_player">🎵 Web-Player</option>
      <option value="iot_device">🏠 Smart-Home</option>
      <option value="ai_avatar">🤖 3D KI-Avatar</option>
      <option value="universal_button">🎛️ Universal-Button</option>
      <option value="clock">🕒 Uhrzeit</option>
      <option value="host_info">📱 Host-Info</option>
      <option value="network">📡 Netzwerk</option>
      <option value="battery">🔋 Akku</option>
      <option value="iframe">🌐 Web-Iframe</option>
    </select>
    <button class="primary" onclick="addQuickTile()">+ Kachel</button>
    <select id="landCols" onchange="setLandCols(this.value)">
      <option value="2">2 Spalten</option>
      <option value="3">3 Spalten</option>
      <option value="4">4 Spalten</option>
    </select>
    <button id="btnMulti" onclick="toggleMultiSelect()">☑ Mehrfachauswahl</button>
    <button id="btnBatchShape" style="display:none" onclick="batchCycleShape()">⬭ Form (Auswahl)</button>
    <button id="btnBatchDel" style="display:none;color:#f85149" onclick="batchDeleteSelected()">✕ Auswahl löschen</button>
    <span id="syncPill" class="sync-pill">Live-Sync · Rev ${layout.revision}</span>
  </div>

  <div class="bezel" id="bezel">
    <div class="bezel-cam"></div>
    <div class="hub-hdr">
      <h2>$safeTitle (1024×600 Landscape Preview)</h2>
      <span class="meta" id="hubMeta">Drag &amp; Drop · Resize · Swipe</span>
    </div>
    <div id="pageStrip" class="page-strip"></div>
    <div id="canvas" class="canvas-grid"></div>
  </div>
  <div class="hint">Drag &amp; Drop zum Anordnen · Ecke ◢ oder -W/+W/-H/+H zum Skalieren · ⬭ ändert Kachelform · Änderungen erscheinen sofort live auf dem Nest Hub.</div>

<script>
let layout = null;
let stats = {};
let dragIndex = -1;
let dropIndex = -1;
let multiSelect = false;
let selectedIds = new Set();

async function loadState(){
  const [lr, sr] = await Promise.all([
    fetch('/api/layout',{cache:'no-store'}),
    fetch('/api/stats',{cache:'no-store'}).catch(()=>null),
  ]);
  layout = await lr.json();
  if(sr && sr.ok) stats = await sr.json();
  document.getElementById('landCols').value = String(layout.landscapeColumns || layout.columns || 3);
  renderCanvas();
}

async function persistLayout(statusText){
  const pill = document.getElementById('syncPill');
  pill.textContent = 'Synchronisiere...';
  const r = await fetch('/api/layout', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify(layout),
  });
  if(r.ok){
    layout = await r.json();
    pill.textContent = (statusText || 'Live-Sync') + ' · Rev ' + layout.revision;
    renderCanvas();
  }else{
    pill.textContent = 'Sync-Fehler';
  }
}

function toggleMultiSelect(){
  multiSelect = !multiSelect;
  selectedIds.clear();
  document.getElementById('btnMulti').classList.toggle('active', multiSelect);
  document.getElementById('btnBatchShape').style.display = multiSelect ? '' : 'none';
  document.getElementById('btnBatchDel').style.display = multiSelect ? '' : 'none';
  renderCanvas();
}

function batchCycleShape(){
  if(!selectedIds.size) return;
  const shapes = ['rounded','rect','pill','circle_icon'];
  layout.widgets.forEach(w => {
    if(selectedIds.has(w.id)){
      w.shape = shapes[(shapes.indexOf(w.shape||'rounded') + 1) % shapes.length];
    }
  });
  persistLayout('Form aktualisiert');
}

function batchDeleteSelected(){
  if(!selectedIds.size) return;
  layout.widgets = layout.widgets.filter(w => !selectedIds.has(w.id));
  selectedIds.clear();
  persistLayout('Auswahl gelöscht');
}

function previewValue(w){
  switch(w.type){
    case 'clock': return stats.time || new Date().toLocaleTimeString('de-DE');
    case 'host_info': return stats.hostname || 'Android Host';
    case 'network': return stats.lan_ip || '192.168.x.x';
    case 'memory': return (stats.ram_used_mb!=null) ? (stats.ram_used_mb+'/'+stats.ram_total_mb+' MB') : 'RAM';
    case 'battery': return (stats.battery_percent!=null) ? (stats.battery_percent+'%') : 'Aktiv';
    case 'media_player': return '🎵 ' + (w.subtitle || 'Web-Player');
    case 'iot_device': return '🏠 Smart-Home';
    case 'ai_avatar': return '🤖 3D KI-Avatar';
    case 'universal_button': return '🎛️ ' + (w.actionType || 'Action');
    case 'action_button': return '▶ ' + (w.subtitle || 'Makro');
    case 'iframe': return w.url || 'https://...';
    default: return w.subtitle || 'Launcher-Kachel';
  }
}

function renderCanvas(){
  const canvas = document.getElementById('canvas');
  const cols = Math.max(2, Math.min(4, layout.landscapeColumns || layout.columns || 3));
  const pages = (layout.pages && layout.pages.length) ? layout.pages : ['Hauptseite'];
  const curPage = Math.max(0, Math.min(pages.length - 1, layout.activePage || 0));

  const strip = document.getElementById('pageStrip');
  strip.innerHTML = pages.map((p, i) =>
    '<button class="pchip ' + (i===curPage?'active':'') + '" onclick="selectPage('+i+')">' + escapeHtml(p) + '</button>'
  ).join('') + '<button class="pchip" onclick="addEditorPage()">+ Seite</button>';

  canvas.style.gridTemplateColumns = 'repeat(' + cols + ', minmax(0, 1fr))';
  document.getElementById('hubMeta').textContent = pages[curPage] + ' · ' + cols + ' Spalten · ' + layout.widgets.length + ' Kacheln';
  canvas.innerHTML = '';

  layout.widgets.forEach((w, idx) => {
    if((w.page || 0) !== curPage && pages.length > 1) return;
    const colSpan = Math.min(Math.max(1, w.colSpan || 1), cols);
    const rowSpan = Math.min(Math.max(1, w.rowSpan || 1), 3);
    const el = document.createElement('div');
    el.className = 'tile shape-' + (w.shape||'rounded') + ' border-' + (w.borderStyle||'solid') + (selectedIds.has(w.id)?' selected':'');
    el.dataset.index = String(idx);
    el.style.gridColumn = 'span ' + colSpan;
    el.style.gridRow = 'span ' + rowSpan;
    el.style.borderTop = '3px solid ' + (w.accentColor || '#58A6FF');
    el.style.opacity = w.enabled === false ? '0.45' : String(w.opacity || 1);

    el.innerHTML =
      '<div class="tile-top">' +
        '<span class="drag-handle" title="Ziehen">⋮⋮ ' + (idx+1) + '</span>' +
        '<div class="tile-tools">' +
          '<button onclick="cycleTileShape(' + idx + ')" title="Form">⬭</button>' +
          '<button onclick="resizeTile(' + idx + ',-1,0)">-W</button>' +
          '<button onclick="resizeTile(' + idx + ',1,0)">+W</button>' +
          '<button onclick="resizeTile(' + idx + ',0,-1)">-H</button>' +
          '<button onclick="resizeTile(' + idx + ',0,1)">+H</button>' +
          '<button class="del" onclick="deleteTile(' + idx + ')">✕</button>' +
        '</div>' +
      '</div>' +
      '<div class="tile-body">' +
        '<div class="tile-label">' + escapeHtml(w.title) + ' (' + colSpan + '×' + rowSpan + ')</div>' +
        '<div class="tile-val" style="color:' + (w.accentColor || '#58A6FF') + '">' + escapeHtml(previewValue(w)) + '</div>' +
        '<div class="tile-sub">[' + escapeHtml(w.type) + ' · ' + escapeHtml(w.shape||'rounded') + ']</div>' +
      '</div>' +
      '<div class="resize-grip" data-resize="' + idx + '" title="Größe ziehen">◢</div>';

    if(multiSelect){
      el.addEventListener('click', (ev) => {
        if(ev.target.closest('button')) return;
        if(selectedIds.has(w.id)) selectedIds.delete(w.id); else selectedIds.add(w.id);
        renderCanvas();
      });
    } else {
      attachDragHandlers(el, idx);
      attachResizeHandler(el.querySelector('.resize-grip'), idx);
    }
    canvas.appendChild(el);
  });
}

function selectPage(i){ layout.activePage = i; persistLayout('Seite ' + (i+1)); }
function addEditorPage(){
  layout.pages = (layout.pages || ['Hauptseite']).concat(['Seite ' + ((layout.pages||[]).length + 1)]);
  layout.activePage = layout.pages.length - 1;
  persistLayout('Neue Seite');
}
function cycleTileShape(idx){
  const shapes = ['rounded','rect','pill','circle_icon'];
  const w = layout.widgets[idx];
  w.shape = shapes[(shapes.indexOf(w.shape||'rounded') + 1) % shapes.length];
  persistLayout('Form: ' + w.shape);
}

function attachDragHandlers(el, idx){
  el.addEventListener('pointerdown', (ev) => {
    if(ev.target.closest('button') || ev.target.closest('.resize-grip')) return;
    dragIndex = idx; dropIndex = idx;
    el.classList.add('dragging');
    el.setPointerCapture(ev.pointerId);
  });
  el.addEventListener('pointermove', (ev) => {
    if(dragIndex !== idx) return;
    el.style.pointerEvents = 'none';
    const under = document.elementFromPoint(ev.clientX, ev.clientY);
    el.style.pointerEvents = '';
    document.querySelectorAll('.tile.drop-target').forEach(t => t.classList.remove('drop-target'));
    const targetTile = under ? under.closest('.tile') : null;
    if(targetTile && targetTile !== el){
      dropIndex = Number(targetTile.dataset.index);
      targetTile.classList.add('drop-target');
    } else {
      dropIndex = idx;
    }
  });
  const finishDrag = () => {
    if(dragIndex !== idx) return;
    el.classList.remove('dragging');
    document.querySelectorAll('.tile.drop-target').forEach(t => t.classList.remove('drop-target'));
    const from = dragIndex, to = dropIndex;
    dragIndex = -1; dropIndex = -1;
    if(from >= 0 && to >= 0 && from !== to){
      const moved = layout.widgets.splice(from, 1)[0];
      layout.widgets.splice(to, 0, moved);
      persistLayout('Neu angeordnet');
    }
  };
  el.addEventListener('pointerup', finishDrag);
  el.addEventListener('pointercancel', finishDrag);
}

function attachResizeHandler(grip, idx){
  if(!grip) return;
  let startX = 0, startY = 0, origW = 1, origH = 1, active = false;
  grip.addEventListener('pointerdown', (ev) => {
    ev.stopPropagation();
    active = true;
    startX = ev.clientX; startY = ev.clientY;
    origW = layout.widgets[idx].colSpan || 1;
    origH = layout.widgets[idx].rowSpan || 1;
    grip.setPointerCapture(ev.pointerId);
  });
  grip.addEventListener('pointerup', (ev) => {
    if(!active) return;
    active = false;
    const dCol = Math.round((ev.clientX - startX) / 90);
    const dRow = Math.round((ev.clientY - startY) / 70);
    const cols = layout.landscapeColumns || layout.columns || 3;
    const nextW = Math.max(1, Math.min(cols, origW + dCol));
    const nextH = Math.max(1, Math.min(3, origH + dRow));
    if(nextW !== origW || nextH !== origH){
      layout.widgets[idx].colSpan = nextW;
      layout.widgets[idx].rowSpan = nextH;
      persistLayout('Größe ' + nextW + '×' + nextH);
    }
  });
}

function resizeTile(idx, dW, dH){
  const cols = layout.landscapeColumns || layout.columns || 3;
  const w = layout.widgets[idx];
  w.colSpan = Math.max(1, Math.min(cols, (w.colSpan || 1) + dW));
  w.rowSpan = Math.max(1, Math.min(3, (w.rowSpan || 1) + dH));
  persistLayout('Größe ' + w.colSpan + '×' + w.rowSpan);
}
function deleteTile(idx){
  layout.widgets.splice(idx, 1);
  persistLayout('Kachel entfernt');
}
function setLandCols(val){
  const c = Math.max(2, Math.min(4, Number(val) || 3));
  layout.landscapeColumns = c; layout.columns = c;
  persistLayout(c + ' Spalten');
}
function addQuickTile(){
  const t = document.getElementById('addType').value;
  const colors = {note:'#3FB950',media_player:'#58A6FF',iot_device:'#3FB950',ai_avatar:'#A371F7',universal_button:'#D29922'};
  layout.widgets.push({
    id: 'w-' + Math.random().toString(36).slice(2, 10),
    type: t, title: t.toUpperCase(),
    subtitle: t === 'note' ? 'Neue Live-Notiz' : (t === 'media_player' ? 'Webradio / YouTube' : ''),
    accentColor: colors[t] || '#58A6FF',
    colSpan: t === 'media_player' ? 2 : 1, rowSpan: 1,
    page: layout.activePage || 0, shape: 'rounded', borderStyle: 'glass', opacity: 1.0,
    url: '', scriptId: '', enabled: true,
  });
  persistLayout('Kachel hinzugefügt');
}
function escapeHtml(s){
  return String(s||'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');
}

loadState();
</script>
</body></html>"""
        }
    }
}
