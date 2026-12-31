package com.example.dx.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import android.view.animation.Interpolator
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

class DotLineNumberFlowView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    companion object {

        private val NF_CURVE = floatArrayOf(
            0f, .005f, .019f, .039f, .066f, .096f, .129f, .165f, .202f, .24f, .278f, .316f, .354f,
            .39f, .426f, .461f, .494f, .526f, .557f, .586f, .614f, .64f, .665f, .689f, .711f, .731f,
            .751f, .769f, .786f, .802f, .817f, .831f, .844f, .856f, .867f, .877f, .887f, .896f, .904f,
            .912f, .919f, .925f, .931f, .937f, .942f, .947f, .951f, .955f, .959f, .962f, .965f, .968f,
            .971f, .973f, .976f, .978f, .98f, .981f, .983f, .984f, .986f, .987f, .988f, .989f, .99f,
            .991f, .992f, .992f, .993f, .994f, .994f, .995f, .995f, .996f, .996f, .9963f, .9967f,
            .9969f, .9972f, .9975f, .9977f, .9979f, .9981f, .9982f, .9984f, .9985f, .9987f, .9988f,
            .9989f, 1f
        )

        private val NUMBER_FLOW_INTERPOLATOR = Interpolator { x ->
            val clamped = x.coerceIn(0f, 1f)
            val scaled = clamped * (NF_CURVE.size - 1)
            val idx = scaled.toInt().coerceIn(0, NF_CURVE.size - 2)
            val frac = scaled - idx
            NF_CURVE[idx] + (NF_CURVE[idx + 1] - NF_CURVE[idx]) * frac
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 19f * sp
        typeface = Typeface.DEFAULT_BOLD
        color = 0xFF14161A.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val probePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var baseTextSizeSp: Float = 19f
    private var minTextSizeSp: Float = 11.5f
    private var maxAutoFitWidthPx: Float = 0f
    private var baseColor: Int = 0xFF14161A.toInt()
    private var alignEnd: Boolean = false

    private var fromDisplay: String = "0"
    private var targetDisplay: String = "0"
    private var fromNumeric: Double? = 0.0
    private var targetNumeric: Double? = 0.0
    private var progress: Float = 1f
    private var animator: ValueAnimator? = null
    private var prefixText: String = ""
    private var suffixText: String = ""
    private var targetInt: Int = 0

    fun configure(
        textSizeSp: Float,
        textColor: Int,
        bold: Boolean = true,
        prefix: String = "",
        suffix: String = "",
        maxWidthPx: Float = 0f,
        minSizeSp: Float = 11.5f,
        alignRight: Boolean = false
    ) {
        baseTextSizeSp = textSizeSp
        minTextSizeSp = minSizeSp
        maxAutoFitWidthPx = maxWidthPx
        baseColor = textColor
        alignEnd = alignRight
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSizeSp, resources.displayMetrics)
        paint.color = textColor
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        prefixText = prefix
        suffixText = suffix
        applyAutoFitTextSize(composeFullText(targetDisplay))
        requestLayout()
        invalidate()
    }

    fun setTextColor(color: Int) {
        if (baseColor == color) return
        baseColor = color
        paint.color = color
        invalidate()
    }

    fun setNumber(value: Int, animate: Boolean = true, rollFromZero: Boolean = false) {
        val nextStr = value.toString()
        val prevStr = if (rollFromZero) (value - 3).coerceAtLeast(0).toString() else targetDisplay
        if (nextStr == targetDisplay && !rollFromZero && progress >= 1f) return
        targetInt = value
        fromDisplay = prevStr
        targetDisplay = nextStr
        fromNumeric = prevStr.toDoubleOrNull()
        targetNumeric = value.toDouble()
        startTransition(animate && fromDisplay != targetDisplay)
    }

    fun setFormattedText(
        formatted: String,
        animate: Boolean = true,
        spinOnFirstLoad: Boolean = false
    ) {
        val clean = formatted.ifBlank { "--" }
        val isSame = (clean == targetDisplay)
        if (isSame && !spinOnFirstLoad && progress >= 1f) return

        val nextNum = extractNumericValue(clean)
        val prevStr = if (spinOnFirstLoad && nextNum != null) {

            clean.replace(Regex("[0-9]"), "0")
        } else {
            targetDisplay
        }
        fromDisplay = prevStr
        targetDisplay = clean
        fromNumeric = extractNumericValue(prevStr)
        targetNumeric = nextNum
        applyAutoFitTextSize(composeFullText(clean))
        startTransition(animate && fromDisplay != targetDisplay)
    }

    private fun composeFullText(core: String): String =
        if (prefixText.isEmpty() && suffixText.isEmpty()) core else "$prefixText$core$suffixText"

    private fun extractNumericValue(text: String): Double? {
        val stripped = text.replace(",", "").replace(" ", "")
        val m = Regex("-?\\d+(?:\\.\\d+)?").find(stripped) ?: return null
        return m.value.toDoubleOrNull()
    }

    private fun applyAutoFitTextSize(sample: String) {
        if (maxAutoFitWidthPx <= 0f) {
            paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, baseTextSizeSp, resources.displayMetrics)
            return
        }
        var sz = baseTextSizeSp
        probePaint.set(paint)
        while (sz > minTextSizeSp) {
            probePaint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sz, resources.displayMetrics)
            if (measureTokenStringWidth(sample, probePaint) <= maxAutoFitWidthPx) break
            sz -= 0.8f
        }
        paint.textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sz, resources.displayMetrics)
    }

    private fun startTransition(doAnimate: Boolean) {
        animator?.cancel()
        if (!doAnimate) {
            progress = 1f
            requestLayout()
            invalidate()
            return
        }
        progress = 0f
        requestLayout()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 680L
            interpolator = NUMBER_FLOW_INTERPOLATOR
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun digitWidth(p: Paint = paint): Float =
        max(p.measureText("0"), p.measureText("8")) + 0.35f * dp

    private fun charAdvance(ch: Char, p: Paint = paint): Float =
        if (ch.isDigit()) digitWidth(p) else p.measureText(ch.toString())

    private fun measureTokenStringWidth(str: String, p: Paint = paint): Float {
        var w = 0f
        for (i in str.indices) {
            w += charAdvance(str[i], p)
        }
        return w
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = paint.fontMetrics
        val lineH = ceil((fm.descent - fm.ascent).toDouble()).toInt() + (4f * dp).toInt()
        val wTarget = measureTokenStringWidth(composeFullText(targetDisplay))
        val wFrom = measureTokenStringWidth(composeFullText(fromDisplay))
        val wCur = wFrom + (wTarget - wFrom) * progress.coerceIn(0f, 1f)
        val totalW = ceil((max(wCur, wTarget) + 2f * dp).toDouble()).toInt()
        setMeasuredDimension(
            resolveSize(totalW, widthMeasureSpec),
            resolveSize(lineH, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val fm = paint.fontMetrics
        val lineH = (fm.descent - fm.ascent).coerceAtLeast(1f)
        val baseline = height / 2f - (fm.ascent + fm.descent) / 2f
        val baseAlpha = Color.alpha(baseColor)

        val fullTarget = composeFullText(targetDisplay)
        val fullFrom = composeFullText(fromDisplay)
        val drawW = measureTokenStringWidth(fullTarget)
        var cursorX = if (alignEnd) (width - drawW - dp).coerceAtLeast(0f) else dp

        val trend = when {
            fromNumeric != null && targetNumeric != null && abs(targetNumeric!! - fromNumeric!!) > 1e-6 ->
                if (targetNumeric!! >= fromNumeric!!) 1f else -1f
            else -> 1f
        }

        val lenDiff = fullTarget.length - fullFrom.length
        val baseRgb = baseColor and 0x00FFFFFF

        canvas.save()
        canvas.clipRect(0f, 0f, width.toFloat(), height.toFloat())

        for (i in fullTarget.indices) {
            val toCh = fullTarget[i]
            val adv = charAdvance(toCh)
            val cx = cursorX + adv * 0.5f
            val fromIdx = i - lenDiff
            val fromCh = if (fromIdx in fullFrom.indices) fullFrom[fromIdx] else null

            if (progress >= 0.998f || (fromCh != null && fromCh == toCh)) {
                paint.color = (baseAlpha shl 24) or baseRgb
                canvas.drawText(toCh.toString(), cx, baseline, paint)
            } else if (toCh.isDigit()) {
                val fromDigit = if (fromCh != null && fromCh.isDigit()) fromCh - '0' else ((toCh - '0' + 7) % 10)
                val toDigit = toCh - '0'

                val rawDelta = if (trend >= 0f) {
                    (toDigit - fromDigit + 10) % 10
                } else {
                    -((fromDigit - toDigit + 10) % 10)
                }
                val steps = if (rawDelta == 0) (if (trend >= 0f) 1 else -1) else rawDelta

                val colFromRight = (fullTarget.length - 1 - i).coerceAtMost(6)
                val stagger = colFromRight * 0.032f
                val localT = ((progress - stagger) / (1f - stagger).coerceAtLeast(0.35f)).coerceIn(0f, 1f)

                val wheelPos = fromDigit + steps * localT
                val floorStep = kotlin.math.floor(wheelPos.toDouble()).toInt()
                val frac = wheelPos - floorStep
                val curD = ((floorStep % 10) + 10) % 10
                val nextD = (curD + 1) % 10

                val a1 = ((1f - frac) * (1f - frac * 0.35f) * baseAlpha).toInt().coerceIn(0, baseAlpha)
                val a2 = (frac * (0.65f + 0.35f * frac) * baseAlpha).toInt().coerceIn(0, baseAlpha)

                val y1 = baseline - frac * lineH
                val y2 = baseline + (1f - frac) * lineH

                if (a1 > 2) {
                    paint.color = (a1 shl 24) or baseRgb
                    canvas.drawText(curD.toString(), cx, y1, paint)
                }
                if (a2 > 2) {
                    paint.color = (a2 shl 24) or baseRgb
                    canvas.drawText(nextD.toString(), cx, y2, paint)
                }
            } else {

                val localT = min(1f, progress * 1.45f)
                val shift = (1f - localT) * lineH * 0.28f * trend
                if (fromCh != null && localT < 0.99f) {
                    val aOld = ((1f - localT) * baseAlpha).toInt().coerceIn(0, baseAlpha)
                    paint.color = (aOld shl 24) or baseRgb
                    canvas.drawText(fromCh.toString(), cx, baseline - localT * lineH * 0.28f * trend, paint)
                }
                val aNew = (localT * baseAlpha).toInt().coerceIn(0, baseAlpha)
                paint.color = (aNew shl 24) or baseRgb
                canvas.drawText(toCh.toString(), cx, baseline + shift, paint)
            }
            cursorX += adv
        }
        paint.color = baseColor
        canvas.restore()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }
}
