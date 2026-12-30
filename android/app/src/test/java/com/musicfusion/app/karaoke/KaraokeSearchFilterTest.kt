package com.musicfusion.app.karaoke

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix258 K歌点歌相关性过滤（真机：搜造物全是猫耳FM有声）。 */
class KaraokeSearchFilterTest {
    @Test fun fmPluginRejected() {
        assertTrue(KaraokeSearchFilter.isNonSongPlugin("猫耳FM"))
        assertTrue(KaraokeSearchFilter.isNonSongPlugin("番茄畅听·有声书"))
        assertTrue(
            KaraokeSearchFilter.isNonSongPlugin(
                "某插件", listOf("podcast")))
        assertFalse(KaraokeSearchFilter.isNonSongPlugin("网易云音乐"))
        assertFalse(KaraokeSearchFilter.isNonSongPlugin("汽水音乐"))
    }

    @Test fun longAudioAndEpisodeRejected() {
        // 心源造物第一期 30:19 / 第二期 37:27 类结果
        assertFalse(
            KaraokeSearchFilter.accepts(
                "造物", "猫耳FM", emptyList(),
                "心源造物 第一期", listOf("某主播"),
                30L * 60 * 1000 + 19_000))
        assertFalse(
            KaraokeSearchFilter.accepts(
                "造物", "网易云音乐", emptyList(),
                "心源造物 第二期", listOf("某主播"),
                37L * 60 * 1000))
        assertTrue(
            KaraokeSearchFilter.hasNonSongTitleMarker("造物 第3集"))
    }

    @Test fun relevanceRequiresTitleOrArtistMatch() {
        assertTrue(
            KaraokeSearchFilter.accepts(
                "造物", "网易云音乐", emptyList(),
                "造物", listOf("希林娜依高"), 238_000))
        assertTrue(
            KaraokeSearchFilter.accepts(
                "周深", "QQ音乐", emptyList(),
                "造物", listOf("周深"), 313_000))
        assertFalse(
            KaraokeSearchFilter.accepts(
                "造物", "网易云音乐", emptyList(),
                "无关歌曲", listOf("某歌手"), 200_000))
    }

    @Test fun exactTitleScoresHighest() {
        val exact = KaraokeSearchFilter.relevanceScore(
            "造物", "造物", listOf("周深"))
        val contains = KaraokeSearchFilter.relevanceScore(
            "造物", "造物者", listOf("周深"))
        val artist = KaraokeSearchFilter.relevanceScore(
            "造物", "某歌", listOf("造物乐队"))
        assertTrue(exact > contains)
        assertTrue(contains > artist)
        assertEquals(
            -1,
            KaraokeSearchFilter.relevanceScore(
                "造物 周深", "造物", listOf("希林娜依高")))
    }
}
