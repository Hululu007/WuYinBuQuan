#!/usr/bin/env node
/** fix98：播放详情三项真机反馈（动态背景移入面板/面板浮层/候选相关性）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt")+read("android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt");
const channel = read("android/app/src/main/java/com/musicfusion/app/ui/MvChannelScreen.kt");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const relevance = read("android/app/src/main/java/com/musicfusion/app/player/MvRelevance.kt");
const test = read("android/app/src/test/java/com/musicfusion/app/player/MvRelevanceTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.5.78"') && gradle.includes("?: 578000"),
  "version 0.5.6/548000");

// 1) 动态背景开关移出详情页、进可视化面板，无 MV 置灰说明
ok(!player.includes("DynamicBackgroundRow"),
  "播放详情页不再有动态背景开关行（不挤控制行）");
ok(player.includes("自动搜索候选，选定即生效") &&
  player.includes("enabled = dynamicAvailable"),
  "面板内动态背景开关，fix129自动搜索候选");
ok(vm.includes("mode == MvMode.MV_DETAIL") &&
  vm.includes("toggleMvBackground()"),
  "MV 已加载时开开关立即进背景，不再只记偏好没效果");

// 2) 面板独立浮层 + 图标选中色 + 三种退出
ok(player.includes("fun CustomizeOverlay") &&
  player.includes("Color.Black.copy(alpha = 0.45f)") &&
  player.includes("Alignment.BottomCenter"),
  "可视化面板为遮罩+底部抽屉独立浮层");
ok(player.includes("BackHandler { onClose() }") &&
  player.includes('TextButton(onClick = onClose) { Text("关闭") }'),
  "点遮罩/返回/关闭按钮退出浮层");
ok(player.includes("if (open) tokens.primary") && player.includes("fix225 图标边缘加圆形唱片"),
  "可视化图标打开时显示选中色");
ok((player.match(/CustomizeOverlay\(/g) || []).length >= 3,
  "经典与舞台两布局都走浮层（定义+两处调用）");

// 3) 候选相关性：打分逻辑 + 标注 + 无双匹配明示
ok(relevance.includes("enum class MvMatchKind") &&
  relevance.includes('EXACT("本曲MV", 100)') &&
  relevance.includes('TITLE_ONLY("同名不同歌手", 60)') &&
  relevance.includes('ARTIST_ONLY("同歌手其他MV", 40)'),
  "双匹配/仅歌名/仅歌手分级打分");
ok(vm.includes("classifyMvMatch(") &&
  vm.includes("matchLabel = match.label") &&
  vm.includes("noExactMatch = candidates.none"),
  "候选按相关性排序标注，无双匹配置位");
ok(channel.includes("未找到本曲 MV（歌名与歌手双匹配），以下为相关结果") &&
  channel.includes("candidate.matchLabel?.let"),
  "候选页明示无本曲 MV，卡片带相关性标注");
ok(test.includes("sameTitleDifferentArtistIsTitleOnly") &&
  test.includes("sameArtistDifferentTitleIsArtistOnly") &&
  test.includes("bracketAndSuffixNormalization"),
  "相关性单测覆盖真机三类与归一化");

// Node 镜像打分实测真机截图四候选排序
const norm = (raw) => raw.toLowerCase()
  .replace(/[\(\uFF08\u3010\[][^)\uFF09\u3011\]]*[\)\uFF09\u3011\]]/g, " ")
  .replace(/official music video|official mv|official video|music video|live版|现场版|官方版|完整版|高清版|mv版|live|mv/g, " ")
  .replace(/[^\p{L}\p{N}]/gu, "");
const classify = (tt, ta, ct, ca) => {
  const tm = norm(tt) !== "" && norm(tt) === norm(ct);
  const tas = new Set(ta.map(norm).filter(Boolean));
  const am = tas.size > 0 && ca.map(norm).some((a) => tas.has(a));
  return tm && am ? 100 : tm ? 60 : am ? 40 : 0;
};
const scored = [
  ["小熊", ["桶桶Barrel Barrel"]],
  ["人世间 (Live版)", ["金志文"]],
  ["失眠", ["金志文"]],
  ["小熊", ["金志文"]],
].map(([t, a]) => classify("小熊", ["金志文"], t, a));
ok(JSON.stringify(scored) === JSON.stringify([60, 40, 40, 100]),
  "真机四候选打分：双匹配100置顶，同名60，同歌手40");

console.log(`fix98-verify ${n}/${n} 通过`);
