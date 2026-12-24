#!/usr/bin/env node
/**
 * 二期 MV 同频状态机验证：编译 protocol 后断言 mv.ts 纯逻辑语义。
 * 运行：node tools/mv-verify.mjs
 * Android 侧 MvSync.kt 为同语义镜像，改逻辑须两边同步并更新本断言。
 */
import assert from "node:assert";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const protocolDir = join(here, "..", "protocol");
const outDir = mkdtempSync(join(tmpdir(), "mf-mv-"));
try {
  execFileSync("npx", ["-y", "-p", "typescript@5.6", "tsc", "-p", "tsconfig.json",
    "--outDir", outDir], { cwd: protocolDir, stdio: "pipe" });
} catch (err) {
  console.error("protocol 编译失败（可能离线无 typescript 缓存）:", err.stdout?.toString() ?? err.message);
  process.exit(1);
}
const mv = await import(pathToFileURL(join(outDir, "mv.js")).href);
rmSync(outDir, { recursive: true, force: true });

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

check("偏移粗估：片头为正、差过大视为不同版本", () => {
  assert.equal(mv.estimateOffsetMs(240_000, 252_000), 12_000);
  assert.equal(mv.estimateOffsetMs(240_000, 235_000), -5_000);
  assert.equal(mv.estimateOffsetMs(240_000, 300_000), null);
  assert.equal(mv.estimateOffsetMs(undefined, 240_000), null);
});

check("位置换算双向一致且钳制边界", () => {
  assert.equal(mv.songToMvPositionMs(60_000, 12_000, 252_000), 72_000);
  assert.equal(mv.mvToSongPositionMs(72_000, 12_000, 240_000), 60_000);
  assert.equal(mv.songToMvPositionMs(0, -5_000), 0);
  assert.equal(mv.songToMvPositionMs(999_000, 0, 252_000), 252_000);
  assert.equal(mv.mvToSongPositionMs(3_000, 12_000), 0);
});

check("音轨接管判定：无音轨/偏好/可信度", () => {
  assert.equal(mv.decideAudioTakeover({ hasAudioTrack: false, alignConfidence: 1 }), "song_audio");
  assert.equal(mv.decideAudioTakeover({ hasAudioTrack: true, alignConfidence: 0.9 }), "mv_audio");
  assert.equal(mv.decideAudioTakeover({ hasAudioTrack: true, alignConfidence: 0.5 }), "song_audio");
  assert.equal(mv.decideAudioTakeover({ hasAudioTrack: true, preference: "mv" }), "mv_audio");
  assert.equal(mv.decideAudioTakeover({ hasAudioTrack: true, alignConfidence: 1, preference: "song" }), "song_audio");
  // fix93：未知音轨/未知对齐按 MV 出声；无歌曲可播只能 MV 出声
  assert.equal(mv.decideAudioTakeover({}), "mv_audio");
  assert.equal(mv.decideAudioTakeover({ alignConfidence: 0.5 }), "song_audio");
  assert.equal(mv.decideAudioTakeover({ alignConfidence: 0.5, hasSongAudio: false }), "mv_audio");
  assert.equal(mv.decideAudioTakeover({ hasAudioTrack: false, hasSongAudio: false }), "song_audio");
});

check("漂移校正：容忍/调速/Seek 三档", () => {
  const base = { songPositionMs: 60_000, offsetMs: 12_000, mvDurationMs: 252_000 };
  assert.deepEqual(mv.decideDriftCorrection({ ...base, mvPositionMs: 72_050 }), { type: "none" });
  const slow = mv.decideDriftCorrection({ ...base, mvPositionMs: 71_600 });
  assert.equal(slow.type, "adjust_speed");
  assert.ok(slow.rate > 1 && slow.rate <= 1.1, `视频慢应加速: ${slow.rate}`);
  const fast = mv.decideDriftCorrection({ ...base, mvPositionMs: 72_400 });
  assert.equal(fast.type, "adjust_speed");
  assert.ok(fast.rate < 1 && fast.rate >= 0.9, `视频快应减速: ${fast.rate}`);
  assert.deepEqual(
    mv.decideDriftCorrection({ ...base, mvPositionMs: 65_000 }),
    { type: "seek_mv", targetMs: 72_000 },
  );
});

check("状态机：进MV保队列语义与非法迁移", () => {
  let s = mv.initialMvState;
  s = mv.reduceMvState(s, { type: "enter_mv", mvSourceId: "src_1", offsetMs: 12_000 });
  assert.equal(s.mode, "mv_loading");
  assert.equal(mv.shouldPauseSongAudio(s), false, "loading 期间音频继续");
  // loading 中重复 enter 非法，原样返回
  assert.equal(mv.reduceMvState(s, { type: "enter_mv", mvSourceId: "src_2" }), s);
  s = mv.reduceMvState(s, { type: "mv_ready", audioMode: "mv_audio" });
  // fix94 取链成功落 MV详情，影院只从详情全屏进、退出回详情
  assert.equal(s.mode, "mv_detail");
  s = mv.reduceMvState(s, { type: "toggle_theatre" });
  assert.equal(s.mode, "mv_theatre");
  s = mv.reduceMvState(s, { type: "toggle_theatre" });
  assert.equal(s.mode, "mv_detail");
  assert.equal(mv.shouldPauseSongAudio(s), true);
  // 动态背景：有歌曲可播时歌曲出声；回 MV详情恢复接管判定（fix93/94）
  s = mv.reduceMvState(s, { type: "toggle_background" });
  assert.deepEqual([s.mode, s.audioMode], ["mv_background", "song_audio"]);
  assert.equal(mv.shouldPauseSongAudio(s), false);
  s = mv.reduceMvState(s, { type: "toggle_background" });
  assert.deepEqual([s.mode, s.audioMode], ["mv_detail", "mv_audio"]);
  assert.equal(mv.shouldPauseSongAudio(s), true);
  // 无歌曲可播进背景保持 MV 出声
  s = mv.reduceMvState(s, { type: "toggle_background", backgroundAudioMode: "mv_audio" });
  assert.deepEqual([s.mode, s.audioMode], ["mv_background", "mv_audio"]);
  assert.equal(mv.shouldPauseSongAudio(s), true);
  // 退出接回纯听歌，来源清空
  s = mv.reduceMvState(s, { type: "exit_mv" });
  assert.deepEqual(s, mv.initialMvState);
});

check("状态机：错误与切歌回落 audio 并保留错误信息", () => {
  let s = mv.reduceMvState(mv.initialMvState, { type: "enter_mv", mvSourceId: "src_1" });
  s = mv.reduceMvState(s, { type: "mv_error", message: "取链失败" });
  assert.deepEqual([s.mode, s.lastError], ["audio", "取链失败"]);
  let t = mv.reduceMvState(mv.initialMvState, { type: "enter_mv", mvSourceId: "src_1" });
  t = mv.reduceMvState(t, { type: "mv_ready", audioMode: "song_audio" });
  t = mv.reduceMvState(t, { type: "track_changed" });
  assert.deepEqual(t, mv.initialMvState);
  // audio 态 toggle_background 非法
  assert.equal(
    mv.reduceMvState(mv.initialMvState, { type: "toggle_background" }),
    mv.initialMvState,
  );
});

console.log(`\nALL MV CHECKS PASSED (${passed})`);
