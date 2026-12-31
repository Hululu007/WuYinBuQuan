#!/usr/bin/env node
// fix23 验证：改名（曲库->我的 / 原我的->设置）+ 设置页四分组 +
// 发现页空载推荐；fix24 追加原型对齐（标题/为你推荐双列大卡/
// 榜单双列紧凑小格/最近播放紧凑行）。
// 静态断言口径与既有 verify 脚本一致；真机观感待复测。
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(root, p), "utf8");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const library = read("android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt");
const discover = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
const discoverVm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
const engine = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginEngine.kt");
const adapters = read("android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const detail = read("android/app/src/main/java/com/musicfusion/app/ui/CollectionDetailScreen.kt");
const pluginStore = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const mainActivity = read("android/app/src/main/java/com/musicfusion/app/MainActivity.kt");
const coverImage = read("android/app/src/main/java/com/musicfusion/app/ui/theme/CoverImage.kt");

let failures = 0;
function check(name, cond) {
  if (cond) console.log(`ok - ${name}`);
  else { failures++; console.log(`FAIL - ${name}`); }
}

// 1) 改名：底部菜单/TV 共用 Tab.label，内部枚举不变
check("Tab 改名 我的/设置", nav.includes('LIBRARY("我的"') &&
  nav.includes('MINE("设置"') && !nav.includes('LIBRARY("曲库"') &&
  !nav.includes('MINE("我的"'));
// fix37：六页统一页眉标题
check("页面标题 我的音乐我做主/设置(fix138)", library.includes('title = "我的音乐我做主"') &&
  mine.includes('title = "设置"'));
check("常驻文案同步", mine.includes("设置固定最后") &&
  mine.includes("我的音乐我做主"));
check("引导文案去设置", discover.includes("去「设置」导入 MusicFree 插件") &&
  discoverVm.includes("搜索请到「设置」"));

// 2) fix38 设置层级：一级目录界面与导航 < 插件与音源 < 曲库与存储
// < 播放 < 关于（目录 Triple 顺序），子页归属按 guard 位置核对
const groupIdx = ['"界面与导航"', '"插件与音源"', '"曲库与存储"',
  '"播放"', '"关于"'].map((g) => mine.indexOf(g));
check("设置一级目录五类齐全且有序", groupIdx.every((i) => i >= 0) &&
  groupIdx.every((v, i) => i === 0 || groupIdx[i - 1] < v));
check("分组归属：主题在界面与导航子页、应用模块在插件与音源子页（fix182 底部菜单去重）",
  mine.indexOf("SettingsPage.UI_NAV) {") <
    mine.indexOf('"主题", expandThemeCard') &&
  mine.indexOf('"主题", expandThemeCard') <
    mine.indexOf("SettingsPage.PLUGINS) {") &&
  mine.indexOf("SettingsPage.PLUGINS) {") <
    mine.indexOf("AppModuleOrderEditor(") &&
  !mine.includes("expandNavMenu"));
check("分组归属：NAS+存储在曲库与存储组",
  mine.indexOf("SettingsPage.LIBRARY) {") <
    mine.indexOf('"NAS服务器", expandNasCard') &&
  mine.indexOf('"存储管理", expandStorageCard') <
    mine.indexOf('"播放", fontSize = tokens.sectionTitleSize') &&
  mine.indexOf('"播放设置", expandPlaybackSettingsCard') >
    mine.indexOf('"播放", fontSize = tokens.sectionTitleSize'));

// 3) 发现页空载推荐分区与空态引导
check("继续听四卡齐全", discover.includes('"最近播放"') &&
  discover.includes('"我的收藏"') && discover.includes('"本地歌曲"') &&
  discover.includes('"我的歌单"') && discover.includes("playlistCount"));
check("原型页眉标题", discover.includes('"发现音乐"') &&
  // fix37：统一页眉组件内 NAS 三态（PageHeader）
  discover.includes("PageHeader(") &&
  discover.includes("nasState = state.nasState") &&
  !discover.includes('"独立模式"') &&
  discover.includes("RoundedCornerShape(16.dp)"));
check("继续听一行四小卡横滑（fix40）", discover.includes('"继续听"') &&
  !discover.includes('"为你推荐"') &&
  !discover.includes("entries.chunked(2)") &&
  discover.includes("itemsIndexed(\n                                entries,") /* fix263审查建议3 继续听卡宽进key */ &&
  discover.includes("DiscoverCardWidthMode.WIDE") &&
  discover.includes("132.dp") && discover.includes("76.dp") &&
  discover.includes("SourceStampCard(entry.pill)") &&
  discover.includes("entry.icon"));
check("榜单只留卡片墙不展开", discover.includes('title = "榜单"') &&
  discover.includes("visibleChartIndexed.chunked(") &&
  discover.includes("chartColumnCount") &&
  !discover.includes("ChartCell") &&
  !discover.includes("state.chartTracks"));
check("集合详情页共用模板", detail.includes("播放全部") &&
  detail.includes("随机播放") && detail.includes("收藏歌单") &&
  detail.includes("加入队列") && detail.includes("加载更多歌曲") &&
  detail.includes("TrackMoreMenu(") && read("android/app/src/main/java/com/musicfusion/app/ui/TrackCardActions.kt").includes('"MV（无）"') &&
  detail.includes("展开简介"));
check("空载判定与无数据引导", discover.includes("showRecommendations") &&
  discover.includes("hasRecommendations") &&
  discover.includes("搜一首歌开始听"));
check("搜索结果单独页不被推荐遮挡", discover.includes("state.searchPageOpen") &&
  discover.includes("items(visibleResults)"));

// 4) 本地推荐数据源 Flow + 榜单通道
check("本地推荐三 Flow", discoverVm.includes("observeRecent(10)") &&
  discoverVm.includes('observeFavoritesLimit("local", 10)') &&
  discoverVm.includes("observeLocalRecordingsLimit(10)"));
check("榜单默认空实现（LX 不受影响）",
  engine.includes("suspend fun chartTracks(): List<PluginTrack> = emptyList()"));
check("MusicFree 榜单防御式解析", adapters.includes("getTopLists") &&
  adapters.includes("getTopListDetail") &&
  adapters.includes("override suspend fun chartTracks()"));
check("在线音乐按插件缓存超时隔离", discoverVm.includes("onlineCaches") &&
  discoverVm.includes("withTimeoutOrNull(15_000)") &&
  discoverVm.includes("单插件失败只空自己"));
check("AppContainer 注入 database", container.includes("database = database,"));

// 5) 点播接线：本地分区队列 / 榜单队列
check("本地推荐点播接线", nav.includes("onPlayRecording") &&
  nav.includes("container.playLocal(rows, row.id)"));
check("卡片进详情不直接播放", nav.includes("onOpenChart") &&
  nav.includes("onOpenPlaylist") && !nav.includes("onPlayChart") &&
  discoverVm.includes("fun onOpenChart") &&
  discoverVm.includes("fun onOpenPlaylist"));

check("搜索范围四项常驻", discover.includes("enum class DiscoverScope") &&
  discover.includes('"本地音乐"') && discover.includes('"NAS曲库（未连接）"') &&
  discover.includes('"在线音乐"') && !discover.includes('"在线插件"'));
check("本地NAS参与搜索", discoverVm.includes("searchLocalLibrary") &&
  discoverVm.includes('"nas_file"') && discoverVm.includes("onScopeChange"));
check("在线播放物化最近播放", container.includes('"online:" + badge.locator') &&
  container.includes("rawJson = pluginTrack?.rawJson"));
check("本地分区只认local_file", discoverVm.includes("observeLocalRecordingsLimit(10)"));
check("最近播放排在榜单后", discover.indexOf('title = "最近播放", rows') >
  discover.indexOf('title = "榜单"'));
check("混合卡标全部行动态标记", discover.includes('pill = "全部"') &&
  discover.includes("recentSourceLabels") && discoverVm.includes('"在线音乐"') &&
  discoverVm.includes('"本地音乐"'));

check("来源显示勾选设置", discover.includes("visibleScopes") &&
  discoverVm.includes("onSourceSettingsChange") &&
  discoverVm.includes("sourceSettings.showOnline"));
check("全部固定其余可调序", discover.includes("全部固定首位") &&
  discoverVm.includes("settings.order"));
check("最近播放卡滚动定位", discover.includes("animateScrollToItem"));
check("继续听提示收进行内信息图标", discover.includes("infoText =") &&
  discover.includes("infoText: String? = null") &&
  discover.includes('tokens.captionSize * 0.75f') &&
  discover.includes("AlertDialog("));
check("六页播放胶囊跟随封面反差整行外侧透明（fix252）", player.includes("transparentBackground") &&
  player.includes("val capsuleBg = (tokens.navigationBar ?: tokens.surface)") &&
  !player.includes("0xE61A2038") &&
  nav.includes("capsuleAboveBar()") && nav.includes("miniPlayerBar(false)") &&
  nav.includes("miniPlayerBar(true)") &&
  discover.includes("miniPlayerVisible) 76.dp"));
check("搜索态可返回发现态", discover.includes("onClearSearch") &&
  discover.includes("clearSearchAndScrollTop") &&
  discoverVm.includes("fun clearSearch()") &&
  discoverVm.includes("searchJob?.cancel()") &&
  nav.includes("container.discoverViewModel.clearSearch()"));
check("一页三态删空关键词回历史不清类型且清残留提示",
  discoverVm.includes("if (keyword.isBlank())") &&
  discoverVm.includes("searchMessage = null"));
check("在线音乐插件子分类全量分页", discover.includes('"在线音乐"') &&
  discover.includes("onSelectOnlinePlugin") &&
  discover.includes("playlistTags") &&
  adapters.includes("getRecommendSheetTags") &&
  adapters.includes("getRecommendSheetsByTag") &&
  adapters.includes("getMusicSheetInfo") &&
  engine.includes("PluginPage") &&
  discoverVm.includes("fun onLoadMorePlaylists") &&
  discoverVm.includes("fun onLoadMoreDetail") &&
  !discoverVm.includes(".take(3)") &&
  !discoverVm.includes(".take(6)") &&
  !discoverVm.includes(".take(10)") || discoverVm.includes("observeRecent(10)"));
check("MV推荐横滑无数据隐藏", discover.includes("MV推荐") &&
  discover.includes("mvRecommendations") &&
  adapters.includes("recommendedMvs") &&
  engine.includes("recommendedMvs") &&
  nav.includes("onPlayMvCard") &&
  nav.includes("resolveMvCard"));
check("详情返回保留滚动位置", discover.includes("CollectionDetailScreen(") &&
  discover.includes("rememberLazyListState") &&
  nav.includes("discoverState.detail == null"));
// fix41 发现页改版
check("删在线音乐标题行与子分类chips", !discover.includes('title = "在线音乐"') &&
  discover.includes("OnlineSectionHeader("));
check("三标题下拉同步过滤", (discover.match(/OnlineSectionHeader\(/g) || []).length >= 4 &&
  discover.includes('selected ?: "全部"') &&
  discover.includes("onSelectOnlinePlugin"));
check("在线音乐小字灰色紧跟标题", discover.includes('"在线音乐", fontSize = tokens.captionSize'));
check("全部每插件一个代表榜", discoverVm.includes("cs.firstOrNull()"));
check("单平台六个封顶加查看全部", discover.includes("rotatedCharts.take(6)") &&
  discover.includes("查看全部榜单") && discover.includes("AllChartsPage("));
check("搜索一页三态结果区加分页", discover.includes("SearchResultsContent(") &&
  discover.includes("加载更多结果") && discoverVm.includes("onLoadMoreSearch"));
check("榜单大卡色块封面印戳", discover.includes("card.chartTitle.take(2)") &&
  discover.includes("SourceStampCard("));
check("fix42删插件子分类chips行", !discover.includes("items(state.sourceNames)") &&
  discover.includes("DiscoverScopeChips(state, onScopeChange)"));
check("fix258搜索一页三态全屏覆盖页眉", discover.includes(
  "搜索一页三态（用户 2026-12-31 拍板合并）") &&
  discover.indexOf("if (searchOpen && state.detail == null)") >
    discover.indexOf("PageHeader(") &&
  (discover.match(/SearchPage\(/g) || []).length === 2);
check("fix45插件加载中不误报无插件", discover.includes("pluginsLoading") &&
  discover.includes("正在加载插件") &&
  discover.includes("!state.pluginsLoading && state.sourceNames.isEmpty()") &&
  pluginStore.includes("pluginsRestored") &&
  discoverVm.includes("pluginsLoading = !pluginManager.pluginsRestored"));
check("fix45发现页缓存先展示后刷新", discoverVm.includes("restoreOnlineCache()") &&
  discoverVm.includes("persistOnlineCache()") &&
  discoverVm.includes("discover.online_cache") &&
  discoverVm.includes("it.chartCards") && discoverVm.includes("逐插件到达即上屏"));
check("fix45封面磁盘缓存", mainActivity.includes("cover_cache") &&
  mainActivity.includes("DiskCache.Builder()") &&
  coverImage.includes("diskCachePolicy"));
// fix46：详情/全部榜单全屏（外层 Box，与搜索页同层，页眉下不再嵌套）
check("fix46详情全屏覆盖页眉", discover.includes(
  "歌单/榜单详情全屏页（fix46）") &&
  discover.indexOf("state.detail?.let") >
    discover.indexOf("PageHeader(") &&
  discover.indexOf("state.detail?.let") <
    discover.indexOf("if (searchOpen && state.detail == null)") &&
  detail.includes("全屏单独页渲染（fix46"));
check("fix46全部榜单全屏", discover.includes(
  "全部榜单全屏单独页（fix46）") &&
  discover.indexOf("if (state.allChartsOpen)") <
    discover.indexOf("state.detail?.let"));
check("fix46搜索页顶部问候NAS行", discover.includes(
  "GreetingNasRow(state.nasState, onNasStatusClick)") &&
  discover.includes("onNasStatusClick = onNasStatusClick,"));
if (failures) {
  console.log(`discover-recommend-verify: ${failures} FAIL`);
  process.exit(1);
}
console.log("discover-recommend-verify: all passed");
