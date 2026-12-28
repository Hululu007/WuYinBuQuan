/** fix215：downloadTrack 签名对齐（force 前移，onMessage 最后）。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.36"') &&
  read("android/app/build.gradle.kts").includes("?: 536000"), "version 0.5.36/536000");
ok(read("server/src/version.ts").includes('"0.5.36"') &&
  read("server/src/version.ts").includes('"fix216"'), "期望服务器 v0.5.36/fix215");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const sig = nav.slice(nav.indexOf("private fun downloadTrack("), nav.indexOf("\n) {", nav.indexOf("private fun downloadTrack(")));
ok(sig.indexOf("force: Boolean") < sig.indexOf("onFinished:") &&
  sig.indexOf("onFinished:") < sig.indexOf("onMessage:") &&
  sig.trimEnd().endsWith("onMessage: (String) -> Unit = {},"),
  "force在回调前 onMessage为最后参数");
ok((nav.match(/downloadTrack\(/g) || []).length === 4, "全仓三处调用加一处定义");
ok(nav.includes("duplicatePrompt") && nav.includes("scanLocalNow"), "fix213内容保留");
const bk = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginBackup.kt");
ok(bk.includes("CURRENT_VERSION = 2") && bk.includes("AES/GCM/NoPadding"), "一键备份格式未改");
console.log(`fix215-verify ${n} 项全过`);
