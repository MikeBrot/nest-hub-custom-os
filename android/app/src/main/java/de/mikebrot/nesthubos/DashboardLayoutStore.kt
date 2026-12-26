package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class DashboardWidget(
    val id: String,
    val type: String, // clock | host_info | network | memory | battery | status | note | iframe | action_button | media_player | iot_device | ai_avatar | universal_button
    val title: String,
    val subtitle: String = "",
    val accentColor: String = "#58A6FF",
    val colSpan: Int = 1,
    val rowSpan: Int = 1,
    val url: String = "",
    val scriptId: String = "",
    val enabled: Boolean = true,
    val page: Int = 0,
    val shape: String = "rounded", // rect | rounded | pill | circle_icon
    val borderStyle: String = "solid", // solid | glow | dashed | glass | none
    val opacity: Double = 1.0,
    val icon: String = "",
    val targetId: String = "",
    val actionType: String = "script", // script | iot | media | ai_prompt | page | url | overlay
    val actionPayload: String = "",
) {
    fun resolvedIcon(): String {
        if (icon.isNotBlank()) return icon
        return when (type) {
            "clock" -> "🕒"
            "host_info" -> "📱"
            "network" -> "📡"
            "memory" -> "🧠"
            "battery" -> "🔋"
            "status" -> "✨"
            "note" -> "📝"
            "iframe" -> "🌐"
            "action_button" -> "⚡"
            "media_player" -> "🎵"
            "iot_device" -> "🏠"
            "ai_avatar" -> "🤖"
            "universal_button" -> "🎛️"
            "app_shortcut" -> "📲"
            else -> "▣"
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("type", type)
        .put("title", title)
        .put("subtitle", subtitle)
        .put("accentColor", accentColor)
        .put("colSpan", colSpan.coerceIn(1, 4))
        .put("rowSpan", rowSpan.coerceIn(1, 3))
        .put("url", url)
        .put("scriptId", scriptId)
        .put("enabled", enabled)
        .put("page", page.coerceIn(0, 9))
        .put("shape", shape.takeIf { it in VALID_SHAPES } ?: "rounded")
        .put("borderStyle", borderStyle.takeIf { it in VALID_BORDERS } ?: "solid")
        .put("opacity", opacity.coerceIn(0.35, 1.0))
        .put("icon", icon)
        .put("targetId", targetId)
        .put("actionType", actionType.takeIf { it in VALID_UNIVERSAL_ACTIONS } ?: "script")
        .put("actionPayload", actionPayload)

    companion object {
        val VALID_TYPES = listOf(
            "clock",
            "host_info",
            "network",
            "memory",
            "battery",
            "status",
            "note",
            "iframe",
            "action_button",
            "media_player",
            "iot_device",
            "ai_avatar",
            "universal_button",
            "app_shortcut",
        )

        val VALID_SHAPES = listOf("rounded", "rect", "pill", "circle_icon")
        val VALID_BORDERS = listOf("solid", "glow", "dashed", "glass", "none")
        val VALID_UNIVERSAL_ACTIONS = listOf("script", "iot", "media", "ai_prompt", "page", "url", "overlay")

        fun fromJson(obj: JSONObject): DashboardWidget = DashboardWidget(
            id = obj.optString("id").ifBlank { UUID.randomUUID().toString().take(8) },
            type = obj.optString("type", "note").ifBlank { "note" },
            title = obj.optString("title", "Kachel"),
            subtitle = obj.optString("subtitle", ""),
            accentColor = obj.optString("accentColor", "#58A6FF").ifBlank { "#58A6FF" },
            colSpan = obj.optInt("colSpan", 1).coerceIn(1, 4),
            rowSpan = obj.optInt("rowSpan", 1).coerceIn(1, 3),
            url = obj.optString("url", ""),
            scriptId = obj.optString("scriptId", ""),
            enabled = obj.optBoolean("enabled", true),
            page = obj.optInt("page", 0).coerceIn(0, 9),
            shape = obj.optString("shape", "rounded").takeIf { it in VALID_SHAPES } ?: "rounded",
            borderStyle = obj.optString("borderStyle", "solid").takeIf { it in VALID_BORDERS } ?: "solid",
            opacity = obj.optDouble("opacity", 1.0).let { if (it.isNaN()) 1.0 else it.coerceIn(0.35, 1.0) },
            icon = obj.optString("icon", ""),
            targetId = obj.optString("targetId", ""),
            actionType = obj.optString("actionType", "script").takeIf { it in VALID_UNIVERSAL_ACTIONS } ?: "script",
            actionPayload = obj.optString("actionPayload", ""),
        )
    }
}

data class DashboardLayoutConfig(
    val columns: Int = 3,
    val portraitColumns: Int = 2,
    val landscapeColumns: Int = 3,
    val orientationMode: String = "auto", // auto | portrait | landscape
    val densityMode: String = "auto", // auto | compact | comfortable
    val lastOrientation: String = "landscape",
    val lastActiveTab: Int = 0,
    val refreshSeconds: Int = 15,
    val pages: List<String> = defaultPages(),
    val activePage: Int = 0,
    val animationsEnabled: Boolean = true,
    val glassmorphismEnabled: Boolean = true,
    val floatingAvatarOpen: Boolean = false,
    val revision: Long = 1L,
    val widgets: List<DashboardWidget> = defaultWidgets(),
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        widgets.forEach { arr.put(it.toJson()) }
        val pagesArr = JSONArray()
        val safePages = pages.ifEmpty { defaultPages() }
        safePages.forEach { pagesArr.put(it) }
        val landCols = landscapeColumns.coerceIn(2, 4)
        val portCols = portraitColumns.coerceIn(1, 3)
        return JSONObject()
            .put("columns", landCols)
            .put("portraitColumns", portCols)
            .put("landscapeColumns", landCols)
            .put("orientationMode", orientationMode)
            .put("densityMode", densityMode)
            .put("lastOrientation", lastOrientation)
            .put("lastActiveTab", lastActiveTab.coerceIn(0, 9))
            .put("refreshSeconds", refreshSeconds.coerceIn(5, 300))
            .put("pages", pagesArr)
            .put("activePage", activePage.coerceIn(0, safePages.lastIndex))
            .put("animationsEnabled", animationsEnabled)
            .put("glassmorphismEnabled", glassmorphismEnabled)
            .put("floatingAvatarOpen", floatingAvatarOpen)
            .put("revision", revision)
            .put("widgets", arr)
    }

    companion object {
        val VALID_ORIENTATION_MODES = listOf("auto", "portrait", "landscape")
        val VALID_DENSITY_MODES = listOf("auto", "compact", "comfortable")

        fun defaultPages(): List<String> = listOf(
            "Hauptseite",
            "Medien & Player",
            "Smart Home & KI",
        )

        fun defaultWidgets(): List<DashboardWidget> = listOf(
            DashboardWidget("w-clock", "clock", "UHRZEIT & DATUM", "", "#58A6FF", 1, 1, icon = "🕒", borderStyle = "glow"),
            DashboardWidget("w-host", "host_info", "HOST-GERÄT", "", "#58A6FF", 1, 1, icon = "📱"),
            DashboardWidget("w-net", "network", "NETZWERK (LAN)", "DashHub Android Server", "#3FB950", 1, 1, icon = "📡"),
            DashboardWidget("w-mem", "memory", "SPEICHER (APP JVM)", "Live /api/stats", "#58A6FF", 1, 1, icon = "🧠"),
            DashboardWidget("w-bat", "battery", "AKKU / STATUS", "Android Host", "#D29922", 1, 1, icon = "🔋"),
            DashboardWidget("w-mode", "status", "LAUNCHER v1.6", "Swipe · Player · IoT · KI", "#A371F7", 1, 1, icon = "✨", borderStyle = "glass"),
        )

        fun fromJson(obj: JSONObject): DashboardLayoutConfig {
            val arr = obj.optJSONArray("widgets")
            val parsed = mutableListOf<DashboardWidget>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    parsed.add(DashboardWidget.fromJson(item))
                }
            }
            val pagesArr = obj.optJSONArray("pages")
            val parsedPages = mutableListOf<String>()
            if (pagesArr != null) {
                for (i in 0 until pagesArr.length()) {
                    val name = pagesArr.optString(i).trim()
                    if (name.isNotEmpty()) parsedPages.add(name)
                }
            }
            val safePages = if (parsedPages.isEmpty()) defaultPages() else parsedPages

            val legacyCols = obj.optInt("columns", 3).coerceIn(2, 4)
            val landCols = obj.optInt("landscapeColumns", legacyCols).coerceIn(2, 4)
            val portCols = obj.optInt("portraitColumns", 2).coerceIn(1, 3)
            val orientMode = obj.optString("orientationMode", "auto")
                .takeIf { it in VALID_ORIENTATION_MODES } ?: "auto"
            val density = obj.optString("densityMode", "auto")
                .takeIf { it in VALID_DENSITY_MODES } ?: "auto"
            val lastOrient = obj.optString("lastOrientation", "landscape")
                .takeIf { it == "portrait" || it == "landscape" } ?: "landscape"

            return DashboardLayoutConfig(
                columns = landCols,
                portraitColumns = portCols,
                landscapeColumns = landCols,
                orientationMode = orientMode,
                densityMode = density,
                lastOrientation = lastOrient,
                lastActiveTab = obj.optInt("lastActiveTab", 0).coerceIn(0, 9),
                refreshSeconds = obj.optInt("refreshSeconds", 15).coerceIn(5, 300),
                pages = safePages,
                activePage = obj.optInt("activePage", 0).coerceIn(0, safePages.lastIndex),
                animationsEnabled = obj.optBoolean("animationsEnabled", true),
                glassmorphismEnabled = obj.optBoolean("glassmorphismEnabled", true),
                floatingAvatarOpen = obj.optBoolean("floatingAvatarOpen", false),
                revision = obj.optLong("revision", 1L),
                widgets = if (parsed.isEmpty()) defaultWidgets() else parsed,
            )
        }
    }
}

/**
 * Thread-safe persistent JSON store for multi-page Launcher layouts, tile shapes,
 * glass/glow visual effects, and multi-select batch editing (`dashboard_layout.json`).
 */
class DashboardLayoutStore(
    private val file: File,
    private val logger: DebugLogStore,
) {
    private val lock = Any()
    private val listeners = mutableListOf<(DashboardLayoutConfig) -> Unit>()

    @Volatile
    private var current: DashboardLayoutConfig = loadFromDisk()

    fun getLayout(): DashboardLayoutConfig = current

    fun addListener(listener: (DashboardLayoutConfig) -> Unit) {
        synchronized(lock) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: (DashboardLayoutConfig) -> Unit) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    fun setColumns(columns: Int): DashboardLayoutConfig = setLandscapeColumns(columns)

    fun setPortraitColumns(columns: Int): DashboardLayoutConfig {
        val clamped = columns.coerceIn(1, 3)
        return updateAndPersist("Hochformat-Spalten auf $clamped gesetzt") { cfg ->
            cfg.copy(portraitColumns = clamped)
        }
    }

    fun setLandscapeColumns(columns: Int): DashboardLayoutConfig {
        val clamped = columns.coerceIn(2, 4)
        return updateAndPersist("Querformat-Spalten auf $clamped gesetzt") { cfg ->
            cfg.copy(columns = clamped, landscapeColumns = clamped)
        }
    }

    fun setOrientationMode(mode: String): DashboardLayoutConfig {
        val valid = mode.takeIf { it in DashboardLayoutConfig.VALID_ORIENTATION_MODES } ?: "auto"
        return updateAndPersist("Ausrichtungs-Modus auf '$valid' gesetzt") { cfg ->
            cfg.copy(orientationMode = valid)
        }
    }

    fun setDensityMode(density: String): DashboardLayoutConfig {
        val valid = density.takeIf { it in DashboardLayoutConfig.VALID_DENSITY_MODES } ?: "auto"
        return updateAndPersist("UI-Dichte auf '$valid' gesetzt") { cfg ->
            cfg.copy(densityMode = valid)
        }
    }

    fun setActivePage(pageIndex: Int): DashboardLayoutConfig {
        return updateAndPersist("Aktive Launcher-Seite auf ${pageIndex + 1} gewechselt") { cfg ->
            cfg.copy(activePage = pageIndex.coerceIn(0, cfg.pages.lastIndex.coerceAtLeast(0)))
        }
    }

    fun addPage(pageName: String): DashboardLayoutConfig {
        val clean = pageName.trim().ifEmpty { "Seite ${current.pages.size + 1}" }
        return updateAndPersist("Launcher-Seite hinzugefügt: $clean") { cfg ->
            if (cfg.pages.size >= 8) cfg else cfg.copy(pages = cfg.pages + clean)
        }
    }

    fun setVisualEffects(
        animationsEnabled: Boolean = current.animationsEnabled,
        glassmorphismEnabled: Boolean = current.glassmorphismEnabled,
        floatingAvatarOpen: Boolean = current.floatingAvatarOpen,
    ): DashboardLayoutConfig {
        return updateAndPersist("Grafik- & Avatar-Optionen aktualisiert") { cfg ->
            cfg.copy(
                animationsEnabled = animationsEnabled,
                glassmorphismEnabled = glassmorphismEnabled,
                floatingAvatarOpen = floatingAvatarOpen,
            )
        }
    }

    fun saveUiViewState(orientation: String, activeTab: Int) {
        val cleanOrient = if (orientation == "portrait") "portrait" else "landscape"
        val cleanTab = activeTab.coerceIn(0, 9)
        synchronized(lock) {
            if (current.lastOrientation == cleanOrient && current.lastActiveTab == cleanTab) return
            val updated = current.copy(lastOrientation = cleanOrient, lastActiveTab = cleanTab)
            saveToDiskLocked(updated)
            current = updated
        }
    }

    fun addWidget(widget: DashboardWidget): DashboardLayoutConfig {
        val withId = if (widget.id.isBlank()) {
            widget.copy(id = "w-${UUID.randomUUID().toString().take(8)}")
        } else {
            widget
        }
        return updateAndPersist("Kachel hinzugefügt: ${withId.title} (${withId.type})") { cfg ->
            cfg.copy(widgets = cfg.widgets + withId)
        }
    }

    fun updateWidget(widget: DashboardWidget): DashboardLayoutConfig {
        return updateAndPersist("Kachel aktualisiert: ${widget.title}") { cfg ->
            val updated = cfg.widgets.map { if (it.id == widget.id) widget else it }
            cfg.copy(widgets = updated)
        }
    }

    fun removeWidget(widgetId: String): DashboardLayoutConfig {
        return updateAndPersist("Kachel entfernt (id=$widgetId)") { cfg ->
            cfg.copy(widgets = cfg.widgets.filterNot { it.id == widgetId })
        }
    }

    fun moveWidget(widgetId: String, delta: Int): DashboardLayoutConfig {
        return updateAndPersist("Kachel verschoben (id=$widgetId, delta=$delta)") { cfg ->
            val list = cfg.widgets.toMutableList()
            val idx = list.indexOfFirst { it.id == widgetId }
            if (idx < 0) return@updateAndPersist cfg
            val target = (idx + delta).coerceIn(0, list.lastIndex)
            if (target == idx) return@updateAndPersist cfg
            val item = list.removeAt(idx)
            list.add(target, item)
            cfg.copy(widgets = list)
        }
    }

    fun reorderWidget(fromIndex: Int, toIndex: Int): DashboardLayoutConfig {
        return updateAndPersist("Kachel per Drag&Drop verschoben ($fromIndex -> $toIndex)") { cfg ->
            val list = cfg.widgets.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) {
                return@updateAndPersist cfg
            }
            val item = list.removeAt(fromIndex)
            list.add(toIndex, item)
            cfg.copy(widgets = list)
        }
    }

    fun resizeWidget(widgetId: String, colSpan: Int, rowSpan: Int): DashboardLayoutConfig {
        val c = colSpan.coerceIn(1, 4)
        val r = rowSpan.coerceIn(1, 3)
        return updateAndPersist("Kachel-Größe geändert (id=$widgetId -> ${c}×${r})") { cfg ->
            val updated = cfg.widgets.map {
                if (it.id == widgetId) it.copy(colSpan = c, rowSpan = r) else it
            }
            cfg.copy(widgets = updated)
        }
    }

    /**
     * Multi-select batch update for shape, borderStyle, accentColor, page, or enabled state.
     */
    fun batchStyleWidgets(
        ids: Set<String>,
        shape: String? = null,
        borderStyle: String? = null,
        accentColor: String? = null,
        page: Int? = null,
        enabled: Boolean? = null,
    ): DashboardLayoutConfig {
        if (ids.isEmpty()) return current
        return updateAndPersist("Mehrfachauswahl bearbeitet (${ids.size} Kacheln)") { cfg ->
            val nextWidgets = cfg.widgets.map { w ->
                if (w.id !in ids) {
                    w
                } else {
                    w.copy(
                        shape = shape?.takeIf { it in DashboardWidget.VALID_SHAPES } ?: w.shape,
                        borderStyle = borderStyle?.takeIf { it in DashboardWidget.VALID_BORDERS } ?: w.borderStyle,
                        accentColor = accentColor?.takeIf { it.isNotBlank() } ?: w.accentColor,
                        page = page?.coerceIn(0, cfg.pages.lastIndex.coerceAtLeast(0)) ?: w.page,
                        enabled = enabled ?: w.enabled,
                    )
                }
            }
            cfg.copy(widgets = nextWidgets)
        }
    }

    /**
     * Multi-select batch delete.
     */
    fun batchDeleteWidgets(ids: Set<String>): DashboardLayoutConfig {
        if (ids.isEmpty()) return current
        return updateAndPersist("Mehrfachauswahl gelöscht (${ids.size} Kacheln)") { cfg ->
            cfg.copy(widgets = cfg.widgets.filterNot { it.id in ids })
        }
    }

    fun replaceFromJson(rawJson: String): DashboardLayoutConfig {
        val parsed = DashboardLayoutConfig.fromJson(JSONObject(rawJson))
        return updateAndPersist("Layout über JSON-API aktualisiert (${parsed.widgets.size} Kacheln)") {
            parsed
        }
    }

    fun resetToDefault(): DashboardLayoutConfig {
        return updateAndPersist("Layout auf Standard zurückgesetzt") {
            DashboardLayoutConfig(
                columns = 3,
                portraitColumns = 2,
                landscapeColumns = 3,
                orientationMode = "auto",
                densityMode = "auto",
                lastOrientation = current.lastOrientation,
                lastActiveTab = current.lastActiveTab,
                refreshSeconds = 15,
                pages = DashboardLayoutConfig.defaultPages(),
                activePage = 0,
                animationsEnabled = true,
                glassmorphismEnabled = true,
                floatingAvatarOpen = false,
                revision = current.revision + 1L,
                widgets = DashboardLayoutConfig.defaultWidgets(),
            )
        }
    }

    private fun updateAndPersist(
        logMessage: String,
        transform: (DashboardLayoutConfig) -> DashboardLayoutConfig,
    ): DashboardLayoutConfig {
        val snapshot: DashboardLayoutConfig
        val notifyList: List<(DashboardLayoutConfig) -> Unit>
        synchronized(lock) {
            val next = transform(current)
            snapshot = next.copy(revision = current.revision + 1L)
            saveToDiskLocked(snapshot)
            current = snapshot
            notifyList = listeners.toList()
        }
        logger.log("$logMessage (Rev ${snapshot.revision}).", "INFO", "EDITOR")
        for (l in notifyList) {
            try {
                l(snapshot)
            } catch (_: Exception) {
            }
        }
        return snapshot
    }

    private fun loadFromDisk(): DashboardLayoutConfig {
        synchronized(lock) {
            if (!file.exists()) {
                val initial = DashboardLayoutConfig()
                saveToDiskLocked(initial)
                return initial
            }
            return try {
                val raw = file.readText(Charsets.UTF_8)
                DashboardLayoutConfig.fromJson(JSONObject(raw))
            } catch (e: Exception) {
                logger.log("Layout-Datei fehlerhaft, lade Standard: ${e.message}", "WARN", "EDITOR")
                val fallback = DashboardLayoutConfig()
                saveToDiskLocked(fallback)
                fallback
            }
        }
    }

    private fun saveToDiskLocked(config: DashboardLayoutConfig) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(config.toJson().toString(2) + "\n", Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(config.toJson().toString(2) + "\n", Charsets.UTF_8)
            tmp.delete()
        }
    }
}
