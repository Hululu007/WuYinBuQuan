#!/usr/bin/env node
/** fix130：印戳强对比底色（用户拍板）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.87"') && gradle.includes("?: 487000"), "version 0.4.87/487000");
const stamp = read("android/app/src/main/java/com/musicfusion/app/ui/SourceStamp.kt");
ok(stamp.includes(".background(color, shape)"), "平台色不透明实底");
ok(!stamp.includes("tokens.card.copy(alpha = 0.55f)"), "去除半透明白底");
ok(stamp.includes("onArgbFor") && stamp.includes("contrastRatio"), "黑白字按对比度取高者");
ok(stamp.includes("color = onColor"), "印戳文字强对比色");
ok(!stamp.includes(".border("), "印戳去边框保留分色（fix136）");
const lib = read("android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt");
ok(lib.includes("onArgbFor(targetLabel)"), "下载目标标记同强对比口径");
const test = read("android/app/src/test/java/com/musicfusion/app/ui/SourceStampColorsTest.kt");
ok(test.includes("strongContrastOnColor") && test.includes(">= 4.5"), "单测对比度保底4.5");
ok(gradle.includes('archivesName.set("wuyinbuquan-v$appVersionName")'), "APK名带v wuyinbuquan-v0.4.87-debug.apk");
const yml = read(".github/workflows/android.yml");
ok(yml.includes('echo "name=wuyinbuquan-v${version}-debug"'), "artifact zip同名带v");
console.log(`fix130 verify ${n} checks passed`);
