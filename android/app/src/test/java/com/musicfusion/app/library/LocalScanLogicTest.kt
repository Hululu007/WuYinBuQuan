package com.musicfusion.app.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix240：本地扫描权限选择与结果分类纯逻辑。 */
class LocalScanLogicTest {

    @Test
    fun `Android13起申请媒体音频权限旧版申请存储权限`() {
        assertEquals(
            "android.permission.READ_MEDIA_AUDIO",
            LocalScanLogic.permissionForSdk(33),
        )
        assertEquals(
            "android.permission.READ_MEDIA_AUDIO",
            LocalScanLogic.permissionForSdk(35),
        )
        assertEquals(
            "android.permission.READ_EXTERNAL_STORAGE",
            LocalScanLogic.permissionForSdk(32),
        )
        assertEquals(
            "android.permission.READ_EXTERNAL_STORAGE",
            LocalScanLogic.permissionForSdk(26),
        )
    }

    @Test
    fun `没权限扫到0首分类为没权限不静默报0`() {
        assertEquals(
            LocalScanLogic.Outcome.NO_PERMISSION,
            LocalScanLogic.classify(
                hasPermission = false,
                downloadDir = LocalScanLogic.DownloadDirState.UNREADABLE,
                scanned = 0,
            ),
        )
        val msg = LocalScanLogic.message(
            manual = true, hasPermission = false,
            downloadDir = LocalScanLogic.DownloadDirState.UNREADABLE,
            scanned = 0, added = 0, merged = 0, skipped = 0,
        )
        assertTrue(msg!!.contains("未授予音频读取权限"))
        assertTrue(msg.contains("不是本机没有歌"))
        // 自动扫描没权限也必须明示，不许静默
        assertEquals(
            msg,
            LocalScanLogic.message(
                manual = false, hasPermission = false,
                downloadDir = LocalScanLogic.DownloadDirState.MISSING,
                scanned = 0, added = 0, merged = 0, skipped = 0,
            ),
        )
    }

    @Test
    fun `没权限但自定义目录扫到歌明示不全`() {
        assertEquals(
            LocalScanLogic.Outcome.NO_PERMISSION,
            LocalScanLogic.classify(
                hasPermission = false,
                downloadDir = LocalScanLogic.DownloadDirState.READABLE,
                scanned = 3,
            ),
        )
        val msg = LocalScanLogic.message(
            manual = true, hasPermission = false,
            downloadDir = LocalScanLogic.DownloadDirState.READABLE,
            scanned = 3, added = 3, merged = 0, skipped = 0,
        )
        assertTrue(msg!!.contains("已扫到 3 首"))
        assertTrue(msg.contains("未授予音频读取权限"))
    }

    @Test
    fun `已授权目录不可读且0首分类为目录不可读`() {
        assertEquals(
            LocalScanLogic.Outcome.DIR_UNREADABLE,
            LocalScanLogic.classify(
                hasPermission = true,
                downloadDir = LocalScanLogic.DownloadDirState.UNREADABLE,
                scanned = 0,
            ),
        )
        val msg = LocalScanLogic.message(
            manual = false, hasPermission = true,
            downloadDir = LocalScanLogic.DownloadDirState.UNREADABLE,
            scanned = 0, added = 0, merged = 0, skipped = 0,
        )
        assertTrue(msg!!.contains("读不了"))
    }

    @Test
    fun `已授权目录可读仍0首是真0首`() {
        assertEquals(
            LocalScanLogic.Outcome.EMPTY,
            LocalScanLogic.classify(
                hasPermission = true,
                downloadDir = LocalScanLogic.DownloadDirState.READABLE,
                scanned = 0,
            ),
        )
        assertEquals(
            LocalScanLogic.Outcome.EMPTY,
            LocalScanLogic.classify(
                hasPermission = true,
                downloadDir = LocalScanLogic.DownloadDirState.MISSING,
                scanned = 0,
            ),
        )
        val msg = LocalScanLogic.message(
            manual = true, hasPermission = true,
            downloadDir = LocalScanLogic.DownloadDirState.MISSING,
            scanned = 0, added = 0, merged = 0, skipped = 0,
        )
        assertTrue(msg!!.contains("共 0 首"))
    }

    @Test
    fun `扫到歌文案与自动无新增静默口径`() {
        assertEquals(
            "扫描完成：共 5 首，新增 2，合并 3",
            LocalScanLogic.message(
                manual = true, hasPermission = true,
                downloadDir = LocalScanLogic.DownloadDirState.READABLE,
                scanned = 5, added = 2, merged = 3, skipped = 0,
            ),
        )
        assertEquals(
            "扫描完成：共 5 首，新增 2，合并 2，跳过 1",
            LocalScanLogic.message(
                manual = true, hasPermission = true,
                downloadDir = LocalScanLogic.DownloadDirState.READABLE,
                scanned = 5, added = 2, merged = 2, skipped = 1,
            ),
        )
        // 自动扫描无新增/合并：不打扰（原 fix213 口径保留）
        assertNull(
            LocalScanLogic.message(
                manual = false, hasPermission = true,
                downloadDir = LocalScanLogic.DownloadDirState.READABLE,
                scanned = 5, added = 0, merged = 0, skipped = 0,
            ),
        )
        // 自动扫描有新增：明示
        assertTrue(
            LocalScanLogic.message(
                manual = false, hasPermission = true,
                downloadDir = LocalScanLogic.DownloadDirState.READABLE,
                scanned = 5, added = 1, merged = 0, skipped = 0,
            )!!.contains("新增 1"),
        )
    }

    @Test
    fun `权限拒绝文案与没权限分类同口径`() {
        assertTrue(
            LocalScanLogic.permissionDeniedMessage()
                .contains("未授予音频读取权限"),
        )
    }
}
