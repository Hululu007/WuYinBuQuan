#!/usr/bin/env node
/** fix47 静态断言：胶囊图标+提示/可视化按钮/qq.js兼容/六页样式统一。 */
import assert from "node:assert";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, "..", "android/app/src/main/java/com/musicfusion/app");
const read = (p) => readFileSync(join(app, p), "utf8");
const player = read("ui/PlayerScreen.kt");
const engine = read("plugin/QuickJsPluginEngine.kt");
const library = read("ui/LibraryScreen.kt");
const karaoke = read("ui/KaraokeScreen.kt");
const appNav = read("ui/AppNav.kt");
const mine = read("ui/MineScreen.kt");
let passed = 0;
const check = (n, c) => { assert(c, n); passed++; console.log(`ok - ${n}`); };
check("胶囊桌面歌词图标", player.includes('"LRC"'));
check("胶囊播放暂停图标", player.includes("ic_player_pause") && player.includes("ic_player_play"));
check("点按提示3秒淡出", player.includes("CONTROL_HINT_DELAY_MS = 3_000L") && !player.includes("delay(5_000)") && player.includes("fadeOut")); // fix82 统一常量
check("胶囊深色半透明底(fix50口径)", player.includes("color = Color(0xE61A2038),") && !player.includes("navigationBar ?: tokens.card"));
check("可视化图标按钮", player.includes("R.drawable.ic_visualizer"));
check("无platform不拒导入", !engine.includes("未导出 platform") && engine.includes("inferMusicFreePlatform"));
check("platform推断含QQ", engine.includes('"QQ音乐"'));
check("选项卡半透明卡色", library.includes("containerColor = tokens.card"));
check("K歌背景统一", !karaoke.includes("stageGradientStart") && !karaoke.includes("background(tokens.background)")); // fix53 单层Column同构
check("新图标存在", existsSync(join(here, "../android/app/src/main/res/drawable/ic_desktop_lyric.xml")) && existsSync(join(here, "../android/app/src/main/res/drawable/ic_visualizer.xml")));
check("可视化面板fix75", player.includes("CustomizePanel") && appNav.includes("onVisualizerEffectChange")); // fix75 作废直达设置
check("可视化窗口入口保留", mine.includes("打开可视化窗口"));
console.log(`fix47 verify ${passed} checks passed`);
