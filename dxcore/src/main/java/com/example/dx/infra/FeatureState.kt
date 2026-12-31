package com.example.dx.infra

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.Properties

class FeatureState(val stateDir: File) {

    data class Snapshot(
        val featureKey: String,
        val pending: Boolean,
        val pendingAt: Long,
        val installed: Boolean,
        val installedAt: Long,
        val enabled: Boolean?,
        val failure: String?,
        val failureAt: Long,
        val filePath: String
    )

    data class RecoveryEvent(
        val featureKey: String,
        val reason: String,
        val recoveredAt: Long,
        val previousPendingAt: Long
    )

    companion object {
        const val CIRCUIT_BREAKER_MSG = "上次启动时该功能导致异常，已自动关闭"
        const val DEFAULT_PENDING_STRIKES_TO_TRIP = 2
        private const val PENDING_STRIKE_WINDOW_MS = 10L * 60L * 1000L
        private const val TAG = "FeatureState"

        fun resolveBaseDir(context: Context): File {

            val mediaDir = try {
                @Suppress("DEPRECATION")
                context.externalMediaDirs?.firstOrNull()?.let { File(it, "dx") }
            } catch (_: Throwable) {
                null
            }
            if (mediaDir != null && ensureWritableDir(mediaDir)) {
                return mediaDir
            }
            val external = try {
                val root = Environment.getExternalStorageDirectory()
                File(root, "Android/media/${context.packageName}/dx")
            } catch (_: Throwable) {
                null
            }
            if (external != null && ensureWritableDir(external)) {
                return external
            }
            val internal = File(context.filesDir, "dx")
            ensureWritableDir(internal)
            DxLog.w(TAG, "External media dir unavailable, fallback to internal: ${internal.absolutePath}")
            return internal
        }

        fun fromContext(context: Context): FeatureState {
            val dir = File(resolveBaseDir(context), "state")
            ensureWritableDir(dir)
            return FeatureState(dir)
        }

        private fun ensureWritableDir(dir: File): Boolean {
            return try {
                if (!dir.exists() && !dir.mkdirs()) return false
                val probe = File(dir, ".dx_probe")
                probe.writeText("ok")
                probe.delete()
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    private val lock = Any()
    private val recoveredList = mutableListOf<RecoveryEvent>()

    fun stateFile(featureKey: String): File = File(stateDir, "$featureKey.conf")

    fun readState(featureKey: String): Snapshot {
        synchronized(lock) {
            val file = stateFile(featureKey)
            val props = loadProperties(file)
            return Snapshot(
                featureKey = featureKey,
                pending = props.getProperty("pending", "false").toBoolean(),
                pendingAt = props.getProperty("at", "0").toLongOrNull() ?: 0L,
                installed = props.getProperty("installed", "false").toBoolean(),
                installedAt = props.getProperty("ts", "0").toLongOrNull() ?: 0L,
                enabled = props.getProperty("enabled")?.toBooleanStrictOrNull(),
                failure = props.getProperty("failure")?.takeIf { it.isNotBlank() },
                failureAt = props.getProperty("failure_at", "0").toLongOrNull() ?: 0L,
                filePath = file.absolutePath
            )
        }
    }

    fun recoverPendingFeatures(
        featureKeys: List<String>,
        config: DxConfig,
        nowMs: Long = System.currentTimeMillis(),
        requiredStrikes: Int = DEFAULT_PENDING_STRIKES_TO_TRIP
    ): List<RecoveryEvent> {
        val threshold = requiredStrikes.coerceAtLeast(1)
        synchronized(lock) {
            recoveredList.clear()
            for (key in featureKeys) {
                val file = stateFile(key)
                if (!file.exists()) continue
                val props = loadProperties(file)
                val wasPending = props.getProperty("pending", "false").toBoolean()
                if (wasPending) {
                    val pendingAt = props.getProperty("at", "0").toLongOrNull() ?: 0L
                    val prevStrikes = props.getProperty("pending_strikes", "0").toIntOrNull() ?: 0
                    val prevStrikeAt = props.getProperty("pending_strike_at", "0").toLongOrNull() ?: 0L
                    val strikes = if (prevStrikeAt > 0L && (nowMs - prevStrikeAt) in 0L..PENDING_STRIKE_WINDOW_MS) {
                        prevStrikes + 1
                    } else {
                        1
                    }
                    props.setProperty("pending", "false")
                    if (strikes < threshold) {
                        props.setProperty("pending_strikes", strikes.toString())
                        props.setProperty("pending_strike_at", nowMs.toString())
                        saveProperties(file, props)
                        DxLog.w(
                            TAG,
                            "Tolerated isolated startup interruption for [$key] " +
                                "(strike=$strikes/$threshold, pendingAt=$pendingAt); retrying cleanly"
                        )
                    } else {
                        props.setProperty("installed", "false")
                        props.setProperty("enabled", "false")
                        props.setProperty("failure", CIRCUIT_BREAKER_MSG)
                        props.setProperty("failure_at", nowMs.toString())
                        props.remove("pending_strikes")
                        props.remove("pending_strike_at")
                        saveProperties(file, props)

                        config.setFeatureEnabled(key, false)
                        val ev = RecoveryEvent(
                            featureKey = key,
                            reason = CIRCUIT_BREAKER_MSG,
                            recoveredAt = nowMs,
                            previousPendingAt = pendingAt
                        )
                        recoveredList.add(ev)
                        DxLog.e(
                            TAG,
                            "Circuit breaker tripped for [$key] after $strikes consecutive failures: " +
                                "$CIRCUIT_BREAKER_MSG (pendingAt=$pendingAt)"
                        )
                    }
                }
            }
            return recoveredList.toList()
        }
    }

    fun recentRecoveries(): List<RecoveryEvent> = synchronized(lock) { recoveredList.toList() }

    fun beginApply(featureKey: String, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val file = stateFile(featureKey)
            val props = loadProperties(file)
            props.setProperty("pending", "true")
            props.setProperty("at", nowMs.toString())
            props.setProperty("enabled", "true")
            saveProperties(file, props)
        }
    }

    fun commitApply(
        featureKey: String,
        installed: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val file = stateFile(featureKey)
            val props = loadProperties(file)
            props.setProperty("pending", "false")
            props.setProperty("installed", installed.toString())
            props.setProperty("ts", nowMs.toString())
            if (installed) {
                props.setProperty("enabled", "true")
                props.remove("failure")
                props.remove("failure_at")
                props.remove("pending_strikes")
                props.remove("pending_strike_at")
            }
            saveProperties(file, props)
        }
    }

    fun markExplicitlyDisabled(
        featureKey: String,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val file = stateFile(featureKey)
            val props = loadProperties(file)
            props.setProperty("pending", "false")
            props.setProperty("installed", "false")
            props.setProperty("enabled", "false")
            props.setProperty("ts", nowMs.toString())
            saveProperties(file, props)
        }
    }

    fun recordFailure(
        featureKey: String,
        reason: String,
        config: DxConfig? = null,
        disableFeature: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ) {
        synchronized(lock) {
            val file = stateFile(featureKey)
            val props = loadProperties(file)
            props.setProperty("pending", "false")
            props.setProperty("installed", "false")
            if (disableFeature) {
                props.setProperty("enabled", "false")
                config?.setFeatureEnabled(featureKey, false)
            }
            props.setProperty("failure", reason)
            props.setProperty("failure_at", nowMs.toString())
            saveProperties(file, props)
            DxLog.e(TAG, "Feature [$featureKey] failure recorded: $reason")
        }
    }

    fun clearFailure(featureKey: String) {
        synchronized(lock) {
            val file = stateFile(featureKey)
            if (!file.exists()) return
            val props = loadProperties(file)
            props.remove("failure")
            props.remove("failure_at")
            props.remove("pending_strikes")
            props.remove("pending_strike_at")
            props.setProperty("pending", "false")
            saveProperties(file, props)
            recoveredList.removeAll { it.featureKey == featureKey }
        }
    }

    fun allFailures(featureKeys: List<String>): Map<String, Snapshot> {
        val out = LinkedHashMap<String, Snapshot>()
        for (key in featureKeys) {
            val snap = readState(key)
            if (!snap.failure.isNullOrBlank()) {
                out[key] = snap
            }
        }
        return out
    }

    private fun loadProperties(file: File): Properties {
        val props = Properties()
        if (file.exists()) {
            try {
                FileInputStream(file).use { props.load(it) }
            } catch (t: Throwable) {
                DxLog.w(TAG, "Failed reading state file ${file.name}: ${t.message}", t)
            }
        }
        return props
    }

    private fun saveProperties(file: File, props: Properties) {
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(file).use { fos ->
                props.store(fos, "DX FeatureState two-phase commit")
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: Throwable) {

                }
            }
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed writing state file ${file.absolutePath}: ${t.message}", t)
        }
    }
}
