package com.example.dx.feature.globalBg

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.database.DataSetObserver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListAdapter
import android.widget.ListView
import android.widget.RelativeLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.WrapperListAdapter
import com.example.dx.infra.DxConfig
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.TabPurifyEngine
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.feature.personal.MePersonalHubView
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import com.example.dx.ui.SettingsEntry
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.min

internal object GlobalBgHomeChromeEngine {
    private const val TAG = "GlobalBg"
    @Volatile
    private var convFlagFieldCache: Pair<Class<*>, Field?>? = null

    @Volatile private var viewPagerGetCurrentItem: Method? = null
    @Volatile private var viewPagerSetCurrentItem2: Method? = null
    @Volatile private var viewPagerGetPageMargin: Method? = null
    @Volatile private var bottomTabGetCurIdx: Method? = null

    private val taskBarFakeHeaderCache: MutableMap<ViewGroup, WeakReference<ViewGroup>> =
        Collections.synchronizedMap(WeakHashMap())

    internal fun enforceTaskBarFakeActionBarHidden(decor: ViewGroup?, taskBarRoot: ViewGroup) {
        var stripHost = taskBarFakeHeaderCache[taskBarRoot]?.get()?.takeIf { it.isAttachedToWindow }
        if (stripHost == null) {
            fun findTaskBarBottom(v: View, depth: Int): View? {
                if (depth > 8) return null
                if (v.javaClass.name.endsWith("TaskBarBottomView")) return v
                if (v is ViewGroup && !v.javaClass.name.endsWith("AppBrandDesktopContainerView")) {
                    for (i in 0 until v.childCount) {
                        val hit = findTaskBarBottom(v.getChildAt(i) ?: continue, depth + 1)
                        if (hit != null) return hit
                    }
                }
                return null
            }
            val bottomView = findTaskBarBottom(taskBarRoot, 0) ?: return
            val innerWrap = bottomView.parent as? ViewGroup ?: return
            if (innerWrap === taskBarRoot) return
            val outerWrap = (innerWrap.parent as? FrameLayout)?.takeIf {
                it !== taskBarRoot && it.childCount == 1
            }
            stripHost = outerWrap ?: innerWrap
            taskBarFakeHeaderCache[taskBarRoot] = WeakReference(stripHost)
        }

        fun lockHiddenNode(v: View, register: Boolean) {
            if (v.alpha != 0f) {
                GlobalBgViewStylist.hidePureBackdropView(v)
            }
            if (v.visibility == View.VISIBLE) {
                v.visibility = View.INVISIBLE
            }
            if (v.background != null && v.background !is TransparentSentinelDrawable) {
                GlobalBgViewStylist.setSentinelBg(v, Color.TRANSPARENT)
            }
            if (register && decor != null) {
                GlobalBgFeature.registerBarForDecor(decor, v, GlobalBgFeature.BAR_KIND_HIDDEN)
            }
        }

        val needsRegister = stripHost.getTag(GlobalBgFeature.TAG_KEY_ORIG_ALPHA) == null
        lockHiddenNode(stripHost, register = needsRegister)
        for (i in 0 until stripHost.childCount) {
            val c = stripHost.getChildAt(i) ?: continue
            lockHiddenNode(c, register = needsRegister)
            if (c is ViewGroup) {
                for (j in 0 until c.childCount) {
                    val gc = c.getChildAt(j) ?: continue
                    lockHiddenNode(gc, register = needsRegister)
                }
            }
        }
    }

    internal fun styleTaskBarContainer(decor: ViewGroup, root: View, isNight: Boolean, dp: Float) {
        val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(root.context)
        val primaryInk = scheme?.onSurface ?: if (isNight) 0xFFF3F4F6.toInt() else 0xFF0A1428.toInt()
        val secondaryInk = scheme?.onSurfaceVariant ?: if (isNight) 0xFFD1D5DB.toInt() else 0xFF232A36.toInt()
        fun walk(node: View, depth: Int) {
            if (depth > 16) return
            val name = node.javaClass.name

            if (name.endsWith("AppBrandDesktopContainerView")) {
                if (node is ViewGroup) {
                    styleAppBrandDesktopContainer(decor, node, isNight, dp)
                }
                return
            }
            if (name.endsWith("TaskBarBottomView") ||
                name.endsWith("DynamicBgContainer") ||
                name.endsWith("GradientColorBackgroundView")
            ) {
                GlobalBgViewStylist.hidePureBackdropView(node)
                GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_HIDDEN)
                return
            }
            if (node is TextView) {
                if (GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                }
                val c = node.currentTextColor
                val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                if (scheme != null) {
                    if (chroma <= 50) {
                        GlobalBgViewStylist.saveOriginalTextColorOnce(node, c)
                        val want = if (scheme.isDark) {
                            if (lum < 140) primaryInk else secondaryInk
                        } else {
                            if (lum >= 140) primaryInk else secondaryInk
                        }
                        if (c != want) node.setTextColor(want)
                    }
                } else if (!isNight) {
                    if (chroma <= 50 && lum >= 115) {
                        GlobalBgViewStylist.saveOriginalTextColorOnce(node, c)
                        node.setTextColor(if (lum >= 200) primaryInk else secondaryInk)
                    }
                } else {
                    if (chroma <= 50 && lum < 140 && c != primaryInk) {
                        GlobalBgViewStylist.saveOriginalTextColorOnce(node, c)
                        node.setTextColor(primaryInk)
                    }
                }
                return
            }
            if (node is ImageView) {

                if (name.endsWith("WeImageView") && node.width <= (56 * dp).toInt() && node.height <= (56 * dp).toInt()) {
                    if (scheme != null) {
                        GlobalBgViewStylist.tintIconView(node, primaryInk)
                    } else if (!isNight) {
                        GlobalBgViewStylist.tintIconView(node, secondaryInk)
                    }
                }
                return
            }
            if (node is ViewGroup) {

                val isSearchPill = name == "android.widget.LinearLayout" &&
                    node.height in (28 * dp).toInt()..(60 * dp).toInt() &&
                    node.width in (220 * dp).toInt()..(350 * dp).toInt()
                if (isSearchPill) {
                    GlobalBgViewStylist.applyFrostedCommentBox(node, isNight, dp)
                } else if (node.background !is TransparentSentinelDrawable) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    if (node === root || name.endsWith("TaskBarView")) {
                        GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                    }
                }
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            } else {
                if (node.height > (4 * dp).toInt() && GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                }
            }
        }
        walk(root, 0)
        if (root is ViewGroup) {
            GlobalBgFeature.navStateByDecor.computeIfAbsent(decor) { FloatingNavState() }.taskBarContainerRef = WeakReference(root)
            relocateHomeTopPlusButton(decor, root, isTaskBar = true)
            hideHomeNativeHeaderText(decor, root)
            enforceTaskBarFakeActionBarHidden(decor, root)
        }
    }

    internal fun styleAppBrandDesktopContainer(decor: ViewGroup, container: ViewGroup, isNight: Boolean, dp: Float) {
        if (container.background !is TransparentSentinelDrawable) {
            GlobalBgViewStylist.setSentinelBg(container, Color.TRANSPARENT)
        }
        val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(container.context)
        val primaryInk = scheme?.onSurface ?: if (isNight) 0xFFF3F4F6.toInt() else 0xFF0A1428.toInt()
        val secondaryInk = scheme?.onSurfaceVariant ?: if (isNight) 0xFFD1D5DB.toInt() else 0xFF232A36.toInt()

        for (i in 0 until container.childCount) {
            val ch = container.getChildAt(i) ?: continue
            if (ch.visibility != View.VISIBLE) continue

            var hasGradientChild = false
            if (ch is ViewGroup) {
                for (j in 0 until ch.childCount) {
                    val gc = ch.getChildAt(j) ?: continue
                    val gcn = gc.javaClass.name
                    if (gcn.endsWith("GradientColorBackgroundView") || gcn.endsWith("DynamicBgContainer")) {
                        hasGradientChild = true
                        GlobalBgViewStylist.hidePureBackdropView(gc)
                        GlobalBgFeature.registerBarForDecor(decor, gc, GlobalBgFeature.BAR_KIND_HIDDEN)
                    }
                }
            }

            if (ch is FrameLayout && (hasGradientChild || i == 0)) {
                GlobalBgFeature.ensureBgCanvasInHost(ch, isNight, alignToWindow = true)
                for (j in 0 until ch.childCount) {
                    val gc = ch.getChildAt(j) ?: continue
                    if (gc.tag != GlobalBgFeature.TAG_BG_LAYER && gc is ViewGroup && gc.background !is TransparentSentinelDrawable) {
                        GlobalBgViewStylist.setSentinelBg(gc, Color.TRANSPARENT)
                    }
                }
            } else {

                fun styleContent(node: View, d: Int) {
                    if (d > 14 || node.visibility != View.VISIBLE || node.tag == GlobalBgFeature.TAG_BG_LAYER) return
                    val n = node.javaClass.name
                    if (n.endsWith("GradientColorBackgroundView") || n.endsWith("DynamicBgContainer")) {
                        GlobalBgViewStylist.hidePureBackdropView(node)
                        GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_HIDDEN)
                        return
                    }
                    if (node is TextView) {
                        if (GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                            GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                        }
                        val c = node.currentTextColor
                        val r = Color.red(c); val g = Color.green(c); val b = Color.blue(c)
                        val chroma = max(r, max(g, b)) - min(r, min(g, b))
                        if (chroma <= 55 && c != primaryInk) {
                            GlobalBgViewStylist.saveOriginalTextColorOnce(node, c)
                            node.setTextColor(primaryInk)
                        }
                        return
                    }
                    if (node is ImageView) {
                        if (n.endsWith("WeImageView") && node.width <= (64 * dp).toInt() && node.height <= (64 * dp).toInt()) {
                            GlobalBgViewStylist.tintIconView(node, if (scheme != null) primaryInk else secondaryInk)
                        }
                        return
                    }
                    if (node is ViewGroup) {
                        val isSearchPill = n == "android.widget.LinearLayout" &&
                            node.height in (30 * dp).toInt()..(66 * dp).toInt() &&
                            node.width in (220 * dp).toInt()..(380 * dp).toInt()
                        if (isSearchPill) {
                            GlobalBgViewStylist.applyFrostedCommentBox(node, isNight, dp)
                        } else if (node.background !is TransparentSentinelDrawable) {
                            GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                        }
                        for (k in 0 until node.childCount) {
                            val childNode = node.getChildAt(k) ?: continue
                            styleContent(childNode, d + 1)
                        }
                    } else if (node.height > (4 * dp).toInt() && GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                        GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    }
                }
                styleContent(ch, 0)
            }
        }
    }

    private fun isAppBrandDesktopVisible(decor: ViewGroup): Boolean {
        fun scan(v: View, depth: Int): Boolean {
            if (depth > 14 || v.visibility != View.VISIBLE) return false
            if (v is ViewGroup && v.javaClass.name.endsWith("AppBrandDesktopContainerView")) {

                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (c.visibility == View.VISIBLE && c.width > 0 && c.height > 0 && c.alpha > 0.05f) {
                        return true
                    }
                }
                return false
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (scan(c, depth + 1)) return true
                }
            }
            return false
        }
        return scan(decor, 0)
    }

    private fun hideHomeNativeHeaderText(decor: ViewGroup, barRoot: ViewGroup) {
        fun walk(node: View, d: Int) {
            if (d > 12) return
            if (node is TextView) {
                val t = node.text?.toString()?.trim().orEmpty()
                val isHomeTitle = t.equals("WeChat", ignoreCase = true) ||
                    t.startsWith("WeChat(", ignoreCase = true) ||
                    t == "微信" ||
                    t.startsWith("微信(") ||
                    t.startsWith("微信（") ||
                    t == "通讯录" ||
                    t == "发现" ||
                    t.startsWith("连接中") ||
                    t.startsWith("收取中")
                if (isHomeTitle) {
                    GlobalBgViewStylist.hidePureBackdropView(node)
                    GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_HIDDEN)
                }
                return
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, d + 1)
                }
            }
        }
        walk(barRoot, 0)
    }

    internal fun unwrapActivity(ctx: Context?): Activity? {
        var c = ctx
        var guard = 0
        while (c != null && guard++ < 8) {
            if (c is Activity) return c
            c = if (c is ContextWrapper) c.baseContext else null
        }
        return null
    }

    internal fun isHomeTopActionBar(actionBar: View): Boolean {
        val actName = unwrapActivity(actionBar.context)?.javaClass?.simpleName ?: return false
        if (actName != "LauncherUI") return false
        var p = actionBar.parent
        while (p is View) {
            val n = p.javaClass.name
            if (n.endsWith("TestTimeForChatting") || n.endsWith("VASRootLayout") || n.endsWith("VASFragmentContainerView")) {
                return false
            }
            p = p.parent
        }
        return true
    }

    internal fun relocateHomeTopPlusButton(decor: ViewGroup, barRoot: ViewGroup, isTaskBar: Boolean) {
        fun findRightActionPair(vg: ViewGroup, depth: Int): LinearLayout? {
            if (depth > 8) return null
            if (vg is LinearLayout && vg.childCount == 2) {
                val c0 = vg.getChildAt(0)
                val c1 = vg.getChildAt(1)
                val laidOutOk = !isTaskBar || (c0.width > 0 && c1.width > 0)
                if (c0 is RelativeLayout && c1 is RelativeLayout &&
                    laidOutOk &&
                    hasWeImageChild(c0) && hasWeImageChild(c1)
                ) {
                    val loc = IntArray(2)
                    vg.getLocationInWindow(loc)
                    val rootW = decor.width
                    if (rootW <= 0 || vg.width <= 0 || loc[0] >= rootW / 2) {
                        return vg
                    }
                }
            }
            for (i in 0 until vg.childCount) {
                val child = vg.getChildAt(i) as? ViewGroup ?: continue
                val found = findRightActionPair(child, depth + 1)
                if (found != null) return found
            }
            return null
        }

        val pairRow = findRightActionPair(barRoot, 0) ?: return
        val searchBox = pairRow.getChildAt(0) as? ViewGroup ?: return
        val plusBox = pairRow.getChildAt(1) as? ViewGroup ?: return

        if (plusBox.getTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN) == null) {
            plusBox.setTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN, true)
            GlobalBgFeature.modifiedViews.add(plusBox)
        }
        if (plusBox.alpha != 0f) plusBox.alpha = 0f
        if (plusBox.isClickable) plusBox.isClickable = false

        var clickableTarget: View = plusBox
        for (i in 0 until plusBox.childCount) {
            val c = plusBox.getChildAt(i)
            if (c != null && c.javaClass.name.endsWith("WeImageView")) {
                if (c.isClickable || isTaskBar) {
                    if (c.getTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN) == null) {
                        c.setTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN, true)
                        GlobalBgFeature.modifiedViews.add(c)
                    }
                    if (c.isClickable) c.isClickable = false
                    if (isTaskBar) {
                        clickableTarget = c
                    }
                }
                break
            }
        }

        if (searchBox.getTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN) == null) {
            searchBox.setTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN, true)
            GlobalBgFeature.modifiedViews.add(searchBox)
        }
        if (searchBox.alpha != 0f) searchBox.alpha = 0f
        if (searchBox.isClickable) searchBox.isClickable = false
        for (i in 0 until searchBox.childCount) {
            val c = searchBox.getChildAt(i)
            if (c != null && c.javaClass.name.endsWith("WeImageView")) {
                if (c.getTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN) == null) {
                    c.setTag(GlobalBgFeature.TAG_KEY_PLUS_HIDDEN, true)
                    GlobalBgFeature.modifiedViews.add(c)
                }
                if (c.alpha != 0f) c.alpha = 0f
                if (c.isClickable) c.isClickable = false
            }
        }

        val state = GlobalBgFeature.navStateByDecor.computeIfAbsent(decor) { FloatingNavState() }
        if (isTaskBar) {
            state.taskBarPlusRef = WeakReference(clickableTarget)
        } else {
            state.actionBarPlusRef = WeakReference(clickableTarget)
            state.actionBarSearchRef = WeakReference(searchBox)
        }
    }

    private fun hasWeImageChild(vg: ViewGroup): Boolean {
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c.javaClass.name.endsWith("WeImageView")) return true
        }
        return false
    }

    private fun resolveFullScreenFrameHost(decor: ViewGroup, nativeTab: ViewGroup, screenH: Int): FrameLayout? {
        val minFullH = (screenH * 0.72f).toInt()
        var candidate = nativeTab.parent
        var fallbackFrame: FrameLayout? = null
        var hops = 0
        while (candidate is ViewGroup && hops++ < 6) {
            if (candidate is FrameLayout) {
                if (fallbackFrame == null) fallbackFrame = candidate
                val h = candidate.height
                if (h == 0 || (candidate.top <= 4 && h >= minFullH)) {
                    return candidate
                }
            }
            if (candidate === decor) break
            candidate = candidate.parent
        }
        return (decor as? FrameLayout) ?: fallbackFrame
    }

    private fun findHomeViewPager(host: ViewGroup, decor: ViewGroup): ViewGroup? {
        for (i in 0 until host.childCount) {
            val c = host.getChildAt(i)
            if (c is ViewGroup && c.javaClass.name.contains("ViewPager")) return c
        }
        fun walk(v: ViewGroup, d: Int): ViewGroup? {
            if (d > 10) return null
            if (v.javaClass.name.contains("ViewPager")) return v
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) as? ViewGroup ?: continue
                val found = walk(c, d + 1)
                if (found != null) return found
            }
            return null
        }
        return walk(decor, 0)
    }

    private fun removeDuplicateChromeViews(
        root: ViewGroup,
        keepNavBar: FloatingGoogleNavBarView,
        keepBanner: HomeMonetBannerView,
        keepFilterBar: HomeConversationFilterBarView? = null,
        depth: Int = 0
    ) {
        if (depth > 14) return
        for (i in root.childCount - 1 downTo 0) {
            val c = root.getChildAt(i) ?: continue
            if ((c is HomeMonetBannerView && c !== keepBanner) ||
                (c is FloatingGoogleNavBarView && c !== keepNavBar) ||
                (c is HomeConversationFilterBarView && c !== keepFilterBar)
            ) {
                root.removeViewAt(i)
            } else if (c is ViewGroup && c.tag != GlobalBgFeature.TAG_BG_LAYER) {
                removeDuplicateChromeViews(c, keepNavBar, keepBanner, keepFilterBar, depth + 1)
            }
        }
    }

    private fun resolveLiveActiveHomeTab(
        decor: ViewGroup,
        state: FloatingNavState,
        nativeTab: ViewGroup
    ): Int {

        val host = state.bannerRef.get()?.parent as? ViewGroup ?: nativeTab.parent as? ViewGroup
        val pager = state.viewPagerRef.get()?.takeIf { it.isAttachedToWindow }
            ?: (if (host != null) findHomeViewPager(host, decor) else null)?.also {
                state.viewPagerRef = WeakReference(it)
            }
        if (pager != null) {
            try {
                val m = viewPagerGetCurrentItem
                    ?: pager.javaClass.getMethod("getCurrentItem").also { viewPagerGetCurrentItem = it }
                val cur = (m.invoke(pager) as? Number)?.toInt() ?: -1
                if (cur in 0..3) return cur
            } catch (_: Throwable) {
            }
        }

        try {
            val m = bottomTabGetCurIdx
                ?: nativeTab.javaClass.getMethod("getCurIdx").also { bottomTabGetCurIdx = it }
            val cur = (m.invoke(nativeTab) as? Number)?.toInt() ?: -1
            if (cur in 0..3) return cur
        } catch (_: Throwable) {
        }
        return state.selectedTab.coerceIn(0, 3)
    }

    internal fun resolveLiveViewPagerScrollPos(pager: ViewGroup?): Float? {
        if (pager == null || pager.width <= 0) return null
        val margin = try {
            val m = viewPagerGetPageMargin
                ?: pager.javaClass.getMethod("getPageMargin").also { viewPagerGetPageMargin = it }
            (m.invoke(pager) as? Number)?.toInt() ?: 0
        } catch (_: Throwable) {
            0
        }
        val pageSpan = (pager.width + margin).coerceAtLeast(1)
        return (pager.scrollX.toFloat() / pageSpan.toFloat()).coerceIn(0f, 3f)
    }

    private fun switchHomeTabSmooth(decor: ViewGroup?, nativeTab: ViewGroup?, targetIdx: Int) {
        val st = decor?.let { GlobalBgFeature.navStateByDecor[it] }
        val host = st?.bannerRef?.get()?.parent as? ViewGroup ?: nativeTab?.parent as? ViewGroup
        val pager = st?.viewPagerRef?.get()?.takeIf { it.isAttachedToWindow }
            ?: (if (decor != null && host != null) findHomeViewPager(host, decor) else null)?.also {
                st?.viewPagerRef = WeakReference(it)
            }

        val curIdx = if (pager != null) {
            try {
                val m = viewPagerGetCurrentItem
                    ?: pager.javaClass.getMethod("getCurrentItem").also { viewPagerGetCurrentItem = it }
                (m.invoke(pager) as? Number)?.toInt() ?: -1
            } catch (_: Throwable) {
                -1
            }
        } else {
            -1
        }

        if (pager != null && targetIdx in 0..3 && curIdx in 0..3 && targetIdx != curIdx) {
            try {
                val setCur = viewPagerSetCurrentItem2 ?: pager.javaClass.getMethod(
                    "setCurrentItem",
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType
                ).also { viewPagerSetCurrentItem2 = it }
                setCur.invoke(pager, targetIdx, true)

                val afterIdx = try {
                    (viewPagerGetCurrentItem?.invoke(pager) as? Number)?.toInt() ?: targetIdx
                } catch (_: Throwable) {
                    targetIdx
                }
                if (afterIdx == targetIdx) {
                    return
                }
            } catch (t: Throwable) {
                DxLog.d(TAG, "Smooth ViewPager switch fallback: ${t.message}")
            }
        }
        getNativeTabSlot(nativeTab, targetIdx)?.performClick()
    }

    internal fun launchMomentsDirect(act: Activity): Boolean {
        if (act.isFinishing || act.isDestroyed) return false
        val ok = WeChatRealDataProvider.startWeChatActivity(
            act,
            "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI",
            "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"
        )
        if (ok) {
            @Suppress("DEPRECATION")
            try { act.overridePendingTransition(0, 0) } catch (_: Throwable) {}
        }
        return ok
    }

    internal fun snapViewPagerToTabImmediate(decor: ViewGroup, state: FloatingNavState?, targetIdx: Int) {
        val safeTab = if (GlobalBgFeature.isTabHiddenByConfig(targetIdx)) 0 else targetIdx.coerceIn(0, 3)
        val nativeTab = state?.nativeTabRef?.get()
        val host = state?.bannerRef?.get()?.parent as? ViewGroup ?: nativeTab?.parent as? ViewGroup ?: decor
        val pager = state?.viewPagerRef?.get()?.takeIf { it.isAttachedToWindow }
            ?: findHomeViewPager(host, decor)?.also {
                state?.viewPagerRef = WeakReference(it)
            }
        var snapped = false
        if (pager != null) {
            try {
                val setCur = viewPagerSetCurrentItem2 ?: pager.javaClass.getMethod(
                    "setCurrentItem",
                    Int::class.javaPrimitiveType,
                    Boolean::class.javaPrimitiveType
                ).also { viewPagerSetCurrentItem2 = it }
                setCur.invoke(pager, safeTab, false)
                snapped = true
            } catch (_: Throwable) {
            }
        }
        if (!snapped) {
            getNativeTabSlot(nativeTab, safeTab)?.performClick()
        }
        state?.selectedTab = safeTab
        state?.navBarRef?.get()?.setLiveScrollPosition(safeTab.toFloat(), safeTab)
    }

    private fun resolveSystemNavExtraInsetPx(
        decor: ViewGroup,
        host: ViewGroup?,
        nativeTab: ViewGroup,
        state: FloatingNavState?,
        dp: Float
    ): Int {
        var liveNavBottom = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val wi = decor.rootWindowInsets
                if (wi != null) {
                    val nav = wi.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
                    liveNavBottom = if (nav > 0) nav else wi.getInsets(android.view.WindowInsets.Type.systemBars()).bottom
                }
            } catch (_: Throwable) {
            }
        } else {
            try {
                @Suppress("DEPRECATION")
                val swb = decor.rootWindowInsets?.systemWindowInsetBottom ?: 0
                if (swb > 0) liveNavBottom = swb
            } catch (_: Throwable) {
            }
        }
        if (liveNavBottom <= 0 && nativeTab.paddingBottom > 0) {
            liveNavBottom = nativeTab.paddingBottom
        }
        val viewCached = state?.navBarRef?.get()?.getCachedPositiveNavInsetPx() ?: 0
        if (liveNavBottom > 0) {
            state?.cachedPositiveNavInsetPx = liveNavBottom
        } else if (viewCached > 0 && (state?.cachedPositiveNavInsetPx ?: 0) <= 0) {
            state?.cachedPositiveNavInsetPx = viewCached
        }

        var effectiveNavBottom = maxOf(liveNavBottom, state?.cachedPositiveNavInsetPx ?: 0, viewCached)

        if (effectiveNavBottom <= 0) {
            val res = decor.resources
            val navId = res.getIdentifier("navigation_bar_height", "dimen", "android")
            if (navId > 0) {
                val dimenPx = res.getDimensionPixelSize(navId)
                if (dimenPx > 0) {
                    effectiveNavBottom = min(dimenPx, (24f * dp).toInt())
                }
            }
        }
        if (effectiveNavBottom <= 0) return 0

        if (host != null && decor.height > 0 && host.height > 0) {
            decor.getLocationInWindow(GlobalBgFeature.decorLocBuf)
            host.getLocationInWindow(GlobalBgFeature.hostLocBuf)
            val hostContentBottomInDecor = (GlobalBgFeature.hostLocBuf[1] - GlobalBgFeature.decorLocBuf[1]) + host.height - host.paddingBottom
            val uncoveredBelowHost = (decor.height - hostContentBottomInDecor).coerceAtLeast(0)
            return (effectiveNavBottom - uncoveredBelowHost).coerceAtLeast(0)
        }
        return if (nativeTab.paddingBottom > 0) effectiveNavBottom else 0
    }

    internal fun installOrSyncFloatingNavBar(decor: ViewGroup, nativeTab: ViewGroup, isNight: Boolean, dp: Float) {
        val screenH = decor.resources.displayMetrics.heightPixels
        val host = resolveFullScreenFrameHost(decor, nativeTab, screenH) ?: return
        val decRef = WeakReference(decor)
        val tabRef = WeakReference(nativeTab)
        val preState = GlobalBgFeature.navStateByDecor[decor]
        val extraNavInset = resolveSystemNavExtraInsetPx(decor, host, nativeTab, preState, dp)
        val navH = GlobalBgFeature.computeEffectiveNavHostHeightPx(extraNavInset, dp, GlobalBgFeature.lastConfig)

        var navBar = host.findViewWithTag<FloatingGoogleNavBarView>(GlobalBgFeature.TAG_FLOATING_NAV)
        if (navBar == null) {
            navBar = FloatingGoogleNavBarView(
                context = host.context,
                onTabClick = { idx ->
                    val dec = decRef.get()
                    val st = dec?.let { GlobalBgFeature.navStateByDecor[it] }
                    st?.navBarRef?.get()?.notifyUserActivity()
                    if (idx == 2 && GlobalBgFeature.cachedDiscoverDirectMoments && !GlobalBgFeature.cachedHideDiscoverTab) {

                        val keepTab = st?.selectedTab?.takeIf { it != 2 && !GlobalBgFeature.isTabHiddenByConfig(it) } ?: 0
                        st?.let {
                            it.selectedTab = keepTab
                            it.lastMomentsAutoLaunchMs = SystemClock.uptimeMillis()
                            it.navBarRef.get()?.setSelectedTab(keepTab, animate = false)
                        }
                        if (dec != null) {
                            resolveActivityForDecor(dec)?.let { launchMomentsDirect(it) }
                        }
                    } else {
                        st?.let {
                            it.selectedTab = idx
                            if (idx != 2 && !GlobalBgFeature.isTabHiddenByConfig(idx)) it.lastNonDiscoverTab = idx
                            it.lastUserTabTapIdx = idx
                            it.lastUserTabTapMs = SystemClock.uptimeMillis()
                        }
                        switchHomeTabSmooth(dec, tabRef.get(), idx)
                    }
                },
                onPlusClick = {
                    decRef.get()?.let { d ->
                        GlobalBgFeature.navStateByDecor[d]?.navBarRef?.get()?.notifyUserActivity()
                        triggerNativeHomePlus(d)
                    }
                },
                onScrubProgress = { exactPos ->
                    val dec = decRef.get() ?: return@FloatingGoogleNavBarView
                    val vp = GlobalBgFeature.navStateByDecor[dec]?.viewPagerRef?.get() ?: return@FloatingGoogleNavBarView
                    if (vp.width > 0) {
                        val targetScrollX = (exactPos * vp.width).toInt().coerceIn(0, vp.width * 3)
                        vp.scrollTo(targetScrollX, vp.scrollY)

                        val b = GlobalBgFeature.navStateByDecor[dec]?.bannerRef?.get()
                        if (b != null) {
                            val fade = (1f - (exactPos - 2.0f).coerceIn(0f, 1f))
                            b.alpha = fade
                            val wantVis = if (fade > 0.02f) View.VISIBLE else View.INVISIBLE
                            if (b.visibility != wantVis) b.visibility = wantVis
                        }
                    }
                },
                onScrubEnd = { finalTab ->
                    val dec = decRef.get()
                    val st = dec?.let { GlobalBgFeature.navStateByDecor[it] }
                    st?.navBarRef?.get()?.notifyUserActivity()
                    if (finalTab == 2 && GlobalBgFeature.cachedDiscoverDirectMoments && !GlobalBgFeature.cachedHideDiscoverTab) {
                        val snapTab = st?.lastNonDiscoverTab?.takeIf { it != 2 && !GlobalBgFeature.isTabHiddenByConfig(it) } ?: 0
                        st?.lastMomentsAutoLaunchMs = SystemClock.uptimeMillis()
                        if (dec != null) {
                            snapViewPagerToTabImmediate(dec, st, snapTab)
                            resolveActivityForDecor(dec)?.let { launchMomentsDirect(it) }
                        }
                    } else {
                        st?.let {
                            it.selectedTab = finalTab
                            if (finalTab != 2 && !GlobalBgFeature.isTabHiddenByConfig(finalTab)) it.lastNonDiscoverTab = finalTab
                            it.lastUserTabTapIdx = finalTab
                            it.lastUserTabTapMs = SystemClock.uptimeMillis()
                        }
                        switchHomeTabSmooth(dec, tabRef.get(), finalTab)
                    }
                }
            ).apply {
                tag = GlobalBgFeature.TAG_FLOATING_NAV
                setExtraBottomInsetPx(extraNavInset)
                setOnNavInsetChangeListener { positiveInset ->
                    val d = decRef.get() ?: return@setOnNavInsetChangeListener
                    val st = GlobalBgFeature.navStateByDecor[d] ?: return@setOnNavInsetChangeListener
                    if (positiveInset > 0) {
                        st.cachedPositiveNavInsetPx = positiveInset
                    }
                    st.lastExtraInsetMs = 0L
                    val nt = st.nativeTabRef.get() ?: return@setOnNavInsetChangeListener
                    val nb = st.navBarRef.get() ?: return@setOnNavInsetChangeListener
                    val h = nb.parent as? ViewGroup
                    val eff = resolveSystemNavExtraInsetPx(d, h, nt, st, dp)
                    st.cachedExtraInsetPx = eff
                    nb.setExtraBottomInsetPx(eff)
                    val newH = GlobalBgFeature.computeEffectiveNavHostHeightPx(eff, dp, GlobalBgFeature.lastConfig)
                    val lp = nb.layoutParams as? FrameLayout.LayoutParams
                    if (lp == null || lp.height != newH || lp.gravity != Gravity.BOTTOM) {
                        nb.layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            newH,
                            Gravity.BOTTOM
                        )
                    }
                }
                GlobalBgFeature.lastConfig?.let { applyAutoFadeConfig(it) }
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    navH,
                    Gravity.BOTTOM
                )
            }
            host.addView(navBar)
        }

        var banner = host.findViewWithTag<HomeMonetBannerView>(GlobalBgFeature.TAG_MONET_BANNER)
        val bannerH = GlobalBgFeature.computeEffectiveBannerHeightPx(screenH, dp, GlobalBgFeature.lastConfig)
        val bannerOffY = GlobalBgFeature.computeBannerOffsetYPx(dp, GlobalBgFeature.lastConfig).toFloat()
        val isNewBanner = banner == null
        if (banner == null) {
            val created = HomeMonetBannerView(
                context = host.context,
                onAvatarClick = {
                    decRef.get()?.let { openMinusOneDrawer(it) }
                },
                onSearchClick = {
                    decRef.get()?.let { triggerHomeSearch(it) }
                },
                onWeatherClick = {
                    val b = decRef.get()?.let { GlobalBgFeature.navStateByDecor[it]?.bannerRef?.get() }
                    val alertOn = GlobalBgFeature.lastConfig?.isBannerWeatherAlertEnabled() != false
                    WeChatRealDataProvider.refreshWeatherAsync(host.context, force = true) { updated ->
                        b?.updateWeather(updated, alertEnabled = alertOn)
                    }
                }
            ).apply {
                tag = GlobalBgFeature.TAG_MONET_BANNER
                elevation = 0f
                translationY = bannerOffY
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    bannerH,
                    Gravity.TOP
                )
            }
            banner = created
            host.addView(created)

            val bRef = WeakReference(created)
            val alertOn = GlobalBgFeature.lastConfig?.isBannerWeatherAlertEnabled() != false
            WeChatRealDataProvider.refreshWeatherAsync(host.context) { updated ->
                bRef.get()?.updateWeather(updated, alertEnabled = alertOn)
            }
        } else {
            val curLp = banner.layoutParams as? FrameLayout.LayoutParams
            if (curLp == null || curLp.height != bannerH || curLp.gravity != Gravity.TOP) {
                banner.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    bannerH,
                    Gravity.TOP
                )
            }
            if (kotlin.math.abs(banner.translationY - bannerOffY) > 0.5f) banner.translationY = bannerOffY
        }

        var filterBar = host.findViewWithTag<HomeConversationFilterBarView>(GlobalBgFeature.TAG_HOME_FILTER_BAR)
        val uiScale = (GlobalBgFeature.lastConfig?.uiScaleFactor() ?: GlobalBgFeature.cachedUiScaleFactor).coerceIn(0.80f, 1.25f)
        val filterH = HomeConversationFilterBarView.computeBarHeightPx(dp, uiScale)
        val filterTopY = (bannerH + bannerOffY + 2f * dp).coerceAtLeast(0f)
        if (filterBar == null) {
            val createdFilter = HomeConversationFilterBarView(
                context = host.context,
                onFilterSelected = { chosenTab ->
                    val norm = ConversationFilterClassifier.normalizeTabId(chosenTab)
                    GlobalBgFeature.cachedHomeFilterTab = norm
                    GlobalBgFeature.lastConfig?.setHomeFilterActiveTab(norm)
                    bumpHomeFilterVersion()
                    val d = decRef.get()
                    if (d != null) {
                        notifyConversationListsFilterChanged(d, dp, scrollToTop = true)
                    }
                }
            ).apply {
                tag = GlobalBgFeature.TAG_HOME_FILTER_BAR
                elevation = 0f
                translationZ = 0f
                translationY = filterTopY
                visibility = View.GONE
                setSelectedTabId(GlobalBgFeature.lastConfig?.getHomeFilterActiveTab() ?: DxConfig.HOME_FILTER_ALL, animate = false)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    filterH,
                    Gravity.TOP
                )
            }
            filterBar = createdFilter
            val bannerIdx = host.indexOfChild(banner)
            if (bannerIdx >= 0) {
                host.addView(createdFilter, bannerIdx)
            } else {
                host.addView(createdFilter)
            }
        } else {

            val fbIdx = host.indexOfChild(filterBar)
            val bIdx = host.indexOfChild(banner)
            if (fbIdx >= 0 && bIdx >= 0 && fbIdx > bIdx) {
                host.removeView(filterBar)
                host.addView(filterBar, bIdx)
            }
            val curFlp = filterBar.layoutParams as? FrameLayout.LayoutParams
            if (curFlp == null || curFlp.height != filterH || curFlp.gravity != Gravity.TOP) {
                filterBar.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    filterH,
                    Gravity.TOP
                )
            }
        }

        removeDuplicateChromeViews(decor, navBar, banner, filterBar)

        val state = GlobalBgFeature.navStateByDecor.computeIfAbsent(decor) { FloatingNavState() }
        unwrapActivity(host.context)?.let { state.activityRef = WeakReference(it) }
        state.navBarRef = WeakReference(navBar)
        state.bannerRef = WeakReference(banner)
        state.filterBarRef = WeakReference(filterBar)
        state.nativeTabRef = WeakReference(nativeTab)
        findHomeViewPager(host, decor)?.let { state.viewPagerRef = WeakReference(it) }
        if (isNewBanner) {
            val liveTab = resolveLiveActiveHomeTab(decor, state, nativeTab)
            state.selectedTab = liveTab
            navBar.setSelectedTab(liveTab, animate = false)
        }
        syncFloatingNavBar(decor, isNight, GlobalBgWallpaperStore.isDarkCardTheme())
    }

    internal fun resolveActivityForDecor(decor: ViewGroup): Activity? {
        GlobalBgFeature.navStateByDecor[decor]?.activityRef?.get()?.let { if (!it.isFinishing && !it.isDestroyed) return it }
        unwrapActivity(decor.context)?.let { return it }
        GlobalBgFeature.navStateByDecor[decor]?.nativeTabRef?.get()?.context?.let { unwrapActivity(it) }?.let { return it }
        return synchronized(GlobalBgFeature.trackedActivities) {
            GlobalBgFeature.trackedActivities.firstOrNull { !it.isFinishing && !it.isDestroyed && it.window?.decorView === decor }
        }
    }

    internal fun openMinusOneDrawer(decor: ViewGroup) {
        val act = resolveActivityForDecor(decor)
        if (act == null) {
            DxLog.w(TAG, "openMinusOneDrawer: could not resolve LauncherUI Activity")
            return
        }
        val scheme = GlobalBgWallpaperStore.resolveMonetScheme(act)
        MinusOneDrawerOverlay.show(act, scheme, GlobalBgFeature.lastConfig)
    }

    private fun triggerHomeSearch(decor: ViewGroup) {
        val act = resolveActivityForDecor(decor)
        val state = GlobalBgFeature.navStateByDecor[decor]
        val searchView = state?.actionBarSearchRef?.get()
        if (searchView != null && searchView.isAttachedToWindow) {
            if (fireHiddenClick(searchView)) return
            if (searchView is ViewGroup) {
                for (i in 0 until searchView.childCount) {
                    val c = searchView.getChildAt(i) ?: continue
                    if (fireHiddenClick(c)) return
                }
            }
        }
        if (act != null) {
            WeChatRealDataProvider.startWeChatActivity(act, "com.tencent.mm.plugin.fts.ui.FTSMainUI")
        }
    }

    private fun getNativeTabSlot(nativeTab: ViewGroup?, index: Int): View? {
        if (nativeTab == null || nativeTab.childCount == 0) return null
        val row = nativeTab.getChildAt(0) as? ViewGroup ?: return null
        return if (index in 0 until row.childCount) row.getChildAt(index) else null
    }

    internal fun triggerNativeHomePlus(
        decor: ViewGroup,
        allowFallbackOverlay: Boolean = true
    ): Boolean {
        val state = GlobalBgFeature.navStateByDecor[decor]
        val act = resolveActivityForDecor(decor)
        val isQuickActionDispatch = !allowFallbackOverlay || SettingsEntry.pendingQuickActionTitle != null

        if (!isQuickActionDispatch && act != null && SettingsEntry.customPlusMenuPresenter != null) {
            if (SettingsEntry.tryShowHomePlusMenu(act)) {
                SettingsEntry.lastCustomPlusShowMs = SystemClock.uptimeMillis()
                return true
            }
            if (showFallbackPlusSpeedDial(act)) {
                SettingsEntry.lastCustomPlusShowMs = SystemClock.uptimeMillis()
                DxLog.i(TAG, "Detached '+' opened direct Monet speed-dial (tab=${state?.selectedTab})")
                return true
            }
        }

        val beforeMs = SettingsEntry.lastPlusMenuEventMs

        fun tryFireTarget(target: View?, label: String): Boolean {
            if (target == null || !target.isAttachedToWindow) return false
            fireHiddenClick(target)
            if (SettingsEntry.lastPlusMenuEventMs != beforeMs) {
                DxLog.i(TAG, "Detached '+' opened menu via $label (${target.javaClass.simpleName}, tab=${state?.selectedTab})")
                return true
            }
            if (target is ViewGroup) {
                for (i in 0 until target.childCount) {
                    val c = target.getChildAt(i) ?: continue
                    fireHiddenClick(c)
                    if (SettingsEntry.lastPlusMenuEventMs != beforeMs) {
                        DxLog.i(TAG, "Detached '+' opened menu via $label child (${c.javaClass.simpleName}, tab=${state?.selectedTab})")
                        return true
                    }
                }
            }
            return false
        }

        val abContainer = state?.actionBarContainerRef?.get()
        val wasInvisible = abContainer != null && abContainer.visibility == View.INVISIBLE
        try {
            if (wasInvisible) {
                abContainer?.visibility = View.VISIBLE
            }
            if (abContainer != null && state?.actionBarPlusRef?.get()?.isAttachedToWindow != true) {
                relocateHomeTopPlusButton(decor, abContainer, isTaskBar = false)
            }
            if (tryFireTarget(state?.actionBarPlusRef?.get(), "ActionBar+")) {
                return true
            }
        } finally {
            if (wasInvisible) {
                abContainer?.visibility = View.INVISIBLE
            }
        }

        if (tryFireTarget(state?.taskBarPlusRef?.get(), "TaskBar+")) {
            return true
        }

        if (act != null && SettingsEntry.tryShowHomePlusMenu(act)) {
            return if (isQuickActionDispatch) SettingsEntry.pendingQuickActionTitle == null else true
        }

        if (!isQuickActionDispatch && act != null && showFallbackPlusSpeedDial(act)) {
            SettingsEntry.lastCustomPlusShowMs = SystemClock.uptimeMillis()
            DxLog.i(TAG, "Detached '+' opened direct Monet speed-dial fallback (tab=${state?.selectedTab})")
            return true
        }
        DxLog.w(
            TAG,
            "Detached '+' failed to open menu (tab=${state?.selectedTab}, ab=${state?.actionBarPlusRef?.get() != null}, " +
                "tb=${state?.taskBarPlusRef?.get() != null}, abCont=${abContainer != null})"
        )
        return false
    }

    internal fun buildPrivacyPlusEntry(): SettingsEntry.PlusMenuEntry {
        val active = PrivacyBlurEngine.isActive()
        return SettingsEntry.PlusMenuEntry(
            nativeIndex = MonetPlusSpeedDialOverlay.MENU_ID_PRIVACY_BLUR,
            title = if (active) "关闭隐私防窥" else "开启隐私防窥",
            iconDrawable = null,
            isDxSettings = false
        )
    }

    internal fun togglePrivacyBlurFromUi(act: Activity, cfg: DxConfig? = GlobalBgFeature.lastConfig) {
        val next = !PrivacyBlurEngine.isActive()
        val decor = act.window?.decorView as? ViewGroup
        PrivacyBlurEngine.registerActivity(act)
        PrivacyBlurEngine.setEnabled(next, cfg ?: GlobalBgFeature.lastConfig, decor)
        decor?.let { d -> GlobalBgFeature.navStateByDecor[d]?.bannerRef?.get()?.invalidate() }
        MinusOneDrawerOverlay.refreshPrivacyIfShowing(act)
        try {
            android.widget.Toast.makeText(
                act,
                if (next) "隐私防窥模式已开启" else "隐私防窥模式已关闭",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        } catch (_: Throwable) {
        }
    }

    private fun showFallbackPlusSpeedDial(act: Activity): Boolean {
        val scheme = GlobalBgWallpaperStore.resolveMonetScheme(act)
        val effectiveDark = scheme.isDark
        val leftHanded = GlobalBgFeature.lastConfig?.isGlobalBgLeftHanded() == true
        val entries = listOf(
            SettingsEntry.PlusMenuEntry(-1, "DX设置", null, true),
            buildPrivacyPlusEntry(),
            SettingsEntry.PlusMenuEntry(0, "发起群聊", null, false),
            SettingsEntry.PlusMenuEntry(1, "添加朋友", null, false),
            SettingsEntry.PlusMenuEntry(2, "扫一扫", null, false),
            SettingsEntry.PlusMenuEntry(3, "收付款", null, false)
        )
        return MonetPlusSpeedDialOverlay.show(act, entries, scheme, effectiveDark, leftHanded) { chosen ->
            if (chosen.nativeIndex == MonetPlusSpeedDialOverlay.MENU_ID_PRIVACY_BLUR) {
                togglePrivacyBlurFromUi(act, GlobalBgFeature.lastConfig)
            } else if (chosen.isDxSettings) {
                SettingsEntry.openDxPanel(act)
            } else {
                val fallbackCls = when (chosen.title) {
                    "添加朋友" -> "com.tencent.mm.plugin.subapp.ui.pluginapp.AddMoreFriendsUI"
                    "扫一扫" -> "com.tencent.mm.plugin.scanner.ui.BaseScanUI"
                    "收付款" -> "com.tencent.mm.plugin.offline.ui.WalletOfflineEntranceUI"
                    else -> "com.tencent.mm.ui.contact.SelectContactUI"
                }
                WeChatRealDataProvider.openPlusQuickAction(act, chosen.title, fallbackCls)
            }
        }
    }

    private fun fireHiddenClick(v: View): Boolean {
        val wasClickable = v.isClickable
        val wasEnabled = v.isEnabled
        v.isClickable = true
        v.isEnabled = true
        return try {
            v.performClick()
        } catch (t: Throwable) {
            DxLog.w(TAG, "fireHiddenClick failed: ${t.message}")
            false
        } finally {
            v.isClickable = wasClickable
            v.isEnabled = wasEnabled
        }
    }

    internal fun resolveCachedChatHost(decor: ViewGroup, state: FloatingNavState): ViewGroup? {
        val cached = state.chatHostRef.get()
        if (cached != null && cached.isAttachedToWindow) {
            return cached
        }
        val now = SystemClock.uptimeMillis()
        if (now - state.lastChatHostScanMs < 250L) return null
        state.lastChatHostScanMs = now
        return GlobalBgChatChromeEngine.findActiveTestTimeForChatting(decor)?.also {
            state.chatHostRef = WeakReference(it)
        }
    }

    internal fun syncFloatingNavBar(
        decor: ViewGroup,
        isNight: Boolean,
        darkCard: Boolean,
        forcedTab: Int = -1,
        preloadedScheme: MaterialMonetScheme? = null,
        fastSwipeOnly: Boolean = false,
        preloadedScrollPos: Float? = null
    ) {
        val state = GlobalBgFeature.navStateByDecor[decor] ?: return
        val navBar = state.navBarRef.get() ?: return
        val nativeTab = state.nativeTabRef.get() ?: return
        val dp = decor.resources.displayMetrics.density
        val nowMs = SystemClock.uptimeMillis()

        if (fastSwipeOnly) {
            val liveScrollPos = preloadedScrollPos ?: resolveLiveViewPagerScrollPos(state.viewPagerRef.get())
            if (liveScrollPos != null) {
                val nearestTab = kotlin.math.round(liveScrollPos).toInt().coerceIn(0, 3)
                state.selectedTab = nearestTab
                if (!navBar.isScrubbing()) {
                    navBar.setLiveScrollPosition(liveScrollPos, nearestTab)
                }
                val b = state.bannerRef.get()
                if (b != null && nativeTab.translationY <= 4f) {
                    val fade = (1f - (liveScrollPos - 2.0f).coerceIn(0f, 1f))

                    val bannerAllowed = !GlobalBgFeature.isV2HeadlessActive() && !GlobalBgFeature.isV2SlotDisabled("home_banner")
                    val wantVis = if (bannerAllowed && fade > 0.02f) View.VISIBLE else View.INVISIBLE
                    if (b.visibility != wantVis) b.visibility = wantVis
                    if (wantVis == View.VISIBLE && kotlin.math.abs(b.alpha - fade) > 0.01f) {
                        b.alpha = fade
                    }
                }
                val fb = state.filterBarRef.get()
                if (fb != null && GlobalBgFeature.cachedHomeFilterEnabled && !GlobalBgFeature.isV2HeadlessActive() && !GlobalBgFeature.isV2SlotDisabled("home_banner")) {
                    val scrollLayout = resolveFilterBarScrollLayout(decor, state, dp)
                    val fFade = (1f - liveScrollPos.coerceIn(0f, 1f)) * scrollLayout.alpha
                    val wantFVis = if (fFade > 0.02f && scrollLayout.visibleAndInteractive && nativeTab.translationY <= 4f) View.VISIBLE else View.INVISIBLE
                    if (fb.visibility != wantFVis) fb.visibility = wantFVis
                    if (wantFVis == View.VISIBLE && kotlin.math.abs(fb.alpha - fFade) > 0.01f) {
                        fb.alpha = fFade
                    }
                }
            }
            return
        }

        val scheme = preloadedScheme ?: if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(decor.context) else null
        navBar.updateTheme(isNight, darkCard, scheme)
        navBar.setLeftHanded(GlobalBgFeature.cachedLeftHanded)
        GlobalBgFeature.lastConfig?.let { cfg ->
            val uiScale = cfg.uiScaleFactor().coerceIn(0.80f, 1.25f)
            val scaledDockH = (cfg.getDockHeightDp() * uiScale).toInt().coerceIn(38, 88)
            val scaledWidthPct = (cfg.getDockWidthPct() * (0.70f + 0.30f * uiScale)).toInt().coerceIn(55, 100)
            navBar.setDiyLayout(
                offsetYDp = cfg.getDockOffsetYDp(),
                heightDp = scaledDockH,
                scalePct = cfg.getDockScalePct(),
                widthPct = scaledWidthPct,
                uiScalePct = cfg.getUiScalePct()
            )
            navBar.setHiddenTabs(
                hideContacts = cfg.isHideContactsTabEnabled(),
                hideDiscover = cfg.isHideDiscoverTabEnabled(),
                hideMe = cfg.isHideMeTabEnabled()
            )
            navBar.setDiscoverDirectMoments(cfg.isDiscoverDirectMomentsEnabled())
            navBar.applyAutoFadeConfig(cfg)
        }

        if (nowMs - state.lastExtraInsetMs >= 400L || forcedTab in 0..3) {
            state.lastExtraInsetMs = nowMs
            state.cachedExtraInsetPx = resolveSystemNavExtraInsetPx(
                decor, navBar.parent as? ViewGroup, nativeTab, state, dp
            )
        }
        val extraInset = state.cachedExtraInsetPx
        val wantNavH = GlobalBgFeature.computeEffectiveNavHostHeightPx(extraInset, dp, GlobalBgFeature.lastConfig)
        navBar.setExtraBottomInsetPx(extraInset)
        val curNavLp = navBar.layoutParams as? FrameLayout.LayoutParams
        if (curNavLp == null || curNavLp.height != wantNavH || curNavLp.gravity != Gravity.BOTTOM) {
            navBar.layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                wantNavH,
                Gravity.BOTTOM
            )
        }

        state.bannerRef.get()?.let { b ->
            val screenH = decor.resources.displayMetrics.heightPixels
            val wantBH = GlobalBgFeature.computeEffectiveBannerHeightPx(screenH, dp, GlobalBgFeature.lastConfig)
            val wantOffY = GlobalBgFeature.computeBannerOffsetYPx(dp, GlobalBgFeature.lastConfig).toFloat()
            val curBLp = b.layoutParams as? FrameLayout.LayoutParams
            if (curBLp == null || curBLp.height != wantBH || curBLp.gravity != Gravity.TOP) {
                b.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    wantBH,
                    Gravity.TOP
                )
            }
            if (kotlin.math.abs(b.translationY - wantOffY) > 0.5f) {
                b.translationY = wantOffY
            }
        }

        val liveTab = if (forcedTab in 0..3) {
            state.lastUserTabTapIdx = -1
            forcedTab
        } else {
            val queried = resolveLiveActiveHomeTab(decor, state, nativeTab)
            val withinTapGrace = state.lastUserTabTapIdx in 0..3 && (nowMs - state.lastUserTabTapMs) < 280L
            if (withinTapGrace && queried != state.lastUserTabTapIdx) {
                state.lastUserTabTapIdx
            } else {
                if (queried == state.lastUserTabTapIdx) state.lastUserTabTapIdx = -1
                queried
            }
        }
        if (liveTab != 2 && !GlobalBgFeature.isTabHiddenByConfig(liveTab)) {
            state.lastNonDiscoverTab = liveTab
        }
        if (liveTab in 1..3 && GlobalBgFeature.isTabHiddenByConfig(liveTab) && !navBar.isScrubbing()) {

            state.selectedTab = 0
            switchHomeTabSmooth(decor, nativeTab, 0)
        } else if (state.selectedTab != liveTab) {
            state.selectedTab = liveTab
        }

        val activeChatHost = resolveCachedChatHost(decor, state)
        val homeCont = GlobalBgChatChromeEngine.resolveHomeContainer(decor, activeChatHost, nativeTab, state)
        val activeSwipe = activeChatHost?.let { GlobalBgChatChromeEngine.findSwipeChild(it) }
        val activeFrosted = activeChatHost?.let { GlobalBgChatChromeEngine.findChatFrostedChild(it) }
        val interactiveChatDragging = state.didInteractiveSwipeDrag ||
            (activeSwipe != null && kotlin.math.abs(activeSwipe.scrollX) > (2 * dp).toInt()) ||
            (state.isTouchDownInChat && activeFrosted != null && activeFrosted.left > (2 * dp).toInt())
        val enterAnimating = state.chatEnterAnimator?.isRunning == true
        val exitAnimating = state.chatExitOverlayRef.get() != null
        val chatHostVisible = activeChatHost != null && activeChatHost.visibility == View.VISIBLE && activeChatHost.alpha > 0.01f
        val desktopOverlayOpen: Boolean
        val secondaryOverlay: Boolean
        if (chatHostVisible) {
            desktopOverlayOpen = false
            secondaryOverlay = true
        } else {
            if (nowMs - state.lastOverlayScanMs >= 160L || forcedTab in 0..3) {
                state.lastOverlayScanMs = nowMs
                state.cachedDesktopOverlayOpen = isAppBrandDesktopVisible(decor)
                state.cachedSecondaryChatOverlay = !state.cachedDesktopOverlayOpen && GlobalBgViewStylist.hasVisibleChattingContainer(decor)
            }
            desktopOverlayOpen = state.cachedDesktopOverlayOpen
            secondaryOverlay = state.cachedSecondaryChatOverlay
        }
        val overlayOpen = desktopOverlayOpen ||
            chatHostVisible ||
            GlobalBgViewStylist.isEmbeddedChatOpen(state.bannerRef.get()?.parent as? ViewGroup) ||
            secondaryOverlay

        val keepHomeVisible = enterAnimating || exitAnimating || interactiveChatDragging || !overlayOpen
        if (keepHomeVisible) {
            GlobalBgChatChromeEngine.ensureHomeChainVisible(decor, activeChatHost, nativeTab, state)
        }

        val homeContVisible = homeCont != null && homeCont.visibility == View.VISIBLE &&
            (nativeTab.parent as? View)?.visibility == View.VISIBLE
        val hideForOverlay = overlayOpen && !enterAnimating && !exitAnimating && !interactiveChatDragging && !homeContVisible
        val homeChromeEligible = nativeTab.visibility == View.VISIBLE || enterAnimating || exitAnimating || interactiveChatDragging || homeContVisible

        val banner = state.bannerRef.get()
        if (banner != null) {
            val monetForBanner = scheme ?: GlobalBgWallpaperStore.resolveMonetScheme(decor.context)
            val cachedWeather = WeChatRealDataProvider.getCachedWeather(decor.context)
            var prof = state.cachedProfile
            if (prof == null || (nowMs - state.lastProfileReadMs) >= 2500L) {
                state.lastProfileReadMs = nowMs
                prof = WeChatRealDataProvider.readProfile(decor.context)
                state.cachedProfile = prof
            }
            val alertOn = GlobalBgFeature.lastConfig?.isBannerWeatherAlertEnabled() != false
            banner.update(monetForBanner, prof, cachedWeather, alertEnabled = alertOn, cfg = GlobalBgFeature.lastConfig)
            if (!cachedWeather.loaded) {
                val bRef = WeakReference(banner)
                WeChatRealDataProvider.refreshWeatherAsync(decor.context) { updated ->
                    bRef.get()?.updateWeather(updated, alertEnabled = alertOn)
                }
            }
            if (nowMs - state.lastPickupScanMs >= 15000L) {
                state.lastPickupScanMs = nowMs
                if (GlobalBgFeature.lastConfig?.isMeHubEnabled() == true &&
                    GlobalBgFeature.lastConfig?.isMeHubPickupEnabled() == true &&
                    GlobalBgFeature.lastConfig?.isPickupAutoWeChatScanEnabled() != false
                ) {
                    WeChatRealDataProvider.scanRecentWeChatPickupCodesAsync(decor.context) { added ->
                        if (added > 0) {
                            com.example.dx.feature.personal.MePersonalHubEngine.refreshAllLiveActivities(GlobalBgFeature.lastConfig, force = true)
                        }
                    }
                }
            }

            val wantBannerOffY = GlobalBgFeature.computeBannerOffsetYPx(dp, GlobalBgFeature.lastConfig).toFloat()
            if (kotlin.math.abs(banner.translationY - wantBannerOffY) > 0.5f) {
                banner.translationY = wantBannerOffY
            }
            if (banner.top > (4 * dp).toInt()) {
                val screenH = decor.resources.displayMetrics.heightPixels
                val bannerH = GlobalBgFeature.computeEffectiveBannerHeightPx(screenH, dp, GlobalBgFeature.lastConfig)
                banner.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    bannerH,
                    Gravity.TOP
                )
            }
            val taskBarPulledDown = nativeTab.translationY > (24f * dp)
            val liveScrollPosForBanner = resolveLiveViewPagerScrollPos(state.viewPagerRef.get())
            val bannerFadeAlpha = if (liveScrollPosForBanner != null) {
                (1f - (liveScrollPosForBanner - 2.0f).coerceIn(0f, 1f))
            } else {
                if (liveTab == 3) 0f else 1f
            }
            val bannerSlotAllowed = !GlobalBgFeature.isV2HeadlessActive() && !GlobalBgFeature.isV2SlotDisabled("home_banner")
            val showBanner = bannerSlotAllowed && !desktopOverlayOpen && !taskBarPulledDown && homeChromeEligible &&
                !hideForOverlay && bannerFadeAlpha > 0.02f && nativeTab.translationY <= 4f

            val wantBannerVis = if (showBanner) View.VISIBLE else View.INVISIBLE
            if (banner.visibility != wantBannerVis) {
                banner.visibility = wantBannerVis

                val trackedLists = GlobalBgFeature.listsByDecor[decor]
                if (trackedLists != null) {
                    val bH = banner.height.takeIf { it > 0 }
                        ?: (decor.resources.displayMetrics.heightPixels * 0.17f).toInt().coerceAtLeast((116f * dp).toInt())
                    val filterReserve = if (isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)) {
                        HomeConversationFilterBarView.computeTotalReserveHeightPx(dp, GlobalBgFeature.cachedUiScaleFactor)
                    } else 0
                    val snap = synchronized(trackedLists) { trackedLists.mapNotNull { it.get() } }
                    for (lv in snap) {
                        if (GlobalBgViewStylist.isConversationListName(lv.javaClass.name)) {
                            val dynBottom = if (filterReserve > 0) {
                                syncHomeFilterBarScrollState(decor, lv, state, dp, updateClip = false).dynamicClearanceBottomPx
                            } else {
                                bH
                            }
                            applyConversationBannerClip(lv, dynBottom, showBanner)
                        }
                    }
                }
            }
            if (showBanner && kotlin.math.abs(banner.alpha - bannerFadeAlpha) > 0.01f) {
                banner.alpha = bannerFadeAlpha
            }
        }

        val filterBar = state.filterBarRef.get()
        if (filterBar != null) {
            val monetForFilter = scheme ?: GlobalBgWallpaperStore.resolveMonetScheme(decor.context)
            filterBar.updateStyle(monetForFilter, GlobalBgFeature.lastConfig)
            val screenH = decor.resources.displayMetrics.heightPixels
            val bannerH = GlobalBgFeature.computeEffectiveBannerHeightPx(screenH, dp, GlobalBgFeature.lastConfig)
            val bannerOffY = GlobalBgFeature.computeBannerOffsetYPx(dp, GlobalBgFeature.lastConfig).toFloat()
            val bannerBottomPx = (bannerH + bannerOffY).coerceAtLeast(0f)
            val uiScaleF = (GlobalBgFeature.lastConfig?.uiScaleFactor() ?: GlobalBgFeature.cachedUiScaleFactor).coerceIn(0.80f, 1.25f)
            val wantFilterH = HomeConversationFilterBarView.computeBarHeightPx(dp, uiScaleF)
            val curFlp = filterBar.layoutParams as? FrameLayout.LayoutParams
            if (curFlp == null || curFlp.height != wantFilterH || curFlp.gravity != Gravity.TOP) {
                filterBar.layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    wantFilterH,
                    Gravity.TOP
                )
            }
            val taskBarPulledDownF = nativeTab.translationY > (24f * dp)
            val liveScrollF = resolveLiveViewPagerScrollPos(state.viewPagerRef.get())
            val tab0Fade = if (liveScrollF != null) {
                (1f - liveScrollF.coerceIn(0f, 1f))
            } else {
                if (liveTab == 0) 1f else 0f
            }
            val filterAllowed = isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)
            val showFilter = filterAllowed && !desktopOverlayOpen && !taskBarPulledDownF && homeChromeEligible &&
                !hideForOverlay && tab0Fade > 0.02f && nativeTab.translationY <= 4f
            val scrollLayout = resolveFilterBarScrollLayout(decor, state, dp)
            applyFilterBarScrollLayoutToView(
                filterBar = filterBar,
                banner = banner,
                scrollLayout = scrollLayout,
                bannerBottomPx = bannerBottomPx,
                tab0Fade = tab0Fade,
                showFilter = showFilter
            )
        }

        val taskBarCont = state.taskBarContainerRef.get()
        if (taskBarCont != null && taskBarCont.isAttachedToWindow) {
            val wantTbAlpha = when {
                desktopOverlayOpen -> 1f
                nativeTab.translationY <= 4f -> 0f
                else -> ((nativeTab.translationY - 4f) / (28f * dp)).coerceIn(0f, 1f)
            }
            if (kotlin.math.abs(taskBarCont.alpha - wantTbAlpha) > 0.01f) {
                taskBarCont.alpha = wantTbAlpha
            }
        }

        val taskBarPulledDown = !overlayOpen && nativeTab.translationY > (24f * dp)
        val hideDockForChat = chatHostVisible && !enterAnimating && !exitAnimating && !interactiveChatDragging
        val dockSlotAllowed = !GlobalBgFeature.isV2HeadlessActive() && !GlobalBgFeature.isV2SlotDisabled("home_dock")
        val wantVis = if (dockSlotAllowed && !desktopOverlayOpen && !taskBarPulledDown && homeChromeEligible && !hideForOverlay && !hideDockForChat) View.VISIBLE else View.GONE
        if (navBar.visibility != wantVis) {
            navBar.visibility = wantVis
        }
        val wantNavTransY = if (state.selectedTab == 0 && !overlayOpen && !enterAnimating && !exitAnimating && !interactiveChatDragging && nativeTab.translationY > 4f) {
            nativeTab.translationY
        } else {
            0f
        }
        if (kotlin.math.abs(navBar.translationY - wantNavTransY) > 0.5f) {
            navBar.translationY = wantNavTransY
        }

        val wantNavTransX = if ((overlayOpen || interactiveChatDragging) && homeCont != null) {
            homeCont.translationX
        } else {
            0f
        }
        if (kotlin.math.abs(navBar.translationX - wantNavTransX) > 0.5f) {
            navBar.translationX = wantNavTransX
        }

        if (nowMs - state.lastDockPlusSyncMs >= 400L || forcedTab in 0..3) {
            state.lastDockPlusSyncMs = nowMs
            state.cachedDockPlusEnabled = GlobalBgFeature.lastConfig?.isDockPlusButtonEnabled() != false
        }
        navBar.setShowPlusButton(state.cachedDockPlusEnabled)

        val liveScrollPos = preloadedScrollPos ?: resolveLiveViewPagerScrollPos(state.viewPagerRef.get())
        if (!navBar.isScrubbing()) {
            if (liveScrollPos != null) {
                navBar.setLiveScrollPosition(liveScrollPos, liveTab)
            } else {
                navBar.setSelectedTab(liveTab, animate = wantVis == View.VISIBLE)
            }
        }

        if (liveTab != state.lastSweptTab) {
            state.lastSweptTab = liveTab
            state.pendingTabSweep = true
        }
        val settled = liveScrollPos == null || kotlin.math.abs(liveScrollPos - kotlin.math.round(liveScrollPos)) < 0.004f
        if (state.pendingTabSweep && settled && !navBar.isScrubbing() && (nowMs - GlobalBgFeature.lastTouchUptimeMs) >= 180L) {
            state.pendingTabSweep = false
            val vp = state.viewPagerRef.get()
            if (vp != null && vp.isAttachedToWindow) {
                GlobalBgViewStylist.clearNeutralBackgrounds(decor, vp, isNight, dp, depth = 1)
            }
        }

        if (wantVis != View.VISIBLE || (nowMs - state.lastBadgeSyncMs) < 200L) return
        state.lastBadgeSyncMs = nowMs

        val row = nativeTab.getChildAt(0) as? ViewGroup ?: return
        val tabCount = min(4, row.childCount)
        for (i in 0 until tabCount) {
            val slot = row.getChildAt(i) as? ViewGroup ?: continue

            var countText: String? = null
            var hasRedDot = false
            val innerLinear = slot.getChildAt(0) as? ViewGroup
            val iconHolder = innerLinear?.getChildAt(0) as? ViewGroup
            if (iconHolder != null) {
                for (j in 0 until iconHolder.childCount) {
                    val c = iconHolder.getChildAt(j) ?: continue
                    if (c.visibility != View.VISIBLE) continue
                    if (c is TextView) {
                        val t = c.text?.toString()?.trim()
                        if (!t.isNullOrEmpty()) countText = t
                    } else if (c is ImageView && !c.javaClass.name.endsWith("TabIconView")) {
                        hasRedDot = true
                    }
                }
            }
            navBar.updateBadge(i, countText, hasRedDot)
            if (i == 0) {
                val fb = state.filterBarRef.get()
                if (fb != null) {
                    val adapterUnread = resolveFreshAdapterUnreadChats(state)
                    if (adapterUnread >= 0 && (GlobalBgFeature.cachedHomeFilterTab != DxConfig.HOME_FILTER_ALL || countText.isNullOrEmpty())) {
                        fb.setUnreadCount(adapterUnread)
                    } else {
                        fb.setUnreadBadgeText(countText)
                    }
                }
            }
        }
    }

    internal fun isHomeFilterBarActiveNow(cfg: DxConfig? = GlobalBgFeature.lastConfig): Boolean {
        if (GlobalBgFeature.isV2HeadlessActive() || GlobalBgFeature.isV2SlotDisabled("home_banner")) return false
        return cfg?.isHomeFilterBarEnabled() ?: GlobalBgFeature.cachedHomeFilterEnabled
    }

    internal fun isMultiDeviceBannerRow(row: View, dp: Float): Boolean {
        val h = row.height
        if (h > (84 * dp).toInt() || row !is ViewGroup) return false
        val cn = row.javaClass.name
        if (cn.endsWith("ConversationFolderItemView")) return false
        if (cn.contains("MultiDevice", ignoreCase = true) ||
            cn.contains("NetWarn", ignoreCase = true) ||
            cn.contains("OnlineStatus", ignoreCase = true) ||
            cn.contains("Banner", ignoreCase = true)
        ) {
            return true
        }
        if (h <= 0) return false
        fun scanText(v: View, depth: Int): Boolean {
            if (depth > 5) return false
            if (v is TextView) {
                val t = v.text?.toString().orEmpty()
                if (t.contains("已登录") || t.contains("Windows") || t.contains("Mac") || t.contains("iPad") || t.contains("平板") || t.contains("电脑")) {
                    return true
                }
            } else if (v.javaClass.name.endsWith("NoMeasuredTextView")) {
                val t = try { v.javaClass.getMethod("getText").invoke(v)?.toString().orEmpty() } catch (_: Throwable) { "" }
                if (t.contains("已登录") || t.contains("Windows") || t.contains("Mac") || t.contains("iPad") || t.contains("平板") || t.contains("电脑")) {
                    return true
                }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (scanText(c, depth + 1)) return true
                }
            }
            return false
        }
        return scanText(row, 0)
    }

    internal fun isFoldedPinnedChatsBannerMatch(className: String, texts: Iterable<String>): Boolean {
        if (className.endsWith("ConversationFolderItemView")) return false
        if (className.contains("Fold", ignoreCase = true) ||
            className.contains("PlacedTop", ignoreCase = true) ||
            className.contains("TopSession", ignoreCase = true)
        ) {
            return true
        }
        for (raw in texts) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            if (t.contains("个置顶聊天") ||
                t.contains("置顶聊天") ||
                t.contains("收起置顶") ||
                t.contains("折叠的置顶") ||
                t.contains("Sticky on Top", ignoreCase = true) ||
                t.contains("Pinned Chats", ignoreCase = true)
            ) {
                return true
            }
        }
        return false
    }

    internal fun isFoldedPinnedChatsBannerRow(row: View, dp: Float): Boolean {
        val h = row.height
        if (h > (62 * dp).toInt() || row !is ViewGroup) return false
        val cn = row.javaClass.name
        if (cn.endsWith("ConversationFolderItemView")) return false
        if (isFoldedPinnedChatsBannerMatch(cn, emptyList())) return true
        val texts = ArrayList<String>(4)
        fun scanText(v: View, depth: Int): Boolean {
            if (depth > 5) return false
            val t = readTextFromAnyView(v)
            if (!t.isNullOrEmpty()) {
                texts.add(t)
                if (isFoldedPinnedChatsBannerMatch(cn, listOf(t))) return true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (scanText(c, depth + 1)) return true
                }
            }
            return false
        }
        return scanText(row, 0)
    }

    internal fun styleNestedMultiDeviceBannerIfPresent(
        wrapper: View,
        scheme: MaterialMonetScheme?,
        isNight: Boolean,
        dp: Float
    ): Boolean {
        if (wrapper !is ViewGroup) return false
        val wName = wrapper.javaClass.name
        if (wName.endsWith("ConversationFolderItemView") || wName.endsWith("TaskBarContainer")) return false
        var styledAny = false
        for (i in 0 until min(wrapper.childCount, 8)) {
            val sub = wrapper.getChildAt(i) ?: continue
            if (sub.visibility == View.VISIBLE && (isMultiDeviceBannerRow(sub, dp) || isFoldedPinnedChatsBannerRow(sub, dp))) {
                if (sub.background is ConversationGlassCardDrawable) {
                    sub.minimumHeight = 0
                }
                if (scheme != null) {
                    applyMaterialListCard(
                        sub, scheme, isNight, dp,
                        extraLeftPct = 0.032f, extraRightPct = 0.032f,
                        padYDp = 3f, radiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat(),
                        tintChevronColor = scheme.onSurfaceVariant
                    )
                } else {
                    GlobalBgViewStylist.clearRowSubtree(sub, isNight, dp, depth = 0)
                }
                styledAny = true
            }
        }
        if (styledAny) {
            GlobalBgViewStylist.setSentinelBg(wrapper, Color.TRANSPARENT)
        }
        return styledAny
    }

    internal fun restoreMaterialCardIfNeeded(row: View) {
        if (row.background is MaterialListCardDrawable) {
            GlobalBgViewStylist.setSentinelBg(row, Color.TRANSPARENT)
            val origPad = row.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray
            if (origPad != null && origPad.size == 4) {
                row.setPadding(origPad[0], origPad[1], origPad[2], origPad[3])
            }
        }
    }

    private fun stripNestedMaterialCards(v: View, depth: Int = 0) {
        if (depth > 4) return
        if (depth > 0) {
            restoreMaterialCardIfNeeded(v)
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                stripNestedMaterialCards(c, depth + 1)
            }
        }
    }

    internal fun styleContactsM3Row(row: View, scheme: MaterialMonetScheme, isNight: Boolean, dp: Float) {
        if (row.visibility != View.VISIBLE || row.height <= 0) return
        val h = row.height
        val w = row.width

        if (row is LinearLayout && isContactsShortcutHeader(row)) {
            restoreMaterialCardIfNeeded(row)
            stripNestedMaterialCards(row)
            GlobalBgViewStylist.setSentinelBg(row, Color.TRANSPARENT)
            transformContactsShortcutHeader(row, scheme, dp)
            return
        }

        if (row is ViewGroup && row.childCount == 2) {
            val c0 = row.getChildAt(0)
            val c1 = row.getChildAt(1)
            val c0IsHeader = c0 != null && !GlobalBgViewStylist.hasChildImageView(c0) &&
                (c0.visibility != View.VISIBLE || c0.height in 0..(48 * dp).toInt())
            val c1IsContact = c1 != null && c1.visibility == View.VISIBLE &&
                c1.height in (40 * dp).toInt()..(115 * dp).toInt() && GlobalBgViewStylist.hasChildImageView(c1)
            if (c0IsHeader && c1IsContact) {
                restoreMaterialCardIfNeeded(row)
                GlobalBgViewStylist.setSentinelBg(row, Color.TRANSPARENT)
                restoreMaterialCardIfNeeded(c0!!)
                stripNestedMaterialCards(c0)
                if (c0.visibility == View.VISIBLE && c0.height > 0) {
                    GlobalBgViewStylist.clearRowSubtree(c0, isNight, dp, depth = 0)
                    if (w > 0) {
                        val origPad = (c0.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
                            c0.paddingLeft, c0.paddingTop, c0.paddingRight, c0.paddingBottom
                        ).also {
                            c0.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
                            GlobalBgFeature.modifiedViews.add(c0)
                        }
                        val wantL = origPad[0] + (w * 0.032f).toInt()
                        if (c0.paddingLeft != wantL) {
                            c0.setPadding(wantL, origPad[1], origPad[2], origPad[3])
                        }
                    }
                    recolorHeaderAccentText(c0, scheme.primary, bold = true)
                }
                stripNestedMaterialCards(c1!!)
                applyMaterialListCard(c1, scheme, isNight, dp, extraLeftPct = 0.022f, extraRightPct = 0.045f, padYDp = 3f, radiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat(), clipAvatars = true)
                return
            }
        }

        if (h in 1 until (42 * dp).toInt() && !GlobalBgViewStylist.hasChildImageView(row)) {
            restoreMaterialCardIfNeeded(row)
            stripNestedMaterialCards(row)
            GlobalBgViewStylist.clearRowSubtree(row, isNight, dp, depth = 0)
            recolorHeaderAccentText(row, scheme.primary, bold = true)
            return
        }

        if (h in (42 * dp).toInt()..(115 * dp).toInt() && GlobalBgViewStylist.hasChildImageView(row)) {
            stripNestedMaterialCards(row)
            applyMaterialListCard(row, scheme, isNight, dp, extraLeftPct = 0.022f, extraRightPct = 0.045f, padYDp = 3f, radiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat(), clipAvatars = true)
            return
        }

        restoreMaterialCardIfNeeded(row)
        stripNestedMaterialCards(row)
        GlobalBgViewStylist.clearRowSubtree(row, isNight, dp, depth = 0)
    }

    internal fun hasVisibleNativeShortcutChild(headerRoot: LinearLayout): Boolean {
        for (j in 0 until headerRoot.childCount) {
            val sub = headerRoot.getChildAt(j) ?: continue
            if (sub is ContactsShortcutBarView) continue
            if (sub.visibility != View.GONE || sub.height > 0) return true
        }
        return false
    }

    private fun isContactsShortcutHeader(container: LinearLayout): Boolean {
        if (container.findViewWithTag<View>(GlobalBgFeature.TAG_CONTACTS_SHORTCUT_BAR) != null) return true
        if (container.childCount < 3) return false
        var hits = 0
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i) ?: continue
            val texts = collectTextsInSubtree(child, maxDepth = 6)
            for (t in texts) {
                if (t == "新的朋友" || t == "New Friends" ||
                    t == "群聊" || t == "Group Chats" ||
                    t == "公众号" || t == "Official Accounts" ||
                    t == "仅聊天的朋友" || t == "Chats Only" ||
                    t == "标签" || t == "Tags"
                ) {
                    hits++
                    break
                }
            }
            if (hits >= 2) return true
        }
        return false
    }

    private fun collectTextsInSubtree(v: View, maxDepth: Int, depth: Int = 0, out: MutableList<String> = ArrayList()): List<String> {
        if (depth > maxDepth) return out
        if (v is TextView) {
            val t = v.text?.toString()?.trim()
            if (!t.isNullOrEmpty()) out.add(t)
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                collectTextsInSubtree(c, maxDepth, depth + 1, out)
            }
        }
        return out
    }

    private fun findFirstClickableTarget(v: View, maxDepth: Int = 6, depth: Int = 0): View? {
        if (depth > maxDepth) return null
        if (v.isClickable && v !is TextView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                val found = findFirstClickableTarget(c, maxDepth, depth + 1)
                if (found != null) return found
            }
        }
        return if (v.isClickable) v else null
    }

    private fun extractContactsRowBadge(row: View, primaryTitle: String): Pair<String?, Boolean> {
        var countText: String? = null
        var hasDot = false
        fun walk(node: View, d: Int) {
            if (d > 6) return
            if (node is TextView && node.visibility == View.VISIBLE) {
                val t = node.text?.toString()?.trim().orEmpty()
                if (t.isNotEmpty() && t != primaryTitle) {
                    if (t.all { it.isDigit() || it == '+' } && t.length <= 4) {
                        countText = t
                    } else if (node.width in 1..40 && node.height in 1..40) {
                        hasDot = true
                    }
                }
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, d + 1)
                }
            }
        }
        walk(row, 0)
        return countText to hasDot
    }

    private fun triggerNativeContactsShortcut(target: View?, kind: ContactsShortcutKind, ctx: Context) {
        if (target != null && target.isAttachedToWindow) {
            if (fireHiddenClick(target)) return
        }
        val act = unwrapActivity(ctx) ?: return
        when (kind) {
            ContactsShortcutKind.NEW_FRIENDS ->
                WeChatRealDataProvider.startWeChatPluginActivity(act, "subapp", ".ui.friend.FMessageConversationUI")
            ContactsShortcutKind.CHAT_ONLY ->
                WeChatRealDataProvider.startWeChatActivity(act, "com.tencent.mm.ui.contact.OnlyChatContactMgrUI")
            ContactsShortcutKind.GROUP_CHAT ->
                WeChatRealDataProvider.startWeChatActivity(act, "com.tencent.mm.ui.contact.ChatroomContactUI")
            ContactsShortcutKind.TAGS ->
                WeChatRealDataProvider.startWeChatPluginActivity(act, "label", ".ui.ContactLabelManagerUI")
            ContactsShortcutKind.OFFICIAL_ACCOUNTS, ContactsShortcutKind.SERVICE_ACCOUNTS ->
                WeChatRealDataProvider.startWeChatActivity(act, "com.tencent.mm.plugin.brandservice.ui.BrandServiceIndexUI")
            ContactsShortcutKind.ENTERPRISE ->
                WeChatRealDataProvider.startWeChatActivity(act, "com.tencent.mm.ui.contact.OpenIMAddressUI")
            ContactsShortcutKind.MORE -> Unit
        }
    }

    private fun transformContactsShortcutHeader(headerRoot: LinearLayout, scheme: MaterialMonetScheme, dp: Float) {
        val nativeTargets = HashMap<ContactsShortcutKind, WeakReference<View>>()
        var newFriendsBadge: Pair<String?, Boolean> = null to false

        for (i in 0 until headerRoot.childCount) {
            val sub = headerRoot.getChildAt(i) ?: continue
            if (sub is ContactsShortcutBarView) continue

            val texts = collectTextsInSubtree(sub, maxDepth = 7)
            val joined = texts.joinToString("|")
            val matchedKind: ContactsShortcutKind? = when {
                texts.any { it == "新的朋友" || it == "New Friends" } -> ContactsShortcutKind.NEW_FRIENDS
                texts.any { it == "仅聊天的朋友" || it == "Chats Only" } -> ContactsShortcutKind.CHAT_ONLY
                texts.any { it == "群聊" || it == "Group Chats" } -> ContactsShortcutKind.GROUP_CHAT
                texts.any { it == "标签" || it == "Tags" } -> ContactsShortcutKind.TAGS
                texts.any { it == "公众号" || it == "Official Accounts" } -> ContactsShortcutKind.OFFICIAL_ACCOUNTS
                texts.any { it == "服务号" || it == "Service Accounts" } -> ContactsShortcutKind.SERVICE_ACCOUNTS
                joined.contains("企业") || joined.contains("WeCom", ignoreCase = true) || joined.contains("Enterprise", ignoreCase = true) ->
                    ContactsShortcutKind.ENTERPRISE
                else -> null
            }

            if (matchedKind != null) {
                val clickable = findFirstClickableTarget(sub) ?: sub
                if (nativeTargets[matchedKind] == null) {
                    nativeTargets[matchedKind] = WeakReference(clickable)
                }
                if (matchedKind == ContactsShortcutKind.NEW_FRIENDS) {
                    newFriendsBadge = extractContactsRowBadge(sub, "新的朋友")
                }
            }

            if (sub.getTag(GlobalBgFeature.TAG_KEY_ORIG_VIS) == null) {
                sub.setTag(GlobalBgFeature.TAG_KEY_ORIG_VIS, sub.visibility)
                GlobalBgFeature.modifiedViews.add(sub)
            }
            if (sub.visibility != View.GONE) {
                sub.visibility = View.GONE
            }
            if (sub.visibility != View.GONE || sub.height > 0) {
                val lp = sub.layoutParams
                if (lp != null && lp.height != 0) {
                    lp.height = 0
                    sub.layoutParams = lp
                }
                if (sub.alpha != 0f) sub.alpha = 0f
                if (sub is ViewGroup) {
                    for (k in 0 until sub.childCount) {
                        val inner = sub.getChildAt(k) ?: continue
                        if (inner.visibility != View.GONE) {
                            inner.visibility = View.GONE
                        }
                    }
                }
            }
        }

        var bar = headerRoot.findViewWithTag<ContactsShortcutBarView>(GlobalBgFeature.TAG_CONTACTS_SHORTCUT_BAR)
        if (bar == null) {
            bar = ContactsShortcutBarView(headerRoot.context).apply {
                tag = GlobalBgFeature.TAG_CONTACTS_SHORTCUT_BAR
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            headerRoot.addView(bar, 0)
        }

        val ctxRef = WeakReference(headerRoot.context)
        fun makeAction(kind: ContactsShortcutKind, customLabel: String = kind.defaultLabel): ContactsShortcutAction {
            val targetRef = nativeTargets[kind]
            val badge = if (kind == ContactsShortcutKind.NEW_FRIENDS) newFriendsBadge else (null to false)
            return ContactsShortcutAction(
                kind = kind,
                label = customLabel,
                badgeText = badge.first,
                hasRedDot = badge.second,
                onClick = {
                    val c = ctxRef.get() ?: return@ContactsShortcutAction
                    triggerNativeContactsShortcut(targetRef?.get(), kind, c)
                }
            )
        }

        val moreEntries = listOf(
            makeAction(ContactsShortcutKind.NEW_FRIENDS, "新的朋友"),
            makeAction(ContactsShortcutKind.CHAT_ONLY, "仅聊天的朋友"),
            makeAction(ContactsShortcutKind.GROUP_CHAT, "群聊"),
            makeAction(ContactsShortcutKind.TAGS, "标签"),
            makeAction(ContactsShortcutKind.OFFICIAL_ACCOUNTS, "公众号"),
            makeAction(ContactsShortcutKind.SERVICE_ACCOUNTS, "服务号"),
            makeAction(ContactsShortcutKind.ENTERPRISE, "企业用户")
        )

        val topFour = listOf(
            makeAction(ContactsShortcutKind.NEW_FRIENDS, "新的朋友"),
            makeAction(ContactsShortcutKind.GROUP_CHAT, "群聊"),
            makeAction(ContactsShortcutKind.OFFICIAL_ACCOUNTS, "公众号"),
            ContactsShortcutAction(
                kind = ContactsShortcutKind.MORE,
                label = "更多",
                onClick = {
                    val c = ctxRef.get() ?: return@ContactsShortcutAction
                    val act = unwrapActivity(c) ?: return@ContactsShortcutAction
                    ContactsMoreOverlay.show(act, GlobalBgWallpaperStore.resolveMonetScheme(act), moreEntries)
                }
            )
        )

        bar.update(scheme, topFour)
    }

    private fun styleContactsCompositeBlock(vg: ViewGroup, scheme: MaterialMonetScheme, isNight: Boolean, dp: Float) {
        val inner = if (vg.childCount == 1 && vg.getChildAt(0) is ViewGroup) vg.getChildAt(0) as ViewGroup else vg
        GlobalBgViewStylist.setSentinelBg(inner, Color.TRANSPARENT)
        for (i in 0 until inner.childCount) {
            val c = inner.getChildAt(i) ?: continue
            if (c is TextView && !c.text.isNullOrBlank()) {
                GlobalBgViewStylist.setSentinelBg(c, Color.TRANSPARENT)
                val w = inner.width
                if (w > 0) {
                    val origPad = (c.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
                        c.paddingLeft, c.paddingTop, c.paddingRight, c.paddingBottom
                    ).also {
                        c.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
                        GlobalBgFeature.modifiedViews.add(c)
                    }
                    val wantL = origPad[0] + (w * 0.045f).toInt()
                    if (c.paddingLeft != wantL) {
                        c.setPadding(wantL, origPad[1], origPad[2], origPad[3])
                    }
                }
                recolorHeaderAccentText(c, scheme.primary, bold = true)
            } else if (c.height in (42 * dp).toInt()..(80 * dp).toInt() && GlobalBgViewStylist.hasChildImageView(c)) {
                applyMaterialListCard(c, scheme, isNight, dp, extraLeftPct = 0.022f, extraRightPct = 0.045f, padYDp = 3f, radiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat(), clipAvatars = true)
            } else {
                GlobalBgViewStylist.clearRowSubtree(c, isNight, dp, depth = 0)
            }
        }
    }

    internal fun applyConversationBannerTopMargin(convList: ViewGroup, bannerH: Int, dp: Float) {
        val lp = convList.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val origTop = (convList.getTag(GlobalBgFeature.TAG_KEY_ORIG_TOP_MARGIN) as? Int) ?: lp.topMargin.also {
            convList.setTag(GlobalBgFeature.TAG_KEY_ORIG_TOP_MARGIN, it)
            GlobalBgFeature.modifiedViews.add(convList)
        }
        val statusBarH = GlobalBgFeature.cachedStatusBarHeightPx.takeIf { it > 0 } ?: run {
            val res = convList.resources
            val sbId = res.getIdentifier("status_bar_height", "dimen", "android")
            (if (sbId > 0) res.getDimensionPixelSize(sbId) else (36f * dp).toInt()).also {
                GlobalBgFeature.cachedStatusBarHeightPx = it
            }
        }

        val restingNativeHeaderPx = statusBarH + (48f * dp).toInt()
        val wantMargin = origTop + (bannerH - restingNativeHeaderPx + (4f * dp).toInt()).coerceAtLeast(0)
        if (lp.topMargin != wantMargin) {
            lp.topMargin = wantMargin
            convList.layoutParams = lp
        }
    }

    internal fun applyConversationBannerClip(convList: ViewGroup, bannerH: Int, bannerVisible: Boolean) {

        if (MinusOneDrawerOverlay.isShowingOrAnimating(convList.rootView as? ViewGroup)) {
            return
        }

        val isCapsuleBanner = GlobalBgFeature.lastConfig?.getBannerStyle() == DxConfig.BANNER_STYLE_CAPSULE
        if (!bannerVisible || isCapsuleBanner || convList.width <= 0 || convList.height <= 0) {
            if (convList.clipBounds != null) {
                convList.clipBounds = null
            }
            return
        }
        convList.getLocationInWindow(GlobalBgFeature.clipLocBuf)
        val clipTop = (bannerH - GlobalBgFeature.clipLocBuf[1]).coerceIn(0, convList.height)
        val cur = convList.clipBounds
        if (cur == null || cur.left != 0 || cur.top != clipTop || cur.right != convList.width || cur.bottom != convList.height) {
            convList.clipBounds = Rect(0, clipTop, convList.width, convList.height)
        }
    }

    internal fun capturePcBannerIconFromConvList(convList: ViewGroup, dp: Float) {
        for (i in 0 until min(convList.childCount, 10)) {
            val c = convList.getChildAt(i) as? ViewGroup ?: continue
            if (c.visibility != View.VISIBLE || c.height !in (36 * dp).toInt()..(70 * dp).toInt()) continue
            var hasPcText = false
            var iconDrawable: Drawable? = null
            fun walk(v: View, d: Int) {
                if (d > 5) return
                if (v is TextView) {
                    val t = v.text?.toString().orEmpty()
                    if (t.contains("Windows") || t.contains("Mac") || t.contains("电脑") || t.contains("iPad") || t.contains("已登录")) {
                        hasPcText = true
                    }
                } else if (v is ImageView && v.drawable != null && iconDrawable == null) {
                    iconDrawable = v.drawable
                } else if (v is ViewGroup) {
                    for (j in 0 until v.childCount) {
                        v.getChildAt(j)?.let { walk(it, d + 1) }
                    }
                }
            }
            walk(c, 0)
            if (hasPcText && iconDrawable != null) {
                WeChatRealDataProvider.capturePcLoginIcon(iconDrawable)
                return
            }
        }
    }

    internal fun isMeTabPullDownList(listVg: ViewGroup, dp: Float): Boolean {
        if (listVg.childCount == 0) return false
        val first = listVg.getChildAt(0) ?: return false
        return TabPurifyEngine.isMeProfileHeader(first, dp)
    }

    internal fun readTextFromAnyView(v: View): String? {
        if (v is TextView) return v.text?.toString()?.replace('\u00A0', ' ')?.trim()
        if (v.javaClass.name.endsWith("NoMeasuredTextView")) {
            return try {
                (v.javaClass.getMethod("getText").invoke(v) as? CharSequence)
                    ?.toString()?.replace('\u00A0', ' ')?.trim()
            } catch (_: Throwable) {
                null
            }
        }
        return null
    }

    private fun extractWechatIdFromLabelView(v: View, rawTxt: String): String? {
        val lower = rawTxt.lowercase(java.util.Locale.US)
        val isIdLine = rawTxt.startsWith("微信号") ||
            lower.startsWith("wechat id") ||
            lower.startsWith("id:") ||
            rawTxt.startsWith("ID：")
        if (!isIdLine) return null
        val stripped = WeChatRealDataProvider.normalizeWechatIdText(rawTxt)
        if (stripped.isNotEmpty()) return stripped

        val p = v.parent as? ViewGroup ?: return null
        val idx = p.indexOfChild(v)
        if (idx >= 0) {
            for (j in (idx + 1) until p.childCount) {
                val sib = p.getChildAt(j) ?: continue
                val sibTxt = readTextFromAnyView(sib)?.takeIf { it.isNotEmpty() } ?: continue
                val norm = WeChatRealDataProvider.normalizeWechatIdText(sibTxt)
                if (norm.isNotEmpty()) return norm
            }
        }
        return null
    }

    private fun captureProfileFromMeHeader(header: View, dp: Float) {
        var nick: String? = null
        var wechatAlias: String? = null
        var avatarDrawable: Drawable? = null
        fun walk(v: View, d: Int) {
            if (d > 12) return
            if (v.tag == GlobalBgFeature.TAG_ME_CENTERED_HEADER) return
            if (avatarDrawable == null && v is ImageView && !v.javaClass.name.endsWith("WeImageView") &&
                v.width in (48 * dp).toInt()..(96 * dp).toInt() && kotlin.math.abs(v.width - v.height) <= (6 * dp).toInt()
            ) {
                avatarDrawable = v.drawable
                applyUnifiedAvatarClip(v)
            }
            val t = readTextFromAnyView(v)
            if (!t.isNullOrEmpty()) {
                val extractedId = extractWechatIdFromLabelView(v, t)
                if (!extractedId.isNullOrEmpty()) {
                    if (wechatAlias.isNullOrEmpty() || wechatAlias!!.startsWith("wxid_", ignoreCase = true)) {
                        wechatAlias = extractedId
                    }
                } else if (nick == null && v.javaClass.name.endsWith("NoMeasuredTextView") &&
                    !t.startsWith("ID:") && !t.startsWith("微信号") &&
                    !TabPurifyEngine.isMeStatusPillText(t)
                ) {
                    nick = t
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walk(c, d + 1)
                }
            }
        }
        walk(header, 0)
        val d = avatarDrawable
        if (d is android.graphics.drawable.BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled) {
            WeChatRealDataProvider.updateSelfAvatarBitmap(d.bitmap)
        }
        WeChatRealDataProvider.updateFromMeTab(nick, d, wechatAlias)
    }

    private data class MeHeaderExtractedInfo(
        val nickname: String,
        val wechatId: String,
        val statusText: String,
        val avatarBmp: Bitmap?,
        val avatarClickRef: WeakReference<View>?,
        val qrClickRef: WeakReference<View>?,
        val statusClickRef: WeakReference<View>?
    )

    private fun isFriendStatusCountText(raw: String): Boolean {
        val t = raw.trim().replace(" ", "")
        val lower = t.lowercase(java.util.Locale.US)
        return t.endsWith("个朋友") || t.endsWith("位朋友") || t.endsWith("位好友") || t.endsWith("个好友") ||
            lower.endsWith("friends") || lower.endsWith("friend")
    }

    private fun isMeStatusResourceName(resName: String): Boolean {
        if (resName.isEmpty() || resName.contains("status_bar") || resName.contains("statusbar")) return false
        return resName.contains("text_status") ||
            resName.contains("more_tab_status") ||
            resName.contains("status_container") ||
            resName.contains("status_layout") ||
            resName.contains("status_btn") ||
            resName.contains("status_pill") ||
            resName.contains("status_view") ||
            resName.contains("status_icon") ||
            resName.contains("status_entry")
    }

    private fun findBestClickableTarget(v: View, stopAt: View?): View? {
        if (v.isClickable) return v
        var cur: View? = v.parent as? View
        var hops = 0
        while (cur != null && cur !== stopAt && hops++ < 4) {
            if (cur is ListView || cur.javaClass.name.contains("RecyclerView") || cur.javaClass.name.endsWith("PullDownListView")) {
                break
            }
            if (cur.isClickable) return cur
            cur = cur.parent as? View
        }
        fun findDown(node: View, depth: Int): View? {
            if (depth > 3) return null
            if (node.isClickable) return node
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    findDown(c, depth + 1)?.let { return it }
                }
            }
            return null
        }
        return findDown(v, 0)
    }

    private fun collectOuterNativeMeStatusContainers(headerRoot: ViewGroup, dp: Float): List<View> {
        val found = ArrayList<View>(3)
        val maxH = (116f * dp).toInt()

        fun looksLikeStatusSubtree(v: View, depth: Int): Boolean {
            if (depth > 5) return false
            if (v.tag == GlobalBgFeature.TAG_ME_CENTERED_HEADER || v.tag == MePersonalHubView.VIEW_TAG ||
                v.tag == GlobalBgFeature.TAG_FLOATING_NAV || v.tag == GlobalBgFeature.TAG_MONET_BANNER
            ) {
                return false
            }
            val resName = GlobalBgViewStylist.resolveCachedResEntryName(v)
            if (isMeStatusResourceName(resName)) return true
            val txt = readTextFromAnyView(v)
            if (!txt.isNullOrEmpty()) {
                if (TabPurifyEngine.isMeStatusPillText(txt) ||
                    txt.contains("状态") ||
                    txt.equals("Status", ignoreCase = true) ||
                    txt.equals("+ Status", ignoreCase = true)
                ) {

                    if (TabPurifyEngine.matchMeItemId(txt) == null && txt.length <= 20) {
                        return true
                    }
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (looksLikeStatusSubtree(c, depth + 1)) return true
                }
            }
            return false
        }

        fun containsAnyStandardMeRow(v: View, depth: Int): Boolean {
            if (depth > 4) return false
            val txt = readTextFromAnyView(v)
            if (!txt.isNullOrEmpty() && TabPurifyEngine.matchMeItemId(txt) != null) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (containsAnyStandardMeRow(c, depth + 1)) return true
                }
            }
            return false
        }

        var ancestor: ViewGroup? = headerRoot.parent as? ViewGroup
        var level = 0
        while (ancestor != null && level < 2) {
            val childLimit = if (level == 0) min(ancestor.childCount, 3) else ancestor.childCount
            for (i in 0 until childLimit) {
                val sib = ancestor.getChildAt(i) ?: continue
                if (sib === headerRoot || sib.tag == GlobalBgFeature.TAG_ME_CENTERED_HEADER ||
                    sib.tag == MePersonalHubView.VIEW_TAG ||
                    sib.tag == GlobalBgFeature.TAG_FLOATING_NAV ||
                    sib.tag == GlobalBgFeature.TAG_MONET_BANNER ||
                    sib.tag == GlobalBgFeature.TAG_BG_LAYER
                ) {
                    continue
                }
                val cn = sib.javaClass.name
                if (sib is ListView || cn.endsWith("PullDownListView") || cn.contains("RecyclerView") ||
                    cn.startsWith("com.example.dx.")
                ) {
                    continue
                }

                val sibH = sib.height.takeIf { it > 0 } ?: sib.measuredHeight
                if (sibH > maxH) continue
                if (containsAnyStandardMeRow(sib, 0)) continue
                if (looksLikeStatusSubtree(sib, 0)) {
                    if (found.none { it === sib }) found.add(sib)
                }
            }
            ancestor = ancestor.parent as? ViewGroup
            level++
        }
        return found
    }

    internal fun restoreOuterNativeMeStatusContainers(headerRoot: ViewGroup) {
        @Suppress("UNCHECKED_CAST")
        val tracked = headerRoot.getTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS) as? List<WeakReference<View>>
        if (tracked != null) {
            for (ref in tracked) {
                val v = ref.get() ?: continue
                val origVis = v.getTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS) as? Int
                if (origVis != null) {
                    if (v.visibility != origVis) v.visibility = origVis
                    v.setTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS, null)
                }
            }
            headerRoot.setTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS, null)
        }
    }

    private fun extractMeHeaderNativeInfo(
        headerRoot: ViewGroup,
        outerStatusViews: List<View>,
        dp: Float
    ): MeHeaderExtractedInfo {
        var nick = ""
        var wxId = ""
        var statusTxt = ""
        var fallbackStatusTxt = ""
        var avatarView: ImageView? = null
        var profileClickable: View? = null
        var qrClickable: View? = null
        var statusClickable: View? = null
        var fallbackStatusClickable: View? = null
        val screenW = headerRoot.resources.displayMetrics.widthPixels

        fun inspectStatusCandidate(v: View, txt: String?, stopRoot: View?) {
            val resName = GlobalBgViewStylist.resolveCachedResEntryName(v)
            val resMatch = isMeStatusResourceName(resName)
            val cleanTxt = txt?.trim().orEmpty()
            val textMatch = cleanTxt.isNotEmpty() && (
                TabPurifyEngine.isMeStatusPillText(cleanTxt) ||
                    cleanTxt.contains("状态") ||
                    cleanTxt.equals("Status", ignoreCase = true) ||
                    cleanTxt.equals("+ Status", ignoreCase = true)
                )
            if (!resMatch && !textMatch) return

            val isFriendCount = isFriendStatusCountText(cleanTxt)
            val clickTarget = findBestClickableTarget(v, stopRoot)
            if (!isFriendCount) {
                if (cleanTxt.isNotEmpty() && statusTxt.isEmpty()) {
                    statusTxt = cleanTxt
                }
                if (clickTarget != null && statusClickable == null) {
                    statusClickable = clickTarget
                }
            } else {
                if (cleanTxt.isNotEmpty() && fallbackStatusTxt.isEmpty()) {
                    fallbackStatusTxt = cleanTxt
                }
                if (clickTarget != null && fallbackStatusClickable == null) {
                    fallbackStatusClickable = clickTarget
                }
            }
        }

        fun walk(v: View, depth: Int) {
            if (depth > 12 || v.tag == GlobalBgFeature.TAG_ME_CENTERED_HEADER) return
            val cn = v.javaClass.name
            if (avatarView == null && v is ImageView && !cn.endsWith("WeImageView") &&
                v.drawable != null &&
                (v.width in (44 * dp).toInt()..(96 * dp).toInt() || v.layoutParams?.width in (44 * dp).toInt()..(96 * dp).toInt())
            ) {
                avatarView = v
                if (v.isClickable) profileClickable = v
            } else if (qrClickable == null && v is ImageView && cn.endsWith("WeImageView") &&
                v.width in (10 * dp).toInt()..(38 * dp).toInt() && v.left >= (screenW * 0.45f).toInt()
            ) {
                val p = v.parent as? View
                qrClickable = if (v.isClickable) v else if (p?.isClickable == true) p else v
            }

            val txt = readTextFromAnyView(v)
            inspectStatusCandidate(v, txt, headerRoot)

            if (!txt.isNullOrEmpty()) {
                val extractedId = extractWechatIdFromLabelView(v, txt)
                when {
                    !extractedId.isNullOrEmpty() -> {
                        if (wxId.isEmpty() || wxId.startsWith("wxid_", ignoreCase = true)) {
                            wxId = extractedId
                        }
                        WeChatRealDataProvider.updateWechatAlias(extractedId)
                    }
                    TabPurifyEngine.isMeStatusPillText(txt) || txt.contains("状态") -> {

                    }
                    cn.endsWith("NoMeasuredTextView") -> {
                        if (nick.isEmpty() && !txt.startsWith("微信号") && !txt.startsWith("ID:")) nick = txt
                    }
                    else -> {
                        val resName = GlobalBgViewStylist.resolveCachedResEntryName(v)
                        if (nick.isEmpty() && txt.length in 1..28 && !isMeStatusResourceName(resName)) {
                            nick = txt
                        } else if (statusTxt.isEmpty() && txt != nick && txt.length in 2..40 &&
                            !txt.startsWith("微信号") && !txt.startsWith("ID:") &&
                            !isFriendStatusCountText(txt) &&
                            isMeStatusResourceName(resName)
                        ) {
                            statusTxt = txt
                        }
                    }
                }
            }

            if (profileClickable == null && v !== headerRoot && v.isClickable && v is ViewGroup && depth <= 3) {
                profileClickable = v
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            }
        }
        walk(headerRoot, 0)

        fun walkOuterStatus(v: View, depth: Int, root: View) {
            if (depth > 6) return
            val txt = readTextFromAnyView(v)
            inspectStatusCandidate(v, txt, root.parent as? View)
            if (statusTxt.isEmpty() && !txt.isNullOrEmpty() && txt.length in 1..30 && !isFriendStatusCountText(txt)) {
                statusTxt = txt
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walkOuterStatus(c, depth + 1, root)
                }
            }
        }
        for (sv in outerStatusViews) {
            walkOuterStatus(sv, 0, sv)
            if (statusClickable == null) {
                statusClickable = findBestClickableTarget(sv, sv.parent as? View) ?: sv
            }
        }

        val prof = WeChatRealDataProvider.readProfile(headerRoot.context)
        val providerDisplayId = WeChatRealDataProvider.getDisplayWechatId(headerRoot.context)
        val resolvedNick = nick.ifBlank { prof.nickname }

        val resolvedId = when {
            wxId.isNotBlank() && !wxId.startsWith("wxid_", ignoreCase = true) -> wxId
            providerDisplayId.isNotBlank() && !providerDisplayId.startsWith("wxid_", ignoreCase = true) -> providerDisplayId
            wxId.isNotBlank() -> wxId
            providerDisplayId.isNotBlank() -> providerDisplayId
            else -> prof.username
        }
        val liveBmp = (avatarView?.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
            ?.takeIf { !it.isRecycled }
            ?: prof.avatarBitmap
            ?: WeChatRealDataProvider.loadSelfAvatarBitmap(headerRoot.context)
        val bestProfileTarget = profileClickable ?: avatarView ?: headerRoot
        val bestQrTarget = qrClickable ?: bestProfileTarget
        val bestStatusTarget = statusClickable ?: fallbackStatusClickable
        return MeHeaderExtractedInfo(
            nickname = resolvedNick,
            wechatId = resolvedId,
            statusText = statusTxt.ifBlank { "+ 状态" },
            avatarBmp = liveBmp,
            avatarClickRef = WeakReference(bestProfileTarget),
            qrClickRef = WeakReference(bestQrTarget),
            statusClickRef = bestStatusTarget?.let { WeakReference(it) }
        )
    }

    private fun syncCenteredMeHeaderLayout(
        headerRoot: ViewGroup?,
        scheme: MaterialMonetScheme,
        isNight: Boolean,
        dp: Float,
        enabled: Boolean
    ) {
        if (headerRoot == null) return
        val existing = headerRoot.findViewWithTag<LinearLayout>(GlobalBgFeature.TAG_ME_CENTERED_HEADER)

        if (!enabled) {
            if (existing != null) {
                headerRoot.removeView(existing)
            }
            restoreOuterNativeMeStatusContainers(headerRoot)
            @Suppress("UNCHECKED_CAST")
            val savedVis = headerRoot.getTag(GlobalBgFeature.TAG_KEY_ME_CENTERED_ORIG) as? Map<Int, Int>
            if (savedVis != null) {
                for (i in 0 until headerRoot.childCount) {
                    val c = headerRoot.getChildAt(i) ?: continue
                    val origV = savedVis[System.identityHashCode(c)]
                    if (origV != null && c.visibility != origV) {
                        c.visibility = origV
                    }
                }
                headerRoot.setTag(GlobalBgFeature.TAG_KEY_ME_CENTERED_ORIG, null)
            }
            val origDim = headerRoot.getTag(GlobalBgFeature.TAG_KEY_ME_HEADER_ORIG_DIM) as? IntArray
            if (origDim != null && origDim.size == 2) {
                headerRoot.minimumHeight = origDim[0]
                headerRoot.layoutParams?.let { lp ->
                    if (lp.height != origDim[1]) {
                        lp.height = origDim[1]
                        headerRoot.layoutParams = lp
                    }
                }
                headerRoot.setTag(GlobalBgFeature.TAG_KEY_ME_HEADER_ORIG_DIM, null)
            }
            return
        }

        val outerStatusViews = collectOuterNativeMeStatusContainers(headerRoot, dp)
        val info = extractMeHeaderNativeInfo(headerRoot, outerStatusViews, dp)

        @Suppress("UNCHECKED_CAST")
        val savedMap = (headerRoot.getTag(GlobalBgFeature.TAG_KEY_ME_CENTERED_ORIG) as? MutableMap<Int, Int>)
            ?: HashMap<Int, Int>().also {
                headerRoot.setTag(GlobalBgFeature.TAG_KEY_ME_CENTERED_ORIG, it)
                GlobalBgFeature.modifiedViews.add(headerRoot)
            }
        for (i in 0 until headerRoot.childCount) {
            val c = headerRoot.getChildAt(i) ?: continue
            if (c.tag == GlobalBgFeature.TAG_ME_CENTERED_HEADER) continue
            val idKey = System.identityHashCode(c)
            if (!savedMap.containsKey(idKey)) {
                savedMap[idKey] = c.visibility
            }
            if (c.visibility != View.GONE) {
                c.visibility = View.GONE
            }
        }

        if (outerStatusViews.isNotEmpty()) {
            @Suppress("UNCHECKED_CAST")
            val trackedList = (headerRoot.getTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS) as? MutableList<WeakReference<View>>)
                ?: ArrayList<WeakReference<View>>().also {
                    headerRoot.setTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS, it)
                    GlobalBgFeature.modifiedViews.add(headerRoot)
                }
            for (sv in outerStatusViews) {
                if (sv.getTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS) == null) {
                    sv.setTag(GlobalBgFeature.TAG_KEY_ME_STATUS_ORIG_VIS, sv.visibility)
                    GlobalBgFeature.modifiedViews.add(sv)
                    if (trackedList.none { it.get() === sv }) {
                        trackedList.add(WeakReference(sv))
                    }
                }
                if (sv.visibility != View.GONE) {
                    sv.visibility = View.GONE
                }
            }
        }

        if (headerRoot.getTag(GlobalBgFeature.TAG_KEY_ME_HEADER_ORIG_DIM) == null) {
            headerRoot.setTag(
                GlobalBgFeature.TAG_KEY_ME_HEADER_ORIG_DIM,
                intArrayOf(headerRoot.minimumHeight, headerRoot.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT)
            )
            GlobalBgFeature.modifiedViews.add(headerRoot)
        }
        if (headerRoot.minimumHeight != 0) headerRoot.minimumHeight = 0
        headerRoot.layoutParams?.let { lp ->
            if (lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                headerRoot.layoutParams = lp
            }
        }

        val uiScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f)
        val statusBarH = GlobalBgFeature.cachedStatusBarHeightPx.takeIf { it > 0 } ?: run {
            val sbId = headerRoot.resources.getIdentifier("status_bar_height", "dimen", "android")
            (if (sbId > 0) headerRoot.resources.getDimensionPixelSize(sbId) else (34f * dp).toInt()).also {
                GlobalBgFeature.cachedStatusBarHeightPx = it
            }
        }
        val hideStatus = GlobalBgFeature.lastConfig?.isMeItemHidden(DxConfig.PURIFY_ME_STATUS) == true

        val avatarDiamPx = (78f * dp).toInt()
        val primaryInk = if (isNight) 0xFFF5F7FA.toInt() else scheme.onSurface
        val secondaryInk = if (isNight) 0xC8E2E8F0.toInt() else scheme.onSurfaceVariant
        val mutedInk = if (isNight) 0xB8CBD5E1.toInt() else ((0xCC shl 24) or (scheme.onSurfaceVariant and 0x00FFFFFF))
        val ctx = headerRoot.context

        val container = existing ?: LinearLayout(ctx).apply {
            tag = GlobalBgFeature.TAG_ME_CENTERED_HEADER
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            layoutParams = RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                addRule(RelativeLayout.ALIGN_PARENT_TOP)
                addRule(RelativeLayout.CENTER_HORIZONTAL)
            }

            addView(MeCenteredAvatarView(ctx).apply {
                tag = "dx_me_c_avatar"
                layoutParams = LinearLayout.LayoutParams(avatarDiamPx, avatarDiamPx)
            })

            addView(TextView(ctx).apply {
                tag = "dx_me_c_nick"
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTypeface(Typeface.DEFAULT_BOLD)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })

            addView(LinearLayout(ctx).apply {
                tag = "dx_me_c_id_row"
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
                addView(TextView(ctx).apply {
                    tag = "dx_me_c_id"
                    gravity = Gravity.CENTER
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(TextView(ctx).apply {
                    tag = "dx_me_c_qr"
                    text = " ⊞ ›"
                    gravity = Gravity.CENTER
                    setPadding((4f * dp).toInt(), (2f * dp).toInt(), (4f * dp).toInt(), (2f * dp).toInt())
                })
            })

            addView(TextView(ctx).apply {
                tag = "dx_me_c_status"
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })

            headerRoot.addView(this)
        }

        val padTop = statusBarH + (18f * dp * uiScale).toInt()
        val padBot = (14f * dp * uiScale).toInt()
        val padH = (24f * dp).toInt()
        if (container.paddingLeft != padH || container.paddingTop != padTop ||
            container.paddingRight != padH || container.paddingBottom != padBot
        ) {
            container.setPadding(padH, padTop, padH, padBot)
        }
        if (headerRoot.paddingTop != 0 || headerRoot.paddingBottom != 0) {
            headerRoot.setPadding(headerRoot.paddingLeft, 0, headerRoot.paddingRight, 0)
        }

        val fireProfileClick: () -> Unit = {
            val target = info.avatarClickRef?.get()
            if (target != null && fireHiddenClick(target)) {

            } else {
                unwrapActivity(ctx)?.let { act ->
                    WeChatRealDataProvider.startWeChatActivity(
                        act,
                        "com.tencent.mm.plugin.setting.ui.setting.SettingsPersonalInfoUI"
                    )
                }
            }
        }
        val fireQrClick: () -> Unit = {
            val target = info.qrClickRef?.get()
            if (target != null && fireHiddenClick(target)) {

            } else {
                unwrapActivity(ctx)?.let { act ->
                    WeChatRealDataProvider.startWeChatActivity(
                        act,
                        "com.tencent.mm.plugin.setting.ui.setting.SelfQRCodeUI",
                        "com.tencent.mm.plugin.setting.ui.setting.SettingsPersonalInfoUI"
                    )
                }
            }
        }

        container.setOnClickListener { fireProfileClick() }

        val avView = container.findViewWithTag<MeCenteredAvatarView>("dx_me_c_avatar")
        if (avView != null) {
            val lp = avView.layoutParams as? LinearLayout.LayoutParams
            if (lp != null && (lp.width != avatarDiamPx || lp.height != avatarDiamPx)) {
                lp.width = avatarDiamPx
                lp.height = avatarDiamPx
                avView.layoutParams = lp
            }
            avView.update(info.avatarBmp, info.nickname, isNight, scheme)
            avView.setOnClickListener { fireProfileClick() }
        }

        val nickTv = container.findViewWithTag<TextView>("dx_me_c_nick")
        if (nickTv != null) {
            val lp = nickTv.layoutParams as? LinearLayout.LayoutParams
            val wantTopM = (8f * dp * uiScale).toInt()
            if (lp != null && lp.topMargin != wantTopM) {
                lp.topMargin = wantTopM
                nickTv.layoutParams = lp
            }
            val displayNick = if (PrivacyBlurEngine.isActive()) "微信用户" else info.nickname
            if (nickTv.text?.toString() != displayNick) nickTv.text = displayNick
            nickTv.setTextColor(primaryInk)
            nickTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18.5f)
            DxFontManager.applyToTextView(nickTv)
            nickTv.setOnClickListener { fireProfileClick() }
        }

        val idRow = container.findViewWithTag<LinearLayout>("dx_me_c_id_row")
        val idTv = container.findViewWithTag<TextView>("dx_me_c_id")
        val qrTv = container.findViewWithTag<TextView>("dx_me_c_qr")
        if (idRow != null && idTv != null && qrTv != null) {
            val lp = idRow.layoutParams as? LinearLayout.LayoutParams
            val wantTopM = (4f * dp * uiScale).toInt()
            if (lp != null && lp.topMargin != wantTopM) {
                lp.topMargin = wantTopM
                idRow.layoutParams = lp
            }
            val displayId = if (PrivacyBlurEngine.isActive()) "••••••••" else info.wechatId.ifBlank { "查看个人资料" }
            if (idTv.text?.toString() != displayId) idTv.text = displayId
            idTv.setTextColor(secondaryInk)
            idTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13.0f)
            DxFontManager.applyToTextView(idTv)
            qrTv.setTextColor(mutedInk)
            qrTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.5f)
            DxFontManager.applyToTextView(qrTv)
            idRow.setOnClickListener { fireQrClick() }
            qrTv.setOnClickListener { fireQrClick() }
        }

        val statusTv = container.findViewWithTag<TextView>("dx_me_c_status")
        if (statusTv != null) {
            if (hideStatus) {
                if (statusTv.visibility != View.GONE) statusTv.visibility = View.GONE
            } else {
                if (statusTv.visibility != View.VISIBLE) statusTv.visibility = View.VISIBLE
                val lp = statusTv.layoutParams as? LinearLayout.LayoutParams
                val wantTopM = (8f * dp * uiScale).toInt()
                if (lp != null && lp.topMargin != wantTopM) {
                    lp.topMargin = wantTopM
                    statusTv.layoutParams = lp
                }
                val statusLabel = info.statusText.ifBlank { "+ 状态" }
                if (statusTv.text?.toString() != statusLabel) statusTv.text = statusLabel
                statusTv.setTextColor(secondaryInk)
                statusTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12.0f)
                val sPadH = (12f * dp * uiScale).toInt().coerceAtLeast((8f * dp).toInt())
                val sPadV = (4f * dp * uiScale).toInt().coerceAtLeast((3f * dp).toInt())
                if (statusTv.paddingLeft != sPadH || statusTv.paddingTop != sPadV ||
                    statusTv.paddingRight != sPadH || statusTv.paddingBottom != sPadV
                ) {
                    statusTv.setPadding(sPadH, sPadV, sPadH, sPadV)
                }

                val pillFill = ((if (isNight) 0xB8 else 0xD8) shl 24) or (scheme.cardSurface and 0x00FFFFFF)
                val pillStroke = ((if (isNight) 0x88 else 0xB0) shl 24) or (scheme.outlineVariant and 0x00FFFFFF)
                statusTv.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * dp
                    setColor(pillFill)
                    setStroke(max(1, (1.0f * dp).toInt()), pillStroke)
                }
                DxFontManager.applyToTextView(statusTv)
                statusTv.setOnClickListener {
                    val stTarget = info.statusClickRef?.get()
                    if (stTarget != null && fireHiddenClick(stTarget)) {

                    } else {
                        unwrapActivity(ctx)?.let { act ->
                            WeChatRealDataProvider.startWeChatActivity(
                                act,
                                "com.tencent.mm.plugin.textstatus.ui.TextStatusDoWhatActivityV2",
                                "com.tencent.mm.plugin.textstatus.ui.TextStatusDoWhatActivity"
                            )
                        }
                    }
                }
            }
        }
    }

    internal fun styleDiscoverMeM3Row(row: View, scheme: MaterialMonetScheme, isNight: Boolean, dp: Float) {
        val h = row.height
        if (TabPurifyEngine.isMeProfileHeader(row, dp)) {
            captureProfileFromMeHeader(row, dp)
            restoreMaterialCardIfNeeded(row)
            GlobalBgViewStylist.clearRowSubtree(row, isNight, dp, depth = 0)
            syncCenteredMeHeaderLayout(row as? ViewGroup, scheme, isNight, dp, enabled = GlobalBgFeature.cachedMeAvatarCentered)
            return
        }

        val actName = unwrapActivity(row.context)?.javaClass?.simpleName.orEmpty()
        val screenW = row.resources.displayMetrics.widthPixels
        val isNarrowGridCell = row.width in 1 until (screenW * 0.72f).toInt()
        val isMallOrWallet = actName.contains("MallIndex") || actName.contains("Wallet")
        if (h in (42 * dp).toInt()..(96 * dp).toInt() && GlobalBgViewStylist.hasNonEmptyTextView(row) && !isNarrowGridCell && !isMallOrWallet) {
            applyMaterialListCard(row, scheme, isNight, dp, extraLeftPct = 0.022f, extraRightPct = 0.022f, padYDp = 3.5f, radiusDp = GlobalBgFeature.cachedGlobalCardRadiusDp.toFloat(), tintChevronColor = scheme.onSurfaceVariant, clipRightAvatar = true)
            return
        }
        restoreMaterialCardIfNeeded(row)
        GlobalBgViewStylist.clearRowSubtree(row, isNight, dp, depth = 0)
    }

    internal fun applyMaterialListCard(
        row: View,
        scheme: MaterialMonetScheme,
        isNight: Boolean,
        dp: Float,
        extraLeftPct: Float,
        extraRightPct: Float,
        padYDp: Float,
        radiusDp: Float,
        tintChevronColor: Int? = null,
        clipAvatars: Boolean = false,
        clipRightAvatar: Boolean = false
    ) {
        stripNestedMaterialCards(row)
        val uiScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.82f, 1.20f)
        val effRadiusDp = (radiusDp * uiScale).coerceIn(0f, 36f)
        val effPadYDp = (padYDp * uiScale).coerceIn(1.5f, 8f)
        val sideMarginRatio = (GlobalBgFeature.cachedChatCardMarginXPct.coerceIn(0, 18) / 100f).coerceIn(0f, 0.14f)
        val cur = row.background
        if (cur is MaterialListCardDrawable) {
            if (cur.updateColor(scheme.cardSurface, effRadiusDp, sideMarginRatio)) row.invalidate()
        } else {
            if (row.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
                row.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, cur ?: NullBgSentinel)
                GlobalBgFeature.modifiedViews.add(row)
            }
            row.background = MaterialListCardDrawable(scheme.cardSurface, dp, sideMarginRatio, effPadYDp, effRadiusDp)
        }
        val origPad = (row.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
            row.paddingLeft, row.paddingTop, row.paddingRight, row.paddingBottom
        ).also {
            row.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
            GlobalBgFeature.modifiedViews.add(row)
        }
        val rowW = if (row.width > 0) row.width else row.resources.displayMetrics.widthPixels
        if (rowW > 0) {

            val cardInsetPx = (rowW * sideMarginRatio).toInt()
            val insetPadPx = (14f * dp * uiScale).toInt().coerceIn((10f * dp).toInt(), (20f * dp).toInt())
            val minInsetL = cardInsetPx + insetPadPx
            val minInsetR = cardInsetPx + insetPadPx
            val wantL = max(origPad[0] + max(cardInsetPx, (rowW * extraLeftPct).toInt()), minInsetL)
            val wantR = max(origPad[2] + max(cardInsetPx, (rowW * extraRightPct).toInt()), minInsetR)
            if (row.paddingLeft != wantL || row.paddingRight != wantR) {
                row.setPadding(wantL, origPad[1], wantR, origPad[3])
            }
        }
        val avHalo = if (clipAvatars) {
            if (scheme.isDark) scheme.primary else scheme.outlineVariant
        } else {
            null
        }
        if (row is ViewGroup) {
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i) ?: continue
                GlobalBgViewStylist.clearConversationCardInner(
                    c, isNight, dp, depth = 0,
                    tintChevronColor = tintChevronColor,
                    avatarHaloColor = avHalo,
                    clipRightAvatar = clipRightAvatar,
                    rowRoot = row
                )
            }
        }
    }

    private fun recolorHeaderAccentText(v: View, accentColor: Int, bold: Boolean = false, depth: Int = 0) {
        if (depth > 5) return
        if (v is TextView && !v.text.isNullOrBlank()) {
            GlobalBgViewStylist.saveOriginalTextColorOnce(v, v.currentTextColor)
            if (v.currentTextColor != accentColor) {
                v.setTextColor(accentColor)
            }
            if (bold && v.typeface?.isBold != true) {
                v.setTypeface(v.typeface, Typeface.BOLD)
            }
            return
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                recolorHeaderAccentText(c, accentColor, bold, depth + 1)
            }
        }
    }

    internal data class FilterBarScrollLayout(
        val scrollPx: Int,
        val translationY: Float,
        val alpha: Float,
        val visibleAndInteractive: Boolean,
        val dynamicClearanceBottomPx: Int
    )

    internal fun computeFilterBarScrollOffset(
        firstVisiblePosition: Int,
        firstChildTop: Int?,
        listPaddingTop: Int,
        bannerBottomPx: Float,
        filterReservePx: Int,
        dp: Float,
        isTaskBarHeader0: Boolean = false,
        taskBarBottom: Int? = null,
        taskBarRestBottom: Int = 0
    ): FilterBarScrollLayout {
        val safeReserve = filterReservePx.coerceAtLeast(1)
        val scrollPx: Int
        val pullDownPx: Int
        if (firstVisiblePosition > 0) {
            scrollPx = safeReserve + 100
            pullDownPx = 0
        } else if (isTaskBarHeader0 && taskBarBottom != null) {

            scrollPx = (taskBarRestBottom - taskBarBottom).coerceAtLeast(0)
            pullDownPx = (taskBarBottom - taskBarRestBottom).coerceAtLeast(0)
        } else if (firstChildTop != null) {
            scrollPx = (listPaddingTop - firstChildTop).coerceAtLeast(0)
            pullDownPx = 0
        } else {
            scrollPx = 0
            pullDownPx = 0
        }
        val baseTopY = (bannerBottomPx + 2f * dp).coerceAtLeast(0f)
        val clampedShift = scrollPx.coerceAtMost(safeReserve + (16f * dp).toInt())
        val curTopY = baseTopY - clampedShift.toFloat() + pullDownPx.toFloat().coerceAtMost(48f * dp)
        val remainingReserve = (safeReserve - scrollPx).coerceAtLeast(0)
        val progress = (scrollPx.toFloat() / safeReserve.toFloat()).coerceIn(0f, 1f)
        val pullFade = if (pullDownPx > (4f * dp).toInt()) {
            (1f - pullDownPx.toFloat() / (44f * dp).coerceAtLeast(1f)).coerceIn(0f, 1f)
        } else {
            1f
        }
        val scrollAlpha = if (scrollPx >= safeReserve) 0f else (1f - progress * 1.18f).coerceIn(0f, 1f)
        val alpha = (scrollAlpha * pullFade).coerceIn(0f, 1f)
        val visibleAndInteractive = scrollPx < safeReserve && pullDownPx <= (24f * dp).toInt() && alpha > 0.02f
        val dynamicClearanceBottomPx = bannerBottomPx.toInt() + remainingReserve
        return FilterBarScrollLayout(
            scrollPx = scrollPx,
            translationY = curTopY,
            alpha = alpha,
            visibleAndInteractive = visibleAndInteractive,
            dynamicClearanceBottomPx = dynamicClearanceBottomPx
        )
    }

    private data class ConvScrollSnapshot(
        val firstPos: Int,
        val c0Top: Int?,
        val padTop: Int,
        val isTaskBarHeader0: Boolean = false,
        val taskBarBottom: Int? = null,
        val taskBarRestBottom: Int = 0
    )

    private val rvScrollOffsetMethodCache = ConcurrentHashMap<Class<*>, java.util.Optional<Method>>()

    private fun resolveStatusBarHeightPx(view: View, dp: Float): Int {
        return GlobalBgFeature.cachedStatusBarHeightPx.takeIf { it > 0 } ?: run {
            val res = view.resources
            val sbId = res.getIdentifier("status_bar_height", "dimen", "android")
            (if (sbId > 0) res.getDimensionPixelSize(sbId) else (36f * dp).toInt()).also {
                GlobalBgFeature.cachedStatusBarHeightPx = it
            }
        }
    }

    private fun resolveConversationListScrollMetrics(listVg: ViewGroup?, dp: Float): ConvScrollSnapshot {
        if (listVg == null || !listVg.isAttachedToWindow) return ConvScrollSnapshot(0, 0, 0)
        if (listVg is ListView) {
            if (listVg.childCount == 0) return ConvScrollSnapshot(0, 0, listVg.paddingTop)
            val firstPos = listVg.firstVisiblePosition
            val c0 = listVg.getChildAt(0)
            val isTaskBar = firstPos == 0 && c0 != null && (
                c0.javaClass.name.contains("TaskBar") ||
                    (c0.height > (400f * dp).toInt() && c0.top < -(100f * dp).toInt())
                )
            if (isTaskBar && c0 != null) {
                val statusBarH = resolveStatusBarHeightPx(listVg, dp)
                val restBottom = statusBarH + (48f * dp).toInt()
                return ConvScrollSnapshot(
                    firstPos = firstPos,
                    c0Top = c0.top,
                    padTop = listVg.paddingTop,
                    isTaskBarHeader0 = true,
                    taskBarBottom = c0.bottom,
                    taskBarRestBottom = restBottom
                )
            }
            return ConvScrollSnapshot(firstPos, c0?.top, listVg.paddingTop)
        }
        if (listVg.javaClass.name.contains("RecyclerView")) {
            val m = rvScrollOffsetMethodCache.computeIfAbsent(listVg.javaClass) { cls ->
                try {
                    java.util.Optional.of(cls.getMethod("computeVerticalScrollOffset"))
                } catch (_: Throwable) {
                    java.util.Optional.empty()
                }
            }.orElse(null)
            val off = try { (m?.invoke(listVg) as? Number)?.toInt() ?: 0 } catch (_: Throwable) { 0 }
            return ConvScrollSnapshot(0, -off.coerceAtLeast(0), 0)
        }
        return ConvScrollSnapshot(0, -listVg.scrollY.coerceAtLeast(0), 0)
    }

    private fun resolveActiveConversationList(decor: ViewGroup, state: FloatingNavState): ViewGroup? {
        state.convListRef.get()?.takeIf { it.isAttachedToWindow }?.let { return it }
        val tracked = GlobalBgFeature.listsByDecor[decor] ?: return null
        val found = synchronized(tracked) {
            tracked.firstNotNullOfOrNull { ref ->
                ref.get()?.takeIf { it.isAttachedToWindow && GlobalBgViewStylist.isConversationListName(it.javaClass.name) }
            }
        }
        if (found != null) state.convListRef = WeakReference(found)
        return found
    }

    private fun resolveFilterBarScrollLayout(
        decor: ViewGroup,
        state: FloatingNavState,
        dp: Float,
        convListOverride: ViewGroup? = null
    ): FilterBarScrollLayout {
        val screenH = decor.resources.displayMetrics.heightPixels
        val bannerH = GlobalBgFeature.computeEffectiveBannerHeightPx(screenH, dp, GlobalBgFeature.lastConfig)
        val bannerOffY = GlobalBgFeature.computeBannerOffsetYPx(dp, GlobalBgFeature.lastConfig).toFloat()
        val bannerBottomPx = (bannerH + bannerOffY).coerceAtLeast(0f)
        val uiScaleF = (GlobalBgFeature.lastConfig?.uiScaleFactor() ?: GlobalBgFeature.cachedUiScaleFactor).coerceIn(0.80f, 1.25f)
        val filterReservePx = HomeConversationFilterBarView.computeTotalReserveHeightPx(dp, uiScaleF)
        val convList = convListOverride ?: resolveActiveConversationList(decor, state)
        val snap = resolveConversationListScrollMetrics(convList, dp)
        return computeFilterBarScrollOffset(
            firstVisiblePosition = snap.firstPos,
            firstChildTop = snap.c0Top,
            listPaddingTop = snap.padTop,
            bannerBottomPx = bannerBottomPx,
            filterReservePx = filterReservePx,
            dp = dp,
            isTaskBarHeader0 = snap.isTaskBarHeader0,
            taskBarBottom = snap.taskBarBottom,
            taskBarRestBottom = snap.taskBarRestBottom
        )
    }

    private fun applyFilterBarScrollLayoutToView(
        filterBar: HomeConversationFilterBarView,
        banner: HomeMonetBannerView?,
        scrollLayout: FilterBarScrollLayout,
        bannerBottomPx: Float,
        tab0Fade: Float,
        showFilter: Boolean
    ) {
        if (kotlin.math.abs(filterBar.translationY - scrollLayout.translationY) > 0.5f) {
            filterBar.translationY = scrollLayout.translationY
        }
        val wantTransX = banner?.translationX ?: 0f
        if (kotlin.math.abs(filterBar.translationX - wantTransX) > 0.5f) {
            filterBar.translationX = wantTransX
        }

        if (scrollLayout.scrollPx > 0 && filterBar.width > 0 && filterBar.height > 0) {
            val clipTop = (bannerBottomPx - scrollLayout.translationY).toInt().coerceIn(0, filterBar.height)
            if (clipTop > 0) {
                val curCb = filterBar.clipBounds
                if (curCb == null || curCb.left != 0 || curCb.top != clipTop || curCb.right != filterBar.width || curCb.bottom != filterBar.height) {
                    filterBar.clipBounds = Rect(0, clipTop, filterBar.width, filterBar.height)
                }
            } else if (filterBar.clipBounds != null) {
                filterBar.clipBounds = null
            }
        } else if (filterBar.clipBounds != null) {
            filterBar.clipBounds = null
        }

        val combinedAlpha = (tab0Fade * scrollLayout.alpha).coerceIn(0f, 1f)
        val shouldShowNow = showFilter && scrollLayout.visibleAndInteractive && combinedAlpha > 0.02f
        val wantFilterVis = when {
            !showFilter -> View.GONE
            shouldShowNow -> View.VISIBLE
            else -> View.INVISIBLE
        }
        if (filterBar.visibility != wantFilterVis) {
            filterBar.visibility = wantFilterVis
        }
        if (filterBar.isEnabled != shouldShowNow) {
            filterBar.isEnabled = shouldShowNow
        }
        val targetAlpha = if (shouldShowNow) combinedAlpha else 0f
        if (kotlin.math.abs(filterBar.alpha - targetAlpha) > 0.01f) {
            filterBar.alpha = targetAlpha
        }
    }

    internal fun ensureConversationScrollTrackerAttached(convList: ViewGroup) {
        if (convList.getTag(GlobalBgFeature.TAG_KEY_CONV_SCROLL_WATCHED) == true) return
        convList.setTag(GlobalBgFeature.TAG_KEY_CONV_SCROLL_WATCHED, true)
        GlobalBgFeature.modifiedViews.add(convList)

        val convRef = WeakReference(convList)
        var lastFirstPos = Int.MIN_VALUE
        var lastC0Top = Int.MIN_VALUE
        var lastC0Bottom = Int.MIN_VALUE
        var lastScrollY = Int.MIN_VALUE
        convList.viewTreeObserver.addOnPreDrawListener {
            try {
                val vg = convRef.get() ?: return@addOnPreDrawListener true
                if (!vg.isAttachedToWindow || !vg.isShown) return@addOnPreDrawListener true
                if (vg is ListView && vg.childCount > 0) {
                    val c0TaskBar = vg.getChildAt(0)

                    if (c0TaskBar is ViewGroup && c0TaskBar.javaClass.name.contains("TaskBar")) {
                        enforceTaskBarFakeActionBarHidden(vg.rootView as? ViewGroup, c0TaskBar)
                    }
                }
                if (!isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)) return@addOnPreDrawListener true
                val curFirstPos: Int
                val curC0Top: Int
                val curC0Bottom: Int
                val curScrollY: Int
                if (vg is ListView) {
                    curFirstPos = vg.firstVisiblePosition
                    val c0 = if (vg.childCount > 0) vg.getChildAt(0) else null
                    curC0Top = c0?.top ?: Int.MIN_VALUE
                    curC0Bottom = c0?.bottom ?: Int.MIN_VALUE
                    curScrollY = 0
                } else {
                    curFirstPos = 0
                    curC0Top = 0
                    curC0Bottom = 0
                    curScrollY = vg.scrollY
                }
                if (curFirstPos == lastFirstPos &&
                    curC0Top == lastC0Top &&
                    curC0Bottom == lastC0Bottom &&
                    curScrollY == lastScrollY
                ) {
                    return@addOnPreDrawListener true
                }
                lastFirstPos = curFirstPos
                lastC0Top = curC0Top
                lastC0Bottom = curC0Bottom
                lastScrollY = curScrollY
                val dec = vg.rootView as? ViewGroup ?: return@addOnPreDrawListener true
                val st = GlobalBgFeature.navStateByDecor[dec] ?: return@addOnPreDrawListener true
                val dp = vg.resources.displayMetrics.density
                syncHomeFilterBarScrollState(dec, vg, st, dp, updateClip = true)
            } catch (_: Throwable) {
            }
            true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            convList.setOnScrollChangeListener { v, _, _, _, _ ->
                try {
                    if (!isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)) return@setOnScrollChangeListener
                    val vg = v as? ViewGroup ?: return@setOnScrollChangeListener
                    val dec = vg.rootView as? ViewGroup ?: return@setOnScrollChangeListener
                    val st = GlobalBgFeature.navStateByDecor[dec] ?: return@setOnScrollChangeListener
                    val dp = vg.resources.displayMetrics.density
                    syncHomeFilterBarScrollState(dec, vg, st, dp, updateClip = true)
                } catch (_: Throwable) {
                }
            }
        }
    }

    internal fun syncHomeFilterBarScrollState(
        decor: ViewGroup,
        convList: ViewGroup,
        state: FloatingNavState,
        dp: Float,
        updateClip: Boolean
    ): FilterBarScrollLayout {
        if (convList is ListView && convList.childCount > 0) {
            val c0 = convList.getChildAt(0)
            if (c0 is ViewGroup && c0.javaClass.name.contains("TaskBar")) {
                enforceTaskBarFakeActionBarHidden(decor, c0)
            }
        }
        val scrollLayout = resolveFilterBarScrollLayout(decor, state, dp, convListOverride = convList)
        state.convListScrollPx = scrollLayout.scrollPx
        val filterBar = state.filterBarRef.get()
        val banner = state.bannerRef.get()
        val nativeTab = state.nativeTabRef.get()
        val bannerVis = banner?.visibility == View.VISIBLE && (nativeTab?.translationY ?: 0f) <= 4f
        if (filterBar != null && isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)) {
            val screenH = decor.resources.displayMetrics.heightPixels
            val bannerH = GlobalBgFeature.computeEffectiveBannerHeightPx(screenH, dp, GlobalBgFeature.lastConfig)
            val bannerOffY = GlobalBgFeature.computeBannerOffsetYPx(dp, GlobalBgFeature.lastConfig).toFloat()
            val bannerBottomPx = (bannerH + bannerOffY).coerceAtLeast(0f)
            val liveScrollF = resolveLiveViewPagerScrollPos(state.viewPagerRef.get())
            val tab0Fade = if (liveScrollF != null) (1f - liveScrollF.coerceIn(0f, 1f)) else if (state.selectedTab == 0) 1f else 0f
            val showFilter = bannerVis && tab0Fade > 0.02f
            applyFilterBarScrollLayoutToView(
                filterBar = filterBar,
                banner = banner,
                scrollLayout = scrollLayout,
                bannerBottomPx = bannerBottomPx,
                tab0Fade = tab0Fade,
                showFilter = showFilter
            )
        }
        if (updateClip) {
            applyConversationBannerClip(convList, scrollLayout.dynamicClearanceBottomPx, bannerVis)
        }
        return scrollLayout
    }

    private data class ExtractedConvMeta(
        val username: String?,
        val title: String?,
        val unreadCount: Int,
        val unreadMuteCount: Int
    )

    internal data class FilteredAdapterIndex(
        val filterTab: String,
        val rawCount: Int,
        val filterVersion: Int,
        val dataVersion: Int,
        val mappedIndices: IntArray,
        val totalUnreadChats: Int,
        val usable: Boolean
    )

    private class RegisteredAdapterEntry(
        val listRef: WeakReference<ListView>,
        val dataVersion: AtomicInteger = AtomicInteger(0),
        @Volatile var hooksInstalled: Boolean = false,
        @Volatile var cachedIndex: FilteredAdapterIndex? = null,
        var observer: DataSetObserver? = null
    )

    private val homeFilterVersion = AtomicInteger(0)
    private val inFilterRebuild: ThreadLocal<Boolean> = ThreadLocal.withInitial { false }
    private val adapterRemapDepth: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }
    private val hookedAdapterMethods: MutableSet<Method> = ConcurrentHashMap.newKeySet()
    private val activeFilteredAdapters: MutableMap<Any, RegisteredAdapterEntry> =
        Collections.synchronizedMap(WeakHashMap())

    private val convUsernameFieldMap = ConcurrentHashMap<Class<*>, java.util.Optional<Field>>()
    private val convTitleFieldMap = ConcurrentHashMap<Class<*>, java.util.Optional<Field>>()
    private val convUnreadFieldMap = ConcurrentHashMap<Class<*>, java.util.Optional<Field>>()
    private val convUnreadMuteFieldMap = ConcurrentHashMap<Class<*>, java.util.Optional<Field>>()

    private fun isAdapterPassthroughCall(): Boolean =
        inFilterRebuild.get() == true || (adapterRemapDepth.get() ?: 0) > 0

    private inline fun <T> withAdapterRemapDepth(block: () -> T): T {
        val prev = adapterRemapDepth.get() ?: 0
        adapterRemapDepth.set(prev + 1)
        return try {
            block()
        } finally {
            adapterRemapDepth.set(prev)
        }
    }

    internal fun bumpHomeFilterVersion(): Int = homeFilterVersion.incrementAndGet()

    internal fun unwrapListAdapter(adapter: ListAdapter?): ListAdapter? {
        var cur = adapter
        var guard = 0
        while (cur is WrapperListAdapter && guard++ < 6) {
            val inner = cur.wrappedAdapter ?: break
            if (inner === cur) break
            cur = inner
        }
        return cur
    }

    internal fun buildFilteredAdapterIndices(
        filterTab: String,
        items: List<ConversationFilterClassifier.ConversationRowMeta?>,
        itemClassNames: List<String>? = null
    ): Pair<IntArray, Int> {
        val normTab = ConversationFilterClassifier.normalizeTabId(filterTab)
        val matched = ArrayList<Int>(items.size)
        var totalUnreadChats = 0
        for (i in items.indices) {
            val meta = items[i]
            val clsName = itemClassNames?.getOrNull(i).orEmpty()
            val candidateTexts = buildList {
                meta?.title?.let { add(it) }
                meta?.username?.let { add(it) }
            }
            val isFoldedPinned = isFoldedPinnedChatsBannerMatch(clsName, candidateTexts)
            if (meta != null && !isFoldedPinned && ConversationFilterClassifier.isUnread(meta)) {
                totalUnreadChats++
            }
            if (normTab == DxConfig.HOME_FILTER_ALL) {
                matched.add(i)
            } else if (meta != null && !isFoldedPinned && ConversationFilterClassifier.matchesFilter(normTab, meta)) {
                matched.add(i)
            }
        }
        val out = IntArray(matched.size)
        for (i in matched.indices) out[i] = matched[i]
        return out to totalUnreadChats
    }

    private val loggedAdapterHookDiag = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val loggedFilterIndexBuild = AtomicInteger(0)

    private fun collectSuperChainSummary(cls: Class<*>): String {
        val parts = ArrayList<String>(6)
        var cur: Class<*>? = cls
        var hops = 0
        while (cur != null && cur != Any::class.java && hops++ < 8) {
            parts.add(cur.name)
            cur = cur.superclass
        }
        return parts.joinToString(" -> ")
    }

    private fun findWeChatDeclaredMethod(cls: Class<*>, name: String, vararg paramTypes: Class<*>): Method? {
        var cur: Class<*>? = cls
        var fallbackBridge: Method? = null
        while (cur != null &&
            !cur.name.startsWith("android.") &&
            !cur.name.startsWith("androidx.") &&
            !cur.name.startsWith("java.") &&
            !cur.name.startsWith("kotlin.")
        ) {
            try {
                for (m in cur.declaredMethods) {
                    if (m.name != name) continue
                    if (Modifier.isAbstract(m.modifiers)) continue
                    if (!m.parameterTypes.contentEquals(paramTypes)) continue
                    m.isAccessible = true
                    if (!m.isBridge && !m.isSynthetic) {
                        return m
                    }
                    if (fallbackBridge == null) {
                        fallbackBridge = m
                    }
                }
            } catch (_: Throwable) {
            }
            cur = cur.superclass
        }
        return fallbackBridge
    }

    private fun getOrBuildFilteredIndex(
        adapter: ListAdapter,
        entry: RegisteredAdapterEntry,
        filterTab: String,
        rawCountHint: Int
    ): FilteredAdapterIndex {
        val curFilterVer = homeFilterVersion.get()
        val curDataVer = entry.dataVersion.get()
        val existing = entry.cachedIndex
        if (existing != null &&
            existing.filterTab == filterTab &&
            existing.filterVersion == curFilterVer &&
            existing.dataVersion == curDataVer &&
            (rawCountHint < 0 || existing.rawCount == rawCountHint)
        ) {
            return existing
        }

        val prevRebuild = inFilterRebuild.get() == true
        inFilterRebuild.set(true)
        try {
            val rawCount = if (rawCountHint >= 0) rawCountHint else try { adapter.count } catch (_: Throwable) { 0 }
            if (rawCount <= 0) {
                return FilteredAdapterIndex(
                    filterTab = filterTab,
                    rawCount = 0,
                    filterVersion = curFilterVer,
                    dataVersion = curDataVer,
                    mappedIndices = IntArray(0),
                    totalUnreadChats = 0,
                    usable = true
                ).also { entry.cachedIndex = it }
            }
            val metas = ArrayList<ConversationFilterClassifier.ConversationRowMeta?>(rawCount)
            val clsNames = ArrayList<String>(rawCount)
            var recognizedCount = 0
            for (rawIdx in 0 until rawCount) {
                val item = try { adapter.getItem(rawIdx) } catch (_: Throwable) { null }
                clsNames.add(item?.javaClass?.name.orEmpty())
                val extracted = extractConversationMetaFromObject(item, 0)
                if (extracted != null) {
                    recognizedCount++
                    metas.add(
                        ConversationFilterClassifier.ConversationRowMeta(
                            username = extracted.username,
                            title = extracted.title,
                            unreadCount = extracted.unreadCount,
                            unreadMuteCount = extracted.unreadMuteCount
                        )
                    )
                } else {
                    metas.add(null)
                }
            }
            val usable = recognizedCount > 0
            val (mapped, unreadChats) = if (usable) {
                buildFilteredAdapterIndices(filterTab, metas, clsNames)
            } else {
                IntArray(0) to 0
            }
            val built = FilteredAdapterIndex(
                filterTab = filterTab,
                rawCount = rawCount,
                filterVersion = curFilterVer,
                dataVersion = curDataVer,
                mappedIndices = mapped,
                totalUnreadChats = unreadChats,
                usable = usable
            )
            entry.cachedIndex = built
            if (loggedFilterIndexBuild.get() < 6 && loggedFilterIndexBuild.incrementAndGet() <= 6) {
                val sample0 = clsNames.firstOrNull().orEmpty()
                DxLog.i(
                    TAG,
                    "ConvAdapterFilter built: tab=$filterTab raw=$rawCount recognized=$recognizedCount " +
                        "matched=${mapped.size} unread=$unreadChats usable=$usable item0=$sample0"
                )
            }
            if (usable) {
                val lv = entry.listRef.get()
                val dec = lv?.rootView as? ViewGroup
                val fb = dec?.let { GlobalBgFeature.navStateByDecor[it]?.filterBarRef?.get() }
                if (fb != null) {
                    fb.post { fb.setUnreadCount(unreadChats) }
                }
            }
            return built
        } finally {
            inFilterRebuild.set(prevRebuild)
        }
    }

    private fun resolveFreshAdapterUnreadChats(state: FloatingNavState): Int {
        val lv = state.convListRef.get() as? ListView ?: return -1
        val raw = unwrapListAdapter(lv.adapter) ?: return -1
        val entry = activeFilteredAdapters[raw] ?: return -1
        val idx = entry.cachedIndex ?: return -1
        if (!idx.usable || idx.dataVersion != entry.dataVersion.get()) return -1
        return idx.totalUnreadChats
    }

    internal fun ensureConversationAdapterFilterHooked(listVg: ViewGroup): Boolean {
        if (listVg !is ListView || !GlobalBgViewStylist.isConversationListName(listVg.javaClass.name)) return false
        val rawAdapter = unwrapListAdapter(listVg.adapter) ?: return false
        val cls = rawAdapter.javaClass
        val clsName = cls.name
        if (clsName.startsWith("android.") || clsName.startsWith("androidx.") || clsName.startsWith("java.")) {
            return false
        }

        val existing = activeFilteredAdapters[rawAdapter]
        if (existing != null && existing.hooksInstalled) {
            return true
        }

        val hooker = GlobalBgFeature.activeHooker ?: return false
        val mGetCount = findWeChatDeclaredMethod(cls, "getCount")
        val mGetItem = findWeChatDeclaredMethod(cls, "getItem", Int::class.javaPrimitiveType!!)
        val mGetView = findWeChatDeclaredMethod(
            cls,
            "getView",
            Int::class.javaPrimitiveType!!,
            View::class.java,
            ViewGroup::class.java
        )
        if (mGetCount == null || mGetItem == null || mGetView == null) {
            if (loggedAdapterHookDiag.add(clsName)) {
                DxLog.w(
                    TAG,
                    "ensureConversationAdapterFilterHooked($clsName) skipped: " +
                        "count=${mGetCount != null} item=${mGetItem != null} view=${mGetView != null} " +
                        "supers=${collectSuperChainSummary(cls)}"
                )
            }
            return false
        }
        val mGetItemId = findWeChatDeclaredMethod(cls, "getItemId", Int::class.javaPrimitiveType!!)
        val mGetItemViewType = findWeChatDeclaredMethod(cls, "getItemViewType", Int::class.javaPrimitiveType!!)
        val mNotifyChanged = findWeChatDeclaredMethod(cls, "notifyDataSetChanged")

        val entry = existing ?: RegisteredAdapterEntry(WeakReference(listVg)).also { created ->
            val adapterWeak = WeakReference<Any>(rawAdapter)
            val obs = object : DataSetObserver() {
                override fun onChanged() {
                    val a = adapterWeak.get() ?: return
                    activeFilteredAdapters[a]?.let { e ->
                        e.dataVersion.incrementAndGet()
                        e.cachedIndex = null
                    }
                }

                override fun onInvalidated() {
                    val a = adapterWeak.get() ?: return
                    activeFilteredAdapters[a]?.let { e ->
                        e.dataVersion.incrementAndGet()
                        e.cachedIndex = null
                    }
                }
            }
            created.observer = obs
            try {
                rawAdapter.registerDataSetObserver(obs)
            } catch (_: Throwable) {
            }
            activeFilteredAdapters[rawAdapter] = created
        }

        try {
            if (hookedAdapterMethods.add(mGetCount)) {
                hooker.hook("global_bg", "dx.global-bg.conv-adapter.getCount.${mGetCount.declaringClass.name}", mGetCount) { chain ->
                    val self = chain.thisObject ?: return@hook chain.proceed()
                    if (isAdapterPassthroughCall()) return@hook chain.proceed()
                    val reg = activeFilteredAdapters[self] ?: return@hook chain.proceed()
                    val active = isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)
                    val filterTab = if (active) GlobalBgFeature.cachedHomeFilterTab else DxConfig.HOME_FILTER_ALL
                    if (!active || filterTab == DxConfig.HOME_FILTER_ALL) return@hook chain.proceed()
                    val rawCount = withAdapterRemapDepth { (chain.proceed() as? Number)?.toInt() ?: 0 }
                    if (rawCount <= 0) return@hook 0
                    val index = getOrBuildFilteredIndex(self as ListAdapter, reg, filterTab, rawCount)
                    if (index.usable) index.mappedIndices.size else rawCount
                }
            }

            if (hookedAdapterMethods.add(mGetItem)) {
                hooker.hook("global_bg", "dx.global-bg.conv-adapter.getItem.${mGetItem.declaringClass.name}", mGetItem) { chain ->
                    val self = chain.thisObject ?: return@hook chain.proceed()
                    if (isAdapterPassthroughCall()) return@hook chain.proceed()
                    val reg = activeFilteredAdapters[self] ?: return@hook chain.proceed()
                    val active = isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)
                    val filterTab = if (active) GlobalBgFeature.cachedHomeFilterTab else DxConfig.HOME_FILTER_ALL
                    if (!active || filterTab == DxConfig.HOME_FILTER_ALL) return@hook chain.proceed()
                    val pos = (chain.args.getOrNull(0) as? Number)?.toInt() ?: return@hook chain.proceed()
                    val index = getOrBuildFilteredIndex(self as ListAdapter, reg, filterTab, -1)
                    if (!index.usable) return@hook chain.proceed()
                    val mappedPos = index.mappedIndices.getOrNull(pos) ?: return@hook null
                    withAdapterRemapDepth { chain.proceed(arrayOf<Any?>(mappedPos)) }
                }
            }

            if (mGetItemId != null && hookedAdapterMethods.add(mGetItemId)) {
                hooker.hook("global_bg", "dx.global-bg.conv-adapter.getItemId.${mGetItemId.declaringClass.name}", mGetItemId) { chain ->
                    val self = chain.thisObject ?: return@hook chain.proceed()
                    if (isAdapterPassthroughCall()) return@hook chain.proceed()
                    val reg = activeFilteredAdapters[self] ?: return@hook chain.proceed()
                    val active = isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)
                    val filterTab = if (active) GlobalBgFeature.cachedHomeFilterTab else DxConfig.HOME_FILTER_ALL
                    if (!active || filterTab == DxConfig.HOME_FILTER_ALL) return@hook chain.proceed()
                    val pos = (chain.args.getOrNull(0) as? Number)?.toInt() ?: return@hook chain.proceed()
                    val index = getOrBuildFilteredIndex(self as ListAdapter, reg, filterTab, -1)
                    if (!index.usable) return@hook chain.proceed()
                    val mappedPos = index.mappedIndices.getOrNull(pos) ?: return@hook -1L
                    withAdapterRemapDepth { chain.proceed(arrayOf<Any?>(mappedPos)) }
                }
            }

            if (mGetItemViewType != null && hookedAdapterMethods.add(mGetItemViewType)) {
                hooker.hook("global_bg", "dx.global-bg.conv-adapter.getItemViewType.${mGetItemViewType.declaringClass.name}", mGetItemViewType) { chain ->
                    val self = chain.thisObject ?: return@hook chain.proceed()
                    if (isAdapterPassthroughCall()) return@hook chain.proceed()
                    val reg = activeFilteredAdapters[self] ?: return@hook chain.proceed()
                    val active = isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)
                    val filterTab = if (active) GlobalBgFeature.cachedHomeFilterTab else DxConfig.HOME_FILTER_ALL
                    if (!active || filterTab == DxConfig.HOME_FILTER_ALL) return@hook chain.proceed()
                    val pos = (chain.args.getOrNull(0) as? Number)?.toInt() ?: return@hook chain.proceed()
                    val index = getOrBuildFilteredIndex(self as ListAdapter, reg, filterTab, -1)
                    if (!index.usable) return@hook chain.proceed()
                    val mappedPos = index.mappedIndices.getOrNull(pos) ?: return@hook 0
                    withAdapterRemapDepth { chain.proceed(arrayOf<Any?>(mappedPos)) }
                }
            }

            if (hookedAdapterMethods.add(mGetView)) {
                hooker.hook("global_bg", "dx.global-bg.conv-adapter.getView.${mGetView.declaringClass.name}", mGetView) { chain ->
                    val self = chain.thisObject ?: return@hook chain.proceed()
                    if (isAdapterPassthroughCall()) return@hook chain.proceed()
                    val reg = activeFilteredAdapters[self] ?: return@hook chain.proceed()
                    val active = isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)
                    val filterTab = if (active) GlobalBgFeature.cachedHomeFilterTab else DxConfig.HOME_FILTER_ALL
                    if (!active || filterTab == DxConfig.HOME_FILTER_ALL) return@hook chain.proceed()
                    val pos = (chain.args.getOrNull(0) as? Number)?.toInt() ?: return@hook chain.proceed()
                    val convertView = chain.args.getOrNull(1) as? View
                    val parent = chain.args.getOrNull(2) as? ViewGroup
                    val index = getOrBuildFilteredIndex(self as ListAdapter, reg, filterTab, -1)
                    if (!index.usable) return@hook chain.proceed()
                    val mappedPos = index.mappedIndices.getOrNull(pos)
                    if (mappedPos == null) {
                        return@hook convertView ?: parent?.context?.let { View(it) } ?: withAdapterRemapDepth { chain.proceed() }
                    }
                    withAdapterRemapDepth { chain.proceed(arrayOf<Any?>(mappedPos, convertView, parent)) }
                }
            }

            if (mNotifyChanged != null && hookedAdapterMethods.add(mNotifyChanged)) {
                hooker.hook("global_bg", "dx.global-bg.conv-adapter.notifyDataSetChanged.${mNotifyChanged.declaringClass.name}", mNotifyChanged) { chain ->
                    val self = chain.thisObject
                    if (self != null) {
                        activeFilteredAdapters[self]?.let { reg ->
                            reg.dataVersion.incrementAndGet()
                            reg.cachedIndex = null
                        }
                    }
                    chain.proceed()
                }
            }

            entry.hooksInstalled = true
            DxLog.i(
                TAG,
                "Installed live adapter filter on $clsName " +
                    "(count=${mGetCount.declaringClass.name}, item=${mGetItem.declaringClass.name}, view=${mGetView.declaringClass.name})"
            )
            return true
        } catch (t: Throwable) {
            DxLog.w(TAG, "ensureConversationAdapterFilterHooked($clsName) failed: ${t.message}")
            return false
        }
    }

    internal fun isAdapterFilterInstalledFor(listVg: ViewGroup): Boolean {
        if (listVg !is ListView) return false
        val raw = unwrapListAdapter(listVg.adapter) ?: return false
        val entry = activeFilteredAdapters[raw] ?: return false
        if (!entry.hooksInstalled) return false
        val cached = entry.cachedIndex
        return cached == null || cached.usable
    }

    internal fun notifyConversationListsFilterChanged(decor: ViewGroup, dp: Float, scrollToTop: Boolean) {
        val tracked = GlobalBgFeature.listsByDecor[decor] ?: return
        val darkNow = GlobalBgWallpaperStore.isEffectiveDark(decor.context)
        val schemeNow = if (GlobalBgWallpaperStore.isDarkCardTheme()) GlobalBgWallpaperStore.resolveMonetScheme(decor.context) else null
        val state = GlobalBgFeature.navStateByDecor[decor]
        val snap = synchronized(tracked) { tracked.mapNotNull { it.get() } }
        for (lv in snap) {
            if (!GlobalBgViewStylist.isConversationListName(lv.javaClass.name)) continue
            if (lv is ListView) {
                ensureConversationAdapterFilterHooked(lv)
                val raw = unwrapListAdapter(lv.adapter)
                if (raw != null) {
                    activeFilteredAdapters[raw]?.let { entry ->
                        entry.dataVersion.incrementAndGet()
                        entry.cachedIndex = null
                    }
                    try {
                        when (raw) {
                            is BaseAdapter -> raw.notifyDataSetChanged()
                            else -> raw.javaClass.getMethod("notifyDataSetChanged").invoke(raw)
                        }
                    } catch (_: Throwable) {
                    }
                }
                if (scrollToTop && (state?.convListScrollPx ?: 0) > 0) {
                    try {
                        val c0 = if (lv.childCount > 0) lv.getChildAt(0) else null
                        val hasTaskBarHdr = lv.headerViewsCount > 0 && (
                            (c0 != null && c0.javaClass.name.contains("TaskBar")) ||
                                lv.firstVisiblePosition > 0
                            )
                        if (hasTaskBarHdr && lv.headerViewsCount >= 1) {
                            val restBottom = resolveStatusBarHeightPx(lv, dp) + (48f * dp).toInt()
                            lv.setSelectionFromTop(1, restBottom)
                        } else {
                            lv.setSelection(0)
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            if (scrollToTop && state != null) {
                state.convListScrollPx = 0
                syncHomeFilterBarScrollState(decor, lv, state, dp, updateClip = true)
            }
            GlobalBgViewStylist.clearVisibleListChildren(lv, darkNow, dp, schemeNow)
            lv.requestLayout()
            lv.invalidate()
        }
    }

    internal fun resetAdapterFilterHooksOnUnhook() {
        hookedAdapterMethods.clear()
        synchronized(activeFilteredAdapters) {
            for ((adapterObj, entry) in activeFilteredAdapters.entries) {
                val obs = entry.observer
                if (obs != null && adapterObj is ListAdapter) {
                    try {
                        adapterObj.unregisterDataSetObserver(obs)
                    } catch (_: Throwable) {
                    }
                }
                entry.hooksInstalled = false
                entry.cachedIndex = null
            }
            activeFilteredAdapters.clear()
        }
        homeFilterVersion.incrementAndGet()
    }

    private fun findCharSequenceField(
        cls: Class<*>,
        cache: ConcurrentHashMap<Class<*>, java.util.Optional<Field>>,
        candidates: Array<String>
    ): Field? {
        cache[cls]?.let { return it.orElse(null) }
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            for (name in candidates) {
                try {
                    val f = cur.getDeclaredField(name)
                    if (CharSequence::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        cache[cls] = java.util.Optional.of(f)
                        return f
                    }
                } catch (_: NoSuchFieldException) {
                }
            }
            cur = cur.superclass
        }
        cache[cls] = java.util.Optional.empty()
        return null
    }

    private fun findIntField(
        cls: Class<*>,
        cache: ConcurrentHashMap<Class<*>, java.util.Optional<Field>>,
        candidates: Array<String>
    ): Field? {
        cache[cls]?.let { return it.orElse(null) }
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            for (name in candidates) {
                try {
                    val f = cur.getDeclaredField(name)
                    if (f.type == Int::class.javaPrimitiveType || f.type == Int::class.javaObjectType) {
                        f.isAccessible = true
                        cache[cls] = java.util.Optional.of(f)
                        return f
                    }
                } catch (_: NoSuchFieldException) {
                }
            }
            cur = cur.superclass
        }
        cache[cls] = java.util.Optional.empty()
        return null
    }

    private fun extractConversationMetaFromObject(obj: Any?, depth: Int): ExtractedConvMeta? {
        if (obj == null || depth > 2) return null
        val cls = obj.javaClass
        val cn = cls.name
        if (cn.startsWith("android.") || cn.startsWith("java.") || cn.startsWith("kotlin.")) return null

        val uField = findCharSequenceField(cls, convUsernameFieldMap, arrayOf("field_username", "username", "talker", "userName"))
        val tField = findCharSequenceField(
            cls,
            convTitleFieldMap,
            arrayOf("nickName", "nickname", "field_nickname", "title", "displayName", "field_digest", "field_content")
        )
        val unField = findIntField(cls, convUnreadFieldMap, arrayOf("field_unReadCount", "unReadCount", "unreadCount"))
        val unMuteField = findIntField(cls, convUnreadMuteFieldMap, arrayOf("field_unReadMuteCount", "unReadMuteCount", "unreadMuteCount"))
        if (uField != null || tField != null || unField != null || unMuteField != null) {
            val uname = try { (uField?.get(obj) as? CharSequence)?.toString()?.trim() } catch (_: Throwable) { null }
            val title = try { (tField?.get(obj) as? CharSequence)?.toString()?.trim() } catch (_: Throwable) { null }
            val unread = try { (unField?.get(obj) as? Number)?.toInt() ?: 0 } catch (_: Throwable) { 0 }
            val unreadMute = try { (unMuteField?.get(obj) as? Number)?.toInt() ?: 0 } catch (_: Throwable) { 0 }
            if (!uname.isNullOrBlank() || !title.isNullOrBlank() || unread > 0 || unreadMute > 0) {
                return ExtractedConvMeta(uname, title, unread, unreadMute)
            }
        }
        if (depth < 2) {
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java && !cur.name.startsWith("android.") && !cur.name.startsWith("java.")) {
                for (f in cur.declaredFields) {
                    if (Modifier.isStatic(f.modifiers) || f.type.isPrimitive) continue
                    val ft = f.type.name
                    if (ft.startsWith("android.") || ft.startsWith("java.") || ft.startsWith("kotlin.")) continue
                    try {
                        f.isAccessible = true
                        val sub = f.get(obj) ?: continue
                        val hit = extractConversationMetaFromObject(sub, depth + 1)
                        if (hit != null) return hit
                    } catch (_: Throwable) {
                    }
                }
                cur = cur.superclass
            }
        }
        return null
    }

    private fun resolveConversationRowMeta(listVg: ViewGroup, row: View, dp: Float): ConversationFilterClassifier.ConversationRowMeta {
        var username: String? = null
        var titleFromObj: String? = null
        var unreadCount = 0
        var unreadMuteCount = 0

        try {
            if (listVg is ListView) {
                val pos = listVg.getPositionForView(row)
                val adapter = listVg.adapter
                if (pos >= 0 && adapter != null) {
                    val direct = try { adapter.getItem(pos) } catch (_: Throwable) { null }
                    extractConversationMetaFromObject(direct, 0)?.let { m ->
                        username = m.username; titleFromObj = m.title; unreadCount = m.unreadCount; unreadMuteCount = m.unreadMuteCount
                    }
                    if (username == null) {
                        val hdr = listVg.headerViewsCount
                        if (hdr > 0 && pos >= hdr) {
                            val adj = try { adapter.getItem(pos - hdr) } catch (_: Throwable) { null }
                            extractConversationMetaFromObject(adj, 0)?.let { m ->
                                username = m.username; titleFromObj = m.title; unreadCount = m.unreadCount; unreadMuteCount = m.unreadMuteCount
                            }
                        }
                    }
                }
            } else if (listVg.javaClass.name.contains("RecyclerView")) {
                val item = resolveRecyclerAdapterItem(listVg, row)
                extractConversationMetaFromObject(item, 0)?.let { m ->
                    username = m.username; titleFromObj = m.title; unreadCount = m.unreadCount; unreadMuteCount = m.unreadMuteCount
                }
            }
            if (username == null) {
                extractConversationMetaFromObject(row.tag, 0)?.let { m ->
                    username = m.username; titleFromObj = titleFromObj ?: m.title; unreadCount = m.unreadCount; unreadMuteCount = m.unreadMuteCount
                }
            }
        } catch (_: Throwable) {
        }

        var titleText: String? = titleFromObj
        var hasVisualBadge = false
        fun scanRow(v: View, depth: Int) {
            if (depth > 6 || v.visibility != View.VISIBLE) return
            val cn = v.javaClass.name
            if (v is TextView) {
                val t = v.text?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) {
                    if (GlobalBgViewStylist.isBadgeOrPillText(v, dp) && t.any { it.isDigit() }) {
                        hasVisualBadge = true
                    } else if (titleText == null) {
                        titleText = t
                    }
                }
                return
            }
            if (cn.endsWith("NoMeasuredTextView")) {
                val t = readTextFromAnyView(v).orEmpty()
                if (t.isNotEmpty() && titleText == null) {
                    titleText = t
                }
                return
            }
            if (v is ImageView && v.drawable != null && v.width in (5 * dp).toInt()..(16 * dp).toInt() &&
                v.height in (5 * dp).toInt()..(16 * dp).toInt()
            ) {
                val rName = GlobalBgViewStylist.resolveCachedResEntryName(v)
                if (rName.contains("unread") || rName.contains("tip") || rName.contains("dot") || rName.contains("badge")) {
                    hasVisualBadge = true
                }
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    scanRow(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }
        scanRow(row, 0)

        return ConversationFilterClassifier.ConversationRowMeta(
            username = username,
            title = titleText,
            unreadCount = unreadCount,
            unreadMuteCount = unreadMuteCount,
            hasVisualUnreadBadge = hasVisualBadge
        )
    }

    internal fun restoreFilteredConversationRow(row: View) {
        if (row.getTag(GlobalBgFeature.TAG_KEY_FILTER_COLLAPSED) != true) return
        val origH = (row.getTag(GlobalBgFeature.TAG_KEY_FILTER_ORIG_HEIGHT) as? Int) ?: ViewGroup.LayoutParams.WRAP_CONTENT
        row.layoutParams?.let { lp ->
            if (lp.height != origH) {
                lp.height = origH
                row.layoutParams = lp
            }
        }
        val origMinH = row.getTag(GlobalBgFeature.TAG_KEY_FILTER_ORIG_MIN_HEIGHT) as? Int
        if (origMinH != null) {
            if (row.minimumHeight != origMinH) row.minimumHeight = origMinH
            row.setTag(GlobalBgFeature.TAG_KEY_FILTER_ORIG_MIN_HEIGHT, null)
        }
        val origPad = row.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray
        if (origPad != null && origPad.size == 4) {
            row.setPadding(origPad[0], origPad[1], origPad[2], origPad[3])
        }
        if (row is ViewGroup) {
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i) ?: continue
                val savedChildVis = c.getTag(GlobalBgFeature.TAG_KEY_ORIG_VIS) as? Int
                if (savedChildVis != null) {
                    if (c.visibility != savedChildVis) c.visibility = savedChildVis
                    c.setTag(GlobalBgFeature.TAG_KEY_ORIG_VIS, null)
                } else if (c.visibility == View.GONE) {
                    c.visibility = View.VISIBLE
                }
            }
        }
        if (row.alpha < 0.99f) row.alpha = 1f
        row.setTag(GlobalBgFeature.TAG_KEY_FILTER_COLLAPSED, null)
    }

    internal fun applyHomeConversationFilterToRow(
        listVg: ViewGroup,
        row: View,
        slot: Int,
        dp: Float
    ): Boolean {

        if (isAdapterFilterInstalledFor(listVg)) {
            restoreFilteredConversationRow(row)
            return false
        }

        val active = isHomeFilterBarActiveNow(GlobalBgFeature.lastConfig)
        val filterTab = if (active) GlobalBgFeature.cachedHomeFilterTab else DxConfig.HOME_FILTER_ALL

        if ((listVg is ListView && slot < listVg.headerViewsCount) || isFoldedPinnedChatsBannerRow(row, dp)) {
            restoreFilteredConversationRow(row)
            return false
        }
        if (!active || filterTab == DxConfig.HOME_FILTER_ALL) {
            restoreFilteredConversationRow(row)
            return false
        }

        val wasCollapsed = row.getTag(GlobalBgFeature.TAG_KEY_FILTER_COLLAPSED) == true
        if (wasCollapsed && row is ViewGroup) {
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i) ?: continue
                val savedVis = c.getTag(GlobalBgFeature.TAG_KEY_ORIG_VIS) as? Int
                if (savedVis != null) c.visibility = savedVis
            }
        }

        val meta = resolveConversationRowMeta(listVg, row, dp)
        val matches = ConversationFilterClassifier.matchesFilter(filterTab, meta)
        if (matches) {
            restoreFilteredConversationRow(row)
            return false
        }

        if (row.getTag(GlobalBgFeature.TAG_KEY_FILTER_ORIG_HEIGHT) == null) {
            val savedH = row.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT
            row.setTag(GlobalBgFeature.TAG_KEY_FILTER_ORIG_HEIGHT, savedH)
            GlobalBgFeature.modifiedViews.add(row)
        }
        if (row.getTag(GlobalBgFeature.TAG_KEY_FILTER_ORIG_MIN_HEIGHT) == null) {
            row.setTag(GlobalBgFeature.TAG_KEY_FILTER_ORIG_MIN_HEIGHT, row.minimumHeight)
            GlobalBgFeature.modifiedViews.add(row)
        }
        if (row.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) == null) {
            row.setTag(
                GlobalBgFeature.TAG_KEY_ORIG_PADDING,
                intArrayOf(row.paddingLeft, row.paddingTop, row.paddingRight, row.paddingBottom)
            )
            GlobalBgFeature.modifiedViews.add(row)
        }
        row.setTag(GlobalBgFeature.TAG_KEY_FILTER_COLLAPSED, true)
        if (row is ViewGroup) {
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i) ?: continue
                if (c.getTag(GlobalBgFeature.TAG_KEY_ORIG_VIS) == null) {
                    c.setTag(GlobalBgFeature.TAG_KEY_ORIG_VIS, c.visibility)
                    GlobalBgFeature.modifiedViews.add(c)
                }
                if (c.visibility != View.GONE) c.visibility = View.GONE
            }
        }
        if (row.minimumHeight != 0) row.minimumHeight = 0
        if (row.paddingLeft != 0 || row.paddingTop != 0 || row.paddingRight != 0 || row.paddingBottom != 0) {
            row.setPadding(0, 0, 0, 0)
        }
        if (row.background != null) row.background = null
        row.layoutParams?.let { lp ->
            if (lp.height != 0) {
                lp.height = 0
                row.layoutParams = lp
            }
        }
        if (row.alpha != 0f) row.alpha = 0f
        return true
    }

    private val convFlagFieldMap = java.util.concurrent.ConcurrentHashMap<Class<*>, java.util.Optional<Field>>()
    private val convBoolTopFieldMap = java.util.concurrent.ConcurrentHashMap<Class<*>, java.util.Optional<Field>>()

    private fun findFieldFlag(cls: Class<*>): Field? {
        convFlagFieldMap[cls]?.let { return it.orElse(null) }
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField("field_flag")
                f.isAccessible = true
                convFlagFieldMap[cls] = java.util.Optional.of(f)
                return f
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        convFlagFieldMap[cls] = java.util.Optional.empty()
        return null
    }

    private fun findPinnedBoolField(cls: Class<*>): Field? {
        convBoolTopFieldMap[cls]?.let { return it.orElse(null) }
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            for (name in arrayOf("isPlacedTop", "placedTop", "isTop", "field_isPlacedTop")) {
                try {
                    val f = cur.getDeclaredField(name)
                    if (f.type == Boolean::class.javaPrimitiveType || f.type == Boolean::class.javaObjectType) {
                        f.isAccessible = true
                        convBoolTopFieldMap[cls] = java.util.Optional.of(f)
                        return f
                    }
                } catch (_: NoSuchFieldException) {
                }
            }
            cur = cur.superclass
        }
        convBoolTopFieldMap[cls] = java.util.Optional.empty()
        return null
    }

    private fun extractPinnedFromObject(obj: Any?, depth: Int): Boolean? {
        if (obj == null || depth > 2) return null
        val cls = obj.javaClass
        val cn = cls.name
        if (cn.startsWith("android.") || cn.startsWith("java.") || cn.startsWith("kotlin.")) return null

        val directField = findFieldFlag(cls)
        if (directField != null) {
            val flag = (directField.get(obj) as? Number)?.toLong() ?: 0L
            return (flag and (1L shl 62)) != 0L
        }
        val boolField = findPinnedBoolField(cls)
        if (boolField != null) {
            return (boolField.get(obj) as? Boolean) == true
        }

        if (depth < 2) {
            var cur: Class<*>? = cls
            while (cur != null && cur != Any::class.java && !cur.name.startsWith("android.") && !cur.name.startsWith("java.")) {
                for (f in cur.declaredFields) {
                    if (Modifier.isStatic(f.modifiers) || f.type.isPrimitive) continue
                    val ft = f.type.name
                    if (ft.startsWith("android.") || ft.startsWith("java.") || ft.startsWith("kotlin.")) continue
                    try {
                        f.isAccessible = true
                        val sub = f.get(obj) ?: continue
                        val res = extractPinnedFromObject(sub, depth + 1)
                        if (res != null) return res
                    } catch (_: Throwable) {
                    }
                }
                cur = cur.superclass
            }
        }
        return null
    }

    private fun resolveRecyclerAdapterItem(rv: ViewGroup, row: View): Any? {
        return try {

            for (mName in arrayOf("getChildViewHolder", "findContainingViewHolder")) {
                try {
                    val vh = rv.javaClass.getMethod(mName, View::class.java).invoke(rv, row)
                    if (vh != null) {
                        extractPinnedFromObject(vh, 0)?.let { return vh }
                    }
                } catch (_: Throwable) {
                }
            }

            var pos = -1
            for (mName in arrayOf("getChildAdapterPosition", "getChildLayoutPosition", "getChildPosition")) {
                try {
                    val p = (rv.javaClass.getMethod(mName, View::class.java).invoke(rv, row) as? Int) ?: -1
                    if (p >= 0) {
                        pos = p
                        break
                    }
                } catch (_: Throwable) {
                }
            }
            if (pos < 0) return null
            val adapter = try {
                rv.javaClass.getMethod("getAdapter").invoke(rv)
            } catch (_: Throwable) {
                null
            } ?: return null
            for (mName in arrayOf("getItem", "getItemData", "getData")) {
                try {
                    val m = adapter.javaClass.getMethod(mName, Int::class.javaPrimitiveType)
                    m.invoke(adapter, pos)?.let { return it }
                } catch (_: Throwable) {
                }
            }

            var cur: Class<*>? = adapter.javaClass
            while (cur != null && cur != Any::class.java && !cur.name.startsWith("androidx.")) {
                for (f in cur.declaredFields) {
                    if (Modifier.isStatic(f.modifiers)) continue
                    if (List::class.java.isAssignableFrom(f.type)) {
                        f.isAccessible = true
                        val list = f.get(adapter) as? List<*> ?: continue
                        if (pos in list.indices) {
                            list[pos]?.let { return it }
                        }
                    }
                }
                cur = cur.superclass
            }
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun isConversationRowPinned(row: View): Boolean {
        return try {

            val parent = row.parent
            if (parent is ListView) {
                val pos = parent.getPositionForView(row)
                if (pos >= 0) {
                    val adapter = parent.adapter
                    if (adapter != null) {
                        val directItem = try { adapter.getItem(pos) } catch (_: Throwable) { null }
                        extractPinnedFromObject(directItem, 0)?.let { return it }
                        val hdrCnt = parent.headerViewsCount
                        if (hdrCnt > 0 && pos >= hdrCnt) {
                            val adjItem = try { adapter.getItem(pos - hdrCnt) } catch (_: Throwable) { null }
                            extractPinnedFromObject(adjItem, 0)?.let { return it }
                        }
                    }
                }
            }

            if (parent is ViewGroup && parent.javaClass.name.contains("RecyclerView")) {
                val rvItem = resolveRecyclerAdapterItem(parent, row)
                extractPinnedFromObject(rvItem, 0)?.let { return it }
            }

            extractPinnedFromObject(row.tag, 0)?.let { return it }
            if (row is ViewGroup) {
                for (i in 0 until min(row.childCount, 3)) {
                    extractPinnedFromObject(row.getChildAt(i)?.tag, 0)?.let { return it }
                }
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    private fun hasBottomRightMuteIcon(row: View, dp: Float): Boolean {
        if (row !is ViewGroup || row.width <= 0 || row.height <= 0) return false
        val rowLoc = IntArray(2)
        row.getLocationInWindow(rowLoc)
        val childLoc = IntArray(2)
        val minX = rowLoc[0] + (row.width * 0.72f).toInt()
        val minY = rowLoc[1] + (row.height * 0.45f).toInt()
        val minW = (8f * dp).toInt()
        val maxW = (28f * dp).toInt()
        fun scan(v: View, depth: Int): Boolean {
            if (depth > 6 || v.visibility != View.VISIBLE) return false
            if (v is ImageView && v.drawable != null && v.width in minW..maxW && v.height in minW..maxW) {
                v.getLocationInWindow(childLoc)
                if (childLoc[0] >= minX && childLoc[1] >= minY) return true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (scan(c, depth + 1)) return true
                }
            }
            return false
        }
        return scan(row, 0)
    }

    internal fun styleConversationCardRow(
        row: View,
        isNight: Boolean,
        dp: Float,
        loc: IntArray,
        preloadedScheme: MaterialMonetScheme? = null
    ) {
        val darkCard = GlobalBgWallpaperStore.isDarkCardTheme()
        val scheme = preloadedScheme ?: if (darkCard) GlobalBgWallpaperStore.resolveMonetScheme(row.context) else null
        val cardColor = scheme?.cardSurface ?: 0xFF1E1E1E.toInt()
        val cur = row.background
        val card = if (cur is ConversationGlassCardDrawable) {
            if (cur.updateTheme(isNight, darkCard, cardColor)) row.invalidate()
            cur
        } else {
            if (row.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
                row.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, cur ?: NullBgSentinel)
                GlobalBgFeature.modifiedViews.add(row)
            }
            ConversationGlassCardDrawable(row, isNight, darkCard, dp, cardColor).also { row.background = it }
        }
        val marginXPct = GlobalBgFeature.cachedChatCardMarginXPct
        val gapYPct = GlobalBgFeature.cachedChatCardGapYPct
        val radiusMode = GlobalBgFeature.cachedChatCardRadiusMode
        val starEnabled = GlobalBgFeature.cachedPinnedStarEnabled
        if (card.updateLayoutConfig(marginXPct, gapYPct, radiusMode, GlobalBgFeature.cachedGlobalCardRadiusDp)) {
            row.invalidate()
        }
        val pinned = starEnabled && isConversationRowPinned(row)
        val hasMute = if (pinned) hasBottomRightMuteIcon(row, dp) else false
        if (card.updatePinnedState(pinned, hasMute)) {
            row.invalidate()
        }

        val origPad = (row.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
            row.paddingLeft, row.paddingTop, row.paddingRight, row.paddingBottom
        ).also {
            row.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
            GlobalBgFeature.modifiedViews.add(row)
        }
        val rowW = row.width
        val uiScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.82f, 1.20f)
        val marginRatio = marginXPct / 100f
        val extraL = if (rowW > 0) (rowW * marginRatio * 0.80f).toInt() else 0
        val extraR = if (rowW > 0) (rowW * marginRatio * 0.73f).toInt() else 0
        val extraV = if (rowW > 0) (rowW * (0.003f + gapYPct * 0.0017f) * uiScale).toInt().coerceAtMost((16f * dp).toInt()) else 0
        val wantL = origPad[0] + extraL
        val wantT = origPad[1] + extraV
        val wantR = origPad[2] + extraR
        val wantB = origPad[3] + extraV
        if (row.paddingLeft != wantL || row.paddingTop != wantT || row.paddingRight != wantR || row.paddingBottom != wantB) {
            row.setPadding(wantL, wantT, wantR, wantB)
        }

        val wantMinH = (64f * dp * uiScale).toInt().coerceIn((52f * dp).toInt(), (84f * dp).toInt())
        if (row.minimumHeight != wantMinH) {
            row.minimumHeight = wantMinH
        }

        if (!darkCard) {
            row.getLocationInWindow(loc)
            if (loc[1] != card.lastWindowY) {
                row.invalidate()
            }
        }
        val avatarHaloColor = when {
            scheme != null && scheme.isDark -> scheme.primary
            scheme != null -> scheme.outlineVariant
            isNight -> 0xFFD8E4FF.toInt()
            else -> 0xFF1F2937.toInt()
        }
        if (row is ViewGroup) {
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i) ?: continue
                GlobalBgViewStylist.clearConversationCardInner(c, isNight, dp, depth = 0, avatarHaloColor = avatarHaloColor)
            }
        }
    }

}
