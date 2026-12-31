package com.musicfusion.app.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * fix261小修 I1：歌词动态背景真独立——双开关各管一面，
 * 当前面决定 MV 背景状态机启停，不依赖另一面开关。
 */
class DynamicBackgroundLogicTest {

    @Test
    fun `详情关歌词开在歌词面能播`() {
        assertTrue(DynamicBackgroundLogic.desired(
            detailEnabled = false, lyricEnabled = true,
            lyricSurfaceActive = true))
        assertEquals(
            DynamicBackgroundLogic.Action.START,
            DynamicBackgroundLogic.action(
                MvMode.AUDIO, desired = true))
        assertEquals(
            DynamicBackgroundLogic.Action.START,
            DynamicBackgroundLogic.action(
                MvMode.MV_DETAIL, desired = true))
    }

    @Test
    fun `歌词关在歌词面停背景不后台续播`() {
        // 详情开着进歌词面、歌词关：期望不播，背景态停
        assertFalse(DynamicBackgroundLogic.desired(
            detailEnabled = true, lyricEnabled = false,
            lyricSurfaceActive = true))
        assertEquals(
            DynamicBackgroundLogic.Action.STOP,
            DynamicBackgroundLogic.action(
                MvMode.MV_BACKGROUND, desired = false))
    }

    @Test
    fun `回详情面只看详情开关`() {
        // 歌词开详情关：回详情停掉歌词带来的背景
        assertFalse(DynamicBackgroundLogic.desired(
            detailEnabled = false, lyricEnabled = true,
            lyricSurfaceActive = false))
        // 详情开歌词关：回详情恢复背景
        assertTrue(DynamicBackgroundLogic.desired(
            detailEnabled = true, lyricEnabled = false,
            lyricSurfaceActive = false))
        assertEquals(
            DynamicBackgroundLogic.Action.START,
            DynamicBackgroundLogic.action(
                MvMode.AUDIO, desired = true))
    }

    @Test
    fun `期望与状态一致时不动状态机`() {
        assertEquals(
            DynamicBackgroundLogic.Action.NONE,
            DynamicBackgroundLogic.action(
                MvMode.MV_BACKGROUND, desired = true))
        assertEquals(
            DynamicBackgroundLogic.Action.NONE,
            DynamicBackgroundLogic.action(
                MvMode.AUDIO, desired = false))
        // 加载中不动，落详情后按期望再判定
        assertEquals(
            DynamicBackgroundLogic.Action.NONE,
            DynamicBackgroundLogic.action(
                MvMode.MV_LOADING, desired = true))
        assertEquals(
            DynamicBackgroundLogic.Action.NONE,
            DynamicBackgroundLogic.action(
                MvMode.MV_LOADING, desired = false))
        // MV详情/影院是用户显式在看，不因开关关被停掉
        assertEquals(
            DynamicBackgroundLogic.Action.NONE,
            DynamicBackgroundLogic.action(
                MvMode.MV_DETAIL, desired = false))
        assertEquals(
            DynamicBackgroundLogic.Action.NONE,
            DynamicBackgroundLogic.action(
                MvMode.MV_THEATRE, desired = false))
        assertEquals(
            DynamicBackgroundLogic.Action.START,
            DynamicBackgroundLogic.action(
                MvMode.MV_THEATRE, desired = true))
    }
}
