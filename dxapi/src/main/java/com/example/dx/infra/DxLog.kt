package com.example.dx.infra

import android.util.Log
import com.example.dx.api.BuildConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DxLog {
    const val TAG = "DX"

    fun interface ExternalLogSink {
        fun log(priority: Int, tag: String, message: String, throwable: Throwable?)
    }

    enum class Level(val priority: Int, val shortLabel: String) {
        DEBUG(Log.DEBUG, "D"),
        INFO(Log.INFO, "I"),
        WARN(Log.WARN, "W"),
        ERROR(Log.ERROR, "E");

        companion object {
            fun fromConfig(value: String?): Level = when (value?.lowercase(Locale.ROOT)) {
                "debug" -> DEBUG
                "warn", "warning" -> WARN
                "error" -> ERROR
                else -> INFO
            }
        }
    }

    data class Entry(
        val timestampMs: Long,
        val level: Level,
        val category: String,
        val message: String,
        val throwable: String? = null
    ) {
        fun formatLine(): String {
            val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(Date(timestampMs))
            val base = "$ts [${level.shortLabel}][$category] $message"
            return if (throwable.isNullOrBlank()) base else "$base\n$throwable"
        }
    }

    private val lock = Any()
    private val buffer = ArrayDeque<Entry>(512)

    @Volatile
    private var maxEntries: Int = 500

    @Volatile
    private var minLevel: Level = Level.INFO

    @Volatile
    private var externalSink: ExternalLogSink? = null

    fun attachSink(sink: ExternalLogSink) {
        externalSink = sink
    }

    fun configure(level: Level = minLevel, keepLogs: Int = maxEntries) {
        synchronized(lock) {
            minLevel = level
            maxEntries = keepLogs.coerceIn(50, 5000)
            while (buffer.size > maxEntries) {
                buffer.removeFirst()
            }
        }
    }

    fun d(category: String, message: String) = log(Level.DEBUG, category, message, null)
    fun i(category: String, message: String) = log(Level.INFO, category, message, null)
    fun w(category: String, message: String, t: Throwable? = null) = log(Level.WARN, category, message, t)
    fun e(category: String, message: String, t: Throwable? = null) = log(Level.ERROR, category, message, t)

    fun s(category: String, message: String) {
        if (!BuildConfig.DX_SENSITIVE_LOG) return
        log(Level.DEBUG, category, message, null)
    }

    fun log(level: Level, category: String, message: String, throwable: Throwable? = null) {
        val stack = throwable?.stackTraceToString()
        val entry = Entry(
            timestampMs = System.currentTimeMillis(),
            level = level,
            category = category,
            message = message,
            throwable = stack
        )

        synchronized(lock) {
            if (level.priority >= minLevel.priority || level == Level.WARN || level == Level.ERROR) {
                if (buffer.size >= maxEntries) {
                    buffer.removeFirst()
                }
                buffer.addLast(entry)
            }
        }

        val fullMsg = "[$category] $message"
        val sink = externalSink
        if (sink != null) {
            try {
                sink.log(level.priority, TAG, fullMsg, throwable)
            } catch (_: Throwable) {

            }
        }

        try {
            when (level) {
                Level.DEBUG -> Log.d(TAG, fullMsg, throwable)
                Level.INFO -> Log.i(TAG, fullMsg, throwable)
                Level.WARN -> Log.w(TAG, fullMsg, throwable)
                Level.ERROR -> Log.e(TAG, fullMsg, throwable)
            }
        } catch (_: Throwable) {

        }
    }

    fun snapshot(minFilter: Level = Level.DEBUG): List<Entry> = synchronized(lock) {
        buffer.filter { it.level.priority >= minFilter.priority }
    }

    fun exportText(minFilter: Level = Level.DEBUG): String =
        snapshot(minFilter).joinToString("\n") { it.formatLine() }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
        }
    }
}
