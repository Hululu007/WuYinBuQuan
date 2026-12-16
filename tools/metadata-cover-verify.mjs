#!/usr/bin/env node
/**
 * music-metadata 接入准备验证：封面二进制落盘 + 无依赖回落。
 * 运行：node tools/metadata-cover-verify.mjs
 * 覆盖：
 * - persistCoverArt：jpeg/png 落盘 .covers、字节一致、相对路径回填形状
 * - persistCoverArt 拒绝：无数据/未知 mime/超 5MB 上限返回 null 不落盘
 * - extractTags 虚构音频（无内嵌标签、music-metadata 未装）回落 filename
 * - 服务端：虚构 mp3 扫描入库后 coverUrl 为空、/api/cover 404、
 *   enrich 异步补全不阻断扫描与启动（无依赖时无操作）
 * 真实内嵌标签提取需部署方 npm i music-metadata 后用真实音频回归，
 * 本脚本不装依赖（零依赖现状）。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import {
  existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  COVER_MAX_BYTES, extractTags, persistCoverArt,
} from "../server/src/metadata.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");
let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

const tmp = mkdtempSync(join(tmpdir(), "mf-cover-"));
try {
  const musicDir = join(tmp, "music");
  mkdirSync(musicDir, { recursive: true });

  // 最小 JPEG 头字节（虚构封面数据，只验落盘不验解码）
  const jpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3, 0xff, 0xd9]);
  check("persist: jpeg 落盘 .covers 且字节一致", () => {
    const rel = persistCoverArt(
      { mime: "image/jpeg", sizeBytes: jpeg.length, data: jpeg },
      musicDir, "rec_abc123");
    assert.equal(rel, join(".covers", "rec_abc123.jpg"));
    assert.deepEqual(readFileSync(join(musicDir, rel)), Buffer.from(jpeg));
  });
  check("persist: png 扩展名 + id 特殊字符清理", () => {
    const rel = persistCoverArt(
      { mime: "image/png", sizeBytes: 4, data: new Uint8Array([137, 80, 78, 71]) },
      musicDir, "rec/a b");
    assert.equal(rel, join(".covers", "rec_a_b.png"));
    assert.ok(existsSync(join(musicDir, rel)));
  });
  check("persist: 无数据/未知 mime/超上限返回 null", () => {
    assert.equal(persistCoverArt(null, musicDir, "rec_x"), null);
    assert.equal(persistCoverArt(
      { mime: "image/jpeg", sizeBytes: 0 }, musicDir, "rec_x"), null);
    assert.equal(persistCoverArt(
      { mime: "image/tiff", sizeBytes: 4, data: new Uint8Array(4) },
      musicDir, "rec_x"), null);
    assert.equal(persistCoverArt(
      { mime: "image/jpeg", sizeBytes: COVER_MAX_BYTES + 1,
        data: new Uint8Array(COVER_MAX_BYTES + 1) },
      musicDir, "rec_big"), null);
    assert.ok(!existsSync(join(musicDir, ".covers", "rec_big.jpg")));
  });

  // 虚构音频：无内嵌标签，extractTags 回落文件名
  const fakeMp3 = join(musicDir, "林小满 - 山海.mp3");
  writeFileSync(fakeMp3, Buffer.from("not-a-real-mp3"));
  const tags = await extractTags(fakeMp3, "林小满 - 山海.mp3");
  check("extractTags: 虚构音频回落 filename、无封面", () => {
    assert.equal(tags.origin, "filename");
    assert.equal(tags.title, "山海");
    assert.equal(tags.cover, null);
  });

  // 服务端：扫描 + enrich 异步无操作 + cover 404
  const dataDir = join(tmp, "data");
  const child = spawn(process.execPath, [serverEntry], {
    env: { ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir },
    stdio: ["ignore", "pipe", "pipe"],
  });
  let out = "";
  const port = await new Promise((resolvePromise, reject) => {
    const timer = setTimeout(() => reject(new Error("server start timeout: " + out)), 15000);
    child.stdout.on("data", (d) => {
      out += d;
      const m = /listening on :(\d+)/.exec(out);
      if (m) { clearTimeout(timer); resolvePromise(Number(m[1])); }
    });
    child.stderr.on("data", (d) => { out += d; });
    child.on("exit", (code) => {
      clearTimeout(timer);
      reject(new Error(`server exited ${code}: ${out}`));
    });
  });
  try {
    const base = `http://127.0.0.1:${port}`;
    const lib = await (await fetch(`${base}/api/library`)).json();
    check("server: 虚构音频扫描入库、coverUrl 为空", () => {
      assert.equal(lib.recordings.length, 1);
      assert.equal(lib.recordings[0].title, "山海");
      assert.equal(lib.recordings[0].coverUrl, null);
    });
    const recId = lib.recordings[0].id;
    const coverRes = await fetch(`${base}/api/cover/${recId}`);
    check("server: 无封面 /api/cover 404", () => {
      assert.equal(coverRes.status, 404);
    });
    // 手动把落盘封面回填形状验证：.covers 相对路径可被 serveCover 直出
    // （经 persistCoverArt 以真实 recId 落盘后，仍需 cover_url 回填才可达；
    // 此处只验文件在 MUSIC_DIR 内且扫描不把 .covers 当曲库目录）
    persistCoverArt(
      { mime: "image/jpeg", sizeBytes: jpeg.length, data: jpeg },
      musicDir, recId);
    const scan = await (await fetch(`${base}/api/scan`, { method: "POST" })).json();
    check("server: 复扫不扫 .covers、曲目不重复", () => {
      assert.equal(scan.totalRecordings, 1);
      assert.equal(scan.scanned, 1);
    });
  } finally {
    child.kill();
  }
  console.log(`\nmetadata-cover-verify: ${passed} checks passed`);
} finally {
  rmSync(tmp, { recursive: true, force: true });
}
