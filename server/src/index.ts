/**
 * 服务端入口（一期最小可跑版本，零运行时依赖，只用 node 内置模块）。
 * 职责：曲库扫描、流式播放（Range）、Subsonic 子集 API、健康检查、
 *       下载入库任务（POST /api/downloads，串行队列）、
 *       同步 API（/api/auth/login、/api/sync/push|pull、/api/sync）、
 *       转码骨架（GET /api/transcode/:sourceId，逻辑在 transcode.ts）、
 *       结构化逐字歌词（GET/PUT /api/lyrics/:recordingId，逻辑在 lyrics.ts）、
 *       Web 管理后台（GET / 与 /admin 内嵌单页 + GET /api/admin/overview 只读统计；
 *       页面壳公开，overview 需 admin 角色）+ Web 播放子集（GET /player 内嵌页，
 *       audio 元素走 /api/stream、歌词走 /api/lyrics、搜索走 /api/library/search、
 *       MV 区走 /api/mv 列表 + video 元素播 /api/mv/stream，与当前歌曲进度
 *       同步示意：同 Recording 对齐 offsetMs、漂移 >0.8s 校正、可选静音
 *       歌曲、退出接回）、
 *       多用户（/api/users CRUD + 角色校验，存储层在 users.ts；后台页含
 *       用户管理区，admin 可见）、曲库健康与匹配确认队列
 *       （GET /api/admin/library-health、/api/admin/match-queue*，
 *       逻辑在 library-admin.ts；同步 push 低置信自动入队）、
 *       插件清单（/api/plugins*，逻辑在 plugins.ts；本体客户端执行、
 *       服务端只存清单同步，后台页含插件清单区）、标签提取接口层（metadata.ts：
 *       music-metadata 可选依赖动态加载 + 文件名解析兜底增强）、
 *       二期 MV（扫描同目录同名视频挂同一 Recording 入 kind='mv' 来源，
 *       MV 下载入库 target='mv' + ffprobe 可选探测喂 offset 粗估，逻辑在 ffprobe.ts，
 *       GET /api/mv[/:recordingId] 列表/单曲来源、GET /api/mv/stream/:sourceId
 *       Range 流；与 library/stream 同为只读放行）、
 *       三期 K 歌手机无线麦信令（/api/karaoke/rooms* 建房/扫码加入/
 *       SDP·ICE·点歌信令普通轮询转发/心跳，逻辑在 signaling.ts；
 *       房间内存态不落库，建房走 requireAuth、客人凭会话令牌加入）+
 *       扫码点歌手机页（GET /karaoke/join 内嵌页，逻辑在
 *       karaoke-join-page.ts：搜 NAS 曲库/手动点歌经 queue 信令发
 *       host、轮询收 ack/state 渲染队列）+ 手机无线麦 WebRTC 页
 *       （GET /karaoke/mic 内嵌页，逻辑在 karaoke-mic-page.ts：
 *       mic 角色加入、getUserMedia 采集、offer/answer/ice 经信令
 *       与电视 host 交换，须 HTTPS 安全上下文）+ K 歌录音管理
 *       （/api/karaoke/recordings* 原始音频上传/列表/流/改名/删除，
 *       逻辑在 recordings.ts，文件落 DATA_DIR/karaoke-recordings，
 *       私人数据要求登录、admin 可管全部）+ 电台定时录制
 *       （/api/radio/recordings* 立即/定时拉流存文件/列表/流/停止/
 *       删除，逻辑在 radio-recordings.ts，文件落
 *       DATA_DIR/radio-recordings，PLS/M3U 一层解析、ICY 去交织，
 *       HLS 明确不支持，私人数据要求登录、admin 可管全部）+
 *       听歌识曲骨架（/api/recognition* 片段上传/列表/状态/删除/
 *       引擎状态，逻辑在 recognition.ts，文件落 DATA_DIR/recognition，
 *       与电台当前曲识别共用一条链 source=radio；默认无引擎任务落
 *       unconfigured 明示不伪造，mock 引擎 env 开关默认关、
 *       虚构结果标注 mock，私人数据要求登录、admin 可管全部）。
 * 客户端独立模式不依赖本服务；连接后启用 NAS 曲库与跨端同步。
 *
 * 运行方式：
 *   node src/index.ts        # Node >= 22.6 type stripping 直跑（本文件只用可擦除类型语法；Docker 用 Node 24）
 *   npm run build && npm start   # tsc 编译到 dist/ 后运行（可选，Docker 不再走此路）
 * 环境变量：PORT（默认 8787，0=随机端口）、DATA_DIR（默认 ./data）、
 *           MUSIC_DIR（默认 ./music，下载入库写 MUSIC_DIR/downloads，须可写）、
 *           SUBSONIC_USER / SUBSONIC_PASSWORD（管理员引导账号：设置后启动时确保该
 *           账号为 admin 且有密码哈希（仅空哈希时写入，改密后 env 不再覆盖）；
 *           未设置且库内无密码账号时为开放模式（login 接受任意账号、接口放行），
 *           此时首个管理员可经 POST /api/users 自助创建，创建后鉴权自动开启）、
 *           KARAOKE_ROOM_TTL_MS（K 歌信令房间 TTL，默认 2 小时，非法值回落默认）、
 *           KARAOKE_RECORDING_MAX_BYTES（K 歌录音上传上限，默认 64MB）、
 *           RADIO_RECORDING_MAX_DURATION_SEC（电台录制单条时长上限秒，默认 21600=6h）、
 *           RADIO_RECORDING_MAX_BYTES（电台录制单文件上限，默认 512MB，超限截断保留）、
 *           RADIO_RECORDING_MAX_CONCURRENT（电台录制并发上限，默认 4）、
 *           RECOGNITION_MAX_BYTES（识曲片段上传上限，默认 16MB）、
 *           RECOGNITION_MOCK_ENGINE（=1 开 mock 虚构识曲引擎，默认关）、
 *           RECOGNITION_ENGINE_COMMAND（本地命令识曲引擎模板，
 *           argv 无 shell 执行，{file} 占位临时片段文件，stdout
 *           JSON 一步候选或 fpcalc 指纹形状；优先级
 *           mock > AcoustID > command > URL）、
 *           RECOGNITION_FPCALC_COMMAND（AcoustID 专用指纹命令
 *           模板，优先于 ENGINE_COMMAND，缺省复用后者）、
 *           ACOUSTID_API_KEY（用户自备 AcoustID key，永不回显；
 *           与指纹命令同设启用 /v2/lookup 查库，单独设缺指纹
 *           命令落 unconfigured 明示）、
 *           ACOUSTID_API_URL（AcoustID 端点覆盖，测试/mock 用，
 *           缺省 https://api.acoustid.org/v2/lookup）、
 *           RECOGNITION_ENGINE_TIMEOUT_MS（命令/查库超时，默认
 *           30000，100..600000 外回落默认）、
 *           RECOGNITION_ENGINE_URL（HTTP 识曲引擎预留配置，
 *           适配器未实现前不实际调用、引擎状态明示未生效，
 *           仅设 URL 时任务落 unconfigured）。
 */
import { createServer } from "node:http";
import type { IncomingMessage, ServerResponse } from "node:http";
import { createHash, createHmac, randomUUID, timingSafeEqual } from "node:crypto";
import {
  createReadStream,
  createWriteStream,
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  realpathSync,
  renameSync,
  rmSync,
  statSync,
} from "node:fs";
import { basename, dirname, extname, join, relative, resolve, sep } from "node:path";
import { fileURLToPath } from "node:url";
import { DatabaseSync } from "node:sqlite";
// .ts 扩展名 import：Node type stripping 直跑必需；tsc build 靠
// tsconfig 的 rewriteRelativeImportExtensions 改写为 .js。
import { handleTranscode, pruneTranscodeCache } from "./transcode.ts";
import { hashFile, matchDuplicate } from "./dedup.ts";
import type { DedupCandidate } from "./dedup.ts";
import { handleGetLyrics, handlePutLyrics, plainLyricsFor, storeLyrics } from "./lyrics.ts";
import {
  countAdmins,
  createUser,
  getUserById,
  getUserByUsername,
  hasPasswordAdmin,
  hasPasswordUser,
  hashPassword,
  listUsers,
  userView,
  validateCreateUser,
  verifyPassword,
} from "./users.ts";
import type { UserRole, UserView } from "./users.ts";
import { extractTags, parseFilenameMetadata, persistCoverArt } from "./metadata.ts";
import {
  confirmMatch,
  enqueueMatchCandidate,
  libraryHealth,
  listMatchQueue,
  matchReasons,
  rejectMatch,
} from "./library-admin.ts";
import type {
  LibraryAdminContext,
  MatchAlternative,
  MatchCandidate,
  MatchReason,
} from "./library-admin.ts";
import {
  deletePlugin,
  listPlugins,
  registerPlugin,
  updatePlugin,
} from "./plugins.ts";
import type { PluginsContext } from "./plugins.ts";
import { estimateOffsetMs, probeMediaFile } from "./ffprobe.ts";
import {
  authenticateKaraokeMember,
  closeKaraokeRoom,
  createKaraokeRoom,
  createSignalingStore,
  getKaraokeRoom,
  heartbeatKaraokeRoom,
  joinKaraokeRoom,
  pollKaraokeSignals,
  postKaraokeSignal,
} from "./signaling.ts";
import { KARAOKE_JOIN_HTML } from "./karaoke-join-page.ts";
import { MIN_CLIENT_VERSION, SERVER_BUILD_TIME, SERVER_COMMIT, SERVER_FIX, SERVER_VERSION } from "./version.ts";
import { KARAOKE_MIC_HTML } from "./karaoke-mic-page.ts";
import { MINI_PLAYER_HTML } from "./mini-player-page.ts";
import {
  KARAOKE_RECORDING_MAX_BYTES,
  deleteRecording,
  ensureRecordingsDir,
  getRecording,
  insertRecording,
  listRecordings,
  parseRecordingUploadMeta,
  recordingFilePath,
  recordingStreamTarget,
  updateRecording,
} from "./recordings.ts";
import type { RecordingsContext } from "./recordings.ts";
import {
  createRadioRecording,
  deleteRadioRecording,
  getRadioRecording,
  listRadioRecordings,
  radioRecordingLimitsFromEnv,
  radioRecordingStreamTarget,
  recoverRadioRecordings,
  stopRadioRecording,
} from "./radio-recordings.ts";
import type { RadioRecordingsContext } from "./radio-recordings.ts";
import {
  deleteRecognitionTask,
  ensureRecognitionDir,
  getRecognitionTask,
  insertRecognitionTask,
  listRecognitionTasks,
  parseRecognitionUploadMeta,
  recognitionFilePath,
  recognitionMaxBytesFromEnv,
  recoverRecognitionTasks,
  resolveRecognitionEngine,
  scheduleRecognitionTask,
  warmupNeteaseAfp,
} from "./recognition.ts";
import type { RecognitionContext } from "./recognition.ts";

const port = Number(process.env.PORT ?? 8787);
const dataDir = resolve(process.env.DATA_DIR ?? "./data");
const musicDir = resolve(process.env.MUSIC_DIR ?? "./music");
const subsonicUser = process.env.SUBSONIC_USER ?? "";
const subsonicPassword = process.env.SUBSONIC_PASSWORD ?? "";
// fix257小修 NAS 自定义搜索推荐词：站长在 env 定制专题词
// （热门歌曲/榜单推荐/自主专题等），逗号/顿号/分号分隔，
// 客户端搜索框下以「专题·词」胶囊展示，点词直接搜
const searchSuggestWords = [...new Set(
  (process.env.SEARCH_SUGGEST_WORDS ?? "")
    .split(/[,，、;；\n]/).map((w) => w.trim()).filter(Boolean),
)].slice(0, 50);
// 三期 K 歌信令房间（内存态，重启失效，见 signaling.ts 文件头）
const karaokeSignaling = createSignalingStore({
  ttlMs: Number(process.env.KARAOKE_ROOM_TTL_MS) || undefined,
});

const AUDIO_EXTENSIONS = new Set([".mp3", ".flac", ".m4a", ".ogg", ".wav", ".aac", ".opus"]);
const CONTENT_TYPES: Record<string, string> = {
  ".mp3": "audio/mpeg",
  ".flac": "audio/flac",
  ".m4a": "audio/mp4",
  ".ogg": "audio/ogg",
  ".wav": "audio/wav",
  ".aac": "audio/aac",
  ".opus": "audio/opus",
};
// 二期 MV：视频文件入 sources(kind='mv')，扩展名与音频集不相交，
// 同一文件不会被两边重复收录。
const VIDEO_EXTENSIONS = new Set([".mp4", ".mkv", ".webm", ".mov", ".m4v", ".ts"]);
const VIDEO_CONTENT_TYPES: Record<string, string> = {
  ".mp4": "video/mp4",
  ".mkv": "video/x-matroska",
  ".webm": "video/webm",
  ".mov": "video/quicktime",
  ".m4v": "video/x-m4v",
  ".ts": "video/mp2t",
};

type Row = Record<string, unknown>;

function hashId(prefix: string, value: string): string {
  return prefix + createHash("sha256").update(value).digest("hex").slice(0, 24);
}

function nowIso(): string {
  return new Date().toISOString();
}

// ---------------------------------------------------------------------------
// 数据库初始化：建 DATA_DIR，执行 schema.sql（兼容 src 直跑与 dist 运行两种布局）
// ---------------------------------------------------------------------------
function findSchemaSql(): string {
  const here = dirname(fileURLToPath(import.meta.url));
  const candidates = [
    join(here, "db", "schema.sql"), // src/index.ts 直跑
    join(here, "..", "src", "db", "schema.sql"), // dist/index.js 运行，仓库内布局
    join(here, "..", "..", "src", "db", "schema.sql"),
    resolve("src", "db", "schema.sql"), // cwd 为 server/ 时兜底
  ];
  for (const candidate of candidates) {
    if (existsSync(candidate)) return candidate;
  }
  throw new Error(`schema.sql not found, tried: ${candidates.join(", ")}`);
}

mkdirSync(dataDir, { recursive: true });
const db = new DatabaseSync(join(dataDir, "library.db"));
db.exec(readFileSync(findSchemaSql(), "utf8"));

// ---------------------------------------------------------------------------
// 旧库幂等迁移：schema.sql 的 CREATE TABLE IF NOT EXISTS 不会给旧表补列，
// 这里按 PRAGMA table_info 检查后 ALTER，保证已有 data 目录可直接升级。
// sync_seq=0 表示尚未分配服务端序号，启动时统一回填，首次 pull(cursor=0) 能拿到存量数据。
// ---------------------------------------------------------------------------
const SYNC_TABLES = ["recordings", "sources", "playlists", "favorites", "play_history"] as const;

function ensureColumns(table: string, columns: Record<string, string>): void {
  const existing = new Set(
    (db.prepare(`PRAGMA table_info(${table})`).all() as Row[]).map((r) => String(r.name)),
  );
  for (const [name, ddl] of Object.entries(columns)) {
    if (!existing.has(name)) db.exec(`ALTER TABLE ${table} ADD COLUMN ${name} ${ddl}`);
  }
}

for (const table of SYNC_TABLES) {
  ensureColumns(table, {
    deleted: "INTEGER NOT NULL DEFAULT 0",
    version: "INTEGER NOT NULL DEFAULT 1",
    sync_seq: "INTEGER NOT NULL DEFAULT 0",
  });
}
ensureColumns("favorites", { updated_at: "TEXT" });
// 标签提取年份列（旧库补列；新库 schema.sql 已含）
ensureColumns("recordings", { year: "INTEGER" });
// 插件清单扩展列（旧库补列；新库 schema.sql 已含）
ensureColumns("plugins", {
  author: "TEXT",
  description: "TEXT",
  source_url: "TEXT",
});
// 二期 MV 来源元数据列（旧库补列；新库 schema.sql 已含）
ensureColumns("sources", {
  width: "INTEGER",
  height: "INTEGER",
  video_codec: "TEXT",
  audio_codec: "TEXT",
  has_audio_track: "INTEGER",
  duration_ms: "INTEGER",
  offset_ms: "INTEGER",
  align_confidence: "REAL",
  // fix48 内容哈希去重列（旧库补列；新库 schema.sql 已含）
  content_hash: "TEXT",
});
// MV 下载入库列（旧库补列；存量任务 target 回落 'nas'）
ensureColumns("download_tasks", {
  target: "TEXT NOT NULL DEFAULT 'nas'",
  meta_json: "TEXT",
  source_id: "TEXT",
  // fix88 音频下载实际音质档记录（客户端取链档位，旧任务为空）
  quality: "TEXT",
});
for (const table of SYNC_TABLES) {
  db.exec(`CREATE INDEX IF NOT EXISTS idx_${table}_sync_seq ON ${table}(sync_seq)`);
}

// 电台定时录制（逻辑 radio-recordings.ts）：ctx 进程级单例，启动恢复
// scheduled 定时器/逾期开录/recording 中断收尾（见该文件头语义）。
const radioRecordingsCtx: RadioRecordingsContext = {
  db,
  recordingsDir: join(dataDir, "radio-recordings"),
  nowIso,
  limits: radioRecordingLimitsFromEnv(process.env),
};
{
  const recovered = recoverRadioRecordings(radioRecordingsCtx);
  if (
    recovered.rearmed + recovered.started + recovered.interrupted + recovered.missed >
    0
  ) {
    console.log(`radio recordings recover: ${JSON.stringify(recovered)}`);
  }
}

// 听歌识曲任务列（旧库补列；新库 schema.sql 已含，表本身靠
// CREATE TABLE IF NOT EXISTS 给旧库新建）
ensureColumns("recognition_tasks", {
  station_id: "TEXT",
  station_name: "TEXT",
  now_playing: "TEXT",
  radio_recording_id: "TEXT",
  engine: "TEXT",
  mock: "INTEGER NOT NULL DEFAULT 0",
  candidates_json: "TEXT NOT NULL DEFAULT '[]'",
  fingerprint: "TEXT",
  error_code: "TEXT",
  started_at: "TEXT",
  finished_at: "TEXT",
});

// 听歌识曲（逻辑 recognition.ts）：ctx 进程级单例，引擎按 env 解析
// （默认未配置明示），启动恢复 queued/running 任务重新入队。
const recognitionMaxBytes = recognitionMaxBytesFromEnv(process.env);
const recognitionEngine = resolveRecognitionEngine(
  process.env, recognitionMaxBytes);
const recognitionCtx: RecognitionContext = {
  db,
  recognitionDir: join(dataDir, "recognition"),
  nowIso,
  maxBytes: recognitionMaxBytes,
  engine: recognitionEngine.engine,
  engines: recognitionEngine.engines,
  engineStatus: recognitionEngine.status,
};
// fix250 识曲加载优化：启动预热 AFP wasm（单例缓存复用），
// 引擎状态启动解析一次缓存于 engineStatus，首轮不等待加载
warmupNeteaseAfp();
{
  const recovered = recoverRecognitionTasks(recognitionCtx);
  if (recovered > 0) {
    console.log(`recognition tasks recover: ${recovered}`);
  }
}

// 服务端同步序号：sync_meta 持久化计数器，与各表 sync_seq 取大者为起点，单调递增。
let syncSeqCounter = 0;
{
  let maxSeq = 0;
  for (const table of SYNC_TABLES) {
    const row = db.prepare(`SELECT COALESCE(MAX(sync_seq), 0) AS n FROM ${table}`).get() as Row;
    maxSeq = Math.max(maxSeq, Number(row.n));
  }
  const meta = db.prepare("SELECT value FROM sync_meta WHERE key = 'seq'").get() as Row | undefined;
  syncSeqCounter = Math.max(maxSeq, meta ? Number(meta.value) || 0 : 0);
}

function nextSyncSeq(): number {
  syncSeqCounter++;
  db.prepare(
    "INSERT INTO sync_meta (key, value) VALUES ('seq', ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value",
  ).run(String(syncSeqCounter));
  return syncSeqCounter;
}

// 回填存量行序号（旧库升级 / 任何 sync_seq=0 的行）
for (const table of SYNC_TABLES) {
  const rows = db.prepare(`SELECT rowid AS rid FROM ${table} WHERE sync_seq = 0 ORDER BY rowid`).all() as Row[];
  const update = db.prepare(`UPDATE ${table} SET sync_seq = ? WHERE rowid = ?`);
  for (const row of rows) update.run(nextSyncSeq(), Number(row.rid));
}

function ensureUser(id: string, username?: string): void {
  const ts = nowIso();
  db.prepare(
    `INSERT OR IGNORE INTO users (id, username, password_hash, role, created_at, updated_at)
     VALUES (?, ?, '', 'user', ?, ?)`,
  ).run(id, username && username.trim() ? username.trim() : id, ts, ts);
}
ensureUser("default");

// 管理员引导：SUBSONIC_PASSWORD 设置时确保引导账号为 admin。
// id 沿用旧占位口径 = username（存量同步 owner_id 不变）；
// 密码哈希仅在为空时写入，管理员经 API 改密后 env 不再覆盖。
if (subsonicPassword) {
  const adminName = subsonicUser || "admin";
  const existing = getUserByUsername(db, adminName);
  const ts = nowIso();
  if (!existing) {
    db.prepare(
      `INSERT INTO users (id, username, password_hash, role, created_at, updated_at)
       VALUES (?, ?, ?, 'admin', ?, ?)`,
    ).run(adminName, adminName, hashPassword(subsonicPassword), ts, ts);
  } else if (!String(existing.password_hash ?? "")) {
    db.prepare(
      "UPDATE users SET password_hash = ?, role = 'admin', updated_at = ? WHERE id = ?",
    ).run(hashPassword(subsonicPassword), ts, String(existing.id));
  } else if (String(existing.role) !== "admin") {
    db.prepare("UPDATE users SET role = 'admin', updated_at = ? WHERE id = ?")
      .run(ts, String(existing.id));
  }
}

// ---------------------------------------------------------------------------
// 曲库扫描
// ---------------------------------------------------------------------------
interface ScanResult {
  scanned: number;
  added: number;
  updated: number;
  markedUnavailable: number;
  totalRecordings: number;
  // 二期 MV 计数（向后兼容新增字段）：scanned/added/updated/
  // markedUnavailable 仍只计音频，MV 单独计，旧客户端不受影响。
  mvScanned: number;
  mvAdded: number;
  mvUpdated: number;
  mvMarkedUnavailable: number;
}

/** 文件名解析：走 metadata.ts 增强版（音轨号/年份/三段式），扫描热路径同步纯函数。 */
function parseFilename(relPath: string): {
  title: string;
  artists: string[];
  album: string | null;
  year: number | null;
} {
  const tags = parseFilenameMetadata(relPath);
  return {
    title: tags.title ?? relPath,
    artists: tags.artists,
    album: tags.album,
    year: tags.year,
  };
}

/** 一次遍历同时收音频与视频（MV），隐藏文件/目录与符号链接环口径不变。 */
function collectMediaFiles(
  dir: string,
  visitedDirs: Set<string>,
  audioOut: string[],
  videoOut: string[],
): void {
  let real: string;
  try {
    real = realpathSync(dir);
  } catch {
    return;
  }
  if (visitedDirs.has(real)) return; // 防符号链接环
  visitedDirs.add(real);
  let entries;
  try {
    entries = readdirSync(dir, { withFileTypes: true });
  } catch {
    return;
  }
  for (const entry of entries) {
    if (entry.name.startsWith(".")) continue;
    const full = join(dir, entry.name);
    let isDir = entry.isDirectory();
    let isFile = entry.isFile();
    if (entry.isSymbolicLink()) {
      try {
        const st = statSync(full);
        isDir = st.isDirectory();
        isFile = st.isFile();
      } catch {
        continue;
      }
    }
    if (isDir) {
      collectMediaFiles(full, visitedDirs, audioOut, videoOut);
    } else if (isFile) {
      const ext = extname(entry.name).toLowerCase();
      if (AUDIO_EXTENSIONS.has(ext)) audioOut.push(full);
      else if (VIDEO_EXTENSIONS.has(ext)) videoOut.push(full);
    }
  }
}

/** 同名挂载键：相对路径去掉扩展名（同目录 + 同 basename，大小写敏感）。 */
function stemKey(relPath: string): string {
  const ext = extname(relPath);
  return ext ? relPath.slice(0, relPath.length - ext.length) : relPath;
}

function scanLibrary(): ScanResult {
  if (!existsSync(musicDir)) {
    throw new Error(`MUSIC_DIR does not exist: ${musicDir}`);
  }
  const files: string[] = [];
  const videoFiles: string[] = [];
  collectMediaFiles(musicDir, new Set(), files, videoFiles);
  files.sort();
  videoFiles.sort();

  const existingSources = new Map<string, Row>();
  for (const r of db.prepare("SELECT * FROM sources WHERE kind = 'nas_file'").all() as Row[]) {
    existingSources.set(String(r.locator), r);
  }
  const existingMvSources = new Map<string, Row>();
  for (const r of db.prepare("SELECT * FROM sources WHERE kind = 'mv'").all() as Row[]) {
    existingMvSources.set(String(r.locator), r);
  }
  // 库内已有 nas_file 的同名键 → recording_id（音频文件本次消失时 MV 仍挂
  // 原 Recording，不另建；墓碑来源 deleted=1 不参与匹配，同 stem 多音频
  // 按 locator 排序取首个，确定性）。
  const dbAudioByStem = new Map<string, string>();
  for (const r of db
    .prepare("SELECT * FROM sources WHERE kind = 'nas_file' AND deleted = 0 ORDER BY locator")
    .all() as Row[]) {
    const key = stemKey(String(r.locator));
    if (!dbAudioByStem.has(key)) dbAudioByStem.set(key, String(r.recording_id));
  }
  const existingRecordings = new Map<string, Row>();
  for (const r of db.prepare("SELECT * FROM recordings").all() as Row[]) {
    existingRecordings.set(String(r.id), r);
  }
  const seen = new Set<string>();
  const seenMv = new Set<string>();
  // 本次扫到的音频同名键 → recording_id（取音频来源的实际归属，
  // 含下载入库按 ISRC 挂的既有 Recording，MV 随之挂同一首）。
  const audioByStem = new Map<string, string>();
  let added = 0;
  let updated = 0;
  let mvAdded = 0;
  let mvUpdated = 0;
  const ts = nowIso();

  db.exec("BEGIN");
  try {
    for (const full of files) {
      const relPath = relative(musicDir, full);
      if (relPath.startsWith(".." + sep) || relPath === "..") continue;
      seen.add(relPath);
      const { title, artists, album, year } = parseFilename(relPath);
      const format = extname(full).slice(1).toLowerCase();
      let size: number | null = null;
      try {
        size = statSync(full).size;
      } catch {
        continue;
      }
      const existingSource = existingSources.get(relPath);
      // 已有来源（如下载入库按 ISRC 挂到既有 Recording）保持原 recording_id，
      // 不新建 hash Recording，避免复扫重复；新文件 id 与下载入库一致为 hashId('rec_', relPath)。
      const recordingId = existingSource ? String(existingSource.recording_id) : hashId("rec_", relPath);
      const stem = stemKey(relPath);
      if (!audioByStem.has(stem)) audioByStem.set(stem, recordingId);
      if (!existingRecordings.has(recordingId)) {
        db.prepare(
          `INSERT INTO recordings (id, title, artists_json, album, year, created_at, updated_at, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(recordingId, title, JSON.stringify(artists), album, year, ts, ts, nextSyncSeq());
        existingRecordings.set(recordingId, { id: recordingId, deleted: 0 });
      }
      // 已有 Recording 元数据（下载请求/同步带来的标题、专辑等）不被文件名解析覆盖；
      // 墓碑 deleted 也不因文件仍在盘上而复活。
      if (!existingSource) {
        db.prepare(
          `INSERT INTO sources (id, recording_id, kind, locator, format, size_bytes, availability, created_at, updated_at, sync_seq)
           VALUES (?, ?, 'nas_file', ?, ?, ?, 'available', ?, ?, ?)`,
        ).run(hashId("src_", "nas_file:" + relPath), recordingId, relPath, format, size, ts, ts, nextSyncSeq());
        added++;
      } else {
        updated++;
        const changed =
          String(existingSource.availability) !== "available" ||
          (existingSource.size_bytes == null ? null : Number(existingSource.size_bytes)) !== size ||
          String(existingSource.format ?? "") !== format;
        if (changed) {
          db.prepare(
            `UPDATE sources SET format = ?, size_bytes = ?, availability = 'available',
               updated_at = ?, sync_seq = ? WHERE id = ?`,
          ).run(format, size, ts, nextSyncSeq(), String(existingSource.id));
        }
      }
    }
    // ---- 二期 MV：视频入 kind='mv' 来源 ----
    // 归属口径与音频一致：已有 MV 来源保持原 recording_id（同步/人工
    // 归属不被扫描改写，墓碑不复活）；新 MV 与同目录同 basename 音频
    // 挂同一 Recording（本次扫到的音频优先，其次库内 nas_file 记录）；
    // 无同名音频时按同名键（目录+basename）hash 新建占位 Recording
    // （同名多格式视频共用一首，文件名解析同音频）。
    // 例外自愈：MV 先到、音频后加时，MV 当初挂的是确定性占位 Recording
    // （hashId('rec_', 'mv:' + 同名键)）；同名音频出现后把 MV 来源迁到音频的
    // Recording 并墓碑占位（同步端随之删重复），占位/目标任一为墓碑
    // 或 MV 来源已墓碑时不迁，尊重删除。
    for (const full of videoFiles) {
      const relPath = relative(musicDir, full);
      if (relPath.startsWith(".." + sep) || relPath === "..") continue;
      seenMv.add(relPath);
      const { title, artists, album, year } = parseFilename(relPath);
      const format = extname(full).slice(1).toLowerCase();
      let size: number | null = null;
      try {
        size = statSync(full).size;
      } catch {
        continue;
      }
      const existingSource = existingMvSources.get(relPath);
      const stem = stemKey(relPath);
      const matchedId = audioByStem.get(stem) ?? dbAudioByStem.get(stem) ?? null;
      const placeholderId = hashId("rec_", "mv:" + stem);
      let recordingId: string;
      let healFrom: string | null = null;
      if (existingSource) {
        recordingId = String(existingSource.recording_id);
        const placeholder = existingRecordings.get(recordingId);
        const target = matchedId ? existingRecordings.get(matchedId) : undefined;
        if (
          matchedId &&
          matchedId !== recordingId &&
          recordingId === placeholderId &&
          Number(existingSource.deleted ?? 0) === 0 &&
          placeholder &&
          Number(placeholder.deleted ?? 0) === 0 &&
          target &&
          Number(target.deleted ?? 0) === 0
        ) {
          healFrom = recordingId;
          recordingId = matchedId;
        }
      } else {
        recordingId = matchedId ?? placeholderId;
      }
      if (!existingRecordings.has(recordingId)) {
        db.prepare(
          `INSERT INTO recordings (id, title, artists_json, album, year, created_at, updated_at, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(recordingId, title, JSON.stringify(artists), album, year, ts, ts, nextSyncSeq());
        existingRecordings.set(recordingId, { id: recordingId, deleted: 0 });
      }
      if (!existingSource) {
        db.prepare(
          `INSERT INTO sources (id, recording_id, kind, locator, format, size_bytes, availability, created_at, updated_at, sync_seq)
           VALUES (?, ?, 'mv', ?, ?, ?, 'available', ?, ?, ?)`,
        ).run(hashId("src_", "mv:" + relPath), recordingId, relPath, format, size, ts, ts, nextSyncSeq());
        mvAdded++;
      } else {
        mvUpdated++;
        const changed =
          healFrom !== null ||
          String(existingSource.availability) !== "available" ||
          (existingSource.size_bytes == null ? null : Number(existingSource.size_bytes)) !== size ||
          String(existingSource.format ?? "") !== format;
        if (changed) {
          db.prepare(
            `UPDATE sources SET recording_id = ?, format = ?, size_bytes = ?,
               availability = 'available', updated_at = ?, sync_seq = ? WHERE id = ?`,
          ).run(recordingId, format, size, ts, nextSyncSeq(), String(existingSource.id));
        }
        if (healFrom) {
          // 占位 Recording 无任何存活来源引用时墓碑之（收藏/歌单引用
          // 保留在墓碑行上，不级联删除；不自动迁移收藏，见 README）。
          const refs = db
            .prepare("SELECT COUNT(*) AS n FROM sources WHERE recording_id = ? AND deleted = 0")
            .get(healFrom) as Row;
          if (Number(refs.n) === 0) {
            db.prepare(
              "UPDATE recordings SET deleted = 1, updated_at = ?, sync_seq = ? WHERE id = ? AND deleted = 0",
            ).run(ts, nextSyncSeq(), healFrom);
            const row = existingRecordings.get(healFrom);
            if (row) row.deleted = 1;
          }
        }
      }
    }
    // 已消失文件标 unavailable（只统计本次新标记的；音频/MV 分开计）
    let markedUnavailable = 0;
    for (const [locator, source] of existingSources) {
      if (!seen.has(locator) && String(source.availability) !== "unavailable") {
        db.prepare(
          "UPDATE sources SET availability = 'unavailable', updated_at = ?, sync_seq = ? WHERE id = ?",
        ).run(ts, nextSyncSeq(), String(source.id));
        markedUnavailable++;
      }
    }
    let mvMarkedUnavailable = 0;
    for (const [locator, source] of existingMvSources) {
      if (!seenMv.has(locator) && String(source.availability) !== "unavailable") {
        db.prepare(
          "UPDATE sources SET availability = 'unavailable', updated_at = ?, sync_seq = ? WHERE id = ?",
        ).run(ts, nextSyncSeq(), String(source.id));
        mvMarkedUnavailable++;
      }
    }
    db.exec("COMMIT");
    const total = db.prepare("SELECT COUNT(*) AS n FROM recordings WHERE deleted = 0").get() as Row;
    return {
      scanned: files.length,
      added,
      updated,
      markedUnavailable,
      totalRecordings: Number(total.n),
      mvScanned: videoFiles.length,
      mvAdded,
      mvUpdated,
      mvMarkedUnavailable,
    };
  } catch (err) {
    db.exec("ROLLBACK");
    throw err;
  }
}

// ---------------------------------------------------------------------------
// 标签补全（异步，扫描后跑）：装了可选依赖 music-metadata 时读内嵌
// 标签补 duration/isrc/album/year，内嵌封面落盘 .covers 并回填
// cover_url；未装依赖 extractTags 回落文件名（无封面二进制），
// 本函数基本无操作，不阻断扫描与启动。只补空字段，不覆盖已有
// 元数据（下载请求/同步带来的标题封面优先）；变更 bump sync_seq。
// ---------------------------------------------------------------------------
let enrichRunning = false;
async function enrichLibraryMetadata(): Promise<{ checked: number; updated: number }> {
  if (enrichRunning) return { checked: 0, updated: 0 };
  enrichRunning = true;
  let checked = 0;
  let updated = 0;
  try {
    const rows = db.prepare(
      `SELECT r.id, r.album, r.year, r.duration_ms, r.isrc, r.cover_url,
              s.locator
         FROM recordings r
         JOIN sources s ON s.recording_id = r.id
          AND s.kind = 'nas_file' AND s.deleted = 0
          AND s.availability = 'available'
        WHERE r.deleted = 0
          AND (r.cover_url IS NULL OR r.cover_url = ''
               OR r.duration_ms IS NULL OR r.isrc IS NULL)
        GROUP BY r.id`,
    ).all() as Row[];
    for (const row of rows) {
      const locator = String(row.locator);
      const full = resolveMusicPath(locator);
      if (!full || !existsSync(full)) continue;
      checked++;
      const tags = await extractTags(full, locator).catch(() => null);
      if (!tags || tags.origin !== "embedded") continue;
      const sets: string[] = [];
      const values: unknown[] = [];
      const fill = (col: string, current: unknown, next: unknown): void => {
        if ((current == null || current === "") && next != null && next !== "") {
          sets.push(`${col} = ?`);
          values.push(next);
        }
      };
      fill("album", row.album, tags.album);
      fill("year", row.year, tags.year);
      fill("duration_ms", row.duration_ms, tags.durationMs);
      fill("isrc", row.isrc, tags.isrc);
      if ((row.cover_url == null || row.cover_url === "") && tags.cover?.data) {
        const rel = persistCoverArt(tags.cover, musicDir, String(row.id));
        if (rel) fill("cover_url", row.cover_url, rel);
      }
      if (sets.length === 0) continue;
      sets.push("updated_at = ?", "sync_seq = ?");
      values.push(nowIso(), nextSyncSeq(), String(row.id));
      db.prepare(`UPDATE recordings SET ${sets.join(", ")} WHERE id = ?`)
        .run(...(values as never[]));
      updated++;
    }
    // 二期 MV：存量 MV 来源缺探测元数据时 ffprobe 补齐（时长/分辨率/
    // 编解码/音轨），offset 缺失时按 Recording 歌曲时长粗估；
    // ffprobe 缺失 probe 回落 null，本段无操作不阻断。
    const mvRows = db.prepare(
      `SELECT s.id, s.locator, s.offset_ms, r.duration_ms AS song_duration_ms
         FROM sources s JOIN recordings r ON r.id = s.recording_id
        WHERE s.kind = 'mv' AND s.deleted = 0 AND s.availability = 'available'
          AND r.deleted = 0
          AND (s.duration_ms IS NULL OR s.width IS NULL OR s.has_audio_track IS NULL)`,
    ).all() as Row[];
    for (const row of mvRows) {
      const full = resolveMusicPath(String(row.locator));
      if (!full || !existsSync(full)) continue;
      checked++;
      const probe = await probeMediaFile(full).catch(() => null);
      if (!probe) continue;
      const offsetMs = row.offset_ms == null
        ? estimateOffsetMs(
            row.song_duration_ms == null ? undefined : Number(row.song_duration_ms),
            probe.durationMs)
        : null;
      db.prepare(
        `UPDATE sources SET duration_ms = COALESCE(duration_ms, ?),
           width = COALESCE(width, ?), height = COALESCE(height, ?),
           video_codec = COALESCE(video_codec, ?),
           audio_codec = COALESCE(audio_codec, ?),
           has_audio_track = COALESCE(has_audio_track, ?),
           quality = COALESCE(quality, ?),
           offset_ms = COALESCE(offset_ms, ?),
           updated_at = ?, sync_seq = ? WHERE id = ?`,
      ).run(
        probe.durationMs ?? null, probe.width ?? null, probe.height ?? null,
        probe.videoCodec ?? null, probe.audioCodec ?? null,
        probe.hasAudioTrack ? 1 : 0, probe.quality ?? null,
        offsetMs, nowIso(), nextSyncSeq(), String(row.id),
      );
      updated++;
    }
  } finally {
    enrichRunning = false;
  }
  return { checked, updated };
}

function scheduleEnrich(): void {
  void enrichLibraryMetadata()
    .then((r) => {
      if (r.updated > 0) console.log(`metadata enrich: ${JSON.stringify(r)}`);
    })
    .catch((err) => {
      console.warn(`metadata enrich skipped: ${err instanceof Error ? err.message : String(err)}`);
    });
}

// ---------------------------------------------------------------------------
// 曲库查询
// ---------------------------------------------------------------------------
interface SourceView {
  id: string;
  recordingId: string;
  kind: string;
  locator: string;
  format: string | null;
  sizeBytes: number | null;
  availability: string;
  // 二期 MV 元数据（kind='mv' 时按有值输出，ffprobe 探测/插件声明）
  quality?: string;
  width?: number;
  height?: number;
  videoCodec?: string;
  audioCodec?: string;
  hasAudioTrack?: boolean;
  durationMs?: number;
  offsetMs?: number;
  alignConfidence?: number;
}

interface RecordingView {
  id: string;
  title: string;
  artists: string[];
  album: string | null;
  year: number | null;
  durationMs: number | null;
  isrc: string | null;
  fingerprint: string | null;
  coverUrl: string | null;
  lyricId: string | null;
  createdAt: string;
  updatedAt: string;
  sources: SourceView[];
}

function sourceView(s: Row): SourceView {
  const view: SourceView = {
    id: String(s.id),
    recordingId: String(s.recording_id),
    kind: String(s.kind),
    locator: String(s.locator),
    format: s.format == null ? null : String(s.format),
    sizeBytes: s.size_bytes == null ? null : Number(s.size_bytes),
    availability: String(s.availability),
  };
  if (view.kind === "mv") {
    if (s.quality != null) view.quality = String(s.quality);
    if (s.width != null) view.width = Number(s.width);
    if (s.height != null) view.height = Number(s.height);
    if (s.video_codec != null) view.videoCodec = String(s.video_codec);
    if (s.audio_codec != null) view.audioCodec = String(s.audio_codec);
    if (s.has_audio_track != null) view.hasAudioTrack = Number(s.has_audio_track) !== 0;
    if (s.duration_ms != null) view.durationMs = Number(s.duration_ms);
    if (s.offset_ms != null) view.offsetMs = Number(s.offset_ms);
    if (s.align_confidence != null) view.alignConfidence = Number(s.align_confidence);
  }
  return view;
}

function recordingInfo(r: Row): Omit<RecordingView, "sources"> {
  let artists: string[] = [];
  try {
    const parsed = JSON.parse(String(r.artists_json ?? "[]")) as unknown;
    if (Array.isArray(parsed)) artists = parsed.map(String);
  } catch {
    artists = [];
  }
  return {
    id: String(r.id),
    title: String(r.title),
    artists,
    album: r.album == null ? null : String(r.album),
    year: r.year == null ? null : Number(r.year),
    durationMs: r.duration_ms == null ? null : Number(r.duration_ms),
    isrc: r.isrc == null ? null : String(r.isrc),
    fingerprint: r.fingerprint == null ? null : String(r.fingerprint),
    coverUrl: r.cover_url == null ? null : String(r.cover_url),
    lyricId: r.lyric_id == null ? null : String(r.lyric_id),
    createdAt: String(r.created_at),
    updatedAt: String(r.updated_at),
  };
}

function listLibrary(): RecordingView[] {
  // 墓碑（deleted=1）不进曲库列表
  const recordings = db
    .prepare("SELECT * FROM recordings WHERE deleted = 0 ORDER BY title COLLATE NOCASE, id")
    .all() as Row[];
  const sources = db
    .prepare("SELECT * FROM sources WHERE deleted = 0 ORDER BY kind, locator")
    .all() as Row[];
  const byRecording = new Map<string, SourceView[]>();
  for (const s of sources) {
    const view = sourceView(s);
    const list = byRecording.get(view.recordingId) ?? [];
    list.push(view);
    byRecording.set(view.recordingId, list);
  }
  return recordings.map((r) => ({
    ...recordingInfo(r),
    sources: byRecording.get(String(r.id)) ?? [],
  }));
}

// ---------------------------------------------------------------------------
// 二期 MV 查询：有 kind='mv' 来源的 Recording（墓碑不进列表，口径同
// library；unavailable 的 MV 来源仍列出并带 availability，同 library）。
// mvSources 附 streamUrl 供客户端直接拼播放地址；
// hasAvailableNasAudio 区分「同名音频挂载」与「独立 MV」。
// ---------------------------------------------------------------------------
interface MvSourceView extends SourceView {
  streamUrl: string;
}

interface MvRecordingView extends Omit<RecordingView, "sources"> {
  mvSources: MvSourceView[];
  hasAvailableNasAudio: boolean;
}

function mvSourceView(s: Row): MvSourceView {
  const view = sourceView(s);
  return { ...view, streamUrl: `/api/mv/stream/${encodeURIComponent(view.id)}` };
}

function listMvRecordings(): MvRecordingView[] {
  const recordings = db
    .prepare("SELECT * FROM recordings WHERE deleted = 0 ORDER BY title COLLATE NOCASE, id")
    .all() as Row[];
  const mvSources = db
    .prepare("SELECT * FROM sources WHERE kind = 'mv' AND deleted = 0 ORDER BY locator")
    .all() as Row[];
  const byRecording = new Map<string, MvSourceView[]>();
  for (const s of mvSources) {
    const view = mvSourceView(s);
    const list = byRecording.get(view.recordingId) ?? [];
    list.push(view);
    byRecording.set(view.recordingId, list);
  }
  const withAudio = new Set(
    (db
      .prepare(
        `SELECT DISTINCT recording_id FROM sources
          WHERE kind = 'nas_file' AND deleted = 0 AND availability = 'available'`,
      )
      .all() as Row[]).map((r) => String(r.recording_id)),
  );
  const out: MvRecordingView[] = [];
  for (const r of recordings) {
    const sources = byRecording.get(String(r.id));
    if (!sources || sources.length === 0) continue;
    out.push({
      ...recordingInfo(r),
      mvSources: sources,
      hasAvailableNasAudio: withAudio.has(String(r.id)),
    });
  }
  return out;
}

/** 单曲 MV 来源；Recording 不存在/墓碑返回 null，无 MV 时 mvSources 为空数组。 */
function mvRecordingDetail(recordingId: string): MvRecordingView | null {
  const row = db
    .prepare("SELECT * FROM recordings WHERE id = ? AND deleted = 0")
    .get(recordingId) as Row | undefined;
  if (!row) return null;
  const mvSources = db
    .prepare(
      "SELECT * FROM sources WHERE recording_id = ? AND kind = 'mv' AND deleted = 0 ORDER BY locator",
    )
    .all(recordingId) as Row[];
  const audio = db
    .prepare(
      `SELECT COUNT(*) AS n FROM sources
        WHERE recording_id = ? AND kind = 'nas_file' AND deleted = 0
          AND availability = 'available'`,
    )
    .get(recordingId) as Row;
  return {
    ...recordingInfo(row),
    mvSources: mvSources.map(mvSourceView),
    hasAvailableNasAudio: Number(audio.n) > 0,
  };
}


// ---------------------------------------------------------------------------
// 封面：GET /api/cover/:recordingId（客户端 Coil 加载 + Palette 取色用）
// cover_url 为 http(s) 时 302 跳转（在线插件 pic 原样）；为 MUSIC_DIR 内
// 相对路径时直出图片文件（防穿越）；无封面 404，客户端走占位图。
// 内嵌封面由 enrichLibraryMetadata 落盘 .covers 后走相对路径直出。
// ---------------------------------------------------------------------------
const COVER_CONTENT_TYPES: Record<string, string> = {
  ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png",
  ".webp": "image/webp", ".gif": "image/gif", ".bmp": "image/bmp",
};
function serveCover(req: IncomingMessage, res: ServerResponse, recordingId: string): void {
  const row = db
    .prepare("SELECT cover_url FROM recordings WHERE id = ? AND deleted = 0")
    .get(recordingId) as Row | undefined;
  const coverUrl = row?.cover_url == null ? "" : String(row.cover_url);
  if (!coverUrl) {
    sendJson(res, 404, { ok: false, error: { code: "not_found", message: "no cover art" } });
    return;
  }
  if (/^https?:\/\//i.test(coverUrl)) {
    res.writeHead(302, { location: coverUrl, "cache-control": "private, max-age=86400" });
    res.end();
    return;
  }
  const full = resolveMusicPath(coverUrl);
  const type = COVER_CONTENT_TYPES[extname(coverUrl).toLowerCase()];
  if (!full || !type || !existsSync(full)) {
    sendJson(res, 404, { ok: false, error: { code: "not_found", message: "no cover art" } });
    return;
  }
  res.writeHead(200, {
    "content-type": type,
    "content-length": statSync(full).size,
    "cache-control": "private, max-age=86400",
  });
  if (req.method === "HEAD") { res.end(); return; }
  createReadStream(full).pipe(res);
}

function trackCount(): number {
  const row = db.prepare("SELECT COUNT(*) AS n FROM recordings WHERE deleted = 0").get() as Row;
  return Number(row.n);
}

// ---------------------------------------------------------------------------
// 流式播放（Range）
// ---------------------------------------------------------------------------
function resolveMusicPath(locator: string): string | null {
  const full = resolve(musicDir, locator);
  if (full !== musicDir && !full.startsWith(musicDir + sep)) return null; // 防目录穿越
  return full;
}

function streamRecording(
  req: IncomingMessage,
  res: ServerResponse,
  recordingId: string,
): void {
  const source = db
    .prepare(
      `SELECT * FROM sources WHERE recording_id = ? AND kind = 'nas_file' AND deleted = 0
       ORDER BY (availability = 'available') DESC, locator LIMIT 1`,
    )
    .get(recordingId) as Row | undefined;
  if (!source || source.availability !== "available") {
    sendJson(res, 404, { ok: false, error: { code: "not_found", message: "recording not available" } });
    return;
  }
  const full = resolveMusicPath(String(source.locator));
  if (!full || !existsSync(full)) {
    sendJson(res, 404, { ok: false, error: { code: "not_found", message: "file missing" } });
    return;
  }
  const contentType = CONTENT_TYPES[extname(full).toLowerCase()] ?? "application/octet-stream";
  serveFileRange(req, res, full, contentType);
}

/** 二期 MV 流：按 sourceId 取 kind='mv' 来源，口径与 /api/stream 一致
 *  （unavailable/穿越/文件缺失 404，只读放行不查 token）。 */
function streamMvSource(
  req: IncomingMessage,
  res: ServerResponse,
  sourceId: string,
): void {
  const source = db
    .prepare("SELECT * FROM sources WHERE id = ? AND kind = 'mv' AND deleted = 0")
    .get(sourceId) as Row | undefined;
  if (!source || source.availability !== "available") {
    sendJson(res, 404, { ok: false, error: { code: "not_found", message: "mv not available" } });
    return;
  }
  const full = resolveMusicPath(String(source.locator));
  if (!full || !existsSync(full)) {
    sendJson(res, 404, { ok: false, error: { code: "not_found", message: "file missing" } });
    return;
  }
  const contentType =
    VIDEO_CONTENT_TYPES[extname(full).toLowerCase()] ?? "application/octet-stream";
  serveFileRange(req, res, full, contentType);
}

/** Range 文件直出（音频/MV 共用，保证 206/416/HEAD 口径一致）。 */
function serveFileRange(
  req: IncomingMessage,
  res: ServerResponse,
  full: string,
  contentType: string,
): void {
  const size = statSync(full).size;
  const range = req.headers.range;

  if (range) {
    const match = /^bytes=(\d*)-(\d*)$/.exec(range.trim());
    let start = -1;
    let end = -1;
    if (match && (match[1] !== "" || match[2] !== "")) {
      if (match[1] === "") {
        // 后缀范围 bytes=-N
        const suffix = Number(match[2]);
        if (suffix > 0) {
          start = Math.max(0, size - suffix);
          end = size - 1;
        }
      } else {
        start = Number(match[1]);
        end = match[2] === "" ? size - 1 : Math.min(Number(match[2]), size - 1);
      }
    }
    if (start < 0 || start >= size || end < start) {
      res.writeHead(416, {
        "content-range": `bytes */${size}`,
        "accept-ranges": "bytes",
        "content-type": "application/json",
      });
      res.end(JSON.stringify({ ok: false, error: { code: "range_not_satisfiable" } }));
      return;
    }
    res.writeHead(206, {
      "content-type": contentType,
      "content-length": end - start + 1,
      "content-range": `bytes ${start}-${end}/${size}`,
      "accept-ranges": "bytes",
    });
    if (req.method === "HEAD") {
      res.end();
      return;
    }
    createReadStream(full, { start, end }).pipe(res);
    return;
  }

  res.writeHead(200, {
    "content-type": contentType,
    "content-length": size,
    "accept-ranges": "bytes",
  });
  if (req.method === "HEAD") {
    res.end();
    return;
  }
  createReadStream(full).pipe(res);
}

// ---------------------------------------------------------------------------
// Subsonic 子集
// ---------------------------------------------------------------------------
function xmlEscape(value: unknown): string {
  return String(value)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

type XmlNode = {
  tag: string;
  attrs?: Record<string, string | number | boolean>;
  children?: XmlNode[];
  text?: string;
};

function renderXml(node: XmlNode): string {
  const attrs = Object.entries(node.attrs ?? {})
    .map(([k, v]) => ` ${k}="${xmlEscape(v)}"`)
    .join("");
  const inner = (node.children ?? []).map(renderXml).join("") + xmlEscape(node.text ?? "");
  if (!inner) return `<${node.tag}${attrs}/>`;
  return `<${node.tag}${attrs}>${inner}</${node.tag}>`;
}

function sendSubsonic(
  res: ServerResponse,
  params: URLSearchParams,
  status: "ok" | "failed",
  jsonPayload: Record<string, unknown>,
  xmlChildren: XmlNode[],
): void {
  const envelope = {
    status,
    version: "1.16.1",
    type: "music-fusion",
    serverVersion: "0.1.0",
    openSubsonic: true,
  };
  if ((params.get("f") ?? "").toLowerCase() === "json") {
    sendJson(res, 200, { "subsonic-response": { ...envelope, ...jsonPayload } });
    return;
  }
  const body =
    `<?xml version="1.0" encoding="UTF-8"?>` +
    renderXml({
      tag: "subsonic-response",
      attrs: {
        xmlns: "http://subsonic.org/restapi",
        status,
        version: envelope.version,
        type: envelope.type,
        serverVersion: envelope.serverVersion,
        openSubsonic: "true",
      },
      children: xmlChildren,
    });
  res.writeHead(200, { "content-type": "application/xml; charset=utf-8" });
  res.end(body);
}

function subsonicError(
  res: ServerResponse,
  params: URLSearchParams,
  code: number,
  message: string,
): void {
  sendSubsonic(
    res,
    params,
    "failed",
    { error: { code, message } },
    [{ tag: "error", attrs: { code, message } }],
  );
}

/**
 * Subsonic 认证（多用户）：开放模式（无 env 密码且库内无密码账号）放行；
 * 否则校验 u + p（enc: 前缀解码后与库内 scrypt 哈希比对），
 * env 引导管理员额外支持 t/s（md5(password+salt)，需明文故仅 env 账号）。
 */
function subsonicAuthOk(params: URLSearchParams): boolean {
  if (!authRequired()) return true;
  const user = params.get("u") ?? "";
  if (!user) return false;
  const token = params.get("t");
  const salt = params.get("s");
  if (token && salt) {
    if (!subsonicPassword || user !== (subsonicUser || "admin")) return false;
    const expected = createHash("md5").update(subsonicPassword + salt).digest("hex");
    return token.toLowerCase() === expected;
  }
  let password = params.get("p") ?? "";
  if (password.startsWith("enc:")) {
    try {
      password = Buffer.from(password.slice(4), "hex").toString("utf8");
    } catch {
      return false;
    }
  }
  const row = getUserByUsername(db, user);
  if (row && String(row.password_hash ?? "")) {
    return verifyPassword(password, String(row.password_hash));
  }
  // 库内无密码哈希时回落 env 引导凭据
  return Boolean(subsonicPassword) &&
    user === (subsonicUser || "admin") && password === subsonicPassword;
}

const UNKNOWN_ARTIST = "未知歌手";
const UNKNOWN_ALBUM = "未知专辑";

function artistName(rec: RecordingView): string {
  return rec.artists.length > 0 ? rec.artists.join("/") : UNKNOWN_ARTIST;
}

function albumName(rec: RecordingView): string {
  return rec.album && rec.album.trim() ? rec.album : UNKNOWN_ALBUM;
}

function songChild(rec: RecordingView): { json: Record<string, unknown>; xml: XmlNode } {
  const source = rec.sources.find((s) => s.kind === "nas_file");
  const suffix = source?.format ?? "";
  const attrs: Record<string, string | number | boolean> = {
    id: rec.id,
    parent: hashId("alb_", albumName(rec) + "\n" + artistName(rec)),
    title: rec.title,
    album: albumName(rec),
    artist: artistName(rec),
    isDir: false,
    coverArt: rec.id,
    duration: rec.durationMs == null ? 0 : Math.round(rec.durationMs / 1000),
    type: "music",
    created: rec.createdAt,
  };
  if (suffix) {
    attrs.suffix = suffix;
    attrs.contentType = CONTENT_TYPES["." + suffix] ?? "application/octet-stream";
  }
  if (source) {
    attrs.path = source.locator;
    if (source.sizeBytes != null) attrs.size = source.sizeBytes;
  }
  return { json: { ...attrs }, xml: { tag: "song", attrs } };
}

function albumViews(library: RecordingView[]): Array<{
  id: string;
  name: string;
  artist: string;
  artistId: string;
  songCount: number;
  created: string;
}> {
  const map = new Map<string, ReturnType<typeof albumViews>[number]>();
  for (const rec of library) {
    const name = albumName(rec);
    const artist = artistName(rec);
    const id = hashId("alb_", name + "\n" + artist);
    const existing = map.get(id);
    if (existing) {
      existing.songCount++;
      if (rec.createdAt < existing.created) existing.created = rec.createdAt;
    } else {
      map.set(id, {
        id,
        name,
        artist,
        artistId: hashId("art_", artist),
        songCount: 1,
        created: rec.createdAt,
      });
    }
  }
  return [...map.values()].sort((a, b) => a.name.localeCompare(b.name));
}

function handleSubsonic(
  req: IncomingMessage,
  res: ServerResponse,
  endpoint: string,
  params: URLSearchParams,
): void {
  if (!subsonicAuthOk(params)) {
    subsonicError(res, params, 40, "Wrong username or password");
    return;
  }
  const library = listLibrary();
  const clampCount = (raw: string | null, fallback: number): number => {
    const n = Number(raw ?? fallback);
    return Number.isFinite(n) && n >= 0 ? Math.min(Math.floor(n), 500) : fallback;
  };

  switch (endpoint) {
    case "ping":
      sendSubsonic(res, params, "ok", {}, []);
      return;

    case "getMusicFolders": {
      const folder = { id: 1, name: "Music" };
      sendSubsonic(
        res,
        params,
        "ok",
        { musicFolders: { musicFolder: [folder] } },
        [{ tag: "musicFolders", children: [{ tag: "musicFolder", attrs: folder }] }],
      );
      return;
    }

    case "getArtists": {
      const byArtist = new Map<string, Set<string>>();
      for (const rec of library) {
        const name = artistName(rec);
        const albums = byArtist.get(name) ?? new Set<string>();
        albums.add(albumName(rec));
        byArtist.set(name, albums);
      }
      const indexMap = new Map<string, Array<{ id: string; name: string; albumCount: number }>>();
      for (const [name, albums] of [...byArtist.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
        const first = name.charAt(0).toUpperCase();
        const indexName = /^[A-Z]$/.test(first) ? first : "#";
        const list = indexMap.get(indexName) ?? [];
        list.push({ id: hashId("art_", name), name, albumCount: albums.size });
        indexMap.set(indexName, list);
      }
      const index = [...indexMap.entries()].map(([name, artist]) => ({ name, artist }));
      sendSubsonic(
        res,
        params,
        "ok",
        { artists: { ignoredArticles: "", index } },
        [
          {
            tag: "artists",
            attrs: { ignoredArticles: "" },
            children: index.map((idx) => ({
              tag: "index",
              attrs: { name: idx.name },
              children: idx.artist.map((a) => ({ tag: "artist", attrs: a })),
            })),
          },
        ],
      );
      return;
    }

    case "getAlbumList2": {
      const size = clampCount(params.get("size"), 10);
      const offset = clampCount(params.get("offset"), 0);
      const albums = albumViews(library)
        .slice(offset, offset + size)
        .map((a) => ({ ...a, duration: 0, coverArt: a.id }));
      sendSubsonic(
        res,
        params,
        "ok",
        { albumList2: { album: albums } },
        [
          {
            tag: "albumList2",
            children: albums.map((a) => ({ tag: "album", attrs: a })),
          },
        ],
      );
      return;
    }

    case "search3": {
      const rawQuery = (params.get("query") ?? "").replace(/^"|"$/g, "").trim();
      const query = rawQuery === "*" ? "" : rawQuery.toLowerCase();
      const matches = (text: string): boolean => !query || text.toLowerCase().includes(query);
      const songLimit = clampCount(params.get("songCount"), 20);
      const albumLimit = clampCount(params.get("albumCount"), 20);
      const artistLimit = clampCount(params.get("artistCount"), 20);

      const songs = library
        .filter((rec) => matches(rec.title) || matches(artistName(rec)) || matches(albumName(rec)))
        .slice(0, songLimit)
        .map(songChild);
      const albums = albumViews(library)
        .filter((a) => matches(a.name) || matches(a.artist))
        .slice(0, albumLimit)
        .map((a) => ({ ...a, duration: 0, coverArt: a.id }));
      const artistNames = [...new Set(library.map(artistName))]
        .filter(matches)
        .sort((a, b) => a.localeCompare(b))
        .slice(0, artistLimit)
        .map((name) => ({
          id: hashId("art_", name),
          name,
          albumCount: new Set(
            library.filter((r) => artistName(r) === name).map(albumName),
          ).size,
        }));

      sendSubsonic(
        res,
        params,
        "ok",
        { searchResult3: { artist: artistNames, album: albums, song: songs.map((s) => s.json) } },
        [
          {
            tag: "searchResult3",
            children: [
              ...artistNames.map((a) => ({ tag: "artist", attrs: a })),
              ...albums.map((a) => ({ tag: "album", attrs: a })),
              ...songs.map((s) => s.xml),
            ],
          },
        ],
      );
      return;
    }

    case "stream": {
      const id = params.get("id") ?? "";
      if (!id) {
        subsonicError(res, params, 10, "Required parameter is missing: id");
        return;
      }
      streamRecording(req, res, id);
      return;
    }

    case "getCoverArt": {
      serveCover(req, res, params.get("id") ?? "");
      return;
    }

    case "getLyrics": {
      // 纯文本降级视图：结构化歌词 lines 拼接回填（lyrics.ts plainLyricsFor）
      const artist = params.get("artist") ?? "";
      const title = params.get("title") ?? "";
      const value = plainLyricsFor(db, artist, title);
      sendSubsonic(
        res,
        params,
        "ok",
        { lyrics: { artist, title, value } },
        [{ tag: "lyrics", attrs: { artist, title }, text: value }],
      );
      return;
    }

    default:
      subsonicError(res, params, 0, `unsupported endpoint: ${endpoint}`);
  }
}

// ---------------------------------------------------------------------------
// 通用：JSON 请求体 / 一期占位认证（login token）
// ---------------------------------------------------------------------------
type JsonRecord = Record<string, unknown>;

function isRecord(value: unknown): value is JsonRecord {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function httpError(status: number, code: string, message: string): Error {
  const err = new Error(message) as Error & { status: number; code: string };
  err.status = status;
  err.code = code;
  return err;
}

async function readJsonBody(req: IncomingMessage, limitBytes: number): Promise<unknown> {
  const chunks: Buffer[] = [];
  let total = 0;
  for await (const chunk of req) {
    const buf = chunk as Buffer;
    total += buf.length;
    if (total > limitBytes) throw httpError(413, "too_large", "request body too large");
    chunks.push(buf);
  }
  const text = Buffer.concat(chunks).toString("utf8").trim();
  if (!text) return {};
  try {
    return JSON.parse(text) as unknown;
  } catch {
    throw httpError(400, "bad_json", "request body is not valid JSON");
  }
}

/**
 * 多用户认证（一期最小实现，存储层 users.ts）：
 * - 开放模式：未设 SUBSONIC_PASSWORD 且库内无密码账号时，login 接受
 *   任意账号、接口放行（独立/家庭内网零配置）；首个管理员经
 *   POST /api/users 自助创建后自动转入鉴权模式。
 * - 鉴权模式：login 校验库内 scrypt 哈希（env 引导管理员为其一例），
 *   sync/download 等要求 Bearer token，admin 接口另查角色。
 * token 为 HMAC-SHA256 签名 {sub: username, exp}；签名密钥持久化在
 * sync_meta（auth_secret，首启随机生成），旧占位密钥签发的 token
 * 仍可验（兼容存量客户端，角色以库内当前记录为准，删号即失效）。
 */
function authRequired(): boolean {
  return Boolean(subsonicPassword) || hasPasswordUser(db);
}

let cachedAuthSecret = "";
function authSecret(): string {
  if (cachedAuthSecret) return cachedAuthSecret;
  const row = db.prepare("SELECT value FROM sync_meta WHERE key = 'auth_secret'")
    .get() as Row | undefined;
  if (row && String(row.value)) {
    cachedAuthSecret = String(row.value);
  } else {
    cachedAuthSecret = randomUUID() + randomUUID();
    db.prepare(
      "INSERT OR IGNORE INTO sync_meta (key, value) VALUES ('auth_secret', ?)",
    ).run(cachedAuthSecret);
    const again = db.prepare("SELECT value FROM sync_meta WHERE key = 'auth_secret'")
      .get() as Row | undefined;
    if (again && String(again.value)) cachedAuthSecret = String(again.value);
  }
  return cachedAuthSecret;
}

function legacyAuthSecret(): string {
  return subsonicPassword
    ? `music-fusion:${subsonicUser}:${subsonicPassword}`
    : "music-fusion-dev-placeholder";
}

function issueToken(username: string): string {
  const payload = Buffer.from(
    JSON.stringify({ sub: username, exp: Date.now() + 30 * 24 * 3600 * 1000 }),
    "utf8",
  ).toString("base64url");
  const sig = createHmac("sha256", authSecret()).update(payload).digest("base64url");
  return `${payload}.${sig}`;
}

function verifyToken(token: string): string | null {
  const dot = token.lastIndexOf(".");
  if (dot <= 0) return null;
  const payload = token.slice(0, dot);
  const sig = token.slice(dot + 1);
  const a = Buffer.from(sig);
  const sigOk = [authSecret(), legacyAuthSecret()].some((secret) => {
    const expected = createHmac("sha256", secret).update(payload).digest("base64url");
    const b = Buffer.from(expected);
    return a.length === b.length && timingSafeEqual(a, b);
  });
  if (!sigOk) return null;
  try {
    const parsed = JSON.parse(Buffer.from(payload, "base64url").toString("utf8")) as JsonRecord;
    if (typeof parsed.sub !== "string" || !parsed.sub) return null;
    if (typeof parsed.exp !== "number" || parsed.exp < Date.now()) return null;
    return parsed.sub;
  } catch {
    return null;
  }
}

/**
 * 当前登录用户（token → 库内记录，角色实时取库）；
 * 开放模式无 token 时回落 default 系统行；鉴权模式无有效 token 返回 null。
 */
function currentUser(req: IncomingMessage): UserView | null {
  const header = req.headers.authorization ?? "";
  const token = header.startsWith("Bearer ") ? header.slice(7).trim() : "";
  const username = token ? verifyToken(token) : null;
  if (username) {
    const row = getUserByUsername(db, username);
    if (row) return userView(row);
    if (!authRequired()) {
      // 开放模式旧 token：账号行可能尚未建（login 时已 ensureUser，兜底合成）
      const ts = nowIso();
      return { id: username, username, role: "user", createdAt: ts, updatedAt: ts };
    }
    return null; // 鉴权模式下账号已被删除，token 失效
  }
  if (authRequired()) return null;
  const row = getUserById(db, "default");
  return row ? userView(row) : null;
}

/** 要求登录：未通过发送 401 并返回 null。 */
function requireUser(req: IncomingMessage, res: ServerResponse): UserView | null {
  const user = currentUser(req);
  if (!user) {
    sendJson(res, 401, {
      ok: false,
      error: { code: "unauthorized", message: "Bearer token required (POST /api/auth/login)" },
    });
    return null;
  }
  return user;
}

/** 要求 admin 角色（开放模式放行）；未登录 401、非 admin 403。 */
function requireAdmin(req: IncomingMessage, res: ServerResponse): UserView | null {
  const user = requireUser(req, res);
  if (!user) return null;
  if (authRequired() && user.role !== "admin") {
    sendJson(res, 403, {
      ok: false,
      error: { code: "forbidden", message: "admin role required" },
    });
    return null;
  }
  return user;
}

/** 返回当前用户 id；需要认证且未通过时发送 401 并返回 null（旧调用方兼容）。 */
function requireAuth(req: IncomingMessage, res: ServerResponse): string | null {
  const user = requireUser(req, res);
  return user ? user.id : null;
}

// ---------------------------------------------------------------------------
// 下载入库任务（protocol CreateDownloadTaskRequest / DownloadTask）
// 并发控制：一期串行队列（同一时刻只下载一个），避免 NAS 带宽/磁盘被打满。
// 文件落 MUSIC_DIR/downloads/「歌手 - 歌名.扩展名」，临时文件 .tmp-<id>.part 同目录 rename。
// progress：有 Content-Length 时按已下载字节更新（downloading 阶段封顶 0.99，
// ingesting 0.99，done=1）；无 Content-Length 时 downloading 阶段保持 0，完成后跳 0.99→1。
// ---------------------------------------------------------------------------
interface DownloadTaskView {
  id: string;
  status: string;
  /** 'nas' 音频入库 / 'mv' MV 入库（二期）。 */
  target: string;
  title: string;
  progress: number;
  quality?: string;
  recordingId?: string;
  sourceId?: string;
  error?: string;
  createdAt: string;
  updatedAt: string;
}

function downloadTaskView(row: Row): DownloadTaskView {
  const view: DownloadTaskView = {
    id: String(row.id),
    status: String(row.status),
    target: row.target == null ? "nas" : String(row.target),
    title: String(row.title),
    progress: Number(row.progress ?? 0),
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
  if (row.quality != null) view.quality = String(row.quality);
  if (row.recording_id != null) view.recordingId = String(row.recording_id);
  if (row.source_id != null) view.sourceId = String(row.source_id);
  if (row.error != null) view.error = String(row.error);
  return view;
}

function getDownloadTask(id: string): Row | undefined {
  return db.prepare("SELECT * FROM download_tasks WHERE id = ?").get(id) as Row | undefined;
}

function updateDownloadTask(id: string, fields: Record<string, unknown>): void {
  const allowed = ["status", "progress", "recording_id", "source_id", "error"];
  const sets: string[] = [];
  const values: unknown[] = [];
  for (const key of allowed) {
    if (key in fields) {
      sets.push(`${key} = ?`);
      values.push(fields[key]);
    }
  }
  sets.push("updated_at = ?");
  values.push(nowIso(), id);
  db.prepare(`UPDATE download_tasks SET ${sets.join(", ")} WHERE id = ?`).run(
    ...(values as Array<string | number | null>),
  );
}

const CONTENT_TYPE_EXTENSIONS: Record<string, string> = {
  "audio/mpeg": "mp3",
  "audio/mp3": "mp3",
  "audio/flac": "flac",
  "audio/x-flac": "flac",
  "audio/mp4": "m4a",
  "audio/x-m4a": "m4a",
  "audio/ogg": "ogg",
  "audio/wav": "wav",
  "audio/x-wav": "wav",
  "audio/aac": "aac",
  "audio/opus": "opus",
};

function inferExtension(url: URL, contentType: string | null): string {
  const fromPath = extname(url.pathname).slice(1).toLowerCase();
  if (AUDIO_EXTENSIONS.has("." + fromPath)) return fromPath;
  const mime = (contentType ?? "").split(";")[0].trim().toLowerCase();
  return CONTENT_TYPE_EXTENSIONS[mime] ?? "mp3";
}

const VIDEO_CONTENT_TYPE_EXTENSIONS: Record<string, string> = {
  "video/mp4": "mp4",
  "video/x-matroska": "mkv",
  "video/webm": "webm",
  "video/quicktime": "mov",
  "video/x-m4v": "m4v",
  "video/mp2t": "ts",
};

/** MV 扩展名推断：URL 路径视频扩展名优先，其次 Content-Type，兜底 mp4。 */
function inferVideoExtension(url: URL, contentType: string | null): string {
  const fromPath = extname(url.pathname).slice(1).toLowerCase();
  if (VIDEO_EXTENSIONS.has("." + fromPath)) return fromPath;
  const mime = (contentType ?? "").split(";")[0].trim().toLowerCase();
  return VIDEO_CONTENT_TYPE_EXTENSIONS[mime] ?? "mp4";
}

/** 文件名清理：非法字符替换为 _，去掉首尾点/空格，限长；结果只作 basename 用，防穿越。 */
function sanitizeFilenamePart(value: string): string {
  const cleaned = value
    .replace(/[\\/:*?"<>|\u0000-\u001f\u007f]/g, "_")
    .replace(/\s+/g, " ")
    .replace(/^[.\s]+|[.\s]+$/g, "")
    .trim();
  return cleaned || "未知";
}


// ---------------------------------------------------------------------------
// 二期 MV 下载入库（target='mv'）：文件落 MUSIC_DIR/downloads 与同名音频
// 同目录同 basename（复扫同名挂载口径一致，不另建重复 Recording）；
// 落盘后 ffprobe 可选探测（ffprobe.ts，缺失回落插件声明），
// offsetMs 优先插件声明，其次按歌曲时长与 MV 时长差粗估。
// 归属顺序：请求 recordingId（存活）→ ISRC → 同名音频 stem →
// 占位 Recording（hashId('rec_','mv:'+stem)，与扫描口径一致，
// 音频后加时扫描自愈迁移）。
// ---------------------------------------------------------------------------
interface MvDownloadMeta {
  recordingId?: string;
  songDurationMs?: number;
  mv?: {
    platformMvId?: string;
    pluginId?: string;
    durationMs?: number;
    quality?: string;
    hasAudioTrack?: boolean;
    offsetMs?: number;
    alignConfidence?: number;
  };
}

function parseMvMeta(task: Row): MvDownloadMeta {
  try {
    const parsed = JSON.parse(String(task.meta_json ?? "{}")) as unknown;
    return isRecord(parsed) ? (parsed as MvDownloadMeta) : {};
  } catch {
    return {};
  }
}

async function ingestMvDownload(
  task: Row,
  finalPath: string,
  extension: string,
): Promise<{ recordingId: string; sourceId: string }> {
  const meta = parseMvMeta(task);
  const mv = meta.mv ?? {};
  const relPath = relative(musicDir, finalPath);
  const size = statSync(finalPath).size;
  const ts = nowIso();
  // ffprobe 可选探测：缺失/失败回落 null，用插件声明兜底，不阻断入库
  const probe = await probeMediaFile(finalPath).catch(() => null);
  const mvDurationMs = probe?.durationMs ?? mv.durationMs;

  // 归属解析
  let recordingId: string | null = null;
  if (meta.recordingId) {
    const row = db
      .prepare("SELECT id FROM recordings WHERE id = ? AND deleted = 0")
      .get(meta.recordingId) as Row | undefined;
    if (row) recordingId = String(row.id);
  }
  const isrc = task.isrc == null ? null : String(task.isrc);
  if (!recordingId && isrc) {
    const row = db
      .prepare("SELECT id FROM recordings WHERE isrc = ? AND deleted = 0 ORDER BY created_at ASC LIMIT 1")
      .get(isrc) as Row | undefined;
    if (row) recordingId = String(row.id);
  }
  const stem = stemKey(relPath);
  if (!recordingId) {
    const audioRows = db
      .prepare("SELECT recording_id, locator FROM sources WHERE kind = 'nas_file' AND deleted = 0 ORDER BY locator")
      .all() as Row[];
    // 下载落 downloads/ 与存量音频未必同目录：先同目录 stem，
    // 再退 basename stem（同名多目录按 locator 排序取首个，确定性）
    const hit =
      audioRows.find((r) => stemKey(String(r.locator)) === stem) ??
      audioRows.find(
        (r) => basename(stemKey(String(r.locator))) === basename(stem));
    if (hit) recordingId = String(hit.recording_id);
  }
  if (!recordingId) recordingId = hashId("rec_", "mv:" + stem);

  const existingRec = db.prepare("SELECT * FROM recordings WHERE id = ?").get(recordingId) as
    | Row
    | undefined;
  const songDurationMs =
    meta.songDurationMs ??
    (existingRec?.duration_ms == null ? undefined : Number(existingRec.duration_ms));
  const offsetMs =
    mv.offsetMs ?? estimateOffsetMs(songDurationMs, mvDurationMs) ?? undefined;
  const sourceId = hashId("src_", "mv:" + relPath);

  db.exec("BEGIN");
  try {
    if (!existingRec) {
      db.prepare(
        `INSERT INTO recordings (id, title, artists_json, album, isrc, cover_url, duration_ms, created_at, updated_at, sync_seq)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      ).run(
        recordingId,
        String(task.title),
        String(task.artists_json ?? "[]"),
        task.album == null ? null : String(task.album),
        isrc,
        task.cover_url == null ? null : String(task.cover_url),
        meta.songDurationMs ?? null,
        ts,
        ts,
        nextSyncSeq(),
      );
    } else {
      // 既有 Recording 只补空字段（封面/歌曲时长），标题歌手不被 MV 请求覆盖
      db.prepare(
        `UPDATE recordings SET cover_url = COALESCE(cover_url, ?),
           duration_ms = COALESCE(duration_ms, ?), deleted = 0,
           updated_at = ?, sync_seq = ? WHERE id = ?`,
      ).run(
        task.cover_url == null ? null : String(task.cover_url),
        meta.songDurationMs ?? null,
        ts,
        nextSyncSeq(),
        recordingId,
      );
    }
    db.prepare(
      `INSERT INTO sources (id, recording_id, kind, locator, plugin_id, quality, format,
         size_bytes, availability, width, height, video_codec, audio_codec,
         has_audio_track, duration_ms, offset_ms, align_confidence,
         created_at, updated_at, sync_seq)
       VALUES (?, ?, 'mv', ?, ?, ?, ?, ?, 'available', ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(kind, locator) DO UPDATE SET recording_id = excluded.recording_id,
         plugin_id = COALESCE(excluded.plugin_id, sources.plugin_id),
         quality = COALESCE(excluded.quality, sources.quality),
         format = excluded.format, size_bytes = excluded.size_bytes,
         availability = 'available', deleted = 0,
         width = COALESCE(excluded.width, sources.width),
         height = COALESCE(excluded.height, sources.height),
         video_codec = COALESCE(excluded.video_codec, sources.video_codec),
         audio_codec = COALESCE(excluded.audio_codec, sources.audio_codec),
         has_audio_track = COALESCE(excluded.has_audio_track, sources.has_audio_track),
         duration_ms = COALESCE(excluded.duration_ms, sources.duration_ms),
         offset_ms = COALESCE(excluded.offset_ms, sources.offset_ms),
         align_confidence = COALESCE(excluded.align_confidence, sources.align_confidence),
         updated_at = excluded.updated_at, sync_seq = excluded.sync_seq`,
    ).run(
      sourceId,
      recordingId,
      relPath,
      mv.pluginId ?? null,
      probe?.quality ?? mv.quality ?? null,
      extension,
      size,
      probe?.width ?? null,
      probe?.height ?? null,
      probe?.videoCodec ?? null,
      probe?.audioCodec ?? null,
      probe ? (probe.hasAudioTrack ? 1 : 0)
        : mv.hasAudioTrack == null ? null : mv.hasAudioTrack ? 1 : 0,
      mvDurationMs ?? null,
      offsetMs ?? null,
      mv.alignConfidence ?? null,
      ts,
      ts,
      nextSyncSeq(),
    );
    db.exec("COMMIT");
  } catch (err) {
    db.exec("ROLLBACK");
    throw err;
  }
  return { recordingId, sourceId };
}

/** NAS 曲库已有 nas_file 来源的 Recording 候选（fix48 下载前判重）。 */
function nasDedupCandidates(): DedupCandidate[] {
  const rows = db.prepare(
    `SELECT r.id, r.title, r.artists_json, r.duration_ms, r.isrc,
       GROUP_CONCAT(DISTINCT s.plugin_id) AS source_labels
     FROM recordings r JOIN sources s ON s.recording_id = r.id
     WHERE r.deleted = 0 AND s.kind = 'nas_file' AND s.deleted = 0
       AND s.availability = 'available'
     GROUP BY r.id`,
  ).all() as Row[];
  return rows.map((r) => ({
    id: String(r.id),
    title: String(r.title),
    artists: (() => {
      try {
        const parsed = JSON.parse(String(r.artists_json ?? "[]")) as unknown;
        return Array.isArray(parsed) ? parsed.map(String) : [];
      } catch { return []; }
    })(),
    durationMs: r.duration_ms == null ? null : Number(r.duration_ms),
    isrc: r.isrc == null ? null : String(r.isrc),
    sourceLabels: String(r.source_labels ?? "").split(",")
      .map((v) => v.trim()).filter(Boolean),
  }));
}

/**
 * 存量重复清理（fix48，admin）：先回填 nas_file 内容哈希，
 * 按哈希分组，完全相同文件保留最早一首、其余删文件+来源行
 * （Recording 无存活来源则墓碑）；dryRun 只报告不删。
 * 歌名+歌手+时长疑似重复只报告不自动删（防不同版本误杀）。
 */
async function dedupCleanup(dryRun: boolean): Promise<{
  groups: Array<{ hash: string; keep: string; duplicates: string[] }>;
  removedFiles: number;
  suspected: Array<{ title: string; recordingIds: string[] }>;
}> {
  const rows = db.prepare(
    `SELECT s.id, s.recording_id, s.locator, s.content_hash, s.created_at,
            r.title, r.artists_json, r.duration_ms
     FROM sources s JOIN recordings r ON r.id = s.recording_id
     WHERE s.kind = 'nas_file' AND s.deleted = 0 AND r.deleted = 0
     ORDER BY s.created_at ASC, s.locator ASC`,
  ).all() as Row[];
  for (const row of rows) {
    if (row.content_hash) continue;
    const full = join(musicDir, String(row.locator));
    if (!existsSync(full)) continue;
    const hash = await hashFile(full).catch(() => null);
    if (!hash) continue;
    row.content_hash = hash;
    if (!dryRun) {
      db.prepare("UPDATE sources SET content_hash = ? WHERE id = ?")
        .run(hash, String(row.id));
    }
  }
  const byHash = new Map<string, Row[]>();
  for (const row of rows) {
    if (!row.content_hash) continue;
    const key = String(row.content_hash);
    byHash.set(key, [...(byHash.get(key) ?? []), row]);
  }
  const groups: Array<{ hash: string; keep: string; duplicates: string[] }> = [];
  let removedFiles = 0;
  for (const [hash, group] of byHash) {
    if (group.length < 2) continue;
    const [keep, ...dups] = group;
    groups.push({
      hash,
      keep: String(keep.locator),
      duplicates: dups.map((d) => String(d.locator)),
    });
    if (dryRun) continue;
    for (const dup of dups) {
      rmSync(join(musicDir, String(dup.locator)), { force: true });
      removedFiles++;
      const ts = nowIso();
      db.prepare(
        `UPDATE sources SET deleted = 1, availability = 'unavailable',
           updated_at = ?, sync_seq = ? WHERE id = ?`,
      ).run(ts, nextSyncSeq(), String(dup.id));
      const refs = db.prepare(
        "SELECT COUNT(*) AS n FROM sources WHERE recording_id = ? AND deleted = 0",
      ).get(String(dup.recording_id)) as Row;
      if (Number(refs.n) === 0) {
        db.prepare(
          `UPDATE recordings SET deleted = 1, updated_at = ?, sync_seq = ?
           WHERE id = ? AND deleted = 0`,
        ).run(ts, nextSyncSeq(), String(dup.recording_id));
      }
    }
  }
  // 疑似重复（歌名+歌手+时长±3s，不同 Recording）：只报告
  const candidates = nasDedupCandidates();
  const suspected: Array<{ title: string; recordingIds: string[] }> = [];
  const seenPair = new Set<string>();
  for (const c of candidates) {
    const hit = matchDuplicate(
      { title: c.title, artists: c.artists, durationMs: c.durationMs },
      candidates.filter((o) => o.id !== c.id),
    );
    if (!hit) continue;
    const key = [c.id, hit.candidate.id].sort().join("|");
    if (seenPair.has(key)) continue;
    seenPair.add(key);
    suspected.push({ title: c.title, recordingIds: [c.id, hit.candidate.id] });
  }
  return { groups, removedFiles, suspected };
}

async function runDownloadTask(id: string): Promise<void> {
  const task = getDownloadTask(id);
  if (!task || String(task.status) === "done") return;
  const downloadsDir = join(musicDir, "downloads");
  const tempPath = join(downloadsDir, `.tmp-${id}.part`);
  let finalPath: string | null = null;
  try {
    updateDownloadTask(id, { status: "downloading", progress: 0, error: null });
    let headers: Record<string, string> = {};
    try {
      const parsed = JSON.parse(String(task.headers_json ?? "{}")) as unknown;
      if (isRecord(parsed)) {
        for (const [k, v] of Object.entries(parsed)) if (typeof v === "string") headers[k] = v;
      }
    } catch {
      headers = {};
    }
    const url = new URL(String(task.url));
    const response = await fetch(url, { headers, redirect: "follow" });
    if (!response.ok || !response.body) {
      throw new Error(`download failed: HTTP ${response.status}`);
    }
    const isMv = String(task.target ?? "nas") === "mv";
    const extension = isMv
      ? inferVideoExtension(url, response.headers.get("content-type"))
      : inferExtension(url, response.headers.get("content-type"));
    const artists = (JSON.parse(String(task.artists_json ?? "[]")) as unknown[]).map(String);
    const baseName = sanitizeFilenamePart(
      artists.length > 0 ? `${artists.join(", ")} - ${String(task.title)}` : String(task.title),
    ).slice(0, 180);
    mkdirSync(downloadsDir, { recursive: true });
    // 同名已存在则加 (2)/(3)…，不覆盖既有文件
    let fileName = `${baseName}.${extension}`;
    for (let n = 2; existsSync(join(downloadsDir, fileName)); n++) {
      fileName = `${baseName} (${n}).${extension}`;
    }
    finalPath = join(downloadsDir, basename(fileName));

    const totalBytes = Number(response.headers.get("content-length") ?? 0);
    let downloaded = 0;
    let lastProgress = 0;
    let lastProgressAt = 0;
    const out = createWriteStream(tempPath);
    const reader = response.body.getReader();
    try {
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        if (!value) continue;
        downloaded += value.length;
        if (!out.write(value)) {
          await new Promise<void>((resolvePromise, reject) => {
            out.once("drain", resolvePromise);
            out.once("error", reject);
          });
        }
        if (totalBytes > 0) {
          const progress = Math.min(0.99, downloaded / totalBytes);
          const now = Date.now();
          if (progress - lastProgress >= 0.01 || now - lastProgressAt >= 250) {
            lastProgress = progress;
            lastProgressAt = now;
            updateDownloadTask(id, { progress });
          }
        }
        // 无 Content-Length：downloading 阶段 progress 保持 0（见上方注释）
      }
    } finally {
      out.end();
      await new Promise<void>((resolvePromise) => out.once("close", resolvePromise));
    }
    renameSync(tempPath, finalPath);

    // fix48 内容哈希兜底判重：下载文件与库内已有 nas_file 完全
    // 相同则删新文件、任务直接 done 指向既有 Recording，不重复存。
    let contentHash: string | null = null;
    if (String(task.target ?? "nas") !== "mv") {
      contentHash = await hashFile(finalPath).catch(() => null);
      if (contentHash) {
        const existing = db.prepare(
          `SELECT s.id, s.recording_id, s.plugin_id FROM sources s
           JOIN recordings r ON r.id = s.recording_id
           WHERE s.kind = 'nas_file' AND s.deleted = 0 AND r.deleted = 0
             AND s.content_hash = ? ORDER BY s.created_at ASC LIMIT 1`,
        ).get(contentHash) as Row | undefined;
        // fix176 哈希相同但来源子分类不同允许保留备选；
        // 同来源/双方无标注才跳过，已有无标注不拦已知来源。
        const hashSourceLabel = (() => {
          try {
            const meta = JSON.parse(String(task.meta_json ?? "{}")) as unknown;
            return isRecord(meta) && typeof meta.sourceLabel === "string"
              ? meta.sourceLabel.trim().toLowerCase() : "";
          } catch { return ""; }
        })();
        const existingLabel = existing?.plugin_id == null
          ? "" : String(existing.plugin_id).trim().toLowerCase();
        if (existing && (hashSourceLabel
            ? existingLabel === hashSourceLabel
            : existingLabel === "")) {
          // fix50：哈希判重命中也回填歌词到既有 Recording
          try {
            const meta = JSON.parse(String(task.meta_json ?? "{}")) as unknown;
            if (isRecord(meta) && isRecord(meta.lyrics)) {
              storeLyrics(db, String(existing.recording_id), meta.lyrics);
            }
          } catch { /* 歌词回填失败不阻断判重 */ }
          rmSync(finalPath, { force: true });
          finalPath = null;
          updateDownloadTask(id, {
            status: "done", progress: 1,
            recording_id: String(existing.recording_id),
            source_id: String(existing.id),
            error: "曲库已存在相同文件，已跳过重复下载",
          });
          return;
        }
      }
    }

    // MV 入库（二期）：落 Source(kind='mv')，ffprobe 探测喂元数据/offset
    if (String(task.target ?? "nas") === "mv") {
      updateDownloadTask(id, { status: "ingesting", progress: 0.99 });
      const ingested = await ingestMvDownload(task, finalPath, extension);
      updateDownloadTask(id, {
        status: "done", progress: 1,
        recording_id: ingested.recordingId, source_id: ingested.sourceId, error: null,
      });
      return;
    }

    // ingesting：落 Recording/Source。relPath 相对 MUSIC_DIR；
    // recording id 与 scanLibrary 的 hashId('rec_', relPath) 一致，复扫不重复；
    // 有 ISRC 时优先按 ISRC 匹配已有 Recording 并挂 source（scan 亦保持该归属）。
    updateDownloadTask(id, { status: "ingesting", progress: 0.99 });
    const relPath = relative(musicDir, finalPath);
    const size = statSync(finalPath).size;
    const taskDurationMs = (() => {
      try {
        const meta = JSON.parse(String(task.meta_json ?? "{}")) as unknown;
        return isRecord(meta) && typeof meta.durationMs === "number"
          ? meta.durationMs : null;
      } catch { return null; }
    })();
    const taskSourceLabel = (() => {
      try {
        const meta = JSON.parse(String(task.meta_json ?? "{}")) as unknown;
        return isRecord(meta) && typeof meta.sourceLabel === "string"
          ? meta.sourceLabel : null;
      } catch { return null; }
    })();
    const ts = nowIso();
    const isrc = task.isrc == null ? null : String(task.isrc);
    let recordingId = hashId("rec_", relPath);
    if (isrc) {
      const byIsrc = db
        .prepare("SELECT id FROM recordings WHERE isrc = ? ORDER BY deleted ASC, created_at ASC LIMIT 1")
        .get(isrc) as Row | undefined;
      if (byIsrc) recordingId = String(byIsrc.id);
    }
    db.exec("BEGIN");
    try {
      const existingRec = db.prepare("SELECT * FROM recordings WHERE id = ?").get(recordingId) as
        | Row
        | undefined;
      if (existingRec) {
        // ISRC 匹配到既有 Recording 时只挂 source、保留原标题/歌手；
        // 同路径 hash 命中的则以本次下载元数据为准。
        const isrcMatched = recordingId !== hashId("rec_", relPath);
        db.prepare(
          `UPDATE recordings SET title = ?, artists_json = ?,
             album = COALESCE(?, album), isrc = COALESCE(?, isrc),
             cover_url = COALESCE(?, cover_url),
             duration_ms = COALESCE(duration_ms, ?), deleted = 0,
             updated_at = ?, sync_seq = ? WHERE id = ?`,
        ).run(
          isrcMatched ? String(existingRec.title) : String(task.title),
          isrcMatched ? String(existingRec.artists_json) : String(task.artists_json ?? "[]"),
          task.album == null ? null : String(task.album),
          isrc,
          task.cover_url == null ? null : String(task.cover_url),
          taskDurationMs,
          ts,
          nextSyncSeq(),
          recordingId,
        );
      } else {
        db.prepare(
          `INSERT INTO recordings (id, title, artists_json, album, isrc, cover_url, duration_ms, created_at, updated_at, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(
          recordingId,
          String(task.title),
          String(task.artists_json ?? "[]"),
          task.album == null ? null : String(task.album),
          isrc,
          task.cover_url == null ? null : String(task.cover_url),
          taskDurationMs,
          ts,
          ts,
          nextSyncSeq(),
        );
      }
      db.prepare(
        `INSERT INTO sources (id, recording_id, kind, locator, plugin_id, format, size_bytes, content_hash, availability, created_at, updated_at, sync_seq)
         VALUES (?, ?, 'nas_file', ?, ?, ?, ?, ?, 'available', ?, ?, ?)
         ON CONFLICT(kind, locator) DO UPDATE SET recording_id = excluded.recording_id,
           plugin_id = COALESCE(excluded.plugin_id, sources.plugin_id),
           format = excluded.format, size_bytes = excluded.size_bytes,
           content_hash = COALESCE(excluded.content_hash, sources.content_hash),
           availability = 'available', deleted = 0,
           updated_at = excluded.updated_at, sync_seq = excluded.sync_seq`,
      ).run(
        hashId("src_", "nas_file:" + relPath),
        recordingId,
        relPath,
        taskSourceLabel,
        extension,
        size,
        contentHash,
        ts,
        ts,
        nextSyncSeq(),
      );
      db.exec("COMMIT");
    } catch (err) {
      db.exec("ROLLBACK");
      throw err;
    }
    // fix50：入库同步存歌词（meta_json.lyrics），播 NAS 优先读库内
    try {
      const meta = JSON.parse(String(task.meta_json ?? "{}")) as unknown;
      if (isRecord(meta) && isRecord(meta.lyrics)) {
        storeLyrics(db, recordingId, meta.lyrics);
      }
    } catch { /* 歌词写入失败不阻断入库 */ }
    updateDownloadTask(id, {
      status: "done", progress: 1, recording_id: recordingId,
      source_id: hashId("src_", "nas_file:" + relPath), error: null,
    });
  } catch (err) {
    // 清理临时文件；已 rename 的新文件一并删除，使 retry 从干净状态重来
    rmSync(tempPath, { force: true });
    if (finalPath) rmSync(finalPath, { force: true });
    updateDownloadTask(id, {
      status: "failed",
      error: err instanceof Error ? err.message : String(err),
    });
  }
}

let downloadChain: Promise<void> = Promise.resolve();
function enqueueDownload(id: string): void {
  downloadChain = downloadChain.then(() => runDownloadTask(id)).catch(() => undefined);
}

/** 启动时把未完成任务（pending/downloading/ingesting）重新入队。 */
function requeueUnfinishedDownloads(): void {
  const rows = db
    .prepare(
      "SELECT id FROM download_tasks WHERE status IN ('pending','downloading','ingesting') ORDER BY created_at",
    )
    .all() as Row[];
  for (const row of rows) {
    updateDownloadTask(String(row.id), { status: "pending", progress: 0 });
    enqueueDownload(String(row.id));
  }
}

// ---------------------------------------------------------------------------
// 同步 API（protocol SyncEnvelope / SyncPushRequest / SyncPullResponse）
// 合并：Recording 按 id → ISRC → 指纹 → 模糊匹配（对齐 protocol
// matchConfidence：归一化歌名相等+歌手有交集+时长容差内或缺失+
// 版本标记相同为 high 才自动合并；low 不合并，incoming 独立落库
// 并自动入 match_queue 人工确认，计入 pendingMatches；双方 ISRC/
// 指纹都存在且不同视为确定不同录音，不入队；墓碑信封不入队）；
// 字段冲突 LWW（envelope.updatedAt 较新才覆盖，相等/较旧不覆盖）；
// 歌单成员并集（即使信封较旧也并入，名称等字段仍按 LWW）；
// deleted 墓碑随 pull 传播；引用未知 recording 的收藏/歌单项/历史计入
// pendingMatches 并跳过该项（不整批报错）；格式不合规的信封同样计入并跳过。
// pull 按 sync_seq 游标增量：返回 sync_seq > cursor 的行与新游标（当前最大序号）。
// 一期单用户占位：收藏/历史记录 user_id，但 pull 不按用户过滤（家庭单库）。
// ---------------------------------------------------------------------------
interface EnvelopeInput {
  entity: JsonRecord;
  version: number;
  updatedAt: string;
  deleted: boolean;
}

function isoOr(value: unknown, fallback: string): string {
  if (typeof value === "string" && value) {
    const parsed = Date.parse(value);
    if (!Number.isNaN(parsed)) return new Date(parsed).toISOString();
  }
  return fallback;
}

function normalizeEnvelope(raw: unknown): EnvelopeInput | null {
  if (!isRecord(raw) || !isRecord(raw.entity)) return null;
  const version =
    typeof raw.version === "number" && Number.isFinite(raw.version) && raw.version >= 1
      ? Math.floor(raw.version)
      : 1;
  return {
    entity: raw.entity,
    version,
    updatedAt: isoOr(raw.updatedAt, nowIso()),
    deleted: raw.deleted === true,
  };
}

function strOrNull(value: unknown): string | null {
  return typeof value === "string" && value.trim() ? value.trim() : null;
}

function numOrNull(value: unknown): number | null {
  return typeof value === "number" && Number.isFinite(value) ? value : null;
}

function strArray(value: unknown): string[] {
  return Array.isArray(value) ? value.filter((v): v is string => typeof v === "string") : [];
}

function envelopeOf(row: Row, entity: JsonRecord): JsonRecord {
  const envelope: JsonRecord = {
    entity,
    version: Number(row.version ?? 1),
    updatedAt: String(row.updated_at ?? row.created_at ?? nowIso()),
  };
  if (Number(row.deleted ?? 0) === 1) envelope.deleted = true;
  return envelope;
}

function recordingEntity(row: Row): JsonRecord {
  const entity: JsonRecord = {
    id: String(row.id),
    title: String(row.title),
    artists: strArray(JSON.parse(String(row.artists_json ?? "[]")) as unknown),
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
  if (row.album != null) entity.album = String(row.album);
  if (row.duration_ms != null) entity.durationMs = Number(row.duration_ms);
  if (row.isrc != null) entity.isrc = String(row.isrc);
  if (row.fingerprint != null) entity.fingerprint = String(row.fingerprint);
  if (row.cover_url != null) entity.coverUrl = String(row.cover_url);
  if (row.lyric_id != null) entity.lyricId = String(row.lyric_id);
  return entity;
}

function sourceEntity(row: Row): JsonRecord {
  const entity: JsonRecord = {
    id: String(row.id),
    recordingId: String(row.recording_id),
    kind: String(row.kind),
    locator: String(row.locator),
    availability: String(row.availability),
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
  if (row.plugin_id != null) entity.pluginId = String(row.plugin_id);
  if (row.quality != null) entity.quality = String(row.quality);
  if (row.format != null) entity.format = String(row.format);
  if (row.size_bytes != null) entity.sizeBytes = Number(row.size_bytes);
  return entity;
}

// fix246 客户端下载记录表：只存记录（歌名/状态/目标），
// 不存直链、不据此建下载任务，绝不因同步记录下载文件。
function ensureClientDownloadRecords(): void {
  db.exec(`CREATE TABLE IF NOT EXISTS client_download_records (
    user_id TEXT NOT NULL, id TEXT NOT NULL, title TEXT NOT NULL,
    artists_json TEXT NOT NULL DEFAULT '[]', album TEXT, cover_url TEXT,
    status TEXT NOT NULL DEFAULT 'done', target TEXT NOT NULL DEFAULT 'device',
    recording_id TEXT, requested_quality TEXT, actual_quality TEXT,
    created_at TEXT NOT NULL, updated_at TEXT NOT NULL,
    PRIMARY KEY (user_id, id))`);
  // fix248 下载记录墓碑落服务端：清理后服务器任务记录
  // 不再下行复活、计数同口径排除
  db.exec(`CREATE TABLE IF NOT EXISTS client_download_tombstones (
    user_id TEXT NOT NULL, id TEXT NOT NULL,
    PRIMARY KEY (user_id, id))`);
}

function applySyncPush(body: JsonRecord, userId: string): { pendingMatches: number } {
  const arrays: Record<string, unknown[]> = {};
  for (const key of ["recordings", "sources", "playlists", "favorites", "history", "downloadRecords"]) {
    const value = body[key];
    if (value === undefined) arrays[key] = [];
    else if (Array.isArray(value)) arrays[key] = value;
    else throw httpError(400, "bad_request", `${key} must be an array`);
  }
  let pendingMatches = 0;
  const idMap = new Map<string, string>(); // 客户端 recording id → 服务端 id（ISRC/模糊合并时不同）
  const resolveRecordingId = (id: string): string | null => {
    const mapped = idMap.get(id);
    if (mapped) return mapped;
    const row = db.prepare("SELECT id FROM recordings WHERE id = ?").get(id) as Row | undefined;
    return row ? id : null;
  };

  db.exec("BEGIN");
  try {
    // ---- Recordings ----
    for (const raw of arrays.recordings) {
      const env = normalizeEnvelope(raw);
      const entity = env?.entity;
      const clientId = entity ? strOrNull(entity.id) : null;
      if (!env || !entity || !clientId) {
        pendingMatches++;
        continue;
      }
      let match = db.prepare("SELECT * FROM recordings WHERE id = ?").get(clientId) as
        | Row
        | undefined;
      const incomingIsrc = strOrNull(entity.isrc);
      const incomingFingerprint = strOrNull(entity.fingerprint);
      if (!match && incomingIsrc) {
        // ISRC 精确匹配按 trim+大写归一（对齐 protocol matchKeysOf）
        match = db
          .prepare(
            "SELECT * FROM recordings WHERE UPPER(TRIM(isrc)) = ? ORDER BY deleted ASC, created_at ASC LIMIT 1",
          )
          .get(incomingIsrc.trim().toUpperCase()) as Row | undefined;
      }
      if (!match && incomingFingerprint) {
        match = db
          .prepare(
            "SELECT * FROM recordings WHERE fingerprint = ? ORDER BY deleted ASC, created_at ASC LIMIT 1",
          )
          .get(incomingFingerprint) as Row | undefined;
      }
      // 模糊匹配（对齐 protocol matchConfidence）：high 自动合并；
      // low 不合并，收集候选待 incoming 独立落库后自动入 match_queue。
      // 双方 ISRC 或指纹都存在且不同 = 确定不同录音，不作候选、不入队。
      interface LowCandidate {
        row: Row;
        reasons: MatchReason[];
        durationDiff: number;
      }
      const lowCandidates: LowCandidate[] = [];
      if (!match && strOrNull(entity.title)) {
        const incoming = {
          title: String(entity.title),
          artists: strArray(entity.artists),
          durationMs: numOrNull(entity.durationMs),
        };
        for (const candidate of db
          .prepare("SELECT * FROM recordings WHERE deleted = 0 ORDER BY created_at, id")
          .all() as Row[]) {
          if (String(candidate.id) === clientId) continue;
          const candIsrc = strOrNull(candidate.isrc);
          if (
            incomingIsrc &&
            candIsrc &&
            incomingIsrc.trim().toUpperCase() !== candIsrc.trim().toUpperCase()
          ) {
            continue;
          }
          const candFingerprint = strOrNull(candidate.fingerprint);
          if (
            incomingFingerprint &&
            candFingerprint &&
            incomingFingerprint !== candFingerprint
          ) {
            continue;
          }
          const candDuration =
            candidate.duration_ms == null ? null : Number(candidate.duration_ms);
          const reasons = matchReasons(incoming, {
            title: String(candidate.title),
            artists: strArray(
              JSON.parse(String(candidate.artists_json ?? "[]")) as unknown,
            ),
            durationMs: candDuration,
          });
          if (reasons === null) continue;
          if (reasons.length === 0) {
            match = candidate; // high：自动合并，先前 low 候选作废
            break;
          }
          lowCandidates.push({
            row: candidate,
            reasons,
            durationDiff:
              incoming.durationMs != null && candDuration != null
                ? Math.abs(incoming.durationMs - candDuration)
                : Number.MAX_SAFE_INTEGER,
          });
        }
        if (match) lowCandidates.length = 0;
      }
      const title = strOrNull(entity.title) ?? (match ? String(match.title) : "");
      if (!match && !title) {
        pendingMatches++;
        continue;
      }
      if (match) {
        idMap.set(clientId, String(match.id));
        if (env.updatedAt > String(match.updated_at)) {
          const pick = (key: string, column: string): unknown =>
            key in entity ? entity[key] : match[column];
          db.prepare(
            `UPDATE recordings SET title = ?, artists_json = ?, album = ?, duration_ms = ?,
               isrc = ?, fingerprint = ?, cover_url = ?, lyric_id = ?,
               deleted = ?, version = ?, updated_at = ?, sync_seq = ? WHERE id = ?`,
          ).run(
            title,
            JSON.stringify("artists" in entity ? strArray(entity.artists) : strArray(JSON.parse(String(match.artists_json ?? "[]")) as unknown)),
            strOrNull(pick("album", "album")),
            numOrNull(pick("durationMs", "duration_ms")),
            strOrNull(pick("isrc", "isrc")),
            strOrNull(pick("fingerprint", "fingerprint")),
            strOrNull(pick("coverUrl", "cover_url")),
            strOrNull(pick("lyricId", "lyric_id")),
            env.deleted ? 1 : 0,
            env.version,
            env.updatedAt,
            nextSyncSeq(),
            String(match.id),
          );
        }
      } else {
        const createdAt = isoOr(entity.createdAt, env.updatedAt);
        db.prepare(
          `INSERT INTO recordings (id, title, artists_json, album, duration_ms, isrc, fingerprint,
             cover_url, lyric_id, created_at, updated_at, deleted, version, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(
          clientId,
          title,
          JSON.stringify(strArray(entity.artists)),
          strOrNull(entity.album),
          numOrNull(entity.durationMs),
          strOrNull(entity.isrc),
          strOrNull(entity.fingerprint),
          strOrNull(entity.coverUrl),
          strOrNull(entity.lyricId),
          createdAt,
          env.updatedAt,
          env.deleted ? 1 : 0,
          env.version,
          nextSyncSeq(),
        );
        idMap.set(clientId, clientId);
        // 低置信不合并：incoming 已独立落库（其 sources/歌单/收藏引用
        // 可解析），自动入 match_queue 人工确认；墓碑信封不入队。
        // 最佳候选（原因最少 → 时长差最小 → 先入库）为 recording_id，
        // 其余进 alternatives。重复 push 同 id 走上方 id 命中不再入队；
        // 同 candidateRecordingId+recording_id 的 pending 由
        // enqueueMatchCandidate 去重更新。
        if (!env.deleted && lowCandidates.length > 0) {
          const sorted = [...lowCandidates].sort(
            (x, y) =>
              x.reasons.length - y.reasons.length ||
              x.durationDiff - y.durationDiff ||
              String(x.row.created_at).localeCompare(String(y.row.created_at)) ||
              String(x.row.id).localeCompare(String(y.row.id)),
          );
          const best = sorted[0];
          const candidate: MatchCandidate = {
            title,
            artists: strArray(entity.artists),
            candidateRecordingId: clientId,
            matchReason: best.reasons,
            alternatives: sorted.slice(1).map((alt): MatchAlternative => {
              const alternative: MatchAlternative = {
                recordingId: String(alt.row.id),
                title: String(alt.row.title),
                artists: strArray(
                  JSON.parse(String(alt.row.artists_json ?? "[]")) as unknown,
                ),
                reason: alt.reasons,
              };
              if (alt.row.duration_ms != null) {
                alternative.durationMs = Number(alt.row.duration_ms);
              }
              return alternative;
            }),
          };
          const album = strOrNull(entity.album);
          if (album) candidate.album = album;
          const durationMs = numOrNull(entity.durationMs);
          if (durationMs != null) candidate.durationMs = durationMs;
          if (incomingIsrc) candidate.isrc = incomingIsrc;
          const coverUrl = strOrNull(entity.coverUrl);
          if (coverUrl) candidate.coverUrl = coverUrl;
          enqueueMatchCandidate(
            { db, nowIso, nextSyncSeq },
            candidate,
            String(best.row.id),
            "low",
          );
          pendingMatches++;
        }
      }
    }

    // ---- Sources ----
    const SOURCE_KINDS = new Set(["nas_file", "local_file", "online", "mv", "accompaniment"]);
    for (const raw of arrays.sources) {
      const env = normalizeEnvelope(raw);
      const entity = env?.entity;
      const sourceId = entity ? strOrNull(entity.id) : null;
      const kind = entity ? strOrNull(entity.kind) : null;
      const locator = entity ? strOrNull(entity.locator) : null;
      const recordingId =
        entity && strOrNull(entity.recordingId)
          ? resolveRecordingId(String(entity.recordingId))
          : null;
      if (!env || !entity || !sourceId || !kind || !SOURCE_KINDS.has(kind) || !locator) {
        pendingMatches++;
        continue;
      }
      if (!recordingId) {
        pendingMatches++;
        continue;
      }
      const availability = ["available", "unavailable", "unknown"].includes(
        String(entity.availability),
      )
        ? String(entity.availability)
        : "unknown";
      let match = db.prepare("SELECT * FROM sources WHERE id = ?").get(sourceId) as Row | undefined;
      if (!match) {
        match = db
          .prepare("SELECT * FROM sources WHERE kind = ? AND locator = ?")
          .get(kind, locator) as Row | undefined;
      }
      if (match) {
        if (env.updatedAt > String(match.updated_at)) {
          const collision = db
            .prepare("SELECT id FROM sources WHERE kind = ? AND locator = ? AND id != ?")
            .get(kind, locator, String(match.id)) as Row | undefined;
          if (collision) {
            pendingMatches++;
            continue;
          }
          db.prepare(
            `UPDATE sources SET recording_id = ?, kind = ?, locator = ?, plugin_id = ?,
               quality = ?, format = ?, size_bytes = ?, availability = ?,
               deleted = ?, version = ?, updated_at = ?, sync_seq = ? WHERE id = ?`,
          ).run(
            recordingId,
            kind,
            locator,
            strOrNull(entity.pluginId),
            strOrNull(entity.quality),
            strOrNull(entity.format),
            numOrNull(entity.sizeBytes),
            availability,
            env.deleted ? 1 : 0,
            env.version,
            env.updatedAt,
            nextSyncSeq(),
            String(match.id),
          );
        }
      } else {
        db.prepare(
          `INSERT INTO sources (id, recording_id, kind, locator, plugin_id, quality, format,
             size_bytes, availability, created_at, updated_at, deleted, version, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(
          sourceId,
          recordingId,
          kind,
          locator,
          strOrNull(entity.pluginId),
          strOrNull(entity.quality),
          strOrNull(entity.format),
          numOrNull(entity.sizeBytes),
          availability,
          isoOr(entity.createdAt, env.updatedAt),
          env.updatedAt,
          env.deleted ? 1 : 0,
          env.version,
          nextSyncSeq(),
        );
      }
    }

    // ---- Playlists（字段 LWW + 成员并集） ----
    for (const raw of arrays.playlists) {
      const env = normalizeEnvelope(raw);
      const entity = env?.entity;
      const playlistId = entity ? strOrNull(entity.id) : null;
      if (!env || !entity || !playlistId) {
        pendingMatches++;
        continue;
      }
      const ownerId = strOrNull(entity.ownerId) ?? userId;
      ensureUser(ownerId);
      const name = strOrNull(entity.name) ?? "未命名歌单";
      const memberIds = strArray(entity.recordingIds);
      let match = db.prepare("SELECT * FROM playlists WHERE id = ?").get(playlistId) as
        | Row
        | undefined;
      let changed = false;
      let seqBumped = false;
      if (!match) {
        db.prepare(
          `INSERT INTO playlists (id, name, owner_id, created_at, updated_at, deleted, version, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(
          playlistId,
          name,
          ownerId,
          isoOr(entity.createdAt, env.updatedAt),
          env.updatedAt,
          env.deleted ? 1 : 0,
          env.version,
          nextSyncSeq(),
        );
        match = db.prepare("SELECT * FROM playlists WHERE id = ?").get(playlistId) as Row;
        changed = true;
        seqBumped = true;
      } else if (env.updatedAt > String(match.updated_at)) {
        db.prepare(
          `UPDATE playlists SET name = ?, owner_id = ?, deleted = ?, version = ?,
             updated_at = ?, sync_seq = ? WHERE id = ?`,
        ).run(name, ownerId, env.deleted ? 1 : 0, env.version, env.updatedAt, nextSyncSeq(), playlistId);
        match = db.prepare("SELECT * FROM playlists WHERE id = ?").get(playlistId) as Row;
        changed = true;
        seqBumped = true;
      }
      // 成员并集：墓碑信封不再并入新成员；其余即使信封较旧也并入
      if (!(env.deleted && env.updatedAt >= String(match.updated_at))) {
        const existingItems = new Set(
          (
            db
              .prepare("SELECT recording_id FROM playlist_items WHERE playlist_id = ?")
              .all(playlistId) as Row[]
          ).map((r) => String(r.recording_id)),
        );
        let position =
          Number(
            (
              db
                .prepare(
                  "SELECT COALESCE(MAX(position), -1) AS n FROM playlist_items WHERE playlist_id = ?",
                )
                .get(playlistId) as Row
            ).n,
          ) + 1;
        for (const memberId of memberIds) {
          const resolved = resolveRecordingId(memberId);
          if (!resolved) {
            pendingMatches++;
            continue;
          }
          if (existingItems.has(resolved)) continue;
          db.prepare(
            "INSERT INTO playlist_items (playlist_id, recording_id, position, added_at) VALUES (?, ?, ?, ?)",
          ).run(playlistId, resolved, position++, env.updatedAt);
          existingItems.add(resolved);
          changed = true;
        }
      }
      if (changed && !seqBumped) {
        // 仅成员并集变化（信封不新于库中版本）也要推进游标；
        // updated_at 保持 LWW 语义不回退，客户端靠并集规则合并成员。
        db.prepare("UPDATE playlists SET sync_seq = ? WHERE id = ?").run(nextSyncSeq(), playlistId);
      }
    }

    // ---- Favorites ----
    ensureUser(userId);
    for (const raw of arrays.favorites) {
      const env = normalizeEnvelope(raw);
      const entity = env?.entity;
      const recordingId =
        entity && strOrNull(entity.recordingId)
          ? resolveRecordingId(String(entity.recordingId))
          : null;
      if (!env || !entity || !strOrNull(entity.recordingId)) {
        pendingMatches++;
        continue;
      }
      if (!recordingId) {
        pendingMatches++;
        continue;
      }
      const match = db
        .prepare("SELECT * FROM favorites WHERE user_id = ? AND recording_id = ?")
        .get(userId, recordingId) as Row | undefined;
      const createdAt = isoOr(entity.createdAt, env.updatedAt);
      if (!match) {
        db.prepare(
          `INSERT INTO favorites (user_id, recording_id, created_at, updated_at, deleted, version, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?)`,
        ).run(userId, recordingId, createdAt, env.updatedAt, env.deleted ? 1 : 0, env.version, nextSyncSeq());
      } else if (env.updatedAt > String(match.updated_at ?? match.created_at)) {
        db.prepare(
          `UPDATE favorites SET deleted = ?, version = ?, updated_at = ?, sync_seq = ?
           WHERE user_id = ? AND recording_id = ?`,
        ).run(env.deleted ? 1 : 0, env.version, env.updatedAt, nextSyncSeq(), userId, recordingId);
      }
    }

    // ---- Play history ----
    for (const raw of arrays.history) {
      const env = normalizeEnvelope(raw);
      const entity = env?.entity;
      const historyId = entity ? strOrNull(entity.id) : null;
      const recordingId =
        entity && strOrNull(entity.recordingId)
          ? resolveRecordingId(String(entity.recordingId))
          : null;
      if (!env || !entity || !historyId || !strOrNull(entity.recordingId)) {
        pendingMatches++;
        continue;
      }
      if (!recordingId) {
        pendingMatches++;
        continue;
      }
      const playedAt = isoOr(entity.playedAt, env.updatedAt);
      const match = db.prepare("SELECT * FROM play_history WHERE id = ?").get(historyId) as
        | Row
        | undefined;
      if (!match) {
        db.prepare(
          `INSERT INTO play_history (id, user_id, recording_id, played_at, position_ms, duration_ms,
             created_at, updated_at, deleted, version, sync_seq)
           VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
        ).run(
          historyId,
          userId,
          recordingId,
          playedAt,
          numOrNull(entity.positionMs),
          numOrNull(entity.durationMs),
          env.updatedAt,
          env.updatedAt,
          env.deleted ? 1 : 0,
          env.version,
          nextSyncSeq(),
        );
      } else if (env.updatedAt > String(match.updated_at)) {
        db.prepare(
          `UPDATE play_history SET recording_id = ?, played_at = ?, position_ms = ?, duration_ms = ?,
             deleted = ?, version = ?, updated_at = ?, sync_seq = ? WHERE id = ?`,
        ).run(
          recordingId,
          playedAt,
          numOrNull(entity.positionMs),
          numOrNull(entity.durationMs),
          env.deleted ? 1 : 0,
          env.version,
          env.updatedAt,
          nextSyncSeq(),
          historyId,
        );
      }
    }

    // ---- fix246 下载记录（只记录不下载：不上报直链，
    // 服务端不据此建 download_tasks）----
    ensureClientDownloadRecords();
    // fix246 阻断小修：清理墓碑删行 + 历史 sync: 增殖行清掉，
    // 已清理下载记录不再下行复活
    const tombstones = Array.isArray(body.downloadRecordTombstones)
      ? body.downloadRecordTombstones : [];
    for (const rawId of tombstones) {
      const tombId = strOrNull(rawId);
      if (!tombId) continue;
      db.prepare(
        "DELETE FROM client_download_records WHERE user_id = ? AND id = ?",
      ).run(userId, tombId);
      db.prepare(
        "INSERT OR IGNORE INTO client_download_tombstones " +
        "(user_id, id) VALUES (?, ?)",
      ).run(userId, tombId);
    }
    db.prepare(
      "DELETE FROM client_download_records WHERE user_id = ? AND id LIKE 'sync:%'",
    ).run(userId);
    for (const raw of arrays.downloadRecords) {
      if (!isRecord(raw)) { pendingMatches++; continue; }
      const recordId = strOrNull(raw.id);
      const title = strOrNull(raw.title);
      if (!recordId || !title) { pendingMatches++; continue; }
      // 他机镜像行绝不再入库，防 sync:sync: 增殖
      if (recordId.startsWith("sync:")) continue;
      db.prepare(
        "DELETE FROM client_download_tombstones " +
        "WHERE user_id = ? AND id = ?",
      ).run(userId, recordId);
      const updatedAt = isoOr(raw.updatedAt, nowIso());
      const existing = db
        .prepare("SELECT updated_at FROM client_download_records WHERE user_id = ? AND id = ?")
        .get(userId, recordId) as Row | undefined;
      if (existing && String(existing.updated_at) >= updatedAt) continue;
      db.prepare(
        `INSERT INTO client_download_records
           (user_id, id, title, artists_json, album, cover_url, status,
            target, recording_id, requested_quality, actual_quality,
            created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
         ON CONFLICT(user_id, id) DO UPDATE SET
           title = excluded.title, artists_json = excluded.artists_json,
           album = excluded.album, cover_url = excluded.cover_url,
           status = excluded.status, target = excluded.target,
           recording_id = excluded.recording_id,
           requested_quality = excluded.requested_quality,
           actual_quality = excluded.actual_quality,
           updated_at = excluded.updated_at`,
      ).run(
        userId, recordId, title,
        JSON.stringify(strArray(raw.artists)),
        strOrNull(raw.album), strOrNull(raw.coverUrl),
        strOrNull(raw.status) ?? "done",
        strOrNull(raw.target) ?? "device",
        strOrNull(raw.recordingId),
        strOrNull(raw.requestedQuality),
        strOrNull(raw.actualQuality),
        isoOr(raw.createdAt, updatedAt), updatedAt,
      );
    }

    db.exec("COMMIT");
  } catch (err) {
    db.exec("ROLLBACK");
    throw err;
  }
  return { pendingMatches };
}

function syncPull(cursor: number, pendingMatches: number, userId?: string): JsonRecord {
  // fix253 收藏全量下行（同下载记录口径）：游标增量会让
  // 合并时被跳过/游标已越过的收藏永远补不回，计数全量
  // 口径差一条永远不一致；按 user 过滤，附带其引用
  // recordings（游标外也补，客户端合并幂等）
  const favoriteRows = (
    userId
      ? db.prepare(
          "SELECT * FROM favorites WHERE user_id = ? ORDER BY sync_seq",
        ).all(userId) as Row[]
      : db.prepare(
          "SELECT * FROM favorites WHERE sync_seq > ? ORDER BY sync_seq",
        ).all(cursor) as Row[]
  );
  const recordingRows = db.prepare(
    "SELECT * FROM recordings WHERE sync_seq > ? ORDER BY sync_seq",
  ).all(cursor) as Row[];
  const seenRecordingIds = new Set(recordingRows.map((r) => String(r.id)));
  for (const fav of favoriteRows) {
    if (Number(fav.deleted ?? 0) === 1) continue;
    const rid = String(fav.recording_id);
    if (seenRecordingIds.has(rid)) continue;
    const row = db.prepare("SELECT * FROM recordings WHERE id = ?")
      .get(rid) as Row | undefined;
    if (row) {
      recordingRows.push(row);
      seenRecordingIds.add(rid);
    }
  }
  const recordings = recordingRows.map(
    (row) => envelopeOf(row, recordingEntity(row)));
  const sources = (
    db.prepare("SELECT * FROM sources WHERE sync_seq > ? ORDER BY sync_seq").all(cursor) as Row[]
  ).map((row) => envelopeOf(row, sourceEntity(row)));
  const playlistRows = db
    .prepare("SELECT * FROM playlists WHERE sync_seq > ? ORDER BY sync_seq")
    .all(cursor) as Row[];
  const playlists = playlistRows.map((row) => {
    const items = db
      .prepare(
        "SELECT recording_id FROM playlist_items WHERE playlist_id = ? ORDER BY position, added_at",
      )
      .all(String(row.id)) as Row[];
    return envelopeOf(row, {
      id: String(row.id),
      name: String(row.name),
      ownerId: String(row.owner_id),
      recordingIds: items.map((item) => String(item.recording_id)),
      createdAt: String(row.created_at),
      updatedAt: String(row.updated_at),
    });
  });
  const favorites = favoriteRows.map((row) =>
    envelopeOf(
      { ...row, updated_at: row.updated_at ?? row.created_at },
      { recordingId: String(row.recording_id), createdAt: String(row.created_at) },
    ),
  );
  const history = (
    db.prepare("SELECT * FROM play_history WHERE sync_seq > ? ORDER BY sync_seq").all(cursor) as Row[]
  ).map((row) => {
    const entity: JsonRecord = {
      id: String(row.id),
      recordingId: String(row.recording_id),
      playedAt: String(row.played_at),
    };
    if (row.position_ms != null) entity.positionMs = Number(row.position_ms);
    if (row.duration_ms != null) entity.durationMs = Number(row.duration_ms);
    return envelopeOf(row, entity);
  });
  // fix246 下载记录下行（只记录，客户端不据此下载文件）
  ensureClientDownloadRecords();
  const downloadRecords = (
    userId
      ? db.prepare(
          "SELECT * FROM client_download_records WHERE user_id = ? ORDER BY created_at, id",
        ).all(userId) as Row[]
      : []
  ).map((row) => ({
    id: String(row.id),
    title: String(row.title),
    artists: strArray(JSON.parse(String(row.artists_json ?? "[]")) as unknown),
    album: row.album == null ? undefined : String(row.album),
    coverUrl: row.cover_url == null ? undefined : String(row.cover_url),
    status: String(row.status),
    target: String(row.target),
    recordingId: row.recording_id == null ? undefined : String(row.recording_id),
    requestedQuality: row.requested_quality == null ? undefined : String(row.requested_quality),
    actualQuality: row.actual_quality == null ? undefined : String(row.actual_quality),
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  }));
  // fix248 服务器下载任务同为下载记录下行落行（此前计数
  // 含任务、下行不含，同步后仍不一致）；墓碑排除，
  // 与客户端记录同 id 去重，只记录不下载文件
  if (userId) {
    const seen = new Set(downloadRecords.map((r) => r.id));
    const tombstoned = new Set(
      (db.prepare(
        "SELECT id FROM client_download_tombstones WHERE user_id = ?",
      ).all(userId) as Row[]).map((r) => String(r.id)),
    );
    for (const row of db.prepare(
      "SELECT * FROM download_tasks ORDER BY created_at, id",
    ).all() as Row[]) {
      const taskId = String(row.id);
      if (seen.has(taskId) || tombstoned.has(taskId)) continue;
      downloadRecords.push({
        id: taskId,
        title: String(row.title),
        artists: strArray(JSON.parse(String(row.artists_json ?? "[]")) as unknown),
        album: row.album == null ? undefined : String(row.album),
        coverUrl: row.cover_url == null ? undefined : String(row.cover_url),
        status: String(row.status) === "done" ? "done" : "failed",
        target: String(row.target),
        recordingId: row.recording_id == null ? undefined : String(row.recording_id),
        actualQuality: row.quality == null ? undefined : String(row.quality),
        createdAt: String(row.created_at),
        updatedAt: String(row.updated_at),
      });
    }
  }
  return {
    recordings,
    sources,
    playlists,
    favorites,
    history,
    downloadRecords,
    cursor: String(syncSeqCounter),
    pendingMatches,
  };
}

function parseCursor(raw: unknown): number {
  if (raw === undefined || raw === null || raw === "") return 0;
  const n = Number(raw);
  if (!Number.isInteger(n) || n < 0) {
    throw httpError(400, "bad_cursor", "cursor must be a non-negative integer string");
  }
  return n;
}

// ---------------------------------------------------------------------------
// Web 管理后台（最小版）：内嵌单页 HTML，零依赖、无外部资源。
// 页面 JS fetch 现有 API（/health、/api/admin/overview、/api/downloads、
// /api/library、POST /api/scan、POST /api/auth/login）渲染；
// token 存 localStorage，401 时显示登录表单。动态文本一律经 esc() 转义后拼 HTML。
// 注意：下方模板字符串内不得出现反引号与 ${ 序列，内嵌 JS 只用字符串拼接。
// ---------------------------------------------------------------------------
const ADMIN_HTML = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>五音不全 · 管理后台</title>
<style>
  * { box-sizing: border-box; }
  body { font-family: system-ui, -apple-system, "Segoe UI", sans-serif; margin: 0; background: #f6f7f9; color: #1c2330; }
  header { background: #1c2330; color: #fff; padding: 16px 20px; display: flex; flex-wrap: wrap; gap: 12px; align-items: center; }
  header h1 { font-size: 20px; margin: 0; flex: 1 1 auto; }
  .layout { max-width: 1240px; margin: 0 auto; padding: 16px; display: flex; gap: 16px; align-items: flex-start; }
  nav.side { flex: 0 0 184px; display: grid; gap: 6px; position: sticky; top: 16px; }
  nav.side button { background: #fff; color: #1c2330; border: 1px solid #dde2ea; text-align: left; display: flex; justify-content: space-between; align-items: center; gap: 8px; }
  nav.side button.active { background: #2563eb; color: #fff; border-color: #2563eb; }
  .menu-badge { background: #e5e9f0; color: #1c2330; border-radius: 999px; padding: 1px 8px; font-size: 12px; }
  nav.side button.active .menu-badge { background: rgba(255, 255, 255, .25); color: #fff; }
  main { flex: 1 1 auto; min-width: 0; display: grid; gap: 16px; }
  #action-status { margin: 0; }
  #action-status:empty { display: none; }
  .stat.goto { cursor: pointer; }
  .stat.goto:hover { outline: 1px solid #2563eb; }
  @media (max-width: 720px) {
    .layout { flex-direction: column; padding: 12px; }
    nav.side { flex: none; width: 100%; display: flex; overflow-x: auto; position: static; padding-bottom: 4px; }
    nav.side button { flex: 0 0 auto; white-space: nowrap; }
    main { width: 100%; }
  }
  section { background: #fff; border: 1px solid #dde2ea; border-radius: 10px; padding: 16px; }
  section h2 { font-size: 16px; margin: 0 0 12px; }
  button { background: #2563eb; color: #fff; border: 0; border-radius: 6px; padding: 8px 14px; cursor: pointer; font-size: 14px; }
  button.secondary { background: #e5e9f0; color: #1c2330; }
  button:disabled { opacity: .55; cursor: default; }
  input, select { padding: 8px 10px; border: 1px solid #c4ccd8; border-radius: 6px; font-size: 14px; max-width: 100%; min-width: 0; }
  ul.plain li, .muted, .error { overflow-wrap: anywhere; }
  .row { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
  .muted { color: #667085; font-size: 13px; }
  .error { color: #b42318; }
  .stats { display: grid; grid-template-columns: repeat(auto-fill, minmax(140px, 1fr)); gap: 10px; }
  .stat { background: #f6f7f9; border-radius: 8px; padding: 10px; }
  .stat b { display: block; font-size: 20px; }
  ul.plain { list-style: none; margin: 0; padding: 0; display: grid; gap: 8px; }
  ul.plain li { border: 1px solid #e5e9f0; border-radius: 8px; padding: 10px; }
  .badge { display: inline-block; padding: 1px 8px; border-radius: 999px; background: #e5e9f0; font-size: 12px; }
  .badge.done { background: #d3f8df; } .badge.failed { background: #fecdca; }
  .badge.downloading, .badge.ingesting { background: #dbeafe; }
  .bar { height: 8px; background: #e5e9f0; border-radius: 999px; overflow: hidden; margin-top: 6px; }
  .bar > div { height: 100%; background: #2563eb; }
  [hidden] { display: none !important; }
</style>
</head>
<body data-admin-page="music-fusion">
<header>
  <h1>五音不全 · 管理后台</h1>
  <a href="/player" style="color:#9db8e8">Web 播放</a>
  <a href="/mini" style="color:#9db8e8">迷你播放 / 桌面歌词</a>
  <button id="scan-btn" type="button">扫描曲库</button>
  <button id="refresh-btn" type="button" class="secondary">刷新</button>
  <span id="current-user" class="muted" style="color:#c7d2e0"></span>
  <button id="logout-btn" type="button" class="secondary" hidden>退出登录</button>
</header>
<div class="layout">
<nav class="side" id="admin-nav" aria-label="管理后台菜单">
  <button type="button" data-menu="overview" class="active">概览</button>
  <button type="button" data-menu="library">曲库<span class="menu-badge" data-badge="library" hidden></span></button>
  <button type="button" data-menu="sources">来源与插件<span class="menu-badge" data-badge="sources" hidden></span></button>
  <button type="button" data-menu="downloads">下载任务<span class="menu-badge" data-badge="downloads" hidden></span></button>
  <button type="button" data-menu="users">用户与同步<span class="menu-badge" data-badge="users" hidden></span></button>
  <button type="button" data-menu="settings">系统设置</button>
</nav>
<main>
  <p id="action-status" class="muted"></p>
  <section id="auth-section" data-menu="users" hidden>
    <h2>当前用户</h2>
    <p id="auth-status" class="muted">加载中…</p>
  </section>
  <section data-menu="overview">
    <h2>服务与同步状态</h2>
    <div id="health-info" class="muted">加载中…</div>
    <div id="overview-info" style="margin-top:12px">加载中…</div>
  </section>
  <section id="users-section" data-menu="users" data-admin-only="1" hidden>
    <h2>用户管理</h2>
    <form id="create-user-form" class="row">
      <input id="new-username" placeholder="新用户名" autocomplete="off">
      <input id="new-password" type="password" placeholder="密码（至少 6 位）" autocomplete="new-password">
      <select id="new-role">
        <option value="user">普通用户</option>
        <option value="admin">管理员</option>
      </select>
      <button id="create-user-btn" type="submit">建号</button>
    </form>
    <div id="users-list" class="muted" style="margin-top:12px">加载中…</div>
  </section>
  <section id="health-section" data-menu="library" data-admin-only="1" hidden>
    <h2>曲库健康</h2>
    <div id="health-stats" class="muted">加载中…</div>
  </section>
  <section id="match-section" data-menu="library" data-admin-only="1" hidden>
    <h2>匹配确认队列</h2>
    <div id="match-list" class="muted">加载中…</div>
  </section>
  <section id="plugins-section" data-menu="sources" hidden>
    <h2>插件清单</h2>
    <p class="muted">插件本体在客户端执行，服务端仅同步清单（名称 / 版本 / 格式 / 能力 / 启停状态），不存储、不运行插件代码。登记同 id 即更新清单，启停状态在重登记时保留；本区全员可见，写操作走接口鉴权（未登录时需先登录）。</p>
    <form id="register-plugin-form">
      <div class="row">
        <input id="plugin-id" placeholder="插件 id（如 plug-demo）" autocomplete="off">
        <input id="plugin-name" placeholder="名称" autocomplete="off">
        <input id="plugin-version" placeholder="版本（如 1.0.0）" autocomplete="off">
        <select id="plugin-format">
          <option value="musicfree">MusicFree</option>
          <option value="lx">LX</option>
        </select>
        <input id="plugin-author" placeholder="作者（可选）" autocomplete="off">
        <input id="plugin-source-url" placeholder="来源 URL（可选）" autocomplete="off">
      </div>
      <div class="row" style="margin-top:8px">
        <span class="muted">能力：</span>
        <label><input type="checkbox" name="plugin-cap" value="search"> 搜索</label>
        <label><input type="checkbox" name="plugin-cap" value="play"> 播放</label>
        <label><input type="checkbox" name="plugin-cap" value="lyric"> 歌词</label>
        <label><input type="checkbox" name="plugin-cap" value="download"> 下载</label>
        <label><input type="checkbox" name="plugin-cap" value="mv"> MV</label>
        <label><input type="checkbox" name="plugin-cap" value="accompaniment"> 伴奏</label>
        <label><input type="checkbox" name="plugin-cap" value="radio"> 电台</label>
        <button id="register-plugin-btn" type="submit">登记 / 更新</button>
      </div>
    </form>
    <div id="plugins-list" class="muted" style="margin-top:12px">加载中…</div>
  </section>
  <section data-menu="downloads" hidden>
    <h2>下载任务</h2>
    <div id="downloads-list" class="muted">加载中…</div>
  </section>
  <section data-menu="library" hidden>
    <h2>曲库</h2>
    <div id="library-list" class="muted">加载中…</div>
  </section>
  <section data-menu="settings" hidden>
    <h2>系统设置</h2>
    <div class="row">
      <button id="settings-scan-btn" type="button" hidden>扫描曲库</button>
      <button id="settings-refresh-btn" type="button" class="secondary">刷新</button>
    </div>
    <p class="muted">服务说明：本服务端提供曲库扫描、下载入库、数据同步与插件清单同步；插件本体在客户端执行，服务端不存储、不运行插件代码。扫描曲库会重新扫描音乐目录并更新曲库，刷新会重新拉取各区数据；Web 播放与迷你播放入口在顶栏。创建管理员账号后将要求登录，普通用户仅可见自己的同步与下载。</p>
  </section>
</main>
</div>
<script>
(function () {
  'use strict';
  var TOKEN_KEY = 'music-fusion-admin-token';
  var STATUS_LABELS = { pending: '等待中', downloading: '下载中', ingesting: '入库中', done: '已完成', failed: '失败' };
  var CAP_LABELS = { search: '搜索', play: '播放', lyric: '歌词', download: '下载', mv: 'MV', accompaniment: '伴奏', radio: '电台' };
  var REASON_LABELS = { version_mismatch: '版本标记不同', duration_mismatch: '时长超容差', artist_mismatch: '歌手无交集/缺失' };
  var lastPlugins = [];
  var currentMenu = 'overview';
  var isAdminUser = false;

  function $(id) { return document.getElementById(id); }
  function esc(value) {
    return String(value == null ? '' : value)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function showMenu(name) {
    currentMenu = name;
    var buttons = document.querySelectorAll('#admin-nav button[data-menu]');
    for (var i = 0; i < buttons.length; i++) {
      buttons[i].classList.toggle('active', buttons[i].getAttribute('data-menu') === name);
    }
    var sections = document.querySelectorAll('main section[data-menu]');
    for (var j = 0; j < sections.length; j++) {
      var adminOnly = sections[j].getAttribute('data-admin-only') === '1';
      sections[j].hidden = sections[j].getAttribute('data-menu') !== name ||
        (adminOnly && !isAdminUser);
    }
  }
  function setAdminUser(isAdmin) {
    isAdminUser = !!isAdmin;
    $('scan-btn').hidden = !isAdminUser;
    $('settings-scan-btn').hidden = !isAdminUser;
    showMenu(currentMenu);
  }
  function setBadge(menu, count) {
    var el = document.querySelector('[data-badge="' + menu + '"]');
    if (!el || count == null) return;
    el.textContent = String(count);
    el.hidden = false;
  }
  function getToken() {
    try { return localStorage.getItem(TOKEN_KEY) || ''; } catch (e) { return ''; }
  }
  function setToken(token) {
    try {
      if (token) localStorage.setItem(TOKEN_KEY, token);
      else localStorage.removeItem(TOKEN_KEY);
    } catch (e) { /* localStorage 不可用时仅本次会话无 token */ }
    updateAuthUi();
  }
  function updateAuthUi() {
    $('logout-btn').hidden = !getToken();
  }
  function redirectLogin() {
    try { localStorage.removeItem(TOKEN_KEY); } catch (e) {}
    document.cookie = 'mf_token=; Path=/; Max-Age=0; SameSite=Lax';
    location.href = '/login?next=' + encodeURIComponent(location.pathname);
  }
  function loadMe() {
    return api('/api/auth/me').then(function (data) {
      var u = data.user || {};
      var roleLabel = u.role === 'admin' ? '管理员' : '普通用户';
      $('current-user').textContent = u.username ? (u.username + '（' + roleLabel + '）') : '';
      $('auth-status').textContent = data.authRequired
        ? ('已登录：' + u.username + '（' + roleLabel + '）' +
           (u.role === 'admin' ? '，可管理用户与曲库。' : '，仅可见自己的同步与下载。'))
        : '服务端未设置密码（开放模式），管理数据直接可见；创建管理员账号后将要求登录。';
      $('logout-btn').hidden = !data.authRequired;
      setAdminUser(!data.authRequired || u.role === 'admin');
    }).catch(function () { /* 401 已由 api() 跳登录页 */ });
  }
  function setAction(message, isError) {
    $('action-status').innerHTML = isError
      ? '<span class="error">' + esc(message) + '</span>' : esc(message);
  }

  function api(path, options) {
    options = options || {};
    var headers = {};
    var key;
    if (options.headers) for (key in options.headers) headers[key] = options.headers[key];
    var token = getToken();
    if (token) headers['Authorization'] = 'Bearer ' + token;
    return fetch(path, { method: options.method || 'GET', headers: headers, body: options.body })
      .then(function (res) {
        return res.text().then(function (text) {
          var data = null;
          try { data = text ? JSON.parse(text) : null; } catch (e) { data = null; }
          if (res.status === 401) {
            // token 已失效/过期：清掉本地残留，避免界面仍显示「已登录」
            // 且每轮轮询都拿坏 token 重试。
            if (token) setToken('');
            redirectLogin();
            var err401 = new Error('unauthorized');
            err401.status = 401;
            throw err401;
          }
          if (!res.ok) {
            var msg = data && data.error && data.error.message ? data.error.message : ('HTTP ' + res.status);
            var errHttp = new Error(msg);
            errHttp.status = res.status;
            throw errHttp;
          }
          return data;
        });
      });
  }
  function errorHtml(err) {
    if (err && err.status === 401) return '<span class="error">登录已过期，正在跳转登录页…</span>';
    return '<span class="error">加载失败：' + esc(err && err.message ? err.message : err) + '</span>';
  }
  function stat(label, value, gotoMenu) {
    return '<div class="stat' + (gotoMenu ? ' goto" data-goto="' + esc(gotoMenu) : '') +
      '"><b>' + esc(value) + '</b>' + esc(label) + '</div>';
  }

  function loadHealth() {
    return api('/health').then(function (data) {
      $('health-info').textContent =
        '服务：' + data.service + ' · 状态：' + (data.ok ? '正常' : '异常') + ' · 曲目数：' + data.trackCount;
    }).catch(function (err) { $('health-info').innerHTML = errorHtml(err); });
  }

  function loadOverview() {
    return api('/api/admin/overview').then(function (data) {
      var o = data.overview;
      var d = o.downloads.byStatus;
      setAdminUser(!o.authRequired || o.currentRole === 'admin');
      setBadge('library', o.trackCount);
      setBadge('sources', o.sourceCount);
      setBadge('downloads', o.downloads.total);
      setBadge('users', o.userCount);
      $('overview-info').innerHTML =
        '<div class="stats">' +
        stat('曲目', o.trackCount, 'library') + stat('来源', o.sourceCount, 'sources') +
        stat('不可用来源', o.unavailableSourceCount, 'sources') +
        stat('歌单', o.playlistCount, 'users') +
        stat('收藏', o.favoriteCount, 'users') + stat('播放历史', o.historyCount, 'users') +
        stat('下载任务', o.downloads.total, 'downloads') +
        stat('下载进行中', o.downloads.active, 'downloads') +
        stat('下载已完成', d.done || 0, 'downloads') +
        stat('下载失败', d.failed || 0, 'downloads') +
        stat('同步游标', o.sync.cursor, 'users') +
        '</div>' +
        '<p class="muted">同步实体计数（含墓碑）：曲目 ' + esc(o.sync.counts.recordings) +
        ' · 来源 ' + esc(o.sync.counts.sources) + ' · 歌单 ' + esc(o.sync.counts.playlists) +
        ' · 收藏 ' + esc(o.sync.counts.favorites) + ' · 历史 ' + esc(o.sync.counts.history) +
        '；当前用户 ' + esc(o.currentUser) + '；鉴权 ' + (o.authRequired ? '已开启' : '未开启') +
        '；生成时间 ' + esc(o.generatedAt) + '</p>';
    }).catch(function (err) {
      if (err && err.status === 403) {
        $('overview-info').innerHTML = '<span class="muted">普通用户仅可见自己的同步与下载（见「下载任务」与「曲库」菜单）。</span>';
        return;
      }
      $('overview-info').innerHTML = errorHtml(err);
    });
  }

  function loadUsers() {
    return api('/api/users').then(function (data) {
      var users = data.users || [];
      if (!users.length) {
        $('users-list').innerHTML = '<span class="muted">暂无用户。</span>';
        return;
      }
      $('users-list').innerHTML = '<ul class="plain">' + users.map(function (u) {
        var roleLabel = u.role === 'admin' ? '管理员' : '普通用户';
        var otherRole = u.role === 'admin' ? 'user' : 'admin';
        var otherLabel = u.role === 'admin' ? '降为普通用户' : '升为管理员';
        return '<li><div class="row"><strong>' + esc(u.username) + '</strong>' +
          '<span class="badge">' + esc(roleLabel) + '</span>' +
          '<span class="muted">创建于 ' + esc(u.createdAt) + '</span>' +
          '<button type="button" class="secondary" data-role-id="' + esc(u.id) +
          '" data-role-value="' + otherRole + '">' + otherLabel + '</button>' +
          '<button type="button" class="secondary" data-delete-user-id="' + esc(u.id) +
          '">删除</button></div></li>';
      }).join('') + '</ul>';
    }).catch(function (err) {
      if (err && err.status === 403) {
        $('users-list').innerHTML = '<span class="muted">仅管理员可见用户管理。</span>';
        setAdminUser(false);
        return;
      }
      // 401/500/断网不是「非管理员」，保留区块并如实报错，避免误导。
      $('users-list').innerHTML = errorHtml(err);
    });
  }

  function sampleList(label, block) {
    if (!block || !block.count) return '';
    var names = (block.sample || []).map(function (r) {
      return esc(r.title) + '（' + esc((r.artists || []).join(' / ') || '未知歌手') + '）';
    }).join('、');
    return '<p class="muted">' + esc(label) + '样本：' + names + '</p>';
  }

  function loadHealthStats() {
    return api('/api/admin/library-health').then(function (data) {
      var h = data.health;
      $('health-stats').innerHTML =
        '<div class="stats">' +
        stat('曲目', h.totalRecordings) + stat('来源', h.totalSources) +
        stat('未匹配/无可用来源', h.unmatched.count) +
        stat('重复组', h.duplicates.groupCount) +
        stat('重复曲目', h.duplicates.recordingCount) +
        stat('同ISRC重复组', h.duplicates.isrcGroupCount) +
        stat('缺封面', h.missingCover.count) +
        stat('缺专辑', h.missingAlbum.count) +
        stat('缺歌手', h.missingArtists.count) +
        stat('缺时长', h.missingDuration.count) +
        stat('缺歌词', h.missingLyric.count) +
        stat('待确认匹配', h.pendingMatchCount) +
        '</div>' +
        sampleList('未匹配', h.unmatched) +
        sampleList('缺封面', h.missingCover) +
        sampleList('缺歌手', h.missingArtists);
    }).catch(function (err) { $('health-stats').innerHTML = errorHtml(err); });
  }

  function loadMatchQueue() {
    return api('/api/admin/match-queue?status=pending').then(function (data) {
      var items = data.items || [];
      if (!items.length) {
        $('match-list').innerHTML = '<span class="muted">暂无待确认匹配。</span>';
        return;
      }
      // 10s 轮询会整表重渲染：先记下用户已改的目标 ID 与焦点，
      // 渲染后恢复，避免打字打到一半被轮询清掉/失焦。
      var typedTargets = {};
      var focusedTargetId = null;
      var oldInputs = $('match-list').querySelectorAll('input[data-match-target]');
      for (var k = 0; k < oldInputs.length; k++) {
        typedTargets[oldInputs[k].getAttribute('data-match-target')] = oldInputs[k].value;
        if (document.activeElement === oldInputs[k]) {
          focusedTargetId = oldInputs[k].getAttribute('data-match-target');
        }
      }
      $('match-list').innerHTML = '<ul class="plain">' + items.map(function (item) {
        var c = item.candidate || {};
        var title = c.title || '(无标题候选)';
        var artists = (c.artists || []).join(' / ');
        var sourceText = c.source && c.source.locator
          ? '来源 ' + esc(c.source.kind || 'online') + '：' + esc(c.source.locator)
          : (c.candidateRecordingId ? '候选曲目 ' + esc(c.candidateRecordingId)
            : (c.sourceId ? '来源 ' + esc(c.sourceId) : ''));
        var reasons = (c.matchReason || []).map(function (r) {
          return REASON_LABELS[r] || r;
        }).join('、');
        var altCount = (c.alternatives || []).length;
        var reasonText = reasons
          ? '低置信原因：' + esc(reasons) +
            (altCount ? '；另有 ' + altCount + ' 个备选候选' : '')
          : '';
        return '<li><div class="row"><strong>' + esc(title) + '</strong>' +
          (artists ? '<span class="muted">' + esc(artists) + '</span>' : '') +
          '<span class="badge">置信度 ' + esc(item.confidence) + '</span></div>' +
          (sourceText ? '<div class="muted">' + sourceText + '</div>' : '') +
          (reasonText ? '<div class="muted">' + reasonText + '</div>' : '') +
          '<div class="row" style="margin-top:8px">' +
          '<input placeholder="目标 Recording ID" value="' +
          esc(typedTargets[item.id] != null ? typedTargets[item.id] : (item.recordingId || '')) +
          '" data-match-target="' + esc(item.id) + '">' +
          '<button type="button" data-confirm-match="' + esc(item.id) + '">确认合并</button>' +
          '<button type="button" class="secondary" data-reject-match="' + esc(item.id) +
          '">拒绝</button></div></li>';
      }).join('') + '</ul>';
      if (focusedTargetId) {
        var newInputs = $('match-list').querySelectorAll('input[data-match-target]');
        for (var m = 0; m < newInputs.length; m++) {
          if (newInputs[m].getAttribute('data-match-target') === focusedTargetId) {
            newInputs[m].focus();
            var len = newInputs[m].value.length;
            if (newInputs[m].setSelectionRange) newInputs[m].setSelectionRange(len, len);
            break;
          }
        }
      }
    }).catch(function (err) { $('match-list').innerHTML = errorHtml(err); });
  }

  function loadPlugins() {
    return api('/api/plugins').then(function (data) {
      var plugins = data.plugins || [];
      lastPlugins = plugins;
      if (!plugins.length) {
        $('plugins-list').innerHTML = '<span class="muted">暂无登记插件，可用上方表单登记清单。</span>';
        return;
      }
      $('plugins-list').innerHTML = '<ul class="plain">' + plugins.map(function (p) {
        var caps = (p.capabilities || []).map(function (cap) {
          return '<span class="badge">' + esc(CAP_LABELS[cap] || cap) + '</span>';
        }).join(' ');
        var meta = [p.author, p.description].filter(Boolean).join(' · ');
        return '<li><div class="row"><strong>' + esc(p.name) + '</strong>' +
          '<span class="badge">' + esc(p.format === 'lx' ? 'LX' : 'MusicFree') + '</span>' +
          '<span class="muted">' + esc(p.version) + ' · ' + esc(p.id) + '</span>' +
          '<span class="badge ' + (p.enabled ? 'done' : 'failed') + '">' +
          (p.enabled ? '已启用' : '已停用') + '</span>' + caps + '</div>' +
          (meta ? '<div class="muted">' + esc(meta) + '</div>' : '') +
          (p.sourceUrl ? '<div class="muted">来源：' + esc(p.sourceUrl) + '</div>' : '') +
          '<div class="row" style="margin-top:8px">' +
          '<button type="button" class="secondary" data-edit-plugin-id="' + esc(p.id) + '">填入表单</button>' +
          '<button type="button" class="secondary" data-toggle-plugin-id="' + esc(p.id) +
          '" data-enabled-value="' + (p.enabled ? 'false' : 'true') + '">' +
          (p.enabled ? '停用' : '启用') + '</button>' +
          '<button type="button" class="secondary" data-delete-plugin-id="' + esc(p.id) +
          '">删除</button></div></li>';
      }).join('') + '</ul>';
    }).catch(function (err) { $('plugins-list').innerHTML = errorHtml(err); });
  }

  function loadDownloads() {
    return api('/api/downloads').then(function (data) {
      var tasks = data.tasks || [];
      if (!tasks.length) {
        $('downloads-list').innerHTML = '<span class="muted">暂无下载任务。</span>';
        return;
      }
      $('downloads-list').innerHTML = '<ul class="plain">' + tasks.map(function (task) {
        var rawPct = Math.round((task.progress || 0) * 100);
        var pct = isFinite(rawPct) ? Math.max(0, Math.min(100, rawPct)) : 0;
        var label = STATUS_LABELS[task.status] || task.status;
        var html = '<li><div class="row"><strong>' + esc(task.title) + '</strong>' +
          '<span class="badge ' + esc(task.status) + '">' + esc(label) + '</span>' +
          '<span class="muted">' + pct + '% · 更新于 ' + esc(task.updatedAt) + '</span>';
        if (task.status === 'failed') {
          html += '<button type="button" class="secondary" data-retry-id="' + esc(task.id) + '">重试</button>';
        }
        html += '</div><div class="bar"><div style="width:' + pct + '%"></div></div>';
        if (task.error) html += '<p class="error">' + esc(task.error) + '</p>';
        if (task.recordingId) html += '<p class="muted">Recording：' + esc(task.recordingId) + '</p>';
        return html + '</li>';
      }).join('') + '</ul>';
    }).catch(function (err) { $('downloads-list').innerHTML = errorHtml(err); });
  }

  function loadLibrary() {
    return api('/api/library').then(function (data) {
      var recordings = data.recordings || [];
      if (!recordings.length) {
        $('library-list').innerHTML = '<span class="muted">曲库为空，可点击「扫描曲库」。</span>';
        return;
      }
      $('library-list').innerHTML =
        '<p class="muted">共 ' + recordings.length + ' 首</p><ul class="plain">' +
        recordings.map(function (rec) {
          var artists = (rec.artists || []).join(' / ') || '未知歌手';
          var sources = (rec.sources || []).map(function (s) {
            return esc(s.kind) + '：' + esc(s.locator) + '（' + esc(s.availability) + '）';
          }).join('；');
          return '<li><strong>' + esc(rec.title) + '</strong> <span class="muted">' + esc(artists) +
            (rec.album ? ' · ' + esc(rec.album) : '') + '</span>' +
            (sources ? '<div class="muted">' + sources + '</div>' : '') + '</li>';
        }).join('') + '</ul>';
    }).catch(function (err) { $('library-list').innerHTML = errorHtml(err); });
  }

  var loadAllInFlight = false;
  var loadAllQueued = false;
  function loadAll() {
    // 10s 轮询与手动刷新/操作后刷新可能重叠：慢响应后到会覆盖新数据。
    // 在途时只排队补跑一轮，既不并发也不丢掉操作后的刷新。
    if (loadAllInFlight) {
      loadAllQueued = true;
      return Promise.resolve();
    }
    loadAllInFlight = true;
    $('refresh-btn').disabled = true;
    return Promise.all([loadMe(), loadHealth(), loadOverview(), loadUsers(), loadHealthStats(), loadMatchQueue(), loadPlugins(), loadDownloads(), loadLibrary()])
      .then(function () {
        loadAllInFlight = false;
        $('refresh-btn').disabled = false;
        if (loadAllQueued) {
          loadAllQueued = false;
          return loadAll();
        }
      });
  }

  $('refresh-btn').addEventListener('click', function () { loadAll(); });
  $('logout-btn').addEventListener('click', function () { redirectLogin(); });
  $('scan-btn').addEventListener('click', function () {
    var btn = $('scan-btn');
    btn.disabled = true;
    setAction('扫描中…');
    api('/api/scan', { method: 'POST' }).then(function (data) {
      setAction('扫描完成：共扫描 ' + data.scanned + ' 个音频文件，新增 ' + data.added +
        '，更新 ' + data.updated + '，标记不可用 ' + data.markedUnavailable +
        '；MV ' + (data.mvScanned || 0) + ' 个，新增 ' + (data.mvAdded || 0) +
        '，标记不可用 ' + (data.mvMarkedUnavailable || 0) +
        '，曲库共 ' + data.totalRecordings + ' 首。');
      return loadAll();
    }).catch(function (err) {
      setAction('扫描失败：' + (err && err.message ? err.message : err), true);
    }).then(function () { btn.disabled = false; });
  });
  $('downloads-list').addEventListener('click', function (event) {
    var id = event.target && event.target.getAttribute ? event.target.getAttribute('data-retry-id') : null;
    if (!id) return;
    event.target.disabled = true;
    api('/api/downloads/' + encodeURIComponent(id) + '/retry', { method: 'POST' })
      .then(function () { setAction('已重新入队下载任务。'); return loadAll(); })
      .catch(function (err) {
        setAction('重试失败：' + (err && err.message ? err.message : err), true);
        event.target.disabled = false;
      });
  });


  $('create-user-form').addEventListener('submit', function (event) {
    event.preventDefault();
    if ($('create-user-btn').disabled) return;
    var username = $('new-username').value.trim();
    var password = $('new-password').value;
    var role = $('new-role').value;
    if (!username || password.length < 6) {
      setAction('建号需填写用户名与至少 6 位密码。', true);
      return;
    }
    $('create-user-btn').disabled = true;
    api('/api/users', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ username: username, password: password, role: role })
    }).then(function () {
      $('new-username').value = '';
      $('new-password').value = '';
      setAction('已创建用户：' + username);
      return loadAll();
    }).catch(function (err) {
      setAction('建号失败：' + (err && err.message ? err.message : err), true);
    }).then(function () { $('create-user-btn').disabled = false; });
  });
  $('users-list').addEventListener('click', function (event) {
    var t = event.target;
    if (!t || !t.getAttribute) return;
    var roleId = t.getAttribute('data-role-id');
    var deleteId = t.getAttribute('data-delete-user-id');
    if (roleId) {
      t.disabled = true;
      api('/api/users/' + encodeURIComponent(roleId), {
        method: 'PATCH',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ role: t.getAttribute('data-role-value') })
      }).then(function () { setAction('角色已更新。'); return loadAll(); })
        .catch(function (err) {
          setAction('改角色失败：' + (err && err.message ? err.message : err), true);
          t.disabled = false;
        });
    } else if (deleteId) {
      if (!window.confirm('确定删除该用户？其歌单与收藏将一并删除。')) return;
      t.disabled = true;
      api('/api/users/' + encodeURIComponent(deleteId), { method: 'DELETE' })
        .then(function () { setAction('用户已删除。'); return loadAll(); })
        .catch(function (err) {
          setAction('删号失败：' + (err && err.message ? err.message : err), true);
          t.disabled = false;
        });
    }
  });
  $('match-list').addEventListener('click', function (event) {
    var t = event.target;
    if (!t || !t.getAttribute) return;
    var confirmId = t.getAttribute('data-confirm-match');
    var rejectId = t.getAttribute('data-reject-match');
    if (confirmId) {
      // id 不拼进选择器字符串（id 含引号/反斜杠会让 querySelector 抛错无反馈），逐个比对属性。
      var input = null;
      var matchInputs = $('match-list').querySelectorAll('input[data-match-target]');
      for (var i = 0; i < matchInputs.length; i++) {
        if (matchInputs[i].getAttribute('data-match-target') === confirmId) {
          input = matchInputs[i];
          break;
        }
      }
      var targetId = input ? input.value.trim() : '';
      t.disabled = true;
      api('/api/admin/match-queue/' + encodeURIComponent(confirmId) + '/confirm', {
        method: 'POST',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify(targetId ? { recordingId: targetId } : {})
      }).then(function (data) {
        setAction('已确认合并，迁移来源 ' + data.mergedSources + ' 个。');
        return loadAll();
      }).catch(function (err) {
        setAction('确认合并失败：' + (err && err.message ? err.message : err), true);
        t.disabled = false;
      });
    } else if (rejectId) {
      t.disabled = true;
      api('/api/admin/match-queue/' + encodeURIComponent(rejectId) + '/reject', {
        method: 'POST'
      }).then(function () { setAction('已拒绝该匹配候选。'); return loadAll(); })
        .catch(function (err) {
          setAction('拒绝失败：' + (err && err.message ? err.message : err), true);
          t.disabled = false;
        });
    }
  });

  $('register-plugin-form').addEventListener('submit', function (event) {
    event.preventDefault();
    if ($('register-plugin-btn').disabled) return;
    var caps = [];
    var boxes = document.querySelectorAll('input[name="plugin-cap"]:checked');
    for (var i = 0; i < boxes.length; i++) caps.push(boxes[i].value);
    var body = {
      id: $('plugin-id').value.trim(),
      name: $('plugin-name').value.trim(),
      version: $('plugin-version').value.trim(),
      format: $('plugin-format').value,
      capabilities: caps
    };
    var author = $('plugin-author').value.trim();
    if (author) body.author = author;
    var sourceUrl = $('plugin-source-url').value.trim();
    if (sourceUrl) body.sourceUrl = sourceUrl;
    if (!body.id || !body.name || !body.version) {
      setAction('登记插件需填写 id、名称与版本。', true);
      return;
    }
    $('register-plugin-btn').disabled = true;
    api('/api/plugins', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify(body)
    }).then(function (data) {
      setAction((data.created ? '已登记插件：' : '已更新插件清单：') + body.name);
      return loadAll();
    }).catch(function (err) {
      setAction('登记插件失败：' + (err && err.message ? err.message : err), true);
    }).then(function () { $('register-plugin-btn').disabled = false; });
  });
  $('plugins-list').addEventListener('click', function (event) {
    var t = event.target;
    if (!t || !t.getAttribute) return;
    var editId = t.getAttribute('data-edit-plugin-id');
    var toggleId = t.getAttribute('data-toggle-plugin-id');
    var deleteId = t.getAttribute('data-delete-plugin-id');
    if (editId) {
      var found = null;
      for (var i = 0; i < lastPlugins.length; i++) {
        if (lastPlugins[i].id === editId) found = lastPlugins[i];
      }
      if (!found) return;
      $('plugin-id').value = found.id;
      $('plugin-name').value = found.name;
      $('plugin-version').value = found.version;
      $('plugin-format').value = found.format;
      $('plugin-author').value = found.author || '';
      $('plugin-source-url').value = found.sourceUrl || '';
      var boxes = document.querySelectorAll('input[name="plugin-cap"]');
      for (var j = 0; j < boxes.length; j++) {
        boxes[j].checked = (found.capabilities || []).indexOf(boxes[j].value) >= 0;
      }
      setAction('已填入表单，修改后点「登记 / 更新」保存。');
    } else if (toggleId) {
      var nextEnabled = t.getAttribute('data-enabled-value') === 'true';
      t.disabled = true;
      api('/api/plugins/' + encodeURIComponent(toggleId), {
        method: 'PATCH',
        headers: { 'content-type': 'application/json' },
        body: JSON.stringify({ enabled: nextEnabled })
      }).then(function () {
        setAction(nextEnabled ? '插件已启用。' : '插件已停用。');
        return loadAll();
      }).catch(function (err) {
        setAction('启停插件失败：' + (err && err.message ? err.message : err), true);
        t.disabled = false;
      });
    } else if (deleteId) {
      if (!window.confirm('确定删除该插件清单？客户端已装的插件本体不受影响。')) return;
      t.disabled = true;
      api('/api/plugins/' + encodeURIComponent(deleteId), { method: 'DELETE' })
        .then(function () { setAction('插件清单已删除。'); return loadAll(); })
        .catch(function (err) {
          setAction('删除插件失败：' + (err && err.message ? err.message : err), true);
          t.disabled = false;
        });
    }
  });

  $('admin-nav').addEventListener('click', function (event) {
    var t = event.target;
    while (t && t !== this && !(t.getAttribute && t.getAttribute('data-menu'))) {
      t = t.parentNode;
    }
    if (t && t.getAttribute && t.getAttribute('data-menu')) {
      showMenu(t.getAttribute('data-menu'));
    }
  });
  $('overview-info').addEventListener('click', function (event) {
    var t = event.target;
    while (t && t !== this && !(t.getAttribute && t.getAttribute('data-goto'))) {
      t = t.parentNode;
    }
    if (t && t.getAttribute && t.getAttribute('data-goto')) {
      showMenu(t.getAttribute('data-goto'));
    }
  });
  $('settings-scan-btn').addEventListener('click', function () { $('scan-btn').click(); });
  $('settings-refresh-btn').addEventListener('click', function () { $('refresh-btn').click(); });

  showMenu('overview');
  updateAuthUi();
  loadAll();
  setInterval(function () { if (!document.hidden) loadAll(); }, 10000);
})();
</script>
</body>
</html>
`;



// ---------------------------------------------------------------------------
// 独立登录页（fix39）：鉴权模式下未登录访问后台页面（/、/admin、/player、
// /mini）先 302 到 /login，不展示后台内容；登录成功写 mf_token cookie
// （页面门禁）+ localStorage（API Bearer），跳回 next。API 鉴权不变，
// App 连接不受影响；/karaoke/join、/karaoke/mic 扫码 token 机制不变。
// ---------------------------------------------------------------------------
const LOGIN_HTML = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>五音不全 · 登录</title>
<style>
  * { box-sizing: border-box; }
  body { font-family: system-ui, -apple-system, "Segoe UI", sans-serif; margin: 0; min-height: 100vh; display: grid; place-items: center; background: #0b0e14; color: #e6edf3; padding: 16px; }
  .card { width: 100%; max-width: 360px; background: #151b26; border: 1px solid #263142; border-radius: 16px; padding: 28px 24px; }
  h1 { font-size: 26px; margin: 0 0 4px; }
  .sub { color: #93a4b8; font-size: 13px; margin: 0 0 20px; }
  label { display: block; font-size: 13px; color: #93a4b8; margin: 12px 0 6px; }
  input { width: 100%; padding: 11px 12px; border: 1px solid #334155; border-radius: 8px; background: #0f141d; color: #e6edf3; font-size: 15px; }
  button { width: 100%; margin-top: 20px; background: #1e6e5c; color: #fff; border: 0; border-radius: 8px; padding: 12px; font-size: 15px; cursor: pointer; }
  button:disabled { opacity: .55; cursor: default; }
  .error { color: #f87171; font-size: 13px; min-height: 18px; margin: 12px 0 0; }
</style>
</head>
<body data-login-page="music-fusion">
<form class="card" id="login-form">
  <h1>五音不全</h1>
  <p class="sub">搜 · 听 · 看 · 唱 · 演 · 写 · 存 — 登录后进入管理后台</p>
  <label for="login-username">账号</label>
  <input id="login-username" name="username" autocomplete="username" required>
  <label for="login-password">密码</label>
  <input id="login-password" name="password" type="password" autocomplete="current-password" required>
  <button id="login-btn" type="submit">登录</button>
  <p class="error" id="login-error"></p>
</form>
<script>
(function () {
  'use strict';
  var TOKEN_KEY = 'music-fusion-admin-token';
  function $(id) { return document.getElementById(id); }
  $('login-form').addEventListener('submit', function (event) {
    event.preventDefault();
    if ($('login-btn').disabled) return;
    $('login-btn').disabled = true;
    $('login-error').textContent = '';
    fetch('/api/auth/login', {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        username: $('login-username').value.trim(),
        password: $('login-password').value
      })
    }).then(function (res) {
      return res.text().then(function (text) {
        var data = null;
        try { data = text ? JSON.parse(text) : null; } catch (e) { data = null; }
        if (!res.ok || !data || !data.token) {
          throw new Error(data && data.error && data.error.message
            ? '账号或密码不正确' : '登录失败（HTTP ' + res.status + '）');
        }
        try { localStorage.setItem(TOKEN_KEY, data.token); } catch (e) {}
        document.cookie = 'mf_token=' + encodeURIComponent(data.token) +
          '; Path=/; Max-Age=' + (30 * 24 * 3600) + '; SameSite=Lax';
        var next = new URLSearchParams(location.search).get('next') || '/';
        if (next.charAt(0) !== '/' || next.charAt(1) === '/') next = '/';
        location.href = next;
      });
    }).catch(function (err) {
      $('login-error').textContent = err && err.message ? err.message : '登录失败';
      $('login-btn').disabled = false;
    });
  });
})();
</script>
</body>
</html>
`;

// ---------------------------------------------------------------------------
// Web 播放子集（最小版）：内嵌单页，零依赖、无外部资源。
// 曲库列表/搜索走 GET /api/library[/search]，播放走 GET /api/stream/:id
// （<audio> 元素，Range 由服务端支持），歌词走 GET /api/lyrics/:id
// （结构化逐字行，timeupdate 同步高亮当前行，译文一并显示）。
// MV 子集：GET /api/mv 列表渲染，<video> 播 GET /api/mv/stream/:sourceId；
// 与当前歌曲进度同步示意（口径同 protocol/src/mv.ts：音频位置为真源，
// mvPosition = songPosition + offsetMs）——点 MV 时若同 Recording 歌曲
// 已加载（在播或暂停）则 video 对齐 audio.currentTime + offsetMs/1000，
// timeupdate 漂移 >0.8s seek 校正，播放/暂停/seek 双向联动；可选
// 「MV 播放时静音歌曲」（歌曲继续走进度、用 MV 自带音轨，取消/退出
// 恢复进入前静音态）；退出 MV 接回：同曲位置差 >0.8s 时把歌曲 seek
// 到 video 位置反算处并恢复出声，无歌曲在播时载入该曲接回，不同曲
// 在播时只恢复其声音不切歌。切歌自动退出 MV。
// 登录可选：token 与管理后台共用 localStorage 键，登录后下载/同步类
// 接口可用；曲库浏览与播放本身与一期只读接口一致不要求 token。
// 注意：模板字符串内不得出现反引号与 ${ 序列，内嵌 JS 只用字符串拼接。
// ---------------------------------------------------------------------------
const PLAYER_HTML = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>音乐融合 Web 播放</title>
<style>
  * { box-sizing: border-box; }
  body { font-family: system-ui, -apple-system, "Segoe UI", sans-serif; margin: 0; background: #10141d; color: #e8ecf3; }
  header { padding: 16px 20px; display: flex; flex-wrap: wrap; gap: 12px; align-items: center; }
  header h1 { font-size: 20px; margin: 0; flex: 1 1 auto; }
  header a { color: #9db8e8; }
  main { max-width: 880px; margin: 0 auto; padding: 0 16px 140px; display: grid; gap: 16px; }
  section { background: #171d2a; border: 1px solid #263048; border-radius: 12px; padding: 16px; }
  section h2 { font-size: 16px; margin: 0 0 12px; }
  button { background: #2563eb; color: #fff; border: 0; border-radius: 6px; padding: 8px 14px; cursor: pointer; font-size: 14px; }
  button.secondary { background: #263048; color: #e8ecf3; }
  input { padding: 9px 12px; border: 1px solid #33415e; border-radius: 8px; font-size: 15px; background: #0d1119; color: #e8ecf3; flex: 1 1 220px; min-width: 0; }
  button:disabled { opacity: .55; cursor: default; }
  ul.plain li, .muted, .error, #now-playing, .lyric-line { overflow-wrap: anywhere; }
  #now-playing { min-width: 0; }
  .row { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
  .muted { color: #93a1b8; font-size: 13px; }
  .error { color: #f08a80; }
  ul.plain { list-style: none; margin: 0; padding: 0; display: grid; gap: 6px; }
  ul.plain li { border: 1px solid #263048; border-radius: 8px; padding: 10px 12px; cursor: pointer; }
  ul.plain li:hover { border-color: #3b4f7d; }
  ul.plain li.playing { border-color: #2563eb; background: #16233f; }
  .badge { display: inline-block; padding: 1px 8px; border-radius: 999px; background: #263048; font-size: 12px; margin-left: 6px; }
  #lyrics-list { max-height: 320px; overflow-y: auto; display: grid; gap: 4px; position: relative; }
  .lyric-line { padding: 4px 8px; border-radius: 6px; color: #93a1b8; }
  .lyric-line.active { background: #16233f; color: #fff; font-weight: 600; }
  .lyric-line .translation { display: block; font-size: 13px; color: #7286a5; }
  footer { position: fixed; left: 0; right: 0; bottom: 0; background: #171d2a; border-top: 1px solid #263048; padding: 12px 16px; }
  footer .inner { max-width: 880px; margin: 0 auto; display: grid; gap: 8px; }
  audio { width: 100%; }
  video { width: 100%; max-height: 60vh; background: #000; border-radius: 8px; }
  #mv-player-wrap { display: grid; gap: 10px; margin-bottom: 12px; }
  label.check { display: inline-flex; gap: 6px; align-items: center; font-size: 14px; cursor: pointer; }
  label.check input { flex: none; }
  [hidden] { display: none !important; }
</style>
</head>
<body data-player-page="music-fusion">
<header>
  <h1>音乐融合 Web 播放</h1>
  <a href="/mini">迷你播放 / 桌面歌词</a>
  <a href="/admin">管理后台</a>
</header>
<main>
  <section id="search-section">
    <h2>曲库</h2>
    <form id="search-form" class="row">
      <input id="search-input" name="q" placeholder="搜索歌名 / 歌手 / 专辑" autocomplete="off">
      <button id="search-btn" type="submit">搜索</button>
      <button id="show-all-btn" type="button" class="secondary">全部</button>
    </form>
    <p id="library-status" class="muted">加载中…</p>
    <div id="track-list"></div>
  </section>
  <section id="lyrics-section">
    <h2>歌词</h2>
    <div id="lyrics-list"><span class="muted">播放歌曲后显示歌词。</span></div>
  </section>
  <section id="mv-section" data-mv-section="music-fusion">
    <h2>MV</h2>
    <div id="mv-player-wrap" hidden>
      <video id="mv-video" controls preload="metadata" playsinline></video>
      <div class="row">
        <strong id="mv-now-playing"></strong>
        <span id="mv-sync-status" class="muted"></span>
      </div>
      <div class="row">
        <label class="check"><input id="mv-mute-song" type="checkbox">MV 播放时静音歌曲（用 MV 自带音轨）</label>
        <button id="mv-exit-btn" type="button" class="secondary">退出 MV（接回歌曲）</button>
      </div>
    </div>
    <div class="row">
      <p id="mv-status" class="muted">MV 加载中…</p>
      <button id="mv-refresh-btn" type="button" class="secondary">刷新 MV</button>
    </div>
    <div id="mv-list"></div>
  </section>
</main>
<footer>
  <div class="inner">
    <div class="row">
      <strong id="now-playing">未播放</strong>
      <span id="now-artist" class="muted"></span>
      <button id="prev-btn" type="button" class="secondary">上一首</button>
      <button id="next-btn" type="button" class="secondary">下一首</button>
    </div>
    <audio id="player-audio" controls preload="metadata"></audio>
  </div>
</footer>
<script>
(function () {
  'use strict';
  var tracks = [];
  var currentIndex = -1;
  var lyricLines = [];
  var mvEntries = [];
  var currentMv = null;
  var mvPendingSeekSec = null;
  var pendingAudioSeekSec = null;
  var audioMutedBeforeMv = null;
  var mvProgrammaticTargetSec = null;
  var audioProgrammaticTargetSec = null;
  var mvExiting = false;
  var currentTrackSnapshot = null;
  var lastTrackQuery = '';
  var trackLoadSeq = 0;
  var lyricLoadSeq = 0;
  var mvLoadSeq = 0;

  function $(id) { return document.getElementById(id); }
  function esc(value) {
    return String(value == null ? '' : value)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function playable(rec) {
    return (rec.sources || []).some(function (s) {
      return s.kind === 'nas_file' && s.availability === 'available';
    });
  }

  function renderTracks() {
    if (!tracks.length) {
      $('track-list').innerHTML = '<span class="muted">' +
        (lastTrackQuery ? '无匹配曲目，换个关键词试试。'
          : '曲库为空，请先在管理后台扫描曲库。') + '</span>';
      return;
    }
    $('track-list').innerHTML = '<ul class="plain">' + tracks.map(function (rec, i) {
      var artists = (rec.artists || []).join(' / ') || '未知歌手';
      var cls = currentTrackSnapshot && rec.id === currentTrackSnapshot.id
        ? ' class="playing"' : '';
      var badge = playable(rec) ? '' : '<span class="badge">不可播</span>';
      return '<li' + cls + ' data-track-index="' + i + '"><strong>' + esc(rec.title) +
        '</strong> <span class="muted">' + esc(artists) +
        (rec.album ? ' · ' + esc(rec.album) : '') + '</span>' + badge + '</li>';
    }).join('') + '</ul>';
  }

  function loadTracks(query) {
    var seq = ++trackLoadSeq;
    var path = query
      ? '/api/library/search?q=' + encodeURIComponent(query)
      : '/api/library';
    $('library-status').textContent = '加载中…';
    $('search-btn').disabled = true;
    $('show-all-btn').disabled = true;
    return fetch(path).then(function (res) {
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return res.json();
    }).then(function (data) {
      if (seq !== trackLoadSeq) return; // 旧搜索慢响应不得覆盖新结果
      tracks = data.recordings || [];
      lastTrackQuery = query || '';
      // 列表换了：按在播曲目 id 重定位下标，找不到置 -1（快照仍保留供 MV 同步），
      // 避免高亮/上一首/下一首错位到另一首歌。
      currentIndex = -1;
      if (currentTrackSnapshot) {
        for (var i = 0; i < tracks.length; i++) {
          if (tracks[i].id === currentTrackSnapshot.id) { currentIndex = i; break; }
        }
      }
      $('library-status').textContent = '共 ' + tracks.length + ' 首' +
        (query ? '（搜索：' + query + '）' : '') + '，点击播放。';
      renderTracks();
    }).catch(function (err) {
      if (seq !== trackLoadSeq) return;
      $('library-status').innerHTML =
        '<span class="error">加载失败：' + esc(err.message || err) + '</span>';
    }).then(function () {
      if (seq === trackLoadSeq) {
        $('search-btn').disabled = false;
        $('show-all-btn').disabled = false;
      }
    });
  }

  function renderLyrics() {
    if (!lyricLines.length) {
      $('lyrics-list').innerHTML = '<span class="muted">暂无歌词。</span>';
      return;
    }
    $('lyrics-list').innerHTML = lyricLines.map(function (line, i) {
      var html = '<div class="lyric-line" data-lyric-index="' + i + '">' + esc(line.text);
      if (line.translation) {
        html += '<span class="translation">' + esc(line.translation) + '</span>';
      }
      return html + '</div>';
    }).join('');
  }

  function loadLyrics(recordingId) {
    var seq = ++lyricLoadSeq;
    lyricLines = [];
    $('lyrics-list').innerHTML = '<span class="muted">歌词加载中…</span>';
    fetch('/api/lyrics/' + encodeURIComponent(recordingId)).then(function (res) {
      if (res.status === 404) return null;
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return res.json();
    }).then(function (data) {
      if (seq !== lyricLoadSeq) return; // 已切歌，旧歌词不得覆盖
      lyricLines = data && data.lines ? data.lines : [];
      renderLyrics();
    }).catch(function () {
      if (seq !== lyricLoadSeq) return;
      lyricLines = [];
      $('lyrics-list').innerHTML =
        '<span class="error">歌词加载失败（播放不受影响）。</span>';
    });
  }

  function currentTrack() {
    if (currentIndex >= 0 && currentIndex < tracks.length &&
        currentTrackSnapshot && tracks[currentIndex].id === currentTrackSnapshot.id) {
      return tracks[currentIndex];
    }
    return currentTrackSnapshot;
  }

  function mvOffsetText(source) {
    if (typeof source.offsetMs !== 'number') return '偏移未知（按 0）';
    var sec = source.offsetMs / 1000;
    return '偏移 ' + (sec > 0 ? '+' : '') + sec.toFixed(1) + 's';
  }

  function renderMvList() {
    if (!mvEntries.length) {
      $('mv-list').innerHTML =
        '<span class="muted">暂无 MV（把同名视频放进曲库目录后扫描）。</span>';
      return;
    }
    var track = currentTrack();
    $('mv-list').innerHTML = '<ul class="plain">' + mvEntries.map(function (entry, i) {
      var rec = entry.recording;
      var source = entry.source;
      var artists = (rec.artists || []).join(' / ') || '未知歌手';
      var meta = [];
      if (source.format) meta.push(String(source.format).toUpperCase());
      if (source.quality) meta.push(source.quality);
      if (source.width && source.height) meta.push(source.width + '×' + source.height);
      meta.push(mvOffsetText(source));
      meta.push(source.hasAudioTrack === true ? '自带音轨' :
        source.hasAudioTrack === false ? '无音轨' : '音轨未知');
      meta.push(rec.hasAvailableNasAudio ? '有同名音频' : '独立 MV');
      var badges = '';
      if (track && track.id === rec.id) badges += '<span class="badge">当前歌曲</span>';
      if (source.availability !== 'available') badges += '<span class="badge">不可用</span>';
      var cls = currentMv && currentMv.sourceId === source.id ? ' class="playing"' : '';
      return '<li' + cls + ' data-mv-index="' + i + '"><strong>' + esc(rec.title) +
        '</strong> <span class="muted">' + esc(artists) + ' · ' + esc(meta.join(' · ')) +
        '</span>' + badges + '</li>';
    }).join('') + '</ul>';
  }

  function loadMvList() {
    var seq = ++mvLoadSeq;
    $('mv-status').textContent = 'MV 加载中…';
    $('mv-refresh-btn').disabled = true;
    return fetch('/api/mv').then(function (res) {
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return res.json();
    }).then(function (data) {
      if (seq !== mvLoadSeq) return;
      mvEntries = [];
      (data.recordings || []).forEach(function (rec) {
        (rec.mvSources || []).forEach(function (source) {
          mvEntries.push({ recording: rec, source: source });
        });
      });
      $('mv-status').textContent = '共 ' + mvEntries.length + ' 个 MV，点击播放' +
        '（与当前歌曲同曲时自动对齐进度）。';
      renderMvList();
    }).catch(function (err) {
      if (seq !== mvLoadSeq) return;
      $('mv-status').innerHTML =
        '<span class="error">MV 加载失败：' + esc(err.message || err) + '</span>';
    }).then(function () {
      if (seq === mvLoadSeq) $('mv-refresh-btn').disabled = false;
    });
  }

  function expectedMvTimeSec() {
    var audio = $('player-audio');
    return Math.max(0, audio.currentTime + currentMv.offsetMs / 1000);
  }

  function seekVideoProgrammatic(sec) {
    var video = $('mv-video');
    var target = Math.max(0, sec);
    if (isFinite(video.duration) && video.duration > 0) {
      target = Math.min(target, video.duration);
    }
    mvProgrammaticTargetSec = target;
    video.currentTime = target;
  }

  function seekAudioProgrammatic(sec) {
    var audio = $('player-audio');
    var target = Math.max(0, sec);
    if (isFinite(audio.duration) && audio.duration > 0) {
      target = Math.min(target, audio.duration);
    }
    audioProgrammaticTargetSec = target;
    audio.currentTime = target;
  }

  function applyMvMute() {
    if (!currentMv) return;
    var audio = $('player-audio');
    if ($('mv-mute-song').checked) {
      if (audioMutedBeforeMv === null) audioMutedBeforeMv = audio.muted;
      audio.muted = true;
    } else if (audioMutedBeforeMv !== null) {
      audio.muted = audioMutedBeforeMv;
      audioMutedBeforeMv = null;
    }
  }

  function restoreMvMute() {
    if (audioMutedBeforeMv !== null) {
      $('player-audio').muted = audioMutedBeforeMv;
      audioMutedBeforeMv = null;
    }
  }

  function syncMvDrift() {
    if (!currentMv || !currentMv.sync || mvExiting) return;
    var audio = $('player-audio');
    var video = $('mv-video');
    if (audio.paused || video.paused || video.ended) return;
    if (video.readyState < 1 || video.seeking || audio.seeking) return;
    var expected = expectedMvTimeSec();
    if (isFinite(video.duration) && expected > video.duration) return;
    if (Math.abs(video.currentTime - expected) > 0.8) {
      seekVideoProgrammatic(expected);
    }
  }

  function playMv(index) {
    if (index < 0 || index >= mvEntries.length) return;
    var entry = mvEntries[index];
    var rec = entry.recording;
    var source = entry.source;
    if (source.availability !== 'available') {
      $('mv-status').innerHTML =
        '<span class="error">该 MV 来源不可用（文件可能已移除），请刷新后重试。</span>';
      return;
    }
    var video = $('mv-video');
    var audio = $('player-audio');
    if (currentMv && currentMv.sourceId === source.id) {
      if (currentMv.sync && video.readyState >= 1) {
        seekVideoProgrammatic(expectedMvTimeSec());
      }
      var again = video.play();
      if (again && again.catch) again.catch(function () {});
      return;
    }
    if (currentMv) exitMv({ seekBack: false, resume: false, silent: true });
    var track = currentTrack();
    var sameRecordingLoaded = !!(track && track.id === rec.id && audio.src);
    var songWasPlaying = !!(audio.src && !audio.paused && !audio.ended);
    currentMv = {
      recordingId: rec.id,
      sourceId: source.id,
      title: rec.title,
      offsetMs: typeof source.offsetMs === 'number' ? source.offsetMs : 0,
      sync: sameRecordingLoaded,
      songWasPlaying: songWasPlaying
    };
    mvPendingSeekSec = sameRecordingLoaded ? expectedMvTimeSec() : 0;
    $('mv-player-wrap').hidden = false;
    $('mv-now-playing').textContent = rec.title;
    $('mv-sync-status').textContent = sameRecordingLoaded
      ? (songWasPlaying
        ? '已与当前歌曲同步（' + mvOffsetText(source) + '，漂移 >0.8s 自动校正）'
        : '已对齐当前歌曲暂停位置（' + mvOffsetText(source) + '），播放 MV 将同步恢复歌曲')
      : (songWasPlaying
        ? '独立播放（与当前歌曲不同曲，不做进度同步）'
        : '独立播放（退出时接回该歌曲）');
    video.src = '/api/mv/stream/' + encodeURIComponent(source.id);
    applyMvMute();
    renderMvList();
    var played = video.play();
    if (played && played.catch) {
      played.catch(function () {
        if (currentMv && currentMv.sourceId === source.id) {
          $('mv-sync-status').innerHTML =
            '<span class="error">MV 自动播放被拦截或格式不受浏览器支持，请点视频控件重试。</span>';
        }
      });
    }
    if ($('mv-player-wrap').scrollIntoView) {
      $('mv-player-wrap').scrollIntoView({ block: 'nearest', behavior: 'smooth' });
    }
  }

  function exitMv(options) {
    if (!currentMv) return;
    var opts = options || {};
    var seekBack = opts.seekBack !== false;
    var resume = opts.resume !== false;
    var video = $('mv-video');
    var audio = $('player-audio');
    var mv = currentMv;
    var wasPlaying = !video.paused && !video.ended;
    var songPosSec = Math.max(0, video.currentTime - currentMv.offsetMs / 1000);
    mvExiting = true;
    video.pause();
    restoreMvMute();
    currentMv = null;
    mvPendingSeekSec = null;
    mvProgrammaticTargetSec = null;
    $('mv-player-wrap').hidden = true;
    video.removeAttribute('src');
    video.load();
    mvExiting = false;
    var message = opts.message || '已退出 MV。';
    if (seekBack) {
      var track = currentTrack();
      if (track && track.id === mv.recordingId && audio.src) {
        if (Math.abs(audio.currentTime - songPosSec) > 0.8) {
          seekAudioProgrammatic(songPosSec);
        }
        var canResume = resume && wasPlaying && audio.paused &&
          !(isFinite(audio.duration) && songPosSec >= audio.duration);
        if (canResume) {
          var resumed = audio.play();
          if (resumed && resumed.catch) resumed.catch(function () {});
        }
        message = opts.message || '已退出 MV，歌曲已接回（位置与声音恢复）。';
      } else if (resume && wasPlaying && !mv.songWasPlaying) {
        var idx = -1;
        for (var i = 0; i < tracks.length; i++) {
          if (tracks[i].id === mv.recordingId) { idx = i; break; }
        }
        if (idx >= 0 && playable(tracks[idx])) {
          playAt(idx);
          pendingAudioSeekSec = songPosSec;
          message = opts.message || '已退出 MV，已载入该歌曲并接回 MV 位置。';
        }
      } else if (mv.songWasPlaying) {
        message = opts.message || '已退出 MV，当前歌曲声音已恢复。';
      }
    }
    if (!opts.silent) $('mv-status').textContent = message;
    renderMvList();
  }

  function playAt(index) {
    if (index < 0 || index >= tracks.length) return;
    var rec = tracks[index];
    if (!playable(rec)) {
      $('library-status').innerHTML =
        '<span class="error">该曲目无可用 NAS 来源，无法播放。</span>';
      return;
    }
    if (currentMv) exitMv({ seekBack: false, resume: false, silent: true });
    pendingAudioSeekSec = null;
    currentIndex = index;
    currentTrackSnapshot = rec;
    var audio = $('player-audio');
    audio.src = '/api/stream/' + encodeURIComponent(rec.id);
    $('now-playing').textContent = rec.title;
    $('now-artist').textContent = (rec.artists || []).join(' / ');
    document.title = rec.title + ' · 音乐融合 Web 播放';
    renderTracks();
    renderMvList();
    loadLyrics(rec.id);
    var played = audio.play();
    if (played && played.catch) {
      played.catch(function (err) {
        $('library-status').innerHTML = '<span class="error">' +
          (err && err.name === 'NotAllowedError'
            ? '浏览器拦截了自动播放，请点下方播放控件。'
            : '播放失败：' + esc(err && err.message ? err.message : err)) + '</span>';
      });
    }
  }

  $('track-list').addEventListener('click', function (event) {
    var li = event.target;
    while (li && !(li.getAttribute && li.getAttribute('data-track-index') !== null)) {
      li = li.parentNode;
    }
    if (li) playAt(Number(li.getAttribute('data-track-index')));
  });
  $('search-form').addEventListener('submit', function (event) {
    event.preventDefault();
    loadTracks($('search-input').value.trim());
  });
  $('show-all-btn').addEventListener('click', function () {
    $('search-input').value = '';
    loadTracks('');
  });
  $('prev-btn').addEventListener('click', function () {
    if (!currentTrackSnapshot) {
      $('library-status').textContent = '尚未播放，先点一首歌。';
    } else if (currentIndex <= 0) {
      $('library-status').textContent = currentIndex === 0
        ? '已经是列表第一首。' : '当前歌曲不在当前列表中（搜索过滤后），点列表中的歌切换。';
    } else {
      playAt(currentIndex - 1);
    }
  });
  $('next-btn').addEventListener('click', function () {
    if (!currentTrackSnapshot) {
      $('library-status').textContent = '尚未播放，先点一首歌。';
    } else if (currentIndex < 0 || currentIndex + 1 >= tracks.length) {
      $('library-status').textContent = currentIndex < 0
        ? '当前歌曲不在当前列表中（搜索过滤后），点列表中的歌切换。'
        : '已经是列表最后一首。';
    } else {
      playAt(currentIndex + 1);
    }
  });
  $('player-audio').addEventListener('error', function () {
    if (!$('player-audio').src || !currentTrackSnapshot) return;
    $('library-status').innerHTML =
      '<span class="error">音频加载失败（文件可能已移除或格式不受浏览器支持），请换一首或刷新曲库。</span>';
  });
  $('player-audio').addEventListener('ended', function () {
    if (currentIndex >= 0 && currentIndex + 1 < tracks.length) {
      playAt(currentIndex + 1);
    } else if (currentMv) {
      exitMv({
        seekBack: false, resume: false,
        message: '歌曲播放结束，已退出 MV。'
      });
    }
  });
  $('mv-list').addEventListener('click', function (event) {
    var li = event.target;
    while (li && !(li.getAttribute && li.getAttribute('data-mv-index') !== null)) {
      li = li.parentNode;
    }
    if (li) playMv(Number(li.getAttribute('data-mv-index')));
  });
  $('mv-refresh-btn').addEventListener('click', function () { loadMvList(); });
  $('mv-exit-btn').addEventListener('click', function () { exitMv({}); });
  $('mv-mute-song').addEventListener('change', function () {
    applyMvMute();
    if (currentMv) {
      $('mv-sync-status').textContent = $('mv-mute-song').checked
        ? '歌曲已静音（进度继续走），使用 MV 自带音轨。'
        : '歌曲声音已恢复。';
    }
  });
  $('mv-video').addEventListener('loadedmetadata', function () {
    if (!currentMv) return;
    var target = currentMv.sync ? expectedMvTimeSec() : (mvPendingSeekSec || 0);
    mvPendingSeekSec = null;
    if (Math.abs($('mv-video').currentTime - target) > 0.05) {
      seekVideoProgrammatic(target);
    }
  });
  $('mv-video').addEventListener('timeupdate', syncMvDrift);
  $('player-audio').addEventListener('timeupdate', syncMvDrift);
  $('player-audio').addEventListener('loadedmetadata', function () {
    if (pendingAudioSeekSec === null) return;
    var sec = pendingAudioSeekSec;
    pendingAudioSeekSec = null;
    seekAudioProgrammatic(sec);
  });
  $('player-audio').addEventListener('pause', function () {
    var audio = $('player-audio');
    var video = $('mv-video');
    if (currentMv && currentMv.sync && !mvExiting && !audio.ended && !video.paused) {
      video.pause();
    }
  });
  $('player-audio').addEventListener('play', function () {
    var video = $('mv-video');
    if (!currentMv || !currentMv.sync || mvExiting) return;
    if (video.paused && !video.ended) {
      if (video.readyState >= 1) seekVideoProgrammatic(expectedMvTimeSec());
      var played = video.play();
      if (played && played.catch) played.catch(function () {});
    }
  });
  $('mv-video').addEventListener('play', function () {
    var audio = $('player-audio');
    if (!currentMv || !currentMv.sync || mvExiting) return;
    if (audio.paused && !audio.ended) {
      var played = audio.play();
      if (played && played.catch) played.catch(function () {});
    }
  });
  $('mv-video').addEventListener('pause', function () {
    var audio = $('player-audio');
    var video = $('mv-video');
    if (currentMv && currentMv.sync && !mvExiting && !video.ended && !audio.paused) {
      audio.pause();
    }
  });
  $('player-audio').addEventListener('seeked', function () {
    var audio = $('player-audio');
    if (audioProgrammaticTargetSec !== null &&
        Math.abs(audio.currentTime - audioProgrammaticTargetSec) < 0.05) {
      audioProgrammaticTargetSec = null;
      return;
    }
    audioProgrammaticTargetSec = null;
    if (currentMv && currentMv.sync && $('mv-video').readyState >= 1) {
      seekVideoProgrammatic(expectedMvTimeSec());
    }
  });
  $('mv-video').addEventListener('seeked', function () {
    var video = $('mv-video');
    if (mvProgrammaticTargetSec !== null &&
        Math.abs(video.currentTime - mvProgrammaticTargetSec) < 0.05) {
      mvProgrammaticTargetSec = null;
      return;
    }
    mvProgrammaticTargetSec = null;
    if (currentMv && currentMv.sync) {
      seekAudioProgrammatic(
        Math.max(0, video.currentTime - currentMv.offsetMs / 1000));
    }
  });
  $('mv-video').addEventListener('ended', function () {
    if (!currentMv) return;
    exitMv({
      seekBack: false, resume: false,
      message: 'MV 播放结束，歌曲声音已接回。'
    });
  });
  $('mv-video').addEventListener('error', function () {
    if (!currentMv || mvExiting) return;
    exitMv({
      seekBack: false, resume: false,
      message: 'MV 加载失败（格式可能不受浏览器支持），歌曲声音已恢复。'
    });
  });
  $('player-audio').addEventListener('timeupdate', function (event) {
    if (!lyricLines.length) return;
    var nowMs = event.target.currentTime * 1000;
    var active = -1;
    for (var i = 0; i < lyricLines.length; i++) {
      if (lyricLines[i].startMs <= nowMs) active = i; else break;
    }
    var nodes = $('lyrics-list').children;
    for (var j = 0; j < nodes.length; j++) {
      var isActive = j === active;
      if (isActive && nodes[j].className.indexOf('active') < 0) {
        nodes[j].className = 'lyric-line active';
        // 只滚歌词容器，不用 scrollIntoView 劫持整页滚动（用户可能在看 MV 区）。
        var box = $('lyrics-list');
        box.scrollTop = nodes[j].offsetTop - box.clientHeight / 2 +
          nodes[j].clientHeight / 2;
      } else if (!isActive && nodes[j].className.indexOf('active') >= 0) {
        nodes[j].className = 'lyric-line';
      }
    }
  });

  loadTracks('');
  loadMvList();
})();
</script>
</body>
</html>
`;

function adminOverview(currentUser: string, currentRole: string): JsonRecord {
  const count = (sql: string): number => {
    const row = db.prepare(sql).get() as Row;
    return Number(row.n ?? 0);
  };
  const byStatus: Record<string, number> = {
    pending: 0,
    downloading: 0,
    ingesting: 0,
    done: 0,
    failed: 0,
  };
  let downloadTotal = 0;
  for (const row of db
    .prepare("SELECT status, COUNT(*) AS n FROM download_tasks GROUP BY status")
    .all() as Row[]) {
    const n = Number(row.n ?? 0);
    byStatus[String(row.status)] = n;
    downloadTotal += n;
  }
  const syncCounts: Record<string, number> = {};
  for (const table of SYNC_TABLES) {
    syncCounts[table === "play_history" ? "history" : table] = count(
      `SELECT COUNT(*) AS n FROM ${table}`,
    );
  }
  return {
    service: "music-fusion-server",
    authRequired: authRequired(),
    userCount: count("SELECT COUNT(*) AS n FROM users"),
    currentUser,
    currentRole,
    generatedAt: nowIso(),
    trackCount: trackCount(),
    sourceCount: count("SELECT COUNT(*) AS n FROM sources WHERE deleted = 0"),
    unavailableSourceCount: count(
      "SELECT COUNT(*) AS n FROM sources WHERE deleted = 0 AND availability = 'unavailable'",
    ),
    playlistCount: count("SELECT COUNT(*) AS n FROM playlists WHERE deleted = 0"),
    favoriteCount: count("SELECT COUNT(*) AS n FROM favorites WHERE deleted = 0"),
    historyCount: count("SELECT COUNT(*) AS n FROM play_history WHERE deleted = 0"),
    downloads: {
      total: downloadTotal,
      active: byStatus.pending + byStatus.downloading + byStatus.ingesting,
      byStatus,
    },
    sync: { cursor: String(syncSeqCounter), counts: syncCounts },
  };
}

// ---------------------------------------------------------------------------
// HTTP 路由
// ---------------------------------------------------------------------------
function sendJson(res: ServerResponse, status: number, body: unknown): void {
  res.writeHead(status, { "content-type": "application/json; charset=utf-8" });
  res.end(JSON.stringify(body));
}

/** 路径段解码，畸形 % 转义回落原文（后续查不到资源自然 404，不抛 500）。 */
function safeDecode(segment: string): string {
  try {
    return decodeURIComponent(segment);
  } catch {
    return segment;
  }
}

function sendAdminPage(req: IncomingMessage, res: ServerResponse): void {
  sendHtmlPage(req, res, ADMIN_HTML);
}

function sendHtmlPage(
  req: IncomingMessage,
  res: ServerResponse,
  html: string,
): void {
  res.writeHead(200, {
    "content-type": "text/html; charset=utf-8",
    "content-length": Buffer.byteLength(html),
    "cache-control": "no-store",
    "x-content-type-options": "nosniff",
    "referrer-policy": "no-referrer",
    "content-security-policy":
      "default-src 'self'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
      "img-src 'self' data:; media-src 'self'; connect-src 'self'; " +
      "base-uri 'none'; frame-ancestors 'none'",
  });
  res.end(req.method === "HEAD" ? undefined : html);
}


/** 页面门禁：cookie 中的 mf_token → 用户；开放模式返回 default 行。 */
function pageUser(req: IncomingMessage): UserView | null {
  if (!authRequired()) {
    const row = getUserById(db, "default");
    return row ? userView(row) : null;
  }
  const cookie = req.headers.cookie ?? "";
  const match = /(?:^|;\s*)mf_token=([^;]+)/.exec(cookie);
  if (!match) return null;
  let token = match[1];
  try { token = decodeURIComponent(token); } catch { /* 原样验签 */ }
  const username = verifyToken(token);
  if (!username) return null;
  const row = getUserByUsername(db, username);
  return row ? userView(row) : null;
}

function redirectLogin(res: ServerResponse, next: string): void {
  res.writeHead(302, {
    location: `/login?next=${encodeURIComponent(next)}`,
    "cache-control": "no-store",
  });
  res.end();
}

const server = createServer((req, res) => {
  void (async () => {
    try {
      const url = new URL(req.url ?? "/", "http://localhost");
      const path = url.pathname;
      const method = req.method ?? "GET";

      if (path === "/health" && (method === "GET" || method === "HEAD")) {
        sendJson(res, 200, { ok: true, service: "music-fusion-server", version: SERVER_VERSION, fix: SERVER_FIX, minClientVersion: MIN_CLIENT_VERSION, commit: SERVER_COMMIT, buildTime: SERVER_BUILD_TIME, trackCount: trackCount() });
        return;
      }

      // ---- 独立登录页（fix39）：已登录/开放模式直接进后台 ----
      if (path === "/login" && (method === "GET" || method === "HEAD")) {
        if (pageUser(req)) {
          res.writeHead(302, { location: "/", "cache-control": "no-store" });
          res.end();
          return;
        }
        sendHtmlPage(req, res, LOGIN_HTML);
        return;
      }

      // ---- Web 管理后台（鉴权模式未登录先跳登录页，不展示内容） ----
      if ((path === "/" || path === "/admin") && (method === "GET" || method === "HEAD")) {
        if (!pageUser(req)) { redirectLogin(res, path); return; }
        sendAdminPage(req, res);
        return;
      }

      // ---- Web 播放子集（同后台门禁） ----
      if (path === "/player" && (method === "GET" || method === "HEAD")) {
        if (!pageUser(req)) { redirectLogin(res, path); return; }
        sendHtmlPage(req, res, PLAYER_HTML);
        return;
      }

      // ---- Web 迷你播放 + 桌面歌词（同后台门禁） ----
      if (path === "/mini" && (method === "GET" || method === "HEAD")) {
        if (!pageUser(req)) { redirectLogin(res, path); return; }
        sendHtmlPage(req, res, MINI_PLAYER_HTML);
        return;
      }

      // ---- 三期 K 歌扫码点歌手机页（二维码 joinPath 落点，页面壳公开；
      // 加入/信令凭 URL 中的 joinToken 与 memberToken，见 karaoke-join-page.ts） ----
      if (path === "/karaoke/join" && (method === "GET" || method === "HEAD")) {
        sendHtmlPage(req, res, KARAOKE_JOIN_HTML);
        return;
      }

      // ---- 三期 K 歌手机无线麦 WebRTC 页（页面壳公开，CSP 同
      // sendHtmlPage；加入/信令凭 URL 中的 joinToken 与 memberToken，
      // getUserMedia 须 HTTPS 安全上下文，见 karaoke-mic-page.ts） ----
      if (path === "/karaoke/mic" && (method === "GET" || method === "HEAD")) {
        sendHtmlPage(req, res, KARAOKE_MIC_HTML);
        return;
      }

      // fix257小修 NAS 自定义搜索推荐词（需登录，开放模式放行）
      if (path === "/api/search/suggest-words" && method === "GET") {
        if (!requireUser(req, res)) return;
        sendJson(res, 200, { ok: true, words: searchSuggestWords });
        return;
      }

      if (path === "/api/admin/overview" && method === "GET") {
        const user = requireAdmin(req, res);
        if (!user) return;
        sendJson(res, 200, { ok: true, overview: adminOverview(user.username, user.role) });
        return;
      }

      // ---- 曲库健康 + 匹配确认队列（admin，逻辑在 library-admin.ts） ----
      const adminCtx: LibraryAdminContext = { db, nowIso, nextSyncSeq };
      if (path === "/api/admin/library-health" && method === "GET") {
        if (!requireAdmin(req, res)) return;
        sendJson(res, 200, { ok: true, health: libraryHealth(adminCtx) });
        return;
      }
      if (path === "/api/admin/match-queue" && method === "GET") {
        if (!requireAdmin(req, res)) return;
        const status = url.searchParams.get("status");
        if (status && !["pending", "confirmed", "rejected"].includes(status)) {
          throw httpError(400, "bad_request", "status must be pending/confirmed/rejected");
        }
        sendJson(res, 200, { ok: true, items: listMatchQueue(adminCtx, status) });
        return;
      }
      if (path === "/api/admin/match-queue" && method === "POST") {
        if (!requireAdmin(req, res)) return;
        const body = await readJsonBody(req, 256 * 1024);
        if (!isRecord(body) || !isRecord(body.candidate)) {
          throw httpError(400, "bad_request", "candidate object required");
        }
        const item = enqueueMatchCandidate(
          adminCtx,
          body.candidate as MatchCandidate,
          typeof body.recordingId === "string" && body.recordingId
            ? body.recordingId
            : null,
          typeof body.confidence === "string" && body.confidence
            ? body.confidence
            : "low",
        );
        sendJson(res, 201, { ok: true, item });
        return;
      }
      const matchAction = /^\/api\/admin\/match-queue\/([^/]+)\/(confirm|reject)$/.exec(path);
      if (matchAction && method === "POST") {
        if (!requireAdmin(req, res)) return;
        const queueId = decodeURIComponent(matchAction[1]);
        let result;
        if (matchAction[2] === "confirm") {
          const body = await readJsonBody(req, 64 * 1024).catch(() => ({}));
          const targetId =
            isRecord(body) && typeof body.recordingId === "string" && body.recordingId
              ? body.recordingId
              : null;
          result = confirmMatch(adminCtx, queueId, targetId);
        } else {
          req.resume();
          result = rejectMatch(adminCtx, queueId);
        }
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 200, {
          ok: true,
          item: result.item,
          mergedSources: result.mergedSources,
        });
        return;
      }

      if (path === "/api/scan" && method === "POST") {
        if (!requireAdmin(req, res)) { req.resume(); return; }
        req.resume();
        await new Promise<void>((resolvePromise) => req.on("end", resolvePromise));
        try {
          const scanResult = scanLibrary();
          scheduleEnrich();
          sendJson(res, 200, { ok: true, ...scanResult });
        } catch (err) {
          sendJson(res, 500, {
            ok: false,
            error: { code: "scan_failed", message: err instanceof Error ? err.message : String(err) },
          });
        }
        return;
      }

      // fix48 存量重复清理（admin）：默认 dryRun 只报告；
      // dryRun=false 删内容哈希完全相同的重复文件保留一首，
      // 疑似重复（歌名+歌手+时长）只报告不自动删。
      if (path === "/api/admin/dedup-cleanup" && method === "POST") {
        if (!requireAdmin(req, res)) return;
        const body = await readJsonBody(req, 64 * 1024).catch(() => ({}));
        const dryRun = !(isRecord(body) && body.dryRun === false);
        const result = await dedupCleanup(dryRun);
        sendJson(res, 200, { ok: true, dryRun, ...result });
        return;
      }

      // fix170 删除 NAS 曲库文件：真删 nas_file/mv 文件并墓碑
      // 来源；无存活来源墓碑 Recording。路径越界拒绝。
      const libraryDeleteMatch =
        /^\/api\/library\/recordings\/([^/]+)$/.exec(path);
      if (libraryDeleteMatch && method === "DELETE") {
        if (!requireAuth(req, res)) return;
        const recordingId = decodeURIComponent(libraryDeleteMatch[1]);
        const rec = db.prepare(
          "SELECT id FROM recordings WHERE id = ? AND deleted = 0",
        ).get(recordingId) as Row | undefined;
        if (!rec) {
          sendJson(res, 404, { ok: false, error: {
            code: "not_found", message: "recording not found" } });
          return;
        }
        const fileSources = db.prepare(
          `SELECT id, locator FROM sources WHERE recording_id = ?
             AND kind IN ('nas_file', 'mv') AND deleted = 0`,
        ).all(recordingId) as Row[];
        if (fileSources.length === 0) {
          sendJson(res, 404, { ok: false, error: {
            code: "not_found", message: "no NAS file for recording" } });
          return;
        }
        let deletedFiles = 0;
        for (const src of fileSources) {
          const abs = join(musicDir, String(src.locator));
          if (!abs.startsWith(musicDir)) {
            sendJson(res, 400, { ok: false, error: {
              code: "bad_request", message: "locator out of library" } });
            return;
          }
          if (existsSync(abs)) { rmSync(abs, { force: true }); deletedFiles++; }
          const ts = nowIso();
          db.prepare(
            `UPDATE sources SET deleted = 1,
               availability = 'unavailable', updated_at = ?,
               sync_seq = ? WHERE id = ?`,
          ).run(ts, nextSyncSeq(), String(src.id));
        }
        const refs = db.prepare(
          "SELECT COUNT(*) AS n FROM sources WHERE recording_id = ? AND deleted = 0",
        ).get(recordingId) as Row;
        if (Number(refs.n) === 0) {
          const ts = nowIso();
          db.prepare(
            `UPDATE recordings SET deleted = 1, updated_at = ?,
               sync_seq = ? WHERE id = ? AND deleted = 0`,
          ).run(ts, nextSyncSeq(), recordingId);
        }
        sendJson(res, 200, { ok: true, deletedFiles });
        return;
      }

      if (path === "/api/library" && method === "GET") {
        sendJson(res, 200, { ok: true, recordings: listLibrary() });
        return;
      }

      // 曲库搜索（Web 播放子集用；与 library 同为只读放行）：
      // q 按歌名/歌手/专辑大小写不敏感包含匹配，空 q 返回全量（limit 截断）。
      if (path === "/api/library/search" && method === "GET") {
        const q = (url.searchParams.get("q") ?? "").trim().toLowerCase();
        const rawLimit = Number(url.searchParams.get("limit") ?? 200);
        const limit = Number.isInteger(rawLimit)
          ? Math.min(1000, Math.max(1, rawLimit)) : 200;
        const all = listLibrary();
        const matched = q
          ? all.filter((rec) =>
              rec.title.toLowerCase().includes(q) ||
              rec.artists.some((a) => a.toLowerCase().includes(q)) ||
              (rec.album ?? "").toLowerCase().includes(q))
          : all;
        sendJson(res, 200, {
          ok: true,
          query: q,
          total: matched.length,
          recordings: matched.slice(0, limit),
        });
        return;
      }

      // ---- 二期 MV（与 library/stream 同为只读放行，不查 token；
      // Web <video> 同样无法带头，公网暴露请置反向代理鉴权后） ----
      if (path === "/api/mv" && method === "GET") {
        const q = (url.searchParams.get("q") ?? "").trim().toLowerCase();
        const rawLimit = url.searchParams.get("limit");
        const parsedLimit = rawLimit == null ? null : Number(rawLimit);
        const limit = parsedLimit != null && Number.isInteger(parsedLimit)
          ? Math.min(1000, Math.max(1, parsedLimit)) : null;
        const all = listMvRecordings();
        const matched = q
          ? all.filter((rec) =>
              rec.title.toLowerCase().includes(q) ||
              rec.artists.some((a) => a.toLowerCase().includes(q)) ||
              (rec.album ?? "").toLowerCase().includes(q))
          : all;
        sendJson(res, 200, {
          ok: true,
          query: q,
          total: matched.length,
          recordings: limit == null ? matched : matched.slice(0, limit),
        });
        return;
      }

      const mvStreamMatch = /^\/api\/mv\/stream\/([^/]+)$/.exec(path);
      if (mvStreamMatch && (method === "GET" || method === "HEAD")) {
        streamMvSource(req, res, decodeURIComponent(mvStreamMatch[1]));
        return;
      }

      const mvMatch = /^\/api\/mv\/([^/]+)$/.exec(path);
      if (mvMatch && method === "GET") {
        const detail = mvRecordingDetail(decodeURIComponent(mvMatch[1]));
        if (!detail) {
          sendJson(res, 404, {
            ok: false,
            error: { code: "not_found", message: "recording not found" },
          });
          return;
        }
        sendJson(res, 200, { ok: true, recording: detail });
        return;
      }

      // ---- 认证（login 不要求 token） ----
      if (path === "/api/auth/login" && method === "POST") {
        const body = await readJsonBody(req, 64 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const username = typeof body.username === "string" ? body.username.trim() : "";
        const password = typeof body.password === "string" ? body.password : "";
        if (authRequired()) {
          const row = username ? getUserByUsername(db, username) : undefined;
          const dbOk = row && String(row.password_hash ?? "")
            ? verifyPassword(password, String(row.password_hash))
            : false;
          const envOk = Boolean(subsonicPassword) &&
            username === (subsonicUser || "admin") && password === subsonicPassword;
          if (!row || (!dbOk && !envOk)) {
            sendJson(res, 401, {
              ok: false,
              error: { code: "unauthorized", message: "wrong username or password" },
            });
            return;
          }
          const view = userView(row);
          sendJson(res, 200, {
            ok: true,
            token: issueToken(view.username),
            user: { id: view.id, username: view.username, role: view.role },
          });
          return;
        }
        // 开放模式：任意账号（旧行为），行不存在则建占位行
        const userId = username || "default";
        ensureUser(userId, username || undefined);
        const row = getUserById(db, userId);
        const view = row ? userView(row) : null;
        sendJson(res, 200, {
          ok: true,
          token: issueToken(userId),
          user: {
            id: userId,
            username: view?.username ?? userId,
            role: view?.role ?? "user",
          },
        });
        return;
      }

      if (path === "/api/auth/me" && method === "GET") {
        const user = requireUser(req, res);
        if (!user) return;
        sendJson(res, 200, { ok: true, user, authRequired: authRequired() });
        return;
      }

      // ---- 多用户 CRUD（admin；首个管理员引导例外见 POST） ----
      if (path === "/api/users" && method === "POST") {
        // 引导：尚无可登录管理员时允许未登录创建首个 admin（强制 admin 角色），
        // 创建后鉴权开启，后续建号必须 admin token。
        const bootstrap = !hasPasswordAdmin(db);
        if (!bootstrap && !requireAdmin(req, res)) return;
        const body = await readJsonBody(req, 64 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const validated = validateCreateUser(body);
        if (!validated.ok) throw httpError(400, "bad_request", validated.message);
        if (getUserByUsername(db, validated.username)) {
          sendJson(res, 409, {
            ok: false,
            error: { code: "conflict", message: "username already exists" },
          });
          return;
        }
        const created = createUser(db, {
          username: validated.username,
          password: validated.password,
          role: bootstrap ? "admin" : validated.role,
        }, nowIso());
        sendJson(res, 201, { ok: true, user: created, bootstrap });
        return;
      }

      if (path === "/api/users" && method === "GET") {
        if (!requireAdmin(req, res)) return;
        sendJson(res, 200, { ok: true, users: listUsers(db) });
        return;
      }

      const userMatch = /^\/api\/users\/([^/]+)$/.exec(path);
      if (userMatch && (method === "GET" || method === "PATCH" || method === "DELETE")) {
        const me = requireUser(req, res);
        if (!me) return;
        const targetId = decodeURIComponent(userMatch[1]);
        const target = getUserById(db, targetId);
        if (!target) {
          sendJson(res, 404, {
            ok: false,
            error: { code: "not_found", message: "user not found" },
          });
          return;
        }
        const isSelf = me.id === targetId;
        const isAdmin = !authRequired() || me.role === "admin";
        if (method === "GET") {
          if (!isAdmin && !isSelf) {
            sendJson(res, 403, {
              ok: false,
              error: { code: "forbidden", message: "admin role required" },
            });
            return;
          }
          sendJson(res, 200, { ok: true, user: userView(target) });
          return;
        }
        if (method === "DELETE") {
          if (!isAdmin) {
            sendJson(res, 403, {
              ok: false,
              error: { code: "forbidden", message: "admin role required" },
            });
            return;
          }
          if (targetId === "default") {
            sendJson(res, 409, {
              ok: false,
              error: { code: "conflict", message: "default system user cannot be deleted" },
            });
            return;
          }
          if (isSelf) {
            sendJson(res, 409, {
              ok: false,
              error: { code: "conflict", message: "cannot delete yourself" },
            });
            return;
          }
          if (String(target.role) === "admin" && countAdmins(db) <= 1) {
            sendJson(res, 409, {
              ok: false,
              error: { code: "conflict", message: "cannot delete the last admin" },
            });
            return;
          }
          // 歌单/收藏经 FK 级联；播放历史无 user FK，手动清
          db.prepare("DELETE FROM play_history WHERE user_id = ?").run(targetId);
          db.prepare("DELETE FROM users WHERE id = ?").run(targetId);
          sendJson(res, 200, { ok: true, deleted: targetId });
          return;
        }
        // PATCH：admin 可改角色/密码；本人仅可改自己密码（须验当前密码，
        // 无密码占位行在开放模式下可直接设密）。
        const body = await readJsonBody(req, 64 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const sets: string[] = [];
        const values: unknown[] = [];
        if (body.role !== undefined) {
          if (!isAdmin) {
            sendJson(res, 403, {
              ok: false,
              error: { code: "forbidden", message: "admin role required" },
            });
            return;
          }
          if (body.role !== "admin" && body.role !== "user") {
            throw httpError(400, "bad_request", "role must be 'admin' or 'user'");
          }
          if (String(target.role) === "admin" && body.role === "user" &&
              countAdmins(db) <= 1) {
            sendJson(res, 409, {
              ok: false,
              error: { code: "conflict", message: "cannot demote the last admin" },
            });
            return;
          }
          sets.push("role = ?");
          values.push(body.role as UserRole);
        }
        if (body.password !== undefined) {
          if (!isAdmin && !isSelf) {
            sendJson(res, 403, {
              ok: false,
              error: { code: "forbidden", message: "admin role required" },
            });
            return;
          }
          const password = typeof body.password === "string" ? body.password : "";
          if (password.length < 6 || password.length > 256) {
            throw httpError(400, "bad_request", "password must be 6-256 chars");
          }
          if (!isAdmin && String(target.password_hash ?? "")) {
            const current = typeof body.currentPassword === "string"
              ? body.currentPassword : "";
            if (!verifyPassword(current, String(target.password_hash))) {
              sendJson(res, 401, {
                ok: false,
                error: { code: "unauthorized", message: "current password incorrect" },
              });
              return;
            }
          }
          sets.push("password_hash = ?");
          values.push(hashPassword(password));
        }
        if (sets.length === 0) {
          throw httpError(400, "bad_request", "nothing to update (role/password)");
        }
        sets.push("updated_at = ?");
        values.push(nowIso(), targetId);
        db.prepare(`UPDATE users SET ${sets.join(", ")} WHERE id = ?`).run(...values);
        sendJson(res, 200, {
          ok: true,
          user: userView(getUserById(db, targetId) as Row),
        });
        return;
      }

      // ---- 插件清单（本体在客户端执行，服务端只存清单同步；逻辑 plugins.ts） ----
      // 鉴权 requireAuth 与 downloads/sync 一致：登录用户可读写、开放模式
      // 放行；后台页插件区因此全员可见，写操作走本组接口鉴权（与
      // health/match 的 admin 区不同，勿混淆）。
      const pluginsCtx: PluginsContext = { db, nowIso };
      if (path === "/api/plugins" && method === "GET") {
        if (!requireAuth(req, res)) return;
        sendJson(res, 200, { ok: true, plugins: listPlugins(db) });
        return;
      }
      if (path === "/api/plugins" && method === "POST") {
        if (!requireAuth(req, res)) return;
        const body = await readJsonBody(req, 256 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const result = registerPlugin(pluginsCtx, body);
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, result.created ? 201 : 200, {
          ok: true,
          plugin: result.plugin,
          created: result.created,
        });
        return;
      }
      const pluginMatch = /^\/api\/plugins\/([^/]+)$/.exec(path);
      if (pluginMatch && (method === "PATCH" || method === "DELETE")) {
        if (!requireAuth(req, res)) return;
        const pluginId = decodeURIComponent(pluginMatch[1]);
        if (method === "DELETE") {
          req.resume();
          if (!deletePlugin(db, pluginId)) {
            sendJson(res, 404, {
              ok: false,
              error: { code: "not_found", message: "plugin not found" },
            });
            return;
          }
          sendJson(res, 200, { ok: true, deleted: pluginId });
          return;
        }
        const body = await readJsonBody(req, 256 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const result = updatePlugin(pluginsCtx, pluginId, body);
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 200, { ok: true, plugin: result.plugin });
        return;
      }

      // ---- 三期 K 歌无线麦信令（逻辑 signaling.ts，房间内存态） ----
      // 鉴权分工：建房 requireAuth（电视已登录，开放模式放行）；
      // 扫码加入/信令/心跳凭会话令牌（joinToken/hostToken/memberToken，
      // 客人无账号）；查房账号或 memberToken 任一；关房 host 令牌或账号。
      if (path === "/api/karaoke/rooms" && method === "POST") {
        if (!requireAuth(req, res)) return;
        const body = await readJsonBody(req, 64 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const result = createKaraokeRoom(karaokeSignaling, body);
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 201, {
          ok: true,
          room: result.room,
          joinToken: result.joinToken,
          hostToken: result.hostToken,
          joinPath: result.joinPath,
          joinUrl: result.joinUrl,
        });
        return;
      }
      const karaokeSubMatch =
        /^\/api\/karaoke\/rooms\/([^/]+)\/(join|signals|heartbeat)$/.exec(path);
      if (karaokeSubMatch) {
        const roomId = safeDecode(karaokeSubMatch[1]);
        const action = karaokeSubMatch[2];
        if (action === "join" && method === "POST") {
          const body = await readJsonBody(req, 64 * 1024);
          if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
          const result = joinKaraokeRoom(karaokeSignaling, roomId, body);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 201, {
            ok: true,
            member: result.member,
            memberToken: result.memberToken,
            room: result.room,
          });
          return;
        }
        if (action === "signals" && method === "POST") {
          // payload 上限 64KB（signaling.ts 校验），信封留余量到 128KB
          const body = await readJsonBody(req, 128 * 1024);
          if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
          const result = postKaraokeSignal(karaokeSignaling, roomId, body);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 201, {
            ok: true,
            signal: result.signal,
            deliveredTo: result.deliveredTo,
          });
          return;
        }
        if (action === "signals" && method === "GET") {
          const result = pollKaraokeSignals(
            karaokeSignaling,
            roomId,
            url.searchParams.get("memberToken"),
            url.searchParams.get("since"),
          );
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, {
            ok: true,
            signals: result.signals,
            nextSince: result.nextSince,
            truncated: result.truncated,
            roomExpiresAt: result.roomExpiresAt,
          });
          return;
        }
        if (action === "heartbeat" && method === "POST") {
          const body = await readJsonBody(req, 64 * 1024);
          if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
          const result = heartbeatKaraokeRoom(karaokeSignaling, roomId, body);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, {
            ok: true,
            member: result.member,
            roomExpiresAt: result.roomExpiresAt,
            heartbeatIntervalMs: result.heartbeatIntervalMs,
            memberOnlineMs: result.memberOnlineMs,
          });
          return;
        }
        // 子路径存在但方法不对：落到下方统一 404（与其它路由口径一致）
      }
      const karaokeRoomMatch = /^\/api\/karaoke\/rooms\/([^/]+)$/.exec(path);
      if (karaokeRoomMatch && (method === "GET" || method === "DELETE")) {
        const roomId = safeDecode(karaokeRoomMatch[1]);
        if (method === "GET") {
          const memberToken = url.searchParams.get("memberToken");
          if (memberToken !== null) {
            const auth = authenticateKaraokeMember(
              karaokeSignaling,
              roomId,
              memberToken,
            );
            if (!auth.ok) {
              sendJson(res, auth.status, {
                ok: false,
                error: { code: auth.code, message: auth.message },
              });
              return;
            }
          } else if (!requireAuth(req, res)) {
            return;
          }
          const result = getKaraokeRoom(karaokeSignaling, roomId);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, { ok: true, room: result.room });
          return;
        }
        req.resume();
        const hostToken = url.searchParams.get("hostToken");
        const memberToken = url.searchParams.get("memberToken");
        if (hostToken === null && memberToken === null) {
          if (!requireAuth(req, res)) return;
          const result = closeKaraokeRoom(karaokeSignaling, roomId, {
            authorized: true,
          });
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, { ok: true, closed: result.closed });
          return;
        }
        const result = closeKaraokeRoom(karaokeSignaling, roomId, {
          hostToken: hostToken ?? undefined,
          memberToken: memberToken ?? undefined,
        });
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 200, { ok: true, closed: result.closed });
        return;
      }

      // ---- 三期 K 歌录音管理（逻辑 recordings.ts，私人数据要求登录） ----
      const recordingsCtx: RecordingsContext = {
        db,
        recordingsDir: join(dataDir, "karaoke-recordings"),
        nowIso,
      };
      if (path === "/api/karaoke/recordings" && method === "POST") {
        const user = requireUser(req, res);
        if (!user) return;
        const parsed = parseRecordingUploadMeta(url.searchParams);
        if (!parsed.ok) {
          req.resume();
          throw httpError(400, "bad_request", parsed.message);
        }
        const contentType = String(req.headers["content-type"] ?? "")
          .split(";")[0]?.trim().toLowerCase() ?? "";
        if (
          contentType &&
          !contentType.startsWith("audio/") &&
          contentType !== "application/octet-stream"
        ) {
          req.resume();
          throw httpError(400, "bad_request", "content-type must be audio/*");
        }
        const maxBytes =
          Number(process.env.KARAOKE_RECORDING_MAX_BYTES) > 0
            ? Number(process.env.KARAOKE_RECORDING_MAX_BYTES)
            : KARAOKE_RECORDING_MAX_BYTES;
        ensureRecordingsDir(recordingsCtx);
        const id = "krec_" + randomUUID().replace(/-/g, "").slice(0, 24);
        const finalPath = recordingFilePath(
          recordingsCtx, `${id}.${parsed.meta.format}`);
        if (!finalPath) throw httpError(500, "internal", "recording path invalid");
        const partPath = finalPath + ".part";
        let sizeBytes = 0;
        let tooLarge = false;
        const out = createWriteStream(partPath);
        try {
          for await (const chunk of req) {
            const buf = chunk as Buffer;
            sizeBytes += buf.length;
            if (sizeBytes > maxBytes) {
              tooLarge = true;
              break;
            }
            if (!out.write(buf)) {
              await new Promise<void>((resolveDrain) =>
                out.once("drain", () => resolveDrain()));
            }
          }
        } finally {
          out.end();
          await new Promise<void>((resolveEnd) =>
            out.once("close", () => resolveEnd()));
        }
        if (tooLarge) {
          rmSync(partPath, { force: true });
          throw httpError(413, "too_large",
            `recording exceeds ${maxBytes} bytes`);
        }
        if (sizeBytes === 0) {
          rmSync(partPath, { force: true });
          throw httpError(400, "bad_request", "recording body must be non-empty");
        }
        renameSync(partPath, finalPath);
        try {
          const recording = insertRecording(
            recordingsCtx, id, user.id, parsed.meta, sizeBytes);
          sendJson(res, 201, { ok: true, recording });
        } catch (err) {
          rmSync(finalPath, { force: true });
          throw err;
        }
        return;
      }
      if (path === "/api/karaoke/recordings" && method === "GET") {
        const user = requireUser(req, res);
        if (!user) return;
        const rawLimit = Number(url.searchParams.get("limit") ?? 100);
        const limit = Number.isInteger(rawLimit)
          ? Math.min(500, Math.max(1, rawLimit)) : 100;
        const recordings = listRecordings(
          recordingsCtx, user.id,
          authRequired() && user.role === "admin", limit);
        sendJson(res, 200, { ok: true, recordings });
        return;
      }
      const recordingStreamMatch =
        /^\/api\/karaoke\/recordings\/([^/]+)\/stream$/.exec(path);
      if (recordingStreamMatch && (method === "GET" || method === "HEAD")) {
        const user = requireUser(req, res);
        if (!user) return;
        const target = recordingStreamTarget(
          recordingsCtx, safeDecode(recordingStreamMatch[1]), user.id,
          authRequired() && user.role === "admin");
        if (!target.ok) {
          sendJson(res, target.status, {
            ok: false,
            error: { code: target.code, message: target.message },
          });
          return;
        }
        serveFileRange(req, res, target.filePath, target.contentType);
        return;
      }
      const recordingMatch =
        /^\/api\/karaoke\/recordings\/([^/]+)$/.exec(path);
      if (recordingMatch &&
          (method === "GET" || method === "PATCH" || method === "DELETE")) {
        const user = requireUser(req, res);
        if (!user) return;
        const recordingId = safeDecode(recordingMatch[1]);
        const isAdmin = authRequired() && user.role === "admin";
        if (method === "GET") {
          const result = getRecording(
            recordingsCtx, recordingId, user.id, isAdmin);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, { ok: true, recording: result.recording });
          return;
        }
        if (method === "PATCH") {
          const body = await readJsonBody(req, 64 * 1024);
          const result = updateRecording(
            recordingsCtx, recordingId, user.id, isAdmin, body);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, { ok: true, recording: result.recording });
          return;
        }
        req.resume();
        const result = deleteRecording(
          recordingsCtx, recordingId, user.id, isAdmin);
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 200, { ok: true, deleted: result.deleted });
        return;
      }

      // ---- 电台定时录制（逻辑 radio-recordings.ts，私人数据要求登录） ----
      if (path === "/api/radio/recordings" && method === "POST") {
        const user = requireUser(req, res);
        if (!user) return;
        const body = await readJsonBody(req, 64 * 1024);
        const result = createRadioRecording(radioRecordingsCtx, user.id, body);
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 201, { ok: true, recording: result.recording });
        return;
      }
      if (path === "/api/radio/recordings" && method === "GET") {
        const user = requireUser(req, res);
        if (!user) return;
        const rawLimit = Number(url.searchParams.get("limit") ?? 100);
        const limit = Number.isInteger(rawLimit)
          ? Math.min(500, Math.max(1, rawLimit)) : 100;
        const recordings = listRadioRecordings(
          radioRecordingsCtx, user.id,
          authRequired() && user.role === "admin", limit);
        sendJson(res, 200, { ok: true, recordings });
        return;
      }
      const radioStreamMatch =
        /^\/api\/radio\/recordings\/([^/]+)\/stream$/.exec(path);
      if (radioStreamMatch && (method === "GET" || method === "HEAD")) {
        const user = requireUser(req, res);
        if (!user) return;
        const target = radioRecordingStreamTarget(
          radioRecordingsCtx, safeDecode(radioStreamMatch[1]), user.id,
          authRequired() && user.role === "admin");
        if (!target.ok) {
          sendJson(res, target.status, {
            ok: false,
            error: { code: target.code, message: target.message },
          });
          return;
        }
        serveFileRange(req, res, target.filePath, target.contentType);
        return;
      }
      const radioStopMatch =
        /^\/api\/radio\/recordings\/([^/]+)\/stop$/.exec(path);
      if (radioStopMatch && method === "POST") {
        const user = requireUser(req, res);
        if (!user) return;
        req.resume();
        const result = await stopRadioRecording(
          radioRecordingsCtx, safeDecode(radioStopMatch[1]), user.id,
          authRequired() && user.role === "admin");
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 200, { ok: true, recording: result.recording });
        return;
      }
      const radioMatch = /^\/api\/radio\/recordings\/([^/]+)$/.exec(path);
      if (radioMatch && (method === "GET" || method === "DELETE")) {
        const user = requireUser(req, res);
        if (!user) return;
        const radioId = safeDecode(radioMatch[1]);
        const isAdmin = authRequired() && user.role === "admin";
        if (method === "GET") {
          const result = getRadioRecording(
            radioRecordingsCtx, radioId, user.id, isAdmin);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, { ok: true, recording: result.recording });
          return;
        }
        req.resume();
        const result = deleteRadioRecording(
          radioRecordingsCtx, radioId, user.id, isAdmin);
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 200, { ok: true, deleted: result.deleted });
        return;
      }

      // ---- 听歌识曲骨架（逻辑 recognition.ts，私人数据要求登录；
      // 与电台当前曲识别共用一条链 source=radio） ----
      if (path === "/api/recognition/engine" && method === "GET") {
        const user = requireUser(req, res);
        if (!user) return;
        sendJson(res, 200, { ok: true, engine: recognitionCtx.engineStatus });
        return;
      }
      if (path === "/api/recognition" && method === "POST") {
        const user = requireUser(req, res);
        if (!user) return;
        const parsed = parseRecognitionUploadMeta(url.searchParams);
        if (!parsed.ok) {
          req.resume();
          throw httpError(400, "bad_request", parsed.message);
        }
        const contentType = String(req.headers["content-type"] ?? "")
          .split(";")[0]?.trim().toLowerCase() ?? "";
        if (
          contentType &&
          !contentType.startsWith("audio/") &&
          contentType !== "application/octet-stream"
        ) {
          req.resume();
          throw httpError(400, "bad_request", "content-type must be audio/*");
        }
        ensureRecognitionDir(recognitionCtx);
        const id = "recog_" + randomUUID().replace(/-/g, "").slice(0, 24);
        const finalPath = recognitionFilePath(
          recognitionCtx, `${id}.${parsed.meta.format}`);
        if (!finalPath) throw httpError(500, "internal", "recognition path invalid");
        const partPath = finalPath + ".part";
        let sizeBytes = 0;
        let tooLarge = false;
        const out = createWriteStream(partPath);
        try {
          for await (const chunk of req) {
            const buf = chunk as Buffer;
            sizeBytes += buf.length;
            if (sizeBytes > recognitionCtx.maxBytes) {
              tooLarge = true;
              break;
            }
            if (!out.write(buf)) {
              await new Promise<void>((resolveDrain) =>
                out.once("drain", () => resolveDrain()));
            }
          }
        } finally {
          out.end();
          await new Promise<void>((resolveEnd) =>
            out.once("close", () => resolveEnd()));
        }
        if (tooLarge) {
          rmSync(partPath, { force: true });
          throw httpError(413, "too_large",
            `recognition clip exceeds ${recognitionCtx.maxBytes} bytes`);
        }
        if (sizeBytes === 0) {
          rmSync(partPath, { force: true });
          throw httpError(400, "bad_request", "recognition clip body must be non-empty");
        }
        renameSync(partPath, finalPath);
        try {
          const task = insertRecognitionTask(
            recognitionCtx, id, user.id, parsed.meta, sizeBytes);
          scheduleRecognitionTask(recognitionCtx, id);
          sendJson(res, 201, { ok: true, task });
        } catch (err) {
          rmSync(finalPath, { force: true });
          throw err;
        }
        return;
      }
      if (path === "/api/recognition" && method === "GET") {
        const user = requireUser(req, res);
        if (!user) return;
        const rawLimit = Number(url.searchParams.get("limit") ?? 100);
        const limit = Number.isInteger(rawLimit)
          ? Math.min(500, Math.max(1, rawLimit)) : 100;
        const tasks = listRecognitionTasks(
          recognitionCtx, user.id,
          authRequired() && user.role === "admin", limit);
        sendJson(res, 200, { ok: true, tasks });
        return;
      }
      const recognitionMatch = /^\/api\/recognition\/([^/]+)$/.exec(path);
      if (recognitionMatch && (method === "GET" || method === "DELETE")) {
        const user = requireUser(req, res);
        if (!user) return;
        const recognitionId = safeDecode(recognitionMatch[1]);
        const isAdmin = authRequired() && user.role === "admin";
        if (method === "GET") {
          const result = getRecognitionTask(
            recognitionCtx, recognitionId, user.id, isAdmin);
          if (!result.ok) {
            sendJson(res, result.status, {
              ok: false,
              error: { code: result.code, message: result.message },
            });
            return;
          }
          sendJson(res, 200, { ok: true, task: result.task });
          return;
        }
        req.resume();
        const result = deleteRecognitionTask(
          recognitionCtx, recognitionId, user.id, isAdmin);
        if (!result.ok) {
          sendJson(res, result.status, {
            ok: false,
            error: { code: result.code, message: result.message },
          });
          return;
        }
        sendJson(res, 200, { ok: true, deleted: result.deleted });
        return;
      }

      // ---- 下载入库 ----
      if (path === "/api/downloads" && method === "POST") {
        if (!requireAuth(req, res)) return;
        const body = await readJsonBody(req, 1024 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        if (body.target !== "nas" && body.target !== "mv") {
          throw httpError(400, "bad_request", "target must be 'nas' or 'mv'");
        }
        const target = body.target;
        const title = typeof body.title === "string" ? body.title.trim() : "";
        if (!title) throw httpError(400, "bad_request", "title must be non-empty");
        let downloadUrl: URL;
        try {
          downloadUrl = new URL(typeof body.url === "string" ? body.url : "");
        } catch {
          throw httpError(400, "bad_request", "url must be a valid http/https URL");
        }
        if (downloadUrl.protocol !== "http:" && downloadUrl.protocol !== "https:") {
          throw httpError(400, "bad_request", "url must be http/https");
        }
        if (body.artists !== undefined && !Array.isArray(body.artists)) {
          throw httpError(400, "bad_request", "artists must be an array");
        }
        const artists = strArray(body.artists).map((a) => a.trim()).filter(Boolean);
        const headers: Record<string, string> = {};
        if (body.headers !== undefined) {
          if (!isRecord(body.headers)) {
            throw httpError(400, "bad_request", "headers must be an object");
          }
          for (const [key, value] of Object.entries(body.headers)) {
            if (typeof value !== "string") {
              throw httpError(400, "bad_request", "headers values must be strings");
            }
            headers[key] = value;
          }
        }
        // fix88 实际音质档记录：只接受四档 wire 值，其余忽略不报错
        // （旧客户端不传；地址已按档取链，服务端不据此再选链）
        const quality = ["low", "standard", "high", "super"].includes(
          String(body.quality)) ? String(body.quality) : null;
        for (const key of ["album", "isrc", "coverUrl", "recordingId"]) {
          if (body[key] !== undefined && typeof body[key] !== "string") {
            throw httpError(400, "bad_request", `${key} must be a string`);
          }
        }
        // MV 入库附加元数据（target='mv' 时存 meta_json，ingest 时消费）
        // fix50：NAS 下载随任务带歌词（body.lyrics={lines}），存 meta_json
        // 入库时写 lyrics 表；重复判重命中也回填存量无歌词歌曲。
        let metaJson: string | null = null;
        if (target === "nas") {
          // fix170 时长随任务存 meta，入库写 duration_ms，
          // 否则存量候选缺时长、判重恒跳过重复入库
          const dur = typeof body.durationMs === "number" &&
              Number.isFinite(body.durationMs) ? body.durationMs
            : typeof body.songDurationMs === "number" &&
              Number.isFinite(body.songDurationMs)
              ? body.songDurationMs : null;
          metaJson = JSON.stringify({
            ...(isRecord(body.lyrics) ? { lyrics: body.lyrics } : {}),
            ...(dur != null ? { durationMs: dur } : {}),
            // fix176 来源子分类随任务存，入库写 sources.plugin_id
            ...(typeof body.sourceLabel === "string" &&
                body.sourceLabel.trim()
              ? { sourceLabel: body.sourceLabel.trim() } : {}),
          });
        }
        if (target === "mv") {
          if (body.songDurationMs !== undefined &&
              (typeof body.songDurationMs !== "number" ||
               !Number.isFinite(body.songDurationMs) || body.songDurationMs < 0)) {
            throw httpError(400, "bad_request", "songDurationMs must be a non-negative number");
          }
          if (body.mv !== undefined && !isRecord(body.mv)) {
            throw httpError(400, "bad_request", "mv must be an object");
          }
          const mvIn = isRecord(body.mv) ? body.mv : {};
          const mvMeta: Record<string, unknown> = {};
          for (const key of ["platformMvId", "pluginId", "quality"]) {
            if (mvIn[key] !== undefined) {
              if (typeof mvIn[key] !== "string") {
                throw httpError(400, "bad_request", `mv.${key} must be a string`);
              }
              mvMeta[key] = mvIn[key];
            }
          }
          for (const key of ["durationMs", "offsetMs", "alignConfidence"]) {
            if (mvIn[key] !== undefined) {
              if (typeof mvIn[key] !== "number" || !Number.isFinite(mvIn[key])) {
                throw httpError(400, "bad_request", `mv.${key} must be a number`);
              }
              mvMeta[key] = mvIn[key];
            }
          }
          if (mvIn.hasAudioTrack !== undefined) {
            if (typeof mvIn.hasAudioTrack !== "boolean") {
              throw httpError(400, "bad_request", "mv.hasAudioTrack must be a boolean");
            }
            mvMeta.hasAudioTrack = mvIn.hasAudioTrack;
          }
          metaJson = JSON.stringify({
            ...(typeof body.recordingId === "string" && body.recordingId
              ? { recordingId: body.recordingId } : {}),
            ...(typeof body.songDurationMs === "number"
              ? { songDurationMs: body.songDurationMs } : {}),
            mv: mvMeta,
          });
        }
        // fix48 下载前判重：NAS 已有同曲（ISRC 或歌名+歌手+时长±3s）
        // 直接回 duplicate 不建任务不下载；force=true 才强制再下。
        if (target === "nas" && body.force !== true) {
          const dup = matchDuplicate(
            {
              title,
              artists,
              durationMs: typeof body.durationMs === "number" &&
                  Number.isFinite(body.durationMs)
                ? body.durationMs : null,
              isrc: strOrNull(body.isrc),
              sourceLabel: strOrNull(body.sourceLabel),
            },
            nasDedupCandidates(),
          );
          if (dup) {
            if (isRecord(body.lyrics)) {
              storeLyrics(db, dup.candidate.id, body.lyrics);
            }
            sendJson(res, 200, {
              ok: true,
              duplicate: true,
              matchType: dup.matchType,
              existing: {
                recordingId: dup.candidate.id,
                title: dup.candidate.title,
                artists: dup.candidate.artists,
              },
              task: null,
            });
            return;
          }
        }
        const id = "dl_" + randomUUID();
        const ts = nowIso();
        db.prepare(
          `INSERT INTO download_tasks (id, target, meta_json, status, title, artists_json, album, isrc, cover_url,
             url, headers_json, progress, quality, created_at, updated_at)
           VALUES (?, ?, ?, 'pending', ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?)`,
        ).run(
          id,
          target,
          metaJson,
          title,
          JSON.stringify(artists),
          strOrNull(body.album),
          strOrNull(body.isrc),
          strOrNull(body.coverUrl),
          downloadUrl.toString(),
          JSON.stringify(headers),
          quality,
          ts,
          ts,
        );
        enqueueDownload(id);
        sendJson(res, 201, { ok: true, task: downloadTaskView(getDownloadTask(id) as Row) });
        return;
      }

      if (path === "/api/downloads" && method === "GET") {
        if (!requireAuth(req, res)) return;
        const rows = db
          .prepare("SELECT * FROM download_tasks ORDER BY created_at DESC, id DESC")
          .all() as Row[];
        sendJson(res, 200, { ok: true, tasks: rows.map(downloadTaskView) });
        return;
      }

      const downloadMatch = /^\/api\/downloads\/([^/]+)(\/retry)?$/.exec(path);
      if (downloadMatch && (method === "GET" || method === "POST")) {
        if (!requireAuth(req, res)) return;
        const taskId = decodeURIComponent(downloadMatch[1]);
        const task = getDownloadTask(taskId);
        if (!task) {
          sendJson(res, 404, { ok: false, error: { code: "not_found", message: "download task not found" } });
          return;
        }
        if (downloadMatch[2] === "/retry") {
          if (method !== "POST") {
            sendJson(res, 404, { ok: false, error: { code: "not_found", message: `no route: ${method} ${path}` } });
            return;
          }
          req.resume();
          if (String(task.status) !== "failed") {
            sendJson(res, 409, {
              ok: false,
              error: { code: "conflict", message: `only failed tasks can retry (status=${String(task.status)})` },
            });
            return;
          }
          updateDownloadTask(taskId, { status: "pending", progress: 0, error: null });
          enqueueDownload(taskId);
          sendJson(res, 200, { ok: true, task: downloadTaskView(getDownloadTask(taskId) as Row) });
          return;
        }
        if (method !== "GET") {
          sendJson(res, 404, { ok: false, error: { code: "not_found", message: `no route: ${method} ${path}` } });
          return;
        }
        sendJson(res, 200, { ok: true, task: downloadTaskView(task) });
        return;
      }

      // ---- 云端加密备份（fix183）：只存客户端加密密文，服务端不见明文/令牌 ----
      if (path === "/api/cloud-backup" && (method === "PUT" || method === "GET")) {
        const userId = requireAuth(req, res);
        if (!userId) return;
        db.exec(`CREATE TABLE IF NOT EXISTS cloud_backups (
          user_id TEXT PRIMARY KEY, ciphertext TEXT NOT NULL, updated_at TEXT NOT NULL)`);
        if (method === "PUT") {
          const body = await readJsonBody(req, 10 * 1024 * 1024);
          if (!isRecord(body) || typeof body.ciphertext !== "string" || !body.ciphertext)
            throw httpError(400, "bad_request", "ciphertext required");
          const updatedAt = new Date().toISOString();
          db.prepare(`INSERT INTO cloud_backups (user_id, ciphertext, updated_at) VALUES (?, ?, ?)
            ON CONFLICT(user_id) DO UPDATE SET ciphertext = excluded.ciphertext, updated_at = excluded.updated_at`)
            .run(userId, body.ciphertext, updatedAt);
          sendJson(res, 200, { ok: true, updatedAt });
          return;
        }
        const row = db.prepare("SELECT ciphertext, updated_at FROM cloud_backups WHERE user_id = ?").get(userId) as Row | undefined;
        if (!row) { sendJson(res, 404, { ok: false, error: { code: "not_found", message: "no cloud backup" } }); return; }
        sendJson(res, 200, { ok: true, ciphertext: String(row.ciphertext), updatedAt: String(row.updated_at) });
        return;
      }

      // ---- 同步 ----
      if (path === "/api/sync/push" && method === "POST") {
        const userId = requireAuth(req, res);
        if (!userId) return;
        const body = await readJsonBody(req, 10 * 1024 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const { pendingMatches } = applySyncPush(body, userId);
        // serverCursor 仅表示服务端当前序号，客户端不应据此跳过 pull（会漏他人变更）
        sendJson(res, 200, { ok: true, pendingMatches, serverCursor: String(syncSeqCounter) });
        return;
      }

      // fix245 NAS 统计对比：服务器歌单/收藏已同步数 +
      // NAS 曲库扫描数，客户端与本机一一对比核对
      if (path === "/api/sync/counts" && method === "GET") {
        const countsUserId = requireAuth(req, res);
        if (!countsUserId) return;
        ensureClientDownloadRecords();
        const cnt = (sql: string, ...args: unknown[]): number => {
          const row = db.prepare(sql).get(...(args as never[])) as Row;
          return Number(row.n ?? 0);
        };
        sendJson(res, 200, {
          ok: true,
          playlistCount: cnt(
            "SELECT COUNT(*) AS n FROM playlists WHERE deleted = 0"),
          // fix253 收藏计数按用户过滤（旧口径全用户合计，
          // 与本机数对不上）
          favoriteCount: cnt(
            "SELECT COUNT(*) AS n FROM favorites " +
            "WHERE deleted = 0 AND user_id = ?", countsUserId),
          nasTrackCount: trackCount(),
          // fix246 本地清单数（只清单标记，不含本机路径/文件）
          localListCount: cnt(
            "SELECT COUNT(DISTINCT recording_id) AS n FROM sources " +
            "WHERE kind = 'local_file' AND deleted = 0"),
          // fix246 NAS 文件数（nas_file 来源曲目，区别全部曲目）
          nasFileCount: cnt(
            "SELECT COUNT(DISTINCT recording_id) AS n FROM sources " +
            "WHERE kind = 'nas_file' AND deleted = 0"),
          // fix246 下载记录数：客户端上报记录 + 服务器任务
          downloadRecordCount:
            cnt("SELECT COUNT(*) AS n FROM client_download_records " +
              "WHERE user_id = ?", countsUserId) +
            cnt("SELECT COUNT(*) AS n FROM download_tasks " +
              "WHERE id NOT IN (SELECT id FROM " +
              "client_download_tombstones WHERE user_id = ?)",
              countsUserId),
        });
        return;
      }

      if (path === "/api/sync/pull" && method === "GET") {
        const pullUserId = requireAuth(req, res);
        if (!pullUserId) return;
        const cursor = parseCursor(url.searchParams.get("cursor"));
        sendJson(res, 200, { ok: true, ...syncPull(cursor, 0, pullUserId) });
        return;
      }

      if (path === "/api/sync" && method === "POST") {
        const userId = requireAuth(req, res);
        if (!userId) return;
        const body = await readJsonBody(req, 10 * 1024 * 1024);
        if (!isRecord(body)) throw httpError(400, "bad_request", "body must be an object");
        const cursor = parseCursor(body.cursor);
        const { pendingMatches } = applySyncPush(body, userId);
        // push 后按客户端游标 pull：含他人变更，也回显本次 push（客户端幂等合并）
        sendJson(res, 200, { ok: true, ...syncPull(cursor, pendingMatches, userId) });
        return;
      }

      // ---- 转码 / 歌词（逻辑在 transcode.ts / lyrics.ts，此处仅接线） ----
      const transcodeMatch = /^\/api\/transcode\/([^/]+)$/.exec(path);
      if (transcodeMatch && method === "GET") {
        handleTranscode(
          req,
          res,
          { db, musicDir, sendJson, requireAuth },
          decodeURIComponent(transcodeMatch[1]),
          url.searchParams,
        );
        return;
      }

      const lyricsMatch = /^\/api\/lyrics\/([^/]+)$/.exec(path);
      if (lyricsMatch && (method === "GET" || method === "PUT")) {
        const recordingId = decodeURIComponent(lyricsMatch[1]);
        const ctx = { db, sendJson, requireAuth, readJsonBody };
        if (method === "GET") handleGetLyrics(req, res, ctx, recordingId);
        else await handlePutLyrics(req, res, ctx, recordingId);
        return;
      }

      const coverMatch = /^\/api\/cover\/(.+)$/.exec(path);
      if (coverMatch && (method === "GET" || method === "HEAD")) {
        if (!requireAuth(req, res)) return;
        serveCover(req, res, decodeURIComponent(coverMatch[1]));
        return;
      }

      const streamMatch = /^\/api\/stream\/(.+)$/.exec(path);
      if (streamMatch && (method === "GET" || method === "HEAD")) {
        streamRecording(req, res, decodeURIComponent(streamMatch[1]));
        return;
      }

      const restMatch = /^\/rest\/([A-Za-z0-9]+)(?:\.view)?$/.exec(path);
      if (restMatch && (method === "GET" || method === "HEAD" || method === "POST")) {
        handleSubsonic(req, res, restMatch[1], url.searchParams);
        return;
      }

      sendJson(res, 404, { ok: false, error: { code: "not_found", message: `no route: ${method} ${path}` } });
    } catch (err) {
      const status =
        err instanceof Error && typeof (err as Error & { status?: unknown }).status === "number"
          ? Number((err as Error & { status: number }).status)
          : 500;
      const code =
        err instanceof Error && typeof (err as Error & { code?: unknown }).code === "string"
          ? String((err as Error & { code: string }).code)
          : "internal";
      if (!res.headersSent) {
        sendJson(res, status, {
          ok: false,
          error: { code, message: err instanceof Error ? err.message : String(err) },
        });
      } else {
        res.end();
      }
    }
  })();
});

// 启动自动扫一次（MUSIC_DIR 不存在时只告警，不阻断启动）
try {
  const result = scanLibrary();
  console.log(`initial scan: ${JSON.stringify(result)}`);
  scheduleEnrich();
} catch (err) {
  console.warn(`initial scan skipped: ${err instanceof Error ? err.message : String(err)}`);
}
requeueUnfinishedDownloads();

// 转码缓存 LRU 定时清理：启动先清一轮，之后每小时一轮（unref 不阻断退出）
const transcodeCacheDir = process.env.TRANSCODE_CACHE_DIR
  ?? join(musicDir, ".transcode-cache");
const pruneCache = (): void => {
  try {
    const r = pruneTranscodeCache(transcodeCacheDir);
    if (r.removed > 0) console.log(`transcode cache prune: ${JSON.stringify(r)}`);
  } catch (err) {
    console.warn(`transcode cache prune skipped: ${err instanceof Error ? err.message : String(err)}`);
  }
};
pruneCache();
setInterval(pruneCache, 60 * 60 * 1000).unref();

server.listen(port, () => {
  const address = server.address();
  const actualPort = typeof address === "object" && address ? address.port : port;
  console.log(
    `music-fusion server listening on :${actualPort} data=${dataDir} music=${musicDir}`,
  );
});
