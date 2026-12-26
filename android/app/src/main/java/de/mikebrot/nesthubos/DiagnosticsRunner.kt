package de.mikebrot.nesthubos

import android.os.Build
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL

/**
 * Sequential Android / Network diagnostic runner with per-step return-code validation,
 * streaming all steps into debug.log.
 */
class DiagnosticsRunner(private val logger: DebugLogStore) {

    fun runSequentialChecks(targetHost: String?, targetPort: Int): Int {
        logger.log("=== Starte sequentielle Android/OMACHI-Diagnose ===", "CMD", "DIAG")

        // Step 1: Device & OS check
        logger.log(
            "[OK] Gerät: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE}, API ${Build.VERSION.SDK_INT})",
            "INFO",
            "DIAG",
        )

        // Step 2: LAN IPv4 check
        val lanIp = DashHubHttpServer.detectLanIpv4()
        if (lanIp == "127.0.0.1") {
            logger.log("[WARN] Keine aktive WLAN/LAN-IPv4 erkannt (nur 127.0.0.1).", "WARN", "DIAG")
        } else {
            logger.log("[OK] Aktive LAN-IPv4 für DashHub-Server: $lanIp", "INFO", "DIAG")
        }

        // Step 3: Optional Cast Port TCP reachability check
        if (!targetHost.isNullOrBlank()) {
            val reachable = try {
                Socket().use { s ->
                    s.connect(InetSocketAddress(targetHost.trim(), targetPort), 3000)
                }
                true
            } catch (_: Exception) {
                false
            }
            if (reachable) {
                logger.log("[OK] Nest Hub Cast-Port erreichbar: $targetHost:$targetPort", "INFO", "DIAG")
            } else {
                logger.log("[FAIL] Nest Hub Cast-Port nicht erreichbar: $targetHost:$targetPort", "ERROR", "DIAG")
                return 2
            }
        } else {
            logger.log("[INFO] Kein Ziel-Host angegeben — Cast-Port-Test übersprungen.", "INFO", "DIAG")
        }

        // Step 4: GitHub API reachability check
        val ghOk = try {
            val conn = (URL("https://api.github.com/repos/${BuildConfig.REPO_OWNER}/${BuildConfig.REPO_NAME}")
                .openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "nest-hub-custom-os-diag")
            }
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        }

        if (ghOk) {
            logger.log("[OK] GitHub-Repository API erreichbar (${BuildConfig.REPO_OWNER}/${BuildConfig.REPO_NAME}).", "INFO", "DIAG")
        } else {
            logger.log("[WARN] GitHub API aktuell nicht erreichbar (Offline-Modus aktiv).", "WARN", "DIAG")
        }

        logger.log("=== Diagnose abgeschlossen (RC=0) ===", "INFO", "DIAG")
        return 0
    }
}
