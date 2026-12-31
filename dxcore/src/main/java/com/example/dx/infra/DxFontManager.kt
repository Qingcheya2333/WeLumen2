package com.example.dx.infra

import android.app.Activity
import android.content.Context
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.example.dx.anchor.ModuleAssetLoader
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.roundToInt

object DxFontManager {
    private const val TAG = "DxFont"
    private const val OWNER_KEY = "infra_font_manager"
    private const val TAG_KEY_ORIG_TF = 0x5A584654
    private const val TAG_KEY_FONT_APPLIED = 0x5A584641
    internal const val TAG_BASE_TEXT_SIZE_PX = 0x7F5D0101
    internal const val TAG_APPLIED_FONT_SCALE_PCT = 0x7F5D0102
    internal const val TAG_SKIP_FONT_SCALE = 0x7F5D0103

    @Volatile private var appContext: Context? = null
    @Volatile private var configRef: DxConfig? = null
    @Volatile private var hooksInstalled: Boolean = false
    @Volatile private var activeStyle: String = DxConfig.FONT_DEFAULT
    @Volatile private var activeFontScalePct: Int = 100
    @Volatile private var activeUiScalePct: Int = 100
    @Volatile private var activeTypeface: Typeface? = null
    @Volatile private var styledTypefaces: Array<Typeface?> = arrayOfNulls(4)
    @Volatile private var everModifiedFontOrScale: Boolean = false

    private val typefaceCache = ConcurrentHashMap<String, Typeface>()
    private val trackedActivities: MutableSet<Activity> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
    private val lastTreeSweepMs: MutableMap<View, Long> =
        Collections.synchronizedMap(WeakHashMap())
    private const val TREE_SWEEP_THROTTLE_MS = 180L

    data class SavedCustomFont(
        val styleId: String,
        val displayName: String,
        val fileName: String,
        val sizeKb: Long
    )

    private val centerOffsetCache = ConcurrentHashMap<Long, Float>(64)
    private val topOffsetCache = ConcurrentHashMap<Long, Float>(64)
    private val tmpBounds = ThreadLocal<Rect>()

    fun visualCenterBaseline(paint: Paint, centerY: Float, sample: String = "中文Aa0"): Float {
        val key = (System.identityHashCode(paint.typeface).toLong() shl 32) xor
            (paint.textSize.toBits().toLong() and 0xFFFFFFFFL) xor
            (sample.hashCode().toLong() * 0x9E3779B9L)
        centerOffsetCache[key]?.let { return centerY + it }
        val r = tmpBounds.get() ?: Rect().also { tmpBounds.set(it) }
        paint.getTextBounds(sample, 0, sample.length, r)
        val offset = if (r.height() > 0) -r.exactCenterY() else {
            val fm = paint.fontMetrics
            -(fm.ascent + fm.descent) * 0.5f
        }
        if (centerOffsetCache.size > 256) centerOffsetCache.clear()
        centerOffsetCache[key] = offset
        return centerY + offset
    }

    fun visualTopBaseline(paint: Paint, topY: Float, sample: String = "中文Aa0"): Float {
        val key = (System.identityHashCode(paint.typeface).toLong() shl 32) xor
            (paint.textSize.toBits().toLong() and 0xFFFFFFFFL) xor
            (sample.hashCode().toLong() * 0x85EBCA6BL)
        topOffsetCache[key]?.let { return topY + it }
        val r = tmpBounds.get() ?: Rect().also { tmpBounds.set(it) }
        paint.getTextBounds(sample, 0, sample.length, r)
        val offset = if (r.height() > 0) -r.top.toFloat() else -paint.fontMetrics.ascent
        if (topOffsetCache.size > 256) topOffsetCache.clear()
        topOffsetCache[key] = offset
        return topY + offset
    }

    fun visualTextHeight(paint: Paint, sample: String = "中文Aa0"): Float {
        val r = tmpBounds.get() ?: Rect().also { tmpBounds.set(it) }
        paint.getTextBounds(sample, 0, sample.length, r)
        return if (r.height() > 0) r.height().toFloat() else (paint.fontMetrics.descent - paint.fontMetrics.ascent)
    }

    private val inFontApply = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private val inTextSizeApply = object : ThreadLocal<Boolean>() {
        override fun initialValue(): Boolean = false
    }

    private class CustomTextViewMethods(
        val getPaint: Method?,
        val setTextSize2: Method?,
        val setTextSize1: Method?,
        val getTextSize: Method?,
        val setTypeface: Method?
    )

    private val customMethodCache = ConcurrentHashMap<Class<*>, CustomTextViewMethods>()

    private fun resolveCustomMethods(cls: Class<*>): CustomTextViewMethods {
        return customMethodCache.computeIfAbsent(cls) { c ->
            fun findMethod(name: String, vararg params: Class<*>): Method? {
                return try {
                    c.getMethod(name, *params).apply { isAccessible = true }
                } catch (_: Throwable) {
                    var cur: Class<*>? = c
                    while (cur != null && cur != View::class.java && cur != Any::class.java) {
                        try {
                            return cur.getDeclaredMethod(name, *params).apply { isAccessible = true }
                        } catch (_: Throwable) {
                        }
                        cur = cur.superclass
                    }
                    null
                }
            }
            CustomTextViewMethods(
                getPaint = findMethod("getPaint"),
                setTextSize2 = findMethod("setTextSize", Int::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!),
                setTextSize1 = findMethod("setTextSize", Float::class.javaPrimitiveType!!),
                getTextSize = findMethod("getTextSize"),
                setTypeface = findMethod("setTypeface", Typeface::class.java)
            )
        }
    }

    private fun isCustomWeChatTextViewName(clsName: String): Boolean =
        clsName.endsWith("NoMeasuredTextView") ||
            clsName.contains("MMNeat7extView") ||
            clsName.endsWith("NeatTextView")

    private fun isPureDefaultNoOp(): Boolean =
        !everModifiedFontOrScale &&
            activeTypeface == null &&
            activeStyle == DxConfig.FONT_DEFAULT &&
            activeFontScalePct == 100

    private object NullTypefaceSentinel

    fun markSkipFontScale(view: View) {
        view.setTag(TAG_SKIP_FONT_SCALE, java.lang.Boolean.TRUE)
    }

    fun currentFontScalePct(): Int =
        (configRef?.getFontScalePct() ?: activeFontScalePct).coerceIn(80, 130)

    fun currentFontScaleFactor(): Float = currentFontScalePct() / 100f

    fun currentUiScalePct(): Int =
        (configRef?.getUiScalePct() ?: activeUiScalePct).coerceIn(80, 125)

    fun currentUiScaleFactor(): Float = currentUiScalePct() / 100f

    fun currentEffectiveScalePct(): Int = currentFontScalePct()

    internal fun computeScaledTextSizePx(basePx: Float, scalePct: Int): Float {
        if (basePx <= 0f || !basePx.isFinite()) return basePx
        val clamped = scalePct.coerceIn(80, 130)
        if (clamped == 100) return basePx
        return (basePx * (clamped / 100f)).coerceIn(6f, 360f)
    }

    private fun shouldSkipFontScale(view: View): Boolean {
        if (view.getTag(TAG_SKIP_FONT_SCALE) == java.lang.Boolean.TRUE) return true
        if (view.contentDescription?.toString() == "dx_font_scale_preview") return true
        var parent = view.parent
        var hops = 0
        while (parent is View && hops++ < 6) {
            if (parent.getTag(TAG_SKIP_FONT_SCALE) == java.lang.Boolean.TRUE) return true
            parent = parent.parent
        }
        return false
    }

    fun install(
        context: Context,
        @Suppress("UNUSED_PARAMETER") loader: ModuleAssetLoader,
        config: DxConfig,
        hooker: DxHooker
    ) {
        appContext = context.applicationContext ?: context
        configRef = config
        activeFontScalePct = config.getFontScalePct()
        activeUiScalePct = config.getUiScalePct()
        reloadActiveFont(config.getAppFontStyle())
        if (activeTypeface != null || activeFontScalePct != 100) {
            everModifiedFontOrScale = true
        }

        if (hooksInstalled) return
        hooksInstalled = true
        hooker.registerOwnerResetCallback(OWNER_KEY) { hooksInstalled = false }

        try {
            val setTf2 = TextView::class.java.getDeclaredMethod(
                "setTypeface",
                Typeface::class.java,
                Int::class.javaPrimitiveType
            )
            setTf2.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.font.textview-set-tf2", setTf2) { chain ->
                val custom = activeTypeface
                if (custom != null && inFontApply.get() != true) {
                    val tv = chain.thisObject as? TextView
                    val orig = chain.args.getOrNull(0) as? Typeface
                    val style = (chain.args.getOrNull(1) as? Number)?.toInt() ?: Typeface.NORMAL
                    if (tv != null && tv.getTag(TAG_KEY_ORIG_TF) == null) {
                        tv.setTag(TAG_KEY_ORIG_TF, orig ?: NullTypefaceSentinel)
                    }
                    inFontApply.set(true)
                    try {
                        val styled = styledTypefaces[style and 3] ?: custom
                        return@hook chain.proceed(arrayOf<Any?>(styled, style))
                    } finally {
                        inFontApply.set(false)
                    }
                }
                chain.proceed()
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "TextView.setTypeface(tf, style) hook skipped: ${t.message}")
        }

        try {
            val setTf1 = TextView::class.java.getDeclaredMethod("setTypeface", Typeface::class.java)
            setTf1.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.font.textview-set-tf1", setTf1) { chain ->
                val custom = activeTypeface
                if (custom != null && inFontApply.get() != true) {
                    val tv = chain.thisObject as? TextView
                    val orig = chain.args.getOrNull(0) as? Typeface
                    if (tv != null && tv.getTag(TAG_KEY_ORIG_TF) == null) {
                        tv.setTag(TAG_KEY_ORIG_TF, orig ?: NullTypefaceSentinel)
                    }
                    inFontApply.set(true)
                    try {
                        val origStyle = orig?.style ?: Typeface.NORMAL
                        val styled = styledTypefaces[origStyle and 3] ?: custom
                        return@hook chain.proceed(arrayOf<Any?>(styled))
                    } finally {
                        inFontApply.set(false)
                    }
                }
                chain.proceed()
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "TextView.setTypeface(tf) hook skipped: ${t.message}")
        }

        try {
            val setSize2 = TextView::class.java.getDeclaredMethod(
                "setTextSize",
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType
            )
            setSize2.isAccessible = true
            hooker.hook(OWNER_KEY, "dx.font.textview-set-size2", setSize2) { chain ->
                if (inTextSizeApply.get() != true && !isPureDefaultNoOp()) {
                    val tv = chain.thisObject as? TextView
                    val unit = (chain.args.getOrNull(0) as? Number)?.toInt()
                    val rawSize = (chain.args.getOrNull(1) as? Number)?.toFloat()
                    if (tv != null && unit != null && rawSize != null && rawSize > 0f && rawSize.isFinite()) {
                        val scalePct = currentEffectiveScalePct()
                        val dm = tv.resources?.displayMetrics
                        if (dm != null && !shouldSkipFontScale(tv)) {
                            val basePx = TypedValue.applyDimension(unit, rawSize, dm)
                            if (basePx > 0f && basePx.isFinite()) {
                                if (scalePct != 100) {
                                    tv.setTag(TAG_BASE_TEXT_SIZE_PX, basePx)
                                    tv.setTag(TAG_APPLIED_FONT_SCALE_PCT, scalePct)
                                    val scaledSize = rawSize * (scalePct / 100f)
                                    inTextSizeApply.set(true)
                                    try {
                                        return@hook chain.proceed(arrayOf<Any?>(unit, scaledSize))
                                    } finally {
                                        inTextSizeApply.set(false)
                                    }
                                } else if (tv.getTag(TAG_BASE_TEXT_SIZE_PX) != null) {
                                    tv.setTag(TAG_BASE_TEXT_SIZE_PX, null)
                                    tv.setTag(TAG_APPLIED_FONT_SCALE_PCT, null)
                                }
                            }
                        }
                    }
                }
                chain.proceed()
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "TextView.setTextSize(unit, size) hook skipped: ${t.message}")
        }

        try {
            DxActivityLifecycleHub.ensureInstalled(hooker)
            DxActivityLifecycleHub.registerOnResume(
                id = "infra.font_manager",
                priority = DxActivityLifecycleHub.PRIORITY_THEME
            ) { act ->
                if (act.javaClass.name.startsWith("com.tencent.mm.")) {
                    trackedActivities.add(act)
                    if (!isPureDefaultNoOp()) {
                        act.window?.decorView?.post {
                            try {
                                if (!act.isFinishing && !act.isDestroyed) {
                                    act.window?.decorView?.let { applyToViewTree(it, force = false) }
                                }
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "Activity.onResume font hook skipped: ${t.message}")
        }

        DxLog.i(
            TAG,
            "DxFontManager installed (activeStyle=$activeStyle, fontScalePct=$activeFontScalePct, uiScalePct=$activeUiScalePct, customLoaded=${activeTypeface != null})"
        )
    }

    fun currentStyle(): String = activeStyle

    fun currentTypeface(): Typeface? = activeTypeface

    fun styleDisplayName(style: String): String = when {
        style.startsWith(DxConfig.FONT_CUSTOM_PREFIX) -> {
            val fn = style.removePrefix(DxConfig.FONT_CUSTOM_PREFIX)
            fn.substringBeforeLast('.').ifBlank { fn }
        }
        else -> "系统默认"
    }

    private fun permanentFontDir(ctx: Context): File =
        File(ctx.filesDir, "dx_fonts").apply { mkdirs() }

    private fun customFontsDir(ctx: Context): File =
        File(permanentFontDir(ctx), "custom").apply { mkdirs() }

    fun listSavedCustomFonts(ctx: Context? = appContext): List<SavedCustomFont> {
        val c = ctx ?: return emptyList()
        val dir = customFontsDir(c)
        val files = dir.listFiles()?.filter {
            it.isFile && it.length() > 1024L &&
                (it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true) || it.name.endsWith(".ttc", true))
        }?.sortedBy { it.name.lowercase() } ?: return emptyList()
        return files.map { f ->
            SavedCustomFont(
                styleId = DxConfig.FONT_CUSTOM_PREFIX + f.name,
                displayName = f.name.substringBeforeLast('.').ifBlank { f.name },
                fileName = f.name,
                sizeKb = (f.length() / 1024L).coerceAtLeast(1L)
            )
        }
    }

    fun importCustomFontFromUri(ctx: Context, uri: Uri): Pair<String?, String> {
        val appCtx = ctx.applicationContext ?: ctx
        appContext = appCtx
        val dir = customFontsDir(appCtx)
        val rawName = queryDisplayName(appCtx, uri) ?: "custom_font_${System.currentTimeMillis()}.ttf"
        val ext = rawName.substringAfterLast('.', "ttf").lowercase().let {
            if (it == "ttf" || it == "otf" || it == "ttc") it else "ttf"
        }
        val base = rawName.substringBeforeLast('.')
            .replace(Regex("[^\\p{L}\\p{N}_\\- .]"), "_")
            .trim()
            .take(40)
            .ifBlank { "custom_font" }
        val finalName = "$base.$ext"
        val tmpFile = File(dir, "$finalName.tmp")
        val outFile = File(dir, finalName)

        return try {
            val ins = appCtx.contentResolver.openInputStream(uri)
                ?: return null to "无法读取所选字体文件"
            ins.use { input ->
                FileOutputStream(tmpFile).use { fos ->
                    input.copyTo(fos, 65536)
                }
            }
            if (!tmpFile.isFile || tmpFile.length() < 4096L) {
                tmpFile.delete()
                return null to "所选文件过小，不是有效的字体文件"
            }
            val hdr = ByteArray(4)
            tmpFile.inputStream().use { it.read(hdr) }
            val validMagic = (hdr[0] == 0x00.toByte() && hdr[1] == 0x01.toByte() && hdr[2] == 0x00.toByte() && hdr[3] == 0x00.toByte()) ||
                (hdr[0] == 'O'.code.toByte() && hdr[1] == 'T'.code.toByte() && hdr[2] == 'T'.code.toByte() && hdr[3] == 'O'.code.toByte()) ||
                (hdr[0] == 't'.code.toByte() && hdr[1] == 't'.code.toByte() && hdr[2] == 'c'.code.toByte() && hdr[3] == 'f'.code.toByte()) ||
                (hdr[0] == 't'.code.toByte() && hdr[1] == 'r'.code.toByte() && hdr[2] == 'u'.code.toByte() && hdr[3] == 'e'.code.toByte())
            if (!validMagic) {
                tmpFile.delete()
                return null to "文件格式不支持，请选择 .ttf / .otf / .ttc 字体文件"
            }
            val tf = try {
                Typeface.createFromFile(tmpFile)
            } catch (t: Throwable) {
                tmpFile.delete()
                return null to "字体解析失败：${t.message}"
            }
            if (outFile.exists()) outFile.delete()
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
            val styleId = DxConfig.FONT_CUSTOM_PREFIX + finalName
            val finalTf = try { Typeface.createFromFile(outFile) } catch (_: Throwable) { tf }
            typefaceCache[styleId] = finalTf
            DxLog.i(TAG, "Imported custom font: $finalName (${outFile.length() / 1024} KB)")
            styleId to "已导入并保存字体：$base"
        } catch (t: Throwable) {
            try { tmpFile.delete() } catch (_: Throwable) {}
            DxLog.e(TAG, "Import custom font failed: ${t.message}", t)
            null to "导入字体失败：${t.message}"
        }
    }

    fun deleteCustomFont(styleId: String, ctx: Context? = appContext): Boolean {
        if (!styleId.startsWith(DxConfig.FONT_CUSTOM_PREFIX)) return false
        val c = ctx ?: return false
        val fn = styleId.removePrefix(DxConfig.FONT_CUSTOM_PREFIX)
        val f = File(customFontsDir(c), fn)
        typefaceCache.remove(styleId)
        val ok = !f.exists() || f.delete()
        if (activeStyle == styleId) {
            configRef?.setAppFontStyle(DxConfig.FONT_DEFAULT)
            onFontSettingChanged(DxConfig.FONT_DEFAULT)
        }
        return ok
    }

    private fun queryDisplayName(ctx: Context, uri: Uri): String? {
        return try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Throwable) {
            uri.lastPathSegment?.substringAfterLast('/')
        }
    }

    fun resolveTypeface(style: String): Typeface? {
        if (!style.startsWith(DxConfig.FONT_CUSTOM_PREFIX)) return null
        typefaceCache[style]?.let { return it }
        val ctx = appContext ?: return null
        val fn = style.removePrefix(DxConfig.FONT_CUSTOM_PREFIX)
        val f = File(customFontsDir(ctx), fn)
        if (f.isFile && f.length() > 1024L) {
            return try {
                val tf = Typeface.createFromFile(f)
                typefaceCache[style] = tf
                tf
            } catch (t: Throwable) {
                DxLog.w(TAG, "Failed loading custom font $fn: ${t.message}")
                null
            }
        }
        return null
    }

    private fun updateActiveTypeface(tf: Typeface?) {
        activeTypeface = tf
        if (tf == null) {
            styledTypefaces = arrayOfNulls(4)
            return
        }
        val arr = arrayOfNulls<Typeface>(4)
        arr[Typeface.NORMAL] = tf
        arr[Typeface.BOLD] = try { Typeface.create(tf, Typeface.BOLD) } catch (_: Throwable) { tf }
        arr[Typeface.ITALIC] = try { Typeface.create(tf, Typeface.ITALIC) } catch (_: Throwable) { tf }
        arr[Typeface.BOLD_ITALIC] = try { Typeface.create(tf, Typeface.BOLD_ITALIC) } catch (_: Throwable) { tf }
        styledTypefaces = arr
    }

    private fun reloadActiveFont(style: String) {
        activeStyle = style
        updateActiveTypeface(resolveTypeface(style))
    }

    fun onFontSettingChanged(style: String, extraRoot: View? = null) {
        everModifiedFontOrScale = true
        reloadActiveFont(style)
        configRef?.let {
            activeFontScalePct = it.getFontScalePct()
            activeUiScalePct = it.getUiScalePct()
        }
        try {
            DxHostBaseSdk.recordFontDiagnostics(
                fontLabel = styleDisplayName(style),
                metricsCalibrated = activeTypeface != null
            )
        } catch (_: Throwable) {
        }
        extraRoot?.let { applyToViewTree(it, force = true) }
        refreshTrackedActivities(force = true)
    }

    fun onFontScaleChanged(scalePct: Int, extraRoot: View? = null) {
        everModifiedFontOrScale = true
        activeFontScalePct = scalePct.coerceIn(80, 130)
        configRef?.let { activeUiScalePct = it.getUiScalePct() }
        extraRoot?.let { applyToViewTree(it, force = true) }
        refreshTrackedActivities(force = true)
    }

    fun onUiScaleChanged(uiScalePct: Int, @Suppress("UNUSED_PARAMETER") extraRoot: View? = null) {
        activeUiScalePct = uiScalePct.coerceIn(80, 125)
    }

    private fun refreshTrackedActivities(force: Boolean = true) {
        val acts = synchronized(trackedActivities) { trackedActivities.toList() }
        for (act in acts) {
            if (!act.isFinishing && !act.isDestroyed) {
                act.runOnUiThread {
                    try {
                        act.window?.decorView?.let { applyToViewTree(it, force = force) }
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    fun applyToTextView(tv: TextView, applyScale: Boolean = true) {

        if (isPureDefaultNoOp()) return

        val target = activeTypeface
        if (target != null) {
            val dp = tv.resources.displayMetrics.density
            val isCompactSingleLine = tv.maxLines == 1 && tv.height in 1..(44f * dp).roundToInt()
            if (isCompactSingleLine && tv.includeFontPadding) {
                tv.includeFontPadding = false
            }
            val styleKey = activeStyle
            if (tv.getTag(TAG_KEY_FONT_APPLIED) != styleKey) {
                if (tv.getTag(TAG_KEY_ORIG_TF) == null) {
                    tv.setTag(TAG_KEY_ORIG_TF, tv.typeface ?: NullTypefaceSentinel)
                }
                val prevStyle = tv.typeface?.style ?: Typeface.NORMAL
                inFontApply.set(true)
                try {
                    tv.setTypeface(target, prevStyle)
                    tv.setTag(TAG_KEY_FONT_APPLIED, styleKey)
                    tv.requestLayout()
                } finally {
                    inFontApply.set(false)
                }
            }
        } else {
            val saved = tv.getTag(TAG_KEY_ORIG_TF)
            if (saved != null) {
                inFontApply.set(true)
                try {
                    tv.typeface = if (saved === NullTypefaceSentinel) null else saved as? Typeface
                    tv.setTag(TAG_KEY_ORIG_TF, null)
                    tv.setTag(TAG_KEY_FONT_APPLIED, null)
                    tv.requestLayout()
                } finally {
                    inFontApply.set(false)
                }
            }
        }

        if (applyScale) {
            applyFontScaleToTextView(tv)
        }
    }

    private fun applyFontScaleToTextView(tv: TextView) {
        if (inTextSizeApply.get() == true) return
        if (shouldSkipFontScale(tv)) return
        val scalePct = currentEffectiveScalePct()
        val savedBase = tv.getTag(TAG_BASE_TEXT_SIZE_PX) as? Float
        val appliedPct = tv.getTag(TAG_APPLIED_FONT_SCALE_PCT) as? Int

        if (scalePct == 100) {
            if (savedBase != null && savedBase > 0f && appliedPct != null && appliedPct != 100) {
                inTextSizeApply.set(true)
                try {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, savedBase)
                    tv.requestLayout()
                } finally {
                    inTextSizeApply.set(false)
                }
            }
            if (savedBase != null || appliedPct != null) {
                tv.setTag(TAG_BASE_TEXT_SIZE_PX, null)
                tv.setTag(TAG_APPLIED_FONT_SCALE_PCT, null)
            }
            return
        }

        val currentPx = tv.textSize
        if (currentPx <= 0f || !currentPx.isFinite()) return

        val basePx = if (savedBase != null && savedBase > 0f && appliedPct != null) {
            val expectedPrevPx = computeScaledTextSizePx(savedBase, appliedPct)
            if (abs(currentPx - expectedPrevPx) <= 0.75f) savedBase else currentPx
        } else {
            currentPx
        }

        val targetPx = computeScaledTextSizePx(basePx, scalePct)
        if (appliedPct == scalePct && abs(currentPx - targetPx) <= 0.5f) {
            return
        }

        tv.setTag(TAG_BASE_TEXT_SIZE_PX, basePx)
        tv.setTag(TAG_APPLIED_FONT_SCALE_PCT, scalePct)
        inTextSizeApply.set(true)
        try {
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetPx)
            tv.requestLayout()
        } finally {
            inTextSizeApply.set(false)
        }
    }

    fun applyToCustomTextView(v: View, applyScale: Boolean = true) {

        if (isPureDefaultNoOp()) return
        val clsName = v.javaClass.name
        if (!isCustomWeChatTextViewName(clsName)) return
        try {
            val methods = resolveCustomMethods(v.javaClass)
            val paint = methods.getPaint?.invoke(v) as? TextPaint
            var layoutChanged = false

            val target = activeTypeface
            if (target != null) {
                val styleKey = activeStyle
                if (v.getTag(TAG_KEY_FONT_APPLIED) != styleKey || (paint != null && paint.typeface !== target)) {
                    if (v.getTag(TAG_KEY_ORIG_TF) == null) {
                        v.setTag(TAG_KEY_ORIG_TF, paint?.typeface ?: NullTypefaceSentinel)
                    }
                    if (methods.setTypeface != null) {
                        try { methods.setTypeface.invoke(v, target) } catch (_: Throwable) {}
                    }
                    if (paint != null) {
                        paint.typeface = target
                    }
                    v.setTag(TAG_KEY_FONT_APPLIED, styleKey)
                    layoutChanged = true
                }
            } else {
                val saved = v.getTag(TAG_KEY_ORIG_TF)
                if (saved != null) {
                    val origTf = if (saved === NullTypefaceSentinel) null else saved as? Typeface
                    if (methods.setTypeface != null) {
                        try { methods.setTypeface.invoke(v, origTf) } catch (_: Throwable) {}
                    }
                    if (paint != null) {
                        paint.typeface = origTf
                    }
                    v.setTag(TAG_KEY_ORIG_TF, null)
                    v.setTag(TAG_KEY_FONT_APPLIED, null)
                    layoutChanged = true
                }
            }

            if (applyScale && !shouldSkipFontScale(v)) {
                val scalePct = currentEffectiveScalePct()
                val savedBase = v.getTag(TAG_BASE_TEXT_SIZE_PX) as? Float
                val appliedPct = v.getTag(TAG_APPLIED_FONT_SCALE_PCT) as? Int
                if (scalePct == 100) {
                    if (savedBase != null && savedBase > 0f && appliedPct != null && appliedPct != 100) {
                        applyCustomViewTextSizePx(v, paint, methods, savedBase)
                        layoutChanged = true
                    }
                    if (savedBase != null || appliedPct != null) {
                        v.setTag(TAG_BASE_TEXT_SIZE_PX, null)
                        v.setTag(TAG_APPLIED_FONT_SCALE_PCT, null)
                    }
                } else {
                    val currentPx = (methods.getTextSize?.let {
                        try { (it.invoke(v) as? Number)?.toFloat() } catch (_: Throwable) { null }
                    }?.takeIf { it > 0f && it.isFinite() }) ?: paint?.textSize ?: 0f
                    if (currentPx > 0f && currentPx.isFinite()) {
                        val basePx = if (savedBase != null && savedBase > 0f && appliedPct != null) {
                            val expectedPrev = computeScaledTextSizePx(savedBase, appliedPct)
                            if (abs(currentPx - expectedPrev) <= 0.75f) savedBase else currentPx
                        } else {
                            currentPx
                        }
                        val targetPx = computeScaledTextSizePx(basePx, scalePct)
                        if (appliedPct != scalePct || abs(currentPx - targetPx) > 0.5f) {
                            v.setTag(TAG_BASE_TEXT_SIZE_PX, basePx)
                            v.setTag(TAG_APPLIED_FONT_SCALE_PCT, scalePct)
                            applyCustomViewTextSizePx(v, paint, methods, targetPx)
                            layoutChanged = true
                        }
                    }
                }
            }

            if (layoutChanged) {
                v.requestLayout()
                v.invalidate()
            }
        } catch (_: Throwable) {
        }
    }

    private fun applyCustomViewTextSizePx(
        v: View,
        paint: TextPaint?,
        methods: CustomTextViewMethods,
        targetPx: Float
    ) {
        val m2 = methods.setTextSize2
        if (m2 != null) {
            try {
                inTextSizeApply.set(true)
                try {
                    m2.invoke(v, TypedValue.COMPLEX_UNIT_PX, targetPx)
                } finally {
                    inTextSizeApply.set(false)
                }
                if (paint != null && abs(paint.textSize - targetPx) > 0.5f) {
                    paint.textSize = targetPx
                }
                return
            } catch (_: Throwable) {
            }
        }
        val m1 = methods.setTextSize1
        if (m1 != null) {
            try {
                inTextSizeApply.set(true)
                try {
                    m1.invoke(v, targetPx)
                } finally {
                    inTextSizeApply.set(false)
                }
                if (paint != null && abs(paint.textSize - targetPx) > 0.5f) {
                    paint.textSize = targetPx
                }
                return
            } catch (_: Throwable) {
            }
        }
        if (paint != null) {
            paint.textSize = targetPx
        }
    }

    fun applyToViewTree(root: View, depth: Int = 0, applyScale: Boolean = true, force: Boolean = false) {

        if (isPureDefaultNoOp()) return
        if (depth == 0 && !force) {
            val now = SystemClock.uptimeMillis()
            val prev = lastTreeSweepMs[root]
            if (prev != null && (now - prev) < TREE_SWEEP_THROTTLE_MS) return
            lastTreeSweepMs[root] = now
        }
        if (depth > 36) return
        val effectiveScale = applyScale && root.getTag(TAG_SKIP_FONT_SCALE) != java.lang.Boolean.TRUE
        if (root is TextView) {
            applyToTextView(root, applyScale = effectiveScale)
            return
        }
        val clsName = root.javaClass.name
        if (isCustomWeChatTextViewName(clsName)) {
            applyToCustomTextView(root, applyScale = effectiveScale)
            return
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i) ?: continue
                applyToViewTree(c, depth + 1, effectiveScale, force = true)
            }
        } else {
            if (clsName.startsWith("com.example.dx.")) {
                root.invalidate()
            }
        }
    }
}
