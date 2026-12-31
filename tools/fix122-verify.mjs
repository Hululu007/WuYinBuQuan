#!/usr/bin/env node
/** fix122：榜单默认6卡加载占位。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.82"'), "version 0.5.1");
const s = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(s.includes("chartPlaceholderCount"), "占位计数");
ok(s.includes("minOf(4, state.chartFavoriteCount"), "fix232未满4占位补齐");
ok(s.includes("榜单加载中…"), "加载中明示");
ok(s.includes("state.chartsLoading"), "仅加载中占位");
console.log(`fix122 verify ${n} checks passed`);
