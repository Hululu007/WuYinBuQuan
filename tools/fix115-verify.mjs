#!/usr/bin/env node
/** fix115：MV暂停后点新歌跳旧MV——playQueue乐观更新不重置
 * mvState/mvDetail，onTrackLoading因current已切且isLoading早退，
 * 要等起播onTrackChanged才回听歌。点击即resetMvForNewTrack。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.82"') && gradle.includes("?: 582000"),
  "version 0.5.6/548000");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok(vm.includes("private fun resetMvForNewTrack(newTitle: String? = null)") &&
   vm.includes("_mvDetail.value = MvDetailUiState()") &&
   vm.includes("applyMvEvent(MvEvent.TrackChanged)"),
  "共用重置清mvDetail并回听歌模式");
const pq = vm.slice(vm.indexOf("fun playQueue("));
ok(pq.indexOf("resetMvForNewTrack(track.title)") > -1 &&
   pq.indexOf("resetMvForNewTrack(track.title)") < pq.indexOf("queue.setQueue"),
  "playQueue点击即重置，先于入队取链");
const otl = vm.slice(vm.indexOf("fun onTrackLoading("));
ok(otl.indexOf("resetMvForNewTrack(track.title)") <
   otl.indexOf("if (current === track && _state.value.isLoading) {"),
  "onTrackLoading重置在乐观早退之前");
ok(vm.slice(vm.indexOf("fun onTrackChanged(")).includes("resetMvForNewTrack(track.title)"),
  "onTrackChanged同口径清mvDetail");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("else -> playerExpanded = true"),
  "胶囊点开当前曲不重置，MV暂停态保留");
const stampTest = read("android/app/src/test/java/com/musicfusion/app/ui/SourceStampColorsTest.kt");
ok(stampTest.includes("assertEquals(8, SourceStampColors") &&
   !stampTest.includes("> 30"),
  "fix114单测同步固定8dp内缩口径");
console.log(`fix115-verify ${n}/${n} passed`);
