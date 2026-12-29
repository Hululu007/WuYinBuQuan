#!/usr/bin/env node
/** fix106：聚合搜索提速+常用插件优先。
 * 根因：83 插件无上限并发 launch 同时抢网络/CPU，
 * 每路 20s 外层超时全超时报错。修复：常用第一梯队
 * 并发6先搜逐个上屏、其余并发4后台补齐、单插件封顶、
 * 进度明示、同词缓存、设置勾选+拖放常用（默认网易云第一）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const base = "android/app/src/main/java/com/musicfusion/app/";
const gradle = read("android/app/build.gradle.kts");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.5.63"') && gradle.includes("?: 563000"),
  "version 0.5.6/548000");

const priority = read(base + "settings/SearchPriority.kt");
ok(priority.includes('"网易云", "汽水", "QQ", "酷狗"'),
  "默认常用网易云第一");
ok(priority.includes("TIER1_MAX = Int.MAX_VALUE"), "fix231 勾选不限数量");
ok(priority.includes("fun tiers") && priority.includes("fun ordered"),
  "两梯队+全站顺序纯逻辑");

const store = read(base + "settings/DiscoverSourceSettingsStore.kt");
ok(store.includes("favoritePlugins") &&
  store.includes("KEY_FAVORITES") &&
  store.includes("favoritesCustomized"),
  "常用名单存现有 app_settings 无迁移");

const vm = read(base + "ui/viewmodel/DiscoverViewModel.kt");
ok(vm.includes("Semaphore(6)") && vm.includes("Semaphore(4)"),
  "两梯队并发限流 6/4");
ok(vm.includes("searchOne(plugin, 15_000)") &&
  vm.includes("searchOne(plugin, 12_000)"),
  "单插件超时封顶 15s/12s");
ok(vm.includes("searchCache") && vm.includes("5 * 60_000"),
  "同词缓存 5 分钟秒出后台刷新");
ok(vm.includes("searchDoneCount") && vm.includes("searchFailedCount"),
  "进度已搜/失败计数");
ok(!vm.includes("plugins.forEach { plugin ->\n                    launch {\n                        val page = withTimeoutOrNull(20_000)"),
  "旧无上限并发已移除");

const screen = read(base + "ui/DiscoverScreen.kt");
ok(screen.includes("已搜 ${state.searchDoneCount}"),
  "搜索页进度明示");

const mine = read(base + "ui/MineScreen.kt");
ok(mine.includes("常用插件（搜索优先）") &&
  mine.includes("FavoritePluginsEditor") &&
  mine.includes("恢复默认常用") &&
  mine.includes("搜索插件加入常用"),
  "设置勾选+拖放+恢复默认");

const adapters = read(base + "plugin/Adapters.kt");
ok(adapters.includes("const val DETAIL = 9") &&
  (adapters.match(/EvalPriority\.DETAIL/g) || []).length === 2,
  "歌单/榜单详情最高优先级 DETAIL");
ok(vm.includes("detailCache") && vm.includes("onlineJob?.cancel") &&
  vm.includes("onlineGate = Semaphore(3)"),
  "详情缓存先显+后台让路+后台限流");
ok(read(base + "ui/CollectionDetailScreen.kt").includes("重试加载"),
  "详情失败明示重试");
ok(read("docs/list-loading-policy.md").includes("曲谱"),
  "统一加载口径枚举文档（含曲谱预留）");

console.log(`fix106-verify ${n}/${n} 通过`);
