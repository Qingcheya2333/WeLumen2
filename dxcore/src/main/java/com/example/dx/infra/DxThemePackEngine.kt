package com.example.dx.infra

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.example.dx.feature.bubbleTheme.BubbleThemeFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.WeakHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

object DxThemePackEngine {
    const val CURRENT_ENGINE_SCHEMA = 2
    const val MAX_SUPPORTED_SCHEMA = 2
    const val MAX_MANIFEST_BYTES = 256 * 1024
    const val MAX_ZIP_ENTRY_BYTES = 8 * 1024 * 1024
    const val MAX_ZIP_TOTAL_BYTES = 40 * 1024 * 1024
    const val MAX_ZIP_ENTRIES = 512
    const val EXTERNAL_THEMES_DIR = "/storage/emulated/0/Android/media/com.tencent.mm/dx/themes"
    const val V1_THEMES_DOWNLOAD_DIR = "/storage/emulated/0/Download/DX_1"
    const val V1_THEMES_DISPLAY_PATH = "/sdcard/Download/DX_1"

    const val BUILTIN_DEFAULT_ID = "dotline_default"
    const val BUILTIN_MINIMAL_INK_ID = "minimal_ink_compact"
    const val BUILTIN_SOFT_AURORA_ID = "soft_aurora_glass"

    private const val PREFS_STATE_NAME = "dx_theme_pack_state"
    private const val PREF_KEY_BACKUP_CODE = "pre_theme_backup_dx2"
    private const val PREF_KEY_V2_BACKUP_CODE = "pre_v2_backup_dx2"
    private const val PREF_KEY_V2_BACKUP_WALLPAPER = "pre_v2_backup_wallpaper"
    private const val PREF_KEY_V2_BACKUP_FONT = "pre_v2_backup_font"

    private val ID_REGEX = Regex("^[a-z0-9][a-z0-9_.\\-]{1,47}$")
    private val HEX_RGB_REGEX = Regex("^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$")

    private val FORBIDDEN_EXTENSIONS = setOf(
        "dex", "so", "apk", "jar", "class", "sh", "odex", "oat", "vdex",
        "elf", "exe", "dll", "bat", "cmd", "ps1", "py", "js", "wasm"
    )
    private val ALLOWED_ASSET_EXTENSIONS = setOf(
        "png", "webp", "jpg", "jpeg", "svg", "ttf", "otf", "json", "txt", "md"
    )

    private val VALID_MODES = setOf(DxConfig.MONET_MODE_LIGHT, DxConfig.MONET_MODE_DARK, DxConfig.MONET_MODE_AUTO)
    private val VALID_ACCENTS = setOf(
        DxConfig.ACCENT_INK, DxConfig.ACCENT_BLUE, DxConfig.ACCENT_GREEN, DxConfig.ACCENT_AMBER,
        DxConfig.ACCENT_ROSE, DxConfig.ACCENT_VIOLET, DxConfig.ACCENT_TEAL, DxConfig.ACCENT_INDIGO,
        DxConfig.ACCENT_SLATE, DxConfig.ACCENT_CUSTOM_RGB
    )
    private val VALID_RED_PACKET_STYLES = setOf(DxConfig.RED_PACKET_STYLE_SOLID, DxConfig.RED_PACKET_STYLE_TRANSPARENT)
    private val VALID_APP_MSG_CARD_STYLES = setOf(DxConfig.APP_MSG_CARD_NATIVE, DxConfig.APP_MSG_CARD_FROSTED)
    private val VALID_TAKEOVER_MODES = setOf(
        DxHostBaseSdk.TAKEOVER_NONE,
        DxHostBaseSdk.TAKEOVER_SKIN,
        DxHostBaseSdk.TAKEOVER_SLOT,
        DxHostBaseSdk.TAKEOVER_HEADLESS
    )
    private val VALID_PATTERNS = setOf(
        DxConfig.PATTERN_DOT_GRID, DxConfig.PATTERN_SQUARE_GRID, DxConfig.PATTERN_DIAGONAL,
        DxConfig.PATTERN_CROSS_GRID, DxConfig.PATTERN_DOT_LINE, DxConfig.PATTERN_ISOMETRIC, DxConfig.PATTERN_NONE
    )
    private val VALID_PATTERN_TINTS = setOf(
        DxConfig.PATTERN_TINT_NEUTRAL, DxConfig.PATTERN_TINT_ACCENT, DxConfig.PATTERN_TINT_WARM,
        DxConfig.PATTERN_TINT_COOL, DxConfig.PATTERN_TINT_MINT, DxConfig.PATTERN_TINT_ROSE
    )
    private val VALID_BANNER_STYLES = setOf(DxConfig.BANNER_STYLE_BAR, DxConfig.BANNER_STYLE_CAPSULE)
    private val VALID_BANNER_MODES = setOf(DxConfig.BANNER_MODE_WEATHER, DxConfig.BANNER_MODE_COURSE, DxConfig.BANNER_MODE_PICKUP)
    private val VALID_MOMENTS_LAYOUTS = setOf(
        DxConfig.MOMENTS_PHOTO_HORIZONTAL, DxConfig.MOMENTS_PHOTO_GRID, DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE
    )
    private val VALID_COMMENT_SYMBOLS = setOf(
        DxConfig.COMMENT_SYMBOL_CURVE, DxConfig.COMMENT_SYMBOL_NODE,
        DxConfig.COMMENT_SYMBOL_BRACKET, DxConfig.COMMENT_SYMBOL_NONE
    )
    private val VALID_COMMENT_CONTAINERS = setOf(
        DxConfig.COMMENT_STYLE_RAIL, DxConfig.COMMENT_STYLE_CARD, DxConfig.COMMENT_STYLE_MINIMAL
    )
    private val VALID_CHAT_TRANSITIONS = setOf(
        DxConfig.CHAT_ANIM_DEFAULT, DxConfig.CHAT_ANIM_WIPE_RTL, DxConfig.CHAT_ANIM_CARD_EXPAND
    )
    private val VALID_SEND_ANIMS = setOf(
        DxConfig.SEND_ANIM_OFF, DxConfig.SEND_ANIM_POP_BOUNCE, DxConfig.SEND_ANIM_FLY_UP
    )
    private val VALID_OPENING_ANIMS = setOf(
        DxConfig.OPENING_ANIM_CONSTELLATION, DxConfig.OPENING_ANIM_DOT_FUSION,
        DxConfig.OPENING_ANIM_AURORA_PRISM, DxConfig.OPENING_ANIM_SPARK_BLOOM, DxConfig.OPENING_ANIM_OFF
    )
    private val VALID_DOUBLE_TAP_MODES = setOf(
        DxConfig.DOUBLE_TAP_PILL, DxConfig.DOUBLE_TAP_COPY, DxConfig.DOUBLE_TAP_QUOTE, DxConfig.DOUBLE_TAP_OFF
    )

    data class CubicBezier(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float
    )

    data class ThemeManifest(
        val id: String,
        val name: String,
        val author: String = "DX Studio",
        val version: String = "1.0.0",
        val description: String = "",
        val minDxCoreVersion: String = "1.0.0",
        val engineSchema: Int = 1,
        val tags: List<String> = emptyList(),
        val previewAccentHex: String? = null,
        val takeoverMode: String = DxHostBaseSdk.TAKEOVER_NONE,
        val disableBuiltinSlots: Set<String> = emptySet()
    ) {

        val minCoreVersion: String get() = minDxCoreVersion
    }

    data class ThemeTokens(
        val appearanceMode: String? = null,
        val accentPreset: String? = null,
        val customAccentRgbHex: String? = null,
        val strokeLevel: Int? = null,
        val cardRadiusDp: Int? = null,
        val cardOpacityPct: Int? = null,
        val avatarRadiusPct: Int? = null,
        val uiScalePct: Int? = null,
        val fontScalePct: Int? = null,
        val redPacketCardStyle: String? = null,
        val redPacketBgHex: String? = null,
        val redPacketOpenedBgHex: String? = null,
        val redPacketBorderHex: String? = null,
        val redPacketWatermarkIconKey: String? = null,
        val defaultChatTextColorSelfHex: String? = null,
        val defaultChatTextColorOtherHex: String? = null,
        val appMsgCardStyle: String? = null,
        val patternStyle: String? = null,
        val patternTint: String? = null,
        val patternScalePct: Int? = null,
        val patternWeightPct: Int? = null,
        val patternOpacityPct: Int? = null,
        val patternSaturationPct: Int? = null,
        val wallpaperBlurLevel: Int? = null,
        val veilPercent: Int? = null,
        val darkOverrides: Map<String, String> = emptyMap(),
        val lightOverrides: Map<String, String> = emptyMap()
    )

    data class ThemeLayout(
        val bannerStyle: String? = null,
        val bannerDisplayMode: String? = null,
        val bannerHeightPct: Int? = null,
        val bannerScalePct: Int? = null,
        val bannerCapsuleHeightDp: Int? = null,
        val bannerCapsuleRadiusPct: Int? = null,
        val bannerCapsuleOpacityPct: Int? = null,
        val bannerCapsuleGapDp: Int? = null,
        val bannerCapsuleStrokeLevel: Int? = null,
        val dockHeightDp: Int? = null,
        val dockWidthPct: Int? = null,
        val dockScalePct: Int? = null,
        val dockPlusButton: Boolean? = null,
        val leftHandedDock: Boolean? = null,
        val chatCardMarginXPct: Int? = null,
        val chatCardGapYPct: Int? = null,
        val chatCardRadiusMode: Int? = null,
        val pinnedStar: Boolean? = null,
        val chatCapsuleChrome: Boolean? = null,
        val chatCapsuleOpacityPct: Int? = null,
        val chatChromePeek: Boolean? = null,
        val momentsPhotoLayout: String? = null,
        val momentsMaxTextLines: Int? = null,
        val momentsCommentSymbol: String? = null,
        val momentsCommentContainer: String? = null,
        val momentsCommentRadiusDp: Int? = null
    )

    data class ThemeMotion(
        val chatTransitionStyle: String? = null,
        val chatTransitionSpeedPct: Int? = null,
        val sendAnimStyle: String? = null,
        val bubbleAnimSpeedPct: Int? = null,
        val inputPopAnim: Boolean? = null,
        val inputDeleteParticles: Boolean? = null,
        val typingWave: Boolean? = null,
        val voiceWave: Boolean? = null,
        val headerMorph: Boolean? = null,
        val openingAnimPreset: String? = null,
        val bubbleCurve: CubicBezier? = null,
        val transitionCurve: CubicBezier? = null,
        val switchCurve: CubicBezier? = null
    )

    data class ThemeInteractions(
        val doubleTapBubbleMode: String? = null,
        val swipeQuoteEnabled: Boolean? = null,
        val momentsTapDetailEnabled: Boolean? = null,
        val momentsCollapseSnapBack: Boolean? = null,
        val bannerWeatherAlert: Boolean? = null,
        val bannerCourseAlert: Boolean? = null
    )

    data class ThemeAssets(
        val wallpaperEntry: String? = null,
        val fontEntry: String? = null,
        val outgoingBubble9Patch: String? = null,
        val incomingBubble9Patch: String? = null,
        val incomingBubble9PatchDark: String? = null,
        val incomingBubble9PatchLight: String? = null,
        val outgoingBubble9PatchDark: String? = null,
        val outgoingBubble9PatchLight: String? = null,
        val iconOverrides: Map<String, String> = emptyMap()
    )

    data class V2MountResult(
        val ok: Boolean,
        val packId: String = "",
        val packName: String = "",
        val packVersion: String = "",
        val takeoverMode: String = DxHostBaseSdk.TAKEOVER_NONE,
        val message: String = ""
    )

    data class DxThemePack(
        val manifest: ThemeManifest,
        val tokens: ThemeTokens = ThemeTokens(),
        val layout: ThemeLayout = ThemeLayout(),
        val motion: ThemeMotion = ThemeMotion(),
        val interactions: ThemeInteractions = ThemeInteractions(),
        val assets: ThemeAssets = ThemeAssets(),
        val sourcePath: String = "",
        val isBuiltIn: Boolean = false,
        val slotOverrides: Map<DxUiSlotId, String> = emptyMap(),
        val interactionRules: Map<DxUiSlotId, String> = emptyMap(),
        val mountedAssets: DxMountedThemeAssets? = null
    )

    data class ApplyThemeResult(
        val packId: String,
        val packName: String,
        val appliedFields: Int,
        val backupSnapshotCode: String?,
        val summary: String,
        val success: Boolean = true,
        val errorMessage: String? = null,
        val mountedAssets: DxMountedThemeAssets? = null
    )

    data class RestoreThemeResult(
        val restoredFromSnapshot: Boolean,
        val summary: String,
        val success: Boolean = true,
        val errorMessage: String? = null
    )

    data class ScannedV1ThemeEntry(
        val displayName: String,
        val sizeBytes: Long,
        val filePath: String?,
        val contentUri: Uri?,
        val sourceDirLabel: String
    )

    data class ExportedThemePackResult(
        val localFile: File,
        val v1DownloadDisplayPath: String?,
        val jsonManifest: String
    )

    @Volatile private var activeThemePack: DxThemePack? = null

    private val memorySnapshots: MutableMap<DxConfig, String> =
        Collections.synchronizedMap(WeakHashMap())

    private data class V2MemoryBackup(
        val configCode: String,
        val wallpaperPath: String,
        val fontStyle: String
    )

    private val memoryV2Backups: MutableMap<DxConfig, V2MemoryBackup> =
        Collections.synchronizedMap(WeakHashMap())

    fun getActiveThemePack(): DxThemePack? = activeThemePack
    fun getActiveBubbleCurve(): CubicBezier? = activeThemePack?.motion?.bubbleCurve
    fun getActiveTransitionCurve(): CubicBezier? = activeThemePack?.motion?.transitionCurve
    fun getActiveSwitchCurve(): CubicBezier? = activeThemePack?.motion?.switchCurve

    private val BUILT_IN_PACKS: List<DxThemePack> = listOf(
        DxThemePack(
            manifest = ThemeManifest(
                id = BUILTIN_DEFAULT_ID,
                name = "点线默认 · Dot-Line Classic",
                author = "DX Studio",
                version = "1.0.0",
                description = "原汁原味的极简点线 UI：轻盈微点阵底纹、平衡圆角与弹性气泡动效。",
                minDxCoreVersion = "1.0.0",
                engineSchema = CURRENT_ENGINE_SCHEMA,
                tags = listOf("官方默认", "浅色", "点线"),
                previewAccentHex = "#18181B"
            ),
            tokens = ThemeTokens(
                appearanceMode = DxConfig.MONET_MODE_LIGHT,
                accentPreset = DxConfig.ACCENT_INK,
                strokeLevel = 1,
                cardRadiusDp = 18,
                cardOpacityPct = 88,
                avatarRadiusPct = 50,
                uiScalePct = 100,
                fontScalePct = 100,
                redPacketCardStyle = DxConfig.RED_PACKET_STYLE_SOLID,
                patternStyle = DxConfig.PATTERN_DOT_GRID,
                patternTint = DxConfig.PATTERN_TINT_NEUTRAL,
                patternScalePct = 100,
                patternWeightPct = 100,
                patternOpacityPct = 55,
                patternSaturationPct = 0,
                wallpaperBlurLevel = DxConfig.DEFAULT_WALLPAPER_BLUR_LEVEL,
                veilPercent = 35
            ),
            layout = ThemeLayout(
                bannerStyle = DxConfig.BANNER_STYLE_BAR,
                bannerDisplayMode = DxConfig.BANNER_MODE_WEATHER,
                bannerHeightPct = 100,
                bannerScalePct = 100,
                dockHeightDp = 60,
                dockWidthPct = 92,
                dockScalePct = 100,
                dockPlusButton = true,
                chatCardMarginXPct = 6,
                chatCardGapYPct = 5,
                chatCardRadiusMode = 1,
                pinnedStar = true,
                chatCapsuleChrome = true,
                chatCapsuleOpacityPct = 82,
                chatChromePeek = false,
                momentsPhotoLayout = DxConfig.MOMENTS_PHOTO_HORIZONTAL,
                momentsMaxTextLines = 4,
                momentsCommentSymbol = DxConfig.COMMENT_SYMBOL_CURVE,
                momentsCommentContainer = DxConfig.COMMENT_STYLE_RAIL,
                momentsCommentRadiusDp = 12
            ),
            motion = ThemeMotion(
                chatTransitionStyle = DxConfig.CHAT_ANIM_CARD_EXPAND,
                chatTransitionSpeedPct = 100,
                sendAnimStyle = DxConfig.SEND_ANIM_POP_BOUNCE,
                bubbleAnimSpeedPct = 100,
                inputPopAnim = true,
                inputDeleteParticles = true,
                typingWave = true,
                voiceWave = true,
                headerMorph = true,
                bubbleCurve = CubicBezier(0.22f, 1.0f, 0.36f, 1.0f),
                transitionCurve = CubicBezier(0.20f, 0.90f, 0.30f, 1.0f),
                switchCurve = CubicBezier(0.34f, 1.45f, 0.64f, 1.0f)
            ),
            interactions = ThemeInteractions(
                doubleTapBubbleMode = DxConfig.DOUBLE_TAP_PILL,
                swipeQuoteEnabled = true,
                momentsTapDetailEnabled = true,
                momentsCollapseSnapBack = true
            ),
            isBuiltIn = true
        ),
        DxThemePack(
            manifest = ThemeManifest(
                id = BUILTIN_MINIMAL_INK_ID,
                name = "极简墨韵 · Minimal Ink Compact",
                author = "DX Studio",
                version = "1.0.0",
                description = "高信息密度报刊排版风：紧凑卡片间距、左文右图朋友圈与干脆迅捷的直推转场。",
                minDxCoreVersion = "1.0.0",
                engineSchema = CURRENT_ENGINE_SCHEMA,
                tags = listOf("紧凑高效", "极简", "左文右图"),
                previewAccentHex = "#334155"
            ),
            tokens = ThemeTokens(
                appearanceMode = DxConfig.MONET_MODE_LIGHT,
                accentPreset = DxConfig.ACCENT_SLATE,
                strokeLevel = 1,
                cardRadiusDp = 12,
                cardOpacityPct = 94,
                avatarRadiusPct = 28,
                uiScalePct = 92,
                fontScalePct = 95,
                redPacketCardStyle = DxConfig.RED_PACKET_STYLE_SOLID,
                patternStyle = DxConfig.PATTERN_DOT_LINE,
                patternTint = DxConfig.PATTERN_TINT_NEUTRAL,
                patternScalePct = 90,
                patternWeightPct = 85,
                patternOpacityPct = 40,
                patternSaturationPct = 0,
                wallpaperBlurLevel = 12,
                veilPercent = 28
            ),
            layout = ThemeLayout(
                bannerStyle = DxConfig.BANNER_STYLE_BAR,
                bannerHeightPct = 90,
                bannerScalePct = 94,
                dockHeightDp = 52,
                dockWidthPct = 86,
                dockScalePct = 92,
                chatCardMarginXPct = 4,
                chatCardGapYPct = 3,
                chatCardRadiusMode = 0,
                pinnedStar = true,
                chatCapsuleChrome = true,
                chatCapsuleOpacityPct = 92,
                chatChromePeek = false,
                momentsPhotoLayout = DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE,
                momentsMaxTextLines = 3,
                momentsCommentSymbol = DxConfig.COMMENT_SYMBOL_NODE,
                momentsCommentContainer = DxConfig.COMMENT_STYLE_MINIMAL,
                momentsCommentRadiusDp = 8
            ),
            motion = ThemeMotion(
                chatTransitionStyle = DxConfig.CHAT_ANIM_WIPE_RTL,
                chatTransitionSpeedPct = 140,
                sendAnimStyle = DxConfig.SEND_ANIM_FLY_UP,
                bubbleAnimSpeedPct = 140,
                inputPopAnim = true,
                inputDeleteParticles = false,
                typingWave = true,
                voiceWave = true,
                headerMorph = true,
                bubbleCurve = CubicBezier(0.16f, 1.0f, 0.30f, 1.0f),
                transitionCurve = CubicBezier(0.18f, 1.0f, 0.32f, 1.0f),
                switchCurve = CubicBezier(0.25f, 1.0f, 0.50f, 1.0f)
            ),
            interactions = ThemeInteractions(
                doubleTapBubbleMode = DxConfig.DOUBLE_TAP_QUOTE,
                swipeQuoteEnabled = true,
                momentsTapDetailEnabled = true,
                momentsCollapseSnapBack = true
            ),
            isBuiltIn = true
        ),
        DxThemePack(
            manifest = ThemeManifest(
                id = BUILTIN_SOFT_AURORA_ID,
                name = "柔光极光 · Soft Aurora Capsule",
                author = "DX Studio",
                version = "1.0.0",
                description = "深邃极光通透胶囊风格：独立三胶囊顶栏、聊天底栏透视、半透明红包与柔和大圆角。",
                minDxCoreVersion = "1.0.0",
                engineSchema = CURRENT_ENGINE_SCHEMA,
                tags = listOf("三胶囊", "半透明", "极光"),
                previewAccentHex = "#6366F1"
            ),
            tokens = ThemeTokens(
                appearanceMode = DxConfig.MONET_MODE_DARK,
                accentPreset = DxConfig.ACCENT_CUSTOM_RGB,
                customAccentRgbHex = "#6366F1",
                strokeLevel = 2,
                cardRadiusDp = 24,
                cardOpacityPct = 78,
                avatarRadiusPct = 50,
                uiScalePct = 100,
                fontScalePct = 102,
                redPacketCardStyle = DxConfig.RED_PACKET_STYLE_TRANSPARENT,
                patternStyle = DxConfig.PATTERN_ISOMETRIC,
                patternTint = DxConfig.PATTERN_TINT_ACCENT,
                patternScalePct = 115,
                patternWeightPct = 95,
                patternOpacityPct = 48,
                patternSaturationPct = 38,
                wallpaperBlurLevel = 38,
                veilPercent = 42
            ),
            layout = ThemeLayout(
                bannerStyle = DxConfig.BANNER_STYLE_CAPSULE,
                bannerCapsuleHeightDp = 44,
                bannerCapsuleRadiusPct = 50,
                bannerCapsuleOpacityPct = 86,
                bannerCapsuleGapDp = 12,
                bannerCapsuleStrokeLevel = 2,
                dockHeightDp = 62,
                dockWidthPct = 90,
                dockScalePct = 100,
                chatCardMarginXPct = 7,
                chatCardGapYPct = 7,
                chatCardRadiusMode = 2,
                pinnedStar = true,
                chatCapsuleChrome = true,
                chatCapsuleOpacityPct = 76,
                chatChromePeek = true,
                momentsPhotoLayout = DxConfig.MOMENTS_PHOTO_HORIZONTAL,
                momentsMaxTextLines = 4,
                momentsCommentSymbol = DxConfig.COMMENT_SYMBOL_CURVE,
                momentsCommentContainer = DxConfig.COMMENT_STYLE_CARD,
                momentsCommentRadiusDp = 16
            ),
            motion = ThemeMotion(
                chatTransitionStyle = DxConfig.CHAT_ANIM_CARD_EXPAND,
                chatTransitionSpeedPct = 95,
                sendAnimStyle = DxConfig.SEND_ANIM_POP_BOUNCE,
                bubbleAnimSpeedPct = 95,
                inputPopAnim = true,
                inputDeleteParticles = true,
                typingWave = true,
                voiceWave = true,
                headerMorph = true,
                openingAnimPreset = DxConfig.OPENING_ANIM_AURORA_PRISM,
                bubbleCurve = CubicBezier(0.24f, 1.12f, 0.36f, 1.0f),
                transitionCurve = CubicBezier(0.22f, 0.94f, 0.32f, 1.0f),
                switchCurve = CubicBezier(0.32f, 1.50f, 0.62f, 1.0f)
            ),
            interactions = ThemeInteractions(
                doubleTapBubbleMode = DxConfig.DOUBLE_TAP_PILL,
                swipeQuoteEnabled = true,
                momentsTapDetailEnabled = true,
                momentsCollapseSnapBack = true
            ),
            isBuiltIn = true
        )
    )

    fun listBuiltInPacks(): List<DxThemePack> = BUILT_IN_PACKS

    fun findBuiltInPack(id: String): DxThemePack? =
        BUILT_IN_PACKS.firstOrNull { it.manifest.id == id }

    fun listAvailablePacks(externalDir: File = File(EXTERNAL_THEMES_DIR)): List<DxThemePack> {
        val result = ArrayList<DxThemePack>(BUILT_IN_PACKS)
        val seenIds = result.mapTo(HashSet()) { it.manifest.id }
        for (local in scanLocalThemePacks(externalDir)) {
            if (seenIds.add(local.manifest.id)) {
                result.add(local)
            }
        }
        return result
    }

    fun ensureV1DownloadThemesDir(): File {
        val dir = File(V1_THEMES_DOWNLOAD_DIR)
        try {
            if (!dir.exists()) dir.mkdirs()
        } catch (_: Throwable) {
        }
        return dir
    }

    internal fun isSupportedV1ThemeFileName(name: String): Boolean {
        val lower = name.trim().lowercase()
        return lower.endsWith(".dxtheme") || lower.endsWith(".zip") || lower.endsWith(".json")
    }

    internal fun isExactV1DownloadRelativePath(relativePath: String?): Boolean {
        if (relativePath.isNullOrBlank()) return false
        val norm = relativePath.replace('\\', '/').trim().trimStart('/')
        return norm.equals("Download/DX_1/", ignoreCase = true) ||
            norm.equals("Download/DX_1", ignoreCase = true)
    }

    fun scanV1DownloadFolderEntries(
        context: Context,
        fallbackDir: File? = null
    ): List<ScannedV1ThemeEntry> {
        val v1Dir = ensureV1DownloadThemesDir()
        val results = ArrayList<ScannedV1ThemeEntry>()
        val seenDx1Names = HashSet<String>()
        val seenCanonicalPaths = HashSet<String>()

        collectStrictDirEntries(
            dir = v1Dir,
            sourceLabel = "DX_1",
            out = results,
            seenNamesInDir = seenDx1Names,
            seenCanonicalPaths = seenCanonicalPaths
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreV1DownloadEntries(
                context = context,
                out = results,
                seenDx1Names = seenDx1Names,
                seenCanonicalPaths = seenCanonicalPaths
            )
        }

        results.sortBy { it.displayName.lowercase() }

        if (fallbackDir != null && fallbackDir.isDirectory) {
            val v1Canon = runCatching { v1Dir.canonicalPath }.getOrDefault(v1Dir.absolutePath)
            val fbCanon = runCatching { fallbackDir.canonicalPath }.getOrDefault(fallbackDir.absolutePath)
            if (fbCanon != v1Canon) {
                val fallbackEntries = ArrayList<ScannedV1ThemeEntry>()
                collectStrictDirEntries(
                    dir = fallbackDir,
                    sourceLabel = "应用目录",
                    out = fallbackEntries,
                    seenNamesInDir = HashSet(),
                    seenCanonicalPaths = seenCanonicalPaths
                )
                fallbackEntries.sortBy { it.displayName.lowercase() }
                results.addAll(fallbackEntries)
            }
        }

        return results
    }

    internal fun scanV1DownloadFolderEntriesForTesting(
        v1Dir: File,
        fallbackDir: File? = null
    ): List<ScannedV1ThemeEntry> {
        val results = ArrayList<ScannedV1ThemeEntry>()
        val seenDx1Names = HashSet<String>()
        val seenCanonicalPaths = HashSet<String>()

        collectStrictDirEntries(
            dir = v1Dir,
            sourceLabel = "DX_1",
            out = results,
            seenNamesInDir = seenDx1Names,
            seenCanonicalPaths = seenCanonicalPaths
        )
        results.sortBy { it.displayName.lowercase() }

        if (fallbackDir != null && fallbackDir.isDirectory) {
            val v1Canon = runCatching { v1Dir.canonicalPath }.getOrDefault(v1Dir.absolutePath)
            val fbCanon = runCatching { fallbackDir.canonicalPath }.getOrDefault(fallbackDir.absolutePath)
            if (fbCanon != v1Canon) {
                val fallbackEntries = ArrayList<ScannedV1ThemeEntry>()
                collectStrictDirEntries(
                    dir = fallbackDir,
                    sourceLabel = "应用目录",
                    out = fallbackEntries,
                    seenNamesInDir = HashSet(),
                    seenCanonicalPaths = seenCanonicalPaths
                )
                fallbackEntries.sortBy { it.displayName.lowercase() }
                results.addAll(fallbackEntries)
            }
        }
        return results
    }

    private fun collectStrictDirEntries(
        dir: File,
        sourceLabel: String,
        out: MutableList<ScannedV1ThemeEntry>,
        seenNamesInDir: MutableSet<String>,
        seenCanonicalPaths: MutableSet<String>
    ) {
        if (!dir.exists() || !dir.isDirectory) return
        val children = try { dir.listFiles() } catch (_: Throwable) { null } ?: return
        for (f in children) {
            if (!f.isFile || !f.canRead()) continue
            val name = f.name
            if (!isSupportedV1ThemeFileName(name)) continue
            val size = f.length()
            if (size <= 0L) continue
            val canon = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            if (!seenCanonicalPaths.add(canon)) continue
            if (!seenNamesInDir.add(name.lowercase())) continue
            out.add(
                ScannedV1ThemeEntry(
                    displayName = name,
                    sizeBytes = size,
                    filePath = f.absolutePath,
                    contentUri = null,
                    sourceDirLabel = sourceLabel
                )
            )
        }
    }

    private fun queryMediaStoreV1DownloadEntries(
        context: Context,
        out: MutableList<ScannedV1ThemeEntry>,
        seenDx1Names: MutableSet<String>,
        seenCanonicalPaths: MutableSet<String>
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val resolver = try { context.contentResolver } catch (_: Throwable) { null } ?: return
        val collections = listOf(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            MediaStore.Files.getContentUri("external")
        )
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val selection = "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)"
        val selectionArgs = arrayOf("Download/DX_1/", "Download/DX_1")
        val sortOrder = "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"

        for (collection in collections) {
            try {
                resolver.query(collection, projection, selection, selectionArgs, sortOrder)?.use { cursor ->
                    val idxId = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                    val idxName = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    val idxSize = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                    val idxRel = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
                    if (idxId < 0 || idxName < 0) return@use

                    while (cursor.moveToNext()) {
                        val relPath = if (idxRel >= 0) cursor.getString(idxRel) else null
                        if (!isExactV1DownloadRelativePath(relPath)) continue

                        val displayName = cursor.getString(idxName)?.trim().orEmpty()
                        if (displayName.isEmpty() || !isSupportedV1ThemeFileName(displayName)) continue
                        if (!seenDx1Names.add(displayName.lowercase())) continue

                        val id = cursor.getLong(idxId)
                        val size = if (idxSize >= 0) cursor.getLong(idxSize).coerceAtLeast(0L) else 0L
                        val contentUri = ContentUris.withAppendedId(collection, id)
                        val directCandidate = File(V1_THEMES_DOWNLOAD_DIR, displayName)
                        val readableDirectPath = if (directCandidate.isFile && directCandidate.canRead()) {
                            val canon = runCatching { directCandidate.canonicalPath }.getOrDefault(directCandidate.absolutePath)
                            seenCanonicalPaths.add(canon)
                            directCandidate.absolutePath
                        } else {
                            null
                        }
                        out.add(
                            ScannedV1ThemeEntry(
                                displayName = displayName,
                                sizeBytes = size,
                                filePath = readableDirectPath,
                                contentUri = contentUri,
                                sourceDirLabel = "DX_1"
                            )
                        )
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    fun scanLocalThemePacks(dir: File = File(EXTERNAL_THEMES_DIR)): List<DxThemePack> =
        scanLocalThemePacksWithV1Dir(dir = dir, v1Dir = File(V1_THEMES_DOWNLOAD_DIR))

    internal fun scanLocalThemePacksWithV1Dir(dir: File, v1Dir: File): List<DxThemePack> {
        val packs = ArrayList<DxThemePack>()
        val seenIds = HashSet<String>()
        val seenDirs = HashSet<String>()

        fun scanSingleDirStrict(target: File) {
            if (!target.exists() || !target.isDirectory) return
            val canonDir = runCatching { target.canonicalPath }.getOrDefault(target.absolutePath)
            if (!seenDirs.add(canonDir)) return
            val files = target.listFiles()?.filter {
                it.isFile && isSupportedV1ThemeFileName(it.name)
            }?.sortedBy { it.name.lowercase() } ?: return
            for (f in files) {
                parseFromFile(f).onSuccess { pack ->
                    if (seenIds.add(pack.manifest.id)) {
                        packs.add(pack)
                    }
                }
            }
        }

        scanSingleDirStrict(dir)
        scanSingleDirStrict(v1Dir)
        return packs
    }

    private val SEMVER_REGEX = Regex("^v?(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?(?:[\\-+].*)?$")

    internal fun compareSemVer(a: String, b: String): Int {
        val pa = parseSemVerParts(a)
        val pb = parseSemVerParts(b)
        for (i in 0 until 3) {
            if (pa[i] != pb[i]) return pa[i].compareTo(pb[i])
        }
        return 0
    }

    private fun parseSemVerParts(raw: String): IntArray {
        val trimmed = raw.trim()
        val m = SEMVER_REGEX.matchEntire(trimmed)
            ?: throw IllegalArgumentException("版本号格式无效：$raw")
        val major = m.groupValues[1].toIntOrNull() ?: throw IllegalArgumentException("版本号无效：$raw")
        val minor = m.groupValues[2].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        val patch = m.groupValues[3].takeIf { it.isNotEmpty() }?.toIntOrNull() ?: 0
        return intArrayOf(major, minor, patch)
    }

    fun checkCoreVersionCompatibility(
        minRequired: String,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): Result<Unit> = runCatching {
        val req = minRequired.trim().ifBlank { "1.0.0" }
        val cur = currentCoreVersion.trim().ifBlank { DxConstants.MODULE_VERSION }
        if (compareSemVer(cur, req) < 0) {
            throw IllegalArgumentException("主题包需要 DX 核心版本 >= $req（当前 $cur）")
        }
    }

    fun parseFromFile(
        file: File,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): Result<DxThemePack> = runCatching {
        require(file.isFile && file.canRead()) { "主题包文件不存在或不可读：${file.name}" }
        val len = file.length()
        require(len in 2L..MAX_ZIP_TOTAL_BYTES.toLong()) { "主题包体积异常（$len 字节）" }

        val magic = ByteArray(4)
        val read = file.inputStream().use { it.read(magic) }
        val isZip = read >= 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
        if (isZip) {
            parseFromZipBytes(
                zipBytes = file.readBytes(),
                sourcePath = file.absolutePath,
                currentCoreVersion = currentCoreVersion
            ).getOrThrow()
        } else {
            require(len <= MAX_MANIFEST_BYTES) { "JSON 主题清单超过 ${MAX_MANIFEST_BYTES / 1024}KB 限制" }
            val text = file.readText(Charsets.UTF_8)
            parseFromJson(
                rawJson = text,
                sourcePath = file.absolutePath,
                isBuiltIn = false,
                currentCoreVersion = currentCoreVersion
            ).getOrThrow()
        }
    }

    fun parseFromJson(
        rawJson: String,
        sourcePath: String = "",
        isBuiltIn: Boolean = false,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): Result<DxThemePack> = runCatching {
        val rawBytes = rawJson.toByteArray(Charsets.UTF_8)
        require(rawBytes.size in 2..MAX_MANIFEST_BYTES) { "主题清单体积超出安全上限" }
        val root = JSONObject(rawJson)
        val manifestObj = root.optJSONObject("manifest") ?: root
        val manifest = parseManifest(manifestObj, currentCoreVersion)

        val flatConfig = root.optJSONObject("config") ?: manifestObj.optJSONObject("config")
        val tokensObj = mergeJsonObjects(extractSectionFromFlatConfig(flatConfig, TOKEN_KEYS), root.optJSONObject("tokens"))
        val layoutObj = mergeJsonObjects(extractSectionFromFlatConfig(flatConfig, LAYOUT_KEYS), root.optJSONObject("layout"))
        val motionObj = mergeJsonObjects(extractSectionFromFlatConfig(flatConfig, MOTION_KEYS), root.optJSONObject("motion"))
        val interactionsObj = mergeJsonObjects(
            extractSectionFromFlatConfig(flatConfig, INTERACTION_KEYS),
            root.optJSONObject("interactions")
        )
        val baseAssetsObj = root.optJSONObject("assets") ?: root.optJSONObject("patterns")
        val mergedAssetsObj = mergeIconMapIntoAssets(baseAssetsObj, root.optJSONObject("iconMap") ?: manifestObj.optJSONObject("iconMap"))

        val tokens = tokensObj?.let { parseTokens(it) } ?: ThemeTokens()
        val layout = layoutObj?.let { parseLayout(it) } ?: ThemeLayout()
        val motion = motionObj?.let { parseMotion(it) } ?: ThemeMotion()
        val interactions = interactionsObj?.let { parseInteractions(it) } ?: ThemeInteractions()
        val assets = mergedAssetsObj?.let { parseAssets(it, archiveEntries = null) } ?: ThemeAssets()
        val slotOverrides = parseSlotJsonMap(root.optJSONObject("slotOverrides") ?: manifestObj.optJSONObject("slotOverrides"))
        val interactionRules = parseSlotJsonMap(root.optJSONObject("interactionRules") ?: manifestObj.optJSONObject("interactionRules"))

        DxThemePack(
            manifest = manifest,
            tokens = tokens,
            layout = layout,
            motion = motion,
            interactions = interactions,
            assets = assets,
            sourcePath = sourcePath,
            isBuiltIn = isBuiltIn,
            slotOverrides = slotOverrides,
            interactionRules = interactionRules
        )
    }

    fun parseFromZipBytes(
        zipBytes: ByteArray,
        sourcePath: String = "",
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): Result<DxThemePack> = runCatching {
        require(zipBytes.size in 22..MAX_ZIP_TOTAL_BYTES) { "ZIP 主题包体积不合法" }

        val jsonEntries = LinkedHashMap<String, String>()
        val allEntryPaths = LinkedHashSet<String>()
        var entryCount = 0
        var totalBytes = 0L

        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entryCount++
                require(entryCount <= MAX_ZIP_ENTRIES) { "主题包内文件数量超过上限 ($MAX_ZIP_ENTRIES)" }

                val normalizedName = entry.name.trimEnd('/')
                if (entry.isDirectory) {
                    if (normalizedName.isNotEmpty()) {
                        validateSafeDirectoryPath(normalizedName)
                    }
                    zis.closeEntry()
                    continue
                }

                validateSafeRelativePath(normalizedName)
                require(allEntryPaths.add(normalizedName)) { "主题包存在重复路径：$normalizedName" }

                val limit = if (normalizedName.endsWith(".json", true)) MAX_MANIFEST_BYTES else MAX_ZIP_ENTRY_BYTES
                val buf = ByteArray(4096)
                val out = ByteArrayOutputStream()
                var entrySize = 0L
                while (true) {
                    val n = zis.read(buf)
                    if (n <= 0) break
                    entrySize += n
                    totalBytes += n
                    require(entrySize <= limit) { "主题包单文件超限：$normalizedName" }
                    require(totalBytes <= MAX_ZIP_TOTAL_BYTES) { "主题包解压总大小超限（防压缩炸弹）" }
                    if (normalizedName.endsWith(".json", true)) {
                        out.write(buf, 0, n)
                    }
                }
                if (normalizedName.endsWith(".json", true)) {
                    jsonEntries[normalizedName] = out.toString(Charsets.UTF_8.name())
                }
                zis.closeEntry()
            }
        }

        val manifestRaw = jsonEntries["manifest.json"]
            ?: throw IllegalArgumentException("主题包缺少必需的 manifest.json")
        val manifestRoot = JSONObject(manifestRaw)
        val manifestObj = manifestRoot.optJSONObject("manifest") ?: manifestRoot
        val manifest = parseManifest(manifestObj, currentCoreVersion)

        val flatConfig = manifestRoot.optJSONObject("config") ?: manifestObj.optJSONObject("config")
        val tokensObj = mergeJsonObjects(
            mergeJsonObjects(extractSectionFromFlatConfig(flatConfig, TOKEN_KEYS), manifestRoot.optJSONObject("tokens")),
            jsonEntries["tokens.json"]?.let(::JSONObject)
        )
        val layoutObj = mergeJsonObjects(
            mergeJsonObjects(extractSectionFromFlatConfig(flatConfig, LAYOUT_KEYS), manifestRoot.optJSONObject("layout")),
            jsonEntries["layout.json"]?.let(::JSONObject)
        )
        val motionObj = mergeJsonObjects(
            mergeJsonObjects(extractSectionFromFlatConfig(flatConfig, MOTION_KEYS), manifestRoot.optJSONObject("motion")),
            jsonEntries["motion.json"]?.let(::JSONObject)
        )
        val interactionsObj = mergeJsonObjects(
            mergeJsonObjects(extractSectionFromFlatConfig(flatConfig, INTERACTION_KEYS), manifestRoot.optJSONObject("interactions")),
            jsonEntries["interactions.json"]?.let(::JSONObject)
        )
        val rawAssetsObj = mergeJsonObjects(
            manifestRoot.optJSONObject("assets") ?: manifestRoot.optJSONObject("patterns"),
            (jsonEntries["assets.json"] ?: jsonEntries["patterns.json"])?.let(::JSONObject)
        )
        val mergedAssetsObj = mergeIconMapIntoAssets(
            rawAssetsObj,
            manifestRoot.optJSONObject("iconMap") ?: manifestObj.optJSONObject("iconMap")
        )
        val declaredAssets = mergedAssetsObj?.let { parseAssets(it, archiveEntries = allEntryPaths) } ?: ThemeAssets()
        val discoveredAssets = autoDiscoverZipAssets(declaredAssets, allEntryPaths)

        val slotOverrides = parseSlotJsonMap(manifestRoot.optJSONObject("slotOverrides") ?: manifestObj.optJSONObject("slotOverrides"))
        val interactionRules = parseSlotJsonMap(manifestRoot.optJSONObject("interactionRules") ?: manifestObj.optJSONObject("interactionRules"))

        DxThemePack(
            manifest = manifest,
            tokens = tokensObj?.let { parseTokens(it) } ?: ThemeTokens(),
            layout = layoutObj?.let { parseLayout(it) } ?: ThemeLayout(),
            motion = motionObj?.let { parseMotion(it) } ?: ThemeMotion(),
            interactions = interactionsObj?.let { parseInteractions(it) } ?: ThemeInteractions(),
            assets = discoveredAssets,
            sourcePath = sourcePath,
            isBuiltIn = false,
            slotOverrides = slotOverrides,
            interactionRules = interactionRules
        )
    }

    fun extractZipThemePack(
        zipBytes: ByteArray,
        mountRootDir: File,
        sourcePath: String = "",
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): Result<Pair<DxThemePack, DxMountedThemeAssets>> = runCatching {
        val parsed = parseFromZipBytes(
            zipBytes = zipBytes,
            sourcePath = sourcePath,
            currentCoreVersion = currentCoreVersion
        ).getOrThrow()

        if (!mountRootDir.exists()) mountRootDir.mkdirs()
        val stagingDir = File(mountRootDir, ".${parsed.manifest.id}_staging_${System.nanoTime()}")
        val finalDir = File(mountRootDir, parsed.manifest.id)
        stagingDir.mkdirs()

        val canonicalStageRoot = stagingDir.canonicalFile
        val stagePrefix = canonicalStageRoot.path + File.separator

        try {
            var entryCount = 0
            var totalBytes = 0L
            ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    require(entryCount <= MAX_ZIP_ENTRIES) { "主题包内文件数量超过上限 ($MAX_ZIP_ENTRIES)" }

                    val normalizedName = entry.name.trimEnd('/')
                    if (entry.isDirectory) {
                        if (normalizedName.isNotEmpty()) validateSafeDirectoryPath(normalizedName)
                        zis.closeEntry()
                        continue
                    }

                    validateSafeRelativePath(normalizedName)
                    val destFile = File(stagingDir, normalizedName)
                    val canonicalDest = destFile.canonicalFile
                    require(canonicalDest.path.startsWith(stagePrefix)) {
                        "安全拦截：检测到 Zip Slip 路径穿越（$normalizedName）"
                    }

                    destFile.parentFile?.mkdirs()
                    val limit = if (normalizedName.endsWith(".json", true)) MAX_MANIFEST_BYTES else MAX_ZIP_ENTRY_BYTES
                    val buf = ByteArray(4096)
                    var entrySize = 0L
                    FileOutputStream(destFile).use { fos ->
                        while (true) {
                            val n = zis.read(buf)
                            if (n <= 0) break
                            entrySize += n
                            totalBytes += n
                            require(entrySize <= limit) { "主题包单文件超限：$normalizedName" }
                            require(totalBytes <= MAX_ZIP_TOTAL_BYTES) { "主题包解压总大小超限（防压缩炸弹）" }
                            fos.write(buf, 0, n)
                        }
                    }
                    zis.closeEntry()
                }
            }

            if (finalDir.exists()) finalDir.deleteRecursively()
            if (!stagingDir.renameTo(finalDir)) {
                stagingDir.copyRecursively(finalDir, overwrite = true)
                stagingDir.deleteRecursively()
            }
        } catch (t: Throwable) {
            try { stagingDir.deleteRecursively() } catch (_: Throwable) {}
            throw t
        }

        val canonicalFinalRoot = finalDir.canonicalFile
        val finalPrefix = canonicalFinalRoot.path + File.separator
        fun resolveMountedFile(relPath: String?): String? {
            if (relPath.isNullOrBlank()) return null
            val candidate = File(finalDir, relPath).canonicalFile
            if (!candidate.path.startsWith(finalPrefix) || !candidate.isFile) return null
            return candidate.absolutePath
        }

        val mountedIcons = LinkedHashMap<String, String>()
        for ((iconKey, relOrValue) in parsed.assets.iconOverrides) {
            resolveMountedFile(relOrValue)?.let { absPath ->
                mountedIcons[iconKey] = absPath
            }
        }

        val mounted = DxMountedThemeAssets(
            packId = parsed.manifest.id,
            rootDir = finalDir.absolutePath,
            wallpaperPath = resolveMountedFile(parsed.assets.wallpaperEntry),
            bubbleFromPath = resolveMountedFile(parsed.assets.incomingBubble9Patch),
            bubbleToPath = resolveMountedFile(parsed.assets.outgoingBubble9Patch),
            fontPath = resolveMountedFile(parsed.assets.fontEntry),
            iconFiles = mountedIcons,
            incomingBubbleDarkPath = resolveMountedFile(parsed.assets.incomingBubble9PatchDark),
            incomingBubbleLightPath = resolveMountedFile(parsed.assets.incomingBubble9PatchLight),
            outgoingBubbleDarkPath = resolveMountedFile(parsed.assets.outgoingBubble9PatchDark),
            outgoingBubbleLightPath = resolveMountedFile(parsed.assets.outgoingBubble9PatchLight)
        )
        parsed.copy(mountedAssets = mounted) to mounted
    }

    fun importAndApplyThemeFile(
        file: File,
        config: DxConfig,
        context: Context? = null,
        mountRootDir: File? = null,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): Result<ApplyThemeResult> = runCatching {
        if (DxHostBaseSdk.isV2ModulePackActive()) {
            val activeV2 = DxHostBaseSdk.getActiveV2Summary()
            val label = activeV2?.let { "「${it.packName}」(${it.takeoverMode})" } ?: "V2 模块主题包"
            throw IllegalStateException("当前正由 $label 接管（V2 优先级高于微信内 V1 主题），请先在模块管理器卸载或停用 V2 包后再切换微信内主题。")
        }
        val pack = parseFromFile(file, currentCoreVersion).getOrThrow()
        val res = applyThemePack(
            pack = pack,
            config = config,
            context = context,
            mountBaseDir = mountRootDir,
            currentCoreVersion = currentCoreVersion
        )
        if (!res.success) {
            throw IllegalArgumentException(res.errorMessage ?: res.summary)
        }
        res
    }

    fun importThemePack(
        file: File,
        config: DxConfig,
        context: Context? = null,
        mountRootDir: File? = null,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): Result<ApplyThemeResult> = importAndApplyThemeFile(
        file = file,
        config = config,
        context = context,
        mountRootDir = mountRootDir,
        currentCoreVersion = currentCoreVersion
    )

    fun importAndApplyThemeUri(
        context: Context,
        uri: Uri,
        config: DxConfig,
        themesDir: File
    ): ApplyThemeResult {
        if (DxHostBaseSdk.isV2ModulePackActive()) {
            val activeV2 = DxHostBaseSdk.getActiveV2Summary()
            val label = activeV2?.let { "「${it.packName}」(${it.takeoverMode})" } ?: "V2 模块主题包"
            val msg = "当前正由 $label 接管（V2 优先级高于微信内 V1 主题），请先在模块管理器卸载或停用 V2 包后再切换微信内主题。"
            return ApplyThemeResult(
                packId = "",
                packName = "",
                appliedFields = 0,
                backupSnapshotCode = null,
                summary = msg,
                success = false,
                errorMessage = msg
            )
        }

        val rawDisplayName = resolveUriDisplayName(context, uri)
        val effectiveThemesDir = try {
            if (!themesDir.exists()) themesDir.mkdirs()
            if (themesDir.isDirectory && themesDir.canWrite()) themesDir else File(context.filesDir, "dx/themes").apply { mkdirs() }
        } catch (_: Throwable) {
            File(context.filesDir, "dx/themes").apply { mkdirs() }
        }

        val tempFile = File(effectiveThemesDir, ".import_staging_${System.nanoTime()}.tmp")
        return try {
            val inputStream = try {
                context.contentResolver.openInputStream(uri)
            } catch (_: Throwable) {
                if (uri.scheme.equals("file", ignoreCase = true) && !uri.path.isNullOrBlank()) {
                    File(uri.path!!).inputStream()
                } else {
                    null
                }
            } ?: return ApplyThemeResult(
                packId = "",
                packName = rawDisplayName,
                appliedFields = 0,
                backupSnapshotCode = null,
                summary = "无法读取所选主题文件（请确认文件未删除或重试）",
                success = false,
                errorMessage = "无法打开输入流：$uri"
            )

            var totalRead = 0L
            inputStream.use { ins ->
                FileOutputStream(tempFile).use { fos ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        totalRead += n
                        require(totalRead <= MAX_ZIP_TOTAL_BYTES.toLong()) {
                            "所选主题包体积超出安全上限（${MAX_ZIP_TOTAL_BYTES / (1024 * 1024)}MB）"
                        }
                        fos.write(buf, 0, n)
                    }
                    fos.flush()
                }
            }
            require(totalRead >= 2L) { "所选主题包为空或内容损坏" }

            val parsed = parseFromFile(tempFile).getOrThrow()
            val ext = when {
                rawDisplayName.endsWith(".dxtheme", ignoreCase = true) -> ".dxtheme"
                rawDisplayName.endsWith(".zip", ignoreCase = true) -> ".zip"
                rawDisplayName.endsWith(".json", ignoreCase = true) -> ".json"
                isZipFile(tempFile) -> ".dxtheme"
                else -> ".json"
            }
            val cleanStem = rawDisplayName
                .substringAfterLast('/')
                .substringAfterLast('\\')
                .substringAfterLast(':')
                .substringBeforeLast('.', rawDisplayName)
                .replace(Regex("[^a-zA-Z0-9_\\-.\\u4e00-\\u9fa5]"), "_")
                .trim('_', '.', ' ')
                .take(64)
                .ifBlank { parsed.manifest.id }

            val finalFile = File(effectiveThemesDir, "$cleanStem$ext")
            if (finalFile.exists()) finalFile.delete()
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }

            importAndApplyThemeFile(
                file = finalFile,
                config = config,
                context = context,
                mountRootDir = resolveMountBaseDir(context)
            ).getOrElse { err ->
                val msg = err.message ?: "导入主题包失败"
                ApplyThemeResult(
                    packId = parsed.manifest.id,
                    packName = parsed.manifest.name,
                    appliedFields = 0,
                    backupSnapshotCode = null,
                    summary = msg,
                    success = false,
                    errorMessage = msg
                )
            }
        } catch (t: Throwable) {
            runCatching { tempFile.delete() }
            val msg = t.message ?: "导入主题包失败"
            ApplyThemeResult(
                packId = "",
                packName = rawDisplayName,
                appliedFields = 0,
                backupSnapshotCode = null,
                summary = "主题包校验或导入失败：$msg",
                success = false,
                errorMessage = msg
            )
        }
    }

    fun importAndApplyScannedEntry(
        context: Context,
        entry: ScannedV1ThemeEntry,
        config: DxConfig,
        themesDir: File
    ): ApplyThemeResult {
        val directPath = entry.filePath
        if (!directPath.isNullOrBlank()) {
            val file = File(directPath)
            if (file.isFile && file.canRead()) {
                return importAndApplyThemeFile(
                    file = file,
                    config = config,
                    context = context,
                    mountRootDir = resolveMountBaseDir(context)
                ).getOrElse { err ->
                    val msg = err.message ?: "导入主题包失败"
                    ApplyThemeResult(
                        packId = "",
                        packName = entry.displayName,
                        appliedFields = 0,
                        backupSnapshotCode = null,
                        summary = "主题包导入失败：$msg",
                        success = false,
                        errorMessage = msg
                    )
                }
            }
        }
        val uri = entry.contentUri
        if (uri != null) {
            return importAndApplyThemeUri(context, uri, config, themesDir)
        }
        val msg = "无法读取主题包文件：${entry.displayName}"
        return ApplyThemeResult(
            packId = "",
            packName = entry.displayName,
            appliedFields = 0,
            backupSnapshotCode = null,
            summary = msg,
            success = false,
            errorMessage = msg
        )
    }

    private fun resolveUriDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            uri.path?.let { p ->
                val name = File(p).name.trim()
                if (name.isNotEmpty()) return name
            }
        }
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val n = c.getString(idx)?.trim().orEmpty()
                        if (n.isNotEmpty()) return n
                    }
                }
            }
        } catch (_: Throwable) {
        }
        val seg = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.trim().orEmpty()
        return seg.ifBlank { "imported_theme.dxtheme" }
    }

    private fun autoDiscoverZipAssets(declared: ThemeAssets, entries: Set<String>): ThemeAssets {
        val wallpaper = declared.wallpaperEntry ?: listOf(
            "assets/wallpaper.jpg", "assets/wallpaper.jpeg", "assets/wallpaper.png", "assets/wallpaper.webp"
        ).firstOrNull { it in entries }

        val incomingBubble = declared.incomingBubble9Patch ?: listOf(
            "assets/bubbles/from.9.png", "assets/bubbles/from.png"
        ).firstOrNull { it in entries }

        val outgoingBubble = declared.outgoingBubble9Patch ?: listOf(
            "assets/bubbles/to.9.png", "assets/bubbles/to.png"
        ).firstOrNull { it in entries }

        val incomingBubbleDark = declared.incomingBubble9PatchDark ?: listOf(
            "assets/bubbles/from_dark.9.png", "assets/bubbles/from_dark.png"
        ).firstOrNull { it in entries }

        val incomingBubbleLight = declared.incomingBubble9PatchLight ?: listOf(
            "assets/bubbles/from_light.9.png", "assets/bubbles/from_light.png"
        ).firstOrNull { it in entries }

        val outgoingBubbleDark = declared.outgoingBubble9PatchDark ?: listOf(
            "assets/bubbles/to_dark.9.png", "assets/bubbles/to_dark.png"
        ).firstOrNull { it in entries }

        val outgoingBubbleLight = declared.outgoingBubble9PatchLight ?: listOf(
            "assets/bubbles/to_light.9.png", "assets/bubbles/to_light.png"
        ).firstOrNull { it in entries }

        val font = declared.fontEntry ?: entries.firstOrNull { p ->
            p.startsWith("assets/fonts/") && (p.endsWith(".ttf", true) || p.endsWith(".otf", true))
        }

        val icons = LinkedHashMap<String, String>(declared.iconOverrides)

        for (canonicalKey in DxHostBaseSdk.ALL_CANONICAL_ICON_KEYS) {
            if (icons.containsKey(canonicalKey)) continue
            val match = listOf(
                "assets/icons/$canonicalKey.png",
                "assets/icons/$canonicalKey.webp",
                "assets/icons/$canonicalKey.svg"
            ).firstOrNull { it in entries }
            if (match != null) {
                icons[canonicalKey] = match
            }
        }
        for (p in entries) {
            if (!p.startsWith("assets/icons/")) continue
            val lower = p.lowercase()
            if (!lower.endsWith(".png") && !lower.endsWith(".webp") && !lower.endsWith(".svg")) continue
            val fileName = p.substringAfterLast('/')
            val stem = fileName.substringBeforeLast('.').trim()
            if (stem.matches(Regex("^[a-zA-Z0-9_\\-]{1,40}$")) && !icons.containsKey(stem)) {
                icons[stem] = p
            }
        }

        return ThemeAssets(
            wallpaperEntry = wallpaper,
            fontEntry = font,
            outgoingBubble9Patch = outgoingBubble,
            incomingBubble9Patch = incomingBubble,
            incomingBubble9PatchDark = incomingBubbleDark,
            incomingBubble9PatchLight = incomingBubbleLight,
            outgoingBubble9PatchDark = outgoingBubbleDark,
            outgoingBubble9PatchLight = outgoingBubbleLight,
            iconOverrides = icons
        )
    }

    private val TOKEN_KEYS = setOf(
        "appearanceMode", "accentPreset", "customAccentRgbHex", "strokeLevel", "cardRadiusDp",
        "cardOpacityPct", "avatarRadiusPct", "uiScalePct", "fontScalePct", "redPacketCardStyle",
        "redPacketBgHex", "redPacketOpenedBgHex", "redPacketBorderHex", "redPacketWatermarkIconKey",
        "defaultChatTextColorSelfHex", "defaultChatTextColorOtherHex", "appMsgCardStyle",
        "patternStyle", "patternTint", "patternScalePct", "patternWeightPct", "patternOpacityPct",
        "patternSaturationPct", "wallpaperBlurLevel", "veilPercent", "darkOverrides", "lightOverrides"
    )
    private val LAYOUT_KEYS = setOf(
        "bannerStyle", "bannerDisplayMode", "bannerHeightPct", "bannerScalePct", "bannerCapsuleHeightDp",
        "bannerCapsuleRadiusPct", "bannerCapsuleOpacityPct", "bannerCapsuleGapDp", "bannerCapsuleStrokeLevel",
        "dockHeightDp", "dockWidthPct", "dockScalePct", "dockPlusButton", "leftHandedDock",
        "chatCardMarginXPct", "chatCardGapYPct", "chatCardRadiusMode", "pinnedStar", "chatCapsuleChrome",
        "chatCapsuleOpacityPct", "chatChromePeek", "momentsPhotoLayout", "momentsMaxTextLines",
        "momentsCommentSymbol", "momentsCommentContainer", "momentsCommentRadiusDp"
    )
    private val MOTION_KEYS = setOf(
        "chatTransitionStyle", "chatTransitionSpeedPct", "sendAnimStyle", "bubbleAnimSpeedPct",
        "inputPopAnim", "inputDeleteParticles", "typingWave", "voiceWave", "headerMorph",
        "openingAnimPreset", "bubbleCurve", "transitionCurve", "switchCurve"
    )
    private val INTERACTION_KEYS = setOf(
        "doubleTapBubbleMode", "swipeQuoteEnabled", "momentsTapDetailEnabled",
        "momentsCollapseSnapBack", "bannerWeatherAlert", "bannerCourseAlert"
    )

    private fun extractSectionFromFlatConfig(flat: JSONObject?, allowedKeys: Set<String>): JSONObject? {
        if (flat == null) return null
        val out = JSONObject()
        val it = flat.keys()
        while (it.hasNext()) {
            val k = it.next()
            if (k in allowedKeys) {
                out.put(k, flat.get(k))
            }
        }
        return if (out.length() > 0) out else null
    }

    private fun mergeIconMapIntoAssets(assetsObj: JSONObject?, iconMapObj: JSONObject?): JSONObject? {
        if (iconMapObj == null || iconMapObj.length() == 0) return assetsObj
        val merged = JSONObject()
        if (assetsObj != null) {
            val it = assetsObj.keys()
            while (it.hasNext()) {
                val k = it.next()
                merged.put(k, assetsObj.get(k))
            }
        }
        val existingIcons = merged.optJSONObject("iconOverrides")
        val combinedIcons = mergeJsonObjects(iconMapObj, existingIcons) ?: iconMapObj
        merged.put("iconOverrides", combinedIcons)
        return merged
    }

    private fun parseSlotJsonMap(obj: JSONObject?): Map<DxUiSlotId, String> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<DxUiSlotId, String>()
        val keys = obj.keys()
        var count = 0
        while (keys.hasNext()) {
            val k = keys.next().trim()
            require(++count <= 32) { "槽位覆写规则超出上限 (32)" }
            val slot = DxUiSlotId.fromNameOrNull(k)
                ?: throw IllegalArgumentException("未知的 UI 槽位标识：$k")
            out[slot] = obj.get(k).toString()
        }
        return out
    }

    internal fun validateSafeRelativePath(path: String) {
        require(path.isNotBlank() && path.length <= 160) { "非法资源路径：$path" }
        require(!path.startsWith("/") && !path.startsWith("\\")) { "禁止绝对路径：$path" }
        require(!path.contains('\\') && !path.contains('\u0000') && !path.contains(':')) {
            "路径包含非法字符：$path"
        }
        val lower = path.lowercase()
        require(!lower.contains("%2e") && !lower.contains("%2f") && !lower.contains("%5c")) {
            "禁止 URL 编码路径穿越：$path"
        }
        val segments = path.split('/')
        require(segments.size in 1..6) { "路径层级过深：$path" }
        for (seg in segments) {
            require(seg.isNotEmpty() && seg != "." && seg != "..") { "禁止路径穿越（..）：$path" }
            require(seg.none { it.code < 0x20 }) { "路径包含控制字符：$path" }
        }
        val fileName = segments.last()
        val ext = fileName.substringAfterLast('.', "").lowercase()
        require(ext.isNotEmpty()) { "文件缺少扩展名：$path" }
        require(ext !in FORBIDDEN_EXTENSIONS) { "安全拦截：禁止主题包携带可执行/二进制代码文件（.$ext）" }
        require(ext in ALLOWED_ASSET_EXTENSIONS) { "不支持的主题资源格式（.$ext）：$path" }
    }

    private fun validateSafeDirectoryPath(path: String) {
        require(path.length <= 160 && !path.startsWith("/") && !path.contains('\\') && !path.contains(':')) {
            "非法目录路径：$path"
        }
        val lower = path.lowercase()
        require(!lower.contains("%2e")) { "禁止目录穿越：$path" }
        val segments = path.split('/')
        require(segments.size <= 5) { "目录层级过深：$path" }
        for (seg in segments) {
            require(seg.isNotEmpty() && seg != "." && seg != "..") { "禁止目录穿越（..）：$path" }
        }
    }

    fun parseAndValidateColorHex(raw: String): Int {
        val trimmed = raw.trim()
        require(HEX_RGB_REGEX.matches(trimmed)) { "颜色格式无效（需 #RRGGBB 或 #AARRGGBB）：$raw" }
        val hex = trimmed.substring(1)
        val parsed = hex.toLong(16)
        return if (hex.length == 6) {
            (0xFF000000L or parsed).toInt()
        } else {
            parsed.toInt()
        }
    }

    fun parseAndValidateBezier(arr: JSONArray): CubicBezier {
        require(arr.length() == 4) { "贝塞尔曲线必须包含 4 个控制点 [x1, y1, x2, y2]" }
        val x1 = arr.getDouble(0).toFloat()
        val y1 = arr.getDouble(1).toFloat()
        val x2 = arr.getDouble(2).toFloat()
        val y2 = arr.getDouble(3).toFloat()
        require(x1.isFinite() && y1.isFinite() && x2.isFinite() && y2.isFinite()) { "贝塞尔曲线数值无效" }
        require(x1 in 0f..1f && x2 in 0f..1f) { "贝塞尔曲线 x1/x2 必须在 [0, 1] 范围内" }
        require(y1 in -2f..3f && y2 in -2f..3f) { "贝塞尔曲线 y1/y2 超出安全范围 [-2, 3]" }
        return CubicBezier(x1, y1, x2, y2)
    }

    private fun parseManifest(
        o: JSONObject,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): ThemeManifest {
        val id = o.optString("id", "").trim()
        require(ID_REGEX.matches(id)) { "主题 ID 不合法（仅允许 2-48 位小写字母、数字、下划线或连字符）：$id" }
        val name = o.optString("name", "").trim()
        require(name.isNotEmpty() && name.length <= 64) { "主题名称不能为空且不超过 64 字符" }
        val author = o.optString("author", "Unknown").trim().take(48).ifBlank { "Unknown" }
        val version = o.optString("version", "1.0.0").trim()
        require(version.isNotEmpty() && version.length <= 32) { "主题版本号无效" }
        val schema = o.optInt("engineSchema", 1)
        require(schema in 1..MAX_SUPPORTED_SCHEMA) {
            "不支持的主题包引擎协议版本 engineSchema=$schema（当前支持 1..$MAX_SUPPORTED_SCHEMA）"
        }
        val rawMinCore = o.optString("minDxCoreVersion", "").trim()
            .ifBlank { o.optString("minCoreVersion", "1.0.0").trim() }
            .ifBlank { "1.0.0" }
            .take(32)
        checkCoreVersionCompatibility(rawMinCore, currentCoreVersion).getOrThrow()

        val rawTakeoverMode = o.optString("takeoverMode", "").trim().lowercase()
        val takeoverMode = if (rawTakeoverMode.isEmpty()) {
            DxHostBaseSdk.TAKEOVER_NONE
        } else {
            require(rawTakeoverMode in VALID_TAKEOVER_MODES) {
                "不支持的接管模式 takeoverMode='$rawTakeoverMode'（允许：$VALID_TAKEOVER_MODES）"
            }
            rawTakeoverMode
        }

        val disabledSlotsArr = o.optJSONArray("disableBuiltinSlots")
        val disabledSlots = LinkedHashSet<String>()
        if (disabledSlotsArr != null) {
            require(disabledSlotsArr.length() <= 32) { "disableBuiltinSlots 槽位数量超出上限 (32)" }
            for (i in 0 until disabledSlotsArr.length()) {
                val rawSlot = disabledSlotsArr.optString(i, "").trim()
                val normSlot = DxHostBaseSdk.normalizeSlotKey(rawSlot)
                require(normSlot in DxHostBaseSdk.CANONICAL_SLOT_KEYS) {
                    "disableBuiltinSlots 包含未知槽位：$rawSlot（有效槽位：${DxHostBaseSdk.CANONICAL_SLOT_KEYS}）"
                }
                disabledSlots.add(normSlot)
            }
        }

        val desc = o.optString("description", "").trim().take(240)
        val previewHex = o.optString("previewAccentHex", "").trim().takeIf { it.isNotEmpty() }?.also {
            parseAndValidateColorHex(it)
        }
        val tagsArr = o.optJSONArray("tags")
        val tags = if (tagsArr != null) {
            (0 until minOf(tagsArr.length(), 8)).mapNotNull {
                tagsArr.optString(it).trim().take(16).takeIf(String::isNotEmpty)
            }
        } else {
            emptyList()
        }
        return ThemeManifest(
            id = id,
            name = name,
            author = author,
            version = version,
            description = desc,
            minDxCoreVersion = rawMinCore,
            engineSchema = schema,
            tags = tags,
            previewAccentHex = previewHex,
            takeoverMode = takeoverMode,
            disableBuiltinSlots = disabledSlots
        )
    }

    private fun parseTokens(o: JSONObject): ThemeTokens {
        val mode = optEnum(o, "appearanceMode", VALID_MODES)
        val accent = optEnum(o, "accentPreset", VALID_ACCENTS)
        val customRgb = o.optString("customAccentRgbHex", "").trim().takeIf { it.isNotEmpty() }?.also {
            parseAndValidateColorHex(it)
        }
        val redPacket = optEnum(o, "redPacketCardStyle", VALID_RED_PACKET_STYLES)
        val redPacketBgHex = optColorHex(o, "redPacketBgHex")
        val redPacketOpenedBgHex = optColorHex(o, "redPacketOpenedBgHex")
        val redPacketBorderHex = optColorHex(o, "redPacketBorderHex")
        val redPacketWatermarkKey = o.optString("redPacketWatermarkIconKey", "").trim().takeIf { it.isNotEmpty() }?.also {
            require(it.matches(Regex("^[a-zA-Z0-9_\\-]{1,40}$"))) { "非法红包水印图标键：$it" }
        }
        val defaultChatSelfHex = optColorHex(o, "defaultChatTextColorSelfHex")
        val defaultChatOtherHex = optColorHex(o, "defaultChatTextColorOtherHex")
        val appMsgCardStyle = optEnum(o, "appMsgCardStyle", VALID_APP_MSG_CARD_STYLES)
        val pattern = optEnum(o, "patternStyle", VALID_PATTERNS)
        val patternTint = optEnum(o, "patternTint", VALID_PATTERN_TINTS)

        return ThemeTokens(
            appearanceMode = mode,
            accentPreset = accent,
            customAccentRgbHex = customRgb,
            strokeLevel = optIntInRange(o, "strokeLevel", 0..2),
            cardRadiusDp = optIntInRange(o, "cardRadiusDp", 0..36),
            cardOpacityPct = optIntInRange(o, "cardOpacityPct", 0..100),
            avatarRadiusPct = optIntInRange(o, "avatarRadiusPct", 0..50),
            uiScalePct = optIntInRange(o, "uiScalePct", 80..125),
            fontScalePct = optIntInRange(o, "fontScalePct", 80..130),
            redPacketCardStyle = redPacket,
            redPacketBgHex = redPacketBgHex,
            redPacketOpenedBgHex = redPacketOpenedBgHex,
            redPacketBorderHex = redPacketBorderHex,
            redPacketWatermarkIconKey = redPacketWatermarkKey,
            defaultChatTextColorSelfHex = defaultChatSelfHex,
            defaultChatTextColorOtherHex = defaultChatOtherHex,
            appMsgCardStyle = appMsgCardStyle,
            patternStyle = pattern,
            patternTint = patternTint,
            patternScalePct = optIntInRange(o, "patternScalePct", 35..250),
            patternWeightPct = optIntInRange(o, "patternWeightPct", 35..250),
            patternOpacityPct = optIntInRange(o, "patternOpacityPct", 0..100),
            patternSaturationPct = optIntInRange(o, "patternSaturationPct", 0..100),
            wallpaperBlurLevel = optIntInRange(o, "wallpaperBlurLevel", 0..100),
            veilPercent = optIntInRange(o, "veilPercent", 0..95),
            darkOverrides = parseColorTokenMap(o.optJSONObject("darkOverrides")),
            lightOverrides = parseColorTokenMap(o.optJSONObject("lightOverrides"))
        )
    }

    private fun optColorHex(o: JSONObject, key: String): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val v = o.optString(key, "").trim()
        if (v.isEmpty()) return null
        parseAndValidateColorHex(v)
        return v
    }

    private fun parseLayout(o: JSONObject): ThemeLayout = ThemeLayout(
        bannerStyle = optEnum(o, "bannerStyle", VALID_BANNER_STYLES),
        bannerDisplayMode = optEnum(o, "bannerDisplayMode", VALID_BANNER_MODES),
        bannerHeightPct = optIntInRange(o, "bannerHeightPct", 60..160),
        bannerScalePct = optIntInRange(o, "bannerScalePct", 60..140),
        bannerCapsuleHeightDp = optIntInRange(o, "bannerCapsuleHeightDp", 24..72),
        bannerCapsuleRadiusPct = optIntInRange(o, "bannerCapsuleRadiusPct", 0..50),
        bannerCapsuleOpacityPct = optIntInRange(o, "bannerCapsuleOpacityPct", 0..100),
        bannerCapsuleGapDp = optIntInRange(o, "bannerCapsuleGapDp", 0..32),
        bannerCapsuleStrokeLevel = optIntInRange(o, "bannerCapsuleStrokeLevel", 0..3),
        dockHeightDp = optIntInRange(o, "dockHeightDp", 38..88),
        dockWidthPct = optIntInRange(o, "dockWidthPct", 55..100),
        dockScalePct = optIntInRange(o, "dockScalePct", 65..135),
        dockPlusButton = optNullableBool(o, "dockPlusButton"),
        leftHandedDock = optNullableBool(o, "leftHandedDock"),
        chatCardMarginXPct = optIntInRange(o, "chatCardMarginXPct", 0..18),
        chatCardGapYPct = optIntInRange(o, "chatCardGapYPct", 0..16),
        chatCardRadiusMode = optIntInRange(o, "chatCardRadiusMode", 0..2),
        pinnedStar = optNullableBool(o, "pinnedStar"),
        chatCapsuleChrome = optNullableBool(o, "chatCapsuleChrome"),
        chatCapsuleOpacityPct = optIntInRange(o, "chatCapsuleOpacityPct", 0..100),
        chatChromePeek = optNullableBool(o, "chatChromePeek"),
        momentsPhotoLayout = optEnum(o, "momentsPhotoLayout", VALID_MOMENTS_LAYOUTS),
        momentsMaxTextLines = optIntInRange(o, "momentsMaxTextLines", 0..20),
        momentsCommentSymbol = optEnum(o, "momentsCommentSymbol", VALID_COMMENT_SYMBOLS),
        momentsCommentContainer = optEnum(o, "momentsCommentContainer", VALID_COMMENT_CONTAINERS),
        momentsCommentRadiusDp = optIntInRange(o, "momentsCommentRadiusDp", 0..28)
    )

    private fun parseMotion(o: JSONObject): ThemeMotion = ThemeMotion(
        chatTransitionStyle = optEnum(o, "chatTransitionStyle", VALID_CHAT_TRANSITIONS),
        chatTransitionSpeedPct = optIntInRange(o, "chatTransitionSpeedPct", 40..250),
        sendAnimStyle = optEnum(o, "sendAnimStyle", VALID_SEND_ANIMS),
        bubbleAnimSpeedPct = optIntInRange(o, "bubbleAnimSpeedPct", 40..250),
        inputPopAnim = optNullableBool(o, "inputPopAnim"),
        inputDeleteParticles = optNullableBool(o, "inputDeleteParticles"),
        typingWave = optNullableBool(o, "typingWave"),
        voiceWave = optNullableBool(o, "voiceWave"),
        headerMorph = optNullableBool(o, "headerMorph"),
        openingAnimPreset = optEnum(o, "openingAnimPreset", VALID_OPENING_ANIMS),
        bubbleCurve = o.optJSONArray("bubbleCurve")?.let(::parseAndValidateBezier),
        transitionCurve = o.optJSONArray("transitionCurve")?.let(::parseAndValidateBezier),
        switchCurve = o.optJSONArray("switchCurve")?.let(::parseAndValidateBezier)
    )

    private fun parseInteractions(o: JSONObject): ThemeInteractions = ThemeInteractions(
        doubleTapBubbleMode = optEnum(o, "doubleTapBubbleMode", VALID_DOUBLE_TAP_MODES),
        swipeQuoteEnabled = optNullableBool(o, "swipeQuoteEnabled"),
        momentsTapDetailEnabled = optNullableBool(o, "momentsTapDetailEnabled"),
        momentsCollapseSnapBack = optNullableBool(o, "momentsCollapseSnapBack"),
        bannerWeatherAlert = optNullableBool(o, "bannerWeatherAlert"),
        bannerCourseAlert = optNullableBool(o, "bannerCourseAlert")
    )

    private fun parseAssets(o: JSONObject, archiveEntries: Set<String>?): ThemeAssets {
        fun readAssetPath(key: String): String? {
            if (!o.has(key) || o.isNull(key)) return null
            val p = o.optString(key, "").trim()
            if (p.isEmpty()) return null
            validateSafeRelativePath(p)
            if (archiveEntries != null) {
                require(p in archiveEntries) { "主题包引用的资源不存在：$p" }
            }
            return p
        }
        val icons = LinkedHashMap<String, String>()
        val iconsObj = o.optJSONObject("iconOverrides")
        if (iconsObj != null) {
            val keys = iconsObj.keys()
            var count = 0
            while (keys.hasNext()) {
                val slot = keys.next().trim()
                require(++count <= 64) { "自定义图标覆写数量超出限制 (64)" }
                require(slot.matches(Regex("^[a-zA-Z0-9_\\-]{1,40}$"))) { "非法图标槽位名：$slot" }
                val v = iconsObj.optString(slot, "").trim()
                require(v.isNotEmpty() && v.length <= 2048) { "图标槽位内容异常：$slot" }
                if (v.contains("/") || v.endsWith(".svg", true)) {
                    validateSafeRelativePath(v)
                    if (archiveEntries != null) {
                        require(v in archiveEntries) { "图标资源缺失：$v" }
                    }
                }
                icons[slot] = v
            }
        }
        return ThemeAssets(
            wallpaperEntry = readAssetPath("wallpaper"),
            fontEntry = readAssetPath("font"),
            outgoingBubble9Patch = readAssetPath("outgoingBubble9Patch"),
            incomingBubble9Patch = readAssetPath("incomingBubble9Patch"),
            incomingBubble9PatchDark = readAssetPath("incomingBubble9PatchDark"),
            incomingBubble9PatchLight = readAssetPath("incomingBubble9PatchLight"),
            outgoingBubble9PatchDark = readAssetPath("outgoingBubble9PatchDark"),
            outgoingBubble9PatchLight = readAssetPath("outgoingBubble9PatchLight"),
            iconOverrides = icons
        )
    }

    private fun parseColorTokenMap(o: JSONObject?): Map<String, String> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, String>()
        val keys = o.keys()
        var count = 0
        while (keys.hasNext()) {
            val k = keys.next().trim()
            require(++count <= 48) { "色板覆盖项超出上限 (48)" }
            val v = o.optString(k, "").trim()
            parseAndValidateColorHex(v)
            out[k] = v
        }
        return out
    }

    private fun optEnum(o: JSONObject, key: String, allowed: Set<String>): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val v = o.optString(key, "").trim()
        require(v in allowed) { "字段 $key 的值 '$v' 不在允许列表 $allowed 内" }
        return v
    }

    private fun optIntInRange(o: JSONObject, key: String, range: IntRange): Int? {
        if (!o.has(key) || o.isNull(key)) return null
        val raw = o.opt(key)
        require(raw is Number) { "字段 $key 必须为整数" }
        val v = raw.toInt()
        require(v in range) { "字段 $key=$v 超出安全范围 $range" }
        return v
    }

    private fun optNullableBool(o: JSONObject, key: String): Boolean? {
        if (!o.has(key) || o.isNull(key)) return null
        val raw = o.opt(key)
        require(raw is Boolean) { "字段 $key 必须为布尔值" }
        return raw
    }

    private fun mergeJsonObjects(base: JSONObject?, override: JSONObject?): JSONObject? {
        if (base == null && override == null) return null
        val merged = JSONObject()
        if (base != null) {
            val it = base.keys()
            while (it.hasNext()) {
                val k = it.next()
                merged.put(k, base.get(k))
            }
        }
        if (override != null) {
            val it = override.keys()
            while (it.hasNext()) {
                val k = it.next()
                merged.put(k, override.get(k))
            }
        }
        return merged
    }

    internal fun parseHexOverridesToIntMap(hexMap: Map<String, String>): Map<String, Int> {
        if (hexMap.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Int>(hexMap.size)
        for ((k, hex) in hexMap) {
            runCatching { parseAndValidateColorHex(hex) }.onSuccess { argb ->
                out[k.trim()] = argb
            }
        }
        return out
    }

    private fun clearThemeProvidedTokens(config: DxConfig) {
        config.setThemeDefaultChatTextColorSelf(0)
        config.setThemeDefaultChatTextColorOther(0)
        config.setRedPacketBgHex("")
        config.setRedPacketOpenedBgHex("")
        config.setRedPacketBorderHex("")
        config.setRedPacketWatermarkIconKey("")
        config.setAppMsgCardStyle(DxConfig.APP_MSG_CARD_NATIVE)
    }

    private fun applyPackFieldsToConfig(effectivePack: DxThemePack, config: DxConfig): Int {
        var count = 0
        val t = effectivePack.tokens
        t.appearanceMode?.let { config.setGlobalBgMonetMode(it); count++ }
        t.accentPreset?.let { config.setDotLineAccent(it); count++ }
        t.customAccentRgbHex?.let { hex ->
            config.setDotLineCustomAccentRgb(parseAndValidateColorHex(hex))
            if (t.accentPreset == null) config.setDotLineAccent(DxConfig.ACCENT_CUSTOM_RGB)
            count++
        }
        t.strokeLevel?.let { config.setDotLineStrokeLevel(it); count++ }
        t.cardRadiusDp?.let { config.setGlobalCardRadiusDp(it); count++ }
        t.cardOpacityPct?.let { config.setMomentsCardOpacityPct(it); count++ }
        t.avatarRadiusPct?.let { config.setGlobalAvatarRadiusPct(it); count++ }
        t.uiScalePct?.let { config.setUiScalePct(it); count++ }
        t.fontScalePct?.let { config.setFontScalePct(it); count++ }
        t.redPacketCardStyle?.let { config.setRedPacketCardStyle(it); count++ }

        config.setRedPacketBgHex(t.redPacketBgHex.orEmpty())
        if (!t.redPacketBgHex.isNullOrBlank()) count++
        config.setRedPacketOpenedBgHex(t.redPacketOpenedBgHex.orEmpty())
        if (!t.redPacketOpenedBgHex.isNullOrBlank()) count++
        config.setRedPacketBorderHex(t.redPacketBorderHex.orEmpty())
        if (!t.redPacketBorderHex.isNullOrBlank()) count++
        config.setRedPacketWatermarkIconKey(t.redPacketWatermarkIconKey.orEmpty())
        if (!t.redPacketWatermarkIconKey.isNullOrBlank()) count++

        val defaultSelf = t.defaultChatTextColorSelfHex?.let { parseAndValidateColorHex(it) } ?: 0
        config.setThemeDefaultChatTextColorSelf(defaultSelf)
        if (defaultSelf != 0) count++
        val defaultOther = t.defaultChatTextColorOtherHex?.let { parseAndValidateColorHex(it) } ?: 0
        config.setThemeDefaultChatTextColorOther(defaultOther)
        if (defaultOther != 0) count++

        t.appMsgCardStyle?.let { config.setAppMsgCardStyle(it); count++ }

        t.patternStyle?.let { config.setCanvasPatternStyle(it); count++ }
        t.patternTint?.let { config.setCanvasPatternTintPreset(it); count++ }
        t.patternScalePct?.let { config.setCanvasPatternScalePct(it); count++ }
        t.patternWeightPct?.let { config.setCanvasPatternWeightPct(it); count++ }
        t.patternOpacityPct?.let { config.setCanvasPatternOpacityPct(it); count++ }
        t.patternSaturationPct?.let { config.setCanvasPatternSaturationPct(it); count++ }
        t.wallpaperBlurLevel?.let { config.setWallpaperBlurLevel(it); count++ }
        t.veilPercent?.let { config.setGlobalBgVeilPercent(it); count++ }

        val l = effectivePack.layout
        l.bannerStyle?.let { config.setBannerStyle(it); count++ }
        l.bannerDisplayMode?.let { config.setBannerDisplayMode(it); count++ }
        l.bannerHeightPct?.let { config.setBannerHeightPct(it); count++ }
        l.bannerScalePct?.let { config.setBannerScalePct(it); count++ }
        l.bannerCapsuleHeightDp?.let { config.setBannerCapsuleHeightDp(it); count++ }
        l.bannerCapsuleRadiusPct?.let { config.setBannerCapsuleRadiusPct(it); count++ }
        l.bannerCapsuleOpacityPct?.let { config.setBannerCapsuleOpacityPct(it); count++ }
        l.bannerCapsuleGapDp?.let { config.setBannerCapsuleGapDp(it); count++ }
        l.bannerCapsuleStrokeLevel?.let { config.setBannerCapsuleStrokeLevel(it); count++ }
        l.dockHeightDp?.let { config.setDockHeightDp(it); count++ }
        l.dockWidthPct?.let { config.setDockWidthPct(it); count++ }
        l.dockScalePct?.let { config.setDockScalePct(it); count++ }
        l.dockPlusButton?.let { config.setDockPlusButtonEnabled(it); count++ }
        l.leftHandedDock?.let { config.setGlobalBgLeftHanded(it); count++ }
        l.chatCardMarginXPct?.let { config.setChatCardMarginXPct(it); count++ }
        l.chatCardGapYPct?.let { config.setChatCardGapYPct(it); count++ }
        l.chatCardRadiusMode?.let { config.setChatCardRadiusMode(it); count++ }
        l.pinnedStar?.let { config.setPinnedStarEnabled(it); count++ }
        l.chatCapsuleChrome?.let { config.setChatCapsuleChromeEnabled(it); count++ }
        l.chatCapsuleOpacityPct?.let { config.setChatCapsuleOpacityPct(it); count++ }
        l.chatChromePeek?.let { config.setChatChromePeekEnabled(it); count++ }
        l.momentsPhotoLayout?.let { config.setMomentsPhotoLayout(it); count++ }
        l.momentsMaxTextLines?.let { config.setMomentsMaxTextLines(it); count++ }
        l.momentsCommentSymbol?.let { config.setMomentsCommentSymbolStyle(it); count++ }
        l.momentsCommentContainer?.let { config.setMomentsCommentContainerStyle(it); count++ }
        l.momentsCommentRadiusDp?.let { config.setMomentsCommentRadiusDp(it); count++ }

        val m = effectivePack.motion
        m.chatTransitionStyle?.let { config.setChatTransitionStyle(it); count++ }
        m.chatTransitionSpeedPct?.let { config.setChatTransitionSpeedPct(it); count++ }
        m.sendAnimStyle?.let { config.setSendAnimStyle(it); count++ }
        m.bubbleAnimSpeedPct?.let { config.setBubbleAnimSpeedPct(it); count++ }
        m.inputPopAnim?.let { config.setInputPopAnimEnabled(it); count++ }
        m.inputDeleteParticles?.let { config.setInputDeleteParticlesEnabled(it); count++ }
        m.typingWave?.let { config.setTypingWaveEnabled(it); count++ }
        m.voiceWave?.let { config.setVoiceWaveEnabled(it); count++ }
        m.headerMorph?.let { config.setHeaderMorphEnabled(it); count++ }
        m.openingAnimPreset?.let { config.setOpeningAnimPreset(it); count++ }

        val inter = effectivePack.interactions
        inter.doubleTapBubbleMode?.let { config.setDoubleTapBubbleMode(it); count++ }
        inter.swipeQuoteEnabled?.let { config.setSwipeQuoteEnabled(it); count++ }
        inter.momentsTapDetailEnabled?.let { config.setMomentsTapDetailEnabled(it); count++ }
        inter.momentsCollapseSnapBack?.let { config.setMomentsCollapseSnapBackEnabled(it); count++ }
        inter.bannerWeatherAlert?.let { config.setBannerWeatherAlertEnabled(it); count++ }
        inter.bannerCourseAlert?.let { config.setBannerCourseAlertEnabled(it); count++ }

        return count
    }

    fun applyThemePack(
        pack: DxThemePack,
        config: DxConfig,
        context: Context? = null,
        mountBaseDir: File? = null,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): ApplyThemeResult {
        if (DxHostBaseSdk.isV2ModulePackActive()) {
            val activeV2 = DxHostBaseSdk.getActiveV2Summary()
            val label = activeV2?.let { "「${it.packName}」(${it.takeoverMode})" } ?: "V2 模块主题包"
            val msg = "当前正由 $label 接管（V2 优先级高于微信内 V1 主题），请先在模块管理器卸载 V2 包后再切换。"
            return ApplyThemeResult(
                packId = pack.manifest.id,
                packName = pack.manifest.name,
                appliedFields = 0,
                backupSnapshotCode = null,
                summary = msg,
                success = false,
                errorMessage = msg
            )
        }

        val compat = checkCoreVersionCompatibility(pack.manifest.minDxCoreVersion, currentCoreVersion)
        if (compat.isFailure) {
            val errMsg = compat.exceptionOrNull()?.message
                ?: "主题包需要 DX 核心版本 >= ${pack.manifest.minDxCoreVersion}（当前 $currentCoreVersion）"
            return ApplyThemeResult(
                packId = pack.manifest.id,
                packName = pack.manifest.name,
                appliedFields = 0,
                backupSnapshotCode = null,
                summary = errMsg,
                success = false,
                errorMessage = errMsg
            )
        }

        val existingBackup = loadBackupSnapshot(config, context)
        val backupCode = if (existingBackup == null && config.getActiveThemePackId().isEmpty()) {
            DxConfigShareCodec.exportCode(config).also {
                saveBackupSnapshot(config, context, it)
            }
        } else {
            existingBackup
        }

        var effectivePack = pack
        var mountedAssets: DxMountedThemeAssets? = pack.mountedAssets
        if (mountedAssets == null && pack.sourcePath.isNotBlank()) {
            val srcFile = File(pack.sourcePath)
            if (srcFile.isFile && srcFile.canRead() && isZipFile(srcFile)) {
                val targetMountRoot = mountBaseDir ?: resolveMountBaseDir(context)
                if (targetMountRoot != null) {
                    val extracted = extractZipThemePack(
                        zipBytes = srcFile.readBytes(),
                        mountRootDir = targetMountRoot,
                        sourcePath = pack.sourcePath,
                        currentCoreVersion = currentCoreVersion
                    )
                    if (extracted.isSuccess) {
                        val (extPack, assets) = extracted.getOrThrow()
                        effectivePack = extPack
                        mountedAssets = assets
                    }
                }
            }
        }

        var count = applyPackFieldsToConfig(effectivePack, config)

        val darkIntOverrides = parseHexOverridesToIntMap(effectivePack.tokens.darkOverrides)
        val lightIntOverrides = parseHexOverridesToIntMap(effectivePack.tokens.lightOverrides)
        DxHostBaseSdk.setSemanticColorOverrides(darkIntOverrides, lightIntOverrides)
        if (darkIntOverrides.isNotEmpty() || lightIntOverrides.isNotEmpty()) {
            count += darkIntOverrides.size + lightIntOverrides.size
        }

        if (mountedAssets != null && mountedAssets.mountedAssetCount() > 0) {
            mountedAssets.wallpaperPath?.let { wp ->
                config.setCustomWallpaperPath(wp)
                count++
            }
            DxHostBaseSdk.mountThemeAssets(mountedAssets, context = context)
            mountBubblesAndFontIfAndroid(mountedAssets, config, context)
        } else {
            DxHostBaseSdk.unmountThemeAssets()
        }

        config.setActiveThemePackId(effectivePack.manifest.id)
        config.setActiveThemePackPath(effectivePack.sourcePath)
        activeThemePack = effectivePack

        val assetSuffix = mountedAssets?.mountedAssetCount()?.takeIf { it > 0 }?.let { " · 挂载 $it 项资源" } ?: ""
        return ApplyThemeResult(
            packId = effectivePack.manifest.id,
            packName = effectivePack.manifest.name,
            appliedFields = count,
            backupSnapshotCode = backupCode,
            summary = "已应用主题「${effectivePack.manifest.name}」（生效 $count 项配置$assetSuffix）",
            success = true,
            mountedAssets = mountedAssets
        )
    }

    fun mountExternalV2Zip(
        context: Context,
        config: DxConfig,
        zipFile: File,
        sourceLabel: String = "module_v2"
    ): V2MountResult = mountExternalV2ZipInternal(
        context = context,
        config = config,
        zipFile = zipFile,
        sourceLabel = sourceLabel,
        mountBaseDirOverride = null
    )

    internal fun mountExternalV2ZipInternal(
        context: Context?,
        config: DxConfig,
        zipFile: File,
        sourceLabel: String = "module_v2",
        mountBaseDirOverride: File? = null,
        currentCoreVersion: String = DxConstants.MODULE_VERSION
    ): V2MountResult {
        return try {
            if (!zipFile.isFile || !zipFile.canRead()) {
                return V2MountResult(ok = false, message = "V2 主题包文件不存在或不可读：${zipFile.name}")
            }
            val fileLen = zipFile.length()
            if (fileLen !in 22L..MAX_ZIP_TOTAL_BYTES.toLong()) {
                return V2MountResult(ok = false, message = "V2 主题包体积异常（$fileLen 字节）")
            }
            if (!isZipFile(zipFile)) {
                return V2MountResult(ok = false, message = "V2 主题包必须为标准 ZIP 压缩包格式")
            }

            val zipBytes = zipFile.readBytes()
            val shaPrefix = computeSha256Prefix(zipBytes, 12)
            val baseDir = mountBaseDirOverride ?: resolveV2ActiveBaseDir(context)
                ?: return V2MountResult(ok = false, message = "无法解析 V2 挂载目录")
            val targetRoot = File(baseDir, shaPrefix)

            val extracted = extractZipThemePack(
                zipBytes = zipBytes,
                mountRootDir = targetRoot,
                sourcePath = zipFile.absolutePath,
                currentCoreVersion = currentCoreVersion
            )
            if (extracted.isFailure) {
                val err = extracted.exceptionOrNull()?.message ?: "V2 主题包解析或校验失败"
                return V2MountResult(ok = false, message = err)
            }

            val (pack, mounted) = extracted.getOrThrow()
            val effectiveTakeoverMode = if (pack.manifest.takeoverMode == DxHostBaseSdk.TAKEOVER_NONE) {
                DxHostBaseSdk.TAKEOVER_SKIN
            } else {
                pack.manifest.takeoverMode
            }

            saveV2BackupSnapshotIfAbsent(config, context)

            applyPackFieldsToConfig(pack, config)

            val darkIntOverrides = parseHexOverridesToIntMap(pack.tokens.darkOverrides)
            val lightIntOverrides = parseHexOverridesToIntMap(pack.tokens.lightOverrides)

            if (mounted.mountedAssetCount() > 0) {
                mounted.wallpaperPath?.let { wp ->
                    config.setCustomWallpaperPath(wp)
                }
                DxHostBaseSdk.mountThemeAssets(mounted, context = context)
                mountBubblesAndFontIfAndroid(mounted, config, context)
            } else {
                DxHostBaseSdk.unmountThemeAssets()
            }

            DxHostBaseSdk.setActiveV2Takeover(
                packId = pack.manifest.id,
                packName = pack.manifest.name,
                packVersion = pack.manifest.version,
                takeoverMode = effectiveTakeoverMode,
                disabledSlots = pack.manifest.disableBuiltinSlots,
                darkOverrides = darkIntOverrides,
                lightOverrides = lightIntOverrides,
                sourceLabel = sourceLabel
            )

            config.setActiveThemePackId(pack.manifest.id)
            config.setActiveThemePackPath(zipFile.absolutePath)
            activeThemePack = pack

            runCatching {
                baseDir.listFiles()?.forEach { child ->
                    if (child.isDirectory && child.name != shaPrefix) {
                        child.deleteRecursively()
                    }
                }
            }

            V2MountResult(
                ok = true,
                packId = pack.manifest.id,
                packName = pack.manifest.name,
                packVersion = pack.manifest.version,
                takeoverMode = effectiveTakeoverMode,
                message = "已挂载 V2 主题包「${pack.manifest.name}」v${pack.manifest.version}（模式：$effectiveTakeoverMode · 资源 ${mounted.mountedAssetCount()} 项）"
            )
        } catch (t: Throwable) {
            V2MountResult(
                ok = false,
                message = "挂载 V2 主题包失败：${t.message ?: t.javaClass.simpleName}"
            )
        }
    }

    fun clearExternalV2Mount(context: Context, config: DxConfig) {
        clearExternalV2MountInternal(context, config)
    }

    internal fun clearExternalV2MountInternal(context: Context?, config: DxConfig) {
        val prevMounted = DxHostBaseSdk.getMountedThemeAssets()
        DxHostBaseSdk.clearActiveV2Takeover()
        DxHostBaseSdk.unmountThemeAssets()
        clearThemeProvidedTokens(config)

        val backup = loadV2BackupSnapshot(config, context)
        if (backup != null) {
            val res = DxConfigShareCodec.importCode(backup.configCode, config)
            if (res.isSuccess) {
                config.setCustomWallpaperPath(backup.wallpaperPath)
                config.setAppFontStyle(backup.fontStyle)
                runCatching { DxFontManager.onFontSettingChanged(backup.fontStyle) }
                clearV2BackupSnapshot(config, context)
            }
        } else {
            val curWp = config.getCustomWallpaperPath()
            if (curWp.isNotBlank() && prevMounted != null && isPathInsideMount(curWp, prevMounted)) {
                config.setCustomWallpaperPath("")
            }
            config.setActiveThemePackId("")
            config.setActiveThemePackPath("")
        }

        activeThemePack = null
        if (context != null) {
            runCatching {
                val baseDir = FeatureState.resolveBaseDir(context)
                BubbleThemeFeature.reloadBubblePack(dataDir = baseDir)
            }
            runCatching {
                ChatVisualEffectsEngine.refreshChatTextColors()
                BubbleThemeFeature.refreshRedPacketCardStyle(config.isRedPacketTransparentEnabled())
            }
        }
    }

    private fun computeSha256Prefix(bytes: ByteArray, chars: Int): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(chars)
        for (b in digest) {
            sb.append(String.format("%02x", b))
            if (sb.length >= chars) break
        }
        return sb.substring(0, chars.coerceAtMost(sb.length))
    }

    private fun resolveV2ActiveBaseDir(context: Context?): File? {
        if (context == null) return null
        return try {
            File(FeatureState.resolveBaseDir(context), "v2_active").apply { mkdirs() }
        } catch (_: Throwable) {
            try { File(context.filesDir, "dx_v2_active").apply { mkdirs() } } catch (_: Throwable) { null }
        }
    }

    private fun isPathInsideMount(path: String, mounted: DxMountedThemeAssets): Boolean {
        val curCanon = runCatching { File(path).canonicalPath }.getOrDefault(path)
        val rootCanon = runCatching { File(mounted.rootDir).canonicalPath }.getOrDefault(mounted.rootDir)
        val wpCanon = mounted.wallpaperPath?.let { runCatching { File(it).canonicalPath }.getOrDefault(it) }
        return path == mounted.wallpaperPath || curCanon == wpCanon ||
            path.startsWith(mounted.rootDir) || curCanon.startsWith(rootCanon)
    }

    private fun saveV2BackupSnapshotIfAbsent(config: DxConfig, context: Context?) {
        if (loadV2BackupSnapshot(config, context) != null) return
        val backup = V2MemoryBackup(
            configCode = DxConfigShareCodec.exportCode(config),
            wallpaperPath = config.getCustomWallpaperPath(),
            fontStyle = config.getAppFontStyle()
        )
        memoryV2Backups[config] = backup
        if (context != null) {
            try {
                context.getSharedPreferences(PREFS_STATE_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(PREF_KEY_V2_BACKUP_CODE, backup.configCode)
                    .putString(PREF_KEY_V2_BACKUP_WALLPAPER, backup.wallpaperPath)
                    .putString(PREF_KEY_V2_BACKUP_FONT, backup.fontStyle)
                    .apply()
            } catch (_: Throwable) {
            }
        }
    }

    private fun loadV2BackupSnapshot(config: DxConfig, context: Context?): V2MemoryBackup? {
        memoryV2Backups[config]?.let { return it }
        if (context != null) {
            try {
                val prefs = context.getSharedPreferences(PREFS_STATE_NAME, Context.MODE_PRIVATE)
                val code = prefs.getString(PREF_KEY_V2_BACKUP_CODE, null)
                if (!code.isNullOrBlank()) {
                    return V2MemoryBackup(
                        configCode = code,
                        wallpaperPath = prefs.getString(PREF_KEY_V2_BACKUP_WALLPAPER, "") ?: "",
                        fontStyle = prefs.getString(PREF_KEY_V2_BACKUP_FONT, DxConfig.FONT_DEFAULT) ?: DxConfig.FONT_DEFAULT
                    )
                }
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun clearV2BackupSnapshot(config: DxConfig, context: Context?) {
        memoryV2Backups.remove(config)
        if (context != null) {
            try {
                context.getSharedPreferences(PREFS_STATE_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(PREF_KEY_V2_BACKUP_CODE)
                    .remove(PREF_KEY_V2_BACKUP_WALLPAPER)
                    .remove(PREF_KEY_V2_BACKUP_FONT)
                    .apply()
            } catch (_: Throwable) {
            }
        }
    }

    fun restorePreviousConfig(
        config: DxConfig,
        context: Context? = null
    ): RestoreThemeResult {
        val backup = loadBackupSnapshot(config, context)
        if (backup.isNullOrBlank()) {
            return RestoreThemeResult(
                restoredFromSnapshot = false,
                summary = "未找到切换主题前的配置备份",
                success = false,
                errorMessage = "未找到备份快照"
            )
        }

        val res = DxConfigShareCodec.importCode(backup, config)
        if (res.isFailure) {
            val errMsg = res.exceptionOrNull()?.message ?: "配置码解析失败"
            return RestoreThemeResult(
                restoredFromSnapshot = false,
                summary = "恢复切换前配置失败（已保留原备份）：$errMsg",
                success = false,
                errorMessage = errMsg
            )
        }

        val prevMounted = DxHostBaseSdk.getMountedThemeAssets()
        val curWp = config.getCustomWallpaperPath()
        if (curWp.isNotBlank() && prevMounted != null) {
            val curCanon = runCatching { File(curWp).canonicalPath }.getOrDefault(curWp)
            val rootCanon = runCatching { File(prevMounted.rootDir).canonicalPath }.getOrDefault(prevMounted.rootDir)
            val wpCanon = prevMounted.wallpaperPath?.let { runCatching { File(it).canonicalPath }.getOrDefault(it) }
            if (curWp == prevMounted.wallpaperPath || curCanon == wpCanon ||
                curWp.startsWith(prevMounted.rootDir) || curCanon.startsWith(rootCanon)
            ) {
                config.setCustomWallpaperPath("")
            }
        }
        clearBackupSnapshot(config, context)
        clearThemeProvidedTokens(config)
        DxHostBaseSdk.clearSemanticColorOverrides()
        DxHostBaseSdk.unmountThemeAssets()
        activeThemePack = null
        config.setActiveThemePackId("")
        config.setActiveThemePackPath("")

        return RestoreThemeResult(
            restoredFromSnapshot = true,
            summary = "已恢复至切换主题前的默认 Dot-Line 配置",
            success = true
        )
    }

    fun restoreDefaultDotLineTheme(
        config: DxConfig,
        context: Context? = null
    ): RestoreThemeResult {
        val backup = loadBackupSnapshot(config, context)
        if (!backup.isNullOrBlank()) {
            return restorePreviousConfig(config, context)
        }

        val prevMounted = DxHostBaseSdk.getMountedThemeAssets()
        val curWp = config.getCustomWallpaperPath()
        if (curWp.isNotBlank() && prevMounted != null) {
            val curCanon = runCatching { File(curWp).canonicalPath }.getOrDefault(curWp)
            val rootCanon = runCatching { File(prevMounted.rootDir).canonicalPath }.getOrDefault(prevMounted.rootDir)
            val wpCanon = prevMounted.wallpaperPath?.let { runCatching { File(it).canonicalPath }.getOrDefault(it) }
            if (curWp == prevMounted.wallpaperPath || curCanon == wpCanon ||
                curWp.startsWith(prevMounted.rootDir) || curCanon.startsWith(rootCanon)
            ) {
                config.setCustomWallpaperPath("")
            }
        }
        clearThemeProvidedTokens(config)
        DxHostBaseSdk.clearSemanticColorOverrides()
        DxHostBaseSdk.unmountThemeAssets()
        activeThemePack = null
        val defaultPack = findBuiltInPack(BUILTIN_DEFAULT_ID)!!
        applyBuiltInBaselineWithoutSnapshot(defaultPack, config)
        config.setActiveThemePackId("")
        config.setActiveThemePackPath("")
        return RestoreThemeResult(
            restoredFromSnapshot = false,
            summary = "已恢复内置默认 Dot-Line 主题",
            success = true
        )
    }

    fun hasRollbackSnapshot(config: DxConfig, context: Context? = null): Boolean =
        !loadBackupSnapshot(config, context).isNullOrBlank()

    fun getActiveExtensionSummary(context: Context): String {
        val cfg = try { DxConfig.fromContext(context) } catch (_: Throwable) { null }
        val activePack = activeThemePack
        val activeId = activePack?.manifest?.id
            ?: cfg?.getActiveThemePackId()?.ifBlank { BUILTIN_DEFAULT_ID }
            ?: BUILTIN_DEFAULT_ID
        val resolvedPack = activePack ?: findBuiltInPack(activeId)
        val packLabel = if (resolvedPack != null) {
            "${resolvedPack.manifest.name} v${resolvedPack.manifest.version}"
        } else {
            activeId
        }
        val mountedCount = DxHostBaseSdk.getMountedThemeAssets()?.mountedAssetCount() ?: 0
        val sdkSummary = DxHostBaseSdk.getStatusSummary()
        return "主题：$packLabel（已挂载资源 $mountedCount 项） | $sdkSummary"
    }

    fun exportCurrentConfigAsThemeZipBytes(
        config: DxConfig,
        id: String,
        name: String,
        author: String = "DX User",
        version: String = "1.0.0",
        description: String = "",
        context: Context? = null,
        bubblesDir: File? = null,
        fontsDir: File? = null
    ): ByteArray {
        val baseJson = exportCurrentConfigAsThemeJson(
            config = config,
            id = id,
            name = name,
            author = author,
            version = version,
            description = description
        )
        val root = JSONObject(baseJson)
        val assetsObj = JSONObject()
        val entries = LinkedHashMap<String, ByteArray>()

        val wpPath = config.getCustomWallpaperPath()
        if (wpPath.isNotBlank()) {
            val wpFile = File(wpPath)
            if (wpFile.isFile && wpFile.canRead() && wpFile.length() in 1L..MAX_ZIP_ENTRY_BYTES.toLong()) {
                val ext = wpFile.extension.lowercase().takeIf { it in setOf("jpg", "jpeg", "png", "webp") }
                if (ext != null) {
                    val entryPath = "assets/wallpaper.$ext"
                    entries[entryPath] = wpFile.readBytes()
                    assetsObj.put("wallpaper", entryPath)
                }
            }
        }

        val effectiveBubblesDir = bubblesDir ?: context?.let { ctx ->
            runCatching { BubbleThemeFeature.bubblesDir(FeatureState.resolveBaseDir(ctx)) }.getOrNull()
        }
        if (effectiveBubblesDir != null && effectiveBubblesDir.isDirectory) {
            val fromFile = listOf("from.9.png", "from.png").map { File(effectiveBubblesDir, it) }
                .firstOrNull { it.isFile && it.length() in 32L..MAX_ZIP_ENTRY_BYTES.toLong() }
            if (fromFile != null) {
                val targetName = if (fromFile.name.endsWith(".9.png", true)) "from.9.png" else "from.png"
                val entryPath = "assets/bubbles/$targetName"
                entries[entryPath] = fromFile.readBytes()
                assetsObj.put("incomingBubble9Patch", entryPath)
            }
            val toFile = listOf("to.9.png", "to.png").map { File(effectiveBubblesDir, it) }
                .firstOrNull { it.isFile && it.length() in 32L..MAX_ZIP_ENTRY_BYTES.toLong() }
            if (toFile != null) {
                val targetName = if (toFile.name.endsWith(".9.png", true)) "to.9.png" else "to.png"
                val entryPath = "assets/bubbles/$targetName"
                entries[entryPath] = toFile.readBytes()
                assetsObj.put("outgoingBubble9Patch", entryPath)
            }
        }

        val fontStyle = config.getAppFontStyle()
        if (fontStyle.startsWith(DxConfig.FONT_CUSTOM_PREFIX)) {
            val fn = fontStyle.removePrefix(DxConfig.FONT_CUSTOM_PREFIX)
            val ext = fn.substringAfterLast('.', "").lowercase()
            if (ext == "ttf" || ext == "otf") {
                val effectiveFontsDir = fontsDir ?: context?.let { File(it.filesDir, "dx_fonts/custom") }
                val fontFile = effectiveFontsDir?.let { File(it, fn) }
                if (fontFile != null && fontFile.isFile && fontFile.length() in 1L..MAX_ZIP_ENTRY_BYTES.toLong()) {
                    val safeName = fn.replace(Regex("[^a-zA-Z0-9_\\-.]"), "_")
                    val entryPath = "assets/fonts/$safeName"
                    entries[entryPath] = fontFile.readBytes()
                    assetsObj.put("font", entryPath)
                }
            }
        }

        val mountedIcons = DxHostBaseSdk.getMountedThemeAssets()?.iconFiles.orEmpty()
        if (mountedIcons.isNotEmpty()) {
            val iconMap = JSONObject()
            for ((key, absPath) in mountedIcons) {
                val iconFile = File(absPath)
                val ext = iconFile.extension.lowercase()
                if (iconFile.isFile && ext in setOf("png", "webp", "svg") &&
                    iconFile.length() in 1L..MAX_ZIP_ENTRY_BYTES.toLong()
                ) {
                    val entryPath = "assets/icons/$key.$ext"
                    entries[entryPath] = iconFile.readBytes()
                    iconMap.put(key, entryPath)
                }
            }
            if (iconMap.length() > 0) {
                assetsObj.put("iconOverrides", iconMap)
            }
        }

        if (assetsObj.length() > 0) {
            root.put("assets", assetsObj)
        }

        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(root.toString(2).toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            for ((path, bytes) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    fun writeThemeBytesToV1DownloadDir(
        context: Context?,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = "application/zip"
    ): String? {
        val safeName = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
        if (safeName.isEmpty()) return null

        try {
            val v1Dir = ensureV1DownloadThemesDir()
            if (v1Dir.isDirectory && v1Dir.canWrite()) {
                val outFile = File(v1Dir, safeName)
                FileOutputStream(outFile).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                if (outFile.isFile && outFile.length() == bytes.size.toLong()) {
                    return "$V1_THEMES_DISPLAY_PATH/$safeName"
                }
            }
        } catch (_: Throwable) {
        }

        if (context != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = try { context.contentResolver } catch (_: Throwable) { null } ?: return null
            val relPath = "Download/DX_1/"
            val collections = listOf(
                MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                MediaStore.Files.getContentUri("external")
            )
            for (collection in collections) {
                var insertedUri: Uri? = null
                try {
                    try {
                        resolver.delete(
                            collection,
                            "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?)",
                            arrayOf(safeName, relPath, "Download/DX_1")
                        )
                    } catch (_: Throwable) {
                    }
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    insertedUri = resolver.insert(collection, values) ?: continue
                    resolver.openOutputStream(insertedUri, "w")?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: throw IllegalStateException("openOutputStream returned null")
                    try {
                        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                        resolver.update(insertedUri, done, null, null)
                    } catch (_: Throwable) {
                    }
                    return "$V1_THEMES_DISPLAY_PATH/$safeName"
                } catch (_: Throwable) {
                    if (insertedUri != null) {
                        try { resolver.delete(insertedUri, null, null) } catch (_: Throwable) {}
                    }
                }
            }
        }
        return null
    }

    fun exportCurrentThemePack(
        config: DxConfig,
        id: String,
        name: String,
        themesDir: File,
        author: String = "DX User",
        version: String = "1.0.0",
        description: String = "",
        context: Context? = null,
        bubblesDir: File? = null,
        fontsDir: File? = null
    ): Result<ExportedThemePackResult> = runCatching {
        val safeId = id.trim()
        val jsonManifest = exportCurrentConfigAsThemeJson(
            config = config,
            id = safeId,
            name = name,
            author = author,
            version = version,
            description = description
        )
        val zipBytes = exportCurrentConfigAsThemeZipBytes(
            config = config,
            id = safeId,
            name = name,
            author = author,
            version = version,
            description = description,
            context = context,
            bubblesDir = bubblesDir,
            fontsDir = fontsDir
        )
        val fileName = "$safeId.dxtheme"
        val effectiveThemesDir = try {
            if (!themesDir.exists()) themesDir.mkdirs()
            themesDir
        } catch (_: Throwable) {
            context?.let { File(it.filesDir, "dx/themes").apply { mkdirs() } } ?: themesDir
        }
        val localFile = File(effectiveThemesDir, fileName)
        runCatching {
            localFile.parentFile?.mkdirs()
            localFile.writeBytes(zipBytes)
        }
        val v1DisplayPath = writeThemeBytesToV1DownloadDir(
            context = context,
            fileName = fileName,
            bytes = zipBytes,
            mimeType = "application/zip"
        )
        ExportedThemePackResult(
            localFile = localFile,
            v1DownloadDisplayPath = v1DisplayPath,
            jsonManifest = jsonManifest
        )
    }

    fun exportCurrentConfigAsThemeZipFile(
        config: DxConfig,
        outFile: File,
        id: String,
        name: String,
        author: String = "DX User",
        version: String = "1.0.0",
        description: String = "",
        context: Context? = null,
        bubblesDir: File? = null,
        fontsDir: File? = null
    ): Result<File> = runCatching {
        val bytes = exportCurrentConfigAsThemeZipBytes(
            config = config,
            id = id,
            name = name,
            author = author,
            version = version,
            description = description,
            context = context,
            bubblesDir = bubblesDir,
            fontsDir = fontsDir
        )
        outFile.parentFile?.mkdirs()
        outFile.writeBytes(bytes)
        if (context != null) {
            val outParentCanon = runCatching { outFile.parentFile?.canonicalPath }.getOrNull()
            val v1Canon = runCatching { File(V1_THEMES_DOWNLOAD_DIR).canonicalPath }.getOrDefault(V1_THEMES_DOWNLOAD_DIR)
            if (outParentCanon != v1Canon) {
                writeThemeBytesToV1DownloadDir(
                    context = context,
                    fileName = outFile.name,
                    bytes = bytes,
                    mimeType = "application/zip"
                )
            }
        }
        outFile
    }

    private fun isZipFile(file: File): Boolean = try {
        val magic = ByteArray(2)
        val n = file.inputStream().use { it.read(magic) }
        n >= 2 && magic[0] == 0x50.toByte() && magic[1] == 0x4B.toByte()
    } catch (_: Throwable) {
        false
    }

    private fun resolveMountBaseDir(context: Context?): File? {
        if (context == null) return null
        return try {
            File(FeatureState.resolveBaseDir(context), "themes_mounted").apply { mkdirs() }
        } catch (_: Throwable) {
            try { File(context.filesDir, "dx_themes_mounted").apply { mkdirs() } } catch (_: Throwable) { null }
        }
    }

    private fun mountBubblesAndFontIfAndroid(
        mounted: DxMountedThemeAssets,
        config: DxConfig,
        context: Context?
    ) {
        if (context == null) return

        val hasAnyBubble = mounted.bubbleFromPath != null ||
            mounted.bubbleToPath != null ||
            mounted.hasDualAppearanceBubbles()
        if (hasAnyBubble) {
            runCatching {
                val baseDir = FeatureState.resolveBaseDir(context)
                val bDir = BubbleThemeFeature.bubblesDir(baseDir)
                if (bDir != null) {
                    if (!bDir.exists()) bDir.mkdirs()
                    mounted.bubbleFromPath?.let { p ->
                        val src = File(p)
                        val dstName = if (src.name.endsWith(".9.png", true)) "from.9.png" else "from.png"
                        if (src.isFile) src.copyTo(File(bDir, dstName), overwrite = true)
                    }
                    mounted.bubbleToPath?.let { p ->
                        val src = File(p)
                        val dstName = if (src.name.endsWith(".9.png", true)) "to.9.png" else "to.png"
                        if (src.isFile) src.copyTo(File(bDir, dstName), overwrite = true)
                    }
                    BubbleThemeFeature.reloadBubblePack(dataDir = baseDir)
                }
            }
        }

        runCatching {
            ChatVisualEffectsEngine.refreshChatTextColors()
            BubbleThemeFeature.refreshRedPacketCardStyle(config.isRedPacketTransparentEnabled())
        }

        mounted.fontPath?.let { fp ->
            runCatching {
                val src = File(fp)
                if (src.isFile && src.length() > 1024L) {
                    val customDir = File(context.filesDir, "dx_fonts/custom").apply { mkdirs() }
                    val dstName = "${mounted.packId}_${src.name}"
                    val dst = File(customDir, dstName)
                    src.copyTo(dst, overwrite = true)
                    val styleId = DxConfig.FONT_CUSTOM_PREFIX + dstName
                    config.setAppFontStyle(styleId)
                    DxFontManager.onFontSettingChanged(styleId)
                }
            }
        }
    }

    internal fun injectBackupSnapshotForTesting(config: DxConfig, code: String) {
        memorySnapshots[config] = code
    }

    fun exportCurrentConfigAsThemeJson(
        config: DxConfig,
        id: String,
        name: String,
        author: String = "DX User",
        version: String = "1.0.0",
        description: String = ""
    ): String {
        require(ID_REGEX.matches(id.trim())) { "主题 ID 格式不合法：$id" }
        val accentHex = String.format("#%06X", config.getDotLineCustomAccentRgb() and 0x00FFFFFF)
        val root = JSONObject()
        root.put(
            "manifest",
            JSONObject()
                .put("id", id.trim())
                .put("name", name.trim().ifBlank { id.trim() })
                .put("author", author.trim().ifBlank { "DX User" })
                .put("version", version.trim().ifBlank { "1.0.0" })
                .put("description", description.trim())
                .put("minDxCoreVersion", "1.0.0")
                .put("engineSchema", CURRENT_ENGINE_SCHEMA)
                .put("previewAccentHex", accentHex)
        )
        root.put(
            "tokens",
            JSONObject()
                .put("appearanceMode", config.getGlobalBgMonetMode())
                .put("accentPreset", config.getDotLineAccent())
                .put("customAccentRgbHex", accentHex)
                .put("strokeLevel", config.getDotLineStrokeLevel())
                .put("cardRadiusDp", config.getGlobalCardRadiusDp())
                .put("cardOpacityPct", config.getMomentsCardOpacityPct())
                .put("avatarRadiusPct", config.getGlobalAvatarRadiusPct())
                .put("uiScalePct", config.getUiScalePct())
                .put("fontScalePct", config.getFontScalePct())
                .put("redPacketCardStyle", config.getRedPacketCardStyle())
                .put("patternStyle", config.getCanvasPatternStyle())
                .put("patternTint", config.getCanvasPatternTintPreset())
                .put("patternScalePct", config.getCanvasPatternScalePct())
                .put("patternWeightPct", config.getCanvasPatternWeightPct())
                .put("patternOpacityPct", config.getCanvasPatternOpacityPct())
                .put("patternSaturationPct", config.getCanvasPatternSaturationPct())
                .put("wallpaperBlurLevel", config.getWallpaperBlurLevel())
                .put("veilPercent", config.getGlobalBgVeilPercent())
        )
        root.put(
            "layout",
            JSONObject()
                .put("bannerStyle", config.getBannerStyle())
                .put("bannerDisplayMode", config.getBannerDisplayMode())
                .put("bannerHeightPct", config.getBannerHeightPct())
                .put("bannerScalePct", config.getBannerScalePct())
                .put("bannerCapsuleHeightDp", config.getBannerCapsuleHeightDp())
                .put("bannerCapsuleRadiusPct", config.getBannerCapsuleRadiusPct())
                .put("bannerCapsuleOpacityPct", config.getBannerCapsuleOpacityPct())
                .put("bannerCapsuleGapDp", config.getBannerCapsuleGapDp())
                .put("bannerCapsuleStrokeLevel", config.getBannerCapsuleStrokeLevel())
                .put("dockHeightDp", config.getDockHeightDp())
                .put("dockWidthPct", config.getDockWidthPct())
                .put("dockScalePct", config.getDockScalePct())
                .put("dockPlusButton", config.isDockPlusButtonEnabled())
                .put("leftHandedDock", config.isGlobalBgLeftHanded())
                .put("chatCardMarginXPct", config.getChatCardMarginXPct())
                .put("chatCardGapYPct", config.getChatCardGapYPct())
                .put("chatCardRadiusMode", config.getChatCardRadiusMode())
                .put("pinnedStar", config.isPinnedStarEnabled())
                .put("chatCapsuleChrome", config.isChatCapsuleChromeEnabled())
                .put("chatCapsuleOpacityPct", config.getChatCapsuleOpacityPct())
                .put("chatChromePeek", config.isChatChromePeekEnabled())
                .put("momentsPhotoLayout", config.getMomentsPhotoLayout())
                .put("momentsMaxTextLines", config.getMomentsMaxTextLines())
                .put("momentsCommentSymbol", config.getMomentsCommentSymbolStyle())
                .put("momentsCommentContainer", config.getMomentsCommentContainerStyle())
                .put("momentsCommentRadiusDp", config.getMomentsCommentRadiusDp())
        )
        root.put(
            "motion",
            JSONObject()
                .put("chatTransitionStyle", config.getChatTransitionStyle())
                .put("chatTransitionSpeedPct", config.getChatTransitionSpeedPct())
                .put("sendAnimStyle", config.getSendAnimStyle())
                .put("bubbleAnimSpeedPct", config.getBubbleAnimSpeedPct())
                .put("inputPopAnim", config.isInputPopAnimEnabled())
                .put("inputDeleteParticles", config.isInputDeleteParticlesEnabled())
                .put("typingWave", config.isTypingWaveEnabled())
                .put("voiceWave", config.isVoiceWaveEnabled())
                .put("headerMorph", config.isHeaderMorphEnabled())
                .put("openingAnimPreset", config.getOpeningAnimPreset())
        )
        root.put(
            "interactions",
            JSONObject()
                .put("doubleTapBubbleMode", config.getDoubleTapBubbleMode())
                .put("swipeQuoteEnabled", config.isSwipeQuoteEnabled())
                .put("momentsTapDetailEnabled", config.isMomentsTapDetailEnabled())
                .put("momentsCollapseSnapBack", config.isMomentsCollapseSnapBackEnabled())
                .put("bannerWeatherAlert", config.isBannerWeatherAlertEnabled())
                .put("bannerCourseAlert", config.isBannerCourseAlertEnabled())
        )
        return root.toString(2)
    }

    private fun applyBuiltInBaselineWithoutSnapshot(pack: DxThemePack, config: DxConfig) {
        val t = pack.tokens
        t.appearanceMode?.let(config::setGlobalBgMonetMode)
        t.accentPreset?.let(config::setDotLineAccent)
        t.strokeLevel?.let(config::setDotLineStrokeLevel)
        t.cardRadiusDp?.let(config::setGlobalCardRadiusDp)
        t.cardOpacityPct?.let(config::setMomentsCardOpacityPct)
        t.avatarRadiusPct?.let(config::setGlobalAvatarRadiusPct)
        t.uiScalePct?.let(config::setUiScalePct)
        t.fontScalePct?.let(config::setFontScalePct)
        t.redPacketCardStyle?.let(config::setRedPacketCardStyle)
        t.patternStyle?.let(config::setCanvasPatternStyle)
        t.patternTint?.let(config::setCanvasPatternTintPreset)
        t.patternScalePct?.let(config::setCanvasPatternScalePct)
        t.patternWeightPct?.let(config::setCanvasPatternWeightPct)
        t.patternOpacityPct?.let(config::setCanvasPatternOpacityPct)
        t.patternSaturationPct?.let(config::setCanvasPatternSaturationPct)
        t.wallpaperBlurLevel?.let(config::setWallpaperBlurLevel)
        t.veilPercent?.let(config::setGlobalBgVeilPercent)

        val l = pack.layout
        l.bannerStyle?.let(config::setBannerStyle)
        l.bannerDisplayMode?.let(config::setBannerDisplayMode)
        l.bannerHeightPct?.let(config::setBannerHeightPct)
        l.bannerScalePct?.let(config::setBannerScalePct)
        l.dockHeightDp?.let(config::setDockHeightDp)
        l.dockWidthPct?.let(config::setDockWidthPct)
        l.dockScalePct?.let(config::setDockScalePct)
        l.dockPlusButton?.let(config::setDockPlusButtonEnabled)
        l.chatCardMarginXPct?.let(config::setChatCardMarginXPct)
        l.chatCardGapYPct?.let(config::setChatCardGapYPct)
        l.chatCardRadiusMode?.let(config::setChatCardRadiusMode)
        l.pinnedStar?.let(config::setPinnedStarEnabled)
        l.chatCapsuleChrome?.let(config::setChatCapsuleChromeEnabled)
        l.chatCapsuleOpacityPct?.let(config::setChatCapsuleOpacityPct)
        l.chatChromePeek?.let(config::setChatChromePeekEnabled)
        l.momentsPhotoLayout?.let(config::setMomentsPhotoLayout)
        l.momentsMaxTextLines?.let(config::setMomentsMaxTextLines)
        l.momentsCommentSymbol?.let(config::setMomentsCommentSymbolStyle)
        l.momentsCommentContainer?.let(config::setMomentsCommentContainerStyle)
        l.momentsCommentRadiusDp?.let(config::setMomentsCommentRadiusDp)

        val m = pack.motion
        m.chatTransitionStyle?.let(config::setChatTransitionStyle)
        m.chatTransitionSpeedPct?.let(config::setChatTransitionSpeedPct)
        m.sendAnimStyle?.let(config::setSendAnimStyle)
        m.bubbleAnimSpeedPct?.let(config::setBubbleAnimSpeedPct)
        m.inputPopAnim?.let(config::setInputPopAnimEnabled)
        m.inputDeleteParticles?.let(config::setInputDeleteParticlesEnabled)
        m.typingWave?.let(config::setTypingWaveEnabled)
        m.voiceWave?.let(config::setVoiceWaveEnabled)
        m.headerMorph?.let(config::setHeaderMorphEnabled)

        val inter = pack.interactions
        inter.doubleTapBubbleMode?.let(config::setDoubleTapBubbleMode)
        inter.swipeQuoteEnabled?.let(config::setSwipeQuoteEnabled)
        inter.momentsTapDetailEnabled?.let(config::setMomentsTapDetailEnabled)
        inter.momentsCollapseSnapBack?.let(config::setMomentsCollapseSnapBackEnabled)
    }

    private fun saveBackupSnapshot(config: DxConfig, context: Context?, code: String) {
        memorySnapshots[config] = code
        if (context != null) {
            try {
                context.getSharedPreferences(PREFS_STATE_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(PREF_KEY_BACKUP_CODE, code)
                    .apply()
            } catch (_: Throwable) {
            }
        }
    }

    private fun loadBackupSnapshot(config: DxConfig, context: Context?): String? {
        memorySnapshots[config]?.let { return it }
        if (context != null) {
            try {
                val persisted = context.getSharedPreferences(PREFS_STATE_NAME, Context.MODE_PRIVATE)
                    .getString(PREF_KEY_BACKUP_CODE, null)
                if (!persisted.isNullOrBlank()) return persisted
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun clearBackupSnapshot(config: DxConfig, context: Context?) {
        memorySnapshots.remove(config)
        if (context != null) {
            try {
                context.getSharedPreferences(PREFS_STATE_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .remove(PREF_KEY_BACKUP_CODE)
                    .apply()
            } catch (_: Throwable) {
            }
        }
    }
}
