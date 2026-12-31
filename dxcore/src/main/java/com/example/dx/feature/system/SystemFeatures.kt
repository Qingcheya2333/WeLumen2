package com.example.dx.feature.system

import android.os.Bundle
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.DxLog

class RingtoneMuteFeature : BaseDxFeature() {
    override val key = "ringtone_mute"
    override val displayName = "屏蔽通话铃声"
    override val description = "在 VoIP 铃声场景派发前拦截播放（支持白名单）"

    override fun installHooks(ctx: FeatureContext): Int {
        var hooks = 0
        val sceneExec = ctx.anchor("ringtone-mute.scene-dispatch")?.executable
        if (sceneExec != null) {
            ctx.hooker.hook(key, "dx.ringtone-mute.scene-dispatch", sceneExec) { chain ->
                val bundle = chain.args.getOrNull(1) as? Bundle
                val talker = bundle?.getString("username") ?: bundle?.getString("talker")
                val whiteList = ctx.config.getRingtoneWhiteList()
                if (talker != null && talker in whiteList) {
                    return@hook chain.proceed()
                }
                DxLog.i("RingtoneMute", "Suppressed ringtone dispatch (talker=${talker ?: "unknown"})")
                false
            }
            hooks++
        }
        val ipcallExec = ctx.anchor("ringtone-mute.ipcall-play")?.executable
        if (ipcallExec != null) {
            ctx.hooker.hook(key, "dx.ringtone-mute.ipcall-play", ipcallExec) { _ ->
                DxLog.i("RingtoneMute", "Suppressed IPCall playSound")
                false
            }
            hooks++
        }
        return hooks
    }
}

class ScreenshotTipFeature : BaseDxFeature() {
    override val key = "screenshot_tip"
    override val displayName = "禁用转发截图提示"
    override val description = "拦截 ScreenShotShareService 截屏底部转发弹窗"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("screenshot-tip.bottom-sheet")?.executable ?: return 0
        ctx.hooker.hook(key, "dx.screenshot-tip.bottom-sheet", exec) { _ ->
            DxLog.i("ScreenshotTip", "Suppressed ScreenShotShareService bottom sheet")
            false
        }
        return 1
    }
}

class NoHotpatchFeature : BaseDxFeature() {
    override val key = "no_hotpatch"
    override val displayName = "阻止微信热更新"
    override val description = "拦截 TinkerApplication.getTinkerFlags 与 TinkerLoader.tryLoad"
    override val riskNote = "可能影响微信稳定性（灰度开关，默认关闭）"

    @Volatile
    private var tinkerResultIntentField: java.lang.reflect.Field? = null

    @Volatile
    private var tinkerResultFieldSearched: Boolean = false

    private fun hasAlreadyLoadedTinkerPatch(tinkerApp: Any?): Boolean {
        if (tinkerApp == null) return false
        try {
            var f = tinkerResultIntentField
            if (f == null && !tinkerResultFieldSearched) {
                tinkerResultFieldSearched = true
                var cur: Class<*>? = tinkerApp.javaClass
                while (cur != null && cur != Any::class.java) {
                    try {
                        val found = cur.getDeclaredField("tinkerResultIntent")
                        found.isAccessible = true
                        f = found
                        tinkerResultIntentField = found
                        break
                    } catch (_: NoSuchFieldException) {
                        cur = cur.superclass
                    }
                }
            }
            val resIntent = f?.get(tinkerApp) as? android.content.Intent ?: return false
            val code = resIntent.getIntExtra("intent_return_code", -999)

            return code == 0
        } catch (_: Throwable) {
            return false
        }
    }

    override fun installHooks(ctx: FeatureContext): Int {
        var hooks = 0
        val flagsExec = ctx.anchor("no-hotpatch.tinker-flags")?.executable
        if (flagsExec != null) {
            ctx.hooker.hook(key, "dx.no-hotpatch.tinker-flags", flagsExec) { chain ->
                if (hasAlreadyLoadedTinkerPatch(chain.thisObject)) {
                    return@hook chain.proceed()
                }
                DxLog.d("NoHotpatch", "TinkerApplication.getTinkerFlags() -> 0 (disabled)")
                0
            }
            hooks++
        }
        val loadExec = ctx.anchor("no-hotpatch.tinker-load")?.executable
        if (loadExec != null) {
            val returnsIntent = (loadExec as? java.lang.reflect.Method)?.returnType == android.content.Intent::class.java
            ctx.hooker.hook(key, "dx.no-hotpatch.tinker-load", loadExec) { _ ->
                DxLog.i("NoHotpatch", "TinkerLoader.tryLoad() -> blocked cleanly (returnsIntent=$returnsIntent)")
                if (returnsIntent) {

                    android.content.Intent().apply {
                        putExtra("intent_return_code", -1)
                    }
                } else {
                    null
                }
            }
            hooks++
        }
        return hooks
    }
}
