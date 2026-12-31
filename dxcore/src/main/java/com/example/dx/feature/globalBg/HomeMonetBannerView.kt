package com.example.dx.feature.globalBg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import com.example.dx.feature.personal.ChineseLunarCalendar
import com.example.dx.feature.personal.PersonalDataStore
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import kotlin.math.hypot
import kotlin.math.max

internal class HomeMonetBannerView(
    context: Context,
    private val onAvatarClick: () -> Unit,
    private val onSearchClick: () -> Unit,
    private val onWeatherClick: () -> Unit = {}
) : View(context) {

    companion object {
        const val ALERT_SCROLL_PASSES = 2
        const val ICON_BANNER_SEARCH = "banner_search"
        const val ICON_BANNER_WEATHER = "banner_weather"
        const val ICON_FAB_PLUS = "fab_plus"
    }

    internal class AlertMarqueeState(private val maxPasses: Int = ALERT_SCROLL_PASSES) {
        var active: Boolean = false
            private set
        var passesCompleted: Int = 0
            private set
        var offsetPx: Float = 0f
            private set
        var lastTriggeredSeq: Long = -1L
            private set
        var alertText: String = ""
            private set
        var severity: Int = 1
            private set

        fun startIfNew(alert: WeChatRealDataProvider.WeatherAlert?, seq: Long, force: Boolean = false): Boolean {
            if (alert == null) return false
            if (!force && seq == lastTriggeredSeq) return false
            lastTriggeredSeq = seq
            alertText = "${alert.title} · ${alert.detail}"
            severity = alert.severity
            passesCompleted = 0
            offsetPx = 0f
            active = true
            return true
        }

        fun startCustomMessage(text: String, seq: Long, sev: Int = 0): Boolean {
            if (text.isBlank() || seq == lastTriggeredSeq) return false
            lastTriggeredSeq = seq
            alertText = text
            severity = sev
            passesCompleted = 0
            offsetPx = 0f
            active = true
            return true
        }

        fun advance(dtSec: Float, speedPxPerSec: Float, viewportW: Float, textW: Float): Boolean {
            if (!active) return false
            if (viewportW <= 1f || textW <= 1f || dtSec <= 0f) return true
            offsetPx += speedPxPerSec * dtSec
            val passDist = viewportW + textW
            if (offsetPx >= passDist) {
                passesCompleted++
                if (passesCompleted >= maxPasses) {
                    active = false
                    offsetPx = passDist
                    return false
                }
                offsetPx = 0f
            }
            return true
        }

        fun stop() {
            active = false
        }
    }

    private val dp = resources.displayMetrics.density
    private val statusBarH: Int = resolveStatusBarHeight(context)

    private var scheme: MaterialMonetScheme? = null
    private var configRef: DxConfig? = null
    private var avatarBitmap: Bitmap? = null
    private var avatarShader: BitmapShader? = null
    private var fallbackInitial: String = "W"
    private var weather: WeChatRealDataProvider.WeatherSnapshot = WeChatRealDataProvider.getCachedWeather(context)
    private var alertsEnabled: Boolean = true
    private var courseAlertsEnabled: Boolean = true
    private var capsuleMode: Boolean = false
    private var displayMode: String = DxConfig.BANNER_MODE_WEATHER

    private var bannerDiyScale: Float = 1.0f

    private var uiScale: Float = 1.0f

    private var diyScale: Float = 1.0f
    private var lastAppliedFontScalePct: Int = 100
    private var avatarRadiusPct: Int = 50
    private var capHeightDp: Int = 44
    private var capRadiusPct: Int = 50
    private var capOpacityPct: Int = 90
    private var capGapDp: Int = 10
    private var capSideSizeDp: Int = 44
    private var capStrokeLevel: Int = 2
    private var lastCourseAlertKey: String = ""
    private var lastCourseCheckMs: Long = 0L

    private val weatherBadgeRect = RectF()
    private val capsuleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val capsuleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 0.95f * dp)
    }

    private val marquee = AlertMarqueeState(ALERT_SCROLL_PASSES)
    private var marqueeTickScheduled = false
    private var lastMarqueeFrameMs = 0L
    private var alertFadeOutStartMs = 0L

    private val marqueeTickRunnable = Runnable {
        marqueeTickScheduled = false
        onMarqueeFrame()
    }

    private val avatarListener: (Bitmap) -> Unit = { bmp ->
        if (applyAvatarBitmap(bmp)) {
            invalidate()
        }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFF161922.toInt()
    }
    private val bottomHairlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0x1F000000
    }
    private val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val avatarFallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val avatarRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * dp
    }
    private val avatarInitialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val searchFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val searchRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 0.9f * dp)
    }
    private val searchIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.0f * dp
    }

    private val weatherBadgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val weatherBadgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 0.95f * dp)
    }
    private val weatherTempPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 18.5f * dp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val weatherCityPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12.2f * dp
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val weatherTipPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11.0f * dp
        typeface = Typeface.DEFAULT
    }
    private val weatherDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val weatherIconFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val weatherIconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val alertPillFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val alertPillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 1.0f * dp)
    }
    private val alertTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12.4f * dp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val alertDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var weatherPrimaryInk: Int = 0xFF14161B.toInt()
    private var weatherAccentInk: Int = 0xFF14161B.toInt()

    private val tmpPath = Path()
    private val tmpRect = RectF()
    private val sdkIconDstRect = RectF()
    private val sdkIconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val alertClipRect = RectF()
    private val shaderMatrix = Matrix()
    private val fallbackMediumTf: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var lastAppliedTf: Typeface? = null
    private var tfInitialized = false
    private var shaderMatrixDirty = true

    private val avatarRect = RectF()
    private val weatherRect = RectF()
    private val searchRect = RectF()

    private val privacyMaskOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private var pressedAvatar = false
    private var pressedWeather = false
    private var pressedSearch = false
    private var downX = 0f
    private var downY = 0f

    init {
        isClickable = true
        isFocusable = false
    }

    fun update(
        monet: MaterialMonetScheme,
        profile: WeChatRealDataProvider.ProfileSnapshot,
        weatherSnap: WeChatRealDataProvider.WeatherSnapshot? = null,
        alertEnabled: Boolean = alertsEnabled,
        cfg: DxConfig? = configRef
    ) {
        var dirty = false
        if (cfg != null) {
            configRef = cfg
            val wantCapsule = cfg.getBannerStyle() == DxConfig.BANNER_STYLE_CAPSULE
            if (capsuleMode != wantCapsule) {
                capsuleMode = wantCapsule
                dirty = true
            }
            val wantCourseAlert = cfg.isBannerCourseAlertEnabled()
            if (courseAlertsEnabled != wantCourseAlert) {
                courseAlertsEnabled = wantCourseAlert
                dirty = true
            }
            val wantMode = cfg.getBannerDisplayMode()
            if (displayMode != wantMode) {
                displayMode = wantMode
                dirty = true
            }
            val wantUiScale = cfg.uiScaleFactor().coerceIn(0.80f, 1.25f)
            val wantBannerDiy = cfg.getBannerScalePct().coerceIn(60, 140) / 100f
            val wantGeoScale = (wantBannerDiy * wantUiScale).coerceIn(0.55f, 1.60f)
            val wantAvPct = cfg.getGlobalAvatarRadiusPct().coerceIn(0, 50)
            val wantCapH = cfg.getBannerCapsuleHeightDp().coerceIn(24, 72)
            val wantCapRad = cfg.getBannerCapsuleRadiusPct().coerceIn(0, 50)
            val wantCapOp = cfg.getBannerCapsuleOpacityPct().coerceIn(0, 100)
            val wantCapGap = cfg.getBannerCapsuleGapDp().coerceIn(0, 32)
            val wantCapSide = cfg.getBannerCapsuleSideSizeDp().coerceIn(24, 68)
            val wantCapStroke = cfg.getBannerCapsuleStrokeLevel().coerceIn(0, 3)

            var layoutChanged = false
            if (kotlin.math.abs(diyScale - wantGeoScale) > 0.004f ||
                kotlin.math.abs(uiScale - wantUiScale) > 0.004f ||
                kotlin.math.abs(bannerDiyScale - wantBannerDiy) > 0.004f
            ) {
                uiScale = wantUiScale
                bannerDiyScale = wantBannerDiy
                diyScale = wantGeoScale
                syncBannerTextSizes()
                layoutChanged = true
                dirty = true
            }
            if (avatarRadiusPct != wantAvPct) {
                avatarRadiusPct = wantAvPct
                dirty = true
            }
            if (capHeightDp != wantCapH || capGapDp != wantCapGap || capSideSizeDp != wantCapSide) {
                capHeightDp = wantCapH
                capGapDp = wantCapGap
                capSideSizeDp = wantCapSide
                layoutChanged = true
                dirty = true
            }
            if (capRadiusPct != wantCapRad || capOpacityPct != wantCapOp || capStrokeLevel != wantCapStroke) {
                capRadiusPct = wantCapRad
                capOpacityPct = wantCapOp
                capStrokeLevel = wantCapStroke
                applyCapsulePaints(monet)
                dirty = true
            }
            if (layoutChanged && width > 0 && height > 0) {
                recomputeLayoutRects(width, height)
            }
        }
        if (alertsEnabled != alertEnabled) {
            alertsEnabled = alertEnabled
            if (!alertsEnabled && marquee.active && marquee.severity > 0) {
                marquee.stop()
                dirty = true
            }
        }
        if (scheme != monet) {
            scheme = monet
            val bannerAlpha = if (monet.isDark) 0xD8 else 0xD4
            bgPaint.color = (bannerAlpha shl 24) or (monet.topAppBarSurface and 0x00FFFFFF)
            bottomHairlinePaint.color = ((if (monet.isDark) 0x72 else 0x88) shl 24) or (monet.outlineVariant and 0x00FFFFFF)
            applyCapsulePaints(monet)
            avatarRingPaint.color = monet.outlineVariant
            avatarFallbackPaint.color = monet.primaryContainer
            privacyMaskOverlayPaint.color = (0xE8 shl 24) or (monet.primaryContainer and 0x00FFFFFF)
            avatarInitialPaint.color = monet.onPrimaryContainer
            searchIconPaint.color = monet.onSurface
            weatherBadgeFillPaint.color = ((if (monet.isDark) 0xD8 else 0xEC) shl 24) or (monet.cardSurface and 0x00FFFFFF)
            weatherBadgeStrokePaint.color = ((if (monet.isDark) 0xA8 else 0xCC) shl 24) or (monet.outlineVariant and 0x00FFFFFF)
            weatherTempPaint.color = monet.onSurface
            weatherCityPaint.color = monet.onSurfaceVariant
            weatherTipPaint.color = (0xC8 shl 24) or (monet.onSurfaceVariant and 0x00FFFFFF)
            weatherDotPaint.color = monet.primary
            weatherPrimaryInk = monet.onSurface
            weatherAccentInk = monet.primary
            weatherIconFill.color = monet.onSurface
            weatherIconStroke.color = monet.onSurface
            dirty = true
        }
        val initial = profile.nickname.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "W"
        if (fallbackInitial != initial) {
            fallbackInitial = initial
            dirty = true
        }
        if (profile.avatarBitmap != null && applyAvatarBitmap(profile.avatarBitmap)) {
            dirty = true
        } else if (avatarBitmap == null || avatarBitmap?.isRecycled == true) {
            WeChatRealDataProvider.loadSelfAvatarBitmapAsync(context)
        }
        if (weatherSnap != null && weatherSnap != weather) {
            weather = weatherSnap
            maybeStartAlertMarquee(weatherSnap, force = false)
            dirty = true
        } else if (alertsEnabled && weather.alert != null && marquee.lastTriggeredSeq != weather.alertSeq) {
            maybeStartAlertMarquee(weather, force = false)
            dirty = true
        }
        if (!marquee.active && courseAlertsEnabled) {
            maybeStartUpcomingCourseMarquee()
        }
        if (dirty) invalidate()
    }

    private fun maybeStartUpcomingCourseMarquee() {
        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastCourseCheckMs < 45_000L) return
        lastCourseCheckMs = nowMs
        try {
            val snap = PersonalDataStore.load(context)
            if (snap.courses.isEmpty()) return
            val todayEd = ChineseLunarCalendar.todayEpochDay()
            val week = PersonalDataStore.computeSemesterWeek(snap.timetableMeta, todayEd)
            val dow = PersonalDataStore.dayOfWeekMon1Sun7(todayEd)
            val todayCourses = PersonalDataStore.coursesForDay(snap.courses, dow, week)
            if (todayCourses.isEmpty()) return
            val nowMin = PersonalDataStore.currentMinutesOfDay()
            for (c in todayCourses) {
                val (sStr, eStr) = PersonalDataStore.nodeTimeRange(c, snap.timetableMeta.nodeTimes)
                val sMin = PersonalDataStore.parseClockToMinutes(sStr)
                val diff = sMin - nowMin
                if (diff in -3..20) {
                    val slotKey = "${PersonalDataStore.formatEpochDayIso(todayEd)}:${c.id}:${c.startNode}"
                    if (slotKey == lastCourseAlertKey) return
                    lastCourseAlertKey = slotKey
                    val roomPart = if (c.room.isNotBlank()) " @${c.room}" else ""
                    val lead = if (diff <= 0) "已开课" else "${diff}分钟后上课"
                    val msg = "课程提醒 · ${c.name} ($sStr–$eStr$roomPart) · $lead"
                    if (marquee.startCustomMessage(msg, slotKey.hashCode().toLong() or (1L shl 40), sev = 0)) {
                        alertFadeOutStartMs = 0L
                        lastMarqueeFrameMs = SystemClock.uptimeMillis()
                        scheduleMarqueeTick()
                        invalidate()
                    }
                    return
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun cycleDisplayMode() {
        val snap = PersonalDataStore.load(context)
        val hasPickups = snap.pickups.any { !it.pickedUp }
        val modes = buildList {
            add(DxConfig.BANNER_MODE_WEATHER)
            add(DxConfig.BANNER_MODE_COURSE)
            if (hasPickups) add(DxConfig.BANNER_MODE_PICKUP)
        }
        val curIdx = modes.indexOf(displayMode).coerceAtLeast(0)
        val nextMode = modes[(curIdx + 1) % modes.size]
        displayMode = nextMode
        configRef?.setBannerDisplayMode(nextMode)
        invalidate()
    }

    fun updateWeather(
        weatherSnap: WeChatRealDataProvider.WeatherSnapshot,
        alertEnabled: Boolean = alertsEnabled,
        forceReplayAlert: Boolean = false
    ) {
        alertsEnabled = alertEnabled
        weather = weatherSnap
        if (alertsEnabled || forceReplayAlert) {
            maybeStartAlertMarquee(weatherSnap, force = forceReplayAlert)
        } else if (marquee.active) {
            marquee.stop()
        }
        invalidate()
    }

    private fun maybeStartAlertMarquee(snap: WeChatRealDataProvider.WeatherSnapshot, force: Boolean) {
        val alert = snap.alert ?: return
        if (!alertsEnabled && !force) return
        if (!force) {
            val cfg = configRef
            val allowed = WeChatRealDataProvider.shouldTriggerWeatherBannerAlert(
                alert = alert,
                lastShownMs = cfg?.getLastWeatherAlertShownMs() ?: 0L,
                lastAlertKey = cfg?.getLastWeatherAlertKey().orEmpty()
            )
            if (!allowed) return
        }
        if (marquee.startIfNew(alert, snap.alertSeq, force = force)) {
            if (!alert.isTest) {
                configRef?.setLastWeatherAlertShownMs(System.currentTimeMillis())
                configRef?.setLastWeatherAlertKey("${alert.severity}:${alert.title}")
            }
            alertFadeOutStartMs = 0L
            lastMarqueeFrameMs = SystemClock.uptimeMillis()
            scheduleMarqueeTick()
        }
    }

    private fun scheduleMarqueeTick() {
        if (marqueeTickScheduled || !isAttachedToWindow) return
        marqueeTickScheduled = true
        postOnAnimation(marqueeTickRunnable)
    }

    private fun onMarqueeFrame() {
        val now = SystemClock.uptimeMillis()
        if (marquee.active) {

            if (isShown && hasWindowFocus() && weatherRect.width() > 60f * dp) {
                val dt = ((now - lastMarqueeFrameMs).coerceIn(0L, 48L)) / 1000f
                lastMarqueeFrameMs = now
                val vpW = computeAlertViewportWidth()
                val textW = alertTextPaint.measureText(marquee.alertText)
                val stillRunning = marquee.advance(
                    dtSec = dt,
                    speedPxPerSec = 52f * dp,
                    viewportW = vpW,
                    textW = textW
                )
                if (!stillRunning) {
                    alertFadeOutStartMs = now
                    if (weather.alert?.isTest == true) {
                        weather = WeChatRealDataProvider.clearTestWeatherAlert()
                    }
                }
                invalidate()
            } else {
                lastMarqueeFrameMs = now
            }
            scheduleMarqueeTick()
        } else if (alertFadeOutStartMs > 0L) {
            if (now - alertFadeOutStartMs < 260L) {
                invalidate()
                scheduleMarqueeTick()
            } else {
                alertFadeOutStartMs = 0L
                invalidate()
            }
        }
    }

    private fun computeAlertViewportWidth(): Float {

        return (weatherRect.width() - 48f * dp).coerceAtLeast(36f * dp)
    }

    private fun applyAvatarBitmap(bmp: Bitmap): Boolean {
        if (bmp.isRecycled || bmp === avatarBitmap) return false
        return try {
            avatarBitmap = bmp
            avatarShader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            avatarPaint.shader = avatarShader
            shaderMatrixDirty = true
            true
        } catch (_: Throwable) {
            avatarBitmap = null
            avatarShader = null
            avatarPaint.shader = null
            false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        WeChatRealDataProvider.registerAvatarListener(avatarListener)
        if (avatarBitmap == null || avatarBitmap?.isRecycled == true) {
            WeChatRealDataProvider.loadSelfAvatarBitmapAsync(context)
        }
        if (marquee.active || alertFadeOutStartMs > 0L) {
            lastMarqueeFrameMs = SystemClock.uptimeMillis()
            scheduleMarqueeTick()
        }
    }

    override fun onDetachedFromWindow() {
        WeChatRealDataProvider.unregisterAvatarListener(avatarListener)
        removeCallbacks(marqueeTickRunnable)
        marqueeTickScheduled = false
        super.onDetachedFromWindow()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (hasWindowFocus && (marquee.active || alertFadeOutStartMs > 0L)) {
            lastMarqueeFrameMs = SystemClock.uptimeMillis()
            scheduleMarqueeTick()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        recomputeLayoutRects(w, h)
    }

    private fun applyCapsulePaints(monet: MaterialMonetScheme) {
        val fillAlpha = if (capsuleMode) {
            (capOpacityPct.coerceIn(0, 100) * 255 / 100).coerceIn(0, 255)
        } else {
            if (monet.isDark) 0xE2 else 0xEC
        }
        capsuleFillPaint.color = (fillAlpha shl 24) or (monet.cardSurface and 0x00FFFFFF)
        searchFillPaint.color = if (capsuleMode) capsuleFillPaint.color else monet.cardSurface

        val (strokeDp, strokeAlpha) = when (capStrokeLevel) {
            0 -> 0f to 0
            1 -> 0.55f to (if (monet.isDark) 0x48 else 0x62)
            3 -> 1.45f to (if (monet.isDark) 0xD0 else 0xEC)
            else -> 0.95f to (if (monet.isDark) 0x98 else 0xC8)
        }
        capsuleStrokePaint.strokeWidth = if (strokeDp > 0f) max(1f, strokeDp * dp) else 0f
        capsuleStrokePaint.color = (strokeAlpha shl 24) or (monet.outlineVariant and 0x00FFFFFF)
        searchRingPaint.strokeWidth = if (capsuleMode) capsuleStrokePaint.strokeWidth else max(1f, 0.9f * dp)
        searchRingPaint.color = if (capsuleMode) {
            capsuleStrokePaint.color
        } else {
            ((if (monet.isDark) 0x88 else 0xB8) shl 24) or (monet.outlineVariant and 0x00FFFFFF)
        }
    }

    private fun recomputeLayoutRects(w: Int, h: Int) {
        val sideMargin = w * 0.055f
        val availH = (h - statusBarH - 8f * dp).coerceAtLeast(24f * dp)
        val avatarDiam = if (capsuleMode) {
            (capSideSizeDp * dp * diyScale).coerceIn(24f * dp, availH)
        } else {
            (w * 0.14f * diyScale).coerceIn(28f * dp, availH)
        }
        val contentCenterY = statusBarH + (h - statusBarH) * 0.50f
        val avLeft = sideMargin
        val avTop = (contentCenterY - avatarDiam * 0.5f).coerceAtLeast(statusBarH + 3f * dp)
        avatarRect.set(avLeft, avTop, avLeft + avatarDiam, avTop + avatarDiam)
        shaderMatrixDirty = true

        val searchDiam = if (capsuleMode) {
            (capSideSizeDp * dp * diyScale).coerceIn(24f * dp, availH)
        } else {
            (44f * dp * diyScale).coerceIn(28f * dp, availH)
        }
        val sRight = w - sideMargin
        val sCy = avatarRect.centerY()
        searchRect.set(sRight - searchDiam, sCy - searchDiam * 0.5f, sRight, sCy + searchDiam * 0.5f)

        val gapPx = if (capsuleMode) capGapDp * dp * uiScale else 10f * dp * uiScale
        val wLeft = avatarRect.right + gapPx
        val wRight = (searchRect.left - gapPx).coerceAtLeast(wLeft)
        val wHalfH = if (capsuleMode) {
            (capHeightDp * dp * diyScale * 0.5f).coerceIn(12f * dp, availH * 0.54f)
        } else {
            (avatarDiam * 0.5f).coerceAtLeast(18f * dp * diyScale)
        }
        weatherRect.set(wLeft, sCy - wHalfH, wRight, sCy + wHalfH)
    }

    private fun syncBannerTextSizes() {
        val fontPct = DxFontManager.currentFontScalePct()
        lastAppliedFontScalePct = fontPct
        val textScale = (bannerDiyScale * (fontPct / 100f)).coerceIn(0.55f, 1.60f)
        weatherTempPaint.textSize = 18.5f * dp * textScale
        weatherCityPaint.textSize = 12.2f * dp * textScale
        weatherTipPaint.textSize = 11.0f * dp * textScale
        alertTextPaint.textSize = 12.4f * dp * textScale
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val curFontPct = DxFontManager.currentFontScalePct()
        if (curFontPct != lastAppliedFontScalePct) {
            syncBannerTextSizes()
        }

        val customTf = DxFontManager.currentTypeface()
        if (!tfInitialized || customTf !== lastAppliedTf) {
            tfInitialized = true
            lastAppliedTf = customTf
            weatherTempPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD
            weatherCityPaint.typeface = customTf ?: fallbackMediumTf
            weatherTipPaint.typeface = customTf ?: Typeface.DEFAULT
            alertTextPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD
            avatarInitialPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD
        }

        if (!capsuleMode) {
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            canvas.drawRect(0f, h - 1.0f * dp, w, h, bottomHairlinePaint)
        }

        val aCx = avatarRect.centerX()
        val aCy = avatarRect.centerY()
        val aR = avatarRect.width() * 0.5f
        if (aR > 4f) {
            canvas.save()
            if (pressedAvatar) canvas.scale(0.93f, 0.93f, aCx, aCy)
            val privacyOn = PrivacyBlurEngine.isActive()
            val bmp = avatarBitmap
            val shader = avatarShader
            val inset = 1.5f * dp
            tmpRect.set(avatarRect.left + inset, avatarRect.top + inset, avatarRect.right - inset, avatarRect.bottom - inset)
            val avCornerR = tmpRect.width() * (avatarRadiusPct.coerceIn(0, 50) / 100f)
            if (!privacyOn && bmp != null && shader != null && !bmp.isRecycled) {
                if (shaderMatrixDirty) {
                    shaderMatrixDirty = false
                    val scale = max(avatarRect.width() / bmp.width, avatarRect.height() / bmp.height)
                    val dx = avatarRect.left + (avatarRect.width() - bmp.width * scale) * 0.5f
                    val dy = avatarRect.top + (avatarRect.height() - bmp.height * scale) * 0.5f
                    shaderMatrix.reset()
                    shaderMatrix.setScale(scale, scale)
                    shaderMatrix.postTranslate(dx, dy)
                    shader.setLocalMatrix(shaderMatrix)
                }
                if (avatarRadiusPct >= 49) {
                    canvas.drawCircle(aCx, aCy, aR - inset, avatarPaint)
                } else {
                    canvas.drawRoundRect(tmpRect, avCornerR, avCornerR, avatarPaint)
                }
            } else {
                val fillP = if (privacyOn) privacyMaskOverlayPaint else avatarFallbackPaint
                if (avatarRadiusPct >= 49) {
                    canvas.drawCircle(aCx, aCy, aR - inset, fillP)
                } else {
                    canvas.drawRoundRect(tmpRect, avCornerR, avCornerR, fillP)
                }
                avatarInitialPaint.textSize = aR * (if (privacyOn) 0.55f else 0.82f)
                val initText = if (privacyOn) "隐" else fallbackInitial
                canvas.drawText(initText, aCx, DxFontManager.visualCenterBaseline(avatarInitialPaint, aCy, initText), avatarInitialPaint)
            }
            val ringInset = 1.0f * dp
            if (!capsuleMode || capStrokeLevel > 0) {
                if (avatarRadiusPct >= 49) {
                    canvas.drawCircle(aCx, aCy, aR - ringInset, avatarRingPaint)
                } else {
                    tmpRect.set(avatarRect.left + ringInset, avatarRect.top + ringInset, avatarRect.right - ringInset, avatarRect.bottom - ringInset)
                    val ringR = tmpRect.width() * (avatarRadiusPct.coerceIn(0, 50) / 100f)
                    canvas.drawRoundRect(tmpRect, ringR, ringR, avatarRingPaint)
                }
            }
            canvas.restore()
        }

        if (marquee.active) {
            drawAlertMarqueeBanner(canvas, alphaFrac = 1f)
            if (!marqueeTickScheduled) scheduleMarqueeTick()
        } else if (alertFadeOutStartMs > 0L) {
            val t = ((SystemClock.uptimeMillis() - alertFadeOutStartMs) / 260f).coerceIn(0f, 1f)
            drawDynamicCenterRegion(canvas, alphaFrac = t)
            if (t < 1f) {
                drawAlertMarqueeBanner(canvas, alphaFrac = 1f - t)
                if (!marqueeTickScheduled) scheduleMarqueeTick()
            } else {
                alertFadeOutStartMs = 0L
            }
        } else {
            drawDynamicCenterRegion(canvas, alphaFrac = 1f)
        }

        val sCx = searchRect.centerX()
        val sCy = searchRect.centerY()
        val sR = searchRect.width() * 0.5f
        if (sR > 4f) {
            canvas.save()
            if (pressedSearch) canvas.scale(0.91f, 0.91f, sCx, sCy)
            if (capsuleMode && capRadiusPct < 49) {
                val sCorner = searchRect.width() * (capRadiusPct.coerceIn(0, 50) / 100f)
                canvas.drawRoundRect(searchRect, sCorner, sCorner, searchFillPaint)
                if (capStrokeLevel > 0) {
                    tmpRect.set(searchRect.left + 0.5f * dp, searchRect.top + 0.5f * dp, searchRect.right - 0.5f * dp, searchRect.bottom - 0.5f * dp)
                    canvas.drawRoundRect(tmpRect, sCorner, sCorner, searchRingPaint)
                }
            } else {
                canvas.drawCircle(sCx, sCy, sR, searchFillPaint)
                if (!capsuleMode || capStrokeLevel > 0) {
                    canvas.drawCircle(sCx, sCy, sR - 0.5f * dp, searchRingPaint)
                }
            }
            val searchIconSize = (searchRect.width() * 0.46f).coerceIn(13f * dp, 28f * dp)
            val drewSdkSearch = drawSdkResolvedIcon(canvas, ICON_BANNER_SEARCH, sCx, sCy, searchIconSize, searchIconPaint.color) ||
                drawSdkResolvedIcon(canvas, DxHostBaseSdk.ICON_SEARCH, sCx, sCy, searchIconSize, searchIconPaint.color)
            if (!drewSdkSearch) {
                DotLineIcons.draw(
                    canvas, DotLineGlyph.SEARCH, sCx, sCy, searchIconSize,
                    searchIconPaint.color, searchIconPaint, weatherIconFill, tmpPath, tmpRect, strokeScale = 1.0f
                )
            }
            canvas.restore()
        }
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
                canvas.drawBitmap(resolved, null, sdkIconDstRect, sdkIconPaint)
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

    internal fun drawBannerPlusSdkIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, tintColor: Int): Boolean =
        drawSdkResolvedIcon(canvas, ICON_FAB_PLUS, cx, cy, size, tintColor)

    private fun drawDynamicCenterRegion(canvas: Canvas, alphaFrac: Float) {
        if (capsuleMode && weatherRect.width() >= 92f * dp) {
            val pillH = (capHeightDp * dp * diyScale).coerceAtMost(weatherRect.height())
            val cy = weatherRect.centerY()
            tmpRect.set(weatherRect.left, cy - pillH * 0.5f, weatherRect.right, cy + pillH * 0.5f)
            val rad = pillH * (capRadiusPct.coerceIn(0, 50) / 100f)
            canvas.drawRoundRect(tmpRect, rad, rad, capsuleFillPaint)
            if (capStrokeLevel > 0) {
                canvas.drawRoundRect(tmpRect, rad, rad, capsuleStrokePaint)
            }
        }
        if (displayMode == DxConfig.BANNER_MODE_WEATHER) {
            drawDotLineWeatherRegion(canvas, alphaFrac)
            return
        }
        val snap = PersonalDataStore.load(context)
        val pendingPickups = snap.pickups.filter { !it.pickedUp }
        val activeMode = if (displayMode == DxConfig.BANNER_MODE_PICKUP && pendingPickups.isEmpty()) {
            DxConfig.BANNER_MODE_WEATHER
        } else {
            displayMode
        }
        when (activeMode) {
            DxConfig.BANNER_MODE_COURSE -> drawDotLineCourseRegion(canvas, snap, alphaFrac)
            DxConfig.BANNER_MODE_PICKUP -> drawDotLinePickupRegion(canvas, pendingPickups, alphaFrac)
            else -> drawDotLineWeatherRegion(canvas, alphaFrac)
        }
    }

    private fun drawDotLineCourseRegion(canvas: Canvas, snap: PersonalDataStore.Snapshot, alphaFrac: Float) {
        val availW = weatherRect.width() - (if (capsuleMode) 18f * dp else 0f)
        if (availW < 84f * dp || alphaFrac <= 0.01f) return
        val cy = weatherRect.centerY()
        val todayEd = ChineseLunarCalendar.todayEpochDay()
        val week = PersonalDataStore.computeSemesterWeek(snap.timetableMeta, todayEd)
        val dow = PersonalDataStore.dayOfWeekMon1Sun7(todayEd)
        val todayCourses = PersonalDataStore.coursesForDay(snap.courses, dow, week)
        val live = PersonalDataStore.findLiveOrNextCourse(todayCourses, snap.timetableMeta.nodeTimes)

        val topStr = live.course?.name ?: "今日无课"
        val subStr = if (live.course != null) {
            val room = if (live.course.room.isNotBlank()) " · @${live.course.room}" else ""
            "${live.statusBadge} · ${live.timeRange}$room"
        } else {
            "第${week}周 ${PersonalDataStore.dayOfWeekShortLabel(dow)} · 点击切回天气"
        }
        drawCompactInfoBlock(canvas, badgeLabel = "课", topStr = topStr, botStr = subStr, alphaFrac = alphaFrac)
    }

    private fun drawDotLinePickupRegion(
        canvas: Canvas,
        pending: List<PersonalDataStore.PickupCodeItem>,
        alphaFrac: Float
    ) {
        val availW = weatherRect.width() - (if (capsuleMode) 18f * dp else 0f)
        if (availW < 84f * dp || alphaFrac <= 0.01f) return
        val first = pending.first()
        val topStr = "${first.code}  (${pending.size}件待取)"
        val subStr = "${first.station} · ${first.carrier} · 点击切换"
        drawCompactInfoBlock(canvas, badgeLabel = "取", topStr = topStr, botStr = subStr, alphaFrac = alphaFrac)
    }

    private fun drawCompactInfoBlock(
        canvas: Canvas,
        badgeLabel: String,
        topStr: String,
        botStr: String,
        alphaFrac: Float
    ) {
        val insetX = if (capsuleMode) 10f * dp * diyScale else 0f
        val leftBound = weatherRect.left + insetX
        val availW = (weatherRect.width() - insetX * 2f).coerceAtLeast(0f)
        val cy = weatherRect.centerY()
        val badgeSize = (32f * dp * diyScale).coerceAtMost(weatherRect.height() * 0.84f)
        val iconGap = 9f * dp * diyScale
        val maxTextW = (availW - badgeSize - iconGap).coerceAtLeast(0f)
        if (maxTextW <= 20f * dp) return

        val ellTop = TextUtils.ellipsize(topStr, weatherCityPaint, maxTextW, TextUtils.TruncateAt.END).toString()
        val ellBot = TextUtils.ellipsize(botStr, weatherTipPaint, maxTextW, TextUtils.TruncateAt.END).toString()
        val textW = max(weatherCityPaint.measureText(ellTop), weatherTipPaint.measureText(ellBot)).coerceAtMost(maxTextW)
        val blockW = badgeSize + iconGap + textW
        val blockLeft = leftBound + ((availW - blockW).coerceAtLeast(0f)) * 0.45f

        val saved = if (alphaFrac < 0.99f) {
            canvas.saveLayerAlpha(weatherRect, (alphaFrac * 255f).toInt().coerceIn(0, 255))
        } else {
            canvas.save()
        }
        if (pressedWeather) canvas.scale(0.96f, 0.96f, blockLeft + blockW * 0.5f, cy)

        val bCx = blockLeft + badgeSize * 0.5f
        val bR = badgeSize * 0.5f
        weatherBadgeRect.setEmpty()
        canvas.drawCircle(bCx, cy, bR, weatherBadgeFillPaint)
        canvas.drawCircle(bCx, cy, bR - 0.5f * dp, weatherBadgeStrokePaint)
        val badgeTextScale = (bannerDiyScale * DxFontManager.currentFontScaleFactor()).coerceIn(0.55f, 1.60f)
        avatarInitialPaint.textSize = 12.5f * dp * badgeTextScale
        val prevColor = avatarInitialPaint.color
        avatarInitialPaint.color = weatherAccentInk
        canvas.drawText(badgeLabel, bCx, DxFontManager.visualCenterBaseline(avatarInitialPaint, cy, badgeLabel), avatarInitialPaint)
        avatarInitialPaint.color = prevColor

        val textLeft = blockLeft + badgeSize + iconGap
        val topH = DxFontManager.visualTextHeight(weatherCityPaint, "课程")
        val botH = DxFontManager.visualTextHeight(weatherTipPaint, "10:00")
        val totalH = topH + 4.5f * dp * diyScale + botH
        val topCenterY = cy - totalH * 0.5f + topH * 0.5f
        val botCenterY = cy + totalH * 0.5f - botH * 0.5f
        val prevCityColor = weatherCityPaint.color
        weatherCityPaint.color = weatherPrimaryInk
        canvas.drawText(ellTop, textLeft, DxFontManager.visualCenterBaseline(weatherCityPaint, topCenterY, ellTop), weatherCityPaint)
        weatherCityPaint.color = prevCityColor
        canvas.drawText(ellBot, textLeft, DxFontManager.visualCenterBaseline(weatherTipPaint, botCenterY, ellBot), weatherTipPaint)
        canvas.restoreToCount(saved)
    }

    private fun drawDotLineWeatherRegion(canvas: Canvas, alphaFrac: Float) {
        val insetX = if (capsuleMode) 10f * dp * diyScale else 0f
        val availW = weatherRect.width() - insetX * 2f
        if (availW < 84f * dp || alphaFrac <= 0.01f) return
        val cy = weatherRect.centerY()
        val dark = scheme?.isDark == true

        val badgeSize = (34f * dp * diyScale).coerceAtMost(weatherRect.height() * 0.86f)
        val iconGap = 9f * dp * diyScale
        val maxTextW = (availW - badgeSize - iconGap).coerceAtLeast(0f)
        if (maxTextW <= 24f * dp) return

        val tempStr = if (weather.loaded) "${weather.tempC}°" else "--°"
        val cityStr = if (PrivacyBlurEngine.isActive()) "位置已隐藏" else weather.locationLabel.ifBlank { "定位中" }
        val bottomStr = if (weather.loaded) {
            val rangePart = if (weather.todayMaxC != weather.todayMinC || weather.hourlyTemps.isNotEmpty()) {
                "${weather.condition} · ${weather.todayMinC}°/${weather.todayMaxC}°"
            } else {
                val raw = weather.advisory.replace(Regex("^-?\\d+°C[，,\\s]*"), "").trim()
                raw.ifBlank { weather.condition }
            }
            rangePart
        } else {
            "同步实时天气..."
        }

        val tempW = weatherTempPaint.measureText(tempStr)
        val sepW = 11f * dp
        val cityMaxW = (maxTextW - tempW - sepW).coerceAtLeast(0f)
        val ellipsizedCity = if (cityMaxW > 18f * dp) {
            TextUtils.ellipsize(cityStr, weatherCityPaint, cityMaxW, TextUtils.TruncateAt.END).toString()
        } else {
            ""
        }
        val cityW = if (ellipsizedCity.isNotEmpty()) weatherCityPaint.measureText(ellipsizedCity) else 0f
        val topRowW = tempW + if (cityW > 0f) sepW + cityW else 0f
        val ellipsizedBot = TextUtils.ellipsize(bottomStr, weatherTipPaint, maxTextW, TextUtils.TruncateAt.END).toString()
        val botRowW = weatherTipPaint.measureText(ellipsizedBot)
        val actualTextW = max(topRowW, botRowW).coerceAtMost(maxTextW)
        val blockW = badgeSize + iconGap + actualTextW
        val blockLeft = weatherRect.left + insetX + ((availW - blockW).coerceAtLeast(0f)) * 0.45f

        val savedLayer = if (alphaFrac < 0.99f) {
            canvas.saveLayerAlpha(weatherRect, (alphaFrac * 255f).toInt().coerceIn(0, 255))
        } else {
            canvas.save()
        }
        if (pressedWeather) {
            canvas.scale(0.96f, 0.96f, blockLeft + blockW * 0.5f, cy)
        }

        val bCx = blockLeft + badgeSize * 0.5f
        val bR = badgeSize * 0.5f
        weatherBadgeRect.set(bCx - bR - 4f * dp, cy - bR - 4f * dp, bCx + bR + 4f * dp, cy + bR + 4f * dp)
        canvas.drawCircle(bCx, cy, bR, weatherBadgeFillPaint)
        canvas.drawCircle(bCx, cy, bR - 0.5f * dp, weatherBadgeStrokePaint)
        if (!drawSdkResolvedIcon(canvas, ICON_BANNER_WEATHER, bCx, cy, badgeSize * 0.68f, weatherPrimaryInk)) {
            DotLineWeatherGlyphs.drawWeather(
                canvas = canvas,
                kind = weather.kind,
                cx = bCx,
                cy = cy,
                size = badgeSize * 0.68f,
                primaryColor = weatherPrimaryInk,
                accentColor = weatherAccentInk,
                strokePaint = weatherIconStroke,
                fillPaint = weatherIconFill,
                path = tmpPath,
                rect = tmpRect,
                strokeScale = 1.0f
            )
        }

        val activeAlert = weather.alert
        if (activeAlert != null && !activeAlert.isTest && alertsEnabled) {
            alertDotPaint.color = if (activeAlert.severity >= 2) {
                if (dark) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
            } else {
                if (dark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
            }
            canvas.drawCircle(bCx + bR * 0.68f, cy - bR * 0.68f, 3.0f * dp, alertDotPaint)
        }

        val textLeft = blockLeft + badgeSize + iconGap
        val topH = DxFontManager.visualTextHeight(weatherTempPaint, "20°")
        val botH = DxFontManager.visualTextHeight(weatherTipPaint, "多云 · 0°/8°")
        val rowGap = 4.5f * dp * diyScale
        val totalH = topH + rowGap + botH
        val topCenterY = cy - totalH * 0.5f + topH * 0.5f
        val botCenterY = cy + totalH * 0.5f - botH * 0.5f
        val topBaseline = DxFontManager.visualCenterBaseline(weatherTempPaint, topCenterY, "20°")
        val cityBaseline = DxFontManager.visualCenterBaseline(weatherCityPaint, topCenterY, "德州市")
        val botBaseline = DxFontManager.visualCenterBaseline(weatherTipPaint, botCenterY, "多云")

        canvas.drawText(tempStr, textLeft, topBaseline, weatherTempPaint)
        if (ellipsizedCity.isNotEmpty()) {

            canvas.drawCircle(textLeft + tempW + sepW * 0.5f, topCenterY, 1.55f * dp, weatherDotPaint)
            canvas.drawText(ellipsizedCity, textLeft + tempW + sepW, cityBaseline, weatherCityPaint)
        }
        canvas.drawText(ellipsizedBot, textLeft, botBaseline, weatherTipPaint)
        canvas.restoreToCount(savedLayer)
    }

    private fun drawAlertMarqueeBanner(canvas: Canvas, alphaFrac: Float) {
        val availW = weatherRect.width()
        if (availW < 84f * dp || alphaFrac <= 0.01f) return
        val dark = scheme?.isDark == true
        val accentCol = when {
            marquee.severity == 0 -> scheme?.primary ?: if (dark) 0xFF5B9BFF.toInt() else 0xFF2563EB.toInt()
            marquee.severity >= 2 -> if (dark) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
            else -> if (dark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
        }
        val pillH = (36f * dp * diyScale).coerceAtMost(weatherRect.height() * 0.92f)
        val cy = weatherRect.centerY()
        val top = cy - pillH * 0.5f
        val bottom = cy + pillH * 0.5f
        val left = weatherRect.left
        val right = weatherRect.right
        val radius = pillH * 0.5f

        val savedLayer = if (alphaFrac < 0.99f) {
            canvas.saveLayerAlpha(weatherRect, (alphaFrac * 255f).toInt().coerceIn(0, 255))
        } else {
            canvas.save()
        }

        val baseCard = scheme?.cardSurface ?: if (dark) 0xFF1A1D24.toInt() else 0xFFFFFFFF.toInt()
        alertPillFill.color = blendColor(baseCard, accentCol, if (dark) 0.16f else 0.08f)
        alertPillStroke.color = ((if (dark) 0xA8 else 0xB8) shl 24) or (accentCol and 0x00FFFFFF)
        tmpRect.set(left, top, right, bottom)
        canvas.drawRoundRect(tmpRect, radius, radius, alertPillFill)
        canvas.drawRoundRect(tmpRect, radius, radius, alertPillStroke)

        val iconCx = left + 16f * dp
        DotLineWeatherGlyphs.drawAlertTriangle(
            canvas = canvas,
            cx = iconCx,
            cy = cy,
            size = 16.5f * dp,
            color = accentCol,
            strokePaint = weatherIconStroke,
            fillPaint = weatherIconFill,
            path = tmpPath,
            strokeScale = 1.05f
        )

        val dotRightX = right - 10f * dp
        for (idx in 0 until ALERT_SCROLL_PASSES) {
            val dx = dotRightX - (ALERT_SCROLL_PASSES - 1 - idx) * 5.2f * dp
            val filled = idx >= marquee.passesCompleted
            alertDotPaint.color = if (filled) accentCol else ((0x45 shl 24) or (accentCol and 0x00FFFFFF))
            canvas.drawCircle(dx, cy, 1.8f * dp, alertDotPaint)
        }

        val clipL = left + 29f * dp
        val clipR = (right - 19f * dp).coerceAtLeast(clipL + 16f * dp)
        val vpW = clipR - clipL
        alertClipRect.set(clipL, top + 2f * dp, clipR, bottom - 2f * dp)
        alertTextPaint.color = accentCol

        canvas.save()
        canvas.clipRect(alertClipRect)
        val drawX = clipL + vpW - marquee.offsetPx
        val baseline = DxFontManager.visualCenterBaseline(alertTextPaint, cy, "预警")
        canvas.drawText(marquee.alertText, drawX, baseline, alertTextPaint)
        canvas.restore()

        canvas.restoreToCount(savedLayer)
    }

    private fun blendColor(bg: Int, fg: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(bg) * inv + Color.red(fg) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(bg) * inv + Color.green(fg) * ratio).toInt().coerceIn(0, 255)
        val b = (Color.blue(bg) * inv + Color.blue(fg) * ratio).toInt().coerceIn(0, 255)
        return (0xF2 shl 24) or (r shl 16) or (g shl 8) or b
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                pressedAvatar = hitCircle(x, y, avatarRect, 10f * dp)
                pressedSearch = !pressedAvatar && hitCircle(x, y, searchRect, 10f * dp)
                pressedWeather = !pressedAvatar && !pressedSearch && weatherRect.contains(x, y)
                if (pressedAvatar || pressedSearch || pressedWeather) {
                    invalidate()
                    return true
                }

                return !capsuleMode
            }
            MotionEvent.ACTION_MOVE -> {
                if ((pressedAvatar || pressedSearch || pressedWeather) && hypot((x - downX).toDouble(), (y - downY).toDouble()) > 18f * dp) {
                    pressedAvatar = false
                    pressedSearch = false
                    pressedWeather = false
                    invalidate()
                }
                return !capsuleMode || pressedAvatar || pressedSearch || pressedWeather
            }
            MotionEvent.ACTION_UP -> {
                val fireAvatar = pressedAvatar && hitCircle(x, y, avatarRect, 12f * dp)
                val fireSearch = pressedSearch && hitCircle(x, y, searchRect, 12f * dp)
                val fireWeather = pressedWeather && weatherRect.contains(x, y)
                pressedAvatar = false
                pressedSearch = false
                pressedWeather = false
                invalidate()
                if (fireAvatar) {
                    onAvatarClick()
                    return true
                }
                if (fireSearch) {
                    onSearchClick()
                    return true
                }
                if (fireWeather) {

                    if (displayMode == DxConfig.BANNER_MODE_WEATHER && weatherBadgeRect.contains(x, y)) {
                        onWeatherClick()
                    } else {
                        cycleDisplayMode()
                    }
                    return true
                }
                return !capsuleMode
            }
            MotionEvent.ACTION_CANCEL -> {
                if (pressedAvatar || pressedSearch || pressedWeather) {
                    pressedAvatar = false
                    pressedSearch = false
                    pressedWeather = false
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitCircle(x: Float, y: Float, rect: RectF, slop: Float): Boolean {
        val dx = x - rect.centerX()
        val dy = y - rect.centerY()
        val r = rect.width() * 0.5f + slop
        return hypot(dx.toDouble(), dy.toDouble()) <= r
    }

    private fun resolveStatusBarHeight(ctx: Context): Int {
        val resId = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        val px = if (resId > 0) ctx.resources.getDimensionPixelSize(resId) else 0
        return if (px > 0) px else (34f * dp).toInt()
    }
}
