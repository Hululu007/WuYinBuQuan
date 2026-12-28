/** fix210：音响振动幅度/MV歌词直查/歌词预取竞速落盘。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.44"') &&
  read("android/app/build.gradle.kts").includes("?: 544000"), "version 0.5.33/544000");
ok(read("server/src/version.ts").includes('"0.5.44"') &&
  read("server/src/version.ts").includes('"fix224"'), "期望服务器 v0.5.33/fix213");
const ps = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
ok(ps.includes("speakerLevel * 0.18f") && ps.includes("speakerLevel * 0.24f"),
  "音响振动缩放/声波圈幅度加大");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok(vm.includes("directPlugin") && vm.includes("dc.rawJson"),
  "MV歌词同插件候选直查");
ok(vm.includes('Log.i("MvLyric"') && vm.includes("MV歌词未匹配到"),
  "MV歌词诊断日志+状态明示");
ok(vm.includes("delay(3_500)") && vm.includes("matchOnlineLyric(track, plugin?.manifest?.name"),
  "歌词本源慢时跨插件竞速");
ok(vm.includes("tracks.take(20)") && vm.includes("Semaphore(2)"),
  "可见行前20歌词并行预取");
ok(vm.includes("getByKey(badge.locator)") && vm.includes("putByKey(badge.locator, json)"),
  "自动歌词按locator落盘缓存");
ok(read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt")
  .includes("lyric_auto:$key"), "落盘缓存实现 app_settings");
console.log(`fix210-verify ${n} 项全过`);
