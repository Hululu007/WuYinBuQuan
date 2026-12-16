#!/usr/bin/env node
/**
 * 三期 K 歌手机无线麦 WebRTC 页验证（虚构 SDP/ICE，临时目录，随机端口）。
 * 运行：node tools/karaoke-mic-verify.mjs
 * 覆盖：
 * - GET /karaoke/mic 含无线麦页标记与接线（getUserMedia 三开关、
 *   RTCPeerConnection/addTrack/createOffer、offer/answer/ice/bye
 *   信令路径与 payload 形状、电平表 AnalyserNode、静音/挂断、
 *   连接状态、非安全上下文警告），无外部资源、token 不渲染、
 *   CSP 同 sendHtmlPage 口径，内嵌脚本可编译、无反引号与 ${ 序列；
 *   HEAD 空体。GET /karaoke/join 含无线麦页链接与 room/token 透传。
 * - 信令闭环 mock（页面同款 payload 形状）：建房 → mic 加入 →
 *   发 offer+ice 给未加入的 host（待投）→ host 加入轮询收到 →
 *   host 回 answer+ice+候选结束（candidate=null）定向 mic →
 *   mic 轮询收到、另一客人隔离收不到、mic 不收自己发出的 →
 *   mic 发 bye{reason:hangup} → host 收到。错 joinToken 加入 401。
 * 注：真浏览器 getUserMedia/RTCPeerConnection 与真机 WebRTC 音频
 * 本体不在覆盖内（无浏览器/电视 host 未接），仅断言页面接线与
 * 信令 payload 契约形状（同 karaoke-join-verify 口径）。
 */
import assert from "node:assert";
import { spawn } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => { fn(); passed++; console.log(`ok - ${name}`); };

const root = mkdtempSync(join(tmpdir(), "music-fusion-karaoke-mic-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(musicDir, { recursive: true });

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
  'data-karaoke-mic-page="music-fusion"',
  'id="join-section"', 'id="nickname-input"', 'id="start-btn"',
  'id="opt-echo"', 'id="opt-noise"', 'id="opt-gain"',
  'id="mic-section"', 'id="conn-status"', 'id="conn-badge"',
  'id="level-bar"', 'id="level-text"',
  'id="mute-btn"', 'id="restart-btn"', 'id="hangup-btn"',
  'id="secure-warning"',
  // 采集与 WebRTC 本体接线
  "navigator.mediaDevices.getUserMedia",
  "echoCancellation", "noiseSuppression", "autoGainControl",
  "applyConstraints",
  "new RTCPeerConnection", "iceServers", "addTrack",
  "createOffer", "setLocalDescription", "setRemoteDescription",
  "onicecandidate", "addIceCandidate", "candidate.toJSON()",
  "onconnectionstatechange", "connectionState",
  "'connecting'", "'connected'", "'disconnected'", "'failed'",
  // 信令接线与 payload 形状
  "/join'", "/signals'", "role: 'mic'", "to: 'host'",
  "sendSignal('offer', { type: offer.type, sdp: offer.sdp })",
  "sendSignal('ice', payload)",
  "{ candidate: null, sdpMid: null, sdpMLineIndex: null }",
  "signal.type === 'answer'", "signal.type === 'ice'",
  "signal.type === 'bye'", "sendSignal('bye', { reason:",
  "since=' + since", "setInterval(pollSignals, 500)",
  "mf-karaoke-mic-member-",
  // 电平表与静音/挂断
  "createAnalyser", "getByteTimeDomainData", "Math.sqrt(sum / buffer.length)",
  "t.enabled = !muted", "t.stop()", "pc.close()",
  // 安全上下文明示
  "isSecureContext", "非安全上下文", "HTTPS", "getUserMedia",
  // 打磨断言：轮询防重叠+generation、连接 generation 防旧 offer、
  // 重新连接防重复、采集开关失败反馈
  "pollInFlight", "pollGeneration", "connectSeq",
  "$('restart-btn').disabled = true",
  "采集开关应用失败",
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

  // 建房拿 joinToken（开放模式），无线麦页与点歌页共用同一组参数
  const created = await post("/api/karaoke/rooms", { hostName: "客厅电视" });
  assert.equal(created.status, 201);
  const { room, joinToken, hostToken } = created.body;
  const roomId = room.roomId;
  const micPath = `/karaoke/mic?room=${encodeURIComponent(roomId)}` +
    `&token=${encodeURIComponent(joinToken)}`;

  const pageRes = await fetch(base + micPath);
  const pageHtml = await pageRes.text();
  check("GET /karaoke/mic 200 含无线麦标记与接线、无外部资源、token 不渲染", () => {
    assert.equal(pageRes.status, 200);
    assert.match(pageRes.headers.get("content-type") ?? "", /text\/html/);
    for (const marker of PAGE_MARKERS) {
      assert.ok(pageHtml.includes(marker), `missing marker: ${marker}`);
    }
    assert.ok(!/src="https?:\/\//.test(pageHtml), "external script");
    assert.ok(!/href="https?:\/\//.test(pageHtml), "external link");
    assert.ok(!pageHtml.includes(joinToken), "joinToken 不渲染进页面");
    assert.ok(!pageHtml.includes(hostToken), "hostToken 不渲染进页面");
  });
  check("无线麦页 CSP 同 sendHtmlPage 口径（default-src 'self' 等）", () => {
    const csp = pageRes.headers.get("content-security-policy") ?? "";
    assert.ok(csp.includes("default-src 'self'"), csp);
    assert.ok(csp.includes("connect-src 'self'"), csp);
    assert.ok(csp.includes("frame-ancestors 'none'"), csp);
    assert.equal(pageRes.headers.get("x-content-type-options"), "nosniff");
    assert.equal(pageRes.headers.get("referrer-policy"), "no-referrer");
  });
  check("无线麦页无反引号与 ${ 序列，内嵌脚本可编译", () => {
    assert.ok(!pageHtml.includes("`"), "backtick in KARAOKE_MIC_HTML");
    assert.ok(!pageHtml.includes("${"), "${ in KARAOKE_MIC_HTML");
    const scriptMatch = /<script>([\s\S]*)<\/script>/.exec(pageHtml);
    assert.ok(scriptMatch, "inline script not found");
    assert.doesNotThrow(() => new Function(scriptMatch[1]));
  });
  const micHead = await fetch(base + "/karaoke/mic", { method: "HEAD" });
  const micHeadText = await micHead.text();
  check("HEAD /karaoke/mic → 200 空体且 content-length 为页面长度", () => {
    assert.equal(micHead.status, 200);
    assert.equal(micHeadText, "");
    assert.equal(Number(micHead.headers.get("content-length")),
      Buffer.byteLength(pageHtml));
  });

  // 点歌页含无线麦链接与 room/token 透传接线
  const joinRes = await fetch(base + created.body.joinPath);
  const joinHtml = await joinRes.text();
  check("GET /karaoke/join 含无线麦页链接、透传 room/token、HTTPS 提示", () => {
    assert.equal(joinRes.status, 200);
    assert.ok(joinHtml.includes('id="mic-page-link"'));
    assert.ok(joinHtml.includes('href="/karaoke/mic"'));
    assert.ok(joinHtml.includes("'/karaoke/mic?room='"));
    assert.ok(joinHtml.includes("encodeURIComponent(roomId)"));
    assert.ok(joinHtml.includes("encodeURIComponent(joinToken)"));
    assert.ok(joinHtml.includes("HTTPS 安全上下文"));
    assert.ok(!joinHtml.includes(joinToken), "joinToken 不渲染进点歌页");
    const scriptMatch = /<script>([\s\S]*)<\/script>/.exec(joinHtml);
    assert.ok(scriptMatch, "inline script not found");
    assert.doesNotThrow(() => new Function(scriptMatch[1]));
  });

  // ---- 信令闭环 mock（页面同款 payload 形状） ----
  const badJoin = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: "wrong-token", role: "mic", nickname: "路人" });
  check("错 joinToken 以 mic 加入 → 401", () => assert.equal(badJoin.status, 401));

  const mic = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: joinToken, role: "mic", nickname: "阿青" });
  check("mic 扫码加入 201：memberToken 发放、角色 mic", () => {
    assert.equal(mic.status, 201);
    assert.ok(mic.body.memberToken);
    assert.equal(mic.body.member.role, "mic");
    assert.equal(mic.body.member.nickname, "阿青");
  });
  const micId = mic.body.member.memberId;
  const micToken = mic.body.memberToken;

  // 另一客人（验定向隔离）
  const guest = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: joinToken, role: "remote", nickname: "小明" });
  assert.equal(guest.status, 201);

  // mic 发 offer + ice + 候选结束给尚未加入的 host（待投）
  const offerPayload = { type: "offer", sdp: "v=0 fake-mic-offer-sdp" };
  const icePayload = {
    candidate: "candidate:1 1 udp 2130706431 192.168.1.5 54321 typ host",
    sdpMid: "0", sdpMLineIndex: 0, usernameFragment: "abcd",
  };
  const iceEndPayload = { candidate: null, sdpMid: null, sdpMLineIndex: null };
  const offer = await post(`/api/karaoke/rooms/${roomId}/signals`,
    { memberToken: micToken, to: "host", type: "offer", payload: offerPayload });
  const ice = await post(`/api/karaoke/rooms/${roomId}/signals`,
    { memberToken: micToken, to: "host", type: "ice", payload: icePayload });
  const iceEnd = await post(`/api/karaoke/rooms/${roomId}/signals`,
    { memberToken: micToken, to: "host", type: "ice", payload: iceEndPayload });
  check("mic offer/ice/候选结束信令 201 待投 host、seq 单调", () => {
    assert.equal(offer.status, 201);
    assert.equal(ice.status, 201);
    assert.equal(iceEnd.status, 201);
    assert.equal(offer.body.deliveredTo, 1);
    assert.ok(offer.body.signal.seq < ice.body.signal.seq);
    assert.ok(ice.body.signal.seq < iceEnd.body.signal.seq);
  });

  // host 加入，待投合并收到 offer/ice（payload 形状原样）
  const host = await post(`/api/karaoke/rooms/${roomId}/join`,
    { token: hostToken, role: "host", nickname: "客厅电视" });
  assert.equal(host.status, 201);
  const hostPoll = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${host.body.memberToken}&since=0`);
  check("host 加入后轮询收到待投 offer+ice，from/payload 形状可直接喂 WebRTC", () => {
    assert.equal(hostPoll.status, 200);
    assert.deepEqual(hostPoll.body.signals.map((s) => s.type),
      ["offer", "ice", "ice"]);
    assert.ok(hostPoll.body.signals.every((s) => s.from === micId));
    assert.ok(hostPoll.body.signals.every((s) => s.fromRole === "mic"));
    assert.deepEqual(hostPoll.body.signals[0].payload, offerPayload);
    assert.deepEqual(hostPoll.body.signals[1].payload, icePayload);
    assert.deepEqual(hostPoll.body.signals[2].payload, iceEndPayload);
  });

  // host 回 answer + ice + 候选结束，定向 mic memberId
  const answerPayload = { type: "answer", sdp: "v=0 fake-host-answer-sdp" };
  const hostIcePayload = {
    candidate: "candidate:1 1 udp 2130706431 192.168.1.2 62000 typ host",
    sdpMid: "0", sdpMLineIndex: 0, usernameFragment: "wxyz",
  };
  const answer = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: host.body.memberToken, to: micId,
    type: "answer", payload: answerPayload,
  });
  const hostIce = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: host.body.memberToken, to: micId,
    type: "ice", payload: hostIcePayload,
  });
  const hostIceEnd = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: host.body.memberToken, to: micId,
    type: "ice", payload: iceEndPayload,
  });
  assert.equal(answer.status, 201);
  assert.equal(hostIce.status, 201);
  assert.equal(hostIceEnd.status, 201);

  const micPoll = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${micToken}&since=0`);
  check("mic 轮询收到定向 answer+ice+候选结束，不收自己发出的 offer/ice", () => {
    assert.equal(micPoll.status, 200);
    assert.deepEqual(micPoll.body.signals.map((s) => s.type),
      ["answer", "ice", "ice"]);
    assert.deepEqual(micPoll.body.signals[0].payload, answerPayload);
    assert.deepEqual(micPoll.body.signals[1].payload, hostIcePayload);
    assert.deepEqual(micPoll.body.signals[2].payload, iceEndPayload);
    assert.ok(micPoll.body.nextSince >= hostIceEnd.body.signal.seq);
  });
  const guestPoll = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${guest.body.memberToken}&since=0`);
  check("另一客人隔离：收不到 mic/host 的定向 WebRTC 信令", () => {
    assert.equal(guestPoll.status, 200);
    assert.equal(guestPoll.body.signals.length, 0);
  });
  const micPollAgain = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${micToken}&since=${micPoll.body.nextSince}`);
  check("mic since 游标增量：无新信令空数组、nextSince 不回退", () => {
    assert.equal(micPollAgain.body.signals.length, 0);
    assert.equal(micPollAgain.body.nextSince, micPoll.body.nextSince);
  });

  // mic 挂断 bye{reason:hangup} → host 收到
  const bye = await post(`/api/karaoke/rooms/${roomId}/signals`, {
    memberToken: micToken, to: "host", type: "bye",
    payload: { reason: "hangup" },
  });
  assert.equal(bye.status, 201);
  const hostPoll2 = await json(
    `/api/karaoke/rooms/${roomId}/signals?memberToken=${host.body.memberToken}&since=${hostPoll.body.nextSince}`);
  check("mic 挂断 bye 定向 host，payload.reason=hangup", () => {
    assert.deepEqual(hostPoll2.body.signals.map((s) => s.type), ["bye"]);
    assert.equal(hostPoll2.body.signals[0].from, micId);
    assert.deepEqual(hostPoll2.body.signals[0].payload, { reason: "hangup" });
  });
} finally {
  await stopServer(server?.child);
  rmSync(root, { recursive: true, force: true });
}
console.log(`\n${passed} checks passed`);
