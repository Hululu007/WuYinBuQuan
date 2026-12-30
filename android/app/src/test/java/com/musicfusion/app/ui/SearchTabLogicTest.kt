package com.musicfusion.app.ui

import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * fix248 搜索五页签纯逻辑：专辑/作者按来源聚合不合并、
 * 歌单标题匹配、能力明示不造假。
 */
class SearchTabLogicTest {

    private fun track(
        title: String,
        artist: String,
        album: String?,
        label: String,
        kind: BadgeKind = BadgeKind.ONLINE,
    ) = MergedTrackUi(
        title = title,
        artists = listOf(artist),
        album = album,
        coverUrl = "https://example.com/$title.jpg",
        sources = listOf(
            SourceBadgeUi(
                kind = kind, label = label,
                locator = "$label:$title",
            ),
        ),
    )

    @Test
    fun `专辑按来源分条不跨源合并且无专辑名不编造`() {
        val albums = SearchTabLogic.deriveAlbums(
            listOf(
                track("甲", "歌手A", "专辑一", "网易云"),
                track("乙", "歌手A", "专辑一", "网易云"),
                track("甲", "歌手A", "专辑一", "QQ音乐"),
                track("丙", "歌手B", null, "网易云"),
                track("丁", "歌手B", "  ", "本地音乐",
                    BadgeKind.LOCAL_FILE),
            ),
        )
        assertEquals(2, albums.size)
        // 曲目数多者靠前；同专辑两来源两条、印戳各标
        assertEquals("网易云", albums[0].sourceLabel)
        assertEquals(2, albums[0].foundTrackCount)
        assertEquals("网易云", albums[0].pluginName)
        assertEquals("QQ音乐", albums[1].sourceLabel)
        assertEquals(1, albums[1].foundTrackCount)
    }

    @Test
    fun `本地专辑 pluginName 为空走本地详情`() {
        val albums = SearchTabLogic.deriveAlbums(
            listOf(
                track("甲", "歌手A", "专辑一", "本地音乐",
                    BadgeKind.LOCAL_FILE),
            ),
        )
        assertEquals(1, albums.size)
        assertNull(albums[0].pluginName)
        assertEquals("本地音乐", albums[0].sourceLabel)
    }

    @Test
    fun `作者按来源聚合含专辑数`() {
        val artists = SearchTabLogic.deriveArtists(
            listOf(
                track("甲", "歌手A", "专辑一", "网易云"),
                track("乙", "歌手A", "专辑二", "网易云"),
                track("甲", "歌手A", "专辑一", "QQ音乐"),
            ),
        )
        assertEquals(2, artists.size)
        assertEquals("网易云", artists[0].sourceLabel)
        assertEquals(2, artists[0].foundTrackCount)
        assertEquals(2, artists[0].albumCount)
        assertEquals("QQ音乐", artists[1].sourceLabel)
    }

    @Test
    fun `歌单只匹配标题或插件名且下标可解析`() {
        val playlists = listOf(
            PlaylistCardUi(
                "3:netease:1", "网易云", "歌手A精选集",
                null, "1万播放"),
            PlaylistCardUi(
                "7:qq:2", "QQ音乐", "跑步歌单", null, null),
        )
        val matched = SearchTabLogic.matchPlaylists(
            playlists, "歌手A")
        assertEquals(1, matched.size)
        assertEquals(3, SearchTabLogic.playlistSourceIndex(
            matched[0]))
        assertTrue(SearchTabLogic.matchPlaylists(
            playlists, "不存在").isEmpty())
        assertTrue(SearchTabLogic.matchPlaylists(
            playlists, "  ").isEmpty())
    }

    @Test
    fun `能力明示如实报声明数且单曲MV页签无明示`() {
        val counts = mapOf("album" to 5, "sheet" to 3)
        val albumNote = SearchTabLogic.capabilityNote(
            SearchResultTab.ALBUMS, counts, "歌手A")!!
        assertTrue(albumNote.contains("5 个插件声明了 album"))
        assertTrue(albumNote.contains("宿主暂未开放"))
        val artistNote = SearchTabLogic.capabilityNote(
            SearchResultTab.ARTISTS, counts, "歌手A")!!
        assertTrue(artistNote.contains("均未声明 artist"))
        val playlistNote = SearchTabLogic.capabilityNote(
            SearchResultTab.PLAYLISTS, counts, "歌手A")!!
        assertTrue(playlistNote.contains("3 个插件声明了该类型"))
        assertTrue(playlistNote.contains("不冒充全量歌单搜索"))
        assertNull(SearchTabLogic.capabilityNote(
            SearchResultTab.TRACKS, counts, "歌手A"))
        assertNull(SearchTabLogic.capabilityNote(
            SearchResultTab.MV, counts, "歌手A"))
    }
}
