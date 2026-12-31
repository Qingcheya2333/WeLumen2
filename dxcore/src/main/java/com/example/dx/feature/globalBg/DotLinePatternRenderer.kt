package com.example.dx.feature.globalBg

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Shader
import com.example.dx.infra.DxConfig
import kotlin.math.roundToInt

object DotLinePatternRenderer {

    data class PatternSpec(
        val style: String,
        val scalePct: Int,
        val weightPct: Int,
        val opacityPct: Int,
        val saturationPct: Int,
        val tintPreset: String,
        val isNight: Boolean,
        val accentColor: Int,
        val canvasColor: Int,
        val densityDpiBucket: Int
    )

    data class PatternOption(val id: String, val label: String)

    val STYLE_OPTIONS: List<PatternOption> = listOf(
        PatternOption(DxConfig.PATTERN_DOT_GRID, "微点阵"),
        PatternOption(DxConfig.PATTERN_SQUARE_GRID, "建筑方格"),
        PatternOption(DxConfig.PATTERN_DIAGONAL, "斜线纹理"),
        PatternOption(DxConfig.PATTERN_CROSS_GRID, "十字星阵"),
        PatternOption(DxConfig.PATTERN_DOT_LINE, "点线交织"),
        PatternOption(DxConfig.PATTERN_ISOMETRIC, "菱形网格"),
        PatternOption(DxConfig.PATTERN_NONE, "纯净纯色")
    )

    val TINT_OPTIONS: List<PatternOption> = listOf(
        PatternOption(DxConfig.PATTERN_TINT_NEUTRAL, "中性灰"),
        PatternOption(DxConfig.PATTERN_TINT_ACCENT, "随主题色"),
        PatternOption(DxConfig.PATTERN_TINT_WARM, "暖纸琥珀"),
        PatternOption(DxConfig.PATTERN_TINT_COOL, "冷雾青蓝"),
        PatternOption(DxConfig.PATTERN_TINT_MINT, "青瓷薄荷"),
        PatternOption(DxConfig.PATTERN_TINT_ROSE, "石英柔粉")
    )

    fun styleDisplayName(style: String): String =
        STYLE_OPTIONS.firstOrNull { it.id == style }?.label ?: "微点阵"

    fun tintDisplayName(tint: String): String =
        TINT_OPTIONS.firstOrNull { it.id == tint }?.label ?: "中性灰"

    fun buildSpec(
        cfg: DxConfig?,
        scheme: MaterialMonetScheme?,
        isNight: Boolean,
        dp: Float
    ): PatternSpec {
        val style = when {
            cfg == null -> DxConfig.PATTERN_DOT_GRID
            !cfg.isDotLineCanvasGridEnabled() && cfg.getCanvasPatternStyle() == DxConfig.PATTERN_DOT_GRID ->
                DxConfig.PATTERN_NONE
            else -> cfg.getCanvasPatternStyle()
        }
        return PatternSpec(
            style = style,
            scalePct = cfg?.getCanvasPatternScalePct() ?: 100,
            weightPct = cfg?.getCanvasPatternWeightPct() ?: 100,
            opacityPct = cfg?.getCanvasPatternOpacityPct() ?: 55,
            saturationPct = cfg?.getCanvasPatternSaturationPct() ?: 0,
            tintPreset = cfg?.getCanvasPatternTintPreset() ?: DxConfig.PATTERN_TINT_NEUTRAL,
            isNight = isNight,
            accentColor = scheme?.primary ?: if (isNight) 0xFF94A3B8.toInt() else 0xFF14161B.toInt(),
            canvasColor = scheme?.canvasSurface ?: if (isNight) 0xFF0D0F13.toInt() else 0xFFF4F5F7.toInt(),
            densityDpiBucket = (dp * 10f).roundToInt()
        )
    }

    fun resolveCanvasColor(spec: PatternSpec): Int {
        val base = spec.canvasColor
        val sat = spec.saturationPct.coerceIn(0, 100) / 100f
        if (sat <= 0.01f || spec.tintPreset == DxConfig.PATTERN_TINT_NEUTRAL) return base
        val targetTint = resolveTintRgb(spec)

        val blend = sat * (if (spec.isNight) 0.16f else 0.12f)
        return blendRgb(base, targetTint, blend)
    }

    fun resolveInkColor(spec: PatternSpec): Int {
        val neutralRgb = if (spec.isNight) 0x94A3B8 else 0x64748B
        val sat = spec.saturationPct.coerceIn(0, 100) / 100f
        val tintedRgb = if (sat <= 0.01f || spec.tintPreset == DxConfig.PATTERN_TINT_NEUTRAL) {
            neutralRgb
        } else {
            blendRgb(neutralRgb, resolveTintRgb(spec), (sat * 0.90f).coerceIn(0f, 0.92f)) and 0x00FFFFFF
        }

        val op = spec.opacityPct.coerceIn(0, 100)
        val alpha = if (op == 0) 0 else ((op * 230) / 100).coerceIn(2, 230)
        return (alpha shl 24) or tintedRgb
    }

    private fun resolveTintRgb(spec: PatternSpec): Int = when (spec.tintPreset) {
        DxConfig.PATTERN_TINT_ACCENT -> spec.accentColor
        DxConfig.PATTERN_TINT_WARM -> if (spec.isNight) 0xFFD4A574.toInt() else 0xFFB8793A.toInt()
        DxConfig.PATTERN_TINT_COOL -> if (spec.isNight) 0xFF60A5FA.toInt() else 0xFF2563EB.toInt()
        DxConfig.PATTERN_TINT_MINT -> if (spec.isNight) 0xFF34D399.toInt() else 0xFF0D9488.toInt()
        DxConfig.PATTERN_TINT_ROSE -> if (spec.isNight) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
        else -> if (spec.isNight) 0xFF94A3B8.toInt() else 0xFF64748B.toInt()
    }

    private fun blendRgb(c0: Int, c1: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r = (Color.red(c0) + (Color.red(c1) - Color.red(c0)) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(c0) + (Color.green(c1) - Color.green(c0)) * t).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(c0) + (Color.blue(c1) - Color.blue(c0)) * t).roundToInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    fun createTileShader(spec: PatternSpec, dp: Float): Pair<Bitmap, BitmapShader>? {
        if (spec.style == DxConfig.PATTERN_NONE) return null

        val scale = spec.scalePct.coerceIn(35, 250) / 100f
        val weight = spec.weightPct.coerceIn(35, 250) / 100f
        val ink = resolveInkColor(spec)
        val softInk = ((Color.alpha(ink) * 48 / 100).coerceAtLeast(10) shl 24) or (ink and 0x00FFFFFF)

        val baseStepDp = when (spec.style) {
            DxConfig.PATTERN_SQUARE_GRID -> 22f
            DxConfig.PATTERN_DIAGONAL -> 16f
            DxConfig.PATTERN_CROSS_GRID -> 24f
            DxConfig.PATTERN_DOT_LINE -> 24f
            DxConfig.PATTERN_ISOMETRIC -> 26f
            else -> 18f
        }
        val stepPx = (baseStepDp * scale * dp).roundToInt().coerceIn(14, (96f * dp).roundToInt())
        val tileW = if (spec.style == DxConfig.PATTERN_ISOMETRIC) stepPx * 2 else stepPx
        val tileH = if (spec.style == DxConfig.PATTERN_ISOMETRIC) (stepPx * 1.2f).roundToInt().coerceAtLeast(16) else stepPx

        val tile = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
        val c = Canvas(tile)
        val strokeW = (0.95f * weight * dp).coerceAtLeast(1.0f)

        when (spec.style) {
            DxConfig.PATTERN_DOT_GRID -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = ink
                }
                val r = (1.35f * weight * dp).coerceAtLeast(1.2f)
                c.drawCircle(tileW * 0.5f, tileH * 0.5f, r, p)
            }

            DxConfig.PATTERN_SQUARE_GRID -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeW
                    color = softInk
                }
                val half = strokeW * 0.5f
                c.drawLine(0f, half, tileW.toFloat(), half, p)
                c.drawLine(half, 0f, half, tileH.toFloat(), p)

                val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = ink
                }
                c.drawCircle(half, half, (strokeW * 1.15f).coerceAtLeast(1.3f), dotP)
            }

            DxConfig.PATTERN_DIAGONAL -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeW
                    color = ink
                }
                val fw = tileW.toFloat()
                val fh = tileH.toFloat()

                c.drawLine(-fw * 0.5f, fh * 0.5f, fw * 0.5f, -fh * 0.5f, p)
                c.drawLine(0f, fh, fw, 0f, p)
                c.drawLine(fw * 0.5f, fh * 1.5f, fw * 1.5f, fh * 0.5f, p)
            }

            DxConfig.PATTERN_CROSS_GRID -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeW
                    strokeCap = Paint.Cap.ROUND
                    color = ink
                }
                val cx = tileW * 0.5f
                val cy = tileH * 0.5f
                val arm = (3.4f * weight * dp).coerceIn(2.5f * dp, tileW * 0.28f)
                c.drawLine(cx - arm, cy, cx + arm, cy, p)
                c.drawLine(cx, cy - arm, cx, cy + arm, p)
            }

            DxConfig.PATTERN_DOT_LINE -> {
                val dashP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = (strokeW * 0.85f).coerceAtLeast(1f)
                    color = softInk
                    pathEffect = DashPathEffect(floatArrayOf(2.8f * dp, 3.2f * dp), 0f)
                }
                val half = strokeW * 0.5f
                c.drawLine(0f, half, tileW.toFloat(), half, dashP)
                c.drawLine(half, 0f, half, tileH.toFloat(), dashP)
                val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = ink
                }
                val dotR = (1.55f * weight * dp).coerceAtLeast(1.5f)
                c.drawCircle(tileW * 0.5f, tileH * 0.5f, dotR, dotP)
            }

            DxConfig.PATTERN_ISOMETRIC -> {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeW
                    color = softInk
                }
                val fw = tileW.toFloat()
                val fh = tileH.toFloat()

                c.drawLine(0f, fh * 0.5f, fw * 0.5f, 0f, p)
                c.drawLine(fw * 0.5f, 0f, fw, fh * 0.5f, p)
                c.drawLine(fw, fh * 0.5f, fw * 0.5f, fh, p)
                c.drawLine(fw * 0.5f, fh, 0f, fh * 0.5f, p)
                val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = ink
                }
                val dotR = (1.25f * weight * dp).coerceAtLeast(1.3f)
                c.drawCircle(fw * 0.5f, 0f, dotR, dotP)
                c.drawCircle(fw * 0.5f, fh, dotR, dotP)
                c.drawCircle(0f, fh * 0.5f, dotR, dotP)
                c.drawCircle(fw, fh * 0.5f, dotR, dotP)
            }
        }

        val shader = BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        return tile to shader
    }
}
