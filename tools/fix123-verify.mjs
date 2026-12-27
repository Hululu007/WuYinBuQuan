#!/usr/bin/env node
/** fix123：推荐歌单/MV推荐常用优先。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.86"') && gradle.includes("?: 486000"),
  "version 0.4.86/486000");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
ok(vm.includes("val priorityPlugins = if (commonFirst) plugins.sortedBy"), "常用优先排序插件（fix145开关开）");
ok(vm.includes("SearchPriority") && vm.includes("sourceSettings.favoritePlugins"),
  "默认/自定义常用同序");
ok((vm.match(/priorityPlugins\.mapNotNull/g) || []).length === 2,
  "推荐歌单与MV推荐两段同口径");
ok(vm.includes("reorderCachedCards"), "缓存同序重排");
ok((vm.match(/reorderCachedCards\(/g) || []).length >= 3,
  "歌单/MV缓存恢复均重排");
ok(vm.includes("favChanged"), "常用变更立即重排");
const sp = read("android/app/src/main/java/com/musicfusion/app/settings/SearchPriority.kt");
ok(sp.includes('"网易云", "QQ", "酷狗", "汽水", "酷我", "咪咕", "B站"'),
  "默认常用序网易云/QQ/酷狗/汽水/酷我/咪咕/B站");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes('SettingsEntry("常用插件", "设置 › 界面与导航 › 发现页 › 搜索"'), "常用插件搜索归界面与导航");
ok(mine.includes('SettingsEntry("榜单常用平台", "设置 › 界面与导航 › 发现页 › 榜单"'), "榜单常用搜索归界面与导航");
ok(mine.indexOf("fix132 发现页设置归类") < mine.indexOf("if (settingsPage == SettingsPage.PLUGINS)"), "常用/榜单常用不在插件页");
for (const title of ["底部菜单","发现页","主题","播放可视化","播放控制","NAS服务器","存储管理","下载设置","在线播放默认音质","播放设置","版本与更新","开源许可"])
  ok(mine.includes(`"${title}", expand`), `板块伸缩 ${title}`);
console.log(`fix123 verify ${n} checks passed`);
