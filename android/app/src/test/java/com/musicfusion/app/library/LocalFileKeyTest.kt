package com.musicfusion.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalFileKeyTest {
    @Test fun pathFormsSameKey() {
        val path = "/storage/emulated/0/Download/金弄堂 - 画中仙.mp3"
        assertEquals(
            LocalFileKey.canonical(path),
            LocalFileKey.canonical("file://$path"))
        assertEquals(
            LocalFileKey.canonical(path),
            LocalFileKey.canonical(
                "content://com.android.externalstorage.documents" +
                    "/tree/primary%3ADownload/document/" +
                    "primary%3ADownload%2F%E9%87%91%E5%BC%84%E5%A0%82" +
                    "%20-%20%E7%94%BB%E4%B8%AD%E4%BB%99.mp3"))
    }

    @Test fun mediaUriWithDataPathMatchesDirectoryScan() {
        val path = "/storage/emulated/0/Download/五音不全/a.mp3"
        assertEquals(
            LocalFileKey.canonical(path),
            LocalFileKey.canonical(
                "content://media/external/downloads/123", path))
    }

    @Test fun nameSizeSecondaryKey() {
        assertEquals(
            LocalFileKey.nameSizeKey("/a/b/画中仙.mp3", 100L),
            LocalFileKey.nameSizeKey(
                "content://x/document/primary%3ADownload%2F画中仙.mp3",
                100L))
        assertNull(LocalFileKey.nameSizeKey("/a/b.mp3", 0L))
    }

    private data class Row(val locator: String, val size: Long?)

    private fun groups(rows: List<Row>) =
        LocalFileKey.duplicateGroups(
            rows,
            canonicalKey = { LocalFileKey.canonical(it.locator) },
            nameSizeKey = {
                LocalFileKey.nameSizeKey(it.locator, it.size)
            },
        )

    /** 《画中仙》案例：content Uri 无 DATA 路径，规范键与扫描
     * path 对不上，同名同大小次级键命中即合并。 */
    @Test fun unionGroupByNameSizeWhenCanonicalDiffers() {
        val scan = Row(
            "/storage/emulated/0/Download/" +
                "金弄堂 GildedLane - 画中仙.mp3", 3_060_000L)
        val download = Row(
            "content://media/external/downloads/" +
                "金弄堂 GildedLane - 画中仙.mp3", 3_060_000L)
        val other = Row(
            "/storage/emulated/0/Download/陈小春 - 白日梦醒.mp3",
            2_950_000L)
        assertTrue(
            LocalFileKey.canonical(scan.locator) !=
                LocalFileKey.canonical(download.locator))
        val result = groups(listOf(scan, download, other))
        assertEquals(1, result.size)
        assertEquals(listOf(scan, download), result[0])
    }

    /** 传递闭包：A 规范键=B、B 次级键=C，三者同组。 */
    @Test fun unionGroupTransitive() {
        val a = Row("/storage/emulated/0/Download/a.mp3", 100L)
        val b = Row("file:///storage/emulated/0/Download/a.mp3", 200L)
        val c = Row("content://media/external/downloads/a.mp3", 200L)
        val result = groups(listOf(a, b, c))
        assertEquals(1, result.size)
        assertEquals(listOf(a, b, c), result[0])
    }

    /** 同名不同大小、同大小不同名都不合并。 */
    @Test fun unionGroupNoFalseMerge() {
        val rows = listOf(
            Row("/x/画中仙.mp3", 100L),
            Row("/y/画中仙.mp3", 200L),
            Row("/z/白日梦醒.mp3", 100L),
            Row("/w/无大小.mp3", null),
            Row("content://media/external/downloads/无大小.mp3", null),
        )
        assertTrue(groups(rows).isEmpty())
    }
}
