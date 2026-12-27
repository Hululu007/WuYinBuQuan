#!/usr/bin/env node
/**
 * 服务端部署配置静态验证（零依赖，不实 build Docker、不拉镜像）。
 * 运行：node tools/compose-verify.mjs
 * 覆盖：
 *  - server/docker-compose.yml 结构（自带 YAML 子集解析：缩进 map/list/标量/行内 list）：
 *    services/build 上下文/ports 变量默认值/volumes（曲库卷无 :ro）/environment/
 *    healthcheck（busybox wget 探 /health）/日志轮转/TZ/restart/init/PUID-PGID；
 *  - server/Dockerfile 关键项（node:24-alpine、ffmpeg+tzdata、只拷 server/src、无 USER）；
 *  - server/.env.example 覆盖 server/src 代码实际读取的全部 env
 *    （process.env.X / env.X / envInt("X") 三种读法扫描），且 compose 里
 *    ${VAR:-默认} 引用的每个变量都在 .env.example 有交代；
 *  - docs/deploy.md 与两份 README 的部署关键词（群晖/威联通/首次启动/开放模式警告等）。
 * 注意：本脚本只做静态断言，Docker 镜像是否真能 build 需在 NAS/CI 上实跑确认。
 */
import assert from "node:assert";
import { readFileSync, readdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const read = (rel) => readFileSync(join(root, rel), "utf8");

let passed = 0;
const check = (name, fn) => {
  fn();
  passed++;
  console.log(`ok - ${name}`);
};

// ---------------------------------------------------------------------------
// YAML 子集解析：只支持本仓库 compose 用到的形状（缩进 map、"- " list、
// 标量、行内 [a, b] list、单/双引号、整行与行尾注释）。够用且零依赖；
// compose 若引入锚点/多行字符串等新语法，这里会解析失败并暴露出来。
// ---------------------------------------------------------------------------
function stripComment(line) {
  let quote = null;
  for (let i = 0; i < line.length; i++) {
    const ch = line[i];
    if (quote) {
      if (ch === quote) quote = null;
    } else if (ch === '"' || ch === "'") {
      quote = ch;
    } else if (ch === "#" && (i === 0 || /\s/.test(line[i - 1]))) {
      return line.slice(0, i).replace(/\s+$/, "");
    }
  }
  return line.replace(/\s+$/, "");
}

function parseScalar(raw) {
  const s = raw.trim();
  if (s.startsWith("[") && s.endsWith("]")) {
    const inner = s.slice(1, -1).trim();
    if (!inner) return [];
    // 行内 list 元素为带引号字符串，按引号外逗号切分
    const parts = [];
    let cur = "";
    let quote = null;
    for (const ch of inner) {
      if (quote) {
        cur += ch;
        if (ch === quote) quote = null;
      } else if (ch === '"' || ch === "'") {
        quote = ch;
        cur += ch;
      } else if (ch === ",") {
        parts.push(cur);
        cur = "";
      } else {
        cur += ch;
      }
    }
    if (cur.trim()) parts.push(cur);
    return parts.map((p) => parseScalar(p));
  }
  if (
    (s.startsWith('"') && s.endsWith('"')) ||
    (s.startsWith("'") && s.endsWith("'"))
  ) {
    return s.slice(1, -1);
  }
  return s;
}

function parseYamlSubset(text) {
  const lines = [];
  for (const rawLine of text.split("\n")) {
    const line = stripComment(rawLine);
    if (!line.trim()) continue;
    const indent = line.length - line.trimStart().length;
    assert.ok(!line.includes("\t"), `YAML 不应含 tab 缩进: ${rawLine}`);
    lines.push({ indent, content: line.trim() });
  }
  let pos = 0;
  function parseBlock(indent) {
    assert.ok(pos < lines.length, "YAML 意外结束");
    if (lines[pos].content.startsWith("- ")) {
      const list = [];
      while (
        pos < lines.length &&
        lines[pos].indent === indent &&
        lines[pos].content.startsWith("- ")
      ) {
        list.push(parseScalar(lines[pos].content.slice(2)));
        pos++;
      }
      return list;
    }
    const map = {};
    while (pos < lines.length && lines[pos].indent === indent) {
      const { content } = lines[pos];
      const colon = content.indexOf(":");
      assert.ok(colon > 0, `YAML map 行缺冒号: ${content}`);
      const key = content.slice(0, colon).trim();
      const rest = content.slice(colon + 1).trim();
      pos++;
      if (rest) {
        map[key] = parseScalar(rest);
      } else if (pos < lines.length && lines[pos].indent > indent) {
        map[key] = parseBlock(lines[pos].indent);
      } else {
        map[key] = null;
      }
    }
    return map;
  }
  const doc = parseBlock(0);
  assert.equal(pos, lines.length, "YAML 有未解析的行（语法超出子集？）");
  return doc;
}

// ---------------------------------------------------------------------------
// 读入被测文件
// ---------------------------------------------------------------------------
const composeText = read("server/docker-compose.yml");
const compose = parseYamlSubset(composeText);
const svc = compose?.services?.["music-fusion"];
const dockerfile = read("server/Dockerfile");
const envExample = read("server/.env.example");
const deployDoc = read("docs/deploy.md");
const rootReadme = read("README.md");
const serverReadme = read("server/README.md");

// .env.example 里出现的变量名（生效行与注释行都算已交代）
const envExampleKeys = new Set(
  [...envExample.matchAll(/^#?\s*([A-Z][A-Z0-9_]*)=/gm)].map((m) => m[1]),
);

// server/src 代码实际读取的 env：process.env.X / env.X（形参透传）/ envInt("X")
function collectCodeEnv(dir) {
  const names = new Set();
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const path = join(dir, entry.name);
    if (entry.isDirectory()) {
      for (const n of collectCodeEnv(path)) names.add(n);
    } else if (entry.name.endsWith(".ts")) {
      const src = readFileSync(path, "utf8");
      for (const m of src.matchAll(/process\.env\.([A-Z][A-Z0-9_]*)/g)) names.add(m[1]);
      for (const m of src.matchAll(/\benv\.([A-Z][A-Z0-9_]*)/g)) names.add(m[1]);
      for (const m of src.matchAll(/envInt\("([A-Z][A-Z0-9_]*)"/g)) names.add(m[1]);
    }
  }
  return names;
}
const codeEnv = collectCodeEnv(join(root, "server", "src"));

// ---------------------------------------------------------------------------
// compose 结构断言
// ---------------------------------------------------------------------------
check("compose 服务与构建：单服务、上下文仓库根、本地镜像名", () => {
  assert.ok(svc, "缺 services.music-fusion");
  assert.deepEqual(Object.keys(compose.services), ["music-fusion"]);
  assert.equal(svc.build.context, "..", "构建上下文须为仓库根目录");
  assert.equal(svc.build.dockerfile, "server/Dockerfile");
  assert.equal(svc.image, "music-fusion-server:local", "应为本地 build 镜像名，不冒充仓库镜像");
  assert.equal(svc.container_name, "music-fusion");
});

check("compose 运行策略：restart/init/PUID-PGID 身份", () => {
  assert.equal(svc.restart, "unless-stopped");
  assert.equal(svc.init, "true", "init 转发 SIGTERM（node PID1 无 handler）");
  assert.equal(svc.user, "${PUID:-0}:${PGID:-0}", "默认 root 兼容旧版，可切曲库属主");
});

check("compose 端口：宿主机端口可调、容器内固定 8787", () => {
  assert.deepEqual(svc.ports, ["${MUSIC_FUSION_PORT:-8787}:8787"]);
});

check("compose 卷：数据/曲库宿主机路径可调，曲库卷无 :ro", () => {
  assert.deepEqual(svc.volumes, [
    "${DATA_DIR_HOST:-./data}:/data",
    "${MUSIC_DIR_HOST:-./music}:/music",
  ]);
  for (const v of svc.volumes) assert.ok(!v.includes(":ro"), `卷不应只读: ${v}`);
  assert.ok(composeText.includes("必须可写"), "注释须写清曲库卷必须可写");
  assert.ok(composeText.includes("备份"), "注释须提醒数据卷备份");
});

check("compose 环境：容器内固定值 + TZ + 管理员引导透传", () => {
  const env = svc.environment;
  assert.equal(env.PORT, "8787");
  assert.equal(env.DATA_DIR, "/data");
  assert.equal(env.MUSIC_DIR, "/music");
  assert.equal(env.TZ, "${TZ:-Asia/Shanghai}");
  assert.equal(env.SUBSONIC_USER, "${SUBSONIC_USER:-}");
  assert.equal(env.SUBSONIC_PASSWORD, "${SUBSONIC_PASSWORD:-}");
  assert.ok(composeText.includes("开放模式"), "注释须警告开放模式");
});

check("compose 环境：调优项默认值与代码缺省一致且非空", () => {
  // 转码三项传空字符串会被代码读成 0（并发 0/缓存不限），默认值必须写死在 compose
  const expected = {
    TRANSCODE_CACHE_DIR: "${TRANSCODE_CACHE_DIR:-/music/.transcode-cache}",
    TRANSCODE_MAX_CONCURRENT: "${TRANSCODE_MAX_CONCURRENT:-2}",
    TRANSCODE_MAX_QUEUE: "${TRANSCODE_MAX_QUEUE:-4}",
    TRANSCODE_CACHE_MAX_MB: "${TRANSCODE_CACHE_MAX_MB:-1024}",
    FFMPEG_PATH: "${FFMPEG_PATH:-ffmpeg}",
    FFPROBE_PATH: "${FFPROBE_PATH:-ffprobe}",
    KARAOKE_ROOM_TTL_MS: "${KARAOKE_ROOM_TTL_MS:-7200000}",
    KARAOKE_RECORDING_MAX_BYTES: "${KARAOKE_RECORDING_MAX_BYTES:-67108864}",
    RADIO_RECORDING_MAX_DURATION_SEC: "${RADIO_RECORDING_MAX_DURATION_SEC:-21600}",
    RADIO_RECORDING_MAX_BYTES: "${RADIO_RECORDING_MAX_BYTES:-536870912}",
    RADIO_RECORDING_MAX_CONCURRENT: "${RADIO_RECORDING_MAX_CONCURRENT:-4}",
    RECOGNITION_MAX_BYTES: "${RECOGNITION_MAX_BYTES:-16777216}",
    RECOGNITION_MOCK_ENGINE: "${RECOGNITION_MOCK_ENGINE:-0}",
    RECOGNITION_ENGINE_COMMAND: "${RECOGNITION_ENGINE_COMMAND:-}",
    RECOGNITION_FPCALC_COMMAND: "${RECOGNITION_FPCALC_COMMAND:-fpcalc -json {file}}",
    ACOUSTID_API_KEY: "${ACOUSTID_API_KEY:-}",
    ACOUSTID_API_URL: "${ACOUSTID_API_URL:-}",
    RECOGNITION_ENGINE_TIMEOUT_MS: "${RECOGNITION_ENGINE_TIMEOUT_MS:-30000}",
    RECOGNITION_ENGINE_URL: "${RECOGNITION_ENGINE_URL:-}",
  };
  for (const [k, v] of Object.entries(expected)) {
    assert.equal(svc.environment[k], v, `${k} 默认值不符`);
  }
});

check("compose 健康检查：busybox wget 探 /health，带启动宽限", () => {
  const hc = svc.healthcheck;
  assert.ok(hc, "缺 healthcheck");
  assert.deepEqual(hc.test, [
    "CMD",
    "wget",
    "-q",
    "-O",
    "/dev/null",
    "http://127.0.0.1:8787/health",
  ]);
  assert.ok(!JSON.stringify(hc.test).includes("curl"), "alpine 镜像无 curl，须用 wget");
  assert.equal(hc.interval, "30s");
  assert.equal(hc.timeout, "5s");
  assert.equal(hc.retries, "3");
  assert.equal(hc.start_period, "60s", "启动先全量扫曲库，宽限期不可省");
});

check("compose 日志轮转：json-file 限大小与份数", () => {
  assert.equal(svc.logging.driver, "json-file");
  assert.equal(svc.logging.options["max-size"], "10m");
  assert.equal(svc.logging.options["max-file"], "3");
});

check("Dockerfile：alpine+ffmpeg+tzdata、只拷 server/src、无 USER", () => {
  assert.ok(dockerfile.includes("FROM node:24-alpine"));
  assert.ok(/apk add --no-cache ffmpeg tzdata/.test(dockerfile), "须装 ffmpeg 与 tzdata（TZ 生效）");
  assert.ok(dockerfile.includes("COPY server/src ./src"));
  assert.ok(dockerfile.includes('CMD ["node", "src/index.ts"]'));
  assert.ok(dockerfile.includes("EXPOSE 8787"));
  assert.ok(!/^USER\s/m.test(dockerfile), "不设 USER，身份由 compose PUID/PGID 决定");
});

// ---------------------------------------------------------------------------
// env 覆盖断言
// ---------------------------------------------------------------------------
check("代码 env 扫描非空且含识曲/K歌/电台/转码关键项", () => {
  const must = [
    "PORT", "DATA_DIR", "MUSIC_DIR", "SUBSONIC_USER", "SUBSONIC_PASSWORD",
    "TRANSCODE_CACHE_DIR", "TRANSCODE_MAX_CONCURRENT", "TRANSCODE_MAX_QUEUE",
    "TRANSCODE_CACHE_MAX_MB", "FFMPEG_PATH", "FFPROBE_PATH",
    "KARAOKE_ROOM_TTL_MS", "KARAOKE_RECORDING_MAX_BYTES",
    "RADIO_RECORDING_MAX_DURATION_SEC", "RADIO_RECORDING_MAX_BYTES",
    "RADIO_RECORDING_MAX_CONCURRENT",
    "RECOGNITION_MAX_BYTES", "RECOGNITION_MOCK_ENGINE",
    "RECOGNITION_ENGINE_COMMAND", "RECOGNITION_FPCALC_COMMAND",
    "ACOUSTID_API_KEY", "ACOUSTID_API_URL",
    "RECOGNITION_ENGINE_TIMEOUT_MS", "RECOGNITION_ENGINE_URL",
  ];
  for (const name of must) assert.ok(codeEnv.has(name), `代码扫描应发现 ${name}`);
});

check(".env.example 覆盖代码实际读取的全部 env", () => {
  const missing = [...codeEnv].filter((n) => !envExampleKeys.has(n));
  assert.deepEqual(missing, [], `.env.example 缺: ${missing.join(", ")}`);
});

check("compose environment 覆盖代码 env（PORT/DATA_DIR/MUSIC_DIR 容器内固定）", () => {
  const missing = [...codeEnv].filter((n) => !(n in svc.environment));
  assert.deepEqual(missing, [], `compose environment 缺: ${missing.join(", ")}`);
});

check("compose 引用的每个 ${VAR} 都在 .env.example 有交代", () => {
  const referenced = new Set(
    [...composeText.matchAll(/\$\{([A-Z][A-Z0-9_]*):-/g)].map((m) => m[1]),
  );
  assert.ok(referenced.size > 0);
  const missing = [...referenced].filter((n) => !envExampleKeys.has(n));
  assert.deepEqual(missing, [], `.env.example 缺 compose 变量: ${missing.join(", ")}`);
  for (const hostVar of ["MUSIC_FUSION_PORT", "MUSIC_DIR_HOST", "DATA_DIR_HOST", "PUID", "PGID", "TZ"]) {
    assert.ok(referenced.has(hostVar), `compose 应引用宿主机变量 ${hostVar}`);
  }
});

check(".env.example 无真实密码占位误导（管理员密码为注释示例）", () => {
  assert.ok(!/^SUBSONIC_PASSWORD=\S/m.test(envExample), "模板不应带生效的管理员密码");
  assert.ok(envExample.includes("开放模式"), "模板须警告开放模式");
});

// ---------------------------------------------------------------------------
// 文档关键词断言
// ---------------------------------------------------------------------------
check("docs/deploy.md：群晖/威联通/通用三种方式与本地 build 明示", () => {
  for (const kw of [
    "群晖", "Container Manager", "威联通", "Container Station",
    "docker compose", "没有预构建镜像", "本地构建",
    "/volume1/", "/share/",
  ]) {
    assert.ok(deployDoc.includes(kw), `deploy.md 缺关键词: ${kw}`);
  }
});

check("docs/deploy.md：首次启动全流程", () => {
  for (const kw of [
    "首次启动", "MUSIC_DIR_HOST", "up -d --build", "http://NAS_IP:8787/",
    "管理后台", "首个管理员", "开放模式", "App", "扫描曲库",
  ]) {
    assert.ok(deployDoc.includes(kw), `deploy.md 缺首次启动关键词: ${kw}`);
  }
});

check("docs/deploy.md：常见问题与安全提醒", () => {
  for (const kw of [
    "端口占用", "PUID", "权限", "扫不到", "防火墙",
    "反向代理", "HTTPS", "备份", ":ro",
  ]) {
    assert.ok(deployDoc.includes(kw), `deploy.md 缺常见问题关键词: ${kw}`);
  }
});

check("根 README 部署章节：三种方式 + 链到 docs/deploy.md", () => {
  for (const kw of [
    "服务端部署（可选）", "群晖", "Container Manager",
    "威联通", "Container Station", "docker compose",
    "docs/deploy.md", "没有发布到任何镜像仓库的预构建镜像",
  ]) {
    assert.ok(rootReadme.includes(kw), `README.md 缺关键词: ${kw}`);
  }
});

check("server/README 同步部署段并链到详细版", () => {
  for (const kw of ["docs/deploy.md", "MUSIC_DIR_HOST", "没有预构建镜像", "PUID"]) {
    assert.ok(serverReadme.includes(kw), `server/README.md 缺关键词: ${kw}`);
  }
});

console.log(`\nALL COMPOSE CHECKS PASSED (${passed})`);
