/** fix205：fix204 编译修复（buildUpon/subtitle/转义）。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.70"') &&
  read("android/app/build.gradle.kts").includes("?: 570000"), "version 0.5.29/548000");
ok(read("server/src/version.ts").includes('"0.5.70"') &&
  read("server/src/version.ts").includes('"fix250"'), "期望服务器 v0.5.29/fix205");
const svc = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackService.kt");
const mv = read("android/app/src/main/java/com/musicfusion/app/player/MvPlayer.kt");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok(svc.includes("base.buildUpon()"), "metadata 拷贝 buildUpon");
ok(!svc.includes(".setDisplaySubtitle(") && !mv.includes(".setDisplaySubtitle("),
  "无 setDisplaySubtitle（Media3 1.4.1 不存在）");
ok(svc.includes(".setSubtitle(currentLyricLine") && mv.includes(".setSubtitle(PlaybackService.currentLyricLine"),
  "歌词行 subtitle 保留");
ok(vm.includes(String.raw`[\\s·・\\-—`), "标题归一化转义修复");
console.log(`fix205-verify ${n} 项全过`);
