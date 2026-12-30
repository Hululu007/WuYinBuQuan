package com.musicfusion.app.download

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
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
 * 取链（插件 downloadUrl，与播放共用）→ 流式下载到私有临时目录
 * → 发布到公共 Download/五音不全（fix117，卸载不丢）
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
    /** fix176 来源子分类名（判重来源维度，入库写 sources.plugin_id）。 */
    val sourceLabel: String? = null,
    /** fix87：在线来源定位，失败重新取链用（MV 候选无此项）。 */
    val sourceLocator: String? = null,
    /** fix87：原始插件歌曲对象 JSON，重新取链原样回传。 */
    val rawJson: String? = null,
    val quality: String? = null,
    /** fix88：选定下载音质档名（QualityTier 名；MV 为空）。 */
    val requestedQuality: String? = null,
    /** fix88：实际下载音质档名（取链降档后为降后档；MV 存清晰度）。 */
    val actualQuality: String? = null,
    /** MV 元数据 JSON（platformMvId/offsetMs/hasAudioTrack 等）。 */
    val mvMetaJson: String? = null,
)

/** fix87 重新取链结果；fix89 带实际音质（全链换档后明示）。 */
data class DownloadLink(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val actualQuality: String? = null,
)

/** fix87：下载 HTTP 状态错误，携带状态码供重新取链决策。 */
class DownloadHttpException(val statusCode: Int) :
    IOException("HTTP $statusCode")

/**
 * fix87 下载失败恢复纯逻辑（JVM 单测覆盖），fix88 泛化到
 * 选定音质四档：403/404/410 视为来源直链失效（签名过期/
 * 下架/防盗链；真机证据：酷狗《但求疼》播放与下载同死链，
 * 重新取链同音质可能仍拿死链）。恢复分两级、每级只试
 * 一次防循环：第 1 级以选定音质重新取链，仍失效再第 2 级
 * 降一档音质重新取链（自动降档开关关时不走第 2 级、
 * 直接失败提示换音质/换来源；选定流畅无可降同样止步）；
 * 其他错误（网络/磁盘/截断）不触发。旧任务无选定音质
 * 按 STANDARD 口径（fix87 原行为）。
 * reresolveStage：0=未重新取链，1=已同档重新取链，2=已降档。
 */
object DownloadRetryLogic {
    const val STAGE_NONE = 0
    const val STAGE_RERESOLVED = 1
    const val STAGE_DOWNGRADED = 2
    // fix87 旧名保留（verify/单测历史口径）
    const val STAGE_STANDARD = STAGE_RERESOLVED
    const val STAGE_LOW = STAGE_DOWNGRADED

    /** 四档由低到高（QualityTier 声明顺序同口径）。 */
    val TIER_ORDER = listOf("LOW", "STANDARD", "HIGH", "SUPER")

    fun isStaleLinkStatus(statusCode: Int): Boolean =
        statusCode == 403 || statusCode == 404 || statusCode == 410

    /** 有插件 id 且有原始歌曲定位（rawJson 或 locator）才可重新取链。 */
    fun hasPluginInfo(
        pluginId: String?, sourceLocator: String?, rawJson: String?,
    ): Boolean = !pluginId.isNullOrBlank() &&
        (!rawJson.isNullOrBlank() || !sourceLocator.isNullOrBlank())

    /** 选定档归一：未知/为空回 STANDARD（旧任务口径）。 */
    fun normalizeQuality(quality: String?): String =
        quality?.uppercase()?.takeIf { it in TIER_ORDER } ?: "STANDARD"

    /** 降一档档名；已是流畅返回 null。 */
    fun downgradeQuality(quality: String?): String? {
        val idx = TIER_ORDER.indexOf(normalizeQuality(quality))
        return TIER_ORDER.getOrNull(idx - 1)
    }

    /**
     * fix89 恢复轮次：每轮重新取链内部走多档回退链
     * （自动换档开=全链，关=只选定档，见 QualityFallbackLogic），
     * 故本层只管轮次上限 2 轮防循环，不再逐档降。返回选定档
     * 表示本轮可恢复，null 表示轮次耗尽。
     */
    fun nextReresolveQuality(
        reresolveStage: Int,
        requestedQuality: String? = null,
        autoDowngrade: Boolean = true,
    ): String? = if (reresolveStage < STAGE_DOWNGRADED)
        normalizeQuality(requestedQuality) else null

    fun shouldAutoReresolve(
        statusCode: Int, reresolveStage: Int, hasPluginInfo: Boolean,
        requestedQuality: String? = null,
        autoDowngrade: Boolean = true,
    ): Boolean = isStaleLinkStatus(statusCode) && hasPluginInfo &&
        nextReresolveQuality(
            reresolveStage, requestedQuality, autoDowngrade) != null

    /** 失败文案改人话并保留状态码，不再只显示 HTTP 404。 */
    fun failureMessage(
        statusCode: Int, reresolveStage: Int, hasPluginInfo: Boolean,
        autoDowngrade: Boolean = true,
    ): String = when {
        reresolveStage >= STAGE_DOWNGRADED ->
            "来源直链已失效（HTTP $statusCode），已重新取链并自动换档仍失败，请换一个来源下载"
        reresolveStage >= STAGE_RERESOLVED && !autoDowngrade ->
            "来源直链已失效（HTTP $statusCode），已重新取链仍失败且自动换档已关，请换音质或换一个来源下载"
        reresolveStage >= STAGE_RERESOLVED ->
            "来源直链已失效（HTTP $statusCode），已重新取链仍失败，请换一个来源下载"
        hasPluginInfo ->
            "来源直链已失效（HTTP $statusCode），重新取链未成功，请稍后重试或换一个来源下载"
        else ->
            "来源直链已失效（HTTP $statusCode），该任务未保存插件信息无法重新取链，请移除后从搜索结果重新下载"
    }
}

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
    private val context: Context,
    private val dao: DownloadTaskDao,
    private val tagWriter: TagWriter = NoOpTagWriter(),
    /** 下载完成回调：落本地曲库（Recording + local_file Source）。 */
    /** fix117：locator 为公共目录 content Uri 或绝对路径。 */
    private val onIngested:
        suspend (DownloadRequest, String, Long, String, File) -> Unit =
        { _, _, _, _, _ -> },
    /** 删已下载文件时标 local_file source unavailable（可空=不标）。 */
    private val sourceDao: SourceDao? = null,
    /**
     * fix87 重新取链回调（AppContainer 接线到插件 downloadUrl）：
     * 入参为带插件定位信息的请求与音质档名（四档），
     * 返回新直链；插件不存在/
     * 未加载/取链失败返回 null，调用方回落旧直链。
     */
    private val reresolve:
        suspend (DownloadRequest, String) -> DownloadLink? =
        { _, _ -> null },
    /** fix88 音质不可用自动降档现读（设置开关，默认开）。 */
    private val autoDowngrade: () -> Boolean = { true },
    /** fix118 自定义下载目录 SAF tree Uri 现读；null=默认公共目录。 */
    private val customDirTreeUri: () -> String? = { null },
) {
    // 任务在自有 scope 异步跑：enqueue/retry 立即返回，remove 才能
    // 真正取消进行中的下载（旧实现 enqueue 挂起跑完整程，曲库页
    // 「移除」只删任务行，下载仍继续并入库，移除等于没移除）。
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val activeFiles = ConcurrentHashMap<String, File>()
    /** 本实例创建时间：僵尸任务回收只动此前的行，不误伤新任务。 */
    private val startedAt: String = Instant.now().toString()
    // fix117：私有目录只作下载临时区；成品发布到公共
    // Download/五音不全，卸载 App 不删，扫描可找回。
    private val downloadDir = File(context.filesDir, "downloads").apply { mkdirs() }

    /** 临时目录（存量迁移/统计同源引用）。 */
    val downloadDirectory: File get() = downloadDir

    init {
        // 存量迁移：旧版私有目录成品搬公共目录并改 locator
        scope.launch { runCatching { migrateLegacyDownloads() } }
    }

    /**
     * 发布成品：设了自定义目录先落自定义（SAF），授权失效/
     * 目录不可写时回落公共目录保住文件（locator 如实记录
     * 实际落点）；未设自定义走公共 Download/五音不全。
     * 存量迁移仍走公共目录，不因改设置搬旧文件。
     */
    private suspend fun publish(file: File): String {
        val tree = customDirTreeUri()?.takeIf { it.isNotBlank() }
        if (tree != null) {
            val locator = runCatching { publishToCustom(file, tree) }
                .getOrNull()
            if (locator != null) return locator
        }
        return publishToPublic(file)
    }

    /** 发布成品到 SAF 自定义目录，返回 document Uri locator。 */
    private suspend fun publishToCustom(
        file: File, treeUri: String,
    ): String = withContext(Dispatchers.IO) {
        val tree = Uri.parse(treeUri)
        val parentDocId = DocumentsContract.getTreeDocumentId(tree)
        val parentUri = DocumentsContract
            .buildDocumentUriUsingTree(tree, parentDocId)
        val docUri = DocumentsContract.createDocument(
            context.contentResolver, parentUri,
            mimeOf(file.extension.lowercase()), file.name)
            ?: throw IOException("无法在自定义下载目录创建文件")
        try {
            context.contentResolver.openOutputStream(docUri)
                ?.use { out -> file.inputStream().use { it.copyTo(out) } }
                ?: throw IOException("无法写入自定义下载目录")
        } catch (e: Exception) {
            runCatching {
                DocumentsContract.deleteDocument(
                    context.contentResolver, docUri)
            }
            throw e
        }
        docUri.toString()
    }

    /** 发布成品到公共 Download/五音不全，返回 locator。 */
    private suspend fun publishToPublic(file: File): String =
        withContext(Dispatchers.IO) {
            val mime = mimeOf(file.extension.lowercase())
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/五音不全")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IOException("无法在公共下载目录创建文件")
                try {
                    context.contentResolver.openOutputStream(uri)
                        ?.use { out -> file.inputStream().use { it.copyTo(out) } }
                        ?: throw IOException("无法写入公共下载目录")
                    val done = ContentValues().apply {
                        put(MediaStore.Downloads.IS_PENDING, 0)
                    }
                    context.contentResolver.update(uri, done, null, null)
                } catch (e: Exception) {
                    context.contentResolver.delete(uri, null, null)
                    throw e
                }
                uri.toString()
            } else {
                @Suppress("DEPRECATION")
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_DOWNLOADS), "五音不全")
                    .apply { mkdirs() }
                var dest = File(dir, file.name)
                var i = 1
                while (dest.exists()) {
                    dest = File(dir, file.nameWithoutExtension +
                        " (" + i++ + ")." + file.extension)
                }
                file.copyTo(dest)
                dest.absolutePath
            }
        }

    private fun mimeOf(ext: String): String = when (ext) {
        "mp3" -> "audio/mpeg"; "flac" -> "audio/flac"
        "m4a" -> "audio/mp4"; "aac" -> "audio/aac"
        "ogg", "opus" -> "audio/ogg"; "wav" -> "audio/wav"
        "mp4", "m4v" -> "video/mp4"; "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"; "mov" -> "video/quicktime"
        else -> "application/octet-stream"
    }

    /** 存量迁移：私有成品逐个发布公共目录，改任务行与来源 locator。 */
    suspend fun migrateLegacyDownloads(): Int {
        var moved = 0
        val files = downloadDir.listFiles()?.filter { it.isFile }
            .orEmpty()
        for (file in files) {
            val locator = runCatching { publishToPublic(file) }
                .getOrNull() ?: continue
            for (task in dao.listAll()) {
                if (task.localPath == file.absolutePath) {
                    dao.update(task.copy(localPath = locator,
                        updatedAt = Instant.now().toString()))
                }
            }
            sourceDao?.relocateLocalFile(
                oldLocator = file.absolutePath, newLocator = locator,
                now = Instant.now().toString())
            file.delete()
            moved++
        }
        return moved
    }

    /** 删成品：content Uri 走 MediaStore，路径走 File。 */
    suspend fun deletePublished(locator: String): Boolean =
        withContext(Dispatchers.IO) {
            if (locator.startsWith("content://")) {
                val uri = Uri.parse(locator)
                runCatching {
                    context.contentResolver.delete(uri, null, null) > 0
                }.getOrDefault(false) || runCatching {
                    // fix118 SAF 自定义目录文档走 DocumentsContract
                    DocumentsContract.deleteDocument(
                        context.contentResolver, uri)
                }.getOrDefault(false)
            } else {
                val f = File(locator); !f.exists() || f.delete()
            }
        }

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
            pluginId = request.pluginId,
            sourceLocator = request.sourceLocator,
            rawJson = request.rawJson,
            requestedQuality = request.requestedQuality,
            actualQuality = request.actualQuality ?: request.quality,
        )
        dao.upsert(row)
        launchTask(row, request)
        return id
    }

    /**
     * 失败重试：请求由任务行重建，曲库页无需持有原取链请求。
     * fix87：任务存有插件定位信息时，先重新向插件取新链
     * （更新任务行 url/headers）再下载，不再复用已失效的旧
     * 直链；旧任务无插件信息时回落旧直链，失败文案明示
     * 无法重新取链、请移除后从搜索结果重新下载。
     * 仅 failed 且未在跑时受理。
     */
    suspend fun retry(taskId: String): Boolean {
        if (jobs[taskId]?.isActive == true) return false
        val row = dao.byId(taskId) ?: return false
        // NAS 镜像行（fix43）重试走服务端接口，不走本机下载
        if (row.target in setOf("nas", "mv")) return false
        // fix243 暂停任务继续下载同重试路（重新取链整文件下，
        // 一期无断点续传，暂停明示不冒充续传）
        if (row.status !in setOf("failed", "paused", "deleted") ||
            row.url.isBlank()) return false
        val reset = row.copy(
            status = "pending", error = null, progress = 0f,
            bytesDone = 0, bytesTotal = -1, localPath = null,
            updatedAt = Instant.now().toString(),
        )
        dao.update(reset)
        val request = requestOf(row)
        launchTask(
            reset, request,
            reresolveFirst = DownloadRetryLogic.hasPluginInfo(
                request.pluginId, request.sourceLocator, request.rawJson),
        )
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
            val deleted = deletePublished(path)
            if (!deleted) return false
            sourceDao?.markLocalFileUnavailable(
                locator = path, now = Instant.now().toString())
        }
        // fix248 已删除任务保留记录进「已删除」类，可彻底删除
        dao.update(row.copy(
            status = "deleted", progress = 0f,
            updatedAt = Instant.now().toString(),
        ))
        return true
    }

    /** fix248 彻底删除已删除任务记录。 */
    suspend fun purge(taskId: String): Boolean {
        val row = dao.byId(taskId) ?: return true
        if (row.status != "deleted") return false
        dao.delete(taskId)
        return true
    }

    /** fix248 单任务暂停（本机进行中，继续整文件重下）。 */
    suspend fun pause(taskId: String): Boolean {
        val task = dao.byId(taskId) ?: return false
        if (task.target in setOf("nas", "mv")) return false
        if (task.status !in ACTIVE_STATUSES) return false
        jobs[task.id]?.cancelAndJoin()
        activeFiles.remove(task.id)?.let { partial ->
            withContext(Dispatchers.IO) { partial.delete() }
        }
        dao.update(task.copy(
            status = "paused", error = null,
            updatedAt = Instant.now().toString(),
        ))
        return true
    }

    /**
     * fix243 全部暂停：取消本机进行中任务并标 paused
     * （NAS 任务服务端跑不在此列）；继续时整文件重新下载。
     * 返回暂停条数。
     */
    suspend fun pauseAll(): Int {
        var count = 0
        for (task in dao.listAll()) {
            if (task.target in setOf("nas", "mv")) continue
            if (task.status !in ACTIVE_STATUSES) continue
            jobs[task.id]?.cancelAndJoin()
            activeFiles.remove(task.id)?.let { partial ->
                withContext(Dispatchers.IO) { partial.delete() }
            }
            dao.update(task.copy(
                status = "paused", error = null,
                updatedAt = Instant.now().toString(),
            ))
            count++
        }
        return count
    }

    /** fix243 全部继续：paused 任务逐个重新加入下载队列。 */
    suspend fun resumeAll(): Int {
        var count = 0
        for (task in dao.listAll()) {
            if (task.status == "paused" && retry(task.id)) count++
        }
        return count
    }

    /**
     * fix243 清理已完成记录：只删 done 任务行，文件保留
     * 在本地/NAS 曲库（删文件走单条删除确认）。返回条数。
     */
    suspend fun clearCompletedRecords(): Int {
        var count = 0
        for (task in dao.listAll()) {
            if (task.status == "done") {
                // fix248 清理进「已删除」类保留记录，文件保留
                dao.update(task.copy(
                    status = "deleted",
                    updatedAt = Instant.now().toString(),
                ))
                count++
            }
        }
        return count
    }

    /**
     * 回收僵尸任务：进程被杀时 pending/downloading/tagging 行
     * 永久卡在「下载中」，UI 无重试入口。启动时把本实例创建前
     * 更新、且不在跑的此类行标 failed（错误明示中断），曲库页
     * 即可重试/移除。返回回收条数。AppContainer init 调用。
     */
    /** fix254 本机成品文件是否还在（手动删文件对账用）。 */
    private suspend fun publishedExists(locator: String): Boolean =
        withContext(Dispatchers.IO) {
            if (locator.startsWith("content://")) {
                runCatching {
                    context.contentResolver
                        .openInputStream(Uri.parse(locator))
                        ?.use { true } ?: false
                }.getOrDefault(false)
            } else {
                val f = File(locator)
                f.isFile && f.length() > 0
            }
        }

    suspend fun reconcileStaleTasks(): Int {
        var count = 0
        for (task in dao.listAll()) {
            // fix254 本机已完成但文件被手动删除：标已删除
            // （明示可重新下载/彻底删除），不再假显已完成；
            // NAS 目标文件在服务器不在此列
            if (task.status == "done" &&
                task.target !in setOf("nas", "mv")) {
                val path = task.localPath
                if (path.isNullOrBlank() || !publishedExists(path)) {
                    dao.update(task.copy(
                        status = "deleted", progress = 0f,
                        error = "文件已不在本机（可能被手动删除）",
                        updatedAt = Instant.now().toString(),
                    ))
                    path?.let {
                        sourceDao?.markLocalFileUnavailable(
                            locator = it,
                            now = Instant.now().toString())
                    }
                    count++
                    continue
                }
            }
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

    private fun launchTask(
        row: DownloadTaskRow, request: DownloadRequest,
        reresolveFirst: Boolean = false,
    ) {
        jobs[row.id] = scope.launch {
            try {
                runTask(row, request, reresolveFirst)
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
            pluginId = row.pluginId,
            sourceLocator = row.sourceLocator,
            rawJson = row.rawJson,
            requestedQuality = row.requestedQuality,
            actualQuality = row.actualQuality,
        )
    }

    private suspend fun runTask(
        row: DownloadTaskRow, request: DownloadRequest,
        reresolveFirst: Boolean = false,
    ) {
        _active.update { it + row.id }
        val file = File(downloadDir, fileName(request))
        activeFiles[row.id] = file
        // fix87：currentRow/currentRequest 随重新取链更新，
        // 进度与终态落库都用当前行，避免旧 url 被写回覆盖新链
        var currentRow = row
        var currentRequest = request
        var reresolveStage = DownloadRetryLogic.STAGE_NONE
        val hasPluginInfo = DownloadRetryLogic.hasPluginInfo(
            request.pluginId, request.sourceLocator, request.rawJson)
        try {
            update(currentRow, status = "downloading", progress = 0f)
            // fix88 选定音质（旧任务为空按 STANDARD）；实际音质
            // 随降档更新并落任务行，任务行明示实际音质
            val requestedQuality = DownloadRetryLogic
                .normalizeQuality(request.requestedQuality)
            if (reresolveFirst && hasPluginInfo) {
                // 重试先以选定音质重新取链；取链失败回落旧直链
                // （插件被删/未加载完成时仍给旧链一次机会）
                val link = reresolveOrNull(
                    currentRequest, requestedQuality)
                if (link != null) {
                    reresolveStage =
                        DownloadRetryLogic.STAGE_RERESOLVED
                    val actual = link.actualQuality ?: requestedQuality
                    currentRequest = currentRequest.copy(
                        url = link.url, headers = link.headers,
                        actualQuality = actual)
                    currentRow = currentRow.copy(
                        url = link.url,
                        headersJson = JSONObject(link.headers).toString(),
                        actualQuality = actual,
                        updatedAt = Instant.now().toString())
                    dao.update(currentRow)
                }
            }
            // 直链失效恢复循环：选定音质重新取链 -> 仍失效降
            // 一档再取链（自动降档关则止步直接失败），每级只试
            // 一次；成功后任务行已更新为实际可用链与实际音质。
            // 取消异常不进此循环、不会复活任务。
            while (true) {
                try {
                    downloadWithProgress(currentRow, currentRequest, file)
                    break
                } catch (e: DownloadHttpException) {
                    if (!DownloadRetryLogic.shouldAutoReresolve(
                            e.statusCode, reresolveStage, hasPluginInfo,
                            requestedQuality, autoDowngrade())
                    ) throw e
                    val quality = DownloadRetryLogic
                        .nextReresolveQuality(
                            reresolveStage, requestedQuality,
                            autoDowngrade()) ?: throw e
                    withContext(Dispatchers.IO) { file.delete() }
                    val link = reresolveOrNull(currentRequest, quality)
                        ?: throw e
                    reresolveStage++
                    val actual = link.actualQuality ?: quality
                    currentRequest = currentRequest.copy(
                        url = link.url, headers = link.headers,
                        actualQuality = actual)
                    currentRow = currentRow.copy(
                        url = link.url,
                        headersJson = JSONObject(link.headers).toString(),
                        actualQuality = actual,
                        progress = 0f, bytesDone = 0, bytesTotal = -1,
                        updatedAt = Instant.now().toString())
                    dao.update(currentRow)
                }
            }
            update(currentRow, status = "tagging", progress = 1f)
            // MV 不写音频标签，只校验非空
            if (currentRequest.isMv) require(file.length() > 0) { "MV 文件为空" }
            else tagWriter.writeTags(file, TrackMeta(
                title = currentRequest.track.title,
                artists = currentRequest.track.artists,
                album = currentRequest.track.album,
                lyricText = currentRequest.lyricText))
            // fix117 发布公共目录后入库，locator 存 Uri/公共路径；
            // fix118 设了自定义目录则落自定义
            val size = file.length()
            val locator = publish(file)
            onIngested(currentRequest, locator, size,
                file.extension.lowercase(), file)
            file.delete()
            dao.update(currentRow.copy(
                status = "done", progress = 1f, error = null,
                localPath = locator,
                bytesDone = size, bytesTotal = size,
                updatedAt = Instant.now().toString()))
        } catch (e: CancellationException) {
            // 取消（曲库页移除进行中任务）：删残留、不标 failed，
            // 任务行由 remove() 删除；必须重抛，不能吞成失败，
            // 自动重新取链也不能把已取消任务复活。
            withContext(Dispatchers.IO) { file.delete() }
            throw e
        } catch (e: Exception) {
            // 失败删残留文件：旧实现留半成品在下载目录，重试因
            // 重名避让另起「(1)」文件，残留成无任务引用的孤儿，
            // 存储统计虚高且清理功能删不到。
            withContext(Dispatchers.IO) { file.delete() }
            val message = if (e is DownloadHttpException &&
                DownloadRetryLogic.isStaleLinkStatus(e.statusCode)
            ) DownloadRetryLogic.failureMessage(
                e.statusCode, reresolveStage, hasPluginInfo,
                autoDowngrade())
            else e.message ?: e.javaClass.simpleName
            dao.update(currentRow.copy(
                status = "failed", progress = 0f, localPath = null,
                error = message,
                updatedAt = Instant.now().toString()))
        } finally {
            _active.update { it - row.id }
        }
    }

    /** 重新取链：失败返回 null 回落旧链；取消必须透传不吞。 */
    private suspend fun reresolveOrNull(
        request: DownloadRequest, quality: String,
    ): DownloadLink? = try {
        reresolve(request, quality)?.takeIf { it.url.isNotBlank() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun downloadWithProgress(
        row: DownloadTaskRow, request: DownloadRequest, file: File,
    ) {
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
            if (conn.responseCode !in 200..299)
                throw DownloadHttpException(conn.responseCode)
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
