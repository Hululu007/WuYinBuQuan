#!/usr/bin/env node
/** fix102：混淆插件 module[解码(...)] 导出识别 + 订阅导入并发预取。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const store = read(
  "android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const test = read(
  "android/app/src/test/java/com/musicfusion/app/plugin/" +
  "PluginFormatDetectorTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.28"') && gradle.includes("?: 428000"),
  "version 0.4.28/428000");

// 根因：hebijunge 混淆导出无字面 module.exports，探测放宽
ok(store.includes('Regex("""\\b(?:module|exports)\\s*\\[""")') &&
  store.includes("bracketExport.containsMatchIn(source)"),
  "探测认 module[/exports[ 混淆导出");
ok(store.includes('source.contains("module.exports")') &&
  store.includes('source.contains("exports.")'),
  "原 MusicFree 字面导出保留");
ok(store.indexOf("if (isLx) return PluginFormat.LX") <
  store.indexOf("bracketExport.containsMatchIn"),
  "LX 判定仍优先");
ok(test.includes("obfuscatedBracketExport") &&
  test.includes("manifestJsonNotPlugin"),
  "单测覆盖混淆导出与清单 JSON 不误判");

// 导入耗时：条目 6 路并发预取，试运行落盘串行保序
ok(store.includes("val gate = Semaphore(6)") &&
  store.includes("gate.withPermit") &&
  store.includes("entries.zip(scripts)"),
  "订阅条目 6 路并发预取、串行导入保序");
ok(store.includes("authToken = token, authBaseUrl = url"),
  "预取仍带令牌同仓校验（fix96 通道不变）");

console.log(`fix102-verify ${n}/${n} passed`);
