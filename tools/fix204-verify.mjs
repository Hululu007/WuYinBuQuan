/** fix204：MV 桌面歌词同步匹配竞速、锁屏会话切 MV、分享图标连线闭合。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.26"') &&
  read("android/app/build.gradle.kts").includes("?: 526000"),
  "version 0.5.26/526000");
ok(read("server/src/version.ts").includes('"0.5.26"') &&
  read("server/src/version.ts").includes('"fix206"'),
  "期望服务器 v0.5.26/fix205");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok(vm.includes("Semaphore(6)") && vm.includes("select {") &&
  vm.includes("preferredPluginName"),
  "MV歌词匹配6路并行竞速+来源插件优先");
ok(vm.includes("matchLyricOnPlugin") && vm.includes("track.title.trim(),"),
  "带歌手搜不到再只搜歌名兜底");
ok(vm.includes("normalizeLyricTitle") && vm.includes("lyricTitleMatches"),
  "标题归一化模糊命中不逐字相等");
ok(vm.includes("repeat(2)") && vm.includes("delay(4_000)"),
  "MV歌词首轮未命中隔4s重试一轮");
ok(vm.includes("loadMvLyric(\n                candidate.title.ifBlank { candidateUi.title },\n                candidateUi.artistText, plugin.manifest.name)") &&
  vm.includes("loadMvLyric(title, artistText, seed.pluginName)"),
  "MV歌词匹配带来源插件名优先");
ok(vm.includes("PlaybackService.setMvSessionActive(") &&
  vm.includes("mvState.audioMode == MvAudioMode.MV_AUDIO"),
  "媒体会话跟随MV出声形态切换");
ok(vm.includes("updateSessionMetadata(") &&
  vm.includes("PlaybackService.refreshSessionPlayer()"),
  "setMvDetail下发MV锁屏元数据并刷新会话");
const svc = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackService.kt");
ok(svc.includes("fun setMvSessionActive") && svc.includes("current.setPlayer(wrapperFor(queue))"),
  "会话setPlayer切换MV/歌曲播放器");
ok(svc.includes("PlaybackSessionMode.MV -> attachedMvPlayer?.sessionMetadata()"),
  "MV会话元数据覆盖为MV歌名歌手封面");
const mv = read("android/app/src/main/java/com/musicfusion/app/player/MvPlayer.kt");
ok(mv.includes("fun sessionMetadata()") &&
  mv.includes("PlaybackService.attachMvPlayer(this)") &&
  mv.includes("PlaybackService.ensureStarted(context)"),
  "MV播放器登记桥接+出声确保会话服务+元数据");
const share = read("android/app/src/main/res/drawable/ic_share.xml");
ok(share.includes('android:pathData="M8,10.7L16,5.3M8,13.3L16,18.7"') &&
  !share.includes("8.6,10.8"),
  "分享图标连线端点落在圆周上三圆闭合");
ok(svc.includes("fun setCurrentLyricLine") &&
  svc.includes(".setSubtitle(currentLyricLine"),
  "听歌会话副标题=当前歌词行随进度更新");
ok(vm.includes("PlaybackService.setCurrentLyricLine("),
  "进度轮询下发当前歌词行听歌MV共用");
ok(mv.includes("PlaybackService.currentLyricLine"),
  "MV会话副标题同源歌词行");
ok(svc.includes("enum class PlaybackSessionMode { SONG, MV, KARAOKE, RADIO, PERFORMANCE }") &&
  svc.includes("fun setSessionMode("),
  "五模式媒体会话统一接管");
ok(svc.includes("attachedKaraokePlayer?.play()") &&
  svc.includes("radio.toggle()"),
  "K歌双轨同控+电台toggle跳直播边缘");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("PlaybackSessionMode.KARAOKE") &&
  nav.includes("PlaybackSessionMode.RADIO") &&
  nav.includes("PlaybackSessionMode.PERFORMANCE"),
  "胶囊同源下发K歌电台演奏会话");
const radio = read("android/app/src/main/java/com/musicfusion/app/radio/Radio.kt");
ok(radio.includes("attachRadioPlayer(this)") &&
  radio.includes("title = station.name"),
  "电台播放器登记+台名接管会话");
const karaoke = read("android/app/src/main/java/com/musicfusion/app/player/KaraokePlayer.kt");
ok(karaoke.includes("attachKaraokePlayer(this)") &&
  karaoke.includes("val sessionPlayer"),
  "K歌播放器登记+伴奏轨会话委托");
console.log(`fix204-verify ${n} 项全过`);
