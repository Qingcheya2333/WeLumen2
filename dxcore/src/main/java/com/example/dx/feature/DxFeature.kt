package com.example.dx.feature

import android.content.Context
import com.example.dx.anchor.AnchorResolutionResult
import com.example.dx.anchor.AnchorSpec
import com.example.dx.anchor.AnchorTable
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.io.File

data class FeatureContext(
    val appContext: Context,
    val classLoader: ClassLoader,
    val config: DxConfig,
    val hooker: DxHooker,
    val resolvedAnchors: Map<String, AnchorResolutionResult>,
    val assetLoader: ModuleAssetLoader? = null,
    val dataDir: File? = null
) {
    fun anchor(id: String): AnchorResolutionResult? = resolvedAnchors[id]
}

sealed class ApplyResult {
    data class Applied(val hookCount: Int, val note: String = "") : ApplyResult()
    object SkippedDisabled : ApplyResult()
    data class SkippedMissingRequired(val missingAnchorIds: List<String>) : ApplyResult()
    data class Failed(val reason: String, val throwable: Throwable? = null) : ApplyResult()
}

interface DxFeature {
    val key: String
    val displayName: String
    val description: String
    val riskNote: String? get() = null

    fun anchors(table: AnchorTable): List<AnchorSpec> = table.byFeature(key)

    fun apply(ctx: FeatureContext): ApplyResult

    fun revert(ctx: FeatureContext) {
        ctx.hooker.unhookOwner(key)
    }
}

abstract class BaseDxFeature : DxFeature {
    override fun apply(ctx: FeatureContext): ApplyResult {
        if (!ctx.config.isFeatureEnabled(key)) {
            revert(ctx)
            return ApplyResult.SkippedDisabled
        }
        val missingRequired = ctx.resolvedAnchors.values
            .filter { it.spec.feature == key && it.spec.required && !it.status.isHookable }
            .map { "${it.spec.id}(${it.status.name})" }
        if (missingRequired.isNotEmpty()) {
            DxLog.e(
                "Feature:$key",
                "Cannot enable [$key]: required anchor(s) unavailable: ${missingRequired.joinToString(", ")}"
            )
            revert(ctx)
            return ApplyResult.SkippedMissingRequired(missingRequired)
        }
        revert(ctx)
        val count = installHooks(ctx)
        return ApplyResult.Applied(count)
    }

    protected abstract fun installHooks(ctx: FeatureContext): Int
}
