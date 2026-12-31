package com.example.dx.feature.profileId

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.feature.globalBg.WeChatRealDataProvider
import com.example.dx.feature.profileId.FriendProfileCardRenderer.NativeActionTarget
import com.example.dx.feature.profileId.FriendProfileCardRenderer.ProfileActionCallbacks
import com.example.dx.feature.profileId.FriendProfileCardRenderer.ProfileOverlayState
import com.example.dx.feature.profileId.FriendProfileCardRenderer.ScrapedProfileData
import com.example.dx.feature.profileId.FriendProfileCardRenderer.ThumbItem
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.max

internal object FriendProfileEngine {

    private const val TAG = "FriendProfile"
    private const val CONTACT_INFO_UI = "com.tencent.mm.plugin.profile.ui.ContactInfoUI"
    private const val PROFILE_SETTING_UI = "com.tencent.mm.plugin.profile.ui.ProfileSettingUI"
    private const val CONTACT_TYPE_FRIEND_BIT = 1
    private const val CONTACT_TYPE_STAR_BIT = 64

    private val SYSTEM_SKIP_USERS = setOf(
        "filehelper", "weixin", "fmessage", "medianote", "floatbottle",
        "qmessage", "qqmail", "newsapp", "mphelper", "brandsessionholder",
        "notification_messages", "officialaccounts", "service_officialaccounts",
        "qqsync", "feedsapp", "masssendapp", "readerapp", "blogapp",
        "voipapp", "voicevoipapp", "voiceinputapp", "linkedinplugin",
        "notifymessage", "appbrandcustomerservicemsg", "appbrand_notify_message",
        "downloaderapp", "weixinguanhaozhushou", "gh_3dfda90e39d6"
    )

    @Volatile
    private var configRef: DxConfig? = null

    @Volatile
    private var hostClassLoaderRef: ClassLoader? = null

    private val stateByActivity: MutableMap<Activity, ProfileOverlayState> =
        Collections.synchronizedMap(WeakHashMap())

    internal fun currentConfig(): DxConfig? = configRef

    fun install(config: DxConfig, hooker: DxHooker, classLoader: ClassLoader) {
        configRef = config
        hostClassLoaderRef = classLoader
        try {
            val cls = classLoader.loadClass(CONTACT_INFO_UI)
            val onResume = findMethodInHierarchy(cls, "onResume")
            if (onResume != null) {
                hooker.hook("global_bg", "dx.friend-profile.on-resume", onResume) { chain ->
                    val res = chain.proceed()
                    val act = chain.thisObject as? Activity
                    if (act != null && isEnabled()) {
                        act.window?.decorView?.post {
                            try {
                                val st = stateByActivity[act]
                                if (st != null) {
                                    st.lastSyncMs = 0L
                                    syncFromNative(act, force = true)
                                }
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    res
                }
            }
            val onBack = findMethodInHierarchy(cls, "onBackPressed")
            if (onBack != null) {
                hooker.hook("global_bg", "dx.friend-profile.on-back", onBack) { chain ->
                    val act = chain.thisObject as? Activity
                    if (act != null && dismissPopoverIfOpen(act)) {
                        return@hook null
                    }
                    chain.proceed()
                }
            }
            DxLog.i(TAG, "FriendProfileEngine hooks installed on ContactInfoUI")
        } catch (t: Throwable) {
            DxLog.w(TAG, "FriendProfileEngine hook install skipped: ${t.message}")
        }
    }

    fun isEnabled(cfg: DxConfig? = configRef): Boolean {
        val c = cfg ?: return false
        return c.isFeatureEnabled("global_bg") && c.isFriendProfileCardEnabled()
    }

    fun isContactInfoActivity(activity: Activity?): Boolean =
        activity?.javaClass?.name == CONTACT_INFO_UI

    fun isContactInfoActivityName(className: String?): Boolean =
        className == CONTACT_INFO_UI

    fun isOverlayActiveFor(activity: Activity?): Boolean {
        if (activity == null) return false
        return stateByActivity[activity]?.activeOverlayShown == true
    }

    fun applyIfEligible(
        activity: Activity,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean
    ) {
        if (!isContactInfoActivity(activity)) return
        configRef = config
        if (!isEnabled(config)) {
            detach(activity)
            return
        }
        val state = ensureOverlay(activity, config, scheme, isDark) ?: return
        FriendProfileCardRenderer.applyTheme(activity, state, config, scheme, isDark)
        syncFromNative(activity, force = true)
        val decor = activity.window?.decorView ?: return
        for (delay in longArrayOf(120L, 380L, 800L, 1500L, 2600L)) {
            decor.postDelayed({
                if (!activity.isFinishing && !activity.isDestroyed && isEnabled(config)) {
                    syncFromNative(activity, force = false)
                }
            }, delay)
        }
    }

    fun onPreDrawRefresh(
        activity: Activity,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean
    ) {
        if (!isContactInfoActivity(activity)) return
        configRef = config
        if (!isEnabled(config)) {
            if (stateByActivity.containsKey(activity)) detach(activity)
            return
        }
        val state = stateByActivity[activity] ?: ensureOverlay(activity, config, scheme, isDark) ?: return
        FriendProfileCardRenderer.applyTheme(activity, state, config, scheme, isDark)
        FriendProfileCardRenderer.syncTopInset(activity, state)

        if (state.activeOverlayShown) {
            FriendProfileCardRenderer.suppressNativeChrome(state)
        }

        val now = SystemClock.uptimeMillis()
        val ageMs = now - state.createdAtMs
        val intervalMs = when {
            ageMs < 3000L -> 180L
            ageMs < 7000L -> 500L
            else -> 1400L
        }
        if (now - state.lastSyncMs >= intervalMs) {
            syncFromNative(activity, force = false)
        }
    }

    fun detach(activity: Activity) {
        val state = stateByActivity.remove(activity) ?: return
        try {
            state.nativeListRef?.get()?.let { it.alpha = 1f }
            state.nativeActionBarRef?.get()?.let { ab ->
                ab.alpha = 1f
                if (ab.visibility == View.INVISIBLE) ab.visibility = View.VISIBLE
            }
            (state.overlayRoot.parent as? ViewGroup)?.removeView(state.overlayRoot)
        } catch (_: Throwable) {
        }
    }

    private fun dismissPopoverIfOpen(activity: Activity): Boolean {
        val state = stateByActivity[activity] ?: return false
        if (state.popoverBackdrop.visibility == View.VISIBLE) {
            FriendProfileCardRenderer.hidePopover(state)
            return true
        }
        return false
    }

    private fun ensureOverlay(
        activity: Activity,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean
    ): ProfileOverlayState? {
        stateByActivity[activity]?.let { return it }
        val callbacks = object : ProfileActionCallbacks {
            override fun onCopy(label: String, value: String) {
                copyToClipboard(activity, label, value)
            }

            override fun onDispatchNativeAction(
                state: ProfileOverlayState,
                target: NativeActionTarget,
                label: String
            ) {
                dispatchNativeAction(activity, state, target, label)
            }

            override fun onToggleStar(
                state: ProfileOverlayState,
                data: ScrapedProfileData,
                wantStar: Boolean
            ) {
                toggleStarFriend(activity, state, data, wantStar)
            }

            override fun onOpenNativeProfileSettings(state: ProfileOverlayState, wxid: String) {
                openNativeProfileSettings(activity, state, wxid)
            }
        }
        val state = FriendProfileCardRenderer.createAndMountOverlay(
            activity = activity,
            config = config,
            scheme = scheme,
            isDark = isDark,
            callbacks = callbacks
        ) ?: return null
        stateByActivity[activity] = state
        return state
    }

    private fun syncFromNative(activity: Activity, force: Boolean) {
        val state = stateByActivity[activity] ?: return
        state.lastSyncMs = SystemClock.uptimeMillis()

        val decor = activity.window?.decorView as? ViewGroup ?: return
        val nativeList = state.nativeListRef?.get() ?: findNativeListView(decor)?.also {
            state.nativeListRef = WeakReference(it)
        }
        val nativeAb = state.nativeActionBarRef?.get() ?: findActionBarContainer(decor)?.also {
            state.nativeActionBarRef = WeakReference(it)
        }
        if (nativeList == null) return

        val data = scrapeNativeProfile(activity, nativeList) ?: return
        if (!isEligiblePersonalFriend(data)) {
            if (state.activeOverlayShown) {
                state.activeOverlayShown = false
                state.overlayRoot.visibility = View.GONE
                nativeList.alpha = 1f
                nativeAb?.let {
                    it.alpha = 1f
                    if (it.visibility == View.INVISIBLE) it.visibility = View.VISIBLE
                }
            }
            return
        }

        state.lastData = data
        if (!state.activeOverlayShown) {
            state.activeOverlayShown = true
            state.overlayRoot.visibility = View.VISIBLE
            FriendProfileCardRenderer.syncTopInset(activity, state)
        }
        FriendProfileCardRenderer.suppressNativeChrome(state)
        FriendProfileCardRenderer.bindProfileData(activity, state, data, configRef)

        if (!state.loggedSummaryOnce || force) {
            state.loggedSummaryOnce = true
            DxLog.i(
                TAG,
                "FriendProfile active: wxid=${data.wxid}, remark='${data.remark}', nick='${data.nickname}', " +
                    "alias='${data.alias}', region='${data.region}', sigLen=${data.signature.length}, " +
                    "star=${data.isStar}, thumbs=${data.momentsThumbs.size}, " +
                    "send=${data.sendMsgTarget != null}, call=${data.callTarget != null}, sns=${data.momentsTarget != null}"
            )
        }
    }

    private fun isEligiblePersonalFriend(data: ScrapedProfileData): Boolean {
        val u = data.wxid.trim()
        if (u.isEmpty()) return false
        if (u.startsWith("gh_") || u.endsWith("@openim") || u.endsWith("@kefu.openim") ||
            u.endsWith("@chatroom") || u.endsWith("@im.chatroom") || u.endsWith("@app")
        ) return false
        if (SYSTEM_SKIP_USERS.contains(u.lowercase())) return false
        if (data.hasAddFriendRow && data.sendMsgTarget == null) return false
        return data.isFriend || data.sendMsgTarget != null
    }

    private fun scrapeNativeProfile(activity: Activity, listView: ListView): ScrapedProfileData? {
        val rawContactObj = extractContactObject(activity)
        val rawCv = extractContentValues(rawContactObj)
        val wxid = (rawCv?.getAsString("username")?.takeIf { it.isNotBlank() }
            ?: activity.intent?.getStringExtra("Contact_User")?.trim()
            ?: "").trim()
        if (wxid.isBlank()) return null

        val freshContact = fetchFreshContactFromStorage(activity, wxid) ?: rawContactObj
        val cv = extractContentValues(freshContact) ?: rawCv

        val contactType = readContactType(freshContact, cv)
        val isFriend = (contactType and CONTACT_TYPE_FRIEND_BIT) != 0
        val isStar = (contactType and CONTACT_TYPE_STAR_BIT) != 0

        var remark = cv?.getAsString("conRemark")?.trim().orEmpty()
        var nickname = cv?.getAsString("nickname")?.trim().orEmpty()
        var alias = cv?.getAsString("alias")?.trim().orEmpty()
        var region = ""
        val lvInfo = parseLvBuffInfo(cv?.getAsByteArray("lvbuff"))
        var signature = extractSignatureFromContact(freshContact, lvInfo)

        var avatarBitmap: Bitmap? = null
        var avatarSourceId = 0
        var avatarViewRef: WeakReference<View>? = null
        val momentsThumbs = ArrayList<ThumbItem>(4)
        var sendMsgTarget: NativeActionTarget? = null
        var callTarget: NativeActionTarget? = null
        var momentsTarget: NativeActionTarget? = null
        var moreInfoTarget: NativeActionTarget? = null
        var hasAddFriendRow = false

        val dp = activity.resources.displayMetrics.density

        val adapter = listView.adapter
        val itemCount = adapter?.count ?: 0
        for (i in 0 until itemCount) {
            val pref = try { adapter.getItem(i) } catch (_: Throwable) { null } ?: continue
            val key = readPreferenceKey(pref).orEmpty()
            val title = readPreferenceTitle(pref).orEmpty().trim()
            val summary = readPreferenceSummary(pref).orEmpty().trim()

            when {
                key == "contact_info_sns" || key == "contact_info_sns_album" || title == "朋友圈" -> {
                    if (momentsTarget == null) {
                        momentsTarget = NativeActionTarget(key = key, position = i, prefObj = pref)
                    }
                }
                key == "contact_info_more" || key == "contact_info_more_info" || title == "更多信息" -> {
                    if (moreInfoTarget == null) {
                        moreInfoTarget = NativeActionTarget(key = key, position = i, prefObj = pref)
                    }
                }
                key == "contact_info_signature" || title == "个性签名" -> {
                    if (signature.isBlank() && summary.isNotBlank()) signature = summary
                }
                key.contains("send_msg") || title == "发消息" -> {
                    if (sendMsgTarget == null) {
                        sendMsgTarget = NativeActionTarget(key = key, position = i, prefObj = pref)
                    }
                }
                key.contains("voip") || title == "音视频通话" || title == "视频通话" || title == "语音通话" -> {
                    if (callTarget == null) {
                        callTarget = NativeActionTarget(key = key, position = i, prefObj = pref)
                    }
                }
                title.contains("添加到通讯录") -> {
                    hasAddFriendRow = true
                }
            }
        }

        val firstVis = listView.firstVisiblePosition
        for (idx in 0 until listView.childCount) {
            val row = listView.getChildAt(idx) ?: continue
            val pos = firstVis + idx
            val pref = if (pos in 0 until itemCount) {
                try { adapter.getItem(pos) } catch (_: Throwable) { null }
            } else null
            val key = readPreferenceKey(pref).orEmpty()

            val rowTexts = ArrayList<Pair<TextView, String>>()
            val rowMediaViews = ArrayList<View>()
            collectRowContent(row, rowTexts, rowMediaViews)
            val joinedTexts = rowTexts.map { it.second.trim() }.filter { it.isNotEmpty() }

            if (idx == 0 || key.contains("header")) {
                var bestAv: View? = null
                var bestArea = 0
                for (mv in rowMediaViews) {
                    if (mv.visibility != View.VISIBLE) continue
                    val w = max(mv.width, mv.measuredWidth)
                    val h = max(mv.height, mv.measuredHeight)
                    val isAvatarCls = mv.javaClass.simpleName.contains("Avatar")
                    if (w >= (44 * dp) && h >= (44 * dp) && abs(w - h) <= max(w, h) * 0.35f) {
                        val area = if (isAvatarCls) w * h * 4 else w * h
                        if (area > bestArea) {
                            bestArea = area
                            bestAv = mv
                        }
                    }
                }
                if (bestAv != null && avatarBitmap == null) {
                    val bmp = snapshotMediaViewToBitmap(bestAv)
                    if (bmp != null) {
                        avatarBitmap = bmp
                        val dObj = extractViewDrawable(bestAv)
                        avatarSourceId = System.identityHashCode(dObj ?: bestAv) xor bmp.width xor (bmp.height shl 12)
                        avatarViewRef = WeakReference(bestAv)
                    }
                }

                for ((tv, raw) in rowTexts) {
                    val t = raw.trim()
                    if (t.isEmpty()) continue
                    when {
                        t.startsWith("地区：") || t.startsWith("地区:") -> {
                            val r = t.substringAfter("地区：").substringAfter("地区:").trim()
                            if (r.isNotBlank()) region = r
                        }
                        t.startsWith("微信号：") || t.startsWith("微信号:") -> {
                            val a = t.substringAfter("微信号：").substringAfter("微信号:").trim()
                            if (a.isNotBlank() && alias.isBlank()) alias = a
                        }
                        t.startsWith("昵称：") || t.startsWith("昵称:") -> {
                            val n = t.substringAfter("昵称：").substringAfter("昵称:").trim()
                            if (n.isNotBlank() && nickname.isBlank()) nickname = n
                        }
                        t.startsWith("签名：") || t.startsWith("签名:") || t.startsWith("个性签名：") -> {
                            val s = t.substringAfter("：").substringAfter(":").trim()
                            if (s.isNotBlank() && signature.isBlank()) signature = s
                        }
                        else -> {
                            if (remark.isBlank() && nickname.isBlank() && tv.textSize >= 18f * dp && t.length <= 40) {
                                nickname = t
                            }
                        }
                    }
                }
            }

            val isSnsRow = key == "contact_info_sns" || key == "contact_info_sns_album" ||
                joinedTexts.any { it == "朋友圈" }
            if (isSnsRow) {
                momentsTarget = NativeActionTarget(
                    key = key.ifBlank { momentsTarget?.key },
                    position = pos,
                    prefObj = pref ?: momentsTarget?.prefObj,
                    rowViewRef = WeakReference(row)
                )
                for (mv in rowMediaViews) {
                    if (momentsThumbs.size >= 4) break
                    if (mv.visibility != View.VISIBLE) continue
                    val clsName = mv.javaClass.name

                    if (clsName.contains("WeImageView")) continue
                    val w = max(mv.width, mv.measuredWidth)
                    val h = max(mv.height, mv.measuredHeight)
                    if (w < (38 * dp) || h < (38 * dp)) continue

                    if (w > (140 * dp) || h > (140 * dp)) continue

                    val dObj = extractViewDrawable(mv) ?: continue
                    val bmp = snapshotMediaViewToBitmap(mv) ?: continue

                    val hasVideoBadge = hasVisibleSiblingBadge(mv)
                    val keyId = System.identityHashCode(dObj) xor (bmp.width shl 4) xor (bmp.height shl 12)
                    momentsThumbs.add(ThumbItem(keyId, bmp, hasVideoBadge))
                }
            }

            if (joinedTexts.any { it == "个性签名" } && signature.isBlank()) {
                val valText = joinedTexts.firstOrNull { it != "个性签名" && it.isNotBlank() }
                if (!valText.isNullOrBlank()) signature = valText
            }

            if (joinedTexts.any { it == "发消息" }) {
                sendMsgTarget = NativeActionTarget(
                    key = key.ifBlank { sendMsgTarget?.key },
                    position = pos,
                    prefObj = pref ?: sendMsgTarget?.prefObj,
                    rowViewRef = WeakReference(row)
                )
            }

            if (joinedTexts.any { it == "音视频通话" || it == "视频通话" || it == "语音通话" }) {
                callTarget = NativeActionTarget(
                    key = key.ifBlank { callTarget?.key },
                    position = pos,
                    prefObj = pref ?: callTarget?.prefObj,
                    rowViewRef = WeakReference(row)
                )
            }

            if (joinedTexts.any { it == "更多信息" }) {
                moreInfoTarget = NativeActionTarget(
                    key = key.ifBlank { moreInfoTarget?.key },
                    position = pos,
                    prefObj = pref ?: moreInfoTarget?.prefObj,
                    rowViewRef = WeakReference(row)
                )
            }

            if (joinedTexts.any { it.contains("添加到通讯录") }) {
                hasAddFriendRow = true
            }
        }

        if (region.isBlank() && lvInfo != null) {
            val parts = listOf(lvInfo.province, lvInfo.city)
                .map { it.trim() }
                .filter { it.isNotBlank() && !it.all { ch -> ch.isDigit() } }
                .distinct()
            if (parts.isNotEmpty()) {
                region = parts.joinToString(" ")
            }
        }

        return ScrapedProfileData(
            wxid = wxid,
            contactObj = freshContact,
            isFriend = isFriend,
            isStar = isStar,
            remark = remark,
            nickname = nickname,
            alias = alias,
            region = region,
            signature = signature,
            avatarBitmap = avatarBitmap,
            avatarSourceId = avatarSourceId,
            avatarViewRef = avatarViewRef,
            momentsThumbs = momentsThumbs,
            sendMsgTarget = sendMsgTarget,
            callTarget = callTarget,
            momentsTarget = momentsTarget,
            moreInfoTarget = moreInfoTarget,
            hasAddFriendRow = hasAddFriendRow
        )
    }

    private fun snapshotMediaViewToBitmap(v: View): Bitmap? {
        val d = extractViewDrawable(v)
        if (d is BitmapDrawable) {
            val b = d.bitmap
            if (b != null && !b.isRecycled && b.width > 4 && b.height > 4) {
                return b
            }
        }
        val w = max(v.width, v.measuredWidth).coerceIn(32, 320)
        val h = max(v.height, v.measuredHeight).coerceIn(32, 320)
        if (w <= 0 || h <= 0) return null
        return try {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            if (d != null) {
                val origBounds = d.copyBounds()
                d.setBounds(0, 0, w, h)
                d.draw(canvas)
                if (!origBounds.isEmpty) d.bounds = origBounds
            } else {
                v.draw(canvas)
            }

            val mid = bmp.getPixel(w / 2, h / 2)
            val tl = bmp.getPixel(w / 4, h / 4)
            val br = bmp.getPixel((w * 3) / 4, (h * 3) / 4)
            if (Color.alpha(mid) == 0 && Color.alpha(tl) == 0 && Color.alpha(br) == 0) {
                bmp.recycle()
                null
            } else {
                bmp
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractViewDrawable(v: View): Drawable? {
        if (v is ImageView) return v.drawable
        return try {
            val m = findMethodInHierarchy(v.javaClass, "getDrawable")
            m?.isAccessible = true
            m?.invoke(v) as? Drawable
        } catch (_: Throwable) {
            null
        }
    }

    private fun hasVisibleSiblingBadge(mv: View): Boolean {
        val parent = mv.parent as? ViewGroup ?: return false
        for (i in 0 until parent.childCount) {
            val sibling = parent.getChildAt(i)
            if (sibling === mv) continue
            if (sibling is ImageView && sibling.visibility == View.VISIBLE && sibling.width > 0 && sibling.width < mv.width) {
                return true
            }
        }
        return false
    }

    private fun dispatchNativeAction(
        activity: Activity,
        state: ProfileOverlayState,
        target: NativeActionTarget,
        label: String
    ) {
        val listView = state.nativeListRef?.get()
        val rowView = target.rowViewRef?.get()
        if (rowView != null && (label == "发消息" || label == "音视频通话")) {
            val clickable = findBestClickableChild(rowView, label)
            if (clickable != null && clickable.performClick()) {
                DxLog.i(TAG, "Dispatched '$label' via clickable child")
                return
            }
        }

        if (target.prefObj != null) {
            try {
                val prefScreen = extractPreferenceScreen(activity)
                val method = findOnPreferenceTreeClick(activity.javaClass)
                if (method != null && prefScreen != null) {
                    method.isAccessible = true
                    val handled = method.invoke(activity, prefScreen, target.prefObj) as? Boolean ?: false
                    if (handled) {
                        DxLog.i(TAG, "Dispatched '$label' via onPreferenceTreeClick(key=${target.key})")
                        return
                    }
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "onPreferenceTreeClick('$label') failed: ${t.message}")
            }
        }

        if (listView != null && target.position >= 0) {
            try {
                val id = listView.adapter?.getItemId(target.position) ?: target.position.toLong()
                val v = rowView ?: listView.getChildAt(target.position - listView.firstVisiblePosition) ?: View(activity)
                if (listView.performItemClick(v, target.position, id)) {
                    DxLog.i(TAG, "Dispatched '$label' via listView.performItemClick(pos=${target.position})")
                    return
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "performItemClick('$label') failed: ${t.message}")
            }
        }

        if (rowView != null && rowView.performClick()) {
            DxLog.i(TAG, "Dispatched '$label' via rowView.performClick")
        }
    }

    private fun openNativeProfileSettings(activity: Activity, state: ProfileOverlayState, wxid: String) {

        try {
            val intent = Intent().setClassName(activity.packageName, PROFILE_SETTING_UI).apply {
                putExtra("Contact_User", wxid)
            }
            activity.startActivity(intent)
            DxLog.i(TAG, "Opened ProfileSettingUI directly for $wxid")
            return
        } catch (t: Throwable) {
            DxLog.w(TAG, "Direct ProfileSettingUI start failed, falling back to native menu: ${t.message}")
        }
        val ab = state.nativeActionBarRef?.get() as? ViewGroup
        if (ab != null) {
            val moreBtn = findNativeMoreActionView(ab)
            if (moreBtn != null) {
                try {
                    if (moreBtn.performClick()) {
                        DxLog.i(TAG, "Opened native settings via ActionBar '...' button")
                        return
                    }
                } catch (_: Throwable) {
                }
            }
        }
        Toast.makeText(activity, "打开资料设置失败", Toast.LENGTH_SHORT).show()
    }

    private fun toggleStarFriend(
        activity: Activity,
        state: ProfileOverlayState,
        data: ScrapedProfileData,
        wantStar: Boolean
    ) {
        val contact = fetchFreshContactFromStorage(activity, data.wxid)
            ?: data.contactObj
            ?: extractContactObject(activity)
        if (contact == null) {
            Toast.makeText(activity, "未能读取联系人对象", Toast.LENGTH_SHORT).show()
            return
        }
        val cl = hostClassLoaderRef ?: contact.javaClass.classLoader ?: activity.classLoader
        val logicCandidates = resolveContactStorageLogicCandidates()

        val primaryNames = if (wantStar) listOf("r0", "q0", "s0") else listOf("C0", "B0", "D0")
        val fallbackNames = if (wantStar) listOf("C0", "B0") else listOf("r0", "q0")

        var succeeded = false
        for (clsName in logicCandidates) {
            val logicCls = try { cl.loadClass(clsName) } catch (_: Throwable) { continue }
            for (methodName in primaryNames + fallbackNames) {
                val m = findStaticContactVoidMethod(logicCls, methodName, contact.javaClass) ?: continue
                try {
                    m.isAccessible = true
                    m.invoke(null, contact)

                    val freshAfter = fetchFreshContactFromStorage(activity, data.wxid) ?: contact
                    val afterStar = (readContactType(freshAfter, null) and CONTACT_TYPE_STAR_BIT) != 0
                    if (afterStar == wantStar) {
                        succeeded = true
                        DxLog.i(TAG, "Star toggled via $clsName#$methodName -> wantStar=$wantStar (verified fresh DB bit 0x40)")
                        break
                    } else {
                        DxLog.w(TAG, "Candidate $clsName#$methodName left fresh star=$afterStar (wanted $wantStar)")
                    }
                } catch (t: Throwable) {
                    DxLog.w(TAG, "Star call $clsName#$methodName failed: ${t.message}")
                }
            }
            if (succeeded) break
        }

        if (succeeded) {
            Toast.makeText(
                activity,
                if (wantStar) "已设为星标朋友" else "已取消星标朋友",
                Toast.LENGTH_SHORT
            ).show()
            state.lastSyncMs = 0L
            syncFromNative(activity, force = true)
        } else {
            Toast.makeText(activity, "星标切换暂未适配当前版本，请点击「更多资料设置」操作", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolveContactStorageLogicCandidates(): LinkedHashSet<String> = LinkedHashSet<String>().apply {
        addAll(WeChatRealDataProvider.resolveTagCandidates("MicroMsg.ContactStorageLogic"))
        add("w41.e2")
        add("l41.d2")
        add("o61.e2")
    }

    private fun fetchFreshContactFromStorage(activity: Activity, wxid: String): Any? {
        if (wxid.isBlank()) return null
        val cl = hostClassLoaderRef ?: activity.classLoader
        for (clsName in resolveContactStorageLogicCandidates()) {
            val logicCls = try { cl.loadClass(clsName) } catch (_: Throwable) { continue }
            val getter = try {
                logicCls.declaredMethods.firstOrNull { m ->
                    Modifier.isStatic(m.modifiers) &&
                        m.parameterTypes.size == 1 &&
                        m.parameterTypes[0] == String::class.java &&
                        m.returnType.name.startsWith("com.tencent.mm.storage.") &&
                        isContactClass(m.returnType)
                }
            } catch (_: Throwable) {
                null
            }
            if (getter != null) {
                try {
                    getter.isAccessible = true
                    val c = getter.invoke(null, wxid)
                    if (c != null) return c
                } catch (_: Throwable) {
                }
            }
        }
        return null
    }

    private fun isContactClass(cls: Class<*>): Boolean {
        var c: Class<*>? = cls
        while (c != null && c != Any::class.java) {
            if (c.name.startsWith("com.tencent.mm.contact.")) return true
            c = c.superclass
        }
        return false
    }

    private fun findStaticContactVoidMethod(logicCls: Class<*>, name: String, contactCls: Class<*>): Method? {
        return try {
            logicCls.declaredMethods.firstOrNull { m ->
                m.name == name &&
                    Modifier.isStatic(m.modifiers) &&
                    m.returnType == Void.TYPE &&
                    m.parameterTypes.size == 1 &&
                    m.parameterTypes[0].isAssignableFrom(contactCls)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun copyToClipboard(context: Context, label: String, value: String) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            cm?.setPrimaryClip(ClipData.newPlainText("DX $label", value))
            Toast.makeText(context, "已复制 $label: $value", Toast.LENGTH_SHORT).show()
            DxLog.i(TAG, "Copied $label=$value")
        } catch (t: Throwable) {
            DxLog.w(TAG, "Clipboard copy failed: ${t.message}")
        }
    }

    private data class LvBuffInfo(
        val signature: String,
        val province: String,
        val city: String
    )

    private fun extractContactObject(activity: Activity): Any? {
        var cls: Class<*>? = activity.javaClass
        while (cls != null && cls != Any::class.java) {
            for (f in cls.declaredFields) {
                try {
                    if (Modifier.isStatic(f.modifiers)) continue
                    val tName = f.type.name
                    if (tName.startsWith("com.tencent.mm.storage.") || tName.startsWith("com.tencent.mm.contact.")) {
                        f.isAccessible = true
                        val v = f.get(activity) ?: continue
                        if (isContactClass(v.javaClass)) return v
                    }
                } catch (_: Throwable) {
                }
            }
            cls = cls.superclass
        }
        return null
    }

    private fun extractContentValues(contact: Any?): ContentValues? {
        if (contact == null) return null
        return try {
            val m = findMethodInHierarchy(contact.javaClass, "convertTo")
            m?.isAccessible = true
            m?.invoke(contact) as? ContentValues
        } catch (_: Throwable) {
            null
        }
    }

    private fun readContactType(contact: Any?, cv: ContentValues?): Int {
        if (contact != null) {
            try {
                val m = findMethodInHierarchy(contact.javaClass, "getType")
                if (m != null) {
                    m.isAccessible = true
                    val v = m.invoke(contact) as? Int
                    if (v != null) return v
                }
            } catch (_: Throwable) {
            }
        }
        return cv?.getAsInteger("type") ?: 0
    }

    private fun extractSignatureFromContact(contact: Any?, lvInfo: LvBuffInfo?): String {
        if (contact != null) {
            val direct = readStringFieldInHierarchy(contact, "field_signature")
            if (!direct.isNullOrBlank()) return direct.trim()
        }
        if (lvInfo != null && lvInfo.signature.isNotBlank()) return lvInfo.signature
        if (contact != null) {
            val vField = readStringFieldOnBaseContact(contact, "V")
            if (!vField.isNullOrBlank() && !vField.startsWith("http") && !vField.startsWith("v3_") && vField.length <= 200) {
                return vField.trim()
            }
        }
        return ""
    }

    private fun parseLvBuffInfo(buf: ByteArray?): LvBuffInfo? {
        if (buf == null || buf.size <= 16 || buf[0] != 0x7B.toByte()) return null
        try {
            var pos = 1
            fun readInt(): Int? {
                if (pos + 4 > buf.size) return null
                val v = ((buf[pos].toInt() and 0xFF) shl 24) or
                    ((buf[pos + 1].toInt() and 0xFF) shl 16) or
                    ((buf[pos + 2].toInt() and 0xFF) shl 8) or
                    (buf[pos + 3].toInt() and 0xFF)
                pos += 4
                return v
            }
            fun readLong(): Long? {
                if (pos + 8 > buf.size) return null
                var v = 0L
                for (i in 0 until 8) {
                    v = (v shl 8) or (buf[pos + i].toLong() and 0xFFL)
                }
                pos += 8
                return v
            }
            fun readString(): String? {
                if (pos + 2 > buf.size) return null
                val len = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
                pos += 2
                if (len < 0 || pos + len > buf.size) return null
                val s = String(buf, pos, len, Charsets.UTF_8)
                pos += len
                return s
            }
            readInt() ?: return null
            readInt() ?: return null
            readString() ?: return null
            readLong() ?: return null
            readString() ?: return null
            readString() ?: return null
            readInt() ?: return null
            readString() ?: return null
            readInt() ?: return null
            val sig = readString()?.trim().orEmpty().take(300)
            val prov = readString()?.trim().orEmpty().take(48)
            val city = readString()?.trim().orEmpty().take(48)
            return LvBuffInfo(sig, prov, city)
        } catch (_: Throwable) {
            return null
        }
    }

    private fun readStringFieldInHierarchy(obj: Any, fieldName: String): String? {
        var c: Class<*>? = obj.javaClass
        while (c != null && c != Any::class.java) {
            try {
                val f = c.getDeclaredField(fieldName)
                f.isAccessible = true
                val v = f.get(obj) as? String
                if (v != null) return v
            } catch (_: Throwable) {
            }
            c = c.superclass
        }
        return null
    }

    private fun readStringFieldOnBaseContact(obj: Any, fieldName: String): String? {
        var c: Class<*>? = obj.javaClass
        while (c != null && c != Any::class.java) {
            if (c.name.startsWith("com.tencent.mm.contact.")) {
                val base = c.superclass ?: return null
                return try {
                    val f = base.getDeclaredField(fieldName)
                    if (f.type == String::class.java) {
                        f.isAccessible = true
                        f.get(obj) as? String
                    } else null
                } catch (_: Throwable) {
                    null
                }
            }
            c = c.superclass
        }
        return null
    }

    private fun extractPreferenceScreen(activity: Activity): Any? {
        try {
            val m = findMethodInHierarchy(activity.javaClass, "getPreferenceScreen")
            if (m != null) {
                m.isAccessible = true
                val res = m.invoke(activity)
                if (res != null) return res
            }
        } catch (_: Throwable) {
        }
        var cls: Class<*>? = activity.javaClass
        while (cls != null && cls != Any::class.java) {
            for (f in cls.declaredFields) {
                if (f.type.name.startsWith("com.tencent.mm.ui.base.preference.")) {
                    try {
                        f.isAccessible = true
                        val v = f.get(activity)
                        if (v != null) return v
                    } catch (_: Throwable) {
                    }
                }
            }
            cls = cls.superclass
        }
        return null
    }

    private fun findOnPreferenceTreeClick(cls: Class<*>): Method? {
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            for (m in cur.declaredMethods) {
                if (m.name == "onPreferenceTreeClick" && m.parameterTypes.size == 2) {
                    return m
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun readPreferenceKey(pref: Any?): String? {
        if (pref == null) return null
        return try {
            val m = findMethodInHierarchy(pref.javaClass, "getKey")
            m?.isAccessible = true
            m?.invoke(pref) as? String
        } catch (_: Throwable) {
            readStringFieldInHierarchy(pref, "mKey")
        }
    }

    private fun readPreferenceTitle(pref: Any?): String? {
        if (pref == null) return null
        return try {
            val m = findMethodInHierarchy(pref.javaClass, "getTitle")
            m?.isAccessible = true
            (m?.invoke(pref) as? CharSequence)?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun readPreferenceSummary(pref: Any?): String? {
        if (pref == null) return null
        return try {
            val m = findMethodInHierarchy(pref.javaClass, "getSummary")
            m?.isAccessible = true
            (m?.invoke(pref) as? CharSequence)?.toString()
        } catch (_: Throwable) {
            null
        }
    }

    private fun findMethodInHierarchy(cls: Class<*>, name: String): Method? {
        var cur: Class<*>? = cls
        while (cur != null && cur != Any::class.java) {
            try {
                return cur.getDeclaredMethod(name)
            } catch (_: NoSuchMethodException) {
            }
            cur = cur.superclass
        }
        return null
    }

    private fun findNativeListView(root: View): ListView? {
        if (root.tag == FriendProfileCardRenderer.TAG_OVERLAY) return null
        if (root is ListView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findNativeListView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun findActionBarContainer(root: View): View? {
        if (root.tag == FriendProfileCardRenderer.TAG_OVERLAY) return null
        if (root.javaClass.name.contains("ActionBarContainer")) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findActionBarContainer(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun findNativeMoreActionView(bar: ViewGroup): View? {
        var rightmostClickable: View? = null
        var maxRight = -1
        fun scan(v: View) {
            if (v.visibility != View.VISIBLE) return
            val cd = v.contentDescription?.toString().orEmpty()
            val cls = v.javaClass.simpleName
            if (cd.contains("更多") || cd.contains("设置") || cls.contains("ActionMenuItemView") || cls.contains("OverflowMenuButton")) {
                if (v.isClickable) {
                    val loc = IntArray(2)
                    v.getLocationOnScreen(loc)
                    if (loc[0] > maxRight) {
                        maxRight = loc[0]
                        rightmostClickable = v
                    }
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) scan(v.getChildAt(i))
            }
        }
        scan(bar)
        return rightmostClickable
    }

    private fun findBestClickableChild(root: View, label: String): View? {
        var matchedTextView: View? = null
        fun scan(v: View) {
            if (matchedTextView != null) return
            if (v is TextView && v.text?.toString()?.trim() == label) {
                var p: View? = v
                while (p != null && p !== root) {
                    if (p.isClickable && p.hasOnClickListeners()) {
                        matchedTextView = p
                        return
                    }
                    p = p.parent as? View
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) scan(v.getChildAt(i))
            }
        }
        scan(root)
        if (matchedTextView != null) return matchedTextView
        if (root.isClickable && root.hasOnClickListeners()) return root
        return null
    }

    private fun collectRowContent(
        v: View,
        texts: MutableList<Pair<TextView, String>>,
        mediaViews: MutableList<View>
    ) {
        if (v.visibility == View.GONE) return
        val clsName = v.javaClass.name
        when {
            v is TextView -> {
                val s = v.text?.toString()?.trim().orEmpty()
                if (s.isNotEmpty()) texts.add(v to s)
            }
            v is ImageView || clsName.contains("QDisFadeImageView") || clsName.contains("QImageView") -> {
                mediaViews.add(v)
            }
            v is ViewGroup -> {
                for (i in 0 until v.childCount) {
                    collectRowContent(v.getChildAt(i), texts, mediaViews)
                }
            }
        }
    }
}
