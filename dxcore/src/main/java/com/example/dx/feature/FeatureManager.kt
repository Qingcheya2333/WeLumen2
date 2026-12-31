package com.example.dx.feature

import android.content.Context
import com.example.dx.anchor.AnchorResolutionResult
import com.example.dx.anchor.AnchorResolver
import com.example.dx.anchor.AnchorStatus
import com.example.dx.anchor.AnchorTable
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.feature.antiRevoke.AntiRevokeFeature
import com.example.dx.feature.autoViewOriginal.AutoViewOriginalFeature
import com.example.dx.feature.avatarTime.AvatarTimeFeature
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import com.example.dx.feature.forwardLimit.ForwardLimitFeature
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.feature.profileId.ChatroomIdFeature
import com.example.dx.feature.profileId.OpenInfoFeature
import com.example.dx.feature.profileId.ProfileIdFeature
import com.example.dx.feature.sns.BizNoAdFeature
import com.example.dx.feature.sns.SnsNoAdFeature
import com.example.dx.feature.sns.SnsNoAutoplayFeature
import com.example.dx.feature.sns.SnsNoDeleteFeature
import com.example.dx.feature.system.NoHotpatchFeature
import com.example.dx.feature.system.RingtoneMuteFeature
import com.example.dx.feature.system.ScreenshotTipFeature
import com.example.dx.infra.Diagnostics
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxLog
import com.example.dx.infra.DxStealthCleanup
import com.example.dx.infra.FeatureState
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

class FeatureManager(
    private val appContext: Context,
    private val classLoader: ClassLoader,
    val config: DxConfig,
    val featureState: FeatureState,
    val hooker: DxHooker,
    val anchorTable: AnchorTable,
    val anchorResolver: AnchorResolver,
    val diagnostics: Diagnostics,
    val reportDir: File,
    val assetLoader: ModuleAssetLoader? = null,
    val frameworkLabel: String = "API 102",
    private val onAnchorsUpdated: (() -> Unit)? = null
) {
    companion object {
        private const val TAG = "FeatureManager"

        val NO_ANCHOR_FEATURES: Set<String> = setOf("sns_no_ad", "lumen_theme")

        fun defaultFeatures(): List<DxFeature> = listOf(

            ForwardLimitFeature(),
            AvatarTimeFeature(),
            BubbleThemeFeature(),
            GlobalBgFeature(),
            ChatroomIdFeature(),
            ProfileIdFeature(),
            OpenInfoFeature(),
            BizNoAdFeature(),
            SnsNoAdFeature(),
            ScreenshotTipFeature(),
            AntiRevokeFeature(),
            SnsNoAutoplayFeature(),
            SnsNoDeleteFeature(),
            RingtoneMuteFeature(),
            NoHotpatchFeature(),
            AutoViewOriginalFeature(),
            com.example.dx.feature.lumen.LumenThemeFeature()
        )
    }

    val features: List<DxFeature> = defaultFeatures()
    private val lastApplyResults = ConcurrentHashMap<String, ApplyResult>()
    private val dexScanRunning = AtomicBoolean(false)

    @Volatile
    var resolvedById: Map<String, AnchorResolutionResult> = emptyMap()
        private set

    fun initializeAtStartup(allowDexKitFallback: Boolean = false): Diagnostics.Report {
        val keys = features.map { it.key }
        val recoveries = featureState.recoverPendingFeatures(keys, config)
        if (recoveries.isNotEmpty()) {
            DxLog.w(TAG, "Recovered ${recoveries.size} crashed feature(s) via circuit breaker")
        }

        var reconciledCount = 0
        for (feature in features) {
            if (!config.isFeatureEnabled(feature.key) && !config.hasExplicitFeatureChoice(feature.key)) {
                val st = featureState.readState(feature.key)
                if (st.enabled == true && st.installed && st.failure == null) {
                    config.setFeatureEnabled(feature.key, true)
                    reconciledCount++
                    DxLog.w(TAG, "Reconciled lost feature flag [${feature.key}]=true from FeatureState")
                }
            }
        }
        if (reconciledCount > 0) {
            config.flushMirrorNow()
            DxLog.w(TAG, "Self-healed $reconciledCount feature flag(s) from FeatureState after config loss")
        }

        val anchorResults = anchorResolver.resolveAll(
            specs = anchorTable.anchors,
            forceRefresh = false,
            allowDexKitFallback = allowDexKitFallback
        )
        resolvedById = anchorResults.associateBy { it.spec.id }

        val byFeature = anchorResults.groupBy { it.spec.feature }
        if (anchorTable.anchors.isNotEmpty() && anchorResults.isNotEmpty()) {
            for (feature in features) {
                val st = featureState.readState(feature.key)
                if (st.failure?.startsWith("必选锚点缺失:") == true) {
                    val req = byFeature[feature.key].orEmpty().filter { it.spec.required }
                    if (req.isNotEmpty() && req.all { it.status.isHookable }) {
                        featureState.clearFailure(feature.key)
                        config.setFeatureEnabled(feature.key, true)
                        DxLog.i(TAG, "Auto-recovered [${feature.key}] after required anchors resolved (${req.size}/${req.size})")
                    }
                }
            }
        } else {
            DxLog.w(TAG, "Anchor target catalog is empty (anchorsTotal=${anchorTable.anchors.size}); skipping failure auto-recovery")
        }

        applyAll()
        return buildAndPersistDiagnostics(anchorResults)
    }

    fun initializePushAntiRevokeOnly() {
        val antiRevoke = features.firstOrNull { it.key == "anti_revoke" } ?: return
        val enabledInPrefs = config.isFeatureEnabled("anti_revoke")
        val enabledInState = featureState.readState("anti_revoke").enabled == true
        if (!enabledInPrefs && !enabledInState) {
            DxLog.i(TAG, "PUSH_ONLY: anti_revoke disabled, skipping hooks")
            return
        }
        val specs = anchorTable.byFeature("anti_revoke")
        val results = anchorResolver.resolveAll(specs, forceRefresh = false, allowDexKitFallback = false)
        resolvedById = results.associateBy { it.spec.id }

        val effectiveConfig = if (enabledInPrefs) {
            config
        } else {
            val baseStore = object : com.example.dx.infra.ConfigStore {
                override fun contains(key: String): Boolean =
                    key == "feature.anti_revoke.enabled" || config.hasExplicitFeatureChoice(key.removePrefix("feature.").removeSuffix(".enabled"))
                override fun getBoolean(key: String, defaultValue: Boolean): Boolean =
                    when (key) {
                        "feature.anti_revoke.enabled" -> true
                        "feature.anti_revoke.grayTip" -> config.isAntiRevokeGrayTipEnabled()
                        "feature.anti_revoke.blockSelf" -> config.isAntiRevokeBlockSelfEnabled()
                        else -> defaultValue
                    }
                override fun putBoolean(key: String, value: Boolean) = Unit
                override fun getInt(key: String, defaultValue: Int): Int = defaultValue
                override fun putInt(key: String, value: Int) = Unit
                override fun getString(key: String, defaultValue: String): String =
                    if (key == "feature.anti_revoke.tipPrefix") config.getAntiRevokeTipPrefix() else defaultValue
                override fun putString(key: String, value: String) = Unit
            }
            DxConfig(baseStore)
        }
        val ctx = FeatureContext(
            appContext = appContext,
            classLoader = classLoader,
            config = effectiveConfig,
            hooker = hooker,
            resolvedAnchors = resolvedById,
            assetLoader = assetLoader,
            dataDir = reportDir
        )
        try {
            val res = antiRevoke.apply(ctx)
            DxLog.i(TAG, "PUSH_ONLY anti_revoke apply result=$res (read-only config, zero prefs write)")
        } catch (t: Throwable) {
            DxLog.e(TAG, "PUSH_ONLY anti_revoke failed: ${t.message}", t)
        }
    }

    fun applyAll() {
        for (feature in features) {
            applySingleIsolated(feature)
        }
    }

    fun toggleFeature(featureKey: String, enabled: Boolean): ApplyResult {
        config.setFeatureEnabled(featureKey, enabled)
        if (enabled) {
            featureState.clearFailure(featureKey)
        } else {
            featureState.markExplicitlyDisabled(featureKey)
        }
        val feature = features.firstOrNull { it.key == featureKey }
            ?: return ApplyResult.Failed("未知功能: $featureKey")
        val res = applySingleIsolated(feature)
        config.flushMirrorNow()
        if (!enabled && config.isAutoCleanupTracesEnabled() &&
            DxConfig.ALL_FEATURE_KEYS.none { config.isFeatureEnabled(it) }
        ) {
            DxStealthCleanup.cleanupTempArtifacts(appContext, reportDir)
        }
        buildAndPersistDiagnostics(resolvedById.values.toList())
        return res
    }

    fun runDiagnostics(forceRefresh: Boolean = true, allowDexKitFallback: Boolean = false): Diagnostics.Report {
        val anchorResults = anchorResolver.resolveAll(
            specs = anchorTable.anchors,
            forceRefresh = forceRefresh,
            allowDexKitFallback = allowDexKitFallback
        )
        resolvedById = anchorResults.associateBy { it.spec.id }
        return buildAndPersistDiagnostics(anchorResults)
    }

    fun isDexScanRunning(): Boolean = dexScanRunning.get()

    fun scanHostDexAsync(
        onProgress: ((done: Int, total: Int, anchorId: String) -> Unit)? = null,
        onComplete: ((AnchorResolver.DexScanSummary, Diagnostics.Report) -> Unit)? = null
    ): Boolean {
        if (!dexScanRunning.compareAndSet(false, true)) {
            DxLog.w(TAG, "DEX scan already in progress; ignoring duplicate request")
            return false
        }
        val worker = Thread({
            try {
                DxLog.i(TAG, "Starting full DEX scan for ${hostFingerprintLabel()}...")
                val summary = anchorResolver.fullDexScan(anchorTable.anchors, onProgress)
                resolvedById = summary.results.associateBy { it.spec.id }
                try {
                    onAnchorsUpdated?.invoke()
                } catch (t: Throwable) {
                    DxLog.w(TAG, "onAnchorsUpdated callback failed: ${t.message}", t)
                }
                applyAll()
                val report = buildAndPersistDiagnostics(summary.results)
                onComplete?.invoke(summary, report)
            } catch (t: Throwable) {
                DxLog.e(TAG, "Async DEX scan failed: ${t.message}", t)
                val fallbackReport = diagnostics.lastReport ?: runDiagnostics(forceRefresh = false)
                val errSummary = AnchorResolver.DexScanSummary(
                    results = resolvedById.values.toList(),
                    resolvedCount = resolvedById.values.count { it.status.isHookable },
                    totalCount = anchorTable.anchors.size,
                    elapsedMs = 0L,
                    savedProfileFile = null,
                    dexCount = 0,
                    nativeEngineError = "${t.javaClass.simpleName}: ${t.message}"
                )
                onComplete?.invoke(errSummary, fallbackReport)
            } finally {
                dexScanRunning.set(false)
            }
        }, "dx-dex-scan")
        worker.isDaemon = true
        worker.start()
        return true
    }

    fun reloadExternalDexProfile(): Pair<Boolean, Diagnostics.Report> {
        val loaded = anchorResolver.reloadExternalProfile()
        val results = anchorResolver.resolveAll(
            specs = anchorTable.anchors,
            forceRefresh = true,
            allowDexKitFallback = false
        )
        resolvedById = results.associateBy { it.spec.id }
        try {
            onAnchorsUpdated?.invoke()
        } catch (_: Throwable) {
        }
        applyAll()
        val report = buildAndPersistDiagnostics(results)
        return loaded to report
    }

    fun exportCurrentDexProfile(): File? {
        val store = anchorResolver.profileStore ?: return null
        val list = resolvedById.values.toList()
        return store.saveScannedProfile(list, "导出本机 DEX 库")
    }

    fun resetToBuiltin8080Library(): Diagnostics.Report {
        anchorResolver.clearCache()
        val results = anchorResolver.resolveAll(
            specs = anchorTable.anchors,
            forceRefresh = true,
            allowDexKitFallback = false
        )
        resolvedById = results.associateBy { it.spec.id }
        try {
            onAnchorsUpdated?.invoke()
        } catch (_: Throwable) {
        }
        applyAll()
        return buildAndPersistDiagnostics(results)
    }

    fun activeDexProfileLabel(): String = anchorResolver.activeProfileLabel

    fun hostFingerprintLabel(): String {
        val fp = anchorResolver.profileStore?.hostFingerprint
        if (fp != null) return fp.shortLabel()
        val r = diagnostics.lastReport
        return if (r != null) "微信 ${r.hostVersionName} (${r.hostVersionCode})" else "微信"
    }

    fun builtinDexSummary(): String {
        val lib = anchorResolver.profileStore?.builtinLibrary
        val anchorsCnt = lib?.entries?.size?.takeIf { it > 0 } ?: anchorTable.anchors.size
        val tagsCnt = anchorResolver.mergedTagCount()
        val ver = lib?.hostVersionName?.takeIf { it.isNotBlank() } ?: "8.0.79-8.0.81"
        return "内置跨版本预置库 ($ver)：$anchorsCnt 组锚点 · $tagsCnt 条 TAG 类映射"
    }

    fun dexProfilesDirPath(): String =
        anchorResolver.profileStore?.profilesDir?.absolutePath
            ?: File(reportDir, "dex_profiles").absolutePath

    fun applySingleIsolated(feature: DxFeature): ApplyResult {
        val ctx = FeatureContext(
            appContext = appContext,
            classLoader = classLoader,
            config = config,
            hooker = hooker,
            resolvedAnchors = resolvedById,
            assetLoader = assetLoader,
            dataDir = reportDir
        )

        if (!config.isFeatureEnabled(feature.key)) {
            try {
                feature.revert(ctx)
            } catch (t: Throwable) {
                DxLog.w(TAG, "Revert failed for [${feature.key}]: ${t.message}", t)
            }
            featureState.commitApply(feature.key, installed = false)
            val result = ApplyResult.SkippedDisabled
            lastApplyResults[feature.key] = result
            return result
        }

        val isUiSuppressedByV2 = when (feature.key) {
            "global_bg" -> DxHostBaseSdk.isHeadlessTakeover()
            "bubble_theme" -> DxHostBaseSdk.isHeadlessTakeover() ||
                DxHostBaseSdk.isSlotDisabledByV2("chat_bubble_surface")
            else -> false
        }
        if (isUiSuppressedByV2) {
            try {
                feature.revert(ctx)
            } catch (_: Throwable) {
            }
            DxLog.i(TAG, "Feature [${feature.key}] yielded to V2 takeover (mode=${DxHostBaseSdk.getActiveTakeoverMode()})")
            val result = ApplyResult.SkippedDisabled
            lastApplyResults[feature.key] = result
            return result
        }

        if (anchorTable.anchors.isEmpty() && feature.key !in NO_ANCHOR_FEATURES) {
            DxLog.w(
                TAG,
                "Cannot apply [${feature.key}]: anchor target catalog is empty (anchorsTotal=0)"
            )
            try {
                feature.revert(ctx)
            } catch (_: Throwable) {
            }
            featureState.commitApply(feature.key, installed = false)
            val missing = ApplyResult.SkippedMissingRequired(listOf("目标锚点库未加载(anchorsTotal=0)"))
            lastApplyResults[feature.key] = missing
            return missing
        }

        return try {
            featureState.beginApply(feature.key)
            val result = feature.apply(ctx)
            when (result) {
                is ApplyResult.Applied -> {
                    if (result.hookCount > 0) {
                        featureState.commitApply(feature.key, installed = true)
                        DxLog.i(TAG, "Feature [${feature.key}] applied (${result.hookCount} hooks)")
                    } else {

                        featureState.commitApply(feature.key, installed = false)
                        DxLog.w(TAG, "Feature [${feature.key}] returned Applied with 0 hooks (ZERO_HOOKS anomaly)")
                    }
                }
                is ApplyResult.SkippedDisabled -> {
                    featureState.commitApply(feature.key, installed = false)
                }
                is ApplyResult.SkippedMissingRequired -> {
                    featureState.recordFailure(
                        featureKey = feature.key,
                        reason = "必选锚点缺失: ${result.missingAnchorIds.joinToString(", ")}",
                        config = config,
                        disableFeature = true
                    )
                }
                is ApplyResult.Failed -> {
                    feature.revert(ctx)
                    featureState.recordFailure(
                        featureKey = feature.key,
                        reason = result.reason,
                        config = config,
                        disableFeature = true
                    )
                }
            }
            lastApplyResults[feature.key] = result
            result
        } catch (t: Throwable) {
            try {
                feature.revert(ctx)
            } catch (_: Throwable) {
            }
            val msg = "功能执行异常已自动熔断: ${t.javaClass.simpleName}: ${t.message}"
            featureState.recordFailure(
                featureKey = feature.key,
                reason = msg,
                config = config,
                disableFeature = true
            )
            val failed = ApplyResult.Failed(msg, t)
            lastApplyResults[feature.key] = failed
            DxLog.e(TAG, "Isolated crash in feature [${feature.key}]: ${t.message}", t)
            failed
        }
    }

    fun armCircuitBreakerSelfTest(featureKey: String) {
        config.setFeatureEnabled(featureKey, true)
        featureState.beginApply(featureKey)
        DxLog.w(TAG, "Circuit-breaker self-test armed: [$featureKey] left pending=true for next cold start")
    }

    private fun buildAndPersistDiagnostics(anchorResults: List<AnchorResolutionResult>): Diagnostics.Report {
        val byFeature = anchorResults.groupBy { it.spec.feature }
        val catalogEmpty = anchorTable.anchors.isEmpty() || anchorResults.isEmpty()
        val healthList = features.map { f ->
            val anchors = byFeature[f.key].orEmpty()
            val req = anchors.filter { it.spec.required }
            val reqResolved = req.count { it.status.isHookable }
            val state = featureState.readState(f.key)
            val enabled = config.isFeatureEnabled(f.key)
            val lastApply = lastApplyResults[f.key]
            val appliedResult = lastApply as? ApplyResult.Applied
            val applied = appliedResult != null && appliedResult.hookCount > 0
            val hookCount = appliedResult?.hookCount ?: 0
            val needsAnchors = f.key !in NO_ANCHOR_FEATURES

            val readiness = when {
                !state.failure.isNullOrBlank() -> Diagnostics.FeatureReadiness.FAILED
                needsAnchors && (catalogEmpty || anchors.isEmpty()) -> Diagnostics.FeatureReadiness.NO_TARGETS_LOADED
                req.isNotEmpty() && reqResolved < req.size -> Diagnostics.FeatureReadiness.MISSING_ANCHOR
                enabled && appliedResult != null && appliedResult.hookCount == 0 -> Diagnostics.FeatureReadiness.ZERO_HOOKS
                enabled && applied -> Diagnostics.FeatureReadiness.ACTIVE
                !needsAnchors -> Diagnostics.FeatureReadiness.NO_ANCHOR_NEEDED
                else -> Diagnostics.FeatureReadiness.DISABLED
            }

            val statusLabel = when (readiness) {
                Diagnostics.FeatureReadiness.ACTIVE ->
                    if (req.any { it.status == AnchorStatus.RESOLVED_DEGRADED }) "已激活(降级)" else "已激活"
                Diagnostics.FeatureReadiness.DISABLED ->
                    if (req.any { it.status == AnchorStatus.RESOLVED_DEGRADED }) "就绪(未开启·降级)" else "就绪(未开启)"
                Diagnostics.FeatureReadiness.NO_ANCHOR_NEEDED -> "无需锚点"
                Diagnostics.FeatureReadiness.NO_TARGETS_LOADED -> "未加载目标库"
                Diagnostics.FeatureReadiness.ZERO_HOOKS -> "空挂钩异常"
                Diagnostics.FeatureReadiness.MISSING_ANCHOR -> "缺失锚点"
                Diagnostics.FeatureReadiness.FAILED -> "熔断/异常"
            }

            Diagnostics.FeatureHealth(
                featureKey = f.key,
                displayName = f.displayName,
                enabled = enabled,
                applied = applied,
                requiredTotal = req.size,
                requiredResolved = reqResolved,
                statusLabel = statusLabel,
                failure = state.failure,
                readiness = readiness,
                hookCount = hookCount
            )
        }
        val report = diagnostics.buildReport(
            anchors = anchorResults,
            features = healthList,
            recoveries = featureState.recentRecoveries(),
            dexProfileLabel = anchorResolver.activeProfileLabel
        )
        diagnostics.writeReportToDisk(report, reportDir)
        broadcastMountStatusSnapshot(report)
        return report
    }

    fun rebroadcastLatestStatus() {
        val report = diagnostics.lastReport ?: return
        broadcastMountStatusSnapshot(report)
    }

    private fun broadcastMountStatusSnapshot(report: Diagnostics.Report) {
        try {
            val baseLogs = DxLog.exportText(DxLog.Level.INFO)
                .lineSequence()
                .filter { it.isNotBlank() }
                .toList()
                .takeLast(120)
                .joinToString("\n")
            val crashFile = File(reportDir, "last_crash.txt")
            val crashNote = if (crashFile.isFile && (System.currentTimeMillis() - crashFile.lastModified()) < 86_400_000L) {
                try {
                    "\n===== 最近一次未捕获崩溃堆栈 =====\n" + crashFile.readText(Charsets.UTF_8).take(4000).trim()
                } catch (_: Throwable) {
                    ""
                }
            } else {
                ""
            }
            val exitFile = File(reportDir, "exit_reasons.txt")
            val exitNote = if (exitFile.isFile) {
                try {
                    val txt = exitFile.readText(Charsets.UTF_8).take(6000).trim()
                    if (txt.isNotEmpty()) "\n===== 系统历史退出/崩溃原因 (ApplicationExitInfo) =====\n$txt" else ""
                } catch (_: Throwable) {
                    ""
                }
            } else {
                ""
            }
            val recentLogs = (baseLogs + crashNote + exitNote).takeLast(28_000)
            val featArr = org.json.JSONArray()
            for (f in report.features) {
                featArr.put(
                    org.json.JSONObject()
                        .put("key", f.featureKey)
                        .put("name", f.displayName)
                        .put("enabled", f.enabled)
                        .put("applied", f.applied)
                        .put("status", f.statusLabel)
                )
            }
            val payload = org.json.JSONObject()
                .put("pkg", report.hostPackage)
                .put("moduleVersion", report.moduleVersion)
                .put("framework", report.frameworkLabel)
                .put("hostVersionName", report.hostVersionName)
                .put("hostVersionCode", report.hostVersionCode)
                .put("featuresReady", report.featureAnchorsResolvedCount)
                .put("featuresTotal", report.features.size)
                .put("resolved", report.countsByStatus[AnchorStatus.RESOLVED] ?: 0)
                .put("degraded", report.countsByStatus[AnchorStatus.RESOLVED_DEGRADED] ?: 0)
                .put("missing", report.countsByStatus[AnchorStatus.MISSING] ?: 0)
                .put("anchorsTotal", report.anchors.size)
                .put("dexProfile", report.dexProfileLabel)
                .put("generatedAtMs", report.generatedAtMs)
                .put("features", featArr)
                .put("recentLogs", recentLogs)
                .toString()
            val explicitIntent = android.content.Intent(com.example.dx.infra.DxConstants.ACTION_MOUNT_STATUS).apply {
                setClassName(com.example.dx.infra.DxConstants.MODULE_PACKAGE, "com.example.dx.ui.DxMountStatusReceiver")
                putExtra(com.example.dx.infra.DxConstants.EXTRA_PAYLOAD_JSON, payload)
                addFlags(android.content.Intent.FLAG_INCLUDE_STOPPED_PACKAGES)
            }
            appContext.sendBroadcast(explicitIntent)
            val pkgIntent = android.content.Intent(com.example.dx.infra.DxConstants.ACTION_MOUNT_STATUS).apply {
                setPackage(com.example.dx.infra.DxConstants.MODULE_PACKAGE)
                putExtra(com.example.dx.infra.DxConstants.EXTRA_PAYLOAD_JSON, payload)
            }
            appContext.sendBroadcast(pkgIntent)
        } catch (_: Throwable) {

        }
    }
}
