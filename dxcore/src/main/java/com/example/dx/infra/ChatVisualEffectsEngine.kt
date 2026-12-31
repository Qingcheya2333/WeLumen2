package com.example.dx.infra

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextPaint
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.example.dx.DxRuntimeBootstrap
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import com.example.dx.feature.globalBg.GlobalBgFeature
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.Optional
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.sin

object ChatVisualEffectsEngine {
    private const val TAG = "DxChatVisualFx"
    private const val OWNER_KEY = "infra_chat_visual_fx"
    private const val TAG_KEY_TYPING_WAVE = 0x5A585457
    private const val TAG_KEY_VOICE_WAVE = 0x5A585657
    private const val TAG_KEY_ORIG_CHAT_TEXT_COLOR = 0x5A584354
    private const val TAG_KEY_CHAT_TEXT_SIDE = 0x5A584353
    private const val TAG_KEY_CHAT_TEXT_GUARD_GEN = 0x5A584347
    private const val TAG_KEY_GLOBAL_BG_ORIG_TEXT = 0x5A584254

    private val SKIPPED_TEXT_COLOR_MSG_TYPES = setOf(
        3,
        37,
        40,
        42,
        43,
        47,
        48,
        62,
        66,
        10000,
        10002,
        268445456,
        285222674,
        570425393,
        -1879048185
    )

    private val TIMESTAMP_REGEX = Regex(
        "^(\\d{1,2}:\\d{2}(:\\d{2})?|(昨天|前天|星期[一二三四五六日天]|周[一二三四五六日天]|\\d{1,2}月\\d{1,2}日|\\d{4}年\\d{1,2}月\\d{1,2}日).*)$"
    )

    private data class OrigChatTextColor(
        val colorStateList: ColorStateList?,
        val colorInt: Int
    )

    @Volatile private var configRef: DxConfig? = null
    @Volatile private var hookerRef: DxHooker? = null
    @Volatile private var hooksInstalled: Boolean = false
    @Volatile private var animPlayingField: Field? = null
    @Volatile private var hookedBindPostExec: Executable? = null
    @Volatile private var hookedBindAvatarExec: Executable? = null

    private val trackedChatTextViews: MutableMap<View, Int> =
        Collections.synchronizedMap(WeakHashMap())

    private val neatGetColorCache = ConcurrentHashMap<Class<*>, Optional<Method>>()
    private val neatSetColorIntCache = ConcurrentHashMap<Class<*>, Optional<Method>>()
    private val neatSetColorCslCache = ConcurrentHashMap<Class<*>, Optional<Method>>()
    private val neatGetColorsCache = ConcurrentHashMap<Class<*>, Optional<Method>>()
    private val neatGetPaintCache = ConcurrentHashMap<Class<*>, Optional<Method>>()
    private val neatTextPaintFieldCache = ConcurrentHashMap<Class<*>, Optional<Field>>()
    private val neatCslFieldCache = ConcurrentHashMap<Class<*>, Optional<Field>>()

    private fun currentBubbleSpeedScale(): Float =
        ((configRef?.getBubbleAnimSpeedPct() ?: 100) / 100f).coerceIn(0.4f, 2.5f)

    internal fun resolveChatTextColor(config: DxConfig, isSend: Boolean): Int? =
        if (isSend) {
            if (config.isChatTextColorSelfEnabled()) config.getChatTextColorSelf() else null
        } else {
            if (config.isChatTextColorOtherEnabled()) config.getChatTextColorOther() else null
        }

    internal fun shouldSkipChatTextColorMsgType(msgType: Int): Boolean =
        msgType in SKIPPED_TEXT_COLOR_MSG_TYPES ||
            BubbleThemeFeature.isRedPacketOrTransferMsgType(msgType)

    internal fun isTimestampOrSystemTipText(raw: String?): Boolean {
        val s = raw?.trim() ?: return false
        if (s.isEmpty()) return false
        if (s.length <= 36 && TIMESTAMP_REGEX.matches(s)) return true
        if (s.contains("撤回了一条消息") || s.contains("已拦截") || s.contains("以上是打招呼的内容")) {
            return true
        }
        return false
    }

    internal fun isTypingIndicatorText(text: CharSequence?): Boolean {
        if (text == null) return false
        val len = text.length
        if (len !in 3..22) return false
        val s = text.toString()
        return s.contains("正在输入") ||
            s.contains("正在讲话") ||
            s.contains("正在说话") ||
            s.contains("Typing", ignoreCase = true)
    }

    internal fun evalVoiceEqualizerBars(
        timeMs: Long,
        barCount: Int = 7,
        speedScale: Float = 1f
    ): FloatArray {
        val out = FloatArray(barCount)
        val t = (timeMs / 1000.0) * speedScale.coerceIn(0.4f, 2.5f).toDouble()
        for (i in 0 until barCount) {
            val phase = i * 0.85
            val wave1 = 0.5 + 0.5 * sin(t * 7.2 + phase)
            val wave2 = 0.5 + 0.5 * sin(t * 11.4 - phase * 1.3)

            val centerBoost = 1.0 - kotlin.math.abs(i - (barCount - 1) * 0.5) / (barCount * 0.72)
            val h = (0.20 + 0.80 * (0.62 * wave1 + 0.38 * wave2) * centerBoost).toFloat()
            out[i] = h.coerceIn(0.16f, 1.0f)
        }
        return out
    }

    internal fun evalTypingDotWave(
        timeMs: Long,
        dotIndex: Int,
        speedScale: Float = 1f
    ): Pair<Float, Float> {
        val scaledTime = timeMs * speedScale.coerceIn(0.4f, 2.5f).toDouble()
        val phase = (scaledTime / 160.0) - dotIndex * (2.0 * PI / 3.0)
        val s = sin(phase).toFloat()
        val offset = -s
        val alpha = 0.40f + 0.60f * ((s + 1f) * 0.5f)
        return offset to alpha.coerceIn(0.38f, 1.0f)
    }

    fun install(
        appContext: Context,
        classLoader: ClassLoader,
        config: DxConfig,
        hooker: DxHooker
    ) {
        configRef = config
        hookerRef = hooker
        if (hooksInstalled) {
            tryInstallChatRowBindHooks(hooker)
            return
        }
        hooksInstalled = true
        hooker.registerOwnerResetCallback(OWNER_KEY) {
            hooksInstalled = false
            hookedBindPostExec = null
            hookedBindAvatarExec = null
        }

        try {
            val setText = TextView::class.java.getDeclaredMethod(
                "setText",
                CharSequence::class.java,
                TextView.BufferType::class.java
            )
            setText.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.chat-fx.typing-wave", setText) { chain ->
                val result = chain.proceed()
                try {
                    val cfg = configRef
                    if (cfg != null && cfg.isTypingWaveEnabled() && Looper.myLooper() === Looper.getMainLooper()) {
                        val tv = chain.thisObject as? TextView
                        val text = chain.args.getOrNull(0) as? CharSequence
                        if (tv != null) {
                            val isTyping = isTypingIndicatorText(text)
                            val existing = tv.getTag(TAG_KEY_TYPING_WAVE) as? TypingWaveOverlayDrawable
                            if (isTyping) {
                                if (existing == null) {
                                    val scheme = GlobalBgFeature.resolveMonetScheme(tv.context, cfg)
                                    val wave = TypingWaveOverlayDrawable(tv, scheme.primary)
                                    tv.setTag(TAG_KEY_TYPING_WAVE, wave)
                                    wave.start()
                                } else {
                                    existing.start()
                                }
                            } else if (existing != null) {
                                existing.stopAndDetach()
                                tv.setTag(TAG_KEY_TYPING_WAVE, null)
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                result
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "TextView.setText typing wave hook skipped: ${t.message}")
        }

        try {
            val animCls = Class.forName("com.tencent.mm.ui.base.AnimImageView", false, classLoader)
            val onDraw = animCls.getDeclaredMethod("onDraw", Canvas::class.java)
            onDraw.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.chat-fx.voice-wave", onDraw) { chain ->
                val result = chain.proceed()
                try {
                    val v = chain.thisObject as? View
                    if (v != null) {

                        BubbleThemeFeature.ensureVoiceBubbleDrawableIntact(v)

                        val cfg = configRef
                        if (cfg != null && cfg.isVoiceWaveEnabled() && v.isShown && v.width > 0 && v.height > 0) {
                            val playing = isAnimImageViewPlaying(v)
                            val existing = v.getTag(TAG_KEY_VOICE_WAVE) as? VoiceEqualizerOverlayDrawable
                            if (playing) {
                                if (existing == null) {
                                    val host = (v.parent as? ViewGroup) ?: v
                                    val scheme = GlobalBgFeature.resolveMonetScheme(v.context, cfg)
                                    val eq = VoiceEqualizerOverlayDrawable(host, v, scheme.primary)
                                    v.setTag(TAG_KEY_VOICE_WAVE, eq)
                                    eq.start()
                                } else {
                                    existing.keepAlive()
                                }
                            } else if (existing != null) {
                                existing.stopAndDetach()
                                v.setTag(TAG_KEY_VOICE_WAVE, null)

                                val vRef = WeakReference(v)
                                v.post {
                                    val view = vRef.get() ?: return@post
                                    if (view.isAttachedToWindow) {
                                        BubbleThemeFeature.ensureVoiceBubbleDrawableIntact(view)
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                result
            }
            DxLog.i(TAG, "Voice waveform + bubble persistence hook installed on AnimImageView#onDraw")
        } catch (t: Throwable) {
            DxLog.w(TAG, "AnimImageView voice waveform hook skipped: ${t.message}")
        }

        tryInstallChatRowBindHooks(hooker)
        try {
            DxActivityLifecycleHub.ensureInstalled(hooker)
            DxActivityLifecycleHub.registerOnResume(
                id = "infra.chat_visual_fx.bind_retry",
                priority = DxActivityLifecycleHub.PRIORITY_THEME
            ) { _ ->
                if (hookedBindPostExec == null || hookedBindAvatarExec == null) {
                    hookerRef?.let { tryInstallChatRowBindHooks(it) }
                }

                refreshChatTextColors()
                configRef?.let { cfg ->
                    BubbleThemeFeature.refreshRedPacketCardStyle(cfg.isRedPacketTransparentEnabled())
                }
            }
        } catch (_: Throwable) {
        }

        DxLog.i(TAG, "ChatVisualEffectsEngine installed")
    }

    private fun tryInstallChatRowBindHooks(hooker: DxHooker) {
        val anchors = try {
            DxRuntimeBootstrap.activeFeatureManager?.resolvedById
        } catch (_: Throwable) {
            null
        } ?: return

        val bindPostExec = anchors["bubble-theme.bind-post"]?.executable
            ?: anchors["avatar-time.bind-post"]?.executable
        if (bindPostExec != null && hookedBindPostExec !== bindPostExec) {
            try {
                hooker.hook(OWNER_KEY, "dx.chat-fx.row-bind-post", bindPostExec) { chain ->
                    val result = chain.proceed()
                    try {
                        val holder = chain.args.getOrNull(0)
                        val msg = chain.args.getOrNull(3)
                        onChatRowBound(holder, msg)
                    } catch (_: Throwable) {
                    }
                    result
                }
                hookedBindPostExec = bindPostExec
                DxLog.i(TAG, "Always-on chat row bind-post hook installed (RedPacket + CustomFontColor)")
            } catch (t: Throwable) {
                DxLog.w(TAG, "Always-on chat row bind-post hook skipped: ${t.message}")
            }
        }

        val bindAvatarExec = anchors["avatar-time.bind-avatar"]?.executable
        if (bindAvatarExec != null && bindAvatarExec !== bindPostExec && hookedBindAvatarExec !== bindAvatarExec) {
            try {
                hooker.hook(OWNER_KEY, "dx.chat-fx.row-bind-avatar", bindAvatarExec) { chain ->
                    val result = chain.proceed()
                    try {
                        val holder = chain.args.getOrNull(0)
                        val msg = chain.args.getOrNull(3)
                        onChatRowBound(holder, msg)
                    } catch (_: Throwable) {
                    }
                    result
                }
                hookedBindAvatarExec = bindAvatarExec
            } catch (t: Throwable) {
                DxLog.w(TAG, "Always-on chat row bind-avatar hook skipped: ${t.message}")
            }
        }
    }

    private fun onChatRowBound(holder: Any?, msg: Any?) {
        val cfg = configRef ?: return
        if (holder == null || msg == null) return

        if (BubbleThemeFeature.applyRedPacketStyleIfApplicable(cfg, holder, msg)) {
            restoreChatTextColorsInSubtree(BubbleThemeFeature.readConvertView(holder), emptySet())
            return
        }

        applyChatTextColorsToHolder(cfg, holder, msg)
    }

    fun refreshChatTextColors() {
        val cfg = configRef ?: return
        val snapshot = synchronized(trackedChatTextViews) { trackedChatTextViews.entries.map { it.key to it.value } }
        if (snapshot.isEmpty()) return
        Handler(Looper.getMainLooper()).post {
            for ((v, sideTag) in snapshot) {
                try {
                    if (!v.isAttachedToWindow) continue
                    val isSend = sideTag == 2
                    val targetColor = resolveChatTextColor(cfg, isSend)
                    if (targetColor != null) {
                        applyChatTextColorToView(v, targetColor, sideTag, cfg)
                    } else {
                        restoreChatTextColor(v)
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    internal fun applyChatTextColorsToHolder(config: DxConfig, holder: Any?, msg: Any?) {
        if (holder == null || msg == null) return
        val msgType = BubbleThemeFeature.readMsgType(msg)
        if (msgType < 0) return
        val convertView = BubbleThemeFeature.readConvertView(holder)

        if (shouldSkipChatTextColorMsgType(msgType) ||
            BubbleThemeFeature.isRedPacketOrTransferMsg(msg, msgType, holder, convertView)
        ) {
            restoreChatTextColorsInSubtree(convertView, emptySet())
            return
        }

        val isSend = BubbleThemeFeature.readIsSend(msg) == 1
        val sideTag = if (isSend) 2 else 1
        val targetColor = resolveChatTextColor(config, isSend)

        val targets = collectChatTextViews(holder, msgType, convertView)

        val keepSet = if (targetColor != null) targets.toSet() else emptySet()
        restoreChatTextColorsInSubtree(convertView, keepSet)

        for (v in targets) {
            trackedChatTextViews[v] = sideTag
            if (targetColor != null) {
                applyChatTextColorToView(v, targetColor, sideTag, config)
            }
        }
    }

    private fun collectChatTextViews(holder: Any, msgType: Int, convertView: View?): List<View> {
        val excludedChrome = BubbleThemeFeature.collectBaseHolderChromeViews(holder, convertView)
        val out = ArrayList<View>(3)
        val isGenericAppMsg = (msgType and 0xFF) == 49 && msgType !in BubbleThemeFeature.PURE_TEXT_APPMSG_TYPES

        val mainView = BubbleThemeFeature.invokeMainContainer(holder)
        if (mainView != null && mainView !== convertView && mainView !in excludedChrome &&
            mainView.visibility == View.VISIBLE
        ) {
            if (!(isGenericAppMsg && mainView is ViewGroup && BubbleThemeFeature.looksLikeRichCardContainer(mainView))) {
                collectEligibleTextViewsInSubtree(
                    node = mainView,
                    depth = 0,
                    msgType = msgType,
                    isGenericAppMsg = isGenericAppMsg,
                    excluded = excludedChrome,
                    out = out
                )
            }
        }

        val clickArea = BubbleThemeFeature.readClickArea(holder)
        if (clickArea != null && clickArea !== convertView && clickArea !== mainView &&
            clickArea !in excludedChrome && clickArea.visibility == View.VISIBLE
        ) {
            if (!(isGenericAppMsg && clickArea is ViewGroup && BubbleThemeFeature.looksLikeRichCardContainer(clickArea))) {
                collectEligibleTextViewsInSubtree(
                    node = clickArea,
                    depth = 0,
                    msgType = msgType,
                    isGenericAppMsg = isGenericAppMsg,
                    excluded = excludedChrome,
                    out = out
                )
            }
        }

        if (out.isEmpty() && msgType == 1 && convertView is ViewGroup) {
            collectEligibleNeatViewsOnly(convertView, 0, excludedChrome, out)
        }

        return out
    }

    private fun collectEligibleNeatViewsOnly(
        root: ViewGroup,
        depth: Int,
        excluded: Set<View>,
        out: MutableList<View>
    ) {
        if (depth > 5) return
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE || c in excluded) continue
            if (isDisallowedChromeTextView(c)) continue
            if (BubbleThemeFeature.isNeatTextViewName(c.javaClass.name)) {
                val txt = BubbleThemeFeature.readNeatOrTextViewText(c)
                if (!txt.isNullOrBlank() && !isTimestampOrSystemTipText(txt) && !out.contains(c)) {
                    out.add(c)
                }
                continue
            }
            if (c is ViewGroup) {
                collectEligibleNeatViewsOnly(c, depth + 1, excluded, out)
            }
        }
    }

    private fun collectEligibleTextViewsInSubtree(
        node: View,
        depth: Int,
        msgType: Int,
        isGenericAppMsg: Boolean,
        excluded: Set<View>,
        out: MutableList<View>
    ) {
        if (depth > 5 || node.visibility != View.VISIBLE || node in excluded) return
        if (isDisallowedChromeTextView(node)) return

        val cn = node.javaClass.name
        if (BubbleThemeFeature.isNeatTextViewName(cn)) {
            val txt = BubbleThemeFeature.readNeatOrTextViewText(node)
            if (msgType == 34 && BubbleThemeFeature.isVoiceActionLabel(txt)) return
            if (BubbleThemeFeature.isRedPacketCardLabelText(txt)) return
            if (isTimestampOrSystemTipText(txt)) return
            if (!out.contains(node)) {
                out.add(node)
            }
            return
        }

        if (node is TextView) {

            if (isGenericAppMsg) return
            val txt = node.text?.toString()?.trim().orEmpty()
            if (txt.isEmpty()) return
            if (BubbleThemeFeature.isVoiceActionLabel(txt)) return
            if (BubbleThemeFeature.isRedPacketCardLabelText(txt)) return
            if (isTimestampOrSystemTipText(txt)) return

            val sp = node.resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
            if (node.textSize > 0f && node.textSize < 12.0f * sp) return

            val hGrav = node.gravity and Gravity.HORIZONTAL_GRAVITY_MASK
            if (hGrav == Gravity.CENTER_HORIZONTAL && msgType != 1 && msgType != 50 && msgType != 34) return
            if (!out.contains(node)) {
                out.add(node)
            }
            return
        }

        if (node is ViewGroup) {
            if (isGenericAppMsg && BubbleThemeFeature.looksLikeRichCardContainer(node)) return
            for (i in 0 until node.childCount) {
                val c = node.getChildAt(i) ?: continue
                collectEligibleTextViewsInSubtree(c, depth + 1, msgType, isGenericAppMsg, excluded, out)
            }
        }
    }

    private fun isDisallowedChromeTextView(v: View): Boolean {
        if (v is CompoundButton || v is Button || v is EditText || v is ProgressBar || v is ImageView) {
            return true
        }
        val cn = v.javaClass.name
        if (cn.contains("ChattingTime") ||
            cn.contains("Avatar") ||
            cn.contains("CheckBox") ||
            cn.contains("RedDot") ||
            cn.contains("DotView")
        ) {
            return true
        }
        val id = v.id
        if (id != View.NO_ID) {
            try {
                val entry = v.resources.getResourceEntryName(id).lowercase()
                if (entry.contains("chatting_time") ||
                    entry.contains("chatting_user") ||
                    entry.contains("chatting_avatar") ||
                    entry.contains("chatting_state") ||
                    entry.contains("time_tv") ||
                    entry.contains("nick")
                ) {
                    return true
                }
            } catch (_: Throwable) {
            }
        }
        return false
    }

    private fun applyChatTextColorToView(v: View, targetColor: Int, sideTag: Int, config: DxConfig) {

        if (v.getTag(TAG_KEY_ORIG_CHAT_TEXT_COLOR) == null) {
            val gbOrig = v.getTag(TAG_KEY_GLOBAL_BG_ORIG_TEXT) as? Int
            val origCsl = readViewColorStateList(v)
            val origColor = gbOrig ?: readViewTextColor(v) ?: 0xFF14161B.toInt()
            v.setTag(TAG_KEY_ORIG_CHAT_TEXT_COLOR, OrigChatTextColor(origCsl, origColor))
        }
        v.setTag(TAG_KEY_CHAT_TEXT_SIDE, sideTag)
        writeViewTextColor(v, targetColor)

        val nextGen = ((v.getTag(TAG_KEY_CHAT_TEXT_GUARD_GEN) as? Int) ?: 0) + 1
        v.setTag(TAG_KEY_CHAT_TEXT_GUARD_GEN, nextGen)
        val viewRef = WeakReference(v)
        val guard = Runnable {
            val view = viewRef.get() ?: return@Runnable
            if (!view.isAttachedToWindow) return@Runnable
            if (view.getTag(TAG_KEY_CHAT_TEXT_GUARD_GEN) != nextGen) return@Runnable
            val curSide = (view.getTag(TAG_KEY_CHAT_TEXT_SIDE) as? Int) ?: return@Runnable
            val wantColor = resolveChatTextColor(config, isSend = (curSide == 2))
            if (wantColor == null) {
                restoreChatTextColor(view)
            } else if (readViewTextColor(view) != wantColor) {
                writeViewTextColor(view, wantColor)
            }
        }
        v.post(guard)
        v.postDelayed(guard, 120L)
    }

    internal fun restoreChatTextColorsInSubtree(root: View?, keep: Set<View>, depth: Int = 0) {
        if (root == null || depth > 6) return
        if (root.getTag(TAG_KEY_ORIG_CHAT_TEXT_COLOR) != null && root !in keep) {
            restoreChatTextColor(root)
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i) ?: continue
                restoreChatTextColorsInSubtree(c, keep, depth + 1)
            }
        }
    }

    private fun restoreChatTextColor(v: View) {
        val orig = v.getTag(TAG_KEY_ORIG_CHAT_TEXT_COLOR) as? OrigChatTextColor ?: return
        try {
            if (v is TextView) {
                if (orig.colorStateList != null) {
                    v.setTextColor(orig.colorStateList)
                } else {
                    v.setTextColor(orig.colorInt)
                }
            } else {
                writeViewColorStateListOrInt(v, orig.colorStateList, orig.colorInt)
            }
            v.setTag(TAG_KEY_ORIG_CHAT_TEXT_COLOR, null)
            v.setTag(TAG_KEY_CHAT_TEXT_SIDE, null)
            v.setTag(TAG_KEY_CHAT_TEXT_GUARD_GEN, null)
            v.invalidate()
        } catch (_: Throwable) {
        }
    }

    private fun readViewColorStateList(v: View): ColorStateList? {
        if (v is TextView) return v.textColors
        val cls = v.javaClass
        try {
            val m = neatGetColorsCache.computeIfAbsent(cls) { c ->
                Optional.ofNullable(findMethodInHierarchy(c, "getTextColors"))
            }.orElse(null)
            if (m != null) {
                return m.invoke(v) as? ColorStateList
            }
        } catch (_: Throwable) {
        }
        return null
    }

    private fun readViewTextColor(v: View): Int? {
        if (v is TextView) return v.currentTextColor
        val cls = v.javaClass

        try {
            val m = neatGetColorCache.computeIfAbsent(cls) { c ->
                Optional.ofNullable(findMethodInHierarchy(c, "getCurrentTextColor"))
            }.orElse(null)
            if (m != null) {
                return (m.invoke(v) as? Number)?.toInt()
            }
        } catch (_: Throwable) {
        }

        try {
            val gp = neatGetPaintCache.computeIfAbsent(cls) { c ->
                Optional.ofNullable(findMethodInHierarchy(c, "getPaint"))
            }.orElse(null)
            val paint = gp?.invoke(v) as? TextPaint
            if (paint != null) return paint.color
        } catch (_: Throwable) {
        }

        readViewColorStateList(v)?.let { return it.defaultColor }

        return try {
            val f = neatTextPaintFieldCache.computeIfAbsent(cls) { c ->
                Optional.ofNullable(findFieldByTypeInHierarchy(c, TextPaint::class.java))
            }.orElse(null)
            (f?.get(v) as? TextPaint)?.color
        } catch (_: Throwable) {
            null
        }
    }

    private fun writeViewTextColor(v: View, color: Int) {
        if (v is TextView) {
            if (v.currentTextColor != color) {
                v.setTextColor(color)
            }
            return
        }
        writeViewColorStateListOrInt(v, null, color)
    }

    private fun writeViewColorStateListOrInt(v: View, csl: ColorStateList?, color: Int) {
        val cls = v.javaClass
        var applied = false
        if (csl != null) {
            try {
                val mCsl = neatSetColorCslCache.computeIfAbsent(cls) { c ->
                    Optional.ofNullable(findMethodInHierarchy(c, "setTextColor", ColorStateList::class.java))
                }.orElse(null)
                if (mCsl != null) {
                    mCsl.invoke(v, csl)
                    applied = true
                }
            } catch (_: Throwable) {
            }
        }
        if (!applied) {
            try {
                val mInt = neatSetColorIntCache.computeIfAbsent(cls) { c ->
                    Optional.ofNullable(findMethodInHierarchy(c, "setTextColor", Int::class.javaPrimitiveType!!))
                }.orElse(null)
                if (mInt != null) {
                    mInt.invoke(v, color)
                    applied = true
                }
            } catch (_: Throwable) {
            }
        }
        if (!applied) {
            try {
                val mCsl = neatSetColorCslCache.computeIfAbsent(cls) { c ->
                    Optional.ofNullable(findMethodInHierarchy(c, "setTextColor", ColorStateList::class.java))
                }.orElse(null)
                if (mCsl != null) {
                    mCsl.invoke(v, csl ?: ColorStateList.valueOf(color))
                    applied = true
                }
            } catch (_: Throwable) {
            }
        }

        try {
            val gp = neatGetPaintCache.computeIfAbsent(cls) { c ->
                Optional.ofNullable(findMethodInHierarchy(c, "getPaint"))
            }.orElse(null)
            val paint = (gp?.invoke(v) as? TextPaint) ?: run {
                val f = neatTextPaintFieldCache.computeIfAbsent(cls) { c ->
                    Optional.ofNullable(findFieldByTypeInHierarchy(c, TextPaint::class.java))
                }.orElse(null)
                f?.get(v) as? TextPaint
            }
            if (paint != null && paint.color != color) {
                paint.color = color
                applied = true
            }
            if (!applied) {
                val fCsl = neatCslFieldCache.computeIfAbsent(cls) { c ->
                    Optional.ofNullable(findFieldByTypeInHierarchy(c, ColorStateList::class.java))
                }.orElse(null)
                if (fCsl != null) {
                    fCsl.set(v, csl ?: ColorStateList.valueOf(color))
                    applied = true
                }
            }
        } catch (_: Throwable) {
        }
        if (applied) {
            v.invalidate()
        }
    }

    private fun findMethodInHierarchy(startCls: Class<*>, name: String, vararg paramTypes: Class<*>): Method? {
        var cls: Class<*>? = startCls
        while (cls != null && cls != Any::class.java) {
            try {
                val m = cls.getDeclaredMethod(name, *paramTypes)
                m.isAccessible = true
                return m
            } catch (_: NoSuchMethodException) {
                cls = cls.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun findFieldByTypeInHierarchy(startCls: Class<*>, fieldType: Class<*>): Field? {
        var cls: Class<*>? = startCls
        while (cls != null && cls != Any::class.java) {
            for (f in cls.declaredFields) {
                if (fieldType.isAssignableFrom(f.type)) {
                    f.isAccessible = true
                    return f
                }
            }
            cls = cls.superclass
        }
        return null
    }

    private fun isAnimImageViewPlaying(view: View): Boolean {

        if (view is TextView) {
            for (d in view.compoundDrawables) {
                if (d is AnimationDrawable && d.isRunning) return true
            }
        }

        return try {
            var f = animPlayingField
            if (f == null || !f.declaringClass.isInstance(view)) {
                f = view.javaClass.declaredFields.firstOrNull {
                    it.type == Boolean::class.javaPrimitiveType
                }?.apply { isAccessible = true }
                animPlayingField = f
            }
            (f?.get(view) as? Boolean) == true
        } catch (_: Throwable) {
            false
        }
    }

    private class TypingWaveOverlayDrawable(
        tv: TextView,
        private val accentColor: Int
    ) : Drawable() {
        private val tvRef = WeakReference(tv)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = accentColor
        }
        private var attached = false
        private var running = false
        private var lastTickMs = 0L
        private var phaseMs = 0.0
        private val ticker = Runnable { tick() }

        fun start() {
            val tv = tvRef.get() ?: return
            if (!attached) {
                attached = true
                setBounds(0, 0, tv.width, tv.height)
                try {
                    tv.overlay.add(this)
                } catch (_: Throwable) {
                }
            }
            if (!running) {
                running = true
                lastTickMs = SystemClock.uptimeMillis()
                tv.postOnAnimation(ticker)
            }
        }

        fun stopAndDetach() {
            running = false
            val tv = tvRef.get()
            tv?.removeCallbacks(ticker)
            if (attached) {
                attached = false
                try {
                    tv?.overlay?.remove(this)
                } catch (_: Throwable) {
                }
            }
        }

        private fun tick() {
            val tv = tvRef.get()
            if (!running || tv == null || !tv.isAttachedToWindow || !isTypingIndicatorText(tv.text)) {
                stopAndDetach()
                return
            }
            val now = SystemClock.uptimeMillis()
            val dt = (now - lastTickMs).coerceIn(0L, 64L)
            lastTickMs = now
            phaseMs += dt * currentBubbleSpeedScale().toDouble()
            setBounds(0, 0, tv.width, tv.height)
            invalidateSelf()
            tv.postOnAnimation(ticker)
        }

        override fun draw(canvas: Canvas) {
            val tv = tvRef.get() ?: return
            if (tv.width <= 0 || tv.height <= 0) return
            val dp = tv.resources.displayMetrics.density
            val textW = try {
                tv.paint.measureText(tv.text?.toString().orEmpty())
            } catch (_: Throwable) {
                0f
            }
            val startX = (tv.paddingLeft + textW + 8f * dp).coerceAtMost(tv.width - 28f * dp)
            val centerY = tv.height * 0.54f
            val animMs = phaseMs.toLong()
            val dotR = 2.6f * dp
            val spacing = 7.5f * dp
            val amp = 2.6f * dp

            for (i in 0 until 3) {
                val (offsetNorm, alpha) = evalTypingDotWave(animMs, i)
                paint.color = accentColor
                paint.alpha = (255 * alpha).toInt().coerceIn(0, 255)
                canvas.drawCircle(startX + i * spacing, centerY + offsetNorm * amp, dotR, paint)
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class VoiceEqualizerOverlayDrawable(
        host: View,
        animView: View,
        private val accentColor: Int
    ) : Drawable() {
        private val hostRef = WeakReference(host)
        private val animRef = WeakReference(animView)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = accentColor
        }
        private val rect = RectF()
        private var attached = false
        private var running = false
        private var lastHeartbeatMs = SystemClock.uptimeMillis()
        private var lastTickMs = 0L
        private var phaseMs = 0.0
        private val ticker = Runnable { tick() }

        fun start() {
            val now = SystemClock.uptimeMillis()
            lastHeartbeatMs = now
            val host = hostRef.get() ?: return
            if (!attached) {
                attached = true
                setBounds(0, 0, host.width, host.height)
                try {
                    host.overlay.add(this)
                } catch (_: Throwable) {
                }
            }
            if (!running) {
                running = true
                lastTickMs = now
                host.postOnAnimation(ticker)
            }
        }

        fun keepAlive() {
            lastHeartbeatMs = SystemClock.uptimeMillis()
            if (!running) start()
        }

        fun stopAndDetach() {
            running = false
            val host = hostRef.get()
            host?.removeCallbacks(ticker)
            if (attached) {
                attached = false
                try {
                    host?.overlay?.remove(this)
                } catch (_: Throwable) {
                }
            }
            val av = animRef.get()
            if (av != null && av.isAttachedToWindow) {
                av.post {
                    val view = animRef.get() ?: return@post
                    if (view.isAttachedToWindow) {
                        BubbleThemeFeature.ensureVoiceBubbleDrawableIntact(view)
                    }
                }
            }
        }

        private fun tick() {
            val host = hostRef.get()
            val av = animRef.get()
            val now = SystemClock.uptimeMillis()
            val stale = (now - lastHeartbeatMs) > 900L
            if (!running || host == null || av == null || !host.isAttachedToWindow || !av.isShown || stale) {
                stopAndDetach()
                return
            }
            val dt = (now - lastTickMs).coerceIn(0L, 64L)
            lastTickMs = now
            phaseMs += dt * currentBubbleSpeedScale().toDouble()
            setBounds(0, 0, host.width, host.height)
            invalidateSelf()
            host.postOnAnimation(ticker)
        }

        override fun draw(canvas: Canvas) {
            val host = hostRef.get() ?: return
            if (host.width <= 0 || host.height <= 0) return
            val dp = host.resources.displayMetrics.density
            val barCount = 7
            val bars = evalVoiceEqualizerBars(phaseMs.toLong(), barCount)
            val barW = 2.4f * dp
            val gap = 3.2f * dp
            val totalW = barCount * barW + (barCount - 1) * gap
            val maxBarH = (host.height * 0.44f).coerceIn(10f * dp, 18f * dp)

            val startX = ((host.width - totalW) * 0.5f).coerceAtLeast(8f * dp)
            val cy = host.height * 0.5f
            paint.color = accentColor
            paint.alpha = 205

            for (i in 0 until barCount) {
                val bh = (maxBarH * bars[i]).coerceAtLeast(3f * dp)
                val x = startX + i * (barW + gap)
                rect.set(x, cy - bh * 0.5f, x + barW, cy + bh * 0.5f)
                canvas.drawRoundRect(rect, barW * 0.5f, barW * 0.5f, paint)
            }
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Android API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
