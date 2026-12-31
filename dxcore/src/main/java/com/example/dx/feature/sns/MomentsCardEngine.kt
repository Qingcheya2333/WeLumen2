package com.example.dx.feature.sns

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.feature.globalBg.MaterialMonetScheme
import com.example.dx.feature.sns.MomentsActionBarAndDrawables.ClippedAvatarImageView
import com.example.dx.feature.sns.MomentsActionBarAndDrawables.CommentIconDrawable
import com.example.dx.feature.sns.MomentsActionBarAndDrawables.HeartIconDrawable
import com.example.dx.feature.sns.MomentsActionBarAndDrawables.MomentsCardDrawable
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal object MomentsCardEngine {
    internal const val TAG = "MomentsCard"
    internal const val TAG_KEY_CARD_STATE = 0x5A584D01

    internal const val SBS_LEFT_TEXT_RATIO = 0.56f
    internal const val SBS_GAP_RATIO = 0.03f
    internal const val SBS_RIGHT_MEDIA_RATIO = 0.41f
    internal const val MAX_TEXT_LINES = 4
    internal const val MAX_HORIZONTAL_PHOTOS = 5

    internal data class SideBySideColumns(
        val leftW: Int,
        val rightW: Int,
        val gapPx: Int
    )

    internal data class SideBySideGridSpec(
        val cols: Int,
        val tileW: Int,
        val tileH: Int,
        val gapPx: Int
    )

    internal fun computeSideBySideColumns(innerWidthPx: Int, dp: Float): SideBySideColumns =
        MomentsMediaLayoutEngine.computeSideBySideColumns(innerWidthPx, dp)

    internal fun computeSideBySideSingleMediaSize(rightW: Int, isVideo: Boolean, dp: Float): Pair<Int, Int> =
        MomentsMediaLayoutEngine.computeSideBySideSingleMediaSize(rightW, isVideo, dp)

    internal fun computeSideBySideGridSpec(
        availW: Int,
        visCount: Int,
        isRightColumn: Boolean,
        dp: Float
    ): SideBySideGridSpec = MomentsMediaLayoutEngine.computeSideBySideGridSpec(availW, visCount, isRightColumn, dp)

    internal fun computeSideBySideShiftY(
        tTop: Int,
        tH: Int,
        mH: Int,
        origStackBottom: Int
    ): Int = MomentsMediaLayoutEngine.computeSideBySideShiftY(tTop, tH, mH, origStackBottom)

    @Volatile internal var activeConfig: DxConfig? = null
    @Volatile internal var activeHooker: DxHooker? = null
    @Volatile private var cachedEnabled: Boolean = true
    @Volatile private var lastEnabledCheckMs: Long = 0L
    @Volatile private var cachedCfgSig: Int = 0
    @Volatile private var cachedCfgSigSchemeId: Int = 0
    @Volatile private var cachedCfgSigNight: Boolean = false
    @Volatile private var lastCfgSigCheckMs: Long = 0L
    private val coreHooksInstalled = AtomicBoolean(false)
    private val reflectorCache = ConcurrentHashMap<Class<*>, ItemReflector>()
    private val timelineCtxCache = Collections.synchronizedMap(java.util.WeakHashMap<Context, Boolean>())
    internal val mainHandler = Handler(Looper.getMainLooper())

    internal enum class AutoAction { NONE, LIKE, COMMENT }

    private data class ItemReflector(
        val isTimelineItem: Boolean,
        val getAvatarImage: Method? = null,
        val getNickNameText: Method? = null,
        val getPublishTimeText: Method? = null,
        val getContentText: Method? = null,
        val getContentContainer: Method? = null,
        val getRightPanelLayout: Method? = null,
        val getSubLayout: Method? = null,
        val getCommentImage: Method? = null,
        val getCommentContainer: Method? = null,
        val getDivider: Method? = null,
        val getWeComTagImage: Method? = null,
        val getCompanyNameText: Method? = null,
        val getData: Method? = null
    )

    internal class CardHolderState(
        val headerRow: LinearLayout,
        val dxAvatarView: ClippedAvatarImageView,
        val dxNickTv: TextView,
        val dxTimeTv: TextView,
        val footerBar: LinearLayout,
        val likeBtn: LinearLayout,
        val heartDrawable: HeartIconDrawable,
        val likeCountTv: TextView,
        val commentBtn: LinearLayout,
        val commentIconDrawable: CommentIconDrawable,
        val commentCountTv: TextView
    ) {
        var currentPostKey: String = ""
        var currentTalker: String = ""
        var currentLocalId: Int = 0
        var currentSnsLocalIdStr: String = ""
        var currentSnsId: Long = 0L
        var currentLiked: Boolean = false
        var currentLikeCount: Int = 0
        var currentCommentCount: Int = 0
        var nativeAvatarRef: WeakReference<ImageView>? = null
        var nativeNickRef: WeakReference<TextView>? = null
        var nativePublishTimeRef: WeakReference<TextView>? = null
        var nativeContentViewRef: WeakReference<ViewGroup>? = null
        var nativeContentContainerRef: WeakReference<ViewGroup>? = null
        var nativeRightPanelRef: WeakReference<ViewGroup>? = null
        var nativeSubLayoutRef: WeakReference<ViewGroup>? = null
        var nativeCommentImageRef: WeakReference<ImageView>? = null
        var nativeCommentContainerRef: WeakReference<ViewGroup>? = null
        var nativeDividerRef: WeakReference<View>? = null
        var nativeWeComTagRef: WeakReference<View>? = null
        var nativeCompanyNameRef: WeakReference<View>? = null
        var nativeRefsCaptured: Boolean = false
        var itemViewRef: WeakReference<ViewGroup>? = null
        var contentViewRef: WeakReference<ViewGroup>? = null
        var contentTvRef: WeakReference<TextView>? = null
        var opTvRef: WeakReference<TextView>? = null
        var textToggleListener: View.OnClickListener? = null
        var sideBySideApplied: Boolean = false
        var sideBySideLeftW: Int = 0
        var sideBySideRightW: Int = 0
        var sideBySideGapPx: Int = 0
        var sideBySideMediaSlotRef: WeakReference<View>? = null
        var sideBySideLayoutListener: View.OnLayoutChangeListener? = null
        var sideBySideRestore: SideBySideRestoreRecord? = null
        var lastStyledBodyTextHash: Int = 0

        var lastStyledDataIdentity: Int = 0
        var lastStyledConfigSig: Int = 0
        var lastStyledNight: Boolean = false
        var lastStyledExpanded: Boolean = false
        var lastStyledAvatarIdentity: Int = 0
        var lastStyledTextIdentity: Int = 0
        var lastStyledTextLen: Int = -1
        var lastStyledNickHash: Int = 0
        var lastStyledCommentChildren: Int = -1
        var lastStyledMediaHeight: Int = -1
        var lastStyledOverrideHash: Int = 0
        var lastFullMetricsSyncMs: Long = 0L
        var mediaCompactionDataId: Int = 0
        var mediaCompactionCount: Int = 0
    }

    internal class SideBySideRestoreRecord(
        val mode: Int,
        val originalParent: ViewGroup,
        val textSlot: View,
        val mediaSlot: View,
        val textOrigIndex: Int,
        val mediaOrigIndex: Int,
        val textOrigWidth: Int,
        val textOrigHeight: Int,
        val textOrigLeftMargin: Int,
        val textOrigTopMargin: Int,
        val textOrigRightMargin: Int,
        val textOrigBottomMargin: Int,
        val mediaOrigWidth: Int,
        val mediaOrigHeight: Int,
        val mediaOrigLeftMargin: Int,
        val mediaOrigTopMargin: Int,
        val mediaOrigRightMargin: Int,
        val mediaOrigBottomMargin: Int,
        val sbsRow: LinearLayout? = null,
        val savedMediaRelRules: IntArray? = null
    )

    private data class PostMetrics(
        val postKey: String,
        val talker: String,
        val localId: Int,
        val snsLocalIdStr: String,
        val snsId: Long,
        val liked: Boolean,
        val likeCount: Int,
        val commentCount: Int
    )

    @Volatile private var interactionGetSnsInfoMethod: Method? = null
    @Volatile private var dataGetSnsInfoField: Field? = null
    @Volatile private var snsInfoToSnsObjectMethod: Method? = null
    @Volatile private var improveToSnsInfoMethod: Method? = null
    @Volatile private var setMeasuredDimensionMethod: Method? = null

    fun resetHookState() {
        coreHooksInstalled.set(false)
        MomentsMediaLayoutEngine.resetHookState()
        MomentsCommentBeautifier.resetHookState()
    }

    fun install(config: DxConfig, hooker: DxHooker, classLoader: ClassLoader) {
        activeConfig = config
        activeHooker = hooker
        if (coreHooksInstalled.compareAndSet(false, true)) {
            hooker.registerOwnerResetCallback("global_bg") { resetHookState() }
            MomentsActionBarAndDrawables.installCoverCollapseHook(hooker, classLoader)
            MomentsActionBarAndDrawables.installHeaderNotifyHook(hooker, classLoader)
            MomentsActionBarAndDrawables.installCommentFooterHooks(hooker, classLoader)
            MomentsInteractionBridge.installInteractionUtilHooks(hooker, classLoader)
            MomentsInteractionBridge.installPopupSuppressHooks(hooker)
            MomentsMediaLayoutEngine.installProactiveMediaHooks(hooker, classLoader)
            MomentsCommentBeautifier.installHooks(
                hooker = hooker,
                classLoader = classLoader,
                isEnabledProvider = ::isEnabled,
                isTimelineCtx = ::isInsideTimelineActivity,
                paletteProvider = { ctx ->
                    val scheme = com.example.dx.feature.globalBg.GlobalBgFeature.resolveMonetScheme(ctx, activeConfig)
                    val night = scheme.isDark
                    val strokeLvl = (activeConfig?.getDotLineStrokeLevel() ?: 1).coerceIn(0, 2)
                    val outlineRgb = if (night) 0xFFFFFF else 0x000000
                    MomentsCommentBeautifier.CommentStylePalette(
                        isNight = night,
                        strokeLevel = strokeLvl,
                        outlineRgb = outlineRgb,
                        diy = buildCommentDiyOptions(activeConfig, scheme)
                    )
                }
            )
        }
    }

    fun isEnabled(): Boolean {
        val cfg = activeConfig ?: return true
        val now = SystemClock.uptimeMillis()
        if (now - lastEnabledCheckMs >= 250L) {
            lastEnabledCheckMs = now
            cachedEnabled = cfg.isFeatureEnabled("global_bg") && cfg.isMomentsCardEnabled()
        }
        return cachedEnabled
    }

    fun isActionPopupWindowActive(): Boolean =
        MomentsInteractionBridge.isActionPopupWindowActive()

    fun onActionPopupVisible(menuVg: ViewGroup): Boolean =
        MomentsInteractionBridge.onActionPopupVisible(menuVg)

    internal fun triggerNativeMomentsAction(state: CardHolderState, action: AutoAction) {
        MomentsInteractionBridge.triggerNativeMomentsAction(state, action)
    }

    private fun computeConfigSignature(scheme: MaterialMonetScheme?, isNight: Boolean): Int {
        val now = SystemClock.uptimeMillis()
        val schemeId = System.identityHashCode(scheme)
        if (now - lastCfgSigCheckMs < 250L && cachedCfgSigNight == isNight && cachedCfgSigSchemeId == schemeId) {
            return cachedCfgSig
        }
        val cfg = activeConfig
        var h = if (isNight) 1 else 0
        h = h * 31 + (cfg?.getMomentsCardOpacityPct() ?: 88)
        h = h * 31 + (cfg?.getDotLineStrokeLevel() ?: 1)
        h = h * 31 + (cfg?.getMomentsMaxTextLines() ?: MAX_TEXT_LINES)
        h = h * 31 + if (cfg?.isMomentsShowExpandHintEnabled() != false) 1 else 0
        h = h * 31 + (cfg?.getMomentsPhotoLayout()?.hashCode() ?: 0)
        h = h * 31 + (cfg?.getMomentsMaxHorizontalPhotos() ?: MAX_HORIZONTAL_PHOTOS)
        h = h * 31 + if (cfg?.isMomentsCompactSingleMediaEnabled() != false) 1 else 0
        h = h * 31 + (scheme?.cardSurface ?: 0)
        h = h * 31 + (scheme?.outlineVariant ?: 0)
        h = h * 31 + (scheme?.primary ?: 0)
        h = h * 31 + (cfg?.getMomentsCommentSymbolStyle()?.hashCode() ?: 0)
        h = h * 31 + (cfg?.getMomentsCommentContainerStyle()?.hashCode() ?: 0)
        h = h * 31 + (cfg?.getMomentsCommentSaturationPct() ?: 35)
        h = h * 31 + (cfg?.getMomentsCommentLineGapPct() ?: 100)
        h = h * 31 + (cfg?.getMomentsCommentDashDensityPct() ?: 100)
        h = h * 31 + (cfg?.getMomentsCommentRadiusDp() ?: 12)
        h = h * 31 + (cfg?.getGlobalCardRadiusDp() ?: 18)
        h = h * 31 + (cfg?.getGlobalAvatarRadiusPct() ?: 50)
        cachedCfgSig = h
        cachedCfgSigNight = isNight
        cachedCfgSigSchemeId = schemeId
        lastCfgSigCheckMs = now
        return h
    }

    private fun buildCommentDiyOptions(
        cfg: DxConfig?,
        scheme: MaterialMonetScheme?
    ): MomentsCommentBeautifier.CommentDiyOptions = MomentsCommentBeautifier.CommentDiyOptions(
        symbolStyle = cfg?.getMomentsCommentSymbolStyle() ?: DxConfig.COMMENT_SYMBOL_CURVE,
        containerStyle = cfg?.getMomentsCommentContainerStyle() ?: DxConfig.COMMENT_STYLE_RAIL,
        saturationPct = cfg?.getMomentsCommentSaturationPct() ?: 35,
        lineGapPct = cfg?.getMomentsCommentLineGapPct() ?: 100,
        dashDensityPct = cfg?.getMomentsCommentDashDensityPct() ?: 100,
        radiusDp = cfg?.getMomentsCommentRadiusDp() ?: 12,
        accentColor = scheme?.primary ?: 0xFF14161B.toInt()
    )

    fun isMomentsActivityName(name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        return name.contains("ImproveSnsTimeline") || name.contains("SnsTimeLineUI")
    }

    internal fun getSetMeasuredMethod(): Method? {
        setMeasuredDimensionMethod?.let { return it }
        return try {
            View::class.java.getDeclaredMethod(
                "setMeasuredDimension",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply {
                isAccessible = true
                setMeasuredDimensionMethod = this
            }
        } catch (_: Throwable) {
            null
        }
    }

    internal fun isProtectedCommentFooterView(v: View): Boolean =
        MomentsActionBarAndDrawables.isProtectedCommentFooterView(v)

    internal fun isInsideTimelineActivity(ctx: Context?): Boolean {
        if (ctx == null) return false
        timelineCtxCache[ctx]?.let { return it }
        var cur: Context? = ctx
        var guard = 0
        var result = false
        while (cur != null && guard++ < 8) {
            if (cur is Activity) {
                result = isMomentsActivityName(cur.javaClass.name)
                break
            }
            cur = (cur as? android.content.ContextWrapper)?.baseContext
        }
        timelineCtxCache[ctx] = result
        return result
    }

    internal fun unwrapActivityFromCtx(ctx: Context?): Activity? {
        var cur = ctx
        var guard = 0
        while (cur != null && guard++ < 8) {
            if (cur is Activity) return cur
            cur = (cur as? android.content.ContextWrapper)?.baseContext
        }
        return null
    }

    fun styleMomentsActionBar(bar: View, isNight: Boolean, dp: Float) {
        MomentsActionBarAndDrawables.styleMomentsActionBar(bar, isNight, dp)
    }

    fun configureMomentsListContainer(listVg: ViewGroup, dp: Float) {
        MomentsActionBarAndDrawables.ensureCommentFooterStyledForContext(listVg.context)
        if (!isEnabled()) return
        val hideCover = activeConfig?.isMomentsHideCoverEnabled() ?: true
        val topClearance = if (hideCover) MomentsActionBarAndDrawables.computeMomentsTopClearancePx(listVg.context, dp) else 0
        if (!listVg.clipToPadding) {
            listVg.clipToPadding = true
        }
        if (listVg.paddingTop != topClearance) {
            listVg.setPadding(listVg.paddingLeft, topClearance, listVg.paddingRight, listVg.paddingBottom)
        }
    }

    fun styleMomentsListChild(
        row: View,
        isNight: Boolean,
        dp: Float,
        scheme: MaterialMonetScheme?
    ): Boolean {
        if (!isEnabled()) return false
        if (row !is ViewGroup) return false

        if (MomentsActionBarAndDrawables.containsOwnCoverHeader(row, depth = 0)) {
            if (activeConfig?.isMomentsHideCoverEnabled() != false) {
                MomentsActionBarAndDrawables.collapseOwnCoverHeader(row, dp)
                return true
            }
            return false
        }

        val ref = getReflector(row.javaClass)
        if (ref.isTimelineItem) {
            styleTimelineCardItem(row, ref, isNight, dp, scheme)
            return true
        }
        return false
    }

    internal fun readCardAuthorNick(view: View): String? {
        val state = view.getTag(TAG_KEY_CARD_STATE) as? CardHolderState ?: return null
        val mirrored = state.dxNickTv.text?.toString()?.trim()
        if (!mirrored.isNullOrEmpty()) return mirrored
        return state.nativeNickRef?.get()?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun getReflector(cls: Class<*>): ItemReflector {
        return reflectorCache.computeIfAbsent(cls) { c ->
            val avatar = findNoArgMethod(c, "getAvatarImage")
            val right = findNoArgMethod(c, "getRightPanelLayout")
            val content = findNoArgMethod(c, "getContentText")
            if (avatar == null || right == null || content == null) {
                ItemReflector(isTimelineItem = false)
            } else {
                ItemReflector(
                    isTimelineItem = true,
                    getAvatarImage = avatar,
                    getNickNameText = findNoArgMethod(c, "getNickNameText"),
                    getPublishTimeText = findNoArgMethod(c, "getPublishTimeText"),
                    getContentText = content,
                    getContentContainer = findNoArgMethod(c, "getContentContainer"),
                    getRightPanelLayout = right,
                    getSubLayout = findNoArgMethod(c, "getSubLayout"),
                    getCommentImage = findNoArgMethod(c, "getCommentImage"),
                    getCommentContainer = findNoArgMethod(c, "getCommentContainer"),
                    getDivider = findNoArgMethod(c, "getDivider"),
                    getWeComTagImage = findNoArgMethod(c, "getWeComTagImage"),
                    getCompanyNameText = findNoArgMethod(c, "getCompanyNameText"),
                    getData = findNoArgMethod(c, "getData")
                )
            }
        }
    }

    private fun findNoArgMethod(cls: Class<*>, name: String): Method? {
        var cur: Class<*>? = cls
        while (cur != null && cur != View::class.java && cur != Object::class.java) {
            try {
                val m = cur.getDeclaredMethod(name)
                m.isAccessible = true
                return m
            } catch (_: Throwable) {
            }
            cur = cur.superclass
        }
        return null
    }

    private fun styleTimelineCardItem(
        itemView: ViewGroup,
        ref: ItemReflector,
        isNight: Boolean,
        dp: Float,
        scheme: MaterialMonetScheme?
    ) {

        val existingState = itemView.getTag(TAG_KEY_CARD_STATE) as? CardHolderState
        val cfgSig = computeConfigSignature(scheme, isNight)
        val rawDataObj = invokeSafe(ref.getData, itemView)
        val dataIdentity = System.identityHashCode(rawDataObj)

        val avatar: ImageView?
        val nickName: TextView?
        val publishTime: TextView?
        val contentView: ViewGroup?
        val contentContainer: ViewGroup?
        val rightPanel: ViewGroup?
        val subLayout: ViewGroup?
        val commentImage: ImageView?
        val commentContainer: ViewGroup?
        val divider: View?
        val weComTag: View?
        val companyName: View?

        if (existingState != null && existingState.nativeRefsCaptured) {
            avatar = existingState.nativeAvatarRef?.get()
            nickName = existingState.nativeNickRef?.get()
            publishTime = existingState.nativePublishTimeRef?.get()
            contentView = existingState.nativeContentViewRef?.get()
            contentContainer = existingState.nativeContentContainerRef?.get()
            rightPanel = existingState.nativeRightPanelRef?.get()
            subLayout = existingState.nativeSubLayoutRef?.get()
            commentImage = existingState.nativeCommentImageRef?.get()
            commentContainer = existingState.nativeCommentContainerRef?.get()
            divider = existingState.nativeDividerRef?.get()
            weComTag = existingState.nativeWeComTagRef?.get()
            companyName = existingState.nativeCompanyNameRef?.get()

            val avIdentity = System.identityHashCode(avatar?.drawable)
            val cachedTv = existingState.contentTvRef?.get()
            val curTvSeq = cachedTv?.text
            val tvIdentity = System.identityHashCode(curTvSeq)
            val tvLen = curTvSeq?.length ?: -1
            val bodyTextHashNow = MomentsTextFoldAndScrollEngine.computeBodyTextFingerprint(contentView)
            val nickHash = nickName?.text?.hashCode() ?: 0
            val cmtChildren = MomentsCommentBeautifier.computeCommentFingerprint(commentContainer)
            val mediaHNow = contentContainer?.height ?: -1
            val isExpNow = MomentsTextFoldAndScrollEngine.isExpanded(existingState.currentPostKey)
            val ovNow = MomentsInteractionBridge.getOptimisticLikeOverride(existingState.currentPostKey)?.hashCode() ?: 0
            val nowMs = SystemClock.uptimeMillis()
            val metricsFresh = (nowMs - existingState.lastFullMetricsSyncMs) < 2500L

            val mediaHeightStable = existingState.lastStyledMediaHeight == mediaHNow ||
                kotlin.math.abs(mediaHNow - existingState.lastStyledMediaHeight) <= (8f * dp).toInt() ||
                (existingState.mediaCompactionDataId == dataIdentity && existingState.mediaCompactionCount >= 2)

            val wantSbsModeNow = activeConfig?.getMomentsPhotoLayout() == DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE
            val mediaRootCheck = MomentsMediaLayoutEngine.resolveMediaRootForSideBySide(
                contentContainer, rightPanel, contentView, commentContainer, existingState
            )
            val hasMNow = mediaRootCheck != null
            val emptyMediaVoid = !hasMNow && contentContainer != null &&
                (contentContainer.minimumHeight > 0 ||
                    (contentContainer.layoutParams?.height ?: 0) > 0 ||
                    (contentContainer.height > (80f * dp).toInt() &&
                        !MomentsMediaLayoutEngine.hasVisibleNonEmptyContent(contentContainer) &&
                        (existingState.mediaCompactionDataId != dataIdentity || existingState.mediaCompactionCount < 2)))
            val sbsStateOk = if (wantSbsModeNow) {
                val hasT = MomentsTextFoldAndScrollEngine.hasNonEmptyPostText(contentView)
                val expectedSbs = hasT && hasMNow
                val colsNow = if (expectedSbs && itemView.width > 0) {
                    computeSideBySideColumns(itemView.width - itemView.paddingLeft - itemView.paddingRight, dp)
                } else null
                val widthMatches = colsNow == null ||
                    kotlin.math.abs(colsNow.leftW - existingState.sideBySideLeftW) <= (6f * dp).toInt()
                val recNow = existingState.sideBySideRestore
                val layoutStillAttached = !expectedSbs || (recNow != null && when (recNow.mode) {
                    MomentsMediaLayoutEngine.SBS_MODE_LINEAR_ROW, MomentsMediaLayoutEngine.SBS_MODE_WRAPPER_FALLBACK ->
                        recNow.sbsRow != null &&
                            recNow.sbsRow.parent === recNow.originalParent &&
                            recNow.textSlot.parent === recNow.sbsRow &&
                            recNow.mediaSlot.parent === recNow.sbsRow
                    MomentsMediaLayoutEngine.SBS_MODE_CONSTRAINT ->
                        recNow.originalParent.getTag(MomentsMediaLayoutEngine.TAG_KEY_SBS_CL_SPEC) is MomentsMediaLayoutEngine.SideBySideClSpec &&
                            recNow.textSlot.layoutParams?.width == existingState.sideBySideLeftW &&
                            recNow.mediaSlot.layoutParams?.width == existingState.sideBySideRightW
                    else ->
                        recNow.textSlot.layoutParams?.width == existingState.sideBySideLeftW &&
                            recNow.mediaSlot.layoutParams?.width == existingState.sideBySideRightW
                })
                existingState.sideBySideApplied == expectedSbs && widthMatches && layoutStillAttached
            } else {
                !existingState.sideBySideApplied
            }

            if (existingState.lastStyledDataIdentity == dataIdentity &&
                existingState.lastStyledConfigSig == cfgSig &&
                existingState.lastStyledNight == isNight &&
                existingState.lastStyledExpanded == isExpNow &&
                existingState.lastStyledAvatarIdentity == avIdentity &&
                existingState.lastStyledTextIdentity == tvIdentity &&
                existingState.lastStyledTextLen == tvLen &&
                existingState.lastStyledBodyTextHash == bodyTextHashNow &&
                existingState.lastStyledNickHash == nickHash &&
                existingState.lastStyledCommentChildren == cmtChildren &&
                mediaHeightStable &&
                !emptyMediaVoid &&
                existingState.lastStyledOverrideHash == ovNow &&
                itemView.background is MomentsCardDrawable &&
                sbsStateOk
            ) {

                if (avatar != null && avatar.visibility != View.GONE) avatar.visibility = View.GONE
                if (nickName != null && nickName.visibility != View.GONE) nickName.visibility = View.GONE
                if (divider != null && divider.visibility != View.GONE) divider.visibility = View.GONE
                val liveAvPct = (activeConfig?.getGlobalAvatarRadiusPct() ?: 50).coerceIn(0, 50)
                existingState.dxAvatarView.setAvatarRadiusPct(liveAvPct)
                MomentsActionBarAndDrawables.ensureFooterPlacedAboveComments(
                    existingState.footerBar, itemView, rightPanel, commentContainer, dp
                )
                if (existingState.sideBySideApplied) {
                    MomentsMediaLayoutEngine.syncSideBySideMarginsIfNeeded(existingState, contentView)
                }
                if (cachedTv != null) {
                    val clamp = activeConfig?.getMomentsMaxTextLines() ?: MAX_TEXT_LINES
                    val wantMax = if (clamp <= 0 || isExpNow) Int.MAX_VALUE else clamp
                    if (cachedTv.maxLines != wantMax) {
                        cachedTv.maxLines = wantMax
                    }
                }

                if (!metricsFresh) {
                    val mutedText = if (isNight) 0xFF989DA8.toInt() else 0xFF8A8F99.toInt()
                    val m = readPostMetrics(itemView, ref, commentContainer, preloadedData = rawDataObj)
                    val ov = MomentsInteractionBridge.getOptimisticLikeOverride(m.postKey)
                    MomentsActionBarAndDrawables.updateFooterCountsOnly(
                        existingState,
                        displayLiked = ov?.first ?: m.liked,
                        displayLikeCount = ov?.second ?: m.likeCount,
                        displayCommentCount = m.commentCount,
                        mutedText = mutedText
                    )
                    existingState.lastFullMetricsSyncMs = nowMs
                }
                return
            }
        } else {
            avatar = invokeSafe(ref.getAvatarImage, itemView) as? ImageView
            nickName = invokeSafe(ref.getNickNameText, itemView) as? TextView
            publishTime = invokeSafe(ref.getPublishTimeText, itemView) as? TextView
            contentView = invokeSafe(ref.getContentText, itemView) as? ViewGroup
            contentContainer = invokeSafe(ref.getContentContainer, itemView) as? ViewGroup
            rightPanel = invokeSafe(ref.getRightPanelLayout, itemView) as? ViewGroup
            subLayout = invokeSafe(ref.getSubLayout, itemView) as? ViewGroup
            commentImage = invokeSafe(ref.getCommentImage, itemView) as? ImageView
            commentContainer = invokeSafe(ref.getCommentContainer, itemView) as? ViewGroup
            divider = invokeSafe(ref.getDivider, itemView) as? View
            weComTag = invokeSafe(ref.getWeComTagImage, itemView) as? View
            companyName = invokeSafe(ref.getCompanyNameText, itemView) as? View
        }

        val fillColor = MomentsActionBarAndDrawables.resolveCardFillColor(isNight, scheme)
        val strokeLvl = (activeConfig?.getDotLineStrokeLevel() ?: 1).coerceIn(0, 2)
        val outlineRgb = (scheme?.outlineVariant ?: if (isNight) 0x2E3442 else 0xD5DCE6) and 0x00FFFFFF
        val strokeAlpha = when (strokeLvl) {
            0 -> if (isNight) 0x2A else 0x34
            2 -> if (isNight) 0xB8 else 0xD2
            else -> if (isNight) 0x72 else 0x8C
        }
        val strokeColor = (strokeAlpha shl 24) or outlineRgb
        val strokeW = (when (strokeLvl) {
            0 -> 0.55f
            2 -> 1.35f
            else -> 0.95f
        } * dp).coerceAtLeast(1f)
        val cardRadiusPx = (activeConfig?.getGlobalCardRadiusDp()?.toFloat() ?: 18f) * dp
        val curBg = itemView.background
        if (curBg !is MomentsCardDrawable || curBg.fillColor != fillColor || curBg.strokeColor != strokeColor || kotlin.math.abs(curBg.radiusPx - cardRadiusPx) > 0.5f) {
            itemView.background = MomentsCardDrawable(
                fillColor = fillColor,
                strokeColor = strokeColor,
                radiusPx = cardRadiusPx,
                insetHPx = (12f * dp).toInt(),
                insetVPx = (4f * dp).toInt(),
                strokeWidthPx = strokeW
            )
        }

        val padH = (24f * dp).toInt()
        val padTop = (13f * dp).toInt()
        val padBottom = (11f * dp).toInt()
        if (itemView.paddingLeft != padH || itemView.paddingTop != padTop ||
            itemView.paddingRight != padH || itemView.paddingBottom != padBottom
        ) {
            itemView.setPadding(padH, padTop, padH, padBottom)
        }
        if (divider != null && divider.visibility != View.GONE) {
            divider.visibility = View.GONE
        }

        val state = existingState ?: MomentsActionBarAndDrawables.buildAndAttachMirrorStructure(
            itemView, rightPanel, commentContainer, isNight, dp
        )
        MomentsActionBarAndDrawables.ensureFooterPlacedAboveComments(
            state.footerBar, itemView, rightPanel, commentContainer, dp
        )

        if (!state.nativeRefsCaptured) {
            state.nativeAvatarRef = if (avatar != null) WeakReference(avatar) else null
            state.nativeNickRef = if (nickName != null) WeakReference(nickName) else null
            state.nativePublishTimeRef = if (publishTime != null) WeakReference(publishTime) else null
            state.nativeContentViewRef = if (contentView != null) WeakReference(contentView) else null
            state.nativeContentContainerRef = if (contentContainer != null) WeakReference(contentContainer) else null
            state.nativeRightPanelRef = if (rightPanel != null) WeakReference(rightPanel) else null
            state.nativeSubLayoutRef = if (subLayout != null) WeakReference(subLayout) else null
            state.nativeCommentImageRef = if (commentImage != null) WeakReference(commentImage) else null
            state.nativeCommentContainerRef = if (commentContainer != null) WeakReference(commentContainer) else null
            state.nativeDividerRef = if (divider != null) WeakReference(divider) else null
            state.nativeWeComTagRef = if (weComTag != null) WeakReference(weComTag) else null
            state.nativeCompanyNameRef = if (companyName != null) WeakReference(companyName) else null
            state.nativeRefsCaptured = true
        }
        state.itemViewRef = WeakReference(itemView)

        if (avatar != null && avatar.visibility != View.GONE) avatar.visibility = View.GONE
        if (nickName != null && nickName.visibility != View.GONE) nickName.visibility = View.GONE
        if (weComTag != null && weComTag.visibility != View.GONE) weComTag.visibility = View.GONE
        if (companyName != null && companyName.visibility != View.GONE) companyName.visibility = View.GONE

        if (rightPanel != null) {
            MomentsActionBarAndDrawables.compactRightPanelMargins(rightPanel, itemView)
        }

        MomentsActionBarAndDrawables.clearNestedNativeBackgrounds(itemView, state, commentContainer)

        val primaryText = if (isNight) 0xFFF5F5F7.toInt() else 0xFF14161A.toInt()
        val bodyText = if (isNight) 0xFFE8EBF0.toInt() else 0xFF1F2229.toInt()
        val mutedText = if (isNight) 0xFF989DA8.toInt() else 0xFF8A8F99.toInt()

        if (avatar != null) {
            val avDrawable = avatar.drawable
            if (avDrawable != null && state.dxAvatarView.drawable !== avDrawable) {
                state.dxAvatarView.setImageDrawable(avDrawable)
            }
            MomentsActionBarAndDrawables.applyLiveAvatarClip(avatar)
        }
        MomentsActionBarAndDrawables.applyLiveAvatarClip(state.dxAvatarView)
        MomentsActionBarAndDrawables.clipCardAvatarsRecursive(itemView, state.dxAvatarView, contentContainer, depth = 0)
        val nickStr = nickName?.text?.toString()?.trim().orEmpty()
        if (state.dxNickTv.currentTextColor != primaryText) {
            state.dxNickTv.setTextColor(primaryText)
        }
        if (state.dxNickTv.text?.toString() != nickStr) {
            state.dxNickTv.text = nickStr
        }
        val timeStr = publishTime?.text?.toString()?.trim().orEmpty()
        if (state.dxTimeTv.currentTextColor != mutedText) {
            state.dxTimeTv.setTextColor(mutedText)
        }
        if (state.dxTimeTv.text?.toString() != timeStr) {
            state.dxTimeTv.text = timeStr
        }
        val wantTimeVis = if (timeStr.isNotEmpty()) View.VISIBLE else View.GONE
        if (state.dxTimeTv.visibility != wantTimeVis) {
            state.dxTimeTv.visibility = wantTimeVis
        }

        val actionRow = (commentImage?.parent as? ViewGroup) ?: subLayout
        if (actionRow != null && actionRow !== rightPanel && actionRow !== itemView) {
            if (actionRow.alpha != 0f) actionRow.alpha = 0f
            val rlp = actionRow.layoutParams
            if (rlp != null && rlp.height != 1) {
                rlp.height = 1
                if (rlp is ViewGroup.MarginLayoutParams) {
                    rlp.topMargin = 0
                    rlp.bottomMargin = 0
                }
                actionRow.layoutParams = rlp
            }
        }
        if (subLayout != null && subLayout !== actionRow && subLayout.alpha != 0f) {
            subLayout.alpha = 0f
        }
        if (commentImage != null && commentImage.alpha != 0f) {
            commentImage.alpha = 0f
        }

        val metrics = readPostMetrics(itemView, ref, commentContainer, preloadedData = rawDataObj)
        state.currentPostKey = metrics.postKey
        state.currentTalker = metrics.talker
        state.currentLocalId = metrics.localId
        state.currentSnsLocalIdStr = metrics.snsLocalIdStr
        state.currentSnsId = metrics.snsId
        val override = MomentsInteractionBridge.getOptimisticLikeOverride(metrics.postKey)
        val displayLiked = override?.first ?: metrics.liked
        val displayLikeCount = override?.second ?: metrics.likeCount
        val displayCommentCount = metrics.commentCount

        val isSideBySideMode = activeConfig?.getMomentsPhotoLayout() == DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE
        val hasText = MomentsTextFoldAndScrollEngine.hasNonEmptyPostText(contentView)
        val mediaRoot = MomentsMediaLayoutEngine.resolveMediaRootForSideBySide(
            contentContainer, rightPanel, contentView, commentContainer, state
        )
        val hasMedia = mediaRoot != null

        val existingRec = state.sideBySideRestore
        val alreadyWrappedInRow = existingRec != null &&
            (existingRec.mode == MomentsMediaLayoutEngine.SBS_MODE_LINEAR_ROW ||
                existingRec.mode == MomentsMediaLayoutEngine.SBS_MODE_WRAPPER_FALLBACK) &&
            existingRec.sbsRow != null &&
            existingRec.sbsRow.parent === existingRec.originalParent &&
            existingRec.textSlot.parent === existingRec.sbsRow &&
            existingRec.mediaSlot.parent === existingRec.sbsRow

        val sbsPlacement: Triple<ViewGroup, View, View>? = if (isSideBySideMode && hasText && hasMedia && contentView != null) {
            if (alreadyWrappedInRow && existingRec != null) {
                Triple(existingRec.originalParent, existingRec.textSlot, existingRec.mediaSlot)
            } else {
                val lca = MomentsMediaLayoutEngine.findLowestCommonAncestor(contentView, mediaRoot, stopAt = itemView)
                if (lca != null) {
                    val tSlot = MomentsMediaLayoutEngine.findDirectChildOf(lca, contentView)
                    val mSlot = MomentsMediaLayoutEngine.findDirectChildOf(lca, mediaRoot)
                    if (tSlot != null && mSlot != null && tSlot !== mSlot) {
                        Triple(lca, tSlot, mSlot)
                    } else null
                } else null
            }
        } else null

        if (isSideBySideMode && sbsPlacement == null && (hasText || hasMedia)) {
            val diagKey = "t=$hasText:m=$hasMedia:cv=${contentView?.javaClass?.simpleName}:mr=${mediaRoot?.javaClass?.simpleName}:rp=${rightPanel?.javaClass?.simpleName}"
            if (MomentsMediaLayoutEngine.loggedSbsFallbackReasons.add(diagKey)) {
                DxLog.d(TAG, "Side-by-side skipped for item: $diagKey")
            }
        }

        val shouldSideBySide = sbsPlacement != null
        val sbsLeftW: Int
        val sbsRightW: Int
        val sbsGapPx: Int
        if (shouldSideBySide) {
            val itemW = itemView.width.takeIf { it > 0 } ?: itemView.resources.displayMetrics.widthPixels
            val innerW = (itemW - itemView.paddingLeft - itemView.paddingRight).coerceAtLeast((240f * dp).toInt())
            val cols = computeSideBySideColumns(innerW, dp)
            sbsGapPx = cols.gapPx
            sbsLeftW = cols.leftW
            sbsRightW = cols.rightW
        } else {
            sbsGapPx = 0
            sbsLeftW = 0
            sbsRightW = 0
        }

        if (contentView != null) {
            val accentColor = scheme?.primary ?: if (isNight) 0xFF93C5FD.toInt() else 0xFF334155.toInt()
            MomentsTextFoldAndScrollEngine.stylePostTextContent(
                contentView = contentView,
                itemView = itemView,
                state = state,
                postKey = metrics.postKey,
                bodyColor = bodyText,
                accentColor = accentColor,
                dp = dp,
                overrideAvailW = sbsLeftW
            )
        }

        val curMediaH = (mediaRoot ?: contentContainer)?.height ?: -1
        if (state.mediaCompactionDataId != dataIdentity) {
            state.mediaCompactionDataId = dataIdentity
            state.mediaCompactionCount = 0
        }
        val sideBySideStateChanged = state.sideBySideApplied != shouldSideBySide ||
            (shouldSideBySide && kotlin.math.abs(state.sideBySideRightW - sbsRightW) > (2f * dp).toInt())
        val mediaHeightJumped = kotlin.math.abs(curMediaH - state.lastStyledMediaHeight) > (8f * dp).toInt()
        val sbsWidthOverflow = shouldSideBySide && mediaRoot != null && mediaRoot.width > sbsRightW + (8f * dp).toInt()
        val mediaNeedsSync = state.lastStyledDataIdentity != dataIdentity ||
            state.lastStyledConfigSig != cfgSig ||
            sideBySideStateChanged ||
            sbsWidthOverflow ||
            (mediaHeightJumped && state.mediaCompactionCount < 2)
        if (mediaNeedsSync) {
            state.mediaCompactionCount++
            val targetMediaContainer = (mediaRoot as? ViewGroup) ?: contentContainer
            if (targetMediaContainer != null) {
                MomentsMediaLayoutEngine.stylePostMediaContainer(targetMediaContainer, dp, sideBySideRightW = sbsRightW)
                if (!targetMediaContainer.hasOnClickListeners()) {
                    targetMediaContainer.setOnClickListener { v ->
                        MomentsTextFoldAndScrollEngine.openMomentsDetailPage(v.context, state)
                    }
                }
            }
            if (contentContainer != null && contentContainer !== targetMediaContainer) {
                MomentsMediaLayoutEngine.stylePostMediaContainer(contentContainer, dp, sideBySideRightW = sbsRightW)
            }
            if (rightPanel != null && rightPanel !== contentContainer && rightPanel !== targetMediaContainer) {
                MomentsMediaLayoutEngine.scanAndHookMultiPhotoRecursive(
                    rightPanel, targetMediaContainer ?: contentContainer, dp, depth = 0, sideBySideRightW = sbsRightW
                )
                if (!rightPanel.hasOnClickListeners()) {
                    rightPanel.setOnClickListener { v ->
                        MomentsTextFoldAndScrollEngine.openMomentsDetailPage(v.context, state)
                    }
                }
            }
        }

        MomentsMediaLayoutEngine.applyOrRestoreSideBySideLayout(
            state = state,
            itemView = itemView,
            contentView = contentView,
            lcaParent = sbsPlacement?.first,
            textSlot = sbsPlacement?.second,
            mediaSlot = sbsPlacement?.third,
            shouldSideBySide = shouldSideBySide,
            leftW = sbsLeftW,
            rightW = sbsRightW,
            gapPx = sbsGapPx,
            dp = dp
        )

        if (!hasMedia) {
            if (contentContainer != null) {
                MomentsMediaLayoutEngine.collapseEmptyMediaContainerIfNeeded(contentContainer, dp)
            }
            if (displayLikeCount == 0 && displayCommentCount == 0) {
                MomentsMediaLayoutEngine.logUnexpectedTallTextOnlyCardIfNeeded(
                    itemView, rightPanel, contentContainer, dp
                )
            }
        }

        MomentsActionBarAndDrawables.updateFooterCountsOnly(
            state, displayLiked, displayLikeCount, displayCommentCount, mutedText
        )

        val cmtChildCnt = MomentsCommentBeautifier.computeCommentFingerprint(commentContainer)
        if (commentContainer != null &&
            (state.lastStyledDataIdentity != dataIdentity ||
                state.lastStyledConfigSig != cfgSig ||
                state.lastStyledNight != isNight ||
                state.lastStyledCommentChildren != cmtChildCnt)
        ) {
            val hasInteraction = displayLikeCount > 0 || displayCommentCount > 0 ||
                MomentsActionBarAndDrawables.hasVisibleChildText(commentContainer)
            if (hasInteraction) {
                if (commentContainer.background != null) commentContainer.background = null
                MomentsCommentBeautifier.styleCommentBlock(
                    interactionRoot = commentContainer,
                    postAuthorNick = nickStr,
                    isNight = isNight,
                    dp = dp,
                    strokeLevel = strokeLvl,
                    outlineRgb = if (isNight) 0xFFFFFF else 0x000000,
                    diy = buildCommentDiyOptions(activeConfig, scheme)
                )
            }
        }
        val finalCmtSig = MomentsCommentBeautifier.computeCommentFingerprint(commentContainer)

        val styledTv = state.contentTvRef?.get()
        state.lastStyledDataIdentity = dataIdentity
        state.lastStyledConfigSig = cfgSig
        state.lastStyledNight = isNight
        state.lastStyledExpanded = MomentsTextFoldAndScrollEngine.isExpanded(metrics.postKey)
        state.lastStyledAvatarIdentity = System.identityHashCode(avatar?.drawable)
        state.lastStyledTextIdentity = System.identityHashCode(styledTv?.text)
        state.lastStyledTextLen = styledTv?.text?.length ?: -1
        state.lastStyledBodyTextHash = MomentsTextFoldAndScrollEngine.computeBodyTextFingerprint(contentView)
        state.lastStyledNickHash = nickName?.text?.hashCode() ?: 0
        state.lastStyledCommentChildren = finalCmtSig
        state.lastStyledMediaHeight = (mediaRoot ?: contentContainer)?.height ?: -1
        state.lastStyledOverrideHash = override?.hashCode() ?: 0
        state.lastFullMetricsSyncMs = SystemClock.uptimeMillis()
    }

    private fun readPostMetrics(
        itemView: ViewGroup,
        ref: ItemReflector,
        commentContainer: ViewGroup?,
        preloadedData: Any? = null
    ): PostMetrics {
        var snsInfoObj: Any? = null

        val data = preloadedData ?: invokeSafe(ref.getData, itemView)
        if (data != null) {
            snsInfoObj = unwrapImproveSnsInfo(data)
        }

        if (snsInfoObj == null && commentContainer != null) {
            val inter = findInteractionLayout(commentContainer)
            if (inter != null) {
                try {
                    val m = interactionGetSnsInfoMethod
                        ?: inter.javaClass.getMethod("getSnsInfo").also { interactionGetSnsInfoMethod = it }
                    snsInfoObj = m.invoke(inter)
                } catch (_: Throwable) {
                }
            }
        }

        if (snsInfoObj != null) {
            val rawSnsInfo = extractRawSnsInfo(snsInfoObj)
            val talker = readStringMethodOrField(rawSnsInfo ?: snsInfoObj, "getUserName", "field_userName")
            val localId = readIntFieldAny(rawSnsInfo ?: snsInfoObj, "localid")
            val snsLocalIdStr = readStringMethodOrField(rawSnsInfo, "getLocalid", "").ifEmpty {
                if (localId > 0) "sns_table_$localId" else ""
            }
            val snsObj = extractSnsObject(snsInfoObj)
            val objId = if (snsObj != null) readLongField(snsObj, "Id") else 0L
            val fieldSnsId = readLongFieldAny(rawSnsInfo ?: snsInfoObj, "field_snsId")
            val resolvedSnsId = if (objId != 0L) objId else fieldSnsId
            if (snsObj != null) {
                val likeFlag = readIntField(snsObj, "LikeFlag")
                val likeListSz = (readObjField(snsObj, "LikeUserList") as? Collection<*>)?.size ?: 0
                val likeCount = maxOf(readIntField(snsObj, "LikeCount"), likeListSz)
                val cmtListSz = (readObjField(snsObj, "CommentUserList") as? Collection<*>)?.size ?: 0
                val cmtCount = maxOf(readIntField(snsObj, "CommentCount"), cmtListSz)
                return PostMetrics(
                    postKey = if (resolvedSnsId != 0L) resolvedSnsId.toString() else System.identityHashCode(snsInfoObj).toString(),
                    talker = talker,
                    localId = localId,
                    snsLocalIdStr = snsLocalIdStr,
                    snsId = resolvedSnsId,
                    liked = likeFlag == 1,
                    likeCount = likeCount.coerceAtLeast(0),
                    commentCount = cmtCount.coerceAtLeast(0)
                )
            }
            return PostMetrics(
                postKey = if (resolvedSnsId != 0L) resolvedSnsId.toString() else System.identityHashCode(snsInfoObj).toString(),
                talker = talker,
                localId = localId,
                snsLocalIdStr = snsLocalIdStr,
                snsId = resolvedSnsId,
                liked = false,
                likeCount = 0,
                commentCount = 0
            )
        }
        return PostMetrics(
            postKey = System.identityHashCode(itemView).toString(),
            talker = "",
            localId = 0,
            snsLocalIdStr = "",
            snsId = 0L,
            liked = false,
            likeCount = 0,
            commentCount = 0
        )
    }

    private fun findInteractionLayout(vg: ViewGroup): View? {
        if (vg.javaClass.name.endsWith("ImproveInteractionLayout")) return vg
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c.javaClass.name.endsWith("ImproveInteractionLayout")) return c
            if (c is ViewGroup) findInteractionLayout(c)?.let { return it }
        }
        return null
    }

    private fun unwrapImproveSnsInfo(data: Any): Any? {
        if (findSnsObjectMethod(data.javaClass) != null) return data
        val cached = dataGetSnsInfoField
        if (cached != null && cached.declaringClass.isInstance(data)) {
            return try { cached.get(data) } catch (_: Throwable) { null }
        }
        for (f in data.javaClass.declaredFields) {
            if (f.type.isPrimitive || f.type == String::class.java) continue
            try {
                f.isAccessible = true
                val v = f.get(data) ?: continue
                if (findSnsObjectMethod(v.javaClass) != null) {
                    dataGetSnsInfoField = f
                    return v
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun findSnsObjectMethod(cls: Class<*>): Method? {
        val cached = snsInfoToSnsObjectMethod
        if (cached != null && cached.declaringClass.isAssignableFrom(cls)) return cached
        var cur: Class<*>? = cls
        while (cur != null && cur != Object::class.java) {
            for (m in cur.declaredMethods) {
                if (m.parameterCount == 0 && m.returnType.name.endsWith(".SnsObject")) {
                    m.isAccessible = true
                    snsInfoToSnsObjectMethod = m
                    return m
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun extractSnsObject(snsInfo: Any): Any? {
        val m = findSnsObjectMethod(snsInfo.javaClass) ?: return null
        return try { m.invoke(snsInfo) } catch (_: Throwable) { null }
    }

    private fun extractRawSnsInfo(obj: Any): Any? {
        if (obj.javaClass.name == "com.tencent.mm.plugin.sns.storage.SnsInfo") return obj
        val cached = improveToSnsInfoMethod
        if (cached != null && cached.declaringClass.isAssignableFrom(obj.javaClass)) {
            return try { cached.invoke(obj) } catch (_: Throwable) { null }
        }
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Object::class.java) {
            for (m in cur.declaredMethods) {
                if (m.parameterCount == 0 && m.returnType.name == "com.tencent.mm.plugin.sns.storage.SnsInfo") {
                    m.isAccessible = true
                    improveToSnsInfoMethod = m
                    return try { m.invoke(obj) } catch (_: Throwable) { null }
                }
            }
            cur = cur.superclass
        }
        return null
    }

    private fun readStringMethodOrField(obj: Any?, methodName: String, fieldName: String): String {
        if (obj == null) return ""
        if (methodName.isNotEmpty()) {
            try {
                val m = findNoArgMethod(obj.javaClass, methodName)
                val v = m?.invoke(obj) as? String
                if (!v.isNullOrEmpty()) return v
            } catch (_: Throwable) {
            }
        }
        if (fieldName.isNotEmpty()) {
            var cur: Class<*>? = obj.javaClass
            while (cur != null && cur != Object::class.java) {
                try {
                    val f = cur.getDeclaredField(fieldName).apply { isAccessible = true }
                    val v = f.get(obj) as? String
                    if (!v.isNullOrEmpty()) return v
                } catch (_: Throwable) {
                }
                cur = cur.superclass
            }
        }
        return ""
    }

    private fun readIntFieldAny(obj: Any?, name: String): Int {
        if (obj == null) return 0
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Object::class.java) {
            try {
                val f = cur.getDeclaredField(name).apply { isAccessible = true }
                return f.getInt(obj)
            } catch (_: Throwable) {
            }
            cur = cur.superclass
        }
        return 0
    }

    private fun readLongFieldAny(obj: Any?, name: String): Long {
        if (obj == null) return 0L
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Object::class.java) {
            try {
                val f = cur.getDeclaredField(name).apply { isAccessible = true }
                return f.getLong(obj)
            } catch (_: Throwable) {
            }
            cur = cur.superclass
        }
        return 0L
    }

    private fun readIntField(obj: Any, name: String): Int =
        try { obj.javaClass.getField(name).getInt(obj) } catch (_: Throwable) { 0 }

    private fun readLongField(obj: Any, name: String): Long =
        try { obj.javaClass.getField(name).getLong(obj) } catch (_: Throwable) { 0L }

    private fun readObjField(obj: Any, name: String): Any? =
        try { obj.javaClass.getField(name).get(obj) } catch (_: Throwable) { null }

    private fun invokeSafe(m: Method?, target: Any): Any? {
        if (m == null) return null
        return try { m.invoke(target) } catch (_: Throwable) { null }
    }
}
