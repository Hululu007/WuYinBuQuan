/** fix212：fix211编译修复+分享图标量测+MV歌词回归。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.78"') &&
  read("android/app/build.gradle.kts").includes("?: 578000"), "version 0.5.33/548000");
ok(read("server/src/version.ts").includes('"0.5.78"') &&
  read("server/src/version.ts").includes('"fix258"'), "期望服务器 v0.5.33/fix212");
const ds = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(ds.includes("import androidx.compose.ui.zIndex") &&
  ds.includes("import androidx.compose.ui.input.nestedscroll.nestedScroll") &&
  !ds.includes(".androidx.compose.ui.zIndex") &&
  ds.includes(".zIndex(1f)") && ds.includes(".nestedScroll(pullConnection)"),
  "下拉刷新扩展正规import");
ok(ds.includes("松手换一批") && ds.includes("discoverRefreshing"), "fix211下拉刷新保留");
const ic = read("android/app/src/main/res/drawable/ic_share.xml");
ok(ic.includes("18.07,6.56") && ic.includes("6.56,12") &&
  ic.includes("18.07,17.44") && ic.includes('android:strokeWidth="0.9"') &&
  ic.includes('android:fillColor="#00000000"'), "分享图标空心量测版");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const race = vm.indexOf("matchOnlineLyric(track, preferredPluginName)");
const direct = vm.indexOf("dp.lyricJson", race);
ok(race > 0 && direct > race && vm.includes("直查与跨插件竞速并行"),
  "MV歌词直查竞速并行");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt")
  .includes("rms * 0.65f + pulse * 0.5f"), "音响振动RMS恒定也律动");
console.log(`fix212-verify ${n} 项全过`);
