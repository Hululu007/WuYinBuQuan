#!/usr/bin/env node
/** fix134：榜单加载提示就近更多按钮+已加载/总数动态。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0; const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const g = read("android/app/build.gradle.kts");
ok(g.includes('?: "0.4.75"') && g.includes("?: 475000"), "version 0.4.75/475000");
ok(g.includes('archivesName.set("wuyinbuquan-v$appVersionName")'), "APK名带v");
const s = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(s.includes("chartLoadedPluginCount") && s.includes("chartTotalPluginCount"), "榜单进度计数状态");
ok(s.includes("chartHintNearButton") && s.includes("!chartHintNearButton"), "推荐MV出内容后顶部转圈撤下");
ok(s.indexOf("榜单加载中 · 已加载") < s.indexOf('"更多在线音乐平台榜单"'), "转圈统计在更多按钮前");
ok(s.includes("state.chartLoadedPluginCount") && s.includes("state.chartTotalPluginCount"), "统计动态绑定");
const v = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
ok(v.includes("chartLoadedPluginCount =\n                                                    acc.size"), "逐插件到达更新已加载数");
ok(v.includes("chartTotalPluginCount =\n                                                    plugins.size"), "总插件数动态");
ok(s.includes("榜单暂时没加载出来") && s.includes("onRetryCharts"), "榜单失败可重试");
ok(s.includes("chartPlaceholderCount"), "占位卡防跳动");
const a = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(a.includes("onRetryCharts = container.discoverViewModel::retryCharts"), "重试接线");
ok(v.includes("按段补空") && v.includes("fun retryCharts()"), "缓存先显按段补空+重试重拉");
ok(a.includes("backupInFlight") && a.includes("正在备份，请勿重复点击"), "备份防重连点不双弹");
ok(a.includes("本机保存成功：加密备份已保存"), "本机保存成功提示");
console.log(`fix134 verify ${n} checks passed`);
