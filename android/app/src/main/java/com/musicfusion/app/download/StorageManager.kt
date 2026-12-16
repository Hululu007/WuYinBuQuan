package com.musicfusion.app.download

import com.musicfusion.app.data.db.DownloadTaskDao
import com.musicfusion.app.data.db.SourceDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant

/**
 * 存储管理（静态代码，未编译验证）：统计本机下载目录占用，
 * 清理已完成下载文件与失败任务记录。目录与 LocalDownloader
 * 同源（filesDir/downloads，经 downloadDirectory 注入）。
 * 只动下载目录与 download_tasks / sources.availability，
 * 不删 Recording 行（歌单/收藏/历史引用保留）。
 */

/** 下载目录占用快照（Mine 页存储卡片展示）。 */
data class StorageStats(
    /** 下载目录内文件数（含未完成/孤儿文件，按磁盘实际计）。 */
    val fileCount: Int = 0,
    /** 下载目录总字节（按磁盘实际计）。 */
    val totalBytes: Long = 0,
    /** 已完成本机下载任务数（status=done 且 target=device）。 */
    val completedTaskCount: Int = 0,
    /** 已完成任务 localPath 文件现存字节合计（可清理量估算）。 */
    val completedBytes: Long = 0,
    /** 失败任务记录数（status=failed，可一键清理记录）。 */
    val failedTaskCount: Int = 0,
)

/** 清理已完成下载的结果回显。 */
data class ClearCompletedResult(
    val deletedFiles: Int = 0,
    val freedBytes: Long = 0,
    val removedTasks: Int = 0,
    /** 标 unavailable 的 local_file source 行数。 */
    val markedSourcesUnavailable: Int = 0,
    /** 文件删除失败而保留任务行的数量（下次可重试清理）。 */
    val failedFiles: Int = 0,
)

class StorageManager(
    private val downloadDir: File,
    private val downloadDao: DownloadTaskDao,
    private val sourceDao: SourceDao,
) {
    /** 目录统计走 IO；任务计数走 DAO 全量快照。 */
    suspend fun stats(): StorageStats {
        val tasks = downloadDao.listAll()
        val completed = tasks.filter { it.status == "done" && it.target.startsWith("device") }
        return withContext(Dispatchers.IO) {
            val files = if (downloadDir.isDirectory) {
                downloadDir.walkTopDown().filter { it.isFile }.toList()
            } else {
                emptyList()
            }
            StorageStats(
                fileCount = files.size,
                totalBytes = files.sumOf { it.length() },
                completedTaskCount = completed.size,
                // 同一文件被多条任务引用时只计一次，不虚报可清理量
                completedBytes = completed.mapNotNull { it.localPath }
                    .distinct().sumOf { path ->
                        File(path).takeIf { it.isFile }?.length() ?: 0L
                    },
                failedTaskCount = tasks.count { it.status == "failed" },
            )
        }
    }

    /**
     * 清理已完成本机下载：逐任务删 localPath 文件 → 对应
     * local_file source 标 unavailable（不删 source 行：保留
     * Recording 元数据与歌单/收藏引用，重新下载/扫描入库时
     * ingest 会把 availability 写回 available；播放组装时
     * AppContainer.playLocal 跳过 unavailable 来源）→ 删任务行。
     * NAS 已完成任务（target=nas）不在本机占空间，不动其记录。
     * 目录内无任务对应的孤儿/未完成文件不删（可能正在下载）。
     * 文件删失败的任务整行保留，不标 source，下次可重试。
     */
    suspend fun clearCompletedDownloads(): ClearCompletedResult {
        val completed = downloadDao.listAll()
            .filter { it.status == "done" && it.target.startsWith("device") }
        var deletedFiles = 0
        var freedBytes = 0L
        var removedTasks = 0
        var markedSources = 0
        var failedFiles = 0
        val processed = mutableSetOf<String>()
        for (task in completed) {
            if (!processed.add(task.id)) continue
            val path = task.localPath
            val file = path?.let { File(it) }
            if (file != null && file.exists()) {
                val length = file.length()
                val deleted = withContext(Dispatchers.IO) { file.delete() }
                if (!deleted) {
                    failedFiles++
                    continue
                }
                deletedFiles++
                freedBytes += length
            }
            if (path != null) {
                markedSources += sourceDao.markLocalFileUnavailable(
                    locator = path, now = Instant.now().toString())
            }
            downloadDao.delete(task.id)
            removedTasks++
            // 同一 localPath 的其他已完成任务：文件已删，一并移除
            // 其任务行，避免留「已完成但文件不存在」的假状态行
            if (path != null) {
                for (sibling in completed) {
                    if (sibling.id != task.id && sibling.localPath == path &&
                        processed.add(sibling.id)) {
                        downloadDao.delete(sibling.id)
                        removedTasks++
                    }
                }
            }
        }
        return ClearCompletedResult(
            deletedFiles = deletedFiles,
            freedBytes = freedBytes,
            removedTasks = removedTasks,
            markedSourcesUnavailable = markedSources,
            failedFiles = failedFiles,
        )
    }

    /**
     * 清理失败任务记录：只删 download_tasks 行（失败任务
     * localPath 为空、无入库文件；下载中途的残留文件无任务
     * 引用可定位，不在此误删）。返回删除行数。
     */
    suspend fun clearFailedTasks(): Int = downloadDao.deleteByStatus("failed")
}
