package com.example.dx.ui.components

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.ui.panel.MiuiPalette
import kotlin.math.abs

class DotLineSonnerHost(context: Context) : FrameLayout(context) {

    enum class Tone { INFO, SUCCESS, WARN }

    private data class ToastEntry(
        val view: View,
        val dismissRunnable: Runnable
    )

    private val dp = resources.displayMetrics.density
    private fun dpPx(v: Int): Int = (v * dp + 0.5f).toInt()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeToasts = ArrayList<ToastEntry>()
    private val sonnerEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)

    init {
        clipChildren = false
        clipToPadding = false
        isClickable = false
        isFocusable = false
    }

    fun show(
        message: String,
        palette: MiuiPalette,
        tone: Tone = Tone.INFO,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        durationMs: Long = 2300L
    ) {
        if (message.isBlank()) return
        val dotColor = when (tone) {
            Tone.SUCCESS -> palette.successText
            Tone.WARN -> palette.warnText
            Tone.INFO -> palette.primary
        }

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(14), dpPx(11), dpPx(14), dpPx(11))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 15f * dp
                setColor(palette.cardBg)
                setStroke(dpPx(1), palette.divider)
            }
            elevation = 6f * dp
            alpha = 0f
            translationY = 28f * dp
            scaleX = 0.94f
            scaleY = 0.94f
        }

        pill.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(7), dpPx(7)).apply {
                marginEnd = dpPx(9)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
        })

        pill.addView(TextView(context).apply {
            text = message
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })

        lateinit var entry: ToastEntry
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            pill.addView(TextView(context).apply {
                text = actionLabel
                textSize = 12f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(palette.onPrimary)
                setPadding(dpPx(10), dpPx(5), dpPx(10), dpPx(5))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 9f * dp
                    setColor(palette.primary)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dpPx(10) }
                setOnClickListener {
                    dismissEntry(entry, swipeDir = 0f)
                    onAction()
                }
            })
        }

        val lp = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            leftMargin = dpPx(14)
            rightMargin = dpPx(14)
            bottomMargin = dpPx(14)
        }
        addView(pill, lp)

        val dismissRun = Runnable { dismissEntry(entry, swipeDir = 0f) }
        entry = ToastEntry(pill, dismissRun)
        activeToasts.add(0, entry)

        var downX = 0f
        pill.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    mainHandler.removeCallbacks(dismissRun)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    v.translationX = dx
                    v.alpha = (1f - abs(dx) / (180f * dp)).coerceIn(0.2f, 1f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = ev.rawX - downX
                    if (abs(dx) > 72f * dp) {
                        dismissEntry(entry, swipeDir = if (dx >= 0f) 1f else -1f)
                    } else {
                        v.animate().translationX(0f).alpha(1f).setDuration(180L).setInterpolator(sonnerEase).start()
                        mainHandler.postDelayed(dismissRun, durationMs)
                    }
                    true
                }
                else -> false
            }
        }

        while (activeToasts.size > 3) {
            val oldest = activeToasts.last()
            dismissEntry(oldest, swipeDir = 0f)
        }

        relayoutStack()
        mainHandler.postDelayed(dismissRun, durationMs)
    }

    private fun relayoutStack() {
        for (i in activeToasts.indices) {
            val v = activeToasts[i].view
            val targetScale = (1f - i * 0.055f).coerceAtLeast(0.84f)
            val targetTy = -i * 11f * dp
            val targetAlpha = (1f - i * 0.22f).coerceAtLeast(0.45f)
            v.z = (10 - i) * dp
            v.animate().cancel()
            v.animate()
                .translationY(targetTy)
                .scaleX(targetScale)
                .scaleY(targetScale)
                .alpha(targetAlpha)
                .setDuration(320L)
                .setInterpolator(sonnerEase)
                .start()
        }
    }

    private fun dismissEntry(entry: ToastEntry, swipeDir: Float) {
        mainHandler.removeCallbacks(entry.dismissRunnable)
        if (!activeToasts.remove(entry)) return
        val v = entry.view
        v.animate().cancel()
        val anim = v.animate()
            .alpha(0f)
            .setDuration(220L)
            .setInterpolator(sonnerEase)
        if (swipeDir != 0f) {
            anim.translationX(swipeDir * 240f * dp)
        } else {
            anim.translationY(24f * dp).scaleX(0.92f).scaleY(0.92f)
        }
        anim.setListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                removeView(v)
            }
        }).start()
        relayoutStack()
    }

    override fun onDetachedFromWindow() {
        for (e in activeToasts) mainHandler.removeCallbacks(e.dismissRunnable)
        activeToasts.clear()
        super.onDetachedFromWindow()
    }
}
