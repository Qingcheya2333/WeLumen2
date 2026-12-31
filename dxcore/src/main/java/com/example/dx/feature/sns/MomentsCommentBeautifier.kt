package com.example.dx.feature.sns

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

internal object MomentsCommentBeautifier {
    private const val TAG = "MomentsComment"
    private const val CLASS_INTERACTION_LAYOUT = "com.tencent.mm.plugin.sns.ui.improve.view.ImproveInteractionLayout"
    private const val CLASS_COMMENT_VIEW_SUFFIX = "ImproveCommentView"

    internal const val SYMBOL_ACTIVE_SEND = "↩"
    internal const val SYMBOL_REPLY_PREFIX = "╰"
    internal const val SYMBOL_REPLY_ARROW = "›"
    private const val REPLY_BODY_GAP = "\u2002 "

    private val REPLY_TOKENS = setOf("回复", "回覆", "replied", "replied to", "reply", "reply to")
    private val REPLY_FALLBACK_PATTERNS = listOf("回复", "回覆", " replied to ", " replied ")

    private val hooksInstalled = AtomicBoolean(false)

    @Volatile private var interactionGetCommentLayoutMethod: Method? = null
    @Volatile private var interactionGetDividerMethod: Method? = null
    @Volatile private var interactionGetSnsInfoMethod: Method? = null
    @Volatile private var commentGetContentTvMethod: Method? = null
    @Volatile private var commentGetCollapseTvMethod: Method? = null
    @Volatile private var commentProtoField: Field? = null
    @Volatile private var commentProtoFieldChecked = false
    @Volatile private var protoIdFieldsCache: ProtoIdFields? = null

    private data class ProtoIdFields(
        val intCommentId: Field?,
        val intReplyId: Field?,
        val longReplyId: Field?,
        val longCommentId: Field?
    )

    internal enum class CommentRowRole {
        SINGLE,
        TOP,
        MIDDLE,
        BOTTOM
    }

    internal data class ParsedComment(
        val isReply: Boolean,
        val senderStart: Int,
        val senderEnd: Int,
        val targetStart: Int,
        val targetEnd: Int,
        val bodyStart: Int
    )

    internal data class CommentDiyOptions(
        val symbolStyle: String = DxConfig.COMMENT_SYMBOL_CURVE,
        val containerStyle: String = DxConfig.COMMENT_STYLE_RAIL,
        val saturationPct: Int = 35,
        val lineGapPct: Int = 100,
        val dashDensityPct: Int = 100,
        val radiusDp: Int = 12,
        val accentColor: Int = 0xFF14161B.toInt()
    )

    internal data class CommentStylePalette(
        val isNight: Boolean,
        val strokeLevel: Int,
        val outlineRgb: Int,
        val diy: CommentDiyOptions = CommentDiyOptions()
    )

    internal data class CommentThreadItem(
        val originalIndex: Int,
        val isReply: Boolean,
        val senderName: String,
        val targetName: String,
        val commentId: Long = 0L,
        val replyCommentId: Long = 0L
    )

    internal data class GroupedCommentEntry(
        val originalIndex: Int,
        val role: CommentRowRole
    )

    private data class RowMetadata(
        val isReply: Boolean,
        val senderName: String,
        val targetName: String
    )

    internal class DxFormattedCommentSpan(
        val isReply: Boolean,
        val isNight: Boolean,
        val senderName: String,
        val targetName: String,
        val hasAuthorBadge: Boolean,
        val symbolStyle: String = DxConfig.COMMENT_SYMBOL_CURVE,
        val satBucket: Int = 35,
        val accentRgb: Int = 0
    )

    internal fun groupCommentsIntoThreads(items: List<CommentThreadItem>): List<GroupedCommentEntry> {
        if (items.isEmpty()) return emptyList()

        class ThreadBucket {
            val indices = ArrayList<Int>(4)
            val commentIds = HashSet<Long>(4)
            val participants = HashSet<String>(4)
        }

        val buckets = ArrayList<ThreadBucket>(items.size)
        for (item in items) {
            val normSender = normalizeNameKey(item.senderName)
            val normTarget = normalizeNameKey(item.targetName)

            if (!item.isReply) {
                val b = ThreadBucket()
                b.indices.add(item.originalIndex)
                if (item.commentId != 0L) b.commentIds.add(item.commentId)
                if (normSender.isNotEmpty()) b.participants.add(normSender)
                buckets.add(b)
            } else {
                var targetBucket: ThreadBucket? = null

                if (item.replyCommentId != 0L) {
                    for (i in buckets.lastIndex downTo 0) {
                        if (buckets[i].commentIds.contains(item.replyCommentId)) {
                            targetBucket = buckets[i]
                            break
                        }
                    }
                }

                if (targetBucket == null && normTarget.isNotEmpty()) {
                    for (i in buckets.lastIndex downTo 0) {
                        if (buckets[i].participants.contains(normTarget)) {
                            targetBucket = buckets[i]
                            break
                        }
                    }
                }

                if (targetBucket == null) {
                    val b = ThreadBucket()
                    b.indices.add(item.originalIndex)
                    if (item.commentId != 0L) b.commentIds.add(item.commentId)
                    if (normSender.isNotEmpty()) b.participants.add(normSender)
                    if (normTarget.isNotEmpty()) b.participants.add(normTarget)
                    buckets.add(b)
                } else {
                    targetBucket.indices.add(item.originalIndex)
                    if (item.commentId != 0L) targetBucket.commentIds.add(item.commentId)
                    if (normSender.isNotEmpty()) targetBucket.participants.add(normSender)
                    if (normTarget.isNotEmpty()) targetBucket.participants.add(normTarget)
                }
            }
        }

        val result = ArrayList<GroupedCommentEntry>(items.size)
        for (b in buckets) {
            val sz = b.indices.size
            for (j in 0 until sz) {
                val role = when {
                    sz == 1 -> CommentRowRole.SINGLE
                    j == 0 -> CommentRowRole.TOP
                    j == sz - 1 -> CommentRowRole.BOTTOM
                    else -> CommentRowRole.MIDDLE
                }
                result.add(GroupedCommentEntry(b.indices[j], role))
            }
        }
        return result
    }

    internal fun computeThreadRowRoles(isReplyFlags: List<Boolean>): List<CommentRowRole> {
        val n = isReplyFlags.size
        if (n == 0) return emptyList()
        val roles = ArrayList<CommentRowRole>(n)
        for (i in 0 until n) {
            val startsCard = (i == 0) || !isReplyFlags[i]
            val endsCard = (i == n - 1) || !isReplyFlags[i + 1]
            roles.add(
                when {
                    startsCard && endsCard -> CommentRowRole.SINGLE
                    startsCard -> CommentRowRole.TOP
                    endsCard -> CommentRowRole.BOTTOM
                    else -> CommentRowRole.MIDDLE
                }
            )
        }
        return roles
    }

    private fun normalizeNameKey(raw: String): String = raw.trim().lowercase()

    internal fun parseCommentHeader(
        text: CharSequence,
        spanBounds: List<Pair<Int, Int>> = emptyList()
    ): ParsedComment? {
        val len = text.length
        if (len < 2) return null

        val sortedSpans = spanBounds
            .filter { (s, e) -> s >= 0 && e > s && e <= len }
            .sortedBy { it.first }

        if (sortedSpans.isNotEmpty() && sortedSpans[0].first <= 2) {
            val (s0Start, s0End) = sortedSpans[0]
            if (sortedSpans.size >= 2) {
                val (s1Start, s1End) = sortedSpans[1]
                if (s1Start >= s0End && (s1Start - s0End) <= 16) {
                    val between = text.subSequence(s0End, s1Start).toString().trim().lowercase()
                    if (between in REPLY_TOKENS) {
                        val bodyStart = skipColonAndSpaces(text, s1End)
                        if (bodyStart >= 0) {
                            return ParsedComment(
                                isReply = true,
                                senderStart = s0Start,
                                senderEnd = s0End,
                                targetStart = s1Start,
                                targetEnd = s1End,
                                bodyStart = bodyStart
                            )
                        }
                    }
                }
            }
            val bodyStart = skipColonAndSpaces(text, s0End)
            if (bodyStart >= 0) {
                return ParsedComment(
                    isReply = false,
                    senderStart = s0Start,
                    senderEnd = s0End,
                    targetStart = -1,
                    targetEnd = -1,
                    bodyStart = bodyStart
                )
            }
        }

        val raw = text.toString()
        val colonIdx = findHeaderColonIndex(raw)
        if (colonIdx <= 0) return null
        val header = raw.substring(0, colonIdx)
        val bodyStart = skipColonAndSpaces(text, colonIdx).coerceAtLeast(colonIdx + 1)

        for (token in REPLY_FALLBACK_PATTERNS) {
            val idx = header.indexOf(token)
            if (idx > 0 && idx + token.length < header.length) {
                var sEnd = idx
                while (sEnd > 0 && header[sEnd - 1] == ' ') sEnd--
                var tStart = idx + token.length
                while (tStart < header.length && header[tStart] == ' ') tStart++
                var tEnd = header.length
                while (tEnd > tStart && header[tEnd - 1] == ' ') tEnd--
                if (sEnd > 0 && tEnd > tStart) {
                    return ParsedComment(
                        isReply = true,
                        senderStart = 0,
                        senderEnd = sEnd,
                        targetStart = tStart,
                        targetEnd = tEnd,
                        bodyStart = bodyStart
                    )
                }
            }
        }

        var sEnd = colonIdx
        while (sEnd > 0 && header[sEnd - 1] == ' ') sEnd--
        if (sEnd <= 0) return null
        return ParsedComment(
            isReply = false,
            senderStart = 0,
            senderEnd = sEnd,
            targetStart = -1,
            targetEnd = -1,
            bodyStart = bodyStart
        )
    }

    internal fun formatPlainPreview(
        rawText: String,
        isAuthor: Boolean = false,
        spanBounds: List<Pair<Int, Int>> = emptyList(),
        symbolStyle: String = DxConfig.COMMENT_SYMBOL_CURVE
    ): Pair<String, Boolean>? {
        val parsed = parseCommentHeader(rawText, spanBounds) ?: return null
        val sender = rawText.substring(parsed.senderStart, parsed.senderEnd)
        val body = if (parsed.bodyStart < rawText.length) rawText.substring(parsed.bodyStart) else ""
        val (sendSym, replyPrefix, replyArrow) = plainSymbolsFor(symbolStyle)
        return if (parsed.isReply) {
            val target = rawText.substring(parsed.targetStart, parsed.targetEnd)
            val lead = if (replyPrefix.isNotEmpty()) "$replyPrefix " else ""
            val sep = if (replyArrow.isNotEmpty()) " $replyArrow " else " · "
            val prefix = "$lead$sender$sep$target"
            val result = if (body.isNotEmpty()) "$prefix$REPLY_BODY_GAP$body" else prefix
            result to true
        } else {
            val authorTag = if (isAuthor) " •作者" else ""
            val trail = if (sendSym.isNotEmpty()) " $sendSym" else ""
            val header = "$sender$authorTag$trail"
            val result = if (body.isNotEmpty()) "$header\n$body" else header
            result to false
        }
    }

    private fun plainSymbolsFor(symbolStyle: String): Triple<String, String, String> = when (symbolStyle) {
        DxConfig.COMMENT_SYMBOL_NODE -> Triple("◦", "•", "·")
        DxConfig.COMMENT_SYMBOL_BRACKET -> Triple("┐", "└", "/")
        DxConfig.COMMENT_SYMBOL_NONE -> Triple("", "", "·")
        else -> Triple(SYMBOL_ACTIVE_SEND, SYMBOL_REPLY_PREFIX, SYMBOL_REPLY_ARROW)
    }

    private fun skipColonAndSpaces(text: CharSequence, fromIndex: Int): Int {
        var i = fromIndex
        val len = text.length
        while (i < len && text[i] == ' ') i++
        if (i >= len) return -1
        val ch = text[i]
        if (ch != ':' && ch != '：') return -1
        i++
        while (i < len && (text[i] == ' ' || text[i] == '\u00A0')) i++
        return i
    }

    private fun findHeaderColonIndex(raw: String): Int {
        val maxSearch = minOf(raw.length, 64)
        for (i in 1 until maxSearch) {
            val ch = raw[i]
            if (ch == '\n' || ch == '\r') return -1
            if (ch == '：' || ch == ':') return i
        }
        return -1
    }

    fun resetHookState() {
        hooksInstalled.set(false)
    }

    fun installHooks(
        hooker: DxHooker,
        classLoader: ClassLoader,
        isEnabledProvider: () -> Boolean,
        isTimelineCtx: (Context?) -> Boolean,
        paletteProvider: (Context) -> CommentStylePalette
    ) {
        if (!hooksInstalled.compareAndSet(false, true)) return
        hooker.registerOwnerResetCallback("global_bg") { resetHookState() }
        try {
            val cls = Class.forName(CLASS_INTERACTION_LAYOUT, false, classLoader)
            var hooked = 0
            for (m in cls.declaredMethods) {
                if (m.name != "setupCommentLayout" && m.name != "setupLayout") continue
                m.isAccessible = true
                hooker.hook("global_bg", "dx.moments-comment.${m.name}", m) { chain ->
                    val res = chain.proceed()
                    val layout = chain.thisObject as? ViewGroup
                    if (layout != null && isEnabledProvider() && isTimelineCtx(layout.context)) {
                        try {
                            val palette = paletteProvider(layout.context)
                            val dp = layout.resources.displayMetrics.density
                            val authorNick = resolvePostAuthorNick(layout)
                            styleCommentBlock(
                                interactionRoot = layout,
                                postAuthorNick = authorNick,
                                isNight = palette.isNight,
                                dp = dp,
                                strokeLevel = palette.strokeLevel,
                                outlineRgb = palette.outlineRgb,
                                diy = palette.diy
                            )
                        } catch (_: Throwable) {
                        }
                    }
                    res
                }
                hooked++
            }
            DxLog.i(TAG, "Installed ImproveInteractionLayout comment beautifier hooks ($hooked)")
        } catch (t: Throwable) {
            DxLog.w(TAG, "ImproveInteractionLayout hook fallback: ${t.message}")
        }
    }

    fun computeCommentFingerprint(commentContainer: ViewGroup?): Int {
        if (commentContainer == null) return -1
        val commentList = findCommentListContainer(commentContainer) ?: return commentContainer.childCount
        val count = commentList.childCount
        var h = count * 31 + commentList.visibility
        for (i in 0 until count) {
            val row = commentList.getChildAt(i) ?: continue
            h = h * 31 + row.visibility
            if (row.visibility == View.VISIBLE) {
                val tv = resolveCommentContentTv(row)
                val seq = tv?.text
                h = h * 31 + System.identityHashCode(seq)
                h = h * 31 + (seq?.length ?: 0)
                val bg = row.background as? CommentThreadRowDrawable
                h = h * 31 + (bg?.role?.ordinal ?: -1)
            }
        }
        return h
    }

    fun isOwnedCommentView(v: View): Boolean {
        if (v.background is CommentThreadRowDrawable || v.background is DashedDividerDrawable) return true
        if (v.javaClass.name.endsWith(CLASS_COMMENT_VIEW_SUFFIX)) return true
        return false
    }

    fun isFormattedCommentTextView(tv: TextView): Boolean {
        val sp = tv.text as? Spanned ?: return false
        return sp.getSpans(0, sp.length, DxFormattedCommentSpan::class.java).isNotEmpty()
    }

    fun styleCommentBlock(
        interactionRoot: ViewGroup,
        postAuthorNick: String,
        isNight: Boolean,
        dp: Float,
        strokeLevel: Int,
        outlineRgb: Int,
        diy: CommentDiyOptions = CommentDiyOptions()
    ) {
        if (interactionRoot.background != null) interactionRoot.background = null

        val interactionLayout = findInteractionLayout(interactionRoot)
        val dividerView = interactionLayout?.let { invokeDividerGetter(it) }
        val commentList = findCommentListContainer(interactionLayout ?: interactionRoot)

        val satFactor = diy.saturationPct.coerceIn(0, 100) / 100f
        val gapFactor = diy.lineGapPct.coerceIn(60, 160) / 100f
        val dashFactor = diy.dashDensityPct.coerceIn(50, 180) / 100f
        val accentRgb = diy.accentColor and 0x00FFFFFF
        val baseInkRgb = if (isNight) 0xDCE3EE else 0x1E293B
        val railRgb = blendRgb(baseInkRgb, accentRgb, (satFactor * 0.78f).coerceIn(0f, 0.85f))

        val likesTextColor = if (isNight) 0xFFDADEE6.toInt() else 0xFF3A3F4A.toInt()
        clearWrapperBackgroundsPreserveComments(interactionRoot, commentList, dividerView, likesTextColor, dp, 0)

        val dashLenPx = (3.6f * dp / dashFactor).coerceIn(1.8f * dp, 7.5f * dp)
        val gapLenPx = (3.2f * dp / dashFactor).coerceIn(1.6f * dp, 7.0f * dp)
        if (dividerView != null && dividerView.visibility == View.VISIBLE) {
            val divAlpha = ((if (isNight) 0x14 else 0x12) + (satFactor * 0x1A).roundToInt()).coerceIn(0x10, 0x38)
            val dashColor = (divAlpha shl 24) or railRgb
            val curDiv = dividerView.background
            if (curDiv !is DashedDividerDrawable || curDiv.dashColor != dashColor) {
                dividerView.background = DashedDividerDrawable(
                    dashColor = dashColor,
                    strokeWidthPx = (0.75f * dp).coerceAtLeast(1f),
                    dashLenPx = dashLenPx,
                    gapLenPx = gapLenPx,
                    insetHPx = 2f * dp
                )
            }
            val dlp = dividerView.layoutParams
            if (dlp != null) {
                val wantH = (1.5f * dp).toInt().coerceAtLeast(2)
                var changed = false
                if (dlp.height != wantH) {
                    dlp.height = wantH
                    changed = true
                }
                if (dlp is ViewGroup.MarginLayoutParams) {
                    val mV = (4f * gapFactor * dp).roundToInt().coerceAtLeast(2)
                    if (dlp.topMargin != mV || dlp.bottomMargin != mV) {
                        dlp.topMargin = mV
                        dlp.bottomMargin = mV
                        changed = true
                    }
                }
                if (changed) dividerView.layoutParams = dlp
            }
        }

        if (commentList == null) return
        if (commentList.background != null) commentList.background = null

        val visibleRows = ArrayList<View>(commentList.childCount)
        for (i in 0 until commentList.childCount) {
            val child = commentList.getChildAt(i) ?: continue
            if (child.visibility == View.VISIBLE && isCommentRowView(child)) {
                visibleRows.add(child)
            }
        }
        if (visibleRows.isEmpty()) return

        val cleanAuthorNick = postAuthorNick.trim().ifEmpty {
            interactionLayout?.let { resolvePostAuthorNick(it) }.orEmpty()
        }
        val threadItems = ArrayList<CommentThreadItem>(visibleRows.size)
        for (i in visibleRows.indices) {
            val row = visibleRows[i]
            val meta = formatCommentRowText(row, cleanAuthorNick, isNight, dp, diy, railRgb)
            val (cmtId, replyId) = readCommentIdsFromView(row)
            threadItems.add(
                CommentThreadItem(
                    originalIndex = i,
                    isReply = meta.isReply,
                    senderName = meta.senderName,
                    targetName = meta.targetName,
                    commentId = cmtId,
                    replyCommentId = replyId
                )
            )
        }

        val grouped = groupCommentsIntoThreads(threadItems)
        var orderChanged = false
        for (pos in grouped.indices) {
            if (grouped[pos].originalIndex != pos) {
                orderChanged = true
                break
            }
        }
        val orderedRows = ArrayList<View>(grouped.size)
        for (entry in grouped) {
            orderedRows.add(visibleRows[entry.originalIndex])
        }
        if (orderChanged) {
            reorderCommentListChildren(commentList, orderedRows)
        }

        val containerStyle = diy.containerStyle
        val fillAlpha = when (containerStyle) {
            DxConfig.COMMENT_STYLE_MINIMAL -> 0
            DxConfig.COMMENT_STYLE_RAIL -> {
                val baseA = if (isNight) 0x09 else 0x05
                (baseA + (satFactor * (if (isNight) 0x16 else 0x10)).roundToInt()).coerceIn(0x04, 0x24)
            }
            else -> {
                val baseA = if (isNight) 0x0A else 0x04
                (baseA + (satFactor * (if (isNight) 0x14 else 0x0E)).roundToInt()).coerceIn(0x04, 0x20)
            }
        }
        val fillRgb = if (satFactor > 0.05f) blendRgb(if (isNight) 0xFFFFFF else 0x0F172A, accentRgb, satFactor * 0.65f)
        else (if (isNight) 0xFFFFFF else 0x0F172A)
        val fillColor = (fillAlpha shl 24) or fillRgb
        val pressedFillColor = (((fillAlpha + (if (isNight) 0x10 else 0x0B)).coerceAtMost(0x36)) shl 24) or fillRgb

        val baseStrokeAlpha = when (strokeLevel.coerceIn(0, 2)) {
            0 -> if (isNight) 0x14 else 0x10
            2 -> if (isNight) 0x2A else 0x24
            else -> if (isNight) 0x1E else 0x18
        }
        val strokeAlpha = (baseStrokeAlpha + (satFactor * 0x26).roundToInt()).coerceIn(0x0E, 0x58)
        val strokeColor = (strokeAlpha shl 24) or blendRgb(outlineRgb, accentRgb, satFactor * 0.72f)
        val railAlpha = ((if (isNight) 0x38 else 0x32) + (satFactor * 0x50).roundToInt()).coerceIn(0x28, 0x9C)
        val railColor = (railAlpha shl 24) or railRgb
        val dashAlpha = ((if (isNight) 0x1A else 0x15) + (satFactor * 0x1E).roundToInt()).coerceIn(0x12, 0x42)
        val dashColor = (dashAlpha shl 24) or railRgb

        val strokeW = (when (strokeLevel.coerceIn(0, 2)) {
            0 -> 0.6f
            2 -> 1.0f
            else -> 0.8f
        } * dp).coerceAtLeast(1f)
        val dashStrokeW = (0.75f * dp).coerceAtLeast(1f)
        val radiusPx = diy.radiusDp.coerceIn(6, 20) * dp
        val cardGapPx = (7f * gapFactor * dp).roundToInt().coerceAtLeast(3)
        val firstTopGapPx = (5f * gapFactor * dp).roundToInt().coerceAtLeast(2)
        val padLeft = if (containerStyle == DxConfig.COMMENT_STYLE_RAIL) (18f * dp).toInt() else (12f * dp).toInt()
        val padRight = (12f * dp).toInt()
        val padTopStand = (9f * gapFactor * dp).roundToInt().coerceAtLeast(5)
        val padBotStand = (9f * gapFactor * dp).roundToInt().coerceAtLeast(5)
        val padTopReply = (7.5f * gapFactor * dp).roundToInt().coerceAtLeast(4)
        val padBotReply = (8f * gapFactor * dp).roundToInt().coerceAtLeast(4)

        for (i in orderedRows.indices) {
            val row = orderedRows[i]
            val role = grouped[i].role

            clearInnerCommentChildBg(row)

            val curBg = row.background
            if (curBg !is CommentThreadRowDrawable ||
                curBg.role != role ||
                curBg.containerStyle != containerStyle ||
                curBg.fillColor != fillColor ||
                curBg.strokeColor != strokeColor ||
                curBg.railColor != railColor ||
                curBg.dashColor != dashColor ||
                curBg.radiusPx != radiusPx ||
                curBg.dashLenPx != dashLenPx
            ) {
                row.background = CommentThreadRowDrawable(
                    role = role,
                    containerStyle = containerStyle,
                    fillColor = fillColor,
                    pressedFillColor = pressedFillColor,
                    strokeColor = strokeColor,
                    railColor = railColor,
                    dashColor = dashColor,
                    radiusPx = radiusPx,
                    strokeWidthPx = strokeW,
                    dashStrokeWidthPx = dashStrokeW,
                    dashLenPx = dashLenPx,
                    gapLenPx = gapLenPx,
                    dashInsetHPx = if (containerStyle == DxConfig.COMMENT_STYLE_RAIL) 18f * dp else 12f * dp,
                    dp = dp
                )
            }

            val pTop = if (role == CommentRowRole.SINGLE || role == CommentRowRole.TOP) padTopStand else padTopReply
            val pBot = if (role == CommentRowRole.SINGLE || role == CommentRowRole.BOTTOM) padBotStand else padBotReply
            if (row.paddingLeft != padLeft || row.paddingTop != pTop || row.paddingRight != padRight || row.paddingBottom != pBot) {
                row.setPadding(padLeft, pTop, padRight, pBot)
            }

            val wantTopMargin = when {
                role == CommentRowRole.MIDDLE || role == CommentRowRole.BOTTOM -> 0
                i == 0 -> firstTopGapPx
                else -> cardGapPx
            }
            val wantBotMargin = if (i == orderedRows.lastIndex) (3f * dp).toInt() else 0
            val lp = row.layoutParams
            if (lp is ViewGroup.MarginLayoutParams) {
                if (lp.topMargin != wantTopMargin || lp.bottomMargin != wantBotMargin ||
                    lp.leftMargin != 0 || lp.rightMargin != 0
                ) {
                    lp.topMargin = wantTopMargin
                    lp.bottomMargin = wantBotMargin
                    lp.leftMargin = 0
                    lp.rightMargin = 0
                    row.layoutParams = lp
                }
            }
        }
    }

    private fun blendRgb(c0: Int, c1: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r0 = (c0 ushr 16) and 0xFF; val g0 = (c0 ushr 8) and 0xFF; val b0 = c0 and 0xFF
        val r1 = (c1 ushr 16) and 0xFF; val g1 = (c1 ushr 8) and 0xFF; val b1 = c1 and 0xFF
        val r = (r0 + (r1 - r0) * t).roundToInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * t).roundToInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * t).roundToInt().coerceIn(0, 255)
        return (r shl 16) or (g shl 8) or b
    }

    private fun reorderCommentListChildren(commentList: ViewGroup, orderedRows: List<View>) {
        try {
            val orderedSet = HashSet<View>(orderedRows.size * 2)
            orderedSet.addAll(orderedRows)

            val savedLps = HashMap<View, ViewGroup.LayoutParams?>(orderedRows.size * 2)
            for (v in orderedRows) {
                savedLps[v] = v.layoutParams
            }

            val slots = ArrayList<Int>(orderedRows.size)
            for (i in 0 until commentList.childCount) {
                val c = commentList.getChildAt(i) ?: continue
                if (c in orderedSet) slots.add(i)
            }
            if (slots.size != orderedRows.size) return

            for (i in slots.lastIndex downTo 0) {
                commentList.removeViewAt(slots[i])
            }
            for (i in orderedRows.indices) {
                val v = orderedRows[i]
                val targetIndex = slots[i].coerceAtMost(commentList.childCount)
                val lp = savedLps[v]
                if (lp != null) {
                    commentList.addView(v, targetIndex, lp)
                } else {
                    commentList.addView(v, targetIndex)
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Comment reorder skipped: ${t.message}")
        }
    }

    private fun readCommentIdsFromView(row: View): Pair<Long, Long> {
        return try {
            val pf = resolveCommentProtoField(row.javaClass) ?: return 0L to 0L
            val proto = pf.get(row) ?: return 0L to 0L
            val fields = resolveProtoIdFields(proto.javaClass)
            val longCmt = fields.longCommentId?.getLong(proto) ?: 0L
            val longRep = fields.longReplyId?.getLong(proto) ?: 0L
            val intCmt = fields.intCommentId?.getInt(proto)?.toLong() ?: 0L
            val intRep = fields.intReplyId?.getInt(proto)?.toLong() ?: 0L
            val cmtId = if (longCmt != 0L) longCmt else intCmt
            val repId = if (longRep != 0L) longRep else intRep
            cmtId to repId
        } catch (_: Throwable) {
            0L to 0L
        }
    }

    private fun resolveCommentProtoField(cls: Class<*>): Field? {
        if (commentProtoFieldChecked) return commentProtoField
        var found: Field? = null
        var cur: Class<*>? = cls
        while (cur != null && cur != Object::class.java && found == null) {
            for (f in cur.declaredFields) {
                val sup = f.type.superclass?.name
                if (sup == "com.tencent.mm.protobuf.f" || f.type.name.endsWith(".SnsCommentInfo")) {
                    f.isAccessible = true
                    found = f
                    break
                }
            }
            cur = cur.superclass
        }
        commentProtoField = found
        commentProtoFieldChecked = true
        return found
    }

    private fun resolveProtoIdFields(protoCls: Class<*>): ProtoIdFields {
        protoIdFieldsCache?.let { return it }

        val declared = protoCls.declaredFields
        var intCmt = declared.firstOrNull { it.name == "CommentId" && it.type == Int::class.javaPrimitiveType }
        var intRep = declared.firstOrNull { it.name == "ReplyCommentId" && it.type == Int::class.javaPrimitiveType }
        var longRep = declared.firstOrNull { it.name == "ReplyCommentId2" && it.type == Long::class.javaPrimitiveType }
        var longCmt = declared.firstOrNull { it.name == "CommentId2" && it.type == Long::class.javaPrimitiveType }

        if (longRep == null && longCmt == null) {
            val longs = declared.filter {
                it.type == Long::class.javaPrimitiveType && !java.lang.reflect.Modifier.isStatic(it.modifiers)
            }
            if (longs.size >= 2) {
                longRep = longs[0]
                longCmt = longs[1]
            }
        }
        if (intCmt == null && intRep == null) {
            val ints = declared.filter {
                it.type == Int::class.javaPrimitiveType && !java.lang.reflect.Modifier.isStatic(it.modifiers)
            }
            if (ints.size >= 5) {
                intCmt = ints[3]
                intRep = ints[4]
            }
        }
        intCmt?.isAccessible = true
        intRep?.isAccessible = true
        longRep?.isAccessible = true
        longCmt?.isAccessible = true
        return ProtoIdFields(intCmt, intRep, longRep, longCmt).also { protoIdFieldsCache = it }
    }

    private fun formatCommentRowText(
        row: View,
        postAuthorNick: String,
        isNight: Boolean,
        dp: Float,
        diy: CommentDiyOptions,
        railRgb: Int
    ): RowMetadata {
        val contentTv = resolveCommentContentTv(row) ?: return RowMetadata(false, "", "")
        val collapseTv = resolveCommentCollapseTv(row)
        val mutedColor = if (isNight) 0xFF8A919E.toInt() else 0xFF8B919D.toInt()
        val glyphColor = (0xCC shl 24) or railRgb
        val gapFactor = diy.lineGapPct.coerceIn(60, 160) / 100f
        if (collapseTv != null && collapseTv.currentTextColor != mutedColor) {
            collapseTv.setTextColor(mutedColor)
        }

        val currentText = contentTv.text ?: return RowMetadata(false, "", "")
        if (currentText.isEmpty()) return RowMetadata(false, "", "")

        val bodyColor = if (isNight) 0xFFECEFF4.toInt() else 0xFF1A1D24.toInt()
        if (contentTv.currentTextColor != bodyColor) {
            contentTv.setTextColor(bodyColor)
        }
        contentTv.setLineSpacing((3.2f * gapFactor * dp), 1.0f)

        val spanned = currentText as? Spanned
        if (spanned != null) {
            val markers = spanned.getSpans(0, spanned.length, DxFormattedCommentSpan::class.java)
            if (markers.isNotEmpty()) {
                val existing = markers[0]
                val wantAuthorBadge = !existing.isReply &&
                    !existing.hasAuthorBadge &&
                    postAuthorNick.isNotEmpty() &&
                    existing.senderName == postAuthorNick
                val diyChanged = existing.symbolStyle != diy.symbolStyle ||
                    existing.satBucket != diy.saturationPct ||
                    existing.accentRgb != railRgb
                if (existing.isNight != isNight || wantAuthorBadge || diyChanged) {
                    refreshFormattedSpannable(
                        contentTv = contentTv,
                        spanned = spanned,
                        existing = existing,
                        isNight = isNight,
                        addAuthorBadge = wantAuthorBadge,
                        dp = dp,
                        diy = diy,
                        glyphColor = glyphColor,
                        railRgb = railRgb
                    )
                }
                return RowMetadata(existing.isReply, existing.senderName, existing.targetName)
            }
        }

        val spanBounds = if (spanned != null) {
            spanned.getSpans(0, spanned.length, ClickableSpan::class.java)
                .map { spanned.getSpanStart(it) to spanned.getSpanEnd(it) }
                .filter { (s, e) -> s >= 0 && e > s }
                .sortedBy { it.first }
        } else {
            emptyList()
        }

        val parsed = parseCommentHeader(currentText, spanBounds) ?: return RowMetadata(false, "", "")

        val senderPrimaryColor = if (isNight) 0xFFF4F6FA.toInt() else 0xFF14161A.toInt()
        val replyNameColor = if (isNight) 0xFFBBC2D0.toInt() else 0xFF555C6B.toInt()
        val tagStrokeColor = (0x55 shl 24) or railRgb
        val tagTextColor = if (isNight) 0xFFB8C0CE.toInt() else 0xFF5B6473.toInt()

        val senderRaw = currentText.subSequence(parsed.senderStart, parsed.senderEnd).toString().trim()
        val targetRaw = if (parsed.isReply) {
            currentText.subSequence(parsed.targetStart, parsed.targetEnd).toString().trim()
        } else {
            ""
        }

        val ssb = SpannableStringBuilder()
        if (parsed.isReply) {

            val prefixStart = ssb.length
            ssb.append(SYMBOL_REPLY_PREFIX)
            ssb.setSpan(
                DotLineCommentGlyphSpan(GlyphSlot.REPLY_PREFIX, diy.symbolStyle, glyphColor, dp),
                prefixStart,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            val senderStart = ssb.length
            ssb.append(currentText, parsed.senderStart, parsed.senderEnd)
            ssb.setSpan(
                ForegroundColorSpan(replyNameColor),
                senderStart,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            val arrowStart = ssb.length
            ssb.append(SYMBOL_REPLY_ARROW)
            ssb.setSpan(
                DotLineCommentGlyphSpan(GlyphSlot.REPLY_ARROW, diy.symbolStyle, glyphColor, dp),
                arrowStart,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            val targetStart = ssb.length
            ssb.append(currentText, parsed.targetStart, parsed.targetEnd)
            ssb.setSpan(
                ForegroundColorSpan(replyNameColor),
                targetStart,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            if (parsed.bodyStart < currentText.length) {
                ssb.append(REPLY_BODY_GAP)
                val bodyStart = ssb.length
                ssb.append(currentText, parsed.bodyStart, currentText.length)
                ssb.setSpan(
                    ForegroundColorSpan(bodyColor),
                    bodyStart,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            ssb.setSpan(
                LeadingMarginSpan.Standard(0, (12f * dp).toInt()),
                0,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            ssb.setSpan(
                DxFormattedCommentSpan(
                    isReply = true,
                    isNight = isNight,
                    senderName = senderRaw,
                    targetName = targetRaw,
                    hasAuthorBadge = false,
                    symbolStyle = diy.symbolStyle,
                    satBucket = diy.saturationPct,
                    accentRgb = railRgb
                ),
                0,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            contentTv.setText(ssb, TextView.BufferType.SPANNABLE)
            return RowMetadata(true, senderRaw, targetRaw)
        } else {

            val isAuthor = postAuthorNick.isNotEmpty() && senderRaw == postAuthorNick

            val senderStart = ssb.length
            ssb.append(currentText, parsed.senderStart, parsed.senderEnd)
            ssb.setSpan(
                StyleSpan(Typeface.BOLD),
                senderStart,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            ssb.setSpan(
                ForegroundColorSpan(senderPrimaryColor),
                senderStart,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            if (isAuthor) {
                ssb.append(" ")
                val badgeStart = ssb.length
                ssb.append("作者")
                ssb.setSpan(
                    buildAuthorTagSpan(contentTv, tagStrokeColor, tagTextColor, glyphColor, dp),
                    badgeStart,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            val symStart = ssb.length
            ssb.append(SYMBOL_ACTIVE_SEND)
            ssb.setSpan(
                DotLineCommentGlyphSpan(GlyphSlot.ACTIVE_SEND, diy.symbolStyle, glyphColor, dp),
                symStart,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            if (parsed.bodyStart < currentText.length) {
                ssb.append("\n")
                val bodyStart = ssb.length
                ssb.append(currentText, parsed.bodyStart, currentText.length)
                ssb.setSpan(
                    ForegroundColorSpan(bodyColor),
                    bodyStart,
                    ssb.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }

            ssb.setSpan(
                DxFormattedCommentSpan(
                    isReply = false,
                    isNight = isNight,
                    senderName = senderRaw,
                    targetName = "",
                    hasAuthorBadge = isAuthor,
                    symbolStyle = diy.symbolStyle,
                    satBucket = diy.saturationPct,
                    accentRgb = railRgb
                ),
                0,
                ssb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )

            contentTv.setText(ssb, TextView.BufferType.SPANNABLE)
            return RowMetadata(false, senderRaw, "")
        }
    }

    private fun buildAuthorTagSpan(
        tv: TextView,
        strokeColor: Int,
        textColor: Int,
        dotColor: Int,
        dp: Float
    ): AuthorDotTagSpan {
        return AuthorDotTagSpan(
            strokeColor = strokeColor,
            textColor = textColor,
            dotColor = dotColor,
            textSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                9.5f,
                tv.resources.displayMetrics
            ),
            dp = dp
        )
    }

    private fun refreshFormattedSpannable(
        contentTv: TextView,
        spanned: Spanned,
        existing: DxFormattedCommentSpan,
        isNight: Boolean,
        addAuthorBadge: Boolean,
        dp: Float,
        diy: CommentDiyOptions,
        glyphColor: Int,
        railRgb: Int
    ) {
        val ssb = SpannableStringBuilder(spanned)
        val oldMarkers = ssb.getSpans(0, ssb.length, DxFormattedCommentSpan::class.java)
        for (m in oldMarkers) ssb.removeSpan(m)

        val tagStrokeColor = (0x55 shl 24) or railRgb
        val tagTextColor = if (isNight) 0xFFB8C0CE.toInt() else 0xFF5B6473.toInt()

        var nowHasBadge = existing.hasAuthorBadge
        if (addAuthorBadge && !nowHasBadge) {
            val symIdx = ssb.indexOf(SYMBOL_ACTIVE_SEND)
            if (symIdx > 0) {
                ssb.insert(symIdx, " 作者")
                ssb.setSpan(
                    buildAuthorTagSpan(contentTv, tagStrokeColor, tagTextColor, glyphColor, dp),
                    symIdx + 1,
                    symIdx + 3,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                nowHasBadge = true
            }
        }

        val oldGlyphs = ssb.getSpans(0, ssb.length, DotLineCommentGlyphSpan::class.java)
        for (g in oldGlyphs) {
            val s = ssb.getSpanStart(g)
            val e = ssb.getSpanEnd(g)
            ssb.removeSpan(g)
            if (s >= 0 && e > s) {
                ssb.setSpan(
                    DotLineCommentGlyphSpan(g.slot, diy.symbolStyle, glyphColor, dp),
                    s,
                    e,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        val oldPills = ssb.getSpans(0, ssb.length, AuthorDotTagSpan::class.java)
        for (p in oldPills) {
            val s = ssb.getSpanStart(p)
            val e = ssb.getSpanEnd(p)
            ssb.removeSpan(p)
            if (s >= 0 && e > s) {
                ssb.setSpan(
                    buildAuthorTagSpan(contentTv, tagStrokeColor, tagTextColor, glyphColor, dp),
                    s,
                    e,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        }

        if (existing.isNight != isNight) {
            val bodyColor = if (isNight) 0xFFECEFF4.toInt() else 0xFF1A1D24.toInt()
            val oldFgs = ssb.getSpans(0, ssb.length, ForegroundColorSpan::class.java)
            for (fg in oldFgs) {
                val s = ssb.getSpanStart(fg)
                val e = ssb.getSpanEnd(fg)
                ssb.removeSpan(fg)
                if (s >= 0 && e > s) {
                    val newColor = if (existing.isReply && s < 24 && e < ssb.length) {
                        if (isNight) 0xFFBBC2D0.toInt() else 0xFF555C6B.toInt()
                    } else {
                        bodyColor
                    }
                    ssb.setSpan(ForegroundColorSpan(newColor), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }

        ssb.setSpan(
            DxFormattedCommentSpan(
                isReply = existing.isReply,
                isNight = isNight,
                senderName = existing.senderName,
                targetName = existing.targetName,
                hasAuthorBadge = nowHasBadge,
                symbolStyle = diy.symbolStyle,
                satBucket = diy.saturationPct,
                accentRgb = railRgb
            ),
            0,
            ssb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        contentTv.setText(ssb, TextView.BufferType.SPANNABLE)
    }

    internal fun isProtectedCommentFooterView(v: View): Boolean {
        if (v is EditText) return true
        val cn = v.javaClass.name
        if (cn.contains("SnsCommentFooter", ignoreCase = true) ||
            cn.contains("CommentFooter", ignoreCase = true) ||
            cn.contains("ChatFooter", ignoreCase = true) ||
            cn.contains("SmileyPanel", ignoreCase = true)
        ) {
            return true
        }
        if (v is TextView) {
            val hint = v.hint?.toString().orEmpty()
            if (hint.contains("发表评论") || hint.contains("评论")) return true
        }
        return false
    }

    private fun clearWrapperBackgroundsPreserveComments(
        node: View,
        commentList: ViewGroup?,
        dividerView: View?,
        likesTextColor: Int,
        dp: Float,
        depth: Int
    ) {
        if (depth > 6) return
        if (node.tag == "dx_moments_footer_bar") return
        if (isProtectedCommentFooterView(node)) return
        if (node === commentList || node === dividerView) return
        if (isCommentRowView(node) || node.background is CommentThreadRowDrawable) return
        if (node is TextView) {
            if (node.currentTextColor != likesTextColor) node.setTextColor(likesTextColor)
            return
        }
        if (node is ViewGroup) {
            if (node.background != null) node.background = null
            for (i in 0 until node.childCount) {
                val c = node.getChildAt(i) ?: continue
                clearWrapperBackgroundsPreserveComments(c, commentList, dividerView, likesTextColor, dp, depth + 1)
            }
        }
    }

    private fun clearInnerCommentChildBg(row: View) {
        if (row !is ViewGroup || isProtectedCommentFooterView(row)) return
        for (i in 0 until row.childCount) {
            val c = row.getChildAt(i) ?: continue
            if (isProtectedCommentFooterView(c)) continue
            if (c.background != null) c.background = null
            if (c is ViewGroup) {
                for (j in 0 until c.childCount) {
                    val gc = c.getChildAt(j) ?: continue
                    if (isProtectedCommentFooterView(gc)) continue
                    if (gc is TextView && gc.background != null) gc.background = null
                }
            }
        }
    }

    private fun isCommentRowView(v: View): Boolean {
        if (v.javaClass.name.endsWith(CLASS_COMMENT_VIEW_SUFFIX)) return true
        if (v.background is CommentThreadRowDrawable) return true
        return false
    }

    private fun findInteractionLayout(vg: ViewGroup): ViewGroup? {
        if (vg.javaClass.name.endsWith("ImproveInteractionLayout")) return vg
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c is ViewGroup) {
                if (c.javaClass.name.endsWith("ImproveInteractionLayout")) return c
                findInteractionLayout(c)?.let { return it }
            }
        }
        return null
    }

    private fun findCommentListContainer(root: ViewGroup): ViewGroup? {
        if (root.javaClass.name.endsWith("ImproveInteractionLayout")) {
            val viaGetter = invokeCommentLayoutGetter(root)
            if (viaGetter != null) return viaGetter
        }
        return findCommentListRecursive(root, 0)
    }

    private fun findCommentListRecursive(vg: ViewGroup, depth: Int): ViewGroup? {
        if (depth > 4) return null
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (isCommentRowView(c)) return vg
        }
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) as? ViewGroup ?: continue
            if (c.javaClass.name.endsWith("SnsLikesTextView")) continue
            findCommentListRecursive(c, depth + 1)?.let { return it }
        }
        return null
    }

    private fun invokeCommentLayoutGetter(interaction: ViewGroup): ViewGroup? {
        return try {
            val m = interactionGetCommentLayoutMethod ?: run {
                var found: Method? = null
                var cur: Class<*>? = interaction.javaClass
                while (cur != null && cur != Object::class.java && found == null) {
                    found = cur.declaredMethods.firstOrNull {
                        it.name == "getCommentLayout" && it.parameterCount == 0
                    }?.apply { isAccessible = true }
                    cur = cur.superclass
                }
                interactionGetCommentLayoutMethod = found
                found
            }
            m?.invoke(interaction) as? ViewGroup
        } catch (_: Throwable) {
            null
        }
    }

    private fun invokeDividerGetter(interaction: ViewGroup): View? {
        return try {
            val m = interactionGetDividerMethod ?: run {
                var found: Method? = null
                var cur: Class<*>? = interaction.javaClass
                while (cur != null && cur != Object::class.java && found == null) {
                    found = cur.declaredMethods.firstOrNull {
                        it.name == "getDivider" && it.parameterCount == 0
                    }?.apply { isAccessible = true }
                    cur = cur.superclass
                }
                interactionGetDividerMethod = found
                found
            }
            m?.invoke(interaction) as? View
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveCommentContentTv(row: View): TextView? {
        if (row is TextView) return row
        try {
            val m = commentGetContentTvMethod ?: run {
                var found: Method? = null
                var cur: Class<*>? = row.javaClass
                while (cur != null && cur != Object::class.java && found == null) {
                    found = cur.declaredMethods.firstOrNull {
                        it.name == "getContentTv" && it.parameterCount == 0
                    }?.apply { isAccessible = true }
                    cur = cur.superclass
                }
                if (found != null) commentGetContentTvMethod = found
                found
            }
            if (m != null && m.declaringClass.isInstance(row)) {
                (m.invoke(row) as? TextView)?.let { return it }
            }
        } catch (_: Throwable) {
        }
        if (row is ViewGroup) return findFirstVisibleTextView(row, 0)
        return null
    }

    private fun resolveCommentCollapseTv(row: View): TextView? {
        if (row is TextView) return null
        return try {
            val m = commentGetCollapseTvMethod ?: run {
                var found: Method? = null
                var cur: Class<*>? = row.javaClass
                while (cur != null && cur != Object::class.java && found == null) {
                    found = cur.declaredMethods.firstOrNull {
                        it.name == "getCollapseTv" && it.parameterCount == 0
                    }?.apply { isAccessible = true }
                    cur = cur.superclass
                }
                if (found != null) commentGetCollapseTvMethod = found
                found
            }
            if (m != null && m.declaringClass.isInstance(row)) m.invoke(row) as? TextView else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun findFirstVisibleTextView(vg: ViewGroup, depth: Int): TextView? {
        if (depth > 4) return null
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE) continue
            if (c is TextView) return c
            if (c is ViewGroup) findFirstVisibleTextView(c, depth + 1)?.let { return it }
        }
        return null
    }

    private fun resolvePostAuthorNick(interaction: ViewGroup): String {

        var p = interaction.parent
        var hops = 0
        while (p is ViewGroup && hops < 6) {
            val nick = MomentsCardEngine.readCardAuthorNick(p)
            if (!nick.isNullOrBlank()) return nick
            p = p.parent
            hops++
        }

        try {
            val m = interactionGetSnsInfoMethod ?: run {
                interaction.javaClass.declaredMethods.firstOrNull {
                    it.name == "getSnsInfo" && it.parameterCount == 0
                }?.apply {
                    isAccessible = true
                    interactionGetSnsInfoMethod = this
                }
            }
            val snsInfo = m?.invoke(interaction)
            if (snsInfo != null) {
                for (meth in snsInfo.javaClass.methods) {
                    if (meth.parameterCount == 0 &&
                        (meth.name == "getDisplayName" || meth.name == "getNickName" || meth.name == "getNickname") &&
                        meth.returnType == String::class.java
                    ) {
                        val v = meth.invoke(snsInfo) as? String
                        if (!v.isNullOrBlank()) return v.trim()
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return ""
    }

    internal enum class GlyphSlot { ACTIVE_SEND, REPLY_PREFIX, REPLY_ARROW }

    internal class CommentThreadRowDrawable(
        val role: CommentRowRole,
        val containerStyle: String,
        val fillColor: Int,
        private val pressedFillColor: Int,
        val strokeColor: Int,
        val railColor: Int,
        val dashColor: Int,
        val radiusPx: Float,
        private val strokeWidthPx: Float,
        dashStrokeWidthPx: Float,
        val dashLenPx: Float,
        private val gapLenPx: Float,
        private val dashInsetHPx: Float,
        private val dp: Float
    ) : Drawable() {

        private var pressed = false

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = strokeWidthPx
            strokeCap = Paint.Cap.SQUARE
            strokeJoin = Paint.Join.ROUND
        }
        private val railLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = railColor
            strokeWidth = (1.35f * dp).coerceAtLeast(1.5f)
            strokeCap = Paint.Cap.ROUND
        }
        private val railDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = railColor
            strokeWidth = (1.15f * dp).coerceAtLeast(1.2f)
            pathEffect = DashPathEffect(floatArrayOf(2.4f * dp, 2.6f * dp), 0f)
        }
        private val railDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = railColor
        }
        private val dashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = dashColor
            strokeWidth = dashStrokeWidthPx
            pathEffect = DashPathEffect(floatArrayOf(dashLenPx, gapLenPx), 0f)
        }

        private val fillPath = Path()
        private val borderPath = Path()
        private val dashPath = Path()
        private val railPath = Path()
        private val rectF = RectF()
        private val arcRect = RectF()
        private val radii = FloatArray(8)

        override fun isStateful(): Boolean = true

        override fun onStateChange(state: IntArray): Boolean {
            val nowPressed = state.any { it == android.R.attr.state_pressed }
            if (nowPressed != pressed) {
                pressed = nowPressed
                fillPaint.color = if (pressed) pressedFillColor else fillColor
                invalidateSelf()
                return true
            }
            return false
        }

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            rebuildPaths(bounds)
        }

        private fun rebuildPaths(b: Rect) {
            fillPath.reset()
            borderPath.reset()
            dashPath.reset()
            railPath.reset()
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            if (w <= 2f || h <= 2f) return

            val half = strokeWidthPx * 0.5f
            val l = b.left + half
            val r = b.right - half
            val hasTop = role == CommentRowRole.SINGLE || role == CommentRowRole.TOP
            val hasBot = role == CommentRowRole.SINGLE || role == CommentRowRole.BOTTOM
            val t = if (hasTop) b.top + half else b.top.toFloat()
            val bot = if (hasBot) b.bottom - half else b.bottom.toFloat()

            val maxR = minOf(radiusPx, (r - l) * 0.45f, (bot - t) * 0.48f).coerceAtLeast(0f)
            val tl = if (hasTop) maxR else 0f
            val tr = if (hasTop) maxR else 0f
            val br = if (hasBot) maxR else 0f
            val bl = if (hasBot) maxR else 0f
            radii[0] = tl; radii[1] = tl
            radii[2] = tr; radii[3] = tr
            radii[4] = br; radii[5] = br
            radii[6] = bl; radii[7] = bl

            rectF.set(l, t, r, bot)
            if (containerStyle != DxConfig.COMMENT_STYLE_MINIMAL) {
                fillPath.addRoundRect(rectF, radii, Path.Direction.CW)
            }

            if (containerStyle == DxConfig.COMMENT_STYLE_CARD) {
                when (role) {
                    CommentRowRole.SINGLE -> borderPath.addRoundRect(rectF, radii, Path.Direction.CW)
                    CommentRowRole.TOP -> {
                        borderPath.moveTo(l, bot)
                        borderPath.lineTo(l, t + maxR)
                        if (maxR > 0f) {
                            arcRect.set(l, t, l + 2f * maxR, t + 2f * maxR)
                            borderPath.arcTo(arcRect, 180f, 90f, false)
                        }
                        borderPath.lineTo(r - maxR, t)
                        if (maxR > 0f) {
                            arcRect.set(r - 2f * maxR, t, r, t + 2f * maxR)
                            borderPath.arcTo(arcRect, 270f, 90f, false)
                        }
                        borderPath.lineTo(r, bot)
                    }
                    CommentRowRole.MIDDLE -> {
                        borderPath.moveTo(l, t); borderPath.lineTo(l, bot)
                        borderPath.moveTo(r, t); borderPath.lineTo(r, bot)
                    }
                    CommentRowRole.BOTTOM -> {
                        borderPath.moveTo(l, t)
                        borderPath.lineTo(l, bot - maxR)
                        if (maxR > 0f) {
                            arcRect.set(l, bot - 2f * maxR, l + 2f * maxR, bot)
                            borderPath.arcTo(arcRect, 180f, -90f, false)
                        }
                        borderPath.lineTo(r - maxR, bot)
                        if (maxR > 0f) {
                            arcRect.set(r - 2f * maxR, bot - 2f * maxR, r, bot)
                            borderPath.arcTo(arcRect, 90f, -90f, false)
                        }
                        borderPath.lineTo(r, t)
                    }
                }
            } else if (containerStyle == DxConfig.COMMENT_STYLE_RAIL) {

                val rx = b.left + 8.5f * dp
                when (role) {
                    CommentRowRole.SINGLE -> {
                        val topY = b.top + 14.5f * dp
                        val botY = (b.bottom - 9f * dp).coerceAtLeast(topY + 4f * dp)
                        railPath.moveTo(rx, topY + 4.5f * dp)
                        railPath.lineTo(rx, botY)
                    }
                    CommentRowRole.TOP -> {
                        val topY = b.top + 14.5f * dp
                        railPath.moveTo(rx, topY + 4.5f * dp)
                        railPath.lineTo(rx, b.bottom.toFloat())
                    }
                    CommentRowRole.MIDDLE -> {
                        railPath.moveTo(rx, b.top.toFloat())
                        railPath.lineTo(rx, b.bottom.toFloat())
                    }
                    CommentRowRole.BOTTOM -> {
                        val botY = (b.bottom - 10f * dp).coerceAtLeast(b.top + 6f * dp)
                        railPath.moveTo(rx, b.top.toFloat())
                        railPath.lineTo(rx, botY)
                    }
                }
            }

            if (role == CommentRowRole.MIDDLE || role == CommentRowRole.BOTTOM ||
                (containerStyle == DxConfig.COMMENT_STYLE_MINIMAL && role == CommentRowRole.TOP)
            ) {
                if (role == CommentRowRole.MIDDLE || role == CommentRowRole.BOTTOM) {
                    val dl = (b.left + dashInsetHPx).coerceAtMost(r - 2f)
                    val dr = (b.right - 10f * dp).coerceAtLeast(dl + 2f)
                    val dy = b.top + half
                    dashPath.moveTo(dl, dy)
                    dashPath.lineTo(dr, dy)
                }
            }
        }

        override fun draw(canvas: Canvas) {
            if (bounds.width() <= 2 || bounds.height() <= 2) return
            if (!fillPath.isEmpty) {
                canvas.drawPath(fillPath, fillPaint)
            }
            if (!borderPath.isEmpty) {
                canvas.drawPath(borderPath, strokePaint)
            }
            if (containerStyle == DxConfig.COMMENT_STYLE_RAIL) {
                val rx = bounds.left + 8.5f * dp
                if (!railPath.isEmpty) {
                    canvas.drawPath(
                        railPath,
                        if (role == CommentRowRole.MIDDLE || role == CommentRowRole.BOTTOM) railDashPaint else railLinePaint
                    )
                }
                if (role == CommentRowRole.SINGLE || role == CommentRowRole.TOP) {

                    canvas.drawCircle(rx, bounds.top + 14.5f * dp, 2.3f * dp, railDotPaint)
                } else {

                    canvas.drawCircle(rx, bounds.top + 13.5f * dp, 1.55f * dp, railDotPaint)
                }
            }
            if (!dashPath.isEmpty) {
                canvas.drawPath(dashPath, dashPaint)
            }
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
            railLinePaint.alpha = alpha
            railDashPaint.alpha = alpha
            railDotPaint.alpha = alpha
            dashPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fillPaint.colorFilter = colorFilter
            strokePaint.colorFilter = colorFilter
            railLinePaint.colorFilter = colorFilter
            railDashPaint.colorFilter = colorFilter
            railDotPaint.colorFilter = colorFilter
            dashPaint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal class DashedDividerDrawable(
        val dashColor: Int,
        strokeWidthPx: Float,
        dashLenPx: Float,
        gapLenPx: Float,
        private val insetHPx: Float
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = dashColor
            strokeWidth = strokeWidthPx
            pathEffect = DashPathEffect(floatArrayOf(dashLenPx, gapLenPx), 0f)
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 4) return
            val y = b.exactCenterY()
            path.reset()
            path.moveTo(b.left + insetHPx, y)
            path.lineTo(b.right - insetHPx, y)
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    internal class DotLineCommentGlyphSpan(
        val slot: GlyphSlot,
        val style: String,
        private val color: Int,
        private val dp: Float
    ) : ReplacementSpan() {

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            strokeWidth = (1.2f * dp).coerceAtLeast(1.3f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            this.color = color
        }
        private val path = Path()
        private val sampleBounds = Rect()

        override fun getSize(
            paint: Paint,
            text: CharSequence,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?
        ): Int {
            if (style == DxConfig.COMMENT_SYMBOL_NONE) {
                return when (slot) {
                    GlyphSlot.ACTIVE_SEND -> 0
                    GlyphSlot.REPLY_PREFIX -> 0
                    GlyphSlot.REPLY_ARROW -> (11f * dp).roundToInt()
                }
            }
            return when (slot) {
                GlyphSlot.ACTIVE_SEND -> (18f * dp).roundToInt()
                GlyphSlot.REPLY_PREFIX -> (15f * dp).roundToInt()
                GlyphSlot.REPLY_ARROW -> (15f * dp).roundToInt()
            }
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) {
            paint.getTextBounds("中", 0, 1, sampleBounds)
            val cy = if (sampleBounds.height() > 0) y + sampleBounds.exactCenterY() else {
                val fm = paint.fontMetrics
                y + (fm.ascent + fm.descent) * 0.5f
            }

            if (style == DxConfig.COMMENT_SYMBOL_NONE) {
                if (slot == GlyphSlot.REPLY_ARROW) {
                    canvas.drawCircle(x + 5.5f * dp, cy, 1.35f * dp, fillPaint)
                }
                return
            }

            path.reset()
            when (style) {
                DxConfig.COMMENT_SYMBOL_NODE -> {
                    when (slot) {
                        GlyphSlot.ACTIVE_SEND -> {
                            val cx = x + 10.5f * dp
                            canvas.drawCircle(cx, cy, 2.7f * dp, strokePaint)
                            canvas.drawCircle(cx, cy, 0.9f * dp, fillPaint)
                        }
                        GlyphSlot.REPLY_PREFIX -> {
                            canvas.drawCircle(x + 5.5f * dp, cy, 2.0f * dp, fillPaint)
                        }
                        GlyphSlot.REPLY_ARROW -> {
                            canvas.drawCircle(x + 7.5f * dp, cy, 1.5f * dp, fillPaint)
                        }
                    }
                }

                DxConfig.COMMENT_SYMBOL_BRACKET -> {
                    when (slot) {
                        GlyphSlot.ACTIVE_SEND -> {
                            val sx = x + 6f * dp
                            path.moveTo(sx, cy - 2.6f * dp)
                            path.lineTo(sx + 5.5f * dp, cy - 2.6f * dp)
                            path.lineTo(sx + 5.5f * dp, cy + 3.0f * dp)
                            canvas.drawPath(path, strokePaint)
                            canvas.drawCircle(sx + 5.5f * dp, cy + 3.0f * dp, 1.25f * dp, fillPaint)
                        }
                        GlyphSlot.REPLY_PREFIX -> {
                            val sx = x + 3.2f * dp
                            path.moveTo(sx, cy - 3.6f * dp)
                            path.lineTo(sx, cy + 1.8f * dp)
                            path.lineTo(sx + 6.5f * dp, cy + 1.8f * dp)
                            canvas.drawPath(path, strokePaint)
                        }
                        GlyphSlot.REPLY_ARROW -> {
                            val cx = x + 7.5f * dp
                            path.moveTo(cx - 2.0f * dp, cy + 3.2f * dp)
                            path.lineTo(cx + 2.0f * dp, cy - 3.2f * dp)
                            canvas.drawPath(path, strokePaint)
                        }
                    }
                }

                else -> {

                    when (slot) {
                        GlyphSlot.ACTIVE_SEND -> {
                            val sx = x + 6.5f * dp

                            canvas.drawCircle(sx, cy - 2.4f * dp, 1.15f * dp, fillPaint)

                            path.moveTo(sx + 1.5f * dp, cy - 2.4f * dp)
                            path.cubicTo(
                                sx + 8.5f * dp, cy - 2.4f * dp,
                                sx + 8.8f * dp, cy + 3.4f * dp,
                                sx + 2.6f * dp, cy + 3.4f * dp
                            )
                            canvas.drawPath(path, strokePaint)

                            path.reset()
                            path.moveTo(sx + 4.4f * dp, cy + 1.7f * dp)
                            path.lineTo(sx + 2.2f * dp, cy + 3.4f * dp)
                            path.lineTo(sx + 4.4f * dp, cy + 5.0f * dp)
                            canvas.drawPath(path, strokePaint)
                        }
                        GlyphSlot.REPLY_PREFIX -> {
                            val sx = x + 2.6f * dp

                            path.moveTo(sx, cy - 3.6f * dp)
                            path.cubicTo(
                                sx, cy + 1.8f * dp,
                                sx + 1.0f * dp, cy + 2.2f * dp,
                                sx + 6.8f * dp, cy + 2.2f * dp
                            )
                            canvas.drawPath(path, strokePaint)
                            canvas.drawCircle(sx + 7.4f * dp, cy + 2.2f * dp, 1.25f * dp, fillPaint)
                        }
                        GlyphSlot.REPLY_ARROW -> {

                            val cx = x + 7.5f * dp
                            canvas.drawCircle(cx - 2.4f * dp, cy, 1.05f * dp, fillPaint)
                            path.moveTo(cx + 0.6f * dp, cy - 2.8f * dp)
                            path.lineTo(cx + 3.4f * dp, cy)
                            path.lineTo(cx + 0.6f * dp, cy + 2.8f * dp)
                            canvas.drawPath(path, strokePaint)
                        }
                    }
                }
            }
        }
    }

    private class AuthorDotTagSpan(
        private val strokeColor: Int,
        private val textColor: Int,
        private val dotColor: Int,
        private val textSizePx: Float,
        private val dp: Float
    ) : ReplacementSpan() {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = strokeColor
            strokeWidth = (0.85f * dp).coerceAtLeast(1f)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = dotColor
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = textSizePx
            typeface = Typeface.DEFAULT
        }
        private val rect = RectF()
        private val mainBounds = Rect()
        private val subBounds = Rect()

        override fun getSize(
            paint: Paint,
            text: CharSequence,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?
        ): Int {
            val w = textPaint.measureText(text, start, end)
            return (w + 15.5f * dp).roundToInt()
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint
        ) {
            val tw = textPaint.measureText(text, start, end)
            paint.getTextBounds("中", 0, 1, mainBounds)
            val mainCenterY = if (mainBounds.height() > 0) y + mainBounds.exactCenterY() else {
                val mfm = paint.fontMetrics
                y + (mfm.ascent + mfm.descent) * 0.5f
            }
            val subStr = text.subSequence(start, end).toString()
            textPaint.getTextBounds(subStr, 0, subStr.length, subBounds)
            val subH = if (subBounds.height() > 0) subBounds.height().toFloat() else (textPaint.fontMetrics.descent - textPaint.fontMetrics.ascent)
            val padV = 2.6f * dp
            val pillTop = mainCenterY - subH * 0.5f - padV
            val pillBot = mainCenterY + subH * 0.5f + padV
            val totalW = tw + 14.5f * dp
            rect.set(x + 0.5f * dp, pillTop, x + 0.5f * dp + totalW, pillBot)
            canvas.drawRoundRect(rect, 99f * dp, 99f * dp, strokePaint)
            canvas.drawCircle(rect.left + 5.2f * dp, mainCenterY, 1.55f * dp, dotPaint)
            val baseline = if (subBounds.height() > 0) {
                mainCenterY - subBounds.exactCenterY()
            } else {
                val sfm = textPaint.fontMetrics
                mainCenterY - (sfm.ascent + sfm.descent) * 0.5f
            }
            canvas.drawText(text, start, end, rect.left + 9.2f * dp, baseline, textPaint)
        }
    }
}
