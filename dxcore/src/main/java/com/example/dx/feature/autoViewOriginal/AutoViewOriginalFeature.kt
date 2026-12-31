package com.example.dx.feature.autoViewOriginal

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.DxLog

class AutoViewOriginalFeature : BaseDxFeature() {
    override val key = "auto_view_original"
    override val displayName = "自动查看原图"
    override val description = "打开图片/视频画廊时，自动点击可见的「查看原图」按钮"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("auto-view-original.setup")?.executable ?: return 0
        ctx.hooker.hook(key, "dx.auto-view-original.m7", exec) { chain ->
            val res = chain.proceed()
            val activity = chain.thisObject as? Activity ?: return@hook res
            activity.window?.decorView?.postDelayed({
                tryClickOriginalButton(activity.window.decorView)
            }, 180L)
            res
        }
        return 1
    }

    private fun tryClickOriginalButton(root: View) {
        val target = findOriginalButton(root) ?: return
        if (target.isShown && target.isClickable) {
            target.performClick()
            DxLog.i("AutoViewOriginal", "Auto-clicked original image button: ${(target as? TextView)?.text}")
        }
    }

    private fun findOriginalButton(view: View): View? {
        if (view is TextView && view.visibility == View.VISIBLE) {
            val txt = view.text?.toString().orEmpty()
            if (txt.contains("查看原图") || txt.contains("原图(") || txt.contains("查看原视频")) {
                return view
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val hit = findOriginalButton(view.getChildAt(i))
                if (hit != null) return hit
            }
        }
        return null
    }
}
