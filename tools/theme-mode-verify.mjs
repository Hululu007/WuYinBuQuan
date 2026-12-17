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
let failures = 0;
const check = (name, cond) => {
  if (cond) console.log(`ok - ${name}`);
  else { failures++; console.log(`FAIL - ${name}`); }
};
check("三风格枚举", theme.includes('CLASSIC("经典"') &&
  theme.includes('ROUNDED("圆角"') && theme.includes('STAGE("歌词舞台"'));
check("白天黑夜跟随系统", theme.includes('LIGHT("白天")') &&
  theme.includes('DARK("黑夜")') && theme.includes('SYSTEM("跟随系统")') &&
  theme.includes("isSystemInDarkTheme()"));
check("圆角令牌大圆角", theme.includes("cardRadius = 20.dp") &&
  theme.includes("miniPlayerRadius = 24.dp"));
check("圆角黑夜原型暗黑配色", theme.includes("0xFF0D1119") &&
  theme.includes("0xFF7EE0C3") && theme.includes("RoundedDarkTokens"));
check("每风格浅深两套", ["ClassicDarkTokens", "RoundedTokens",
  "RoundedDarkTokens", "StageLightTokens"]
  .every((n) => theme.includes(n)) &&
  theme.includes("fun tokensFor(style: ThemeStyle, dark: Boolean)"));
check("模式持久化", theme.includes('"theme.mode"') &&
  theme.includes("fun setThemeMode") &&
  theme.includes("val themeMode: ThemeMode = ThemeMode.LIGHT"));
check("设置页模式 chips", mine.includes("ThemeModeChips") &&
  mine.includes('"颜色"') && mine.includes("onThemeModeChange"));
check("推荐主题预设一键搭配", mine.includes("RecommendedThemes") &&
  mine.includes('"原型暗黑"') && mine.includes('"清新白天"') &&
  mine.includes('"经典浅色"') && mine.includes('"舞台沉浸"') &&
  mine.includes("themePresets.chunked(2)"));
check("主题区统一分项", mine.includes('"推荐主题一键搭配') &&
  mine.includes('"风格"') && mine.includes('"颜色"'));
check("AppNav 全局与弹层传模式", nav.includes("mode = themeSettings.themeMode") &&
  nav.includes("container.themeStore::setThemeMode"));
check("播放页圆角走经典布局且传模式",
  player.includes("ThemeStyle.CLASSIC, ThemeStyle.ROUNDED -> ClassicPlayer") &&
  player.includes("mode = themeMode"));
if (failures) { console.log(`theme-mode-verify: ${failures} FAIL`); process.exit(1); }
console.log("theme-mode-verify: all passed");
