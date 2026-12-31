package com.musicfusion.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix254：模式返回三入口 + 错歌时长/标题校验。 */
class ModeReturnLogicTest {

    @Test
    fun `K歌返回按来源分流`() {
        assertEquals(
            ModeReturnLogic.KaraokeReturnTarget.MV_DETAIL,
            ModeReturnLogic.karaokeReturnTarget(
                returnToMv = true, hasCurrentTrack = true))
        assertEquals(
            ModeReturnLogic.KaraokeReturnTarget.MV_DETAIL,
            ModeReturnLogic.karaokeReturnTarget(
                returnToMv = true, hasCurrentTrack = false))
        assertEquals(
            ModeReturnLogic.KaraokeReturnTarget.MUSIC_DETAIL,
            ModeReturnLogic.karaokeReturnTarget(
                returnToMv = false, hasCurrentTrack = true))
        assertEquals(
            ModeReturnLogic.KaraokeReturnTarget.DISCOVER,
            ModeReturnLogic.karaokeReturnTarget(
                returnToMv = false, hasCurrentTrack = false))
    }

    @Test
    fun `返回路线逐级弹栈发现MV听歌`() {
        // 发现→MV详情→切听歌：压 MV，返回回 MV，再返回空栈回发现
        var stack = ModeReturnLogic.pushRoute(emptyList(), "MV")
        var (target, rest) = ModeReturnLogic.popRoute(stack)
        assertEquals(ModeReturnLogic.Route.MV, target)
        assertEquals(emptyList<String>(), rest)
        val (none, _) = ModeReturnLogic.popRoute(rest)
        assertEquals(null, none)
        // 听歌详情→切MV→切听歌→切MV：逐级回听歌/MV/听歌
        stack = ModeReturnLogic.pushRoute(emptyList(), "MUSIC")
        stack = ModeReturnLogic.pushRoute(stack, "MV")
        stack = ModeReturnLogic.pushRoute(stack, "MUSIC")
        val targets = mutableListOf<ModeReturnLogic.Route?>()
        var cur = stack
        repeat(3) {
            val (t, r) = ModeReturnLogic.popRoute(cur)
            targets += t; cur = r
        }
        assertEquals(
            listOf(
                ModeReturnLogic.Route.MUSIC,
                ModeReturnLogic.Route.MV,
                ModeReturnLogic.Route.MUSIC),
            targets)
        // 连续同面不重复压栈、非法路线不入栈、栈深封顶
        assertEquals(
            listOf("MV"),
            ModeReturnLogic.pushRoute(listOf("MV"), "MV"))
        assertEquals(
            listOf("MV"),
            ModeReturnLogic.pushRoute(listOf("MV"), "KARAOKE"))
        var deep = emptyList<String>()
        repeat(20) { i ->
            deep = ModeReturnLogic.pushRoute(
                deep, if (i % 2 == 0) "MV" else "MUSIC")
        }
        assertEquals(8, deep.size)
    }

    @Test
    fun `保留MV同歌名才恢复切新歌不串`() {
        assertTrue(ModeReturnLogic.canRestoreRetainedMv(
            "平安夜", "平安夜"))
        assertTrue(ModeReturnLogic.canRestoreRetainedMv(
            "平安夜 MV", "平安夜"))
        // fix254 小修 Live 后缀双向同歌恢复
        assertTrue(ModeReturnLogic.canRestoreRetainedMv(
            "相依为命 (Live)", "相依为命"))
        assertTrue(ModeReturnLogic.canRestoreRetainedMv(
            "相依为命", "相依为命（Live版）"))
        assertTrue(ModeReturnLogic.canRestoreRetainedMv(
            "相依为命 [Live]", "相依为命 现场版"))
        assertFalse(ModeReturnLogic.canRestoreRetainedMv(
            "平安夜", "告别"))
        assertFalse(ModeReturnLogic.canRestoreRetainedMv(null, "告别"))
        assertFalse(ModeReturnLogic.canRestoreRetainedMv("平安夜", ""))
    }

    @Test
    fun `错歌实际时长差过大拒绝未知不误杀`() {
        assertTrue(ArtistMatchLogic.isWrongTrackDuration(
            193_000L, 240_000L))
        assertFalse(ArtistMatchLogic.isWrongTrackDuration(
            193_000L, 195_000L))
        assertFalse(ArtistMatchLogic.isWrongTrackDuration(
            null, 240_000L))
        assertFalse(ArtistMatchLogic.isWrongTrackDuration(
            193_000L, 0L))
        assertFalse(ArtistMatchLogic.isWrongTrackDuration(
            193_000L, -1L))
    }

    @Test
    fun `补源标题不一致拒绝`() {
        assertTrue(ArtistMatchLogic.titleMatches("平安夜", "平安夜"))
        assertTrue(ArtistMatchLogic.titleMatches("平安夜", null))
        assertFalse(ArtistMatchLogic.titleMatches("平安夜", "圣诞快乐"))
    }

    @Test
    fun `伴奏版候选拒绝原曲带标记不误杀`() {
        // fix255 换源酷狗只有伴奏：标题/专辑带标记拒绝
        assertTrue(ArtistMatchLogic.isAccompanimentOnly(
            "平安夜", null, "平安夜（伴奏）", null))
        assertTrue(ArtistMatchLogic.isAccompanimentOnly(
            "平安夜", "专辑", "平安夜", "伴奏专辑"))
        assertTrue(ArtistMatchLogic.isAccompanimentOnly(
            "平安夜", null, "平安夜 Instrumental", null))
        assertFalse(ArtistMatchLogic.isAccompanimentOnly(
            "平安夜", null, "平安夜", "圣诞专辑"))
        // 用户就点伴奏版：原曲带标记不误杀
        assertFalse(ArtistMatchLogic.isAccompanimentOnly(
            "平安夜（伴奏）", null, "平安夜（伴奏）", null))
    }
}
