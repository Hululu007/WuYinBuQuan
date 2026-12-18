#!/usr/bin/env node
/**
 * MV 页 / K 歌页体验打磨验证（静态代码，未编译验证的镜像断言）：
 * - 纯逻辑镜像：频道候选去重保最高可信度、搜索/取链代次丢弃旧结果、
 *   已选伴奏再点不重播、上传/下载/取链防重、MV 静音视频随歌曲
 *   暂停/恢复/无歌曲时钟自由播放的决策表；
 * - 静态断言：列表 key、假按钮标签已移除、整页可滚、整卡可点、
 *   错误可见、令牌高度、无障碍语义等回归点仍在源码中；
 * - Kotlin 括号平衡粗检（字符串模板感知分词）。
 * 运行：node tools/mv-karaoke-ui-verify.mjs
 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (rel) => readFileSync(join(root, rel), "utf8");
const UI = "android/app/src/main/java/com/musicfusion/app/ui/";
const VM = UI + "viewmodel/";
const PLAYER = "android/app/src/main/java/com/musicfusion/app/player/";

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

// ---- 纯逻辑镜像（与 Kotlin 实现同语义） ----

/** 频道候选：按对齐可信度降序后按 key 去重，保留最高者。 */
function rankCandidates(list) {
  const seen = new Set();
  return [...list]
    .sort((a, b) => (b.alignConfidence ?? 0) - (a.alignConfidence ?? 0))
    .filter((c) => (seen.has(c.key) ? false : (seen.add(c.key), true)));
}

check("候选去重保留最高可信度且顺序降序", () => {
  const out = rankCandidates([
    { key: "p:1", alignConfidence: 0.5 },
    { key: "p:2", alignConfidence: 0.9 },
    { key: "p:1", alignConfidence: 0.8 },
    { key: "q:1", alignConfidence: null },
  ]);
  assert.deepEqual(out.map((c) => [c.key, c.alignConfidence]),
    [["p:2", 0.9], ["p:1", 0.8], ["q:1", null]]);
});

/** 代次守卫：只有最新一代结果可落状态。 */
function makeGenerationGuard() {
  let generation = 0;
  return {
    begin: () => ++generation,
    accept: (gen) => gen === generation,
    invalidate: () => { generation++; },
  };
}

check("连点重搜/改选：旧代次结果丢弃，切歌后在途取链作废", () => {
  const g = makeGenerationGuard();
  const first = g.begin();
  const second = g.begin();
  assert.equal(g.accept(first), false);
  assert.equal(g.accept(second), true);
  g.invalidate();
  assert.equal(g.accept(second), false);
});

/** 防重开关：取链/下载/上传同一时刻只放行一个。 */
function makeBusyGuard() {
  const busy = new Set();
  return {
    tryBegin: (k) => (busy.has(k) ? false : (busy.add(k), true)),
    end: (k) => busy.delete(k),
  };
}

check("取链/下载/上传防重：进行中拒绝，结束后可再来", () => {
  const g = makeBusyGuard();
  assert.equal(g.tryBegin("a"), true);
  assert.equal(g.tryBegin("a"), false);
  assert.equal(g.tryBegin("b"), true);
  g.end("a");
  assert.equal(g.tryBegin("a"), true);
});

/** 已选伴奏再点：已开唱不重播，取链失败未开唱可重试。 */
function shouldRestartAccompaniment({ key, selectedKey, startedForId, currentId }) {
  return !(key === selectedKey && startedForId != null &&
    startedForId === currentId);
}

check("已选伴奏再点不重播，失败后可重试，改选必重播", () => {
  assert.equal(shouldRestartAccompaniment(
    { key: "a", selectedKey: "a", startedForId: "s1", currentId: "s1" }), false);
  assert.equal(shouldRestartAccompaniment(
    { key: "a", selectedKey: "a", startedForId: null, currentId: "s1" }), true);
  assert.equal(shouldRestartAccompaniment(
    { key: "b", selectedKey: "a", startedForId: "s1", currentId: "s1" }), true);
  assert.equal(shouldRestartAccompaniment(
    { key: "a", selectedKey: "a", startedForId: "s1", currentId: "s2" }), true);
});

/**
 * MV 静音视频同步决策（MvPlayer 同步循环镜像）：
 * 无歌曲时钟自由播放；歌曲暂停则视频同步暂停；
 * 因同步暂停后歌曲恢复则对齐续播。
 */
function mvSyncDecision({ audioMode, hasSongClock, songPlaying, videoPlaying, pausedBySync }) {
  if (audioMode !== "song_audio") return "none";
  if (!hasSongClock) return "free";
  if (!songPlaying) return videoPlaying ? "pause-by-sync" : "hold";
  if (pausedBySync) return "align-resume";
  return "drift-correct";
}

check("MV 同步决策表：暂停/恢复/无时钟/接管四态", () => {
  const base = { audioMode: "song_audio", hasSongClock: true,
    songPlaying: true, videoPlaying: true, pausedBySync: false };
  assert.equal(mvSyncDecision(base), "drift-correct");
  assert.equal(mvSyncDecision({ ...base, songPlaying: false }), "pause-by-sync");
  assert.equal(mvSyncDecision(
    { ...base, songPlaying: false, videoPlaying: false }), "hold");
  assert.equal(mvSyncDecision({ ...base, pausedBySync: true }), "align-resume");
  assert.equal(mvSyncDecision({ ...base, hasSongClock: false }), "free");
  assert.equal(mvSyncDecision({ ...base, audioMode: "mv_audio" }), "none");
});

/** 歌手过滤词失效回「全部」；NAS 加载只清自己的失败提示。 */
check("NAS 刷新：失效歌手过滤清除，他人提示不被吞", () => {
  const recordings = [{ artists: ["甲"] }, { artists: ["乙"] }];
  const keep = (artist) =>
    artist && recordings.some((r) => r.artists.includes(artist)) ? artist : null;
  assert.equal(keep("甲"), "甲");
  assert.equal(keep("丙"), null);
  const clearOwn = (msg) =>
    msg?.startsWith("NAS MV 库加载失败：") ? null : msg;
  assert.equal(clearOwn("NAS MV 库加载失败：超时"), null);
  assert.equal(clearOwn("未找到 MV 候选，换个搜索词试试"),
    "未找到 MV 候选，换个搜索词试试");
});

// ---- 静态断言（回归点在源码中） ----

const mvChannel = read(UI + "MvChannelScreen.kt");
const mvTheatre = read(UI + "MvTheatreScreen.kt");
const karaoke = read(UI + "KaraokeScreen.kt");
const mvChannelVm = read(VM + "MvChannelViewModel.kt");
const karaokeVm = read(VM + "KaraokeViewModel.kt");
const playerVm = read(VM + "PlayerViewModel.kt");
const mvPlayer = read(PLAYER + "MvPlayer.kt");
const karaokePlayer = read(PLAYER + "KaraokePlayer.kt");
const appNav = read(UI + "AppNav.kt");
const theme = read(UI + "theme/Theme.kt");

check("MV 频道：列表全 key、无假按钮标签、空态与 IME 搜索", () => {
  assert.match(mvChannel, /items\(state\.candidates, key = \{ it\.key \}\)/);
  assert.match(mvChannel, /items\(state\.artists, key = \{ it \}\)/);
  // fix37：页眉搜 MV 后 NAS 列表为 visibleNasMvs（歌手+关键词过滤）
  assert.match(mvChannel, /items\(visibleNasMvs, key = \{ it\.id \}\)/);
  assert.doesNotMatch(mvChannel, /AssistChip\(/);
  assert.match(mvChannel, /ImeAction\.Search/);
  assert.match(mvChannel, /该歌手暂无 NAS MV/);
  assert.match(mvChannel, /resolvingTitle/);
  assert.match(mvChannel, /downloadingKeys/);
});

check("MV 频道 VM：代次守卫、去重、失败与为空分开提示", () => {
  assert.match(mvChannelVm, /searchGeneration/);
  assert.match(mvChannelVm, /nasGeneration/);
  assert.match(mvChannelVm, /distinctBy \{ it\.first\.key \}/);
  assert.match(mvChannelVm, /distinctBy \{ it\.id \}/);
  assert.match(mvChannelVm, /个插件均超时或出错/);
  assert.match(mvChannelVm, /tryBeginResolve/);
  assert.match(mvChannelVm, /tryBeginDownload/);
});

check("MV 剧院：标题权重省略、TV 焦点高亮与默认落点、视频语义", () => {
  assert.match(mvTheatre, /TextOverflow\.Ellipsis/);
  assert.match(mvTheatre, /Modifier\.weight\(1f\)/);
  assert.match(mvTheatre, /onFocusChanged/);
  assert.match(mvTheatre, /playFocus\.requestFocus\(\)/);
  assert.match(mvTheatre, /contentDescription = "MV 视频画面"/);
});

check("MV 播放协调：接管暂停切 MV 本体、错误回播放页可见", () => {
  assert.match(playerVm, /shouldPauseSongAudio\(mvState\) ->/);
  assert.match(playerVm, /mvPlayer\.playWhenReady/);
  assert.match(playerVm, /MV 播放失败，已回纯听歌/);
  assert.match(mvPlayer, /hasSongClock/);
  assert.match(mvPlayer, /pausedBySync/);
});

check("K 歌页：整页可滚、控件换行、整卡可点、空态与语义", () => {
  assert.match(karaoke, /verticalScroll\(rememberScrollState\(\)\)/);
  assert.ok((karaoke.match(/FlowRow\(/g) ?? []).length >= 3);
  assert.match(karaoke, /onClick = \{ onSelectAccompaniment\(candidate\) \}/);
  assert.match(karaoke, /onClick = \{ onQueueItemClick\(item\) \}/);
  assert.match(karaoke, /暂无伴奏候选/);
  assert.match(karaoke, /音高线图：暂无数据/);
  assert.match(karaoke, /selected = mode == state\.vocalMode/);
  assert.match(karaoke, /isUploadingRecording/);
  assert.doesNotMatch(karaoke, /height\(140\.dp\)|heightIn\(max = 180\.dp\)/);
});

check("K 歌 VM/播放器：取链代次、已选不重播、警告不改播放态", () => {
  assert.match(karaokeVm, /accompanimentResolveGeneration/);
  assert.match(karaokeVm, /已是当前伴奏/);
  assert.match(karaokeVm, /fun onPlayerWarning/);
  assert.match(karaokeVm, /队列为空，先点一首歌再播放伴奏/);
  assert.match(karaokePlayer, /onWarning/);
  assert.match(karaokePlayer, /vocalPlayer\.pause\(\)/);
});

check("接线与令牌：MV 反馈回本页、成功才展开、高度读令牌", () => {
  assert.match(appNav, /mvChannelViewModel\.showMessage/);
  assert.match(appNav, /onStarted = \{ playerExpanded = true \}/);
  assert.match(appNav, /该 MV 文件不可用，无法播放/);
  for (const token of ["dialogListMaxHeight", "pitchChartHeight",
    "candidateListMaxHeight", "queueListMaxHeight"]) {
    assert.ok((theme.match(new RegExp(token, "g")) ?? []).length >= 3,
      `${token} 应在令牌定义+双主题实例中出现`);
  }
});

// ---- Kotlin 括号平衡粗检（字符串模板感知） ----

function kotlinBalance(src) {
  const stack = [];
  let mode = "code";
  for (let i = 0; i < src.length; i++) {
    const c = src[i], n = src[i + 1] ?? "";
    if (mode === "line") { if (c === "\n") mode = "code"; continue; }
    if (mode === "block") {
      if (c === "*" && n === "/") { mode = "code"; i++; }
      continue;
    }
    if (mode === "string") {
      if (c === "\\") i++;
      else if (c === '"') mode = "code";
      else if (c === "$" && n === "{") { stack.push("${"); mode = "code"; i++; }
      continue;
    }
    if (mode === "char") {
      if (c === "\\") i++;
      else if (c === "'") mode = "code";
      continue;
    }
    if (c === "/" && n === "/") { mode = "line"; i++; }
    else if (c === "/" && n === "*") { mode = "block"; i++; }
    else if (c === '"') {
      if (src.startsWith('"""', i)) {
        const end = src.indexOf('"""', i + 3);
        assert.notEqual(end, -1, "未闭合三引号字符串");
        i = end + 2;
      } else mode = "string";
    } else if (c === "'") mode = "char";
    else if ("({[".includes(c)) stack.push(c);
    else if (")}]".includes(c)) {
      const top = stack.pop();
      const pair = { "(": ")", "{": "}", "[": "]", "${": "}" }[top];
      assert.equal(pair, c, `括号不匹配: ${top} vs ${c} @${i}`);
      if (top === "${") mode = "string";
    }
  }
  assert.equal(mode, "code", `文件结束仍在 ${mode} 状态`);
  assert.deepEqual(stack, [], `未闭合括号: ${stack.join(",")}`);
}

check("改动 Kotlin 文件括号平衡", () => {
  for (const rel of [
    UI + "MvChannelScreen.kt", UI + "MvTheatreScreen.kt",
    UI + "KaraokeScreen.kt", VM + "MvChannelViewModel.kt",
    VM + "KaraokeViewModel.kt", VM + "PlayerViewModel.kt",
    PLAYER + "MvPlayer.kt", PLAYER + "KaraokePlayer.kt",
    UI + "AppNav.kt", UI + "theme/Theme.kt",
    "android/app/src/main/java/com/musicfusion/app/AppContainer.kt",
  ]) kotlinBalance(read(rel));
});

console.log(`\n全部通过：${passed} 项`);
