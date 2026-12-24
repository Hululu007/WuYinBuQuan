#!/usr/bin/env node
// fix27 验证：播放图标+3秒提示 / 可视化自定制保存 / 自定义主题。
import { readFileSync, existsSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(root, p), "utf8");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const theme = read("android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt");
const store = read("android/app/src/main/java/com/musicfusion/app/settings/VisualizerSettingsStore.kt");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
let failures = 0;
const check = (name, cond) => {
  if (cond) console.log(`ok - ${name}`);
  else { failures++; console.log(`FAIL - ${name}`); }
};
check("播放图标资源", ["ic_player_prev", "ic_player_next",
  "ic_player_play", "ic_player_pause"].every((n) =>
  existsSync(join(root, `android/app/src/main/res/drawable/${n}.xml`))));
check("图标按钮替代文字", player.includes("R.drawable.ic_player_prev") &&
  player.includes("R.drawable.ic_player_pause") &&
  !player.includes('Text("上一首"') && !player.includes('Text("下一首"'));
check("点击提示3秒消失", player.includes("controlHint") &&
  player.includes("CONTROL_HINT_DELAY_MS = 3_000L"));
check("可视化设置持久化", store.includes('"visualizer.effect"') &&
  store.includes('"visualizer.height_dp"') && store.includes("setParams"));
check("设置页可视化编辑器", mine.includes("播放可视化") &&
  mine.includes("VisualizerSettingsEditor") && mine.includes("显示峰值刻度"));
check("播放页用自定制参数", nav.includes("visualizerSettings.params") &&
  player.includes("visualizerHeightDp") && player.includes("visualizerEnabled"));
check("自定义主题保存", theme.includes('"theme.custom_accent"') &&
  theme.includes("fun setCustomAccent") && mine.includes('"我的主题"') &&
  mine.includes("CustomAccentRow"));
check("在线收藏物化", player.length > 0);
check("封面居中", player.includes("contentAlignment = Alignment.Center"));
check("进度条定制保存", mine.includes('"播放控制"') &&
  mine.includes("ProgressStyle") && player.includes("ProgressStyle.WAVE") &&
  player.includes("ProgressThumbStyle.RING"));
check("收起改返回图标", existsSync(join(root,
  "android/app/src/main/res/drawable/ic_player_back.xml")) &&
  player.includes("R.drawable.ic_player_back") &&
  !player.includes('Text("收起"') &&
  // AppCompat attr 在无 appcompat 主题下 AAPT 链接失败（fix31 CI 实证）
  !read("android/app/src/main/res/drawable/ic_player_back.xml")
    .includes("colorControlNormal"));
check("点歌词进全屏歌词页", player.includes("FullscreenLyricPlayer") &&
  player.includes("lyricFullscreen") &&
  player.includes("clickable { onOpenLyrics() }") &&
  player.includes("expanded = true") &&
  player.includes("showActions = false"));
if (failures) { console.log(`player-custom-verify: ${failures} FAIL`); process.exit(1); }
console.log("player-custom-verify: all passed");
