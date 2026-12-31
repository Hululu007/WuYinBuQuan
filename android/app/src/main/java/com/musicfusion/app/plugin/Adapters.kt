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
    suspend fun evalJson(script: String, timeoutMs: Long, priority: Int = 0): String
    /** fix89 插件 console.warn/error 最近输出（已脱敏）。 */
    fun recentLogs(): List<String> = emptyList()
    /** fix90 最近插件请求轨迹（host/状态/耗时）。 */
    fun recentRequestTrace(): List<PluginRequestRecord> = emptyList()
    fun requestTraceMark(): Int = 0
    fun close()
}

/**
 * eval 优先级（fix66）：同一插件 QuickJS 上下文串行求值，队列按
 * 优先级插队。旧口径只有取链10/歌词5、其余全0——发现页后台
 * 歌单/榜单/MV 多路刷新与用户搜索同级 FIFO 排队，搜索点歌
 * 等后台跑完才轮到。分层：取链10 > 用户主动（搜索/详情/
 * MV/K歌候选）8 > 歌词5 > 发现页后台刷新-5。运行中的 eval
 * 不可抢占，靠后台超时收紧（12~15s）封顶阻塞。
 */
object EvalPriority {
    const val PLAYBACK = 10
    /** fix106 用户当前页详情（歌单/榜单/MV详情）最高优先，
     * 抢占后台聚合/推荐排队，仅次于取链播放。 */
    const val DETAIL = 9
    const val USER = 8
    const val LYRIC = 5
    /** fix250 小修 MV 两段预加载：同歌词级（≤5 可被取链
     *  抢占）。旧口径 USER=8 且先于 mvUrl 发起，同插件
     *  串行锁被相关/作者更多占住，取链排队等两段跑完
     *  （各最长 15s）正是 MV 取链慢主因之一。 */
    const val MV_SECTIONS = 5
    const val BACKGROUND = -5
}

class PluginTimeoutException(message: String) : Exception(message)
class PluginCapabilityException(message: String) : Exception(message)
class PluginCallException(message: String) : Exception(message)

/**
 * fix89 取链空返回（插件明确无此档/无链）：与抛错区分，
 * 回退链据此不重试首档、直接试下一档，诊断分类为空返回。
 */
class PluginEmptyResultException(message: String) : Exception(message)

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

/**
 * 封面字段别名归一（fix44 扩酷狗/汽水变体）：artwork 为 MusicFree
 * 标准，imgurl/cover_img/songimg 等为酷狗系插件常用字段。
 */
internal fun JSONObject.coverUrlOrNull(): String? {
    val aliases = listOf(
        "artwork", "pic", "picUrl", "cover", "coverUrl",
        "img", "image", "albumPic", "thumb",
        "imgurl", "imgUrl", "cover_img", "coverImg", "songimg",
        "album_img", "albumImg", "pic_url", "cover_url",
        "sizable_cover", "big_cover", "large_cover",
    )
    // fix263 封面值形态补齐：部分插件 artwork/cover
    // 是对象 {url/src/picUrl} 或数组，旧口径
    // optString 把对象转成 JSON 文本当 URL，Coil
    // 必失败只剩首字占位（专题详情除首曲外无封面
    // 的字段映射根因之一）；对象/数组内再找别名，
    // 字符串值像 JSON 对象文本也拒绝不当 URL。
    // fix263审查B2 对象内层键加 url/src（封面对象
    // 常见 {url:...}）；只内层加、顶层 aliases 不加
    // url，防把取链地址误作封面
    val innerAliases = listOf("url", "src") + aliases
    fun coverOf(obj: JSONObject): String? {
        for (key in aliases) {
            val v = obj.opt(key) ?: continue
            when (v) {
                is String -> v.trim().takeIf {
                    it.isNotEmpty() && !it.startsWith("{") &&
                        !it.startsWith("[")
                }?.let { return it }
                is JSONObject -> innerAliases
                    .firstNotNullOfOrNull { inner ->
                        v.optStringOrNull(inner)
                    }?.let { return it }
                is org.json.JSONArray -> {
                    for (i in 0 until v.length()) {
                        val e = v.opt(i)
                        if (e is String &&
                            e.isNotBlank()) return e
                        if (e is JSONObject) innerAliases
                            .firstNotNullOfOrNull { inner ->
                                e.optStringOrNull(inner)
                            }?.let { return it }
                    }
                }
            }
        }
        return null
    }
    val raw = coverOf(this)
        ?: optJSONObject("album")?.let { coverOf(it) }
        ?: optJSONObject("al")?.optStringOrNull("picUrl")
    return normalizeCoverUrl(raw)
}

/**
 * 封面 URL 归一（fix44）：协议相对 // 与 http 统一 https（无
 * cleartext 权限时 http 会被系统拦截）；{size} 模板替换 400；
 * 已知小图尺寸参数升大图去模糊——网易 param=140y140→800y800
 * （卡片大图显示约 500px，500 仍糊，fix45 升 800），
 * 网易图床无 param 时默认小图、补 param=800y800；
 * 酷狗路径尺寸段 /150/、/120/ 等→/400/。只改已知模式，不猜。
 * URL 带尺寸参数即 Coil 缓存 key 含尺寸，旧小图缓存不复用。
 */
internal fun normalizeCoverUrl(raw: String?): String? {
    val trimmed = raw?.trim()?.ifBlank { null } ?: return null
    var url = when {
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("http://") ->
            "https://" + trimmed.removePrefix("http://")
        else -> trimmed
    }
    url = url.replace("{size}", "400")
    // 网易云图片服务尺寸参数（param=宽y高），小图升 800y800
    url = url.replace(
        Regex("""([?&]param=)\d+y\d+"""), "$1" + "800y800")
    // 网易图床（*.music.126.net）无 param 时服务端默认小图，
    // 补大图参数（fix45 真机仍模糊根因）
    if (url.contains("music.126.net") && !url.contains("param=")) {
        url += (if (url.contains("?")) "&" else "?") + "param=800y800"
    }
    // 酷狗图片 CDN 路径尺寸段（imge.kugou.com/stdmusic/150/...）
    if (url.contains("kugou.com")) {
        url = url.replace(
            Regex("""/(60|80|100|120|150|180|200|240)/"""), "/400/")
    }
    return url
}

/** MV 标识别名归一：mvId/mvid/mv_id/videoId，及嵌套 mv.id；0/空视为无。 */
internal fun JSONObject.mvIdOrNull(): String? {
    val direct = listOf("mvId", "mvid", "mv_id", "videoId", "video_id")
        .firstNotNullOfOrNull { key ->
            if (has(key) && !isNull(key))
                opt(key)?.toString()?.trim()?.takeIf { it.isNotBlank() && it != "0" }
            else null
        }
    if (direct != null) return direct
    val mv = optJSONObject("mv") ?: return null
    return listOf("id", "mvId", "mvid").firstNotNullOfOrNull { key ->
        if (mv.has(key) && !mv.isNull(key))
            mv.opt(key)?.toString()?.trim()?.takeIf { it.isNotBlank() && it != "0" }
        else null
    }
}


/**
 * CDN 默认请求头（fix62）：主流插件 getMediaSource 多只回 {url}
 * 不带 headers，而 QQ/网易/酷狗等 CDN 按 Referer/UA 防盗链，
 * ExoPlayer 默认 UA 直连被回 403（ERROR_CODE_IO_BAD_HTTP_STATUS，
 * 界面「所有来源均不可用」——空壳问题非插件取链失败，链是好的）。
 * 按 URL host 补 Referer + 浏览器 UA；插件自带 headers 优先
 * （同名不覆盖，大小写不敏感比对）。未知 host 只补 UA。
 */
internal fun withCdnHeaders(
    url: String,
    headers: Map<String, String>,
): Map<String, String> {
    val host = runCatching { java.net.URI(url).host?.lowercase() }
        .getOrNull().orEmpty()
    val referer = when {
        host.endsWith("qqmusic.qq.com") || host.endsWith("music.tc.qq.com") ||
            host.endsWith("qq.com") -> "https://y.qq.com/"
        host.endsWith("music.126.net") || host.endsWith("163.com") ->
            "https://music.163.com/"
        host.endsWith("kugou.com") -> "https://www.kugou.com/"
        host.endsWith("kuwo.cn") -> "https://www.kuwo.cn/"
        host.endsWith("migu.cn") || host.endsWith("miguvideo.com") ->
            "https://music.migu.cn/"
        host.endsWith("bilibili.com") || host.endsWith("bilivideo.com") ||
            host.endsWith("hdslb.com") -> "https://www.bilibili.com/"
        else -> null
    }
    val defaults = mutableMapOf(
        "User-Agent" to "Mozilla/5.0 (Linux; Android 13) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36",
    )
    if (referer != null) defaults["Referer"] = referer
    val present = headers.keys.map { it.lowercase() }.toSet()
    return defaults.filterKeys { it.lowercase() !in present } + headers
}

private fun parseHeaders(obj: JSONObject?): Map<String, String> {
    if (obj == null) return emptyMap()
    val out = mutableMapOf<String, String>()
    obj.keys().forEach { k -> out[k] = obj.optString(k) }
    return out
}


/**
 * fix89 MV 候选形态归一（mvSearch/推荐共用）：标题 title/name，
 * 作者 artist/artistName/artists[]（字符串或 {name} 数组），
 * 时长 durationMs/duration（秒，兼容字符串），播放量
 * playCount/playcount/viewCount/views，封面走 coverUrlOrNull。
 */
/**
 * fix169 MV 候选可播性：插件有 mvUrl 取链方法，或候选自带
 * 视频地址字段（url/videoUrl/playUrl/mvUrl/streamUrl/
 * video_url/play_url/qualities[].url）。两者皆无的候选点按
 * 必然取不到地址（2026-12-27 全插件审计：ytmusic/audius/
 * ximalaya 无 MV 声明无取链方法，search 不校验 type 把普通
 * 歌曲/专辑当 MV 候选出卡），展示前过滤，不让用户点了才报错。
 */
internal fun mvCandidatePlayable(o: JSONObject, hasMvUrl: Boolean): Boolean {
    if (hasMvUrl) return true
    val urlKeys = listOf(
        "url", "videoUrl", "playUrl", "mvUrl", "streamUrl",
        "video_url", "play_url",
    )
    if (urlKeys.any { o.optStringOrNull(it) != null }) return true
    // fix171 音悦台 MV 候选视频流在 urls[].url（streamType 分档）
    val urls = o.optJSONArray("urls")
    if (urls != null && (0 until urls.length()).any { i ->
            urls.optJSONObject(i)?.optStringOrNull("url") != null
        }) return true
    val qualities = o.optJSONArray("qualities") ?: return false
    return (0 until qualities.length()).any { i ->
        qualities.optJSONObject(i)?.optStringOrNull("url") != null
    }
}

internal fun parseMvCandidate(o: JSONObject, platform: String): MvCandidate? {
    val id = o.optString("id", o.optString("platformMvId"))
        .ifBlank { o.mvIdOrNull().orEmpty() }
    if (id.isBlank() || id == "0") return null
    val artistText = listOf("artist", "artistName", "author", "singer")
        .firstNotNullOfOrNull { o.optStringOrNull(it) }
    val artists = if (artistText != null) listOf(artistText) else {
        val arr = o.optJSONArray("artists") ?: o.optJSONArray("artistList")
        if (arr == null) emptyList() else (0 until arr.length())
            .mapNotNull { i ->
                arr.optJSONObject(i)?.optStringOrNull("name")
                    ?: arr.optString(i).ifBlank { null }
            }
    }
    fun longOf(vararg keys: String): Long? = keys.firstNotNullOfOrNull { k ->
        if (o.has(k) && !o.isNull(k))
            o.opt(k)?.toString()?.toLongOrNull()?.takeIf { it > 0 }
        else null
    }
    return MvCandidate(
        platformMvId = id,
        title = o.optString("title", o.optString("name")),
        artists = artists,
        durationMs = longOf("durationMs")
            ?: longOf("duration", "durationSec")?.times(1000),
        coverUrl = o.coverUrlOrNull(),
        hasAudioTrack = if (o.has("hasAudioTrack"))
            o.optBoolean("hasAudioTrack") else null,
        offsetMs = if (o.has("offsetMs")) o.optLong("offsetMs") else null,
        alignConfidence = if (o.has("alignConfidence"))
            o.optDouble("alignConfidence") else null,
        playCount = longOf(
            "playCount", "playcount", "viewCount", "views", "play_count"),
        // fix94 MV详情：日期/简介/格式/清晰度列表，插件给了才有
        publishDate = listOf(
            "publishDate", "publishTime", "releaseDate", "date", "pubDate")
            .firstNotNullOfOrNull { o.optStringOrNull(it) },
        description = listOf("description", "desc", "intro", "brief")
            .firstNotNullOfOrNull { o.optStringOrNull(it) },
        format = listOf("format", "container", "codec")
            .firstNotNullOfOrNull { o.optStringOrNull(it) },
        qualities = run {
            val arr = o.optJSONArray("qualities")
                ?: o.optJSONArray("qualityList")
                ?: o.optJSONArray("resolutions")
            if (arr == null) emptyList() else (0 until arr.length())
                .mapNotNull { i ->
                    arr.optJSONObject(i)?.let { q ->
                        q.optStringOrNull("label") ?: q.optStringOrNull("quality")
                            ?: q.optStringOrNull("name")
                    } ?: arr.optString(i).ifBlank { null }
                }.distinct()
        },
        qualityLabels = run {
            val arr = o.optJSONArray("qualities")
                ?: o.optJSONArray("qualityList")
                ?: o.optJSONArray("resolutions")
            if (arr == null) emptyMap() else (0 until arr.length())
                .mapNotNull { i ->
                    val q = arr.optJSONObject(i)
                        ?: return@mapNotNull null
                    val raw = q.optStringOrNull("label")
                        ?: q.optStringOrNull("quality")
                        ?: q.optStringOrNull("name")
                        ?: return@mapNotNull null
                    val w = listOf("width", "videoWidth", "w")
                        .firstNotNullOfOrNull { k ->
                            q.optInt(k).takeIf { it > 0 }
                        }
                    val h = listOf("height", "videoHeight", "h")
                        .firstNotNullOfOrNull { k ->
                            q.optInt(k).takeIf { it > 0 }
                        }
                    val res = q.optStringOrNull("resolution")
                    raw to mvQualityDisplayLabel(
                        res ?: raw, w, h)
                }.toMap()
        },
        rawJson = withPlatform(o, platform).toString(),
    )
}

/**
 * fix89 platform 注入：插件搜索/集合结果常不带 platform 字段，
 * 而插件 getMediaSource/getLyric 内部常按 item.platform 分支，
 * 缺失即取链空返回。入 rawJson 前补 manifest.name，
 * 插件已给非空 platform 不覆盖。返回副本不改原对象。
 */
internal fun withPlatform(item: JSONObject, platform: String?): JSONObject {
    if (platform.isNullOrBlank()) return item
    val existing = if (item.has("platform") && !item.isNull("platform"))
        item.optString("platform").trim() else ""
    if (existing.isNotEmpty()) return item
    return JSONObject(item.toString()).put("platform", platform)
}

/** MusicFree mediaItem JSON -> PluginTrack（rawJson 保存原始对象，扩展字段不丢）。 */
internal fun musicFreeItemToTrack(
    item: JSONObject,
    platform: String? = null,
): PluginTrack {
    // fix263 标题/歌手/专辑别名补齐：部分插件用
    // name/singer/author/artistName、专辑是对象
    // {name}，旧口径只认 title/artist/album 字符串，
    // 专题搜索结果歌名/歌手行错位或占位。rawJson
    // 原样保留，取链回传不受影响。
    // fix263审查B2 先判对象/数组再字符串：album/
    // artist 是对象时 optString 返回 JSON 文本非空，
    // 旧口径对象分支永远走不到、专辑行显 JSON。
    // 字符串值像 JSON 文本也拒绝。
    fun nameOf(key: String): String? =
        when (val v = item.opt(key)) {
            is String -> v.trim().takeIf {
                it.isNotEmpty() && !it.startsWith("{") &&
                    !it.startsWith("[")
            }
            is JSONObject -> v.optStringOrNull("name")
                ?: v.optStringOrNull("title")
            is org.json.JSONArray -> (0 until v.length())
                .mapNotNull { i ->
                    v.optJSONObject(i)?.optStringOrNull("name")
                        ?: v.optString(i).ifBlank { null }
                }.joinToString(" / ").ifBlank { null }
            else -> null
        }
    val artist = listOf(
        "artist", "singer", "author", "artistName",
        "singerName", "artists",
    ).firstNotNullOfOrNull { nameOf(it) }
    val qualities = item.optJSONObject("qualities")?.let { q ->
        q.keys().asSequence().toList()
    } ?: emptyList()
    return PluginTrack(
        platformSongId = item.opt("id")?.toString() ?: "",
        title = nameOf("title") ?: nameOf("name") ?: "",
        artists = artist?.split(Regex("\\s*[/、&]\\s*"))?.filter { it.isNotBlank() }
            ?: emptyList(),
        album = nameOf("album") ?: nameOf("albumName"),
        durationMs = if (item.has("duration") && !item.isNull("duration"))
            (item.optDouble("duration") * 1000).toLong() else null,
        coverUrl = item.coverUrlOrNull(),
        mvId = item.mvIdOrNull(),
        qualities = qualities,
        // fix89 补 platform（插件已给不覆盖），取链/取词回传完整
        rawJson = withPlatform(item, platform).toString(),
    )
}

class MusicFreeAdapter(
    override val manifest: PluginManifest,
    private val runtime: JsRuntime,
) : LoadedPlugin {

    // fix250 小修 MV 取链结果短缓存：队列上下支来回/重进
    // 详情/画质切回同档不再重跑插件多清晰度取链（直链
    // 时效未知，只缓存 5 分钟且只缓存成功）
    private val mvUrlCache =
        java.util.concurrent.ConcurrentHashMap<
            String, Pair<Long, MvUrlResult>>()

    override suspend fun search(keyword: String, page: Int): SearchPage {
        if (PluginCapability.SEARCH !in manifest.capabilities)
            throw PluginCapabilityException("${manifest.name} 未声明 search")
        val kw = JSONObject.quote(keyword)
        val json = runtime.evalJson(
            "return await globalThis.__mfPlugin.search($kw, $page, \"music\");",
            timeoutMs = 15_000, priority = EvalPriority.USER,
        )
        val root = JSONObject(json)
        val data = root.optJSONArray("data") ?: JSONArray()
        val tracks = (0 until data.length()).map {
            musicFreeItemToTrack(data.getJSONObject(it), manifest.name)
        }
        return SearchPage(tracks, page, hasMore = !root.optBoolean("isEnd", true))
    }

    override suspend fun playUrl(
        track: PluginTrack,
        quality: QualityTier,
        timeoutMs: Long,
    ): PlayUrlResult {
        val q = QualityMapping.tierToMusicFree(quality)
        // getMediaSource 缺失时回退 qualities[quality].url / url（protocol 语义）
        val json = runtime.evalJson(
            """
            const item = ${track.rawJson};
            const p = globalThis.__mfPlugin;
            // fix219 插件抛错不整轮失败：记录诊断后走候选自带
            // 地址兜底（旧口径抛错穿出 eval，qualities/url 兜底
            // 根本执行不到，网易云间歇抛错即判取链失败）
            let __err = "";
            if (typeof p.getMediaSource === "function") {
              try {
                const r = await p.getMediaSource(item, "$q");
                if (r && r.url) return r;
                __err = "插件返回空";
              } catch (e) { __err = String(e && e.message || e); }
            }
            const qUrl = item.qualities && item.qualities["$q"] && item.qualities["$q"].url;
            if (qUrl) return { url: qUrl };
            if (item.qualities) {
              for (const k of ["standard","high","low","super"]) {
                const u = item.qualities[k] && item.qualities[k].url;
                if (u) return { url: u, quality: k };
              }
            }
            if (item.url) return { url: item.url };
            return { __error: __err };
            """.trimIndent(),
            // fix89 单档超时由回退链总预算下发（默认 30s 旧口径）
            timeoutMs = timeoutMs, priority = EvalPriority.PLAYBACK,
        )
        if (json == "null")
            throw PluginEmptyResultException("${manifest.name} 取链返回空")
        val root = JSONObject(json)
        root.optStringOrNull("__error")?.let {
            throw PluginEmptyResultException(
                "${manifest.name} 取链失败：$it")
        }
        val url = root.optStringOrNull("url")
            ?: throw PluginEmptyResultException("${manifest.name} 取链无 url")
        val maxAge = if (root.has("maxAge") && !root.isNull("maxAge"))
            root.optLong("maxAge") else null
        val playUrl = if (url.startsWith("http://"))
            "https://" + url.removePrefix("http://") else url
        return PlayUrlResult(
            // http 直链会被系统 cleartext 策略拦截（ExoPlayer 直接
            // 报错、界面只剩「所有来源均不可用」）；主流 CDN 均支持
            // https，与封面 normalizeCoverUrl 同口径升级。
            url = playUrl,
            headers = withCdnHeaders(
                playUrl, parseHeaders(root.optJSONObject("headers"))),
            // fix89 实际音质取插件返回值 quality 归一（插件可能
            // 自行升/降档），缺失或无法识别回落请求档位
            quality = QualityFallbackLogic.normalizeQuality(
                root.optStringOrNull("quality")) ?: quality,
            expiresAtMs = when {
                maxAge == null || maxAge < 0 -> null
                maxAge == 0L -> System.currentTimeMillis()
                else -> System.currentTimeMillis() + maxAge * 1000
            },
        )
    }

    override suspend fun lyricJson(track: PluginTrack): String? {
        if (PluginCapability.LYRIC !in manifest.capabilities) return null
        // fix56：歌词 priority=5（低于取链10、高于后台刷新0），
        // -10 会被发现页多路后台 eval 饿死、排队超时后误报暂无；
        // 超时 20s 容插件串行多次请求（旧 10s 慢网络必超时）。
        val json = runtime.evalJson(
            "return await globalThis.__mfPlugin.getLyric(${track.rawJson});",
            timeoutMs = 20_000, priority = EvalPriority.LYRIC,
        )
        if (json == "null") return null
        return musicFreeLyricJson(json)
    }

    /**
     * 二期 MV：插件扩展约定 mvSearch(item, keyword) / mvUrl(candidate, quality)
     * （protocol 二期口径，非 MusicFree 上游标准方法；插件未实现返回空/null，
     * 宿主回落纯听歌。主流插件实测时按其实际 MV 方法名补别名。）
     */
    override suspend fun mvSearch(
        track: PluginTrack, keyword: String?,
        priority: Int,
    ): List<MvCandidate> {
        // 不以能力声明为门：真机上主流插件多未实现 MV 扩展、能力探测
        // 为空，但歌曲对象可能自带 mvId，或 search 支持 video/mv 类型，
        // 逐级尝试（扩展方法 -> search video/mv -> mvId 合成候选）。
        // fix171 关键词两式：带/不带「 MV」后缀都试——用户版
        // 网易云 search(mv) 带后缀返回 0、不带返回 30（复测实证）。
        val baseKw = (keyword ?: "${track.title} ${track.artists.joinToString(" ")}")
            .removeSuffix(" MV").trim()
        val kw = JSONObject.quote("$baseKw MV")
        val kwPlain = JSONObject.quote(baseKw)
        val mvMusic = isMvMusicPlatform(manifest.name)
        val mvIdJson = JSONObject.quote(track.mvId ?: "")
        // fix169 search video/mv 兜底只对声明 mv/video 类型或
        // 有 mvUrl 取链方法的插件开放：无 MV 能力的插件 search
        // 不校验 type，返回普通歌曲冒充 MV 候选、点按必失败
        // （审计实测 ytmusic/audius/ximalaya）。酷我/B站等有
        // mvUrl 未声明类型的真通道保留。
        val searchMvAllowed = manifest.hasMvUrl || mvMusic ||
            manifest.supportedSearchTypes.any { it == "mv" || it == "video" }
        val json = runtime.evalJson(
            """
            const p = globalThis.__mfPlugin;
            const item = ${track.rawJson};
            // fix90 getMvList 是列表方法（params 入参）不是搜索，
            // 不再以 (item, keyword) 误调（网易云会把歌曲对象
            // 当 params 返回无关列表）。
            const fn = p.mvSearch || p.searchMv || p.searchMV || p.getMv ||
              p.searchVideo || p.getVideo || p.mvList;
            if (typeof fn === "function") {
              const r = await fn.call(p, item, $kw);
              const list = Array.isArray(r) ? r : (r && r.data) || [];
              if (list.length) return list;
            }
            if ($searchMvAllowed && typeof p.search === "function") {
              // fix171 音悦台 search(music) 本体即 MV；其余平台
              // search video/mv，关键词带/不带后缀都试。
              const types = $mvMusic ? ["music"] : ["video", "mv"];
              for (const type of types) {
                for (const q of [$kwPlain, $kw]) {
                  try {
                    const r = await p.search(q, 1, type);
                    const list = Array.isArray(r) ? r : (r && r.data) || [];
                    if (list.length) return list;
                  } catch (e) { /* 类型不支持则试下一种 */ }
                }
              }
            }
            const mvId = ${if (manifest.hasMvUrl) mvIdJson else "\"\""} ||
              (${manifest.hasMvUrl} &&
                (item.mvId || item.mvid || item.mv_id ||
                  item.videoId || (item.mv && item.mv.id)));
            if (mvId && String(mvId) !== "0") {
              return [{ id: String(mvId), title: item.title || "",
                artist: item.artist || "", artwork: item.artwork || item.picUrl || "",
                duration: item.duration || 0, __fromMvId: true }];
            }
            return [];
            """.trimIndent(),
            timeoutMs = 15_000, priority = priority,
        )
        val arr = org.json.JSONArray(json)
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)
                ?.takeIf { mvCandidatePlayable(it, manifest.hasMvUrl) }
                ?.let { parseMvCandidate(it, manifest.name) }
        }
    }

    override suspend fun mvUrl(candidate: MvCandidate, quality: String?): MvUrlResult? {
        val cacheKey = candidate.platformMvId + "|" +
            (quality ?: "720p")
        mvUrlCache[cacheKey]?.let { (at, cached) ->
            if (System.currentTimeMillis() - at < 5 * 60_000L) {
                return cached
            }
            mvUrlCache.remove(cacheKey)
        }
        val q = JSONObject.quote(quality ?: "720p")
        val json = runtime.evalJson(
            """
            const p = globalThis.__mfPlugin;
            const cand = ${candidate.rawJson};
            // fix90 getMusicMv 正牌 MV 取链（候选原始对象入参，
            // isMv/id 字段原样保留在 cand 里）；候选自带 url
            // 时下方直接用，不调插件。
            const fn = p.mvUrl || p.getMusicMv || p.getMvUrl ||
              p.getMvSource || p.getVideoSource || p.getVideoUrl ||
              p.getMvDetail || p.mvDetail || p.getVideoDetail;
            // fix219 MV 取链抛错/空返回逐档重试不整轮失败：
            // 请求档→480p→无档参数，诊断保留最后错误
            let __err = "";
            if (typeof fn === "function") {
              for (const qq of [$q, "480p", null]) {
                try {
                  const r = qq === null
                    ? await fn.call(p, cand)
                    : await fn.call(p, cand, qq);
                  if (r && r.url) return r;
                  if (typeof r === "string" && r) return { url: r };
                  __err = "插件返回空";
                } catch (e) { __err = String(e && e.message || e); }
              }
            }
            if (cand.url) return { url: cand.url, headers: cand.headers };
            // fix138 候选自带视频地址字段别名（ytmusic/audius 等
            // search mv 结果无 mvUrl 方法，地址在候选对象里）
            for (const k of ["videoUrl","playUrl","mvUrl","streamUrl",
                             "video_url","play_url"]) {
              if (cand[k]) return { url: cand[k], headers: cand.headers };
            }
            // fix171 音悦台候选 urls 视频流：优先 streamType 5
            // （standard）/1（high），无则首个可用 url。
            if (Array.isArray(cand.urls)) {
              const pick = cand.urls.find((u) => u && u.url &&
                  Number(u.streamType) === 5) ||
                cand.urls.find((u) => u && u.url &&
                  Number(u.streamType) === 1) ||
                cand.urls.find((u) => u && u.url);
              if (pick) return { url: pick.url, headers: cand.headers };
            }
            if (Array.isArray(cand.qualities)) {
              for (const q of cand.qualities) {
                if (q && q.url) return { url: q.url, headers: cand.headers };
              }
            }
            // 兜底：部分插件 getMediaSource 接受 mv/video 质量档，
            // 仅当返回确为视频流（mp4/m3u8）才采信，避免把音频当 MV。
            if (typeof p.getMediaSource === "function") {
              // fix171 urls 本体 MV 插件（音悦台）取链走 standard
              const tiers = Array.isArray(cand.urls)
                ? ["standard", "high", "mv", "video"] : ["mv", "video"];
              for (const tier of tiers) {
                try {
                  const r = await p.getMediaSource(cand, tier);
                  const u = r && r.url;
                  if (u && /\.(mp4|m3u8|webm)(\?|$)/i.test(u)) return r;
                } catch (e) { /* 不支持则继续 */ }
              }
            }
            return { __error: __err };
            """.trimIndent(),
            // fix90 getMusicMv 内部详情+多清晰度并发取链，10s
            // 易误杀，放宽 30s（用户点播前台等待）。
            timeoutMs = 30_000, priority = EvalPriority.PLAYBACK,
        )
        if (json == "null") return null
        val o = JSONObject(json)
        val url = o.optStringOrNull("url") ?: return null
        val result = MvUrlResult(
            url = url,
            headers = withCdnHeaders(
                url, parseHeaders(o.optJSONObject("headers"))),
            quality = o.optStringOrNull("quality")
                ?: o.optStringOrNull("qualityLabel"),
            hasAudioTrack = if (o.has("hasAudioTrack")) o.optBoolean("hasAudioTrack")
                else candidate.hasAudioTrack,
            offsetMs = if (o.has("offsetMs")) o.optLong("offsetMs") else candidate.offsetMs,
            alignConfidence = if (o.has("alignConfidence"))
                o.optDouble("alignConfidence") else candidate.alignConfidence,
        )
        mvUrlCache[cacheKey] =
            System.currentTimeMillis() to result
        return result
    }

    /**
     * fix94 MV详情相关推荐：getRelatedMv/getRelatedMVs/relatedMv
     * 别名探测，候选原始对象入参；插件未实现/失败返回空，
     * 详情页整段隐藏。作者更多 MV 由宿主 mvSearch 歌手词另取。
     */
    override suspend fun relatedMvs(
        candidate: MvCandidate,
        priority: Int,
    ): List<MvCandidate> {
        val json = runCatching {
            runtime.evalJson(
                """
                const p = globalThis.__mfPlugin;
                const cand = ${candidate.rawJson};
                const fn = p.getRelatedMv || p.getRelatedMVs ||
                  p.relatedMv || p.relatedMvs || p.getSimilarMv;
                if (typeof fn !== "function") return [];
                const r = await fn.call(p, cand);
                return Array.isArray(r) ? r : (r && r.data) || [];
                """.trimIndent(),
                timeoutMs = 15_000, priority = priority,
            )
        }.getOrNull() ?: return emptyList()
        if (json == "null") return emptyList()
        val arr = runCatching { org.json.JSONArray(json) }.getOrNull()
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)
                ?.takeIf { mvCandidatePlayable(it, manifest.hasMvUrl) }
                ?.let { parseMvCandidate(it, manifest.name) }
        }.filter { it.platformMvId != candidate.platformMvId }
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
            timeoutMs = 15_000, priority = EvalPriority.USER,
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
                quality = o.optStringOrNull("quality")
                ?: o.optStringOrNull("qualityLabel"),
                format = o.optStringOrNull("format"),
                rawJson = withPlatform(o, manifest.name).toString(),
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
            // fix90 伴奏取链同放宽 30s（前台等待，防慢源误杀）。
            timeoutMs = 30_000, priority = EvalPriority.PLAYBACK,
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
            headers = withCdnHeaders(
                url, parseHeaders(o.optJSONObject("headers"))),
            vocalUrl = vocalUrl,
            vocalHeaders = vocalUrl?.let {
                withCdnHeaders(it, parseHeaders(
                    o.optJSONObject("vocalHeaders")
                        ?: vocalObj?.optJSONObject("headers")))
            } ?: parseHeaders(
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

    /** JS 结果 JSON 数组 -> 曲目列表（榜单/歌单详情共用，防御解析）。 */
    private fun parseTrackArray(json: String?): List<PluginTrack> {
        val arr = json?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let {
                musicFreeItemToTrack(it, manifest.name)
            }?.takeIf { it.title.isNotBlank() }
        }
    }

    /**
     * 榜单推荐：getTopLists 取首个榜单，再 getTopListDetail 拉第一页。
     * 两方法均为 MusicFree 可选能力，缺失/结构不符/失败一律返回空
     * （发现页只少一个分区，不报错）；曲目解析复用 search 同口径。
     */
    override suspend fun chartTracks(): List<PluginTrack> {
        val first = charts().firstOrNull() ?: return emptyList()
        return chartTracks(first)
    }

    /** 全部榜单展平（分组 data 展开）；每项保留 rawJson 回传详情。
     *  fix104 榜单/标签/推荐歌单同 MV 推荐口径升 USER 优先级：
     *  BACKGROUND 等锁封顶 5s，三段同插件串行时慢插件歌单段
     *  排队超时吞空（真机全部模式只剩汽水音乐）。 */
    override suspend fun charts(): List<PluginChart> {
        val json = runCatching {
            runtime.evalJson(
                """
                const p = globalThis.__mfPlugin;
                if (typeof p.getTopLists !== "function") return [];
                const groups = await p.getTopLists();
                const list = Array.isArray(groups) ? groups : [];
                const out = [];
                for (const g of list) {
                  const data = g && Array.isArray(g.data) ? g.data : null;
                  if (data) out.push(...data);
                  else if (g && g.id != null) out.push(g);
                }
                return out;
                """.trimIndent(),
                timeoutMs = 15_000, priority = EvalPriority.USER,
            )
        }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optStringOrNull("title") ?: o.optStringOrNull("name")
                ?: return@mapNotNull null
            PluginChart(
                id = o.opt("id")?.toString() ?: title,
                title = title,
                coverUrl = o.coverUrlOrNull(),
                description = o.optStringOrNull("description")
                    ?: o.optStringOrNull("desc"),
                rawJson = withPlatform(o, manifest.name).toString(),
            )
        }
    }

    override suspend fun chartTracks(
        chart: PluginChart,
        page: Int,
    ): PluginPage<PluginTrack> {
        val json = runCatching {
            runtime.evalJson(
                """
                const p = globalThis.__mfPlugin;
                if (typeof p.getTopListDetail !== "function")
                  return { music: [], isEnd: true };
                const detail = await p.getTopListDetail(${chart.rawJson}, $page);
                const music = detail && (detail.musicList || detail.data);
                return { music: Array.isArray(music) ? music : [],
                  isEnd: !detail || detail.isEnd !== false };
                """.trimIndent(),
                // fix90 回归：发现页后台刷新占插件上下文时，
                // 15s 易被排队+慢接口吃完致详情 0 首；给 30s。
                timeoutMs = 20_000, priority = EvalPriority.DETAIL,
            )
        }.getOrNull()
        return parseTrackPage(json, page)
    }

    /** 详情分页 JSON {music,isEnd} -> PluginPage（防御解析）。 */
    private fun parseTrackPage(json: String?, page: Int): PluginPage<PluginTrack> {
        val root = json?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: return PluginPage(emptyList(), page, isEnd = true)
        val items = parseTrackArray(root.optJSONArray("music")?.toString())
        return PluginPage(
            items, page,
            isEnd = root.optBoolean("isEnd", true) || items.isEmpty(),
        )
    }

    /** 全部标签分类展平（pinned 在前 + 分组 data），去重保序。 */
    override suspend fun playlistTags(): List<PluginPlaylistTag> {
        val json = runCatching {
            runtime.evalJson(
                """
                const p = globalThis.__mfPlugin;
                if (typeof p.getRecommendSheetTags !== "function") return [];
                const tags = await p.getRecommendSheetTags();
                const out = [];
                const pinned = tags && Array.isArray(tags.pinned)
                  ? tags.pinned : [];
                out.push(...pinned);
                const groups = tags && Array.isArray(tags.data)
                  ? tags.data : [];
                for (const g of groups) {
                  const data = g && Array.isArray(g.data) ? g.data : [];
                  out.push(...data);
                }
                return out;
                """.trimIndent(),
                timeoutMs = 15_000, priority = EvalPriority.USER,
            )
        }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optStringOrNull("title") ?: o.optStringOrNull("name")
                ?: return@mapNotNull null
            PluginPlaylistTag(
                id = o.opt("id")?.toString() ?: title,
                title = title,
                rawJson = withPlatform(o, manifest.name).toString(),
            )
        }.distinctBy { it.id }
    }

    /**
     * 按标签分页拉推荐歌单；tag 为空时先取首标签（pinned 优先），
     * 无标签接口以空标签兜底。缺失/失败返回空页，整段隐藏。
     */
    override suspend fun recommendedPlaylists(
        tag: PluginPlaylistTag?,
        page: Int,
        priority: Int,
    ): PluginPage<PluginPlaylist> {
        val tagJson = tag?.rawJson ?: "null"
        val json = runCatching {
            runtime.evalJson(
                """
                const p = globalThis.__mfPlugin;
                if (typeof p.getRecommendSheetsByTag !== "function")
                  return { data: [], isEnd: true };
                let tag = $tagJson;
                if (!tag && typeof p.getRecommendSheetTags === "function") {
                  try {
                    const tags = await p.getRecommendSheetTags();
                    const pinned = tags && Array.isArray(tags.pinned)
                      ? tags.pinned : [];
                    const groups = tags && Array.isArray(tags.data)
                      ? tags.data : [];
                    tag = pinned[0] || null;
                    if (!tag) {
                      for (const g of groups) {
                        const data = g && Array.isArray(g.data) ? g.data : [];
                        if (data.length) { tag = data[0]; break; }
                      }
                    }
                  } catch (e) { tag = null; }
                }
                let result = null;
                try { result = await p.getRecommendSheetsByTag(tag, $page); }
                catch (e) {
                  if (tag) result = await p.getRecommendSheetsByTag(null, $page);
                  else throw e;
                }
                const data = result && (result.data || result.musicList);
                return { data: Array.isArray(data) ? data : [],
                  isEnd: !result || result.isEnd !== false };
                """.trimIndent(),
                timeoutMs = 15_000, priority = priority,
            )
        }.getOrNull()
        val root = json?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: return PluginPage(emptyList(), page, isEnd = true)
        val arr = root.optJSONArray("data") ?: JSONArray()
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optStringOrNull("title") ?: o.optStringOrNull("name")
                ?: return@mapNotNull null
            PluginPlaylist(
                id = o.opt("id")?.toString() ?: title,
                title = title,
                coverUrl = o.coverUrlOrNull(),
                playCountText = o.optStringOrNull("playCountText")
                    ?: o.optStringOrNull("playCount")
                    ?: o.optStringOrNull("listenCount"),
                description = o.optStringOrNull("description")
                    ?: o.optStringOrNull("desc"),
                trackCount = o.optInt("trackCount", 0).takeIf { it > 0 }
                    ?: o.optInt("musicCount", 0).takeIf { it > 0 }
                    ?: o.optInt("songCount", 0).takeIf { it > 0 },
                author = o.optStringOrNull("author")
                    ?: o.optStringOrNull("creator")
                    ?: o.optStringOrNull("artist"),
                rawJson = withPlatform(o, manifest.name).toString(),
            )
        }
        return PluginPage(
            items, page,
            isEnd = root.optBoolean("isEnd", true) || items.isEmpty(),
        )
    }

    /** 歌单详情分页：getMusicSheetInfo(page)，集合详情页全量加载。 */
    override suspend fun playlistTracks(
        playlist: PluginPlaylist,
        page: Int,
    ): PluginPage<PluginTrack> {
        val json = runCatching {
            runtime.evalJson(
                """
                const p = globalThis.__mfPlugin;
                if (typeof p.getMusicSheetInfo !== "function")
                  return { music: [], isEnd: true };
                const detail = await p.getMusicSheetInfo(
                  ${playlist.rawJson}, $page);
                const music = detail && (detail.musicList || detail.data);
                return { music: Array.isArray(music) ? music : [],
                  isEnd: !detail || detail.isEnd !== false };
                """.trimIndent(),
                // fix90 回归：发现页后台刷新占插件上下文时，
                // 15s 易被排队+慢接口吃完致详情 0 首；给 30s。
                timeoutMs = 20_000, priority = EvalPriority.DETAIL,
            )
        }.getOrNull()
        return parseTrackPage(json, page)
    }

    /**
     * MV 推荐：MusicFree 上游无标准方法。逐级尝试：
     * 推荐扩展别名 -> mvSearch 热门词 -> search mv/video 类型。
     * 新版网易等插件只有 MV 取流（mvUrl/search mv）而无推荐
     * 方法时靠后两级兜底出卡，不再整段隐藏；全失败才返回空。
     * 候选解析与 mvSearch 同口径，取链走 mvUrl 共用通道。
     */
    override suspend fun recommendedMvs(): List<MvCandidate> {
        // fix89：旧链串行最多 8 次插件调用挤在 15s BACKGROUND
        // 里，真机网易云 MV推荐整段不出（修改版同插件能出）。
        // 新口径：按能力声明选最短路径——有推荐别名只试它；
        // 声明 search mv/video 类型走 search(type)（修改版同
        // 口径拼法）；有 mvSearch 热门词；其余才逐级兜底。
        // 优先级升 USER（发现页可见区），超时 30s 容慢插件，
        // 无能力插件（QQ）快速返回空不报错、整段隐藏。
        val declaredTypes = manifest.supportedSearchTypes
            .filter { it == "mv" || it == "video" }
        val typesJson = JSONArray(declaredTypes).toString()
        val json = runCatching {
            runtime.evalJson(
                """
                const p = globalThis.__mfPlugin;
                const pick = (r) => {
                  const list = Array.isArray(r) ? r
                    : (r && (r.data || r.musicList || r.mvs || r.videos ||
                        r.list || r.result)) || [];
                  return Array.isArray(list) ? list : [];
                };
                // fix90 正牌 MV 列表通道优先：getMvTabs 取首个
                // tab（网易云首 tab=推荐 all），getMvList({tab,
                // page:1})；无 tabs 时试 first/top。失败落回
                // 推荐别名/search mv 兜底，不整段隐藏。
                if (typeof p.getMvList === "function") {
                  let tabs = [];
                  try {
                    if (typeof p.getMvTabs === "function") {
                      const t = await p.getMvTabs();
                      if (Array.isArray(t)) tabs = t
                        .map((x) => x && (x.id || x.tab || x.key))
                        .filter(Boolean);
                    }
                  } catch (e) { /* tabs 失败试默认 tab */ }
                  const tryTabs = tabs.length
                    ? [tabs[0], "first", "top"].filter(
                        (v, i, a) => a.indexOf(v) === i)
                    : ["first", "top", "all"];
                  for (const tab of tryTabs) {
                    try {
                      const list = pick(await p.getMvList(
                        { tab: tab, page: 1 }));
                      if (list.length) return list;
                    } catch (e) { /* 换 tab 再试 */ }
                  }
                }
                const rec = p.recommendedMvs;
                if (typeof rec === "function") {
                  for (const args of [[1], []]) {
                    try {
                      const list = pick(await rec.apply(p, args));
                      if (list.length) return list;
                    } catch (e) { /* 换签名再试 */ }
                  }
                  // 推荐别名空/失败不截断，继续 search 兜底
                }
                const declared = $typesJson;
                if (declared.length && typeof p.search === "function") {
                  for (const type of declared) {
                    for (const kw of ["热门MV", "MV", ""]) {
                      try {
                        const list = pick(await p.search(kw, 1, type));
                        if (list.length) return list;
                      } catch (e) { /* 换词/类型再试 */ }
                    }
                  }
                  // search 类型空不截断，继续 mvSearch 兜底
                }
                if (typeof p.mvSearch === "function") {
                  for (const kw of ["热门MV", "MV"]) {
                    try {
                      const list = pick(await p.mvSearch(null, kw));
                      if (list.length) return list;
                    } catch (e) { /* 换词再试 */ }
                  }
                }
                // fix171 音悦台 search(music) 本体即 MV：热门词
                // 搜 MV 出推荐卡（候选 urls 可播性过滤把关）。
                if (${isMvMusicPlatform(manifest.name)} &&
                    typeof p.search === "function") {
                  for (const kw of ["热门MV", "MV", "周杰伦"]) {
                    try {
                      const list = pick(await p.search(kw, 1, "music"));
                      if (list.length) return list;
                    } catch (e) { /* 换词再试 */ }
                  }
                }
                // fix169 无 MV 声明/方法的插件不再用 search
                // mv/video 兜底出卡：其 search 不校验 type，
                // 普通歌曲/专辑冒充 MV 推荐、点按必取不到地址
                // （2026-12-27 审计 ytmusic/audius/ximalaya）。
                return [];
                """.trimIndent(),
                timeoutMs = 30_000, priority = EvalPriority.USER,
            )
        }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull()
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)
                ?.takeIf { mvCandidatePlayable(it, manifest.hasMvUrl) }
                ?.let { parseMvCandidate(it, manifest.name) }
        }
    }

    override fun recentPluginLogs(): List<String> =
        runtime.recentLogs()

    override fun recentRequestTrace(): List<PluginRequestRecord> =
        runtime.recentRequestTrace()

    override fun requestTraceMark(): Int = runtime.requestTraceMark()

    override fun close() = runtime.close()
}

/** fix56 歌词返回形态归一：字符串 LRC / 嵌套 data / 字段别名。 */
internal fun musicFreeLyricJson(json: String): String? {
    val trimmed = json.trim()
    // fix138 顶层逐字数组 [{start,text,end}...]（QQ 等结构化
    // 歌词直返数组）：拼成一行逐字，不把 JSON 原文当歌词显示
    if (trimmed.startsWith("[")) {
        val arr = runCatching { JSONArray(trimmed) }.getOrNull()
        if (arr != null && arr.length() > 0) {
            return wordsArrayToLinesJson(arr)
        }
    }
    if (trimmed.startsWith("\"")) {
        val lrc = runCatching {
            org.json.JSONTokener(trimmed).nextValue() as? String
        }.getOrNull() ?: return null
        return if (lrc.isBlank()) null else parseLrcToLinesJson(lrc)
    }
    val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
    val raw = root.optJSONObject("data") ?: root
    return musicFreeLyricToLinesJson(raw)
}

/**
 * fix138 逐字数组 -> LyricLine JSON（正文为逐字拼接）。
 * fix226 整首逐字数组旧实现拼成一行，全屏只剩一句
 * （如 Are you ready）；现按换行符与字间停顿 >=1.2s
 * 分行，单行逐字仍为一行。
 */
internal fun wordsArrayToLinesJson(words: JSONArray): String? {
    val out = JSONArray()
    var ws = JSONArray()
    var text = StringBuilder()
    var start = Long.MAX_VALUE
    var end = 0L
    fun flush() {
        if (ws.length() == 0) return
        out.put(JSONObject()
            .put("startMs", if (start == Long.MAX_VALUE) 0 else start)
            .put("endMs", end).put("text", text.toString())
            .put("words", ws))
        ws = JSONArray(); text = StringBuilder()
        start = Long.MAX_VALUE; end = 0L
    }
    for (i in 0 until words.length()) {
        val w = words.optJSONObject(i) ?: continue
        val raw = w.optString("text")
        if (raw.isEmpty()) continue
        val wsStart = w.optLong("start", w.optLong("startMs"))
        val wsEnd = w.optLong("end", w.optLong("endMs"))
            .takeIf { it > wsStart } ?: wsStart + 500
        // 字间停顿明显即新一行（间奏/换句）
        if (ws.length() > 0 && wsStart - end >= 1_200) flush()
        val parts = raw.split("\n")
        parts.forEachIndexed { idx, part ->
            if (idx > 0) flush()
            if (part.isEmpty()) return@forEachIndexed
            text.append(part)
            start = minOf(start, wsStart); end = maxOf(end, wsEnd)
            ws.put(JSONObject().put("text", part)
                .put("startMs", wsStart).put("endMs", wsEnd))
        }
    }
    flush()
    return if (out.length() == 0) null else out.toString()
}

/** MusicFree getLyric 结果 -> 统一 LyricLine[] JSON（lines 逐字优先，rawLrc 兜底）。 */
internal fun musicFreeLyricToLinesJson(raw: JSONObject): String? {
    val lines = raw.optJSONArray("lines")
    if (lines != null && lines.length() > 0) {
        val out = JSONArray()
        for (i in 0 until lines.length()) {
            val l = lines.getJSONObject(i)
            val start = l.optLong("start")
            // fix138 行 text/original 是逐字 JSON 数组字符串时
            // 解析拼回正文（真机圣诞结歌词乱码根因），words 同步
            var lineText = l.optString("original").ifBlank {
                l.optString("text").ifBlank { l.optString("lyric") }
            }
            var jsonWords: JSONArray? = null
            if (lineText.trim().startsWith("[")) {
                jsonWords = runCatching {
                    JSONArray(lineText.trim())
                }.getOrNull()
                if (jsonWords != null && jsonWords.length() > 0) {
                    lineText = (0 until jsonWords.length())
                        .joinToString("") {
                            jsonWords.optJSONObject(it)
                                ?.optString("text").orEmpty()
                        }
                }
            }
            val o = JSONObject()
                .put("startMs", start)
                .put("endMs", if (l.has("end") && !l.isNull("end")) l.optLong("end") else start + 5000)
                .put("text", lineText)
            l.optStringOrNull("translation")?.let { o.put("translation", it) }
            (l.optJSONArray("words") ?: jsonWords)?.let { words ->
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
                if (ws.length() > 0) o.put("words", ws)
            }
            out.put(o)
        }
        return out.toString()
    }
    val rawLrc = raw.optStringOrNull("rawLrc")
        ?: raw.optStringOrNull("lrc")
        ?: raw.optStringOrNull("lyric")
        ?: raw.optStringOrNull("lyrics")
        ?: raw.optStringOrNull("text") ?: return null
    if (rawLrc.trim().startsWith("[")) {
        val arr = runCatching {
            JSONArray(rawLrc.trim())
        }.getOrNull()
        if (arr != null && arr.length() > 0) {
            return wordsArrayToLinesJson(arr)
        }
    }
    val parsed = parseLrcToLinesJson(rawLrc,
        raw.optStringOrNull("translation")
            ?: raw.optStringOrNull("tlyric"))
    return parsed.takeIf { it != "[]" }
}

/**
 * 行级 LRC -> LyricLine[] JSON（endMs 取下一行 start，末行 +5s）。
 * 兼容真实 LRC 变体：[offset:±ms] 全局偏移、一行多时间戳
 * （副歌复用 [00:10][01:10]text 展开为两行）、增强 LRC 字级标签
 * <mm:ss.xx> 剥离；translation 按最近时间戳对齐（±600ms 内，
 * 原精确毫秒匹配时 tlyric 差几十毫秒译文整首丢失），且同一译文行
 * 只用一次防错配到相邻行。
 */
internal fun parseLrcToLinesJson(raw: String, translationRaw: String? = null): String {
    fun parse(text: String): List<Pair<Long, String>> {
        val offsetMs = Regex("""\[offset:([+-]?\d+)]""")
            .find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val tagRe = Regex("""\[(\d+):(\d+)(?:\.(\d+))?]""")
        val wordTagRe = Regex("""<\d+:\d+(?:\.\d+)?>""")
        val out = mutableListOf<Pair<Long, String>>()
        for (line in text.lineSequence()) {
            val tags = tagRe.findAll(line).toList()
            if (tags.isEmpty()) continue
            // 正文 = 最后一个时间戳之后（多戳行正文不含其余时间戳）
            val body = line.substring(tags.last().range.last + 1)
                .replace(wordTagRe, "")
            for (tag in tags) {
                val ms = tag.groupValues[1].toLong() * 60_000 +
                    tag.groupValues[2].toLong() * 1000 +
                    (tag.groupValues[3].padEnd(3, '0').take(3)
                        .toLongOrNull() ?: 0) + offsetMs
                out += ms.coerceAtLeast(0) to body
            }
        }
        return out.sortedBy { it.first }
    }
    val main = parse(raw)
    val transPool = translationRaw?.let { parse(it).toMutableList() }
    val out = JSONArray()
    main.forEachIndexed { i, (start, text) ->
        val o = JSONObject()
            .put("startMs", start)
            .put("endMs", main.getOrNull(i + 1)?.first ?: start + 5000)
            .put("text", text)
        if (transPool != null) {
            val best = transPool.minByOrNull { kotlin.math.abs(it.first - start) }
            if (best != null && kotlin.math.abs(best.first - start) <= 600 &&
                best.second.isNotBlank()) {
                o.put("translation", best.second)
                transPool.remove(best)
            }
        }
        out.put(o)
    }
    return out.toString()
}

/** 译文 LRC 按最近时间戳（±600ms）挂到已生成的逐字行 JSON 上。 */
internal fun attachTranslation(lines: JSONArray, translationRaw: String?) {
    if (translationRaw.isNullOrBlank() || lines.length() == 0) return
    // 复用 parseLrcToLinesJson 解析译文行（只取 start/text）
    val transArr = JSONArray(parseLrcToLinesJson(translationRaw))
    val pool = (0 until transArr.length()).map {
        val o = transArr.getJSONObject(it)
        o.optLong("startMs") to o.optString("text")
    }.toMutableList()
    for (i in 0 until lines.length()) {
        val line = lines.getJSONObject(i)
        if (line.has("translation")) continue
        val start = line.optLong("startMs")
        val best = pool.minByOrNull { kotlin.math.abs(it.first - start) }
            ?: continue
        if (kotlin.math.abs(best.first - start) <= 600 &&
            best.second.isNotBlank()) {
            line.put("translation", best.second)
            pool.remove(best)
        }
    }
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

    override suspend fun playUrl(
        track: PluginTrack,
        quality: QualityTier,
        timeoutMs: Long,
    ): PlayUrlResult {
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
            // fix89 单档超时由回退链总预算下发（LX 同口径参与全链）
            timeoutMs = timeoutMs, priority = EvalPriority.PLAYBACK,
        )
        val url = runCatching { JSONObject(json).optStringOrNull("url") }.getOrNull()
            ?: json.trim().removeSurrounding("\"").ifBlank { null }
            ?: throw PluginEmptyResultException("${manifest.name} 取链返回空")
        val playUrl = if (url.startsWith("http://"))
            "https://" + url.removePrefix("http://") else url
        // LX musicUrl 无 headers 通道，CDN 防盗链头全靠宿主补（fix62）
        return PlayUrlResult(
            url = playUrl,
            headers = withCdnHeaders(playUrl, emptyMap()),
            quality = quality)
    }

    override suspend fun lyricJson(track: PluginTrack): String? {
        if ("local" !in sourceKeys) return null
        val payload = JSONObject()
            .put("source", "local")
            .put("action", "lyric")
            .put("info", JSONObject().put("musicInfo", JSONObject(track.rawJson)))
        val json = runtime.evalJson(
            "return await globalThis.__mfLxHandler($payload);",
            timeoutMs = 20_000, priority = EvalPriority.LYRIC,
        )
        if (json == "null") return null
        return lxLyricToLinesJson(JSONObject(json))
    }

    override fun recentPluginLogs(): List<String> =
        runtime.recentLogs()

    override fun recentRequestTrace(): List<PluginRequestRecord> =
        runtime.recentRequestTrace()

    override fun requestTraceMark(): Int = runtime.requestTraceMark()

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
        if (out.length() > 0) {
            // 逐字优先时译文 tlyric 原被整段丢弃，舞台译文行永不出现
            attachTranslation(out, raw.optStringOrNull("tlyric"))
            return out.toString()
        }
    }
    val lyric = raw.optStringOrNull("lyric") ?: return null
    return parseLrcToLinesJson(lyric, raw.optStringOrNull("tlyric"))
}
