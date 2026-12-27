package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class BackupProgress(
    val percent: Int,
    val stepTitle: String,
    val bytesWritten: Long,
    val totalBytes: Long = -1L,
    val speedMbps: Double = 0.0,
)

data class BackupResult(
    val success: Boolean,
    val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String,
    val collectedItems: List<String>,
    val detail: String,
)

data class StoredBackupFile(
    val file: File,
    val sizeBytes: Long,
    val modifiedAt: String,
)

data class RestoreResult(
    val success: Boolean,
    val restoredItems: List<String>,
    val detail: String,
)

/**
 * Real Wi-Fi backup & restore service for Google Nest Hub (2nd Gen) & Custom OS:
 * 1) WLAN Device & OS Snapshot (.zip): Reads real local Cast Eureka HTTP/HTTPS endpoints
 *    (eureka_info, ssdp/device-desc.xml, timezones, alarms, Cast V2 status) plus all local
 *    Custom OS configs (layout, presets, scripts, schedules, smart-home, AI, dual-launcher) with SHA-256 manifest.
 * 2) Snapshot Restore (.zip): Restores saved Custom OS configuration files safely from a snapshot archive.
 * 3) Custom-OS Image Stream (.img / .tar.gz): Streams a raw OS backup image from a LAN HTTP/HTTPS URL.
 */
class NestHubBackupManager(
    private val defaultBackupDir: File,
    private val appFilesDir: File,
    private val logger: DebugLogStore,
    private val castStatusProvider: () -> CastStatusSnapshot = { CastStatusSnapshot(false) },
) {
    private val cancelled = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val tsFmt = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    private val humanFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    val isRunning: Boolean
        get() = running.get()

    fun cancel() {
        cancelled.set(true)
        logger.log("Backup-Abbruch angefordert...", "WARN", "BACKUP")
    }

    fun listBackups(dir: File = defaultBackupDir): List<StoredBackupFile> {
        if (!dir.exists()) return emptyList()
        return dir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".tmp") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { f ->
                StoredBackupFile(
                    file = f,
                    sizeBytes = f.length(),
                    modifiedAt = humanFmt.format(Date(f.lastModified())),
                )
            }
            .orEmpty()
    }

    fun deleteBackup(file: File): Boolean {
        val ok = file.exists() && file.delete()
        if (ok) logger.log("Backup gelöscht: ${file.name}", "INFO", "BACKUP")
        return ok
    }

    /**
     * Safely restores Custom OS JSON configuration files from a previously created `.zip` snapshot.
     * Validates entry size, JSON structure, and optional SHA-256 hashes from `manifest.json`
     * before atomically overwriting any local config files.
     */
    fun restoreFromZipSnapshot(zipFile: File): RestoreResult {
        if (!zipFile.exists() || !zipFile.isFile) {
            return RestoreResult(false, emptyList(), "Snapshot-Datei nicht gefunden: ${zipFile.name}")
        }
        val allowlist = mapOf(
            "custom_os/dashboard_layout.json" to "dashboard_layout.json",
            "custom_os/layout_presets.json" to "layout_presets.json",
            "custom_os/scripts.json" to "scripts.json",
            "custom_os/schedules.json" to "schedules.json",
            "custom_os/smarthome_devices.json" to "smarthome_devices.json",
            "custom_os/ai_config.json" to "ai_config.json",
            "custom_os/dual_launcher.json" to "dual_launcher.json",
            "custom_os/media_state.json" to "media_state.json",
        )
        val maxEntryBytes = 10 * 1024 * 1024 // 10 MB safety cap per JSON entry
        val stagedEntries = linkedMapOf<String, ByteArray>()
        var manifestHashes: JSONObject? = null
        val skippedInvalid = mutableListOf<String>()
        logger.log("Starte verifizierte Snapshot-Wiederherstellung aus ${zipFile.name}...", "CMD", "BACKUP")
        return try {
            java.util.zip.ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val name = entry.name
                        if (name == "manifest.json" || allowlist.containsKey(name)) {
                            val bytes = readBoundedBytes(zis, maxEntryBytes)
                            if (name == "manifest.json") {
                                runCatching {
                                    manifestHashes = JSONObject(String(bytes, Charsets.UTF_8))
                                        .optJSONObject("sha256ByEntry")
                                }
                            } else if (bytes.isNotEmpty()) {
                                stagedEntries[name] = bytes
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            if (stagedEntries.isEmpty()) {
                return RestoreResult(false, emptyList(), "Keine Custom-OS-Konfigurationen im ZIP gefunden (${zipFile.name}).")
            }

            // Verify SHA-256 hashes (when manifest is present) and JSON syntax BEFORE writing to disk
            val validatedToWrite = linkedMapOf<String, ByteArray>()
            for ((entryName, bytes) in stagedEntries) {
                val targetName = allowlist[entryName] ?: continue
                val expectedSha = manifestHashes?.optString(entryName).orEmpty()
                if (expectedSha.isNotEmpty()) {
                    val actualSha = sha256Bytes(bytes)
                    if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                        logger.log("SHA-256-Abweichung bei $entryName — Eintrag abgelehnt!", "ERROR", "BACKUP")
                        skippedInvalid.add("$targetName (SHA-256 ungültig)")
                        continue
                    }
                }
                val text = String(bytes, Charsets.UTF_8).trim()
                val jsonValid = runCatching {
                    when {
                        text.startsWith("{") -> { JSONObject(text); true }
                        text.startsWith("[") -> { JSONArray(text); true }
                        else -> false
                    }
                }.getOrDefault(false)
                if (!jsonValid) {
                    logger.log("Ungültiges JSON in $entryName — Eintrag übersprungen.", "WARN", "BACKUP")
                    skippedInvalid.add("$targetName (JSON ungültig)")
                    continue
                }
                validatedToWrite[targetName] = bytes
            }

            if (validatedToWrite.isEmpty()) {
                val reason = if (skippedInvalid.isNotEmpty()) {
                    "Snapshot-Prüfung fehlgeschlagen: ${skippedInvalid.joinToString(", ")}"
                } else {
                    "Keine gültigen Custom-OS-Konfigurationen im ZIP gefunden (${zipFile.name})."
                }
                logger.log(reason, "ERROR", "BACKUP")
                return RestoreResult(false, emptyList(), reason)
            }

            appFilesDir.mkdirs()
            val restored = mutableListOf<String>()
            for ((targetName, bytes) in validatedToWrite) {
                val targetFile = File(appFilesDir, targetName)
                val tmpFile = File(appFilesDir, "$targetName.restore.tmp")
                tmpFile.writeBytes(bytes)
                if (!tmpFile.renameTo(targetFile)) {
                    tmpFile.copyTo(targetFile, overwrite = true)
                    tmpFile.delete()
                }
                restored.add(targetName)
                logger.log("Wiederhergestellt & verifiziert: $targetName (${bytes.size} Bytes)", "INFO", "BACKUP")
            }

            val warnSuffix = if (skippedInvalid.isNotEmpty()) " (übersprungen: ${skippedInvalid.joinToString(", ")})" else ""
            val msg = "Snapshot wiederhergestellt (${restored.size} Dateien): ${restored.joinToString(", ")}$warnSuffix"
            logger.log(msg, "INFO", "BACKUP")
            RestoreResult(true, restored, msg)
        } catch (e: Exception) {
            val msg = "Snapshot-Wiederherstellung fehlgeschlagen: ${e.message}"
            logger.log(msg, "ERROR", "BACKUP")
            RestoreResult(false, emptyList(), msg)
        }
    }

    private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) {
                throw IllegalStateException("ZIP-Eintrag überschreitet Sicherheitslimit (${maxBytes / (1024 * 1024)} MB).")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Mode 1: Real WLAN Nest Hub OS-Metadata & Custom-OS Configuration Snapshot (.zip).
     * Queries documented local Cast Eureka ports (default 8008 HTTP / 8443 HTTPS) plus local files.
     */
    fun createWifiDeviceSnapshot(
        host: String,
        eurekaPort: Int = 8008,
        httpsFallbackPort: Int = 8443,
        targetDir: File = defaultBackupDir,
        onProgress: (BackupProgress) -> Unit = {},
    ): BackupResult {
        val cleanHost = host.trim()
        require(cleanHost.isNotEmpty()) { "Nest Hub IP/Host darf nicht leer sein." }
        if (!running.compareAndSet(false, true)) {
            throw IllegalStateException("Ein Backup läuft bereits.")
        }
        cancelled.set(false)
        targetDir.mkdirs()

        val stamp = tsFmt.format(Date())
        val outFile = File(targetDir, "nesthub_wlan_os_snapshot_$stamp.zip")
        val tmpFile = File(targetDir, "${outFile.name}.tmp")
        val collected = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val entryHashes = JSONObject()
        var totalBytes = 0L

        logger.log("Starte WLAN-OS-Snapshot von $cleanHost:$eurekaPort -> ${outFile.name}", "CMD", "BACKUP")

        val endpoints = listOf(
            "device/eureka_info.json" to "/setup/eureka_info?params=version,audio,name,build_info,detail,device_info,net,wifi,setup,settings,opt_in,opencast,multizone,night_mode_params,user_eq&options=detail",
            "device/ssdp_device_desc.xml" to "/ssdp/device-desc.xml",
            "device/supported_timezones.json" to "/setup/supported_timezones",
            "device/assistant_alarms.json" to "/setup/assistant/alarms",
        )
        val localFiles = listOf(
            "custom_os/dashboard_layout.json" to File(appFilesDir, "dashboard_layout.json"),
            "custom_os/layout_presets.json" to File(appFilesDir, "layout_presets.json"),
            "custom_os/scripts.json" to File(appFilesDir, "scripts.json"),
            "custom_os/schedules.json" to File(appFilesDir, "schedules.json"),
            "custom_os/smarthome_devices.json" to File(appFilesDir, "smarthome_devices.json"),
            "custom_os/ai_config.json" to File(appFilesDir, "ai_config.json"),
            "custom_os/dual_launcher.json" to File(appFilesDir, "dual_launcher.json"),
            "custom_os/media_state.json" to File(appFilesDir, "media_state.json"),
            "custom_os/debug.log" to File(appFilesDir, "debug.log"),
        )
        val totalSteps = endpoints.size + localFiles.size + 2
        var stepIdx = 0

        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(tmpFile))).use { zos ->
                // Step group A: Fetch live Nest Hub endpoints over Wi-Fi
                for ((entryName, path) in endpoints) {
                    checkCancelled()
                    stepIdx++
                    val pct = (stepIdx * 100) / totalSteps
                    onProgress(BackupProgress(pct, "Lese WLAN: $path", totalBytes))

                    val payload = fetchEndpointWithFallback(cleanHost, eurekaPort, httpsFallbackPort, path)
                    if (payload != null) {
                        writeZipEntry(zos, entryName, payload, entryHashes)
                        totalBytes += payload.size
                        collected.add(entryName)
                        logger.log("Gesichert ($entryName): ${payload.size} Bytes", "INFO", "BACKUP")
                    } else {
                        skipped.add(entryName)
                        logger.log("Endpunkt nicht verfügbar/übersprungen: $path", "WARN", "BACKUP")
                    }
                }

                // Step group B: Live Cast V2 status snapshot
                checkCancelled()
                stepIdx++
                onProgress(BackupProgress((stepIdx * 100) / totalSteps, "Sichere Cast-V2 Status", totalBytes))
                val castSnap = castStatusProvider()
                val castJson = JSONObject()
                    .put("connected", castSnap.connected)
                    .put("host", castSnap.host)
                    .put("port", castSnap.port)
                    .put("displayName", castSnap.displayName)
                    .put("appId", castSnap.appId)
                    .put("volumeLevel", castSnap.volumeLevel)
                    .put("volumeMuted", castSnap.volumeMuted)
                    .toString(2)
                    .toByteArray(Charsets.UTF_8)
                writeZipEntry(zos, "device/cast_v2_status.json", castJson, entryHashes)
                totalBytes += castJson.size
                collected.add("device/cast_v2_status.json")

                // Step group C: Local Custom OS configuration files
                for ((entryName, file) in localFiles) {
                    checkCancelled()
                    stepIdx++
                    onProgress(BackupProgress((stepIdx * 100) / totalSteps, "Sichere ${file.name}", totalBytes))
                    if (file.exists() && file.isFile) {
                        val bytes = file.readBytes()
                        writeZipEntry(zos, entryName, bytes, entryHashes)
                        totalBytes += bytes.size
                        collected.add(entryName)
                    } else {
                        skipped.add(entryName)
                    }
                }

                // Final step: Manifest with full integrity metadata
                checkCancelled()
                val manifest = JSONObject()
                    .put("format", "nest-hub-custom-os-wlan-snapshot-v2")
                    .put("createdAt", humanFmt.format(Date()))
                    .put("sourceHost", cleanHost)
                    .put("eurekaPort", eurekaPort)
                    .put("collectedEntries", JSONArray(collected))
                    .put("skippedEntries", JSONArray(skipped))
                    .put("sha256ByEntry", entryHashes)
                    .put(
                        "note",
                        "Stock Nest Hub (2. Gen.) erlaubt über WLAN nur Cast/Eureka-Systemdaten; Custom-OS-Konfigurationen können direkt aus diesem ZIP wiederhergestellt werden.",
                    )
                    .toString(2)
                    .toByteArray(Charsets.UTF_8)
                writeZipEntry(zos, "manifest.json", manifest, entryHashes)
                collected.add("manifest.json")
            }

            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            val finalSha = sha256File(outFile)
            onProgress(BackupProgress(100, "Backup abgeschlossen", outFile.length(), outFile.length()))
            val detail = "WLAN-Snapshot gespeichert: ${outFile.name} (${outFile.length()} Bytes, ${collected.size} Einträge)."
            logger.log("$detail SHA256=${finalSha.take(16)}...", "INFO", "BACKUP")
            return BackupResult(
                success = true,
                filePath = outFile.absolutePath,
                fileName = outFile.name,
                sizeBytes = outFile.length(),
                sha256 = finalSha,
                collectedItems = collected,
                detail = detail,
            )
        } catch (e: Exception) {
            tmpFile.delete()
            val msg = "WLAN-Backup abgebrochen/fehlgeschlagen: ${e.message}"
            logger.log(msg, "ERROR", "BACKUP")
            return BackupResult(
                success = false,
                filePath = "",
                fileName = "",
                sizeBytes = 0L,
                sha256 = "",
                collectedItems = collected,
                detail = msg,
            )
        } finally {
            running.set(false)
        }
    }

    /**
     * Mode 2: Streams a full OS image (.img / .tar.gz) from a user-configured LAN HTTP/HTTPS
     * backup endpoint running on a Custom-OS-enabled device with live progress & SHA-256.
     */
    fun streamCustomOsImage(
        imageUrl: String,
        targetDir: File = defaultBackupDir,
        onProgress: (BackupProgress) -> Unit = {},
    ): BackupResult {
        val cleanUrl = imageUrl.trim()
        require(cleanUrl.startsWith("http://") || cleanUrl.startsWith("https://")) {
            "Image-URL muss mit http:// oder https:// beginnen."
        }
        if (!running.compareAndSet(false, true)) {
            throw IllegalStateException("Ein Backup läuft bereits.")
        }
        cancelled.set(false)
        targetDir.mkdirs()

        val stamp = tsFmt.format(Date())
        val ext = when {
            cleanUrl.endsWith(".tar.gz", ignoreCase = true) -> ".tar.gz"
            cleanUrl.endsWith(".zip", ignoreCase = true) -> ".zip"
            cleanUrl.endsWith(".bin", ignoreCase = true) -> ".bin"
            else -> ".img"
        }
        val outFile = File(targetDir, "nesthub_os_image_$stamp$ext")
        val tmpFile = File(targetDir, "${outFile.name}.tmp")

        logger.log("Starte Custom-OS Image-Stream von $cleanUrl -> ${outFile.name}", "CMD", "BACKUP")

        try {
            val conn = openLanConnection(cleanUrl, connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("Server antwortete mit HTTP $code")
            }

            val totalBytes = conn.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            var written = 0L
            val startedAt = System.currentTimeMillis()
            var lastNotify = 0L

            conn.inputStream.use { input ->
                BufferedOutputStream(FileOutputStream(tmpFile)).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkCancelled()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        written += read

                        val now = System.currentTimeMillis()
                        if (now - lastNotify >= 150L) {
                            lastNotify = now
                            val elapsedSec = ((now - startedAt).coerceAtLeast(1L)) / 1000.0
                            val mbps = (written / (1024.0 * 1024.0)) / elapsedSec
                            val pct = if (totalBytes > 0) {
                                ((written * 100L) / totalBytes).toInt().coerceIn(0, 99)
                            } else {
                                50
                            }
                            onProgress(BackupProgress(pct, "Empfange OS-Image...", written, totalBytes, mbps))
                        }
                    }
                    out.flush()
                }
            }

            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            val shaHex = digest.digest().joinToString("") { "%02x".format(it) }
            val elapsedSec = ((System.currentTimeMillis() - startedAt).coerceAtLeast(1L)) / 1000.0
            val mbps = (written / (1024.0 * 1024.0)) / elapsedSec
            onProgress(BackupProgress(100, "OS-Image vollständig gesichert", written, written, mbps))
            val detail = "OS-Image gespeichert: ${outFile.name} ($written Bytes, SHA-256=${shaHex.take(16)}...)."
            logger.log(detail, "INFO", "BACKUP")
            return BackupResult(
                success = true,
                filePath = outFile.absolutePath,
                fileName = outFile.name,
                sizeBytes = written,
                sha256 = shaHex,
                collectedItems = listOf(outFile.name),
                detail = detail,
            )
        } catch (e: Exception) {
            tmpFile.delete()
            val msg = "Image-Backup fehlgeschlagen: ${e.message}"
            logger.log(msg, "ERROR", "BACKUP")
            return BackupResult(
                success = false,
                filePath = "",
                fileName = "",
                sizeBytes = 0L,
                sha256 = "",
                collectedItems = emptyList(),
                detail = msg,
            )
        } finally {
            running.set(false)
        }
    }

    private fun checkCancelled() {
        if (cancelled.get()) {
            throw InterruptedException("Vom Benutzer abgebrochen")
        }
    }

    private fun fetchEndpointWithFallback(
        host: String,
        httpPort: Int,
        httpsPort: Int,
        path: String,
    ): ByteArray? {
        val urls = buildList {
            add("http://$host:$httpPort$path")
            if (httpsPort > 0 && httpsPort != httpPort) {
                add("https://$host:$httpsPort$path")
            }
        }
        for (url in urls) {
            var conn: HttpURLConnection? = null
            try {
                conn = openLanConnection(url, connectTimeoutMs = 3500, readTimeoutMs = 5000)
                if (conn.responseCode in 200..299) {
                    return readAllBytes(conn.inputStream)
                }
            } catch (_: Exception) {
                // Try fallback port/protocol.
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }

    private fun openLanConnection(
        urlStr: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): HttpURLConnection {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = connectTimeoutMs
        conn.readTimeout = readTimeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "NestHubCustomOS-Backup/1.4")
        if (conn is HttpsURLConnection) {
            val trustAll = arrayOf<TrustManager>(
                object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                },
            )
            val ctx = SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
            conn.sslSocketFactory = ctx.socketFactory
            conn.hostnameVerifier = HostnameVerifier { _, _ -> true }
        }
        return conn
    }

    private fun readAllBytes(input: InputStream): ByteArray {
        input.use { src ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = src.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }
    }

    private fun writeZipEntry(
        zos: ZipOutputStream,
        entryName: String,
        bytes: ByteArray,
        entryHashes: JSONObject,
    ) {
        val entry = ZipEntry(entryName)
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
        entryHashes.put(entryName, sha256Bytes(bytes))
    }

    private fun sha256Bytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun sha256File(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
