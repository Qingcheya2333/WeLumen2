package com.example.dx.feature.globalBg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.infra.DxFontManager
import com.example.dx.ui.components.DotLineNumberFlowView
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal object DotLineWeatherGlyphs {
    private fun tintAlpha(color: Int, alpha: Int): Int =
        ((alpha and 0xFF) shl 24) or (color and 0x00FFFFFF)

    fun drawWeather(
        canvas: Canvas,
        kind: WeChatRealDataProvider.WeatherKind,
        cx: Float,
        cy: Float,
        size: Float,
        primaryColor: Int,
        accentColor: Int,
        strokePaint: Paint,
        fillPaint: Paint,
        path: Path,
        rect: RectF,
        strokeScale: Float = 1.0f
    ) {
        if (size <= 0f) return
        val u = size / 24f
        val ox = cx - 12f * u
        val oy = cy - 12f * u

        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.pathEffect = null
        strokePaint.strokeWidth = 1.65f * u * strokeScale
        strokePaint.color = primaryColor

        fillPaint.style = Paint.Style.FILL
        fillPaint.color = accentColor

        fun buildBezierCloud(dx: Float, dy: Float, sc: Float) {
            val sx = dx * u
            val sy = dy * u
            val k = sc * u
            path.reset()
            path.moveTo(sx + 6.8f * k, sy + 16.8f * k)

            path.cubicTo(
                sx + 10.2f * k, sy + 17.05f * k,
                sx + 14.2f * k, sy + 17.05f * k,
                sx + 17.0f * k, sy + 16.8f * k
            )

            path.cubicTo(
                sx + 19.8f * k, sy + 16.6f * k,
                sx + 21.0f * k, sy + 14.3f * k,
                sx + 20.4f * k, sy + 12.1f * k
            )
            path.cubicTo(
                sx + 19.9f * k, sy + 10.3f * k,
                sx + 18.2f * k, sy + 9.4f * k,
                sx + 16.4f * k, sy + 9.6f * k
            )

            path.cubicTo(
                sx + 15.8f * k, sy + 6.4f * k,
                sx + 12.6f * k, sy + 4.9f * k,
                sx + 9.8f * k, sy + 6.0f * k
            )
            path.cubicTo(
                sx + 7.9f * k, sy + 6.7f * k,
                sx + 6.8f * k, sy + 8.3f * k,
                sx + 6.6f * k, sy + 10.1f * k
            )

            path.cubicTo(
                sx + 4.4f * k, sy + 10.3f * k,
                sx + 3.0f * k, sy + 12.0f * k,
                sx + 3.3f * k, sy + 14.1f * k
            )
            path.cubicTo(
                sx + 3.5f * k, sy + 15.8f * k,
                sx + 4.9f * k, sy + 16.7f * k,
                sx + 6.8f * k, sy + 16.8f * k
            )
            path.close()
        }

        fun drawSculptedCloud(dx: Float, dy: Float, sc: Float) {
            buildBezierCloud(dx, dy, sc)
            fillPaint.color = tintAlpha(primaryColor, 0x1A)
            canvas.drawPath(path, fillPaint)
            strokePaint.color = primaryColor
            canvas.drawPath(path, strokePaint)
        }

        fun drawBezierDrop(tx: Float, ty: Float, len: Float) {
            val x = tx * u
            val y = ty * u
            val l = len * u
            path.reset()
            path.moveTo(x, y)
            path.cubicTo(
                x + l * 0.48f, y + l * 0.56f,
                x + l * 0.28f, y + l * 1.12f,
                x - l * 0.14f, y + l * 1.06f
            )
            path.cubicTo(
                x - l * 0.56f, y + l * 1.00f,
                x - l * 0.44f, y + l * 0.48f,
                x, y
            )
            path.close()
            fillPaint.color = tintAlpha(primaryColor, 0x26)
            canvas.drawPath(path, fillPaint)
            strokePaint.strokeWidth = 1.30f * u * strokeScale
            canvas.drawPath(path, strokePaint)
        }

        canvas.save()
        canvas.translate(ox, oy)
        when (kind) {
            WeChatRealDataProvider.WeatherKind.SUN -> {

                fillPaint.color = tintAlpha(accentColor, 0x1E)
                canvas.drawCircle(12f * u, 12f * u, 4.7f * u, fillPaint)
                strokePaint.strokeWidth = 1.65f * u * strokeScale
                canvas.drawCircle(12f * u, 12f * u, 4.7f * u, strokePaint)
                strokePaint.strokeWidth = 1.60f * u * strokeScale
                fillPaint.color = primaryColor
                for (i in 0 until 8) {
                    val ang = Math.toRadians(i * 45.0)
                    val cs = cos(ang).toFloat()
                    val sn = sin(ang).toFloat()
                    if (i % 2 == 0) {

                        canvas.drawLine(
                            12f * u + cs * 7.2f * u,
                            12f * u + sn * 7.2f * u,
                            12f * u + cs * 9.8f * u,
                            12f * u + sn * 9.8f * u,
                            strokePaint
                        )
                    } else {

                        canvas.drawCircle(
                            12f * u + cs * 8.4f * u,
                            12f * u + sn * 8.4f * u,
                            1.15f * u,
                            fillPaint
                        )
                    }
                }
            }
            WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY -> {

                val sunCx = 15.6f * u
                val sunCy = 8.0f * u
                fillPaint.color = tintAlpha(accentColor, 0x1E)
                canvas.drawCircle(sunCx, sunCy, 3.5f * u, fillPaint)
                rect.set(sunCx - 3.5f * u, sunCy - 3.5f * u, sunCx + 3.5f * u, sunCy + 3.5f * u)
                strokePaint.strokeWidth = 1.55f * u * strokeScale
                canvas.drawArc(rect, -155f, 210f, false, strokePaint)
                for (deg in listOf(-95, -45, 5)) {
                    val rad = Math.toRadians(deg.toDouble())
                    canvas.drawLine(
                        sunCx + cos(rad).toFloat() * 5.2f * u,
                        sunCy + sin(rad).toFloat() * 5.2f * u,
                        sunCx + cos(rad).toFloat() * 6.9f * u,
                        sunCy + sin(rad).toFloat() * 6.9f * u,
                        strokePaint
                    )
                }
                strokePaint.strokeWidth = 1.65f * u * strokeScale
                drawSculptedCloud(-0.8f, 2.2f, 0.90f)
            }
            WeChatRealDataProvider.WeatherKind.CLOUDY -> {

                path.reset()
                path.moveTo(11.6f * u, 7.6f * u)
                path.cubicTo(13.0f * u, 4.6f * u, 17.0f * u, 4.4f * u, 18.6f * u, 7.0f * u)
                path.cubicTo(20.4f * u, 7.2f * u, 21.4f * u, 8.8f * u, 20.8f * u, 10.6f * u)
                strokePaint.strokeWidth = 1.35f * u * strokeScale
                strokePaint.color = tintAlpha(primaryColor, 0x90)
                canvas.drawPath(path, strokePaint)
                strokePaint.strokeWidth = 1.65f * u * strokeScale
                drawSculptedCloud(-0.6f, 2.0f, 0.94f)
            }
            WeChatRealDataProvider.WeatherKind.FOG -> {
                drawSculptedCloud(0f, -2.0f, 0.86f)
                strokePaint.strokeWidth = 1.55f * u * strokeScale

                path.reset()
                path.moveTo(4.6f * u, 15.8f * u)
                path.cubicTo(8.0f * u, 14.7f * u, 11.4f * u, 16.9f * u, 15.4f * u, 15.8f * u)
                canvas.drawPath(path, strokePaint)
                fillPaint.color = accentColor
                canvas.drawCircle(18.4f * u, 15.8f * u, 1.0f * u, fillPaint)

                path.reset()
                path.moveTo(6.6f * u, 19.2f * u)
                path.cubicTo(10.0f * u, 18.2f * u, 13.6f * u, 20.2f * u, 18.2f * u, 19.0f * u)
                canvas.drawPath(path, strokePaint)
            }
            WeChatRealDataProvider.WeatherKind.RAIN -> {
                drawSculptedCloud(0f, -2.4f, 0.86f)
                drawBezierDrop(8.4f, 15.4f, 3.6f)
                drawBezierDrop(12.8f, 16.6f, 3.8f)
                drawBezierDrop(16.6f, 15.2f, 3.4f)
            }
            WeChatRealDataProvider.WeatherKind.SNOW -> {
                drawSculptedCloud(0f, -2.4f, 0.86f)
                strokePaint.strokeWidth = 1.25f * u * strokeScale

                fun drawFlake(fx: Float, fy: Float, fr: Float) {
                    val x = fx * u; val y = fy * u; val r = fr * u
                    for (deg in listOf(0, 60, 120)) {
                        val rad = Math.toRadians(deg.toDouble())
                        val dx = cos(rad).toFloat() * r
                        val dy = sin(rad).toFloat() * r
                        canvas.drawLine(x - dx, y - dy, x + dx, y + dy, strokePaint)
                    }
                    fillPaint.color = accentColor
                    canvas.drawCircle(x, y, 0.7f * u, fillPaint)
                }
                drawFlake(8.4f, 17.4f, 1.85f)
                drawFlake(12.6f, 19.6f, 2.0f)
                drawFlake(16.6f, 17.4f, 1.75f)
            }
            WeChatRealDataProvider.WeatherKind.THUNDER -> {
                drawSculptedCloud(0f, -2.5f, 0.86f)

                path.reset()
                path.moveTo(13.2f * u, 13.6f * u)
                path.lineTo(9.8f * u, 17.6f * u)
                path.lineTo(12.4f * u, 17.6f * u)
                path.lineTo(10.6f * u, 21.6f * u)
                path.lineTo(14.8f * u, 16.8f * u)
                path.lineTo(12.2f * u, 16.8f * u)
                path.close()
                fillPaint.color = tintAlpha(accentColor, 0x30)
                canvas.drawPath(path, fillPaint)
                strokePaint.strokeWidth = 1.35f * u * strokeScale
                canvas.drawPath(path, strokePaint)

                fillPaint.color = accentColor
                canvas.drawCircle(17.0f * u, 17.4f * u, 1.0f * u, fillPaint)
            }
        }
        canvas.restore()
    }

    fun drawAlertTriangle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        strokePaint: Paint,
        fillPaint: Paint,
        path: Path,
        strokeScale: Float = 1.0f
    ) {
        if (size <= 0f) return
        val u = size / 24f
        val ox = cx - 12f * u
        val oy = cy - 12f * u

        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.pathEffect = null
        strokePaint.strokeWidth = 1.85f * u * strokeScale
        strokePaint.color = color

        fillPaint.style = Paint.Style.FILL
        fillPaint.color = color

        canvas.save()
        canvas.translate(ox, oy)
        path.reset()
        path.moveTo(12f * u, 3.8f * u)
        path.lineTo(20.6f * u, 19.2f * u)
        path.lineTo(3.4f * u, 19.2f * u)
        path.close()
        canvas.drawPath(path, strokePaint)
        canvas.drawLine(12f * u, 9.6f * u, 12f * u, 13.8f * u, strokePaint)
        canvas.drawCircle(12f * u, 16.4f * u, 1.15f * u, fillPaint)
        canvas.restore()
    }
}

internal class MinusOneFlipCardView(
    context: Context,
    private val scheme: MaterialMonetScheme,
    initialCashflowMode: Boolean,
    private val onModeChanged: (Boolean) -> Unit,
    private val onRequestWeatherRefresh: () -> Unit,
    private val onRequestCashflowRefresh: () -> Unit,
    cardRadiusDp: Int = 18,
    cardOpacityPct: Int = 100,
    strokeLevel: Int = 1,
    private val uiScale: Float = 1.0f
) : FrameLayout(context) {

    private val dp = resources.displayMetrics.density
    private val safeScale = uiScale.coerceIn(0.80f, 1.25f)
    private val cardRadiusPx = cardRadiusDp.coerceIn(0, 36) * dp
    private val cardBgColor = withAlpha(
        scheme.cardSurface,
        ((cardOpacityPct.coerceIn(0, 100) * 255) / 100).coerceIn(0, 255)
    )
    private val borderStrokeColor = withAlpha(
        scheme.outlineVariant,
        when (strokeLevel.coerceIn(0, 2)) {
            0 -> if (scheme.isDark) 0x48 else 0x58
            2 -> if (scheme.isDark) 0xD2 else 0xE6
            else -> if (scheme.isDark) 0xA8 else 0xC8
        }
    )
    private val borderStrokePx = max(
        1,
        (when (strokeLevel.coerceIn(0, 2)) {
            0 -> 0.7f
            2 -> 1.35f
            else -> 1.0f
        } * dp).toInt()
    )
    private val incomeColor = if (scheme.isDark) 0xFF4ADE80.toInt() else 0xFF15803D.toInt()
    private val alertAmber = if (scheme.isDark) 0xFFFBBF24.toInt() else 0xFFD97706.toInt()
    private val alertCoral = if (scheme.isDark) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()

    private var cashflowMode: Boolean = initialCashflowMode
    private var privacyMasked: Boolean = false
    private var hideMoney: Boolean = false

    private val weatherFace: LinearLayout
    private val weatherLocTv: TextView
    private val weatherTempTv: DotLineNumberFlowView
    private val weatherCondTv: TextView
    private val weatherRangeTv: TextView
    private val weatherAlertPill: TextView
    private val weatherGlyphView: WireframeWeatherView
    private val tempSparkline: TempCurveChartView

    private val cashflowFace: LinearLayout
    private val cashflowCountTv: TextView
    private val expenseValTv: DotLineNumberFlowView
    private val incomeValTv: DotLineNumberFlowView
    private val cashflowSparkline: CashflowCurveChartView

    private var weatherAnimatedOnce = false
    private var cashflowAnimatedOnce = false

    private var lastWeather: WeChatRealDataProvider.WeatherSnapshot = WeChatRealDataProvider.getCachedWeather(context)
    private var lastCashflow: WeChatRealDataProvider.CashflowSnapshot = WeChatRealDataProvider.getCachedCashflow(context)

    private var flipAnimator: ValueAnimator? = null
    private var flipping = false
    private var flipProgress = 0f
    private var fromBitmap: Bitmap? = null
    private var toBitmap: Bitmap? = null
    private val camera = Camera()
    private val flipMatrix = Matrix()
    private val clipCardPath = Path()
    private val tmpRectF = RectF()
    private val srcRect = Rect()
    private val dstRect = Rect()
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val hingePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = max(1f, 1.0f * dp)
    }
    private val notchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false

        weatherFace = buildWeatherFace().also {
            it.visibility = if (cashflowMode) View.INVISIBLE else View.VISIBLE
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        weatherLocTv = weatherFace.findViewWithTag("w_loc")
        weatherTempTv = weatherFace.findViewWithTag("w_temp")
        weatherCondTv = weatherFace.findViewWithTag("w_cond")
        weatherRangeTv = weatherFace.findViewWithTag("w_range")
        weatherAlertPill = weatherFace.findViewWithTag("w_alert")
        weatherGlyphView = weatherFace.findViewWithTag("w_glyph")
        tempSparkline = weatherFace.findViewWithTag("w_chart")

        cashflowFace = buildCashflowFace().also {
            it.visibility = if (cashflowMode) View.VISIBLE else View.INVISIBLE
            addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        cashflowCountTv = cashflowFace.findViewWithTag("c_count")
        expenseValTv = cashflowFace.findViewWithTag("c_exp")
        incomeValTv = cashflowFace.findViewWithTag("c_inc")
        cashflowSparkline = cashflowFace.findViewWithTag("c_chart")

        bindWeather(lastWeather)
        bindCashflow(lastCashflow)
    }

    fun isCashflowMode(): Boolean = cashflowMode

    fun setMaskState(privacy: Boolean, hideAmounts: Boolean) {
        privacyMasked = privacy
        hideMoney = hideAmounts
        bindWeather(lastWeather)
        bindCashflow(lastCashflow)
    }

    fun replayNumberFlowOnOpen() {
        val mask = privacyMasked || hideMoney
        if (lastWeather.loaded) {
            weatherTempTv.setFormattedText("${lastWeather.tempC}°", animate = true, spinOnFirstLoad = true)
        }
        if (lastCashflow.loaded && !mask) {
            expenseValTv.setFormattedText(formatCompactMoney(lastCashflow.totalExpenseYuan), animate = true, spinOnFirstLoad = true)
            incomeValTv.setFormattedText(formatCompactMoney(lastCashflow.totalIncomeYuan), animate = true, spinOnFirstLoad = true)
        }
    }

    fun bindWeather(w: WeChatRealDataProvider.WeatherSnapshot) {
        lastWeather = w
        weatherLocTv.text = if (privacyMasked) "位置已隐藏" else w.locationLabel.ifBlank { "定位中" }
        val doSpin = !weatherAnimatedOnce && w.loaded
        if (w.loaded) weatherAnimatedOnce = true
        weatherTempTv.setFormattedText(if (w.loaded) "${w.tempC}°" else "--°", animate = true, spinOnFirstLoad = doSpin)
        weatherCondTv.text = w.condition
        weatherRangeTv.text = if (w.loaded) {
            val parts = ArrayList<String>(3)
            parts.add("${w.todayMinC}° / ${w.todayMaxC}°")
            if (w.precipProbPct >= 20) parts.add("降水 ${w.precipProbPct}%")
            else if (w.windKmh >= 12) parts.add("风 ${w.windKmh}km/h")
            parts.joinToString(" · ")
        } else {
            "同步实时温度曲线..."
        }
        weatherGlyphView.setWeatherKind(w.kind)

        val alert = w.alert?.takeUnless { it.isTest }
        if (alert != null) {
            val col = if (alert.severity >= 2) alertCoral else alertAmber
            weatherAlertPill.visibility = View.VISIBLE
            weatherAlertPill.text = "● ${alert.title}"
            weatherAlertPill.setTextColor(col)
            weatherAlertPill.background = makePillBg(withAlpha(col, 0x18), withAlpha(col, 0x66))
        } else {
            weatherAlertPill.visibility = View.GONE
        }
        tempSparkline.setPoints(w.hourlyTemps, w.tempC)
    }

    fun bindCashflow(cf: WeChatRealDataProvider.CashflowSnapshot) {
        lastCashflow = cf
        val mask = privacyMasked || hideMoney
        cashflowCountTv.text = when {
            mask -> "已隐藏"
            !cf.loaded -> "读取中"
            cf.txCount > 0 -> "近7日 · ${cf.txCount}笔"
            else -> "近7日"
        }
        val doSpin = !cashflowAnimatedOnce && cf.loaded && !mask
        if (cf.loaded && !mask) cashflowAnimatedOnce = true
        expenseValTv.setFormattedText(if (mask) "¥••••" else formatCompactMoney(cf.totalExpenseYuan), animate = true, spinOnFirstLoad = doSpin)
        incomeValTv.setFormattedText(if (mask) "¥••••" else formatCompactMoney(cf.totalIncomeYuan), animate = true, spinOnFirstLoad = doSpin)
        cashflowSparkline.setData(cf, masked = mask)
    }

    fun flipToMode(targetCashflow: Boolean, animate: Boolean = true) {
        if (targetCashflow == cashflowMode && !flipping) return
        val prevCashflow = cashflowMode
        cashflowMode = targetCashflow
        onModeChanged(cashflowMode)

        if (!animate || width <= 0 || height <= 0) {
            cancelFlip()
            weatherFace.visibility = if (cashflowMode) View.INVISIBLE else View.VISIBLE
            cashflowFace.visibility = if (cashflowMode) View.VISIBLE else View.INVISIBLE
            return
        }

        cancelFlip()

        val leavingView = if (prevCashflow) cashflowFace else weatherFace
        val enteringView = if (cashflowMode) cashflowFace else weatherFace
        val w = width
        val h = height
        val bmpFrom = snapshotFace(leavingView, w, h)
        val bmpTo = snapshotFace(enteringView, w, h)
        if (bmpFrom == null || bmpTo == null) {
            bmpFrom?.recycle()
            bmpTo?.recycle()
            weatherFace.visibility = if (cashflowMode) View.INVISIBLE else View.VISIBLE
            cashflowFace.visibility = if (cashflowMode) View.VISIBLE else View.INVISIBLE
            return
        }

        fromBitmap = bmpFrom
        toBitmap = bmpTo
        flipping = true
        flipProgress = 0f
        weatherFace.visibility = View.INVISIBLE
        cashflowFace.visibility = View.INVISIBLE

        flipAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 520L
            interpolator = PathInterpolator(0.32f, 0.0f, 0.20f, 1.0f)
            addUpdateListener { anim ->
                flipProgress = anim.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    finishFlip()
                }
                override fun onAnimationCancel(animation: Animator) {
                    finishFlip()
                }
            })
            start()
        }
    }

    private fun finishFlip() {
        flipping = false
        flipAnimator = null
        releaseFlipBitmaps()
        weatherFace.visibility = if (cashflowMode) View.INVISIBLE else View.VISIBLE
        cashflowFace.visibility = if (cashflowMode) View.VISIBLE else View.INVISIBLE
        invalidate()
    }

    private fun cancelFlip() {
        flipAnimator?.cancel()
        flipAnimator = null
        flipping = false
        releaseFlipBitmaps()
    }

    private fun releaseFlipBitmaps() {
        fromBitmap?.let { if (!it.isRecycled) it.recycle() }
        toBitmap?.let { if (!it.isRecycled) it.recycle() }
        fromBitmap = null
        toBitmap = null
    }

    override fun onDetachedFromWindow() {
        cancelFlip()
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!flipping) {
            super.dispatchDraw(canvas)
            return
        }
        val from = fromBitmap
        val to = toBitmap
        if (from == null || to == null || from.isRecycled || to.isRecycled || width <= 0 || height <= 0) {
            super.dispatchDraw(canvas)
            return
        }

        val w = width
        val h = height
        val midY = h / 2
        val midYf = midY.toFloat()
        val p = flipProgress.coerceIn(0f, 1f)

        tmpRectF.set(0f, 0f, w.toFloat(), h.toFloat())
        clipCardPath.reset()
        clipCardPath.addRoundRect(tmpRectF, cardRadiusPx, cardRadiusPx, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipCardPath)

        if (p < 0.5f) {

            val local = p * 2f
            val deg = local * 90f

            srcRect.set(0, 0, w, midY)
            dstRect.set(0, 0, w, midY)
            canvas.drawBitmap(to, srcRect, dstRect, bmpPaint)
            val topRevealShadow = ((1f - local) * 0x42).toInt().coerceIn(0, 255)
            if (topRevealShadow > 0) {
                shadePaint.color = topRevealShadow shl 24
                canvas.drawRect(0f, 0f, w.toFloat(), midYf, shadePaint)
            }

            srcRect.set(0, midY, w, h)
            dstRect.set(0, midY, w, h)
            canvas.drawBitmap(from, srcRect, dstRect, bmpPaint)
            val botAmbient = (local * 0x24).toInt().coerceIn(0, 255)
            if (botAmbient > 0) {
                shadePaint.color = botAmbient shl 24
                canvas.drawRect(0f, midYf, w.toFloat(), h.toFloat(), shadePaint)
            }

            canvas.save()
            camera.save()
            camera.setLocation(0f, 0f, -14f)
            camera.rotateX(-deg)
            camera.getMatrix(flipMatrix)
            camera.restore()
            flipMatrix.preTranslate(-w * 0.5f, -midYf)
            flipMatrix.postTranslate(w * 0.5f, midYf)
            canvas.concat(flipMatrix)

            srcRect.set(0, 0, w, midY)
            dstRect.set(0, 0, w, midY)
            canvas.drawBitmap(from, srcRect, dstRect, bmpPaint)
            val flapShade = (local * 0x52).toInt().coerceIn(0, 255)
            if (flapShade > 0) {
                shadePaint.color = flapShade shl 24
                canvas.drawRect(0f, 0f, w.toFloat(), midYf, shadePaint)
            }
            canvas.restore()
        } else {

            val local = (p - 0.5f) * 2f
            val deg = (1f - local) * 90f

            srcRect.set(0, 0, w, midY)
            dstRect.set(0, 0, w, midY)
            canvas.drawBitmap(to, srcRect, dstRect, bmpPaint)

            srcRect.set(0, midY, w, h)
            dstRect.set(0, midY, w, h)
            canvas.drawBitmap(from, srcRect, dstRect, bmpPaint)
            val oldBotShadow = (0x24 + local * 0x3A).toInt().coerceIn(0, 255)
            shadePaint.color = oldBotShadow shl 24
            canvas.drawRect(0f, midYf, w.toFloat(), h.toFloat(), shadePaint)

            canvas.save()
            camera.save()
            camera.setLocation(0f, 0f, -14f)
            camera.rotateX(deg)
            camera.getMatrix(flipMatrix)
            camera.restore()
            flipMatrix.preTranslate(-w * 0.5f, -midYf)
            flipMatrix.postTranslate(w * 0.5f, midYf)
            canvas.concat(flipMatrix)

            srcRect.set(0, midY, w, h)
            dstRect.set(0, midY, w, h)
            canvas.drawBitmap(to, srcRect, dstRect, bmpPaint)
            val newFlapShade = ((1f - local) * 0x38).toInt().coerceIn(0, 255)
            if (newFlapShade > 0) {
                shadePaint.color = newFlapShade shl 24
                canvas.drawRect(0f, midYf, w.toFloat(), h.toFloat(), shadePaint)
            }
            canvas.restore()
        }

        hingePaint.color = if (scheme.isDark) 0x88000000.toInt() else 0x44000000
        canvas.drawLine(0f, midYf, w.toFloat(), midYf, hingePaint)
        notchPaint.color = withAlpha(scheme.onSurface, if (scheme.isDark) 0x55 else 0x38)
        val notchW = 4.5f * dp
        val notchH = 8.0f * dp
        canvas.drawRoundRect(0f, midYf - notchH * 0.5f, notchW, midYf + notchH * 0.5f, 2f * dp, 2f * dp, notchPaint)
        canvas.drawRoundRect(w - notchW, midYf - notchH * 0.5f, w.toFloat(), midYf + notchH * 0.5f, 2f * dp, 2f * dp, notchPaint)

        canvas.restore()
    }

    private fun snapshotFace(face: View, w: Int, h: Int): Bitmap? {
        return try {
            val prevVis = face.visibility
            if (face.measuredWidth != w || face.measuredHeight != h) {
                face.measure(
                    MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY)
                )
                face.layout(0, 0, w, h)
            }
            face.visibility = View.VISIBLE
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            face.draw(c)
            face.visibility = prevVis
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildWeatherFace(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg()
            setPadding((14f * dp).toInt(), (11f * dp).toInt(), (14f * dp).toInt(), (11f * dp).toInt())
            isClickable = true
            setOnClickListener { onRequestWeatherRefresh() }
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6f * dp).toInt())
        }
        topBar.addView(View(context).apply {
            background = makeDotDrawable(scheme.primary)
            layoutParams = LinearLayout.LayoutParams((5f * dp).toInt(), (5f * dp).toInt()).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        topBar.addView(TextView(context).apply {
            tag = "w_loc"
            textSize = 11.5f * safeScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurfaceVariant)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        topBar.addView(makeSwitchPill("消费 ⇄") { flipToMode(targetCashflow = true, animate = true) })
        card.addView(topBar)

        val kpiRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6f * dp).toInt())
        }
        kpiRow.addView(DotLineNumberFlowView(context).apply {
            tag = "w_temp"
            configure(textSizeSp = 27f * safeScale, textColor = scheme.onSurface, bold = true)
            setFormattedText("--°", animate = false)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (8f * dp).toInt()
            }
        })
        kpiRow.addView(WireframeWeatherView(context, scheme.onSurface, scheme.primary).apply {
            tag = "w_glyph"
            layoutParams = LinearLayout.LayoutParams((22f * dp).toInt(), (22f * dp).toInt()).apply {
                marginEnd = (7f * dp).toInt()
            }
        })
        val metaCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val condLine = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        condLine.addView(TextView(context).apply {
            tag = "w_cond"
            textSize = 12.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurface)
            maxLines = 1
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        condLine.addView(TextView(context).apply {
            tag = "w_alert"
            textSize = 9.8f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding((6f * dp).toInt(), (2f * dp).toInt(), (6f * dp).toInt(), (2f * dp).toInt())
            visibility = View.GONE
        })
        metaCol.addView(condLine)
        metaCol.addView(TextView(context).apply {
            tag = "w_range"
            textSize = 11f
            setTextColor(scheme.onSurfaceVariant)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
            setPadding(0, (2f * dp).toInt(), 0, 0)
        })
        kpiRow.addView(metaCol)
        card.addView(kpiRow)

        card.addView(TempCurveChartView(context, scheme).apply {
            tag = "w_chart"
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (62f * dp).toInt())
        })
        return card
    }

    private fun buildCashflowFace(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = makeCardBg()
            setPadding((14f * dp).toInt(), (11f * dp).toInt(), (14f * dp).toInt(), (11f * dp).toInt())
            isClickable = true
            setOnClickListener { onRequestCashflowRefresh() }
        }

        val topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6f * dp).toInt())
        }
        topBar.addView(View(context).apply {
            background = makeDotDrawable(scheme.primary)
            layoutParams = LinearLayout.LayoutParams((5f * dp).toInt(), (5f * dp).toInt()).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        topBar.addView(TextView(context).apply {
            tag = "c_count"
            textSize = 11.5f * safeScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurfaceVariant)
            maxLines = 1
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (6f * dp).toInt()
            }
        })
        topBar.addView(makeSwitchPill("天气 ⇄") { flipToMode(targetCashflow = false, animate = true) })
        card.addView(topBar)

        val kpiRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, (6f * dp).toInt())
        }
        val expCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (8f * dp).toInt()
            }
        }
        val expHead = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        expHead.addView(View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = 99f
                setColor(scheme.onSurface)
            }
            layoutParams = LinearLayout.LayoutParams((10f * dp).toInt(), (2f * dp).toInt()).apply {
                marginEnd = (5f * dp).toInt()
            }
        })
        expHead.addView(TextView(context).apply {
            text = "消费支出"
            textSize = 10.5f
            setTextColor(scheme.onSurfaceVariant)
            includeFontPadding = false
        })
        expCol.addView(expHead)
        expCol.addView(DotLineNumberFlowView(context).apply {
            tag = "c_exp"
            configure(textSizeSp = 18.5f, textColor = scheme.onSurface, bold = true, maxWidthPx = 112f * dp, minSizeSp = 12f)
            setFormattedText("¥0.00", animate = false)
            setPadding(0, (3f * dp).toInt(), 0, 0)
        })
        kpiRow.addView(expCol)

        val incCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        val incHead = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        incHead.addView(View(context).apply {
            background = GradientDrawable().apply {
                cornerRadius = 99f
                setColor(incomeColor)
            }
            layoutParams = LinearLayout.LayoutParams((10f * dp).toInt(), (2f * dp).toInt()).apply {
                marginEnd = (5f * dp).toInt()
            }
        })
        incHead.addView(TextView(context).apply {
            text = "收入入账"
            textSize = 10.5f
            setTextColor(scheme.onSurfaceVariant)
            includeFontPadding = false
        })
        incCol.addView(incHead)
        incCol.addView(DotLineNumberFlowView(context).apply {
            tag = "c_inc"
            configure(textSizeSp = 18.5f, textColor = incomeColor, bold = true, maxWidthPx = 112f * dp, minSizeSp = 12f)
            setFormattedText("¥0.00", animate = false)
            setPadding(0, (3f * dp).toInt(), 0, 0)
        })
        kpiRow.addView(incCol)
        card.addView(kpiRow)

        card.addView(CashflowCurveChartView(context, scheme, incomeColor).apply {
            tag = "c_chart"
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (62f * dp).toInt())
        })
        return card
    }

    private fun makeSwitchPill(label: String, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            textSize = 10.5f * safeScale
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(scheme.onSurface)
            includeFontPadding = false
            setPadding((9f * dp).toInt(), (4f * dp).toInt(), (9f * dp).toInt(), (4f * dp).toInt())
            background = makePillBg(scheme.searchPillSurface, borderStrokeColor)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun makeCardBg(): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cardRadiusPx
            setColor(cardBgColor)
            setStroke(borderStrokePx, borderStrokeColor)
        }

    private fun makePillBg(fill: Int, stroke: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * dp
            setColor(fill)
            setStroke(max(1, (0.85f * dp).toInt()), stroke)
        }

    private fun makeDotDrawable(color: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }

    private fun formatCompactMoney(yuan: Double): String =
        if (yuan >= 10000.0) String.format(Locale.US, "¥%.1fk", yuan / 1000.0)
        else String.format(Locale.US, "¥%.2f", yuan)

    private fun withAlpha(color: Int, alpha: Int): Int =
        ((alpha and 0xFF) shl 24) or (color and 0x00FFFFFF)

    private class WireframeWeatherView(
        context: Context,
        private val primaryColor: Int,
        private val accentColor: Int
    ) : View(context) {
        private var kind = WeChatRealDataProvider.WeatherKind.PARTLY_CLOUDY
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        fun setWeatherKind(k: WeChatRealDataProvider.WeatherKind) {
            if (kind == k) return
            kind = k
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            DotLineWeatherGlyphs.drawWeather(
                canvas, kind, width * 0.5f, height * 0.5f, s,
                primaryColor, accentColor, strokePaint, fillPaint, path, rect
            )
        }
    }

    private class TempCurveChartView(
        context: Context,
        private val scheme: MaterialMonetScheme
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private var points: List<WeChatRealDataProvider.HourlyTempPoint> = emptyList()
        private var fallbackTemp: Int = 0

        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ((if (scheme.isDark) 0x45 else 0x55) shl 24) or (scheme.outlineVariant and 0x00FFFFFF)
            strokeWidth = max(1f, 0.8f * dp)
            pathEffect = DashPathEffect(floatArrayOf(2.4f * dp, 3.0f * dp), 0f)
        }
        private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = scheme.onSurface
            strokeWidth = 1.8f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val dotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = scheme.onSurface
        }
        private val dotHolePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = scheme.cardSurface
        }
        private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.2f * dp
            color = scheme.onSurfaceVariant
            textAlign = Paint.Align.CENTER
        }
        private val valPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.2f * dp
            color = scheme.onSurface
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val curvePath = Path()

        fun setPoints(list: List<WeChatRealDataProvider.HourlyTempPoint>, curTemp: Int) {
            points = list
            fallbackTemp = curTemp
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 20f || h <= 20f) return

            DxFontManager.currentTypeface()?.let { tf ->
                labelPaint.typeface = tf
                valPaint.typeface = tf
            }

            val padL = 14f * dp
            val padR = 14f * dp
            val padT = 14f * dp
            val padB = 14f * dp
            val plotW = (w - padL - padR).coerceAtLeast(10f)
            val plotH = (h - padT - padB).coerceAtLeast(10f)
            val midY = padT + plotH * 0.5f

            canvas.drawLine(padL, midY, w - padR, midY, gridPaint)
            canvas.drawLine(padL, padT + plotH, w - padR, padT + plotH, gridPaint)

            val data = if (points.size >= 2) {
                points.take(6)
            } else {
                listOf(
                    WeChatRealDataProvider.HourlyTempPoint("现在", fallbackTemp),
                    WeChatRealDataProvider.HourlyTempPoint("+4h", fallbackTemp),
                    WeChatRealDataProvider.HourlyTempPoint("+8h", fallbackTemp),
                    WeChatRealDataProvider.HourlyTempPoint("+12h", fallbackTemp),
                    WeChatRealDataProvider.HourlyTempPoint("+16h", fallbackTemp),
                    WeChatRealDataProvider.HourlyTempPoint("+20h", fallbackTemp)
                )
            }

            val minT = data.minOf { it.tempC }
            val maxT = data.maxOf { it.tempC }
            val span = (maxT - minT).coerceAtLeast(4).toFloat()
            val n = data.size
            val xs = FloatArray(n)
            val ys = FloatArray(n)
            for (i in 0 until n) {
                xs[i] = padL + plotW * (i.toFloat() / (n - 1).toFloat())
                val norm = (data[i].tempC - minT) / span
                ys[i] = padT + plotH * (1f - norm)
            }

            curvePath.reset()
            curvePath.moveTo(xs[0], ys[0])
            for (i in 0 until n - 1) {
                val cx = (xs[i] + xs[i + 1]) * 0.5f
                curvePath.cubicTo(cx, ys[i], cx, ys[i + 1], xs[i + 1], ys[i + 1])
            }
            canvas.drawPath(curvePath, curvePaint)

            val r = 2.6f * dp
            val baseY = h - 2f * dp
            for (i in 0 until n) {
                canvas.drawCircle(xs[i], ys[i], r, dotFillPaint)
                if (i != 0) {
                    canvas.drawCircle(xs[i], ys[i], r * 0.48f, dotHolePaint)
                }
                val tempY = (ys[i] - 5.2f * dp).coerceAtLeast(9.2f * dp)
                canvas.drawText("${data[i].tempC}°", xs[i], tempY, valPaint)
                canvas.drawText(data[i].hourLabel, xs[i], baseY, labelPaint)
            }
        }
    }

    internal data class CashflowAxisScale(
        val step: Double,
        val midValue: Double,
        val topValue: Double,
        val midLabel: String,
        val topLabel: String
    )

    companion object {
        private val NICE_STEPS = doubleArrayOf(
            5.0, 10.0, 20.0, 25.0, 50.0, 100.0, 200.0, 250.0, 500.0,
            1000.0, 2000.0, 2500.0, 5000.0, 10000.0, 20000.0, 50000.0, 100000.0
        )

        internal fun computeNiceYAxisTicks(maxAmount: Double): CashflowAxisScale {
            val safeMax = maxAmount.coerceAtLeast(0.0)
            var chosen = NICE_STEPS.last()
            for (s in NICE_STEPS) {
                if (s * 2.0 >= safeMax) {
                    chosen = s
                    break
                }
            }
            if (safeMax > chosen * 2.0) {
                chosen = kotlin.math.ceil(safeMax / 20000.0) * 10000.0
            }
            val top = chosen * 2.0
            return CashflowAxisScale(
                step = chosen,
                midValue = chosen,
                topValue = top,
                midLabel = formatAxisTick(chosen),
                topLabel = formatAxisTick(top)
            )
        }

        internal fun formatAxisTick(v: Double): String = when {
            v >= 10000.0 -> {
                val w = v / 10000.0
                if (w == kotlin.math.floor(w)) "${w.toInt()}w" else String.format(Locale.US, "%.1fw", w)
            }
            v >= 1000.0 -> {
                val k = v / 1000.0
                if (k == kotlin.math.floor(k)) "${k.toInt()}k" else String.format(Locale.US, "%.1fk", k)
            }
            else -> v.toInt().toString()
        }
    }

    private class CashflowCurveChartView(
        context: Context,
        private val scheme: MaterialMonetScheme,
        private val incomeColor: Int
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private var snap: WeChatRealDataProvider.CashflowSnapshot? = null
        private var masked: Boolean = false

        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = ((if (scheme.isDark) 0x45 else 0x55) shl 24) or (scheme.outlineVariant and 0x00FFFFFF)
            strokeWidth = max(1f, 0.8f * dp)
            pathEffect = DashPathEffect(floatArrayOf(2.4f * dp, 3.0f * dp), 0f)
        }
        private val expensePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = scheme.onSurface
            strokeWidth = 1.85f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val incomePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = incomeColor
            strokeWidth = 1.65f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            pathEffect = DashPathEffect(floatArrayOf(4.2f * dp, 2.6f * dp), 0f)
        }
        private val expDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = scheme.onSurface
        }
        private val incDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = incomeColor
        }
        private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = scheme.cardSurface
        }
        private val yTickPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 8.6f * dp
            color = ((if (scheme.isDark) 0xA8 else 0xB8) shl 24) or (scheme.onSurfaceVariant and 0x00FFFFFF)
            textAlign = Paint.Align.RIGHT
        }
        private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 9.0f * dp
            color = scheme.onSurfaceVariant
            textAlign = Paint.Align.CENTER
        }
        private val emptyPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 10.5f * dp
            color = scheme.onSurfaceVariant
            textAlign = Paint.Align.CENTER
        }
        private val pathA = Path()
        private val pathB = Path()

        fun setData(cf: WeChatRealDataProvider.CashflowSnapshot, masked: Boolean) {
            this.snap = cf
            this.masked = masked
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 30f || h <= 20f) return

            DxFontManager.currentTypeface()?.let { tf ->
                yTickPaint.typeface = tf
                labelPaint.typeface = tf
                emptyPaint.typeface = tf
            }

            val days = snap?.days.orEmpty()
            val maxVal = if (!masked && days.isNotEmpty()) {
                max(days.maxOf { it.expenseYuan }, days.maxOf { it.incomeYuan })
            } else {
                0.0
            }
            val axis = computeNiceYAxisTicks(maxVal)

            val padL = 27f * dp
            val padR = 12f * dp
            val padT = 8f * dp
            val padB = 14f * dp
            val plotW = (w - padL - padR).coerceAtLeast(10f)
            val plotH = (h - padT - padB).coerceAtLeast(10f)
            val midY = padT + plotH * 0.5f
            val bottomY = padT + plotH

            val tickX = padL - 5f * dp
            canvas.drawLine(padL, padT, w - padR, padT, gridPaint)
            canvas.drawLine(padL, midY, w - padR, midY, gridPaint)
            canvas.drawLine(padL, bottomY, w - padR, bottomY, gridPaint)
            if (!masked) {
                canvas.drawText(axis.topLabel, tickX, DxFontManager.visualCenterBaseline(yTickPaint, padT, axis.topLabel), yTickPaint)
                canvas.drawText(axis.midLabel, tickX, DxFontManager.visualCenterBaseline(yTickPaint, midY, axis.midLabel), yTickPaint)
                canvas.drawText("0", tickX, DxFontManager.visualCenterBaseline(yTickPaint, bottomY, "0"), yTickPaint)
            }

            if (masked) {
                canvas.drawText("隐私模式已隐藏曲线", padL + plotW * 0.5f, padT + plotH * 0.54f, emptyPaint)
                return
            }
            if (days.size < 2) return

            if (maxVal <= 0.001) {
                canvas.drawText(
                    if (snap?.loaded == true) "近7日暂无微信支付记录" else "正在读取近7日收支...",
                    padL + plotW * 0.5f,
                    padT + plotH * 0.44f,
                    emptyPaint
                )
            }

            val n = days.size
            val denom = axis.topValue.coerceAtLeast(1.0)
            val xs = FloatArray(n)
            val expYs = FloatArray(n)
            val incYs = FloatArray(n)
            for (i in 0 until n) {
                xs[i] = padL + plotW * (i.toFloat() / (n - 1).toFloat())
                expYs[i] = bottomY - plotH * (days[i].expenseYuan / denom).toFloat().coerceIn(0f, 1f)
                incYs[i] = bottomY - plotH * (days[i].incomeYuan / denom).toFloat().coerceIn(0f, 1f)
            }

            pathB.reset()
            pathB.moveTo(xs[0], incYs[0])
            for (i in 0 until n - 1) {
                val cx = (xs[i] + xs[i + 1]) * 0.5f
                pathB.cubicTo(cx, incYs[i], cx, incYs[i + 1], xs[i + 1], incYs[i + 1])
            }
            canvas.drawPath(pathB, incomePaint)

            pathA.reset()
            pathA.moveTo(xs[0], expYs[0])
            for (i in 0 until n - 1) {
                val cx = (xs[i] + xs[i + 1]) * 0.5f
                pathA.cubicTo(cx, expYs[i], cx, expYs[i + 1], xs[i + 1], expYs[i + 1])
            }
            canvas.drawPath(pathA, expensePaint)

            val r = 2.6f * dp
            for (i in 0 until n) {
                if (days[i].incomeYuan > 0.0) {
                    canvas.drawCircle(xs[i], incYs[i], r, incDotPaint)
                    canvas.drawCircle(xs[i], incYs[i], r * 0.48f, holePaint)
                }
                if (days[i].expenseYuan > 0.0) {
                    canvas.drawCircle(xs[i], expYs[i], r, expDotPaint)
                }
            }

            val baseY = h - 2f * dp
            for (idx in listOf(0, 2, 4, n - 1).distinct()) {
                if (idx < n) {
                    canvas.drawText(days[idx].dayLabel, xs[idx], baseY, labelPaint)
                }
            }
        }
    }
}
