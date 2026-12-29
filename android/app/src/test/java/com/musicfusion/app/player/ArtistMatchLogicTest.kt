package com.musicfusion.app.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix243：换源歌手严格校验（错歌手宁可跳歌不播错）。 */
class ArtistMatchLogicTest {

    @Test
    fun `同歌手通过多出featuring也通过`() {
        assertTrue(ArtistMatchLogic.strictMatch(
            listOf("姚晓棠"), listOf("姚晓棠")))
        assertTrue(ArtistMatchLogic.strictMatch(
            listOf("姚晓棠"), listOf("姚晓棠", "嘉宾")))
        assertTrue(ArtistMatchLogic.strictMatch(
            listOf("A/B"), listOf("A", "B")))
    }

    @Test
    fun `同名不同歌手拒绝`() {
        assertFalse(ArtistMatchLogic.strictMatch(
            listOf("姚晓棠"), listOf("某男歌手")))
        assertFalse(ArtistMatchLogic.strictMatch(
            listOf("A", "B"), listOf("A")))
        assertFalse(ArtistMatchLogic.strictMatch(
            listOf("姚晓棠"), emptyList()))
    }

    @Test
    fun `时长差过大拒绝原歌手为空退时长判定`() {
        assertFalse(ArtistMatchLogic.strictMatch(
            listOf("姚晓棠"), listOf("姚晓棠"),
            240_000L, 180_000L))
        assertTrue(ArtistMatchLogic.strictMatch(
            emptyList(), listOf("某歌手"), 240_000L, 238_000L))
        assertFalse(ArtistMatchLogic.strictMatch(
            emptyList(), listOf("某歌手")))
    }
}
