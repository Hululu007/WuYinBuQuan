package com.musicfusion.app.download

import android.content.Context
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.db.DownloadTaskDao
import com.musicfusion.app.data.db.DownloadTaskRow
import com.musicfusion.app.data.db.SourceDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * 本机下载链路（静态代码，未编译验证）：
 * 取链（插件 downloadUrl，与播放共用）→ 流式下载到私有目录
 * （断点续传一期不做，失败整文件重试）→ 写标签 → 入本地曲库
 * （recordings + sources local_file，由调用方经回调落库）。
 * NAS 目标走服务端下载任务 API，不在本文件实现。
 * 下载管理列表模型即 DownloadTaskRow，UI 经 [tasks] Flow 收集。
 */

enum class DownloadStatus { PENDING, DOWNLOADING, TAGGING, DONE, FAILED }

data class DownloadRequest(
    val track: MergedTrackUi,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val format: String = "mp3",
    val coverUrl: String? = null,
    val lyricText: String? = null,
    /** true=MV 本机下载：落 kind='mv' 来源，离线在 MV 页播放。 */
    val isMv: Boolean = false,
    val pluginId: String? = null,
    val quality: String? = null,
    /** MV 元数据 JSON（platformMvId/offsetMs/hasAudioTrack 等）。 */
    val mvMetaJson: String? = null,
)

/** 标签写入接口：实现选型 jaudiotagger（ID3/FLAC），一期先定接口。 */
interface TagWriter {
    suspend fun writeTags(file: File, meta: TrackMeta)
}

data class TrackMeta(
    val title: String,
    val artists: List<String>,
    val album: String?,
    val coverBytes: ByteArray? = null,
    val lyricText: String? = null,
)

/** 占位实现：标签库接入前只校验文件非空，元数据靠本地库记录。 */
class NoOpTagWriter : TagWriter {
    override suspend fun writeTags(file: File, meta: TrackMeta) {
        require(file.length() > 0) { "downloaded file is empty" }
    }
}

class LocalDownloader(
    context: Context,
    private val dao: DownloadTaskDao,
    private val tagWriter: TagWriter = NoOpTagWriter(),
    /** 下载完成回调：落本地曲库（Recording + local_file Source）。 */
    private val onIngested: suspend (DownloadRequest, File) -> Unit = { _, _ -> },
    /** 删已下载文件时标 local_file source unavailable（可空=不标）。 */
    private val sourceDao: SourceDao? = null,
) {
    // 任务在自有 scope 异步跑：enqueue/retry 立即返回，remove 才能
    // 真正取消进行中的下载（旧实现 enqueue 挂起跑完整程，曲库页
    // 「移除」只删任务行，下载仍继续并入库，移除等于没移除）。
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val activeFiles = ConcurrentHashMap<String, File>()
    /** 本实例创建时间：僵尸任务回收只动此前的行，不误伤新任务。 */
    private val startedAt: String = Instant.now().toString()
    private val downloadDir = File(context.filesDir, "downloads").apply { mkdirs() }

    /** 下载目录（filesDir/downloads），供 StorageManager 统计/清理同源引用。 */
    val downloadDirectory: File get() = downloadDir

    val tasks: Flow<List<DownloadTaskRow>> = dao.observeAll()

    private val _active = MutableStateFlow<Set<String>>(emptySet())
    val activeTaskIds: StateFlow<Set<String>> = _active

    /**
     * 入队并异步执行，立即返回任务 id（一期串行简单版的并发上限与
     * WorkManager 化后续）。同曲同链已有进行中任务时直接返回其 id，
     * 不重复下载出第二份文件。
     */
    suspend fun enqueue(request: DownloadRequest): String {
        val duplicate = dao.listAll().firstOrNull { task ->
            task.status in ACTIVE_STATUSES && task.url == request.url &&
                task.recordingId == request.track.recordingId &&
                task.title == request.track.title &&
                task.target == targetOf(request)
        }
        if (duplicate != null) return duplicate.id
        val now = Instant.now().toString()
        val id = UUID.randomUUID().toString()
        val row = DownloadTaskRow(
            id = id, status = "pending", target = targetOf(request),
            title = request.track.title,
            artistsJson = JSONArray(request.track.artists).toString(),
            album = request.track.album, coverUrl = request.coverUrl,
            url = request.url,
            headersJson = JSONObject(request.headers).toString(),
            recordingId = request.track.recordingId,
            createdAt = now, updatedAt = now,
        )
        dao.upsert(row)
        launchTask(row, request)
        return id
    }

    /**
     * 失败重试：请求由任务行重建（url/headers/标题/歌手/专辑/
     * recordingId 入队时已落盘），曲库页无需持有原取链请求——
     * 旧实现 retry 需调用方传 DownloadRequest，AppNav 拿不到，
     * 「重试」按钮一直是空操作。仅 failed 且未在跑时受理。
     * 注意：直链可能已过期，过期则再次 failed 并显示新错误。
     */
    suspend fun retry(taskId: String): Boolean {
        if (jobs[taskId]?.isActive == true) return false
        val row = dao.byId(taskId) ?: return false
        // NAS 镜像行（fix43）重试走服务端接口，不走本机下载
        if (row.target in setOf("nas", "mv")) return false
        if (row.status != "failed" || row.url.isBlank()) return false
        val reset = row.copy(
            status = "pending", error = null, progress = 0f,
            bytesDone = 0, bytesTotal = -1, localPath = null,
            updatedAt = Instant.now().toString(),
        )
        dao.update(reset)
        launchTask(reset, requestOf(row))
        return true
    }

    /**
     * 移除任务：进行中先取消并等其收尾、删残留文件，再删任务行
     * （不会出现删了行下载还入库）。deleteFile=true 且有落盘文件
     * 时删文件并把对应 local_file source 标 unavailable（歌单/
     * 收藏引用保留，播放组装跳过）；文件删失败则保留任务行返回
     * false，下次可重试，不留「行没了文件还在」的孤儿。
     */
    suspend fun remove(taskId: String, deleteFile: Boolean = false): Boolean {
        jobs[taskId]?.cancelAndJoin()
        activeFiles.remove(taskId)?.let { partial ->
            withContext(Dispatchers.IO) { partial.delete() }
        }
        val row = dao.byId(taskId) ?: return true
        val path = row.localPath
        if (deleteFile && path != null) {
            val file = File(path)
            val deleted = withContext(Dispatchers.IO) {
                !file.exists() || file.delete()
            }
            if (!deleted) return false
            sourceDao?.markLocalFileUnavailable(
                locator = path, now = Instant.now().toString())
        }
        dao.delete(taskId)
        return true
    }

    /**
     * 回收僵尸任务：进程被杀时 pending/downloading/tagging 行
     * 永久卡在「下载中」，UI 无重试入口。启动时把本实例创建前
     * 更新、且不在跑的此类行标 failed（错误明示中断），曲库页
     * 即可重试/移除。返回回收条数。AppContainer init 调用。
     */
    suspend fun reconcileStaleTasks(): Int {
        var count = 0
        for (task in dao.listAll()) {
            // NAS 镜像行（fix43）服务端在跑，不按本机僵尸回收
            if (task.target !in setOf("nas", "mv") &&
                task.status in ACTIVE_STATUSES &&
                task.updatedAt < startedAt &&
                jobs[task.id]?.isActive != true
            ) {
                dao.update(task.copy(
                    status = "failed",
                    error = "下载中断（应用重启），可重试",
                    updatedAt = Instant.now().toString(),
                ))
                count++
            }
        }
        return count
    }

    private fun launchTask(row: DownloadTaskRow, request: DownloadRequest) {
        jobs[row.id] = scope.launch {
            try {
                runTask(row, request)
            } finally {
                jobs.remove(row.id)
                activeFiles.remove(row.id)
            }
        }
    }

    /** 由任务行重建下载请求（retry 用；格式从旧路径/直链后缀推断）。 */
    private fun requestOf(row: DownloadTaskRow): DownloadRequest {
        val artists = runCatching {
            val arr = JSONArray(row.artistsJson)
            (0 until arr.length()).map { arr.optString(it) }
                .filter { it.isNotBlank() }
        }.getOrDefault(emptyList())
        val headers = runCatching {
            val obj = JSONObject(row.headersJson ?: "{}")
            obj.keys().asSequence().associateWith { obj.optString(it) }
        }.getOrDefault(emptyMap())
        val ext = (row.localPath ?: row.url.substringBefore('?'))
            .substringAfterLast('.', "").lowercase()
        return DownloadRequest(
            track = com.musicfusion.app.data.MergedTrackUi(
                title = row.title, artists = artists, album = row.album,
                coverUrl = row.coverUrl, sources = emptyList(),
                inLibrary = row.recordingId != null,
                recordingId = row.recordingId,
            ),
            url = row.url, headers = headers,
            format = ext.takeIf { it in AUDIO_EXTS || it in VIDEO_EXTS }
                ?: if (row.target == "device_mv") "mp4" else "mp3",
            coverUrl = row.coverUrl,
            isMv = row.target == "device_mv",
        )
    }

    private suspend fun runTask(row: DownloadTaskRow, request: DownloadRequest) {
        _active.update { it + row.id }
        val file = File(downloadDir, fileName(request))
        activeFiles[row.id] = file
        try {
            update(row, status = "downloading", progress = 0f)
            // 进度落库节流：百分比变化（或未知总量时每 1MB）才写，
            // 旧实现每 64KB 一次 dao.update，大文件数千次写库刷 UI。
            var lastPercent = -1
            var lastBytes = 0L
            downloadTo(request, file) { done, total ->
                val percent = if (total > 0)
                    (done * 100 / total).toInt() else -1
                val due = if (total > 0) percent != lastPercent
                    else done - lastBytes >= 1024 * 1024
                if (due) {
                    lastPercent = percent
                    lastBytes = done
                    dao.update(row.copy(
                        status = "downloading",
                        progress = if (total > 0)
                            (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
                        bytesDone = done, bytesTotal = total,
                        updatedAt = Instant.now().toString()))
                }
            }
            update(row, status = "tagging", progress = 1f)
            // MV 不写音频标签，只校验非空
            if (request.isMv) require(file.length() > 0) { "MV 文件为空" }
            else tagWriter.writeTags(file, TrackMeta(
                title = request.track.title, artists = request.track.artists,
                album = request.track.album, lyricText = request.lyricText))
            onIngested(request, file)
            dao.update(row.copy(
                status = "done", progress = 1f, error = null,
                localPath = file.absolutePath,
                bytesDone = file.length(), bytesTotal = file.length(),
                updatedAt = Instant.now().toString()))
        } catch (e: CancellationException) {
            // 取消（曲库页移除进行中任务）：删残留、不标 failed，
            // 任务行由 remove() 删除；必须重抛，不能吞成失败。
            withContext(Dispatchers.IO) { file.delete() }
            throw e
        } catch (e: Exception) {
            // 失败删残留文件：旧实现留半成品在下载目录，重试因
            // 重名避让另起「(1)」文件，残留成无任务引用的孤儿，
            // 存储统计虚高且清理功能删不到。
            withContext(Dispatchers.IO) { file.delete() }
            dao.update(row.copy(
                status = "failed", progress = 0f, localPath = null,
                error = e.message ?: e.javaClass.simpleName,
                updatedAt = Instant.now().toString()))
        } finally {
            _active.update { it - row.id }
        }
    }

    private suspend fun update(row: DownloadTaskRow, status: String, progress: Float) =
        dao.update(row.copy(status = status, progress = progress,
            updatedAt = Instant.now().toString()))

    private suspend fun downloadTo(
        request: DownloadRequest, file: File,
        onProgress: suspend (Long, Long) -> Unit,
    ) = withContext(Dispatchers.IO) {
        val conn = URL(request.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        request.headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        // 取消时断连打断阻塞 read，否则 remove 的 cancelAndJoin
        // 要等 readTimeout（30s）才返回
        val cancelHook = currentCoroutineContext()[Job]
            ?.invokeOnCompletion { cause ->
                if (cause is CancellationException) conn.disconnect()
            }
        try {
            check(conn.responseCode in 200..299) { "HTTP ${conn.responseCode}" }
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                file.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            // 服务端提前断流时 read 返回 -1 与正常结束无异：
            // 总量已知且未下满即判失败，不把截断文件入库。
            if (total > 0 && done < total)
                throw IOException("下载不完整：$done/$total 字节")
            if (done == 0L) throw IOException("下载文件为空")
        } finally {
            cancelHook?.dispose()
            conn.disconnect()
        }
    }

    /** 文件名：歌手 - 歌名.格式，非法字符替换，避免重名覆盖加序号。 */
    private fun fileName(request: DownloadRequest): String {
        val artist = request.track.artistText.trim()
        val title = request.track.title.trim()
        val raw = when {
            artist.isNotEmpty() && title.isNotEmpty() -> "$artist - $title"
            title.isNotEmpty() -> title
            artist.isNotEmpty() -> artist
            else -> "未命名"
        }
        // 截长防超长标题触发 ENAMETOOLONG 整任务失败
        val base = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim().trim('.').take(80).ifBlank { "未命名" }
        val format = request.format.lowercase()
            .takeIf { it in AUDIO_EXTS || it in VIDEO_EXTS }
            ?: if (request.isMv) "mp4" else "mp3"
        var candidate = File(downloadDir, "$base.$format")
        var i = 1
        while (candidate.exists()) {
            candidate = File(downloadDir, "$base (${i++}).$format")
        }
        return candidate.name
    }

    private fun targetOf(request: DownloadRequest): String =
        if (request.isMv) "device_mv" else "device"

    companion object {
        private val ACTIVE_STATUSES = setOf("pending", "downloading", "tagging")
        private val AUDIO_EXTS = setOf(
            "mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "wma")
        private val VIDEO_EXTS = setOf("mp4", "mkv", "webm", "mov", "m4v", "ts")
    }
}
