package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class MediaPreset(
    val id: String,
    val title: String,
    val category: String, // "webradio" | "youtube" | "ytmusic" | "stream"
    val url: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("category", category)
        .put("url", url)
}

data class MediaPlayerState(
    val active: Boolean = false,
    val miniPlayerOpen: Boolean = false,
    val playing: Boolean = false,
    val title: String = "Kein Stream aktiv",
    val rawUrl: String = "",
    val embedUrl: String = "",
    val playerKind: String = "audio", // "audio" | "video" | "youtube" | "iframe"
    val volumePercent: Int = 75,
    val revision: Long = 1L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("active", active)
        .put("miniPlayerOpen", miniPlayerOpen)
        .put("playing", playing)
        .put("title", title)
        .put("rawUrl", rawUrl)
        .put("embedUrl", embedUrl)
        .put("playerKind", playerKind)
        .put("volumePercent", volumePercent.coerceIn(0, 100))
        .put("revision", revision)

    companion object {
        fun fromJson(obj: JSONObject): MediaPlayerState = MediaPlayerState(
            active = obj.optBoolean("active", false),
            miniPlayerOpen = obj.optBoolean("miniPlayerOpen", false),
            playing = obj.optBoolean("playing", false),
            title = obj.optString("title", "Kein Stream aktiv"),
            rawUrl = obj.optString("rawUrl", ""),
            embedUrl = obj.optString("embedUrl", ""),
            playerKind = obj.optString("playerKind", "audio"),
            volumePercent = obj.optInt("volumePercent", 75).coerceIn(0, 100),
            revision = obj.optLong("revision", 1L),
        )
    }
}

/**
 * Controls embedded Web-Players (YouTube, YouTube Music, Webradio, HLS/MP3/MP4 IP streams)
 * and the floating Mini-Player window on the Nest Hub display, persisted in `media_state.json`.
 */
class MediaStreamController(
    private val stateFile: File,
    private val logger: DebugLogStore,
) {
    private val lock = Any()
    private val listeners = mutableListOf<(MediaPlayerState) -> Unit>()

    @Volatile
    private var state: MediaPlayerState = loadFromDisk()

    fun getState(): MediaPlayerState = state

    fun addListener(listener: (MediaPlayerState) -> Unit) {
        synchronized(lock) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: (MediaPlayerState) -> Unit) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    fun playStream(
        url: String,
        title: String = "",
        openMiniPlayer: Boolean = true,
    ): MediaPlayerState {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "Stream-URL muss mit http:// oder https:// beginnen."
        }
        val (kind, embed) = resolvePlayerKindAndEmbedUrl(cleanUrl)
        val resolvedTitle = title.trim().ifEmpty { inferTitleFromUrl(cleanUrl, kind) }

        return updateState("Starte Stream '$resolvedTitle' [$kind]: $cleanUrl") { cur ->
            cur.copy(
                active = true,
                miniPlayerOpen = openMiniPlayer,
                playing = true,
                title = resolvedTitle,
                rawUrl = cleanUrl,
                embedUrl = embed,
                playerKind = kind,
            )
        }
    }

    fun setPlaying(playing: Boolean): MediaPlayerState {
        return updateState("Wiedergabe ${if (playing) "fortgesetzt" else "pausiert"}") { cur ->
            cur.copy(playing = playing, active = cur.rawUrl.isNotBlank())
        }
    }

    fun stopStream(closeMini: Boolean = false): MediaPlayerState {
        return updateState("Stream gestoppt") { cur ->
            cur.copy(
                playing = false,
                active = false,
                miniPlayerOpen = if (closeMini) false else cur.miniPlayerOpen,
            )
        }
    }

    fun setMiniPlayerOpen(open: Boolean): MediaPlayerState {
        return updateState("Mini-Player ${if (open) "geöffnet" else "geschlossen"}") { cur ->
            cur.copy(miniPlayerOpen = open)
        }
    }

    fun setVolume(percent: Int): MediaPlayerState {
        val clamped = percent.coerceIn(0, 100)
        return updateState("Web-Player Lautstärke auf $clamped% gesetzt") { cur ->
            cur.copy(volumePercent = clamped)
        }
    }

    fun handleControlJson(req: JSONObject): MediaPlayerState {
        val action = req.optString("action", "play").lowercase(Locale.US)
        return when (action) {
            "play", "load" -> {
                val url = req.optString("url", state.rawUrl)
                val title = req.optString("title", "")
                val openMini = req.optBoolean("openMini", true)
                if (url.isNotBlank() && url != state.rawUrl) {
                    playStream(url, title, openMini)
                } else if (url.isNotBlank()) {
                    playStream(url, title.ifEmpty { state.title }, openMini)
                } else {
                    setPlaying(true)
                }
            }
            "pause" -> setPlaying(false)
            "toggle" -> setPlaying(!state.playing)
            "stop" -> stopStream(closeMini = req.optBoolean("closeMini", false))
            "close_mini" -> stopStream(closeMini = true)
            "open_mini" -> setMiniPlayerOpen(true)
            "volume" -> setVolume(req.optInt("volumePercent", 75))
            else -> state
        }
    }

    private fun updateState(
        logMsg: String,
        transform: (MediaPlayerState) -> MediaPlayerState,
    ): MediaPlayerState {
        val next: MediaPlayerState
        val notify: List<(MediaPlayerState) -> Unit>
        synchronized(lock) {
            next = transform(state).copy(revision = state.revision + 1L)
            saveToDiskLocked(next)
            state = next
            notify = listeners.toList()
        }
        logger.log(logMsg, "INFO", "MEDIA")
        notify.forEach { runCatching { it(next) } }
        return next
    }

    fun reloadFromDisk(): MediaPlayerState {
        val reloaded = loadFromDisk()
        val notify: List<(MediaPlayerState) -> Unit>
        synchronized(lock) {
            state = reloaded.copy(revision = state.revision + 1L)
            notify = listeners.toList()
        }
        logger.log("Media-Status neu von Disk geladen.", "INFO", "MEDIA")
        notify.forEach { runCatching { it(state) } }
        return state
    }

    private fun loadFromDisk(): MediaPlayerState {
        synchronized(lock) {
            if (!stateFile.exists()) return MediaPlayerState()
            return try {
                MediaPlayerState.fromJson(JSONObject(stateFile.readText(Charsets.UTF_8)))
            } catch (_: Exception) {
                MediaPlayerState()
            }
        }
    }

    private fun saveToDiskLocked(s: MediaPlayerState) {
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(s.toJson().toString(2) + "\n", Charsets.UTF_8)
    }

    companion object {
        val BUILTIN_PRESETS: List<MediaPreset> = listOf(
            MediaPreset(
                id = "radio-dlf",
                title = "Deutschlandfunk Live (MP3)",
                category = "webradio",
                url = "https://st01.sslstream.dlf.de/dlf/01/128/mp3/stream.mp3",
            ),
            MediaPreset(
                id = "radio-somafm-groovesalad",
                title = "SomaFM Groove Salad (Chill/Ambient)",
                category = "webradio",
                url = "https://ice2.somafm.com/groovesalad-128-mp3",
            ),
            MediaPreset(
                id = "radio-somafm-defcon",
                title = "SomaFM DEF CON Radio (Electronic)",
                category = "webradio",
                url = "https://ice2.somafm.com/defcon-128-mp3",
            ),
            MediaPreset(
                id = "radio-paradise",
                title = "Radio Paradise Main Mix (AAC)",
                category = "webradio",
                url = "https://stream.radioparadise.com/aac-128",
            ),
            MediaPreset(
                id = "yt-lofi",
                title = "YouTube Lofi Hip Hop Stream",
                category = "youtube",
                url = "https://www.youtube.com/watch?v=jfKfPfyJRdk",
            ),
            MediaPreset(
                id = "radio-dlf-nova",
                title = "Deutschlandfunk Nova (MP3 Stream)",
                category = "webradio",
                url = "https://st03.sslstream.dlf.de/dlf/03/128/mp3/stream.mp3",
            ),
        )

        fun presetsJsonArray(): JSONArray {
            val arr = JSONArray()
            BUILTIN_PRESETS.forEach { arr.put(it.toJson()) }
            return arr
        }

        fun resolvePlayerKindAndEmbedUrl(rawUrl: String): Pair<String, String> {
            val lower = rawUrl.lowercase(Locale.US)

            // YouTube video or playlist extraction -> privacy-enhanced embed player
            extractYouTubeEmbed(rawUrl)?.let { embed ->
                return "youtube" to embed
            }

            if (lower.contains("music.youtube.com")) {
                return "iframe" to rawUrl
            }

            val cleanPath = lower.substringBefore("?").substringBefore("#")
            if (cleanPath.endsWith(".mp3") ||
                cleanPath.endsWith(".aac") ||
                cleanPath.endsWith(".ogg") ||
                cleanPath.endsWith(".opus") ||
                cleanPath.endsWith(".flac") ||
                cleanPath.endsWith(".wav") ||
                lower.contains("icecast") ||
                lower.contains("somafm.com") ||
                lower.contains("radioparadise.com") ||
                lower.contains("sslstream")
            ) {
                return "audio" to rawUrl
            }

            if (cleanPath.endsWith(".mp4") ||
                cleanPath.endsWith(".webm") ||
                cleanPath.endsWith(".m3u8") ||
                cleanPath.endsWith(".mkv")
            ) {
                return "video" to rawUrl
            }

            return "iframe" to rawUrl
        }

        fun extractYouTubeEmbed(url: String): String? {
            val trimmed = url.trim()
            val ytEmbedRegex = Regex("""youtube(?:-nocookie)?\.com/embed/([a-zA-Z0-9_-]{6,})""")
            ytEmbedRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                return "https://www.youtube-nocookie.com/embed/$id?autoplay=1&rel=0"
            }

            val shortRegex = Regex("""youtu\.be/([a-zA-Z0-9_-]{6,})""")
            shortRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                return "https://www.youtube-nocookie.com/embed/$id?autoplay=1&rel=0"
            }

            val watchRegex = Regex("""[?&]v=([a-zA-Z0-9_-]{6,})""")
            if (trimmed.contains("youtube.com", ignoreCase = true)) {
                watchRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                    return "https://www.youtube-nocookie.com/embed/$id?autoplay=1&rel=0"
                }
                val liveRegex = Regex("""youtube\.com/live/([a-zA-Z0-9_-]{6,})""")
                liveRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { id ->
                    return "https://www.youtube-nocookie.com/embed/$id?autoplay=1&rel=0"
                }
                val listRegex = Regex("""[?&]list=([a-zA-Z0-9_-]{6,})""")
                listRegex.find(trimmed)?.groupValues?.getOrNull(1)?.let { listId ->
                    return "https://www.youtube-nocookie.com/embed/videoseries?list=$listId&autoplay=1"
                }
            }
            return null
        }

        fun inferContentType(rawUrl: String): String {
            val p = rawUrl.lowercase(Locale.US).substringBefore("?")
            return when {
                p.endsWith(".mp3") -> "audio/mpeg"
                p.endsWith(".aac") -> "audio/aac"
                p.endsWith(".ogg") -> "audio/ogg"
                p.endsWith(".flac") -> "audio/flac"
                p.endsWith(".wav") -> "audio/wav"
                p.endsWith(".m3u8") -> "application/x-mpegURL"
                p.endsWith(".webm") -> "video/webm"
                p.endsWith(".mp4") -> "video/mp4"
                else -> "audio/mpeg"
            }
        }

        private fun inferTitleFromUrl(url: String, kind: String): String {
            BUILTIN_PRESETS.firstOrNull { it.url.equals(url, ignoreCase = true) }?.let { return it.title }
            return when (kind) {
                "youtube" -> "YouTube Web-Player"
                "audio" -> "Webradio / Audio-Stream"
                "video" -> "Video-Stream"
                else -> url.substringAfter("://").substringBefore("/")
            }
        }
    }
}
