package com.example.dx.feature.globalBg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import android.graphics.PorterDuff
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.ui.SettingsEntry
import kotlin.math.abs
import kotlin.math.roundToInt

internal class MonetPlusSpeedDialOverlay private constructor(
    context: Context,
    private val items: List<SettingsEntry.PlusMenuEntry>,
    private val scheme: MaterialMonetScheme?,
    private val isNight: Boolean,
    private val leftHanded: Boolean,
    private val blurredTargets: List<View>,
    private val onSelect: (SettingsEntry.PlusMenuEntry) -> Unit,
    private val onDismissed: () -> Unit
) : FrameLayout(context) {

    private val dp = resources.displayMetrics.density
    private val scrimView: View
    private val stackCol: LinearLayout
    private val closeBtn: CloseFabView
    private val animatedRows = ArrayList<View>()
    private var animProgress = 0f
    private var targetProgress = 0f
    private var progressAnimator: ValueAnimator? = null
    private var pendingAfterDismiss: (() -> Unit)? = null
    private var lastBlurBucket = 0
    private var removed = false

    companion object {
        private const val TAG_OVERLAY = "dx_monet_plus_speed_dial"
        private const val TAG_BG_LAYER = "dx_global_bg_layer"
        const val MENU_ID_PRIVACY_BLUR = -9902

        fun isShowing(activity: Activity): Boolean {
            val decor = activity.window?.decorView as? ViewGroup ?: return false
            val ov = decor.findViewWithTag<MonetPlusSpeedDialOverlay>(TAG_OVERLAY) ?: return false
            return ov.targetProgress > 0.5f
        }

        fun show(
            activity: Activity,
            items: List<SettingsEntry.PlusMenuEntry>,
            scheme: MaterialMonetScheme?,
            isNight: Boolean,
            leftHanded: Boolean = false,
            onSelect: (SettingsEntry.PlusMenuEntry) -> Unit
        ): Boolean {
            val decor = activity.window?.decorView as? ViewGroup ?: return false
            if (items.isEmpty()) return false

            val existing = decor.findViewWithTag<MonetPlusSpeedDialOverlay>(TAG_OVERLAY)
            if (existing != null) {
                if (existing.targetProgress < 0.5f) {
                    existing.reopenAnimated()
                } else {
                    existing.dismissAnimated(null)
                }
                return true
            }

            val blurredTargets = ArrayList<View>()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                for (i in 0 until decor.childCount) {
                    val child = decor.getChildAt(i) ?: continue
                    if (child.tag != TAG_OVERLAY &&
                        child.visibility == View.VISIBLE &&
                        child.width > 0 &&
                        child.height > 0
                    ) {
                        blurredTargets.add(child)
                    }
                }
            }

            val overlay = MonetPlusSpeedDialOverlay(
                context = activity,
                items = items,
                scheme = scheme,
                isNight = isNight,
                leftHanded = leftHanded,
                blurredTargets = blurredTargets,
                onSelect = onSelect,
                onDismissed = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        for (t in blurredTargets) {
                            try {
                                t.setRenderEffect(null)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    val existingNow = decor.findViewWithTag<View>(TAG_OVERLAY)
                    if (existingNow != null) {
                        decor.removeView(existingNow)
                    }
                }
            ).apply {
                tag = TAG_OVERLAY
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            decor.addView(overlay)
            overlay.requestFocus()
            overlay.playEnterAnimation()
            return true
        }

        fun dismissIfShowing(activity: Activity) {
            val decor = activity.window?.decorView as? ViewGroup ?: return
            val existing = decor.findViewWithTag<MonetPlusSpeedDialOverlay>(TAG_OVERLAY)
            existing?.cancelAnimatorsImmediate()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                for (i in 0 until decor.childCount) {
                    try {
                        val child = decor.getChildAt(i) ?: continue
                        if (child.tag != TAG_OVERLAY) {
                            child.setRenderEffect(null)
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            if (existing != null) {
                decor.removeView(existing)
            }
        }
    }

    init {
        isClickable = true
        isFocusable = true
        isFocusableInTouchMode = true

        val dark = scheme?.isDark ?: isNight
        val primaryCol = scheme?.primary ?: 0xFF4F8AFE.toInt()
        val onPrimaryCol = scheme?.onPrimary ?: 0xFF111111.toInt()
        val pillBg = when {
            scheme != null -> withAlpha(scheme.cardSurface, 0xF5)
            isNight -> 0xF022252C.toInt()
            else -> 0xF5F4F7FC.toInt()
        }
        val pillStroke = when {
            scheme != null -> withAlpha(scheme.outlineVariant, if (dark) 0x99 else 0x80)
            isNight -> 0x55FFFFFF
            else -> 0x66FFFFFF
        }
        val pillTextCol = scheme?.onSurface ?: if (isNight) Color.WHITE else 0xFF111827.toInt()
        val circleBg = when {
            scheme != null -> withAlpha(scheme.fabContainer, 0xF8)
            isNight -> 0xF0323640.toInt()
            else -> 0xF5F4F7FC.toInt()
        }
        val circleIconCol = scheme?.onFabContainer ?: if (isNight) Color.WHITE else 0xFF1F2937.toInt()
        val dxPillBg = when {
            scheme != null -> withAlpha(scheme.primaryContainer, 0xFA)
            else -> 0xF51E3A5F.toInt()
        }
        val dxPillText = scheme?.onPrimaryContainer ?: Color.WHITE

        val scrimColor = when {
            scheme != null && dark -> (0x72 shl 24) or (scheme.topAppBarSurface and 0x00FFFFFF)
            scheme != null -> (0x48 shl 24) or (scheme.canvasSurface and 0x00FFFFFF)
            isNight -> 0x72080A10.toInt()
            else -> 0x440F172A.toInt()
        }
        scrimView = View(context).apply {
            setBackgroundColor(scrimColor)
            alpha = 0f
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setOnClickListener { dismissAnimated(null) }
        }
        addView(scrimView)

        val screenW = resources.displayMetrics.widthPixels
        val sideEdgeMargin = (screenW * 0.0409f).toInt()
        val bottomInset = (18f * dp).toInt()
        val fabDiam = (60f * dp).toInt()
        val hGravity = if (leftHanded) Gravity.START else Gravity.END

        stackCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = hGravity
            clipChildren = false
            clipToPadding = false
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or hGravity).apply {
                if (leftHanded) {
                    marginStart = sideEdgeMargin
                } else {
                    marginEnd = sideEdgeMargin
                }
                bottomMargin = bottomInset
            }
        }

        val dxItems = items.filter { it.isDxSettings }
        val privacyItems = items.filter { it.nativeIndex == MENU_ID_PRIVACY_BLUR }
        val topDxGroup = dxItems + privacyItems
        val nativeItems = items.filter { !it.isDxSettings && it.nativeIndex != MENU_ID_PRIVACY_BLUR }
        val ordered = topDxGroup + nativeItems
        val privacyActive = PrivacyBlurEngine.isActive()

        for (idx in ordered.indices) {
            val entry = ordered[idx]
            val isPrivacy = entry.nativeIndex == MENU_ID_PRIVACY_BLUR
            val isHighlight = entry.isDxSettings || (isPrivacy && privacyActive)
            val row = buildHorizontalPillRow(
                entry = entry,
                isHighlight = isHighlight,
                isPrivacy = isPrivacy,
                privacyActive = privacyActive,
                pillBg = if (isHighlight) dxPillBg else pillBg,
                pillStroke = if (isHighlight) withAlpha(primaryCol, 0x99) else pillStroke,
                pillTextCol = if (isHighlight) dxPillText else pillTextCol,
                circleBg = if (isHighlight) primaryCol else circleBg,
                circleStroke = if (isHighlight) Color.TRANSPARENT else pillStroke,
                iconTint = if (isHighlight) onPrimaryCol else circleIconCol,
                fabDiam = fabDiam
            )
            stackCol.addView(row)
            animatedRows.add(row)

            if (idx == topDxGroup.lastIndex && topDxGroup.isNotEmpty() && nativeItems.isNotEmpty()) {
                val dashWrap = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(fabDiam, (14f * dp).toInt())
                }
                val dash = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 1f * dp
                        setColor(withAlpha(pillTextCol, 0x55))
                    }
                    layoutParams = FrameLayout.LayoutParams((18f * dp).toInt(), (1.8f * dp).toInt().coerceAtLeast(2), Gravity.CENTER)
                }
                dashWrap.addView(dash)
                stackCol.addView(dashWrap)
                animatedRows.add(dashWrap)
            }
        }

        closeBtn = CloseFabView(context, primaryCol, onPrimaryCol).apply {
            layoutParams = LinearLayout.LayoutParams(fabDiam, fabDiam).apply {
                topMargin = (10f * dp).toInt()
            }
            attachPressScale(this, 0.88f)
            setOnClickListener { dismissAnimated(null) }
        }
        stackCol.addView(closeBtn)
        addView(stackCol)
        applyProgress(0f)
    }

    private fun buildHorizontalPillRow(
        entry: SettingsEntry.PlusMenuEntry,
        isHighlight: Boolean,
        isPrivacy: Boolean,
        privacyActive: Boolean,
        pillBg: Int,
        pillStroke: Int,
        pillTextCol: Int,
        circleBg: Int,
        circleStroke: Int,
        iconTint: Int,
        fabDiam: Int
    ): LinearLayout {
        val circleDiam = if (isHighlight) (54f * dp).toInt() else (50f * dp).toInt()
        val circleSidePad = ((fabDiam - circleDiam) / 2).coerceAtLeast(0)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or (if (leftHanded) Gravity.START else Gravity.END)
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (10f * dp).toInt()
            }
            attachPressScale(this, 0.94f)
            setOnClickListener {
                dismissAnimated { onSelect(entry) }
            }
        }

        val pillTv = TextView(context).apply {
            text = entry.title
            textSize = if (isHighlight) 14f else 13.5f
            setTextColor(pillTextCol)
            typeface = Typeface.create(Typeface.DEFAULT, if (isHighlight) Typeface.BOLD else Typeface.NORMAL)
            gravity = Gravity.CENTER
            minHeight = (36f * dp).toInt()
            setPadding((18f * dp).toInt(), (7f * dp).toInt(), (18f * dp).toInt(), (7f * dp).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * dp
                setColor(pillBg)
                if (Color.alpha(pillStroke) > 0) {
                    setStroke((1f * dp).toInt().coerceAtLeast(1), pillStroke)
                }
            }
            elevation = 3f * dp
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                if (leftHanded) {
                    marginStart = (12f * dp).toInt()
                } else {
                    marginEnd = (12f * dp).toInt()
                }
            }
        }

        val circleHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(fabDiam, circleDiam)
        }
        val circle = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(circleBg)
                if (Color.alpha(circleStroke) > 0) {
                    setStroke((1f * dp).toInt().coerceAtLeast(1), circleStroke)
                }
            }
            elevation = 4f * dp
            layoutParams = FrameLayout.LayoutParams(circleDiam, circleDiam, Gravity.CENTER)
        }

        val iconSize = (23f * dp).toInt()
        val mappedGlyph: DotLineGlyph? = when {
            isPrivacy -> if (privacyActive) DotLineGlyph.PRIVACY else DotLineGlyph.PRIVACY_OPEN
            entry.isDxSettings -> DotLineGlyph.SETTINGS
            entry.title.contains("群聊") || entry.title.contains("Group", ignoreCase = true) -> DotLineGlyph.GROUP_CHAT
            entry.title.contains("添加朋友") || entry.title.contains("Add", ignoreCase = true) -> DotLineGlyph.NEW_FRIENDS
            entry.title.contains("扫一扫") || entry.title.contains("Scan", ignoreCase = true) -> DotLineGlyph.SCAN
            entry.title.contains("收付款") || entry.title.contains("Money", ignoreCase = true) || entry.title.contains("Pay", ignoreCase = true) -> DotLineGlyph.PAY
            else -> null
        }
        if (mappedGlyph != null) {
            circle.addView(DotLineSpeedDialIconView(context, mappedGlyph, iconTint).apply {
                layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            })
        } else {
            val iconView = ImageView(context).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                val dr: Drawable? = entry.iconDrawable?.constantState?.newDrawable(resources)?.mutate()
                    ?: entry.iconDrawable?.mutate()
                if (dr != null) {
                    setImageDrawable(dr)
                    setColorFilter(iconTint, PorterDuff.Mode.SRC_IN)
                }
                layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            }
            circle.addView(iconView)
        }
        circleHolder.addView(circle)
        if (leftHanded) {
            row.addView(circleHolder)
            row.addView(pillTv)
        } else {
            row.addView(pillTv)
            row.addView(circleHolder)
        }
        return row
    }

    private fun attachPressScale(target: View, downScale: Float) {
        target.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().cancel()
                    v.animate().scaleX(downScale).scaleY(downScale)
                        .setDuration(90L)
                        .setInterpolator(DecelerateInterpolator(1.8f))
                        .start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.animate().cancel()
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(150L)
                        .setInterpolator(PathInterpolator(0.22f, 1.25f, 0.36f, 1f))
                        .start()
                }
            }
            false
        }
    }

    private fun updateBackdropBlur(p: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || blurredTargets.isEmpty()) return
        val bucket = (p * 11f).roundToInt().coerceIn(0, 11)
        if (bucket == lastBlurBucket) return
        lastBlurBucket = bucket
        val effect = if (bucket == 0) {
            null
        } else {
            val radius = bucket * 2f
            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
        }
        for (t in blurredTargets) {
            try {
                t.setRenderEffect(effect)
            } catch (_: Throwable) {
            }
        }
    }

    private fun applyProgress(p: Float) {
        animProgress = p.coerceIn(0f, 1f)
        scrimView.alpha = animProgress
        updateBackdropBlur(animProgress)

        val rotOvershoot = if (targetProgress >= 0.5f && animProgress > 0.65f) {
            val t = (animProgress - 0.65f) / 0.35f
            kotlin.math.sin(t * Math.PI).toFloat() * 5.5f
        } else {
            0f
        }
        closeBtn.rotation = animProgress * 45f + rotOvershoot
        val btnScale = 0.88f + 0.12f * (1f - (1f - animProgress) * (1f - animProgress))
        closeBtn.scaleX = btnScale
        closeBtn.scaleY = btnScale
        closeBtn.alpha = (animProgress * 2.2f).coerceIn(0f, 1f)

        val total = animatedRows.size
        if (total == 0) return
        val maxDelay = 0.48f
        val span = 1f - maxDelay
        val sideSign = if (leftHanded) -1f else 1f

        for (i in 0 until total) {
            val row = animatedRows[i]
            val fromBottomIdx = (total - 1) - i
            val delay = if (total > 1) maxDelay * (fromBottomIdx.toFloat() / (total - 1).toFloat()) else 0f
            val local = ((animProgress - delay) / span).coerceIn(0f, 1f)
            val inv = 1f - local
            val ease = 1f - inv * inv * inv
            val overshoot = if (targetProgress >= 0.5f) {
                kotlin.math.sin(local * Math.PI).toFloat() * (1f - local) * 0.12f
            } else {
                0f
            }
            val eff = ease + overshoot
            val travelY = (54f + fromBottomIdx * 14f) * dp
            row.alpha = (ease * 1.15f).coerceIn(0f, 1f)
            row.translationY = (1f - eff) * travelY
            val sc = (0.82f + 0.18f * eff).coerceIn(0.80f, 1.03f)
            row.scaleX = sc
            row.scaleY = sc

            if (row is LinearLayout && row.childCount >= 2) {
                val pillChild = if (leftHanded) row.getChildAt(1) else row.getChildAt(0)
                val pillLocal = ((local - 0.14f) / 0.86f).coerceIn(0f, 1f)
                val pInv = 1f - pillLocal
                val pEase = 1f - pInv * pInv * pInv
                pillChild.alpha = pEase
                pillChild.translationX = (1f - pEase) * 24f * dp * sideSign
            }
        }
    }

    private fun animateTo(target: Float, baseDurationMs: Long, afterZero: (() -> Unit)? = null) {
        if (removed) return
        targetProgress = target.coerceIn(0f, 1f)
        pendingAfterDismiss = if (targetProgress <= 0.01f) afterZero else null
        progressAnimator?.cancel()
        val start = animProgress
        val delta = abs(targetProgress - start)
        if (delta < 0.002f) {
            applyProgress(targetProgress)
            if (targetProgress <= 0.01f && !removed) {
                removed = true
                val cb = pendingAfterDismiss
                pendingAfterDismiss = null
                onDismissed()
                cb?.invoke()
            }
            return
        }
        val dur = (baseDurationMs * delta).toLong().coerceIn(90L, baseDurationMs)
        var cancelled = false
        progressAnimator = ValueAnimator.ofFloat(start, targetProgress).apply {
            duration = dur
            interpolator = if (targetProgress >= 0.5f) {
                PathInterpolator(0.18f, 0.92f, 0.28f, 1f)
            } else {
                DecelerateInterpolator(1.7f)
            }
            addUpdateListener { anim ->
                applyProgress(anim.animatedValue as Float)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled && targetProgress <= 0.01f && !removed) {
                        removed = true
                        val cb = pendingAfterDismiss
                        pendingAfterDismiss = null
                        onDismissed()
                        cb?.invoke()
                    }
                }
            })
            start()
        }
    }

    private fun cancelAnimatorsImmediate() {
        removed = true
        pendingAfterDismiss = null
        progressAnimator?.cancel()
        progressAnimator = null
    }

    private fun playEnterAnimation() {
        applyProgress(0f)
        animateTo(1f, baseDurationMs = 400L)
    }

    private fun reopenAnimated() {
        animateTo(1f, baseDurationMs = 360L)
    }

    private fun dismissAnimated(after: (() -> Unit)?) {
        if (removed) return
        if (targetProgress <= 0.01f) {
            if (after != null) pendingAfterDismiss = after
            return
        }
        animateTo(0f, baseDurationMs = 260L, afterZero = after)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
            dismissAnimated(null)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        ((alpha and 0xFF) shl 24) or (color and 0x00FFFFFF)

    private class CloseFabView(
        context: Context,
        bgColor: Int,
        private val fgColor: Int
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = bgColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.5f
            val r = minOf(cx, cy)
            canvas.drawCircle(cx, cy, r, bgPaint)
            DotLineIcons.draw(
                canvas, DotLineGlyph.PLUS, cx, cy, 25f * dp, fgColor,
                strokePaint, fillPaint, path, rect, strokeScale = 1.05f
            )
        }
    }

    private class DotLineSpeedDialIconView(
        context: Context,
        private val glyph: DotLineGlyph,
        private val fgColor: Int
    ) : View(context) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height).toFloat()
            if (s <= 0f) return
            DotLineIcons.draw(
                canvas, glyph, width * 0.5f, height * 0.5f, s,
                fgColor, strokePaint, fillPaint, path, rect
            )
        }
    }
}
