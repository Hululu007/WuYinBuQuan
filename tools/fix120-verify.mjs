#!/usr/bin/env node
/** fix120：收藏歌曲下载无反应修复。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.89"') && gradle.includes("?: 489000"), "version 0.4.89/489000");
const ui = "android/app/src/main/java/com/musicfusion/app/ui/";
const nav = read(ui + "AppNav.kt");
ok(nav.includes("openDownloadForRecording"), "收藏/歌单下载接线");
ok(nav.includes("正在提交下载："), "提交即明示");
ok(nav.includes("下载提交/结果在播放页可见"), "播放页下载提示可见");
ok(nav.includes("BadgeKind.ONLINE"), "下载优先在线来源");
ok(nav.includes("无在线来源可重新下载"), "无在线来源明示");
ok(read(ui + "LibraryScreen.kt").includes("onDownloadTrack"), "收藏行下载按钮");
ok(read(ui + "PlaylistDetailScreen.kt").includes("onDownloadTrack"), "歌单行下载按钮");
ok(read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt").includes("trackForRecording"), "单曲组装复用点播口径");
console.log(`fix120 verify ${n} checks passed`);
