package com.example.dx.ui.panel

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons

data class MiuiPalette(
    val isDark: Boolean,
    val primary: Int,
    val onPrimary: Int,
    val primarySoftBg: Int,
    val primarySoftText: Int,
    val surface: Int,
    val cardBg: Int,
    val segmentTrackBg: Int,
    val segmentActiveBg: Int,
    val secondaryBtnBg: Int,
    val secondaryBtnText: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val sectionHeader: Int,
    val divider: Int,
    val switchTrackOff: Int,
    val switchThumb: Int,
    val switchDisabledOn: Int,
    val switchDisabledOff: Int,
    val successBg: Int,
    val successText: Int,
    val warnBg: Int,
    val warnStroke: Int,
    val warnText: Int,
    val errorBg: Int,
    val errorText: Int,
    val ripple: Int
) {
    companion object {
        private fun withAlpha(color: Int, alpha: Int): Int =
            (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

        fun fromMonet(scheme: MaterialMonetScheme): MiuiPalette {
            val dark = scheme.isDark
            return MiuiPalette(
                isDark = dark,
                primary = scheme.primary,
                onPrimary = scheme.onPrimary,
                primarySoftBg = scheme.primaryContainer,
                primarySoftText = scheme.onPrimaryContainer,
                surface = scheme.canvasSurface,
                cardBg = withAlpha(scheme.cardSurface, if (dark) 242 else 248),
                segmentTrackBg = withAlpha(if (dark) scheme.topAppBarSurface else scheme.searchPillSurface, if (dark) 232 else 224),
                segmentActiveBg = scheme.primary,
                secondaryBtnBg = withAlpha(scheme.searchPillSurface, if (dark) 235 else 218),
                secondaryBtnText = scheme.onSurface,
                textPrimary = scheme.onSurface,
                textSecondary = scheme.onSurfaceVariant,
                sectionHeader = scheme.onSurfaceVariant,
                divider = withAlpha(scheme.outlineVariant, if (dark) 165 else 155),
                switchTrackOff = withAlpha(scheme.outlineVariant, if (dark) 185 else 155),
                switchThumb = if (dark) scheme.onSurface else Color.WHITE,
                switchDisabledOn = withAlpha(scheme.primary, 115),
                switchDisabledOff = withAlpha(scheme.outlineVariant, 90),
                successBg = if (dark) 0xFF153827.toInt() else 0xFFE6F6EC.toInt(),
                successText = if (dark) 0xFF5EE396.toInt() else 0xFF168A45.toInt(),
                warnBg = if (dark) 0xFF33260C.toInt() else 0xFFFFF6E3.toInt(),
                warnStroke = if (dark) 0xFFB45309.toInt() else 0xFFE5A93C.toInt(),
                warnText = if (dark) 0xFFFDE68A.toInt() else 0xFF8A4B08.toInt(),
                errorBg = if (dark) 0xFF3B1816.toInt() else 0xFFFDECEB.toInt(),
                errorText = if (dark) 0xFFFF7B72.toInt() else 0xFFD93829.toInt(),
                ripple = if (dark) 0x26FFFFFF else 0x1A000000
            )
        }

        fun of(context: Context): MiuiPalette {
            val isDark = try {
                DxHostBaseSdk.isEffectiveDarkMode(context)
            } catch (_: Throwable) {
                (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            }
            return if (isDark) dark() else light()
        }

        fun light(): MiuiPalette = MiuiPalette(
            isDark = false,
            primary = 0xFF3482FF.toInt(),
            onPrimary = Color.WHITE,
            primarySoftBg = 0xFFEAF2FF.toInt(),
            primarySoftText = 0xFF3482FF.toInt(),
            surface = 0xFFF7F7F7.toInt(),
            cardBg = Color.WHITE,
            segmentTrackBg = 0xFFECECEC.toInt(),
            segmentActiveBg = Color.WHITE,
            secondaryBtnBg = 0xFFF0F0F0.toInt(),
            secondaryBtnText = 0xFF303030.toInt(),
            textPrimary = 0xFF000000.toInt(),
            textSecondary = 0x99000000.toInt(),
            sectionHeader = 0xFF8C8C94.toInt(),
            divider = 0xFFEAEAEA.toInt(),
            switchTrackOff = 0xFFE6E6E6.toInt(),
            switchThumb = Color.WHITE,
            switchDisabledOn = 0xFFC2D9FF.toInt(),
            switchDisabledOff = 0xFFF0F0F0.toInt(),
            successBg = 0xFFE7F7EE.toInt(),
            successText = 0xFF159947.toInt(),
            warnBg = 0xFFFFF7E6.toInt(),
            warnStroke = 0xFFF5B041.toInt(),
            warnText = 0xFF8A4B08.toInt(),
            errorBg = 0xFFFDF0EE.toInt(),
            errorText = 0xFFE94634.toInt(),
            ripple = 0x18000000
        )

        fun dark(): MiuiPalette = MiuiPalette(
            isDark = true,
            primary = 0xFF277AF7.toInt(),
            onPrimary = Color.WHITE,
            primarySoftBg = 0xFF1F2F4C.toInt(),
            primarySoftText = 0xFF5DAAFF.toInt(),
            surface = 0xFF000000.toInt(),
            cardBg = 0xFF1F1F21.toInt(),
            segmentTrackBg = 0xFF1C1C1E.toInt(),
            segmentActiveBg = 0xFF343438.toInt(),
            secondaryBtnBg = 0xFF323236.toInt(),
            secondaryBtnText = 0xFFD9D9D9.toInt(),
            textPrimary = 0xFFF2F2F2.toInt(),
            textSecondary = 0x8CFFFFFF.toInt(),
            sectionHeader = 0xFF808088.toInt(),
            divider = 0xFF323236.toInt(),
            switchTrackOff = 0xFF4A4A4E.toInt(),
            switchThumb = Color.WHITE,
            switchDisabledOn = 0xFF253E64.toInt(),
            switchDisabledOff = 0xFF38383A.toInt(),
            successBg = 0xFF143524.toInt(),
            successText = 0xFF4ADE80.toInt(),
            warnBg = 0xFF2E2208.toInt(),
            warnStroke = 0xFFB45309.toInt(),
            warnText = 0xFFFDE68A.toInt(),
            errorBg = 0xFF331412.toInt(),
            errorText = 0xFFFF6B60.toInt(),
            ripple = 0x22FFFFFF
        )
    }
}

class MiuiSwitchView(
    context: Context,
    private val palette: MiuiPalette
) : View(context) {

    private val dp = context.resources.displayMetrics.density
    private val trackW = (48f * dp).toInt()
    private val trackH = (26f * dp).toInt()
    private val thumbRadius = 8.8f * dp
    private val thumbInset = 4.2f * dp
    private val thumbTravel = 22f * dp

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * dp
    }
    private val thumbFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val thumbRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.65f * dp
    }
    private val railPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val trackRect = RectF()
    private val thumbRect = RectF()
    private val argbEvaluator = ArgbEvaluator()

    private var checkedState: Boolean = false
    private var progress: Float = 0f
    private var pressedFactor: Float = 0f
    private var animator: ValueAnimator? = null
    private var pressAnimator: ValueAnimator? = null

    var onCheckedChangeListener: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = false
        isFocusableInTouchMode = false
        setOnClickListener {
            if (!isEnabled) return@setOnClickListener
            try {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            } catch (_: Throwable) {
            }
            setChecked(!checkedState, animate = true)
            onCheckedChangeListener?.invoke(checkedState)
        }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (isEnabled) {
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> animatePress(1f)
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> animatePress(0f)
            }
        }
        return super.onTouchEvent(event)
    }

    private fun animatePress(target: Float) {
        pressAnimator?.cancel()
        if (!isAttachedToWindow) {
            pressedFactor = target
            invalidate()
            return
        }
        pressAnimator = ValueAnimator.ofFloat(pressedFactor, target).apply {
            duration = if (target > 0.5f) 90L else 140L
            addUpdateListener {
                pressedFactor = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    var isChecked: Boolean
        get() = checkedState
        set(value) = setChecked(value, animate = false)

    fun setChecked(checked: Boolean, animate: Boolean) {
        checkedState = checked
        val target = if (checked) 1f else 0f
        animator?.cancel()
        if (!animate || !isAttachedToWindow) {
            progress = target
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 280L
            interpolator = OvershootInterpolator(1.32f)
            addUpdateListener { va ->
                progress = va.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(trackW, trackH)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val clamped = progress.coerceIn(0f, 1f)
        val offFade = 1f - clamped
        val alphaFactor = if (isEnabled) 1f else 0.52f

        val offBg = if (isEnabled) palette.cardBg else palette.switchDisabledOff
        val onBg = if (isEnabled) palette.primary else palette.switchDisabledOn
        trackPaint.color = argbEvaluator.evaluate(clamped, offBg, onBg) as Int
        val halfBorder = borderPaint.strokeWidth * 0.5f
        trackRect.set(halfBorder, halfBorder, w - halfBorder, h - halfBorder)
        val pillR = h * 0.5f
        canvas.drawRoundRect(trackRect, pillR, pillR, trackPaint)

        val borderA = (offFade * 225f * alphaFactor).toInt().coerceIn(0, 255)
        if (borderA > 4) {
            borderPaint.color = withAlpha(palette.divider, borderA)
            canvas.drawRoundRect(trackRect, pillR, pillR, borderPaint)
        }

        val cy = h * 0.5f
        val minCx = thumbInset + thumbRadius * 0.85f
        val maxCx = (w - thumbInset - thumbRadius * 0.85f).coerceAtLeast(minCx)
        val cx = (thumbInset + thumbRadius + progress * thumbTravel).coerceIn(minCx, maxCx)

        if (offFade > 0.02f) {
            railPaint.style = Paint.Style.FILL
            val startX = w - 18.2f * dp
            val step = 4.6f * dp
            for (i in 0 until 3) {

                val localFade = ((offFade - i * 0.10f) / 0.78f).coerceIn(0f, 1f)
                val dotA = (localFade * 175f * alphaFactor).toInt().coerceIn(0, 255)
                if (dotA > 6) {
                    railPaint.color = withAlpha(palette.textSecondary, dotA)
                    val dotR = (0.55f + 0.55f * localFade) * dp
                    canvas.drawCircle(startX + i * step, cy, dotR, railPaint)
                }
            }
        }

        if (clamped > 0.08f) {
            val stemFade = ((clamped - 0.08f) / 0.62f).coerceIn(0f, 1f)
            val stemA = (stemFade * 230f * alphaFactor).toInt().coerceIn(0, 255)
            if (stemA > 6) {
                val anchorX = 9.0f * dp
                val anchorR = (0.8f + 0.8f * stemFade) * dp
                railPaint.style = Paint.Style.FILL
                railPaint.color = withAlpha(palette.onPrimary, stemA)
                canvas.drawCircle(anchorX, cy, anchorR, railPaint)

                val lineStart = anchorX + 2.3f * dp
                val lineEnd = (cx - thumbRadius - 3.0f * dp)
                if (lineEnd > lineStart + 1.0f * dp) {
                    railPaint.style = Paint.Style.STROKE
                    railPaint.strokeWidth = 1.4f * dp
                    canvas.drawLine(lineStart, cy, lineEnd, cy, railPaint)
                }
            }
        }

        val kineticStretch = kotlin.math.sin(clamped * Math.PI).toFloat() * (3.0f * dp)
        val pressStretch = pressedFactor * (1.8f * dp)
        val rx = thumbRadius + (kineticStretch + pressStretch) * 0.5f
        val ry = thumbRadius - pressedFactor * (0.35f * dp)
        thumbRect.set(cx - rx, cy - ry, cx + rx, cy + ry)

        val offCenter = if (palette.isDark) 0xFF181B22.toInt() else Color.WHITE
        thumbFillPaint.color = argbEvaluator.evaluate(clamped, offCenter, palette.onPrimary) as Int
        thumbFillPaint.alpha = (255f * alphaFactor).toInt().coerceIn(90, 255)
        canvas.drawRoundRect(thumbRect, ry, ry, thumbFillPaint)

        val ringA = (offFade * 235f * alphaFactor).toInt().coerceIn(0, 255)
        if (ringA > 4) {
            val insetR = thumbRingPaint.strokeWidth * 0.5f
            thumbRect.inset(insetR, insetR)
            thumbRingPaint.color = withAlpha(palette.textPrimary, ringA)
            canvas.drawRoundRect(thumbRect, (ry - insetR).coerceAtLeast(1f), (ry - insetR).coerceAtLeast(1f), thumbRingPaint)
        }
    }
}

object MiuiIcons {

    fun createPlusMenuIcon(density: Float): Drawable =
        DotLineIcons.createDrawable(DotLineGlyph.SETTINGS, (24f * density).toInt(), Color.WHITE, strokeScale = 1.0f)

    @Suppress("unused")
    private fun _legacyPlusMenuPlaceholder(density: Float): Drawable = object : Drawable() {
        private val sizePx = (24f * density).toInt()
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.9f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        override fun getIntrinsicWidth(): Int = sizePx
        override fun getIntrinsicHeight(): Int = sizePx

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat().coerceAtLeast(sizePx.toFloat())
            val h = b.height().toFloat().coerceAtLeast(sizePx.toFloat())
            val cx = b.left + w / 2f
            val cy = b.top + h / 2f
            val r = minOf(w, h) * 0.36f

            val hex = Path()
            for (i in 0 until 6) {
                val angle = Math.toRadians((60 * i - 30).toDouble())
                val px = cx + (r * Math.cos(angle)).toFloat()
                val py = cy + (r * Math.sin(angle)).toFloat()
                if (i == 0) hex.moveTo(px, py) else hex.lineTo(px, py)
            }
            hex.close()
            canvas.drawPath(hex, strokePaint)

            val inner = r * 0.48f
            canvas.drawLine(cx - inner, cy - inner, cx + inner, cy + inner, strokePaint)
            canvas.drawLine(cx + inner, cy - inner, cx - inner, cy + inner, strokePaint)
            canvas.drawCircle(cx, cy, r * 0.22f, fillPaint)
        }

        override fun setAlpha(alpha: Int) {
            strokePaint.alpha = alpha
            fillPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            strokePaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    fun createHeaderBadge(density: Float, palette: MiuiPalette): Drawable = object : Drawable() {
        private val sizePx = (36f * density).toInt()
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.primary
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.onPrimary
            style = Paint.Style.STROKE
            strokeWidth = 2.0f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.onPrimary
            style = Paint.Style.FILL
        }
        private val rect = RectF()

        override fun getIntrinsicWidth(): Int = sizePx
        override fun getIntrinsicHeight(): Int = sizePx

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat().coerceAtLeast(sizePx.toFloat())
            val h = b.height().toFloat().coerceAtLeast(sizePx.toFloat())
            rect.set(b.left.toFloat(), b.top.toFloat(), b.left + w, b.top + h)
            val corner = minOf(w, h) * 0.30f
            canvas.drawRoundRect(rect, corner, corner, bgPaint)

            val cx = rect.centerX()
            val cy = rect.centerY()
            val r = minOf(w, h) * 0.28f
            val hex = Path()
            for (i in 0 until 6) {
                val angle = Math.toRadians((60 * i - 30).toDouble())
                val px = cx + (r * Math.cos(angle)).toFloat()
                val py = cy + (r * Math.sin(angle)).toFloat()
                if (i == 0) hex.moveTo(px, py) else hex.lineTo(px, py)
            }
            hex.close()
            canvas.drawPath(hex, strokePaint)
            val inner = r * 0.45f
            canvas.drawLine(cx - inner, cy - inner, cx + inner, cy + inner, strokePaint)
            canvas.drawLine(cx + inner, cy - inner, cx - inner, cy + inner, strokePaint)
            canvas.drawCircle(cx, cy, r * 0.22f, fillPaint)
        }

        override fun setAlpha(alpha: Int) {
            bgPaint.alpha = alpha
            strokePaint.alpha = alpha
            fillPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            bgPaint.colorFilter = colorFilter
            strokePaint.colorFilter = colorFilter
            fillPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}

object MiuiWidgets {

    fun roundedBg(fillColor: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radiusPx
            if (strokePx > 0 && strokeColor != 0) {
                setStroke(strokePx, strokeColor)
            }
        }
    }

    fun rippleRoundedBg(fillColor: Int, rippleColor: Int, radiusPx: Float): Drawable {
        val content = roundedBg(fillColor, radiusPx)
        val mask = roundedBg(Color.WHITE, radiusPx)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun makeSectionHeader(context: Context, title: String, palette: MiuiPalette, dpPx: (Int) -> Int): TextView {
        return TextView(context).apply {
            text = title
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.sectionHeader)
            setPadding(dpPx(14), dpPx(12), dpPx(14), dpPx(6))
        }
    }

    fun makeGroupCard(context: Context, palette: MiuiPalette, dpPx: (Int) -> Int): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(
                palette.cardBg,
                dpPx(16).toFloat(),
                strokeColor = palette.divider,
                strokePx = 1.coerceAtLeast(dpPx(1))
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dpPx(10)
            }
        }
    }

    fun makeInsetDivider(context: Context, palette: MiuiPalette, dpPx: (Int) -> Int): View {
        return View(context).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1.coerceAtLeast(dpPx(1) / 2)
            ).apply {
                marginStart = dpPx(16)
                marginEnd = dpPx(16)
            }
        }
    }

    fun makeChip(
        context: Context,
        label: String,
        selected: Boolean,
        palette: MiuiPalette,
        dpPx: (Int) -> Int,
        danger: Boolean = false,
        solidPrimary: Boolean = false,
        onClick: () -> Unit
    ): TextView {
        val bgColor = when {
            solidPrimary -> palette.primary
            danger -> palette.errorBg
            selected -> palette.primarySoftBg
            else -> palette.secondaryBtnBg
        }
        val txtColor = when {
            solidPrimary -> palette.onPrimary
            danger -> palette.errorText
            selected -> palette.primarySoftText
            else -> palette.secondaryBtnText
        }
        return TextView(context).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            if (selected || solidPrimary || danger) {
                setTypeface(Typeface.DEFAULT_BOLD)
            }
            setTextColor(txtColor)
            setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
            background = rippleRoundedBg(bgColor, palette.ripple, dpPx(10).toFloat())
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dpPx(6)
            }
            setOnClickListener { onClick() }
        }
    }

    fun makeBadge(
        context: Context,
        label: String,
        bgColor: Int,
        textColor: Int,
        dpPx: (Int) -> Int
    ): TextView {
        return TextView(context).apply {
            text = label
            textSize = 10.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(textColor)
            setPadding(dpPx(8), dpPx(3), dpPx(8), dpPx(3))
            background = roundedBg(bgColor, dpPx(8).toFloat())
        }
    }

    fun monetSheetBg(
        bitmap: Bitmap?,
        fallbackColor: Int,
        radiusPx: Float,
        strokeColor: Int = 0,
        strokePx: Float = 0f,
        patternSpec: com.example.dx.feature.globalBg.DotLinePatternRenderer.PatternSpec? = null,
        dp: Float = 3f
    ): Drawable = object : Drawable() {
        private val rect = RectF()
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (patternSpec != null) {
                com.example.dx.feature.globalBg.DotLinePatternRenderer.resolveCanvasColor(patternSpec)
            } else {
                fallbackColor
            }
        }
        private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val patternPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var patternTile: Bitmap? = null
        private var patternReady = false
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokePx
        }
        private var shader: BitmapShader? = null
        private val shaderMatrix = Matrix()

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            rect.set(bounds)
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled && bounds.width() > 0 && bounds.height() > 0) {
                val s = shader ?: BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
                    shader = it
                    bmpPaint.shader = it
                }
                val bw = bmp.width.toFloat().coerceAtLeast(1f)
                val bh = bmp.height.toFloat().coerceAtLeast(1f)
                val vw = bounds.width().toFloat()
                val vh = bounds.height().toFloat()
                val scale = maxOf(vw / bw, vh / bh)
                val dx = bounds.left + (vw - bw * scale) * 0.5f
                val dy = bounds.top + (vh - bh * scale) * 0.5f
                shaderMatrix.reset()
                shaderMatrix.setScale(scale, scale)
                shaderMatrix.postTranslate(dx, dy)
                s.setLocalMatrix(shaderMatrix)
            }
        }

        override fun draw(canvas: Canvas) {
            if (rect.isEmpty) return
            val bmp = bitmap
            if (bmp != null && !bmp.isRecycled && bmpPaint.shader != null) {
                canvas.drawRoundRect(rect, radiusPx, radiusPx, bmpPaint)
            } else {
                canvas.drawRoundRect(rect, radiusPx, radiusPx, fillPaint)
                if (patternSpec != null) {
                    if (!patternReady) {
                        patternReady = true
                        val built = com.example.dx.feature.globalBg.DotLinePatternRenderer.createTileShader(patternSpec, dp)
                        patternTile = built?.first
                        patternPaint.shader = built?.second
                    }
                    if (patternPaint.shader != null) {
                        canvas.drawRoundRect(rect, radiusPx, radiusPx, patternPaint)
                    }
                } else {
                    val lum = (Color.red(fallbackColor) * 77 + Color.green(fallbackColor) * 150 + Color.blue(fallbackColor) * 29) ushr 8
                    val isDarkCanvas = lum < 128
                    val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        style = Paint.Style.FILL
                        color = if (isDarkCanvas) 0x26FFFFFF else 0x22111827
                    }
                    val step = 56f
                    var y = rect.top + step * 0.5f
                    while (y < rect.bottom) {
                        var x = rect.left + step * 0.5f
                        while (x < rect.right) {
                            canvas.drawCircle(x, y, 2.2f, dotPaint)
                            x += step
                        }
                        y += step
                    }
                }
            }
            if (strokePx > 0f && strokeColor != 0) {
                val half = strokePx * 0.5f
                canvas.drawRoundRect(
                    rect.left + half,
                    rect.top + half,
                    rect.right - half,
                    rect.bottom - half,
                    radiusPx,
                    radiusPx,
                    strokePaint
                )
            }
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            bmpPaint.alpha = alpha
            strokePaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            bmpPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
