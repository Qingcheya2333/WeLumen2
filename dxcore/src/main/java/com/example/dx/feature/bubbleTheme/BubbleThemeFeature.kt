package com.example.dx.feature.bubbleTheme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.NinePatchDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.util.DisplayMetrics
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.feature.BaseDxFeature
import com.example.dx.feature.FeatureContext
import com.example.dx.infra.ChatVisualEffectsEngine
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxLog
import com.example.dx.infra.DxThemePackEngine
import com.example.dx.infra.FeatureState
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger

class BubbleThemeFeature : BaseDxFeature() {
    override val key = "bubble_theme"
    override val displayName = "消息气泡美化"
    override val description = "替换聊天文本/引用/语音/通话消息气泡（默认内置透明 .9.png，支持 sdcard 自定义热替换）"

    companion object {
        private const val TAG = "BubbleTheme"
        private const val TAG_KEY_ORIG_BUBBLE = 0x5A584A42
        private const val TAG_KEY_APPLIED_SIDE = 0x5A584A53
        private const val TAG_KEY_VOICE_BUBBLE_IS_SEND = 0x5A585642
        private const val TAG_KEY_VOICE_LAYOUT_LISTENER = 0x5A58564C
        private const val TAG_KEY_VOICE_GUARD_GEN = 0x5A585647
        private const val TAG_KEY_VOICE_LINKED_TARGET = 0x5A585654
        private const val TAG_KEY_VOICE_ROW_RETRY_GEN = 0x5A585652
        private const val VOICE_ROLE_AUDIO = 1
        private const val VOICE_ROLE_TRANSCRIPT = 2
        private const val TAG_KEY_RP_ALPHA = 0x5A585254
        private const val TAG_KEY_RP_PROTECTED = 0x5A585251
        private const val TAG_KEY_RP_FALLBACK_BG = 0x5A585246
        private const val TAG_KEY_RP_GUARD_GEN = 0x5A585247
        private const val TAG_KEY_GLOBAL_BG_ORIG = 0x5A584247
        private const val TAG_KEY_GLOBAL_BG_ORIG_TEXT = 0x5A584254

        private const val RED_PACKET_FROSTED_BG_ALPHA = 172

        internal const val RED_PACKET_WATERMARK_MAX_ALPHA = 42

        private val DATA_DEX_RP_OBF_CLASS_SUFFIXES = setOf(
            "viewitems.e4",
            "viewitems.i4",
            "viewitems.kd",
            "viewitems.md"
        )

        private const val TAG_KEY_THEME_TEXT_COLOR = 0x5A585443

        private const val ASSET_DEFAULT_FROM = "bubbles/default_from.9.png"
        private const val ASSET_DEFAULT_TO = "bubbles/default_to.9.png"

        private val RED_PACKET_AND_TRANSFER_MSG_TYPES = setOf(
            419430449,
            436207665,
            452984881,
            469762097,
            486539313,
            503316529,
            520093745,
            536870961
        )

        internal val PURE_TEXT_APPMSG_TYPES = setOf(
            822083633,
            1107296305,
            1040187441,
            16777265
        )

        private val STRETCH_FLEXIBLE_APPMSG_TYPES = setOf(
            1090519089
        )

        private val VOICE_ACTION_LABELS = setOf(
            "转文字", "语音转文字", "收起", "翻译", "转换中", "正在转换", "转文字中",
            "已转文字", "取消", "重试", "重新转换", "重转", "原音", "倍速",
            "1.5x", "2x", "2.0x", "1.5倍", "2倍", "展开", "停止", "播放", "暂停",
            "convert to text", "collapse", "retry", "cancel", "translating"
        )

        private val VOICE_AUDIO_BUBBLE_ENTRY_HINTS = listOf(
            "chatting_voice_play_anim_tv",
            "chatting_voice_anim",
            "voice_anim_tv",
            "chatting_voice_play_content",
            "chatting_voice_content",
            "voice_play_anim",
            "voice_bubble"
        )

        private val VOICE_TRANSCRIPT_ENTRY_HINTS = listOf(
            "chatting_voice_play_transform_text_view",
            "voice_transform_text",
            "voice_trans_text"
        )

        private val VOICE_EXCLUDED_ENTRY_HINTS = listOf(
            "avatar", "chatting_time", "time_tv", "chatting_user", "nick",
            "checkbox", "check_box", "mask",
            "state_iv", "voice_state", "unread", "red_dot", "dot_iv", "dot_view",
            "loading", "progress", "uploading",
            "voice_second", "voice_length", "voice_time",
            "trans_btn", "transform_btn", "transform_tip",
            "voice_action", "voice_speed", "play_speed", "collapse_btn", "cancel_btn"
        )

        private val RED_PACKET_CARD_LABELS = setOf(
            "转账", "微信转账", "微信红包", "红包", "企业微信红包", "专属红包", "拜年红包",
            "微信群收款", "群收款", "transfer", "wechat transfer", "wechat red packet", "red packet"
        )

        private val RED_PACKET_CLAIMED_MARKERS = listOf(
            "已被接收", "已收款", "已领取", "已被领完", "已退还", "已过期", "已撤回",
            "received", "refunded", "expired"
        )

        private val SKIPPED_MSG_TYPES = setOf(
            3,
            37,
            40,
            42,
            43,
            47,
            48,
            62,
            66,
            10000,
            10002,
            268445456,
            285222674
        ) + RED_PACKET_AND_TRANSFER_MSG_TYPES

        internal data class RedPacketSkinTokens(
            val bgColor: Int? = null,
            val openedBgColor: Int? = null,
            val borderColor: Int? = null,
            val watermarkIconKey: String = ""
        ) {
            fun hasAnyToken(): Boolean =
                bgColor != null || openedBgColor != null || borderColor != null || watermarkIconKey.isNotBlank()
        }

        internal fun resolveRedPacketSkinTokens(config: DxConfig?): RedPacketSkinTokens {
            if (config == null) return RedPacketSkinTokens()
            fun parseOptHex(raw: String): Int? =
                raw.trim().takeIf { it.isNotEmpty() }?.let {
                    runCatching { DxThemePackEngine.parseAndValidateColorHex(it) }.getOrNull()
                }
            return RedPacketSkinTokens(
                bgColor = parseOptHex(config.getRedPacketBgHex()),
                openedBgColor = parseOptHex(config.getRedPacketOpenedBgHex()),
                borderColor = parseOptHex(config.getRedPacketBorderHex()),
                watermarkIconKey = config.getRedPacketWatermarkIconKey().trim()
            )
        }

        internal fun resolveEffectiveChatTextColor(config: DxConfig, isSend: Boolean): Int? {
            if (isSend) {
                if (config.isChatTextColorSelfEnabled()) {
                    val userColor = config.getChatTextColorSelf()
                    if (userColor != 0) return userColor
                }
                val themeDefault = config.getThemeDefaultChatTextColorSelf()
                return if (themeDefault != 0) ((themeDefault and 0x00FFFFFF) or (0xFF shl 24)) else null
            } else {
                if (config.isChatTextColorOtherEnabled()) {
                    val userColor = config.getChatTextColorOther()
                    if (userColor != 0) return userColor
                }
                val themeDefault = config.getThemeDefaultChatTextColorOther()
                return if (themeDefault != 0) ((themeDefault and 0x00FFFFFF) or (0xFF shl 24)) else null
            }
        }

        internal fun densityBucketLabel(dpi: Int): String = when {
            dpi >= DisplayMetrics.DENSITY_XXXHIGH -> "xxxhdpi(${dpi}dpi)"
            dpi >= DisplayMetrics.DENSITY_XXHIGH -> "xxhdpi(${dpi}dpi)"
            dpi >= DisplayMetrics.DENSITY_XHIGH -> "xhdpi(${dpi}dpi)"
            dpi >= DisplayMetrics.DENSITY_HIGH -> "hdpi(${dpi}dpi)"
            else -> "mdpi(${dpi}dpi)"
        }

        private class RedPacketProtectedDrawable(
            val wrapped: Drawable?,
            @Volatile var isClaimed: Boolean,
            @Volatile var frostedTranslucent: Boolean,
            private val density: Float,
            @Volatile var skinTokens: RedPacketSkinTokens = RedPacketSkinTokens()
        ) : Drawable(), Drawable.Callback {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val watermarkPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            private val rectF = RectF()
            private val wmSrcRect = Rect()
            private val wmDstRectF = RectF()

            fun attachCallback() {
                wrapped?.callback = this
            }

            fun detachCallback() {
                if (wrapped != null && wrapped.callback === this) {
                    wrapped.callback = null
                }
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                val tokens = skinTokens
                val customFill = if (isClaimed) tokens.openedBgColor else tokens.bgColor
                val r = 8f * density
                val nativeDrawable = wrapped

                if (customFill != null) {

                    rectF.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
                    val srcAlpha = Color.alpha(customFill).coerceAtLeast(1)
                    val effAlpha = if (frostedTranslucent) {
                        ((srcAlpha * RED_PACKET_FROSTED_BG_ALPHA) / 255).coerceIn(96, RED_PACKET_FROSTED_BG_ALPHA)
                    } else {
                        srcAlpha
                    }
                    fillPaint.color = (effAlpha shl 24) or (customFill and 0x00FFFFFF)
                    canvas.drawRoundRect(rectF, r, r, fillPaint)
                    drawFooterDivider(canvas, b, frostedTranslucent)
                } else if (nativeDrawable != null) {
                    nativeDrawable.bounds = b
                    if (!frostedTranslucent) {
                        nativeDrawable.draw(canvas)
                    } else {
                        val save = canvas.saveLayerAlpha(
                            b.left.toFloat(),
                            b.top.toFloat(),
                            b.right.toFloat(),
                            b.bottom.toFloat(),
                            RED_PACKET_FROSTED_BG_ALPHA
                        )
                        nativeDrawable.draw(canvas)
                        canvas.restoreToCount(save)
                    }
                } else {

                    rectF.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
                    val baseRgb = if (isClaimed) 0x00F5BC7D else 0x00FA9D3B
                    val bgAlpha = if (frostedTranslucent) RED_PACKET_FROSTED_BG_ALPHA else 0xFF
                    fillPaint.color = (bgAlpha shl 24) or baseRgb
                    canvas.drawRoundRect(rectF, r, r, fillPaint)
                    drawFooterDivider(canvas, b, frostedTranslucent)
                }

                if (tokens.watermarkIconKey.isNotBlank() && b.width() >= (72f * density) && b.height() >= (44f * density)) {
                    val wmTint = tokens.borderColor ?: Color.WHITE
                    val bmp = DxHostBaseSdk.resolveIcon(tokens.watermarkIconKey, 96, wmTint)
                    if (bmp != null && !bmp.isRecycled) {
                        val wmSize = (b.height() * 0.42f).coerceIn(22f * density, 40f * density)
                        val padRight = 10f * density
                        val padBottom = 8f * density
                        wmSrcRect.set(0, 0, bmp.width, bmp.height)
                        wmDstRectF.set(
                            b.right - padRight - wmSize,
                            b.bottom - padBottom - wmSize,
                            b.right - padRight,
                            b.bottom - padBottom
                        )
                        watermarkPaint.alpha = RED_PACKET_WATERMARK_MAX_ALPHA.coerceAtMost(42)
                        canvas.drawBitmap(bmp, wmSrcRect, wmDstRectF, watermarkPaint)
                    }
                }

                val borderColor = tokens.borderColor ?: if (frostedTranslucent) {
                    if (nativeDrawable != null) 0x4DFFFFFF else 0x55FFFFFF
                } else {
                    null
                }
                if (borderColor != null) {
                    val inset = 0.75f * density
                    rectF.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
                    strokePaint.strokeWidth = 1f * density
                    strokePaint.color = borderColor
                    val br = if (nativeDrawable != null && customFill == null) 6f * density else r
                    canvas.drawRoundRect(rectF, br, br, strokePaint)
                }
            }

            private fun drawFooterDivider(canvas: Canvas, b: Rect, translucent: Boolean) {
                if (b.height() > (48f * density).toInt()) {
                    val divY = b.bottom - (26f * density)
                    strokePaint.strokeWidth = (0.75f * density).coerceAtLeast(1f)
                    strokePaint.color = if (translucent) 0x38FFFFFF else 0x2EFFFFFF
                    canvas.drawLine(b.left + 12f * density, divY, b.right - 12f * density, divY, strokePaint)
                }
            }

            override fun onBoundsChange(bounds: Rect) {
                super.onBoundsChange(bounds)
                wrapped?.bounds = bounds
            }

            override fun isStateful(): Boolean = wrapped?.isStateful == true

            override fun onStateChange(state: IntArray): Boolean {
                val changed = wrapped?.setState(state) == true
                if (changed) invalidateSelf()
                return changed
            }

            override fun onLevelChange(level: Int): Boolean {
                val changed = wrapped?.setLevel(level) == true
                if (changed) invalidateSelf()
                return changed
            }

            override fun getPadding(padding: Rect): Boolean = wrapped?.getPadding(padding) == true
            override fun getIntrinsicWidth(): Int = wrapped?.intrinsicWidth ?: -1
            override fun getIntrinsicHeight(): Int = wrapped?.intrinsicHeight ?: -1
            override fun getMinimumWidth(): Int = wrapped?.minimumWidth ?: 0
            override fun getMinimumHeight(): Int = wrapped?.minimumHeight ?: 0
            override fun setAlpha(alpha: Int) {
                wrapped?.alpha = alpha
            }

            override fun getAlpha(): Int = wrapped?.alpha ?: 255
            override fun setColorFilter(colorFilter: ColorFilter?) {
                wrapped?.colorFilter = colorFilter
                fillPaint.colorFilter = colorFilter
                strokePaint.colorFilter = colorFilter
            }

            override fun jumpToCurrentState() {
                wrapped?.jumpToCurrentState()
            }

            @Deprecated("Deprecated in Android API")
            override fun getOpacity(): Int =
                if (frostedTranslucent || wrapped == null) PixelFormat.TRANSLUCENT else wrapped.opacity

            override fun invalidateDrawable(who: Drawable) {
                invalidateSelf()
            }

            override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                scheduleSelf(what, `when`)
            }

            override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                unscheduleSelf(what)
            }
        }

        internal class DxVoiceBubbleDrawable(
            val inner: Drawable,
            val sideTag: Int,
            val packGeneration: Int
        ) : Drawable(), Drawable.Callback {
            fun attachCallback() {
                inner.callback = this
            }

            fun detachCallback() {
                if (inner.callback === this) {
                    inner.callback = null
                }
            }

            override fun draw(canvas: Canvas) {
                val b = bounds
                if (b.isEmpty) return
                inner.bounds = b
                inner.draw(canvas)
            }

            override fun onBoundsChange(bounds: Rect) {
                super.onBoundsChange(bounds)
                inner.bounds = bounds
            }

            override fun isStateful(): Boolean = inner.isStateful

            override fun onStateChange(state: IntArray): Boolean {
                val changed = inner.setState(state)
                if (changed) invalidateSelf()
                return changed
            }

            override fun onLevelChange(level: Int): Boolean {
                val changed = inner.setLevel(level)
                if (changed) invalidateSelf()
                return changed
            }

            override fun getPadding(padding: Rect): Boolean = inner.getPadding(padding)
            override fun getIntrinsicWidth(): Int = inner.intrinsicWidth
            override fun getIntrinsicHeight(): Int = inner.intrinsicHeight
            override fun getMinimumWidth(): Int = inner.minimumWidth
            override fun getMinimumHeight(): Int = inner.minimumHeight

            override fun setAlpha(alpha: Int) {
                inner.alpha = alpha
            }

            override fun getAlpha(): Int = inner.alpha

            override fun setColorFilter(colorFilter: ColorFilter?) {
                inner.colorFilter = colorFilter
            }

            override fun jumpToCurrentState() {
                inner.jumpToCurrentState()
            }

            @Deprecated("Deprecated in Android API")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

            override fun invalidateDrawable(who: Drawable) {
                invalidateSelf()
            }

            override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
                scheduleSelf(what, `when`)
            }

            override fun unscheduleDrawable(who: Drawable, what: Runnable) {
                unscheduleSelf(what)
            }
        }

        internal data class VoiceBubbleTag(
            val isSend: Boolean,
            val generation: Int,
            val isAudioBubble: Boolean
        )

        private data class VoiceTarget(
            val view: View,
            val isAudioBubble: Boolean
        )

        private data class VoiceBubbleResolution(
            val targets: List<VoiceTarget>,
            val animViews: List<View>
        )

        private data class OrigBubbleState(
            val drawable: Drawable?,
            val padLeft: Int,
            val padTop: Int,
            val padRight: Int,
            val padBottom: Int
        )

        data class BubblePack(
            val fromBubble: NinePatchCodec.DecodedBubble,
            val toBubble: NinePatchCodec.DecodedBubble,
            val fromSource: String,
            val toSource: String,
            val fromBubbleDark: NinePatchCodec.DecodedBubble? = null,
            val fromBubbleLight: NinePatchCodec.DecodedBubble? = null,
            val toBubbleDark: NinePatchCodec.DecodedBubble? = null,
            val toBubbleLight: NinePatchCodec.DecodedBubble? = null,
            val hasDualAppearance: Boolean = false
        ) {
            fun resolveForSide(isSend: Boolean, isDark: Boolean = DxHostBaseSdk.isEffectiveDarkMode()): NinePatchCodec.DecodedBubble =
                if (isSend) {
                    if (isDark) (toBubbleDark ?: toBubble) else (toBubbleLight ?: toBubble)
                } else {
                    if (isDark) (fromBubbleDark ?: fromBubble) else (fromBubbleLight ?: fromBubble)
                }

            fun summary(): String {
                val dual = if (hasDualAppearance) " [深浅双外观]" else ""
                return "接收: $fromSource | 发送: $toSource$dual"
            }
        }

        @Volatile
        internal var isFeatureActive: Boolean = false
            private set

        @Volatile
        var currentPack: BubblePack? = null
            private set

        private val packGeneration = AtomicInteger(1)

        @Volatile
        private var lastAssetLoader: ModuleAssetLoader? = null

        @Volatile
        private var lastDataDir: File? = null

        @Volatile
        private var lastConfigRef: DxConfig? = null

        @Volatile
        private var lastAppliedDarkMode: Boolean? = null

        private val styledViews: MutableSet<View> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private val voiceAnimLinkViews: MutableSet<View> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private val styledRedPacketViews: MutableSet<View> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        private val styleLogCounter = AtomicInteger(0)
        private val missLogCounter = AtomicInteger(0)

        private val voiceBubbleLayoutListener = View.OnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (!isFeatureActive) return@OnLayoutChangeListener
            try {
                ensureVoiceBubbleDrawableIntact(v)
                val wasEmpty = (oldRight - oldLeft) <= 0 || (oldBottom - oldTop) <= 0
                val isEmpty = (right - left) <= 0 || (bottom - top) <= 0
                if (wasEmpty != isEmpty) {

                    val vRef = WeakReference(v)
                    v.post {
                        val view = vRef.get() ?: return@post
                        if (isFeatureActive && view.isAttachedToWindow) {
                            ensureVoiceBubbleDrawableIntact(view)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        @Volatile private var getTypeMethod: Method? = null
        @Volatile private var fieldType: Field? = null
        @Volatile private var getIsSendMethod: Method? = null
        @Volatile private var fieldIsSend: Field? = null
        @Volatile private var fieldContent: Field? = null
        @Volatile private var getContentMethod: Method? = null
        @Volatile private var getMainContainerMethod: Method? = null
        @Volatile private var clickAreaField: Field? = null
        @Volatile private var convertViewField: Field? = null
        @Volatile private var neatTextMethod: Method? = null
        private val baseChromeFieldCache = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<Field>>()

        fun bubblesDir(baseDir: File?): File? = baseDir?.let { File(it, "bubbles") }

        fun presetsDir(baseDir: File?): File? = bubblesDir(baseDir)?.let { File(it, "presets") }

        fun importBubbleFromUri(
            ctx: Context,
            uri: Uri,
            isSend: Boolean,
            dataDir: File? = lastDataDir,
            assetLoader: ModuleAssetLoader? = lastAssetLoader
        ): Pair<Boolean, String> {
            val targetBase = dataDir ?: lastDataDir ?: FeatureState.resolveBaseDir(ctx)
            val dir = bubblesDir(targetBase) ?: return false to "气泡目录不可用"
            try {
                if (!dir.exists()) dir.mkdirs()
                val rawName = try {
                    ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                } catch (_: Throwable) {
                    null
                } ?: uri.lastPathSegment?.substringAfterLast('/').orEmpty()
                val isNinePatchName = rawName.endsWith(".9.png", ignoreCase = true)
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return false to "无法读取所选图片"
                if (bytes.size < 32) return false to "所选图片文件无效"
                val decoded = NinePatchCodec.decodeBubbleBytes(bytes, mirrorHorizontally = false)
                    ?: return false to "图片解析失败，请选择有效的 .9.png 或 PNG/WebP 图片"

                val side = if (isSend) "to" else "from"
                val targetName = if (isNinePatchName || decoded.isRawNinePatch) "$side.9.png" else "$side.png"

                for (old in listOf(
                    "$side.9.png", "$side.png", "bubble_$side.9.png", "bubble_$side.png",
                    "default.9.png", "default.png", "bubble.9.png", "bubble.png"
                )) {
                    if (old != targetName) {
                        try { File(dir, old).delete() } catch (_: Throwable) {}
                    }
                }
                val outFile = File(dir, targetName)
                FileOutputStream(outFile).use { it.write(bytes) }
                reloadBubblePack(assetLoader ?: lastAssetLoader, targetBase)
                val sideLabel = if (isSend) "发送气泡" else "接收气泡"
                val kindLabel = if (decoded.isRawNinePatch) ".9.png" else "PNG"
                return true to "已导入$sideLabel（${decoded.bitmap.width}×${decoded.bitmap.height} $kindLabel）"
            } catch (t: Throwable) {
                DxLog.e(TAG, "Import bubble failed: ${t.message}", t)
                return false to "导入气泡失败：${t.message}"
            }
        }

        fun listBubblePresets(dataDir: File? = lastDataDir): List<String> {
            val pDir = presetsDir(dataDir ?: lastDataDir) ?: return emptyList()
            if (!pDir.isDirectory) return emptyList()
            return pDir.listFiles()
                ?.filter { it.isDirectory && (it.listFiles()?.isNotEmpty() == true) }
                ?.map { it.name }
                ?.sorted()
                ?: emptyList()
        }

        fun saveCurrentBubblePreset(name: String, dataDir: File? = lastDataDir): Pair<Boolean, String> {
            val clean = name.trim().replace(Regex("[^\\p{L}\\p{N}_\\- ]"), "_").take(28)
            if (clean.isBlank()) return false to "预设名称不能为空"
            val base = dataDir ?: lastDataDir ?: return false to "数据目录未初始化"
            val dir = bubblesDir(base) ?: return false to "气泡目录不可用"
            val pDir = File(presetsDir(base) ?: return false to "预设目录不可用", clean)
            return try {
                if (!pDir.exists()) pDir.mkdirs()
                pDir.listFiles()?.forEach { it.delete() }
                var copied = 0
                for (fn in listOf("from.9.png", "from.png", "to.9.png", "to.png", "default.9.png", "default.png")) {
                    val src = File(dir, fn)
                    if (src.isFile && src.length() > 32L) {
                        src.copyTo(File(pDir, fn), overwrite = true)
                        copied++
                    }
                }
                if (copied == 0) {

                    lastAssetLoader?.readAssetBytes(ASSET_DEFAULT_FROM)?.let {
                        File(pDir, "from.9.png").writeBytes(it)
                        copied++
                    }
                    lastAssetLoader?.readAssetBytes(ASSET_DEFAULT_TO)?.let {
                        File(pDir, "to.9.png").writeBytes(it)
                        copied++
                    }
                }
                if (copied > 0) true to "已保存气泡预设：$clean" else false to "当前没有可保存的气泡文件"
            } catch (t: Throwable) {
                false to "保存气泡预设失败：${t.message}"
            }
        }

        fun applyBubblePreset(
            name: String,
            dataDir: File? = lastDataDir,
            assetLoader: ModuleAssetLoader? = lastAssetLoader
        ): Pair<Boolean, String> {
            val base = dataDir ?: lastDataDir ?: return false to "数据目录未初始化"
            val dir = bubblesDir(base) ?: return false to "气泡目录不可用"
            val pDir = File(presetsDir(base) ?: return false to "预设目录不可用", name)
            if (!pDir.isDirectory) return false to "未找到气泡预设：$name"
            return try {
                if (!dir.exists()) dir.mkdirs()
                clearCustomBubbleFiles(dir)
                pDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.length() > 32L) {
                        f.copyTo(File(dir, f.name), overwrite = true)
                    }
                }
                val reloaded = reloadBubblePack(assetLoader ?: lastAssetLoader, base)
                if (reloaded != null) true to "已切换气泡预设：$name" else false to "加载气泡预设失败"
            } catch (t: Throwable) {
                false to "切换气泡预设失败：${t.message}"
            }
        }

        fun deleteBubblePreset(name: String, dataDir: File? = lastDataDir): Boolean {
            val pDir = File(presetsDir(dataDir ?: lastDataDir) ?: return false, name)
            return try {
                pDir.deleteRecursively()
            } catch (_: Throwable) {
                false
            }
        }

        fun resetToDefaultBubbles(
            dataDir: File? = lastDataDir,
            assetLoader: ModuleAssetLoader? = lastAssetLoader
        ): BubblePack? {
            val base = dataDir ?: lastDataDir
            bubblesDir(base)?.let { clearCustomBubbleFiles(it) }
            return reloadBubblePack(assetLoader ?: lastAssetLoader, base)
        }

        private fun clearCustomBubbleFiles(dir: File) {
            for (fn in listOf(
                "from.9.png", "from.png", "bubble_from.9.png", "bubble_from.png",
                "to.9.png", "to.png", "bubble_to.9.png", "bubble_to.png",
                "default.9.png", "default.png", "bubble.9.png", "bubble.png"
            )) {
                try { File(dir, fn).delete() } catch (_: Throwable) {}
            }
        }

        private fun decodeOptionalBubbleFile(path: String?, mirrorHorizontally: Boolean = false): NinePatchCodec.DecodedBubble? {
            if (path.isNullOrBlank()) return null
            val f = File(path)
            if (!f.isFile || !f.canRead() || f.length() <= 32L) return null
            return try {
                NinePatchCodec.decodeBubbleBytes(f.readBytes(), mirrorHorizontally = mirrorHorizontally)
            } catch (_: Throwable) {
                null
            }
        }

        fun reloadBubblePack(
            assetLoader: ModuleAssetLoader? = lastAssetLoader,
            dataDir: File? = lastDataDir
        ): BubblePack? {
            if (assetLoader != null) lastAssetLoader = assetLoader
            if (dataDir != null) lastDataDir = dataDir

            val dir = bubblesDir(lastDataDir)
            if (dir != null && !dir.exists()) {
                try {
                    dir.mkdirs()
                } catch (_: Throwable) {
                }
            }

            val mounted = DxHostBaseSdk.getMountedThemeAssets()
            val mountedFromDark = decodeOptionalBubbleFile(mounted?.incomingBubbleDarkPath, mirrorHorizontally = false)
                ?: decodeOptionalBubbleFile(mounted?.outgoingBubbleDarkPath, mirrorHorizontally = true)
            val mountedToDark = decodeOptionalBubbleFile(mounted?.outgoingBubbleDarkPath, mirrorHorizontally = false)
                ?: decodeOptionalBubbleFile(mounted?.incomingBubbleDarkPath, mirrorHorizontally = true)
            val mountedFromLight = decodeOptionalBubbleFile(mounted?.incomingBubbleLightPath, mirrorHorizontally = false)
                ?: decodeOptionalBubbleFile(mounted?.outgoingBubbleLightPath, mirrorHorizontally = true)
            val mountedToLight = decodeOptionalBubbleFile(mounted?.outgoingBubbleLightPath, mirrorHorizontally = false)
                ?: decodeOptionalBubbleFile(mounted?.incomingBubbleLightPath, mirrorHorizontally = true)
            val hasDualAppearance = (mountedFromDark != null || mountedToDark != null ||
                mountedFromLight != null || mountedToLight != null)

            val mountedFromSingle = decodeOptionalBubbleFile(mounted?.bubbleFromPath, mirrorHorizontally = false)
            val mountedToSingle = decodeOptionalBubbleFile(mounted?.bubbleToPath, mirrorHorizontally = false)

            val customFromFile = findFirstExisting(dir, listOf("from.9.png", "from.png", "bubble_from.9.png", "bubble_from.png"))
            val customToFile = findFirstExisting(dir, listOf("to.9.png", "to.png", "bubble_to.9.png", "bubble_to.png"))
            val customSharedFile = findFirstExisting(dir, listOf("default.9.png", "default.png", "bubble.9.png", "bubble.png"))

            val (fromDecoded, fromSrc) = when {
                mountedFromSingle != null -> mountedFromSingle to "主题包(${File(mounted!!.bubbleFromPath!!).name})"
                mountedToSingle != null -> {
                    decodeOptionalBubbleFile(mounted!!.bubbleToPath, mirrorHorizontally = true) to
                        "主题包镜像(${File(mounted.bubbleToPath!!).name})"
                }
                hasDualAppearance -> {
                    val primary = if (DxHostBaseSdk.isEffectiveDarkMode()) {
                        mountedFromDark ?: mountedFromLight
                    } else {
                        mountedFromLight ?: mountedFromDark
                    }
                    primary to "主题包双外观(.9.png)"
                }
                customFromFile != null -> {
                    NinePatchCodec.decodeBubbleBytes(customFromFile.readBytes(), mirrorHorizontally = false) to "自定义(${customFromFile.name})"
                }
                customToFile != null -> {
                    NinePatchCodec.decodeBubbleBytes(customToFile.readBytes(), mirrorHorizontally = true) to "自定义镜像(${customToFile.name})"
                }
                customSharedFile != null -> {
                    NinePatchCodec.decodeBubbleBytes(customSharedFile.readBytes(), mirrorHorizontally = false) to "自定义(${customSharedFile.name})"
                }
                else -> {
                    val bytes = lastAssetLoader?.readAssetBytes(ASSET_DEFAULT_FROM)
                    val decoded = bytes?.let { NinePatchCodec.decodeBubbleBytes(it, mirrorHorizontally = false) }
                    decoded to "内置默认(.9.png)"
                }
            }

            val (toDecoded, toSrc) = when {
                mountedToSingle != null -> mountedToSingle to "主题包(${File(mounted!!.bubbleToPath!!).name})"
                mountedFromSingle != null -> {
                    decodeOptionalBubbleFile(mounted!!.bubbleFromPath, mirrorHorizontally = true) to
                        "主题包镜像(${File(mounted.bubbleFromPath!!).name})"
                }
                hasDualAppearance -> {
                    val primary = if (DxHostBaseSdk.isEffectiveDarkMode()) {
                        mountedToDark ?: mountedToLight
                    } else {
                        mountedToLight ?: mountedToDark
                    }
                    primary to "主题包双外观(.9.png)"
                }
                customToFile != null -> {
                    NinePatchCodec.decodeBubbleBytes(customToFile.readBytes(), mirrorHorizontally = false) to "自定义(${customToFile.name})"
                }
                customFromFile != null -> {
                    NinePatchCodec.decodeBubbleBytes(customFromFile.readBytes(), mirrorHorizontally = true) to "自定义镜像(${customFromFile.name})"
                }
                customSharedFile != null -> {
                    NinePatchCodec.decodeBubbleBytes(customSharedFile.readBytes(), mirrorHorizontally = true) to "自定义镜像(${customSharedFile.name})"
                }
                else -> {
                    val bytes = lastAssetLoader?.readAssetBytes(ASSET_DEFAULT_TO)
                        ?: lastAssetLoader?.readAssetBytes(ASSET_DEFAULT_FROM)
                    val decoded = bytes?.let { NinePatchCodec.decodeBubbleBytes(it, mirrorHorizontally = true) }
                    decoded to "内置默认(.9.png)"
                }
            }

            if (fromDecoded == null || toDecoded == null) {
                DxLog.w(TAG, "Bubble pack unavailable (from=$fromSrc, to=$toSrc; APK may have been uninstalled or updated)")
                return currentPack
            }

            val pack = BubblePack(
                fromBubble = fromDecoded,
                toBubble = toDecoded,
                fromSource = fromSrc,
                toSource = toSrc,
                fromBubbleDark = mountedFromDark,
                fromBubbleLight = mountedFromLight,
                toBubbleDark = mountedToDark,
                toBubbleLight = mountedToLight,
                hasDualAppearance = hasDualAppearance
            )
            currentPack = pack
            lastAppliedDarkMode = DxHostBaseSdk.isEffectiveDarkMode()
            packGeneration.incrementAndGet()
            DxHostBaseSdk.recordBubbleDiagnostics(
                densityBucket = densityBucketLabel(fromDecoded.sourceDensityDpi),
                dualAppearance = hasDualAppearance
            )
            DxLog.i(
                TAG,
                "Loaded bubble pack: ${pack.summary()} | from=${fromDecoded.bitmap.width}x${fromDecoded.bitmap.height} " +
                    "pad=${fromDecoded.padding} dpi=${fromDecoded.sourceDensityDpi} transparent=${fromDecoded.isFullyTransparent}"
            )
            refreshLiveStyledViews(pack)
            return pack
        }

        fun refreshDualAppearanceIfNeeded() {
            val pack = currentPack ?: return
            if (!pack.hasDualAppearance) return
            val darkNow = DxHostBaseSdk.isEffectiveDarkMode()
            if (lastAppliedDarkMode != darkNow) {
                lastAppliedDarkMode = darkNow
                packGeneration.incrementAndGet()
                refreshLiveStyledViews(pack)
            }
        }

        private fun refreshLiveStyledViews(pack: BubblePack) {
            val snapshot = synchronized(styledViews) { styledViews.toList() }
            if (snapshot.isEmpty()) return
            val curGen = packGeneration.get()
            val isDark = DxHostBaseSdk.isEffectiveDarkMode()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                for (v in snapshot) {
                    try {
                        if (!v.isAttachedToWindow) continue
                        val side = (v.getTag(TAG_KEY_APPLIED_SIDE) as? Int) ?: continue
                        val bubble = pack.resolveForSide(isSend = (side == 2), isDark = isDark)
                        val voiceMeta = v.getTag(TAG_KEY_VOICE_BUBBLE_IS_SEND) as? VoiceBubbleTag
                        if (voiceMeta != null) {
                            val orig = (v.getTag(TAG_KEY_ORIG_BUBBLE) as? OrigBubbleState)
                                ?: OrigBubbleState(null, v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom)
                            applyVoiceBubbleDrawablePreservingSize(v, bubble, side, curGen, orig)
                            v.setTag(TAG_KEY_VOICE_BUBBLE_IS_SEND, voiceMeta.copy(generation = curGen))
                        } else {
                            v.background = bubble.newDrawable(v.resources)
                        }
                        v.invalidate()
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        fun refreshRedPacketCardStyle(transparent: Boolean) {
            val snapshot = synchronized(styledRedPacketViews) { styledRedPacketViews.toList() }
            if (snapshot.isEmpty()) return
            val skinTokens = resolveRedPacketSkinTokens(lastConfigRef)
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                for (v in snapshot) {
                    try {
                        if (!v.isAttachedToWindow) continue

                        if (v.getTag(TAG_KEY_RP_ALPHA) == true && v.alpha != 1f) {
                            v.alpha = 1f
                        }
                        val bg = v.background
                        if (bg is RedPacketProtectedDrawable) {
                            var changed = false
                            if (bg.frostedTranslucent != transparent) {
                                bg.frostedTranslucent = transparent
                                changed = true
                            }
                            if (bg.skinTokens != skinTokens) {
                                bg.skinTokens = skinTokens
                                changed = true
                            }
                            if (changed) {
                                bg.invalidateSelf()
                            }
                            v.invalidate()
                        }
                        if (v.getTag(TAG_KEY_RP_ALPHA) == true) {
                            val isClaimed = (v as? ViewGroup)?.let { isRedPacketCardClaimed(it, 0) } == true
                            protectRedPacketSubtreeBackgrounds(v, depth = 0, isClaimed = isClaimed, frostedTranslucent = transparent, skinTokens = skinTokens)
                            restoreRedPacketCardTextColors(v, depth = 0)
                        }
                    } catch (_: Throwable) {
                    }
                }
            }
        }

        fun refreshChatTextColors() {
            ChatVisualEffectsEngine.refreshChatTextColors()
        }

        private fun findFirstExisting(dir: File?, names: List<String>): File? {
            if (dir == null || !dir.isDirectory) return null
            for (n in names) {
                val f = File(dir, n)
                if (f.isFile && f.length() > 32L) return f
            }
            return null
        }

        internal fun shouldSkipMsgType(msgType: Int): Boolean = msgType in SKIPPED_MSG_TYPES

        internal fun isRedPacketOrTransferMsgType(msgType: Int): Boolean =
            msgType in RED_PACKET_AND_TRANSFER_MSG_TYPES

        internal fun isRedPacketCardLabelText(raw: String?): Boolean {
            val s = raw?.trim()?.lowercase() ?: return false
            return s.isNotEmpty() && s in RED_PACKET_CARD_LABELS
        }

        internal fun isRedPacketOrTransferContent(content: String?): Boolean {
            if (content.isNullOrBlank()) return false
            return content.contains("<wcpayinfo>", ignoreCase = true) ||
                content.contains("wxpay://c2cbizmessagehandler", ignoreCase = true) ||
                content.contains("<paysubtype>", ignoreCase = true) ||
                content.contains("<feedesc>", ignoreCase = true) ||
                content.contains("<c2cmsg>", ignoreCase = true) ||
                content.contains("<sendertitle>", ignoreCase = true) ||
                content.contains("<receivertitle>", ignoreCase = true) ||
                content.contains("<paymsgid>", ignoreCase = true) ||
                content.contains("<transferid>", ignoreCase = true) ||
                content.contains("<begintransfertime>", ignoreCase = true) ||
                content.contains("<invalidtime>", ignoreCase = true) ||
                content.contains("<sceneid>", ignoreCase = true) ||
                content.contains("<type>2000</type>", ignoreCase = true) ||
                content.contains("<type>2001</type>", ignoreCase = true) ||
                content.contains("<type>2002</type>", ignoreCase = true) ||
                content.contains("<type>2003</type>", ignoreCase = true)
        }

        internal fun isVoiceActionLabel(raw: String?): Boolean {
            val s = raw?.trim()?.lowercase() ?: return false
            if (s.isEmpty()) return false
            if (s in VOICE_ACTION_LABELS) return true
            if (s.length <= 6 && (s.startsWith("转文字") || s.startsWith("收起") || s.endsWith("倍速"))) {
                return true
            }
            return false
        }

        internal fun isNeatTextViewName(clsName: String): Boolean =
            clsName.contains("MMNeat7extView") || clsName.contains("NeatTextView")

        internal fun isNonBubbleView(v: View, allowAnimImageView: Boolean): Boolean {
            if (v is CompoundButton) return true
            if (v is Button) return true
            if (v is ProgressBar) return true
            if (v is EditText) return true
            val cn = v.javaClass.name
            if (allowAnimImageView && cn.contains("AnimImageView")) return false
            if (v is ImageView) return true
            if (cn.contains("CheckBox") ||
                cn.contains("ProgressBar") ||
                cn.contains("WeImageView") ||
                cn.contains("Avatar") ||
                cn.contains("MaskLayout") ||
                cn.contains("ChattingTime") ||
                cn.contains("RedDot") ||
                cn.contains("DotView")
            ) {
                return true
            }
            return false
        }

        internal fun looksLikeRichCardContainer(root: ViewGroup): Boolean {
            var visibleImageCount = 0
            var visibleTextCount = 0
            fun walk(vg: ViewGroup, depth: Int) {
                if (depth > 3) return
                for (i in 0 until vg.childCount) {
                    val c = vg.getChildAt(i) ?: continue
                    if (c.visibility != View.VISIBLE) continue
                    if (c is ImageView) {
                        visibleImageCount++
                    } else if (c is TextView && c !is CompoundButton && !c.text.isNullOrBlank()) {
                        visibleTextCount++
                    } else if (c is ViewGroup) {
                        walk(c, depth + 1)
                    }
                }
            }
            walk(root, 0)
            return visibleImageCount > 0 && visibleTextCount >= 2
        }

        internal fun applyRedPacketStyleIfApplicable(config: DxConfig, holder: Any?, msg: Any?): Boolean {
            if (holder == null || msg == null) return false
            val msgType = readMsgType(msg)
            if (msgType < 0) return false
            val convertView = readConvertView(holder)
            if (isRedPacketOrTransferMsg(msg, msgType, holder, convertView)) {
                restoreStaleBubblesInSubtree(convertView, emptySet())
                applyRedPacketCardStyle(config, holder, convertView)
                return true
            }
            restoreRedPacketStyleInSubtree(convertView)
            return false
        }

        internal fun isDataDexRedPacketHolderHint(holderClassName: String): Boolean {
            val lower = holderClassName.lowercase()
            return DATA_DEX_RP_OBF_CLASS_SUFFIXES.any { suffix ->
                lower.endsWith(".$suffix") || lower.contains(".$suffix$")
            }
        }

        internal fun isRedPacketOrTransferMsg(msg: Any, msgType: Int, holder: Any, convertView: View?): Boolean {
            if (isRedPacketOrTransferMsgType(msgType)) return true
            val hn = holder.javaClass.name
            if (hn.contains("LuckyMoney", ignoreCase = true) ||
                hn.contains("Remittance", ignoreCase = true) ||
                hn.contains("AppMsgC2C", ignoreCase = true) ||
                hn.contains("RedPacket", ignoreCase = true) ||
                hn.contains("C2CNewYear", ignoreCase = true)
            ) {
                return true
            }

            val isObfRpHint = isDataDexRedPacketHolderHint(hn)

            val eligibleForDeepProbe = ((msgType and 0xFF) == 49 && msgType !in PURE_TEXT_APPMSG_TYPES) ||
                (isObfRpHint && msgType != 1 && msgType !in PURE_TEXT_APPMSG_TYPES)
            if (eligibleForDeepProbe) {
                val content = readMsgContent(msg)
                if (isRedPacketOrTransferContent(content)) return true
                val cardProbe = readClickArea(holder) ?: invokeMainContainer(holder) ?: convertView
                if (cardProbe != null && hasRedPacketResourceIdHint(cardProbe)) {
                    return true
                }
                if (cardProbe is ViewGroup && containsRedPacketFooterLabel(cardProbe, 0)) {
                    return true
                }

                if (isObfRpHint && cardProbe is ViewGroup && looksLikeRichCardContainer(cardProbe)) {
                    return true
                }
            }
            return false
        }

        private fun hasRedPacketResourceIdHint(v: View): Boolean {
            val id = v.id
            if (id == View.NO_ID) return false
            return try {
                val name = v.resources.getResourceEntryName(id).lowercase()
                name.contains("remittance") ||
                    name.contains("lucky_money") ||
                    name.contains("red_packet") ||
                    name.contains("c2c_bg") ||
                    name.contains("c2c_content")
            } catch (_: Throwable) {
                false
            }
        }

        private fun containsRedPacketFooterLabel(root: ViewGroup, depth: Int): Boolean {
            if (depth > 5) return false
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i) ?: continue
                if (c.visibility != View.VISIBLE) continue
                if (c is TextView && c !is CompoundButton) {
                    val txt = c.text?.toString()?.trim()?.lowercase()
                    if (!txt.isNullOrEmpty() && txt in RED_PACKET_CARD_LABELS) {
                        return true
                    }
                } else if (isNeatTextViewName(c.javaClass.name)) {
                    val txt = readNeatOrTextViewText(c)?.trim()?.lowercase()
                    if (!txt.isNullOrEmpty() && txt in RED_PACKET_CARD_LABELS) {
                        return true
                    }
                } else if (c is ViewGroup && containsRedPacketFooterLabel(c, depth + 1)) {
                    return true
                }
            }
            return false
        }

        private fun isRedPacketCardClaimed(root: ViewGroup, depth: Int): Boolean {
            if (depth > 5) return false
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i) ?: continue
                if (c.visibility != View.VISIBLE) continue
                val txt = when {
                    c is TextView && c !is CompoundButton -> c.text?.toString()
                    isNeatTextViewName(c.javaClass.name) -> readNeatOrTextViewText(c)
                    else -> null
                }
                if (!txt.isNullOrBlank()) {
                    for (marker in RED_PACKET_CLAIMED_MARKERS) {
                        if (txt.contains(marker, ignoreCase = true)) return true
                    }
                }
                if (c is ViewGroup && isRedPacketCardClaimed(c, depth + 1)) {
                    return true
                }
            }
            return false
        }

        private fun applyRedPacketCardStyle(config: DxConfig, holder: Any, convertView: View?) {
            lastConfigRef = config
            val cardRoot = findRedPacketCardContainer(holder, convertView) ?: return
            val transparent = config.isRedPacketTransparentEnabled()
            val skinTokens = resolveRedPacketSkinTokens(config)
            val isClaimed = (cardRoot as? ViewGroup)?.let { isRedPacketCardClaimed(it, 0) } == true

            if (convertView is ViewGroup) {
                clearStaleRedPacketAlphaExcept(convertView, cardRoot, 0)
            }
            if (cardRoot.alpha != 1f) {
                cardRoot.alpha = 1f
            }
            cardRoot.setTag(TAG_KEY_RP_ALPHA, true)
            styledRedPacketViews.add(cardRoot)

            val protectedCount = protectRedPacketSubtreeBackgrounds(
                v = cardRoot,
                depth = 0,
                isClaimed = isClaimed,
                frostedTranslucent = transparent,
                skinTokens = skinTokens
            )

            if (protectedCount == 0) {
                installFallbackRedPacketSurface(cardRoot, isClaimed, transparent, skinTokens)
            }
            restoreRedPacketCardTextColors(cardRoot, depth = 0)

            val nextGen = ((cardRoot.getTag(TAG_KEY_RP_GUARD_GEN) as? Int) ?: 0) + 1
            cardRoot.setTag(TAG_KEY_RP_GUARD_GEN, nextGen)
            val cardRef = WeakReference(cardRoot)
            val guardRun = Runnable {
                val v = cardRef.get() ?: return@Runnable
                if (!v.isAttachedToWindow) return@Runnable
                if (v.getTag(TAG_KEY_RP_ALPHA) != true) return@Runnable
                if (v.getTag(TAG_KEY_RP_GUARD_GEN) != nextGen) return@Runnable
                val wantTransparent = config.isRedPacketTransparentEnabled()
                val latestTokens = resolveRedPacketSkinTokens(config)
                if (v.alpha != 1f) v.alpha = 1f
                val claimedNow = (v as? ViewGroup)?.let { isRedPacketCardClaimed(it, 0) } == true
                val count = protectRedPacketSubtreeBackgrounds(
                    v = v,
                    depth = 0,
                    isClaimed = claimedNow,
                    frostedTranslucent = wantTransparent,
                    skinTokens = latestTokens
                )
                if (count == 0) {
                    installFallbackRedPacketSurface(v, claimedNow, wantTransparent, latestTokens)
                }
                restoreRedPacketCardTextColors(v, depth = 0)
            }
            cardRoot.post(guardRun)
            cardRoot.postDelayed(guardRun, 120L)
        }

        private fun findRedPacketCardContainer(holder: Any, convertView: View?): View? {
            val clickArea = readClickArea(holder)
            if (clickArea != null && clickArea !== convertView && clickArea.visibility == View.VISIBLE) {
                return clickArea
            }
            val mainView = invokeMainContainer(holder)
            if (mainView != null && mainView !== convertView && mainView.visibility == View.VISIBLE) {
                return mainView
            }
            if (convertView is ViewGroup) {
                val excluded = collectBaseHolderChromeViews(holder, convertView)
                return findLargestCardContainer(convertView, excluded, 0)
            }
            return null
        }

        private fun findLargestCardContainer(root: ViewGroup, excluded: Set<View>, depth: Int): View? {
            if (depth > 4) return null
            var best: View? = null
            var bestScore = -1
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i) ?: continue
                if (c.visibility != View.VISIBLE || c in excluded || isNonBubbleView(c, allowAnimImageView = false)) continue
                if (c is ViewGroup) {
                    var score = 0
                    if (c.background != null) score += 50
                    if (containsRedPacketFooterLabel(c, 0)) score += 60
                    if (score > bestScore && score >= 50) {
                        bestScore = score
                        best = c
                    }
                    if (bestScore < 100) {
                        val nested = findLargestCardContainer(c, excluded, depth + 1)
                        if (nested != null && best == null) {
                            best = nested
                        }
                    }
                }
            }
            return best
        }

        private fun protectRedPacketSubtreeBackgrounds(
            v: View,
            depth: Int,
            isClaimed: Boolean,
            frostedTranslucent: Boolean,
            skinTokens: RedPacketSkinTokens = RedPacketSkinTokens()
        ): Int {
            if (depth > 6 || v.visibility != View.VISIBLE) return 0
            var count = 0
            val eligibleForBg = (depth == 0) ||
                (v is ViewGroup) ||
                (v is TextView && v.text.isNullOrEmpty() && v.background != null) ||
                (v !is TextView && !isNonBubbleView(v, allowAnimImageView = false) && v.background != null)
            if (eligibleForBg && protectRedPacketBackground(v, isClaimed, frostedTranslucent, skinTokens)) {
                count++
            }
            if (v is ViewGroup && depth < 6) {
                for (i in 0 until v.childCount) {
                    val c = v.getChildAt(i) ?: continue
                    count += protectRedPacketSubtreeBackgrounds(c, depth + 1, isClaimed, frostedTranslucent, skinTokens)
                }
            }
            return count
        }

        private fun protectRedPacketBackground(
            v: View,
            isClaimed: Boolean,
            frostedTranslucent: Boolean,
            skinTokens: RedPacketSkinTokens = RedPacketSkinTokens()
        ): Boolean {
            val bg = v.background ?: return false
            if (bg is RedPacketProtectedDrawable) {
                var changed = false
                if (bg.frostedTranslucent != frostedTranslucent) {
                    bg.frostedTranslucent = frostedTranslucent
                    changed = true
                }
                if (bg.isClaimed != isClaimed) {
                    bg.isClaimed = isClaimed
                    changed = true
                }
                if (bg.skinTokens != skinTokens) {
                    bg.skinTokens = skinTokens
                    changed = true
                }
                if (changed) {
                    bg.invalidateSelf()
                    v.invalidate()
                }
                v.setTag(TAG_KEY_RP_PROTECTED, true)
                styledRedPacketViews.add(v)
                return true
            }

            val sourceBg: Drawable = if (bg.javaClass.simpleName == "TransparentSentinelDrawable") {
                val rescued = v.getTag(TAG_KEY_GLOBAL_BG_ORIG) as? Drawable
                if (rescued != null && rescued !is RedPacketProtectedDrawable &&
                    rescued.javaClass.simpleName != "TransparentSentinelDrawable"
                ) {
                    rescued
                } else {
                    return false
                }
            } else if (bg is NinePatchDrawable || bg is StateListDrawable ||
                bg is LayerDrawable || bg is DrawableWrapper || bg is GradientDrawable ||
                (bg is ColorDrawable && bg.alpha >= 180)
            ) {
                bg
            } else {
                return false
            }

            val pL = v.paddingLeft
            val pT = v.paddingTop
            val pR = v.paddingRight
            val pB = v.paddingBottom
            val dp = v.resources.displayMetrics.density
            val wrapper = RedPacketProtectedDrawable(
                wrapped = sourceBg,
                isClaimed = isClaimed,
                frostedTranslucent = frostedTranslucent,
                density = dp,
                skinTokens = skinTokens
            )
            v.background = wrapper
            wrapper.attachCallback()
            try {
                sourceBg.state = v.drawableState
            } catch (_: Throwable) {
            }
            if (v.paddingLeft != pL || v.paddingTop != pT || v.paddingRight != pR || v.paddingBottom != pB) {
                v.setPadding(pL, pT, pR, pB)
            }
            v.setTag(TAG_KEY_RP_PROTECTED, true)
            v.setTag(TAG_KEY_RP_FALLBACK_BG, null)
            styledRedPacketViews.add(v)
            return true
        }

        private fun installFallbackRedPacketSurface(
            v: View,
            isClaimed: Boolean,
            frostedTranslucent: Boolean,
            skinTokens: RedPacketSkinTokens = RedPacketSkinTokens()
        ) {
            val cur = v.background
            if (cur is RedPacketProtectedDrawable) {
                var changed = false
                if (cur.frostedTranslucent != frostedTranslucent) {
                    cur.frostedTranslucent = frostedTranslucent
                    changed = true
                }
                if (cur.isClaimed != isClaimed) {
                    cur.isClaimed = isClaimed
                    changed = true
                }
                if (cur.skinTokens != skinTokens) {
                    cur.skinTokens = skinTokens
                    changed = true
                }
                if (changed) {
                    cur.invalidateSelf()
                    v.invalidate()
                }
                return
            }
            val pL = v.paddingLeft
            val pT = v.paddingTop
            val pR = v.paddingRight
            val pB = v.paddingBottom
            val dp = v.resources.displayMetrics.density
            v.background = RedPacketProtectedDrawable(
                wrapped = null,
                isClaimed = isClaimed,
                frostedTranslucent = frostedTranslucent,
                density = dp,
                skinTokens = skinTokens
            )
            if (v.paddingLeft != pL || v.paddingTop != pT || v.paddingRight != pR || v.paddingBottom != pB) {
                v.setPadding(pL, pT, pR, pB)
            }
            v.setTag(TAG_KEY_RP_PROTECTED, true)
            v.setTag(TAG_KEY_RP_FALLBACK_BG, true)
            styledRedPacketViews.add(v)
        }

        private fun restoreRedPacketCardTextColors(root: View, depth: Int) {
            if (depth > 6 || root.visibility != View.VISIBLE) return
            if (root is TextView && root !is CompoundButton) {
                val gbOrigColor = root.getTag(TAG_KEY_GLOBAL_BG_ORIG_TEXT) as? Int
                if (gbOrigColor != null && root.currentTextColor != gbOrigColor) {
                    root.setTextColor(gbOrigColor)
                }
            }
            if (root is ViewGroup) {
                for (i in 0 until root.childCount) {
                    val c = root.getChildAt(i) ?: continue
                    restoreRedPacketCardTextColors(c, depth + 1)
                }
            }
        }

        private fun clearStaleRedPacketAlphaExcept(root: ViewGroup, keep: View, depth: Int) {
            if (depth > 5) return
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i) ?: continue
                if (c !== keep && c.getTag(TAG_KEY_RP_ALPHA) == true) {
                    if (c.alpha != 1f) c.alpha = 1f
                    c.setTag(TAG_KEY_RP_ALPHA, null)
                }
                if (c is ViewGroup) {
                    clearStaleRedPacketAlphaExcept(c, keep, depth + 1)
                }
            }
        }

        internal fun restoreRedPacketStyleInSubtree(root: View?, depth: Int = 0) {
            if (root == null || depth > 6) return
            if (root.getTag(TAG_KEY_RP_ALPHA) == true ||
                root.getTag(TAG_KEY_RP_PROTECTED) == true ||
                root.getTag(TAG_KEY_RP_FALLBACK_BG) == true
            ) {
                restoreRedPacketView(root)
            }
            if (root is ViewGroup) {
                for (i in 0 until root.childCount) {
                    val c = root.getChildAt(i) ?: continue
                    restoreRedPacketStyleInSubtree(c, depth + 1)
                }
            }
        }

        private fun restoreRedPacketView(v: View) {
            try {
                if (v.getTag(TAG_KEY_RP_ALPHA) == true) {
                    if (v.alpha != 1f) v.alpha = 1f
                    v.setTag(TAG_KEY_RP_ALPHA, null)
                }
                val bg = v.background
                if (bg is RedPacketProtectedDrawable) {
                    val pL = v.paddingLeft
                    val pT = v.paddingTop
                    val pR = v.paddingRight
                    val pB = v.paddingBottom
                    bg.detachCallback()
                    v.background = bg.wrapped
                    if (v.paddingLeft != pL || v.paddingTop != pT || v.paddingRight != pR || v.paddingBottom != pB) {
                        v.setPadding(pL, pT, pR, pB)
                    }
                }
                v.setTag(TAG_KEY_RP_PROTECTED, null)
                v.setTag(TAG_KEY_RP_FALLBACK_BG, null)
                v.setTag(TAG_KEY_RP_GUARD_GEN, null)
            } catch (_: Throwable) {
            }
        }

        internal fun ensureVoiceBubbleDrawableIntact(view: View): Boolean {
            if (!isFeatureActive) return false
            var repaired = false

            if (repairSingleVoiceBubbleIfNeeded(view)) {
                repaired = true
            }

            val linkedRef = view.getTag(TAG_KEY_VOICE_LINKED_TARGET) as? WeakReference<*>
            val linked = linkedRef?.get() as? View
            if (linked != null && linked !== view && repairSingleVoiceBubbleIfNeeded(linked)) {
                repaired = true
            }

            val parent = view.parent as? ViewGroup
            if (parent != null) {
                if (parent !== linked && repairSingleVoiceBubbleIfNeeded(parent)) {
                    repaired = true
                }
                val grandParent = parent.parent as? ViewGroup
                if (grandParent != null && grandParent !== linked && repairSingleVoiceBubbleIfNeeded(grandParent)) {
                    repaired = true
                }
                val count = parent.childCount
                if (count in 2..8) {
                    for (i in 0 until count) {
                        val sib = parent.getChildAt(i) ?: continue
                        if (sib === view || sib === linked) continue
                        if (sib.getTag(TAG_KEY_VOICE_BUBBLE_IS_SEND) != null && repairSingleVoiceBubbleIfNeeded(sib)) {
                            repaired = true
                        }
                    }
                }
            }

            return repaired
        }

        private fun repairSingleVoiceBubbleIfNeeded(target: View): Boolean {
            val meta = target.getTag(TAG_KEY_VOICE_BUBBLE_IS_SEND) as? VoiceBubbleTag ?: return false
            val sideTag = if (meta.isSend) 2 else 1
            val curGen = packGeneration.get()
            val curBg = target.background

            if (curBg is DxVoiceBubbleDrawable &&
                curBg.sideTag == sideTag &&
                curBg.packGeneration == curGen
            ) {
                return false
            }

            if (!meta.isAudioBubble) {
                if (target.visibility != View.VISIBLE) return false
                val txt = readNeatOrTextViewText(target)?.trim().orEmpty()
                if (isVoiceActionLabel(txt)) {
                    restoreBubble(target)
                    return false
                }
            }

            val pack = currentPack ?: return false

            val rescuedNative = unwrapNonSentinelBackground(target, curBg)
            val existingOrig = target.getTag(TAG_KEY_ORIG_BUBBLE) as? OrigBubbleState
            val orig = when {
                existingOrig == null -> OrigBubbleState(
                    drawable = rescuedNative,
                    padLeft = target.paddingLeft,
                    padTop = target.paddingTop,
                    padRight = target.paddingRight,
                    padBottom = target.paddingBottom
                ).also {
                    target.setTag(TAG_KEY_ORIG_BUBBLE, it)
                    styledViews.add(target)
                }
                rescuedNative != null && rescuedNative !== existingOrig.drawable -> existingOrig.copy(drawable = rescuedNative).also {
                    target.setTag(TAG_KEY_ORIG_BUBBLE, it)
                }
                else -> existingOrig
            }

            val bubble = pack.resolveForSide(isSend = meta.isSend, isDark = DxHostBaseSdk.isEffectiveDarkMode())
            applyVoiceBubbleDrawablePreservingSize(target, bubble, sideTag, curGen, orig)
            target.setTag(TAG_KEY_APPLIED_SIDE, sideTag)
            if (meta.generation != curGen) {
                target.setTag(TAG_KEY_VOICE_BUBBLE_IS_SEND, meta.copy(generation = curGen))
            }
            target.invalidate()
            return true
        }

        private fun unwrapNonSentinelBackground(view: View, bg: Drawable?): Drawable? {
            if (bg == null || bg is DxVoiceBubbleDrawable || bg is NinePatchCodec.DxBubbleNinePatchDrawable) {
                return null
            }
            if (bg.javaClass.simpleName == "TransparentSentinelDrawable") {
                val rescued = view.getTag(TAG_KEY_GLOBAL_BG_ORIG) as? Drawable ?: return null
                if (rescued.javaClass.simpleName == "TransparentSentinelDrawable" ||
                    rescued is DxVoiceBubbleDrawable ||
                    rescued is NinePatchCodec.DxBubbleNinePatchDrawable
                ) {
                    return null
                }
                return rescued
            }
            return bg
        }

        private fun applyVoiceBubbleDrawablePreservingSize(
            view: View,
            bubble: NinePatchCodec.DecodedBubble,
            sideTag: Int,
            packGen: Int,
            orig: OrigBubbleState
        ) {
            val lp = view.layoutParams
            val savedLpWidth = lp?.width ?: Int.MIN_VALUE
            val savedMinWidth = view.minimumWidth
            val savedMinHeight = view.minimumHeight

            val oldBg = view.background
            if (oldBg is DxVoiceBubbleDrawable) {
                oldBg.detachCallback()
            }

            val rawDrawable = bubble.newDrawable(view.resources)
            val wrapped = DxVoiceBubbleDrawable(
                inner = rawDrawable,
                sideTag = sideTag,
                packGeneration = packGen
            )
            view.background = wrapped
            wrapped.attachCallback()
            try {
                rawDrawable.state = view.drawableState
            } catch (_: Throwable) {
            }

            val zeroBubblePad = bubble.padding.left == 0 && bubble.padding.top == 0 &&
                bubble.padding.right == 0 && bubble.padding.bottom == 0
            val horizontalPadOverflows = savedLpWidth > 0 &&
                (view.paddingLeft + view.paddingRight) >= savedLpWidth
            if (zeroBubblePad || horizontalPadOverflows) {
                view.setPadding(orig.padLeft, orig.padTop, orig.padRight, orig.padBottom)
            }

            if (lp != null && savedLpWidth != Int.MIN_VALUE && lp.width != savedLpWidth) {
                lp.width = savedLpWidth
                view.layoutParams = lp
            }
            if (view.minimumWidth != savedMinWidth) {
                view.minimumWidth = savedMinWidth
            }
            if (view.minimumHeight != savedMinHeight) {
                view.minimumHeight = savedMinHeight
            }
        }

        private fun attachVoiceLayoutListener(view: View) {
            if (view.getTag(TAG_KEY_VOICE_LAYOUT_LISTENER) == true) return
            view.addOnLayoutChangeListener(voiceBubbleLayoutListener)
            view.setTag(TAG_KEY_VOICE_LAYOUT_LISTENER, true)
        }

        private fun detachVoiceLayoutListener(view: View) {
            if (view.getTag(TAG_KEY_VOICE_LAYOUT_LISTENER) == true) {
                try {
                    view.removeOnLayoutChangeListener(voiceBubbleLayoutListener)
                } catch (_: Throwable) {
                }
                view.setTag(TAG_KEY_VOICE_LAYOUT_LISTENER, null)
            }
        }

        internal fun restoreStaleBubblesInSubtree(root: View?, keep: Set<View>, depth: Int = 0) {
            if (root == null || depth > 6) return
            if (root !in keep) {
                if (root.getTag(TAG_KEY_ORIG_BUBBLE) != null) {
                    restoreBubble(root)
                } else if (root.getTag(TAG_KEY_VOICE_BUBBLE_IS_SEND) != null ||
                    root.getTag(TAG_KEY_VOICE_LINKED_TARGET) != null ||
                    root.getTag(TAG_KEY_VOICE_LAYOUT_LISTENER) == true
                ) {
                    clearVoiceTrackingTags(root)
                }
            }
            if (root is ViewGroup) {
                for (i in 0 until root.childCount) {
                    val c = root.getChildAt(i) ?: continue
                    restoreStaleBubblesInSubtree(c, keep, depth + 1)
                }
            }
        }

        private fun clearVoiceTrackingTags(view: View) {
            detachVoiceLayoutListener(view)
            view.setTag(TAG_KEY_VOICE_BUBBLE_IS_SEND, null)
            view.setTag(TAG_KEY_VOICE_GUARD_GEN, null)
            view.setTag(TAG_KEY_VOICE_LINKED_TARGET, null)
        }

        internal fun restoreBubble(view: View) {
            clearVoiceTrackingTags(view)
            val orig = view.getTag(TAG_KEY_ORIG_BUBBLE) as? OrigBubbleState ?: return
            try {
                val curBg = view.background
                if (curBg is DxVoiceBubbleDrawable) {
                    curBg.detachCallback()
                }
                view.background = orig.drawable
                view.setPadding(orig.padLeft, orig.padTop, orig.padRight, orig.padBottom)
                view.setTag(TAG_KEY_ORIG_BUBBLE, null)
                view.setTag(TAG_KEY_APPLIED_SIDE, null)
                view.invalidate()
            } catch (_: Throwable) {
            }
        }

        internal fun collectBaseHolderChromeViews(holder: Any, convertView: View?): Set<View> {
            val set = HashSet<View>(8)
            if (convertView != null) set.add(convertView)
            for (name in listOf("avatarIV", "avatarMask", "timeTV", "userTV", "checkBox", "maskView", "uploadingPB", "stateIV")) {
                readCachedHolderView(holder, name)?.let { set.add(it) }
            }
            return set
        }

        private fun readCachedHolderView(holder: Any, fieldName: String): View? {
            val key = "${holder.javaClass.name}#$fieldName"
            val cachedOpt = baseChromeFieldCache[key]
            if (cachedOpt != null) {
                val f = cachedOpt.orElse(null) ?: return null
                return try { f.get(holder) as? View } catch (_: Throwable) { null }
            }
            var cls: Class<*>? = holder.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val f = cls.getDeclaredField(fieldName)
                    f.isAccessible = true
                    baseChromeFieldCache[key] = java.util.Optional.of(f)
                    return f.get(holder) as? View
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    baseChromeFieldCache[key] = java.util.Optional.empty()
                    return null
                }
            }
            baseChromeFieldCache[key] = java.util.Optional.empty()
            return null
        }

        internal fun readNeatOrTextViewText(v: View): String? {
            if (v is TextView) {
                return v.text?.toString()
            }
            if (isNeatTextViewName(v.javaClass.name)) {
                return try {
                    var m = neatTextMethod
                    if (m == null || !m.declaringClass.isInstance(v)) {
                        m = findCharSequenceNoArgMethod(v.javaClass, "a")
                            ?: findCharSequenceNoArgMethod(v.javaClass, "getText")
                        if (m != null) neatTextMethod = m
                    }
                    (m?.invoke(v) as? CharSequence)?.toString()
                } catch (_: Throwable) {
                    null
                }
            }
            return null
        }

        private fun findCharSequenceNoArgMethod(startCls: Class<*>, name: String): Method? {
            var cls: Class<*>? = startCls
            while (cls != null && cls != Any::class.java) {
                try {
                    val m = cls.getDeclaredMethod(name)
                    if (CharSequence::class.java.isAssignableFrom(m.returnType)) {
                        m.isAccessible = true
                        return m
                    }
                } catch (_: NoSuchMethodException) {
                } catch (_: Throwable) {
                    return null
                }
                cls = cls.superclass
            }
            return null
        }

        internal fun readMsgContent(msg: Any): String? {
            val cachedF = fieldContent
            if (cachedF != null) {
                try {
                    return cachedF.get(msg) as? String
                } catch (_: Throwable) {
                }
            }
            var cls: Class<*>? = msg.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val f = cls.getDeclaredField("field_content")
                    f.isAccessible = true
                    fieldContent = f
                    return f.get(msg) as? String
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    break
                }
            }
            val cachedM = getContentMethod
            if (cachedM != null) {
                return try { cachedM.invoke(msg) as? String } catch (_: Throwable) { null }
            }
            var c: Class<*>? = msg.javaClass
            while (c != null && c != Any::class.java) {
                try {
                    val m = c.getDeclaredMethod("j")
                    if (m.returnType == String::class.java) {
                        m.isAccessible = true
                        getContentMethod = m
                        return m.invoke(msg) as? String
                    }
                } catch (_: NoSuchMethodException) {
                } catch (_: Throwable) {
                    break
                }
                c = c.superclass
            }
            return null
        }

        internal fun readConvertView(holder: Any): View? {
            val cached = convertViewField
            if (cached != null) {
                return try { cached.get(holder) as? View } catch (_: Throwable) { null }
            }
            var cls: Class<*>? = holder.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val f = cls.getDeclaredField("convertView")
                    f.isAccessible = true
                    convertViewField = f
                    return f.get(holder) as? View
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    return null
                }
            }
            return null
        }

        internal fun readMsgType(msg: Any): Int {
            val cachedF = fieldType
            if (cachedF != null) {
                try {
                    return (cachedF.get(msg) as? Number)?.toInt() ?: -1
                } catch (_: Throwable) {
                }
            }
            var cls: Class<*>? = msg.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val f = cls.getDeclaredField("field_type")
                    f.isAccessible = true
                    fieldType = f
                    return (f.get(msg) as? Number)?.toInt() ?: -1
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    break
                }
            }
            return invokeInt(msg, "getType") { getTypeMethod = it } ?: -1
        }

        internal fun invokeMainContainer(holder: Any): View? {
            val cached = getMainContainerMethod
            if (cached != null) {
                return try {
                    cached.invoke(holder) as? View
                } catch (_: Throwable) {
                    null
                }
            }

            var cls: Class<*>? = holder.javaClass
            var highestMethod: Method? = null
            while (cls != null && cls != Any::class.java) {
                try {
                    val m = cls.getDeclaredMethod("getMainContainerView")
                    m.isAccessible = true
                    highestMethod = m
                } catch (_: NoSuchMethodException) {
                } catch (_: Throwable) {
                    return null
                }
                cls = cls.superclass
            }
            if (highestMethod != null) {
                getMainContainerMethod = highestMethod
            }
            return try {
                highestMethod?.invoke(holder) as? View
            } catch (_: Throwable) {
                null
            }
        }

        internal fun readClickArea(holder: Any): View? {
            val cached = clickAreaField
            if (cached != null) {
                return try {
                    cached.get(holder) as? View
                } catch (_: Throwable) {
                    null
                }
            }
            var cls: Class<*>? = holder.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val f = cls.getDeclaredField("clickArea")
                    f.isAccessible = true
                    clickAreaField = f
                    return f.get(holder) as? View
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    return null
                }
            }
            return null
        }

        internal fun readIsSend(msg: Any): Int {

            val cachedF = fieldIsSend
            if (cachedF != null) {
                try {
                    return (cachedF.get(msg) as? Number)?.toInt() ?: 0
                } catch (_: Throwable) {
                }
            }
            var cls: Class<*>? = msg.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val f = cls.getDeclaredField("field_isSend")
                    f.isAccessible = true
                    fieldIsSend = f
                    return (f.get(msg) as? Number)?.toInt() ?: 0
                } catch (_: NoSuchFieldException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    break
                }
            }

            return invokeInt(msg, "A0") { getIsSendMethod = it }
                ?: invokeInt(msg, "getIsSend") { getIsSendMethod = it }
                ?: 0
        }

        private fun invokeInt(target: Any, name: String, cacheSetter: (Method) -> Unit): Int? {
            val cached = when (name) {
                "getType" -> getTypeMethod
                "A0" -> getIsSendMethod
                else -> null
            }
            if (cached != null) {
                return try {
                    (cached.invoke(target) as? Number)?.toInt()
                } catch (_: Throwable) {
                    null
                }
            }
            var cls: Class<*>? = target.javaClass
            while (cls != null && cls != Any::class.java) {
                try {
                    val m = cls.getDeclaredMethod(name)
                    m.isAccessible = true
                    cacheSetter(m)
                    return (m.invoke(target) as? Number)?.toInt()
                } catch (_: NoSuchMethodException) {
                    cls = cls.superclass
                } catch (_: Throwable) {
                    return null
                }
            }
            return null
        }
    }

    override fun installHooks(ctx: FeatureContext): Int {
        lastAssetLoader = ctx.assetLoader
        lastDataDir = ctx.dataDir
        lastConfigRef = ctx.config
        isFeatureActive = true
        if (currentPack == null) {
            reloadBubblePack(ctx.assetLoader, ctx.dataDir)
        }
        var hooks = 0
        ctx.anchor("bubble-theme.bind-post")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.bubble-theme.bind-post", exec) { chain ->
                val result = chain.proceed()
                val holder = chain.args.getOrNull(0)
                val msg = chain.args.getOrNull(3)
                applyBubbleToHolder(ctx, holder, msg)
                result
            }
            hooks++
        }

        ctx.anchor("avatar-time.bind-avatar")?.executable?.let { exec ->
            ctx.hooker.hook(key, "dx.bubble-theme.bind-avatar", exec) { chain ->
                val result = chain.proceed()
                val holder = chain.args.getOrNull(0)
                val msg = chain.args.getOrNull(3)
                applyBubbleToHolder(ctx, holder, msg)
                result
            }
            hooks++
        }

        hooks += installVoiceAnimStateHooks(ctx)
        return hooks
    }

    private fun installVoiceAnimStateHooks(ctx: FeatureContext): Int {
        var installed = 0
        val animCls = try {
            Class.forName("com.tencent.mm.ui.base.AnimImageView", false, ctx.classLoader)
        } catch (_: Throwable) {
            return 0
        }

        val candidates: List<Pair<String, Array<Class<*>>>> = listOf(
            "setFromVoice" to arrayOf(Boolean::class.javaPrimitiveType!!),
            "setType" to arrayOf(Int::class.javaPrimitiveType!!),
            "setBackgroundResource" to arrayOf(Int::class.javaPrimitiveType!!),
            "setBackgroundDrawable" to arrayOf(Drawable::class.java),
            "setBackground" to arrayOf(Drawable::class.java),
            "setVisibility" to arrayOf(Int::class.javaPrimitiveType!!)
        )

        for ((methodName, paramTypes) in candidates) {
            val method = try {
                animCls.getDeclaredMethod(methodName, *paramTypes).apply { isAccessible = true }
            } catch (_: Throwable) {
                null
            } ?: continue
            try {
                ctx.hooker.hook(key, "dx.bubble-theme.anim.$methodName", method) { chain ->
                    val result = chain.proceed()
                    try {
                        val v = chain.thisObject as? View
                        if (v != null && isFeatureActive) {
                            ensureVoiceBubbleDrawableIntact(v)
                        }
                    } catch (_: Throwable) {
                    }
                    result
                }
                installed++
            } catch (_: Throwable) {
            }
        }
        if (installed > 0) {
            DxLog.i(TAG, "Installed $installed AnimImageView voice bubble persistence hook(s)")
        }
        return installed
    }

    override fun revert(ctx: FeatureContext) {
        isFeatureActive = false
        super.revert(ctx)
        val snapshot = synchronized(styledViews) { styledViews.toList() }
        val animLinks = synchronized(voiceAnimLinkViews) { voiceAnimLinkViews.toList() }
        styledViews.clear()
        voiceAnimLinkViews.clear()
        val restoreAll = Runnable {
            for (v in snapshot) {
                restoreBubble(v)
            }
            for (av in animLinks) {
                clearVoiceTrackingTags(av)
            }
        }
        if (android.os.Looper.myLooper() === android.os.Looper.getMainLooper()) {
            restoreAll.run()
        } else {
            android.os.Handler(android.os.Looper.getMainLooper()).post(restoreAll)
        }

    }

    private fun applyBubbleToHolder(ctx: FeatureContext, holder: Any?, msg: Any?) {
        if (holder == null || msg == null || !isFeatureActive) return

        val msgType = readMsgType(msg)
        if (msgType < 0) return
        val convertView = readConvertView(holder)

        if (convertView != null && convertView.getTag(TAG_KEY_VOICE_ROW_RETRY_GEN) != null) {
            val bumped = ((convertView.getTag(TAG_KEY_VOICE_ROW_RETRY_GEN) as? Int) ?: 0) + 1
            convertView.setTag(TAG_KEY_VOICE_ROW_RETRY_GEN, bumped)
        }

        if (applyRedPacketStyleIfApplicable(ctx.config, holder, msg)) {
            ChatVisualEffectsEngine.restoreChatTextColorsInSubtree(convertView, emptySet())
            return
        }

        lastConfigRef = ctx.config
        ChatVisualEffectsEngine.applyChatTextColorsToHolder(ctx.config, holder, msg)

        if (shouldSkipMsgType(msgType)) {
            restoreStaleBubblesInSubtree(convertView, emptySet())
            return
        }

        val pack = currentPack ?: reloadBubblePack(ctx.assetLoader, ctx.dataDir) ?: return
        val isDark = DxHostBaseSdk.isEffectiveDarkMode()
        if (pack.hasDualAppearance && lastAppliedDarkMode != isDark) {
            refreshDualAppearanceIfNeeded()
        }
        val isSend = readIsSend(msg) == 1
        val bubble = pack.resolveForSide(isSend = isSend, isDark = isDark)
        val sideTag = if (isSend) 2 else 1

        val effectiveTextColor = resolveEffectiveChatTextColor(ctx.config, isSend)
        val userManualEnabled = if (isSend) ctx.config.isChatTextColorSelfEnabled() else ctx.config.isChatTextColorOtherEnabled()

        if (msgType == 34) {
            applyVoiceBubblesToHolder(ctx, holder, convertView, bubble, isSend, sideTag)
            return
        }

        val targets = collectBubbleViews(holder, msgType, convertView)

        restoreStaleBubblesInSubtree(convertView, targets.toSet())

        if (targets.isEmpty()) {
            val mv = invokeMainContainer(holder)
            val isStretch = mv?.javaClass?.name?.endsWith("StretchFrameLayout") == true ||
                msgType in STRETCH_FLEXIBLE_APPMSG_TYPES

            if (!isStretch && msgType == 1 && missLogCounter.getAndIncrement() < 4) {
                DxLog.w(
                    TAG,
                    "No bubble target found for type=$msgType isSend=$isSend holder=${holder.javaClass.name} " +
                        "mainView=${mv?.javaClass?.name} mainBg=${mv?.background?.javaClass?.simpleName}"
                )
            } else if (isStretch && missLogCounter.getAndIncrement() < 2) {
                DxLog.d(
                    TAG,
                    "Skipped non-bubble StretchFrameLayout/AppMsg type=$msgType isSend=$isSend holder=${holder.javaClass.name} " +
                        "mainView=${mv?.javaClass?.name}"
                )
            }
            return
        }

        for (view in targets) {
            applyBubbleToView(view, bubble, sideTag, msgType, isSend, holder)
            if (!userManualEnabled && effectiveTextColor != null) {
                applyThemeDefaultTextColorInSubtree(view, effectiveTextColor, depth = 0)
            } else if (!userManualEnabled) {
                restoreThemeDefaultTextColorInSubtree(view, depth = 0)
            }
        }
    }

    private fun applyThemeDefaultTextColorInSubtree(node: View, color: Int, depth: Int) {
        if (depth > 4 || node.visibility != View.VISIBLE) return
        if (node is TextView && node !is CompoundButton) {
            if (node.getTag(TAG_KEY_THEME_TEXT_COLOR) == null) {
                node.setTag(TAG_KEY_THEME_TEXT_COLOR, node.currentTextColor)
            }
            if (node.currentTextColor != color) {
                node.setTextColor(color)
            }
            return
        }
        if (isNeatTextViewName(node.javaClass.name)) {
            try {
                val mSet = node.javaClass.getMethod("setTextColor", Int::class.javaPrimitiveType)
                if (node.getTag(TAG_KEY_THEME_TEXT_COLOR) == null) {
                    val orig = runCatching {
                        (node.javaClass.getMethod("getCurrentTextColor").invoke(node) as? Number)?.toInt()
                    }.getOrNull()
                    if (orig != null) node.setTag(TAG_KEY_THEME_TEXT_COLOR, orig)
                }
                mSet.invoke(node, color)
                node.invalidate()
            } catch (_: Throwable) {
            }
            return
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                node.getChildAt(i)?.let { applyThemeDefaultTextColorInSubtree(it, color, depth + 1) }
            }
        }
    }

    private fun restoreThemeDefaultTextColorInSubtree(node: View, depth: Int) {
        if (depth > 4) return
        val orig = node.getTag(TAG_KEY_THEME_TEXT_COLOR) as? Int
        if (orig != null) {
            if (node is TextView && node !is CompoundButton) {
                node.setTextColor(orig)
            } else if (isNeatTextViewName(node.javaClass.name)) {
                runCatching {
                    node.javaClass.getMethod("setTextColor", Int::class.javaPrimitiveType).invoke(node, orig)
                    node.invalidate()
                }
            }
            node.setTag(TAG_KEY_THEME_TEXT_COLOR, null)
        }
        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                node.getChildAt(i)?.let { restoreThemeDefaultTextColorInSubtree(it, depth + 1) }
            }
        }
    }

    private fun applyVoiceBubblesToHolder(
        ctx: FeatureContext,
        holder: Any,
        convertView: View?,
        bubble: NinePatchCodec.DecodedBubble,
        isSend: Boolean,
        sideTag: Int,
        allowAsyncRetry: Boolean = true
    ) {
        val mainView = invokeMainContainer(holder)
        val resolution = resolveVoiceBubbleTargets(holder, mainView, convertView, isSend)
        val targetViews = resolution.targets.mapTo(HashSet(resolution.targets.size + resolution.animViews.size)) { it.view }
        val keepSet = HashSet<View>(targetViews).apply { addAll(resolution.animViews) }
        restoreStaleBubblesInSubtree(convertView, keepSet)

        if (resolution.targets.isEmpty()) {
            if (allowAsyncRetry && convertView != null) {
                val retryGen = ((convertView.getTag(TAG_KEY_VOICE_ROW_RETRY_GEN) as? Int) ?: 0) + 1
                convertView.setTag(TAG_KEY_VOICE_ROW_RETRY_GEN, retryGen)
                val cvRef = WeakReference(convertView)
                val holderRef = WeakReference(holder)
                val retryRun = Runnable {
                    val cv = cvRef.get() ?: return@Runnable
                    val h = holderRef.get() ?: return@Runnable
                    if (!isFeatureActive || !cv.isAttachedToWindow) return@Runnable
                    if (cv.getTag(TAG_KEY_VOICE_ROW_RETRY_GEN) != retryGen) return@Runnable
                    val latestPack = currentPack ?: reloadBubblePack(ctx.assetLoader, ctx.dataDir) ?: return@Runnable
                    val latestBubble = latestPack.resolveForSide(isSend = isSend, isDark = DxHostBaseSdk.isEffectiveDarkMode())
                    applyVoiceBubblesToHolder(ctx, h, cv, latestBubble, isSend, sideTag, allowAsyncRetry = false)
                }
                convertView.post(retryRun)
                convertView.postDelayed(retryRun, 100L)
            }
            return
        }

        val primaryAudioTarget = resolution.targets.firstOrNull { it.isAudioBubble }?.view
        for (target in resolution.targets) {
            applyVoiceBubbleToView(target.view, bubble, sideTag, isSend, target.isAudioBubble, holder)
        }

        if (primaryAudioTarget != null) {
            for (animView in resolution.animViews) {
                if (animView !in targetViews) {
                    animView.setTag(TAG_KEY_VOICE_LINKED_TARGET, WeakReference(primaryAudioTarget))
                    attachVoiceLayoutListener(animView)
                    voiceAnimLinkViews.add(animView)
                }
            }
        }
    }

    private fun collectBubbleViews(holder: Any, msgType: Int, convertView: View?): List<View> {
        val excludedChrome = collectBaseHolderChromeViews(holder, convertView)

        if (msgType == 34) {
            return resolveVoiceBubbleTargets(holder, invokeMainContainer(holder), convertView, isSend = false)
                .targets.map { it.view }
        }

        val out = ArrayList<View>(2)
        val isGenericAppMsg = (msgType and 0xFF) == 49 && msgType !in PURE_TEXT_APPMSG_TYPES

        val mainView = invokeMainContainer(holder)
        if (mainView != null && mainView !== convertView && mainView !in excludedChrome &&
            mainView.visibility == View.VISIBLE && !isNonBubbleView(mainView, allowAnimImageView = false)
        ) {
            val clsName = mainView.javaClass.name
            if (isNeatTextViewName(clsName)) {
                if (hasReplaceableBackground(mainView)) {
                    out.add(mainView)
                } else {
                    val parentView = mainView.parent as? View
                    if (parentView != null && parentView !== convertView && parentView !in excludedChrome &&
                        !isNonBubbleView(parentView, allowAnimImageView = false) &&
                        hasReplaceableBackground(parentView)
                    ) {
                        out.add(parentView)
                    } else {
                        out.add(mainView)
                    }
                }
            } else if (mainView is ViewGroup) {
                val isStretchMain = clsName.endsWith("StretchFrameLayout")

                if (!(isGenericAppMsg && isStretchMain && looksLikeRichCardContainer(mainView))) {
                    findBubbleTextViewsInSubtree(
                        root = mainView,
                        depth = 0,
                        excluded = excludedChrome,
                        convertView = convertView,
                        out = out
                    )
                }
                if (out.isEmpty() && hasReplaceableBackground(mainView)) {

                    val allowContainer = if (isGenericAppMsg) {
                        containsNeatTextChild(mainView, 0) && !looksLikeRichCardContainer(mainView)
                    } else {
                        isPureTextOrQuoteMsgType(msgType) || containsNonBlankTextChild(mainView, 0)
                    }
                    if (allowContainer) {
                        out.add(mainView)
                    }
                }
            } else if (mainView is TextView && hasReplaceableBackground(mainView) && !mainView.text.isNullOrBlank()) {
                out.add(mainView)
            }
        }

        if (out.isEmpty() && (isPureTextOrQuoteMsgType(msgType) || isGenericAppMsg)) {
            val clickArea = readClickArea(holder)
            if (clickArea != null && clickArea !== convertView && clickArea !in excludedChrome &&
                clickArea.visibility == View.VISIBLE && !isNonBubbleView(clickArea, allowAnimImageView = false)
            ) {
                if (clickArea is ViewGroup && !(isGenericAppMsg && looksLikeRichCardContainer(clickArea))) {
                    findBubbleTextViewsInSubtree(
                        root = clickArea,
                        depth = 0,
                        excluded = excludedChrome,
                        convertView = convertView,
                        out = out
                    )
                }
                if (out.isEmpty() && hasReplaceableBackground(clickArea)) {
                    val allowClickArea = if (isGenericAppMsg) {
                        clickArea is ViewGroup && containsNeatTextChild(clickArea, 0) && !looksLikeRichCardContainer(clickArea)
                    } else {
                        clickArea !is TextView || !clickArea.text.isNullOrBlank()
                    }
                    if (allowClickArea) {
                        out.add(clickArea)
                    }
                }
            }
            if (out.isEmpty() && !isGenericAppMsg && convertView is ViewGroup) {
                findBubbleTextViewsInSubtree(
                    root = convertView,
                    depth = 0,
                    excluded = excludedChrome,
                    convertView = convertView,
                    out = out
                )
            }
        }

        if (msgType == 50) {
            val clickArea = readClickArea(holder)
            if (clickArea != null && clickArea !== convertView && clickArea !in excludedChrome &&
                !isNonBubbleView(clickArea, allowAnimImageView = false) &&
                hasReplaceableBackground(clickArea) && !out.contains(clickArea)
            ) {
                out.add(clickArea)
            } else {
                for (fieldName in listOf("c", "b", "d")) {
                    val v = readDeclaredView(holder, fieldName)
                    if (v != null && v !== convertView && v !in excludedChrome &&
                        v.visibility == View.VISIBLE && !isNonBubbleView(v, allowAnimImageView = false) &&
                        hasReplaceableBackground(v) && !out.contains(v)
                    ) {
                        out.add(v)
                    }
                }
            }
        }

        return removeNestedAncestors(out)
    }

    private fun resolveVoiceBubbleTargets(
        holder: Any,
        mainView: View?,
        convertView: View?,
        @Suppress("UNUSED_PARAMETER") isSend: Boolean
    ): VoiceBubbleResolution {
        val excludedChrome = collectBaseHolderChromeViews(holder, convertView)
        val candidates = ArrayList<View>(8)
        val animViews = ArrayList<View>(2)
        val clickArea = readClickArea(holder)

        fun addCandidate(v: View?, allowHiddenAudio: Boolean) {
            if (v == null || v === convertView || v in excludedChrome) return
            if (isNonBubbleView(v, allowAnimImageView = true)) return
            if (isExcludedVoiceResourceEntry(v)) return
            if (v.visibility != View.VISIBLE) {

                val isHiddenAudio = allowHiddenAudio &&
                    (v.javaClass.name.contains("AnimImageView") || isKnownVoiceAudioEntry(v))
                if (!isHiddenAudio) return
            }
            if (!candidates.contains(v)) {
                candidates.add(v)
            }
        }

        addCandidate(mainView, allowHiddenAudio = true)
        addCandidate(clickArea, allowHiddenAudio = true)

        var cls: Class<*>? = holder.javaClass
        while (cls != null && cls != Any::class.java && cls.name.startsWith("com.tencent.mm.")) {
            for (f in cls.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                if (!View::class.java.isAssignableFrom(f.type)) continue
                try {
                    f.isAccessible = true
                    val v = f.get(holder) as? View ?: continue
                    if (v.javaClass.name.contains("AnimImageView") && !animViews.contains(v)) {
                        animViews.add(v)
                    }
                    addCandidate(v, allowHiddenAudio = true)
                } catch (_: Throwable) {
                }
            }
            cls = cls.superclass
        }

        if (convertView is ViewGroup) {
            findAnimImageViewsInSubtree(convertView, 0, excludedChrome, animViews)
            for (av in animViews) {
                addCandidate(av, allowHiddenAudio = true)

                var parent = av.parent as? ViewGroup
                var hops = 0
                while (parent != null && parent !== convertView && hops++ < 2) {
                    if (parent !in excludedChrome && !isExcludedVoiceResourceEntry(parent) &&
                        hasVoiceBubbleBackground(parent, convertView)
                    ) {
                        addCandidate(parent, allowHiddenAudio = false)
                    }
                    parent = parent.parent as? ViewGroup
                }

                val immediateParent = av.parent as? ViewGroup
                if (immediateParent != null && immediateParent.childCount <= 8) {
                    for (i in 0 until immediateParent.childCount) {
                        val sib = immediateParent.getChildAt(i) ?: continue
                        if (sib === av || sib in excludedChrome) continue
                        if (isNonBubbleView(sib, allowAnimImageView = true) || isExcludedVoiceResourceEntry(sib)) continue
                        if (hasVoiceBubbleBackground(sib, convertView)) {
                            addCandidate(sib, allowHiddenAudio = true)
                        }
                    }
                }
            }

            val neatList = ArrayList<View>(2)
            findNeatViewsInSubtree(convertView, 0, excludedChrome, neatList)
            for (nv in neatList) {
                addCandidate(nv, allowHiddenAudio = false)
                if (!hasVoiceBubbleBackground(nv, convertView)) {
                    val p = nv.parent as? ViewGroup
                    if (p != null && p !== convertView && p !in excludedChrome &&
                        !isExcludedVoiceResourceEntry(p) && hasVoiceBubbleBackground(p, convertView)
                    ) {
                        addCandidate(p, allowHiddenAudio = false)
                    }
                }
            }
        }

        val resolved = ArrayList<VoiceTarget>(3)
        for (v in candidates) {
            if (!hasVoiceBubbleBackground(v, convertView)) continue
            val role = classifyVoiceBubbleCandidate(v, mainView, clickArea) ?: continue
            if (resolved.none { it.view === v }) {
                resolved.add(VoiceTarget(v, isAudioBubble = (role == VOICE_ROLE_AUDIO)))
            }
        }

        val keptViews = removeNestedAncestors(resolved.map { it.view }).toSet()
        val finalTargets = resolved.filter { it.view in keptViews }
        return VoiceBubbleResolution(targets = finalTargets, animViews = animViews)
    }

    private fun findAnimImageViewsInSubtree(
        root: ViewGroup,
        depth: Int,
        excluded: Set<View>,
        out: MutableList<View>
    ) {
        if (depth > 6) return
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue
            if (c in excluded) continue
            if (c.javaClass.name.contains("AnimImageView")) {
                if (!out.contains(c)) out.add(c)
                continue
            }
            if (c is ViewGroup) {
                findAnimImageViewsInSubtree(c, depth + 1, excluded, out)
            }
        }
    }

    private fun getResourceEntryNameLower(v: View): String? {
        val id = v.id
        if (id == View.NO_ID) return null
        return try {
            v.resources.getResourceEntryName(id).lowercase()
        } catch (_: Throwable) {
            null
        }
    }

    private fun isKnownVoiceAudioEntry(v: View): Boolean {
        val entry = getResourceEntryNameLower(v) ?: return false
        return VOICE_AUDIO_BUBBLE_ENTRY_HINTS.any { entry.contains(it) }
    }

    private fun isKnownVoiceTranscriptEntry(v: View): Boolean {
        val entry = getResourceEntryNameLower(v) ?: return false
        return VOICE_TRANSCRIPT_ENTRY_HINTS.any { entry.contains(it) }
    }

    private fun isExcludedVoiceResourceEntry(v: View): Boolean {
        val entry = getResourceEntryNameLower(v) ?: return false

        if (VOICE_AUDIO_BUBBLE_ENTRY_HINTS.any { entry.contains(it) } ||
            VOICE_TRANSCRIPT_ENTRY_HINTS.any { entry.contains(it) }
        ) {
            return false
        }
        return VOICE_EXCLUDED_ENTRY_HINTS.any { entry.contains(it) }
    }

    private fun classifyVoiceBubbleCandidate(
        v: View,
        mainView: View?,
        clickArea: View?
    ): Int? {
        if (isNonBubbleView(v, allowAnimImageView = true)) return null
        if (isExcludedVoiceResourceEntry(v)) return null

        val dp = v.resources.displayMetrics.density

        val minW = (36f * dp).toInt()
        val minH = (26f * dp).toInt()
        val w = if (v.width > 0) v.width else v.measuredWidth
        val h = if (v.height > 0) v.height else v.measuredHeight
        if (w in 1 until minW) return null
        if (h in 1 until minH) return null
        val lp = v.layoutParams
        if (lp != null) {
            if (lp.width > 0 && lp.width < minW) return null
            if (lp.height > 0 && lp.height < minH) return null
        }

        val directText = readNeatOrTextViewText(v)
        if (isVoiceActionLabel(directText)) return null

        if (isPrimaryVoiceAudioBubble(v, mainView, clickArea)) {
            return VOICE_ROLE_AUDIO
        }

        if (v.visibility == View.VISIBLE && isRealVoiceTranscriptBubble(v, directText)) {
            return VOICE_ROLE_TRANSCRIPT
        }
        return null
    }

    private fun isPrimaryVoiceAudioBubble(
        v: View,
        mainView: View?,
        clickArea: View?
    ): Boolean {
        val cn = v.javaClass.name
        if (cn.contains("AnimImageView")) return true
        if (isKnownVoiceAudioEntry(v)) return true
        if (v is ViewGroup && containsAnimImageView(v, 0)) return true
        if (v is TextView) {
            val txt = v.text?.toString()?.trim().orEmpty()
            if (isVoiceActionLabel(txt)) return false

            if (hasStackedAnimImageViewSibling(v)) return true

            if (txt.matches(Regex("^\\d{1,3}[\"”']{1,2}$"))) return true

            if ((v === mainView || v === clickArea) && txt.isEmpty()) {
                val dp = v.resources.displayMetrics.density
                val hasBubbleMinSize = (v.minimumWidth >= (36f * dp).toInt()) ||
                    (v.width >= (36f * dp).toInt()) ||
                    (v.layoutParams != null && v.layoutParams.width >= (36f * dp).toInt())
                if (hasBubbleMinSize) return true
            }
        }
        return false
    }

    private fun isRealVoiceTranscriptBubble(v: View, directText: String?): Boolean {
        val cn = v.javaClass.name
        if (isNeatTextViewName(cn) || isKnownVoiceTranscriptEntry(v)) {
            val txt = directText?.trim().orEmpty()
            return txt.isNotEmpty() && !isVoiceActionLabel(txt)
        }
        if (v is TextView) {
            val txt = directText?.trim().orEmpty()
            if (txt.isEmpty() || isVoiceActionLabel(txt)) return false
            val sp = v.resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
            if (v.textSize > 0f && v.textSize < 12.5f * sp) return false
            return true
        }
        if (v is ViewGroup) {

            return containsValidVoiceTranscriptChild(v, 0)
        }
        return false
    }

    private fun containsValidVoiceTranscriptChild(root: ViewGroup, depth: Int): Boolean {
        if (depth > 3) return false
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE) continue
            if (isNonBubbleView(c, allowAnimImageView = false)) continue
            val cn = c.javaClass.name
            if (isNeatTextViewName(cn)) {
                val txt = readNeatOrTextViewText(c)?.trim().orEmpty()
                if (txt.isNotEmpty() && !isVoiceActionLabel(txt)) return true
            } else if (c is TextView) {
                val txt = c.text?.toString()?.trim().orEmpty()
                val sp = c.resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
                if (txt.isNotEmpty() && !isVoiceActionLabel(txt) && (c.textSize <= 0f || c.textSize >= 12.5f * sp)) {
                    return true
                }
            } else if (c is ViewGroup && containsValidVoiceTranscriptChild(c, depth + 1)) {
                return true
            }
        }
        return false
    }

    private fun containsAnimImageView(root: ViewGroup, depth: Int): Boolean {
        if (depth > 4) return false
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue

            if (c.javaClass.name.contains("AnimImageView")) return true
            if (c is ViewGroup && containsAnimImageView(c, depth + 1)) return true
        }
        return false
    }

    private fun hasStackedAnimImageViewSibling(v: View): Boolean {
        val parent = v.parent as? ViewGroup ?: return false
        for (i in 0 until parent.childCount) {
            val sib = parent.getChildAt(i) ?: continue
            if (sib === v) continue

            if (!sib.javaClass.name.contains("AnimImageView")) continue
            if (v.width > 0 && sib.width > 0 && v.height > 0 && sib.height > 0) {
                val overlaps = v.left < sib.right && v.right > sib.left && v.top < sib.bottom && v.bottom > sib.top
                if (overlaps || parent is FrameLayout) return true
            } else {

                if (parent is FrameLayout || parent.childCount <= 6) return true
            }
        }
        return false
    }

    private fun isPureTextOrQuoteMsgType(msgType: Int): Boolean =
        msgType == 1 || msgType in PURE_TEXT_APPMSG_TYPES

    private fun containsNeatTextChild(root: ViewGroup, depth: Int): Boolean {
        if (depth > 3) return false
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue
            if (c.visibility == View.GONE) continue
            if (isNeatTextViewName(c.javaClass.name)) return true
            if (c is ViewGroup && containsNeatTextChild(c, depth + 1)) return true
        }
        return false
    }

    private fun containsNonBlankTextChild(root: ViewGroup, depth: Int): Boolean {
        if (depth > 3) return false
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE || isNonBubbleView(c, allowAnimImageView = false)) continue
            if (isNeatTextViewName(c.javaClass.name)) {
                val txt = readNeatOrTextViewText(c)
                if (!txt.isNullOrBlank()) return true
            } else if (c is TextView && !c.text.isNullOrBlank()) {
                return true
            }
            if (c is ViewGroup && containsNonBlankTextChild(c, depth + 1)) {
                return true
            }
        }
        return false
    }

    private fun findNeatViewsInSubtree(root: ViewGroup, depth: Int, excluded: Set<View>, out: MutableList<View>) {
        if (depth > 5) return
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE || c in excluded) continue
            if (isNeatTextViewName(c.javaClass.name)) {
                if (!out.contains(c)) out.add(c)
                continue
            }
            if (c is ViewGroup) {
                findNeatViewsInSubtree(c, depth + 1, excluded, out)
            }
        }
    }

    private fun findBubbleTextViewsInSubtree(
        root: ViewGroup,
        depth: Int,
        excluded: Set<View>,
        convertView: View?,
        out: MutableList<View>
    ) {
        if (depth > 4) return
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i) ?: continue
            if (c.visibility != View.VISIBLE || c in excluded) continue
            if (isNonBubbleView(c, allowAnimImageView = false)) continue
            val cn = c.javaClass.name
            if (isNeatTextViewName(cn)) {
                if (hasReplaceableBackground(c)) {
                    if (!out.contains(c)) out.add(c)
                } else {

                    val parentVg = c.parent as? ViewGroup
                    if (parentVg != null && parentVg !== convertView && parentVg !in excluded &&
                        !isNonBubbleView(parentVg, allowAnimImageView = false) &&
                        hasReplaceableBackground(parentVg) &&
                        !looksLikeRichCardContainer(parentVg) &&
                        !out.contains(parentVg)
                    ) {
                        out.add(parentVg)
                    }
                }
                continue
            }
            if (c is ViewGroup) {
                findBubbleTextViewsInSubtree(c, depth + 1, excluded, convertView, out)
            } else if (c is TextView && !c.text.isNullOrBlank() && hasReplaceableBackground(c)) {
                val dp = c.resources.displayMetrics.density
                val minPad = (6f * dp).toInt()
                if ((c.paddingLeft >= minPad || c.paddingRight >= minPad) && !out.contains(c)) {
                    out.add(c)
                }
            }
        }
    }

    private fun removeNestedAncestors(views: List<View>): List<View> {
        if (views.size <= 1) return views
        return views.filter { candidate ->
            views.none { other -> other !== candidate && isAncestorView(candidate, other) }
        }
    }

    private fun isAncestorView(possibleAncestor: View, target: View): Boolean {
        var cur = target.parent
        var hops = 0
        while (cur is View && hops++ < 10) {
            if (cur === possibleAncestor) return true
            cur = cur.parent
        }
        return false
    }

    private fun hasVoiceBubbleBackground(v: View, convertView: View?): Boolean {
        val bg = v.background
        val hasValidBg = when {
            v.getTag(TAG_KEY_ORIG_BUBBLE) != null -> true
            bg is DxVoiceBubbleDrawable || bg is NinePatchCodec.DxBubbleNinePatchDrawable -> true
            bg == null -> false
            bg.javaClass.simpleName == "TransparentSentinelDrawable" -> {

                val rescued = unwrapNonSentinelBackground(v, bg)
                rescued != null && rescued !is ColorDrawable
            }

            bg is ColorDrawable -> false
            else -> true
        }
        if (!hasValidBg) return false

        val dp = v.resources.displayMetrics.density
        val minW = (36f * dp).toInt()
        val minH = (26f * dp).toInt()
        val w = if (v.width > 0) v.width else v.measuredWidth
        val h = if (v.height > 0) v.height else v.measuredHeight
        if (w in 1 until minW) return false
        if (h in 1 until minH) return false
        if (convertView != null && convertView.width > 0 && w >= (convertView.width * 0.88f).toInt()) {
            return false
        }
        return true
    }

    private fun hasReplaceableBackground(v: View): Boolean {
        if (v.getTag(TAG_KEY_ORIG_BUBBLE) != null) return true
        val bg = v.background ?: return false
        if (bg is DxVoiceBubbleDrawable || bg is NinePatchCodec.DxBubbleNinePatchDrawable) return true
        if (bg.javaClass.simpleName == "TransparentSentinelDrawable") {
            return unwrapNonSentinelBackground(v, bg) != null
        }
        if (bg is ColorDrawable && bg.alpha == 0) return false
        return true
    }

    private fun applyVoiceBubbleToView(
        view: View,
        bubble: NinePatchCodec.DecodedBubble,
        sideTag: Int,
        isSend: Boolean,
        isAudioBubble: Boolean,
        holder: Any?
    ) {
        val curGen = packGeneration.get()
        val rescuedNative = unwrapNonSentinelBackground(view, view.background)
        val existingOrig = view.getTag(TAG_KEY_ORIG_BUBBLE) as? OrigBubbleState
        val orig = when {
            existingOrig == null -> OrigBubbleState(
                drawable = rescuedNative,
                padLeft = view.paddingLeft,
                padTop = view.paddingTop,
                padRight = view.paddingRight,
                padBottom = view.paddingBottom
            ).also {
                view.setTag(TAG_KEY_ORIG_BUBBLE, it)
                styledViews.add(view)
            }
            rescuedNative != null && rescuedNative !== existingOrig.drawable -> existingOrig.copy(drawable = rescuedNative).also {
                view.setTag(TAG_KEY_ORIG_BUBBLE, it)
            }
            else -> existingOrig
        }

        applyVoiceBubbleDrawablePreservingSize(view, bubble, sideTag, curGen, orig)
        view.setTag(TAG_KEY_APPLIED_SIDE, sideTag)
        view.setTag(
            TAG_KEY_VOICE_BUBBLE_IS_SEND,
            VoiceBubbleTag(isSend = isSend, generation = curGen, isAudioBubble = isAudioBubble)
        )
        attachVoiceLayoutListener(view)

        val nextGuardGen = ((view.getTag(TAG_KEY_VOICE_GUARD_GEN) as? Int) ?: 0) + 1
        view.setTag(TAG_KEY_VOICE_GUARD_GEN, nextGuardGen)
        val viewRef = WeakReference(view)
        val holderRef = holder?.let { WeakReference(it) }
        val guard = Runnable {
            val v = viewRef.get() ?: return@Runnable
            if (!isFeatureActive || !v.isAttachedToWindow) return@Runnable
            if (v.getTag(TAG_KEY_ORIG_BUBBLE) == null) return@Runnable
            if (v.getTag(TAG_KEY_VOICE_GUARD_GEN) != nextGuardGen) return@Runnable

            if (isNonBubbleView(v, allowAnimImageView = true) || isExcludedVoiceResourceEntry(v)) {
                restoreBubble(v)
                return@Runnable
            }
            val h = holderRef?.get()
            val mainV = h?.let { invokeMainContainer(it) }
            val clickV = h?.let { readClickArea(it) }
            if (classifyVoiceBubbleCandidate(v, mainV, clickV) == null) {

                if (!isAudioBubble || v.visibility == View.VISIBLE) {
                    restoreBubble(v)
                    return@Runnable
                }
            }
            ensureVoiceBubbleDrawableIntact(v)
        }
        view.post(guard)
        view.postDelayed(guard, 100L)

        if (styleLogCounter.getAndIncrement() < 6) {
            DxLog.i(
                TAG,
                "Styled voice bubble isSend=$isSend audio=$isAudioBubble view=${view.javaClass.simpleName} " +
                    "vis=${view.visibility} lpW=${view.layoutParams?.width} " +
                    "pad=(${view.paddingLeft},${view.paddingTop},${view.paddingRight},${view.paddingBottom})"
            )
        }
    }

    private fun applyBubbleToView(
        view: View,
        bubble: NinePatchCodec.DecodedBubble,
        sideTag: Int,
        msgType: Int,
        isSend: Boolean,
        @Suppress("UNUSED_PARAMETER") holder: Any? = null
    ) {

        val existingOrig = view.getTag(TAG_KEY_ORIG_BUBBLE) as? OrigBubbleState
        val orig = existingOrig ?: OrigBubbleState(
            drawable = unwrapNonSentinelBackground(view, view.background) ?: view.background,
            padLeft = view.paddingLeft,
            padTop = view.paddingTop,
            padRight = view.paddingRight,
            padBottom = view.paddingBottom
        ).also {
            view.setTag(TAG_KEY_ORIG_BUBBLE, it)
            styledViews.add(view)
        }

        val res = view.resources
        val drawable = bubble.newDrawable(res)
        view.background = drawable

        if (bubble.padding.left == 0 && bubble.padding.top == 0 &&
            bubble.padding.right == 0 && bubble.padding.bottom == 0
        ) {
            view.setPadding(orig.padLeft, orig.padTop, orig.padRight, orig.padBottom)
        }
        view.setTag(TAG_KEY_APPLIED_SIDE, sideTag)

        val expectedPack = currentPack
        val viewRef = WeakReference(view)
        view.post {
            val v = viewRef.get() ?: return@post
            if (!isFeatureActive || !v.isAttachedToWindow) return@post
            if (v.getTag(TAG_KEY_ORIG_BUBBLE) == null) return@post
            val curSide = (v.getTag(TAG_KEY_APPLIED_SIDE) as? Int) ?: return@post
            if (curSide != sideTag) return@post

            if (isNonBubbleView(v, allowAnimImageView = false)) {
                restoreBubble(v)
                return@post
            }
            if (v is TextView && !isNeatTextViewName(v.javaClass.name) && v.text.isNullOrBlank()) {
                restoreBubble(v)
                return@post
            }

            if (v.background !is NinePatchCodec.DxBubbleNinePatchDrawable) {
                val activePack = currentPack ?: expectedPack ?: return@post
                val latestBubble = activePack.resolveForSide(isSend = (curSide == 2), isDark = DxHostBaseSdk.isEffectiveDarkMode())
                v.background = latestBubble.newDrawable(v.resources)
                if (latestBubble.padding.left == 0 && latestBubble.padding.top == 0 &&
                    latestBubble.padding.right == 0 && latestBubble.padding.bottom == 0
                ) {
                    v.setPadding(orig.padLeft, orig.padTop, orig.padRight, orig.padBottom)
                }
                v.invalidate()
            }
        }

        if (styleLogCounter.getAndIncrement() < 6) {
            DxLog.i(
                TAG,
                "Styled bubble type=$msgType isSend=$isSend view=${view.javaClass.simpleName} " +
                    "pad=(${view.paddingLeft},${view.paddingTop},${view.paddingRight},${view.paddingBottom}) " +
                    "transparent=${bubble.isFullyTransparent}"
            )
        }
    }

    private fun readDeclaredView(holder: Any, name: String): View? {
        return try {
            val f = holder.javaClass.getDeclaredField(name)
            f.isAccessible = true
            f.get(holder) as? View
        } catch (_: Throwable) {
            null
        }
    }
}
