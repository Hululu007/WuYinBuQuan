import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const sheet = read("android/app/src/main/java/com/musicfusion/app/ui/DownloadQualitySheet.kt");
const quality = read("android/app/src/main/java/com/musicfusion/app/settings/QualitySettings.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const playerVm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const downloader = read("android/app/src/main/java/com/musicfusion/app/download/LocalDownload.kt");
const entities = read("android/app/src/main/java/com/musicfusion/app/data/db/Entities.kt");
const database = read("android/app/src/main/java/com/musicfusion/app/data/db/AppDatabase.kt");
const library = read("android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt");
const protocol = read("protocol/src/api.ts");
const server = read("server/src/index.ts");
const schema = read("server/src/db/schema.sql");
const serverClient = read("android/app/src/main/java/com/musicfusion/app/sync/ServerClient.kt");
const sync = read("android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt");
const logicTest = read("android/app/src/test/java/com/musicfusion/app/settings/QualityLogicTest.kt");
const retryTest = read("android/app/src/test/java/com/musicfusion/app/download/DownloadRetryLogicTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.20"') && gradle.includes("?: 420000"),
  "version 0.4.20/420000");

// 下载面板两步选（去向+四档音质，置灰/未声明/同时设为默认）
for (const t of ["下载歌曲", "1 · 下载去向", "2 · 下载音质",
  "存本机", "存 NAS", "同时设为默认下载音质", "开始下载",
  "该来源未提供这一档", "未声明可用音质", "以插件实际返回为准",
  "已按下载默认音质"])
  ok(sheet.includes(t), `sheet: ${t}`);
ok(sheet.includes("RoundedCornerShape(topStart = 28.dp") &&
  sheet.includes("size(width = 42.dp, height = 5.dp)") &&
  sheet.includes("RoundedCornerShape(17.dp)") &&
  sheet.includes("RoundedCornerShape(15.dp)") &&
  sheet.includes("heightIn(min = 58.dp)") &&
  sheet.includes("alpha(if (enabled) 1f else 0.45f)") &&
  sheet.includes("alpha(if (enabled) 1f else 0.42f)") &&
  sheet.includes("height(50.dp)"),
  "sheet container values match prototype");
for (const t of ["流畅", "128k", "标准", "320k", "高品质", "FLAC",
  "超清", "FLAC 24bit"])
  ok(quality.includes(`"${t}"`), `tier label ${t}`);

// 设置默认值两处 + 搜索直达
for (const t of ["下载设置", "下载默认音质", "默认下载去向",
  "音质不可用时自动换档", "在线播放默认音质",
  "音质 下载音质 默认音质", "记住上次", "固定本机", "固定 NAS"])
  ok(mine.includes(t), `settings: ${t}`);
ok(quality.includes("DownloadDestMode.REMEMBER") &&
  quality.includes("autoDowngrade: Boolean = true") &&
  quality.includes("quality.download_default") &&
  quality.includes("quality.play_default"),
  "defaults standard/remember/auto-downgrade on, persisted");

// 接线：歌曲卡/集合/播放开面板，MV 排除，确认后提交
ok(appNav.includes("pendingDownload = PendingDownload(") &&
  appNav.includes("downloadSheetHost()") &&
  appNav.includes("target == DownloadTarget.DEVICE") &&
  appNav.includes("MV 目标只选目标直接提交"),
  "audio entries open sheet, MV excluded");
ok(appNav.includes("plugin.downloadUrl(pluginTrack, tier, cap)") &&
  !appNav.includes("plugin.downloadUrl(pluginTrack, QualityTier.STANDARD)") &&
  appNav.includes("requestedQuality = quality.name") &&
  appNav.includes("actualQuality = actualQuality.name"),
  "download resolves selected tier, task carries requested/actual");
ok(queue.includes("httpRecoveryPreferred") && queue.includes("playQuality()") &&
  !queue.includes("preferredQuality") &&
  container.includes("playQuality = { qualitySettingsStore.state.value.playQuality }") &&
  playerVm.includes("actualQuality") &&
  !playerVm.includes("DEFAULT_QUALITY"),
  "playback uses play default tier, actual noted on player");

// DB v4 迁移只加可空列 + 任务行实际音质
ok(database.includes("version = 4") &&
  database.includes("MIGRATION_3_4") &&
  database.includes("ADD COLUMN requested_quality TEXT") &&
  database.includes("ADD COLUMN actual_quality TEXT") &&
  entities.includes('@ColumnInfo(name = "requested_quality")') &&
  entities.includes('@ColumnInfo(name = "actual_quality")'),
  "room v4 migration adds quality columns only");
ok(library.includes("downloadQualityText(task)") &&
  quality.includes("已自动换档"),
  "task row shows actual quality / downgrade note");

// 自动降档开关衔接 fix87 恢复
ok(downloader.includes("autoDowngrade: () -> Boolean") &&
  downloader.includes("STAGE_RERESOLVED") &&
  downloader.includes("自动换档已关") &&
  container.includes("autoDowngrade = { qualitySettingsStore.state.value.autoDowngrade }"),
  "auto-downgrade switch wired into retry recovery");

// NAS quality 全链（protocol/server/client/sync 镜像）
ok(protocol.includes('quality?: "low" | "standard" | "high" | "super"') &&
  server.includes('quality: "TEXT"') &&
  server.includes("view.quality") &&
  schema.includes("quality       TEXT") &&
  serverClient.includes('body.put("quality", it)') &&
  sync.includes("quality = actualQuality?.lowercase()") &&
  sync.includes("serverQuality"),
  "nas download carries quality end to end");

// 纯逻辑单测覆盖
for (const t of ["labelsMatchPrototypeFourTiers",
  "availableTiersNormalizesBothPluginDialects",
  "preselectFallsToHighestNotAboveDefault",
  "downgradeOneTierStopsAtLow",
  "resolveDestExplicitModeAndNasFallback",
  "taskQualityTextShowsActualAndDowngrade"])
  ok(logicTest.includes(`fun ${t}`), `unit test ${t}`);
ok(retryTest.includes("fun fix88FourTierReresolveAndAutoDowngradeSwitch"),
  "unit test fix88 retry tiers");

console.log(`fix88-verify: ${n} 项全过`);
