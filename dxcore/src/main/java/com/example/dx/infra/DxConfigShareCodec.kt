package com.example.dx.infra

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

object DxConfigShareCodec {
    private const val PREFIX_V2 = "DX2-"
    private const val PREFIX_V1 = "DX1-"
    private const val V2_EMPTY_CODE = "DX2-0000"
    private const val V2_HEADER_VERSION_MASK = 0xF0
    private const val V2_HEADER_VERSION_0 = 0x00
    private const val V2_FLAG_DEFLATED = 0x01
    private const val MAX_DECODED_BYTES = 16384

    private const val RFC4648_BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val CROCKFORD_BASE32 = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    private const val TAG_FEATURES_MASK = 0x01
    private const val TAG_BOOL_FLIPS_MASK = 0x02
    private const val TAG_SINGLE_BOOL_BASE = 0x03
    private const val TAG_ENUM_BASE = 0x30
    private const val TAG_INT_BASE = 0x50

    private const val TAG_CUSTOM_RGB = 0x90
    private const val TAG_HIDDEN_DISCOVER_MASK = 0x91
    private const val TAG_HIDDEN_ME_MASK = 0x92
    private const val TAG_MINUS_ONE_HIDDEN_MASK = 0x93
    private const val TAG_ME_HUB_HIDDEN_MASK = 0x94
    private const val TAG_MINUS_ONE_ORDER = 0x95
    private const val TAG_ME_HUB_ORDER = 0x96
    private const val TAG_CHAT_TEXT_COLOR_SELF = 0x97
    private const val TAG_CHAT_TEXT_COLOR_OTHER = 0x98

    private const val TAG_STR_ANTI_REVOKE_PREFIX = 0xA0
    private const val TAG_STR_SNS_NO_DELETE_TIP = 0xA1
    private const val TAG_STR_ACTIVE_THEME_PACK_ID = 0xA2

    data class ImportResult(
        val appliedCount: Int,
        val summary: String
    )

    private class BoolFieldSpec(
        val getter: (DxConfig) -> Boolean,
        val setter: (DxConfig, Boolean) -> Unit
    )

    private class EnumFieldSpec(
        val values: List<String>,
        val getter: (DxConfig) -> String,
        val setter: (DxConfig, String) -> Unit
    )

    private class IntFieldSpec(
        val getter: (DxConfig) -> Int,
        val setter: (DxConfig, Int) -> Unit
    )

    private val BOOL_FIELDS: List<BoolFieldSpec> = listOf(
        BoolFieldSpec({ it.isChatCapsuleChromeEnabled() }, { c, v -> c.setChatCapsuleChromeEnabled(v) }),
        BoolFieldSpec({ it.isChatChromePeekEnabled() }, { c, v -> c.setChatChromePeekEnabled(v) }),
        BoolFieldSpec({ it.isPinnedStarEnabled() }, { c, v -> c.setPinnedStarEnabled(v) }),
        BoolFieldSpec({ it.isBannerWeatherAlertEnabled() }, { c, v -> c.setBannerWeatherAlertEnabled(v) }),
        BoolFieldSpec({ it.isBannerCourseAlertEnabled() }, { c, v -> c.setBannerCourseAlertEnabled(v) }),
        BoolFieldSpec({ it.isDockPlusButtonEnabled() }, { c, v -> c.setDockPlusButtonEnabled(v) }),
        BoolFieldSpec({ it.isGlobalBgLeftHanded() }, { c, v -> c.setGlobalBgLeftHanded(v) }),
        BoolFieldSpec({ it.isWallpaperEdgeScrimEnabled() }, { c, v -> c.setWallpaperEdgeScrimEnabled(v) }),
        BoolFieldSpec({ it.isSwipeQuoteEnabled() }, { c, v -> c.setSwipeQuoteEnabled(v) }),
        BoolFieldSpec({ it.isInputPopAnimEnabled() }, { c, v -> c.setInputPopAnimEnabled(v) }),
        BoolFieldSpec({ it.isInputDeleteParticlesEnabled() }, { c, v -> c.setInputDeleteParticlesEnabled(v) }),
        BoolFieldSpec({ it.isTypingWaveEnabled() }, { c, v -> c.setTypingWaveEnabled(v) }),
        BoolFieldSpec({ it.isVoiceWaveEnabled() }, { c, v -> c.setVoiceWaveEnabled(v) }),
        BoolFieldSpec({ it.isHeaderMorphEnabled() }, { c, v -> c.setHeaderMorphEnabled(v) }),
        BoolFieldSpec({ it.isAntiRevokeGrayTipEnabled() }, { c, v -> c.setAntiRevokeGrayTipEnabled(v) }),
        BoolFieldSpec({ it.isAntiRevokeBlockSelfEnabled() }, { c, v -> c.setAntiRevokeBlockSelfEnabled(v) }),
        BoolFieldSpec({ it.isAvatarTimeShowSeconds() }, { c, v -> c.setAvatarTimeShowSeconds(v) }),
        BoolFieldSpec({ it.isProfileShowCopy() }, { c, v -> c.setProfileShowCopy(v) }),
        BoolFieldSpec({ it.isSnsCacheRecoverEnabled() }, { c, v -> c.setSnsCacheRecoverEnabled(v) }),
        BoolFieldSpec({ it.isMomentsCardEnabled() }, { c, v -> c.setMomentsCardEnabled(v) }),
        BoolFieldSpec({ it.isMomentsHideCoverEnabled() }, { c, v -> c.setMomentsHideCoverEnabled(v) }),
        BoolFieldSpec({ it.isMomentsBannerBellEnabled() }, { c, v -> c.setMomentsBannerBellEnabled(v) }),
        BoolFieldSpec({ it.isMomentsShowExpandHintEnabled() }, { c, v -> c.setMomentsShowExpandHintEnabled(v) }),
        BoolFieldSpec({ it.isMomentsCollapseSnapBackEnabled() }, { c, v -> c.setMomentsCollapseSnapBackEnabled(v) }),
        BoolFieldSpec({ it.isMomentsTapDetailEnabled() }, { c, v -> c.setMomentsTapDetailEnabled(v) }),
        BoolFieldSpec({ it.isMomentsCompactSingleMediaEnabled() }, { c, v -> c.setMomentsCompactSingleMediaEnabled(v) }),
        BoolFieldSpec({ it.isFriendProfileCardEnabled() }, { c, v -> c.setFriendProfileCardEnabled(v) }),
        BoolFieldSpec({ it.isChatroomInfoCardEnabled() }, { c, v -> c.setChatroomInfoCardEnabled(v) }),
        BoolFieldSpec({ it.isPrivacyBlurEnabled() }, { c, v -> c.setPrivacyBlurEnabled(v) }),
        BoolFieldSpec({ it.isMeHubEnabled() }, { c, v -> c.setMeHubEnabled(v) }),
        BoolFieldSpec({ it.isMeHubNotesEnabled() }, { c, v -> c.setMeHubNotesEnabled(v) }),
        BoolFieldSpec({ it.isMeHubAnniversaryEnabled() }, { c, v -> c.setMeHubAnniversaryEnabled(v) }),
        BoolFieldSpec({ it.isMeHubScheduleEnabled() }, { c, v -> c.setMeHubScheduleEnabled(v) }),
        BoolFieldSpec({ it.isMeHubPickupEnabled() }, { c, v -> c.setMeHubPickupEnabled(v) }),
        BoolFieldSpec({ it.isMeAvatarCentered() }, { c, v -> c.setMeAvatarCentered(v) }),
        BoolFieldSpec({ it.isChatTextColorSelfEnabled() }, { c, v -> c.setChatTextColorSelfEnabled(v) }),
        BoolFieldSpec({ it.isChatTextColorOtherEnabled() }, { c, v -> c.setChatTextColorOtherEnabled(v) }),
        BoolFieldSpec({ it.isDockAutoFadeEnabled() }, { c, v -> c.setDockAutoFadeEnabled(v) }),
        BoolFieldSpec({ it.isHideContactsTabEnabled() }, { c, v -> c.setHideContactsTabEnabled(v) }),
        BoolFieldSpec({ it.isHideDiscoverTabEnabled() }, { c, v -> c.setHideDiscoverTabEnabled(v) }),
        BoolFieldSpec({ it.isHideMeTabEnabled() }, { c, v -> c.setHideMeTabEnabled(v) }),
        BoolFieldSpec({ it.isDiscoverDirectMomentsEnabled() }, { c, v -> c.setDiscoverDirectMomentsEnabled(v) })
    )

    private val ENUM_FIELDS: List<EnumFieldSpec> = listOf(
        EnumFieldSpec(
            listOf(DxConfig.MONET_MODE_LIGHT, DxConfig.MONET_MODE_DARK, DxConfig.MONET_MODE_AUTO),
            { it.getGlobalBgMonetMode() }, { c, v -> c.setGlobalBgMonetMode(v) }
        ),
        EnumFieldSpec(
            listOf(
                DxConfig.ACCENT_INK, DxConfig.ACCENT_BLUE, DxConfig.ACCENT_GREEN, DxConfig.ACCENT_AMBER,
                DxConfig.ACCENT_ROSE, DxConfig.ACCENT_VIOLET, DxConfig.ACCENT_TEAL, DxConfig.ACCENT_INDIGO,
                DxConfig.ACCENT_SLATE, DxConfig.ACCENT_CUSTOM_RGB
            ),
            { it.getDotLineAccent() }, { c, v -> c.setDotLineAccent(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.CHAT_ANIM_DEFAULT, DxConfig.CHAT_ANIM_WIPE_RTL, DxConfig.CHAT_ANIM_CARD_EXPAND),
            { it.getChatTransitionStyle() }, { c, v -> c.setChatTransitionStyle(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.BANNER_STYLE_BAR, DxConfig.BANNER_STYLE_CAPSULE),
            { it.getBannerStyle() }, { c, v -> c.setBannerStyle(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.BANNER_MODE_WEATHER, DxConfig.BANNER_MODE_COURSE, DxConfig.BANNER_MODE_PICKUP),
            { it.getBannerDisplayMode() }, { c, v -> c.setBannerDisplayMode(v) }
        ),
        EnumFieldSpec(
            listOf(
                DxConfig.PATTERN_DOT_GRID, DxConfig.PATTERN_SQUARE_GRID, DxConfig.PATTERN_DIAGONAL,
                DxConfig.PATTERN_CROSS_GRID, DxConfig.PATTERN_DOT_LINE, DxConfig.PATTERN_ISOMETRIC,
                DxConfig.PATTERN_NONE
            ),
            { it.getCanvasPatternStyle() }, { c, v -> c.setCanvasPatternStyle(v) }
        ),
        EnumFieldSpec(
            listOf(
                DxConfig.PATTERN_TINT_NEUTRAL, DxConfig.PATTERN_TINT_ACCENT, DxConfig.PATTERN_TINT_WARM,
                DxConfig.PATTERN_TINT_COOL, DxConfig.PATTERN_TINT_MINT, DxConfig.PATTERN_TINT_ROSE
            ),
            { it.getCanvasPatternTintPreset() }, { c, v -> c.setCanvasPatternTintPreset(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.SEND_ANIM_OFF, DxConfig.SEND_ANIM_POP_BOUNCE, DxConfig.SEND_ANIM_FLY_UP),
            { it.getSendAnimStyle() }, { c, v -> c.setSendAnimStyle(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.DOUBLE_TAP_PILL, DxConfig.DOUBLE_TAP_COPY, DxConfig.DOUBLE_TAP_QUOTE, DxConfig.DOUBLE_TAP_OFF),
            { it.getDoubleTapBubbleMode() }, { c, v -> c.setDoubleTapBubbleMode(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.MOMENTS_PHOTO_HORIZONTAL, DxConfig.MOMENTS_PHOTO_GRID, DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE),
            { it.getMomentsPhotoLayout() }, { c, v -> c.setMomentsPhotoLayout(v) }
        ),
        EnumFieldSpec(
            listOf(
                DxConfig.COMMENT_SYMBOL_CURVE, DxConfig.COMMENT_SYMBOL_NODE,
                DxConfig.COMMENT_SYMBOL_BRACKET, DxConfig.COMMENT_SYMBOL_NONE
            ),
            { it.getMomentsCommentSymbolStyle() }, { c, v -> c.setMomentsCommentSymbolStyle(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.COMMENT_STYLE_RAIL, DxConfig.COMMENT_STYLE_CARD, DxConfig.COMMENT_STYLE_MINIMAL),
            { it.getMomentsCommentContainerStyle() }, { c, v -> c.setMomentsCommentContainerStyle(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.MINUS_ONE_CARD_WEATHER, DxConfig.MINUS_ONE_CARD_CASHFLOW),
            { it.getMinusOneCardMode() }, { c, v -> c.setMinusOneCardMode(v) }
        ),
        EnumFieldSpec(
            listOf(DxConfig.RED_PACKET_STYLE_SOLID, DxConfig.RED_PACKET_STYLE_TRANSPARENT),
            { it.getRedPacketCardStyle() }, { c, v -> c.setRedPacketCardStyle(v) }
        ),
        EnumFieldSpec(
            listOf(
                DxConfig.OPENING_ANIM_CONSTELLATION, DxConfig.OPENING_ANIM_DOT_FUSION,
                DxConfig.OPENING_ANIM_AURORA_PRISM, DxConfig.OPENING_ANIM_SPARK_BLOOM,
                DxConfig.OPENING_ANIM_OFF
            ),
            { it.getOpeningAnimPreset() }, { c, v -> c.setOpeningAnimPreset(v) }
        )
    )

    private const val INT_IDX_GLOBAL_CARD_RADIUS = 2
    private const val INT_IDX_ME_HUB_CARD_RADIUS = 36

    private val INT_FIELDS: List<IntFieldSpec> = listOf(
        IntFieldSpec({ it.getDotLineStrokeLevel() }, { c, v -> c.setDotLineStrokeLevel(v) }),
        IntFieldSpec({ it.getMomentsCardOpacityPct() }, { c, v -> c.setMomentsCardOpacityPct(v) }),
        IntFieldSpec({ it.getGlobalCardRadiusDp() }, { c, v -> c.setGlobalCardRadiusDp(v) }),
        IntFieldSpec({ it.getGlobalAvatarRadiusPct() }, { c, v -> c.setGlobalAvatarRadiusPct(v) }),
        IntFieldSpec({ it.getChatCapsuleOpacityPct() }, { c, v -> c.setChatCapsuleOpacityPct(v) }),
        IntFieldSpec({ it.getChatCardMarginXPct() }, { c, v -> c.setChatCardMarginXPct(v) }),
        IntFieldSpec({ it.getChatCardGapYPct() }, { c, v -> c.setChatCardGapYPct(v) }),
        IntFieldSpec({ it.getChatCardRadiusMode() }, { c, v -> c.setChatCardRadiusMode(v) }),
        IntFieldSpec({ it.getBannerOffsetYDp() }, { c, v -> c.setBannerOffsetYDp(v) }),
        IntFieldSpec({ it.getBannerHeightPct() }, { c, v -> c.setBannerHeightPct(v) }),
        IntFieldSpec({ it.getBannerScalePct() }, { c, v -> c.setBannerScalePct(v) }),
        IntFieldSpec({ it.getBannerCapsuleHeightDp() }, { c, v -> c.setBannerCapsuleHeightDp(v) }),
        IntFieldSpec({ it.getBannerCapsuleRadiusPct() }, { c, v -> c.setBannerCapsuleRadiusPct(v) }),
        IntFieldSpec({ it.getBannerCapsuleOpacityPct() }, { c, v -> c.setBannerCapsuleOpacityPct(v) }),
        IntFieldSpec({ it.getBannerCapsuleGapDp() }, { c, v -> c.setBannerCapsuleGapDp(v) }),
        IntFieldSpec({ it.getBannerCapsuleSideSizeDp() }, { c, v -> c.setBannerCapsuleSideSizeDp(v) }),
        IntFieldSpec({ it.getBannerCapsuleStrokeLevel() }, { c, v -> c.setBannerCapsuleStrokeLevel(v) }),
        IntFieldSpec({ it.getDockOffsetYDp() }, { c, v -> c.setDockOffsetYDp(v) }),
        IntFieldSpec({ it.getDockHeightDp() }, { c, v -> c.setDockHeightDp(v) }),
        IntFieldSpec({ it.getDockScalePct() }, { c, v -> c.setDockScalePct(v) }),
        IntFieldSpec({ it.getDockWidthPct() }, { c, v -> c.setDockWidthPct(v) }),
        IntFieldSpec({ it.getCanvasPatternScalePct() }, { c, v -> c.setCanvasPatternScalePct(v) }),
        IntFieldSpec({ it.getCanvasPatternWeightPct() }, { c, v -> c.setCanvasPatternWeightPct(v) }),
        IntFieldSpec({ it.getCanvasPatternOpacityPct() }, { c, v -> c.setCanvasPatternOpacityPct(v) }),
        IntFieldSpec({ it.getCanvasPatternSaturationPct() }, { c, v -> c.setCanvasPatternSaturationPct(v) }),
        IntFieldSpec({ it.getWallpaperBlurLevel() }, { c, v -> c.setWallpaperBlurLevel(v) }),
        IntFieldSpec({ it.getGlobalBgVeilPercent() }, { c, v -> c.setGlobalBgVeilPercent(v) }),
        IntFieldSpec({ it.getAvatarTimeSizeTenthsDp() }, { c, v -> c.setAvatarTimeSizeTenthsDp(v) }),
        IntFieldSpec({ it.getAvatarTimeExtraTopDp() }, { c, v -> c.setAvatarTimeExtraTopDp(v) }),
        IntFieldSpec({ it.getForwardLimitMax() }, { c, v -> c.setForwardLimitMax(v) }),
        IntFieldSpec({ it.getMomentsMaxTextLines() }, { c, v -> c.setMomentsMaxTextLines(v) }),
        IntFieldSpec({ it.getMomentsMaxHorizontalPhotos() }, { c, v -> c.setMomentsMaxHorizontalPhotos(v) }),
        IntFieldSpec({ it.getMomentsCommentSaturationPct() }, { c, v -> c.setMomentsCommentSaturationPct(v) }),
        IntFieldSpec({ it.getMomentsCommentLineGapPct() }, { c, v -> c.setMomentsCommentLineGapPct(v) }),
        IntFieldSpec({ it.getMomentsCommentDashDensityPct() }, { c, v -> c.setMomentsCommentDashDensityPct(v) }),
        IntFieldSpec({ it.getMomentsCommentRadiusDp() }, { c, v -> c.setMomentsCommentRadiusDp(v) }),
        IntFieldSpec({ it.getMeHubCardRadiusDp() }, { c, v -> c.setMeHubCardRadiusDp(v) }),
        IntFieldSpec({ it.getUiScalePct() }, { c, v -> c.setUiScalePct(v) }),
        IntFieldSpec({ it.getFontScalePct() }, { c, v -> c.setFontScalePct(v) }),
        IntFieldSpec({ it.getBubbleAnimSpeedPct() }, { c, v -> c.setBubbleAnimSpeedPct(v) }),
        IntFieldSpec({ it.getChatTransitionSpeedPct() }, { c, v -> c.setChatTransitionSpeedPct(v) }),
        IntFieldSpec({ it.getDockAutoFadeDelaySec() }, { c, v -> c.setDockAutoFadeDelaySec(v) }),
        IntFieldSpec({ it.getDockAutoFadeAlphaPct() }, { c, v -> c.setDockAutoFadeAlphaPct(v) })
    )

    fun exportCode(config: DxConfig): String {
        val rawTlv = encodeV2DeltaBytes(config)
        if (rawTlv.isEmpty()) return V2_EMPTY_CODE

        val deflated = deflate(rawTlv)
        val useDeflate = deflated.size + 2 <= rawTlv.size
        val headerByte = (V2_HEADER_VERSION_0 or if (useDeflate) V2_FLAG_DEFLATED else 0).toByte()
        val payload = if (useDeflate) deflated else rawTlv

        val frame = ByteArray(1 + payload.size)
        frame[0] = headerByte
        System.arraycopy(payload, 0, frame, 1, payload.size)

        val body = encodeCrockfordBase32(frame)
        val crc = crc16Ccitt(frame)
        val crcHex = String.format("%04X", crc)
        return "$PREFIX_V2$body-$crcHex"
    }

    fun inspectCode(rawCode: String): Result<Int> = runCatching {
        val cleaned = cleanShareCode(rawCode)
        when {
            cleaned.startsWith(PREFIX_V2) -> decodeV2Delta(cleaned).entryCount
            cleaned.startsWith(PREFIX_V1) -> countV1Entries(decodeV1ToJson(cleaned))
            else -> throw IllegalArgumentException("配置码格式错误：必须以 DX2- 或 DX1- 开头")
        }
    }

    fun importCode(rawCode: String, config: DxConfig): Result<ImportResult> = runCatching {
        val cleaned = cleanShareCode(rawCode)
        val applied = when {
            cleaned.startsWith(PREFIX_V2) -> {
                val delta = decodeV2Delta(cleaned)
                applyV2Delta(delta, config)
            }
            cleaned.startsWith(PREFIX_V1) -> {
                val obj = decodeV1ToJson(cleaned)
                applyDeltaJson(obj, config)
            }
            else -> throw IllegalArgumentException("配置码格式错误：必须以 DX2- 或 DX1- 开头")
        }
        ImportResult(
            appliedCount = applied,
            summary = if (applied > 0) "已成功导入并应用 $applied 项配置" else "配置与默认一致（已同步）"
        )
    }

    fun importFromCode(rawCode: String, config: DxConfig): Result<ImportResult> =
        importCode(rawCode, config)

    internal fun exportV1Code(config: DxConfig): String {
        val payload = buildDeltaJson(config)
        val rawBytes = payload.toString().toByteArray(Charsets.UTF_8)
        val compressed = deflate(rawBytes)
        val bodyB32 = encodeBase32(compressed)
        val crc = crc16Ccitt(compressed)
        val crcB32 = encodeBase32(byteArrayOf(((crc ushr 8) and 0xFF).toByte(), (crc and 0xFF).toByte()))
        return "$PREFIX_V1$bodyB32-$crcB32"
    }

    private data class ParsedV2Delta(
        val featureMask: Long = 0L,
        val boolFlipMask: Long = 0L,
        val enumOverrides: Map<Int, String> = emptyMap(),
        val intOverrides: Map<Int, Int> = emptyMap(),
        val customRgb: Int? = null,
        val chatTextColorSelf: Int? = null,
        val chatTextColorOther: Int? = null,
        val hiddenDiscover: Set<String>? = null,
        val hiddenMe: Set<String>? = null,
        val minusOneHidden: Set<String>? = null,
        val meHubHidden: Set<String>? = null,
        val minusOneOrder: List<String>? = null,
        val meHubOrder: List<String>? = null,
        val antiRevokePrefix: String? = null,
        val snsNoDeleteTip: String? = null,
        val activeThemePackId: String? = null,
        val entryCount: Int = 0
    )

    private fun encodeV2DeltaBytes(c: DxConfig): ByteArray {
        val def = DxConfig(InMemoryConfigStore())
        val out = ByteArrayOutputStream(64)

        var featMask = 0L
        DxConfig.ALL_FEATURE_KEYS.forEachIndexed { idx, key ->
            if (c.isFeatureEnabled(key)) {
                featMask = featMask or (1L shl idx)
            }
        }
        if (featMask != 0L) {
            out.write(TAG_FEATURES_MASK)
            writeVarULong(out, featMask)
        }

        var boolFlipMask = 0L
        val flippedBoolIndices = ArrayList<Int>(4)
        BOOL_FIELDS.forEachIndexed { idx, spec ->
            if (spec.getter(c) != spec.getter(def)) {
                boolFlipMask = boolFlipMask or (1L shl idx)
                flippedBoolIndices.add(idx)
            }
        }
        if (boolFlipMask != 0L) {
            val maskBuf = ByteArrayOutputStream(8)
            maskBuf.write(TAG_BOOL_FLIPS_MASK)
            writeVarULong(maskBuf, boolFlipMask)
            if (flippedBoolIndices.size < maskBuf.size()) {
                for (idx in flippedBoolIndices) {
                    out.write(TAG_SINGLE_BOOL_BASE + idx)
                }
            } else {
                out.write(maskBuf.toByteArray())
            }
        }

        ENUM_FIELDS.forEachIndexed { idx, spec ->
            val cur = spec.getter(c)
            val d = spec.getter(def)
            if (cur != d) {
                out.write(TAG_ENUM_BASE + idx)
                val enumIdx = spec.values.indexOf(cur)
                if (enumIdx in 0..254) {
                    out.write(enumIdx)
                } else {
                    out.write(0xFF)
                    writeUtf8String(out, cur)
                }
            }
        }

        val globalCardRadiusChanged = c.getGlobalCardRadiusDp() != def.getGlobalCardRadiusDp()
        INT_FIELDS.forEachIndexed { idx, spec ->
            val cur = spec.getter(c)
            val d = spec.getter(def)
            val forceMeHubRadius = (idx == INT_IDX_ME_HUB_CARD_RADIUS &&
                globalCardRadiusChanged &&
                cur != c.getGlobalCardRadiusDp())
            if (cur != d || forceMeHubRadius) {
                out.write(TAG_INT_BASE + idx)
                writeVarUInt(out, zigzagEncode(cur - d))
            }
        }

        if (c.getDotLineAccent() == DxConfig.ACCENT_CUSTOM_RGB ||
            c.getDotLineCustomAccentRgb() != def.getDotLineCustomAccentRgb()
        ) {
            val rgb = c.getDotLineCustomAccentRgb()
            out.write(TAG_CUSTOM_RGB)
            out.write((rgb ushr 16) and 0xFF)
            out.write((rgb ushr 8) and 0xFF)
            out.write(rgb and 0xFF)
        }

        if (c.isChatTextColorSelfEnabled() ||
            c.getChatTextColorSelf() != def.getChatTextColorSelf()
        ) {
            val rgb = c.getChatTextColorSelf()
            out.write(TAG_CHAT_TEXT_COLOR_SELF)
            out.write((rgb ushr 16) and 0xFF)
            out.write((rgb ushr 8) and 0xFF)
            out.write(rgb and 0xFF)
        }

        if (c.isChatTextColorOtherEnabled() ||
            c.getChatTextColorOther() != def.getChatTextColorOther()
        ) {
            val rgb = c.getChatTextColorOther()
            out.write(TAG_CHAT_TEXT_COLOR_OTHER)
            out.write((rgb ushr 16) and 0xFF)
            out.write((rgb ushr 8) and 0xFF)
            out.write(rgb and 0xFF)
        }

        val discoverIds = DxConfig.DISCOVER_PURIFY_ITEMS.map { it.first }
        val hidDiscMask = encodeSetBitmask(c.getHiddenDiscoverItems(), discoverIds)
        if (hidDiscMask != 0L) {
            out.write(TAG_HIDDEN_DISCOVER_MASK)
            writeVarULong(out, hidDiscMask)
        }

        val meIds = DxConfig.ME_PURIFY_ITEMS.map { it.first }
        val hidMeMask = encodeSetBitmask(c.getHiddenMeItems(), meIds)
        if (hidMeMask != 0L) {
            out.write(TAG_HIDDEN_ME_MASK)
            writeVarULong(out, hidMeMask)
        }

        val m1HidMask = encodeSetBitmask(c.getMinusOneHiddenCards(), DxConfig.UNIFIED_ALL_CARD_IDS)
        if (m1HidMask != 0L) {
            out.write(TAG_MINUS_ONE_HIDDEN_MASK)
            writeVarULong(out, m1HidMask)
        }

        val meHubHidMask = encodeSetBitmask(c.getMeHubHiddenCards(), DxConfig.UNIFIED_ALL_CARD_IDS)
        if (meHubHidMask != 0L) {
            out.write(TAG_ME_HUB_HIDDEN_MASK)
            writeVarULong(out, meHubHidMask)
        }

        val m1Order = c.getMinusOneCardOrder()
        if (m1Order != DxConfig.MINUS_ONE_DEFAULT_ORDER) {
            out.write(TAG_MINUS_ONE_ORDER)
            writeNibbleCardOrder(out, m1Order)
        }

        val meHubOrder = c.getMeHubCardOrder()
        if (meHubOrder != DxConfig.ME_HUB_DEFAULT_ORDER) {
            out.write(TAG_ME_HUB_ORDER)
            writeNibbleCardOrder(out, meHubOrder)
        }

        val antiRevPrefix = c.getAntiRevokeTipPrefix()
        if (antiRevPrefix != def.getAntiRevokeTipPrefix()) {
            out.write(TAG_STR_ANTI_REVOKE_PREFIX)
            writeUtf8String(out, antiRevPrefix)
        }

        val snsTip = c.getSnsNoDeleteTipText()
        if (snsTip != def.getSnsNoDeleteTipText()) {
            out.write(TAG_STR_SNS_NO_DELETE_TIP)
            writeUtf8String(out, snsTip)
        }

        val themePackId = c.getActiveThemePackId()
        if (themePackId.isNotEmpty()) {
            out.write(TAG_STR_ACTIVE_THEME_PACK_ID)
            writeUtf8String(out, themePackId)
        }

        return out.toByteArray()
    }

    private fun decodeV2Delta(cleaned: String): ParsedV2Delta {
        require(cleaned.startsWith(PREFIX_V2)) { "配置码格式错误：必须以 DX2- 开头" }
        if (cleaned == V2_EMPTY_CODE) {
            return ParsedV2Delta()
        }
        val rest = cleaned.substring(PREFIX_V2.length)
        val dashIdx = rest.lastIndexOf('-')
        require(dashIdx > 0 && dashIdx == rest.length - 5) { "配置码不完整：缺少 4 位校验段" }
        val bodyStr = rest.substring(0, dashIdx)
        val crcHex = rest.substring(dashIdx + 1)
        require(crcHex.length == 4 && crcHex.all { it in '0'..'9' || it in 'A'..'F' }) {
            "配置码校验段格式错误"
        }
        val expectedCrc = crcHex.toInt(16)
        val frame = decodeCrockfordBase32(bodyStr)
        require(frame.isNotEmpty()) { "配置码载荷为空" }
        val actualCrc = crc16Ccitt(frame)
        require(expectedCrc == actualCrc) { "配置码校验失败，请检查是否复制完整" }

        val header = frame[0].toInt() and 0xFF
        require((header and V2_HEADER_VERSION_MASK) == V2_HEADER_VERSION_0) {
            "不支持的配置码版本，请升级 DX 模块"
        }
        val isDeflated = (header and V2_FLAG_DEFLATED) != 0
        val bodyBytes = frame.copyOfRange(1, frame.size)
        val tlvBytes = if (isDeflated) inflate(bodyBytes, MAX_DECODED_BYTES) else bodyBytes
        return parseV2Tlv(tlvBytes)
    }

    private fun parseV2Tlv(data: ByteArray): ParsedV2Delta {
        val def = DxConfig(InMemoryConfigStore())
        val reader = ByteReader(data)

        var featureMask = 0L
        var boolFlipMask = 0L
        val enumOverrides = LinkedHashMap<Int, String>()
        val intOverrides = LinkedHashMap<Int, Int>()
        var customRgb: Int? = null
        var chatTextColorSelf: Int? = null
        var chatTextColorOther: Int? = null
        var hiddenDiscover: Set<String>? = null
        var hiddenMe: Set<String>? = null
        var minusOneHidden: Set<String>? = null
        var meHubHidden: Set<String>? = null
        var minusOneOrder: List<String>? = null
        var meHubOrder: List<String>? = null
        var antiRevokePrefix: String? = null
        var snsNoDeleteTip: String? = null
        var activeThemePackId: String? = null

        val discoverIds = DxConfig.DISCOVER_PURIFY_ITEMS.map { it.first }
        val meIds = DxConfig.ME_PURIFY_ITEMS.map { it.first }

        while (reader.hasRemaining()) {
            val tag = reader.readUByte()
            when {
                tag == TAG_FEATURES_MASK -> {
                    featureMask = featureMask or reader.readVarULong()
                }
                tag == TAG_BOOL_FLIPS_MASK -> {
                    boolFlipMask = boolFlipMask or reader.readVarULong()
                }
                tag in TAG_SINGLE_BOOL_BASE until TAG_ENUM_BASE -> {
                    val idx = tag - TAG_SINGLE_BOOL_BASE
                    require(idx in BOOL_FIELDS.indices) { "配置码包含未知布尔项 #$idx" }
                    boolFlipMask = boolFlipMask or (1L shl idx)
                }
                tag in TAG_ENUM_BASE until TAG_INT_BASE -> {
                    val idx = tag - TAG_ENUM_BASE
                    require(idx in ENUM_FIELDS.indices) { "配置码包含未知枚举项 #$idx" }
                    val spec = ENUM_FIELDS[idx]
                    val eIdx = reader.readUByte()
                    val strVal = if (eIdx == 0xFF) {
                        reader.readUtf8String()
                    } else {
                        require(eIdx in spec.values.indices) { "配置码枚举值越界 ($idx:$eIdx)" }
                        spec.values[eIdx]
                    }
                    enumOverrides[idx] = strVal
                }
                tag in TAG_INT_BASE until TAG_CUSTOM_RGB -> {
                    val idx = tag - TAG_INT_BASE
                    require(idx in INT_FIELDS.indices) { "配置码包含未知数值项 #$idx" }
                    val delta = zigzagDecode(reader.readVarUInt())
                    val baseDef = INT_FIELDS[idx].getter(def)
                    intOverrides[idx] = baseDef + delta
                }
                tag == TAG_CUSTOM_RGB -> {
                    val r = reader.readUByte()
                    val g = reader.readUByte()
                    val b = reader.readUByte()
                    customRgb = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                tag == TAG_CHAT_TEXT_COLOR_SELF -> {
                    val r = reader.readUByte()
                    val g = reader.readUByte()
                    val b = reader.readUByte()
                    chatTextColorSelf = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                tag == TAG_CHAT_TEXT_COLOR_OTHER -> {
                    val r = reader.readUByte()
                    val g = reader.readUByte()
                    val b = reader.readUByte()
                    chatTextColorOther = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
                tag == TAG_HIDDEN_DISCOVER_MASK -> {
                    hiddenDiscover = decodeSetBitmask(reader.readVarULong(), discoverIds)
                }
                tag == TAG_HIDDEN_ME_MASK -> {
                    hiddenMe = decodeSetBitmask(reader.readVarULong(), meIds)
                }
                tag == TAG_MINUS_ONE_HIDDEN_MASK -> {
                    minusOneHidden = decodeSetBitmask(reader.readVarULong(), DxConfig.UNIFIED_ALL_CARD_IDS)
                }
                tag == TAG_ME_HUB_HIDDEN_MASK -> {
                    meHubHidden = decodeSetBitmask(reader.readVarULong(), DxConfig.UNIFIED_ALL_CARD_IDS)
                }
                tag == TAG_MINUS_ONE_ORDER -> {
                    minusOneOrder = readNibbleCardOrder(reader)
                }
                tag == TAG_ME_HUB_ORDER -> {
                    meHubOrder = readNibbleCardOrder(reader)
                }
                tag == TAG_STR_ANTI_REVOKE_PREFIX -> {
                    antiRevokePrefix = reader.readUtf8String()
                }
                tag == TAG_STR_SNS_NO_DELETE_TIP -> {
                    snsNoDeleteTip = reader.readUtf8String()
                }
                tag == TAG_STR_ACTIVE_THEME_PACK_ID -> {
                    activeThemePackId = reader.readUtf8String()
                }
                else -> throw IllegalArgumentException("配置码包含无法识别的字段标记: 0x${tag.toString(16)}")
            }
        }

        val featValidMask = if (DxConfig.ALL_FEATURE_KEYS.size >= 64) -1L else (1L shl DxConfig.ALL_FEATURE_KEYS.size) - 1L
        val boolValidMask = if (BOOL_FIELDS.size >= 64) -1L else (1L shl BOOL_FIELDS.size) - 1L
        var count = java.lang.Long.bitCount(featureMask and featValidMask) +
            java.lang.Long.bitCount(boolFlipMask and boolValidMask) +
            enumOverrides.size +
            intOverrides.size
        if (customRgb != null) count++
        if (chatTextColorSelf != null) count++
        if (chatTextColorOther != null) count++
        if (hiddenDiscover != null) count++
        if (hiddenMe != null) count++
        if (minusOneHidden != null) count++
        if (meHubHidden != null) count++
        if (minusOneOrder != null) count++
        if (meHubOrder != null) count++
        if (antiRevokePrefix != null) count++
        if (snsNoDeleteTip != null) count++
        if (activeThemePackId != null) count++

        return ParsedV2Delta(
            featureMask = featureMask,
            boolFlipMask = boolFlipMask,
            enumOverrides = enumOverrides,
            intOverrides = intOverrides,
            customRgb = customRgb,
            chatTextColorSelf = chatTextColorSelf,
            chatTextColorOther = chatTextColorOther,
            hiddenDiscover = hiddenDiscover,
            hiddenMe = hiddenMe,
            minusOneHidden = minusOneHidden,
            meHubHidden = meHubHidden,
            minusOneOrder = minusOneOrder,
            meHubOrder = meHubOrder,
            antiRevokePrefix = antiRevokePrefix,
            snsNoDeleteTip = snsNoDeleteTip,
            activeThemePackId = activeThemePackId,
            entryCount = count
        )
    }

    private fun applyV2Delta(delta: ParsedV2Delta, c: DxConfig): Int {
        val def = DxConfig(InMemoryConfigStore())

        DxConfig.ALL_FEATURE_KEYS.forEachIndexed { idx, key ->
            val enabled = ((delta.featureMask ushr idx) and 1L) != 0L
            c.setFeatureEnabled(key, enabled)
        }

        BOOL_FIELDS.forEachIndexed { idx, spec ->
            val d = spec.getter(def)
            val flipped = ((delta.boolFlipMask ushr idx) and 1L) != 0L
            spec.setter(c, if (flipped) !d else d)
        }

        ENUM_FIELDS.forEachIndexed { idx, spec ->
            spec.setter(c, delta.enumOverrides[idx] ?: spec.getter(def))
        }

        INT_FIELDS.forEachIndexed { idx, spec ->
            if (idx == INT_IDX_ME_HUB_CARD_RADIUS &&
                !delta.intOverrides.containsKey(INT_IDX_ME_HUB_CARD_RADIUS) &&
                delta.intOverrides.containsKey(INT_IDX_GLOBAL_CARD_RADIUS)
            ) {

                return@forEachIndexed
            }
            spec.setter(c, delta.intOverrides[idx] ?: spec.getter(def))
        }

        c.setDotLineCustomAccentRgb(delta.customRgb ?: def.getDotLineCustomAccentRgb())
        c.setChatTextColorSelf(delta.chatTextColorSelf ?: def.getChatTextColorSelf())
        c.setChatTextColorOther(delta.chatTextColorOther ?: def.getChatTextColorOther())

        c.setHiddenDiscoverItems(delta.hiddenDiscover ?: emptySet())
        c.setHiddenMeItems(delta.hiddenMe ?: emptySet())
        c.setMinusOneHiddenCards(delta.minusOneHidden ?: emptySet())
        c.setMeHubHiddenCards(delta.meHubHidden ?: emptySet())

        c.setMinusOneCardOrder(delta.minusOneOrder ?: DxConfig.MINUS_ONE_DEFAULT_ORDER)
        c.setMeHubCardOrder(delta.meHubOrder ?: DxConfig.ME_HUB_DEFAULT_ORDER)

        c.setAntiRevokeTipPrefix(delta.antiRevokePrefix ?: def.getAntiRevokeTipPrefix())
        c.setSnsNoDeleteTipText(delta.snsNoDeleteTip ?: def.getSnsNoDeleteTipText())
        c.setActiveThemePackId(delta.activeThemePackId ?: "")

        return delta.entryCount
    }

    private fun zigzagEncode(n: Int): Int = (n shl 1) xor (n shr 31)

    private fun zigzagDecode(u: Int): Int = (u ushr 1) xor -(u and 1)

    private fun writeVarUInt(out: ByteArrayOutputStream, value: Int) {
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7F)
    }

    private fun writeVarULong(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while ((v and 0x7FL.inv()) != 0L) {
            out.write(((v and 0x7FL).toInt()) or 0x80)
            v = v ushr 7
        }
        out.write((v and 0x7FL).toInt())
    }

    private fun writeUtf8String(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        writeVarUInt(out, bytes.size)
        out.write(bytes)
    }

    private fun encodeSetBitmask(selected: Set<String>, catalog: List<String>): Long {
        var mask = 0L
        catalog.forEachIndexed { idx, id ->
            if (id in selected && idx < 63) {
                mask = mask or (1L shl idx)
            }
        }
        return mask
    }

    private fun decodeSetBitmask(mask: Long, catalog: List<String>): Set<String> {
        val out = LinkedHashSet<String>()
        catalog.forEachIndexed { idx, id ->
            if (idx < 63 && ((mask ushr idx) and 1L) != 0L) {
                out.add(id)
            }
        }
        return out
    }

    private fun writeNibbleCardOrder(out: ByteArrayOutputStream, order: List<String>) {
        val indices = order.mapNotNull { id ->
            DxConfig.UNIFIED_ALL_CARD_IDS.indexOf(id).takeIf { it in 0..15 }
        }.take(15)
        out.write(indices.size)
        var i = 0
        while (i < indices.size) {
            val hi = indices[i] and 0x0F
            val lo = if (i + 1 < indices.size) (indices[i + 1] and 0x0F) else 0
            out.write((hi shl 4) or lo)
            i += 2
        }
    }

    private fun readNibbleCardOrder(reader: ByteReader): List<String> {
        val count = reader.readUByte()
        require(count <= DxConfig.UNIFIED_ALL_CARD_IDS.size) { "卡片排序数量越界" }
        val result = ArrayList<String>(count)
        var remaining = count
        while (remaining > 0) {
            val b = reader.readUByte()
            val hi = (b ushr 4) and 0x0F
            require(hi in DxConfig.UNIFIED_ALL_CARD_IDS.indices) { "卡片索引越界" }
            result.add(DxConfig.UNIFIED_ALL_CARD_IDS[hi])
            remaining--
            if (remaining > 0) {
                val lo = b and 0x0F
                require(lo in DxConfig.UNIFIED_ALL_CARD_IDS.indices) { "卡片索引越界" }
                result.add(DxConfig.UNIFIED_ALL_CARD_IDS[lo])
                remaining--
            }
        }
        return result
    }

    private class ByteReader(private val data: ByteArray) {
        private var pos = 0

        fun hasRemaining(): Boolean = pos < data.size

        fun readUByte(): Int {
            require(pos < data.size) { "配置码数据被截断" }
            return data[pos++].toInt() and 0xFF
        }

        fun readVarUInt(): Int {
            var shift = 0
            var result = 0
            while (shift < 35) {
                val b = readUByte()
                result = result or ((b and 0x7F) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("配置码整数编码损坏")
        }

        fun readVarULong(): Long {
            var shift = 0
            var result = 0L
            while (shift < 70) {
                val b = readUByte()
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            throw IllegalArgumentException("配置码位掩码损坏")
        }

        fun readUtf8String(): String {
            val len = readVarUInt()
            require(len in 0..256 && pos + len <= data.size) { "配置码字符串长度异常" }
            val s = String(data, pos, len, Charsets.UTF_8)
            pos += len
            return s
        }
    }

    internal fun decodeToJson(rawCode: String): JSONObject =
        decodeV1ToJson(cleanShareCode(rawCode))

    private fun decodeV1ToJson(cleaned: String): JSONObject {
        require(cleaned.startsWith(PREFIX_V1)) { "配置码格式错误：必须以 DX1- 开头" }
        val rest = cleaned.substring(PREFIX_V1.length)
        val dashIdx = rest.lastIndexOf('-')
        require(dashIdx > 0 && dashIdx < rest.length - 1) { "配置码不完整：缺少校验段" }
        val bodyB32 = rest.substring(0, dashIdx)
        val crcB32 = rest.substring(dashIdx + 1)

        val compressed = decodeBase32(bodyB32)
        val crcBytes = decodeBase32(crcB32)
        require(crcBytes.size == 2) { "配置码校验段长度错误" }
        val expectedCrc = ((crcBytes[0].toInt() and 0xFF) shl 8) or (crcBytes[1].toInt() and 0xFF)
        val actualCrc = crc16Ccitt(compressed)
        require(expectedCrc == actualCrc) { "配置码校验失败，请检查是否复制完整" }

        val rawBytes = inflate(compressed, 65536)
        val jsonStr = String(rawBytes, Charsets.UTF_8)
        return JSONObject(jsonStr)
    }

    private fun countV1Entries(obj: JSONObject): Int {
        var total = 0
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k == "v") continue
            if (k == "f") {
                total += obj.optJSONObject("f")?.length() ?: 0
            } else {
                total++
            }
        }
        return total
    }

    private fun buildDeltaJson(c: DxConfig): JSONObject {
        val def = DxConfig(InMemoryConfigStore())
        val o = JSONObject().put("v", 1)

        val featObj = JSONObject()
        for (k in DxConfig.ALL_FEATURE_KEYS) {
            if (c.isFeatureEnabled(k)) {
                featObj.put(k, 1)
            }
        }
        if (featObj.length() > 0) o.put("f", featObj)

        fun putBool(key: String, cur: Boolean, d: Boolean) {
            if (cur != d) o.put(key, if (cur) 1 else 0)
        }
        fun putInt(key: String, cur: Int, d: Int) {
            if (cur != d) o.put(key, cur)
        }
        fun putStr(key: String, cur: String, d: String) {
            if (cur != d) o.put(key, cur)
        }

        putStr("am", c.getGlobalBgMonetMode(), def.getGlobalBgMonetMode())
        putStr("ac", c.getDotLineAccent(), def.getDotLineAccent())
        if (c.getDotLineAccent() == DxConfig.ACCENT_CUSTOM_RGB || c.getDotLineCustomAccentRgb() != def.getDotLineCustomAccentRgb()) {
            o.put("rgb", String.format("%06X", c.getDotLineCustomAccentRgb() and 0x00FFFFFF))
        }
        putInt("sl", c.getDotLineStrokeLevel(), def.getDotLineStrokeLevel())
        putInt("co", c.getMomentsCardOpacityPct(), def.getMomentsCardOpacityPct())
        putInt("cr", c.getGlobalCardRadiusDp(), def.getGlobalCardRadiusDp())
        putInt("av", c.getGlobalAvatarRadiusPct(), def.getGlobalAvatarRadiusPct())
        putBool("ccc", c.isChatCapsuleChromeEnabled(), def.isChatCapsuleChromeEnabled())
        putInt("cco", c.getChatCapsuleOpacityPct(), def.getChatCapsuleOpacityPct())
        putBool("ccp", c.isChatChromePeekEnabled(), def.isChatChromePeekEnabled())
        putInt("mx", c.getChatCardMarginXPct(), def.getChatCardMarginXPct())
        putInt("gy", c.getChatCardGapYPct(), def.getChatCardGapYPct())
        putInt("rm", c.getChatCardRadiusMode(), def.getChatCardRadiusMode())
        putBool("ps", c.isPinnedStarEnabled(), def.isPinnedStarEnabled())
        putStr("ct", c.getChatTransitionStyle(), def.getChatTransitionStyle())

        putStr("bs", c.getBannerStyle(), def.getBannerStyle())
        putStr("bm", c.getBannerDisplayMode(), def.getBannerDisplayMode())
        putInt("by", c.getBannerOffsetYDp(), def.getBannerOffsetYDp())
        putInt("bh", c.getBannerHeightPct(), def.getBannerHeightPct())
        putInt("bk", c.getBannerScalePct(), def.getBannerScalePct())
        putInt("bch", c.getBannerCapsuleHeightDp(), def.getBannerCapsuleHeightDp())
        putInt("bcr", c.getBannerCapsuleRadiusPct(), def.getBannerCapsuleRadiusPct())
        putInt("bco", c.getBannerCapsuleOpacityPct(), def.getBannerCapsuleOpacityPct())
        putInt("bcg", c.getBannerCapsuleGapDp(), def.getBannerCapsuleGapDp())
        putInt("bcs", c.getBannerCapsuleSideSizeDp(), def.getBannerCapsuleSideSizeDp())
        putInt("bck", c.getBannerCapsuleStrokeLevel(), def.getBannerCapsuleStrokeLevel())
        putBool("ba", c.isBannerWeatherAlertEnabled(), def.isBannerWeatherAlertEnabled())
        putBool("bc", c.isBannerCourseAlertEnabled(), def.isBannerCourseAlertEnabled())
        putBool("dp", c.isDockPlusButtonEnabled(), def.isDockPlusButtonEnabled())
        putBool("lh", c.isGlobalBgLeftHanded(), def.isGlobalBgLeftHanded())
        putInt("dy", c.getDockOffsetYDp(), def.getDockOffsetYDp())
        putInt("dh", c.getDockHeightDp(), def.getDockHeightDp())
        putInt("dk", c.getDockScalePct(), def.getDockScalePct())
        putInt("dw", c.getDockWidthPct(), def.getDockWidthPct())

        putStr("wp", c.getCanvasPatternStyle(), def.getCanvasPatternStyle())
        putStr("wt", c.getCanvasPatternTintPreset(), def.getCanvasPatternTintPreset())
        putInt("ws", c.getCanvasPatternScalePct(), def.getCanvasPatternScalePct())
        putInt("ww", c.getCanvasPatternWeightPct(), def.getCanvasPatternWeightPct())
        putInt("wo", c.getCanvasPatternOpacityPct(), def.getCanvasPatternOpacityPct())
        putInt("wa", c.getCanvasPatternSaturationPct(), def.getCanvasPatternSaturationPct())
        putInt("wb", c.getWallpaperBlurLevel(), def.getWallpaperBlurLevel())
        putInt("wv", c.getGlobalBgVeilPercent(), def.getGlobalBgVeilPercent())
        putBool("we", c.isWallpaperEdgeScrimEnabled(), def.isWallpaperEdgeScrimEnabled())

        putBool("sq", c.isSwipeQuoteEnabled(), def.isSwipeQuoteEnabled())
        putBool("ip", c.isInputPopAnimEnabled(), def.isInputPopAnimEnabled())
        putBool("id", c.isInputDeleteParticlesEnabled(), def.isInputDeleteParticlesEnabled())
        putStr("sa", c.getSendAnimStyle(), def.getSendAnimStyle())
        putStr("dt", c.getDoubleTapBubbleMode(), def.getDoubleTapBubbleMode())
        putBool("tw", c.isTypingWaveEnabled(), def.isTypingWaveEnabled())
        putBool("vw", c.isVoiceWaveEnabled(), def.isVoiceWaveEnabled())
        putBool("hm", c.isHeaderMorphEnabled(), def.isHeaderMorphEnabled())
        putBool("ag", c.isAntiRevokeGrayTipEnabled(), def.isAntiRevokeGrayTipEnabled())
        putBool("ab", c.isAntiRevokeBlockSelfEnabled(), def.isAntiRevokeBlockSelfEnabled())
        putStr("ap", c.getAntiRevokeTipPrefix(), def.getAntiRevokeTipPrefix())
        putInt("ts", c.getAvatarTimeSizeTenthsDp(), def.getAvatarTimeSizeTenthsDp())
        putBool("tc", c.isAvatarTimeShowSeconds(), def.isAvatarTimeShowSeconds())
        putInt("te", c.getAvatarTimeExtraTopDp(), def.getAvatarTimeExtraTopDp())
        putInt("fl", c.getForwardLimitMax(), def.getForwardLimitMax())
        putBool("pc", c.isProfileShowCopy(), def.isProfileShowCopy())
        putStr("st", c.getSnsNoDeleteTipText(), def.getSnsNoDeleteTipText())
        putBool("sr", c.isSnsCacheRecoverEnabled(), def.isSnsCacheRecoverEnabled())

        putBool("mc", c.isMomentsCardEnabled(), def.isMomentsCardEnabled())
        putBool("mh", c.isMomentsHideCoverEnabled(), def.isMomentsHideCoverEnabled())
        putBool("mb", c.isMomentsBannerBellEnabled(), def.isMomentsBannerBellEnabled())
        putInt("ml", c.getMomentsMaxTextLines(), def.getMomentsMaxTextLines())
        putBool("me", c.isMomentsShowExpandHintEnabled(), def.isMomentsShowExpandHintEnabled())
        putBool("ms", c.isMomentsCollapseSnapBackEnabled(), def.isMomentsCollapseSnapBackEnabled())
        putBool("md", c.isMomentsTapDetailEnabled(), def.isMomentsTapDetailEnabled())
        putStr("mp", c.getMomentsPhotoLayout(), def.getMomentsPhotoLayout())
        putInt("mn", c.getMomentsMaxHorizontalPhotos(), def.getMomentsMaxHorizontalPhotos())
        putBool("m1", c.isMomentsCompactSingleMediaEnabled(), def.isMomentsCompactSingleMediaEnabled())
        putStr("cs", c.getMomentsCommentSymbolStyle(), def.getMomentsCommentSymbolStyle())
        putStr("cc", c.getMomentsCommentContainerStyle(), def.getMomentsCommentContainerStyle())
        putInt("ca", c.getMomentsCommentSaturationPct(), def.getMomentsCommentSaturationPct())
        putInt("cg", c.getMomentsCommentLineGapPct(), def.getMomentsCommentLineGapPct())
        putInt("cd", c.getMomentsCommentDashDensityPct(), def.getMomentsCommentDashDensityPct())
        putInt("cu", c.getMomentsCommentRadiusDp(), def.getMomentsCommentRadiusDp())
        putBool("fp", c.isFriendProfileCardEnabled(), def.isFriendProfileCardEnabled())

        putBool("pb", c.isPrivacyBlurEnabled(), def.isPrivacyBlurEnabled())
        val hidDisc = c.getHiddenDiscoverItems()
        if (hidDisc.isNotEmpty()) o.put("pd", JSONArray(hidDisc.sorted()))
        val hidMe = c.getHiddenMeItems()
        if (hidMe.isNotEmpty()) o.put("pm", JSONArray(hidMe.sorted()))
        putStr("m1m", c.getMinusOneCardMode(), def.getMinusOneCardMode())
        if (c.getMinusOneCardOrder() != DxConfig.MINUS_ONE_DEFAULT_ORDER) {
            o.put("m1o", JSONArray(c.getMinusOneCardOrder()))
        }
        val m1Hid = c.getMinusOneHiddenCards()
        if (m1Hid.isNotEmpty()) o.put("m1h", JSONArray(m1Hid.sorted()))
        putBool("he", c.isMeHubEnabled(), def.isMeHubEnabled())
        putBool("hn", c.isMeHubNotesEnabled(), def.isMeHubNotesEnabled())
        putBool("ha", c.isMeHubAnniversaryEnabled(), def.isMeHubAnniversaryEnabled())
        putBool("hs", c.isMeHubScheduleEnabled(), def.isMeHubScheduleEnabled())
        putBool("hp", c.isMeHubPickupEnabled(), def.isMeHubPickupEnabled())
        putInt("hr", c.getMeHubCardRadiusDp(), def.getMeHubCardRadiusDp())
        if (c.getMeHubCardOrder() != DxConfig.ME_HUB_DEFAULT_ORDER) {
            o.put("ho", JSONArray(c.getMeHubCardOrder()))
        }

        return o
    }

    private fun applyDeltaJson(o: JSONObject, c: DxConfig): Int {
        val def = DxConfig(InMemoryConfigStore())
        var count = 0

        fun optBool(key: String, fallback: Boolean): Boolean {
            if (!o.has(key)) return fallback
            count++
            val v = o.opt(key)
            return when (v) {
                is Boolean -> v
                is Number -> v.toInt() != 0
                else -> fallback
            }
        }
        fun optIntVal(key: String, fallback: Int): Int {
            if (!o.has(key)) return fallback
            count++
            return o.optInt(key, fallback)
        }
        fun optStrVal(key: String, fallback: String): String {
            if (!o.has(key)) return fallback
            count++
            return o.optString(key, fallback)
        }

        val featObj = o.optJSONObject("f")
        for (k in DxConfig.ALL_FEATURE_KEYS) {
            val want = featObj?.optInt(k, 0) == 1
            if (want) count++
            c.setFeatureEnabled(k, want)
        }

        c.setGlobalBgMonetMode(optStrVal("am", def.getGlobalBgMonetMode()))
        c.setDotLineAccent(optStrVal("ac", def.getDotLineAccent()))
        if (o.has("rgb")) {
            val hex = o.optString("rgb", "")
            hex.toLongOrNull(16)?.let {
                c.setDotLineCustomAccentRgb(((it and 0x00FFFFFFL).toInt()) or (0xFF shl 24))
                count++
            }
        } else {
            c.setDotLineCustomAccentRgb(def.getDotLineCustomAccentRgb())
        }
        c.setDotLineStrokeLevel(optIntVal("sl", def.getDotLineStrokeLevel()))
        c.setMomentsCardOpacityPct(optIntVal("co", def.getMomentsCardOpacityPct()))
        c.setGlobalCardRadiusDp(optIntVal("cr", def.getGlobalCardRadiusDp()))
        c.setGlobalAvatarRadiusPct(optIntVal("av", def.getGlobalAvatarRadiusPct()))
        c.setChatCapsuleChromeEnabled(optBool("ccc", def.isChatCapsuleChromeEnabled()))
        c.setChatCapsuleOpacityPct(optIntVal("cco", def.getChatCapsuleOpacityPct()))
        c.setChatChromePeekEnabled(optBool("ccp", def.isChatChromePeekEnabled()))
        c.setChatCardMarginXPct(optIntVal("mx", def.getChatCardMarginXPct()))
        c.setChatCardGapYPct(optIntVal("gy", def.getChatCardGapYPct()))
        c.setChatCardRadiusMode(optIntVal("rm", def.getChatCardRadiusMode()))
        c.setPinnedStarEnabled(optBool("ps", def.isPinnedStarEnabled()))
        c.setChatTransitionStyle(optStrVal("ct", def.getChatTransitionStyle()))

        c.setBannerStyle(optStrVal("bs", def.getBannerStyle()))
        c.setBannerDisplayMode(optStrVal("bm", def.getBannerDisplayMode()))
        c.setBannerOffsetYDp(optIntVal("by", def.getBannerOffsetYDp()))
        c.setBannerHeightPct(optIntVal("bh", def.getBannerHeightPct()))
        c.setBannerScalePct(optIntVal("bk", def.getBannerScalePct()))
        c.setBannerCapsuleHeightDp(optIntVal("bch", def.getBannerCapsuleHeightDp()))
        c.setBannerCapsuleRadiusPct(optIntVal("bcr", def.getBannerCapsuleRadiusPct()))
        c.setBannerCapsuleOpacityPct(optIntVal("bco", def.getBannerCapsuleOpacityPct()))
        c.setBannerCapsuleGapDp(optIntVal("bcg", def.getBannerCapsuleGapDp()))
        c.setBannerCapsuleSideSizeDp(optIntVal("bcs", def.getBannerCapsuleSideSizeDp()))
        c.setBannerCapsuleStrokeLevel(optIntVal("bck", def.getBannerCapsuleStrokeLevel()))
        c.setBannerWeatherAlertEnabled(optBool("ba", def.isBannerWeatherAlertEnabled()))
        c.setBannerCourseAlertEnabled(optBool("bc", def.isBannerCourseAlertEnabled()))
        c.setDockPlusButtonEnabled(optBool("dp", def.isDockPlusButtonEnabled()))
        c.setGlobalBgLeftHanded(optBool("lh", def.isGlobalBgLeftHanded()))
        c.setDockOffsetYDp(optIntVal("dy", def.getDockOffsetYDp()))
        c.setDockHeightDp(optIntVal("dh", def.getDockHeightDp()))
        c.setDockScalePct(optIntVal("dk", def.getDockScalePct()))
        c.setDockWidthPct(optIntVal("dw", def.getDockWidthPct()))

        c.setCanvasPatternStyle(optStrVal("wp", def.getCanvasPatternStyle()))
        c.setCanvasPatternTintPreset(optStrVal("wt", def.getCanvasPatternTintPreset()))
        c.setCanvasPatternScalePct(optIntVal("ws", def.getCanvasPatternScalePct()))
        c.setCanvasPatternWeightPct(optIntVal("ww", def.getCanvasPatternWeightPct()))
        c.setCanvasPatternOpacityPct(optIntVal("wo", def.getCanvasPatternOpacityPct()))
        c.setCanvasPatternSaturationPct(optIntVal("wa", def.getCanvasPatternSaturationPct()))
        c.setWallpaperBlurLevel(optIntVal("wb", def.getWallpaperBlurLevel()))
        c.setGlobalBgVeilPercent(optIntVal("wv", def.getGlobalBgVeilPercent()))
        c.setWallpaperEdgeScrimEnabled(optBool("we", def.isWallpaperEdgeScrimEnabled()))

        c.setSwipeQuoteEnabled(optBool("sq", def.isSwipeQuoteEnabled()))
        c.setInputPopAnimEnabled(optBool("ip", def.isInputPopAnimEnabled()))
        c.setInputDeleteParticlesEnabled(optBool("id", def.isInputDeleteParticlesEnabled()))
        c.setSendAnimStyle(optStrVal("sa", def.getSendAnimStyle()))
        c.setDoubleTapBubbleMode(optStrVal("dt", def.getDoubleTapBubbleMode()))
        c.setTypingWaveEnabled(optBool("tw", def.isTypingWaveEnabled()))
        c.setVoiceWaveEnabled(optBool("vw", def.isVoiceWaveEnabled()))
        c.setHeaderMorphEnabled(optBool("hm", def.isHeaderMorphEnabled()))
        c.setAntiRevokeGrayTipEnabled(optBool("ag", def.isAntiRevokeGrayTipEnabled()))
        c.setAntiRevokeBlockSelfEnabled(optBool("ab", def.isAntiRevokeBlockSelfEnabled()))
        c.setAntiRevokeTipPrefix(optStrVal("ap", def.getAntiRevokeTipPrefix()))
        c.setAvatarTimeSizeTenthsDp(optIntVal("ts", def.getAvatarTimeSizeTenthsDp()))
        c.setAvatarTimeShowSeconds(optBool("tc", def.isAvatarTimeShowSeconds()))
        c.setAvatarTimeExtraTopDp(optIntVal("te", def.getAvatarTimeExtraTopDp()))
        c.setForwardLimitMax(optIntVal("fl", def.getForwardLimitMax()))
        c.setProfileShowCopy(optBool("pc", def.isProfileShowCopy()))
        c.setSnsNoDeleteTipText(optStrVal("st", def.getSnsNoDeleteTipText()))
        c.setSnsCacheRecoverEnabled(optBool("sr", def.isSnsCacheRecoverEnabled()))

        c.setMomentsCardEnabled(optBool("mc", def.isMomentsCardEnabled()))
        c.setMomentsHideCoverEnabled(optBool("mh", def.isMomentsHideCoverEnabled()))
        c.setMomentsBannerBellEnabled(optBool("mb", def.isMomentsBannerBellEnabled()))
        c.setMomentsMaxTextLines(optIntVal("ml", def.getMomentsMaxTextLines()))
        c.setMomentsShowExpandHintEnabled(optBool("me", def.isMomentsShowExpandHintEnabled()))
        c.setMomentsCollapseSnapBackEnabled(optBool("ms", def.isMomentsCollapseSnapBackEnabled()))
        c.setMomentsTapDetailEnabled(optBool("md", def.isMomentsTapDetailEnabled()))
        c.setMomentsPhotoLayout(optStrVal("mp", def.getMomentsPhotoLayout()))
        c.setMomentsMaxHorizontalPhotos(optIntVal("mn", def.getMomentsMaxHorizontalPhotos()))
        c.setMomentsCompactSingleMediaEnabled(optBool("m1", def.isMomentsCompactSingleMediaEnabled()))
        c.setMomentsCommentSymbolStyle(optStrVal("cs", def.getMomentsCommentSymbolStyle()))
        c.setMomentsCommentContainerStyle(optStrVal("cc", def.getMomentsCommentContainerStyle()))
        c.setMomentsCommentSaturationPct(optIntVal("ca", def.getMomentsCommentSaturationPct()))
        c.setMomentsCommentLineGapPct(optIntVal("cg", def.getMomentsCommentLineGapPct()))
        c.setMomentsCommentDashDensityPct(optIntVal("cd", def.getMomentsCommentDashDensityPct()))
        c.setMomentsCommentRadiusDp(optIntVal("cu", def.getMomentsCommentRadiusDp()))
        c.setFriendProfileCardEnabled(optBool("fp", def.isFriendProfileCardEnabled()))

        c.setPrivacyBlurEnabled(optBool("pb", def.isPrivacyBlurEnabled()))
        if (o.has("pd")) {
            c.setHiddenDiscoverItems(readStringSet(o.optJSONArray("pd")))
            count++
        } else {
            c.setHiddenDiscoverItems(emptySet())
        }
        if (o.has("pm")) {
            c.setHiddenMeItems(readStringSet(o.optJSONArray("pm")))
            count++
        } else {
            c.setHiddenMeItems(emptySet())
        }
        c.setMinusOneCardMode(optStrVal("m1m", def.getMinusOneCardMode()))
        if (o.has("m1o")) {
            c.setMinusOneCardOrder(readStringList(o.optJSONArray("m1o")))
            count++
        } else {
            c.setMinusOneCardOrder(DxConfig.MINUS_ONE_DEFAULT_ORDER)
        }
        if (o.has("m1h")) {
            c.setMinusOneHiddenCards(readStringSet(o.optJSONArray("m1h")))
            count++
        } else {
            c.setMinusOneHiddenCards(emptySet())
        }
        c.setMeHubEnabled(optBool("he", def.isMeHubEnabled()))
        c.setMeHubNotesEnabled(optBool("hn", def.isMeHubNotesEnabled()))
        c.setMeHubAnniversaryEnabled(optBool("ha", def.isMeHubAnniversaryEnabled()))
        c.setMeHubScheduleEnabled(optBool("hs", def.isMeHubScheduleEnabled()))
        c.setMeHubPickupEnabled(optBool("hp", def.isMeHubPickupEnabled()))
        c.setMeHubCardRadiusDp(optIntVal("hr", def.getMeHubCardRadiusDp()))
        if (o.has("ho")) {
            c.setMeHubCardOrder(readStringList(o.optJSONArray("ho")))
            count++
        } else {
            c.setMeHubCardOrder(DxConfig.ME_HUB_DEFAULT_ORDER)
        }

        return count
    }

    private fun cleanShareCode(rawCode: String): String =
        rawCode
            .trim()
            .replace("\r", "")
            .replace("\n", "")
            .replace(" ", "")
            .replace("\t", "")
            .replace("\u200B", "")
            .uppercase()

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    }

    private fun readStringSet(arr: JSONArray?): Set<String> = readStringList(arr).toSet()

    private fun deflate(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(256)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun inflate(input: ByteArray, maxBytes: Int): ByteArray {
        val inflater = Inflater(true)
        return try {
            inflater.setInput(input)
            val out = ByteArrayOutputStream(input.size * 2)
            val buf = ByteArray(512)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    total += n
                    require(total <= maxBytes) { "配置内容异常过大" }
                    out.write(buf, 0, n)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
            out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    internal fun encodeCrockfordBase32(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                val idx = (buffer ushr (bitsLeft - 5)) and 0x1F
                sb.append(CROCKFORD_BASE32[idx])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) {
            val idx = (buffer shl (5 - bitsLeft)) and 0x1F
            sb.append(CROCKFORD_BASE32[idx])
        }
        return sb.toString()
    }

    internal fun decodeCrockfordBase32(text: String): ByteArray {
        val out = ByteArrayOutputStream((text.length * 5) / 8 + 1)
        var buffer = 0
        var bitsLeft = 0
        for (rawCh in text) {
            if (rawCh == '=' || rawCh == '-') continue
            val ch = when (rawCh) {
                'O' -> '0'
                'I', 'L' -> '1'
                else -> rawCh
            }
            val idx = CROCKFORD_BASE32.indexOf(ch)
            require(idx >= 0) { "配置码包含非法字符：$rawCh" }
            buffer = (buffer shl 5) or idx
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out.write((buffer ushr (bitsLeft - 8)) and 0xFF)
                bitsLeft -= 8
            }
        }

        if (bitsLeft > 0) {
            val trailingMask = (1 shl bitsLeft) - 1
            require((buffer and trailingMask) == 0) { "配置码尾位校验异常" }
        }
        return out.toByteArray()
    }

    internal fun encodeBase32(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val sb = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                val idx = (buffer ushr (bitsLeft - 5)) and 0x1F
                sb.append(RFC4648_BASE32[idx])
                bitsLeft -= 5
            }
        }
        if (bitsLeft > 0) {
            val idx = (buffer shl (5 - bitsLeft)) and 0x1F
            sb.append(RFC4648_BASE32[idx])
        }
        return sb.toString()
    }

    internal fun decodeBase32(text: String): ByteArray {
        val out = ByteArrayOutputStream((text.length * 5) / 8 + 1)
        var buffer = 0
        var bitsLeft = 0
        for (ch in text) {
            if (ch == '=') break
            val idx = RFC4648_BASE32.indexOf(ch)
            require(idx >= 0) { "配置码包含非法字符：$ch" }
            buffer = (buffer shl 5) or idx
            bitsLeft += 5
            if (bitsLeft >= 8) {
                out.write((buffer ushr (bitsLeft - 8)) and 0xFF)
                bitsLeft -= 8
            }
        }
        return out.toByteArray()
    }

    internal fun crc16Ccitt(data: ByteArray): Int {
        var crc = 0xFFFF
        for (b in data) {
            crc = crc xor ((b.toInt() and 0xFF) shl 8)
            for (bit in 0 until 8) {
                crc = if ((crc and 0x8000) != 0) {
                    ((crc shl 1) xor 0x1021) and 0xFFFF
                } else {
                    (crc shl 1) and 0xFFFF
                }
            }
        }
        return crc
    }
}
