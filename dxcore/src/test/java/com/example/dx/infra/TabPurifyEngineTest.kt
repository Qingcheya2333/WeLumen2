package com.example.dx.infra

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TabPurifyEngineTest {

    @Test
    fun matchDiscoverItemId_coversChineseAndEnglishEntries() {
        assertEquals(DxConfig.PURIFY_DISCOVER_MOMENTS, TabPurifyEngine.matchDiscoverItemId("朋友圈"))
        assertEquals(DxConfig.PURIFY_DISCOVER_MOMENTS, TabPurifyEngine.matchDiscoverItemId("Moments"))
        assertEquals(DxConfig.PURIFY_DISCOVER_CHANNELS, TabPurifyEngine.matchDiscoverItemId("视频号"))
        assertEquals(DxConfig.PURIFY_DISCOVER_LIVE, TabPurifyEngine.matchDiscoverItemId("直播"))
        assertEquals(DxConfig.PURIFY_DISCOVER_LIVE, TabPurifyEngine.matchDiscoverItemId("直播和附近"))
        assertEquals(DxConfig.PURIFY_DISCOVER_SCAN, TabPurifyEngine.matchDiscoverItemId("扫一扫"))
        assertEquals(DxConfig.PURIFY_DISCOVER_LISTEN, TabPurifyEngine.matchDiscoverItemId("听一听"))
        assertEquals(DxConfig.PURIFY_DISCOVER_TOP_STORIES, TabPurifyEngine.matchDiscoverItemId("看一看"))
        assertEquals(DxConfig.PURIFY_DISCOVER_SEARCH, TabPurifyEngine.matchDiscoverItemId("搜一搜"))
        assertEquals(DxConfig.PURIFY_DISCOVER_NEARBY, TabPurifyEngine.matchDiscoverItemId("附近"))
        assertEquals(DxConfig.PURIFY_DISCOVER_SHOP, TabPurifyEngine.matchDiscoverItemId("购物"))
        assertEquals(DxConfig.PURIFY_DISCOVER_GAMES, TabPurifyEngine.matchDiscoverItemId("游戏"))
        assertEquals(DxConfig.PURIFY_DISCOVER_MINI_PROGRAMS, TabPurifyEngine.matchDiscoverItemId("小程序"))
        assertEquals(DxConfig.PURIFY_DISCOVER_WECHAT_OUT, TabPurifyEngine.matchDiscoverItemId("WeChat Out"))
        assertEquals(DxConfig.PURIFY_DISCOVER_WECHAT_OUT, TabPurifyEngine.matchDiscoverItemId("wechat out"))
        assertNull(TabPurifyEngine.matchDiscoverItemId("未知自定义条目"))
        assertNull(TabPurifyEngine.matchDiscoverItemId(""))
    }

    @Test
    fun matchMeItemId_coversEntriesAndProtectsSettings() {
        assertEquals(DxConfig.PURIFY_ME_SERVICES, TabPurifyEngine.matchMeItemId("服务"))
        assertEquals(DxConfig.PURIFY_ME_SERVICES, TabPurifyEngine.matchMeItemId("支付与服务"))
        assertEquals(DxConfig.PURIFY_ME_SERVICES, TabPurifyEngine.matchMeItemId("Services"))
        assertEquals(DxConfig.PURIFY_ME_FAVORITES, TabPurifyEngine.matchMeItemId("收藏"))
        assertEquals(DxConfig.PURIFY_ME_MOMENTS, TabPurifyEngine.matchMeItemId("朋友圈"))
        assertEquals(DxConfig.PURIFY_ME_MOMENTS, TabPurifyEngine.matchMeItemId("相册"))
        assertEquals(DxConfig.PURIFY_ME_MOMENTS, TabPurifyEngine.matchMeItemId("作品"))
        assertEquals(DxConfig.PURIFY_ME_MOMENTS, TabPurifyEngine.matchMeItemId("Works"))
        assertEquals(DxConfig.PURIFY_ME_CHANNELS, TabPurifyEngine.matchMeItemId("视频号"))
        assertEquals(DxConfig.PURIFY_ME_CARDS, TabPurifyEngine.matchMeItemId("卡包"))
        assertEquals(DxConfig.PURIFY_ME_CARDS, TabPurifyEngine.matchMeItemId("订单与卡包"))
        assertEquals(DxConfig.PURIFY_ME_CARDS, TabPurifyEngine.matchMeItemId("小店与卡包"))
        assertEquals(DxConfig.PURIFY_ME_STICKERS, TabPurifyEngine.matchMeItemId("表情"))

        assertEquals(DxConfig.PURIFY_ME_SETTINGS, TabPurifyEngine.matchMeItemId("设置"))
        assertEquals(DxConfig.PURIFY_ME_SETTINGS, TabPurifyEngine.matchMeItemId("Settings"))
    }

    @Test
    fun isMeStatusPillText_matchesStatusButtonsOnly() {
        assertTrue(TabPurifyEngine.isMeStatusPillText("+ 状态"))
        assertTrue(TabPurifyEngine.isMeStatusPillText("状态"))
        assertTrue(TabPurifyEngine.isMeStatusPillText("+Status"))
        assertTrue(TabPurifyEngine.isMeStatusPillText("2个朋友"))
        assertTrue(TabPurifyEngine.isMeStatusPillText("12 位朋友"))
        assertTrue(TabPurifyEngine.isMeStatusPillText("3 friends"))
        assertFalse(TabPurifyEngine.isMeStatusPillText("微信号: dx_user"))
        assertFalse(TabPurifyEngine.isMeStatusPillText("设置"))
    }

    @Test
    fun dxConfig_persistsHiddenDiscoverAndMeItemsCleanly() {
        val cfg = DxConfig(InMemoryConfigStore())
        assertFalse(cfg.hasAnyTabPurifyHidden())
        assertEquals(0, cfg.getTabPurifyHiddenCount())

        cfg.setDiscoverItemHidden(DxConfig.PURIFY_DISCOVER_CHANNELS, true)
        cfg.setDiscoverItemHidden(DxConfig.PURIFY_DISCOVER_GAMES, true)
        cfg.setMeItemHidden(DxConfig.PURIFY_ME_CARDS, true)
        cfg.setMeItemHidden(DxConfig.PURIFY_ME_STATUS, true)

        assertTrue(cfg.hasAnyTabPurifyHidden())
        assertEquals(4, cfg.getTabPurifyHiddenCount())
        assertTrue(cfg.isDiscoverItemHidden(DxConfig.PURIFY_DISCOVER_CHANNELS))
        assertTrue(cfg.isDiscoverItemHidden(DxConfig.PURIFY_DISCOVER_GAMES))
        assertFalse(cfg.isDiscoverItemHidden(DxConfig.PURIFY_DISCOVER_MOMENTS))
        assertTrue(cfg.isMeItemHidden(DxConfig.PURIFY_ME_CARDS))
        assertTrue(cfg.isMeItemHidden(DxConfig.PURIFY_ME_STATUS))

        cfg.setHiddenMeItems(setOf(DxConfig.PURIFY_ME_STICKERS, "me_settings_invalid"))
        assertEquals(setOf(DxConfig.PURIFY_ME_STICKERS), cfg.getHiddenMeItems())

        cfg.setHiddenDiscoverItems(emptySet())
        cfg.setHiddenMeItems(emptySet())
        assertFalse(cfg.hasAnyTabPurifyHidden())
        assertEquals(0, cfg.getTabPurifyHiddenCount())
    }
}
