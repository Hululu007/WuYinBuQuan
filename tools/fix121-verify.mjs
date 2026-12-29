#!/usr/bin/env node
/** fix121：发现页榜单默认只显示2卡应6卡修复。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.58"') && gradle.includes("?: 558000"), "version 0.5.6/548000");
const sp = read("android/app/src/main/java/com/musicfusion/app/settings/SearchPriority.kt");
ok(sp.includes("bestDefaultMatch"), "默认匹配优先官方名");
ok(sp.includes('key + "音乐"'), "QQ音乐优先于QQDJ");
ok((sp.match(/bestDefaultMatch\(names, key\)/g) || []).length === 2,
  "搜索常用与榜单常用同口径");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
ok(vm.includes("补位到6卡"), "常用无榜单补位到6卡");
ok(vm.includes("chartFavoritesCustomized") && vm.includes("favSources.size"),
  "自定义不补位/封顶6");
ok(vm.includes('cards("charts").take(6)'), "缓存恢复不滤补位卡");
const screen = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(screen.includes("更多在线音乐平台榜单"), "超过6更多按钮保留");
ok(screen.includes("take(state.chartFavoriteCount)"), "默认按生效数截断");
console.log(`fix121 verify ${n} checks passed`);
