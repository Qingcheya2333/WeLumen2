package com.example.dx.feature.sns

import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.dx.feature.globalBg.WeChatRealDataProvider
import com.example.dx.feature.sns.MomentsCardEngine.CardHolderState
import com.example.dx.feature.sns.MomentsCardEngine.SBS_GAP_RATIO
import com.example.dx.feature.sns.MomentsCardEngine.SBS_LEFT_TEXT_RATIO
import com.example.dx.feature.sns.MomentsCardEngine.SideBySideColumns
import com.example.dx.feature.sns.MomentsCardEngine.SideBySideGridSpec
import com.example.dx.feature.sns.MomentsCardEngine.SideBySideRestoreRecord
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

internal object MomentsMediaLayoutEngine {
    private const val TAG = MomentsCardEngine.TAG

    internal const val TAG_KEY_MULTI_HOOKED = 0x5A584D02
    internal const val TAG_KEY_PHOTO_CFG_SIG = 0x5A584D07
    internal const val TAG_KEY_SIDE_BY_SIDE_WIDTH = 0x5A584D08
    internal const val TAG_KEY_SBS_ROW = 0x5A584D0B
    internal const val TAG_KEY_SBS_CL_SPEC = 0x5A584D0C
    internal const val TAG_SBS_ROW_MARKER = "dx_moments_sbs_row"

    internal const val SBS_MODE_LINEAR_ROW = 1
    internal const val SBS_MODE_CONSTRAINT = 2
    internal const val SBS_MODE_RELATIVE = 3
    internal const val SBS_MODE_WRAPPER_FALLBACK = 4
    internal const val SBS_MAX_RIGHT_PHOTOS = 4

    internal data class SideBySideClSpec(
        val textSlotRef: WeakReference<View>,
        val mediaSlotRef: WeakReference<View>,
        var leftW: Int,
        var rightW: Int,
        var gapPx: Int,
        var lastShiftY: Int = 0
    ) {
        @Transient var inMeasure: Boolean = false
        @Transient var inLayout: Boolean = false
        @Transient var lastRelayoutWindowMs: Long = 0L
        @Transient var relayoutBurstCount: Int = 0
    }

    private val loggedSbsParentClasses = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    internal val loggedSbsFallbackReasons = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val hookedMultiPhotoClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val hookedSingleMediaClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val hookedSbsMeasureClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val hookedSbsLayoutClasses = Collections.newSetFromMap(ConcurrentHashMap<Class<*>, Boolean>())
    private val sbsClLoggedCount = AtomicInteger(0)
    private val emptyMediaDiagCount = AtomicInteger(0)
    private val blankCardDiagCount = AtomicInteger(0)

    internal fun resetHookState() {
        hookedMultiPhotoClasses.clear()
        hookedSingleMediaClasses.clear()
        hookedSbsMeasureClasses.clear()
        hookedSbsLayoutClasses.clear()
        sbsClLoggedCount.set(0)
        emptyMediaDiagCount.set(0)
        blankCardDiagCount.set(0)
    }

    internal fun computeSideBySideShiftY(
        tTop: Int,
        tH: Int,
        mH: Int,
        origStackBottom: Int
    ): Int {
        val newRowBottom = tTop + maxOf(tH, mH)
        return origStackBottom - newRowBottom
    }

    internal fun computeSideBySideColumns(innerWidthPx: Int, dp: Float): SideBySideColumns {
        val safeInner = innerWidthPx.coerceAtLeast((220f * dp).toInt())
        val gapPx = (safeInner * SBS_GAP_RATIO).toInt().coerceAtLeast((8f * dp).toInt())
        val leftW = (safeInner * SBS_LEFT_TEXT_RATIO).toInt().coerceAtLeast((110f * dp).toInt())
        val rightW = (safeInner - leftW - gapPx).coerceAtLeast((92f * dp).toInt())
        return SideBySideColumns(leftW = leftW, rightW = rightW, gapPx = gapPx)
    }

    internal fun computeSideBySideSingleMediaSize(rightW: Int, isVideo: Boolean, dp: Float): Pair<Int, Int> {
        val w = rightW.coerceAtLeast((88f * dp).toInt())
        val ratio = if (isVideo) 0.72f else 1.0f
        val h = (w * ratio).toInt().coerceIn((82f * dp).toInt(), (148f * dp).toInt())
        return w to h
    }

    internal fun computeSideBySideGridSpec(
        availW: Int,
        visCount: Int,
        isRightColumn: Boolean,
        dp: Float
    ): SideBySideGridSpec {
        val gapPx = (4f * dp).toInt().coerceAtLeast(2)
        val cols = if (isRightColumn) {
            if (visCount <= 1) 1 else 2
        } else {
            when {
                visCount <= 1 -> 1
                visCount == 2 || visCount == 4 -> 2
                else -> 3
            }
        }
        return if (visCount <= 1) {
            if (isRightColumn) {
                val (tw, th) = computeSideBySideSingleMediaSize(availW, isVideo = false, dp = dp)
                SideBySideGridSpec(1, tw, th, gapPx)
            } else {
                val tw = minOf(availW, (168f * dp).toInt()).coerceAtLeast((80f * dp).toInt())
                val th = (tw * 0.78f).toInt().coerceIn((82f * dp).toInt(), (138f * dp).toInt())
                SideBySideGridSpec(1, tw, th, gapPx)
            }
        } else {
            val gridW = if (isRightColumn) availW else minOf(availW, (256f * dp).toInt())
            val tile = ((gridW - gapPx * (cols - 1)) / cols).coerceAtLeast((36f * dp).toInt())
            SideBySideGridSpec(cols, tile, tile, gapPx)
        }
    }

    internal fun installProactiveMediaHooks(hooker: DxHooker, classLoader: ClassLoader) {
        try {

            val directLayouts = (
                WeChatRealDataProvider.resolveTagCandidates("MicroMsg.ImproveMultiPhotoLayout") +
                    listOf("ul4.b", "bq4.b", "vl4.b")
                ).distinct()
            for (clsName in directLayouts) {
                if (clsName.contains("FinderMultiPhotoLayout")) continue
                val ft = try {
                    Class.forName(clsName, false, classLoader)
                } catch (_: Throwable) {
                    continue
                }
                if (ViewGroup::class.java.isAssignableFrom(ft) &&
                    !ft.name.startsWith("android.") &&
                    !ft.name.startsWith("androidx.")
                ) {
                    val hasChildList = try {
                        ft.getMethod("getChildList") != null
                    } catch (_: Throwable) {
                        false
                    }
                    if (hasChildList) {
                        ensureMultiPhotoGridHooked(ft)
                    }
                }
            }

            val candidates = (
                WeChatRealDataProvider.resolveTagCandidates("MicroMsg.Improve.MultiPhotoTimelineItem") +
                    WeChatRealDataProvider.resolveTagCandidates("Improve.MultiPhotoTimelineItem") +
                    listOf("yk4.x2", "fp4.x2", "zk4.y2")
                ).distinct()
            for (clsName in candidates) {
                val itemCls = try {
                    Class.forName(clsName, false, classLoader)
                } catch (_: Throwable) {
                    continue
                }
                for (f in itemCls.declaredFields) {
                    val ft = f.type
                    if (ViewGroup::class.java.isAssignableFrom(ft) &&
                        !ft.name.startsWith("android.") &&
                        !ft.name.startsWith("androidx.")
                    ) {
                        val hasChildList = try {
                            ft.getMethod("getChildList") != null
                        } catch (_: Throwable) {
                            false
                        }
                        if (hasChildList) {
                            ensureMultiPhotoGridHooked(ft)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Proactive multi-photo discovery fallback: ${t.message}")
        }
    }

    internal fun stylePostMediaContainer(container: ViewGroup, dp: Float, sideBySideRightW: Int = 0) {
        val clp = container.layoutParams
        var lpChanged = false
        val hasContent = hasVisibleNonEmptyContent(container) || hasAnyVisibleChild(container)
        if (sideBySideRightW <= 0 && clp is ViewGroup.MarginLayoutParams) {
            val wantTop = if (hasContent) (6f * dp).toInt() else 0
            if (clp.topMargin != wantTop || clp.marginStart != 0 || clp.leftMargin != 0) {
                clp.topMargin = wantTop
                clp.marginStart = 0
                clp.leftMargin = 0
                lpChanged = true
            }
        }

        if (container.minimumHeight > 0) {
            container.minimumHeight = 0
        }
        val compactSingle = MomentsCardEngine.activeConfig?.isMomentsCompactSingleMediaEnabled() != false
        if (clp != null && clp.height > 0 && (sideBySideRightW > 0 || compactSingle || !hasContent)) {
            val maxAllowed = ((if (sideBySideRightW > 0) 240f else 118f) * dp).toInt()
            if (!hasContent || sideBySideRightW > 0 || clp.height > maxAllowed) {
                clp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                lpChanged = true
            }
        }
        if (lpChanged && clp != null) {
            container.layoutParams = clp
        }
        scanAndHookMultiPhotoRecursive(container, container, dp, depth = 0, sideBySideRightW = sideBySideRightW)
    }

    internal fun hasAnyVisibleChild(vg: ViewGroup): Boolean {
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c.visibility == View.VISIBLE) return true
        }
        return false
    }

    internal fun hasVisibleNonEmptyContent(node: View, depth: Int = 0): Boolean {
        if (node.visibility != View.VISIBLE || depth > 6) return false
        if (node is TextView) {
            return !node.text.isNullOrBlank()
        }
        if (node is ImageView) {
            return node.drawable != null
        }
        if (node is android.view.TextureView || node is android.view.SurfaceView) {
            return true
        }
        val cn = node.javaClass.name
        if (cn.contains("Neat7extView") || cn.endsWith("NeatTextView") || cn.endsWith("NoMeasuredTextView")) {
            val txt = try {
                node.javaClass.getMethod("getText").invoke(node)?.toString()
            } catch (_: Throwable) {
                null
            }
            return !txt.isNullOrBlank()
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                val c = node.getChildAt(i) ?: continue
                if (hasVisibleNonEmptyContent(c, depth + 1)) return true
            }
            return false
        }
        return node.javaClass != View::class.java && node.width > 0 && node.height > 0
    }

    internal fun collapseEmptyMediaContainerIfNeeded(contentContainer: ViewGroup, dp: Float) {
        val hasRealContent = hasVisibleNonEmptyContent(contentContainer)
        val diagThreshPx = (80f * dp).toInt()
        if (contentContainer.height > diagThreshPx &&
            emptyMediaDiagCount.get() < 3 &&
            emptyMediaDiagCount.incrementAndGet() <= 3
        ) {
            val childSummary = buildString {
                for (i in 0 until contentContainer.childCount) {
                    if (i > 0) append(", ")
                    val c = contentContainer.getChildAt(i) ?: continue
                    val vis = when (c.visibility) {
                        View.VISIBLE -> "V"
                        View.INVISIBLE -> "I"
                        else -> "G"
                    }
                    val extra = when (c) {
                        is ImageView -> ":dr=${c.drawable != null}"
                        is TextView -> ":txt=${c.text?.length ?: 0}"
                        is ViewGroup -> ":ch=${c.childCount}"
                        else -> ""
                    }
                    append("${c.javaClass.simpleName}($vis:${c.width}x${c.height}:lpH=${c.layoutParams?.height}$extra)")
                }
            }
            DxLog.i(
                TAG,
                "EmptyMediaDiag cc=${contentContainer.javaClass.simpleName} h=${contentContainer.height} " +
                    "lpH=${contentContainer.layoutParams?.height} minH=${contentContainer.minimumHeight} " +
                    "real=$hasRealContent children=[$childSummary]"
            )
        }

        var changed = false
        if (contentContainer.minimumHeight != 0) {
            contentContainer.minimumHeight = 0
            changed = true
        }
        val clp = contentContainer.layoutParams
        if (clp != null && clp.height > 0) {
            clp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            changed = true
        }

        if (!hasRealContent) {
            if (contentContainer.paddingTop != 0 || contentContainer.paddingBottom != 0) {
                contentContainer.setPadding(contentContainer.paddingLeft, 0, contentContainer.paddingRight, 0)
                changed = true
            }
            if (clp is ViewGroup.MarginLayoutParams && (clp.topMargin != 0 || clp.bottomMargin != 0)) {
                clp.topMargin = 0
                clp.bottomMargin = 0
                changed = true
            }
            fun collapseEmptyChildren(vg: ViewGroup, depth: Int) {
                if (depth > 4) return
                for (i in 0 until vg.childCount) {
                    val c = vg.getChildAt(i) ?: continue
                    if (c.visibility == View.INVISIBLE) {
                        c.visibility = View.GONE
                        changed = true
                    }
                    if (c.minimumHeight != 0) {
                        c.minimumHeight = 0
                        changed = true
                    }
                    val childLp = c.layoutParams
                    if (childLp != null && childLp.height > 0) {
                        childLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        c.layoutParams = childLp
                        changed = true
                    }
                    if (childLp is ViewGroup.MarginLayoutParams && (childLp.topMargin != 0 || childLp.bottomMargin != 0)) {
                        childLp.topMargin = 0
                        childLp.bottomMargin = 0
                        c.layoutParams = childLp
                        changed = true
                    }
                    if (c is ViewGroup) {
                        collapseEmptyChildren(c, depth + 1)
                    }
                }
            }
            collapseEmptyChildren(contentContainer, 0)
        }

        if (changed) {
            if (clp != null) contentContainer.layoutParams = clp
            contentContainer.requestLayout()
        }
    }

    internal fun logUnexpectedTallTextOnlyCardIfNeeded(
        itemView: ViewGroup,
        rightPanel: ViewGroup?,
        contentContainer: ViewGroup?,
        dp: Float
    ) {
        if (itemView.height <= (220f * dp).toInt()) return
        if ((contentContainer?.height ?: 0) > (80f * dp).toInt()) return
        if (blankCardDiagCount.get() >= 3 || blankCardDiagCount.incrementAndGet() > 3) return
        val host = rightPanel ?: itemView
        val summary = buildString {
            for (i in 0 until host.childCount) {
                if (i > 0) append(", ")
                val c = host.getChildAt(i) ?: continue
                val vis = when (c.visibility) {
                    View.VISIBLE -> "V"
                    View.INVISIBLE -> "I"
                    else -> "G"
                }
                append("${c.javaClass.simpleName}($vis:y=${c.top}..${c.bottom},h=${c.height},lpH=${c.layoutParams?.height})")
            }
        }
        DxLog.i(
            TAG,
            "TallTextOnlyCardDiag itemH=${itemView.height} host=${host.javaClass.simpleName}(h=${host.height}) children=[$summary]"
        )
    }

    private fun isAncestorOrSame(ancestor: View, node: View?): Boolean {
        var cur: View? = node
        var hops = 0
        while (cur != null && hops++ < 12) {
            if (cur === ancestor) return true
            cur = cur.parent as? View
        }
        return false
    }

    private fun isWeChatPhotoView(v: View): Boolean {
        val cn = v.javaClass.name
        if (cn.contains("Avatar") || cn.endsWith("WeImageView")) return false
        return cn.contains("MaskImage") ||
            cn.contains("TagImage") ||
            cn.contains("QFadeImage") ||
            cn.contains("QDisFadeImage") ||
            cn.contains("QImageView") ||
            cn.contains("ImprovePhoto") ||
            cn.contains("SnsPhoto") ||
            cn.contains("LivePhoto")
    }

    private fun isDirectMediaContainerClass(cn: String): Boolean {
        return cn.contains("MaskImageWithLivePhotoTagView") ||
            cn.contains("ImproveVideoFrameLayout") ||
            cn.contains("FlexibleVideoView") ||
            cn.contains("SnsVideoView") ||
            cn.contains("SightPlay")
    }

    internal fun isRecognizedSinglePhotoClassName(className: String): Boolean {
        if (className.contains("Avatar") || className.endsWith("WeImageView")) return false
        return isDirectMediaContainerClass(className) ||
            className.contains("MaskImage") ||
            className.contains("TagImage") ||
            className.contains("QFadeImage") ||
            className.contains("QDisFadeImage") ||
            className.contains("QImageView") ||
            className.contains("ImprovePhoto") ||
            className.contains("SnsPhoto") ||
            className.contains("LivePhoto")
    }

    private fun applyQImageCenterCropIfSupported(v: View) {
        if (v is ImageView) {
            if (v.scaleType != ImageView.ScaleType.CENTER_CROP) {
                v.scaleType = ImageView.ScaleType.CENTER_CROP
            }
            return
        }
        try {
            var cur: Class<*>? = v.javaClass
            while (cur != null && cur != View::class.java && cur != Any::class.java) {
                for (m in cur.declaredMethods) {
                    if (m.name == "setScaleType" && m.parameterTypes.size == 1) {
                        val pt = m.parameterTypes[0]
                        if (pt.isEnum) {
                            val cropVal = pt.enumConstants?.firstOrNull {
                                (it as? Enum<*>)?.name == "CENTER_CROP"
                            }
                            if (cropVal != null) {
                                m.isAccessible = true
                                m.invoke(v, cropVal)
                                return
                            }
                        }
                    }
                }
                cur = cur.superclass
            }
        } catch (_: Throwable) {
        }
    }

    internal fun resolveMediaRootForSideBySide(
        contentContainer: ViewGroup?,
        rightPanel: ViewGroup?,
        contentView: ViewGroup?,
        commentContainer: ViewGroup?,
        state: CardHolderState
    ): View? {
        if (contentContainer != null &&
            !isAncestorOrSame(contentContainer, contentView) &&
            hasVisiblePhotoOrVideoMedia(contentContainer)
        ) {
            return contentContainer
        }
        val existingMedia = state.sideBySideRestore?.mediaSlot
        if (existingMedia != null &&
            existingMedia !== contentContainer &&
            existingMedia.visibility == View.VISIBLE &&
            !isAncestorOrSame(existingMedia, contentView) &&
            (contentView == null || !isAncestorOrSame(contentView, existingMedia))
        ) {
            if ((existingMedia is ViewGroup && hasVisiblePhotoOrVideoMedia(existingMedia)) ||
                isWeChatPhotoView(existingMedia) ||
                (existingMedia is ImageView && !existingMedia.javaClass.name.contains("Avatar"))
            ) {
                return existingMedia
            }
        }
        val actionRow = state.nativeCommentImageRef?.get()?.parent as? View
        val subLayout = state.nativeSubLayoutRef?.get()
        fun scanContainer(container: ViewGroup?, depth: Int = 0): View? {
            if (container == null || depth > 6) return null
            for (i in 0 until container.childCount) {
                val c = container.getChildAt(i) ?: continue
                if (c.visibility != View.VISIBLE) continue
                if (c === contentView || c === commentContainer || c === state.headerRow ||
                    c === state.footerBar || c === actionRow || c === subLayout
                ) {
                    continue
                }
                if (c.tag == TAG_SBS_ROW_MARKER) continue
                val cn = c.javaClass.name
                if (cn.contains("Avatar") || cn.contains("NickName") || cn.contains("Interaction") || cn.contains("Footer") || cn.contains("Header")) continue
                if (c is ViewGroup) {
                    if (contentView != null && isAncestorOrSame(c, contentView)) {
                        scanContainer(c, depth + 1)?.let { return it }
                        continue
                    }
                    if (isDirectMediaContainerClass(cn) && (c.childCount == 0 || hasAnyVisibleChild(c))) {
                        return c
                    }
                    if (hasVisiblePhotoOrVideoMedia(c)) {
                        return c
                    }
                } else if (isWeChatPhotoView(c)) {
                    return c
                } else if (c is ImageView && !cn.endsWith("WeImageView") &&
                    (cn.contains("MaskImage") || cn.contains("TagImage") || cn.contains("Photo") || cn.contains("QFadeImage"))
                ) {
                    return c
                }
            }
            return null
        }
        if (contentContainer != null && contentView != null && isAncestorOrSame(contentContainer, contentView)) {
            scanContainer(contentContainer)?.let { return it }
        }
        if (rightPanel != null && rightPanel !== contentContainer) {
            scanContainer(rightPanel)?.let { return it }
        }
        val itemRoot = state.itemViewRef?.get()
        if (itemRoot != null && itemRoot !== rightPanel && itemRoot !== contentContainer) {
            scanContainer(itemRoot)?.let { return it }
        }
        return null
    }

    private fun hasVisiblePhotoOrVideoMedia(container: ViewGroup?, depth: Int = 0): Boolean {
        if (container == null || container.visibility != View.VISIBLE || depth > 5) return false
        if (isMultiPhotoGrid(container)) {
            return container.childCount > 0 && hasAnyVisibleChild(container)
        }
        val containerCls = container.javaClass.name
        if (isDirectMediaContainerClass(containerCls)) {
            return container.childCount == 0 || hasAnyVisibleChild(container)
        }

        if (depth == 0 && !containsMultiPhotoOrVideo(container, 0) && containsLinkCardTitleText(container, 0)) {
            return false
        }
        val dp = container.resources.displayMetrics.density
        val minPhotoPx = (28f * dp).toInt()
        for (i in 0 until container.childCount) {
            val c = container.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE) continue
            val cn = c.javaClass.name
            if (c is ViewGroup && isMultiPhotoGrid(c)) {
                if (c.childCount > 0 && hasAnyVisibleChild(c)) return true
            } else if (isDirectMediaContainerClass(cn) ||
                isWeChatPhotoView(c) ||
                c is android.view.TextureView ||
                c is android.view.SurfaceView
            ) {
                return true
            } else if (c is ImageView && !cn.contains("Avatar") && !cn.endsWith("WeImageView")) {
                val hasContent = c.drawable != null
                val w = maxOf(c.width, c.measuredWidth, c.layoutParams?.width ?: 0)
                val h = maxOf(c.height, c.measuredHeight, c.layoutParams?.height ?: 0)
                val looksLikePhotoSize = w == ViewGroup.LayoutParams.MATCH_PARENT || w >= minPhotoPx || h >= minPhotoPx
                if (hasContent && looksLikePhotoSize) {
                    return true
                }
            } else if (c is ViewGroup) {
                if (cn.contains("RoundedCorner") && containsLinkCardTitleText(c, 0) && !containsMultiPhotoOrVideo(c, 0)) {
                    continue
                }
                if (hasVisiblePhotoOrVideoMedia(c, depth + 1)) return true
            }
        }
        return false
    }

    private fun containsMultiPhotoOrVideo(vg: ViewGroup, depth: Int): Boolean {
        if (depth > 5) return false
        if (isMultiPhotoGrid(vg)) return vg.childCount > 0 && hasAnyVisibleChild(vg)
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE) continue
            val cn = c.javaClass.name
            if (cn.contains("Video", ignoreCase = true) || cn.contains("SightPlay") ||
                c is android.view.TextureView || c is android.view.SurfaceView
            ) {
                return true
            }
            if (c is ViewGroup && containsMultiPhotoOrVideo(c, depth + 1)) return true
        }
        return false
    }

    private fun containsLinkCardTitleText(vg: ViewGroup, depth: Int): Boolean {
        if (depth > 5) return false
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE) continue
            if (c is TextView) {
                val t = c.text?.toString()?.trim().orEmpty()
                if (t.length >= 4 &&
                    !t.matches(Regex("^\\d{1,2}:\\d{2}$")) &&
                    !t.matches(Regex("^\\+\\d+$")) &&
                    !t.equals("LIVE", ignoreCase = true) &&
                    t != "实况"
                ) {
                    return true
                }
            } else if (c is ViewGroup && containsLinkCardTitleText(c, depth + 1)) {
                return true
            }
        }
        return false
    }

    internal fun findLowestCommonAncestor(a: View, b: View, stopAt: ViewGroup): ViewGroup? {
        val ancestors = LinkedHashSet<ViewGroup>()
        var cur: ViewGroup? = a.parent as? ViewGroup
        var hops = 0
        while (cur != null && hops++ < 12) {
            ancestors.add(cur)
            if (cur === stopAt) break
            cur = cur.parent as? ViewGroup
        }
        var curB: ViewGroup? = b.parent as? ViewGroup
        hops = 0
        while (curB != null && hops++ < 12) {
            if (curB in ancestors) return curB
            if (curB === stopAt) break
            curB = curB.parent as? ViewGroup
        }
        return null
    }

    internal fun findDirectChildOf(parent: ViewGroup, descendant: View): View? {
        var cur: View? = descendant
        var hops = 0
        while (cur != null && hops++ < 12) {
            val p = cur.parent
            if (p === parent) return cur
            cur = p as? View
        }
        return null
    }

    private fun findMethodInHierarchy(cls: Class<*>, name: String, vararg paramTypes: Class<*>): Method? {
        var cur: Class<*>? = cls
        while (cur != null && cur != ViewGroup::class.java && cur != View::class.java && cur != Any::class.java) {
            try {
                val m = cur.getDeclaredMethod(name, *paramTypes)
                m.isAccessible = true
                return m
            } catch (_: Throwable) {
            }
            cur = cur.superclass
        }
        return null
    }

    private fun ensureConstraintLayoutSbsHooked(clCls: Class<*>) {
        val hooker = MomentsCardEngine.activeHooker ?: return
        val setMeasured = MomentsCardEngine.getSetMeasuredMethod() ?: return

        val onMeasure = findMethodInHierarchy(
            clCls,
            "onMeasure",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!
        )
        if (onMeasure != null) {
            val measureDecl = onMeasure.declaringClass
            if (hookedSbsMeasureClasses.add(measureDecl)) {
                try {
                    hooker.hook("global_bg", "dx.moments-card.sbs-cl-measure.${measureDecl.simpleName}", onMeasure) { chain ->
                        val cl = chain.thisObject as? ViewGroup ?: return@hook chain.proceed()
                        val spec = cl.getTag(TAG_KEY_SBS_CL_SPEC) as? SideBySideClSpec ?: return@hook chain.proceed()
                        if (spec.inMeasure || !MomentsCardEngine.isEnabled() ||
                            MomentsCardEngine.activeConfig?.getMomentsPhotoLayout() != DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE
                        ) {
                            return@hook chain.proceed()
                        }
                        spec.inMeasure = true
                        try {
                            val res = chain.proceed()
                            val tSlot = spec.textSlotRef.get()
                            val mSlot = spec.mediaSlotRef.get()
                            if (tSlot == null || mSlot == null ||
                                tSlot.parent !== cl || mSlot.parent !== cl ||
                                tSlot.visibility != View.VISIBLE || mSlot.visibility != View.VISIBLE
                            ) {
                                return@hook res
                            }
                            val dp = cl.resources.displayMetrics.density
                            val availW = cl.measuredWidth - cl.paddingLeft - cl.paddingRight
                            val fitCols = if (availW > (180f * dp).toInt() && spec.leftW + spec.gapPx + spec.rightW > availW + 4) {
                                computeSideBySideColumns(availW, dp)
                            } else null
                            val effLeftW = fitCols?.leftW ?: spec.leftW
                            val effRightW = fitCols?.rightW ?: spec.rightW

                            tSlot.measure(
                                View.MeasureSpec.makeMeasureSpec(effLeftW, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                            )
                            val mHSpec = mSlot.layoutParams?.height?.takeIf { it > 0 }?.let {
                                View.MeasureSpec.makeMeasureSpec(it, View.MeasureSpec.EXACTLY)
                            } ?: View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                            mSlot.measure(
                                View.MeasureSpec.makeMeasureSpec(effRightW, View.MeasureSpec.AT_MOST),
                                mHSpec
                            )
                            val shiftY = spec.lastShiftY
                            if (shiftY != 0) {
                                val minH = maxOf(tSlot.measuredHeight, mSlot.measuredHeight) + cl.paddingTop + cl.paddingBottom
                                val newH = (cl.measuredHeight - shiftY).coerceAtLeast(minH)
                                if (newH != cl.measuredHeight) {
                                    setMeasured.invoke(cl, cl.measuredWidth, newH)
                                }
                            }
                            res
                        } finally {
                            spec.inMeasure = false
                        }
                    }
                    DxLog.i(TAG, "Hooked SBS ConstraintLayout.onMeasure on ${measureDecl.name}")
                } catch (t: Throwable) {
                    hookedSbsMeasureClasses.remove(measureDecl)
                    DxLog.w(TAG, "Failed hooking SBS ConstraintLayout.onMeasure on ${measureDecl.name}: ${t.message}")
                }
            }
        }

        val onLayout = findMethodInHierarchy(
            clCls,
            "onLayout",
            Boolean::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!
        )
        if (onLayout != null) {
            val layoutDecl = onLayout.declaringClass
            if (hookedSbsLayoutClasses.add(layoutDecl)) {
                try {
                    hooker.hook("global_bg", "dx.moments-card.sbs-cl-layout.${layoutDecl.simpleName}", onLayout) { chain ->
                        val cl = chain.thisObject as? ViewGroup ?: return@hook chain.proceed()
                        val spec = cl.getTag(TAG_KEY_SBS_CL_SPEC) as? SideBySideClSpec ?: return@hook chain.proceed()
                        if (spec.inLayout || !MomentsCardEngine.isEnabled() ||
                            MomentsCardEngine.activeConfig?.getMomentsPhotoLayout() != DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE
                        ) {
                            return@hook chain.proceed()
                        }
                        spec.inLayout = true
                        try {
                            val res = chain.proceed()
                            val tSlot = spec.textSlotRef.get()
                            val mSlot = spec.mediaSlotRef.get()
                            if (tSlot == null || mSlot == null ||
                                tSlot.parent !== cl || mSlot.parent !== cl ||
                                tSlot.visibility != View.VISIBLE || mSlot.visibility != View.VISIBLE
                            ) {
                                return@hook res
                            }

                            val tTop = tSlot.top
                            val origMediaTop = mSlot.top
                            val origMediaBottom = mSlot.bottom
                            val origTextBottom = tSlot.bottom
                            val origStackBottom = maxOf(origTextBottom, origMediaBottom)

                            val dp = cl.resources.displayMetrics.density
                            val availW = cl.width - cl.paddingLeft - cl.paddingRight
                            val fitCols = if (availW > (180f * dp).toInt() && spec.leftW + spec.gapPx + spec.rightW > availW + 4) {
                                computeSideBySideColumns(availW, dp)
                            } else null
                            val effLeftW = fitCols?.leftW ?: spec.leftW
                            val effRightW = fitCols?.rightW ?: spec.rightW
                            val effGapPx = fitCols?.gapPx ?: spec.gapPx

                            if (tSlot.measuredWidth != effLeftW) {
                                tSlot.measure(
                                    View.MeasureSpec.makeMeasureSpec(effLeftW, View.MeasureSpec.EXACTLY),
                                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                                )
                            }
                            if (mSlot.measuredWidth == 0 || mSlot.measuredWidth > effRightW + 4) {
                                val mHSpec = mSlot.layoutParams?.height?.takeIf { it > 0 }?.let {
                                    View.MeasureSpec.makeMeasureSpec(it, View.MeasureSpec.EXACTLY)
                                } ?: View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                                mSlot.measure(
                                    View.MeasureSpec.makeMeasureSpec(effRightW, View.MeasureSpec.AT_MOST),
                                    mHSpec
                                )
                            }

                            val tW = effLeftW
                            val tH = tSlot.measuredHeight
                            val mW = mSlot.measuredWidth.coerceIn(1, effRightW)
                            val mH = mSlot.measuredHeight

                            val baseLeft = cl.paddingLeft
                            tSlot.layout(baseLeft, tTop, baseLeft + tW, tTop + tH)
                            val mediaLeft = baseLeft + tW + effGapPx
                            mSlot.layout(mediaLeft, tTop, mediaLeft + mW, tTop + mH)

                            val shiftY = computeSideBySideShiftY(tTop, tH, mH, origStackBottom)
                            if (shiftY != 0) {
                                for (i in 0 until cl.childCount) {
                                    val sib = cl.getChildAt(i) ?: continue
                                    if (sib === tSlot || sib === mSlot || sib.visibility == View.GONE) continue
                                    if (sib.top >= origMediaTop - 4) {
                                        sib.layout(sib.left, sib.top - shiftY, sib.right, sib.bottom - shiftY)
                                    }
                                }
                            }

                            if (kotlin.math.abs(shiftY - spec.lastShiftY) > 4) {
                                val now = SystemClock.uptimeMillis()
                                if (now - spec.lastRelayoutWindowMs > 300L) {
                                    spec.lastRelayoutWindowMs = now
                                    spec.relayoutBurstCount = 0
                                }
                                if (spec.relayoutBurstCount < 3) {
                                    spec.relayoutBurstCount++
                                    spec.lastShiftY = shiftY
                                    cl.post {
                                        if (cl.isAttachedToWindow) {
                                            cl.requestLayout()
                                        }
                                    }
                                }
                            }

                            if (sbsClLoggedCount.get() < 5 && sbsClLoggedCount.incrementAndGet() <= 5) {
                                DxLog.i(
                                    TAG,
                                    "SBS-CL laid out: text=[$baseLeft..${baseLeft + tW}, $tTop..${tTop + tH}] " +
                                        "media=[$mediaLeft..${mediaLeft + mW}, $tTop..${tTop + mH}] shiftY=$shiftY clH=${cl.height}"
                                )
                            }
                            res
                        } finally {
                            spec.inLayout = false
                        }
                    }
                    DxLog.i(TAG, "Hooked SBS ConstraintLayout.onLayout on ${layoutDecl.name}")
                } catch (t: Throwable) {
                    hookedSbsLayoutClasses.remove(layoutDecl)
                    DxLog.w(TAG, "Failed hooking SBS ConstraintLayout.onLayout on ${layoutDecl.name}: ${t.message}")
                }
            }
        }
    }

    private fun isConstraintLayoutParams(lp: ViewGroup.LayoutParams?): Boolean {
        if (lp == null) return false
        var cur: Class<*>? = lp.javaClass
        while (cur != null && cur != ViewGroup.LayoutParams::class.java && cur != Any::class.java) {
            if (cur.name.contains("ConstraintLayout")) return true
            cur = cur.superclass
        }
        return false
    }

    private fun isConstraintLayoutContainer(vg: ViewGroup): Boolean {
        var cur: Class<*>? = vg.javaClass
        while (cur != null && cur != ViewGroup::class.java && cur != Any::class.java) {
            if (cur.name.contains("ConstraintLayout")) return true
            cur = cur.superclass
        }
        return false
    }

    private fun canWrapSlotsInHorizontalRow(lcaParent: ViewGroup): Boolean {
        if (lcaParent is LinearLayout && lcaParent.orientation == LinearLayout.VERTICAL) return true
        if (isConstraintLayoutContainer(lcaParent) || lcaParent is android.widget.RelativeLayout) return false

        for (i in 0 until lcaParent.childCount) {
            val c = lcaParent.getChildAt(i) ?: continue
            if (isConstraintLayoutParams(c.layoutParams)) return false
        }
        return true
    }

    private fun clearSideBySideTagsRecursive(v: View?, depth: Int = 0) {
        if (v == null || depth > 5) return
        if (v.getTag(TAG_KEY_SIDE_BY_SIDE_WIDTH) != null) {
            v.setTag(TAG_KEY_SIDE_BY_SIDE_WIDTH, null)
            v.requestLayout()
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                clearSideBySideTagsRecursive(v.getChildAt(i), depth + 1)
            }
        }
    }

    internal fun restoreSideBySideIfNeeded(
        state: CardHolderState,
        contentView: ViewGroup?,
        dp: Float
    ) {
        val rec = state.sideBySideRestore
        val prevSlot = state.sideBySideMediaSlotRef?.get()
        state.sideBySideLayoutListener?.let { l ->
            contentView?.removeOnLayoutChangeListener(l)
            rec?.textSlot?.removeOnLayoutChangeListener(l)
            rec?.mediaSlot?.removeOnLayoutChangeListener(l)
            prevSlot?.removeOnLayoutChangeListener(l)
        }

        if (rec != null) {
            when (rec.mode) {
                SBS_MODE_LINEAR_ROW, SBS_MODE_WRAPPER_FALLBACK -> {
                    val sbsRow = rec.sbsRow
                    val origParent = rec.originalParent
                    val tSlot = rec.textSlot
                    val mSlot = rec.mediaSlot
                    val rowIdx = if (sbsRow != null) origParent.indexOfChild(sbsRow) else -1
                    if (sbsRow != null) {
                        if (tSlot.parent === sbsRow) sbsRow.removeView(tSlot)
                        if (mSlot.parent === sbsRow) sbsRow.removeView(mSlot)
                        if (rowIdx >= 0) origParent.removeViewAt(rowIdx)
                    }
                    val tLp = if (origParent is LinearLayout) {
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rec.textOrigHeight).apply {
                            setMargins(rec.textOrigLeftMargin, rec.textOrigTopMargin, rec.textOrigRightMargin, rec.textOrigBottomMargin)
                        }
                    } else {
                        ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rec.textOrigHeight).apply {
                            setMargins(rec.textOrigLeftMargin, rec.textOrigTopMargin, rec.textOrigRightMargin, rec.textOrigBottomMargin)
                        }
                    }
                    val mLp = if (origParent is LinearLayout) {
                        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            setMargins(rec.mediaOrigLeftMargin, (6f * dp).toInt(), rec.mediaOrigRightMargin, rec.mediaOrigBottomMargin)
                        }
                    } else {
                        ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            setMargins(rec.mediaOrigLeftMargin, (6f * dp).toInt(), rec.mediaOrigRightMargin, rec.mediaOrigBottomMargin)
                        }
                    }
                    tSlot.layoutParams = tLp
                    mSlot.layoutParams = mLp
                    val baseIdx = if (rowIdx >= 0) rowIdx else minOf(rec.textOrigIndex, rec.mediaOrigIndex)
                    if (rec.textOrigIndex <= rec.mediaOrigIndex) {
                        if (tSlot.parent == null) origParent.addView(tSlot, baseIdx.coerceIn(0, origParent.childCount))
                        if (mSlot.parent == null) origParent.addView(mSlot, (baseIdx + 1).coerceIn(0, origParent.childCount))
                    } else {
                        if (mSlot.parent == null) origParent.addView(mSlot, baseIdx.coerceIn(0, origParent.childCount))
                        if (tSlot.parent == null) origParent.addView(tSlot, (baseIdx + 1).coerceIn(0, origParent.childCount))
                    }
                    clearSideBySideTagsRecursive(mSlot)
                }

                SBS_MODE_CONSTRAINT -> {
                    rec.originalParent.setTag(TAG_KEY_SBS_CL_SPEC, null)
                    val tLp = rec.textSlot.layoutParams as? ViewGroup.MarginLayoutParams
                    if (tLp != null) {
                        tLp.width = rec.textOrigWidth
                        tLp.height = rec.textOrigHeight
                        tLp.leftMargin = rec.textOrigLeftMargin
                        tLp.marginStart = rec.textOrigLeftMargin
                        tLp.topMargin = rec.textOrigTopMargin
                        tLp.rightMargin = rec.textOrigRightMargin
                        tLp.marginEnd = rec.textOrigRightMargin
                        tLp.bottomMargin = rec.textOrigBottomMargin
                        rec.textSlot.layoutParams = tLp
                    }
                    val mLp = rec.mediaSlot.layoutParams as? ViewGroup.MarginLayoutParams
                    if (mLp != null) {
                        mLp.width = rec.mediaOrigWidth
                        mLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        mLp.leftMargin = rec.mediaOrigLeftMargin
                        mLp.marginStart = rec.mediaOrigLeftMargin
                        mLp.topMargin = rec.mediaOrigTopMargin
                        mLp.rightMargin = rec.mediaOrigRightMargin
                        mLp.marginEnd = rec.mediaOrigRightMargin
                        mLp.bottomMargin = rec.mediaOrigBottomMargin
                        rec.mediaSlot.layoutParams = mLp
                    }
                    clearSideBySideTagsRecursive(rec.mediaSlot)
                    rec.originalParent.requestLayout()
                }

                SBS_MODE_RELATIVE -> {
                    val tLp = rec.textSlot.layoutParams as? android.widget.RelativeLayout.LayoutParams
                    if (tLp != null) {
                        tLp.width = rec.textOrigWidth
                        tLp.height = rec.textOrigHeight
                        tLp.setMargins(rec.textOrigLeftMargin, rec.textOrigTopMargin, rec.textOrigRightMargin, rec.textOrigBottomMargin)
                        rec.textSlot.layoutParams = tLp
                    }
                    val mLp = rec.mediaSlot.layoutParams as? android.widget.RelativeLayout.LayoutParams
                    if (mLp != null) {
                        mLp.width = rec.mediaOrigWidth
                        mLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        mLp.setMargins(rec.mediaOrigLeftMargin, (6f * dp).toInt(), rec.mediaOrigRightMargin, rec.mediaOrigBottomMargin)
                        rec.savedMediaRelRules?.forEachIndexed { verb, anchor ->
                            mLp.addRule(verb, anchor)
                        }
                        rec.mediaSlot.layoutParams = mLp
                    }
                    clearSideBySideTagsRecursive(rec.mediaSlot)
                }
            }
            state.sideBySideRestore = null
        } else if (contentView != null && state.sideBySideApplied) {
            val clp = contentView.layoutParams as? ViewGroup.MarginLayoutParams
            if (clp != null) {
                clp.width = ViewGroup.LayoutParams.MATCH_PARENT
                clp.setMargins(0, 0, 0, 0)
                clp.marginStart = 0
                clp.marginEnd = 0
                contentView.layoutParams = clp
            }
        }

        state.sideBySideApplied = false
        state.sideBySideLeftW = 0
        state.sideBySideRightW = 0
        state.sideBySideGapPx = 0
        state.sideBySideMediaSlotRef = null
    }

    internal fun applyOrRestoreSideBySideLayout(
        state: CardHolderState,
        itemView: ViewGroup,
        contentView: ViewGroup?,
        lcaParent: ViewGroup?,
        textSlot: View?,
        mediaSlot: View?,
        shouldSideBySide: Boolean,
        leftW: Int,
        rightW: Int,
        gapPx: Int,
        dp: Float
    ) {
        if (!shouldSideBySide || contentView == null || lcaParent == null || textSlot == null || mediaSlot == null) {
            restoreSideBySideIfNeeded(state, contentView, dp)
            return
        }

        val existingRec = state.sideBySideRestore
        if (existingRec != null && (existingRec.textSlot !== textSlot || existingRec.mediaSlot !== mediaSlot)) {
            restoreSideBySideIfNeeded(state, contentView, dp)
        }

        if (lcaParent.clipChildren) lcaParent.clipChildren = false
        if (itemView.clipChildren) itemView.clipChildren = false

        val textTopPad = (2f * dp).toInt()
        val lcaName = lcaParent.javaClass.name
        if (loggedSbsParentClasses.add(lcaName)) {
            DxLog.i(TAG, "Side-by-side active on LCA=$lcaName leftW=$leftW rightW=$rightW gap=$gapPx")
        }

        if (canWrapSlotsInHorizontalRow(lcaParent)) {
            val isLinear = lcaParent is LinearLayout
            val curRec = state.sideBySideRestore
            val sbsRow: LinearLayout
            if (curRec != null &&
                (curRec.mode == SBS_MODE_LINEAR_ROW || curRec.mode == SBS_MODE_WRAPPER_FALLBACK) &&
                curRec.sbsRow != null &&
                curRec.sbsRow.parent === lcaParent &&
                textSlot.parent === curRec.sbsRow &&
                mediaSlot.parent === curRec.sbsRow
            ) {
                sbsRow = curRec.sbsRow
            } else {
                val tIdx = lcaParent.indexOfChild(textSlot)
                val mIdx = lcaParent.indexOfChild(mediaSlot)
                if (tIdx < 0 || mIdx < 0) return
                val tOrig = textSlot.layoutParams as? ViewGroup.MarginLayoutParams
                val mOrig = mediaSlot.layoutParams as? ViewGroup.MarginLayoutParams

                sbsRow = LinearLayout(lcaParent.context).apply {
                    tag = TAG_SBS_ROW_MARKER
                    setTag(TAG_KEY_SBS_ROW, true)
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.TOP
                    clipChildren = false
                    clipToPadding = false
                    layoutParams = if (isLinear) {
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = (4f * dp).toInt()
                            bottomMargin = (2f * dp).toInt()
                        }
                    } else {
                        ViewGroup.MarginLayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = (4f * dp).toInt()
                            bottomMargin = (2f * dp).toInt()
                        }
                    }
                }

                if (mIdx > tIdx) {
                    lcaParent.removeViewAt(mIdx)
                    lcaParent.removeViewAt(tIdx)
                } else {
                    lcaParent.removeViewAt(tIdx)
                    lcaParent.removeViewAt(mIdx)
                }
                val insertAt = minOf(tIdx, mIdx).coerceIn(0, lcaParent.childCount)
                lcaParent.addView(sbsRow, insertAt)
                sbsRow.addView(textSlot)
                sbsRow.addView(mediaSlot)

                state.sideBySideRestore = SideBySideRestoreRecord(
                    mode = if (isLinear) SBS_MODE_LINEAR_ROW else SBS_MODE_WRAPPER_FALLBACK,
                    originalParent = lcaParent,
                    textSlot = textSlot,
                    mediaSlot = mediaSlot,
                    textOrigIndex = tIdx,
                    mediaOrigIndex = mIdx,
                    textOrigWidth = tOrig?.width ?: ViewGroup.LayoutParams.MATCH_PARENT,
                    textOrigHeight = tOrig?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    textOrigLeftMargin = tOrig?.leftMargin ?: 0,
                    textOrigTopMargin = tOrig?.topMargin ?: 0,
                    textOrigRightMargin = tOrig?.rightMargin ?: 0,
                    textOrigBottomMargin = tOrig?.bottomMargin ?: 0,
                    mediaOrigWidth = mOrig?.width ?: ViewGroup.LayoutParams.MATCH_PARENT,
                    mediaOrigHeight = mOrig?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT,
                    mediaOrigLeftMargin = mOrig?.leftMargin ?: 0,
                    mediaOrigTopMargin = mOrig?.topMargin ?: (6f * dp).toInt(),
                    mediaOrigRightMargin = mOrig?.rightMargin ?: 0,
                    mediaOrigBottomMargin = mOrig?.bottomMargin ?: 0,
                    sbsRow = sbsRow
                )
            }

            val leftWeight = 56f
            val rightWeight = 41f
            val tLp = (textSlot.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, leftWeight)
            var tChanged = false
            if (tLp.width != 0 || tLp.height != ViewGroup.LayoutParams.WRAP_CONTENT || tLp.weight != leftWeight) {
                tLp.width = 0
                tLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                tLp.weight = leftWeight
                tChanged = true
            }
            if (tLp.leftMargin != 0 || tLp.marginStart != 0 || tLp.rightMargin != gapPx || tLp.marginEnd != gapPx ||
                tLp.topMargin != textTopPad || tLp.bottomMargin != 0 || tLp.gravity != Gravity.TOP
            ) {
                tLp.leftMargin = 0
                tLp.marginStart = 0
                tLp.rightMargin = gapPx
                tLp.marginEnd = gapPx
                tLp.topMargin = textTopPad
                tLp.bottomMargin = 0
                tLp.gravity = Gravity.TOP
                tChanged = true
            }
            if (tChanged || textSlot.layoutParams !== tLp) textSlot.layoutParams = tLp

            val mLp = (mediaSlot.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, rightWeight)
            var mChanged = false
            if (mLp.width != 0 || mLp.height != ViewGroup.LayoutParams.WRAP_CONTENT || mLp.weight != rightWeight) {
                mLp.width = 0
                mLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                mLp.weight = rightWeight
                mChanged = true
            }
            if (mLp.leftMargin != 0 || mLp.marginStart != 0 || mLp.rightMargin != 0 || mLp.marginEnd != 0 ||
                mLp.topMargin != 0 || mLp.bottomMargin != 0 || mLp.gravity != Gravity.TOP
            ) {
                mLp.leftMargin = 0
                mLp.marginStart = 0
                mLp.rightMargin = 0
                mLp.marginEnd = 0
                mLp.topMargin = 0
                mLp.bottomMargin = 0
                mLp.gravity = Gravity.TOP
                mChanged = true
            }
            if (mChanged || mediaSlot.layoutParams !== mLp) mediaSlot.layoutParams = mLp

            state.sideBySideApplied = true
            state.sideBySideLeftW = leftW
            state.sideBySideRightW = rightW
            state.sideBySideGapPx = gapPx
            state.sideBySideMediaSlotRef = WeakReference(mediaSlot)
            return
        }

        if (isConstraintLayoutContainer(lcaParent) || isConstraintLayoutParams(textSlot.layoutParams)) {
            val tLp = textSlot.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            val mLp = mediaSlot.layoutParams as? ViewGroup.MarginLayoutParams ?: return

            ensureConstraintLayoutSbsHooked(lcaParent.javaClass)

            if (state.sideBySideRestore == null) {
                state.sideBySideRestore = SideBySideRestoreRecord(
                    mode = SBS_MODE_CONSTRAINT,
                    originalParent = lcaParent,
                    textSlot = textSlot,
                    mediaSlot = mediaSlot,
                    textOrigIndex = lcaParent.indexOfChild(textSlot),
                    mediaOrigIndex = lcaParent.indexOfChild(mediaSlot),
                    textOrigWidth = tLp.width,
                    textOrigHeight = tLp.height,
                    textOrigLeftMargin = tLp.leftMargin,
                    textOrigTopMargin = tLp.topMargin,
                    textOrigRightMargin = tLp.rightMargin,
                    textOrigBottomMargin = tLp.bottomMargin,
                    mediaOrigWidth = mLp.width,
                    mediaOrigHeight = mLp.height,
                    mediaOrigLeftMargin = mLp.leftMargin,
                    mediaOrigTopMargin = mLp.topMargin,
                    mediaOrigRightMargin = mLp.rightMargin,
                    mediaOrigBottomMargin = mLp.bottomMargin
                )
            }

            var needsLayout = false
            val existingSpec = lcaParent.getTag(TAG_KEY_SBS_CL_SPEC) as? SideBySideClSpec
            if (existingSpec != null &&
                existingSpec.textSlotRef.get() === textSlot &&
                existingSpec.mediaSlotRef.get() === mediaSlot
            ) {
                existingSpec.relayoutBurstCount = 0
                if (existingSpec.leftW != leftW || existingSpec.rightW != rightW || existingSpec.gapPx != gapPx) {
                    existingSpec.leftW = leftW
                    existingSpec.rightW = rightW
                    existingSpec.gapPx = gapPx
                    needsLayout = true
                }
            } else {
                lcaParent.setTag(
                    TAG_KEY_SBS_CL_SPEC,
                    SideBySideClSpec(
                        textSlotRef = WeakReference(textSlot),
                        mediaSlotRef = WeakReference(mediaSlot),
                        leftW = leftW,
                        rightW = rightW,
                        gapPx = gapPx
                    )
                )
                needsLayout = true
            }

            if (tLp.width != leftW || tLp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                tLp.width = leftW
                tLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                textSlot.layoutParams = tLp
                needsLayout = true
            }
            val mPinnedSingleH = if (mediaSlot.getTag(TAG_KEY_SIDE_BY_SIDE_WIDTH) != null && mLp.height > 0) {
                mLp.height
            } else {
                ViewGroup.LayoutParams.WRAP_CONTENT
            }
            if (mLp.width != rightW || mLp.height != mPinnedSingleH) {
                mLp.width = rightW
                mLp.height = mPinnedSingleH
                mediaSlot.layoutParams = mLp
                needsLayout = true
            }
            if (needsLayout) {
                lcaParent.requestLayout()
            }

            state.sideBySideApplied = true
            state.sideBySideLeftW = leftW
            state.sideBySideRightW = rightW
            state.sideBySideGapPx = gapPx
            state.sideBySideMediaSlotRef = WeakReference(mediaSlot)
            return
        }

        if (lcaParent is android.widget.RelativeLayout) {
            val tLp = textSlot.layoutParams as? android.widget.RelativeLayout.LayoutParams ?: return
            val mLp = mediaSlot.layoutParams as? android.widget.RelativeLayout.LayoutParams ?: return
            if (state.sideBySideRestore == null) {
                state.sideBySideRestore = SideBySideRestoreRecord(
                    mode = SBS_MODE_RELATIVE,
                    originalParent = lcaParent,
                    textSlot = textSlot,
                    mediaSlot = mediaSlot,
                    textOrigIndex = lcaParent.indexOfChild(textSlot),
                    mediaOrigIndex = lcaParent.indexOfChild(mediaSlot),
                    textOrigWidth = tLp.width,
                    textOrigHeight = tLp.height,
                    textOrigLeftMargin = tLp.leftMargin,
                    textOrigTopMargin = tLp.topMargin,
                    textOrigRightMargin = tLp.rightMargin,
                    textOrigBottomMargin = tLp.bottomMargin,
                    mediaOrigWidth = mLp.width,
                    mediaOrigHeight = mLp.height,
                    mediaOrigLeftMargin = mLp.leftMargin,
                    mediaOrigTopMargin = mLp.topMargin,
                    mediaOrigRightMargin = mLp.rightMargin,
                    mediaOrigBottomMargin = mLp.bottomMargin,
                    savedMediaRelRules = mLp.rules.copyOf()
                )
            }
            if (textSlot.id == View.NO_ID) textSlot.id = View.generateViewId()
            tLp.width = leftW
            tLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            tLp.setMargins(0, textTopPad, 0, 0)
            textSlot.layoutParams = tLp

            mLp.width = rightW
            mLp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            mLp.removeRule(android.widget.RelativeLayout.BELOW)
            mLp.addRule(android.widget.RelativeLayout.ALIGN_TOP, textSlot.id)
            mLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START)
            mLp.setMargins(leftW + gapPx, 0, 0, 0)
            mLp.marginStart = leftW + gapPx
            val textH = if (textSlot.height > 0) textSlot.height else textSlot.measuredHeight
            val mediaH = if (mediaSlot.height > 0) mediaSlot.height else mediaSlot.measuredHeight
            val wantBot = (textH - mediaH).coerceAtLeast(0)
            if (wantBot > 0) mLp.bottomMargin = wantBot
            mediaSlot.layoutParams = mLp

            val listener = state.sideBySideLayoutListener ?: View.OnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
                if (!state.sideBySideApplied) return@OnLayoutChangeListener
                if ((bottom - top) != (oldBottom - oldTop)) {
                    v.post { syncSideBySideMarginsIfNeeded(state, state.nativeContentViewRef?.get()) }
                }
            }.also { state.sideBySideLayoutListener = it }
            textSlot.removeOnLayoutChangeListener(listener)
            textSlot.addOnLayoutChangeListener(listener)
            mediaSlot.removeOnLayoutChangeListener(listener)
            mediaSlot.addOnLayoutChangeListener(listener)

            state.sideBySideApplied = true
            state.sideBySideLeftW = leftW
            state.sideBySideRightW = rightW
            state.sideBySideGapPx = gapPx
            state.sideBySideMediaSlotRef = WeakReference(mediaSlot)
            syncSideBySideMarginsIfNeeded(state, contentView)
        }
    }

    internal fun syncSideBySideMarginsIfNeeded(state: CardHolderState, contentView: ViewGroup?) {
        if (!state.sideBySideApplied) return
        val rec = state.sideBySideRestore ?: return
        if (rec.mode == SBS_MODE_LINEAR_ROW ||
            rec.mode == SBS_MODE_WRAPPER_FALLBACK ||
            rec.mode == SBS_MODE_CONSTRAINT
        ) {

            return
        }
        val tSlot = rec.textSlot
        val mSlot = rec.mediaSlot
        val textH = if (tSlot.height > 0) tSlot.height else tSlot.measuredHeight
        val mediaH = if (mSlot.height > 0) mSlot.height else mSlot.measuredHeight
        if (textH <= 0 && mediaH <= 0) return
        val wantBot = (textH - mediaH).coerceAtLeast(0)
        val mlp = mSlot.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        if (kotlin.math.abs(mlp.bottomMargin - wantBot) > 1) {
            mlp.bottomMargin = wantBot
            mSlot.layoutParams = mlp
        }
    }

    internal fun scanAndHookMultiPhotoRecursive(
        vg: ViewGroup,
        stopAtContainer: ViewGroup?,
        dp: Float,
        depth: Int,
        sideBySideRightW: Int = 0
    ) {
        if (depth > 6) return
        val cfg = MomentsCardEngine.activeConfig
        val isSbs = cfg?.getMomentsPhotoLayout() == DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE
        val radiusPx = (if (isSbs) 12f else 10f) * dp

        val photoCfgSig = "${cfg?.getMomentsPhotoLayout()}:${cfg?.getMomentsMaxHorizontalPhotos()}:$sideBySideRightW"
        if (isMultiPhotoGrid(vg)) {
            ensureMultiPhotoGridHooked(vg.javaClass)
            vg.setTag(TAG_KEY_SIDE_BY_SIDE_WIDTH, if (sideBySideRightW > 0) sideBySideRightW else null)
            applyRoundedCornersToPhotoChildren(vg, radiusPx)
            if (vg.getTag(TAG_KEY_MULTI_HOOKED) != true || vg.getTag(TAG_KEY_PHOTO_CFG_SIG) != photoCfgSig) {
                vg.setTag(TAG_KEY_MULTI_HOOKED, true)
                vg.setTag(TAG_KEY_PHOTO_CFG_SIG, photoCfgSig)
                vg.requestLayout()
            }
            return
        }
        val vgCn = vg.javaClass.name
        if (isDirectMediaContainerClass(vgCn)) {
            compactSingleMediaBounds(
                vg,
                stopAtContainer,
                isVideo = vgCn.contains("Video") || vgCn.contains("Sight"),
                dp = dp,
                sideBySideRightW = sideBySideRightW
            )
            MomentsActionBarAndDrawables.applyRoundedOutline(vg, radiusPx)
            applyCenterCropRecursive(vg)
            return
        }

        for (i in 0 until vg.childCount) {
            val child = vg.getChildAt(i) ?: continue
            val cn = child.javaClass.name
            if (child is ViewGroup && isMultiPhotoGrid(child)) {
                ensureMultiPhotoGridHooked(child.javaClass)
                child.setTag(TAG_KEY_SIDE_BY_SIDE_WIDTH, if (sideBySideRightW > 0) sideBySideRightW else null)
                applyRoundedCornersToPhotoChildren(child, radiusPx)
                if (child.getTag(TAG_KEY_MULTI_HOOKED) != true || child.getTag(TAG_KEY_PHOTO_CFG_SIG) != photoCfgSig) {
                    child.setTag(TAG_KEY_MULTI_HOOKED, true)
                    child.setTag(TAG_KEY_PHOTO_CFG_SIG, photoCfgSig)
                    child.requestLayout()
                }
            } else if (isDirectMediaContainerClass(cn)) {
                compactSingleMediaBounds(
                    child,
                    stopAtContainer,
                    isVideo = cn.contains("Video") || cn.contains("Sight"),
                    dp = dp,
                    sideBySideRightW = sideBySideRightW
                )
                MomentsActionBarAndDrawables.applyRoundedOutline(child, radiusPx)
                applyCenterCropRecursive(child)
            } else if (isWeChatPhotoView(child) ||
                (child is ImageView && !cn.contains("Avatar") && !cn.endsWith("WeImageView") &&
                    (sideBySideRightW > 0 && child.drawable != null))
            ) {
                compactSingleMediaBounds(child, stopAtContainer, isVideo = false, dp = dp, sideBySideRightW = sideBySideRightW)
                MomentsActionBarAndDrawables.applyRoundedOutline(child, radiusPx)
                applyQImageCenterCropIfSupported(child)
            } else if (child is ViewGroup) {
                if (cn.contains("RoundedCorner") || cn.contains("Media") || cn.contains("Finder")) {
                    MomentsActionBarAndDrawables.applyRoundedOutline(child, radiusPx)
                    val lp = child.layoutParams
                    val maxMediaH = ((if (sideBySideRightW > 0) 156f else 112f) * dp).toInt()
                    if (lp != null && lp.height > maxMediaH) {
                        lp.height = maxMediaH
                        child.layoutParams = lp
                    }
                }
                scanAndHookMultiPhotoRecursive(child, stopAtContainer, dp, depth + 1, sideBySideRightW)
            }
        }
    }

    private fun isMultiPhotoGrid(vg: ViewGroup): Boolean {
        if (hookedMultiPhotoClasses.contains(vg.javaClass)) return true
        val hasGetChildList = try {
            vg.javaClass.getMethod("getChildList") != null
        } catch (_: Throwable) {
            false
        }
        if (hasGetChildList) return true

        if (vg.childCount >= 2 && vg.javaClass.superclass == ViewGroup::class.java) {
            var photoChildren = 0
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                val cn = c.javaClass.name
                if (c is ImageView || cn.contains("MaskImage") || cn.contains("LivePhoto") || cn.contains("TagImage")) {
                    photoChildren++
                }
            }
            return photoChildren >= 2
        }
        return false
    }

    private fun compactSingleMediaBounds(
        v: View,
        stopAtContainer: ViewGroup?,
        isVideo: Boolean,
        dp: Float,
        sideBySideRightW: Int = 0
    ) {
        if (sideBySideRightW <= 0 && MomentsCardEngine.activeConfig?.isMomentsCompactSingleMediaEnabled() == false) return
        val p1 = v.parent
        val p2 = p1?.parent
        if ((p1 != null && hookedMultiPhotoClasses.contains(p1.javaClass)) ||
            (p2 != null && hookedMultiPhotoClasses.contains(p2.javaClass))
        ) {
            return
        }
        val targetW: Int
        val targetH: Int
        if (sideBySideRightW > 0) {
            val (sw, sh) = computeSideBySideSingleMediaSize(sideBySideRightW, isVideo, dp)
            targetW = sw
            targetH = sh
        } else {
            targetH = ((if (isVideo) 88f else 82f) * dp).toInt()
            targetW = ((if (isVideo) 156f else 138f) * dp).toInt()
        }

        if (sideBySideRightW > 0) {
            v.setTag(TAG_KEY_SIDE_BY_SIDE_WIDTH, targetW)
            ensureSingleMediaMeasureHooked(v.javaClass)
        } else if (v.getTag(TAG_KEY_SIDE_BY_SIDE_WIDTH) != null) {
            v.setTag(TAG_KEY_SIDE_BY_SIDE_WIDTH, null)
        }
        if (v.minimumHeight > targetH) {
            v.minimumHeight = 0
        }
        val lp = v.layoutParams
        if (lp != null && (lp.height != targetH || lp.width != targetW)) {
            lp.width = targetW
            lp.height = targetH
            v.layoutParams = lp
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val inner = v.getChildAt(i) ?: continue
                if (inner is ImageView || isWeChatPhotoView(inner)) {
                    if (sideBySideRightW > 0) {
                        inner.setTag(TAG_KEY_SIDE_BY_SIDE_WIDTH, targetW)
                        ensureSingleMediaMeasureHooked(inner.javaClass)
                    } else if (inner.getTag(TAG_KEY_SIDE_BY_SIDE_WIDTH) != null) {
                        inner.setTag(TAG_KEY_SIDE_BY_SIDE_WIDTH, null)
                    }
                    val ilp = inner.layoutParams
                    if (ilp != null && (ilp.height != targetH || ilp.width != targetW)) {
                        ilp.width = targetW
                        ilp.height = targetH
                        inner.layoutParams = ilp
                    }
                    applyQImageCenterCropIfSupported(inner)
                }
            }
        }
        collapseOversizedMediaAncestors(v, stopAtContainer, targetH, dp)
    }

    private fun ensureSingleMediaMeasureHooked(mediaCls: Class<*>) {
        if (mediaCls.name.startsWith("android.") || mediaCls.name.startsWith("androidx.")) return
        if (!hookedSingleMediaClasses.add(mediaCls)) return
        val hooker = MomentsCardEngine.activeHooker ?: return
        val setMeasured = MomentsCardEngine.getSetMeasuredMethod() ?: return
        try {
            val onMeasure = mediaCls.getDeclaredMethod(
                "onMeasure",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            hooker.hook("global_bg", "dx.moments-card.single-media-measure.${mediaCls.simpleName}", onMeasure) { chain ->
                val v = chain.thisObject as? View
                if (v != null && MomentsCardEngine.isEnabled() &&
                    MomentsCardEngine.activeConfig?.getMomentsPhotoLayout() == DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE
                ) {
                    val taggedW = (v.getTag(TAG_KEY_SIDE_BY_SIDE_WIDTH) as? Int)?.takeIf { it > 0 }
                    if (taggedW != null) {
                        val dp = v.resources.displayMetrics.density
                        val cn = v.javaClass.name
                        val isVid = cn.contains("Video", ignoreCase = true) || cn.contains("Sight")
                        val (tw, th) = computeSideBySideSingleMediaSize(taggedW, isVid, dp)
                        val wSpec = View.MeasureSpec.makeMeasureSpec(tw, View.MeasureSpec.EXACTLY)
                        val hSpec = View.MeasureSpec.makeMeasureSpec(th, View.MeasureSpec.EXACTLY)
                        val res = chain.proceed(arrayOf<Any?>(wSpec, hSpec))
                        if (v.measuredWidth != tw || v.measuredHeight != th) {
                            setMeasured.invoke(v, tw, th)
                        }
                        return@hook res
                    }
                }
                chain.proceed()
            }
        } catch (_: Throwable) {
        }
    }

    private fun collapseOversizedMediaAncestors(
        mediaView: View,
        stopAtContainer: ViewGroup?,
        targetH: Int,
        dp: Float
    ) {
        val slackPx = (14f * dp).toInt()
        var cur = mediaView.parent as? ViewGroup
        var hops = 0
        while (cur != null && hops < 4) {
            val cn = cur.javaClass.name
            if (cn.contains("TimelineItem") || cn.contains("RecyclerView") || cn.endsWith("RightPanelLayout")) {
                break
            }
            if (cur.minimumHeight > targetH + slackPx) {
                cur.minimumHeight = 0
            }
            if (cur.paddingBottom > (16f * dp).toInt()) {
                cur.setPadding(cur.paddingLeft, cur.paddingTop, cur.paddingRight, 0)
            }
            val clp = cur.layoutParams
            if (clp != null && clp.height > targetH + slackPx) {
                clp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                cur.layoutParams = clp
            }
            if (cur === stopAtContainer) break
            cur = cur.parent as? ViewGroup
            hops++
        }
    }

    private fun ensureMultiPhotoGridHooked(gridCls: Class<*>) {
        if (gridCls.name.startsWith("android.") || gridCls.name.startsWith("androidx.")) return
        if (!hookedMultiPhotoClasses.add(gridCls)) return
        val hooker = MomentsCardEngine.activeHooker ?: return
        val setMeasured = MomentsCardEngine.getSetMeasuredMethod() ?: return
        try {
            val onMeasure = gridCls.getDeclaredMethod(
                "onMeasure",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            val onLayout = gridCls.getDeclaredMethod(
                "onLayout",
                Boolean::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }

            hooker.hook("global_bg", "dx.moments-card.photo-measure.${gridCls.simpleName}", onMeasure) { chain ->
                val vg = chain.thisObject as? ViewGroup
                if (vg == null || !gridCls.isInstance(vg) || !MomentsCardEngine.isEnabled() || !MomentsCardEngine.isInsideTimelineActivity(vg.context)) {
                    return@hook chain.proceed()
                }
                val total = vg.childCount
                if (total <= 0) return@hook chain.proceed()

                val photoMode = MomentsCardEngine.activeConfig?.getMomentsPhotoLayout() ?: DxConfig.MOMENTS_PHOTO_HORIZONTAL
                if (photoMode == DxConfig.MOMENTS_PHOTO_GRID) {
                    for (i in 0 until total) {
                        val c = vg.getChildAt(i) ?: continue
                        if (c.visibility != View.VISIBLE) c.visibility = View.VISIBLE
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && c.foreground is MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable) {
                            c.foreground = null
                        }
                    }
                    return@hook chain.proceed()
                }

                val dp = vg.resources.displayMetrics.density
                val wSpec = (chain.args[0] as? Int) ?: 0
                val availW = View.MeasureSpec.getSize(wSpec).takeIf { it > 0 }
                    ?: (vg.resources.displayMetrics.widthPixels - (48f * dp).toInt())

                if (photoMode == DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE) {
                    val taggedRightW = (vg.getTag(TAG_KEY_SIDE_BY_SIDE_WIDTH) as? Int)?.takeIf { it > 0 }
                    val isRightColumn = taggedRightW != null
                    val effectiveW = if (isRightColumn && availW > 0) minOf(availW, taggedRightW!!) else (taggedRightW ?: availW)
                    val visCount = if (isRightColumn) minOf(total, SBS_MAX_RIGHT_PHOTOS) else total
                    val (cols, tileW, tileH, gapPx) = computeSideBySideGridSpec(effectiveW, visCount, isRightColumn, dp)
                    val rows = (visCount + cols - 1) / cols
                    val cwSpec = View.MeasureSpec.makeMeasureSpec(tileW, View.MeasureSpec.EXACTLY)
                    val chSpec = View.MeasureSpec.makeMeasureSpec(tileH, View.MeasureSpec.EXACTLY)
                    val zeroSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.EXACTLY)
                    for (i in 0 until total) {
                        val child = vg.getChildAt(i) ?: continue
                        if (i < visCount) {
                            if (child.visibility != View.VISIBLE) child.visibility = View.VISIBLE
                            child.measure(cwSpec, chSpec)
                        } else {
                            if (child.visibility != View.GONE) child.visibility = View.GONE
                            child.measure(zeroSpec, zeroSpec)
                        }
                    }
                    val totalW = (tileW * cols + gapPx * (cols - 1)).coerceAtMost(effectiveW)
                    val totalH = tileH * rows + gapPx * (rows - 1)
                    setMeasured.invoke(vg, totalW, totalH)
                    return@hook null
                }

                val maxHorizontal = MomentsCardEngine.activeConfig?.getMomentsMaxHorizontalPhotos() ?: MomentsCardEngine.MAX_HORIZONTAL_PHOTOS
                val visCount = minOf(total, maxHorizontal)
                val gapPx = (5f * dp).toInt()
                val (tileW, tileH) = computeCompactHorizontalTileSize(availW, visCount, gapPx, dp)
                val cwSpec = View.MeasureSpec.makeMeasureSpec(tileW, View.MeasureSpec.EXACTLY)
                val chSpec = View.MeasureSpec.makeMeasureSpec(tileH, View.MeasureSpec.EXACTLY)
                val zeroSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.EXACTLY)

                for (i in 0 until total) {
                    val child = vg.getChildAt(i) ?: continue
                    if (i < visCount) {
                        if (child.visibility != View.VISIBLE) child.visibility = View.VISIBLE
                        child.measure(cwSpec, chSpec)
                    } else {
                        if (child.visibility != View.GONE) child.visibility = View.GONE
                        child.measure(zeroSpec, zeroSpec)
                    }
                }
                val totalW = if (visCount == 1) tileW else (tileW * visCount + gapPx * (visCount - 1))
                setMeasured.invoke(vg, totalW.coerceAtMost(availW), tileH)
                null
            }

            hooker.hook("global_bg", "dx.moments-card.photo-layout.${gridCls.simpleName}", onLayout) { chain ->
                val vg = chain.thisObject as? ViewGroup
                if (vg == null || !MomentsCardEngine.isEnabled() || !MomentsCardEngine.isInsideTimelineActivity(vg.context)) {
                    return@hook chain.proceed()
                }
                val total = vg.childCount
                if (total <= 0) return@hook chain.proceed()

                val dp = vg.resources.displayMetrics.density
                val radiusPx = 10f * dp
                val photoMode = MomentsCardEngine.activeConfig?.getMomentsPhotoLayout() ?: DxConfig.MOMENTS_PHOTO_HORIZONTAL
                if (photoMode == DxConfig.MOMENTS_PHOTO_GRID) {
                    val res = chain.proceed()
                    for (i in 0 until total) {
                        val child = vg.getChildAt(i) ?: continue
                        if (child.visibility != View.VISIBLE) child.visibility = View.VISIBLE
                        MomentsActionBarAndDrawables.applyRoundedOutline(child, radiusPx)
                        applyCenterCropRecursive(child)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && child.foreground is MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable) {
                            child.foreground = null
                        }
                    }
                    return@hook res
                }

                val l = (chain.args[1] as? Int) ?: 0
                val r = (chain.args[3] as? Int) ?: vg.measuredWidth
                val availW = (r - l).takeIf { it > 0 } ?: vg.measuredWidth

                if (photoMode == DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE) {
                    val taggedRightW = (vg.getTag(TAG_KEY_SIDE_BY_SIDE_WIDTH) as? Int)?.takeIf { it > 0 }
                    val isRightColumn = taggedRightW != null
                    val effectiveW = if (isRightColumn && availW > 0) minOf(availW, taggedRightW!!) else (taggedRightW ?: availW)
                    val visCount = if (isRightColumn) minOf(total, SBS_MAX_RIGHT_PHOTOS) else total
                    val extraCount = if (isRightColumn) (total - SBS_MAX_RIGHT_PHOTOS).coerceAtLeast(0) else 0
                    val (cols, tileW, tileH, gapPx) = computeSideBySideGridSpec(effectiveW, visCount, isRightColumn, dp)
                    val sbsRadiusPx = 12f * dp
                    for (i in 0 until total) {
                        val child = vg.getChildAt(i) ?: continue
                        if (i < visCount) {
                            if (child.visibility != View.VISIBLE) child.visibility = View.VISIBLE
                            val col = i % cols
                            val row = i / cols
                            val cx = col * (tileW + gapPx)
                            val cy = row * (tileH + gapPx)
                            child.layout(cx, cy, cx + tileW, cy + tileH)
                            MomentsActionBarAndDrawables.applyRoundedOutline(child, sbsRadiusPx)
                            applyCenterCropRecursive(child)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                if (isRightColumn && i == SBS_MAX_RIGHT_PHOTOS - 1 && extraCount > 0) {
                                    val existing = child.foreground as? MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable
                                    if (existing == null || existing.extra != extraCount) {
                                        child.foreground = MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable(extraCount, sbsRadiusPx, dp)
                                    }
                                } else if (child.foreground is MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable) {
                                    child.foreground = null
                                }
                            }
                        } else {
                            if (child.visibility != View.GONE) child.visibility = View.GONE
                            child.layout(0, 0, 0, 0)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && child.foreground is MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable) {
                                child.foreground = null
                            }
                        }
                    }
                    return@hook null
                }

                val maxHorizontal = MomentsCardEngine.activeConfig?.getMomentsMaxHorizontalPhotos() ?: MomentsCardEngine.MAX_HORIZONTAL_PHOTOS
                val visCount = minOf(total, maxHorizontal)
                val gapPx = (5f * dp).toInt()
                val (tileW, tileH) = computeCompactHorizontalTileSize(availW, visCount, gapPx, dp)
                val extraCount = (total - maxHorizontal).coerceAtLeast(0)

                var curX = 0
                for (i in 0 until total) {
                    val child = vg.getChildAt(i) ?: continue
                    if (i < visCount) {
                        if (child.visibility != View.VISIBLE) child.visibility = View.VISIBLE
                        child.layout(curX, 0, curX + tileW, tileH)
                        MomentsActionBarAndDrawables.applyRoundedOutline(child, radiusPx)
                        applyCenterCropRecursive(child)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                            if (i == maxHorizontal - 1 && extraCount > 0) {
                                val existing = child.foreground as? MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable
                                if (existing == null || existing.extra != extraCount) {
                                    child.foreground = MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable(extraCount, radiusPx, dp)
                                }
                            } else if (child.foreground is MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable) {
                                child.foreground = null
                            }
                        }
                        curX += tileW + gapPx
                    } else {
                        if (child.visibility != View.GONE) child.visibility = View.GONE
                        child.layout(0, 0, 0, 0)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && child.foreground is MomentsActionBarAndDrawables.ExtraPhotosBadgeDrawable) {
                            child.foreground = null
                        }
                    }
                }
                null
            }
            DxLog.i(TAG, "Hooked Moments horizontal <=5 photo strip on ${gridCls.name}")
        } catch (t: Throwable) {
            DxLog.w(TAG, "Failed hooking multi-photo grid ${gridCls.name}: ${t.message}")
        }
    }

    private fun computeCompactHorizontalTileSize(availW: Int, visCount: Int, gapPx: Int, dp: Float): Pair<Int, Int> {
        return when (visCount) {
            1 -> (134f * dp).toInt().coerceAtMost(availW) to (78f * dp).toInt()
            2 -> ((availW - gapPx) / 2).coerceAtLeast((56f * dp).toInt()) to (74f * dp).toInt()
            3 -> ((availW - gapPx * 2) / 3).coerceAtLeast((52f * dp).toInt()) to (68f * dp).toInt()
            else -> ((availW - gapPx * (visCount - 1)) / visCount).coerceAtLeast((42f * dp).toInt()) to (58f * dp).toInt()
        }
    }

    private fun applyRoundedCornersToPhotoChildren(vg: ViewGroup, radiusPx: Float) {
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            MomentsActionBarAndDrawables.applyRoundedOutline(c, radiusPx)
            applyCenterCropRecursive(c)
        }
    }

    private fun applyCenterCropRecursive(v: View) {
        if (v is ImageView || isWeChatPhotoView(v)) {
            applyQImageCenterCropIfSupported(v)
        } else if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                applyCenterCropRecursive(v.getChildAt(i) ?: continue)
            }
        }
    }
}
