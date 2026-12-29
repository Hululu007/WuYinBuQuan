#!/usr/bin/env node
/** fix125：WizardSceneTest 断言同步演奏/我的默认关。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.57"') && gradle.includes("?: 557000"),
  "version 0.5.6/548000");
const test = read(
  "android/app/src/test/java/com/musicfusion/app/ui/WizardSceneTest.kt");
ok(test.includes("performanceEnabled = false"), "RADIO 反推关演奏");
ok(test.includes("WizardScene.PERFORMANCE_WRITE") &&
  test.includes("radioEnabled = false"), "演奏场景往返");
ok(read("android/app/src/main/java/com/musicfusion/app/settings/NavSettingsStore.kt").includes("libraryEnabled: Boolean = false") && test.includes("WizardScene.LISTEN.library"), "我的默认关+听歌场景含我的(fix179)");
console.log(`fix125-verify: ${n} passed`);
