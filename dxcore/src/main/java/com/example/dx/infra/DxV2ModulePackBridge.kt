package com.example.dx.infra

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean

object DxV2ModulePackBridge {
    private const val TAG = "DxV2Bridge"
    private const val HUB_AUTHORITY = "${com.example.dx.infra.DxConstants.MODULE_PACKAGE}.hub_bridge"
    private const val METHOD_V2_STATUS = "v2_status"
    private const val METHOD_V2_REPORT_TRIP = "v2_report_trip"
    private const val PATH_V2_ACTIVE_ZIP = "v2_active.zip"

    private const val FILE_META = "v2_meta.json"
    private const val FILE_ACTIVE_ZIP = "active_v2.zip"
    private const val FILE_BOOT_GUARD = "v2_boot_guard.json"
    private const val FILE_TRIPPED = "v2_tripped.json"
    private const val FILE_RUNTIME_DIAG = "v2_runtime_diag.json"

    private const val BOOT_STRIKE_WINDOW_MS = 120_000L
    private const val BOOT_STRIKE_LIMIT = 2
    private const val STABILITY_TIMER_MS = 10_000L
    private const val RESUME_STABILITY_MS = 8_000L
    private const val MAX_V2_ZIP_BYTES = 40L * 1024L * 1024L
    private const val DEFAULT_TRIP_REASON = "连续两次启动未稳定，已自动熔断并回退默认 DL-UI"

    internal data class ResolvedV2Descriptor(
        val enabled: Boolean,
        val packId: String,
        val packName: String,
        val packVersion: String,
        val takeoverMode: String,
        val sha256: String,
        val clearTripSeq: Long,
        val sourceLabel: String,
        val zipFile: File
    )

    data class ColdBootOutcome(
        val active: Boolean,
        val tripped: Boolean = false,
        val packId: String = "",
        val packName: String = "",
        val packVersion: String = "",
        val takeoverMode: String = DxHostBaseSdk.TAKEOVER_NONE,
        val summary: String = ""
    )

    private val stabilityCleared = AtomicBoolean(false)

    fun mountIfActiveAtColdBoot(
        appContext: Context,
        config: DxConfig,
        baseDir: File,
        frameworkLabel: String
    ): ColdBootOutcome {
        val v2Dir = File(baseDir, "v2")
        return try {
            if (!v2Dir.exists()) v2Dir.mkdirs()
            val isZygisk = frameworkLabel.equals("Zygisk", ignoreCase = true) ||
                frameworkLabel.contains("Zygisk", ignoreCase = true)

            val descriptor = resolveActiveV2Descriptor(appContext, v2Dir, isZygisk)
            if (descriptor == null || !descriptor.enabled || !descriptor.zipFile.isFile) {

                if (DxHostBaseSdk.isV2ModulePackActive()) {
                    DxThemePackEngine.clearExternalV2Mount(appContext, config)
                }
                val summary = if (descriptor != null && !descriptor.enabled) {
                    "V2 主题包「${descriptor.packName}」已停用，使用默认 DL-UI"
                } else {
                    "未挂载 V2 主题包，使用默认 DL-UI"
                }
                writeRuntimeDiag(
                    v2Dir = v2Dir,
                    active = false,
                    packId = descriptor?.packId.orEmpty(),
                    packName = descriptor?.packName.orEmpty(),
                    packVersion = descriptor?.packVersion.orEmpty(),
                    takeoverMode = DxHostBaseSdk.TAKEOVER_NONE,
                    tripped = false,
                    summary = summary
                )
                return ColdBootOutcome(active = false, summary = summary)
            }

            val tripFile = File(v2Dir, FILE_TRIPPED)
            val guardFile = File(v2Dir, FILE_BOOT_GUARD)
            if (tripFile.isFile) {
                val tripObj = readJsonOrNull(tripFile)
                val isTripped = tripObj?.optBoolean("tripped", false) == true
                val tripTs = tripObj?.optLong("ts", 0L) ?: 0L
                val tripSha = tripObj?.optString("sha256", "").orEmpty()
                val clearedByUser = (descriptor.clearTripSeq > 0L && descriptor.clearTripSeq >= tripTs) ||
                    (tripSha.isNotEmpty() && descriptor.sha256.isNotEmpty() && tripSha != descriptor.sha256)
                if (isTripped && !clearedByUser) {
                    val reason = tripObj?.optString("reason", DEFAULT_TRIP_REASON)
                        ?.ifBlank { DEFAULT_TRIP_REASON } ?: DEFAULT_TRIP_REASON
                    DxLog.w(TAG, "V2 pack [${descriptor.packId}] remains tripped; skipping mount ($reason)")
                    DxThemePackEngine.clearExternalV2Mount(appContext, config)
                    writeRuntimeDiag(
                        v2Dir = v2Dir,
                        active = false,
                        packId = descriptor.packId,
                        packName = descriptor.packName,
                        packVersion = descriptor.packVersion,
                        takeoverMode = DxHostBaseSdk.TAKEOVER_NONE,
                        tripped = true,
                        summary = "已熔断回退默认 DL-UI：$reason"
                    )
                    return ColdBootOutcome(
                        active = false,
                        tripped = true,
                        packId = descriptor.packId,
                        packName = descriptor.packName,
                        packVersion = descriptor.packVersion,
                        summary = reason
                    )
                } else if (clearedByUser) {
                    runCatching { tripFile.delete() }
                    runCatching { guardFile.delete() }
                }
            }

            val now = System.currentTimeMillis()
            val strikes = evaluateNextBootStrike(guardFile, descriptor.packId, descriptor.sha256, now)
            if (strikes >= BOOT_STRIKE_LIMIT) {
                DxLog.e(
                    TAG,
                    "V2 Boot-Loop Guard TRIPPED (strikes=$strikes) for pack=${descriptor.packId}; rolling back to default DL-UI!"
                )
                writeTrippedFile(
                    tripFile = tripFile,
                    packId = descriptor.packId,
                    packName = descriptor.packName,
                    sha256 = descriptor.sha256,
                    reason = DEFAULT_TRIP_REASON,
                    ts = now
                )
                writeBootGuard(guardFile, booting = false, strikes = strikes, packId = descriptor.packId, sha256 = descriptor.sha256, ts = now)
                if (!isZygisk) {
                    reportTripToProvider(appContext, descriptor.packId, descriptor.packName, DEFAULT_TRIP_REASON, now)
                }
                DxThemePackEngine.clearExternalV2Mount(appContext, config)
                writeRuntimeDiag(
                    v2Dir = v2Dir,
                    active = false,
                    packId = descriptor.packId,
                    packName = descriptor.packName,
                    packVersion = descriptor.packVersion,
                    takeoverMode = DxHostBaseSdk.TAKEOVER_NONE,
                    tripped = true,
                    summary = "已触发崩溃熔断并回退默认 DL-UI：$DEFAULT_TRIP_REASON"
                )
                postSafeToast(appContext, "DX V2 熔断保护：$DEFAULT_TRIP_REASON", delayMs = 1500L)
                return ColdBootOutcome(
                    active = false,
                    tripped = true,
                    packId = descriptor.packId,
                    packName = descriptor.packName,
                    packVersion = descriptor.packVersion,
                    summary = DEFAULT_TRIP_REASON
                )
            }

            writeBootGuard(guardFile, booting = true, strikes = strikes, packId = descriptor.packId, sha256 = descriptor.sha256, ts = now)

            val mountRes = DxThemePackEngine.mountExternalV2Zip(
                context = appContext,
                config = config,
                zipFile = descriptor.zipFile,
                sourceLabel = descriptor.sourceLabel
            )
            if (!mountRes.ok) {
                DxLog.w(TAG, "V2 mount failed (${mountRes.message}); clearing booting flag and falling back to DL-UI")
                writeBootGuard(guardFile, booting = false, strikes = 0, packId = descriptor.packId, sha256 = descriptor.sha256, ts = now)
                writeRuntimeDiag(
                    v2Dir = v2Dir,
                    active = false,
                    packId = descriptor.packId,
                    packName = descriptor.packName,
                    packVersion = descriptor.packVersion,
                    takeoverMode = DxHostBaseSdk.TAKEOVER_NONE,
                    tripped = false,
                    summary = "V2 挂载失败（已回退默认 DL-UI）：${mountRes.message}"
                )
                return ColdBootOutcome(active = false, summary = mountRes.message)
            }

            val activePackId = mountRes.packId.ifBlank { descriptor.packId }
            val activePackName = mountRes.packName.ifBlank { descriptor.packName }
            val activePackVer = mountRes.packVersion.ifBlank { descriptor.packVersion }
            val activeTakeover = mountRes.takeoverMode.ifBlank { descriptor.takeoverMode }

            armBootStabilityClear(guardFile, activePackId, descriptor.sha256)

            val diagSummary = "已接管「$activePackName」v$activePackVer [$activeTakeover]（来源：${descriptor.sourceLabel}）"
            writeRuntimeDiag(
                v2Dir = v2Dir,
                active = true,
                packId = activePackId,
                packName = activePackName,
                packVersion = activePackVer,
                takeoverMode = activeTakeover,
                tripped = false,
                summary = diagSummary
            )
            DxLog.i(TAG, "Cold-boot V2 mount succeeded: $diagSummary")
            ColdBootOutcome(
                active = true,
                tripped = false,
                packId = activePackId,
                packName = activePackName,
                packVersion = activePackVer,
                takeoverMode = activeTakeover,
                summary = diagSummary
            )
        } catch (t: Throwable) {
            DxLog.e(TAG, "Cold-boot V2 loader failed safely: ${t.message}", t)
            writeRuntimeDiag(
                v2Dir = v2Dir,
                active = false,
                packId = "",
                packName = "",
                packVersion = "",
                takeoverMode = DxHostBaseSdk.TAKEOVER_NONE,
                tripped = false,
                summary = "V2 冷启动异常（已安全回退）：${t.message ?: t.javaClass.simpleName}"
            )
            ColdBootOutcome(active = false, summary = t.message ?: "V2 cold-boot error")
        }
    }

    internal fun evaluateNextBootStrike(
        guardFile: File,
        packId: String,
        sha256: String,
        nowMs: Long
    ): Int {
        val prev = readJsonOrNull(guardFile) ?: return 0
        val prevBooting = prev.optBoolean("booting", false)
        val prevStrikes = prev.optInt("strikes", 0).coerceAtLeast(0)
        val prevTs = prev.optLong("ts", 0L)
        val prevPackId = prev.optString("packId", "")
        val prevSha = prev.optString("sha256", "")

        val samePack = (sha256.isNotEmpty() && prevSha.isNotEmpty() && sha256 == prevSha) ||
            (sha256.isEmpty() && packId.isNotEmpty() && packId == prevPackId)
        if (!samePack) return 0

        val withinWindow = (nowMs - prevTs) in 0L..BOOT_STRIKE_WINDOW_MS
        return if (prevBooting && withinWindow) {
            prevStrikes + 1
        } else if (!prevBooting) {
            0
        } else {

            0
        }
    }

    private fun armBootStabilityClear(guardFile: File, packId: String, sha256: String) {
        stabilityCleared.set(false)
        val mainHandler = Handler(Looper.getMainLooper())
        val clearAction = Runnable {
            if (stabilityCleared.compareAndSet(false, true)) {
                writeBootGuard(
                    guardFile = guardFile,
                    booting = false,
                    strikes = 0,
                    packId = packId,
                    sha256 = sha256,
                    ts = System.currentTimeMillis()
                )
                DxLog.i(TAG, "V2 Boot-Loop Guard stabilized: cleared booting=false, strikes=0 (pack=$packId)")
            }
        }

        mainHandler.postDelayed(clearAction, STABILITY_TIMER_MS)

        val resumeArmed = AtomicBoolean(false)
        try {
            DxActivityLifecycleHub.registerOnResume(
                id = "core.v2_boot_guard",
                priority = DxActivityLifecycleHub.PRIORITY_CORE
            ) { _ ->
                if (!stabilityCleared.get() && resumeArmed.compareAndSet(false, true)) {
                    mainHandler.postDelayed(clearAction, RESUME_STABILITY_MS)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun resolveActiveV2Descriptor(
        appContext: Context,
        v2Dir: File,
        isZygisk: Boolean
    ): ResolvedV2Descriptor? {
        val stagedMetaFile = File(v2Dir, FILE_META)
        val stagedZipFile = File(v2Dir, FILE_ACTIVE_ZIP)
        val stagedMeta = readJsonOrNull(stagedMetaFile)

        if (!isZygisk) {
            val remote = queryProviderV2Status(appContext)
            if (remote != null) {
                if (!remote.installed) {

                    runCatching { stagedZipFile.delete() }
                    runCatching { stagedMetaFile.delete() }
                    return null
                }
                val stagedSha = stagedMeta?.optString("sha256", "").orEmpty()
                val needSync = !stagedZipFile.isFile ||
                    stagedZipFile.length() != remote.sizeBytes ||
                    (remote.sha256.isNotEmpty() && remote.sha256 != stagedSha)

                if (remote.enabled && needSync) {
                    val synced = streamProviderV2ZipToStaged(appContext, stagedZipFile, remote.sha256)
                    if (!synced) {
                        DxLog.w(TAG, "Failed streaming v2_active.zip from DxHubBridgeProvider; checking local fallback")
                    }
                }

                writeJsonAtomic(
                    stagedMetaFile,
                    JSONObject()
                        .put("enabled", remote.enabled)
                        .put("packId", remote.packId)
                        .put("packName", remote.packName)
                        .put("packVersion", remote.packVersion)
                        .put("takeoverMode", remote.takeoverMode)
                        .put("sha256", remote.sha256)
                        .put("sizeBytes", remote.sizeBytes)
                        .put("importedAt", remote.importedAt)
                        .put("clearTripSeq", remote.clearTripSeq)
                        .put("source", "lsposed_provider")
                )

                if (!remote.enabled) {
                    return ResolvedV2Descriptor(
                        enabled = false,
                        packId = remote.packId,
                        packName = remote.packName,
                        packVersion = remote.packVersion,
                        takeoverMode = remote.takeoverMode,
                        sha256 = remote.sha256,
                        clearTripSeq = remote.clearTripSeq,
                        sourceLabel = "lsposed_app",
                        zipFile = stagedZipFile
                    )
                }
                if (stagedZipFile.isFile) {
                    return ResolvedV2Descriptor(
                        enabled = true,
                        packId = remote.packId,
                        packName = remote.packName,
                        packVersion = remote.packVersion,
                        takeoverMode = remote.takeoverMode,
                        sha256 = remote.sha256,
                        clearTripSeq = remote.clearTripSeq,
                        sourceLabel = "lsposed_app",
                        zipFile = stagedZipFile
                    )
                }
            }
        }

        if (stagedMeta != null && stagedZipFile.isFile) {
            val enabled = stagedMeta.optBoolean("enabled", true)
            val packId = stagedMeta.optString("packId", stagedMeta.optString("id", "v2_pack")).trim()
            val packName = stagedMeta.optString("packName", stagedMeta.optString("name", packId)).trim()
            val packVer = stagedMeta.optString("packVersion", stagedMeta.optString("version", "1.0.0")).trim()
            val takeover = stagedMeta.optString("takeoverMode", DxHostBaseSdk.TAKEOVER_SKIN).trim()
            val sha = stagedMeta.optString("sha256", "").trim().ifBlank { computeFileSha256(stagedZipFile) }
            val clearTripSeq = stagedMeta.optLong("clearTripSeq", 0L)
            val srcLabel = stagedMeta.optString("source", if (isZygisk) "ksu_webui" else "lsposed_mirror")
            return ResolvedV2Descriptor(
                enabled = enabled,
                packId = packId,
                packName = packName.ifBlank { packId },
                packVersion = packVer.ifBlank { "1.0.0" },
                takeoverMode = takeover.ifBlank { DxHostBaseSdk.TAKEOVER_SKIN },
                sha256 = sha,
                clearTripSeq = clearTripSeq,
                sourceLabel = srcLabel,
                zipFile = stagedZipFile
            )
        }

        return null
    }

    private data class ProviderV2Status(
        val installed: Boolean,
        val enabled: Boolean,
        val packId: String,
        val packName: String,
        val packVersion: String,
        val takeoverMode: String,
        val sha256: String,
        val sizeBytes: Long,
        val importedAt: Long,
        val clearTripSeq: Long
    )

    private fun queryProviderV2Status(appContext: Context): ProviderV2Status? {
        return try {
            val uri = Uri.parse("content://$HUB_AUTHORITY")
            val res = appContext.contentResolver.call(uri, METHOD_V2_STATUS, null, null) ?: return null
            if (res.isEmpty) return null
            ProviderV2Status(
                installed = res.getBoolean("installed", false),
                enabled = res.getBoolean("enabled", false),
                packId = res.getString("packId").orEmpty(),
                packName = res.getString("packName").orEmpty(),
                packVersion = res.getString("packVersion").orEmpty().ifBlank { "1.0.0" },
                takeoverMode = res.getString("takeoverMode").orEmpty().ifBlank { DxHostBaseSdk.TAKEOVER_SKIN },
                sha256 = res.getString("sha256").orEmpty(),
                sizeBytes = res.getLong("sizeBytes", 0L),
                importedAt = res.getLong("importedAt", 0L),
                clearTripSeq = res.getLong("clearTripSeq", 0L)
            )
        } catch (t: Throwable) {
            DxLog.d(TAG, "queryProviderV2Status skipped: ${t.message}")
            null
        }
    }

    private fun streamProviderV2ZipToStaged(
        appContext: Context,
        destFile: File,
        expectedSha256: String
    ): Boolean {
        val uri = Uri.parse("content://$HUB_AUTHORITY/$PATH_V2_ACTIVE_ZIP")
        val tmpFile = File(destFile.parentFile, ".active_v2_${System.nanoTime()}.tmp")
        return try {
            destFile.parentFile?.mkdirs()
            val pfd = appContext.contentResolver.openFileDescriptor(uri, "r") ?: return false
            val md = MessageDigest.getInstance("SHA-256")
            var total = 0L
            pfd.use { fd ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { ins ->
                    FileOutputStream(tmpFile).use { fos ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > MAX_V2_ZIP_BYTES) {
                                throw IllegalStateException("Provider V2 ZIP exceeded 40MB cap")
                            }
                            md.update(buf, 0, n)
                            fos.write(buf, 0, n)
                        }
                        fos.flush()
                    }
                }
            }
            if (total < 22L) {
                tmpFile.delete()
                return false
            }
            val actualSha = md.digest().joinToString("") { "%02x".format(it) }
            if (expectedSha256.isNotBlank() && !actualSha.equals(expectedSha256, ignoreCase = true)) {
                DxLog.w(TAG, "Provider V2 ZIP SHA-256 mismatch (expected=${expectedSha256.take(8)}, actual=${actualSha.take(8)})")
                tmpFile.delete()
                return false
            }
            if (destFile.exists()) destFile.delete()
            if (!tmpFile.renameTo(destFile)) {
                tmpFile.copyTo(destFile, overwrite = true)
                tmpFile.delete()
            }
            true
        } catch (t: Throwable) {
            DxLog.w(TAG, "streamProviderV2ZipToStaged failed: ${t.message}")
            runCatching { tmpFile.delete() }
            false
        }
    }

    private fun reportTripToProvider(
        appContext: Context,
        packId: String,
        packName: String,
        reason: String,
        ts: Long
    ) {
        try {
            val uri = Uri.parse("content://$HUB_AUTHORITY")
            val extras = Bundle().apply {
                putString("packId", packId)
                putString("packName", packName)
                putString("reason", reason)
                putLong("ts", ts)
            }
            appContext.contentResolver.call(uri, METHOD_V2_REPORT_TRIP, null, extras)
        } catch (_: Throwable) {
        }
    }

    private fun writeBootGuard(
        guardFile: File,
        booting: Boolean,
        strikes: Int,
        packId: String,
        sha256: String,
        ts: Long
    ) {
        writeJsonAtomic(
            guardFile,
            JSONObject()
                .put("booting", booting)
                .put("strikes", strikes)
                .put("packId", packId)
                .put("sha256", sha256)
                .put("ts", ts)
        )
    }

    private fun writeTrippedFile(
        tripFile: File,
        packId: String,
        packName: String,
        sha256: String,
        reason: String,
        ts: Long
    ) {
        writeJsonAtomic(
            tripFile,
            JSONObject()
                .put("tripped", true)
                .put("packId", packId)
                .put("packName", packName)
                .put("sha256", sha256)
                .put("reason", reason)
                .put("ts", ts)
        )
    }

    private fun writeRuntimeDiag(
        v2Dir: File,
        active: Boolean,
        packId: String,
        packName: String,
        packVersion: String,
        takeoverMode: String,
        tripped: Boolean,
        summary: String
    ) {
        writeJsonAtomic(
            File(v2Dir, FILE_RUNTIME_DIAG),
            JSONObject()
                .put("active", active)
                .put("packId", packId)
                .put("packName", packName)
                .put("packVersion", packVersion)
                .put("takeoverMode", takeoverMode)
                .put("tripped", tripped)
                .put("summary", summary)
                .put("ts", System.currentTimeMillis())
        )
    }

    private fun postSafeToast(appContext: Context, msg: String, delayMs: Long) {
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                Toast.makeText(appContext.applicationContext ?: appContext, msg, Toast.LENGTH_LONG).show()
            } catch (_: android.view.WindowManager.BadTokenException) {
            } catch (_: Throwable) {
            }
        }, delayMs)
    }

    private fun computeFileSha256(file: File): String = try {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(32768)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    } catch (_: Throwable) {
        ""
    }

    private fun readJsonOrNull(file: File): JSONObject? {
        if (!file.isFile) return null
        return try {
            JSONObject(file.readText(Charsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeJsonAtomic(file: File, obj: JSONObject) {
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            tmp.writeText(obj.toString(2), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(obj.toString(2), Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Throwable) {
        }
    }
}
