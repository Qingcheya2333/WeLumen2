package com.example.dx.feature.profileId

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import com.example.dx.ui.panel.MiuiPalette
import com.example.dx.ui.panel.MiuiSwitchView
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object ChatroomInfoCardRenderer {

    private const val TAG = "ChatroomInfo"

    internal enum class MemberTileKind { MEMBER, INVITE, REMOVE }

    internal data class MemberTile(
        val kind: MemberTileKind,
        val name: String,
        val avatarKey: Int,
        val bitmap: Bitmap?,
        val clickTargetRef: WeakReference<View>
    )

    internal data class PrefEntry(
        val position: Int,
        val key: String,
        val title: String,
        val valueText: String,
        val subtitleText: String,
        val isCheckbox: Boolean,
        val isChecked: Boolean,
        val isDanger: Boolean,
        val isMoreMembers: Boolean,
        val prefObj: Any,
        val rowViewRef: WeakReference<View>?
    )

    internal data class ScrapedRoomData(
        val title: String,
        val roomId: String,
        val members: List<MemberTile>,
        val moreMembersPref: PrefEntry?,
        val searchPref: PrefEntry?,
        val prefs: List<PrefEntry>
    )

    internal class ChatroomOverlayState(
        val overlayRoot: FrameLayout,
        val scrollView: ScrollView,
        val topBarHost: LinearLayout,
        val backPill: LinearLayout,
        val backIcon: DotLineIconView,
        val titleTv: TextView,
        val searchPill: LinearLayout,
        val searchIcon: DotLineIconView,
        val searchTv: TextView,
        val cardsHost: LinearLayout,
        var nativeListRef: WeakReference<ListView>? = null,
        var nativeActionBarRef: WeakReference<View>? = null,
        var lastData: ScrapedRoomData? = null,
        var lastRenderSig: String = "",
        var activeThemeHash: Int = 0,
        var lastSyncMs: Long = 0L,
        var createdAtMs: Long = SystemClock.uptimeMillis(),
        var activeOverlayShown: Boolean = false,
        var appliedTopInsetPx: Int = -1,
        var loggedScrapeOnce: Boolean = false,
        var initialScrollDone: Boolean = false,
        var switchAnimLockUntilMs: Long = 0L,
        var lastStructuralSig: String = "",
        val switchViewsById: HashMap<String, MiuiSwitchView> = HashMap()
    )

    internal data class DotLinePalette(
        val isDark: Boolean,
        val primary: Int,
        val onPrimary: Int,
        val onSurface: Int,
        val onSurfaceVar: Int,
        val cardBg: Int,
        val pillBg: Int,
        val pillSurface: Int,
        val borderColor: Int,
        val dividerColor: Int,
        val strokePx: Int,
        val dangerColor: Int
    )

    internal fun createAndMountOverlay(
        activity: Activity,
        onBackClick: () -> Unit,
        onSearchClick: (ChatroomOverlayState) -> Unit
    ): ChatroomOverlayState? {
        val decor = activity.window?.decorView as? ViewGroup ?: return null
        val mountParent = findMountParent(decor) ?: decor
        val dp = activity.resources.displayMetrics.density
        fun dpPx(v: Float): Int = (v * dp).roundToInt()

        val root = FrameLayout(activity).apply {
            tag = ChatroomInfoEngine.TAG_OVERLAY
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val scrollView = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_ALWAYS
            clipToPadding = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val cardsHost = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dpPx(12f), dpPx(6f), dpPx(12f), dpPx(38f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        scrollView.addView(cardsHost)
        root.addView(scrollView)

        val topBarHost = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(14f), dpPx(8f), dpPx(14f), dpPx(8f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }

        val backPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(12f), dpPx(8f), dpPx(16f), dpPx(8f))
            minimumHeight = dpPx(40f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dpPx(40f)
            )
        }
        val backIcon = DotLineIconView(activity, GlyphKind.BACK, Color.BLACK).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(18f), dpPx(18f)).apply {
                marginEnd = dpPx(5f)
            }
        }
        val titleTv = TextView(activity).apply {
            text = "聊天信息"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        backPill.addView(backIcon)
        backPill.addView(titleTv)

        val topSpacer = View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val searchPill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(14f), dpPx(8f), dpPx(15f), dpPx(8f))
            minimumHeight = dpPx(40f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dpPx(40f)
            )
        }
        val searchIcon = DotLineIconView(activity, GlyphKind.SEARCH, Color.BLACK).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(17f), dpPx(17f)).apply {
                marginEnd = dpPx(5f)
            }
        }
        val searchTv = TextView(activity).apply {
            text = "查找"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 1
        }
        searchPill.addView(searchIcon)
        searchPill.addView(searchTv)

        topBarHost.addView(backPill)
        topBarHost.addView(topSpacer)
        topBarHost.addView(searchPill)
        root.addView(topBarHost)

        val state = ChatroomOverlayState(
            overlayRoot = root,
            scrollView = scrollView,
            topBarHost = topBarHost,
            backPill = backPill,
            backIcon = backIcon,
            titleTv = titleTv,
            searchPill = searchPill,
            searchIcon = searchIcon,
            searchTv = searchTv,
            cardsHost = cardsHost
        )

        backPill.setOnClickListener { onBackClick() }
        searchPill.setOnClickListener { onSearchClick(state) }

        mountParent.addView(root)
        DxFontManager.applyToViewTree(root)
        syncTopInset(activity, state)
        return state
    }

    private fun findMountParent(decor: ViewGroup): ViewGroup? {

        val abOverlay = ChatroomPreferenceBridge.findFirstByClassName(decor, "ActionBarOverlayLayout")
        val abParent = abOverlay?.parent as? FrameLayout
        if (abParent != null && !abParent.javaClass.simpleName.contains("SwipeBack")) {
            return abParent
        }
        return decor.findViewById<ViewGroup>(android.R.id.content) ?: decor
    }

    internal fun syncTopInset(activity: Activity, state: ChatroomOverlayState) {
        val statusH = resolveStatusBarHeight(activity)
        val dp = activity.resources.displayMetrics.density
        val loc = IntArray(2)
        state.overlayRoot.getLocationOnScreen(loc)
        val topInset = max(0, statusH - loc[1])
        val padTop = topInset + (6f * dp).roundToInt()
        if (state.appliedTopInsetPx == padTop) return
        state.appliedTopInsetPx = padTop
        val hp = (14f * dp).roundToInt()
        val vp = (8f * dp).roundToInt()
        state.topBarHost.setPadding(hp, padTop, hp, vp)

        val svLp = state.scrollView.layoutParams as? FrameLayout.LayoutParams
        val topBarBottom = padTop + (50f * dp).roundToInt()
        if (svLp != null && svLp.topMargin != topBarBottom) {
            svLp.topMargin = topBarBottom
            state.scrollView.layoutParams = svLp
        }
        val cardSide = (12f * dp).roundToInt()
        val cardTop = (4f * dp).roundToInt()
        val cardBot = (44f * dp).roundToInt()
        state.cardsHost.setPadding(cardSide, cardTop, cardSide, cardBot)
    }

    private fun resolveStatusBarHeight(activity: Activity): Int {
        val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (resId > 0) activity.resources.getDimensionPixelSize(resId) else 0
        return if (h > 0) h else (32f * activity.resources.displayMetrics.density).roundToInt()
    }

    internal fun suppressNativeChrome(state: ChatroomOverlayState) {
        state.nativeListRef?.get()?.let { lv ->
            if (lv.alpha != 0f) lv.alpha = 0f
        }
        state.nativeActionBarRef?.get()?.let { ab ->
            if (ab.alpha != 0f) ab.alpha = 0f
            if (ab.visibility == View.VISIBLE) ab.visibility = View.INVISIBLE
        }
    }

    internal fun resolvePalette(
        activity: Activity,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean
    ): DotLinePalette {
        val dp = activity.resources.displayMetrics.density
        val opPct = config.getMomentsCardOpacityPct().coerceIn(15, 100)
        val strokeLvl = config.getDotLineStrokeLevel()
        val primary = scheme?.primary ?: if (isDark) 0xFFF2F4F8.toInt() else 0xFF14161B.toInt()
        val onPrimary = scheme?.onPrimary ?: if (isDark) 0xFF111318.toInt() else Color.WHITE
        val onSurface = scheme?.onSurface ?: if (isDark) 0xFFF3F5F8.toInt() else 0xFF111318.toInt()
        val onSurfaceVar = scheme?.onSurfaceVariant ?: if (isDark) 0xFF96A0B0.toInt() else 0xFF666E7C.toInt()
        val cardBase = scheme?.cardSurface ?: if (isDark) 0xFF181B22.toInt() else 0xFFFFFFFF.toInt()
        val pillSurface = scheme?.searchPillSurface ?: if (isDark) 0xFF222631.toInt() else 0xFFEDF0F5.toInt()
        val outlineBase = scheme?.outlineVariant ?: if (isDark) 0xFF2E3442.toInt() else 0xFFD5DCE6.toInt()

        val cardAlpha = (opPct * 255 / 100).coerceIn(45, 255)
        val pillAlpha = (min(100, opPct + 8) * 255 / 100).coerceIn(65, 250)
        val borderAlpha = when (strokeLvl) {
            0 -> if (isDark) 0x3A else 0x45
            2 -> if (isDark) 0xC8 else 0xE0
            else -> if (isDark) 0x82 else 0xA2
        }
        val strokePx = max(1, (dp * when (strokeLvl) {
            0 -> 0.65f
            2 -> 1.35f
            else -> 1.0f
        }).roundToInt())

        return DotLinePalette(
            isDark = isDark,
            primary = primary,
            onPrimary = onPrimary,
            onSurface = onSurface,
            onSurfaceVar = onSurfaceVar,
            cardBg = withAlpha(cardBase, cardAlpha),
            pillBg = withAlpha(cardBase, pillAlpha),
            pillSurface = pillSurface,
            borderColor = withAlpha(outlineBase, borderAlpha),
            dividerColor = withAlpha(outlineBase, if (isDark) 0x55 else 0x62),
            strokePx = strokePx,
            dangerColor = if (isDark) 0xFFFF7B72.toInt() else 0xFFD93829.toInt()
        )
    }

    internal fun applyTopBarTheme(
        activity: Activity,
        state: ChatroomOverlayState,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean
    ): Boolean {
        val opPct = config.getMomentsCardOpacityPct()
        val strokeLvl = config.getDotLineStrokeLevel()
        val avPct = config.getGlobalAvatarRadiusPct().coerceIn(0, 50)
        val primary = scheme?.primary ?: if (isDark) 0xFFF2F4F8.toInt() else 0xFF14161B.toInt()
        val onSurface = scheme?.onSurface ?: if (isDark) 0xFFF3F5F8.toInt() else 0xFF111318.toInt()
        val cardBase = scheme?.cardSurface ?: if (isDark) 0xFF181B22.toInt() else 0xFFFFFFFF.toInt()
        val hash = (opPct * 31) xor (strokeLvl * 97) xor (avPct * 131) xor primary xor onSurface xor cardBase xor (if (isDark) 1 else 0)
        if (state.activeThemeHash == hash) return false
        state.activeThemeHash = hash

        val dp = activity.resources.displayMetrics.density
        val p = resolvePalette(activity, config, scheme, isDark)
        state.backPill.background = roundedBg(p.pillBg, 20f * dp, p.borderColor, p.strokePx)
        state.backIcon.setIconColor(p.onSurface)
        state.titleTv.setTextColor(p.onSurface)
        state.searchPill.background = roundedBg(p.pillBg, 20f * dp, p.borderColor, p.strokePx)
        state.searchIcon.setIconColor(p.onSurface)
        state.searchTv.setTextColor(p.onSurface)
        return true
    }

    internal fun buildStructuralSignature(data: ScrapedRoomData, themeHash: Int, showRoomId: Boolean): String {
        val sb = StringBuilder(256)
        sb.append(themeHash).append('|').append(showRoomId).append('|')
        sb.append(data.title).append('|').append(data.roomId).append('|')
        sb.append(data.members.size).append(':')
        for (m in data.members) {
            sb.append(m.kind.ordinal).append(',').append(m.name).append(',').append(m.avatarKey).append(';')
        }
        sb.append('|').append(data.moreMembersPref != null).append('|')
        for (p in data.prefs) {
            sb.append(p.key).append('=').append(p.title).append('/')
                .append(p.valueText).append('/').append(p.subtitleText)
                .append('/').append(p.isCheckbox).append(';')
        }
        return sb.toString()
    }

    internal fun buildRenderSignature(data: ScrapedRoomData, themeHash: Int, showRoomId: Boolean): String {
        val sb = StringBuilder(256)
        sb.append(themeHash).append('|').append(showRoomId).append('|')
        sb.append(data.title).append('|').append(data.roomId).append('|')
        sb.append(data.members.size).append(':')
        for (m in data.members) {
            sb.append(m.kind.ordinal).append(',').append(m.name).append(',').append(m.avatarKey).append(';')
        }
        sb.append('|').append(data.moreMembersPref != null).append('|')
        for (p in data.prefs) {
            sb.append(p.key).append('=').append(p.title).append('/')
                .append(p.valueText).append('/').append(p.subtitleText)
                .append('/').append(p.isCheckbox).append('/').append(p.isChecked).append(';')
        }
        return sb.toString()
    }

    internal fun extractDrawableBitmap(drawable: Drawable?): Bitmap? {
        if (drawable == null) return null
        if (drawable is BitmapDrawable) {
            val b = drawable.bitmap
            if (b != null && !b.isRecycled && b.width > 8 && b.height > 8) return b
        }
        return try {
            val w = drawable.intrinsicWidth.coerceIn(72, 160)
            val h = drawable.intrinsicHeight.coerceIn(72, 160)
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val oldBounds = drawable.copyBounds()
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            drawable.bounds = oldBounds
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    internal fun rebuildCards(
        activity: Activity,
        state: ChatroomOverlayState,
        data: ScrapedRoomData,
        p: DotLinePalette,
        cfg: DxConfig,
        onPrefClick: (PrefEntry) -> Unit,
        onSwitchToggle: (PrefEntry, Boolean) -> Unit
    ) {
        val dp = activity.resources.displayMetrics.density
        fun dpPx(v: Float): Int = (v * dp).roundToInt()

        state.cardsHost.removeAllViews()
        state.switchViewsById.clear()

        fun makeCard(topMarginDp: Float = 11f): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(p.cardBg, 16f * dp, p.borderColor, p.strokePx)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(topMarginDp)
            }
        }

        fun addInsetDivider(parent: LinearLayout, indentDp: Float = 16f) {
            parent.addView(View(activity).apply {
                setBackgroundColor(p.dividerColor)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    max(1, (dp * 0.7f).roundToInt())
                ).apply {
                    marginStart = dpPx(indentDp)
                    marginEnd = dpPx(16f)
                }
            })
        }

        if (data.members.isNotEmpty()) {
            val avPct = cfg.getGlobalAvatarRadiusPct().coerceIn(0, 50)
            val hasMoreFooter = data.moreMembersPref != null
            val memberCard = makeCard(topMarginDp = 2f).apply {
                clipChildren = false
                clipToPadding = false
                setPadding(dpPx(10f), dpPx(14f), dpPx(10f), dpPx(if (hasMoreFooter) 12f else 16f))
            }
            val cols = 5
            val rowsCount = (data.members.size + cols - 1) / cols
            for (r in 0 until rowsCount) {
                val rowLayout = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    clipChildren = false
                    clipToPadding = false
                    setPadding(0, 0, 0, dpPx(2f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (r > 0) topMargin = dpPx(10f)
                    }
                }
                for (c in 0 until cols) {
                    val idx = r * cols + c
                    if (idx < data.members.size) {
                        rowLayout.addView(buildMemberCell(activity, data.members[idx], p, dp, avPct))
                    } else {
                        rowLayout.addView(View(activity).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        })
                    }
                }
                memberCard.addView(rowLayout)
            }

            val morePref = data.moreMembersPref
            if (morePref != null) {
                memberCard.addView(View(activity).apply {
                    setBackgroundColor(p.dividerColor)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        max(1, (dp * 0.7f).roundToInt())
                    ).apply {
                        topMargin = dpPx(14f)
                        marginStart = dpPx(8f)
                        marginEnd = dpPx(8f)
                    }
                })
                val moreRow = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, dpPx(11f), 0, dpPx(4f))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    setOnClickListener { onPrefClick(morePref) }
                }
                moreRow.addView(TextView(activity).apply {
                    text = "查看全部群成员"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(p.onSurfaceVar)
                })
                moreRow.addView(DotLineIconView(activity, GlyphKind.CHEVRON, p.onSurfaceVar).apply {
                    layoutParams = LinearLayout.LayoutParams(dpPx(14f), dpPx(14f)).apply {
                        marginStart = dpPx(3f)
                    }
                })
                memberCard.addView(moreRow)
            }
            state.cardsHost.addView(memberCard)
        }

        val groupInfoPrefs = ArrayList<PrefEntry>()
        val notifyPinPrefs = ArrayList<PrefEntry>()
        val displayPrefs = ArrayList<PrefEntry>()
        val utilityPrefs = ArrayList<PrefEntry>()
        val dangerPrefs = ArrayList<PrefEntry>()

        for (entry in data.prefs) {
            when {
                entry.isDanger -> dangerPrefs.add(entry)
                isGroupMetaPref(entry) -> groupInfoPrefs.add(entry)
                isNotifyPinPref(entry) -> notifyPinPrefs.add(entry)
                isUtilityPref(entry) -> utilityPrefs.add(entry)
                else -> displayPrefs.add(entry)
            }
        }

        val showRoomIdRow = cfg.isFeatureEnabled("chatroom_id") && data.roomId.isNotBlank()

        if (groupInfoPrefs.isNotEmpty() || showRoomIdRow) {
            val card2 = makeCard()
            groupInfoPrefs.forEachIndexed { idx, entry ->
                if (idx > 0) addInsetDivider(card2)
                card2.addView(buildPrefRow(activity, state, entry, p, dp, indentedDot = false, onPrefClick, onSwitchToggle))
            }
            if (showRoomIdRow) {
                if (groupInfoPrefs.isNotEmpty()) addInsetDivider(card2)
                card2.addView(buildRoomIdCopyRow(activity, data.roomId, p, dp))
            }
            state.cardsHost.addView(card2)
        }

        if (notifyPinPrefs.isNotEmpty()) {
            val card3 = makeCard()
            notifyPinPrefs.forEachIndexed { idx, entry ->
                val isSubBullet = isIndentedNotifySubPref(entry)
                if (idx > 0) addInsetDivider(card3, indentDp = if (isSubBullet) 30f else 16f)
                card3.addView(buildPrefRow(activity, state, entry, p, dp, indentedDot = isSubBullet, onPrefClick, onSwitchToggle))
            }
            state.cardsHost.addView(card3)
        }

        if (displayPrefs.isNotEmpty()) {
            val card4 = makeCard()
            displayPrefs.forEachIndexed { idx, entry ->
                if (idx > 0) addInsetDivider(card4)
                card4.addView(buildPrefRow(activity, state, entry, p, dp, indentedDot = false, onPrefClick, onSwitchToggle))
            }
            state.cardsHost.addView(card4)
        }

        if (utilityPrefs.isNotEmpty()) {
            val card5 = makeCard()
            utilityPrefs.forEachIndexed { idx, entry ->
                if (idx > 0) addInsetDivider(card5)
                card5.addView(buildPrefRow(activity, state, entry, p, dp, indentedDot = false, onPrefClick, onSwitchToggle))
            }
            state.cardsHost.addView(card5)
        }

        for (danger in dangerPrefs) {
            val dangerCard = makeCard(topMarginDp = 12f).apply {
                gravity = Gravity.CENTER
                setPadding(dpPx(16f), dpPx(15f), dpPx(16f), dpPx(15f))
                setOnClickListener { onPrefClick(danger) }
            }
            dangerCard.addView(TextView(activity).apply {
                text = danger.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(p.dangerColor)
                gravity = Gravity.CENTER
            })
            state.cardsHost.addView(dangerCard)
        }

        DxFontManager.applyToViewTree(state.cardsHost)
        if (!state.initialScrollDone && data.members.isNotEmpty()) {
            state.initialScrollDone = true
            state.scrollView.post { state.scrollView.scrollTo(0, 0) }
        }
    }

    private fun buildMemberCell(
        activity: Activity,
        tile: MemberTile,
        p: DotLinePalette,
        dp: Float,
        avPct: Int
    ): LinearLayout {
        fun dpPx(v: Float): Int = (v * dp).roundToInt()
        val avatarSize = dpPx(48f)
        val clampedPct = avPct.coerceIn(0, 50)
        val cell = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            setPadding(dpPx(2f), dpPx(3f), dpPx(2f), dpPx(6f))
            minimumHeight = avatarSize + dpPx(30f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                try {
                    val target = tile.clickTargetRef.get()
                    if (target != null) {
                        if (!target.performClick()) {
                            (target.parent as? View)?.performClick()
                        }
                    }
                } catch (t: Throwable) {
                    DxLog.w(TAG, "Member tile click failed: ${t.message}")
                }
            }
        }

        fun makeAvatarShapeBg(strokeW: Int, strokeColor: Int): GradientDrawable = GradientDrawable().apply {
            if (clampedPct >= 49) {
                shape = GradientDrawable.OVAL
            } else {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = avatarSize * (clampedPct / 100f)
            }
            setColor(p.pillSurface)
            setStroke(strokeW, strokeColor)
        }

        if (tile.kind == MemberTileKind.MEMBER) {
            val ring = FrameLayout(activity).apply {
                background = makeAvatarShapeBg(max(1, (dp * 0.75f).roundToInt()), p.borderColor)
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        val w = view.width
                        val h = view.height
                        if (w <= 0 || h <= 0) return
                        val s = min(w, h)
                        val l = (w - s) / 2
                        val t = (h - s) / 2
                        outline.setRoundRect(l, t, l + s, t + s, s * (clampedPct / 100f))
                    }
                }
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(avatarSize, avatarSize)
            }
            val iv = MemberAvatarImageView(activity, clampedPct).apply {
                if (tile.bitmap != null && !tile.bitmap.isRecycled) {
                    setImageBitmap(tile.bitmap)
                }
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                ).apply {
                    val inset = max(1, (dp * 0.8f).roundToInt())
                    setMargins(inset, inset, inset, inset)
                }
            }
            ring.addView(iv)
            cell.addView(ring)
        } else {

            val circleBtn = FrameLayout(activity).apply {
                background = makeAvatarShapeBg(p.strokePx, p.borderColor)
                layoutParams = LinearLayout.LayoutParams(avatarSize, avatarSize)
            }
            val glyph = if (tile.kind == MemberTileKind.INVITE) GlyphKind.PLUS else GlyphKind.MINUS
            circleBtn.addView(DotLineIconView(activity, glyph, p.onSurface).apply {
                layoutParams = FrameLayout.LayoutParams(dpPx(20f), dpPx(20f), Gravity.CENTER)
            })
            cell.addView(circleBtn)
        }

        cell.addView(TextView(activity).apply {
            text = tile.name
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(p.onSurfaceVar)
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            includeFontPadding = true
            setSingleLine(true)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            minHeight = dpPx(20f)
            setPadding(dpPx(1f), dpPx(1f), dpPx(1f), dpPx(4f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(6f)
            }
        })
        return cell
    }

    private fun buildPrefRow(
        activity: Activity,
        state: ChatroomOverlayState,
        entry: PrefEntry,
        p: DotLinePalette,
        dp: Float,
        indentedDot: Boolean,
        onPrefClick: (PrefEntry) -> Unit,
        onSwitchToggle: (PrefEntry, Boolean) -> Unit
    ): LinearLayout {
        fun dpPx(v: Float): Int = (v * dp).roundToInt()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                dpPx(if (indentedDot) 18f else 16f),
                dpPx(14.5f),
                dpPx(16f),
                dpPx(14.5f)
            )
            minimumHeight = dpPx(52f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        if (indentedDot) {
            val dotSize = dpPx(5f)
            row.addView(View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(withAlpha(p.onSurfaceVar, 0x99))
                }
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    marginEnd = dpPx(9f)
                }
            })
        }

        val textCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(activity).apply {
            text = entry.title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(p.onSurface)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (entry.subtitleText.isNotBlank()) {
            textCol.addView(TextView(activity).apply {
                text = entry.subtitleText
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.2f)
                setTextColor(p.onSurfaceVar)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dp * 2f, 1.0f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dpPx(3f)
                }
            })
        }
        row.addView(textCol)

        if (entry.isCheckbox) {
            val switchPalette = toMiuiSwitchPalette(p)
            val idKey = if (entry.key.isNotBlank()) entry.key else entry.title
            val sw = MiuiSwitchView(activity, switchPalette).apply {
                setChecked(entry.isChecked, animate = false)
                layoutParams = LinearLayout.LayoutParams(dpPx(48f), dpPx(26f)).apply {
                    marginStart = dpPx(10f)
                }
            }
            state.switchViewsById[idKey] = sw
            sw.onCheckedChangeListener = { targetChecked ->

                state.switchAnimLockUntilMs = SystemClock.uptimeMillis() + 340L
                onSwitchToggle(entry, targetChecked)
            }
            row.setOnClickListener {
                sw.performClick()
            }
            row.addView(sw)
        } else {
            val isQrRow = entry.key == "room_qr_code" || entry.title.contains("群二维码")
            if (isQrRow) {
                row.addView(DotLineIconView(activity, GlyphKind.QR_GRID, p.onSurfaceVar).apply {
                    layoutParams = LinearLayout.LayoutParams(dpPx(18f), dpPx(18f)).apply {
                        marginStart = dpPx(8f)
                        marginEnd = dpPx(6f)
                    }
                })
            } else if (entry.valueText.isNotBlank()) {
                row.addView(TextView(activity).apply {
                    text = entry.valueText
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                    setTextColor(p.onSurfaceVar)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    maxWidth = dpPx(165f)
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = dpPx(10f)
                        marginEnd = dpPx(5f)
                    }
                })
            }
            row.addView(DotLineIconView(activity, GlyphKind.CHEVRON, p.onSurfaceVar).apply {
                layoutParams = LinearLayout.LayoutParams(dpPx(15f), dpPx(15f))
            })
            row.setOnClickListener { onPrefClick(entry) }
        }
        return row
    }

    private fun buildRoomIdCopyRow(
        activity: Activity,
        roomId: String,
        p: DotLinePalette,
        dp: Float
    ): LinearLayout {
        fun dpPx(v: Float): Int = (v * dp).roundToInt()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(16f), dpPx(14f), dpPx(16f), dpPx(14f))
            minimumHeight = dpPx(50f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                try {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("DX 群ID", roomId))
                    Toast.makeText(activity, "已复制 群ID: $roomId", Toast.LENGTH_SHORT).show()
                } catch (_: Throwable) {
                }
            }
        }
        row.addView(TextView(activity).apply {
            text = "群聊 ID"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(p.onSurface)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(activity).apply {
            text = roomId
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setTextColor(p.onSurfaceVar)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            maxWidth = dpPx(175f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dpPx(7f)
            }
        })
        row.addView(DotLineIconView(activity, GlyphKind.COPY, p.onSurfaceVar).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(16f), dpPx(16f))
        })
        return row
    }

    private fun isGroupMetaPref(e: PrefEntry): Boolean {
        val k = e.key
        val t = e.title
        return k == "room_name" || k == "room_qr_code" || k == "room_card" ||
            k == "room_remark" || k == "manage_room" || k == "room_manager" ||
            t.contains("群聊名称") || t.contains("群二维码") || t.contains("群公告") ||
            t.contains("群管理") || t == "备注" || t.contains("群备注")
    }

    private fun isNotifyPinPref(e: PrefEntry): Boolean {
        val k = e.key
        val t = e.title
        return k == "room_notify_new_msg" || k == "room_fold" || k == "room_placed_to_the_top" ||
            k == "room_save_to_contact" || k.contains("special_follow") || k.contains("box_notify") ||
            t.contains("消息免打扰") || t.contains("折叠该聊天") || t.contains("以下消息仍通知") ||
            t.contains("置顶聊天") || t.contains("保存到通讯录")
    }

    private fun isIndentedNotifySubPref(e: PrefEntry): Boolean {
        val k = e.key
        val t = e.title
        return k == "room_fold" || k.contains("special_follow") ||
            t.contains("折叠该聊天") || t.contains("以下消息仍通知")
    }

    private fun isUtilityPref(e: PrefEntry): Boolean {
        val k = e.key
        val t = e.title
        return k == "room_clear_chatting_history" || k == "room_expose" ||
            t.contains("清空聊天记录") || t == "投诉"
    }

    private fun roundedBg(fill: Int, radiusPx: Float, strokeColor: Int, strokePx: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fill)
            if (strokePx > 0 && strokeColor != Color.TRANSPARENT) {
                setStroke(strokePx, strokeColor)
            }
        }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)

    private fun toMiuiSwitchPalette(p: DotLinePalette): MiuiPalette = MiuiPalette(
        isDark = p.isDark,
        primary = p.primary,
        onPrimary = p.onPrimary,
        primarySoftBg = p.pillSurface,
        primarySoftText = p.primary,
        surface = p.cardBg,
        cardBg = p.cardBg,
        segmentTrackBg = p.pillSurface,
        segmentActiveBg = p.primary,
        secondaryBtnBg = p.pillSurface,
        secondaryBtnText = p.onSurface,
        textPrimary = p.onSurface,
        textSecondary = p.onSurfaceVar,
        sectionHeader = p.onSurfaceVar,
        divider = p.borderColor,
        switchTrackOff = p.pillSurface,
        switchThumb = if (p.isDark) 0xFFE6EBF2.toInt() else Color.WHITE,
        switchDisabledOn = withAlpha(p.primary, 115),
        switchDisabledOff = withAlpha(p.pillSurface, 120),
        successBg = p.pillSurface,
        successText = p.onSurface,
        warnBg = p.pillSurface,
        warnStroke = p.borderColor,
        warnText = p.onSurface,
        errorBg = p.pillSurface,
        errorText = p.dangerColor,
        ripple = if (p.isDark) 0x26FFFFFF else 0x1A000000
    )

    private class MemberAvatarImageView(
        context: Context,
        initialPct: Int
    ) : ImageView(context) {
        private val radiusPct: Int = initialPct.coerceIn(0, 50)
        private val clipPath = Path()
        private val clipRect = RectF()
        private var pathW = 0
        private var pathH = 0

        init {
            scaleType = ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val w = view.width
                    val h = view.height
                    if (w <= 0 || h <= 0) return
                    val s = min(w, h)
                    val l = (w - s) / 2
                    val t = (h - s) / 2
                    outline.setRoundRect(l, t, l + s, t + s, s * (radiusPct / 100f))
                }
            }
            clipToOutline = true
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildClipPath(w, h)
            invalidateOutline()
        }

        private fun rebuildClipPath(w: Int, h: Int) {
            if (w <= 0 || h <= 0 || (pathW == w && pathH == h)) return
            pathW = w
            pathH = h
            val s = min(w, h).toFloat()
            val l = (w - s) * 0.5f
            val t = (h - s) * 0.5f
            val r = s * (radiusPct / 100f)
            clipPath.reset()
            clipRect.set(l, t, l + s, t + s)
            if (radiusPct >= 50) {
                clipPath.addOval(clipRect, Path.Direction.CW)
            } else if (radiusPct > 0) {
                clipPath.addRoundRect(clipRect, r, r, Path.Direction.CW)
            } else {
                clipPath.addRect(clipRect, Path.Direction.CW)
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w > 0 && h > 0 && radiusPct > 0) {
                rebuildClipPath(w, h)
                val save = canvas.save()
                canvas.clipPath(clipPath)
                super.onDraw(canvas)
                canvas.restoreToCount(save)
            } else {
                super.onDraw(canvas)
            }
        }
    }

    internal enum class GlyphKind { BACK, SEARCH, PLUS, MINUS, CHEVRON, QR_GRID, COPY }

    internal class DotLineIconView(
        context: Context,
        private val kind: GlyphKind,
        initialColor: Int
    ) : View(context) {

        private var iconColor = initialColor
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rect = RectF()

        fun setIconColor(color: Int) {
            if (iconColor == color) return
            iconColor = color
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val glyph = when (kind) {
                GlyphKind.BACK -> DotLineGlyph.BACK
                GlyphKind.CHEVRON -> DotLineGlyph.CHEVRON
                GlyphKind.SEARCH -> DotLineGlyph.SEARCH
                GlyphKind.PLUS -> DotLineGlyph.PLUS
                GlyphKind.MINUS -> DotLineGlyph.MINUS
                GlyphKind.QR_GRID -> DotLineGlyph.QR_GRID
                GlyphKind.COPY -> DotLineGlyph.COPY
            }
            DotLineIcons.draw(
                canvas, glyph, width * 0.5f, height * 0.5f, s,
                iconColor, strokePaint, fillPaint, path, rect
            )
        }
    }
}
