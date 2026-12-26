package de.mikebrot.nesthubos

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

class DebugLogStore(private val logFile: File) {

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    private val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    init {
        logFile.parentFile?.mkdirs()
        if (!logFile.exists()) {
            logFile.createNewFile()
        }
    }

    fun addListener(listener: (String) -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: (String) -> Unit) {
        listeners.remove(listener)
    }

    fun log(message: String, level: String = "INFO", source: String = "APP"): String {
        val ts = synchronized(lock) { dateFormat.format(Date()) }
        val clean = message.trimEnd('\r', '\n')
        val formatted = "[$ts] [${level.uppercase(Locale.US).padEnd(5)}] [$source] $clean"
        synchronized(lock) {
            logFile.appendText(formatted + "\n", Charsets.UTF_8)
        }
        for (listener in listeners) {
            try {
                listener(formatted)
            } catch (_: Exception) {
                // Keep file logging resilient against UI callback errors.
            }
        }
        return formatted
    }

    fun readRecent(maxLines: Int = 500): List<String> {
        synchronized(lock) {
            if (!logFile.exists()) return emptyList()
            val lines = logFile.readLines(Charsets.UTF_8)
            return if (lines.size > maxLines) lines.takeLast(maxLines) else lines
        }
    }

    fun clear() {
        synchronized(lock) {
            logFile.writeText("", Charsets.UTF_8)
        }
    }

    fun file(): File = logFile
}
