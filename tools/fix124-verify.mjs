#!/usr/bin/env node
/** fix124：演奏骨架 + 我的默认不显示 + 向导场景同步。 */
import assert from "node:assert";
import { readFileSync, existsSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.35"') && gradle.includes("?: 535000"),
  "version 0.5.6/535000");

const perf = read(
  "android/app/src/main/java/com/musicfusion/app/ui/PerformanceScreen.kt");
for (const name of ["钢琴", "吉他", "尤克里里", "架子鼓", "古筝", "二胡"])
  ok(perf.includes(`"${name}"`), `六乐器含${name}`);
ok(perf.includes('FOLK("民族")') && perf.includes('WESTERN("西洋")'),
  "民族/西洋分类");
ok(perf.includes("fun filterInstruments") &&
  perf.includes("instrument.aliases.any"), "乐器名+别名搜索匹配");
ok(perf.includes('"练谱"') && perf.includes("练谱入口已预留"),
  "练谱入口预留明示");
ok(perf.includes("Suno）不开发"), "Suno 不开发明示");
ok(perf.includes('title = "演奏"'), "演奏页标题");

const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes('PERFORMANCE("演奏"'), "底部菜单叫演奏");
ok(nav.includes('"performance" to Tab.PERFORMANCE'), "演奏入菜单顺序键");
ok(nav.includes("Tab.PERFORMANCE -> navSettings.performanceEnabled"),
  "演奏开关过滤");
ok(nav.includes("Tab.PERFORMANCE -> PerformanceScreen("), "演奏页接线");
ok(nav.includes(".setPerformanceEnabled(scene.performance)"),
  "向导场景落演奏开关");
ok(existsSync(join(r,
  "android/app/src/main/res/drawable/ic_tab_performance.xml")),
  "演奏图标资源存在");

const store = read(
  "android/app/src/main/java/com/musicfusion/app/settings/NavSettingsStore.kt");
ok(store.includes("val libraryEnabled: Boolean = false"),
  "我的默认不显示");
ok(!store.includes("isExistingUser") &&
  store.includes('libraryEnabled = dao.get(KEY_LIBRARY) == "true"'),
  "我的默认关（存量同口径，fix127）");
ok(store.includes('KEY_PERFORMANCE = "nav.performance_enabled"'),
  "演奏开关持久化键");
ok(store.includes('"discover", "mv", "karaoke", "performance"'),
  "默认顺序含演奏");

const wizard = read(
  "android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt");
ok(wizard.includes("PERFORMANCE_WRITE(") && wizard.includes('"演奏写歌"'),
  "向导场景含演奏");
ok(!wizard.includes("演奏（乐器演奏）尚未上线"), "删演奏未上线旧文案");
ok((wizard.match(/library = false/g) || []).length === 1 &&
  (wizard.match(/library = true/g) || []).length === 6,
  "fix215只有全能型我的默认关");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/WriteSongScreen.kt").includes("Suno 不开发"), "写歌页 Suno 不开发明示");

const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes("Tab.PERFORMANCE to"), "设置底部菜单含演奏开关行");
ok(mine.includes("「我的」默认不显示，可在此开启"),
  "设置明示我的可开启恢复");

const test = read(
  "android/app/src/test/java/com/musicfusion/app/ui/PerformanceInstrumentsTest.kt");
ok(test.includes("categoryFilter") && test.includes("nameAndAliasSearch"),
  "演奏纯逻辑单测");
console.log(`fix124 verify ${n} checks passed`);
