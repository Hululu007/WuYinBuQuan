#!/usr/bin/env node
/**
 * 底部菜单入口开关验证（静态断言，不编译 Android）。
 * 运行：node tools/nav-entries-verify.mjs
 * 覆盖：发现页顶部快捷入口已删 / NavSettingsStore 四键持久化
 *       （缺键默认启用）/ AppNav visibleTabs 过滤（发现/我的/设置常驻）
 *       与当前页被关回发现 / TV 左栏同口径 / 设置页三开关接线。
 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, "..", "android/app/src/main/java/com/musicfusion/app");
const discover = readFileSync(join(app, "ui/DiscoverScreen.kt"), "utf8");
const nav = readFileSync(join(app, "ui/AppNav.kt"), "utf8");
const mine = readFileSync(join(app, "ui/MineScreen.kt"), "utf8");
const tv = readFileSync(join(app, "ui/tv/TvLayout.kt"), "utf8");
const store = readFileSync(join(app, "settings/NavSettingsStore.kt"), "utf8");
const container = readFileSync(join(app, "AppContainer.kt"), "utf8");
const daos = readFileSync(join(app, "data/db/Daos.kt"), "utf8");

let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log(`ok - ${name}`);
};

// 1) 发现页顶部快捷入口已删，行内 MV/K歌保留
check("发现页无顶部快捷入口", !discover.includes('"MV频道"') &&
  !discover.includes("onOpenMv") && !nav.includes("onOpenMv"));
check("行内 MV/K歌保留", discover.includes('"MV（无）"') &&
  discover.includes('Text("K歌")'));

// 2) 持久化四键，缺键默认启用
check("四键齐全", ["nav.library_enabled", "nav.mv_enabled",
  "nav.karaoke_enabled", "nav.radio_enabled"]
  .every((k) => store.includes(`"${k}"`)));
check("缺键默认启用", (store.match(/!= "false"/g) || []).length === 4);
check("容器装配", container.includes("val navSettingsStore = NavSettingsStore("));

// 3) AppNav 可见过滤与回发现
check("发现/我的/设置常驻", nav.includes("Tab.DISCOVER, Tab.LIBRARY, Tab.MINE -> true"));
check("MV/K歌/电台按开关过滤", !nav.includes("Tab.LIBRARY -> navSettings.libraryEnabled") &&
  nav.includes("Tab.MV -> navSettings.mvEnabled") &&
  nav.includes("Tab.KARAOKE -> navSettings.karaokeEnabled") &&
  nav.includes("Tab.RADIO -> navSettings.radioEnabled"));
check("底部菜单只渲染可见项", nav.includes("visibleTabs.forEach { tab ->"));
check("当前页被关回发现", nav.includes("LaunchedEffect(visibleTabs)") &&
  nav.includes("if (current !in visibleTabs)") &&
  nav.includes("current = Tab.DISCOVER"));

// 4) TV 左栏同口径
check("TV 左栏可见集参数", tv.includes("visibleTabs: List<Tab> = Tab.entries") &&
  tv.includes("visibleTabs.forEachIndexed") &&
  nav.includes("visibleTabs = visibleTabs,"));

// 5) 设置页三开关（发现/我的/设置常驻无开关）
check("我的页底部菜单卡", mine.includes('"底部菜单"') &&
  mine.includes("NavTabToggleRow("));
check("三开关接线", ["Tab.MV", "Tab.KARAOKE", "Tab.RADIO"]
  .every((t) => mine.includes(`onNavTabToggle(${t}, it)`)) &&
  !mine.includes("onNavTabToggle(Tab.LIBRARY"));
check("常驻项无开关", !mine.includes("onNavTabToggle(Tab.DISCOVER") &&
  !mine.includes("onNavTabToggle(Tab.LIBRARY") &&
  !mine.includes("onNavTabToggle(Tab.MINE") &&
  mine.includes("发现/我的/设置常驻"));
check("AppNav 开关分发", nav.includes("setLibraryEnabled(enabled)") &&
  nav.includes("setMvEnabled(enabled)") &&
  nav.includes("setKaraokeEnabled(enabled)") &&
  nav.includes("setRadioEnabled(enabled)"));

// 6) 我的=人物图标 / 设置=齿轮图标（行业常规，fix34）
check("我的人物设置齿轮", nav.includes(
  'LIBRARY("我的", com.musicfusion.app.R.drawable.ic_tab_mine)') &&
  nav.includes(
  'MINE("设置", com.musicfusion.app.R.drawable.ic_tab_settings)') &&
  !nav.includes("ic_tab_library"));

// 7) 本地歌曲只列 local_file 来源，在线物化记录不混入（fix34）
check("本地歌曲只列本地文件", daos.includes("observeLocalRecordings") &&
  daos.includes("s.kind = 'local_file'") &&
  nav.includes(".observeLocalRecordings()") &&
  nav.includes("(localTracks + nasTracks + favorites)"));

console.log(`nav-entries-verify: ${passed} checks passed`);
