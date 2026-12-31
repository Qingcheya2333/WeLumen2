package com.example.dx.infra

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.Spanned
import android.text.TextPaint
import android.text.TextWatcher
import android.text.style.CharacterStyle
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.EditText
import android.widget.TextView
import com.example.dx.anchor.AnchorResolutionResult
import com.example.dx.feature.globalBg.GlobalBgFeature
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

object ChatInputEffectsEngine {
    private const val TAG = "DxInputFx"
    private const val OWNER_KEY = "infra_input_effects"
    private const val TAG_KEY_CONTROLLER = 0x5A584946
    private const val TAG_KEY_BUBBLE_ANIM = 0x5A58464C
    private const val TAG_KEY_BUBBLE_ANIM_AT = 0x5A584654

    internal const val POP_DURATION_MS = 215L
    internal const val POP_STAGGER_MS = 20L
    internal const val MAX_POP_CHARS_PER_EVENT = 8
    internal const val MAX_PARTICLES_PER_CHAR = 7
    internal const val MAX_DELETED_CHARS_PER_EVENT = 3
    internal const val MAX_LIVE_PARTICLES = 44

    @Volatile private var configRef: DxConfig? = null
    @Volatile private var hooksInstalled: Boolean = false
    @Volatile private var bindPostHookInstalled: Boolean = false
    @Volatile private var lastSendButtonTapMs: Long = 0L
    @Volatile private var lastSendEventMs: Long = 0L
    @Volatile private var lastAnimatedSendEventMs: Long = 0L
    @Volatile private var lastBindPostAnimatedMs: Long = 0L
    @Volatile private var lastPillLaunchMs: Long = 0L
    @Volatile private var lastInputScreenLeft: Float = -1f
    @Volatile private var lastInputScreenTop: Float = -1f
    @Volatile private var lastInputWidth: Float = 0f

    @Volatile private var vhConvertViewField: Field? = null
    @Volatile private var vhAvatarIvField: Field? = null
    @Volatile private var vhAvatarMaskField: Field? = null
    @Volatile private var vhTimeTvField: Field? = null
    @Volatile private var msgIsSendField: Field? = null
    @Volatile private var msgGetMsgIdMethod: Method? = null
    @Volatile private var msgGetCreateTimeMethod: Method? = null
    @Volatile private var msgIsSendMethod: Method? = null

    private val animatedMsgIds = LinkedHashSet<Long>()

    private fun scaleBubbleDuration(baseMs: Long): Long =
        configRef?.scaleBubbleAnimDuration(baseMs) ?: baseMs

    private fun currentBubbleSpeedScale(): Float =
        ((configRef?.getBubbleAnimSpeedPct() ?: 100) / 100f).coerceIn(0.4f, 2.5f)

    fun notifySendButtonTapped() {
        val now = SystemClock.uptimeMillis()
        lastSendButtonTapMs = now
        lastSendEventMs = now
    }

    internal data class PureFlyInSample(
        val progressX: Float,
        val progressY: Float,
        val scale: Float,
        val alpha: Float
    )

    internal fun evalPureBubbleFlyInCurve(rawT: Float): PureFlyInSample {
        val t = rawT.coerceIn(0f, 1f)
        val inv = 1f - t
        val inv2 = inv * inv
        val progressX = 1f - inv2 * inv
        val progressY = 1f - inv2 * inv2
        val scale = 0.86f + 0.14f * progressX
        val aT = (t / 0.26f).coerceIn(0f, 1f)
        val alpha = 0.15f + 0.85f * (1f - (1f - aT) * (1f - aT))
        return PureFlyInSample(
            progressX = progressX,
            progressY = progressY,
            scale = scale,
            alpha = alpha
        )
    }

    internal data class FlyUpSample(val arcProgress: Float, val scale: Float, val alpha: Float)

    internal fun evalSendFlyUpCurve(rawT: Float): FlyUpSample {
        val t = rawT.coerceIn(0f, 1f)
        val tPeak = 0.50f
        val tDip = 0.78f
        val arc: Float
        val scale: Float
        when {
            t <= tPeak -> {
                val u = t / tPeak
                val inv = 1f - u
                val easeOut = 1f - inv * inv * inv
                arc = 1.18f * easeOut
                scale = 0.76f + 0.36f * easeOut
            }
            t <= tDip -> {
                val u = (t - tPeak) / (tDip - tPeak)
                val smooth = u * u * (3f - 2f * u)
                arc = 1.18f - 0.24f * smooth
                scale = 1.12f - 0.15f * smooth
            }
            else -> {
                val u = (t - tDip) / (1f - tDip)
                val smooth = u * u * (3f - 2f * u)
                arc = 0.94f + 0.06f * smooth
                scale = 0.97f + 0.03f * smooth
            }
        }
        val alpha = when {
            t < 0.18f -> {
                val u = t / 0.18f
                0.98f * (1f - (1f - u) * (1f - u))
            }
            t < 0.76f -> 0.98f
            else -> {
                val fadeT = ((t - 0.76f) / 0.24f).coerceIn(0f, 1f)
                0.98f * (1f - fadeT * fadeT)
            }
        }
        return FlyUpSample(arcProgress = arc, scale = scale, alpha = alpha)
    }

    private val attachedControllers: MutableSet<InputEffectController> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    internal data class PopCurveSample(
        val offsetYNorm: Float,
        val scale: Float,
        val alpha: Float
    )

    internal fun evalPopInCurve(rawT: Float): PopCurveSample {
        val t = rawT.coerceIn(0f, 1f)
        val split = 0.56f
        val yNorm: Float
        val scale: Float
        if (t <= split) {
            val u = t / split
            val inv = 1f - u
            val easeOut = 1f - inv * inv * inv
            yNorm = 1.0f - 1.20f * easeOut
            scale = 0.76f + 0.30f * easeOut
        } else {
            val u = (t - split) / (1f - split)
            val smooth = u * u * (3f - 2f * u)
            yNorm = -0.20f * (1f - smooth)
            scale = 1.06f - 0.06f * smooth
        }
        val aLin = (t / 0.62f).coerceIn(0f, 1f)
        val alpha = 1f - (1f - aLin) * (1f - aLin)
        return PopCurveSample(offsetYNorm = yNorm, scale = scale, alpha = alpha)
    }

    internal class ShatterParticle(
        var x: Float,
        var y: Float,
        var vx: Float,
        var vy: Float,
        val radiusPx: Float,
        val maxAlpha: Float,
        val color: Int,
        val isDiamond: Boolean,
        var rotationDeg: Float,
        val rotSpeedDegPerSec: Float,
        var ageMs: Float = 0f,
        val lifetimeMs: Float = 290f
    ) {
        fun alpha(): Float {
            val p = (ageMs / lifetimeMs).coerceIn(0f, 1f)
            return maxAlpha * (1f - p).toDouble().pow(1.7).toFloat()
        }

        fun currentRadius(): Float {
            val p = (ageMs / lifetimeMs).coerceIn(0f, 1f)
            return radiusPx * (1f - 0.48f * p)
        }

        fun isAlive(): Boolean = ageMs < lifetimeMs
    }

    internal fun spawnDeleteParticles(
        targetList: MutableList<ShatterParticle>,
        centerX: Float,
        centerY: Float,
        charWidthPx: Float,
        charHeightPx: Float,
        dp: Float,
        primaryInkColor: Int,
        accentColor: Int,
        seed: Int
    ) {
        var s = seed xor 0x5BD1E995
        fun nextFloat(): Float {
            s = s xor (s shl 13)
            s = s xor (s ushr 17)
            s = s xor (s shl 5)
            return ((s ushr 8) and 0x00FFFFFF) / 16777216f
        }

        val halfW = (charWidthPx * 0.42f).coerceIn(2f * dp, 9f * dp)
        val halfH = (charHeightPx * 0.36f).coerceIn(3f * dp, 10f * dp)

        for (i in 0 until MAX_PARTICLES_PER_CHAR) {
            val baseAngle = (i.toFloat() / MAX_PARTICLES_PER_CHAR) * (2.0 * PI)
            val jitter = (nextFloat() - 0.5f) * 0.65
            val angle = baseAngle + jitter

            val speedDp = 24f + nextFloat() * 34f
            val vx = (cos(angle) * speedDp * dp).toFloat()
            val vy = (sin(angle) * speedDp * dp - (10f + nextFloat() * 14f) * dp).toFloat()

            val px = centerX + (nextFloat() * 2f - 1f) * halfW
            val py = centerY + (nextFloat() * 2f - 1f) * halfH
            val radius = (1.1f + nextFloat() * 1.0f) * dp
            val maxAlpha = 0.44f + nextFloat() * 0.16f
            val lifetime = 250f + nextFloat() * 75f
            val useAccent = (i % 3 == 0)
            val color = if (useAccent) accentColor else primaryInkColor
            val isDiamond = (i % 2 == 1)
            val rot = nextFloat() * 360f
            val rotSpeed = (nextFloat() * 2f - 1f) * 180f

            targetList.add(
                ShatterParticle(
                    x = px,
                    y = py,
                    vx = vx,
                    vy = vy,
                    radiusPx = radius,
                    maxAlpha = maxAlpha,
                    color = color,
                    isDiamond = isDiamond,
                    rotationDeg = rot,
                    rotSpeedDegPerSec = rotSpeed,
                    ageMs = 0f,
                    lifetimeMs = lifetime
                )
            )
        }

        while (targetList.size > MAX_LIVE_PARTICLES) {
            targetList.removeAt(0)
        }
    }

    internal fun stepParticles(
        particles: MutableList<ShatterParticle>,
        dtMs: Float,
        dp: Float,
        speedScale: Float = 1f
    ) {
        if (particles.isEmpty()) return
        val clampedDt = dtMs.coerceIn(1f, 48f) * speedScale.coerceIn(0.4f, 2.5f)
        val dtSec = clampedDt / 1000f
        val drag = 0.89.pow((clampedDt / 16.6667f).toDouble()).toFloat()
        val gravityPx = 48f * dp

        val it = particles.iterator()
        while (it.hasNext()) {
            val p = it.next()
            p.ageMs += clampedDt
            if (!p.isAlive()) {
                it.remove()
                continue
            }
            p.x += p.vx * dtSec
            p.y += p.vy * dtSec
            p.vx *= drag
            p.vy = p.vy * drag + gravityPx * dtSec
            p.rotationDeg += p.rotSpeedDegPerSec * dtSec
        }
    }

    internal fun computeDiffBounds(oldText: String, newText: String): Pair<Int, Int> {
        val minLen = minOf(oldText.length, newText.length)
        var prefix = 0
        while (prefix < minLen && oldText[prefix] == newText[prefix]) {
            prefix++
        }
        var suffix = 0
        val maxSuffix = minLen - prefix
        while (suffix < maxSuffix &&
            oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
        ) {
            suffix++
        }
        return prefix to suffix
    }

    fun install(
        appContext: Context,
        config: DxConfig,
        hooker: DxHooker,
        resolvedAnchors: Map<String, AnchorResolutionResult> = emptyMap()
    ) {
        configRef = config
        if (resolvedAnchors.isNotEmpty()) {
            bindAnchors(hooker, resolvedAnchors)
        }
        if (hooksInstalled) return
        hooksInstalled = true
        hooker.registerOwnerResetCallback(OWNER_KEY) { hooksInstalled = false }

        try {
            val onFocus = TextView::class.java.getDeclaredMethod(
                "onFocusChanged",
                Boolean::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Rect::class.java
            )
            onFocus.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.input-fx.focus-changed", onFocus) { chain ->
                val result = chain.proceed()
                try {
                    val et = chain.thisObject as? EditText
                    val focused = (chain.args.getOrNull(0) as? Boolean) == true
                    if (et != null && focused) {
                        attachIfChatInput(et)
                    }
                } catch (_: Throwable) {
                }
                result
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "TextView.onFocusChanged hook skipped: ${t.message}")
        }

        try {
            DxActivityLifecycleHub.ensureInstalled(hooker)
            DxActivityLifecycleHub.registerOnResume(
                id = "infra.chat_input_fx",
                priority = DxActivityLifecycleHub.PRIORITY_FEATURE
            ) { act ->
                if (isChatCapableActivity(act)) {
                    act.window?.decorView?.post {
                        try {
                            if (!act.isFinishing && !act.isDestroyed) {
                                act.window?.decorView?.let { scanForChatFooterInputs(it, 0) }
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Activity.onResume input-fx hook skipped: ${t.message}")
        }

        try {
            val perfClick = View::class.java.getDeclaredMethod("performClick")
            perfClick.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.input-fx.send-btn-click", perfClick) { chain ->
                try {
                    val v = chain.thisObject as? TextView
                    if (v != null && v.isShown && v.length() in 1..6) {
                        val label = v.text?.toString()?.trim()
                        if (label == "发送" || label.equals("Send", ignoreCase = true)) {
                            notifySendButtonTapped()
                        }
                    }
                } catch (_: Throwable) {
                }
                chain.proceed()
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "View.performClick send-btn hook skipped: ${t.message}")
        }

        DxLog.i(TAG, "ChatInputEffectsEngine installed")
    }

    fun bindAnchors(
        hooker: DxHooker,
        resolvedAnchors: Map<String, AnchorResolutionResult>
    ) {
        if (bindPostHookInstalled) return
        val exec = resolvedAnchors["avatar-time.bind-post"]?.executable ?: return
        try {
            hooker.hook(OWNER_KEY, "dx.input-fx.bind-post", exec) { chain ->
                val result = chain.proceed()
                try {
                    val cfg = configRef
                    if (cfg != null) {
                        val style = cfg.getSendAnimStyle()
                        val nowUp = SystemClock.uptimeMillis()
                        if (style != DxConfig.SEND_ANIM_OFF && (nowUp - lastSendEventMs) in 0L..3500L) {
                            val holder = chain.args.getOrNull(0)
                            val msg = chain.args.getOrNull(3)
                            if (holder != null && msg != null) {
                                handleOutgoingBindPost(holder, msg, style, nowUp)
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                result
            }
            bindPostHookInstalled = true
            DxLog.i(TAG, "ChatInputEffectsEngine wired avatar-time.bind-post for exact outgoing bubble fly-in")
        } catch (t: Throwable) {
            DxLog.w(TAG, "bind-post hook skipped: ${t.message}")
        }
    }

    private fun handleOutgoingBindPost(holder: Any, msg: Any, style: String, nowUp: Long) {
        if (!isOutgoingMsg(msg)) return
        val msgId = readMsgLong(msg, "getMsgId") { msgGetMsgIdMethod = it } ?: return
        if (msgId <= 0L) return
        val createTime = readMsgLong(msg, "getCreateTime") { msgGetCreateTimeMethod = it } ?: 0L
        if (createTime > 0L && kotlin.math.abs(System.currentTimeMillis() - createTime) > 20_000L) return

        synchronized(animatedMsgIds) {
            if (!animatedMsgIds.add(msgId)) return
            if (animatedMsgIds.size > 64) {
                val it = animatedMsgIds.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }

        val convertView = readConvertView(holder) ?: return
        val prevAnimAt = (convertView.getTag(TAG_KEY_BUBBLE_ANIM_AT) as? Long) ?: 0L
        if (nowUp - prevAnimAt < 1500L) return
        val curSendEvt = lastSendEventMs
        if (curSendEvt > 0L && lastAnimatedSendEventMs == curSendEvt) return
        lastAnimatedSendEventMs = curSendEvt
        lastBindPostAnimatedMs = nowUp

        val avatarView = readHolderView(holder, "avatarIV") { vhAvatarIvField = it }
            ?: readHolderView(holder, "avatarMask") { vhAvatarMaskField = it }
        val timeTv = readHolderView(holder, "timeTV") { vhTimeTvField = it }
        val dp = convertView.resources.displayMetrics.density

        if (convertView.visibility == View.VISIBLE) {
            animateOutgoingRow(convertView, dp, style, avatarView, timeTv)
        } else {
            convertView.post {
                try {
                    if (convertView.isAttachedToWindow && convertView.visibility == View.VISIBLE) {
                        animateOutgoingRow(convertView, dp, style, avatarView, timeTv)
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun readHolderView(holder: Any, fieldName: String, cacheSetter: (Field) -> Unit): View? {
        val cached = when (fieldName) {
            "avatarIV" -> vhAvatarIvField
            "avatarMask" -> vhAvatarMaskField
            "timeTV" -> vhTimeTvField
            else -> null
        }
        if (cached != null) {
            try {
                return cached.get(holder) as? View
            } catch (_: Throwable) {
            }
        }
        var cur: Class<*>? = holder.javaClass
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField(fieldName)
                f.isAccessible = true
                cacheSetter(f)
                return f.get(holder) as? View
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private fun readConvertView(holder: Any): View? {
        val cached = vhConvertViewField
        if (cached != null) {
            try {
                return cached.get(holder) as? View
            } catch (_: Throwable) {
            }
        }
        var cur: Class<*>? = holder.javaClass
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField("convertView")
                f.isAccessible = true
                vhConvertViewField = f
                return f.get(holder) as? View
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private fun readMsgLong(msg: Any, methodName: String, cacheSetter: (Method) -> Unit): Long? {
        val cached = if (methodName == "getMsgId") msgGetMsgIdMethod else msgGetCreateTimeMethod
        if (cached != null) {
            try {
                return (cached.invoke(msg) as? Number)?.toLong()
            } catch (_: Throwable) {
            }
        }
        var cur: Class<*>? = msg.javaClass
        while (cur != null && cur != Any::class.java) {
            try {
                val m = cur.getDeclaredMethod(methodName)
                m.isAccessible = true
                cacheSetter(m)
                return (m.invoke(msg) as? Number)?.toLong()
            } catch (_: NoSuchMethodException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private fun isOutgoingMsg(msg: Any): Boolean {
        val cf = msgIsSendField
        if (cf != null) {
            try {
                return ((cf.get(msg) as? Number)?.toInt() ?: 0) == 1
            } catch (_: Throwable) {
            }
        }
        var cur: Class<*>? = msg.javaClass
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField("field_isSend")
                f.isAccessible = true
                msgIsSendField = f
                return ((f.get(msg) as? Number)?.toInt() ?: 0) == 1
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        val cm = msgIsSendMethod
        if (cm != null) {
            try {
                return ((cm.invoke(msg) as? Number)?.toInt() ?: 0) == 1
            } catch (_: Throwable) {
            }
        }
        for (mName in arrayOf("getIsSend", "A0")) {
            var c: Class<*>? = msg.javaClass
            while (c != null && c != Any::class.java) {
                try {
                    val m = c.getDeclaredMethod(mName)
                    if (m.returnType == Int::class.javaPrimitiveType) {
                        m.isAccessible = true
                        msgIsSendMethod = m
                        return ((m.invoke(msg) as? Number)?.toInt() ?: 0) == 1
                    }
                } catch (_: NoSuchMethodException) {
                }
                c = c.superclass
            }
        }
        return false
    }

    private fun findBubbleTargetInRow(
        row: View,
        avatarView: View?,
        timeTv: View?,
        dp: Float
    ): View? {
        if (row !is ViewGroup) return null
        fun containsExcluded(v: View): Boolean {
            if (v === avatarView || v === timeTv) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (containsExcluded(c)) return true
                }
            }
            return false
        }

        var bestTextBubble: View? = null
        var bestContainer: View? = null
        var bestArea = 0
        fun walk(v: View, depth: Int) {
            if (depth > 6 || v.visibility != View.VISIBLE) return
            if (v === avatarView || v === timeTv) return
            val cn = v.javaClass.name
            if (cn.contains("Neat") || (v is TextView && v.length() > 0 && v !== timeTv)) {

                val p = v.parent as? ViewGroup
                val candidate = if (p != null && p !== row && !containsExcluded(p) && p.childCount <= 3) p else v
                bestTextBubble = candidate
                return
            }
            if (v is ViewGroup && !containsExcluded(v) && v !== row) {
                val area = v.width * v.height
                if (area > bestArea && v.height >= (24f * dp).toInt() && v.width >= (24f * dp).toInt()) {
                    bestArea = area
                    bestContainer = v
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                    if (bestTextBubble != null) return
                }
            }
        }
        walk(row, 0)
        return bestTextBubble ?: bestContainer
    }

    private fun animateOutgoingRow(
        row: View,
        dp: Float,
        style: String,
        avatarView: View? = null,
        timeTv: View? = null
    ) {
        (row.getTag(TAG_KEY_BUBBLE_ANIM) as? ValueAnimator)?.cancel()
        row.setTag(TAG_KEY_BUBBLE_ANIM_AT, SystemClock.uptimeMillis())

        if (style == DxConfig.SEND_ANIM_FLY_UP) {
            animatePureBubbleFlyIn(row, dp, avatarView, timeTv)
            return
        }

        val startOffsetY = 30f * dp
        if (row.width > 0 && row.height > 0) {
            row.pivotX = row.width * 0.86f
            row.pivotY = row.height * 0.78f
        }
        row.translationY = startOffsetY
        row.translationX = 0f
        row.alpha = 0.04f
        row.scaleX = 0.68f
        row.scaleY = 0.68f

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = scaleBubbleDuration(360L)
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                if (row.width > 0 && row.height > 0) {
                    row.pivotX = row.width * 0.86f
                    row.pivotY = row.height * 0.78f
                }
                val sample = evalSendFlyUpCurve(t)
                row.translationY = startOffsetY * (1f - sample.arcProgress)
                val sc = (0.68f + 0.32f * sample.scale).coerceIn(0.68f, 1.13f)
                row.scaleX = sc
                row.scaleY = sc
                row.alpha = (0.04f + 0.96f * (t / 0.22f).coerceIn(0f, 1f))
            }
            addListener(object : AnimatorListenerAdapter() {
                private fun restore() {
                    row.translationY = 0f
                    row.translationX = 0f
                    row.scaleX = 1f
                    row.scaleY = 1f
                    row.alpha = 1f
                    row.setTag(TAG_KEY_BUBBLE_ANIM, null)
                }
                override fun onAnimationEnd(animation: Animator) = restore()
                override fun onAnimationCancel(animation: Animator) = restore()
            })
        }
        row.setTag(TAG_KEY_BUBBLE_ANIM, anim)
        anim.start()
    }

    private fun animatePureBubbleFlyIn(
        row: View,
        dp: Float,
        avatarView: View?,
        timeTv: View?
    ) {
        val target = findBubbleTargetInRow(row, avatarView, timeTv, dp) ?: row
        val isBubbleOnly = target !== row

        val savedClips = ArrayList<Triple<ViewGroup, Boolean, Boolean>>(4)
        var p = target.parent
        var hops = 0
        while (p is ViewGroup && hops++ < 5) {
            savedClips.add(Triple(p, p.clipChildren, p.clipToPadding))
            p.clipChildren = false
            p.clipToPadding = false
            if (p is android.widget.ListView || p.javaClass.name.contains("RecyclerView")) break
            p = p.parent
        }

        var startDx = -148f * dp
        var startDy = 74f * dp
        var calibrated = false
        val locBuf = IntArray(2)

        fun calibrateFromLiveCoords() {
            if (calibrated || target.width <= 0 || target.height <= 0) return
            if (lastInputScreenLeft >= 0f && lastInputScreenTop > 0f) {
                val curTx = target.translationX
                val curTy = target.translationY
                target.getLocationInWindow(locBuf)
                val restingX = locBuf[0] - curTx
                val restingY = locBuf[1] - curTy
                val rawDx = (lastInputScreenLeft + 18f * dp) - restingX
                val rawDy = (lastInputScreenTop + 4f * dp) - restingY
                startDx = rawDx.coerceIn(-240f * dp, -64f * dp)
                startDy = rawDy.coerceIn(42f * dp, 128f * dp)
            }
            calibrated = true
        }

        calibrateFromLiveCoords()
        if (target.width > 0 && target.height > 0) {
            target.pivotX = target.width * 0.5f
            target.pivotY = target.height * 0.5f
        }
        target.translationX = startDx
        target.translationY = startDy
        target.scaleX = 0.86f
        target.scaleY = 0.86f
        target.alpha = 0.15f

        if (isBubbleOnly && avatarView != null && avatarView.visibility == View.VISIBLE) {
            avatarView.alpha = 0.25f
            avatarView.animate().cancel()
            avatarView.animate().alpha(1f).setDuration(scaleBubbleDuration(220L)).start()
        }

        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = scaleBubbleDuration(350L)
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                if (!calibrated) calibrateFromLiveCoords()
                if (target.width > 0 && target.height > 0) {
                    target.pivotX = target.width * 0.5f
                    target.pivotY = target.height * 0.5f
                }
                val s = evalPureBubbleFlyInCurve(t)
                target.translationX = startDx * (1f - s.progressX)
                target.translationY = startDy * (1f - s.progressY)
                target.scaleX = s.scale
                target.scaleY = s.scale
                target.alpha = s.alpha
            }
            addListener(object : AnimatorListenerAdapter() {
                private fun restore() {
                    target.translationX = 0f
                    target.translationY = 0f
                    target.scaleX = 1f
                    target.scaleY = 1f
                    target.alpha = 1f
                    if (isBubbleOnly && avatarView != null) {
                        avatarView.alpha = 1f
                    }
                    for ((vg, cc, ctp) in savedClips) {
                        try {
                            vg.clipChildren = cc
                            vg.clipToPadding = ctp
                        } catch (_: Throwable) {
                        }
                    }
                    row.setTag(TAG_KEY_BUBBLE_ANIM, null)
                }
                override fun onAnimationEnd(animation: Animator) = restore()
                override fun onAnimationCancel(animation: Animator) = restore()
            })
        }
        row.setTag(TAG_KEY_BUBBLE_ANIM, anim)
        anim.start()
    }

    private fun animateBubbleArrivalSettle(row: View, dp: Float) {
        (row.getTag(TAG_KEY_BUBBLE_ANIM) as? ValueAnimator)?.cancel()
        row.setTag(TAG_KEY_BUBBLE_ANIM_AT, SystemClock.uptimeMillis())
        row.pivotX = (row.width * 0.85f).coerceAtLeast(1f)
        row.pivotY = (row.height * 0.55f).coerceAtLeast(1f)
        row.alpha = 0.0f
        row.scaleX = 0.88f
        row.scaleY = 0.88f
        row.translationY = 18f * dp
        val anim = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = scaleBubbleDuration(120L)
            duration = scaleBubbleDuration(280L)
            interpolator = LinearInterpolator()
            addUpdateListener { a ->
                val t = a.animatedValue as Float
                val s = evalPopInCurve(t)
                row.alpha = s.alpha
                row.translationY = s.offsetYNorm * 18f * dp
                row.scaleX = 0.88f + 0.12f * s.scale.coerceIn(0.85f, 1.06f)
                row.scaleY = 0.88f + 0.12f * s.scale.coerceIn(0.85f, 1.06f)
            }
            addListener(object : AnimatorListenerAdapter() {
                private fun restore() {
                    row.translationY = 0f
                    row.scaleX = 1f
                    row.scaleY = 1f
                    row.alpha = 1f
                    row.setTag(TAG_KEY_BUBBLE_ANIM, null)
                }
                override fun onAnimationEnd(animation: Animator) = restore()
                override fun onAnimationCancel(animation: Animator) = restore()
            })
        }
        row.setTag(TAG_KEY_BUBBLE_ANIM, anim)
        anim.start()
    }

    fun attachIfChatInput(editText: EditText) {
        if (configRef == null) return
        if (editText.getTag(TAG_KEY_CONTROLLER) is InputEffectController) return
        if (!isEligibleChatInput(editText)) return

        val controller = InputEffectController(editText)
        editText.setTag(TAG_KEY_CONTROLLER, controller)
        controller.bind()
        attachedControllers.add(controller)
        DxLog.d(TAG, "Attached chat input effects controller to ${editText.javaClass.simpleName}")
    }

    fun onSettingsChanged() {
        val cfg = configRef ?: return
        val popOn = cfg.isInputPopAnimEnabled()
        val delOn = cfg.isInputDeleteParticlesEnabled()
        if (!popOn || !delOn) {
            val snapshot = synchronized(attachedControllers) { attachedControllers.toList() }
            for (c in snapshot) {
                if (!popOn) c.clearPopGlyphsSafely()
                if (!delOn) c.clearParticles()
            }
        }
    }

    private fun isChatCapableActivity(act: Activity): Boolean {
        val name = act.javaClass.name
        return name.contains("LauncherUI") || name.contains("ChattingUI")
    }

    private fun scanForChatFooterInputs(node: View, depth: Int) {
        if (depth > 14) return
        val clsName = node.javaClass.name
        if (clsName.endsWith("ChatFooterBottom") || clsName.endsWith("SmileyPanelImpl") || clsName.endsWith("AppPanel")) {
            return
        }
        if (node is EditText) {
            attachIfChatInput(node)
            return
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val ch = node.getChildAt(i) ?: continue
                scanForChatFooterInputs(ch, depth + 1)
            }
        }
    }

    private fun isEligibleChatInput(et: EditText): Boolean {
        if (!et.isFocusable || !et.isEnabled) return false
        val variation = et.inputType and InputType.TYPE_MASK_VARIATION
        if (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) {
            return false
        }
        var cur = et.parent
        var hops = 0
        while (cur is View && hops < 12) {
            val name = cur.javaClass.name
            if (name.endsWith("ChatFooterBottom") ||
                name.endsWith("SmileyPanelImpl") ||
                name.endsWith("AppPanel") ||
                name.contains("Search")
            ) {
                return false
            }
            if (name.endsWith("ChatFooter")) {
                return true
            }
            cur = cur.parent
            hops++
        }
        return false
    }

    private class TransparentMaskSpan(val createdAtMs: Long) : CharacterStyle() {
        override fun updateDrawState(tp: TextPaint) {
            tp.color = Color.TRANSPARENT
        }
    }

    private data class ActivePopGlyph(
        val text: String,
        val span: TransparentMaskSpan,
        val startTimeMs: Long,
        val durationMs: Long
    )

    private data class DeletedGlyphBox(
        val charIndexInOldSlice: Int,
        val centerX: Float,
        val centerY: Float,
        val widthPx: Float,
        val heightPx: Float
    )

    private class InputEffectController(editText: EditText) : TextWatcher, View.OnAttachStateChangeListener {
        private val editTextRef = WeakReference(editText)
        private val overlay = InputEffectsOverlayDrawable(this)

        private val popGlyphs = ArrayList<ActivePopGlyph>()
        private val particles = ArrayList<ShatterParticle>()

        private var pendingOldSlice: String = ""
        private var pendingDeleteBoxes: List<DeletedGlyphBox> = emptyList()
        private var pendingStart: Int = 0
        private var pendingBefore: Int = 0
        private var pendingCount: Int = 0
        private var pendingNewSlice: String = ""

        private var isBound: Boolean = false
        private var overlayAttached: Boolean = false
        private var animating: Boolean = false
        private var lastFrameMs: Long = 0L
        private var seedCounter: Int = 1337

        private val frameRunnable = Runnable { stepAnimationFrame() }

        fun bind() {
            if (isBound) return
            val et = editTextRef.get() ?: return
            isBound = true
            et.addTextChangedListener(this)
            et.addOnAttachStateChangeListener(this)
            ensureOverlayAttached(et)
        }

        private fun ensureOverlayAttached(et: EditText) {
            if (overlayAttached) return
            try {
                overlay.setBounds(0, 0, et.width, et.height)
                et.overlay.add(overlay)
                overlayAttached = true
            } catch (_: Throwable) {
            }
        }

        override fun onViewAttachedToWindow(v: View) {
            val et = editTextRef.get() ?: return
            ensureOverlayAttached(et)
        }

        override fun onViewDetachedFromWindow(v: View) {
            clearPopGlyphsSafely()
            clearParticles()
            stopLoop()
            if (overlayAttached) {
                overlayAttached = false
                try {
                    v.overlay.remove(overlay)
                } catch (_: Throwable) {
                }
            }
        }

        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
            pendingOldSlice = ""
            pendingDeleteBoxes = emptyList()
            val cfg = configRef ?: return
            val flyEnabled = cfg.getSendAnimStyle() != DxConfig.SEND_ANIM_OFF
            if (!cfg.isInputPopAnimEnabled() && !cfg.isInputDeleteParticlesEnabled() && !flyEnabled) return
            if (s == null || count <= 0) return
            if (start < 0 || start + count > s.length) return

            pendingOldSlice = s.subSequence(start, start + minOf(count, 64)).toString()

            if (cfg.isInputDeleteParticlesEnabled() && count <= 16) {
                val et = editTextRef.get() ?: return
                val layout = et.layout ?: return
                val boxes = ArrayList<DeletedGlyphBox>(4)
                val vOffset = computeVerticalTextOffset(et, layout)
                val padLeft = et.compoundPaddingLeft - et.scrollX
                val padTop = et.compoundPaddingTop + vOffset - et.scrollY
                val dp = et.resources.displayMetrics.density

                var idx = 0
                val cpPositions = ArrayList<Pair<Int, Int>>()
                while (idx < pendingOldSlice.length) {
                    val cp = Character.codePointAt(pendingOldSlice, idx)
                    val len = Character.charCount(cp)
                    if (!Character.isWhitespace(cp)) {
                        cpPositions.add(idx to len)
                    }
                    idx += len
                }
                val startPick = (cpPositions.size - 4).coerceAtLeast(0)
                for (i in startPick until cpPositions.size) {
                    val (relIdx, cpLen) = cpPositions[i]
                    val absOffset = start + relIdx
                    if (absOffset >= s.length) continue
                    try {
                        val line = layout.getLineForOffset(absOffset)
                        val x1 = padLeft + layout.getPrimaryHorizontal(absOffset)
                        val endOff = (absOffset + cpLen).coerceAtMost(s.length)
                        val x2Raw = if (layout.getLineForOffset(endOff) == line) {
                            padLeft + layout.getPrimaryHorizontal(endOff)
                        } else {
                            x1 + et.paint.measureText(pendingOldSlice, relIdx, relIdx + cpLen)
                        }
                        val charW = kotlin.math.abs(x2Raw - x1).coerceAtLeast(6f * dp)
                        val left = minOf(x1, x2Raw)
                        val lineTop = padTop + layout.getLineTop(line).toFloat()
                        val lineBottom = padTop + layout.getLineBottom(line).toFloat()
                        val charH = (lineBottom - lineTop).coerceAtLeast(10f * dp)
                        boxes.add(
                            DeletedGlyphBox(
                                charIndexInOldSlice = relIdx,
                                centerX = left + charW * 0.5f,
                                centerY = lineTop + charH * 0.52f,
                                widthPx = charW,
                                heightPx = charH
                            )
                        )
                    } catch (_: Throwable) {
                    }
                }
                pendingDeleteBoxes = boxes
            }
        }

        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            pendingStart = start
            pendingBefore = before
            pendingCount = count
            pendingNewSlice = if (s != null && count in 1..64 && start >= 0 && start + count <= s.length) {
                s.subSequence(start, start + count).toString()
            } else {
                ""
            }
        }

        override fun afterTextChanged(editable: Editable?) {
            val et = editTextRef.get() ?: return
            val cfg = configRef ?: return
            if (editable == null) return
            if (!et.isAttachedToWindow || et.width <= 0 || et.height <= 0) return

            val popOn = cfg.isInputPopAnimEnabled()
            val delOn = cfg.isInputDeleteParticlesEnabled()
            val sendStyle = cfg.getSendAnimStyle()
            val flyOn = sendStyle == DxConfig.SEND_ANIM_FLY_UP || sendStyle == DxConfig.SEND_ANIM_POP_BOUNCE
            if (!popOn && !delOn && !flyOn) return

            ensureOverlayAttached(et)

            val (commonPrefix, commonSuffix) = if (pendingOldSlice.isNotEmpty() && pendingNewSlice.isNotEmpty()) {
                computeDiffBounds(pendingOldSlice, pendingNewSlice)
            } else {
                0 to 0
            }

            val removedLen = pendingBefore - commonPrefix - commonSuffix
            val recentSendTap = (SystemClock.uptimeMillis() - lastSendButtonTapMs) < 900L
            val isLikelySendClear = pendingStart == 0 && pendingBefore > 0 && pendingCount == 0 && editable.isEmpty() &&
                (recentSendTap || pendingBefore >= 1)
            if (isLikelySendClear && flyOn && pendingOldSlice.isNotBlank()) {
                lastSendEventMs = SystemClock.uptimeMillis()
                try {
                    val loc = IntArray(2)
                    et.getLocationInWindow(loc)
                    if (loc[1] > 0) {
                        lastInputScreenLeft = loc[0].toFloat()
                        lastInputScreenTop = loc[1].toFloat()
                        lastInputWidth = et.width.toFloat()
                    }
                } catch (_: Throwable) {
                }
                launchSendFlyUp(et, pendingOldSlice.trim(), cfg)
            }

            if (delOn && removedLen > 0 && !isLikelySendClear && pendingCount < pendingBefore) {
                val delStartRel = commonPrefix
                val delEndRel = pendingBefore - commonSuffix
                val matchedBoxes = pendingDeleteBoxes.filter {
                    it.charIndexInOldSlice in delStartRel until delEndRel
                }
                val toEmit = if (matchedBoxes.size > MAX_DELETED_CHARS_PER_EVENT) {
                    matchedBoxes.takeLast(MAX_DELETED_CHARS_PER_EVENT)
                } else {
                    matchedBoxes
                }
                if (toEmit.isNotEmpty()) {
                    val dp = et.resources.displayMetrics.density
                    val inkColor = et.currentTextColor
                    val scheme = GlobalBgFeature.resolveMonetScheme(et.context, cfg)
                    val accentColor = scheme.primary
                    for (box in toEmit) {
                        seedCounter = seedCounter * 31 + box.centerX.toInt() + box.charIndexInOldSlice * 17 + 7
                        spawnDeleteParticles(
                            targetList = particles,
                            centerX = box.centerX,
                            centerY = box.centerY,
                            charWidthPx = box.widthPx,
                            charHeightPx = box.heightPx,
                            dp = dp,
                            primaryInkColor = inkColor,
                            accentColor = accentColor,
                            seed = seedCounter
                        )
                    }
                    startLoopIfNeeded(et)
                }
            }

            val insertedLen = pendingCount - commonPrefix - commonSuffix
            if (popOn && insertedLen > 0 && pendingCount <= 32 && pendingNewSlice.isNotEmpty()) {
                val insRelStart = commonPrefix
                val insRelEnd = (pendingCount - commonSuffix).coerceAtMost(pendingNewSlice.length)
                if (insRelStart < insRelEnd) {
                    val cpList = ArrayList<Pair<Int, Int>>()
                    var rel = insRelStart
                    while (rel < insRelEnd) {
                        val cp = Character.codePointAt(pendingNewSlice, rel)
                        val len = Character.charCount(cp)
                        if (!Character.isWhitespace(cp)) {
                            val absStart = pendingStart + rel
                            val absEnd = absStart + len
                            if (absStart >= 0 && absEnd <= editable.length) {

                                val hasReplacement = editable.getSpans(absStart, absEnd, ReplacementSpan::class.java).isNotEmpty()
                                if (!hasReplacement) {
                                    cpList.add(absStart to absEnd)
                                }
                            }
                        }
                        rel += len
                    }

                    val capped = if (cpList.size > MAX_POP_CHARS_PER_EVENT) {
                        cpList.takeLast(MAX_POP_CHARS_PER_EVENT)
                    } else {
                        cpList
                    }

                    if (capped.isNotEmpty()) {
                        val now = SystemClock.uptimeMillis()
                        val popDurationMs = cfg.scaleBubbleAnimDuration(POP_DURATION_MS)
                        val popStaggerMs = ((POP_STAGGER_MS * 100f) / cfg.getBubbleAnimSpeedPct().coerceIn(40, 250))
                            .toLong()
                            .coerceIn(8L, 60L)
                        capped.forEachIndexed { idx, (absStart, absEnd) ->
                            val glyphText = editable.subSequence(absStart, absEnd).toString()
                            val span = TransparentMaskSpan(now)
                            try {
                                editable.setSpan(span, absStart, absEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                                popGlyphs.add(
                                    ActivePopGlyph(
                                        text = glyphText,
                                        span = span,
                                        startTimeMs = now + idx * popStaggerMs,
                                        durationMs = popDurationMs
                                    )
                                )
                            } catch (_: Throwable) {
                            }
                        }
                        startLoopIfNeeded(et)
                    }
                }
            }

            pendingOldSlice = ""
            pendingDeleteBoxes = emptyList()
            pendingNewSlice = ""
            pendingBefore = 0
            pendingCount = 0
        }

        private fun launchSendFlyUp(et: EditText, sentText: String, cfg: DxConfig) {
            try {
                val root = et.rootView as? ViewGroup ?: return
                if (root.width <= 0 || root.height <= 0) return
                val dp = et.resources.displayMetrics.density
                val style = cfg.getSendAnimStyle()
                if (style == DxConfig.SEND_ANIM_OFF) return

                val chatList = findActiveChatMessageList(et, root) ?: return
                val prevCount = chatList.childCount
                val prevLastChild = if (prevCount > 0) chatList.getChildAt(prevCount - 1) else null
                val prevLastBottom = prevLastChild?.bottom ?: -1
                val prevLastSnippet = prevLastChild?.let { extractPrimarySnippet(it) }.orEmpty()
                val needle = sentText.trim().take(16)
                val startMs = SystemClock.uptimeMillis()
                val sendEvtSnap = lastSendEventMs

                var watcher: Runnable? = null
                watcher = Runnable {
                    try {
                        if (!chatList.isAttachedToWindow) return@Runnable

                        if (sendEvtSnap > 0L && lastAnimatedSendEventMs == sendEvtSnap) return@Runnable
                        if (bindPostHookInstalled && lastBindPostAnimatedMs >= startMs - 80L) return@Runnable
                        val elapsed = SystemClock.uptimeMillis() - startMs
                        val curCount = chatList.childCount
                        val curLast = if (curCount > 0) chatList.getChildAt(curCount - 1) else null
                        val curSnippet = curLast?.let { extractPrimarySnippet(it) }.orEmpty()
                        val matchedRow: View? = when {
                            curLast != null && curLast !== prevLastChild && curLast.visibility == View.VISIBLE -> curLast
                            curLast != null && needle.isNotEmpty() && curSnippet != prevLastSnippet && curSnippet.contains(needle) -> curLast
                            curLast != null && curLast.bottom != prevLastBottom && prevLastBottom > 0 && curCount >= prevCount -> curLast
                            else -> findRowContainingTextNearBottom(chatList, needle, prevLastChild)
                        }
                        if (matchedRow != null) {
                            val prevAt = (matchedRow.getTag(TAG_KEY_BUBBLE_ANIM_AT) as? Long) ?: 0L
                            if (SystemClock.uptimeMillis() - prevAt >= 1500L) {
                                lastAnimatedSendEventMs = sendEvtSnap
                                animateRealOutgoingBubble(matchedRow, dp, style)
                            }
                            return@Runnable
                        }
                        if (elapsed < 380L) {
                            watcher?.let { chatList.postOnAnimation(it) }
                        } else if (!bindPostHookInstalled && curLast != null && curLast.visibility == View.VISIBLE) {
                            val prevAt = (curLast.getTag(TAG_KEY_BUBBLE_ANIM_AT) as? Long) ?: 0L
                            if (SystemClock.uptimeMillis() - prevAt >= 1500L) {
                                lastAnimatedSendEventMs = sendEvtSnap
                                animateRealOutgoingBubble(curLast, dp, style)
                            }
                        }
                    } catch (_: Throwable) {
                    }
                }
                chatList.postOnAnimation(watcher)
            } catch (_: Throwable) {
            }
        }

        private fun findActiveChatMessageList(et: EditText, decorRoot: ViewGroup): ViewGroup? {
            var scope: ViewGroup? = null
            var cur: View? = et
            var hops = 0
            while (cur != null && cur !== decorRoot && hops++ < 14) {
                val p = cur.parent as? ViewGroup ?: break
                val pName = p.javaClass.name
                if (pName.contains("TestTimeForChatting") ||
                    pName.contains("SwipeBackLayout") ||
                    pName.contains("ChattingUI") ||
                    pName.contains("MMChattingListView")
                ) {
                    scope = p
                    break
                }

                if (hops >= 3 && hasChatListSibling(p, cur)) {
                    scope = p
                    break
                }
                cur = p
            }
            val searchRoot = scope ?: decorRoot
            var bestStrict: ViewGroup? = null
            var bestStrictArea = 0
            fun walk(v: View, depth: Int) {
                if (depth > 14 || v.visibility != View.VISIBLE) return
                val cls = v.javaClass.name
                val isRealList = (v is android.widget.ListView && !cls.contains("Conversation") && !cls.contains("PullDown")) ||
                    (cls.contains("RecyclerView") && !cls.contains("Conversation") && !cls.contains("Smiley") && !cls.contains("Emoji") && !cls.contains("WxRecycler"))
                if (v is ViewGroup && isRealList && v.childCount > 0 && v.height > (120f * et.resources.displayMetrics.density).toInt()) {
                    val area = v.width * v.height
                    if (area > bestStrictArea) {
                        bestStrictArea = area
                        bestStrict = v
                    }
                }
                if (v is ViewGroup) {
                    for (i in 0 until v.childCount) {
                        v.getChildAt(i)?.let { walk(it, depth + 1) }
                    }
                }
            }
            walk(searchRoot, 0)
            return bestStrict
        }

        private fun hasChatListSibling(parent: ViewGroup, excludeSubtree: View): Boolean {
            fun scan(v: View, d: Int): Boolean {
                if (d > 6 || v === excludeSubtree || v.visibility != View.VISIBLE) return false
                val cls = v.javaClass.name
                if ((v is android.widget.ListView && !cls.contains("Conversation") && !cls.contains("PullDown")) ||
                    (cls.contains("RecyclerView") && !cls.contains("Conversation") && !cls.contains("Smiley") && !cls.contains("Emoji") && !cls.contains("WxRecycler"))
                ) {
                    return v is ViewGroup && v.childCount > 0
                }
                if (v is ViewGroup) {
                    for (i in 0 until v.childCount) {
                        if (scan(v.getChildAt(i) ?: continue, d + 1)) return true
                    }
                }
                return false
            }
            return scan(parent, 0)
        }

        private fun extractPrimarySnippet(v: View, depth: Int = 0): String {
            if (depth > 6) return ""
            if (v is TextView) {
                val t = v.text?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) return t.take(32)
            } else if (v.javaClass.name.contains("Neat")) {
                try {
                    val m = v.javaClass.getMethod("a")
                    val t = (m.invoke(v) as? CharSequence)?.toString()?.trim().orEmpty()
                    if (t.isNotEmpty()) return t.take(32)
                } catch (_: Throwable) {
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val ch = v.getChildAt(i) ?: continue
                    val s = extractPrimarySnippet(ch, depth + 1)
                    if (s.isNotEmpty()) return s
                }
            }
            return ""
        }

        private fun findRowContainingTextNearBottom(list: ViewGroup, needle: String, skip: View?): View? {
            if (needle.isEmpty()) return null
            val count = list.childCount
            for (i in (count - 1) downTo maxOf(0, count - 3)) {
                val c = list.getChildAt(i) ?: continue
                if (c !== skip && containsText(c, needle, 0)) return c
            }
            return null
        }

        private fun containsText(v: View, needle: String, depth: Int): Boolean {
            if (depth > 6) return false
            if (v is TextView) {
                val t = v.text?.toString()
                if (!t.isNullOrEmpty() && t.contains(needle)) return true
            } else if (v.javaClass.name.contains("Neat")) {
                try {
                    val m = v.javaClass.getMethod("a")
                    val t = (m.invoke(v) as? CharSequence)?.toString()
                    if (!t.isNullOrEmpty() && t.contains(needle)) return true
                } catch (_: Throwable) {
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val ch = v.getChildAt(i) ?: continue
                    if (containsText(ch, needle, depth + 1)) return true
                }
            }
            return false
        }

        private fun animateRealOutgoingBubble(row: View, dp: Float, style: String) {
            animateOutgoingRow(row, dp, style)
        }

        private fun startLoopIfNeeded(et: EditText) {
            overlay.setBounds(0, 0, et.width, et.height)
            if (!animating) {
                animating = true
                lastFrameMs = SystemClock.uptimeMillis()
                et.postOnAnimation(frameRunnable)
            }
            overlay.invalidateSelf()
        }

        private fun stopLoop() {
            animating = false
            editTextRef.get()?.removeCallbacks(frameRunnable)
        }

        private fun stepAnimationFrame() {
            val et = editTextRef.get()
            if (et == null || !et.isAttachedToWindow) {
                stopLoop()
                return
            }

            val now = SystemClock.uptimeMillis()
            val dtMs = (now - lastFrameMs).coerceIn(1f.toLong(), 48L).toFloat()
            lastFrameMs = now

            if (particles.isNotEmpty()) {
                stepParticles(
                    particles = particles,
                    dtMs = dtMs,
                    dp = et.resources.displayMetrics.density,
                    speedScale = currentBubbleSpeedScale()
                )
            }

            val editable = et.text
            val it = popGlyphs.iterator()
            while (it.hasNext()) {
                val g = it.next()
                val spanStart = editable?.getSpanStart(g.span) ?: -1
                val elapsed = now - g.startTimeMs
                val expired = (now - g.span.createdAtMs) > (g.durationMs + MAX_POP_CHARS_PER_EVENT * 60L + 350L)
                if (spanStart < 0 || elapsed >= g.durationMs || expired) {
                    try {
                        editable?.removeSpan(g.span)
                    } catch (_: Throwable) {
                    }
                    it.remove()
                }
            }

            overlay.setBounds(0, 0, et.width, et.height)
            overlay.invalidateSelf()

            if (popGlyphs.isNotEmpty() || particles.isNotEmpty()) {
                et.postOnAnimation(frameRunnable)
            } else {
                animating = false

                stripAllMaskSpans(editable)
            }
        }

        fun clearPopGlyphsSafely() {
            val editable = editTextRef.get()?.text
            for (g in popGlyphs) {
                try {
                    editable?.removeSpan(g.span)
                } catch (_: Throwable) {
                }
            }
            popGlyphs.clear()
            stripAllMaskSpans(editable)
            overlay.invalidateSelf()
        }

        fun clearParticles() {
            particles.clear()
            overlay.invalidateSelf()
        }

        private fun stripAllMaskSpans(editable: Editable?) {
            if (editable == null) return
            try {
                val spans = editable.getSpans(0, editable.length, TransparentMaskSpan::class.java)
                for (sp in spans) {
                    editable.removeSpan(sp)
                }
            } catch (_: Throwable) {
            }
        }

        fun drawOverlay(canvas: Canvas, glyphPaint: Paint, particlePaint: Paint) {
            val et = editTextRef.get() ?: return
            if (et.width <= 0 || et.height <= 0) return

            val now = SystemClock.uptimeMillis()

            if (popGlyphs.isNotEmpty()) {
                val layout = et.layout
                val editable = et.text
                if (layout != null && editable != null) {
                    val vOffset = computeVerticalTextOffset(et, layout)
                    val padLeft = et.compoundPaddingLeft - et.scrollX
                    val padTop = et.compoundPaddingTop + vOffset - et.scrollY

                    glyphPaint.set(et.paint)
                    glyphPaint.isAntiAlias = true
                    val baseColor = et.currentTextColor
                    val baseAlpha = Color.alpha(baseColor)
                    val riseDistancePx = et.textSize * 0.52f

                    canvas.save()

                    canvas.clipRect(
                        et.compoundPaddingLeft.toFloat(),
                        0f,
                        (et.width - et.compoundPaddingRight).toFloat().coerceAtLeast(et.compoundPaddingLeft.toFloat()),
                        et.height.toFloat()
                    )

                    for (g in popGlyphs) {
                        val spanStart = editable.getSpanStart(g.span)
                        if (spanStart < 0 || spanStart >= editable.length) continue
                        val elapsed = now - g.startTimeMs
                        if (elapsed < 0L) continue
                        val t = (elapsed.toFloat() / g.durationMs.toFloat()).coerceIn(0f, 1f)
                        val sample = evalPopInCurve(t)

                        try {
                            val line = layout.getLineForOffset(spanStart)
                            val x = padLeft + layout.getPrimaryHorizontal(spanStart)
                            val baselineY = padTop + layout.getLineBaseline(line).toFloat()
                            val charW = glyphPaint.measureText(g.text)
                            val pivotX = x + charW * 0.5f
                            val pivotY = baselineY - et.textSize * 0.34f

                            glyphPaint.color = baseColor
                            glyphPaint.alpha = (baseAlpha * sample.alpha).toInt().coerceIn(0, 255)

                            canvas.save()
                            canvas.translate(0f, sample.offsetYNorm * riseDistancePx)
                            canvas.scale(sample.scale, sample.scale, pivotX, pivotY)
                            canvas.drawText(g.text, x, baselineY, glyphPaint)
                            canvas.restore()
                        } catch (_: Throwable) {
                        }
                    }

                    canvas.restore()
                }
            }

            if (particles.isNotEmpty()) {
                canvas.save()
                canvas.clipRect(0f, 0f, et.width.toFloat(), et.height.toFloat())
                particlePaint.style = Paint.Style.FILL
                for (p in particles) {
                    val alpha = p.alpha()
                    if (alpha <= 0.01f) continue
                    val r = p.currentRadius()
                    if (r <= 0.25f) continue

                    particlePaint.color = p.color
                    particlePaint.alpha = (255 * alpha).toInt().coerceIn(0, 255)

                    if (p.isDiamond) {
                        canvas.save()
                        canvas.translate(p.x, p.y)
                        canvas.rotate(p.rotationDeg)
                        canvas.drawRect(-r, -r, r, r, particlePaint)
                        canvas.restore()
                    } else {
                        canvas.drawCircle(p.x, p.y, r, particlePaint)
                    }
                }
                canvas.restore()
            }
        }

        private fun computeVerticalTextOffset(et: EditText, layout: Layout): Int {
            val vGravity = et.gravity and Gravity.VERTICAL_GRAVITY_MASK
            if (vGravity == Gravity.TOP) return 0
            val vSpace = et.height - et.compoundPaddingTop - et.compoundPaddingBottom
            val layoutH = layout.height
            if (layoutH >= vSpace) return 0
            return when (vGravity) {
                Gravity.CENTER_VERTICAL -> (vSpace - layoutH) / 2
                Gravity.BOTTOM -> vSpace - layoutH
                else -> 0
            }
        }
    }

    private class InputEffectsOverlayDrawable(
        private val controller: InputEffectController
    ) : Drawable() {
        private val glyphPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val particlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun draw(canvas: Canvas) {
            controller.drawOverlay(canvas, glyphPaint, particlePaint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Android API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class SendFlyUpOverlayDrawable(
        private val root: ViewGroup,
        private val dp: Float,
        private val text: String,
        textPaintTemplate: TextPaint,
        private val bubbleColor: Int,
        private val borderColor: Int,
        private val textColor: Int,
        private val startX: Float,
        private val startY: Float,
        private val startW: Float,
        private val startH: Float
    ) : Drawable() {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = bubbleColor
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f * dp
            color = borderColor
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            set(textPaintTemplate)
            color = textColor
            textSize = textPaintTemplate.textSize.coerceIn(14f * dp, 18.5f * dp)
        }
        private val rect = RectF()
        private var progress: Float = 0f

        private val padX = 16f * dp
        private val padY = 10f * dp
        private val pillW = (textPaint.measureText(text) + padX * 2f).coerceIn(58f * dp, (root.width * 0.68f).coerceAtMost(startW))
        private val pillH = (textPaint.textSize * 1.48f + padY * 2f).coerceAtLeast(40f * dp)
        private val endX = (root.width - 62f * dp - pillW).coerceAtLeast(16f * dp)
        private val endY = (startY - 128f * dp).coerceAtLeast(72f * dp)
        private val initX = startX + (startW - pillW).coerceAtLeast(0f) * 0.22f

        private val initY = startY + (startH - pillH) * 0.5f + 26f * dp

        fun start() {
            setBounds(0, 0, root.width, root.height)
            root.overlay.add(this)
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = scaleBubbleDuration(520L)

                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    progress = anim.animatedValue as Float
                    invalidateSelf()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        try {
                            root.overlay.remove(this@SendFlyUpOverlayDrawable)
                        } catch (_: Throwable) {
                        }
                    }
                })
                start()
            }
        }

        override fun draw(canvas: Canvas) {
            val s = evalSendFlyUpCurve(progress)
            if (s.alpha <= 0.01f) return

            val clampedXFrac = s.arcProgress.coerceIn(0f, 1.04f)
            val curX = initX + (endX - initX) * clampedXFrac
            val curY = initY + (endY - initY) * s.arcProgress
            val cx = curX + pillW * 0.5f
            val cy = curY + pillH * 0.5f

            canvas.save()
            canvas.scale(s.scale, s.scale, cx, cy)

            val corner = 20f * dp
            rect.set(curX, curY, curX + pillW, curY + pillH)
            bgPaint.color = bubbleColor
            bgPaint.alpha = (Color.alpha(bubbleColor) * s.alpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, corner, corner, bgPaint)

            borderPaint.color = borderColor
            borderPaint.alpha = (210 * s.alpha).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(rect, corner, corner, borderPaint)

            textPaint.color = textColor
            textPaint.alpha = (255 * s.alpha).toInt().coerceIn(0, 255)
            val fm = textPaint.fontMetrics
            val baselineY = cy - (fm.ascent + fm.descent) * 0.5f
            canvas.drawText(text, curX + padX, baselineY, textPaint)

            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}

        @Deprecated("Deprecated in Android API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
