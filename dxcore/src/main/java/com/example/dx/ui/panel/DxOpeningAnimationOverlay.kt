package com.example.dx.ui.panel

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import com.example.dx.feature.FeatureManager
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object DxOpeningAnimationOverlay {

    private const val TAG = "OpeningAnim"
    const val DURATION_MS = 5000L
    const val DURATION_SEC = 5.0f
    const val TAP_READY_SEC = 4.55f
    const val AUDIO_ASSET_NAME = "audio/dx_opening_v1.m4a"
    const val FREE_ANTI_SCAM_NOTICE = "DX 为免费开源模块，付费均属诈骗"
    const val TARGET_VOLUME_RATIO = 0.20f

    fun computeTargetMediaVolume(maxVol: Int): Int {
        if (maxVol <= 0) return 0
        return (maxVol * TARGET_VOLUME_RATIO).roundToInt().coerceIn(1, maxVol)
    }

    fun shouldPlayAudio(config: DxConfig, forcePreview: Boolean): Boolean = true

    fun shouldPlayHaptics(config: DxConfig, forcePreview: Boolean): Boolean = true

    val DX_OPENING_V1_TIMINGS = longArrayOf(
        80L, 32L,
        128L, 24L,
        456L, 26L,
        164L, 26L,
        174L, 28L,
        182L, 32L,
        728L, 45L,
        135L, 55L,
        125L, 42L,
        98L, 95L,
        75L, 110L,
        75L, 115L,
        85L, 120L,
        460L, 58L,
        142L, 24L
    )

    val DX_OPENING_V1_AMPLITUDES = intArrayOf(
        0, 85,
        0, 35,
        0, 50,
        0, 68,
        0, 88,
        0, 110,
        0, 48,
        0, 78,
        0, 155,
        0, 46,
        0, 68,
        0, 96,
        0, 128,
        0, 185,
        0, 60
    )

    @Volatile
    private var showingDialogRef: WeakReference<Dialog?> = WeakReference(null)

    fun shouldAutoPlay(config: DxConfig): Boolean =
        config.isDisclaimerAccepted() &&
            config.isOpeningAnimEnabled() &&
            !config.isOpeningAnimShown()

    fun playIfNeeded(
        activity: Activity,
        featureManager: FeatureManager,
        onFinished: (() -> Unit)? = null
    ) {
        if (!shouldAutoPlay(featureManager.config)) {
            onFinished?.invoke()
            return
        }
        show(activity, featureManager, forcePreview = false, onFinished = onFinished)
    }

    fun show(
        activity: Activity,
        featureManager: FeatureManager,
        forcePreview: Boolean = false,
        onFinished: (() -> Unit)? = null
    ) {
        if (activity.isFinishing || activity.isDestroyed) {
            onFinished?.invoke()
            return
        }
        val existing = showingDialogRef.get()
        if (existing != null && existing.isShowing) {
            return
        }
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) {
                onFinished?.invoke()
                return@runOnUiThread
            }
            if (!forcePreview && !shouldAutoPlay(featureManager.config)) {
                onFinished?.invoke()
                return@runOnUiThread
            }
            val cur = showingDialogRef.get()
            if (cur != null && cur.isShowing) return@runOnUiThread
            showInternal(activity, featureManager, forcePreview, onFinished)
        }
    }

    private fun showInternal(
        activity: Activity,
        featureManager: FeatureManager,
        forcePreview: Boolean,
        onFinished: (() -> Unit)?
    ) {
        val cfg = featureManager.config
        if (!forcePreview) {

            cfg.setOpeningAnimShown(true)
        }

        val finishDispatched = AtomicBoolean(false)
        fun dispatchFinishOnce() {
            if (finishDispatched.compareAndSet(false, true)) {
                onFinished?.invoke()
            }
        }

        val mediaPlayerRef = AtomicReference<MediaPlayer?>(null)
        var vibrator: Vibrator? = null
        var animator: ValueAnimator? = null
        var idleAnimator: ValueAnimator? = null
        var canvasView: ConstellationCanvasView? = null
        val savedVolumeState = AtomicReference<SavedVolumeState?>(null)
        val cleanedUp = AtomicBoolean(false)

        fun restoreSavedVolumeOnce() {
            val saved = savedVolumeState.getAndSet(null) ?: return
            try {
                saved.audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, saved.previousVolume, 0)
                if (saved.wasMuted && saved.previousVolume > 0) {
                    saved.audioManager.adjustStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_MUTE,
                        0
                    )
                }
            } catch (_: Throwable) {}
        }

        fun stopHardwareAndResources() {
            if (!cleanedUp.compareAndSet(false, true)) return
            try { animator?.cancel() } catch (_: Throwable) {}
            animator = null
            try { idleAnimator?.cancel() } catch (_: Throwable) {}
            idleAnimator = null
            try { vibrator?.cancel() } catch (_: Throwable) {}
            vibrator = null
            try {
                mediaPlayerRef.getAndSet(null)?.let { mp ->
                    try { if (mp.isPlaying) mp.stop() } catch (_: Throwable) {}
                    try { mp.release() } catch (_: Throwable) {}
                }
            } catch (_: Throwable) {}

            restoreSavedVolumeOnce()
            try { canvasView?.releaseResources() } catch (_: Throwable) {}
            showingDialogRef = WeakReference(null)
        }

        try {
            val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
            dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
            dialog.setCancelable(false)
            dialog.setCanceledOnTouchOutside(false)

            val root = FrameLayout(activity).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                setBackgroundColor(Color.TRANSPARENT)
                isClickable = true
                isFocusable = true
            }

            val isNewUser = !forcePreview && !cfg.isOnboardingCompleted()
            val continuePromptText = when {
                forcePreview -> "轻触屏幕 · 关闭预览"
                isNewUser -> "轻触屏幕 · 进入新手引导"
                else -> "轻触屏幕 · 进入主界面"
            }

            val view = ConstellationCanvasView(activity, continuePromptText)
            canvasView = view
            root.addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )

            val dp = activity.resources.displayMetrics.density.coerceAtLeast(1.5f)
            val dpPx: (Int) -> Int = { v -> (v * dp + 0.5f).toInt() }
            val topSafeMargin = resolveTopInsetPx(activity, dpPx(44))

            var tapReady = false

            fun dismissCleanly(smoothFade: Boolean) {
                stopHardwareAndResources()
                if (smoothFade && root.alpha > 0.05f && dialog.isShowing) {
                    root.animate()
                        .alpha(0f)
                        .setDuration(220L)
                        .withEndAction {
                            try { if (dialog.isShowing) dialog.dismiss() } catch (_: Throwable) {}
                            dispatchFinishOnce()
                        }
                        .start()
                } else {
                    try { if (dialog.isShowing) dialog.dismiss() } catch (_: Throwable) {}
                    dispatchFinishOnce()
                }
            }

            val tapHandler = View.OnClickListener {
                if (tapReady) {
                    dismissCleanly(smoothFade = true)
                }
            }
            root.setOnClickListener(tapHandler)
            view.isClickable = true
            view.setOnClickListener(tapHandler)

            val skipPill = TextView(activity).apply {
                text = "跳过"
                textSize = 13f
                setTextColor(Color.argb(215, 30, 41, 59))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dpPx(15), dpPx(7), dpPx(15), dpPx(7))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpPx(20).toFloat()
                    setColor(Color.argb(180, 255, 255, 255))
                    setStroke(max(1, dpPx(1)), Color.argb(46, 20, 22, 27))
                }
                alpha = 0f
                isEnabled = false
                setOnClickListener {
                    dismissCleanly(smoothFade = true)
                }
            }
            val skipLp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = topSafeMargin
                marginEnd = dpPx(18)
            }
            root.addView(skipPill, skipLp)

            dialog.setContentView(root)
            dialog.window?.apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setDimAmount(0f)
                addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    attributes = attributes.apply {
                        layoutInDisplayCutoutMode =
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
                @Suppress("DEPRECATION")
                statusBarColor = Color.TRANSPARENT
                @Suppress("DEPRECATION")
                navigationBarColor = Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setDecorFitsSystemWindows(false)
                    insetsController?.setSystemBarsAppearance(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                try {
                    dialog.onBackInvokedDispatcher.registerOnBackInvokedCallback(
                        OnBackInvokedDispatcher.PRIORITY_OVERLAY
                    ) {
                        dismissCleanly(smoothFade = true)
                    }
                } catch (_: Throwable) {}
            }

            dialog.setOnDismissListener {
                stopHardwareAndResources()
                dispatchFinishOnce()
            }

            showingDialogRef = WeakReference(dialog)
            dialog.show()

            if (shouldPlayAudio(cfg, forcePreview)) {
                startForced20PctAudio(
                    context = activity,
                    featureManager = featureManager,
                    mediaPlayerRef = mediaPlayerRef,
                    savedVolumeState = savedVolumeState,
                    onRestoreVolume = ::restoreSavedVolumeOnce
                )
            }

            if (shouldPlayHaptics(cfg, forcePreview)) {
                vibrator = startSyncedHaptics(activity)
            }

            var skipRevealed = false
            val anim = ValueAnimator.ofFloat(0f, DURATION_SEC).apply {
                duration = DURATION_MS
                interpolator = LinearInterpolator()
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    view.setTimeSec(t)
                    if (!skipRevealed && t >= 1.15f) {
                        skipRevealed = true
                        skipPill.isEnabled = true
                        skipPill.animate().alpha(1f).setDuration(260L).start()
                    }
                    if (!tapReady && t >= TAP_READY_SEC) {
                        tapReady = true
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        tapReady = true

                        if (!cleanedUp.get() && dialog.isShowing) {
                            val idle = ValueAnimator.ofFloat(0f, 1000f).apply {
                                duration = 1_000_000L
                                repeatCount = ValueAnimator.INFINITE
                                interpolator = LinearInterpolator()
                                addUpdateListener { iv ->
                                    view.setHoldPhaseSec(iv.animatedValue as Float)
                                }
                            }
                            idleAnimator = idle
                            idle.start()
                        }
                    }
                })
            }
            animator = anim
            anim.start()
            DxLog.i(TAG, "Playing 5.0s Constellation opening animation (preview=$forcePreview, newUser=$isNewUser)")
        } catch (t: Throwable) {
            DxLog.e(TAG, "Failed showing opening animation: ${t.message}", t)
            stopHardwareAndResources()
            dispatchFinishOnce()
        }
    }

    private fun resolveTopInsetPx(activity: Activity, fallbackPx: Int): Int {
        return try {
            val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
            val sb = if (resId > 0) activity.resources.getDimensionPixelSize(resId) else fallbackPx
            sb + (activity.resources.displayMetrics.density * 14f).roundToInt()
        } catch (_: Throwable) {
            fallbackPx
        }
    }

    private data class SavedVolumeState(
        val audioManager: AudioManager,
        val previousVolume: Int,
        val wasMuted: Boolean
    )

    private fun startForced20PctAudio(
        context: Context,
        featureManager: FeatureManager,
        mediaPlayerRef: AtomicReference<MediaPlayer?>,
        savedVolumeState: AtomicReference<SavedVolumeState?>,
        onRestoreVolume: () -> Unit
    ) {
        var systemVolumeApplied = false
        var unmuted = false
        var amRef: AudioManager? = null
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            amRef = am
            if (am != null) {
                val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val prevVol = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val wasMuted = am.isStreamMute(AudioManager.STREAM_MUSIC)
                val targetVol = computeTargetMediaVolume(maxVol)
                if (maxVol > 0 && targetVol > 0) {
                    if (wasMuted) {
                        try {
                            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                            unmuted = true
                        } catch (_: Throwable) {}
                    }
                    am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                    savedVolumeState.set(SavedVolumeState(am, prevVol, wasMuted))
                    systemVolumeApplied = true
                }
            }
        } catch (t: Throwable) {
            if (unmuted) {
                try {
                    amRef?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                } catch (_: Throwable) {}
            }
            DxLog.w(TAG, "STREAM_MUSIC 20% override skipped (DND/policy): ${t.message}")
        }

        val mp = try {
            val bytes = featureManager.assetLoader?.readAssetBytes(AUDIO_ASSET_NAME)
            if (bytes == null || bytes.isEmpty()) {
                DxLog.w(TAG, "Opening audio asset missing: $AUDIO_ASSET_NAME")
                null
            } else {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )

                    val gain = if (systemVolumeApplied) 1.0f else TARGET_VOLUME_RATIO
                    setVolume(gain, gain)
                    setDataSource(ByteArrayMediaDataSource(bytes))
                    setOnErrorListener { player, what, extra ->
                        DxLog.w(TAG, "Opening audio MediaPlayer error what=$what extra=$extra")
                        mediaPlayerRef.compareAndSet(player, null)
                        try { player.release() } catch (_: Throwable) {}
                        onRestoreVolume()
                        true
                    }
                    setOnCompletionListener { player ->
                        mediaPlayerRef.compareAndSet(player, null)
                        try { player.release() } catch (_: Throwable) {}
                        onRestoreVolume()
                    }
                    mediaPlayerRef.set(this)
                    prepare()
                    start()
                }
            }
        } catch (t: Throwable) {
            mediaPlayerRef.getAndSet(null)?.let { failed ->
                try { failed.release() } catch (_: Throwable) {}
            }
            DxLog.w(TAG, "Opening audio playback skipped safely: ${t.message}")
            null
        }
        if (mp == null) {
            onRestoreVolume()
        }
    }

    private fun startSyncedHaptics(context: Context): Vibrator? {
        return try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return null

            if (!vib.hasVibrator()) return null

            val effect = if (vib.hasAmplitudeControl()) {
                VibrationEffect.createWaveform(DX_OPENING_V1_TIMINGS, DX_OPENING_V1_AMPLITUDES, -1)
            } else {

                VibrationEffect.createWaveform(DX_OPENING_V1_TIMINGS, -1)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_MEDIA)
                    .build()
                vib.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, audioAttrs)
            }
            vib
        } catch (t: Throwable) {
            DxLog.w(TAG, "Opening haptics skipped safely: ${t.message}")
            null
        }
    }

    private class ByteArrayMediaDataSource(private val data: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position < 0L || position >= data.size) return -1
            val remaining = data.size - position.toInt()
            val toRead = min(size, remaining)
            System.arraycopy(data, position.toInt(), buffer, offset, toRead)
            return toRead
        }

        override fun getSize(): Long = data.size.toLong()
        override fun close() = Unit
    }

    private class ConstellationCanvasView(
        context: Context,
        private val continuePromptText: String
    ) : View(context) {

        private data class NodeSpec(
            val angleDeg: Float,
            val radiusDp: Float,
            val nodeR: Float,
            val r: Int,
            val g: Int,
            val b: Int,
            val hasChord: Boolean,
            val hasSat: Boolean
        )

        private data class NodePos(
            val x: Float,
            val y: Float,
            val rCur: Float,
            val r: Int,
            val g: Int,
            val b: Int,
            val s: Float,
            val hasChord: Boolean,
            val hasSat: Boolean,
            val idx: Int
        )

        companion object {
            private const val DW = 540f
            private const val DH = 960f
            private const val INK_R = 20
            private const val INK_G = 22
            private const val INK_B = 27
            private const val SLATE_R = 100
            private const val SLATE_G = 116
            private const val SLATE_B = 139

            private val NODES = arrayOf(
                NodeSpec(-150f, 184f, 10.6f, 20, 22, 27, true, true),
                NodeSpec(-124f, 132f, 4.4f, 100, 116, 139, false, false),
                NodeSpec(-96f, 166f, 5.6f, 20, 22, 27, true, false),
                NodeSpec(-72f, 154f, 9.2f, 37, 99, 235, true, true),
                NodeSpec(-46f, 108f, 4.0f, 20, 22, 27, false, false),
                NodeSpec(-18f, 194f, 12.2f, 20, 22, 27, true, false),
                NodeSpec(14f, 146f, 6.2f, 245, 158, 11, false, true),
                NodeSpec(42f, 198f, 11.2f, 20, 22, 27, true, false),
                NodeSpec(68f, 126f, 4.8f, 16, 185, 129, false, false),
                NodeSpec(96f, 178f, 8.6f, 225, 29, 72, true, false),
                NodeSpec(124f, 118f, 4.2f, 100, 116, 139, false, false),
                NodeSpec(144f, 164f, 7.8f, 20, 22, 27, true, false),
                NodeSpec(168f, 176f, 9.4f, 20, 22, 27, false, false),
                NodeSpec(-174f, 98f, 4.6f, 20, 22, 27, false, false)
            )
        }

        private var timeSec: Float = 0f
        private var holdPhaseSec: Float = 0f
        private var backdropBitmap: Bitmap? = null
        private val dstRect = RectF()
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
        }
        private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }

        private val ribbonX = FloatArray(73)
        private val ribbonY = FloatArray(73)
        private val arcX = FloatArray(45)
        private val arcY = FloatArray(45)
        private val nodePosList = ArrayList<NodePos>(14)
        private val tmpPath = Path()

        private val noticePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val pillRect = RectF()

        fun setTimeSec(t: Float) {
            timeSec = t.coerceIn(0f, DURATION_SEC)
            invalidate()
        }

        fun setHoldPhaseSec(phase: Float) {
            holdPhaseSec = phase
            invalidate()
        }

        fun releaseResources() {
            val bmp = backdropBitmap
            backdropBitmap = null
            if (bmp != null && !bmp.isRecycled) {
                try { bmp.recycle() } catch (_: Throwable) {}
            }
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (w <= 0 || h <= 0) return
            dstRect.set(0f, 0f, w.toFloat(), h.toFloat())
            releaseResources()
            backdropBitmap = buildBackdropBitmap(w, h)
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            releaseResources()
        }

        private fun buildBackdropBitmap(viewW: Int, viewH: Int): Bitmap {

            val bw = 270
            val bh = max(270, (bw.toFloat() * viewH / viewW.coerceAtLeast(1)).roundToInt().coerceAtMost(720))
            val pixels = IntArray(bw * bh)
            val step = 12f
            var idx = 0
            for (py in 0 until bh) {
                val ny = py.toFloat() / bh
                val ry = (ny - 0.62f) / 0.56f
                val skyMaskY = clamp((0.56f - ny) / 0.46f)
                val peachMaskY = clamp((0.64f - ny) / 0.52f)
                val lavMaskY = clamp((0.36f - ny) / 0.36f)
                val dyDot = abs(((py + step * 0.5f) % step) - step * 0.5f)
                val nyEdge = ((ny - 0.5f) * 1.48f).let { it * it }
                for (px in 0 until bw) {
                    val nx = (px - bw * 0.5f) / (bw * 0.5f)
                    val rx = (px - bw * 0.5f) / (bw * 0.90f)
                    val dist = sqrt(rx * rx + ry * ry)

                    val skyBand = exp(-((dist - 0.93f) / 0.20f).let { it * it }) * skyMaskY
                    val peachBand = exp(-((dist - 0.72f) / 0.19f).let { it * it }) * peachMaskY
                    val lavBand = exp(-((dist - 1.06f) / 0.24f).let { it * it }) * lavMaskY

                    val sa = 0.38f * skyBand
                    val pa = 0.34f * peachBand
                    val la = 0.15f * lavBand

                    var r = 245f
                    var g = 246f
                    var b = 248f
                    r = r * (1f - sa) + 182f * sa
                    g = g * (1f - sa) + 222f * sa
                    b = b * (1f - sa) + 252f * sa

                    r = r * (1f - pa) + 254f * pa
                    g = g * (1f - pa) + 214f * pa
                    b = b * (1f - pa) + 182f * pa

                    r = r * (1f - la) + 218f * la
                    g = g * (1f - la) + 208f * la
                    b = b * (1f - la) + 252f * la

                    val dxDot = abs(((px + step * 0.5f) % step) - step * 0.5f)
                    val dr = sqrt(dxDot * dxDot + dyDot * dyDot)
                    if (dr < 0.72f) {
                        val edgeFade = clamp(1f - 0.45f * (nx * nx + nyEdge), 0.14f, 1f)
                        val dm = clamp((0.72f - dr) / 0.72f) * 0.068f * edgeFade
                        r = r * (1f - dm) + INK_R * dm
                        g = g * (1f - dm) + INK_G * dm
                        b = b * (1f - dm) + INK_B * dm
                    }

                    pixels[idx++] = Color.rgb(
                        r.roundToInt().coerceIn(0, 255),
                        g.roundToInt().coerceIn(0, 255),
                        b.roundToInt().coerceIn(0, 255)
                    )
                }
            }
            return Bitmap.createBitmap(pixels, bw, bh, Bitmap.Config.ARGB_8888)
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val bmp = backdropBitmap
            if (bmp != null && !bmp.isRecycled) {
                canvas.drawBitmap(bmp, null, dstRect, bitmapPaint)
            } else {
                canvas.drawColor(Color.rgb(245, 246, 248))
            }

            val t = timeSec

            if (t < 0.24f) {
                val inU = smootherstep(segT(t, 0f, 0.24f))
                fillPaint.color = Color.argb(((1f - inU) * 180f).roundToInt().coerceIn(0, 255), 250, 251, 253)
                canvas.drawRect(0f, 0f, w, h, fillPaint)
            }

            val s = min(w / DW, h / DH)
            val cx = w * 0.5f
            val cy = h * 0.48f
            val ecx = w * 0.5f
            val ecy = h * 0.425f

            if (t < 2.60f) {
                val pop = easeOutBack(segT(t, 0.06f, 0.46f), 2.05f)
                val burstIn = easeOutQuart(segT(t, 0.70f, 1.48f))
                val recoil = sin(segT(t, 2.02f, 2.20f) * PI.toFloat()) * 0.065f
                val collapse = easeInCubic(segT(t, 2.14f, 2.46f))
                val spread = clamp(burstIn * (1f + recoil)) * (1f - collapse)

                if (t in 0.08f..0.96f) {
                    val ru1 = segT(t, 0.08f, 0.78f)
                    val rr1 = lerp(12f, 104f, easeOutCubic(ru1)) * s
                    val ra1 = (135f * (1f - ru1).pow(1.75f)).roundToInt().coerceIn(0, 255)
                    if (ra1 > 2) {
                        strokePaint.color = Color.argb(ra1, INK_R, INK_G, INK_B)
                        strokePaint.strokeWidth = 1.15f * s
                        canvas.drawCircle(cx, cy, rr1, strokePaint)
                    }
                    if (t >= 0.22f) {
                        val ru2 = segT(t, 0.22f, 0.94f)
                        val rr2 = lerp(10f, 146f, easeOutCubic(ru2)) * s
                        val ra2 = (88f * (1f - ru2).pow(1.85f)).roundToInt().coerceIn(0, 255)
                        if (ra2 > 2) {
                            strokePaint.color = Color.argb(ra2, 37, 99, 235)
                            strokePaint.strokeWidth = 0.95f * s
                            canvas.drawCircle(cx, cy, rr2, strokePaint)
                        }
                    }
                    val tickU = sin(segT(t, 0.12f, 0.76f) * PI.toFloat())
                    if (tickU > 0.02f) {
                        strokePaint.color = Color.argb((76f * tickU).roundToInt(), SLATE_R, SLATE_G, SLATE_B)
                        strokePaint.strokeWidth = 0.85f * s
                        val d0 = (22f + 14f * (1f - tickU)) * s
                        val d1 = (34f + 18f * tickU) * s
                        canvas.drawLine(cx + d0, cy, cx + d1, cy, strokePaint)
                        canvas.drawLine(cx - d0, cy, cx - d1, cy, strokePaint)
                        canvas.drawLine(cx, cy + d0, cx, cy + d1, strokePaint)
                        canvas.drawLine(cx, cy - d0, cx, cy - d1, strokePaint)
                    }
                }

                if (spread > 0.04f) {
                    val guideA = (44f * min(1f, spread)).roundToInt().coerceIn(0, 255)
                    val outerR = 156f * spread * s
                    if (outerR > 4f) {
                        val dashOn = (2f * PI.toFloat() * outerR) / 48f * 0.45f
                        val dashOff = (2f * PI.toFloat() * outerR) / 48f * 0.55f
                        dashPaint.color = Color.argb(guideA, INK_R, INK_G, INK_B)
                        dashPaint.strokeWidth = 0.85f * s
                        dashPaint.pathEffect = DashPathEffect(floatArrayOf(dashOn, dashOff), (t - 0.70f) * 28f * s)
                        canvas.drawCircle(cx, cy, outerR, dashPaint)
                    }
                    strokePaint.color = Color.argb((guideA * 0.85f).roundToInt(), 37, 99, 235)
                    strokePaint.strokeWidth = 0.80f * s
                    canvas.drawCircle(cx, cy, 92f * spread * s, strokePaint)
                }

                nodePosList.clear()
                val orbitDrift = if (t > 0.70f) (t - 0.70f) * 0.22f else 0f
                val nodeRecoil = 1f + sin(segT(t, 2.02f, 2.18f) * PI.toFloat()) * 0.065f
                for (idx in NODES.indices) {
                    val n = NODES[idx]
                    val staggerOut = easeOutBack(segT(t, 0.70f + idx * 0.024f, 1.34f + idx * 0.024f), 1.32f)
                    val staggerIn = easeInCubic(segT(t, 2.12f + (13 - idx) * 0.011f, 2.43f + (13 - idx) * 0.005f))
                    val ns = clamp(staggerOut) * nodeRecoil * (1f - staggerIn)
                    val swirl = staggerIn.pow(1.4f) * 0.58f
                    val dirMul = if (idx % 2 == 0) 1f else -0.68f
                    val ang = Math.toRadians(n.angleDeg.toDouble()).toFloat() + orbitDrift * dirMul + swirl
                    val breathe = 1f + 0.028f * sin(t * 4.4f + idx * 0.65f) * min(1f, ns)
                    val px = cx + cos(ang) * n.radiusDp * ns * breathe * s
                    val py = cy + sin(ang) * n.radiusDp * ns * breathe * s
                    nodePosList.add(
                        NodePos(
                            x = px, y = py,
                            rCur = n.nodeR * (0.35f + 0.65f * min(1f, ns)) * s,
                            r = n.r, g = n.g, b = n.b,
                            s = ns, hasChord = n.hasChord, hasSat = n.hasSat, idx = idx
                        )
                    )
                }

                if (spread > 0.10f) {
                    strokePaint.strokeWidth = 0.80f * s
                    for (i in nodePosList.indices) {
                        val a = nodePosList[i]
                        if (!a.hasChord) continue
                        val b1 = nodePosList[(i + 2) % nodePosList.size]
                        val ca1 = (54f * min(1f, min(a.s, b1.s))).roundToInt()
                        if (ca1 > 2) {
                            strokePaint.color = Color.argb(ca1, SLATE_R, SLATE_G, SLATE_B)
                            canvas.drawLine(a.x, a.y, b1.x, b1.y, strokePaint)
                        }
                        val b2 = nodePosList[(i + 5) % nodePosList.size]
                        val ca2 = (24f * min(1f, min(a.s, b2.s))).roundToInt()
                        if (ca2 > 2) {
                            strokePaint.color = Color.argb(ca2, SLATE_R, SLATE_G, SLATE_B)
                            canvas.drawLine(a.x, a.y, b2.x, b2.y, strokePaint)
                        }
                    }
                }

                for (p in nodePosList) {
                    if (p.s <= 0.01f) continue
                    strokePaint.color = Color.argb((192f * min(1f, p.s * 1.35f)).roundToInt(), INK_R, INK_G, INK_B)
                    strokePaint.strokeWidth = 1.10f * s
                    canvas.drawLine(cx, cy, p.x, p.y, strokePaint)

                    val isAccent = !(p.r == INK_R && p.g == INK_G && p.b == INK_B)
                    if (isAccent && p.s > 0.20f) {
                        fillPaint.color = Color.argb((38f * min(1f, p.s)).roundToInt(), p.r, p.g, p.b)
                        canvas.drawCircle(p.x, p.y, p.rCur + 5.2f * s, fillPaint)
                        strokePaint.color = Color.argb((52f * min(1f, p.s)).roundToInt(), p.r, p.g, p.b)
                        strokePaint.strokeWidth = 0.75f * s
                        canvas.drawCircle(p.x, p.y, p.rCur + 9.0f * s, strokePaint)
                    }

                    fillPaint.color = Color.argb((255f * min(1f, p.s * 2.2f)).roundToInt(), p.r, p.g, p.b)
                    canvas.drawCircle(p.x, p.y, p.rCur, fillPaint)

                    if (p.hasSat && p.s > 0.40f) {
                        val satAng = t * 2.8f + p.idx * 1.7f
                        val satR = p.rCur + 11.5f * s
                        val sx = p.x + cos(satAng) * satR
                        val sy = p.y + sin(satAng) * satR
                        fillPaint.color = Color.argb((180f * clamp((p.s - 0.40f) / 0.40f)).roundToInt(), p.r, p.g, p.b)
                        canvas.drawCircle(sx, sy, 2.2f * s, fillPaint)
                    }
                }

                val hubFade = 1f - easeInCubic(segT(t, 2.48f, 2.60f))
                val hubR = (11.8f * pop - 3.6f * min(1f, spread) + 3.0f * collapse) * hubFade * s
                if (hubR > 0.4f) {
                    if (t in 2.34f..2.58f) {
                        val fu = segT(t, 2.34f, 2.58f)
                        strokePaint.color = Color.argb((145f * (1f - fu)).roundToInt(), 37, 99, 235)
                        strokePaint.strokeWidth = 1.35f * s
                        canvas.drawCircle(cx, cy, (10f + 46f * easeOutCubic(fu)) * s, strokePaint)
                        strokePaint.color = Color.argb((110f * (1f - fu)).roundToInt(), 6, 182, 212)
                        strokePaint.strokeWidth = 0.95f * s
                        canvas.drawCircle(cx, cy, (7f + 26f * easeOutCubic(fu)) * s, strokePaint)
                    }
                    fillPaint.color = Color.argb((255f * hubFade).roundToInt(), INK_R, INK_G, INK_B)
                    canvas.drawCircle(cx, cy, hubR, fillPaint)
                }
            }

            if (t in 2.44f..3.84f) {
                val beamU = easeOutCubic(segT(t, 2.45f, 2.78f))
                val fanU = easeInOutCubic(segT(t, 2.58f, 3.16f))
                val curlU = easeInOutCubic(segT(t, 3.10f, 3.68f))
                val emblemHandoff = 1f - smootherstep(segT(t, 3.62f, 3.82f))
                val ringTighten = smootherstep(segT(t, 3.34f, 3.70f))
                val eccAng = -PI.toFloat() * 0.35f + (t - 3.10f) * 1.35f
                val sweep = lerp(0.42f, 2f * PI.toFloat(), easeInOutCubic(curlU))
                val bMix = smootherstep(clamp(curlU * 1.32f))
                val xLeft = lerp(cx, -26f * s, easeOutCubic(segT(t, 2.52f, 2.94f)))
                val xRight = lerp(cx, w + 26f * s, beamU)
                val nSeg = ribbonX.size - 1

                for (k in 0 until 7) {
                    val rk = (k - 3f) / 3f
                    val hueShift = k * 0.088f
                    val ySpreadL = rk * 84f * easeInOutCubic(segT(t, 2.68f, 3.16f)) * s
                    val ySpreadR = rk * 134f * fanU * s
                    val waveL = sin(t * 4.2f + k * 0.65f) * 9.0f * fanU * (1f - curlU) * s
                    val archLift = -64f * fanU * (1f - 0.24f * abs(rk)) * s + waveL

                    val p0x = xLeft; val p0y = cy + ySpreadL
                    val p1x = lerp(xLeft, xRight, 0.33f); val p1y = cy + lerp(ySpreadL, ySpreadR, 0.36f) + archLift
                    val p2x = lerp(xLeft, xRight, 0.67f); val p2y = cy + lerp(ySpreadL, ySpreadR, 0.72f) + archLift * 0.84f
                    val p3x = xRight; val p3y = cy + ySpreadR

                    val ringR = lerp(66f + k * 14f, 59f + (k % 2) * 15f, ringTighten) * s
                    val eccDist = (1f - ringTighten) * (k - 3f) * 6.8f * s
                    val rcx = ecx + cos(eccAng) * eccDist
                    val rcy = ecy + sin(eccAng) * eccDist

                    val arcR = lerp((760f + k * 30f) * s, ringR, easeInOutCubic(curlU))
                    val archTopY = cy + rk * 102f * fanU * s - 48f * fanU * s
                    val arcCyOpen = archTopY + arcR
                    val curCx = lerp(w * 0.5f, rcx, curlU)
                    val curCy = lerp(arcCyOpen, rcy, easeInOutCubic(curlU))
                    val spinPhase = (t - 3.10f) * 1.72f + k * 0.14f

                    for (i in 0..nSeg) {
                        val u = i.toFloat() / nSeg
                        val m = 1f - u
                        val bx = m * m * m * p0x + 3f * m * m * u * p1x + 3f * m * u * u * p2x + u * u * u * p3x
                        val by = m * m * m * p0y + 3f * m * m * u * p1y + 3f * m * u * u * p2y + u * u * u * p3y
                        val theta = -PI.toFloat() * 0.5f + (u - 0.5f) * sweep + spinPhase * curlU
                        val ox = curCx + cos(theta) * arcR
                        val oy = curCy + sin(theta) * arcR
                        ribbonX[i] = lerp(bx, ox, bMix)
                        ribbonY[i] = lerp(by, oy, bMix)
                    }

                    val baseAlpha = (255f * emblemHandoff).roundToInt().coerceIn(0, 255)
                    if (baseAlpha > 2) {
                        val baseW = lerp(3.2f, 2.0f, curlU) * s
                        for (i in 0 until nSeg) {
                            val u = (i + 0.5f) / nSeg
                            val phase = ((u * 1.15f + hueShift - (t - 2.48f) * 0.52f) % 1f + 1f) % 1f
                            val sc = spectralColorInt(phase)
                            val inkMix = clamp(0.10f + 0.42f * abs(u - 0.48f) * (1f - 0.42f * curlU))
                            val blended = blendColor(sc, Color.rgb(INK_R, INK_G, INK_B), inkMix)
                            strokePaint.color = Color.argb(baseAlpha, Color.red(blended), Color.green(blended), Color.blue(blended))
                            strokePaint.strokeWidth = baseW * (0.82f + 0.18f * sin(u * PI.toFloat()))
                            canvas.drawLine(ribbonX[i], ribbonY[i], ribbonX[i + 1], ribbonY[i + 1], strokePaint)
                        }
                    }

                    if (fanU > 0.08f && emblemHandoff > 0.15f) {
                        val beadU = clamp(segT(t, 2.62f + k * 0.04f, 3.55f + k * 0.02f))
                        val bi = (beadU * nSeg).roundToInt().coerceIn(0, nSeg)
                        val bcol = spectralColorInt((beadU + hueShift) % 1f)
                        val ba = (215f * emblemHandoff * sin(beadU * PI.toFloat())).roundToInt().coerceIn(0, 255)
                        if (ba > 6) {
                            fillPaint.color = Color.argb(ba, Color.red(bcol), Color.green(bcol), Color.blue(bcol))
                            canvas.drawCircle(ribbonX[bi], ribbonY[bi], 3.6f * s, fillPaint)
                        }
                    }
                }

                if (fanU < 0.78f && xLeft > -18f * s) {
                    val dotA = (255f * (1f - segT(t, 2.74f, 2.94f))).roundToInt().coerceIn(0, 255)
                    if (dotA > 2) {
                        val drNode = 8.4f * (1f - 0.25f * fanU) * s
                        fillPaint.color = Color.argb((dotA * 0.88f).roundToInt(), 245, 246, 248)
                        canvas.drawCircle(xLeft, cy, drNode + 3.0f * s, fillPaint)
                        fillPaint.color = Color.argb(dotA, INK_R, INK_G, INK_B)
                        canvas.drawCircle(xLeft, cy, drNode, fillPaint)
                    }
                }
            }

            if (t >= 3.58f) {
                val emIn = easeOutCubic(segT(t, 3.58f, 3.96f))
                val emScale = lerp(1.15f, 1.0f, easeOutBack(segT(t, 3.58f, 4.06f), 1.18f))
                val vis = emIn
                val liveT = t + holdPhaseSec

                val haloIn = easeOutCubic(segT(t, 3.60f, 4.30f))
                val haloBreath = 0.78f + 0.22f * sin((liveT - 3.60f) * 1.45f)
                val haloA = 0.44f * haloIn * haloBreath
                if (haloA > 0.006f) {
                    val haloExpand = 1f + 0.08f * sin((liveT - 3.60f) * 1.2f)
                    drawOpticalLobe(canvas, ecx, ecy, 174f * haloExpand * s, 253, 212, 174, haloA * 0.46f)
                    drawOpticalLobe(canvas, ecx + 26f * s, ecy - 18f * s, 132f * haloExpand * s, 150, 218, 252, haloA * 0.34f)
                    drawOpticalLobe(canvas, ecx - 26f * s, ecy + 14f * s, 132f * haloExpand * s, 212, 198, 253, haloA * 0.30f)
                }

                val rOuter = 74f * emScale * s
                val rInner = 59f * emScale * s
                fillPaint.color = Color.argb((112f * vis).roundToInt(), 255, 255, 255)
                canvas.drawCircle(ecx, ecy, rOuter, fillPaint)

                strokePaint.color = Color.argb((218f * vis).roundToInt(), INK_R, INK_G, INK_B)
                strokePaint.strokeWidth = 1.85f * s
                canvas.drawCircle(ecx, ecy, rOuter, strokePaint)

                strokePaint.color = Color.argb((115f * vis).roundToInt(), SLATE_R, SLATE_G, SLATE_B)
                strokePaint.strokeWidth = 1.0f * s
                canvas.drawCircle(ecx, ecy, rInner, strokePaint)

                val arcStart = -PI.toFloat() * 0.72f + (liveT - 3.58f) * 0.42f
                val arcSegs = arcX.size - 1
                for (i in 0..arcSegs) {
                    val u = i.toFloat() / arcSegs
                    val a = arcStart + u * PI.toFloat() * 0.80f
                    arcX[i] = ecx + cos(a) * rOuter
                    arcY[i] = ecy + sin(a) * rOuter
                }
                val arcAlpha = (255f * vis).roundToInt().coerceIn(0, 255)
                if (arcAlpha > 2) {
                    for (i in 0 until arcSegs) {
                        val u = (i + 0.5f) / arcSegs
                        val c = spectralColorInt(0.04f + u * 0.86f)
                        strokePaint.color = Color.argb(arcAlpha, Color.red(c), Color.green(c), Color.blue(c))
                        strokePaint.strokeWidth = 2.8f * sin(u * PI.toFloat()).pow(0.42f) * s
                        canvas.drawLine(arcX[i], arcY[i], arcX[i + 1], arcY[i + 1], strokePaint)
                    }
                }

                val orbAng = arcStart + PI.toFloat() * 0.80f
                val ox1 = ecx + cos(orbAng) * rOuter
                val oy1 = ecy + sin(orbAng) * rOuter
                fillPaint.color = Color.argb((52f * vis).roundToInt(), 37, 99, 235)
                canvas.drawCircle(ox1, oy1, 7.6f * s, fillPaint)
                fillPaint.color = Color.argb((255f * vis).roundToInt(), 37, 99, 235)
                canvas.drawCircle(ox1, oy1, 4.4f * s, fillPaint)

                val ox2 = ecx + cos(orbAng + PI.toFloat()) * rInner
                val oy2 = ecy + sin(orbAng + PI.toFloat()) * rInner
                fillPaint.color = Color.argb((165f * vis).roundToInt(), INK_R, INK_G, INK_B)
                canvas.drawCircle(ox2, oy2, 2.8f * s, fillPaint)

                val dxIn = easeOutCubic(segT(t, 3.68f, 4.02f))
                if (dxIn > 0.01f) {
                    textPaint.textSize = 38f * lerp(0.92f, 1.0f, dxIn) * s
                    textPaint.letterSpacing = 0.08f
                    textPaint.color = Color.argb((255f * dxIn).roundToInt(), INK_R, INK_G, INK_B)
                    val baseY = DxFontManager.visualCenterBaseline(textPaint, ecy, "DX")
                    canvas.drawText("DX", ecx, baseY, textPaint)
                }

                val railU = easeOutCubic(segT(t, 3.78f, 4.18f))
                if (railU > 0.01f) {
                    val railY = ecy + 108f * s
                    val halfLen = 52f * railU * s
                    strokePaint.color = Color.argb((190f * railU).roundToInt(), 148, 163, 184)
                    strokePaint.strokeWidth = 1.15f * s
                    canvas.drawLine(ecx - halfLen, railY, ecx + halfLen, railY, strokePaint)

                    fillPaint.color = Color.argb((235f * railU).roundToInt(), INK_R, INK_G, INK_B)
                    canvas.drawCircle(ecx - halfLen, railY, 3.2f * s, fillPaint)

                    fillPaint.color = Color.argb((255f * railU).roundToInt(), 245, 246, 248)
                    canvas.drawCircle(ecx + halfLen, railY, 3.6f * s, fillPaint)
                    strokePaint.color = Color.argb((235f * railU).roundToInt(), 37, 99, 235)
                    strokePaint.strokeWidth = 1.35f * s
                    canvas.drawCircle(ecx + halfLen, railY, 3.6f * s, strokePaint)
                }

                val titleU = easeOutCubic(segT(t, 3.84f, 4.24f))
                if (titleU > 0.01f) {
                    val ty = ecy + (148f + (1f - titleU) * 18f) * s
                    textPaint.textSize = 28f * s
                    textPaint.letterSpacing = 0.04f
                    textPaint.color = Color.argb((255f * titleU).roundToInt(), INK_R, INK_G, INK_B)
                    canvas.drawText("Dot-Line UI", ecx, DxFontManager.visualCenterBaseline(textPaint, ty, "Dot-Line UI"), textPaint)
                }

                val subU = easeOutCubic(segT(t, 3.98f, 4.38f))
                if (subU > 0.01f) {
                    val sy = ecy + (186f + (1f - subU) * 14f) * s
                    subTextPaint.textSize = 15f * s
                    subTextPaint.letterSpacing = 0.14f
                    subTextPaint.color = Color.argb((235f * subU).roundToInt(), SLATE_R, SLATE_G, SLATE_B)
                    canvas.drawText("点线秩序 · 焕新启程", ecx, DxFontManager.visualCenterBaseline(subTextPaint, sy, "点线秩序"), subTextPaint)
                }

                val noticeU = easeOutCubic(segT(t, 4.10f, 4.52f))
                if (noticeU > 0.01f) {
                    val ny = ecy + (226f + (1f - noticeU) * 12f) * s
                    noticePaint.textSize = 12.6f * s
                    noticePaint.letterSpacing = 0.03f
                    val tw = noticePaint.measureText(FREE_ANTI_SCAM_NOTICE)
                    val padH = 16f * s
                    val padV = 11f * s
                    pillRect.set(ecx - tw * 0.5f - padH, ny - padV, ecx + tw * 0.5f + padH, ny + padV)
                    fillPaint.color = Color.argb((178f * noticeU).roundToInt(), 255, 255, 255)
                    canvas.drawRoundRect(pillRect, 99f * s, 99f * s, fillPaint)
                    strokePaint.color = Color.argb((58f * noticeU).roundToInt(), 37, 99, 235)
                    strokePaint.strokeWidth = 1.0f * s
                    canvas.drawRoundRect(pillRect, 99f * s, 99f * s, strokePaint)

                    noticePaint.color = Color.argb((238f * noticeU).roundToInt(), 30, 58, 138)
                    canvas.drawText(
                        FREE_ANTI_SCAM_NOTICE,
                        ecx,
                        DxFontManager.visualCenterBaseline(noticePaint, ny, FREE_ANTI_SCAM_NOTICE),
                        noticePaint
                    )
                }

                val cueU = easeOutCubic(segT(t, 4.48f, 4.95f))
                if (cueU > 0.01f) {
                    val pulse = 0.62f + 0.38f * sin((liveT - 4.48f) * 3.0f)
                    val cueAlpha = (230f * cueU * pulse).roundToInt().coerceIn(0, 255)
                    val cyCue = min(h - 76f * s, ecy + 368f * s)
                    subTextPaint.textSize = 13.5f * s
                    subTextPaint.letterSpacing = 0.08f
                    val cueW = subTextPaint.measureText(continuePromptText)
                    val dotX = ecx - cueW * 0.5f - 12f * s
                    fillPaint.color = Color.argb(cueAlpha, 37, 99, 235)
                    canvas.drawCircle(dotX, cyCue, 3.2f * s, fillPaint)
                    subTextPaint.color = Color.argb(cueAlpha, INK_R, INK_G, INK_B)
                    canvas.drawText(
                        continuePromptText,
                        ecx + 4f * s,
                        DxFontManager.visualCenterBaseline(subTextPaint, cyCue, continuePromptText),
                        subTextPaint
                    )
                }
            }
        }

        private fun drawOpticalLobe(canvas: Canvas, cx: Float, cy: Float, radius: Float, r: Int, g: Int, b: Int, alpha: Float) {
            val a = (255f * alpha).roundToInt().coerceIn(0, 255)
            if (a <= 2 || radius <= 2f) return
            haloPaint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(Color.argb(a, r, g, b), Color.argb((a * 0.45f).roundToInt(), r, g, b), Color.argb(0, r, g, b)),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, radius, haloPaint)
            haloPaint.shader = null
        }

        private fun spectralColorInt(uIn: Float): Int {
            val u = clamp(uIn)
            return when {
                u < 0.18f -> blendColor(Color.rgb(37, 99, 235), Color.rgb(6, 182, 212), u / 0.18f)
                u < 0.35f -> blendColor(Color.rgb(6, 182, 212), Color.rgb(16, 185, 129), (u - 0.18f) / 0.17f)
                u < 0.52f -> blendColor(Color.rgb(16, 185, 129), Color.rgb(245, 158, 11), (u - 0.35f) / 0.17f)
                u < 0.68f -> blendColor(Color.rgb(245, 158, 11), Color.rgb(249, 115, 22), (u - 0.52f) / 0.16f)
                u < 0.84f -> blendColor(Color.rgb(249, 115, 22), Color.rgb(225, 29, 72), (u - 0.68f) / 0.16f)
                else -> blendColor(Color.rgb(225, 29, 72), Color.rgb(124, 58, 237), (u - 0.84f) / 0.16f)
            }
        }

        private fun blendColor(c1: Int, c2: Int, tIn: Float): Int {
            val t = clamp(tIn)
            val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * t).roundToInt()
            val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * t).roundToInt()
            val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * t).roundToInt()
            return Color.rgb(r, g, b)
        }
    }

    private fun clamp(x: Float, lo: Float = 0f, hi: Float = 1f): Float =
        if (x < lo) lo else if (x > hi) hi else x

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun segT(t: Float, t0: Float, t1: Float): Float =
        if (t1 <= t0) (if (t >= t1) 1f else 0f) else clamp((t - t0) / (t1 - t0))

    private fun smootherstep(tIn: Float): Float {
        val t = clamp(tIn)
        return t * t * t * (t * (t * 6f - 15f) + 10f)
    }

    private fun easeOutCubic(tIn: Float): Float {
        val t = clamp(tIn)
        val m = 1f - t
        return 1f - m * m * m
    }

    private fun easeInCubic(tIn: Float): Float {
        val t = clamp(tIn)
        return t * t * t
    }

    private fun easeInOutCubic(tIn: Float): Float {
        val t = clamp(tIn)
        return if (t < 0.5f) 4f * t * t * t else 1f - (-2f * t + 2f).pow(3) / 2f
    }

    private fun easeOutQuart(tIn: Float): Float {
        val t = clamp(tIn)
        val m = 1f - t
        return 1f - m * m * m * m
    }

    private fun easeOutBack(tIn: Float, s: Float = 1.70158f): Float {
        val t = clamp(tIn)
        val c3 = s + 1f
        val d = t - 1f
        return 1f + c3 * d * d * d + s * d * d
    }
}
