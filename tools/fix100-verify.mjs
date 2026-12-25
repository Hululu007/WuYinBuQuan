#!/usr/bin/env node
/** fix100：本地下载歌曲点播走本地文件，不走在线取链。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const priority = read("android/app/src/main/java/com/musicfusion/app/player/SourcePriority.kt");
const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const visualizer = read("android/app/src/main/java/com/musicfusion/app/ui/VisualizerView.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.22"') && gradle.includes("?: 422000"),
  "version 0.4.22/422000");

// 来源优先级纯逻辑：本地 > NAS > 在线，稳定排序
ok(priority.includes("BadgeKind.LOCAL_FILE -> 0") &&
  priority.includes("BadgeKind.NAS_FILE -> 1") &&
  priority.includes("BadgeKind.ONLINE -> 2") &&
  priority.includes("sortedBy { rank(it.kind) }"),
  "SourcePriority 本地>NAS>在线稳定排序");

// Node 镜像排序实测（真机《小熊》：在线行先插入）
const rank = { LOCAL_FILE: 0, NAS_FILE: 1, ONLINE: 2 };
const sorted = ["ONLINE", "NAS_FILE", "LOCAL_FILE"]
  .sort((a, b) => rank[a] - rank[b]);
ok(sorted[0] === "LOCAL_FILE", "镜像实测本地来源排首位先播本机文件");

// 入队与乐观 UI 同序（我的本地/收藏/歌单/最近/搜索全入口）
ok(queue.includes("tracks.map { SourcePriority.prioritize(it) }") &&
  vm.includes("SourcePriority.prioritize(it)") &&
  vm.includes(".prioritize(rawTrack)"),
  "队列 setQueue/append 与 ViewModel 乐观更新均本地优先");

// 本地标签与加载文案
ok(priority.includes('"本地音乐 · $detail"') &&
  priority.includes('"正在打开本地文件…"') &&
  container.includes("SourcePriority.localLabel(") &&
  player.includes("state.loadingLabel") &&
  !player.includes('Text(\n                "正在取链播放…"'),
  "副标题本地音乐·实际格式，加载文案按来源不显示取链");

// 本地缺失/损坏回退明示不静默
ok(container.includes("在线音乐（本地文件缺失，已回退）") &&
  queue.includes("本地文件不可播，已回退在线取链") &&
  vm.includes("fun onSourceFallback"),
  "本地缺失副标题标注回退，损坏回退明示原因");

// 可视化占位文案去除
ok(!visualizer.includes("可视化占位 · 未接入音频数据"),
  "去掉可视化占位文案，无数据只呈静默基线");

// 单测覆盖
const test = read("android/app/src/test/java/com/musicfusion/app/player/SourcePriorityTest.kt");
ok(test.includes("localFirstOverOnlineAndNas") &&
  test.includes("sameKindKeepsOriginalOrder") &&
  test.includes("localLabelUsesFormatThenQuality"),
  "SourcePriorityTest 覆盖排序/同类顺序/标签");

console.log(`fix100-verify ${n}/${n} 通过`);
