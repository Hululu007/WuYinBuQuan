package com.musicfusion.app.plugin

import org.json.JSONArray
import org.json.JSONObject

/**
 * 双格式适配器（静态代码，未编译验证；CI 首跑校准）。
 * 语义与 protocol/src/adapters.ts 一致。JS 侧调用经 [JsRuntime.evalJson]：
 * 脚本为带 return 的语句块，宿主包装为 async 并 JSON.stringify 结果回传；
 * 入参一律 JSON 字面量嵌入，避免字符串转义问题（rawJson 原样透传）。
 * 插件对象在上下文内以 globalThis.__mfPlugin（MusicFree 导出对象）/
 * globalThis.__mfLxHandler（LX request handler）持有，见 QuickJsPluginEngine。
 */

interface JsRuntime {
    /** 在独立上下文执行带 return 的脚本块，返回 JSON 字符串；超时抛 PluginTimeoutException。 */
    suspend fun evalJson(script: String, timeoutMs: Long): String
    fun close()
}

class PluginTimeoutException(message: String) : Exception(message)
class PluginCapabilityException(message: String) : Exception(message)
class PluginCallException(message: String) : Exception(message)

object QualityMapping {
    fun tierToLx(tier: QualityTier): String = when (tier) {
        QualityTier.LOW -> "128k"
        QualityTier.STANDARD -> "320k"
        QualityTier.HIGH -> "flac"
        QualityTier.SUPER -> "flac24bit"
    }

    fun tierToMusicFree(tier: QualityTier): String = tier.name.lowercase()
}

private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) optString(key).ifBlank { null } else null

private fun parseHeaders(obj: JSONObject?): Map<String, String> {
    if (obj == null) return emptyMap()
    val out = mutableMapOf<String, String>()
    obj.keys().forEach { k -> out[k] = obj.optString(k) }
    return out
}

/** MusicFree mediaItem JSON -> PluginTrack（rawJson 保存原始对象，扩展字段不丢）。 */
internal fun musicFreeItemToTrack(item: JSONObject): PluginTrack {
    val artist = item.optStringOrNull("artist")
    val qualities = item.optJSONObject("qualities")?.let { q ->
        q.keys().asSequence().toList()
    } ?: emptyList()
    return PluginTrack(
        platformSongId = item.opt("id")?.toString() ?: "",
        title = item.optString("title"),
        artists = artist?.split(Regex("\\s*[/、&]\\s*"))?.filter { it.isNotBlank() }
            ?: emptyList(),
        album = item.optStringOrNull("album"),
        durationMs = if (item.has("duration") && !item.isNull("duration"))
            (item.optDouble("duration") * 1000).toLong() else null,
        coverUrl = item.optStringOrNull("artwork"),
        qualities = qualities,
        rawJson = item.toString(),
    )
}

class MusicFreeAdapter(
    override val manifest: PluginManifest,
    private val runtime: JsRuntime,
) : LoadedPlugin {

    override suspend fun search(keyword: String, page: Int): SearchPage {
        if (PluginCapability.SEARCH !in manifest.capabilities)
            throw PluginCapabilityException("${manifest.name} 未声明 search")
        val kw = JSONObject.quote(keyword)
        val json = runtime.evalJson(
            "return await globalThis.__mfPlugin.search($kw, $page, \"music\");",
            timeoutMs = 15_000,
        )
        val root = JSONObject(json)
        val data = root.optJSONArray("data") ?: JSONArray()
        val tracks = (0 until data.length()).map { musicFreeItemToTrack(data.getJSONObject(it)) }
        return SearchPage(tracks, page, hasMore = !root.optBoolean("isEnd", true))
    }

    override suspend fun playUrl(track: PluginTrack, quality: QualityTier): PlayUrlResult {
        val q = QualityMapping.tierToMusicFree(quality)
        // getMediaSource 缺失时回退 qualities[quality].url / url（protocol 语义）
        val json = runtime.evalJson(
            """
            const item = ${track.rawJson};
            const p = globalThis.__mfPlugin;
            if (typeof p.getMediaSource === "function") {
              const r = await p.getMediaSource(item, "$q");
              if (r && r.url) return r;
            }
            const qUrl = item.qualities && item.qualities["$q"] && item.qualities["$q"].url;
            if (qUrl) return { url: qUrl };
            if (item.url) return { url: item.url };
            return null;
            """.trimIndent(),
            timeoutMs = 10_000,
        )
        if (json == "null") throw PluginCallException("${manifest.name} 取链返回空")
        val root = JSONObject(json)
        val url = root.optStringOrNull("url")
            ?: throw PluginCallException("${manifest.name} 取链无 url")
        val maxAge = if (root.has("maxAge") && !root.isNull("maxAge"))
            root.optLong("maxAge") else null
        return PlayUrlResult(
            url = url,
            headers = parseHeaders(root.optJSONObject("headers")),
            quality = quality,
            expiresAtMs = when {
                maxAge == null || maxAge < 0 -> null
                maxAge == 0L -> System.currentTimeMillis()
                else -> System.currentTimeMillis() + maxAge * 1000
            },
        )
    }

    override suspend fun lyricJson(track: PluginTrack): String? {
        if (PluginCapability.LYRIC !in manifest.capabilities) return null
        val json = runtime.evalJson(
            "return await globalThis.__mfPlugin.getLyric(${track.rawJson});",
            timeoutMs = 10_000,
        )
        if (json == "null") return null
        return musicFreeLyricToLinesJson(JSONObject(json))
    }

    /**
     * 二期 MV：插件扩展约定 mvSearch(item, keyword) / mvUrl(candidate, quality)
     * （protocol 二期口径，非 MusicFree 上游标准方法；插件未实现返回空/null，
     * 宿主回落纯听歌。主流插件实测时按其实际 MV 方法名补别名。）
     */
    override suspend fun mvSearch(track: PluginTrack, keyword: String?): List<MvCandidate> {
        if (PluginCapability.MV !in manifest.capabilities) return emptyList()
        val kw = JSONObject.quote(keyword ?: "${track.title} ${track.artists.joinToString(" ")} MV")
        val json = runtime.evalJson(
            """
            const p = globalThis.__mfPlugin;
            const fn = p.mvSearch || p.searchMv || p.getMv;
            if (typeof fn !== "function") return [];
            const r = await fn.call(p, ${track.rawJson}, $kw);
            return Array.isArray(r) ? r : (r && r.data) || [];
            """.trimIndent(),
            timeoutMs = 15_000,
        )
        val arr = org.json.JSONArray(json)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            MvCandidate(
                platformMvId = o.optString("id", o.optString("platformMvId")),
                title = o.optString("title", o.optString("name")),
                artists = o.optString("artist").takeIf { it.isNotBlank() }
                    ?.let { listOf(it) } ?: emptyList(),
                durationMs = o.optLong("durationMs").takeIf { it > 0 }
                    ?: o.optLong("duration").takeIf { it > 0 }?.times(1000),
                coverUrl = o.optStringOrNull("artwork") ?: o.optStringOrNull("coverUrl"),
                hasAudioTrack = if (o.has("hasAudioTrack")) o.optBoolean("hasAudioTrack") else null,
                offsetMs = if (o.has("offsetMs")) o.optLong("offsetMs") else null,
                alignConfidence = if (o.has("alignConfidence"))
                    o.optDouble("alignConfidence") else null,
                rawJson = o.toString(),
            )
        }.filter { it.platformMvId.isNotBlank() }
    }

    override suspend fun mvUrl(candidate: MvCandidate, quality: String?): MvUrlResult? {
        if (PluginCapability.MV !in manifest.capabilities) return null
        val q = JSONObject.quote(quality ?: "720p")
        val json = runtime.evalJson(
            """
            const p = globalThis.__mfPlugin;
            const fn = p.mvUrl || p.getMvUrl || p.getMvSource;
            if (typeof fn !== "function") return null;
            return await fn.call(p, ${candidate.rawJson}, $q);
            """.trimIndent(),
            timeoutMs = 10_000,
        )
        if (json == "null") return null
        val o = JSONObject(json)
        val url = o.optStringOrNull("url") ?: return null
        return MvUrlResult(
            url = url,
            headers = parseHeaders(o.optJSONObject("headers")),
            quality = o.optStringOrNull("quality"),
            hasAudioTrack = if (o.has("hasAudioTrack")) o.optBoolean("hasAudioTrack")
                else candidate.hasAudioTrack,
            offsetMs = if (o.has("offsetMs")) o.optLong("offsetMs") else candidate.offsetMs,
            alignConfidence = if (o.has("alignConfidence"))
                o.optDouble("alignConfidence") else candidate.alignConfidence,
        )
    }

    /**
     * 三期 K 歌伴奏：插件扩展约定 accompaniment(item, keyword)
     * （protocol 三期口径，非 MusicFree 上游标准方法；别名
     * searchAccompaniment / getAccompaniment，插件未实现返回空，
     * 宿主提示无伴奏来源。返回数组或 { data: [...] }。
     * 字段映射：candidateId←id/candidateId，tier 字符串校验
     * （未知 tier 丢弃候选），duration 秒 / durationMs 毫秒兼容，
     * durationDiffMs 带符号（候选-原曲）未报时现算，pluginId 以 manifest 为准。）
     */
    override suspend fun accompaniment(
        track: PluginTrack,
        keyword: String?,
    ): List<AccompanimentCandidate> {
        if (PluginCapability.ACCOMPANIMENT !in manifest.capabilities)
            return emptyList()
        val kw = JSONObject.quote(
            keyword ?: "${track.title} ${track.artists.joinToString(" ")} 伴奏")
        val json = runtime.evalJson(
            """
            const p = globalThis.__mfPlugin;
            const fn = p.accompaniment || p.searchAccompaniment ||
                p.getAccompaniment;
            if (typeof fn !== "function") return [];
            const r = await fn.call(p, ${track.rawJson}, $kw);
            return Array.isArray(r) ? r : (r && r.data) || [];
            """.trimIndent(),
            timeoutMs = 15_000,
        )
        val arr = JSONArray(json)
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val tier = AccompanimentTier.fromWire(o.optStringOrNull("tier"))
                ?: return@mapNotNull null
            val durationMs = o.optLong("durationMs").takeIf { it > 0 }
                ?: o.optDouble("duration").takeIf { it > 0 }
                    ?.let { (it * 1000).toLong() }
            AccompanimentCandidate(
                candidateId = o.optString("candidateId", o.optString("id")),
                tier = tier,
                title = o.optString("title", o.optString("name")),
                artists = o.optJSONArray("artists")?.let { list ->
                    (0 until list.length()).map { list.optString(it) }
                        .filter { it.isNotBlank() }
                } ?: o.optString("artist").takeIf { it.isNotBlank() }
                    ?.split(Regex("\\s*[/、&]\\s*"))
                    ?.filter { it.isNotBlank() }
                    ?: emptyList(),
                pluginId = manifest.id,
                durationMs = durationMs,
                // 带符号时长差（候选-原曲），与 protocol 口径一致
                durationDiffMs = o.optLong("durationDiffMs")
                    .takeIf { o.has("durationDiffMs") && !o.isNull("durationDiffMs") }
                    ?: if (durationMs != null && track.durationMs != null)
                        durationMs - track.durationMs
                    else null,
                matchConfidence = if (o.has("matchConfidence") &&
                    !o.isNull("matchConfidence"))
                    o.optDouble("matchConfidence").coerceIn(0.0, 1.0) else null,
                hasVocalTrack = if (o.has("hasVocalTrack") &&
                    !o.isNull("hasVocalTrack"))
                    o.optBoolean("hasVocalTrack") else null,
                quality = o.optStringOrNull("quality"),
                format = o.optStringOrNull("format"),
                rawJson = o.toString(),
            )
        }.filter { it.candidateId.isNotBlank() }
    }

    /**
     * 三期 K 歌伴奏取链：插件扩展约定 accompanimentUrl(candidate, quality)
     * （别名 getAccompanimentUrl / getAccompanimentSource，仿 mvUrl；
     * 插件未实现返回 null）。返回 { url, headers?, vocalUrl?,
     * vocalHeaders?, tier?, quality?, format?, maxAge?, offsetMs?,
     * vocalOffsetMs?, matchConfidence?, hasVocalTrack? }，vocal 也可
     * 为嵌套 { vocal: { url, headers } }；缺省字段回落候选声明，
     * hasVocalTrack 以实际 vocalUrl 为准（无 vocalUrl 记 false）。
     */
    override suspend fun accompanimentUrl(
        candidate: AccompanimentCandidate,
        quality: String?,
    ): AccompanimentUrlResult? {
        if (PluginCapability.ACCOMPANIMENT !in manifest.capabilities)
            return null
        val q = JSONObject.quote(quality ?: candidate.quality ?: "320k")
        val json = runtime.evalJson(
            """
            const p = globalThis.__mfPlugin;
            const fn = p.accompanimentUrl || p.getAccompanimentUrl ||
                p.getAccompanimentSource;
            if (typeof fn !== "function") return null;
            return await fn.call(p, ${candidate.rawJson}, $q);
            """.trimIndent(),
            timeoutMs = 10_000,
        )
        if (json == "null") return null
        val o = JSONObject(json)
        val url = o.optStringOrNull("url") ?: return null
        val vocalObj = o.optJSONObject("vocal")
        val vocalUrl = o.optStringOrNull("vocalUrl")
            ?: vocalObj?.optStringOrNull("url")
        val maxAge = if (o.has("maxAge") && !o.isNull("maxAge"))
            o.optLong("maxAge") else null
        return AccompanimentUrlResult(
            url = url,
            headers = parseHeaders(o.optJSONObject("headers")),
            vocalUrl = vocalUrl,
            vocalHeaders = parseHeaders(
                o.optJSONObject("vocalHeaders")
                    ?: vocalObj?.optJSONObject("headers")),
            tier = AccompanimentTier.fromWire(o.optStringOrNull("tier"))
                ?: candidate.tier,
            quality = o.optStringOrNull("quality") ?: candidate.quality,
            format = o.optStringOrNull("format") ?: candidate.format,
            expiresAtMs = when {
                maxAge == null || maxAge < 0 -> null
                maxAge == 0L -> System.currentTimeMillis()
                else -> System.currentTimeMillis() + maxAge * 1000
            },
            offsetMs = if (o.has("offsetMs") && !o.isNull("offsetMs"))
                o.optLong("offsetMs") else null,
            vocalOffsetMs = if (o.has("vocalOffsetMs") &&
                !o.isNull("vocalOffsetMs"))
                o.optLong("vocalOffsetMs") else null,
            matchConfidence = if (o.has("matchConfidence") &&
                !o.isNull("matchConfidence"))
                o.optDouble("matchConfidence").coerceIn(0.0, 1.0)
            else candidate.matchConfidence,
            hasVocalTrack = vocalUrl != null,
        )
    }

    override fun close() = runtime.close()
}

/** MusicFree getLyric 结果 -> 统一 LyricLine[] JSON（lines 逐字优先，rawLrc 兜底）。 */
internal fun musicFreeLyricToLinesJson(raw: JSONObject): String? {
    val lines = raw.optJSONArray("lines")
    if (lines != null && lines.length() > 0) {
        val out = JSONArray()
        for (i in 0 until lines.length()) {
            val l = lines.getJSONObject(i)
            val start = l.optLong("start")
            val o = JSONObject()
                .put("startMs", start)
                .put("endMs", if (l.has("end") && !l.isNull("end")) l.optLong("end") else start + 5000)
                .put("text", l.optString("original"))
            l.optStringOrNull("translation")?.let { o.put("translation", it) }
            l.optJSONArray("words")?.let { words ->
                val ws = JSONArray()
                for (j in 0 until words.length()) {
                    val w = words.getJSONObject(j)
                    ws.put(
                        JSONObject()
                            .put("text", w.optString("text"))
                            .put("startMs", w.optLong("start"))
                            .put("endMs", w.optLong("end")),
                    )
                }
                o.put("words", ws)
            }
            out.put(o)
        }
        return out.toString()
    }
    val rawLrc = raw.optStringOrNull("rawLrc") ?: return null
    return parseLrcToLinesJson(rawLrc, raw.optStringOrNull("translation"))
}

/** 行级 LRC -> LyricLine[] JSON（endMs 取下一行 start，末行 +5s；translation 按时间对齐）。 */
internal fun parseLrcToLinesJson(raw: String, translationRaw: String? = null): String {
    fun parse(text: String): List<Pair<Long, String>> {
        val re = Regex("""\[(\d+):(\d+)(?:\.(\d+))?](.*)""")
        return text.lineSequence().mapNotNull { line ->
            val m = re.find(line) ?: return@mapNotNull null
            val ms = m.groupValues[1].toLong() * 60_000 +
                m.groupValues[2].toLong() * 1000 +
                m.groupValues[3].padEnd(3, '0').take(3).toLongOrNull().let { it ?: 0 }
            ms to m.groupValues[4]
        }.sortedBy { it.first }.toList()
    }
    val main = parse(raw)
    val trans = translationRaw?.let { parse(it).toMap() }
    val out = JSONArray()
    main.forEachIndexed { i, (start, text) ->
        val o = JSONObject()
            .put("startMs", start)
            .put("endMs", main.getOrNull(i + 1)?.first ?: start + 5000)
            .put("text", text)
        trans?.get(start)?.let { o.put("translation", it) }
        out.put(o)
    }
    return out.toString()
}

/**
 * LX 适配器：事件总线脚本，无 search（UI 不列入搜索来源），
 * musicUrl 返回纯 URL 字符串（无 headers 通道），lyric 仅 local 源。
 * mv / accompaniment / accompanimentUrl 无 LX 通道，不覆写（默认空）。
 * rawJson 为宿主构造的 musicInfo（换源时由适配层组装，见 PlaybackQueue 注释）。
 */
class LxAdapter(
    override val manifest: PluginManifest,
    private val runtime: JsRuntime,
    val sourceKeys: List<String>,
) : LoadedPlugin {

    override suspend fun search(keyword: String, page: Int): SearchPage =
        throw PluginCapabilityException("LX 插件无 search 能力，仅作换源取链")

    /** 从 rawJson 的 source 字段或已声明源中选派发源 key。 */
    private fun sourceOf(track: PluginTrack): String {
        val declared = runCatching {
            JSONObject(track.rawJson).optStringOrNull("source")
        }.getOrNull()
        return declared?.takeIf { it in sourceKeys } ?: sourceKeys.firstOrNull()
            ?: throw PluginCallException("${manifest.name} 未声明任何源")
    }

    override suspend fun playUrl(track: PluginTrack, quality: QualityTier): PlayUrlResult {
        val payload = JSONObject()
            .put("source", sourceOf(track))
            .put("action", "musicUrl")
            .put(
                "info", JSONObject()
                    .put("type", QualityMapping.tierToLx(quality))
                    .put("musicInfo", JSONObject(track.rawJson)),
            )
        val json = runtime.evalJson(
            "return await globalThis.__mfLxHandler($payload);",
            timeoutMs = 10_000,
        )
        val url = runCatching { JSONObject(json).optStringOrNull("url") }.getOrNull()
            ?: json.trim().removeSurrounding("\"").ifBlank { null }
            ?: throw PluginCallException("${manifest.name} 取链返回空")
        return PlayUrlResult(url = url, quality = quality)
    }

    override suspend fun lyricJson(track: PluginTrack): String? {
        if ("local" !in sourceKeys) return null
        val payload = JSONObject()
            .put("source", "local")
            .put("action", "lyric")
            .put("info", JSONObject().put("musicInfo", JSONObject(track.rawJson)))
        val json = runtime.evalJson(
            "return await globalThis.__mfLxHandler($payload);",
            timeoutMs = 10_000,
        )
        if (json == "null") return null
        return lxLyricToLinesJson(JSONObject(json))
    }

    override fun close() = runtime.close()
}

/** LX 歌词结果 -> LyricLine[] JSON（lxlyric 逐字优先，否则行级 LRC）。 */
internal fun lxLyricToLinesJson(raw: JSONObject): String? {
    val lxlyric = raw.optStringOrNull("lxlyric")
    if (lxlyric != null) {
        val headRe = Regex("""\[(\d+):(\d+)(?:\.(\d+))?](.*)""")
        val segRe = Regex("""<(\d+),(\d+)>([^<]*)""")
        val out = JSONArray()
        for (line in lxlyric.lineSequence()) {
            val head = headRe.find(line) ?: continue
            val startMs = head.groupValues[1].toLong() * 60_000 +
                head.groupValues[2].toLong() * 1000 +
                (head.groupValues[3].padEnd(3, '0').take(3).toLongOrNull() ?: 0)
            val words = JSONArray()
            val text = StringBuilder()
            var lastEnd = startMs + 5000
            for (seg in segRe.findAll(head.groupValues[4])) {
                val off = seg.groupValues[1].toLong()
                val dur = seg.groupValues[2].toLong()
                words.put(
                    JSONObject()
                        .put("text", seg.groupValues[3])
                        .put("startMs", startMs + off)
                        .put("endMs", startMs + off + dur),
                )
                text.append(seg.groupValues[3])
                lastEnd = startMs + off + dur
            }
            if (words.length() == 0) continue
            out.put(
                JSONObject()
                    .put("startMs", startMs).put("endMs", lastEnd)
                    .put("text", text.toString()).put("words", words),
            )
        }
        if (out.length() > 0) return out.toString()
    }
    val lyric = raw.optStringOrNull("lyric") ?: return null
    return parseLrcToLinesJson(lyric, raw.optStringOrNull("tlyric"))
}
