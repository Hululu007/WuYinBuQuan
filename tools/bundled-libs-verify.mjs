#!/usr/bin/env node
/**
 * 打包原库 Node 回归验证：crypto-js / dayjs / big-integer 三个 vendor
 * 原库（assets/shims/bundled/，版本/许可证见 THIRD_PARTY_NOTICES）
 * 经宿主相同顺序预加载后，插件 require 三者并断言已知向量。
 * 预加载顺序与 Android 宿主 QuickJsPluginEngine.preloadShims 一致：
 * qs -> he -> cheerio -> axios -> bundled-libs -> 三库源码
 * registerBundledSource 登记（只登记不求值）-> require -> 插件脚本。
 * 向量期望值由 Node crypto / 原生 BigInt 独立算出后写死于此，
 * 不是拿原库自己的输出当期望。
 * 运行：node tools/bundled-libs-verify.mjs
 */
import vm from "node:vm";
import fs from "node:fs";
import assert from "node:assert";
import path from "node:path";
import crypto from "node:crypto";
import { fileURLToPath } from "node:url";

const shimsDir = path.join(path.dirname(fileURLToPath(import.meta.url)),
  "../android/app/src/main/assets/shims");
const bundledDir = path.join(shimsDir, "bundled");

/* vendor 文件与 THIRD_PARTY_NOTICES 一致性：sha256 必须登记在册，
   防原库被误改而 notices 未同步（升级时两者一起更新） */
const BUNDLED = [
  ["crypto-js", "crypto-js.js"],
  ["dayjs", "dayjs.min.js"],
  ["big-integer", "BigInteger.min.js"],
];
const notices = fs.readFileSync(path.join(bundledDir, "THIRD_PARTY_NOTICES"), "utf8");
for (const [name, file] of BUNDLED) {
  const bytes = fs.readFileSync(path.join(bundledDir, file));
  assert.ok(bytes.length > 0, file + " 非空");
  const sha256 = crypto.createHash("sha256").update(bytes).digest("hex");
  assert.ok(notices.includes(sha256), file + " sha256 已登记 THIRD_PARTY_NOTICES");
  console.log(`vendor ${name}: ${file} ${bytes.length} bytes sha256=${sha256.slice(0, 16)}…`);
}
for (const token of ["crypto-js 4.2.0 (MIT)", "dayjs 1.11.13 (MIT)",
                     "big-integer 1.6.52 (Unlicense)"]) {
  assert.ok(notices.includes(token), "THIRD_PARTY_NOTICES 含 " + token);
}

/* 沙箱与宿主同序预加载（mock 宿主网络本脚本用不到，axios 预加载只需对象在场） */
const sandbox = { console, setTimeout, clearTimeout, URLSearchParams, TextEncoder, atob, btoa };
sandbox.globalThis = sandbox;
/* 宿主 HOST_BRIDGE_JS 补 globalThis.crypto.getRandomValues 子集
   （SecureRandom 同步绑定 randomHex）：crypto-js 4.x 无原生随机源时
   AES 口令模式抛错。此处以 Node randomFillSync 等价模拟；
   HOST_BRIDGE_JS 原文的覆盖在 tools/quickjs-bridge-verify.mjs。 */
sandbox.crypto = { getRandomValues: (arr) => crypto.randomFillSync(arr) };
sandbox.__musicFusionHost = {
  network: async () => { throw new Error("bundled-libs-verify 不应发网络请求"); },
};
vm.createContext(sandbox);
const t0 = Date.now();
for (const f of ["qs.js", "he.js", "cheerio.js", "axios.js", "bundled-libs.js"]) {
  vm.runInContext(fs.readFileSync(path.join(shimsDir, f), "utf8"), sandbox, { filename: f });
}
for (const [name, file] of BUNDLED) {
  sandbox.__mfBundled.registerBundledSource(
    name, fs.readFileSync(path.join(bundledDir, file), "utf8"));
}
vm.runInContext(fs.readFileSync(path.join(shimsDir, "require.js"), "utf8"),
  sandbox, { filename: "require.js" });
console.log(`预加载+登记完成 ${Date.now() - t0}ms（登记只存源码字符串，未求值原库）`);
for (const [name] of BUNDLED) {
  assert.equal(sandbox.__mfBundled.isBundled(name), true, name + " 已登记");
}

/* 虚构 MusicFree 风格插件：顶层 require 三库（首次 require 触发原库求值） */
const t1 = Date.now();
sandbox.module = { exports: {} };
sandbox.exports = sandbox.module.exports;
vm.runInContext(`
const CryptoJS = require('crypto-js');
const dayjs = require('dayjs');
const bigInt = require('big-integer');
module.exports = {
  platform: '虚构打包库源', version: '1.0.0',
  md5: (s) => CryptoJS.MD5(s).toString(),
  sha256: (s) => CryptoJS.SHA256(s).toString(),
  hmacSha256: (msg, key) => CryptoJS.HmacSHA256(msg, key).toString(),
  aesCbcEncryptHex: (plain, keyHex, ivHex) => CryptoJS.AES.encrypt(
    plain,
    CryptoJS.enc.Hex.parse(keyHex),
    { iv: CryptoJS.enc.Hex.parse(ivHex) },
  ).ciphertext.toString(CryptoJS.enc.Hex),
  aesCbcDecryptHex: (cipherHex, keyHex, ivHex) => CryptoJS.AES.decrypt(
    { ciphertext: CryptoJS.enc.Hex.parse(cipherHex) },
    CryptoJS.enc.Hex.parse(keyHex),
    { iv: CryptoJS.enc.Hex.parse(ivHex) },
  ).toString(CryptoJS.enc.Utf8),
  aesPassphraseRoundtrip: (plain, pass) => {
    const enc = CryptoJS.AES.encrypt(plain, pass).toString();
    const dec = CryptoJS.AES.decrypt(enc, pass).toString(CryptoJS.enc.Utf8);
    return { enc, dec };
  },
  format: (iso, fmt) => dayjs(iso).format(fmt),
  addDay: (iso, n) => dayjs(iso).add(n, 'day').format('YYYY-MM-DD'),
  addHour: (iso, n) => dayjs(iso).add(n, 'hour').format('YYYY-MM-DD HH:mm'),
  diffDay: (a, b) => dayjs(a).diff(dayjs(b), 'day'),
  multiply: (a, b) => bigInt(a).multiply(bigInt(b)).toString(),
  pow: (a, n) => bigInt(a).pow(n).toString(),
  modPow: (a, n, m) => bigInt(a).modPow(n, m).toString(),
};`, sandbox, { filename: "mock-bundled-plugin.js" });
const plugin = sandbox.module.exports;
console.log(`插件首次 require 三库（原库求值）${Date.now() - t1}ms（Node 指示值，非 QuickJS 真机）`);

/* crypto-js 已知向量 */
assert.equal(plugin.md5("abc"), "900150983cd24fb0d6963f7d28e17f72", "MD5(abc)");
assert.equal(plugin.sha256("abc"),
  "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", "SHA256(abc)");
assert.equal(plugin.hmacSha256("message", "secret"),
  "8b5f48702995c1598c573db1e21866a9b825d4a794d169d7060a03605796360b",
  "HmacSHA256(message, secret)");
const KEY = "000102030405060708090a0b0c0d0e0f";
const IV = "101112131415161718191a1b1c1d1e1f";
assert.equal(plugin.aesCbcEncryptHex("hello wuyinbuquan!", KEY, IV),
  "d8c4a9e2d8f311156e7eaebbef3a4b6cbdaa142368f44eb53d40ebd8c9062426",
  "AES-128-CBC 固定 key/iv 已知密文");
assert.equal(plugin.aesCbcDecryptHex(
  "d8c4a9e2d8f311156e7eaebbef3a4b6cbdaa142368f44eb53d40ebd8c9062426", KEY, IV),
  "hello wuyinbuquan!", "AES-128-CBC 解密往返");
const rt = plugin.aesPassphraseRoundtrip("五音不全 hello", "虚构口令");
assert.ok(rt.enc.startsWith("U2FsdGVkX1"), "AES 口令模式 OpenSSL Salted 格式");
assert.equal(rt.dec, "五音不全 hello", "AES 口令模式加解密往返");
console.log("crypto-js 向量 OK（MD5/SHA256/HmacSHA256/AES-CBC/AES 口令往返）");

/* dayjs 格式化与 add（无时区后缀按本地时间解析再格式化，墙钟值与时区无关） */
assert.equal(plugin.format("2026-12-16T10:20:30", "YYYY-MM-DD HH:mm:ss"),
  "2026-12-16 10:20:30", "dayjs format");
assert.equal(plugin.addDay("2026-12-16", 1), "2026-12-17", "dayjs add 1 day");
assert.equal(plugin.addDay("2026-01-31", 1), "2026-02-01", "dayjs add 跨月");
assert.equal(plugin.addHour("2026-12-16T23:30:00", 2), "2026-12-17 01:30",
  "dayjs add 2 hour 跨日");
assert.equal(plugin.diffDay("2026-12-20", "2026-12-16"), 4, "dayjs diff day");
console.log("dayjs 向量 OK（format/add/diff）");

/* big-integer 大数已知结果 */
assert.equal(plugin.multiply("12345678901234567890", "98765432109876543210"),
  "1219326311370217952237463801111263526900", "bigInt 大数乘法");
assert.equal(plugin.pow(2, 100), "1267650600228229401496703205376", "bigInt 2^100");
assert.equal(plugin.pow("123456789", 3), "1881676371789154860897069", "bigInt 立方");
assert.equal(plugin.modPow(4, 13, 497), "445", "bigInt modPow");
console.log("big-integer 向量 OK（乘法/幂/modPow）");

/* 缓存与全局污染：重复 require 同一对象；原库不写全局名 */
assert.equal(sandbox.require("crypto-js"), sandbox.require("crypto-js"),
  "require 缓存同一对象");
assert.equal(sandbox.CryptoJS, undefined, "crypto-js 不污染全局 CryptoJS");
assert.equal(sandbox.dayjs, undefined, "dayjs 不污染全局 dayjs");
assert.equal(sandbox.bigInt, undefined, "big-integer 不污染全局 bigInt");
console.log("缓存 + 全局不污染 OK");

console.log("ALL BUNDLED LIB CHECKS PASSED");
