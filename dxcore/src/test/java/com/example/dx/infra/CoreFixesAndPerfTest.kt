package com.example.dx.infra

import com.example.dx.feature.sns.MomentsCardEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class CoreFixesAndPerfTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `wallpaperBlurRadiusDp uses smooth non-linear curve across 0 to 100`() {
        assertEquals(0f, DxConfig.wallpaperBlurRadiusDp(0), 0.0001f)
        assertEquals(0f, DxConfig.wallpaperBlurRadiusDp(-10), 0.0001f)

        val l12 = DxConfig.wallpaperBlurRadiusDp(12)
        assertTrue("Expected L=12 blur radius in 0.8..1.2dp, got $l12", l12 in 0.8f..1.2f)

        val l50 = DxConfig.wallpaperBlurRadiusDp(50)
        assertTrue("Expected L=50 blur radius in 6.5..7.8dp, got $l50", l50 in 6.5f..7.8f)

        assertEquals(24.0f, DxConfig.wallpaperBlurRadiusDp(100), 0.01f)
        assertEquals(24.0f, DxConfig.wallpaperBlurRadiusDp(150), 0.01f)

        var prev = -1f
        for (l in 0..100) {
            val cur = DxConfig.wallpaperBlurRadiusDp(l)
            assertTrue("Expected monotonic curve at L=$l ($cur > $prev)", cur > prev)
            prev = cur
        }
    }

    @Test
    fun `dxConfig new filter, appMsgCardStyle, theme chat colors and redPacket keys roundtrip and export cleanly`() {
        val cfg = DxConfig(InMemoryConfigStore())

        assertTrue(cfg.isHomeFilterBarEnabled())
        assertEquals(DxConfig.HOME_FILTER_ALL, cfg.getHomeFilterActiveTab())
        assertEquals(0, cfg.getThemeDefaultChatTextColorSelf())
        assertEquals(0, cfg.getThemeDefaultChatTextColorOther())
        assertEquals(DxConfig.APP_MSG_CARD_NATIVE, cfg.getAppMsgCardStyle())
        assertEquals("", cfg.getRedPacketBgHex())
        assertEquals("", cfg.getRedPacketOpenedBgHex())
        assertEquals("", cfg.getRedPacketBorderHex())
        assertEquals("", cfg.getRedPacketWatermarkIconKey())

        cfg.setHomeFilterBarEnabled(false)
        cfg.setHomeFilterActiveTab(DxConfig.HOME_FILTER_UNREAD)
        cfg.setThemeDefaultChatTextColorSelf(0xFF112233.toInt())
        cfg.setThemeDefaultChatTextColorOther(0xFF445566.toInt())
        cfg.setAppMsgCardStyle(DxConfig.APP_MSG_CARD_FROSTED)
        cfg.setRedPacketBgHex("  #D94336 ")
        cfg.setRedPacketOpenedBgHex("#F5B7B1")
        cfg.setRedPacketBorderHex("#E6B800")
        cfg.setRedPacketWatermarkIconKey(" rp_watermark_gold ")

        assertFalse(cfg.isHomeFilterBarEnabled())
        assertEquals(DxConfig.HOME_FILTER_UNREAD, cfg.getHomeFilterActiveTab())
        assertEquals(0xFF112233.toInt(), cfg.getThemeDefaultChatTextColorSelf())
        assertEquals(0xFF445566.toInt(), cfg.getThemeDefaultChatTextColorOther())
        assertEquals(DxConfig.APP_MSG_CARD_FROSTED, cfg.getAppMsgCardStyle())
        assertEquals("#D94336", cfg.getRedPacketBgHex())
        assertEquals("#F5B7B1", cfg.getRedPacketOpenedBgHex())
        assertEquals("#E6B800", cfg.getRedPacketBorderHex())
        assertEquals("rp_watermark_gold", cfg.getRedPacketWatermarkIconKey())

        cfg.setHomeFilterActiveTab("invalid_tab")
        assertEquals(DxConfig.HOME_FILTER_ALL, cfg.getHomeFilterActiveTab())
        cfg.setAppMsgCardStyle("unknown_style")
        assertEquals(DxConfig.APP_MSG_CARD_NATIVE, cfg.getAppMsgCardStyle())

        cfg.setAppMsgCardStyle(DxConfig.APP_MSG_CARD_FROSTED)
        val exported = cfg.toJson()
        assertFalse(exported.getBoolean("homeFilterBar"))
        assertEquals(DxConfig.APP_MSG_CARD_FROSTED, exported.getString("appMsgCardStyle"))
    }

    @Test
    fun `atomic config mirror restores wiped feature toggles while ReadOnlyConfigStore blocks push writes`() {
        val mirror = File(tmp.root, DxConfig.CONFIG_MIRROR_FILE_NAME)
        val mainStore = InMemoryConfigStore(mirrorFile = mirror)
        val mainCfg = DxConfig(mainStore)

        mainCfg.setFeatureEnabled("global_bg", true)
        mainCfg.setFeatureEnabled("bubble_theme", true)
        mainCfg.setFeatureEnabled("anti_revoke", true)
        mainCfg.setFeatureEnabled("sns_no_ad", true)
        mainCfg.setMomentsPhotoLayout(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE)
        mainCfg.flushMirrorNow()
        assertTrue("Mirror JSON must be written atomically", mirror.isFile && mirror.length() > 20L)

        val roCfg = DxConfig(ReadOnlyConfigStore(mainStore))
        assertTrue(roCfg.isFeatureEnabled("anti_revoke"))
        roCfg.setFeatureEnabled("anti_revoke", false)
        roCfg.setFeatureEnabled("global_bg", false)
        roCfg.setMomentsPhotoLayout(DxConfig.MOMENTS_PHOTO_GRID)
        assertTrue("ReadOnlyConfigStore must block writes", mainCfg.isFeatureEnabled("anti_revoke"))
        assertTrue("ReadOnlyConfigStore must block writes", mainCfg.isFeatureEnabled("global_bg"))
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, mainCfg.getMomentsPhotoLayout())

        val wipedStore = InMemoryConfigStore(mirrorFile = mirror)
        assertFalse(DxConfig(wipedStore).hasExplicitFeatureChoice("global_bg"))
        val restoredCount = wipedStore.restoreFromMirrorIfEmpty()
        assertTrue("Expected mirror restoration to recover lost keys, got $restoredCount", restoredCount >= 4)

        val healedCfg = DxConfig(wipedStore)
        assertTrue(healedCfg.isFeatureEnabled("global_bg"))
        assertTrue(healedCfg.isFeatureEnabled("bubble_theme"))
        assertTrue(healedCfg.isFeatureEnabled("anti_revoke"))
        assertTrue(healedCfg.isFeatureEnabled("sns_no_ad"))
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, healedCfg.getMomentsPhotoLayout())
    }

    @Test
    fun `FeatureState explicit disable prevents false resurrection`() {
        val stateDir = File(tmp.root, "state")
        val fs = FeatureState(stateDir)
        fs.beginApply("bubble_theme", nowMs = 1000L)
        fs.commitApply("bubble_theme", installed = true, nowMs = 1050L)

        val activeSnap = fs.readState("bubble_theme")
        assertEquals(true, activeSnap.enabled)
        assertTrue(activeSnap.installed)

        fs.markExplicitlyDisabled("bubble_theme", nowMs = 2000L)
        val disabledSnap = fs.readState("bubble_theme")
        assertEquals(false, disabledSnap.enabled)
        assertFalse(disabledSnap.installed)
    }

    @Test
    fun `DxFontManager computeScaledTextSizePx is idempotent, bounded, and strictly decoupled from uiScalePct`() {

        DxFontManager.onUiScaleChanged(125)
        assertEquals(100, DxFontManager.currentEffectiveScalePct())
        assertEquals(125, DxFontManager.currentUiScalePct())
        DxFontManager.onUiScaleChanged(80)
        assertEquals(100, DxFontManager.currentEffectiveScalePct())

        assertEquals(42f, DxFontManager.computeScaledTextSizePx(42f, 100), 0.001f)
        assertEquals(47.04f, DxFontManager.computeScaledTextSizePx(42f, 112), 0.01f)
        assertEquals(33.6f, DxFontManager.computeScaledTextSizePx(42f, 80), 0.01f)
        assertEquals(54.6f, DxFontManager.computeScaledTextSizePx(42f, 130), 0.01f)

        assertEquals(
            DxFontManager.computeScaledTextSizePx(42f, 80),
            DxFontManager.computeScaledTextSizePx(42f, 40),
            0.001f
        )
        assertEquals(
            DxFontManager.computeScaledTextSizePx(42f, 130),
            DxFontManager.computeScaledTextSizePx(42f, 200),
            0.001f
        )

        assertEquals(0f, DxFontManager.computeScaledTextSizePx(0f, 120), 0.001f)
        assertEquals(-5f, DxFontManager.computeScaledTextSizePx(-5f, 120), 0.001f)
    }

    @Test
    fun `MomentsCardEngine side-by-side layout column ratios and micro-grid math hold cleanly`() {
        val dp = 3.0f
        val innerW = 960

        val cols = MomentsCardEngine.computeSideBySideColumns(innerW, dp)
        val leftRatio = cols.leftW.toFloat() / innerW.toFloat()
        val rightRatio = cols.rightW.toFloat() / innerW.toFloat()
        assertTrue("Left text column should be ~54-58%, got ${leftRatio * 100}%", leftRatio in 0.54f..0.58f)
        assertTrue("Right media column should be ~38-42%, got ${rightRatio * 100}%", rightRatio in 0.38f..0.43f)
        assertEquals(innerW, cols.leftW + cols.gapPx + cols.rightW)

        val (sW, sH) = MomentsCardEngine.computeSideBySideSingleMediaSize(cols.rightW, isVideo = false, dp = dp)
        assertEquals(cols.rightW, sW)
        assertTrue("Single photo height should stay compact (${sH}px)", sH in (82f * dp).toInt()..(148f * dp).toInt())

        val grid1 = MomentsCardEngine.computeSideBySideGridSpec(cols.rightW, visCount = 1, isRightColumn = true, dp = dp)
        assertEquals(1, grid1.cols)
        assertEquals(cols.rightW, grid1.tileW)

        val grid3 = MomentsCardEngine.computeSideBySideGridSpec(cols.rightW, visCount = 3, isRightColumn = true, dp = dp)
        assertEquals(2, grid3.cols)
        assertEquals(grid3.tileW, grid3.tileH)
        assertTrue("2-col micro-grid must fit within right column", grid3.tileW * 2 + grid3.gapPx <= cols.rightW)

        val mediaOnly3 = MomentsCardEngine.computeSideBySideGridSpec(innerW, visCount = 3, isRightColumn = false, dp = dp)
        assertEquals(3, mediaOnly3.cols)
    }

    @Test
    fun `SideBySideClSpec computeSideBySideShiftY handles compression, expansion, offset, and zero delta`() {

        assertEquals(80, MomentsCardEngine.computeSideBySideShiftY(tTop = 0, tH = 60, mH = 420, origStackBottom = 500))

        assertEquals(80, MomentsCardEngine.computeSideBySideShiftY(tTop = 100, tH = 120, mH = 400, origStackBottom = 580))

        assertEquals(-40, MomentsCardEngine.computeSideBySideShiftY(tTop = 100, tH = 520, mH = 400, origStackBottom = 580))

        assertEquals(120, MomentsCardEngine.computeSideBySideShiftY(tTop = 0, tH = 300, mH = 200, origStackBottom = 420))

        assertEquals(0, MomentsCardEngine.computeSideBySideShiftY(tTop = 20, tH = 200, mH = 200, origStackBottom = 220))
    }

    @Test
    fun `MomentsMediaLayoutEngine recognizes WeChat QImageView MaskImage single-photo classes`() {
        assertTrue(
            com.example.dx.feature.sns.MomentsMediaLayoutEngine.isRecognizedSinglePhotoClassName(
                "com.tencent.mm.plugin.sns.ui.MaskImageWithLivePhotoTagView"
            )
        )
        assertTrue(
            com.example.dx.feature.sns.MomentsMediaLayoutEngine.isRecognizedSinglePhotoClassName(
                "com.tencent.mm.plugin.sns.ui.MaskImageView"
            )
        )
        assertTrue(
            com.example.dx.feature.sns.MomentsMediaLayoutEngine.isRecognizedSinglePhotoClassName(
                "com.tencent.mm.plugin.sns.ui.improve.view.ImproveVideoFrameLayout"
            )
        )
        assertFalse(
            com.example.dx.feature.sns.MomentsMediaLayoutEngine.isRecognizedSinglePhotoClassName(
                "com.tencent.mm.plugin.sns.ui.widget.SnsAvatarImageView"
            )
        )
        assertFalse(
            com.example.dx.feature.sns.MomentsMediaLayoutEngine.isRecognizedSinglePhotoClassName(
                "com.tencent.mm.ui.widget.imageview.WeImageView"
            )
        )
    }
}
