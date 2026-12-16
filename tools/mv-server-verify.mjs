#!/usr/bin/env node
/**
 * 二期 MV 服务端骨架验证（虚构音频+视频文件，临时目录，随机端口）。
 * 运行：node tools/mv-server-verify.mjs
 * 覆盖：扫描视频入 kind='mv'（同目录同 basename 音频挂同一 Recording、
 *       无同名音频独立建 Recording、六种扩展名、scan 的 mv* 计数且
 *       原字段只计音频）/ ISRC 归属不被 MV 扫描改写 / MV 先到音频后加
 *       自愈合并（占位墓碑）/ GET /api/mv 列表+q 搜索+limit /
 *       GET /api/mv/:recordingId（无 MV 空数组、不存在/墓碑 404）/
 *       GET|HEAD /api/mv/stream/:sourceId（content-type、Range 逐字节、
 *       后缀/开放范围、416、kind 不符 404）/ locator 穿越拒绝 /
 *       删文件复扫 unavailable 且流 404、恢复后 available /
 *       鉴权与 library/stream 一致（设密码后只读放行、scan 仍需 admin）。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, unlinkSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { DatabaseSync } from "node:sqlite";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};

const root = mkdtempSync(join(tmpdir(), "music-fusion-mv-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(join(musicDir, "现场"), { recursive: true });
mkdirSync(join(musicDir, "格式"), { recursive: true });

// 确定性虚构字节，可逐字节比对
const makeBytes = (n, seed) => {
  const buf = Buffer.alloc(n);
  for (let i = 0; i < n; i++) buf[i] = (i * 7 + seed) % 251;
  return buf;
};
const mp3Bytes = makeBytes(8000, 3);
const mp4Bytes = makeBytes(20000, 11);
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), mp3Bytes);
writeFileSync(join(musicDir, "林小满 - 山海.mp4"), mp4Bytes);
writeFileSync(join(musicDir, "林小满 - 山海.mkv"), makeBytes(5000, 12));
writeFileSync(join(musicDir, "现场", "苏青 - 远方.mov"), makeBytes(6000, 13));
writeFileSync(join(musicDir, "赵野 - 迟到.mp4"), makeBytes(7000, 14));
writeFileSync(join(musicDir, "墓碑歌手 - 墓碑歌.mp4"), makeBytes(4000, 15));
writeFileSync(join(musicDir, "格式", "测试歌手 - 格式歌.webm"), makeBytes(3000, 16));
writeFileSync(join(musicDir, "格式", "测试歌手 - 格式歌.m4v"), makeBytes(3000, 17));
writeFileSync(join(musicDir, "格式", "测试歌手 - 格式歌.ts"), makeBytes(3000, 18));
writeFileSync(join(musicDir, "无画面.ogg"), Buffer.from("OggS-fake-audio-bytes"));
writeFileSync(join(musicDir, "说明.txt"), "not media, must be ignored");
writeFileSync(join(musicDir, "预告.avi"), makeBytes(1000, 19)); // avi 不在 MV 扩展名集
// 初始：音频 2、视频 8、Recording 6（山海/无画面/远方/迟到占位/墓碑歌/格式歌）

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(process.execPath, [serverEntry], {
      env: {
        ...process.env,
        PORT: "0",
        DATA_DIR: dataDir,
        MUSIC_DIR: musicDir,
        ...extraEnv,
      },
      stdio: ["ignore", "pipe", "pipe"],
    });
    let stdout = "";
    let stderr = "";
    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`server start timeout\nstdout: ${stdout}\nstderr: ${stderr}`));
    }, 15000);
    child.stdout.on("data", (chunk) => {
      stdout += chunk;
      const match = /listening on :(\d+)/.exec(stdout);
      if (match) {
        clearTimeout(timer);
        resolvePromise({ child, base: `http://127.0.0.1:${match[1]}` });
      }
    });
    child.stderr.on("data", (chunk) => {
      stderr += chunk;
    });
    child.on("exit", (code) => {
      clearTimeout(timer);
      reject(new Error(`server exited early code=${code}\nstdout: ${stdout}\nstderr: ${stderr}`));
    });
  });
}

async function stopServer(child) {
  if (child.exitCode !== null) return;
  child.kill("SIGTERM");
  await Promise.race([
    new Promise((r) => child.on("exit", r)),
    new Promise((r) => setTimeout(r, 3000)).then(() => child.kill("SIGKILL")),
  ]);
}

const scan = async (base, headers = {}) =>
  (await fetch(`${base}/api/scan`, { method: "POST", headers })).json();

let server;
try {
  server = await startServer();
  const { base } = server;

  const health = await (await fetch(`${base}/health`)).json();
  check("启动自动扫描：6 首 Recording（独立 MV 建首、txt/avi 忽略）", () => {
    assert.equal(health.ok, true);
    assert.equal(health.trackCount, 6);
  });

  const rescan = await scan(base);
  check("POST /api/scan：原字段只计音频，mv* 字段计视频（向后兼容）", () => {
    assert.equal(rescan.ok, true);
    assert.equal(rescan.scanned, 2);
    assert.equal(rescan.added, 0);
    assert.equal(rescan.updated, 2);
    assert.equal(rescan.markedUnavailable, 0);
    assert.equal(rescan.totalRecordings, 6);
    assert.equal(rescan.mvScanned, 8);
    assert.equal(rescan.mvAdded, 0);
    assert.equal(rescan.mvUpdated, 8);
    assert.equal(rescan.mvMarkedUnavailable, 0);
  });

  const library = await (await fetch(`${base}/api/library`)).json();
  const byTitle = new Map(library.recordings.map((r) => [r.title, r]));
  check("同名音频+视频挂同一 Recording；独立 MV 自建 Recording 并解析文件名", () => {
    const shanhai = byTitle.get("山海");
    assert.ok(shanhai);
    assert.deepEqual(
      shanhai.sources.map((s) => `${s.kind}:${s.format}`).sort(),
      ["mv:mkv", "mv:mp4", "nas_file:mp3"],
    );
    assert.ok(shanhai.sources.every((s) => s.recordingId === shanhai.id));
    const yuanfang = byTitle.get("远方");
    assert.ok(yuanfang);
    assert.deepEqual(yuanfang.artists, ["苏青"]);
    assert.equal(yuanfang.album, "现场");
    assert.equal(yuanfang.sources.length, 1);
    assert.equal(yuanfang.sources[0].kind, "mv");
    assert.equal(yuanfang.sources[0].locator, join("现场", "苏青 - 远方.mov"));
    const geshi = byTitle.get("格式歌");
    assert.deepEqual(
      geshi.sources.map((s) => s.format).sort(),
      ["m4v", "ts", "webm"],
    );
    const noMv = byTitle.get("无画面");
    assert.deepEqual(noMv.sources.map((s) => s.kind), ["nas_file"]);
  });
  const shanhaiId = byTitle.get("山海").id;
  const yuanfangId = byTitle.get("远方").id;
  const chidaoPlaceholderId = byTitle.get("迟到").id;
  const mubeiId = byTitle.get("墓碑歌").id;
  const noMvId = byTitle.get("无画面").id;

  const mvList = await (await fetch(`${base}/api/mv`)).json();
  const mvByTitle = new Map(mvList.recordings.map((r) => [r.title, r]));
  check("GET /api/mv：只列有 MV 的 Recording，含 mvSources/streamUrl/音频标记", () => {
    assert.equal(mvList.ok, true);
    assert.equal(mvList.total, 5);
    assert.equal(mvList.recordings.length, 5);
    assert.ok(!mvByTitle.has("无画面"));
    const shanhai = mvByTitle.get("山海");
    assert.equal(shanhai.id, shanhaiId);
    assert.equal(shanhai.mvSources.length, 2);
    assert.equal(shanhai.hasAvailableNasAudio, true);
    for (const s of shanhai.mvSources) {
      assert.equal(s.kind, "mv");
      assert.equal(s.streamUrl, `/api/mv/stream/${s.id}`);
      assert.equal(s.availability, "available");
    }
    assert.equal(mvByTitle.get("远方").hasAvailableNasAudio, false);
  });

  const qArtist = await (
    await fetch(`${base}/api/mv?q=${encodeURIComponent("苏青")}`)
  ).json();
  const qTitle = await (await fetch(`${base}/api/mv?q=${encodeURIComponent("山")}`)).json();
  const qNone = await (await fetch(`${base}/api/mv?q=${encodeURIComponent("不存在")}`)).json();
  const limited = await (await fetch(`${base}/api/mv?limit=1`)).json();
  check("GET /api/mv?q= 按歌名/歌手搜索，limit 截断但 total 为全量", () => {
    assert.equal(qArtist.total, 1);
    assert.equal(qArtist.recordings[0].title, "远方");
    assert.equal(qTitle.total, 1);
    assert.equal(qTitle.recordings[0].title, "山海");
    assert.equal(qNone.total, 0);
    assert.deepEqual(qNone.recordings, []);
    assert.equal(limited.total, 5);
    assert.equal(limited.recordings.length, 1);
  });

  const detail = await (await fetch(`${base}/api/mv/${shanhaiId}`)).json();
  const detailEmptyRes = await fetch(`${base}/api/mv/${noMvId}`);
  const detailEmpty = await detailEmptyRes.json();
  const detail404 = await fetch(`${base}/api/mv/rec_does_not_exist`);
  check("GET /api/mv/:recordingId：单曲来源 / 无 MV 空数组 200 / 不存在 404", () => {
    assert.equal(detail.ok, true);
    assert.equal(detail.recording.id, shanhaiId);
    assert.equal(detail.recording.mvSources.length, 2);
    assert.equal(detailEmptyRes.status, 200);
    assert.deepEqual(detailEmpty.recording.mvSources, []);
    assert.equal(detail404.status, 404);
  });

  const mp4Source = mvByTitle.get("山海").mvSources.find((s) => s.format === "mp4");
  const mkvSource = mvByTitle.get("山海").mvSources.find((s) => s.format === "mkv");
  const movSource = mvByTitle.get("远方").mvSources[0];
  const geshiSources = mvByTitle.get("格式歌").mvSources;

  const fullRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`);
  const fullBytes = Buffer.from(await fullRes.arrayBuffer());
  check("GET /api/mv/stream/:sourceId 全量 200 + video/mp4 + 逐字节一致", () => {
    assert.equal(fullRes.status, 200);
    assert.equal(fullRes.headers.get("content-type"), "video/mp4");
    assert.equal(fullRes.headers.get("accept-ranges"), "bytes");
    assert.equal(fullRes.headers.get("content-length"), "20000");
    assert.ok(fullBytes.equals(mp4Bytes));
  });

  const ctypes = {};
  for (const s of [mkvSource, movSource, ...geshiSources]) {
    const r = await fetch(`${base}/api/mv/stream/${s.id}`, { method: "HEAD" });
    ctypes[s.format] = r.headers.get("content-type");
    assert.equal(r.status, 200);
  }
  check("mkv/mov/webm/m4v/ts 的 content-type", () => {
    assert.deepEqual(ctypes, {
      mkv: "video/x-matroska",
      mov: "video/quicktime",
      webm: "video/webm",
      m4v: "video/x-m4v",
      ts: "video/mp2t",
    });
  });

  const rangeRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=100-199" },
  });
  const rangeBytes = Buffer.from(await rangeRes.arrayBuffer());
  const suffixRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=-50" },
  });
  const suffixBytes = Buffer.from(await suffixRes.arrayBuffer());
  const openRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=19990-" },
  });
  const openBytes = Buffer.from(await openRes.arrayBuffer());
  check("Range 闭区间/后缀/开放式 → 206 + Content-Range + 逐字节一致", () => {
    assert.equal(rangeRes.status, 206);
    assert.equal(rangeRes.headers.get("content-range"), "bytes 100-199/20000");
    assert.equal(rangeRes.headers.get("content-length"), "100");
    assert.ok(rangeBytes.equals(mp4Bytes.subarray(100, 200)));
    assert.equal(suffixRes.status, 206);
    assert.equal(suffixRes.headers.get("content-range"), "bytes 19950-19999/20000");
    assert.ok(suffixBytes.equals(mp4Bytes.subarray(19950)));
    assert.equal(openRes.status, 206);
    assert.equal(openRes.headers.get("content-range"), "bytes 19990-19999/20000");
    assert.ok(openBytes.equals(mp4Bytes.subarray(19990)));
  });

  const headRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, { method: "HEAD" });
  const headBody = await headRes.text();
  const headRangeRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    method: "HEAD",
    headers: { range: "bytes=0-99" },
  });
  const badRangeRes = await fetch(`${base}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=99999-" },
  });
  const missingSource = await fetch(`${base}/api/mv/stream/src_does_not_exist`);
  const audioSourceId = byTitle.get("山海").sources.find((s) => s.kind === "nas_file").id;
  const wrongKind = await fetch(`${base}/api/mv/stream/${audioSourceId}`);
  check("HEAD 无体 / HEAD+Range 206 / 越界 416 / 不存在与 kind 不符 404", () => {
    assert.equal(headRes.status, 200);
    assert.equal(headRes.headers.get("content-length"), "20000");
    assert.equal(headBody, "");
    assert.equal(headRangeRes.status, 206);
    assert.equal(headRangeRes.headers.get("content-range"), "bytes 0-99/20000");
    assert.equal(badRangeRes.status, 416);
    assert.equal(badRangeRes.headers.get("content-range"), "bytes */20000");
    assert.equal(missingSource.status, 404);
    assert.equal(wrongKind.status, 404);
  });

  // MV 先到、音频后加：自愈合并到音频 Recording，占位墓碑
  writeFileSync(join(musicDir, "赵野 - 迟到.mp3"), makeBytes(8000, 20));
  const healScan = await scan(base);
  const mvAfterHeal = await (await fetch(`${base}/api/mv`)).json();
  const chidao = mvAfterHeal.recordings.find((r) => r.title === "迟到");
  const libraryAfterHeal = await (await fetch(`${base}/api/library`)).json();
  const chidaoAll = libraryAfterHeal.recordings.filter((r) => r.title === "迟到");
  const placeholderDetail = await fetch(`${base}/api/mv/${chidaoPlaceholderId}`);
  check("同名音频后加：MV 迁到音频 Recording、占位墓碑不进列表、总数不变", () => {
    assert.equal(healScan.added, 1);
    assert.equal(healScan.mvScanned, 8);
    assert.equal(healScan.totalRecordings, 6);
    assert.ok(chidao);
    assert.notEqual(chidao.id, chidaoPlaceholderId);
    assert.equal(chidao.hasAvailableNasAudio, true);
    assert.equal(chidaoAll.length, 1);
    assert.deepEqual(
      chidaoAll[0].sources.map((s) => s.kind).sort(),
      ["mv", "nas_file"],
    );
    assert.equal(placeholderDetail.status, 404);
  });

  // ISRC 归属：下载入库已把音频挂到既有 Recording，MV 随音频归属，不新建
  writeFileSync(join(musicDir, "ISRC歌手 - ISRC歌.mp3"), makeBytes(8000, 21));
  writeFileSync(join(musicDir, "ISRC歌手 - ISRC歌.mp4"), makeBytes(9000, 22));
  {
    const db = new DatabaseSync(join(dataDir, "library.db"));
    const ts = new Date().toISOString();
    db.prepare(
      `INSERT INTO recordings (id, title, artists_json, isrc, created_at, updated_at)
       VALUES ('rec_isrc_test', 'ISRC歌', '["ISRC歌手"]', 'TESTISRC0001', ?, ?)`,
    ).run(ts, ts);
    db.prepare(
      `INSERT INTO sources (id, recording_id, kind, locator, format, availability, created_at, updated_at)
       VALUES ('src_isrc_test', 'rec_isrc_test', 'nas_file', 'ISRC歌手 - ISRC歌.mp3', 'mp3', 'available', ?, ?)`,
    ).run(ts, ts);
    db.close();
  }
  const isrcScan = await scan(base);
  const isrcDetail = await (await fetch(`${base}/api/mv/rec_isrc_test`)).json();
  check("ISRC 归属：新 MV 挂音频的既有 Recording（mvAdded=1，不另建首）", () => {
    assert.equal(isrcScan.mvAdded, 1);
    assert.equal(isrcScan.totalRecordings, 7);
    assert.equal(isrcDetail.recording.id, "rec_isrc_test");
    assert.equal(isrcDetail.recording.isrc, "TESTISRC0001");
    assert.equal(isrcDetail.recording.mvSources.length, 1);
    assert.equal(isrcDetail.recording.mvSources[0].locator, "ISRC歌手 - ISRC歌.mp4");
    assert.equal(isrcDetail.recording.hasAvailableNasAudio, true);
  });

  // 删视频文件复扫 unavailable，恢复后 available
  unlinkSync(join(musicDir, "现场", "苏青 - 远方.mov"));
  const goneScan = await scan(base);
  const mvGone = await (await fetch(`${base}/api/mv/${yuanfangId}`)).json();
  const goneStream = await fetch(`${base}/api/mv/stream/${movSource.id}`);
  check("视频消失复扫标 unavailable（mvMarkedUnavailable=1）且流 404、列表仍可见", () => {
    assert.equal(goneScan.mvScanned, 8);
    assert.equal(goneScan.mvMarkedUnavailable, 1);
    assert.equal(goneScan.markedUnavailable, 0);
    assert.equal(mvGone.recording.mvSources[0].availability, "unavailable");
    assert.equal(goneStream.status, 404);
  });
  writeFileSync(join(musicDir, "现场", "苏青 - 远方.mov"), makeBytes(6000, 13));
  const backScan = await scan(base);
  const mvBack = await (await fetch(`${base}/api/mv/${yuanfangId}`)).json();
  const backStream = await fetch(`${base}/api/mv/stream/${movSource.id}`, {
    headers: { range: "bytes=0-9" },
  });
  check("视频恢复复扫回 available 且流恢复 206", () => {
    assert.equal(backScan.mvMarkedUnavailable, 0);
    assert.equal(mvBack.recording.mvSources[0].availability, "available");
    assert.equal(backStream.status, 206);
  });

  // 墓碑：Recording deleted=1 后复扫不复活，MV 列表/单曲不出现
  {
    const db = new DatabaseSync(join(dataDir, "library.db"));
    db.prepare("UPDATE recordings SET deleted = 1 WHERE id = ?").run(mubeiId);
    db.close();
  }
  const tombScan = await scan(base);
  const mvTomb = await (await fetch(`${base}/api/mv`)).json();
  const tombDetail = await fetch(`${base}/api/mv/${mubeiId}`);
  check("墓碑 Recording 复扫不复活，MV 列表排除且单曲 404", () => {
    assert.equal(tombScan.totalRecordings, 6);
    assert.ok(!mvTomb.recordings.some((r) => r.id === mubeiId));
    assert.equal(tombDetail.status, 404);
  });

  // 目录穿越：库中 mv locator 指向 MUSIC_DIR 之外必须拒绝
  writeFileSync(join(root, "secret.mp4"), mp4Bytes);
  {
    const db = new DatabaseSync(join(dataDir, "library.db"));
    const ts = new Date().toISOString();
    db.prepare(
      "INSERT INTO recordings (id, title, artists_json, created_at, updated_at) VALUES ('rec_evil_mv', 'evil', '[]', ?, ?)",
    ).run(ts, ts);
    db.prepare(
      `INSERT INTO sources (id, recording_id, kind, locator, format, availability, created_at, updated_at)
       VALUES ('src_evil_mv', 'rec_evil_mv', 'mv', '../secret.mp4', 'mp4', 'available', ?, ?)`,
    ).run(ts, ts);
    db.close();
  }
  const evilRes = await fetch(`${base}/api/mv/stream/src_evil_mv`);
  check("mv locator 目录穿越（../secret.mp4）→ 404 不泄露文件", () => {
    assert.equal(evilRes.status, 404);
  });

  await stopServer(server.child);
  server = undefined;

  // 鉴权口径：设密码后 mv/library/stream 只读放行，scan 仍需 admin
  server = await startServer({ SUBSONIC_USER: "alice", SUBSONIC_PASSWORD: "s3cret" });
  const authBase = server.base;
  const mvNoToken = await fetch(`${authBase}/api/mv`);
  const mvStreamNoToken = await fetch(`${authBase}/api/mv/stream/${mp4Source.id}`, {
    headers: { range: "bytes=0-9" },
  });
  const libraryNoToken = await fetch(`${authBase}/api/library`);
  const scanNoToken = await fetch(`${authBase}/api/scan`, { method: "POST" });
  check("设密码后 /api/mv 与 mv 流只读放行（同 library/stream），scan 401", () => {
    assert.equal(mvNoToken.status, 200);
    assert.equal(mvStreamNoToken.status, 206);
    assert.equal(libraryNoToken.status, 200);
    assert.equal(scanNoToken.status, 401);
  });
  const login = await (
    await fetch(`${authBase}/api/auth/login`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "alice", password: "s3cret" }),
    })
  ).json();
  const authScanRes = await fetch(`${authBase}/api/scan`, {
    method: "POST",
    headers: { authorization: `Bearer ${login.token}` },
  });
  const authScan = await authScanRes.json();
  check("admin token 可 scan 且返回 mv* 计数", () => {
    assert.equal(authScanRes.status, 200);
    assert.equal(authScan.ok, true);
    assert.equal(typeof authScan.mvScanned, "number");
    assert.ok(authScan.mvScanned >= 8);
  });

  await stopServer(server.child);
  server = undefined;

  console.log(`\nmv-server-verify: ${passed} checks passed`);
} finally {
  if (server) await stopServer(server.child);
  rmSync(root, { recursive: true, force: true });
}
