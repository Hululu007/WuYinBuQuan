package com.musicfusion.app.player

import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import org.junit.Assert.assertEquals
import org.junit.Test

/** fix100：本地来源优先于在线取链（真机《小熊》本地点播走在线）。 */
class SourcePriorityTest {

    private fun badge(kind: BadgeKind, label: String) =
        SourceBadgeUi(kind = kind, label = label, locator = label)

    @Test
    fun localFirstOverOnlineAndNas() {
        val sorted = SourcePriority.sorted(
            listOf(
                badge(BadgeKind.ONLINE, "在线音乐"),
                badge(BadgeKind.NAS_FILE, "NAS"),
                badge(BadgeKind.LOCAL_FILE, "本地音乐"),
            ),
        )
        assertEquals(
            listOf(BadgeKind.LOCAL_FILE, BadgeKind.NAS_FILE, BadgeKind.ONLINE),
            sorted.map { it.kind },
        )
    }

    @Test
    fun sameKindKeepsOriginalOrder() {
        val sorted = SourcePriority.sorted(
            listOf(
                badge(BadgeKind.ONLINE, "网易云音乐"),
                badge(BadgeKind.LOCAL_FILE, "本地音乐"),
                badge(BadgeKind.ONLINE, "QQ音乐"),
            ),
        )
        assertEquals(
            listOf("本地音乐", "网易云音乐", "QQ音乐"),
            sorted.map { it.label },
        )
    }

    @Test
    fun prioritizeTrackPutsLocalFirst() {
        val track = MergedTrackUi(
            title = "小熊", artists = listOf("金志文"),
            sources = listOf(
                badge(BadgeKind.ONLINE, "在线音乐"),
                badge(BadgeKind.LOCAL_FILE, "本地音乐 · FLAC"),
            ),
        )
        assertEquals(
            BadgeKind.LOCAL_FILE,
            SourcePriority.prioritize(track).sources.first().kind,
        )
    }

    @Test
    fun loadingLabelByKind() {
        assertEquals(
            "正在打开本地文件…",
            SourcePriority.loadingLabel(badge(BadgeKind.LOCAL_FILE, "本地音乐")),
        )
        assertEquals(
            "正在取链播放…",
            SourcePriority.loadingLabel(badge(BadgeKind.ONLINE, "在线音乐")),
        )
        assertEquals("正在取链播放…", SourcePriority.loadingLabel(null))
    }

    @Test
    fun localLabelUsesFormatThenQuality() {
        assertEquals("本地音乐 · FLAC", SourcePriority.localLabel("flac", "high"))
        assertEquals("本地音乐 · 高品质 FLAC", SourcePriority.localLabel(null, "high"))
        assertEquals("本地音乐", SourcePriority.localLabel(null, null))
        assertEquals("本地音乐", SourcePriority.localLabel("", "unknown"))
    }
}
