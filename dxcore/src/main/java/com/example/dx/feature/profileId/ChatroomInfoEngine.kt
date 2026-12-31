package com.example.dx.feature.profileId

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.feature.profileId.ChatroomInfoCardRenderer.ChatroomOverlayState
import com.example.dx.feature.profileId.ChatroomInfoCardRenderer.MemberTile
import com.example.dx.feature.profileId.ChatroomInfoCardRenderer.MemberTileKind
import com.example.dx.feature.profileId.ChatroomInfoCardRenderer.PrefEntry
import com.example.dx.feature.profileId.ChatroomInfoCardRenderer.ScrapedRoomData
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

internal object ChatroomInfoEngine {

    private const val TAG = "ChatroomInfo"
    private const val CHATROOM_INFO_UI = "com.tencent.mm.chatroom.ui.ChatroomInfoUI"
    internal const val TAG_OVERLAY = "dx_chatroom_info_overlay"

    @Volatile
    private var configRef: DxConfig? = null

    @Volatile
    private var hostClassLoaderRef: ClassLoader? = null

    private val stateByActivity: MutableMap<Activity, ChatroomOverlayState> =
        Collections.synchronizedMap(WeakHashMap())

    fun install(config: DxConfig, hooker: DxHooker, classLoader: ClassLoader) {
        configRef = config
        hostClassLoaderRef = classLoader
        try {
            val cls = classLoader.loadClass(CHATROOM_INFO_UI)
            val onResume = ChatroomPreferenceBridge.findMethodInHierarchy(cls, "onResume")
            if (onResume != null) {
                hooker.hook("global_bg", "dx.chatroom-info.on-resume", onResume) { chain ->
                    val res = chain.proceed()
                    val act = chain.thisObject as? Activity
                    if (act != null && isEnabled()) {
                        val decor = act.window?.decorView
                        decor?.post {
                            try {
                                val st = stateByActivity[act]
                                if (st != null) {
                                    st.lastSyncMs = 0L
                                    syncFromNative(act, force = true)
                                }
                            } catch (_: Throwable) {
                            }
                        }
                        decor?.postDelayed({
                            try {
                                if (!act.isFinishing && !act.isDestroyed && isEnabled()) {
                                    syncFromNative(act, force = true)
                                }
                            } catch (_: Throwable) {
                            }
                        }, 320L)
                    }
                    res
                }
            }
            DxLog.i(TAG, "ChatroomInfoEngine hooks installed on ChatroomInfoUI")
        } catch (t: Throwable) {
            DxLog.w(TAG, "ChatroomInfoEngine hook install skipped: ${t.message}")
        }
    }

    fun isEnabled(cfg: DxConfig? = configRef): Boolean {
        val c = cfg ?: return false
        return c.isFeatureEnabled("global_bg") && c.isChatroomInfoCardEnabled()
    }

    fun isChatroomInfoActivity(activity: Activity?): Boolean =
        activity?.javaClass?.name == CHATROOM_INFO_UI

    fun isChatroomInfoActivityName(className: String?): Boolean =
        className == CHATROOM_INFO_UI

    fun applyIfEligible(
        activity: Activity,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean
    ) {
        if (!isChatroomInfoActivity(activity)) return
        configRef = config
        if (!isEnabled(config)) {
            detach(activity)
            return
        }
        val state = ensureOverlay(activity) ?: return
        ChatroomInfoCardRenderer.applyTopBarTheme(activity, state, config, scheme, isDark)
        syncFromNative(activity, force = true)
        val decor = activity.window?.decorView ?: return
        for (delay in longArrayOf(120L, 380L, 850L, 1600L)) {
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
        if (!isChatroomInfoActivity(activity)) return
        configRef = config
        if (!isEnabled(config)) {
            if (stateByActivity.containsKey(activity)) detach(activity)
            return
        }
        val state = stateByActivity[activity] ?: ensureOverlay(activity) ?: return
        val themeChanged = ChatroomInfoCardRenderer.applyTopBarTheme(activity, state, config, scheme, isDark)
        ChatroomInfoCardRenderer.syncTopInset(activity, state)

        if (state.activeOverlayShown) {
            ChatroomInfoCardRenderer.suppressNativeChrome(state)
        }

        val now = SystemClock.uptimeMillis()

        if (now < state.switchAnimLockUntilMs) return
        val ageMs = now - state.createdAtMs
        val intervalMs = when {
            ageMs < 2500L -> 220L
            ageMs < 6000L -> 650L
            else -> 1800L
        }
        if (themeChanged || now - state.lastSyncMs >= intervalMs) {
            syncFromNative(activity, force = themeChanged)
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

    private fun ensureOverlay(activity: Activity): ChatroomOverlayState? {
        stateByActivity[activity]?.let { return it }
        val state = ChatroomInfoCardRenderer.createAndMountOverlay(
            activity = activity,
            onBackClick = {
                try {
                    activity.onBackPressed()
                } catch (_: Throwable) {
                    activity.finish()
                }
            },
            onSearchClick = { st ->
                ChatroomPreferenceBridge.triggerSearchAction(activity, st)
            }
        ) ?: return null
        stateByActivity[activity] = state
        return state
    }

    private fun syncFromNative(activity: Activity, force: Boolean) {
        val state = stateByActivity[activity] ?: return
        val cfg = configRef ?: return
        state.lastSyncMs = SystemClock.uptimeMillis()

        val decor = activity.window?.decorView as? ViewGroup ?: return
        val listView = state.nativeListRef?.get() ?: ChatroomPreferenceBridge.findNativeListView(decor)?.also {
            state.nativeListRef = WeakReference(it)
        }
        val actionBar = state.nativeActionBarRef?.get() ?: ChatroomPreferenceBridge.findNativeActionBar(decor)?.also {
            state.nativeActionBarRef = WeakReference(it)
        }
        if (listView == null) return

        val data = scrapeRoomData(activity, state, listView, actionBar)

        if (data.members.isEmpty() && data.prefs.isEmpty()) return

        state.lastData = data
        state.activeOverlayShown = true
        ChatroomInfoCardRenderer.suppressNativeChrome(state)

        if (state.titleTv.text?.toString() != data.title) {
            state.titleTv.text = data.title
        }
        state.searchPill.visibility = if (
            data.searchPref != null || ChatroomPreferenceBridge.findNativeSearchActionView(actionBar) != null
        ) {
            View.VISIBLE
        } else {
            View.GONE
        }

        val showRoomId = cfg.isFeatureEnabled("chatroom_id")
        val sig = ChatroomInfoCardRenderer.buildRenderSignature(data, state.activeThemeHash, showRoomId)
        if (!force && sig == state.lastRenderSig) return
        state.lastRenderSig = sig

        val structSig = ChatroomInfoCardRenderer.buildStructuralSignature(data, state.activeThemeHash, showRoomId)
        if (structSig == state.lastStructuralSig && state.switchViewsById.isNotEmpty()) {
            var allUpdatedInPlace = true
            for (p in data.prefs) {
                if (p.isCheckbox) {
                    val idKey = if (p.key.isNotBlank()) p.key else p.title
                    val existingSw = state.switchViewsById[idKey]
                    if (existingSw != null) {
                        if (existingSw.isChecked != p.isChecked) {
                            existingSw.setChecked(p.isChecked, animate = true)
                        }
                    } else {
                        allUpdatedInPlace = false
                        break
                    }
                }
            }
            if (allUpdatedInPlace) return
        }
        state.lastStructuralSig = structSig

        val isDark = try {
            com.example.dx.feature.globalBg.GlobalBgFeature.isEffectiveDarkMode(activity, cfg)
        } catch (_: Throwable) {
            com.example.dx.infra.DxHostBaseSdk.isEffectiveDarkMode(activity)
        }
        val scheme = com.example.dx.feature.globalBg.GlobalBgFeature.resolveMonetScheme(activity, cfg)
        val palette = ChatroomInfoCardRenderer.resolvePalette(activity, cfg, scheme, isDark)
        ChatroomInfoCardRenderer.rebuildCards(
            activity = activity,
            state = state,
            data = data,
            p = palette,
            cfg = cfg,
            onPrefClick = { entry ->
                ChatroomPreferenceBridge.dispatchPreferenceClick(activity, state, entry)
            },
            onSwitchToggle = { entry, targetChecked ->
                ChatroomPreferenceBridge.toggleNativeCheckBoxPreference(
                    activity = activity,
                    state = state,
                    entry = entry,
                    targetChecked = targetChecked,
                    onPostSync = { syncFromNative(activity, force = true) }
                )
            }
        )
    }

    private fun scrapeRoomData(
        activity: Activity,
        state: ChatroomOverlayState,
        listView: ListView,
        actionBar: View?
    ): ScrapedRoomData {
        val dp = activity.resources.displayMetrics.density
        val title = scrapeTitle(activity, actionBar)
        val roomId = activity.intent?.getStringExtra("RoomInfo_Id")
            ?: activity.intent?.getStringExtra("Chat_User")
            ?: ""

        val members = ArrayList<MemberTile>()
        val seenCells = HashSet<Int>()
        for (i in 0 until listView.childCount) {
            val row = listView.getChildAt(i) as? ViewGroup ?: continue
            extractMemberRowTiles(row, dp, members, seenCells)
        }

        val prefs = ArrayList<PrefEntry>()
        var moreMembersPref: PrefEntry? = null
        var searchPref: PrefEntry? = null

        val rawAdapter = listView.adapter
        val count = rawAdapter?.count ?: 0
        val firstVis = listView.firstVisiblePosition
        val lastVis = listView.lastVisiblePosition

        val knownTitles = setOf(
            "群聊名称", "群二维码", "群公告", "群管理", "备注", "群备注",
            "查找聊天记录", "查找聊天内容", "消息免打扰", "折叠该聊天", "以下消息仍通知",
            "置顶聊天", "保存到通讯录", "我在群里的昵称", "显示群成员昵称",
            "设置当前聊天背景", "清空聊天记录", "投诉", "退出群聊", "删除并退出"
        )

        for (pos in 0 until count) {
            val item = try { rawAdapter.getItem(pos) } catch (_: Throwable) { null } ?: continue
            val clsName = item.javaClass.name
            if (clsName.contains("Category") ||
                clsName.contains("ContactListExpandPreference") ||
                clsName.contains("ContactListCustomPreference")
            ) {
                continue
            }
            val key = ChatroomPreferenceBridge.readPrefKey(item)
            if (key.startsWith("roominfo_contact_anchor") ||
                key == "room_header_divider" ||
                key == "chatroom_bottom_pc" ||
                key.contains("small_category")
            ) {
                continue
            }

            val mountedRow = if (pos in firstVis..lastVis) {
                listView.getChildAt(pos - firstVis)
            } else {
                null
            }

            val boundRow = mountedRow ?: try {
                rawAdapter.getView(pos, null, listView)
            } catch (_: Throwable) {
                null
            }

            var titleStr = boundRow?.findViewById<TextView>(android.R.id.title)?.text?.toString()?.trim().orEmpty()
            if (titleStr.isBlank()) titleStr = ChatroomPreferenceBridge.readPrefTitle(item).trim()
            var summaryStr = boundRow?.findViewById<TextView>(android.R.id.summary)?.text?.toString()?.trim().orEmpty()
            if (summaryStr.isBlank()) summaryStr = ChatroomPreferenceBridge.readPrefSummary(item).trim()
            var valueStr = ""

            if (boundRow != null) {
                val texts = ChatroomPreferenceBridge.collectVisibleTexts(boundRow)
                if (titleStr.isBlank() && texts.isNotEmpty()) {

                    titleStr = texts.firstOrNull { it in knownTitles } ?: texts[0]
                }
                val extras = texts.filter { it.isNotBlank() && it != titleStr && it != summaryStr }
                if (extras.isNotEmpty()) {
                    val extraJoined = extras.joinToString("\n")
                    if (titleStr.contains("群公告") || titleStr.contains("以下消息仍通知") || extraJoined.length > 22) {
                        if (summaryStr.isBlank()) summaryStr = extraJoined
                    } else {
                        valueStr = extras.last()
                    }
                }
            }

            if (valueStr in knownTitles && titleStr !in knownTitles) {
                val tmp = titleStr
                titleStr = valueStr
                valueStr = tmp
            }

            if (summaryStr.isBlank() && (key == "room_card" || titleStr.contains("群公告"))) {
                summaryStr = ChatroomPreferenceBridge.scrapeLongCharSequenceField(item, exclude = titleStr)
            }

            if (valueStr.isBlank() && summaryStr.isNotBlank() &&
                !titleStr.contains("群公告") && !titleStr.contains("以下消息仍通知") &&
                summaryStr.length <= 26 && !summaryStr.contains('\n')
            ) {
                valueStr = summaryStr
                summaryStr = ""
            }
            if (titleStr.isBlank()) continue

            val isMoreMembers = key == "see_room_member" ||
                titleStr.contains("更多群成员") ||
                titleStr.contains("查看全部群成员") ||
                titleStr.contains("View All Group Members", ignoreCase = true)

            val isSearch = key == "room_search_chatting_content" ||
                titleStr == "查找聊天记录" ||
                titleStr == "查找聊天内容" ||
                titleStr.equals("Search Chat History", ignoreCase = true)

            val isCheckbox = ChatroomPreferenceBridge.isCheckBoxPreference(item, boundRow)
            val isChecked = if (isCheckbox) ChatroomPreferenceBridge.readPrefChecked(item, boundRow) else false
            val isDanger = key == "del_selector_btn" ||
                key.contains("del_quit") ||
                titleStr.contains("退出群聊") ||
                titleStr.contains("删除并退出") ||
                titleStr.contains("解散该群") ||
                titleStr.contains("Leave Group", ignoreCase = true)

            val entry = PrefEntry(
                position = pos,
                key = key,
                title = titleStr,
                valueText = valueStr,
                subtitleText = summaryStr,
                isCheckbox = isCheckbox,
                isChecked = isChecked,
                isDanger = isDanger,
                isMoreMembers = isMoreMembers,
                prefObj = item,
                rowViewRef = (mountedRow ?: boundRow)?.let { WeakReference(it) }
            )

            when {
                isMoreMembers -> moreMembersPref = entry
                isSearch -> searchPref = entry
                else -> prefs.add(entry)
            }
        }

        if (!state.loggedScrapeOnce && prefs.isNotEmpty()) {
            state.loggedScrapeOnce = true
            val summary = prefs.joinToString(", ") {
                if (it.isCheckbox) "${it.title}[sw=${it.isChecked}]" else "${it.title}(${it.valueText.take(10)})"
            }
            DxLog.i(TAG, "Scraped title='$title' members=${members.size} prefs(${prefs.size}): $summary")
        }

        return ScrapedRoomData(
            title = title,
            roomId = roomId,
            members = members,
            moreMembersPref = moreMembersPref,
            searchPref = searchPref,
            prefs = prefs
        )
    }

    private fun scrapeTitle(activity: Activity, actionBar: View?): String {
        if (actionBar is ViewGroup) {
            val texts = ChatroomPreferenceBridge.collectVisibleTexts(actionBar)
            val best = texts.firstOrNull { t ->
                (t.contains("聊天信息") || t.contains("群聊信息") || t.contains("Chat Info", ignoreCase = true)) &&
                    !t.contains("群ID")
            }
            if (!best.isNullOrBlank()) return best
        }
        val actTitle = activity.title?.toString()?.trim().orEmpty()
        if (actTitle.isNotBlank() && !actTitle.contains("群ID")) return actTitle
        return "聊天信息"
    }

    private fun extractMemberRowTiles(
        row: ViewGroup,
        dp: Float,
        out: MutableList<MemberTile>,
        seenCells: MutableSet<Int>
    ) {
        if (row.childCount == 0 || row.visibility != View.VISIBLE) return

        var foundAvatarCells = 0
        val candidateCells = ArrayList<ViewGroup>()
        for (i in 0 until row.childCount) {
            val cell = row.getChildAt(i) as? ViewGroup ?: continue
            if (cell.visibility != View.VISIBLE) continue
            val img = findAvatarImageViewInCell(cell, dp)
            if (img != null) {
                foundAvatarCells++
                candidateCells.add(cell)
            }
        }
        if (foundAvatarCells == 0) return

        var seenBlankActionTiles = out.count { it.kind != MemberTileKind.MEMBER }
        for (cell in candidateCells) {
            val idHash = System.identityHashCode(cell)
            if (!seenCells.add(idHash)) continue
            val img = findAvatarImageViewInCell(cell, dp) ?: continue
            val texts = ChatroomPreferenceBridge.collectVisibleTexts(cell)
            val nick = texts.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            val desc = buildString {
                cell.contentDescription?.let { append(it).append(' ') }
                img.contentDescription?.let { append(it) }
            }

            val kind = when {
                desc.contains("删除") || desc.contains("移除") || desc.contains("Remove", ignoreCase = true) ->
                    MemberTileKind.REMOVE
                desc.contains("添加") || desc.contains("邀请") || desc.contains("Add", ignoreCase = true) ->
                    MemberTileKind.INVITE
                nick.isBlank() -> {
                    seenBlankActionTiles++
                    if (seenBlankActionTiles == 1) MemberTileKind.INVITE else MemberTileKind.REMOVE
                }
                else -> MemberTileKind.MEMBER
            }

            val bmp = if (kind == MemberTileKind.MEMBER) {
                ChatroomInfoCardRenderer.extractDrawableBitmap(img.drawable)
            } else null
            val avatarKey = if (kind == MemberTileKind.MEMBER) {
                System.identityHashCode(img.drawable) xor (bmp?.let { it.width * 31 + it.height } ?: 0)
            } else {
                kind.ordinal
            }
            val clickTarget = if (img.isClickable) img else cell
            out.add(
                MemberTile(
                    kind = kind,
                    name = when (kind) {
                        MemberTileKind.INVITE -> "邀请"
                        MemberTileKind.REMOVE -> "移除"
                        MemberTileKind.MEMBER -> nick
                    },
                    avatarKey = avatarKey,
                    bitmap = bmp,
                    clickTargetRef = WeakReference(clickTarget)
                )
            )
        }
    }

    private fun findAvatarImageViewInCell(cell: ViewGroup, dp: Float): ImageView? {
        val stack = ArrayDeque<View>()
        stack.addLast(cell)
        var fallback: ImageView? = null
        while (stack.isNotEmpty()) {
            val v = stack.removeFirst()
            if (v.visibility != View.VISIBLE) continue
            if (v is ImageView) {
                val cls = v.javaClass.name
                val w = v.width
                val h = v.height
                val minPx = (34f * dp).toInt()
                val maxPx = (92f * dp).toInt()
                if (cls.contains("Avatar", ignoreCase = true) && w >= minPx) {
                    return v
                }
                if (w in minPx..maxPx && h in minPx..maxPx && kotlin.math.abs(w - h) <= (10f * dp).toInt()) {
                    if (fallback == null) fallback = v
                }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    stack.addLast(v.getChildAt(i))
                }
            }
        }
        return fallback
    }
}
