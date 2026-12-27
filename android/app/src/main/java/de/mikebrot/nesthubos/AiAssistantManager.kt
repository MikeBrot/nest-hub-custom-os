package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class AiConfig(
    val provider: String = "ollama", // "ollama" | "openai_compat"
    val baseUrl: String = "http://127.0.0.1:11434",
    val model: String = "llama3.2",
    val apiKey: String = "",
    val avatarName: String = "Nexus KI",
    val avatarStyle: String = "holo_core", // "holo_core" | "cyber_orb" | "assistant_face"
    val ttsEnabled: Boolean = true,
    val systemPrompt: String = "Du bist der lokale Smart-Display-Assistent auf dem Google Nest Hub (Nest Hub Custom OS). Antworte präzise und freundlich auf Deutsch.",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("provider", provider)
        .put("baseUrl", baseUrl)
        .put("model", model)
        .put("apiKey", apiKey)
        .put("avatarName", avatarName)
        .put("avatarStyle", avatarStyle)
        .put("ttsEnabled", ttsEnabled)
        .put("systemPrompt", systemPrompt)

    companion object {
        val VALID_PROVIDERS = listOf("ollama", "openai_compat")
        val VALID_AVATAR_STYLES = listOf("holo_core", "cyber_orb", "assistant_face")

        fun fromJson(obj: JSONObject): AiConfig = AiConfig(
            provider = obj.optString("provider", "ollama").takeIf { it in VALID_PROVIDERS } ?: "ollama",
            baseUrl = obj.optString("baseUrl", "http://127.0.0.1:11434").ifBlank { "http://127.0.0.1:11434" },
            model = obj.optString("model", "llama3.2").ifBlank { "llama3.2" },
            apiKey = obj.optString("apiKey", ""),
            avatarName = obj.optString("avatarName", "Nexus KI").ifBlank { "Nexus KI" },
            avatarStyle = obj.optString("avatarStyle", "holo_core").takeIf { it in VALID_AVATAR_STYLES } ?: "holo_core",
            ttsEnabled = obj.optBoolean("ttsEnabled", true),
            systemPrompt = obj.optString(
                "systemPrompt",
                "Du bist der lokale Smart-Display-Assistent auf dem Google Nest Hub (Nest Hub Custom OS). Antworte präzise und freundlich auf Deutsch.",
            ),
        )
    }
}

data class AiMessageEntry(
    val role: String, // "user" | "assistant"
    val content: String,
    val timestamp: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("role", role)
        .put("content", content)
        .put("timestamp", timestamp)
}

data class AvatarLiveState(
    val status: String = "idle", // "idle" | "thinking" | "speaking" | "error"
    val lastUserPrompt: String = "",
    val lastAssistantReply: String = "Bereit für Sprach- oder Textbefehle.",
    val executedActions: List<String> = emptyList(),
    val revision: Long = 1L,
) {
    fun toJson(config: AiConfig, history: List<AiMessageEntry>): JSONObject {
        val histArr = JSONArray()
        history.takeLast(12).forEach { histArr.put(it.toJson()) }
        return JSONObject()
            .put("status", status)
            .put("avatarName", config.avatarName)
            .put("avatarStyle", config.avatarStyle)
            .put("ttsEnabled", config.ttsEnabled)
            .put("provider", config.provider)
            .put("model", config.model)
            .put("lastUserPrompt", lastUserPrompt)
            .put("lastAssistantReply", lastAssistantReply)
            .put("executedActions", JSONArray(executedActions))
            .put("history", histArr)
            .put("revision", revision)
    }
}

/**
 * Connects dashboard widgets, universal buttons, and the live 3D Avatar window to real
 * local AI servers (Ollama `/api/chat` & OpenAI-compatible `/v1/chat/completions` such as
 * LM Studio, llama.cpp, vLLM, LocalAI, OpenWebUI).
 */
class AiAssistantManager(
    private val configFile: File,
    private val logger: DebugLogStore,
    private val actionBridge: ((String) -> String?)? = null,
) {
    private val lock = Any()
    private val history = mutableListOf<AiMessageEntry>()
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)

    @Volatile private var config: AiConfig = loadConfig()
    @Volatile private var liveState: AvatarLiveState = AvatarLiveState()

    fun getConfig(): AiConfig = config

    fun getLiveState(): AvatarLiveState = liveState

    fun getStateJson(): JSONObject = synchronized(lock) {
        liveState.toJson(config, history.toList())
    }

    fun saveConfig(newConfig: AiConfig) {
        synchronized(lock) {
            config = newConfig
            configFile.parentFile?.mkdirs()
            configFile.writeText(newConfig.toJson().toString(2) + "\n", Charsets.UTF_8)
            liveState = liveState.copy(revision = liveState.revision + 1L)
        }
        logger.log(
            "KI-Konfiguration gespeichert: ${newConfig.provider} @ ${newConfig.baseUrl} (Modell: ${newConfig.model}, Avatar: ${newConfig.avatarStyle})",
            "INFO",
            "AI",
        )
    }

    fun clearHistory() {
        synchronized(lock) {
            history.clear()
            liveState = AvatarLiveState(revision = liveState.revision + 1L)
        }
        logger.log("KI-Chatverlauf zurückgesetzt.", "INFO", "AI")
    }

    fun listAvailableModels(): List<String> {
        val cfg = config
        val cleanBase = cfg.baseUrl.trim().trimEnd('/')
        return if (cfg.provider == "ollama") {
            val json = httpRequest("GET", "$cleanBase/api/tags", cfg.apiKey, null)
            val arr = json.optJSONArray("models") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val name = arr.optJSONObject(i)?.optString("name").orEmpty()
                    if (name.isNotBlank()) add(name)
                }
            }
        } else {
            val modelsUrl = if (cleanBase.endsWith("/v1")) "$cleanBase/models" else "$cleanBase/v1/models"
            val json = httpRequest("GET", modelsUrl, cfg.apiKey, null)
            val arr = json.optJSONArray("data") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val id = arr.optJSONObject(i)?.optString("id").orEmpty()
                    if (id.isNotBlank()) add(id)
                }
            }
        }
    }

    fun sendPrompt(prompt: String): AvatarLiveState {
        val cleanPrompt = prompt.trim()
        require(cleanPrompt.isNotEmpty()) { "KI-Prompt darf nicht leer sein." }

        val cfg = config
        val now = synchronized(lock) { timeFmt.format(Date()) }
        synchronized(lock) {
            history.add(AiMessageEntry("user", cleanPrompt, now))
            liveState = liveState.copy(
                status = "thinking",
                lastUserPrompt = cleanPrompt,
                executedActions = emptyList(),
                revision = liveState.revision + 1L,
            )
        }

        logger.log("Sende KI-Anfrage [${cfg.provider}/${cfg.model}]: $cleanPrompt", "CMD", "AI")

        return try {
            val rawReply = if (cfg.provider == "ollama") {
                callOllamaChat(cfg)
            } else {
                callOpenAiCompatChat(cfg)
            }

            // Execute optional inline [ACTION:...] directives emitted by the AI or prompt hooks
            val executed = mutableListOf<String>()
            val actionRegex = Regex("""\[ACTION:([^\]]+)\]""")
            actionRegex.findAll(rawReply).forEach { match ->
                val directive = match.groupValues[1].trim()
                val res = runCatching { actionBridge?.invoke(directive) }.getOrNull()
                if (!res.isNullOrBlank()) {
                    executed.add(res)
                }
            }
            val cleanReply = rawReply.replace(actionRegex, "").trim().ifEmpty { rawReply.trim() }

            val replyTs = synchronized(lock) { timeFmt.format(Date()) }
            val nextState: AvatarLiveState
            synchronized(lock) {
                history.add(AiMessageEntry("assistant", cleanReply, replyTs))
                while (history.size > 24) history.removeAt(0)
                nextState = liveState.copy(
                    status = "speaking",
                    lastAssistantReply = cleanReply,
                    executedActions = executed,
                    revision = liveState.revision + 1L,
                )
                liveState = nextState
            }
            logger.log("KI-Antwort (${cleanReply.length} Zeichen): ${cleanReply.take(120)}", "INFO", "AI")
            nextState
        } catch (e: Exception) {
            val errMsg = "KI-Endpunkt nicht erreichbar (${cfg.baseUrl}): ${e.message}"
            logger.log(errMsg, "WARN", "AI")
            val errState: AvatarLiveState
            synchronized(lock) {
                errState = liveState.copy(
                    status = "error",
                    lastAssistantReply = errMsg,
                    revision = liveState.revision + 1L,
                )
                liveState = errState
            }
            errState
        }
    }

    private fun callOllamaChat(cfg: AiConfig): String {
        val cleanBase = cfg.baseUrl.trim().trimEnd('/')
        val msgs = buildMessagesArray(cfg)
        val body = JSONObject()
            .put("model", cfg.model)
            .put("messages", msgs)
            .put("stream", false)
            .toString()
        val resp = httpRequest("POST", "$cleanBase/api/chat", cfg.apiKey, body)
        return resp.optJSONObject("message")?.optString("content")
            ?: resp.optString("response", "").ifEmpty {
                throw IllegalStateException("Leere Antwort von Ollama erhalten.")
            }
    }

    private fun callOpenAiCompatChat(cfg: AiConfig): String {
        val cleanBase = cfg.baseUrl.trim().trimEnd('/')
        val endpoint = if (cleanBase.endsWith("/chat/completions")) {
            cleanBase
        } else if (cleanBase.endsWith("/v1")) {
            "$cleanBase/chat/completions"
        } else {
            "$cleanBase/v1/chat/completions"
        }
        val msgs = buildMessagesArray(cfg)
        val body = JSONObject()
            .put("model", cfg.model)
            .put("messages", msgs)
            .put("stream", false)
            .toString()
        val resp = httpRequest("POST", endpoint, cfg.apiKey, body)
        val choices = resp.optJSONArray("choices")
        val content = choices?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
        if (content.isEmpty()) {
            throw IllegalStateException("Keine gültige Antwort vom OpenAI-kompatiblen Endpunkt.")
        }
        return content
    }

    private fun buildMessagesArray(cfg: AiConfig): JSONArray {
        val arr = JSONArray()
        if (cfg.systemPrompt.isNotBlank()) {
            arr.put(JSONObject().put("role", "system").put("content", cfg.systemPrompt))
        }
        val snapshot = synchronized(lock) { history.takeLast(10) }
        snapshot.forEach { entry ->
            arr.put(JSONObject().put("role", entry.role).put("content", entry.content))
        }
        return arr
    }

    private fun httpRequest(
        method: String,
        urlStr: String,
        apiKey: String,
        body: String?,
    ): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 8000
            readTimeout = 45_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "NestHubCustomOS-AI/1.6")
            if (apiKey.isNotBlank()) {
                setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
            }
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code: ${text.take(140)}")
            }
            return JSONObject(text)
        } finally {
            conn.disconnect()
        }
    }

    fun reloadFromDisk(): AiConfig {
        val reloaded = loadConfig()
        synchronized(lock) {
            config = reloaded
            liveState = liveState.copy(revision = liveState.revision + 1L)
        }
        logger.log("KI-Konfiguration neu von Disk geladen (${reloaded.provider} / ${reloaded.model}).", "INFO", "AI")
        return reloaded
    }

    private fun loadConfig(): AiConfig {
        synchronized(lock) {
            if (!configFile.exists()) return AiConfig()
            return try {
                AiConfig.fromJson(JSONObject(configFile.readText(Charsets.UTF_8)))
            } catch (_: Exception) {
                AiConfig()
            }
        }
    }
}
