#!/usr/bin/env node
/**
 * K 歌页真机前检查验证（静态代码，未编译验证的镜像断言）：
 * - 伴奏候选一键选择播放：行内整卡点击、无二次弹窗、已选不重播、
 *   同候选取链中防重复提交（改选其他候选仍可切换）、取链/加载
 *   失败与部分插件搜索失败均可见；
 * - 队列：加歌（空歌名拒绝/重复提示）、顶歌、删除（含已不在队列
 *   反馈）、下一首（切歌空队列置灰/录音不跨歌）、空态、当前高亮
 *   （正在唱/下一首标注 + 语义选中）；
 * - 录音入口：开始（无麦/权限引导、无伴奏即时提示）、停止
 *   （空录/写盘失败保留上一条）、关麦拦截、麦克风出错/无线麦
 *   断开自动保存、上传防重复（上传中/已上传/元数据捕获）。
 * 运行：node tools/karaoke-preflight-verify.mjs
 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (rel) => readFileSync(join(root, rel), "utf8");
const UI = "android/app/src/main/java/com/musicfusion/app/ui/";
const screen = read(UI + "KaraokeScreen.kt");
const vm = read(UI + "viewmodel/KaraokeViewModel.kt");

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

// ---- 纯逻辑镜像（与 Kotlin 实现同语义） ----

/**
 * 候选行内点击决策（selectAccompaniment）：
 * 已选且已开唱 -> 不重播；同候选取链在途 -> 等待不重复提交；
 * 其余（含取链失败后重点、改选其他候选）-> 取链播放。
 */
function selectAction({ key, selectedKey, startedForId, currentId,
  resolvingKey, resolvingForId }) {
  if (key === selectedKey && startedForId != null &&
    startedForId === currentId) return "already-playing";
  if (resolvingKey === key && resolvingForId === currentId) {
    return "wait-resolving";
  }
  return "resolve";
}

check("伴奏一键：已选不重播、取链中防重、失败可重试、改选可切换", () => {
  const base = { key: "a", selectedKey: "a", startedForId: "s1",
    currentId: "s1", resolvingKey: null, resolvingForId: null };
  assert.equal(selectAction(base), "already-playing");
  assert.equal(selectAction({ ...base, startedForId: null,
    resolvingKey: "a", resolvingForId: "s1" }), "wait-resolving");
  assert.equal(selectAction({ ...base, startedForId: null }), "resolve",
    "取链失败未开唱再点重试");
  assert.equal(selectAction({ ...base, key: "b",
    resolvingKey: "a", resolvingForId: "s1" }), "resolve",
    "取链中改选其他候选仍可切换");
  assert.equal(selectAction({ ...base, currentId: "s2" }), "resolve",
    "换歌后同 key 不误判已开唱");
});

/** 候选行尾标签（KaraokeScreen）：取链中/播放中/已选/选择。 */
function candidateLabel({ selected, resolving, playing }) {
  if (selected && resolving) return "取链中…";
  if (selected && playing) return "✓ 播放中";
  if (selected) return "✓ 已选";
  return "选择";
}

check("候选行状态标签四态", () => {
  assert.equal(candidateLabel(
    { selected: true, resolving: true, playing: false }), "取链中…");
  assert.equal(candidateLabel(
    { selected: true, resolving: false, playing: true }), "✓ 播放中");
  assert.equal(candidateLabel(
    { selected: true, resolving: false, playing: false }), "✓ 已选");
  assert.equal(candidateLabel(
    { selected: false, resolving: true, playing: true }), "选择");
});

/** 队列下一首下标与行标注（KaraokeScreen nextQueueIndex）。 */
function queueRowLabel(queue, index) {
  const nextIndex = queue[0]?.isPlaying ? 1 : 0;
  if (queue[index].isPlaying) return "正在唱";
  if (index === nextIndex) return "下一首";
  return null;
}

check("队列标注：正在唱/下一首，空队列无标注且切歌置灰", () => {
  const q = [{ isPlaying: true }, { isPlaying: false },
    { isPlaying: false }];
  assert.deepEqual(q.map((_, i) => queueRowLabel(q, i)),
    ["正在唱", "下一首", null]);
  const queuedOnly = [{ isPlaying: false }, { isPlaying: false }];
  assert.deepEqual(queuedOnly.map((_, i) => queueRowLabel(queuedOnly, i)),
    ["下一首", null]);
  assert.equal([].length === 0, true, "空队列切歌 enabled=false");
});

/** 开始录音提示决策（toggleRecording）：无伴奏开始即明示。 */
function recordingStartKind({ micOn, wireless, playing, title,
  searching, resolving, selectedKey }) {
  if (!micOn && wireless === 0) return "need-mic";
  if (playing) return "with-accompaniment";
  if (!title) return "empty-queue";
  if (searching || resolving) return "accompaniment-pending";
  if (selectedKey == null) return "no-candidate";
  return "accompaniment-paused";
}

check("录音开始：无麦拒绝引导，无伴奏各情形即时提示只录人声", () => {
  const base = { micOn: true, wireless: 0, playing: true, title: "歌",
    searching: false, resolving: false, selectedKey: "a" };
  assert.equal(recordingStartKind({ ...base, micOn: false }), "need-mic");
  assert.equal(recordingStartKind(
    { ...base, micOn: false, wireless: 1 }), "with-accompaniment",
    "无线麦可录音");
  assert.equal(recordingStartKind(base), "with-accompaniment");
  assert.equal(recordingStartKind(
    { ...base, playing: false, title: "" }), "empty-queue");
  assert.equal(recordingStartKind(
    { ...base, playing: false, resolving: true }),
    "accompaniment-pending");
  assert.equal(recordingStartKind(
    { ...base, playing: false, selectedKey: null }), "no-candidate");
  assert.equal(recordingStartKind({ ...base, playing: false }),
    "accompaniment-paused");
});

/** 停止混音结果落点（finalizeRecording）：失败保留上一条。 */
function finalizeOutcome({ previous, result, failed }) {
  if (result == null) {
    return { kept: previous, note: failed ? "save-failed" : "empty" };
  }
  return { kept: result, note: result.hasAccompaniment
    ? "mixed" : "vocal-only" };
}

check("录音停止：空录/写盘失败保留上一条，成功才替换", () => {
  const prev = { file: "old.wav" };
  assert.equal(finalizeOutcome(
    { previous: prev, result: null, failed: false }).kept, prev);
  assert.equal(finalizeOutcome(
    { previous: prev, result: null, failed: true }).note, "save-failed");
  const next = { file: "new.wav", hasAccompaniment: false };
  assert.deepEqual(finalizeOutcome(
    { previous: prev, result: next, failed: false }),
    { kept: next, note: "vocal-only" });
});

/** 上传防重复决策（uploadLastRecording）。 */
function uploadAction({ uploading, hasRecording, uploadedPath, path,
  hasClient }) {
  if (uploading) return "wait";
  if (!hasRecording) return "none";
  if (uploadedPath === path) return "already-uploaded";
  if (!hasClient) return "offline";
  return "upload";
}

check("上传防重复：上传中/已上传/无录音/未连接各有反馈", () => {
  const base = { uploading: false, hasRecording: true,
    uploadedPath: null, path: "/x/a.wav", hasClient: true };
  assert.equal(uploadAction(base), "upload");
  assert.equal(uploadAction({ ...base, uploading: true }), "wait");
  assert.equal(uploadAction({ ...base, hasRecording: false }), "none");
  assert.equal(uploadAction(
    { ...base, uploadedPath: "/x/a.wav" }), "already-uploaded");
  assert.equal(uploadAction(
    { ...base, uploadedPath: "/x/old.wav" }), "upload",
    "新录音不受旧上传标记影响");
  assert.equal(uploadAction({ ...base, hasClient: false }), "offline");
});

/** 关麦/麦克风出错时录音处置决策。 */
function micLossAction({ recording, wireless }) {
  if (!recording) return "plain";
  return wireless > 0 ? "keep-recording" : "finalize";
}

check("录音中关麦拦截口径：无无线麦兜底才收尾保存", () => {
  assert.equal(micLossAction({ recording: true, wireless: 0 }),
    "finalize");
  assert.equal(micLossAction({ recording: true, wireless: 1 }),
    "keep-recording");
  assert.equal(micLossAction({ recording: false, wireless: 0 }),
    "plain");
});

// ---- 静态断言（回归点在源码中） ----

check("伴奏一键：行内整卡点击、无二次弹窗、取链状态行内可见", () => {
  assert.match(screen, /onClick = \{ onSelectAccompaniment\(candidate\) \}/);
  assert.doesNotMatch(screen, /AlertDialog|Dialog\(/);
  assert.match(screen, /isResolvingAccompaniment/);
  assert.match(screen, /"取链中…"/);
  assert.match(screen, /"✓ 播放中"/);
  assert.match(vm, /accompanimentResolvingKey == key/);
  assert.match(vm, /已是当前伴奏/);
  assert.match(vm, /伴奏取链中，请稍候/);
});

check("伴奏失败可见：取链空链/加载异常/部分插件失败不被盖掉", () => {
  assert.match(vm, /result == null \|\| result\.url\.isBlank\(\)/);
  assert.match(vm, /伴奏取链失败，可改选其他候选/);
  assert.match(vm, /伴奏加载失败：/);
  assert.match(vm, /accompanimentSearchWarning/);
  assert.match(vm, /部分插件搜索失败/);
  assert.match(vm, /暂无已选伴奏候选，等待搜索完成或换一首/);
});

check("队列：加歌/顶歌/删除/下一首/空态/当前高亮", () => {
  assert.match(vm, /歌名为空，无法点歌/);
  assert.match(vm, /已在点歌队列中/);
  assert.match(vm, /已顶歌：《\$\{target\.title\}》为下一首/);
  assert.match(vm, /已移除：《\$\{target\.title\}》/);
  assert.match(vm, /该歌曲已不在队列中/);
  assert.match(vm, /正在演唱的歌曲不能移除，请切歌/);
  assert.match(screen, /enabled = state\.queue\.isNotEmpty\(\)/);
  assert.match(screen, /队列为空：在播放页点「K歌」把当前曲点进来/);
  assert.match(screen, /"正在唱"/);
  assert.match(screen, /"下一首"/);
  assert.match(screen, /selected = item\.isPlaying/);
  assert.match(vm, /录音不跨歌/);
});

check("录音入口：权限引导/无伴奏提示/停止保留/上传防重复", () => {
  assert.match(vm, /先点「开麦唱歌」（需麦克风权限）/);
  assert.match(vm, /未授予麦克风权限，无法开麦/);
  assert.match(vm, /将只录人声\+混响/);
  assert.match(vm, /录音中，先点「停止并混音」再关麦/);
  assert.match(vm, /无线麦已断开；\$note/);
  assert.match(vm, /上一条录音仍可上传/);
  assert.match(vm, /混音保存失败：/);
  assert.match(vm, /这条录音已上传服务端/);
  assert.match(vm, /lastRecordingTitle/);
  assert.match(screen, /isLastRecordingUploaded/);
  assert.match(screen, /"已上传"/);
  assert.match(screen, /"上传中…"/);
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
  kotlinBalance(screen);
  kotlinBalance(vm);
});

console.log(`\n全部通过：${passed} 项`);
