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

let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log(`ok - ${name}`);
};

// 1) 我的页选项卡：四项顺序/角标/横滑/独立滚动空态
check("选项卡四项顺序", library.includes(
  'PLAYLISTS("歌单"), FAVORITES("收藏"), LOCAL("本地"), DOWNLOADS("下载")'));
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

console.log(`library-tabs-nas-verify: ${passed} checks passed`);
