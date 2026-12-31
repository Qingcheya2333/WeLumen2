package com.example.dx.feature.lumen

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.view.ViewTreeObserver
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.feature.globalBg.WeChatRealDataProvider
import com.example.dx.infra.DxActivityLifecycleHub
import com.example.dx.infra.DxLog
import java.util.Collections
import java.util.WeakHashMap

private const val TAG = "LumenTheme"

/**
 * Lumen 主题 —— 按 design-ref.html 1:1 还原：
 *  - 全局底色 F7F8FA，浅色状态栏
 *  - 主界面 LauncherUI：左侧 74dp 侧栏（LumenSideRailView 全自绘）+ 右侧 26dp 圆角白面板
 *  - 聊天页：毛玻璃层 + 绿色径向微光 + 气泡 13dp 圆角 + 输入框/发送按钮样式
 *  - 会话列表行：头像 42dp 圆角 12dp，名字 14sp 650，预览 12.5sp，时间 11sp，未读角标 FA5151
 *
 * 关键点（来自 DX 的经验）：
 *  - 8.0.80 的 LauncherUI 布局树：DecorView → LinearLayout → FrameLayout(android.R.id.content)
 *    → 根布局（FrameLayout，含顶栏/ViewPager/底部 LauncherUIBottomTabView）
 *  - LauncherUIBottomTabView 是 ViewPager 同层兄弟，不是 ControlBar
 *  - 侧栏要 overlay 在 DecorView 上，而不是改 content 的 margin（改 margin 会触发线性布局重排导致崩溃）
 */
class LumenThemeFeature : BaseDxFeature() {
    override val key = "lumen_theme"
    override val displayName = "Lumen 浅色毛玻璃"
    override val description = "F7F8FA 浅色主题：左侧 74dp 侧栏 + 26dp 圆角白面板 + 绿色径向微光 + 气泡圆角 + 渐变按钮"
    override val riskNote = "与点线 UI 同时开启时可能叠加冲突，建议二选一"

    companion object {
        private val tracked = Collections.synchronizedSet(
            Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
        )
        @Volatile private var installed = false
        private val main = Handler(Looper.getMainLooper())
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
                    val decor = act.window?.decorView as? ViewGroup
                    if (decor != null) {
                        decor.post { applyToActivity(act, decor, ctx) }
                    }
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "onResume: ${t.message}")
            }
        }
        DxActivityLifecycleHub.registerOnDestroy("lumen-theme.on-destroy") { act ->
            tracked.remove(act)
        }
        DxLog.i(TAG, "LumenTheme hooks installed")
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
                act.runOnUiThread { resetActivity(act) }
            }
        }
        tracked.clear()
    }

    private fun dp(v: View, value: Float): Int = Math.round(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, v.resources.displayMetrics)
    )

    private fun dp(act: Activity, value: Float): Int = Math.round(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, act.resources.displayMetrics)
    )

    // ------------------------------------------------------------------
    // 入口：Activity resume 后 200ms 再动手（等微信自己的布局完成）
    // ------------------------------------------------------------------
    private fun applyToActivity(act: Activity, decor: ViewGroup, ctx: FeatureContext) {
        if (act.isFinishing || act.isDestroyed) return
        val cls = act.javaClass.name
        val isLauncher = cls.contains("LauncherUI")
        val isChat = cls.contains("Chatting")

        tintWindow(act, decor, isChat)

        if (isLauncher) {
            // 延迟等微信第一次 layout 完成（避免在 0 宽高时改布局）
            decor.postDelayed({
                try {
                    if (!act.isFinishing) applyLauncher(act, decor, ctx)
                } catch (t: Throwable) { DxLog.w(TAG, "applyLauncher: ${t.message}") }
            }, 220)
        } else if (isChat) {
            decor.postDelayed({
                try {
                    if (!act.isFinishing) applyChat(act, decor)
                } catch (t: Throwable) { DxLog.w(TAG, "applyChat: ${t.message}") }
            }, 120)
        } else {
            restyleInputs(decor)
        }
    }

    private fun tintWindow(act: Activity, decor: ViewGroup, isChat: Boolean) {
        try {
            val w = act.window ?: return
            val vis = decor.systemUiVisibility
            decor.systemUiVisibility = vis or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            w.setBackgroundDrawable(ColorDrawable(LumenTheme.BG))
            if (isChat) attachGlass(act, decor)
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val lp = w.attributes
                lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                try {
                    val f = WindowManager.LayoutParams::class.java.getField("blurBehindRadius")
                    f.setInt(lp, 60)
                } catch (_: Throwable) {}
                w.attributes = lp
            }
        } catch (t: Throwable) { DxLog.w(TAG, "tintWindow: ${t.message}") }
    }

    private fun attachGlass(act: Activity, decor: ViewGroup) {
        try {
            if (decor.findViewWithTag<View>(LumenTheme.TAG_GLASS) != null) return
            val glass = LumenGlassView(act)
            glass.tag = LumenTheme.TAG_GLASS
            glass.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            decor.addView(glass, 0)
        } catch (t: Throwable) { DxLog.w(TAG, "attachGlass: ${t.message}") }
    }

    // ------------------------------------------------------------------
    // 主界面：侧栏 + 圆角面板
    // ------------------------------------------------------------------

    private fun applyLauncher(act: Activity, decor: ViewGroup, ctx: FeatureContext) {
        if (decor.findViewWithTag<View>(LumenTheme.TAG_RAIL) != null) return

        // 1. 面板圆角：把 LauncherUI 的根内容区套上 26dp 圆角白底 + clip
        val content = decor.findViewById<ViewGroup>(android.R.id.content) ?: return
        val root = content.getChildAt(0) as? ViewGroup
        if (root != null) {
            val gd = GradientDrawable()
            gd.setColor(LumenTheme.WHITE)
            gd.cornerRadius = LumenTheme.PANEL_RADIUS * density(act)
            root.background = gd
            root.clipToOutline = true
        }

        // 2. 侧栏：overlay 在 DecorView 上，用 paddingTop 避开状态栏
        val statusBar = statusBarHeight(act)
        val topInset = statusBar + dp(act, 8f)
        val sideInset = dp(act, 10f)
        val bottomInset = dp(act, 12f)

        val rail = LumenSideRailView(
            act,
            labels = arrayOf("聊天", "通讯录", "发现", "我"),
            badges = arrayOf(unreadTotal(), 0, 0, 0),
            onClick = { idx -> switchTab(act, decor, idx) },
            meName = "微信用户",
            meId = ""
        )
        rail.tag = LumenTheme.TAG_RAIL

        // 用 FrameLayout 包住 rail 以便留白（top 避状态栏，left 10dp）
        val wrap = FrameLayout(act)
        wrap.tag = LumenTheme.TAG_RAIL
        wrap.setPadding(sideInset, topInset, 0, bottomInset)
        wrap.addView(rail, FrameLayout.LayoutParams(
            dp(act, LumenTheme.RAIL_W.toFloat()), ViewGroup.LayoutParams.MATCH_PARENT))

        val lp = FrameLayout.LayoutParams(
            dp(act, LumenTheme.RAIL_W.toFloat() + 10f),
            ViewGroup.LayoutParams.MATCH_PARENT)
        lp.gravity = Gravity.START
        decor.addView(wrap, lp)

        // 3. 内容区避让：给 content 祖孙加 paddingLeft = railW + gap，不 overflow
        val railOffset = dp(act, LumenTheme.RAIL_W.toFloat() + 10f + LumenTheme.PANEL_GAP)
        applyContentInset(root, railOffset, topInset, sideInset, bottomInset, act)

        // 4. 监听视图树变化（列表滚动、新消息、切页），保持侧栏角标实时
        installPreDraw(decor, rail, act, ctx)
        DxLog.i(TAG, "launcher themed: rail=74dp role=left-panel radius=26dp offset=$railOffset")
    }

    private fun applyContentInset(
        root: ViewGroup?,
        left: Int, top: Int, right: Int, bottom: Int,
        act: Activity
    ) {
        if (root == null) return
        val lp = root.layoutParams
        try {
            if (lp is FrameLayout.LayoutParams) {
                lp.leftMargin = left
                lp.topMargin = top
                lp.rightMargin = right
                lp.bottomMargin = bottom
                root.layoutParams = lp
            } else if (lp is LinearLayout.LayoutParams) {
                lp.leftMargin = left
                lp.topMargin = top
                lp.rightMargin = right
                lp.bottomMargin = bottom
                root.layoutParams = lp
            }
        } catch (_: Throwable) {}
    }

    private fun switchTab(act: Activity, decor: ViewGroup, idx: Int) {
        try {
            // 优先 ViewPager.setCurrentItem（DX 已验证，8.0.80 可用）
            val pager = findViewPager(decor)
            if (pager != null) {
                val m = pager.javaClass.getMethod("setCurrentItem",
                    Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                m.invoke(pager, idx, true)
                return
            }
            // 兜底：找 LauncherUIBottomTabView 的 tab 行 performClick
            val tabRow = findNativeTabRow(decor)
            if (tabRow != null && idx < tabRow.childCount) {
                tabRow.getChildAt(idx)?.performClick()
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "switchTab($idx): ${t.message}")
        }
    }

    private fun findViewPager(v: ViewGroup): ViewGroup? {
        if (v.javaClass.name.contains("ViewPager")) return v
        for (i in 0 until v.childCount) {
            val c = v.getChildAt(i) as? ViewGroup ?: continue
            if (c.visibility != View.VISIBLE) continue
            val f = findViewPager(c)
            if (f != null) return f
        }
        return null
    }

    private fun findNativeTabRow(root: ViewGroup): ViewGroup? {
        var found: ViewGroup? = null
        fun walk(v: ViewGroup) {
            if (found != null) return
            if (v.javaClass.name.contains("LauncherUIBottomTabView")) {
                // 8.0.80：LauncherUIBottomTabView 只有 1 个子 View（Tab 行）
                found = v.getChildAt(0) as? ViewGroup ?: v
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

    private fun unreadTotal(): Int = 0   // 真实未读后续从列表行统计

    // ------------------------------------------------------------------
    // PreDraw 监听：滚动/刷新时同步角标 + 样式重应用
    // ------------------------------------------------------------------
    private fun installPreDraw(decor: ViewGroup, rail: LumenSideRailView, act: Activity, ctx: FeatureContext) {
        if (decor.getTag(LumenTheme.TAG_PREDRAW) == true) return
        decor.setTag(LumenTheme.TAG_PREDRAW, true)
        decor.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            private var lastTick = 0L
            override fun onPreDraw(): Boolean {
                try {
                    val now = System.currentTimeMillis()
                    if (now - lastTick < 400) return true
                    lastTick = now
                    // 刷新侧栏角标：从会话列表未读统计
                    val total = countUnread(decor)
                    rail.setBadge(0, total)
                } catch (_: Throwable) {}
                return true
            }
        })
    }

    private fun countUnread(root: ViewGroup): Int {
        var total = 0
        walk(root) { v ->
            if (v is android.widget.TextView && v.visibility == View.VISIBLE) {
                val t = v.text?.toString()?.trim() ?: ""
                if (t.length in 1..4 && t.all { it.isDigit() } && v.textSize < dp(v, 11f)) {
                    total += t.toIntOrNull() ?: 0
                }
            }
        }
        return total
    }

    // ------------------------------------------------------------------
    // 聊天页：绿色径向微光 + 气泡样式 + 输入区
    // ------------------------------------------------------------------
    private fun applyChat(act: Activity, decor: ViewGroup) {
        if (decor.getTag(LumenTheme.TAG_BUBBLE_STYLED) == true) return
        decor.setTag(LumenTheme.TAG_BUBBLE_STYLED, true)
        // 气泡样式：按结构识别（ChattingItem 祖先 / 屏幕左右）
        walk(decor) { v ->
            if (v is android.widget.TextView) styleBubble(v)
            if (v is ImageView) styleAvatar(v)
        }
        restyleInputs(decor)
    }

    private fun styleBubble(tv: android.widget.TextView) {
        // 只处理消息气泡：父链上有 ChattingItem
        var p: android.view.ViewParent? = tv.parent
        var hit = false
        var guard = 0
        while (p != null && guard++ < 32) {
            if (p.javaClass.name.contains("ChattingItem")) { hit = true; break }
            p = p.parent
        }
        if (!hit) return
        val cs = tv.text
        if (cs.isNullOrEmpty()) return
        val loc = IntArray(2)
        tv.getLocationOnScreen(loc)
        val screenW = tv.resources.displayMetrics.widthPixels
        val mine = loc[0] > screenW / 2
        val gd = GradientDrawable()
        gd.setColor(if (mine) LumenTheme.BUBBLE_ME else LumenTheme.WHITE)
        gd.cornerRadius = dp(tv, LumenTheme.BUBBLE_RADIUS.toFloat()).toFloat()
        if (mine) {
            gd.setCornerRadii(floatArrayOf(
                dp(tv, 13f).toFloat(), dp(tv, 13f).toFloat(),
                dp(tv, 4f).toFloat(), dp(tv, 4f).toFloat(),
                dp(tv, 13f).toFloat(), dp(tv, 13f).toFloat(),
                dp(tv, 13f).toFloat(), dp(tv, 13f).toFloat()))
        }
        tv.background = gd
        tv.setTextColor(LumenTheme.TXT)
    }

    private fun styleAvatar(iv: ImageView) {
        // 头像：尺寸 36~64dp 正方形
        val sz = iv.layoutParams?.width ?: 0
        if (sz == 0 || sz != iv.layoutParams?.height) return
        if (sz < dp(iv, 36f) || sz > dp(iv, 64f)) return
        // 只改圆角：用 clipToOutline + Outline round rect（RoundedBitmapDrawable 是 androidx，不用）
        val dpR = dp(iv, LumenTheme.AVATAR_LIST_RADIUS.toFloat()).toFloat()
        iv.clipToOutline = true
        iv.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, dpR)
            }
        }
    }

    private fun restyleInputs(decor: ViewGroup) {
        walk(decor) { v ->
            when (v) {
                is EditText -> {
                    val g = GradientDrawable()
                    g.setColor(LumenTheme.LAYER_2)
                    g.cornerRadius = dp(v, 9f).toFloat()
                    v.background = g
                    v.setHintTextColor(LumenTheme.TXT_3)
                    v.setTextColor(LumenTheme.TXT)
                }
                is Button -> {
                    val t = v.text?.toString() ?: ""
                    if (t.contains("发送") || t.contains("send")) {
                        val g = GradientDrawable(
                            GradientDrawable.Orientation.TL_BR,
                            intArrayOf(LumenTheme.GREEN_HI, LumenTheme.GREEN, LumenTheme.GREEN_LO))
                        g.cornerRadius = dp(v, 9f).toFloat()
                        v.background = g
                        v.setTextColor(Color.WHITE)
                        v.setTypeface(Typeface.DEFAULT_BOLD)
                    }
                }
            }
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
            val rail = decor.findViewWithTag<View>(LumenTheme.TAG_RAIL)
            if (rail != null) (rail.parent as? ViewGroup)?.removeView(rail)
            decor.setTag(LumenTheme.TAG_PREDRAW, null)
        } catch (_: Throwable) {}
    }

    private fun density(act: Activity): Float = act.resources.displayMetrics.density

    private fun statusBarHeight(act: Activity): Int {
        val res = act.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else dp(act, 24f)
    }
}

/** 毛玻璃层：绿色径向微光（设计稿 body::before 的三层径向渐变） */
private class LumenGlassView(ctx: android.content.Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    init { setWillNotDraw(false) }
    override fun onDraw(cv: Canvas) {
        try {
            cv.drawColor(LumenTheme.BG)
            val w = width.toFloat(); val h = height.toFloat()
            val mx = maxOf(w, h)
            // 设计稿：34% 30% at 18% 14% rgba(7,193,96,.12) / 30% 26% at 86% 22% rgba(139,108,255,.08)
            //         / 36% 32% at 62% 96% rgba(7,140,96,.06)
            drawRadial(cv, w * 0.18f, h * 0.14f, mx * 0.55f, 0x1F07C160)
            drawRadial(cv, w * 0.86f, h * 0.22f, mx * 0.45f, 0x148B6CFF)
            drawRadial(cv, w * 0.62f, h * 0.96f, mx * 0.55f, 0x0F078C60)
        } catch (_: Throwable) {}
    }
    private fun drawRadial(cv: Canvas, cx: Float, cy: Float, r: Float, color: Int) {
        p.shader = RadialGradient(cx, cy, r, intArrayOf(color, 0), null, Shader.TileMode.CLAMP)
        cv.drawCircle(cx, cy, r, p)
        p.shader = null
    }
}
