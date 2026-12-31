package com.example.dx.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DxCommandScoreTest {

    @Test
    fun exactAndPrefixMatchesOutrankScatteredMatches() {
        val exact = DxCommandScore.score("消息防撤回", "消息防撤回", listOf("fch", "anti_revoke"))
        val partial = DxCommandScore.score("消息防撤回", "防撤回", listOf("fch", "anti_revoke"))
        val pinyin = DxCommandScore.score("消息防撤回", "fch", listOf("fch", "anti_revoke"))
        val miss = DxCommandScore.score("消息防撤回", "课表", listOf("fch", "anti_revoke"))

        assertTrue("Exact match should outrank partial", exact > partial)
        assertTrue("Partial Chinese match should be > 1.0", partial > 1.0)
        assertTrue("Pinyin alias match should be > 0.5", pinyin > 0.5)
        assertEquals(0.0, miss, 1e-6)
    }

    @Test
    fun cmdkWordJumpScoresHigherThanMidWordJump() {
        val wordJump = DxCommandScore.score("anti_revoke", "ar")
        val charJump = DxCommandScore.score("xaxxxr", "ar")
        assertTrue("Word-boundary jump should beat scattered match", wordJump > charJump)
    }

    @Test
    fun emptyQueryMatchesEverything() {
        assertEquals(1.0, DxCommandScore.score("点线 UI", ""), 1e-6)
    }
}
