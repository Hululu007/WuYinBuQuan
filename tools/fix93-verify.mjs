#!/usr/bin/env node
/** fix93：MV 没声音 + 动态背景回不到纯净界面 静态断言。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const sync = read("android/app/src/main/java/com/musicfusion/app/player/MvSync.kt");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const theatre = read("android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const workflow = read(".github/workflows/android.yml");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.22"') && gradle.includes("?: 422000"),
  "version 0.4.22/422000");
ok(workflow.includes("versionName"),
  "artifact 名动态读 versionName 与 APK 同名含版本");

// 根因1：未知音轨/未知对齐旧口径判静音，无当前曲全场无声
ok(sync.includes("if (hasAudioTrack == false) return MvAudioMode.SONG_AUDIO") &&
  sync.includes("if (!hasSongAudio) return MvAudioMode.MV_AUDIO") &&
  sync.includes("alignConfidence == null -> MvAudioMode.MV_AUDIO"),
  "接管判定：明确无音轨才静音 未知按MV出声 无歌曲只能MV出声");
ok(vm.includes("hasSongAudio = current != null"),
  "三条进MV路径传 hasSongAudio（频道/推荐无当前曲为 false）");

// 根因2：回剧院强制静音 + 背景态 MV 标签死键
ok(sync.includes("theatreAudioMode") &&
  sync.includes("audioMode = state.theatreAudioMode"),
  "状态机记 theatreAudioMode 回剧院恢复音量");
ok(vm.includes("fun onMvModeSelected()") &&
  vm.includes("MvMode.MV_BACKGROUND") &&
  appNav.includes("playerViewModel.onMvModeSelected()"),
  "背景态点顶部MV标签回纯净剧院 不再死键");
ok(vm.includes("backgroundMode = if (current != null)") &&
  vm.includes("queue.seekTo(mvToSongPositionMs(") &&
  vm.includes("if (queue.isPlaying) queue.pause()"),
  "进背景对齐恢复歌曲 回剧院暂停歌曲恢复MV音量");
ok(sync.includes("state.mode != MvMode.MV_LOADING"),
  "shouldPauseSongAudio 覆盖背景MV出声 进度/暂停态以MV为准");

// 纯净剧院控制层自动隐藏 + 点画面唤出
ok(theatre.includes("CONTROLS_AUTO_HIDE_MS = 3_500L") &&
  theatre.includes("controlsVisible = !controlsVisible") &&
  theatre.includes("AnimatedVisibility"),
  "剧院控制层3.5秒自动隐藏 点画面唤出 错误常显");
ok(theatre.includes("update = { view ->") &&
  theatre.includes("RESIZE_MODE_ZOOM"),
  "PlayerView复用重申铺满裁切");

console.log(`\nfix93 verify: ${n} 项全过`);
