package com.example.dx.infra

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.view.View
import com.example.dx.anchor.AnchorResolutionResult
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

typealias V2TakeoverSummary = DxHostBaseSdk.V2TakeoverSummary

data class DxHostCapabilities(
    val sdkApiVersion: Int = DxHostBaseSdk.SDK_API_VERSION,
    val coreVersion: String = DxConstants.MODULE_VERSION,
    val hostPackage: String = "com.tencent.mm",
    val hostVersionName: String = "",
    val hostVersionCode: Long = 0L,
    val frameworkLabel: String = "未挂载",
    val anchorCount: Int = 0,
    val isDarkMode: Boolean = false,
    val accentColor: Int = 0xFF18181B.toInt(),
    val uiScaleFactor: Float = 1.0f
) {
    fun toJson(): JSONObject = JSONObject()
        .put("sdkApiVersion", sdkApiVersion)
        .put("coreVersion", coreVersion)
        .put("hostPackage", hostPackage)
        .put("hostVersionName", hostVersionName)
        .put("hostVersionCode", hostVersionCode)
        .put("frameworkLabel", frameworkLabel)
        .put("anchorCount", anchorCount)
        .put("isDarkMode", isDarkMode)
        .put("accentColor", String.format("#%08X", accentColor))
        .put("uiScaleFactor", uiScaleFactor.toDouble())
}

data class DxResolvedAnchorInfo(
    val anchorId: String,
    val resolvedClass: String,
    val resolvedMethod: String,
    val resolvedDesc: String,
    val tier: String = "STATIC",
    val ready: Boolean = true
)

interface DxHostAnchorBridge {

    fun getResolvedTarget(anchorId: String): DxResolvedAnchorInfo?

    fun listResolvedAnchorIds(): Set<String>

    fun isAnchorReady(anchorId: String): Boolean

    companion object {

        fun fromResolutionMap(resolvedById: Map<String, AnchorResolutionResult>): DxHostAnchorBridge =
            object : DxHostAnchorBridge {
                override fun getResolvedTarget(anchorId: String): DxResolvedAnchorInfo? {
                    val res = resolvedById[anchorId] ?: return null
                    if (!res.status.isHookable) return null
                    val cls = res.resolvedClass ?: return null
                    val method = res.resolvedMethod ?: return null
                    val desc = res.resolvedDesc ?: ""
                    return DxResolvedAnchorInfo(
                        anchorId = anchorId,
                        resolvedClass = cls,
                        resolvedMethod = method,
                        resolvedDesc = desc,
                        tier = res.tier.name,
                        ready = true
                    )
                }

                override fun listResolvedAnchorIds(): Set<String> =
                    resolvedById.entries
                        .filter { it.value.status.isHookable }
                        .mapTo(LinkedHashSet()) { it.key }

                override fun isAnchorReady(anchorId: String): Boolean =
                    resolvedById[anchorId]?.status?.isHookable == true
            }
    }
}

enum class DxUiSlotId {
    HOME_BANNER,
    HOME_DOCK,
    HOME_CHAT_ROW,
    CHAT_TOP_CAPSULE,
    CHAT_BOTTOM_DOCK,
    CHAT_BUBBLE_SURFACE,
    ME_PROFILE_HEADER,
    ME_PERSONAL_HUB,
    MINUS_ONE_DRAWER,
    MOMENTS_CARD,
    MOMENTS_MEDIA_LAYOUT,
    FRIEND_PROFILE_CARD;

    companion object {

        fun fromNameOrNull(raw: String?): DxUiSlotId? {
            if (raw.isNullOrBlank()) return null
            val norm = raw.trim().uppercase().replace('-', '_')
            return values().firstOrNull { it.name == norm }
        }
    }
}

data class DxUiSlotContext(
    val slot: DxUiSlotId,
    val context: Context? = null,
    val rootView: View? = null,
    val capabilities: DxHostCapabilities = DxHostBaseSdk.getCapabilities(),
    val extras: Map<String, Any?> = emptyMap()
)

interface DxUiSlotRenderer {

    val id: String

    val slot: DxUiSlotId

    val priority: Int

    fun onRenderSlot(context: DxUiSlotContext): Boolean
}

interface DxIconPackProvider {

    val id: String

    val priority: Int

    fun resolveIcon(iconKey: String, sizePx: Int, tintColor: Int): Drawable?

    fun listProvidedKeys(): Set<String>
}

enum class DxInteractionAction {

    PASS_THROUGH,

    CONSUMED
}

enum class DxInteractionType {
    TAP,
    LONG_PRESS,
    DOUBLE_TAP,
    SWIPE_LEFT,
    SWIPE_RIGHT,
    SWIPE_UP,
    SWIPE_DOWN
}

data class DxInteractionEvent(
    val slot: DxUiSlotId,
    val type: DxInteractionType,
    val targetView: View? = null,
    val extras: Map<String, Any?> = emptyMap()
)

interface DxInteractionInterceptor {

    val id: String

    val slot: DxUiSlotId

    val priority: Int

    fun onIntercept(event: DxInteractionEvent): DxInteractionAction
}

data class DxMountedThemeAssets(
    val packId: String,
    val rootDir: String,
    val wallpaperPath: String? = null,
    val bubbleFromPath: String? = null,
    val bubbleToPath: String? = null,
    val fontPath: String? = null,
    val iconFiles: Map<String, String> = emptyMap(),
    val incomingBubbleDarkPath: String? = null,
    val incomingBubbleLightPath: String? = null,
    val outgoingBubbleDarkPath: String? = null,
    val outgoingBubbleLightPath: String? = null
) {

    fun hasDualAppearanceBubbles(): Boolean =
        !incomingBubbleDarkPath.isNullOrBlank() ||
            !incomingBubbleLightPath.isNullOrBlank() ||
            !outgoingBubbleDarkPath.isNullOrBlank() ||
            !outgoingBubbleLightPath.isNullOrBlank()

    fun mountedAssetCount(): Int {
        var count = iconFiles.size
        if (!wallpaperPath.isNullOrBlank()) count++
        if (!fontPath.isNullOrBlank()) count++
        val distinctBubbles = linkedSetOf<String>()
        listOf(
            bubbleFromPath,
            bubbleToPath,
            incomingBubbleDarkPath,
            incomingBubbleLightPath,
            outgoingBubbleDarkPath,
            outgoingBubbleLightPath
        ).forEach { p ->
            if (!p.isNullOrBlank()) distinctBubbles.add(p)
        }
        count += distinctBubbles.size
        return count
    }

    fun toJson(): JSONObject = JSONObject()
        .put("packId", packId)
        .put("rootDir", rootDir)
        .put("wallpaperPath", wallpaperPath ?: JSONObject.NULL)
        .put("bubbleFromPath", bubbleFromPath ?: JSONObject.NULL)
        .put("bubbleToPath", bubbleToPath ?: JSONObject.NULL)
        .put("incomingBubbleDarkPath", incomingBubbleDarkPath ?: JSONObject.NULL)
        .put("incomingBubbleLightPath", incomingBubbleLightPath ?: JSONObject.NULL)
        .put("outgoingBubbleDarkPath", outgoingBubbleDarkPath ?: JSONObject.NULL)
        .put("outgoingBubbleLightPath", outgoingBubbleLightPath ?: JSONObject.NULL)
        .put("hasDualAppearanceBubbles", hasDualAppearanceBubbles())
        .put("fontPath", fontPath ?: JSONObject.NULL)
        .put("iconCount", iconFiles.size)
        .put("iconKeys", JSONArray(iconFiles.keys.sorted()))
        .put("totalMountedAssets", mountedAssetCount())
}

class FileBackedIconPackProvider(
    override val id: String,
    override val priority: Int = 100,
    private val iconFiles: Map<String, String>,
    private val context: Context? = null,
    private val customDecoder: ((File, Int, Int) -> Drawable?)? = null,
    private val customBitmapDecoder: ((File, Int, Int?) -> Bitmap?)? = null
) : DxIconPackProvider {

    companion object {
        private const val MAX_RENDERED_CACHE_ENTRIES = 128
    }

    private val normalizedIndex: Map<String, String> = LinkedHashMap<String, String>(iconFiles.size * 2).apply {
        for ((k, v) in iconFiles) {
            put(k, v)
            val norm = k.trim().lowercase()
            if (norm.isNotEmpty() && !containsKey(norm)) {
                put(norm, v)
            }
        }
    }

    private val decodedBitmaps = ConcurrentHashMap<String, Bitmap>()
    private val renderedBitmaps = ConcurrentHashMap<String, Bitmap>()

    override fun listProvidedKeys(): Set<String> = iconFiles.keys.toSet()

    private fun lookupPath(iconKey: String): String? {
        val exact = normalizedIndex[iconKey]
        if (exact != null) return exact
        return normalizedIndex[iconKey.trim().lowercase()]
    }

    fun resolveBitmap(iconKey: String, sizePx: Int = 64, tintColor: Int? = null): Bitmap? {
        val path = lookupPath(iconKey) ?: return null
        val file = File(path)
        if (!file.isFile || !file.canRead()) return null

        val targetSize = sizePx.coerceIn(12, 512)
        customBitmapDecoder?.let { decoder ->
            return decoder(file, targetSize, tintColor)
        }

        val tintKey = tintColor ?: 0
        val cacheKey = "$path|$targetSize|$tintKey"
        renderedBitmaps[cacheKey]?.let { cached ->
            if (!cached.isRecycled) return cached
            renderedBitmaps.remove(cacheKey)
        }

        val base = decodedBitmaps[path]?.takeUnless { it.isRecycled } ?: run {
            val decoded = BitmapFactory.decodeFile(path) ?: return null
            decodedBitmaps[path] = decoded
            decoded
        }

        val scaled = if (base.width == targetSize && base.height == targetSize) {
            base
        } else {
            Bitmap.createScaledBitmap(base, targetSize, targetSize, true)
        }

        val result = if (tintColor != null && tintColor != 0) {
            applyTintCopy(scaled, tintColor)
        } else {
            scaled
        }

        if (renderedBitmaps.size >= MAX_RENDERED_CACHE_ENTRIES) {
            renderedBitmaps.clear()
        }
        renderedBitmaps[cacheKey] = result
        return result
    }

    override fun resolveIcon(iconKey: String, sizePx: Int, tintColor: Int): Drawable? {
        val path = lookupPath(iconKey) ?: return null
        val file = File(path)
        if (!file.isFile || !file.canRead()) return null

        customDecoder?.let { decoder ->
            return decoder(file, sizePx, tintColor)
        }

        val bmp = decodedBitmaps[path]?.takeUnless { it.isRecycled } ?: run {
            val decoded = BitmapFactory.decodeFile(path) ?: return null
            decodedBitmaps.putIfAbsent(path, decoded) ?: decoded
        }

        val targetSize = sizePx.coerceIn(12, 512)
        val scaled = if (bmp.width == targetSize && bmp.height == targetSize) {
            bmp
        } else {
            Bitmap.createScaledBitmap(bmp, targetSize, targetSize, true)
        }

        val drawable = try {
            val res = context?.resources
            if (res != null) BitmapDrawable(res, scaled) else @Suppress("DEPRECATION") BitmapDrawable(scaled)
        } catch (_: Throwable) {
            @Suppress("DEPRECATION")
            BitmapDrawable(scaled)
        }
        drawable.setBounds(0, 0, targetSize, targetSize)
        if (tintColor != 0) {
            drawable.colorFilter = PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
        }
        return drawable
    }

    fun clearCache() {
        renderedBitmaps.clear()
        decodedBitmaps.clear()
    }

    private fun applyTintCopy(src: Bitmap, tintColor: Int): Bitmap {
        val out = Bitmap.createBitmap(src.width.coerceAtLeast(1), src.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }
}

object DxHostBaseSdk {
    private const val TAG = "DxHostBaseSdk"

    const val SDK_API_VERSION = 2

    const val CIRCUIT_BREAKER_THRESHOLD = 3

    const val TAKEOVER_NONE = "none"
    const val TAKEOVER_SKIN = "skin"
    const val TAKEOVER_SLOT = "slot"
    const val TAKEOVER_HEADLESS = "headless"

    val VALID_TAKEOVER_MODES: Set<String> = linkedSetOf(
        TAKEOVER_NONE,
        TAKEOVER_SKIN,
        TAKEOVER_SLOT,
        TAKEOVER_HEADLESS
    )

    const val ICON_TAB_CHAT = "tab_chat"
    const val ICON_TAB_CONTACTS = "tab_contacts"
    const val ICON_TAB_DISCOVER = "tab_discover"
    const val ICON_TAB_ME = "tab_me"
    const val ICON_FAB_PLUS = "fab_plus"
    const val ICON_NAV_BACK = "nav_back"
    const val ICON_NAV_MORE = "nav_more"
    const val ICON_SEARCH = "search"
    const val ICON_BANNER_BELL = "banner_bell"
    const val ICON_MOMENTS_LIKE = "moments_like"
    const val ICON_MOMENTS_COMMENT = "moments_comment"

    const val ICON_CHAT_INPUT_VOICE = "chat_input_voice"
    const val ICON_CHAT_INPUT_KEYBOARD = "chat_input_keyboard"
    const val ICON_CHAT_INPUT_EMOJI = "chat_input_emoji"
    const val ICON_CHAT_INPUT_PLUS = "chat_input_plus"
    const val ICON_CHAT_INPUT_SEND = "chat_input_send"
    const val ICON_MOMENTS_CAMERA = "moments_camera"
    const val ICON_CHAT_CALL = "chat_call"
    const val ICON_FILTER_ALL = "filter_all"
    const val ICON_FILTER_GROUP = "filter_group"
    const val ICON_FILTER_FRIEND = "filter_friend"
    const val ICON_FILTER_OFFICIAL = "filter_official"
    const val ICON_FILTER_UNREAD = "filter_unread"

    val CANONICAL_ICON_KEYS: Set<String> = linkedSetOf(
        ICON_TAB_CHAT,
        ICON_TAB_CONTACTS,
        ICON_TAB_DISCOVER,
        ICON_TAB_ME,
        ICON_FAB_PLUS,
        ICON_NAV_BACK,
        ICON_NAV_MORE,
        ICON_SEARCH,
        ICON_BANNER_BELL,
        ICON_MOMENTS_LIKE,
        ICON_MOMENTS_COMMENT
    )

    val EXTENDED_V2_ICON_KEYS: Set<String> = linkedSetOf(
        ICON_CHAT_INPUT_VOICE,
        ICON_CHAT_INPUT_KEYBOARD,
        ICON_CHAT_INPUT_EMOJI,
        ICON_CHAT_INPUT_PLUS,
        ICON_CHAT_INPUT_SEND,
        ICON_MOMENTS_CAMERA,
        ICON_CHAT_CALL,
        ICON_FILTER_ALL,
        ICON_FILTER_GROUP,
        ICON_FILTER_FRIEND,
        ICON_FILTER_OFFICIAL,
        ICON_FILTER_UNREAD
    )

    val ALL_CANONICAL_ICON_KEYS: Set<String> = linkedSetOf<String>().apply {
        addAll(CANONICAL_ICON_KEYS)
        addAll(EXTENDED_V2_ICON_KEYS)
    }

    val CANONICAL_SLOT_KEYS: Set<String> = DxUiSlotId.values()
        .mapTo(LinkedHashSet()) { it.name.lowercase() }

    val STANDARD_SEMANTIC_COLOR_KEYS: Set<String> = linkedSetOf(
        "surface_canvas",
        "surface_top_bar",
        "surface_card",
        "surface_capsule",
        "surface_dock",
        "hairline_stroke",
        "text_primary",
        "text_secondary",
        "fab_bg",
        "accent_primary"
    )

    data class V2TakeoverSummary(
        val packId: String,
        val packName: String,
        val packVersion: String,
        val takeoverMode: String,
        val disabledSlots: Set<String>,
        val sourceLabel: String
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("packId", packId)
            .put("packName", packName)
            .put("packVersion", packVersion)
            .put("takeoverMode", takeoverMode)
            .put("disabledSlots", JSONArray(disabledSlots.sorted()))
            .put("sourceLabel", sourceLabel)
    }

    data class WallpaperDiagnostics(
        val decodedW: Int = 0,
        val decodedH: Int = 0,
        val renderedW: Int = 0,
        val renderedH: Int = 0
    ) {
        fun isRecorded(): Boolean = decodedW > 0 || decodedH > 0 || renderedW > 0 || renderedH > 0
        fun toJson(): JSONObject = JSONObject()
            .put("decodedW", decodedW)
            .put("decodedH", decodedH)
            .put("renderedW", renderedW)
            .put("renderedH", renderedH)
    }

    data class BubbleDiagnostics(
        val densityBucket: String = "",
        val dualAppearance: Boolean = false
    ) {
        fun isRecorded(): Boolean = densityBucket.isNotBlank()
        fun toJson(): JSONObject = JSONObject()
            .put("densityBucket", densityBucket)
            .put("dualAppearance", dualAppearance)
    }

    data class FontDiagnostics(
        val fontLabel: String = "",
        val metricsCalibrated: Boolean = false
    ) {
        fun isRecorded(): Boolean = fontLabel.isNotBlank()
        fun toJson(): JSONObject = JSONObject()
            .put("fontLabel", fontLabel)
            .put("metricsCalibrated", metricsCalibrated)
    }

    data class ExtensionHealth(
        val id: String,
        val kind: String,
        val consecutiveFailures: Int,
        val totalFailures: Int,
        val quarantined: Boolean,
        val lastError: String?
    )

    private class MutableHealth(val id: String, val kind: String) {
        val consecutiveFailures = AtomicInteger(0)
        val totalFailures = AtomicInteger(0)
        @Volatile var quarantined: Boolean = false
        @Volatile var lastError: String? = null

        fun snapshot(): ExtensionHealth = ExtensionHealth(
            id = id,
            kind = kind,
            consecutiveFailures = consecutiveFailures.get(),
            totalFailures = totalFailures.get(),
            quarantined = quarantined,
            lastError = lastError
        )
    }

    private val slotRenderers = ConcurrentHashMap<String, DxUiSlotRenderer>()
    private val iconProviders = ConcurrentHashMap<String, DxIconPackProvider>()
    private val interactionInterceptors = ConcurrentHashMap<String, DxInteractionInterceptor>()
    private val healthRegistry = ConcurrentHashMap<String, MutableHealth>()
    private val iconHitCounts = ConcurrentHashMap<String, AtomicInteger>()

    private val capabilitiesRef = AtomicReference(DxHostCapabilities())
    private val anchorBridgeRef = AtomicReference<DxHostAnchorBridge?>(null)
    private val mountedAssetsRef = AtomicReference<DxMountedThemeAssets?>(null)
    private val mountedThemeIconProviderIdRef = AtomicReference<String?>(null)

    private val effectiveDarkModeRef = AtomicReference<Boolean?>(null)
    private val v2TakeoverRef = AtomicReference<V2TakeoverSummary?>(null)
    private val darkSemanticOverridesRef = AtomicReference<Map<String, Int>>(emptyMap())
    private val lightSemanticOverridesRef = AtomicReference<Map<String, Int>>(emptyMap())
    private val wallpaperDiagRef = AtomicReference(WallpaperDiagnostics())
    private val bubbleDiagRef = AtomicReference(BubbleDiagnostics())
    private val fontDiagRef = AtomicReference(FontDiagnostics())

    fun updateCapabilities(capabilities: DxHostCapabilities) {
        capabilitiesRef.set(capabilities)
    }

    fun getCapabilities(): DxHostCapabilities = capabilitiesRef.get()

    fun updateEffectiveDarkMode(isDark: Boolean) {
        effectiveDarkModeRef.set(isDark)
        val cur = capabilitiesRef.get()
        if (cur.isDarkMode != isDark) {
            capabilitiesRef.set(cur.copy(isDarkMode = isDark))
        }
    }

    fun isEffectiveDarkMode(): Boolean =
        effectiveDarkModeRef.get() ?: capabilitiesRef.get().isDarkMode

    fun isEffectiveDarkMode(context: Context): Boolean {
        effectiveDarkModeRef.get()?.let { return it }
        val sysNight = try {
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        } catch (_: Throwable) {
            capabilitiesRef.get().isDarkMode
        }
        return try {
            val cfg = DxConfig.fromContext(context)
            if (cfg.isFeatureEnabled("global_bg")) {
                when (cfg.getGlobalBgMonetMode()) {
                    DxConfig.MONET_MODE_DARK -> true
                    DxConfig.MONET_MODE_LIGHT -> false
                    else -> sysNight
                }
            } else {
                sysNight
            }
        } catch (_: Throwable) {
            sysNight
        }
    }

    fun bindAnchorBridge(bridge: DxHostAnchorBridge?) {
        anchorBridgeRef.set(bridge)
        if (bridge != null) {
            val cur = capabilitiesRef.get()
            capabilitiesRef.set(cur.copy(anchorCount = bridge.listResolvedAnchorIds().size))
        }
    }

    fun getAnchorBridge(): DxHostAnchorBridge? = anchorBridgeRef.get()

    fun recordWallpaperDiagnostics(decodedW: Int, decodedH: Int, renderedW: Int, renderedH: Int) {
        wallpaperDiagRef.set(
            WallpaperDiagnostics(
                decodedW = decodedW.coerceAtLeast(0),
                decodedH = decodedH.coerceAtLeast(0),
                renderedW = renderedW.coerceAtLeast(0),
                renderedH = renderedH.coerceAtLeast(0)
            )
        )
    }

    fun recordBubbleDiagnostics(densityBucket: String, dualAppearance: Boolean) {
        bubbleDiagRef.set(
            BubbleDiagnostics(
                densityBucket = densityBucket.trim(),
                dualAppearance = dualAppearance
            )
        )
    }

    fun recordFontDiagnostics(fontLabel: String, metricsCalibrated: Boolean) {
        fontDiagRef.set(
            FontDiagnostics(
                fontLabel = fontLabel.trim(),
                metricsCalibrated = metricsCalibrated
            )
        )
    }

    fun normalizeSlotKey(slotKey: String): String =
        slotKey.trim().lowercase().replace('-', '_')

    fun setSemanticColorOverrides(darkOverrides: Map<String, Int>, lightOverrides: Map<String, Int>) {
        darkSemanticOverridesRef.set(normalizeColorMap(darkOverrides))
        lightSemanticOverridesRef.set(normalizeColorMap(lightOverrides))
    }

    fun clearSemanticColorOverrides() {
        darkSemanticOverridesRef.set(emptyMap())
        lightSemanticOverridesRef.set(emptyMap())
    }

    fun setActiveV2Takeover(
        packId: String?,
        packName: String?,
        packVersion: String?,
        takeoverMode: String,
        disabledSlots: Set<String>,
        darkOverrides: Map<String, Int>,
        lightOverrides: Map<String, Int>,
        sourceLabel: String = "module_v2"
    ) {
        val normMode = takeoverMode.trim().lowercase().let { raw ->
            if (raw in VALID_TAKEOVER_MODES) raw else TAKEOVER_SKIN
        }
        val cleanId = packId?.trim().orEmpty()
        setSemanticColorOverrides(darkOverrides, lightOverrides)

        if (cleanId.isEmpty() || normMode == TAKEOVER_NONE) {
            v2TakeoverRef.set(null)
            return
        }

        val normSlots = disabledSlots
            .map { normalizeSlotKey(it) }
            .filter { it.isNotEmpty() }
            .toSet()

        v2TakeoverRef.set(
            V2TakeoverSummary(
                packId = cleanId,
                packName = packName?.trim().orEmpty().ifBlank { cleanId },
                packVersion = packVersion?.trim().orEmpty().ifBlank { "1.0.0" },
                takeoverMode = normMode,
                disabledSlots = normSlots,
                sourceLabel = sourceLabel.trim().ifBlank { "module_v2" }
            )
        )
    }

    fun clearActiveV2Takeover() {
        v2TakeoverRef.set(null)
        clearSemanticColorOverrides()
        iconHitCounts.clear()
    }

    fun isV2ModulePackActive(): Boolean {
        val summary = v2TakeoverRef.get() ?: return false
        return summary.packId.isNotBlank() && summary.takeoverMode != TAKEOVER_NONE
    }

    fun getActiveTakeoverMode(): String =
        v2TakeoverRef.get()?.takeoverMode ?: TAKEOVER_NONE

    fun isHeadlessTakeover(): Boolean =
        getActiveTakeoverMode() == TAKEOVER_HEADLESS

    fun isSlotDisabledByV2(slotKey: String): Boolean {
        if (isHeadlessTakeover()) return true
        val summary = v2TakeoverRef.get() ?: return false
        if (summary.takeoverMode == TAKEOVER_NONE) return false
        val norm = normalizeSlotKey(slotKey)
        return norm.isNotEmpty() && norm in summary.disabledSlots
    }

    fun getActiveV2Summary(): V2TakeoverSummary? = v2TakeoverRef.get()

    fun resolveSemanticColor(key: String, isDark: Boolean): Int? {
        if (key.isBlank()) return null
        val table = if (isDark) darkSemanticOverridesRef.get() else lightSemanticOverridesRef.get()
        if (table.isEmpty()) return null
        table[key]?.let { return it }
        val norm = key.trim().lowercase().replace('-', '_')
        return table[norm]
    }

    private fun normalizeColorMap(raw: Map<String, Int>): Map<String, Int> {
        if (raw.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, Int>(raw.size * 2)
        for ((k, v) in raw) {
            val trimmed = k.trim()
            if (trimmed.isEmpty()) continue
            out[trimmed] = v
            val norm = trimmed.lowercase().replace('-', '_')
            if (norm != trimmed) {
                out[norm] = v
            }
        }
        return out
    }

    fun registerSlotRenderer(renderer: DxUiSlotRenderer) {
        require(renderer.id.isNotBlank()) { "Slot renderer id must not be blank" }
        slotRenderers[renderer.id] = renderer
        healthRegistry.computeIfAbsent(renderer.id) { MutableHealth(renderer.id, "slot_renderer") }
    }

    fun unregisterSlotRenderer(id: String): Boolean {
        val removed = slotRenderers.remove(id) != null
        if (removed) healthRegistry.remove(id)
        return removed
    }

    fun registerIconProvider(provider: DxIconPackProvider) {
        require(provider.id.isNotBlank()) { "Icon provider id must not be blank" }
        iconProviders[provider.id] = provider
        healthRegistry.computeIfAbsent(provider.id) { MutableHealth(provider.id, "icon_provider") }
    }

    fun unregisterIconProvider(id: String): Boolean {
        val prev = iconProviders.remove(id)
        if (prev is FileBackedIconPackProvider) {
            prev.clearCache()
        }
        if (prev != null) healthRegistry.remove(id)
        return prev != null
    }

    fun registerInteractionInterceptor(interceptor: DxInteractionInterceptor) {
        require(interceptor.id.isNotBlank()) { "Interaction interceptor id must not be blank" }
        interactionInterceptors[interceptor.id] = interceptor
        healthRegistry.computeIfAbsent(interceptor.id) { MutableHealth(interceptor.id, "interaction_interceptor") }
    }

    fun unregisterInteractionInterceptor(id: String): Boolean {
        val removed = interactionInterceptors.remove(id) != null
        if (removed) healthRegistry.remove(id)
        return removed
    }

    fun mountThemeAssets(
        assets: DxMountedThemeAssets,
        iconProvider: DxIconPackProvider? = null,
        context: Context? = null
    ) {
        mountedThemeIconProviderIdRef.getAndSet(null)?.let { prevId ->
            unregisterIconProvider(prevId)
        }
        iconHitCounts.clear()
        mountedAssetsRef.set(assets)

        val resolvedProvider = iconProvider ?: if (assets.iconFiles.isNotEmpty()) {
            FileBackedIconPackProvider(
                id = "theme_pack:${assets.packId}:icons",
                priority = 100,
                iconFiles = assets.iconFiles,
                context = context
            )
        } else {
            null
        }

        if (resolvedProvider != null) {
            registerIconProvider(resolvedProvider)
            mountedThemeIconProviderIdRef.set(resolvedProvider.id)
        }
    }

    fun unmountThemeAssets() {
        mountedThemeIconProviderIdRef.getAndSet(null)?.let { prevId ->
            unregisterIconProvider(prevId)
        }
        mountedAssetsRef.set(null)
        iconHitCounts.clear()
    }

    fun getMountedThemeAssets(): DxMountedThemeAssets? = mountedAssetsRef.get()

    fun dispatchSlotRender(context: DxUiSlotContext): Boolean {
        val candidates = slotRenderers.values
            .filter { it.slot == context.slot }
            .sortedWith(compareByDescending<DxUiSlotRenderer> { it.priority }.thenBy { it.id })

        for (renderer in candidates) {
            val health = healthRegistry.computeIfAbsent(renderer.id) {
                MutableHealth(renderer.id, "slot_renderer")
            }
            if (health.quarantined) continue
            try {
                val handled = renderer.onRenderSlot(context)
                health.consecutiveFailures.set(0)
                if (handled) return true
            } catch (t: Throwable) {
                recordExtensionCrash(health, "slot=${context.slot}", t)
            }
        }
        return false
    }

    fun resolveIcon(iconKey: String, sizePx: Int = 64, tintColor: Int? = null): Bitmap? {
        if (iconKey.isBlank()) return null
        val targetSize = sizePx.coerceIn(12, 512)
        val candidates = iconProviders.values
            .sortedWith(compareByDescending<DxIconPackProvider> { it.priority }.thenBy { it.id })

        for (provider in candidates) {
            val health = healthRegistry.computeIfAbsent(provider.id) {
                MutableHealth(provider.id, "icon_provider")
            }
            if (health.quarantined) continue
            try {
                val bmp: Bitmap? = if (provider is FileBackedIconPackProvider) {
                    provider.resolveBitmap(iconKey, targetSize, tintColor)
                } else {
                    val drawable = provider.resolveIcon(iconKey, targetSize, tintColor ?: 0)
                    drawable?.let { drawableToBitmap(it, targetSize, tintColor) }
                }
                health.consecutiveFailures.set(0)
                if (bmp != null) {
                    recordIconHit(iconKey)
                    return bmp
                }
            } catch (t: Throwable) {
                recordExtensionCrash(health, "icon=$iconKey", t)
            }
        }
        return null
    }

    fun resolveIconDrawable(iconKey: String, sizePx: Int = 48, tintColor: Int = 0): Drawable? {
        if (iconKey.isBlank()) return null
        val candidates = iconProviders.values
            .sortedWith(compareByDescending<DxIconPackProvider> { it.priority }.thenBy { it.id })

        for (provider in candidates) {
            val health = healthRegistry.computeIfAbsent(provider.id) {
                MutableHealth(provider.id, "icon_provider")
            }
            if (health.quarantined) continue
            try {
                val drawable = provider.resolveIcon(iconKey, sizePx, tintColor)
                health.consecutiveFailures.set(0)
                if (drawable != null) {
                    recordIconHit(iconKey)
                    return drawable
                }
            } catch (t: Throwable) {
                recordExtensionCrash(health, "icon=$iconKey", t)
            }
        }
        return null
    }

    private fun recordIconHit(iconKey: String) {
        val norm = iconKey.trim()
        if (norm.isNotEmpty()) {
            iconHitCounts.computeIfAbsent(norm) { AtomicInteger(0) }.incrementAndGet()
        }
    }

    fun getIconHitCounts(): Map<String, Int> {
        val out = LinkedHashMap<String, Int>(iconHitCounts.size)
        iconHitCounts.entries
            .sortedBy { it.key }
            .forEach { (k, v) ->
                val c = v.get()
                if (c > 0) out[k] = c
            }
        return out
    }

    private fun drawableToBitmap(drawable: Drawable, sizePx: Int, tintColor: Int?): Bitmap? {
        if (drawable is BitmapDrawable && (tintColor == null || tintColor == 0)) {
            val existing = drawable.bitmap
            if (existing != null && !existing.isRecycled) {
                return if (existing.width == sizePx && existing.height == sizePx) {
                    existing
                } else {
                    try {
                        Bitmap.createScaledBitmap(existing, sizePx, sizePx, true)
                    } catch (_: Throwable) {
                        existing
                    }
                }
            }
        }
        return try {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888) ?: return null
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, sizePx, sizePx)
            if (tintColor != null && tintColor != 0) {
                drawable.colorFilter = PorterDuffColorFilter(tintColor, PorterDuff.Mode.SRC_IN)
            }
            drawable.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }

    fun dispatchInteraction(event: DxInteractionEvent): DxInteractionAction {
        val candidates = interactionInterceptors.values
            .filter { it.slot == event.slot }
            .sortedWith(compareByDescending<DxInteractionInterceptor> { it.priority }.thenBy { it.id })

        for (interceptor in candidates) {
            val health = healthRegistry.computeIfAbsent(interceptor.id) {
                MutableHealth(interceptor.id, "interaction_interceptor")
            }
            if (health.quarantined) continue
            try {
                val action = interceptor.onIntercept(event)
                health.consecutiveFailures.set(0)
                if (action == DxInteractionAction.CONSUMED) {
                    return DxInteractionAction.CONSUMED
                }
            } catch (t: Throwable) {
                recordExtensionCrash(health, "slot=${event.slot},type=${event.type}", t)
            }
        }
        return DxInteractionAction.PASS_THROUGH
    }

    private fun recordExtensionCrash(health: MutableHealth, contextDesc: String, t: Throwable) {
        val consecutive = health.consecutiveFailures.incrementAndGet()
        val total = health.totalFailures.incrementAndGet()
        health.lastError = "${t.javaClass.simpleName}: ${t.message ?: "unknown"}"
        if (consecutive >= CIRCUIT_BREAKER_THRESHOLD) {
            health.quarantined = true
            try {
                DxLog.e(
                    TAG,
                    "Circuit breaker QUARANTINED extension [${health.id}] (${health.kind}) after " +
                        "$consecutive consecutive crashes ($contextDesc): ${health.lastError}",
                    t
                )
            } catch (_: Throwable) {
            }
        } else {
            try {
                DxLog.w(
                    TAG,
                    "Extension [${health.id}] (${health.kind}) threw ($consecutive/$CIRCUIT_BREAKER_THRESHOLD, " +
                        "total=$total, $contextDesc): ${health.lastError}"
                )
            } catch (_: Throwable) {
            }
        }
    }

    fun isExtensionQuarantined(id: String): Boolean =
        healthRegistry[id]?.quarantined == true

    fun getExtensionHealth(id: String): ExtensionHealth? =
        healthRegistry[id]?.snapshot()

    fun listQuarantinedExtensions(): List<ExtensionHealth> =
        healthRegistry.values.filter { it.quarantined }.map { it.snapshot() }

    fun resetExtensionQuarantine(id: String) {
        healthRegistry[id]?.let {
            it.consecutiveFailures.set(0)
            it.quarantined = false
        }
    }

    private fun collectAllMountedIconKeys(): Set<String> {
        val out = LinkedHashSet<String>()
        mountedAssetsRef.get()?.iconFiles?.keys?.let { out.addAll(it) }
        for (p in iconProviders.values) {
            try {
                out.addAll(p.listProvidedKeys())
            } catch (_: Throwable) {
            }
        }
        return out
    }

    private fun countDistinctSemanticKeys(map: Map<String, Int>): Int =
        map.keys.mapTo(HashSet()) { it.trim().lowercase().replace('-', '_') }.size

    fun getStatusSummary(): String {
        val caps = capabilitiesRef.get()
        val mounted = mountedAssetsRef.get()
        val assetCount = mounted?.mountedAssetCount() ?: 0
        val quarantined = healthRegistry.values.count { it.quarantined }
        val anchorCount = anchorBridgeRef.get()?.listResolvedAnchorIds()?.size ?: caps.anchorCount
        val v2 = v2TakeoverRef.get()
        val takeoverSuffix = if (v2 != null && v2.takeoverMode != TAKEOVER_NONE) {
            " · V2接管(${v2.takeoverMode})"
        } else {
            ""
        }
        val base = "DX Base SDK v$SDK_API_VERSION · 锚点 $anchorCount · " +
            "槽位渲染 ${slotRenderers.size} · 图标源 ${iconProviders.size} · " +
            "交互拦截 ${interactionInterceptors.size} · 挂载资源 $assetCount$takeoverSuffix"
        return if (quarantined > 0) "$base · 已熔断隔离 $quarantined" else base
    }

    fun getAssetHitReportText(): String {
        val mountedIcons = collectAllMountedIconKeys().sorted()
        val hits = getIconHitCounts()
        val wp = wallpaperDiagRef.get()
        val bubble = bubbleDiagRef.get()
        val font = fontDiagRef.get()
        val darkCount = countDistinctSemanticKeys(darkSemanticOverridesRef.get())
        val lightCount = countDistinctSemanticKeys(lightSemanticOverridesRef.get())
        val v2 = v2TakeoverRef.get()

        val sb = StringBuilder()
        sb.append("SDK 版本：v").append(SDK_API_VERSION)
            .append(" · 外观极性：").append(if (isEffectiveDarkMode()) "深色" else "浅色")

        sb.append("\nV2 接管：")
        if (v2 != null && v2.takeoverMode != TAKEOVER_NONE) {
            sb.append("${v2.packName} v${v2.packVersion} [${v2.takeoverMode}]（来源：${v2.sourceLabel}）")
            if (v2.takeoverMode == TAKEOVER_HEADLESS) {
                sb.append("\n禁用内置槽位：全部内置槽位（headless 模式）")
            } else if (v2.disabledSlots.isNotEmpty()) {
                sb.append("\n禁用内置槽位：").append(v2.disabledSlots.sorted().joinToString(", "))
            } else {
                sb.append("\n禁用内置槽位：无")
            }
        } else {
            sb.append("未激活（内置 / V1 模式）")
        }

        sb.append("\n图标命中：已挂载 ${mountedIcons.size} 键 / 已命中渲染 ${hits.size} 键")
        if (hits.isNotEmpty()) {
            val hitPreview = hits.entries
                .sortedByDescending { it.value }
                .joinToString(", ") { "${it.key}×${it.value}" }
            sb.append("\n命中明细：").append(hitPreview)
        }

        sb.append("\n壁纸渲染：")
        if (wp.isRecorded()) {
            sb.append("解码 ${wp.decodedW}×${wp.decodedH}px → 渲染 ${wp.renderedW}×${wp.renderedH}px")
        } else {
            sb.append("未加载自定义壁纸（纯净画布）")
        }

        sb.append("\n气泡状态：")
        if (bubble.isRecorded()) {
            val modeLabel = if (bubble.dualAppearance) "双外观（深/浅独立）" else "单外观"
            sb.append("密度桶 ${bubble.densityBucket} · $modeLabel")
        } else {
            sb.append("未触发气泡解码")
        }

        sb.append("\n字体状态：")
        if (font.isRecorded()) {
            val calLabel = if (font.metricsCalibrated) "度量已校准" else "默认度量"
            sb.append("${font.fontLabel}（$calLabel）")
        } else {
            sb.append("系统默认字体")
        }

        sb.append("\n语义色板覆盖：深色 $darkCount 项 / 浅色 $lightCount 项（合计 ${darkCount + lightCount} 项）")
        return sb.toString()
    }

    fun dumpRegistryJsonObject(): JSONObject {
        val bridge = anchorBridgeRef.get()
        val mounted = mountedAssetsRef.get()
        val v2 = v2TakeoverRef.get()
        val mountedIconKeys = collectAllMountedIconKeys().sorted()
        val hits = getIconHitCounts()
        val hitCountsObj = JSONObject()
        for ((k, v) in hits) {
            hitCountsObj.put(k, v)
        }
        val darkOverrideCount = countDistinctSemanticKeys(darkSemanticOverridesRef.get())
        val lightOverrideCount = countDistinctSemanticKeys(lightSemanticOverridesRef.get())

        val renderersArr = JSONArray()
        slotRenderers.values.sortedBy { it.id }.forEach { r ->
            renderersArr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("slot", r.slot.name)
                    .put("priority", r.priority)
                    .put("quarantined", isExtensionQuarantined(r.id))
            )
        }

        val iconsArr = JSONArray()
        iconProviders.values.sortedBy { it.id }.forEach { p ->
            val keys = try { p.listProvidedKeys().sorted() } catch (_: Throwable) { emptyList() }
            iconsArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("priority", p.priority)
                    .put("keyCount", keys.size)
                    .put("keys", JSONArray(keys))
                    .put("quarantined", isExtensionQuarantined(p.id))
            )
        }

        val interceptorsArr = JSONArray()
        interactionInterceptors.values.sortedBy { it.id }.forEach { i ->
            interceptorsArr.put(
                JSONObject()
                    .put("id", i.id)
                    .put("slot", i.slot.name)
                    .put("priority", i.priority)
                    .put("quarantined", isExtensionQuarantined(i.id))
            )
        }

        val healthArr = JSONArray()
        healthRegistry.values.sortedBy { it.id }.forEach { h ->
            val snap = h.snapshot()
            healthArr.put(
                JSONObject()
                    .put("id", snap.id)
                    .put("kind", snap.kind)
                    .put("consecutiveFailures", snap.consecutiveFailures)
                    .put("totalFailures", snap.totalFailures)
                    .put("quarantined", snap.quarantined)
                    .put("lastError", snap.lastError ?: JSONObject.NULL)
            )
        }

        val disabledSlots = if (v2 != null && v2.takeoverMode != TAKEOVER_NONE) {
            if (v2.takeoverMode == TAKEOVER_HEADLESS) CANONICAL_SLOT_KEYS.sorted() else v2.disabledSlots.sorted()
        } else {
            emptyList()
        }

        return JSONObject()
            .put("sdkApiVersion", SDK_API_VERSION)
            .put("circuitBreakerThreshold", CIRCUIT_BREAKER_THRESHOLD)
            .put("capabilities", capabilitiesRef.get().toJson())
            .put("effectiveDarkMode", isEffectiveDarkMode())
            .put("anchorBridgeReady", bridge != null)
            .put("resolvedAnchorCount", bridge?.listResolvedAnchorIds()?.size ?: 0)
            .put("mountedAssets", mounted?.toJson() ?: JSONObject.NULL)
            .put("mountedIconKeys", JSONArray(mountedIconKeys))
            .put("hitIconKeys", JSONArray(hits.keys.sorted()))
            .put("hitIconCounts", hitCountsObj)
            .put("wallpaperDiagnostics", wallpaperDiagRef.get().toJson())
            .put("bubbleDiagnostics", bubbleDiagRef.get().toJson())
            .put("fontDiagnostics", fontDiagRef.get().toJson())
            .put("takeoverMode", getActiveTakeoverMode())
            .put("disabledSlots", JSONArray(disabledSlots))
            .put("v2Summary", v2?.toJson() ?: JSONObject.NULL)
            .put("semanticOverrideCount", darkOverrideCount + lightOverrideCount)
            .put("darkSemanticOverrideCount", darkOverrideCount)
            .put("lightSemanticOverrideCount", lightOverrideCount)
            .put("slotRenderers", renderersArr)
            .put("iconProviders", iconsArr)
            .put("interactionInterceptors", interceptorsArr)
            .put("health", healthArr)
    }

    fun dumpRegistryJson(): String = dumpRegistryJsonObject().toString(2)

    internal fun resetAllForTesting() {
        unmountThemeAssets()
        clearActiveV2Takeover()
        slotRenderers.clear()
        iconProviders.values.forEach { if (it is FileBackedIconPackProvider) it.clearCache() }
        iconProviders.clear()
        interactionInterceptors.clear()
        healthRegistry.clear()
        iconHitCounts.clear()
        anchorBridgeRef.set(null)
        capabilitiesRef.set(DxHostCapabilities())
        effectiveDarkModeRef.set(null)
        wallpaperDiagRef.set(WallpaperDiagnostics())
        bubbleDiagRef.set(BubbleDiagnostics())
        fontDiagRef.set(FontDiagnostics())
    }
}
