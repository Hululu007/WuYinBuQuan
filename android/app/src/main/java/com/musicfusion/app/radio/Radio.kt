package com.musicfusion.app.radio

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.musicfusion.app.data.db.AppDatabase
import com.musicfusion.app.data.db.RadioStationRow
import com.musicfusion.app.plugin.HostNetwork
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

/**
 * 电台最小集（静态代码，未编译验证）：
 * radio-browser 目录客户端（客户端直连，连接服务端后可切服务端代理缓存）、
 * 自定义流地址/M3U/PLS 导入、收藏落库（radio_stations 表）、
 * Media3 直播流播放 + 睡眠定时。国内台覆盖有限，靠自定义导入补充。
 */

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
            if (stream.isBlank()) return@mapNotNull null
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
                line.startsWith("http://") || line.startsWith("https://") -> {
                    out += (pendingName ?: line) to line
                    pendingName = null
                }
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
        return files.toSortedMap().map { (idx, url) -> (titles[idx] ?: url) to url }
    }

    fun parseAuto(text: String): List<Pair<String, String>> =
        if (text.contains("[playlist]", ignoreCase = true)) parsePls(text) else parseM3u(text)
}

class RadioRepository(
    private val database: AppDatabase,
    private val browser: RadioBrowserClient,
) {
    fun observeStations() = database.radioStations().observeAll()

    /** 目录浏览结果不落库，收藏时才 upsert（离线电台库为增强项）。 */
    suspend fun browseTop(limit: Int = 50): List<RadioBrowserStation> = browser.topVoted(limit)

    suspend fun searchDirectory(
        name: String? = null, country: String? = null,
        language: String? = null, tag: String? = null,
    ): List<RadioBrowserStation> = browser.search(name, country, language, tag)

    suspend fun favoriteFromDirectory(station: RadioBrowserStation) {
        val now = Instant.now().toString()
        database.radioStations().upsert(
            RadioStationRow(
                id = "rb:${station.uuid}",
                name = station.name,
                streamUrl = station.streamUrl,
                country = station.country,
                language = station.language,
                tagsJson = JSONArray(station.tags).toString(),
                faviconUrl = station.faviconUrl,
                origin = "radio_browser",
                isFavorite = true,
                createdAt = now, updatedAt = now,
            ),
        )
    }

    suspend fun addCustom(name: String, streamUrl: String): RadioStationRow {
        val now = Instant.now().toString()
        val row = RadioStationRow(
            id = UUID.randomUUID().toString(),
            name = name, streamUrl = streamUrl,
            origin = "custom", isFavorite = true,
            createdAt = now, updatedAt = now,
        )
        database.radioStations().upsert(row)
        return row
    }

    suspend fun importPlaylist(text: String): Int {
        val entries = PlaylistImport.parseAuto(text)
        entries.forEach { (name, url) -> addCustom(name, url) }
        return entries.size
    }

    suspend fun setFavorite(id: String, favorite: Boolean) =
        database.radioStations().setFavorite(id, favorite)

    suspend fun remove(id: String) = database.radioStations().delete(id)
}

/**
 * 电台播放器：独立 ExoPlayer 直播流（与歌曲队列互斥，UI 层切换时停另一方）。
 * 睡眠定时到点暂停。服务端电台录制回放复用同一播放器
 * （[playRecording]，playbackUrl 拼 origin + Bearer 头，与 NAS
 * 流同口径 DefaultHttpDataSource 注入）；录制本身在服务端拉流，
 * 本机不做录制（独立模式不可用，UI 明示）。
 */
class RadioPlayer(
    context: Context,
    private val scope: CoroutineScope,
) {
    private val httpFactory = DefaultHttpDataSource.Factory()
    private val player: ExoPlayer = ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
        .build()
    private var sleepJob: Job? = null

    private val _playing = MutableStateFlow<RadioStationRow?>(null)
    val playing: StateFlow<RadioStationRow?> = _playing
    private val _sleepMinutes = MutableStateFlow<Int?>(null)
    val sleepMinutes: StateFlow<Int?> = _sleepMinutes
    /** 正在回放的服务端录制 id（与直播台 playing 互斥，二者至多一非空）。 */
    private val _playingRecordingId = MutableStateFlow<String?>(null)
    val playingRecordingId: StateFlow<String?> = _playingRecordingId

    val isPlaying: Boolean get() = player.isPlaying

    fun play(station: RadioStationRow) {
        // 清掉录制回放的鉴权头，避免 Bearer 泄漏给电台源站
        httpFactory.setDefaultRequestProperties(emptyMap())
        _playingRecordingId.value = null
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
        httpFactory.setDefaultRequestProperties(headers)
        _playing.value = null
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
        if (player.isPlaying) player.pause() else player.play()
    }

    fun stop() {
        player.stop()
        _playing.value = null
        _playingRecordingId.value = null
        httpFactory.setDefaultRequestProperties(emptyMap())
        setSleepTimer(null)
    }

    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        _sleepMinutes.value = minutes
        if (minutes != null) {
            sleepJob = scope.launch {
                delay(minutes * 60_000L)
                player.pause()
                _sleepMinutes.value = null
            }
        }
    }

    fun release() {
        sleepJob?.cancel()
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
