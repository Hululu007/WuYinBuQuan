#!/usr/bin/env node
/** fix97：中文文件名双重编码修复+404 文案区分静态断言。 */
import assert from "node:assert";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const test = read("android/app/src/test/java/com/musicfusion/app/plugin/SubscriptionAuthLogicTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.22"') && gradle.includes("?: 422000"),
  "version 0.4.22/422000");

// 先解码再编码，+ 保护，owner/repo/branch/path 全走同一口径
ok(store.includes("fun encodePathSegment") &&
  store.includes('segment.replace("+", "%2B")') &&
  store.includes("java.net.URLDecoder.decode(") &&
  store.includes("val owner = encodePathSegment(parts[0])") &&
  store.includes("val ref = encodePathSegment(branch)") &&
  store.includes("encodePathSegment(it)"),
  "路径段先解码再编码，+ 保护不变成空格");
ok(!store.includes('URLEncoder.encode(it, "UTF-8")') &&
  !store.includes('URLEncoder.encode(branch, "UTF-8")'),
  "旧的直接编码双重编码路径已清除");

// Node 镜像 Kotlin 逻辑实测清单 87 条：转换后无 %25，
// 5 个中文条目解码路径在本地 mirror 存在（清单在时才查）
const encodeSeg = (seg) => {
  let decoded;
  try { decoded = decodeURIComponent(seg.replace(/\+/g, "%2B")); }
  catch { decoded = seg; }
  return encodeURIComponent(decoded)
    .replace(/[!'()*]/g, (c) => "%" + c.charCodeAt(0).toString(16).toUpperCase());
};
const toApi = (url) => {
  const parts = new URL(url).pathname.split("/").filter(Boolean);
  const [owner, repo, branch, ...rest] = parts;
  return "https://api.github.com/repos/" + encodeSeg(owner) + "/" +
    encodeSeg(repo) + "/contents/" + rest.map(encodeSeg).join("/") +
    "?ref=" + encodeSeg(branch);
};
ok(toApi("https://raw.githubusercontent.com/owner/repo/main/mirror/%E5%BF%AB%E6%89%8B-index.js")
    .includes("/mirror/%E5%BF%AB%E6%89%8B-index.js?ref=main") &&
  !toApi("https://raw.githubusercontent.com/owner/repo/main/mirror/%E5%BF%AB%E6%89%8B-index.js")
    .includes("%25"),
  "已编码中文文件名转换不出现 %25");
ok(toApi("https://raw.githubusercontent.com/owner/repo/main/mirror/快手-index.js")
    .includes("/mirror/%E5%BF%AB%E6%89%8B-index.js?ref=main"),
  "中文未编码输入转换正确");
ok(toApi("https://raw.githubusercontent.com/owner/repo/main/mirror/a+b.js")
    .includes("/mirror/a%2Bb.js?ref=main"),
  "含 + 路径保持字面加号");
const manifestPath = join(r, "../plugin-registry/subscriptions/wuyinbuquan-plugins.json");
if (existsSync(manifestPath)) {
  const manifest = JSON.parse(readFileSync(manifestPath, "utf8"));
  const entries = Array.isArray(manifest) ? manifest
    : manifest.plugins || manifest.items || [];
  const urls = entries.map((e) => typeof e === "string" ? e : e.url).filter(Boolean);
  const chinese = urls.filter((u) => /%[0-9A-Fa-f]{2}/.test(u));
  ok(urls.length === 87 && chinese.length === 5 &&
    urls.every((u) => !toApi(u).includes("%25")),
    "清单 87 条转换全无 %25，5 个中文条目在列");
  ok(chinese.every((u) => existsSync(join(r, "../plugin-registry",
    decodeURIComponent(new URL(u).pathname.split("/").slice(4).join("/"))))),
    "5 个中文条目解码路径本地 mirror 均存在");
}

// 404 文案区分清单本身与清单内条目
ok(store.includes("fun authFailureMessage") &&
  store.includes('status == 404 && what != "订阅地址"') &&
  store.includes("是该插件的文件路径问题") &&
  store.includes("不是令牌问题，无需重建令牌") &&
  store.includes("authFailureMessage(resp.status, what)"),
  "带令牌 404 区分清单本身与单个条目，不误导查令牌");
ok(store.includes("令牌无效或无权访问该仓库"),
  "清单本身 401/403/404 仍提示令牌/地址问题");

// 单测覆盖
ok(test.includes("中文文件名不双重编码") &&
  test.includes("带令牌404文案区分清单与条目") &&
  test.includes("%E5%BF%AB%E6%89%8B-index.js") &&
  test.includes("a%2Bb.js"),
  "单测覆盖已编码/未编码中文、含 + 路径与 404 文案");

console.log(`\nfix97 verify: ${n} 项全过`);
