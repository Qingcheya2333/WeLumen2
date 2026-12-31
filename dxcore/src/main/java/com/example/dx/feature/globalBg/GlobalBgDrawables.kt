package com.example.dx.feature.globalBg

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.Typeface
import android.view.ViewOutlineProvider
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.RelativeLayout
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min

private const val TAG = "GlobalBg"

internal class ChatTransitionMaskView(
    context: Context
) : View(context) {
    private val dp = resources.displayMetrics.density
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val edgeShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val srcRect = Rect()
    private val dstRectF = RectF()
    private val clipPath = Path()
    private val curRectF = RectF()
    private val targetRect = Rect()
    private var snapshot: Bitmap? = null
    private var style: String = DxConfig.CHAT_ANIM_WIPE_RTL
    private var targetRadius: Float = 0f
    private var progress: Float = 0f
    private var lastShadowLeft = Float.NaN

    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        alpha = 0f
        visibility = View.INVISIBLE
    }

    fun bind(
        bmp: Bitmap,
        animStyle: String,
        cardRect: Rect,
        cardRadius: Float,
        initialProgress: Float = 1f
    ) {
        val old = snapshot
        if (old != null && old !== bmp && !old.isRecycled) {
            try { old.recycle() } catch (_: Throwable) {}
        }
        snapshot = bmp
        style = animStyle
        targetRect.set(cardRect)
        targetRadius = cardRadius
        srcRect.set(0, 0, bmp.width, bmp.height)
        progress = initialProgress.coerceIn(0f, 1f)
        lastShadowLeft = Float.NaN
        alpha = 1f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                if (PrivacyBlurEngine.isActive()) {
                    val rPx = (18f * dp).coerceIn(18f, 72f)
                    setRenderEffect(RenderEffect.createBlurEffect(rPx, rPx, Shader.TileMode.CLAMP))
                } else {
                    setRenderEffect(null)
                }
            } catch (_: Throwable) {
            }
        }
        if (visibility != View.VISIBLE) visibility = View.VISIBLE
        invalidate()
    }

    fun setProgress(p: Float) {
        progress = p.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = snapshot ?: return
        if (bmp.isRecycled || width <= 0 || height <= 0 || alpha <= 0.001f) return
        val w = width.toFloat()
        val h = height.toFloat()
        dstRectF.set(0f, 0f, w, h)
        val p = progress
        if (style == DxConfig.CHAT_ANIM_WIPE_RTL) {
            val left = (1f - p) * w
            if (left > 1f && left < w - 1f) {
                val shadowW = 14f * dp
                val sLeft = (left - shadowW).coerceAtLeast(0f)
                if (lastShadowLeft != left) {
                    lastShadowLeft = left
                    edgeShadowPaint.shader = LinearGradient(
                        sLeft, 0f, left, 0f,
                        0x00000000, 0x30000000, Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRect(sLeft, 0f, left, h, edgeShadowPaint)
            }
            canvas.save()
            canvas.clipRect(left, 0f, w, h)
            bmpPaint.alpha = 255
            canvas.drawBitmap(bmp, srcRect, dstRectF, bmpPaint)
            canvas.restore()
        } else {
            val l = targetRect.left + (0f - targetRect.left) * p
            val t = targetRect.top + (0f - targetRect.top) * p
            val r = targetRect.right + (w - targetRect.right) * p
            val b = targetRect.bottom + (h - targetRect.bottom) * p
            val rad = targetRadius * (1f - p)
            curRectF.set(l, t, r, b)
            clipPath.reset()
            clipPath.addRoundRect(curRectF, rad, rad, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(clipPath)
            bmpPaint.alpha = if (p < 0.16f) ((p / 0.16f) * 255f).toInt().coerceIn(0, 255) else 255
            canvas.drawBitmap(bmp, srcRect, dstRectF, bmpPaint)
            canvas.restore()
        }
    }

    fun clearAndHide(keepInDisplayList: Boolean = false) {
        releaseBitmap()
        progress = 0f
        lastShadowLeft = Float.NaN
        alpha = 0f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                setRenderEffect(null)
            } catch (_: Throwable) {
            }
        }
        visibility = if (keepInDisplayList) View.VISIBLE else View.INVISIBLE
        invalidate()
    }

    fun releaseBitmap() {
        val bmp = snapshot
        snapshot = null
        if (bmp != null) {
            try {
                if (!bmp.isRecycled) bmp.recycle()
            } catch (_: Throwable) {
            }
        }
    }
}

internal const val LIQUID_GLASS_CARD_AGSL = """
    uniform shader wallpaper;
    uniform float4 uRect;
    uniform float2 uWinOffset;
    uniform float2 uScreenSize;
    uniform float2 uBmpSize;
    uniform float uRadius;
    uniform float uRimWidth;
    uniform float uDp;
    uniform float uVeilAlpha;
    uniform float uIsNight;

    float sdRoundedBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
    }

    float2 sdNormal(float2 p, float2 b, float r) {
        float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
        float2 q = abs(p) - b + float2(r);
        if (q.x > 0.0 && q.y > 0.0) {
            return normalize(q) * s;
        }
        return (q.x > q.y) ? float2(s.x, 0.0) : float2(0.0, s.y);
    }

    half3 sampleBackdrop(float2 winCoord) {
        float sc = max(uScreenSize.x / uBmpSize.x, uScreenSize.y / uBmpSize.y);
        float2 offset = (uScreenSize - uBmpSize * sc) * 0.5;
        float2 bmpCoord = clamp((winCoord - offset) / sc, float2(0.5), uBmpSize - float2(0.5));
        half3 col = wallpaper.eval(bmpCoord).rgb;
        half3 veilCol = (uIsNight > 0.5) ? half3(0.039, 0.047, 0.063) : half3(1.0, 1.0, 1.0);
        return mix(col, veilCol, half(uVeilAlpha));
    }

    half4 main(float2 fragCoord) {
        float2 center = (uRect.xy + uRect.zw) * 0.5;
        float2 halfSize = (uRect.zw - uRect.xy) * 0.5;
        float2 p = fragCoord - center;

        float sd = sdRoundedBox(p, halfSize, uRadius);

        // Soft floating ambient lift shadow outside the crystal glass capsule
        float sdSh = sdRoundedBox(p - float2(0.0, 1.5 * uDp), halfSize, uRadius);
        float shAlpha = (1.0 - smoothstep(0.0, 3.8 * uDp, max(sdSh, 0.0)))
            * ((uIsNight > 0.5) ? 0.24 : 0.13);
        if (sd > 1.0) {
            return half4(0.0, 0.0, 0.0, half(shAlpha));
        }

        float distIn = max(-sd, 0.0);
        float2 n = sdNormal(p, halfSize, uRadius);

        // Curved liquid bevel profile: 0 in crystal-clear center, 1 right at the curved glass rim
        float edgeT = clamp(1.0 - distIn / uRimWidth, 0.0, 1.0);
        float bend = edgeT * edgeT * (1.35 - 0.35 * edgeT);
        float maxDisp = 18.0 * uDp;
        float2 disp = -n * (bend * maxDisp);

        // Physical chromatic dispersion (RGB split along the refracting curved rim)
        float2 winPos = fragCoord + uWinOffset;
        half rCh = sampleBackdrop(winPos + disp * 0.84).r;
        half gCh = sampleBackdrop(winPos + disp * 1.00).g;
        half bCh = sampleBackdrop(winPos + disp * 1.18).b;
        half3 refracted = half3(rCh, gCh, bCh);

        // Ultra-clear Liquid Glass body tint (crystal-transparent interior, zero milky frost!)
        float normY = clamp((fragCoord.y - uRect.y) / max(uRect.w - uRect.y, 1.0), 0.0, 1.0);
        half3 glassColor;
        if (uIsNight > 0.5) {
            half3 darkTint = half3(0.08, 0.10, 0.15);
            glassColor = mix(refracted, darkTint, half(0.20));
            // Delicate curved top sheen
            float topSheen = (1.0 - smoothstep(0.0, 0.28, normY)) * 0.09;
            glassColor += half3(1.0) * half(topSheen);
        } else {
            // Crystal-clear ~13% glass tint so wallpaper shines vividly through like real clear glass
            half3 clearTint = half3(0.98, 0.99, 1.0);
            glassColor = mix(refracted, clearTint, half(0.13));
            // Subtle optical top meniscus highlight + delicate bottom internal bounce
            float topGloss = (1.0 - smoothstep(0.0, 0.26, normY)) * 0.14;
            float botBounce = smoothstep(0.78, 1.0, normY) * 0.07;
            glassColor = mix(glassColor, half3(1.0), half(topGloss + botBounce));
        }

        // Dual-angle Fresnel specular rim (signature iOS 26 Liquid Glass edge gleam)
        float2 L1 = normalize(float2(-0.62, -0.78));
        float2 L2 = normalize(float2(0.55, 0.83));
        float spec1 = pow(max(dot(n, L1), 0.0), 1.7);
        float spec2 = pow(max(dot(n, L2), 0.0), 2.3) * 0.72;
        float dirSpec = clamp(spec1 + spec2, 0.0, 1.0);

        // Razor-crisp bright outer Fresnel edge + soft inner curved caustic band
        float rimLine = smoothstep(2.1 * uDp, 0.0, distIn);
        float innerCaustic = smoothstep(uRimWidth * 0.45, 0.0, distIn) * dirSpec * 0.22;
        float rimStrength = rimLine * ((uIsNight > 0.5) ? (0.16 + 0.46 * dirSpec) : (0.34 + 0.62 * dirSpec));
        // Subtle dark micro-hairline on outer 0.8dp edge in Light mode so crystal glass pops even over bright sky
        float outerHairline = (uIsNight > 0.5) ? 0.0 : smoothstep(1.1 * uDp, 0.0, distIn) * (1.0 - dirSpec) * 0.16;

        glassColor = mix(glassColor, half3(1.0, 1.0, 1.0), half(clamp(rimStrength + innerCaustic, 0.0, 0.92)));
        glassColor *= half(1.0 - outerHairline);

        // Smooth anti-aliased composite over floating shadow
        float aa = smoothstep(0.85, -0.85, sd);
        half3 outRgb = glassColor * half(aa);
        half outA = half(aa + shAlpha * (1.0 - aa));
        return half4(outRgb, outA);
    }
"""

internal object NullBgSentinel

internal class TransparentSentinelDrawable(private val lockedColor: Int = Color.TRANSPARENT) : ColorDrawable(lockedColor) {
    override fun setColor(color: Int) {
        super.setColor(lockedColor)
    }

    override fun setAlpha(alpha: Int) {
        super.setAlpha(Color.alpha(lockedColor))
    }

    override fun mutate(): Drawable = this
}
internal class FrostedCommentDrawable(color: Int, radiusPx: Float) : GradientDrawable() {
    init {
        setColor(color)
        cornerRadius = radiusPx
    }
}

internal class ConversationGlassCardDrawable(
    host: View,
    private var isNight: Boolean,
    private var darkCardTheme: Boolean,
    private val dp: Float,
    initialCardColor: Int = 0xFF1E1E1E.toInt()
) : Drawable() {
    private val hostRef = WeakReference(host)
    private val loc = IntArray(2)
    private val cardRect = RectF()
    private val cardPath = Path()
    private var radiusPx = 22f * dp
    private val rimWidthPx = 18f * dp

    private var agslShader: RuntimeShader? = null
    private var boundWallpaper: Bitmap? = null
    private val agslPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val darkCardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = initialCardColor
    }
    private val darkCardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.0f * dp
    }

    private val fallbackFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fallbackRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * dp
    }

    private var isPinned: Boolean = false
    private var hasBottomRightIcon: Boolean = false
    private var marginXPct: Int = 6
    private var gapYPct: Int = 5
    private var radiusMode: Int = 1
    private var globalRadiusDp: Int = 18
    private val starPath = Path()
    private val starFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        pathEffect = CornerPathEffect(1.35f * dp)
    }
    private val starStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.75f * dp
        pathEffect = CornerPathEffect(1.35f * dp)
    }
    private var starShaderKey: Long = 0L

    var lastWindowY: Int = Int.MIN_VALUE

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                agslShader = RuntimeShader(LIQUID_GLASS_CARD_AGSL)
                agslPaint.shader = agslShader
            } catch (t: Throwable) {
                DxLog.w(TAG, "LiquidGlass RuntimeShader init failed: ${t.message}")
            }
        }
        syncFallbackPaints()
    }

    fun updateTheme(night: Boolean, darkCard: Boolean, cardColor: Int = 0xFF1E1E1E.toInt()): Boolean {
        if (isNight == night && darkCardTheme == darkCard && darkCardFill.color == cardColor) return false
        val modeChanged = darkCardTheme != darkCard
        isNight = night
        darkCardTheme = darkCard
        darkCardFill.color = cardColor
        starShaderKey = 0L
        syncFallbackPaints()
        if (modeChanged && !bounds.isEmpty) {
            updateCardRect(bounds)
        }
        return true
    }

    fun updateLayoutConfig(marginX: Int, gapY: Int, radiusStyle: Int, cardRadiusDp: Int = GlobalBgFeature.cachedGlobalCardRadiusDp): Boolean {
        val mx = marginX.coerceIn(0, 18)
        val gy = gapY.coerceIn(0, 16)
        val rm = radiusStyle.coerceIn(0, 2)
        val cr = cardRadiusDp.coerceIn(0, 36)
        if (marginXPct == mx && gapYPct == gy && radiusMode == rm && globalRadiusDp == cr) return false
        marginXPct = mx
        gapYPct = gy
        radiusMode = rm
        globalRadiusDp = cr
        if (!bounds.isEmpty) {
            updateCardRect(bounds)
        }
        return true
    }

    fun updatePinnedState(pinned: Boolean, hasRightIcon: Boolean): Boolean {
        if (isPinned == pinned && hasBottomRightIcon == hasRightIcon) return false
        isPinned = pinned
        hasBottomRightIcon = hasRightIcon
        return true
    }

    fun isDarkCardMode(): Boolean = darkCardTheme

    private fun syncFallbackPaints() {
        fallbackFill.color = if (isNight) 0x38141820 else 0x26FFFFFF
        fallbackRim.color = if (isNight) 0x55FFFFFF else 0xCCFFFFFF.toInt()
    }

    private fun updateCardRect(b: Rect) {
        val w = b.width().toFloat()

        val padX = w * (marginXPct / 100f)
        val padY = w * (0.006f + gapYPct * 0.0024f)
        cardRect.set(
            b.left + padX,
            b.top + padY,
            (b.right - padX).coerceAtLeast(b.left + padX + 1f),
            (b.bottom - padY).coerceAtLeast(b.top + padY + 1f)
        )
        val cardH = cardRect.height().coerceAtLeast(0f)

        val uiScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.82f, 1.20f)
        radiusPx = min(globalRadiusDp * dp * uiScale, cardH * 0.48f)
        cardPath.reset()
        cardPath.addRoundRect(cardRect, radiusPx, radiusPx, Path.Direction.CW)
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        updateCardRect(bounds)
    }

    private fun drawPinnedStarBadge(canvas: Canvas) {
        if (!isPinned || cardRect.width() < 120f * dp || cardRect.height() < 40f * dp) return
        val starScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.85f, 1.18f)
        val outerR = 7.4f * dp * starScale
        val innerR = outerR * 0.45f

        val rightOffset = if (hasBottomRightIcon) 38f * dp else 20.5f * dp
        val cx = cardRect.right - rightOffset
        val cy = cardRect.top + cardRect.height() * 0.67f

        val key = ((if (isNight) 1L else 0L) shl 32) or (outerR.toBits().toLong() and 0xFFFFFFFFL)
        if (starShaderKey != key) {
            starShaderKey = key
            starPath.reset()
            for (i in 0 until 10) {
                val r = if (i % 2 == 0) outerR else innerR
                val ang = Math.toRadians(-90.0 + i * 36.0)
                val px = (r * kotlin.math.cos(ang)).toFloat()
                val py = (r * kotlin.math.sin(ang)).toFloat()
                if (i == 0) starPath.moveTo(px, py) else starPath.lineTo(px, py)
            }
            starPath.close()
            val topCol = if (isNight) 0xFFFFE175.toInt() else 0xFFFFD859.toInt()
            val botCol = if (isNight) 0xFFF5B223.toInt() else 0xFFEEA114.toInt()
            starFillPaint.shader = LinearGradient(
                -outerR, -outerR, outerR, outerR,
                topCol, botCol, Shader.TileMode.CLAMP
            )
            starStrokePaint.color = if (isNight) 0x44FFF4C4.toInt() else 0x55C67C00.toInt()
        }

        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(-14f)
        canvas.drawPath(starPath, starFillPaint)
        canvas.drawPath(starPath, starStrokePaint)
        canvas.restore()
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty || cardRect.isEmpty) return

        if (darkCardTheme) {
            val opPct = GlobalBgFeature.cachedCardOpacityPct.coerceIn(0, 100)
            val strokeLvl = GlobalBgFeature.cachedDotLineStrokeLevel
            val fillAlpha = (opPct * 255 / 100).coerceIn(0, 255)
            if (fillAlpha > 0) {
                darkCardFill.alpha = fillAlpha
                canvas.drawRoundRect(cardRect, radiusPx, radiusPx, darkCardFill)
            }
            val strokeDp = when (strokeLvl) {
                0 -> 0.5f
                2 -> 1.35f
                else -> 0.95f
            }
            val strokeAlpha = when (strokeLvl) {
                0 -> if (isNight) 0x26 else 0x2E
                2 -> if (isNight) 0xA8 else 0xC8
                else -> if (isNight) 0x62 else 0x80
            }
            val borderRgb = if (isNight) 0x3A4252 else 0xCBD3DF
            darkCardStroke.strokeWidth = strokeDp * dp
            darkCardStroke.color = (strokeAlpha shl 24) or borderRgb
            canvas.drawRoundRect(cardRect, radiusPx, radiusPx, darkCardStroke)
            drawPinnedStarBadge(canvas)
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val shader = agslShader
            val pack = GlobalBgFeature.currentPack
            val bmp = pack?.bitmap
            val host = hostRef.get()
            if (shader != null && bmp != null && !bmp.isRecycled && host != null) {
                val root = host.rootView
                val rw = root?.width ?: 0
                val rh = root?.height ?: 0
                if (rw > 0 && rh > 0) {
                    if (boundWallpaper !== bmp) {
                        boundWallpaper = bmp
                        shader.setInputShader(
                            "wallpaper",
                            BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        )
                    }
                    host.getLocationInWindow(loc)
                    lastWindowY = loc[1]
                    val veilPct = (GlobalBgFeature.lastConfig?.getGlobalBgVeilPercent() ?: 35).coerceIn(0, 85)
                    shader.setFloatUniform("uRect", cardRect.left, cardRect.top, cardRect.right, cardRect.bottom)
                    shader.setFloatUniform("uWinOffset", loc[0].toFloat(), loc[1].toFloat())
                    shader.setFloatUniform("uScreenSize", rw.toFloat(), rh.toFloat())
                    shader.setFloatUniform("uBmpSize", bmp.width.toFloat(), bmp.height.toFloat())
                    shader.setFloatUniform("uRadius", radiusPx)
                    shader.setFloatUniform("uRimWidth", rimWidthPx)
                    shader.setFloatUniform("uDp", dp)
                    shader.setFloatUniform("uVeilAlpha", (veilPct * 255 / 100).coerceIn(0, 220) / 255f)
                    shader.setFloatUniform("uIsNight", if (isNight) 1f else 0f)
                    canvas.drawRect(bounds, agslPaint)
                    drawPinnedStarBadge(canvas)
                    return
                }
            }
        }

        canvas.drawRoundRect(cardRect, radiusPx, radiusPx, fallbackFill)
        canvas.drawRoundRect(cardRect, radiusPx, radiusPx, fallbackRim)
        drawPinnedStarBadge(canvas)
    }

    override fun setAlpha(alpha: Int) {
        agslPaint.alpha = alpha
        darkCardFill.alpha = alpha
        fallbackFill.alpha = alpha
        fallbackRim.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        agslPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal class MaterialListCardDrawable(
    fillColor: Int,
    private val dp: Float,
    private var sideMarginRatio: Float = 0.0409f,
    private val padYDp: Float = 3.5f,
    private var radiusDp: Float = 18f
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.95f * dp
    }
    private val rect = RectF()
    private var radiusPx = radiusDp * dp

    fun updateColor(newColor: Int, newRadiusDp: Float = radiusDp, newMarginRatio: Float = sideMarginRatio): Boolean {
        val wantR = newRadiusDp * dp
        val marginChanged = kotlin.math.abs(sideMarginRatio - newMarginRatio) > 0.001f
        if (paint.color == newColor && kotlin.math.abs(radiusPx - wantR) < 0.5f && !marginChanged) return false
        paint.color = newColor
        radiusDp = newRadiusDp
        sideMarginRatio = newMarginRatio
        if (!bounds.isEmpty) {
            val w = bounds.width().toFloat()
            val padX = if (sideMarginRatio > 0f) w * sideMarginRatio else 0f
            val padY = padYDp * dp
            rect.set(
                bounds.left + padX,
                bounds.top + padY,
                (bounds.right - padX).coerceAtLeast(bounds.left + padX + 1f),
                (bounds.bottom - padY).coerceAtLeast(bounds.top + padY + 1f)
            )
            radiusPx = min(radiusDp * dp, rect.height() * 0.45f)
        } else {
            radiusPx = wantR
        }
        return true
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val w = bounds.width().toFloat()
        val padX = if (sideMarginRatio > 0f) w * sideMarginRatio else 0f
        val padY = padYDp * dp
        rect.set(
            bounds.left + padX,
            bounds.top + padY,
            (bounds.right - padX).coerceAtLeast(bounds.left + padX + 1f),
            (bounds.bottom - padY).coerceAtLeast(bounds.top + padY + 1f)
        )
        radiusPx = min(radiusDp * dp, rect.height() * 0.45f)
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty || rect.isEmpty) return
        val opPct = GlobalBgFeature.cachedCardOpacityPct.coerceIn(0, 100)
        val strokeLvl = GlobalBgFeature.cachedDotLineStrokeLevel
        val lum = (Color.red(paint.color) * 77 + Color.green(paint.color) * 150 + Color.blue(paint.color) * 29) ushr 8
        val isDarkCard = lum < 128
        val fillAlpha = (opPct * 255 / 100).coerceIn(0, 255)
        if (fillAlpha > 0) {
            paint.alpha = fillAlpha
            canvas.drawRoundRect(rect, radiusPx, radiusPx, paint)
        }
        val strokeDp = when (strokeLvl) {
            0 -> 0.5f
            2 -> 1.35f
            else -> 0.95f
        }
        val strokeAlpha = when (strokeLvl) {
            0 -> if (isDarkCard) 0x26 else 0x2E
            2 -> if (isDarkCard) 0xA8 else 0xC8
            else -> if (isDarkCard) 0x62 else 0x80
        }
        strokePaint.strokeWidth = strokeDp * dp
        strokePaint.color = (strokeAlpha shl 24) or (if (isDarkCard) 0x3A4252 else 0xCBD3DF)
        canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal class ChatCapsulePillDrawable(
    fillColor: Int,
    strokeColor: Int,
    private val dp: Float,
    private val cornerRadiusDp: Float = 24f,
    private val padXDp: Float = 0f,
    private val padYDp: Float = 0f
) : Drawable() {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.95f * dp
        color = strokeColor
    }
    private val rect = RectF()
    private var radiusPx = cornerRadiusDp * dp

    fun updateColors(newFill: Int, newStroke: Int, strokeDp: Float): Boolean {
        val sw = strokeDp * dp
        if (fillPaint.color == newFill && strokePaint.color == newStroke && kotlin.math.abs(strokePaint.strokeWidth - sw) < 0.2f) {
            return false
        }
        fillPaint.color = newFill
        strokePaint.color = newStroke
        strokePaint.strokeWidth = sw
        return true
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val px = padXDp * dp
        val py = padYDp * dp
        rect.set(
            bounds.left + px,
            bounds.top + py,
            (bounds.right - px).coerceAtLeast(bounds.left + px + 1f),
            (bounds.bottom - py).coerceAtLeast(bounds.top + py + 1f)
        )
        radiusPx = min(cornerRadiusDp * dp, min(rect.width(), rect.height()) * 0.5f)
    }

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty || rect.isEmpty) return
        canvas.drawRoundRect(rect, radiusPx, radiusPx, fillPaint)
        if (strokePaint.strokeWidth > 0.1f && Color.alpha(strokePaint.color) > 0) {
            canvas.drawRoundRect(rect, radiusPx, radiusPx, strokePaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal class ChatFooterBtnCircleDrawable(
    host: ViewGroup,
    btns: List<View>,
    inputPill: View?,
    fillColor: Int,
    strokeColor: Int,
    private val dp: Float
) : Drawable() {
    private val hostRef = WeakReference(host)
    private var btnRefs: List<WeakReference<View>> = btns.map { WeakReference(it) }
    private var pillRef: WeakReference<View>? = inputPill?.let { WeakReference(it) }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.95f * dp
        color = strokeColor
    }

    fun updateTargets(btns: List<View>, inputPill: View?, newFill: Int, newStroke: Int, strokeDp: Float): Boolean {
        btnRefs = btns.map { WeakReference(it) }
        pillRef = inputPill?.let { WeakReference(it) }
        val sw = strokeDp * dp
        val changed = fillPaint.color != newFill ||
            strokePaint.color != newStroke ||
            kotlin.math.abs(strokePaint.strokeWidth - sw) >= 0.2f
        fillPaint.color = newFill
        strokePaint.color = newStroke
        strokePaint.strokeWidth = sw
        return changed
    }

    private fun offsetRelativeToHost(v: View, host: ViewGroup): FloatArray? {
        var cur: View? = v
        var ox = 0f
        var oy = 0f
        var hops = 0
        while (cur != null && cur !== host && hops++ < 16) {
            if (cur.visibility != View.VISIBLE || cur.alpha <= 0.05f) return null
            ox += cur.left + cur.translationX
            oy += cur.top + cur.translationY
            cur = cur.parent as? View
        }
        if (cur !== host) return null
        return floatArrayOf(ox, oy)
    }

    override fun draw(canvas: Canvas) {
        val host = hostRef.get() ?: return
        val hostW = host.width.toFloat()
        val hostH = host.height.toFloat()
        if (hostW <= 0f || hostH <= 0f) return

        val cxs = FloatArray(btnRefs.size)
        val cys = FloatArray(btnRefs.size)
        var count = 0
        for (ref in btnRefs) {
            val b = ref.get() ?: continue
            if (b.visibility != View.VISIBLE || b.width <= 0 || b.height <= 0) continue
            val off = offsetRelativeToHost(b, host) ?: continue
            cxs[count] = off[0] + b.width * 0.5f
            cys[count] = off[1] + b.height * 0.5f
            count++
        }
        if (count == 0) return

        val pill = pillRef?.get()
        val uiScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f)
        val minCircleR = (15.5f * dp * uiScale).coerceIn(13f * dp, 21f * dp)
        val maxCircleR = (19.5f * dp * uiScale).coerceIn(16f * dp, 24f * dp)
        val baseR = if (pill != null && pill.visibility == View.VISIBLE && pill.height in (24 * dp).toInt()..(58 * dp).toInt()) {
            (pill.height * 0.5f).coerceIn(minCircleR, maxCircleR)
        } else {
            (18.5f * dp * uiScale).coerceIn(minCircleR, maxCircleR)
        }
        val edgePad = strokePaint.strokeWidth * 0.5f + 1.0f * dp
        var uniformR = baseR
        for (i in 0 until count) {
            val cx = cxs[i]
            val cy = cys[i]
            val maxEdge = minOf(cx - edgePad, hostW - cx - edgePad, cy - edgePad, hostH - cy - edgePad)
            if (maxEdge > 11f * dp) {
                uniformR = minOf(uniformR, maxEdge)
            }
            for (j in i + 1 until count) {
                if (kotlin.math.abs(cys[i] - cys[j]) < 14f * dp) {
                    val dist = kotlin.math.abs(cxs[i] - cxs[j])
                    val maxHalf = dist * 0.5f - 1.75f * dp
                    if (maxHalf > 11f * dp) {
                        uniformR = minOf(uniformR, maxHalf)
                    }
                }
            }
        }
        uniformR = uniformR.coerceIn(12.5f * dp, maxCircleR)

        val drawStroke = strokePaint.strokeWidth > 0.1f && Color.alpha(strokePaint.color) > 0
        for (i in 0 until count) {
            canvas.drawCircle(cxs[i], cys[i], uniformR, fillPaint)
            if (drawStroke) {
                canvas.drawCircle(cxs[i], cys[i], uniformR, strokePaint)
            }
        }
    }

    override fun setAlpha(alpha: Int) {
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal val circularAvatarOutline = object : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        val padL = view.paddingLeft
        val padT = view.paddingTop
        val padR = view.paddingRight
        val padB = view.paddingBottom
        var boxL = padL
        var boxT = padT
        var boxW = (view.width - padL - padR).coerceAtLeast(0)
        var boxH = (view.height - padT - padB).coerceAtLeast(0)
        if (boxW <= 0 || boxH <= 0) return

        if (view is ImageView && view.scaleType != ImageView.ScaleType.FIT_XY) {
            val d = view.drawable
            if (d != null) {
                val db = d.bounds
                if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) {
                    val rect = RectF(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
                    view.imageMatrix?.mapRect(rect)
                    val dl = (padL + rect.left).toInt().coerceIn(padL, view.width - padR)
                    val dt = (padT + rect.top).toInt().coerceIn(padT, view.height - padB)
                    val dr = (padL + rect.right).toInt().coerceIn(dl, view.width - padR)
                    val dbY = (padT + rect.bottom).toInt().coerceIn(dt, view.height - padB)
                    val dw = dr - dl
                    val dh = dbY - dt
                    if (dw >= (boxW * 0.50f).toInt() && dh >= (boxH * 0.50f).toInt()) {
                        boxL = dl
                        boxT = dt
                        boxW = dw
                        boxH = dh
                    }
                } else if (!db.isEmpty && db.width() in (boxW * 0.50f).toInt() until boxW &&
                    db.height() in (boxH * 0.50f).toInt() until boxH
                ) {
                    boxL = padL + db.left
                    boxT = padT + db.top
                    boxW = db.width()
                    boxH = db.height()
                }
            }
        }

        val size = min(boxW, boxH)
        if (size > 0) {
            val left = boxL + (boxW - size) / 2
            val top = boxT + (boxH - size) / 2
            val pct = GlobalBgFeature.cachedGlobalAvatarRadiusPct.coerceIn(0, 50)
            if (pct >= 49) {
                outline.setOval(left, top, left + size, top + size)
            } else {
                val r = size * (pct / 100f)
                outline.setRoundRect(left, top, left + size, top + size, r)
            }
        }
    }
}

internal fun applyUnifiedAvatarClip(iv: View) {
    if (iv.getTag(GlobalBgFeature.TAG_KEY_AVATAR_MASK) == null) {
        iv.setTag(GlobalBgFeature.TAG_KEY_AVATAR_MASK, iv.outlineProvider to iv.clipToOutline)
        GlobalBgFeature.modifiedViews.add(iv)
    }
    if (iv.outlineProvider !== circularAvatarOutline) {
        iv.outlineProvider = circularAvatarOutline
    }
    if (!iv.clipToOutline) {
        iv.clipToOutline = true
    }
    val dId = if (iv is ImageView) System.identityHashCode(iv.drawable) else 0
    val sig = (GlobalBgFeature.cachedGlobalAvatarRadiusPct shl 16) xor (dId and 0xFFFF) xor (iv.width shl 4)
    if (iv.getTag(GlobalBgFeature.TAG_KEY_AVATAR_RAD) != sig) {
        iv.setTag(GlobalBgFeature.TAG_KEY_AVATAR_RAD, sig)
        iv.invalidateOutline()
    }
}

internal class AvatarInnerEdgeFeatherDrawable(
    private var rimColor: Int
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastR = -1f
    private var lastColor = 0

    fun updateColor(c: Int): Boolean {
        if (rimColor == c) return false
        rimColor = c
        lastR = -1f
        return true
    }

    override fun draw(canvas: Canvas) {
        if (GlobalBgFeature.cachedGlobalAvatarRadiusPct < 45) return
        val b = bounds
        if (b.isEmpty) return
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val r = min(b.width(), b.height()) * 0.5f
        if (r <= 4f) return
        if (r != lastR || lastColor != rimColor) {
            lastR = r
            lastColor = rimColor
            val rgb = rimColor and 0x00FFFFFF
            val innerStop = ((r - 2.2f) / r).coerceIn(0.85f, 0.985f)
            val midStop = ((r - 1.0f) / r).coerceIn(innerStop, 0.995f)
            paint.shader = RadialGradient(
                cx, cy, r,
                intArrayOf(rgb, (0x24 shl 24) or rgb, (0x5A shl 24) or rgb),
                floatArrayOf(innerStop, midStop, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, r, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal class AvatarOuterEdgeBlurDrawable(
    avatar: View,
    private var haloColor: Int
) : Drawable() {
    private val avatarRef = WeakReference(avatar)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastCx = -1f
    private var lastCy = -1f
    private var lastR = -1f
    private var lastColor = 0

    fun updateColor(c: Int): Boolean {
        if (haloColor == c) return false
        haloColor = c
        lastR = -1f
        return true
    }

    override fun draw(canvas: Canvas) {
        if (GlobalBgFeature.cachedGlobalAvatarRadiusPct < 45) return
        val av = avatarRef.get() ?: return
        val aw = av.width
        val ah = av.height
        if (aw <= 0 || ah <= 0) return
        val cx = av.left + aw * 0.5f
        val cy = av.top + ah * 0.5f
        val baseR = min(aw, ah) * 0.5f

        val blurSpread = 2.4f
        val outerR = baseR + blurSpread
        if (cx != lastCx || cy != lastCy || outerR != lastR || lastColor != haloColor) {
            lastCx = cx
            lastCy = cy
            lastR = outerR
            lastColor = haloColor
            val rgb = haloColor and 0x00FFFFFF
            val sEdge = (baseR / outerR).coerceIn(0.80f, 0.99f)
            val sBlur1 = ((baseR + 1.0f) / outerR).coerceIn(sEdge, 0.995f)
            paint.shader = RadialGradient(
                cx, cy, outerR,
                intArrayOf(
                    (0x52 shl 24) or rgb,
                    (0x48 shl 24) or rgb,
                    (0x22 shl 24) or rgb,
                    rgb
                ),
                floatArrayOf(0f, sEdge, sBlur1, 1.0f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, outerR, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal class MaterialTonalCircleDrawable(
    fillColor: Int,
    private val dp: Float
) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }

    fun updateColor(newColor: Int): Boolean {
        if (paint.color == newColor) return false
        paint.color = newColor
        return true
    }

    override fun draw(canvas: Canvas) {
        if (GlobalBgFeature.cachedGlobalAvatarRadiusPct < 45) return
        val b = bounds
        if (b.isEmpty) return
        val r = min(b.width(), b.height()) * 0.5f - 4f * dp
        if (r > 4f * dp) {
            canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), min(r, 20f * dp), paint)
        }
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

internal class ColorLockedPaint(orig: Paint, @Volatile var lockedColor: Int) : Paint(orig) {
    init {
        super.setColor(lockedColor)
    }

    fun updateLockedColor(c: Int) {
        lockedColor = c
        super.setColor(c)
    }

    override fun setColor(color: Int) {
        super.setColor(lockedColor)
    }
}

internal class LockedTransparentPaint : Paint() {
    init {
        super.setColor(Color.TRANSPARENT)
        super.setAlpha(0)
        super.setShader(null)
    }

    override fun setColor(color: Int) {
        super.setColor(Color.TRANSPARENT)
    }

    override fun setAlpha(a: Int) {
        super.setAlpha(0)
    }

    override fun setARGB(a: Int, r: Int, g: Int, b: Int) {
        super.setARGB(0, 0, 0, 0)
    }

    override fun setShader(shader: Shader?): Shader? = super.setShader(null)
}

internal class MomentsTwoDotsDrawable(private val dotColor: Int, private val dp: Float) : Drawable() {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val rect = RectF()

    override fun draw(canvas: Canvas) {
        if (GlobalBgFeature.cachedGlobalAvatarRadiusPct < 45) return
        val b = bounds
        if (b.isEmpty) return
        val size = min(b.width(), b.height()).toFloat().coerceAtLeast(18f * dp)
        com.example.dx.ui.DotLineIcons.draw(
            canvas, com.example.dx.ui.DotLineGlyph.MORE,
            b.exactCenterX(), b.exactCenterY(), size,
            dotColor, strokePaint, fillPaint, path, rect
        )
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

internal class MeCenteredAvatarView(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private var bmp: Bitmap? = null
    private var shader: BitmapShader? = null
    private val shaderMatrix = Matrix()
    private var shaderDirty = true
    private var dark = false
    private var fallbackInitial = "W"

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fallbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val initialPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * dp
    }

    private val avatarListener: (Bitmap) -> Unit = { fresh ->
        if (bindBitmap(fresh)) invalidate()
    }

    fun update(
        avatarBmp: Bitmap?,
        nickname: String,
        isDark: Boolean,
        scheme: MaterialMonetScheme
    ) {
        dark = isDark
        val initCh = nickname.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "W"
        fallbackInitial = initCh
        fallbackPaint.color = scheme.primaryContainer
        initialPaint.color = scheme.onPrimaryContainer
        ringPaint.color = if (isDark) 0xCCFFFFFF.toInt() else 0x33000000
        if (avatarBmp != null) {
            bindBitmap(avatarBmp)
        }
        invalidate()
    }

    private fun bindBitmap(candidate: Bitmap): Boolean {
        if (candidate.isRecycled || candidate === bmp) return false
        return try {
            bmp = candidate
            shader = BitmapShader(candidate, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            bmpPaint.shader = shader
            shaderDirty = true
            true
        } catch (_: Throwable) {
            false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        WeChatRealDataProvider.registerAvatarListener(avatarListener)
        if (bmp == null || bmp?.isRecycled == true) {
            WeChatRealDataProvider.loadSelfAvatarBitmapAsync(context)
        }
    }

    override fun onDetachedFromWindow() {
        WeChatRealDataProvider.unregisterAvatarListener(avatarListener)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shaderDirty = true
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w * 0.5f
        val cy = h * 0.5f
        val outerR = min(w, h) * 0.5f
        val ringInset = 1.0f * dp
        val imgR = (outerR - 2.0f * dp).coerceAtLeast(1f)
        val b = bmp
        val sh = shader
        if (b != null && sh != null && !b.isRecycled && !PrivacyBlurEngine.isActive()) {
            if (shaderDirty) {
                shaderDirty = false
                val diam = imgR * 2f
                val scale = max(diam / b.width, diam / b.height)
                val dx = cx - b.width * scale * 0.5f
                val dy = cy - b.height * scale * 0.5f
                shaderMatrix.reset()
                shaderMatrix.setScale(scale, scale)
                shaderMatrix.postTranslate(dx, dy)
                sh.setLocalMatrix(shaderMatrix)
            }
            canvas.drawCircle(cx, cy, imgR, bmpPaint)
        } else {
            canvas.drawCircle(cx, cy, imgR, fallbackPaint)
            initialPaint.textSize = imgR * (if (PrivacyBlurEngine.isActive()) 0.55f else 0.78f)
            val txt = if (PrivacyBlurEngine.isActive()) "隐" else fallbackInitial
            canvas.drawText(txt, cx, DxFontManager.visualCenterBaseline(initialPaint, cy, txt), initialPaint)
        }
        canvas.drawCircle(cx, cy, outerR - ringInset, ringPaint)
    }
}

internal class GlobalBgBackdropDrawable(private val resources: android.content.res.Resources) : Drawable() {
    private var bitmap: Bitmap? = null
    private var rawMonetBgBitmap: Bitmap? = null
    private var monetBgBitmap: Bitmap? = null
    private var isNight: Boolean = false
    private var veilPct: Int = 35
    private var darkCardTheme: Boolean = false
    private var monetScheme: MaterialMonetScheme? = null
    private var edgeScrimEnabled: Boolean = true
    private var blurLevel: Int = DxConfig.DEFAULT_WALLPAPER_BLUR_LEVEL

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val veilPaint = Paint()
    private val topScrimPaint = Paint()
    private val bottomScrimPaint = Paint()
    private val darkCanvasPaint = Paint().apply { color = 0xFF0D0F13.toInt() }
    private val dotGridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var dotTileBitmap: Bitmap? = null
    private var dotTileShader: android.graphics.BitmapShader? = null
    private var lastPatternSpec: DotLinePatternRenderer.PatternSpec? = null
    private var patternSpec: DotLinePatternRenderer.PatternSpec? = null
    private val drawMatrix = Matrix()
    private var lastW = -1
    private var lastH = -1
    private var lastScrimH = -1
    private var lastScrimColor = 0
    private var lastScrimCustom = false

    fun update(
        bmp: Bitmap?,
        night: Boolean,
        veilPercent: Int,
        darkCard: Boolean = false,
        scheme: MaterialMonetScheme? = null,
        monetBmp: Bitmap? = null,
        edgeScrim: Boolean = true,
        wallpaperBlurLevel: Int = DxConfig.DEFAULT_WALLPAPER_BLUR_LEVEL
    ): Boolean {
        val clampedBlur = wallpaperBlurLevel.coerceIn(0, 100)
        val newSpec = DotLinePatternRenderer.buildSpec(
            GlobalBgFeature.lastConfig,
            scheme,
            night,
            resources.displayMetrics.density
        )
        val changed = bitmap !== bmp || rawMonetBgBitmap !== monetBmp || isNight != night ||
            veilPct != veilPercent || darkCardTheme != darkCard || monetScheme != scheme ||
            edgeScrimEnabled != edgeScrim || blurLevel != clampedBlur || patternSpec != newSpec
        bitmap = bmp
        rawMonetBgBitmap = monetBmp
        monetBgBitmap = monetBmp
        isNight = night
        darkCardTheme = darkCard
        monetScheme = scheme
        edgeScrimEnabled = edgeScrim
        blurLevel = clampedBlur
        veilPct = veilPercent.coerceIn(0, 95)
        patternSpec = newSpec

        if (monetBmp != null && !monetBmp.isRecycled && clampedBlur > 0) {
            monetBgBitmap = GlobalBgWallpaperStore.getOrBuildPreBlurredWallpaper(monetBmp, clampedBlur)
        }
        val alpha = (veilPct * 255 / 100).coerceIn(0, 220)
        veilPaint.color = if (isNight) Color.argb(alpha, 10, 12, 16) else Color.argb(alpha, 255, 255, 255)
        darkCanvasPaint.color = (if (scheme != null) {
            DotLinePatternRenderer.resolveCanvasColor(newSpec)
        } else {
            0xFF2A2A2A.toInt()
        }) or 0xFF000000.toInt()
        if (changed) {
            lastW = -1
            invalidateSelf()
        }
        return changed
    }

    fun opaqueBaseColor(): Int = darkCanvasPaint.color or 0xFF000000.toInt()

    private fun updateCenterCropMatrix(vw: Int, vh: Int, bmp: Bitmap) {
        if (vw != lastW || vh != lastH) {
            lastW = vw
            lastH = vh
            val bw = bmp.width.toFloat()
            val bh = bmp.height.toFloat()
            val scale = max(vw / bw, vh / bh)
            val dx = (vw - bw * scale) * 0.5f
            val dy = (vh - bh * scale) * 0.5f
            drawMatrix.reset()
            drawMatrix.setScale(scale, scale)
            drawMatrix.postTranslate(dx, dy)
        }
    }

    private fun drawAdaptiveEdgeScrims(canvas: Canvas, vw: Int, vh: Int, isCustomPhoto: Boolean) {
        if (!edgeScrimEnabled) return
        val dp = resources.displayMetrics.density
        val topH = (156f * dp).coerceAtMost(vh * 0.34f)
        val botH = (168f * dp).coerceAtMost(vh * 0.36f)
        val baseColor = monetScheme?.topAppBarSurface ?: monetScheme?.canvasSurface
            ?: if (isNight) 0xFF101318.toInt() else 0xFFF4F6FA.toInt()
        val rgb = baseColor and 0x00FFFFFF

        if (lastScrimH != vh || lastScrimColor != rgb || lastScrimCustom != isCustomPhoto) {
            lastScrimH = vh
            lastScrimColor = rgb
            lastScrimCustom = isCustomPhoto
            val peakTop = when {
                isCustomPhoto && isNight -> 0xDC
                isCustomPhoto -> 0xCC
                isNight -> 0xB8
                else -> 0xA6
            }
            val peakBot = when {
                isCustomPhoto && isNight -> 0xE0
                isCustomPhoto -> 0xD2
                isNight -> 0xBE
                else -> 0xAC
            }
            val topColors = intArrayOf(
                (peakTop shl 24) or rgb,
                (((peakTop * 64) / 100) shl 24) or rgb,
                (((peakTop * 22) / 100) shl 24) or rgb,
                0x00000000 or rgb
            )
            val botColors = intArrayOf(
                0x00000000 or rgb,
                (((peakBot * 22) / 100) shl 24) or rgb,
                (((peakBot * 66) / 100) shl 24) or rgb,
                (peakBot shl 24) or rgb
            )
            val stops = floatArrayOf(0f, 0.38f, 0.74f, 1f)
            topScrimPaint.shader = LinearGradient(0f, 0f, 0f, topH, topColors, stops, Shader.TileMode.CLAMP)
            bottomScrimPaint.shader = LinearGradient(0f, vh - botH, 0f, vh.toFloat(), botColors, stops, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, vw.toFloat(), topH, topScrimPaint)
        canvas.drawRect(0f, vh - botH, vw.toFloat(), vh.toFloat(), bottomScrimPaint)
    }

    fun drawBackdrop(canvas: Canvas, drawW: Int, drawH: Int) {
        if (drawW <= 0 || drawH <= 0) return
        if (darkCardTheme) {
            val mBmp = monetBgBitmap
            if (mBmp != null && !mBmp.isRecycled) {
                updateCenterCropMatrix(drawW, drawH, mBmp)
                canvas.drawBitmap(mBmp, drawMatrix, bmpPaint)
                val srcRef = rawMonetBgBitmap?.takeIf { !it.isRecycled } ?: mBmp
                try {
                    DxHostBaseSdk.recordWallpaperDiagnostics(srcRef.width, srcRef.height, drawW, drawH)
                } catch (_: Throwable) {
                }
                val customAlpha = ((veilPct.coerceIn(0, 95) * 242) / 100).coerceIn(0, 242)
                if (customAlpha > 0) {
                    val tintBase = monetScheme?.scrimBase ?: if (isNight) 0x000D0F13 else 0x00F4F5F7
                    veilPaint.color = (customAlpha shl 24) or (tintBase and 0x00FFFFFF)
                    canvas.drawRect(0f, 0f, drawW.toFloat(), drawH.toFloat(), veilPaint)
                }
                drawAdaptiveEdgeScrims(canvas, drawW, drawH, isCustomPhoto = true)
                return
            }
            canvas.drawRect(0f, 0f, drawW.toFloat(), drawH.toFloat(), darkCanvasPaint)
            val spec = patternSpec ?: DotLinePatternRenderer.buildSpec(
                GlobalBgFeature.lastConfig,
                monetScheme,
                isNight,
                resources.displayMetrics.density
            )
            if (spec.style != DxConfig.PATTERN_NONE) {
                if (dotTileShader == null || lastPatternSpec != spec) {
                    dotTileBitmap = null
                    val built = DotLinePatternRenderer.createTileShader(spec, resources.displayMetrics.density)
                    dotTileBitmap = built?.first
                    dotTileShader = built?.second
                    lastPatternSpec = spec
                    dotGridPaint.shader = built?.second
                }
                if (dotTileShader != null) {
                    canvas.drawRect(0f, 0f, drawW.toFloat(), drawH.toFloat(), dotGridPaint)
                }
            }
            return
        }

        val bmp = bitmap ?: return
        if (bmp.isRecycled) return
        updateCenterCropMatrix(drawW, drawH, bmp)
        canvas.drawBitmap(bmp, drawMatrix, bmpPaint)
        try {
            DxHostBaseSdk.recordWallpaperDiagnostics(bmp.width, bmp.height, drawW, drawH)
        } catch (_: Throwable) {
        }
        if (veilPct > 0) {
            canvas.drawRect(0f, 0f, drawW.toFloat(), drawH.toFloat(), veilPaint)
        }
        drawAdaptiveEdgeScrims(canvas, drawW, drawH, isCustomPhoto = true)
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val w = b.width().takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = b.height().takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val saved = if (b.left != 0 || b.top != 0) {
            canvas.save().also { canvas.translate(b.left.toFloat(), b.top.toFloat()) }
        } else -1
        try {
            drawBackdrop(canvas, w, h)
        } finally {
            if (saved >= 0) canvas.restoreToCount(saved)
        }
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(colorFilter: ColorFilter?) = Unit
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

internal class GlobalBgCanvasView(context: Context) : View(context) {
    private val painter = GlobalBgBackdropDrawable(context.resources)
    private var alignToWindow: Boolean = false
    private val winLoc = IntArray(2)

    fun setAlignToWindow(align: Boolean) {
        if (alignToWindow != align) {
            alignToWindow = align
            invalidate()
        }
    }

    fun update(
        bmp: Bitmap?,
        night: Boolean,
        veilPercent: Int,
        darkCard: Boolean = false,
        scheme: MaterialMonetScheme? = null,
        monetBmp: Bitmap? = null,
        edgeScrim: Boolean = true,
        wallpaperBlurLevel: Int = DxConfig.DEFAULT_WALLPAPER_BLUR_LEVEL
    ) {
        if (painter.update(bmp, night, veilPercent, darkCard, scheme, monetBmp, edgeScrim, wallpaperBlurLevel)) {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val vw = width
        val vh = height
        if (vw <= 0 || vh <= 0) return
        var drawW = vw
        var drawH = vh
        val saved = if (alignToWindow) {
            val rw = rootView?.width?.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
            val rh = rootView?.height?.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            getLocationInWindow(winLoc)
            drawW = rw
            drawH = rh
            canvas.save().also {
                canvas.translate(-winLoc[0].toFloat(), -winLoc[1].toFloat())
            }
        } else {
            -1
        }
        try {
            painter.drawBackdrop(canvas, drawW, drawH)
        } finally {
            if (saved >= 0) canvas.restoreToCount(saved)
        }
    }
}
