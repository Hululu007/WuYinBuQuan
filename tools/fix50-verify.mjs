#!/usr/bin/env node
/** fix50 静态断言：NAS歌词/胶囊对比度/插件头注释/图标/APK名。 */
import assert from "node:assert";
import { existsSync, readFileSync, statSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(root, p), "utf8");
let passed = 0;
const check = (n, c) => { assert(c, n); passed++; console.log(`ok - ${n}`); };
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
check("胶囊跟随封面反差令牌配色", player.includes("胶囊跟随封面反差") && player.includes("val capsuleInk = tokens.onBackground"));
const engine = read("android/app/src/main/java/com/musicfusion/app/plugin/QuickJsPluginEngine.kt");
check("头注释元数据解析", engine.includes("parseHeadMeta") && engine.includes('headMeta["version"]'));
check("default解包+别名归一", engine.includes("p.default") && engine.includes('alias("search"') && engine.includes('alias("getLyric"'));
const appNav = read("ui/AppNav.kt".replace("ui/","android/app/src/main/java/com/musicfusion/app/ui/"));
check("下载随任务带歌词", appNav.includes("lyricsLinesJson = lyricsJson"));
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
check("NAS优先库内歌词+在线匹配回存", vm.includes("BadgeKind.NAS_FILE") && vm.includes("matchOnlineLyric") && vm.includes("nasLyricStore.put"));
const server = read("server/src/index.ts");
check("服务端入库存歌词+判重回填", server.includes("storeLyrics(db, recordingId") && server.includes("storeLyrics(db, dup.candidate.id"));
check("storeLyrics导出", read("server/src/lyrics.ts").includes("export function storeLyrics"));
for (const d of ["mdpi","hdpi","xhdpi","xxhdpi","xxxhdpi"]) {
  const f = join(root, `android/app/src/main/res/mipmap-${d}/ic_launcher.png`);
  check(`mipmap-${d}图标`, existsSync(f) && statSync(f).size > 1000);
}
check("adaptive icon", existsSync(join(root,"android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml")) && existsSync(join(root,"android/app/src/main/res/drawable-xxxhdpi/ic_launcher_foreground.png")));
check("Manifest图标", read("android/app/src/main/AndroidManifest.xml").includes('@mipmap/ic_launcher'));
check("APK输出名", read("android/app/build.gradle.kts").includes('archivesName.set("wuyinbuquan-v$appVersionName")') && !read("android/app/build.gradle.kts").includes("outputFileName"));
console.log(`fix50 verify ${passed} checks passed`);
