package com.musicfusion.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import com.musicfusion.app.data.BadgeKind
import com.musicfusion.app.data.DownloadTarget
import com.musicfusion.app.data.MergedTrackUi
import com.musicfusion.app.data.db.RecordingRow
import com.musicfusion.app.ui.theme.CoverImage
import com.musicfusion.app.ui.theme.CoverSource
import com.musicfusion.app.ui.theme.LocalMusicFusionTokens
import com.musicfusion.app.ui.theme.themeGlowBackground
import com.musicfusion.app.ui.theme.ThemeStyle

/**
 * 发现页（静态骨架，未编译验证；按已确认原型）：
 * 聚合搜索框 + 搜索来源 chips（仅声明 search 的插件，LX 不出现）+
 * 同歌归并结果列表（插件音源右上角印戳水印、已入库徽标）+
 * 行内播放/MV/K歌快捷 +「下载 ▾」下拉菜单
 * （与 MV 候选行内下载统一：歌曲/MV 分组，各选本地离线 / NAS 服务器，
 * 未连接服务端时 NAS 项置灰标注；长按卡片同样打开此菜单）。
 * 下载提交中状态与成功/失败反馈经 [DiscoverUiState.downloadingKeys] /
 * [DiscoverUiState.downloadMessage] 在本页可见（AppNav 接线注入）。
 * 数据由 ViewModel 提供：多插件并行 search → merge 归并（protocol/src/merge.ts 语义）。
 * 工具页布局两主题共用，间距/圆角/字号/卡片色全读主题令牌。
 */
/** 搜索页搜索范围（fix263 发现页不设范围行）：全部含本地+NAS+在线。 */
enum class DiscoverScope(val label: String) {
    ALL("全部"), LOCAL("本地音乐"), NAS("NAS曲库"), ONLINE("在线音乐"),
}

/**
 * fix248 搜索结果五页签。能力边界（已 grep 插件层核实）：
 * 宿主 LoadedPlugin 只开放 search(music) 与 mvSearch
 * （内部走 search video/mv），无 album/artist/sheet 类型
 * 搜索与 getAlbumInfo/getArtistWorks 通道（插件层不在本
 * 批改动范围）。故专辑/作者由真实单曲结果按来源聚合、
 * 歌单用已加载推荐歌单标题匹配，界面明示不冒充类型
 * 搜索全量；MV 为真 mvSearch 聚合。插件声明的
 * supportedSearchType 计数由 VM 填入明示文案。
 */
enum class SearchResultTab(val label: String) {
    TRACKS("单曲"), ALBUMS("专辑"), ARTISTS("作者"),
    PLAYLISTS("歌单"), MV("MV"),
}

data class DiscoverUiState(
    val keyword: String = "",
    /** 搜索范围（默认全部，NAS 未连接时置灰标注）。 */
    val scope: DiscoverScope = DiscoverScope.ALL,
    /** 设置里勾选显示的来源范围（全部固定首位，其余按设置顺序）。 */
    val visibleScopes: List<DiscoverScope> = DiscoverScope.entries,
    /** 可搜索来源（声明 search 的已启用插件名，LX 不在此列）。 */
    val sourceNames: List<String> = emptyList(),
    /**
     * 插件启动恢复中（fix45）：为 true 时显示加载态，
     * 不误报无插件；恢复完成且真无可搜索插件才提示导入。
     */
    val pluginsLoading: Boolean = true,
    /** fix190 插件恢复进度计数（fix198 起括号不再动态显示）。 */
    val pluginLoadedCount: Int = 0,
    val pluginTotalCount: Int = 0,
    /** fix198 已加载成功总插件数（榜单完成出「还有N个」=总数-6）。 */
    val pluginSuccessCount: Int = 0,
    val selectedSources: Set<String> = emptySet(),
    /** 上次刷新见过的来源名（区分新来源与用户主动取消勾选）。 */
    val knownSources: Set<String> = emptySet(),
    /** 仅取链插件名（LX：能播放取链、不能搜索），无可搜索插件时提示用。 */
    val linkOnlySourceNames: List<String> = emptyList(),
    val results: List<MergedTrackUi> = emptyList(),
    val searching: Boolean = false,
    /** fix106 搜索进度：已搜/总数/失败数（部分成功正常显示）。 */
    val searchDoneCount: Int = 0,
    val searchTotalCount: Int = 0,
    val searchFailedCount: Int = 0,
    /** 搜索反馈文案（无插件/无结果/失败等），null = 无提示。 */
    val searchMessage: String? = null,
    val hasSearched: Boolean = false,
    /** 搜索结果单独页是否打开（fix41，覆盖层，返回保留发现页滚动）。 */
    val searchPageOpen: Boolean = false,
    /** 搜索结果还有下一页（任一插件 hasMore）。 */
    val searchHasMore: Boolean = false,
    val searchLoadingMore: Boolean = false,
    /** 搜索结果在线插件子分类过滤（null = 全部插件，仅在线音乐范围显示）。 */
    val searchPluginFilter: String? = null,
    /** fix248 搜索结果当前页签（VM 持有，切 MV 页签懒加载）。 */
    val searchTab: SearchResultTab = SearchResultTab.TRACKS,
    /** fix248 每次发起搜索递增，页签本地态随新搜索回单曲。 */
    val searchSession: Int = 0,
    /** fix248 MV 页签真 mvSearch 聚合结果（点卡进 MV 详情）。 */
    val searchMvResults: List<MvCardUi> = emptyList(),
    val searchMvLoading: Boolean = false,
    /** fix248 MV 页签能力/空结果明示，null = 无提示。 */
    val searchMvMessage: String? = null,
    /**
     * fix248 本次搜索插件声明的 supportedSearchType 计数
     * （album/artist/sheet/playlist/mv/video 等小写键），
     * 专辑/作者/歌单页签明示能力边界用，不造假。
     */
    val searchDeclaredTypeCounts: Map<String, Int> = emptyMap(),
    /** 全部榜单单独页是否打开（fix41，单平台超过六个时）。 */
    val allChartsOpen: Boolean = false,
    val serverConnected: Boolean = false,
    /** NAS 三态（页眉状态行，AppNav 注入 SyncManager 状态）。 */
    val nasState: com.musicfusion.app.sync.NasConnectionState =
        com.musicfusion.app.sync.NasConnectionState.UNCONFIGURED,
    val lastDownloadTarget: DownloadTarget = DownloadTarget.DEVICE,
    /** 下载提交反馈（提交中/成功/失败），发现页内展示，null = 无提示。 */
    val downloadMessage: String? = null,
    /** 下载提交中的「歌曲+目标」键集（防重复提交，见 [discoverDownloadKey]）。 */
    val downloadingKeys: Set<String> = emptySet(),
    /** 空载推荐：最近播放（play_history 前 10）。 */
    val recentTracks: List<RecordingRow> = emptyList(),
    /** 空载推荐：收藏（前 10）。 */
    val favoriteTracks: List<RecordingRow> = emptyList(),
    /** fix170 全部收藏 recordingId 集：各列表爱心实心/空心同步。 */
    val favoriteIds: Set<String> = emptySet(),
    /** 空载推荐：本地歌曲（曲库前 10）。 */
    val localTracks: List<RecordingRow> = emptyList(),
    /** 最近播放每首真实来源标记（recordingId -> 在线音乐/本地音乐/NAS曲库）。 */
    val recentSourceLabels: Map<String, String> = emptyMap(),
    /** 继续听：我的歌单数量（>0 才显示歌单卡）。 */
    val playlistCount: Int = 0,
    /** 在线音乐子分类：已启用且支持在线内容的插件名。 */
    val onlinePlugins: List<String> = emptyList(),
    /** fix171 平台名 -> 提供资源标记（歌曲/MV/K歌/曲谱/电台，fix174 补曲谱）。 */
    val pluginResourceLabels: Map<String, List<String>> = emptyMap(),
    /** fix105 三段各自有资源的插件名（无数据/无能力不进下拉）。 */
    val playlistPlugins: List<String> = emptyList(),
    val mvSectionPlugins: List<String> = emptyList(),
    val chartPlugins: List<String> = emptyList(),
    /** 选中的在线音乐（null = 全部交错混排预览）。 */
    val selectedOnlinePlugin: String? = null,
    /** 单插件全量模式：推荐歌单标签分类。 */
    val playlistTags: List<String> = emptyList(),
    val selectedTagIndex: Int = -1,
    /** 推荐歌单横滑（全部=交错预览，单插件=当前标签全量分页累积）。 */
    val recommendedPlaylists: List<PlaylistCardUi> = emptyList(),
    val playlistsHasMore: Boolean = false,
    val playlistsLoading: Boolean = false,
    /** fix104 榜单/MV 段加载中（空时显示占位不整段隐藏）。 */
    val chartsLoading: Boolean = false,
    /** fix134 榜单插件加载进度（已返回/总插件数，动态更新）。 */
    val chartLoadedPluginCount: Int = 0,
    val chartTotalPluginCount: Int = 0,
    val mvsLoading: Boolean = false,
    /** fix211 发现页下拉刷新中（绕缓存拉新三段）。 */
    val discoverRefreshing: Boolean = false,
    /** fix217 下拉刷新完成提示（时间+三段数量，内容不变也明示）。 */
    val discoverRefreshMessage: String? = null,
    /** fix257 下拉换一批批次：下拉一次轮换一批显示。 */
    val discoverBatch: Int = 0,
    /** fix257 搜索历史（最近在前，上限 20，落盘）。 */
    val searchHistory: List<String> = emptyList(),
    /** fix257小修 NAS 服务端自定义推荐词（专题，空=未配置）。 */
    val customSuggestWords: List<String> = emptyList(),
    /** MV 推荐横滑（插件有数据才显示，点卡直接播 MV）。 */
    val mvRecommendations: List<MvCardUi> = emptyList(),
    /** 榜单卡片墙（全部=交错，单插件=全部榜单；点卡进详情不展开）。 */
    val chartCards: List<ChartCardUi> = emptyList(),
    /** fix107 榜单墙默认显示的常用平台数（其余点「更多」展开）。 */
    val chartFavoriteCount: Int = 0,
    /** fix263 三段常用插件名（换批只在常用池内轮换，
     * 常用卡固定排前、后面插件只补位不顶替；空=未
     * 知常用名单，回落整池轮换旧口径）。 */
    val playlistCommonNames: List<String> = emptyList(),
    val mvCommonNames: List<String> = emptyList(),
    val chartCommonNames: List<String> = emptyList(),
    /** fix264 搜索板块常用名单（搜索结果平台下拉常用优先）。 */
    val searchCommonNames: List<String> = emptyList(),
    /** fix264 插件名->导入时间（平台下拉按导入时间排序）。 */
    val pluginInstalledAtMs: Map<String, Long> = emptyMap(),
    /** fix264 平台下拉排序设置（VM 随来源设置同步）。 */
    val pluginDropdownSortMode: com.musicfusion.app.settings
        .PluginDropdownSortMode =
        com.musicfusion.app.settings.PluginDropdownSortMode.NAME,
    val pluginDropdownCommonParticipates: Boolean = false,
    /** fix264 专题 id->上次打开缓存的首曲封面（横幅
     * 「第一首歌封面」来源，无缓存回落专题图）。 */
    val topicFirstCovers: Map<String, String> = emptyMap(),
    /** fix265 专题 id->上次打开缓存的封面池（横幅
     * 「随机动态」来源随机同步一首歌封面，无池回落
     * 首曲封面/专题图）。 */
    val topicCoverPools: Map<String, List<String>> =
        emptyMap(),
    /** 集合详情页（歌单/榜单/收藏/本地/我的歌单共用），null=发现态。 */
    val detail: CollectionDetailUi? = null,
) {
    /** 是否有任一推荐分区可展示（空载不空白的判定）。 */
    val hasRecommendations: Boolean
        get() = recentTracks.isNotEmpty() || favoriteTracks.isNotEmpty() ||
            localTracks.isNotEmpty() || playlistCount > 0 ||
            chartCards.isNotEmpty() || recommendedPlaylists.isNotEmpty() ||
            mvRecommendations.isNotEmpty()
}

/**
 * fix261 下拉换一批根因修复：旧 windowBatch 按窗口 6
 * 切片，但横滑可见只有前 2 张——池≤6 的段整段不变，
 * 池>6 时 changed 又按三段合并计数，一段变化掩盖
 * 歌单/MV 首卡不变，真机两次前两张不动。改按可见
 * 张数步进环绕旋转：每批偏移 step 张（歌单/MV/榜单
 * 均为 2，正好换掉可见前两张/榜单第一行），窗口内
 * 仍可横滑看本批其余卡，池尾环绕回池头不丢卡；
 * 保留原索引供点卡映射。池≤step 时首卡物理上换不了，
 * 如实报已是全部，不假装换批。
 */
fun <T> windowBatch(
    list: List<T>, batch: Int, window: Int = 6, step: Int = 2,
): List<IndexedValue<T>> {
    if (list.isEmpty() || window <= 0) return emptyList()
    val offset = if (list.size <= step || step <= 0) 0
        else (batch.mod(DiscoverBatchLogic.period(
            list.size, step)) * step) % list.size
    val indexed = list.withIndex().toList()
    return (indexed.drop(offset) + indexed.take(offset))
        .take(window)
}

/** fix265 下拉换批加严：过阈值后按住时长门槛
 * （350→500ms，轻滑/fling 按住时长不足不触发）。 */
const val PULL_HOLD_MS = 500L

/** fix265 下拉换批距离门槛（36→72dp，须按住往下
 * 拉满才算，轻滑短距不触发）。 */
const val PULL_THRESHOLD_DP = 72

/** fix265 松手近期下拉速度上限（dp/s）：快速滑动/
 * fling 松手速度高不触发，按住停稳后速度归零。 */
const val PULL_MAX_RELEASE_VELOCITY_DP_S = 300f

/** fix265 下拉换批触发判定（纯逻辑单测）：距离+
 * 按住时长双条件且松手速度低才触发。 */
object PullTriggerLogic {
    fun shouldTrigger(
        pullDp: Float,
        heldAfterThresholdMs: Long,
        releaseVelocityDpPerSec: Float,
        refreshing: Boolean,
    ): Boolean = !refreshing &&
        pullDp >= PULL_THRESHOLD_DP &&
        heldAfterThresholdMs >= PULL_HOLD_MS &&
        releaseVelocityDpPerSec <
            PULL_MAX_RELEASE_VELOCITY_DP_S
}

/** fix261 换批池判定：偏移周期走完或池≤步进即见底。 */
object DiscoverBatchLogic {
    /** 可见步进：歌单/MV 可见前两张、榜单第一行两张。 */
    const val STEP = 2

    /** 偏移回到池头的批次数（size 与 step 的最小公倍周期）。 */
    fun period(poolSize: Int, step: Int = STEP): Int {
        if (poolSize <= step || step <= 0) return 1
        var a = poolSize; var b = step
        while (b != 0) { val t = a % b; a = b; b = t }
        return poolSize / a
    }

    /** 某段是否还有没显示过的下一批偏移。 */
    fun hasNextBatch(poolSize: Int, batch: Int, window: Int): Boolean {
        if (poolSize <= STEP || window <= 0) return false
        return batch + 1 < period(poolSize)
    }

    /**
     * fix261小修 可见前两张身份（有序）：计数只看真正
     * 露在眼前的首两张，不看窗口 6 集合——池 3–6 时
     * 窗口集合整池不变，旧计数恒 0，否决首卡必变、
     * 误报已是全部（独立审查 B1）。
     */
    fun <T> frontIdentities(
        list: List<T>, batch: Int,
        identity: (T) -> String,
    ): List<String> = windowBatch(list, batch, STEP)
        .map { identity(it.value) }

    /** fix261 本批首卡身份（无卡为 null）。 */
    fun <T> firstIdentity(
        list: List<T>, batch: Int, window: Int,
        identity: (T) -> String,
    ): String? = windowBatch(list, batch, window)
        .firstOrNull()?.let { identity(it.value) }

    /**
     * fix265 换批常用保留：可见窗口每个位置的平台
     * 固定为初始常用序排布（commonRank=常用序下标，
     * -1=非常用），换批只在同一平台内部轮换下一张
     * 内容，不换掉常用平台位置；其他插件永不顶替
     * 常用可见位，只在常用卡不足窗口时于尾部补位
     * （补位区内部轮换）。某常用平台只有一张卡时
     * 该位保持原卡（见底不顶替）；无常用信息回落
     * 整池轮换旧口径。保留原索引供点卡映射。
     */
    fun <T> windowBatchCommon(
        list: List<T>, batch: Int, window: Int = 6,
        step: Int = STEP, commonRank: (T) -> Int,
    ): List<IndexedValue<T>> {
        if (list.isEmpty() || window <= 0) return emptyList()
        val indexed = list.withIndex().toList()
        val common = indexed.filter { commonRank(it.value) >= 0 }
        if (common.isEmpty()) {
            return windowBatch(list, batch, window, step)
        }
        val byRank = common.groupBy { commonRank(it.value) }
        val occurrence = mutableMapOf<Int, Int>()
        val slots = common.take(window).map { slot ->
            val rank = commonRank(slot.value)
            val occ = occurrence[rank] ?: 0
            occurrence[rank] = occ + 1
            val group = byRank.getValue(rank)
            group[(occ + batch).mod(group.size)]
        }
        if (slots.size >= window) return slots
        val rest = indexed.filter { commonRank(it.value) < 0 }
        if (rest.isEmpty()) return slots
        val offset = batch.mod(rest.size)
        val rotatedRest = rest.drop(offset) + rest.take(offset)
        return slots + rotatedRest.take(window - slots.size)
    }

    /** fix265 有效轮换池：有常用信息时只数常用池。 */
    fun <T> effectivePoolSize(
        list: List<T>, commonRank: (T) -> Int,
    ): Int {
        val common = list.count { commonRank(it) >= 0 }
        return if (common == 0) list.size else common
    }

    /**
     * fix265 换批周期：各常用平台内容轮完一圈的批
     * 次数（各平台卡数最小公倍，封顶 36 防极端组合
     * 无限试批）；无常用信息回落整池周期。周期走完
     * 即常用池见底，转重拉补池不顶替。
     */
    fun <T> batchPeriod(
        list: List<T>, commonRank: (T) -> Int,
    ): Int {
        val common = list.filter { commonRank(it) >= 0 }
        if (common.isEmpty()) return period(list.size)
        var result = 1
        for (count in common.groupingBy(commonRank)
            .eachCount().values) {
            var a = result; var b = count
            while (b != 0) { val t = a % b; a = b; b = t }
            result = result / a * count
            if (result >= 36) return 36
        }
        return result.coerceAtLeast(1)
    }

    /** fix265 常用保留口径前两张身份（与界面同窗）。 */
    fun <T> frontIdentitiesCommon(
        list: List<T>, batch: Int,
        commonRank: (T) -> Int,
        identity: (T) -> String,
    ): List<String> = windowIdentitiesCommon(
        list, batch, STEP, commonRank, identity)

    /**
     * fix265小修 常用保留口径全窗口身份（歌单/MV
     * 窗口 6、榜单 chartWindowOf，与界面同窗逐位）：
     * 落批判定与提示计数按全窗口，前两位平台单卡
     * 保持原卡、后位可轮换时照常落批，不再只看
     * 可见前两张而永不落批转重拉。
     */
    fun <T> windowIdentitiesCommon(
        list: List<T>, batch: Int, window: Int,
        commonRank: (T) -> Int,
        identity: (T) -> String,
    ): List<String> = windowBatchCommon(
        list, batch, window, commonRank = commonRank)
        .map { identity(it.value) }

    /** fix265 常用保留口径首卡身份（与界面同窗）。 */
    fun <T> firstIdentityCommon(
        list: List<T>, batch: Int, window: Int,
        commonRank: (T) -> Int,
        identity: (T) -> String,
    ): String? = windowBatchCommon(
        list, batch, window, commonRank = commonRank)
        .firstOrNull()?.let { identity(it.value) }

    /**
     * fix261小修 换批计数：可见前两张逐位身份变化数。
     * 池>2 时步进 2 保证首位必变（身份不重复时两张
     * 全变），计数≥1 不再否决换批；重复身份顶替则
     * 如实少计/为 0。
     */
    fun changedCount(
        before: List<String>, after: List<String>,
    ): Int = after.indices.count { i ->
        before.getOrNull(i) != after[i]
    }

    /**
     * fix261小修 胶囊提示逐段报数：「已是全部」只对
     * 池≤步进（首卡物理换不了）的段；池>步进但身份
     * 重复没换出新卡的段报无新卡，不冒充见底。
     */
    fun batchMessage(
        pools: List<Int>, changed: List<Int>,
        suffix: String = "",
    ): String {
        val names = listOf("歌单", "MV", "榜单")
        val parts = names.indices.mapNotNull { i ->
            when {
                pools[i] == 0 -> null
                changed[i] > 0 ->
                    names[i] + "换了" + changed[i] + "张"
                pools[i] <= STEP -> names[i] + "已是全部"
                else -> names[i] + "无新卡"
            }
        }
        return "已换一批：" + parts.joinToString(" · ") + suffix
    }

    /**
     * fix261小修 重拉完成提示：三段全池≤步进才报已是
     * 全部；池>步进却首卡未变（重拉同序/身份重复）
     * 如实报首卡未变，不误报见底。
     */
    fun refreshMessage(
        pools: List<Int>, changed: List<Int>, time: String,
    ): String = when {
        changed.sum() > 0 -> batchMessage(
            pools, changed, " · 已重新拉取 $time")
        pools.all { it <= STEP } ->
            "已是全部 · 歌单${pools[0]} MV${pools[1]}" +
                " 榜单${pools[2]}"
        else ->
            "已重新拉取 $time · 首卡未变" +
                "（歌单${pools[0]} MV${pools[1]}" +
                " 榜单${pools[2]}）"
    }

    /** 三段任一段还有下一批就不重拉，先换池中未显示卡。 */
    fun poolExhausted(
        playlistPool: Int, mvPool: Int, chartPool: Int,
        chartWindow: Int, batch: Int,
    ): Boolean = !hasNextBatch(playlistPool, batch, 6) &&
        !hasNextBatch(mvPool, batch, 6) &&
        !hasNextBatch(chartPool, batch, chartWindow.coerceAtLeast(1))
}

/** fix257 搜索历史模糊推荐词+新歌热门（纯逻辑）：
 *  输入时历史模糊匹配（包含/子序列）在前，热门词补位；
 *  空输入显最近历史+新歌热门。点词直接搜。 */
object SearchSuggestLogic {
    val HOT_WORDS = listOf(
        "新歌", "热门", "抖音热歌", "经典老歌",
        "粤语金曲", "英文歌", "纯音乐", "儿歌")
    fun suggest(
        history: List<String>, keyword: String,
        customWords: List<String> = emptyList(),
        limit: Int = 10,
        includeHot: Boolean = true,
    ): List<String> {
        val kw = keyword.trim()
        fun match(words: List<String>) =
            if (kw.isEmpty()) words else words.filter {
                it.contains(kw, ignoreCase = true) ||
                    isSubsequence(kw, it)
            }
        // fix258 独立搜索页联想只含历史+快速搜索歌名歌手，
        // 不含新歌/热门分类词（includeHot=false）
        return (match(history) + match(customWords) +
            if (includeHot) match(HOT_WORDS) else emptyList())
            .distinct().filter { it != kw }.take(limit)
    }

    /**
     * fix258 发现页搜索栏下一行：NAS 专题推荐/新歌/热门
     * 横滑保持现状，只去掉「热门·热门」类重复前缀，
     * 胶囊留后面的词；历史不在这一行（移独立搜索页）。
     */
    fun discoverRowWords(
        customWords: List<String>,
    ): List<String> {
        fun clean(word: String): String {
            var w = word.trim()
            for (prefix in listOf("专题·", "热门·", "历史·")) {
                if (w.startsWith(prefix)) {
                    w = w.removePrefix(prefix).trim()
                }
            }
            return w
        }
        return (customWords.map(::clean) + HOT_WORDS)
            .filter { it.isNotEmpty() }.distinct()
    }

    /**
     * fix258 独立搜索页快速搜索：从推荐/热门类内容里挑
     * 部分歌名、歌手供快速搜索，分类词本身不进历史区。
     */
    fun quickPicks(candidates: List<String>, limit: Int = 12):
        List<String> = candidates.map { it.trim() }
            .filter { !isCategoryWord(it) }
            .distinct().take(limit)
    /**
     * fix258小修 分类词判定：新歌/热门等 HOT_WORDS、NAS
     * 自定义推荐词，及带「热门·/专题·/历史·」前缀的存量
     * 条目，都不进历史记录（发现一行点词搜索也不记录）。
     */
    fun isCategoryWord(
        word: String, customWords: List<String> = emptyList(),
    ): Boolean {
        val w = word.trim()
        if (w.isEmpty()) return true
        val prefixes = listOf("热门·", "专题·", "历史·")
        if (prefixes.any { w.startsWith(it) }) return true
        val custom = customWords.map { c ->
            var x = c.trim()
            for (prefix in prefixes) {
                if (x.startsWith(prefix)) {
                    x = x.removePrefix(prefix).trim()
                }
            }
            x
        }
        return w in HOT_WORDS || w in custom
    }

    /** fix258小修 存量历史过滤分类词（加载/显示同口径）。 */
    fun sanitizeHistory(
        history: List<String>,
        customWords: List<String> = emptyList(),
    ): List<String> = history.map { it.trim() }
        .filter { !isCategoryWord(it, customWords) }
        .distinct().take(20)

    /** fix257小修 单删一条搜索历史。 */
    fun remove(history: List<String>, word: String): List<String> =
        history.filter { it != word }
    private fun isSubsequence(needle: String, hay: String): Boolean {
        var i = 0
        for (c in hay) {
            if (i < needle.length &&
                c.equals(needle[i], ignoreCase = true)) i++
        }
        return i == needle.length && needle.isNotEmpty()
    }
    fun record(
        history: List<String>, keyword: String,
        customWords: List<String> = emptyList(),
    ): List<String> {
        val kw = keyword.trim()
        val clean = sanitizeHistory(history, customWords)
        if (kw.isEmpty() || isCategoryWord(kw, customWords)) {
            return clean
        }
        return (listOf(kw) + clean.filter { it != kw }).take(20)
    }
}

/**
 * fix262 专题模板数据结构（NAS 自定义专题参考模板，
 * 可扩展）：id 稳定标识、word 标题、copy 文案、coverUrl
 * 封面（null 时渐变+标题首字兜底，详情加载后用首曲
 * 封面）、searchKeyword 取歌关键词（NAS 自定义专题
 * 后续可换服务端曲目清单，结构不变）、kind 列表形态
 * （歌曲列表/歌手→其热门歌分组）、custom 是否 NAS
 * 自定义。点 banner 进专题详情页（封面+文案+歌曲
 * 列表），不进搜索结果。
 */
enum class DiscoverTopicKind { SONGS, ARTISTS }

data class DiscoverBanner(
    val word: String,
    val copy: String,
    val id: String = word,
    val coverUrl: String? = null,
    val searchKeyword: String = word,
    val kind: DiscoverTopicKind = DiscoverTopicKind.SONGS,
    val custom: Boolean = false,
)

object DiscoverBannerLogic {
    /** fix262 六个默认专题模板：封面+文案+歌曲列表齐全。 */
    val DEFAULT_BANNERS = listOf(
        DiscoverBanner(
            "每日推荐", "为你挑的今日歌单，每天更新",
            id = "daily", searchKeyword = "每日推荐"),
        DiscoverBanner(
            "新歌速递", "刚上架的新歌，先听为快",
            id = "new", searchKeyword = "新歌"),
        DiscoverBanner(
            "热门歌曲", "大家都在听的热门歌曲",
            id = "hot", searchKeyword = "热门歌曲"),
        DiscoverBanner(
            "热门歌手", "当红歌手和他们的热门歌",
            id = "artists", searchKeyword = "热门歌手",
            kind = DiscoverTopicKind.ARTISTS),
        DiscoverBanner(
            "抖音热歌", "短视频里火起来的歌",
            id = "douyin", searchKeyword = "抖音热歌"),
        DiscoverBanner(
            "经典老歌", "经得起时间考验的老歌",
            id = "classic", searchKeyword = "经典老歌"),
    )

    /**
     * fix261/fix262 自定义专题优先：NAS 自定义推荐词清洗
     * 去前缀后套同一专题模板（文案明示 NAS 专题，点开
     * 进详情页歌曲列表）；无自定义用六模板。搜索栏下
     * 关键词行已去掉合并进 banner，不再两处重复。
     */
    fun banners(customWords: List<String>): List<DiscoverBanner> {
        val custom = customWords.map { word ->
            var w = word.trim()
            for (prefix in listOf("专题·", "热门·", "历史·")) {
                if (w.startsWith(prefix)) {
                    w = w.removePrefix(prefix).trim()
                }
            }
            w
        }.filter { it.isNotEmpty() }.distinct()
        if (custom.isEmpty()) return DEFAULT_BANNERS
        return custom.map {
            DiscoverBanner(
                it, "NAS 专题 · 点开查看专题歌曲",
                id = "nas:$it", searchKeyword = it,
                custom = true)
        }
    }

    /**
     * fix262 热门歌手列表形态：按歌手分组（歌手出现
     * 次数多者在前、组内保持原序），详情列表即
     * 「歌手→其热门歌」相邻排列；纯逻辑单测覆盖。
     */
    /**
     * fix263 专题占位判定：插件按专题词搜索时把专题
     * 词本身塞进歌手/专辑字段（如每日推荐卡第二行
     * 显「歌手 · 每日推荐」），与专题标题/搜索词
     * 完全相同的值是占位不是真歌手/专辑，展示前
     * 清掉；歌名行只显歌名、第二行只显歌手。
     */
    fun isTopicPlaceholder(
        value: String?, word: String, keyword: String,
    ): Boolean {
        val v = value?.trim().orEmpty()
        return v.isNotEmpty() &&
            (v == word.trim() || v == keyword.trim())
    }

    /**
     * fix264 专题匹配过滤，fix265 强化：热门歌曲/
     * 抖音热歌仍混入歌名「热门歌曲…」「抖音热歌D…」
     * （时长 0:00）歌单冒充条目，热门歌手混入
     * 「DJ」「200万人」非歌手条目。只对 hot/douyin/
     * artists 生效，每日推荐/新歌速递/经典老歌与
     * NAS 自定义不误杀。纯逻辑单测覆盖。
     */
    private val TOPIC_PHRASES = listOf(
        "热门歌曲", "抖音热歌", "热门歌手",
        "抖音热门", "热门歌单", "热歌榜", "热门榜单",
    )
    private val TOPIC_GENERIC_SUFFIX = Regex(
        "^(合集|精选|推荐|榜单|排行榜|排行|歌单|歌曲|" +
            "音乐|大全|串烧|top|hot|\\d{4}|第\\d+期|" +
            "vol\\d*)+$",
        RegexOption.IGNORE_CASE,
    )

    private fun normalizeTopicText(value: String): String =
        value.trim().trimStart('#', '＃')
            .lowercase()
            .replace(Regex("[\\s\\p{Punct}·・]+"), "")

    /**
     * fix265 歌名是否专题冒充：归一后包含任一专题
     * 词即剔（以专题词开头带任意后缀、或中间包含，
     * 如「热门歌曲2025精选」「抖音热歌D版」）；真歌
     * 名含专题词按用户口径一并剔，宁可漏显不留冒充
     * 条目。热门/抖音时长明确为 0（0:00，null 未知
     * 不算）同剔。
     */
    fun isTopicTitleMismatch(
        title: String, topicId: String,
        durationMs: Long? = null,
    ): Boolean {
        if (topicId !in setOf("hot", "douyin", "artists")) {
            return false
        }
        if (topicId != "artists" && durationMs == 0L) {
            return true
        }
        val t = normalizeTopicText(title)
        if (t.isEmpty()) return false
        return TOPIC_PHRASES.any { t.contains(it) }
    }

    /** fix265 热门歌手通用词黑名单（精确匹配，非
     * 真歌手条目）：DJ/VA/群星/佚名等；DJ某某等
     * 真名不误杀。只对 artists 生效。 */
    private val ARTIST_GENERIC_BLACKLIST = setOf(
        "dj", "va", "variousartists", "群星", "佚名",
        "未知歌手", "未知", "歌手", "华语群星",
        "欧美群星", "日韩群星",
    )

    /** fix265 人数式非歌手名：200万人/100万/3000人/
     * 二百万人等纯数字或中文数+量词/人。 */
    private val ARTIST_HEADCOUNT = Regex(
        "^(\\d+(\\.\\d+)?(万|亿|千|百)(人|位|名|粉丝|听众)?" +
            "|\\d+(人|位歌手|名歌手|粉丝|听众)" +
            "|[一二三四五六七八九十百千万亿]+人)$")

    /**
     * 歌手名是否专题冒充/非歌手条目：专题词冒充
     * （歌手=「热门歌曲」）三专题都清名；通用词
     * 黑名单与人数式只对热门歌手剔（热门/抖音歌
     * 名真实时不因歌手名删歌）。真歌手不误杀：
     * DJ某某、2NE1、5566、五月天、热门乐队保留。
     */
    fun isTopicArtistMismatch(
        artist: String, topicId: String,
    ): Boolean {
        if (topicId !in setOf("hot", "douyin", "artists")) {
            return false
        }
        val a = normalizeTopicText(artist)
        if (a.isEmpty()) return false
        if (TOPIC_PHRASES.any { phrase ->
                a == phrase || (a.startsWith(phrase) &&
                    TOPIC_GENERIC_SUFFIX.matches(
                        a.removePrefix(phrase)))
            }) return true
        if (topicId != "artists") return false
        return a in ARTIST_GENERIC_BLACKLIST ||
            ARTIST_HEADCOUNT.matches(a)
    }

    /**
     * fix263 专题封面回填：同一首歌（歌名+歌手归一
     * 相同）在任一插件结果里有封面，就给无封面的
     * 同曲条目补上自己的封面；真无封面才首字占位。
     * 热门歌曲/抖音热歌各插件自带封面故正常，每日
     * 推荐/新歌速递/经典老歌先到插件常返回无封面
     * 条目、其余插件同曲有封面，旧口径不回填致
     * 除首曲外全是首字占位。纯逻辑单测覆盖。
     */
    fun <T> backfillCovers(
        items: List<T>,
        titleOf: (T) -> String,
        artistOf: (T) -> String,
        coverOf: (T) -> String?,
        withCover: (T, String) -> T,
    ): List<T> {
        fun norm(v: String) = v.lowercase()
            .replace(Regex("[\\s\\p{Punct}]+"), "")
        val bySong = HashMap<String, String>()
        val byTitle = HashMap<String, String>()
        for (item in items) {
            val cover = coverOf(item)
                ?.takeIf { it.isNotBlank() } ?: continue
            val title = norm(titleOf(item))
            if (title.isEmpty()) continue
            bySong.putIfAbsent(
                title + "|" + norm(artistOf(item)), cover)
            // 歌名唯一对应一张封面时才允许按歌名回填，
            // 同名不同封面（不同歌手）不猜
            val prev = byTitle[title]
            if (prev == null) byTitle[title] = cover
            else if (prev != cover) byTitle[title] = ""
        }
        return items.map { item ->
            if (!coverOf(item).isNullOrBlank()) item
            else {
                val title = norm(titleOf(item))
                val cover = bySong[
                    title + "|" + norm(artistOf(item))]
                    ?: byTitle[title]?.takeIf { it.isNotEmpty() }
                if (cover == null) item
                else withCover(item, cover)
            }
        }
    }

    /**
     * fix263 热门歌手两级：一级歌手列表（歌手名+
     * 头像封面+热门歌数，出现次数多者在前），点
     * 歌手进二级其热门歌列表；不再歌手与歌曲混排。
     * 头像取该歌手首曲封面，无封面首字占位。
     */
    fun <T> artistGroups(
        items: List<T>,
        artistOf: (T) -> String,
        coverOf: (T) -> String?,
    ): List<TopicArtistGroupUi> {
        val order = LinkedHashMap<String, TopicArtistGroupUi>()
        for (item in items) {
            val name = artistOf(item).trim()
            if (name.isEmpty()) continue
            val prev = order[name]
            order[name] = TopicArtistGroupUi(
                name = name,
                coverUrl = prev?.coverUrl
                    ?: coverOf(item)?.takeIf { it.isNotBlank() },
                trackCount = (prev?.trackCount ?: 0) + 1,
            )
        }
        return order.values.sortedWith(
            compareByDescending<TopicArtistGroupUi> {
                it.trackCount
            }.thenBy { it.name })
    }

    fun <T> groupByArtist(
        items: List<T>, artistOf: (T) -> String,
    ): List<T> {
        val counts = items.groupingBy {
            artistOf(it).trim()
        }.eachCount()
        return items.withIndex().sortedWith(
            compareByDescending<IndexedValue<T>> {
                counts[artistOf(it.value).trim()] ?: 0
            }.thenBy { artistOf(it.value).trim() }
                .thenBy { it.index },
        ).map { it.value }
    }
}


/**
 * fix265 专题随机动态封面记忆：进程内记住每专题
 * 上次随机封面，下次打开详情/横幅轮到时避开同张
 * （池中仅一张时只能同张）；详情与横幅共用。
 */
object TopicRandomCoverMemory {
    private val lastByTopic = mutableMapOf<String, String>()

    fun pick(topicId: String, covers: List<String>): String? {
        val pool = covers.filter { it.isNotBlank() }.distinct()
        if (pool.isEmpty()) return null
        val last = lastByTopic[topicId]
        val chosen = pool.filter { it != last }
            .randomOrNull() ?: pool.first()
        lastByTopic[topicId] = chosen
        return chosen
    }
}

/**
 * fix264 专题自制固定封面：程序化绘制（渐变+几何
 * 母题+专题字），六专题各有区分，不借第一首歌
 * 封面、不用 emoji。每日推荐=日出、新歌速递=星芒、
 * 热门歌曲=火焰、热门歌手=话筒、抖音热歌=音符、
 * 经典老歌=黑胶；NAS 自定义按名哈希配色+首字。
 * showLabel=false 时只绘母题（横幅背景图用，标题
 * 文案已在横幅上不重复）。
 */
@Composable
fun TopicCoverArt(
    topicId: String,
    word: String,
    modifier: Modifier = Modifier,
    showLabel: Boolean = true,
) {
    val palette = when (topicId) {
        "daily" -> Color(0xFFF2994A) to Color(0xFFB84A2B)
        "new" -> Color(0xFF2FBF9B) to Color(0xFF14665A)
        "hot" -> Color(0xFFE5484D) to Color(0xFF7A1F3D)
        "artists" -> Color(0xFF9B6DD6) to Color(0xFF4A2E7A)
        "douyin" -> Color(0xFF3E7CB1) to Color(0xFF1D3557)
        "classic" -> Color(0xFFB08D57) to Color(0xFF5C4633)
        else -> {
            val hues = listOf(
                Color(0xFF274B73) to Color(0xFF13263F),
                Color(0xFF1E6E5C) to Color(0xFF0F3A30),
                Color(0xFF6E4A8A) to Color(0xFF37224D),
                Color(0xFF8A5A2B) to Color(0xFF4A2E12),
                Color(0xFF7A2E4D) to Color(0xFF3F1628),
            )
            hues[Math.floorMod(word.hashCode(), hues.size)]
        }
    }
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                listOf(palette.first, palette.second))),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = if (showLabel) h * 0.42f else h / 2f
            val u = minOf(w, h) / 100f
            val ink = Color.White.copy(alpha = 0.92f)
            val faint = Color.White.copy(alpha = 0.18f)
            // 背景装饰圆（右上/左下，低透明不抢母题）
            drawCircle(faint, radius = 34f * u,
                center = Offset(w * 0.88f, h * 0.10f))
            drawCircle(faint, radius = 22f * u,
                center = Offset(w * 0.06f, h * 0.92f))
            when (topicId) {
                "daily" -> {
                    // 日出：半圆太阳+地平线+放射线
                    drawArc(ink, startAngle = 180f,
                        sweepAngle = 180f, useCenter = true,
                        topLeft = Offset(cx - 20f * u,
                            cy - 20f * u),
                        size = androidx.compose.ui.geometry
                            .Size(40f * u, 40f * u))
                    drawLine(ink, Offset(cx - 30f * u, cy),
                        Offset(cx + 30f * u, cy),
                        strokeWidth = 4f * u,
                        cap = StrokeCap.Round)
                    for (angle in listOf(-60f, -30f, 0f,
                        30f, 60f)) {
                        val rad = Math.toRadians(
                            (angle - 90f).toDouble())
                        drawLine(ink,
                            Offset(cx + (26f * u *
                                kotlin.math.cos(rad)).toFloat(),
                                cy + (26f * u *
                                    kotlin.math.sin(rad))
                                    .toFloat()),
                            Offset(cx + (34f * u *
                                kotlin.math.cos(rad)).toFloat(),
                                cy + (34f * u *
                                    kotlin.math.sin(rad))
                                    .toFloat()),
                            strokeWidth = 4f * u,
                            cap = StrokeCap.Round)
                    }
                }
                "new" -> {
                    // 星芒：四角星路径+小圆点
                    val star = Path().apply {
                        moveTo(cx, cy - 30f * u)
                        lineTo(cx + 6f * u, cy - 6f * u)
                        lineTo(cx + 30f * u, cy)
                        lineTo(cx + 6f * u, cy + 6f * u)
                        lineTo(cx, cy + 30f * u)
                        lineTo(cx - 6f * u, cy + 6f * u)
                        lineTo(cx - 30f * u, cy)
                        lineTo(cx - 6f * u, cy - 6f * u)
                        close()
                    }
                    drawPath(star, ink)
                    drawCircle(ink, 4f * u,
                        Offset(cx + 26f * u, cy - 24f * u))
                    drawCircle(ink, 3f * u,
                        Offset(cx - 28f * u, cy + 18f * u))
                }
                "hot" -> {
                    // 火焰：外焰贝塞尔+内焰
                    val flame = Path().apply {
                        moveTo(cx, cy - 32f * u)
                        cubicTo(cx + 18f * u, cy - 12f * u,
                            cx + 24f * u, cy + 2f * u,
                            cx + 20f * u, cy + 16f * u)
                        cubicTo(cx + 15f * u, cy + 30f * u,
                            cx - 15f * u, cy + 30f * u,
                            cx - 20f * u, cy + 16f * u)
                        cubicTo(cx - 24f * u, cy + 2f * u,
                            cx - 10f * u, cy - 8f * u,
                            cx - 6f * u, cy - 18f * u)
                        cubicTo(cx - 2f * u, cy - 10f * u,
                            cx + 2f * u, cy - 8f * u,
                            cx, cy - 32f * u)
                        close()
                    }
                    drawPath(flame, ink)
                    drawCircle(palette.first, 9f * u,
                        Offset(cx, cy + 14f * u))
                }
                "artists" -> {
                    // 话筒：圆角筒身+弧形支架+底座
                    drawRoundRect(ink,
                        topLeft = Offset(cx - 10f * u,
                            cy - 30f * u),
                        size = androidx.compose.ui.geometry
                            .Size(20f * u, 34f * u),
                        cornerRadius = CornerRadius(
                            10f * u, 10f * u))
                    drawArc(ink, startAngle = 0f,
                        sweepAngle = 180f, useCenter = false,
                        topLeft = Offset(cx - 20f * u,
                            cy - 18f * u),
                        size = androidx.compose.ui.geometry
                            .Size(40f * u, 40f * u),
                        style = Stroke(width = 4f * u,
                            cap = StrokeCap.Round))
                    drawLine(ink, Offset(cx, cy + 22f * u),
                        Offset(cx, cy + 30f * u),
                        strokeWidth = 4f * u,
                        cap = StrokeCap.Round)
                    drawLine(ink,
                        Offset(cx - 14f * u, cy + 30f * u),
                        Offset(cx + 14f * u, cy + 30f * u),
                        strokeWidth = 4f * u,
                        cap = StrokeCap.Round)
                }
                "douyin" -> {
                    // 音符：双音符头椭圆+符干+连梁
                    drawOval(ink,
                        topLeft = Offset(cx - 28f * u,
                            cy + 12f * u),
                        size = androidx.compose.ui.geometry
                            .Size(20f * u, 15f * u))
                    drawOval(ink,
                        topLeft = Offset(cx + 10f * u,
                            cy + 4f * u),
                        size = androidx.compose.ui.geometry
                            .Size(20f * u, 15f * u))
                    drawLine(ink,
                        Offset(cx - 9f * u, cy + 18f * u),
                        Offset(cx - 9f * u, cy - 24f * u),
                        strokeWidth = 4.5f * u,
                        cap = StrokeCap.Round)
                    drawLine(ink,
                        Offset(cx + 29f * u, cy + 10f * u),
                        Offset(cx + 29f * u, cy - 32f * u),
                        strokeWidth = 4.5f * u,
                        cap = StrokeCap.Round)
                    drawLine(ink,
                        Offset(cx - 11f * u, cy - 26f * u),
                        Offset(cx + 31f * u, cy - 34f * u),
                        strokeWidth = 8f * u,
                        cap = StrokeCap.Round)
                }
                "classic" -> {
                    // 黑胶：外圆+纹路环+中心标+轴孔
                    drawCircle(Color(0xFF1C1C22), 30f * u,
                        Offset(cx, cy))
                    drawCircle(faint, 23f * u,
                        Offset(cx, cy),
                        style = Stroke(width = 1.6f * u))
                    drawCircle(faint, 17f * u,
                        Offset(cx, cy),
                        style = Stroke(width = 1.6f * u))
                    drawCircle(ink, 10f * u, Offset(cx, cy))
                    drawCircle(palette.second, 3f * u,
                        Offset(cx, cy))
                }
                else -> {
                    // NAS 自定义：同心圆母题，字在下方标签
                    drawCircle(faint, 28f * u,
                        Offset(cx, cy),
                        style = Stroke(width = 5f * u))
                    drawCircle(ink, 12f * u, Offset(cx, cy))
                }
            }
        }
        if (showLabel) {
            Text(
                word,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(
                    Alignment.BottomCenter)
                    .padding(horizontal = 6.dp,
                        vertical = 8.dp),
            )
        }
    }
}

/**
 * fix261/fix262 NAS 专题 banner：横向分页自动滚动
 * （3.5 秒一页循环），手指按住/滑动时暂停、松开恢复；
 * 点 banner 进专题详情页（封面+文案+歌曲列表），
 * 不进搜索结果。宽度模式方卡/横卡/全幅可选，
 * 默认全幅，与歌单方卡、MV 横卡递进。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverTopicBanner(
    state: DiscoverUiState,
    widthMode: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.FULL,
    // fix264 横幅封面来源/展示（设置›发现页›专题横幅）
    coverSource: com.musicfusion.app.settings
        .TopicBannerCoverSource =
        com.musicfusion.app.settings.TopicBannerCoverSource
            .TOPIC_ART,
    coverDisplay: com.musicfusion.app.settings
        .TopicBannerCoverDisplay =
        com.musicfusion.app.settings.TopicBannerCoverDisplay
            .THUMBNAIL,
    onPick: (DiscoverBanner) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    val banners = DiscoverBannerLogic.banners(
        state.customSuggestWords)
    if (banners.isEmpty()) return
    val pagerState = rememberPagerState(
        pageCount = { banners.size })
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    // fix261 自动滚动：按住暂停，滑动中也暂停
    // isScrollInProgress 不能作 key：动画一开始它变 true
    // 会取消正在跑的 animateScrollToPage 自身
    androidx.compose.runtime.LaunchedEffect(
        pressed, banners.size) {
        if (pressed || banners.size <= 1) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(3_500)
            if (pagerState.isScrollInProgress) continue
            val next = (pagerState.currentPage + 1) % banners.size
            pagerState.animateScrollToPage(next)
        }
    }
    val gradients = listOf(
        Color(0xFF274B73) to Color(0xFF13263F),
        Color(0xFF1E6E5C) to Color(0xFF0F3A30),
        Color(0xFF6E4A8A) to Color(0xFF37224D),
        Color(0xFF8A5A2B) to Color(0xFF4A2E12),
        Color(0xFF7A2E4D) to Color(0xFF3F1628),
        Color(0xFF2E5A7A) to Color(0xFF16303F),
    )
    // fix262 banner 宽度模式：方卡约半幅/横卡四分之三/
    // 全幅（默认）；高度随模式，方卡更高近方形
    val widthFraction = when (widthMode) {
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.SQUARE -> 0.48f
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.WIDE -> 0.76f
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.FULL -> 1f
    }
    val bannerHeight = when (widthMode) {
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.SQUARE -> 132.dp
        else -> 96.dp
    }
    Column(verticalArrangement =
        Arrangement.spacedBy(tokens.chipSpacing)) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxWidth(widthFraction)
                .height(bannerHeight),
        ) { page ->
            val banner = banners[page]
            val gradient = gradients[page % gradients.size]
            // fix264 横幅封面：来源=专题封面图（自制图）
            // 或第一首歌封面（上次打开专题缓存，无缓存
            // 回落专题图不空白）；展示=方块缩略图（默认）
            // 或整幅背景图+暗罩
            // fix265 随机动态：横幅分页轮到该专题时从
            // 缓存封面池随机同步列表一首歌封面（避开
            // 上次同张，停留不跳变）；无池回落缓存首曲，
            // 再无回落专题图
            var randomCover by remember(banner.id) {
                mutableStateOf<String?>(null)
            }
            val isCurrentPage = pagerState.currentPage == page
            val latestPool = androidx.compose.runtime
                .rememberUpdatedState(
                    state.topicCoverPools[banner.id].orEmpty())
            androidx.compose.runtime.LaunchedEffect(
                isCurrentPage, coverSource) {
                if (isCurrentPage && coverSource ==
                    com.musicfusion.app.settings
                        .TopicBannerCoverSource.RANDOM_TRACK) {
                    randomCover = TopicRandomCoverMemory.pick(
                        banner.id, latestPool.value)
                }
            }
            val firstCover = when (coverSource) {
                com.musicfusion.app.settings
                    .TopicBannerCoverSource.FIRST_TRACK ->
                    state.topicFirstCovers[banner.id]
                        ?.takeIf { it.isNotBlank() }
                com.musicfusion.app.settings
                    .TopicBannerCoverSource.RANDOM_TRACK ->
                    randomCover
                        ?: state.topicFirstCovers[banner.id]
                            ?.takeIf { it.isNotBlank() }
                else -> null
            }
            val asBackground = coverDisplay ==
                com.musicfusion.app.settings
                    .TopicBannerCoverDisplay.BACKGROUND
            Box(
                modifier = Modifier.fillMaxSize()
                    .clip(RoundedCornerShape(tokens.cardRadius))
                    .background(Brush.linearGradient(
                        listOf(gradient.first, gradient.second)))
                    .border(1.dp, tokens.songCardBorderColor,
                        RoundedCornerShape(tokens.cardRadius))
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                    ) { onPick(banner) },
            ) {
                if (asBackground) {
                    if (firstCover != null) {
                        CoverImage(
                            CoverSource(firstCover), banner.word,
                            56.dp, corner = 0.dp,
                            modifier = Modifier.fillMaxSize(),
                            fillParent = true,
                        )
                    } else {
                        TopicCoverArt(
                            banner.id, banner.word,
                            modifier = Modifier.fillMaxSize(),
                            showLabel = false,
                        )
                    }
                    // 背景图暗色渐变罩：标题文案对比保底
                    Box(
                        modifier = Modifier.fillMaxSize()
                            .background(Brush.horizontalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.55f),
                                    Color.Black.copy(alpha = 0.15f),
                                ))),
                    )
                }
                Box(
                    modifier = Modifier.fillMaxSize()
                        .padding(horizontal = 16.dp,
                            vertical = 12.dp),
                ) {
                if (!asBackground) {
                    if (firstCover != null) {
                        CoverImage(
                            CoverSource(firstCover), banner.word,
                            56.dp, corner = tokens.cardRadius,
                            modifier = Modifier.align(
                                Alignment.CenterStart),
                        )
                    } else {
                        TopicCoverArt(
                            banner.id, banner.word,
                            modifier = Modifier.size(56.dp)
                                .align(Alignment.CenterStart)
                                .clip(RoundedCornerShape(
                                    tokens.cardRadius)),
                            showLabel = false,
                        )
                    }
                }
                Column(
                    modifier = Modifier.align(Alignment.CenterStart)
                        .padding(
                            start = if (asBackground) 0.dp
                                else 68.dp,
                            end = 56.dp),
                    verticalArrangement =
                        Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        banner.word,
                        fontSize = tokens.sectionTitleSize,
                        fontWeight = FontWeight.Bold,
                        color = Color.White, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        banner.copy,
                        fontSize = tokens.captionSize,
                        color = Color.White.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "专题 ›",
                    fontSize = tokens.captionSize,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .background(
                            Color.Black.copy(alpha = 0.35f),
                            RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                }
            }
        }
        // 页码圆点：当前页实心放大
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
        ) {
            banners.indices.forEach { index ->
                Box(
                    modifier = Modifier.padding(horizontal = 3.dp)
                        .size(if (index == pagerState.currentPage)
                            8.dp else 6.dp)
                        .clip(CircleShape)
                        .background(
                            if (index == pagerState.currentPage)
                                tokens.primary
                            else tokens.onSurfaceMuted
                                .copy(alpha = 0.4f)),
                )
            }
        }
    }
}

/**
 * fix258小修 搜索类型行（单曲/专辑/作者/歌单/MV）：
 * 独立搜索页与结果页同布局，都在搜索框上一行，
 * 五等分全显、选中态实底高亮，名称固定不拼计数。
 */
@Composable
private fun SearchTypeRow(
    selected: SearchResultTab,
    onSelect: (SearchResultTab) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        horizontalArrangement =
            Arrangement.spacedBy(tokens.chipSpacing),
        modifier = Modifier.fillMaxWidth()
            .padding(top = tokens.itemSpacing),
    ) {
        SearchResultTab.entries.forEach { entry ->
            FilterChip(
                modifier = Modifier.weight(1f),
                selected = selected == entry,
                onClick = { onSelect(entry) },
                colors = androidx.compose.material3
                    .FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tokens.primary,
                        selectedLabelColor = tokens.onPrimary,
                    ),
                label = {
                    Text(
                        entry.label,
                        fontSize = tokens.captionSize,
                        fontWeight = if (selected == entry)
                            FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1, softWrap = false,
                        textAlign = androidx.compose.ui
                            .text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
            )
        }
    }
}

/**
 * fix258小修 搜索一页三态（用户 2026-12-31 拍板合并）：
 * 类型行固定在搜索框上一行，类型选中态全程同一份
 * （VM searchTab）；空词态历史记录+快速搜索，输词态
 * 模糊联想，提交/点词/语音后同页下方五页签结果
 * （范围行在搜索框下）；返回键任一态直达发现页（fix264）；
 * 改词重搜不跳页。历史只放真正搜过的词，快速搜索放
 * MV 推荐/最近/收藏挑出的歌名歌手，不放分类词本身。
 */
private enum class SearchPageMode { HISTORY, SUGGEST, RESULTS }

@Composable
private fun SearchPage(
    state: DiscoverUiState,
    mode: SearchPageMode,
    onBack: () -> Unit,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
    onDeleteHistory: (String) -> Unit,
    onDeleteHistories: (Set<String>) -> Unit = { words ->
        words.forEach(onDeleteHistory)
    },
    onClearHistory: () -> Unit,
    onNasStatusClick: () -> Unit = {},
    onScopeChange: (DiscoverScope) -> Unit = {},
    onSearchPluginFilterChange: (String?) -> Unit = {},
    onSearchTabChange: (SearchResultTab) -> Unit = {},
    onOpenSearchAlbum: (SearchAlbumCardUi) -> Unit = {},
    onOpenSearchArtist: (SearchArtistCardUi) -> Unit = {},
    onOpenSearchPlaylist: (Int) -> Unit = {},
    onPlaySearchMv: (Int) -> Unit = {},
    onToggleSource: (String) -> Unit = {},
    onLoadMore: () -> Unit = {},
    onPlay: (MergedTrackUi, Int) -> Unit = { _, _ -> },
    onPlayMv: (MergedTrackUi, Int) -> Unit = { _, _ -> },
    onKaraoke: (MergedTrackUi) -> Unit = {},
    onPerform: (MergedTrackUi) -> Unit = {},
    onDownload: (MergedTrackUi, DownloadTarget) -> Unit =
        { _, _ -> },
    onEnqueue: (MergedTrackUi) -> Unit = {},
    onFavorite: (MergedTrackUi) -> Unit = {},
    onAddToPlaylist: (MergedTrackUi) -> Unit = {},
    miniPlayerVisible: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    androidx.activity.compose.BackHandler { onBack() }
    val focusRequester = remember {
        androidx.compose.ui.focus.FocusRequester()
    }
    val initialMode = remember { mode }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (initialMode != SearchPageMode.RESULTS) {
            runCatching { focusRequester.requestFocus() }
        }
    }
    Column(
        modifier = Modifier.fillMaxSize()
            .themeGlowBackground(tokens)
            .padding(
                start = tokens.screenPadding,
                top = tokens.screenPadding,
                end = tokens.screenPadding,
            ),
    ) {
        GreetingNasRow(state.nasState, onNasStatusClick)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("‹ 返回", fontSize = tokens.bodySize)
            }
            Text(
                if (mode == SearchPageMode.RESULTS)
                    "「${state.keyword.trim()}」搜索结果"
                else "搜索",
                fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.SemiBold,
                color = tokens.onBackground, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        // 类型行固定搜索框上一行，三态共用同一选中态
        SearchTypeRow(state.searchTab, onSearchTabChange)
        OutlinedTextField(
            value = state.keyword,
            onValueChange = onKeywordChange,
            placeholder = { Text("搜索歌曲、歌手、歌单") },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
                .padding(top = tokens.itemSpacing)
                .focusRequester(
                    focusRequester),
            keyboardOptions =
                androidx.compose.foundation.text.KeyboardOptions(
                    imeAction =
                        androidx.compose.ui.text.input.ImeAction.Search,
                ),
            keyboardActions =
                androidx.compose.foundation.text.KeyboardActions(
                    onSearch = {
                        if (state.keyword.isNotBlank()) onSearch()
                    },
                ),
            trailingIcon = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state.keyword.isNotEmpty()) {
                        TextButton(onClick = { onKeywordChange("") }) {
                            Text("×", fontSize = 20.sp,
                                color = tokens.onSurfaceMuted)
                        }
                    }
                    VoiceSearchButton(prompt = "说出歌名或歌手") { text ->
                        onKeywordChange(text); onSearch()
                    }
                    TextButton(onClick = {
                        if (state.keyword.isNotBlank()) onSearch()
                    }) { Text("搜索") }
                }
            },
        )
        if (mode == SearchPageMode.RESULTS) {
            SearchResultsContent(
                state = state,
                onScopeChange = onScopeChange,
                onSearchPluginFilterChange =
                    onSearchPluginFilterChange,
                onOpenSearchAlbum = onOpenSearchAlbum,
                onOpenSearchArtist = onOpenSearchArtist,
                onOpenSearchPlaylist = onOpenSearchPlaylist,
                onPlaySearchMv = onPlaySearchMv,
                onToggleSource = onToggleSource,
                onLoadMore = onLoadMore,
                onPlay = onPlay,
                onPlayMv = onPlayMv,
                onKaraoke = onKaraoke,
                onPerform = onPerform,
                onDownload = onDownload,
                onEnqueue = onEnqueue,
                onFavorite = onFavorite,
                onAddToPlaylist = onAddToPlaylist,
                miniPlayerVisible = miniPlayerVisible,
            )
        } else {
            SearchHistoryContent(
                state = state,
                mode = mode,
                onKeywordChange = onKeywordChange,
                onSearch = onSearch,
                onDeleteHistory = onDeleteHistory,
                onDeleteHistories = onDeleteHistories,
                onClearHistory = onClearHistory,
            )
        }
    }
}

/** 一页三态之历史/联想区：空词历史+快速，输词联想。 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    ExperimentalFoundationApi::class)
@Composable
private fun SearchHistoryContent(
    state: DiscoverUiState,
    mode: SearchPageMode,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
    onDeleteHistory: (String) -> Unit,
    onDeleteHistories: (Set<String>) -> Unit = { words ->
        words.forEach(onDeleteHistory)
    },
    onClearHistory: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    // fix258小修 存量历史显示过滤分类词（含热门·前缀）
    val history = SearchSuggestLogic.sanitizeHistory(
        state.searchHistory, state.customSuggestWords)
    // fix260 历史删除态：长按任意历史词或「清空历史」
    // 进入；×单删+勾选批量删除，清空全部二次确认；
    // 平时点词带入搜索
    var historyDeleteMode by remember { mutableStateOf(false) }
    var historySelected by remember {
        mutableStateOf<Set<String>>(emptySet())
    }
    var confirmClearHistory by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(history.isEmpty()) {
        if (history.isEmpty()) {
            historyDeleteMode = false
            historySelected = emptySet()
        }
    }
    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("清空全部搜索历史？") },
            text = { Text("清空后不能恢复，快速搜索不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearHistory = false
                    historyDeleteMode = false
                    historySelected = emptySet()
                    onClearHistory()
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = {
                    confirmClearHistory = false
                }) { Text("取消") }
            },
        )
    }
    val quickPicks = SearchSuggestLogic.quickPicks(
        state.mvRecommendations.flatMap {
            listOf(it.title, it.artistText)
        } + state.recentTracks.map { it.title } +
            state.favoriteTracks.map { it.title },
    )
    Column(
        modifier = Modifier.fillMaxWidth()
            .padding(top = tokens.itemSpacing)
            .verticalScroll(rememberScrollState()),
        verticalArrangement =
            Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        if (mode == SearchPageMode.SUGGEST) {
            val suggestions = SearchSuggestLogic.suggest(
                history, state.keyword, quickPicks,
                includeHot = false,
            )
            if (suggestions.isNotEmpty()) {
                Text(
                    "联想",
                    fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = tokens.onSurfaceMuted,
                )
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    suggestions.forEach { word ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                onKeywordChange(word); onSearch()
                            },
                            label = {
                                Text(word,
                                    fontSize = tokens.captionSize,
                                    maxLines = 1, softWrap = false)
                            },
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "历史记录",
                    fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = tokens.onSurfaceMuted,
                )
                if (history.isNotEmpty()) {
                    if (historyDeleteMode) {
                        Row {
                            TextButton(
                                onClick = {
                                    onDeleteHistories(
                                        historySelected)
                                    historySelected = emptySet()
                                },
                                enabled =
                                    historySelected.isNotEmpty(),
                            ) {
                                Text(
                                    "删除所选" +
                                        "（${historySelected.size}）",
                                    fontSize = tokens.captionSize)
                            }
                            TextButton(onClick = {
                                confirmClearHistory = true
                            }) {
                                Text("清空",
                                    fontSize = tokens.captionSize)
                            }
                            TextButton(onClick = {
                                historyDeleteMode = false
                                historySelected = emptySet()
                            }) {
                                Text("完成",
                                    fontSize = tokens.captionSize)
                            }
                        }
                    } else {
                        Text(
                            "清空历史",
                            fontSize = tokens.captionSize,
                            color = tokens.primary,
                            modifier = Modifier
                                .combinedClickable(
                                    onClick = {
                                        confirmClearHistory = true
                                    },
                                    onLongClick = {
                                        historyDeleteMode = true
                                    },
                                )
                                .padding(
                                    horizontal = 12.dp,
                                    vertical = 8.dp),
                        )
                    }
                }
            }
            if (history.isEmpty()) {
                Text(
                    "还没有搜索记录",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            } else {
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    history.forEach { word ->
                        val selected = word in historySelected
                        Row(
                            verticalAlignment =
                                Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (historyDeleteMode &&
                                        selected)
                                        tokens.primary.copy(
                                            alpha = 0.18f)
                                    else tokens.songCardBackground)
                                .border(
                                    1.dp,
                                    if (historyDeleteMode &&
                                        selected) tokens.primary
                                    else tokens.outline.copy(
                                        alpha = 0.5f),
                                    RoundedCornerShape(999.dp))
                                .combinedClickable(
                                    onClick = {
                                        if (historyDeleteMode) {
                                            historySelected =
                                                if (selected)
                                                    historySelected -
                                                        word
                                                else historySelected +
                                                    word
                                        } else {
                                            onKeywordChange(word)
                                            onSearch()
                                        }
                                    },
                                    onLongClick = {
                                        historyDeleteMode = true
                                        historySelected =
                                            historySelected + word
                                    },
                                )
                                .padding(
                                    horizontal = 12.dp,
                                    vertical = 8.dp),
                        ) {
                            if (historyDeleteMode) {
                                Text(
                                    if (selected) "☑ " else "☐ ",
                                    fontSize = tokens.captionSize,
                                    color = tokens.primary,
                                )
                            }
                            Text(word,
                                fontSize = tokens.captionSize,
                                maxLines = 1, softWrap = false)
                            if (historyDeleteMode) {
                                Text(" ×",
                                    fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted,
                                    modifier = Modifier
                                        .clickable {
                                            historySelected =
                                                historySelected - word
                                            onDeleteHistory(word)
                                        }
                                        .padding(4.dp))
                            }
                        }
                    }
                }
            }
            if (quickPicks.isNotEmpty()) {
                Text(
                    "快速搜索",
                    fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium,
                    color = tokens.onSurfaceMuted,
                )
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    quickPicks.forEach { word ->
                        FilterChip(
                            selected = false,
                            onClick = {
                                onKeywordChange(word); onSearch()
                            },
                            label = {
                                Text(word,
                                    fontSize = tokens.captionSize,
                                    maxLines = 1, softWrap = false)
                            },
                        )
                    }
                }
            }
        }
    }
}

/** fix170 曲目收藏态：recordingId 或在线物化 id 任一命中。 */
fun MergedTrackUi.isFavoriteIn(favoriteIds: Set<String>): Boolean =
    (recordingId != null && recordingId in favoriteIds) ||
        sources.any { "online:" + it.locator in favoriteIds }

/** 榜单卡（插件名 + 榜名 + 封面），点按进集合详情页。 */
data class ChartCardUi(
    val key: String,
    val pluginName: String,
    val chartTitle: String,
    val coverUrl: String? = null,
)

/** MV 推荐卡（点卡直接播 MV，与 MV 页共用候选取链）。 */
data class MvCardUi(
    val key: String,
    val pluginName: String,
    val title: String,
    val artistText: String,
    val coverUrl: String?,
    val durationText: String,
    val playCountText: String = "",
)

/**
 * 集合详情页状态（推荐歌单/榜单/我的收藏/本地歌曲/我的歌单共用）：
 * 头图/标题/来源/简介 + 歌曲分页全量；本地集合 rows 保留供
 * playLocal 队列组装，在线集合 rows 为空走 playQueue。
 */
/** fix263 热门歌手一级列表项（歌手名+头像+热门歌数）。 */
data class TopicArtistGroupUi(
    val name: String,
    val coverUrl: String?,
    val trackCount: Int,
)

data class CollectionDetailUi(
    val title: String,
    val coverUrl: String?,
    val sourceLabel: String,
    val description: String?,
    /** fix109 作者/播放量等统计（卡片精简后移详情；无数据 null 不占位）。 */
    val metaText: String? = null,
    val tracks: List<MergedTrackUi> = emptyList(),
    val rows: List<RecordingRow> = emptyList(),
    val loading: Boolean = true,
    val hasMore: Boolean = false,
    val message: String? = null,
    /** 可收藏为本地歌单（在线歌单/榜单为 true，本地集合为 false）。 */
    val collectable: Boolean = false,
    /** fix106 详情加载失败/超时（明示重试，不静默 0 首）。 */
    val failed: Boolean = false,
    /** fix263 热门歌手两级：一级歌手列表（空=普通
     * 歌曲列表详情；非空先列歌手，点歌手看其热门歌）。 */
    val artistGroups: List<TopicArtistGroupUi> = emptyList(),
    /** fix263 每日推荐卡第二行只显歌手（不带专辑/
     * 时长与专题词占位），第一行歌名。 */
    val artistOnlySubtitle: Boolean = false,
    /** fix264 专题详情 id（null=普通歌单/榜单/本地详情，
     * 专题封面自定义只对专题生效）。 */
    val topicId: String? = null,
)

/** 推荐歌单卡（插件名 + 歌单名 + 封面 + 播放量文案）。 */
data class PlaylistCardUi(
    val key: String,
    val pluginName: String,
    val title: String,
    val coverUrl: String?,
    val playCountText: String?,
)

/** fix248 专辑页签卡：单曲结果按专辑+作者+来源聚合（不跨源合并）。 */
data class SearchAlbumCardUi(
    val album: String,
    val artistText: String,
    /** 来源印戳名（在线=插件名，本地/NAS=范围名）。 */
    val sourceLabel: String,
    /** 在线插件名（点开按专辑名向该插件再搜）；本地/NAS 为 null。 */
    val pluginName: String?,
    val coverUrl: String?,
    /** 本次结果中该专辑已搜到的曲目数（非专辑总曲目数）。 */
    val foundTrackCount: Int,
)

/** fix248 作者页签卡：单曲结果按作者+来源聚合（不跨源合并）。 */
data class SearchArtistCardUi(
    val artist: String,
    val sourceLabel: String,
    val pluginName: String?,
    val coverUrl: String?,
    val foundTrackCount: Int,
    val albumCount: Int,
)

/**
 * fix248 五页签纯逻辑（单测覆盖）：专辑/作者聚合、歌单
 * 标题匹配、能力明示文案。聚合只用真实单曲结果，按来源
 * 分条不合并，与单曲页签口径一致；无专辑名的曲目不进
 * 专辑页签、不编造。
 */
object SearchTabLogic {

    private fun norm(s: String): String =
        s.lowercase().replace(Regex("[\\s\\p{Punct}]+"), "")

    /** 专辑聚合：同专辑同作者同来源一条，曲目数多者靠前。 */
    fun deriveAlbums(
        tracks: List<MergedTrackUi>,
    ): List<SearchAlbumCardUi> {
        data class Acc(
            val album: String, val artistText: String,
            val sourceLabel: String, val pluginName: String?,
            var coverUrl: String?, val titles: MutableSet<String>,
        )
        val map = LinkedHashMap<String, Acc>()
        for (track in tracks) {
            val album = track.album?.trim().orEmpty()
            if (album.isEmpty()) continue
            for (src in track.sources) {
                val key = norm(album) + "|" +
                    norm(track.artistText) + "|" + src.label
                val acc = map.getOrPut(key) {
                    Acc(
                        album, track.artistText, src.label,
                        if (src.kind == BadgeKind.ONLINE) src.label
                        else null,
                        track.coverUrl, mutableSetOf(),
                    )
                }
                if (acc.coverUrl.isNullOrBlank())
                    acc.coverUrl = track.coverUrl
                acc.titles += norm(track.title)
            }
        }
        return map.values.map {
            SearchAlbumCardUi(
                album = it.album, artistText = it.artistText,
                sourceLabel = it.sourceLabel,
                pluginName = it.pluginName,
                coverUrl = it.coverUrl,
                foundTrackCount = it.titles.size,
            )
        }.sortedByDescending { it.foundTrackCount }
    }

    /** 作者聚合：每位作者每来源一条，曲目数多者靠前。 */
    fun deriveArtists(
        tracks: List<MergedTrackUi>,
    ): List<SearchArtistCardUi> {
        data class Acc(
            val artist: String, val sourceLabel: String,
            val pluginName: String?, var coverUrl: String?,
            val titles: MutableSet<String>,
            val albums: MutableSet<String>,
        )
        val map = LinkedHashMap<String, Acc>()
        for (track in tracks) {
            for (artist in track.artists) {
                val name = artist.trim()
                if (name.isEmpty()) continue
                for (src in track.sources) {
                    val key = norm(name) + "|" + src.label
                    val acc = map.getOrPut(key) {
                        Acc(
                            name, src.label,
                            if (src.kind == BadgeKind.ONLINE)
                                src.label else null,
                            track.coverUrl, mutableSetOf(),
                            mutableSetOf(),
                        )
                    }
                    if (acc.coverUrl.isNullOrBlank())
                        acc.coverUrl = track.coverUrl
                    acc.titles += norm(track.title)
                    track.album?.trim()?.takeIf { it.isNotEmpty() }
                        ?.let { acc.albums += norm(it) }
                }
            }
        }
        return map.values.map {
            SearchArtistCardUi(
                artist = it.artist, sourceLabel = it.sourceLabel,
                pluginName = it.pluginName,
                coverUrl = it.coverUrl,
                foundTrackCount = it.titles.size,
                albumCount = it.albums.size,
            )
        }.sortedByDescending { it.foundTrackCount }
    }

    /**
     * 歌单页签：已加载推荐歌单中标题/插件名匹配关键词的
     * 真实歌单（宿主无 sheet 类型搜索通道，明示见
     * [capabilityNote]，不冒充全量歌单搜索）。
     */
    fun matchPlaylists(
        playlists: List<PlaylistCardUi>, keyword: String,
    ): List<PlaylistCardUi> {
        val kw = norm(keyword)
        if (kw.isEmpty()) return emptyList()
        return playlists.filter {
            norm(it.title).contains(kw) ||
                norm(it.pluginName).contains(kw)
        }
    }

    /** PlaylistCardUi.key 首段为 playlistSources 下标。 */
    fun playlistSourceIndex(card: PlaylistCardUi): Int =
        card.key.substringBefore(':').toIntOrNull() ?: -1

    /**
     * 专辑/作者/歌单页签能力明示：声明了对应搜索类型的
     * 插件数如实报，但宿主暂未开放该类型搜索通道，结果
     * 来源如实说明，不拿聚合结果冒充类型搜索全量。
     */
    fun capabilityNote(
        tab: SearchResultTab,
        declaredTypeCounts: Map<String, Int>,
        keyword: String,
    ): String? = when (tab) {
        SearchResultTab.TRACKS, SearchResultTab.MV -> null
        SearchResultTab.ALBUMS -> {
            val declared = declaredTypeCounts["album"] ?: 0
            "以下专辑由本次单曲搜索结果按来源聚合" +
                if (declared > 0)
                    "（$declared 个插件声明了 album 搜索类型，" +
                        "宿主暂未开放该通道，点开按专辑名向" +
                        "来源插件再搜曲目）"
                else "（本次搜索插件均未声明 album 搜索类型，" +
                    "点开按专辑名向来源插件再搜曲目）"
        }
        SearchResultTab.ARTISTS -> {
            val declared = declaredTypeCounts["artist"] ?: 0
            "以下作者由本次单曲搜索结果按来源聚合" +
                if (declared > 0)
                    "（$declared 个插件声明了 artist 搜索类型，" +
                        "宿主暂未开放该通道，点开看该来源下" +
                        "作者的单曲，专辑切「专辑」页签看）"
                else "（本次搜索插件均未声明 artist 搜索类型，" +
                    "点开看该来源下作者的单曲，专辑切" +
                    "「专辑」页签看）"
        }
        SearchResultTab.PLAYLISTS -> {
            val declared = (declaredTypeCounts["sheet"] ?: 0) +
                (declaredTypeCounts["playlist"] ?: 0)
            "宿主暂未开放插件歌单（sheet）搜索类型" +
                (if (declared > 0)
                    "（$declared 个插件声明了该类型）" else "") +
                "，以下为已加载推荐歌单中标题匹配「" +
                keyword.trim() + "」的真实歌单，" +
                "不冒充全量歌单搜索"
        }
    }
}

/**
 * 发现页下载防重复键：同一首歌同一目标只允许一个在途提交
 * （歌曲本地与 MV 本地等不同目标可并行）。歌曲身份优先用来源
 * locator 集（归并后唯一），无来源时退回歌名/歌手/专辑/时长。
 */
internal fun discoverDownloadKey(
    track: MergedTrackUi,
    target: DownloadTarget,
): String {
    val trackKey = track.sources.map { it.locator }
        .filter { it.isNotBlank() }
        .takeIf { it.isNotEmpty() }?.joinToString(",")
        ?: listOf(track.title, track.artistText, track.album.orEmpty(),
            track.durationMs?.toString().orEmpty()).joinToString("|")
    return "$trackKey|${target.name}"
}

/**
 * 听歌识曲入口（fix70 确认原型）：53x27dp小胶囊与标题垂直居中，框内左侧五根
 * 歌声竖线以中间最高、两边对称递减，两道声波弧汇入右侧
 * 空心耳朵。律动仅轻微流动。
 */
@Composable
private fun RecognitionEntryIcon(color: Color) {
    val transition = rememberInfiniteTransition(label = "recognitionEntry")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1700, easing = LinearEasing),
            repeatMode = RepeatMode.Restart),
        label = "recognitionPhase")
    Canvas(modifier = Modifier.size(width = 53.dp, height = 27.dp)
        .semantics { contentDescription = "听歌识曲" }) {
        // 原型 1:1：胶囊 53x27，内 SVG viewBox 0 0 56 24 显示 35x15 居中，
        // 坐标等比映射（scale=35/56=15/24=0.625），路径照原型 SVG 原样。
        drawRoundRect(color = color.copy(alpha = 0.12f),
            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f))
        drawRoundRect(color = color.copy(alpha = 0.5f),
            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
            style = Stroke(width = 1.dp.toPx()))
        val scale = 35f / 56f
        val ox = (size.width - 35.dp.toPx()) / 2f
        val oy = (size.height - 15.dp.toPx()) / 2f
        fun x(v: Float) = ox + v * scale * density
        fun y(v: Float) = oy + v * scale * density
        val stroke = Stroke(width = 2f * scale * density, cap = StrokeCap.Round)
        // 五根对称竖线：M2.5 9.5v5 / M7 6.5v11 / M11.5 4v16 / M16 6.5v11 / M20.5 9.5v5
        val bars = listOf(
            2.5f to (9.5f to 14.5f), 7f to (6.5f to 17.5f),
            11.5f to (4f to 20f), 16f to (6.5f to 17.5f),
            20.5f to (9.5f to 14.5f))
        bars.forEachIndexed { i, (bx, ys) ->
            val wave = 0.85f + 0.15f * kotlin.math.sin(
                (phase * 2f * Math.PI - i * 0.8).toFloat())
            val cy = (ys.first + ys.second) / 2f
            val half = (ys.second - ys.first) / 2f * wave
            drawLine(color, Offset(x(bx), y(cy - half)),
                Offset(x(bx), y(cy + half)),
                strokeWidth = stroke.width, cap = StrokeCap.Round)
        }
        // 声波弧：M25 5.5Q30.5 12 25 18.5 / M31.5 8Q35 12 31.5 16
        listOf(Triple(25f, 30.5f, 5.5f), Triple(31.5f, 35f, 8f))
            .forEachIndexed { i, (ax, qx, ay) ->
                val alpha = 0.45f + 0.55f * (0.5f + 0.5f * kotlin.math.sin(
                    (phase * 2f * Math.PI - (5 + i) * 0.8).toFloat()))
                val arc = Path().apply {
                    moveTo(x(ax), y(ay))
                    quadraticBezierTo(x(qx), y(12f), x(ax), y(24f - ay))
                }
                drawPath(arc, color.copy(alpha = alpha), style = stroke)
            }
        // 空心耳朵：原型 g translate(33.5 1.2) scale(.9) 两条路径原样
        fun ex(v: Float) = x(33.5f + v * 0.9f)
        fun ey(v: Float) = y(1.2f + v * 0.9f)
        fun er(v: Float) = v * 0.9f * scale * density
        val earOuter = Path().apply {
            moveTo(ex(6f), ey(8.5f))
            // a6.5 6.5 0 1 1 13 0（上半圆）
            arcTo(Rect(ex(6f), ey(2f), ex(19f), ey(15f)), 180f, 180f, false)
            // c0 6-6 6-6 10
            cubicTo(ex(19f), ey(14.5f), ex(13f), ey(14.5f), ex(13f), ey(18.5f))
            // a3.5 3.5 0 1 1-7 0（下半圆）
            arcTo(Rect(ex(6f), ey(15f), ex(13f), ey(22f)), 0f, 180f, false)
        }
        drawPath(earOuter, color, style = stroke)
        val earInner = Path().apply {
            moveTo(ex(15f), ey(8.5f))
            // a2.5 2.5 0 0 0-5 0（上半圆，逆时针）
            arcTo(Rect(ex(10f), ey(6f), ex(15f), ey(11f)), 0f, -180f, false)
            lineTo(ex(10f), ey(9.5f))
            // a2 2 1 1 0 4（右半圆）
            arcTo(Rect(ex(8f), ey(9.5f), ex(12f), ey(13.5f)), -90f, 180f, false)
        }
        drawPath(earInner, color, style = stroke)
    }
}


@Composable
fun DiscoverScreen(
    state: DiscoverUiState,
    onKeywordChange: (String) -> Unit,
    onSearch: () -> Unit,
    /** fix258小修 独立搜索页预选页签搜索（停预选页签）。 */
    onSearchPreservingTab: () -> Unit = onSearch,
    /** fix257小修 搜索历史单删/清空。 */
    onDeleteSearchHistory: (String) -> Unit = {},
    onDeleteSearchHistories: (Set<String>) -> Unit = { words ->
        words.forEach(onDeleteSearchHistory)
    },
    onClearSearchHistory: () -> Unit = {},
    /** 返回发现态（清搜索，恢复继续听/榜单/最近播放）。 */
    onClearSearch: () -> Unit = {},
    onToggleSource: (String) -> Unit,
    onScopeChange: (DiscoverScope) -> Unit = {},
    /** 搜索结果在线插件子分类点选（null = 全部插件）。 */
    onSearchPluginFilterChange: (String?) -> Unit = {},
    /** fix248 五页签切换（VM 持有态，切 MV 页签懒加载真搜索）。 */
    onSearchTabChange: (SearchResultTab) -> Unit = {},
    /** fix248 专辑卡点开进曲目列表（复用集合详情）。 */
    onOpenSearchAlbum: (SearchAlbumCardUi) -> Unit = {},
    /** fix248 作者卡点开进其单曲列表（复用集合详情）。 */
    onOpenSearchArtist: (SearchArtistCardUi) -> Unit = {},
    /** fix248 歌单卡点开进曲目列表（下标=playlistSources）。 */
    onOpenSearchPlaylist: (Int) -> Unit = {},
    /** fix248 MV 页签卡点开进 MV 详情（下标=searchMvResults）。 */
    onPlaySearchMv: (Int) -> Unit = {},
    onPlay: (MergedTrackUi, Int) -> Unit,
    onDownload: (MergedTrackUi, DownloadTarget) -> Unit,
    /** 无可搜索插件时引导去「设置」导入 MusicFree 插件。 */
    onGoMine: () -> Unit = {},
    /** 听歌识曲入口（标题行右侧小尺寸波形图标，fix69）。 */
    onOpenRecognition: () -> Unit = {},
    /** MV预览开关（设置›界面与导航›发现页，关则隐藏 MV推荐）。 */
    mvPreviewEnabled: Boolean = true,
    /** fix262 专题 banner 锚点（设置›发现页，默认继续听上）。 */
    bannerAnchor: com.musicfusion.app.settings
        .DiscoverBannerAnchor =
        com.musicfusion.app.settings.DiscoverBannerAnchor
            .BEFORE_CONTINUE,
    /** fix262 点专题 banner 进详情页（不进搜索结果）。 */
    onOpenTopic: (DiscoverBanner) -> Unit = {},
    /** fix262 每段卡片宽度模式（设置›发现页，默认新递进）。 */
    cardWidthContinue: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.WIDE,
    cardWidthPlaylist: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.SQUARE,
    cardWidthMv: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.WIDE,
    cardWidthChart: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.SQUARE,
    cardWidthBanner: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.FULL,
    /** fix264 专题封面自定义（设置›发现页›专题横幅）。 */
    topicDetailCoverMode: com.musicfusion.app.settings
        .TopicDetailCoverMode =
        com.musicfusion.app.settings.TopicDetailCoverMode
            .CUSTOM_ART,
    topicBannerCoverSource: com.musicfusion.app.settings
        .TopicBannerCoverSource =
        com.musicfusion.app.settings.TopicBannerCoverSource
            .TOPIC_ART,
    topicBannerCoverDisplay: com.musicfusion.app.settings
        .TopicBannerCoverDisplay =
        com.musicfusion.app.settings.TopicBannerCoverDisplay
            .THUMBNAIL,
    /** 页眉 NAS 三态点按：跳设置曲库与存储配置位置并高亮。 */
    onNasStatusClick: () -> Unit = {},
    /** 行内 MV 快捷：播放该曲并进 MV（无 MV 音源时按钮置灰不触发）。 */
    onPlayMv: (MergedTrackUi, Int) -> Unit = { _, _ -> },
    /** 行内 K歌快捷：该曲点入 K 歌队列并切到 K歌页。 */
    onKaraoke: (MergedTrackUi) -> Unit = {},
    /** fix152 搜索结果上行演奏：带曲进演奏页。 */
    onPerform: (MergedTrackUi) -> Unit = {},
    /** 空载推荐本地分区点播：分区列表 + 目标行（队列为该分区）。 */
    onPlayRecording: (List<RecordingRow>, RecordingRow) -> Unit = { _, _ -> },
    /** 继续听卡点按进列表页（favorite/local/playlists）。 */
    onOpenContinue: (String) -> Unit = {},
    /** 在线音乐插件子分类切换（null = 全部）。 */
    onSelectOnlinePlugin: (String?) -> Unit = {},
    onSelectPlaylistTag: (Int) -> Unit = {},
    onLoadMorePlaylists: () -> Unit = {},
    /** 推荐歌单/榜单卡点按进集合详情页（不直接播放）。 */
    onOpenPlaylist: (Int) -> Unit = {},
    onOpenChart: (Int) -> Unit = {},
    /** fix134 榜单加载失败/为空重试。 */
    onRetryCharts: () -> Unit = {},
    /** fix211 下拉刷新：绕缓存更新推荐歌单/MV/榜单。 */
    onRefreshDiscover: () -> Unit = {},
    /** 查看全部榜单（单平台超过六个）进单独页 / 返回。 */
    onOpenAllCharts: () -> Unit = {},
    onCloseAllCharts: () -> Unit = {},
    /** 搜索结果页加载更多（分页）。 */
    onLoadMoreSearch: () -> Unit = {},
    /** MV 推荐卡点按直接播 MV。 */
    onPlayMvCard: (Int) -> Unit = {},
    // 集合详情页动作（AppNav 接线播放/队列/下载/K歌/收藏）
    onCloseDetail: () -> Unit = {},
    onLoadMoreDetail: () -> Unit = {},
    onDetailPlay: (Int) -> Unit = {},
    // fix263审查建议1 作用域曲目随回调（歌手二级）
    onDetailPlayAll: (Boolean, List<MergedTrackUi>) -> Unit =
        { _, _ -> },
    onDetailEnqueueAll: (List<MergedTrackUi>) -> Unit = {},
    onDetailCollect: (String, List<MergedTrackUi>) -> Unit =
        { _, _ -> },
    onDetailPlayMv: (Int) -> Unit = {},
    onDetailFavorite: (Int) -> Unit = {},
    onDetailEnqueueTrack: (Int) -> Unit = {},
    onDetailAddToPlaylist: (Int) -> Unit = {},
    onDetailVisibleTracks: (List<MergedTrackUi>) -> Unit = {},
    onTrackEnqueue: (MergedTrackUi) -> Unit = {},
    onTrackFavorite: (MergedTrackUi) -> Unit = {},
    onTrackAddToPlaylist: (MergedTrackUi) -> Unit = {},
    onRecordingEnqueue: (RecordingRow) -> Unit = {},
    onRecordingFavorite: (RecordingRow) -> Unit = {},
    onRecordingAddToPlaylist: (RecordingRow) -> Unit = {},
    onRecordingDownload: (RecordingRow) -> Unit = {},
    /** fix163 最近播放更多下拉 MV/K歌/演奏（与集合详情同口径）。 */
    onRecordingPlayMv: (RecordingRow) -> Unit = {},
    onRecordingKaraoke: (RecordingRow) -> Unit = {},
    onRecordingPerform: (RecordingRow) -> Unit = {},
    // fix119 悬浮胶囊显隐联动底部预留：无当前曲不留空白
    miniPlayerVisible: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    val listState = rememberLazyListState()
    val scrollScope = rememberCoroutineScope()
    // fix41：搜索结果单独页覆盖层，发现页始终显示推荐内容，
    // 返回时 LazyColumn 滚动位置原样保留
    // fix258小修 搜索一页三态：同页历史/联想/结果，
    // 类型选中态只认 VM searchTab；外部搜索（推荐一行/
    // 语音直达）searchPageOpen 变 true 时同页进结果态
    var searchOpen by remember { mutableStateOf(false) }
    var searchMode by remember {
        mutableStateOf(SearchPageMode.HISTORY)
    }
    androidx.compose.runtime.LaunchedEffect(state.searchPageOpen) {
        if (state.searchPageOpen) {
            searchOpen = true
            searchMode = SearchPageMode.RESULTS
        }
    }
    val openSearchPage: () -> Unit = {
        searchMode = if (state.keyword.isBlank())
            SearchPageMode.HISTORY else SearchPageMode.SUGGEST
        searchOpen = true
    }
    val onSearchKeywordChange: (String) -> Unit = { kw ->
        if (kw.isBlank()) {
            // fix260 清搜索词（×/删空）回空词态（历史+
            // 快速搜索）并停搜索，不停留结果页空标题
            searchMode = SearchPageMode.HISTORY
            onClearSearch()
        } else {
            onKeywordChange(kw)
            if (searchMode != SearchPageMode.RESULTS) {
                searchMode = SearchPageMode.SUGGEST
            }
        }
    }
    val submitSearch: () -> Unit = {
        searchMode = SearchPageMode.RESULTS
        onSearchPreservingTab()
    }
    val clearSearchAndScrollTop: () -> Unit = {
        onClearSearch()
        scrollScope.launch { listState.scrollToItem(0) }
    }

    // fix43：外层 Box 全屏承载搜索结果页（覆盖页眉/搜索框/chips，
    // 只留结果页一套）；发现页 Column 保持组合，滚动位置保留
    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize().padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding)) {
        // 六页统一页眉（fix37）：问候+NAS三态+标题；发现页搜索框
        // 带返回/清空两态，下方自行渲染（fix263 发现页无范围行，
        // 范围选择只在搜索独立界面，推荐内容不跟随过滤）

        // 发现页（fix41 原型）：继续听 → 推荐歌单 → MV推荐 → 榜单
        // → 最近播放；三处标题右侧插件下拉同步过滤，搜索结果单独页。
        // 卡片只用真实数据，无数据整段隐藏，不编造。
        val showRecommendations = true
        // 榜单可见卡：全部=默认只露常用平台（fix107，不足6个
        // 按实际数），点「更多在线音乐平台榜单」展开其余；
        // 单平台最多三排六个，超过出「查看全部榜单」按钮
        var chartsExpanded by remember(state.selectedOnlinePlugin) {
            mutableStateOf(false)
        }
        // fix257 下拉换一批：榜单可见卡随批次轮换
        val chartWindow = if (state.selectedOnlinePlugin != null) 6
            else state.chartFavoriteCount.coerceAtLeast(1)
        // fix260 保留原索引：换批后点卡按池内原序映射，
        // 旧可见序索引会点开错榜单
        // fix263 榜单换批只在常用池内轮换，常用榜单
        // 固定排前、后面平台只补位不顶替
        val rotatedCharts = if (chartsExpanded)
            state.chartCards.withIndex().toList()
            else DiscoverBatchLogic.windowBatchCommon(
                state.chartCards, state.discoverBatch,
                window = chartWindow,
                commonRank = {
state.chartCommonNames.indexOf(it.pluginName)
})
        val visibleChartIndexed = when {
            state.selectedOnlinePlugin != null ->
                rotatedCharts.take(6)
            chartsExpanded -> rotatedCharts
            else -> rotatedCharts.take(state.chartFavoriteCount)
        }
        val visibleChartCards =
            visibleChartIndexed.map { it.value }
        // fix232 卡片占位按已显示常用数补到默认 4 卡
        // （勾选更多时到达即显，占位不超默认数防跳版）；
        // 展开/单平台不占位
        val chartPlaceholderCount =
            if (state.selectedOnlinePlugin == null && !chartsExpanded &&
                state.chartsLoading)
                (minOf(4, state.chartFavoriteCount
                    .coerceAtLeast(4)) -
                    visibleChartCards.size).coerceAtLeast(0)
            else 0
        val showMoreChartsButton =
            state.selectedOnlinePlugin == null &&
                (state.chartCards.size > state.chartFavoriteCount ||
                    state.pluginsLoading || state.chartsLoading)
        val showAllChartsButton = state.selectedOnlinePlugin != null &&
            state.chartCards.size > 6
        val continueEntryCount = listOf(
            state.recentTracks.isNotEmpty(),
            state.favoriteTracks.isNotEmpty(),
            state.localTracks.isNotEmpty(),
            state.playlistCount > 0,
        ).count { it }
        // fix262 榜单列数随宽度模式（方卡两列/横卡全幅一列）
        val chartColumnCount = if (cardWidthChart ==
            com.musicfusion.app.settings
                .DiscoverCardWidthMode.SQUARE) 2 else 1
        val chartRowCount =
            (visibleChartCards.size + chartColumnCount - 1) /
                chartColumnCount
        // 最近播放卡点击滚动到页底标题：按各分区 item 数算索引
        val recentSectionIndex = 1 + // fix259 页眉首项
            1 + // fix261 banner 恒在最近播放之前，占一个 item
            (if (continueEntryCount > 0) 2
            else if (!state.hasRecommendations) 1 else 0) +
                (if (state.recommendedPlaylists.isNotEmpty() ||
                    state.playlistTags.isNotEmpty()) 1 else 0) +
                (if (mvPreviewEnabled &&
                    state.mvRecommendations.isNotEmpty()) 1 else 0) +
                (if (visibleChartCards.isNotEmpty() ||
                    state.chartCards.isNotEmpty())
                    1 + chartRowCount +
                        (if (showAllChartsButton ||
                            showMoreChartsButton) 1 else 0)
                else 0)
        // fix211 下拉刷新：列表在顶部继续下拉累计距离，
        // 松手过阈值绕缓存更新推荐歌单/MV/榜单，顶部指示
        // fix262 下拉拉不动修复：阈值行程 64dp 缩短到
        // 36dp 短拉触发；onPreScroll 在顶部先截下拉位移
        // （旧 onPostScroll 只拿到 LazyColumn 消费后剩余，
        // 顶部 overscroll 被吃掉大半、行程又长，感觉
        // 拉不动只能拉很短），位移跟手放大 1.6 倍显示
        var pullDistance by remember { mutableStateOf(0f) }
        // fix265 触发加严：距离门槛 36→72dp（按住往
        // 下拉满），跟手 1.6 倍视觉不变
        val pullDensity = androidx.compose.ui.platform
            .LocalDensity.current.density
        val pullThresholdPx = with(
            androidx.compose.ui.platform.LocalDensity.current) {
            PULL_THRESHOLD_DP.dp.toPx()
        }
        // fix265 近期下拉速度采样（松手速度门：快速
        // 滑动/fling 不触发，按住停稳后采样过期归零）
        var pullSampleAt by remember { mutableStateOf(0L) }
        var pullSampleDistance by remember {
            mutableStateOf(0f)
        }
        var pullVelocityDpPerSec by remember {
            mutableStateOf(0f)
        }
        fun samplePullVelocity() {
            val now = System.currentTimeMillis()
            val dt = now - pullSampleAt
            if (pullSampleAt > 0L && dt in 1..200) {
                val v = (pullDistance - pullSampleDistance) /
                    pullDensity * 1000f / dt
                pullVelocityDpPerSec =
                    pullVelocityDpPerSec * 0.5f + v * 0.5f
            }
            pullSampleAt = now
            pullSampleDistance = pullDistance
        }
        // fix263 下拉防误触：跟手距离/1.6 倍放大不变，
        // 加按住时长门槛——拉过阈值后须按住满
        // PULL_HOLD_MS 才算数，快速滑一下松手不触发；
        // 页面底部再下滑（列表可上滚/不在顶部）不
        // 累计距离、不误触发。pullHoldReady 供指示
        // 文案区分「按住片刻」与「松手换一批」。
        var pullThresholdAt by remember {
            mutableStateOf(0L)
        }
        var pullHoldReady by remember {
            mutableStateOf(false)
        }
        // fix263 底部防误触时间窗：列表刚从下方滚到
        // 顶部（底部再下滑的惯性/同手势余量）250ms
        // 内不累计下拉，防滚到底再滑直接误触发换批
        var lastScrolledAt by remember {
            mutableStateOf(0L)
        }
        androidx.compose.runtime.LaunchedEffect(
            pullThresholdAt) {
            pullHoldReady = false
            if (pullThresholdAt > 0L) {
                kotlinx.coroutines.delay(PULL_HOLD_MS)
                if (pullThresholdAt > 0L &&
                    pullDistance >= pullThresholdPx) {
                    pullHoldReady = true
                }
            }
        }
        // fix264 下拉不回弹根因：清零只在 onPreFling，
        // 慢滑一下松手无 fling/手势取消时不触发，
        // pullDistance 残留 offset 停住。统一 finishPull
        // 先清零再判触发（防多路重复换批），onPreFling/
        // onPostFling/指针抬起取消三路都走它，回弹动画
        // 220ms 回原位，新下拉取消回弹。
        var pullReboundJob by remember {
            mutableStateOf<kotlinx.coroutines.Job?>(null)
        }
        val pullScope = rememberCoroutineScope()
        val refreshingNow = androidx.compose.runtime
            .rememberUpdatedState(state.discoverRefreshing)
        val onRefreshNow = androidx.compose.runtime
            .rememberUpdatedState(onRefreshDiscover)
        fun finishPull(
            flingVelocityDpPerSec: Float? = null,
        ) {
            if (pullDistance <= 0f) {
                pullThresholdAt = 0L
                pullHoldReady = false
                return
            }
            val heldMs = if (pullThresholdAt > 0L)
                System.currentTimeMillis() -
                    pullThresholdAt else 0L
            // fix265 双条件+速度门：拉满 72dp+过阈按住
            // 500ms+松手速度低；fling 速度优先，指针
            // 抬起路用近期采样（停稳 150ms 后归零）
            val releaseVelocity = flingVelocityDpPerSec
                ?: if (System.currentTimeMillis() -
                    pullSampleAt > 150L) 0f
                else pullVelocityDpPerSec
            val shouldRefresh = PullTriggerLogic
                .shouldTrigger(
                    pullDp = pullDistance / pullDensity,
                    heldAfterThresholdMs = heldMs,
                    releaseVelocityDpPerSec =
                        kotlin.math.abs(releaseVelocity),
                    refreshing = refreshingNow.value,
                )
            val from = pullDistance
            pullThresholdAt = 0L
            pullHoldReady = false
            if (shouldRefresh) onRefreshNow.value()
            pullReboundJob?.cancel()
            pullReboundJob = pullScope.launch {
                androidx.compose.animation.core.animate(
                    initialValue = from,
                    targetValue = 0f,
                    animationSpec = tween(220),
                ) { value, _ -> pullDistance = value }
                pullDistance = 0f
            }
        }
        val pullConnection = remember {
            object : androidx.compose.ui.input.nestedscroll
                .NestedScrollConnection {
                // fix262 顶部下拉先截：列表在顶且向下拉时
                // 位移全进 pullDistance 并消费，不让列表
                // overscroll 吃掉；已拉开时上推先收回
                override fun onPreScroll(
                    available: androidx.compose.ui.geometry.Offset,
                    source: androidx.compose.ui.input.nestedscroll
                        .NestedScrollSource,
                ): androidx.compose.ui.geometry.Offset {
                    val atTop =
                        listState.firstVisibleItemIndex == 0 &&
                            listState
                                .firstVisibleItemScrollOffset == 0
                    if (!atTop) {
                        lastScrolledAt =
                            System.currentTimeMillis()
                    }
                    val pullAllowed = atTop &&
                        System.currentTimeMillis() -
                            lastScrolledAt >= 250L
                    if (pullAllowed && available.y > 0f) {
                        pullReboundJob?.cancel()
                        pullDistance = (pullDistance +
                            available.y).coerceAtMost(
                            pullThresholdPx * 2.4f)
                        samplePullVelocity()
                        if (pullDistance >= pullThresholdPx &&
                            pullThresholdAt == 0L) {
                            pullThresholdAt =
                                System.currentTimeMillis()
                        }
                        return androidx.compose.ui.geometry
                            .Offset(0f, available.y)
                    }
                    if (pullDistance > 0f && available.y < 0f) {
                        val consumed = maxOf(
                            available.y, -pullDistance)
                        pullDistance = (pullDistance + consumed)
                            .coerceAtLeast(0f)
                        if (pullDistance < pullThresholdPx) {
                            pullThresholdAt = 0L
                            pullHoldReady = false
                        }
                        return androidx.compose.ui.geometry
                            .Offset(0f, consumed)
                    }
                    return androidx.compose.ui.geometry.Offset.Zero
                }

                override fun onPostScroll(
                    consumed: androidx.compose.ui.geometry.Offset,
                    available: androidx.compose.ui.geometry.Offset,
                    source: androidx.compose.ui.input.nestedscroll
                        .NestedScrollSource,
                ): androidx.compose.ui.geometry.Offset {
                    val atTop = listState.firstVisibleItemIndex == 0 &&
                        listState.firstVisibleItemScrollOffset == 0
                    if (!atTop) {
                        lastScrolledAt =
                            System.currentTimeMillis()
                    }
                    val pullAllowed = atTop &&
                        System.currentTimeMillis() -
                            lastScrolledAt >= 250L
                    if (pullAllowed && available.y > 0f) {
                        pullReboundJob?.cancel()
                        pullDistance = (pullDistance + available.y)
                            .coerceAtMost(pullThresholdPx * 2.4f)
                        samplePullVelocity()
                        if (pullDistance >= pullThresholdPx &&
                            pullThresholdAt == 0L) {
                            pullThresholdAt =
                                System.currentTimeMillis()
                        }
                    } else if (available.y < 0f && pullDistance > 0f) {
                        pullDistance = (pullDistance + available.y)
                            .coerceAtLeast(0f)
                        if (pullDistance < pullThresholdPx) {
                            pullThresholdAt = 0L
                            pullHoldReady = false
                        }
                    }
                    return androidx.compose.ui.geometry.Offset.Zero
                }

                override suspend fun onPreFling(
                    available: androidx.compose.ui.unit.Velocity,
                ): androidx.compose.ui.unit.Velocity {
                    // fix263 按住时长门槛：过阈值后按住满
                    // PULL_HOLD_MS 松手才换批，滑一下
                    // （快速划过阈值即松手）不触发
                    // fix264 统一 finishPull 回弹清零
                    // fix265 fling 速度进速度门判定
                    finishPull(
                        available.y / pullDensity)
                    return androidx.compose.ui.unit.Velocity.Zero
                }

                override suspend fun onPostFling(
                    consumed: androidx.compose.ui.unit.Velocity,
                    available: androidx.compose.ui.unit.Velocity,
                ): androidx.compose.ui.unit.Velocity {
                    // fix264 无 preFling 消费时 postFling 兜底
                    finishPull()
                    return androidx.compose.ui.unit.Velocity.Zero
                }
            }
        }
        // fix260 问候/服务器状态/标题行固定不滚
        PageHeader(
            nasState = state.nasState,
            onNasStatusClick = onNasStatusClick,
            title = "发现音乐",
            trailing = {
                // 听歌识曲快捷入口：标题行最右侧小尺寸波形+收音话筒图标（fix69图2效果，无大胶囊框）
                Card(
                    onClick = onOpenRecognition,
                    shape = RoundedCornerShape(999.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = Color.Transparent,
                        contentColor = tokens.primary,
                    ),
                ) {
                    // 一体图标（fix69 图2效果）：歌声波形渐收汇入收音
                    // 麦克风，自左向右律动；无文字、无分隔符，
                    // 「听歌识曲」只作点入页面标题
                    Box(modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = tokens.itemSpacing - tokens.chipSpacing / 2 + 2.dp)) {
                        RecognitionEntryIcon(color = tokens.primary)
                    }
                }
            },
        )
        Box(modifier = Modifier.fillMaxSize()) {
        // fix260 换批结果提示改胶囊上方（AppNav），顶部只留
        // 下拉/刷新中指示
        if (state.discoverRefreshing || pullDistance > 0f) {
            Row(
                modifier = Modifier.align(Alignment.TopCenter)
                    .zIndex(1f)
                    .padding(top = tokens.chipSpacing)
                    .background(tokens.card, RoundedCornerShape(999.dp))
                    .padding(
                        horizontal = tokens.cardPadding,
                        vertical = tokens.chipSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = tokens.primary, strokeWidth = 2.dp)
                Text(
                    if (state.discoverRefreshing) "正在更新歌单/MV/榜单…"
                    else if (pullDistance >= pullThresholdPx &&
                        pullHoldReady)
                        "松手换一批"
                    else if (pullDistance >= pullThresholdPx)
                        "按住片刻，松手换一批"
                    else "下拉换一批",
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize()
                // fix217 内容跟随手指下拉明显距离（旧版只出指示
                // 胶囊、列表不动，用户感觉拉不动只能拉很短）
                // fix262 位移跟手放大 1.6 倍（上限 120dp），
                // 短拉也有明显跟手感
                .offset(y = with(
                    androidx.compose.ui.platform.LocalDensity.current) {
                    (pullDistance * 1.6f).toDp()
                        .coerceAtMost(120.dp)
                })
                .nestedScroll(pullConnection)
                // fix264 指针抬起/取消兜底回弹：慢滑松手
                // 无 fling、手势被取消时 nestedScroll 不
                // 回调，只观察不消费（Initial pass），
                // 全部手指离开即 finishPull
                .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(
                                    androidx.compose.ui.input
                                        .pointer.PointerEventPass
                                        .Initial)
                                // 双指抬一指不提前收尾：
                                // 全部手指离开才 finishPull
                                if ((event.type ==
                                    androidx.compose.ui.input
                                        .pointer.PointerEventType
                                        .Release ||
                                    event.type ==
                                    androidx.compose.ui.input
                                        .pointer.PointerEventType
                                        .Unknown) &&
                                    event.changes.none {
                                        it.pressed }) {
                                    finishPull()
                                }
                            }
                        }
                    },
            // 底部留出透明播放条高度，末尾内容可滚动到播放条上方完整点按
            contentPadding = PaddingValues(bottom = if (miniPlayerVisible) 76.dp else tokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
        ) {
            // fix260 页眉固定不滚（见 LazyColumn 外），搜索栏/
            // 推荐一行/分类行作首项与内容整页滚；下拉手势
            // 顶部可用（nestedScroll），listState 保留位置
            item(key = "discover-search") {
                Column {
                // fix258 搜索框改入口：点进独立搜索输入页，
                // 语音搜索保持直达，推荐一行在下方保持现状
                Card(
                    onClick = openSearchPage,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = tokens.songCardBackground,
                        contentColor = tokens.onSurface,
                    ),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp, tokens.onSurface.copy(alpha = 0.38f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            state.keyword.ifBlank { "搜索歌曲、歌手、歌单" },
                            fontSize = tokens.bodySize,
                            color = if (state.keyword.isBlank())
                                tokens.onSurfaceMuted else tokens.onSurface,
                            maxLines = 1,
                            overflow =
                                androidx.compose.ui.text.style
                                    .TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.keyword.isNotEmpty()) {
                            TextButton(onClick = clearSearchAndScrollTop) {
                                Text("×", fontSize = 20.sp,
                                    color = tokens.onSurfaceMuted)
                            }
                        }
                        VoiceSearchButton(prompt = "说出歌名或歌手") { text ->
                            onKeywordChange(text); onSearch()
                        }
                        TextButton(onClick = openSearchPage) {
                            Text("搜索")
                        }
                    }
                }

                // fix261 搜索栏下关键词行去掉，专题/新歌/热门
                // 合并进全幅 banner（锚点位置见下）

                // 插件加载中（fix45）：骨架加载态，不误报无插件错误；
                // 缓存的歌单/榜单已先展示，后台刷新后替换
                // fix134 推荐歌单与 MV 已出内容后，顶部转圈撤下，
                // 榜单加载提示就近移到「更多在线音乐平台榜单」按钮前
                // fix190 只开屏页显示正在加载插件提示；进发现页不出现，
                // 进度改在榜单「更多…」按钮括号里（见下）
                // 无可搜索插件常驻提示：只装 LX 时搜索必然无结果，
                // 先说清 LX 只能取链、搜索需 MusicFree，并给直达入口。
                // 插件恢复完成（pluginsLoading=false）后才判定真无插件。
                if (!state.pluginsLoading && state.sourceNames.isEmpty()) {
                    Card(
                        modifier = Modifier.fillMaxWidth()
                            .padding(top = tokens.itemSpacing),
                        shape = RoundedCornerShape(tokens.cardRadius),
                        colors = CardDefaults.cardColors(
                            containerColor = tokens.songCardBackground,
                            contentColor = tokens.onSurface,
                        ),
                    border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                        Column(
                            modifier = Modifier.padding(tokens.cardPadding),
                            verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                        ) {
                            Text(
                                if (state.linkOnlySourceNames.isNotEmpty())
                                    "已装 ${state.linkOnlySourceNames.joinToString("、")}" +
                                        "（LX 音源）：只能取链播放，不能搜索"
                                else "还没有可搜索的插件",
                                fontSize = tokens.itemTitleSize,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                "LX 自定义源协议没有搜索功能，只负责给歌曲取播放链接；" +
                                    "搜索歌曲需要导入 MusicFree 插件。",
                                fontSize = tokens.bodySize,
                                color = tokens.onSurfaceMuted,
                            )
                            TextButton(onClick = onGoMine) {
                                Text("去「设置」导入 MusicFree 插件")
                            }
                        }
                    }
                }

                // fix90 提示统一自动消失（3s+600ms 淡出、深底白字），
                // 不再常驻发现页/切页残留
                TransientNotice(
                    state.searchMessage,
                    Modifier.padding(top = tokens.itemSpacing))
                TransientNotice(
                    state.downloadMessage,
                    Modifier.padding(top = tokens.itemSpacing))

                // fix263 追加：发现页搜索框下范围行去掉——
                // 搜索独立界面已有范围选择，推荐歌单/MV/
                // 榜单/最近播放不跟着范围过滤
                }
            }
            if (showRecommendations) {
                if (!state.hasRecommendations &&
                    (state.pluginsLoading || state.playlistsLoading)) {
                    // 在线区骨架占位（fix45）：缓存未命中且数据在途时
                    // 先占位，避免空白后整段跳出
                    item {
                        Column(
                            verticalArrangement = Arrangement
                                .spacedBy(tokens.itemSpacing),
                        ) {
                            repeat(2) {
                                Box(
                                    modifier = Modifier.fillMaxWidth()
                                        .height(96.dp)
                                        .background(
                                            tokens.card,
                                            RoundedCornerShape(
                                                tokens.cardRadius),
                                        ),
                                )
                            }
                        }
                    }
                } else if (!state.hasRecommendations) {
                    item {
                        Text(
                            "搜一首歌开始听，或到「我的」扫描本地歌曲、" +
                                "收藏喜欢的歌，这里会出现继续听与在线音乐。",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
                if (bannerAnchor == com.musicfusion.app.settings
                        .DiscoverBannerAnchor.BEFORE_CONTINUE) {
                    item(key = "discover-banner|" +
                        cardWidthBanner.name) {
                        DiscoverTopicBanner(
                            state, cardWidthBanner,
                            topicBannerCoverSource,
                            topicBannerCoverDisplay,
                            onOpenTopic)
                    }
                }
                if (continueEntryCount > 0) {
                    val entries = buildList {
                        if (state.recentTracks.isNotEmpty()) add(
                            RecommendEntry(
                                // 混合集合（在线/本地/NAS）卡片层标全部，
                                // 单曲来源在底部列表行动态标记
                                pill = "全部", icon = "◷",
                                title = "最近播放",
                                subtitle = "${state.recentTracks.size} 首 · 继续听",
                            ) {
                                scrollScope.launch {
                                    listState.animateScrollToItem(
                                        recentSectionIndex,
                                    )
                                }
                            },
                        )
                        if (state.favoriteTracks.isNotEmpty()) add(
                            RecommendEntry(
                                pill = "全部", icon = "♥",
                                title = "我的收藏",
                                subtitle = "${state.favoriteTracks.size} 首 · 喜欢的歌",
                            ) { onOpenContinue("favorite") },
                        )
                        if (state.playlistCount > 0) add(
                            RecommendEntry(
                                pill = "全部", icon = "☰", title = "我的歌单",
                                subtitle = "${state.playlistCount} 个歌单 · 我建的",
                            ) { onOpenContinue("playlists") },
                        )
                        if (state.localTracks.isNotEmpty()) add(
                            RecommendEntry(
                                pill = "本地音乐", icon = "♪", title = "本地歌曲",
                                subtitle = "${state.localTracks.size} 首 · 离线可听",
                            ) { onOpenContinue("local") },
                        )
                    }
                    item {
                        DiscoverSectionHeader(
                            title = "继续听",
                            trailing = "",
                            infoText = "你的个人快捷入口（最近播放/收藏/" +
                                "我的歌单/本地歌曲），与平台运营的" +
                                "「推荐歌单」不同",
                        )
                    }
                    // 继续听一行四小卡横滑（fix40）：132x76dp，
                    // 省出整段给推荐歌单/榜单；无数据卡不显示。
                    item {
                        // fix263审查建议3 继续听卡宽进 key，
                        // 首切即重测（同 MV/歌单口径）
                        key(cardWidthContinue) {
                        LazyRow(
                            horizontalArrangement = Arrangement
                                .spacedBy(tokens.itemSpacing),
                        ) {
                            itemsIndexed(
                                entries,
                                key = { index, _ ->
                                    "$index|" +
                                        cardWidthContinue.name
                                },
                            ) { index, entry ->
                                RecommendCard(
                                    entry = entry,
                                    tintIndex = index,
                                    widthMode = cardWidthContinue,
                                )
                            }
                        }
                        }
                    }
                }
                if (bannerAnchor == com.musicfusion.app.settings
                        .DiscoverBannerAnchor.BEFORE_PLAYLIST) {
                    item(key = "discover-banner|" +
                        cardWidthBanner.name) {
                        DiscoverTopicBanner(
                            state, cardWidthBanner,
                            topicBannerCoverSource,
                            topicBannerCoverDisplay,
                            onOpenTopic)
                    }
                }
                if (state.recommendedPlaylists.isNotEmpty() ||
                    state.playlistTags.isNotEmpty() ||
                    state.playlistsLoading) {
                    item {
                        Column {
                            OnlineSectionHeader(
                                title = "推荐歌单",
                                plugins = state.playlistPlugins,
                                selected = state.selectedOnlinePlugin,
                                onSelect = onSelectOnlinePlugin,
                                loading = state.pluginsLoading ||
                                    state.playlistsLoading,
                                resourceLabels = state.pluginResourceLabels,
                            )
                            if (state.playlistTags.isNotEmpty()) {
                                LazyRow(
                                    horizontalArrangement = Arrangement
                                        .spacedBy(tokens.chipSpacing),
                                    modifier = Modifier.padding(
                                        vertical = tokens.chipSpacing),
                                ) {
                                    itemsIndexed(state.playlistTags) {
                                            index, tag ->
                                        FilterChip(
                                            selected =
                                                index ==
                                                    state.selectedTagIndex,
                                            onClick = {
                                                onSelectPlaylistTag(index)
                                            },
                                            label = {
                                                Text(tag,
                                                    fontSize =
                                                        tokens.bodySize)
                                            },
                                        )
                                    }
                                }
                            }
                            if (state.recommendedPlaylists.isEmpty()) {
                                Text(
                                    if (state.playlistsLoading)
                                        "正在加载各平台推荐歌单…"
                                    else "这个分类下暂无推荐歌单",
                                    fontSize = tokens.bodySize,
                                    color = tokens.onSurfaceMuted,
                                )
                            } else {
                                // fix260 换批横滑回首：旧滚动锚点
                                // 会让新批首卡不在可见区
                                // fix263 卡宽模式进 key：LazyRow
                                // 按 item key 缓存已测尺寸，宽度
                                // 模式变化不进 key 时第一次切换
                                // 复用旧测宽不生效，第二次才变
                                key(state.discoverBatch,
                                    cardWidthPlaylist) {
                                LazyRow(
                                    horizontalArrangement = Arrangement
                                        .spacedBy(tokens.itemSpacing),
                                ) {
                                    itemsIndexed(
                                        DiscoverBatchLogic
                                            .windowBatchCommon(
                                            state.recommendedPlaylists,
                                            state.discoverBatch,
                                            commonRank = {
state                                                         .playlistCommonNames.indexOf(it.pluginName)
}),
                                        key = { _, iv ->
                                            iv.value.key + "|" +
                                                cardWidthPlaylist.name
                                        },
                                    ) { _, iv ->
                                        val index = iv.index
                                        val card = iv.value
                                        PlaylistCard(
                                            card = card,
                                            loading = false,
                                            widthMode =
                                                cardWidthPlaylist,
                                            onClick = {
                                                onOpenPlaylist(index)
                                            },
                                        )
                                    }
                                    if (state.playlistsHasMore) {
                                        item {
                                            TextButton(
                                                onClick = onLoadMorePlaylists,
                                                enabled =
                                                    !state.playlistsLoading,
                                                modifier = Modifier
                                                    .width(88.dp)
                                                    .height(132.dp),
                                            ) {
                                                Text(
                                                    if (state.playlistsLoading)
                                                        "加载中…"
                                                    else "加载更多",
                                                )
                                            }
                                        }
                                    }
                                }
                                }
                            }
                        }
                    }
                }
                if (bannerAnchor == com.musicfusion.app.settings
                        .DiscoverBannerAnchor.BEFORE_MV) {
                    item(key = "discover-banner|" +
                        cardWidthBanner.name) {
                        DiscoverTopicBanner(
                            state, cardWidthBanner,
                            topicBannerCoverSource,
                            topicBannerCoverDisplay,
                            onOpenTopic)
                    }
                }
                if (mvPreviewEnabled &&
                    (state.mvRecommendations.isNotEmpty() ||
                        state.mvsLoading)) {
                    item {
                        Column {
                            OnlineSectionHeader(
                                title = "MV推荐",
                                plugins = state.mvSectionPlugins,
                                selected = state.selectedOnlinePlugin,
                                onSelect = onSelectOnlinePlugin,
                                loading = state.pluginsLoading ||
                                    state.mvsLoading,
                                resourceLabels = state.pluginResourceLabels,
                            )
                            if (state.mvRecommendations.isEmpty()) {
                                Text(
                                    // fix232 选中只有单曲 MV
                                    // 通道、无推荐列表的平台
                                    // 如实明示，不假装加载中
                                    if (state.mvsLoading)
                                        "正在加载各平台 MV 推荐…"
                                    else "该平台暂无 MV 推荐列表" +
                                        "（单曲 MV 仍可搜）",
                                    fontSize = tokens.bodySize,
                                    color = tokens.onSurfaceMuted,
                                )
                            }
                            // fix263 MV卡宽首次切换不生效根因：
                            // LazyRow 按 item key 缓存已测
                            // 尺寸，卡宽模式未进 key，首切
                            // 复用旧测宽；模式进 row/item
                            // key 后第一次切换即重测生效
                            key(state.discoverBatch, cardWidthMv) {
                            LazyRow(
                                horizontalArrangement = Arrangement
                                    .spacedBy(tokens.itemSpacing),
                                modifier = Modifier.padding(
                                    top = tokens.chipSpacing),
                            ) {
                                itemsIndexed(
                                    DiscoverBatchLogic
                                        .windowBatchCommon(
                                        state.mvRecommendations,
                                        state.discoverBatch,
                                        commonRank = {
state.mvCommonNames.indexOf(it.pluginName)
}),
                                    key = { _, iv ->
                                        iv.value.key + "|" +
                                            cardWidthMv.name
                                    },
                                ) { _, iv ->
                                    val index = iv.index
                                    val card = iv.value
                                    MvRecommendCard(
                                        card = card,
                                        widthMode = cardWidthMv,
                                        onClick = { onPlayMvCard(index) },
                                    )
                                }
                            }
                            }
                        }
                    }
                }
                if (bannerAnchor == com.musicfusion.app.settings
                        .DiscoverBannerAnchor.BEFORE_CHART) {
                    item(key = "discover-banner|" +
                        cardWidthBanner.name) {
                        DiscoverTopicBanner(
                            state, cardWidthBanner,
                            topicBannerCoverSource,
                            topicBannerCoverDisplay,
                            onOpenTopic)
                    }
                }
                if (state.chartCards.isNotEmpty() ||
                    state.chartsLoading ||
                    state.chartTotalPluginCount > 0) {
                    item {
                        OnlineSectionHeader(
                            title = "榜单",
                            plugins = state.chartPlugins,
                            selected = state.selectedOnlinePlugin,
                            onSelect = onSelectOnlinePlugin,
                            loading = state.pluginsLoading ||
                                state.chartsLoading,
                            resourceLabels = state.pluginResourceLabels,
                        )
                    }
                    if (state.chartCards.isEmpty() &&
                        !state.chartsLoading &&
                        state.chartTotalPluginCount > 0) {
                        item {
                            Row(
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                Text(
                                    "榜单暂时没加载出来",
                                    fontSize = tokens.bodySize,
                                    color = tokens.onSurfaceMuted,
                                )
                                TextButton(onClick = onRetryCharts) {
                                    Text("重试")
                                }
                            }
                        }
                    }
                    if (state.chartCards.isEmpty() && state.chartsLoading) {
                        item {
                            Text(
                                "正在加载各平台榜单…",
                                fontSize = tokens.bodySize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                    // 榜单卡片墙：点卡进集合详情页，发现页不展开歌曲
                    // fix262 宽度模式：方卡两列（默认旧尺寸）/
                    // 横卡一列横卡/全幅一列大卡
                    itemsIndexed(
                        visibleChartIndexed.chunked(
                            chartColumnCount),
                        // fix263审查建议3 榜单行 key 带
                        // 卡宽模式+列数，首切即重测重排
                        key = { _, pair ->
                            pair.first().value.key + "|" +
                                cardWidthChart.name + "|" +
                                chartColumnCount
                        },
                    ) { _, pair ->
                        Row(
                            horizontalArrangement =
                                Arrangement.spacedBy(tokens.itemSpacing),
                        ) {
                            pair.forEach { iv ->
                                ChartCard(
                                    card = iv.value,
                                    selected = false,
                                    widthMode = cardWidthChart,
                                    onClick = {
                                        onOpenChart(iv.index)
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                    if (chartPlaceholderCount > 0) {
                        itemsIndexed(
                            List(chartPlaceholderCount) { it }
                                .chunked(chartColumnCount)) { _, pair ->
                            Row(
                                horizontalArrangement =
                                    Arrangement.spacedBy(
                                        tokens.itemSpacing),
                            ) {
                                pair.forEach { _ ->
                                    Box(
                                        modifier = Modifier.weight(1f)
                                            .height(76.dp)
                                            .background(
                                                tokens.card,
                                                RoundedCornerShape(
                                                    tokens.cardRadius)),
                                        contentAlignment =
                                            Alignment.Center,
                                    ) {
                                        Text(
                                            "榜单加载中…",
                                            fontSize = tokens.captionSize,
                                            color =
                                                tokens.onSurfaceMuted,
                                        )
                                    }
                                }
                                if (pair.size == 1)
                                    Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (showMoreChartsButton) {
                        item {
                            // fix201 胶囊卡片：与上方两卡一行同宽
                            // 左右对齐，文字居中整卡可点
                            Card(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        chartsExpanded =
                                            !chartsExpanded
                                    },
                                shape = RoundedCornerShape(
                                    percent = 50),
                                colors = CardDefaults.cardColors(
                                    containerColor = tokens.songCardBackground),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                                Box(
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(
                                            vertical = 12.dp),
                                    contentAlignment =
                                        Alignment.Center,
                                ) {
                                    // fix198 括号去动态，fix201
                                    // 口径修正：N=实际加载成功的
                                    // 榜单卡总数-已显示常用数
                                    // （旧口径用启用插件总数83-6
                                    // 显示77，实际52-6=46），
                                    // N≤0 不显括号
                                    val moreCount =
                                        state.chartCards.size -
                                            visibleChartCards.size
                                    Text(
                                        when {
                                            chartsExpanded ->
                                                "收起更多在线音乐平台榜单"
                                            state.pluginsLoading ||
                                                state.chartsLoading ->
                                                "更多在线音乐平台榜单›"
                                            moreCount > 0 ->
                                                "更多在线音乐平台榜单（还有${moreCount}个）›"
                                            else ->
                                                "更多在线音乐平台榜单›"
                                        },
                                        fontSize = tokens.bodySize,
                                        fontWeight =
                                            FontWeight.Medium,
                                        color = tokens.primary,
                                    )
                                }
                            }
                        }
                    }
                    if (showAllChartsButton) {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth()
                                    .clickable {
                                        onOpenAllCharts()
                                    },
                                shape = RoundedCornerShape(
                                    percent = 50),
                                colors = CardDefaults.cardColors(
                                    containerColor = tokens.songCardBackground),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                                Box(
                                    modifier = Modifier.fillMaxWidth()
                                        .padding(
                                            vertical = 12.dp),
                                    contentAlignment =
                                        Alignment.Center,
                                ) {
                                    Text(
                                        "查看全部榜单（共 " +
                                            "${state.chartCards.size}" +
                                            " 个）›",
                                        fontSize = tokens.bodySize,
                                        fontWeight =
                                            FontWeight.Medium,
                                        color = tokens.primary,
                                    )
                                }
                            }
                        }
                    }
                }
                if (bannerAnchor == com.musicfusion.app.settings
                        .DiscoverBannerAnchor.BEFORE_RECENT) {
                    item(key = "discover-banner|" +
                        cardWidthBanner.name) {
                        DiscoverTopicBanner(
                            state, cardWidthBanner,
                            topicBannerCoverSource,
                            topicBannerCoverDisplay,
                            onOpenTopic)
                    }
                }
                recommendationSection(
                    title = "最近播放", rows = state.recentTracks,
                    sourceLabels = state.recentSourceLabels,
                    favoriteIds = state.favoriteIds,
                    onPlayRecording = onPlayRecording,
                    onEnqueueRecording = onRecordingEnqueue,
                    onFavoriteRecording = onRecordingFavorite,
                    onAddRecordingToPlaylist = onRecordingAddToPlaylist,
                    onDownloadRecording = onRecordingDownload,
                    onPlayMvRecording = onRecordingPlayMv,
                    onKaraokeRecording = onRecordingKaraoke,
                    onPerformRecording = onRecordingPerform,
                )
            }
        }
        }
    }
    // 全部榜单全屏单独页（fix46）：与搜索页同层覆盖整个内容区，
    // 不再挤在发现页页眉下；详情覆盖在其上，返回先回本页
    if (state.allChartsOpen) {
        AllChartsPage(
            pluginName = state.selectedOnlinePlugin.orEmpty(),
            cards = state.chartCards,
            onBack = onCloseAllCharts,
            onOpenChart = onOpenChart,
            miniPlayerVisible = miniPlayerVisible,
        )
    }
    // 歌单/榜单详情全屏页（fix46）：覆盖发现页页眉（问候/标题/
    // 搜索/chips 全去掉），只留详情返回+头图+列表舒展显示；
    // 发现页 Column 保持组合，返回滚动位置原样保留
    state.detail?.let { detail ->
        CollectionDetailScreen(
            detail = detail,
            favoriteIds = state.favoriteIds,
            serverConnected = state.serverConnected,
            downloadingKeys = state.downloadingKeys,
            onBack = onCloseDetail,
            onLoadMore = onLoadMoreDetail,
            onPlay = onDetailPlay,
            onPlayAll = onDetailPlayAll,
            onEnqueueAll = onDetailEnqueueAll,
            onCollect = onDetailCollect,
            onPlayMv = onDetailPlayMv,
            onFavorite = onDetailFavorite,
            onEnqueueTrack = onDetailEnqueueTrack,
            onAddToPlaylist = onDetailAddToPlaylist,
            onKaraoke = onKaraoke,
            onPerform = onPerform,
            onDownload = onDownload,
            miniPlayerVisible = miniPlayerVisible,
            onVisibleTracks = onDetailVisibleTracks,
            topicDetailCoverMode = topicDetailCoverMode,
        )
    }
    // fix258小修 搜索一页三态覆盖层：详情打开时让位，
    // 关详情后原样回来
    // fix264 返回路线：任一态返回直接回发现页（旧口径
    // 结果态先回历史空白态再按一次才回发现页，多一步）；
    // 清空搜索词回空白待输入态口径不变（fix260）
    if (searchOpen && state.detail == null) {
        SearchPage(
            state = state,
            mode = searchMode,
            onBack = {
                // fix264 结果/历史/联想任一态返回直达发现页
                searchOpen = false
                searchMode = SearchPageMode.HISTORY
                onClearSearch()
            },
            onKeywordChange = onSearchKeywordChange,
            onSearch = submitSearch,
            onDeleteHistory = onDeleteSearchHistory,
            onDeleteHistories = onDeleteSearchHistories,
            onClearHistory = onClearSearchHistory,
            onNasStatusClick = onNasStatusClick,
            onScopeChange = onScopeChange,
            onSearchPluginFilterChange = onSearchPluginFilterChange,
            onSearchTabChange = onSearchTabChange,
            onOpenSearchAlbum = onOpenSearchAlbum,
            onOpenSearchArtist = onOpenSearchArtist,
            onOpenSearchPlaylist = onOpenSearchPlaylist,
            onPlaySearchMv = onPlaySearchMv,
            onToggleSource = onToggleSource,
            onLoadMore = onLoadMoreSearch,
            onPlay = onPlay,
            onPlayMv = onPlayMv,
            onKaraoke = onKaraoke,
            onPerform = onPerform,
            onDownload = onDownload,
            onEnqueue = onTrackEnqueue,
            onFavorite = onTrackFavorite,
            onAddToPlaylist = onTrackAddToPlaylist,
            miniPlayerVisible = miniPlayerVisible,
        )
    }
    }
}

/**
 * 搜索结果行：点卡片播放；「下载 ▾」下拉菜单与 MV 候选
 * 行内下载统一（本地离线 / NAS 服务器），歌曲与 MV 分组同菜单，
 * NAS 项未连接服务端时置灰并标注；长按卡片同样打开此菜单。
 * 某目标提交中时该菜单项置灰标注「提交中…」、按钮文案同步提示，
 * 其余目标仍可选（防重复由 AppNav 按 discoverDownloadKey 守卫）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverTrackCard(
    track: MergedTrackUi,
    isFavorite: Boolean = false,
    serverConnected: Boolean,
    downloadingKeys: Set<String>,
    onPlay: () -> Unit,
    onPlayMv: () -> Unit,
    onKaraoke: () -> Unit,
    onPerform: () -> Unit = {},
    onDownload: (DownloadTarget) -> Unit,
    onEnqueue: () -> Unit = {},
    onFavorite: () -> Unit = {},
    onAddToPlaylist: () -> Unit = {},
) {
    val tokens = LocalMusicFusionTokens.current
    var downloadMenuExpanded by remember { mutableStateOf(false) }
    val hasMv = track.hasMv || track.mvId != null
    val inFlight = DownloadTarget.entries.filter {
        discoverDownloadKey(track, it) in downloadingKeys
    }.toSet()

    Card(
        modifier = Modifier.fillMaxWidth().combinedClickable(
            onClick = onPlay,
            onLongClick = { downloadMenuExpanded = true },
        ),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(
            containerColor = tokens.songCardBackground,
            contentColor = tokens.onSurface,
        ),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
        // fix105 Box 撑满卡片宽：印戳 TopEnd 对齐胶囊最右端
        Box(Modifier.fillMaxWidth()) {
            // 歌曲列表行印戳（fix37）：右上角 -12° 微倾斜、最底层
            // 水印先渲染，行内容在其上层，不遮歌名/时长/按钮；
            // 同插件多来源去重，音质附印戳第二行
            val stampLabels = track.sources.map { it.label }.distinct()
            SourceStampRowWatermark(
                label = stampLabels.joinToString("·"),
                subLabel = track.sources
                    .firstNotNullOfOrNull { it.bestQuality },
            )
        Column(
            modifier = Modifier.padding(tokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
                ) {
                    Text(
                        track.title, fontSize = tokens.itemTitleSize,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        // fix101 标题截断避让右上角印戳
                        modifier = Modifier.padding(
                            end = sourceStampReserve(
                                stampLabels.joinToString("·")),
                        ),
                    )
                    Text(
                        listOf(track.artistText, track.album.orEmpty(),
                            track.durationText)
                            .filter { it.isNotEmpty() }.joinToString(" · "),
                        fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted,
                    )
                    if (track.inLibrary) AssistChip(
                        onClick = {},
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = tokens.surface,
                            labelColor = tokens.primary,
                        ),
                        label = { Text("已入库", fontSize = tokens.captionSize) },
                    )
                }
            }
            // fix158 与推荐歌单/榜单详情一致：四图标直达 +
            // MV/K歌/演奏收进「更多」下拉，点卡片播放
            Row(verticalAlignment = Alignment.CenterVertically) {
                TrackCardIconActions(
                    onEnqueue = onEnqueue,
                    onAddToPlaylist = onAddToPlaylist,
                    onFavorite = onFavorite,
                    isFavorite = isFavorite,
                    onDownload = { downloadMenuExpanded = true },
                    downloadMenu = {
                    DropdownMenu(
                        expanded = downloadMenuExpanded,
                        onDismissRequest = { downloadMenuExpanded = false },
                    ) {
                        // 歌曲分组
                        DropdownMenuItem(
                            text = {
                                Text("歌曲", fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted)
                            },
                            enabled = false,
                            onClick = {},
                        )
                        DownloadMenuItem(
                            label = "下载歌曲到本地（离线）",
                            target = DownloadTarget.DEVICE,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                        DownloadMenuItem(
                            label = if (serverConnected) "下载歌曲到 NAS 服务器"
                                else "下载歌曲到 NAS 服务器（未连接）",
                            target = DownloadTarget.NAS,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                        // MV 分组（原长按弹层 MV 选项并入同一菜单，不丢功能）
                        DropdownMenuItem(
                            text = {
                                Text("MV", fontSize = tokens.captionSize,
                                    color = tokens.onSurfaceMuted)
                            },
                            enabled = false,
                            onClick = {},
                        )
                        DownloadMenuItem(
                            label = if (hasMv)
                                "下载 MV 到本地（离线）"
                                else "下载 MV 到本地（无MV音源）",
                            target = DownloadTarget.MV_LOCAL,
                            available = hasMv,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                        DownloadMenuItem(
                            label = when {
                                !(hasMv) ->
                                    "下载 MV 到 NAS 服务器（无MV音源）"
                                serverConnected -> "下载 MV 到 NAS 服务器"
                                else -> "下载 MV 到 NAS 服务器（未连接）"
                            },
                            target = DownloadTarget.MV,
                            available = hasMv,
                            inFlight = inFlight,
                            serverConnected = serverConnected,
                            onPick = { target ->
                                downloadMenuExpanded = false
                                onDownload(target)
                            },
                        )
                    }
                    },
                )
                // fix163 共用竖三点更多下拉 MV/K歌/演奏
                TrackMoreMenu(
                    hasMv = hasMv,
                    onPlayMv = onPlayMv,
                    onKaraoke = onKaraoke,
                    onPerform = onPerform,
                )
            }
        }
        }
    }
}

/**
 * 下载下拉菜单项：NAS 目标未连接服务端置灰（文案已标注未连接），
 * 该目标提交中置灰并标注「提交中…」防重复点选。
 */
@Composable
private fun DownloadMenuItem(
    label: String,
    target: DownloadTarget,
    inFlight: Set<DownloadTarget>,
    serverConnected: Boolean,
    /** 无对应音源（如无 MV）时置灰不可点，文案已标注原因。 */
    available: Boolean = true,
    onPick: (DownloadTarget) -> Unit,
) {
    val needsServer = target == DownloadTarget.NAS ||
        target == DownloadTarget.MV
    val submitting = target in inFlight
    DropdownMenuItem(
        text = { Text(if (submitting) "$label（提交中…）" else label) },
        enabled = available && !submitting &&
            (!needsServer || serverConnected),
        onClick = { onPick(target) },
    )
}

/** 继续听卡数据（真实集合：最近/收藏/本地/榜单）。 */
private data class RecommendEntry(
    val pill: String,
    val icon: String,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

/**
 * 发现页分区标题行：左标题、右小字注明来源（原型规格）。
 * [infoText] 非空时不在右侧常驻显示文字，改为标题右侧行内居中的
 * ⓘ 图标（圆圈内字母 i），点按才弹窗显示提示。
 */
@Composable
private fun DiscoverSectionHeader(
    title: String,
    trailing: String,
    infoText: String? = null,
) {
    val tokens = LocalMusicFusionTokens.current
    var showInfo by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // fix260 去顶部 padding：LazyColumn 已有 itemSpacing，
        // 叠加使继续听与音源行间距过大
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            title, fontSize = tokens.sectionTitleSize,
            fontWeight = FontWeight.SemiBold, color = tokens.onBackground,
        )
        if (infoText != null) {
            // 行内居中图标（同原型），保留 28dp 点按热区
            Box(
                modifier = Modifier.size(28.dp)
                    .clickable { showInfo = true },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier.padding(start = 4.dp)
                        .size(tokens.captionSize.value.dp)
                        .border(1.dp, tokens.onSurfaceMuted, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "i", fontSize = tokens.captionSize * 0.75f,
                        fontWeight = FontWeight.Bold,
                        color = tokens.onSurfaceMuted,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (trailing.isNotEmpty()) Text(
            trailing, fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted, maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (showInfo && infoText != null) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(title) },
            text = { Text(infoText) },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) {
                    Text("知道了")
                }
            },
        )
    }
}

/** fix262 全幅卡宽：屏宽减左右页边距（横滑一行一张）。 */
@Composable
private fun discoverFullCardWidth(): androidx.compose.ui.unit.Dp {
    val tokens = LocalMusicFusionTokens.current
    val screenWidth =
        androidx.compose.ui.platform.LocalConfiguration.current
            .screenWidthDp.dp
    return (screenWidth - tokens.screenPadding * 2)
        .coerceAtLeast(240.dp)
}

/**
 * 继续听小卡（fix40：一行四卡横滑，132x76dp、圆角 16dp、
 * 图标+标题+首数、右上角来源印戳、四色渐变保留）；
 * 点按行为不变（最近滚动底部、其余直达我的对应选项卡）。
 */
@Composable
private fun RecommendCard(
    entry: RecommendEntry,
    tintIndex: Int,
    modifier: Modifier = Modifier,
    widthMode: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.WIDE,
) {
    val tokens = LocalMusicFusionTokens.current
    val tints = listOf(tokens.primary, tokens.secondary)
    val isPrototype = tokens.style == ThemeStyle.PROTOTYPE && tokens.isDark
    // 原型推荐卡四色 140deg 对角渐变（蓝/青绿/紫/棕循环）
    val prototypeGradients = listOf(
        Color(0xFF274B73) to Color(0xFF13263F),
        Color(0xFF1E6E5C) to Color(0xFF0F3A30),
        Color(0xFF6E4A8A) to Color(0xFF37224D),
        Color(0xFF8A5A2B) to Color(0xFF4A2E12),
    )
    val gradient = prototypeGradients[tintIndex % prototypeGradients.size]
    // fix262 继续听宽度：方卡132x132/横卡132x76（旧尺寸
    // 默认）/全幅整行
    val cardWidth = when (widthMode) {
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.FULL -> discoverFullCardWidth()
        else -> 132.dp
    }
    val cardHeight = when (widthMode) {
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.SQUARE -> 132.dp
        else -> 76.dp
    }
    Card(
        onClick = entry.onClick,
        modifier = modifier.width(cardWidth).height(cardHeight),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isPrototype) Color.Transparent
                else tints[tintIndex % tints.size].copy(alpha = 0.16f),
            contentColor = tokens.onSurface,
        ),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, tokens.songCardBorderColor),
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .then(
                    if (isPrototype) Modifier.background(
                        Brush.linearGradient(
                            listOf(gradient.first, gradient.second),
                        ),
                    ) else Modifier,
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    entry.icon, fontSize = tokens.itemTitleSize,
                    color = if (isPrototype) tokens.onSurface
                        else tokens.primary,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                SourceStampCard(entry.pill)
            }
            Column {
                Text(
                    entry.title, fontSize = tokens.itemTitleSize,
                    fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    entry.subtitle, fontSize = tokens.captionSize,
                    color = if (isPrototype)
                        tokens.onSurface.copy(alpha = 0.85f)
                    else tokens.onSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * 榜单紧凑小格（一排两个，明显小于推荐卡）：只留名次+歌名+歌手
 * （带时长），去掉专辑、逐首来源印章与动作行；整格点按播放，
 * 长按或右上角溢出菜单保留 MV（无源置灰）/K歌/下载本地与 NAS。
 */
/** 推荐歌单横滑卡（fix109 精简）：封面+印戳+歌单名，作者/播放量移详情页。 */
@Composable
private fun PlaylistCard(
    card: PlaylistCardUi,
    loading: Boolean,
    onClick: () -> Unit,
    widthMode: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.SQUARE,
) {
    val tokens = LocalMusicFusionTokens.current
    // fix262 推荐歌单宽度：方卡132（旧尺寸默认）/横卡240
    // 封面16:9/全幅整行封面宽幅
    val cardWidth = when (widthMode) {
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.SQUARE -> 132.dp
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.WIDE -> 240.dp
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.FULL -> discoverFullCardWidth()
    }
    Column(
        modifier = Modifier.width(cardWidth)
            .background(tokens.songCardBackground,
                RoundedCornerShape(tokens.cardRadius))
            .border(1.dp, tokens.songCardBorderColor,
                RoundedCornerShape(tokens.cardRadius))
            .clickable(enabled = !loading) { onClick() }
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = if (widthMode ==
                com.musicfusion.app.settings
                    .DiscoverCardWidthMode.SQUARE)
                Modifier else Modifier.fillMaxWidth()
                    .aspectRatio(
                        if (widthMode ==
                            com.musicfusion.app.settings
                                .DiscoverCardWidthMode.FULL)
                            2.4f else 16f / 9f),
        ) {
            CoverImage(
                CoverSource(card.coverUrl), card.title,
                if (widthMode ==
                    com.musicfusion.app.settings
                        .DiscoverCardWidthMode.SQUARE)
                    132.dp else cardWidth,
                corner = tokens.cardRadius,
                fillParent = widthMode !=
                    com.musicfusion.app.settings
                        .DiscoverCardWidthMode.SQUARE,
            )
            // 卡片印戳回正水平（fix37）：插件名压封面右上角
            SourceStampCard(
                card.pluginName,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
        }
        Text(
            if (loading) "加载中…" else card.title,
            fontSize = tokens.itemTitleSize, fontWeight = FontWeight.Medium,
            color = tokens.onSurface, maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}


/**
 * MV 推荐横滑卡：封面 + 时长 + 歌名/歌手，点卡直接播 MV。
 * fix261 加宽到 240dp、封面 16:9（MV 本就是横屏画面），
 * 与歌单方卡 132dp、专题 banner 全幅宽度递进。
 */
@Composable
private fun MvRecommendCard(
    card: MvCardUi, onClick: () -> Unit,
    widthMode: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.WIDE,
) {
    val tokens = LocalMusicFusionTokens.current
    // fix262 MV宽度：方卡132（原一次显两个半的旧尺寸，
    // 保留可切回）/横卡240封面16:9（默认）/全幅整行
    val cardWidth = when (widthMode) {
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.SQUARE -> 132.dp
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.WIDE -> 240.dp
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.FULL -> discoverFullCardWidth()
    }
    Column(
        modifier = Modifier.width(cardWidth)
            .background(tokens.songCardBackground,
                RoundedCornerShape(tokens.cardRadius))
            .border(1.dp, tokens.songCardBorderColor,
                RoundedCornerShape(tokens.cardRadius))
            .clickable { onClick() }.padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier.fillMaxWidth()
                .aspectRatio(16f / 9f),
        ) {
            CoverImage(
                CoverSource(card.coverUrl), card.title,
                cardWidth - 12.dp,
                corner = tokens.cardRadius,
                fillParent = true,
            )
            // 卡片印戳回正水平（fix37）：插件名压封面右上角
            SourceStampCard(
                card.pluginName,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
            if (card.durationText.isNotEmpty()) {
                Text(
                    card.durationText, fontSize = tokens.captionSize,
                    color = Color.White,
                    modifier = Modifier.align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .background(
                            Color.Black.copy(alpha = 0.55f),
                            RoundedCornerShape(50),
                        )
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            card.title, fontSize = tokens.itemTitleSize,
            fontWeight = FontWeight.Medium, color = tokens.onSurface,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        // fix109 精简：只留歌手（识别 MV 的重要内容），
        // 播放量/插件名去掉（插件名印戳已有）
        if (card.artistText.isNotEmpty()) Text(
            card.artistText,
            fontSize = tokens.captionSize, color = tokens.onSurfaceMuted,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 榜单大卡（fix41 原型版式，fix109 精简）：左侧色块封面 +
 * 右上角插件印戳 + 榜名，简介移详情页，点按进详情。
 */
@Composable
private fun ChartCard(
    card: ChartCardUi,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    widthMode: com.musicfusion.app.settings
        .DiscoverCardWidthMode =
        com.musicfusion.app.settings.DiscoverCardWidthMode.SQUARE,
) {
    // fix262 榜单宽度：方卡两列封面52（默认旧尺寸）/
    // 横卡一列封面64/全幅一列封面80，列数在宿主切换
    val chartCoverSize = when (widthMode) {
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.SQUARE -> 52.dp
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.WIDE -> 64.dp
        com.musicfusion.app.settings
            .DiscoverCardWidthMode.FULL -> 80.dp
    }
    val tokens = LocalMusicFusionTokens.current
    Card(
        modifier = modifier.clickable { onClick() }
            .then(
                if (selected) Modifier.border(
                    1.5.dp, tokens.primary,
                    RoundedCornerShape(tokens.cardRadius),
                ) else Modifier,
            ),
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(containerColor = tokens.songCardBackground),
        border = androidx.compose.foundation.BorderStroke(
            1.dp, tokens.songCardBorderColor),
    ) {
        Box(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(tokens.cardPadding),
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左侧色块封面：有封面图用图，无图用榜名首字色块
                if (!card.coverUrl.isNullOrBlank()) {
                    CoverImage(
                        CoverSource(card.coverUrl), card.chartTitle,
                        chartCoverSize,
                        corner = tokens.cardRadius,
                    )
                } else {
                    Box(
                        modifier = Modifier.size(chartCoverSize)
                            .background(
                                tokens.primary.copy(alpha = 0.22f),
                                RoundedCornerShape(tokens.cardRadius),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            card.chartTitle.take(2),
                            fontSize = tokens.captionSize,
                            fontWeight = FontWeight.Bold,
                            color = tokens.primary, maxLines = 1,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f)
                        // fix101 榜单标题避让右上角印戳
                        .padding(end = sourceStampReserve(card.pluginName)),
                ) {
                    Text(
                        card.chartTitle, fontSize = tokens.itemTitleSize,
                        fontWeight = FontWeight.Bold,
                        color = tokens.onSurface,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            // 卡片印戳回正水平：插件名在卡右上角
            SourceStampCard(
                card.pluginName,
                modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
            )
        }
    }
}

/**
 * 空载推荐最近播放紧凑行（原型规格）：分区标题 +
 * 歌曲行（歌名/歌手/专辑），点行以该分区为队列点播。
 * 空分区不渲染标题。
 */
@OptIn(ExperimentalFoundationApi::class)
private fun androidx.compose.foundation.lazy.LazyListScope.recommendationSection(
    title: String,
    rows: List<RecordingRow>,
    sourceLabels: Map<String, String> = emptyMap(),
    favoriteIds: Set<String> = emptySet(),
    onPlayRecording: (List<RecordingRow>, RecordingRow) -> Unit,
    onEnqueueRecording: (RecordingRow) -> Unit = {},
    onFavoriteRecording: (RecordingRow) -> Unit = {},
    onAddRecordingToPlaylist: (RecordingRow) -> Unit = {},
    onDownloadRecording: (RecordingRow) -> Unit = {},
    onPlayMvRecording: (RecordingRow) -> Unit = {},
    onKaraokeRecording: (RecordingRow) -> Unit = {},
    onPerformRecording: (RecordingRow) -> Unit = {},
) {
    if (rows.isEmpty()) return
    item { DiscoverSectionHeader(title = title, trailing = "") }
    items(rows, key = { "$title:${it.id}" }) { row ->
        val tokens = LocalMusicFusionTokens.current
        Card(
            modifier = Modifier.fillMaxWidth()
                .combinedClickable(onClick = { onPlayRecording(rows, row) }),
            shape = RoundedCornerShape(tokens.cardRadius),
            colors = CardDefaults.cardColors(
                containerColor = tokens.songCardBackground,
                contentColor = tokens.onSurface,
            ),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
            // fix105 Box 撑满卡片宽：印戳靠胶囊最右端
            Box(Modifier.fillMaxWidth()) {
                // 歌曲列表行印戳水印（fix37）：-12° 最底层不遮内容
                SourceStampRowWatermark(sourceLabels[row.id].orEmpty())
            Column(
                modifier = Modifier.padding(
                    horizontal = tokens.cardPadding, vertical = 8.dp,
                ),
            ) {
                Text(
                    row.title, fontSize = tokens.bodySize,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        end = sourceStampReserve(
                            sourceLabels[row.id].orEmpty()),
                    ),
                )
                val artists = runCatching {
                    org.json.JSONArray(row.artistsJson).let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }
                            .filter { it.isNotBlank() }
                    }
                }.getOrDefault(emptyList())
                Text(
                    // fix126 来源只留印戳一处，副标题不重复
                    listOf(
                        artists.joinToString(" / "), row.album.orEmpty(),
                    ).filter { it.isNotEmpty() }.joinToString(" · "),
                    fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                    // fix105 副标题同样避让右端印戳
                    modifier = Modifier.padding(
                        end = sourceStampReserve(
                            sourceLabels[row.id].orEmpty()),
                    ),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TrackCardIconActions(
                        onEnqueue = { onEnqueueRecording(row) },
                        onAddToPlaylist = { onAddRecordingToPlaylist(row) },
                        onFavorite = { onFavoriteRecording(row) },
                        isFavorite = row.id in favoriteIds,
                        onDownload = { onDownloadRecording(row) },
                    )
                    // fix163 最近播放补竖三点更多下拉 MV/K歌/演奏
                    TrackMoreMenu(
                        onPlayMv = { onPlayMvRecording(row) },
                        onKaraoke = { onKaraokeRecording(row) },
                        onPerform = { onPerformRecording(row) },
                    )
                }
            }
            }
        }
    }
}

/** 搜索范围 chips（仅搜索结果页，fix263）：全部固定首位。 */
@Composable
private fun DiscoverScopeChips(
    state: DiscoverUiState,
    onScopeChange: (DiscoverScope) -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(
            top = tokens.itemSpacing,
            bottom = tokens.itemSpacing),
    ) {
        if (DiscoverScope.ALL in state.visibleScopes) {
            FilterChip(
                selected = state.scope == DiscoverScope.ALL,
                onClick = { onScopeChange(DiscoverScope.ALL) },
                label = {
                    Text(DiscoverScope.ALL.label, fontSize = tokens.bodySize)
                },
            )
        }
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(tokens.chipSpacing),
            modifier = Modifier.weight(1f),
        ) {
            items(state.visibleScopes.filter {
                it != DiscoverScope.ALL
            }) { scope ->
                // fix85 NAS 未连接也可点选：结果页明示暂不可用
                // 真实空，不置灰到点不动、更不拿在线结果充数
                val nasUnavailable = scope == DiscoverScope.NAS &&
                    state.nasState !=
                    com.musicfusion.app.sync.NasConnectionState.CONNECTED
                FilterChip(
                    selected = state.scope == scope,
                    onClick = { onScopeChange(scope) },
                    label = {
                        Text(
                            if (nasUnavailable) "NAS曲库（未连接）"
                            else scope.label,
                            fontSize = tokens.bodySize,
                        )
                    },
                )
            }
        }
    }
    // fix42：插件子分类chips行已删（与三处标题下拉重复占位）
}

/**
 * 在线分区标题行（fix41）：标题 +「在线音乐」小字灰色不加粗紧跟，
 * 最右侧插件下拉过滤（默认全部，三处共用同一选择状态）。
 */
@Composable
private fun OnlineSectionHeader(
    title: String,
    plugins: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    loading: Boolean = false,
    resourceLabels: Map<String, List<String>> = emptyMap(),
) {
    val tokens = LocalMusicFusionTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // fix260 同上：音源行与继续听间距收小
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            title, fontSize = tokens.sectionTitleSize,
            fontWeight = FontWeight.SemiBold, color = tokens.onBackground,
        )
        Text(
            "在线音乐", fontSize = tokens.captionSize,
            color = tokens.onSurfaceMuted, maxLines = 1,
            modifier = Modifier.padding(start = 6.dp),
        )
        Spacer(Modifier.weight(1f))
        if (plugins.isNotEmpty()) {
            PluginFilterDropdown(plugins, selected, onSelect, resourceLabels)
        } else if (loading) {
            // fix155 无缓存首拉时下拉先占位（同胶囊尺寸、半透明
            // 不可点），名单到达原地变可点，不迟出不跳版
            Card(
                shape = RoundedCornerShape(999.dp),
                colors = CardDefaults.cardColors(
                    containerColor = tokens.songCardBackground.copy(alpha = 0.5f),
                    contentColor = tokens.onSurfaceMuted,
                ),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
                Text(
                    "全部 ▾",
                    fontSize = tokens.bodySize, maxLines = 1,
                    modifier = Modifier.padding(
                        horizontal = tokens.cardPadding,
                        vertical = tokens.chipSpacing,
                    ),
                )
            }
        }
    }
}

/**
 * 插件子分类下拉（fix105 三处分区，fix109 搜索结果页同口径）：
 * 「全部 ▾」胶囊 + 下拉内搜索快速定位 + 只列有结果的插件 +
 * 单击选中。搜索页去掉横滑 chips 长排改用此下拉。
 */
@Composable
private fun PluginFilterDropdown(
    plugins: List<String>,
    selected: String?,
    onSelect: (String?) -> Unit,
    resourceLabels: Map<String, List<String>> = emptyMap(),
) {
    val tokens = LocalMusicFusionTokens.current
    var expanded by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    Box {
        Card(
            onClick = { expanded = true },
            shape = RoundedCornerShape(999.dp),
            colors = CardDefaults.cardColors(
                containerColor = tokens.songCardBackground,
                contentColor = tokens.onSurface,
            ),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
            Text(
                "${selected ?: "全部"} ▾",
                fontSize = tokens.bodySize, maxLines = 1,
                modifier = Modifier.padding(
                    horizontal = tokens.cardPadding,
                    vertical = tokens.chipSpacing,
                ),
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false; query = "" },
        ) {
            DropdownMenuItem(
                text = { Text("全部") },
                onClick = {
                    expanded = false; query = ""
                    onSelect(null)
                },
            )
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("搜索平台") },
                singleLine = true,
                modifier = Modifier.width(220.dp)
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
            Column(
                modifier = Modifier.heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                val filtered = plugins.filter {
                    query.isBlank() ||
                        it.contains(query.trim(), ignoreCase = true)
                }
                if (filtered.isEmpty()) {
                    DropdownMenuItem(
                        text = { Text("无匹配平台") },
                        onClick = {},
                        enabled = false,
                    )
                }
                filtered.forEach { name ->
                    DropdownMenuItem(
                        text = {
                            // fix171 来源选择处标提供资源（有才标）
                            val labels = resourceLabels[name]
                            Text(
                                if (labels.isNullOrEmpty()) name
                                else "$name · ${labels.joinToString("/")}",
                            )
                        },
                        onClick = {
                            expanded = false; query = ""
                            onSelect(name)
                        },
                    )
                }
            }
        }
    }
}

/** 全部榜单单独页（fix41）：全列单平台榜单，点卡进详情。 */
@Composable
private fun AllChartsPage(
    pluginName: String,
    cards: List<ChartCardUi>,
    onBack: () -> Unit,
    onOpenChart: (Int) -> Unit,
    miniPlayerVisible: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    Column(
        modifier = Modifier.fillMaxSize()
            .themeGlowBackground(tokens)
            .padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) {
                Text("‹ 返回", fontSize = tokens.bodySize)
            }
            Text(
                "全部榜单", fontSize = tokens.sectionTitleSize,
                fontWeight = FontWeight.SemiBold,
                color = tokens.onBackground,
            )
            if (pluginName.isNotEmpty()) Text(
                pluginName, fontSize = tokens.captionSize,
                color = tokens.onSurfaceMuted,
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(bottom = if (miniPlayerVisible) 76.dp else tokens.screenPadding),
            verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
            modifier = Modifier.padding(top = tokens.itemSpacing),
        ) {
            itemsIndexed(cards.chunked(2)) { rowIndex, pair ->
                Row(
                    horizontalArrangement =
                        Arrangement.spacedBy(tokens.itemSpacing),
                ) {
                    pair.forEachIndexed { col, card ->
                        ChartCard(
                            card = card, selected = false,
                            onClick = { onOpenChart(rowIndex * 2 + col) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

/**
 * 一页三态之结果区：范围行在搜索框下，五页签结果同页
 * 下方显示；类型选中态只认 VM searchTab 一份。
 */
@Composable
private fun SearchResultsContent(
    state: DiscoverUiState,
    onScopeChange: (DiscoverScope) -> Unit,
    onSearchPluginFilterChange: (String?) -> Unit,
    onOpenSearchAlbum: (SearchAlbumCardUi) -> Unit = {},
    onOpenSearchArtist: (SearchArtistCardUi) -> Unit = {},
    onOpenSearchPlaylist: (Int) -> Unit = {},
    onPlaySearchMv: (Int) -> Unit = {},
    onToggleSource: (String) -> Unit,
    onLoadMore: () -> Unit,
    onPlay: (MergedTrackUi, Int) -> Unit,
    onPlayMv: (MergedTrackUi, Int) -> Unit,
    onKaraoke: (MergedTrackUi) -> Unit,
    onPerform: (MergedTrackUi) -> Unit = {},
    onDownload: (MergedTrackUi, DownloadTarget) -> Unit,
    onEnqueue: (MergedTrackUi) -> Unit = {},
    onFavorite: (MergedTrackUi) -> Unit = {},
    onAddToPlaylist: (MergedTrackUi) -> Unit = {},
    miniPlayerVisible: Boolean = false,
) {
    val tokens = LocalMusicFusionTokens.current
    DiscoverScopeChips(state, onScopeChange)
    // fix248 五页签：单曲保持按来源分条不合并+印戳；
    // 专辑/作者由当前范围可见单曲结果按来源聚合；
    // 歌单为已加载推荐歌单标题匹配（明示）；MV 切页签
    // 时 VM 懒加载真 mvSearch。范围胶囊口径不变，
    // 本地/NAS 范围下歌单/MV 明示在线资源不充数。
    // fix85 范围过滤口径不变（原 LazyColumn 内计算上提，
    // 五页签共用同一可见集，保留原下标传 onPlay）。
    val visibleResults = state.results.withIndex().filter {
        (_, track) ->
        when (state.scope) {
            DiscoverScope.ALL -> true
            DiscoverScope.LOCAL -> track.sources.any {
                it.kind == BadgeKind.LOCAL_FILE
            }
            DiscoverScope.NAS -> track.sources.any {
                it.kind == BadgeKind.NAS_FILE
            }
            DiscoverScope.ONLINE -> track.sources.any { src ->
                src.kind == BadgeKind.ONLINE &&
                    (state.searchPluginFilter == null ||
                        src.label == state.searchPluginFilter)
            }
        }
    }
    val visibleTracks = visibleResults.map { it.value }
    val albumCards = SearchTabLogic.deriveAlbums(visibleTracks)
    val artistCards = SearchTabLogic.deriveArtists(visibleTracks)
    val onlineScope = state.scope == DiscoverScope.ALL ||
        state.scope == DiscoverScope.ONLINE
    val playlistCards = if (onlineScope)
        SearchTabLogic.matchPlaylists(
            state.recommendedPlaylists, state.keyword)
    else emptyList()
    // 在线插件子分类（fix109 改参照发现页三处下拉设计）：
    // 仅选中「在线音乐」时显示（全部不显示口径不变），
    // 「全部 ▾」下拉+搜索快速定位+只列有结果的插件+单击选中，
    // 去掉横滑 chips 长排。
    // fix264 搜索结果平台下拉同规则：常用优先，其余
    // 按名称/导入时间（旧口径按结果到达序，常用被冲）
    val onlinePluginNames = com.musicfusion.app.settings
        .PluginDropdownSort.sort(
            state.results.flatMap { it.sources }
                .filter { it.kind == BadgeKind.ONLINE }
                .map { it.label },
            favorites = state.searchCommonNames,
            sortMode = state.pluginDropdownSortMode,
            commonParticipates =
                state.pluginDropdownCommonParticipates,
            installedAtMs = state.pluginInstalledAtMs,
        )
    if (state.scope == DiscoverScope.ONLINE &&
        onlinePluginNames.isNotEmpty() &&
        state.searchTab != SearchResultTab.MV &&
        state.searchTab != SearchResultTab.PLAYLISTS
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .padding(bottom = tokens.itemSpacing),
        ) {
            Text(
                "在线音乐平台", fontSize = tokens.bodySize,
                color = tokens.onSurfaceMuted,
            )
            Spacer(Modifier.weight(1f))
            PluginFilterDropdown(
                plugins = onlinePluginNames,
                selected = state.searchPluginFilter,
                onSelect = onSearchPluginFilterChange,
                resourceLabels = state.pluginResourceLabels,
            )
        }
    }
    state.searchMessage?.let { message ->
        Text(
            message, fontSize = tokens.bodySize,
            color = tokens.secondary,
            modifier = Modifier.padding(bottom = tokens.itemSpacing),
        )
    }
    if (state.searching) Text(
        if (state.searchTotalCount > 0)
            "正在搜索…已搜 ${state.searchDoneCount}/" +
                "${state.searchTotalCount} 个来源" +
                if (state.searchFailedCount > 0)
                    "（${state.searchFailedCount} 个失败/超时）"
                else ""
        else "正在聚合搜索…",
        fontSize = tokens.bodySize,
        color = tokens.onSurfaceMuted,
    ) else if (state.hasSearched) {
        // fix258 条数状态行：搜完才报当前页签总数，
        // 搜索中不拿旧数冒充总数
        val currentCount = when (state.searchTab) {
            SearchResultTab.TRACKS -> visibleResults.size
            SearchResultTab.ALBUMS -> albumCards.size
            SearchResultTab.ARTISTS -> artistCards.size
            SearchResultTab.PLAYLISTS -> playlistCards.size
            SearchResultTab.MV -> state.searchMvResults.size
        }
        Text(
            "${state.searchTab.label}共 $currentCount 条",
            fontSize = tokens.bodySize,
            color = tokens.onSurfaceMuted,
        )
    }
    LazyColumn(
        contentPadding = PaddingValues(bottom = if (miniPlayerVisible) 76.dp else tokens.screenPadding),
        verticalArrangement = Arrangement.spacedBy(tokens.itemSpacing),
    ) {
        // fix248 能力明示（专辑/作者/歌单）：结果来源
        // 如实说明，不冒充插件类型搜索全量
        SearchTabLogic.capabilityNote(
            state.searchTab, state.searchDeclaredTypeCounts, state.keyword,
        )?.let { note ->
            item {
                Text(
                    note, fontSize = tokens.captionSize,
                    color = tokens.onSurfaceMuted,
                )
            }
        }
        when (state.searchTab) {
            SearchResultTab.TRACKS -> {
                // fix85 按范围只列该来源真实结果，口径不变：
                // 本地/NAS 没有就共 0 条真实空，不拿在线充数
                if (visibleResults.isEmpty() && !state.searching &&
                    state.hasSearched
                ) {
                    item {
                        Text(
                            when (state.scope) {
                                DiscoverScope.LOCAL ->
                                    "本地音乐中共 0 条「" +
                                        state.keyword.trim() +
                                        "」：本地曲库里没有这首歌，" +
                                        "不会拿在线音乐结果充数"
                                DiscoverScope.NAS ->
                                    when (state.nasState) {
                                        com.musicfusion.app.sync
                                            .NasConnectionState
                                            .CONNECTED ->
                                            "NAS曲库中共 0 条「" +
                                                state.keyword
                                                    .trim() +
                                                "」：服务器中没有" +
                                                "这首歌，不会拿" +
                                                "在线音乐结果充数"
                                        com.musicfusion.app.sync
                                            .NasConnectionState
                                            .UNCONFIGURED ->
                                            "NAS曲库暂不可用：" +
                                                "NAS服务器未配置，" +
                                                "共 0 条，不会拿" +
                                                "在线音乐结果充数"
                                        com.musicfusion.app.sync
                                            .NasConnectionState
                                            .DISCONNECTED ->
                                            "NAS曲库暂不可用：" +
                                                "NAS服务器已断开，" +
                                                "共 0 条，不会拿" +
                                                "在线音乐结果充数"
                                    }
                                DiscoverScope.ONLINE ->
                                    if (state.results
                                            .isNotEmpty())
                                        "该插件暂无结果，" +
                                            "换「全部插件」看看"
                                    else ""
                                DiscoverScope.ALL -> ""
                            },
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
                items(visibleResults) { (index, track) ->
                    DiscoverTrackCard(
                        track = track,
                        isFavorite = track.isFavoriteIn(
                            state.favoriteIds),
                        serverConnected = state.serverConnected,
                        downloadingKeys = state.downloadingKeys,
                        onPlay = { onPlay(track, index) },
                        onPlayMv = { onPlayMv(track, index) },
                        onKaraoke = { onKaraoke(track) },
                        onPerform = { onPerform(track) },
                        onDownload = { target ->
                            onDownload(track, target)
                        },
                        onEnqueue = { onEnqueue(track) },
                        onFavorite = { onFavorite(track) },
                        onAddToPlaylist = {
                            onAddToPlaylist(track)
                        },
                    )
                }
                if (state.searchHasMore &&
                    state.results.isNotEmpty()
                ) {
                    item {
                        TextButton(
                            onClick = onLoadMore,
                            enabled = !state.searchLoadingMore,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                if (state.searchLoadingMore)
                                    "加载中…"
                                else "加载更多结果",
                            )
                        }
                    }
                }
            }
            SearchResultTab.ALBUMS -> {
                if (albumCards.isEmpty() && !state.searching) {
                    item {
                        Text(
                            "本次结果中没有带专辑名的曲目，" +
                                "专辑页签共 0 条（不编造专辑）",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
                items(albumCards) { card ->
                    SearchCollectionCard(
                        title = card.album,
                        subtitle = listOf(
                            card.artistText,
                            "已搜到 ${card.foundTrackCount} 首",
                        ).filter { it.isNotBlank() }
                            .joinToString(" · "),
                        coverUrl = card.coverUrl,
                        sourceLabel = card.sourceLabel,
                        onClick = { onOpenSearchAlbum(card) },
                    )
                }
            }
            SearchResultTab.ARTISTS -> {
                if (artistCards.isEmpty() && !state.searching) {
                    item {
                        Text(
                            "本次结果中没有作者信息，" +
                                "作者页签共 0 条",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
                items(artistCards) { card ->
                    SearchCollectionCard(
                        title = card.artist,
                        subtitle = "已搜到 " +
                            "${card.foundTrackCount} 首" +
                            if (card.albumCount > 0)
                                " · ${card.albumCount} 张专辑"
                            else "",
                        coverUrl = card.coverUrl,
                        sourceLabel = card.sourceLabel,
                        onClick = { onOpenSearchArtist(card) },
                    )
                }
            }
            SearchResultTab.PLAYLISTS -> {
                if (!onlineScope) {
                    item {
                        Text(
                            "歌单为在线音乐资源，当前" +
                                state.scope.label +
                                "范围共 0 条，不拿本地/NAS " +
                                "结果充数；切「全部」或" +
                                "「在线音乐」看歌单",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                } else if (playlistCards.isEmpty()) {
                    item {
                        Text(
                            if (state.recommendedPlaylists
                                    .isEmpty())
                                "推荐歌单尚未加载完成，" +
                                    "暂无可匹配的歌单；" +
                                    "回发现页加载后再搜"
                            else "已加载推荐歌单中没有标题" +
                                "匹配「" +
                                state.keyword.trim() +
                                "」的歌单，共 0 条",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                }
                items(playlistCards) { card ->
                    SearchCollectionCard(
                        title = card.title,
                        subtitle = card.playCountText.orEmpty(),
                        coverUrl = card.coverUrl,
                        sourceLabel = card.pluginName,
                        onClick = {
                            onOpenSearchPlaylist(
                                SearchTabLogic
                                    .playlistSourceIndex(card))
                        },
                    )
                }
            }
            SearchResultTab.MV -> {
                if (!onlineScope) {
                    item {
                        Text(
                            "MV 为在线音乐资源，当前" +
                                state.scope.label +
                                "范围共 0 条，不拿单曲充数；" +
                                "切「全部」或「在线音乐」" +
                                "看 MV",
                            fontSize = tokens.bodySize,
                            color = tokens.onSurfaceMuted,
                        )
                    }
                } else {
                    if (state.searchMvLoading) {
                        item {
                            Text(
                                "正在向 MV 能力插件搜索「" +
                                    state.keyword.trim() +
                                    "」MV…",
                                fontSize = tokens.bodySize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                    state.searchMvMessage?.let { message ->
                        item {
                            Text(
                                message,
                                fontSize = tokens.bodySize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                    if (!state.searchMvLoading &&
                        state.searchMvMessage == null &&
                        state.searchMvResults.isEmpty()
                    ) {
                        item {
                            Text(
                                "正在准备 MV 搜索…",
                                fontSize = tokens.bodySize,
                                color = tokens.onSurfaceMuted,
                            )
                        }
                    }
                }
                if (onlineScope) {
                    itemsIndexed(state.searchMvResults) {
                        index, card ->
                        SearchCollectionCard(
                            title = card.title,
                            subtitle = listOf(
                                card.artistText,
                                card.durationText,
                                card.playCountText,
                            ).filter { it.isNotBlank() }
                                .joinToString(" · "),
                            coverUrl = card.coverUrl,
                            sourceLabel = card.pluginName,
                            onClick = { onPlaySearchMv(index) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * fix248 专辑/作者/歌单/MV 页签行卡：封面+标题+副题+
 * 右上角来源印戳（与榜单卡同版式），点按进详情。
 */
@Composable
private fun SearchCollectionCard(
    title: String,
    subtitle: String,
    coverUrl: String?,
    sourceLabel: String,
    onClick: () -> Unit,
) {
    val tokens = LocalMusicFusionTokens.current
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        shape = RoundedCornerShape(tokens.cardRadius),
        colors = CardDefaults.cardColors(containerColor = tokens.songCardBackground),
            border = androidx.compose.foundation.BorderStroke(1.dp, tokens.songCardBorderColor)) {
        Box(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.padding(tokens.cardPadding),
                horizontalArrangement =
                    Arrangement.spacedBy(tokens.chipSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!coverUrl.isNullOrBlank()) {
                    CoverImage(
                        CoverSource(coverUrl), title, 52.dp,
                        corner = tokens.cardRadius,
                    )
                } else {
                    Box(
                        modifier = Modifier.size(52.dp)
                            .background(
                                tokens.primary.copy(alpha = 0.22f),
                                RoundedCornerShape(tokens.cardRadius),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            title.take(2),
                            fontSize = tokens.captionSize,
                            fontWeight = FontWeight.Bold,
                            color = tokens.primary, maxLines = 1,
                        )
                    }
                }
                Column(
                    modifier = Modifier.weight(1f)
                        .padding(end = sourceStampReserve(sourceLabel)),
                ) {
                    Text(
                        title, fontSize = tokens.itemTitleSize,
                        fontWeight = FontWeight.Bold,
                        color = tokens.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) Text(
                        subtitle, fontSize = tokens.captionSize,
                        color = tokens.onSurfaceMuted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            SourceStampCard(
                sourceLabel,
                modifier = Modifier.align(Alignment.TopEnd)
                    .padding(4.dp),
            )
        }
    }
}
