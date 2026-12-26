package de.mikebrot.nesthubos

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class AndroidUpdateStatus(
    val status: String, // up_to_date | update_available | error
    val localSha: String,
    val remoteSha: String,
    val remoteMessage: String,
    val latestReleaseTag: String,
    val apkDownloadUrl: String?,
    val detail: String,
)

/**
 * Checks MikeBrot/nest-hub-custom-os (main branch + latest release APK asset) via GitHub REST API
 * and downloads/launches APK updates via Android FileProvider.
 */
class GitHubUpdater(
    private val logger: DebugLogStore,
    private val repoOwner: String = BuildConfig.REPO_OWNER,
    private val repoName: String = BuildConfig.REPO_NAME,
    private val branch: String = BuildConfig.REPO_BRANCH,
    private val localSha: String = BuildConfig.GIT_COMMIT_SHA,
) {

    fun checkForUpdates(): AndroidUpdateStatus {
        logger.log("Prüfe GitHub $repoOwner/$repoName ($branch) auf Updates...", "INFO", "UPDATER")
        return try {
            val commitJson = httpGetJson(
                "https://api.github.com/repos/$repoOwner/$repoName/commits/$branch",
            )
            val remoteSha = commitJson.optString("sha", "")
            val commitObj = commitJson.optJSONObject("commit")
            val remoteMsg = commitObj?.optString("message", "").orEmpty().lineSequence().firstOrNull().orEmpty()

            var releaseTag = ""
            var apkUrl: String? = null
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
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", "").ifEmpty { null }
                            break
                        }
                    }
                }
            } catch (_: Exception) {
                // No GitHub Release published yet; main commit check still succeeded.
            }

            val isSame = localSha.isNotEmpty() && localSha != "unknown" && localSha == remoteSha
            val status = if (isSame) "up_to_date" else "update_available"
            val detail = when {
                isSame -> "App-Build entspricht dem neuesten main-Commit (${remoteSha.take(8)})."
                apkUrl != null -> "Neuer Commit ${remoteSha.take(8)} & Release-APK ($releaseTag) verfügbar."
                else -> "Neuer Commit auf main: ${remoteSha.take(8)} ($remoteMsg)."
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
            )
        }
    }

    fun downloadAndPromptInstall(context: Context, apkUrl: String) {
        logger.log("Lade APK-Update herunter: $apkUrl", "INFO", "UPDATER")
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, "nest-hub-custom-os-update.apk")

        val conn = (URL(apkUrl).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 60000
            setRequestProperty("User-Agent", "$repoName-android-updater")
        }
        conn.inputStream.use { input ->
            apkFile.outputStream().use { output ->
                input.copyTo(output)
            }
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

    private fun httpGetJson(url: String): JSONObject {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "$repoName-android-updater")
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            throw IllegalStateException("HTTP $code von $url")
        }
        return JSONObject(body)
    }
}
