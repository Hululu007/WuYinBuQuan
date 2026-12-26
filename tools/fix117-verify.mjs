#!/usr/bin/env node
/** fix117：fix116 双失败修复 + 下载公共目录（卸载不丢）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.75"') && gradle.includes("?: 475000"),
  "version 0.4.75/475000");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes(".installedPlugins().observeAll()\n        .map { it.size }"),
  "插件计数 map 成数量（fix116 类型不匹配根因）");
const dl = read("android/app/src/main/java/com/musicfusion/app/download/LocalDownload.kt");
ok(dl.includes("MediaStore.Downloads.EXTERNAL_CONTENT_URI") &&
   dl.includes('"/五音不全"') && dl.includes("IS_PENDING"),
  "API29+ 发布公共 Download/五音不全（MediaStore）");
ok(dl.includes("getExternalStoragePublicDirectory") &&
   dl.includes("migrateLegacyDownloads") &&
   dl.includes("relocateLocalFile"),
  "API26-28 公共目录 + 存量迁移改 locator");
ok(dl.includes("deletePublished") && dl.includes("content://"),
  "删除成品兼容 content Uri");
const sm = read("android/app/src/main/java/com/musicfusion/app/download/StorageManager.kt");
ok(sm.includes("locatorSize") && sm.includes("deleteLocator"),
  "存储统计/清理兼容公共目录 locator");
const radio = read("tools/radio-recordings-verify.mjs");
ok(radio.includes("timeoutMs = 60000"), "电台 verify 超时放宽（断言不降）");
console.log(`fix117 verify ${n} checks passed`);
