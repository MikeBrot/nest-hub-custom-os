package de.mikebrot.nesthubos

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat

data class PermissionStatusItem(
    val name: String,
    val label: String,
    val granted: Boolean,
    val detail: String,
)

/**
 * Real Android permission manager verifying network, Wi-Fi multicast, and APK self-update
 * installation permissions (`REQUEST_INSTALL_PACKAGES`).
 */
object PermissionHelper {

    fun inspectPermissions(context: Context): List<PermissionStatusItem> {
        val items = mutableListOf<PermissionStatusItem>()

        fun checkManifestPerm(perm: String, label: String, okMsg: String) {
            val granted = ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
            items.add(
                PermissionStatusItem(
                    name = perm,
                    label = label,
                    granted = granted,
                    detail = if (granted) okMsg else "Nicht erteilt",
                ),
            )
        }

        checkManifestPerm(Manifest.permission.INTERNET, "Netzwerk & Cast V2 / HTTP", "Aktiv")
        checkManifestPerm(Manifest.permission.ACCESS_WIFI_STATE, "WLAN-Status & LAN-IP", "Aktiv")
        checkManifestPerm(Manifest.permission.CHANGE_WIFI_MULTICAST_STATE, "mDNS / SSDP Multicast-Suche", "Aktiv")

        val canInstall = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
        items.add(
            PermissionStatusItem(
                name = Manifest.permission.REQUEST_INSTALL_PACKAGES,
                label = "GitHub APK Selbst-Update Installation",
                granted = canInstall,
                detail = if (canInstall) "Erlaubt" else "Unbekannte Quellen in Einstellungen freigeben",
            ),
        )
        return items
    }

    fun openInstallUnknownAppsSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}
