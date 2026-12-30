package com.musicfusion.app.plugin

/**
 * 插件引擎（静态骨架，未编译验证；建仓后 CI 首跑校准）。
 *
 * 选型：dokar3/quickjs-kt（协程友好、KMP、维护活跃），对比见 docs/plugin-formats.md。
 * 沙箱策略：
 * - 每插件独立 QuickJS 上下文，插件间互不可见；上下文随插件停用销毁。
 * - 网络只走宿主代理（HostNetwork），插件无文件系统、无任意 require；
 *   MusicFree 内置模块（axios/cheerio/crypto-js/dayjs/qs/he/big-integer/webdav）
 *   由宿主垫片提供，axios 垫片转宿主代理。
 * - 超时：search 15s / play 10s / lyric 10s（对齐 MusicFree 安卓口径），
 *   超时取消并视为失败，宿主走换源/降档；单插件内存上限由 QuickJS runtime 设定。
 * - Cookie/userVariables 只存本地私有存储，不出本机、不进同步。
 * 能力声明七项，一期 search/play/lyric/download，二期 mv（见 protocol/src/mv.ts），
 * 三期 accompaniment（见 protocol/src/karaoke.ts）。
 * LX 插件无 search 能力（见 docs/plugin-formats.md），只作换源取链通道；
 * mv / accompaniment 亦无 LX 通道，默认空实现。
 */
enum class PluginCapability {
    SEARCH, PLAY, LYRIC, DOWNLOAD, MV, ACCOMPANIMENT, RADIO, SCORE
}

enum class PluginFormat { MUSICFREE, LX }

enum class QualityTier { LOW, STANDARD, HIGH, SUPER }

data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val format: PluginFormat,
    val author: String? = null,
    val capabilities: Set<PluginCapability>,
    /** fix89 插件声明的 userVariables 配置项（设置插件卡可填）。 */
    val userVariables: List<UserVariableSpec> = emptyList(),
    /** fix89 插件声明的 supportedSearchType（小写归一）。 */
    val supportedSearchTypes: List<String> = emptyList(),
    /** fix89 是否有 MV 推荐通道（推荐别名/mvSearch/search mv 类型）。 */
    val hasMvRecommend: Boolean = false,
    /** fix169 是否有 MV 取链方法（mvUrl 及别名归一后）。 */
    val hasMvUrl: Boolean = false,
    /** fix232 是否有榜单通道（getTopLists 及别名归一后）。 */
    val hasCharts: Boolean = false,
    /** fix232 是否有推荐歌单通道（getRecommendSheetsByTag 等）。 */
    val hasPlaylists: Boolean = false,
)

/**
 * fix171 音悦台这类平台：search 本身搜的就是 MV
 * （searchType=MV，结果带 urls 视频流列表），但插件只声明
 * music 类型、无 mvUrl 方法，旧能力探测判成无 MV（用户真机
 * 纠正审计结论）。按已知平台识别其 MV 资源形态。
 */
fun isMvMusicPlatform(name: String): Boolean = name.contains("音悦台")

/** fix171 电台/广播类平台识别（名称或声明类型）。 */
fun isRadioPlatform(name: String, types: List<String> = emptyList()): Boolean =
    types.any { it == "radio" || it == "fm" } ||
        listOf("电台", "广播", "FM", "听音").any { name.contains(it) }

/**
 * fix174 曲谱类平台识别（名称含曲谱类词或声明曲谱搜索类型）。
 * 注意 MusicFree 的 sheet 是歌单不是曲谱，sheetMusic 是
 * 歌单内曲目，均不得据此标曲谱；声明类型只认
 * score/tab/notation。
 */
fun isScorePlatform(name: String, types: List<String> = emptyList()): Boolean =
    types.any { it == "score" || it == "tab" || it == "notation" } ||
        listOf("曲谱", "吉他谱", "钢琴谱", "简谱", "五线谱", "有谱么")
            .any { name.contains(it) }

/**
 * fix171 平台提供资源标记、fix174 补曲谱：歌曲/MV/K歌/曲谱/电台，
 * 有才标。歌曲=可搜索或可取链；MV=MV 能力/mvUrl/推荐通道/音悦台
 * MV 本体；K歌=伴奏能力；电台=RADIO 能力或电台类平台；
 * 曲谱=SCORE 能力（曲谱方法探测）或曲谱类平台/声明类型。
 * 2026-12-27 核查私有订阅 87 插件：无一提供真曲谱
 * （曲谱/吉他谱/钢琴谱/简谱/五线谱/乐谱/和弦零命中，
 * sheetMusic 实为歌单曲目），故当前无插件标曲谱、不假标，
 * 仅补探测框架，后续真曲谱插件导入即自动标。
 */
fun PluginManifest.resourceLabels(): List<String> = buildList {
    if (PluginCapability.SEARCH in capabilities ||
        PluginCapability.PLAY in capabilities) add("歌曲")
    if (PluginCapability.MV in capabilities || hasMvUrl ||
        hasMvRecommend || isMvMusicPlatform(name) ||
        supportedSearchTypes.any { it == "mv" || it == "video" }) add("MV")
    if (PluginCapability.ACCOMPANIMENT in capabilities) add("K歌")
    if (PluginCapability.SCORE in capabilities ||
        isScorePlatform(name, supportedSearchTypes)) add("曲谱")
    if (PluginCapability.RADIO in capabilities ||
        isRadioPlatform(name, supportedSearchTypes)) add("电台")
}

data class PluginTrack(
    val platformSongId: String,
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    /** 插件歌曲对象自带 MV 标识（mvId/mvid/videoId 等别名归一），无则 null。 */
    val mvId: String? = null,
    val qualities: List<String> = emptyList(),
    /** 原始插件歌曲对象 JSON，取链/取词时原样回传（MusicFree 扩展字段不可丢）。 */
    val rawJson: String = "{}",
)

data class PlayUrlResult(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val quality: QualityTier? = null,
    val expiresAtMs: Long? = null,
)

/** 二期 MV 候选（与 protocol MvCandidate 同构）。 */
data class MvCandidate(
    val platformMvId: String,
    val title: String,
    val artists: List<String> = emptyList(),
    val durationMs: Long? = null,
    val coverUrl: String? = null,
    val qualities: List<String> = emptyList(),
    /** fix250 小修 档位原始值 -> 实际分辨率显示标注
     *  （候选带宽高时详细标注，原始值回传插件不变）。 */
    val qualityLabels: Map<String, String> = emptyMap(),
    val hasAudioTrack: Boolean? = null,
    val offsetMs: Long? = null,
    val alignConfidence: Double? = null,
    /** fix89 播放量（插件 playCount/viewCount 等别名归一），无则 null。 */
    val playCount: Long? = null,
    /** fix94 MV详情字段：发布日期/简介/格式，插件给了才显示，不编。 */
    val publishDate: String? = null,
    val description: String? = null,
    val format: String? = null,
    /** 原始候选对象 JSON，mvUrl 时原样回传。 */
    val rawJson: String = "{}",
)

data class MvUrlResult(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val quality: String? = null,
    val hasAudioTrack: Boolean? = null,
    val offsetMs: Long? = null,
    val alignConfidence: Double? = null,
)

/**
 * 三期伴奏三级策略（与 protocol AccompanimentTier 同构，wire 字符串见 [wire]）：
 * 双轨（原唱/伴奏可切）> 纯伴奏 > 人声压制（原曲消人声）。
 * 声明顺序即候选排序优先级（ordinal 升序），改顺序须与 protocol 同步。
 */
enum class AccompanimentTier(val wire: String, val label: String) {
    DUAL_TRACK("dual_track", "双轨"),
    ACCOMPANIMENT_ONLY("accompaniment_only", "纯伴奏"),
    VOCAL_REDUCTION("vocal_reduction", "消人声"),
    ;

    companion object {
        /** wire 字符串校验：未知 tier 返回 null（适配层丢弃该候选，不猜测）。 */
        fun fromWire(value: String?): AccompanimentTier? =
            entries.firstOrNull { it.wire == value }
    }
}

/** 三期伴奏候选（与 protocol AccompanimentCandidate 同构）。 */
data class AccompanimentCandidate(
    val candidateId: String,
    val tier: AccompanimentTier,
    val title: String,
    val artists: List<String> = emptyList(),
    /** 来源插件 id（适配层以 manifest.id 填充，插件自报值不采信）。 */
    val pluginId: String = "",
    val durationMs: Long? = null,
    /** 与原曲时长差（候选-原曲，带符号 ms）；插件未报时宿主现算。 */
    val durationDiffMs: Long? = null,
    /** 匹配可信度 0~1，候选排序次键。 */
    val matchConfidence: Double? = null,
    /** 是否含原唱轨（dual_track 应为 true，纯伴奏为 false）。 */
    val hasVocalTrack: Boolean? = null,
    val quality: String? = null,
    val format: String? = null,
    /** 原始候选对象 JSON，后续取链/下载入库时原样回传。 */
    val rawJson: String = "{}",
)

/** 三期伴奏取链结果（与 protocol AccompanimentUrlResult 同构，仿 MvUrlResult）。 */
data class AccompanimentUrlResult(
    /** 伴奏轨 URL（vocal_reduction 时为原曲，播放层降人声）。 */
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    /** 人声轨 URL，仅 dual_track 有；缺省按伴奏单轨处理。 */
    val vocalUrl: String? = null,
    val vocalHeaders: Map<String, String> = emptyMap(),
    val tier: AccompanimentTier? = null,
    val quality: String? = null,
    val format: String? = null,
    val expiresAtMs: Long? = null,
    /** 伴奏轨相对原曲偏移：accompanimentPosition = songPosition + offsetMs。 */
    val offsetMs: Long? = null,
    /** 人声轨相对伴奏轨偏移，缺省 0（双轨同源通常严格对齐）。 */
    val vocalOffsetMs: Long? = null,
    val matchConfidence: Double? = null,
    val hasVocalTrack: Boolean? = null,
)

data class SearchPage(
    val tracks: List<PluginTrack>,
    val page: Int,
    val hasMore: Boolean,
)

/** 插件榜单（MusicFree getTopLists 的一个榜）；rawJson 原样回传取详情。 */
data class PluginChart(
    val id: String,
    val title: String,
    val coverUrl: String? = null,
    val description: String? = null,
    val rawJson: String,
)

/** 插件推荐歌单（MusicFree getRecommendSheetsByTag）；rawJson 回传取歌单详情。 */
data class PluginPlaylist(
    val id: String,
    val title: String,
    val coverUrl: String? = null,
    val playCountText: String? = null,
    val description: String? = null,
    val trackCount: Int? = null,
    /** fix109 歌单作者（插件给才有，详情页显示）。 */
    val author: String? = null,
    val rawJson: String,
)

/** 推荐歌单标签分类（MusicFree getRecommendSheetTags）；rawJson 回传按标签拉歌单。 */
data class PluginPlaylistTag(
    val id: String,
    val title: String,
    val rawJson: String,
)

/** 插件分页结果：全量拉取靠 page 递增 + isEnd 判定，不截断。 */
data class PluginPage<T>(
    val items: List<T>,
    val page: Int,
    val isEnd: Boolean,
)

/** 宿主网络代理：插件唯一网络通道，统一超时/UA/Cookie 注入与日志。 */
interface HostNetwork {
    suspend fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
        timeoutMs: Long = 15_000,
    ): HostResponse
}

/** fix90 宿主侧请求轨迹一条：只记 host/状态/耗时/错误类。 */
data class PluginRequestRecord(
    val host: String,
    val status: Int? = null,
    val elapsedMs: Long = 0,
    /** 错误类简述（如 cleartext/超时/连接失败），无 URL 全文。 */
    val error: String? = null,
    /** fix90 http 明文请求（裸 IP 等升不了 https 的源）。 */
    val cleartext: Boolean = false,
) {
    fun summary(): String = buildString {
        append(host)
        when {
            error != null -> append(" ").append(error)
            status != null -> append(" HTTP ").append(status)
        }
        if (cleartext) append(" 明文http")
        append(" ").append(elapsedMs).append("ms")
    }
}

data class HostResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: String,
    /** fix138 二进制响应 base64（djuu arraybuffer 魔数探测） */
    val bodyBase64: String? = null,
)

/** 单个已加载插件的统一接口（两格式适配器实现）。 */
interface LoadedPlugin {
    val manifest: PluginManifest
    suspend fun search(keyword: String, page: Int = 1): SearchPage
    /**
     * 单档取链；timeoutMs 为本档预算（fix89 回退链按剩余
     * 总预算下发，适配器据此设 eval 超时，默认 30s 旧口径）。
     */
    suspend fun playUrl(
        track: PluginTrack,
        quality: QualityTier,
        timeoutMs: Long = 30_000,
    ): PlayUrlResult
    /** 下载与播放共用取链（两格式均无独立 download 方法）。 */
    suspend fun downloadUrl(
        track: PluginTrack,
        quality: QualityTier,
        timeoutMs: Long = 30_000,
    ): PlayUrlResult = playUrl(track, quality, timeoutMs)

    /** 逐字歌词 JSON（LyricLine[]，与 protocol 包同构）；无歌词返回 null。 */
    suspend fun lyricJson(track: PluginTrack): String?

    /** 二期 MV：搜候选；未声明 mv 能力默认空（LX 无此通道）。 */
    suspend fun mvSearch(
        track: PluginTrack, keyword: String? = null,
        priority: Int = EvalPriority.USER,
    ): List<MvCandidate> = emptyList()

    /** 二期 MV：候选取链；未实现返回 null，宿主回落纯听歌。 */
    suspend fun mvUrl(candidate: MvCandidate, quality: String? = null): MvUrlResult? = null

    /**
     * fix94 MV详情相关推荐：插件 getRelatedMv 等别名，候选原始对象入参。
     * 未实现返回空，宿主整段隐藏不留空壳（不拿推荐列表冒充相关）。
     */
    suspend fun relatedMvs(
        candidate: MvCandidate,
        priority: Int = EvalPriority.USER,
    ): List<MvCandidate> = emptyList()

    /**
     * 三期 K 歌：搜伴奏候选（与 protocol accompaniment(track, keyword?) 同构）；
     * 未声明 accompaniment 能力默认空（LX 无此通道，不实现）。
     * keyword 为空时适配层按「歌名 歌手 伴奏」构造。
     */
    suspend fun accompaniment(
        track: PluginTrack,
        keyword: String? = null,
    ): List<AccompanimentCandidate> = emptyList()

    /**
     * 三期 K 歌伴奏取链（仿 mvUrl，与 protocol accompanimentUrl 同构）；
     * 未实现返回 null，宿主提示换候选/降人声兜底。LX 无此通道。
     */
    suspend fun accompanimentUrl(
        candidate: AccompanimentCandidate,
        quality: String? = null,
    ): AccompanimentUrlResult? = null

    /**
     * 发现页空载推荐：插件榜单歌曲（MusicFree getTopLists 首榜）。
     * 未实现/不支持返回空，宿主只展示本地推荐，不报错不伪造。
     */
    suspend fun chartTracks(): List<PluginTrack> = emptyList()

    /** 插件全部榜单（发现页在线音乐榜单卡片墙）；不支持返回空。 */
    suspend fun charts(): List<PluginChart> = emptyList()

    /** 指定榜单歌曲分页（集合详情页全量加载）；不支持/失败返回空页。 */
    suspend fun chartTracks(
        chart: PluginChart,
        page: Int,
    ): PluginPage<PluginTrack> = PluginPage(emptyList(), page, isEnd = true)

    suspend fun chartTracks(chart: PluginChart): List<PluginTrack> =
        chartTracks(chart, 1).items

    /** 推荐歌单全部标签分类（单插件全量模式）；不支持返回空。 */
    suspend fun playlistTags(): List<PluginPlaylistTag> = emptyList()

    /**
     * 按标签分页拉推荐歌单（tag=null 为默认/全部）；全量靠分页，
     * 不支持返回空页，整段隐藏。
     */
    suspend fun recommendedPlaylists(
        tag: PluginPlaylistTag?,
        page: Int,
        // fix104 发现页可见区默认 USER：BACKGROUND 等锁封顶
        // 5s，同插件榜单/歌单/MV 三段串行抢锁，慢插件歌单
        // 段排队超时被吞成空，只剩最快的汽水音乐出卡。
        priority: Int = EvalPriority.USER,
    ): PluginPage<PluginPlaylist> = PluginPage(emptyList(), page, isEnd = true)

    suspend fun recommendedPlaylists(): List<PluginPlaylist> =
        recommendedPlaylists(null, 1).items

    /** 推荐歌单详情歌曲分页（集合详情页）；不支持/失败返回空页。 */
    suspend fun playlistTracks(
        playlist: PluginPlaylist,
        page: Int,
    ): PluginPage<PluginTrack> = PluginPage(emptyList(), page, isEnd = true)

    suspend fun playlistTracks(playlist: PluginPlaylist): List<PluginTrack> =
        playlistTracks(playlist, 1).items

    /**
     * MV 推荐（发现页横滑预览，与 MV 页共用候选取链通道）。
     * MusicFree 上游无标准 MV 推荐方法，适配层按扩展别名探测，
     * 插件不支持返回空，整段隐藏，不造假。
     */
    suspend fun recommendedMvs(): List<MvCandidate> = emptyList()

    /** fix89 插件 console.warn/error 最近输出（已脱敏，诊断用）。 */
    fun recentPluginLogs(): List<String> = emptyList()

    /** fix90 最近插件请求轨迹（host/状态/耗时，无查询串/头）。 */
    fun recentRequestTrace(): List<PluginRequestRecord> = emptyList()

    /** fix90 取链前轨迹快照序号，配合 traceSince 取本轮增量。 */
    fun requestTraceMark(): Int = 0

    fun requestTraceSince(mark: Int): List<PluginRequestRecord> =
        recentRequestTrace().drop(mark.coerceAtLeast(0))

    fun close()
}

interface PluginEngine {
    /** 导入并加载插件脚本（URL/文件内容），隔离试运行后返回能力声明。 */
    suspend fun loadPlugin(
        source: String,
        format: PluginFormat,
        pluginIdHint: String? = null,
    ): LoadedPlugin
    fun loadedPlugins(): List<LoadedPlugin>
    fun unloadPlugin(pluginId: String)
}
