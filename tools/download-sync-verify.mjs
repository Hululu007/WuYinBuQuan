#!/usr/bin/env node
/**
 * 下载入库 + 同步 API 验证（虚构数据，临时目录，随机端口，本地 mock 音频源）。
 * 运行：node tools/download-sync-verify.mjs
 * 覆盖：旧库迁移回填 / 创建任务→轮询 done→文件落盘字节一致→library/stream /
 *       headers 透传 / 复扫不重复不覆盖元数据 / 失败→retry→done / done 重试 409 /
 *       非法请求 400 / Content-Type 推断扩展名+文件名清理+无 Content-Length progress=0 /
 *       ISRC 匹配挂 source / login / sync push 歌单/收藏/历史/Recording→pull 游标增量→
 *       二次 pull 无新数据 / LWW 旧版本不覆盖 / 歌单并集 / 墓碑传播 / 未知 recording
 *       计 pendingMatches / POST /api/sync 合并往返 / 设置密码后 Bearer 认证。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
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
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const root = mkdtempSync(join(tmpdir(), "music-fusion-download-sync-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(dataDir, { recursive: true });
mkdirSync(musicDir, { recursive: true });

// ---- 旧库种子：无同步列的旧 schema + 存量数据，验证启动迁移与序号回填 ----
const legacyBytes = Buffer.from("ID3-legacy-fake-audio");
writeFileSync(join(musicDir, "旧歌手 - 旧歌.mp3"), legacyBytes);
{
  const db = new DatabaseSync(join(dataDir, "library.db"));
  db.exec(`
    CREATE TABLE recordings (id TEXT PRIMARY KEY, title TEXT NOT NULL,
      artists_json TEXT NOT NULL DEFAULT '[]', album TEXT, duration_ms INTEGER,
      isrc TEXT, fingerprint TEXT, cover_url TEXT, lyric_id TEXT,
      created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
    CREATE TABLE sources (id TEXT PRIMARY KEY, recording_id TEXT NOT NULL,
      kind TEXT NOT NULL, locator TEXT NOT NULL, plugin_id TEXT, quality TEXT,
      format TEXT, size_bytes INTEGER, availability TEXT NOT NULL DEFAULT 'unknown',
      created_at TEXT NOT NULL, updated_at TEXT NOT NULL, UNIQUE (kind, locator));
    CREATE TABLE users (id TEXT PRIMARY KEY, username TEXT NOT NULL UNIQUE,
      password_hash TEXT NOT NULL, role TEXT NOT NULL DEFAULT 'user',
      created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
    CREATE TABLE playlists (id TEXT PRIMARY KEY, name TEXT NOT NULL, owner_id TEXT NOT NULL,
      created_at TEXT NOT NULL, updated_at TEXT NOT NULL);
    CREATE TABLE playlist_items (playlist_id TEXT NOT NULL, recording_id TEXT NOT NULL,
      position INTEGER NOT NULL, added_at TEXT NOT NULL,
      PRIMARY KEY (playlist_id, recording_id));
    CREATE TABLE favorites (user_id TEXT NOT NULL, recording_id TEXT NOT NULL,
      created_at TEXT NOT NULL, PRIMARY KEY (user_id, recording_id));
  `);
  const ts = "2025-12-01T00:00:00.000Z";
  db.prepare("INSERT INTO users VALUES ('owner1','owner1','','user',?,?)").run(ts, ts);
  db.prepare(
    "INSERT INTO recordings (id,title,artists_json,album,created_at,updated_at) VALUES ('rec_legacy','旧歌',?, '旧专辑',?,?)",
  ).run(JSON.stringify(["旧歌手"]), ts, ts);
  db.prepare(
    `INSERT INTO sources (id,recording_id,kind,locator,format,size_bytes,availability,created_at,updated_at)
     VALUES ('src_legacy','rec_legacy','nas_file','旧歌手 - 旧歌.mp3','mp3',?,'available',?,?)`,
  ).run(legacyBytes.length, ts, ts);
  db.prepare("INSERT INTO playlists VALUES ('pl_legacy','旧歌单','owner1',?,?)").run(ts, ts);
  db.prepare("INSERT INTO playlist_items VALUES ('pl_legacy','rec_legacy',0,?)").run(ts);
  db.prepare("INSERT INTO favorites VALUES ('owner1','rec_legacy',?)").run(ts);
  db.close();
}

// ---- mock 音频源 ----
const songBytes = Buffer.alloc(5000);
songBytes.write("ID3", 0, "ascii");
for (let i = 3; i < songBytes.length; i++) songBytes[i] = i % 251;
const flakyBytes = Buffer.from("fLaC-flaky-fake-audio-bytes-0123456789");
const oggBytes = Buffer.from("OggS-noext-fake-audio-bytes");
let flakyOk = false;
const seenHeaders = [];
const mock = createServer((req, res) => {
  seenHeaders.push({ url: req.url, headers: req.headers });
  if (req.url === "/song.mp3") {
    if (req.headers["x-plugin-token"] !== "tok-123") {
      res.writeHead(403).end("bad token");
      return;
    }
    res.writeHead(200, { "content-type": "audio/mpeg", "content-length": songBytes.length });
    res.end(songBytes);
  } else if (req.url === "/flaky.mp3") {
    if (!flakyOk) {
      res.writeHead(404).end("not here yet");
      return;
    }
    res.writeHead(200, { "content-type": "audio/mpeg", "content-length": flakyBytes.length });
    res.end(flakyBytes);
  } else if (req.url === "/stream-noext") {
    // 无 Content-Length（chunked）且慢速，观察 downloading 阶段 progress
    res.writeHead(200, { "content-type": "audio/ogg" });
    res.write(oggBytes.subarray(0, 5));
    setTimeout(() => res.end(oggBytes.subarray(5)), 700);
  } else {
    res.writeHead(404).end("unknown");
  }
});
await new Promise((r) => mock.listen(0, "127.0.0.1", r));
const mockBase = `http://127.0.0.1:${mock.address().port}`;

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const child = spawn(process.execPath, [serverEntry], {
      env: { ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir, ...extraEnv },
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

let server;
try {
  server = await startServer();
  const { base } = server;
  const postJson = async (path, body, headers = {}) => {
    const res = await fetch(`${base}${path}`, {
      method: "POST",
      headers: { "content-type": "application/json", ...headers },
      body: JSON.stringify(body),
    });
    return { status: res.status, body: await res.json() };
  };
  const getJson = async (path, headers = {}) => {
    const res = await fetch(`${base}${path}`, { headers });
    return { status: res.status, body: await res.json() };
  };
  const pollTask = async (id, want, timeoutMs = 10000) => {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
      const { body } = await getJson(`/api/downloads/${id}`);
      if (want.includes(body.task.status)) return body.task;
      if (Date.now() > deadline) throw new Error(`task ${id} stuck: ${JSON.stringify(body.task)}`);
      await sleep(50);
    }
  };
  const env = (entity, updatedAt, extra = {}) => ({ entity, version: 1, updatedAt, ...extra });

  // 旧库迁移后启动：存量 1 首计入
  const health = await (await fetch(`${base}/health`)).json();
  check("旧库启动迁移成功，health trackCount=1（存量旧歌）", () => {
    assert.equal(health.ok, true);
    assert.equal(health.trackCount, 1);
  });

  // 非法请求 400
  const badTarget = await postJson("/api/downloads", {
    target: "local", url: `${mockBase}/song.mp3`, title: "山海", artists: ["林小满"],
  });
  check("target 非 nas → 400", () => assert.equal(badTarget.status, 400));
  const badUrl = await postJson("/api/downloads", {
    target: "nas", url: "ftp://example.invalid/song.mp3", title: "山海", artists: [],
  });
  check("url 非 http/https → 400", () => assert.equal(badUrl.status, 400));
  const badTitle = await postJson("/api/downloads", {
    target: "nas", url: `${mockBase}/song.mp3`, title: "  ", artists: [],
  });
  check("title 为空 → 400", () => assert.equal(badTitle.status, 400));

  // 创建下载任务（带 headers / isrc / album / cover）
  const created = await postJson("/api/downloads", {
    target: "nas",
    url: `${mockBase}/song.mp3`,
    headers: { "x-plugin-token": "tok-123", referer: "https://example.invalid/" },
    title: "山海",
    artists: ["林小满"],
    album: "远行集",
    isrc: "ISRC-SHANHAI-001",
    coverUrl: "https://example.invalid/cover.jpg",
  });
  check("POST /api/downloads → 201 任务对象（pending/downloading）", () => {
    assert.equal(created.status, 201);
    assert.equal(created.body.ok, true);
    assert.ok(created.body.task.id.startsWith("dl_"));
    assert.ok(["pending", "downloading"].includes(created.body.task.status));
    assert.equal(created.body.task.title, "山海");
  });
  const songTask = await pollTask(created.body.task.id, ["done", "failed"]);
  check("轮询至 done，progress=1 且有 recordingId", () => {
    assert.equal(songTask.status, "done", JSON.stringify(songTask));
    assert.equal(songTask.progress, 1);
    assert.ok(songTask.recordingId);
    assert.equal(songTask.error, undefined);
  });
  check("mock 源收到透传 headers（x-plugin-token / referer）", () => {
    const seen = seenHeaders.find((h) => h.url === "/song.mp3");
    assert.ok(seen);
    assert.equal(seen.headers["x-plugin-token"], "tok-123");
    assert.equal(seen.headers.referer, "https://example.invalid/");
  });
  const downloadedPath = join(musicDir, "downloads", "林小满 - 山海.mp3");
  check("文件落盘 MUSIC_DIR/downloads/歌手 - 歌名.mp3 且字节一致", () => {
    assert.ok(existsSync(downloadedPath));
    assert.ok(readFileSync(downloadedPath).equals(songBytes));
  });
  const library1 = (await getJson("/api/library")).body;
  const shanhai = library1.recordings.find((r) => r.id === songTask.recordingId);
  check("library 出现 Recording/Source（相对 locator、isrc、专辑、封面）", () => {
    assert.ok(shanhai);
    assert.equal(shanhai.title, "山海");
    assert.deepEqual(shanhai.artists, ["林小满"]);
    assert.equal(shanhai.album, "远行集");
    assert.equal(shanhai.isrc, "ISRC-SHANHAI-001");
    assert.equal(shanhai.coverUrl, "https://example.invalid/cover.jpg");
    assert.equal(shanhai.sources.length, 1);
    assert.equal(shanhai.sources[0].kind, "nas_file");
    assert.equal(shanhai.sources[0].locator, join("downloads", "林小满 - 山海.mp3"));
    assert.equal(shanhai.sources[0].format, "mp3");
    assert.equal(shanhai.sources[0].sizeBytes, songBytes.length);
    assert.equal(shanhai.sources[0].availability, "available");
  });
  const streamRes = await fetch(`${base}/api/stream/${songTask.recordingId}`);
  const streamBytes = Buffer.from(await streamRes.arrayBuffer());
  check("下载入库歌曲 stream 可播且字节一致", () => {
    assert.equal(streamRes.status, 200);
    assert.ok(streamBytes.equals(songBytes));
  });
  const rescan1 = (await postJson("/api/scan", {})).body;
  const library2 = (await getJson("/api/library")).body;
  check("复扫不重复（total 不变、added=0）且不覆盖下载专辑元数据", () => {
    assert.equal(rescan1.added, 0);
    assert.equal(rescan1.totalRecordings, 2);
    assert.equal(library2.recordings.length, 2);
    assert.equal(library2.recordings.find((r) => r.id === shanhai.id).album, "远行集");
  });

  // 失败 → retry → done
  const flakyCreated = await postJson("/api/downloads", {
    target: "nas", url: `${mockBase}/flaky.mp3`, title: "夜航", artists: ["陈默"],
  });
  const flakyFailed = await pollTask(flakyCreated.body.task.id, ["failed", "done"]);
  check("mock 404 → failed 且记录 error", () => {
    assert.equal(flakyFailed.status, "failed");
    assert.ok(flakyFailed.error.includes("404"), flakyFailed.error);
  });
  flakyOk = true;
  const retry = await postJson(`/api/downloads/${flakyCreated.body.task.id}/retry`, {});
  const flakyDone = await pollTask(flakyCreated.body.task.id, ["done", "failed"]);
  check("retry 后 mock 恢复 → done 且文件落盘", () => {
    assert.equal(retry.status, 200);
    assert.equal(flakyDone.status, "done", JSON.stringify(flakyDone));
    assert.ok(readFileSync(join(musicDir, "downloads", "陈默 - 夜航.mp3")).equals(flakyBytes));
  });
  const retryDone = await postJson(`/api/downloads/${flakyCreated.body.task.id}/retry`, {});
  check("done 任务 retry → 409", () => assert.equal(retryDone.status, 409));
  const list = await getJson("/api/downloads");
  check("GET /api/downloads 列表含已有任务", () => {
    assert.equal(list.status, 200);
    assert.ok(list.body.tasks.length >= 2);
    assert.ok(list.body.tasks.some((t) => t.id === songTask.id));
  });
  const missingTask = await getJson("/api/downloads/dl_nope");
  check("GET 不存在任务 → 404", () => assert.equal(missingTask.status, 404));

  // Content-Type 推断扩展名 + 文件名清理 + 无 Content-Length progress
  const noextCreated = await postJson("/api/downloads", {
    target: "nas", url: `${mockBase}/stream-noext`, title: "a/b:c*?", artists: ["X/Y"],
  });
  await sleep(200);
  const noextMid = (await getJson(`/api/downloads/${noextCreated.body.task.id}`)).body.task;
  const noextDone = await pollTask(noextCreated.body.task.id, ["done", "failed"]);
  check("无 Content-Length 时 downloading progress=0，完成后 done=1", () => {
    assert.equal(noextMid.status, "downloading", JSON.stringify(noextMid));
    assert.equal(noextMid.progress, 0);
    assert.equal(noextDone.status, "done");
    assert.equal(noextDone.progress, 1);
  });
  check("扩展名按 Content-Type 推断 ogg 且文件名非法字符清理", () => {
    const path = join(musicDir, "downloads", "X_Y - a_b_c__.ogg");
    assert.ok(existsSync(path), path);
    assert.ok(readFileSync(path).equals(oggBytes));
  });

  // login（未设置密码：任意账号）
  const login = await postJson("/api/auth/login", { username: "anyone", password: "whatever" });
  check("未设置密码时 login 接受任意账号并发 token", () => {
    assert.equal(login.status, 200);
    assert.ok(login.body.token.includes("."));
    assert.equal(login.body.user.username, "anyone");
  });

  // sync push：Recording/Source/歌单/收藏/历史 + 未知引用
  const t1 = "2026-01-02T00:00:00.000Z";
  const push1 = await postJson("/api/sync/push", {
    recordings: [
      env(
        { id: "rec_sync", title: "同步歌", artists: ["同步歌手"], isrc: "ISRC-SYNC-001", createdAt: t1, updatedAt: t1 },
        t1,
      ),
    ],
    sources: [
      env(
        { id: "src_sync", recordingId: "rec_sync", kind: "online", locator: "plugin1:song1", pluginId: "plugin1", availability: "available", createdAt: t1, updatedAt: t1 },
        t1,
      ),
    ],
    playlists: [
      env(
        { id: "pl_1", name: "我的歌单", ownerId: "owner1", recordingIds: ["rec_sync", "rec_unknown"], createdAt: t1, updatedAt: t1 },
        t1,
      ),
    ],
    favorites: [
      env({ recordingId: "rec_sync", createdAt: t1 }, t1),
      env({ recordingId: "rec_unknown", createdAt: t1 }, t1),
    ],
    history: [
      env({ id: "hist_1", recordingId: "rec_sync", playedAt: t1, positionMs: 12345 }, t1),
      env({ id: "hist_unknown", recordingId: "rec_unknown", playedAt: t1 }, t1),
    ],
  });
  check("sync push 未知 recording（歌单项/收藏/历史）计 pendingMatches=3 不报错", () => {
    assert.equal(push1.status, 200, JSON.stringify(push1.body));
    assert.equal(push1.body.pendingMatches, 3);
  });
  const pull1 = (await getJson("/api/sync/pull?cursor=0")).body;
  check("pull cursor=0 含推送实体与旧库回填数据，歌单只含已知成员", () => {
    assert.ok(pull1.recordings.some((e) => e.entity.id === "rec_sync" && e.entity.title === "同步歌"));
    assert.ok(pull1.recordings.some((e) => e.entity.id === "rec_legacy"));
    assert.ok(pull1.sources.some((e) => e.entity.id === "src_sync"));
    const pl = pull1.playlists.find((e) => e.entity.id === "pl_1");
    assert.deepEqual(pl.entity.recordingIds, ["rec_sync"]);
    assert.ok(pull1.playlists.some((e) => e.entity.id === "pl_legacy"));
    assert.ok(pull1.favorites.some((e) => e.entity.recordingId === "rec_sync"));
    // fix253 收藏按用户过滤：owner1 的旧收藏不下行给 anyone
    assert.ok(!pull1.favorites.some((e) => e.entity.recordingId === "rec_legacy"));
    assert.ok(pull1.history.some((e) => e.entity.id === "hist_1" && e.entity.positionMs === 12345));
    assert.ok(Number(pull1.cursor) > 0);
  });
  const pull2 = (await getJson(`/api/sync/pull?cursor=${pull1.cursor}`)).body;
  check("二次 pull（新游标）无增量且游标不变，收藏全量下行 fix253", () => {
    for (const key of ["sources", "playlists", "history"]) {
      assert.deepEqual(pull2[key], [], key);
    }
    // fix253 收藏全量+引用 recording 附带，客户端幂等合并
    assert.ok(pull2.favorites.some((e) => e.entity.recordingId === "rec_sync"));
    assert.ok(pull2.recordings.some((e) => e.entity.id === "rec_sync"));
    assert.equal(pull2.cursor, pull1.cursor);
  });
  const badCursor = await getJson("/api/sync/pull?cursor=abc");
  check("非法 cursor → 400", () => assert.equal(badCursor.status, 400));

  // LWW：旧版本不覆盖
  await postJson("/api/sync/push", {
    recordings: [
      env(
        { id: "rec_sync", title: "旧标题", artists: ["同步歌手"], createdAt: t1, updatedAt: "2026-01-01T00:00:00.000Z" },
        "2026-01-01T00:00:00.000Z",
      ),
    ],
    sources: [], playlists: [], favorites: [],
  });
  const library3 = (await getJson("/api/library")).body;
  const pull3 = (await getJson(`/api/sync/pull?cursor=${pull1.cursor}`)).body;
  check("LWW 旧版本不覆盖标题且不推进游标数据", () => {
    assert.equal(library3.recordings.find((r) => r.id === "rec_sync").title, "同步歌");
    // fix253 附带下行的收藏引用 recording 标题仍为旧值未被覆盖
    assert.ok(pull3.recordings.every((e) => e.entity.title !== "旧标题"));
  });
  // LWW：新版本覆盖
  const t2 = "2026-01-03T00:00:00.000Z";
  await postJson("/api/sync/push", {
    recordings: [
      env({ id: "rec_sync", title: "新标题", artists: ["同步歌手"], isrc: "ISRC-SYNC-001", createdAt: t1, updatedAt: t2 }, t2, { version: 2 }),
    ],
    sources: [], playlists: [], favorites: [],
  });
  const library4 = (await getJson("/api/library")).body;
  const pull4 = (await getJson(`/api/sync/pull?cursor=${pull1.cursor}`)).body;
  check("LWW 新版本覆盖标题并经增量 pull 返回", () => {
    assert.equal(library4.recordings.find((r) => r.id === "rec_sync").title, "新标题");
    assert.ok(pull4.recordings.some((e) => e.entity.id === "rec_sync" && e.entity.title === "新标题" && e.version === 2));
  });

  // 歌单并集（旧信封也并入成员，名称按 LWW 不回退）
  await postJson("/api/sync/push", {
    recordings: [], sources: [], favorites: [],
    playlists: [
      env(
        { id: "pl_1", name: "旧名", ownerId: "owner1", recordingIds: [shanhai.id], createdAt: t1, updatedAt: "2026-01-01T00:00:00.000Z" },
        "2026-01-01T00:00:00.000Z",
      ),
    ],
  });
  const pull5 = (await getJson(`/api/sync/pull?cursor=${pull4.cursor}`)).body;
  check("歌单成员并集且名称不被旧信封覆盖", () => {
    const pl = pull5.playlists.find((e) => e.entity.id === "pl_1");
    assert.ok(pl, JSON.stringify(pull5.playlists));
    assert.equal(pl.entity.name, "我的歌单");
    assert.deepEqual(new Set(pl.entity.recordingIds), new Set(["rec_sync", shanhai.id]));
  });

  // 墓碑：收藏 + Recording 删除传播，library/trackCount 排除
  const t3 = "2026-01-05T00:00:00.000Z";
  await postJson("/api/sync/push", {
    recordings: [
      env({ id: "rec_sync", title: "新标题", artists: ["同步歌手"], createdAt: t1, updatedAt: t3 }, t3, { version: 3, deleted: true }),
    ],
    sources: [], playlists: [],
    favorites: [env({ recordingId: "rec_sync", createdAt: t1 }, t3, { version: 2, deleted: true })],
  });
  const pull6 = (await getJson(`/api/sync/pull?cursor=${pull5.cursor}`)).body;
  const library5 = (await getJson("/api/library")).body;
  const health2 = await (await fetch(`${base}/health`)).json();
  check("墓碑删除经 pull 传播且 library/trackCount 排除", () => {
    assert.ok(pull6.recordings.some((e) => e.entity.id === "rec_sync" && e.deleted === true));
    assert.ok(pull6.favorites.some((e) => e.entity.recordingId === "rec_sync" && e.deleted === true));
    assert.ok(!library5.recordings.some((r) => r.id === "rec_sync"));
    // 旧歌 + 山海 + 夜航 + 无扩展名歌 = 4
    assert.equal(health2.trackCount, 4);
  });

  // POST /api/sync 一次 push+pull
  const syncRound = await postJson("/api/sync", {
    recordings: [], sources: [], favorites: [], history: [],
    playlists: [
      env({ id: "pl_2", name: "往返歌单", ownerId: "owner1", recordingIds: [shanhai.id], createdAt: t3, updatedAt: t3 }, t3),
    ],
    cursor: pull6.cursor,
  });
  check("POST /api/sync push+pull 一次完成并推进游标", () => {
    assert.equal(syncRound.status, 200);
    assert.equal(syncRound.body.pendingMatches, 0);
    assert.ok(syncRound.body.playlists.some((e) => e.entity.id === "pl_2"));
    assert.ok(Number(syncRound.body.cursor) > Number(pull6.cursor));
  });
  const syncEmpty = await postJson("/api/sync", {
    recordings: [], sources: [], playlists: [], favorites: [], cursor: syncRound.body.cursor,
  });
  check("POST /api/sync 空 push + 最新游标 → 无增量", () => {
    assert.deepEqual(syncEmpty.body.recordings, []);
    assert.deepEqual(syncEmpty.body.playlists, []);
    assert.equal(syncEmpty.body.cursor, syncRound.body.cursor);
  });

  // fix48 去重：同 ISRC 再下载先被判重拦截（不建任务不下载）；
  // force 强制下载同内容文件，入库哈希判重删新文件指向既有。
  const dupCreated = await postJson("/api/downloads", {
    target: "nas",
    url: `${mockBase}/song.mp3`,
    headers: { "x-plugin-token": "tok-123" },
    title: "山海现场版",
    artists: ["林小满"],
    isrc: "ISRC-SHANHAI-001",
  });
  check("下载前判重：同ISRC回duplicate不建任务", () => {
    assert.equal(dupCreated.body.duplicate, true);
    assert.equal(dupCreated.body.task, null);
    assert.equal(dupCreated.body.existing.recordingId, shanhai.id);
  });
  const isrcCreated = await postJson("/api/downloads", {
    target: "nas",
    force: true,
    url: `${mockBase}/song.mp3`,
    headers: { "x-plugin-token": "tok-123" },
    title: "山海现场版",
    artists: ["林小满"],
    isrc: "ISRC-SHANHAI-001",
  });
  const isrcDone = await pollTask(isrcCreated.body.task.id, ["done", "failed"]);
  const rescan2 = (await postJson("/api/scan", {})).body;
  const library6 = (await getJson("/api/library")).body;
  const shanhaiAfter = library6.recordings.find((r) => r.id === shanhai.id);
  check("force同内容哈希判重：done指向既有、不重复存、复扫不重复", () => {
    assert.equal(isrcDone.status, "done", JSON.stringify(isrcDone));
    assert.equal(isrcDone.recordingId, shanhai.id);
    assert.equal(shanhaiAfter.title, "山海");
    assert.equal(shanhaiAfter.sources.filter((s) => s.kind === "nas_file").length, 1);
    assert.equal(rescan2.totalRecordings, 4);
  });
  const cleanupDry = await postJson("/api/admin/dedup-cleanup", {});
  check("存量重复清理dryRun只报告不删", () => {
    assert.equal(cleanupDry.body.ok, true);
    assert.equal(cleanupDry.body.dryRun, true);
    assert.equal(cleanupDry.body.removedFiles, 0);
    assert.ok(Array.isArray(cleanupDry.body.groups));
  });

  await stopServer(server.child);
  server = undefined;

  // 认证：设置密码后 sync/download 要求 Bearer
  server = await startServer({ SUBSONIC_USER: "alice", SUBSONIC_PASSWORD: "s3cret" });
  const authBase = server.base;
  const noTokenDownloads = await fetch(`${authBase}/api/downloads`);
  const noTokenPull = await fetch(`${authBase}/api/sync/pull?cursor=0`);
  check("设置 SUBSONIC_PASSWORD 后无 token 访问 downloads/sync → 401", () => {
    assert.equal(noTokenDownloads.status, 401);
    assert.equal(noTokenPull.status, 401);
  });
  const wrongLogin = await fetch(`${authBase}/api/auth/login`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ username: "alice", password: "wrong" }),
  });
  check("login 密码错误 → 401", () => assert.equal(wrongLogin.status, 401));
  const rightLogin = await (
    await fetch(`${authBase}/api/auth/login`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ username: "alice", password: "s3cret" }),
    })
  ).json();
  const bearer = { authorization: `Bearer ${rightLogin.token}` };
  const authedDownloads = await fetch(`${authBase}/api/downloads`, { headers: bearer });
  const authedPull = await fetch(`${authBase}/api/sync/pull?cursor=0`, { headers: bearer });
  check("login 正确发 token，Bearer 访问 downloads/sync → 200", () => {
    assert.ok(rightLogin.token);
    assert.equal(authedDownloads.status, 200);
    assert.equal(authedPull.status, 200);
  });

  await stopServer(server.child);
  server = undefined;

  // 迁移结果落库检查
  const db = new DatabaseSync(join(dataDir, "library.db"));
  const columns = (table) =>
    db.prepare(`PRAGMA table_info(${table})`).all().map((r) => r.name);
  const tables = db
    .prepare("SELECT name FROM sqlite_master WHERE type='table'")
    .all()
    .map((r) => r.name);
  check("旧库已补 deleted/version/sync_seq 列并建 play_history/sync_meta 表", () => {
    for (const table of ["recordings", "sources", "playlists", "favorites"]) {
      for (const col of ["deleted", "version", "sync_seq"]) {
        assert.ok(columns(table).includes(col), `${table}.${col}`);
      }
    }
    assert.ok(tables.includes("play_history"));
    assert.ok(tables.includes("sync_meta"));
  });
  db.close();

  console.log(`\ndownload-sync-verify: ${passed} checks passed`);
} finally {
  if (server) await stopServer(server.child);
  mock.close();
  rmSync(root, { recursive: true, force: true });
}
