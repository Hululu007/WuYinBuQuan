#!/usr/bin/env node
/**
 * QuickJsPluginEngine 桥接/引导 JS 逻辑 Node 验证（虚构插件）。
 * 直接从 QuickJsPluginEngine.kt 抽取 HOST_BRIDGE_JS 与 LX_BOOTSTRAP 原文，
 * 以 mock __mfHostNative（同 Kotlin 绑定契约）+ assets/shims 预加载顺序运行，
 * 模拟 evalJson 包装（async + evalResult 回调回传，evaluate 不解包
 * Promise 的真机行为），验证 MusicFree 与 LX 两条链。
 * 运行：node tools/quickjs-bridge-verify.mjs
 */
import vm from "node:vm";
import fs from "node:fs";
import assert from "node:assert";
import path from "node:path";
import { createHash, randomBytes } from "node:crypto";
import { fileURLToPath } from "node:url";

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), "..");
const kt = fs.readFileSync(path.join(root,
  "android/app/src/main/java/com/musicfusion/app/plugin/QuickJsPluginEngine.kt"), "utf8");
function extract(name) {
  const m = kt.match(new RegExp(name + ' = """([\\s\\S]*?)"""'));
  assert(m, name + " not found in Kotlin source");
  return m[1];
}
const HOST_BRIDGE_JS = extract("HOST_BRIDGE_JS");
const LX_BOOTSTRAP = extract("LX_BOOTSTRAP");

let passed = 0;
const check = (name, cond) => { assert(cond, name); passed++; console.log("ok - " + name); };

function makeContext() {
  const requests = [];
  const evalCallbacks = new Map();
  const sandbox = { console };
  sandbox.globalThis = sandbox;
  sandbox.__mfHostNative = {
    network: async (json) => {
      const req = JSON.parse(json);
      requests.push(req);
      return JSON.stringify({ status: 200, headers: {},
        body: JSON.stringify({ echo: req.url }) });
    },
    delay: async (ms) => { await new Promise(r => setTimeout(r, +ms)); return "null"; },
    digest: (spec) => {
      const i = spec.indexOf("\n");
      const algo = { "MD5": "md5", "SHA-1": "sha1", "SHA-256": "sha256" }[spec.slice(0, i)];
      return createHash(algo).update(spec.slice(i + 1)).digest("hex");
    },
    bufferFrom: (spec) => {
      const i = spec.indexOf("\n");
      return Buffer.from(spec.slice(i + 1), spec.slice(0, i) === "hex" ? "hex" : "utf8").toString("base64");
    },
    bufferToString: (spec) => {
      const i = spec.indexOf("\n");
      return Buffer.from(spec.slice(i + 1), "base64").toString(spec.slice(0, i) === "hex" ? "hex" : "utf8");
    },
    // 安全随机字节 hex（同 Kotlin randomHex 绑定契约，SecureRandom）
    randomHex: (spec) => randomBytes(Math.min(1024, Math.max(1, +spec || 32))).toString("hex"),
    log: () => "null",
    // evalJson 结果回调（同 Kotlin evalResult 绑定契约）
    evalResult: (specJson) => {
      const spec = JSON.parse(specJson);
      const cb = evalCallbacks.get(spec.id);
      if (cb) {
        evalCallbacks.delete(spec.id);
        if (spec.ok) cb.resolve(spec.value);
        else cb.reject(new Error(spec.error));
      }
      return "null";
    },
    // cheerio 桥接 mock：入参 JSON {html, selector}，返回 JSON 字符串数组
    htmlSelect: (specJson) => {
      const spec = JSON.parse(specJson);
      if (!spec.html.includes('id="chart"')) return JSON.stringify({ error: "no chart" });
      return JSON.stringify([
        { tag: "li", attrs: { "data-id": "s1" }, text: "山海", html: "<a>山海</a>" },
      ]);
    },
  };
  vm.createContext(sandbox);
  return { sandbox, requests, evalCallbacks };
}

// 与 Kotlin evalJson 相同包装：evaluate 不解包 Promise（真机实测
// 返回字符串 "Promise"），结果经 __mfHostNative.evalResult 回调回传
let evalSeq = 0;
async function evalJson(ctx, script) {
  const id = ++evalSeq;
  const result = new Promise((resolve, reject) =>
    ctx.evalCallbacks.set(id, { resolve, reject }));
  const wrapped = `(async () => { try {` +
    ` const __r = await (async () => {\n${script}\n})();` +
    ` __mfHostNative.evalResult(JSON.stringify({ id: ${id}, ok: true,` +
    ` value: JSON.stringify(__r === undefined ? null : __r) }));` +
    ` } catch (e) { __mfHostNative.evalResult(JSON.stringify(` +
    `{ id: ${id}, ok: false, error: String((e && e.stack) || e) })); } })(); "pending";`;
  const evalReturn = vm.runInContext(wrapped, ctx.sandbox);
  assert(evalReturn === "pending", "evaluate 返回值应被忽略");
  return result;
}

async function preload(ctx) {
  await evalJson(ctx, HOST_BRIDGE_JS);
  for (const name of ["qs", "he", "cheerio", "axios", "bundled-libs"]) {
    const code = fs.readFileSync(path.join(root,
      `android/app/src/main/assets/shims/${name}.js`), "utf8");
    await evalJson(ctx, code + "\nreturn null;");
  }
  // 打包原库登记（镜像 Kotlin registerBundledLibs：源码字符串转义传入，
  // 此处 JSON.stringify 等价 JSONObject.quote；只登记不求值）
  for (const [mod, file] of [["crypto-js", "crypto-js.js"],
                             ["dayjs", "dayjs.min.js"],
                             ["big-integer", "BigInteger.min.js"]]) {
    const source = fs.readFileSync(path.join(root,
      `android/app/src/main/assets/shims/bundled/${file}`), "utf8");
    await evalJson(ctx,
      `globalThis.__mfBundled.registerBundledSource(` +
      `${JSON.stringify(mod)}, ${JSON.stringify(source)});\nreturn null;`);
  }
  const requireCode = fs.readFileSync(path.join(root,
    "android/app/src/main/assets/shims/require.js"), "utf8");
  await evalJson(ctx, requireCode + "\nreturn null;");
}

// MusicFree 链
{
  const ctx = makeContext();
  await preload(ctx);
  await evalJson(ctx, `
    globalThis.module = { exports: {} };
    globalThis.exports = globalThis.module.exports;
    globalThis.env = { appVersion: "0.1.0", capabilities: { structuredLyric: true },
      getUserVariables: function () { return {}; } };
    return null;`);
  const plugin = `
    const axios = require("axios");
    module.exports = {
      platform: "虚构源", version: "1.0",
      search: async (kw, page, type) => {
        const r = await axios.get("https://example.invalid/search", { params: { kw } });
        return { isEnd: true, data: [{ id: "a1", title: "山海", artist: "林小满",
          duration: 240, qualities: { standard: { url: "https://example.invalid/a.mp3" } } }] };
      },
      getLyric: async (item) => ({ rawLrc: "[00:01.00]山海" }),
    };`;
  await evalJson(ctx, `(function () {\n${plugin}\n})(); return null;`);
  const manifest = JSON.parse(await evalJson(ctx, `
    const p = globalThis.module.exports || {};
    globalThis.__mfPlugin = p;
    return { platform: p.platform || "", hasSearch: typeof p.search === "function",
      hasPlay: typeof p.getMediaSource === "function",
      hasLyric: typeof p.getLyric === "function" };`));
  check("MusicFree manifest 提取", manifest.platform === "虚构源" && manifest.hasSearch && !manifest.hasPlay);
  const search = JSON.parse(await evalJson(ctx,
    `return await globalThis.__mfPlugin.search("山海", 1, "music");`));
  check("MusicFree search 经 axios 垫片走宿主网络", search.data[0].title === "山海" && ctx.requests.length === 1);
  const play = JSON.parse(await evalJson(ctx, `
    const item = ${JSON.stringify(search.data[0])};
    const p = globalThis.__mfPlugin;
    if (typeof p.getMediaSource === "function") { const r = await p.getMediaSource(item, "standard"); if (r && r.url) return r; }
    const qUrl = item.qualities && item.qualities["standard"] && item.qualities["standard"].url;
    if (qUrl) return { url: qUrl };
    return null;`));
  check("MusicFree 无 getMediaSource 回退 qualities.url", play.url.endsWith("a.mp3"));
  const cheerioResult = JSON.parse(await evalJson(ctx, `
    const cheerio = require("cheerio");
    const $ = cheerio.load(
      '<div id="chart"><ul><li class="song" data-id="s1">' +
      '<a class="name" href="/song/s1">山海</a></li></ul></div>');
    const pure = $("li.song a.name").text();
    const bridged = $("li:contains(山海)"); // 纯 JS 不支持 -> HOST_BRIDGE_JS htmlSelect
    return { pure: pure, bridgedText: bridged.text(),
      bridgedId: bridged.attr("data-id") };`));
  check("cheerio 纯 JS 子集经预加载可用", cheerioResult.pure === "山海");
  check("cheerio 不支持选择器经 HOST_BRIDGE_JS 转调 htmlSelect",
    cheerioResult.bridgedText === "山海" && cheerioResult.bridgedId === "s1");
  // 打包原库经预加载登记后 require 可用；AES 口令往返同时验证
  // HOST_BRIDGE_JS 的 crypto.getRandomValues 垫片 + randomHex 绑定
  // （crypto-js 4.x 无原生随机源时口令模式抛错）
  const bundled = JSON.parse(await evalJson(ctx, `
    const CryptoJS = require("crypto-js");
    const dayjs = require("dayjs");
    const bigInt = require("big-integer");
    const enc = CryptoJS.AES.encrypt("hello", "虚构口令").toString();
    return {
      md5: CryptoJS.MD5("abc").toString(),
      aesRoundtrip: CryptoJS.AES.decrypt(enc, "虚构口令")
        .toString(CryptoJS.enc.Utf8),
      date: dayjs("2026-12-16").add(1, "day").format("YYYY-MM-DD"),
      pow: bigInt(2).pow(64).toString(),
    };`));
  check("打包原库 crypto-js/dayjs/big-integer 经登记 require 可用",
    bundled.md5 === "900150983cd24fb0d6963f7d28e17f72" &&
    bundled.date === "2026-12-17" &&
    bundled.pow === "18446744073709551616");
  check("crypto.getRandomValues 垫片支撑 AES 口令模式往返",
    bundled.aesRoundtrip === "hello");
}

// LX 链
{
  const ctx = makeContext();
  await preload(ctx);
  await evalJson(ctx, LX_BOOTSTRAP);
  const plugin = `
    const { EVENT_NAMES, on, send, request, utils } = globalThis.lx;
    on(EVENT_NAMES.request, async ({ source, action, info }) => {
      if (action === "musicUrl") return "https://example.invalid/lx.mp3?type=" + info.type;
      if (action === "lyric") return { lyric: "[00:01.00]山海", lxlyric: "[00:01.00]<0,500>山<500,500>海" };
      throw new Error("unsupported");
    });
    send(EVENT_NAMES.inited, { sources: {
      wy: { name: "虚构", type: "music", actions: ["musicUrl"], qualitys: ["128k", "320k"] },
      local: { name: "本地", type: "music", actions: ["lyric"], qualitys: [] },
    }});
    globalThis.__md5 = utils.crypto.md5("abc");`;
  await evalJson(ctx, `(function () {\n${plugin}\n})(); return null;`);
  const inited = JSON.parse(await evalJson(ctx, `
    for (let i = 0; i < 50 && !globalThis.__mfLxInited; i++) {
      await globalThis.__musicFusionHost.delay(100);
    }
    return globalThis.__mfLxInited || null;`));
  check("LX inited 捕获与源声明", Object.keys(inited.sources).join(",") === "wy,local");
  const url = JSON.parse(await evalJson(ctx,
    `return await globalThis.__mfLxHandler(${JSON.stringify({
      source: "wy", action: "musicUrl",
      info: { type: "320k", musicInfo: { songmid: "x1" } } })});`));
  check("LX musicUrl 派发", url === "https://example.invalid/lx.mp3?type=320k");
  const md5 = JSON.parse(await evalJson(ctx, `return globalThis.__md5;`));
  check("LX utils.crypto.md5 宿主桥接", md5 === createHash("md5").update("abc").digest("hex"));
  const timer = JSON.parse(await evalJson(ctx, `
    return await new Promise((resolve) => setTimeout(() => resolve("fired"), 10));`));
  check("setTimeout 垫片", timer === "fired");
}

// evalJson 回调回传回归（真机导入失败根因）
{
  const ctx = makeContext();
  await preload(ctx);
  // 旧路径复现：evaluate 返回 "Promise" 字符串，JSONObject/JSON.parse 必挂
  assert.throws(() => JSON.parse("Promise"));
  check("旧路径 Promise 字符串不可解析（复现导入失败）", true);
  const sync = JSON.parse(await evalJson(ctx, `return { platform: "同步源" };`));
  check("evalJson 同步导出经回调回传", sync.platform === "同步源");
  const asyncRes = JSON.parse(await evalJson(ctx,
    `return await Promise.resolve({ platform: "异步源" });`));
  check("evalJson 异步导出经回调回传", asyncRes.platform === "异步源");
  let errMsg = "";
  try {
    await evalJson(ctx, `throw new Error("插件炸了");`);
  } catch (e) { errMsg = e.message; }
  check("evalJson JS 异常经回调传播", errMsg.includes("插件炸了"));
  const undef = await evalJson(ctx, `return undefined;`);
  check("evalJson undefined 回传 null", undef === "null");
}

console.log(`\n${passed} checks passed`);
