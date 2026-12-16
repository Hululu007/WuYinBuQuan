#!/usr/bin/env node
/**
 * 三期 K 歌扫码点歌手机页验证（虚构音频，临时目录，随机端口）。
 * 运行：node tools/karaoke-join-verify.mjs
 * 覆盖：
 * - GET /karaoke/join（二维码 joinPath 落点）含加入/搜歌/手动点歌/
 *   队列区标记与接口接线（join/signals/library/search、queue
 *   enqueue/ack/state、轮询 since），无外部资源，内嵌脚本可编译、
 *   无反引号与 ${ 序列；HEAD 空体。
 * - 按页面同款流程走 HTTP：建房拿 joinPath -> remote 加入 ->
 *   搜 NAS 曲库 -> queue enqueue 信令发 host（host 未加入先待投）->
 *   host 加入收到点歌 -> host 回 ack 定向 + state 广播 ->
 *   remote 轮询收到两者、另一客人只收广播不收 ack、发送者不回发。
 * - 错 joinToken 加入 401；手动点歌（无 recordingId）payload 形状。
 * 注：页面 JS 浏览器内渲染不在覆盖内，仅断言标记、接线与接口形状
 * （同 web-mv-verify 口径）；payload 契约校验见 karaoke-reference-verify。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

const root = mkdtempSync(join(tmpdir(), "music-fusion-karaoke-join-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), Buffer.alloc(8000, 3));
writeFileSync(join(musicDir, "陈默 - 夜航.mp3"), Buffer.alloc(8000, 5));

function startServer() {
  return new Promise((resolvePromise, reject) => {
    const env = { ...process.env, PORT: "0", DATA_DIR: dataDir, MUSIC_DIR: musicDir };
    delete env.SUBSONIC_USER;
    delete env.SUBSONIC_PASSWORD;
    const child = spawn(process.execPath, [serverEntry], {
      env, stdio: ["ignore", "pipe", "pipe"],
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
    child.stderr.on("data", (chunk) => { stderr += chunk; });
    child.on("exit", (code) => {
      clearTimeout(timer);
      reject(new Error(`server exited early code=${code}\nstdout: ${stdout}\nstderr: ${stderr}`));
    });
  });
}

async function stopServer(child) {
  if (!child || child.exitCode !== null) return;
  child.kill("SIGTERM");
  await Promise.race([
    new Promise((r) => child.on("exit", r)),
    new Promise((r) => setTimeout(r, 3000)).then(() => child.kill("SIGKILL")),
  ]);
}

const PAGE_MARKERS = [
  'data-karaoke-join-page="music-fusion"',
  'id="join-section"', 'id="nickname-input"', 'id="role-select"',
  'id="join-btn"', 'id="search-section"', 'id="search-input"',
  'id="track-list"', 'id="manual-title"', 'id="manual-btn"',
  'id="queue-section"', 'id="queue-list"', 'id="skip-btn"',
  "/join'", "/signals'", "/api/library/search?q=",
  "action: 'enqueue'", "payload.action === 'state'",
  "payload.action === 'ack'", "action: 'skip'",
  "data-pin-id", "data-remove-id", "data-request-index",
  "since=' + since", "setInterval(pollSignals, 2000)",
  // 打磨断言：轮询防重叠、搜索竞态、顶歌/删除失败反馈、
  // 手动点歌失败保留输入、失效后回加入区、truncated 提示
  "pollInFlight", "trackLoadSeq",
  "顶歌发送失败", "删除发送失败",
  "发送失败保留输入", "data.truncated",
  "$('join-section').hidden = false",
];

let server;
try {
  server = await startServer();
  const { base } = server;
  const json = async (path, options) => {
    const res = await fetch(base + path, options);
    return { status: res.status, body: await res.json().catch(() => null) };
  };
  const post = (path, payload) => json(path, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload),
  });

  // 建房（开放模式），joinPath 即二维码落点
  const created = await post("/api/karaoke/rooms", { hostName: "客厅电视" });
  check("建房 201：joinPath 指向 /karaoke/join 且带 room/token", () => {
    assert.equal(created.status, 201);
    assert.ok(created.body.joinPath.startsWith("/karaoke/join?room="));
    assert.ok(created.body.joinPath.includes("token="));
  });
  const { room, joinToken, hostToken, joinPath } = created.body;
  const roomId = room.roomId;

  const pageRes = await fetch(base + joinPath);
  const pageHtml = await pageRes.text();
  check("GET /karaoke/join 200 含点歌页标记与接口接线、无外部资源", () => {
    assert.equal(pageRes.status, 200);
    assert.match(pageRes.headers.get("content-type") ?? "", /text\/html/);
    for (const marker of PAGE_MARKERS) {
      assert.ok(pageHtml.includes(marker), `missing marker: ${marker}`);
    }
    assert.ok(!/src="https?:\/\//.test(pageHtml), "external script");
    assert.ok(!/href="https?:\/\//.test(pageHtml), "external link");
    assert.ok(!pageHtml.includes(joinToken), "joinToken 不渲染进页面");
  });
  check("点歌页无反引号与 ${ 序列，内嵌脚本可编译", () => {
    assert.ok(!pageHtml.includes("`"), "backtick in KARAOKE_JOIN_HTML");
    assert.ok(!pageHtml.includes("${"), "${ in KARAOKE_JOIN_HTML");
    const scriptMatch = /<script>([\s\S]*)<\/script>/.exec(pageHtml);
    assert.ok(scriptMatch, "inline script not found");
    assert.doesNotThrow(() => new Function(scriptMatch[1]));
  });
  const joinHead = await fetch(base + "/karaoke/join", { method: "HEAD" });
  const joinHeadText = await joinHead.text();
  check("HEAD /karaoke/join → 200 空体", () => {
    assert.equal(joinHead.status, 200);
    assert.equal(joinHeadText, "");
  });

  // 错 token 加入 401
  const badJoin = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: "wrong-token", role: "remote", nickname: "路人" });
  check("错 joinToken 加入 → 401", () => assert.equal(badJoin.status, 401));

  // remote 加入（页面同款）+ 搜 NAS 曲库
  const guest = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: joinToken, role: "remote", nickname: "阿青" });
  check("remote 扫码加入 201：memberToken 发放、房间成员可见", () => {
    assert.equal(guest.status, 201);
    assert.ok(guest.body.memberToken);
    assert.equal(guest.body.member.nickname, "阿青");
    assert.equal(guest.body.room.memberCount, 1);
  });
  const search = await json("/api/library/search?q=" + encodeURIComponent("山海"));
  check("搜 NAS 曲库命中山海（页面点歌数据源）", () => {
    assert.equal(search.status, 200);
    assert.equal(search.body.recordings.length, 1);
    assert.equal(search.body.recordings[0].title, "山海");
  });
  const shanhai = search.body.recordings[0];

  // 点歌信令发 host（host 未加入 -> 待投）
  const enqueue = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: guest.body.memberToken, to: "host", type: "queue",
    payload: {
      action: "enqueue", requestId: "req_1", recordingId: shanhai.id,
      title: shanhai.title, artists: shanhai.artists, requestedBy: "阿青",
    },
  });
  check("queue enqueue 信令 201 待投 host", () => {
    assert.equal(enqueue.status, 201);
    assert.equal(enqueue.body.deliveredTo, 1);
  });

  // 手动点歌（无 recordingId）
  const manual = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: guest.body.memberToken, to: "host", type: "queue",
    payload: {
      action: "enqueue", requestId: "req_2", title: "在线新歌",
      artists: ["某歌手"], requestedBy: "阿青",
    },
  });
  assert.equal(manual.status, 201);

  // host 加入，待投合并收到两条点歌
  const host = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: hostToken, role: "host", nickname: "客厅电视" });
  assert.equal(host.status, 201);
  const hostPoll = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${host.body.memberToken}&since=0`);
  check("host 加入后轮询收到待投的 NAS 点歌 + 手动点歌", () => {
    const payloads = hostPoll.body.signals
      .filter((s) => s.type === "queue").map((s) => s.payload);
    assert.equal(payloads.length, 2);
    assert.equal(payloads[0].action, "enqueue");
    assert.equal(payloads[0].recordingId, shanhai.id);
    assert.equal(payloads[0].requestedBy, "阿青");
    assert.equal(payloads[1].title, "在线新歌");
    assert.equal(payloads[1].recordingId, undefined);
  });

  // 另一客人加入（验 ack 定向隔离）
  const guest2 = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: joinToken, role: "remote", nickname: "小明" });
  assert.equal(guest2.status, 201);

  // host 回 ack（定向阿青）+ state 广播
  const ack = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: host.body.memberToken, to: guest.body.member.memberId,
    type: "queue",
    payload: { action: "ack", requestId: "req_1", status: "queued", itemId: "q1" },
  });
  assert.equal(ack.status, 201);
  const state = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: host.body.memberToken, to: "*", type: "queue",
    payload: {
      action: "state", currentId: "q1",
      items: [{
        id: "q1", recordingId: shanhai.id, title: "山海",
        artists: shanhai.artists, requestedBy: "阿青", status: "playing",
        vocalMode: "accompaniment", keyShiftSemitones: 0,
        enqueuedAt: new Date().toISOString(),
      }],
    },
  });
  assert.equal(state.status, 201);

  const guestPoll = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${guest.body.memberToken}&since=0`);
  check("点歌客人轮询收到 ack + state 广播（页面渲染队列/回执）", () => {
    const payloads = guestPoll.body.signals.map((s) => s.payload);
    assert.ok(payloads.some((p) => p.action === "ack" && p.status === "queued"));
    const statePayload = payloads.find((p) => p.action === "state");
    assert.ok(statePayload);
    assert.equal(statePayload.items[0].title, "山海");
    assert.equal(statePayload.currentId, "q1");
  });
  const guest2Poll = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${guest2.body.memberToken}&since=0`);
  check("另一客人只收 state 广播、不收定向 ack；host 不收自己广播", () => {
    const payloads = guest2Poll.body.signals.map((s) => s.payload);
    assert.ok(payloads.some((p) => p.action === "state"));
    assert.ok(!payloads.some((p) => p.action === "ack"));
  });
  const hostPoll2 = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${host.body.memberToken}&since=${hostPoll.body.nextSince}`);
  check("host 增量轮询无自己发出的 ack/state 回发", () => {
    assert.equal(hostPoll2.body.signals.length, 0);
  });
} finally {
  await stopServer(server?.child);
  rmSync(root, { recursive: true, force: true });
}
console.log(`\n${passed} checks passed`);
