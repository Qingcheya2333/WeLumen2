package com.example.dx.feature.globalBg

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxHooker
import com.example.dx.infra.DxLog
import com.example.dx.ui.DotLineGlyph
import com.example.dx.ui.DotLineIcons
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

internal object DotLinePopupMenuEngine {
    private const val TAG = "DotLinePopup"
    private const val TAG_KEY_POPUP_STYLED = 0x5A58504D
    private const val TAG_KEY_CELL_SIG = 0x5A585043
    private const val TAG_KEY_ANIM_SHOWN = 0x5A585041
    private const val TAG_KEY_WIDTH_ADJUSTED = 0x5A585057

    @Volatile private var installed = false
    @Volatile private var configRef: DxConfig? = null
    private val weIconColorMethodCache = ConcurrentHashMap<Class<*>, Method?>()
    private val noMethodSentinel: Method = Any::class.java.getDeclaredMethod("toString")

    internal enum class PopupMenuKind {
        NONE,
        CONVERSATION_CONTEXT,
        CHAT_MESSAGE_CONTEXT
    }

    internal data class ActionIconSpec(
        val glyph: DotLineGlyph,
        val isDanger: Boolean = false
    )

    private val CONVERSATION_KEYWORDS = setOf(
        "标为已读", "标为未读", "置顶该聊天", "取消置顶", "置顶聊天",
        "不显示该聊天", "删除该聊天", "不再关注", "取消关注", "移出折叠",
        "折叠该聊天", "置顶公众号", "消息免打扰", "设为星标", "取消星标",
        "Mark as Read", "Mark as Unread", "Sticky on Top", "Remove from Top",
        "Hide Chat", "Delete Chat"
    )

    private val CHAT_MSG_KEYWORDS = setOf(
        "复制", "转发", "收藏", "删除", "多选", "引用", "提醒", "设提醒",
        "连续朗读", "朗读", "翻译", "搜一搜", "撤回", "转文字", "静音播放",
        "听筒播放", "扬声器播放", "识别文字", "识别图中文字", "添加到表情",
        "查看表情", "保存", "保存图片", "保存视频", "打开", "用其他应用打开",
        "笔记", "设为群公告", "编辑", "回复", "拍一拍", "重新编辑",
        "Copy", "Forward", "Favorite", "Delete", "Select", "Quote", "Remind",
        "Translate", "Search", "Recall"
    )

    fun resetHookState() {
        installed = false
    }

    fun install(config: DxConfig, hooker: DxHooker) {
        configRef = config
        if (installed) return
        installed = true
        hooker.registerOwnerResetCallback("global_bg") { resetHookState() }

        try {
            val showAt = PopupWindow::class.java.getDeclaredMethod(
                "showAtLocation",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            hooker.hook("global_bg", "dx.dl-popup.show-at", showAt) { chain ->
                val res = chain.proceed()
                val pw = chain.thisObject as? PopupWindow
                if (pw != null) onPopupShown(pw)
                res
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "PopupWindow.showAtLocation hook skipped: ${t.message}")
        }

        try {
            val showDrop = PopupWindow::class.java.getDeclaredMethod(
                "showAsDropDown",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            hooker.hook("global_bg", "dx.dl-popup.show-drop", showDrop) { chain ->
                val res = chain.proceed()
                val pw = chain.thisObject as? PopupWindow
                if (pw != null) onPopupShown(pw)
                res
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "PopupWindow.showAsDropDown hook skipped: ${t.message}")
        }
        DxLog.i(TAG, "DotLinePopupMenuEngine installed")
    }

    internal fun classifyMenuLabels(labels: List<String>, hasIcons: Boolean): PopupMenuKind {
        if (labels.size < 2) return PopupMenuKind.NONE
        val cleaned = labels.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 16 }
        if (cleaned.size < 2) return PopupMenuKind.NONE

        if (cleaned.size <= 3 && cleaned.any { it == "赞" || it == "取消" } && cleaned.any { it == "评论" }) {
            return PopupMenuKind.NONE
        }

        var convHits = 0
        var msgHits = 0
        for (t in cleaned) {
            if (t in CONVERSATION_KEYWORDS ||
                t.endsWith("该聊天") ||
                t.startsWith("标为已读") ||
                t.startsWith("标为未读") ||
                t.startsWith("置顶该") ||
                t.startsWith("取消置顶") ||
                t.startsWith("不显示该") ||
                t.startsWith("删除该")
            ) {
                convHits++
            }
            if (t in CHAT_MSG_KEYWORDS ||
                t.contains("朗读") ||
                t.contains("翻译") ||
                t.contains("搜一搜") ||
                t.contains("转文字") ||
                t.contains("识别") ||
                t.contains("引用") ||
                t.contains("多选") ||
                t.contains("播放") ||
                t.contains("群公告")
            ) {
                msgHits++
            }
        }

        if (convHits >= 2 && msgHits <= 1) {
            return PopupMenuKind.CONVERSATION_CONTEXT
        }
        if (msgHits >= 2 && (hasIcons || cleaned.size >= 3)) {
            return PopupMenuKind.CHAT_MESSAGE_CONTEXT
        }
        return PopupMenuKind.NONE
    }

    internal fun resolveActionIcon(rawLabel: String): ActionIconSpec {
        val t = rawLabel.trim()
        return when {
            t == "复制" || t.equals("Copy", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.COPY)
            t.startsWith("转发") || t.equals("Forward", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.FORWARD)
            t == "收藏" || t.equals("Favorite", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.FAVORITE)
            t == "删除" || t.contains("删除") || t.contains("不再关注") || t.contains("取消关注") ||
                t.equals("Delete", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.DELETE, isDanger = true)
            t == "多选" || t.equals("Select", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.MULTI_SELECT)
            t.contains("引用") || t == "回复" || t.equals("Quote", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.QUOTE)
            t.contains("提醒") || t.equals("Remind", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.BELL)
            t.contains("静音") || t.contains("免打扰") -> ActionIconSpec(DotLineGlyph.MUTE_PLAY)
            t.contains("朗读") || t.contains("扬声器") || t.contains("播报") -> ActionIconSpec(DotLineGlyph.READ_ALOUD)
            t.contains("听筒") -> ActionIconSpec(DotLineGlyph.CALL)
            t.contains("翻译") || t.equals("Translate", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.TRANSLATE)
            t.contains("搜一搜") || t.contains("搜索") || t.contains("查找") ||
                t.equals("Search", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.SEARCH_WEB)
            t.contains("撤回") || t.equals("Recall", ignoreCase = true) -> ActionIconSpec(DotLineGlyph.RECALL)
            t.contains("转文字") || t.contains("识别") -> ActionIconSpec(DotLineGlyph.TEXT_CONVERT)
            t.contains("保存") || t.contains("下载") -> ActionIconSpec(DotLineGlyph.SAVE_DOWNLOAD)
            t.contains("置顶") || t.contains("群公告") -> ActionIconSpec(DotLineGlyph.PIN)
            t.contains("已读") || t.contains("未读") -> ActionIconSpec(DotLineGlyph.MARK_READ)
            t.contains("不显示") || t.contains("折叠") || t.contains("隐藏") -> ActionIconSpec(DotLineGlyph.EYE_CLOSED)
            t.contains("星标") -> ActionIconSpec(DotLineGlyph.STAR)
            t.contains("编辑") -> ActionIconSpec(DotLineGlyph.EDIT)
            t.contains("打开") -> ActionIconSpec(DotLineGlyph.OPEN_EXT)
            t.contains("笔记") -> ActionIconSpec(DotLineGlyph.NOTE)
            t.contains("表情") || t.contains("拍一拍") -> ActionIconSpec(DotLineGlyph.EMOJI)
            t.contains("拍照") || t.contains("原图") -> ActionIconSpec(DotLineGlyph.CAMERA)
            else -> ActionIconSpec(DotLineGlyph.MORE)
        }
    }

    private fun onPopupShown(pw: PopupWindow) {
        val cfg = configRef ?: return
        if (!cfg.isFeatureEnabled("global_bg")) return

        if (com.example.dx.feature.sns.MomentsCardEngine.isActionPopupWindowActive()) return
        val content = pw.contentView ?: return
        val tagStr = content.tag?.toString().orEmpty()
        if (tagStr.startsWith("dx_")) return

        val ctx = content.context ?: return
        val scheme = GlobalBgFeature.resolveMonetScheme(ctx, cfg)

        val pwRef = WeakReference(pw)
        val contentRef = WeakReference(content)

        fun tryStyle(allowAnimate: Boolean): Boolean {
            val popup = pwRef.get() ?: return true
            val root = contentRef.get() ?: return true
            if (!popup.isShowing) return true
            val labels = ArrayList<String>(16)
            var iconCount = 0
            collectLabelsAndIcons(root, labels, 0) { iconCount++ }
            if (labels.size < 2) return false
            val kind = classifyMenuLabels(labels, hasIcons = iconCount >= 2)
            when (kind) {
                PopupMenuKind.CONVERSATION_CONTEXT -> {
                    styleConversationContextPopup(popup, root, scheme, allowAnimate)
                    attachPreDrawRefresherOnce(popup, root, kind)
                }
                PopupMenuKind.CHAT_MESSAGE_CONTEXT -> {
                    styleChatMessageContextPopup(popup, root, scheme, allowAnimate)
                    attachPreDrawRefresherOnce(popup, root, kind)
                }
                PopupMenuKind.NONE -> Unit
            }
            return true
        }

        try {
            if (!tryStyle(allowAnimate = true)) {
                var attempts = 0
                content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        attempts++
                        val done = try {
                            tryStyle(allowAnimate = true)
                        } catch (_: Throwable) {
                            true
                        }
                        if (done || attempts >= 10) {
                            try {
                                contentRef.get()?.viewTreeObserver?.removeOnPreDrawListener(this)
                            } catch (_: Throwable) {
                            }
                        }
                        return true
                    }
                })
            }
        } catch (_: Throwable) {
        }
    }

    private fun attachPreDrawRefresherOnce(pw: PopupWindow, content: View, kind: PopupMenuKind) {
        if (content.getTag(TAG_KEY_POPUP_STYLED) == kind) return
        content.setTag(TAG_KEY_POPUP_STYLED, kind)
        val pwRef = WeakReference(pw)
        val rootRef = WeakReference(content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val popup = pwRef.get()
                val root = rootRef.get()
                if (popup == null || root == null || !root.isAttachedToWindow) {
                    try {
                        root?.viewTreeObserver?.removeOnPreDrawListener(this)
                    } catch (_: Throwable) {
                    }
                    return true
                }
                val cfg = configRef ?: return true
                if (!cfg.isFeatureEnabled("global_bg")) return true
                try {
                    val scheme = GlobalBgFeature.resolveMonetScheme(root.context, cfg)
                    when (kind) {
                        PopupMenuKind.CONVERSATION_CONTEXT ->
                            styleConversationContextPopup(popup, root, scheme, allowAnimate = false)
                        PopupMenuKind.CHAT_MESSAGE_CONTEXT ->
                            styleChatMessageContextPopup(popup, root, scheme, allowAnimate = false)
                        PopupMenuKind.NONE -> Unit
                    }
                } catch (_: Throwable) {
                }
                return true
            }
        })
    }

    private fun collectLabelsAndIcons(
        v: View,
        outLabels: MutableList<String>,
        depth: Int,
        onIconFound: () -> Unit
    ) {
        if (depth > 9 || v.visibility != View.VISIBLE) return
        when (v) {
            is TextView -> {
                val txt = v.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty() && txt.length <= 18) {
                    outLabels.add(txt)
                }
            }
            is ImageView -> {
                val d = v.drawable
                if (d != null) {
                    onIconFound()
                }
            }
            is ViewGroup -> {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    collectLabelsAndIcons(c, outLabels, depth + 1, onIconFound)
                }
            }
        }
    }

    private fun styleConversationContextPopup(
        pw: PopupWindow,
        root: View,
        scheme: MaterialMonetScheme,
        allowAnimate: Boolean
    ) {
        val ctx = root.context
        val dp = ctx.resources.displayMetrics.density
        val cardFill = withAlpha(scheme.cardSurface, if (scheme.isDark) 0xFA else 0xFC)
        val borderColor = withAlpha(scheme.outlineVariant, if (scheme.isDark) 0xCC else 0xE6)
        val dashColor = withAlpha(scheme.outlineVariant, if (scheme.isDark) 0x72 else 0x99)
        val inkColor = scheme.onSurface
        val dangerColor = if (scheme.isDark) 0xFFF87171.toInt() else 0xFFD93025.toInt()
        val rippleColor = withAlpha(scheme.primary, if (scheme.isDark) 0x26 else 0x16)
        val radiusPx = 16f * dp
        val strokePx = max(1, (1.0f * dp).toInt())

        stripPopupWindowShadows(pw, root)

        val listView = findFirstListView(root, 0)
        val cardHost: View = listView ?: root
        val hostSig = "conv_card|$cardFill|$borderColor"
        if (cardHost.getTag(TAG_KEY_CELL_SIG) != hostSig) {
            if (cardHost !== root) {
                root.background = ColorDrawable(Color.TRANSPARENT)
                clearAncestorBackgrounds(cardHost, root)
            }
            cardHost.background = makeCardDrawable(cardFill, radiusPx, borderColor, strokePx)
            clearViewElevation(cardHost)
            cardHost.outlineProvider = roundedOutline(radiusPx)
            cardHost.clipToOutline = true
            val padV = (5f * dp).toInt()
            cardHost.setPadding(0, padV, 0, padV)
            cardHost.setTag(TAG_KEY_CELL_SIG, hostSig)
        }

        if (cardHost.getTag(TAG_KEY_WIDTH_ADJUSTED) != true) {
            val minDesiredW = (176f * dp).toInt()
            val curW = pw.width
            if (curW in 1 until minDesiredW) {
                cardHost.setTag(TAG_KEY_WIDTH_ADJUSTED, true)
                try {
                    pw.update(minDesiredW, pw.height)
                } catch (_: Throwable) {
                }
            } else if (curW >= minDesiredW || cardHost.width >= minDesiredW) {
                cardHost.setTag(TAG_KEY_WIDTH_ADJUSTED, true)
            }
        }

        if (listView != null) {
            val divSig = "conv_div|$dashColor"
            if (listView.getTag(TAG_KEY_POPUP_STYLED) != divSig) {
                listView.divider = InsetDashedDividerDrawable(dashColor, dp, insetPx = (14f * dp).toInt())
                listView.dividerHeight = max(1, (0.75f * dp).toInt())
                listView.overScrollMode = View.OVER_SCROLL_NEVER
                listView.isVerticalScrollBarEnabled = false
                listView.cacheColorHint = Color.TRANSPARENT
                listView.selector = ColorDrawable(Color.TRANSPARENT)
                listView.setTag(TAG_KEY_POPUP_STYLED, divSig)
            }
        }

        val iconSizePx = (16f * dp).toInt()
        val iconGapPx = (9f * dp).toInt()
        val rowPadStart = (14f * dp).toInt()
        val rowPadEnd = (14f * dp).toInt()
        val rowPadV = (11.5f * dp).toInt()

        fun walkRows(node: View, depth: Int) {
            if (depth > 6 || node.visibility != View.VISIBLE) return
            if (node is TextView) {
                val label = node.text?.toString()?.trim().orEmpty()
                if (label.isNotEmpty() && label.length <= 16) {
                    val spec = resolveActionIcon(label)
                    val color = if (spec.isDanger) dangerColor else inkColor
                    val rowSig = "conv_row|$label|$color|${scheme.isDark}"
                    if (node.getTag(TAG_KEY_CELL_SIG) != rowSig) {
                        node.setTextColor(color)
                        node.textSize = 14f
                        node.gravity = Gravity.CENTER_VERTICAL or Gravity.START
                        node.includeFontPadding = false
                        val icon = DotLineIcons.createDrawable(spec.glyph, iconSizePx, color, strokeScale = 0.95f)
                        icon.setBounds(0, 0, iconSizePx, iconSizePx)
                        node.setCompoundDrawablesRelative(icon, null, null, null)
                        node.compoundDrawablePadding = iconGapPx
                        node.setPaddingRelative(rowPadStart, rowPadV, rowPadEnd, rowPadV)
                        val rowContainer = (node.parent as? View)?.takeIf {
                            it !== listView && it !== cardHost && it is ViewGroup && it.childCount <= 3
                        } ?: node
                        rowContainer.background = makeRippleDrawable(rippleColor, 8f * dp)
                        if (rowContainer !== node) {
                            node.background = null
                        }
                        DxFontManager.applyToViewTree(node)
                        node.setTag(TAG_KEY_CELL_SIG, rowSig)
                    }
                }
                return
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walkRows(c, depth + 1)
                }
            }
        }
        walkRows(cardHost, 0)

        if (allowAnimate) {
            playPopupEntranceOnce(cardHost, dp)
        }
    }

    private fun styleChatMessageContextPopup(
        pw: PopupWindow,
        root: View,
        scheme: MaterialMonetScheme,
        allowAnimate: Boolean
    ) {
        val ctx = root.context
        val dp = ctx.resources.displayMetrics.density
        val cardFill = withAlpha(scheme.cardSurface, if (scheme.isDark) 0xFA else 0xFC)
        val borderColor = withAlpha(scheme.outlineVariant, if (scheme.isDark) 0xD0 else 0xE6)
        val inkColor = scheme.onSurface
        val dangerColor = if (scheme.isDark) 0xFFF87171.toInt() else 0xFFD93025.toInt()
        val rippleColor = withAlpha(scheme.primary, if (scheme.isDark) 0x2A else 0x18)
        val radiusPx = 16f * dp
        val strokePx = max(1, (1.0f * dp).toInt())

        stripPopupWindowShadows(pw, root)

        val cells = ArrayList<Triple<ViewGroup, ImageView?, TextView>>(16)
        findActionCells(root, cells, 0)
        if (cells.size < 2) return

        val panelContainer = findMessagePanelContainer(root, cells)
        val panelSig = "msg_panel|$cardFill|$borderColor"
        if (panelContainer != null && panelContainer.getTag(TAG_KEY_CELL_SIG) != panelSig) {
            if (panelContainer !== root) {
                root.background = ColorDrawable(Color.TRANSPARENT)
                clearAncestorBackgrounds(panelContainer, root)
            }
            panelContainer.background = makeCardDrawable(cardFill, radiusPx, borderColor, strokePx)
            clearViewElevation(panelContainer)

            clearDarkInnerWrappers(panelContainer, cells)
            panelContainer.setTag(TAG_KEY_CELL_SIG, panelSig)
        }

        val cellIconSet = HashSet<ImageView>(cells.size)
        for ((_, iv, _) in cells) {
            if (iv != null) cellIconSet.add(iv)
        }
        stylePointerArrows(root, panelContainer, cellIconSet, cardFill, borderColor, dp)

        val iconSizePx = (21f * dp).toInt()
        for ((cellGroup, iconView, labelTv) in cells) {
            val label = labelTv.text?.toString()?.trim().orEmpty()
            if (label.isEmpty()) continue
            val spec = resolveActionIcon(label)
            val tint = if (spec.isDanger) dangerColor else inkColor
            val cellSig = "msg_cell|$label|$tint|${scheme.isDark}"
            if (cellGroup.getTag(TAG_KEY_CELL_SIG) == cellSig) continue

            if (iconView != null) {
                iconView.imageTintList = null
                iconView.clearColorFilter()
                setWeImageIconColor(iconView, tint)
                val dlDrawable = DotLineIcons.createDrawable(spec.glyph, iconSizePx, tint, strokeScale = 0.96f)
                iconView.setImageDrawable(dlDrawable)
                iconView.scaleType = ImageView.ScaleType.FIT_CENTER
            }

            labelTv.setTextColor(tint)
            labelTv.includeFontPadding = false
            DxFontManager.applyToViewTree(labelTv)

            cellGroup.background = makeRippleDrawable(rippleColor, 10f * dp)
            cellGroup.setTag(TAG_KEY_CELL_SIG, cellSig)
        }

        if (allowAnimate && panelContainer != null) {
            playPopupEntranceOnce(panelContainer, dp)
        }
    }

    private fun findActionCells(
        v: View,
        out: MutableList<Triple<ViewGroup, ImageView?, TextView>>,
        depth: Int
    ) {
        if (depth > 8 || v.visibility != View.VISIBLE) return
        if (v is ViewGroup) {
            var directTv: TextView? = null
            var directIv: ImageView? = null
            var tvCount = 0
            var ivCount = 0
            fun scanSmall(node: View, d: Int) {
                if (d > 2 || node.visibility != View.VISIBLE) return
                when (node) {
                    is TextView -> {
                        val txt = node.text?.toString()?.trim().orEmpty()
                        if (txt.isNotEmpty() && txt.length <= 10) {
                            tvCount++
                            if (directTv == null) directTv = node
                        }
                    }
                    is ImageView -> {
                        ivCount++
                        if (directIv == null) directIv = node
                    }
                    is ViewGroup -> {
                        for (i in 0 until node.childCount) {
                            val ch = node.getChildAt(i) ?: continue
                            scanSmall(ch, d + 1)
                        }
                    }
                }
            }
            if (v.childCount in 1..4) {
                scanSmall(v, 0)
            }
            if (tvCount == 1 && ivCount <= 1 && directTv != null) {
                val txt = directTv!!.text?.toString()?.trim().orEmpty()
                if (txt.isNotEmpty() && (directIv != null || txt in CHAT_MSG_KEYWORDS)) {
                    out.add(Triple(v, directIv, directTv!!))
                    return
                }
            }
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                findActionCells(c, out, depth + 1)
            }
        }
    }

    private fun findMessagePanelContainer(
        root: View,
        cells: List<Triple<ViewGroup, ImageView?, TextView>>
    ): View? {
        if (cells.isEmpty()) return root

        val pathA = ArrayList<View>(10)
        var cur: View? = cells.first().first
        while (cur != null) {
            pathA.add(cur)
            if (cur === root) break
            cur = cur.parent as? View
        }
        val setA = HashSet(pathA)
        var lca: View? = cells.last().first
        while (lca != null && lca !in setA) {
            lca = lca.parent as? View
        }
        if (lca == null) return root

        var best: View = lca
        var walk: View? = lca
        while (walk != null && walk !== root) {
            if (walk.background != null && walk.background !is ColorDrawable) {
                best = walk
                break
            }
            val bgColor = (walk.background as? ColorDrawable)?.color ?: Color.TRANSPARENT
            if (Color.alpha(bgColor) > 40) {
                best = walk
                break
            }
            walk = walk.parent as? View
        }
        return best
    }

    private fun clearDarkInnerWrappers(
        panelContainer: View,
        cells: List<Triple<ViewGroup, ImageView?, TextView>>
    ) {
        val cellSet = HashSet<View>(cells.size)
        for ((cg, _, _) in cells) cellSet.add(cg)

        fun walk(node: View, depth: Int) {
            if (depth > 5 || node in cellSet) return
            if (node !== panelContainer) {
                val bg = node.background
                if (bg != null && bg !is ColorDrawable) {
                    node.background = null
                } else if (bg is ColorDrawable && Color.alpha(bg.color) > 10) {
                    node.background = ColorDrawable(Color.TRANSPARENT)
                }
            }
            if (node is ViewGroup) {
                for (i in 0 until node.childCount) {
                    val c = node.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            }
        }
        walk(panelContainer, 0)
    }

    private fun stylePointerArrows(
        root: View,
        panelContainer: View?,
        cellIcons: Set<ImageView>,
        fillColor: Int,
        borderColor: Int,
        dp: Float
    ) {
        val panelLoc = IntArray(2)
        val hasPanelPos = panelContainer != null && panelContainer.height > 0
        if (hasPanelPos) {
            panelContainer!!.getLocationInWindow(panelLoc)
        }
        val panelMidY = if (hasPanelPos) panelLoc[1] + panelContainer!!.height / 2 else 0

        fun walk(v: View, depth: Int) {
            if (depth > 5 || v === panelContainer) return
            if (v is ImageView && v !in cellIcons && v.visibility == View.VISIBLE) {
                val maxW = (32f * dp).toInt()
                val maxH = (20f * dp).toInt()
                val w = if (v.width > 0) v.width else v.layoutParams?.width ?: 0
                val h = if (v.height > 0) v.height else v.layoutParams?.height ?: 0
                if (w in 1..maxW && h in 1..maxH) {
                    val arrowLoc = IntArray(2)
                    v.getLocationInWindow(arrowLoc)

                    val isVerticallyOutsidePanel = if (hasPanelPos && arrowLoc[1] > 0) {
                        val panelTop = panelLoc[1]
                        val panelBot = panelTop + panelContainer!!.height
                        (arrowLoc[1] + h <= panelTop + (6f * dp).toInt()) || (arrowLoc[1] >= panelBot - (6f * dp).toInt())
                    } else {
                        false
                    }
                    if (!isVerticallyOutsidePanel) return
                    val pointUp = arrowLoc[1] < panelMidY
                    val arrowSig = "arrow|$fillColor|$borderColor|$pointUp"
                    if (v.getTag(TAG_KEY_CELL_SIG) != arrowSig) {
                        v.imageTintList = null
                        v.clearColorFilter()
                        setWeImageIconColor(v, Color.TRANSPARENT)
                        v.outlineProvider = null
                        clearViewElevation(v)
                        v.translationY = if (pointUp) 1.0f * dp else -1.0f * dp
                        v.setImageDrawable(DotLinePointerArrowDrawable(fillColor, borderColor, pointUp, dp))
                        v.setTag(TAG_KEY_CELL_SIG, arrowSig)
                    }
                }
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    walk(c, depth + 1)
                }
            }
        }
        walk(root, 0)
    }

    private fun findFirstListView(v: View, depth: Int): ListView? {
        if (depth > 5) return null
        if (v is ListView) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i) ?: continue
                findFirstListView(c, depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun clearViewElevation(v: View) {
        if (v.elevation != 0f) v.elevation = 0f
        if (v.translationZ != 0f) v.translationZ = 0f
        if (v.stateListAnimator != null) v.stateListAnimator = null
        if (v.javaClass.name.contains("CardView")) {
            try {
                v.javaClass.getMethod("setCardElevation", Float::class.javaPrimitiveType).invoke(v, 0f)
            } catch (_: Throwable) {
            }
        }
    }

    private fun stripPopupWindowShadows(pw: PopupWindow, contentRoot: View) {
        try {
            if (pw.elevation != 0f) pw.elevation = 0f
            if (pw.background !is ColorDrawable || (pw.background as? ColorDrawable)?.color != Color.TRANSPARENT) {
                pw.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            }
        } catch (_: Throwable) {
        }
        clearViewElevation(contentRoot)
        var p = contentRoot.parent as? View
        var guard = 0
        while (p != null && guard++ < 6) {
            clearViewElevation(p)
            p.outlineProvider = null
            if (p.background != null && (p.background !is ColorDrawable || (p.background as ColorDrawable).color != Color.TRANSPARENT)) {
                p.background = ColorDrawable(Color.TRANSPARENT)
            }
            p = p.parent as? View
        }
    }

    private fun clearAncestorBackgrounds(target: View, stopAt: View) {
        var cur = target.parent as? View
        while (cur != null) {
            clearViewElevation(cur)
            if (cur.background != null) {
                cur.background = ColorDrawable(Color.TRANSPARENT)
            }
            if (cur === stopAt) break
            cur = cur.parent as? View
        }
    }

    private fun setWeImageIconColor(iv: ImageView, color: Int) {
        val cls = iv.javaClass
        val name = cls.name
        if (!name.contains("WeImageView")) return
        val cached = weIconColorMethodCache.computeIfAbsent(cls) { c ->
            try {
                c.getMethod("setIconColor", Int::class.javaPrimitiveType)
            } catch (_: Throwable) {
                noMethodSentinel
            }
        }
        if (cached != null && cached !== noMethodSentinel) {
            try {
                cached.invoke(iv, color)
            } catch (_: Throwable) {
            }
        }
    }

    private fun playPopupEntranceOnce(target: View, dp: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        val last = target.getTag(TAG_KEY_ANIM_SHOWN) as? Long ?: 0L
        if (now - last < 240L) return
        target.setTag(TAG_KEY_ANIM_SHOWN, now)
        target.animate().cancel()
        target.alpha = 0f
        target.scaleX = 0.93f
        target.scaleY = 0.93f
        target.translationY = -4f * dp
        target.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationY(0f)
            .setDuration(165L)
            .setInterpolator(PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f))
            .start()
    }

    private fun makeCardDrawable(fill: Int, radiusPx: Float, strokeColor: Int, strokePx: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(fill)
            setStroke(strokePx, strokeColor)
        }

    private fun makeRippleDrawable(rippleColor: Int, radiusPx: Float): Drawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(rippleColor), null, mask)
    }

    private fun roundedOutline(radiusPx: Float): ViewOutlineProvider =
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }

    private fun withAlpha(color: Int, alpha: Int): Int =
        ((alpha and 0xFF) shl 24) or (color and 0x00FFFFFF)

    private class InsetDashedDividerDrawable(
        color: Int,
        dp: Float,
        private val insetPx: Int
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.color = color
            strokeWidth = max(1f, 0.75f * dp)
            pathEffect = DashPathEffect(floatArrayOf(2.6f * dp, 2.6f * dp), 0f)
        }
        private val path = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val y = b.exactCenterY()
            val l = (b.left + insetPx).toFloat()
            val r = (b.right - insetPx).toFloat()
            if (r <= l) return
            path.reset()
            path.moveTo(l, y)
            path.lineTo(r, y)
            canvas.drawPath(path, paint)
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(cf: ColorFilter?) {
            paint.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class DotLinePointerArrowDrawable(
        fillColor: Int,
        borderColor: Int,
        private val pointUp: Boolean,
        dp: Float
    ) : Drawable() {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = fillColor
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = borderColor
            strokeWidth = max(1f, 1.0f * dp)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPath = Path()
        private val edgePath = Path()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            val l = b.left.toFloat()
            val r = b.right.toFloat()
            val t = b.top.toFloat()
            val bt = b.bottom.toFloat()
            val cx = (l + r) * 0.5f

            fillPath.reset()
            edgePath.reset()
            if (pointUp) {
                fillPath.moveTo(l, bt)
                fillPath.lineTo(cx, t)
                fillPath.lineTo(r, bt)
                fillPath.close()

                edgePath.moveTo(l, bt)
                edgePath.lineTo(cx, t)
                edgePath.lineTo(r, bt)
            } else {
                fillPath.moveTo(l, t)
                fillPath.lineTo(cx, bt)
                fillPath.lineTo(r, t)
                fillPath.close()

                edgePath.moveTo(l, t)
                edgePath.lineTo(cx, bt)
                edgePath.lineTo(r, t)
            }
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(edgePath, strokePaint)
        }

        override fun setAlpha(alpha: Int) {
            fillPaint.alpha = alpha
            strokePaint.alpha = alpha
        }

        override fun setColorFilter(cf: ColorFilter?) {
            fillPaint.colorFilter = cf
            strokePaint.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
