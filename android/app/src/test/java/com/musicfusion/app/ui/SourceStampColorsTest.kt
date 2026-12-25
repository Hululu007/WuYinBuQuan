package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix101 印戳官方主色映射与标题避让预留。 */
class SourceStampColorsTest {
    @Test fun officialBrandColors() {
        assertEquals(SourceStampColors.NETEASE_RED,
            SourceStampColors.argbFor("网易云音乐"))
        assertEquals(SourceStampColors.QQ_YELLOW,
            SourceStampColors.argbFor("QQ音乐"))
        assertEquals(SourceStampColors.QISHUI_GREEN,
            SourceStampColors.argbFor("汽水音乐"))
        assertEquals(SourceStampColors.YINYUETAI_LIME,
            SourceStampColors.argbFor("音悦台"))
        assertEquals(SourceStampColors.KUGOU_BLUE,
            SourceStampColors.argbFor("酷狗音乐"))
        assertEquals(SourceStampColors.KUWO_ORANGE,
            SourceStampColors.argbFor("酷我音乐"))
        assertEquals(SourceStampColors.MIGU_PINK,
            SourceStampColors.argbFor("咪咕音乐"))
        assertEquals(SourceStampColors.BILIBILI_PURPLE,
            SourceStampColors.argbFor("B站"))
    }

    @Test fun miguAndBilibiliDistinct() {
        assertNotEquals(SourceStampColors.argbFor("咪咕音乐"),
            SourceStampColors.argbFor("哔哩哔哩"))
    }

    @Test fun localNasOnlineAndMultiSource() {
        assertEquals(SourceStampColors.LOCAL_TEAL,
            SourceStampColors.argbFor("本地音乐"))
        assertEquals(SourceStampColors.NAS_INDIGO,
            SourceStampColors.argbFor("NAS曲库"))
        assertEquals(SourceStampColors.NAS_INDIGO,
            SourceStampColors.argbFor("五音不全服务器"))
        assertEquals(SourceStampColors.ONLINE_GREY,
            SourceStampColors.argbFor("在线音乐"))
        // 多来源拼接取首个定色
        assertEquals(SourceStampColors.NETEASE_RED,
            SourceStampColors.argbFor("网易云音乐·QQ音乐"))
    }

    @Test fun unknownPluginStableColor() {
        val a = SourceStampColors.argbFor("某插件")
        assertEquals(a, SourceStampColors.argbFor("某插件"))
        assertNotEquals(SourceStampColors.ONLINE_GREY, a)
    }

    @Test fun reserveScalesAndCaps() {
        assertEquals(0, SourceStampColors.reserveDp(""))
        assertTrue(SourceStampColors.reserveDp("网易云音乐") >
            SourceStampColors.reserveDp("QQ音乐"))
        assertEquals(132,
            SourceStampColors.reserveDp("网易云音乐·QQ音乐·酷狗音乐"))
    }

    @Test fun longNameStampNotClipped() {
        // fix109 长名截断+缩字+旋转上内缩补足
        assertEquals(12, SourceStampColors
            .displayLabel("拾光·酷我音乐（夏·立夏）").length)
        assertEquals(10, SourceStampColors
            .fontSp("拾光·酷我音乐（夏·立夏）"))
        assertEquals(12, SourceStampColors.fontSp("网易云音乐"))
        assertTrue(SourceStampColors
            .topInsetDp("拾光·酷我音乐（夏·立夏）") > 30)
        assertTrue(SourceStampColors.topInsetDp("B站") < 20)
    }
}
