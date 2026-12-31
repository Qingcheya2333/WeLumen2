package com.example.dx.feature.sns

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.feature.sns.MomentsCardEngine.AutoAction
import com.example.dx.feature.sns.MomentsCardEngine.CardHolderState
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxLog
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections

internal object MomentsActionBarAndDrawables {
    private const val TAG = MomentsCardEngine.TAG

    private const val TAG_KEY_PHOTO_OUTLINE = 0x5A584D03
    private const val TAG_KEY_AVATAR_CLIP_SIG = 0x5A584D09
    private const val TAG_KEY_FOOTER_WATCHED = 0x5A584D0A
    private const val TAG_NOTIFY_BELL = "dx_moments_notify_btn"
    private const val IMPROVE_HEADER_UIC = "com.tencent.mm.plugin.sns.ui.improve.component.header.ImproveHeaderUIC"
    private const val SNS_COMMENT_FOOTER_CLASS = "com.tencent.mm.plugin.sns.ui.SnsCommentFooter"

    private val headerUicByActivity = Collections.synchronizedMap(java.util.WeakHashMap<Activity, WeakReference<Any>>())
    private val unreadCountByActivity = Collections.synchronizedMap(java.util.WeakHashMap<Activity, Int>())
    private val notifyBtnByActivity = Collections.synchronizedMap(java.util.WeakHashMap<Activity, WeakReference<MomentsNotifyBellView>>())
    private val commentFooterByActivity = Collections.synchronizedMap(java.util.WeakHashMap<Activity, WeakReference<ViewGroup>>())
    private val lastFooterScanMsByActivity = Collections.synchronizedMap(java.util.WeakHashMap<Activity, Long>())
    private val actionBarThrottleMap = Collections.synchronizedMap(java.util.WeakHashMap<View, LongArray>())
    private val transparentColorDrawable = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
    @Volatile private var actionBarSetPrimaryBgMethod: Method? = null

    internal fun installCoverCollapseHook(hooker: DxHooker, classLoader: ClassLoader) {
        try {
            val coverCls = Class.forName(
                "com.tencent.mm.plugin.sns.ui.improve.cover.SnsImproveCoverLayout",
                false,
                classLoader
            )
            val onMeasure = coverCls.getDeclaredMethod(
                "onMeasure",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            val setMeasured = MomentsCardEngine.getSetMeasuredMethod() ?: return

            hooker.hook("global_bg", "dx.moments-card.cover-measure", onMeasure) { chain ->
                val self = chain.thisObject as? View
                val hideCover = MomentsCardEngine.activeConfig?.isMomentsHideCoverEnabled() ?: true
                if (self != null && MomentsCardEngine.isEnabled() && hideCover && MomentsCardEngine.isInsideTimelineActivity(self.context)) {
                    setMeasured.invoke(self, 0, 0)
                    null
                } else {
                    chain.proceed()
                }
            }
            DxLog.i(TAG, "Installed SnsImproveCoverLayout zero-height hook")
        } catch (t: Throwable) {
            DxLog.w(TAG, "SnsImproveCoverLayout hook fallback: ${t.message}")
        }
    }

    internal fun installHeaderNotifyHook(hooker: DxHooker, classLoader: ClassLoader) {
        try {
            val uicCls = Class.forName(IMPROVE_HEADER_UIC, false, classLoader)
            val syncUic: (Any?) -> Unit = { uic ->
                if (uic != null) {
                    val act = resolveUicActivity(uic)
                    if (act != null) {
                        headerUicByActivity[act] = WeakReference(uic)
                        val count = readHeaderUnreadCount(uic)
                        if (count >= 0) {
                            unreadCountByActivity[act] = count
                            MomentsCardEngine.mainHandler.post {
                                notifyBtnByActivity[act]?.get()?.updateUnread(count)
                            }
                        }
                    }
                }
            }
            for (m in uicCls.declaredMethods) {
                if (m.name == "onCreate" || m.name == "onResume" || m.name == "onNotifyChange") {
                    m.isAccessible = true
                    hooker.hook("global_bg", "dx.moments-card.header-${m.name}", m) { chain ->
                        val res = chain.proceed()
                        syncUic(chain.thisObject)
                        res
                    }
                }
            }
            DxLog.i(TAG, "Installed ImproveHeaderUIC unread notification sync hooks")
        } catch (t: Throwable) {
            DxLog.w(TAG, "ImproveHeaderUIC notify hook skipped: ${t.message}")
        }
    }

    internal fun installCommentFooterHooks(hooker: DxHooker, classLoader: ClassLoader) {
        try {
            val footerCls = Class.forName(SNS_COMMENT_FOOTER_CLASS, false, classLoader)
            var hooked = 0
            footerCls.declaredConstructors.forEachIndexed { idx, ctor ->
                try {
                    ctor.isAccessible = true
                    hooker.hook("global_bg", "dx.moments-card.comment-footer-ctor-$idx", ctor) { chain ->
                        val res = chain.proceed()
                        val vg = chain.thisObject as? ViewGroup
                        if (vg != null && MomentsCardEngine.activeConfig?.isFeatureEnabled("global_bg") != false) {
                            registerAndWatchCommentFooter(vg)
                        }
                        res
                    }
                    hooked++
                } catch (_: Throwable) {
                }
            }
            val watchMethods = setOf("setVisibility", "onLayout", "onFinishInflate", "onAttachedToWindow")
            var mIdx = 0
            for (m in footerCls.declaredMethods) {
                if (m.name !in watchMethods) continue
                try {
                    m.isAccessible = true
                    hooker.hook("global_bg", "dx.moments-card.comment-footer-${m.name}-${mIdx++}", m) { chain ->
                        val res = chain.proceed()
                        val vg = chain.thisObject as? ViewGroup
                        if (vg != null && MomentsCardEngine.activeConfig?.isFeatureEnabled("global_bg") != false) {
                            registerAndWatchCommentFooter(vg)
                            if (vg.visibility == View.VISIBLE) {
                                styleSnsCommentFooter(vg)
                            }
                        }
                        res
                    }
                    hooked++
                } catch (_: Throwable) {
                }
            }
            DxLog.i(TAG, "Installed SnsCommentFooter opaque-surface protection hooks ($hooked)")
        } catch (t: Throwable) {
            DxLog.w(TAG, "SnsCommentFooter hook fallback (will use decorView scan): ${t.message}")
        }
    }

    private fun registerAndWatchCommentFooter(footer: ViewGroup) {
        val act = MomentsCardEngine.unwrapActivityFromCtx(footer.context)
        if (act != null) {
            commentFooterByActivity[act] = WeakReference(footer)
        }
        if (footer.getTag(TAG_KEY_FOOTER_WATCHED) != true) {
            footer.setTag(TAG_KEY_FOOTER_WATCHED, true)
            footer.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v is ViewGroup && v.visibility == View.VISIBLE && MomentsCardEngine.activeConfig?.isFeatureEnabled("global_bg") != false) {
                    styleSnsCommentFooter(v)
                }
            }
        }
    }

    internal fun ensureCommentFooterStyledForContext(ctx: Context?, forceScan: Boolean = false) {
        if (MomentsCardEngine.activeConfig?.isFeatureEnabled("global_bg") == false) return
        val act = MomentsCardEngine.unwrapActivityFromCtx(ctx) ?: return
        var footer = commentFooterByActivity[act]?.get()
        if (footer == null || !footer.isAttachedToWindow) {
            val now = SystemClock.uptimeMillis()
            val lastScan = lastFooterScanMsByActivity[act] ?: 0L
            if (forceScan || (now - lastScan) >= 400L) {
                lastFooterScanMsByActivity[act] = now
                val decor = act.window?.decorView as? ViewGroup
                if (decor != null) {
                    footer = findCommentFooterInTree(decor, 0)
                    if (footer != null) {
                        registerAndWatchCommentFooter(footer)
                    }
                }
            }
        }
        if (footer != null && footer.visibility == View.VISIBLE) {
            styleSnsCommentFooter(footer)
        }
    }

    private fun findCommentFooterInTree(node: View, depth: Int): ViewGroup? {
        if (depth > 14) return null
        val cn = node.javaClass.name
        if (node is ViewGroup) {
            if (cn.contains("SnsCommentFooter", ignoreCase = true) ||
                cn.contains("CommentFooter", ignoreCase = true)
            ) {
                return node
            }
            if (cn.contains("RecyclerView") || cn.contains("ListView") || cn.contains("ActionBar")) {
                return null
            }
            if (node.visibility == View.VISIBLE) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    if (c is EditText && c.visibility == View.VISIBLE) {
                        val hint = c.hint?.toString().orEmpty()
                        if (hint.contains("发表评论") || hint.contains("回复") || hint.contains("Comment", ignoreCase = true)) {
                            return node
                        }
                    }
                }
            }
            for (i in 0 until node.childCount) {
                val found = findCommentFooterInTree(node.getChildAt(i) ?: continue, depth + 1)
                if (found != null) return found
            }
        }
        return null
    }

    internal fun isProtectedCommentFooterView(v: View): Boolean {
        if (v.background is SnsCommentFooterDrawable || v.background is SnsCommentInputPillDrawable) return true
        if (MomentsCommentBeautifier.isProtectedCommentFooterView(v)) return true
        if (v is ViewGroup && v.childCount in 1..12) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (c is EditText) return true
            }
        }
        return false
    }

    private fun styleSnsCommentFooter(footer: ViewGroup) {
        try {
            val ctx = footer.context ?: return
            val dp = ctx.resources.displayMetrics.density
            val screenH = ctx.resources.displayMetrics.heightPixels
            val scheme = com.example.dx.feature.globalBg.GlobalBgFeature.resolveMonetScheme(ctx, MomentsCardEngine.activeConfig)
            val isNight = scheme.isDark

            val opaqueCardBg = (0xFF shl 24) or (scheme.cardSurface and 0x00FFFFFF)
            val hairlineColor = ((if (isNight) 0xA8 else 0xC8) shl 24) or (scheme.outlineVariant and 0x00FFFFFF)
            val opaquePillBg = (0xFF shl 24) or (scheme.searchPillSurface and 0x00FFFFFF)
            val pillStrokeColor = ((if (isNight) 0x62 else 0x7E) shl 24) or (scheme.outlineVariant and 0x00FFFFFF)
            val borderPx = (1f * dp).coerceAtLeast(1f)
            val pillStrokePx = (0.85f * dp).coerceAtLeast(1f)
            val pillRadiusPx = 12f * dp

            fun applyOpaqueBarBg(target: View, withTopHairline: Boolean) {
                val wantBorder = if (withTopHairline) borderPx else 0f
                val cur = target.background
                if (cur !is SnsCommentFooterDrawable ||
                    cur.fillColor != opaqueCardBg ||
                    cur.borderColor != hairlineColor ||
                    kotlin.math.abs(cur.borderWidthPx - wantBorder) > 0.1f
                ) {
                    target.background = SnsCommentFooterDrawable(opaqueCardBg, hairlineColor, wantBorder)
                }
                if (target.alpha < 0.99f) target.alpha = 1f
            }

            val isFullHeightWrapper = footer.height > (screenH * 0.65f).toInt()
            if (!isFullHeightWrapper) {
                applyOpaqueBarBg(footer, withTopHairline = true)
            }
            if (footer.elevation < 4f * dp) {
                footer.elevation = 4f * dp
            }

            val footerW = footer.width.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels
            val minPadH = (12f * dp).toInt()
            val minPadV = (6f * dp).toInt()

            fun walk(node: View, depth: Int) {
                if (depth > 7) return
                if (node is Button) return
                if (node is EditText) {
                    val cur = node.background
                    if (cur !is SnsCommentInputPillDrawable ||
                        cur.fillColor != opaquePillBg ||
                        cur.strokeColor != pillStrokeColor
                    ) {
                        node.background = SnsCommentInputPillDrawable(
                            fillColor = opaquePillBg,
                            strokeColor = pillStrokeColor,
                            radiusPx = pillRadiusPx,
                            strokeWidthPx = pillStrokePx
                        )
                    }
                    if (node.currentTextColor != scheme.onSurface) {
                        node.setTextColor(scheme.onSurface)
                    }
                    if (node.hintTextColors?.defaultColor != scheme.onSurfaceVariant) {
                        node.setHintTextColor(scheme.onSurfaceVariant)
                    }
                    val pL = maxOf(node.paddingLeft, minPadH)
                    val pR = maxOf(node.paddingRight, minPadH)
                    val pT = maxOf(node.paddingTop, minPadV)
                    val pB = maxOf(node.paddingBottom, minPadV)
                    if (node.paddingLeft != pL || node.paddingTop != pT || node.paddingRight != pR || node.paddingBottom != pB) {
                        node.setPadding(pL, pT, pR, pB)
                    }

                    var p = node.parent as? ViewGroup
                    var hops = 0
                    while (p != null && hops++ < 3) {
                        val pw = if (p.width > 0) p.width else p.measuredWidth
                        val ph = if (p.height > 0) p.height else p.measuredHeight
                        if (pw >= (footerW * 0.85f).toInt() && ph in 1..(180f * dp).toInt()) {
                            applyOpaqueBarBg(p, withTopHairline = isFullHeightWrapper || p === footer)
                            break
                        }
                        if (p === footer) break
                        p = p.parent as? ViewGroup
                    }
                    return
                }
                if (node is ViewGroup) {
                    val cn = node.javaClass.name
                    if (node !== footer && node.visibility == View.VISIBLE &&
                        (cn.contains("SmileyPanel", ignoreCase = true) ||
                            cn.contains("ChatFooterPanel", ignoreCase = true) ||
                            cn.contains("EmojiPanel", ignoreCase = true) ||
                            cn.contains("CommentFooter", ignoreCase = true))
                    ) {
                        val nh = if (node.height > 0) node.height else node.measuredHeight
                        if (nh <= (screenH * 0.65f).toInt()) {
                            applyOpaqueBarBg(node, withTopHairline = true)
                        }
                    }
                    for (i in 0 until node.childCount) {
                        val c = node.getChildAt(i) ?: continue
                        walk(c, depth + 1)
                    }
                }
            }
            walk(footer, 0)
        } catch (_: Throwable) {
        }
    }

    private fun resolveUicActivity(uic: Any): Activity? {
        var c: Class<*>? = uic.javaClass
        while (c != null && c != Any::class.java) {
            try {
                val m = c.getDeclaredMethod("getActivity")
                m.isAccessible = true
                val act = m.invoke(uic) as? Activity
                if (act != null) return act
            } catch (_: Throwable) {
            }
            c = c.superclass
        }
        return null
    }

    private fun readHeaderUnreadCount(uic: Any): Int {
        try {
            val f = uic.javaClass.getDeclaredField("msgNotifyNum").apply { isAccessible = true }
            val v = f.get(uic) as? Int
            if (v != null && v >= 0) return v
        } catch (_: Throwable) {
        }
        try {
            val m = uic.javaClass.getDeclaredMethod("getMsgNotifyContent").apply { isAccessible = true }
            val tv = m.invoke(uic) as? TextView
            val txt = tv?.text?.toString().orEmpty()
            val num = Regex("\\d+").find(txt)?.value?.toIntOrNull()
            if (num != null) return num
        } catch (_: Throwable) {
        }
        return -1
    }

    private fun openMomentsNotifications(activity: Activity) {

        val uic = headerUicByActivity[activity]?.get()
        if (uic != null) {
            try {
                val m = uic.javaClass.getDeclaredMethod("gotoNotifyMsgUI").apply { isAccessible = true }
                m.invoke(uic)
                unreadCountByActivity[activity] = 0
                notifyBtnByActivity[activity]?.get()?.updateUnread(0)
                DxLog.i(TAG, "Opened Moments notifications via ImproveHeaderUIC.gotoNotifyMsgUI()")
                return
            } catch (t: Throwable) {
                DxLog.w(TAG, "gotoNotifyMsgUI() invoke failed, using Intent fallback: ${t.message}")
            }
        }

        val candidates = listOf(
            "com.tencent.mm.plugin.sns.ui.SnsMsgUIWithAll",
            "com.tencent.mm.plugin.sns.ui.SnsMsgUIWithRelevance",
            "com.tencent.mm.plugin.sns.ui.SnsMsgUI"
        )
        for (clsName in candidates) {
            try {
                val intent = Intent().setClassName(activity.packageName, clsName).apply {
                    putExtra("sns_msg_force_show_all", false)
                    putExtra("sns_msg_comment_list_scene", 1)
                }
                activity.startActivity(intent)
                unreadCountByActivity[activity] = 0
                notifyBtnByActivity[activity]?.get()?.updateUnread(0)
                DxLog.i(TAG, "Opened Moments notifications via $clsName")
                return
            } catch (_: Throwable) {
            }
        }
    }

    internal fun styleMomentsActionBar(bar: View, isNight: Boolean, dp: Float) {
        if (!MomentsCardEngine.isEnabled()) return
        val act = MomentsCardEngine.unwrapActivityFromCtx(bar.context)
        val showBell = MomentsCardEngine.activeConfig?.isMomentsBannerBellEnabled() ?: true
        val unread = if (act != null) (unreadCountByActivity[act] ?: 0) else 0
        val now = SystemClock.uptimeMillis()
        val stateSig = ((if (isNight) 1 else 0).toLong() shl 40) or
            ((if (showBell) 1 else 0).toLong() shl 39) or
            ((unread and 0xFFFF).toLong() shl 20) or
            (bar.width and 0xFFFFF).toLong()
        val stamp = actionBarThrottleMap[bar]
        if (stamp != null && stamp[1] == stateSig && (now - stamp[0]) < 450L) {
            return
        }
        if (stamp != null) {
            stamp[0] = now
            stamp[1] = stateSig
        } else {
            actionBarThrottleMap[bar] = longArrayOf(now, stateSig)
        }

        val fgColor = if (isNight) 0xFFF5F5F7.toInt() else 0xFF14161A.toInt()

        if (bar.javaClass.name.contains("ActionBarContainer")) {
            try {
                val m = actionBarSetPrimaryBgMethod
                    ?: bar.javaClass.getMethod("setPrimaryBackground", Drawable::class.java)
                        .also { actionBarSetPrimaryBgMethod = it }
                m.invoke(bar, transparentColorDrawable)
            } catch (_: Throwable) {
            }
        }
        fun walk(node: View, d: Int) {
            if (d > 8) return
            if (node.tag == TAG_NOTIFY_BELL || isProtectedCommentFooterView(node)) return
            if (node is TextView) {
                val txt = node.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty()) {
                    if (node.alpha < 0.99f) node.alpha = 1f
                    if (node.visibility != View.VISIBLE && (txt == "朋友圈" || txt == "Moments")) {
                        node.visibility = View.VISIBLE
                    }
                    if (node.currentTextColor != fgColor) {
                        node.setTextColor(fgColor)
                    }
                    if ((txt == "朋友圈" || txt == "Moments") && node.typeface !== Typeface.DEFAULT_BOLD) {
                        node.setTypeface(Typeface.DEFAULT_BOLD)
                    }
                }
                return
            }
            if (node is ImageView) {
                if (node.alpha < 0.99f && node.visibility == View.VISIBLE) node.alpha = 1f
                if (node.drawable != null && node.width <= (72 * dp).toInt() && node.height <= (72 * dp).toInt()) {

                    val barW = bar.width
                    val isRightCamera = barW > 0 && node.left > barW * 0.65f
                    if (isRightCamera) {
                        val iconSize = (24f * dp).toInt().coerceAtLeast(36)
                        val customCam = try {
                            DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_MOMENTS_CAMERA, iconSize, fgColor)
                        } catch (_: Throwable) {
                            null
                        }
                        if (customCam != null && !customCam.isRecycled) {
                            val curBd = node.drawable as? BitmapDrawable
                            if (curBd == null || curBd.bitmap !== customCam) {
                                node.setImageDrawable(BitmapDrawable(node.resources, customCam))
                            }
                            node.clearColorFilter()
                            return
                        }
                    }
                    tintWeOrStdIcon(node, fgColor)
                } else if (node.drawable == null && node.background != null) {
                    node.background = null
                }
                return
            }
            if (node is ViewGroup) {
                if (node.alpha < 0.99f && node.visibility == View.VISIBLE) node.alpha = 1f
                if (node !== bar && node.background != null) {
                    node.background = null
                }
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, d + 1)
                }
            } else {
                if (node.height >= (24 * dp).toInt() && node.width >= (160 * dp).toInt()) {
                    if (node.background != null) node.background = null
                    if (node.alpha > 0f) node.alpha = 0f
                }
            }
        }
        walk(bar, 0)

        if (bar is FrameLayout && bar.javaClass.name.contains("ActionBarContainer")) {
            syncMomentsBannerNotifyButton(bar, fgColor, isNight, dp)
        }
    }

    private fun syncMomentsBannerNotifyButton(
        bar: FrameLayout,
        fgColor: Int,
        isNight: Boolean,
        dp: Float
    ) {
        val act = MomentsCardEngine.unwrapActivityFromCtx(bar.context) ?: return
        val showBell = MomentsCardEngine.activeConfig?.isMomentsBannerBellEnabled() ?: true
        var bell = bar.findViewWithTag<MomentsNotifyBellView>(TAG_NOTIFY_BELL)
        if (!showBell) {
            if (bell != null && bell.visibility != View.GONE) bell.visibility = View.GONE
            return
        }
        if (bell == null) {
            bell = MomentsNotifyBellView(act).apply {
                tag = TAG_NOTIFY_BELL
                contentDescription = "朋友圈消息提醒"
                setOnClickListener { openMomentsNotifications(act) }
            }
            val sizePx = (38f * dp).toInt()
            val lp = FrameLayout.LayoutParams(sizePx, sizePx, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                marginEnd = (52f * dp).toInt()
            }
            bar.addView(bell, lp)
            notifyBtnByActivity[act] = WeakReference(bell)
        } else if (bell.visibility != View.VISIBLE) {
            bell.visibility = View.VISIBLE
        }

        if (bar.width > 0) {
            val barLoc = IntArray(2)
            bar.getLocationOnScreen(barLoc)
            var camLeftInBar = Int.MAX_VALUE
            fun findRightmostCamera(v: View, depth: Int) {
                if (depth > 7 || v.tag == TAG_NOTIFY_BELL || v.visibility != View.VISIBLE) return
                if (v is ImageView && v.width in (18 * dp).toInt()..(76 * dp).toInt() && v.height > 0) {
                    val vLoc = IntArray(2)
                    v.getLocationOnScreen(vLoc)
                    val relLeft = vLoc[0] - barLoc[0]
                    if (relLeft > bar.width * 0.68f && relLeft < camLeftInBar) {
                        camLeftInBar = relLeft
                    }
                } else if (v is ViewGroup) {
                    for (i in 0 until v.childCount) {
                        findRightmostCamera(v.getChildAt(i) ?: continue, depth + 1)
                    }
                }
            }
            findRightmostCamera(bar, 0)
            val desiredMarginEnd = if (camLeftInBar < bar.width) {
                (bar.width - camLeftInBar) + (6f * dp).toInt()
            } else {
                (52f * dp).toInt()
            }
            val lp = bell.layoutParams as? FrameLayout.LayoutParams
            if (lp != null && lp.marginEnd != desiredMarginEnd) {
                lp.marginEnd = desiredMarginEnd
                bell.layoutParams = lp
            }
        }

        headerUicByActivity[act]?.get()?.let { uic ->
            val live = readHeaderUnreadCount(uic)
            if (live >= 0) unreadCountByActivity[act] = live
        }
        val unread = unreadCountByActivity[act] ?: 0
        bell.updateStyle(fgColor, isNight)
        bell.updateUnread(unread)
    }

    internal fun containsOwnCoverHeader(vg: ViewGroup, depth: Int): Boolean {
        if (depth > 5) return false
        val name = vg.javaClass.name
        if (name.endsWith("SnsImproveCoverLayout") ||
            name.endsWith("SnsHeader") ||
            name.endsWith("SnsCoverContainerLayout")
        ) {
            return true
        }
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            val cn = c.javaClass.name
            if (cn.endsWith("SnsImproveCoverLayout") ||
                cn.endsWith("SnsHeader") ||
                cn.endsWith("SnsCoverContainerLayout") ||
                cn.endsWith("SnsCoverFadeImageView")
            ) {
                return true
            }
            if (c is ViewGroup && containsOwnCoverHeader(c, depth + 1)) {
                return true
            }
        }
        return false
    }

    internal fun collapseOwnCoverHeader(headerRoot: ViewGroup, dp: Float) {
        headerRoot.setBackgroundColor(Color.TRANSPARENT)
        var hasUnreadNotice = false

        fun walkHide(v: View, depth: Int) {
            if (depth > 7) return
            val cn = v.javaClass.name
            if (v is ViewGroup && isUnreadMomentsNotifyContainer(v)) {

                val act = MomentsCardEngine.unwrapActivityFromCtx(v.context)
                if (act != null && v.visibility == View.VISIBLE) {
                    val num = extractUnreadCountFromView(v)
                    if (num > 0) {
                        unreadCountByActivity[act] = num
                        notifyBtnByActivity[act]?.get()?.updateUnread(num)
                    }
                }
                if (v.visibility != View.GONE) v.visibility = View.GONE
                return
            }
            if (cn.endsWith("SnsImproveCoverLayout") ||
                cn.endsWith("SnsCoverContainerLayout") ||
                cn.endsWith("SnsCoverFadeImageView") ||
                cn.contains("SnsBackPreview") ||
                cn.contains("Cover")
            ) {
                if (v.visibility != View.GONE) v.visibility = View.GONE
                val lp = v.layoutParams
                if (lp != null && lp.height != 0) {
                    lp.height = 0
                    v.layoutParams = lp
                }
                return
            }
            if (v is ImageView || v is TextView) {
                if (v.visibility != View.GONE) v.visibility = View.GONE
                return
            }
            if (v is ViewGroup) {
                v.setBackgroundColor(Color.TRANSPARENT)
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walkHide(c, depth + 1)
                }
            } else {
                if (v.visibility != View.GONE) v.visibility = View.GONE
            }
        }

        walkHide(headerRoot, 0)

        val padTop = (2f * dp).toInt()
        val padBot = (2f * dp).toInt()
        if (headerRoot.paddingTop != padTop || headerRoot.paddingBottom != padBot) {
            headerRoot.setPadding(headerRoot.paddingLeft, padTop, headerRoot.paddingRight, padBot)
        }
        val lp = headerRoot.layoutParams
        val targetH = if (hasUnreadNotice) ViewGroup.LayoutParams.WRAP_CONTENT else (4f * dp).toInt()
        if (lp != null && lp.height != targetH) {
            lp.height = targetH
            headerRoot.layoutParams = lp
        }
    }

    private fun isUnreadMomentsNotifyContainer(vg: ViewGroup): Boolean {
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i)
            if (c is TextView) {
                val t = c.text?.toString().orEmpty()
                if (t.contains("新消息") || t.contains("new message", ignoreCase = true)) {
                    return true
                }
            }
        }
        return false
    }

    private fun extractUnreadCountFromView(vg: ViewGroup): Int {
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i)
            if (c is TextView) {
                val n = Regex("\\d+").find(c.text?.toString().orEmpty())?.value?.toIntOrNull()
                if (n != null && n > 0) return n
            } else if (c is ViewGroup) {
                val nested = extractUnreadCountFromView(c)
                if (nested > 0) return nested
            }
        }
        return 0
    }

    internal fun computeMomentsTopClearancePx(ctx: Context, dp: Float): Int {
        var statusH = (32 * dp).toInt()
        try {
            val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (id > 0) statusH = ctx.resources.getDimensionPixelSize(id)
        } catch (_: Throwable) {
        }
        val actionBarH = (46 * dp).toInt()
        return statusH + actionBarH + (2 * dp).toInt()
    }

    internal fun updateFooterCountsOnly(
        state: CardHolderState,
        displayLiked: Boolean,
        displayLikeCount: Int,
        displayCommentCount: Int,
        mutedText: Int
    ) {
        state.currentLiked = displayLiked
        state.currentLikeCount = displayLikeCount
        state.currentCommentCount = displayCommentCount

        if (state.heartDrawable.liked != displayLiked || state.heartDrawable.strokeColor != mutedText) {
            state.heartDrawable.liked = displayLiked
            state.heartDrawable.strokeColor = mutedText
            state.heartDrawable.invalidateSelf()
        }
        val wantLikeColor = if (displayLiked) 0xFFFF4D4F.toInt() else mutedText
        if (state.likeCountTv.currentTextColor != wantLikeColor) {
            state.likeCountTv.setTextColor(wantLikeColor)
        }
        val wantLikeTxt = if (displayLikeCount > 0) displayLikeCount.toString() else ""
        if (state.likeCountTv.text?.toString() != wantLikeTxt) {
            state.likeCountTv.text = wantLikeTxt
        }
        val wantLikeVis = if (displayLikeCount > 0) View.VISIBLE else View.GONE
        if (state.likeCountTv.visibility != wantLikeVis) {
            state.likeCountTv.visibility = wantLikeVis
        }

        if (state.commentIconDrawable.strokeColor != mutedText) {
            state.commentIconDrawable.strokeColor = mutedText
            state.commentIconDrawable.invalidateSelf()
        }
        if (state.commentCountTv.currentTextColor != mutedText) {
            state.commentCountTv.setTextColor(mutedText)
        }
        val wantCmtTxt = if (displayCommentCount > 0) displayCommentCount.toString() else ""
        if (state.commentCountTv.text?.toString() != wantCmtTxt) {
            state.commentCountTv.text = wantCmtTxt
        }
        val wantCmtVis = if (displayCommentCount > 0) View.VISIBLE else View.GONE
        if (state.commentCountTv.visibility != wantCmtVis) {
            state.commentCountTv.visibility = wantCmtVis
        }
    }

    internal fun ensureFooterPlacedAboveComments(
        footerBar: LinearLayout,
        itemView: ViewGroup,
        rightPanel: ViewGroup?,
        commentContainer: ViewGroup?,
        dp: Float
    ) {
        if (commentContainer is LinearLayout) {
            if (commentContainer.orientation != LinearLayout.VERTICAL) {
                commentContainer.orientation = LinearLayout.VERTICAL
            }
            if (commentContainer.visibility != View.VISIBLE) {
                commentContainer.visibility = View.VISIBLE
            }
            val curParent = footerBar.parent as? ViewGroup
            if (curParent === commentContainer) {
                if (commentContainer.indexOfChild(footerBar) != 0) {
                    commentContainer.removeView(footerBar)
                    commentContainer.addView(footerBar, 0)
                }
            } else {
                curParent?.removeView(footerBar)
                commentContainer.addView(footerBar, 0)
            }

            if (commentContainer.childCount > 1) {
                val interaction = commentContainer.getChildAt(1)
                val ilp = interaction?.layoutParams as? ViewGroup.MarginLayoutParams
                val wantTop = (2f * dp).toInt()
                if (ilp != null && ilp.topMargin > (6f * dp).toInt()) {
                    ilp.topMargin = wantTop
                    interaction.layoutParams = ilp
                }
            }
            return
        }

        if (footerBar.parent == null) {
            val targetHost = if (rightPanel is LinearLayout && rightPanel.orientation == LinearLayout.VERTICAL) {
                rightPanel
            } else {
                itemView
            }
            val insertIdx = if (targetHost === itemView && itemView.childCount > 0 &&
                itemView.getChildAt(itemView.childCount - 1).javaClass.name.endsWith("ImproveItemFooter")
            ) itemView.childCount - 1 else targetHost.childCount
            targetHost.addView(footerBar, insertIdx.coerceAtLeast(0))
        }
    }

    internal fun buildAndAttachMirrorStructure(
        itemView: ViewGroup,
        rightPanel: ViewGroup?,
        commentContainer: ViewGroup?,
        isNight: Boolean,
        dp: Float
    ): CardHolderState {
        val ctx = itemView.context

        val headerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (6f * dp).toInt()
            }
        }

        val avSize = (34f * dp).toInt()
        val initialAvPct = (MomentsCardEngine.activeConfig?.getGlobalAvatarRadiusPct() ?: 50).coerceIn(0, 50)
        val dxAvatarView = ClippedAvatarImageView(ctx, initialAvPct).apply {
            layoutParams = LinearLayout.LayoutParams(avSize, avSize).apply {
                marginEnd = (9f * dp).toInt()
            }
        }

        val nameCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val dxNickTv = TextView(ctx).apply {
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val dxTimeTv = TextView(ctx).apply {
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, (1f * dp).toInt(), 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        nameCol.addView(dxNickTv)
        nameCol.addView(dxTimeTv)
        headerRow.addView(dxAvatarView)
        headerRow.addView(nameCol)

        if (rightPanel != null) {
            compactRightPanelMargins(rightPanel, itemView)
        }

        val insertIdx = if (itemView.childCount > 0 &&
            itemView.getChildAt(0).javaClass.name.endsWith("ImproveItemHeader")
        ) 1 else 0
        itemView.addView(headerRow, insertIdx.coerceAtMost(itemView.childCount))

        val mutedColor = if (isNight) 0xFF989DA8.toInt() else 0xFF8A8F99.toInt()
        val footerBar = LinearLayout(ctx).apply {
            tag = "dx_moments_footer_bar"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (8f * dp).toInt(), 0, (4f * dp).toInt())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val iconPx = (21f * dp).toInt()
        val heartDrawable = HeartIconDrawable(mutedColor, dp)
        val likeCountTv = TextView(ctx).apply {
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(mutedColor)
            setPadding((6f * dp).toInt(), 0, 0, 0)
        }
        val likeBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding((2f * dp).toInt(), (5f * dp).toInt(), (18f * dp).toInt(), (5f * dp).toInt())
            addView(View(ctx).apply {
                background = heartDrawable
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            })
            addView(likeCountTv)
        }

        val spacer = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }

        val commentIconDrawable = CommentIconDrawable(mutedColor, dp)
        val commentCountTv = TextView(ctx).apply {
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(mutedColor)
            setPadding((6f * dp).toInt(), 0, 0, 0)
        }
        val commentBtn = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding((18f * dp).toInt(), (5f * dp).toInt(), (2f * dp).toInt(), (5f * dp).toInt())
            addView(View(ctx).apply {
                background = commentIconDrawable
                layoutParams = LinearLayout.LayoutParams(iconPx, iconPx)
            })
            addView(commentCountTv)
        }

        footerBar.addView(likeBtn)
        footerBar.addView(spacer)
        footerBar.addView(commentBtn)

        ensureFooterPlacedAboveComments(footerBar, itemView, rightPanel, commentContainer, dp)

        val state = CardHolderState(
            headerRow = headerRow,
            dxAvatarView = dxAvatarView,
            dxNickTv = dxNickTv,
            dxTimeTv = dxTimeTv,
            footerBar = footerBar,
            likeBtn = likeBtn,
            heartDrawable = heartDrawable,
            likeCountTv = likeCountTv,
            commentBtn = commentBtn,
            commentIconDrawable = commentIconDrawable,
            commentCountTv = commentCountTv
        )

        dxAvatarView.setOnClickListener {
            try { state.nativeAvatarRef?.get()?.performClick() } catch (_: Throwable) {}
        }
        dxNickTv.setOnClickListener {
            try { state.nativeNickRef?.get()?.performClick() } catch (_: Throwable) {}
        }

        val openDetailClick = View.OnClickListener { v ->
            MomentsTextFoldAndScrollEngine.openMomentsDetailPage(v.context, state)
        }
        itemView.isClickable = true
        itemView.setOnClickListener(openDetailClick)
        headerRow.setOnClickListener(openDetailClick)
        nameCol.setOnClickListener(openDetailClick)
        dxTimeTv.setOnClickListener(openDetailClick)
        footerBar.setOnClickListener(openDetailClick)
        spacer.setOnClickListener(openDetailClick)
        if (rightPanel != null && !rightPanel.hasOnClickListeners()) {
            rightPanel.setOnClickListener(openDetailClick)
        }
        likeBtn.setOnClickListener {
            MomentsCardEngine.triggerNativeMomentsAction(state, AutoAction.LIKE)
        }
        commentBtn.setOnClickListener {
            MomentsCardEngine.triggerNativeMomentsAction(state, AutoAction.COMMENT)
        }

        itemView.setTag(MomentsCardEngine.TAG_KEY_CARD_STATE, state)
        return state
    }

    internal fun compactRightPanelMargins(rightPanel: ViewGroup, itemView: ViewGroup) {
        if (rightPanel.paddingLeft != 0 || rightPanel.paddingTop != 0 || rightPanel.paddingRight != 0) {
            rightPanel.setPadding(0, 0, 0, rightPanel.paddingBottom)
        }
        val lp = rightPanel.layoutParams
        if (lp is ViewGroup.MarginLayoutParams) {
            var changed = false
            if (lp.width != ViewGroup.LayoutParams.MATCH_PARENT) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                changed = true
            }
            if (lp.marginStart != 0 || lp.leftMargin != 0 || lp.marginEnd != 0 || lp.rightMargin != 0 || lp.topMargin != 0) {
                lp.marginStart = 0
                lp.leftMargin = 0
                lp.marginEnd = 0
                lp.rightMargin = 0
                lp.topMargin = 0
                changed = true
            }
            if (changed) rightPanel.layoutParams = lp
        }
        (rightPanel.parent as? ViewGroup)?.let { p ->
            if (p !== itemView) {
                if (p.paddingLeft != 0 || p.paddingTop != 0 || p.paddingRight != 0 || p.paddingBottom != 0) {
                    p.setPadding(0, 0, 0, 0)
                }
                val plp = p.layoutParams
                if (plp is ViewGroup.MarginLayoutParams &&
                    (plp.marginStart != 0 || plp.leftMargin != 0 || plp.marginEnd != 0 || plp.topMargin != 0)
                ) {
                    plp.marginStart = 0
                    plp.leftMargin = 0
                    plp.marginEnd = 0
                    plp.rightMargin = 0
                    plp.topMargin = 0
                    p.layoutParams = plp
                }
            }
        }
    }

    internal fun clearNestedNativeBackgrounds(
        itemView: ViewGroup,
        state: CardHolderState,
        commentContainer: ViewGroup?
    ) {
        for (i in 0 until itemView.childCount) {
            val c = itemView.getChildAt(i) ?: continue
            if (c === state.headerRow || c === state.footerBar || isProtectedCommentFooterView(c)) continue
            if (c is ViewGroup && c !== commentContainer) {
                if (c.background != null && c.background !is MomentsCardDrawable) {
                    c.background = null
                }
            }
        }
    }

    internal fun hasVisibleChildText(vg: ViewGroup): Boolean {
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE) continue
            if (c is TextView && !c.text.isNullOrBlank()) return true
            if (c is ViewGroup && hasVisibleChildText(c)) return true
        }
        return false
    }

    internal fun resolveCardFillColor(isNight: Boolean, scheme: MaterialMonetScheme?): Int {
        val opacityPct = MomentsCardEngine.activeConfig?.getMomentsCardOpacityPct() ?: 88
        val alpha = ((opacityPct.coerceIn(0, 100) * 255) / 100).coerceIn(0, 255)
        val base = when {
            scheme != null -> scheme.cardSurface and 0x00FFFFFF
            isNight -> 0x1C1C1E
            else -> 0xFFFFFF
        }
        return (alpha shl 24) or base
    }

    private val momentsAvatarOutlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val w = view.width
            val h = view.height
            if (w <= 0 || h <= 0) return
            val pct = (MomentsCardEngine.activeConfig?.getGlobalAvatarRadiusPct() ?: 50).coerceIn(0, 50)
            val s = minOf(w, h)
            val l = (w - s) / 2
            val t = (h - s) / 2
            outline.setRoundRect(l, t, l + s, t + s, s * (pct / 100f))
        }
    }

    internal fun applyLiveAvatarClip(iv: ImageView) {
        val pct = (MomentsCardEngine.activeConfig?.getGlobalAvatarRadiusPct() ?: 50).coerceIn(0, 50)
        if (iv is ClippedAvatarImageView) {
            iv.setAvatarRadiusPct(pct)
            return
        }
        if (iv.scaleType != ImageView.ScaleType.CENTER_CROP) {
            iv.scaleType = ImageView.ScaleType.CENTER_CROP
        }
        if (iv.outlineProvider !== momentsAvatarOutlineProvider) {
            iv.outlineProvider = momentsAvatarOutlineProvider
        }
        if (!iv.clipToOutline) {
            iv.clipToOutline = true
        }
        val sig = (pct shl 20) xor (iv.width shl 10) xor iv.height xor (System.identityHashCode(iv.drawable) and 0x3FF)
        if (iv.getTag(TAG_KEY_AVATAR_CLIP_SIG) != sig) {
            iv.setTag(TAG_KEY_AVATAR_CLIP_SIG, sig)
            iv.invalidateOutline()
        }
    }

    internal fun clipCardAvatarsRecursive(
        node: View,
        skipDxAvatar: View,
        skipMediaContainer: View?,
        depth: Int
    ) {
        if (depth > 5 || node === skipDxAvatar || node === skipMediaContainer) return
        if (node is ImageView) {
            val cn = node.javaClass.name
            if (cn.contains("Avatar", ignoreCase = true) ||
                node.contentDescription?.toString()?.contains("头像") == true
            ) {
                applyLiveAvatarClip(node)
            }
            return
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val c = node.getChildAt(i) ?: continue
                clipCardAvatarsRecursive(c, skipDxAvatar, skipMediaContainer, depth + 1)
            }
        }
    }

    internal fun applyRoundedOutline(v: View, radiusPx: Float) {
        val key = radiusPx.toInt()
        if (v.getTag(TAG_KEY_PHOTO_OUTLINE) == key) return
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        v.clipToOutline = true
        v.setTag(TAG_KEY_PHOTO_OUTLINE, key)
    }

    internal fun tintWeOrStdIcon(iv: ImageView, color: Int) {
        try {
            if (iv.javaClass.name.endsWith("WeImageView")) {
                iv.javaClass.getMethod("setIconColor", Int::class.javaPrimitiveType).invoke(iv, color)
                return
            }
        } catch (_: Throwable) {
        }
        try {
            iv.setColorFilter(color)
        } catch (_: Throwable) {
        }
    }

    internal class ClippedAvatarImageView(
        context: Context,
        initialRadiusPct: Int
    ) : ImageView(context) {
        var currentRadiusPct: Int = initialRadiusPct.coerceIn(0, 50)
            private set
        private val clipPath = Path()
        private val clipRect = RectF()
        private var pathW = 0
        private var pathH = 0
        private var pathPct = -1

        init {
            scaleType = ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val w = view.width
                    val h = view.height
                    if (w <= 0 || h <= 0) return
                    val s = minOf(w, h)
                    val l = (w - s) / 2
                    val t = (h - s) / 2
                    outline.setRoundRect(l, t, l + s, t + s, s * (currentRadiusPct / 100f))
                }
            }
            clipToOutline = true
        }

        fun setAvatarRadiusPct(pct: Int) {
            val clamped = pct.coerceIn(0, 50)
            if (currentRadiusPct != clamped) {
                currentRadiusPct = clamped
                pathPct = -1
                if (!clipToOutline) clipToOutline = true
                invalidateOutline()
                invalidate()
            } else if (!clipToOutline) {
                clipToOutline = true
                invalidateOutline()
            }
        }

        override fun setImageDrawable(drawable: Drawable?) {
            if (scaleType != ScaleType.CENTER_CROP) scaleType = ScaleType.CENTER_CROP
            super.setImageDrawable(drawable)
            if (!clipToOutline) clipToOutline = true
            invalidateOutline()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildClipPath(w, h)
            invalidateOutline()
        }

        private fun rebuildClipPath(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            if (pathW == w && pathH == h && pathPct == currentRadiusPct) return
            pathW = w
            pathH = h
            pathPct = currentRadiusPct
            val s = minOf(w, h).toFloat()
            val l = (w - s) * 0.5f
            val t = (h - s) * 0.5f
            val r = s * (currentRadiusPct / 100f)
            clipPath.reset()
            clipRect.set(l, t, l + s, t + s)
            if (currentRadiusPct >= 50) {
                clipPath.addOval(clipRect, Path.Direction.CW)
            } else if (currentRadiusPct > 0) {
                clipPath.addRoundRect(clipRect, r, r, Path.Direction.CW)
            } else {
                clipPath.addRect(clipRect, Path.Direction.CW)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w > 0 && h > 0 && currentRadiusPct > 0) {
                rebuildClipPath(w, h)
                val save = canvas.save()
                canvas.clipPath(clipPath)
                super.onDraw(canvas)
                canvas.restoreToCount(save)
            } else {
                super.onDraw(canvas)
            }
        }
    }

    internal class SnsCommentFooterDrawable(
        val fillColor: Int,
        val borderColor: Int,
        val borderWidthPx: Float
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = borderColor
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            canvas.drawRect(b, fillPaint)
            if (borderWidthPx > 0.1f) {
                canvas.drawRect(
                    b.left.toFloat(),
                    b.top.toFloat(),
                    b.right.toFloat(),
                    b.top + borderWidthPx,
                    borderPaint
                )
            }
        }

        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fillPaint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    internal class SnsCommentInputPillDrawable(
        val fillColor: Int,
        val strokeColor: Int,
        private val radiusPx: Float,
        private val strokeWidthPx: Float
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokeWidthPx
        }
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val inset = strokeWidthPx * 0.5f
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            if (rect.width() <= 0f || rect.height() <= 0f) return
            val r = minOf(radiusPx, rect.height() * 0.5f)
            canvas.drawRoundRect(rect, r, r, fillPaint)
            if (strokeWidthPx > 0.1f) {
                canvas.drawRoundRect(rect, r, r, strokePaint)
            }
        }

        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fillPaint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal class MomentsCardDrawable(
        val fillColor: Int,
        val strokeColor: Int,
        val radiusPx: Float,
        private val insetHPx: Int,
        private val insetVPx: Int,
        private val strokeWidthPx: Float
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokeWidthPx
        }
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val b: Rect = bounds
            rect.set(
                (b.left + insetHPx).toFloat(),
                (b.top + insetVPx).toFloat(),
                (b.right - insetHPx).toFloat(),
                (b.bottom - insetVPx).toFloat()
            )
            if (rect.width() <= 0f || rect.height() <= 0f) return
            canvas.drawRoundRect(rect, radiusPx, radiusPx, fillPaint)
            canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint)
        }

        override fun setAlpha(alpha: Int) { fillPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { fillPaint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal class HeartIconDrawable(
        var strokeColor: Int,
        private val dp: Float
    ) : Drawable() {
        var liked: Boolean = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeWidth = 1.85f * dp
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val path = Path()
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h)
            val color = if (liked) 0xFFFF4D4F.toInt() else strokeColor
            val customBmp = try {
                DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_MOMENTS_LIKE, s.toInt().coerceAtLeast(24), color)
            } catch (_: Throwable) {
                null
            }
            if (customBmp != null && !customBmp.isRecycled) {
                val l = bounds.left + (w - s) * 0.5f
                val t = bounds.top + (h - s) * 0.5f
                rect.set(l, t, l + s, t + s)
                canvas.drawBitmap(customBmp, null, rect, bmpPaint)
                return
            }
            val glyph = if (liked) DotLineGlyph.HEART_FILL else DotLineGlyph.HEART
            DotLineIcons.draw(
                canvas, glyph, bounds.left + w * 0.5f, bounds.top + h * 0.5f, s,
                color, paint, fillPaint, path, rect, strokeScale = 1.0f
            )
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha; bmpPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf; bmpPaint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal class CommentIconDrawable(
        var strokeColor: Int,
        private val dp: Float
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.85f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val path = Path()
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            val w = bounds.width().toFloat()
            val h = bounds.height().toFloat()
            if (w <= 0f || h <= 0f) return
            val s = minOf(w, h)
            val customBmp = try {
                DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_MOMENTS_COMMENT, s.toInt().coerceAtLeast(24), strokeColor)
            } catch (_: Throwable) {
                null
            }
            if (customBmp != null && !customBmp.isRecycled) {
                val l = bounds.left + (w - s) * 0.5f
                val t = bounds.top + (h - s) * 0.5f
                rect.set(l, t, l + s, t + s)
                canvas.drawBitmap(customBmp, null, rect, bmpPaint)
                return
            }
            DotLineIcons.draw(
                canvas, DotLineGlyph.COMMENT, bounds.left + w * 0.5f, bounds.top + h * 0.5f, s,
                strokeColor, paint, fillPaint, path, rect, strokeScale = 1.0f
            )
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha; bmpPaint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf; bmpPaint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal class ExtraPhotosBadgeDrawable(
        val extra: Int,
        private val radiusPx: Float,
        private val dp: Float
    ) : Drawable() {
        private val scrim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x7A000000.toInt()
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 14f * dp
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val rect = RectF()

        override fun draw(canvas: Canvas) {
            rect.set(bounds)
            canvas.drawRoundRect(rect, radiusPx, radiusPx, scrim)
            val fm = textPaint.fontMetrics
            val y = rect.centerY() - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText("+$extra", rect.centerX(), y, textPaint)
        }

        override fun setAlpha(alpha: Int) { scrim.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { scrim.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal class MomentsNotifyBellView(context: Context) : View(context) {
        private val dp = resources.displayMetrics.density
        private var fgColor: Int = 0xFF14161A.toInt()
        private var isNight: Boolean = false
        private var unreadCount: Int = 0

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 1.85f * dp
            color = fgColor
        }
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = 0xFFEF4444.toInt()
        }
        private val badgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f * dp
            color = Color.WHITE
        }
        private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 9.5f * dp
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val bellPath = Path()
        private val rectF = RectF()

        init {
            isClickable = true
            isFocusable = true
        }

        fun updateStyle(color: Int, night: Boolean) {
            if (fgColor == color && isNight == night) return
            fgColor = color
            isNight = night
            strokePaint.color = color
            badgeRingPaint.color = if (night) 0xFF12151B.toInt() else Color.WHITE
            invalidate()
        }

        fun updateUnread(count: Int) {
            val c = count.coerceAtLeast(0)
            if (unreadCount != c) {
                unreadCount = c
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w * 0.5f
            val cy = h * 0.5f

            val bannerBellIconSize = (21f * dp).toInt().coerceAtLeast(32)
            val customBell = try {
                DxHostBaseSdk.resolveIcon(DxHostBaseSdk.ICON_BANNER_BELL, bannerBellIconSize, fgColor)
            } catch (_: Throwable) {
                null
            }
            if (customBell != null && !customBell.isRecycled) {
                val half = 10.5f * dp
                rectF.set(cx - half, cy - half, cx + half, cy + half)
                canvas.drawBitmap(customBell, null, rectF, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            } else {

                DotLineIcons.draw(
                    canvas, DotLineGlyph.BELL, cx, cy, 21f * dp, fgColor,
                    strokePaint, badgeBgPaint.let { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } },
                    bellPath, rectF, strokeScale = 1.0f
                )
            }

            if (unreadCount > 0) {
                val label = if (unreadCount > 99) "99+" else unreadCount.toString()
                val textW = badgeTextPaint.measureText(label)
                val pillH = 14.5f * dp
                val pillW = maxOf(pillH, textW + 7.5f * dp)
                val bx = (cx + 8.5f * dp).coerceAtMost(w - pillW * 0.5f - 1f * dp)
                val by = (cy - 7.5f * dp).coerceAtLeast(pillH * 0.5f + 1f * dp)
                rectF.set(bx - pillW * 0.5f, by - pillH * 0.5f, bx + pillW * 0.5f, by + pillH * 0.5f)
                val r = pillH * 0.5f
                canvas.drawRoundRect(rectF, r, r, badgeBgPaint)
                canvas.drawRoundRect(rectF, r, r, badgeRingPaint)
                val fm = badgeTextPaint.fontMetrics
                val ty = by - (fm.ascent + fm.descent) * 0.5f
                canvas.drawText(label, bx, ty, badgeTextPaint)
            }
        }
    }
}
