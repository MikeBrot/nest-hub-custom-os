package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class DashboardLayoutPreset(
    val id: String,
    val name: String,
    val description: String = "",
    val colorScheme: String = "dark_blue", // dark_blue | emerald | purple_ai | amber_warm
    val createdAt: String = "",
    val layout: DashboardLayoutConfig,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("description", description)
        .put("colorScheme", colorScheme)
        .put("createdAt", createdAt)
        .put("layout", layout.toJson())

    companion object {
        fun fromJson(obj: JSONObject): DashboardLayoutPreset {
            val layoutObj = obj.optJSONObject("layout") ?: JSONObject()
            return DashboardLayoutPreset(
                id = obj.optString("id").ifBlank { "preset-${UUID.randomUUID().toString().take(8)}" },
                name = obj.optString("name", "Unbenanntes Preset"),
                description = obj.optString("description", ""),
                colorScheme = obj.optString("colorScheme", "dark_blue"),
                createdAt = obj.optString("createdAt", ""),
                layout = DashboardLayoutConfig.fromJson(layoutObj),
            )
        }
    }
}

/**
 * Persistent Preset Manager (`layout_presets.json`) for saving, naming, loading, and deleting
 * full dashboard layout presets (tile arrangements, widget sizes, color schemes, pages).
 */
class LayoutPresetManager(
    private val presetsFile: File,
    private val layoutStore: DashboardLayoutStore,
    private val logger: DebugLogStore,
) {
    private val lock = Any()
    private val dateFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.GERMANY)

    @Volatile
    private var presets: List<DashboardLayoutPreset> = loadFromDisk()

    fun listPresets(): List<DashboardLayoutPreset> = presets

    fun getPreset(id: String): DashboardLayoutPreset? = presets.firstOrNull { it.id == id }

    fun saveCurrentAsPreset(
        name: String,
        description: String = "",
        colorScheme: String = "dark_blue",
        existingId: String = "",
    ): DashboardLayoutPreset {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "Preset-Name darf nicht leer sein." }
        val now = synchronized(lock) { dateFmt.format(Date()) }
        val preset = DashboardLayoutPreset(
            id = existingId.ifBlank { "preset-${UUID.randomUUID().toString().take(8)}" },
            name = cleanName,
            description = description.trim(),
            colorScheme = colorScheme.ifBlank { "dark_blue" },
            createdAt = now,
            layout = layoutStore.getLayout(),
        )
        synchronized(lock) {
            val exists = presets.any { it.id == preset.id }
            presets = if (exists) {
                presets.map { if (it.id == preset.id) preset else it }
            } else {
                presets + preset
            }
            persistLocked(presets)
        }
        logger.log("Layout-Preset gespeichert: '${preset.name}' (${preset.layout.widgets.size} Kacheln).", "INFO", "PRESET")
        return preset
    }

    fun loadPreset(id: String): DashboardLayoutConfig {
        val preset = getPreset(id)
            ?: throw IllegalArgumentException("Preset nicht gefunden: $id")
        val applied = layoutStore.replaceFromJson(preset.layout.toJson().toString())
        logger.log("Layout-Preset '${preset.name}' geladen (${applied.widgets.size} Kacheln).", "INFO", "PRESET")
        return applied
    }

    fun renamePreset(id: String, newName: String): DashboardLayoutPreset {
        val clean = newName.trim()
        require(clean.isNotEmpty()) { "Neuer Preset-Name darf nicht leer sein." }
        var updatedItem: DashboardLayoutPreset? = null
        synchronized(lock) {
            presets = presets.map { p ->
                if (p.id == id) {
                    p.copy(name = clean).also { updatedItem = it }
                } else {
                    p
                }
            }
            if (updatedItem != null) persistLocked(presets)
        }
        val result = updatedItem ?: throw IllegalArgumentException("Preset nicht gefunden: $id")
        logger.log("Layout-Preset umbenannt -> '${result.name}'.", "INFO", "PRESET")
        return result
    }

    fun deletePreset(id: String): Boolean {
        val removed: Boolean
        synchronized(lock) {
            val next = presets.filterNot { it.id == id }
            removed = next.size < presets.size
            if (removed) {
                presets = next
                persistLocked(next)
            }
        }
        if (removed) {
            logger.log("Layout-Preset gelöscht (id=$id).", "INFO", "PRESET")
        }
        return removed
    }

    fun toJsonArray(): JSONArray {
        val arr = JSONArray()
        presets.forEach { arr.put(it.toJson()) }
        return arr
    }

    fun reloadFromDisk(): List<DashboardLayoutPreset> {
        val reloaded = loadFromDisk()
        synchronized(lock) {
            presets = reloaded
        }
        logger.log("Layout-Presets neu von Disk geladen (${reloaded.size} Einträge).", "INFO", "PRESET")
        return reloaded
    }

    private fun loadFromDisk(): List<DashboardLayoutPreset> {
        synchronized(lock) {
            if (!presetsFile.exists()) {
                val defaults = defaultPresets()
                persistLocked(defaults)
                return defaults
            }
            return try {
                val arr = JSONArray(presetsFile.readText(Charsets.UTF_8))
                val list = mutableListOf<DashboardLayoutPreset>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    list.add(DashboardLayoutPreset.fromJson(obj))
                }
                if (list.isEmpty()) defaultPresets() else list
            } catch (_: Exception) {
                defaultPresets()
            }
        }
    }

    private fun persistLocked(list: List<DashboardLayoutPreset>) {
        presetsFile.parentFile?.mkdirs()
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        presetsFile.writeText(arr.toString(2) + "\n", Charsets.UTF_8)
    }

    companion object {
        fun defaultPresets(): List<DashboardLayoutPreset> = listOf(
            DashboardLayoutPreset(
                id = "preset-default-hub",
                name = "Standard Nest Hub",
                description = "Klassisches 3-Spalten-Dashboard mit Uhr, Netzwerk, Speicher & Status.",
                colorScheme = "dark_blue",
                createdAt = "Standard",
                layout = DashboardLayoutConfig(),
            ),
            DashboardLayoutPreset(
                id = "preset-media-cinema",
                name = "Medien & Kino-Zentrale",
                description = "Große Web-Player-Kachel (YouTube / Webradio), Uhrzeit & Schnell-Steuerung.",
                colorScheme = "emerald",
                createdAt = "Standard",
                layout = DashboardLayoutConfig(
                    columns = 3,
                    landscapeColumns = 3,
                    portraitColumns = 2,
                    widgets = listOf(
                        DashboardWidget("w-p-clock", "clock", "KINO-UHR", "", "#3FB950", 1, 1, shape = "rounded", borderStyle = "glow", icon = "🕒"),
                        DashboardWidget(
                            id = "w-p-player",
                            type = "media_player",
                            title = "LIVE WEB-PLAYER",
                            subtitle = "YouTube / Webradio",
                            accentColor = "#3FB950",
                            colSpan = 2,
                            rowSpan = 2,
                            url = "https://ice2.somafm.com/groovesalad-128-mp3",
                            shape = "rounded",
                            borderStyle = "glass",
                            icon = "🎵",
                        ),
                        DashboardWidget("w-p-net", "network", "STREAM-LAN", "Bereit", "#58A6FF", 1, 1, shape = "pill", borderStyle = "solid", icon = "📡"),
                    ),
                ),
            ),
            DashboardLayoutPreset(
                id = "preset-smarthome-ai",
                name = "Smart-Home & KI-Kommando",
                description = "4-Spalten-Zentrale mit 3D-KI-Avatar, Universal-Button und Smart-Home-Kacheln.",
                colorScheme = "purple_ai",
                createdAt = "Standard",
                layout = DashboardLayoutConfig(
                    columns = 4,
                    landscapeColumns = 4,
                    portraitColumns = 2,
                    widgets = listOf(
                        DashboardWidget("w-s-clock", "clock", "ZENTRALE", "", "#A371F7", 1, 1, shape = "rounded", borderStyle = "glow", icon = "🕒"),
                        DashboardWidget("w-s-ai", "ai_avatar", "3D KI-AVATAR", "Lokale KI Live", "#A371F7", 2, 2, shape = "rounded", borderStyle = "glow", icon = "🤖"),
                        DashboardWidget(
                            id = "w-s-univ",
                            type = "universal_button",
                            title = "KI-BRIEFING",
                            subtitle = "Tagesstatus abfragen",
                            accentColor = "#58A6FF",
                            colSpan = 1,
                            rowSpan = 1,
                            shape = "pill",
                            borderStyle = "glass",
                            icon = "🎛️",
                            actionType = "ai_prompt",
                            actionPayload = "Gib mir eine kurze System- und Tagesübersicht.",
                        ),
                        DashboardWidget("w-s-iot", "iot_device", "SMART-HOME", "Tuya / eWeLink", "#3FB950", 1, 1, shape = "rounded", borderStyle = "glass", icon = "🏠"),
                    ),
                ),
            ),
        )
    }
}
