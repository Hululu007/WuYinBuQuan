package com.musicfusion.app.radio

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.data.db.AppSettingRow
import com.musicfusion.app.data.db.RadioStationRow
import com.musicfusion.app.plugin.HostNetwork
import com.musicfusion.app.player.PlaybackService
import com.musicfusion.app.player.PlaybackSessionMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * 电台最小集（静态代码，未编译验证）：
 * radio-browser 目录客户端（客户端直连，连接服务端后可切服务端代理缓存）、
 * 自定义流地址/M3U/PLS 导入、收藏落库（radio_stations 表）、
 * 最近播放（app_settings 存 id 列表，去重/上限 20）、
 * Media3 直播流播放 + 睡眠定时。国内台覆盖有限，靠自定义导入补充。
 */

/**
 * 电台流地址校验（纯逻辑，UI 与仓库共用同一口径，可 Node 镜像验证）：
 * 只认 http/https（大小写不敏感，粘贴的 "HTTP://…" 是合法地址），
 * 须有非空主机名，地址内不能有空白（粘贴带空格/换行多半是复制
 * 串行），显式端口须为 1..65535。旧口径只查小写前缀，
 * "http://"、"http://a b"、"http://host:abc" 都会放行，
 * 落库后点播才失败且原因不明。
 */
object RadioStreamUrl {
    fun isValid(raw: String): Boolean {
        val url = raw.trim()
        if (url.isEmpty() || url.any { it.isWhitespace() }) return false
        val schemeEnd = url.indexOf("://")
        if (schemeEnd <= 0) return false
        val scheme = url.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https") return false
        val authority = url.substring(schemeEnd + 3)
            .substringBefore('/').substringBefore('?').substringBefore('#')
        // 去掉 userinfo（user:pass@host），主机名在最后一个 @ 之后
        val hostPort = authority.substringAfterLast('@')
        if (hostPort.isEmpty()) return false
        val host: String
        val port: String?
        if (hostPort.startsWith("[")) {
            // IPv6 字面量 [::1] 或 [::1]:8080
            val close = hostPort.indexOf(']')
            if (close <= 1) return false
            host = hostPort.substring(1, close)
            val rest = hostPort.substring(close + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return false
            port = rest.removePrefix(":").ifEmpty { null }
            if (rest == ":") return false
        } else {
            host = hostPort.substringBefore(':')
            port = if (':' in hostPort) hostPort.substringAfter(':') else null
        }
        if (host.isEmpty()) return false
        if (port != null) {
            val portNumber = port.toIntOrNull() ?: return false
            if (portNumber !in 1..65535) return false
        }
        return true
    }
}

data class RadioBrowserStation(
    val uuid: String,
    val name: String,
    val streamUrl: String,
    val country: String? = null,
    val language: String? = null,
    val tags: List<String> = emptyList(),
    val faviconUrl: String? = null,
    val votes: Int = 0,
)

/** radio-browser.info 公共 API 客户端（需带 UA，宿主网络代理统一注入）。 */
class RadioBrowserClient(
    private val network: HostNetwork,
    private val baseUrl: String = "https://de1.api.radio-browser.info",
) {
    suspend fun topVoted(limit: Int = 50): List<RadioBrowserStation> =
        fetch("$baseUrl/json/stations/topvote/$limit?hidebroken=true")

    suspend fun search(
        name: String? = null,
        country: String? = null,
        language: String? = null,
        tag: String? = null,
        limit: Int = 50,
    ): List<RadioBrowserStation> {
        val params = mutableListOf("hidebroken=true", "limit=$limit", "order=votes", "reverse=true")
        name?.let { params += "name=${encode(it)}" }
        country?.let { params += "country=${encode(it)}" }
        language?.let { params += "language=${encode(it)}" }
        tag?.let { params += "tag=${encode(it)}" }
        return fetch("$baseUrl/json/stations/search?${params.joinToString("&")}")
    }

    private suspend fun fetch(url: String): List<RadioBrowserStation> {
        val resp = network.request(
            url, headers = mapOf("User-Agent" to "MusicFusion/0.1.0"),
        )
        check(resp.status in 200..299) { "radio-browser HTTP ${resp.status}" }
        val arr = JSONArray(resp.body)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val stream = o.optString("url_resolved").ifBlank { o.optString("url") }
            // 无 uuid 的条目收藏时会撞 id "rb:"，无名/非 http 流
            // 点播必失败：目录脏数据在入口丢弃，不进 UI
            if (o.optString("stationuuid").isBlank() ||
                o.optString("name").isBlank() ||
                !RadioStreamUrl.isValid(stream)
            ) return@mapNotNull null
            RadioBrowserStation(
                uuid = o.optString("stationuuid"),
                name = o.optString("name").trim(),
                streamUrl = stream,
                country = o.optString("country").ifBlank { null },
                language = o.optString("language").ifBlank { null },
                tags = o.optString("tags").split(",").map { it.trim() }
                    .filter { it.isNotEmpty() },
                faviconUrl = o.optString("favicon").ifBlank { null },
                votes = o.optInt("votes"),
            )
        }
    }

    private fun encode(s: String): String =
        java.net.URLEncoder.encode(s, "UTF-8")
}

/** M3U/PLS 播放列表解析为电台条目（自定义导入）。 */
object PlaylistImport {
    fun parseM3u(text: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var pendingName: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF:") ->
                    pendingName = line.substringAfterLast(',').trim().ifBlank { null }
                RadioStreamUrl.isValid(line) -> {
                    out += (pendingName ?: line) to line
                    pendingName = null
                }
                // 无效流地址行（rtsp/残缺 http）丢弃且不把台名
                // 错挂到下一条有效地址上
                "://" in line -> pendingName = null
            }
        }
        return out
    }

    fun parsePls(text: String): List<Pair<String, String>> {
        val files = mutableMapOf<Int, String>()
        val titles = mutableMapOf<Int, String>()
        val re = Regex("""(?i)^(File|Title)(\d+)\s*=\s*(.+)$""")
        for (raw in text.lineSequence()) {
            val m = re.find(raw.trim()) ?: continue
            val idx = m.groupValues[2].toInt()
            if (m.groupValues[1].equals("File", true)) files[idx] = m.groupValues[3].trim()
            else titles[idx] = m.groupValues[3].trim()
        }
        // 空 File/非 http 流丢弃；空 Title 回落流地址，
        // 不产生无名台（旧实现 Title1= 会得到空台名）
        return files.toSortedMap()
            .filterValues { RadioStreamUrl.isValid(it) }
            .map { (idx, url) ->
                (titles[idx]?.ifBlank { null } ?: url) to url
            }
    }

    fun parseAuto(text: String): List<Pair<String, String>> =
        if (text.contains("[playlist]", ignoreCase = true)) parsePls(text) else parseM3u(text)
}

/**
 * 电台最近播放纯逻辑（无 Android 依赖，可 Node 镜像验证）：
 * 最近在前、按 id 去重（重播移到最前）、上限 [MAX] 条。
 * 持久化为 app_settings 里一个 JSON id 数组（免改表结构/升版），
 * 台本身仍以 radio_stations 为准，解析不到的 id UI 侧丢弃。
 */
object RadioRecentLogic {
    const val MAX = 20

    /** 清洗任意来源的 id 列表：去空白、去重保序、截断上限。 */
    fun sanitize(ids: List<String>): List<String> =
        ids.map { it.trim() }.filter { it.isNotEmpty() }
            .distinct().take(MAX)

    /** 记录一次播放：id 移到最前，其余相对顺序不变。 */
    fun push(ids: List<String>, id: String): List<String> =
        if (id.isBlank()) sanitize(ids)
        else sanitize(listOf(id) + ids)

    fun remove(ids: List<String>, id: String): List<String> =
        sanitize(ids).filterNot { it == id }
}

class RadioRepository(
    private val database: AppDatabase,
    private val browser: RadioBrowserClient,
) {
    /** 最近播放读-改-写串行化，连点多台不丢记录。 */
    private val recentMutex = Mutex()

    /** 自定义台查重-建行串行化，连点/重复导入同 URL 不建双行。 */
    private val customMutex = Mutex()

    fun observeStations() = database.radioStations().observeAll()

    /** 最近播放 id 列表（最近在前）；存量损坏/超限读时清洗。 */
    fun observeRecentIds(): Flow<List<String>> =
        database.settings().observe(RECENT_KEY).map { parseRecentIds(it) }

    /** 播放即记录（去重/上限见 [RadioRecentLogic]）。 */
    suspend fun recordPlayed(id: String) {
        if (id.isBlank()) return
        recentMutex.withLock {
            val current = parseRecentIds(database.settings().get(RECENT_KEY))
            writeRecentIds(RadioRecentLogic.push(current, id))
        }
    }

    private fun parseRecentIds(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull()
            ?: return emptyList()
        return RadioRecentLogic.sanitize(
            (0 until arr.length()).map { arr.optString(it) },
        )
    }

    private suspend fun writeRecentIds(ids: List<String>) {
        database.settings().put(
            AppSettingRow(
                RECENT_KEY, JSONArray(ids).toString(),
            ),
        )
    }

    /** 目录浏览结果不落库，收藏时才 upsert（离线电台库为增强项）。 */
    suspend fun browseTop(limit: Int = 50): List<RadioBrowserStation> = browser.topVoted(limit)

    suspend fun searchDirectory(
        name: String? = null, country: String? = null,
        language: String? = null, tag: String? = null,
    ): List<RadioBrowserStation> = browser.search(name, country, language, tag)

    suspend fun favoriteFromDirectory(station: RadioBrowserStation) {
        require(station.uuid.isNotBlank() && station.name.isNotBlank() &&
            RadioStreamUrl.isValid(station.streamUrl)) {
            "电台信息不完整，无法收藏"
        }
        val now = Instant.now().toString()
        val id = "rb:${station.uuid}"
        // 已存在时保留原 createdAt，只刷新资料并置收藏
        val existing = database.radioStations().byId(id)
        database.radioStations().upsert(
            RadioStationRow(
                id = id,
                name = station.name,
                streamUrl = station.streamUrl,
                country = station.country,
                language = station.language,
                tagsJson = JSONArray(station.tags).toString(),
                faviconUrl = station.faviconUrl,
                origin = "radio_browser",
                isFavorite = true,
                createdAt = existing?.createdAt ?: now, updatedAt = now,
            ),
        )
    }

    /**
     * 添加自定义台：同流地址已存在则不重复建行，改为置收藏并
     * 返回 (已有行, false)，UI 据此提示「已在列表中」；
     * 新建返回 (新行, true)。重复导入播放列表同理去重。
     */
    suspend fun addCustom(
        name: String, streamUrl: String,
    ): Pair<RadioStationRow, Boolean> {
        // 仓库层再校验一遍（不只靠 UI 按钮置灰）：无名台/残缺
        // 地址不落库，异常文案由 UI 直接展示给用户
        val trimmedName = name.trim()
        val url = streamUrl.trim()
        require(trimmedName.isNotEmpty()) { "请填写电台名称" }
        require(RadioStreamUrl.isValid(url)) {
            "流地址不合法：须为 http:// 或 https:// 开头" +
                "且包含主机名，地址内不能有空格"
        }
        return customMutex.withLock {
            database.radioStations().byStreamUrl(url)?.let { existing ->
                if (!existing.isFavorite) setFavorite(existing.id, true)
                return@withLock existing.copy(isFavorite = true) to false
            }
            val now = Instant.now().toString()
            val row = RadioStationRow(
                id = UUID.randomUUID().toString(),
                name = trimmedName, streamUrl = url,
                origin = "custom", isFavorite = true,
                createdAt = now, updatedAt = now,
            )
            database.radioStations().upsert(row)
            row to true
        }
    }

    /**
     * 导入播放列表，返回实际新增数（已存在的同 URL 不重复计）。
     * 单条不合法跳过，不中断整批导入（已导入的也不回滚成
     * 「一半成功却报失败」）。
     */
    suspend fun importPlaylist(text: String): Int {
        val entries = PlaylistImport.parseAuto(text)
        var added = 0
        entries.forEach { (name, url) ->
            if (!RadioStreamUrl.isValid(url)) return@forEach
            if (addCustom(name.ifBlank { url }, url).second) added++
        }
        return added
    }

    suspend fun setFavorite(id: String, favorite: Boolean) =
        database.radioStations()
            .setFavorite(id, favorite, Instant.now().toString())

    /**
     * 原子切换收藏并返回切换后的收藏态（台不存在返回 null），
     * UI 用返回值出提示，不靠点击前的旧快照猜。
     */
    suspend fun toggleFavorite(id: String): Boolean? {
        database.radioStations()
            .toggleFavorite(id, Instant.now().toString())
        return database.radioStations().byId(id)?.isFavorite
    }

    /** 删除电台并同步移出最近播放，避免最近区留死 id。 */
    suspend fun remove(id: String) {
        database.radioStations().delete(id)
        recentMutex.withLock {
            val current = parseRecentIds(database.settings().get(RECENT_KEY))
            if (id in current) {
                writeRecentIds(RadioRecentLogic.remove(current, id))
            }
        }
    }

    companion object {
        /** app_settings 键：最近播放电台 id JSON 数组。 */
        const val RECENT_KEY = "radio_recent_station_ids"
    }
}

/** 电台睡眠定时状态（与歌曲 SleepTimerState 同形）：设定分钟、截止、剩余（向上取整）。 */
data class RadioSleepTimerState(
    val minutes: Int,
    val deadlineEpochMs: Long,
    val remainingMinutes: Int,
)

/**
 * 电台播放器：独立 ExoPlayer 直播流（与歌曲队列互斥，UI 层切换时停另一方）。
 * 睡眠定时到点暂停（会话级不落盘，与歌曲睡眠定时互斥/转移由
 * AppNav 协调：同一时刻至多一个生效，避免到点只停了没在播的那路）。
 * 服务端电台录制回放复用同一播放器
 * （[playRecording]，playbackUrl 拼 origin + Bearer 头，与 NAS
 * 流同口径 DefaultHttpDataSource 注入）；录制本身在服务端拉流，
 * 本机不做录制（独立模式不可用，UI 明示）。
 * 流打不开/断流经 [playbackError] 明示，不再静默装作在播。
 */
class RadioPlayer(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val httpFactory = DefaultHttpDataSource.Factory()
    private val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
        .build()
    private var sleepJob: Job? = null

    private val _playing = MutableStateFlow<RadioStationRow?>(null)
    val playing: StateFlow<RadioStationRow?> = _playing
    private val _sleepTimer = MutableStateFlow<RadioSleepTimerState?>(null)
    val sleepTimer: StateFlow<RadioSleepTimerState?> = _sleepTimer
    /** 正在回放的服务端录制 id（与直播台 playing 互斥，二者至多一非空）。 */
    private val _playingRecordingId = MutableStateFlow<String?>(null)
    val playingRecordingId: StateFlow<String?> = _playingRecordingId
    /** 实际出声态（暂停/睡眠到点后为 false，UI 据此给继续入口）。 */
    private val _isPlaying = MutableStateFlow(false)
    val isPlayingFlow: StateFlow<Boolean> = _isPlaying
    /** 最近一次播放错误文案（新播放/停止时清空）。 */
    private val _playbackError = MutableStateFlow<String?>(null)
    val playbackError: StateFlow<String?> = _playbackError

    val isPlaying: Boolean get() = player.isPlaying

    /** fix204 媒体会话委托播放器（直播/录制回放进度状态真源）。 */
    val sessionPlayer: Player get() = player

    init {
        PlaybackService.attachRadioPlayer(this)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
            }

            override fun onPlayerError(error: PlaybackException) {
                _isPlaying.value = false
                val name = _playing.value?.name
                _playbackError.value = when {
                    name != null ->
                        "「$name」播放失败：流地址不可达或格式不支持，" +
                            "可点「重试播放」"
                    // 录制回放失败不是电台流的问题，文案分开，
                    // 免得用户去查电台地址
                    _playingRecordingId.value != null ->
                        "录制回放失败：文件不可达或格式不支持，可稍后重试"
                    else -> "播放失败：流地址不可达或格式不支持，可稍后重试"
                }
            }
        })
    }

    fun play(station: RadioStationRow) {
        // fix204 电台接管媒体会话：锁屏/通知栏显台名/标签/台标
        PlaybackService.ensureStarted(context)
        PlaybackService.setSessionMode(
            PlaybackSessionMode.RADIO,
            title = station.name,
            artist = station.country.orEmpty(),
            subtitle = "直播",
            artworkUrl = station.faviconUrl,
        )
        // 同台同地址重播（最近播放/旋钮/台名误点）：已在播不
        // 断流重连，暂停中直接续播到直播边缘；出错/已结束/
        // 地址已变才走下面的完整重载
        val current = _playing.value
        if (current?.id == station.id &&
            current.streamUrl == station.streamUrl &&
            _playingRecordingId.value == null &&
            player.playerError == null &&
            player.playbackState != Player.STATE_ENDED &&
            player.playbackState != Player.STATE_IDLE
        ) {
            _playing.value = station
            if (!player.isPlaying) {
                player.seekToDefaultPosition()
                player.play()
            }
            return
        }
        // 清掉录制回放的鉴权头，避免 Bearer 泄漏给电台源站
        httpFactory.setDefaultRequestProperties(emptyMap())
        _playingRecordingId.value = null
        _playbackError.value = null
        player.setMediaItem(
            MediaItem.Builder()
                .setUri(station.streamUrl)
                .setMediaId(station.id)
                .build(),
        )
        player.prepare()
        player.play()
        _playing.value = station
    }

    /**
     * 回放服务端已录文件：url 为服务端 origin + playbackUrl，
     * headers 带 Authorization Bearer（同 NAS stream 口径）。
     * 与直播互斥：playing 清空，UI 据 playingRecordingId 标记。
     */
    fun playRecording(recordingId: String, url: String,
                      headers: Map<String, String> = emptyMap()) {
        // fix204 录制回放同样接管会话，不残留上一模式
        PlaybackService.ensureStarted(context)
        PlaybackService.setSessionMode(
            PlaybackSessionMode.RADIO,
            title = "电台录制回放",
            subtitle = "录制回放",
        )
        httpFactory.setDefaultRequestProperties(headers)
        _playing.value = null
        _playbackError.value = null
        _playingRecordingId.value = recordingId
        player.setMediaItem(
            MediaItem.Builder()
                .setUri(url)
                .setMediaId(recordingId)
                .build(),
        )
        player.prepare()
        player.play()
    }

    fun toggle() {
        // 无当前台/录制时不空转 play()（界面本不该给出入口，
        // 兜底防状态错位时按了没反应又无提示的假播放）
        if (_playing.value == null && _playingRecordingId.value == null) return
        if (player.isPlaying) {
            player.pause()
            return
        }
        when {
            // 出错后直接 play 不恢复，须重新 prepare 同一 MediaItem
            player.playerError != null -> {
                _playbackError.value = null
                player.prepare()
            }
            // 直播流被源站断开到 ENDED：重新 prepare 重连，
            // 直接 play 只会停在结束态装作继续播放
            player.playbackState == Player.STATE_ENDED &&
                _playing.value != null -> player.prepare()
            // 录制文件播完再续：回到开头
            player.playbackState == Player.STATE_ENDED ->
                player.seekTo(0)
            // 直播暂停续播跳到直播边缘，不播暂停期间的旧缓冲
            _playing.value != null -> player.seekToDefaultPosition()
        }
        player.play()
    }

    fun stop() {
        // fix204 电台停止回听歌会话（当前确为电台会话时，
        // setSessionMode 由宿主胶囊状态随后校准）
        PlaybackService.setSessionMode(PlaybackSessionMode.SONG)
        player.stop()
        _playing.value = null
        _playingRecordingId.value = null
        _isPlaying.value = false
        _playbackError.value = null
        httpFactory.setDefaultRequestProperties(emptyMap())
        setSleepTimer(null)
    }

    /**
     * 设定/取消电台睡眠定时：null 或 <=0 即取消（与歌曲侧同口径，
     * 旧实现负数会 delay 立即返回、刚设定就暂停）；重设先取消旧
     * Job。每 15s 刷新剩余分钟；到点 pause（当前台保留，UI 可
     * 继续播放）并清状态。取消后旧 Job 即使已过 delay 也不误停。
     */
    fun setSleepTimer(minutes: Int?) {
        if (minutes == null || minutes <= 0) {
            sleepJob?.cancel()
            sleepJob = null
            _sleepTimer.value = null
            return
        }
        // 上限 24 小时：防异常大分钟数让剩余分钟换算溢出
        val cappedMinutes = minutes.coerceAtMost(24 * 60)
        setSleepTimerDeadline(
            System.currentTimeMillis() + cappedMinutes * 60_000L,
            cappedMinutes)
    }

    /** fix203 按截止时刻设定（歌曲转移用，保留原设定分钟数）。 */
    fun setSleepTimerDeadline(deadlineEpochMs: Long, minutes: Int) {
        sleepJob?.cancel()
        sleepJob = null
        val cappedMinutes = minutes.coerceAtMost(24 * 60)
        val deadline = deadlineEpochMs
        val remaining0 = ((deadline - System.currentTimeMillis() +
            59_999) / 60_000).toInt().coerceAtLeast(0)
        if (remaining0 <= 0) {
            _sleepTimer.value = null
            return
        }
        _sleepTimer.value =
            RadioSleepTimerState(cappedMinutes, deadline, remaining0)
        sleepJob = scope.launch {
            while (isActive) {
                val remainingMs = deadline - System.currentTimeMillis()
                if (remainingMs <= 0) break
                _sleepTimer.value = RadioSleepTimerState(
                    minutes = cappedMinutes,
                    deadlineEpochMs = deadline,
                    remainingMinutes = ((remainingMs + 59_999) / 60_000).toInt(),
                )
                delay(minOf(remainingMs, 15_000L))
            }
            if (isActive) {
                player.pause()
                _isPlaying.value = false
                _sleepTimer.value = null
            }
        }
    }

    fun release() {
        sleepJob?.cancel()
        sleepJob = null
        _sleepTimer.value = null
        _playing.value = null
        _playingRecordingId.value = null
        _isPlaying.value = false
        player.release()
    }

    companion object {
        /** 目录条目转可播放行（未收藏也可先试听）。 */
        fun transientRow(station: RadioBrowserStation): RadioStationRow {
            val now = Instant.now().toString()
            return RadioStationRow(
                id = "rb:${station.uuid}", name = station.name,
                streamUrl = station.streamUrl, country = station.country,
                language = station.language,
                tagsJson = JSONArray(station.tags).toString(),
                faviconUrl = station.faviconUrl,
                origin = "radio_browser", isFavorite = false,
                createdAt = now, updatedAt = now,
            )
        }
    }
}
