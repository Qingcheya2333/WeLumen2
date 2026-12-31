package com.example.dx.feature.profileId

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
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
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object FriendProfileCardRenderer {

    internal const val TAG_OVERLAY = "dx_friend_profile_overlay"
    private const val STAR_GOLD = 0xFFF5A623.toInt()

    internal class NativeActionTarget(
        val key: String? = null,
        val position: Int = -1,
        val prefObj: Any? = null,
        val rowViewRef: WeakReference<View>? = null
    )

    internal class ThumbItem(
        val keyId: Int,
        val bitmap: Bitmap,
        val isVideo: Boolean
    )

    internal class ScrapedProfileData(
        val wxid: String,
        val contactObj: Any?,
        val isFriend: Boolean,
        val isStar: Boolean,
        val remark: String,
        val nickname: String,
        val alias: String,
        val region: String,
        val signature: String,
        val avatarBitmap: Bitmap?,
        val avatarSourceId: Int,
        val avatarViewRef: WeakReference<View>?,
        val momentsThumbs: List<ThumbItem>,
        val sendMsgTarget: NativeActionTarget?,
        val callTarget: NativeActionTarget?,
        val momentsTarget: NativeActionTarget?,
        val moreInfoTarget: NativeActionTarget?,
        val hasAddFriendRow: Boolean
    )

    internal class ProfileOverlayState(
        val overlayRoot: FrameLayout,
        val topBar: FrameLayout,
        val bodyCol: LinearLayout,
        val topBarBackBtn: View,
        val topBarMorePill: LinearLayout,
        val topBarStarBadge: View,
        val avatarIv: ClippedAvatarImageView,
        val avatarRing: FrameLayout,
        val displayNameTv: TextView,
        val nameStarBadge: View,
        val remarkLineTv: TextView,
        val idRegionLineTv: TextView,
        val bioCard: LinearLayout,
        val bioTitleTv: TextView,
        val bioBodyTv: TextView,
        val momentsCard: LinearLayout,
        val momentsTitleTv: TextView,
        val momentsMoreTv: TextView,
        val momentsThumbRow: LinearLayout,
        val momentsEmptyTv: TextView,
        val sendMsgBtn: LinearLayout,
        val sendMsgTextTv: TextView,
        val sendMsgIcon: View,
        val callBtn: LinearLayout,
        val callTextTv: TextView,
        val callIcon: View,
        val moreInfoLinkTv: TextView,
        val popoverBackdrop: FrameLayout,
        val popoverCard: LinearLayout,
        var nativeListRef: WeakReference<ListView>? = null,
        var nativeActionBarRef: WeakReference<View>? = null,
        var lastData: ScrapedProfileData? = null,
        var lastAvatarId: Int = 0,
        var lastThumbSig: String = "",
        var lastSyncMs: Long = 0L,
        var createdAtMs: Long = SystemClock.uptimeMillis(),
        var bioExpanded: Boolean = false,
        var activeThemeHash: Int = 0,
        var activeOverlayShown: Boolean = false,
        var loggedSummaryOnce: Boolean = false,
        var appliedTopInsetPx: Int = -1
    )

    internal interface ProfileActionCallbacks {
        fun onCopy(label: String, value: String)
        fun onDispatchNativeAction(state: ProfileOverlayState, target: NativeActionTarget, label: String)
        fun onToggleStar(state: ProfileOverlayState, data: ScrapedProfileData, wantStar: Boolean)
        fun onOpenNativeProfileSettings(state: ProfileOverlayState, wxid: String)
    }

    internal fun syncTopInset(activity: Activity, state: ProfileOverlayState) {
        val dp = activity.resources.displayMetrics.density
        val statusBarH = resolveStatusBarHeight(activity)
        val loc = IntArray(2)
        state.overlayRoot.getLocationOnScreen(loc)

        val topInset = max(0, statusBarH - loc[1])
        if (topInset == state.appliedTopInsetPx) return
        state.appliedTopInsetPx = topInset

        val navBarH = resolveNavBarHeight(activity)
        state.topBar.setPadding(
            (16f * dp).roundToInt(),
            topInset + (8f * dp).roundToInt(),
            (16f * dp).roundToInt(),
            (8f * dp).roundToInt()
        )
        state.bodyCol.setPadding(
            (20f * dp).roundToInt(),
            topInset + (62f * dp).roundToInt(),
            (20f * dp).roundToInt(),
            navBarH + (32f * dp).roundToInt()
        )
        val popLp = state.popoverCard.layoutParams as? FrameLayout.LayoutParams
        if (popLp != null) {
            popLp.topMargin = topInset + (54f * dp).roundToInt()
            state.popoverCard.layoutParams = popLp
        }
    }

    internal fun createAndMountOverlay(
        activity: Activity,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean,
        callbacks: ProfileActionCallbacks
    ): ProfileOverlayState? {
        val content = activity.findViewById<ViewGroup>(android.R.id.content) ?: return null
        content.findViewWithTag<View>(TAG_OVERLAY)?.let { (it.parent as? ViewGroup)?.removeView(it) }

        val dp = activity.resources.displayMetrics.density
        fun dpPx(v: Float): Int = (v * dp).roundToInt()

        val root = FrameLayout(activity).apply {
            tag = TAG_OVERLAY
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val scrollView = ScrollView(activity).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isFillViewport = true
            clipToPadding = false
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val bodyCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpPx(20f), dpPx(62f), dpPx(20f), dpPx(40f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val avatarSize = dpPx(88f)
        val avPct = config.getGlobalAvatarRadiusPct().coerceIn(0, 50)
        val avatarRing = FrameLayout(activity).apply {
            setPadding(dpPx(3f), dpPx(3f), dpPx(3f), dpPx(3f))
            elevation = dp * 4f
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    val w = view.width
                    val h = view.height
                    if (w <= 0 || h <= 0) return
                    val pct = (FriendProfileEngine.currentConfig()?.getGlobalAvatarRadiusPct() ?: avPct).coerceIn(0, 50)
                    val s = min(w, h)
                    val l = (w - s) / 2
                    val t = (h - s) / 2
                    outline.setRoundRect(l, t, l + s, t + s, s * (pct / 100f))
                }
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(avatarSize + dpPx(6f), avatarSize + dpPx(6f)).apply {
                topMargin = dpPx(6f)
            }
        }
        val avatarIv = ClippedAvatarImageView(activity, avPct).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        avatarRing.addView(avatarIv)
        bodyCol.addView(avatarRing)

        val nameRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(14f)
            }
        }
        val displayNameTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(Typeface.DEFAULT_BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        val nameStarBadge = VectorIconView(activity, IconKind.STAR_FILLED, STAR_GOLD).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dpPx(18f), dpPx(18f)).apply {
                marginStart = dpPx(6f)
            }
        }
        nameRow.addView(displayNameTv)
        nameRow.addView(nameStarBadge)
        bodyCol.addView(nameRow)

        val remarkLineTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(4f)
            }
        }
        bodyCol.addView(remarkLineTv)

        val idRegionLineTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dpPx(10f), dpPx(4f), dpPx(10f), dpPx(4f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(3f)
            }
        }
        bodyCol.addView(idRegionLineTv)

        val bioCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16f), dpPx(12f), dpPx(16f), dpPx(12f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(14f)
            }
        }
        val bioTitleTv = TextView(activity).apply {
            text = "个性签名"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        val bioBodyTv = TextView(activity).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dp * 3f, 1.0f)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(4f)
            }
        }
        bioCard.addView(bioTitleTv)
        bioCard.addView(bioBodyTv)
        bodyCol.addView(bioCard)

        val momentsCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(16f), dpPx(14f), dpPx(16f), dpPx(14f))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(14f)
            }
        }
        val momentsHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val momentsTitleTv = TextView(activity).apply {
            text = "朋友圈"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(Typeface.DEFAULT_BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val momentsMoreTv = TextView(activity).apply {
            text = "全部 ›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        momentsHeader.addView(momentsTitleTv)
        momentsHeader.addView(momentsMoreTv)
        momentsCard.addView(momentsHeader)

        val momentsThumbRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpPx(84f)
            ).apply {
                topMargin = dpPx(12f)
            }
        }
        momentsCard.addView(momentsThumbRow)

        val momentsEmptyTv = TextView(activity).apply {
            text = "点击查看好友的朋友圈动态"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(8f)
            }
        }
        momentsCard.addView(momentsEmptyTv)
        bodyCol.addView(momentsCard)

        val sendMsgBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            elevation = dp * 2f
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpPx(52f)
            ).apply {
                topMargin = dpPx(18f)
            }
        }
        val sendMsgIcon = VectorIconView(activity, IconKind.CHAT, Color.WHITE).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(20f), dpPx(20f)).apply {
                marginEnd = dpPx(8f)
            }
        }
        val sendMsgTextTv = TextView(activity).apply {
            text = "发消息"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        sendMsgBtn.addView(sendMsgIcon)
        sendMsgBtn.addView(sendMsgTextTv)
        bodyCol.addView(sendMsgBtn)

        val callBtn = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dpPx(50f)
            ).apply {
                topMargin = dpPx(12f)
            }
        }
        val callIcon = VectorIconView(activity, IconKind.CALL, Color.DKGRAY).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(20f), dpPx(20f)).apply {
                marginEnd = dpPx(8f)
            }
        }
        val callTextTv = TextView(activity).apply {
            text = "音视频通话"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        callBtn.addView(callIcon)
        callBtn.addView(callTextTv)
        bodyCol.addView(callBtn)

        val moreInfoLinkTv = TextView(activity).apply {
            text = "更多信息 ›"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setPadding(dpPx(16f), dpPx(10f), dpPx(16f), dpPx(10f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dpPx(10f)
            }
        }
        bodyCol.addView(moreInfoLinkTv)

        scrollView.addView(bodyCol)
        root.addView(scrollView)

        val topBar = FrameLayout(activity).apply {
            setPadding(dpPx(16f), dpPx(8f), dpPx(16f), dpPx(8f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP
            )
        }
        val backBtn = FrameLayout(activity).apply {
            elevation = dp * 2f
            layoutParams = FrameLayout.LayoutParams(dpPx(40f), dpPx(40f), Gravity.START or Gravity.CENTER_VERTICAL)
        }
        val backIcon = VectorIconView(activity, IconKind.BACK, Color.DKGRAY).apply {
            layoutParams = FrameLayout.LayoutParams(dpPx(20f), dpPx(20f), Gravity.CENTER)
        }
        backBtn.addView(backIcon)
        topBar.addView(backBtn)

        val morePill = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            elevation = dp * 2f
            setPadding(dpPx(12f), 0, dpPx(12f), 0)
            minimumWidth = dpPx(44f)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                dpPx(40f),
                Gravity.END or Gravity.CENTER_VERTICAL
            )
        }
        val topStarBadge = VectorIconView(activity, IconKind.STAR_FILLED, STAR_GOLD).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dpPx(15f), dpPx(15f)).apply {
                marginEnd = dpPx(6f)
            }
        }
        val moreDotsIcon = VectorIconView(activity, IconKind.MORE_DOTS, Color.DKGRAY).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(22f), dpPx(20f))
        }
        morePill.addView(topStarBadge)
        morePill.addView(moreDotsIcon)
        topBar.addView(morePill)
        root.addView(topBar)

        val popoverBackdrop = FrameLayout(activity).apply {
            visibility = View.GONE
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = true
            isFocusable = true
            elevation = dp * 12f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val popoverCard = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dp * 10f
            setPadding(dpPx(6f), dpPx(6f), dpPx(6f), dpPx(6f))
            layoutParams = FrameLayout.LayoutParams(
                dpPx(224f),
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = dpPx(54f)
                marginEnd = dpPx(16f)
            }
        }
        popoverBackdrop.addView(popoverCard)
        root.addView(popoverBackdrop)

        val state = ProfileOverlayState(
            overlayRoot = root,
            topBar = topBar,
            bodyCol = bodyCol,
            topBarBackBtn = backBtn,
            topBarMorePill = morePill,
            topBarStarBadge = topStarBadge,
            avatarIv = avatarIv,
            avatarRing = avatarRing,
            displayNameTv = displayNameTv,
            nameStarBadge = nameStarBadge,
            remarkLineTv = remarkLineTv,
            idRegionLineTv = idRegionLineTv,
            bioCard = bioCard,
            bioTitleTv = bioTitleTv,
            bioBodyTv = bioBodyTv,
            momentsCard = momentsCard,
            momentsTitleTv = momentsTitleTv,
            momentsMoreTv = momentsMoreTv,
            momentsThumbRow = momentsThumbRow,
            momentsEmptyTv = momentsEmptyTv,
            sendMsgBtn = sendMsgBtn,
            sendMsgTextTv = sendMsgTextTv,
            sendMsgIcon = sendMsgIcon,
            callBtn = callBtn,
            callTextTv = callTextTv,
            callIcon = callIcon,
            moreInfoLinkTv = moreInfoLinkTv,
            popoverBackdrop = popoverBackdrop,
            popoverCard = popoverCard
        )

        backBtn.setOnClickListener { activity.finish() }
        avatarRing.setOnClickListener {
            state.lastData?.avatarViewRef?.get()?.let { nativeAv ->
                try {
                    nativeAv.performClick()
                } catch (_: Throwable) {
                }
            }
        }
        idRegionLineTv.setOnClickListener {
            val d = state.lastData ?: return@setOnClickListener
            val copyVal = d.alias.ifBlank { d.wxid }
            if (copyVal.isNotBlank()) {
                val label = if (d.alias.isNotBlank()) "微信号" else "wxid"
                callbacks.onCopy(label, copyVal)
            }
        }
        bioCard.setOnClickListener {
            state.bioExpanded = !state.bioExpanded
            state.bioBodyTv.maxLines = if (state.bioExpanded) 20 else 3
        }
        momentsCard.setOnClickListener {
            val target = state.lastData?.momentsTarget
            if (target != null) {
                callbacks.onDispatchNativeAction(state, target, "朋友圈")
            } else {
                Toast.makeText(activity, "暂未获取到朋友圈入口", Toast.LENGTH_SHORT).show()
            }
        }
        sendMsgBtn.setOnClickListener {
            val target = state.lastData?.sendMsgTarget
            if (target != null) {
                callbacks.onDispatchNativeAction(state, target, "发消息")
            } else {
                Toast.makeText(activity, "暂未获取到发消息入口", Toast.LENGTH_SHORT).show()
            }
        }
        callBtn.setOnClickListener {
            val target = state.lastData?.callTarget
            if (target != null) {
                callbacks.onDispatchNativeAction(state, target, "音视频通话")
            }
        }
        moreInfoLinkTv.setOnClickListener {
            val target = state.lastData?.moreInfoTarget
            if (target != null) {
                callbacks.onDispatchNativeAction(state, target, "更多信息")
            }
        }
        morePill.setOnClickListener {
            if (popoverBackdrop.visibility == View.VISIBLE) {
                hidePopover(state)
            } else {
                showPopover(activity, state, config, scheme, isDark, callbacks)
            }
        }
        popoverBackdrop.setOnClickListener { hidePopover(state) }

        content.addView(root)
        syncTopInset(activity, state)
        DxFontManager.applyToViewTree(root)
        return state
    }

    internal fun applyTheme(
        activity: Activity,
        state: ProfileOverlayState,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean
    ) {
        val opPct = config.getMomentsCardOpacityPct().coerceIn(15, 100)
        val strokeLvl = config.getDotLineStrokeLevel().coerceIn(0, 2)
        val avPct = config.getGlobalAvatarRadiusPct().coerceIn(0, 50)
        val primary = scheme?.primary ?: if (isDark) 0xFFF2F4F8.toInt() else 0xFF14161B.toInt()
        val onPrimary = scheme?.onPrimary ?: if (isDark) 0xFF111318.toInt() else Color.WHITE
        val onSurface = scheme?.onSurface ?: if (isDark) 0xFFF3F5F8.toInt() else 0xFF111318.toInt()
        val onSurfaceVar = scheme?.onSurfaceVariant ?: if (isDark) 0xFF96A0B0.toInt() else 0xFF666E7C.toInt()
        val cardBase = scheme?.cardSurface ?: if (isDark) 0xFF181B22.toInt() else 0xFFFFFFFF.toInt()
        val outlineBase = scheme?.outlineVariant ?: if (isDark) 0xFF2E3442.toInt() else 0xFFD5DCE6.toInt()
        val themeHash = (opPct * 31) xor (strokeLvl * 97) xor (avPct * 131) xor primary xor onSurface xor cardBase xor (if (isDark) 1 else 0)
        if (state.activeThemeHash == themeHash) return
        state.activeThemeHash = themeHash

        val dp = activity.resources.displayMetrics.density
        val cardAlpha = (opPct * 255 / 100).coerceIn(38, 255)
        val pillAlpha = (min(100, opPct + 6) * 255 / 100).coerceIn(55, 245)
        val cardBgColor = withAlpha(cardBase, cardAlpha)
        val pillBgColor = withAlpha(cardBase, pillAlpha)
        val borderAlpha = when (strokeLvl) {
            0 -> if (isDark) 0x2E else 0x3A
            2 -> if (isDark) 0xB8 else 0xD4
            else -> if (isDark) 0x72 else 0x90
        }
        val borderColor = withAlpha(outlineBase, borderAlpha)
        val strokePx = max(1, (dp * when (strokeLvl) {
            0 -> 0.55f
            2 -> 1.35f
            else -> 0.95f
        }).roundToInt())

        state.topBarBackBtn.background = roundedBg(pillBgColor, 20f * dp, borderColor, strokePx)
        ((state.topBarBackBtn as? ViewGroup)?.getChildAt(0) as? VectorIconView)?.setIconColor(onSurface)
        state.topBarMorePill.background = roundedBg(pillBgColor, 20f * dp, borderColor, strokePx)
        for (i in 0 until state.topBarMorePill.childCount) {
            val child = state.topBarMorePill.getChildAt(i)
            if (child is VectorIconView && child !== state.topBarStarBadge) {
                child.setIconColor(onSurface)
            }
        }

        state.avatarRing.background = GradientDrawable().apply {
            if (avPct >= 49) {
                shape = GradientDrawable.OVAL
            } else {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = (94f * dp) * (avPct / 100f)
            }
            setColor(withAlpha(cardBase, 0xCC))
            setStroke(max(2, (dp * 1.5f).roundToInt()), withAlpha(outlineBase, 0x90))
        }
        state.avatarRing.invalidateOutline()
        state.avatarIv.setAvatarRadiusPct(avPct)

        state.displayNameTv.setTextColor(onSurface)
        state.remarkLineTv.setTextColor(onSurfaceVar)
        state.idRegionLineTv.setTextColor(onSurfaceVar)
        state.bioTitleTv.setTextColor(onSurfaceVar)
        state.bioBodyTv.setTextColor(onSurface)
        state.momentsTitleTv.setTextColor(onSurface)
        state.momentsMoreTv.setTextColor(onSurfaceVar)
        state.momentsEmptyTv.setTextColor(onSurfaceVar)
        state.moreInfoLinkTv.setTextColor(onSurfaceVar)

        state.bioCard.background = roundedBg(cardBgColor, 18f * dp, borderColor, strokePx)
        state.momentsCard.background = roundedBg(cardBgColor, 20f * dp, borderColor, strokePx)

        state.sendMsgBtn.background = roundedBg(primary, 26f * dp, Color.TRANSPARENT, 0)
        state.sendMsgTextTv.setTextColor(onPrimary)
        (state.sendMsgIcon as? VectorIconView)?.setIconColor(onPrimary)

        val callBgColor = withAlpha(scheme?.primaryContainer ?: cardBase, pillAlpha)
        val callFgColor = scheme?.onPrimaryContainer ?: onSurface
        state.callBtn.background = roundedBg(callBgColor, 25f * dp, borderColor, strokePx)
        state.callTextTv.setTextColor(callFgColor)
        (state.callIcon as? VectorIconView)?.setIconColor(callFgColor)
    }

    internal fun showPopover(
        activity: Activity,
        state: ProfileOverlayState,
        config: DxConfig,
        scheme: MaterialMonetScheme?,
        isDark: Boolean,
        callbacks: ProfileActionCallbacks
    ) {
        val data = state.lastData ?: return
        val dp = activity.resources.displayMetrics.density
        fun dpPx(v: Float): Int = (v * dp).roundToInt()

        val cardBase = scheme?.cardSurface ?: if (isDark) 0xFF232730.toInt() else 0xFFFFFFFF.toInt()
        val onSurface = scheme?.onSurface ?: if (isDark) 0xFFF3F4F6.toInt() else 0xFF1A1C1E.toInt()
        val onSurfaceVar = scheme?.onSurfaceVariant ?: if (isDark) 0xFFAAB3C0.toInt() else 0xFF6B7280.toInt()
        val outlineBase = scheme?.outlineVariant ?: if (isDark) 0xFF404856.toInt() else 0xFFD9DEE6.toInt()
        val popBgColor = withAlpha(cardBase, if (isDark) 0xF2 else 0xF7)
        val popBorder = withAlpha(outlineBase, if (isDark) 0x66 else 0x88)

        state.popoverCard.background = roundedBg(popBgColor, 18f * dp, popBorder, max(1, (dp * 0.9f).roundToInt()))
        state.popoverCard.removeAllViews()

        fun addMenuItem(
            iconView: View,
            title: String,
            subtitle: String? = null,
            onClick: () -> Unit
        ) {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dpPx(14f), dpPx(11f), dpPx(14f), dpPx(11f))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val iconHost = FrameLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(dpPx(24f), dpPx(24f)).apply {
                    marginEnd = dpPx(10f)
                }
            }
            iconHost.addView(iconView)
            val textCol = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            textCol.addView(TextView(activity).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(onSurface)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (!subtitle.isNullOrBlank()) {
                textCol.addView(TextView(activity).apply {
                    text = subtitle
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(onSurfaceVar)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dpPx(1.5f) }
                })
            }
            row.addView(iconHost)
            row.addView(textCol)
            row.setOnClickListener {
                hidePopover(state)
                onClick()
            }
            state.popoverCard.addView(row)
        }

        fun addDivider() {
            state.popoverCard.addView(View(activity).apply {
                setBackgroundColor(withAlpha(outlineBase, 0x45))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    max(1, (dp * 0.6f).roundToInt())
                ).apply {
                    marginStart = dpPx(12f)
                    marginEnd = dpPx(12f)
                }
            })
        }

        val starred = data.isStar
        val starIcon = VectorIconView(
            activity,
            if (starred) IconKind.STAR_FILLED else IconKind.STAR_OUTLINE,
            if (starred) STAR_GOLD else onSurface
        ).apply {
            layoutParams = FrameLayout.LayoutParams(dpPx(18f), dpPx(18f), Gravity.CENTER)
        }
        addMenuItem(
            iconView = starIcon,
            title = if (starred) "取消星标朋友" else "设为星标朋友",
            subtitle = if (starred) "当前已置顶为星标联系人" else "在通讯录顶部优先展示"
        ) {
            callbacks.onToggleStar(state, data, !starred)
        }
        addDivider()

        addMenuItem(
            iconView = com.example.dx.ui.DotLineIconView(activity, DotLineGlyph.COPY, scheme?.primary ?: onSurface).apply {
                layoutParams = FrameLayout.LayoutParams(dpPx(17f), dpPx(17f), Gravity.CENTER)
            },
            title = "复制 wxid",
            subtitle = data.wxid
        ) {
            callbacks.onCopy("wxid", data.wxid)
        }

        if (data.alias.isNotBlank() && data.alias != data.wxid) {
            addDivider()
            addMenuItem(
                iconView = com.example.dx.ui.DotLineIconView(activity, DotLineGlyph.COPY, scheme?.primary ?: onSurface).apply {
                    layoutParams = FrameLayout.LayoutParams(dpPx(17f), dpPx(17f), Gravity.CENTER)
                },
                title = "复制微信号",
                subtitle = data.alias
            ) {
                callbacks.onCopy("微信号", data.alias)
            }
        }

        addDivider()

        addMenuItem(
            iconView = com.example.dx.ui.DotLineIconView(activity, DotLineGlyph.SETTINGS, onSurfaceVar).apply {
                layoutParams = FrameLayout.LayoutParams(dpPx(17f), dpPx(17f), Gravity.CENTER)
            },
            title = "更多资料设置",
            subtitle = "备注、权限、推荐与删除"
        ) {
            callbacks.onOpenNativeProfileSettings(state, data.wxid)
        }

        DxFontManager.applyToViewTree(state.popoverCard)

        state.popoverBackdrop.visibility = View.VISIBLE
        state.popoverCard.pivotX = state.popoverCard.layoutParams.width.toFloat()
        state.popoverCard.pivotY = 0f
        state.popoverCard.alpha = 0f
        state.popoverCard.scaleX = 0.86f
        state.popoverCard.scaleY = 0.86f
        state.popoverCard.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(190L)
            .setInterpolator(OvershootInterpolator(1.05f))
            .setListener(null)
            .start()
    }

    internal fun hidePopover(state: ProfileOverlayState) {
        if (state.popoverBackdrop.visibility != View.VISIBLE) return
        state.popoverCard.animate()
            .alpha(0f)
            .scaleX(0.90f)
            .scaleY(0.90f)
            .setDuration(130L)
            .setInterpolator(DecelerateInterpolator())
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    state.popoverBackdrop.visibility = View.GONE
                }
            })
            .start()
    }

    internal fun bindProfileData(
        activity: Activity,
        state: ProfileOverlayState,
        data: ScrapedProfileData,
        config: DxConfig?
    ) {

        val liveAvPct = (config?.getGlobalAvatarRadiusPct() ?: 50).coerceIn(0, 50)
        state.avatarIv.setAvatarRadiusPct(liveAvPct)
        if (data.avatarBitmap != null && data.avatarSourceId != state.lastAvatarId) {
            state.lastAvatarId = data.avatarSourceId
            state.avatarIv.setImageBitmap(data.avatarBitmap)
        }

        val privacyOn = config?.isPrivacyBlurEnabled() == true
        val mainName = when {
            privacyOn -> "好友主页"
            data.remark.isNotBlank() -> data.remark
            data.nickname.isNotBlank() -> data.nickname
            else -> data.wxid
        }
        if (state.displayNameTv.text?.toString() != mainName) {
            state.displayNameTv.text = mainName
        }

        val starVis = if (data.isStar) View.VISIBLE else View.GONE
        state.nameStarBadge.visibility = starVis
        state.topBarStarBadge.visibility = starVis

        val remarkSub = if (privacyOn) {
            ""
        } else if (data.remark.isNotBlank() && data.nickname.isNotBlank() && data.remark != data.nickname) {
            "备注: ${data.remark}  ·  昵称: ${data.nickname}"
        } else if (data.remark.isNotBlank()) {
            "备注: ${data.remark}"
        } else {
            ""
        }
        if (remarkSub.isNotBlank()) {
            state.remarkLineTv.visibility = View.VISIBLE
            if (state.remarkLineTv.text?.toString() != remarkSub) {
                state.remarkLineTv.text = remarkSub
            }
        } else {
            state.remarkLineTv.visibility = View.GONE
        }

        val idPart = when {
            privacyOn -> "微信号: ******"
            data.alias.isNotBlank() -> "微信号: ${data.alias}"
            data.wxid.isNotBlank() -> "微信号: ${data.wxid}"
            else -> ""
        }
        val regionPart = if (!privacyOn && data.region.isNotBlank()) "地区: ${data.region}" else ""
        val metaLine = listOf(idPart, regionPart).filter { it.isNotBlank() }.joinToString("  ·  ")
        if (metaLine.isNotBlank()) {
            state.idRegionLineTv.visibility = View.VISIBLE
            if (state.idRegionLineTv.text?.toString() != metaLine) {
                state.idRegionLineTv.text = metaLine
            }
        } else {
            state.idRegionLineTv.visibility = View.GONE
        }

        if (!privacyOn && data.signature.isNotBlank()) {
            state.bioCard.visibility = View.VISIBLE
            if (state.bioBodyTv.text?.toString() != data.signature) {
                state.bioBodyTv.text = data.signature
            }
        } else {
            state.bioCard.visibility = View.GONE
        }

        state.momentsCard.visibility = if (data.momentsTarget != null) View.VISIBLE else View.GONE
        if (data.momentsTarget != null) {
            bindMomentsThumbnails(activity, state, if (privacyOn) emptyList() else data.momentsThumbs, privacyOn)
        }

        state.sendMsgBtn.visibility = if (data.sendMsgTarget != null) View.VISIBLE else View.GONE
        state.callBtn.visibility = if (data.callTarget != null) View.VISIBLE else View.GONE
        state.moreInfoLinkTv.visibility = if (data.moreInfoTarget != null) View.VISIBLE else View.GONE
    }

    private fun bindMomentsThumbnails(
        activity: Activity,
        state: ProfileOverlayState,
        thumbs: List<ThumbItem>,
        privacyOn: Boolean
    ) {
        if (thumbs.isEmpty()) {
            state.momentsThumbRow.visibility = View.GONE
            state.momentsEmptyTv.visibility = View.VISIBLE
            state.momentsEmptyTv.text = if (privacyOn) "隐私模式已隐藏朋友圈预览" else "点击查看好友的朋友圈动态"
            state.lastThumbSig = ""
            return
        }
        state.momentsEmptyTv.visibility = View.GONE
        state.momentsThumbRow.visibility = View.VISIBLE

        val capped = thumbs.take(4)
        val sig = capped.joinToString(",") { "${it.keyId}:${it.isVideo}" }
        if (sig == state.lastThumbSig && state.momentsThumbRow.childCount == capped.size) return
        state.lastThumbSig = sig

        val dp = activity.resources.displayMetrics.density
        val gapPx = (8f * dp).roundToInt()
        val radiusPx = 12f * dp
        state.momentsThumbRow.removeAllViews()
        for (i in capped.indices) {
            val item = capped[i]
            val slot = FrameLayout(activity).apply {
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
                    }
                }
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (i > 0) marginStart = gapPx
                }
            }
            val iv = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(item.bitmap)
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            slot.addView(iv)
            if (item.isVideo) {
                val badge = FrameLayout(activity).apply {
                    background = roundedBg(0x88000000.toInt(), 10f * dp, Color.TRANSPARENT, 0)
                    layoutParams = FrameLayout.LayoutParams(
                        (20f * dp).roundToInt(),
                        (20f * dp).roundToInt(),
                        Gravity.BOTTOM or Gravity.START
                    ).apply {
                        marginStart = (6f * dp).roundToInt()
                        bottomMargin = (6f * dp).roundToInt()
                    }
                }
                badge.addView(VectorIconView(activity, IconKind.PLAY, Color.WHITE).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        (10f * dp).roundToInt(),
                        (10f * dp).roundToInt(),
                        Gravity.CENTER
                    )
                })
                slot.addView(badge)
            }
            state.momentsThumbRow.addView(slot)
        }
    }

    internal fun suppressNativeChrome(state: ProfileOverlayState) {
        state.nativeListRef?.get()?.let { lv ->
            if (lv.alpha != 0f) lv.alpha = 0f
        }
        state.nativeActionBarRef?.get()?.let { ab ->
            if (ab.alpha != 0f) ab.alpha = 0f

            if (ab.visibility == View.VISIBLE) ab.visibility = View.INVISIBLE
        }
    }

    private fun resolveStatusBarHeight(context: Context): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val h = if (id > 0) context.resources.getDimensionPixelSize(id) else 0
        return if (h > 0) h else (28f * context.resources.displayMetrics.density).roundToInt()
    }

    private fun resolveNavBarHeight(context: Context): Int {
        val id = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val h = if (id > 0) context.resources.getDimensionPixelSize(id) else 0
        return h.coerceAtMost((56f * context.resources.displayMetrics.density).roundToInt())
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        ((alpha.coerceIn(0, 255)) shl 24) or (color and 0x00FFFFFF)

    private fun roundedBg(fillColor: Int, radiusPx: Float, strokeColor: Int, strokeWidthPx: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fillColor)
            if (strokeWidthPx > 0 && Color.alpha(strokeColor) > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
    }

    internal class ClippedAvatarImageView(
        context: Context,
        initialRadiusPct: Int
    ) : ImageView(context) {
        private var radiusPct: Int = initialRadiusPct.coerceIn(0, 50)
        private val clipPath = Path()
        private val clipRect = RectF()
        private var pathW = 0
        private var pathH = 0
        private var pathPct = -1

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

        fun setAvatarRadiusPct(pct: Int) {
            val clamped = pct.coerceIn(0, 50)
            if (radiusPct != clamped) {
                radiusPct = clamped
                pathPct = -1
                if (!clipToOutline) clipToOutline = true
                invalidateOutline()
                invalidate()
            } else if (!clipToOutline) {
                clipToOutline = true
                invalidateOutline()
            }
        }

        override fun setImageBitmap(bm: Bitmap?) {
            if (scaleType != ScaleType.CENTER_CROP) scaleType = ScaleType.CENTER_CROP
            super.setImageBitmap(bm)
            if (!clipToOutline) clipToOutline = true
            invalidateOutline()
        }

        override fun setImageDrawable(drawable: Drawable?) {
            if (scaleType != ScaleType.CENTER_CROP) scaleType = ScaleType.CENTER_CROP
            super.setImageDrawable(drawable)
            if (!clipToOutline) clipToOutline = true
            invalidateOutline()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            rebuildClipPath(w, h)
            invalidateOutline()
        }

        private fun rebuildClipPath(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            if (pathW == w && pathH == h && pathPct == radiusPct) return
            pathW = w
            pathH = h
            pathPct = radiusPct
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

    private enum class IconKind { BACK, MORE_DOTS, CHAT, CALL, STAR_FILLED, STAR_OUTLINE, PLAY }

    private class VectorIconView(
        context: Context,
        private val kind: IconKind,
        initialColor: Int
    ) : View(context) {
        private var iconColor = initialColor
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        private val rectF = RectF()

        fun setIconColor(c: Int) {
            if (iconColor != c) {
                iconColor = c
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val s = min(width, height).toFloat()
            if (s <= 0f) return
            val glyph = when (kind) {
                IconKind.BACK -> DotLineGlyph.BACK
                IconKind.MORE_DOTS -> DotLineGlyph.MORE
                IconKind.CHAT -> DotLineGlyph.CHAT
                IconKind.CALL -> DotLineGlyph.CALL
                IconKind.STAR_FILLED -> DotLineGlyph.STAR_FILL
                IconKind.STAR_OUTLINE -> DotLineGlyph.STAR
                IconKind.PLAY -> DotLineGlyph.PLAY
            }
            DotLineIcons.draw(
                canvas, glyph, width * 0.5f, height * 0.5f, s,
                iconColor, strokePaint, fillPaint, path, rectF
            )
        }
    }
}
