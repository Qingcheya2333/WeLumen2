package com.example.dx.ui.components

import kotlin.math.pow

object DxCommandScore {
    private const val SCORE_CONTINUE_MATCH = 1.0
    private const val SCORE_SPACE_WORD_JUMP = 0.9
    private const val SCORE_NON_SPACE_WORD_JUMP = 0.8
    private const val SCORE_CHARACTER_JUMP = 0.17
    private const val SCORE_TRANSPOSITION = 0.1
    private const val PENALTY_SKIPPED = 0.999
    private const val PENALTY_CASE_MISMATCH = 0.9999
    private const val PENALTY_NOT_COMPLETE = 0.99

    private fun isGapChar(c: Char): Boolean =
        c == '\\' || c == '/' || c == '_' || c == '+' || c == '.' || c == '#' ||
            c == '"' || c == '@' || c == '[' || c == '(' || c == '{' || c == '&' ||
            c == '·' || c == '、' || c == '（'

    private fun isSpaceChar(c: Char): Boolean = c.isWhitespace() || c == '-'

    private fun countMatching(s: String, start: Int, endExclusive: Int, predicate: (Char) -> Boolean): Int {
        var count = 0
        for (i in start until endExclusive.coerceAtMost(s.length)) {
            if (predicate(s[i])) count++
        }
        return count
    }

    private fun formatInput(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            sb.append(if (isSpaceChar(ch)) ' ' else ch.lowercaseChar())
        }
        return sb.toString()
    }

    fun score(target: String, query: String, aliases: List<String> = emptyList()): Double {
        val q = query.trim()
        if (q.isEmpty()) return 1.0
        val combined = if (aliases.isEmpty()) target else "$target ${aliases.joinToString(" ")}"
        val lowerCombined = formatInput(combined)
        val lowerQuery = formatInput(q)
        val memo = HashMap<Long, Double>(64)
        var base = scoreInner(combined, q, lowerCombined, lowerQuery, 0, 0, memo)

        val lowerTarget = formatInput(target)
        if (lowerTarget == lowerQuery) {
            base = maxOf(base, 1.5)
        } else if (lowerTarget.contains(lowerQuery)) {
            base = maxOf(base, 1.15)
        }
        return base
    }

    private fun scoreInner(
        string: String,
        abbreviation: String,
        lowerString: String,
        lowerAbbreviation: String,
        stringIndex: Int,
        abbreviationIndex: Int,
        memo: HashMap<Long, Double>
    ): Double {
        if (abbreviationIndex == abbreviation.length) {
            return if (stringIndex == string.length) SCORE_CONTINUE_MATCH else PENALTY_NOT_COMPLETE
        }
        val key = (stringIndex.toLong() shl 32) or (abbreviationIndex.toLong() and 0xFFFFFFFFL)
        memo[key]?.let { return it }

        val abChar = lowerAbbreviation[abbreviationIndex]
        var index = lowerString.indexOf(abChar, stringIndex)
        var highScore = 0.0

        while (index >= 0) {
            var sc = scoreInner(
                string, abbreviation, lowerString, lowerAbbreviation,
                index + 1, abbreviationIndex + 1, memo
            )
            if (sc > highScore) {
                when {
                    index == stringIndex -> sc *= SCORE_CONTINUE_MATCH
                    isGapChar(string[index - 1]) -> {
                        sc *= SCORE_NON_SPACE_WORD_JUMP
                        if (stringIndex > 0) {
                            val gaps = countMatching(string, stringIndex, index - 1, ::isGapChar)
                            if (gaps > 0) sc *= PENALTY_SKIPPED.pow(gaps)
                        }
                    }
                    isSpaceChar(string[index - 1]) -> {
                        sc *= SCORE_SPACE_WORD_JUMP
                        if (stringIndex > 0) {
                            val spaces = countMatching(string, stringIndex, index - 1, ::isSpaceChar)
                            if (spaces > 0) sc *= PENALTY_SKIPPED.pow(spaces)
                        }
                    }
                    else -> {
                        sc *= SCORE_CHARACTER_JUMP
                        if (stringIndex > 0) {
                            sc *= PENALTY_SKIPPED.pow(index - stringIndex)
                        }
                    }
                }
                if (string[index] != abbreviation[abbreviationIndex]) {
                    sc *= PENALTY_CASE_MISMATCH
                }
            }

            val nextAbIdx = abbreviationIndex + 1
            if (nextAbIdx < lowerAbbreviation.length && index > 0) {
                val prevStrChar = lowerString[index - 1]
                val nextAbChar = lowerAbbreviation[nextAbIdx]
                if ((sc < SCORE_TRANSPOSITION && prevStrChar == nextAbChar) ||
                    (nextAbChar == abChar && prevStrChar != abChar)
                ) {
                    val transposed = scoreInner(
                        string, abbreviation, lowerString, lowerAbbreviation,
                        index + 1, abbreviationIndex + 2, memo
                    )
                    if (transposed * SCORE_TRANSPOSITION > sc) {
                        sc = transposed * SCORE_TRANSPOSITION
                    }
                }
            }

            if (sc > highScore) highScore = sc
            index = lowerString.indexOf(abChar, index + 1)
        }

        memo[key] = highScore
        return highScore
    }
}
