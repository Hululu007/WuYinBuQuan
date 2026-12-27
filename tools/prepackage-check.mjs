#!/usr/bin/env node
// 打包前门禁（工程化技能 software-engineering-gates 落地，见 docs/golden-paths.md）。
// 用法：node tools/prepackage-check.mjs [--quick]
//   默认：括号平衡 + 敏感文件 + 黄金路径清单 + 全部 verify 脚本
//   --quick：跳过 verify 脚本（只查结构），打包交付不许用 quick 蒙混
// 任一失败退出码 1，不许打包。
import { execFileSync } from "node:child_process";
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { dirname, join, relative } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const quick = process.argv.includes("--quick");
let failures = 0;
const fail = (msg) => { failures++; console.log(`FAIL ${msg}`); };
const ok = (msg) => console.log(`ok   ${msg}`);

function walk(dir, exts, out = []) {
  for (const name of readdirSync(dir)) {
    if (name === "node_modules" || name === ".git" || name === "build") continue;
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p, exts, out);
    else if (exts.some((e) => name.endsWith(e))) out.push(p);
  }
  return out;
}

// 1) Kotlin 括号平衡粗检。TS 有正则字面量与模板字符串，粗检误报多，
// TS 侧靠 verify 脚本实跑与 tsc，不在此粗检。
for (const [dir, exts] of [["android", [".kt", ".kts"]]]) {
  const base = join(root, dir);
  if (!existsSync(base)) continue;
  let bad = 0;
  for (const file of walk(base, exts)) {
    // 单趟扫描剥字符串/字符/注释（fix45）：字符串里的 /*（如全放行
    // MIME）不能误判为块注释起点，先剥注释的旧顺序会吃掉整段代码
    const raw = readFileSync(file, "utf8");
    let text = "";
    for (let i = 0; i < raw.length; i++) {
      const c = raw[i], n = raw[i + 1] ?? "";
      if (raw.startsWith('"""', i)) {
        const end = raw.indexOf('"""', i + 3);
        i = end < 0 ? raw.length : end + 2;
      } else if (c === "/" && n === "*") {
        // Kotlin 块注释可嵌套（fix113）：注释内出现 /* 会再开一层，
        // 必须按深度找配对 */，否则 KDoc 里写 glob 会吞掉后续代码
        let depth = 1; i += 2;
        while (i < raw.length && depth > 0) {
          if (raw.startsWith("/*", i)) { depth++; i += 2; }
          else if (raw.startsWith("*/", i)) { depth--; i += 2; }
          else i++;
        }
        if (depth > 0) { fail(`块注释未闭合 ${relative(root, file)}`); bad++; }
        i--;
      } else if (c === "/" && n === "/") {
        const end = raw.indexOf("\n", i);
        i = end < 0 ? raw.length : end - 1;
      } else if (c === '"' || c === "'") {
        i++;
        while (i < raw.length && raw[i] !== c) {
          if (raw[i] === "\\") i++;
          i++;
        }
      } else text += c;
    }
    for (const [open, close] of [["{", "}"], ["(", ")"], ["[", "]"]]) {
      const o = text.split(open).length - 1;
      const c = text.split(close).length - 1;
      if (o !== c) { fail(`括号不平衡 ${relative(root, file)} ${open}${close} ${o}/${c}`); bad++; }
    }
  }
  if (!bad) ok(`${dir} 括号平衡`);
}

// 2) 敏感文件不许混入打包范围（debug 签名是唯一例外，公开口令）
const sensitive = walk(root, [".jks", ".keystore", ".p12", ".pem", ".env"])
  .map((p) => relative(root, p))
  .filter((p) => p !== "android/app/debug-signing.p12" && !p.endsWith(".env.example"));
if (sensitive.length) fail(`敏感文件混入: ${sensitive.join(", ")}`);
else ok("无敏感文件混入（debug-signing.p12 例外）");

// 3) 黄金路径清单存在且非空
const golden = join(root, "docs/golden-paths.md");
if (existsSync(golden) && readFileSync(golden, "utf8").includes("已真机确认")) ok("黄金路径清单存在");
else fail("docs/golden-paths.md 缺失或无已确认路径");

// 4) CI 含单元测试门禁
const ci = readFileSync(join(root, ".github/workflows/android.yml"), "utf8");
if (ci.includes("testDebugUnitTest")) ok("CI 含 testDebugUnitTest 门禁");
else fail("android.yml 缺 testDebugUnitTest");

// 4b) fix173 静态签名核对：@Composable 只能标函数。fix172 把注解
// 误放在 enum 前、MiniPlayerBar 反而没标，字符串断言式 verify
// 没拦住、CI compileDebugKotlin 才爆。逐行扫注解下一声明。
{
  let bad = 0;
  for (const file of walk(join(root, "android"), [".kt"])) {
    const lines = readFileSync(file, "utf8").split("\n");
    for (let i = 0; i < lines.length; i++) {
      if (lines[i].trim() !== "@Composable") continue;
      const nxt = lines.slice(i + 1, i + 4)
        .map((x) => x.trim())
        .find((x) => x && !x.startsWith("//") &&
          !x.startsWith("/*") && !x.startsWith("*"));
      if (nxt && /^(enum class|data class|class|object|interface|val|var)\b/
          .test(nxt)) {
        fail(`@Composable 误标非函数 ${relative(root, file)}:${i + 1} ${nxt}`);
        bad++;
      }
    }
  }
  if (!bad) ok("@Composable 只标函数（静态签名核对）");
}

// 4c) fix174 静态类型核对：String 状态赋值 runCatching 必须显式
// runCatching<String>。fix173 AppNav recognitionProvidersLabel =
// runCatching { return@runCatching ... joinToString } 泛型推断为
// Any，字符串断言式 verify 没拦住、CI compileDebugKotlin 才爆。
{
  let bad = 0;
  for (const file of walk(join(root, "android"), [".kt"])) {
    const lines = readFileSync(file, "utf8").split("\n");
    for (let i = 0; i < lines.length; i++) {
      if (/\b\w*Label\s*=\s*runCatching\s*\{/.test(lines[i])) {
        fail(`String 状态 runCatching 未显式 <String> ${relative(root, file)}:${i + 1}`);
        bad++;
      }
    }
  }
  if (!bad) ok("String 状态 runCatching 显式类型（静态核对）");
}

// 4d) fix175 静态核对：return@label 后换行再写值会被分号推断
// 切断（return Unit + 独立表达式），fix174 AppNav 2752 同区第三次
// 编译失败。带值标签返回必须同行；识曲标签区关键行一并断言。
{
  let bad = 0;
  for (const file of walk(join(root, "android"), [".kt"])) {
    const lines = readFileSync(file, "utf8").split("\n");
    for (let i = 0; i < lines.length; i++) {
      if (/return@[A-Za-z_]\w*\s*$/.test(lines[i])) {
        const nxt = (lines[i + 1] || "").trim();
        if (/^"/.test(nxt) || /^(null|true|false|-?\d)/.test(nxt)) {
          fail(`return@label 换行带值被切断 ${relative(root, file)}:${i + 1}`);
          bad++;
        }
      }
    }
  }
  const nav = readFileSync(join(root,
    "android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt"), "utf8");
  if (!nav.includes("val label: String = runCatching {") ||
      !nav.includes("recognitionProvidersLabel = label") ||
      nav.includes("return@runCatching")) {
    fail("识曲标签区须显式 String 变量且不用 return@runCatching 带值");
    bad++;
  }
  if (!bad) ok("return@label 带值同行+识曲标签显式String（静态核对）");
}

// 5) 全部 verify 脚本（quick 跳过）
if (quick) {
  console.log("skip verify 脚本（--quick，打包交付不许用）");
} else {
  const scripts = readdirSync(join(root, "tools"))
    .filter((n) => n.endsWith("-verify.mjs"))
    .sort();
  let passed = 0;
  for (const name of scripts) {
    try {
      execFileSync(process.execPath, [join(root, "tools", name)], {
        cwd: root, stdio: "pipe", timeout: 120_000,
      });
      passed++;
    } catch (e) {
      fail(`verify 失败 ${name}: ${String(e.stdout ?? "").split("\n").filter(Boolean).slice(-2).join(" | ")}`);
    }
  }
  if (passed === scripts.length) ok(`verify 脚本 ${passed}/${scripts.length} 全过`);
}

console.log(failures ? `\nprepackage-check: ${failures} 项失败，不许打包` : "\nprepackage-check: 全部通过，可以打包");
process.exit(failures ? 1 : 0);
