#!/usr/bin/env node
/** fix113：CI 编译失败修复（android run 51780946582）。
 * 根因：AppNav KDoc 内写 plugins 目录 glob，其中斜杠星在 Kotlin
 * 嵌套块注释中再开一层，配对星斜杠只关内层，外层 KDoc 吞掉
 * readLocalBundle 等函数直至 launchPluginFilePicker 注释尾，
 * 其函数体成顶层残留报 Expecting a top level declaration。 */
import assert from "node:assert";
import { readFileSync, readdirSync, statSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.28"') && gradle.includes("?: 428000"),
  "version 0.4.28/428000");
const nav = read(
  "android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(!nav.includes("plugins/*.js") &&
   nav.includes("plugins 目录下 js 文件"),
  "KDoc 内 glob 已改写，不再嵌套开注释");
ok(nav.includes("private fun readLocalBundle(") &&
   nav.includes("private fun launchPluginFilePicker("),
  "被吞函数声明恢复可见");
// 全仓 .kt 嵌套块注释深度扫描：任一文件未闭合即失败
function walk(dir, out = []) {
  for (const name of readdirSync(dir)) {
    if (name === "build") continue;
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p, out);
    else if (name.endsWith(".kt")) out.push(p);
  }
  return out;
}
let unclosed = [];
for (const file of walk(join(r, "android"))) {
  const raw = readFileSync(file, "utf8");
  let depth = 0;
  for (let i = 0; i < raw.length; i++) {
    if (raw.startsWith('"""', i)) {
      const end = raw.indexOf('"""', i + 3);
      i = end < 0 ? raw.length : end + 2;
    } else if (depth === 0 && (raw[i] === '"' || raw[i] === "'")) {
      const q = raw[i]; i++;
      while (i < raw.length && raw[i] !== q && raw[i] !== "\n") {
        if (raw[i] === "\\") i++;
        i++;
      }
    } else if (depth === 0 && raw.startsWith("//", i)) {
      const end = raw.indexOf("\n", i);
      i = end < 0 ? raw.length : end;
    } else if (raw.startsWith("/*", i)) { depth++; i++; }
    else if (raw.startsWith("*/", i) && depth > 0) { depth--; i++; }
  }
  if (depth !== 0) unclosed.push(file);
}
ok(unclosed.length === 0,
  `全仓 .kt 嵌套块注释闭合（${unclosed.length} 个未闭合）`);
const pre = read("tools/prepackage-check.mjs");
ok(pre.includes("Kotlin 块注释可嵌套（fix113）") &&
   pre.includes("块注释未闭合"),
  "prepackage 按嵌套深度查块注释防复发");
console.log(`fix113-verify ${n}/${n} passed`);
