package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix90 提示自动消失口径：3s 显示 + 600ms 淡出，进行中不消失。 */
class TransientNoticeTest {
    @Test
    fun noticeTimingAndTransientRule() {
        assertEquals(3_000L, NOTICE_DELAY_MS)
        assertEquals(600, NOTICE_FADE_MS)
        assertTrue(isTransientNotice(
            "这个 MV 没取到播放地址，可能插件不支持 MV 取链"))
        assertTrue(isTransientNotice("下载失败：HTTP 404"))
        assertFalse(isTransientNotice("正在取链：但求疼，请稍候"))
        assertFalse(isTransientNotice("正在导入插件…"))
    }
}
