/** fix209：分享图标照 MusicFree 修改版实心圆点重做。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.77"') &&
  read("android/app/build.gradle.kts").includes("?: 577000"), "version 0.5.29/548000");
ok(read("server/src/version.ts").includes('"0.5.77"') &&
  read("server/src/version.ts").includes('"fix257"'), "期望服务器 v0.5.29/fix209");
const icon = read("android/app/src/main/res/drawable/ic_share.xml");
ok(icon.includes('android:fillColor="#00000000"') && icon.includes("a1.95,1.95"),
  "三空心小圆圈量测版");
ok(icon.includes("M8.25,11.20L16.38,7.36") && icon.includes('android:strokeWidth="0.9"'),
  "细直线连圆心止于圆点边缘");
for (const f of ["PlayerScreen.kt","MvDetailScreen.kt","KaraokeScreen.kt","PerformanceScreen.kt","WriteSongScreen.kt"])
  ok(read(`android/app/src/main/java/com/musicfusion/app/ui/${f}`).includes("ic_share"),
    `${f} 分享/邀请同用 ic_share`);
ok(read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt")
  .includes('joinToString("\\n")'), "集合详情作者播放量分两行");
console.log(`fix209-verify ${n} 项全过`);
