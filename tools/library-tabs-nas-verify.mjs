#!/usr/bin/env node
/**
 * fix36 验证（静态断言，不编译 Android）：
 * 我的页选项卡+角标+横滑 / NAS 三态替代独立模式文案 /
 * NAS 提示卡页面最下面 / 继续听卡直达选项卡 / 设置高亮定位。
 * 运行：node tools/library-tabs-nas-verify.mjs
 */
import assert from "node:assert";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, "..", "android/app/src/main/java/com/musicfusion/app");
const read = (p) => readFileSync(join(app, p), "utf8");
const library = read("ui/LibraryScreen.kt");
const discover = read("ui/DiscoverScreen.kt");
const mine = read("ui/MineScreen.kt");
const nav = read("ui/AppNav.kt");
const sync = read("sync/SyncManager.kt");
const nasState = read("sync/NasConnectionState.kt");
const chip = read("ui/NasStatusChip.kt");
const container = read("AppContainer.kt");
const serverClient = read("sync/ServerClient.kt");
const localDownload = read("download/LocalDownload.kt");
const daos = read("data/db/Daos.kt");
const adapters = read("plugin/Adapters.kt");

let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log(`ok - ${name}`);
};

// 1) 我的页选项卡：五项顺序（fix44）/角标/横滑/独立滚动空态
check("选项卡五项顺序", library.includes(
  'PLAYLISTS("歌单"), FAVORITES("收藏"), LOCAL("本地"), NAS("NAS"), DOWNLOADS("下载")'));
check("TabRow+HorizontalPager 横滑", library.includes("TabRow(") &&
  library.includes("HorizontalPager(") &&
  library.includes("rememberPagerState"));
check("下载角标=进行中任务数", library.includes(
  'it.status in setOf("pending", "downloading", "tagging")'));
check("四角标数据源", library.includes("state.playlists.size") &&
  library.includes("state.favorites.size") &&
  library.includes("state.localTracks.size"));
check("每页独立 LazyColumn+空态", library.includes("EmptyHint(") &&
  (library.match(/EmptyHint\(/g) || []).length >= 5);

// 2) NAS 提示卡页面最下面（每页内容末尾 item）
const pagerIdx = library.indexOf("HorizontalPager(");
const hintIdx = library.indexOf("NasHintCard(\n                        state = state,");
check("NAS 提示卡在分页内容末尾", hintIdx > pagerIdx &&
  library.includes("页面最下面"));
check("选项卡在提示卡之前", library.indexOf("TabRow(") < hintIdx);

// 3) NAS 三态：枚举文案/灯色/状态驱动
check("三态文案", ["NAS服务器未配置", "NAS服务器已连接", "NAS服务器已断开"]
  .every((t) => nasState.includes(t)));
check("三态灯色灰绿红", chip.includes("0xFF9CA3AF") &&
  chip.includes("0xFF22C55E") && chip.includes("0xFFEF4444"));
check("SyncManager 三态流", sync.includes("val nasState") &&
  sync.includes("refreshNasState") &&
  sync.includes("NasConnectionState.DISCONNECTED") &&
  sync.includes("NasConnectionState.UNCONFIGURED"));
check("启动健康检查", container.includes("syncManager.refreshNasState()"));

// 4) 三态可点跳设置配置并高亮
// fix37：发现页经统一页眉组件展示三态并接线点按
check("发现页眉三态可点", discover.includes("PageHeader(") &&
  discover.includes("onNasStatusClick = onNasStatusClick"));
check("AppNav 直达设置高亮", nav.includes("highlightNasNonce++") &&
  nav.includes("onNasStatusClick = onNasStatusClick"));
// fix37：高亮泛化为 highlightedIndex（设置搜索与 NAS 直达共用）
check("设置页滚动高亮 NAS 卡", mine.includes("highlightNasNonce") &&
  mine.includes("highlightItem(nasIndex)") &&
  mine.includes("highlightedIndex"));

// 5) 继续听卡直达对应选项卡
check("继续听映射选项卡", nav.includes('"favorite" -> LibraryTab.FAVORITES') &&
  nav.includes('"local" -> LibraryTab.LOCAL') &&
  nav.includes("LibraryTab.PLAYLISTS") &&
  nav.includes("current = Tab.LIBRARY"));
check("选项卡请求切页", library.includes("tabRequestNonce") &&
  library.includes("animateScrollToPage(it.ordinal)"));

// 6) 独立模式用户文案清零（注释概念词除外）
for (const [name, src] of [["Library", library], ["Discover", discover],
  ["Mine", mine], ["AppNav", nav], ["SyncManager", sync]]) {
  const userStrings = src.split("\n")
    .filter((l) => l.includes('"') && l.includes("独立模式"));
  check(`${name} 无独立模式用户文案`, userStrings.length === 0);
}

// 7) 工程文档随包
for (const doc of ["README.md", "decisions.md", "process.md",
  "legal-disclaimer.md"]) {
  check(`docs/${doc} 存在`, existsSync(join(here, "..", "docs", doc)));
}

// 8) fix43 选项卡两字 + 页内全称
check("选项卡两字本地", library.includes('LOCAL("本地")') &&
  library.includes('SectionTitle("本地歌曲")'));
// 9) fix43 NAS 下载跟踪：镜像行/轮询/重试/标记/角标含 NAS
check("NAS下载镜像行落库", sync.includes('"nas:$serverId"') &&
  sync.includes("database.downloadTasks().upsert"));
check("NAS下载轮询服务端状态", sync.includes("refreshNasDownloads") &&
  sync.includes("ensureNasPolling") &&
  serverClient.includes('"/api/downloads"'));
check("NAS下载重试走服务端", sync.includes("retryNasDownload") &&
  serverClient.includes("/retry") && nav.includes("retryNasDownload(task)"));
check("NAS下载卡目标标记", library.includes('"MV · NAS"') &&
  library.includes('"移除记录"'));
check("NAS镜像不被本地回收/重试", localDownload.includes(
  'task.target !in setOf("nas", "mv")') &&
  localDownload.includes('row.target in setOf("nas", "mv")'));
check("进我的刷新NAS下载", nav.includes("refreshNasDownloads()"));

// 10) fix44 NAS 选项卡五项 + NAS 页 + 搜索纳入 NAS
check("选项卡五项含NAS", library.includes('NAS("NAS")') &&
  library.includes('PLAYLISTS("歌单")') &&
  library.includes('DOWNLOADS("下载")'));
check("NAS角标未连接为0", library.includes(
  "if (state.nasState == NasConnectionState.CONNECTED)") &&
  library.includes("state.nasTracks.size else 0"));
check("NAS页总数与列表印戳", library.includes("NAS曲库 · 共") &&
  library.includes('stampLabel = "五音不全服务器"'));
check("NAS页未连接引导直达", library.includes("还没配置 NAS 服务器") &&
  library.includes("配置NAS服务器"));
check("NAS曲目同源nas_file", daos.includes("observeNasRecordings") &&
  daos.includes("s.kind = 'nas_file'") &&
  nav.includes("observeNasRecordings()") &&
  nav.includes("nasTracks = nasTracks"));
check("我的搜索纳入NAS", library.includes("visibleNas") &&
  library.includes("搜索歌单、收藏、本地、NAS"));
check("NAS曲可播放队列含nasTracks", nav.includes(
  "(localTracks + nasTracks + favorites)"));

// 11) fix44 封面别名与尺寸升大图
check("封面别名扩酷狗汽水", adapters.includes('"imgurl"') &&
  adapters.includes('"cover_img"') && adapters.includes('"songimg"') &&
  adapters.includes('"album_img"'));
check("封面{size}模板替换", adapters.includes('replace("{size}", "400")'));
check("网易封面param升大图", adapters.includes('"800y800"') &&
  adapters.includes("param="));
check("酷狗封面尺寸段升大图", adapters.includes('kugou.com') &&
  adapters.includes('"/400/"'));

// 12) fix45 NAS 曲库服务端镜像 + 角标下置
check("NAS曲库拉服务端接口", serverClient.includes("listLibrary()") &&
  serverClient.includes('"/api/library"'));
check("NAS镜像落nas_file本地表", sync.includes("refreshNasLibrary()") &&
  sync.includes('it.optString("kind") == "nas_file"') &&
  sync.includes("database.sources().upsert("));
check("同步与下载完成刷NAS镜像", (sync.match(/refreshNasLibrary\(\)/g) || []).length >= 3);
check("进NAS选项卡拉曲库", library.includes("onNasTabShown") &&
  nav.includes("refreshNasLibrary()"));
check("五选项卡统计数文字下方", library.includes("统计数放文字") &&
  library.includes("Column(horizontalAlignment = Alignment.CenterHorizontally)"));

check("网易无param补大图", adapters.includes("music.126.net") &&
  adapters.includes("param=800y800"));
check("插件选择器只传全放行", (nav.match(/arrayOf\("\*\/\*"\)/g) || []).length >= 2 &&
  !nav.includes('"text/javascript", "application/javascript"'));

// fix46：三项分开真调用，作废 fix45 系统弹窗口径
check("导入选择器三项分开", mine.includes("系统文件选择器") &&
  mine.includes("单个插件文件（MT管理器）") && mine.includes("单个插件文件（MP文件管理器）") &&
  !mine.includes("其他文件管理器（MT/MP等）") &&
  mine.includes("onImportPluginFileMt") &&
  mine.includes("onImportPluginFileMp"));
check("MT/MP显式包名真调用", nav.includes("ACTION_GET_CONTENT") &&
  nav.includes("setPackage(installed)") &&
  nav.includes('"bin.mt.plus"') &&
  nav.includes('"io.github.abdurazaaqmohammed.MPManager"') &&
  nav.includes("CATEGORY_OPENABLE") &&
  !nav.includes("createChooser"));
check("未安装明示回退系统选择器", nav.includes("未检测到") &&
  nav.includes("已改用系统文件选择器") &&
  nav.includes("launchPluginFilePicker("));
const manifest = readFileSync(
  join(here, "..", "android/app/src/main/AndroidManifest.xml"), "utf8");
check("Manifest包可见性声明", manifest.includes("<queries>") &&
  manifest.includes('android:name="bin.mt.plus"') &&
  manifest.includes(
    'android:name="io.github.abdurazaaqmohammed.MPManager"'));

console.log(`library-tabs-nas-verify: ${passed} checks passed`);
