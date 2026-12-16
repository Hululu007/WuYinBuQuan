#!/usr/bin/env node
/**
 * 三期 K 歌手机无线麦 WebRTC 信令验证（虚构数据，临时目录，随机端口）。
 * 运行：node tools/karaoke-signaling-verify.mjs
 * 覆盖：
 * - signaling.ts 逻辑单测（假时钟）：信箱上限丢旧 + truncated、
 *   成员离线标记/超时清理、host 待投信箱合并、过期 410/墓碑后 404
 * - HTTP 开放模式全流程：建房（joinPath 形态/令牌不回显）→ host 须
 *   hostToken（joinToken 冒充 401）→ mic 错 token 401/不存在 404/
 *   非法 role·nickname 400 → offer/answer/ice 定向转发 + since 游标
 *   增量 + 第三人隔离 → 广播 queue 不回发本人 → 非法 type 400/
 *   收件人不存在 404/payload 超限 413/坏 memberToken 401/since 非法 400
 *   → 心跳 → mic 满 8 路 409（remote 仍可入）→ 关房错令牌 401/
 *   对令牌 200 → 关后 join/poll 404
 * - HTTP 鉴权模式 + 短 TTL（KARAOKE_ROOM_TTL_MS 注入）：未登录建房
 *   401 → login 建房 201 → 客人凭 joinToken 免账号加入 → 查房无
 *   凭据 401/memberToken 200 → 过期 join/poll 410 → hostToken 关房
 *   （免账号）200 → 关后 join 404
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  createKaraokeRoom,
  createSignalingStore,
  getKaraokeRoom,
  joinKaraokeRoom,
  pollKaraokeSignals,
  postKaraokeSignal,
} from "../server/src/signaling.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};

// ---------------------------------------------------------------------------
// 逻辑单测（假时钟，不起服务）
// ---------------------------------------------------------------------------
{
  let nowMs = 1_700_000_000_000;
  const store = createSignalingStore({
    ttlMs: 60_000,
    now: () => nowMs,
    maxSignalsPerMember: 3,
  });
  const created = createKaraokeRoom(store, { hostName: "客厅电视" });
  assert.equal(created.ok, true);
  const roomId = created.room.roomId;

  // 手机先加入并发 offer 给尚未加入的 host → 待投信箱
  const mic = joinKaraokeRoom(store, roomId, {
    token: created.joinToken,
    nickname: "小明",
    role: "mic",
  });
  assert.equal(mic.ok, true);
  const early = postKaraokeSignal(store, roomId, {
    memberToken: mic.memberToken,
    to: "host",
    type: "offer",
    payload: { sdp: "fake-offer-sdp" },
  });
  check("host 未加入时 to=host 信令入待投信箱（deliveredTo=1）", () => {
    assert.equal(early.ok, true);
    assert.equal(early.deliveredTo, 1);
    assert.equal(early.signal.seq, 1);
  });

  const host = joinKaraokeRoom(store, roomId, {
    token: created.hostToken,
    role: "host",
  });
  assert.equal(host.ok, true);
  const hostPoll = pollKaraokeSignals(store, roomId, host.memberToken, "0");
  check("host 加入后合并待投信箱，收到先发的 offer", () => {
    assert.equal(hostPoll.ok, true);
    assert.equal(hostPoll.signals.length, 1);
    assert.equal(hostPoll.signals[0].type, "offer");
    assert.equal(hostPoll.signals[0].fromNickname, "小明");
    assert.equal(hostPoll.nextSince, 1);
    assert.equal(hostPoll.truncated, false);
  });

  // 信箱上限 3：连发 5 条 ice 给 mic，mic 只保留最新 3 条且 truncated
  for (let i = 0; i < 5; i++) {
    const r = postKaraokeSignal(store, roomId, {
      memberToken: host.memberToken,
      to: mic.member.memberId,
      type: "ice",
      payload: { candidate: `cand-${i}` },
    });
    assert.equal(r.ok, true);
  }
  const micPoll = pollKaraokeSignals(store, roomId, mic.memberToken, "0");
  check("信箱超上限丢最旧（保留 3 条）且 truncated=true、nextSince 推进", () => {
    assert.equal(micPoll.signals.length, 3);
    assert.deepEqual(
      micPoll.signals.map((s) => s.payload.candidate),
      ["cand-2", "cand-3", "cand-4"],
    );
    assert.equal(micPoll.truncated, true);
    assert.equal(micPoll.nextSince, 6);
  });

  // 离线标记：31 秒无活动 online=false 但仍在成员表；6 分钟后清理
  nowMs += 31_000;
  const view1 = getKaraokeRoom(store, roomId);
  check("成员 30 秒无活动标离线（查询时判定，仍在表内）", () => {
    assert.equal(view1.ok, true);
    assert.equal(view1.room.memberCount, 2);
    assert.equal(view1.room.onlineCount, 0);
    assert.ok(view1.room.members.every((m) => m.online === false));
  });
  nowMs += 5 * 60_000;
  const view2 = getKaraokeRoom(store, roomId);
  check("房间过期后查房 410 room_expired（成员清理在下方新房验）", () => {
    assert.equal(view2.ok, false);
    assert.equal(view2.status, 410);
    assert.equal(view2.code, "room_expired");
  });

  // 过期墓碑：TTL 内 join 410，墓碑保留期（10 分钟）后 404
  const lateJoin = joinKaraokeRoom(store, roomId, {
    token: created.joinToken,
    role: "mic",
  });
  nowMs += 11 * 60_000;
  const goneJoin = joinKaraokeRoom(store, roomId, {
    token: created.joinToken,
    role: "mic",
  });
  check("过期 join 先 410、墓碑清理后 404", () => {
    assert.equal(lateJoin.status, 410);
    assert.equal(goneJoin.status, 404);
  });

  // 成员清理（房间未过期时）：短 prune 窗口单独验
  let now2 = 1_700_000_000_000;
  const store2 = createSignalingStore({
    ttlMs: 60 * 60_000,
    now: () => now2,
    memberPruneMs: 60_000,
  });
  const room2 = createKaraokeRoom(store2, {});
  const guest = joinKaraokeRoom(store2, room2.room.roomId, {
    token: room2.joinToken,
    role: "remote",
  });
  assert.equal(guest.ok, true);
  now2 += 61_000;
  const view3 = getKaraokeRoom(store2, room2.room.roomId);
  const stalePoll = pollKaraokeSignals(
    store2,
    room2.room.roomId,
    guest.memberToken,
    "0",
  );
  check("房间未过期时久未活动成员被清理、旧 memberToken 401", () => {
    assert.equal(view3.ok, true);
    assert.equal(view3.room.memberCount, 0);
    assert.equal(stalePoll.ok, false);
    assert.equal(stalePoll.status, 401);
  });
}

// ---------------------------------------------------------------------------
// HTTP 集成（真实服务，仿 server-verify 起法）
// ---------------------------------------------------------------------------
const root = mkdtempSync(join(tmpdir(), "music-fusion-karaoke-signaling-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

function startServer(extraEnv = {}) {
  return new Promise((resolvePromise, reject) => {
    const env = {
      ...process.env,
      PORT: "0",
      DATA_DIR: dataDir,
      MUSIC_DIR: musicDir,
      ...extraEnv,
    };
    // 开放模式段不被宿主环境残留的鉴权/TTL 变量污染
    if (!("SUBSONIC_USER" in extraEnv)) delete env.SUBSONIC_USER;
    if (!("SUBSONIC_PASSWORD" in extraEnv)) delete env.SUBSONIC_PASSWORD;
    if (!("KARAOKE_ROOM_TTL_MS" in extraEnv)) delete env.KARAOKE_ROOM_TTL_MS;
    const child = spawn(process.execPath, [serverEntry], {
      env,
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

async function api(base, method, path, body, headers = {}) {
  const res = await fetch(`${base}${path}`, {
    method,
    headers: { "content-type": "application/json", ...headers },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    /* 断言处会暴露 */
  }
  return { status: res.status, json, text };
}

let server;
try {
  // ---- 段一：开放模式全流程 ----
  server = await startServer();
  const base = server.base;

  const created = await api(base, "POST", "/api/karaoke/rooms", {
    hostName: "客厅电视",
  });
  check("建房 201：room/joinToken/hostToken/joinPath 形态齐全", () => {
    assert.equal(created.status, 201);
    assert.equal(created.json.ok, true);
    assert.ok(created.json.room.roomId.startsWith("room_"));
    assert.equal(created.json.room.hostName, "客厅电视");
    assert.equal(created.json.room.status, "open");
    assert.ok(created.json.joinToken.length >= 32);
    assert.ok(created.json.hostToken.length >= 32);
    assert.notEqual(created.json.joinToken, created.json.hostToken);
    assert.equal(
      created.json.joinPath,
      `/karaoke/join?room=${created.json.room.roomId}&token=${created.json.joinToken}`,
    );
    assert.equal(created.json.joinUrl, created.json.joinPath);
    const ttlMs =
      Date.parse(created.json.room.expiresAt) -
      Date.parse(created.json.room.createdAt);
    assert.equal(ttlMs, 2 * 60 * 60 * 1000);
  });
  const roomId = created.json.room.roomId;
  const { joinToken, hostToken } = created.json;
  const roomPath = `/api/karaoke/rooms/${roomId}`;

  const badHostName = await api(base, "POST", "/api/karaoke/rooms", {
    hostName: 42,
  });
  check("建房 hostName 类型错 → 400 bad_request", () => {
    assert.equal(badHostName.status, 400);
    assert.equal(badHostName.json.error.code, "bad_request");
  });

  const hostByJoin = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    role: "host",
  });
  check("扫码令牌冒充 host 加入 → 401（host 须 hostToken）", () => {
    assert.equal(hostByJoin.status, 401);
  });
  const host = await api(base, "POST", `${roomPath}/join`, {
    token: hostToken,
    nickname: "客厅电视",
    role: "host",
  });
  check("host 以 hostToken 加入 201，得 memberId/memberToken", () => {
    assert.equal(host.status, 201);
    assert.equal(host.json.member.role, "host");
    assert.ok(host.json.member.memberId.startsWith("mem_"));
    assert.ok(host.json.memberToken.length >= 32);
  });
  const host2 = await api(base, "POST", `${roomPath}/join`, {
    token: hostToken,
    role: "host",
  });
  check("第二个 host 加入 → 409 host_exists", () => {
    assert.equal(host2.status, 409);
    assert.equal(host2.json.error.code, "host_exists");
  });

  const wrongToken = await api(base, "POST", `${roomPath}/join`, {
    token: "wrong-token-value",
    role: "mic",
  });
  const noRoom = await api(base, "POST", "/api/karaoke/rooms/room_nope/join", {
    token: joinToken,
    role: "mic",
  });
  const badRole = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    role: "singer",
  });
  const badNickname = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    role: "mic",
    nickname: "x".repeat(33),
  });
  check("join 错 token 401 / 房不存在 404 / role·nickname 非法 400", () => {
    assert.equal(wrongToken.status, 401);
    assert.equal(noRoom.status, 404);
    assert.equal(badRole.status, 400);
    assert.equal(badNickname.status, 400);
  });

  const mic = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    nickname: "小明",
    role: "mic",
  });
  const mic2 = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    nickname: "小红",
    role: "mic",
  });
  const remote = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    role: "remote",
  });
  check("mic×2 + remote 扫码加入 201（remote 缺省昵称）", () => {
    assert.equal(mic.status, 201);
    assert.equal(mic2.status, 201);
    assert.equal(remote.status, 201);
    assert.equal(remote.json.member.nickname, "遥控器");
    assert.equal(remote.json.room.memberCount, 4);
  });
  const hostId = host.json.member.memberId;
  const micId = mic.json.member.memberId;

  const roomView = await api(base, "GET", roomPath);
  check("查房：成员列表/在线/信令计数，且不回任何令牌明文", () => {
    assert.equal(roomView.status, 200);
    assert.equal(roomView.json.room.memberCount, 4);
    assert.equal(roomView.json.room.onlineCount, 4);
    assert.equal(roomView.json.room.signalCount, 0);
    assert.ok(!roomView.text.includes(joinToken));
    assert.ok(!roomView.text.includes(hostToken));
    assert.ok(!roomView.text.includes(mic.json.memberToken));
  });

  // offer：mic → host
  const offer = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic.json.memberToken,
    to: "host",
    type: "offer",
    payload: { type: "offer", sdp: "v=0 fake-offer" },
  });
  const hostPoll1 = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${host.json.memberToken}&since=0`,
  );
  check("offer 转发：seq=1，host 轮询收到且 nextSince 推进", () => {
    assert.equal(offer.status, 201);
    assert.equal(offer.json.signal.seq, 1);
    assert.equal(offer.json.deliveredTo, 1);
    assert.equal(hostPoll1.json.signals.length, 1);
    assert.equal(hostPoll1.json.signals[0].type, "offer");
    assert.equal(hostPoll1.json.signals[0].from, micId);
    assert.equal(hostPoll1.json.signals[0].payload.sdp, "v=0 fake-offer");
    assert.equal(hostPoll1.json.nextSince, 1);
  });
  const hostPollAgain = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${host.json.memberToken}&since=${hostPoll1.json.nextSince}`,
  );
  check("since 游标增量：无新信令时空数组、nextSince 不回退", () => {
    assert.equal(hostPollAgain.json.signals.length, 0);
    assert.equal(hostPollAgain.json.nextSince, 1);
  });

  // answer：host → mic（定向）；ice：mic → host
  const answer = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: host.json.memberToken,
    to: micId,
    type: "answer",
    payload: { type: "answer", sdp: "v=0 fake-answer" },
  });
  const ice = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic.json.memberToken,
    to: hostId,
    type: "ice",
    payload: { candidate: "candidate:1 udp 192.168.1.5 5000 typ host" },
  });
  const micPoll = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${mic.json.memberToken}&since=0`,
  );
  const mic2Poll = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${mic2.json.memberToken}&since=0`,
  );
  const hostPoll2 = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${host.json.memberToken}&since=1`,
  );
  check("answer 定向到 mic、ice seq 单调递增、第三人隔离收不到", () => {
    assert.equal(answer.json.signal.seq, 2);
    assert.equal(ice.json.signal.seq, 3);
    assert.deepEqual(micPoll.json.signals.map((s) => s.type), ["answer"]);
    assert.equal(mic2Poll.json.signals.length, 0);
    assert.deepEqual(hostPoll2.json.signals.map((s) => s.type), ["ice"]);
    assert.equal(hostPoll2.json.nextSince, 3);
  });

  // 广播 queue：host → *，其余成员收到、本人不回发
  const queue = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: host.json.memberToken,
    to: "*",
    type: "queue",
    payload: { items: [{ title: "山海", requestedBy: "小明" }] },
  });
  const micPoll2 = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${mic.json.memberToken}&since=2`,
  );
  const remotePoll = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${remote.json.memberToken}&since=0`,
  );
  const hostPoll3 = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${host.json.memberToken}&since=3`,
  );
  check("广播 queue 投其余 3 人、不回发发送者本人", () => {
    assert.equal(queue.json.deliveredTo, 3);
    assert.deepEqual(micPoll2.json.signals.map((s) => s.type), ["queue"]);
    assert.deepEqual(remotePoll.json.signals.map((s) => s.type), ["queue"]);
    assert.equal(hostPoll3.json.signals.length, 0);
    assert.equal(hostPoll3.json.nextSince, 4);
  });

  const badType = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic.json.memberToken,
    to: "host",
    type: "chat",
    payload: {},
  });
  const noPayload = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic.json.memberToken,
    to: "host",
    type: "offer",
  });
  const selfSignal = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic.json.memberToken,
    to: micId,
    type: "ice",
    payload: {},
  });
  const noRecipient = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic.json.memberToken,
    to: "mem_nope",
    type: "ice",
    payload: {},
  });
  const bigPayload = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic.json.memberToken,
    to: "host",
    type: "offer",
    payload: { sdp: "x".repeat(70 * 1024) },
  });
  const badMember = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: "not-a-member-token",
    to: "host",
    type: "ice",
    payload: {},
  });
  const badSince = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${mic.json.memberToken}&since=-1`,
  );
  check("信令校验：type/payload 缺失/自发 400、收件人 404、超限 413、坏令牌 401、since 400", () => {
    assert.equal(badType.status, 400);
    assert.equal(noPayload.status, 400);
    assert.equal(selfSignal.status, 400);
    assert.equal(noRecipient.status, 404);
    assert.equal(noRecipient.json.error.code, "member_not_found");
    assert.equal(bigPayload.status, 413);
    assert.equal(bigPayload.json.error.code, "payload_too_large");
    assert.equal(badMember.status, 401);
    assert.equal(badSince.status, 400);
  });

  const bye = await api(base, "POST", `${roomPath}/signals`, {
    memberToken: mic2.json.memberToken,
    to: "host",
    type: "bye",
  });
  check("bye 可省略 payload", () => {
    assert.equal(bye.status, 201);
    assert.equal(bye.json.signal.type, "bye");
  });

  const heartbeat = await api(base, "POST", `${roomPath}/heartbeat`, {
    memberToken: remote.json.memberToken,
  });
  const roomView2 = await api(base, "GET", roomPath);
  check("心跳 200 回成员在线与保活间隔；查房信令计数=5", () => {
    assert.equal(heartbeat.status, 200);
    assert.equal(heartbeat.json.member.online, true);
    assert.equal(heartbeat.json.heartbeatIntervalMs, 10000);
    assert.equal(roomView2.json.room.signalCount, 5);
    assert.ok(roomView2.json.room.retainedSignalCount > 0);
  });

  // mic 满员：已有 2 路，再入 6 路到 8，第 9 路 409；remote 仍可入
  for (let i = 0; i < 6; i++) {
    const r = await api(base, "POST", `${roomPath}/join`, {
      token: joinToken,
      nickname: `客人${i + 3}`,
      role: "mic",
    });
    assert.equal(r.status, 201, `mic ${i + 3} join`);
  }
  const micFull = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    role: "mic",
  });
  const remoteMore = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    role: "remote",
  });
  check("mic 满 8 路 → 409 room_full；remote 不受 mic 上限影响", () => {
    assert.equal(micFull.status, 409);
    assert.equal(micFull.json.error.code, "room_full");
    assert.equal(remoteMore.status, 201);
  });

  const closeWrong = await api(
    base,
    "DELETE",
    `${roomPath}?hostToken=wrong-host-token`,
  );
  const closeOk = await api(base, "DELETE", `${roomPath}?hostToken=${hostToken}`);
  const joinAfterClose = await api(base, "POST", `${roomPath}/join`, {
    token: joinToken,
    role: "mic",
  });
  const pollAfterClose = await api(
    base,
    "GET",
    `${roomPath}/signals?memberToken=${mic.json.memberToken}&since=0`,
  );
  check("关房错令牌 401、对令牌 200；关后 join/poll 404", () => {
    assert.equal(closeWrong.status, 401);
    assert.equal(closeOk.status, 200);
    assert.equal(closeOk.json.closed, roomId);
    assert.equal(joinAfterClose.status, 404);
    assert.equal(pollAfterClose.status, 404);
  });

  await stopServer(server.child);
  server = undefined;

  // ---- 段二：鉴权模式 + 短 TTL 过期 ----
  server = await startServer({
    SUBSONIC_USER: "alice",
    SUBSONIC_PASSWORD: "s3cret",
    KARAOKE_ROOM_TTL_MS: "1500",
  });
  const authBase = server.base;

  const unauthCreate = await api(authBase, "POST", "/api/karaoke/rooms", {});
  check("鉴权模式未登录建房 → 401", () => {
    assert.equal(unauthCreate.status, 401);
  });
  const login = await api(authBase, "POST", "/api/auth/login", {
    username: "alice",
    password: "s3cret",
  });
  assert.equal(login.status, 200);
  const created2 = await api(
    authBase,
    "POST",
    "/api/karaoke/rooms",
    {},
    { authorization: `Bearer ${login.json.token}` },
  );
  check("login 后建房 201，TTL 经 env 注入为 1500ms", () => {
    assert.equal(created2.status, 201);
    const ttlMs =
      Date.parse(created2.json.room.expiresAt) -
      Date.parse(created2.json.room.createdAt);
    assert.equal(ttlMs, 1500);
  });
  const room2Path = `/api/karaoke/rooms/${created2.json.room.roomId}`;

  const guest = await api(authBase, "POST", `${room2Path}/join`, {
    token: created2.json.joinToken,
    nickname: "客人",
    role: "mic",
  });
  const viewNoCred = await api(authBase, "GET", room2Path);
  const viewByMember = await api(
    authBase,
    "GET",
    `${room2Path}?memberToken=${guest.json.memberToken}`,
  );
  check("客人凭 joinToken 免账号加入；查房无凭据 401、memberToken 200", () => {
    assert.equal(guest.status, 201);
    assert.equal(viewNoCred.status, 401);
    assert.equal(viewByMember.status, 200);
    assert.equal(viewByMember.json.room.memberCount, 1);
  });

  await new Promise((r) => setTimeout(r, 1700));
  const joinExpired = await api(authBase, "POST", `${room2Path}/join`, {
    token: created2.json.joinToken,
    role: "mic",
  });
  const pollExpired = await api(
    authBase,
    "GET",
    `${room2Path}/signals?memberToken=${guest.json.memberToken}&since=0`,
  );
  const closeExpired = await api(
    authBase,
    "DELETE",
    `${room2Path}?hostToken=${created2.json.hostToken}`,
  );
  const joinGone = await api(authBase, "POST", `${room2Path}/join`, {
    token: created2.json.joinToken,
    role: "mic",
  });
  check("过期 join/poll 410；过期房可 hostToken 关房（免账号），关后 404", () => {
    assert.equal(joinExpired.status, 410);
    assert.equal(joinExpired.json.error.code, "room_expired");
    assert.equal(pollExpired.status, 410);
    assert.equal(closeExpired.status, 200);
    assert.equal(joinGone.status, 404);
  });

  await stopServer(server.child);
  server = undefined;

  console.log(`\nkaraoke-signaling-verify: ${passed} checks passed`);
} finally {
  if (server) await stopServer(server.child);
  rmSync(root, { recursive: true, force: true });
}
