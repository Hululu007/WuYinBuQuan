#!/usr/bin/env node
/**
 * 二期 MV 下载入库 + ffprobe 可选接入验证（临时目录，随机端口，本地 mock 源）。
 * 运行：node tools/mv-download-verify.mjs
 * 覆盖：ffprobe 解析纯函数（mock JSON：时长/分辨率/编解码/音轨/attached_pic
 *       跳过/无视频流 null/坏 JSON null/quality 档位/offset 粗估边界）/
 *       probeMediaFile 缺失回落 null / target='mv' 下载→done 落
 *       Source(kind='mv') 挂指定 recordingId、/api/mv 元数据、stream 出流 /
 *       无 ffprobe 时插件声明兜底（duration/quality/hasAudioTrack/offset 粗估）/
 *       无 recordingId 按同名音频 stem 挂载 / 非法 target 与 mv 元数据 400 /
 *       本机有 ffmpeg 时真生成 mp4 下载后 ffprobe 探测字段落库。
 */
import assert from "node:assert";
import { spawn, spawnSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import {
  estimateOffsetMs,
  parseFfprobeJson,
  probeMediaFile,
  qualityFromHeight,
} from "../server/src/ffprobe.ts";

const here = dirname(fileURLToPath(import.meta.url));
const serverEntry = join(here, "..", "server", "src", "index.ts");

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

// ---- ffprobe 纯函数 ----
check("parseFfprobeJson：时长/分辨率/编解码/音轨/quality", () => {
  const probe = parseFfprobeJson(JSON.stringify({
    streams: [
      { codec_type: "video", codec_name: "h264", width: 1920, height: 1080, duration: "213.5" },
      { codec_type: "audio", codec_name: "aac", duration: "213.4" },
    ],
    format: { duration: "213.512" },
  }));
  assert.equal(probe.durationMs, 213512);
  assert.equal(probe.width, 1920);
  assert.equal(probe.height, 1080);
  assert.equal(probe.videoCodec, "h264");
  assert.equal(probe.audioCodec, "aac");
  assert.equal(probe.hasAudioTrack, true);
  assert.equal(probe.quality, "1080p");
});
check("parseFfprobeJson：attached_pic 跳过、无音轨、流时长兜底", () => {
  const probe = parseFfprobeJson(JSON.stringify({
    streams: [
      { codec_type: "video", codec_name: "mjpeg", width: 500, height: 500,
        disposition: { attached_pic: 1 } },
      { codec_type: "video", codec_name: "hevc", width: 1280, height: 720, duration: "60" },
    ],
    format: {},
  }));
  assert.equal(probe.videoCodec, "hevc");
  assert.equal(probe.hasAudioTrack, false);
  assert.equal(probe.durationMs, 60000);
  assert.equal(probe.quality, "720p");
});
check("parseFfprobeJson：无视频流/坏 JSON 回落 null", () => {
  assert.equal(parseFfprobeJson(JSON.stringify({
    streams: [{ codec_type: "audio", codec_name: "mp3" }], format: { duration: "10" },
  })), null);
  assert.equal(parseFfprobeJson("not json"), null);
  assert.equal(parseFfprobeJson("{}"), null);
});
check("qualityFromHeight 档位与 estimateOffsetMs 边界", () => {
  assert.equal(qualityFromHeight(2160), "4k");
  assert.equal(qualityFromHeight(720), "720p");
  assert.equal(qualityFromHeight(360), "360p");
  assert.equal(qualityFromHeight(undefined), undefined);
  assert.equal(estimateOffsetMs(200000, 205000), 5000);
  assert.equal(estimateOffsetMs(200000, 260000), null);
  assert.equal(estimateOffsetMs(undefined, 200000), null);
});
{
  const missing = await probeMediaFile("/nonexistent/file.mp4", {
    ffprobeBin: "/nonexistent/ffprobe-xyz",
  });
  check("probeMediaFile：ffprobe 缺失回落 null 不抛错", () => {
    assert.equal(missing, null);
  });
}

// ---- 服务端 MV 下载入库 ----
const root = mkdtempSync(join(tmpdir(), "music-fusion-mv-dl-verify-"));
const dataDir = join(root, "data");
const musicDir = join(root, "music");
mkdirSync(dataDir, { recursive: true });
mkdirSync(musicDir, { recursive: true });
// 已有音频：同名 stem 挂载与 recordingId 挂载目标
writeFileSync(join(musicDir, "林小满 - 山海.mp3"), Buffer.from("ID3-fake-audio-shanhai"));
writeFileSync(join(musicDir, "苏青 - 远方.mp3"), Buffer.from("ID3-fake-audio-yuanfang"));

const fakeMp4 = Buffer.alloc(30000, 7);
let realMp4 = null;
{
  const out = join(root, "real.mp4");
  const gen = spawnSync("ffmpeg", [
    "-v", "error", "-f", "lavfi", "-i", "testsrc=size=640x360:rate=10:duration=3",
    "-f", "lavfi", "-i", "sine=frequency=440:duration=3",
    "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", out,
  ], { timeout: 30000 });
  if (gen.status === 0 && existsSync(out)) realMp4 = readFileSync(out);
}

const mock = createServer((req, res) => {
  if (req.url === "/mv/fake") {
    res.writeHead(200, { "content-type": "video/mp4", "content-length": fakeMp4.length });
    res.end(fakeMp4);
  } else if (req.url === "/mv/real" && realMp4) {
    res.writeHead(200, { "content-type": "video/mp4", "content-length": realMp4.length });
    res.end(realMp4);
  } else {
    res.writeHead(404); res.end();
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
    let stdout = ""; let stderr = "";
    const timer = setTimeout(() => {
      child.kill("SIGKILL");
      reject(new Error(`server start timeout\n${stdout}\n${stderr}`));
    }, 15000);
    child.stdout.on("data", (chunk) => {
      stdout += chunk;
      const match = /listening on :(\d+)/.exec(stdout);
      if (match) {
        clearTimeout(timer);
        resolvePromise({ child, base: `http://127.0.0.1:${match[1]}` });
      }
    });
    child.stderr.on("data", (c) => { stderr += c; });
    child.on("exit", (code) => {
      clearTimeout(timer);
      reject(new Error(`server exited early code=${code}\n${stdout}\n${stderr}`));
    });
  });
}
async function stopServer(child) {
  if (child.exitCode !== null) return;
  child.kill("SIGTERM");
  await Promise.race([
    new Promise((r) => child.on("exit", r)),
    sleep(3000).then(() => child.kill("SIGKILL")),
  ]);
}
async function waitTask(base, id) {
  for (let i = 0; i < 100; i++) {
    const body = await (await fetch(`${base}/api/downloads/${id}`)).json();
    if (body.task?.status === "done" || body.task?.status === "failed") return body.task;
    await sleep(100);
  }
  throw new Error(`task ${id} timeout`);
}
const postDownload = async (base, payload) => {
  const res = await fetch(`${base}/api/downloads`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload),
  });
  return { status: res.status, body: await res.json() };
};

let server;
try {
  // 第一轮：ffprobe 缺失，插件声明兜底
  server = await startServer({ FFPROBE_PATH: "/nonexistent/ffprobe-xyz" });
  const { base } = server;
  const library = await (await fetch(`${base}/api/library`)).json();
  const shanhai = library.recordings.find((r) => r.title === "山海");
  assert.ok(shanhai, "山海音频应已扫描入库");

  const created = await postDownload(base, {
    target: "mv",
    url: `${mockBase}/mv/fake`,
    title: "山海",
    artists: ["林小满"],
    recordingId: shanhai.id,
    songDurationMs: 200000,
    mv: {
      pluginId: "mock-plugin", platformMvId: "mv-1", durationMs: 205000,
      quality: "720p", hasAudioTrack: true, alignConfidence: 0.9,
    },
  });
  check("POST target=mv 创建任务 201 且 target 回显", () => {
    assert.equal(created.status, 201);
    assert.equal(created.body.task.target, "mv");
  });
  const task = await waitTask(base, created.body.task.id);
  check("MV 任务 done：recordingId 挂指定首、sourceId 落库", () => {
    assert.equal(task.status, "done", JSON.stringify(task));
    assert.equal(task.recordingId, shanhai.id);
    assert.ok(task.sourceId);
  });
  const mvDetail = await (await fetch(`${base}/api/mv/${shanhai.id}`)).json();
  check("/api/mv 元数据：声明兜底 duration/quality/hasAudioTrack/offset 粗估 5000", () => {
    assert.equal(mvDetail.recording.mvSources.length, 1);
    const src = mvDetail.recording.mvSources[0];
    assert.equal(src.id, task.sourceId);
    assert.equal(src.kind, "mv");
    assert.equal(src.durationMs, 205000);
    assert.equal(src.quality, "720p");
    assert.equal(src.hasAudioTrack, true);
    assert.equal(src.offsetMs, 5000);
    assert.equal(src.alignConfidence, 0.9);
    assert.ok(src.streamUrl.startsWith("/api/mv/stream/"));
    assert.equal(mvDetail.recording.hasAvailableNasAudio, true);
  });
  const streamRes = await fetch(`${base}${mvDetail.recording.mvSources[0].streamUrl}`);
  const streamBytes = Buffer.from(await streamRes.arrayBuffer());
  check("MV stream 出流字节一致", () => {
    assert.equal(streamRes.status, 200);
    assert.ok(streamBytes.equals(fakeMp4));
  });
  check("MV 文件落 downloads 同名 stem", () => {
    assert.ok(existsSync(join(musicDir, "downloads", "林小满 - 山海.mp4")));
  });

  // 无 recordingId：同名音频 stem 挂载（远方）
  const created2 = await postDownload(base, {
    target: "mv", url: `${mockBase}/mv/fake`,
    title: "远方", artists: ["苏青"],
  });
  const task2 = await waitTask(base, created2.body.task.id);
  const yuanfang = library.recordings.find((r) => r.title === "远方");
  check("无 recordingId 按同名音频 stem 挂载", () => {
    assert.equal(task2.status, "done", JSON.stringify(task2));
    assert.equal(task2.recordingId, yuanfang.id);
  });

  const badTarget = await postDownload(base, {
    target: "device", url: `${mockBase}/mv/fake`, title: "x", artists: [],
  });
  const badMeta = await postDownload(base, {
    target: "mv", url: `${mockBase}/mv/fake`, title: "x", artists: [],
    mv: { durationMs: "long" },
  });
  check("非法 target / mv 元数据 400", () => {
    assert.equal(badTarget.status, 400);
    assert.equal(badMeta.status, 400);
  });
  await stopServer(server.child);
  server = null;

  // 第二轮：真 ffprobe（本机有 ffmpeg 时）探测落库
  if (realMp4) {
    server = await startServer();
    const created3 = await postDownload(server.base, {
      target: "mv", url: `${mockBase}/mv/real`,
      title: "探测歌", artists: ["测试歌手"], songDurationMs: 2000,
    });
    const task3 = await waitTask(server.base, created3.body.task.id);
    const detail3 = await (await fetch(
      `${server.base}/api/mv/${task3.recordingId}`)).json();
    check("真 ffprobe 探测：时长/分辨率/编解码/音轨/quality/offset 落库", () => {
      assert.equal(task3.status, "done", JSON.stringify(task3));
      const src = detail3.recording.mvSources[0];
      assert.ok(src.durationMs >= 2500 && src.durationMs <= 4000, `durationMs=${src.durationMs}`);
      assert.equal(src.width, 640);
      assert.equal(src.height, 360);
      assert.equal(src.videoCodec, "h264");
      assert.equal(src.audioCodec, "aac");
      assert.equal(src.hasAudioTrack, true);
      assert.equal(src.quality, "360p");
      assert.ok(Math.abs(src.offsetMs - (src.durationMs - 2000)) <= 1);
    });
    await stopServer(server.child);
    server = null;
  } else {
    console.log("skip - 本机无 ffmpeg，跳过真 ffprobe 探测用例");
  }
} finally {
  if (server) await stopServer(server.child);
  mock.close();
  rmSync(root, { recursive: true, force: true });
}
console.log(`\nALL MV DOWNLOAD CHECKS PASSED (${passed})`);
