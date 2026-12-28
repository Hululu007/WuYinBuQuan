/** fix207：可视化零帧自愈+按曲重建、首曲优先预取扩20行、音响振动兜底脉冲。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.49"') &&
  read("android/app/build.gradle.kts").includes("?: 549000"), "version 0.5.29/548000");
ok(read("server/src/version.ts").includes('"0.5.49"') &&
  read("server/src/version.ts").includes('"fix229"'), "期望服务器 v0.5.29/fix208");
const src = read("android/app/src/main/java/com/musicfusion/app/player/VisualizerAudioSource.kt");
ok(src.includes("zeroFrameStreak") && src.includes("@Synchronized"), "零帧自愈+同步取帧");
const host = read("android/app/src/main/java/com/musicfusion/app/ui/VisualizerHost.kt");
ok(host.includes("trackKey") && host.includes("source?.release()"), "按曲重建先释放旧源");
const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
ok(queue.includes("priority = true") && queue.includes("take(19)") &&
  queue.includes("foregroundPriority"), "首曲优先+预取20行");
ok(queue.includes("delay(4_000)") && queue.includes("delay(6_000)"), "竞速错峰提前");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("take(20)") && nav.includes("trackKey ="), "详情预取20行+传曲标识");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
ok(player.includes("rms * 0.65f + pulse * 0.5f") && player.includes("speakerLevel * 0.18f"), "音响振动兜底脉冲可见");
console.log(`fix207-verify ${n} 项全过`);
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok(vm.includes("seed.plugin?.manifest?.name") && vm.includes("MV歌词匹配中") &&
  vm.includes("MV歌词未匹配到"), "MV歌词来源插件优先+诊断状态");
console.log(`fix207-verify追加 ${n} 项全过`);
const share = read("android/app/src/main/res/drawable/ic_share.xml");
ok(share.includes("M8.25,11.20L16.38,7.36") && share.includes('strokeLineCap="butt"'),
  "分享图标直线对准圆心止于圆周不进空心");
console.log(`fix207-verify分享 ${n} 项全过`);
ok(player.includes("分享方案C") && player.includes("分享歌曲") &&
  player.includes("R.drawable.ic_share"), "听歌详情歌名行右侧分享按钮方案C");
console.log(`fix207-verify分享按钮 ${n} 项全过`);
ok(read("android/app/src/main/java/com/musicfusion/app/ui/KaraokeScreen.kt")
  .includes("邀请好友一起唱") &&
  read("android/app/src/main/java/com/musicfusion/app/ui/PerformanceScreen.kt")
  .includes("邀请好友一起演奏"), "K歌/演奏邀请好友按钮");
console.log(`fix207-verify邀请 ${n} 项全过`);
ok(read("android/app/src/main/java/com/musicfusion/app/ui/WriteSongScreen.kt")
  .includes("邀请伙伴一起创作"), "写歌邀请伙伴协同创作入口预留");
console.log(`fix207-verify写歌邀请 ${n} 项全过`);
