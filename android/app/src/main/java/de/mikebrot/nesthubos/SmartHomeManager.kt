package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class SmartHomeCredentials(
    val tuyaRegion: String = "eu", // eu | us | cn | in | custom
    val tuyaCustomBaseUrl: String = "",
    val tuyaClientId: String = "",
    val tuyaClientSecret: String = "",
    val ewelinkRegion: String = "eu", // eu | us | cn | custom
    val ewelinkCustomBaseUrl: String = "",
    val ewelinkAppId: String = "",
    val ewelinkAppSecret: String = "",
    val ewelinkAccessToken: String = "",
    val alexaDefaultToken: String = "",
    val homeAssistantToken: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("tuyaRegion", tuyaRegion)
        .put("tuyaCustomBaseUrl", tuyaCustomBaseUrl)
        .put("tuyaClientId", tuyaClientId)
        .put("tuyaClientSecret", tuyaClientSecret)
        .put("ewelinkRegion", ewelinkRegion)
        .put("ewelinkCustomBaseUrl", ewelinkCustomBaseUrl)
        .put("ewelinkAppId", ewelinkAppId)
        .put("ewelinkAppSecret", ewelinkAppSecret)
        .put("ewelinkAccessToken", ewelinkAccessToken)
        .put("alexaDefaultToken", alexaDefaultToken)
        .put("homeAssistantToken", homeAssistantToken)

    companion object {
        fun fromJson(obj: JSONObject): SmartHomeCredentials = SmartHomeCredentials(
            tuyaRegion = obj.optString("tuyaRegion", "eu"),
            tuyaCustomBaseUrl = obj.optString("tuyaCustomBaseUrl", ""),
            tuyaClientId = obj.optString("tuyaClientId", ""),
            tuyaClientSecret = obj.optString("tuyaClientSecret", ""),
            ewelinkRegion = obj.optString("ewelinkRegion", "eu"),
            ewelinkCustomBaseUrl = obj.optString("ewelinkCustomBaseUrl", ""),
            ewelinkAppId = obj.optString("ewelinkAppId", ""),
            ewelinkAppSecret = obj.optString("ewelinkAppSecret", ""),
            ewelinkAccessToken = obj.optString("ewelinkAccessToken", ""),
            alexaDefaultToken = obj.optString("alexaDefaultToken", ""),
            homeAssistantToken = obj.optString("homeAssistantToken", ""),
        )
    }
}

data class SmartHomeDevice(
    val id: String,
    val name: String,
    val provider: String, // ewelink_diy | ewelink_cloud | tuya_cloud | alexa_routine | http_iot
    val deviceType: String, // switch | dimmer | thermostat | sensor | routine
    val host: String = "",
    val remoteDeviceId: String = "",
    val endpointUrl: String = "",
    val powerOn: Boolean = false,
    val brightness: Int = 100,
    val targetTemp: Double = 21.0,
    val currentTemp: Double = 20.5,
    val online: Boolean = true,
    val lastStatusText: String = "Bereit",
    val updatedAt: String = "",
    val tuyaSwitchCode: String = "switch_1",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("provider", provider)
        .put("deviceType", deviceType)
        .put("host", host)
        .put("remoteDeviceId", remoteDeviceId)
        .put("endpointUrl", endpointUrl)
        .put("powerOn", powerOn)
        .put("brightness", brightness.coerceIn(0, 100))
        .put("targetTemp", targetTemp)
        .put("currentTemp", currentTemp)
        .put("online", online)
        .put("lastStatusText", lastStatusText)
        .put("updatedAt", updatedAt)
        .put("tuyaSwitchCode", tuyaSwitchCode)

    companion object {
        val VALID_PROVIDERS = listOf(
            "ewelink_diy",
            "ewelink_cloud",
            "tuya_cloud",
            "alexa_routine",
            "http_iot",
        )
        val VALID_DEVICE_TYPES = listOf(
            "switch",
            "dimmer",
            "thermostat",
            "sensor",
            "routine",
        )

        fun fromJson(obj: JSONObject): SmartHomeDevice = SmartHomeDevice(
            id = obj.optString("id").ifBlank { "iot-${UUID.randomUUID().toString().take(8)}" },
            name = obj.optString("name", "Smart-Home Gerät"),
            provider = obj.optString("provider", "ewelink_diy").takeIf { it in VALID_PROVIDERS } ?: "http_iot",
            deviceType = obj.optString("deviceType", "switch").takeIf { it in VALID_DEVICE_TYPES } ?: "switch",
            host = obj.optString("host", ""),
            remoteDeviceId = obj.optString("remoteDeviceId", ""),
            endpointUrl = obj.optString("endpointUrl", ""),
            powerOn = obj.optBoolean("powerOn", false),
            brightness = obj.optInt("brightness", 100).coerceIn(0, 100),
            targetTemp = obj.optDouble("targetTemp", 21.0),
            currentTemp = obj.optDouble("currentTemp", 20.5),
            online = obj.optBoolean("online", true),
            lastStatusText = obj.optString("lastStatusText", "Bereit"),
            updatedAt = obj.optString("updatedAt", ""),
            tuyaSwitchCode = obj.optString("tuyaSwitchCode", "switch_1").ifBlank { "switch_1" },
        )
    }
}

/**
 * Multi-provider Smart-Home & IoT manager supporting Tuya OpenAPI (HMAC-SHA256) + Tuya LAN UDP scan,
 * eWeLink DIY Local REST (port 8081) & CoolKit v2 Cloud API, Amazon Alexa Routine Trigger gateways,
 * SSDP/UPnP LAN discovery, and HTTP REST IoT devices (Shelly/Tasmota/Home Assistant with Bearer Auth).
 */
class SmartHomeManager(
    private val devicesFile: File,
    private val credentialsFile: File,
    private val logger: DebugLogStore,
) {
    private val lock = Any()
    private val listeners = mutableListOf<(List<SmartHomeDevice>) -> Unit>()
    private val tsFmt = SimpleDateFormat("HH:mm:ss", Locale.GERMANY)

    @Volatile private var devices: List<SmartHomeDevice> = loadDevices()
    @Volatile private var credentials: SmartHomeCredentials = loadCredentials()
    @Volatile private var cachedTuyaAccessToken: String = ""
    @Volatile private var tuyaTokenExpiresAtMs: Long = 0L
    @Volatile var revision: Long = 1L
        private set

    fun listDevices(): List<SmartHomeDevice> = devices

    fun getDevice(id: String): SmartHomeDevice? = devices.firstOrNull { it.id == id }

    fun getCredentials(): SmartHomeCredentials = credentials

    fun reloadFromDisk(): List<SmartHomeDevice> {
        val reloadedDevs = loadDevices()
        val reloadedCreds = loadCredentials()
        val notify: List<(List<SmartHomeDevice>) -> Unit>
        synchronized(lock) {
            devices = reloadedDevs
            credentials = reloadedCreds
            cachedTuyaAccessToken = ""
            tuyaTokenExpiresAtMs = 0L
            revision += 1L
            notify = listeners.toList()
        }
        logger.log("Smart-Home-Geräte neu von Disk geladen (${reloadedDevs.size} Geräte).", "INFO", "IOT")
        notify.forEach { runCatching { it(reloadedDevs) } }
        return reloadedDevs
    }

    fun saveCredentials(creds: SmartHomeCredentials) {
        synchronized(lock) {
            credentials = creds
            cachedTuyaAccessToken = ""
            tuyaTokenExpiresAtMs = 0L
            credentialsFile.parentFile?.mkdirs()
            credentialsFile.writeText(creds.toJson().toString(2) + "\n", Charsets.UTF_8)
        }
        logger.log("Smart-Home API-Zugangsdaten gespeichert (Tuya/${creds.tuyaRegion}, eWeLink/${creds.ewelinkRegion}).", "INFO", "IOT")
    }

    fun addListener(listener: (List<SmartHomeDevice>) -> Unit) {
        synchronized(lock) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: (List<SmartHomeDevice>) -> Unit) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    fun saveDevice(device: SmartHomeDevice): SmartHomeDevice {
        val clean = if (device.id.isBlank()) {
            device.copy(id = "iot-${UUID.randomUUID().toString().take(8)}")
        } else {
            device
        }
        val nextList: List<SmartHomeDevice>
        val notify: List<(List<SmartHomeDevice>) -> Unit>
        synchronized(lock) {
            val exists = devices.any { it.id == clean.id }
            nextList = if (exists) {
                devices.map { if (it.id == clean.id) clean else it }
            } else {
                devices + clean
            }
            persistDevicesLocked(nextList)
            devices = nextList
            revision += 1L
            notify = listeners.toList()
        }
        logger.log("Smart-Home Gerät gespeichert: '${clean.name}' [${clean.provider} / ${clean.deviceType}]", "INFO", "IOT")
        notify.forEach { runCatching { it(nextList) } }
        return clean
    }

    fun deleteDevice(id: String): Boolean {
        val nextList: List<SmartHomeDevice>
        val removed: Boolean
        val notify: List<(List<SmartHomeDevice>) -> Unit>
        synchronized(lock) {
            nextList = devices.filterNot { it.id == id }
            removed = nextList.size < devices.size
            if (removed) {
                persistDevicesLocked(nextList)
                devices = nextList
                revision += 1L
            }
            notify = listeners.toList()
        }
        if (removed) {
            logger.log("Smart-Home Gerät entfernt (id=$id).", "INFO", "IOT")
            notify.forEach { runCatching { it(nextList) } }
        }
        return removed
    }

    /**
     * Real LAN IoT discovery combining SSDP/UPnP M-SEARCH (239.255.255.250:1900)
     * and Tuya Local UDP broadcast inspection (port 6666).
     */
    fun discoverLanDevices(timeoutMs: Int = 2200, tuyaUdpPort: Int = 6666): List<SmartHomeDevice> {
        logger.log("Starte LAN-IoT-Suche (SSDP UPnP + Tuya UDP Port $tuyaUdpPort)...", "CMD", "IOT")
        val discovered = mutableListOf<SmartHomeDevice>()
        val seenHosts = mutableSetOf<String>()

        // 1) SSDP / UPnP M-SEARCH multicast discovery
        runCatching {
            DatagramSocket().use { sock ->
                sock.soTimeout = (timeoutMs / 2).coerceAtLeast(600)
                val msearch = buildString {
                    append("M-SEARCH * HTTP/1.1\r\n")
                    append("HOST: 239.255.255.250:1900\r\n")
                    append("MAN: \"ssdp:discover\"\r\n")
                    append("MX: 1\r\n")
                    append("ST: ssdp:all\r\n\r\n")
                }.toByteArray(Charsets.US_ASCII)

                val group = InetAddress.getByName("239.255.255.250")
                sock.send(DatagramPacket(msearch, msearch.size, group, 1900))

                val deadline = System.currentTimeMillis() + (timeoutMs / 2).coerceAtLeast(600)
                val buf = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val pkt = DatagramPacket(buf, buf.size)
                    try {
                        sock.receive(pkt)
                    } catch (_: Exception) {
                        break
                    }
                    val host = pkt.address?.hostAddress ?: continue
                    if (!seenHosts.add("ssdp:$host")) continue
                    val raw = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                    val serverHdr = extractHttpHeader(raw, "SERVER")
                    val locationHdr = extractHttpHeader(raw, "LOCATION")
                    val provider = when {
                        raw.contains("eWeLink", ignoreCase = true) || raw.contains("SONOFF", ignoreCase = true) -> "ewelink_diy"
                        else -> "http_iot"
                    }
                    val label = serverHdr.takeIf { it.isNotBlank() }?.take(34) ?: "LAN IoT ($host)"
                    val dev = SmartHomeDevice(
                        id = "iot-${host.replace('.', '-')}",
                        name = label,
                        provider = provider,
                        deviceType = "switch",
                        host = if (provider == "ewelink_diy") "$host:8081" else host,
                        endpointUrl = locationHdr,
                        online = true,
                        lastStatusText = "Gefunden via SSDP ($host)",
                        updatedAt = nowStamp(),
                    )
                    discovered.add(dev)
                    logger.log("SSDP IoT-Gerät gefunden: ${dev.name} @ $host", "INFO", "IOT")
                }
            }
        }

        // 2) Tuya Local UDP broadcast packet listener (0x000055AA magic frame on UDP 6666 / 6667)
        val tuyaPorts = if (tuyaUdpPort == 6666) listOf(6666, 6667) else listOf(tuyaUdpPort)
        val perPortMs = (timeoutMs / 2 / tuyaPorts.size).coerceAtLeast(450)
        for (port in tuyaPorts) {
            runCatching {
                DatagramSocket(null).use { sock ->
                    sock.reuseAddress = true
                    sock.bind(InetSocketAddress(port))
                    sock.soTimeout = perPortMs.coerceAtMost(600)
                    val deadline = System.currentTimeMillis() + perPortMs
                    val buf = ByteArray(2048)
                    while (System.currentTimeMillis() < deadline) {
                        val pkt = DatagramPacket(buf, buf.size)
                        try {
                            sock.receive(pkt)
                        } catch (_: Exception) {
                            break
                        }
                        val host = pkt.address?.hostAddress.orEmpty()
                        val parsed = parseTuyaUdpFrame(pkt.data, pkt.length)
                        val gwId = parsed?.optString("gwId").orEmpty().ifEmpty { host }
                        if (host.isNotEmpty() && seenHosts.add("tuya:$gwId")) {
                            val dev = SmartHomeDevice(
                                id = "tuya-${gwId.takeLast(8)}",
                                name = "Tuya LAN ($gwId)",
                                provider = "tuya_cloud",
                                deviceType = "switch",
                                host = host,
                                remoteDeviceId = gwId,
                                online = true,
                                lastStatusText = "Tuya UDP:$port erkannt",
                                updatedAt = nowStamp(),
                            )
                            discovered.add(dev)
                            logger.log("Tuya UDP-Gerät erkannt (Port $port): gwId=$gwId @ $host", "INFO", "IOT")
                        }
                    }
                }
            }
        }

        // Merge newly discovered devices into store without overwriting user-configured ones
        for (d in discovered) {
            if (devices.none { it.id == d.id || (it.host.isNotBlank() && it.host == d.host) }) {
                saveDevice(d)
            }
        }
        logger.log("LAN-IoT-Suche beendet: ${discovered.size} neue(s) Gerät(e) erkannt.", "INFO", "IOT")
        return discovered
    }

    /**
     * Executes a real network command against the device's configured provider
     * (`toggle`, `on`, `off`, `set_brightness`, `set_temperature`, `trigger`).
     */
    fun executeAction(
        deviceId: String,
        action: String,
        numericValue: Double? = null,
    ): SmartHomeDevice {
        val dev = getDevice(deviceId)
            ?: throw IllegalArgumentException("Smart-Home Gerät nicht gefunden: $deviceId")

        val desiredPower = when (action.lowercase(Locale.US)) {
            "on" -> true
            "off" -> false
            "toggle" -> !dev.powerOn
            "set_brightness" -> (numericValue ?: dev.brightness.toDouble()) > 0.0
            else -> dev.powerOn
        }
        val desiredBrightness = if (action.equals("set_brightness", ignoreCase = true) && numericValue != null) {
            numericValue.toInt().coerceIn(0, 100)
        } else {
            dev.brightness
        }
        val desiredTemp = if (action.equals("set_temperature", ignoreCase = true) && numericValue != null) {
            (Math.round(numericValue * 2.0) / 2.0).coerceIn(5.0, 35.0)
        } else {
            dev.targetTemp
        }

        logger.log(
            "IoT-Aktion '${action}' für '${dev.name}' [${dev.provider}] (power=$desiredPower, bright=$desiredBrightness, temp=$desiredTemp)...",
            "CMD",
            "IOT",
        )

        val statusSummary = try {
            when (dev.provider) {
                "ewelink_diy" -> executeEwelinkDiy(dev, action, desiredPower, desiredBrightness)
                "ewelink_cloud" -> executeEwelinkCloud(dev, action, desiredPower, desiredBrightness, desiredTemp)
                "tuya_cloud" -> executeTuyaCloud(dev, action, desiredPower, desiredBrightness, desiredTemp)
                "alexa_routine" -> executeAlexaRoutine(dev)
                else -> executeHttpIot(dev, desiredPower, desiredBrightness, desiredTemp)
            }
        } catch (e: Exception) {
            val offlineMsg = "Offline / Fehler: ${(e.message ?: "Nicht erreichbar").take(90)}"
            saveDevice(dev.copy(online = false, lastStatusText = offlineMsg, updatedAt = nowStamp()))
            throw e
        }

        val updated = dev.copy(
            powerOn = if (dev.deviceType == "routine") true else desiredPower,
            brightness = desiredBrightness,
            targetTemp = desiredTemp,
            online = true,
            lastStatusText = statusSummary,
            updatedAt = nowStamp(),
        )
        return saveDevice(updated)
    }

    /**
     * Queries live device state over LAN/Cloud and updates the stored device snapshot.
     */
    fun refreshDeviceStatus(deviceId: String): SmartHomeDevice {
        val dev = getDevice(deviceId)
            ?: throw IllegalArgumentException("Smart-Home Gerät nicht gefunden: $deviceId")

        val refreshed = try {
            when (dev.provider) {
                "ewelink_diy" -> refreshEwelinkDiy(dev)
                "ewelink_cloud" -> refreshEwelinkCloud(dev)
                "tuya_cloud" -> refreshTuyaCloud(dev)
                else -> refreshHttpIot(dev)
            }
        } catch (e: Exception) {
            val offlineMsg = "Sync fehlgeschlagen: ${(e.message ?: "Nicht erreichbar").take(90)}"
            saveDevice(dev.copy(online = false, lastStatusText = offlineMsg, updatedAt = nowStamp()))
            throw e
        }
        return saveDevice(refreshed)
    }

    // ---- 1) eWeLink Local DIY Mode (SONOFF Port 8081 REST Specification) ----

    private fun executeEwelinkDiy(
        dev: SmartHomeDevice,
        action: String,
        powerOn: Boolean,
        brightness: Int,
    ): String {
        val hostPort = normalizeHostPort(dev.host, 8081)
        val switchStr = if (powerOn) "on" else "off"
        val isDim = dev.deviceType == "dimmer" || action.equals("set_brightness", ignoreCase = true)
        val endpoint = if (isDim) "http://$hostPort/zeroconf/dimmable" else "http://$hostPort/zeroconf/switch"
        val dataObj = JSONObject().put("switch", switchStr)
        if (isDim) {
            dataObj.put("brightness", brightness).put("mode", 0)
        }
        val reqBody = JSONObject()
            .put("deviceid", dev.remoteDeviceId)
            .put("data", dataObj)

        val resp = httpJsonRequest("POST", endpoint, emptyMap(), reqBody.toString())
        val err = resp.optInt("error", -1)
        if (err != 0) {
            throw IllegalStateException("eWeLink DIY Fehlercode $err (${resp})")
        }
        return if (isDim) "eWeLink LAN: ${switchStr.uppercase()} · $brightness%" else "eWeLink LAN: ${switchStr.uppercase()}"
    }

    private fun refreshEwelinkDiy(dev: SmartHomeDevice): SmartHomeDevice {
        val hostPort = normalizeHostPort(dev.host, 8081)
        val reqBody = JSONObject().put("deviceid", dev.remoteDeviceId).put("data", JSONObject())
        val resp = httpJsonRequest("POST", "http://$hostPort/zeroconf/info", emptyMap(), reqBody.toString())
        val data = resp.optJSONObject("data") ?: resp
        val sw = data.optString("switch", if (dev.powerOn) "on" else "off")
        val bright = data.optInt("brightness", dev.brightness)
        return dev.copy(
            powerOn = sw.equals("on", ignoreCase = true),
            brightness = bright.coerceIn(0, 100),
            online = true,
            lastStatusText = "eWeLink LAN Sync (${sw.uppercase()})",
            updatedAt = nowStamp(),
        )
    }

    // ---- 2) eWeLink Cloud CoolKit v2 REST API -------------------------------

    private fun ewelinkBaseUrl(): String {
        val c = credentials
        if (c.ewelinkCustomBaseUrl.isNotBlank()) return c.ewelinkCustomBaseUrl.trimEnd('/')
        return when (c.ewelinkRegion.lowercase(Locale.US)) {
            "us" -> "https://us-apia.coolkit.cc"
            "cn" -> "https://cn-apia.coolkit.cc"
            else -> "https://eu-apia.coolkit.cc"
        }
    }

    private fun executeEwelinkCloud(
        dev: SmartHomeDevice,
        action: String,
        powerOn: Boolean,
        brightness: Int,
        targetTemp: Double,
    ): String {
        val c = credentials
        require(c.ewelinkAccessToken.isNotBlank()) {
            "eWeLink Cloud Access-Token fehlt (bitte unter Smart-Home Zugangsdaten eintragen)."
        }
        require(dev.remoteDeviceId.isNotBlank()) { "eWeLink Device-ID fehlt." }

        val params = JSONObject().put("switch", if (powerOn) "on" else "off")
        if (dev.deviceType == "dimmer" || action.equals("set_brightness", ignoreCase = true)) {
            params.put("bright", brightness)
        }
        if (dev.deviceType == "thermostat" || action.equals("set_temperature", ignoreCase = true)) {
            params.put("targetTemp", targetTemp)
        }
        val body = JSONObject()
            .put("type", 1)
            .put("id", dev.remoteDeviceId)
            .put("params", params)

        val headers = mutableMapOf(
            "Authorization" to "Bearer ${c.ewelinkAccessToken}",
        )
        if (c.ewelinkAppId.isNotBlank()) {
            headers["X-CK-Appid"] = c.ewelinkAppId
        }

        val resp = httpJsonRequest("POST", "${ewelinkBaseUrl()}/v2/device/thing/status", headers, body.toString())
        val err = resp.optInt("error", -1)
        if (err != 0) {
            throw IllegalStateException("eWeLink Cloud Fehler $err: ${resp.optString("msg")}")
        }
        return "eWeLink Cloud: ${if (powerOn) "AN" else "AUS"}"
    }

    private fun refreshEwelinkCloud(dev: SmartHomeDevice): SmartHomeDevice {
        val c = credentials
        require(c.ewelinkAccessToken.isNotBlank() && dev.remoteDeviceId.isNotBlank()) {
            "eWeLink Cloud Token oder Device-ID fehlt."
        }
        val headers = mutableMapOf("Authorization" to "Bearer ${c.ewelinkAccessToken}")
        if (c.ewelinkAppId.isNotBlank()) headers["X-CK-Appid"] = c.ewelinkAppId
        val resp = httpJsonRequest(
            "GET",
            "${ewelinkBaseUrl()}/v2/device/thing?id=${dev.remoteDeviceId}",
            headers,
            null,
        )
        val thingList = resp.optJSONObject("data")?.optJSONArray("thingList")
        val params = thingList?.optJSONObject(0)?.optJSONObject("itemData")?.optJSONObject("params")
        val sw = params?.optString("switch", if (dev.powerOn) "on" else "off") ?: "off"
        val bright = params?.optInt("bright", dev.brightness) ?: dev.brightness
        val curTemp = params?.optDouble("currentTemperature", dev.currentTemp) ?: dev.currentTemp
        return dev.copy(
            powerOn = sw.equals("on", ignoreCase = true),
            brightness = bright.coerceIn(0, 100),
            currentTemp = if (curTemp.isNaN()) dev.currentTemp else curTemp,
            online = true,
            lastStatusText = "eWeLink Cloud Sync (${sw.uppercase()})",
            updatedAt = nowStamp(),
        )
    }

    // ---- 3) Tuya OpenAPI v1.0 (HMAC-SHA256 Signed Requests) -----------------

    private fun tuyaBaseUrl(): String {
        val c = credentials
        if (c.tuyaCustomBaseUrl.isNotBlank()) return c.tuyaCustomBaseUrl.trimEnd('/')
        return when (c.tuyaRegion.lowercase(Locale.US)) {
            "us" -> "https://openapi.tuyaus.com"
            "cn" -> "https://openapi.tuyacn.com"
            "in" -> "https://openapi.tuyain.com"
            else -> "https://openapi.tuyaeu.com"
        }
    }

    private fun ensureTuyaAccessToken(): String {
        val c = credentials
        require(c.tuyaClientId.isNotBlank() && c.tuyaClientSecret.isNotBlank()) {
            "Tuya Client-ID / Secret fehlen (bitte unter Smart-Home Zugangsdaten eintragen)."
        }
        val now = System.currentTimeMillis()
        if (cachedTuyaAccessToken.isNotBlank() && now < tuyaTokenExpiresAtMs) {
            return cachedTuyaAccessToken
        }
        val path = "/v1.0/token?grant_type=1"
        val ts = now.toString()
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val sign = computeTuyaSignature(
            clientId = c.tuyaClientId,
            secret = c.tuyaClientSecret,
            accessToken = "",
            timestamp = ts,
            nonce = nonce,
            method = "GET",
            body = "",
            pathAndQuery = path,
        )
        val headers = mapOf(
            "client_id" to c.tuyaClientId,
            "sign" to sign,
            "t" to ts,
            "sign_method" to "HMAC-SHA256",
            "nonce" to nonce,
        )
        val resp = httpJsonRequest("GET", "${tuyaBaseUrl()}$path", headers, null)
        if (!resp.optBoolean("success", false)) {
            throw IllegalStateException("Tuya Auth fehlgeschlagen: ${resp.optString("msg", resp.toString())}")
        }
        val resObj = resp.getJSONObject("result")
        val token = resObj.getString("access_token")
        val expireSec = resObj.optLong("expire_time", 3600L)
        cachedTuyaAccessToken = token
        tuyaTokenExpiresAtMs = now + (expireSec - 60L).coerceAtLeast(60L) * 1000L
        return token
    }

    private fun executeTuyaCloud(
        dev: SmartHomeDevice,
        action: String,
        powerOn: Boolean,
        brightness: Int,
        targetTemp: Double,
    ): String {
        require(dev.remoteDeviceId.isNotBlank()) { "Tuya Device-ID fehlt." }
        val token = ensureTuyaAccessToken()
        val c = credentials
        val commands = JSONArray()
        when {
            action.equals("set_brightness", ignoreCase = true) || dev.deviceType == "dimmer" -> {
                commands.put(JSONObject().put("code", "switch_led").put("value", powerOn))
                commands.put(JSONObject().put("code", "bright_value_v2").put("value", (brightness * 10).coerceIn(10, 1000)))
            }
            action.equals("set_temperature", ignoreCase = true) || dev.deviceType == "thermostat" -> {
                commands.put(JSONObject().put("code", "switch").put("value", powerOn))
                commands.put(JSONObject().put("code", "temp_set").put("value", (targetTemp * 10).toInt()))
            }
            else -> {
                val dpCode = dev.tuyaSwitchCode.ifBlank { "switch_1" }
                commands.put(JSONObject().put("code", dpCode).put("value", powerOn))
            }
        }
        val bodyStr = JSONObject().put("commands", commands).toString()
        val path = "/v1.0/devices/${dev.remoteDeviceId}/commands"
        val ts = System.currentTimeMillis().toString()
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val sign = computeTuyaSignature(c.tuyaClientId, c.tuyaClientSecret, token, ts, nonce, "POST", bodyStr, path)
        val headers = mapOf(
            "client_id" to c.tuyaClientId,
            "access_token" to token,
            "sign" to sign,
            "t" to ts,
            "sign_method" to "HMAC-SHA256",
            "nonce" to nonce,
        )
        val resp = httpJsonRequest("POST", "${tuyaBaseUrl()}$path", headers, bodyStr)
        if (!resp.optBoolean("success", false)) {
            throw IllegalStateException("Tuya Befehl fehlgeschlagen: ${resp.optString("msg", resp.toString())}")
        }
        return "Tuya OpenAPI: ${if (powerOn) "AN" else "AUS"}"
    }

    private fun refreshTuyaCloud(dev: SmartHomeDevice): SmartHomeDevice {
        require(dev.remoteDeviceId.isNotBlank()) { "Tuya Device-ID fehlt." }
        val token = ensureTuyaAccessToken()
        val c = credentials
        val path = "/v1.0/devices/${dev.remoteDeviceId}/status"
        val ts = System.currentTimeMillis().toString()
        val nonce = UUID.randomUUID().toString().replace("-", "")
        val sign = computeTuyaSignature(c.tuyaClientId, c.tuyaClientSecret, token, ts, nonce, "GET", "", path)
        val headers = mapOf(
            "client_id" to c.tuyaClientId,
            "access_token" to token,
            "sign" to sign,
            "t" to ts,
            "sign_method" to "HMAC-SHA256",
            "nonce" to nonce,
        )
        val resp = httpJsonRequest("GET", "${tuyaBaseUrl()}$path", headers, null)
        if (!resp.optBoolean("success", false)) {
            throw IllegalStateException("Tuya Status-Fehler: ${resp.optString("msg")}")
        }
        var pwr = dev.powerOn
        var bright = dev.brightness
        var tSet = dev.targetTemp
        var tCur = dev.currentTemp
        var detectedSwitchCode = dev.tuyaSwitchCode
        val arr = resp.optJSONArray("result")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val code = item.optString("code")
                when (code) {
                    "switch", "switch_1", "switch_led" -> {
                        pwr = item.optBoolean("value", pwr)
                        detectedSwitchCode = code
                    }
                    "bright_value_v2" -> bright = (item.optInt("value", bright * 10) / 10).coerceIn(0, 100)
                    "bright_value" -> bright = (item.optInt("value", 255) * 100 / 255).coerceIn(0, 100)
                    "temp_set" -> tSet = item.optInt("value", 210) / 10.0
                    "temp_current" -> tCur = item.optInt("value", 205) / 10.0
                }
            }
        }
        return dev.copy(
            powerOn = pwr,
            brightness = bright,
            targetTemp = tSet,
            currentTemp = tCur,
            tuyaSwitchCode = detectedSwitchCode,
            online = true,
            lastStatusText = "Tuya Sync (${if (pwr) "AN" else "AUS"})",
            updatedAt = nowStamp(),
        )
    }

    // ---- 4) Amazon Alexa Routine Trigger (Voice Monkey v2 / NotifyMe / Webhook) ----

    private fun executeAlexaRoutine(dev: SmartHomeDevice): String {
        val rawEndpoint = dev.endpointUrl.trim()
        val token = credentials.alexaDefaultToken.trim()

        val targetUrl: String
        val method: String
        val body: String?

        when {
            rawEndpoint.startsWith("http://") || rawEndpoint.startsWith("https://") -> {
                if (rawEndpoint.contains("notifymyecho.com", ignoreCase = true)) {
                    targetUrl = rawEndpoint
                    method = "POST"
                    body = JSONObject()
                        .put("notification", dev.name)
                        .put("accessCode", token.ifEmpty { dev.remoteDeviceId })
                        .toString()
                } else if (rawEndpoint.contains("voicemonkey.io", ignoreCase = true)) {
                    targetUrl = rawEndpoint
                    method = "GET"
                    body = null
                } else {
                    targetUrl = rawEndpoint
                    method = "POST"
                    body = JSONObject()
                        .put("routine", dev.remoteDeviceId.ifEmpty { dev.name })
                        .put("source", "NestHubCustomOS")
                        .toString()
                }
            }
            token.isNotEmpty() && dev.remoteDeviceId.isNotEmpty() -> {
                // Voice Monkey API v2 direct routine trigger
                targetUrl = "https://api-v2.voicemonkey.io/trigger?token=$token&device=${dev.remoteDeviceId}"
                method = "GET"
                body = null
            }
            else -> throw IllegalArgumentException(
                "Für Alexa-Routinen bitte eine Trigger-URL (Voice Monkey / NotifyMe / Home Assistant Webhook) oder Token + Routine-ID angeben.",
            )
        }

        val code = httpRawStatus(method, targetUrl, body)
        if (code !in 200..299) {
            throw IllegalStateException("Alexa-Trigger HTTP $code von $targetUrl")
        }
        return "Alexa-Routine ausgelöst (HTTP $code)"
    }

    // ---- 5) Universal HTTP/REST IoT (Shelly, Tasmota, ESPHome, Home Assistant) ----

    private fun httpIotAuthHeaders(): Map<String, String> {
        val haToken = credentials.homeAssistantToken.trim()
        return if (haToken.isNotEmpty()) {
            mapOf("Authorization" to "Bearer $haToken")
        } else {
            emptyMap()
        }
    }

    private fun executeHttpIot(
        dev: SmartHomeDevice,
        powerOn: Boolean,
        brightness: Int,
        targetTemp: Double,
    ): String {
        val stateWord = if (powerOn) "on" else "off"
        val template = when {
            dev.endpointUrl.isNotBlank() -> dev.endpointUrl.trim()
            dev.host.isNotBlank() -> "http://${dev.host.trim()}/rpc/Switch.Set?id=0&on=$powerOn"
            else -> throw IllegalArgumentException("HTTP-IoT benötigt Host/IP oder Endpoint-URL.")
        }
        val resolvedUrl = template
            .replace("{state}", stateWord)
            .replace("{on}", powerOn.toString())
            .replace("{brightness}", brightness.toString())
            .replace("{temp}", targetTemp.toString())
            .replace("{entity_id}", dev.remoteDeviceId.trim())

        val isPost = !resolvedUrl.contains("?") && (resolvedUrl.contains("/api/") || resolvedUrl.contains("/webhook/"))
        val body = if (isPost) {
            JSONObject()
                .put("state", stateWord)
                .put("powerOn", powerOn)
                .put("brightness", brightness)
                .put("targetTemp", targetTemp)
                .apply {
                    if (dev.remoteDeviceId.isNotBlank()) {
                        put("entity_id", dev.remoteDeviceId.trim())
                    }
                }
                .toString()
        } else {
            null
        }
        val code = httpRawStatus(if (isPost) "POST" else "GET", resolvedUrl, body, httpIotAuthHeaders())
        if (code !in 200..299) {
            throw IllegalStateException("HTTP-IoT antwortete mit HTTP $code")
        }
        return "HTTP-IoT: ${stateWord.uppercase()} (HTTP $code)"
    }

    private fun refreshHttpIot(dev: SmartHomeDevice): SmartHomeDevice {
        val url = when {
            dev.endpointUrl.isNotBlank() && !dev.endpointUrl.contains("{") -> dev.endpointUrl.trim()
            dev.host.isNotBlank() -> "http://${dev.host.trim()}/rpc/Switch.GetStatus?id=0"
            else -> return dev
        }
        val json = httpJsonRequest("GET", url, httpIotAuthHeaders(), null)
        val pwr = when {
            json.has("output") -> json.optBoolean("output", dev.powerOn)
            json.has("ison") -> json.optBoolean("ison", dev.powerOn)
            json.has("powerOn") -> json.optBoolean("powerOn", dev.powerOn)
            json.has("POWER") -> json.optString("POWER").equals("ON", ignoreCase = true)
            json.has("state") -> json.optString("state").equals("on", ignoreCase = true)
            else -> dev.powerOn
        }
        val curTemp = when {
            json.has("temperature") -> json.optDouble("temperature", dev.currentTemp)
            json.optJSONObject("temperature")?.has("tC") == true ->
                json.getJSONObject("temperature").optDouble("tC", dev.currentTemp)
            else -> dev.currentTemp
        }
        return dev.copy(
            powerOn = pwr,
            currentTemp = if (curTemp.isNaN()) dev.currentTemp else curTemp,
            online = true,
            lastStatusText = "HTTP Sync (${if (pwr) "AN" else "AUS"})",
            updatedAt = nowStamp(),
        )
    }

    // ---- Network & Crypto Primitives ----------------------------------------

    private fun httpJsonRequest(
        method: String,
        urlStr: String,
        headers: Map<String, String>,
        body: String?,
    ): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 7000
            readTimeout = 8000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "NestHubCustomOS-SmartHome/1.9")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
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
                throw IllegalStateException("HTTP $code von $urlStr: ${text.take(160)}")
            }
            return if (text.trim().startsWith("{")) JSONObject(text) else JSONObject().put("error", 0).put("raw", text)
        } finally {
            conn.disconnect()
        }
    }

    private fun httpRawStatus(
        method: String,
        urlStr: String,
        body: String?,
        headers: Map<String, String> = emptyMap(),
    ): Int {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 7000
            readTimeout = 8000
            setRequestProperty("User-Agent", "NestHubCustomOS-SmartHome/1.9")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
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
            runCatching {
                (if (code in 200..299) conn.inputStream else conn.errorStream)?.close()
            }
            return code
        } finally {
            conn.disconnect()
        }
    }

    private fun normalizeHostPort(rawHost: String, defaultPort: Int): String {
        val h = rawHost.trim().removePrefix("http://").removePrefix("https://").trimEnd('/')
        require(h.isNotEmpty()) { "Geräte-IP/Host fehlt." }
        return if (h.contains(":")) h else "$h:$defaultPort"
    }

    private fun nowStamp(): String = synchronized(lock) { tsFmt.format(Date()) }

    private fun loadDevices(): List<SmartHomeDevice> {
        synchronized(lock) {
            if (!devicesFile.exists()) {
                val defaults = defaultStarterDevices()
                persistDevicesLocked(defaults)
                return defaults
            }
            return try {
                val arr = JSONArray(devicesFile.readText(Charsets.UTF_8))
                val list = mutableListOf<SmartHomeDevice>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    list.add(SmartHomeDevice.fromJson(obj))
                }
                list
            } catch (_: Exception) {
                defaultStarterDevices()
            }
        }
    }

    private fun persistDevicesLocked(list: List<SmartHomeDevice>) {
        devicesFile.parentFile?.mkdirs()
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        devicesFile.writeText(arr.toString(2) + "\n", Charsets.UTF_8)
    }

    private fun loadCredentials(): SmartHomeCredentials {
        synchronized(lock) {
            if (!credentialsFile.exists()) return SmartHomeCredentials()
            return try {
                SmartHomeCredentials.fromJson(JSONObject(credentialsFile.readText(Charsets.UTF_8)))
            } catch (_: Exception) {
                SmartHomeCredentials()
            }
        }
    }

    companion object {
        fun computeTuyaSignature(
            clientId: String,
            secret: String,
            accessToken: String,
            timestamp: String,
            nonce: String,
            method: String,
            body: String,
            pathAndQuery: String,
        ): String {
            val contentSha256 = MessageDigest.getInstance("SHA-256")
                .digest(body.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
            val stringToSign = "${method.uppercase(Locale.US)}\n$contentSha256\n\n$pathAndQuery"
            val payload = "$clientId$accessToken$timestamp$nonce$stringToSign"
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return mac.doFinal(payload.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02X".format(it) }
        }

        fun computeHmacSha256Base64(secret: String, payload: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val raw = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
            return java.util.Base64.getEncoder().encodeToString(raw)
        }

        fun parseTuyaUdpFrame(data: ByteArray, length: Int): JSONObject? {
            if (length < 24) return null
            // Check 0x000055AA prefix
            val prefix = ((data[0].toInt() and 0xFF) shl 24) or
                ((data[1].toInt() and 0xFF) shl 16) or
                ((data[2].toInt() and 0xFF) shl 8) or
                (data[3].toInt() and 0xFF)
            if (prefix != 0x000055AA) return null
            val slice = String(data, 20, length - 20, Charsets.UTF_8)
            val start = slice.indexOf('{')
            val end = slice.lastIndexOf('}')
            if (start >= 0 && end > start) {
                return runCatching { JSONObject(slice.substring(start, end + 1)) }.getOrNull()
            }
            return JSONObject()
        }

        private fun extractHttpHeader(raw: String, headerName: String): String {
            for (line in raw.lines()) {
                val idx = line.indexOf(':')
                if (idx > 0 && line.substring(0, idx).trim().equals(headerName, ignoreCase = true)) {
                    return line.substring(idx + 1).trim()
                }
            }
            return ""
        }

        fun defaultStarterDevices(): List<SmartHomeDevice> = emptyList()
    }
}
