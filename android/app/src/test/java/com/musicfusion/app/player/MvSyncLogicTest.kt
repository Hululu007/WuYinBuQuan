package com.musicfusion.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix93：MV 没声音与动态背景双向切换纯逻辑。 */
class MvSyncLogicTest {

    @Test
    fun `未知音轨未知对齐按MV出声`() {
        assertEquals(
            MvAudioMode.MV_AUDIO,
            decideAudioTakeover(hasAudioTrack = null, alignConfidence = null),
        )
    }

    @Test
    fun `无歌曲可播只能MV出声`() {
        assertEquals(
            MvAudioMode.MV_AUDIO,
            decideAudioTakeover(
                hasAudioTrack = null, alignConfidence = 0.5,
                hasSongAudio = false,
            ),
        )
    }

    @Test
    fun `明确无音轨永不接管`() {
        assertEquals(
            MvAudioMode.SONG_AUDIO,
            decideAudioTakeover(
                hasAudioTrack = false, alignConfidence = 1.0,
                hasSongAudio = false,
            ),
        )
    }

    @Test
    fun `对齐已知偏低且有歌曲时歌曲出声`() {
        assertEquals(
            MvAudioMode.SONG_AUDIO,
            decideAudioTakeover(hasAudioTrack = true, alignConfidence = 0.5),
        )
    }

    @Test
    fun `动态背景回剧院恢复接管判定`() {
        var s = reduceMvState(MvState(), MvEvent.EnterMv("src"))
        s = reduceMvState(s, MvEvent.MvReady(MvAudioMode.MV_AUDIO))
        assertTrue(shouldPauseSongAudio(s))
        s = reduceMvState(s, MvEvent.ToggleBackground(MvAudioMode.SONG_AUDIO))
        assertEquals(MvMode.MV_BACKGROUND, s.mode)
        assertEquals(MvAudioMode.SONG_AUDIO, s.audioMode)
        assertFalse(shouldPauseSongAudio(s))
        s = reduceMvState(s, MvEvent.ToggleBackground())
        // fix94 背景回 MV详情（不再直回影院），接管判定恢复
        assertEquals(MvMode.MV_DETAIL, s.mode)
        assertEquals(MvAudioMode.MV_AUDIO, s.audioMode)
        assertTrue(shouldPauseSongAudio(s))
    }

    @Test
    fun `取链成功落MV详情影院只从详情进出`() {
        var s = reduceMvState(MvState(), MvEvent.EnterMv("src"))
        s = reduceMvState(s, MvEvent.MvReady(MvAudioMode.MV_AUDIO))
        assertEquals(MvMode.MV_DETAIL, s.mode)
        s = reduceMvState(s, MvEvent.ToggleTheatre)
        assertEquals(MvMode.MV_THEATRE, s.mode)
        s = reduceMvState(s, MvEvent.ToggleTheatre)
        assertEquals(MvMode.MV_DETAIL, s.mode)
        assertEquals(MvAudioMode.MV_AUDIO, s.audioMode)
    }

    @Test
    fun `无歌曲进背景保持MV出声`() {
        var s = reduceMvState(MvState(), MvEvent.EnterMv("src"))
        s = reduceMvState(s, MvEvent.MvReady(MvAudioMode.MV_AUDIO))
        s = reduceMvState(s, MvEvent.ToggleBackground(MvAudioMode.MV_AUDIO))
        assertEquals(MvMode.MV_BACKGROUND, s.mode)
        assertEquals(MvAudioMode.MV_AUDIO, s.audioMode)
        assertTrue(shouldPauseSongAudio(s))
    }
}
