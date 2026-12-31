package com.example.dx.infra

import android.content.Context
import com.example.dx.feature.FeatureManager
import com.example.dx.feature.antiRevoke.AntiRevokeBadgeEngine
import java.io.File

object DxStealthCleanup {
    private const val TAG = "DxStealthCleanup"

    data class CleanupSummary(
        val unhookedCount: Int,
        val removedFiles: Int
    )

    fun cleanupTempArtifacts(appContext: Context, reportDir: File? = null): Int {
        var removed = 0
        fun deleteMatching(dir: File?, predicate: (File) -> Boolean) {
            if (dir == null || !dir.isDirectory) return
            val children = dir.listFiles() ?: return
            for (f in children) {
                if (predicate(f)) {
                    try {
                        if (f.isDirectory) {
                            if (f.deleteRecursively()) removed++
                        } else if (f.delete()) {
                            removed++
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        deleteMatching(appContext.codeCacheDir) { f ->
            val n = f.name.lowercase()
            n.contains("dexkit") || n.startsWith("dx_") || n.endsWith(".tmp")
        }

        deleteMatching(appContext.cacheDir) { f ->
            val n = f.name.lowercase()
            n.startsWith("dx_temp") || n.endsWith(".dex.tmp")
        }
        if (reportDir != null) {
            deleteMatching(reportDir) { f ->
                val n = f.name.lowercase()
                n.endsWith(".tmp") || n == "dx-report.json"
            }
        }
        if (removed > 0) {
            DxLog.i(TAG, "Cleaned $removed temporary runtime trace artifact(s)")
        }
        return removed
    }

    fun disableAllAndCleanTraces(
        appContext: Context,
        featureManager: FeatureManager,
        keepSettingsEntry: Boolean = false
    ): CleanupSummary {
        val cfg = featureManager.config
        for (key in DxConfig.ALL_FEATURE_KEYS) {
            if (cfg.isFeatureEnabled(key)) {
                try {
                    featureManager.toggleFeature(key, false)
                } catch (_: Throwable) {
                }
            }
        }
        try {
            AntiRevokeBadgeEngine.clearAllLiveBadges()
        } catch (_: Throwable) {
        }
        try {
            ChatInputEffectsEngine.onSettingsChanged()
        } catch (_: Throwable) {
        }

        val exclude = if (keepSettingsEntry) {

            DxActivityLifecycleHub.unregister("global_bg.lifecycle")
            DxActivityLifecycleHub.unregister("infra.font_manager")
            DxActivityLifecycleHub.unregister("infra.chat_input_fx")
            DxActivityLifecycleHub.unregister("infra.privacy_blur")
            DxActivityLifecycleHub.unregister("infra.tab_purify")
            DxActivityLifecycleHub.unregister("infra.me_hub")
            setOf("infra_settings_entry", "infra_lifecycle_hub")
        } else {
            DxActivityLifecycleHub.clearAllForTest()
            emptySet()
        }
        val unhooked = try {
            featureManager.hooker.unhookAll(exclude)
        } catch (_: Throwable) {
            0
        }
        val removedFiles = cleanupTempArtifacts(appContext, featureManager.reportDir)
        DxLog.i(TAG, "Full trace cleanup complete: unhooked=$unhooked, removedFiles=$removedFiles, keepEntry=$keepSettingsEntry")
        return CleanupSummary(unhookedCount = unhooked, removedFiles = removedFiles)
    }
}
