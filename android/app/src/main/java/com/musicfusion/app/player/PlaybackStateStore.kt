package com.musicfusion.app.player

import android.content.Context
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.SourceBadgeUi
import com.musicfusion.app.plugin.PluginTrack
import com.musicfusion.app.plugin.QualityTier
import org.json.JSONArray
import org.json.JSONObject

/**
 * fix245 播放状态持久化：后台切走进程被系统回收后，切回
 * App 播放详情变空壳（无歌名封面、0:00）。队列/下标/进度/
 * 播放方式/队列手动音质落盘，进程重建恢复为暂停态当前曲，
 * 点播放按恢复进度续播；在线来源连原始插件对象一起存，
 * 恢复后取链不缺原始信息。只存本机 SharedPreferences，
 * 不上传、不含直链（直链会过期，恢复后重新取链）。
 */
data class PersistedPlayback(
    val queue: List<MergedTrackUi>,
    val index: Int,
    val sourceIndex: Int,
    val positionMs: Long,
    val playOrder: PlayOrder,
    val temporaryQuality: QualityTier?,
    /** locator → 原始插件歌曲（恢复后注册回 trackOf）。 */
    val rawTracks: Map<String, PluginTrack>,
)

object PlaybackStateStore {
    private const val PREFS = "playback_state"
    private const val KEY = "state_json"
    private const val MAX_QUEUE = 100
    private const val MAX_RAW_CHARS = 20_000

    fun save(
        context: Context,
        queue: List<MergedTrackUi>,
        index: Int,
        sourceIndex: Int,
        positionMs: Long,
        playOrder: PlayOrder,
        temporaryQuality: QualityTier?,
        trackOf: (SourceBadgeUi) -> PluginTrack?,
    ) {
        if (queue.isEmpty() || index !in queue.indices) {
            clear(context)
            return
        }
        // 队列过长只存当前曲前后窗口，恢复下标随之平移
        val from = maxOf(0, minOf(index - 20, queue.size - MAX_QUEUE))
        val window = queue.subList(
            from, minOf(queue.size, from + MAX_QUEUE))
        val tracks = JSONArray()
        window.forEach { track ->
            val sources = JSONArray()
            track.sources.forEach { badge ->
                val raw = if (badge.kind == BadgeKind.ONLINE)
                    trackOf(badge) else null
                sources.put(JSONObject().apply {
                    put("kind", badge.kind.name)
                    put("pluginId", badge.pluginId ?: JSONObject.NULL)
                    put("label", badge.label)
                    put("bestQuality",
                        badge.bestQuality ?: JSONObject.NULL)
                    put("qualities", JSONArray(badge.qualities))
                    put("available", badge.available)
                    put("locator", badge.locator)
                    put("reliability", badge.reliability)
                    put("sourceId", badge.sourceId ?: JSONObject.NULL)
                    put("trackTitle",
                        badge.trackTitle ?: JSONObject.NULL)
                    put("trackArtists", JSONArray(badge.trackArtists))
                    put("trackCoverUrl",
                        badge.trackCoverUrl ?: JSONObject.NULL)
                    if (raw != null &&
                        raw.rawJson.length <= MAX_RAW_CHARS) {
                        put("raw", JSONObject().apply {
                            put("platformSongId", raw.platformSongId)
                            put("title", raw.title)
                            put("artists", JSONArray(raw.artists))
                            put("album", raw.album ?: JSONObject.NULL)
                            put("durationMs",
                                raw.durationMs ?: JSONObject.NULL)
                            put("coverUrl",
                                raw.coverUrl ?: JSONObject.NULL)
                            put("mvId", raw.mvId ?: JSONObject.NULL)
                            put("qualities", JSONArray(raw.qualities))
                            put("rawJson", raw.rawJson)
                        })
                    }
                })
            }
            tracks.put(JSONObject().apply {
                put("title", track.title)
                put("artists", JSONArray(track.artists))
                put("album", track.album ?: JSONObject.NULL)
                put("durationMs", track.durationMs ?: JSONObject.NULL)
                put("coverUrl", track.coverUrl ?: JSONObject.NULL)
                put("hasMv", track.hasMv)
                put("mvId", track.mvId ?: JSONObject.NULL)
                put("hasAccompaniment", track.hasAccompaniment)
                put("sources", sources)
                put("inLibrary", track.inLibrary)
                put("recordingId", track.recordingId ?: JSONObject.NULL)
            })
        }
        val json = JSONObject().apply {
            put("queue", tracks)
            put("index", index - from)
            put("sourceIndex", sourceIndex)
            put("positionMs", positionMs.coerceAtLeast(0))
            put("playOrder", playOrder.name)
            put("temporaryQuality",
                temporaryQuality?.name ?: JSONObject.NULL)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, json.toString()).apply()
    }

    fun load(context: Context): PersistedPlayback? = runCatching {
        val text = context
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return null
        val json = JSONObject(text)
        val rawTracks = mutableMapOf<String, PluginTrack>()
        val tracksJson = json.getJSONArray("queue")
        val queue = (0 until tracksJson.length()).map { i ->
            val t = tracksJson.getJSONObject(i)
            val sourcesJson = t.getJSONArray("sources")
            val sources = (0 until sourcesJson.length()).map { j ->
                val b = sourcesJson.getJSONObject(j)
                val badge = SourceBadgeUi(
                    kind = BadgeKind.valueOf(b.getString("kind")),
                    pluginId = b.optStringOrNull("pluginId"),
                    label = b.getString("label"),
                    bestQuality = b.optStringOrNull("bestQuality"),
                    qualities = b.optJSONArray("qualities")
                        .toStringList(),
                    available = b.optBoolean("available", true),
                    locator = b.getString("locator"),
                    reliability = b.optDouble("reliability", 0.5),
                    sourceId = b.optStringOrNull("sourceId"),
                    trackTitle = b.optStringOrNull("trackTitle"),
                    trackArtists = b.optJSONArray("trackArtists")
                        .toStringList(),
                    trackCoverUrl = b.optStringOrNull("trackCoverUrl"),
                )
                b.optJSONObject("raw")?.let { raw ->
                    rawTracks[badge.locator] = PluginTrack(
                        platformSongId =
                            raw.getString("platformSongId"),
                        title = raw.getString("title"),
                        artists = raw.optJSONArray("artists")
                            .toStringList(),
                        album = raw.optStringOrNull("album"),
                        durationMs = if (raw.isNull("durationMs"))
                            null else raw.optLong("durationMs"),
                        coverUrl = raw.optStringOrNull("coverUrl"),
                        mvId = raw.optStringOrNull("mvId"),
                        qualities = raw.optJSONArray("qualities")
                            .toStringList(),
                        rawJson = raw.optString("rawJson", "{}"),
                    )
                }
                badge
            }
            MergedTrackUi(
                title = t.getString("title"),
                artists = t.optJSONArray("artists").toStringList(),
                album = t.optStringOrNull("album"),
                durationMs = if (t.isNull("durationMs")) null
                    else t.optLong("durationMs"),
                coverUrl = t.optStringOrNull("coverUrl"),
                hasMv = t.optBoolean("hasMv"),
                mvId = t.optStringOrNull("mvId"),
                hasAccompaniment = t.optBoolean("hasAccompaniment"),
                sources = sources,
                inLibrary = t.optBoolean("inLibrary"),
                recordingId = t.optStringOrNull("recordingId"),
            )
        }
        val index = json.optInt("index", 0)
        if (queue.isEmpty() || index !in queue.indices) return null
        PersistedPlayback(
            queue = queue,
            index = index,
            sourceIndex = json.optInt("sourceIndex", 0)
                .coerceIn(0, maxOf(0,
                    queue[index].sources.lastIndex)),
            positionMs = json.optLong("positionMs", 0)
                .coerceAtLeast(0),
            playOrder = runCatching {
                PlayOrder.valueOf(json.optString("playOrder"))
            }.getOrDefault(PlayOrder.SEQUENTIAL),
            temporaryQuality = json.optStringOrNull(
                "temporaryQuality")?.let {
                runCatching { QualityTier.valueOf(it) }.getOrNull()
            },
            rawTracks = rawTracks,
        )
    }.getOrNull()

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (isNull(key)) null
        else optString(key).takeIf { it.isNotBlank() }

    private fun JSONArray?.toStringList(): List<String> =
        if (this == null) emptyList()
        else (0 until length()).mapNotNull {
            optString(it).takeIf { s -> s.isNotBlank() }
        }
}
