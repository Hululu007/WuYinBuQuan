package com.musicfusion.app.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 服务端 API 客户端（静态代码，未编译验证；端点联调待服务端验证脚本通过后）。
 * HttpURLConnection + org.json，无新依赖。端点约定（与服务端并行实现）：
 * - GET  /health
 * - POST /api/auth/login {username,password} -> {ok,token,user:{id,username,role}}
 * - POST /api/sync {recordings,sources,playlists,favorites,history,cursor}
 *        -> SyncPullResponse {recordings,sources,playlists,favorites,history,
 *           cursor,pendingMatches}，envelope={entity,version,updatedAt,deleted?}
 * - POST /api/downloads 同 protocol CreateDownloadTaskRequest
 *   （target="nas" 音频入库 / "mv" MV 入库二期）
 * - GET  /api/mv?q=&limit= NAS MV 库列表（mvSources 附 streamUrl 与探测元数据）
 * - GET  /api/plugins -> {ok,plugins:[PluginView]}（清单同步，见 PluginManifestSync）
 * - POST /api/plugins 登记/upsert 清单；PATCH /api/plugins/:id 部分更新（含 enabled）
 * - POST /api/karaoke/recordings?title=&format=wav&... 原始音频字节上传
 *   K 歌录音；GET 列表、DELETE /:id 删除（私人数据，Bearer 鉴权）
 * - 电台录制（radio-recordings.ts，私人数据 requireUser，他人 404）：
 *   POST /api/radio/recordings 立即/定时创建（201 {ok,recording}）；
 *   GET 列表 {ok,recordings}、GET /:id 详情、POST /:id/stop 停止、
 *   DELETE /:id 删除（录制中 409）；回放 GET|HEAD /:id/stream
 *   （playbackUrl 相对路径，Range，带 Bearer 头，见 RadioPlayer）
 * - 三期扫码点歌信令（server/src/signaling.ts，host 侧）：
 *   POST /api/karaoke/rooms 建房（Bearer 鉴权）；
 *   POST /api/karaoke/rooms/:id/join 以 host 角色加入（验 hostToken）；
 *   POST/GET /api/karaoke/rooms/:id/signals 发/轮询信令（memberToken）；
 *   POST .../heartbeat、GET /api/karaoke/rooms/:id 查房、
 *   DELETE /api/karaoke/rooms/:id?hostToken= 关房。
 * 响应兼容两种包裹：顶层字段直出，或 {ok:true,data:{...}}。
 * 错误分类：UNREACHABLE（网络不可达）/ AUTH（401/403）/ SERVER（其余）；
 * httpStatus 保留原始状态码（信令需区分 404 房不存在/成员不存在、
 * 409 host 已有、410 房过期，kind 粒度不够）。
 */
enum class ServerErrorKind { UNREACHABLE, AUTH, SERVER }

class ServerException(
    val kind: ServerErrorKind,
    message: String,
    cause: Throwable? = null,
    /** 原始 HTTP 状态码，网络层错误为 null。 */
    val httpStatus: Int? = null,
) : Exception(message, cause)

data class LoginResult(
    val token: String,
    val userId: String,
    val username: String,
    val role: String,
)

/** 服务端插件清单条目（plugins.ts PluginView；本体仍在客户端执行）。 */
data class RemotePlugin(
    val id: String,
    val name: String,
    val version: String,
    val format: String,
    val author: String? = null,
    val description: String? = null,
    val sourceUrl: String? = null,
    val capabilities: List<String> = emptyList(),
    val enabled: Boolean = true,
    val updatedAt: String = "",
)

/** 服务端 NAS MV 来源（GET /api/mv 的 mvSources 条目，含 ffprobe 元数据）。 */
data class NasMvSource(
    val id: String,
    val locator: String,
    val format: String? = null,
    val streamUrl: String,
    val quality: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val hasAudioTrack: Boolean? = null,
    val durationMs: Long? = null,
    val offsetMs: Long? = null,
    val alignConfidence: Double? = null,
    val availability: String = "available",
)

/** 信令房间成员（signaling.ts memberView，不含 memberToken）。 */
data class KaraokeMemberInfo(
    val memberId: String,
    val nickname: String,
    /** host / mic / remote。 */
    val role: String,
    val online: Boolean = false,
    val joinedAt: String = "",
)

/** 信令房间视图（signaling.ts roomView，不回令牌）。 */
data class KaraokeRoomInfo(
    val roomId: String,
    val expiresAt: String = "",
    val memberCount: Int = 0,
    val onlineCount: Int = 0,
    val members: List<KaraokeMemberInfo> = emptyList(),
)

/**
 * 建房结果：joinPath 为相对路径（/karaoke/join?room=&token=），
 * 客户端拼服务端 origin 得完整 joinUrl 进二维码；joinUrl 字段
 * 服务端目前同 joinPath（相对路径别名），不要直接当完整 URL 用。
 * hostToken 只给建房的电视、不进二维码。
 */
data class KaraokeRoomCreated(
    val room: KaraokeRoomInfo,
    val joinToken: String,
    val hostToken: String,
    val joinPath: String,
    val joinUrl: String,
)

/** 加入房间结果：memberToken 为后续信令收发/心跳/查房凭据。 */
data class KaraokeJoinResult(
    val member: KaraokeMemberInfo,
    val memberToken: String,
    val room: KaraokeRoomInfo,
)

/**
 * 一条信令（signaling.ts KaraokeSignalView）：to 为 memberId /
 * "host" / "*"（广播）；type 为 offer/answer/ice/bye/queue；
 * payload 为 JSON 对象（queue 契约见 protocol KaraokeQueueSignalPayload，
 * bye 可无 payload 故可空；非对象 payload 容错为 null）。
 */
data class KaraokeSignalInfo(
    val seq: Long,
    val from: String,
    val fromNickname: String = "",
    val fromRole: String = "",
    val to: String = "",
    val type: String,
    val payload: JSONObject? = null,
    val createdAt: String = "",
)

/**
 * 轮询结果：nextSince 为下次轮询游标（服务端 lastSeq 与入参
 * since 取大）；truncated=true 表示信箱超限丢弃过信令
 * （host 应重播队列 state 兜底）；轮询兼作心跳保活。
 */
data class KaraokePollResult(
    val signals: List<KaraokeSignalInfo>,
    val nextSince: Long,
    val truncated: Boolean = false,
    val roomExpiresAt: String = "",
)

/** 心跳结果（轮询/发信令已自动保活，心跳供只点歌不轮询端）。 */
data class KaraokeHeartbeatResult(
    val member: KaraokeMemberInfo? = null,
    val roomExpiresAt: String = "",
    val heartbeatIntervalMs: Long = 0,
)

/** 服务端有 MV 来源的 Recording（GET /api/mv 条目）。 */
data class NasMvRecording(
    val id: String,
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    val mvSources: List<NasMvSource>,
    val hasAvailableNasAudio: Boolean = false,
)

/**
 * 电台录制视图（protocol RadioRecording / radio-recordings.ts
 * RadioRecordingView 同形；包络 {ok,recording} / {ok,recordings}）。
 * status: scheduled/recording/done/failed/cancelled（未知值原样保留，
 * UI 按未知状态展示，不臆测）；playbackUrl 为相对路径
 * /api/radio/recordings/:id/stream，拼服务端 origin + Bearer 头播放，
 * scheduled/recording 时服务端 409、cancelled/无文件 404，
 * failed 但有部分文件（sizeBytes>0）可播。
 */
data class RadioRecordingInfo(
    val id: String,
    val ownerId: String = "",
    val stationName: String? = null,
    val streamUrl: String = "",
    val title: String? = null,
    val status: String = "",
    /** 计划开始（ISO；立即录制为创建时间）。 */
    val startAt: String = "",
    val startedAt: String? = null,
    val endedAt: String? = null,
    /** 实际已录时长秒（终态落定，录制中缺省）。 */
    val durationSec: Int? = null,
    val plannedDurationSec: Int = 0,
    val sizeBytes: Long = 0,
    val format: String? = null,
    val contentType: String? = null,
    /** ICY StreamTitle 最近值（流带 icy-metaint 时捕获）。 */
    val nowPlaying: String? = null,
    /** 失败原因 / 截断标注（超大小上限 done 且含 truncated）。 */
    val error: String? = null,
    val playbackUrl: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
) {
    val isActive: Boolean get() = status == "scheduled" || status == "recording"
    /** 可回放：done，或 failed 但留有部分文件。 */
    val isPlayable: Boolean
        get() = playbackUrl.isNotBlank() &&
            (status == "done" || (status == "failed" && sizeBytes > 0))
}

/** 识曲引擎状态（GET /api/recognition/engine）。 */
data class RecognitionProviderInfo(
    val id: String, val label: String,
    val configured: Boolean, val available: Boolean,
    val experimental: Boolean = false, val message: String = "",
)

data class RecognitionEngineInfo(
    val configured: Boolean,
    val available: Boolean,
    val name: String? = null,
    val message: String = "",
    /** fix172 多平台状态；空=服务端未更新到多平台版。 */
    val providers: List<RecognitionProviderInfo> = emptyList(),
)
data class RecognitionCandidateInfo(
    val title: String, val artists: List<String>,
    val album: String? = null, val confidence: Double = 0.0,
    /** fix172 识别来源平台。 */
    val provider: String? = null,
)
data class RecognitionTaskInfo(
    val id: String, val status: String,
    val candidates: List<RecognitionCandidateInfo> = emptyList(),
    val message: String? = null, val error: String? = null,
)

/** fix181 /health 自报服务器版本（旧服务端无此字段为空串）。 */
/**
 * fix245 服务器同步计数（核心字段 -1 视为拉取失败）。
 * fix246 扩展本地清单数/下载记录数/NAS 文件数：旧服务端
 * 无此字段为 null，界面明示暂未获取不造假。
 */
data class ServerSyncCounts(
    val playlistCount: Int,
    val favoriteCount: Int,
    val nasTrackCount: Int,
    val localListCount: Int? = null,
    val downloadRecordCount: Int? = null,
    val nasFileCount: Int? = null,
)

data class ServerHealthInfo(
    val version: String = "",
    val fix: String = "",
    val commit: String = "",
    /** fix256 小修 服务器声明的最低支持客户端版本（旧版空）。 */
    val minClientVersion: String = "",
)

class ServerClient(
    baseUrl: String,
    private val token: String? = null,
) {
    private val base = baseUrl.trim().trimEnd('/')

    /** 连接测试：GET /health，2xx 即通；不可达返回 false 不抛错。 */
    suspend fun health(): Boolean = healthInfo() != null

    /** fix181 服务器版本门禁：读 /health 自报版本，旧版无字段返回空串。 */
    suspend fun healthInfo(
        readTimeoutMs: Int = 5_000,
    ): ServerHealthInfo? = runCatching {
        val json = request(
            "GET", "/health", body = null, auth = false,
            readTimeoutMs = readTimeoutMs,
        )
        ServerHealthInfo(
            version = json.optString("version"),
            fix = json.optString("fix"),
            commit = json.optString("commit"),
            minClientVersion = json.optString("minClientVersion"),
        )
    }.getOrNull()

    suspend fun login(username: String, password: String): LoginResult {
        val body = JSONObject()
            .put("username", username)
            .put("password", password)
        val json = request("POST", "/api/auth/login", body, auth = false)
        val token = json.optString("token").takeIf { it.isNotBlank() }
            ?: throw ServerException(ServerErrorKind.SERVER, "登录响应缺少 token")
        val user = json.optJSONObject("user") ?: JSONObject()
        return LoginResult(
            token = token,
            userId = user.optString("id"),
            username = user.optString("username", username),
            role = user.optString("role", "user"),
        )
    }

    /** 同步 push/pull 一体：请求体为 SyncPushRequest 形状，返回 SyncPullResponse JSON。 */
    /** fix183 云端加密备份：只上传客户端加密密文，服务端不见明文。 */
    suspend fun putCloudBackup(ciphertext: String): JSONObject =
        request("PUT", "/api/cloud-backup",
            JSONObject().put("ciphertext", ciphertext),
            auth = true, readTimeoutMs = 30_000)

    suspend fun getCloudBackup(): JSONObject =
        request("GET", "/api/cloud-backup", body = null,
            auth = true, readTimeoutMs = 30_000)

    /** fix245/246 服务器同步计数（歌单/收藏/本地清单/NAS曲库/下载记录）。 */
    suspend fun syncCounts(): ServerSyncCounts? = runCatching {
        val json = request(
            "GET", "/api/sync/counts", body = null, auth = true,
            readTimeoutMs = 10_000)
        ServerSyncCounts(
            playlistCount = json.optInt("playlistCount", -1),
            favoriteCount = json.optInt("favoriteCount", -1),
            nasTrackCount = json.optInt("nasTrackCount", -1),
            localListCount = if (json.has("localListCount"))
                json.optInt("localListCount", -1)
                    .takeIf { it >= 0 } else null,
            downloadRecordCount =
                if (json.has("downloadRecordCount"))
                    json.optInt("downloadRecordCount", -1)
                        .takeIf { it >= 0 } else null,
            nasFileCount = if (json.has("nasFileCount"))
                json.optInt("nasFileCount", -1)
                    .takeIf { it >= 0 } else null,
        ).takeIf {
            it.playlistCount >= 0 && it.favoriteCount >= 0 &&
                it.nasTrackCount >= 0
        }
    }.getOrNull()

    suspend fun sync(pushBody: JSONObject): JSONObject =
        request("POST", "/api/sync", pushBody, auth = true, readTimeoutMs = 30_000)

    /**
     * NAS 下载入库：CreateDownloadTaskRequest，返回服务端任务 JSON（含 id/status）。
     * target="nas" 音频入库；target="mv" MV 入库（二期，落 kind='mv' 来源，
     * recordingId/songDurationMs/mvMeta 供服务端挂载与 offset 粗估）。
     */
    suspend fun createDownloadTask(
        url: String,
        headers: Map<String, String>,
        title: String,
        artists: List<String>,
        album: String? = null,
        coverUrl: String? = null,
        isrc: String? = null,
        target: String = "nas",
        recordingId: String? = null,
        songDurationMs: Long? = null,
        mvMeta: JSONObject? = null,
        lyricsLinesJson: String? = null,
        /** fix88 音频实际音质档 wire 值（地址已按档取链，服务端记录展示）。 */
        quality: String? = null,
        /** fix176 来源子分类（判重来源维度）。 */
        sourceLabel: String? = null,
    ): JSONObject {
        val body = JSONObject()
            .put("target", target)
            .put("url", url)
            .put("title", title)
            .put("artists", JSONArray(artists))
        if (headers.isNotEmpty()) body.put("headers", JSONObject(headers))
        album?.let { body.put("album", it) }
        coverUrl?.let { body.put("coverUrl", it) }
        isrc?.let { body.put("isrc", it) }
        recordingId?.let { body.put("recordingId", it) }
        songDurationMs?.let { body.put("songDurationMs", it) }
        // fix48 下载前判重时长（歌名+歌手+时长±3s）
        songDurationMs?.let { body.put("durationMs", it) }
        mvMeta?.let { body.put("mv", it) }
        quality?.let { body.put("quality", it) }
        sourceLabel?.takeIf { it.isNotBlank() }
            ?.let { body.put("sourceLabel", it) }
        // fix50：随下载任务带歌词入库（LyricLine[] -> {lines}）
        lyricsLinesJson?.let { json ->
            runCatching { JSONArray(json) }.getOrNull()
                ?.takeIf { it.length() > 0 }
                ?.let { body.put("lyrics", JSONObject().put("lines", it)) }
        }
        return request("POST", "/api/downloads", body, auth = true)
    }

    /** fix170 删除 NAS 曲库文件（服务端真删文件+墓碑）。 */
    suspend fun deleteLibraryRecording(recordingId: String): JSONObject =
        request(
            "DELETE",
            "/api/library/recordings/" + encodeSegment(recordingId),
            body = null, auth = true,
        )

    /** NAS 下载任务列表（GET /api/downloads，fix43 跟踪进度/结果）。 */
    suspend fun listDownloadTasks(): List<JSONObject> {
        val json = request("GET", "/api/downloads", body = null, auth = true)
        val arr = json.optJSONArray("tasks") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /** NAS 下载失败重试（POST /api/downloads/{id}/retry，仅 failed）。 */
    suspend fun retryDownloadTask(serverTaskId: String): JSONObject =
        request(
            "POST",
            "/api/downloads/" +
                java.net.URLEncoder.encode(serverTaskId, "UTF-8")
                    .replace("+", "%20") + "/retry",
            body = JSONObject(), auth = true,
        )

    /**
     * NAS 曲库全量（GET /api/library，fix45）：recordings 附 sources，
     * 客户端只镜像 nas_file 来源进本地表供 NAS 页/搜索/播放。
     */
    suspend fun listLibrary(): List<JSONObject> {
        val json = request("GET", "/api/library", body = null, auth = true,
            readTimeoutMs = 30_000)
        val arr = json.optJSONArray("recordings") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
    }

    /** NAS 库内歌词（GET /api/lyrics/:id，fix50）；无歌词 404 回 null。 */
    suspend fun getLyrics(recordingId: String): String? {
        val json = runCatching {
            request("GET", "/api/lyrics/" +
                java.net.URLEncoder.encode(recordingId, "UTF-8")
                    .replace("+", "%20"), body = null, auth = true)
        }.getOrNull() ?: return null
        val lines = json.optJSONArray("lines") ?: return null
        return if (lines.length() == 0) null else lines.toString()
    }

    /** 回存歌词到 NAS（PUT /api/lyrics/:id，fix50 存量补齐）。 */
    suspend fun putLyrics(recordingId: String, linesJson: String): Boolean =
        runCatching {
            request("PUT", "/api/lyrics/" +
                java.net.URLEncoder.encode(recordingId, "UTF-8")
                    .replace("+", "%20"),
                JSONObject().put("lines", JSONArray(linesJson)), auth = true)
            true
        }.getOrDefault(false)

    /** NAS MV 库列表（GET /api/mv，只读放行；q 按歌名/歌手/专辑包含匹配）。 */
    suspend fun listMv(query: String = "", limit: Int = 200): List<NasMvRecording> {
        val q = java.net.URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val json = request("GET", "/api/mv?q=$q&limit=$limit", body = null, auth = true)
        val arr = json.optJSONArray("recordings") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val artistsArr = o.optJSONArray("artists")
            val sourcesArr = o.optJSONArray("mvSources") ?: JSONArray()
            NasMvRecording(
                id = o.optString("id"),
                title = o.optString("title"),
                artists = if (artistsArr == null) emptyList()
                    else (0 until artistsArr.length()).map { artistsArr.optString(it) },
                album = o.optString("album").takeIf { it.isNotBlank() },
                durationMs = if (o.isNull("durationMs")) null
                    else o.optLong("durationMs").takeIf { it > 0 },
                coverUrl = o.optString("coverUrl").takeIf { it.isNotBlank() },
                mvSources = (0 until sourcesArr.length()).mapNotNull { j ->
                    val src = sourcesArr.optJSONObject(j) ?: return@mapNotNull null
                    NasMvSource(
                        id = src.optString("id"),
                        locator = src.optString("locator"),
                        format = src.optString("format").takeIf { it.isNotBlank() },
                        streamUrl = src.optString("streamUrl"),
                        quality = src.optString("quality").takeIf { it.isNotBlank() },
                        width = if (src.isNull("width")) null else src.optInt("width"),
                        height = if (src.isNull("height")) null else src.optInt("height"),
                        hasAudioTrack = if (src.isNull("hasAudioTrack")) null
                            else src.optBoolean("hasAudioTrack"),
                        durationMs = if (src.isNull("durationMs")) null
                            else src.optLong("durationMs").takeIf { it > 0 },
                        offsetMs = if (src.isNull("offsetMs")) null
                            else src.optLong("offsetMs"),
                        alignConfidence = if (src.isNull("alignConfidence")) null
                            else src.optDouble("alignConfidence"),
                        availability = src.optString("availability", "available"),
                    )
                },
                hasAvailableNasAudio = o.optBoolean("hasAvailableNasAudio", false),
            )
        }.filter { it.id.isNotBlank() && it.mvSources.isNotEmpty() }
    }

    /** 拉取服务端插件清单（多端同步用）。 */
    suspend fun listPlugins(): List<RemotePlugin> {
        val json = request("GET", "/api/plugins", body = null, auth = true)
        val arr = json.optJSONArray("plugins") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val caps = o.optJSONArray("capabilities")
            RemotePlugin(
                id = o.optString("id"),
                name = o.optString("name"),
                version = o.optString("version"),
                format = o.optString("format", "musicfree"),
                author = o.optString("author").takeIf { it.isNotBlank() },
                description = o.optString("description").takeIf { it.isNotBlank() },
                sourceUrl = o.optString("sourceUrl").takeIf { it.isNotBlank() },
                capabilities = if (caps == null) emptyList()
                    else (0 until caps.length()).map { caps.optString(it) },
                enabled = o.optBoolean("enabled", true),
                updatedAt = o.optString("updatedAt"),
            )
        }.filter { it.id.isNotBlank() }
    }

    /**
     * 登记/upsert 本地插件清单到服务端。enabled 省略时服务端保留
     * 已有启停状态（新登记默认启用），避免重登记悄悄重新启用。
     */
    suspend fun registerPlugin(plugin: RemotePlugin): JSONObject {
        val body = JSONObject()
            .put("id", plugin.id)
            .put("name", plugin.name)
            .put("version", plugin.version)
            .put("format", plugin.format)
            .put("capabilities", JSONArray(plugin.capabilities))
        plugin.author?.let { body.put("author", it) }
        plugin.description?.let { body.put("description", it) }
        plugin.sourceUrl?.let { body.put("sourceUrl", it) }
        return request("POST", "/api/plugins", body, auth = true)
    }

    /** 启停状态上行：本地开关变化时 PATCH 服务端清单。 */
    suspend fun patchPluginEnabled(pluginId: String, enabled: Boolean): JSONObject =
        request(
            "PATCH",
            "/api/plugins/" + java.net.URLEncoder.encode(pluginId, "UTF-8")
                .replace("+", "%20"),
            JSONObject().put("enabled", enabled),
            auth = true,
        )

    /**
     * 上传 K 歌录音混音文件（原始字节 + query 元数据，对齐服务端
     * recordings.ts parseRecordingUploadMeta）。mixJson 为 protocol
     * KaraokeRecordingMix JSON 字符串，可选。
     */
    suspend fun uploadKaraokeRecording(
        file: java.io.File,
        title: String,
        artists: List<String> = emptyList(),
        singer: String? = null,
        durationMs: Long? = null,
        score: Int? = null,
        grade: String? = null,
        mixJson: String? = null,
    ): JSONObject = withContext(Dispatchers.IO) {
        val query = StringBuilder()
        fun param(name: String, value: String) {
            if (query.isNotEmpty()) query.append('&')
            query.append(name).append('=')
                .append(java.net.URLEncoder.encode(value, "UTF-8")
                    .replace("+", "%20"))
        }
        param("title", title)
        param("format", file.extension.lowercase().ifBlank { "wav" })
        if (artists.isNotEmpty()) param("artists", JSONArray(artists).toString())
        singer?.let { param("singer", it) }
        durationMs?.let { param("durationMs", it.toString()) }
        score?.let { param("score", it.toString()) }
        grade?.let { param("grade", it) }
        mixJson?.let { param("mix", it) }
        val conn = try {
            (URL("$base/api/karaoke/recordings?$query").openConnection()
                as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 5_000
                readTimeout = 120_000
                doOutput = true
                setRequestProperty("Content-Type", "audio/wav")
                setRequestProperty("Accept", "application/json")
                if (!token.isNullOrBlank())
                    setRequestProperty("Authorization", "Bearer $token")
                setFixedLengthStreamingMode(file.length())
            }
        } catch (e: Exception) {
            throw ServerException(
                ServerErrorKind.UNREACHABLE, "服务端地址无效：${e.message}", e)
        }
        try {
            file.inputStream().use { input ->
                conn.outputStream.use { output -> input.copyTo(output) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream
            else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() } ?: ""
            val json = runCatching { JSONObject(text) }.getOrNull()
            when {
                status == 401 || status == 403 -> throw ServerException(
                    ServerErrorKind.AUTH,
                    errorMessage(json) ?: "认证失败（HTTP $status），请重新登录",
                    httpStatus = status)
                status !in 200..299 -> throw ServerException(
                    ServerErrorKind.SERVER,
                    errorMessage(json) ?: "录音上传失败（HTTP $status）",
                    httpStatus = status)
                json == null -> JSONObject()
                json.has("ok") && !json.optBoolean("ok") -> throw ServerException(
                    ServerErrorKind.SERVER, errorMessage(json) ?: "服务端返回失败")
                else -> json
            }
        } catch (e: ServerException) {
            throw e
        } catch (e: IOException) {
            throw ServerException(
                ServerErrorKind.UNREACHABLE, "无法连接服务端：${e.message}", e)
        } finally {
            conn.disconnect()
        }
    }

    /** fix257小修 NAS 自定义搜索推荐词（服务端 env 定制专题词）。 */
    suspend fun searchSuggestWords(): List<String> {
        val json = request(
            "GET", "/api/search/suggest-words",
            body = null, auth = true,
        )
        val arr = json.optJSONArray("words") ?: JSONArray()
        return (0 until arr.length()).mapNotNull {
            arr.optString(it).trim().takeIf { w -> w.isNotEmpty() }
        }
    }

    /** 我的 K 歌录音列表（admin 见全部，服务端口径）。 */
    suspend fun listKaraokeRecordings(limit: Int = 100): JSONArray {
        val json = request(
            "GET", "/api/karaoke/recordings?limit=$limit",
            body = null, auth = true,
        )
        return json.optJSONArray("recordings") ?: JSONArray()
    }

    suspend fun deleteKaraokeRecording(id: String): JSONObject =
        request(
            "DELETE",
            "/api/karaoke/recordings/" +
                java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20"),
            body = null, auth = true,
        )


    // ---- 电台录制（radio-recordings.ts，requireUser，他人 404） ----
    // 错误经 request() 统一抛出 ServerException 并保留 httpStatus：
    // 401 登录失效（kind=AUTH）、404 不存在/他人、409 并发超限或
    // 录制中删除、400 参数不合法，UI 据 httpStatus 分别提示。

    /**
     * 创建录制（立即/定时）：startAtIso 缺省或过去=立即，未来
     * 最多 7 天=定时。客户端先按服务端默认上限校验（durationSec
     * 整数 1..21600=6h、stationName/title ≤200、headers ≤16 条且
     * 值 ≤1024 无换行）；服务端 env 可调低上限，400 以服务端为准。
     * headers 中 Authorization/Cookie 类敏感头服务端剥离不存储，
     * 需要鉴权的流请用带 token 的 streamUrl。
     */
    suspend fun createRadioRecording(
        streamUrl: String,
        durationSec: Int,
        stationName: String? = null,
        title: String? = null,
        startAtIso: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): RadioRecordingInfo {
        val url = streamUrl.trim()
        require(url.startsWith("http://") || url.startsWith("https://")) {
            "streamUrl 须为 http/https 地址"
        }
        require(durationSec in 1..RADIO_RECORDING_MAX_DURATION_SEC) {
            "durationSec 须为 1..$RADIO_RECORDING_MAX_DURATION_SEC 秒"
        }
        require((stationName?.trim()?.length ?: 0) <= 200) {
            "stationName 最长 200 字"
        }
        require((title?.trim()?.length ?: 0) <= 200) { "title 最长 200 字" }
        require(headers.size <= 16) { "headers 最多 16 条" }
        require(headers.values.all { it.length <= 1024 && '\n' !in it && '\r' !in it }) {
            "headers 值最长 1024 字且不得含换行"
        }
        val body = JSONObject()
            .put("streamUrl", url)
            .put("durationSec", durationSec)
        stationName?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { body.put("stationName", it) }
        title?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { body.put("title", it) }
        startAtIso?.trim()?.takeIf { it.isNotEmpty() }?.let { startAt ->
            val parsedMs = runCatching {
                java.time.Instant.parse(startAt).toEpochMilli()
            }.getOrElse {
                throw IllegalArgumentException("startAt 须为 ISO 时间")
            }
            require(parsedMs <= System.currentTimeMillis() + 7L * 24 * 3600 * 1000) {
                "startAt 最多预约未来 7 天"
            }
            body.put("startAt", startAt)
        }
        if (headers.isNotEmpty()) body.put("headers", JSONObject(headers))
        val json = request("POST", "/api/radio/recordings", body, auth = true)
        return parseRadioRecording(json.optJSONObject("recording"))
            ?: throw ServerException(
                ServerErrorKind.SERVER, "创建录制响应缺少 recording")
    }

    /** 我的录制列表（admin 见全部，服务端口径；limit 服务端钳 1..500）。 */
    suspend fun listRadioRecordings(limit: Int = 100): List<RadioRecordingInfo> {
        val json = request(
            "GET", "/api/radio/recordings?limit=${limit.coerceIn(1, 500)}",
            body = null, auth = true,
        )
        val arr = json.optJSONArray("recordings") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { i ->
            parseRadioRecording(arr.optJSONObject(i))
        }
    }

    /** 录制详情（他人/不存在 404）。 */
    suspend fun getRadioRecording(id: String): RadioRecordingInfo {
        val json = request(
            "GET", "/api/radio/recordings/${encodeSegment(id)}",
            body = null, auth = true,
        )
        return parseRadioRecording(json.optJSONObject("recording"))
            ?: throw ServerException(
                ServerErrorKind.SERVER, "录制详情响应缺少 recording")
    }

    /**
     * 停止录制：scheduled→cancelled，recording→done 保留已录部分，
     * 终态幂等回当前视图。
     */
    suspend fun stopRadioRecording(id: String): RadioRecordingInfo {
        val json = request(
            "POST", "/api/radio/recordings/${encodeSegment(id)}/stop",
            JSONObject(), auth = true,
        )
        return parseRadioRecording(json.optJSONObject("recording"))
            ?: throw ServerException(
                ServerErrorKind.SERVER, "停止录制响应缺少 recording")
    }

    /** 删除录制（文件+行）；录制中服务端 409，须先停止。返回被删 id。 */
    suspend fun deleteRadioRecording(id: String): String {
        val json = request(
            "DELETE", "/api/radio/recordings/${encodeSegment(id)}",
            body = null, auth = true,
        )
        return json.optString("deleted").ifBlank { id }
    }

    private fun parseRadioRecording(o: JSONObject?): RadioRecordingInfo? {
        if (o == null) return null
        val id = o.optString("id")
        if (id.isBlank()) return null
        fun text(name: String): String? =
            if (o.isNull(name)) null
            else o.optString(name).takeIf { it.isNotBlank() }
        return RadioRecordingInfo(
            id = id,
            ownerId = o.optString("ownerId"),
            stationName = text("stationName"),
            streamUrl = o.optString("streamUrl"),
            title = text("title"),
            status = o.optString("status"),
            startAt = o.optString("startAt"),
            startedAt = text("startedAt"),
            endedAt = text("endedAt"),
            durationSec = if (o.isNull("durationSec")) null
                else o.optInt("durationSec"),
            plannedDurationSec = o.optInt("plannedDurationSec"),
            sizeBytes = o.optLong("sizeBytes"),
            format = text("format"),
            contentType = text("contentType"),
            nowPlaying = text("nowPlaying"),
            error = text("error"),
            playbackUrl = o.optString("playbackUrl"),
            createdAt = o.optString("createdAt"),
            updatedAt = o.optString("updatedAt"),
        )
    }

    // ---- 三期扫码点歌信令（host 侧，signaling.ts） ----
    // 建房走账号 Bearer 鉴权；join 验 body.token（host 验 hostToken、
    // 客人验 joinToken）；其余验 memberToken/hostToken，不带 Bearer。

    /** 建房（POST /api/karaoke/rooms，requireAuth）。 */
    suspend fun createKaraokeRoom(hostName: String? = null): KaraokeRoomCreated {
        val body = JSONObject()
        hostName?.takeIf { it.isNotBlank() }?.let { body.put("hostName", it) }
        val json = request("POST", "/api/karaoke/rooms", body, auth = true)
        return KaraokeRoomCreated(
            room = parseKaraokeRoom(json.optJSONObject("room")),
            joinToken = json.optString("joinToken"),
            hostToken = json.optString("hostToken"),
            joinPath = json.optString("joinPath"),
            joinUrl = json.optString("joinUrl"),
        )
    }

    /**
     * 加入房间：role="host" 时 token 须为 hostToken（已有 host
     * 成员 409），mic/remote 验 joinToken；令牌错 401、房过期 410。
     */
    suspend fun joinKaraokeRoom(
        roomId: String,
        token: String,
        role: String,
        nickname: String? = null,
    ): KaraokeJoinResult {
        val body = JSONObject()
            .put("token", token)
            .put("role", role)
        nickname?.takeIf { it.isNotBlank() }?.let { body.put("nickname", it) }
        val json = request(
            "POST", "/api/karaoke/rooms/${encodeSegment(roomId)}/join",
            body, auth = false,
        )
        return KaraokeJoinResult(
            member = parseKaraokeMember(json.optJSONObject("member"))
                ?: KaraokeMemberInfo(memberId = "", nickname = "", role = role),
            memberToken = json.optString("memberToken"),
            room = parseKaraokeRoom(json.optJSONObject("room")),
        )
    }

    /**
     * 发信令：to 为 memberId / "host" / "*"（广播，不回发本人）；
     * type 为 offer/answer/ice/bye/queue，queue payload 契约见
     * protocol KaraokeQueueSignalPayload。收件人不存在 404。
     */
    suspend fun postKaraokeSignal(
        roomId: String,
        memberToken: String,
        to: String,
        type: String,
        payload: JSONObject,
    ): JSONObject {
        val body = JSONObject()
            .put("memberToken", memberToken)
            .put("to", to)
            .put("type", type)
            .put("payload", payload)
        return request(
            "POST", "/api/karaoke/rooms/${encodeSegment(roomId)}/signals",
            body, auth = false,
        )
    }

    /** 轮询收信（seq > since，只回自己信箱；兼作心跳保活）。 */
    suspend fun pollKaraokeSignals(
        roomId: String,
        memberToken: String,
        since: Long,
    ): KaraokePollResult {
        val json = request(
            "GET",
            "/api/karaoke/rooms/${encodeSegment(roomId)}/signals" +
                "?memberToken=${encodeSegment(memberToken)}&since=$since",
            body = null, auth = false,
        )
        val arr = json.optJSONArray("signals") ?: JSONArray()
        val signals = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            KaraokeSignalInfo(
                seq = o.optLong("seq"),
                from = o.optString("from"),
                fromNickname = o.optString("fromNickname"),
                fromRole = o.optString("fromRole"),
                to = o.optString("to"),
                type = o.optString("type"),
                payload = o.optJSONObject("payload"),
                createdAt = o.optString("createdAt"),
            )
        }
        return KaraokePollResult(
            signals = signals,
            nextSince = json.optLong("nextSince", since),
            truncated = json.optBoolean("truncated", false),
            roomExpiresAt = json.optString("roomExpiresAt"),
        )
    }

    /** 心跳保活（host 轮询已保活，此为完整性保留）。 */
    suspend fun heartbeatKaraokeRoom(
        roomId: String,
        memberToken: String,
    ): KaraokeHeartbeatResult {
        val json = request(
            "POST", "/api/karaoke/rooms/${encodeSegment(roomId)}/heartbeat",
            JSONObject().put("memberToken", memberToken), auth = false,
        )
        return KaraokeHeartbeatResult(
            member = parseKaraokeMember(json.optJSONObject("member")),
            roomExpiresAt = json.optString("roomExpiresAt"),
            heartbeatIntervalMs = json.optLong("heartbeatIntervalMs"),
        )
    }

    /** 查房（成员列表/在线数，不回令牌；查房不刷新活动时间）。 */
    suspend fun getKaraokeRoom(
        roomId: String,
        memberToken: String,
    ): KaraokeRoomInfo {
        val json = request(
            "GET",
            "/api/karaoke/rooms/${encodeSegment(roomId)}" +
                "?memberToken=${encodeSegment(memberToken)}",
            body = null, auth = false,
        )
        return parseKaraokeRoom(json.optJSONObject("room"))
    }

    /** 关房（hostToken 鉴权；过期房可关，关后一切访问 404）。 */
    suspend fun closeKaraokeRoom(roomId: String, hostToken: String): JSONObject =
        request(
            "DELETE",
            "/api/karaoke/rooms/${encodeSegment(roomId)}" +
                "?hostToken=${encodeSegment(hostToken)}",
            body = null, auth = false,
        )

    private fun encodeSegment(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun parseKaraokeMember(o: JSONObject?): KaraokeMemberInfo? {
        if (o == null) return null
        val memberId = o.optString("memberId")
        if (memberId.isBlank()) return null
        return KaraokeMemberInfo(
            memberId = memberId,
            nickname = o.optString("nickname"),
            role = o.optString("role"),
            online = o.optBoolean("online", false),
            joinedAt = o.optString("joinedAt"),
        )
    }

    private fun parseKaraokeRoom(o: JSONObject?): KaraokeRoomInfo {
        if (o == null) return KaraokeRoomInfo(roomId = "")
        val arr = o.optJSONArray("members") ?: JSONArray()
        val members = (0 until arr.length()).mapNotNull { i ->
            parseKaraokeMember(arr.optJSONObject(i))
        }
        return KaraokeRoomInfo(
            roomId = o.optString("roomId"),
            expiresAt = o.optString("expiresAt"),
            memberCount = o.optInt("memberCount", members.size),
            onlineCount = o.optInt(
                "onlineCount", members.count { it.online }),
            members = members,
        )
    }

    suspend fun recognitionEngine(): RecognitionEngineInfo {
        val e = request("GET", "/api/recognition/engine", null, auth = true)
            .optJSONObject("engine") ?: JSONObject()
        val providersArr = e.optJSONArray("providers") ?: JSONArray()
        return RecognitionEngineInfo(
            configured = e.optBoolean("configured"),
            available = e.optBoolean("available"),
            name = e.optString("name").takeIf { it.isNotBlank() && it != "null" },
            message = e.optString("message"),
            providers = (0 until providersArr.length()).mapNotNull { i ->
                providersArr.optJSONObject(i)?.let { p ->
                    RecognitionProviderInfo(
                        id = p.optString("id"),
                        label = p.optString("label"),
                        configured = p.optBoolean("configured"),
                        available = p.optBoolean("available"),
                        experimental = p.optBoolean("experimental"),
                        message = p.optString("message"),
                    )
                }
            },
        )
    }

    suspend fun uploadRecognition(
        wav: ByteArray, durationMs: Long,
        provider: String = "auto", experimental: Boolean = true,
        round: Int = 0, rmsDb: Double = 0.0, peakDb: Double = 0.0,
    ): RecognitionTaskInfo =
        parseRecognitionTask(requestBytes(
            "/api/recognition?source=mic&format=wav&durationMs=$durationMs" +
                "&provider=$provider&experimental=" +
                (if (experimental) "1" else "0") +
                "&round=$round&rmsDb=${"%.1f".format(java.util.Locale.US, rmsDb)}" +
                "&peakDb=${"%.1f".format(java.util.Locale.US, peakDb)}",
            wav, "audio/wav"))

    suspend fun recognitionTask(id: String): RecognitionTaskInfo =
        parseRecognitionTask(request("GET", "/api/recognition/$id", null, auth = true))

    private fun parseRecognitionTask(json: JSONObject): RecognitionTaskInfo {
        val task = json.optJSONObject("task") ?: json
        val arr = task.optJSONArray("candidates") ?: JSONArray()
        val cands = (0 until arr.length()).mapNotNull { i ->
            val c = arr.optJSONObject(i) ?: return@mapNotNull null
            val arts = c.optJSONArray("artists") ?: JSONArray()
            RecognitionCandidateInfo(
                title = c.optString("title"),
                artists = (0 until arts.length()).map { arts.optString(it) }
                    .filter { it.isNotBlank() },
                album = c.optString("album").takeIf { it.isNotBlank() },
                confidence = c.optDouble("confidence", 0.0),
                provider = c.optString("provider")
                    .takeIf { it.isNotBlank() },
            )
        }.filter { it.title.isNotBlank() }
        return RecognitionTaskInfo(
            id = task.optString("id"), status = task.optString("status"),
            candidates = cands,
            message = task.optString("message").takeIf { it.isNotBlank() },
            error = task.optString("error").takeIf { it.isNotBlank() },
        )
    }

    private suspend fun requestBytes(
        path: String, bytes: ByteArray, contentType: String,
    ): JSONObject = withContext(Dispatchers.IO) {
        val conn = (URL(base + path).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 5_000; readTimeout = 30_000
            doOutput = true
            setRequestProperty("Content-Type", contentType)
            setRequestProperty("Accept", "application/json")
            if (!token.isNullOrBlank())
                setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            conn.outputStream.use { it.write(bytes) }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json = runCatching { JSONObject(text) }.getOrNull()
            when {
                status == 401 || status == 403 -> throw ServerException(
                    ServerErrorKind.AUTH,
                    errorMessage(json) ?: "认证失败（HTTP $status），请重新登录",
                    httpStatus = status)
                status !in 200..299 -> throw ServerException(
                    ServerErrorKind.SERVER,
                    errorMessage(json) ?: "服务端错误（HTTP $status）",
                    httpStatus = status)
                json == null -> JSONObject()
                else -> json.optJSONObject("data") ?: json
            }
        } catch (e: ServerException) { throw e }
        catch (e: IOException) {
            throw ServerException(ServerErrorKind.UNREACHABLE,
                "无法连接服务端：${e.message}", e)
        } finally { conn.disconnect() }
    }

    private suspend fun request(
        method: String,
        path: String,
        body: JSONObject?,
        auth: Boolean,
        readTimeoutMs: Int = 15_000,
    ): JSONObject = withContext(Dispatchers.IO) {
        val conn = try {
            (URL(base + path).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = 5_000
                readTimeout = readTimeoutMs
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                if (auth && !token.isNullOrBlank())
                    setRequestProperty("Authorization", "Bearer $token")
            }
        } catch (e: Exception) {
            throw ServerException(
                ServerErrorKind.UNREACHABLE, "服务端地址无效：${e.message}", e)
        }
        try {
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json = runCatching { JSONObject(text) }.getOrNull()
            when {
                status == 401 || status == 403 -> throw ServerException(
                    ServerErrorKind.AUTH,
                    errorMessage(json) ?: "认证失败（HTTP $status），请重新登录",
                    httpStatus = status)
                status !in 200..299 -> throw ServerException(
                    ServerErrorKind.SERVER,
                    errorMessage(json) ?: "服务端错误（HTTP $status）",
                    httpStatus = status)
                json == null -> JSONObject() // health 等无 JSON 体响应
                json.has("ok") && !json.optBoolean("ok") -> throw ServerException(
                    ServerErrorKind.SERVER, errorMessage(json) ?: "服务端返回失败")
                else -> json.optJSONObject("data") ?: json
            }
        } catch (e: ServerException) {
            throw e
        } catch (e: IOException) {
            throw ServerException(
                ServerErrorKind.UNREACHABLE, "无法连接服务端：${e.message}", e)
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        /** 服务端默认时长上限（env RADIO_RECORDING_MAX_DURATION_SEC 可调）。 */
        const val RADIO_RECORDING_MAX_DURATION_SEC = 6 * 3600
    }

    private fun errorMessage(json: JSONObject?): String? {
        if (json == null) return null
        json.optJSONObject("error")?.optString("message")
            ?.takeIf { it.isNotBlank() }?.let { return it }
        return json.optString("message").takeIf { it.isNotBlank() }
    }
}
