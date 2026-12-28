/** fix206：废弃代码清理（无用 import/死 drawable），预留计划代码保留。 */
import { existsSync, readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.33"') &&
  read("android/app/build.gradle.kts").includes("?: 533000"), "version 0.5.29/533000");
ok(read("server/src/version.ts").includes('"0.5.33"') &&
  read("server/src/version.ts").includes('"fix213"'), "期望服务器 v0.5.29/fix207");
ok(!existsSync("android/app/src/main/res/drawable/ic_desktop_lyric.xml"), "死 drawable 已删");
const disc = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(!disc.includes("import android.content.Intent") && disc.includes("CircularProgressIndicator"),
  "Discover 无用 import 已清（CircularProgressIndicator fix211下拉刷新在用）");
ok(existsSync("android/app/src/main/java/com/musicfusion/app/ui/PerformanceScreen.kt") &&
  existsSync("android/app/src/main/java/com/musicfusion/app/ui/WriteSongScreen.kt"),
  "演奏/写歌预留骨架保留");
console.log(`fix206-verify ${n} 项全过`);
