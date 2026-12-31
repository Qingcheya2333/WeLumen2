package com.example.dx.feature.sns

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.PopupWindow
import android.widget.TextView
import com.example.dx.feature.globalBg.WeChatRealDataProvider
import com.example.dx.feature.sns.MomentsCardEngine.AutoAction
import com.example.dx.feature.sns.MomentsCardEngine.CardHolderState
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

internal object MomentsInteractionBridge {
    private const val TAG = MomentsCardEngine.TAG

    private val optimisticLikeOverride = ConcurrentHashMap<String, Pair<Boolean, Int>>()

    @Volatile private var interactionUtilInstance: Any? = null
    @Volatile private var interactionClipWrapperField: Field? = null
    @Volatile private var interactionPopupWindowField: Field? = null
    @Volatile private var interactionDismiss1Method: Method? = null
    @Volatile private var interactionDismiss2Method: Method? = null
    @Volatile private var lastInteractionContentViewRef: WeakReference<View>? = null

    @Volatile private var pendingAction: AutoAction = AutoAction.NONE
    @Volatile private var pendingActionAtMs: Long = 0L
    @Volatile private var lastActionConsumedAtMs: Long = 0L

    internal fun getOptimisticLikeOverride(postKey: String): Pair<Boolean, Int>? =
        optimisticLikeOverride[postKey]

    internal fun isActionPopupWindowActive(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (pendingAction != AutoAction.NONE && (now - pendingActionAtMs) <= 1200L) return true
        if ((now - lastActionConsumedAtMs) <= 650L) return true
        return false
    }

    internal fun installInteractionUtilHooks(hooker: DxHooker, classLoader: ClassLoader) {
        try {
            val candidates = (
                WeChatRealDataProvider.resolveTagCandidates("MicroMsg.ImproveInteractionUtil") +
                    listOf("fl4.z", "mp4.z", "gl4.s")
                ).distinct()
            for (clsName in candidates) {
                val utilCls = try {
                    Class.forName(clsName, false, classLoader)
                } catch (_: Throwable) {
                    continue
                }
                var instField: Field? = null
                var pwField: Field? = null
                var clipField: Field? = null
                for (f in utilCls.declaredFields) {
                    val isStatic = java.lang.reflect.Modifier.isStatic(f.modifiers)
                    when {
                        isStatic && f.type == utilCls -> instField = f.apply { isAccessible = true }
                        f.type == PopupWindow::class.java -> {
                            if (pwField == null || isStatic) pwField = f.apply { isAccessible = true }
                        }
                        f.type == FrameLayout::class.java -> {
                            if (clipField == null || isStatic) clipField = f.apply { isAccessible = true }
                        }
                    }
                }
                if (instField == null || pwField == null) continue

                var loadMethod: Method? = null
                var dismiss1: Method? = null
                var dismiss2: Method? = null
                for (m in utilCls.declaredMethods) {
                    if (java.lang.reflect.Modifier.isStatic(m.modifiers)) continue
                    if (m.returnType != Void.TYPE) continue
                    val pt = m.parameterTypes
                    if (pt.size == 3 &&
                        pt[0] == View::class.java &&
                        !pt[1].isPrimitive &&
                        pt[2] == Int::class.javaPrimitiveType
                    ) {
                        loadMethod = m.apply { isAccessible = true }
                    } else if (pt.size == 1 && pt[0] == Boolean::class.javaPrimitiveType) {
                        dismiss1 = m.apply { isAccessible = true }
                    } else if (pt.size == 2 &&
                        pt[0] == Boolean::class.javaPrimitiveType &&
                        pt[1] == Boolean::class.javaPrimitiveType
                    ) {
                        dismiss2 = m.apply { isAccessible = true }
                    }
                }
                if (loadMethod == null) continue

                interactionUtilInstance = try { instField.get(null) } catch (_: Throwable) { null }
                interactionClipWrapperField = clipField
                interactionPopupWindowField = pwField
                interactionDismiss1Method = dismiss1
                interactionDismiss2Method = dismiss2

                hooker.hook("global_bg", "dx.moments-card.interaction-load", loadMethod) { chain ->
                    val contentView = chain.args.getOrNull(0) as? View
                    val now = SystemClock.uptimeMillis()
                    val isAutoActive = MomentsCardEngine.isEnabled() && (
                        (pendingAction != AutoAction.NONE && (now - pendingActionAtMs <= 1500L)) ||
                            (now - lastActionConsumedAtMs <= 650L)
                        )
                    if (contentView != null) {
                        lastInteractionContentViewRef = WeakReference(contentView)
                        if (!isAutoActive) {

                            restoreViewVisible(contentView)
                            getInteractionClipWrapper()?.let { restoreViewVisible(it) }
                        }
                    }
                    val res = chain.proceed()
                    if (isAutoActive && contentView != null) {

                        suppressViewInvisible(contentView)
                        getInteractionClipWrapper()?.let { suppressViewInvisible(it) }
                        getInteractionPopupWindow()?.let { pw ->
                            try {
                                pw.animationStyle = 0
                                pw.contentView?.let { suppressViewInvisible(it) }
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    res
                }
                DxLog.i(TAG, "Hooked ImproveInteractionUtil ($clsName) load=${loadMethod.name} clip=${clipField?.name}")
                return
            }
            DxLog.w(TAG, "ImproveInteractionUtil class not found; falling back to PopupWindow hooks")
        } catch (t: Throwable) {
            DxLog.w(TAG, "installInteractionUtilHooks error: ${t.message}")
        }
    }

    internal fun installPopupSuppressHooks(hooker: DxHooker) {
        val suppressIfPending: (Any?, View?) -> Unit = { popupObj, anchor ->
            val pw = popupObj as? PopupWindow
            val now = SystemClock.uptimeMillis()
            val activePending = pendingAction != AutoAction.NONE && (now - pendingActionAtMs <= 1200L)
            val recentlyConsumed = (now - lastActionConsumedAtMs) <= 550L
            if (pw != null && (activePending || recentlyConsumed) && MomentsCardEngine.isEnabled() &&
                (anchor == null || MomentsCardEngine.isInsideTimelineActivity(anchor.context))
            ) {
                try {
                    pw.animationStyle = 0
                    pw.contentView?.let { cv ->
                        cv.clearAnimation()
                        cv.alpha = 0f
                        cv.translationX = -10000f
                    }
                } catch (_: Throwable) {
                }
            }
        }
        try {
            val showAt = PopupWindow::class.java.getDeclaredMethod(
                "showAtLocation",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            hooker.hook("global_bg", "dx.moments-card.pw-show-at", showAt) { chain ->
                suppressIfPending(chain.thisObject, chain.args.getOrNull(0) as? View)
                val res = chain.proceed()
                if (pendingAction != AutoAction.NONE) {
                    tryConsumePendingPopupAction()
                }
                res
            }
        } catch (_: Throwable) {
        }
        try {
            val showDrop = PopupWindow::class.java.getDeclaredMethod(
                "showAsDropDown",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            hooker.hook("global_bg", "dx.moments-card.pw-show-drop", showDrop) { chain ->
                suppressIfPending(chain.thisObject, chain.args.getOrNull(0) as? View)
                val res = chain.proceed()
                if (pendingAction != AutoAction.NONE) {
                    tryConsumePendingPopupAction()
                }
                res
            }
        } catch (_: Throwable) {
        }
    }

    internal fun triggerNativeMomentsAction(state: CardHolderState, action: AutoAction) {
        val trigger = state.nativeCommentImageRef?.get() ?: return
        val mainHandler = MomentsCardEngine.mainHandler

        dismissInteractionWindowNow()

        pendingAction = action
        pendingActionAtMs = SystemClock.uptimeMillis()
        lastInteractionContentViewRef = null

        val prevLiked = state.currentLiked
        val prevCount = state.currentLikeCount
        if (action == AutoAction.LIKE && state.currentPostKey.isNotEmpty()) {
            val nextLiked = !prevLiked
            val nextCount = (prevCount + if (nextLiked) 1 else -1).coerceAtLeast(0)
            optimisticLikeOverride[state.currentPostKey] = nextLiked to nextCount
            state.currentLiked = nextLiked
            state.currentLikeCount = nextCount
            state.heartDrawable.liked = nextLiked
            state.heartDrawable.invalidateSelf()
            state.likeCountTv.text = if (nextCount > 0) nextCount.toString() else ""
            state.likeCountTv.visibility = if (nextCount > 0) View.VISIBLE else View.GONE
            if (nextLiked) state.likeCountTv.setTextColor(0xFFFF4D4F.toInt())
            val keyCopy = state.currentPostKey
            mainHandler.postDelayed({ optimisticLikeOverride.remove(keyCopy) }, 4000L)
        }

        try {
            trigger.performClick()
        } catch (t: Throwable) {
            DxLog.w(TAG, "trigger.performClick failed: ${t.message}")
            pendingAction = AutoAction.NONE
            return
        }

        val consumedDirect = consumeCapturedInteractionPopup(action)
        if (consumedDirect) {
            pendingAction = AutoAction.NONE
            lastActionConsumedAtMs = SystemClock.uptimeMillis()
            dismissInteractionWindowNow()
            mainHandler.post { dismissInteractionWindowNow() }
            mainHandler.postDelayed({ dismissInteractionWindowNow() }, 60L)
            mainHandler.postDelayed({ dismissInteractionWindowNow() }, 220L)
            if (action == AutoAction.COMMENT) {
                val ctx = trigger.context
                MomentsActionBarAndDrawables.ensureCommentFooterStyledForContext(ctx, forceScan = true)
                mainHandler.post { MomentsActionBarAndDrawables.ensureCommentFooterStyledForContext(ctx, forceScan = true) }
                mainHandler.postDelayed({ MomentsActionBarAndDrawables.ensureCommentFooterStyledForContext(ctx, forceScan = true) }, 60L)
                mainHandler.postDelayed({ MomentsActionBarAndDrawables.ensureCommentFooterStyledForContext(ctx, forceScan = true) }, 180L)
                mainHandler.postDelayed({ MomentsActionBarAndDrawables.ensureCommentFooterStyledForContext(ctx, forceScan = true) }, 380L)
            }
            return
        }

        tryConsumePendingPopupAction()
        val delays = longArrayOf(0L, 16L, 45L, 100L)
        for (d in delays) {
            mainHandler.postDelayed({ tryConsumePendingPopupAction() }, d)
        }
        if (action == AutoAction.COMMENT) {
            val ctx = trigger.context
            for (d in longArrayOf(30L, 100L, 240L, 420L)) {
                mainHandler.postDelayed({ MomentsActionBarAndDrawables.ensureCommentFooterStyledForContext(ctx, forceScan = true) }, d)
            }
        }
    }

    internal fun onActionPopupVisible(menuVg: ViewGroup): Boolean {
        val now = SystemClock.uptimeMillis()
        val act = pendingAction
        if (act != AutoAction.NONE) {
            if (now - pendingActionAtMs > 1200L) {
                pendingAction = AutoAction.NONE
            } else if (dispatchAutoClickOnPopup(menuVg, act)) {
                return true
            }
        }

        if (MomentsCardEngine.isEnabled() || now - lastActionConsumedAtMs <= 800L) {
            hidePopupContainerSilently(menuVg)
            dismissInteractionWindowNow()
            return true
        }
        return false
    }

    private fun getInteractionClipWrapper(): FrameLayout? {
        val f = interactionClipWrapperField ?: return null
        val receiver = if (java.lang.reflect.Modifier.isStatic(f.modifiers)) null else interactionUtilInstance
        return try { f.get(receiver) as? FrameLayout } catch (_: Throwable) { null }
    }

    private fun getInteractionPopupWindow(): PopupWindow? {
        val f = interactionPopupWindowField ?: return null
        val receiver = if (java.lang.reflect.Modifier.isStatic(f.modifiers)) null else interactionUtilInstance
        return try { f.get(receiver) as? PopupWindow } catch (_: Throwable) { null }
    }

    private fun suppressViewInvisible(v: View) {
        try {
            v.clearAnimation()
            v.alpha = 0f
            v.scaleX = 0f
            v.scaleY = 0f
            if (v.visibility != View.INVISIBLE) v.visibility = View.INVISIBLE
        } catch (_: Throwable) {
        }
    }

    private fun restoreViewVisible(v: View) {
        try {
            if (v.alpha < 1f) v.alpha = 1f
            if (v.scaleX != 1f) v.scaleX = 1f
            if (v.scaleY != 1f) v.scaleY = 1f
            if (v.translationX != 0f) v.translationX = 0f
            if (v.visibility != View.VISIBLE) v.visibility = View.VISIBLE
        } catch (_: Throwable) {
        }
    }

    private fun clearAnimationsRecursive(v: View, depth: Int = 0) {
        if (depth > 5) return
        try {
            v.clearAnimation()
        } catch (_: Throwable) {
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                clearAnimationsRecursive(v.getChildAt(i) ?: continue, depth + 1)
            }
        }
    }

    private fun dismissInteractionWindowNow() {
        try {
            lastInteractionContentViewRef?.get()?.let { cv ->
                clearAnimationsRecursive(cv)
                suppressViewInvisible(cv)
                cv.translationX = -10000f
                if (cv is ViewGroup) {
                    val wrap = findSmallPopupWrapper(cv)
                    clearAnimationsRecursive(wrap)
                    suppressViewInvisible(wrap)
                    wrap.translationX = -10000f
                }
            }
            getInteractionClipWrapper()?.let { clip ->
                clearAnimationsRecursive(clip)
                suppressViewInvisible(clip)
                clip.translationX = -10000f
                (clip.parent as? ViewGroup)?.removeView(clip)
            }
            getInteractionPopupWindow()?.let { pw ->
                pw.contentView?.let { cv ->
                    clearAnimationsRecursive(cv)
                    suppressViewInvisible(cv)
                    cv.translationX = -10000f
                }
                if (pw.isShowing) {
                    pw.dismiss()
                }
            }
            val inst = interactionUtilInstance
            if (inst != null) {
                val d1 = interactionDismiss1Method
                val d2 = interactionDismiss2Method
                if (d1 != null) {
                    d1.invoke(inst, false)
                } else if (d2 != null) {
                    d2.invoke(inst, false, false)
                }
            }
        } catch (_: Throwable) {
        }
    }

    private fun consumeCapturedInteractionPopup(act: AutoAction): Boolean {
        val cv = (lastInteractionContentViewRef?.get() as? ViewGroup)
            ?: (getInteractionPopupWindow()?.contentView as? ViewGroup)
            ?: return false
        suppressViewInvisible(cv)
        getInteractionClipWrapper()?.let { suppressViewInvisible(it) }
        val target = findClickableActionButtonRecursive(cv, act) ?: return false
        try {
            target.performClick()
            clearAnimationsRecursive(cv)
            suppressViewInvisible(cv)
            getInteractionClipWrapper()?.let {
                clearAnimationsRecursive(it)
                suppressViewInvisible(it)
            }
            return true
        } catch (t: Throwable) {
            DxLog.w(TAG, "consumeCapturedInteractionPopup click failed: ${t.message}")
            return false
        }
    }

    private fun findClickableActionButtonRecursive(root: ViewGroup, act: AutoAction): View? {
        val wantLike = (act == AutoAction.LIKE)
        var matchedTv: TextView? = null
        fun walk(v: View, depth: Int) {
            if (matchedTv != null || depth > 6) return
            if (v is TextView) {
                val txt = v.text?.toString()?.trim().orEmpty()
                val desc = v.contentDescription?.toString()?.trim().orEmpty()
                val isLike = txt == "赞" || txt == "取消" || txt.equals("Like", true) || txt.equals("Cancel", true) ||
                    desc == "赞" || desc == "取消"
                val isCmt = txt == "评论" || txt.equals("Comment", true) || desc == "评论"
                if ((wantLike && isLike) || (!wantLike && isCmt)) {
                    matchedTv = v
                    return
                }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }
        walk(root, 0)
        val tv = matchedTv ?: return null

        var cur: View? = tv
        var hops = 0
        while (cur != null && cur !== root && hops++ < 5) {
            if (cur.hasOnClickListeners() && cur.isEnabled) {
                return cur
            }
            cur = cur.parent as? View
        }
        return (tv.parent as? View)?.takeIf { it !== root && it.isEnabled } ?: tv
    }

    private fun hidePopupContainerSilently(vg: ViewGroup) {
        val dm = vg.resources.displayMetrics
        val maxW = (dm.widthPixels * 0.85f).toInt()
        val maxH = (128f * dm.density).toInt()

        val vw = if (vg.width > 0) vg.width else vg.measuredWidth
        val vh = if (vg.height > 0) vg.height else vg.measuredHeight
        if (vg === vg.rootView || (vw > maxW && vh > maxH) || vh > maxH) {
            return
        }
        val target = findSmallPopupWrapper(vg)
        val tw = if (target.width > 0) target.width else target.measuredWidth
        val th = if (target.height > 0) target.height else target.measuredHeight
        if (target !== vg.rootView && th <= maxH && tw <= maxW) {
            clearAnimationsRecursive(target)
            suppressViewInvisible(target)
            target.translationX = -10000f
        }
        clearAnimationsRecursive(vg)
        suppressViewInvisible(vg)
        vg.translationX = -10000f
    }

    private fun findSmallPopupWrapper(vg: ViewGroup): ViewGroup {
        val dm = vg.resources.displayMetrics
        val maxW = (dm.widthPixels * 0.78f).toInt()
        val maxH = (96f * dm.density).toInt()
        var cur: ViewGroup = vg
        var hops = 0
        while (hops < 3) {
            val p = cur.parent as? ViewGroup ?: break
            if (p === vg.rootView) break
            val pw = if (p.width > 0) p.width else p.measuredWidth
            val ph = if (p.height > 0) p.height else p.measuredHeight
            if (pw > 0 && ph > 0 && pw <= maxW && ph <= maxH) {
                cur = p
                hops++
            } else {
                break
            }
        }
        return cur
    }

    private fun tryConsumePendingPopupAction() {
        val act = pendingAction
        if (act == AutoAction.NONE) return
        if (SystemClock.uptimeMillis() - pendingActionAtMs > 1200L) {
            pendingAction = AutoAction.NONE
            return
        }
        val roots = getWindowManagerRootViews()
        for (i in roots.indices.reversed()) {
            val root = roots[i] as? ViewGroup ?: continue
            if (findAndClickPopupAction(root, act, depth = 0)) {
                return
            }
        }
    }

    private fun findAndClickPopupAction(vg: ViewGroup, act: AutoAction, depth: Int): Boolean {
        if (depth > 8) return false
        val dm = vg.resources.displayMetrics
        val maxPopupW = (dm.widthPixels * 0.82f).toInt()
        val maxPopupH = (116f * dm.density).toInt()
        val vw = if (vg.width > 0) vg.width else vg.measuredWidth
        val vh = if (vg.height > 0) vg.height else vg.measuredHeight
        val isSmallPopupContainer = vg !== vg.rootView && vw in 1..maxPopupW && vh in 1..maxPopupH
        if (isSmallPopupContainer && dispatchAutoClickOnPopup(vg, act)) return true
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) as? ViewGroup ?: continue
            if (findAndClickPopupAction(c, act, depth + 1)) return true
        }
        return false
    }

    private fun dispatchAutoClickOnPopup(vg: ViewGroup, act: AutoAction): Boolean {
        val target = findClickableActionButtonRecursive(vg, act) ?: return false

        val wrapper = findSmallPopupWrapper(vg)
        hidePopupContainerSilently(vg)
        pendingAction = AutoAction.NONE
        lastActionConsumedAtMs = SystemClock.uptimeMillis()
        val mainHandler = MomentsCardEngine.mainHandler
        try {
            target.performClick()
            clearAnimationsRecursive(vg)
            dismissInteractionWindowNow()
            mainHandler.post { dismissInteractionWindowNow() }
            mainHandler.postDelayed({ dismissInteractionWindowNow() }, 80L)
            mainHandler.postDelayed({ dismissInteractionWindowNow() }, 240L)
        } catch (_: Throwable) {
        }

        mainHandler.postDelayed({
            try {
                if (!MomentsCardEngine.isEnabled() && SystemClock.uptimeMillis() - lastActionConsumedAtMs >= 550L) {
                    restoreViewVisible(vg)
                    restoreViewVisible(wrapper)
                }
            } catch (_: Throwable) {
            }
        }, 620L)
        return true
    }

    private fun getWindowManagerRootViews(): List<View> {
        return try {
            val wmgCls = Class.forName("android.view.WindowManagerGlobal")
            val inst = wmgCls.getMethod("getInstance").invoke(null) ?: return emptyList()
            val f = wmgCls.getDeclaredField("mViews").apply { isAccessible = true }
            val list = f.get(inst) as? List<*> ?: return emptyList()
            list.filterIsInstance<View>()
        } catch (_: Throwable) {
            emptyList()
        }
    }
}
