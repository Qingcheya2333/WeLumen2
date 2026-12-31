package com.example.dx

import com.example.dx.feature.globalBg.WeChatRealDataProvider
import com.example.dx.feature.sns.SnsNoDeleteFeature
import com.example.dx.infra.ChatInputEffectsEngine
import com.example.dx.infra.ChatSwipeQuoteEngine
import com.example.dx.infra.ChatVisualEffectsEngine
import com.example.dx.infra.DxConfig
import com.example.dx.infra.InMemoryConfigStore
import com.example.dx.infra.PrivacyBlurEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class ChatInteractionEffectsTest {

    @Test
    fun `chat interaction config toggles default to true and persist cleanly`() {
        val cfg = DxConfig(InMemoryConfigStore())
        assertTrue(cfg.isSwipeQuoteEnabled())
        assertTrue(cfg.isInputPopAnimEnabled())
        assertTrue(cfg.isInputDeleteParticlesEnabled())

        cfg.setSwipeQuoteEnabled(false)
        cfg.setInputPopAnimEnabled(false)
        cfg.setInputDeleteParticlesEnabled(false)

        assertFalse(cfg.isSwipeQuoteEnabled())
        assertFalse(cfg.isInputPopAnimEnabled())
        assertFalse(cfg.isInputDeleteParticlesEnabled())

        val json = cfg.toJson()
        assertFalse(json.getBoolean("chatSwipeQuote"))
        assertFalse(json.getBoolean("chatInputPopAnim"))
        assertFalse(json.getBoolean("chatInputDeleteParticles"))
    }

    @Test
    fun `swipe quote rubber-band curve is monotonic and strictly bounded`() {
        val maxShift = 204f
        assertEquals(0f, ChatSwipeQuoteEngine.computeRubberBandShiftPx(0f, maxShift), 0.001f)
        assertEquals(0f, ChatSwipeQuoteEngine.computeRubberBandShiftPx(-25f, maxShift), 0.001f)

        val s1 = ChatSwipeQuoteEngine.computeRubberBandShiftPx(40f, maxShift)
        val s2 = ChatSwipeQuoteEngine.computeRubberBandShiftPx(120f, maxShift)
        val s3 = ChatSwipeQuoteEngine.computeRubberBandShiftPx(400f, maxShift)
        val s4 = ChatSwipeQuoteEngine.computeRubberBandShiftPx(2000f, maxShift)

        assertTrue("Expected strictly increasing rubber-band shift", s1 < s2 && s2 < s3 && s3 < s4)
        assertTrue("Shift must never exceed maxShift", s4 < maxShift)
    }

    @Test
    fun `swipe quote gesture discrimination rejects vertical scroll, right swipe, and edge back-swipe`() {
        val slop = 24f

        assertTrue(ChatSwipeQuoteEngine.isSwipeQuoteTriggerAngle(dx = -50f, dy = 10f, touchSlop = slop))
        assertTrue(ChatSwipeQuoteEngine.isSwipeQuoteTriggerAngle(dx = -60f, dy = -20f, touchSlop = slop))

        assertFalse(ChatSwipeQuoteEngine.isSwipeQuoteTriggerAngle(dx = -12f, dy = 0f, touchSlop = slop))
        assertFalse(ChatSwipeQuoteEngine.isSwipeQuoteTriggerAngle(dx = 60f, dy = 0f, touchSlop = slop))
        assertFalse(ChatSwipeQuoteEngine.isSwipeQuoteTriggerAngle(dx = -40f, dy = 45f, touchSlop = slop))

        assertTrue(ChatSwipeQuoteEngine.isInSystemEdgeZone(rawX = 20f, screenWidthPx = 1080, edgeExcludePx = 84f))
        assertTrue(ChatSwipeQuoteEngine.isInSystemEdgeZone(rawX = 1050f, screenWidthPx = 1080, edgeExcludePx = 84f))
        assertFalse(ChatSwipeQuoteEngine.isInSystemEdgeZone(rawX = 540f, screenWidthPx = 1080, edgeExcludePx = 84f))
    }

    @Test
    fun `swipe quote filters system tips and recognizes quote menu titles`() {
        assertTrue(ChatSwipeQuoteEngine.isQuotableMsgType(1))
        assertTrue(ChatSwipeQuoteEngine.isQuotableMsgType(3))
        assertTrue(ChatSwipeQuoteEngine.isQuotableMsgType(34))
        assertTrue(ChatSwipeQuoteEngine.isQuotableMsgType(49))
        assertFalse(ChatSwipeQuoteEngine.isQuotableMsgType(10000))
        assertFalse(ChatSwipeQuoteEngine.isQuotableMsgType(10002))
        assertFalse(ChatSwipeQuoteEngine.isQuotableMsgType(268445456))
        assertFalse(ChatSwipeQuoteEngine.isQuotableMsgType(0))

        assertTrue(ChatSwipeQuoteEngine.isQuoteMenuTitle("引用"))
        assertTrue(ChatSwipeQuoteEngine.isQuoteMenuTitle("Quote"))
        assertTrue(ChatSwipeQuoteEngine.isQuoteMenuTitle("Reply"))
        assertFalse(ChatSwipeQuoteEngine.isQuoteMenuTitle("转发"))
        assertFalse(ChatSwipeQuoteEngine.isQuoteMenuTitle("删除"))
    }

    @Test
    fun `input pop-in curve rises from below, overshoots gently, and settles cleanly`() {
        val start = ChatInputEffectsEngine.evalPopInCurve(0f)
        assertEquals(1.0f, start.offsetYNorm, 0.001f)
        assertEquals(0.0f, start.alpha, 0.001f)
        assertTrue("Start scale should be smaller than 1", start.scale < 0.85f)

        val peak = ChatInputEffectsEngine.evalPopInCurve(0.56f)
        assertTrue("Mid curve should overshoot above baseline (< -0.15), got ${peak.offsetYNorm}", peak.offsetYNorm < -0.15f)
        assertTrue("Mid curve should slightly overshoot scale (> 1.03), got ${peak.scale}", peak.scale > 1.03f)
        assertTrue("Alpha should be nearly opaque by bounce peak, got ${peak.alpha}", peak.alpha > 0.95f)

        val end = ChatInputEffectsEngine.evalPopInCurve(1.0f)
        assertEquals(0.0f, end.offsetYNorm, 0.001f)
        assertEquals(1.0f, end.scale, 0.001f)
        assertEquals(1.0f, end.alpha, 0.001f)
    }

    @Test
    fun `input diff bounds isolate newly typed IME characters cleanly`() {

        assertEquals(1 to 0, ChatInputEffectsEngine.computeDiffBounds("n", "ni"))

        assertEquals(0 to 0, ChatInputEffectsEngine.computeDiffBounds("nihao", "你好"))

        assertEquals(1 to 1, ChatInputEffectsEngine.computeDiffBounds("abc", "ac"))
    }

    @Test
    fun `delete micro-particles stay capped, translucent, compact, and vanish completely`() {
        val dp = 3.0f
        val list = ArrayList<ChatInputEffectsEngine.ShatterParticle>()

        for (i in 0 until 15) {
            ChatInputEffectsEngine.spawnDeleteParticles(
                targetList = list,
                centerX = 200f,
                centerY = 60f,
                charWidthPx = 42f,
                charHeightPx = 54f,
                dp = dp,
                primaryInkColor = 0xFF111111.toInt(),
                accentColor = 0xFF07C160.toInt(),
                seed = 100 + i * 37
            )
        }

        assertTrue(
            "Particle count ${list.size} exceeded cap ${ChatInputEffectsEngine.MAX_LIVE_PARTICLES}",
            list.size <= ChatInputEffectsEngine.MAX_LIVE_PARTICLES
        )
        for (p in list) {
            assertTrue("Peak alpha must stay translucent (<= 0.62), got ${p.maxAlpha}", p.maxAlpha <= 0.62f)
            assertTrue("Micro-particle radius must stay compact (<= 2.2dp), got ${p.radiusPx / dp}dp", p.radiusPx <= 2.2f * dp)
        }

        var maxDistDp = 0f
        repeat(26) {
            ChatInputEffectsEngine.stepParticles(list, 16f, dp)
            for (p in list) {
                val distDp = hypot((p.x - 200f).toDouble(), (p.y - 60f).toDouble()).toFloat() / dp
                if (distDp > maxDistDp) maxDistDp = distDp
            }
        }
        assertTrue("Particles must stay compact (< 28dp spread) so view is never obstructed, got ${maxDistDp}dp", maxDistDp < 28f)
        assertTrue("All delete particles must vanish cleanly after 416ms, remaining=${list.size}", list.isEmpty())
    }

    @Test
    fun `sns historical cache recovery config, sql escaping, and protobuf preview extraction work cleanly`() {
        val cfg = DxConfig(InMemoryConfigStore())
        assertTrue(cfg.isSnsCacheRecoverEnabled())
        cfg.setSnsCacheRecoverEnabled(false)
        assertFalse(cfg.isSnsCacheRecoverEnabled())
        assertFalse(cfg.toJson().getJSONObject("features").getJSONObject("sns_no_delete").getBoolean("cacheRecover"))

        assertEquals("wxid''_test", SnsNoDeleteFeature.escapeSqlLiteral("wxid'_test"))
        assertEquals("图文", SnsNoDeleteFeature.momentTypeLabel(1))
        assertEquals("纯文字", SnsNoDeleteFeature.momentTypeLabel(2))
        assertEquals("视频", SnsNoDeleteFeature.momentTypeLabel(15))

        val userBytes = "wxid_friend123".toByteArray(Charsets.UTF_8)
        val descBytes = "今天天气真不错".toByteArray(Charsets.UTF_8)
        val blob = byteArrayOf(
            ((2 shl 3) or 2).toByte(), userBytes.size.toByte(), *userBytes,
            ((5 shl 3) or 2).toByte(), descBytes.size.toByte(), *descBytes
        )
        val preview = SnsNoDeleteFeature.extractReadablePreviewFromContentBlob(blob, 1)
        assertEquals("[图文] 今天天气真不错", preview)

        val emptyPreview = SnsNoDeleteFeature.extractReadablePreviewFromContentBlob(null, 15)
        assertEquals("[视频]", emptyPreview)

        val sql = SnsNoDeleteFeature.buildRecoverFriendCacheSql(listOf(1001L, 1002L))
        assertTrue(sql != null && sql.contains("1001,1002") && sql.contains("sourceType | 2 | 8"))

        assertEquals("老妈", WeChatRealDataProvider.ContactDisplayInfo("wxid_1", "老妈", "春暖花开", "mom88").displayName)
        assertEquals("春暖花开", WeChatRealDataProvider.ContactDisplayInfo("wxid_1", "", "春暖花开", "mom88").displayName)
        assertEquals("mom88", WeChatRealDataProvider.ContactDisplayInfo("wxid_1", "", "", "mom88").displayName)
        assertEquals("wxid_1", WeChatRealDataProvider.ContactDisplayInfo("wxid_1", "", "", "").displayName)
    }

    @Test
    fun `v050 polish features (fly-up, double-tap, typing wave, voice equalizer, quote id 136) pass math checks`() {

        assertEquals(136, ChatSwipeQuoteEngine.DEFAULT_QUOTE_MENU_ID)

        val cfg = DxConfig(InMemoryConfigStore())
        assertTrue(cfg.isSendFlyUpEnabled())
        assertEquals(DxConfig.SEND_ANIM_POP_BOUNCE, cfg.getSendAnimStyle())
        cfg.setSendAnimStyle(DxConfig.SEND_ANIM_FLY_UP)
        assertEquals(DxConfig.SEND_ANIM_FLY_UP, cfg.getSendAnimStyle())
        assertTrue(cfg.isSendFlyUpEnabled())
        assertEquals(DxConfig.SEND_ANIM_FLY_UP, cfg.toJson().getString("chatSendAnimStyle"))
        cfg.setSendAnimStyle(DxConfig.SEND_ANIM_OFF)
        assertFalse(cfg.isSendFlyUpEnabled())
        cfg.setSendAnimStyle(DxConfig.SEND_ANIM_POP_BOUNCE)

        assertEquals(DxConfig.DOUBLE_TAP_PILL, cfg.getDoubleTapBubbleMode())
        assertTrue(cfg.isTypingWaveEnabled())
        assertTrue(cfg.isVoiceWaveEnabled())
        assertTrue(cfg.isWallpaperEdgeScrimEnabled())
        assertTrue(cfg.isWallpaperDepthBlurEnabled())
        assertEquals(DxConfig.DEFAULT_WALLPAPER_BLUR_LEVEL, cfg.getWallpaperBlurLevel())
        assertEquals(0f, DxConfig.wallpaperBlurRadiusDp(0), 0.001f)
        assertTrue(DxConfig.wallpaperBlurRadiusDp(12) in 0.7f..1.4f)
        assertTrue(DxConfig.wallpaperBlurRadiusDp(50) in 6.5f..8.0f)
        assertTrue(DxConfig.wallpaperBlurRadiusDp(100) in 23.5f..24.5f)
        cfg.setWallpaperBlurLevel(0)
        assertEquals(0, cfg.getWallpaperBlurLevel())
        assertFalse(cfg.isWallpaperDepthBlurEnabled())
        cfg.setWallpaperBlurLevel(65)
        assertEquals(65, cfg.getWallpaperBlurLevel())
        assertTrue(cfg.isWallpaperDepthBlurEnabled())
        assertEquals(65, cfg.toJson().getInt("wallpaperBlurLevel"))

        assertFalse(cfg.isPrivacyBlurEnabled())
        cfg.setPrivacyBlurEnabled(true)
        assertTrue(cfg.isPrivacyBlurEnabled())
        assertTrue(cfg.toJson().getBoolean("privacyBlur"))

        assertTrue(PrivacyBlurEngine.isTargetWeChatActivityName("com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"))
        assertTrue(PrivacyBlurEngine.isTargetWeChatActivityName("com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"))
        assertTrue(PrivacyBlurEngine.isTargetWeChatActivityName("com.tencent.mm.ui.chatting.gallery.ImageGalleryUI"))
        assertTrue(PrivacyBlurEngine.shouldBlurMediaView(widthPx = 600, heightPx = 800, dp = 3f, screenW = 1080, screenH = 2400, isMediaOrMoments = false))
        assertTrue(PrivacyBlurEngine.shouldBlurMediaView(widthPx = 1080, heightPx = 2400, dp = 3f, screenW = 1080, screenH = 2400, isMediaOrMoments = true))
        assertFalse(PrivacyBlurEngine.shouldBlurMediaView(widthPx = 1080, heightPx = 2400, dp = 3f, screenW = 1080, screenH = 2400, isMediaOrMoments = false))
        assertFalse(PrivacyBlurEngine.shouldBlurMediaView(widthPx = 30, heightPx = 30, dp = 3f, screenW = 1080, screenH = 2400, isMediaOrMoments = false))

        assertTrue(PrivacyBlurEngine.isPreservedNonPrivateBadgeText("3"))
        assertTrue(PrivacyBlurEngine.isPreservedNonPrivateBadgeText("99+"))
        assertTrue(PrivacyBlurEngine.isPreservedNonPrivateBadgeText("21:05"))
        assertTrue(PrivacyBlurEngine.isPreservedNonPrivateBadgeText("A"))
        assertTrue(PrivacyBlurEngine.isPreservedNonPrivateBadgeText("星标朋友"))
        assertFalse(PrivacyBlurEngine.isPreservedNonPrivateBadgeText("明天中午一起吃饭吗"))

        val f0 = ChatInputEffectsEngine.evalSendFlyUpCurve(0f)
        val fPeak = ChatInputEffectsEngine.evalSendFlyUpCurve(0.50f)
        val fDip = ChatInputEffectsEngine.evalSendFlyUpCurve(0.78f)
        val fEnd = ChatInputEffectsEngine.evalSendFlyUpCurve(1f)
        assertEquals(0f, f0.arcProgress, 0.001f)
        assertEquals(0f, f0.alpha, 0.001f)
        assertTrue("Expected spring overshoot > 1.15 at peak, got ${fPeak.arcProgress}", fPeak.arcProgress > 1.15f)
        assertTrue("Expected juicy scale pop > 1.10 at peak, got ${fPeak.scale}", fPeak.scale > 1.10f)
        assertTrue("Expected rebound dip < 0.96, got ${fDip.arcProgress}", fDip.arcProgress < 0.96f)
        assertEquals(1f, fEnd.arcProgress, 0.001f)
        assertEquals(0f, fEnd.alpha, 0.001f)

        val b0 = ChatSwipeQuoteEngine.evalOutgoingBubbleBounce(0f)
        val bPeak = ChatSwipeQuoteEngine.evalOutgoingBubbleBounce(0.48f)
        val bDip = ChatSwipeQuoteEngine.evalOutgoingBubbleBounce(0.76f)
        val bEnd = ChatSwipeQuoteEngine.evalOutgoingBubbleBounce(1f)
        assertEquals(1f, b0.offsetYNorm, 0.001f)
        assertEquals(0f, b0.alpha, 0.001f)
        assertTrue("Expected bubble upward bounce < -0.18, got ${bPeak.offsetYNorm}", bPeak.offsetYNorm < -0.18f)
        assertTrue("Expected bubble rebound dip > 0.03, got ${bDip.offsetYNorm}", bDip.offsetYNorm > 0.03f)
        assertEquals(0f, bEnd.offsetYNorm, 0.001f)
        assertEquals(1f, bEnd.scale, 0.001f)
        assertEquals(1f, bEnd.alpha, 0.001f)

        assertTrue(ChatSwipeQuoteEngine.isDoubleTapCandidate(1000L, 1180L, 300f, 500f, 310f, 505f))
        assertFalse(ChatSwipeQuoteEngine.isDoubleTapCandidate(1000L, 1500L, 300f, 500f, 305f, 505f))
        assertFalse(ChatSwipeQuoteEngine.isDoubleTapCandidate(1000L, 1150L, 300f, 500f, 500f, 500f))

        assertTrue(ChatVisualEffectsEngine.isTypingIndicatorText("对方正在输入..."))
        assertTrue(ChatVisualEffectsEngine.isTypingIndicatorText("Typing..."))
        assertFalse(ChatVisualEffectsEngine.isTypingIndicatorText("张三"))
        val (off0, alpha0) = ChatVisualEffectsEngine.evalTypingDotWave(250L, 0)
        assertTrue(off0 in -1f..1f && alpha0 in 0.38f..1f)

        val bars = ChatVisualEffectsEngine.evalVoiceEqualizerBars(1234L, 7)
        assertEquals(7, bars.size)
        for (h in bars) {
            assertTrue("Expected bar height in [0.16..1.0], got $h", h in 0.16f..1.0f)
        }
    }
}
