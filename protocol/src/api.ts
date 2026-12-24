/**
 * 客户端 ↔ 服务端 API 请求/响应类型（一期）。
 * 服务端与 Web 直接引用；Android 由同一 Schema 生成 Kotlin 模型。
 * 独立模式下不调用本 API；连接服务端后启用。
 */
import type { DownloadTarget, LyricLine, LyricResult } from "./plugin.js";
import type { MvQuality } from "./mv.js";
import type { RecordingWithSources } from "./recording.js";

export interface ApiError {
  code: string;
  message: string;
}

export type ApiResponse<T> =
  | { ok: true; data: T }
  | { ok: false; error: ApiError };

export interface Paged<T> {
  items: T[];
  total: number;
  page: number;
  pageSize: number;
}

// ---- 认证（多用户，管理员/普通用户两级） ----
export type UserRole = "admin" | "user";

export interface LoginRequest {
  username: string;
  password: string;
}

export interface LoginResponse {
  token: string;
  user: { id: string; username: string; role: UserRole };
}

/** 用户视图（永不含密码哈希）。 */
export interface User {
  id: string;
  username: string;
  role: UserRole;
  createdAt: string;
  updatedAt: string;
}

/**
 * POST /api/users（admin；尚无可登录管理员时允许未登录创建首个
 * admin，服务端强制 role=admin 并回 bootstrap=true，创建后鉴权开启）。
 * username 2-32 位 [A-Za-z0-9_.-] 且不为保留名 default，
 * password 6-256 位；重名 409。响应 { ok, user, bootstrap }。
 */
export interface CreateUserRequest {
  username: string;
  password: string;
  role?: UserRole;
}

/**
 * PATCH /api/users/:id：admin 可改 role/password；本人仅可改自己
 * 密码且须带 currentPassword 验旧。删/降最后一个 admin、删自己、
 * 删 default 系统行均 409。GET /api/users 列表与 DELETE 仅 admin，
 * GET /api/users/:id admin 或本人，GET /api/auth/me 返回当前用户。
 */
export interface UpdateUserRequest {
  role?: UserRole;
  password?: string;
  currentPassword?: string;
}

// ---- 曲库 ----
/**
 * GET /api/library/search?q=&limit=（Web 播放子集搜索；只读放行）：
 * q 按歌名/歌手/专辑包含匹配，空 q 全量；响应
 * { ok, query, total, recordings }，recordings 形状同 /api/library。
 * Web 播放页 GET /player 内嵌单页，播放走 /api/stream/:id、
 * 歌词走 /api/lyrics/:id。
 */
export interface LibrarySearchRequest {
  keyword: string;
  page?: number;
  pageSize?: number;
}

export type LibrarySearchResponse = Paged<RecordingWithSources>;

export interface ScanRequest {
  /** 要扫描的曲库目录；缺省为全部已配置目录。 */
  paths?: string[];
}

export interface ScanStatus {
  running: boolean;
  scannedFiles: number;
  addedRecordings: number;
  startedAt?: string;
  finishedAt?: string;
}

// ---- 下载入库（存 NAS 路径；存本机由客户端直下，不走服务端） ----
export type DownloadTaskStatus =
  | "pending"
  | "downloading"
  | "ingesting"
  | "done"
  | "failed";

export interface CreateDownloadTaskRequest {
  /**
   * "nas"=音频下载入库（落 nas_file 来源）；"mv"=MV 下载入库（二期，
   * 落 Source(kind="mv")，文件存 MUSIC_DIR/downloads 与同名音频同目录
   * 同 basename，复扫同名挂载口径一致）。存本机不走服务端。
   */
  target: Extract<DownloadTarget, "nas" | "mv">;
  /** 客户端插件解析出的地址与请求头，服务端据此下载刮削入库。 */
  url: string;
  /**
   * fix88 音频下载实际音质档（low/standard/high/super）：地址已由
   * 客户端按所选音质取链，服务端只记录展示（任务行明示实际
   * 音质），不据此再选链；旧客户端不传、旧服务端忽略。
   */
  quality?: "low" | "standard" | "high" | "super";
  headers?: Record<string, string>;
  title: string;
  artists: string[];
  album?: string;
  isrc?: string;
  coverUrl?: string;
  /**
   * MV 入库挂载目标 Recording（target="mv" 时用）：有则 MV 来源直接
   * 挂该首；无则按 ISRC → 同名音频 stem → 占位 Recording 口径归属
   * （与扫描挂载一致，音频后加时自愈迁移）。
   */
  recordingId?: string;
  /** 歌曲时长（ms）：服务端 ffprobe 探测 MV 时长后粗估 offsetMs 用。 */
  songDurationMs?: number;
  /** 插件声明的 MV 元数据（服务端 ffprobe 探测值优先，缺失用声明兜底）。 */
  mv?: {
    platformMvId?: string;
    pluginId?: string;
    durationMs?: number;
    quality?: MvQuality;
    hasAudioTrack?: boolean;
    offsetMs?: number;
    alignConfidence?: number;
  };
}

export interface DownloadTask {
  id: string;
  status: DownloadTaskStatus;
  /** "nas" 音频入库 / "mv" MV 入库（二期）。 */
  target: Extract<DownloadTarget, "nas" | "mv">;
  title: string;
  progress: number;
  /** fix88 音频实际音质档（客户端取链档位记录，旧任务为空）。 */
  quality?: string;
  /** 入库完成后匹配到的 Recording。 */
  recordingId?: string;
  /** 入库完成后落的 Source id（MV 任务即 kind="mv" 来源，可拼 streamUrl）。 */
  sourceId?: string;
  error?: string;
  createdAt: string;
  updatedAt: string;
}

// ---- 歌单 / 收藏 ----
export interface Playlist {
  id: string;
  name: string;
  ownerId: string;
  recordingIds: string[];
  createdAt: string;
  updatedAt: string;
}

export interface Favorite {
  recordingId: string;
  createdAt: string;
}

// ---- 电台 ----
export interface RadioStation {
  id: string;
  name: string;
  streamUrl: string;
  country?: string;
  language?: string;
  tags?: string[];
  faviconUrl?: string;
  /** 来源：radio-browser 目录 / 用户自定义导入。 */
  origin: "radio_browser" | "custom";
  isFavorite: boolean;
}

// ---- 电台定时录制（服务端拉流存文件，私人数据） ----
export type RadioRecordingStatus =
  | "scheduled"
  | "recording"
  | "done"
  | "failed"
  | "cancelled";

/** 录制文件格式（由流 content-type / URL 扩展名推断，未知回落 mp3）。 */
export type RadioRecordingFormat =
  | "mp3"
  | "aac"
  | "ogg"
  | "opus"
  | "flac"
  | "wav"
  | "m4a";

/**
 * 电台录制视图（GET /api/radio/recordings[/:id]，创建/停止响应同形，
 * 包络 { ok: true, recording }；列表 { ok: true, recordings }）。
 * 私人数据要求登录，普通用户只见自己的（他人 404），admin 见全部。
 * playbackUrl 为已录文件 Range 流（GET|HEAD）；scheduled/recording
 * 尚未可播返回 409，cancelled 或无文件 404，failed 但有部分文件可播。
 * 请求头永不回显（Authorization/Cookie 类敏感头服务端不存储）。
 */
export interface RadioRecording {
  id: string;
  ownerId: string;
  stationName?: string;
  /** 源电台流地址（创建时传入）。 */
  streamUrl: string;
  title?: string;
  status: RadioRecordingStatus;
  /** 计划开始时间（ISO；立即录制为创建时间）。 */
  startAt: string;
  startedAt?: string;
  endedAt?: string;
  /** 实际已录时长（秒，终态落定；录制中缺省）。 */
  durationSec?: number;
  plannedDurationSec: number;
  sizeBytes: number;
  format?: RadioRecordingFormat;
  contentType?: string;
  /** ICY StreamTitle 最近值（流带 icy-metaint 时捕获）。 */
  nowPlaying?: string;
  /** 失败原因 / 截断标注（超大小上限时 status=done 且 error 含 truncated）。 */
  error?: string;
  /** 已录文件播放地址（相对路径，Range 支持）。 */
  playbackUrl: string;
  createdAt: string;
  updatedAt: string;
}

/**
 * POST /api/radio/recordings 请求体（201 回 RadioRecording）。
 * streamUrl 必填 http/https；durationSec 必填整数 1..上限
 * （env RADIO_RECORDING_MAX_DURATION_SEC，缺省 21600=6h）；
 * startAt 可选 ISO（缺省/过去=立即录制，未来最多 7 天）；
 * headers 可选拉流请求头（≤16 条；Authorization/Cookie 类敏感头
 * 服务端直接剥离不存储、不发送，需要鉴权的流请用带 token 的 URL）。
 * 并发上限 env RADIO_RECORDING_MAX_CONCURRENT（缺省 4），立即录制
 * 超限 409；单文件上限 env RADIO_RECORDING_MAX_BYTES（缺省 512MB），
 * 超限停录为 done 并在 error 标注 truncated。HLS（.m3u8/EXT-X）
 * 不支持，录制转 failed 明示；PLS/M3U 播放列表一层解析取首个地址。
 * POST /api/radio/recordings/:id/stop：scheduled→cancelled，
 * recording→done 保留已录部分，终态幂等回当前视图。
 * DELETE /:id：recording 中 409（先停），其余删文件+行。
 */
export interface CreateRadioRecordingRequest {
  streamUrl: string;
  stationName?: string;
  title?: string;
  durationSec: number;
  startAt?: string;
  headers?: Record<string, string>;
}

// ---- 歌词 ----
/**
 * @deprecated 早期占位形状；结构化歌词请用 LyricsResponse /
 * PutLyricsRequest（GET/PUT /api/lyrics/:recordingId）。
 */
export interface LyricResponse {
  recordingId: string;
  lyric: LyricResult | null;
}

/**
 * GET /api/lyrics/:recordingId 响应（服务端包络 { ok: true, ...本类型 }）。
 * 无歌词时服务端返回 404（error.code = "not_found"），不用 null 占位；
 * 已清空歌词（PUT 空 lines）返回 lines: []，与 404 可区分。
 * 与 Subsonic getLyrics 的关系：本接口是结构化逐字歌词的事实来源
 * （按 recordingId 寻址、带字级时间轴）；Subsonic getLyrics 按
 * artist+title 寻址只回纯文本，一期返回空，后续可由本表 lines 的
 * text 拼接降级回填。
 */
export interface LyricsResponse {
  recordingId: string;
  lines: LyricLine[];
  /** 是否带字级时间戳（以 lines 内实际 words 为准）。 */
  wordTimed: boolean;
  updatedAt: string;
}

/**
 * PUT /api/lyrics/:recordingId 请求体（整表替换、幂等；空 lines 清空）。
 * 服务端校验：lines 为数组（≤2000 行），每行 startMs/endMs 非负且
 * endMs>=startMs、text 为字符串，words/translation 可选；未知字段剥离，
 * 行按 startMs 升序归一化。wordTimed 可省略（服务端按 words 推导）；
 * 显式传入时必须与实际一致，否则 400。
 * 响应同 LyricsResponse。写接口在服务端设置占位密码时需 Bearer token。
 */
export interface PutLyricsRequest {
  lines: LyricLine[];
  wordTimed?: boolean;
}

export type PutLyricsResponse = LyricsResponse;

// ---- 转码 ----
/**
 * 转码输出格式白名单（服务端 ffmpeg）：
 * mp3 = libmp3lame / audio/mpeg；aac = ADTS 裸流 / audio/aac
 * （不用 mp4 容器，pipe 流式不可 seek）；opus = Ogg Opus / audio/opus。
 */
export type TranscodeFormat = "mp3" | "aac" | "opus";

/**
 * GET /api/transcode/:sourceId?format=mp3&bitrate=128 查询参数。
 * format 缺省 mp3，bitrate（kbps 整数）缺省 128，合法范围 32–320；
 * 非法值服务端返回 400。只支持 kind='nas_file' 的 source（其余 422），
 * source 不存在/不可用/文件缺失 404，服务端缺 ffmpeg 501
 * （error.code = "ffmpeg_unavailable"），转码失败 502。
 * 成功响应为流式音频字节（无 Content-Length、不支持 Range，
 * 响应头 x-transcode-format / x-transcode-bitrate-kbps 回显实际参数）；
 * 需要 Range 的客户端用 /api/stream/:recordingId 原文件。
 * CPU 较重，服务端设置占位密码时需 Bearer token。
 */
export interface TranscodeQuery {
  format?: TranscodeFormat;
  /** 目标码率 kbps，整数 32–320。 */
  bitrate?: number;
}

export interface TranscodeRequest {
  sourceId: string;
  format?: TranscodeFormat;
  bitrateKbps?: number;
}
