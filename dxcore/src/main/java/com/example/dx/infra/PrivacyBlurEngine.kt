package com.example.dx.infra

import android.app.Activity
import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

object PrivacyBlurEngine {
    private const val TAG = "DxPrivacyBlur"
    private const val OWNER_KEY = "infra_privacy_blur"
    private const val TAG_KEY_BLURRED = 0x5A585042
    private const val TAG_KEY_ORIG_ALPHA = 0x5A585041
    private const val TAG_KEY_PREDRAW = 0x5A585044
    private const val MAX_WALK_DEPTH = 48

    @Volatile private var configRef: DxConfig? = null
    @Volatile private var hooksInstalled: Boolean = false
    @Volatile private var lastSweepLogMs: Long = 0L

    private val trackedActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val blurredViews: MutableSet<View> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val renderEffectCache = java.util.concurrent.ConcurrentHashMap<Int, Any>()

    fun isActive(): Boolean = configRef?.isPrivacyBlurEnabled() == true

    fun registerActivity(act: Activity) {
        if (!isTargetWeChatActivity(act)) return
        trackedActivities.add(act)
        act.window?.decorView?.let { decor ->
            attachPreDrawIfNeeded(act, decor)
        }
    }

    internal fun isPreservedNonPrivateBadgeText(text: CharSequence?): Boolean {
        if (text == null) return false
        val s = text.toString().trim()
        if (s.isEmpty()) return false

        if (s.length <= 3 && s.all { it.isDigit() || it == '+' }) return true

        if (s.length == 1 && (s[0] in 'A'..'Z' || s[0] == '#' || s[0] == '↑' || s[0] == '☆')) return true

        if (s.matches(Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$"))) return true

        if (s in PRESERVED_STATIC_LABELS) return true
        return false
    }

    private val PRESERVED_STATIC_LABELS = setOf(
        "微信", "WeChat", "通讯录", "发现", "我", "星标朋友",
        "新的朋友", "群聊", "标签", "公众号", "服务号", "更多", "企业微信联系人",
        "朋友圈", "详情", "评论", "赞", "返回"
    )

    internal fun isTargetWeChatActivityName(name: String): Boolean {
        return name.contains("LauncherUI") ||
            name.contains("ChattingUI") ||
            name.contains("ContactInfoUI") ||
            name.contains("AddressUI") ||
            name.contains("ChatroomContactUI") ||
            name.contains("OnlyChatContactMgrUI") ||
            name.contains("OpenIMAddressUI") ||
            name.contains("BrandServiceIndexUI") ||
            name.contains("FMessageConversationUI") ||
            name.contains("SelectContactUI") ||
            name.contains("FTSMainUI") ||
            name.contains("SnsTimeLine") ||
            name.contains("ImproveSnsTimeline") ||
            name.contains("SnsUserUI") ||
            name.contains("SnsCommentDetail") ||
            name.contains("SnsBrowse") ||
            name.contains("ImageGallery") ||
            name.contains("FavoriteIndexUI")
    }

    internal fun isMediaOrMomentsActivityName(name: String): Boolean {
        return name.contains("Sns") || name.contains("ImageGallery") || name.contains("Gallery")
    }

    internal fun shouldBlurMediaView(
        widthPx: Int,
        heightPx: Int,
        dp: Float,
        screenW: Int,
        screenH: Int,
        isMediaOrMoments: Boolean
    ): Boolean {
        val minPx = (20f * dp).toInt()
        if (widthPx < minPx || heightPx < minPx) return false
        if (!isMediaOrMoments && screenW > 0 && screenH > 0) {
            if (widthPx >= (screenW * 0.92f).toInt() && heightPx >= (screenH * 0.92f).toInt()) {
                return false
            }
        }
        return true
    }

    fun install(
        appContext: Context,
        config: DxConfig,
        hooker: DxHooker
    ) {
        configRef = config
        if (hooksInstalled) return
        hooksInstalled = true
        hooker.registerOwnerResetCallback(OWNER_KEY) { hooksInstalled = false }

        try {
            DxActivityLifecycleHub.ensureInstalled(hooker)
            DxActivityLifecycleHub.registerOnResume(
                id = "infra.privacy_blur",
                priority = DxActivityLifecycleHub.PRIORITY_THEME
            ) { act ->
                if (isTargetWeChatActivity(act)) {
                    trackedActivities.add(act)
                    act.window?.decorView?.let { decor ->
                        attachPreDrawIfNeeded(act, decor)
                        if (isActive()) {
                            applyToActivity(act)
                            decor.post {
                                try {
                                    if (!act.isFinishing && !act.isDestroyed) {
                                        applyToActivity(act)
                                    }
                                } catch (_: Throwable) {
                                }
                            }
                        }
                    }
                }
            }
            DxLog.i(TAG, "PrivacyBlurEngine installed (active=${isActive()})")
        } catch (t: Throwable) {
            DxLog.w(TAG, "PrivacyBlurEngine hook skipped: ${t.message}")
        }
    }

    fun setEnabled(enabled: Boolean, config: DxConfig? = configRef, activeDecor: ViewGroup? = null) {
        if (config != null) configRef = config
        configRef?.setPrivacyBlurEnabled(enabled)
        if (activeDecor != null) {
            activeDecor.post {
                try {
                    if (enabled) {
                        applyToDecor(activeDecor)
                    } else {
                        clearViewTree(activeDecor, 0)
                    }
                } catch (_: Throwable) {
                }
            }
        }
        refreshAllLiveActivities()
    }

    fun applyToRowIfActive(row: View, dp: Float) {
        if (!isActive()) return
        val dm = row.resources.displayMetrics
        val counter = IntArray(1)
        walkAndBlur(
            node = row,
            dp = dp,
            topBarMaxY = 0,
            screenW = dm.widthPixels,
            screenH = dm.heightPixels,
            insideList = true,
            insideContactInfo = false,
            isMediaOrMoments = false,
            depth = 0,
            counter = counter
        )
    }

    fun refreshAllLiveActivities() {
        val active = isActive()
        if (!active) {
            clearAllBlurredViews()
        }
        val acts = synchronized(trackedActivities) { trackedActivities.toList() }
        for (act in acts) {
            if (act.isFinishing || act.isDestroyed) continue
            act.runOnUiThread {
                try {
                    if (active) {
                        applyToActivity(act)
                    } else {
                        act.window?.decorView?.let { clearViewTree(it, 0) }
                    }
                } catch (_: Throwable) {
                }
            }
        }
    }

    private fun isTargetWeChatActivity(act: Activity): Boolean =
        isTargetWeChatActivityName(act.javaClass.name)

    private fun attachPreDrawIfNeeded(act: Activity, decor: View) {
        if (decor.getTag(TAG_KEY_PREDRAW) == true) return
        decor.setTag(TAG_KEY_PREDRAW, true)

        val actRef = WeakReference(act)
        var lastSweepMs = 0L
        decor.viewTreeObserver.addOnPreDrawListener {
            try {
                if (isActive()) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastSweepMs >= 240L) {
                        lastSweepMs = now
                        val a = actRef.get()
                        if (a != null && !a.isFinishing && !a.isDestroyed) {
                            applyToActivity(a)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            true
        }
    }

    private fun applyToActivity(act: Activity) {
        val decor = act.window?.decorView ?: return
        applyToDecor(decor, isMediaOrMoments = isMediaOrMomentsActivityName(act.javaClass.name))
    }

    fun applyToDecor(decor: View, isMediaOrMoments: Boolean = false) {
        val res = decor.resources
        val dm = res.displayMetrics
        val dp = dm.density
        val sbId = res.getIdentifier("status_bar_height", "dimen", "android")
        val sbH = if (sbId > 0) res.getDimensionPixelSize(sbId) else (32f * dp).toInt()
        val topBarMaxY = sbH + (68f * dp).toInt()
        val counter = IntArray(1)
        walkAndBlur(
            node = decor,
            dp = dp,
            topBarMaxY = topBarMaxY,
            screenW = dm.widthPixels,
            screenH = dm.heightPixels,
            insideList = false,
            insideContactInfo = false,
            isMediaOrMoments = isMediaOrMoments,
            depth = 0,
            counter = counter
        )
        val now = SystemClock.uptimeMillis()
        if (counter[0] > 0 && now - lastSweepLogMs > 2500L) {
            lastSweepLogMs = now
            DxLog.i(TAG, "Privacy blur sweep applied (newlyBlurred=${counter[0]}, totalTracked=${blurredViews.size})")
        }
    }

    private fun walkAndBlur(
        node: View,
        dp: Float,
        topBarMaxY: Int,
        screenW: Int,
        screenH: Int,
        insideList: Boolean,
        insideContactInfo: Boolean,
        isMediaOrMoments: Boolean,
        depth: Int,
        counter: IntArray
    ) {
        if (depth > MAX_WALK_DEPTH || node.visibility != View.VISIBLE) return
        val clsName = node.javaClass.name

        if (clsName.startsWith("com.example.dx.") ||
            clsName.startsWith("c0.") ||
            node.tag == "dx_global_bg_layer" ||
            node.tag == "dx_floating_google_nav" ||
            node.tag == "dx_home_monet_banner" ||
            node.tag == "dx_monet_plus_speed_dial" ||
            node.tag == "dx_minus_one_drawer" ||
            node.tag == "dx_contacts_shortcut_bar"
        ) {
            return
        }

        if (clsName.endsWith("ChatFooter") || clsName.endsWith("ChatFooterBottom")) {
            return
        }

        val isList = insideList ||
            isMediaOrMoments ||
            node is AbsListView ||
            node is ListView ||
            clsName.contains("ListView") ||
            clsName.contains("RecyclerView") ||
            clsName.contains("ConversationList") ||
            clsName.contains("ConversationFolderItem") ||
            clsName.contains("ChattingList") ||
            clsName.contains("PhotosContent")

        val nextContactInfo = insideContactInfo || (isList && node is android.widget.TableLayout)

        if (isList) {

            if (node is ImageView) {
                val mediaOk = if (nextContactInfo) {
                    node.width > 0 && node.height > 0
                } else {
                    shouldBlurMediaView(node.width, node.height, dp, screenW, screenH, isMediaOrMoments)
                }
                if (mediaOk) {

                    val isTopChromeIcon = !insideList && topBarMaxY > 0 &&
                        node.width <= (44f * dp).toInt() && node.height <= (44f * dp).toInt() && run {
                            val loc = IntArray(2)
                            node.getLocationInWindow(loc)
                            loc[1] in 0..topBarMaxY
                        }
                    if (!isTopChromeIcon) {
                        val isLargeMedia = node.width > (72f * dp).toInt() || node.height > (72f * dp).toInt()
                        val rDp = if (isLargeMedia) 16.0f else 11.0f
                        if (applyBlurToView(node, dp, radiusDp = rDp)) counter[0]++
                        return
                    }
                }
            }

            if ((clsName.contains("SightPlay") ||
                    clsName.contains("MMAnimateView") ||
                    clsName.contains("EmojiView") ||
                    clsName.contains("PhotoView") ||
                    clsName.contains("Subsampling") ||
                    clsName.contains("MultiTouch") ||
                    clsName.contains("WxImageView") ||
                    clsName.contains("QPicture") ||
                    clsName.contains("MaskImageView") ||
                    clsName.contains("SnsPhoto")) &&
                shouldBlurMediaView(node.width, node.height, dp, screenW, screenH, isMediaOrMoments)
            ) {
                if (applyBlurToView(node, dp, radiusDp = 16.0f)) counter[0]++
                return
            }

            if (clsName.contains("NoMeasuredTextView") ||
                clsName.contains("NeatTextView") ||
                clsName.contains("MMNeat7extView") ||
                clsName.contains("AsyncTextView") ||
                clsName.contains("ImproveTextView") ||
                clsName.contains("AddressView") ||
                clsName.contains("SnsTextView") ||
                clsName.contains("PLSysTextView") ||
                clsName.contains("MaskTextView")
            ) {
                if (node.width > (4f * dp).toInt() && node.height > (6f * dp).toInt()) {
                    if (applyBlurToView(node, dp, radiusDp = 10.5f)) counter[0]++
                    return
                }
            }

            if (node is TextView && node !is android.widget.EditText) {
                val txt = node.text
                if (!txt.isNullOrBlank()) {
                    if (nextContactInfo) {

                        if (node.width > 0 && node.height > 0) {
                            if (applyBlurToView(node, dp, radiusDp = 10.5f)) counter[0]++
                            return
                        }
                    } else if (!isPreservedNonPrivateBadgeText(txt)) {
                        if (node.width > (4f * dp).toInt() && node.height > (6f * dp).toInt()) {
                            if (applyBlurToView(node, dp, radiusDp = 10.5f)) counter[0]++
                            return
                        }
                    }
                }
            }
        } else if (topBarMaxY > 0 && node is TextView && node !is android.widget.EditText) {

            val loc = IntArray(2)
            node.getLocationInWindow(loc)
            if (loc[1] in 0..topBarMaxY && node.width > (4f * dp).toInt()) {
                val txt = node.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty() && !isPreservedNonPrivateBadgeText(txt)) {
                    if (applyBlurToView(node, dp, radiusDp = 10.0f)) counter[0]++
                    return
                }
            }
        }

        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val ch = node.getChildAt(i) ?: continue
                walkAndBlur(ch, dp, topBarMaxY, screenW, screenH, isList, nextContactInfo, isMediaOrMoments, depth + 1, counter)
            }
        }
    }

    private fun applyBlurToView(view: View, dp: Float, radiusDp: Float): Boolean {
        if (view.getTag(TAG_KEY_BLURRED) == true) return false
        view.setTag(TAG_KEY_BLURRED, true)
        blurredViews.add(view)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val rPx = (radiusDp * dp).coerceIn(10f, 64f)
                val bucket = (rPx * 2f).toInt()
                val effect = renderEffectCache.computeIfAbsent(bucket) {
                    RenderEffect.createBlurEffect(rPx, rPx, Shader.TileMode.CLAMP)
                } as RenderEffect
                view.setRenderEffect(effect)
            } catch (_: Throwable) {
            }
        } else {
            if (view.getTag(TAG_KEY_ORIG_ALPHA) == null) {
                view.setTag(TAG_KEY_ORIG_ALPHA, view.alpha)
            }
            view.alpha = 0.08f
        }
        return true
    }

    private fun clearBlurOnView(view: View) {
        if (view.getTag(TAG_KEY_BLURRED) != true) return
        view.setTag(TAG_KEY_BLURRED, null)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                view.setRenderEffect(null)
            } catch (_: Throwable) {
            }
        } else {
            val orig = view.getTag(TAG_KEY_ORIG_ALPHA) as? Float
            if (orig != null) {
                view.alpha = orig
                view.setTag(TAG_KEY_ORIG_ALPHA, null)
            }
        }
    }

    private fun clearAllBlurredViews() {
        val snapshot = synchronized(blurredViews) { blurredViews.toList() }
        blurredViews.clear()
        for (v in snapshot) {
            try {
                v.post { clearBlurOnView(v) }
            } catch (_: Throwable) {
            }
        }
    }

    private fun clearViewTree(node: View, depth: Int) {
        if (depth > MAX_WALK_DEPTH) return
        clearBlurOnView(node)
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val ch = node.getChildAt(i) ?: continue
                clearViewTree(ch, depth + 1)
            }
        }
    }
}
