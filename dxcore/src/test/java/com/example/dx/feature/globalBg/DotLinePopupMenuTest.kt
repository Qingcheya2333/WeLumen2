package com.example.dx.feature.globalBg

import com.example.dx.ui.DotLineGlyph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DotLinePopupMenuTest {

    @Test
    fun classifiesConversationLongPressMenu() {
        val labels = listOf("标为已读", "置顶该聊天", "不显示该聊天", "删除该聊天")
        assertEquals(
            DotLinePopupMenuEngine.PopupMenuKind.CONVERSATION_CONTEXT,
            DotLinePopupMenuEngine.classifyMenuLabels(labels, hasIcons = false)
        )
    }

    @Test
    fun classifiesChatMessageLongPressMenu() {
        val labels = listOf("复制", "转发", "收藏", "删除", "多选", "引用", "提醒", "连续朗读", "翻译", "搜一搜")
        assertEquals(
            DotLinePopupMenuEngine.PopupMenuKind.CHAT_MESSAGE_CONTEXT,
            DotLinePopupMenuEngine.classifyMenuLabels(labels, hasIcons = true)
        )
    }

    @Test
    fun ignoresMomentsLikeCommentPopup() {
        val labels = listOf("赞", "评论")
        assertEquals(
            DotLinePopupMenuEngine.PopupMenuKind.NONE,
            DotLinePopupMenuEngine.classifyMenuLabels(labels, hasIcons = true)
        )
    }

    @Test
    fun mapsAllChatMessageAndConversationIconsCorrectly() {
        val expected = mapOf(
            "复制" to (DotLineGlyph.COPY to false),
            "转发" to (DotLineGlyph.FORWARD to false),
            "收藏" to (DotLineGlyph.FAVORITE to false),
            "删除" to (DotLineGlyph.DELETE to true),
            "多选" to (DotLineGlyph.MULTI_SELECT to false),
            "引用" to (DotLineGlyph.QUOTE to false),
            "提醒" to (DotLineGlyph.BELL to false),
            "连续朗读" to (DotLineGlyph.READ_ALOUD to false),
            "翻译" to (DotLineGlyph.TRANSLATE to false),
            "搜一搜" to (DotLineGlyph.SEARCH_WEB to false),
            "撤回" to (DotLineGlyph.RECALL to false),
            "标为已读" to (DotLineGlyph.MARK_READ to false),
            "置顶该聊天" to (DotLineGlyph.PIN to false),
            "不显示该聊天" to (DotLineGlyph.EYE_CLOSED to false),
            "删除该聊天" to (DotLineGlyph.DELETE to true)
        )
        for ((label, want) in expected) {
            val spec = DotLinePopupMenuEngine.resolveActionIcon(label)
            assertEquals("glyph for $label", want.first, spec.glyph)
            assertEquals("danger for $label", want.second, spec.isDanger)
        }
    }

    @Test
    fun excludesCollectAndLqtActivitiesFromGlobalBg() {
        assertTrue(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.plugin.collect.ui.WalletCollectQrCodeUI"))
        assertTrue(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.plugin.collect.ui.CollectMainUI"))
        assertTrue(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.plugin.collect.ui.CollectHKMainUI"))
        assertTrue(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.plugin.wallet.balance.ui.lqt.WalletLqtDetailUI"))
        assertTrue(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.plugin.wallet.balance.ui.lqt.WalletLqtSaveFetchUI"))
        assertTrue(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.kinda.framework.widget.base.UIPageFragmentActivity", "page=lqt_detail"))
        assertTrue(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.framework.app.UIPageFragmentActivity"))
        assertFalse(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.ui.LauncherUI"))
        assertFalse(GlobalBgFeature.isSecurePayActivityDescriptor("com.tencent.mm.plugin.mall.ui.MallIndexUIv2"))
    }
}
