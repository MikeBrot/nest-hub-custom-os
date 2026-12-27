package de.mikebrot.nesthubos

import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class CastStatusSnapshot(
    val connected: Boolean,
    val host: String = "",
    val port: Int = 8009,
    val displayName: String = "",
    val appId: String = "",
    val transportId: String = "",
    val sessionId: String = "",
    val volumeLevel: Double = 0.5,
    val volumeMuted: Boolean = false,
    val mediaSessionId: Long? = null,
    val mediaPlayerState: String = "IDLE",
    val mediaTitle: String = "",
)

/**
 * Native Google Cast V2 TLS client (port 8009) supporting DashCast (APP_DASHCAST = 84912283),
 * Default Media Receiver (CC1AD845) with real MEDIA_STATUS + PLAY/PAUSE/STOP/SEEK controls,
 * receiver status, volume/mute, app stop, and Keep-Alive re-casting for Google Nest Hub (2nd Gen).
 */
class NestHubCastClient(private val logger: DebugLogStore) {

    companion object {
        const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        const val NS_DASHCAST = "urn:x-cast:com.madmod.dashcast"
        const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
        const val APP_DASHCAST = "84912283"
        const val APP_DEFAULT_MEDIA = "CC1AD845"
        const val SENDER_ID = "sender-0"
        const val RECEIVER_ID = "receiver-0"
    }

    private val lock = Any()
    private val requestId = AtomicInteger(1)
    private val connected = AtomicBoolean(false)

    @Volatile private var socket: SSLSocket? = null
    @Volatile private var outStream: DataOutputStream? = null
    @Volatile private var readerThread: Thread? = null
    @Volatile private var scheduler: ScheduledExecutorService? = null
    @Volatile private var keepAliveTask: ScheduledFuture<*>? = null

    @Volatile private var currentHost: String = ""
    @Volatile private var currentPort: Int = 8009
    @Volatile private var lastStatus = CastStatusSnapshot(connected = false)
    @Volatile var onConnectionLost: ((String) -> Unit)? = null
    private val statusCondition = Object()

    val isConnected: Boolean
        get() = connected.get()

    fun getStatusSnapshot(): CastStatusSnapshot = lastStatus

    fun connect(host: String, port: Int = 8009, timeoutMs: Int = 8000): CastStatusSnapshot {
        val cleanHost = host.trim()
        require(cleanHost.isNotEmpty()) { "Host/IP darf nicht leer sein." }

        disconnect()
        logger.log("Verbinde via Cast V2 TLS mit $cleanHost:$port...", "INFO", "CAST")

        val sslSocket = createCastTlsSocket(cleanHost, port, timeoutMs)
        val input = DataInputStream(sslSocket.inputStream)
        val output = DataOutputStream(sslSocket.outputStream)

        synchronized(lock) {
            socket = sslSocket
            outStream = output
            currentHost = cleanHost
            currentPort = port
            connected.set(true)
            lastStatus = CastStatusSnapshot(connected = true, host = cleanHost, port = port)
        }

        val reader = Thread({ readLoop(input) }, "cast-v2-reader").apply {
            isDaemon = true
            start()
        }
        readerThread = reader

        // Virtual connection handshake + initial status
        sendJson(RECEIVER_ID, NS_CONNECTION, JSONObject().put("type", "CONNECT"))
        requestStatus()

        val exec = Executors.newSingleThreadScheduledExecutor()
        scheduler = exec
        exec.scheduleWithFixedDelay(
            {
                if (connected.get()) {
                    try {
                        sendJson(RECEIVER_ID, NS_HEARTBEAT, JSONObject().put("type", "PING"))
                    } catch (e: Exception) {
                        logger.log("Heartbeat fehlgeschlagen: ${e.message}", "WARN", "CAST")
                    }
                }
            },
            5,
            5,
            TimeUnit.SECONDS,
        )

        waitForStatusUpdate(2000)
        logger.log(
            "Verbunden mit $cleanHost:$port (App: ${lastStatus.displayName.ifEmpty { "Idle" }}).",
            "INFO",
            "CAST",
        )
        return lastStatus
    }

    fun disconnect() {
        stopKeepAlive()
        val wasConnected = connected.getAndSet(false)
        try {
            if (wasConnected) {
                sendJson(RECEIVER_ID, NS_CONNECTION, JSONObject().put("type", "CLOSE"))
            }
        } catch (_: Exception) {
        }
        scheduler?.shutdownNow()
        scheduler = null
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        outStream = null
        readerThread = null
        lastStatus = CastStatusSnapshot(connected = false)
        if (wasConnected) {
            logger.log("Cast V2 Verbindung getrennt.", "INFO", "CAST")
        }
    }

    fun requestStatus() {
        ensureConnected()
        val payload = JSONObject()
            .put("type", "GET_STATUS")
            .put("requestId", requestId.getAndIncrement())
        sendJson(RECEIVER_ID, NS_RECEIVER, payload)
    }

    fun castDashboardUrl(url: String, force: Boolean = true, reloadSeconds: Int = 0) {
        val cleanUrl = url.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "Ziel-URL muss mit http:// oder https:// beginnen."
        }
        ensureConnected()

        logger.log("Starte DashCast ($APP_DASHCAST) für URL: $cleanUrl", "INFO", "CAST")

        val launchPayload = JSONObject()
            .put("type", "LAUNCH")
            .put("appId", APP_DASHCAST)
            .put("requestId", requestId.getAndIncrement())
        sendJson(RECEIVER_ID, NS_RECEIVER, launchPayload)

        // Wait up to 8s for DashCast transportId in RECEIVER_STATUS
        val deadline = System.currentTimeMillis() + 8000L
        var transportId = ""
        while (System.currentTimeMillis() < deadline) {
            val snap = lastStatus
            if (snap.appId == APP_DASHCAST && snap.transportId.isNotEmpty()) {
                transportId = snap.transportId
                break
            }
            waitForStatusUpdate(400)
        }

        if (transportId.isEmpty()) {
            throw IllegalStateException("DashCast lieferte keine transportId innerhalb von 8 Sekunden.")
        }

        // Connect to DashCast app transport and send load_url command (matching pychromecast DashCastController)
        sendJson(transportId, NS_CONNECTION, JSONObject().put("type", "CONNECT"))
        val shouldReload = !force && reloadSeconds > 0
        val reloadMs = if (shouldReload) reloadSeconds * 1000 else 0
        val dashPayload = JSONObject()
            .put("url", cleanUrl)
            .put("force", force)
            .put("reload", shouldReload)
            .put("reload_time", reloadMs)
            .put("requestId", requestId.getAndIncrement())
        sendJson(transportId, NS_DASHCAST, dashPayload)

        logger.log("DashCast-Befehl übermittelt (transportId=$transportId, force=$force).", "INFO", "CAST")
    }

    fun startKeepAlive(url: String, intervalSeconds: Int) {
        stopKeepAlive()
        val safeInterval = intervalSeconds.coerceAtLeast(30).toLong()
        val exec = scheduler ?: return
        logger.log("Keep-Alive aktiviert (alle ${safeInterval}s -> $url).", "INFO", "CAST")
        keepAliveTask = exec.scheduleWithFixedDelay(
            {
                if (connected.get()) {
                    try {
                        castDashboardUrl(url, force = true, reloadSeconds = 0)
                    } catch (e: Exception) {
                        logger.log("Keep-Alive Fehler: ${e.message}", "WARN", "CAST")
                    }
                }
            },
            safeInterval,
            safeInterval,
            TimeUnit.SECONDS,
        )
    }

    fun stopKeepAlive() {
        keepAliveTask?.cancel(false)
        if (keepAliveTask != null) {
            logger.log("Keep-Alive gestoppt.", "INFO", "CAST")
        }
        keepAliveTask = null
    }

    fun setVolume(level: Double) {
        ensureConnected()
        val clamped = level.coerceIn(0.0, 1.0)
        val payload = JSONObject()
            .put("type", "SET_VOLUME")
            .put("volume", JSONObject().put("level", clamped))
            .put("requestId", requestId.getAndIncrement())
        sendJson(RECEIVER_ID, NS_RECEIVER, payload)
        logger.log("Lautstärke gesetzt auf ${(clamped * 100).toInt()}%.", "INFO", "CAST")
    }

    fun setMuted(muted: Boolean) {
        ensureConnected()
        val payload = JSONObject()
            .put("type", "SET_VOLUME")
            .put("volume", JSONObject().put("muted", muted))
            .put("requestId", requestId.getAndIncrement())
        sendJson(RECEIVER_ID, NS_RECEIVER, payload)
        logger.log("Stummschaltung ${if (muted) "aktiviert" else "deaktiviert"}.", "INFO", "CAST")
    }

    fun stopActiveApp() {
        stopKeepAlive()
        ensureConnected()
        val sessionId = lastStatus.sessionId
        val payload = JSONObject()
            .put("type", "STOP")
            .put("requestId", requestId.getAndIncrement())
        if (sessionId.isNotEmpty()) {
            payload.put("sessionId", sessionId)
        }
        sendJson(RECEIVER_ID, NS_RECEIVER, payload)
        logger.log("Aktive Cast-App beendet.", "INFO", "CAST")
    }

    /**
     * Launches Google Cast Default Media Receiver (CC1AD845) and loads an audio/video stream URL directly.
     */
    fun castMediaStream(
        streamUrl: String,
        contentType: String = MediaStreamController.inferContentType(streamUrl),
        title: String = "Nest Hub Media Stream",
    ) {
        val cleanUrl = streamUrl.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "Medien-URL muss mit http:// oder https:// beginnen."
        }
        ensureConnected()
        stopKeepAlive()

        logger.log("Starte Cast Media Receiver ($APP_DEFAULT_MEDIA) für Stream: $cleanUrl ($contentType)", "INFO", "CAST")
        val launchPayload = JSONObject()
            .put("type", "LAUNCH")
            .put("appId", APP_DEFAULT_MEDIA)
            .put("requestId", requestId.getAndIncrement())
        sendJson(RECEIVER_ID, NS_RECEIVER, launchPayload)

        val deadline = System.currentTimeMillis() + 8000L
        var transportId = ""
        while (System.currentTimeMillis() < deadline) {
            val snap = lastStatus
            if (snap.appId == APP_DEFAULT_MEDIA && snap.transportId.isNotEmpty()) {
                transportId = snap.transportId
                break
            }
            waitForStatusUpdate(400)
        }
        if (transportId.isEmpty()) {
            throw IllegalStateException("Media Receiver lieferte keine transportId innerhalb von 8 Sekunden.")
        }

        sendJson(transportId, NS_CONNECTION, JSONObject().put("type", "CONNECT"))
        val mediaObj = JSONObject()
            .put("contentId", cleanUrl)
            .put("streamType", "LIVE")
            .put("contentType", contentType)
            .put("metadata", JSONObject().put("metadataType", 0).put("title", title))

        val loadPayload = JSONObject()
            .put("type", "LOAD")
            .put("requestId", requestId.getAndIncrement())
            .put("autoplay", true)
            .put("media", mediaObj)
        sendJson(transportId, NS_MEDIA, loadPayload)
        logger.log("Medien-Stream erfolgreich an Nest Hub gesendet ($title).", "INFO", "CAST")
    }

    fun castMediaPlay() = sendMediaSessionCommand("PLAY")

    fun castMediaPause() = sendMediaSessionCommand("PAUSE")

    fun castMediaStop() = sendMediaSessionCommand("STOP")

    fun castMediaSeek(positionSeconds: Double) {
        val (transportId, mediaSessionId) = ensureActiveMediaSession()
        val payload = JSONObject()
            .put("type", "SEEK")
            .put("mediaSessionId", mediaSessionId)
            .put("currentTime", positionSeconds.coerceAtLeast(0.0))
            .put("requestId", requestId.getAndIncrement())
        sendJson(transportId, NS_MEDIA, payload)
        logger.log("Cast-Media-Position auf ${positionSeconds.toInt()}s gesetzt.", "INFO", "CAST")
    }

    fun requestMediaStatus() {
        ensureConnected()
        val transportId = lastStatus.transportId
        if (transportId.isEmpty()) return
        sendJson(transportId, NS_CONNECTION, JSONObject().put("type", "CONNECT"))
        sendJson(
            transportId,
            NS_MEDIA,
            JSONObject().put("type", "GET_STATUS").put("requestId", requestId.getAndIncrement()),
        )
    }

    private fun sendMediaSessionCommand(type: String) {
        val (transportId, mediaSessionId) = ensureActiveMediaSession()
        val payload = JSONObject()
            .put("type", type)
            .put("mediaSessionId", mediaSessionId)
            .put("requestId", requestId.getAndIncrement())
        sendJson(transportId, NS_MEDIA, payload)
        logger.log("Cast-Media-Befehl gesendet: $type (session=$mediaSessionId).", "INFO", "CAST")
    }

    private fun ensureActiveMediaSession(): Pair<String, Long> {
        ensureConnected()
        val snap = lastStatus
        val transportId = snap.transportId.takeIf { it.isNotEmpty() }
            ?: throw IllegalStateException("Keine aktive Cast-Media-App verbunden.")
        var msid = snap.mediaSessionId
        if (msid == null) {
            requestMediaStatus()
            waitForStatusUpdate(1500)
            msid = lastStatus.mediaSessionId
        }
        val validSession = msid ?: throw IllegalStateException("Keine aktive Cast-Media-Session (mediaSessionId) vorhanden.")
        return transportId to validSession
    }

    private fun ensureConnected() {
        if (!connected.get() || outStream == null) {
            throw IllegalStateException("Kein Nest Hub verbunden. Bitte zuerst verbinden.")
        }
    }

    private fun sendJson(destinationId: String, namespace: String, payload: JSONObject) {
        val output = outStream ?: throw IllegalStateException("Cast-Verbindung geschlossen.")
        val msg = CastV2Message(
            sourceId = SENDER_ID,
            destinationId = destinationId,
            namespace = namespace,
            payloadType = CastV2Proto.PAYLOAD_TYPE_STRING,
            payloadUtf8 = payload.toString(),
        )
        synchronized(lock) {
            CastV2Proto.writeFramed(output, msg)
        }
    }

    private fun readLoop(input: DataInputStream) {
        try {
            while (connected.get()) {
                val msg = CastV2Proto.readFramed(input)
                val body = msg.payloadUtf8 ?: continue
                handleIncoming(msg.namespace, body)
            }
        } catch (e: Exception) {
            if (connected.getAndSet(false)) {
                val reason = e.message ?: "Verbindung beendet"
                logger.log("Cast-Verbindung unterbrochen: $reason", "WARN", "CAST")
                stopKeepAlive()
                scheduler?.shutdownNow()
                scheduler = null
                runCatching { socket?.close() }
                socket = null
                outStream = null
                lastStatus = lastStatus.copy(connected = false, mediaSessionId = null, mediaPlayerState = "IDLE")
                runCatching { onConnectionLost?.invoke(reason) }
            }
        }
    }

    internal fun handleIncoming(namespace: String, payload: String) {
        val json = try {
            JSONObject(payload)
        } catch (_: Exception) {
            return
        }
        val type = json.optString("type")
        if (namespace == NS_HEARTBEAT && type == "PING") {
            try {
                sendJson(RECEIVER_ID, NS_HEARTBEAT, JSONObject().put("type", "PONG"))
            } catch (_: Exception) {
            }
            return
        }

        if (namespace == NS_RECEIVER && type == "RECEIVER_STATUS") {
            val status = json.optJSONObject("status") ?: return
            val vol = status.optJSONObject("volume")
            val apps = status.optJSONArray("applications")
            val firstApp = if (apps != null && apps.length() > 0) apps.optJSONObject(0) else null
            val nextTransport = firstApp?.optString("transportId").orEmpty()
            val transportChanged = nextTransport != lastStatus.transportId

            lastStatus = CastStatusSnapshot(
                connected = connected.get(),
                host = currentHost,
                port = currentPort,
                displayName = firstApp?.optString("displayName").orEmpty(),
                appId = firstApp?.optString("appId").orEmpty(),
                transportId = nextTransport,
                sessionId = firstApp?.optString("sessionId").orEmpty(),
                volumeLevel = vol?.optDouble("level", lastStatus.volumeLevel) ?: lastStatus.volumeLevel,
                volumeMuted = vol?.optBoolean("muted", lastStatus.volumeMuted) ?: lastStatus.volumeMuted,
                mediaSessionId = if (transportChanged) null else lastStatus.mediaSessionId,
                mediaPlayerState = if (transportChanged) "IDLE" else lastStatus.mediaPlayerState,
                mediaTitle = if (transportChanged) "" else lastStatus.mediaTitle,
            )
            synchronized(statusCondition) {
                statusCondition.notifyAll()
            }
            return
        }

        if (namespace == NS_MEDIA && type == "MEDIA_STATUS") {
            val statuses = json.optJSONArray("status")
            val first = if (statuses != null && statuses.length() > 0) statuses.optJSONObject(0) else null
            if (first != null) {
                val msid = if (first.has("mediaSessionId")) first.optLong("mediaSessionId") else lastStatus.mediaSessionId
                val pState = first.optString("playerState", lastStatus.mediaPlayerState).ifBlank { "IDLE" }
                val mTitle = first.optJSONObject("media")
                    ?.optJSONObject("metadata")
                    ?.optString("title")
                    ?.takeIf { it.isNotBlank() }
                    ?: lastStatus.mediaTitle
                lastStatus = lastStatus.copy(
                    mediaSessionId = msid,
                    mediaPlayerState = pState,
                    mediaTitle = mTitle,
                )
            } else {
                lastStatus = lastStatus.copy(mediaSessionId = null, mediaPlayerState = "IDLE")
            }
            synchronized(statusCondition) {
                statusCondition.notifyAll()
            }
        }
    }

    private fun waitForStatusUpdate(timeoutMs: Long) {
        synchronized(statusCondition) {
            try {
                statusCondition.wait(timeoutMs)
            } catch (_: InterruptedException) {
            }
        }
    }

    private fun createCastTlsSocket(host: String, port: Int, timeoutMs: Int): SSLSocket {
        // Cast devices use device-signed certificates on LAN port 8009.
        val trustAll = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            },
        )
        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, trustAll, SecureRandom())
        val sock = ctx.socketFactory.createSocket() as SSLSocket
        sock.connect(InetSocketAddress(host, port), timeoutMs)
        sock.startHandshake()
        return sock
    }
}
