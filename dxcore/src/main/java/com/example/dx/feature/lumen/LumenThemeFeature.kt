package com.example.dx.feature.lumen

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.DxActivityLifecycleHub
import com.example.dx.infra.DxLog
import java.util.Collections
import java.util.WeakHashMap

private const val LUMEN_TAG = "LumenTheme"

// ---- lumen 设计调色板（对照 design-ref.html）----
private val C_BG = 0xFFF7F8FA.toInt()
private val C_LAYER = 0xFFF2F3F5.toInt()
private val C_GREEN = 0xFF07C160.toInt()
private val C_GREEN_HI = 0xFF35E08A.toInt()
private val C_GREEN_LO = 0xFF059B4C.toInt()
private val C_RED = 0xFFFA5151.toInt()
private val C_BUBBLE_ME = 0xFF95EC69.toInt()
private val C_TXT_1 = 0xFF1D2129.toInt()
private val C_TXT_2 = 0xFF4E5969.toInt()
private val C_TXT_3 = 0xFF86909C.toInt()
private val C_WHITE = 0xFFFFFFFF.toInt()
private const val R_PANEL_DP = 26
private const val RAIL_WIDTH_DP = 74
private const val TOP_INSET_DP = 8
private const val SIDE_INSET_DP = 10

private const val TAG_GLASS = "welumen.glass"
private const val TAG_ROOT_LAUNCHER = 0x4C554D00
private const val TAG_ROOT_CHAT = 0x4C554D01

class LumenThemeFeature : BaseDxFeature() {
    override val key = "lumen_theme"
    override val displayName = "Lumen 浅色毛玻璃"
    override val description = "F7F8FA 浅色主题：圆角白色面板、绿色径向微光、渐变发送按钮、输入框磨砂"
    override val riskNote = "与点线 UI 同时开启时可能叠加冲突，建议二选一"

    companion object {
        private val tracked = Collections.synchronizedSet(
            Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
        )
        private val mainHandler = Handler(Looper.getMainLooper())
        @Volatile private var installed = false
    }

    override fun installHooks(ctx: FeatureContext): Int {
        if (installed) return 1
        installed = true
        DxActivityLifecycleHub.ensureInstalled(ctx.hooker)
        DxActivityLifecycleHub.registerOnResume(
            id = "lumen-theme.on-resume",
            priority = DxActivityLifecycleHub.PRIORITY_THEME
        ) { act ->
            try {
                if (ctx.config.isFeatureEnabled(key)) {
                    tracked.add(act)
                    val decor = act.window?.decorView
                    if (decor != null) {
                        decor.post { safeApply(act, ctx) }
                    }
                }
            } catch (t: Throwable) {
                DxLog.w(LUMEN_TAG, "onResume hook error: ${t.message}")
            }
        }
        DxActivityLifecycleHub.registerOnDestroy("lumen-theme.on-destroy") { act ->
            tracked.remove(act)
        }
        DxLog.i(LUMEN_TAG, "LumenTheme hooks installed")
        return 1
    }

    override fun revert(ctx: FeatureContext) {
        try { ctx.hooker.unhookOwner(key) } catch (_: Throwable) {}
        DxActivityLifecycleHub.unregister("lumen-theme.on-resume")
        DxActivityLifecycleHub.unregister("lumen-theme.on-destroy")
        installed = false
        val acts = synchronized(tracked) { tracked.toList() }
        for (act in acts) {
            if (!act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread {
                    try { resetActivity(act) } catch (_: Throwable) {}
                }
            }
        }
        tracked.clear()
    }

    // ------------------------------------------------------------------
    private fun dp(v: View, value: Int): Int = Math.round(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(),
            v.resources.displayMetrics)
    )

    private fun safeApply(act: Activity, ctx: FeatureContext) {
        try {
            if (act.isFinishing || act.isDestroyed) return
            val cls = act.javaClass.name
            val decor = act.window?.decorView as? ViewGroup ?: return
            tintWindow(act, cls, decor)
            when {
                cls.contains("LauncherUI") -> applyLauncher(act, decor)
                cls.contains("Chatting") -> applyChat(act, decor)
                else -> restyleInputs(decor)
            }
        } catch (t: Throwable) {
            DxLog.w(LUMEN_TAG, "safeApply error: ${t.message}")
        }
    }

    private fun tintWindow(act: Activity, cls: String, decor: ViewGroup) {
        try {
            val w = act.window ?: return
            val vis = decor.systemUiVisibility
            decor.systemUiVisibility = vis or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            w.setBackgroundDrawable(ColorDrawable(C_BG))
            if (cls.contains("LauncherUI") || cls.contains("Chatting")) {
                attachGlass(act, decor, if (cls.contains("Chatting")) 0x1207C160 else 0x0F07C160)
            }
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val lp = w.attributes
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                try {
                    val f = WindowManager.LayoutParams::class.java.getField("blurBehindRadius")
                    f.setInt(lp, 60)
                } catch (_: Throwable) {}
                w.attributes = lp
            }
        } catch (t: Throwable) {
            DxLog.w(LUMEN_TAG, "tintWindow: ${t.message}")
        }
    }

    /** 毛玻璃层：只插一次（tag 去重） */
    private fun attachGlass(act: Activity, decor: ViewGroup, tint: Int) {
        try {
            if (decor.findViewWithTag<View>(TAG_GLASS) != null) return
            val glass = LumenGlassView(act, tint)
            glass.tag = TAG_GLASS
            glass.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            decor.addView(glass, 0)
        } catch (t: Throwable) {
            DxLog.w(LUMEN_TAG, "attachGlass: ${t.message}")
        }
    }

    /** 主界面：26dp 圆角白面板 + 左侧 74dp 侧栏 */
    private fun applyLauncher(act: Activity, decor: ViewGroup) {
        try {
            val content = decor.findViewById<ViewGroup>(android.R.id.content) ?: return
            val root = content.getChildAt(0) as? ViewGroup ?: return
            if (root.getTag(TAG_ROOT_LAUNCHER) == true) return
            root.setTag(TAG_ROOT_LAUNCHER, true)

            val gd = GradientDrawable()
            gd.setColor(C_WHITE)
            gd.cornerRadius = dp(root, R_PANEL_DP).toFloat()
            root.background = gd
            root.clipToOutline = true
            when (val lp = root.layoutParams) {
                is FrameLayout.LayoutParams -> {
                    lp.leftMargin = dp(root, RAIL_WIDTH_DP)
                    lp.rightMargin = dp(root, SIDE_INSET_DP)
                    lp.topMargin = dp(root, TOP_INSET_DP)
                    lp.bottomMargin = dp(root, SIDE_INSET_DP)
                    root.layoutParams = lp
                }
                is LinearLayout.LayoutParams -> {
                    lp.leftMargin = dp(root, RAIL_WIDTH_DP)
                    lp.rightMargin = dp(root, SIDE_INSET_DP)
                    root.layoutParams = lp
                }
            }
            val rail = LumenSideRail(act)
            rail.tag = "welumen.rail"
            val rlp = FrameLayout.LayoutParams(dp(rail, RAIL_WIDTH_DP), ViewGroup.LayoutParams.MATCH_PARENT)
            rlp.gravity = Gravity.START
            decor.addView(rail, rlp)
            DxLog.i(LUMEN_TAG, "launcher theme applied: ${act.javaClass.name}")
        } catch (t: Throwable) {
            DxLog.w(LUMEN_TAG, "applyLauncher: ${t.message}")
        }
    }

    private fun applyChat(act: Activity, decor: ViewGroup) {
        try {
            val content = decor.findViewById<ViewGroup>(android.R.id.content) ?: return
            val root = content.getChildAt(0) as? ViewGroup ?: return
            if (root.getTag(TAG_ROOT_CHAT) == true) return
            root.setTag(TAG_ROOT_CHAT, true)
            val gd = GradientDrawable()
            gd.setColor(C_WHITE)
            gd.cornerRadius = dp(root, R_PANEL_DP).toFloat()
            root.background = gd
            root.clipToOutline = true
            restyleInputs(decor)
        } catch (t: Throwable) {
            DxLog.w(LUMEN_TAG, "applyChat: ${t.message}")
        }
    }

    private fun restyleInputs(decor: ViewGroup) {
        try {
            walk(decor) { v ->
                when (v) {
                    is android.widget.EditText -> {
                        val g = GradientDrawable()
                        g.setColor(C_LAYER)
                        g.cornerRadius = dp(v, 9).toFloat()
                        v.background = g
                        v.setHintTextColor(C_TXT_3)
                        v.setTextColor(C_TXT_1)
                    }
                    is android.widget.Button -> {
                        val t = v.text?.toString() ?: ""
                        if (t.contains("发送") || t.contains("send")) {
                            val g = GradientDrawable(
                                GradientDrawable.Orientation.TL_BR,
                                intArrayOf(C_GREEN_HI, C_GREEN, C_GREEN_LO))
                            g.cornerRadius = dp(v, 9).toFloat()
                            v.background = g
                            v.setTextColor(C_WHITE)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            DxLog.w(LUMEN_TAG, "restyleInputs: ${t.message}")
        }
    }

    private fun walk(root: ViewGroup, f: (View) -> Unit) {
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i)
            f(c)
            if (c is ViewGroup) walk(c, f)
        }
    }

    private fun resetActivity(act: Activity) {
        try {
            val decor = act.window?.decorView as? ViewGroup ?: return
            val content = decor.findViewById<ViewGroup>(android.R.id.content) ?: return
            val root = content.getChildAt(0) as? ViewGroup
            root?.setTag(TAG_ROOT_LAUNCHER, null)
            root?.setTag(TAG_ROOT_CHAT, null)
            val rail = decor.findViewWithTag<View>("welumen.rail")
            if (rail != null) {
                (rail.parent as? ViewGroup)?.removeView(rail)
            }
        } catch (_: Throwable) {}
    }
}

/** 极简自绘毛玻璃层：绿色径向微光（#07C160 12%） */
private class LumenGlassView(ctx: Activity, private val tint: Int) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
    }

    override fun onDraw(cv: Canvas) {
        try {
            cv.drawColor(C_BG)
            val w = width.toFloat()
            val h = height.toFloat()
            val r = Math.max(w, h) * 0.55f
            p.shader = RadialGradient(w * 0.18f, h * 0.14f, r,
                intArrayOf(tint, 0), null, Shader.TileMode.CLAMP)
            cv.drawCircle(w * 0.18f, h * 0.14f, r, p)
            p.shader = null
        } catch (_: Throwable) {}
    }
}

/** 极简侧栏：74dp 白底圆角 + 渐变绿 logo + 四项导航 + 高亮条 */
private class LumenSideRail(ctx: Activity) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labels = arrayOf("聊天", "通讯录", "发现", "我")
    private var sel = 0

    private val d: Float get() = resources.displayMetrics.density

    init {
        setWillNotDraw(false)
        isClickable = true
        txt.textSize = 14.5f * d
    }

    override fun onDraw(cv: Canvas) {
        try {
            val w = width.toFloat()
            val h = height.toFloat()
            val pad = 9f * d
            val top = 52f * d
            val logo = 34f * d
            val itemH = 48f * d

            // 白底圆角
            p.shader = null
            p.color = C_WHITE
            cv.drawRoundRect(RectF(0f, 0f, w, h), 26f * d, 26f * d, p)

            // 渐变绿 logo（用两段纯色近似）
            p.color = C_GREEN
            cv.drawRoundRect(RectF(pad + 6f * d, top, pad + 6f * d + logo, top + logo),
                11f * d, 11f * d, p)

            // 高亮条
            val listTop = top + logo + 12f * d
            p.color = 0x12000000
            cv.drawRoundRect(RectF(0f, listTop + sel * itemH, w, listTop + (sel + 1) * itemH),
                15f * d, 15f * d, p)

            // 文字
            p.color = C_TXT_1
            txt.color = C_TXT_1
            for (i in labels.indices) {
                val ty = listTop + i * itemH + itemH * 0.65f
                cv.drawText(labels[i], pad + 4f * d, ty, txt)
            }
            p.color = C_GREEN
            cv.drawRoundRect(RectF(0f, listTop + sel * itemH + 12f * d, 3.5f * d, listTop + (sel + 1) * itemH - 12f * d),
                2f * d, 2f * d, p)
        } catch (_: Throwable) {}
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_UP) {
            try {
                val d = resources.displayMetrics.density
                val listTop = 52f * d + 34f * d + 12f * d
                val itemH = 48f * d
                val idx = ((e.y - listTop) / itemH).toInt().coerceIn(0, labels.size - 1)
                if (idx != sel) {
                    sel = idx
                    invalidate()
                    val act = context as? Activity
                    if (act != null) {
                        val decor = act.window?.decorView as? ViewGroup
                        val pager = decor?.let { findPager(it) }
                        if (pager != null) {
                            pager.javaClass.getMethod("setCurrentItem",
                                Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                                .invoke(pager, idx, true)
                        } else {
                            // 兜底：找原始底部 tab 的对应项 performClick
                            val tab = decor?.let { findNativeTab(it) }
                            if (tab != null && idx < tab.childCount) tab.getChildAt(idx)?.performClick()
                        }
                    }
                }
            } catch (_: Throwable) {}
        }
        return true
    }

    private fun findPager(v: ViewGroup): ViewGroup? {
        if (v.javaClass.name.contains("ViewPager")) return v
        for (i in 0 until v.childCount) {
            val c = v.getChildAt(i) as? ViewGroup ?: continue
            val f = findPager(c)
            if (f != null) return f
        }
        return null
    }

    private fun findNativeTab(root: ViewGroup): ViewGroup? {
        // LauncherUIBottomTabView 的唯一子 View 才是真正装 4 个 tab 的那一行（8.0.81）
        var found: ViewGroup? = null
        fun walk(v: ViewGroup) {
            if (found != null) return
            if (v.javaClass.name.contains("LauncherUIBottomTabView")) {
                val row = v.getChildAt(0) as? ViewGroup
                found = row ?: v
                return
            }
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) as? ViewGroup ?: continue
                walk(c)
            }
        }
        walk(root)
        return found
    }
}
