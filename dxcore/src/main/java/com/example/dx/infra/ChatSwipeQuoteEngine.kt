package com.example.dx.infra

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.view.ContextMenu
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MenuItem
import android.view.MotionEvent
import android.view.SubMenu
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import com.example.dx.anchor.AnchorResolutionResult
import com.example.dx.feature.globalBg.GlobalBgFeature
import java.util.Locale
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

object ChatSwipeQuoteEngine {
    private const val TAG = "DxSwipeQuote"
    private const val OWNER_KEY = "infra_swipe_quote"
    private const val TAG_KEY_BINDING = 0x5A585351
    private const val TAG_KEY_ATTACH_HOOK = 0x5A585341
    private const val TAG_KEY_ARRIVAL_ANIM = 0x5A584141

    internal const val DEFAULT_QUOTE_MENU_ID = 136

    private const val EDGE_EXCLUDE_DP = 28f
    private const val MAX_SHIFT_DP = 68f
    private const val TRIGGER_THRESHOLD_DP = 44f

    private val NON_QUOTABLE_MSG_TYPES = setOf(
        10000,
        10002,
        268445456,
        285222674,
        570425393,
        -1879048185
    )

    private data class RowBinding(
        val itemRef: WeakReference<Any>,
        val holderRef: WeakReference<Any>,
        val position: Int,
        val chatCtxRef: WeakReference<Any>,
        val msgRef: WeakReference<Any>,
        val msgType: Int
    )

    private class SwipeSession(
        val list: ViewGroup,
        val row: View,
        val binding: RowBinding,
        val downRawX: Float,
        val downRawY: Float,
        val touchSlop: Float,
        val maxShiftPx: Float,
        val triggerThresholdPx: Float,
        val dp: Float
    ) {
        var isSwiping: Boolean = false
        var rejected: Boolean = false
        var thresholdCrossed: Boolean = false
        var lastShiftPx: Float = 0f
        var overlay: SwipeReplyBadgeOverlay? = null
    }

    @Volatile private var configRef: DxConfig? = null
    @Volatile private var touchHookInstalled: Boolean = false
    @Volatile private var hookedBindExecutable: Executable? = null
    @Volatile private var learnedQuoteMenuId: Int = DEFAULT_QUOTE_MENU_ID

    private val trackedChatLists: MutableSet<ViewGroup> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val boundRows: MutableSet<View> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val activeSessions = WeakHashMap<Activity, SwipeSession>()

    private val animatedOutgoingMsgIds = Collections.synchronizedSet(LinkedHashSet<Long>())

    private class TapTracker {
        var downTimeMs: Long = 0L
        var lastTapUpTimeMs: Long = 0L
        var lastTapX: Float = 0f
        var lastTapY: Float = 0f
        var lastTapRow: WeakReference<View>? = null
        var activeDoubleTapIntercept: Boolean = false
        var doubleTapRow: WeakReference<View>? = null
        var doubleTapBinding: RowBinding? = null
        var doubleTapDownX: Float = 0f
        var doubleTapDownY: Float = 0f
    }
    private val tapTrackers = WeakHashMap<Activity, TapTracker>()
    @Volatile private var activeQuickPill: PopupWindow? = null
    @Volatile private var ttsEngine: TextToSpeech? = null
    @Volatile private var ttsReady: Boolean = false
    @Volatile private var pendingTtsText: String? = null

    @Volatile private var convertViewField: Field? = null
    @Volatile private var clickAreaField: Field? = null
    @Volatile private var getMainContainerMethod: Method? = null
    @Volatile private var msgGetTypeMethod: Method? = null
    @Volatile private var msgFieldIsSend: Field? = null
    @Volatile private var msgFieldCreateTime: Field? = null
    @Volatile private var msgFieldMsgId: Field? = null
    @Volatile private var msgGetMsgIdMethod: Method? = null
    @Volatile private var msgGetCreateTimeMethod: Method? = null
    @Volatile private var msgGetIsSendMethod: Method? = null
    @Volatile private var msgGetContentMethod: Method? = null
    @Volatile private var neatGetTextMethod: Method? = null

    private val longClickGetterCache = ConcurrentHashMap<Class<*>, Method?>()
    private val selectMethodCache = ConcurrentHashMap<Class<*>, Method?>()
    private val createMenuMethodCache = ConcurrentHashMap<Class<*>, Method?>()
    private val noMethodSentinel: Method = Any::class.java.getMethod("toString")

    internal fun computeRubberBandShiftPx(rawDragPx: Float, maxShiftPx: Float): Float {
        if (rawDragPx <= 0f || maxShiftPx <= 0f) return 0f
        val k = maxShiftPx * 1.15f
        return maxShiftPx * (1f - (k / (k + rawDragPx)))
    }

    internal fun isSwipeQuoteTriggerAngle(dx: Float, dy: Float, touchSlop: Float): Boolean {
        if (dx >= -touchSlop) return false
        return abs(dx) > abs(dy) * 1.35f
    }

    internal fun isInSystemEdgeZone(rawX: Float, screenWidthPx: Int, edgeExcludePx: Float): Boolean {
        if (screenWidthPx <= 0) return false
        return rawX < edgeExcludePx || rawX > (screenWidthPx - edgeExcludePx)
    }

    internal fun isDoubleTapCandidate(
        prevUpMs: Long,
        nowUpMs: Long,
        prevX: Float,
        prevY: Float,
        nowX: Float,
        nowY: Float,
        maxIntervalMs: Long = 290L,
        maxDistancePx: Float = 84f
    ): Boolean {
        if (prevUpMs <= 0L) return false
        val dt = nowUpMs - prevUpMs
        if (dt !in 35L..maxIntervalMs) return false
        val dist = kotlin.math.hypot((nowX - prevX).toDouble(), (nowY - prevY).toDouble()).toFloat()
        return dist <= maxDistancePx
    }

    internal data class BubbleBounceSample(val offsetYNorm: Float, val scale: Float, val alpha: Float)

    internal fun evalOutgoingBubbleBounce(rawT: Float): BubbleBounceSample {
        val t = rawT.coerceIn(0f, 1f)
        val tPeak = 0.48f
        val tDip = 0.76f
        val yNorm: Float
        val scale: Float
        when {
            t <= tPeak -> {
                val u = t / tPeak
                val inv = 1f - u
                val easeOut = 1f - inv * inv * inv
                yNorm = 1.0f - 1.22f * easeOut
                scale = 0.76f + 0.32f * easeOut
            }
            t <= tDip -> {
                val u = (t - tPeak) / (tDip - tPeak)
                val smooth = u * u * (3f - 2f * u)
                yNorm = -0.22f + 0.28f * smooth
                scale = 1.08f - 0.095f * smooth
            }
            else -> {
                val u = (t - tDip) / (1f - tDip)
                val smooth = u * u * (3f - 2f * u)
                yNorm = 0.06f * (1f - smooth)
                scale = 0.985f + 0.015f * smooth
            }
        }
        val aLin = (t / 0.34f).coerceIn(0f, 1f)
        val alpha = 1f - (1f - aLin) * (1f - aLin)
        return BubbleBounceSample(offsetYNorm = yNorm, scale = scale, alpha = alpha)
    }

    internal fun isQuotableMsgType(msgType: Int): Boolean {
        if (msgType <= 0) return false
        return msgType !in NON_QUOTABLE_MSG_TYPES
    }

    fun install(
        appContext: Context,
        config: DxConfig,
        hooker: DxHooker,
        resolvedAnchors: Map<String, AnchorResolutionResult>
    ) {
        configRef = config

        val bindExec = resolvedAnchors["avatar-time.bind-post"]?.executable
            ?: resolvedAnchors["bubble-theme.bind-post"]?.executable
        if (bindExec != null && bindExec != hookedBindExecutable) {
            try {
                hooker.hook(OWNER_KEY, "dx.swipe-quote.bind-row", bindExec) { chain ->
                    val result = chain.proceed()
                    try {
                        onRowBound(
                            item = chain.thisObject,
                            holder = chain.args.getOrNull(0),
                            position = (chain.args.getOrNull(1) as? Number)?.toInt() ?: -1,
                            chatCtx = chain.args.getOrNull(2),
                            msg = chain.args.getOrNull(3)
                        )
                    } catch (_: Throwable) {
                    }
                    result
                }
                hookedBindExecutable = bindExec
                DxLog.i(TAG, "ChatSwipeQuoteEngine row-bind hook installed on ${bindExec.declaringClass.name}")
            } catch (t: Throwable) {
                DxLog.w(TAG, "Failed hooking chat row bind for swipe-quote: ${t.message}")
            }
        }

        if (!touchHookInstalled) {
            touchHookInstalled = true
            try {
                val dispatchTouch = Activity::class.java.getDeclaredMethod(
                    "dispatchTouchEvent",
                    MotionEvent::class.java
                )
                dispatchTouch.isAccessible = true
                hooker.hook(OWNER_KEY, "dx.swipe-quote.dispatch-touch", dispatchTouch) { chain ->
                    val act = chain.thisObject as? Activity
                    val ev = chain.args.getOrNull(0) as? MotionEvent
                    if (act != null && ev != null && shouldInterceptTouch(act)) {
                        val handled = handleTouchEvent(act, ev) { cancelEvent ->
                            try {
                                chain.proceed(arrayOf<Any?>(cancelEvent))
                            } catch (_: Throwable) {
                                false
                            }
                        }
                        if (handled) return@hook true
                    }
                    chain.proceed()
                }
                DxLog.i(TAG, "ChatSwipeQuoteEngine touch hook installed")
            } catch (t: Throwable) {
                DxLog.w(TAG, "Activity.dispatchTouchEvent hook skipped: ${t.message}")
            }
        }
    }

    private fun shouldInterceptTouch(act: Activity): Boolean {
        val cfg = configRef ?: return false
        val anyEnabled = cfg.isSwipeQuoteEnabled() ||
            cfg.getDoubleTapBubbleMode() != DxConfig.DOUBLE_TAP_OFF ||
            cfg.getSendAnimStyle() != DxConfig.SEND_ANIM_OFF
        if (!anyEnabled) return false

        if (act.isFinishing || act.isDestroyed || !act.hasWindowFocus()) return false
        val name = act.javaClass.name
        if (name.contains("ImageGallery") || name.contains("SnsBrowse") ||
            name.contains("MediaPreview") || name.contains("ImagePreview") ||
            name.contains("PhotoView") || name.contains("GalleryUI")
        ) {
            return false
        }
        return name.contains("LauncherUI") || name.contains("ChattingUI")
    }

    private fun onRowBound(
        item: Any?,
        holder: Any?,
        position: Int,
        chatCtx: Any?,
        msg: Any?
    ) {
        if (item == null || holder == null || chatCtx == null || msg == null) return
        val convertView = readField(holder, "convertView") { convertViewField = it } as? ViewGroup ?: return
        val msgType = invokeInt(msg, "getType") { msgGetTypeMethod = it } ?: -1

        val binding = RowBinding(
            itemRef = WeakReference(item),
            holderRef = WeakReference(holder),
            position = position,
            chatCtxRef = WeakReference(chatCtx),
            msgRef = WeakReference(msg),
            msgType = msgType
        )
        convertView.setTag(TAG_KEY_BINDING, binding)
        boundRows.add(convertView)

        if (convertView.translationX != 0f) {
            val isActivelyDragged = synchronized(activeSessions) {
                activeSessions.values.any { it.isSwiping && it.row === convertView }
            }
            if (!isActivelyDragged) {
                convertView.animate().cancel()
                convertView.translationX = 0f
            }
        }

        if (configRef?.getSendAnimStyle() == DxConfig.SEND_ANIM_POP_BOUNCE && isQuotableMsgType(msgType)) {
            maybeAnimateOutgoingArrival(convertView, msg)
        }

        val parentList = findChatListParent(convertView)
        if (parentList != null) {
            trackedChatLists.add(parentList)
        } else {
            if (convertView.getTag(TAG_KEY_ATTACH_HOOK) == null) {
                val attachListener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        findChatListParent(v)?.let { trackedChatLists.add(it) }
                    }
                    override fun onViewDetachedFromWindow(v: View) {}
                }
                convertView.setTag(TAG_KEY_ATTACH_HOOK, attachListener)
                convertView.addOnAttachStateChangeListener(attachListener)
            }
            convertView.post {
                findChatListParent(convertView)?.let { trackedChatLists.add(it) }
            }
        }
    }

    private fun findChatListParent(convertView: View): ViewGroup? {
        var cur = convertView.parent
        var hops = 0
        while (cur is ViewGroup && hops < 4) {
            val clsName = cur.javaClass.name
            if (cur is android.widget.AbsListView ||
                clsName.contains("ListView") ||
                clsName.contains("RecyclerView") ||
                clsName.contains("ChattingList")
            ) {
                return cur
            }
            cur = cur.parent
            hops++
        }
        return convertView.parent as? ViewGroup
    }

    private fun handleTouchEvent(
        act: Activity,
        ev: MotionEvent,
        dispatchCancelToHost: (MotionEvent) -> Any?
    ): Boolean {
        val action = ev.actionMasked
        val cfg = configRef
        val dm = act.resources.displayMetrics
        val dp = dm.density

        if (action == MotionEvent.ACTION_UP && cfg?.getSendAnimStyle() == DxConfig.SEND_ANIM_FLY_UP) {
            if (ev.rawX > dm.widthPixels * 0.72f && ev.rawY > dm.heightPixels * 0.35f) {
                ChatInputEffectsEngine.notifySendButtonTapped()
            }
        }

        if (trackedChatLists.isEmpty() && boundRows.isEmpty()) return false

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                activeSessions.remove(act)?.let { cleanupSession(it, animateBack = true) }
                val tracker = tapTrackers.getOrPut(act) { TapTracker() }
                tracker.activeDoubleTapIntercept = false
                tracker.doubleTapRow = null
                tracker.doubleTapBinding = null

                val screenW = dm.widthPixels
                if (isInSystemEdgeZone(ev.rawX, screenW, EDGE_EXCLUDE_DP * dp)) {
                    return false
                }
                val list = findHitChatList(act, ev.rawX, ev.rawY) ?: return false
                val hit = findHitQuotableRow(list, ev.rawX, ev.rawY) ?: return false

                val nowMs = SystemClock.uptimeMillis()
                val dtEnabled = cfg != null && cfg.getDoubleTapBubbleMode() != DxConfig.DOUBLE_TAP_OFF
                val sameRow = tracker.lastTapRow?.get() === hit.first
                if (dtEnabled && sameRow && isDoubleTapCandidate(
                        prevUpMs = tracker.lastTapUpTimeMs,
                        nowUpMs = nowMs,
                        prevX = tracker.lastTapX,
                        prevY = tracker.lastTapY,
                        nowX = ev.rawX,
                        nowY = ev.rawY,
                        maxIntervalMs = 320L,
                        maxDistancePx = 36f * dp
                    )
                ) {
                    tracker.activeDoubleTapIntercept = true
                    tracker.doubleTapRow = WeakReference(hit.first)
                    tracker.doubleTapBinding = hit.second
                    tracker.doubleTapDownX = ev.rawX
                    tracker.doubleTapDownY = ev.rawY
                    tracker.lastTapUpTimeMs = 0L
                    tracker.lastTapRow = null
                    val cancelEv = MotionEvent.obtain(ev)
                    cancelEv.action = MotionEvent.ACTION_CANCEL
                    try {
                        dispatchCancelToHost(cancelEv)
                    } finally {
                        cancelEv.recycle()
                    }
                    return true
                }

                val touchSlop = ViewConfiguration.get(act).scaledTouchSlop.toFloat().coerceAtLeast(8f * dp)
                tracker.downTimeMs = nowMs
                activeSessions[act] = SwipeSession(
                    list = list,
                    row = hit.first,
                    binding = hit.second,
                    downRawX = ev.rawX,
                    downRawY = ev.rawY,
                    touchSlop = touchSlop,
                    maxShiftPx = MAX_SHIFT_DP * dp,
                    triggerThresholdPx = TRIGGER_THRESHOLD_DP * dp,
                    dp = dp
                )
                return false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                tapTrackers[act]?.activeDoubleTapIntercept = false
                val session = activeSessions.remove(act) ?: return false
                if (session.isSwiping) {
                    cleanupSession(session, animateBack = true)
                    return true
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                if (tapTrackers[act]?.activeDoubleTapIntercept == true) {
                    return true
                }
                if (cfg?.isSwipeQuoteEnabled() != true) return false
                val session = activeSessions[act] ?: return false
                if (session.rejected) return false

                val dx = ev.rawX - session.downRawX
                val dy = ev.rawY - session.downRawY

                if (!session.isSwiping) {
                    if (abs(dy) > session.touchSlop && abs(dy) > abs(dx) * 0.9f) {
                        session.rejected = true
                        return false
                    }
                    if (dx > session.touchSlop) {
                        session.rejected = true
                        return false
                    }
                    if (!isSwipeQuoteTriggerAngle(dx, dy, session.touchSlop)) {
                        return false
                    }

                    session.isSwiping = true
                    session.row.animate().cancel()

                    val cancelEv = MotionEvent.obtain(ev)
                    cancelEv.action = MotionEvent.ACTION_CANCEL
                    try {
                        dispatchCancelToHost(cancelEv)
                    } finally {
                        cancelEv.recycle()
                    }

                    val scheme = if (cfg != null) GlobalBgFeature.resolveMonetScheme(act, cfg) else null
                    val badgeBg = scheme?.primaryContainer ?: 0xFFE3F2FD.toInt()
                    val badgeIcon = scheme?.primary ?: 0xFF07C160.toInt()
                    val badgeReadyBg = scheme?.primary ?: 0xFF07C160.toInt()
                    val badgeReadyIcon = scheme?.onPrimary ?: Color.WHITE
                    val overlay = SwipeReplyBadgeOverlay(
                        list = session.list,
                        dp = session.dp,
                        idleBgColor = badgeBg,
                        idleIconColor = badgeIcon,
                        readyBgColor = badgeReadyBg,
                        readyIconColor = badgeReadyIcon
                    )
                    overlay.attach()
                    session.overlay = overlay
                }

                val rawDrag = (-dx - session.touchSlop).coerceAtLeast(0f)
                val shiftPx = computeRubberBandShiftPx(rawDrag, session.maxShiftPx)
                session.lastShiftPx = shiftPx
                session.row.translationX = -shiftPx

                val progress = (shiftPx / session.triggerThresholdPx).coerceIn(0f, 1f)
                val nowCrossed = shiftPx >= session.triggerThresholdPx
                val justCrossed = nowCrossed && !session.thresholdCrossed
                session.thresholdCrossed = nowCrossed
                if (justCrossed) {
                    fireHapticTick(session.row)
                }

                session.overlay?.update(
                    row = session.row,
                    shiftPx = shiftPx,
                    progress = progress,
                    ready = nowCrossed,
                    pulse = justCrossed
                )
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val trackerNow = tapTrackers[act]
                if (trackerNow != null && trackerNow.activeDoubleTapIntercept) {
                    trackerNow.activeDoubleTapIntercept = false
                    val dtRow = trackerNow.doubleTapRow?.get()
                    val dtBinding = trackerNow.doubleTapBinding
                    val downX = trackerNow.doubleTapDownX
                    val downY = trackerNow.doubleTapDownY
                    trackerNow.doubleTapRow = null
                    trackerNow.doubleTapBinding = null
                    if (action == MotionEvent.ACTION_UP && dtRow != null && dtBinding != null && cfg != null) {
                        val moveDist = kotlin.math.hypot((ev.rawX - downX).toDouble(), (ev.rawY - downY).toDouble()).toFloat()
                        if (moveDist < 26f * dp) {
                            handleBubbleDoubleTap(act, dtRow, dtBinding, ev.rawX, ev.rawY, cfg)
                        }
                    }
                    return true
                }

                val session = activeSessions.remove(act) ?: return false
                if (!session.isSwiping) {

                    if (action == MotionEvent.ACTION_UP && cfg != null &&
                        cfg.getDoubleTapBubbleMode() != DxConfig.DOUBLE_TAP_OFF
                    ) {
                        val moveDist = kotlin.math.hypot(
                            (ev.rawX - session.downRawX).toDouble(),
                            (ev.rawY - session.downRawY).toDouble()
                        ).toFloat()
                        val tracker = tapTrackers.getOrPut(act) { TapTracker() }
                        val nowMs = SystemClock.uptimeMillis()
                        val pressDur = nowMs - tracker.downTimeMs
                        if (moveDist < 14f * dp && pressDur in 1L..260L) {
                            tracker.lastTapUpTimeMs = nowMs
                            tracker.lastTapX = ev.rawX
                            tracker.lastTapY = ev.rawY
                            tracker.lastTapRow = WeakReference(session.row)
                        } else {
                            tracker.lastTapUpTimeMs = 0L
                            tracker.lastTapRow = null
                        }
                    }
                    return false
                }
                val shouldQuote = (action == MotionEvent.ACTION_UP && session.thresholdCrossed)
                cleanupSession(session, animateBack = true)
                if (shouldQuote) {
                    val row = session.row
                    val binding = session.binding
                    row.post {
                        try {
                            triggerNativeQuote(act, row, binding)
                        } catch (t: Throwable) {
                            DxLog.w(TAG, "triggerNativeQuote error: ${t.message}")
                        }
                    }
                }
                return true
            }
        }
        return false
    }

    private fun cleanupSession(session: SwipeSession, animateBack: Boolean) {
        if (animateBack) {
            session.row.animate()
                .translationX(0f)
                .setDuration(configRef?.scaleBubbleAnimDuration(230L) ?: 230L)
                .setInterpolator(OvershootInterpolator(1.05f))
                .start()
            session.overlay?.fadeOutAndDetach()
        } else {
            session.row.animate().cancel()
            session.row.translationX = 0f
            session.overlay?.detachImmediate()
        }
        session.overlay = null
    }

    private fun fireHapticTick(view: View) {
        try {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.CONFIRM
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
            if (!view.performHapticFeedback(code)) {
                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            }
        } catch (_: Throwable) {
        }
    }

    private fun isOccludedByImageOrOverlay(act: Activity, list: ViewGroup): Boolean {
        val decor = act.window?.decorView as? ViewGroup ?: return false
        val dm = act.resources.displayMetrics
        val minCoverW = (dm.widthPixels * 0.72f).toInt()
        val minCoverH = (dm.heightPixels * 0.45f).toInt()

        var foundListBranch = false
        fun scanAbove(vg: ViewGroup, depth: Int): Boolean {
            if (depth > 10) return false
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                if (c === list || isAncestorOf(c, list)) {
                    foundListBranch = true
                    if (c is ViewGroup && c !== list) {
                        if (scanAbove(c, depth + 1)) return true
                    }
                    continue
                }
                if (c.visibility != View.VISIBLE || !c.isShown || c.alpha < 0.05f) continue
                val cn = c.javaClass.name
                val isMediaViewer = cn.contains("ImageGallery") ||
                    cn.contains("SnsBrowse") ||
                    cn.contains("MMViewPager") ||
                    cn.contains("MultiTouchImageView") ||
                    cn.contains("SubsamplingScaleImageView") ||
                    cn.contains("TouchImageView") ||
                    cn.contains("ScaleImageView") ||
                    cn.contains("WxImageView") ||
                    cn.contains("LivePhoto") ||
                    cn.contains("ThumbPlayer") ||
                    cn.contains("MMGestureGallery") ||
                    cn.contains("GestureGallery") ||
                    cn.contains("PhotoView") ||
                    cn.contains("Preview") ||
                    cn.contains("MediaGallery")
                if (isMediaViewer && c.width >= minCoverW && c.height >= minCoverH) {
                    return true
                }
                if (foundListBranch && c.width >= minCoverW && c.height >= minCoverH) {

                    if (cn.contains("Gallery") || cn.contains("Image") || cn.contains("Video") ||
                        cn.contains("ViewPager") || cn.contains("Player") ||
                        cn.contains("VASFragment") || cn.contains("MinusOne") || cn.contains("SpeedDial") ||
                        cn.contains("Browse") || cn.contains("Dialog") || cn.contains("Popup")
                    ) {
                        return true
                    }
                }
                if (c is ViewGroup && scanAbove(c, depth + 1)) return true
            }
            return false
        }
        return scanAbove(decor, 0)
    }

    private fun isAncestorOf(ancestor: View, target: View): Boolean {
        var cur = target.parent
        var hops = 0
        while (cur is View && hops++ < 20) {
            if (cur === ancestor) return true
            cur = cur.parent
        }
        return false
    }

    private fun findHitChatList(act: Activity, rawX: Float, rawY: Float): ViewGroup? {
        val decorToken = act.window?.decorView?.windowToken ?: return null
        val loc = IntArray(2)

        val lists = synchronized(trackedChatLists) { trackedChatLists.toList() }
        for (list in lists) {
            if (!list.isAttachedToWindow || !list.isShown) continue
            if (list.windowToken != decorToken) continue
            if (list.width <= 0 || list.height <= 0) continue
            list.getLocationOnScreen(loc)
            if (rawX >= loc[0] && rawX <= loc[0] + list.width &&
                rawY >= loc[1] && rawY <= loc[1] + list.height
            ) {
                if (isOccludedByImageOrOverlay(act, list)) return null
                return list
            }
        }

        val rows = synchronized(boundRows) { boundRows.toList() }
        for (row in rows) {
            if (!row.isAttachedToWindow || !row.isShown) continue
            if (row.windowToken != decorToken) continue
            val parentList = findChatListParent(row) ?: continue
            trackedChatLists.add(parentList)
            if (parentList.width <= 0 || parentList.height <= 0) continue
            parentList.getLocationOnScreen(loc)
            if (rawX >= loc[0] && rawX <= loc[0] + parentList.width &&
                rawY >= loc[1] && rawY <= loc[1] + parentList.height
            ) {
                if (isOccludedByImageOrOverlay(act, parentList)) return null
                return parentList
            }
        }
        return null
    }

    private fun findHitQuotableRow(list: ViewGroup, rawX: Float, rawY: Float): Pair<View, RowBinding>? {
        val loc = IntArray(2)
        for (i in list.childCount - 1 downTo 0) {
            val child = list.getChildAt(i) ?: continue
            if (child.visibility != View.VISIBLE || child.height <= 0) continue
            child.getLocationOnScreen(loc)
            if (rawY < loc[1] || rawY > loc[1] + child.height) continue
            if (rawX < loc[0] || rawX > loc[0] + child.width) continue

            val binding = extractRowBinding(child, depth = 0) ?: continue
            if (!isQuotableMsgType(binding.msgType)) return null
            return child to binding
        }
        return null
    }

    private fun extractRowBinding(view: View, depth: Int): RowBinding? {
        (view.getTag(TAG_KEY_BINDING) as? RowBinding)?.let { return it }
        if (depth >= 2 || view !is ViewGroup) return null
        for (i in 0 until view.childCount) {
            val child = view.getChildAt(i) ?: continue
            extractRowBinding(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun triggerNativeQuote(act: Activity, row: View, binding: RowBinding) {
        val item = binding.itemRef.get()
        val holder = binding.holderRef.get()
        val chatCtx = binding.chatCtxRef.get()
        val msg = binding.msgRef.get()
        if (msg == null) return

        if (item != null && chatCtx != null) {
            if (tryInvokeUnifiedMenuSelector(item, holder, row, chatCtx, msg, binding.position)) {
                DxLog.i(TAG, "Swipe-quote triggered via Tier1 onMMMenuItemSelected (msgType=${binding.msgType}, id=$learnedQuoteMenuId)")
                return
            }
        }

        if (item != null && chatCtx != null) {
            if (tryInvokeChattingQuoteComponent(item, holder, row, chatCtx, msg, binding.position)) {
                DxLog.i(TAG, "Swipe-quote triggered via Tier2 ChattingContext component (msgType=${binding.msgType})")
                return
            }
        }

        if (item != null && chatCtx != null) {
            val selectMethod = findSelectContextItemMethod(item.javaClass, chatCtx.javaClass, msg.javaClass)
            if (selectMethod != null) {
                val probedItem = probeQuoteMenuItem(item, holder, row, msg)
                if (probedItem != null) {
                    learnedQuoteMenuId = probedItem.itemId
                    if (invokeSelectMethod(selectMethod, item, probedItem, chatCtx, msg)) {
                        DxLog.i(TAG, "Swipe-quote triggered via Tier3 probed itemId=${probedItem.itemId}")
                        return
                    }
                }
                val synthetic = QuoteSyntheticMenuItem(
                    id = learnedQuoteMenuId,
                    group = binding.position.coerceAtLeast(0),
                    label = "引用"
                )
                if (invokeSelectMethod(selectMethod, item, synthetic, chatCtx, msg)) {
                    DxLog.i(TAG, "Swipe-quote triggered via Tier3 synthetic itemId=$learnedQuoteMenuId")
                    return
                }
            }
        }

        val decor = act.window?.decorView
        if (decor != null && tryInvokeChatFooterQuote(decor, msg)) {
            DxLog.i(TAG, "Swipe-quote triggered via Tier4 ChatFooter")
            return
        }

        DxLog.w(TAG, "Swipe-quote could not match native handler for msgType=${binding.msgType}")
    }

    private fun tryInvokeUnifiedMenuSelector(
        item: Any,
        holder: Any?,
        row: View,
        chatCtx: Any,
        msg: Any,
        position: Int
    ): Boolean {
        return try {
            val longClickListener = obtainLongClickListener(item, chatCtx) ?: return false
            val (menuSelector, onSelectedMethod) = findMenuSelectorOnListener(longClickListener) ?: return false
            val tagField = findDataTagFieldOnSelector(menuSelector, longClickListener.javaClass) ?: return false
            val liveTag = findLiveItemDataTag(holder, row, tagField.type, msg, position) ?: return false

            val prevTag = tagField.get(menuSelector)
            tagField.set(menuSelector, liveTag)
            val menuItem = QuoteSyntheticMenuItem(
                id = learnedQuoteMenuId,
                group = position.coerceAtLeast(0),
                label = "引用"
            )
            try {
                onSelectedMethod.invoke(menuSelector, menuItem, 0)
                true
            } finally {

                if (prevTag != null && prevTag !== liveTag) {

                }
            }
        } catch (t: Throwable) {
            DxLog.d(TAG, "Tier1 onMMMenuItemSelected fallback: ${t.message}")
            false
        }
    }

    private fun obtainLongClickListener(item: Any, chatCtx: Any): Any? {
        val itemCls = item.javaClass
        val cached = longClickGetterCache[itemCls]
        val getter: Method? = if (cached != null) {
            if (cached === noMethodSentinel) null else cached
        } else {
            var cur: Class<*>? = itemCls
            var found: Method? = null
            while (cur != null && cur != Any::class.java && found == null) {
                for (m in cur.declaredMethods) {
                    val p = m.parameterTypes
                    if (p.size == 1 &&
                        p[0].isAssignableFrom(chatCtx.javaClass) &&
                        View.OnLongClickListener::class.java.isAssignableFrom(m.returnType)
                    ) {
                        m.isAccessible = true
                        found = m
                        break
                    }
                }
                cur = cur.superclass
            }
            longClickGetterCache[itemCls] = found ?: noMethodSentinel
            found
        }

        if (getter != null) {
            try {
                getter.invoke(item, chatCtx)?.let { return it }
            } catch (_: Throwable) {
            }
        }

        var cur: Class<*>? = itemCls
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                if (View.OnLongClickListener::class.java.isAssignableFrom(f.type)) {
                    try {
                        f.isAccessible = true
                        f.get(item)?.let { return it }
                    } catch (_: Throwable) {
                    }
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun findMenuSelectorOnListener(listener: Any): Pair<Any, Method>? {
        var cur: Class<*>? = listener.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                try {
                    f.isAccessible = true
                    val v = f.get(listener) ?: continue
                    val m = findOnMMMenuItemSelected(v.javaClass)
                    if (m != null) return v to m
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun findOnMMMenuItemSelected(cls: Class<*>): Method? {
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            try {
                val m = cur.getDeclaredMethod(
                    "onMMMenuItemSelected",
                    MenuItem::class.java,
                    Int::class.javaPrimitiveType
                )
                m.isAccessible = true
                return m
            } catch (_: NoSuchMethodException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private fun findDataTagFieldOnSelector(selector: Any, listenerCls: Class<*>): Field? {
        var cur: Class<*>? = selector.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                val ft = f.type
                if (ft.isPrimitive || ft == String::class.java || ft.isAssignableFrom(listenerCls)) continue
                f.isAccessible = true
                return f
            }
            cur = cur.superclass
        }
        return null
    }

    private fun findLiveItemDataTag(
        holder: Any?,
        row: View,
        tagCls: Class<*>,
        msg: Any,
        position: Int
    ): Any? {
        if (holder != null) {
            val clickArea = readField(holder, "clickArea") { clickAreaField = it } as? View
            clickArea?.tag?.let { if (tagCls.isInstance(it)) return it }
            val mainContainer = invokeNoArg(holder, "getMainContainerView") { getMainContainerMethod = it } as? View
            mainContainer?.tag?.let { if (tagCls.isInstance(it)) return it }
        }
        findTagOfClass(row, tagCls, depth = 0)?.let { return it }

        for (ctor in tagCls.declaredConstructors) {
            val p = ctor.parameterTypes
            if (p.size >= 1 && p[0].isAssignableFrom(msg.javaClass)) {
                try {
                    ctor.isAccessible = true
                    val args = Array<Any?>(p.size) { idx ->
                        when {
                            idx == 0 -> msg
                            p[idx] == Boolean::class.javaPrimitiveType -> false
                            p[idx] == Int::class.javaPrimitiveType -> position.coerceAtLeast(0)
                            p[idx] == Long::class.javaPrimitiveType -> 0L
                            p[idx] == String::class.java -> null
                            else -> null
                        }
                    }
                    return ctor.newInstance(*args)
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    private fun findTagOfClass(view: View, tagCls: Class<*>, depth: Int): Any? {
        val t = view.tag
        if (t != null && tagCls.isInstance(t)) return t
        if (depth >= 6 || view !is ViewGroup) return null
        for (i in 0 until view.childCount) {
            val ch = view.getChildAt(i) ?: continue
            findTagOfClass(ch, tagCls, depth + 1)?.let { return it }
        }
        return null
    }

    private fun tryInvokeChattingQuoteComponent(
        item: Any,
        holder: Any?,
        row: View,
        chatCtx: Any,
        msg: Any,
        position: Int
    ): Boolean {
        val maps = collectComponentMaps(chatCtx, depth = 0)
        val itemCls = item.javaClass
        val msgCls = msg.javaClass

        for (map in maps) {
            for ((_, comp) in map) {
                if (comp == null) continue
                for (m in comp.javaClass.methods) {
                    val p = m.parameterTypes
                    if (p.size == 4 &&
                        p[0] == MenuItem::class.java &&
                        p[1] == Int::class.javaPrimitiveType &&
                        p[2].isAssignableFrom(itemCls) &&
                        !p[3].isPrimitive &&
                        p[3] != Any::class.java
                    ) {
                        val liveTag = findLiveItemDataTag(holder, row, p[3], msg, position) ?: continue
                        try {
                            m.isAccessible = true
                            val mi = QuoteSyntheticMenuItem(learnedQuoteMenuId, position.coerceAtLeast(0), "引用")
                            m.invoke(comp, mi, 0, item, liveTag)
                            return true
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }

        for (map in maps) {
            for ((k, comp) in map) {
                if (comp == null) continue
                val keyName = (k as? Class<*>)?.name ?: k?.toString() ?: ""
                val compName = comp.javaClass.name
                val isQuoteComp = keyName.contains("Quote", ignoreCase = true) ||
                    keyName.contains("Refer", ignoreCase = true) ||
                    compName.contains("Quote", ignoreCase = true) ||
                    compName.contains("Refer", ignoreCase = true)
                if (!isQuoteComp) continue

                for (m in comp.javaClass.methods) {
                    val p = m.parameterTypes
                    if (p.size == 1 && p[0].isAssignableFrom(msgCls)) {
                        try {
                            m.isAccessible = true
                            m.invoke(comp, msg)
                            return true
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
        return false
    }

    private fun findSelectContextItemMethod(
        itemCls: Class<*>,
        chatCtxCls: Class<*>,
        msgCls: Class<*>
    ): Method? {
        val cached = selectMethodCache[itemCls]
        if (cached != null) return if (cached === noMethodSentinel) null else cached

        var cur: Class<*>? = itemCls
        var found: Method? = null
        while (cur != null && cur != Any::class.java && found == null) {
            for (m in cur.declaredMethods) {
                if (m.returnType != Boolean::class.javaPrimitiveType) continue
                val p = m.parameterTypes
                if (p.size == 3 &&
                    p[0] == MenuItem::class.java &&
                    p[1].isAssignableFrom(chatCtxCls) &&
                    p[2].isAssignableFrom(msgCls)
                ) {
                    m.isAccessible = true
                    found = m
                    break
                }
            }
            cur = cur.superclass
        }
        selectMethodCache[itemCls] = found ?: noMethodSentinel
        return found
    }

    private fun findCreateContextMenuMethod(itemCls: Class<*>, msgCls: Class<*>): Method? {
        val cached = createMenuMethodCache[itemCls]
        if (cached != null) return if (cached === noMethodSentinel) null else cached

        var cur: Class<*>? = itemCls
        var found3Msg: Method? = null
        var found4: Method? = null
        var found3Info: Method? = null
        while (cur != null && cur != Any::class.java) {
            for (m in cur.declaredMethods) {
                val p = m.parameterTypes
                if (p.size == 3 &&
                    ContextMenu::class.java.isAssignableFrom(p[0]) &&
                    p[1] == View::class.java &&
                    p[2].isAssignableFrom(msgCls)
                ) {
                    m.isAccessible = true
                    found3Msg = m
                    break
                }
                if (found4 == null &&
                    p.size == 4 &&
                    ContextMenu::class.java.isAssignableFrom(p[0]) &&
                    p[1] == View::class.java &&
                    p[2] == ContextMenu.ContextMenuInfo::class.java &&
                    p[3].isAssignableFrom(msgCls)
                ) {
                    m.isAccessible = true
                    found4 = m
                }
                if (found3Info == null &&
                    p.size == 3 &&
                    ContextMenu::class.java.isAssignableFrom(p[0]) &&
                    p[1] == View::class.java &&
                    p[2] == ContextMenu.ContextMenuInfo::class.java
                ) {
                    m.isAccessible = true
                    found3Info = m
                }
            }
            if (found3Msg != null) break
            cur = cur.superclass
        }
        val best = found3Msg ?: found4 ?: found3Info
        createMenuMethodCache[itemCls] = best ?: noMethodSentinel
        return best
    }

    private fun probeQuoteMenuItem(
        item: Any,
        holder: Any?,
        row: View,
        msg: Any
    ): MenuItem? {
        val createMethod = findCreateContextMenuMethod(item.javaClass, msg.javaClass) ?: return null
        val menuParamCls = createMethod.parameterTypes[0]
        val tempMenu: ContextMenu = instantiateTempContextMenu(menuParamCls, row.context) ?: return null
        val anchorView = resolveMenuAnchorView(holder, row)

        try {
            val p = createMethod.parameterTypes
            when {
                p.size == 4 -> createMethod.invoke(item, tempMenu, anchorView, null, msg)
                p.size == 3 && p[2].isAssignableFrom(msg.javaClass) -> createMethod.invoke(item, tempMenu, anchorView, msg)
                else -> createMethod.invoke(item, tempMenu, anchorView, null)
            }
        } catch (_: Throwable) {
            return null
        }

        val count = try {
            tempMenu.size()
        } catch (_: Throwable) {
            0
        }
        for (i in 0 until count) {
            val mi = try {
                tempMenu.getItem(i)
            } catch (_: Throwable) {
                null
            } ?: continue
            val title = mi.title?.toString()?.trim() ?: ""
            if (isQuoteMenuTitle(title)) {
                return mi
            }
        }
        return null
    }

    internal fun isQuoteMenuTitle(title: String): Boolean {
        if (title.isEmpty()) return false
        val t = title.trim()
        return t == "引用" ||
            t.contains("引用") ||
            t.equals("Quote", ignoreCase = true) ||
            t.equals("Reply", ignoreCase = true) ||
            t == "回覆" ||
            t == "回复"
    }

    private fun instantiateTempContextMenu(menuCls: Class<*>, context: Context): ContextMenu? {
        if (menuCls == ContextMenu::class.java || menuCls.isInterface) {
            return CollectingContextMenu()
        }
        return try {
            val ctorCtx = menuCls.getDeclaredConstructor(Context::class.java)
            ctorCtx.isAccessible = true
            ctorCtx.newInstance(context) as? ContextMenu
        } catch (_: Throwable) {
            try {
                val ctorNoArg = menuCls.getDeclaredConstructor()
                ctorNoArg.isAccessible = true
                ctorNoArg.newInstance() as? ContextMenu
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun resolveMenuAnchorView(holder: Any?, row: View): View {
        if (holder != null) {
            val clickArea = readField(holder, "clickArea") { clickAreaField = it } as? View
            if (clickArea != null && clickArea.tag != null) return clickArea
            val mainContainer = invokeNoArg(holder, "getMainContainerView") { getMainContainerMethod = it } as? View
            if (mainContainer != null && mainContainer.tag != null) return mainContainer
            if (clickArea != null) return clickArea
        }
        val tagged = findTaggedChatItemView(row, 0)
        return tagged ?: row
    }

    private fun findTaggedChatItemView(view: View, depth: Int): View? {
        val tag = view.tag
        if (tag != null && tag.javaClass.name.contains("chatting.viewitems")) {
            return view
        }
        if (depth >= 5 || view !is ViewGroup) return null
        for (i in 0 until view.childCount) {
            val ch = view.getChildAt(i) ?: continue
            findTaggedChatItemView(ch, depth + 1)?.let { return it }
        }
        return null
    }

    private fun invokeSelectMethod(
        method: Method,
        item: Any,
        menuItem: MenuItem,
        chatCtx: Any,
        msg: Any
    ): Boolean {
        return try {
            (method.invoke(item, menuItem, chatCtx, msg) as? Boolean) == true
        } catch (_: Throwable) {
            false
        }
    }

    private fun collectComponentMaps(obj: Any, depth: Int): List<Map<*, *>> {
        if (depth > 2) return emptyList()
        val out = ArrayList<Map<*, *>>()
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                try {
                    f.isAccessible = true
                    val v = f.get(obj) ?: continue
                    if (v is Map<*, *> && v.isNotEmpty()) {
                        out.add(v)
                    } else if (depth < 2 && v.javaClass.name.contains("chatting")) {
                        out.addAll(collectComponentMaps(v, depth + 1))
                    }
                } catch (_: Throwable) {
                }
            }
            cur = cur.superclass
        }
        return out
    }

    private fun tryInvokeChatFooterQuote(root: View, msg: Any): Boolean {
        val footer = findChatFooter(root, 0) ?: return false
        val msgCls = msg.javaClass
        for (m in footer.javaClass.methods) {
            val mn = m.name
            if (!mn.contains("refer", ignoreCase = true) && !mn.contains("quote", ignoreCase = true)) {
                continue
            }
            val p = m.parameterTypes
            if (p.size == 1 && p[0].isAssignableFrom(msgCls)) {
                return try {
                    m.isAccessible = true
                    m.invoke(footer, msg)
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }
        return false
    }

    private fun findChatFooter(view: View, depth: Int): View? {
        if (view.javaClass.name.endsWith("ChatFooter")) return view
        if (depth >= 12 || view !is ViewGroup) return null
        for (i in 0 until view.childCount) {
            val ch = view.getChildAt(i) ?: continue
            findChatFooter(ch, depth + 1)?.let { return it }
        }
        return null
    }

    private class SwipeReplyBadgeOverlay(
        private val list: ViewGroup,
        private val dp: Float,
        private val idleBgColor: Int,
        private val idleIconColor: Int,
        private val readyBgColor: Int,
        private val readyIconColor: Int
    ) : Drawable() {

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.1f * dp
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val arrowPath = Path()

        private var centerX: Float = 0f
        private var centerY: Float = 0f
        private var progress: Float = 0f
        private var ready: Boolean = false
        private var popScale: Float = 1f
        private var fadeFactor: Float = 1f
        private var attached: Boolean = false
        private var pulseAnim: ValueAnimator? = null
        private var fadeAnim: ValueAnimator? = null

        fun attach() {
            if (attached) return
            attached = true
            setBounds(0, 0, list.width, list.height)
            list.overlay.add(this)
        }

        fun update(row: View, shiftPx: Float, progress: Float, ready: Boolean, pulse: Boolean) {
            this.progress = progress
            this.ready = ready
            this.fadeFactor = 1f

            val rowLoc = IntArray(2)
            val listLoc = IntArray(2)
            row.getLocationInWindow(rowLoc)
            list.getLocationInWindow(listLoc)
            val rowTopInList = (rowLoc[1] - listLoc[1]).toFloat()
            centerY = rowTopInList + row.height * 0.5f

            val badgeRadius = 17f * dp
            val marginRight = 14f * dp
            val targetX = list.width - marginRight - badgeRadius
            val hiddenX = list.width + badgeRadius
            val slideRatio = (shiftPx / (TRIGGER_THRESHOLD_DP * dp)).coerceIn(0f, 1.15f)
            centerX = hiddenX + (targetX - hiddenX) * slideRatio.coerceAtMost(1f)

            if (pulse) {
                pulseAnim?.cancel()
                pulseAnim = ValueAnimator.ofFloat(1.0f, 1.20f, 1.04f).apply {
                    duration = configRef?.scaleBubbleAnimDuration(210L) ?: 210L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        popScale = it.animatedValue as Float
                        invalidateSelf()
                    }
                    start()
                }
            }
            setBounds(0, 0, list.width, list.height)
            invalidateSelf()
        }

        fun fadeOutAndDetach() {
            pulseAnim?.cancel()
            fadeAnim?.cancel()
            fadeAnim = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = configRef?.scaleBubbleAnimDuration(170L) ?: 170L
                interpolator = DecelerateInterpolator()
                addUpdateListener {
                    fadeFactor = it.animatedValue as Float
                    invalidateSelf()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        detachImmediate()
                    }
                })
                start()
            }
        }

        fun detachImmediate() {
            pulseAnim?.cancel()
            fadeAnim?.cancel()
            if (attached) {
                attached = false
                try {
                    list.overlay.remove(this)
                } catch (_: Throwable) {
                }
            }
        }

        override fun draw(canvas: Canvas) {
            val alphaFrac = (progress * 1.15f).coerceIn(0f, 1f) * fadeFactor
            if (alphaFrac <= 0.01f) return

            val radius = 17f * dp
            val scale = (0.58f + 0.42f * progress) * popScale * (0.75f + 0.25f * fadeFactor)

            canvas.save()
            canvas.translate(centerX, centerY)
            canvas.scale(scale, scale)

            bgPaint.color = if (ready) readyBgColor else idleBgColor
            bgPaint.alpha = (Color.alpha(bgPaint.color) * alphaFrac).toInt().coerceIn(0, 255)
            canvas.drawCircle(0f, 0f, radius, bgPaint)

            iconPaint.color = if (ready) readyIconColor else idleIconColor
            iconPaint.alpha = (255 * alphaFrac).toInt().coerceIn(0, 255)
            val rotDeg = -18f * (1f - progress)
            canvas.rotate(rotDeg)

            val s = dp
            arrowPath.reset()
            arrowPath.moveTo(-2.0f * s, -5.2f * s)
            arrowPath.lineTo(-6.4f * s, -1.0f * s)
            arrowPath.lineTo(-2.0f * s, 3.2f * s)
            arrowPath.moveTo(-6.0f * s, -1.0f * s)
            arrowPath.lineTo(1.8f * s, -1.0f * s)
            arrowPath.cubicTo(5.6f * s, -1.0f * s, 6.8f * s, 1.4f * s, 6.2f * s, 5.0f * s)
            canvas.drawPath(arrowPath, iconPaint)

            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            bgPaint.colorFilter = colorFilter
            iconPaint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Android API")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class QuoteSyntheticMenuItem(
        private val id: Int,
        private val group: Int,
        private var label: CharSequence
    ) : MenuItem {
        private var condensed: CharSequence? = null
        private var enabled: Boolean = true
        private var visible: Boolean = true
        private var checked: Boolean = false
        private var checkable: Boolean = false
        private var intent: Intent? = null
        private var icon: Drawable? = null

        override fun getItemId(): Int = id
        override fun getGroupId(): Int = group
        override fun getOrder(): Int = 0
        override fun setTitle(title: CharSequence?): MenuItem { label = title ?: ""; return this }
        override fun setTitle(title: Int): MenuItem = this
        override fun getTitle(): CharSequence = label
        override fun setTitleCondensed(title: CharSequence?): MenuItem { condensed = title; return this }
        override fun getTitleCondensed(): CharSequence? = condensed
        override fun setIcon(icon: Drawable?): MenuItem { this.icon = icon; return this }
        override fun setIcon(iconRes: Int): MenuItem = this
        override fun getIcon(): Drawable? = icon
        override fun setIntent(intent: Intent?): MenuItem { this.intent = intent; return this }
        override fun getIntent(): Intent? = intent
        override fun setShortcut(numericChar: Char, alphaChar: Char): MenuItem = this
        override fun setNumericShortcut(numericChar: Char): MenuItem = this
        override fun getNumericShortcut(): Char = 0.toChar()
        override fun setAlphabeticShortcut(alphaChar: Char): MenuItem = this
        override fun getAlphabeticShortcut(): Char = 0.toChar()
        override fun setCheckable(checkable: Boolean): MenuItem { this.checkable = checkable; return this }
        override fun isCheckable(): Boolean = checkable
        override fun setChecked(checked: Boolean): MenuItem { this.checked = checked; return this }
        override fun isChecked(): Boolean = checked
        override fun setVisible(visible: Boolean): MenuItem { this.visible = visible; return this }
        override fun isVisible(): Boolean = visible
        override fun setEnabled(enabled: Boolean): MenuItem { this.enabled = enabled; return this }
        override fun isEnabled(): Boolean = enabled
        override fun hasSubMenu(): Boolean = false
        override fun getSubMenu(): SubMenu? = null
        override fun setOnMenuItemClickListener(menuItemClickListener: MenuItem.OnMenuItemClickListener?): MenuItem = this
        override fun getMenuInfo(): ContextMenu.ContextMenuInfo? = null
        override fun setShowAsAction(actionEnum: Int) {}
        override fun setShowAsActionFlags(actionEnum: Int): MenuItem = this
        override fun setActionView(view: View?): MenuItem = this
        override fun setActionView(resId: Int): MenuItem = this
        override fun getActionView(): View? = null
        override fun setActionProvider(actionProvider: android.view.ActionProvider?): MenuItem = this
        override fun getActionProvider(): android.view.ActionProvider? = null
        override fun expandActionView(): Boolean = false
        override fun collapseActionView(): Boolean = false
        override fun isActionViewExpanded(): Boolean = false
        override fun setOnActionExpandListener(listener: MenuItem.OnActionExpandListener?): MenuItem = this
    }

    private class CollectingContextMenu : ContextMenu {
        private val items = ArrayList<MenuItem>()

        override fun add(title: CharSequence?): MenuItem = add(0, 0, 0, title)
        override fun add(titleRes: Int): MenuItem = add(0, 0, 0, "")
        override fun add(groupId: Int, itemId: Int, order: Int, title: CharSequence?): MenuItem {
            val mi = QuoteSyntheticMenuItem(itemId, groupId, title ?: "")
            items.add(mi)
            return mi
        }
        override fun add(groupId: Int, itemId: Int, order: Int, titleRes: Int): MenuItem =
            add(groupId, itemId, order, "")
        override fun addSubMenu(title: CharSequence?): SubMenu? = null
        override fun addSubMenu(titleRes: Int): SubMenu? = null
        override fun addSubMenu(groupId: Int, itemId: Int, order: Int, title: CharSequence?): SubMenu? = null
        override fun addSubMenu(groupId: Int, itemId: Int, order: Int, titleRes: Int): SubMenu? = null
        override fun addIntentOptions(
            groupId: Int, itemId: Int, order: Int, caller: ComponentName?,
            specifics: Array<out Intent>?, intent: Intent?, flags: Int, outSpecificItems: Array<out MenuItem>?
        ): Int = 0
        override fun removeItem(id: Int) { items.removeAll { it.itemId == id } }
        override fun removeGroup(groupId: Int) { items.removeAll { it.groupId == groupId } }
        override fun clear() { items.clear() }
        override fun setGroupCheckable(group: Int, checkable: Boolean, exclusive: Boolean) {}
        override fun setGroupVisible(group: Int, visible: Boolean) {}
        override fun setGroupEnabled(group: Int, enabled: Boolean) {}
        override fun hasVisibleItems(): Boolean = items.isNotEmpty()
        override fun findItem(id: Int): MenuItem? = items.firstOrNull { it.itemId == id }
        override fun size(): Int = items.size
        override fun getItem(index: Int): MenuItem = items[index]
        override fun close() {}
        override fun performShortcut(keyCode: Int, event: KeyEvent?, flags: Int): Boolean = false
        override fun isShortcutKey(keyCode: Int, event: KeyEvent?): Boolean = false
        override fun performIdentifierAction(id: Int, flags: Int): Boolean = false
        override fun setQwertyMode(isQwerty: Boolean) {}
        override fun setHeaderTitle(titleRes: Int): ContextMenu = this
        override fun setHeaderTitle(title: CharSequence?): ContextMenu = this
        override fun setHeaderIcon(iconRes: Int): ContextMenu = this
        override fun setHeaderIcon(icon: Drawable?): ContextMenu = this
        override fun setHeaderView(view: View?): ContextMenu = this
        override fun clearHeader() {}
    }

    private inline fun readField(target: Any, name: String, cacheSetter: (Field) -> Unit): Any? {
        return try {
            var f: Field? = when (name) {
                "convertView" -> convertViewField
                "clickArea" -> clickAreaField
                else -> null
            }
            if (f == null || !f.declaringClass.isInstance(target)) {
                f = findField(target.javaClass, name)
                if (f != null) cacheSetter(f)
            }
            f?.get(target)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findField(cls: Class<*>, name: String): Field? {
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField(name)
                f.isAccessible = true
                return f
            } catch (_: NoSuchFieldException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private inline fun invokeInt(target: Any, name: String, cacheSetter: (Method) -> Unit): Int? {
        return try {
            var m = msgGetTypeMethod
            if (m == null || !m.declaringClass.isInstance(target)) {
                m = findNoArgMethod(target.javaClass, name)
                if (m != null) cacheSetter(m)
            }
            (m?.invoke(target) as? Number)?.toInt()
        } catch (_: Throwable) {
            null
        }
    }

    private inline fun invokeNoArg(target: Any, name: String, cacheSetter: (Method) -> Unit): Any? {
        return try {
            var m = getMainContainerMethod
            if (m == null || !m.declaringClass.isInstance(target)) {
                m = findNoArgMethod(target.javaClass, name)
                if (m != null) cacheSetter(m)
            }
            m?.invoke(target)
        } catch (_: Throwable) {
            null
        }
    }

    private fun findNoArgMethod(cls: Class<*>, name: String): Method? {
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            try {
                val m = cur.getDeclaredMethod(name)
                m.isAccessible = true
                return m
            } catch (_: NoSuchMethodException) {
                cur = cur.superclass
            }
        }
        return null
    }

    private fun readMsgIntFieldOrMethod(
        msg: Any,
        fieldName: String,
        cachedField: Field?,
        setField: (Field) -> Unit,
        methodNames: Array<String>,
        cachedMethod: Method?,
        setMethod: (Method) -> Unit
    ): Int? {
        try {
            var f = cachedField
            if (f == null || !f.declaringClass.isInstance(msg)) {
                f = findField(msg.javaClass, fieldName)
                if (f != null) setField(f)
            }
            if (f != null) {
                (f.get(msg) as? Number)?.toInt()?.let { return it }
            }
        } catch (_: Throwable) {
        }
        for (mn in methodNames) {
            invokeIntMethod(msg, mn, cachedMethod, setMethod)?.let { return it }
        }
        return null
    }

    private fun readMsgLongFieldOrMethod(
        msg: Any,
        fieldName: String,
        cachedField: Field?,
        setField: (Field) -> Unit,
        methodName: String,
        cachedMethod: Method?,
        setMethod: (Method) -> Unit
    ): Long? {
        try {
            var f = cachedField
            if (f == null || !f.declaringClass.isInstance(msg)) {
                f = findField(msg.javaClass, fieldName)
                if (f != null) setField(f)
            }
            if (f != null) {
                (f.get(msg) as? Number)?.toLong()?.let { return it }
            }
        } catch (_: Throwable) {
        }
        return invokeLongMethod(msg, methodName, cachedMethod, setMethod)
    }

    private fun maybeAnimateOutgoingArrival(convertView: View, msg: Any) {
        try {

            val isSend = readMsgIntFieldOrMethod(
                msg = msg,
                fieldName = "field_isSend",
                cachedField = msgFieldIsSend,
                setField = { msgFieldIsSend = it },
                methodNames = arrayOf("A0", "getIsSend"),
                cachedMethod = msgGetIsSendMethod,
                setMethod = { msgGetIsSendMethod = it }
            ) ?: return
            if (isSend != 1) return

            val createTime = readMsgLongFieldOrMethod(
                msg = msg,
                fieldName = "field_createTime",
                cachedField = msgFieldCreateTime,
                setField = { msgFieldCreateTime = it },
                methodName = "getCreateTime",
                cachedMethod = msgGetCreateTimeMethod,
                setMethod = { msgGetCreateTimeMethod = it }
            ) ?: return
            val ageMs = System.currentTimeMillis() - createTime
            if (ageMs < -3000L || ageMs > 6000L) return

            val msgId = readMsgLongFieldOrMethod(
                msg = msg,
                fieldName = "field_msgId",
                cachedField = msgFieldMsgId,
                setField = { msgFieldMsgId = it },
                methodName = "getMsgId",
                cachedMethod = msgGetMsgIdMethod,
                setMethod = { msgGetMsgIdMethod = it }
            ) ?: return
            if (msgId <= 0L) return

            val isNew = synchronized(animatedOutgoingMsgIds) {
                if (msgId in animatedOutgoingMsgIds) {
                    false
                } else {
                    if (animatedOutgoingMsgIds.size >= 40) {
                        animatedOutgoingMsgIds.iterator().let { it.next(); it.remove() }
                    }
                    animatedOutgoingMsgIds.add(msgId)
                    true
                }
            }
            if (!isNew) return

            (convertView.getTag(TAG_KEY_ARRIVAL_ANIM) as? ValueAnimator)?.cancel()
            val dp = convertView.resources.displayMetrics.density
            val emergeDistPx = 76f * dp
            val viewRef = WeakReference(convertView)

            convertView.translationY = emergeDistPx
            convertView.scaleX = 0.76f
            convertView.scaleY = 0.76f
            convertView.alpha = 0f

            val anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 540L
                interpolator = android.view.animation.LinearInterpolator()
                addUpdateListener { va ->
                    val v = viewRef.get() ?: return@addUpdateListener
                    val sample = evalOutgoingBubbleBounce(va.animatedValue as Float)
                    if (v.width > 0 && v.height > 0) {
                        v.pivotX = v.width * 0.85f
                        v.pivotY = v.height * 0.90f
                    }
                    v.translationY = sample.offsetYNorm * emergeDistPx
                    v.scaleX = sample.scale
                    v.scaleY = sample.scale
                    v.alpha = sample.alpha
                }
                addListener(object : AnimatorListenerAdapter() {
                    private fun resetPose() {
                        viewRef.get()?.let { v ->
                            v.translationY = 0f
                            v.scaleX = 1f
                            v.scaleY = 1f
                            v.alpha = 1f
                            if (v.getTag(TAG_KEY_ARRIVAL_ANIM) === this@apply) {
                                v.setTag(TAG_KEY_ARRIVAL_ANIM, null)
                            }
                        }
                    }
                    override fun onAnimationEnd(animation: Animator) = resetPose()
                    override fun onAnimationCancel(animation: Animator) = resetPose()
                })
            }
            convertView.setTag(TAG_KEY_ARRIVAL_ANIM, anim)
            anim.start()
        } catch (_: Throwable) {
        }
    }

    private fun handleBubbleDoubleTap(
        act: Activity,
        row: View,
        binding: RowBinding,
        rawX: Float,
        rawY: Float,
        cfg: DxConfig
    ) {
        fireHapticTick(row)
        val text = extractBubbleReadableText(row, binding.msgRef.get())
        when (cfg.getDoubleTapBubbleMode()) {
            DxConfig.DOUBLE_TAP_COPY -> {
                if (text.isNotBlank()) {
                    copyToClipboard(act, text)
                    Toast.makeText(act, "已复制消息", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(act, "该消息无文本内容可复制", Toast.LENGTH_SHORT).show()
                }
            }
            DxConfig.DOUBLE_TAP_QUOTE -> {
                row.post { triggerNativeQuote(act, row, binding) }
            }
            else -> {
                showDoubleTapQuickPill(act, row, binding, text, rawX, rawY, cfg)
            }
        }
    }

    private fun showDoubleTapQuickPill(
        act: Activity,
        row: View,
        binding: RowBinding,
        text: String,
        rawX: Float,
        rawY: Float,
        cfg: DxConfig
    ) {
        try {
            activeQuickPill?.dismiss()
            activeQuickPill = null
            val decor = act.window?.decorView ?: return
            val dp = act.resources.displayMetrics.density
            val dpPx: (Int) -> Int = { (it * dp).toInt() }
            val scheme = GlobalBgFeature.resolveMonetScheme(act, cfg)

            val pill = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(6), dpPx(5), dpPx(6), dpPx(5))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 24f * dp
                    setColor(scheme.cardSurface)
                    setStroke(dpPx(1), scheme.outlineVariant)
                }
                elevation = 10f * dp
            }

            lateinit var popup: PopupWindow

            fun makeActionBtn(label: String, accent: Boolean = false, onClick: () -> Unit): TextView {
                return TextView(act).apply {
                    this.text = label
                    textSize = 13f
                    setTypeface(DxFontManager.currentTypeface() ?: Typeface.DEFAULT_BOLD, Typeface.BOLD)
                    setTextColor(if (accent) scheme.onPrimary else scheme.onSurface)
                    gravity = Gravity.CENTER
                    setPadding(dpPx(13), dpPx(7), dpPx(13), dpPx(7))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 18f * dp
                        setColor(if (accent) scheme.primary else scheme.primaryContainer)
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = dpPx(3)
                        marginEnd = dpPx(3)
                    }
                    setOnClickListener {
                        popup.dismiss()
                        onClick()
                    }
                }
            }

            if (text.isNotBlank()) {
                pill.addView(makeActionBtn("复制") {
                    copyToClipboard(act, text)
                    Toast.makeText(act, "已复制消息", Toast.LENGTH_SHORT).show()
                })
            }
            pill.addView(makeActionBtn("引用", accent = true) {
                row.post { triggerNativeQuote(act, row, binding) }
            })
            if (text.isNotBlank()) {
                val isSpeaking = try { ttsEngine?.isSpeaking == true } catch (_: Throwable) { false }
                pill.addView(makeActionBtn(if (isSpeaking) "停止" else "朗读") {
                    if (isSpeaking) {
                        try { ttsEngine?.stop() } catch (_: Throwable) {}
                    } else {
                        speakBubbleText(act, text)
                    }
                })
            }

            pill.measure(
                View.MeasureSpec.makeMeasureSpec(act.resources.displayMetrics.widthPixels, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(act.resources.displayMetrics.heightPixels, View.MeasureSpec.AT_MOST)
            )
            val pw = pill.measuredWidth
            val ph = pill.measuredHeight

            popup = PopupWindow(pill, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
                isOutsideTouchable = true
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                setOnDismissListener { if (activeQuickPill === this) activeQuickPill = null }
            }
            activeQuickPill = popup

            val screenW = act.resources.displayMetrics.widthPixels
            val x = (rawX - pw * 0.5f).toInt().coerceIn(dpPx(12), (screenW - pw - dpPx(12)).coerceAtLeast(dpPx(12)))
            val y = (rawY - ph - dpPx(26)).toInt().coerceAtLeast(dpPx(64))

            pill.scaleX = 0.82f
            pill.scaleY = 0.82f
            pill.alpha = 0f
            popup.showAtLocation(decor, Gravity.TOP or Gravity.START, x, y)
            pill.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(190L)
                .setInterpolator(OvershootInterpolator(1.25f))
                .start()
        } catch (t: Throwable) {
            DxLog.d(TAG, "showDoubleTapQuickPill failed: ${t.message}")
        }
    }

    private fun extractBubbleReadableText(row: View, msg: Any?): String {
        val fromView = findBestTextInRow(row, 0)
        if (!fromView.isNullOrBlank()) return fromView.trim()
        if (msg != null) {
            try {
                var m = msgGetContentMethod
                if (m == null || !m.declaringClass.isInstance(msg)) {
                    m = findNoArgMethod(msg.javaClass, "getContent")
                    msgGetContentMethod = m
                }
                val raw = (m?.invoke(msg) as? String)?.trim().orEmpty()
                if (raw.isNotEmpty() && !raw.startsWith("<msg") && !raw.startsWith("<appmsg")) {

                    val nl = raw.indexOf(":\n")
                    return if (nl in 1..48) raw.substring(nl + 2).trim() else raw
                }
            } catch (_: Throwable) {
            }
        }
        return ""
    }

    private fun findBestTextInRow(view: View, depth: Int): String? {
        if (view.visibility != View.VISIBLE) return null
        val clsName = view.javaClass.name
        if (clsName.contains("MMNeat7extView")) {
            try {
                var m = neatGetTextMethod
                if (m == null || !m.declaringClass.isInstance(view)) {
                    m = findNoArgMethod(view.javaClass, "a")
                        ?: findNoArgMethod(view.javaClass, "getText")
                    neatGetTextMethod = m
                }
                val txt = (m?.invoke(view) as? CharSequence)?.toString()?.trim()
                if (!txt.isNullOrBlank()) return txt
            } catch (_: Throwable) {
            }
        }
        if (view is TextView && view.textSize >= 32f) {
            val txt = view.text?.toString()?.trim()
            if (!txt.isNullOrBlank() && !txt.matches(Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$"))) {
                return txt
            }
        }
        if (depth >= 7 || view !is ViewGroup) return null
        var best: String? = null
        for (i in 0 until view.childCount) {
            val ch = view.getChildAt(i) ?: continue
            val cand = findBestTextInRow(ch, depth + 1)
            if (!cand.isNullOrBlank() && (best == null || cand.length > best.length)) {
                best = cand
            }
        }
        return best
    }

    private fun copyToClipboard(ctx: Context, text: String) {
        try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DX 消息", text))
        } catch (_: Throwable) {
        }
    }

    private fun speakBubbleText(ctx: Context, text: String) {
        val clipped = if (text.length > 500) text.take(500) else text
        val existing = ttsEngine
        if (existing != null && ttsReady) {
            try {
                existing.speak(clipped, TextToSpeech.QUEUE_FLUSH, null, "dx_bubble_tts")
                Toast.makeText(ctx, "正在朗读消息", Toast.LENGTH_SHORT).show()
                return
            } catch (_: Throwable) {
            }
        }
        pendingTtsText = clipped
        try {
            ttsEngine = TextToSpeech(ctx.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    try {
                        ttsEngine?.language = Locale.CHINA
                        val pending = pendingTtsText
                        pendingTtsText = null
                        if (!pending.isNullOrBlank()) {
                            ttsEngine?.speak(pending, TextToSpeech.QUEUE_FLUSH, null, "dx_bubble_tts")
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
            Toast.makeText(ctx, "正在朗读消息", Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
            Toast.makeText(ctx, "系统语音朗读引擎不可用", Toast.LENGTH_SHORT).show()
        }
    }

    private inline fun invokeIntMethod(target: Any, name: String, cached: Method?, setter: (Method) -> Unit): Int? {
        return try {
            var m = cached
            if (m == null || !m.declaringClass.isInstance(target)) {
                m = findNoArgMethod(target.javaClass, name)
                if (m != null) setter(m)
            }
            (m?.invoke(target) as? Number)?.toInt()
        } catch (_: Throwable) {
            null
        }
    }

    private inline fun invokeLongMethod(target: Any, name: String, cached: Method?, setter: (Method) -> Unit): Long? {
        return try {
            var m = cached
            if (m == null || !m.declaringClass.isInstance(target)) {
                m = findNoArgMethod(target.javaClass, name)
                if (m != null) setter(m)
            }
            (m?.invoke(target) as? Number)?.toLong()
        } catch (_: Throwable) {
            null
        }
    }
}
