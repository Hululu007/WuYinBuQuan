import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const entities = read(
  "android/app/src/main/java/com/musicfusion/app/data/db/Entities.kt");
const database = read(
  "android/app/src/main/java/com/musicfusion/app/data/db/AppDatabase.kt");
const downloader = read(
  "android/app/src/main/java/com/musicfusion/app/download/LocalDownload.kt");
const container = read(
  "android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const appNav = read(
  "android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const test = read(
  "android/app/src/test/java/com/musicfusion/app/download/DownloadRetryLogicTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.14"') && gradle.includes("?: 414000"),
  "version 0.4.14/414000");

// DB v3 迁移只加可空列
ok(database.includes("version = 4") &&
  database.includes("MIGRATION_2_3") &&
  database.includes("MIGRATION_3_4") &&
  database.includes("addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)"),
  "room v4 migration registered (fix88 adds quality columns)");
for (const col of ["plugin_id", "source_locator", "raw_json"])
  ok(database.includes(`ADD COLUMN ${col} TEXT`) &&
    entities.includes(`@ColumnInfo(name = "${col}")`),
    `download_tasks column ${col}`);

// 入队保存插件定位信息（音频带全，MV 只有 pluginId 不误触发）
ok(appNav.includes("pluginId = badge.pluginId") &&
  appNav.includes("sourceLocator = badge.locator") &&
  appNav.includes("rawJson = pluginTrack.rawJson"),
  "audio enqueue carries plugin locator + rawJson");
ok(downloader.includes("pluginId = request.pluginId") &&
  downloader.includes("sourceLocator = request.sourceLocator") &&
  downloader.includes("rawJson = request.rawJson") &&
  downloader.includes("pluginId = row.pluginId"),
  "task row persists and restores plugin info");

// 重试先重新取链，旧任务回落
ok(downloader.includes("reresolveFirst = DownloadRetryLogic.hasPluginInfo(") &&
  downloader.includes("if (reresolveFirst && hasPluginInfo)"),
  "retry reresolves first when plugin info present");
ok(container.includes("reresolve = { request, quality ->") &&
  container.includes("pluginManager.playPlugins()") &&
  container.includes("plugin.downloadUrl(") &&
  container.includes("QualityLogic.parseTier(quality)") &&
  container.includes("QualityTier.STANDARD"),
  "container wires reresolve by tier name (fix88 four tiers)");

// 首次 403/404/410 自动重新取链一次
ok(downloader.includes("statusCode == 403 || statusCode == 404 || statusCode == 410") &&
  downloader.includes("shouldAutoReresolve(") &&
  downloader.includes("STAGE_RERESOLVED") &&
  downloader.includes("STAGE_DOWNGRADED") &&
  downloader.includes("nextReresolveQuality("),
  "stale-link reresolve same tier then downgrade, once each (fix88)");
ok(downloader.includes("throw DownloadHttpException(conn.responseCode)") &&
  !downloader.includes('check(conn.responseCode in 200..299)'),
  "http status carried as typed exception");
ok(downloader.includes("catch (e: CancellationException)") &&
  downloader.includes("自动重新取链也不能把已取消任务复活"),
  "cancellation not revived by auto reresolve");

// 失败文案人话保留状态码
for (const text of [
  "已重新取链并自动换档仍失败，请换一个来源下载",
  "已重新取链仍失败，请换一个来源下载",
  "重新取链未成功，请稍后重试或换一个来源下载",
  "该任务未保存插件信息无法重新取链，请移除后从搜索结果重新下载",
]) ok(downloader.includes(text), `failure message: ${text.slice(0, 12)}...`);

// NAS 重试本批不改（范围控制，PR 风险栏注明）
ok(downloader.includes('if (row.target in setOf("nas", "mv")) return false'),
  "nas mirror retry untouched this batch");

// 纯逻辑单测覆盖
for (const t of [
  "staleLinkStatusesOnly403404410",
  "autoReresolveStandardThenLowOnlyOnceEach",
  "hasPluginInfoNeedsPluginIdAndLocatorOrRaw",
  "failureMessageIsHumanAndKeepsStatusCode",
]) ok(test.includes(`fun ${t}`), `unit test ${t}`);

console.log(`fix87-verify: ${n} 项全过`);
