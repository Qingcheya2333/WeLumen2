package com.example.dx.feature.sns

import android.content.Context
import android.content.Intent
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.example.dx.feature.sns.MomentsCardEngine.CardHolderState
import com.example.dx.infra.DxLog
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

internal object MomentsTextFoldAndScrollEngine {
    private const val TAG = MomentsCardEngine.TAG
    private const val TAG_KEY_EXPAND_WIRED = 0x5A584D05
    private const val TAG_KEY_OP_TV = 0x5A584D06

    private val expandedPostKeys = Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private val expandedCardAnchorOffset = ConcurrentHashMap<String, Int>()
    @Volatile private var contentViewGetTvMethod: Method? = null

    internal fun isExpanded(postKey: String): Boolean =
        postKey.isNotEmpty() && expandedPostKeys.contains(postKey)

    internal fun stylePostTextContent(
        contentView: ViewGroup,
        itemView: ViewGroup,
        state: CardHolderState,
        postKey: String,
        bodyColor: Int,
        accentColor: Int,
        dp: Float,
        overrideAvailW: Int = 0
    ) {

        if (contentView.paddingLeft != 0 || contentView.paddingRight != 0) {
            contentView.setPadding(0, 0, 0, 0)
        }
        val clp = contentView.layoutParams
        if (overrideAvailW <= 0 && clp is ViewGroup.MarginLayoutParams && (clp.topMargin != 0 || clp.marginStart != 0 || clp.leftMargin != 0)) {
            clp.topMargin = 0
            clp.marginStart = 0
            clp.leftMargin = 0
            contentView.layoutParams = clp
        }

        val bodyTvs = resolveAllBodyTextViews(contentView)
        val tv = bodyTvs.firstOrNull { it.visibility == View.VISIBLE && !it.text?.toString()?.trim().isNullOrEmpty() }
            ?: resolveContentTextView(contentView)
            ?: bodyTvs.firstOrNull()
        val opTv = findNativeOpTextView(contentView, tv)
        state.contentViewRef = WeakReference(contentView)
        state.contentTvRef = if (tv != null) WeakReference(tv) else null
        state.opTvRef = if (opTv != null) WeakReference(opTv) else null

        val clampLines = MomentsCardEngine.activeConfig?.getMomentsMaxTextLines() ?: MomentsCardEngine.MAX_TEXT_LINES
        val showExpandHint = MomentsCardEngine.activeConfig?.isMomentsShowExpandHintEnabled() ?: true
        val isExpanded = clampLines <= 0 || (postKey.isNotEmpty() && expandedPostKeys.contains(postKey))

        val toggleListener = state.textToggleListener ?: View.OnClickListener { v ->
            try {
                val key = state.currentPostKey
                val cardRoot = state.itemViewRef?.get() ?: itemView
                val textView = state.contentTvRef?.get() ?: (v as? TextView) ?: return@OnClickListener
                val cView = state.contentViewRef?.get() ?: contentView
                val hintTv = state.opTvRef?.get()
                val curClamp = MomentsCardEngine.activeConfig?.getMomentsMaxTextLines() ?: MomentsCardEngine.MAX_TEXT_LINES
                val curShowHint = MomentsCardEngine.activeConfig?.isMomentsShowExpandHintEnabled() ?: true

                if (curClamp <= 0 || key.isEmpty()) {
                    openMomentsDetailPage(v.context, state)
                    return@OnClickListener
                }
                val currentlyExpanded = expandedPostKeys.contains(key)
                if (currentlyExpanded) {

                    val rvPair = findParentRecyclerViewAndDirectChild(cardRoot)
                    val rv = rvPair?.first
                    val rvChild = rvPair?.second ?: cardRoot
                    val rvPadTop = rv?.paddingTop ?: 0
                    val curTop = rvChild.top
                    val savedOffset = expandedCardAnchorOffset.remove(key) ?: (4f * dp).toInt()
                    val snapEnabled = MomentsCardEngine.activeConfig?.isMomentsCollapseSnapBackEnabled() ?: true
                    val targetTop = if (rv != null) {
                        rvPadTop + savedOffset.coerceIn(
                            (4f * dp).toInt(),
                            (rv.height * 0.35f).toInt().coerceAtLeast((8f * dp).toInt())
                        )
                    } else 0
                    val needSnap = snapEnabled && rv != null && (
                        curTop < rvPadTop + (2f * dp).toInt() ||
                            kotlin.math.abs(curTop - targetTop) > (24f * dp).toInt()
                        )

                    if (needSnap && rv != null) {
                        snapChildTopViaScrollBy(rv, rvChild, targetTop, dp)
                    }
                    val afterScrollTop = rvChild.top

                    expandedPostKeys.remove(key)
                    for (btv in resolveAllBodyTextViews(cView)) {
                        btv.maxLines = curClamp
                        btv.ellipsize = TextUtils.TruncateAt.END
                    }
                    textView.maxLines = curClamp
                    textView.ellipsize = TextUtils.TruncateAt.END
                    if (hintTv != null) {
                        hintTv.text = "展开全文"
                        hintTv.visibility = if (curShowHint) View.VISIBLE else View.GONE
                    }
                    textView.requestLayout()
                    cView.requestLayout()
                    cardRoot.requestLayout()
                    if (state.sideBySideApplied) {
                        cView.post { MomentsMediaLayoutEngine.syncSideBySideMarginsIfNeeded(state, cView) }
                    }

                    if (needSnap && rv != null) {
                        rv.post { snapChildTopViaScrollBy(rv, rvChild, targetTop, dp) }
                        rv.postDelayed({ snapChildTopViaScrollBy(rv, rvChild, targetTop, dp) }, 50L)
                    }
                    DxLog.i(TAG, "Collapsed long post key=$key curTop=$curTop afterScrollTop=$afterScrollTop targetTop=$targetTop snap=$needSnap")
                } else {
                    val isLong = (hintTv != null && hintTv.visibility == View.VISIBLE) ||
                        isPostTextTruncated(textView, cView, curClamp, if (state.sideBySideApplied) state.sideBySideLeftW else 0)
                    if (!isLong) {
                        openMomentsDetailPage(v.context, state)
                        return@OnClickListener
                    }
                    val rvPair = findParentRecyclerViewAndDirectChild(cardRoot)
                    if (rvPair != null) {
                        val (rv, rvChild) = rvPair
                        val anchor = (rvChild.top - rv.paddingTop).coerceIn(
                            (4f * dp).toInt(),
                            (rv.height * 0.35f).toInt().coerceAtLeast((8f * dp).toInt())
                        )
                        expandedCardAnchorOffset[key] = anchor
                    }
                    expandedPostKeys.add(key)
                    for (btv in resolveAllBodyTextViews(cView)) {
                        btv.setSingleLine(false)
                        btv.maxLines = Int.MAX_VALUE
                        btv.ellipsize = null
                    }
                    textView.maxLines = Int.MAX_VALUE
                    textView.ellipsize = null
                    if (hintTv != null) {
                        hintTv.text = "收起"
                        hintTv.visibility = if (curShowHint) View.VISIBLE else View.GONE
                    }
                    textView.requestLayout()
                    cView.requestLayout()
                    cardRoot.requestLayout()
                    if (state.sideBySideApplied) {
                        cView.post { MomentsMediaLayoutEngine.syncSideBySideMarginsIfNeeded(state, cView) }
                    }

                    textView.postDelayed({
                        try {
                            if (expandedPostKeys.contains(key)) {
                                for (btv in resolveAllBodyTextViews(cView)) {
                                    if (btv.maxLines != Int.MAX_VALUE) {
                                        btv.maxLines = Int.MAX_VALUE
                                        btv.ellipsize = null
                                        btv.requestLayout()
                                    }
                                }
                                if (state.sideBySideApplied) {
                                    cView.post { MomentsMediaLayoutEngine.syncSideBySideMarginsIfNeeded(state, cView) }
                                }
                            }
                        } catch (_: Throwable) {
                        }
                    }, 60L)
                    DxLog.i(TAG, "Expanded long post key=$key")
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "text toggle error: ${t.message}")
            }
        }.also { state.textToggleListener = it }

        val wantTextSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, contentView.resources.displayMetrics)
        val wantLineExtra = 1.5f * dp
        val wantGravity = Gravity.START or Gravity.TOP
        val wantMax = if (isExpanded) Int.MAX_VALUE else clampLines
        val wantEllip = if (wantMax == Int.MAX_VALUE) null else TextUtils.TruncateAt.END

        for (bodyTv in bodyTvs) {
            if (bodyTv.currentTextColor != bodyColor) {
                bodyTv.setTextColor(bodyColor)
            }
            if (kotlin.math.abs(bodyTv.textSize - wantTextSizePx) > 0.5f) {
                bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, wantTextSizePx)
            }
            if (kotlin.math.abs(bodyTv.lineSpacingExtra - wantLineExtra) > 0.5f || bodyTv.lineSpacingMultiplier != 1.0f) {
                bodyTv.setLineSpacing(wantLineExtra, 1.0f)
            }
            if (bodyTv.gravity != wantGravity) {
                bodyTv.gravity = wantGravity
            }

            if (overrideAvailW > 0 && bodyTv.maxLines == 1 && wantMax > 1) {
                bodyTv.setSingleLine(false)
            }
            if (bodyTv.maxLines != wantMax) {
                bodyTv.maxLines = wantMax
            }
            if (bodyTv.ellipsize != wantEllip) {
                bodyTv.ellipsize = wantEllip
            }

            if (!bodyTv.isClickable) bodyTv.isClickable = true
            bodyTv.setTag(TAG_KEY_EXPAND_WIRED, postKey)
            bodyTv.setOnClickListener(toggleListener)
        }

        if (opTv != null) {
            opTv.setTag(TAG_KEY_OP_TV, true)
            if (clampLines <= 0 || !showExpandHint || tv == null) {
                if (opTv.visibility != View.GONE) opTv.visibility = View.GONE
            } else {
                val truncated = isExpanded || isPostTextTruncated(tv, contentView, clampLines, overrideAvailW)
                applyExpandHintStyle(opTv, isExpanded, truncated, accentColor, dp, toggleListener)
                if (!truncated && tv.layout == null) {
                    tv.post {
                        try {
                            if (state.currentPostKey == postKey) {
                                val expNow = expandedPostKeys.contains(postKey)
                                val truncNow = expNow || isPostTextTruncated(tv, contentView, clampLines, overrideAvailW)
                                applyExpandHintStyle(opTv, expNow, truncNow, accentColor, dp, toggleListener)
                            }
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
        }
    }

    private fun applyExpandHintStyle(
        opTv: TextView,
        isExpanded: Boolean,
        visible: Boolean,
        accentColor: Int,
        dp: Float,
        listener: View.OnClickListener
    ) {
        if (!visible) {
            if (opTv.visibility != View.GONE) opTv.visibility = View.GONE
            return
        }
        val label = if (isExpanded) "收起" else "展开全文"
        if (opTv.text?.toString() != label) opTv.text = label
        if (opTv.currentTextColor != accentColor) opTv.setTextColor(accentColor)
        val wantSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12.5f, opTv.resources.displayMetrics)
        if (kotlin.math.abs(opTv.textSize - wantSizePx) > 0.5f) {
            opTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, wantSizePx)
        }
        if (opTv.background != null) opTv.background = null
        val pTop = (3f * dp).toInt()
        val pRight = (14f * dp).toInt()
        val pBot = (2f * dp).toInt()
        if (opTv.paddingLeft != 0 || opTv.paddingTop != pTop || opTv.paddingRight != pRight || opTv.paddingBottom != pBot) {
            opTv.setPadding(0, pTop, pRight, pBot)
        }
        if (!opTv.isClickable) opTv.isClickable = true
        opTv.setOnClickListener(listener)
        if (opTv.visibility != View.VISIBLE) opTv.visibility = View.VISIBLE
    }

    private fun findNativeOpTextView(contentView: ViewGroup, contentTv: TextView?): TextView? {
        for (i in 0 until contentView.childCount) {
            val c = contentView.getChildAt(i)
            if (c is TextView && c !== contentTv) {
                if (c.getTag(TAG_KEY_OP_TV) == true) return c
                val t = c.text?.toString()?.trim().orEmpty()
                if (t == "全文" || t == "收起" || t == "展开全文" || t == "Full Text" || t == "Collapse") {
                    return c
                }
            }
        }

        if (contentView.childCount >= 3) {
            val last = contentView.getChildAt(contentView.childCount - 1)
            if (last is TextView && last !== contentTv) return last
        }
        return null
    }

    private fun isPostTextTruncated(
        tv: TextView,
        contentView: ViewGroup,
        clampLines: Int,
        overrideAvailW: Int = 0
    ): Boolean {
        if (clampLines <= 0 || clampLines == Int.MAX_VALUE) return false
        val txt = tv.text?.toString().orEmpty()
        if (txt.isEmpty()) return false
        val layout = tv.layout
        if (layout != null) {
            val lc = layout.lineCount
            if (lc > clampLines) return true
            if (lc > 0 && layout.getEllipsisCount(lc - 1) > 0) return true
            if (lc > 0 && layout.getLineEnd(lc - 1) < txt.length) return true
        }
        var newlines = 0
        for (ch in txt) {
            if (ch == '\n') newlines++
        }
        if (newlines >= clampLines) return true
        try {
            val full = contentView.javaClass.getMethod("getContent").invoke(contentView)?.toString().orEmpty()
            if (full.length > txt.length + 2) return true
        } catch (_: Throwable) {
        }
        val availW = (if (overrideAvailW > 0) (overrideAvailW - tv.paddingLeft - tv.paddingRight) else (tv.width - tv.paddingLeft - tv.paddingRight))
            .takeIf { it > 0 }
            ?: (tv.resources.displayMetrics.widthPixels - (52f * tv.resources.displayMetrics.density).toInt())
        if (availW > 0) {
            val estimatedLines = txt.split('\n').sumOf { para ->
                if (para.isEmpty()) 1 else kotlin.math.ceil((tv.paint.measureText(para) / availW).toDouble()).toInt().coerceAtLeast(1)
            }
            if (estimatedLines > clampLines) return true
        }
        return false
    }

    private fun findParentRecyclerViewAndDirectChild(v: View): Pair<ViewGroup, View>? {
        var child: View = v
        var parent = v.parent
        var hops = 0
        while (parent is ViewGroup && hops++ < 6) {
            if (parent.javaClass.name.contains("RecyclerView")) {
                return parent to child
            }
            child = parent
            parent = parent.parent
        }
        return null
    }

    private fun snapChildTopViaScrollBy(rv: ViewGroup, rvChild: View, targetTop: Int, dp: Float) {
        try {
            try {
                rv.javaClass.getMethod("stopScroll").invoke(rv)
            } catch (_: Throwable) {
            }
            val tol = (3f * dp).toInt()
            val maxStep = (rv.height * 0.65f).toInt().coerceAtLeast(400)
            var guard = 0
            while (guard++ < 24 && rvChild.isAttachedToWindow && rvChild.parent === rv) {
                val remaining = rvChild.top - targetTop
                if (kotlin.math.abs(remaining) <= tol) break
                val step = remaining.coerceIn(-maxStep, maxStep)
                val beforeTop = rvChild.top
                rv.scrollBy(0, step)
                if (rvChild.top == beforeTop) break
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "snapChildTopViaScrollBy error: ${t.message}")
        }
    }

    internal fun openMomentsDetailPage(context: Context, state: CardHolderState) {
        if (MomentsCardEngine.activeConfig?.isMomentsTapDetailEnabled() == false) return
        val act = MomentsCardEngine.unwrapActivityFromCtx(context) ?: return
        val rawLocalId = state.currentSnsLocalIdStr.trim()
        val localIdStr = when {
            rawLocalId.startsWith("sns_table_") || rawLocalId.startsWith("ad_table_") -> rawLocalId
            rawLocalId.isNotEmpty() && rawLocalId.all { it.isDigit() } -> "sns_table_$rawLocalId"
            rawLocalId.isNotEmpty() -> rawLocalId
            state.currentLocalId > 0 -> "sns_table_${state.currentLocalId}"
            else -> ""
        }
        if (localIdStr.isEmpty() && state.currentSnsId == 0L) {
            DxLog.w(TAG, "openMomentsDetailPage skipped: missing localId & snsId")
            return
        }
        try {
            val intent = Intent().apply {
                setClassName(act.packageName, "com.tencent.mm.plugin.sns.ui.SnsCommentDetailUI")
                if (state.currentTalker.isNotEmpty()) {
                    putExtra("INTENT_TALKER", state.currentTalker)
                }
                if (localIdStr.isNotEmpty()) {
                    putExtra("INTENT_SNS_LOCAL_ID", localIdStr)
                }
                if (state.currentSnsId != 0L) {
                    putExtra("INTENT_SNSID", state.currentSnsId)
                }
                putExtra("INTENT_FROMGALLERY", false)
            }
            act.startActivity(intent)
            DxLog.i(TAG, "Opened SnsCommentDetailUI localId=$localIdStr snsId=${state.currentSnsId}")
        } catch (t: Throwable) {
            DxLog.w(TAG, "openMomentsDetailPage failed: ${t.message}")
        }
    }

    private fun resolveContentTextView(contentView: ViewGroup): TextView? {
        try {
            val m = contentViewGetTvMethod
                ?: contentView.javaClass.getMethod("getContentTv").also { contentViewGetTvMethod = it }
            (m.invoke(contentView) as? TextView)?.let { return it }
        } catch (_: Throwable) {
        }
        for (i in 0 until contentView.childCount) {
            val c = contentView.getChildAt(i)
            if (c is TextView) return c
        }
        return null
    }

    internal fun resolveAllBodyTextViews(contentView: ViewGroup): List<TextView> {
        val result = ArrayList<TextView>(2)
        val mainTv = resolveContentTextView(contentView)
        val opTv = findNativeOpTextView(contentView, mainTv)
        if (mainTv != null) result.add(mainTv)
        fun collect(vg: ViewGroup, depth: Int) {
            if (depth > 3) return
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                if (c is TextView && c !== mainTv && c !== opTv && c.getTag(TAG_KEY_OP_TV) != true) {
                    val t = c.text?.toString()?.trim().orEmpty()
                    if (t != "全文" && t != "收起" && t != "展开全文" && t != "Full Text" && t != "Collapse") {
                        result.add(c)
                    }
                } else if (c is ViewGroup) {
                    collect(c, depth + 1)
                }
            }
        }
        collect(contentView, 0)
        return result
    }

    private fun readCustomTextViewString(v: View): String? {
        val cn = v.javaClass.name
        if (!cn.contains("Neat7extView") && !cn.endsWith("NeatTextView") && !cn.endsWith("NoMeasuredTextView")) {
            return null
        }
        return try {
            val m = v.javaClass.getMethod("getText")
            m.invoke(v)?.toString()?.trim()
        } catch (_: Throwable) {
            null
        }
    }

    internal fun computeBodyTextFingerprint(contentView: ViewGroup?): Int {
        if (contentView == null) return 0
        var h = contentView.visibility * 31
        val tvs = resolveAllBodyTextViews(contentView)
        for (tv in tvs) {
            h = h * 31 + tv.visibility
            h = h * 31 + (tv.text?.hashCode() ?: 0)
        }
        if (tvs.isEmpty()) {
            try {
                val raw = contentView.javaClass.getMethod("getContent").invoke(contentView)?.toString()
                h = h * 31 + (raw?.hashCode() ?: 0)
            } catch (_: Throwable) {
            }
        }
        return h
    }

    internal fun hasNonEmptyPostText(contentView: ViewGroup?): Boolean {
        if (contentView == null || contentView.visibility != View.VISIBLE) return false
        val bodyTvs = resolveAllBodyTextViews(contentView)
        for (tv in bodyTvs) {
            if (tv.visibility == View.VISIBLE && !tv.text?.toString()?.trim().isNullOrEmpty()) {
                return true
            }
        }

        fun hasCustomText(vg: ViewGroup, depth: Int): Boolean {
            if (depth > 3) return false
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i) ?: continue
                if (c.visibility != View.VISIBLE) continue
                val custom = readCustomTextViewString(c)
                if (!custom.isNullOrEmpty()) return true
                if (c is ViewGroup && hasCustomText(c, depth + 1)) return true
            }
            return false
        }
        if (hasCustomText(contentView, 0)) return true

        try {
            val raw = contentView.javaClass.getMethod("getContent").invoke(contentView)?.toString()?.trim()
            if (!raw.isNullOrEmpty()) {
                return true
            }
        } catch (_: Throwable) {
        }
        return false
    }
}
