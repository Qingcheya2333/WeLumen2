package com.example.dx.infra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DxConfigShareCodecTest {

    @Test
    fun defaultConfigProducesTinyDx2Sentinel() {
        val def = DxConfig(InMemoryConfigStore())
        val code = DxConfigShareCodec.exportCode(def)
        assertEquals("DX2-0000", code)
        assertEquals(0, DxConfigShareCodec.inspectCode(code).getOrThrow())

        val dirty = DxConfig(InMemoryConfigStore()).apply {
            setFeatureEnabled("global_bg", true)
            setDotLineAccent(DxConfig.ACCENT_ROSE)
            setFontScalePct(120)
            setRedPacketCardStyle(DxConfig.RED_PACKET_STYLE_TRANSPARENT)
            setMeAvatarCentered(true)
            setChatTextColorSelfEnabled(true)
            setChatTextColorSelf(0xFF228833.toInt())
            setChatTextColorOtherEnabled(true)
            setChatTextColorOther(0xFF1122AA.toInt())
            setDockAutoFadeEnabled(true)
            setDockAutoFadeDelaySec(12)
            setDockAutoFadeAlphaPct(5)
            setHideContactsTabEnabled(true)
            setHideDiscoverTabEnabled(true)
            setHideMeTabEnabled(true)
            setDiscoverDirectMomentsEnabled(true)
            setCustomWallpaperPath("/data/local/my_wp.jpg")
            setDisclaimerAccepted(true)
            setRingtoneWhiteList(listOf("wxid_mom"))
        }
        val res = DxConfigShareCodec.importCode(code, dirty).getOrThrow()
        assertEquals(0, res.appliedCount)
        assertFalse(dirty.isFeatureEnabled("global_bg"))
        assertEquals(DxConfig.ACCENT_INK, dirty.getDotLineAccent())
        assertEquals(100, dirty.getFontScalePct())
        assertEquals(DxConfig.RED_PACKET_STYLE_SOLID, dirty.getRedPacketCardStyle())
        assertFalse(dirty.isMeAvatarCentered())
        assertFalse(dirty.isChatTextColorSelfEnabled())
        assertEquals(0xFF14161B.toInt(), dirty.getChatTextColorSelf())
        assertFalse(dirty.isChatTextColorOtherEnabled())
        assertEquals(0xFF14161B.toInt(), dirty.getChatTextColorOther())
        assertFalse(dirty.isDockAutoFadeEnabled())
        assertEquals(4, dirty.getDockAutoFadeDelaySec())
        assertEquals(22, dirty.getDockAutoFadeAlphaPct())
        assertFalse(dirty.isHideContactsTabEnabled())
        assertFalse(dirty.isHideDiscoverTabEnabled())
        assertFalse(dirty.isHideMeTabEnabled())
        assertFalse(dirty.isDiscoverDirectMomentsEnabled())

        assertEquals("/data/local/my_wp.jpg", dirty.getCustomWallpaperPath())
        assertTrue(dirty.isDisclaimerAccepted())
        assertEquals(listOf("wxid_mom"), dirty.getRingtoneWhiteList())
    }

    @Test
    fun roundTripFullDiyRgbAndNewFields() {
        val src = DxConfig(InMemoryConfigStore()).apply {
            setFeatureEnabled("global_bg", true)
            setFeatureEnabled("anti_revoke", true)
            setFeatureEnabled("sns_no_ad", true)
            setGlobalBgMonetMode(DxConfig.MONET_MODE_DARK)
            setDotLineAccent(DxConfig.ACCENT_CUSTOM_RGB)
            setDotLineCustomAccentRgb(0xFFFF5A36.toInt())
            setDotLineStrokeLevel(2)
            setMomentsCardOpacityPct(72)
            setGlobalCardRadiusDp(22)
            setGlobalAvatarRadiusPct(32)
            setChatCapsuleChromeEnabled(false)
            setChatCapsuleOpacityPct(75)
            setChatChromePeekEnabled(true)
            setChatCardMarginXPct(8)
            setChatCardGapYPct(7)
            setChatCardRadiusMode(2)
            setPinnedStarEnabled(false)
            setChatTransitionStyle(DxConfig.CHAT_ANIM_WIPE_RTL)
            setBannerStyle(DxConfig.BANNER_STYLE_CAPSULE)
            setBannerDisplayMode(DxConfig.BANNER_MODE_COURSE)
            setBannerOffsetYDp(-12)
            setBannerHeightPct(112)
            setBannerScalePct(95)
            setBannerCapsuleHeightDp(48)
            setBannerCapsuleRadiusPct(36)
            setBannerCapsuleOpacityPct(84)
            setBannerCapsuleGapDp(14)
            setBannerCapsuleSideSizeDp(40)
            setBannerCapsuleStrokeLevel(3)
            setDockPlusButtonEnabled(false)
            setGlobalBgLeftHanded(true)
            setDockOffsetYDp(-8)
            setDockHeightDp(54)
            setDockScalePct(90)
            setDockWidthPct(84)
            setCanvasPatternStyle(DxConfig.PATTERN_SQUARE_GRID)
            setCanvasPatternTintPreset(DxConfig.PATTERN_TINT_ACCENT)
            setCanvasPatternScalePct(130)
            setCanvasPatternWeightPct(115)
            setCanvasPatternOpacityPct(65)
            setCanvasPatternSaturationPct(55)
            setWallpaperBlurLevel(40)
            setGlobalBgVeilPercent(50)
            setSendAnimStyle(DxConfig.SEND_ANIM_FLY_UP)
            setDoubleTapBubbleMode(DxConfig.DOUBLE_TAP_QUOTE)
            setChatroomInfoCardEnabled(false)
            setMomentsPhotoLayout(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE)
            setMomentsMaxTextLines(6)
            setHiddenDiscoverItems(setOf(DxConfig.PURIFY_DISCOVER_LIVE, DxConfig.PURIFY_DISCOVER_GAMES))
            setHiddenMeItems(setOf(DxConfig.PURIFY_ME_STATUS))
            setMinusOneCardOrder(
                listOf(
                    DxConfig.M1_CARD_WALLET,
                    DxConfig.M1_CARD_FLIP,
                    DxConfig.ME_HUB_CARD_SCHEDULE
                )
            )
            setMinusOneHiddenCards(setOf(DxConfig.M1_CARD_UTILITY_GRID))
            setMeHubEnabled(true)
            setMeHubCardRadiusDp(20)
            setAntiRevokeTipPrefix("[DX拦截]")

            setRedPacketCardStyle(DxConfig.RED_PACKET_STYLE_TRANSPARENT)
            setUiScalePct(112)
            setFontScalePct(118)
            setBubbleAnimSpeedPct(165)
            setChatTransitionSpeedPct(140)
            setActiveThemePackId("soft_aurora_glass")
            setOpeningAnimPreset(DxConfig.OPENING_ANIM_AURORA_PRISM)
            setMeAvatarCentered(true)
            setChatTextColorSelfEnabled(true)
            setChatTextColorSelf(0xFF0F766E.toInt())
            setChatTextColorOtherEnabled(true)
            setChatTextColorOther(0xFF7C3AED.toInt())
            setDockAutoFadeEnabled(true)
            setDockAutoFadeDelaySec(9)
            setDockAutoFadeAlphaPct(15)
            setHideContactsTabEnabled(true)
            setHideDiscoverTabEnabled(true)
            setHideMeTabEnabled(true)
            setDiscoverDirectMomentsEnabled(true)

            setCustomWallpaperPath("/data/user/0/secret/wp.jpg")
            setActiveThemePackPath("/storage/emulated/0/secret/aurora.dxtheme")
            setDisclaimerAccepted(true)
            setOnboardingCompleted(true)
            setRingtoneWhiteList(listOf("wxid_private_boss"))
        }

        val code = DxConfigShareCodec.exportCode(src)
        assertTrue("Expected DX2- prefix, got: $code", code.startsWith("DX2-"))
        assertTrue(
            "Expected pure uppercase alphanumeric+dash, got: $code",
            code.all { it in 'A'..'Z' || it in '0'..'9' || it == '-' }
        )

        val formatted = "  ${code.lowercase()} \n\t "
        val inspected = DxConfigShareCodec.inspectCode(formatted).getOrThrow()
        assertTrue("Expected > 40 customized entries, got $inspected", inspected > 40)

        val dst = DxConfig(InMemoryConfigStore())
        val res = DxConfigShareCodec.importCode(formatted, dst).getOrThrow()
        assertEquals(inspected, res.appliedCount)

        assertTrue(dst.isFeatureEnabled("global_bg"))
        assertTrue(dst.isFeatureEnabled("anti_revoke"))
        assertTrue(dst.isFeatureEnabled("sns_no_ad"))
        assertFalse(dst.isFeatureEnabled("ringtone_mute"))
        assertEquals(DxConfig.MONET_MODE_DARK, dst.getGlobalBgMonetMode())
        assertEquals(DxConfig.ACCENT_CUSTOM_RGB, dst.getDotLineAccent())
        assertEquals(0xFFFF5A36.toInt(), dst.getDotLineCustomAccentRgb())
        assertEquals(2, dst.getDotLineStrokeLevel())
        assertEquals(72, dst.getMomentsCardOpacityPct())
        assertEquals(22, dst.getGlobalCardRadiusDp())
        assertEquals(32, dst.getGlobalAvatarRadiusPct())
        assertFalse(dst.isChatCapsuleChromeEnabled())
        assertEquals(75, dst.getChatCapsuleOpacityPct())
        assertTrue(dst.isChatChromePeekEnabled())
        assertEquals(8, dst.getChatCardMarginXPct())
        assertEquals(7, dst.getChatCardGapYPct())
        assertEquals(2, dst.getChatCardRadiusMode())
        assertFalse(dst.isPinnedStarEnabled())
        assertEquals(DxConfig.CHAT_ANIM_WIPE_RTL, dst.getChatTransitionStyle())
        assertEquals(DxConfig.BANNER_STYLE_CAPSULE, dst.getBannerStyle())
        assertEquals(DxConfig.BANNER_MODE_COURSE, dst.getBannerDisplayMode())
        assertEquals(-12, dst.getBannerOffsetYDp())
        assertEquals(112, dst.getBannerHeightPct())
        assertEquals(95, dst.getBannerScalePct())
        assertEquals(48, dst.getBannerCapsuleHeightDp())
        assertEquals(36, dst.getBannerCapsuleRadiusPct())
        assertEquals(84, dst.getBannerCapsuleOpacityPct())
        assertEquals(14, dst.getBannerCapsuleGapDp())
        assertEquals(40, dst.getBannerCapsuleSideSizeDp())
        assertEquals(3, dst.getBannerCapsuleStrokeLevel())
        assertFalse(dst.isDockPlusButtonEnabled())
        assertTrue(dst.isGlobalBgLeftHanded())
        assertEquals(-8, dst.getDockOffsetYDp())
        assertEquals(54, dst.getDockHeightDp())
        assertEquals(90, dst.getDockScalePct())
        assertEquals(84, dst.getDockWidthPct())
        assertEquals(DxConfig.PATTERN_SQUARE_GRID, dst.getCanvasPatternStyle())
        assertEquals(DxConfig.PATTERN_TINT_ACCENT, dst.getCanvasPatternTintPreset())
        assertEquals(130, dst.getCanvasPatternScalePct())
        assertEquals(115, dst.getCanvasPatternWeightPct())
        assertEquals(65, dst.getCanvasPatternOpacityPct())
        assertEquals(55, dst.getCanvasPatternSaturationPct())
        assertEquals(40, dst.getWallpaperBlurLevel())
        assertEquals(50, dst.getGlobalBgVeilPercent())
        assertEquals(DxConfig.SEND_ANIM_FLY_UP, dst.getSendAnimStyle())
        assertEquals(DxConfig.DOUBLE_TAP_QUOTE, dst.getDoubleTapBubbleMode())
        assertFalse(dst.isChatroomInfoCardEnabled())
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, dst.getMomentsPhotoLayout())
        assertEquals(6, dst.getMomentsMaxTextLines())
        assertEquals(setOf(DxConfig.PURIFY_DISCOVER_LIVE, DxConfig.PURIFY_DISCOVER_GAMES), dst.getHiddenDiscoverItems())
        assertEquals(setOf(DxConfig.PURIFY_ME_STATUS), dst.getHiddenMeItems())
        assertEquals(
            listOf(DxConfig.M1_CARD_WALLET, DxConfig.M1_CARD_FLIP, DxConfig.ME_HUB_CARD_SCHEDULE),
            dst.getMinusOneCardOrder()
        )
        assertEquals(setOf(DxConfig.M1_CARD_UTILITY_GRID), dst.getMinusOneHiddenCards())
        assertTrue(dst.isMeHubEnabled())
        assertEquals(20, dst.getMeHubCardRadiusDp())
        assertEquals("[DX拦截]", dst.getAntiRevokeTipPrefix())

        assertEquals(DxConfig.RED_PACKET_STYLE_TRANSPARENT, dst.getRedPacketCardStyle())
        assertEquals(112, dst.getUiScalePct())
        assertEquals(118, dst.getFontScalePct())
        assertEquals(165, dst.getBubbleAnimSpeedPct())
        assertEquals(140, dst.getChatTransitionSpeedPct())
        assertEquals("soft_aurora_glass", dst.getActiveThemePackId())
        assertEquals(DxConfig.OPENING_ANIM_AURORA_PRISM, dst.getOpeningAnimPreset())
        assertTrue(dst.isMeAvatarCentered())
        assertTrue(dst.isChatTextColorSelfEnabled())
        assertEquals(0xFF0F766E.toInt(), dst.getChatTextColorSelf())
        assertTrue(dst.isChatTextColorOtherEnabled())
        assertEquals(0xFF7C3AED.toInt(), dst.getChatTextColorOther())
        assertTrue(dst.isDockAutoFadeEnabled())
        assertEquals(9, dst.getDockAutoFadeDelaySec())
        assertEquals(15, dst.getDockAutoFadeAlphaPct())
        assertTrue(dst.isHideContactsTabEnabled())
        assertTrue(dst.isHideDiscoverTabEnabled())
        assertTrue(dst.isHideMeTabEnabled())
        assertTrue(dst.isDiscoverDirectMomentsEnabled())

        assertEquals("", dst.getCustomWallpaperPath())
        assertEquals("", dst.getActiveThemePackPath())
        assertFalse(dst.isDisclaimerAccepted())
        assertFalse(dst.isOnboardingCompleted())
        assertTrue(dst.getRingtoneWhiteList().isEmpty())
    }

    @Test
    fun dx2CodeIsAtLeastHalfLengthOfLegacyDx1OnTypicalConfigs() {
        val typical = DxConfig(InMemoryConfigStore()).apply {
            setFeatureEnabled("global_bg", true)
            setFeatureEnabled("anti_revoke", true)
            setFeatureEnabled("sns_no_ad", true)
            setGlobalBgMonetMode(DxConfig.MONET_MODE_DARK)
            setDotLineAccent(DxConfig.ACCENT_ROSE)
            setMomentsCardOpacityPct(78)
            setGlobalCardRadiusDp(22)
            setBannerStyle(DxConfig.BANNER_STYLE_CAPSULE)
            setDockHeightDp(54)
            setSendAnimStyle(DxConfig.SEND_ANIM_FLY_UP)
            setHiddenDiscoverItems(setOf(DxConfig.PURIFY_DISCOVER_LIVE, DxConfig.PURIFY_DISCOVER_GAMES))
        }

        val v1 = DxConfigShareCodec.exportV1Code(typical)
        val v2 = DxConfigShareCodec.exportCode(typical)
        assertTrue(v1.startsWith("DX1-"))
        assertTrue(v2.startsWith("DX2-"))
        assertTrue(
            "Expected DX2 (${v2.length} chars: $v2) to be >= 50% shorter than DX1 (${v1.length} chars: $v1)",
            v2.length * 2 <= v1.length
        )

        val small = DxConfig(InMemoryConfigStore()).apply {
            setDotLineAccent(DxConfig.ACCENT_TEAL)
            setDockOffsetYDp(12)
        }
        val smallV1 = DxConfigShareCodec.exportV1Code(small)
        val smallV2 = DxConfigShareCodec.exportCode(small)
        assertTrue(
            "Expected tiny DX2 (${smallV2.length} chars: $smallV2) <= 22 chars and <= 50% of DX1 (${smallV1.length})",
            smallV2.length <= 22 && smallV2.length * 2 <= smallV1.length
        )
    }

    @Test
    fun legacyDx1CodesStillImportSeamlessly() {
        val src = DxConfig(InMemoryConfigStore()).apply {
            setFeatureEnabled("global_bg", true)
            setFeatureEnabled("anti_revoke", true)
            setGlobalBgMonetMode(DxConfig.MONET_MODE_DARK)
            setDotLineAccent(DxConfig.ACCENT_CUSTOM_RGB)
            setDotLineCustomAccentRgb(0xFF10B981.toInt())
            setBannerStyle(DxConfig.BANNER_STYLE_CAPSULE)
            setMomentsPhotoLayout(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE)
            setHiddenDiscoverItems(setOf(DxConfig.PURIFY_DISCOVER_SHOP))
            setMeHubEnabled(true)
            setMeHubCardRadiusDp(16)
        }

        val legacyCode = DxConfigShareCodec.exportV1Code(src)
        assertTrue(legacyCode.startsWith("DX1-"))

        val count = DxConfigShareCodec.inspectCode(legacyCode).getOrThrow()
        assertTrue(count >= 9)

        val dst = DxConfig(InMemoryConfigStore())
        val res = DxConfigShareCodec.importFromCode(legacyCode, dst).getOrThrow()
        assertEquals(count, res.appliedCount)
        assertTrue(dst.isFeatureEnabled("global_bg"))
        assertTrue(dst.isFeatureEnabled("anti_revoke"))
        assertEquals(DxConfig.MONET_MODE_DARK, dst.getGlobalBgMonetMode())
        assertEquals(0xFF10B981.toInt(), dst.getDotLineCustomAccentRgb())
        assertEquals(DxConfig.BANNER_STYLE_CAPSULE, dst.getBannerStyle())
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, dst.getMomentsPhotoLayout())
        assertEquals(setOf(DxConfig.PURIFY_DISCOVER_SHOP), dst.getHiddenDiscoverItems())
        assertTrue(dst.isMeHubEnabled())
        assertEquals(16, dst.getMeHubCardRadiusDp())
    }

    @Test
    fun rejectsCorruptedChecksumAndPreservesTargetAtomically() {
        val src = DxConfig(InMemoryConfigStore()).apply {
            setDotLineAccent(DxConfig.ACCENT_TEAL)
            setDockOffsetYDp(12)
            setFontScalePct(115)
        }
        val code = DxConfigShareCodec.exportCode(src)

        val flippedLast = if (code.last() == 'A') 'B' else 'A'
        val badCrc = code.dropLast(1) + flippedLast
        val untouched = DxConfig(InMemoryConfigStore()).apply {
            setDotLineAccent(DxConfig.ACCENT_AMBER)
        }
        assertTrue(DxConfigShareCodec.importCode(badCrc, untouched).isFailure)
        assertEquals(DxConfig.ACCENT_AMBER, untouched.getDotLineAccent())

        val bodyCharIdx = 5
        val flippedBody = if (code[bodyCharIdx] == 'C') 'D' else 'C'
        val badBody = code.substring(0, bodyCharIdx) + flippedBody + code.substring(bodyCharIdx + 1)
        assertTrue(DxConfigShareCodec.importCode(badBody, untouched).isFailure)

        assertTrue(DxConfigShareCodec.importCode("DX2-0001", untouched).isFailure)
        assertTrue(DxConfigShareCodec.importCode("DX2-ABC", untouched).isFailure)
        assertTrue(DxConfigShareCodec.importCode("DX9-0000", untouched).isFailure)
        assertTrue(DxConfigShareCodec.inspectCode("").isFailure)
    }

    @Test
    fun roundTripChatTextColorsMeAvatarCenteredAndDockAutoFadeIndividually() {
        val src = DxConfig(InMemoryConfigStore()).apply {
            setMeAvatarCentered(true)
            setChatTextColorSelfEnabled(true)
            setChatTextColorSelf(0xFFE11D48.toInt())
            setChatTextColorOtherEnabled(false)
            setChatTextColorOther(0xFF0284C7.toInt())
            setDockAutoFadeEnabled(true)
            setDockAutoFadeDelaySec(18)
            setDockAutoFadeAlphaPct(0)
        }

        val code = DxConfigShareCodec.exportCode(src)
        assertTrue(code.startsWith("DX2-"))
        assertEquals(7, DxConfigShareCodec.inspectCode(code).getOrThrow())

        val dst = DxConfig(InMemoryConfigStore())
        val res = DxConfigShareCodec.importCode(code, dst).getOrThrow()
        assertEquals(7, res.appliedCount)
        assertTrue(dst.isMeAvatarCentered())
        assertTrue(dst.isChatTextColorSelfEnabled())
        assertEquals(0xFFE11D48.toInt(), dst.getChatTextColorSelf())
        assertFalse(dst.isChatTextColorOtherEnabled())
        assertEquals(0xFF0284C7.toInt(), dst.getChatTextColorOther())
        assertTrue(dst.isDockAutoFadeEnabled())
        assertEquals(18, dst.getDockAutoFadeDelaySec())
        assertEquals(0, dst.getDockAutoFadeAlphaPct())
    }

    @Test
    fun roundTripTabPurifyAndDiscoverDirectMomentsIndividually() {
        val src = DxConfig(InMemoryConfigStore()).apply {
            setHideContactsTabEnabled(true)
            setHideDiscoverTabEnabled(false)
            setHideMeTabEnabled(true)
            setDiscoverDirectMomentsEnabled(true)
        }

        val code = DxConfigShareCodec.exportCode(src)
        assertTrue(code.startsWith("DX2-"))
        assertEquals(3, DxConfigShareCodec.inspectCode(code).getOrThrow())

        val dst = DxConfig(InMemoryConfigStore())
        val res = DxConfigShareCodec.importCode(code, dst).getOrThrow()
        assertEquals(3, res.appliedCount)
        assertTrue(dst.isHideContactsTabEnabled())
        assertFalse(dst.isHideDiscoverTabEnabled())
        assertTrue(dst.isHideMeTabEnabled())
        assertTrue(dst.isDiscoverDirectMomentsEnabled())
    }
}
