package com.example.dx.infra

import android.app.Activity
import android.content.Context
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RelativeLayout
import android.widget.TextView
import com.example.dx.feature.globalBg.WeChatRealDataProvider
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.hypot

object TabPurifyEngine {
    private const val TAG = "DxTabPurify"
    private const val OWNER_KEY = "infra_tab_purify"

    private const val TAG_KEY_PREDRAW = 0x5A585450
    private const val TAG_KEY_SAVED_ROW = 0x5A585453
    private const val TAG_KEY_COLLAPSED = 0x5A585443
    private const val TAG_KEY_STATUS_HIDDEN = 0x5A585448
    private const val TAG_KEY_HEADER_SAVED = 0x5A585447
    private const val TAG_KEY_HEADER_STATE = 0x5A585446
    private const val TAG_KEY_LIST_SIG = 0x5A58544C
    private const val TAG_KEY_BOTTOM_TAB_ORIG = 0x5A585442
    private const val TAG_KEY_DISCOVER_LABEL_ORIG = 0x5A585444
    private const val TAG_KEY_DISCOVER_TOUCH_HOOK = 0x5A585445
    private const val TAG_ME_CENTERED_HEADER = "dx_me_centered_header"
    private const val MAX_WALK_DEPTH = 28

    @Volatile private var configRef: DxConfig? = null
    @Volatile private var hooksInstalled: Boolean = false
    @Volatile private var hadAnyCollapsed: Boolean = false
    @Volatile private var hadAnyBottomTabMutation: Boolean = false
    @Volatile private var lastNativeMomentsLaunchMs: Long = 0L
    @Volatile private var lastSweepLogMs: Long = 0L
    @Volatile private var purifyEpoch: Int = 1

    private val trackedActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private data class SavedRowState(
        val lpHeight: Int,
        val minHeight: Int,
        val padL: Int,
        val padT: Int,
        val padR: Int,
        val padB: Int,
        val alpha: Float,
        val clickable: Boolean,
        val childVisibilities: IntArray
    )

    private enum class RowKind { HEADER, SPACER, ITEM }

    internal fun matchDiscoverItemId(rawTitle: String?): String? {
        val t = rawTitle?.trim()?.replace(" ", "").orEmpty()
        if (t.isEmpty() || t.length > 28) return null
        val lower = rawTitle!!.trim().lowercase()
        return when {
            t == "朋友圈" || lower == "moments" -> DxConfig.PURIFY_DISCOVER_MOMENTS
            t == "视频号" || lower == "channels" -> DxConfig.PURIFY_DISCOVER_CHANNELS
            t == "直播" || t == "直播和附近" || lower == "live" || lower == "live and nearby" -> DxConfig.PURIFY_DISCOVER_LIVE
            t == "扫一扫" || lower == "scan" -> DxConfig.PURIFY_DISCOVER_SCAN
            t == "听一听" || t == "摇一摇" || lower == "listen" || lower == "shake" -> DxConfig.PURIFY_DISCOVER_LISTEN
            t == "看一看" || lower == "top stories" -> DxConfig.PURIFY_DISCOVER_TOP_STORIES
            t == "搜一搜" || lower == "search" -> DxConfig.PURIFY_DISCOVER_SEARCH
            t == "附近" || t == "附近的人" || lower == "nearby" || lower == "people nearby" -> DxConfig.PURIFY_DISCOVER_NEARBY
            t == "购物" || t == "京东购物" || t == "微信小店" || t == "小店" || lower == "shopping" || lower == "shop" ->
                DxConfig.PURIFY_DISCOVER_SHOP
            t == "游戏" || t == "小游戏" || lower == "games" || lower == "mini games" ->
                DxConfig.PURIFY_DISCOVER_GAMES
            t == "小程序" || lower == "mini programs" -> DxConfig.PURIFY_DISCOVER_MINI_PROGRAMS
            t.equals("WeChatOut", ignoreCase = true) || lower == "wechat out" || t == "微信电话本" ->
                DxConfig.PURIFY_DISCOVER_WECHAT_OUT
            else -> null
        }
    }

    internal fun matchMeItemId(rawTitle: String?): String? {
        val t = rawTitle?.trim()?.replace(" ", "").orEmpty()
        if (t.isEmpty() || t.length > 28) return null
        val lower = rawTitle!!.trim().lowercase()
        return when {
            t == "设置" || lower == "settings" ->
                DxConfig.PURIFY_ME_SETTINGS
            t == "服务" || t == "支付" || t == "支付与服务" ||
                lower == "services" || lower == "pay and services" || lower == "wechat pay" ->
                DxConfig.PURIFY_ME_SERVICES
            t == "收藏" || lower == "favorites" ->
                DxConfig.PURIFY_ME_FAVORITES
            t == "朋友圈" || t == "相册" || t == "作品" || t == "我的作品" ||
                lower == "posts" || lower == "my posts" || lower == "moments" || lower == "works" ->
                DxConfig.PURIFY_ME_MOMENTS
            t == "视频号" || lower == "channels" ->
                DxConfig.PURIFY_ME_CHANNELS
            t == "卡包" || t == "订单与卡包" || t == "小店与卡包" || t == "卡包与小店" ||
                t.contains("卡包") || t.contains("小店") ||
                lower == "cards & offers" || lower == "orders & cards" ||
                lower.contains("cards") || lower.contains("store") || lower.contains("shop") ->
                DxConfig.PURIFY_ME_CARDS
            t == "表情" || lower == "sticker gallery" || lower == "stickers" ->
                DxConfig.PURIFY_ME_STICKERS
            else -> null
        }
    }

    internal fun isMeStatusPillText(rawText: String?): Boolean {
        val t = rawText?.trim()?.replace(" ", "").orEmpty()
        if (t.isEmpty() || t.length > 14) return false
        val lower = t.lowercase()
        if (t == "+状态" || t == "状态" || t == "设个状态" || lower == "+status" || lower == "status") {
            return true
        }

        if (t.endsWith("个朋友") || t.endsWith("位朋友") || t.endsWith("位好友") || t.endsWith("个好友")) {
            val prefix = t.dropLast(3)
            if (prefix.isNotEmpty() && prefix.all { it.isDigit() || it == '+' }) return true
        }
        if (lower.endsWith("friends") || lower.endsWith("friend")) {
            val prefix = lower.removeSuffix("friends").removeSuffix("friend").trim()
            if (prefix.isNotEmpty() && prefix.all { it.isDigit() || it == '+' }) return true
        }
        return false
    }

    fun isRowCollapsed(row: View): Boolean = row.getTag(TAG_KEY_COLLAPSED) == true

    fun registerActivity(act: Activity) {
        if (!isLauncherActivity(act)) return
        trackedActivities.add(act)
        act.window?.decorView?.let { decor ->
            attachPreDrawIfNeeded(act, decor)
        }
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
                id = "infra.tab_purify",
                priority = DxActivityLifecycleHub.PRIORITY_THEME
            ) { act ->
                if (isLauncherActivity(act)) {
                    trackedActivities.add(act)
                    act.window?.decorView?.let { decor ->
                        attachPreDrawIfNeeded(act, decor)
                        if (shouldSweep()) {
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
            DxLog.i(TAG, "TabPurifyEngine installed (hiddenCount=${config.getTabPurifyHiddenCount()})")
        } catch (t: Throwable) {
            DxLog.w(TAG, "TabPurifyEngine hook skipped: ${t.message}")
        }
    }

    fun refreshAllLiveActivities(config: DxConfig? = configRef) {
        if (config != null) configRef = config
        purifyEpoch++
        val acts = synchronized(trackedActivities) { trackedActivities.toList() }
        for (act in acts) {
            if (act.isFinishing || act.isDestroyed) continue
            act.runOnUiThread {
                try {
                    applyToActivity(act)
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun applyToTabList(
        listVg: ViewGroup,
        isMeTab: Boolean,
        config: DxConfig? = configRef,
        dp: Float = listVg.resources.displayMetrics.density
    ): Int {
        val cfg = config ?: configRef ?: return 0
        val hiddenSet = if (isMeTab) cfg.getHiddenMeItems() else cfg.getHiddenDiscoverItems()
        val count = listVg.childCount
        if (count == 0) return 0

        val compactMeHeader = isMeTab && (cfg.isMeHubEnabled() || hiddenSet.isNotEmpty() || cfg.isFeatureEnabled("global_bg"))

        val firstVisPos = (listVg as? ListView)?.firstVisiblePosition ?: 0
        var listSig = (purifyEpoch shl 20) xor
            (if (isMeTab) 0x5A else 0xA5) xor
            (if (compactMeHeader) 0x100 else 0) xor
            (count shl 8) xor
            firstVisPos xor
            hiddenSet.hashCode()
        for (i in 0 until count) {
            val c = listVg.getChildAt(i) ?: continue
            listSig = listSig * 31 + System.identityHashCode(c) + (if (isRowCollapsed(c)) 1 else 0)
        }
        if (listVg.getTag(TAG_KEY_LIST_SIG) == listSig) {
            return 0
        }

        if (hiddenSet.isEmpty() && !compactMeHeader && !hasAnyCollapsedChild(listVg)) {
            if (isMeTab) {
                val first = listVg.getChildAt(0)
                if (first is RelativeLayout && isMeProfileHeader(first, dp)) {
                    applyMeStatusVisibility(first, hide = false)
                    applyMeHeaderCompaction(first, compact = false, statusHidden = false, dp = dp)
                }
            }
            listVg.setTag(TAG_KEY_LIST_SIG, listSig)
            return 0
        }

        if (isMeTab && compactMeHeader && listVg.paddingTop > (4f * dp).toInt()) {
            listVg.setPadding(listVg.paddingLeft, 0, listVg.paddingRight, listVg.paddingBottom)
        }

        val kinds = arrayOfNulls<RowKind>(count)
        val hideFlags = BooleanArray(count)
        val matchedIds = arrayOfNulls<String>(count)

        for (i in 0 until count) {
            val child = listVg.getChildAt(i) ?: continue

            if (child.tag == "dx_me_personal_hub" || child.javaClass.name.startsWith("com.example.dx.")) {
                kinds[i] = RowKind.HEADER
                continue
            }
            if (isMeTab && i == 0 && child is RelativeLayout && isMeProfileHeader(child, dp)) {
                kinds[i] = RowKind.HEADER
                val hideStatus = DxConfig.PURIFY_ME_STATUS in hiddenSet
                applyMeStatusVisibility(child, hide = hideStatus)
                applyMeHeaderCompaction(child, compact = compactMeHeader, statusHidden = hideStatus, dp = dp)
                continue
            }
            val title = extractRowPrimaryTitle(child)
            if (title == null) {

                val isSpacer = (!hasChildImageView(child) && child.height in 0..(180 * dp).toInt()) ||
                    isRowCollapsed(child)
                kinds[i] = if (isSpacer) RowKind.SPACER else RowKind.ITEM
                continue
            }
            kinds[i] = RowKind.ITEM
            val id = if (isMeTab) matchMeItemId(title) else matchDiscoverItemId(title)
            matchedIds[i] = id
            if (id != null && id in hiddenSet) {
                hideFlags[i] = true
            }
        }

        var lastVisibleKind: RowKind? = null
        for (i in 0 until count) {
            val k = kinds[i] ?: continue
            when (k) {
                RowKind.HEADER -> lastVisibleKind = RowKind.HEADER
                RowKind.ITEM -> {
                    if (!hideFlags[i]) {
                        lastVisibleKind = RowKind.ITEM
                    }
                }
                RowKind.SPACER -> {

                    var hasVisibleItemAfter = false
                    for (j in i + 1 until count) {
                        if (kinds[j] == RowKind.ITEM && !hideFlags[j]) {
                            hasVisibleItemAfter = true
                            break
                        }
                        if (kinds[j] == RowKind.SPACER) {

                            continue
                        }
                    }
                    val redundant = !hasVisibleItemAfter ||
                        lastVisibleKind == null ||
                        lastVisibleKind == RowKind.SPACER ||
                        (isMeTab && compactMeHeader && lastVisibleKind == RowKind.HEADER)
                    hideFlags[i] = redundant
                    if (!redundant) {
                        lastVisibleKind = RowKind.SPACER
                    }
                }
            }
        }

        var collapsedNow = 0
        for (i in 0 until count) {
            val child = listVg.getChildAt(i) ?: continue
            if (kinds[i] == RowKind.HEADER) continue
            if (hideFlags[i]) {
                collapseRow(child)
                collapsedNow++
            } else if (isRowCollapsed(child)) {
                restoreRow(child)
            }
        }

        var postSig = (purifyEpoch shl 20) xor
            (if (isMeTab) 0x5A else 0xA5) xor
            (if (compactMeHeader) 0x100 else 0) xor
            (count shl 8) xor
            firstVisPos xor
            hiddenSet.hashCode()
        for (i in 0 until count) {
            val c = listVg.getChildAt(i) ?: continue
            postSig = postSig * 31 + System.identityHashCode(c) + (if (isRowCollapsed(c)) 1 else 0)
        }
        listVg.setTag(TAG_KEY_LIST_SIG, postSig)

        if (collapsedNow > 0) {
            hadAnyCollapsed = true
            val now = SystemClock.uptimeMillis()
            if (now - lastSweepLogMs > 4000L) {
                lastSweepLogMs = now
                DxLog.d(TAG, "Tab purify applied: tab=${if (isMeTab) "me" else "discover"}, collapsed=$collapsedNow")
            }
        }
        return collapsedNow
    }

    private fun shouldSweep(): Boolean {
        val cfg = configRef ?: return false
        return cfg.hasAnyTabPurifyHidden() ||
            cfg.isMeHubEnabled() ||
            cfg.isHideContactsTabEnabled() ||
            cfg.isHideDiscoverTabEnabled() ||
            cfg.isHideMeTabEnabled() ||
            cfg.isDiscoverDirectMomentsEnabled() ||
            hadAnyCollapsed ||
            hadAnyBottomTabMutation
    }

    private fun isLauncherActivity(act: Activity): Boolean =
        act.javaClass.name.contains("LauncherUI")

    private fun attachPreDrawIfNeeded(act: Activity, decor: View) {
        if (decor.getTag(TAG_KEY_PREDRAW) == true) return
        decor.setTag(TAG_KEY_PREDRAW, true)

        val actRef = WeakReference(act)
        var lastSweepMs = 0L
        decor.viewTreeObserver.addOnPreDrawListener {
            try {
                val cfg = configRef

                if (cfg != null && !cfg.isFeatureEnabled("global_bg") && shouldSweep()) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastSweepMs >= 450L) {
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
        val dp = decor.resources.displayMetrics.density
        val cfg = configRef
        val anyStillHidden = cfg?.hasAnyTabPurifyHidden() == true
        var foundCollapsed = 0
        walkForTabLists(decor, dp, depth = 0) { listVg, isMe ->
            foundCollapsed += applyToTabList(listVg, isMe, cfg, dp)
        }

        if (cfg != null && !cfg.isFeatureEnabled("global_bg")) {
            syncNativeBottomTabBar(act, decor, cfg, dp)
        }
        if (!anyStillHidden && foundCollapsed == 0) {
            hadAnyCollapsed = false
        }
    }

    private data class SavedBottomTabSlotState(
        val visibility: Int,
        val weight: Float,
        val hasWeight: Boolean
    )

    private fun syncNativeBottomTabBar(act: Activity, decor: View, cfg: DxConfig, dp: Float) {
        val hideContacts = cfg.isHideContactsTabEnabled()
        val hideDiscover = cfg.isHideDiscoverTabEnabled()
        val hideMe = cfg.isHideMeTabEnabled()
        val directMoments = cfg.isDiscoverDirectMomentsEnabled() && !hideDiscover
        val needAny = hideContacts || hideDiscover || hideMe || directMoments
        if (!needAny && !hadAnyBottomTabMutation) return

        val nativeTab = findNativeBottomTabView(decor, 0) ?: return
        val row = nativeTab.getChildAt(0) as? ViewGroup ?: return
        if (row.childCount < 4) return

        val hideFlags = booleanArrayOf(false, hideContacts, hideDiscover, hideMe)
        for (idx in 1..3) {
            val slot = row.getChildAt(idx) ?: continue
            val hide = hideFlags[idx]
            val saved = slot.getTag(TAG_KEY_BOTTOM_TAB_ORIG) as? SavedBottomTabSlotState
            if (hide) {
                if (saved == null) {
                    val lp = slot.layoutParams as? LinearLayout.LayoutParams
                    slot.setTag(
                        TAG_KEY_BOTTOM_TAB_ORIG,
                        SavedBottomTabSlotState(slot.visibility, lp?.weight ?: 1f, lp != null)
                    )
                }
                if (slot.visibility != View.GONE) {
                    slot.visibility = View.GONE
                }
                val lp = slot.layoutParams as? LinearLayout.LayoutParams
                if (lp != null && lp.weight != 0f) {
                    lp.weight = 0f
                    slot.layoutParams = lp
                }
                hadAnyBottomTabMutation = true
            } else if (saved != null) {
                if (slot.visibility != saved.visibility) {
                    slot.visibility = saved.visibility
                }
                val lp = slot.layoutParams as? LinearLayout.LayoutParams
                if (lp != null && saved.hasWeight && lp.weight != saved.weight) {
                    lp.weight = saved.weight
                    slot.layoutParams = lp
                }
                slot.setTag(TAG_KEY_BOTTOM_TAB_ORIG, null)
            }
        }

        val curIdx = try {
            val m = nativeTab.javaClass.getMethod("getCurIdx")
            (m.invoke(nativeTab) as? Number)?.toInt() ?: -1
        } catch (_: Throwable) {
            -1
        }
        if (curIdx in 1..3 && hideFlags[curIdx]) {
            row.getChildAt(0)?.performClick()
        }

        val discoverSlot = row.getChildAt(2)
        if (discoverSlot != null) {
            syncNativeDiscoverLabel(discoverSlot, directMoments)
            if (directMoments) {
                hadAnyBottomTabMutation = true
                if (discoverSlot.getTag(TAG_KEY_DISCOVER_TOUCH_HOOK) != true) {
                    discoverSlot.setTag(TAG_KEY_DISCOVER_TOUCH_HOOK, true)
                    val actRef = WeakReference(act)
                    val slotDown = FloatArray(2)
                    discoverSlot.setOnTouchListener { v, ev ->
                        val c = configRef
                        if (c == null || c.isFeatureEnabled("global_bg") ||
                            !c.isDiscoverDirectMomentsEnabled() || c.isHideDiscoverTabEnabled()
                        ) {
                            return@setOnTouchListener false
                        }
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                slotDown[0] = ev.x
                                slotDown[1] = ev.y
                                true
                            }
                            MotionEvent.ACTION_UP -> {
                                val dist = hypot((ev.x - slotDown[0]).toDouble(), (ev.y - slotDown[1]).toDouble())
                                if (dist <= 20f * dp && ev.x >= 0f && ev.y >= 0f && ev.x <= v.width && ev.y <= v.height) {
                                    val now = SystemClock.uptimeMillis()
                                    if (now - lastNativeMomentsLaunchMs >= 900L) {
                                        lastNativeMomentsLaunchMs = now
                                        actRef.get()?.let { a ->
                                            if (!a.isFinishing && !a.isDestroyed) {
                                                val ok = WeChatRealDataProvider.startWeChatActivity(
                                                    a,
                                                    "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI",
                                                    "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"
                                                )
                                                if (ok) {
                                                    @Suppress("DEPRECATION")
                                                    try { a.overridePendingTransition(0, 0) } catch (_: Throwable) {}
                                                }
                                            }
                                        }
                                    }
                                }
                                true
                            }
                            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_CANCEL -> true
                            else -> false
                        }
                    }
                }
            }
        }

        if (!needAny) {
            hadAnyBottomTabMutation = false
        }
    }

    private fun findNativeBottomTabView(v: View, depth: Int): ViewGroup? {
        if (depth > 14) return null
        if (v is ViewGroup && v.javaClass.name.endsWith("LauncherUIBottomTabView")) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                findNativeBottomTabView(c, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun syncNativeDiscoverLabel(slot: View, directMoments: Boolean) {
        fun walk(v: View, depth: Int) {
            if (depth > 5) return
            if (v is TextView) {
                val txt = v.text?.toString()?.trim().orEmpty()
                if (directMoments) {
                    if (txt == "发现" || txt.equals("Discover", ignoreCase = true)) {
                        if (v.getTag(TAG_KEY_DISCOVER_LABEL_ORIG) == null) {
                            v.setTag(TAG_KEY_DISCOVER_LABEL_ORIG, txt)
                        }
                        v.text = "朋友圈"
                    }
                } else {
                    val orig = v.getTag(TAG_KEY_DISCOVER_LABEL_ORIG) as? String
                    if (orig != null) {
                        if (v.text?.toString() != orig) v.text = orig
                        v.setTag(TAG_KEY_DISCOVER_LABEL_ORIG, null)
                    }
                }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i) ?: continue, depth + 1)
                }
            }
        }
        walk(slot, 0)
    }

    private fun walkForTabLists(
        node: View,
        dp: Float,
        depth: Int,
        onFound: (ViewGroup, Boolean) -> Unit
    ) {
        if (depth > MAX_WALK_DEPTH || node.visibility != View.VISIBLE) return
        val clsName = node.javaClass.name
        if (clsName.startsWith("com.example.dx.") || clsName.startsWith("c0.")) return

        if (node is ViewGroup && (node is ListView || clsName.endsWith("PullDownListView"))) {

            val screenW = node.resources.displayMetrics.widthPixels
            if (!clsName.contains("Conversation") && node.width >= (screenW * 0.72f).toInt()) {
                val isMe = isMeTabList(node, dp)
                if (isMe || looksLikeDiscoverTabList(node)) {
                    onFound(node, isMe)
                    return
                }
            }
        }

        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val c = node.getChildAt(i) ?: continue
                walkForTabLists(c, dp, depth + 1, onFound)
            }
        }
    }

    fun isMeProfileHeader(v: View, dp: Float): Boolean {
        if (v !is RelativeLayout) return false
        if (v.getTag(TAG_KEY_HEADER_SAVED) != null) return true
        if (v.height > (120 * dp).toInt()) return true

        if (v.height >= (72 * dp).toInt() && containsMeHeaderSignature(v, 0)) return true
        return false
    }

    private fun containsMeHeaderSignature(v: View, depth: Int): Boolean {
        if (depth > 6) return false
        if (v is TextView) {
            val t = v.text?.toString()?.trim().orEmpty()
            if (t.startsWith("微信号") || t.startsWith("ID:") || t.startsWith("WeChat ID")) return true
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                if (containsMeHeaderSignature(v.getChildAt(i) ?: continue, depth + 1)) return true
            }
        }
        return false
    }

    private fun isMeTabList(listVg: ViewGroup, dp: Float): Boolean {
        if (listVg.childCount == 0) return false
        val first = listVg.getChildAt(0) ?: return false
        return isMeProfileHeader(first, dp)
    }

    private fun looksLikeDiscoverTabList(listVg: ViewGroup): Boolean {
        var hits = 0
        val limit = minOf(listVg.childCount, 14)
        for (i in 0 until limit) {
            val child = listVg.getChildAt(i) ?: continue
            val title = extractRowPrimaryTitle(child) ?: continue
            if (matchDiscoverItemId(title) != null) {
                hits++
                if (hits >= 2) return true
            }
        }

        return hits == 1 && hasAnyCollapsedChild(listVg)
    }

    private fun hasAnyCollapsedChild(listVg: ViewGroup): Boolean {
        for (i in 0 until listVg.childCount) {
            val c = listVg.getChildAt(i) ?: continue
            if (isRowCollapsed(c)) return true
        }
        return false
    }

    private fun extractRowPrimaryTitle(row: View): String? {
        try {
            val titleView = row.findViewById<View>(android.R.id.title)
            if (titleView is TextView) {
                val t = titleView.text?.toString()?.trim()
                if (!t.isNullOrEmpty() && !isPureNumericBadge(t)) return t
            }
        } catch (_: Throwable) {
        }
        return findFirstTitleText(row, depth = 0)
    }

    private fun findFirstTitleText(v: View, depth: Int): String? {
        if (depth > 5) return null
        if (v is TextView) {
            val t = v.text?.toString()?.trim()
            if (!t.isNullOrEmpty() && t.length <= 24 && !isPureNumericBadge(t)) {
                return t
            }
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                val found = findFirstTitleText(c, depth + 1)
                if (found != null) return found
            }
        }
        return null
    }

    private fun isPureNumericBadge(s: String): Boolean =
        s.length <= 4 && s.all { it.isDigit() || it == '+' }

    private fun hasChildImageView(v: View, depth: Int = 0): Boolean {
        if (depth > 4) return false
        if (v is ImageView && v.drawable != null) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (hasChildImageView(c, depth + 1)) return true
            }
        }
        return false
    }

    private fun collapseRow(row: View) {
        if (row.getTag(TAG_KEY_SAVED_ROW) == null) {
            val childVis = if (row is ViewGroup) {
                IntArray(row.childCount) { idx -> row.getChildAt(idx)?.visibility ?: View.VISIBLE }
            } else {
                IntArray(0)
            }
            val saved = SavedRowState(
                lpHeight = row.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                minHeight = row.minimumHeight,
                padL = row.paddingLeft,
                padT = row.paddingTop,
                padR = row.paddingRight,
                padB = row.paddingBottom,
                alpha = row.alpha,
                clickable = row.isClickable,
                childVisibilities = childVis
            )
            row.setTag(TAG_KEY_SAVED_ROW, saved)
        }

        if (row is ViewGroup) {
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i) ?: continue
                if (c.visibility != View.GONE) {
                    c.visibility = View.GONE
                }
            }
        }
        if (row.minimumHeight != 0) row.minimumHeight = 0
        if (row.paddingLeft != 0 || row.paddingTop != 0 || row.paddingRight != 0 || row.paddingBottom != 0) {
            row.setPadding(0, 0, 0, 0)
        }
        if (row.alpha != 0f) row.alpha = 0f
        if (row.isClickable) row.isClickable = false
        if (row.background != null) row.background = null

        val lp = row.layoutParams
        if (lp != null && lp.height != 1) {
            lp.height = 1
            row.layoutParams = lp
        }
        row.setTag(TAG_KEY_COLLAPSED, true)
    }

    private fun restoreRow(row: View) {
        val saved = row.getTag(TAG_KEY_SAVED_ROW) as? SavedRowState
        if (saved != null) {
            if (row is ViewGroup) {
                for (i in 0 until row.childCount) {
                    val c = row.getChildAt(i) ?: continue
                    val wantVis = if (i < saved.childVisibilities.size) saved.childVisibilities[i] else View.VISIBLE
                    if (c.visibility != wantVis) {
                        c.visibility = wantVis
                    }
                }
            }
            row.minimumHeight = saved.minHeight
            row.setPadding(saved.padL, saved.padT, saved.padR, saved.padB)
            row.alpha = saved.alpha
            row.isClickable = saved.clickable
            val lp = row.layoutParams
            if (lp != null && lp.height != saved.lpHeight) {
                lp.height = saved.lpHeight
                row.layoutParams = lp
            }
            row.setTag(TAG_KEY_SAVED_ROW, null)
        } else if (row is ViewGroup) {
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i) ?: continue
                if (c.visibility == View.GONE) c.visibility = View.VISIBLE
            }
            row.alpha = 1f
            row.isClickable = true
            val lp = row.layoutParams
            if (lp != null && lp.height == 1) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                row.layoutParams = lp
            }
        }
        row.setTag(TAG_KEY_COLLAPSED, false)
    }

    private fun applyMeStatusVisibility(headerRoot: ViewGroup, hide: Boolean) {
        fun walk(v: View, depth: Int) {
            if (depth > 9 || v.tag == TAG_ME_CENTERED_HEADER) return
            if (v is TextView) {
                val t = v.text?.toString()
                if (isMeStatusPillText(t)) {
                    val target = findStatusPillContainer(v, headerRoot)
                    if (hide) {
                        if (target.visibility != View.GONE) {
                            target.setTag(TAG_KEY_STATUS_HIDDEN, true)
                            target.visibility = View.GONE
                        }
                    } else if (target.getTag(TAG_KEY_STATUS_HIDDEN) == true) {
                        target.setTag(TAG_KEY_STATUS_HIDDEN, false)
                        target.visibility = View.VISIBLE
                    }
                    return
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            }
        }
        walk(headerRoot, 0)
    }

    private data class SavedViewMetrics(
        val ref: WeakReference<View>,
        val padT: Int,
        val padB: Int,
        val topMargin: Int,
        val botMargin: Int,
        val minH: Int,
        val lpH: Int,
        val vis: Int
    )

    private data class SavedHeaderState(
        val padT: Int,
        val padB: Int,
        val minH: Int,
        val lpH: Int,
        val descendants: List<SavedViewMetrics>
    )

    private fun hasVisibleContentRecursive(v: View, depth: Int = 0): Boolean {
        if (depth > 6 || v.visibility != View.VISIBLE) return false
        if (v is TextView && !v.text.isNullOrBlank()) return true
        if (v is ImageView && v.drawable != null) return true
        if (v.javaClass.name.endsWith("NoMeasuredTextView")) return true
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                if (hasVisibleContentRecursive(c, depth + 1)) return true
            }
        }
        return false
    }

    private fun applyMeHeaderCompaction(
        headerRoot: RelativeLayout,
        compact: Boolean,
        statusHidden: Boolean,
        dp: Float
    ) {
        val stateCode = (if (compact) 4 else 0) or (if (statusHidden) 1 else 0)
        if (headerRoot.getTag(TAG_KEY_HEADER_STATE) == stateCode) {
            return
        }
        headerRoot.setTag(TAG_KEY_HEADER_STATE, stateCode)

        val res = headerRoot.resources
        val sbId = res.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarH = if (sbId > 0) res.getDimensionPixelSize(sbId) else (32f * dp).toInt()

        if (!compact) {
            val saved = headerRoot.getTag(TAG_KEY_HEADER_SAVED) as? SavedHeaderState ?: return
            headerRoot.setPadding(headerRoot.paddingLeft, saved.padT, headerRoot.paddingRight, saved.padB)
            headerRoot.minimumHeight = saved.minH
            headerRoot.layoutParams?.let { lp ->
                if (lp.height != saved.lpH) {
                    lp.height = saved.lpH
                    headerRoot.layoutParams = lp
                }
            }
            for (m in saved.descendants) {
                val v = m.ref.get() ?: continue
                v.setPadding(v.paddingLeft, m.padT, v.paddingRight, m.padB)
                v.minimumHeight = m.minH
                if (v.visibility != m.vis) v.visibility = m.vis
                val lp = v.layoutParams
                if (lp != null) {
                    var changed = false
                    if (lp.height != m.lpH) {
                        lp.height = m.lpH
                        changed = true
                    }
                    if (lp is ViewGroup.MarginLayoutParams) {
                        if (lp.topMargin != m.topMargin) {
                            lp.topMargin = m.topMargin
                            changed = true
                        }
                        if (lp.bottomMargin != m.botMargin) {
                            lp.bottomMargin = m.botMargin
                            changed = true
                        }
                    }
                    if (changed) v.layoutParams = lp
                }
            }
            headerRoot.setTag(TAG_KEY_HEADER_SAVED, null)
            return
        }

        val savedMetrics = ArrayList<SavedViewMetrics>()
        val needRecord = headerRoot.getTag(TAG_KEY_HEADER_SAVED) == null

        val wantTopPad = statusBarH + (4f * dp).toInt()
        val wantBotPad = (if (statusHidden) 4f else 6f).let { (it * dp).toInt() }
        val maxInnerTop = (10f * dp).toInt()
        val maxInnerBot = (10f * dp).toInt()
        val minSpacerH = (12f * dp).toInt()

        fun compactSubtree(vg: ViewGroup, depth: Int) {
            if (depth > 7) return
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                if (c.tag == TAG_ME_CENTERED_HEADER) continue
                if (c.getTag(TAG_KEY_STATUS_HIDDEN) == true) continue
                val lp = c.layoutParams
                val mlp = lp as? ViewGroup.MarginLayoutParams
                val origPadT = c.paddingTop
                val origPadB = c.paddingBottom
                val origTopM = mlp?.topMargin ?: 0
                val origBotM = mlp?.bottomMargin ?: 0
                val origMinH = c.minimumHeight
                val origLpH = lp?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT
                val origVis = c.visibility

                var mutated = false

                val isFullWidthBgIv = depth == 0 && c is ImageView &&
                    (c.width >= (headerRoot.width * 0.6f).toInt().coerceAtLeast((220f * dp).toInt()) ||
                        lp?.width == ViewGroup.LayoutParams.MATCH_PARENT)

                val isEmptySpacer = isFullWidthBgIv || (c !is TextView && c !is ImageView &&
                    !c.javaClass.name.endsWith("NoMeasuredTextView") &&
                    !hasVisibleContentRecursive(c, 0) &&
                    (c.height >= minSpacerH || origLpH >= minSpacerH || origMinH >= minSpacerH))

                if (isEmptySpacer) {
                    if (c.visibility != View.GONE) {
                        c.visibility = View.GONE
                        mutated = true
                    }
                    if (lp != null && lp.height != 0) {
                        lp.height = 0
                        c.layoutParams = lp
                        mutated = true
                    }
                    if (c.minimumHeight != 0) {
                        c.minimumHeight = 0
                        mutated = true
                    }
                } else {

                    if (c is LinearLayout && depth <= 1) {
                        c.gravity = Gravity.TOP or Gravity.START
                        mutated = true
                    }

                    val newPadT = if (c.paddingTop > maxInnerTop) (2f * dp).toInt() else c.paddingTop
                    val newPadB = if (c.paddingBottom > maxInnerBot) (4f * dp).toInt() else c.paddingBottom
                    if (newPadT != c.paddingTop || newPadB != c.paddingBottom) {
                        c.setPadding(c.paddingLeft, newPadT, c.paddingRight, newPadB)
                        mutated = true
                    }
                    if (c is ViewGroup && c.minimumHeight > (64f * dp).toInt()) {
                        c.minimumHeight = 0
                        mutated = true
                    }
                    if (mlp != null) {
                        var lpDirty = false
                        if (mlp.topMargin > maxInnerTop) {
                            mlp.topMargin = (2f * dp).toInt()
                            lpDirty = true
                        }
                        if (mlp.bottomMargin > maxInnerBot) {
                            mlp.bottomMargin = (4f * dp).toInt()
                            lpDirty = true
                        }
                        if (c is ViewGroup && (mlp.height > (100f * dp).toInt() ||
                                (depth == 0 && mlp.height == ViewGroup.LayoutParams.MATCH_PARENT))
                        ) {
                            mlp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                            lpDirty = true
                        }
                        if (lpDirty) {
                            c.layoutParams = mlp
                            mutated = true
                        }
                    }
                }

                if (mutated && needRecord) {
                    savedMetrics.add(
                        SavedViewMetrics(
                            ref = WeakReference(c),
                            padT = origPadT,
                            padB = origPadB,
                            topMargin = origTopM,
                            botMargin = origBotM,
                            minH = origMinH,
                            lpH = origLpH,
                            vis = origVis
                        )
                    )
                }

                if (!isEmptySpacer && c is ViewGroup) {
                    compactSubtree(c, depth + 1)
                }
            }
        }

        val rootOrigPadT = headerRoot.paddingTop
        val rootOrigPadB = headerRoot.paddingBottom
        val rootOrigMinH = headerRoot.minimumHeight
        val rootOrigLpH = headerRoot.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT

        compactSubtree(headerRoot, 0)

        if (needRecord) {
            headerRoot.setTag(
                TAG_KEY_HEADER_SAVED,
                SavedHeaderState(
                    padT = rootOrigPadT,
                    padB = rootOrigPadB,
                    minH = rootOrigMinH,
                    lpH = rootOrigLpH,
                    descendants = savedMetrics
                )
            )
        }

        val hasCenteredOverlay = headerRoot.findViewWithTag<View>(TAG_ME_CENTERED_HEADER) != null ||
            (configRef?.isMeAvatarCentered() == true && configRef?.isFeatureEnabled("global_bg") == true)
        if (!hasCenteredOverlay && (headerRoot.paddingTop != wantTopPad || headerRoot.paddingBottom != wantBotPad)) {
            headerRoot.setPadding(headerRoot.paddingLeft, wantTopPad, headerRoot.paddingRight, wantBotPad)
        }
        if (headerRoot.minimumHeight != 0) {
            headerRoot.minimumHeight = 0
        }
        headerRoot.layoutParams?.let { lp ->
            if (lp.height > (110 * dp).toInt()) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                headerRoot.layoutParams = lp
            }
        }
    }

    private fun findStatusPillContainer(tv: TextView, stopAt: ViewGroup): View {
        var cur: View = tv
        var steps = 0
        val maxPillH = (52f * tv.resources.displayMetrics.density).toInt()
        while (steps < 4) {
            val p = cur.parent as? ViewGroup ?: break
            if (p === stopAt) break

            if (p.height > maxPillH && maxPillH > 0) break
            if (p.childCount > 5) break
            if (p.isClickable || p.background != null || p.childCount <= 4) {
                cur = p
            }
            steps++
        }
        return cur
    }
}
