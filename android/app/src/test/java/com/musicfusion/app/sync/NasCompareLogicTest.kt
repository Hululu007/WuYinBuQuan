package com.musicfusion.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix246 NAS 对比表格一致判定与原因纯逻辑。 */
class NasCompareLogicTest {

    private fun columns(
        server: ServerSyncCounts?,
        playlist: Int = 2, favorite: Int = 10, local: Int = 5,
        nas: Int = 100, download: Int = 3,
    ) = NasCompareLogic.columns(
        playlist, favorite, local, nas, download, server)

    @Test
    fun `五列顺序与全部一致`() {
        val cols = columns(
            ServerSyncCounts(
                playlistCount = 2, favoriteCount = 10,
                nasTrackCount = 100, localListCount = 5,
                downloadRecordCount = 3, nasFileCount = 100))
        assertEquals(
            listOf("歌单", "收藏", "本地", "NAS曲库", "下载任务"),
            cols.map { it.label })
        assertTrue(cols.all { it.consistentText == "一致" })
    }

    @Test
    fun `服务器多歌单原因明示同步拉取`() {
        val cols = columns(
            ServerSyncCounts(
                playlistCount = 3, favoriteCount = 10,
                nasTrackCount = 100, localListCount = 5,
                downloadRecordCount = 3, nasFileCount = 100))
        assertEquals("不一致", cols[0].consistentText)
        assertTrue(cols[0].reason.contains("服务器多 1 个"))
        assertTrue(cols[0].reason.contains("同步拉取"))
    }

    @Test
    fun `本地服务器清单多为不一致只写口径原因`() {
        val cols = columns(
            ServerSyncCounts(
                playlistCount = 2, favoriteCount = 10,
                nasTrackCount = 100, localListCount = 8,
                downloadRecordCount = 3, nasFileCount = 100))
        assertEquals("不一致", cols[2].consistentText)
        assertTrue(cols[2].reason.contains("扫描实际文件"))
        assertTrue(cols[2].reason.contains("历史清单记录"))
        assertTrue(!cols[2].reason.contains("他机"))
        assertTrue(!cols[2].reason.contains("多 "))
    }

    @Test
    fun `本地未同步与NAS镜像落后为不一致`() {
        val cols = columns(
            ServerSyncCounts(
                playlistCount = 2, favoriteCount = 10,
                nasTrackCount = 120, localListCount = 3,
                downloadRecordCount = 3, nasFileCount = 120))
        assertEquals("不一致", cols[2].consistentText)
        assertTrue(cols[2].reason.contains("扫描实际文件"))
        assertTrue(cols[2].reason.contains("旧记录未修正"))
        assertEquals("不一致", cols[3].consistentText)
        assertTrue(cols[3].reason.contains("同步拉清单"))
        assertTrue(cols[3].localText.contains("镜像"))
        assertTrue(cols[3].serverText.contains("扫描"))
    }

    @Test
    fun `服务器计数缺失待核对不造假`() {
        val cols = columns(null)
        assertTrue(cols.all { it.consistentText == "待核对" })
        assertTrue(cols.all { it.serverText == "暂未获取" })
        // 旧服务端无扩展字段：本地/下载待核对，NAS 用旧口径
        val legacy = columns(
            ServerSyncCounts(
                playlistCount = 2, favoriteCount = 10,
                nasTrackCount = 100))
        assertEquals("待核对", legacy[2].consistentText)
        assertEquals("待核对", legacy[4].consistentText)
        assertEquals("一致", legacy[3].consistentText)
        assertTrue(legacy[3].reason.contains("旧版口径"))
    }
}
