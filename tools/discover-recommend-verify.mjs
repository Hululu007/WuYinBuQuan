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

let failures = 0;
function check(name, cond) {
  if (cond) console.log(`ok - ${name}`);
  else { failures++; console.log(`FAIL - ${name}`); }
}

// 1) 改名：底部菜单/TV 共用 Tab.label，内部枚举不变
check("Tab 改名 我的/设置", nav.includes('LIBRARY("我的"') &&
  nav.includes('MINE("设置"') && !nav.includes('LIBRARY("曲库"') &&
  !nav.includes('MINE("我的"'));
check("页面标题 我的/设置", library.includes('SectionTitle("我的")') &&
  mine.includes('"设置", fontSize = tokens.sectionTitleSize'));
check("常驻文案同步", mine.includes("发现/我的/设置常驻") &&
  !mine.includes("onNavTabToggle(Tab.LIBRARY"));
check("引导文案去设置", discover.includes("去「设置」导入 MusicFree 插件") &&
  discoverVm.includes("搜索请到「设置」"));

// 2) 设置页四分组顺序：界面 < 插件与音源 < 曲库与存储 < 播放
const groupIdx = ['"界面"', '"插件与音源"', '"曲库与存储"', '"播放"']
  .map((g) => mine.indexOf(g));
check("设置四分组齐全且有序", groupIdx.every((i) => i >= 0) &&
  groupIdx[0] < groupIdx[1] && groupIdx[1] < groupIdx[2] &&
  groupIdx[2] < groupIdx[3]);
check("分组归属：主题+底部菜单在界面组",
  mine.indexOf('"界面"') < mine.indexOf('"主题"') &&
  mine.indexOf('"底部菜单"') < mine.indexOf('"插件与音源"'));
check("分组归属：NAS+存储在曲库与存储组",
  mine.indexOf('"曲库与存储"') < mine.indexOf('"NAS 服务端"') &&
  mine.indexOf('"存储管理"') < mine.indexOf('"播放"') &&
  mine.indexOf('"播放设置"') > mine.indexOf('"播放"'));

// 3) 发现页空载推荐分区与空态引导
check("推荐集合齐全", discover.includes('"最近播放"') &&
  discover.includes('"我的收藏"') && discover.includes('"本地歌曲"') &&
  discover.includes('"热门榜单"'));
check("原型页眉标题", discover.includes('"发现音乐"') &&
  discover.includes('"独立模式"') &&
  !discover.includes("独立模式运行中") &&
  discover.includes("Color(0xFF22C55E)") &&
  discover.includes("RoundedCornerShape(16.dp)"));
check("为你推荐双列大卡", discover.includes('"为你推荐"') &&
  discover.includes("entries.chunked(2)") &&
  discover.includes("height(112.dp)") &&
  discover.includes("RoundedCornerShape(20.dp)"));
check("榜单双列紧凑小格", discover.includes('title = "榜单"') &&
  discover.includes("state.chartTracks.chunked(2)") &&
  discover.includes("height(76.dp)") &&
  discover.includes('"%02d".format(rank)') &&
  !discover.includes('"插件榜单"'));
check("榜单小格动作收进菜单", discover.includes("ChartCell") &&
  discover.includes('"播放 MV"') && discover.includes('"MV（无）"') &&
  discover.includes("onLongClick = { menuExpanded = true }"));
check("空载判定与无数据引导", discover.includes("showRecommendations") &&
  discover.includes("hasRecommendations") &&
  discover.includes("搜一首歌开始听"));
check("搜索结果不被推荐遮挡", discover.includes("state.results.isEmpty()") &&
  discover.includes("itemsIndexed(state.results)"));

// 4) 本地推荐数据源 Flow + 榜单通道
check("本地推荐三 Flow", discoverVm.includes("observeRecent(10)") &&
  discoverVm.includes('observeFavorites("local")') &&
  discoverVm.includes("recordings().observeAll()"));
check("榜单默认空实现（LX 不受影响）",
  engine.includes("suspend fun chartTracks(): List<PluginTrack> = emptyList()"));
check("MusicFree 榜单防御式解析", adapters.includes("getTopLists") &&
  adapters.includes("getTopListDetail") &&
  adapters.includes("override suspend fun chartTracks()"));
check("榜单超时隔离只拉一次", discoverVm.includes("chartAttemptedFor") &&
  discoverVm.includes("withTimeoutOrNull(15_000)"));
check("AppContainer 注入 database", container.includes("database = database,"));

// 5) 点播接线：本地分区队列 / 榜单队列
check("本地推荐点播接线", nav.includes("onPlayRecording") &&
  nav.includes("container.playLocal(rows, row.id)"));
check("榜单点播接线", nav.includes("onPlayChart") &&
  nav.includes("discoverState.chartTracks, index"));

check("搜索范围四项常驻", discover.includes("enum class DiscoverScope") &&
  discover.includes('"本地文件"') && discover.includes('"NAS曲库（未连接）"') &&
  discover.includes('"在线插件"'));
check("本地NAS参与搜索", discoverVm.includes("searchLocalLibrary") &&
  discoverVm.includes('"nas_file"') && discoverVm.includes("onScopeChange"));
check("在线播放物化最近播放", container.includes('"online:" + badge.locator') &&
  container.includes("rawJson = pluginTrack?.rawJson"));
check("本地分区只认local_file", discoverVm.includes("observeLocalFiles"));
check("最近播放排在榜单后", discover.indexOf('title = "最近播放", rows') >
  discover.indexOf('title = "榜单"'));
check("混合卡标全部行动态标记", discover.includes('pill = "全部"') &&
  discover.includes("recentSourceLabels") && discoverVm.includes("在线插件"));

check("来源显示勾选设置", discover.includes("visibleScopes") &&
  discoverVm.includes("onSourceSettingsChange") &&
  discoverVm.includes("sourceSettings.showOnline"));
check("全部固定其余可调序", discover.includes("全部固定首位不动") &&
  discoverVm.includes("settings.order"));
check("最近播放卡滚动定位", discover.includes("animateScrollToItem"));
check("为你推荐提示收进上标信息图标", discover.includes("infoText = if") &&
  discover.includes("infoText: String? = null") &&
  discover.includes('"i", fontSize = 10.sp') &&
  discover.includes("AlertDialog(") &&
  !discover.includes('trailing = if (state.chartTracks.isNotEmpty())'));
check("发现页播放胶囊实底整行外侧透明", player.includes("transparentBackground") &&
  player.includes("(tokens.navigationBar ?: tokens.card)") &&
  player.includes("copy(alpha = 0.94f)") &&
  nav.includes("if (current != Tab.DISCOVER) miniPlayerBar(false)") &&
  nav.includes("miniPlayerBar(true)") &&
  discover.includes("PaddingValues(bottom = 76.dp)"));
check("搜索态可返回发现态", discover.includes("onClearSearch") &&
  discover.includes("clearSearchAndScrollTop") &&
  discoverVm.includes("fun clearSearch()") &&
  discoverVm.includes("searchJob?.cancel()") &&
  nav.includes("container.discoverViewModel.clearSearch()"));
check("删空关键词回发现且清残留提示",
  discoverVm.includes("if (keyword.isBlank())") &&
  discoverVm.includes("searchMessage = null"));
if (failures) {
  console.log(`discover-recommend-verify: ${failures} FAIL`);
  process.exit(1);
}
console.log("discover-recommend-verify: all passed");
