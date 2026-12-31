package com.example.dx.feature.globalBg

import com.example.dx.infra.DxConfig
import com.example.dx.infra.InMemoryConfigStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherAndCashflowTest {

    @Test
    fun detectsSevereAndAdvisoryAbnormalWeatherFromPublicMetrics() {

        assertNull(
            WeChatRealDataProvider.detectAbnormalWeatherAlert(
                curTempC = 18, todayMinC = 12, todayMaxC = 22,
                curCode = 1, curWindKmh = 10, maxGust12hKmh = 18,
                curPrecipMm = 0.0, maxPrecipProb12h = 10
            )
        )

        val thunder = WeChatRealDataProvider.detectAbnormalWeatherAlert(
            curTempC = 26, todayMinC = 20, todayMaxC = 30,
            curCode = 96, curWindKmh = 25, maxGust12hKmh = 45,
            curPrecipMm = 4.0, maxPrecipProb12h = 85
        )
        assertNotNull(thunder)
        assertEquals(2, thunder!!.severity)
        assertTrue(thunder.title.contains("雷暴"))

        val gale = WeChatRealDataProvider.detectAbnormalWeatherAlert(
            curTempC = 15, todayMinC = 10, todayMaxC = 19,
            curCode = 2, curWindKmh = 28, maxGust12hKmh = 62,
            curPrecipMm = 0.0, maxPrecipProb12h = 10
        )
        assertNotNull(gale)
        assertEquals(2, gale!!.severity)
        assertTrue(gale.title.contains("大风"))

        val drop = WeChatRealDataProvider.detectAbnormalWeatherAlert(
            curTempC = 14, todayMinC = 3, todayMaxC = 15,
            curCode = 3, curWindKmh = 15, maxGust12hKmh = 25,
            curPrecipMm = 0.0, maxPrecipProb12h = 20,
            next12hCodes = listOf(3, 3),
            next12hTemps = listOf(14, 10, 6, 3)
        )
        assertNotNull(drop)
        assertEquals(1, drop!!.severity)
        assertTrue(drop.title.contains("降温"))

        val typhoon = WeChatRealDataProvider.detectAbnormalWeatherAlert(
            curTempC = 24, todayMinC = 22, todayMaxC = 27,
            curCode = 65, curWindKmh = 68, maxGust12hKmh = 98,
            curPrecipMm = 18.0, maxPrecipProb12h = 95
        )
        assertNotNull(typhoon)
        assertEquals(3, typhoon!!.severity)
        assertTrue(typhoon.isExtreme)
    }

    @Test
    fun weatherAlertCooldownEnforces3HoursExceptExtremeDisasters() {
        val t0 = 1_700_000_000_000L
        val gale = WeChatRealDataProvider.WeatherAlert("大风蓝色预警", "阵风60km/h", severity = 2, isExtreme = false)
        val quake = WeChatRealDataProvider.WeatherAlert("地震紧急预警", "周边M6.2地震", severity = 3, isExtreme = true)

        assertTrue(WeChatRealDataProvider.shouldTriggerWeatherBannerAlert(gale, lastShownMs = 0L, lastAlertKey = "", nowMs = t0))

        assertFalse(
            WeChatRealDataProvider.shouldTriggerWeatherBannerAlert(
                gale, lastShownMs = t0, lastAlertKey = "2:大风蓝色预警", nowMs = t0 + 60L * 60L * 1000L
            )
        )

        assertTrue(
            WeChatRealDataProvider.shouldTriggerWeatherBannerAlert(
                gale, lastShownMs = t0, lastAlertKey = "2:大风蓝色预警", nowMs = t0 + 3L * 60L * 60L * 1000L
            )
        )

        assertTrue(
            WeChatRealDataProvider.shouldTriggerWeatherBannerAlert(
                quake, lastShownMs = t0, lastAlertKey = "2:大风蓝色预警", nowMs = t0 + 60_000L
            )
        )
    }

    @Test
    fun bannerMarqueeScrollsExactlyTwoPassesThenReturnsToWeather() {
        val state = HomeMonetBannerView.AlertMarqueeState(maxPasses = 2)
        val alert = WeChatRealDataProvider.WeatherAlert("大风预警", "阵风7级注意安全", severity = 2, isTest = true)

        assertTrue(state.startIfNew(alert, seq = 10L))
        assertTrue(state.active)
        assertEquals(0, state.passesCompleted)

        assertFalse(state.startIfNew(alert, seq = 10L, force = false))

        assertTrue(state.advance(dtSec = 5.5f, speedPxPerSec = 100f, viewportW = 200f, textW = 300f))
        assertTrue(state.active)
        assertEquals(1, state.passesCompleted)
        assertEquals(0f, state.offsetPx, 0.01f)

        assertFalse(state.advance(dtSec = 5.5f, speedPxPerSec = 100f, viewportW = 200f, textW = 300f))
        assertFalse(state.active)
        assertEquals(2, state.passesCompleted)

        assertTrue(state.startIfNew(alert, seq = 10L, force = true))
        assertTrue(state.active)
        assertEquals(0, state.passesCompleted)
    }

    @Test
    fun parsesWeChatPayNoticesAndTransfersCorrectly() {
        val payOut = WeChatRealDataProvider.parseWeChatPayMessageAmount(
            talker = "gh_3dfda90e39d6",
            msgType = 318767153,
            isSend = 0,
            content = "<msg><title>微信支付凭证</title><des>付款金额 ¥28.50 商户：咖啡店</des></msg>"
        )
        assertEquals(false to 28.5, payOut)

        val payIn = WeChatRealDataProvider.parseWeChatPayMessageAmount(
            talker = "gh_3dfda90e39d6",
            msgType = 318767153,
            isSend = 0,
            content = "<msg><title>收款到账通知</title><des>收款金额 ￥150.00</des></msg>"
        )
        assertEquals(true to 150.0, payIn)

        val transferSent = WeChatRealDataProvider.parseWeChatPayMessageAmount(
            talker = "wxid_friend",
            msgType = 419430449,
            isSend = 1,
            content = "<msg><wcpayinfo><paysubtype>1</paysubtype><feedesc>￥66.00</feedesc></wcpayinfo></msg>"
        )
        assertEquals(false to 66.0, transferSent)

        val transferReceipt = WeChatRealDataProvider.parseWeChatPayMessageAmount(
            talker = "wxid_friend",
            msgType = 419430449,
            isSend = 0,
            content = "<msg><wcpayinfo><paysubtype>3</paysubtype><feedesc>￥66.00</feedesc></wcpayinfo></msg>"
        )
        assertNull(transferReceipt)
    }

    @Test
    fun persistsMinusOneCardModeAndWeatherAlertPreference() {
        val cfg = DxConfig(InMemoryConfigStore())
        assertEquals(DxConfig.MINUS_ONE_CARD_WEATHER, cfg.getMinusOneCardMode())
        assertTrue(cfg.isBannerWeatherAlertEnabled())

        cfg.setMinusOneCardMode(DxConfig.MINUS_ONE_CARD_CASHFLOW)
        cfg.setBannerWeatherAlertEnabled(false)
        assertEquals(DxConfig.MINUS_ONE_CARD_CASHFLOW, cfg.getMinusOneCardMode())
        assertFalse(cfg.isBannerWeatherAlertEnabled())
    }

    @Test
    fun computesSmartYAxisNodeLabelsForCashflowChart() {
        val s1 = MinusOneFlipCardView.computeNiceYAxisTicks(7.5)
        assertEquals("5", s1.midLabel)
        assertEquals("10", s1.topLabel)

        val s2 = MinusOneFlipCardView.computeNiceYAxisTicks(16.0)
        assertEquals("10", s2.midLabel)
        assertEquals("20", s2.topLabel)

        val s3 = MinusOneFlipCardView.computeNiceYAxisTicks(76.72)
        assertEquals("50", s3.midLabel)
        assertEquals("100", s3.topLabel)

        val s4 = MinusOneFlipCardView.computeNiceYAxisTicks(860.0)
        assertEquals("500", s4.midLabel)
        assertEquals("1k", s4.topLabel)
    }

    @Test
    fun persistsMinusOneEditableCardOrderAndHiddenCards() {
        val cfg = DxConfig(InMemoryConfigStore())
        assertEquals(DxConfig.MINUS_ONE_DEFAULT_ORDER, cfg.getMinusOneCardOrder())
        assertTrue(cfg.getMinusOneHiddenCards().isEmpty())

        val customOrder = listOf(
            DxConfig.M1_CARD_WALLET,
            DxConfig.M1_CARD_FLIP,
            DxConfig.M1_CARD_UTILITY_GRID,
            DxConfig.M1_CARD_QUICK_RAIL,
            DxConfig.M1_CARD_MOMENTS_DX
        )
        cfg.setMinusOneCardOrder(customOrder)
        cfg.setMinusOneHiddenCards(setOf(DxConfig.M1_CARD_QUICK_RAIL))
        assertEquals(customOrder, cfg.getMinusOneCardOrder())
        assertEquals(setOf(DxConfig.M1_CARD_QUICK_RAIL), cfg.getMinusOneHiddenCards())

        cfg.resetMinusOneLayout()
        assertEquals(DxConfig.MINUS_ONE_DEFAULT_ORDER, cfg.getMinusOneCardOrder())
        assertTrue(cfg.getMinusOneHiddenCards().isEmpty())
    }
}
