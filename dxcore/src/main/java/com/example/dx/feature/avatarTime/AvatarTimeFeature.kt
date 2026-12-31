package com.example.dx.feature.avatarTime

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.feature.globalBg.GlobalBgFeature
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil

class AvatarTimeFeature : BaseDxFeature() {
    override val key = "avatar_time"
    override val displayName = "头像上方显示发送时间"
    override val description = "在聊天头像正上方以 HH:mm:ss 显示消息发送时间（自动微调行顶间距，绝不裁切或遮挡）"

    companion object {
        private const val TAG = "AvatarTime"

        private const val TAG_KEY_OVERLAY = 0x5A584A44
        private const val TAG_KEY_ORIG_PAD_TOP = 0x5A584A50
        private const val TAG_KEY_LAST_BIND_SIG = 0x5A584A53

        @Volatile private var cachedSizeTenthsDp: Int = 85
        @Volatile private var cachedShowSeconds: Boolean = true
        @Volatile private var cachedExtraTopDp: Int = -1
        @Volatile private var lastConfigReadMs: Long = 0L

        private val timeFormatWithSeconds = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat("HH:mm:ss", Locale.ROOT)
        }

        private val timeFormatShort = object : ThreadLocal<SimpleDateFormat>() {
            override fun initialValue(): SimpleDateFormat =
                SimpleDateFormat("HH:mm", Locale.ROOT)
        }

        private val activeOverlays: MutableSet<AvatarTimeOverlayDrawable> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private val paddedRoots: MutableSet<ViewGroup> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private val geometryLogCounter = AtomicInteger(0)

        @Volatile private var avatarMaskField: Field? = null
        @Volatile private var avatarIvField: Field? = null
        @Volatile private var convertViewField: Field? = null
        @Volatile private var timeTvField: Field? = null
        @Volatile private var getCreateTimeMethod: Method? = null
        @Volatile private var getTypeMethod: Method? = null

        internal fun formatTime(createTimeMs: Long, showSeconds: Boolean = true): String {
            if (createTimeMs <= 0L) return ""
            val fmt = if (showSeconds) timeFormatWithSeconds.get() else timeFormatShort.get()
            return fmt?.format(Date(createTimeMs)) ?: ""
        }

        internal fun computeExtraTopPaddingPx(
            hasTimeHeader: Boolean,
            sizeDp: Float,
            extraTopDpMode: Int,
            visibleInsetTopPx: Float,
            density: Float
        ): Int {
            if (hasTimeHeader) return 0
            if (extraTopDpMode >= 0) {
                return ceil(extraTopDpMode * density).toInt()
            }

            val estGlyphPx = sizeDp * density * 0.76f
            val neededAboveVisibleAvatarPx = estGlyphPx + (2.5f + 2.5f) * density
            val deficit = neededAboveVisibleAvatarPx - visibleInsetTopPx
            return ceil(deficit.coerceAtLeast(3.5f * density)).toInt()
        }
    }

    override fun installHooks(ctx: FeatureContext): Int {
        var hooks = 0

        ctx.anchor("avatar-time.bind-avatar")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.avatar-time.bind-avatar", exec) { chain ->
                val result = chain.proceed()
                val holder = chain.args.getOrNull(0)
                val msg = chain.args.getOrNull(3)
                bindTimeOverlay(ctx, holder, msg)
                result
            }
            hooks++
        }

        ctx.anchor("avatar-time.bind-time")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.avatar-time.bind-time", exec) { chain ->
                val result = chain.proceed()
                val holder = chain.args.getOrNull(0)
                val msg = chain.args.getOrNull(1)
                bindTimeOverlay(ctx, holder, msg)
                result
            }
            hooks++
        }

        ctx.anchor("avatar-time.bind-post")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.avatar-time.bind-post", exec) { chain ->
                val result = chain.proceed()
                val holder = chain.args.getOrNull(0)
                val msg = chain.args.getOrNull(3)
                bindTimeOverlay(ctx, holder, msg)
                result
            }
            hooks++
        }

        return hooks
    }

    override fun revert(ctx: FeatureContext) {
        super.revert(ctx)
        val overlaySnapshot = synchronized(activeOverlays) { activeOverlays.toList() }
        for (d in overlaySnapshot) {
            d.detach()
        }
        activeOverlays.clear()

        val rootSnapshot = synchronized(paddedRoots) { paddedRoots.toList() }
        for (root in rootSnapshot) {
            restoreTopPadding(root)
        }
        paddedRoots.clear()
    }

    private fun bindTimeOverlay(ctx: FeatureContext, holder: Any?, msg: Any?) {
        if (holder == null || msg == null) return
        val convertView = readField(holder, "convertView") { convertViewField = it } as? ViewGroup ?: return
        val avatarMask = readField(holder, "avatarMask") { avatarMaskField = it } as? View
        val avatarIv = readField(holder, "avatarIV") { avatarIvField = it } as? View
        val timeTv = readField(holder, "timeTV") { timeTvField = it } as? View

        val avatarView = when {
            avatarIv != null && avatarIv.visibility == View.VISIBLE -> avatarIv
            avatarMask != null && avatarMask.visibility == View.VISIBLE -> avatarMask
            else -> null
        }

        val nowMs = SystemClock.uptimeMillis()
        if (nowMs - lastConfigReadMs >= 250L) {
            lastConfigReadMs = nowMs
            cachedSizeTenthsDp = ctx.config.getAvatarTimeSizeTenthsDp()
            cachedShowSeconds = ctx.config.isAvatarTimeShowSeconds()
            cachedExtraTopDp = ctx.config.getAvatarTimeExtraTopDp()
        }
        val sizeTenths = cachedSizeTenthsDp
        val showSeconds = cachedShowSeconds
        val extraTopDpMode = cachedExtraTopDp
        val sizeDp = sizeTenths / 10f
        val existing = convertView.getTag(TAG_KEY_OVERLAY) as? AvatarTimeOverlayDrawable

        if (avatarView == null) {
            convertView.setTag(TAG_KEY_LAST_BIND_SIG, null)
            restoreTopPadding(convertView)
            existing?.update("", null, sizeDp)
            return
        }

        val msgType = invokeInt(msg, "getType") { getTypeMethod = it } ?: -1

        if (msgType == 10000 || msgType == 268445456 || msgType == 285222674) {
            convertView.setTag(TAG_KEY_LAST_BIND_SIG, null)
            restoreTopPadding(convertView)
            existing?.update("", null, sizeDp)
            return
        }

        val createTime = invokeLong(msg, "getCreateTime") { getCreateTimeMethod = it } ?: 0L
        val hasTimeHeader = timeTv != null && timeTv.visibility == View.VISIBLE

        val bindSig = createTime xor
            (System.identityHashCode(avatarView).toLong() shl 20) xor
            ((if (hasTimeHeader) 1L else 0L) shl 16) xor
            (sizeTenths.toLong() shl 8) xor
            ((if (showSeconds) 1L else 0L) shl 6) xor
            (extraTopDpMode.toLong() and 0x3FL)
        if (existing != null && convertView.getTag(TAG_KEY_LAST_BIND_SIG) == bindSig) {
            return
        }

        val formatted = formatTime(createTime, showSeconds)
        if (formatted.isEmpty()) {
            convertView.setTag(TAG_KEY_LAST_BIND_SIG, null)
            restoreTopPadding(convertView)
            existing?.update("", null, sizeDp)
            return
        }

        val dp = convertView.resources.displayMetrics.density
        val estInsetPx = estimateVisibleAvatarInsetTop(avatarView, dp)
        val extraPadPx = computeExtraTopPaddingPx(
            hasTimeHeader = hasTimeHeader,
            sizeDp = sizeDp,
            extraTopDpMode = extraTopDpMode,
            visibleInsetTopPx = estInsetPx,
            density = dp
        )
        applyTopPadding(convertView, extraPadPx)

        val drawable = existing ?: AvatarTimeOverlayDrawable(convertView).also { d ->
            convertView.setTag(TAG_KEY_OVERLAY, d)
            convertView.overlay.add(d)
            activeOverlays.add(d)
        }
        drawable.update(formatted, avatarView, sizeDp)
        convertView.setTag(TAG_KEY_LAST_BIND_SIG, bindSig)

        if (convertView.width > 0 && convertView.height > 0) {
            drawable.setBounds(0, 0, convertView.width, convertView.height)
            convertView.invalidate()
        } else {
            convertView.post {
                drawable.setBounds(0, 0, convertView.width, convertView.height)
                convertView.invalidate()
            }
        }
    }

    private fun estimateVisibleAvatarInsetTop(avatar: View, dp: Float): Float {
        if (avatar.paddingTop > 0) return avatar.paddingTop.toFloat()

        if (avatar.height > (45f * dp)) {
            return ((avatar.height - 40f * dp) / 2f).coerceAtLeast(0f)
        }
        return 5.5f * dp
    }

    private fun applyTopPadding(root: ViewGroup, extraPx: Int) {
        val origObj = root.getTag(TAG_KEY_ORIG_PAD_TOP)
        val origPadTop = if (origObj is Int) {
            origObj
        } else {
            val current = root.paddingTop
            root.setTag(TAG_KEY_ORIG_PAD_TOP, current)
            paddedRoots.add(root)
            current
        }
        val targetPadTop = origPadTop + extraPx
        if (root.paddingTop != targetPadTop) {
            root.setPadding(root.paddingLeft, targetPadTop, root.paddingRight, root.paddingBottom)
        }
    }

    private fun restoreTopPadding(root: ViewGroup) {
        val origObj = root.getTag(TAG_KEY_ORIG_PAD_TOP) as? Int ?: return
        if (root.paddingTop != origObj) {
            root.setPadding(root.paddingLeft, origObj, root.paddingRight, root.paddingBottom)
        }
    }

    private fun readField(target: Any, name: String, cacheSetter: (Field) -> Unit): Any? {
        val cached = when (name) {
            "avatarMask" -> avatarMaskField
            "avatarIV" -> avatarIvField
            "convertView" -> convertViewField
            "timeTV" -> timeTvField
            else -> null
        }
        if (cached != null) {
            return try {
                cached.get(target)
            } catch (_: Throwable) {
                null
            }
        }
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val f = cls.getDeclaredField(name)
                f.isAccessible = true
                cacheSetter(f)
                return f.get(target)
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun invokeLong(target: Any, name: String, cacheSetter: (Method) -> Unit): Long? {
        val cached = if (name == "getCreateTime") getCreateTimeMethod else null
        if (cached != null) {
            return try {
                (cached.invoke(target) as? Number)?.toLong()
            } catch (_: Throwable) {
                null
            }
        }
        return (findAndInvokeNoArg(target, name, cacheSetter) as? Number)?.toLong()
    }

    private fun invokeInt(target: Any, name: String, cacheSetter: (Method) -> Unit): Int? {
        val cached = if (name == "getType") getTypeMethod else null
        if (cached != null) {
            return try {
                (cached.invoke(target) as? Number)?.toInt()
            } catch (_: Throwable) {
                null
            }
        }
        return (findAndInvokeNoArg(target, name, cacheSetter) as? Number)?.toInt()
    }

    private fun findAndInvokeNoArg(target: Any, name: String, cacheSetter: (Method) -> Unit): Any? {
        var cls: Class<*>? = target.javaClass
        while (cls != null && cls != Any::class.java) {
            try {
                val m = cls.getDeclaredMethod(name)
                m.isAccessible = true
                cacheSetter(m)
                return m.invoke(target)
            } catch (_: NoSuchMethodException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private class AvatarTimeOverlayDrawable(rowRoot: ViewGroup) : Drawable() {
        private val rootRef = WeakReference(rowRoot)
        private var avatarRef: WeakReference<View>? = null
        private var timeText: String = ""
        private var sizeDp: Float = 8.5f
        private val textBounds = Rect()

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            try {
                fontFeatureSettings = "tnum"
            } catch (_: Throwable) {
            }
        }

        private val layoutListener = View.OnLayoutChangeListener { v, left, top, right, bottom, oldL, oldT, oldR, oldB ->
            val w = right - left
            val h = bottom - top
            if (w != (oldR - oldL) || h != (oldB - oldT) || bounds.width() != w || bounds.height() != h) {
                setBounds(0, 0, w, h)
                v.invalidate()
            }
        }

        init {
            rowRoot.addOnLayoutChangeListener(layoutListener)
            setBounds(0, 0, rowRoot.width, rowRoot.height)
        }

        fun update(text: String, avatar: View?, fontSizeDp: Float) {
            timeText = text
            avatarRef = avatar?.let { WeakReference(it) }
            sizeDp = fontSizeDp
            val root = rootRef.get() ?: return
            if (root.width > 0 && root.height > 0 && (bounds.width() != root.width || bounds.height() != root.height)) {
                setBounds(0, 0, root.width, root.height)
            }
            root.invalidate()
        }

        fun detach() {
            timeText = ""
            avatarRef = null
            val root = rootRef.get() ?: return
            try {
                root.removeOnLayoutChangeListener(layoutListener)
                root.overlay.remove(this)
                root.setTag(TAG_KEY_OVERLAY, null)
                root.invalidate()
            } catch (_: Throwable) {
            }
        }

        override fun draw(canvas: Canvas) {
            val text = timeText
            if (text.isEmpty()) return
            val root = rootRef.get() ?: return
            val avatar = avatarRef?.get() ?: return
            if (avatar.visibility != View.VISIBLE || avatar.width <= 0 || avatar.height <= 0) return

            var offsetX = 0f
            var offsetY = 0f
            var curr: View? = avatar
            var reachedRoot = false
            var depth = 0
            while (curr != null && depth < 12) {
                if (curr === root) {
                    reachedRoot = true
                    break
                }
                offsetX += curr.left + curr.translationX
                offsetY += curr.top + curr.translationY
                curr = curr.parent as? View
                depth++
            }
            if (!reachedRoot) return

            val dm = root.resources.displayMetrics
            val dp = dm.density
            val isNight = try {
                GlobalBgFeature.isEffectiveDarkMode(root.context)
            } catch (_: Throwable) {
                DxHostBaseSdk.isEffectiveDarkMode(root.context)
            }

            paint.color = if (isNight) 0xFFF3F4F6.toInt() else 0xFF111827.toInt()
            var textPx = sizeDp * dp
            paint.textSize = textPx
            val maxAllowedWidth = (avatar.width * 1.15f).coerceAtLeast(36f * dp)
            val measuredW = paint.measureText(text)
            if (measuredW > maxAllowedWidth && measuredW > 0f) {
                textPx *= (maxAllowedWidth / measuredW)
                paint.textSize = textPx
            }

            paint.getTextBounds(text, 0, text.length, textBounds)
            val glyphHeight = textBounds.height().toFloat().coerceAtLeast(textPx * 0.72f)

            val visibleInsetTop = when {
                avatar.paddingTop > 0 -> avatar.paddingTop.toFloat()
                avatar.height > (45f * dp) -> ((avatar.height - 40f * dp) / 2f).coerceAtLeast(0f)
                else -> 0f
            }
            val visibleAvatarTop = offsetY + visibleInsetTop
            val gapPx = 2.5f * dp

            var baselineY = visibleAvatarTop - gapPx
            val minSafeBaseline = glyphHeight + 1.5f * dp
            if (baselineY < minSafeBaseline) {
                baselineY = minSafeBaseline
            }

            val halfW = paint.measureText(text) / 2f
            val marginX = 2f * dp
            val centerX = (offsetX + avatar.width / 2f)
                .coerceIn(halfW + marginX, (root.width - halfW - marginX).coerceAtLeast(halfW + marginX))

            if (geometryLogCounter.getAndIncrement() < 6) {
                DxLog.i(
                    TAG,
                    "Draw [$text] root=${root.width}x${root.height} padTop=${root.paddingTop} " +
                        "avatar=(${offsetX.toInt()},${offsetY.toInt()},${avatar.width}x${avatar.height}) " +
                        "avPad=(${avatar.paddingLeft},${avatar.paddingTop},${avatar.paddingRight},${avatar.paddingBottom}) " +
                        "visTop=${visibleAvatarTop.toInt()} draw=(x=${centerX.toInt()},baseY=${baselineY.toInt()},glyphH=${glyphHeight.toInt()},textPx=${textPx.toInt()})"
                )
            }

            canvas.drawText(text, centerX, baselineY, paint)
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
}
