#!/usr/bin/env node
/**
 * 播放回归修复验证（真机：点新歌仍显示上一首、取链失败静默）。
 * 1) 源码断言：乐观切歌/代次守卫/失败上报/下标定位/trackIndex 不清空/
 *    QuickJS 求值串行化均已落代码。
 * 2) 纯逻辑模型：模拟新队列语义（乐观状态、代次丢弃旧取链、
 *    全部来源失败停在当前曲并报错、不自动跳下一首）。
 */
import fs from "node:fs";
import assert from "node:assert";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => fs.readFileSync(path.join(root, p), "utf8");
let passed = 0;
const check = (name, cond) => { assert(cond, name); passed++; console.log("ok - " + name); };

const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const discoverVm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
const engine = read("android/app/src/main/java/com/musicfusion/app/plugin/QuickJsPluginEngine.kt");

check("队列有播放代次守卫", queue.includes("private var generation") &&
  queue.includes("if (gen != generation) return"));
check("全部来源失败上报原因且不自动跳歌",
  queue.includes("onAllSourcesFailed(") && !queue.includes("onAllSourcesFailed(track)\n        next()"));
check("点击乐观切歌+加载态", vm.includes("isLoading = true, playbackError = null") &&
  vm.includes("fun onPlaybackFailed"));
check("发现页用下标定位不用 indexOf 等值查找",
  nav.includes("onPlay = { _, index ->") && !nav.includes("results.indexOf(track)"));
check("trackIndex 不再随搜索清空", !discoverVm.includes("trackIndex.clear()"));
check("QuickJS 求值串行化", engine.includes("evalMutex.withLock"));

// 纯逻辑模型（镜像新语义）
class Model {
  constructor() { this.gen = 0; this.state = { title: "上一首", error: null, loading: false }; this.index = -1; }
  click(tracks, i) {
    this.index = i;
    this.state = { title: tracks[i].title, error: null, loading: true }; // 乐观切歌
    return ++this.gen;
  }
  resolveDone(gen, track, ok, err) {
    if (gen !== this.gen) return "discarded"; // 旧取链迟到丢弃
    if (ok) { this.state = { title: track.title, error: null, loading: false }; return "playing"; }
    this.state = { title: track.title, error: err, loading: false }; // 停在当前曲报错，不跳下一首
    return "failed";
  }
}
const tracks = [{ title: "七里香(女声版)" }, { title: "七里香(MV版)" }, { title: "七里香" }];
const m = new Model();
const g1 = m.click(tracks, 1);
check("点击立即显示目标曲而非上一首", m.state.title === "七里香(MV版)" && m.state.loading);
check("取链失败停在目标曲并报错", m.resolveDone(g1, tracks[1], false, "取链返回空") === "failed" &&
  m.state.title === "七里香(MV版)" && m.state.error === "取链返回空" && m.index === 1);
const g2 = m.click(tracks, 2);
check("旧取链迟到被代次丢弃", m.resolveDone(g1, tracks[1], true) === "discarded" &&
  m.state.title === "七里香");
check("新取链成功正常播放", m.resolveDone(g2, tracks[2], true) === "playing" && !m.state.loading);

console.log(`playback-regression-verify: ${passed} checks passed`);
