package com.example.dx.infra

import com.example.dx.anchor.AnchorResolutionResult
import com.example.dx.anchor.AnchorStatus
import com.example.dx.core.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class Diagnostics(
    private val hostPackage: String,
    private val hostVersionName: String,
    private val hostVersionCode: Long,
    private val moduleVersion: String,
    private val frameworkLabel: String = "API 102"
) {

    enum class FeatureReadiness(val displayLabel: String, val countsAsReady: Boolean) {

        ACTIVE("已激活", true),

        DISABLED("就绪(未开启)", true),

        NO_ANCHOR_NEEDED("无需锚点", true),

        NO_TARGETS_LOADED("未加载目标库", false),

        ZERO_HOOKS("空挂钩异常", false),

        MISSING_ANCHOR("缺失锚点", false),

        FAILED("熔断/异常", false);

        companion object {

            fun infer(
                enabled: Boolean,
                applied: Boolean,
                requiredTotal: Int,
                requiredResolved: Int,
                statusLabel: String,
                failure: String?,
                hookCount: Int = -1
            ): FeatureReadiness = when {
                statusLabel.contains("空挂钩") -> ZERO_HOOKS
                !failure.isNullOrBlank() || statusLabel.contains("熔断") || statusLabel.contains("异常") -> FAILED
                statusLabel.contains("未加载") -> NO_TARGETS_LOADED
                statusLabel.contains("无需锚点") -> NO_ANCHOR_NEEDED
                (requiredTotal > 0 && requiredResolved < requiredTotal) || statusLabel.contains("缺失") -> MISSING_ANCHOR
                enabled && applied && hookCount == 0 -> ZERO_HOOKS
                enabled && applied -> ACTIVE
                else -> DISABLED
            }
        }
    }

    data class FeatureHealth(
        val featureKey: String,
        val displayName: String,
        val enabled: Boolean,
        val applied: Boolean,
        val requiredTotal: Int,
        val requiredResolved: Int,
        val statusLabel: String,
        val failure: String?,
        val readiness: FeatureReadiness = FeatureReadiness.infer(
            enabled = enabled,
            applied = applied,
            requiredTotal = requiredTotal,
            requiredResolved = requiredResolved,
            statusLabel = statusLabel,
            failure = failure
        ),
        val hookCount: Int = 0
    ) {

        val isReady: Boolean
            get() = readiness.countsAsReady && failure == null
    }

    data class Report(
        val generatedAtMs: Long,
        val hostPackage: String,
        val hostVersionName: String,
        val hostVersionCode: Long,
        val moduleVersion: String,
        val frameworkLabel: String,
        val dexProfileLabel: String,
        val anchors: List<AnchorResolutionResult>,
        val features: List<FeatureHealth>,
        val recoveries: List<FeatureState.RecoveryEvent>,
        val countsByStatus: Map<AnchorStatus, Int>
    ) {

        val isTargetCatalogEmpty: Boolean
            get() = anchors.isEmpty()

        val activeFeatureCount: Int
            get() = features.count { it.readiness == FeatureReadiness.ACTIVE && it.failure == null }

        val zeroHookFeatureCount: Int
            get() = features.count { it.readiness == FeatureReadiness.ZERO_HOOKS }

        val featureAnchorsResolvedCount: Int
            get() = features.count { f ->
                when (f.readiness) {
                    FeatureReadiness.NO_TARGETS_LOADED,
                    FeatureReadiness.ZERO_HOOKS,
                    FeatureReadiness.MISSING_ANCHOR,
                    FeatureReadiness.FAILED -> false
                    FeatureReadiness.NO_ANCHOR_NEEDED -> f.failure == null
                    FeatureReadiness.ACTIVE,
                    FeatureReadiness.DISABLED -> {
                        if (isTargetCatalogEmpty && f.requiredTotal == 0) {
                            false
                        } else {
                            f.requiredResolved == f.requiredTotal && f.failure == null
                        }
                    }
                }
            }

        fun toJson(): JSONObject {
            val countsObj = JSONObject()
            for (s in AnchorStatus.values()) {
                countsObj.put(s.name, countsByStatus[s] ?: 0)
            }

            val anchorsArr = JSONArray()
            if (BuildConfig.DX_SENSITIVE_LOG) {
                for (a in anchors) {
                    val candArr = JSONArray()
                    a.candidates.forEach { candArr.put(it) }
                    anchorsArr.put(
                        JSONObject()
                            .put("id", a.spec.id)
                            .put("feature", a.spec.feature)
                            .put("required", a.spec.required)
                            .put("status", a.status.name)
                            .put("tier", a.tier.name)
                            .put("expected", "${a.spec.cls}#${a.spec.method}${a.spec.desc}")
                            .put("resolved", a.resolvedSignature ?: JSONObject.NULL)
                            .put("reason", a.reason)
                            .put("elapsedMs", a.elapsedMs)
                            .put("candidates", candArr)
                    )
                }
            }

            val featuresArr = JSONArray()
            for (f in features) {
                featuresArr.put(
                    JSONObject()
                        .put("key", f.featureKey)
                        .put("name", f.displayName)
                        .put("enabled", f.enabled)
                        .put("applied", f.applied)
                        .put("hookCount", f.hookCount)
                        .put("readiness", f.readiness.name)
                        .put("requiredTotal", f.requiredTotal)
                        .put("requiredResolved", f.requiredResolved)
                        .put("status", f.statusLabel)
                        .put("failure", f.failure ?: JSONObject.NULL)
                )
            }

            val recArr = JSONArray()
            for (r in recoveries) {
                recArr.put(
                    JSONObject()
                        .put("feature", r.featureKey)
                        .put("reason", r.reason)
                        .put("recoveredAt", r.recoveredAt)
                        .put("previousPendingAt", r.previousPendingAt)
                )
            }

            return JSONObject()
                .put("schema", 2)
                .put("generatedAtMs", generatedAtMs)
                .put("moduleVersion", moduleVersion)
                .put("framework", frameworkLabel)
                .put("dexProfile", dexProfileLabel)
                .put(
                    "host",
                    JSONObject()
                        .put("pkg", hostPackage)
                        .put("versionName", hostVersionName)
                        .put("versionCode", hostVersionCode)
                )
                .put(
                    "summary",
                    JSONObject()
                        .put("featuresTotal", features.size)
                        .put("featuresReady", featureAnchorsResolvedCount)
                        .put("featuresActive", activeFeatureCount)
                        .put("featuresZeroHooks", zeroHookFeatureCount)
                        .put("anchorsTotal", anchors.size)
                        .put("targetCatalogEmpty", isTargetCatalogEmpty)
                        .put("counts", countsObj)
                )
                .put("recoveries", recArr)
                .put("features", featuresArr)
                .put("anchors", anchorsArr)
        }

        fun toCopyableText(): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)
            val sb = StringBuilder()
            sb.appendLine("=== DX 模块体检报告 ===")
            sb.appendLine("生成时间: ${fmt.format(Date(generatedAtMs))}")
            sb.appendLine("模块版本: $moduleVersion")
            sb.appendLine("运行框架: $frameworkLabel")
            if (dexProfileLabel.isNotBlank()) {
                sb.appendLine("当前 DEX 库: $dexProfileLabel")
            }
            sb.appendLine("目标宿主: $hostPackage $hostVersionName ($hostVersionCode)")
            if (isTargetCatalogEmpty) {
                sb.appendLine("[告警] 锚点目标库为空 (anchorsTotal=0)，依赖锚点的功能均处于未加载目标库状态！")
            }
            sb.appendLine(
                "功能就绪: $featureAnchorsResolvedCount / ${features.size} 项 (已激活=$activeFeatureCount, 空挂钩异常=$zeroHookFeatureCount) | " +
                    "锚点统计 (total=${anchors.size}): " +
                    "RESOLVED=${countsByStatus[AnchorStatus.RESOLVED] ?: 0}, " +
                    "DEGRADED=${countsByStatus[AnchorStatus.RESOLVED_DEGRADED] ?: 0}, " +
                    "AMBIGUOUS=${countsByStatus[AnchorStatus.AMBIGUOUS] ?: 0}, " +
                    "MISSING=${countsByStatus[AnchorStatus.MISSING] ?: 0}, " +
                    "SKIPPED=${countsByStatus[AnchorStatus.SKIPPED] ?: 0}"
            )

            if (recoveries.isNotEmpty()) {
                sb.appendLine()
                sb.appendLine("[熔断自愈告警]")
                for (r in recoveries) {
                    sb.appendLine("- ${r.featureKey}: ${r.reason}")
                }
            }

            sb.appendLine()
            sb.appendLine("[功能体检明细 (${features.size})]")
            for (f in features) {
                val sw = if (f.enabled) "ON" else "OFF"
                val hooksPart = if (f.enabled || f.hookCount > 0) ", hooks=${f.hookCount}" else ""
                val fail = if (f.failure != null) " | 异常: ${f.failure}" else ""
                sb.appendLine(
                    "- ${f.featureKey} (${f.displayName}): ${f.statusLabel} [${f.readiness.name}] " +
                        "[开关=$sw$hooksPart, 必选锚点=${f.requiredResolved}/${f.requiredTotal}]$fail"
                )
            }

            if (BuildConfig.DX_SENSITIVE_LOG) {
                sb.appendLine()
                sb.appendLine("[锚点解析明细 (${anchors.size})]")
                for (a in anchors) {
                    val req = if (a.spec.required) "REQ" else "OPT"
                    val target = a.resolvedSignature ?: "${a.spec.cls}#${a.spec.method}${a.spec.desc}"
                    sb.appendLine(
                        "- [${a.status.name}][${a.tier.name}][$req] ${a.spec.id} -> $target (${a.elapsedMs}ms) | ${a.reason}"
                    )
                }
            }
            return sb.toString().trimEnd()
        }
    }

    @Volatile
    var lastReport: Report? = null
        private set

    fun buildReport(
        anchors: List<AnchorResolutionResult>,
        features: List<FeatureHealth>,
        recoveries: List<FeatureState.RecoveryEvent>,
        dexProfileLabel: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): Report {
        val counts = AnchorStatus.values().associateWith { status ->
            anchors.count { it.status == status }
        }
        val report = Report(
            generatedAtMs = nowMs,
            hostPackage = hostPackage,
            hostVersionName = hostVersionName,
            hostVersionCode = hostVersionCode,
            moduleVersion = moduleVersion,
            frameworkLabel = frameworkLabel,
            dexProfileLabel = dexProfileLabel,
            anchors = anchors,
            features = features,
            recoveries = recoveries,
            countsByStatus = counts
        )
        lastReport = report
        return report
    }

    fun writeReportToDisk(report: Report, baseDir: File): File? {
        return try {
            baseDir.mkdirs()
            val jsonFile = File(baseDir, "dx-report.json")
            jsonFile.writeText(report.toJson().toString(2), Charsets.UTF_8)
            val txtFile = File(baseDir, "dx-report.txt")
            txtFile.writeText(report.toCopyableText(), Charsets.UTF_8)
            DxLog.i("Diagnostics", "Wrote diagnostic report to ${jsonFile.absolutePath}")
            jsonFile
        } catch (t: Throwable) {
            DxLog.e("Diagnostics", "Failed writing dx-report.json: ${t.message}", t)
            null
        }
    }
}
