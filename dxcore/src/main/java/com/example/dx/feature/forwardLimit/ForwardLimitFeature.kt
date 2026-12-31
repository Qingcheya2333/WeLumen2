package com.example.dx.feature.forwardLimit

import android.app.Activity
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.DxLog

class ForwardLimitFeature : BaseDxFeature() {
    override val key = "forward_limit"
    override val displayName = "去除转发 9 人限制"
    override val description = "在 MvvmContactListUI 构建前调高 max_limit_num 多选上限"

    override fun installHooks(ctx: FeatureContext): Int {
        val exec = ctx.anchor("forward-limit.on-create")?.executable ?: return 0
        ctx.hooker.hook(key, "dx.forward-limit.on-create", exec) { chain ->
            val activity = chain.thisObject as? Activity
            val intent = activity?.intent
            if (intent != null && intent.hasExtra("max_limit_num")) {
                val oldLimit = intent.getIntExtra("max_limit_num", 9)
                val newLimit = ctx.config.getForwardLimitMax()
                if (oldLimit in 1..9 && newLimit > oldLimit) {
                    intent.putExtra("max_limit_num", newLimit)
                    DxLog.i("ForwardLimit", "MvvmContactListUI max_limit_num: $oldLimit -> $newLimit")
                }
            }
            chain.proceed()
        }
        return 1
    }
}
