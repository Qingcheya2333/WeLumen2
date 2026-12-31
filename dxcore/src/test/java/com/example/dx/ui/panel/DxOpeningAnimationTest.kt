package com.example.dx.ui.panel

import com.example.dx.infra.DxConfig
import com.example.dx.infra.InMemoryConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DxOpeningAnimationTest {

    @Test
    fun hapticWaveformMatchesApproved5sChoreography() {
        val timings = DxOpeningAnimationOverlay.DX_OPENING_V1_TIMINGS
        val amps = DxOpeningAnimationOverlay.DX_OPENING_V1_AMPLITUDES

        assertEquals("Timings and amplitudes must have identical length", timings.size, amps.size)
        assertEquals("Must have 15 silence+pulse pairs (30 entries)", 30, timings.size)
        assertTrue("All segment timings must be strictly positive", timings.all { it > 0L })
        assertTrue("All amplitudes must stay in valid Android 0..255 range", amps.all { it in 0..255 })

        for (i in amps.indices) {
            if (i % 2 == 0) {
                assertEquals("Even index $i must be pause (amplitude 0)", 0, amps[i])
            } else {
                assertTrue("Odd index $i must be active pulse (amplitude > 0)", amps[i] > 0)
            }
        }

        val totalActiveSpanMs = timings.sum()
        assertEquals("Total active haptic choreography span should be 3939ms (final echo ends at 3.939s)", 3939L, totalActiveSpanMs)
        assertTrue("Haptic span must finish cleanly before 5000ms animation end", totalActiveSpanMs <= DxOpeningAnimationOverlay.DURATION_MS)

        assertEquals("Origin dot pop starts at 80ms", 80L, timings[0])
        assertEquals("Core convergence snap starts at 2440ms", 2440L, timings.take(17).sum())
        assertEquals("DX emblem lockup main thud starts at 3715ms", 3715L, timings.take(27).sum())
    }

    @Test
    fun autoPlayGatingRespectsDisclaimerEnabledAndShownState() {
        val cfg = DxConfig(InMemoryConfigStore())

        assertFalse(DxOpeningAnimationOverlay.shouldAutoPlay(cfg))
        assertTrue("Sound enabled by default", cfg.isOpeningAnimSoundEnabled())
        assertTrue("Haptics enabled by default", cfg.isOpeningAnimHapticsEnabled())
        assertTrue("Opening animation enabled by default", cfg.isOpeningAnimEnabled())

        cfg.setDisclaimerAccepted(true)
        assertTrue(DxOpeningAnimationOverlay.shouldAutoPlay(cfg))

        cfg.setOpeningAnimShown(true)
        assertEquals(DxConfig.CURRENT_OPENING_ANIM_VERSION, cfg.getOpeningAnimShownVersion())
        assertFalse(DxOpeningAnimationOverlay.shouldAutoPlay(cfg))

        cfg.setOpeningAnimShown(false)
        cfg.setOpeningAnimEnabled(false)
        assertFalse(DxOpeningAnimationOverlay.shouldAutoPlay(cfg))

        cfg.setOpeningAnimEnabled(true)
        assertTrue(DxOpeningAnimationOverlay.shouldAutoPlay(cfg))

        cfg.setOpeningAnimSoundEnabled(false)
        cfg.setOpeningAnimHapticsEnabled(false)
        assertFalse(cfg.isOpeningAnimSoundEnabled())
        assertFalse(cfg.isOpeningAnimHapticsEnabled())
        assertTrue(DxOpeningAnimationOverlay.shouldPlayAudio(cfg, forcePreview = false))
        assertTrue(DxOpeningAnimationOverlay.shouldPlayAudio(cfg, forcePreview = true))
        assertTrue(DxOpeningAnimationOverlay.shouldPlayHaptics(cfg, forcePreview = false))
        assertTrue(DxOpeningAnimationOverlay.shouldPlayHaptics(cfg, forcePreview = true))
    }

    @Test
    fun antiScamNoticeAnd20PercentVolumeHelperAreExact() {
        assertEquals(
            "DX 为免费开源模块，付费均属诈骗",
            DxOpeningAnimationOverlay.FREE_ANTI_SCAM_NOTICE
        )
        assertEquals(0.20f, DxOpeningAnimationOverlay.TARGET_VOLUME_RATIO, 0.0001f)
        assertEquals(3, DxOpeningAnimationOverlay.computeTargetMediaVolume(15))
        assertEquals(3, DxOpeningAnimationOverlay.computeTargetMediaVolume(16))
        assertEquals(5, DxOpeningAnimationOverlay.computeTargetMediaVolume(25))
        assertEquals(20, DxOpeningAnimationOverlay.computeTargetMediaVolume(100))
        assertEquals(30, DxOpeningAnimationOverlay.computeTargetMediaVolume(150))
        assertEquals(1, DxOpeningAnimationOverlay.computeTargetMediaVolume(1))
        assertEquals(0, DxOpeningAnimationOverlay.computeTargetMediaVolume(0))
        assertEquals(0, DxOpeningAnimationOverlay.computeTargetMediaVolume(-5))
    }
}
