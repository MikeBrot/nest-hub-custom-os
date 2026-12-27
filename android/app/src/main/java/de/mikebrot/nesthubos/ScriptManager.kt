package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class UserScript(
    val id: String,
    val name: String,
    val description: String = "",
    val type: String = "macro", // "macro" | "shell"
    val trigger: String = "manual", // "manual" | "on_app_start" | "on_connect" | "on_server_start"
    val code: String = "",
    val lastRunAt: String = "",
    val lastExitCode: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("description", description)
        .put("type", type)
        .put("trigger", trigger)
        .put("code", code)
        .put("lastRunAt", lastRunAt)
        .put("lastExitCode", lastExitCode ?: JSONObject.NULL)

    companion object {
        val VALID_TYPES = listOf("macro", "shell")
        val VALID_TRIGGERS = listOf("manual", "on_app_start", "on_connect", "on_server_start")

        fun fromJson(obj: JSONObject): UserScript = UserScript(
            id = obj.optString("id").ifBlank { "s-${UUID.randomUUID().toString().take(8)}" },
            name = obj.optString("name", "Unbenanntes Skript"),
            description = obj.optString("description", ""),
            type = obj.optString("type", "macro").ifBlank { "macro" },
            trigger = obj.optString("trigger", "manual").ifBlank { "manual" },
            code = obj.optString("code", ""),
            lastRunAt = obj.optString("lastRunAt", ""),
            lastExitCode = if (obj.isNull("lastExitCode")) null else obj.optInt("lastExitCode"),
        )
    }
}

data class ScriptExecutionResult(
    val scriptId: String,
    val scriptName: String,
    val exitCode: Int,
    val outputLines: List<String>,
    val executedAt: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("scriptId", scriptId)
        .put("scriptName", scriptName)
        .put("exitCode", exitCode)
        .put("executedAt", executedAt)
        .put("output", JSONArray(outputLines))
}

/**
 * Runtime hooks allowing user macros to control Cast, DashHub server, and Dashboard layout
 * directly on the device without recompiling the APK.
 */
interface ScriptRuntimeBridge {
    fun getDashHubUrl(): String
    fun startDashHubServer(port: Int?): String
    fun stopDashHubServer()
    fun connectCast(host: String, port: Int)
    fun castUrl(url: String)
    fun setVolume(percent: Int)
    fun setMuted(muted: Boolean)
    fun stopCastApp()
    fun addDashboardNote(title: String, body: String)
    fun playMediaStream(url: String) {}
    fun stopMediaStream() {}
    fun triggerIotDevice(deviceId: String, action: String) {}
    fun askLocalAi(prompt: String): String = ""
}

/**
 * Persistent script/macro repository (`scripts.json`) and live execution engine supporting
 * both Nest Hub Macros and local Android shell scripts (`/system/bin/sh` or `/bin/sh`).
 */
class ScriptManager(
    private val scriptsFile: File,
    private val workDir: File,
    private val logger: DebugLogStore,
    private val runtimeBridge: ScriptRuntimeBridge,
) {
    private val lock = Any()
    private val listeners = mutableListOf<(List<UserScript>) -> Unit>()
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    @Volatile
    private var scripts: List<UserScript> = loadFromDisk()

    @Volatile
    var revision: Long = 1L
        private set

    fun listScripts(): List<UserScript> = scripts

    fun getScript(id: String): UserScript? = scripts.firstOrNull { it.id == id }

    fun addListener(listener: (List<UserScript>) -> Unit) {
        synchronized(lock) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: (List<UserScript>) -> Unit) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    fun saveScript(script: UserScript): UserScript {
        val clean = if (script.id.isBlank()) {
            script.copy(id = "s-${UUID.randomUUID().toString().take(8)}")
        } else {
            script
        }
        val updatedList: List<UserScript>
        val notifyList: List<(List<UserScript>) -> Unit>
        synchronized(lock) {
            val exists = scripts.any { it.id == clean.id }
            updatedList = if (exists) {
                scripts.map { if (it.id == clean.id) clean else it }
            } else {
                scripts + clean
            }
            saveToDiskLocked(updatedList)
            scripts = updatedList
            revision += 1L
            notifyList = listeners.toList()
        }
        logger.log("Skript gespeichert: '${clean.name}' (${clean.type}, Trigger=${clean.trigger}).", "INFO", "SCRIPT")
        notifyList.forEach { runCatching { it(updatedList) } }
        return clean
    }

    fun deleteScript(scriptId: String): Boolean {
        val updatedList: List<UserScript>
        val removed: Boolean
        val notifyList: List<(List<UserScript>) -> Unit>
        synchronized(lock) {
            val before = scripts.size
            updatedList = scripts.filterNot { it.id == scriptId }
            removed = updatedList.size < before
            if (removed) {
                saveToDiskLocked(updatedList)
                scripts = updatedList
                revision += 1L
            }
            notifyList = listeners.toList()
        }
        if (removed) {
            logger.log("Skript gelöscht (id=$scriptId).", "INFO", "SCRIPT")
            notifyList.forEach { runCatching { it(updatedList) } }
        }
        return removed
    }

    fun executeById(scriptId: String, sourceEvent: String = "manual"): ScriptExecutionResult {
        val script = getScript(scriptId)
            ?: throw IllegalArgumentException("Skript nicht gefunden: $scriptId")
        return execute(script, sourceEvent)
    }

    fun triggerEvent(eventName: String): List<ScriptExecutionResult> {
        val matching = scripts.filter { it.trigger == eventName }
        if (matching.isEmpty()) return emptyList()
        logger.log("Event '$eventName' ausgelöst -> starte ${matching.size} Skript(e).", "CMD", "SCRIPT")
        return matching.map { execute(it, sourceEvent = eventName) }
    }

    fun execute(script: UserScript, sourceEvent: String = "manual"): ScriptExecutionResult {
        val ts = synchronized(lock) { dateFmt.format(Date()) }
        logger.log(
            "Führe Skript aus: '${script.name}' [${script.type}] (Trigger=$sourceEvent)",
            "CMD",
            "SCRIPT",
        )
        val output = mutableListOf<String>()
        val exitCode = try {
            when (script.type.lowercase(Locale.US)) {
                "shell" -> runShellScript(script, output)
                else -> runMacroScript(script, output)
            }
        } catch (e: Exception) {
            val errLine = "Fehler: ${e.message}"
            output.add(errLine)
            logger.log(errLine, "ERROR", "SCRIPT")
            1
        }

        // Persist last run metadata
        val updatedList: List<UserScript>
        val notifyList: List<(List<UserScript>) -> Unit>
        synchronized(lock) {
            updatedList = scripts.map {
                if (it.id == script.id) it.copy(lastRunAt = ts, lastExitCode = exitCode) else it
            }
            saveToDiskLocked(updatedList)
            scripts = updatedList
            revision += 1L
            notifyList = listeners.toList()
        }
        notifyList.forEach { runCatching { it(updatedList) } }

        logger.log(
            "Skript '${script.name}' beendet (RC=$exitCode).",
            if (exitCode == 0) "INFO" else "ERROR",
            "SCRIPT",
        )
        return ScriptExecutionResult(
            scriptId = script.id,
            scriptName = script.name,
            exitCode = exitCode,
            outputLines = output,
            executedAt = ts,
        )
    }

    private fun runMacroScript(script: UserScript, output: MutableList<String>): Int {
        val lines = script.code.lines()
        for ((index, rawLine) in lines.withIndex()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("//")) continue

            val expanded = trimmed.replace("\$DASHHUB_URL", runtimeBridge.getDashHubUrl())
            val spaceIdx = expanded.indexOf(' ')
            val cmd = (if (spaceIdx < 0) expanded else expanded.substring(0, spaceIdx)).uppercase(Locale.US)
            val arg = if (spaceIdx < 0) "" else expanded.substring(spaceIdx + 1).trim()

            try {
                when (cmd) {
                    "LOG" -> {
                        output.add(arg)
                        logger.log("[MACRO] $arg", "INFO", "SCRIPT")
                    }
                    "SLEEP" -> {
                        val ms = (arg.toLongOrNull() ?: 500L).coerceIn(10L, 30_000L)
                        output.add("SLEEP ${ms}ms")
                        Thread.sleep(ms)
                    }
                    "DASHHUB_START" -> {
                        val port = arg.toIntOrNull()
                        val url = runtimeBridge.startDashHubServer(port)
                        val msg = "DashHub gestartet: $url"
                        output.add(msg)
                        logger.log("[MACRO] $msg", "INFO", "SCRIPT")
                    }
                    "DASHHUB_STOP" -> {
                        runtimeBridge.stopDashHubServer()
                        output.add("DashHub gestoppt")
                    }
                    "CONNECT" -> {
                        val parts = arg.split(Regex("\\s+")).filter { it.isNotBlank() }
                        val host = parts.getOrNull(0)
                            ?: throw IllegalArgumentException("CONNECT benötigt <host> [port]")
                        val port = parts.getOrNull(1)?.toIntOrNull() ?: 8009
                        runtimeBridge.connectCast(host, port)
                        output.add("Verbunden mit $host:$port")
                    }
                    "CAST" -> {
                        require(arg.isNotEmpty()) { "CAST benötigt eine URL" }
                        runtimeBridge.castUrl(arg)
                        output.add("Cast gesendet: $arg")
                    }
                    "VOLUME" -> {
                        val pct = arg.toIntOrNull()
                            ?: throw IllegalArgumentException("VOLUME benötigt 0..100")
                        runtimeBridge.setVolume(pct.coerceIn(0, 100))
                        output.add("Lautstärke: ${pct.coerceIn(0, 100)}%")
                    }
                    "MUTE" -> {
                        val muted = arg.equals("true", ignoreCase = true) || arg == "1"
                        runtimeBridge.setMuted(muted)
                        output.add("Mute: $muted")
                    }
                    "STOP_APP" -> {
                        runtimeBridge.stopCastApp()
                        output.add("Aktive Cast-App gestoppt")
                    }
                    "ADD_NOTE" -> {
                        val parts = arg.split("|", limit = 2)
                        val title = parts[0].trim().ifEmpty { "Makro-Notiz" }
                        val body = parts.getOrNull(1)?.trim().orEmpty()
                        runtimeBridge.addDashboardNote(title, body)
                        output.add("Notiz-Kachel erstellt: $title")
                    }
                    "HTTP_GET" -> {
                        require(arg.startsWith("http://") || arg.startsWith("https://")) {
                            "HTTP_GET benötigt eine http(s)-URL"
                        }
                        val conn = (URL(arg).openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            connectTimeout = 8000
                            readTimeout = 8000
                        }
                        val code = conn.responseCode
                        val line = "HTTP_GET $arg -> HTTP $code"
                        output.add(line)
                        logger.log("[MACRO] $line", if (code in 200..299) "INFO" else "WARN", "SCRIPT")
                    }
                    "HTTP_POST" -> {
                        val firstSpace = arg.indexOf(' ')
                        val urlStr = if (firstSpace < 0) arg else arg.substring(0, firstSpace)
                        val body = if (firstSpace < 0) "{}" else arg.substring(firstSpace + 1).trim()
                        require(urlStr.startsWith("http://") || urlStr.startsWith("https://")) {
                            "HTTP_POST benötigt eine http(s)-URL"
                        }
                        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            doOutput = true
                            connectTimeout = 8000
                            readTimeout = 8000
                            setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        }
                        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                        val code = conn.responseCode
                        val line = "HTTP_POST $urlStr -> HTTP $code"
                        output.add(line)
                        logger.log("[MACRO] $line", if (code in 200..299) "INFO" else "WARN", "SCRIPT")
                    }
                    "MEDIA_PLAY" -> {
                        require(arg.isNotEmpty()) { "MEDIA_PLAY benötigt eine Stream-/YouTube-URL" }
                        runtimeBridge.playMediaStream(arg)
                        output.add("Media-Player gestartet: $arg")
                    }
                    "MEDIA_STOP" -> {
                        runtimeBridge.stopMediaStream()
                        output.add("Media-Player gestoppt")
                    }
                    "IOT_ACTION" -> {
                        val parts = arg.split(Regex("\\s+")).filter { it.isNotBlank() }
                        val devId = parts.getOrNull(0)
                            ?: throw IllegalArgumentException("IOT_ACTION benötigt <deviceId> [toggle|on|off]")
                        val act = parts.getOrNull(1) ?: "toggle"
                        runtimeBridge.triggerIotDevice(devId, act)
                        output.add("IoT-Aktion ausgeführt: $devId -> $act")
                    }
                    "AI_ASK" -> {
                        require(arg.isNotEmpty()) { "AI_ASK benötigt einen Prompt" }
                        val reply = runtimeBridge.askLocalAi(arg)
                        output.add("KI: $reply")
                    }
                    else -> {
                        val err = "Zeile ${index + 1}: Unbekannter Makro-Befehl '$cmd'"
                        output.add(err)
                        logger.log(err, "ERROR", "SCRIPT")
                        return 2
                    }
                }
            } catch (e: Exception) {
                val err = "Zeile ${index + 1} ($cmd): ${e.message}"
                output.add(err)
                logger.log(err, "ERROR", "SCRIPT")
                return 1
            }
        }
        return 0
    }

    private fun runShellScript(script: UserScript, output: MutableList<String>): Int {
        val shellBin = when {
            File("/system/bin/sh").exists() -> "/system/bin/sh"
            File("/bin/sh").exists() -> "/bin/sh"
            else -> "sh"
        }
        val scriptDir = File(workDir, "user_scripts").apply { mkdirs() }
        val tmpScript = File(scriptDir, "${script.id}.sh")
        tmpScript.writeText(script.code.replace("\r\n", "\n") + "\n", Charsets.UTF_8)

        val pb = ProcessBuilder(shellBin, tmpScript.absolutePath)
            .directory(workDir)
            .redirectErrorStream(true)
        pb.environment()["DASHHUB_URL"] = runtimeBridge.getDashHubUrl()
        pb.environment()["SCRIPT_NAME"] = script.name

        val proc = pb.start()
        BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                output.add(line)
                logger.log("[SH] $line", "INFO", "SCRIPT")
            }
        }
        return proc.waitFor()
    }

    fun reloadFromDisk(): List<UserScript> {
        val reloaded = loadFromDisk()
        val notifyList: List<(List<UserScript>) -> Unit>
        synchronized(lock) {
            scripts = reloaded
            revision += 1L
            notifyList = listeners.toList()
        }
        logger.log("Skripte neu von Disk geladen (${reloaded.size} Einträge).", "INFO", "SCRIPT")
        notifyList.forEach { runCatching { it(reloaded) } }
        return reloaded
    }

    private fun loadFromDisk(): List<UserScript> {
        synchronized(lock) {
            if (!scriptsFile.exists()) {
                val defaults = defaultScripts()
                saveToDiskLocked(defaults)
                return defaults
            }
            return try {
                val arr = JSONArray(scriptsFile.readText(Charsets.UTF_8))
                val loaded = mutableListOf<UserScript>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    loaded.add(UserScript.fromJson(obj))
                }
                loaded
            } catch (e: Exception) {
                logger.log("scripts.json fehlerhaft, lade Standard-Skripte: ${e.message}", "WARN", "SCRIPT")
                val defaults = defaultScripts()
                saveToDiskLocked(defaults)
                defaults
            }
        }
    }

    private fun saveToDiskLocked(list: List<UserScript>) {
        scriptsFile.parentFile?.mkdirs()
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val tmp = File(scriptsFile.parentFile, "${scriptsFile.name}.tmp")
        tmp.writeText(arr.toString(2) + "\n", Charsets.UTF_8)
        if (!tmp.renameTo(scriptsFile)) {
            scriptsFile.writeText(arr.toString(2) + "\n", Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        fun defaultScripts(): List<UserScript> = listOf(
            UserScript(
                id = "s-start-dashhub",
                name = "DashHub starten & auf Nest Hub casten",
                description = "Startet den lokalen DashHub-Server und sendet die URL an den verbundenen Nest Hub.",
                type = "macro",
                trigger = "manual",
                code = """
                    # Startet DashHub und castet auf den Nest Hub
                    LOG Starte DashHub-Makro...
                    DASHHUB_START 8765
                    CAST ${'$'}DASHHUB_URL
                    LOG Dashboard erfolgreich geladen!
                """.trimIndent(),
            ),
            UserScript(
                id = "s-shell-sysinfo",
                name = "Lokale System- & Netzwerk-Info (Shell)",
                description = "Führt lokale Shell-Befehle direkt auf dem Android-Gerät aus und protokolliert sie in debug.log.",
                type = "shell",
                trigger = "manual",
                code = """
                    echo "=== Lokale Geräte-Diagnose ==="
                    uname -a
                    date
                    echo "DashHub URL: ${'$'}DASHHUB_URL"
                """.trimIndent(),
            ),
            UserScript(
                id = "s-event-connect",
                name = "Auto-Log bei Nest-Hub-Verbindung",
                description = "Wird automatisch beim Event on_connect ausgelöst.",
                type = "macro",
                trigger = "on_connect",
                code = """
                    LOG Event on_connect erkannt: Nest Hub ist bereit für DashHub (${'$'}DASHHUB_URL).
                """.trimIndent(),
            ),
        )
    }
}
