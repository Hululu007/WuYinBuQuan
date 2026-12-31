package com.musicfusion.app.library

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.data.db.SourceRow
import com.musicfusion.app.download.DownloadRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.time.Instant
import java.util.UUID

/**
 * 本地曲库扫描导入（静态代码，未编译验证）。
 * 来源三路：MediaStore（系统媒体库，需 READ_MEDIA_AUDIO 权限）、
 * 目录递归（应用私有/用户授权目录 File）、下载完成落库（onIngested）。
 * 统一入 Recording + Source(local_file)：先按 ISRC、再按
 * 归一化歌名+歌手+时长容差匹配已有 Recording，命中只挂新来源（去重），
 * 未命中新建。locator 存 content Uri 或绝对路径，播放时 Media3 直接打开。
 */

data class AudioMeta(
    val title: String? = null,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val durationMs: Long? = null,
    val isrc: String? = null,
    /** fix149 文件实际码率 kbps（识别音质用）。 */
    val bitrateKbps: Int? = null,
)

/** 元数据读取接口：默认 MediaMetadataRetriever，jaudiotagger 接入后可替换增强。 */
interface MetadataReader {
    suspend fun read(uri: Uri): AudioMeta
    suspend fun read(file: File): AudioMeta
}

class RetrieverMetadataReader(private val context: Context) : MetadataReader {
    // MediaMetadataRetriever.close()/AutoCloseable 是 API 29 才有，minSdk 26
    // 不能用 use {}（26-28 上 NoSuchMethodError 被 runCatching 吞成空元数据）；
    // 改 try-finally + release()（全版本可用，CI 首跑前审计发现）
    override suspend fun read(uri: Uri): AudioMeta = withContext(Dispatchers.IO) {
        runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(context, uri)
                r.toMeta()
            } finally {
                r.release()
            }
        }.getOrDefault(AudioMeta())
    }

    override suspend fun read(file: File): AudioMeta = withContext(Dispatchers.IO) {
        runCatching {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(file.absolutePath)
                r.toMeta()
            } finally {
                r.release()
            }
        }.getOrDefault(AudioMeta())
    }

    private fun MediaMetadataRetriever.toMeta(): AudioMeta = AudioMeta(
        title = extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
        artists = extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
            ?.split(Regex("\\s*[/、&]\\s*"))?.filter { it.isNotBlank() } ?: emptyList(),
        album = extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM),
        durationMs = extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull(),
        bitrateKbps = extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_BITRATE)
            ?.toLongOrNull()?.let { (it / 1000).toInt() }
            ?.takeIf { it in 32..2000 },
        // ISRC 无标准 METADATA_KEY，jaudiotagger 步补读；此处留空走模糊匹配
        isrc = null,
    )
}

/**
 * fix241 带文件键集合：MediaStore 与目录直扫两路会扫到
 * 同一文件，三路汇总按文件键并集计数，2 个文件不再报
 * 共 4 首合并 4。键为文件路径（SAF 树为文档 id）。
 */
data class ScanReport(
    val scanned: Int, val added: Int, val merged: Int,
    val skipped: Int,
    val scannedKeys: Set<String> = emptySet(),
    val addedKeys: Set<String> = emptySet(),
    val mergedKeys: Set<String> = emptySet(),
)

class LocalLibraryImporter(
    private val context: Context,
    private val database: AppDatabase,
    private val metadata: MetadataReader = RetrieverMetadataReader(context),
) {
    private val audioExts = setOf("mp3", "flac", "m4a", "aac", "ogg", "opus", "wav", "ape", "wma")

    /** MediaStore 扫描：系统音乐库全量（权限由 UI 层申请后调用）。 */
    suspend fun scanMediaStore(): ScanReport = withContext(Dispatchers.IO) {
        var scanned = 0; var added = 0; var merged = 0; var skipped = 0
        val scannedKeys = mutableSetOf<String>()
        val addedKeys = mutableSetOf<String>()
        val mergedKeys = mutableSetOf<String>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.MIME_TYPE,
            // fix241 文件路径作去重键（与目录直扫绝对路径同口径）
            MediaStore.Audio.Media.DATA,
        )
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, projection,
            "${MediaStore.Audio.Media.IS_MUSIC} != 0", null,
            "${MediaStore.Audio.Media.TITLE} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                scanned++
                val id = cursor.getLong(0)
                val uri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
                val meta = AudioMeta(
                    title = cursor.getString(1),
                    artists = cursor.getString(2)
                        ?.split(Regex("\\s*[/、&]\\s*"))?.filter { it.isNotBlank() }
                        ?: emptyList(),
                    album = cursor.getString(3),
                    durationMs = cursor.getLong(4).takeIf { it > 0 },
                )
                val key = cursor.getString(7)?.takeIf { it.isNotBlank() }
                    ?: uri.toString()
                scannedKeys += key
                when (ingest(uri.toString(), meta, cursor.getLong(5),
                    cursor.getString(6)?.substringAfterLast('/'))) {
                    IngestResult.ADDED -> { added++; addedKeys += key }
                    IngestResult.MERGED -> { merged++; mergedKeys += key }
                    IngestResult.SKIPPED -> skipped++
                }
            }
        }
        ScanReport(scanned, added, merged, skipped,
            scannedKeys, addedKeys, mergedKeys)
    }

    /** 目录递归扫描（下载目录/用户选定目录的 File 形态；SAF Uri 树后续步）。 */
    suspend fun scanDirectory(dir: File): ScanReport = withContext(Dispatchers.IO) {
        var scanned = 0; var added = 0; var merged = 0; var skipped = 0
        val scannedKeys = mutableSetOf<String>()
        val addedKeys = mutableSetOf<String>()
        val mergedKeys = mutableSetOf<String>()
        dir.walkTopDown()
            .filter { it.isFile && it.extension.lowercase() in audioExts }
            .forEach { file ->
                scanned++
                val meta = metadata.read(file).withFilenameFallback(file)
                scannedKeys += file.absolutePath
                when (ingest(file.absolutePath, meta, file.length(),
                    file.extension.lowercase())) {
                    IngestResult.ADDED -> {
                        added++; addedKeys += file.absolutePath
                    }
                    IngestResult.MERGED -> {
                        merged++; mergedKeys += file.absolutePath
                    }
                    IngestResult.SKIPPED -> skipped++
                }
            }
        ScanReport(scanned, added, merged, skipped,
            scannedKeys, addedKeys, mergedKeys)
    }

    /**
     * fix118 SAF 自定义下载目录递归扫描：MediaStore 未必收录
     * 自定义目录文件，扫描本地时一并走 tree 子文档递归，
     * 音频文件按 document Uri locator 入库（去重同 ingest）。
     */
    suspend fun scanTree(treeUri: String): ScanReport =
        withContext(Dispatchers.IO) {
            var scanned = 0; var added = 0
            var merged = 0; var skipped = 0
            val scannedKeys = mutableSetOf<String>()
            val addedKeys = mutableSetOf<String>()
            val mergedKeys = mutableSetOf<String>()
            val tree = Uri.parse(treeUri)
            val stack = ArrayDeque<String>()
            stack.add(DocumentsContract.getTreeDocumentId(tree))
            while (stack.isNotEmpty()) {
                val parentId = stack.removeLast()
                val childrenUri = DocumentsContract
                    .buildChildDocumentsUriUsingTree(tree, parentId)
                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                    DocumentsContract.Document.COLUMN_SIZE,
                )
                context.contentResolver.query(
                    childrenUri, projection, null, null, null,
                )?.use { cursor ->
                    while (cursor.moveToNext()) {
                        val docId = cursor.getString(0) ?: continue
                        val name = cursor.getString(1).orEmpty()
                        val mime = cursor.getString(2).orEmpty()
                        if (mime == DocumentsContract.Document
                                .MIME_TYPE_DIR) {
                            stack.add(docId)
                            continue
                        }
                        val ext = name.substringAfterLast('.', "")
                            .lowercase()
                        if (ext !in audioExts) continue
                        scanned++
                        val docUri = DocumentsContract
                            .buildDocumentUriUsingTree(tree, docId)
                        val meta = metadata.read(docUri)
                            .withFilenameFallback(name)
                        scannedKeys += docId
                        when (ingest(docUri.toString(), meta,
                            if (cursor.isNull(3)) null
                            else cursor.getLong(3), ext)) {
                            IngestResult.ADDED -> {
                                added++; addedKeys += docId
                            }
                            IngestResult.MERGED -> {
                                merged++; mergedKeys += docId
                            }
                            IngestResult.SKIPPED -> skipped++
                        }
                    }
                }
            }
            ScanReport(scanned, added, merged, skipped,
            scannedKeys, addedKeys, mergedKeys)
        }

    /**
     * 下载完成落库（LocalDownloader.onIngested 实现）：
     * 以下载请求元数据为准（插件侧更全），文件元数据只补时长。
     */
    suspend fun onDownloadIngested(
        request: DownloadRequest, locator: String,
        sizeBytes: Long, format: String, metaFile: File,
    ) {
        val fileMeta = metadata.read(metaFile)
        val meta = AudioMeta(
            title = request.track.title,
            artists = request.track.artists,
            album = request.track.album,
            durationMs = request.track.durationMs ?: fileMeta.durationMs,
        )
        ingest(
            locator = locator,
            meta = meta,
            sizeBytes = sizeBytes,
            format = format,
            preferredRecordingId = request.track.recordingId,
            coverUrl = request.coverUrl,
            kind = if (request.isMv) "mv" else "local_file",
            pluginId = request.sourceLabel ?: request.pluginId,
            // fix149 实际档优先，文件码率兜底识别
            quality = request.actualQuality ?: request.quality
                ?: fileMeta.bitrateKbps?.let { "${it}k" },
            rawJson = request.mvMetaJson,
        )
    }

    private enum class IngestResult { ADDED, MERGED, SKIPPED }

    private suspend fun ingest(
        locator: String,
        meta: AudioMeta,
        sizeBytes: Long?,
        format: String?,
        preferredRecordingId: String? = null,
        coverUrl: String? = null,
        kind: String = "local_file",
        pluginId: String? = null,
        quality: String? = null,
        rawJson: String? = null,
    ): IngestResult {
        val title = meta.title?.takeIf { it.isNotBlank() } ?: return IngestResult.SKIPPED
        val now = Instant.now().toString()
        val existingSource = database.sources().byKindLocator(kind, locator)
        // fix259 同文件规范键优先：下载/扫描 locator 形态不同
        // 也命中同一条记录，不再同文件两条
        val fileMatch = if (kind == "local_file")
            findByFileKey(locator, sizeBytes) else null
        val matched = fileMatch?.let {
            database.recordings().byId(it.recordingId) }
            ?: preferredRecordingId?.let { database.recordings().byId(it) }
            ?: meta.isrc?.let { database.recordings().byIsrc(it) }
            ?: matchByTitleArtist(title, meta)
        val recording = matched ?: RecordingRow(
            id = stableId("recording:$locator"),
            title = title,
            artistsJson = JSONArray(meta.artists).toString(),
            album = meta.album,
            durationMs = meta.durationMs,
            isrc = meta.isrc,
            coverUrl = coverUrl,
            createdAt = now, updatedAt = now,
        ).also { database.recordings().upsert(it) }
        database.sources().upsert(
            SourceRow(
                id = existingSource?.id ?: stableId("source:$kind:$locator"),
                recordingId = recording.id,
                kind = kind,
                locator = locator,
                pluginId = pluginId,
                quality = quality ?: meta.bitrateKbps?.let { "${it}k" },
                rawJson = rawJson,
                format = format,
                sizeBytes = sizeBytes,
                availability = "available",
                createdAt = existingSource?.createdAt ?: now,
                updatedAt = now,
            ),
        )
        return if (matched != null || existingSource != null)
            IngestResult.MERGED else IngestResult.ADDED
    }

    /** 模糊匹配：归一化歌名+首位歌手相同且时长差 <=4s（或任一时长未知）。 */
    private suspend fun matchByTitleArtist(title: String, meta: AudioMeta): RecordingRow? {
        val escaped = title.replace("\\", "\\\\")
            .replace("%", "\\%").replace("_", "\\_")
        val candidates = database.recordings().search(escaped)
        val wantTitle = normalize(title)
        val wantArtist = normalize(meta.artists.firstOrNull().orEmpty())
        return candidates.firstOrNull { row ->
            if (normalize(row.title) != wantTitle) return@firstOrNull false
            val rowArtists = runCatching {
                val arr = JSONArray(row.artistsJson)
                (0 until arr.length()).map { arr.optString(it) }
            }.getOrDefault(emptyList())
            val artistOk = wantArtist.isEmpty() ||
                rowArtists.any { normalize(it) == wantArtist }
            val durationOk = meta.durationMs == null || row.durationMs == null ||
                kotlin.math.abs(meta.durationMs - row.durationMs) <= 4_000
            artistOk && durationOk
        }
    }

    private fun AudioMeta.withFilenameFallback(file: File): AudioMeta =
        withFilenameFallback(file.name)

    private fun AudioMeta.withFilenameFallback(name: String): AudioMeta {
        if (!title.isNullOrBlank()) return this
        // "歌手 - 歌名" 文件名解析兜底
        val base = name.substringBeforeLast('.')
        val parts = base.split(" - ", limit = 2)
        return if (parts.size == 2)
            copy(title = parts[1].trim(), artists = listOf(parts[0].trim()))
        else copy(title = base)
    }

    /** fix259 按规范键找已有 local_file 来源（次级键文件名+大小兜底）。 */
    private suspend fun findByFileKey(
        locator: String, sizeBytes: Long?,
    ): SourceRow? {
        val key = LocalFileKey.canonical(locator, resolveDataPath(locator))
        val nameKey = LocalFileKey.nameSizeKey(locator, sizeBytes)
        val locals = database.sources().listAll()
            .filter { it.kind == "local_file" }
        return locals.firstOrNull {
            LocalFileKey.canonical(it.locator,
                resolveDataPath(it.locator)) == key
        } ?: nameKey?.let { nk ->
            locals.firstOrNull {
                LocalFileKey.nameSizeKey(it.locator, it.sizeBytes) == nk
            }
        }
    }

    /** content Uri 解析真实路径（MediaStore DATA 列），失败回 null。 */
    private fun resolveDataPath(locator: String): String? {
        if (!locator.startsWith("content://")) return null
        return runCatching {
            context.contentResolver.query(
                Uri.parse(locator),
                arrayOf(MediaStore.MediaColumns.DATA),
                null, null, null,
            )?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0)
                else null
            }
        }.getOrNull()
    }

    /**
     * fix259 存量去重合并：规范键或同名同大小任一命中
     * （并集分组，与 ingest 双键口径一致）多 Recording 合并一条，
     * 收藏/歌单/歌词引用迁移到保留条（引用多者优先保留，
     * 其次最早创建），重复来源行删除，被合并 id 记墓碑
     * 供同步上行 deleted 修正服务器本地清单数。
     * 返回合并掉的记录数。
     */
    suspend fun dedupeLocalDuplicates(): Int =
        withContext(Dispatchers.IO) {
            val locals = database.sources().listAll()
                .filter { it.kind == "local_file" }
            // fix259 小修 并集分组：content Uri 无 DATA 路径时
            // 规范键与扫描 path 对不上，靠同名同大小次级键认出
            // 同一文件（《画中仙》存量两条），与 ingest 口径一致
            val groups = LocalFileKey.duplicateGroups(
                locals,
                canonicalKey = {
                    LocalFileKey.canonical(it.locator,
                        resolveDataPath(it.locator))
                },
                nameSizeKey = {
                    LocalFileKey.nameSizeKey(it.locator, it.sizeBytes)
                },
            ).filter { rows ->
                rows.map { it.recordingId }.distinct().size > 1
            }
            var mergedCount = 0
            val tombstones = loadMergeTombstones()
            for (rows in groups) {
                val recIds = rows.map { it.recordingId }.distinct()
                val favorites = database.favorites().listAll()
                val items = database.playlists().listAllItems()
                val recRows = database.recordings().listAll()
                    .filter { it.id in recIds }
                val keepId = recIds.sortedWith(
                    compareByDescending<String> { id ->
                        favorites.count { it.recordingId == id } +
                            items.count { it.recordingId == id }
                    }.thenBy { id ->
                        recRows.firstOrNull { it.id == id }
                            ?.createdAt.orEmpty()
                    },
                ).firstOrNull() ?: continue
                for (dupId in recIds - keepId) {
                    // 收藏迁移
                    favorites.filter { it.recordingId == dupId }
                        .forEach { fav ->
                            database.favorites().add(
                                fav.copy(recordingId = keepId))
                            database.favorites()
                                .remove(fav.userId, dupId)
                        }
                    // 歌单条目迁移（同歌单已有保留条则只删重复）
                    items.filter { it.recordingId == dupId }
                        .forEach { item ->
                            val exists = items.any {
                                it.playlistId == item.playlistId &&
                                    it.recordingId == keepId
                            }
                            if (!exists) {
                                database.playlists().upsertItem(
                                    item.copy(recordingId = keepId))
                            }
                            database.playlists()
                                .deleteItem(item.playlistId, dupId)
                        }
                    // 歌词迁移（保留条无歌词时）
                    val dupLyric = database.lyrics()
                        .ofRecording(dupId)
                    if (dupLyric != null &&
                        database.lyrics().ofRecording(keepId) == null
                    ) {
                        database.lyrics().upsert(
                            dupLyric.copy(recordingId = keepId))
                    }
                    // 来源行：重复文件的来源删掉，其余来源改挂保留条
                    database.sources().ofRecording(dupId)
                        .forEach { src ->
                            if (src.kind == "local_file" &&
                                rows.any { it.id == src.id }
                            ) {
                                database.sources().deleteById(src.id)
                            } else {
                                database.sources().upsert(
                                    src.copy(recordingId = keepId))
                            }
                        }
                    database.recordings().deleteById(dupId)
                    tombstones[dupId] = Instant.now().toString()
                    mergedCount++
                }
            }
            if (mergedCount > 0) saveMergeTombstones(tombstones)
            mergedCount
        }

    private suspend fun loadMergeTombstones(): MutableMap<String, String> {
        val raw = database.settings().get(KEY_MERGE_TOMBSTONES)
            ?: return mutableMapOf()
        return runCatching {
            val obj = org.json.JSONObject(raw)
            obj.keys().asSequence()
                .associateWith { obj.optString(it) }
                .filterValues { it.isNotBlank() }
                .toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    private suspend fun saveMergeTombstones(
        map: Map<String, String>,
    ) {
        database.settings().put(
            com.musicfusion.app.data.db.AppSettingRow(
                KEY_MERGE_TOMBSTONES,
                org.json.JSONObject(map).toString()))
    }

    private fun normalize(s: String): String =
        s.lowercase().replace(Regex("[\\s\\p{Punct}]+"), "")

    private fun stableId(seed: String): String =
        UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()

    companion object {
        /** fix259 本地合并墓碑设置键（SyncManager 同步上行）。 */
        const val KEY_MERGE_TOMBSTONES = "local-merge-tombstones"
    }
}
