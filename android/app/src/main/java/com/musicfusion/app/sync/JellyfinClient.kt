package com.musicfusion.app.sync

import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * fix76 Jellyfin 适配器：一套接 Jellyfin + Navidrome（原型确认）。
 * Navidrome 实验性实现 Jellyfin API（默认关闭需管理员开启，
 * 地址带 /jellyfin 前缀、无视频）；未开启时 Subsonic 兜底后置，
 * 本批只提示开启，不做第二套协议。只读：浏览/搜索/播放/歌词/MV，
 * 不写服务器（存 NAS/删除/改标签/改歌单在 UI 置灰）。
 * 只存 token 不存密码（同自研服务端口径）。
 */
enum class NasServerKind(val label: String) {
    WUYIN("五音不全服务器"),
    JELLYFIN("Jellyfin"),
    NAVIDROME("Navidrome"),
}

data class JellyfinConfig(
    val kind: NasServerKind,
    /** 已归一化基址（Navidrome 含 /jellyfin 前缀，无尾斜杠）。 */
    val baseUrl: String,
    val username: String,
    val token: String,
    val userId: String,
    val serverName: String,
    /** 转码档：0=原画直出，320/192=限码率转码。 */
    val transcodeKbps: Int = 0,
) {
    val displayName: String
        get() = serverName.ifBlank { kind.label }
}

object JellyfinUrls {
    /** 地址归一化：补协议、去尾斜杠；Navidrome 自动补 /jellyfin。 */
    fun normalize(kind: NasServerKind, raw: String): String {
        var url = raw.trim().trimEnd('/')
        if (url.isNotEmpty() && !url.startsWith("http://") &&
            !url.startsWith("https://")
        ) url = "http://$url"
        if (kind == NasServerKind.NAVIDROME &&
            !url.endsWith("/jellyfin")
        ) url += "/jellyfin"
        return url
    }
}

data class JellyfinItem(
    val id: String,
    val name: String,
    /** MusicAlbum / MusicArtist / Audio / Playlist / MusicVideo。 */
    val type: String,
    val artists: List<String> = emptyList(),
    val album: String? = null,
    val durationMs: Long? = null,
    val childCount: Int? = null,
    val coverUrl: String? = null,
)

class JellyfinClient(private val config: JellyfinConfig) {

    private val authHeader: String
        get() = "MediaBrowser Client=\"WuYinBuQuan\", " +
            "Device=\"Android\", DeviceId=\"wuyinbuquan-android\", " +
            "Version=\"0.3.1\", Token=\"${config.token}\""

    fun coverUrl(itemId: String): String =
        "${config.baseUrl}/Items/$itemId/Images/Primary" +
            "?maxWidth=600&api_key=${enc(config.token)}"

    /** 音频流：原画直出 static；转码档限码率（服务器转 mp3）。 */
    fun audioStreamUrl(itemId: String): String =
        if (config.transcodeKbps > 0) {
            "${config.baseUrl}/Audio/$itemId/stream" +
                "?MaxStreamingBitrate=${config.transcodeKbps * 1000}" +
                "&AudioCodec=mp3&api_key=${enc(config.token)}"
        } else {
            "${config.baseUrl}/Audio/$itemId/stream" +
                "?static=true&api_key=${enc(config.token)}"
        }

    fun videoStreamUrl(itemId: String): String =
        "${config.baseUrl}/Videos/$itemId/stream" +
            "?static=true&api_key=${enc(config.token)}"

    /** 条目 → 播放队列曲目：NAS 徽标印戳标服务器名，直链播放。 */
    fun toTrack(item: JellyfinItem): MergedTrackUi = MergedTrackUi(
        title = item.name,
        artists = item.artists,
        album = item.album,
        durationMs = item.durationMs,
        coverUrl = item.coverUrl ?: coverUrl(item.id),
        sources = listOf(
            SourceBadgeUi(
                kind = BadgeKind.NAS_FILE,
                label = config.displayName,
                locator = audioStreamUrl(item.id),
                sourceId = "jellyfin:${item.id}",
            ),
        ),
        inLibrary = true,
        recordingId = "jellyfin:${item.id}",
    )

    suspend fun browse(
        includeTypes: String,
        parentId: String? = null,
        searchTerm: String? = null,
        limit: Int = 200,
    ): List<JellyfinItem> {
        val params = mutableListOf(
            "Recursive=true",
            "IncludeItemTypes=$includeTypes",
            "SortBy=SortName",
            "Limit=$limit",
            "Fields=ChildCount,RunTimeTicks",
        )
        parentId?.let { params += "ParentId=${enc(it)}" }
        searchTerm?.takeIf { it.isNotBlank() }
            ?.let { params += "SearchTerm=${enc(it)}" }
        val json = get(
            "/Users/${config.userId}/Items?" + params.joinToString("&"))
        val items = json.optJSONArray("Items") ?: JSONArray()
        return (0 until items.length()).mapNotNull {
            parseItem(items.optJSONObject(it))
        }
    }

    /** 服务器歌词（有则取）：LyricLine[] JSON，无歌词返回 null。 */
    suspend fun lyricsJson(itemId: String): String? {
        val json = runCatching { get("/Audio/$itemId/Lyrics") }
            .getOrNull() ?: return null
        val lines = json.optJSONArray("Lyrics") ?: return null
        if (lines.length() == 0) return null
        val starts = mutableListOf<Pair<Long, String>>()
        for (i in 0 until lines.length()) {
            val row = lines.optJSONObject(i) ?: continue
            val text = row.optString("Text").trim()
            if (text.isEmpty()) continue
            // Start 为 ticks（100ns），换算毫秒
            starts += (row.optLong("Start") / 10_000) to text
        }
        if (starts.isEmpty()) return null
        val arr = JSONArray()
        starts.forEachIndexed { i, (start, text) ->
            arr.put(
                JSONObject()
                    .put("startMs", start)
                    .put(
                        "endMs",
                        starts.getOrNull(i + 1)?.first
                            ?.takeIf { it > start } ?: start + 5_000,
                    )
                    .put("text", text),
            )
        }
        return arr.toString()
    }

    private fun parseItem(obj: JSONObject?): JellyfinItem? {
        obj ?: return null
        val id = obj.optString("Id").takeIf { it.isNotBlank() }
            ?: return null
        val artists = mutableListOf<String>()
        obj.optJSONArray("Artists")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).takeIf { it.isNotBlank() }
                    ?.let { artists += it }
            }
        }
        if (artists.isEmpty()) {
            obj.optString("AlbumArtist").takeIf { it.isNotBlank() }
                ?.let { artists += it }
        }
        val ticks = obj.optLong("RunTimeTicks")
        return JellyfinItem(
            id = id,
            name = obj.optString("Name").ifBlank { "未命名" },
            type = obj.optString("Type"),
            artists = artists,
            album = obj.optString("Album").takeIf { it.isNotBlank() },
            durationMs = if (ticks > 0) ticks / 10_000 else null,
            childCount = obj.optInt("ChildCount", -1)
                .takeIf { it >= 0 },
            coverUrl = coverUrl(
                obj.optString("AlbumId").takeIf { it.isNotBlank() } ?: id),
        )
    }

    private suspend fun get(path: String): JSONObject =
        withContext(Dispatchers.IO) {
            val conn = URL(config.baseUrl + path)
                .openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("Authorization", authHeader)
            conn.setRequestProperty("X-Emby-Token", config.token)
            try {
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream
                    else conn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
                if (code == 401 || code == 403) {
                    throw ServerException(
                        ServerErrorKind.AUTH,
                        "登录已失效（$code），请到设置重新连接",
                        httpStatus = code,
                    )
                }
                if (code !in 200..299) {
                    throw ServerException(
                        ServerErrorKind.SERVER,
                        "服务器返回 $code", httpStatus = code,
                    )
                }
                JSONObject(body.ifBlank { "{}" })
            } catch (e: IOException) {
                throw ServerException(
                    ServerErrorKind.UNREACHABLE,
                    "连不上 ${config.displayName}：${e.message}", e,
                )
            } finally {
                conn.disconnect()
            }
        }

    companion object {
        private fun enc(s: String): String =
            URLEncoder.encode(s, "UTF-8")

        /**
         * 测试连接 = 认证拿 token（密码只用这一次不落盘）。
         * Navidrome 未开启 Jellyfin API 时认证端点 404，
         * 文案提示开启实验性 API（Subsonic 兜底后置）。
         */
        suspend fun authenticate(
            kind: NasServerKind,
            rawUrl: String,
            username: String,
            password: String,
            transcodeKbps: Int,
        ): JellyfinConfig = withContext(Dispatchers.IO) {
            val base = JellyfinUrls.normalize(kind, rawUrl)
            val conn = URL("$base/Users/AuthenticateByName")
                .openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty(
                "X-Emby-Authorization",
                "MediaBrowser Client=\"WuYinBuQuan\", " +
                    "Device=\"Android\", " +
                    "DeviceId=\"wuyinbuquan-android\", " +
                    "Version=\"0.3.1\"",
            )
            try {
                conn.outputStream.use {
                    it.write(
                        JSONObject()
                            .put("Username", username)
                            .put("Pw", password)
                            .toString().toByteArray(Charsets.UTF_8),
                    )
                }
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream
                    else conn.errorStream)
                    ?.bufferedReader()?.readText().orEmpty()
                if (code == 401 || code == 403) {
                    throw ServerException(
                        ServerErrorKind.AUTH, "账号或密码不正确",
                        httpStatus = code,
                    )
                }
                if (code == 404 && kind == NasServerKind.NAVIDROME) {
                    throw ServerException(
                        ServerErrorKind.SERVER,
                        "Navidrome 未开启 Jellyfin API：" +
                            "请管理员开启实验性 Jellyfin API 后重试" +
                            "（Subsonic 兜底后置）",
                        httpStatus = code,
                    )
                }
                if (code !in 200..299) {
                    throw ServerException(
                        ServerErrorKind.SERVER,
                        "连接失败：服务器返回 $code",
                        httpStatus = code,
                    )
                }
                val json = JSONObject(body)
                val token = json.optString("AccessToken")
                val user = json.optJSONObject("User")
                val userId = user?.optString("Id").orEmpty()
                if (token.isBlank() || userId.isBlank()) {
                    throw ServerException(
                        ServerErrorKind.SERVER,
                        "连接失败：服务器未返回 token",
                    )
                }
                JellyfinConfig(
                    kind = kind,
                    baseUrl = base,
                    username = user?.optString("Name")
                        ?.takeIf { it.isNotBlank() } ?: username,
                    token = token,
                    userId = userId,
                    serverName = kind.label,
                    transcodeKbps = transcodeKbps,
                )
            } catch (e: IOException) {
                throw ServerException(
                    ServerErrorKind.UNREACHABLE,
                    "连不上服务器：检查地址与网络（${e.message}）", e,
                )
            } finally {
                conn.disconnect()
            }
        }
    }
}

/** 我的 NAS 四类只读浏览分类（原型）。 */
enum class JellyfinCategory(val label: String, val includeTypes: String) {
    ALBUMS("专辑", "MusicAlbum"),
    ARTISTS("歌手", "MusicArtist"),
    SONGS("歌曲", "Audio"),
    PLAYLISTS("歌单", "Playlist"),
}

data class JellyfinBrowseState(
    val category: JellyfinCategory = JellyfinCategory.ALBUMS,
    val items: List<JellyfinItem> = emptyList(),
    /** 打开专辑/歌手/歌单后的歌曲列表（非空时显示歌曲层）。 */
    val collectionTitle: String? = null,
    val songs: List<MergedTrackUi> = emptyList(),
    val loading: Boolean = false,
    val message: String? = null,
)

/**
 * Jellyfin/Navidrome 连接与只读浏览管理：配置存 app_settings
 * （jellyfin_* 键，只存 token）；三态与自研服务端同口径，
 * 401/断开转红回设置重连，不清本地数据。
 */
class JellyfinManager(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _config = MutableStateFlow<JellyfinConfig?>(null)
    val config: StateFlow<JellyfinConfig?> = _config

    private val _nasState =
        MutableStateFlow(NasConnectionState.UNCONFIGURED)
    val nasState: StateFlow<NasConnectionState> = _nasState

    private val _browse = MutableStateFlow(JellyfinBrowseState())
    val browse: StateFlow<JellyfinBrowseState> = _browse

    val isConnected: Boolean get() = _config.value != null
    fun client(): JellyfinClient? = _config.value?.let { JellyfinClient(it) }

    suspend fun load() {
        val kind = dao.get(KEY_KIND)
            ?.let { runCatching { NasServerKind.valueOf(it) }.getOrNull() }
        val url = dao.get(KEY_URL)?.takeIf { it.isNotBlank() }
        val token = dao.get(KEY_TOKEN)?.takeIf { it.isNotBlank() }
        val userId = dao.get(KEY_USER_ID)?.takeIf { it.isNotBlank() }
        val cfg = if (kind != null && kind != NasServerKind.WUYIN &&
            url != null && token != null && userId != null
        ) {
            JellyfinConfig(
                kind = kind, baseUrl = url,
                username = dao.get(KEY_USERNAME).orEmpty(),
                token = token, userId = userId,
                serverName = dao.get(KEY_SERVER_NAME) ?: kind.label,
                transcodeKbps = dao.get(KEY_TRANSCODE)?.toIntOrNull() ?: 0,
            )
        } else null
        _config.value = cfg
        _nasState.value = if (cfg == null) {
            NasConnectionState.UNCONFIGURED
        } else {
            // 有配置先按已连接，浏览/搜索失败再转红（不阻塞启动）
            NasConnectionState.CONNECTED
        }
    }

    /** 测试连接并保存：认证成功才落盘（只存 token）。 */
    suspend fun connect(
        kind: NasServerKind,
        url: String,
        username: String,
        password: String,
        transcodeKbps: Int,
    ): Result<JellyfinConfig> = runCatching {
        val cfg = JellyfinClient.authenticate(
            kind, url, username, password, transcodeKbps)
        dao.put(AppSettingRow(KEY_KIND, cfg.kind.name))
        dao.put(AppSettingRow(KEY_URL, cfg.baseUrl))
        dao.put(AppSettingRow(KEY_USERNAME, cfg.username))
        dao.put(AppSettingRow(KEY_TOKEN, cfg.token))
        dao.put(AppSettingRow(KEY_USER_ID, cfg.userId))
        dao.put(AppSettingRow(KEY_SERVER_NAME, cfg.serverName))
        dao.put(AppSettingRow(KEY_TRANSCODE, cfg.transcodeKbps.toString()))
        _config.value = cfg
        _nasState.value = NasConnectionState.CONNECTED
        _browse.value = JellyfinBrowseState()
        cfg
    }.onFailure { markDisconnected(it) }

    /** fix112 备份还原：加密备份带回 token，免重新登录直接恢复。 */
    suspend fun restore(config: JellyfinConfig) {
        dao.put(AppSettingRow(KEY_KIND, config.kind.name))
        dao.put(AppSettingRow(KEY_URL, config.baseUrl))
        dao.put(AppSettingRow(KEY_USERNAME, config.username))
        dao.put(AppSettingRow(KEY_TOKEN, config.token))
        dao.put(AppSettingRow(KEY_USER_ID, config.userId))
        dao.put(AppSettingRow(KEY_SERVER_NAME, config.serverName))
        dao.put(AppSettingRow(
            KEY_TRANSCODE, config.transcodeKbps.toString()))
        _config.value = config
        _nasState.value = NasConnectionState.CONNECTED
        _browse.value = JellyfinBrowseState()
    }

    suspend fun disconnect() {
        listOf(
            KEY_KIND, KEY_URL, KEY_USERNAME, KEY_TOKEN,
            KEY_USER_ID, KEY_SERVER_NAME, KEY_TRANSCODE,
        ).forEach { dao.deleteByKey(it) }
        _config.value = null
        _nasState.value = NasConnectionState.UNCONFIGURED
        _browse.value = JellyfinBrowseState()
    }

    private fun markDisconnected(err: Throwable) {
        if (_config.value != null &&
            err is ServerException &&
            err.kind != ServerErrorKind.SERVER
        ) {
            _nasState.value = NasConnectionState.DISCONNECTED
        }
    }

    fun selectCategory(category: JellyfinCategory) {
        val client = client() ?: return
        _browse.update {
            it.copy(
                category = category, collectionTitle = null,
                songs = emptyList(), loading = true, message = null,
            )
        }
        scope.launch {
            runCatching { client.browse(category.includeTypes) }
                .onSuccess { items ->
                    _nasState.value = NasConnectionState.CONNECTED
                    _browse.update {
                        if (it.category != category) it else it.copy(
                            items = items, loading = false,
                            message = if (items.isEmpty())
                                "服务器暂无${category.label}" else null,
                        )
                    }
                }
                .onFailure { err ->
                    markDisconnected(err)
                    _browse.update {
                        it.copy(
                            loading = false,
                            message = "加载失败：${err.message}",
                        )
                    }
                }
        }
    }

    /** 打开专辑/歌手/歌单看歌曲（只读）。 */
    fun openCollection(item: JellyfinItem) {
        val client = client() ?: return
        _browse.update {
            it.copy(
                collectionTitle = item.name, songs = emptyList(),
                loading = true, message = null,
            )
        }
        scope.launch {
            runCatching {
                // 歌曲类单曲点开即播（自身一条队列）
                if (item.type == "Audio") listOf(item)
                else client.browse("Audio", parentId = item.id)
            }.onSuccess { items ->
                _browse.update {
                    it.copy(
                        loading = false,
                        songs = items.map { s -> client.toTrack(s) },
                        message = if (items.isEmpty())
                            "这里暂无歌曲" else null,
                    )
                }
            }.onFailure { err ->
                markDisconnected(err)
                _browse.update {
                    it.copy(
                        loading = false,
                        message = "加载失败：${err.message}",
                    )
                }
            }
        }
    }

    fun closeCollection() = _browse.update {
        it.copy(collectionTitle = null, songs = emptyList(), message = null)
    }

    /** 发现搜索：逐条列不合并，印戳标服务器名（调用方拼接）。 */
    suspend fun search(keyword: String): List<MergedTrackUi> {
        val client = client() ?: return emptyList()
        return runCatching {
            client.browse("Audio", searchTerm = keyword, limit = 50)
                .map { client.toTrack(it) }
        }.onFailure { markDisconnected(it) }.getOrDefault(emptyList())
    }

    /** 播放歌词：服务器有则取（recordingId=jellyfin:itemId）。 */
    suspend fun lyrics(recordingId: String): String? {
        val itemId = recordingId.removePrefix("jellyfin:")
        if (itemId == recordingId) return null
        return client()?.lyricsJson(itemId)
    }

    /** MV 只读列表：Jellyfin 有视频，Navidrome 无视频返回空。 */
    suspend fun mvRecordings(): List<NasMvRecording> {
        val cfg = _config.value ?: return emptyList()
        if (cfg.kind == NasServerKind.NAVIDROME) return emptyList()
        val client = JellyfinClient(cfg)
        return runCatching {
            client.browse("MusicVideo", limit = 100).map { item ->
                NasMvRecording(
                    id = "jellyfin-mv:${item.id}",
                    title = item.name,
                    artists = item.artists,
                    album = item.album,
                    durationMs = item.durationMs,
                    coverUrl = item.coverUrl,
                    mvSources = listOf(
                        NasMvSource(
                            id = "jellyfin-mv-src:${item.id}",
                            locator = item.id,
                            streamUrl = client.videoStreamUrl(item.id),
                            hasAudioTrack = true,
                            durationMs = item.durationMs,
                        ),
                    ),
                )
            }
        }.onFailure { markDisconnected(it) }.getOrDefault(emptyList())
    }

    companion object {
        const val KEY_KIND = "jellyfin_kind"
        const val KEY_URL = "jellyfin_url"
        const val KEY_USERNAME = "jellyfin_username"
        const val KEY_TOKEN = "jellyfin_token"
        const val KEY_USER_ID = "jellyfin_user_id"
        const val KEY_SERVER_NAME = "jellyfin_server_name"
        const val KEY_TRANSCODE = "jellyfin_transcode_kbps"
    }
}
