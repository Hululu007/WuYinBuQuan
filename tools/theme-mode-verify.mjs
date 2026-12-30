#!/usr/bin/env node
// fix25 验证：主题风格（经典/圆角/歌词舞台）× 白天/黑夜模式正交切换。
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(root, p), "utf8");
const theme = read("android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const mainActivity = read("android/app/src/main/java/com/musicfusion/app/MainActivity.kt");
let failures = 0;
const check = (name, cond) => {
  if (cond) console.log(`ok - ${name}`);
  else { failures++; console.log(`FAIL - ${name}`); }
};
check("四风格枚举", theme.includes('CLASSIC("经典"') &&
  theme.includes('ROUNDED("圆角"') && theme.includes('PROTOTYPE("原型"') &&
  theme.includes('STAGE("歌词舞台"'));
check("白天黑夜跟随系统", theme.includes('LIGHT("白天")') &&
  theme.includes('DARK("黑夜")') && theme.includes('SYSTEM("跟随系统")') &&
  theme.includes("isSystemInDarkTheme()"));
check("圆角令牌大圆角", theme.includes("cardRadius = 20.dp") &&
  theme.includes("miniPlayerRadius = 24.dp"));
check("圆角黑夜原型暗黑配色", theme.includes("0xFF0D1119") &&
  theme.includes("0xFF7EE0C3") && theme.includes("RoundedDarkTokens"));
check("每风格浅深两套", ["ClassicDarkTokens", "RoundedTokens",
  "RoundedDarkTokens", "PrototypeTokens", "PrototypeLightTokens",
  "StageLightTokens"]
  .every((n) => theme.includes(n)) &&
  theme.includes("fun tokensFor(style: ThemeStyle, dark: Boolean)"));
check("主题背景绘制 import 齐全",
  theme.includes("import androidx.compose.ui.Modifier") &&
  theme.includes("import androidx.compose.foundation.Canvas"));
check("原型主题背景光晕与半透明卡片", theme.includes("0xFF0B0E14") &&
  theme.includes("0x47406EBE") && theme.includes("0x3826967D") &&
  theme.includes("0x0EFFFFFF") && theme.includes("0xEB0A0D14") &&
  theme.includes("drawBackground")); 
check("全屏沉浸底部无白边", mainActivity.includes("enableEdgeToEdge()") &&
  nav.includes("window.navigationBarColor = Color.Transparent.toArgb()") &&
  nav.includes("tokens.navigationBar ?: tokens.surface"));
check("模式持久化", theme.includes('"theme.mode"') &&
  theme.includes("fun setThemeMode") &&
  theme.includes("val themeMode: ThemeMode = ThemeMode.DARK")); // fix252 新装默认深色
check("设置页模式 chips", mine.includes("ThemeModeChips") &&
  mine.includes('"颜色"') && mine.includes("onThemeModeChange"));
check("推荐主题预设一键搭配", mine.includes("RecommendedThemes") &&
  mine.includes('"原型推荐"') && mine.includes('"魔幻暗黑"') &&
  mine.includes('"清新明亮"') && mine.includes('"经典浅白"') &&
  mine.includes('"经典深黑"') &&
  mine.includes('"舞台沉浸"') && !mine.includes('"原型暗黑"') &&
  mine.includes("themePresets.chunked(2)"));
check("主题区统一分项", mine.includes('"推荐主题一键搭配') &&
  mine.includes('"风格"') && mine.includes('"颜色"'));
check("AppNav 全局与弹层传模式", nav.includes("mode = themeSettings.themeMode") &&
  nav.includes("container.themeStore::setThemeMode"));
check("播放页圆角/原型走经典布局且传模式",
  player.includes("ThemeStyle.PROTOTYPE -> ClassicPlayer") &&
  player.includes("mode = themeMode"));
if (failures) { console.log(`theme-mode-verify: ${failures} FAIL`); process.exit(1); }
console.log("theme-mode-verify: all passed");
