#!/usr/bin/env node
/** fix137：server verify 旧断言同步 + radio 慢机等待轮询。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.89"') && gradle.includes("?: 489000"), "version 0.4.89/489000");
ok(read("tools/fix117-verify.mjs").includes("timeoutMs = 60000"), "fix117 超时断言同步60s");
ok(read("tools/fix130-verify.mjs").includes("印戳去边框保留分色"), "fix130 去边框断言同步");
const radio = read("tools/radio-recordings-verify.mjs");
ok(radio.includes("timeoutMs = 60000") && !radio.includes("undefined, 8000"), "radio 定时等待不设8s短限");
ok(radio.includes('waitStatus(manualId, ["recording"])'), "radio 录制中状态轮询不靠固定sleep");
ok(gradle.includes('archivesName.set("wuyinbuquan-v$appVersionName")'), "APK名带v wuyinbuquan-v0.4.89-debug.apk");
console.log(`fix137 verify ${n} checks passed`);
