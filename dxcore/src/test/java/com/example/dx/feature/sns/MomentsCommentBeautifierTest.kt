package com.example.dx.feature.sns

import com.example.dx.feature.sns.MomentsCommentBeautifier.CommentRowRole
import com.example.dx.feature.sns.MomentsCommentBeautifier.CommentThreadItem
import com.example.dx.feature.sns.MomentsCommentBeautifier.GroupedCommentEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MomentsCommentBeautifierTest {

    @Test
    fun standaloneComment_addsActiveSendSymbolAndNewline() {
        val (formatted, isReply) = MomentsCommentBeautifier.formatPlainPreview(
            rawText = "苦：想做机械龙爪但是我还要挠痒痒..",
            isAuthor = true,
            spanBounds = listOf(0 to 1)
        )!!
        assertFalse(isReply)
        assertEquals("苦 •作者 ↩\n想做机械龙爪但是我还要挠痒痒..", formatted)
    }

    @Test
    fun standaloneComment_nonAuthor_halfWidthColonWithSpace() {
        val (formatted, isReply) = MomentsCommentBeautifier.formatPlainPreview(
            rawText = "怜琼#5717（纯洁版: 到底有多烂啊",
            isAuthor = false,
            spanBounds = listOf(0 to 11)
        )!!
        assertFalse(isReply)
        assertEquals("怜琼#5717（纯洁版 ↩\n到底有多烂啊", formatted)
    }

    @Test
    fun standaloneComment_bodyContainingReplyWord_staysStandalone() {
        val (formatted, isReply) = MomentsCommentBeautifier.formatPlainPreview(
            rawText = "张三：我明天回复你消息",
            isAuthor = false,
            spanBounds = listOf(0 to 2)
        )!!
        assertFalse(isReply)
        assertEquals("张三 ↩\n我明天回复你消息", formatted)
    }

    @Test
    fun standaloneComment_nicknameContainingColonAndReplyWord_usesSpanBounds() {
        val raw = "回复:达人：哈哈"
        val (formatted, isReply) = MomentsCommentBeautifier.formatPlainPreview(
            rawText = raw,
            isAuthor = false,
            spanBounds = listOf(0 to 5)
        )!!
        assertFalse(isReply)
        assertEquals("回复:达人 ↩\n哈哈", formatted)
    }

    @Test
    fun replyComment_replacesReplyWordWithArrowAndAddsPrefix() {
        val raw = "苦回复J2: 决定下周末去做。！"
        val (formatted, isReply) = MomentsCommentBeautifier.formatPlainPreview(
            rawText = raw,
            isAuthor = true,
            spanBounds = listOf(0 to 1, 3 to 5)
        )!!
        assertTrue(isReply)
        assertEquals("╰ 苦 › J2\u2002 决定下周末去做。！", formatted)
    }

    @Test
    fun replyComment_plainTextFallback_handlesChineseTraditionalAndEnglish() {
        val (cn, r1) = MomentsCommentBeautifier.formatPlainPreview("J2 回复 苦：你做什么款...")!!
        assertTrue(r1)
        assertEquals("╰ J2 › 苦\u2002 你做什么款...", cn)

        val (tw, r2) = MomentsCommentBeautifier.formatPlainPreview("小王回覆小李：好的")!!
        assertTrue(r2)
        assertEquals("╰ 小王 › 小李\u2002 好的", tw)

        val (en, r3) = MomentsCommentBeautifier.formatPlainPreview("Alice replied to Bob: Nice!")!!
        assertTrue(r3)
        assertEquals("╰ Alice › Bob\u2002 Nice!", en)
    }

    @Test
    fun emptyBodyComment_omitsTrailingNewlineOrSpaces() {
        val (standalone, r1) = MomentsCommentBeautifier.formatPlainPreview("苦：", isAuthor = false, spanBounds = listOf(0 to 1))!!
        assertFalse(r1)
        assertEquals("苦 ↩", standalone)

        val (reply, r2) = MomentsCommentBeautifier.formatPlainPreview("苦回复J2:", spanBounds = listOf(0 to 1, 3 to 5))!!
        assertTrue(r2)
        assertEquals("╰ 苦 › J2", reply)
    }

    @Test
    fun nonCommentLineWithoutColon_returnsNull() {
        assertNull(MomentsCommentBeautifier.parseCommentHeader("查看更多评论"))
        assertNotNull(MomentsCommentBeautifier.parseCommentHeader("A: ok"))
    }

    @Test
    fun groupCommentsIntoThreads_attachesInterleavedRepliesToTrueParentCard() {

        val items = listOf(
            CommentThreadItem(0, false, "仓鼠", "", commentId = 101),
            CommentThreadItem(1, false, "怜琼", "", commentId = 102),
            CommentThreadItem(2, false, "仓鼠", "", commentId = 103),
            CommentThreadItem(3, true, "🍎🥚", "仓鼠", commentId = 104, replyCommentId = 103),
            CommentThreadItem(4, true, "🍎🥚", "怜琼", commentId = 105, replyCommentId = 102)
        )
        val grouped = MomentsCommentBeautifier.groupCommentsIntoThreads(items)
        assertEquals(
            listOf(
                GroupedCommentEntry(0, CommentRowRole.SINGLE),
                GroupedCommentEntry(1, CommentRowRole.TOP),
                GroupedCommentEntry(4, CommentRowRole.BOTTOM),
                GroupedCommentEntry(2, CommentRowRole.TOP),
                GroupedCommentEntry(3, CommentRowRole.BOTTOM)
            ),
            grouped
        )

        val reindexed = grouped.mapIndexed { newIdx, e -> items[e.originalIndex].copy(originalIndex = newIdx) }
        val secondPass = MomentsCommentBeautifier.groupCommentsIntoThreads(reindexed)
        assertEquals(grouped.map { it.role }, secondPass.map { it.role })
        assertEquals((0 until reindexed.size).toList(), secondPass.map { it.originalIndex })
    }

    @Test
    fun groupCommentsIntoThreads_disambiguatesSameAuthorUsingReplyCommentId() {

        val items = listOf(
            CommentThreadItem(0, false, "仓鼠", "", commentId = 101),
            CommentThreadItem(1, false, "怜琼", "", commentId = 102),
            CommentThreadItem(2, false, "仓鼠", "", commentId = 103),
            CommentThreadItem(3, true, "🍎🥚", "仓鼠", commentId = 104, replyCommentId = 101)
        )
        val grouped = MomentsCommentBeautifier.groupCommentsIntoThreads(items)
        assertEquals(
            listOf(
                GroupedCommentEntry(0, CommentRowRole.TOP),
                GroupedCommentEntry(3, CommentRowRole.BOTTOM),
                GroupedCommentEntry(1, CommentRowRole.SINGLE),
                GroupedCommentEntry(2, CommentRowRole.SINGLE)
            ),
            grouped
        )
    }

    @Test
    fun groupCommentsIntoThreads_orphanReplyDoesNotMisAttachToUnrelatedCard() {
        val items = listOf(
            CommentThreadItem(0, false, "Alice", ""),
            CommentThreadItem(1, true, "Bob", "Charlie"),
            CommentThreadItem(2, true, "Charlie", "Bob")
        )
        val grouped = MomentsCommentBeautifier.groupCommentsIntoThreads(items)
        assertEquals(
            listOf(
                GroupedCommentEntry(0, CommentRowRole.SINGLE),
                GroupedCommentEntry(1, CommentRowRole.TOP),
                GroupedCommentEntry(2, CommentRowRole.BOTTOM)
            ),
            grouped
        )
    }

    @Test
    fun threadRowRoles_groupsStandaloneCardsAndChainedRepliesCorrectly() {
        assertEquals(emptyList<CommentRowRole>(), MomentsCommentBeautifier.computeThreadRowRoles(emptyList()))
        assertEquals(
            listOf(CommentRowRole.SINGLE),
            MomentsCommentBeautifier.computeThreadRowRoles(listOf(false))
        )
        assertEquals(
            listOf(
                CommentRowRole.SINGLE,
                CommentRowRole.TOP,
                CommentRowRole.MIDDLE,
                CommentRowRole.MIDDLE,
                CommentRowRole.BOTTOM,
                CommentRowRole.SINGLE
            ),
            MomentsCommentBeautifier.computeThreadRowRoles(listOf(false, false, true, true, true, false))
        )
    }
}
