#!/usr/bin/env node
/**
 * 发现页印戳/无MV置灰/快捷入口验证（静态断言，不编译 Android）。
 * 运行：node tools/discover-entries-verify.mjs
 * 覆盖：插件音源右上角印戳水印（半透明/旋转/描边/去重，不占行，
 *       原来源 chips 行移除）/ 下载下拉无 MV 音源时 MV 两项置灰
 *       标注「无MV音源」/ 顶部快捷入口已删（入口去重，底部菜单管导航）/
 *       行内 MV（无音源置灰）/K歌快捷及 AppNav 接线。
 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const ui = join(here, "..", "android/app/src/main/java/com/musicfusion/app/ui");
const discover = readFileSync(join(ui, "DiscoverScreen.kt"), "utf8");
const nav = readFileSync(join(ui, "AppNav.kt"), "utf8");
const stamp = readFileSync(join(ui, "SourceStamp.kt"), "utf8");

let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log(`ok - ${name}`);
};

// 1) 印戳水印
// fix37：行印戳 -10° 双圈外环水印（SourceStamp 组件），卡片回正
// fix101 分色后 alpha 0.65 保证官方主色可辨
check("印戳无边框分色+旋转", stamp.includes("StampRing") &&
  stamp.includes("rotationZ = -10f") && !stamp.includes(".border(") &&
  stamp.includes("zIndex(1f)") &&
  discover.includes("SourceStampRowWatermark("));
check("印戳来源去重", discover.includes("track.sources.map { it.label }.distinct()"));
check("原来源 chips 行已移除", !discover.includes("track.sources.forEach { badge ->"));
check("印戳在标题行右侧", discover.includes("Row(verticalAlignment = Alignment.Top)"));

// 2) 无 MV 音源置灰
check("MV 下载两项无音源标注", discover.includes("下载 MV 到本地（无MV音源）") &&
  discover.includes("下载 MV 到 NAS 服务器（无MV音源）"));
check("MV 下载 available 守卫", (discover.match(
  /available = hasMv/g) || []).length === 2);
check("菜单项 available 置灰", discover.includes("enabled = available && !submitting"));

// 3) 快捷入口
check("顶部快捷入口已删", !discover.includes('"MV频道"') &&
  !discover.includes("onOpenMv") && !nav.includes("onOpenMv"));
check("行内 MV 无音源置灰标注", readFileSync(join(ui, "TrackCardActions.kt"), "utf8").includes('"MV（无）"') &&
  readFileSync(join(ui, "TrackCardActions.kt"), "utf8").includes("enabled = hasMv") && discover.includes("TrackMoreMenu("));
check("行内 MV 接线进剧院", nav.includes("container.playerViewModel.enterMv()") &&
  nav.includes("onPlayMv = { _, index ->"));
check("行内 K歌点歌切页", nav.includes("container.karaokeViewModel.enterFromPlayer(track)") &&
  readFileSync(join(ui, "TrackCardActions.kt"), "utf8").includes('Text("K歌")'));

console.log(`discover-entries-verify: ${passed} checks passed`);
