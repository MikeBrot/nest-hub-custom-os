package de.mikebrot.nesthubos

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class AutomationSchedule(
    val id: String,
    val name: String,
    val timeHHmm: String, // "HH:mm" (24h, e.g. "07:30", "22:00")
    val daysOfWeek: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7), // 1=Mo .. 7=So
    val actionType: String, // switch_preset | switch_launcher | run_script | iot_action | media_play | media_stop | ai_prompt | create_snapshot
    val actionTarget: String = "",
    val enabled: Boolean = true,
    val lastRunAt: String = "",
    val lastResult: String = "Noch nicht ausgeführt",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("timeHHmm", timeHHmm)
        .put("daysOfWeek", daysOfWeek.sorted().joinToString(","))
        .put("actionType", actionType)
        .put("actionTarget", actionTarget)
        .put("enabled", enabled)
        .put("lastRunAt", lastRunAt)
        .put("lastResult", lastResult)

    fun daysLabel(): String {
        if (daysOfWeek.size == 7) return "Täglich"
        if (daysOfWeek == setOf(1, 2, 3, 4, 5)) return "Mo–Fr"
        if (daysOfWeek == setOf(6, 7)) return "Sa–So"
        val names = mapOf(1 to "Mo", 2 to "Di", 3 to "Mi", 4 to "Do", 5 to "Fr", 6 to "Sa", 7 to "So")
        return daysOfWeek.sorted().mapNotNull { names[it] }.joinToString(",")
    }

    companion object {
        val VALID_ACTIONS = listOf(
            "switch_preset",
            "switch_launcher",
            "run_script",
            "iot_action",
            "media_play",
            "media_stop",
            "ai_prompt",
            "create_snapshot",
        )

        fun normalizeTime(raw: String): String {
            val parts = raw.trim().split(":")
            val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 7
            val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            return String.format(Locale.US, "%02d:%02d", h, m)
        }

        fun parseDays(raw: String): Set<Int> {
            val parsed = raw.split(",", " ")
                .mapNotNull { it.trim().toIntOrNull() }
                .filter { it in 1..7 }
                .toSet()
            return if (parsed.isEmpty()) setOf(1, 2, 3, 4, 5, 6, 7) else parsed
        }

        fun fromJson(obj: JSONObject): AutomationSchedule = AutomationSchedule(
            id = obj.optString("id").ifBlank { "sched-${UUID.randomUUID().toString().take(8)}" },
            name = obj.optString("name", "Zeitplan"),
            timeHHmm = normalizeTime(obj.optString("timeHHmm", "07:30")),
            daysOfWeek = parseDays(obj.optString("daysOfWeek", "1,2,3,4,5,6,7")),
            actionType = obj.optString("actionType", "switch_preset").takeIf { it in VALID_ACTIONS } ?: "switch_preset",
            actionTarget = obj.optString("actionTarget", ""),
            enabled = obj.optBoolean("enabled", true),
            lastRunAt = obj.optString("lastRunAt", ""),
            lastResult = obj.optString("lastResult", "Bereit"),
        )
    }
}

/**
 * Persistent Automation Scheduler (`schedules.json`) executing time-based routines
 * (Preset switches, Dual-Launcher mode switches, Scripts/Macros, Tuya/eWeLink IoT actions,
 * Webradio/Media playback, Local AI briefings, and automatic WLAN OS-Snapshots).
 */
class ScheduleManager(
    private val schedulesFile: File,
    private val logger: DebugLogStore,
    private val actionExecutor: (AutomationSchedule) -> String,
) {
    private val lock = Any()
    private val listeners = mutableListOf<(List<AutomationSchedule>) -> Unit>()
    private val tsFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.GERMANY)
    private val running = AtomicBoolean(false)
    private val lastTriggeredMinuteById = java.util.concurrent.ConcurrentHashMap<String, String>()

    @Volatile private var schedules: List<AutomationSchedule> = loadFromDisk()
    @Volatile private var scheduler: ScheduledExecutorService? = null

    fun listSchedules(): List<AutomationSchedule> = schedules

    fun getSchedule(id: String): AutomationSchedule? = schedules.firstOrNull { it.id == id }

    fun addListener(listener: (List<AutomationSchedule>) -> Unit) {
        synchronized(lock) {
            if (!listeners.contains(listener)) listeners.add(listener)
        }
    }

    fun removeListener(listener: (List<AutomationSchedule>) -> Unit) {
        synchronized(lock) {
            listeners.remove(listener)
        }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "nesthub-scheduler").apply { isDaemon = true }
        }
        scheduler = exec
        exec.scheduleAtFixedRate({ runCatching { evaluateNow() } }, 10, 20, TimeUnit.SECONDS)
        logger.log("Zeitplan-Scheduler gestartet (${schedules.count { it.enabled }} aktive Zeitpläne).", "INFO", "SCHEDULER")
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        scheduler?.shutdownNow()
        scheduler = null
        logger.log("Zeitplan-Scheduler gestoppt.", "INFO", "SCHEDULER")
    }

    fun saveSchedule(item: AutomationSchedule): AutomationSchedule {
        val clean = item.copy(
            id = item.id.ifBlank { "sched-${UUID.randomUUID().toString().take(8)}" },
            name = item.name.trim().ifEmpty { "Zeitplan ${item.timeHHmm}" },
            timeHHmm = AutomationSchedule.normalizeTime(item.timeHHmm),
        )
        val nextList: List<AutomationSchedule>
        val notify: List<(List<AutomationSchedule>) -> Unit>
        synchronized(lock) {
            val exists = schedules.any { it.id == clean.id }
            nextList = if (exists) {
                schedules.map { if (it.id == clean.id) clean else it }
            } else {
                schedules + clean
            }
            persistLocked(nextList)
            schedules = nextList
            notify = listeners.toList()
        }
        logger.log("Zeitplan gespeichert: '${clean.name}' (${clean.timeHHmm}, ${clean.daysLabel()} -> ${clean.actionType}).", "INFO", "SCHEDULER")
        notify.forEach { runCatching { it(nextList) } }
        return clean
    }

    fun toggleSchedule(id: String, enabled: Boolean): AutomationSchedule? {
        val cur = getSchedule(id) ?: return null
        return saveSchedule(cur.copy(enabled = enabled))
    }

    fun deleteSchedule(id: String): Boolean {
        val nextList: List<AutomationSchedule>
        val removed: Boolean
        val notify: List<(List<AutomationSchedule>) -> Unit>
        synchronized(lock) {
            nextList = schedules.filterNot { it.id == id }
            removed = nextList.size < schedules.size
            if (removed) {
                persistLocked(nextList)
                schedules = nextList
            }
            notify = listeners.toList()
        }
        if (removed) {
            logger.log("Zeitplan gelöscht (id=$id).", "INFO", "SCHEDULER")
            notify.forEach { runCatching { it(nextList) } }
        }
        return removed
    }

    fun executeNow(id: String): AutomationSchedule {
        val item = getSchedule(id) ?: throw IllegalArgumentException("Zeitplan nicht gefunden: $id")
        return runScheduleInternal(item, triggerSource = "Manuell")
    }

    /**
     * Evaluates all enabled schedules against the given calendar instant (default: now).
     * Guarantees at-most-once execution per schedule per calendar minute.
     */
    fun evaluateNow(cal: Calendar = Calendar.getInstance()): List<AutomationSchedule> {
        val hhmm = String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE))
        val isoDay = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            else -> 7
        }
        val minuteKey = "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.DAY_OF_YEAR)}-$hhmm"
        val executed = mutableListOf<AutomationSchedule>()

        for (item in schedules) {
            if (!item.enabled) continue
            if (item.timeHHmm != hhmm || isoDay !in item.daysOfWeek) continue
            val prevKey = lastTriggeredMinuteById.put(item.id, minuteKey)
            if (prevKey == minuteKey) continue
            executed.add(runScheduleInternal(item, triggerSource = "Zeitplan $hhmm"))
        }
        return executed
    }

    private fun runScheduleInternal(item: AutomationSchedule, triggerSource: String): AutomationSchedule {
        logger.log("Führe Zeitplan '${item.name}' aus ($triggerSource -> ${item.actionType} ${item.actionTarget})...", "CMD", "SCHEDULER")
        val resultText = try {
            actionExecutor(item)
        } catch (e: Exception) {
            val msg = "Fehler: ${e.message}"
            logger.log("Zeitplan '${item.name}' fehlgeschlagen: ${e.message}", "ERROR", "SCHEDULER")
            msg
        }
        val now = synchronized(lock) { tsFmt.format(Date()) }
        val updated = item.copy(lastRunAt = now, lastResult = resultText)
        return saveSchedule(updated)
    }

    fun toJsonArray(): JSONArray {
        val arr = JSONArray()
        schedules.forEach { arr.put(it.toJson()) }
        return arr
    }

    fun reloadFromDisk(): List<AutomationSchedule> {
        val reloaded = loadFromDisk()
        val notify: List<(List<AutomationSchedule>) -> Unit>
        synchronized(lock) {
            schedules = reloaded
            lastTriggeredMinuteById.clear()
            notify = listeners.toList()
        }
        logger.log("Zeitpläne neu von Disk geladen (${reloaded.size} Einträge).", "INFO", "SCHEDULER")
        notify.forEach { runCatching { it(reloaded) } }
        return reloaded
    }

    private fun loadFromDisk(): List<AutomationSchedule> {
        synchronized(lock) {
            if (!schedulesFile.exists()) {
                val defaults = defaultSchedules()
                persistLocked(defaults)
                return defaults
            }
            return try {
                val arr = JSONArray(schedulesFile.readText(Charsets.UTF_8))
                val list = mutableListOf<AutomationSchedule>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    list.add(AutomationSchedule.fromJson(obj))
                }
                list
            } catch (_: Exception) {
                defaultSchedules()
            }
        }
    }

    private fun persistLocked(list: List<AutomationSchedule>) {
        schedulesFile.parentFile?.mkdirs()
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        schedulesFile.writeText(arr.toString(2) + "\n", Charsets.UTF_8)
    }

    companion object {
        fun defaultSchedules(): List<AutomationSchedule> = listOf(
            AutomationSchedule(
                id = "sched-morning-hub",
                name = "Morgen-Dashboard & Radio",
                timeHHmm = "07:00",
                daysOfWeek = setOf(1, 2, 3, 4, 5),
                actionType = "switch_preset",
                actionTarget = "preset-media-cinema",
                enabled = false,
            ),
            AutomationSchedule(
                id = "sched-night-original",
                name = "Nachtmodus (Nest Hub Original)",
                timeHHmm = "23:00",
                daysOfWeek = setOf(1, 2, 3, 4, 5, 6, 7),
                actionType = "switch_launcher",
                actionTarget = DualLauncherState.MODE_ORIGINAL,
                enabled = false,
            ),
            AutomationSchedule(
                id = "sched-weekly-backup",
                name = "Wöchentliches OS-Snapshot-Backup",
                timeHHmm = "03:00",
                daysOfWeek = setOf(7),
                actionType = "create_snapshot",
                actionTarget = "",
                enabled = false,
            ),
        )
    }
}
