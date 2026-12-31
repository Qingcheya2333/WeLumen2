package com.example.dx.ui.components

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.ui.panel.MiuiPalette
import com.example.dx.ui.panel.MiuiSwitchView
import com.example.dx.ui.panel.MiuiWidgets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

data class DxSponsorItem(
    val name: String,
    val monogram: String = "",
    val lightTop: Int,
    val lightBottom: Int,
    val darkTop: Int,
    val darkBottom: Int,
    val ringColor: Int,
    val lightText: Int,
    val darkText: Int,
    val avatarBitmap: Bitmap? = null,
    val avatarAssetPath: String? = null,
    val note: String? = null
) {

    fun resolvedMonogram(): String {
        if (monogram.isNotBlank()) return monogram.trim()
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return "?"
        val cp = trimmed.codePoints().filter { Character.isLetterOrDigit(it) }
            .findFirst().orElse(trimmed.codePointAt(0))
        return String(Character.toChars(cp)).uppercase(Locale.ROOT)
    }

    fun withResolvedAvatar(assetLoader: ModuleAssetLoader?): DxSponsorItem {
        if (avatarBitmap != null && !avatarBitmap.isRecycled) return this
        val path = avatarAssetPath?.trim().orEmpty()
        if (path.isEmpty() || assetLoader == null) return this
        val bmp = DxSponsorAvatarLoader.load(assetLoader, path) ?: return this
        return copy(avatarBitmap = bmp)
    }
}

object DxSponsorAvatarLoader {
    private val cache = ConcurrentHashMap<String, Bitmap>()

    fun load(assetLoader: ModuleAssetLoader?, assetPath: String?): Bitmap? {
        val path = assetPath?.trim()?.removePrefix("assets/") ?: return null
        if (path.isEmpty() || assetLoader == null) return null
        cache[path]?.takeIf { !it.isRecycled }?.let { return it }
        return try {
            val bytes = assetLoader.readAssetBytes(path) ?: return null
            if (bytes.isEmpty()) return null
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
            cache[path] = bmp
            bmp
        } catch (_: Throwable) {
            null
        }
    }
}

class DotLineSponsorSphereView(
    context: Context,
    private val sponsors: List<DxSponsorItem>,
    private val palette: MiuiPalette,
    private val onSponsorTap: (item: DxSponsorItem, boundsInWindow: RectF) -> Unit
) : View(context) {

    companion object {
        private const val SPHERE_CAMERA_DISTANCE = 3.65f
        private const val SPHERE_LENS_SPREAD = 0.18f
        private const val SPHERE_GAP_DP = 2.5f
        private const val SPHERE_FRONT_DEPTH = 1f / SPHERE_CAMERA_DISTANCE
        private const val GOLDEN_ANGLE = 2.3999632297
        private const val IDLE_DRIFT_YAW_RAD_PER_SEC = 0.18f
        private const val IDLE_DRIFT_PITCH_AMP = 0.06f
        private const val PREFS_NAME = "sponsor_display"
        private const val KEY_GYRO_ENABLED = "sponsor_sphere_gyro"
    }

    private class ProjectedAvatar(
        val index: Int,
        var cx: Float = 0f,
        var cy: Float = 0f,
        var depth: Float = 0f,
        var opacity: Float = 1f,
        var focus: Float = 0f,
        var diameter: Float = 0f
    ) {
        val onFront: Boolean get() = depth >= SPHERE_FRONT_DEPTH
    }

    private val dp = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val anchors: List<FloatArray> = sponsors.indices.map { i ->
        val y = 1.0 - 2.0 * (i + 0.5) / sponsors.size.coerceAtLeast(1)
        val a = i * GOLDEN_ANGLE
        val r = sqrt((1.0 - y * y).coerceAtLeast(0.0))
        floatArrayOf((cos(a) * r).toFloat(), y.toFloat(), (sin(a) * r).toFloat())
    }

    private val latticePoints: List<FloatArray> = List(28) { i ->
        val y = 1.0 - 2.0 * (i + 0.5) / 28.0
        val a = i * GOLDEN_ANGLE + 0.41
        val r = sqrt((1.0 - y * y).coerceAtLeast(0.0))
        floatArrayOf((cos(a) * r).toFloat(), y.toFloat(), (sin(a) * r).toFloat())
    }

    private val projected: List<ProjectedAvatar> = sponsors.indices.map { ProjectedAvatar(it) }
    private val drawOrder: MutableList<ProjectedAvatar> = ArrayList(projected)

    private var yaw: Float = 0f
    private var pitch: Float = 0f
    private var velYaw: Float = 0f
    private var velPitch: Float = 0f
    private var gyroYaw: Float = 0f
    private var gyroPitch: Float = 0f
    private var smoothGyroYaw: Float = 0f
    private var smoothGyroPitch: Float = 0f
    private var lastSensorNanos: Long = 0L
    private var dragging: Boolean = false
    private var lastFrameNanos: Long = 0L
    private var idleStartUptimeMs: Long = SystemClock.uptimeMillis()
    private var animRunning: Boolean = false
    private var detailOpen: Boolean = false
    private var hiddenSponsorIndex: Int = -1

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTimeMs = 0L
    private var movedBeyondSlop = false
    private var velocityTracker: VelocityTracker? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gyroSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var gyroEnabled: Boolean = prefs.getBoolean(KEY_GYRO_ENABLED, false)
        private set
    private var gyroRegistered: Boolean = false
    private var gyroReceiving: Boolean = false
    private var gyroFailed: Boolean = false
    var onGyroStatusChanged: ((statusText: String) -> Unit)? = null

    private val gyroNoDataRunnable = Runnable {
        if (gyroEnabled && gyroSensor != null && !gyroReceiving && !detailOpen) {
            gyroFailed = true
            notifyGyroStatus()
        }
    }

    private val sensorListener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        override fun onSensorChanged(event: SensorEvent) {
            if (event.values.size < 3 || event.values.any { !it.isFinite() }) return
            val rx = event.values[1]
            val ry = event.values[0]
            @Suppress("DEPRECATION")
            val rotation = (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
                ?.defaultDisplay?.rotation
            val mx: Float
            val my: Float
            when (rotation) {
                Surface.ROTATION_90 -> { mx = -ry; my = -rx }
                Surface.ROTATION_180 -> { mx = -rx; my = ry }
                Surface.ROTATION_270 -> { mx = ry; my = rx }
                else -> { mx = rx; my = -ry }
            }
            gyroYaw = if (abs(mx) < 0.018f) 0f else mx.coerceIn(-1.7f, 1.7f) * 0.65f
            gyroPitch = if (abs(my) < 0.018f) 0f else my.coerceIn(-1.7f, 1.7f) * 0.65f
            lastSensorNanos = System.nanoTime()
            if (!gyroReceiving) {
                gyroReceiving = true
                gyroFailed = false
                mainHandler.removeCallbacks(gyroNoDataRunnable)
                notifyGyroStatus()
            }
            ensureFrameLoopRunning()
        }
    }

    private val orbitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * dp
    }
    private val latticeDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val monogramPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        textSize = 10.5f * dp
    }
    private val labelPillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = 11.5f * dp
    }
    private val tmpRect = RectF()
    private val shaderMatrix = Matrix()
    private val bitmapShaders = HashMap<Int, BitmapShader>()

    private val frameRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow || detailOpen) {
                animRunning = false
                return
            }
            val now = System.nanoTime()
            val dt = if (lastFrameNanos == 0L) 0.016f else ((now - lastFrameNanos) / 1e9f).coerceIn(0f, 0.04f)
            lastFrameNanos = now

            val gyroActiveNow = (now - lastSensorNanos) < 300_000_000L
            val targetGx = if (gyroActiveNow) gyroYaw else 0f
            val targetGy = if (gyroActiveNow) gyroPitch else 0f
            val blend = 1f - exp(-12f * dt)
            smoothGyroYaw += (targetGx - smoothGyroYaw) * blend
            smoothGyroPitch += (targetGy - smoothGyroPitch) * blend

            if (!dragging) {
                val velMag = hypot(velYaw, velPitch)
                val gyroMag = hypot(smoothGyroYaw, smoothGyroPitch)
                if (velMag > 0.003f || gyroMag > 0.003f) {
                    yaw += (velYaw + smoothGyroYaw) * dt
                    pitch += (velPitch + smoothGyroPitch) * dt
                    val damp = exp(-2.4f * dt)
                    velYaw *= damp
                    velPitch *= damp
                    if (hypot(velYaw, velPitch) < 0.003f) {
                        velYaw = 0f
                        velPitch = 0f
                    }
                } else if (!gyroEnabled) {

                    yaw += IDLE_DRIFT_YAW_RAD_PER_SEC * dt
                    val sec = (SystemClock.uptimeMillis() - idleStartUptimeMs) / 1000f
                    pitch += (sin(sec * 0.55f) * IDLE_DRIFT_PITCH_AMP - pitch) * (dt * 0.45f)
                }
            }

            if (abs(yaw) > 100f || abs(pitch) > 100f) {
                val twoPi = (2.0 * PI).toFloat()
                yaw %= twoPi
                pitch %= twoPi
            }

            invalidate()
            if (isAttachedToWindow && !detailOpen) {
                postOnAnimation(this)
            } else {
                animRunning = false
            }
        }
    }

    init {

        val frontAnchor = anchors.maxByOrNull { it[2] }
        if (frontAnchor != null) {
            yaw = atan2(frontAnchor[0], frontAnchor[2])
            pitch = atan2(frontAnchor[1], sqrt(frontAnchor[0] * frontAnchor[0] + frontAnchor[2] * frontAnchor[2]))
        }
        sponsors.forEachIndexed { idx, s ->
            s.avatarBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
                bitmapShaders[idx] = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }
        }
        isClickable = true
        isFocusable = true
    }

    fun isGyroAvailable(): Boolean = gyroSensor != null

    fun setGyroEnabled(enabled: Boolean) {
        val next = enabled && gyroSensor != null
        if (gyroEnabled == next) {
            notifyGyroStatus()
            return
        }
        gyroEnabled = next
        prefs.edit().putBoolean(KEY_GYRO_ENABLED, next).apply()
        syncGyroRegistration()
        notifyGyroStatus()
        ensureFrameLoopRunning()
    }

    fun getGyroStatusText(): String = when {
        gyroSensor == null -> "设备无陀螺仪，可拖动探索"
        gyroFailed -> "传感器暂不可用，可拖动探索"
        !gyroEnabled -> "已关闭"
        gyroReceiving -> "转动手机探索"
        else -> "等待传感器数据"
    }

    fun setDetailOverlayState(open: Boolean, selectedSponsor: DxSponsorItem?) {
        detailOpen = open
        hiddenSponsorIndex = if (open && selectedSponsor != null) sponsors.indexOf(selectedSponsor) else -1
        if (open) {
            velYaw = 0f
            velPitch = 0f
            dragging = false
            unregisterGyro()
            removeCallbacks(frameRunnable)
            animRunning = false
        } else {
            syncGyroRegistration()
            ensureFrameLoopRunning()
        }
        invalidate()
    }

    private fun notifyGyroStatus() {
        onGyroStatusChanged?.invoke(getGyroStatusText())
    }

    private fun syncGyroRegistration() {
        unregisterGyro()
        if (!isAttachedToWindow || detailOpen || !gyroEnabled || gyroSensor == null) return
        gyroReceiving = false
        gyroFailed = false
        val ok = runCatching {
            sensorManager?.registerListener(sensorListener, gyroSensor, SensorManager.SENSOR_DELAY_GAME) == true
        }.getOrDefault(false)
        gyroRegistered = ok
        if (!ok) {
            gyroFailed = true
            notifyGyroStatus()
        } else {
            mainHandler.postDelayed(gyroNoDataRunnable, 3500L)
        }
    }

    private fun unregisterGyro() {
        mainHandler.removeCallbacks(gyroNoDataRunnable)
        if (gyroRegistered) {
            runCatching { sensorManager?.unregisterListener(sensorListener) }
            gyroRegistered = false
        }
        gyroYaw = 0f
        gyroPitch = 0f
        smoothGyroYaw = 0f
        smoothGyroPitch = 0f
    }

    private fun ensureFrameLoopRunning() {
        if (animRunning || !isAttachedToWindow || detailOpen) return
        animRunning = true
        lastFrameNanos = 0L
        postOnAnimation(frameRunnable)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncGyroRegistration()
        notifyGyroStatus()
        ensureFrameLoopRunning()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        unregisterGyro()
        removeCallbacks(frameRunnable)
        animRunning = false
        velocityTracker?.recycle()
        velocityTracker = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (detailOpen || sponsors.isEmpty()) return false
        val gain = 0.009f / dp.coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                movedBeyondSlop = false
                velYaw = 0f
                velPitch = 0f
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                downTimeMs = SystemClock.uptimeMillis()
                velocityTracker?.recycle()
                velocityTracker = VelocityTracker.obtain().apply { addMovement(event) }
                ensureFrameLoopRunning()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                velocityTracker?.addMovement(event)
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                if (!movedBeyondSlop && hypot(event.x - downX, event.y - downY) > touchSlop) {
                    movedBeyondSlop = true
                }
                yaw += dx * gain
                pitch -= dy * gain
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
                val elapsed = SystemClock.uptimeMillis() - downTimeMs
                velocityTracker?.addMovement(event)
                velocityTracker?.computeCurrentVelocity(1000)
                val vx = velocityTracker?.xVelocity ?: 0f
                val vy = velocityTracker?.yVelocity ?: 0f
                velocityTracker?.recycle()
                velocityTracker = null

                if (!movedBeyondSlop && elapsed < 320L) {
                    val hit = hitTestFrontAvatar(event.x, event.y)
                    if (hit != null) {
                        velYaw = 0f
                        velPitch = 0f
                        val winLoc = IntArray(2)
                        getLocationInWindow(winLoc)
                        val r = hit.diameter / 2f
                        val bounds = RectF(
                            winLoc[0] + hit.cx - r,
                            winLoc[1] + hit.cy - r,
                            winLoc[0] + hit.cx + r,
                            winLoc[1] + hit.cy + r
                        )
                        onSponsorTap(sponsors[hit.index], bounds)
                        return true
                    }
                }
                velYaw = (vx * gain).coerceIn(-5f, 5f)
                velPitch = (-vy * gain).coerceIn(-5f, 5f)
                ensureFrameLoopRunning()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                dragging = false
                velYaw = 0f
                velPitch = 0f
                velocityTracker?.recycle()
                velocityTracker = null
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun hitTestFrontAvatar(tx: Float, ty: Float): ProjectedAvatar? {

        for (i in drawOrder.size - 1 downTo 0) {
            val av = drawOrder[i]
            if (!av.onFront || av.diameter <= 0f || av.index == hiddenSponsorIndex) continue
            val hitR = (av.diameter / 2f).coerceAtLeast(22f * dp)
            if (hypot(tx - av.cx, ty - av.cy) <= hitR) {
                return av
            }
        }
        return null
    }

    private fun updateProjection(stageW: Float, stageH: Float) {
        val radius = (min(stageW, stageH) / 2f - 26f * dp).coerceAtLeast(24f * dp)
        val centerX = stageW / 2f
        val centerY = stageH * 0.465f

        val cosYaw = cos(yaw)
        val sinYaw = sin(yaw)
        val cosPitch = cos(pitch)
        val sinPitch = sin(pitch)
        val rimNorm = sqrt(1f - SPHERE_FRONT_DEPTH * SPHERE_FRONT_DEPTH)

        val countScale = if (sponsors.size <= 12) 1.22f else 1.0f

        for (i in anchors.indices) {
            val pt = anchors[i]
            val x = pt[0] * cosYaw + pt[2] * sinYaw
            val midZ = -pt[0] * sinYaw + pt[2] * cosYaw
            val y = pt[1] * cosPitch - midZ * sinPitch
            val depth = pt[1] * sinPitch + midZ * cosPitch
            val perspective = SPHERE_CAMERA_DISTANCE / (SPHERE_CAMERA_DISTANCE - depth)
            val planeX = x * perspective * rimNorm
            val planeY = y * perspective * rimNorm
            val dist = hypot(planeX, planeY)
            val spread = if (dist > 1e-5f) {
                1f + SPHERE_LENS_SPREAD * sin(PI.toFloat() * dist.coerceAtMost(1f)) / dist
            } else {
                1f + SPHERE_LENS_SPREAD * PI.toFloat()
            }
            val front = ((depth + 0.23f) / 0.66f).coerceIn(0f, 1f)
            val face = ((depth - SPHERE_FRONT_DEPTH) / (1f - SPHERE_FRONT_DEPTH)).coerceIn(0f, 1f)
            val focus = sqrt(face) * exp(-(dist / 0.69f).pow(3))

            val av = projected[i]
            av.cx = centerX + planeX * (radius * spread)
            av.cy = centerY + planeY * (radius * spread)
            av.depth = depth
            av.opacity = 0.24f + 0.76f * front
            av.focus = focus
            av.diameter = (23f + 31f * focus) * perspective * dp * countScale
        }

        val gap = SPHERE_GAP_DP * dp
        for (i in projected.indices) {
            val first = projected[i]
            if (!first.onFront) continue
            for (j in i + 1 until projected.size) {
                val second = projected[j]
                if (!second.onFront) continue
                val room = (hypot(first.cx - second.cx, first.cy - second.cy) - gap).coerceAtLeast(0f)
                val excess = first.diameter + second.diameter - 2f * room
                if (excess <= 0f) continue
                val share = 0.5f + 0.40f * tanh(2f * (second.focus - first.focus))
                val cut = min(first.diameter, maxOf(excess - second.diameter, excess * share))
                first.diameter -= cut
                second.diameter = (second.diameter - (excess - cut)).coerceAtLeast(0f)
            }
        }

        drawOrder.sortBy { it.depth }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        updateProjection(w, h)
        val radius = (min(w, h) / 2f - 26f * dp).coerceAtLeast(24f * dp)
        val centerX = w / 2f
        val centerY = h * 0.465f

        val rimAlpha = if (palette.isDark) 34 else 26
        orbitPaint.color = (palette.textSecondary and 0x00FFFFFF) or (rimAlpha shl 24)
        canvas.drawCircle(centerX, centerY, radius * 1.03f, orbitPaint)

        val cosYaw = cos(yaw)
        val sinYaw = sin(yaw)
        val cosPitch = cos(pitch)
        val sinPitch = sin(pitch)
        val rimNorm = sqrt(1f - SPHERE_FRONT_DEPTH * SPHERE_FRONT_DEPTH)
        val dotBaseColor = palette.textSecondary and 0x00FFFFFF
        for (pt in latticePoints) {
            val x = pt[0] * cosYaw + pt[2] * sinYaw
            val midZ = -pt[0] * sinYaw + pt[2] * cosYaw
            val y = pt[1] * cosPitch - midZ * sinPitch
            val depth = pt[1] * sinPitch + midZ * cosPitch
            val perspective = SPHERE_CAMERA_DISTANCE / (SPHERE_CAMERA_DISTANCE - depth)
            val px = centerX + x * perspective * rimNorm * radius * 1.02f
            val py = centerY + y * perspective * rimNorm * radius * 1.02f
            val front = ((depth + 0.5f) / 1.5f).coerceIn(0f, 1f)
            val alpha = ((if (palette.isDark) 20 else 16) + front * (if (palette.isDark) 52 else 42)).toInt()
            latticeDotPaint.color = dotBaseColor or (alpha shl 24)
            canvas.drawCircle(px, py, (1.1f + 1.1f * front) * dp, latticeDotPaint)
        }

        for (av in drawOrder) {
            if (av.index == hiddenSponsorIndex || av.diameter <= 1f) continue
            val item = sponsors[av.index]
            drawSponsorSphere(canvas, item, av)
        }

        hintPaint.color = palette.textSecondary
        canvas.drawText("拖动探索 · 点击头像", centerX, h - 8f * dp, hintPaint)
    }

    private fun drawSponsorSphere(canvas: Canvas, item: DxSponsorItem, av: ProjectedAvatar) {
        val r = av.diameter / 2f
        val alphaInt = (av.opacity * 255f).roundToInt().coerceIn(0, 255)

        if (av.onFront && av.focus > 0.1f) {
            shadowPaint.color = Color.argb(
                ((if (palette.isDark) 70 else 36) * av.focus).roundToInt(),
                0, 0, 0
            )
            canvas.drawCircle(av.cx, av.cy + r * 0.10f, r * 0.96f, shadowPaint)
        }

        val bmpShader = bitmapShaders[av.index]
        val bmp = item.avatarBitmap
        if (bmpShader != null && bmp != null && !bmp.isRecycled) {
            val scale = (av.diameter / min(bmp.width, bmp.height).coerceAtLeast(1).toFloat())
            shaderMatrix.reset()
            shaderMatrix.setTranslate(-bmp.width / 2f, -bmp.height / 2f)
            shaderMatrix.postScale(scale, scale)
            shaderMatrix.postTranslate(av.cx, av.cy)
            bmpShader.setLocalMatrix(shaderMatrix)
            fillPaint.shader = bmpShader
            fillPaint.alpha = alphaInt
            canvas.drawCircle(av.cx, av.cy, r, fillPaint)
            fillPaint.shader = null
        } else {
            val topCol = if (palette.isDark) item.darkTop else item.lightTop
            val botCol = if (palette.isDark) item.darkBottom else item.lightBottom
            fillPaint.shader = LinearGradient(
                av.cx - r * 0.55f, av.cy - r * 0.85f,
                av.cx + r * 0.55f, av.cy + r * 0.85f,
                topCol, botCol, Shader.TileMode.CLAMP
            )
            fillPaint.alpha = alphaInt
            canvas.drawCircle(av.cx, av.cy, r, fillPaint)
            fillPaint.shader = null

            sheenPaint.shader = RadialGradient(
                av.cx - r * 0.30f, av.cy - r * 0.32f,
                (r * 0.68f).coerceAtLeast(1f),
                Color.argb(if (palette.isDark) 78 else 145, 255, 255, 255),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            sheenPaint.alpha = alphaInt
            canvas.drawCircle(av.cx, av.cy, r, sheenPaint)
            sheenPaint.shader = null

            val mono = item.resolvedMonogram()
            monogramPaint.textSize = av.diameter * (if (mono.length >= 2) 0.34f else 0.44f)
            val txtCol = if (palette.isDark) item.darkText else item.lightText
            monogramPaint.color = (txtCol and 0x00FFFFFF) or (alphaInt shl 24)
            val fm = monogramPaint.fontMetrics
            val baseline = av.cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(mono, av.cx, baseline, monogramPaint)
        }

        ringPaint.strokeWidth = (1.35f * dp).coerceAtLeast(1f)
        val ringAlpha = ((if (palette.isDark) 170 else 135) * av.opacity).roundToInt().coerceIn(0, 255)
        ringPaint.color = (item.ringColor and 0x00FFFFFF) or (ringAlpha shl 24)
        canvas.drawCircle(av.cx, av.cy, (r - ringPaint.strokeWidth / 2f).coerceAtLeast(1f), ringPaint)

        if (av.onFront && av.focus > 0.28f && av.diameter >= 34f * dp) {
            val labelAlpha = (((av.focus - 0.28f) / 0.45f).coerceIn(0f, 1f) * 235f).roundToInt()
            val shortName = if (item.name.length > 7) item.name.take(6) + "…" else item.name
            val tw = labelPaint.measureText(shortName)
            val padH = 5.5f * dp
            val padV = 2.2f * dp
            val labelTop = av.cy + r + 3.5f * dp
            val fm = labelPaint.fontMetrics
            val lh = fm.descent - fm.ascent
            tmpRect.set(
                av.cx - tw / 2f - padH,
                labelTop,
                av.cx + tw / 2f + padH,
                labelTop + lh + padV * 2f
            )
            val pillAlpha = ((if (palette.isDark) 185 else 210) * (labelAlpha / 235f)).roundToInt()
            labelPillPaint.color = (palette.cardBg and 0x00FFFFFF) or (pillAlpha shl 24)
            canvas.drawRoundRect(tmpRect, tmpRect.height() / 2f, tmpRect.height() / 2f, labelPillPaint)
            labelPaint.color = (palette.textPrimary and 0x00FFFFFF) or (labelAlpha shl 24)
            canvas.drawText(shortName, av.cx, labelTop + padV - fm.ascent, labelPaint)
        }
    }
}

object DotLineSponsorLensOverlay {

    private val openEasing = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
    private val closeEasing = PathInterpolator(0.4f, 0f, 0.2f, 1f)

    fun show(
        hostRoot: ViewGroup,
        backdropView: View,
        sphereView: DotLineSponsorSphereView,
        item: DxSponsorItem,
        sourceBoundsInWindow: RectF,
        palette: MiuiPalette,
        dpPx: (Int) -> Int
    ): () -> Unit {
        val ctx = hostRoot.context
        val dp = ctx.resources.displayMetrics.density
        val rootLoc = IntArray(2)
        hostRoot.getLocationInWindow(rootLoc)

        val srcLeft = sourceBoundsInWindow.left - rootLoc[0]
        val srcTop = sourceBoundsInWindow.top - rootLoc[1]
        val srcSize = sourceBoundsInWindow.width().coerceAtLeast(32f * dp)
        val srcCenterX = srcLeft + srcSize / 2f
        val srcCenterY = srcTop + srcSize / 2f

        val hostW = hostRoot.width.toFloat().coerceAtLeast(320f * dp)
        val hostH = hostRoot.height.toFloat().coerceAtLeast(480f * dp)
        val targetSize = min(216f * dp, hostW * 0.56f)
        val targetCenterX = hostW / 2f
        val targetCenterY = hostH / 2f - 30f * dp
        val targetLeft = targetCenterX - targetSize / 2f
        val targetTop = targetCenterY - targetSize / 2f

        val blurEffects: List<RenderEffect?> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            List(17) { step ->
                if (step == 0) null else RenderEffect.createBlurEffect(
                    (step * 19f / 16f) * dp,
                    (step * 19f / 16f) * dp,
                    Shader.TileMode.CLAMP
                )
            }
        } else {
            emptyList()
        }

        sphereView.setDetailOverlayState(open = true, selectedSponsor = item)

        var progress = 0f
        var closing = false
        var activeAnim: ValueAnimator? = null

        val overlay = object : FrameLayout(ctx) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val scrimAlpha = (0.55f * progress * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawColor((palette.surface and 0x00FFFFFF) or (scrimAlpha shl 24))
            }
        }.apply {
            setWillNotDraw(false)
            isClickable = true
            isFocusable = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val heroSphere = object : View(ctx) {
            private val fillP = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
            private val sheenP = Paint(Paint.ANTI_ALIAS_FLAG)
            private val ringP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val txtP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textAlign = Paint.Align.CENTER
                typeface = Typeface.DEFAULT_BOLD
            }
            private val mat = Matrix()
            private val bmpShader = item.avatarBitmap?.takeIf { !it.isRecycled }?.let {
                BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            }

            override fun onDraw(canvas: Canvas) {
                val r = min(width, height) / 2f
                val cx = width / 2f
                val cy = height / 2f
                val bmp = item.avatarBitmap
                if (bmpShader != null && bmp != null && !bmp.isRecycled) {
                    val sc = (2f * r) / min(bmp.width, bmp.height).coerceAtLeast(1).toFloat()
                    mat.reset()
                    mat.setTranslate(-bmp.width / 2f, -bmp.height / 2f)
                    mat.postScale(sc, sc)
                    mat.postTranslate(cx, cy)
                    bmpShader.setLocalMatrix(mat)
                    fillP.shader = bmpShader
                    canvas.drawCircle(cx, cy, r, fillP)
                    fillP.shader = null
                } else {
                    val topCol = if (palette.isDark) item.darkTop else item.lightTop
                    val botCol = if (palette.isDark) item.darkBottom else item.lightBottom
                    fillP.shader = LinearGradient(
                        cx - r * 0.55f, cy - r * 0.85f,
                        cx + r * 0.55f, cy + r * 0.85f,
                        topCol, botCol, Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, r, fillP)
                    fillP.shader = null

                    sheenP.shader = RadialGradient(
                        cx - r * 0.30f, cy - r * 0.32f,
                        (r * 0.68f).coerceAtLeast(1f),
                        Color.argb(if (palette.isDark) 82 else 150, 255, 255, 255),
                        Color.TRANSPARENT,
                        Shader.TileMode.CLAMP
                    )
                    canvas.drawCircle(cx, cy, r, sheenP)
                    sheenP.shader = null

                    val mono = item.resolvedMonogram()
                    txtP.textSize = (2f * r) * (if (mono.length >= 2) 0.34f else 0.44f)
                    txtP.color = if (palette.isDark) item.darkText else item.lightText
                    val fm = txtP.fontMetrics
                    canvas.drawText(mono, cx, cy - (fm.ascent + fm.descent) / 2f, txtP)
                }
                ringP.strokeWidth = 2.5f * dp
                ringP.color = (item.ringColor and 0x00FFFFFF) or ((if (palette.isDark) 190 else 155) shl 24)
                canvas.drawCircle(cx, cy, (r - ringP.strokeWidth / 2f).coerceAtLeast(1f), ringP)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(targetSize.roundToInt(), targetSize.roundToInt()).apply {
                leftMargin = targetLeft.roundToInt()
                topMargin = targetTop.roundToInt()
            }
            isClickable = true
        }
        overlay.addView(heroSphere)

        val infoCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpPx(24), dpPx(20), dpPx(24), dpPx(20))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (targetTop + targetSize).roundToInt()
            }
            alpha = 0f
            isClickable = true
        }
        infoCol.addView(TextView(ctx).apply {
            text = item.name
            textSize = 25f
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
        })
        infoCol.addView(TextView(ctx).apply {
            text = item.note?.takeIf { it.isNotBlank() } ?: "感谢你的支持"
            textSize = 13.5f
            gravity = Gravity.CENTER
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(8), 0, 0)
        })
        overlay.addView(infoCol)

        val closeBtn = TextView(ctx).apply {
            text = "×"
            textSize = 27f
            gravity = Gravity.CENTER
            setTextColor(palette.textPrimary)
            contentDescription = "关闭赞助人详情"
            layoutParams = FrameLayout.LayoutParams(dpPx(44), dpPx(44), Gravity.TOP or Gravity.END).apply {
                topMargin = dpPx(42)
                marginEnd = dpPx(20)
            }
            isClickable = true
            isFocusable = true
        }
        overlay.addView(closeBtn)

        fun applyProgress(p: Float) {
            progress = p.coerceIn(0f, 1f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurEffects.isNotEmpty()) {
                val idx = (progress * 16f).roundToInt().coerceIn(0, 16)
                backdropView.setRenderEffect(blurEffects[idx])
            }
            val sc = (srcSize / targetSize) * (1f - progress) + progress
            heroSphere.scaleX = sc
            heroSphere.scaleY = sc
            heroSphere.translationX = (srcCenterX - targetCenterX) * (1f - progress)
            heroSphere.translationY = (srcCenterY - targetCenterY) * (1f - progress)

            val textAlpha = ((progress - 0.4f) / 0.6f).coerceIn(0f, 1f)
            infoCol.alpha = textAlpha
            infoCol.translationY = (1f - progress) * 16f * dp
            closeBtn.alpha = textAlpha
            overlay.invalidate()
        }

        fun dismissOverlay() {
            if (closing) return
            closing = true
            activeAnim?.cancel()
            activeAnim = ValueAnimator.ofFloat(progress, 0f).apply {
                duration = 280L
                interpolator = closeEasing
                addUpdateListener { applyProgress(it.animatedValue as Float) }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            backdropView.setRenderEffect(null)
                        }
                        (overlay.parent as? ViewGroup)?.removeView(overlay)
                        sphereView.setDetailOverlayState(open = false, selectedSponsor = null)
                    }
                })
                start()
            }
        }

        overlay.setOnClickListener { dismissOverlay() }
        closeBtn.setOnClickListener { dismissOverlay() }

        applyProgress(0f)
        hostRoot.addView(overlay)
        activeAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            interpolator = openEasing
            addUpdateListener { applyProgress(it.animatedValue as Float) }
            start()
        }

        return { dismissOverlay() }
    }
}

object DotLineSponsorSphereCardFactory {

    fun build(
        context: Context,
        sponsors: List<DxSponsorItem>,
        palette: MiuiPalette,
        dpPx: (Int) -> Int,
        assetLoader: ModuleAssetLoader? = null,
        onSponsorTap: (sphereView: DotLineSponsorSphereView, item: DxSponsorItem, boundsInWindow: RectF) -> Unit
    ): LinearLayout {
        val resolvedSponsors = if (assetLoader != null) {
            sponsors.map { it.withResolvedAvatar(assetLoader) }
        } else {
            sponsors
        }
        val card = MiuiWidgets.makeGroupCard(context, palette, dpPx).apply {
            setPadding(dpPx(16), dpPx(15), dpPx(16), dpPx(12))
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(context).apply {
            text = "自愿打赏支持者"
            textSize = 15.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        headerRow.addView(
            MiuiWidgets.makeBadge(context, "${resolvedSponsors.size} 位支持者", palette.primarySoftBg, palette.primarySoftText, dpPx)
        )
        card.addView(headerRow)

        card.addView(TextView(context).apply {
            text = "感谢每一位用爱发电、支持 DX 免费公益开发的伙伴"
            textSize = 11.6f
            setTextColor(palette.textSecondary)
            setPadding(0, dpPx(4), 0, dpPx(8))
        })

        lateinit var sphereView: DotLineSponsorSphereView
        sphereView = DotLineSponsorSphereView(
            context = context,
            sponsors = resolvedSponsors,
            palette = palette
        ) { item, bounds ->
            onSponsorTap(sphereView, item, bounds)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpPx(276)
            )
        }
        card.addView(sphereView)

        card.addView(View(context).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                1.coerceAtLeast(dpPx(1) / 2)
            ).apply { topMargin = dpPx(4); bottomMargin = dpPx(8) }
        })

        val gyroRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(2), dpPx(2), dpPx(2), dpPx(2))
        }
        val gyroTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dpPx(10)
            }
        }
        gyroTextCol.addView(TextView(context).apply {
            text = "陀螺仪"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(palette.textPrimary)
        })
        val gyroStatusTv = TextView(context).apply {
            text = sphereView.getGyroStatusText()
            textSize = 11.5f
            setTextColor(palette.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dpPx(1), 0, 0)
        }
        gyroTextCol.addView(gyroStatusTv)
        gyroRow.addView(gyroTextCol)

        val gyroSwitch = MiuiSwitchView(context, palette).apply {
            isEnabled = sphereView.isGyroAvailable()
            isChecked = sphereView.gyroEnabled
            alpha = if (sphereView.isGyroAvailable()) 1f else 0.45f
            onCheckedChangeListener = { checked ->
                sphereView.setGyroEnabled(checked)
            }
        }
        gyroRow.addView(gyroSwitch)
        sphereView.onGyroStatusChanged = { txt ->
            gyroStatusTv.text = txt
        }
        card.addView(gyroRow)

        return card
    }
}
