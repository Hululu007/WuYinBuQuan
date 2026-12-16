#!/usr/bin/env node
/** 转码缓存 LRU 清理验证：node tools/cache-lru-verify.mjs */
import assert from "node:assert";
import { mkdtempSync, mkdirSync, writeFileSync, existsSync, utimesSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { pruneTranscodeCache, transcodeCacheMaxBytes } from "../server/src/transcode.ts";

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };
const dir = mkdtempSync(join(tmpdir(), "mf-lru-"));
const now = Date.now();
function cacheFile(hex, size, ageMs) {
  const p = join(dir, `${hex.repeat(32).slice(0, 32)}.mp3`);
  writeFileSync(p, Buffer.alloc(size, 1));
  const t = new Date(now - ageMs);
  utimesSync(p, t, t);
  return p;
}
const old1 = cacheFile("a", 1000, 3000);
const old2 = cacheFile("b", 1000, 2000);
const fresh = cacheFile("c", 1000, 1000);
const other = join(dir, "keep.txt"); writeFileSync(other, "x".repeat(5000));
const tmpNew = join(dir, ".tmp-new.part"); writeFileSync(tmpNew, Buffer.alloc(100));
const tmpOld = join(dir, ".tmp-old.part"); writeFileSync(tmpOld, Buffer.alloc(100));
const old = new Date(now - 2 * 3600e3); utimesSync(tmpOld, old, old);

check("超限按 atime 最旧优先淘汰到上限内", () => {
  const r = pruneTranscodeCache(dir, 1500, now);
  assert.equal(r.scanned, 3); assert.equal(r.totalBytes, 1000);
  assert.equal(existsSync(old1), false); assert.equal(existsSync(old2), false);
  assert.equal(existsSync(fresh), true);
});
check("非缓存文件与新临时文件不动，过期临时文件清理", () => {
  assert.equal(existsSync(other), true);
  assert.equal(existsSync(tmpNew), true);
  assert.equal(existsSync(tmpOld), false);
});
check("上限内不删 / 0=不限 / 目录不存在不抛错", () => {
  assert.equal(pruneTranscodeCache(dir, 1500, now).removed, 0);
  assert.equal(pruneTranscodeCache(dir, 0, now).removed, 0);
  assert.equal(pruneTranscodeCache(join(dir, "nope"), 1, now).scanned, 0);
});
check("env 上限解析", () => {
  process.env.TRANSCODE_CACHE_MAX_MB = "2";
  assert.equal(transcodeCacheMaxBytes(), 2 * 1024 * 1024);
  process.env.TRANSCODE_CACHE_MAX_MB = "0";
  assert.equal(transcodeCacheMaxBytes(), 0);
  delete process.env.TRANSCODE_CACHE_MAX_MB;
  assert.equal(transcodeCacheMaxBytes(), 1024 * 1024 * 1024);
});
rmSync(dir, { recursive: true, force: true });
console.log(`cache-lru-verify: ${passed} checks passed`);
