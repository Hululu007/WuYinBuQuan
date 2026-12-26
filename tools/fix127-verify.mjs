#!/usr/bin/env node
/** fix127：演奏吉他B实心图标1:1 + 我的默认关（存量同口径）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.78"') && gradle.includes("?: 478000"),
  "version 0.4.78/478000");
const icon = read("android/app/src/main/res/drawable/ic_tab_performance.xml");
ok(icon.includes('android:viewportWidth="64"') &&
  icon.includes('android:rotation="42"') &&
  icon.includes('android:pivotX="32"'), "原型 i-guitar viewBox64 rotate42");
ok(icon.includes("M28.8,12 L28.8,29.5") &&
  icon.includes("M27.2,42.5a4.8,4.8") &&
  icon.includes('android:fillType="evenOdd"'),
  "吉他B实心路径+音孔透底");
ok(!icon.includes("strokeWidth"), "无钢琴描边抽象图标");
const store = read(
  "android/app/src/main/java/com/musicfusion/app/settings/NavSettingsStore.kt");
ok(store.includes("val libraryEnabled: Boolean = false"), "我的默认关");
ok(store.includes('libraryEnabled = dao.get(KEY_LIBRARY) == "true"'),
  "仅手动开启落盘才显示我的");
ok(!store.includes("isExistingUser"), "存量不再保持显示");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("ic_tab_performance"), "底部演奏用吉他图标资源");
console.log(`fix127 verify ${n} checks passed`);
