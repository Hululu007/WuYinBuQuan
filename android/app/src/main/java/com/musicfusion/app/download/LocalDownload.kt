package com.musicfusion.app.download

import android.content.Context
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.db.DownloadTaskDao
import com.musicfusion.app.data.db.DownloadTaskRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.UUID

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
) {
    private val downloadDir = File(context.filesDir, "downloads").apply { mkdirs() }

    /** 下载目录（filesDir/downloads），供 StorageManager 统计/清理同源引用。 */
    val downloadDirectory: File get() = downloadDir

    val tasks: Flow<List<DownloadTaskRow>> = dao.observeAll()

    private val _active = MutableStateFlow<Set<String>>(emptySet())
    val activeTaskIds: StateFlow<Set<String>> = _active

    /** 入队并立即执行（一期串行简单版；并发上限与 WorkManager 化后续）。 */
    suspend fun enqueue(request: DownloadRequest): String {
        val now = Instant.now().toString()
        val id = UUID.randomUUID().toString()
        val row = DownloadTaskRow(
            id = id, status = "pending", target = DownloadTarget.DEVICE.name.lowercase(),
            title = request.track.title,
            artistsJson = JSONArray(request.track.artists).toString(),
            album = request.track.album, coverUrl = request.coverUrl,
            url = request.url,
            headersJson = JSONObject(request.headers).toString(),
            recordingId = request.track.recordingId,
            createdAt = now, updatedAt = now,
        )
        dao.upsert(row)
        runTask(row, request)
        return id
    }

    suspend fun retry(taskId: String, request: DownloadRequest) {
        val row = dao.byId(taskId) ?: return
        runTask(row.copy(status = "pending", error = null, progress = 0f), request)
    }

    suspend fun remove(taskId: String, deleteFile: Boolean = false) {
        val row = dao.byId(taskId)
        dao.delete(taskId)
        if (deleteFile) row?.localPath?.let { File(it).delete() }
    }

    private suspend fun runTask(row: DownloadTaskRow, request: DownloadRequest) {
        _active.value += row.id
        try {
            val file = File(downloadDir, fileName(request))
            update(row, status = "downloading", progress = 0f)
            downloadTo(request, file) { done, total ->
                // 进度落库节流由调用方后续优化；此处直写骨架
                val p = if (total > 0) done.toFloat() / total else 0f
                dao.update(row.copy(
                    status = "downloading", progress = p,
                    bytesDone = done, bytesTotal = total,
                    updatedAt = Instant.now().toString()))
            }
            update(row, status = "tagging", progress = 1f)
            tagWriter.writeTags(file, TrackMeta(
                title = request.track.title, artists = request.track.artists,
                album = request.track.album, lyricText = request.lyricText))
            onIngested(request, file)
            dao.update(row.copy(
                status = "done", progress = 1f, localPath = file.absolutePath,
                bytesDone = file.length(), bytesTotal = file.length(),
                updatedAt = Instant.now().toString()))
        } catch (e: Exception) {
            dao.update(row.copy(
                status = "failed", error = e.message ?: e.javaClass.simpleName,
                updatedAt = Instant.now().toString()))
        } finally {
            _active.value -= row.id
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
        } finally {
            conn.disconnect()
        }
    }

    /** 文件名：歌手 - 歌名.格式，非法字符替换，避免重名覆盖加序号。 */
    private fun fileName(request: DownloadRequest): String {
        val base = "${request.track.artistText} - ${request.track.title}"
            .replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        var candidate = File(downloadDir, "$base.${request.format}")
        var i = 1
        while (candidate.exists()) {
            candidate = File(downloadDir, "$base (${i++}).${request.format}")
        }
        return candidate.name
    }
}
