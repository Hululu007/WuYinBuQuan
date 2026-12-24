package com.musicfusion.app.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * fix86 车载音频路由纯逻辑单测（CI 必跑 testDebugUnitTest）：
 * 车载类别判定只认车载音响/免提，普通耳机/音箱/未知不触发；
 * 连接自动播放、断开自动暂停、音频焦点管理三组决策全覆盖。
 */
class CarAudioLogicTest {

    @Test
    fun onlyCarClassesAreCar() {
        // BluetoothClass.Device 字面量（与平台常量核对）
        assertTrue(CarAudioLogic.isCarBluetoothClass(0x0420)) // CAR_AUDIO
        assertTrue(CarAudioLogic.isCarBluetoothClass(0x0408)) // HANDSFREE
        assertFalse(CarAudioLogic.isCarBluetoothClass(0x0404)) // WEARABLE_HEADSET 耳塞
        assertFalse(CarAudioLogic.isCarBluetoothClass(0x0418)) // HEADPHONES 头戴耳机
        assertFalse(CarAudioLogic.isCarBluetoothClass(0x0414)) // LOUDSPEAKER 音箱
        assertFalse(CarAudioLogic.isCarBluetoothClass(0x041C)) // PORTABLE_AUDIO
        assertFalse(CarAudioLogic.isCarBluetoothClass(0x0400)) // UNCATEGORIZED 未知
        assertFalse(CarAudioLogic.isCarBluetoothClass(0))
    }

    @Test
    fun autoPlayOnlyWithCurrentUnfinishedPausedTrack() {
        fun decide(
            enabled: Boolean = true,
            hasCurrentMedia: Boolean = true,
            ended: Boolean = false,
            alreadyPlayWhenReady: Boolean = false,
            switchingTrack: Boolean = false,
        ) = CarAudioLogic.shouldAutoPlayOnCarConnected(
            enabled, hasCurrentMedia, ended,
            alreadyPlayWhenReady, switchingTrack,
        )
        assertTrue(decide())
        assertFalse(decide(enabled = false)) // 开关关不自动播
        assertFalse(decide(hasCurrentMedia = false)) // 无队列不凭空起播
        assertFalse(decide(ended = true)) // 已播完不重播
        assertFalse(decide(alreadyPlayWhenReady = true)) // 已在播不重复动作
        assertFalse(decide(switchingTrack = true)) // 取链中自会起播
    }

    @Test
    fun autoPauseOnlyWhilePlayingOrBuffering() {
        fun decide(
            enabled: Boolean = true,
            playWhenReady: Boolean = true,
            hasCurrentMedia: Boolean = true,
            ended: Boolean = false,
        ) = CarAudioLogic.shouldAutoPauseOnCarDisconnected(
            enabled, playWhenReady, hasCurrentMedia, ended,
        )
        assertTrue(decide())
        assertFalse(decide(enabled = false)) // 开关关不干预
        assertFalse(decide(playWhenReady = false)) // 本来暂停不记自动暂停
        assertFalse(decide(hasCurrentMedia = false))
        assertFalse(decide(ended = true))
    }

    @Test
    fun duckFocusManagedOnlyForMediaRoute() {
        assertTrue(
            CarAudioLogic.shouldHandleAudioFocus(
                duckEnabled = true, phoneMusicRouteHeld = false))
        assertFalse(
            CarAudioLogic.shouldHandleAudioFocus(
                duckEnabled = false, phoneMusicRouteHeld = false))
        // 通话通道路由持有时由路由器管焦点，播放器不双管
        assertFalse(
            CarAudioLogic.shouldHandleAudioFocus(
                duckEnabled = true, phoneMusicRouteHeld = true))
    }
}
