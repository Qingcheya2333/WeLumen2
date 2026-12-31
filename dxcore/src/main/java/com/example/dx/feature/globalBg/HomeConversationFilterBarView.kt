package com.example.dx.feature.globalBg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHostBaseSdk
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal object ConversationFilterClassifier {

    enum class ConversationCategory {
        GROUP,
        OFFICIAL,
        FRIEND
    }

    data class ConversationRowMeta(
        val username: String?,
        val title: String?,
        val unreadCount: Int = 0,
        val unreadMuteCount: Int = 0,
        val hasVisualUnreadBadge: Boolean = false,
        val hasGroupAvatarGrid: Boolean = false
    )

    data class FilterTabSpec(
        val id: String,
        val label: String,
        val iconKey: String
    )

    val TABS: List<FilterTabSpec> = listOf(
        FilterTabSpec(DxConfig.HOME_FILTER_ALL, "全部", "filter_all"),
        FilterTabSpec(DxConfig.HOME_FILTER_GROUP, "群聊", "filter_group"),
        FilterTabSpec(DxConfig.HOME_FILTER_FRIEND, "好友", "filter_friend"),
        FilterTabSpec(DxConfig.HOME_FILTER_OFFICIAL, "公众号", "filter_official"),
        FilterTabSpec(DxConfig.HOME_FILTER_UNREAD, "未读", "filter_unread")
    )

    private val OFFICIAL_EXACT_USERNAMES: Set<String> = setOf(
        "officialaccounts",
        "brandservice",
        "service_officialaccounts",
        "notifymessage",
        "brandsessionholder",
        "qmessage",
        "weixin"
    )

    private val OFFICIAL_EXACT_TITLES: Set<String> = setOf(
        "公众号",
        "服务号",
        "订阅号消息",
        "订阅号",
        "服务通知",
        "微信团队",
        "Official Accounts",
        "Service Accounts",
        "Subscription Accounts",
        "Service Notifications"
    )

    private val GROUP_COUNT_SUFFIX_REGEX = Regex(".*[（(]\\d{2,}[)）]$")

    fun normalizeTabId(raw: String?): String = when (raw?.trim()?.lowercase(Locale.US)) {
        DxConfig.HOME_FILTER_GROUP -> DxConfig.HOME_FILTER_GROUP
        DxConfig.HOME_FILTER_FRIEND -> DxConfig.HOME_FILTER_FRIEND
        DxConfig.HOME_FILTER_OFFICIAL -> DxConfig.HOME_FILTER_OFFICIAL
        DxConfig.HOME_FILTER_UNREAD -> DxConfig.HOME_FILTER_UNREAD
        else -> DxConfig.HOME_FILTER_ALL
    }

    fun tabIndexOf(tabId: String?): Int {
        val norm = normalizeTabId(tabId)
        return TABS.indexOfFirst { it.id == norm }.coerceAtLeast(0)
    }

    fun isUnread(meta: ConversationRowMeta): Boolean =
        meta.unreadCount > 0 || meta.unreadMuteCount > 0 || meta.hasVisualUnreadBadge

    fun classifyCategory(meta: ConversationRowMeta): ConversationCategory {
        val rawUser = meta.username?.trim().orEmpty()
        val u = rawUser.lowercase(Locale.US)
        val t = meta.title?.trim().orEmpty()

        if (u.endsWith("@chatroom") || u.endsWith("@im.chatroom")) {
            return ConversationCategory.GROUP
        }
        if (u.isEmpty() && (meta.hasGroupAvatarGrid || GROUP_COUNT_SUFFIX_REGEX.matches(t))) {
            return ConversationCategory.GROUP
        }

        if (u == "filehelper" || t == "文件传输助手" || t.equals("File Transfer", ignoreCase = true)) {
            return ConversationCategory.FRIEND
        }

        if (u.startsWith("gh_") || u.startsWith("appbrand") || u in OFFICIAL_EXACT_USERNAMES) {
            return ConversationCategory.OFFICIAL
        }
        if (t in OFFICIAL_EXACT_TITLES ||
            t.startsWith("订阅号") ||
            t.startsWith("公众号") ||
            t.startsWith("服务号")
        ) {
            return ConversationCategory.OFFICIAL
        }

        return ConversationCategory.FRIEND
    }

    fun matchesFilter(filterTab: String?, meta: ConversationRowMeta): Boolean {
        return when (normalizeTabId(filterTab)) {
            DxConfig.HOME_FILTER_ALL -> true
            DxConfig.HOME_FILTER_GROUP -> classifyCategory(meta) == ConversationCategory.GROUP
            DxConfig.HOME_FILTER_FRIEND -> classifyCategory(meta) == ConversationCategory.FRIEND
            DxConfig.HOME_FILTER_OFFICIAL -> classifyCategory(meta) == ConversationCategory.OFFICIAL
            DxConfig.HOME_FILTER_UNREAD -> isUnread(meta)
            else -> true
        }
    }
}

internal class HomeConversationFilterBarView(
    context: Context,
    private val onFilterSelected: (String) -> Unit
) : View(context) {

    companion object {
        const val BASE_HEIGHT_DP = 44f
        const val BOTTOM_GAP_DP = 6f

        fun computeBarHeightPx(dp: Float, uiScaleFactor: Float): Int {
            val sc = uiScaleFactor.coerceIn(0.80f, 1.25f)
            return (BASE_HEIGHT_DP * dp * sc).toInt().coerceIn((34f * dp).toInt(), (58f * dp).toInt())
        }

        fun computeTotalReserveHeightPx(dp: Float, uiScaleFactor: Float): Int {
            val sc = uiScaleFactor.coerceIn(0.80f, 1.25f)
            return computeBarHeightPx(dp, sc) + (BOTTOM_GAP_DP * dp * sc).toInt().coerceAtLeast((4f * dp).toInt())
        }
    }

    private val dp = resources.displayMetrics.density
    private val tabs = ConversationFilterClassifier.TABS

    private var scheme: MaterialMonetScheme? = null
    private var bannerOpacityPct: Int = 90
    private var strokeLevel: Int = 2
    private var marginXPct: Int = 6

    private var uiScale: Float = 1.0f
    private var lastAppliedFontScalePct: Int = 100
    private var lastAppliedTf: Typeface? = null
    private var tfInitialized: Boolean = false

    private var selectedIndex: Int = 0
    private var animatedPos: Float = 0f
    private var selectAnimator: ValueAnimator? = null

    private var unreadBadgeText: String? = null
    private var pressedIndex: Int = -1
    private var downX: Float = 0f
    private var downY: Float = 0f

    private val outerRect = RectF()
    private val slotRects = Array(tabs.size) { RectF() }
    private val activePillRect = RectF()
    private val tmpRect = RectF()
    private val sdkIconDstRect = RectF()

    private val outerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val outerStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 0.95f * dp)
    }
    private val inactivePillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val inactivePillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 0.85f * dp)
    }
    private val activePillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12.6f * dp
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val activeLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12.6f * dp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 9.0f * dp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val sdkIconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fallbackMediumTf: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    init {
        isClickable = true
        isFocusable = false
        syncTextSizes()
    }

    fun getSelectedTabId(): String = tabs[selectedIndex.coerceIn(0, tabs.lastIndex)].id

    fun setSelectedTabId(tabId: String, animate: Boolean = true) {
        val targetIdx = ConversationFilterClassifier.tabIndexOf(tabId)
        setSelectedIndex(targetIdx, animate)
    }

    private fun setSelectedIndex(index: Int, animate: Boolean) {
        val clamped = index.coerceIn(0, tabs.lastIndex)
        if (clamped == selectedIndex) {
            if (selectAnimator == null && abs(animatedPos - clamped) > 0.001f) {
                animatedPos = clamped.toFloat()
                invalidate()
            }
            return
        }
        selectedIndex = clamped
        if (!animate || width <= 0 || visibility != VISIBLE || !isAttachedToWindow) {
            selectAnimator?.cancel()
            selectAnimator = null
            animatedPos = clamped.toFloat()
            invalidate()
            return
        }
        val start = animatedPos
        if (abs(start - clamped) < 0.001f) {
            animatedPos = clamped.toFloat()
            invalidate()
            return
        }
        selectAnimator?.cancel()
        selectAnimator = ValueAnimator.ofFloat(start, clamped.toFloat()).apply {
            duration = 210L
            interpolator = DecelerateInterpolator(2.1f)
            addUpdateListener { anim ->
                animatedPos = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (selectAnimator === animation) selectAnimator = null
                }
            })
            start()
        }
    }

    fun setUnreadCount(count: Int) {
        val formatted = when {
            count <= 0 -> null
            count > 99 -> "99+"
            else -> count.toString()
        }
        setUnreadBadgeText(formatted)
    }

    fun setUnreadBadgeText(raw: String?) {
        val norm = raw?.trim()?.takeIf { it.isNotEmpty() && it != "0" }
        if (unreadBadgeText != norm) {
            unreadBadgeText = norm
            if (width > 0 && height > 0) {
                recomputeLayoutRects(width, height)
            }
            invalidate()
        }
    }

    fun updateStyle(monet: MaterialMonetScheme, cfg: DxConfig?) {
        val wantOpacity = (cfg?.getBannerCapsuleOpacityPct() ?: 90).coerceIn(0, 100)
        val wantStroke = (cfg?.getBannerCapsuleStrokeLevel() ?: 2).coerceIn(0, 3)
        val wantMarginX = (cfg?.getChatCardMarginXPct() ?: 6).coerceIn(2, 16)
        val wantUiScale = (cfg?.uiScaleFactor() ?: 1.0f).coerceIn(0.80f, 1.25f)
        val wantTabId = cfg?.getHomeFilterActiveTab()

        var dirty = false
        var layoutDirty = false
        if (scheme != monet || bannerOpacityPct != wantOpacity || strokeLevel != wantStroke) {
            scheme = monet
            bannerOpacityPct = wantOpacity
            strokeLevel = wantStroke
            syncThemePaints(monet)
            dirty = true
        }
        if (marginXPct != wantMarginX || abs(uiScale - wantUiScale) > 0.004f) {
            marginXPct = wantMarginX
            uiScale = wantUiScale
            layoutDirty = true
            dirty = true
        }
        if (wantTabId != null && ConversationFilterClassifier.normalizeTabId(wantTabId) != getSelectedTabId()) {
            setSelectedTabId(wantTabId, animate = isAttachedToWindow && visibility == VISIBLE)
        }
        if (layoutDirty && width > 0 && height > 0) {
            recomputeLayoutRects(width, height)
        }
        if (dirty) invalidate()
    }

    private fun syncThemePaints(monet: MaterialMonetScheme) {
        val fillAlpha = ((bannerOpacityPct.coerceIn(0, 100) * 255) / 100).coerceIn(0, 255)
        outerFillPaint.color = (fillAlpha shl 24) or (monet.cardSurface and 0x00FFFFFF)
        val (strokeDp, strokeAlpha) = when (strokeLevel) {
            0 -> 0f to 0
            1 -> 0.55f to (if (monet.isDark) 0x48 else 0x62)
            3 -> 1.35f to (if (monet.isDark) 0xCC else 0xE6)
            else -> 0.95f to (if (monet.isDark) 0x90 else 0xC4)
        }
        outerStrokePaint.strokeWidth = if (strokeDp > 0f) max(1f, strokeDp * dp) else 0f
        outerStrokePaint.color = (strokeAlpha shl 24) or (monet.outlineVariant and 0x00FFFFFF)

        val innerFillAlpha = if (monet.isDark) 0x38 else 0x66
        inactivePillFillPaint.color = (innerFillAlpha shl 24) or (monet.cardSurface and 0x00FFFFFF)
        val innerStrokeAlpha = if (monet.isDark) 0x7A else 0xA8
        inactivePillStrokePaint.strokeWidth = max(1f, 0.85f * dp)
        inactivePillStrokePaint.color = (innerStrokeAlpha shl 24) or (monet.outlineVariant and 0x00FFFFFF)

        activePillFillPaint.color = monet.primary
    }

    private fun syncTextSizes() {
        val fontPct = DxFontManager.currentFontScalePct()
        lastAppliedFontScalePct = fontPct
        val textScale = (fontPct / 100f).coerceIn(0.80f, 1.30f)
        val sz = 12.6f * dp * textScale
        labelPaint.textSize = sz
        activeLabelPaint.textSize = sz
        badgeTextPaint.textSize = 9.0f * dp * textScale
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        recomputeLayoutRects(w, h)
    }

    private fun recomputeLayoutRects(w: Int, h: Int) {
        val sideMargin = (w * (marginXPct / 100f)).coerceIn(10f * dp, w * 0.14f)
        val barH = (h.toFloat() - 2f * dp).coerceAtLeast(30f * dp)
        val top = (h - barH) * 0.5f
        outerRect.set(sideMargin, top, (w - sideMargin).coerceAtLeast(sideMargin + 80f * dp), top + barH)

        val padX = (5.5f * dp * uiScale).coerceIn(4f * dp, 9f * dp)
        val padY = (5.0f * dp * uiScale).coerceIn(3.5f * dp, 8f * dp)
        val gap = (5.0f * dp * uiScale).coerceIn(3f * dp, 8f * dp)
        val innerLeft = outerRect.left + padX
        val innerRight = outerRect.right - padX
        val innerTop = outerRect.top + padY
        val innerBottom = (outerRect.bottom - padY).coerceAtLeast(innerTop + 18f * dp)
        val availW = (innerRight - innerLeft - gap * (tabs.size - 1)).coerceAtLeast(tabs.size * 24f * dp)

        val weights = FloatArray(tabs.size)
        var totalWeight = 0f
        val basePadW = 24f * dp
        for (i in tabs.indices) {
            val tw = activeLabelPaint.measureText(tabs[i].label)
            val badgeExtra = if (i == tabs.lastIndex && !unreadBadgeText.isNullOrEmpty()) {
                badgeTextPaint.measureText(unreadBadgeText) + 12f * dp
            } else {
                0f
            }
            val wItem = max(tw + basePadW + badgeExtra, 46f * dp)
            weights[i] = wItem
            totalWeight += wItem
        }
        var curX = innerLeft
        for (i in tabs.indices) {
            val slotW = availW * (weights[i] / totalWeight.coerceAtLeast(1f))
            slotRects[i].set(curX, innerTop, curX + slotW, innerBottom)
            curX += slotW + gap
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (outerRect.isEmpty) return

        val curFontPct = DxFontManager.currentFontScalePct()
        if (curFontPct != lastAppliedFontScalePct) {
            syncTextSizes()
            if (width > 0 && height > 0) recomputeLayoutRects(width, height)
        }

        val customTf = DxFontManager.currentTypeface()
        if (!tfInitialized || customTf !== lastAppliedTf) {
            tfInitialized = true
            lastAppliedTf = customTf
            labelPaint.typeface = customTf ?: fallbackMediumTf
            activeLabelPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD
            badgeTextPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD
        }

        val s = scheme
        val onSurface = s?.onSurface ?: 0xFF111318.toInt()
        val onPrimary = s?.onPrimary ?: Color.WHITE
        val badgeBgDefault = s?.badgeBg ?: 0xFFE53935.toInt()
        val badgeTextDefault = s?.badgeText ?: Color.WHITE

        val outerR = outerRect.height() * 0.5f
        canvas.drawRoundRect(outerRect, outerR, outerR, outerFillPaint)
        if (outerStrokePaint.strokeWidth > 0.1f && Color.alpha(outerStrokePaint.color) > 0) {
            canvas.drawRoundRect(outerRect, outerR, outerR, outerStrokePaint)
        }

        val pillR = slotRects[0].height() * 0.5f
        for (i in tabs.indices) {
            val r = slotRects[i]
            val t = (1f - abs(animatedPos - i)).coerceIn(0f, 1f)
            if (t < 0.92f) {
                val invAlpha = (1f - t).coerceIn(0f, 1f)
                val prevFillA = inactivePillFillPaint.alpha
                val prevStrokeA = inactivePillStrokePaint.alpha
                inactivePillFillPaint.alpha = (prevFillA * invAlpha).toInt()
                inactivePillStrokePaint.alpha = (prevStrokeA * invAlpha).toInt()
                canvas.drawRoundRect(r, pillR, pillR, inactivePillFillPaint)
                canvas.drawRoundRect(r, pillR, pillR, inactivePillStrokePaint)
                inactivePillFillPaint.alpha = prevFillA
                inactivePillStrokePaint.alpha = prevStrokeA
            }
        }

        val clampedPos = animatedPos.coerceIn(0f, tabs.lastIndex.toFloat())
        val lo = clampedPos.toInt().coerceIn(0, tabs.lastIndex)
        val hi = (lo + 1).coerceAtMost(tabs.lastIndex)
        val frac = (clampedPos - lo).coerceIn(0f, 1f)
        val leftX = slotRects[lo].left + (slotRects[hi].left - slotRects[lo].left) * frac
        val rightX = slotRects[lo].right + (slotRects[hi].right - slotRects[lo].right) * frac
        activePillRect.set(leftX, slotRects[0].top, rightX, slotRects[0].bottom)
        canvas.drawRoundRect(activePillRect, pillR, pillR, activePillFillPaint)

        val iconSizePx = (13.5f * dp * uiScale).coerceIn(11f * dp, 18f * dp)
        val iconGapPx = 3.5f * dp * uiScale
        for (i in tabs.indices) {
            val tab = tabs[i]
            val r = slotRects[i]
            val t = (1f - abs(animatedPos - i)).coerceIn(0f, 1f)
            val ink = blendArgb(onSurface, onPrimary, t)
            val p = if (t >= 0.5f) activeLabelPaint else labelPaint
            p.color = ink

            val badgeTxt = if (i == tabs.lastIndex) unreadBadgeText else null
            val hasBadge = !badgeTxt.isNullOrEmpty()
            val textW = p.measureText(tab.label)
            val badgeH = (14.5f * dp * uiScale).coerceAtMost(r.height() * 0.64f)
            val badgeW = if (hasBadge) {
                max(badgeH, badgeTextPaint.measureText(badgeTxt) + 7.5f * dp)
            } else {
                0f
            }
            val badgeGap = if (hasBadge) 3.5f * dp else 0f

            val resolvedIcon: Any? = try {
                DxHostBaseSdk.resolveIcon(tab.iconKey, iconSizePx.toInt().coerceIn(16, 128), ink)
            } catch (_: Throwable) {
                null
            }
            val hasIcon = (resolvedIcon is Bitmap && !resolvedIcon.isRecycled) || resolvedIcon is Drawable
            val iconLeadW = if (hasIcon) iconSizePx + iconGapPx else 0f

            val totalContentW = iconLeadW + textW + badgeGap + badgeW
            val startX = r.centerX() - totalContentW * 0.5f
            val cy = r.centerY()

            canvas.save()
            if (pressedIndex == i) {
                canvas.scale(0.95f, 0.95f, r.centerX(), cy)
            }

            if (hasIcon) {
                val icCx = startX + iconSizePx * 0.5f
                drawResolvedIcon(canvas, resolvedIcon, icCx, cy, iconSizePx)
            }

            val labelCenterX = startX + iconLeadW + textW * 0.5f
            val baseline = DxFontManager.visualCenterBaseline(p, cy, tab.label)
            canvas.drawText(tab.label, labelCenterX, baseline, p)

            if (hasBadge && badgeTxt != null) {
                val bLeft = startX + iconLeadW + textW + badgeGap
                val bTop = cy - badgeH * 0.5f
                tmpRect.set(bLeft, bTop, bLeft + badgeW, bTop + badgeH)
                val bR = badgeH * 0.5f
                if (t >= 0.5f) {
                    badgeBgPaint.color = (0x36 shl 24) or (onPrimary and 0x00FFFFFF)
                    badgeTextPaint.color = onPrimary
                } else {
                    badgeBgPaint.color = badgeBgDefault
                    badgeTextPaint.color = badgeTextDefault
                }
                canvas.drawRoundRect(tmpRect, bR, bR, badgeBgPaint)
                val bBase = DxFontManager.visualCenterBaseline(badgeTextPaint, cy, badgeTxt)
                canvas.drawText(badgeTxt, tmpRect.centerX(), bBase, badgeTextPaint)
            }

            canvas.restore()
        }
    }

    private fun drawResolvedIcon(canvas: Canvas, resolved: Any?, cx: Float, cy: Float, sizePx: Float) {
        when (resolved) {
            is Bitmap -> {
                if (resolved.isRecycled) return
                val half = sizePx * 0.5f
                sdkIconDstRect.set(cx - half, cy - half, cx + half, cy + half)
                canvas.drawBitmap(resolved, null, sdkIconDstRect, sdkIconPaint)
            }
            is Drawable -> {
                val half = (sizePx * 0.5f).toInt().coerceAtLeast(1)
                resolved.setBounds(
                    (cx - half).toInt(),
                    (cy - half).toInt(),
                    (cx + half).toInt(),
                    (cy + half).toInt()
                )
                resolved.draw(canvas)
            }
        }
    }

    private fun hitTestTab(x: Float, y: Float): Int {
        if (!outerRect.contains(x, y)) return -1
        for (i in slotRects.indices) {
            val r = slotRects[i]
            if (x >= r.left - 3f * dp && x <= r.right + 3f * dp) {
                return i
            }
        }
        return -1
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || visibility != VISIBLE || alpha <= 0.05f) return false
        val cb = clipBounds
        if (cb != null && event.y < cb.top) return false
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                val hit = hitTestTab(x, y)
                if (hit >= 0) {
                    pressedIndex = hit
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedIndex >= 0 && hypot((x - downX).toDouble(), (y - downY).toDouble()) > 18f * dp) {
                    pressedIndex = -1
                    invalidate()
                }
                return pressedIndex >= 0
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val fireIdx = if (pressedIndex >= 0 && hitTestTab(x, y) == pressedIndex) pressedIndex else -1
                pressedIndex = -1
                invalidate()
                if (fireIdx >= 0) {
                    try {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    } catch (_: Throwable) {
                    }
                    setSelectedIndex(fireIdx, animate = true)
                    onFilterSelected(tabs[fireIdx].id)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (pressedIndex >= 0) {
                    pressedIndex = -1
                    invalidate()
                }
                return false
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        selectAnimator?.cancel()
        selectAnimator = null
        super.onDetachedFromWindow()
    }

    private fun blendArgb(from: Int, to: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t).toInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * t).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * t).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).toInt()
        return Color.argb(a, r, g, b)
    }
}
