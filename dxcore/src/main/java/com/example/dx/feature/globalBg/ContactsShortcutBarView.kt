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
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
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
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.infra.DxFontManager
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class ContactsShortcutKind(val defaultLabel: String) {
    NEW_FRIENDS("新的朋友"),
    CHAT_ONLY("仅聊天的朋友"),
    GROUP_CHAT("群聊"),
    TAGS("标签"),
    OFFICIAL_ACCOUNTS("公众号"),
    SERVICE_ACCOUNTS("服务号"),
    ENTERPRISE("企业用户"),
    MORE("更多")
}

internal data class ContactsShortcutAction(
    val kind: ContactsShortcutKind,
    val label: String,
    val badgeText: String? = null,
    val hasRedDot: Boolean = false,
    val onClick: () -> Unit
)

internal object ContactsMonetIcons {

    fun draw(
        canvas: Canvas,
        kind: ContactsShortcutKind,
        cx: Float,
        cy: Float,
        size: Float,
        primaryColor: Int,
        dp: Float,
        strokePaint: Paint,
        fillPaint: Paint,
        accentFillPaint: Paint,
        tmpPath: Path,
        tmpRect: RectF
    ) {
        val glyph = when (kind) {
            ContactsShortcutKind.NEW_FRIENDS -> DotLineGlyph.NEW_FRIENDS
            ContactsShortcutKind.CHAT_ONLY -> DotLineGlyph.CHAT_ONLY
            ContactsShortcutKind.GROUP_CHAT -> DotLineGlyph.GROUP_CHAT
            ContactsShortcutKind.TAGS -> DotLineGlyph.TAGS
            ContactsShortcutKind.OFFICIAL_ACCOUNTS -> DotLineGlyph.OFFICIAL_ACCOUNTS
            ContactsShortcutKind.SERVICE_ACCOUNTS -> DotLineGlyph.SERVICE_ACCOUNTS
            ContactsShortcutKind.ENTERPRISE -> DotLineGlyph.ENTERPRISE
            ContactsShortcutKind.MORE -> DotLineGlyph.FEATURES
        }
        DotLineIcons.draw(
            canvas, glyph, cx, cy, size, primaryColor,
            strokePaint, fillPaint, tmpPath, tmpRect, strokeScale = 1.0f
        )
    }
}

internal class ContactsShortcutBarView(context: Context) : View(context) {

    private val dp = resources.displayMetrics.density
    private var scheme: MaterialMonetScheme? = null
    private var actions: List<ContactsShortcutAction> = emptyList()

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accentFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 12.2f * dp
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFEA4335.toInt()
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        textSize = 9.5f * dp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val tmpPath = Path()
    private val tmpRect = RectF()

    private var pressedIndex = -1
    private var downX = 0f
    private var downY = 0f
    private val slotScales = FloatArray(4) { 1f }
    private val slotAnims = arrayOfNulls<ValueAnimator>(4)

    init {
        isClickable = true
        isFocusable = false
    }

    private fun animateSlotScale(idx: Int, target: Float) {
        if (idx !in slotScales.indices) return
        slotAnims[idx]?.cancel()
        val start = slotScales[idx]
        if (abs(target - start) < 0.003f) {
            slotScales[idx] = target
            invalidate()
            return
        }
        slotAnims[idx] = ValueAnimator.ofFloat(start, target).apply {
            duration = if (target < start) 90L else 170L
            interpolator = if (target < start) {
                DecelerateInterpolator(1.8f)
            } else {
                PathInterpolator(0.22f, 1.32f, 0.36f, 1f)
            }
            addUpdateListener { a ->
                slotScales[idx] = a.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun update(monet: MaterialMonetScheme, items: List<ContactsShortcutAction>) {
        val schemeChanged = scheme != monet
        val visualChanged = schemeChanged ||
            items.size != actions.size ||
            items.indices.any { i ->
                val a = actions[i]
                val b = items[i]
                a.kind != b.kind || a.label != b.label || a.badgeText != b.badgeText || a.hasRedDot != b.hasRedDot
            }
        scheme = monet
        actions = items
        if (schemeChanged) {
            labelPaint.color = monet.onSurface
            badgeBgPaint.color = monet.badgeBg
            badgeTextPaint.color = monet.badgeText
        }
        if (visualChanged) invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val wantH = (84f * dp).toInt()
        setMeasuredDimension(w, resolveSize(wantH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val count = actions.size
        if (count == 0 || width <= 0 || height <= 0) return

        val customTf = DxFontManager.currentTypeface()
        labelPaint.typeface = customTf ?: Typeface.create("sans-serif-medium", Typeface.NORMAL)
        badgeTextPaint.typeface = customTf ?: Typeface.DEFAULT_BOLD

        val s = scheme
        val iconColor = s?.primary ?: 0xFF4F8AFE.toInt()
        labelPaint.color = s?.onSurface ?: Color.WHITE

        val sidePad = width * 0.045f
        val availW = (width - sidePad * 2f).coerceAtLeast(1f)
        val slotW = availW / count
        val iconSize = 29f * dp
        val iconCy = height * 0.36f
        val labelCy = iconCy + iconSize * 0.5f + 15.5f * dp
        val labelBaseline = DxFontManager.visualCenterBaseline(labelPaint, labelCy, "新的朋友")

        for (i in 0 until count) {
            val item = actions[i]
            val cx = sidePad + slotW * (i + 0.5f)
            val scale = if (i in slotScales.indices) slotScales[i] else 1.0f

            canvas.save()
            canvas.scale(scale, scale, cx, height * 0.5f)
            ContactsMonetIcons.draw(
                canvas = canvas,
                kind = item.kind,
                cx = cx,
                cy = iconCy,
                size = iconSize,
                primaryColor = iconColor,
                dp = dp,
                strokePaint = strokePaint,
                fillPaint = fillPaint,
                accentFillPaint = accentFillPaint,
                tmpPath = tmpPath,
                tmpRect = tmpRect
            )
            canvas.drawText(item.label, cx, labelBaseline, labelPaint)

            val badge = item.badgeText?.trim()?.takeIf { it.isNotEmpty() }
            if (badge != null) {
                val bx = cx + iconSize * 0.44f
                val by = iconCy - iconSize * 0.36f
                val bh = 15.5f * dp
                val bw = max(bh, badgeTextPaint.measureText(badge) + 7.5f * dp)
                tmpRect.set(bx - bw * 0.5f, by - bh * 0.5f, bx + bw * 0.5f, by + bh * 0.5f)
                canvas.drawRoundRect(tmpRect, bh * 0.5f, bh * 0.5f, badgeBgPaint)
                val bTextY = DxFontManager.visualCenterBaseline(badgeTextPaint, by, badge)
                canvas.drawText(badge, bx, bTextY, badgeTextPaint)
            } else if (item.hasRedDot) {
                val bx = cx + iconSize * 0.40f
                val by = iconCy - iconSize * 0.36f
                canvas.drawCircle(bx, by, 4.0f * dp, badgeBgPaint)
            }
            canvas.restore()
        }
    }

    private fun hitIndex(x: Float): Int {
        val count = actions.size
        if (count == 0 || width <= 0) return -1
        val sidePad = width * 0.045f
        val availW = (width - sidePad * 2f).coerceAtLeast(1f)
        val idx = ((x - sidePad) / (availW / count)).toInt()
        return idx.coerceIn(0, count - 1)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (actions.isEmpty()) return false
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = x
                downY = y
                val prev = pressedIndex
                pressedIndex = hitIndex(x)
                if (prev >= 0 && prev != pressedIndex) animateSlotScale(prev, 1f)
                if (pressedIndex >= 0) animateSlotScale(pressedIndex, 0.88f)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pressedIndex >= 0 && hypot((x - downX).toDouble(), (y - downY).toDouble()) > 16f * dp) {
                    val prev = pressedIndex
                    pressedIndex = -1
                    animateSlotScale(prev, 1f)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val idx = pressedIndex
                pressedIndex = -1
                if (idx >= 0) animateSlotScale(idx, 1f)
                if (idx in actions.indices && hitIndex(x) == idx) {
                    actions[idx].onClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (pressedIndex >= 0) {
                    val prev = pressedIndex
                    pressedIndex = -1
                    animateSlotScale(prev, 1f)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

internal class ContactsMoreOverlay private constructor(
    context: Context,
    private val scheme: MaterialMonetScheme,
    private val items: List<ContactsShortcutAction>,
    private val blurredTargets: List<View>,
    private val onDismissed: () -> Unit
) : FrameLayout(context) {

    private val dp = resources.displayMetrics.density
    private val scrimView: View
    private val stackCol: LinearLayout
    private val closeBtn: CloseAnchorView
    private val animatedRows = ArrayList<View>()
    private var animProgress = 0f
    private var targetProgress = 0f
    private var progressAnimator: ValueAnimator? = null
    private var pendingAfterDismiss: (() -> Unit)? = null
    private var lastBlurBucket = 0
    private var removed = false

    companion object {
        private const val TAG_OVERLAY = "dx_contacts_more_overlay"
        private const val TAG_BG_LAYER = "dx_global_bg_layer"

        fun show(
            activity: Activity,
            scheme: MaterialMonetScheme,
            items: List<ContactsShortcutAction>
        ): Boolean {
            val decor = activity.window?.decorView as? ViewGroup ?: return false
            if (items.isEmpty()) return false

            val existing = decor.findViewWithTag<ContactsMoreOverlay>(TAG_OVERLAY)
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

            val overlay = ContactsMoreOverlay(
                context = activity,
                scheme = scheme,
                items = items,
                blurredTargets = blurredTargets,
                onDismissed = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        for (t in blurredTargets) {
                            try {
                                t.setRenderEffect(null)
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    decor.findViewWithTag<View>(TAG_OVERLAY)?.let { decor.removeView(it) }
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
            val existing = decor.findViewWithTag<ContactsMoreOverlay>(TAG_OVERLAY)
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

        val dark = scheme.isDark
        val primaryCol = scheme.primary
        val onPrimaryCol = scheme.onPrimary
        val pillBg = withAlpha(scheme.cardSurface, 0xF5)
        val pillStroke = withAlpha(scheme.outlineVariant, if (dark) 0x99 else 0x80)
        val pillTextCol = scheme.onSurface
        val circleBg = withAlpha(scheme.fabContainer, 0xF8)
        val circleIconCol = scheme.onFabContainer

        val scrimColor = if (dark) {
            withAlpha(scheme.topAppBarSurface, 0x72)
        } else {
            withAlpha(scheme.canvasSurface, 0x48)
        }
        scrimView = View(context).apply {
            setBackgroundColor(scrimColor)
            alpha = 0f
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            setOnClickListener { dismissAnimated(null) }
        }
        addView(scrimView)

        val screenW = resources.displayMetrics.widthPixels
        val screenH = resources.displayMetrics.heightPixels
        val fabDiam = (screenH * 0.058f).toInt().coerceIn((44f * dp).toInt(), (54f * dp).toInt())
        val circleDiam = (screenH * 0.052f).toInt().coerceIn((40f * dp).toInt(), (48f * dp).toInt())
        val rowGap = (screenH * 0.011f).toInt().coerceIn((7f * dp).toInt(), (11f * dp).toInt())
        val rightEdgeMargin = ((screenW * 0.15875f) - fabDiam * 0.5f).toInt()
            .coerceIn((screenW * 0.042f).toInt(), (screenW * 0.14f).toInt())
        val topAnchorMargin = (screenH * 0.178f).toInt()

        stackCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            clipChildren = false
            clipToPadding = false
            layoutParams = LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                marginEnd = rightEdgeMargin
                topMargin = topAnchorMargin
            }
        }

        closeBtn = CloseAnchorView(context, primaryCol, onPrimaryCol).apply {
            elevation = 5f * dp
            layoutParams = LinearLayout.LayoutParams(fabDiam, fabDiam).apply {
                bottomMargin = (4f * dp).toInt()
            }
            attachPressScale(this, 0.88f)
            setOnClickListener { dismissAnimated(null) }
        }
        stackCol.addView(closeBtn)

        val dashWrap = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(fabDiam, (12f * dp).toInt()).apply {
                bottomMargin = (4f * dp).toInt()
            }
        }
        dashWrap.addView(View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 1f * dp
                setColor(withAlpha(pillTextCol, 0x55))
            }
            layoutParams = FrameLayout.LayoutParams((18f * dp).toInt(), (1.8f * dp).toInt().coerceAtLeast(2), Gravity.CENTER)
        })
        stackCol.addView(dashWrap)
        animatedRows.add(dashWrap)

        for (action in items) {
            val row = buildCapsuleRow(
                action = action,
                pillBg = pillBg,
                pillStroke = pillStroke,
                pillTextCol = pillTextCol,
                circleBg = circleBg,
                circleStroke = pillStroke,
                iconTint = circleIconCol,
                fabDiam = fabDiam,
                circleDiam = circleDiam,
                rowGap = rowGap
            )
            stackCol.addView(row)
            animatedRows.add(row)
        }

        addView(stackCol)
        applyProgress(0f)
    }

    private fun buildCapsuleRow(
        action: ContactsShortcutAction,
        pillBg: Int,
        pillStroke: Int,
        pillTextCol: Int,
        circleBg: Int,
        circleStroke: Int,
        iconTint: Int,
        fabDiam: Int,
        circleDiam: Int,
        rowGap: Int
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT,
                LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = rowGap
            }
            attachPressScale(this, 0.94f)
            setOnClickListener {
                dismissAnimated { action.onClick() }
            }
        }

        val pillBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (35f * dp).toInt()
            setPadding((17f * dp).toInt(), (6.5f * dp).toInt(), (17f * dp).toInt(), (6.5f * dp).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f * dp
                setColor(pillBg)
                setStroke((1f * dp).toInt().coerceAtLeast(1), pillStroke)
            }
            elevation = 3f * dp
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginEnd = (12f * dp).toInt()
            }
        }
        pillBox.addView(TextView(context).apply {
            text = action.label
            textSize = 13.5f
            setTextColor(pillTextCol)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        })
        val badge = action.badgeText?.trim()?.takeIf { it.isNotEmpty() }
        if (badge != null) {
            pillBox.addView(TextView(context).apply {
                text = badge
                textSize = 10f
                setTextColor(scheme.badgeText)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                minWidth = (17f * dp).toInt()
                setPadding((5f * dp).toInt(), (1f * dp).toInt(), (5f * dp).toInt(), (1f * dp).toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 999f * dp
                    setColor(scheme.badgeBg)
                }
                layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, (17f * dp).toInt()).apply {
                    marginStart = (7f * dp).toInt()
                }
            })
        } else if (action.hasRedDot) {
            pillBox.addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(scheme.badgeBg)
                }
                layoutParams = LinearLayout.LayoutParams((7f * dp).toInt(), (7f * dp).toInt()).apply {
                    marginStart = (7f * dp).toInt()
                }
            })
        }

        val circleHolder = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(fabDiam, circleDiam)
        }
        val circle = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(circleBg)
                setStroke((1f * dp).toInt().coerceAtLeast(1), circleStroke)
            }
            elevation = 4f * dp
            layoutParams = FrameLayout.LayoutParams(circleDiam, circleDiam, Gravity.CENTER)
        }
        circle.addView(CapsuleGlyphView(context, action.kind, iconTint).apply {
            val iconPx = (22f * dp).toInt()
            layoutParams = FrameLayout.LayoutParams(iconPx, iconPx, Gravity.CENTER)
        })
        circleHolder.addView(circle)

        row.addView(pillBox)
        row.addView(circleHolder)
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
        val btnScale = 0.86f + 0.14f * (1f - (1f - animProgress) * (1f - animProgress))
        closeBtn.scaleX = btnScale
        closeBtn.scaleY = btnScale
        closeBtn.alpha = (animProgress * 2.2f).coerceIn(0f, 1f)

        val total = animatedRows.size
        if (total == 0) return
        val maxDelay = 0.50f
        val span = 1f - maxDelay

        for (i in 0 until total) {
            val row = animatedRows[i]
            val delay = if (total > 1) maxDelay * (i.toFloat() / (total - 1).toFloat()) else 0f
            val local = ((animProgress - delay) / span).coerceIn(0f, 1f)
            val inv = 1f - local
            val ease = 1f - inv * inv * inv
            val overshoot = if (targetProgress >= 0.5f) {
                kotlin.math.sin(local * Math.PI).toFloat() * (1f - local) * 0.12f
            } else {
                0f
            }
            val eff = ease + overshoot
            val travelY = (50f + i * 12f) * dp
            row.alpha = (ease * 1.15f).coerceIn(0f, 1f)
            row.translationY = -(1f - eff) * travelY
            val sc = (0.82f + 0.18f * eff).coerceIn(0.80f, 1.03f)
            row.scaleX = sc
            row.scaleY = sc

            if (row is LinearLayout && row.childCount >= 2) {
                val pillChild = row.getChildAt(0)
                val pillLocal = ((local - 0.14f) / 0.86f).coerceIn(0f, 1f)
                val pInv = 1f - pillLocal
                val pEase = 1f - pInv * pInv * pInv
                pillChild.alpha = pEase
                pillChild.translationX = (1f - pEase) * 24f * dp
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

    private class CloseAnchorView(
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
            val r = min(cx, cy)
            canvas.drawCircle(cx, cy, r, bgPaint)
            DotLineIcons.draw(
                canvas, DotLineGlyph.PLUS, cx, cy, 24f * dp, fgColor,
                strokePaint, fillPaint, path, rect, strokeScale = 1.05f
            )
        }
    }

    private class CapsuleGlyphView(
        context: Context,
        private val kind: ContactsShortcutKind,
        private val color: Int
    ) : View(context) {
        private val dp = resources.displayMetrics.density
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val accentFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tmpPath = Path()
        private val tmpRect = RectF()

        override fun onDraw(canvas: Canvas) {
            val size = min(width, height).toFloat()
            if (size <= 0f) return
            ContactsMonetIcons.draw(
                canvas = canvas,
                kind = kind,
                cx = width * 0.5f,
                cy = height * 0.5f,
                size = size,
                primaryColor = color,
                dp = dp,
                strokePaint = strokePaint,
                fillPaint = fillPaint,
                accentFillPaint = accentFillPaint,
                tmpPath = tmpPath,
                tmpRect = tmpRect
            )
        }
    }
}
