package com.example.dx.infra

import com.example.dx.ui.panel.DxOpeningAnimationOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DxOnboardingConfigTest {

    @Test
    fun existingUserWithAcceptedDisclaimerStillTriggersOnboarding() {
        val cfg = DxConfig(InMemoryConfigStore())

        cfg.setDisclaimerAccepted(true)
        cfg.setFeatureEnabled("anti_revoke", true)

        assertTrue(cfg.isDisclaimerAccepted())
        assertEquals(0, cfg.getOnboardingCompletedVersion())
        assertFalse("Existing users must still walk through onboarding after upgrade", cfg.isOnboardingCompleted())

        cfg.setOnboardingCompleted(true)
        assertTrue(cfg.isOnboardingCompleted())
        assertEquals(DxConfig.CURRENT_ONBOARDING_VERSION, cfg.getOnboardingCompletedVersion())

        cfg.setOnboardingCompleted(false)
        assertFalse(cfg.isOnboardingCompleted())
    }

    @Test
    fun v103UpgradeMigrationPlaysOpeningAnimAndRoutesOldUsersToMainAndNewUsersToOnboarding() {

        val oldStore = InMemoryConfigStore()
        oldStore.putBoolean("legal.disclaimerAccepted.v1", true)
        oldStore.putInt("onboarding.completedVersion", 1)
        oldStore.putInt("onboarding.openingAnimShownVersion", 2)
        oldStore.putString("ui.openingAnimPreset", DxConfig.OPENING_ANIM_OFF)
        oldStore.putBoolean("ui.openingAnim.sound", false)
        oldStore.putBoolean("ui.openingAnim.haptics", false)

        val oldCfg = DxConfig(oldStore)
        oldCfg.setFeatureEnabled("global_bg", true)
        oldCfg.setFeatureEnabled("anti_revoke", false)
        oldCfg.setUiScalePct(92)
        oldCfg.setFontScalePct(108)
        oldCfg.setBubbleAnimSpeedPct(145)
        oldCfg.setMomentsPhotoLayout(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE)
        oldCfg.setRedPacketCardStyle(DxConfig.RED_PACKET_STYLE_TRANSPARENT)
        oldCfg.setRingtoneWhiteList(listOf("wxid_family_1", "wxid_boss_2"))

        assertTrue("Migration runs once on upgrade", oldCfg.runUpgradeMigrationsIfNeeded())
        assertEquals(DxConfig.CURRENT_RELEASE_MIGRATION_CODE, oldCfg.getLastMigratedVersionCode())

        assertEquals(0, oldCfg.getOpeningAnimShownVersion())
        assertTrue(oldCfg.isOpeningAnimEnabled())
        assertTrue(oldCfg.isOpeningAnimSoundEnabled())
        assertTrue(oldCfg.isOpeningAnimHapticsEnabled())
        assertTrue("Old user watches opening animation", DxOpeningAnimationOverlay.shouldAutoPlay(oldCfg))
        assertTrue("Old user skips onboarding and enters main UI after tap", oldCfg.isOnboardingCompleted())

        assertTrue(oldCfg.isFeatureEnabled("global_bg"))
        assertFalse(oldCfg.isFeatureEnabled("anti_revoke"))
        assertEquals(92, oldCfg.getUiScalePct())
        assertEquals(108, oldCfg.getFontScalePct())
        assertEquals(145, oldCfg.getBubbleAnimSpeedPct())
        assertEquals(DxConfig.MOMENTS_PHOTO_SIDE_BY_SIDE, oldCfg.getMomentsPhotoLayout())
        assertEquals(DxConfig.RED_PACKET_STYLE_TRANSPARENT, oldCfg.getRedPacketCardStyle())
        assertEquals(listOf("wxid_family_1", "wxid_boss_2"), oldCfg.getRingtoneWhiteList())

        oldCfg.setOpeningAnimShown(true)
        assertFalse(oldCfg.runUpgradeMigrationsIfNeeded())
        assertFalse(DxOpeningAnimationOverlay.shouldAutoPlay(oldCfg))

        val newCfg = DxConfig(InMemoryConfigStore())
        assertTrue(newCfg.runUpgradeMigrationsIfNeeded())
        newCfg.setDisclaimerAccepted(true)
        assertTrue("New user watches opening animation", DxOpeningAnimationOverlay.shouldAutoPlay(newCfg))
        assertFalse("New user enters onboarding wizard after tap", newCfg.isOnboardingCompleted())
    }
}
