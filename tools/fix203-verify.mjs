/** fix203：可视化 PCM FFT 兜底+音响振动补回、详情可见行预取+取链竞速、随机预取命中、识曲卡伸缩默认展开。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.29"') &&
  read("android/app/build.gradle.kts").includes("?: 529000"),
  "version 0.5.29/529000");
ok(read("server/src/version.ts").includes('"0.5.29"') &&
  read("server/src/version.ts").includes('"fix209"'),
  "期望服务器 v0.5.29/fix203");
const viz = read("android/app/src/main/java/com/musicfusion/app/player/VisualizerAudioSource.kt");
ok(viz.includes("fun pcmToMagnitudes") && viz.includes("pcmToMagnitudes(pcm)"),
  "getFft全零时PCM自算FFT兜底频谱柱");
const q = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
ok(q.includes("generateAudioSessionId") && q.includes("setAudioSessionId"),
  "播放器显式下发音频会话id");
ok(q.includes("inFlightResolves") && q.includes("deferred.await()"),
  "在途取链共享前台等预取结果不取消重取");
ok(q.includes("delay(700)") && !q.includes("delay(4_000)"),
  "预取延后700ms连续切歌也完得成");
ok(q.includes("fun prefetchTracks") && q.includes("detailPrefetchAllowed"),
  "详情可见行预取限并发按预缓冲设置放行");
ok(q.includes("resolveWithRace") && q.includes("delay(800)"),
  "点播取链竞速错峰跨源");
ok(q.includes("切歌即补抽随机计划") && q.includes("暂停时切到随机也要预选"),
  "随机计划切歌补抽+暂停切随机也预取");
const store = read("android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt");
const ps = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
ok(store.includes('SPEAKER("音响振动")') && ps.includes("CoverEffect.SPEAKER"),
  "封面音响振动补回枚举+渲染+预览");
ok(!store.includes("GRAMOPHONE") && !ps.includes("打碟"),
  "老式留声机/打碟仍不恢复");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes("expandRecognitionCard") &&
  mine.includes('"fix203-expandRecognitionCard", defaultExpanded = true') &&
  mine.includes('"fix203-expandPlayQualityCard", defaultExpanded = true') &&
  mine.includes('"fix203-expandPlaybackSettingsCard", defaultExpanded = true'),
  "播放页三卡伸缩按钮默认都展开");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("prefetchDetailTracks"), "详情打开预取可见行接线");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok(vm.includes("setSleepTimerDeadline") &&
  read("android/app/src/main/java/com/musicfusion/app/radio/Radio.kt")
    .includes("setSleepTimerDeadline"),
  "睡眠定时转移保留设定值+截止时刻同源");
ok(ps.includes("listOf(15, 30, 45, 60, 90)") &&
  ps.includes("sleepTimerSetMinutes"),
  "歌词全屏定时完整选项+当前高亮");
console.log(`fix203-verify ${n} 项全过`);
