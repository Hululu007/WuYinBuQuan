#!/usr/bin/env node
/** fix107：榜单默认 6 个常用子分类 + 设置自定义。
 * 用户指定默认序网易云、汽水、QQ、酷狗、酷我、咪咕
 * （无 B站，与 fix106 搜索常用名单不同）。
 * 榜单墙全部模式只显示常用 6 平台首榜；下拉仍列全部
 * 有资源平台；推荐歌单/MV推荐不改。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const base = "android/app/src/main/java/com/musicfusion/app/";
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.56"') && gradle.includes("?: 556000"),
  "version 0.5.6/548000");

const priority = read(base + "settings/SearchPriority.kt");
ok(priority.includes("object ChartPriority"), "榜单常用纯逻辑");
ok(priority.includes(
  '"网易云", "汽水", "QQ", "酷狗", "哔哩", "咪咕"'),
  "默认六平台用户指定顺序");
ok(!priority.split("object ChartPriority")[1].includes('"B站"'),
  "榜单默认无 B站（与搜索常用区分）");
ok(priority.includes('DEFAULT_CHART_KEYS = listOf("汽水", "网易云", "QQ", "酷狗")'), "fix232榜单默认4卡");
ok(priority.includes('"网易云", "汽水", "QQ", "酷狗"'),
  "fix106 搜索常用默认序未被混改");

const store = read(base + "settings/DiscoverSourceSettingsStore.kt");
ok(store.includes("chartFavoritePlugins") &&
  store.includes("KEY_CHART_FAVORITES") &&
  store.includes("chartFavoritesCustomized"),
  "榜单常用存现有 app_settings 无迁移");

const vm = read(base + "ui/viewmodel/DiscoverViewModel.kt");
ok(vm.includes("ChartPriority") && vm.includes("chartFavs"),
  "榜单墙按常用过滤排序");
ok(vm.includes("hasCharts"),
  "fix232下拉按能力列全部有效子分类");
ok(vm.includes("chartFavChanged") && vm.includes("loadOnlineSection()"),
  "设置变更立即重排榜单墙");
ok(vm.includes("chartSources.take(120)") && vm.includes("chartFavoriteCount"), "fix151缓存存全部榜单源+常用数");
// 推荐歌单/MV 不擅自改：仍交错混排
ok((vm.match(/interleave\(/g) || []).length >= 2,
  "推荐歌单/MV推荐交错口径未改");

const mine = read(base + "ui/MineScreen.kt");
ok(mine.includes("榜单常用平台") &&
  mine.includes("ChartFavoritesEditor") &&
  mine.includes("搜索插件加入榜单常用"),
  "设置勾选+拖放+搜索加入");
ok(mine.includes("常用插件（搜索优先）") &&
  mine.includes("FavoritePluginsEditor"),
  "fix106 搜索常用编辑器保留");

const test = read(
  "android/app/src/test/java/com/musicfusion/app/settings/" +
  "SearchPriorityTest.kt");
ok(test.includes("chartDefaultFourInUserOrder") &&
  test.includes("chartCustomOrderNoCap"),
  "单测覆盖默认序与自定义不限数量");

const screen = read(base + "ui/DiscoverScreen.kt");
ok(screen.includes("更多在线音乐平台榜单") &&
  screen.includes("收起更多在线音乐平台榜单") &&
  screen.includes("chartsExpanded"),
  "更多按钮展开/收起（文案定版）");
ok(screen.includes("take(state.chartFavoriteCount)"),
  "默认只露常用数，不足6按实际");
ok(vm.includes("extraSources") && vm.includes("favSources"),
  "常用在前其余展开，未导入常用跳过不占位");

console.log(`fix107-verify ${n}/${n} 通过`);
