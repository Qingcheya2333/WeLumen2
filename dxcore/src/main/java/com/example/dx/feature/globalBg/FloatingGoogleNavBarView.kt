package com.example.dx.feature.globalBg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

internal class FloatingGoogleNavBarView(
    context: Context,
    private val onTabClick: (Int) -> Unit,
    private val onPlusClick: () -> Unit,
    private val onScrubProgress: (Float) -> Unit = {},
    private val onScrubEnd: (Int) -> Unit = {}
) : View(context) {

    companion object {
        const val MAX_ORB_ASPECT_RATIO = 1.48f

        internal fun tabCountWidthScale(visibleTabCount: Int): Float = when (visibleTabCount) {
            1 -> 0.42f
            2 -> 0.68f
            3 -> 0.86f
            else -> 1.0f
        }

        internal fun computeBaseOrbWidth(slotW: Float, orbH: Float, dp: Float): Float {
            val maxOrbW = min(slotW - 2f * dp, orbH * MAX_ORB_ASPECT_RATIO)
            return min(maxOrbW, max(slotW * 0.88f, orbH * 1.15f)).coerceAtLeast(orbH.coerceAtMost(slotW))
        }
    }

    private val dp = resources.displayMetrics.density
    private val labels = arrayOf("微信", "通讯录", "发现", "我")

    private val hiddenTabs = BooleanArray(4)
    private var visibleTabIndices: IntArray = intArrayOf(0, 1, 2, 3)
    private var discoverDirectMoments = false

    private var selectedIndex = 0
    private var animatedPos = 0f
    private var tabAnimator: ValueAnimator? = null

    private var darkCardTheme = false
    private var isNight = false
    private var monetScheme: MaterialMonetScheme? = null

    private val unreadCounts = arrayOfNulls<String>(4)
    private val redDots = BooleanArray(4)

    private val dockRect = RectF()
    private val plusRect = RectF()
    private val orbRect = RectF()
    private val tmpRect = RectF()
    private val sdkIconDstRect = RectF()
    private val tmpPath = Path()
    private val shadowClipPath = Path()

    private var pressedTab = -1
    private var pressedPlus = false
    private var scrubbingDock = false
    private var scrubPos = 0f
    private var showPlusButton = true
    private var plusPressScale = 1f
    private var plusPressAnim: ValueAnimator? = null
    private var lastAppliedTf: Typeface? = null
    private var tfInitialized = false
    private var liveScrollDriven = false
    private var leftHanded = false
    private var extraBottomInsetPx = 0
    private var cachedPositiveNavInsetPx = 0
    private var onNavInsetChangeListener: ((Int) -> Unit)? = null
    private var diyOffsetYDp = 0
    private var diyHeightDp = 60

    private var dockDiyScale = 1.0f

    private var uiScale = 1.0f

    private var diyScale = 1.0f
    private var lastAppliedFontScalePct = 100
    private var diyWidthPct = 92
    private var downX = 0f
    private var downY = 0f
    private val screenLocBuf = IntArray(2)

    private val autoFadeHandler = Handler(Looper.getMainLooper())
    private var autoFadeEnabled = false
    private var autoFadeDelayMs = 4000L
    private var autoFadeTargetAlpha = 0.22f
    private var autoFadeConfigured = false
    private var isIdleFaded = false
    private var wakeConsumedTouch = false
    private var fadeAnimator: ValueAnimator? = null
    private val fadeEaseOut = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    private val wakeInterpolator = DecelerateInterpolator(1.8f)
    private val autoFadeRunnable = Runnable { startIdleFadeOut() }

    private fun animatePlusPressScale(target: Float) {
        plusPressAnim?.cancel()
        val start = plusPressScale
        if (abs(target - start) < 0.003f) {
            plusPressScale = target
            invalidate()
            return
        }
        plusPressAnim = ValueAnimator.ofFloat(start, target).apply {
            duration = if (target < start) 90L else 180L
            interpolator = if (target < start) {
                android.view.animation.DecelerateInterpolator(1.8f)
            } else {
                android.view.animation.PathInterpolator(0.22f, 1.35f, 0.36f, 1f)
            }
            addUpdateListener { a ->
                plusPressScale = a.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dockFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dockRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * dp
    }
    private val plusFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val plusRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * dp
    }
    private val orbGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val orbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val orbRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * dp
    }

    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sdkIconBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 9.5f * dp
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFEA4335.toInt()
    }
    private val badgeRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * dp
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textSize = 9.5f * dp
    }

    init {
        isClickable = false
        isFocusable = false
        syncThemePaints()
    }

    fun updateTheme(night: Boolean, darkCard: Boolean, scheme: MaterialMonetScheme? = null) {
        if (isNight == night && darkCardTheme == darkCard && monetScheme == scheme) return
        isNight = night
        darkCardTheme = darkCard
        monetScheme = scheme
        syncThemePaints()
        rebuildShaders()
        invalidate()
    }

    fun setLiveScrollPosition(exactPos: Float, targetTab: Int) {
        val clampedPos = exactPos.coerceIn(0f, 3f)
        val clampedTab = targetTab.coerceIn(0, 3)
        liveScrollDriven = true
        if (tabAnimator != null) {
            tabAnimator?.cancel()
            tabAnimator = null
        }
        val posChanged = abs(animatedPos - clampedPos) > 0.0005f
        val tabChanged = selectedIndex != clampedTab
        if (posChanged || tabChanged) {
            animatedPos = clampedPos
            selectedIndex = clampedTab
            invalidate()
        }
    }

    fun setSelectedTab(index: Int, animate: Boolean = true) {
        val clamped = index.coerceIn(0, 3)
        if (liveScrollDriven) {
            if (selectedIndex != clamped) {
                selectedIndex = clamped
                invalidate()
            }
            return
        }
        if (clamped == selectedIndex) {
            if (tabAnimator == null && abs(animatedPos - clamped) > 0.001f) {
                animatedPos = clamped.toFloat()
                invalidate()
            }
            return
        }
        selectedIndex = clamped
        if (!animate || width <= 0 || visibility != VISIBLE || !isAttachedToWindow) {
            tabAnimator?.cancel()
            tabAnimator = null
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
        tabAnimator?.cancel()
        tabAnimator = ValueAnimator.ofFloat(start, clamped.toFloat()).apply {
            duration = 220L
            interpolator = DecelerateInterpolator(2.0f)
            addUpdateListener { anim ->
                animatedPos = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (tabAnimator === animation) {
                        tabAnimator = null
                    }
                }
            })
            start()
        }
    }

    fun updateBadge(index: Int, countText: String?, hasRedDot: Boolean) {
        if (index !in 0..3) return
        val normCount = countText?.trim()?.takeIf { it.isNotEmpty() }
        if (unreadCounts[index] != normCount || redDots[index] != hasRedDot) {
            unreadCounts[index] = normCount
            redDots[index] = hasRedDot
            invalidate()
        }
    }

    private fun syncThemePaints() {
        val s = if (darkCardTheme) monetScheme else null
        when {
            s != null -> {

                shadowPaint.color = if (s.isDark) 0x52000000 else 0x160F172A
                dockFillPaint.color = (0xEC shl 24) or (s.navDockSurface and 0x00FFFFFF)
                val rimCol = ((if (s.isDark) 0x88 else 0xA8) shl 24) or (s.outlineVariant and 0x00FFFFFF)
                dockRimPaint.color = rimCol
                plusRimPaint.color = rimCol
                badgeBgPaint.color = s.badgeBg
                badgeTextPaint.color = s.badgeText
                badgeRingPaint.color = s.navDockSurface
                orbFillPaint.shader = null
                orbFillPaint.color = s.primary
                orbRimPaint.color = Color.TRANSPARENT
            }
            darkCardTheme -> {
                shadowPaint.color = 0x48000000
                dockFillPaint.color = 0xFF1E1E1E.toInt()
                dockRimPaint.color = Color.TRANSPARENT
                plusRimPaint.color = Color.TRANSPARENT
                badgeBgPaint.color = 0xFFEA4335.toInt()
                badgeTextPaint.color = Color.WHITE
                badgeRingPaint.color = 0xFF1E1E1E.toInt()
                orbFillPaint.shader = null
                orbFillPaint.color = 0xFF4F8AFE.toInt()
                orbRimPaint.color = Color.TRANSPARENT
            }
            isNight -> {
                shadowPaint.color = 0x44000000
                dockFillPaint.color = 0xD81E1E1E.toInt()
                dockRimPaint.color = 0x26FFFFFF
                plusRimPaint.color = 0x26FFFFFF
                badgeBgPaint.color = 0xFFEA4335.toInt()
                badgeTextPaint.color = Color.WHITE
                badgeRingPaint.color = 0xFF1E1E1E.toInt()
                orbFillPaint.shader = null
                orbFillPaint.color = 0xFF4F8AFE.toInt()
                orbRimPaint.color = Color.TRANSPARENT
            }
            else -> {
                shadowPaint.color = 0x1C0F172A
                dockFillPaint.color = 0xCCF4F7FC.toInt()
                dockRimPaint.color = 0xD8FFFFFF.toInt()
                plusRimPaint.color = 0xD8FFFFFF.toInt()
                badgeBgPaint.color = 0xFFEA4335.toInt()
                badgeTextPaint.color = Color.WHITE
                badgeRingPaint.color = 0xFFF4F7FC.toInt()
                orbFillPaint.shader = null
                orbFillPaint.color = 0xFF4F8AFE.toInt()
                orbRimPaint.color = Color.TRANSPARENT
            }
        }
    }

    fun isScrubbing(): Boolean = scrubbingDock

    fun isPointInDockExclusionZone(rawX: Float, rawY: Float): Boolean {
        if (visibility != VISIBLE || width <= 0 || height <= 0) return false
        if (alpha < 0.05f && !isIdleFaded) return false
        getLocationOnScreen(screenLocBuf)
        val localTop = if (!dockRect.isEmpty) dockRect.top else 0f
        val exclusionTopScreenY = screenLocBuf[1] + localTop - 24f * dp
        return rawY >= exclusionTopScreenY
    }

    fun setOnNavInsetChangeListener(listener: ((Int) -> Unit)?) {
        onNavInsetChangeListener = listener
    }

    fun getCachedPositiveNavInsetPx(): Int = cachedPositiveNavInsetPx

    private fun extractLiveNavBottomInset(insets: WindowInsets?): Int {
        if (insets == null) return 0
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val nav = try { insets.getInsets(WindowInsets.Type.navigationBars()).bottom } catch (_: Throwable) { 0 }
            if (nav > 0) nav else {
                try { insets.getInsets(WindowInsets.Type.systemBars()).bottom } catch (_: Throwable) { 0 }
            }
        } else {
            @Suppress("DEPRECATION")
            insets.systemWindowInsetBottom.coerceAtLeast(0)
        }
    }

    private fun refreshCachedNavInsetFrom(insets: WindowInsets?) {
        val live = extractLiveNavBottomInset(insets)
        if (live > 0 && live != cachedPositiveNavInsetPx) {
            cachedPositiveNavInsetPx = live
            onNavInsetChangeListener?.invoke(live)
        } else if (live <= 0 && cachedPositiveNavInsetPx > 0) {

            onNavInsetChangeListener?.invoke(cachedPositiveNavInsetPx)
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        refreshCachedNavInsetFrom(insets)
        return super.onApplyWindowInsets(insets)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refreshCachedNavInsetFrom(rootWindowInsets)
        if (autoFadeEnabled) {
            notifyUserActivity()
        }
    }

    override fun onDetachedFromWindow() {
        autoFadeHandler.removeCallbacks(autoFadeRunnable)
        fadeAnimator?.cancel()
        fadeAnimator = null
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus) {
            refreshCachedNavInsetFrom(rootWindowInsets)
            if (autoFadeEnabled) {
                notifyUserActivity()
            }
        }
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this) {
            if (visibility == VISIBLE) {
                refreshCachedNavInsetFrom(rootWindowInsets)
                if (autoFadeEnabled) {
                    notifyUserActivity()
                }
            } else {
                autoFadeHandler.removeCallbacks(autoFadeRunnable)
            }
        }
    }

    fun applyAutoFadeConfig(config: DxConfig) {
        val enabled = config.isDockAutoFadeEnabled()
        val delayMs = config.getDockAutoFadeDelaySec().coerceIn(1, 30) * 1000L
        val targetAlpha = (config.getDockAutoFadeAlphaPct().coerceIn(0, 80) / 100f).coerceIn(0f, 0.80f)
        if (autoFadeConfigured &&
            autoFadeEnabled == enabled &&
            autoFadeDelayMs == delayMs &&
            abs(autoFadeTargetAlpha - targetAlpha) < 0.004f
        ) {
            return
        }
        autoFadeConfigured = true
        autoFadeEnabled = enabled
        autoFadeDelayMs = delayMs
        autoFadeTargetAlpha = targetAlpha
        if (!enabled) {
            autoFadeHandler.removeCallbacks(autoFadeRunnable)
            isIdleFaded = false
            animateDockAlpha(1.0f, durationMs = 180L, isWake = true)
        } else {
            notifyUserActivity()
        }
    }

    fun notifyUserActivity() {
        autoFadeHandler.removeCallbacks(autoFadeRunnable)
        if (isIdleFaded || alpha < 0.99f || fadeAnimator?.isRunning == true) {
            isIdleFaded = false
            animateDockAlpha(1.0f, durationMs = 180L, isWake = true)
        }
        if (autoFadeEnabled && isAttachedToWindow && visibility == VISIBLE) {
            autoFadeHandler.postDelayed(autoFadeRunnable, autoFadeDelayMs)
        }
    }

    private fun startIdleFadeOut() {
        if (!autoFadeEnabled || !isAttachedToWindow || visibility != VISIBLE) return
        if (scrubbingDock || pressedTab >= 0 || pressedPlus) {
            autoFadeHandler.removeCallbacks(autoFadeRunnable)
            autoFadeHandler.postDelayed(autoFadeRunnable, autoFadeDelayMs)
            return
        }
        isIdleFaded = true
        animateDockAlpha(autoFadeTargetAlpha, durationMs = 420L, isWake = false)
    }

    private fun animateDockAlpha(target: Float, durationMs: Long, isWake: Boolean) {
        fadeAnimator?.cancel()
        val start = alpha
        if (abs(start - target) < 0.005f) {
            alpha = target
            return
        }
        fadeAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = durationMs
            interpolator = if (isWake) wakeInterpolator else fadeEaseOut
            addUpdateListener { anim ->
                alpha = anim.animatedValue as Float
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (fadeAnimator === animation) {
                        fadeAnimator = null
                    }
                }
            })
            start()
        }
    }

    fun setShowPlusButton(show: Boolean) {
        if (showPlusButton == show) return
        showPlusButton = show
        if (width > 0 && height > 0) {
            updateLayoutRects(width, height)
            rebuildShaders()
        }
        invalidate()
    }

    fun setLeftHanded(left: Boolean) {
        if (leftHanded == left) return
        leftHanded = left
        if (width > 0 && height > 0) {
            updateLayoutRects(width, height)
            rebuildShaders()
        }
        invalidate()
    }

    fun setExtraBottomInsetPx(insetPx: Int) {
        val clamped = insetPx.coerceAtLeast(0)
        if (extraBottomInsetPx == clamped) return
        extraBottomInsetPx = clamped
        if (width > 0 && height > 0) {
            updateLayoutRects(width, height)
            rebuildShaders()
        }
        invalidate()
    }

    fun setHiddenTabs(hideContacts: Boolean, hideDiscover: Boolean, hideMe: Boolean) {
        if (hiddenTabs[1] == hideContacts &&
            hiddenTabs[2] == hideDiscover &&
            hiddenTabs[3] == hideMe
        ) {
            return
        }
        hiddenTabs[0] = false
        hiddenTabs[1] = hideContacts
        hiddenTabs[2] = hideDiscover
        hiddenTabs[3] = hideMe

        val visible = ArrayList<Int>(4)
        visible.add(0)
        if (!hideContacts) visible.add(1)
        if (!hideDiscover) visible.add(2)
        if (!hideMe) visible.add(3)
        visibleTabIndices = visible.toIntArray()

        if (selectedIndex in 0..3 && hiddenTabs[selectedIndex]) {
            selectedIndex = 0
            animatedPos = 0f
            tabAnimator?.cancel()
            tabAnimator = null
        }
        if (width > 0 && height > 0) {
            updateLayoutRects(width, height)
            rebuildShaders()
        }
        invalidate()
    }

    fun setDiscoverDirectMoments(enabled: Boolean) {
        if (discoverDirectMoments == enabled) return
        discoverDirectMoments = enabled
        labels[2] = if (enabled) "朋友圈" else "发现"
        invalidate()
    }

    private fun tabPosToVisualSlotPos(tabPos: Float): Float {
        val vis = visibleTabIndices
        val n = vis.size
        if (n <= 1) return 0f
        if (tabPos <= vis[0]) return 0f
        if (tabPos >= vis[n - 1]) return (n - 1).toFloat()
        for (k in 0 until n - 1) {
            val a = vis[k].toFloat()
            val b = vis[k + 1].toFloat()
            if (tabPos in a..b) {
                val span = (b - a).coerceAtLeast(1f)
                return k + (tabPos - a) / span
            }
        }
        return 0f
    }

    private fun visualSlotPosToTabPos(visPos: Float): Float {
        val vis = visibleTabIndices
        val n = vis.size
        if (n <= 1) return vis[0].toFloat()
        val clamped = visPos.coerceIn(0f, (n - 1).toFloat())
        val lo = clamped.toInt().coerceIn(0, n - 2)
        val frac = (clamped - lo).coerceIn(0f, 1f)
        return vis[lo] + (vis[lo + 1] - vis[lo]) * frac
    }

    private fun nearestVisibleTab(tabPos: Float): Int {
        val vis = visibleTabIndices
        var best = vis[0]
        var bestDist = abs(tabPos - best)
        for (i in 1 until vis.size) {
            val cand = vis[i]
            val d = abs(tabPos - cand)
            if (d < bestDist) {
                bestDist = d
                best = cand
            }
        }
        return best
    }

    private fun syncLabelAndBadgeTextSizes() {
        val fontPct = DxFontManager.currentFontScalePct()
        lastAppliedFontScalePct = fontPct
        val textScale = (dockDiyScale * (fontPct / 100f)).coerceIn(0.55f, 1.55f)
        labelPaint.textSize = 9.5f * dp * textScale
        badgeTextPaint.textSize = 9.5f * dp * textScale
    }

    fun setDiyLayout(
        offsetYDp: Int,
        heightDp: Int,
        scalePct: Int,
        widthPct: Int,
        uiScalePct: Int = 100
    ) {
        val o = offsetYDp.coerceIn(-24, 64)
        val hDp = heightDp.coerceIn(38, 88)
        val dSc = scalePct.coerceIn(60, 155) / 100f
        val uSc = uiScalePct.coerceIn(80, 125) / 100f
        val geoSc = (dSc * uSc).coerceIn(0.55f, 1.60f)
        val wPct = widthPct.coerceIn(55, 100)
        if (diyOffsetYDp == o &&
            diyHeightDp == hDp &&
            abs(dockDiyScale - dSc) < 0.004f &&
            abs(uiScale - uSc) < 0.004f &&
            diyWidthPct == wPct
        ) {
            return
        }
        diyOffsetYDp = o
        diyHeightDp = hDp
        dockDiyScale = dSc
        uiScale = uSc
        diyScale = geoSc
        diyWidthPct = wPct
        syncLabelAndBadgeTextSizes()
        if (width > 0 && height > 0) {
            updateLayoutRects(width, height)
            rebuildShaders()
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        updateLayoutRects(w, h)
        rebuildShaders()
    }

    private fun updateLayoutRects(w: Int, h: Int) {
        val pillH = diyHeightDp * dp
        val bottomInset = (18f + diyOffsetYDp).coerceAtLeast(4f) * dp + extraBottomInsetPx
        val top = (h - bottomInset - pillH).coerceAtLeast(4f * dp)
        val bot = top + pillH

        val plusDiam = pillH
        val gap = (11f * dp * diyScale).coerceIn(7f * dp, 16f * dp)
        val tabCount = visibleTabIndices.size.coerceIn(1, 4)
        val tabScale = tabCountWidthScale(tabCount)
        val baseAvailW = (w * (diyWidthPct / 100f)).coerceAtMost(w - 12f * dp)
        val effTotalW = if (tabCount < 4) {
            val plusExtra = if (showPlusButton) plusDiam + gap else 0f
            val minTotalW = pillH * tabCount + plusExtra
            (baseAvailW * tabScale).coerceIn(min(minTotalW, baseAvailW), baseAvailW)
        } else {
            baseAvailW
        }
        val sideMargin = ((w - effTotalW) * 0.5f).coerceAtLeast(6f * dp)
        if (!showPlusButton) {
            plusRect.setEmpty()
            dockRect.set(sideMargin, top, w - sideMargin, bot)
        } else if (leftHanded) {
            val plusLeft = sideMargin
            val plusRight = plusLeft + plusDiam
            plusRect.set(plusLeft, top, plusRight, bot)
            dockRect.set((plusRight + gap).coerceAtMost(w - sideMargin - pillH), top, w - sideMargin, bot)
        } else {
            val plusRight = w - sideMargin
            val plusLeft = plusRight - plusDiam
            plusRect.set(plusLeft, top, plusRight, bot)
            dockRect.set(sideMargin, top, (plusLeft - gap).coerceAtLeast(sideMargin + pillH), bot)
        }
    }

    @Suppress("DEPRECATION")
    private fun clipOutPathCompat(canvas: Canvas, path: Path) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            canvas.clipOutPath(path)
        } else {
            canvas.clipPath(path, Region.Op.DIFFERENCE)
        }
    }

    private fun rebuildShaders() {
        if (width <= 0 || height <= 0) return
        val s = if (darkCardTheme) monetScheme else null

        scrimPaint.shader = null
        if (darkCardTheme) {

            plusFillPaint.shader = null
            plusFillPaint.color = s?.fabContainer ?: 0xFF343434.toInt()
        } else {
            plusFillPaint.shader = if (isNight) {
                LinearGradient(
                    0f, plusRect.top, 0f, plusRect.bottom,
                    0xD8343434.toInt(), 0xD8242424.toInt(), Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    0f, plusRect.top, 0f, plusRect.bottom,
                    0xDCFFFFFF.toInt(), 0xC8EAF0FA.toInt(), Shader.TileMode.CLAMP
                )
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (dockRect.isEmpty) return

        val curFontPct = DxFontManager.currentFontScalePct()
        if (curFontPct != lastAppliedFontScalePct) {
            syncLabelAndBadgeTextSizes()
        }

        val customTf = DxFontManager.currentTypeface()
        if (!tfInitialized || customTf !== lastAppliedTf) {
            tfInitialized = true
            lastAppliedTf = customTf
            labelPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD
            badgeTextPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD
        }

        if (darkCardTheme && scrimPaint.shader != null) {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }

        val dockR = dockRect.height() * 0.5f

        val dockAlpha = Color.alpha(dockFillPaint.color)
        if (Color.alpha(shadowPaint.color) > 0) {
            tmpRect.set(dockRect.left + 1.0f * dp, dockRect.top + 2.0f * dp, dockRect.right - 1.0f * dp, dockRect.bottom + 3.0f * dp)
            if (dockAlpha < 245) {
                canvas.save()
                shadowClipPath.reset()
                shadowClipPath.addRoundRect(dockRect, dockR, dockR, Path.Direction.CW)
                if (showPlusButton && !plusRect.isEmpty) {
                    shadowClipPath.addCircle(plusRect.centerX(), plusRect.centerY(), plusRect.width() * 0.5f, Path.Direction.CW)
                }
                clipOutPathCompat(canvas, shadowClipPath)
                val prevA = shadowPaint.alpha
                shadowPaint.alpha = (prevA * 0.72f).toInt().coerceAtLeast(1)
                canvas.drawRoundRect(tmpRect, dockR, dockR, shadowPaint)
                shadowPaint.alpha = prevA
                canvas.restore()
            } else {
                canvas.drawRoundRect(tmpRect, dockR, dockR, shadowPaint)
            }
        }
        canvas.drawRoundRect(dockRect, dockR, dockR, dockFillPaint)
        if (!darkCardTheme) {
            canvas.drawRoundRect(dockRect, dockR, dockR, dockRimPaint)
        }

        val visTabs = visibleTabIndices
        val visCount = visTabs.size.coerceAtLeast(1)
        val innerPad = dockRect.height() * 0.10f
        val slotW = (dockRect.width() - innerPad * 2f) / visCount.toFloat()
        val orbH = dockRect.height() - innerPad * 2f
        val baseOrbW = computeBaseOrbWidth(slotW, orbH, dp)
        val visAnimPos = tabPosToVisualSlotPos(animatedPos)
        val nearestVisIdx = kotlin.math.round(visAnimPos)
        val glideFrac = abs(visAnimPos - nearestVisIdx).coerceIn(0f, 0.5f)
        val stretchFactor = 1f + 0.18f * kotlin.math.sin((glideFrac * 2f * Math.PI).toFloat()).coerceAtLeast(0f)
        val orbW = (baseOrbW * stretchFactor).coerceAtMost(min(slotW * 1.28f, orbH * 1.68f))
        val activeCenterX = dockRect.left + innerPad + slotW * (visAnimPos + 0.5f)
        val minOrbLeft = dockRect.left + innerPad
        val maxOrbLeft = (dockRect.right - innerPad - orbW).coerceAtLeast(minOrbLeft)
        val orbLeft = (activeCenterX - orbW * 0.5f).coerceIn(minOrbLeft, maxOrbLeft)
        val orbTop = dockRect.top + innerPad
        orbRect.set(orbLeft, orbTop, orbLeft + orbW, orbTop + orbH)
        val orbR = orbH * 0.5f

        canvas.drawRoundRect(orbRect, orbR, orbR, orbFillPaint)

        val s = if (darkCardTheme) monetScheme else null
        val inactiveColor = when {
            s != null -> s.onSurfaceVariant
            darkCardTheme -> 0xFFB8BAC0.toInt()
            isNight -> 0xFFE2E8F0.toInt()
            else -> 0xFF1F2937.toInt()
        }
        val activeColor = s?.onPrimary ?: 0xFF111111.toInt()

        for (slotIdx in 0 until visCount) {
            val tabIdx = visTabs[slotIdx]
            val cx = dockRect.left + innerPad + slotW * (slotIdx + 0.5f)
            val cy = dockRect.centerY()
            val t = (1f - abs(visAnimPos - slotIdx)).coerceIn(0f, 1f)
            val pressScale = if (pressedTab == tabIdx) 0.90f else 1.0f
            val iconSize = (22f - 4f * t) * dp * diyScale
            val iconCy = cy - (6.2f * t) * dp * diyScale
            val blendedColor = blendArgb(inactiveColor, activeColor, t)

            canvas.save()
            canvas.scale(pressScale, pressScale, cx, cy)
            drawGoogleTabIcon(canvas, tabIdx, cx, iconCy, iconSize, blendedColor, active = t >= 0.5f)
            if (t > 0.25f) {
                val labelAlpha = (((t - 0.25f) / 0.75f) * Color.alpha(activeColor)).toInt().coerceIn(0, 255)
                labelPaint.color = (labelAlpha shl 24) or (activeColor and 0x00FFFFFF)
                val labelCy = cy + (13.6f - 2.6f * t) * dp * diyScale
                val labelY = DxFontManager.visualCenterBaseline(labelPaint, labelCy, labels[tabIdx])
                canvas.drawText(labels[tabIdx], cx, labelY, labelPaint)
            }
            drawTabBadge(canvas, tabIdx, cx, iconCy, t >= 0.5f)
            canvas.restore()
        }

        if (showPlusButton && !plusRect.isEmpty) {
            val pCx = plusRect.centerX()
            val pCy = plusRect.centerY()
            val pR = plusRect.width() * 0.5f
            val plusScale = plusPressScale

            canvas.save()
            canvas.scale(plusScale, plusScale, pCx, pCy)
            val plusAlpha = if (plusFillPaint.shader != null) 216 else Color.alpha(plusFillPaint.color)
            if (Color.alpha(shadowPaint.color) > 0) {
                if (plusAlpha < 245) {
                    canvas.save()
                    shadowClipPath.reset()
                    shadowClipPath.addCircle(pCx, pCy, pR, Path.Direction.CW)
                    shadowClipPath.addRoundRect(dockRect, dockR, dockR, Path.Direction.CW)
                    clipOutPathCompat(canvas, shadowClipPath)
                    val prevA = shadowPaint.alpha
                    shadowPaint.alpha = (prevA * 0.72f).toInt().coerceAtLeast(1)
                    canvas.drawCircle(pCx, pCy + 2.0f * dp, (pR - 0.5f * dp).coerceAtLeast(1f), shadowPaint)
                    shadowPaint.alpha = prevA
                    canvas.restore()
                } else {
                    canvas.drawCircle(pCx, pCy + 2.2f * dp, pR, shadowPaint)
                }
            }
            canvas.drawCircle(pCx, pCy, pR, plusFillPaint)
            if (!darkCardTheme) {
                canvas.drawCircle(pCx, pCy, pR, plusRimPaint)
            }

            val plusIconColor = when {
                s != null -> s.onFabContainer
                darkCardTheme || isNight -> Color.WHITE
                else -> 0xFF111827.toInt()
            }
            val plusIconSize = 25f * dp * diyScale
            if (!drawSdkResolvedIcon(canvas, "fab_plus", pCx, pCy, plusIconSize, plusIconColor)) {
                DotLineIcons.draw(
                    canvas, DotLineGlyph.PLUS, pCx, pCy, plusIconSize, plusIconColor,
                    iconStrokePaint, iconFillPaint, tmpPath, tmpRect, strokeScale = 1.05f
                )
            }
            canvas.restore()
        }
    }

    private fun blendArgb(from: Int, to: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val a = (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t).toInt()
        val r = (Color.red(from) + (Color.red(to) - Color.red(from)) * t).toInt()
        val g = (Color.green(from) + (Color.green(to) - Color.green(from)) * t).toInt()
        val b = (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun drawSdkResolvedIcon(
        canvas: Canvas,
        iconKey: String,
        cx: Float,
        cy: Float,
        size: Float,
        tintColor: Int
    ): Boolean {
        val iconPx = size.toInt().coerceIn(16, 256)
        val resolved: Any? = try {
            DxHostBaseSdk.resolveIcon(iconKey, iconPx, tintColor)
        } catch (_: Throwable) {
            null
        }
        return when (resolved) {
            is Bitmap -> {
                if (resolved.isRecycled) return false
                val half = size * 0.5f
                sdkIconDstRect.set(cx - half, cy - half, cx + half, cy + half)
                canvas.drawBitmap(resolved, null, sdkIconDstRect, sdkIconBitmapPaint)
                true
            }
            is Drawable -> {
                val half = (size * 0.5f).toInt().coerceAtLeast(1)
                resolved.setBounds(
                    (cx - half).toInt(),
                    (cy - half).toInt(),
                    (cx + half).toInt(),
                    (cy + half).toInt()
                )
                resolved.draw(canvas)
                true
            }
            else -> false
        }
    }

    private fun drawGoogleTabIcon(
        canvas: Canvas,
        index: Int,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        active: Boolean
    ) {
        val iconKey = when (index) {
            0 -> "tab_chat"
            1 -> "tab_contacts"
            2 -> "tab_discover"
            else -> "tab_me"
        }
        if (drawSdkResolvedIcon(canvas, iconKey, cx, cy, size, color)) {
            return
        }
        val glyph = when (index) {
            0 -> DotLineGlyph.CHAT
            1 -> DotLineGlyph.CONTACTS
            2 -> DotLineGlyph.DISCOVER
            else -> DotLineGlyph.ME
        }
        DotLineIcons.draw(
            canvas, glyph, cx, cy, size, color,
            iconStrokePaint, iconFillPaint, tmpPath, tmpRect,
            strokeScale = if (active) 1.08f else 0.98f
        )
    }

    private fun drawTabBadge(canvas: Canvas, index: Int, iconCx: Float, iconCy: Float, isActive: Boolean) {
        val count = unreadCounts[index]
        val hasDot = redDots[index]
        val s = if (darkCardTheme) monetScheme else null
        val activeRing = s?.primary ?: 0xFF4F8AFE.toInt()
        val inactiveRing = s?.navDockSurface ?: if (darkCardTheme) 0xFF1E1E1E.toInt() else 0xFFF4F7FC.toInt()
        if (count != null) {
            val bx = iconCx + 11.5f * dp * diyScale
            val by = iconCy - 7.5f * dp * diyScale
            val h = 15.5f * dp * diyScale
            val textW = badgeTextPaint.measureText(count)
            val w = max(h, textW + 7.5f * dp * diyScale)
            tmpRect.set(bx - w * 0.5f, by - h * 0.5f, bx + w * 0.5f, by + h * 0.5f)
            val r = h * 0.5f
            canvas.drawRoundRect(tmpRect, r, r, badgeBgPaint)
            badgeRingPaint.color = if (isActive) activeRing else inactiveRing
            canvas.drawRoundRect(tmpRect, r, r, badgeRingPaint)
            val textY = DxFontManager.visualCenterBaseline(badgeTextPaint, by, count)
            canvas.drawText(count, bx, textY, badgeTextPaint)
        } else if (hasDot) {
            val bx = iconCx + 10.5f * dp * diyScale
            val by = iconCy - 8.5f * dp * diyScale
            val r = 4.2f * dp * diyScale
            canvas.drawCircle(bx, by, r, badgeBgPaint)
            badgeRingPaint.color = if (isActive) activeRing else inactiveRing
            canvas.drawCircle(bx, by, r, badgeRingPaint)
        }
    }

    private fun hitTestTab(x: Float, y: Float): Int {
        if (!dockRect.contains(x, y)) return -1
        val vis = visibleTabIndices
        val visCount = vis.size.coerceAtLeast(1)
        val innerPad = 4f * dp
        val slotW = ((dockRect.width() - innerPad * 2f) / visCount.toFloat()).coerceAtLeast(1f)
        val slotIdx = ((x - dockRect.left - innerPad) / slotW).toInt().coerceIn(0, visCount - 1)
        return vis[slotIdx]
    }

    private fun hitTestPlus(x: Float, y: Float): Boolean {
        if (!showPlusButton || plusRect.isEmpty) return false
        val dx = x - plusRect.centerX()
        val dy = y - plusRect.centerY()
        val r = plusRect.width() * 0.5f + 4f * dp
        return hypot(dx.toDouble(), dy.toDouble()) <= r
    }

    private fun computeScrubPosition(x: Float): Float {
        val vis = visibleTabIndices
        val visCount = vis.size.coerceAtLeast(1)
        if (visCount <= 1) return vis[0].toFloat()
        val innerPad = dockRect.height() * 0.10f
        val slotW = ((dockRect.width() - innerPad * 2f) / visCount.toFloat()).coerceAtLeast(1f)
        val visPos = ((x - dockRect.left - innerPad) / slotW - 0.5f).coerceIn(0f, (visCount - 1).toFloat())
        return visualSlotPosToTabPos(visPos)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                scrubbingDock = false
                wakeConsumedTouch = false
                val tab = hitTestTab(x, y)
                val hitPlus = tab < 0 && hitTestPlus(x, y)
                if (tab >= 0 || hitPlus) {

                    if (isIdleFaded && alpha < 0.15f) {
                        wakeConsumedTouch = true
                        notifyUserActivity()
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    notifyUserActivity()
                }
                if (tab >= 0) {
                    pressedTab = tab
                    pressedPlus = false

                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    return true
                }
                if (hitPlus) {
                    pressedPlus = true
                    pressedTab = -1
                    parent?.requestDisallowInterceptTouchEvent(true)
                    animatePlusPressScale(0.88f)
                    return true
                }
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (wakeConsumedTouch) return true
                if (pressedTab >= 0 || scrubbingDock) {
                    val dx = x - downX
                    val dy = y - downY
                    if (!scrubbingDock && abs(dx) > 10f * dp && abs(dx) >= abs(dy) * 1.1f) {
                        scrubbingDock = true
                        pressedTab = -1
                        tabAnimator?.cancel()
                        tabAnimator = null
                    }
                    if (scrubbingDock) {
                        scrubPos = computeScrubPosition(x)
                        animatedPos = scrubPos
                        selectedIndex = nearestVisibleTab(scrubPos)
                        invalidate()
                        onScrubProgress(scrubPos)
                        return true
                    }
                    if (hypot(dx.toDouble(), dy.toDouble()) > 20f * dp) {
                        pressedTab = -1
                        invalidate()
                    }
                    return true
                }
                if (pressedPlus) {
                    if (hypot((x - downX).toDouble(), (y - downY).toDouble()) > 18f * dp) {
                        pressedPlus = false
                        animatePlusPressScale(1f)
                    }
                    return true
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (wakeConsumedTouch) {
                    wakeConsumedTouch = false
                    notifyUserActivity()
                    return true
                }
                if (scrubbingDock) {
                    val finalTab = nearestVisibleTab(scrubPos)
                    scrubbingDock = false
                    pressedTab = -1
                    setSelectedTab(finalTab, animate = true)
                    notifyUserActivity()
                    onScrubEnd(finalTab)
                    return true
                }
                val fireTab = if (pressedTab >= 0 && hitTestTab(x, y) == pressedTab) pressedTab else -1
                val firePlus = pressedPlus && hitTestPlus(x, y)
                val wasPlus = pressedPlus
                pressedTab = -1
                pressedPlus = false
                if (wasPlus) animatePlusPressScale(1f) else invalidate()
                if (fireTab >= 0) {
                    setSelectedTab(fireTab, animate = true)
                    notifyUserActivity()
                    onTabClick(fireTab)
                    return true
                }
                if (firePlus) {
                    notifyUserActivity()
                    onPlusClick()
                    return true
                }
                return false
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (wakeConsumedTouch) {
                    wakeConsumedTouch = false
                    notifyUserActivity()
                    return true
                }
                if (scrubbingDock) {
                    val finalTab = nearestVisibleTab(scrubPos)
                    scrubbingDock = false
                    setSelectedTab(finalTab, animate = true)
                    notifyUserActivity()
                    onScrubEnd(finalTab)
                    return true
                }
                if (pressedTab >= 0 || pressedPlus) {
                    val wasPlus = pressedPlus
                    pressedTab = -1
                    pressedPlus = false
                    if (wasPlus) animatePlusPressScale(1f) else invalidate()
                    notifyUserActivity()
                    return true
                }
                return false
            }
        }
        return super.onTouchEvent(event)
    }
}
