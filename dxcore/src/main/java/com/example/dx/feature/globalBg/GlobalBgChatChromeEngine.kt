package com.example.dx.feature.globalBg

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.Shader
import android.view.ViewOutlineProvider
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RelativeLayout
import android.widget.TextView
import com.example.dx.infra.ChatInputEffectsEngine
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.PrivacyBlurEngine
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min

internal object GlobalBgChatChromeEngine {
    private const val TAG = "GlobalBg"

    internal fun findActiveTestTimeForChatting(decor: ViewGroup): ViewGroup? {
        var withSwipe: ViewGroup? = null
        var nonFirstScreenHost: ViewGroup? = null
        var anyHost: ViewGroup? = null
        fun scan(v: View, depth: Int): ViewGroup? {
            if (depth > 14) return null
            if (v is ViewGroup) {
                if (v.javaClass.name.endsWith("TestTimeForChatting")) {
                    val parentName = (v.parent as? View)?.javaClass?.name.orEmpty()
                    val isDummyInFirstScreen = parentName.endsWith("FirstScreenFrameLayout")
                    if (!isDummyInFirstScreen && v.visibility == View.VISIBLE && v.childCount > 0) return v
                    if (!isDummyInFirstScreen && withSwipe == null && findSwipeChild(v) != null) withSwipe = v
                    if (!isDummyInFirstScreen && nonFirstScreenHost == null) nonFirstScreenHost = v
                    if (!isDummyInFirstScreen && anyHost == null) anyHost = v
                }
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    val hit = scan(c, depth + 1)
                    if (hit != null) return hit
                }
            }
            return null
        }
        return scan(decor, 0) ?: withSwipe ?: nonFirstScreenHost ?: anyHost
    }

    internal fun findSwipeChild(chatHost: ViewGroup): ViewGroup? {
        for (i in 0 until chatHost.childCount) {
            val c = chatHost.getChildAt(i)
            if (c is ViewGroup && c.javaClass.name.endsWith("SwipeBackLayout")) return c
        }
        return null
    }

    internal fun captureTappedChatCardRect(decor: ViewGroup, state: FloatingNavState, rawX: Float, rawY: Float, dp: Float) {
        val lists = GlobalBgFeature.listsByDecor[decor] ?: return
        val loc = IntArray(2)
        val decorLoc = IntArray(2)
        decor.getLocationOnScreen(decorLoc)
        val cfg = GlobalBgFeature.lastConfig
        val marginPct = (cfg?.getChatCardMarginXPct() ?: 6) / 100f
        val gapY = cfg?.getChatCardGapYPct() ?: 5
        val radiusMode = cfg?.getChatCardRadiusMode() ?: 1

        synchronized(lists) {
            for (ref in lists) {
                val lv = ref.get() ?: continue
                if (!lv.isShown || !GlobalBgViewStylist.isConversationListName(lv.javaClass.name)) continue
                for (i in 0 until lv.childCount) {
                    val row = lv.getChildAt(i) ?: continue
                    if (!row.isShown || row.width <= 0 || row.height <= 0) continue
                    row.getLocationOnScreen(loc)
                    val rx = loc[0]
                    val ry = loc[1]
                    if (rawX >= rx && rawX <= rx + row.width && rawY >= ry && rawY <= ry + row.height) {
                        val w = row.width.toFloat()
                        val padX = (w * marginPct).toInt()
                        val padY = (w * (0.006f + gapY * 0.0024f)).toInt()
                        val cardLeft = (rx - decorLoc[0]) + padX
                        val cardTop = (ry - decorLoc[1]) + padY
                        val cardRight = (rx - decorLoc[0]) + row.width - padX
                        val cardBottom = (ry - decorLoc[1]) + row.height - padY
                        val cardH = (cardBottom - cardTop).toFloat().coerceAtLeast(48f * dp)
                        state.prevTappedCardRect = state.lastTappedCardRect?.let { Rect(it) }
                        state.lastTappedCardRect = Rect(cardLeft, cardTop, cardRight, cardBottom)
                        state.lastTappedCardRadiusPx = when (radiusMode) {
                            0 -> {
                                val maxR = min(18f * dp, cardH * 0.45f)
                                (cardH * 0.16f).coerceIn(min(10f * dp, maxR), maxR)
                            }
                            2 -> {
                                val maxR = cardH * 0.50f
                                (cardH * 0.42f).coerceIn(min(18f * dp, maxR), maxR)
                            }
                            else -> {
                                val maxR = cardH * 0.45f
                                (cardH * 0.307f).coerceIn(min(14f * dp, maxR), maxR)
                            }
                        }
                        return
                    }
                }
            }
        }
    }

    internal fun findChatFrostedChild(chatHost: ViewGroup): View? {
        val swipe = findSwipeChild(chatHost) ?: return null
        for (i in 0 until swipe.childCount) {
            val c = swipe.getChildAt(i) ?: continue
            if (c.javaClass.name.endsWith("FrostedContentView") || (c.width > 0 && c.height > 0)) {
                return c
            }
        }
        return null
    }

    internal fun capturePendingChatExitSnapshot(
        state: FloatingNavState,
        explicitHost: ViewGroup? = null,
        force: Boolean = false
    ): Boolean {
        val style = GlobalBgFeature.lastConfig?.getChatTransitionStyle() ?: DxConfig.CHAT_ANIM_DEFAULT
        if (style == DxConfig.CHAT_ANIM_DEFAULT) return false
        val now = SystemClock.uptimeMillis()

        if (!force &&
            state.pendingExitSnapshot != null &&
            !state.pendingExitSnapshot!!.isRecycled &&
            (now - state.pendingExitCapturedAtMs) <= 650L
        ) {
            return true
        }
        val chatHost = explicitHost ?: state.chatHostRef.get() ?: return false

        val drawTarget: View = findChatFrostedChild(chatHost)?.takeIf { it.width > 0 && it.height > 0 }
            ?: chatHost
        if (drawTarget.width <= 0 || drawTarget.height <= 0) return false
        if (drawTarget === chatHost && (chatHost.visibility != View.VISIBLE || chatHost.alpha < 0.05f)) return false
        return try {
            state.pendingExitSnapshot?.let { old -> if (!old.isRecycled) old.recycle() }
            val privacyOn = PrivacyBlurEngine.isActive()
            val bmp = if (privacyOn) {

                val sw = (drawTarget.width / 16).coerceAtLeast(36)
                val sh = (drawTarget.height / 16).coerceAtLeast(64)
                val small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
                val c = Canvas(small)
                c.scale(sw.toFloat() / drawTarget.width.toFloat(), sh.toFloat() / drawTarget.height.toFloat())
                drawTarget.draw(c)
                small
            } else {

                val full = Bitmap.createBitmap(drawTarget.width, drawTarget.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(full)
                drawTarget.draw(canvas)
                full
            }
            state.pendingExitSnapshot = bmp
            state.pendingExitCapturedAtMs = now
            true
        } catch (t: Throwable) {
            DxLog.d(TAG, "capturePendingChatExitSnapshot failed: ${t.message}")
            false
        }
    }

    internal fun zeroAnimationDuration(anim: android.view.animation.Animation): Boolean {
        var changed = false
        if (anim.duration > 0L) {
            anim.duration = 0L
            changed = true
        }
        if (anim.startOffset > 0L) {
            anim.startOffset = 0L
            changed = true
        }
        if (anim is android.view.animation.AnimationSet) {
            for (child in anim.animations) {
                if (child != null && zeroAnimationDuration(child)) {
                    changed = true
                }
            }
        }
        return changed
    }

    private fun finishWeChatAnimGracefully(v: View?, state: FloatingNavState): Boolean {
        val anim = v?.animation ?: return false
        val hash = System.identityHashCode(anim)
        if (zeroAnimationDuration(anim)) {
            state.lastHandledAnimHash = hash
            return true
        }
        return state.lastHandledAnimHash != hash
    }

    internal fun resolveHomeContainer(
        decor: ViewGroup,
        chatHost: ViewGroup?,
        nativeTab: ViewGroup?,
        state: FloatingNavState
    ): ViewGroup? {
        state.homeContainerRef.get()?.takeIf { cached ->
            cached.isAttachedToWindow &&
                !(cached.parent as? View)?.javaClass?.name.orEmpty().endsWith("FirstScreenFrameLayout")
        }?.let { return it }

        if (nativeTab != null) {
            var cur: View? = nativeTab
            var hops = 0
            while (cur != null && hops++ < 12) {
                if (cur.javaClass.name.endsWith("ActionBarOverlayLayout")) {
                    val p = cur.parent as? ViewGroup
                    if (p != null && p !== decor) {
                        state.homeContainerRef = WeakReference(p)
                        return p
                    }
                }
                cur = cur.parent as? View
            }
        }

        val chatParent = chatHost?.parent as? ViewGroup
        if (chatParent != null &&
            !chatParent.javaClass.name.endsWith("FirstScreenFrameLayout") &&
            nativeTab != null
        ) {
            var cur: View? = nativeTab
            var hops = 0
            while (cur != null && hops++ < 12) {
                val p = cur.parent as? ViewGroup
                if (p === chatParent && cur is ViewGroup && cur !== chatHost) {
                    state.homeContainerRef = WeakReference(cur)
                    return cur
                }
                cur = p
            }
        }
        return null
    }

    internal fun ensureHomeChainVisible(
        decor: ViewGroup,
        chatHost: ViewGroup?,
        nativeTab: ViewGroup?,
        state: FloatingNavState
    ) {
        val topHome = resolveHomeContainer(decor, chatHost, nativeTab, state)
        var cur: View? = nativeTab?.parent as? View
        var hops = 0
        while (cur != null && cur !== decor && hops++ < 12) {
            if (cur.visibility != View.VISIBLE) cur.visibility = View.VISIBLE
            if (cur.translationX != 0f) cur.translationX = 0f
            if (cur.alpha < 1f) cur.alpha = 1f
            cur.animation?.let { zeroAnimationDuration(it) }
            if (cur === topHome) break
            cur = cur.parent as? View
        }
        if (topHome != null) {
            if (topHome.visibility != View.VISIBLE) topHome.visibility = View.VISIBLE
            if (topHome.translationX != 0f) topHome.translationX = 0f
            if (topHome.alpha < 1f) topHome.alpha = 1f
            topHome.animation?.let { zeroAnimationDuration(it) }
        }
        val nativeParent = nativeTab?.parent as? ViewGroup
        if (nativeParent != null) {
            for (i in 0 until nativeParent.childCount) {
                val c = nativeParent.getChildAt(i) ?: continue
                if (c.javaClass.name.endsWith("CustomViewPager")) {
                    if (c.translationX != 0f) c.translationX = 0f
                    if (c.alpha < 1f) c.alpha = 1f
                    c.animation?.let { zeroAnimationDuration(it) }
                }
            }
        }
    }

    internal fun keepHomeChromeVisible(state: FloatingNavState) {
        val banner = state.bannerRef.get()
        if (banner != null && state.selectedTab != 3) {
            if (banner.visibility != View.VISIBLE) banner.visibility = View.VISIBLE
            if (banner.translationX != 0f) banner.translationX = 0f
        }
        val navBar = state.navBarRef.get()
        if (navBar != null) {
            if (navBar.visibility != View.VISIBLE) navBar.visibility = View.VISIBLE
            if (navBar.translationX != 0f) navBar.translationX = 0f
        }
    }

    internal fun isHomeContainerAnimTarget(v: View, decor: ViewGroup, state: FloatingNavState): Boolean {
        val nativeTab = state.nativeTabRef.get() ?: return false
        val topHome = resolveHomeContainer(decor, state.chatHostRef.get(), nativeTab, state)
        if (topHome != null && v === topHome) return true
        if (v.javaClass.name.endsWith("CustomViewPager")) return true
        var cur: View? = nativeTab.parent as? View
        var hops = 0
        while (cur != null && cur !== decor && hops++ < 12) {
            if (cur === v) return true
            if (cur === topHome) break
            cur = cur.parent as? View
        }
        return false
    }

    private fun finishFullScreenWeChatAnims(chatHost: ViewGroup, state: FloatingNavState) {
        finishWeChatAnimGracefully(chatHost, state)
        fun walk(v: View, d: Int) {
            if (d > 4) return
            finishWeChatAnimGracefully(v, state)
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (c.width == 0 || c.width >= (chatHost.width * 0.75f).toInt()) {
                        walk(c, d + 1)
                    }
                }
            }
        }
        walk(chatHost, 0)
    }

    private fun hasRunningFullScreenWeChatAnim(chatHost: ViewGroup): Boolean {
        fun walk(v: View, d: Int): Boolean {
            if (d > 4) return false
            val a = v.animation
            if (a != null && a.duration > 0L) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    if (c.width >= (chatHost.width * 0.75f).toInt() && walk(c, d + 1)) return true
                }
            }
            return false
        }
        return walk(chatHost, 0)
    }

    internal fun resolveChatHostFromAnimTarget(v: View): ViewGroup? {
        var cur: View? = v
        var hops = 0
        while (cur != null && hops <= 5) {
            if (cur is ViewGroup && cur.javaClass.name.endsWith("TestTimeForChatting")) {
                return cur
            }
            cur = cur.parent as? View
            hops++
        }
        return null
    }

    private fun ensurePersistentExitMaskView(decor: ViewGroup, state: FloatingNavState): ChatTransitionMaskView {
        state.persistentExitOverlayRef.get()?.takeIf { it.parent === decor }?.let { return it }
        val existing = decor.findViewWithTag<ChatTransitionMaskView>(GlobalBgFeature.TAG_CHAT_EXIT_MASK)
        if (existing != null && existing.parent === decor) {
            state.persistentExitOverlayRef = WeakReference(existing)
            return existing
        }
        val ov = ChatTransitionMaskView(decor.context).apply {
            tag = GlobalBgFeature.TAG_CHAT_EXIT_MASK
            elevation = 999f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        decor.addView(ov)
        val w = decor.width.takeIf { it > 0 } ?: decor.resources.displayMetrics.widthPixels
        val h = decor.height.takeIf { it > 0 } ?: decor.resources.displayMetrics.heightPixels
        ov.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        ov.layout(0, 0, w, h)
        state.persistentExitOverlayRef = WeakReference(ov)
        return ov
    }

    internal fun containsTranslateAnimation(anim: android.view.animation.Animation): Boolean {
        if (anim is android.view.animation.TranslateAnimation) return true
        if (anim is android.view.animation.AnimationSet) {
            for (child in anim.animations) {
                if (child != null && containsTranslateAnimation(child)) return true
            }
        }
        return false
    }

    internal fun isDirectChatShellView(v: View, chatHost: ViewGroup): Boolean {
        if (v === chatHost) return true
        val name = v.javaClass.name
        return name.endsWith("SwipeBackLayout") || name.endsWith("FrostedContentView")
    }

    internal fun beginChatEnterTransition(
        decor: ViewGroup,
        chatHost: ViewGroup,
        state: FloatingNavState,
        style: String,
        dp: Float
    ) {
        val now = SystemClock.uptimeMillis()

        if (state.chatEnterAnimator?.isRunning == true || (state.wasChatOpen && (now - state.chatEnteredAtMs) < 780L)) {
            return
        }

        val wasExiting = state.chatExitAnimator?.isRunning == true || state.chatExitOverlayRef.get() != null
        val prevExitP = if (wasExiting) state.chatExitProgress.coerceIn(0f, 1f) else 0f
        val prevStyle = state.activeTransitionStyle
        val sameCard = state.prevTappedCardRect != null &&
            state.lastTappedCardRect != null &&
            state.prevTappedCardRect == state.lastTappedCardRect
        val resumeStartP = if (wasExiting && prevExitP > 0.04f && prevStyle == style &&
            (style == DxConfig.CHAT_ANIM_WIPE_RTL || sameCard)
        ) {
            prevExitP
        } else {
            0f
        }

        state.chatHostRef = WeakReference(chatHost)
        state.wasChatOpen = true
        state.wasHomeGoneInChat = false
        state.didInteractiveSwipeDrag = false
        state.userRequestedExitAtMs = 0L
        state.enterCancelReversing = false
        state.chatEnteredAtMs = now
        state.lastHandledAnimHash = 0
        state.activeTransitionStyle = style
        state.pendingExitSnapshot?.let { if (!it.isRecycled) it.recycle() }
        state.pendingExitSnapshot = null
        state.chatExitAnimator?.cancel()
        state.chatExitAnimator = null
        state.chatExitProgress = 0f
        state.chatExitOverlayRef.get()?.clearAndHide(keepInDisplayList = style != DxConfig.CHAT_ANIM_DEFAULT)
        state.chatExitOverlayRef = WeakReference(null)
        resetChatHostMask(chatHost)

        if (PrivacyBlurEngine.isActive()) {

            PrivacyBlurEngine.applyToDecor(chatHost)
        }

        if (style != DxConfig.CHAT_ANIM_DEFAULT) {

            val persistentOv = ensurePersistentExitMaskView(decor, state)
            persistentOv.clearAndHide(keepInDisplayList = true)

            ensureHomeChainVisible(decor, chatHost, state.nativeTabRef.get(), state)
            finishFullScreenWeChatAnims(chatHost, state)
            startChatEnterMaskAnimation(decor, chatHost, state, style, dp, startProgress = resumeStartP)
            GlobalBgHomeChromeEngine.syncFloatingNavBar(decor, GlobalBgWallpaperStore.isEffectiveDark(decor.context), GlobalBgWallpaperStore.isDarkCardTheme())
        } else {
            state.persistentExitOverlayRef.get()?.clearAndHide(keepInDisplayList = false)
        }
    }

    internal fun triggerChatExitTransition(
        decor: ViewGroup,
        chatHost: ViewGroup,
        state: FloatingNavState,
        style: String,
        dp: Float
    ) {
        val lockedStyle = state.activeTransitionStyle.takeIf { it != DxConfig.CHAT_ANIM_DEFAULT } ?: style
        if (lockedStyle == DxConfig.CHAT_ANIM_DEFAULT || state.chatExitOverlayRef.get() != null || state.didInteractiveSwipeDrag) return
        val swipeChild = findSwipeChild(chatHost)
        val frosted = findChatFrostedChild(chatHost)
        val isDragging = (swipeChild != null && kotlin.math.abs(swipeChild.scrollX) >= (8 * dp).toInt()) ||
            (state.isTouchDownInChat && frosted != null && frosted.left >= (8 * dp).toInt())
        if (isDragging) {
            state.didInteractiveSwipeDrag = true
            return
        }

        val wasEntering = state.chatEnterAnimator?.isRunning == true
        val startP = if (wasEntering) state.chatEnterProgress.coerceIn(0.05f, 1f) else 1f

        val capturedNow = capturePendingChatExitSnapshot(state, chatHost, force = wasEntering)
        val hasFreshSnap = capturedNow || (
            state.pendingExitSnapshot != null &&
                !state.pendingExitSnapshot!!.isRecycled &&
                (SystemClock.uptimeMillis() - state.pendingExitCapturedAtMs) <= 3500L
            )
        if (!hasFreshSnap) {
            if (wasEntering) {
                state.chatEnterAnimator?.cancel()
                state.chatEnterAnimator = null
                resetChatHostMask(chatHost)
            }
            return
        }

        if (wasEntering) {
            state.enterCancelReversing = true
            state.chatEnterAnimator?.cancel()
            state.chatEnterAnimator = null
            state.enterCancelReversing = false
        } else {
            resetChatHostMask(chatHost)
        }

        finishFullScreenWeChatAnims(chatHost, state)
        startChatExitMaskAnimation(decor, chatHost, state, lockedStyle, dp, startProgress = startP)
    }

    internal fun syncChatTransitionAndFooter(decor: ViewGroup, cfg: DxConfig, isNight: Boolean, dp: Float) {
        val state = GlobalBgFeature.navStateByDecor[decor] ?: return
        val nowMs = SystemClock.uptimeMillis()
        val chatHost = GlobalBgHomeChromeEngine.resolveCachedChatHost(decor, state)

        if (nowMs - state.lastChatFooterSyncMs >= 220L) {
            state.lastChatFooterSyncMs = nowMs
            val footer = state.chatFooterRef.get()
            if (footer != null && footer.isShown) {
                clearChatFooterInputRow(decor, footer, isNight, dp)
            }
            if (chatHost != null && chatHost.visibility == View.VISIBLE) {
                clearChatFooterCustomInHost(decor, chatHost, isNight, dp)
                syncChatTransparentChromePeek(decor, chatHost, dp)
            }
        }

        if (chatHost == null) return

        val isOpen = chatHost.visibility == View.VISIBLE
        val style = cfg.getChatTransitionStyle()
        val homeCont = resolveHomeContainer(decor, chatHost, state.nativeTabRef.get(), state)

        if (isOpen && !state.wasChatOpen) {

            beginChatEnterTransition(decor, chatHost, state, style, dp)
        } else if (isOpen && state.wasChatOpen) {
            val frosted = findChatFrostedChild(chatHost)
            val swipeChild = findSwipeChild(chatHost)
            if (state.chatEnterAnimator?.isRunning == true) {

                if ((state.isTouchDownInChat && frosted != null && frosted.left > (4 * dp).toInt()) ||
                    (swipeChild != null && kotlin.math.abs(swipeChild.scrollX) > (4 * dp).toInt())
                ) {
                    state.didInteractiveSwipeDrag = true
                    state.chatEnterAnimator?.cancel()
                    state.chatEnterAnimator = null
                    resetChatHostMask(chatHost)
                    ensureHomeChainVisible(decor, chatHost, state.nativeTabRef.get(), state)
                } else {
                    val now = SystemClock.uptimeMillis()
                    val elapsed = now - state.chatEnteredAtMs
                    val userAskedExit = (now - state.userRequestedExitAtMs) <= 650L
                    val programmaticSlideOutMidEnter = (userAskedExit || elapsed > 160L) &&
                        !state.isTouchDownInChat && !state.didInteractiveSwipeDrag &&
                        frosted != null && (frosted.left > 0 || kotlin.math.abs(frosted.translationX) > 0.5f)
                    val exitAnimMidEnter = userAskedExit && hasRunningFullScreenWeChatAnim(chatHost)
                    if (state.isActivityResumed && state.chatExitOverlayRef.get() == null &&
                        (programmaticSlideOutMidEnter || exitAnimMidEnter)
                    ) {

                        triggerChatExitTransition(decor, chatHost, state, style, dp)
                    } else {

                        finishFullScreenWeChatAnims(chatHost, state)
                        ensureHomeChainVisible(decor, chatHost, state.nativeTabRef.get(), state)
                    }
                }
            } else if (style != DxConfig.CHAT_ANIM_DEFAULT && state.chatExitOverlayRef.get() == null) {
                val nativeParent = state.nativeTabRef.get()?.parent as? View
                val homeHiddenNow = (homeCont != null && homeCont.visibility != View.VISIBLE) ||
                    (nativeParent != null && nativeParent.visibility != View.VISIBLE)
                if (homeHiddenNow) {
                    state.wasHomeGoneInChat = true
                }

                if ((state.isTouchDownInChat && frosted != null && frosted.left > (4 * dp).toInt()) ||
                    (swipeChild != null && kotlin.math.abs(swipeChild.scrollX) > (4 * dp).toInt())
                ) {
                    state.didInteractiveSwipeDrag = true
                    ensureHomeChainVisible(decor, chatHost, state.nativeTabRef.get(), state)
                } else if (state.didInteractiveSwipeDrag && frosted != null && frosted.left <= 0) {

                    state.didInteractiveSwipeDrag = false
                }

                val now = SystemClock.uptimeMillis()

                val justReturnedFromGallery = state.lastActivityResumedMs > 0L &&
                    (now - state.lastActivityResumedMs) < 850L &&
                    state.userRequestedExitAtMs < state.lastActivityResumedMs
                val settled = state.isActivityResumed && !justReturnedFromGallery &&
                    ((now - state.chatEnteredAtMs) > 220L || (now - state.userRequestedExitAtMs) <= 650L)
                val homeJustReappeared = settled && state.wasHomeGoneInChat && !homeHiddenNow
                val homeShifted = settled && !state.isTouchDownInChat && !state.didInteractiveSwipeDrag &&
                    homeCont != null && kotlin.math.abs(homeCont.translationX) > 0.5f
                val programmaticSlideOut = settled && !state.isTouchDownInChat && !state.didInteractiveSwipeDrag &&
                    frosted != null && (frosted.left > 0 || kotlin.math.abs(frosted.translationX) > 0.5f)
                val hasNewExitAnim = settled && hasRunningFullScreenWeChatAnim(chatHost)
                if (!state.didInteractiveSwipeDrag && (homeJustReappeared || homeShifted || programmaticSlideOut || hasNewExitAnim)) {
                    state.wasHomeGoneInChat = false
                    triggerChatExitTransition(decor, chatHost, state, style, dp)
                }
            }
        } else if (!isOpen && state.wasChatOpen) {

            if (!state.isActivityResumed) return

            val wasInteractiveSwipe = state.didInteractiveSwipeDrag
            val wasEntering = state.chatEnterAnimator?.isRunning == true
            val startP = if (wasEntering) state.chatEnterProgress.coerceIn(0.05f, 1f) else 1f
            val lockedStyle = state.activeTransitionStyle.takeIf { it != DxConfig.CHAT_ANIM_DEFAULT } ?: style
            state.wasChatOpen = false
            state.wasHomeGoneInChat = false
            state.isTouchDownInChat = false
            state.didInteractiveSwipeDrag = false
            state.lastHandledAnimHash = 0
            state.lastExtraInsetMs = 0L
            state.navBarRef.get()?.notifyUserActivity()
            state.chatEnterAnimator?.cancel()
            state.chatEnterAnimator = null
            resetChatHostMask(chatHost)
            ensureHomeChainVisible(decor, chatHost, state.nativeTabRef.get(), state)
            if (!wasInteractiveSwipe && lockedStyle != DxConfig.CHAT_ANIM_DEFAULT && state.chatExitOverlayRef.get() == null) {
                val fresh = state.pendingExitSnapshot != null &&
                    !state.pendingExitSnapshot!!.isRecycled &&
                    (SystemClock.uptimeMillis() - state.pendingExitCapturedAtMs) <= 3500L
                if (fresh) {
                    startChatExitMaskAnimation(decor, chatHost, state, lockedStyle, dp, startProgress = startP)
                } else if (capturePendingChatExitSnapshot(state, chatHost)) {
                    startChatExitMaskAnimation(decor, chatHost, state, lockedStyle, dp, startProgress = startP)
                }
            }
        }
    }

    internal fun resetChatHostMask(chatHost: ViewGroup) {
        chatHost.clipBounds = null
        chatHost.outlineProvider = ViewOutlineProvider.BACKGROUND
        chatHost.clipToOutline = false
        chatHost.alpha = 1f
        chatHost.scaleX = 1f
        chatHost.scaleY = 1f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                chatHost.setRenderEffect(null)
            } catch (_: Throwable) {
            }
        }
    }

    private fun startChatEnterMaskAnimation(
        decor: ViewGroup,
        chatHost: ViewGroup,
        state: FloatingNavState,
        style: String,
        dp: Float,
        startProgress: Float = 0f
    ) {
        state.chatEnterAnimator?.cancel()

        if (PrivacyBlurEngine.isActive() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val rPx = (16f * dp).coerceIn(16f, 64f)
                chatHost.setRenderEffect(RenderEffect.createBlurEffect(rPx, rPx, Shader.TileMode.CLAMP))
            } catch (_: Throwable) {
            }
        }

        val fromP = startProgress.coerceIn(0f, 0.96f)
        state.activeTransitionStyle = style
        state.chatEnterProgress = fromP
        val w = chatHost.width.takeIf { it > 0 } ?: chatHost.resources.displayMetrics.widthPixels
        val h = chatHost.height.takeIf { it > 0 } ?: chatHost.resources.displayMetrics.heightPixels

        val scaledBaseEnterMs = GlobalBgFeature.lastConfig?.scaleChatTransitionDuration(680L) ?: 680L
        val minEnterMs = (scaledBaseEnterMs * 0.26f).toLong().coerceIn(50L, 180L)
        val durMs = (scaledBaseEnterMs * (1f - fromP)).toLong().coerceIn(minEnterMs, scaledBaseEnterMs.coerceAtLeast(minEnterMs))
        val smoothLinear = PathInterpolator(0.25f, 0.10f, 0.25f, 0.98f)
        val decRef = WeakReference(decor)

        fun finishEnter(animation: Animator, cancelled: Boolean) {
            if (PrivacyBlurEngine.isActive()) {
                PrivacyBlurEngine.applyToDecor(chatHost)
            }

            if (!state.enterCancelReversing) {
                resetChatHostMask(chatHost)
            }
            if (!cancelled) {
                state.chatEnterProgress = 1f
            }
            if (state.chatEnterAnimator === animation) state.chatEnterAnimator = null

            decRef.get()?.let { d ->
                if (!cancelled && chatHost.visibility == View.VISIBLE && state.wasChatOpen && state.chatExitOverlayRef.get() == null) {
                    resolveHomeContainer(d, chatHost, state.nativeTabRef.get(), state)?.let { hc ->
                        if (hc.visibility == View.VISIBLE) hc.visibility = View.GONE
                    }
                    state.wasHomeGoneInChat = true
                }
                GlobalBgHomeChromeEngine.syncFloatingNavBar(d, GlobalBgWallpaperStore.isEffectiveDark(d.context), GlobalBgWallpaperStore.isDarkCardTheme())
            }
        }

        if (style == DxConfig.CHAT_ANIM_WIPE_RTL) {

            val clipRect = Rect(((1f - fromP) * w).toInt().coerceIn(0, w), 0, w, h)
            chatHost.clipBounds = clipRect
            val anim = ValueAnimator.ofFloat(fromP, 1f).apply {
                duration = durMs
                interpolator = smoothLinear
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    state.chatEnterProgress = t
                    val cw = chatHost.width.takeIf { it > 0 } ?: w
                    val ch = chatHost.height.takeIf { it > 0 } ?: h

                    decRef.get()?.let { d ->
                        ensureHomeChainVisible(d, chatHost, state.nativeTabRef.get(), state)
                        keepHomeChromeVisible(state)
                    }
                    clipRect.set(((1f - t) * cw).toInt().coerceIn(0, cw), 0, cw, ch)
                    chatHost.clipBounds = clipRect
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = finishEnter(animation, cancelled = false)
                    override fun onAnimationCancel(animation: Animator) = finishEnter(animation, cancelled = true)
                })
            }
            state.chatEnterAnimator = anim
            anim.start()
        } else {

            val startRect = state.lastTappedCardRect ?: Rect(
                (w * 0.06f).toInt(),
                (h * 0.36f).toInt(),
                (w * 0.94f).toInt(),
                (h * 0.46f).toInt()
            )
            val startRad = state.lastTappedCardRadiusPx.takeIf { it > 0f } ?: (22f * dp)
            val curRect = Rect(
                (startRect.left + (0 - startRect.left) * fromP).toInt(),
                (startRect.top + (0 - startRect.top) * fromP).toInt(),
                (startRect.right + (w - startRect.right) * fromP).toInt(),
                (startRect.bottom + (h - startRect.bottom) * fromP).toInt()
            )
            var curRad = startRad * (1f - fromP)

            chatHost.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(curRect, curRad)
                }
            }
            chatHost.clipToOutline = true
            chatHost.alpha = 0.92f + 0.08f * (fromP / 0.16f).coerceAtMost(1f)

            val anim = ValueAnimator.ofFloat(fromP, 1f).apply {
                duration = durMs
                interpolator = smoothLinear
                addUpdateListener { va ->
                    val t = va.animatedValue as Float
                    state.chatEnterProgress = t
                    val cw = chatHost.width.takeIf { it > 0 } ?: w
                    val ch = chatHost.height.takeIf { it > 0 } ?: h
                    decRef.get()?.let { d ->
                        ensureHomeChainVisible(d, chatHost, state.nativeTabRef.get(), state)
                        keepHomeChromeVisible(state)
                    }
                    curRect.set(
                        (startRect.left + (0 - startRect.left) * t).toInt(),
                        (startRect.top + (0 - startRect.top) * t).toInt(),
                        (startRect.right + (cw - startRect.right) * t).toInt(),
                        (startRect.bottom + (ch - startRect.bottom) * t).toInt()
                    )
                    curRad = startRad * (1f - t)
                    chatHost.alpha = 0.92f + 0.08f * (t / 0.16f).coerceAtMost(1f)
                    chatHost.invalidateOutline()
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) = finishEnter(animation, cancelled = false)
                    override fun onAnimationCancel(animation: Animator) = finishEnter(animation, cancelled = true)
                })
            }
            state.chatEnterAnimator = anim
            anim.start()
        }
    }

    private fun startChatExitMaskAnimation(
        decor: ViewGroup,
        chatHost: ViewGroup,
        state: FloatingNavState,
        style: String,
        dp: Float,
        startProgress: Float = 1f
    ) {
        val bmp = state.pendingExitSnapshot ?: return
        if (bmp.isRecycled) {
            state.pendingExitSnapshot = null
            return
        }
        state.pendingExitSnapshot = null

        val fromP = startProgress.coerceIn(0.04f, 1f)
        state.activeTransitionStyle = style
        state.chatExitProgress = fromP

        val w = decor.width.takeIf { it > 0 } ?: decor.resources.displayMetrics.widthPixels
        val h = decor.height.takeIf { it > 0 } ?: decor.resources.displayMetrics.heightPixels
        val targetRect = state.lastTappedCardRect ?: Rect(
            (w * 0.06f).toInt(),
            (h * 0.36f).toInt(),
            (w * 0.94f).toInt(),
            (h * 0.46f).toInt()
        )
        val targetRad = state.lastTappedCardRadiusPx.takeIf { it > 0f } ?: (22f * dp)

        state.chatExitAnimator?.cancel()
        state.chatExitAnimator = null
        val overlay = ensurePersistentExitMaskView(decor, state)
        if (overlay.width != w || overlay.height != h) {
            overlay.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            )
            overlay.layout(0, 0, w, h)
        }
        overlay.bind(bmp, style, targetRect, targetRad, initialProgress = fromP)
        state.chatExitOverlayRef = WeakReference(overlay)

        ensureHomeChainVisible(decor, chatHost, state.nativeTabRef.get(), state)
        GlobalBgHomeChromeEngine.syncFloatingNavBar(decor, GlobalBgWallpaperStore.isEffectiveDark(decor.context), GlobalBgWallpaperStore.isDarkCardTheme())

        var chatHostHidden = false
        val scaledBaseExitMs = GlobalBgFeature.lastConfig?.scaleChatTransitionDuration(640L) ?: 640L
        val minExitMs = (scaledBaseExitMs * 0.28f).toLong().coerceIn(50L, 180L)
        val durMs = (scaledBaseExitMs * fromP).toLong().coerceIn(minExitMs, scaledBaseExitMs.coerceAtLeast(minExitMs))
        val smoothLinear = PathInterpolator(0.25f, 0.10f, 0.25f, 0.98f)
        val hostRef = WeakReference(chatHost)
        val decRef = WeakReference(decor)
        val anim = ValueAnimator.ofFloat(fromP, 0f).apply {
            duration = durMs
            interpolator = smoothLinear
            addUpdateListener { va ->
                val p = va.animatedValue as Float
                state.chatExitProgress = p
                if (!chatHostHidden && p < fromP - 0.001f) {
                    chatHostHidden = true
                    hostRef.get()?.let { hView ->
                        if (hView.visibility == View.VISIBLE) {
                            hView.clipBounds = Rect(0, 0, 0, 0)
                            hView.alpha = 0f
                        }
                    }
                }
                decRef.get()?.let { d ->
                    ensureHomeChainVisible(d, hostRef.get(), state.nativeTabRef.get(), state)
                    keepHomeChromeVisible(state)
                }
                overlay.setProgress(p)
            }
            addListener(object : AnimatorListenerAdapter() {
                private fun cleanup(animation: Animator) {
                    if (state.chatExitAnimator === animation) {
                        state.chatExitAnimator = null
                        state.chatExitProgress = 0f
                    }
                    if (state.chatExitOverlayRef.get() === overlay) {
                        state.chatExitOverlayRef = WeakReference(null)
                        overlay.clearAndHide(keepInDisplayList = false)
                    }
                    hostRef.get()?.let { hView ->
                        resetChatHostMask(hView)
                    }
                    decRef.get()?.let { d ->
                        ensureHomeChainVisible(d, hostRef.get(), state.nativeTabRef.get(), state)
                        GlobalBgHomeChromeEngine.syncFloatingNavBar(d, GlobalBgWallpaperStore.isEffectiveDark(d.context), GlobalBgWallpaperStore.isDarkCardTheme())
                    }
                }
                override fun onAnimationEnd(animation: Animator) = cleanup(animation)
                override fun onAnimationCancel(animation: Animator) = cleanup(animation)
            })
        }
        state.chatExitAnimator = anim
        anim.start()
    }

    private fun containsSpeechInputLayout(v: View, depth: Int = 0): Boolean {
        if (depth > 8) return false
        if (v.javaClass.name.endsWith("SpeechInputLayout")) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (containsSpeechInputLayout(c, depth + 1)) return true
            }
        }
        return false
    }

    private fun suppressSpeechInputWhiteRing(decor: ViewGroup, speechOverlayHost: ViewGroup, scheme: MaterialMonetScheme?) {
        for (i in 0 until speechOverlayHost.childCount) {
            val child = speechOverlayHost.getChildAt(i) ?: continue
            val cn = child.javaClass.name

            if (cn.endsWith("RoundedCornerFrameLayout") || (!containsSpeechInputLayout(child) && child !is TextView && child !is ImageView)) {
                GlobalBgViewStylist.hidePureBackdropView(child)
                GlobalBgFeature.registerBarForDecor(decor, child, GlobalBgFeature.BAR_KIND_HIDDEN)
                GlobalBgViewStylist.setSentinelBg(child, Color.TRANSPARENT)
                if (child is ViewGroup) {
                    for (j in 0 until child.childCount) {
                        val gc = child.getChildAt(j) ?: continue
                        GlobalBgViewStylist.hidePureBackdropView(gc)
                        GlobalBgFeature.registerBarForDecor(decor, gc, GlobalBgFeature.BAR_KIND_HIDDEN)
                        GlobalBgViewStylist.setSentinelBg(gc, Color.TRANSPARENT)
                    }
                }
            } else {
                clearSpeechButtonContainer(decor, child, scheme)
            }
        }
    }

    private fun clearSpeechButtonContainer(decor: ViewGroup, node: View, scheme: MaterialMonetScheme?, depth: Int = 0) {
        if (depth > 8) return
        if (node is ImageView) {
            if (node.background != null && node.background !is TransparentSentinelDrawable) {
                GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
            }
            if (scheme != null && (node.javaClass.name.endsWith("WeImageView") || node.javaClass.name.endsWith("WeImageButton") || node is android.widget.ImageButton)) {
                node.setTag(GlobalBgFeature.TAG_KEY_ICON_TINTED, true)
                GlobalBgFeature.modifiedViews.add(node)
                GlobalBgViewStylist.tintIconView(node, scheme.onSurfaceVariant)
            }
            return
        }
        if (node is TextView) {
            if (node.background != null && node.background !is TransparentSentinelDrawable &&
                GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)
            ) {
                GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
            }
            if (scheme != null) {
                val targetTxt = scheme.onSurface
                val targetHint = scheme.onSurfaceVariant
                if (node.currentTextColor != targetTxt) {
                    GlobalBgViewStylist.saveOriginalTextColorOnce(node, node.currentTextColor)
                    node.setTextColor(targetTxt)
                }
                node.setHintTextColor(targetHint)
            }
            return
        }
        if (node is ViewGroup) {
            if (node.background != null && node.background !is TransparentSentinelDrawable) {
                GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
            }
            for (i in 0 until node.childCount) {
                val c = node.getChildAt(i) ?: continue
                clearSpeechButtonContainer(decor, c, scheme, depth + 1)
            }
        } else if (node.background != null && node.background !is TransparentSentinelDrawable) {
            GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
            GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
        }
    }

    private fun isGreenSendButton(btn: Button): Boolean {
        val txt = btn.text?.toString()?.trim().orEmpty()
        if (txt == "发送" || txt.equals("Send", ignoreCase = true)) return true
        val bg = btn.background
        val col = when (bg) {
            is ColorDrawable -> bg.color
            is GradientDrawable -> GlobalBgViewStylist.extractGradientColor(bg)
            else -> null
        }
        if (col != null) {
            val r = Color.red(col)
            val g = Color.green(col)
            val b = Color.blue(col)
            if (g >= 130 && g > r + 35 && g > b + 35) return true
        }
        return false
    }

    private fun tryApplySdkIconToImageView(iv: ImageView, iconKey: String, sizePx: Int, tintColor: Int): Boolean {
        val resolved: Bitmap? = try {
            DxHostBaseSdk.resolveIcon(iconKey, sizePx.coerceIn(16, 128), tintColor)
        } catch (_: Throwable) {
            null
        }
        if (resolved == null || resolved.isRecycled) {
            if (iv.getTag(GlobalBgFeature.TAG_KEY_SDK_ICON_APPLIED) != null) {
                val orig = iv.getTag(GlobalBgFeature.TAG_KEY_ORIG_DRAWABLE)
                if (orig != null) {
                    iv.setImageDrawable(if (orig === NullBgSentinel) null else orig as? Drawable)
                    iv.setTag(GlobalBgFeature.TAG_KEY_ORIG_DRAWABLE, null)
                }
                iv.setTag(GlobalBgFeature.TAG_KEY_SDK_ICON_APPLIED, null)
            }
            return false
        }
        val sig = iconKey.hashCode() xor System.identityHashCode(resolved)
        if (iv.getTag(GlobalBgFeature.TAG_KEY_SDK_ICON_APPLIED) == sig) return true
        if (iv.getTag(GlobalBgFeature.TAG_KEY_ORIG_DRAWABLE) == null) {
            iv.setTag(GlobalBgFeature.TAG_KEY_ORIG_DRAWABLE, iv.drawable ?: NullBgSentinel)
            GlobalBgFeature.modifiedViews.add(iv)
        }
        iv.clearColorFilter()
        iv.setImageBitmap(resolved)
        iv.setTag(GlobalBgFeature.TAG_KEY_SDK_ICON_APPLIED, sig)
        return true
    }

    private fun resolveChatFooterButtonIconKey(btn: ImageView, footer: View, inputPillTarget: ViewGroup?): String? {
        val desc = btn.contentDescription?.toString()?.trim().orEmpty()
        val descLower = desc.lowercase(java.util.Locale.US)
        val resName = GlobalBgViewStylist.resolveCachedResEntryName(btn)
        return when {
            desc.contains("发送") || descLower.contains("send") || resName.contains("send") -> "chat_input_send"
            desc.contains("键盘") || descLower.contains("keyboard") || resName.contains("keyboard") -> "chat_input_keyboard"
            desc.contains("语音") || desc.contains("说话") || descLower.contains("voice") || resName.contains("voice") || resName.contains("mode") -> "chat_input_voice"
            desc.contains("表情") || descLower.contains("emoji") || descLower.contains("smiley") || resName.contains("smiley") || resName.contains("emoji") -> "chat_input_emoji"
            desc.contains("更多") || desc.contains("附件") || descLower.contains("more") || descLower.contains("attach") || descLower.contains("plus") || resName.contains("attach") || resName.contains("plus") -> "chat_input_plus"
            else -> {
                val fw = footer.width
                if (fw > 0) {
                    val bLoc = IntArray(2)
                    val fLoc = IntArray(2)
                    btn.getLocationInWindow(bLoc)
                    footer.getLocationInWindow(fLoc)
                    val relCx = (bLoc[0] - fLoc[0]) + btn.width * 0.5f
                    when {
                        relCx < fw * 0.25f -> "chat_input_voice"
                        relCx > fw * 0.85f -> "chat_input_plus"
                        relCx > fw * 0.65f -> "chat_input_emoji"
                        else -> null
                    }
                } else null
            }
        }
    }

    private fun clearChatFooterCustomInHost(decor: ViewGroup, root: ViewGroup, isNight: Boolean, dp: Float) {
        fun findAndClear(v: View, depth: Int) {
            if (depth > 8 || v.visibility != View.VISIBLE) return
            if (v.javaClass.name.endsWith("ChatFooterCustom")) {
                clearChatFooterCustom(decor, v as ViewGroup, isNight, dp)
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    findAndClear(c, depth + 1)
                }
            }
        }
        findAndClear(root, 0)
    }

    private fun clearChatFooterCustom(decor: ViewGroup, customFooter: ViewGroup, isNight: Boolean, dp: Float) {
        fun walk(node: View, depth: Int) {
            if (depth > 8) return
            if (node is TextView) {
                if (GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                }
                if (!GlobalBgViewStylist.isBadgeOrPillText(node, dp)) {
                    GlobalBgViewStylist.enhanceTextContrast(node, isNight)
                }
                return
            }
            if (node is ImageView) {

                if (node.width > (4f * dp).toInt() && node.background != null &&
                    node.background !is TransparentSentinelDrawable
                ) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                }
                return
            }
            if (node is ViewGroup) {
                if (node.background !is TransparentSentinelDrawable) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                }
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            }
        }
        walk(customFooter, 0)
    }

    internal fun clearChatFooterInputRow(decor: ViewGroup, footer: View, isNight: Boolean, dp: Float) {
        val scheme = GlobalBgWallpaperStore.currentMonetIfSolid(footer.context)
        val textColor = scheme?.onSurface ?: if (isNight) 0xFFF3F4F6.toInt() else Color.BLACK
        val hintColor = scheme?.onSurfaceVariant ?: if (isNight) 0x99FFFFFF.toInt() else 0x88222222.toInt()
        val useCapsuleDock = GlobalBgFeature.cachedChatCapsuleChrome && scheme != null && !GlobalBgFeature.isV2SlotDisabled("chat_bottom_dock")
        val inputPillTarget: ViewGroup? = if (useCapsuleDock && footer is ViewGroup) {
            findChatFooterInputBoxTarget(footer, dp)
        } else {
            null
        }
        if (inputPillTarget != null && scheme != null) {
            val uiScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f)
            applyChatCapsulePillBg(inputPillTarget, scheme, dp, cornerRadiusDp = (18f * uiScale).coerceIn(13f, 24f), padXDp = 0f, padYDp = 0f)
            if (!inputPillTarget.clipToPadding) {
                inputPillTarget.clipToPadding = true
            }
        }
        val footerActionBtns = ArrayList<View>(4)
        fun isInsideInputPill(v: View): Boolean {
            val pill = inputPillTarget ?: return false
            var cur: View? = v
            var hops = 0
            while (cur != null && hops++ < 8) {
                if (cur === pill) return true
                cur = cur.parent as? View
            }
            return false
        }
        fun walk(node: View, depth: Int) {
            if (depth > 14) return
            val name = node.javaClass.name

            if (name.endsWith("ChatFooterBottom") || name.endsWith("SmileyPanelImpl") || name.endsWith("AppPanel")) {
                return
            }

            if (node is FrameLayout && node.childCount >= 2 && containsSpeechInputLayout(node)) {
                var hasMaskChild = false
                for (i in 0 until node.childCount) {
                    val ch = node.getChildAt(i)
                    if (ch != null && ch.javaClass.name.endsWith("RoundedCornerFrameLayout")) {
                        hasMaskChild = true
                        break
                    }
                }
                if (hasMaskChild) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                    suppressSpeechInputWhiteRing(decor, node, scheme)
                    return
                }
            }

            if (node is Button && node !is EditText) {
                if (isGreenSendButton(node)) {
                    return
                }
                if (useCapsuleDock && scheme != null) {
                    if (isInsideInputPill(node)) {
                        GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                        GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                    } else {
                        val uiScaleBtn = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f)
                        applyChatCapsulePillBg(node, scheme, dp, cornerRadiusDp = (18f * uiScaleBtn).coerceIn(13f, 24f), padXDp = 0f, padYDp = 0f)
                    }
                } else if (GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                }
                if (node.currentTextColor != textColor) {
                    GlobalBgViewStylist.saveOriginalTextColorOnce(node, node.currentTextColor)
                    node.setTextColor(textColor)
                }
                node.setHintTextColor(hintColor)
                return
            }
            if (node is EditText) {
                if (useCapsuleDock) {

                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                    val etOrigPad = (node.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
                        node.paddingLeft, node.paddingTop, node.paddingRight, node.paddingBottom
                    ).also {
                        node.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
                        GlobalBgFeature.modifiedViews.add(node)
                    }
                    val uiScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f)
                    val wantEtL = max(etOrigPad[0], (14f * dp * uiScale).toInt())
                    val wantEtR = max(etOrigPad[2], (14f * dp * uiScale).toInt())
                    val wantEtT = max(etOrigPad[1], (6f * dp * uiScale).toInt())
                    val wantEtB = max(etOrigPad[3], (6f * dp * uiScale).toInt())
                    if (node.paddingLeft != wantEtL || node.paddingRight != wantEtR ||
                        node.paddingTop != wantEtT || node.paddingBottom != wantEtB
                    ) {
                        node.setPadding(wantEtL, wantEtT, wantEtR, wantEtB)
                    }
                    if (node.maxLines > 4 || node.maxLines <= 0) {
                        node.maxLines = 4
                    }
                } else if (scheme != null) {
                    val curBg = node.background
                    if (curBg is MaterialListCardDrawable) {
                        if (curBg.updateColor(scheme.cardSurface)) node.invalidate()
                    } else {
                        if (node.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
                            node.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, curBg ?: NullBgSentinel)
                            GlobalBgFeature.modifiedViews.add(node)
                        }
                        node.background = MaterialListCardDrawable(
                            fillColor = scheme.cardSurface,
                            dp = dp,
                            sideMarginRatio = 0f,
                            padYDp = 2f,
                            radiusDp = 20f
                        )
                    }
                } else {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                }
                if (node.currentTextColor != textColor) {
                    GlobalBgViewStylist.saveOriginalTextColorOnce(node, node.currentTextColor)
                    node.setTextColor(textColor)
                }
                node.setHintTextColor(hintColor)
                ChatInputEffectsEngine.attachIfChatInput(node)
                return
            }
            if (node is TextView) {
                if (GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                }
                if (!GlobalBgViewStylist.isBadgeOrPillText(node, dp)) {
                    GlobalBgViewStylist.enhanceTextContrast(node, isNight)
                }
                return
            }
            if (node is ImageView) {
                val isFooterActionBtn = useCapsuleDock && scheme != null &&
                    !isInsideInputPill(node) &&
                    (node is android.widget.ImageButton || name.endsWith("WeImageButton")) &&
                    node.visibility == View.VISIBLE &&
                    node.width in (20 * dp).toInt()..(52 * dp).toInt() &&
                    node.height in (20 * dp).toInt()..(52 * dp).toInt()
                if (isFooterActionBtn) {

                    if (node.background !is TransparentSentinelDrawable) {
                        GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    }
                    footerActionBtns.add(node)
                    val iconKey = resolveChatFooterButtonIconKey(node, footer, inputPillTarget)
                    val iconPx = (24f * dp * GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f)).toInt()
                    if (iconKey == null || !tryApplySdkIconToImageView(node, iconKey, iconPx, scheme!!.onSurface)) {
                        node.setTag(GlobalBgFeature.TAG_KEY_ICON_TINTED, true)
                        GlobalBgFeature.modifiedViews.add(node)
                        GlobalBgViewStylist.tintIconView(node, scheme!!.onSurface)
                    }
                    return
                }

                if (node.background != null && GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                }
                if (useCapsuleDock && scheme != null && (name.endsWith("WeImageView") || name.endsWith("WeImageButton")) &&
                    node.width in 1..(44 * dp).toInt() && node.height in 1..(44 * dp).toInt()
                ) {
                    node.setTag(GlobalBgFeature.TAG_KEY_ICON_TINTED, true)
                    GlobalBgFeature.modifiedViews.add(node)
                    GlobalBgViewStylist.tintIconView(node, scheme.onSurface)
                }
                return
            }
            if (node is ViewGroup) {
                if (node !== inputPillTarget && node !== footer) {
                    val bg = node.background
                    if (bg !is TransparentSentinelDrawable) {
                        GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                        GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                    }
                }
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            } else {

                if (node.height > (4 * dp).toInt() && GlobalBgViewStylist.isNeutralDrawable(node.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(node, Color.TRANSPARENT)
                    GlobalBgFeature.registerBarForDecor(decor, node, GlobalBgFeature.BAR_KIND_TRANSPARENT)
                } else if (node.height <= (2 * dp).toInt() && node.width > (120 * dp).toInt()) {
                    val lineCol = if (useCapsuleDock) Color.TRANSPARENT else if (isNight) 0x26FFFFFF else 0x1F000000
                    GlobalBgViewStylist.setSentinelBg(node, lineCol)
                }
            }
        }
        walk(footer, 0)
        if (footer is ViewGroup) {
            if (useCapsuleDock && scheme != null && footerActionBtns.isNotEmpty()) {
                val (fillCol, strokeCol, strokeDp) = resolveChatCapsuleColors(scheme)
                val curFbg = footer.background
                if (curFbg is ChatFooterBtnCircleDrawable) {
                    curFbg.updateTargets(footerActionBtns, inputPillTarget, fillCol, strokeCol, strokeDp)
                    footer.invalidate()
                } else {
                    if (footer.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
                        footer.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, curFbg ?: NullBgSentinel)
                        GlobalBgFeature.modifiedViews.add(footer)
                    }
                    footer.background = ChatFooterBtnCircleDrawable(
                        footer, footerActionBtns, inputPillTarget, fillCol, strokeCol, dp
                    )
                }
            } else if (footer.background !is TransparentSentinelDrawable) {
                GlobalBgViewStylist.setSentinelBg(footer, Color.TRANSPARENT)
                GlobalBgFeature.registerBarForDecor(decor, footer, GlobalBgFeature.BAR_KIND_TRANSPARENT)
            }
        }
    }

    internal fun isChatActionBar(actionBar: View): Boolean {
        val actName = GlobalBgHomeChromeEngine.unwrapActivity(actionBar.context)?.javaClass?.simpleName.orEmpty()
        if (actName.contains("ChattingUI")) return true
        var p = actionBar.parent
        var hops = 0
        while (p is View && hops++ < 12) {
            if (p.javaClass.name.endsWith("TestTimeForChatting")) return true
            p = p.parent
        }
        return false
    }

    private fun resolveChatCapsuleColors(scheme: MaterialMonetScheme): Triple<Int, Int, Float> {
        val opPct = GlobalBgFeature.cachedChatCapsuleOpacityPct.coerceIn(0, 100)
        val fillAlpha = (opPct * 255 / 100).coerceIn(0, 255)
        val fillCol = (fillAlpha shl 24) or (scheme.cardSurface and 0x00FFFFFF)
        val strokeLvl = (GlobalBgFeature.lastConfig?.getBannerCapsuleStrokeLevel() ?: 2).coerceIn(0, 3)
        val (strokeDp, strokeAlpha) = when (strokeLvl) {
            0 -> 0f to 0
            1 -> 0.55f to (if (scheme.isDark) 0x48 else 0x62)
            3 -> 1.4f to (if (scheme.isDark) 0xC8 else 0xE6)
            else -> 0.95f to (if (scheme.isDark) 0x8E else 0xBE)
        }
        val strokeCol = (strokeAlpha shl 24) or (scheme.outlineVariant and 0x00FFFFFF)
        return Triple(fillCol, strokeCol, strokeDp)
    }

    private fun applyChatCapsulePillBg(
        target: View,
        scheme: MaterialMonetScheme,
        dp: Float,
        cornerRadiusDp: Float,
        padXDp: Float = 0f,
        padYDp: Float = 0f
    ) {
        val (fillCol, strokeCol, strokeDp) = resolveChatCapsuleColors(scheme)
        val cur = target.background
        if (cur is ChatCapsulePillDrawable) {
            if (cur.updateColors(fillCol, strokeCol, strokeDp)) target.invalidate()
        } else {
            if (target.getTag(GlobalBgFeature.TAG_KEY_ORIG_BG) == null) {
                target.setTag(GlobalBgFeature.TAG_KEY_ORIG_BG, cur ?: NullBgSentinel)
                GlobalBgFeature.modifiedViews.add(target)
            }
            target.background = ChatCapsulePillDrawable(fillCol, strokeCol, dp, cornerRadiusDp, padXDp, padYDp)
        }
    }

    private fun isShortUnreadBadgeOnly(v: View, depth: Int = 0): Boolean {
        var foundAny = false
        var allBadges = true
        fun scan(node: View, d: Int) {
            if (!allBadges || d > 4 || node.visibility != View.VISIBLE) return
            if (node is TextView) {
                val t = node.text?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) {
                    foundAny = true
                    val badgeLike = t.length <= 5 && t.all { it.isDigit() || it == '+' || it == '(' || it == ')' || it == '·' }
                    if (!badgeLike) allBadges = false
                }
                return
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    scan(node.getChildAt(i) ?: continue, d + 1)
                }
            }
        }
        scan(v, depth)
        return foundAny && allBadges
    }

    private fun totalVisibleTextLength(v: View, depth: Int = 0): Int {
        if (depth > 5 || v.visibility != View.VISIBLE) return 0
        if (v is TextView) return v.text?.toString()?.trim()?.length ?: 0
        if (v.javaClass.name.endsWith("NoMeasuredTextView") || v.javaClass.name.contains("Neat7extView") || v.javaClass.name.endsWith("NeatTextView")) {
            return try {
                val m = v.javaClass.getMethod("getText")
                (m.invoke(v)?.toString()?.trim()?.length ?: 0).coerceAtLeast(1)
            } catch (_: Throwable) {
                1
            }
        }
        var sum = 0
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                sum += totalVisibleTextLength(v.getChildAt(i) ?: continue, depth + 1)
            }
        }
        return sum
    }

    internal fun styleChatCapsuleActionBar(
        decor: ViewGroup,
        bar: ViewGroup,
        scheme: MaterialMonetScheme,
        isNight: Boolean,
        dp: Float
    ) {
        GlobalBgViewStylist.clearBarInnerTree(decor, bar, isNight, dp, depth = 0, iconTintColor = scheme.onSurface)

        var row: ViewGroup? = null
        fun findRow(vg: ViewGroup, depth: Int) {
            if (row != null || depth > 6) return
            var visChildren = 0
            var hasText = false
            var singleWideContainer: ViewGroup? = null
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                if (c.visibility != View.VISIBLE || c.width <= 0) continue
                visChildren++
                if (GlobalBgViewStylist.hasNonEmptyTextView(c, depth = 0)) hasText = true
                if (c is ViewGroup && vg.width > 0 && c.width >= (vg.width * 0.90f).toInt()) {
                    singleWideContainer = c
                }
            }
            if (visChildren == 1 && singleWideContainer != null) {
                findRow(singleWideContainer, depth + 1)
                if (row != null) return
            }
            if (visChildren >= 2 && hasText && vg.height in (32 * dp).toInt()..(80 * dp).toInt()) {
                row = vg
                return
            }
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) as? ViewGroup ?: continue
                if (c.visibility == View.VISIBLE) findRow(c, depth + 1)
            }
        }
        findRow(bar, 0)

        val targetRow = row ?: return
        val rowW = targetRow.width
        if (rowW <= 0) return

        val items = ArrayList<View>(6)
        for (i in 0 until targetRow.childCount) {
            val c = targetRow.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE || c.width <= 0 || c.height <= 0) continue

            if (c.width >= (rowW * 0.94f).toInt() && !GlobalBgViewStylist.hasNonEmptyTextView(c, depth = 0) && !GlobalBgViewStylist.hasChildImageView(c)) {
                continue
            }
            items.add(c)
        }
        if (items.isEmpty()) return
        items.sortBy { it.left }

        var leftSlot: View? = null
        var rightSlot: View? = null
        var centerSlot: View? = null

        val first = items.firstOrNull()
        if (first != null && first.left < rowW / 3) {
            val firstHasTxt = GlobalBgViewStylist.hasNonEmptyTextView(first, depth = 0)
            val firstIsBackWithBadge = GlobalBgViewStylist.hasChildImageView(first) && isShortUnreadBadgeOnly(first)
            val anotherHasTitle = items.any { it !== first && GlobalBgViewStylist.hasNonEmptyTextView(it, depth = 0) && it.left < (rowW * 3) / 4 }
            if (!firstHasTxt || firstIsBackWithBadge || anotherHasTitle) {
                leftSlot = first
            }
        }

        val last = items.lastOrNull()
        if (last != null && last !== leftSlot && last.right > (rowW * 2) / 3) {
            val lastHasTxt = GlobalBgViewStylist.hasNonEmptyTextView(last, depth = 0)
            val anotherHasTitle = items.any { it !== leftSlot && it !== last && GlobalBgViewStylist.hasNonEmptyTextView(it, depth = 0) }
            if (!lastHasTxt || (last.width < rowW / 3 && anotherHasTitle)) {
                rightSlot = last
            }
        }

        var bestTitleLen = -1
        for (c in items) {
            if (c === leftSlot || c === rightSlot) continue
            if (GlobalBgViewStylist.hasNonEmptyTextView(c, depth = 0)) {
                val len = totalVisibleTextLength(c)
                if (len > bestTitleLen) {
                    bestTitleLen = len
                    centerSlot = c
                }
            }
        }

        val ls = leftSlot
        if (centerSlot == null && ls is ViewGroup && ls.childCount >= 2) {
            val subVis = ArrayList<View>(ls.childCount)
            for (i in 0 until ls.childCount) {
                val ch = ls.getChildAt(i) ?: continue
                if (ch.visibility == View.VISIBLE && ch.width > 0 && ch.height > 0) subVis.add(ch)
            }
            subVis.sortBy { it.left }
            if (subVis.size >= 2) {
                val backCand = subVis.first()
                val titleCand = subVis.drop(1).maxByOrNull { totalVisibleTextLength(it) }
                if (titleCand != null && GlobalBgViewStylist.hasNonEmptyTextView(titleCand, depth = 0) && !isShortUnreadBadgeOnly(titleCand)) {
                    if (ls.background is ChatCapsulePillDrawable || GlobalBgViewStylist.isNeutralDrawable(ls.background, allowComplex = true)) {
                        GlobalBgViewStylist.setSentinelBg(ls, Color.TRANSPARENT)
                    }
                    leftSlot = backCand
                    centerSlot = titleCand
                }
            }
        }

        val rowOrigPad = (targetRow.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
            targetRow.paddingLeft, targetRow.paddingTop, targetRow.paddingRight, targetRow.paddingBottom
        ).also {
            targetRow.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
            GlobalBgFeature.modifiedViews.add(targetRow)
        }
        val wantRowL = max(rowOrigPad[0], (10f * dp).toInt())
        val wantRowR = max(rowOrigPad[2], (10f * dp).toInt())
        if (targetRow.paddingLeft != wantRowL || targetRow.paddingRight != wantRowR) {
            targetRow.setPadding(wantRowL, rowOrigPad[1], wantRowR, rowOrigPad[3])
        }
        val uiCapScale = GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f)
        val circleMinPx = (44f * dp * uiCapScale).toInt().coerceIn((35f * dp).toInt(), (54f * dp).toInt())

        var leftCapsuleView: View? = null
        leftSlot?.let { lv ->
            val innerIndicator: View? = if (lv is ViewGroup && lv.width > (58f * dp).toInt() && !isShortUnreadBadgeOnly(lv)) {
                var found: View? = null
                for (i in 0 until lv.childCount) {
                    val ch = lv.getChildAt(i) ?: continue
                    if (ch.visibility == View.VISIBLE && ch is ViewGroup && ch.width > 0) {
                        found = ch
                        break
                    }
                }
                found
            } else if (lv is ViewGroup && lv.width > (78f * dp).toInt()) {
                var found: View? = null
                for (i in 0 until lv.childCount) {
                    val ch = lv.getChildAt(i) ?: continue
                    if (ch.visibility == View.VISIBLE && ch is ViewGroup && ch.width > 0 && GlobalBgViewStylist.hasChildImageView(ch)) {
                        found = ch
                        break
                    }
                }
                found
            } else null

            if (innerIndicator != null) {
                if (lv.background is ChatCapsulePillDrawable || GlobalBgViewStylist.isNeutralDrawable(lv.background, allowComplex = true)) {
                    GlobalBgViewStylist.setSentinelBg(lv, Color.TRANSPARENT)
                }
                if (lv is LinearLayout) {
                    lv.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                }
                val hasUnreadTxt = GlobalBgViewStylist.hasNonEmptyTextView(innerIndicator, depth = 0)
                centerActionBarCapsuleIcon(innerIndicator, circleMinPx, hasUnreadTxt, dp, sdkIconKey = "nav_back", sdkIconTint = scheme.onSurface)
                applyChatCapsulePillBg(innerIndicator, scheme, dp, cornerRadiusDp = 22f, padXDp = 2f, padYDp = 4f)
                leftCapsuleView = innerIndicator
            } else {
                val hasUnreadTxt = GlobalBgViewStylist.hasNonEmptyTextView(lv, depth = 0)
                centerActionBarCapsuleIcon(lv, circleMinPx, hasUnreadTxt, dp, sdkIconKey = "nav_back", sdkIconTint = scheme.onSurface)
                applyChatCapsulePillBg(lv, scheme, dp, cornerRadiusDp = 22f, padXDp = 2f, padYDp = 4f)
                leftCapsuleView = lv
            }
        }

        rightSlot?.let { rv ->
            val hasRightTxt = GlobalBgViewStylist.hasNonEmptyTextView(rv, depth = 0)
            centerActionBarCapsuleIcon(rv, circleMinPx, hasRightTxt, dp, sdkIconKey = "nav_more", sdkIconTint = scheme.onSurface)
            applyChatCapsulePillBg(rv, scheme, dp, cornerRadiusDp = 22f, padXDp = 2f, padYDp = 4f)
        }

        centerSlot?.let { cv ->
            val leftCapRightInRow = run {
                val lc = leftCapsuleView ?: leftSlot
                if (lc == null) {
                    (56f * dp).toInt()
                } else {
                    var relLeft = lc.left
                    var p = lc.parent
                    var hops = 0
                    while (p is View && p !== targetRow && hops++ < 4) {
                        relLeft += p.left
                        p = p.parent
                    }
                    val lcW = max(lc.width, lc.measuredWidth).coerceAtLeast(circleMinPx)
                    relLeft + lcW
                }
            }
            val rightCapLeftInRow = run {
                val rc = rightSlot
                if (rc == null) {
                    rowW - (56f * dp).toInt()
                } else {
                    var relLeft = rc.left
                    var p = rc.parent
                    var hops = 0
                    while (p is View && p !== targetRow && hops++ < 4) {
                        relLeft += p.left
                        p = p.parent
                    }
                    relLeft
                }
            }

            val leftEdge = max(leftCapRightInRow, wantRowL + circleMinPx)
            val rightEdge = min(rightCapLeftInRow, rowW - wantRowR - circleMinPx)
            val gapPx = (8f * dp).toInt()
            val safeLeft = (leftEdge + gapPx).coerceAtMost(rowW / 2 - (36f * dp).toInt())
            val safeRight = (rightEdge - gapPx).coerceAtLeast(safeLeft + (72f * dp).toInt())
            val rawAvailW = (safeRight - safeLeft).coerceAtLeast((72f * dp).toInt())

            val cvLp = cv.layoutParams
            val isCenteredHoriz = (cvLp is RelativeLayout.LayoutParams) && (
                cvLp.getRule(RelativeLayout.CENTER_HORIZONTAL) != 0 ||
                    cvLp.getRule(RelativeLayout.CENTER_IN_PARENT) != 0
                )
            val symMaxW = min(rowW / 2 - safeLeft, safeRight - rowW / 2).coerceAtLeast((36f * dp).toInt()) * 2
            val maxCenterW = if (isCenteredHoriz && symMaxW >= (128f * dp).toInt()) {
                min(rawAvailW, symMaxW)
            } else {
                rawAvailW
            }.coerceAtLeast((72f * dp).toInt())
            val minCenterW = min((88f * dp).toInt(), maxCenterW)

            if (cv.minimumWidth != minCenterW) cv.minimumWidth = minCenterW
            if (cv is LinearLayout) cv.gravity = Gravity.CENTER
            if (cv is ViewGroup) {
                cv.clipChildren = true
                cv.clipToPadding = true
            }
            applyChatCapsulePillBg(cv, scheme, dp, cornerRadiusDp = 22f, padXDp = 4f, padYDp = 4f)
            val origPad = (cv.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
                cv.paddingLeft, cv.paddingTop, cv.paddingRight, cv.paddingBottom
            ).also {
                cv.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
                GlobalBgFeature.modifiedViews.add(cv)
            }
            val capPadH = (14f * dp * uiCapScale).toInt().coerceIn((10f * dp).toInt(), (20f * dp).toInt())
            val wantL = max(origPad[0], capPadH)
            val wantR = max(origPad[2], capPadH)
            if (cv.paddingLeft != wantL || cv.paddingRight != wantR) {
                cv.setPadding(wantL, origPad[1], wantR, origPad[3])
            }

            val siblingExtraPx = estimateCenterCapsuleSiblingWidth(cv, dp)
            val maxTextPx = (maxCenterW - wantL - wantR - siblingExtraPx - (6f * dp).toInt())
                .coerceAtLeast((48f * dp).toInt())
            clampChatTitleTexts(cv, maxTextPx)

            if (cvLp != null) {
                val isWeightedLinear = cvLp is LinearLayout.LayoutParams && cvLp.weight > 0f
                val overflows = cv.width > maxCenterW + (2 * dp).toInt() ||
                    cv.measuredWidth > maxCenterW + (2 * dp).toInt() ||
                    cvLp.width == ViewGroup.LayoutParams.MATCH_PARENT
                if (overflows && !isWeightedLinear) {
                    if (cvLp.width != maxCenterW) {
                        cvLp.width = maxCenterW
                        cv.layoutParams = cvLp
                    }
                } else if (!isWeightedLinear && cvLp.width > maxCenterW) {
                    cvLp.width = maxCenterW
                    cv.layoutParams = cvLp
                } else if (!isWeightedLinear && cvLp.width > 0 && cv.width <= maxCenterW && totalVisibleTextLength(cv) <= 6) {
                    cvLp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                    cv.layoutParams = cvLp
                }
            }

            val wantShiftX = if (isCenteredHoriz && symMaxW < (128f * dp).toInt()) {
                (((safeLeft + safeRight) * 0.5f) - (rowW * 0.5f)).coerceIn(-28f * dp, 28f * dp)
            } else {
                0f
            }
            if (kotlin.math.abs(cv.translationX - wantShiftX) > 0.5f) {
                cv.translationX = wantShiftX
            }
        }
    }

    private fun centerActionBarCapsuleIcon(
        container: View,
        circlePx: Int,
        hasText: Boolean,
        dp: Float,
        sdkIconKey: String? = null,
        sdkIconTint: Int? = null
    ) {
        val iconPx = (21f * dp * GlobalBgFeature.cachedUiScaleFactor.coerceIn(0.80f, 1.25f))
            .toInt()
            .coerceIn((17f * dp).toInt(), (circlePx - (12f * dp).toInt()).coerceAtLeast((17f * dp).toInt()))

        fun sanitizeIconView(v: View, depth: Int, centeredSingleIcon: Boolean) {
            if (depth > 4 || v.visibility != View.VISIBLE) return
            if (v is ImageView) {
                if (sdkIconKey != null && sdkIconTint != null) {
                    if (!tryApplySdkIconToImageView(v, sdkIconKey, iconPx, sdkIconTint)) {
                        v.setTag(GlobalBgFeature.TAG_KEY_ICON_TINTED, true)
                        GlobalBgFeature.modifiedViews.add(v)
                        GlobalBgViewStylist.tintIconView(v, sdkIconTint)
                    }
                }
                if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) == null) {
                    v.setTag(
                        GlobalBgFeature.TAG_KEY_ORIG_PADDING,
                        intArrayOf(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom)
                    )
                    GlobalBgFeature.modifiedViews.add(v)
                }

                if (v.paddingLeft != 0 || v.paddingTop != 0 || v.paddingRight != 0 || v.paddingBottom != 0) {
                    v.setPadding(0, 0, 0, 0)
                }
                if (v.minimumWidth > iconPx) v.minimumWidth = 0
                if (v.minimumHeight > iconPx) v.minimumHeight = 0

                val ivLp = v.layoutParams
                if (ivLp != null) {
                    if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_SIZE) == null) {
                        val mlp = ivLp as? ViewGroup.MarginLayoutParams
                        v.setTag(
                            GlobalBgFeature.TAG_KEY_ORIG_SIZE,
                            intArrayOf(ivLp.width, ivLp.height, mlp?.leftMargin ?: 0, mlp?.rightMargin ?: 0)
                        )
                        GlobalBgFeature.modifiedViews.add(v)
                    }
                    var lpChanged = false
                    if (ivLp.width != iconPx || ivLp.height != iconPx) {
                        ivLp.width = iconPx
                        ivLp.height = iconPx
                        lpChanged = true
                    }
                    if (ivLp is ViewGroup.MarginLayoutParams) {
                        val wantL = 0
                        val wantR = if (centeredSingleIcon) 0 else (3f * dp).toInt()
                        if (ivLp.leftMargin != wantL || ivLp.rightMargin != wantR || ivLp.topMargin != 0 || ivLp.bottomMargin != 0) {
                            ivLp.leftMargin = wantL
                            ivLp.rightMargin = wantR
                            ivLp.topMargin = 0
                            ivLp.bottomMargin = 0
                            lpChanged = true
                        }
                    }
                    if (centeredSingleIcon) {
                        if (ivLp is LinearLayout.LayoutParams && ivLp.gravity != Gravity.CENTER) {
                            ivLp.gravity = Gravity.CENTER
                            lpChanged = true
                        } else if (ivLp is FrameLayout.LayoutParams && ivLp.gravity != Gravity.CENTER) {
                            ivLp.gravity = Gravity.CENTER
                            lpChanged = true
                        } else if (ivLp is RelativeLayout.LayoutParams &&
                            ivLp.getRule(RelativeLayout.CENTER_IN_PARENT) == 0
                        ) {
                            ivLp.addRule(RelativeLayout.CENTER_IN_PARENT, RelativeLayout.TRUE)
                            lpChanged = true
                        }
                    } else {
                        if (ivLp is LinearLayout.LayoutParams && ivLp.gravity != Gravity.CENTER_VERTICAL) {
                            ivLp.gravity = Gravity.CENTER_VERTICAL
                            lpChanged = true
                        } else if (ivLp is FrameLayout.LayoutParams && ivLp.gravity != (Gravity.START or Gravity.CENTER_VERTICAL)) {
                            ivLp.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                            lpChanged = true
                        }
                    }
                    if (lpChanged) {
                        v.layoutParams = ivLp
                    }
                }
                if (v.scaleType != ImageView.ScaleType.FIT_CENTER) {
                    v.scaleType = ImageView.ScaleType.FIT_CENTER
                }
                return
            }
            if (v is ViewGroup) {
                if (centeredSingleIcon) {
                    if (v is LinearLayout) v.gravity = Gravity.CENTER
                    if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) == null) {
                        v.setTag(
                            GlobalBgFeature.TAG_KEY_ORIG_PADDING,
                            intArrayOf(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom)
                        )
                        GlobalBgFeature.modifiedViews.add(v)
                    }
                    if (v.paddingLeft != 0 || v.paddingRight != 0) {
                        v.setPadding(0, v.paddingTop, 0, v.paddingBottom)
                    }
                }
                for (i in 0 until v.childCount) {
                    sanitizeIconView(v.getChildAt(i) ?: continue, depth + 1, centeredSingleIcon)
                }
            }
        }

        if (container.minimumWidth < circlePx) container.minimumWidth = circlePx
        val clp = container.layoutParams
        if (!hasText) {
            if (clp != null && clp.width != circlePx) {
                if (container.getTag(GlobalBgFeature.TAG_KEY_ORIG_SIZE) == null) {
                    val mlp = clp as? ViewGroup.MarginLayoutParams
                    container.setTag(
                        GlobalBgFeature.TAG_KEY_ORIG_SIZE,
                        intArrayOf(clp.width, clp.height, mlp?.leftMargin ?: 0, mlp?.rightMargin ?: 0)
                    )
                    GlobalBgFeature.modifiedViews.add(container)
                }
                clp.width = circlePx
                container.layoutParams = clp
            }
            if (container is LinearLayout) container.gravity = Gravity.CENTER
            val origPad = (container.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
                container.paddingLeft, container.paddingTop, container.paddingRight, container.paddingBottom
            ).also {
                container.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
                GlobalBgFeature.modifiedViews.add(container)
            }
            if (container.paddingLeft != 0 || container.paddingRight != 0) {
                container.setPadding(0, origPad[1], 0, origPad[3])
            }
            sanitizeIconView(container, 0, centeredSingleIcon = true)
        } else {

            if (clp != null && clp.width > 0 && clp.width <= circlePx + (2 * dp).toInt()) {
                clp.width = ViewGroup.LayoutParams.WRAP_CONTENT
                container.layoutParams = clp
            }
            if (container is LinearLayout) container.gravity = Gravity.CENTER
            val origPad = (container.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
                container.paddingLeft, container.paddingTop, container.paddingRight, container.paddingBottom
            ).also {
                container.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
                GlobalBgFeature.modifiedViews.add(container)
            }
            val wantL = (10f * dp).toInt()
            val wantR = (12f * dp).toInt()
            if (container.paddingLeft != wantL || container.paddingRight != wantR) {
                container.setPadding(wantL, origPad[1], wantR, origPad[3])
            }
            sanitizeIconView(container, 0, centeredSingleIcon = false)
        }
    }

    private fun estimateCenterCapsuleSiblingWidth(cv: View, dp: Float): Int {
        if (cv !is ViewGroup) return 0
        var primaryTitle: View? = null
        var primaryScore = -1
        fun findTitle(v: View, depth: Int) {
            if (depth > 5 || v.visibility != View.VISIBLE) return
            val cn = v.javaClass.name
            val isTxt = (v is TextView) || cn.endsWith("NoMeasuredTextView") || cn.contains("Neat7extView") || cn.endsWith("NeatTextView")
            if (isTxt) {
                val txtLen = totalVisibleTextLength(v)
                val score = txtLen * 1000 + max(v.width, v.measuredWidth)
                if (score > primaryScore) {
                    primaryScore = score
                    primaryTitle = v
                }
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    findTitle(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }
        findTitle(cv, 0)
        val title = primaryTitle ?: return 0
        var extra = 0
        var curChild: View = title
        var curParent = title.parent as? ViewGroup
        var hops = 0
        while (curParent != null && hops++ < 4) {
            for (i in 0 until curParent.childCount) {
                val c = curParent.getChildAt(i) ?: continue
                if (c === curChild || c.visibility != View.VISIBLE) continue
                val cw = max(c.width, c.measuredWidth).coerceAtMost((64f * dp).toInt())
                val lp = c.layoutParams as? ViewGroup.MarginLayoutParams
                extra += cw + (lp?.leftMargin ?: 0) + (lp?.rightMargin ?: 0)
            }
            if (curParent === cv) break
            curChild = curParent
            curParent = curParent.parent as? ViewGroup
        }
        return extra.coerceAtMost((96f * dp).toInt())
    }

    private fun shiftChatTopOverlaysBelowCapsules(
        rootLayout: ViewGroup,
        actionBar: View,
        bodyContainer: ViewGroup,
        chatList: ViewGroup?,
        chatFooter: View?,
        wantPeek: Boolean,
        dp: Float
    ) {
        if (actionBar.visibility != View.VISIBLE || actionBar.height <= 0) return
        val abLoc = IntArray(2)
        actionBar.getLocationInWindow(abLoc)
        val headerTopWinY = abLoc[1]
        val headerBottomWinY = headerTopWinY + actionBar.height
        if (headerBottomWinY <= 0) return

        val clearancePx = (8f * dp)
        val targetTopWinY = headerBottomWinY + clearancePx
        val overlapThresholdY = if (wantPeek) headerBottomWinY + (10f * dp) else headerBottomWinY - (1f * dp)

        val chatListAncestors = HashSet<View>(8)
        var anc: android.view.ViewParent? = chatList?.parent
        var ahops = 0
        while (anc is View && ahops++ < 10) {
            chatListAncestors.add(anc)
            if (anc === rootLayout) break
            anc = anc.parent
        }

        val tmpLoc = IntArray(2)

        fun hasKnownChatTopOverlaySignal(v: View): Boolean {
            val cn = v.javaClass.name
            if (cn.contains("Unread", ignoreCase = true) ||
                cn.contains("NewMsg", ignoreCase = true) ||
                cn.contains("Jump", ignoreCase = true) ||
                cn.contains("TipsBar", ignoreCase = true) ||
                cn.contains("TopBanner", ignoreCase = true) ||
                cn.contains("TopMsg", ignoreCase = true) ||
                cn.contains("TalkRoom", ignoreCase = true) ||
                cn.contains("MultiTalk", ignoreCase = true) ||
                cn.contains("GroupTodo", ignoreCase = true) ||
                cn.contains("ChattingBanner", ignoreCase = true) ||
                cn.contains("Notice", ignoreCase = true)
            ) {
                return true
            }
            var hit = false
            fun scanText(node: View, d: Int) {
                if (hit || d > 4 || node.visibility != View.VISIBLE) return
                if (node is TextView) {
                    val t = node.text?.toString().orEmpty()
                    if (t.contains("条新消息") ||
                        t.contains("新消息") ||
                        t.contains("有人@我") ||
                        t.contains("@我") ||
                        t.contains("语音通话") ||
                        t.contains("视频通话") ||
                        t.contains("群通话") ||
                        t.contains("群公告") ||
                        t.contains("待办") ||
                        t.contains("置顶")
                    ) {
                        hit = true
                    }
                    return
                }
                if (node is ViewGroup) {
                    for (i in 0 until node.childCount) {
                        scanText(node.getChildAt(i) ?: continue, d + 1)
                    }
                }
            }
            scanText(v, 0)
            return hit
        }

        fun walk(v: View, depth: Int) {
            if (depth > 8 || v.visibility != View.VISIBLE) return
            if (v === actionBar || v === chatList || v === chatFooter || v.tag == GlobalBgFeature.TAG_BG_LAYER) return
            val cn = v.javaClass.name
            if (cn.endsWith("ChatFooter") || cn.endsWith("ChatFooterBottom") ||
                cn.endsWith("SmileyPanelImpl") || cn.endsWith("AppPanel")
            ) {
                return
            }
            if (v in chatListAncestors) {
                if (v is ViewGroup) {
                    for (i in 0 until v.childCount) {
                        walk(v.getChildAt(i) ?: continue, depth + 1)
                    }
                }
                return
            }

            val prevShift = (v.getTag(GlobalBgFeature.TAG_KEY_CHAT_OVERLAY_SHIFT) as? Float) ?: 0f
            val h = v.height
            val w = v.width
            if (w > 0 && h > 0) {
                v.getLocationInWindow(tmpLoc)
                val baseTopWinY = tmpLoc[1] - prevShift
                val isCompactTopOverlay = h in (16f * dp).toInt()..(136f * dp).toInt() &&
                    baseTopWinY >= headerTopWinY - (72f * dp) &&
                    baseTopWinY < overlapThresholdY
                val isNamedOverlay = h in (16f * dp).toInt()..(150f * dp).toInt() &&
                    baseTopWinY >= headerTopWinY - (72f * dp) &&
                    baseTopWinY < targetTopWinY &&
                    hasKnownChatTopOverlaySignal(v)

                if (GlobalBgFeature.cachedChatCapsuleChrome && (isCompactTopOverlay || isNamedOverlay)) {
                    val neededShift = (targetTopWinY - baseTopWinY).coerceIn(0f, 148f * dp)
                    if (neededShift > 0.5f) {
                        if (kotlin.math.abs(neededShift - prevShift) > 0.5f) {
                            v.translationY = (v.translationY - prevShift) + neededShift
                            v.setTag(GlobalBgFeature.TAG_KEY_CHAT_OVERLAY_SHIFT, neededShift)
                            GlobalBgFeature.modifiedViews.add(v)
                        }
                        return
                    }
                }
                if (prevShift > 0.5f) {
                    v.translationY = v.translationY - prevShift
                    v.setTag(GlobalBgFeature.TAG_KEY_CHAT_OVERLAY_SHIFT, null)
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }

        walk(bodyContainer, 0)
    }

    internal fun syncChatTransparentChromePeek(decor: ViewGroup, chatScope: ViewGroup, dp: Float) {

        var chatLayout: ViewGroup? = null
        fun findChatLayout(v: View, depth: Int) {
            if (chatLayout != null || depth > 10) return
            if (v is ViewGroup && v.javaClass.name.endsWith("ChattingUILayout")) {
                chatLayout = v
                return
            }
            if (v is ViewGroup && v.visibility == View.VISIBLE) {
                for (i in 0 until v.childCount) {
                    findChatLayout(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }
        findChatLayout(chatScope, 0)
        val rootLayout = chatLayout ?: return

        var actionBar: View? = null
        var bodyContainer: ViewGroup? = null
        var scrollLayout: ViewGroup? = null
        var chatContent: ViewGroup? = null
        var chatFooter: ViewGroup? = null
        var chatList: ViewGroup? = null

        fun findParts(vg: ViewGroup, depth: Int) {
            if (depth > 10) return
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                val cn = c.javaClass.name
                if (actionBar == null && cn.contains("ActionBarContainer") && c.visibility == View.VISIBLE) {
                    actionBar = c

                    if (bodyContainer == null && i + 1 < vg.childCount) {
                        for (j in i + 1 until vg.childCount) {
                            val sib = vg.getChildAt(j) as? ViewGroup ?: continue
                            if (sib.visibility == View.VISIBLE && sib.height > (160f * dp).toInt()) {
                                bodyContainer = sib
                                break
                            }
                        }
                    }
                } else if (scrollLayout == null && c is ViewGroup && cn.endsWith("ChattingScrollLayout")) {
                    scrollLayout = c
                } else if (chatContent == null && c is ViewGroup && cn.endsWith("ChattingContent")) {
                    chatContent = c
                } else if (chatFooter == null && c is ViewGroup && cn.endsWith("ChatFooter")) {
                    chatFooter = c
                } else if (c is ViewGroup && cn.endsWith("ScrollControlRecyclerView")) {

                    chatList = c
                } else if (chatList == null && c is ViewGroup &&
                    (cn.endsWith("ChattingListView") || (c is ListView && cn.contains("Chat")))
                ) {
                    chatList = c
                }
                if (c is ViewGroup && c.visibility == View.VISIBLE && !cn.endsWith("ChatFooterBottom")) {
                    findParts(c, depth + 1)
                }
            }
        }
        findParts(rootLayout, 0)

        val wantPeek = GlobalBgFeature.cachedChatCapsuleChrome && GlobalBgFeature.cachedChatChromePeek &&
            actionBar != null && bodyContainer != null && chatList != null

        fun setClipUnlock(vg: ViewGroup, unlock: Boolean) {
            if (unlock) {
                if (vg.getTag(GlobalBgFeature.TAG_KEY_ORIG_CLIP_STATE) == null) {
                    vg.setTag(GlobalBgFeature.TAG_KEY_ORIG_CLIP_STATE, booleanArrayOf(vg.clipChildren, vg.clipToPadding))
                    GlobalBgFeature.modifiedViews.add(vg)
                }
                if (vg.clipChildren) vg.clipChildren = false
                if (vg.clipToPadding) vg.clipToPadding = false
            } else {
                val orig = vg.getTag(GlobalBgFeature.TAG_KEY_ORIG_CLIP_STATE) as? BooleanArray
                if (orig != null && orig.size == 2) {
                    vg.clipChildren = orig[0]
                    vg.clipToPadding = orig[1]
                    vg.setTag(GlobalBgFeature.TAG_KEY_ORIG_CLIP_STATE, null)
                }
            }
        }

        fun setBarElevated(v: View, elevate: Boolean) {
            if (elevate) {
                if (v.getTag(GlobalBgFeature.TAG_KEY_ORIG_TRANS_Z) == null) {
                    v.setTag(GlobalBgFeature.TAG_KEY_ORIG_TRANS_Z, floatArrayOf(v.translationZ, v.elevation))
                    GlobalBgFeature.modifiedViews.add(v)
                }
                val wantZ = 12f * dp
                if (kotlin.math.abs(v.translationZ - wantZ) > 0.5f) v.translationZ = wantZ
                if (v.elevation > 0.1f) v.elevation = 0f
            } else {
                val orig = v.getTag(GlobalBgFeature.TAG_KEY_ORIG_TRANS_Z) as? FloatArray
                if (orig != null && orig.size == 2) {
                    v.translationZ = orig[0]
                    v.elevation = orig[1]
                    v.setTag(GlobalBgFeature.TAG_KEY_ORIG_TRANS_Z, null)
                }
            }
        }

        if (!wantPeek) {
            actionBar?.let { setBarElevated(it, false) }
            chatFooter?.let { setBarElevated(it, false) }
            bodyContainer?.let { bc ->
                val origTop = bc.getTag(GlobalBgFeature.TAG_KEY_ORIG_TOP_MARGIN) as? Int
                if (origTop != null) {
                    (bc.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                        if (lp.topMargin != origTop) {
                            lp.topMargin = origTop
                            bc.layoutParams = lp
                        }
                    }
                    bc.setTag(GlobalBgFeature.TAG_KEY_ORIG_TOP_MARGIN, null)
                }
                setClipUnlock(bc, false)
            }
            chatContent?.let { cc ->
                val origBot = cc.getTag(GlobalBgFeature.TAG_KEY_ORIG_BOTTOM_MARGIN) as? Int
                if (origBot != null) {
                    (cc.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                        if (lp.bottomMargin != origBot) {
                            lp.bottomMargin = origBot
                            cc.layoutParams = lp
                        }
                    }
                    cc.setTag(GlobalBgFeature.TAG_KEY_ORIG_BOTTOM_MARGIN, null)
                }
                if (cc.getTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED) == true) {
                    cc.setTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED, null)
                    scrollLayout?.requestLayout()
                }
                setClipUnlock(cc, false)
            }
            scrollLayout?.let { setClipUnlock(it, false) }
            chatList?.let { cl ->
                val origPad = cl.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray
                if (origPad != null && origPad.size == 4) {
                    if (cl.paddingTop != origPad[1] || cl.paddingBottom != origPad[3]) {
                        cl.setPadding(origPad[0], origPad[1], origPad[2], origPad[3])
                    }
                    cl.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, null)
                }
                setClipUnlock(cl, false)
                var p = cl.parent
                var hops = 0
                while (p is ViewGroup && p !== rootLayout && hops++ < 6) {
                    setClipUnlock(p, false)
                    p = p.parent
                }
            }
            val abOff = actionBar
            val bcOff = bodyContainer
            if (abOff != null && bcOff != null) {
                shiftChatTopOverlaysBelowCapsules(rootLayout, abOff, bcOff, chatList, chatFooter, wantPeek = false, dp = dp)
            }
            return
        }

        val ab = actionBar!!
        val bc = bodyContainer!!
        val cl = chatList!!
        val barH = ab.height.takeIf { it in (32 * dp).toInt()..(110 * dp).toInt() } ?: (48f * dp).toInt()

        setBarElevated(ab, true)
        chatFooter?.let { setBarElevated(it, true) }

        (bc.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
            val origTop = (bc.getTag(GlobalBgFeature.TAG_KEY_ORIG_TOP_MARGIN) as? Int) ?: lp.topMargin.also {
                bc.setTag(GlobalBgFeature.TAG_KEY_ORIG_TOP_MARGIN, it)
                GlobalBgFeature.modifiedViews.add(bc)
            }
            val targetTop = origTop - barH
            if (lp.topMargin != targetTop) {
                lp.topMargin = targetTop
                bc.layoutParams = lp
            }
        }

        shiftChatTopOverlaysBelowCapsules(rootLayout, ab, bc, cl, chatFooter, wantPeek = true, dp = dp)

        fun isImeOrDrawerOpenNow(): Boolean {
            val vr = Rect()
            decor.getWindowVisibleDisplayFrame(vr)
            if (decor.height > 0 && (decor.height - vr.bottom) > (120f * dp).toInt()) return true
            var open = false
            chatFooter?.let { cf ->
                fun checkDrawer(v: View, d: Int) {
                    if (open || d > 5) return
                    val cn = v.javaClass.name
                    if (cn.endsWith("ChatFooterBottom") || cn.endsWith("SmileyPanelImpl") || cn.endsWith("AppPanel")) {
                        if (v.visibility == View.VISIBLE && v.height > (16f * dp).toInt()) {
                            open = true
                        }
                        return
                    }
                    if (v is ViewGroup && v.visibility == View.VISIBLE) {
                        for (i in 0 until v.childCount) {
                            checkDrawer(v.getChildAt(i) ?: continue, d + 1)
                        }
                    }
                }
                checkDrawer(cf, 0)
            }
            return open
        }

        val imeOrDrawerOpen = isImeOrDrawerOpenNow()
        val sl = scrollLayout
        val cc = chatContent
        val cf = chatFooter
        if (cc != null) {
            val origBot = cc.getTag(GlobalBgFeature.TAG_KEY_ORIG_BOTTOM_MARGIN) as? Int
            if (origBot != null) {
                (cc.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                    if (lp.bottomMargin != origBot) {
                        lp.bottomMargin = origBot
                        cc.layoutParams = lp
                    }
                }
                cc.setTag(GlobalBgFeature.TAG_KEY_ORIG_BOTTOM_MARGIN, null)
            }
        }

        val dockBarH = (sl?.let { s -> cf?.let { f -> s.height - f.top } }
            ?.takeIf { it in (44 * dp).toInt()..(112 * dp).toInt() }
            ?: (62f * dp).toInt())
        val wantBottomPeek = !imeOrDrawerOpen && sl != null && cc != null && cf != null

        val origPad = (cl.getTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING) as? IntArray) ?: intArrayOf(
            cl.paddingLeft, cl.paddingTop, cl.paddingRight, cl.paddingBottom
        ).also {
            cl.setTag(GlobalBgFeature.TAG_KEY_ORIG_PADDING, it)
            GlobalBgFeature.modifiedViews.add(cl)
        }
        val wantPadT = origPad[1] + barH
        val wantPadB = origPad[3] + (if (wantBottomPeek) dockBarH else 0)
        if (cl.paddingTop != wantPadT || cl.paddingBottom != wantPadB) {
            cl.setPadding(origPad[0], wantPadT, origPad[2], wantPadB)
        }
        setClipUnlock(cl, true)
        var p = cl.parent
        var hops = 0
        while (p is ViewGroup && p !== rootLayout && hops++ < 6) {
            setClipUnlock(p, true)
            p = p.parent
        }
        setClipUnlock(bc, true)
        scrollLayout?.let { setClipUnlock(it, true) }

        fun expandChatContentFullHeight(scrollVg: ViewGroup, contentVg: ViewGroup, listVg: ViewGroup) {
            val w = scrollVg.width
            val fullH = scrollVg.height
            if (w <= 0 || fullH <= 0) return
            if (contentVg.bottom < fullH - 2 || contentVg.height < fullH - 2) {
                val wSpec = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
                val hSpec = View.MeasureSpec.makeMeasureSpec(fullH, View.MeasureSpec.EXACTLY)
                contentVg.measure(wSpec, hSpec)
                contentVg.layout(0, 0, w, fullH)
                contentVg.setTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED, true)
            }

            val listParentScrollY = (listVg.parent as? View)?.scrollY?.coerceIn(0, listVg.top) ?: 0
            val wantListBottom = fullH + listParentScrollY
            val wantListH = (wantListBottom - listVg.top).coerceAtLeast(fullH - listVg.top)
            if (wantListH > 0 && listVg.bottom < wantListBottom - 2) {
                val lw = if (listVg.width > 0) listVg.width else w
                val lwSpec = View.MeasureSpec.makeMeasureSpec(lw, View.MeasureSpec.EXACTLY)
                val lhSpec = View.MeasureSpec.makeMeasureSpec(wantListH, View.MeasureSpec.EXACTLY)
                listVg.measure(lwSpec, lhSpec)
                listVg.layout(listVg.left, listVg.top, listVg.left + lw, listVg.top + wantListH)
                listVg.setTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED, true)
            }
        }

        if (sl != null && cc != null && cf != null) {

            val attachExpandWatcher: (View) -> Unit = { target ->
                if (target.getTag(GlobalBgFeature.TAG_KEY_PEEK_LAYOUT_WATCH) != true) {
                    target.setTag(GlobalBgFeature.TAG_KEY_PEEK_LAYOUT_WATCH, true)
                    var inExpand = false
                    val slRef = WeakReference(sl)
                    val ccRef = WeakReference(cc)
                    val clRef = WeakReference(cl)
                    val cfRef = WeakReference(cf)
                    val rlRef = WeakReference(rootLayout)
                    val abRef = WeakReference(ab)
                    val bcRef = WeakReference(bc)
                    val decRef = WeakReference(decor)
                    target.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                        if (inExpand) return@addOnLayoutChangeListener
                        val rl = rlRef.get()
                        val aBar = abRef.get()
                        val bCont = bcRef.get()
                        if (rl != null && aBar != null && bCont != null) {
                            shiftChatTopOverlaysBelowCapsules(
                                rl, aBar, bCont, clRef.get(), cfRef.get(),
                                wantPeek = GlobalBgFeature.cachedChatCapsuleChrome && GlobalBgFeature.cachedChatChromePeek,
                                dp = dp
                            )
                        }
                        if (!GlobalBgFeature.cachedChatCapsuleChrome || !GlobalBgFeature.cachedChatChromePeek) return@addOnLayoutChangeListener
                        val s = slRef.get() ?: return@addOnLayoutChangeListener
                        val c = ccRef.get() ?: return@addOnLayoutChangeListener
                        val l = clRef.get() ?: return@addOnLayoutChangeListener
                        val f = cfRef.get() ?: return@addOnLayoutChangeListener
                        val d = decRef.get() ?: return@addOnLayoutChangeListener
                        if (s.height <= 0) return@addOnLayoutChangeListener
                        val pSy = (l.parent as? View)?.scrollY?.coerceIn(0, l.top) ?: 0
                        if (c.bottom >= s.height - 2 && l.bottom >= s.height + pSy - 2) return@addOnLayoutChangeListener
                        val vr = Rect()
                        d.getWindowVisibleDisplayFrame(vr)
                        if (d.height > 0 && (d.height - vr.bottom) > (120f * dp).toInt()) return@addOnLayoutChangeListener
                        var drOpen = false
                        fun chk(v: View, dep: Int) {
                            if (drOpen || dep > 5) return
                            val cn = v.javaClass.name
                            if (cn.endsWith("ChatFooterBottom") || cn.endsWith("SmileyPanelImpl") || cn.endsWith("AppPanel")) {
                                if (v.visibility == View.VISIBLE && v.height > (16f * dp).toInt()) drOpen = true
                                return
                            }
                            if (v is ViewGroup && v.visibility == View.VISIBLE) {
                                for (i in 0 until v.childCount) chk(v.getChildAt(i) ?: continue, dep + 1)
                            }
                        }
                        chk(f, 0)
                        if (drOpen) return@addOnLayoutChangeListener
                        inExpand = true
                        try {
                            expandChatContentFullHeight(s, c, l)
                        } finally {
                            inExpand = false
                        }
                    }
                }
            }
            attachExpandWatcher(cc)
            attachExpandWatcher(cl)
            if (wantBottomPeek) {
                expandChatContentFullHeight(sl, cc, cl)
            } else if (cc.getTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED) == true || cl.getTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED) == true) {
                cc.setTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED, null)
                cl.setTag(GlobalBgFeature.TAG_KEY_PEEK_EXPANDED, null)
                sl.requestLayout()
            }
        }
    }

    private fun findChatFooterInputBoxTarget(footer: ViewGroup, dp: Float): ViewGroup? {
        var editText: EditText? = null
        fun findEt(v: View, depth: Int) {
            if (editText != null || depth > 16 || v.visibility != View.VISIBLE) return
            val cn = v.javaClass.name
            if (cn.endsWith("ChatFooterBottom") || cn.endsWith("SmileyPanelImpl") || cn.endsWith("AppPanel")) return
            if (v is EditText && v.isShown && v.width > (40 * dp).toInt()) {
                editText = v
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    findEt(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }
        findEt(footer, 0)
        val et = editText ?: return null
        val screenW = footer.resources.displayMetrics.widthPixels
        var cur = et.parent
        var best: ViewGroup? = null
        var hops = 0
        while (cur is ViewGroup && cur !== footer && hops++ < 6) {
            val w = cur.width
            val h = cur.height

            if (w >= (screenW * 0.78f).toInt()) break
            var hasActionBtn = false
            for (i in 0 until cur.childCount) {
                val ch = cur.getChildAt(i) ?: continue
                if (ch is android.widget.ImageButton || ch is Button || ch.javaClass.name.endsWith("WeImageButton")) {
                    hasActionBtn = true
                    break
                }
            }
            if (hasActionBtn) break
            if (w >= (screenW * 0.35f).toInt() && h in (28 * dp).toInt()..(168 * dp).toInt()) {
                best = cur

                if (cur.left >= (4 * dp).toInt()) break
            }
            cur = cur.parent
        }
        return best
    }

    private fun clampChatTitleTexts(node: View, maxTextPx: Int, depth: Int = 0) {
        if (depth > 5) return
        if (node is TextView) {
            if (node.maxLines != 1) node.maxLines = 1
            if (node.ellipsize != android.text.TextUtils.TruncateAt.END) {
                node.ellipsize = android.text.TextUtils.TruncateAt.END
            }
            if (node.maxWidth != maxTextPx) {
                node.maxWidth = maxTextPx
            }
            return
        }
        if (node.javaClass.name.endsWith("NoMeasuredTextView") ||
            node.javaClass.name.contains("MMNeat7extView") ||
            node.javaClass.name.endsWith("NeatTextView")
        ) {
            try {
                node.javaClass.getMethod("setMaxWidth", Int::class.javaPrimitiveType).invoke(node, maxTextPx)
            } catch (_: Throwable) {
            }
            try {
                node.javaClass.getMethod("setMaxLines", Int::class.javaPrimitiveType).invoke(node, 1)
            } catch (_: Throwable) {
            }
            try {
                node.javaClass.getMethod("setEllipsize", android.text.TextUtils.TruncateAt::class.java)
                    .invoke(node, android.text.TextUtils.TruncateAt.END)
            } catch (_: Throwable) {
            }
            return
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                clampChatTitleTexts(node.getChildAt(i) ?: continue, maxTextPx, depth + 1)
            }
        }
    }

    private fun findChatFooterMainInputRow(footer: ViewGroup, dp: Float): ViewGroup? {
        var editText: EditText? = null
        fun findEt(v: View, depth: Int) {
            if (editText != null || depth > 10) return
            val cn = v.javaClass.name
            if (cn.endsWith("ChatFooterBottom") || cn.endsWith("SmileyPanelImpl") || cn.endsWith("AppPanel")) return
            if (v is EditText && v.visibility == View.VISIBLE) {
                editText = v
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    findEt(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }
        findEt(footer, 0)
        val et = editText ?: return null
        val screenW = footer.resources.displayMetrics.widthPixels
        var cur = et.parent
        var best: ViewGroup? = null
        var hops = 0
        while (cur is ViewGroup && cur !== footer && hops++ < 6) {
            val h = cur.height
            val w = cur.width
            if (w >= (screenW * 0.85f).toInt() && h in (42 * dp).toInt()..(132 * dp).toInt() && cur.childCount >= 2) {
                best = cur
            }
            cur = cur.parent
        }
        return best
    }

}
