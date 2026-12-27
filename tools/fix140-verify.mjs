/** fix140：补推 fix139 漏推的 radio-recordings-verify 本体，断言与 CI 文件一致。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.83"') && gradle.includes("?: 483000"), "version 0.4.83/483000");
ok(gradle.includes('archivesName.set("wuyinbuquan-v$appVersionName")'), "APK名带v wuyinbuquan-v0.4.83-debug.apk");
const radio = read("tools/radio-recordings-verify.mjs");
// 与 fix139-verify 同口径：本体必须与断言同批进仓，CI 才不会对旧文件跑新断言
ok((radio.match(/3600 \* 1000/g) ?? []).length >= 3, "radio本体定时探针窗口1h（fix139漏推补齐）");
ok(!radio.includes("90 * 1000") && !radio.includes("+ 60 * 1000"), "radio本体无60/90s短窗口残留");
ok((radio.match(/durationSec: 60,/g) ?? []).length === 5, "radio本体录制60s五处");
ok(radio.includes('child.kill("SIGKILL")') && radio.includes("await Promise.race([exited, sleep(10000)])"), "radio本体停服等真正退出");
const f139 = read("tools/fix139-verify.mjs");
ok(f139.includes('?: "0.4.83"'), "fix139-verify版本断言同步0.4.83");
console.log(`fix140 verify ${n} checks passed`);
