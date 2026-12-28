/** fix208：QQ 取流慢宿主兼容——内部整链零延迟竞速补源、预取给足预算、补源首命中返回。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.29"') &&
  read("android/app/build.gradle.kts").includes("?: 529000"), "version 0.5.29/529000");
ok(read("server/src/version.ts").includes('"0.5.29"') &&
  read("server/src/version.ts").includes('"fix209"'), "期望服务器 v0.5.29/fix208");
const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
ok(queue.includes("isInternalChain") && queue.includes("slowStart"),
  "内部整链判定+慢源标记");
ok(queue.includes("if (!slowStart && order == 1) delay(800)") &&
  queue.includes("if (!slowStart) delay(1_800)"),
  "内部整链零延迟竞速/补源，普通插件保持错峰");
ok(queue.includes("tracks.drop(1).take(2)"),
  "内部整链详情预取只首曲+2行防堵门");
ok(queue.includes("priority || isInternalChain(badge)"),
  "内部整链预取超时给足完整预算");
const discover = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
ok(discover.includes("首命中即返回") &&
  discover.includes("listOfNotNull(winner)"),
  "补源首命中胜出不等齐慢插件");
ok(queue.includes("已换") && queue.includes("startLabel"),
  "自动换源明示不静默");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok(vm.includes("切歌同步 sourceName"), "切歌来源名同步不残留");
const detail = read("android/app/src/main/java/com/musicfusion/app/ui/CollectionDetailScreen.kt");
ok(detail.includes("onVisibleTracks") && detail.includes("snapshotFlow"),
  "详情滚动可见行预取榜单歌单同等");
ok(read("android/app/src/main/java/com/musicfusion/app/player/VisualizerLogic.kt")
  .includes('MIRROR_WAVE("mirror_wave")') &&
  read("android/app/src/main/java/com/musicfusion/app/ui/VisualizerView.kt")
  .includes("drawMirrorWaveform"), "镜像波形样式恢复可选");
console.log(`fix208-verify ${n} 项全过`);
