package com.example.dx.feature.globalBg

import com.example.dx.infra.ConfigStore
import com.example.dx.infra.DxConfig

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MinusOneGestureTest {

    private class MemoryStore : ConfigStore {
        private val map = HashMap<String, Any>()
        override fun contains(key: String): Boolean = map.containsKey(key)
        override fun getBoolean(key: String, defaultValue: Boolean): Boolean = (map[key] as? Boolean) ?: defaultValue
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, defaultValue: Int): Int = (map[key] as? Int) ?: defaultValue
        override fun putInt(key: String, value: Int) { map[key] = value }
        override fun getString(key: String, defaultValue: String): String = (map[key] as? String) ?: defaultValue
        override fun putString(key: String, value: String) { map[key] = value }
    }

    @Test
    fun freshConfig_defaultsFontToSystemAndPreservesCustomImport() {
        val cfg = DxConfig(MemoryStore())
        assertEquals(DxConfig.FONT_DEFAULT, cfg.getAppFontStyle())

        cfg.setAppFontStyle("${DxConfig.FONT_CUSTOM_PREFIX}my_font.ttf")
        assertEquals("${DxConfig.FONT_CUSTOM_PREFIX}my_font.ttf", cfg.getAppFontStyle())
        cfg.setAppFontStyle("gt3_sf_rounded")
        assertEquals(DxConfig.FONT_DEFAULT, cfg.getAppFontStyle())
    }

    @Test
    fun shortFastLeftFlick_closesMinusOne() {

        assertTrue(
            MinusOneDrawerOverlay.shouldCloseAfterSwipe(
                openFraction = 0.92f,
                velocityXPxPerSec = -400f * 3f,
                dp = 3f,
                isLeftEdgeBack = false
            )
        )
    }

    @Test
    fun slowModerateLeftDrag_closesMinusOne() {
        assertTrue(
            MinusOneDrawerOverlay.shouldCloseAfterSwipe(
                openFraction = 0.80f,
                velocityXPxPerSec = -50f,
                dp = 3f,
                isLeftEdgeBack = false
            )
        )
    }

    @Test
    fun tinySlowTouch_keepsMinusOneOpen() {
        assertFalse(
            MinusOneDrawerOverlay.shouldCloseAfterSwipe(
                openFraction = 0.94f,
                velocityXPxPerSec = -40f,
                dp = 3f,
                isLeftEdgeBack = false
            )
        )
    }

    @Test
    fun leftEdgeSideSwipeBack_closesOnFastRightwardFlingOrDistance() {
        assertTrue(
            MinusOneDrawerOverlay.shouldCloseAfterSwipe(
                openFraction = 0.93f,
                velocityXPxPerSec = 350f * 3f,
                dp = 3f,
                isLeftEdgeBack = true
            )
        )
        assertTrue(
            MinusOneDrawerOverlay.shouldCloseAfterSwipe(
                openFraction = 0.78f,
                velocityXPxPerSec = 20f,
                dp = 3f,
                isLeftEdgeBack = true
            )
        )
        assertFalse(
            MinusOneDrawerOverlay.shouldCloseAfterSwipe(
                openFraction = 0.95f,
                velocityXPxPerSec = 20f,
                dp = 3f,
                isLeftEdgeBack = true
            )
        )
    }
}
