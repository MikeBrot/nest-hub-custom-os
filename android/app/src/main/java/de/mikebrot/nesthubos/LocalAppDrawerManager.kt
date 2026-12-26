package de.mikebrot.nesthubos

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class InstalledAppItem(
    val packageName: String,
    val label: String,
    val isSystemApp: Boolean,
    val versionName: String,
    val icon: Drawable? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("packageName", packageName)
        .put("label", label)
        .put("isSystemApp", isSystemApp)
        .put("versionName", versionName)
}

/**
 * Local App-Drawer & APK management backed by Android's PackageManager.
 * Lists, filters, and launches all locally installed APKs directly from Custom OS
 * and exposes them over the DashHub HTTP API.
 */
class LocalAppDrawerManager(
    private val context: Context,
    private val logger: DebugLogStore,
) {
    fun queryInstalledApps(
        query: String = "",
        includeSystemApps: Boolean = true,
        loadIcons: Boolean = true,
    ): List<InstalledAppItem> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = pm.queryIntentActivities(mainIntent, 0)
        val seen = mutableSetOf<String>()
        val q = query.trim().lowercase(Locale.GERMANY)

        val items = mutableListOf<InstalledAppItem>()
        for (ri in resolved) {
            val ai = ri.activityInfo ?: continue
            val pkg = ai.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue

            val appInfo = ai.applicationInfo
            val isSystem = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            if (!includeSystemApps && isSystem) continue

            val label = runCatching { ri.loadLabel(pm)?.toString().orEmpty() }.getOrDefault("").ifBlank { pkg }
            if (q.isNotEmpty() && !label.lowercase(Locale.GERMANY).contains(q) && !pkg.lowercase(Locale.US).contains(q)) {
                continue
            }

            val ver = runCatching {
                pm.getPackageInfo(pkg, 0).versionName.orEmpty()
            }.getOrDefault("")

            val icon = if (loadIcons) runCatching { ri.loadIcon(pm) }.getOrNull() else null
            items.add(
                InstalledAppItem(
                    packageName = pkg,
                    label = label,
                    isSystemApp = isSystem,
                    versionName = ver,
                    icon = icon,
                ),
            )
        }

        items.sortBy { it.label.lowercase(Locale.GERMANY) }
        return items
    }

    fun launchApp(packageName: String): Boolean {
        val cleanPkg = packageName.trim()
        if (cleanPkg.isEmpty()) return false
        val pm = context.packageManager
        val launchIntent = pm.getLaunchIntentForPackage(cleanPkg) ?: run {
            logger.log("Kein Start-Intent für Paket '$cleanPkg' gefunden.", "WARN", "APP_DRAWER")
            return false
        }
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launchIntent)
            logger.log("Lokale App gestartet: $cleanPkg", "INFO", "APP_DRAWER")
            true
        } catch (e: Exception) {
            logger.log("App-Start fehlgeschlagen ($cleanPkg): ${e.message}", "ERROR", "APP_DRAWER")
            false
        }
    }

    fun toJsonArray(query: String = "", includeSystemApps: Boolean = true): JSONArray {
        val arr = JSONArray()
        queryInstalledApps(query = query, includeSystemApps = includeSystemApps, loadIcons = false)
            .forEach { arr.put(it.toJson()) }
        return arr
    }
}
