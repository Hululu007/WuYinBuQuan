#!/usr/bin/env node
/** fix119：底部多余空白全页修复（动态胶囊预留+根padding移入滚动）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.83"') && gradle.includes("?: 483000"), "version 0.4.83/483000");
const ui = "android/app/src/main/java/com/musicfusion/app/ui/";
const disc = read(ui + "DiscoverScreen.kt");
ok(!disc.includes("PaddingValues(bottom = 76.dp)"), "发现三处无固定76dp预留");
ok((disc.match(/miniPlayerVisible \? 76|miniPlayerVisible\) 76/g) || []).length >= 3, "发现/全部榜单/搜索动态预留");
ok(read(ui + "CollectionDetailScreen.kt").includes("miniPlayerVisible) 76.dp"), "集合详情动态预留");
ok(read(ui + "AppNav.kt").includes("miniPlayerVisible = playerState.title.isNotEmpty()"), "胶囊显隐联动");
for (const f of ["DiscoverScreen","LibraryScreen","MineScreen","MvChannelScreen","RadioScreen","PlaylistDetailScreen"]) {
  const t = read(ui + f + ".kt");
  ok(!t.includes(".padding(tokens.screenPadding)"), f + " 根容器无四边padding死条");
  ok(t.includes("bottom = tokens.screenPadding") || t.includes("else tokens.screenPadding"), f + " 底部间距移入滚动contentPadding");
}
console.log(`fix119 verify ${n} checks passed`);
