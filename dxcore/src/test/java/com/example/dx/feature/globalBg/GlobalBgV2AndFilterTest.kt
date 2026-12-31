package com.example.dx.feature.globalBg

import com.example.dx.infra.DxConfig
import com.example.dx.infra.DxHostBaseSdk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GlobalBgV2AndFilterTest {

    @After
    fun tearDown() {
        DxHostBaseSdk.resetAllForTesting()
    }

    @Test
    fun blurDownsamplePreservesTallAspectRatio() {

        val (swLow, shLow, scaleLow) = GlobalBgFeature.computeBlurDownsampleSpec(1080, 2400, 20)
        val srcRatio = 1080f / 2400f
        assertEquals(srcRatio, swLow.toFloat() / shLow.toFloat(), 0.005f)
        assertEquals(1280, shLow)
        assertTrue(scaleLow > 0.5f && scaleLow < 0.6f)

        val (swHigh, shHigh, scaleHigh) = GlobalBgFeature.computeBlurDownsampleSpec(1080, 2400, 50)
        assertEquals(srcRatio, swHigh.toFloat() / shHigh.toFloat(), 0.005f)
        assertEquals(720, shHigh)
        assertTrue(abs(scaleHigh - 0.30f) < 0.005f)
    }

    @Test
    fun conversationFilterClassifiesAllFiveTabsAccurately() {
        val groupRow = ConversationFilterClassifier.ConversationRowMeta(
            username = "123456789@chatroom",
            title = "周末爬山群"
        )
        val imGroupRow = ConversationFilterClassifier.ConversationRowMeta(
            username = "998877@im.chatroom",
            title = "企业项目群"
        )
        val friendRow = ConversationFilterClassifier.ConversationRowMeta(
            username = "wxid_alice123",
            title = "Alice",
            unreadCount = 3
        )
        val fileHelperRow = ConversationFilterClassifier.ConversationRowMeta(
            username = "filehelper",
            title = "文件传输助手"
        )
        val officialGhRow = ConversationFilterClassifier.ConversationRowMeta(
            username = "gh_abcdef123456",
            title = "科技早报",
            unreadMuteCount = 2
        )
        val officialFolderRow = ConversationFilterClassifier.ConversationRowMeta(
            username = "officialaccounts",
            title = "订阅号消息"
        )
        val titleOnlyOfficial = ConversationFilterClassifier.ConversationRowMeta(
            username = null,
            title = "服务号",
            hasVisualUnreadBadge = true
        )

        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_GROUP, groupRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_GROUP, imGroupRow))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_GROUP, friendRow))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_GROUP, officialGhRow))

        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_FRIEND, friendRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_FRIEND, fileHelperRow))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_FRIEND, groupRow))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_FRIEND, officialGhRow))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_FRIEND, officialFolderRow))

        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_OFFICIAL, officialGhRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_OFFICIAL, officialFolderRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_OFFICIAL, titleOnlyOfficial))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_OFFICIAL, fileHelperRow))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_OFFICIAL, friendRow))

        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_UNREAD, friendRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_UNREAD, officialGhRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_UNREAD, titleOnlyOfficial))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_UNREAD, groupRow))
        assertFalse(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_UNREAD, fileHelperRow))

        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_ALL, groupRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_ALL, friendRow))
        assertTrue(ConversationFilterClassifier.matchesFilter(DxConfig.HOME_FILTER_ALL, officialFolderRow))
    }

    @Test
    fun dockThreeTabWidthScaleAndOrbAspectRatioStayCapped() {
        assertEquals(1.0f, FloatingGoogleNavBarView.tabCountWidthScale(4), 0.001f)
        assertEquals(0.86f, FloatingGoogleNavBarView.tabCountWidthScale(3), 0.001f)
        assertEquals(0.68f, FloatingGoogleNavBarView.tabCountWidthScale(2), 0.001f)
        assertEquals(0.42f, FloatingGoogleNavBarView.tabCountWidthScale(1), 0.001f)

        val dp = 3f
        val orbH = 48f * dp
        val wideSlotW = 140f * dp
        val orbW = FloatingGoogleNavBarView.computeBaseOrbWidth(wideSlotW, orbH, dp)
        assertTrue("Expected aspect <= 1.48, got ${orbW / orbH}", orbW / orbH <= FloatingGoogleNavBarView.MAX_ORB_ASPECT_RATIO + 0.001f)
    }

    @Test
    fun materialMonetPaletteAppliesSemanticColorOverrides() {
        DxHostBaseSdk.setSemanticColorOverrides(
            darkOverrides = mapOf(
                "surface_canvas" to 0xFF050607.toInt(),
                "accent_primary" to 0xFF00CCFF.toInt()
            ),
            lightOverrides = mapOf(
                "surface_canvas" to 0xFF102030.toInt(),
                "surface_top_bar" to 0xFF112233.toInt(),
                "surface_card" to 0xFF223344.toInt(),
                "surface_capsule" to 0xFF334455.toInt(),
                "surface_dock" to 0xFF445566.toInt(),
                "hairline_stroke" to 0xFF556677.toInt(),
                "text_primary" to 0xFFFAFAFA.toInt(),
                "text_secondary" to 0xFFCCCCCC.toInt(),
                "fab_bg" to 0xFF00AA55.toInt(),
                "accent_primary" to 0xFFFF5500.toInt()
            )
        )

        val lightSig = MaterialMonetPalette.semanticColorSignature(isDark = false)
        val darkSig = MaterialMonetPalette.semanticColorSignature(isDark = true)
        assertTrue(lightSig != darkSig)
        assertEquals(0xFF102030.toInt(), DxHostBaseSdk.resolveSemanticColor("surface_canvas", isDark = false))
        assertEquals(0xFF050607.toInt(), DxHostBaseSdk.resolveSemanticColor("surface_canvas", isDark = true))
    }

    @Test
    fun filterBarScrollOffsetTracksListScrollAndHidesCleanly() {
        val dp = 3f
        val bannerBottom = 380f
        val filterReserve = 150

        val atRest = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = 0,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp
        )
        assertEquals(0, atRest.scrollPx)
        assertEquals(bannerBottom + 2f * dp, atRest.translationY, 0.01f)
        assertEquals(1f, atRest.alpha, 0.001f)
        assertTrue(atRest.visibleAndInteractive)
        assertEquals(bannerBottom.toInt() + filterReserve, atRest.dynamicClearanceBottomPx)

        val overscroll = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = 48,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp
        )
        assertEquals(0, overscroll.scrollPx)
        assertEquals(1f, overscroll.alpha, 0.001f)
        assertTrue(overscroll.visibleAndInteractive)

        val halfway = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = -75,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp
        )
        assertEquals(75, halfway.scrollPx)
        assertEquals(bannerBottom + 2f * dp - 75f, halfway.translationY, 0.01f)
        assertTrue("Expected partial fade alpha in (0, 1), got ${halfway.alpha}", halfway.alpha > 0.1f && halfway.alpha < 0.9f)
        assertTrue(halfway.visibleAndInteractive)
        assertEquals(bannerBottom.toInt() + 75, halfway.dynamicClearanceBottomPx)

        val scrolledPast = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = -160,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp
        )
        assertEquals(0f, scrolledPast.alpha, 0.001f)
        assertFalse(scrolledPast.visibleAndInteractive)
        assertEquals(bannerBottom.toInt(), scrolledPast.dynamicClearanceBottomPx)

        val deepScroll = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 3,
            firstChildTop = -12,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp
        )
        assertEquals(0f, deepScroll.alpha, 0.001f)
        assertFalse(deepScroll.visibleAndInteractive)
        assertEquals(bannerBottom.toInt(), deepScroll.dynamicClearanceBottomPx)
    }

    @Test
    fun adapterFilterIndexRemapsCompactlyWithZeroGapsAndCountsUnread() {
        val items = listOf(
            ConversationFilterClassifier.ConversationRowMeta(
                username = "wxid_alice",
                title = "Alice",
                unreadCount = 2
            ),
            ConversationFilterClassifier.ConversationRowMeta(
                username = null,
                title = "14个置顶聊天",
                unreadCount = 0
            ),
            ConversationFilterClassifier.ConversationRowMeta(
                username = "1001@chatroom",
                title = "烤鸭三群",
                unreadMuteCount = 5
            ),
            ConversationFilterClassifier.ConversationRowMeta(
                username = "gh_tech_daily",
                title = "科技日报",
                unreadCount = 0
            ),
            ConversationFilterClassifier.ConversationRowMeta(
                username = "2002@im.chatroom",
                title = "项目开发群",
                unreadCount = 0
            ),
            ConversationFilterClassifier.ConversationRowMeta(
                username = "filehelper",
                title = "文件传输助手",
                unreadCount = 1
            )
        )

        val (allIdx, allUnread) = GlobalBgHomeChromeEngine.buildFilteredAdapterIndices(DxConfig.HOME_FILTER_ALL, items)
        assertEquals(listOf(0, 1, 2, 3, 4, 5), allIdx.toList())
        assertEquals(3, allUnread)

        val (groupIdx, groupUnread) = GlobalBgHomeChromeEngine.buildFilteredAdapterIndices(DxConfig.HOME_FILTER_GROUP, items)
        assertEquals(listOf(2, 4), groupIdx.toList())
        assertEquals(3, groupUnread)

        val (friendIdx, _) = GlobalBgHomeChromeEngine.buildFilteredAdapterIndices(DxConfig.HOME_FILTER_FRIEND, items)
        assertEquals(listOf(0, 5), friendIdx.toList())

        val (officialIdx, _) = GlobalBgHomeChromeEngine.buildFilteredAdapterIndices(DxConfig.HOME_FILTER_OFFICIAL, items)
        assertEquals(listOf(3), officialIdx.toList())

        val (unreadIdx, _) = GlobalBgHomeChromeEngine.buildFilteredAdapterIndices(DxConfig.HOME_FILTER_UNREAD, items)
        assertEquals(listOf(0, 2, 5), unreadIdx.toList())
    }

    @Test
    fun foldedPinnedChatsBannerMatchDetectsCompactHeadersWithoutFalsePositives() {
        assertTrue(
            GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerMatch(
                "android.widget.LinearLayout",
                listOf("14个置顶聊天")
            )
        )
        assertTrue(
            GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerMatch(
                "android.widget.RelativeLayout",
                listOf("收起置顶")
            )
        )
        assertTrue(
            GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerMatch(
                "android.widget.LinearLayout",
                listOf("折叠的置顶聊天")
            )
        )
        assertTrue(
            GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerMatch(
                "com.tencent.mm.ui.conversation.FoldedTopSessionBannerView",
                emptyList()
            )
        )
        assertTrue(
            GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerMatch(
                "com.tencent.mm.ui.conversation.PlacedTopHeaderRow",
                emptyList()
            )
        )

        assertFalse(
            GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerMatch(
                "com.tencent.mm.ui.conversation.ConversationFolderItemView",
                listOf("14个置顶聊天")
            )
        )
        assertFalse(
            GlobalBgHomeChromeEngine.isFoldedPinnedChatsBannerMatch(
                "android.widget.LinearLayout",
                listOf("龙记烤鸭华宇三群", "[图片]")
            )
        )
    }

    @Test
    fun filterBarScrollHandlesWeChatTaskBarContainerHeaderZeroAtRestAndScroll() {
        val dp = 3.5f
        val bannerBottom = 502f
        val filterReserve = 160
        val restBottom = 337

        val atRest = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = -2398,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp,
            isTaskBarHeader0 = true,
            taskBarBottom = restBottom,
            taskBarRestBottom = restBottom
        )
        assertEquals(0, atRest.scrollPx)
        assertEquals(1f, atRest.alpha, 0.001f)
        assertTrue(atRest.visibleAndInteractive)
        assertEquals(bannerBottom.toInt() + filterReserve, atRest.dynamicClearanceBottomPx)

        val midScroll = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = -2478,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp,
            isTaskBarHeader0 = true,
            taskBarBottom = restBottom - 80,
            taskBarRestBottom = restBottom
        )
        assertEquals(80, midScroll.scrollPx)
        assertEquals(bannerBottom + 2f * dp - 80f, midScroll.translationY, 0.01f)
        assertTrue(midScroll.alpha in 0.1f..0.9f)
        assertTrue(midScroll.visibleAndInteractive)

        val hidden = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = -2578,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp,
            isTaskBarHeader0 = true,
            taskBarBottom = restBottom - 180,
            taskBarRestBottom = restBottom
        )
        assertEquals(180, hidden.scrollPx)
        assertEquals(0f, hidden.alpha, 0.001f)
        assertFalse(hidden.visibleAndInteractive)

        val pullDown = GlobalBgHomeChromeEngine.computeFilterBarScrollOffset(
            firstVisiblePosition = 0,
            firstChildTop = -2198,
            listPaddingTop = 0,
            bannerBottomPx = bannerBottom,
            filterReservePx = filterReserve,
            dp = dp,
            isTaskBarHeader0 = true,
            taskBarBottom = restBottom + 200,
            taskBarRestBottom = restBottom
        )
        assertEquals(0, pullDown.scrollPx)
        assertEquals(0f, pullDown.alpha, 0.001f)
        assertFalse(pullDown.visibleAndInteractive)
    }
}
