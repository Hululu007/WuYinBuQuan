#!/usr/bin/env node
/**
 * 发现页印戳/无MV置灰/快捷入口验证（静态断言，不编译 Android）。
 * 运行：node tools/discover-entries-verify.mjs
 * 覆盖：插件音源右上角印戳水印（半透明/旋转/描边/去重，不占行，
 *       原来源 chips 行移除）/ 下载下拉无 MV 音源时 MV 两项置灰
 *       标注「无MV音源」/ 顶部快捷入口四项与底部菜单同目标 /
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

let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log(`ok - ${name}`);
};

// 1) 印戳水印
check("印戳半透明+旋转+描边", discover.includes("alpha(0.55f)") &&
  discover.includes("rotate(-8f)") && discover.includes(".border("));
check("印戳来源去重", discover.includes("track.sources.map { it.label }.distinct()"));
check("原来源 chips 行已移除", !discover.includes("track.sources.forEach { badge ->"));
check("印戳在标题行右侧", discover.includes("Row(verticalAlignment = Alignment.Top)"));

// 2) 无 MV 音源置灰
check("MV 下载两项无音源标注", discover.includes("下载 MV 到本地（无MV音源）") &&
  discover.includes("下载 MV 到 NAS 服务器（无MV音源）"));
check("MV 下载 available 守卫", (discover.match(
  /available = track\.hasMv \|\| track\.mvId != null/g) || []).length === 2);
check("菜单项 available 置灰", discover.includes("enabled = available && !submitting"));

// 3) 快捷入口
check("顶部快捷入口四项", ["MV频道", "K歌", "电台", "曲库"]
  .every((l) => discover.includes(`"${l}"`)));
check("快捷入口 AppNav 同目标接线", nav.includes("onOpenMv = { current = Tab.MV }") &&
  nav.includes("onOpenKaraoke = { current = Tab.KARAOKE }") &&
  nav.includes("onOpenRadio = { current = Tab.RADIO }") &&
  nav.includes("onOpenLibrary = { current = Tab.LIBRARY }"));
check("行内 MV 无音源置灰标注", discover.includes('"MV（无）"') &&
  discover.includes("enabled = track.hasMv || track.mvId != null"));
check("行内 MV 接线进剧院", nav.includes("container.playerViewModel.enterMv()") &&
  nav.includes("onPlayMv = { _, index ->"));
check("行内 K歌点歌切页", nav.includes("container.karaokeViewModel.enqueue(track)") &&
  discover.includes('Text("K歌")'));

console.log(`discover-entries-verify: ${passed} checks passed`);
