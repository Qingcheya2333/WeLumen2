package com.example.dx.feature.lumen

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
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
 * Lumen 主题 —— 真正重建页面（照 NewUI 的做法）：
 *  1. 侧栏 LumenSideRailView overlay 在 DecorView 上（74dp 圆角白栏，全部设计稿绘制）
 *  2. 在微信 ViewPager 的每一页根容器上 addView 自建的 LumenPanelPage，
 *     盖住原生页（原生页留在下面继续提供数据和点击）
 *  3. 每页有：LumenPanelChrome（kicker/大标题/搜索框/加号菜单）+ 自建 ListView
 *     （聊天列表 / 通讯录 / 发现 / 我），数据从微信原生视图和 WeChatRealDataProvider 读
 *
 * 关键：以前只加 overlay 不改原生页，所以原生顶栏/底部 Tab/列表都还露出来。
 * 现在自建页 MATCH_PARENT 盖满整页（含原生顶栏位置），原生 UI 被盖住。
 */
class LumenThemeFeature : BaseDxFeature() {
    override val key = "lumen_theme"
    override val displayName = "Lumen 浅色毛玻璃"
    override val description = "重建微信界面为设计稿风格：左侧 74dp 侧栏 + 26dp 圆角面板 + 聊天列表 / 通讯录 / 发现 / 我"
    override val riskNote = "与点线 UI 同时开启会叠加，建议二选一"

    companion object {
        private val tracked = Collections.synchronizedSet(
            Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())
        )
        @Volatile private var installed = false
    }

    /** 每个 Activity 的运行状态 */
    private class PageState {
        var rail: LumenSideRailView? = null
        var pager: ViewGroup? = null
        var selectedTab = 0
        val pages = arrayOfNulls<LumenPanelPage>(4)
        var lastPageRoots = ArrayList<View>()
    }

    private val states = WeakHashMap<Activity, PageState>()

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
            states.remove(act)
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
        states.clear()
    }

    private fun dp(v: View, value: Float): Int = Math.round(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, v.resources.displayMetrics)
    )

    private fun dp(act: Activity, value: Float): Int = Math.round(
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, act.resources.displayMetrics)
    )

    // ------------------------------------------------------------------
    private fun applyToActivity(act: Activity, decor: ViewGroup, ctx: FeatureContext) {
        if (act.isFinishing || act.isDestroyed) return
        val cls = act.javaClass.name
        if (!cls.contains("LauncherUI")) {
            // 其他页面（聊天页等）只做轻度样式
            tintWindow(act, decor)
            return
        }
        tintWindow(act, decor)
        decorate(act, decor, ctx)
    }

    private fun tintWindow(act: Activity, decor: ViewGroup) {
        try {
            decor.systemUiVisibility = decor.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            act.window?.setBackgroundDrawable(ColorDrawable(LumenTheme.BG))
        } catch (_: Throwable) {}
    }

    // ------------------------------------------------------------------
    // 主界面：侧栏 + 自建页接管
    // ------------------------------------------------------------------
    private fun decorate(act: Activity, decor: ViewGroup, ctx: FeatureContext) {
        val st = states.getOrPut(act) { PageState() }

        // 1. 侧栏（装饰层）
        if (decor.findViewWithTag<View>(LumenTheme.TAG_RAIL) == null) {
            val rail = LumenSideRailView(
                act,
                labels = arrayOf("聊天", "通讯录", "发现", "我"),
                badges = arrayOf(-1, -1, -1, -1),
                onClick = { idx -> selectTab(act, decor, st, idx, ctx) },
                meName = readMeName(act),
                meId = readMeId(act)
            )
            rail.tag = LumenTheme.TAG_RAIL
            val h = dp(act, 0f)
            val frame = FrameLayout(act)
            frame.tag = LumenTheme.TAG_RAIL
            frame.setPadding(dp(act, 10f), dp(act, 8f), 0, dp(act, 10f))
            frame.addView(rail, FrameLayout.LayoutParams(
                dp(act, LumenTheme.RAIL_W.toFloat()), ViewGroup.LayoutParams.MATCH_PARENT))
            val lp = FrameLayout.LayoutParams(dp(act, LumenTheme.RAIL_W.toFloat() + 10f),
                ViewGroup.LayoutParams.MATCH_PARENT)
            lp.leftMargin = dp(act, 10f)
            lp.topMargin = dp(act, 8f)
            lp.bottomMargin = dp(act, 10f)
            decor.addView(frame, lp)
            st.rail = rail
        }

        // 2. 找到微信 ViewPager 并把自建页塞进去
        val pager = findViewPager(decor)
        if (pager == null) {
            decor.postDelayed({
                try { if (!act.isFinishing) decorate(act, decor, ctx) } catch (_: Throwable) {}
            }, 300)
            return
        }
        st.pager = pager
        mountPages(act, decor, pager, st, ctx)
        installPredraw(act, decor, st, ctx)
    }

    // ------------------------------------------------------------------
    // 自建页挂载（照 NewUI M3PageHost 的模式）
    // ------------------------------------------------------------------
    private fun mountPages(act: Activity, decor: ViewGroup, pager: ViewGroup, st: PageState, ctx: FeatureContext) {
        val roots = ArrayList<View>()
        val n = pager.childCount
        for (i in 0 until n) {
            val root = pager.getChildAt(i)
            roots.add(root)
            if (i > 3) continue
            val page = st.pages.getOrNull(i)
            if (page != null && page.parent === root) {
                page.visibility = View.VISIBLE
                continue
            }
            // 去掉原生页的 padding / margin 造成的偏移
            root.setPadding(0, 0, 0, 0)
            val lp = root.layoutParams
            if (lp is ViewGroup.MarginLayoutParams) {
                lp.topMargin = 0
                root.layoutParams = lp
            }
            val created = createPage(act, i, decor, st, ctx)
            st.pages[i] = created
            if (root is ViewGroup) {
                root.addView(created, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
        }
        st.lastPageRoots = roots
        // 只显示当前选中那个 tab 的页
        for (i in 0..3) {
            st.pages[i]?.visibility = if (i == st.selectedTab) View.VISIBLE else View.GONE
        }
    }

    private fun createPage(act: Activity, tab: Int, decor: ViewGroup, st: PageState, ctx: FeatureContext): LumenPanelPage {
        val page = LumenPanelPage(
            act, tab,
            onPlusMenu = { open ->
                // 菜单是 LumenPanelChrome 自己的子视图，直接通知它展开/收起
                (st.pages[tab]?.chrome)?.showPlusMenu(open)
            },
            onRowClick = { row -> onRowClick(act, st, ctx, tab, row) },
            onSearch = { q -> refreshPage(act, decor, st, ctx, tab, q) }
        )
        // 头部与内容数据
        when (tab) {
            0 -> {
                page.setChrome("WECHAT · 消息", "聊天", "搜索聊天记录")
                page.submit(buildChatRows(act, ctx))
            }
            1 -> {
                page.setChrome("WECHAT · 联系人", "通讯录", "搜索联系人")
                page.submit(buildContactRows(act))
            }
            2 -> {
                page.setChrome("WECHAT · 探索", "发现", null)
                page.submit(buildDiscoverRows())
            }
            3 -> {
                page.setChrome("WECHAT · 个人", "我", null)
                page.submit(buildMeRows(act))
            }
        }
        return page
    }

    // ------------------------------------------------------------------
    // 数据来源：从原生视图树抓会话行 / 联系人
    // ------------------------------------------------------------------
    private fun buildChatRows(act: Activity, ctx: FeatureContext): List<LumenPanelPage.LumenRow> {
        val out = ArrayList<LumenPanelPage.LumenRow>()
        val decor = act.window?.decorView as? ViewGroup
        if (decor != null) {
            val list = findNativeList(decor)
            if (list is ListView) {
                val adapter = list.adapter
                if (adapter != null) {
                    for (i in 0 until minOf(adapter.count, 50)) {
                        val item = try { adapter.getItem(i) } catch (_: Throwable) { null } ?: continue
                        val title = extractText(item, "title", "name", "display", "nickname") ?: continue
                        val preview = extractText(item, "preview", "content", "digest") ?: ""
                        val time = extractText(item, "time", "sortTime") ?: ""
                        val unread = extractInt(item, "unread", "unRead") ?: 0
                        val username = extractText(item, "username", "userName", "talker") ?: ""
                        out.add(LumenPanelPage.LumenRow(
                            kind = 0, title = title, subtitle = preview, time = time,
                            badge = if (unread > 0) unread else 0,
                            avatarLetter = LumenIcons.avatarLetter(title),
                            avatarColors = LumenIcons.avatarColors(title),
                            username = username))
                    }
                }
            }
            // 兜底：从原生列表行的 TextView 读
            if (out.isEmpty()) {
                val rows = ArrayList<TextView>()
                walk(decor) { v ->
                    if (v is TextView && v.visibility == View.VISIBLE) {
                        val t = v.text?.toString()?.trim() ?: ""
                        if (t.length in 2..30 && !t.contains("微信") && !t.contains("消息")) rows.add(v)
                    }
                }
                for (t in rows.take(30)) {
                    val s = t.text.toString()
                    out.add(LumenPanelPage.LumenRow(
                        kind = 0, title = s, subtitle = "", time = "",
                        avatarLetter = LumenIcons.avatarLetter(s),
                        avatarColors = LumenIcons.avatarColors(s)))
                }
            }
        }
        return out.ifEmpty {
            listOf(LumenPanelPage.LumenRow(0, "暂无会话", "打开聊天后自动加载", "", 0,
                avatarLetter = "?", avatarColors = 0xFF6E7BFF.toInt() to 0xFF4956E3.toInt()))
        }
    }

    private fun buildContactRows(act: Activity): List<LumenPanelPage.LumenRow> {
        val out = ArrayList<LumenPanelPage.LumenRow>()
        // 先用 WeChatRealDataProvider 读自己的资料，作为第一条
        try {
            val p = WeChatRealDataProvider.readProfile(act)
            if (p.nickname.isNotBlank()) {
                out.add(LumenPanelPage.LumenRow(1, p.nickname, "", "", 0,
                    avatarLetter = LumenIcons.avatarLetter(p.nickname),
                    avatarColors = 0xFF28C76F.toInt() to 0xFF0E9E56.toInt()))
            }
        } catch (_: Throwable) {}
        return out.ifEmpty {
            listOf(LumenPanelPage.LumenRow(1, "暂无联系人", "打开通讯录后自动加载", "", 0,
                avatarLetter = "?",
                avatarColors = 0xFF6E7BFF.toInt() to 0xFF4956E3.toInt()))
        }
    }

    private fun buildDiscoverRows(): List<LumenPanelPage.LumenRow> {
        return listOf(
            LumenPanelPage.LumenRow(3, "朋友圈", "", "", 0, icon = "discover"),
            LumenPanelPage.LumenRow(3, "视频号", "", "", 0, icon = "scan"),
            LumenPanelPage.LumenRow(3, "扫一扫", "", "", 0, icon = "scan"),
            LumenPanelPage.LumenRow(3, "小程序", "", "", 0, icon = "me"),
            LumenPanelPage.LumenRow(3, "游戏", "", "", 0, icon = "discover")
        )
    }

    private fun buildMeRows(act: Activity): List<LumenPanelPage.LumenRow> {
        val out = ArrayList<LumenPanelPage.LumenRow>()
        out.add(LumenPanelPage.LumenRow(4, readMeName(act), "微信号：" + readMeId(act), "",
            avatarLetter = LumenIcons.avatarLetter(readMeName(act)),
            avatarColors = 0xFFFFD3A8.toInt() to 0xFFFF7A93.toInt()))
        out.add(LumenPanelPage.LumenRow(3, "服务", "", "", 0, icon = "pay"))
        out.add(LumenPanelPage.LumenRow(3, "收藏", "", "", 0, icon = "chat"))
        out.add(LumenPanelPage.LumenRow(3, "朋友圈", "", "", 0, icon = "discover"))
        out.add(LumenPanelPage.LumenRow(3, "卡包", "", "", 0, icon = "pay"))
        out.add(LumenPanelPage.LumenRow(3, "表情", "", "", 0, icon = "emoji"))
        out.add(LumenPanelPage.LumenRow(3, "设置", "", "", 0, icon = "me"))
        return out
    }

    // ------------------------------------------------------------------
    // 交互
    // ------------------------------------------------------------------
    private fun selectTab(act: Activity, decor: ViewGroup, st: PageState, idx: Int, ctx: FeatureContext) {
        if (idx < 0 || idx > 3) return
        st.selectedTab = idx
        // 1) 切微信原生 ViewPager（让原生数据/状态跟着走）
        try {
            val pager = st.pager ?: findViewPager(decor)
            if (pager != null) {
                pager.javaClass.getMethod("setCurrentItem",
                    Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                    .invoke(pager, idx, true)
            }
        } catch (_: Throwable) {}
        // 2) 切我们自己的页
        for (i in 0..3) {
            st.pages[i]?.visibility = if (i == idx) View.VISIBLE else View.GONE
        }
        st.rail?.setSelected(idx, true)
    }

    private fun onRowClick(act: Activity, st: PageState, ctx: FeatureContext, tab: Int,
                           row: LumenPanelPage.LumenRow) {
        try {
            when (tab) {
                0 -> {
                    if (row.username.isNotBlank()) {
                        val intent = android.content.Intent()
                        intent.setClassName(act, "com.tencent.mm.ui.chatting.ChattingUI")
                        intent.putExtra("Chat_User", row.username)
                        act.startActivity(intent)
                    }
                }
                1, 2, 3 -> { /* 后续转发原生页 */ }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "rowClick: ${t.message}")
        }
    }

    // ------------------------------------------------------------------
    // 原生数据提取工具
    // ------------------------------------------------------------------
    private fun extractText(obj: Any, vararg fields: String): String? {
        for (f in fields) {
            try {
                val m = obj.javaClass.getMethod("get" + f.replaceFirstChar { it.uppercase() })
                val v = m.invoke(obj)
                if (v is CharSequence && v.isNotBlank()) return v.toString()
            } catch (_: Throwable) {}
            try {
                val fd = obj.javaClass.getDeclaredField(f)
                fd.isAccessible = true
                val v = fd.get(obj)
                if (v is CharSequence && v.isNotBlank()) return v.toString()
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun extractInt(obj: Any, vararg fields: String): Int? {
        for (f in fields) {
            try {
                val m = obj.javaClass.getMethod("get" + f.replaceFirstChar { it.uppercase() })
                val v = m.invoke(obj)
                if (v is Number) return v.toInt()
            } catch (_: Throwable) {}
            try {
                val fd = obj.javaClass.getDeclaredField(f)
                fd.isAccessible = true
                val v = fd.get(obj)
                if (v is Number) return v.toInt()
            } catch (_: Throwable) {}
        }
        return null
    }

    private fun findViewPager(v: ViewGroup): ViewGroup? {
        if (v.javaClass.name.contains("ViewPager") && v.childCount >= 3) return v
        for (i in 0 until v.childCount) {
            val c = v.getChildAt(i) as? ViewGroup ?: continue
            if (c.visibility != View.VISIBLE) continue
            val f = findViewPager(c)
            if (f != null) return f
        }
        return null
    }

    private fun findNativeList(v: ViewGroup): View? {
        if (v is ListView) return v
        if (v.javaClass.name.contains("RecyclerView")) return v
        for (i in 0 until v.childCount) {
            val c = v.getChildAt(i) as? ViewGroup ?: continue
            val f = findNativeList(c)
            if (f != null) return f
        }
        return null
    }

    private fun refreshPage(act: Activity, decor: ViewGroup, st: PageState, ctx: FeatureContext,
                            tab: Int, query: String) {
        val page = st.pages[tab] ?: return
        val all = when (tab) {
            0 -> buildChatRows(act, ctx)
            1 -> buildContactRows(act)
            2 -> buildDiscoverRows()
            else -> buildMeRows(act)
        }
        page.submit(if (query.isBlank()) all
        else all.filter { it.title.contains(query, true) || it.subtitle.contains(query, true) })
    }

    private fun installPredraw(act: Activity, decor: ViewGroup, st: PageState, ctx: FeatureContext) {
        if (decor.getTag(LumenTheme.TAG_PREDRAW) == true) return
        decor.setTag(LumenTheme.TAG_PREDRAW, true)
        decor.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            private var last = 0L
            override fun onPreDraw(): Boolean {
                val now = System.currentTimeMillis()
                if (now - last < 600) return true
                last = now
                try {
                    // 如果 pager 换掉了，重新挂
                    val pager = st.pager
                    if (pager != null && !pager.isAttachedToWindow) {
                        val np = findViewPager(decor)
                        if (np != null) {
                            st.pager = np
                            mountPages(act, decor, np, st, ctx)
                        }
                    }
                } catch (_: Throwable) {}
                return true
            }
        })
    }

    private fun readMeName(act: Activity): String =
        try { WeChatRealDataProvider.readProfile(act).nickname.ifBlank { "我" } } catch (_: Throwable) { "我" }

    private fun readMeId(act: Activity): String =
        try { WeChatRealDataProvider.getDisplayWechatId(act).ifBlank { "" } } catch (_: Throwable) { "" }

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
            val st = states[act]
            if (st != null) {
                for (p in st.pages) {
                    if (p != null && p.parent is ViewGroup) (p.parent as ViewGroup).removeView(p)
                }
                st.pages.fill(null)
            }
            decor.setTag(LumenTheme.TAG_PREDRAW, null)
        } catch (_: Throwable) {}
    }
}
