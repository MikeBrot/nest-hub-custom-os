package de.mikebrot.nesthubos

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AndroidUpdateStatus(
    val status: String, // up_to_date | update_available | error
    val localSha: String,
    val remoteSha: String,
    val remoteMessage: String,
    val latestReleaseTag: String,
    val apkDownloadUrl: String?,
    val detail: String,
    val apkSha256Url: String? = null,
)

/**
 * Checks MikeBrot/nest-hub-custom-os (latest GitHub Release + main branch) via GitHub REST API
 * and downloads, SHA-256 verifies, and launches APK updates via Android FileProvider.
 */
class GitHubUpdater(
    private val logger: DebugLogStore,
    private val repoOwner: String = BuildConfig.REPO_OWNER,
    private val repoName: String = BuildConfig.REPO_NAME,
    private val branch: String = BuildConfig.REPO_BRANCH,
    private val localSha: String = BuildConfig.GIT_COMMIT_SHA,
    private val localVersionName: String = BuildConfig.VERSION_NAME,
) {

    fun checkForUpdates(): AndroidUpdateStatus {
        logger.log("Prüfe GitHub $repoOwner/$repoName ($branch) auf Updates (lokal v$localVersionName)...", "INFO", "UPDATER")
        return try {
            val commitJson = httpGetJson(
                "https://api.github.com/repos/$repoOwner/$repoName/commits/$branch",
            )
            val remoteSha = commitJson.optString("sha", "")
            val commitObj = commitJson.optJSONObject("commit")
            val remoteMsg = commitObj?.optString("message", "").orEmpty().lineSequence().firstOrNull().orEmpty()

            var releaseTag = ""
            var apkUrl: String? = null
            var sha256Url: String? = null
            try {
                val relJson = httpGetJson(
                    "https://api.github.com/repos/$repoOwner/$repoName/releases/latest",
                )
                releaseTag = relJson.optString("tag_name", "")
                val assets = relJson.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val name = asset.optString("name", "")
                        val dl = asset.optString("browser_download_url", "").ifEmpty { null }
                        when {
                            name.endsWith(".apk", ignoreCase = true) && apkUrl == null -> apkUrl = dl
                            name.endsWith(".apk.sha256", ignoreCase = true) && sha256Url == null -> sha256Url = dl
                        }
                    }
                }
                val relBody = relJson.optString("body", "")
                if (apkUrl == null) {
                    apkUrl = extractUrlFromReleaseBody(relBody, ".apk")
                        ?: buildRawReleaseUrl(repoOwner, repoName, branch, releaseTag, ".apk")
                }
                if (sha256Url == null) {
                    sha256Url = extractUrlFromReleaseBody(relBody, ".apk.sha256")
                        ?: buildRawReleaseUrl(repoOwner, repoName, branch, releaseTag, ".apk.sha256")
                }
            } catch (_: Exception) {
                // No GitHub Release published yet; main commit check still succeeded.
            }

            val updateAvailable = if (releaseTag.isNotBlank()) {
                compareSemVer(releaseTag, localVersionName) > 0
            } else {
                !(localSha.isNotEmpty() && localSha != "unknown" && localSha == remoteSha)
            }
            val status = if (updateAvailable) "update_available" else "up_to_date"
            val detail = when {
                !updateAvailable && releaseTag.isNotBlank() ->
                    "Installierte Version v$localVersionName ist aktuell (Release $releaseTag · Commit ${remoteSha.take(8)})."
                !updateAvailable ->
                    "App-Build entspricht dem neuesten main-Commit (${remoteSha.take(8)})."
                apkUrl != null ->
                    "Neues Release $releaseTag verfügbar (installiert: v$localVersionName · Commit ${remoteSha.take(8)})."
                else ->
                    "Neuer Commit auf main: ${remoteSha.take(8)} ($remoteMsg)."
            }

            logger.log(detail, "INFO", "UPDATER")
            AndroidUpdateStatus(
                status = status,
                localSha = localSha,
                remoteSha = remoteSha,
                remoteMessage = remoteMsg,
                latestReleaseTag = releaseTag,
                apkDownloadUrl = apkUrl,
                detail = detail,
                apkSha256Url = sha256Url,
            )
        } catch (e: Exception) {
            val msg = "Update-Prüfung fehlgeschlagen: ${e.message}"
            logger.log(msg, "WARN", "UPDATER")
            AndroidUpdateStatus(
                status = "error",
                localSha = localSha,
                remoteSha = "",
                remoteMessage = "",
                latestReleaseTag = "",
                apkDownloadUrl = null,
                detail = msg,
                apkSha256Url = null,
            )
        }
    }

    fun downloadAndPromptInstall(
        context: Context,
        apkUrl: String,
        expectedSha256Url: String? = null,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            logger.log("Installations-Berechtigung fehlt — öffne Android-Einstellungen (Unbekannte Apps).", "WARN", "UPDATER")
            PermissionHelper.openInstallUnknownAppsSettings(context)
            throw IllegalStateException("Bitte zuerst 'Unbekannte Apps installieren' für Nest Hub Custom OS erlauben.")
        }

        val expectedHash = expectedSha256Url?.takeIf { it.isNotBlank() }?.let { url ->
            runCatching { parseSha256Hex(httpGetText(url)) }.getOrNull()
        }

        logger.log("Lade APK-Update herunter: $apkUrl", "INFO", "UPDATER")
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tmpApk = File(updatesDir, "nest-hub-custom-os-update.apk.tmp")
        val apkFile = File(updatesDir, "nest-hub-custom-os-update.apk")

        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 60000
            setRequestProperty("User-Agent", "$repoName-android-updater")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("APK-Download fehlgeschlagen (HTTP $code).")
            }
            val digest = MessageDigest.getInstance("SHA-256")
            conn.inputStream.use { input ->
                tmpApk.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        digest.update(buf, 0, n)
                    }
                }
            }
            val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
            if (!expectedHash.isNullOrBlank()) {
                if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                    tmpApk.delete()
                    throw SecurityException(
                        "SHA-256-Prüfsumme der APK stimmt nicht überein (erwartet ${expectedHash.take(12)}, erhalten ${actualHash.take(12)})!",
                    )
                }
                logger.log("APK SHA-256 erfolgreich verifiziert (${actualHash.take(16)}...).", "INFO", "UPDATER")
            }
            if (!tmpApk.renameTo(apkFile)) {
                tmpApk.copyTo(apkFile, overwrite = true)
                tmpApk.delete()
            }
        } catch (e: Exception) {
            tmpApk.delete()
            throw e
        } finally {
            conn.disconnect()
        }

        logger.log("APK heruntergeladen (${apkFile.length()} Bytes) — starte Installer...", "INFO", "UPDATER")

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun httpGetText(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("User-Agent", "$repoName-android-updater")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code von $url")
            }
            return body
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGetJson(url: String): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "$repoName-android-updater")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code von $url")
            }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        fun compareSemVer(a: String, b: String): Int {
            fun parseParts(raw: String): List<Int> =
                raw.trim().removePrefix("v").removePrefix("V")
                    .substringBefore("-")
                    .split(".")
                    .map { it.toIntOrNull() ?: 0 }
            val pa = parseParts(a)
            val pb = parseParts(b)
            val len = maxOf(pa.size, pb.size)
            for (i in 0 until len) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }

        fun parseSha256Hex(raw: String): String? {
            val token = raw.trim().split(Regex("\\s+")).firstOrNull().orEmpty()
            return if (Regex("^[0-9a-fA-F]{64}$").matches(token)) token.lowercase() else null
        }

        fun extractUrlFromReleaseBody(body: String, suffix: String): String? {
            if (body.isBlank()) return null
            val escapedSuffix = Regex.escape(suffix)
            val pattern = Regex("""https://[^\s)\]"'<>]+$escapedSuffix(?=[)\]"'<>\s]|$)""", RegexOption.IGNORE_CASE)
            return pattern.find(body)?.value
        }

        fun buildRawReleaseUrl(
            repoOwner: String,
            repoName: String,
            branch: String,
            releaseTag: String,
            suffix: String,
        ): String? {
            val cleanTag = releaseTag.trim()
            if (cleanTag.isEmpty()) return null
            return "https://github.com/$repoOwner/$repoName/raw/$branch/releases/$repoName-$cleanTag$suffix"
        }
    }
}
