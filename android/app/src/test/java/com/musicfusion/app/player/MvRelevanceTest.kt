package com.musicfusion.app.player

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix98 MV 候选相关性打分单测（真机：小熊/金志文候选不相关）。 */
class MvRelevanceTest {

    @Test
    fun exactTitleAndArtistIsExact() {
        assertEquals(
            MvMatchKind.EXACT,
            classifyMvMatch("小熊", listOf("金志文"), "小熊", listOf("金志文")),
        )
    }

    @Test
    fun sameTitleDifferentArtistIsTitleOnly() {
        // 真机截图：小熊 / 桶桶Barrel Barrel
        assertEquals(
            MvMatchKind.TITLE_ONLY,
            classifyMvMatch(
                "小熊", listOf("金志文"), "小熊", listOf("桶桶Barrel Barrel")),
        )
    }

    @Test
    fun sameArtistDifferentTitleIsArtistOnly() {
        // 真机截图：失眠 / 金志文、人世间 (Live版) / 金志文
        assertEquals(
            MvMatchKind.ARTIST_ONLY,
            classifyMvMatch("小熊", listOf("金志文"), "失眠", listOf("金志文")),
        )
        assertEquals(
            MvMatchKind.ARTIST_ONLY,
            classifyMvMatch(
                "小熊", listOf("金志文"), "人世间 (Live版)", listOf("金志文")),
        )
    }

    @Test
    fun bracketAndSuffixNormalization() {
        assertEquals(
            MvMatchKind.EXACT,
            classifyMvMatch(
                "小熊", listOf("金志文"), "小熊 (官方MV)", listOf("金志文")),
        )
        assertEquals(
            MvMatchKind.EXACT,
            classifyMvMatch(
                "Hello", listOf("Adele"), "hello 【Official MV】",
                listOf("adele")),
        )
        assertEquals(
            MvMatchKind.EXACT,
            classifyMvMatch(
                "小熊", listOf("金志文"), "小 熊 MV", listOf("金志文")),
        )
    }

    @Test
    fun missingCandidateArtistNeverExact() {
        assertEquals(
            MvMatchKind.TITLE_ONLY,
            classifyMvMatch("小熊", listOf("金志文"), "小熊", emptyList()),
        )
        assertEquals(
            MvMatchKind.NONE,
            classifyMvMatch("小熊", listOf("金志文"), "别的歌", emptyList()),
        )
    }

    @Test
    fun multiArtistIntersectMatches() {
        assertEquals(
            MvMatchKind.EXACT,
            classifyMvMatch(
                "合唱歌", listOf("甲", "乙"), "合唱歌", listOf("乙", "丙")),
        )
    }

    @Test
    fun scoreOrdering() {
        assertEquals(
            listOf(100, 60, 40, 0),
            MvMatchKind.entries.map { it.score },
        )
    }
}
