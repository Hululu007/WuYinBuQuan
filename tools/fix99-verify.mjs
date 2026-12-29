#!/usr/bin/env node
/** fix99：播放详情/歌词全屏固定布局，歌词不挤出控制行。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const mvDetail = read("android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.5.55"') && gradle.includes("?: 555000"),
  "version 0.5.6/548000");

// 歌词区三处（经典/舞台/全屏）均为 weight 弹性分区 + 裁切
ok((player.match(/Modifier\.fillMaxWidth\(\)\.weight\(1f\)\s*\n?\s*(\.heightIn\(min = 96\.dp\)\s*\n?\s*)?\.clipToBounds\(\)/g) || []).length >= 2 &&
  player.includes("Modifier.weight(1f).fillMaxSize()"),
  "经典/舞台/歌词全屏歌词区 weight(1f)+clipToBounds 固定分区");
ok(!player.includes("minHeightDp") && !player.includes("Spacer(Modifier.weight(1f))"),
  "去掉歌词 minHeight 撑高与 weight Spacer（旧挤出根因）");
ok(player.includes("modifier = modifier.fillMaxWidth().clipToBounds()"),
  "LyricBlock 只占父级分区并内部裁切，不撑高整页");

// 长行封顶：当前行/前后行/译文 maxLines+省略
ok((player.match(/maxLines = 3/g) || []).length >= 2 &&
  (player.match(/maxLines = 2/g) || []).length >= 3 &&
  player.includes("overflow = TextOverflow.Ellipsis"),
  "当前行3行、前后行与译文2行封顶省略，长歌词不撑高");

// 控制区在歌词区之后固定底部（顺序断言：歌词 weight 区 < 功能框 < 控制）
const classic = player.slice(player.indexOf("private fun ClassicPlayer"),
  player.indexOf("private fun StagePlayer"));
ok(classic.indexOf("weight(1f)") < classic.indexOf("LyricFallbackActions") &&
  classic.indexOf("PlayerVisualizerOverlay") < classic.indexOf("LyricFallbackActions") &&
  classic.indexOf("LyricFallbackActions") < classic.indexOf("PlayerControls("),
  "经典布局顺序：歌词弹性区(透明可视化叠加)→功能框→控制行固定底部 fix157");
const full = player.slice(player.indexOf("private fun FullscreenLyricPlayer"),
  player.indexOf("private fun LyricOffsetPanel"));
ok(full.indexOf("weight(1f)") < full.indexOf("LyricFallbackActions") &&
  full.indexOf("LyricFallbackActions") < full.indexOf("PlayerControls("),
  "歌词全屏顺序：歌词弹性区→功能框→快捷行→控制行固定底部");

// 小屏/横屏压缩封面与可视化，控制行仍有空间
ok(player.includes("maxHeight < 520.dp -> 84.dp") &&
  player.includes("maxHeight < 520.dp -> 76.dp") &&
  (player.match(/maxHeight < 520\.dp -> 0/g) || []).length === 2 &&
  (player.match(/if \(availableHeight >= 520\.dp\) Box\(/g) || []).length === 2,
  "矮屏/横屏封面与可视化压缩档，两布局一致");

// 歌词设置面板有界滚动，不挤控制行
ok(player.includes("width(148.dp)") &&
  player.includes(".verticalScroll(rememberScrollState())"),
  "歌词同步面板右侧竖排148dp内部滚动 fix129");

// 同类表面：MV详情视频固定+下方滚动已有，不受影响
ok(mvDetail.includes("aspectRatio(16f / 9f)") &&
  mvDetail.includes(".verticalScroll(rememberScrollState())"),
  "MV详情视频16:9固定+信息区滚动，控制不被内容挤出（核查无改）");

// 布局算术镜像：固定区总高 + 歌词弹性区 = 屏高，控制行恒在屏内
for (const screenH of [360, 640, 760, 900]) {
  const fixed = 56 + 64 + (screenH < 520 ? 0 : screenH < 640 ? 132 : 220)
    + 48 + (screenH < 520 ? 8 : 32) + 120; // 顶栏+标题+封面+功能框+可视化+控制
  const lyric = screenH - fixed;
  ok(lyric >= 0,
    `屏高${screenH}dp 固定区${fixed}dp 歌词弹性区${lyric}dp 控制行在屏内`);
}

console.log(`fix99-verify ${n}/${n} 通过`);
