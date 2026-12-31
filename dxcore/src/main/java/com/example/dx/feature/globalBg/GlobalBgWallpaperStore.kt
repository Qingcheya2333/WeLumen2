package com.example.dx.feature.globalBg

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.os.Build
import android.widget.Toast
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import com.example.dx.anchor.ModuleAssetLoader
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import com.example.dx.feature.personal.MePersonalHubEngine
import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk
import com.example.dx.infra.DxFontManager
import com.example.dx.infra.DxLog
import com.example.dx.infra.DxThemePackEngine
import com.example.dx.infra.FeatureState
import java.io.File
import java.util.Collections
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal object GlobalBgWallpaperStore {
    private const val TAG = "GlobalBg"
    private const val ASSET_PAPER_BASE = "backgrounds/paper_base.jpg"
    private const val CUSTOM_WALLPAPER_FILENAME = "custom_wallpaper.jpg"
    private val preBlurredWallpaperCache: MutableMap<String, Bitmap> =
        Collections.synchronizedMap(object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 3
        })

    internal fun computeBlurDownsampleSpec(srcW: Int, srcH: Int, blurLevel: Int): Triple<Int, Int, Float> {
        val clamped = blurLevel.coerceIn(1, 100)
        val maxLongSide = if (clamped >= 25) 720f else 1280f
        val srcMax = max(srcW, srcH).coerceAtLeast(1).toFloat()
        val downScale = min(1f, maxLongSide / srcMax)
        val sw = (srcW * downScale).roundToInt().coerceAtLeast(32)
        val sh = (srcH * downScale).roundToInt().coerceAtLeast(32)
        return Triple(sw, sh, downScale)
    }

    internal fun getOrBuildPreBlurredWallpaper(src: Bitmap, blurLevel: Int): Bitmap {
        if (src.isRecycled || blurLevel <= 0) return src
        val clamped = blurLevel.coerceIn(1, 100)
        val key = "${System.identityHashCode(src)}:${src.width}x${src.height}:$clamped"
        preBlurredWallpaperCache[key]?.let { if (!it.isRecycled) return it }

        return try {
            val (sw, sh, downScale) = computeBlurDownsampleSpec(src.width, src.height, clamped)
            val down = Bitmap.createScaledBitmap(src, sw, sh, true)
            val work = if (down.config == Bitmap.Config.ARGB_8888 && down.isMutable) {
                down
            } else {
                val copy = down.copy(Bitmap.Config.ARGB_8888, true)
                if (down !== src) down.recycle()
                copy
            }
            val rDp = DxConfig.wallpaperBlurRadiusDp(clamped)
            val radius = (rDp * 2.4f * downScale).roundToInt().coerceIn(1, 32)
            fastSeparableBoxBlur(work, radius, passes = 3)
            preBlurredWallpaperCache[key] = work
            work
        } catch (_: Throwable) {
            src
        }
    }

    internal fun fastSeparableBoxBlur(bmp: Bitmap, radius: Int, passes: Int = 3) {
        val w = bmp.width
        val h = bmp.height
        if (w <= 2 || h <= 2 || radius <= 0) return
        val r = radius.coerceAtMost((min(w, h) - 1) / 2).coerceAtLeast(1)
        val pixels = IntArray(w * h)
        val tmp = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val div = r * 2 + 1

        repeat(passes.coerceIn(1, 3)) {

            for (y in 0 until h) {
                val rowOff = y * w
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -r..r) {
                    val c = pixels[rowOff + i.coerceIn(0, w - 1)]
                    rSum += (c ushr 16) and 0xFF
                    gSum += (c ushr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (x in 0 until w) {
                    tmp[rowOff + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                    val addC = pixels[rowOff + (x + r + 1).coerceAtMost(w - 1)]
                    val remC = pixels[rowOff + (x - r).coerceAtLeast(0)]
                    rSum += ((addC ushr 16) and 0xFF) - ((remC ushr 16) and 0xFF)
                    gSum += ((addC ushr 8) and 0xFF) - ((remC ushr 8) and 0xFF)
                    bSum += (addC and 0xFF) - (remC and 0xFF)
                }
            }

            for (x in 0 until w) {
                var rSum = 0
                var gSum = 0
                var bSum = 0
                for (i in -r..r) {
                    val c = tmp[i.coerceIn(0, h - 1) * w + x]
                    rSum += (c ushr 16) and 0xFF
                    gSum += (c ushr 8) and 0xFF
                    bSum += c and 0xFF
                }
                for (y in 0 until h) {
                    pixels[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                    val addC = tmp[(y + r + 1).coerceAtMost(h - 1) * w + x]
                    val remC = tmp[(y - r).coerceAtLeast(0) * w + x]
                    rSum += ((addC ushr 16) and 0xFF) - ((remC ushr 16) and 0xFF)
                    gSum += ((addC ushr 8) and 0xFF) - ((remC ushr 8) and 0xFF)
                    bSum += (addC and 0xFF) - (remC and 0xFF)
                }
            }
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    internal class CachedMonet(
        val presetId: String,
        val dark: Boolean,
        val sysAccentSample: Int,
        val customSeed: Int,
        val semanticSig: Int,
        val scheme: MaterialMonetScheme
    )

    @Volatile
    internal var cachedMonet: CachedMonet? = null

    @Volatile
    private var cachedPaperBase: Bitmap? = null

    @Volatile
    private var pendingWallpaperPickerCallback: ((Int) -> Unit)? = null

    @Volatile
    private var pendingWallpaperPickerConfig: DxConfig? = null

    @Volatile
    private var pendingBubblePickerCallback: (() -> Unit)? = null

    @Volatile
    private var pendingBubblePickerDataDir: File? = null

    @Volatile
    private var pendingFontPickerCallback: ((String) -> Unit)? = null

    @Volatile
    private var pendingFontPickerConfig: DxConfig? = null

    @Volatile
    private var pendingThemePackCallback: ((Boolean, String) -> Unit)? = null

    @Volatile
    private var pendingThemePackActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var cachedMonetBg: Pair<String, Bitmap>? = null

    fun backgroundsDir(baseDir: File?): File? = baseDir?.let { File(it, "backgrounds") }

    fun reloadBackground(
        assetLoader: ModuleAssetLoader? = GlobalBgFeature.lastAssetLoader,
        dataDir: File? = GlobalBgFeature.lastDataDir
    ): GlobalBgFeature.Companion.BgPack? {
        if (assetLoader != null) GlobalBgFeature.lastAssetLoader = assetLoader
        if (dataDir != null) GlobalBgFeature.lastDataDir = dataDir

        val dir = backgroundsDir(GlobalBgFeature.lastDataDir)
        if (dir != null && !dir.exists()) {
            try {
                dir.mkdirs()
            } catch (_: Throwable) {
            }
        }

        val customFile = resolveCustomWallpaperFile(GlobalBgFeature.lastConfig, dir)
        preBlurredWallpaperCache.clear()
        cachedMonetBg = null
        val pack = if (customFile != null) {
            val bmp = decodeSampledFile(customFile, 1440, 3200)
            if (bmp != null) GlobalBgFeature.Companion.BgPack(bmp, "自定义(${customFile.name})", createBlurredWallpaper(bmp)) else null
        } else {
            val bmp = loadPaperBaseBitmap(GlobalBgFeature.lastAssetLoader)
            if (bmp != null) GlobalBgFeature.Companion.BgPack(bmp, "内置皱纸原图", createBlurredWallpaper(bmp)) else null
        }

        if (pack != null) {
            GlobalBgFeature.currentPack = pack
            DxLog.i(TAG, "Loaded global background: ${pack.sourceLabel} (${pack.bitmap.width}x${pack.bitmap.height})")
        } else {
            DxLog.e(TAG, "Failed loading global background (custom=${customFile?.name})")
        }
        return pack
    }

    private fun resolveCustomWallpaperFile(config: DxConfig?, dir: File?): File? {
        val configured = config?.getCustomWallpaperPath().orEmpty()
        if (configured.isNotBlank()) {
            val f = File(configured)
            if (f.isFile && f.length() > 1024L) return f
        }
        if (dir != null && dir.isDirectory) {
            val managed = File(dir, CUSTOM_WALLPAPER_FILENAME)
            if (managed.isFile && managed.length() > 1024L) return managed
        }
        return findCustomBgFile(dir)
    }

    private fun loadPaperBaseBitmap(assetLoader: ModuleAssetLoader? = GlobalBgFeature.lastAssetLoader): Bitmap? {
        val cached = cachedPaperBase
        if (cached != null && !cached.isRecycled) return cached
        val loader = assetLoader ?: GlobalBgFeature.lastAssetLoader ?: return null
        val bytes = loader.readAssetBytes(ASSET_PAPER_BASE) ?: return null
        val bmp = decodeSampledBytes(bytes, 1080, 2400) ?: return null
        cachedPaperBase = bmp
        return bmp
    }

    internal fun hasCustomWallpaper(config: DxConfig?, dataDir: File? = GlobalBgFeature.lastDataDir): Boolean =
        resolveCustomWallpaperFile(config, backgroundsDir(dataDir)) != null

    internal fun loadCustomWallpaperThumbnail(config: DxConfig?, dataDir: File? = GlobalBgFeature.lastDataDir): Bitmap? {
        val f = resolveCustomWallpaperFile(config, backgroundsDir(dataDir)) ?: return null
        return decodeSampledFile(f, 320, 320)
    }

    internal fun clearCustomWallpaper(config: DxConfig, dataDir: File? = GlobalBgFeature.lastDataDir) {
        val oldPath = config.getCustomWallpaperPath()
        if (oldPath.isNotBlank()) {
            try { File(oldPath).delete() } catch (_: Throwable) {}
        }
        backgroundsDir(dataDir)?.let { dir ->
            try {
                dir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name.startsWith("custom_wallpaper")) {
                        try { f.delete() } catch (_: Throwable) {}
                    }
                }
            } catch (_: Throwable) {
            }
        }
        config.setCustomWallpaperPath("")
        config.setCustomMonetSeed(0)
        cachedMonet = null
        cachedMonetBg = null
        preBlurredWallpaperCache.clear()
        reloadBackground(GlobalBgFeature.lastAssetLoader, dataDir ?: GlobalBgFeature.lastDataDir)
        GlobalBgFeature.refreshAllLiveActivities(config)
    }

    @Suppress("DEPRECATION")
    internal fun launchCustomWallpaperPicker(
        activity: Activity,
        config: DxConfig,
        dataDir: File? = GlobalBgFeature.lastDataDir,
        onApplied: (Int) -> Unit
    ) {
        if (dataDir != null) GlobalBgFeature.lastDataDir = dataDir
        GlobalBgFeature.lastConfig = config
        pendingWallpaperPickerConfig = config
        pendingWallpaperPickerCallback = onApplied

        val intents = ArrayList<Intent>(3)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intents.add(Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = "image/*"
            })
        }
        intents.add(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        })
        intents.add(Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        })

        for (intent in intents) {
            try {
                activity.startActivityForResult(intent, GlobalBgFeature.REQ_PICK_CUSTOM_WALLPAPER)
                return
            } catch (_: Throwable) {
            }
        }
        pendingWallpaperPickerCallback = null
        Toast.makeText(activity, "未能拉起系统相册选择器", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    internal fun launchBubblePicker(
        activity: Activity,
        isSend: Boolean,
        dataDir: File? = GlobalBgFeature.lastDataDir,
        onImported: () -> Unit
    ) {
        if (dataDir != null) GlobalBgFeature.lastDataDir = dataDir
        pendingBubblePickerDataDir = dataDir ?: GlobalBgFeature.lastDataDir
        pendingBubblePickerCallback = onImported
        val reqCode = if (isSend) GlobalBgFeature.REQ_PICK_BUBBLE_TO else GlobalBgFeature.REQ_PICK_BUBBLE_FROM
        val intents = listOf(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/png", "image/webp", "image/*"))
            },
            Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
        )
        for (intent in intents) {
            try {
                activity.startActivityForResult(intent, reqCode)
                return
            } catch (_: Throwable) {
            }
        }
        pendingBubblePickerCallback = null
        Toast.makeText(activity, "未能拉起系统文件/媒体选择器", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    internal fun launchCustomFontPicker(
        activity: Activity,
        config: DxConfig,
        onImported: (String) -> Unit
    ) {
        GlobalBgFeature.lastConfig = config
        pendingFontPickerConfig = config
        pendingFontPickerCallback = onImported
        val intents = listOf(
            Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/octet-stream", "*/*")
                )
            },
            Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
        )
        for (intent in intents) {
            try {
                activity.startActivityForResult(intent, GlobalBgFeature.REQ_PICK_CUSTOM_FONT)
                return
            } catch (_: Throwable) {
            }
        }
        pendingFontPickerCallback = null
        Toast.makeText(activity, "未能拉起系统文件管理器", Toast.LENGTH_SHORT).show()
    }

    @Suppress("DEPRECATION")
    internal fun launchThemePackPicker(
        activity: Activity,
        onResult: ((Boolean, String) -> Unit)? = null
    ): Boolean {
        runCatching { DxThemePackEngine.ensureV1DownloadThemesDir() }
        pendingThemePackCallback = onResult
        pendingThemePackActivityRef = WeakReference(activity)

        val openDocIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/zip", "application/octet-stream", "application/json", "text/plain", "*/*")
            )
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                putExtra(
                    DocumentsContract.EXTRA_INITIAL_URI,
                    Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload%2FDX_1")
                )
            }
        }
        val getContentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val intents = listOf(openDocIntent, getContentIntent)
        for (intent in intents) {
            try {
                activity.startActivityForResult(intent, GlobalBgFeature.REQ_PICK_THEME_PACK)
                return true
            } catch (_: Throwable) {
            }
        }
        pendingThemePackCallback = null
        pendingThemePackActivityRef = null
        Toast.makeText(activity, "未能拉起系统文件管理器", Toast.LENGTH_SHORT).show()
        return false
    }

    internal fun handleActivityResult(
        activity: Activity,
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ): Boolean = handleWallpaperPickerResult(activity, requestCode, resultCode, data)

    internal fun handleWallpaperPickerResult(
        activity: Activity,
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ): Boolean {
        if (requestCode == GlobalBgFeature.REQ_PICK_THEME_PACK) {
            val cb = pendingThemePackCallback
            val act = pendingThemePackActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: activity
            pendingThemePackCallback = null
            pendingThemePackActivityRef = null
            val uri: Uri? = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (resultCode != Activity.RESULT_OK || uri == null) return true
            val appCtx = act.applicationContext ?: act
            val cfg = GlobalBgFeature.lastConfig ?: DxConfig.fromContext(appCtx)
            val themesDir = File(FeatureState.resolveBaseDir(appCtx), "themes")
            Thread({
                val res = try {
                    DxThemePackEngine.importAndApplyThemeUri(appCtx, uri, cfg, themesDir)
                } catch (t: Throwable) {
                    DxThemePackEngine.ApplyThemeResult(
                        packId = "",
                        packName = "",
                        appliedFields = 0,
                        backupSnapshotCode = null,
                        summary = "导入主题包失败：${t.message ?: t.javaClass.simpleName}",
                        success = false,
                        errorMessage = t.message
                    )
                }
                if (res.success && res.mountedAssets?.wallpaperPath != null) {
                    cachedMonet = null
                    cachedMonetBg = null
                    preBlurredWallpaperCache.clear()
                    runCatching { reloadBackground(GlobalBgFeature.lastAssetLoader, GlobalBgFeature.lastDataDir) }
                }
                act.runOnUiThread {
                    if (res.success) {
                        runCatching { DxFontManager.onFontScaleChanged(cfg.getFontScalePct(), act.window?.decorView) }
                        runCatching { BubbleThemeFeature.refreshRedPacketCardStyle(cfg.isRedPacketTransparentEnabled()) }
                        runCatching { BubbleThemeFeature.refreshChatTextColors() }
                        runCatching { MePersonalHubEngine.refreshAllLiveActivities(cfg, force = true) }
                        if (cfg.isFeatureEnabled("global_bg")) {
                            runCatching { GlobalBgFeature.refreshAllLiveActivities(cfg) }
                        }
                    }
                    val msg = if (res.success) res.summary else (res.errorMessage ?: res.summary)
                    if (cb != null) {
                        cb.invoke(res.success, msg)
                    } else {
                        Toast.makeText(act, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }, "dx-theme-pack-import").start()
            return true
        }

        if (requestCode == GlobalBgFeature.REQ_PICK_BUBBLE_FROM || requestCode == GlobalBgFeature.REQ_PICK_BUBBLE_TO) {
            val cb = pendingBubblePickerCallback
            val appCtx = activity.applicationContext ?: activity
            val dir = pendingBubblePickerDataDir
                ?: GlobalBgFeature.lastDataDir
                ?: com.example.dx.infra.FeatureState.resolveBaseDir(appCtx)
            pendingBubblePickerCallback = null
            pendingBubblePickerDataDir = null
            val uri: Uri? = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (resultCode != Activity.RESULT_OK || uri == null) return true
            val isSend = (requestCode == GlobalBgFeature.REQ_PICK_BUBBLE_TO)
            Thread({
                val (ok, msg) = com.example.dx.feature.bubbleTheme.BubbleThemeFeature.importBubbleFromUri(
                    ctx = appCtx,
                    uri = uri,
                    isSend = isSend,
                    dataDir = dir,
                    assetLoader = GlobalBgFeature.lastAssetLoader
                )
                activity.runOnUiThread {
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                    if (ok) cb?.invoke()
                }
            }, "dx-bubble-import").start()
            return true
        }

        if (requestCode == GlobalBgFeature.REQ_PICK_CUSTOM_FONT) {
            val cb = pendingFontPickerCallback
            val cfg = pendingFontPickerConfig ?: GlobalBgFeature.lastConfig
            pendingFontPickerCallback = null
            pendingFontPickerConfig = null
            val uri: Uri? = data?.data ?: data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            if (resultCode != Activity.RESULT_OK || uri == null) return true
            val appCtx = activity.applicationContext ?: activity
            Thread({
                val (styleId, msg) = DxFontManager.importCustomFontFromUri(appCtx, uri)
                activity.runOnUiThread {
                    if (styleId != null && cfg != null) {
                        cfg.setAppFontStyle(styleId)
                        DxFontManager.onFontSettingChanged(styleId)
                        if (cfg.isFeatureEnabled("global_bg")) {
                            GlobalBgFeature.refreshAllLiveActivities(cfg)
                        }
                        cb?.invoke(styleId)
                    }
                    Toast.makeText(activity, msg, Toast.LENGTH_LONG).show()
                }
            }, "dx-font-import").start()
            return true
        }

        if (requestCode != GlobalBgFeature.REQ_PICK_CUSTOM_WALLPAPER) return false
        val cb = pendingWallpaperPickerCallback
        val cfg = pendingWallpaperPickerConfig ?: GlobalBgFeature.lastConfig
        pendingWallpaperPickerCallback = null
        pendingWallpaperPickerConfig = null

        val uri: Uri? = data?.data ?: run {
            val clip = data?.clipData
            if (clip != null && clip.itemCount > 0) clip.getItemAt(0)?.uri else null
        }
        if (resultCode != Activity.RESULT_OK || uri == null || cfg == null) {
            return true
        }
        val appCtx = activity.applicationContext
        val targetDir = backgroundsDir(GlobalBgFeature.lastDataDir)
            ?: File(appCtx.filesDir, "dx_backgrounds")

        Thread({
            try {
                if (!targetDir.exists()) targetDir.mkdirs()
                val decoded = decodeSampledUri(appCtx, uri, 1440, 3200)
                if (decoded == null) {
                    activity.runOnUiThread {
                        Toast.makeText(activity, "读取所选图片失败，请换一张图片重试", Toast.LENGTH_SHORT).show()
                    }
                    return@Thread
                }
                val stamp = System.currentTimeMillis()
                val outFile = File(targetDir, "custom_wallpaper_$stamp.jpg")
                FileOutputStream(outFile).use { fos ->
                    decoded.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                    fos.fd.sync()
                }

                try {
                    targetDir.listFiles()?.forEach { old ->
                        if (old.isFile && old.name.startsWith("custom_wallpaper") && old.absolutePath != outFile.absolutePath) {
                            try { old.delete() } catch (_: Throwable) {}
                        }
                    }
                } catch (_: Throwable) {
                }

                cfg.setCustomWallpaperPath(outFile.absolutePath)
                cfg.setCustomMonetSeed(0)

                cachedMonet = null
                preBlurredWallpaperCache.clear()
                cachedMonetBg = "custom:${outFile.absolutePath}:${outFile.lastModified()}:$stamp" to decoded
                GlobalBgFeature.currentPack = GlobalBgFeature.Companion.BgPack(decoded, "自定义壁纸", createBlurredWallpaper(decoded))
                DxLog.i(TAG, "Custom wallpaper applied (${decoded.width}x${decoded.height}) -> ${outFile.name}")

                activity.runOnUiThread {
                    if (cfg.isFeatureEnabled("global_bg")) {
                        GlobalBgFeature.refreshAllLiveActivities(cfg)
                    }
                    cb?.invoke(0)
                    Toast.makeText(activity, "已应用自定义壁纸", Toast.LENGTH_SHORT).show()
                }
            } catch (t: Throwable) {
                DxLog.e(TAG, "Custom wallpaper import failed: ${t.message}", t)
                activity.runOnUiThread {
                    Toast.makeText(activity, "导入壁纸失败：${t.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }, "dx-wallpaper-import").start()
        return true
    }

    private fun decodeSampledUri(ctx: Context, uri: Uri, reqW: Int, reqH: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)
                return android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                    val srcW = info.size.width
                    val srcH = info.size.height
                    if (srcW > 0 && srcH > 0 && (srcW > reqW || srcH > reqH)) {
                        val scale = min(reqW.toFloat() / srcW.toFloat(), reqH.toFloat() / srcH.toFloat())
                        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
                        val dstH = (srcH * scale).toInt().coerceAtLeast(1)
                        decoder.setTargetSize(dstW, dstH)
                    }
                }
            } catch (t: Throwable) {
                DxLog.w(TAG, "ImageDecoder decodeSampledUri fallback to BitmapFactory: ${t.message}")
            }
        }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                BitmapFactory.decodeStream(ins, null, bounds)
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            ctx.contentResolver.openInputStream(uri)?.use { ins ->
                BitmapFactory.decodeStream(ins, null, opts)
            }
        } catch (t: Throwable) {
            DxLog.w(TAG, "decodeSampledUri failed: ${t.message}")
            null
        }
    }

    private fun findCustomBgFile(dir: File?): File? {
        if (dir == null || !dir.isDirectory) return null
        for (name in listOf("bg.jpg", "bg.png", "bg.webp", "wallpaper.jpg", "wallpaper.png", "wallpaper.webp")) {
            val f = File(dir, name)
            if (f.isFile && f.length() > 1024L) return f
        }
        return null
    }

    private fun decodeSampledFile(file: File, reqW: Int, reqH: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (t: Throwable) {
            DxLog.w(TAG, "decodeSampledFile failed: ${t.message}")
            null
        }
    }

    private fun decodeSampledBytes(bytes: ByteArray, reqW: Int, reqH: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, reqW, reqH)
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (t: Throwable) {
            DxLog.w(TAG, "decodeSampledBytes failed: ${t.message}")
            null
        }
    }

    private fun computeInSampleSize(w: Int, h: Int, reqW: Int, reqH: Int): Int {
        var sample = 1
        if (w > 0 && h > 0) {
            while ((w / (sample * 2)) >= reqW && (h / (sample * 2)) >= reqH) {
                sample *= 2
            }
        }
        return sample
    }

    private fun createBlurredWallpaper(src: Bitmap): Bitmap? {
        return try {
            val sw = src.width
            val sh = src.height
            if (sw <= 0 || sh <= 0) return null
            val maxSide = 260f
            val scale = min(maxSide / sw, maxSide / sh).coerceAtMost(1f)
            val bw = (sw * scale).toInt().coerceAtLeast(16)
            val bh = (sh * scale).toInt().coerceAtLeast(16)
            val small = Bitmap.createScaledBitmap(src, bw, bh, true)
            val out = if (small.config == Bitmap.Config.ARGB_8888 && small.isMutable) {
                small
            } else {
                small.copy(Bitmap.Config.ARGB_8888, true).also {
                    if (small !== src) small.recycle()
                }
            }
            val pix = IntArray(bw * bh)
            val tmp = IntArray(bw * bh)
            out.getPixels(pix, 0, bw, 0, 0, bw, bh)
            val radius = 4
            val div = radius * 2 + 1
            repeat(2) {

                for (y in 0 until bh) {
                    val row = y * bw
                    var rSum = 0; var gSum = 0; var bSum = 0
                    for (dx in -radius..radius) {
                        val c = pix[row + dx.coerceIn(0, bw - 1)]
                        rSum += (c ushr 16) and 0xFF
                        gSum += (c ushr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                    for (x in 0 until bw) {
                        tmp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val rem = pix[row + (x - radius).coerceIn(0, bw - 1)]
                        val add = pix[row + (x + radius + 1).coerceIn(0, bw - 1)]
                        rSum += ((add ushr 16) and 0xFF) - ((rem ushr 16) and 0xFF)
                        gSum += ((add ushr 8) and 0xFF) - ((rem ushr 8) and 0xFF)
                        bSum += (add and 0xFF) - (rem and 0xFF)
                    }
                }

                for (x in 0 until bw) {
                    var rSum = 0; var gSum = 0; var bSum = 0
                    for (dy in -radius..radius) {
                        val c = tmp[dy.coerceIn(0, bh - 1) * bw + x]
                        rSum += (c ushr 16) and 0xFF
                        gSum += (c ushr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                    for (y in 0 until bh) {
                        pix[y * bw + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val rem = tmp[(y - radius).coerceIn(0, bh - 1) * bw + x]
                        val add = tmp[(y + radius + 1).coerceIn(0, bh - 1) * bw + x]
                        rSum += ((add ushr 16) and 0xFF) - ((rem ushr 16) and 0xFF)
                        gSum += ((add ushr 8) and 0xFF) - ((rem ushr 8) and 0xFF)
                        bSum += (add and 0xFF) - (rem and 0xFF)
                    }
                }
            }
            out.setPixels(pix, 0, bw, 0, 0, bw, bh)
            out
        } catch (t: Throwable) {
            DxLog.w(TAG, "createBlurredWallpaper failed: ${t.message}")
            null
        }
    }

    internal fun isNightMode(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    internal fun isDarkCardTheme(config: DxConfig? = GlobalBgFeature.lastConfig): Boolean = true

    private fun wantMonetDark(ctx: Context, config: DxConfig? = GlobalBgFeature.lastConfig): Boolean {
        return when (config?.getGlobalBgMonetMode() ?: DxConfig.MONET_MODE_DARK) {
            DxConfig.MONET_MODE_LIGHT -> false
            DxConfig.MONET_MODE_AUTO -> isNightMode(ctx)
            else -> true
        }
    }

    internal fun resolveMonetScheme(ctx: Context, config: DxConfig? = GlobalBgFeature.lastConfig): MaterialMonetScheme {
        val presetId = config?.getDotLineAccent() ?: DxConfig.ACCENT_INK
        val dark = wantMonetDark(ctx, config)
        try { DxHostBaseSdk.updateEffectiveDarkMode(dark) } catch (_: Throwable) {}
        val customSeed = if (presetId == DxConfig.ACCENT_CUSTOM_RGB) {
            config?.getDotLineCustomAccentRgb() ?: 0xFF2563EB.toInt()
        } else 0
        val semSig = MaterialMonetPalette.semanticColorSignature(dark)
        val cached = cachedMonet
        if (cached != null && cached.presetId == presetId && cached.dark == dark &&
            cached.customSeed == customSeed && cached.semanticSig == semSig
        ) {
            return cached.scheme
        }
        val built = MaterialMonetPalette.resolve(ctx, presetId, dark, customSeed)
        cachedMonet = CachedMonet(presetId, dark, 0, customSeed, semSig, built)
        DxLog.i(
            TAG,
            "DotLine UI scheme resolved: ${built.displayName}(dark=${built.isDark}) " +
                "canvas=${MaterialMonetPalette.formatHex(built.canvasSurface)} " +
                "card=${MaterialMonetPalette.formatHex(built.cardSurface)} " +
                "primary=${MaterialMonetPalette.formatHex(built.primary)}"
        )
        return built
    }

    internal fun resolveMonetBgBitmap(
        scheme: MaterialMonetScheme?,
        assetLoader: ModuleAssetLoader? = GlobalBgFeature.lastAssetLoader,
        config: DxConfig? = GlobalBgFeature.lastConfig
    ): Bitmap? {
        if (scheme == null) return null
        if (assetLoader != null && GlobalBgFeature.lastAssetLoader == null) {
            GlobalBgFeature.lastAssetLoader = assetLoader
        }

        val customFile = resolveCustomWallpaperFile(config ?: GlobalBgFeature.lastConfig, backgroundsDir(GlobalBgFeature.lastDataDir))
            ?: return null
        val cacheKey = "custom:${customFile.absolutePath}:${customFile.lastModified()}"
        val cached = cachedMonetBg
        if (cached != null && cached.first == cacheKey && !cached.second.isRecycled) {
            return cached.second
        }
        val bmp = decodeSampledFile(customFile, 1440, 3200)
        if (bmp != null) {
            cachedMonetBg = cacheKey to bmp
            DxLog.i(TAG, "Loaded custom wallpaper: ${customFile.name} (${bmp.width}x${bmp.height})")
            return bmp
        }
        return null
    }

    internal fun currentMonetIfSolid(ctx: Context, config: DxConfig? = GlobalBgFeature.lastConfig): MaterialMonetScheme? =
        if (isDarkCardTheme(config)) resolveMonetScheme(ctx, config) else null

    internal fun isEffectiveDark(ctx: Context, config: DxConfig? = GlobalBgFeature.lastConfig): Boolean =
        if (isDarkCardTheme(config)) wantMonetDark(ctx, config) else isNightMode(ctx)

    internal fun isEffectiveDarkMode(ctx: Context, config: DxConfig? = GlobalBgFeature.lastConfig): Boolean =
        isEffectiveDark(ctx, config)

    internal fun barTintFor(effectiveDark: Boolean, darkCard: Boolean, scheme: MaterialMonetScheme? = null): Int = when {
        darkCard && scheme != null -> scheme.topAppBarSurface
        darkCard -> 0xFF111111.toInt()
        effectiveDark -> 0x58000000
        else -> 0x58FFFFFF
    }

}
