/**
 * 结构化逐字歌词接口（类型见 protocol/src/api.ts 的
 * LyricsResponse / PutLyricsRequest，行结构见 protocol LyricLine）：
 *   GET /api/lyrics/:recordingId  查 lyrics 表 lines_json，无歌词 404
 *   PUT /api/lyrics/:recordingId  校验后 upsert 写入（幂等，整表替换）
 *
 * 与 Subsonic getLyrics 的关系：
 * - 本接口是结构化歌词的事实来源：按 recordingId 精确寻址，带行/字级
 *   时间轴与双语译文，供自有客户端逐字扫光与卡拉OK使用。
 * - Subsonic getLyrics 按 artist+title 模糊寻址、只回纯文本 value，
 *   表达不了逐字时间轴；一期仍返回空 value（index.ts 未改）。后续可让它
 *   在 artist/title 命中 Recording 时把本表 lines 的 text 以 \n 拼接回填，
 *   作为第三方 Subsonic 客户端的降级视图（plainLyricsFor 已实现，index 接线）。
 *
 * 存储：一首 Recording 一行，id 为 hashId('lyr_', recordingId) 确定性生成，
 * PUT upsert 同一行并回填 recordings.lyric_id；GET 优先取该确定性行，
 * 无则取该 recording 最新 updated_at 的任意行（兼容将来刮削/插件写入的
 * 非确定性 id 行）。lyrics 表无 sync 列，歌词一期不进同步实体集。
 */
import { createHash } from "node:crypto";
import type { IncomingMessage, ServerResponse } from "node:http";
import type { DatabaseSync } from "node:sqlite";

export interface LyricWord {
  text: string;
  startMs: number;
  endMs: number;
}

export interface LyricLine {
  startMs: number;
  endMs: number;
  text: string;
  words?: LyricWord[];
  translation?: string;
}

export interface NormalizedLyrics {
  lines: LyricLine[];
  wordTimed: boolean;
}

export type LyricsValidationResult =
  | { ok: true; lyrics: NormalizedLyrics }
  | { ok: false; message: string };

const MAX_LINES = 2000;
const MAX_WORDS_PER_LINE = 200;
const MAX_TEXT_LENGTH = 1000;
const MAX_WORD_TEXT_LENGTH = 100;

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

/** 时间戳：有限非负数，归一化为整数毫秒；非法返回 null。 */
function normMs(value: unknown): number | null {
  if (typeof value !== "number" || !Number.isFinite(value) || value < 0) return null;
  return Math.round(value);
}

/**
 * 校验并归一化 PUT 请求体（纯函数，可单测）：
 * - body 必须是对象，lines 必须是数组（空数组合法，表示清空歌词）；
 * - 每行 startMs/endMs 非负、endMs>=startMs，text 为字符串（可空，间奏行）；
 * - words 可选，字级 startMs/endMs 同规则，text 非空字符串；
 * - translation 可选字符串；未知字段一律剥离，只存协议字段；
 * - 行按 startMs 升序归一化（不拒绝乱序输入）；
 * - wordTimed 以实际数据为准（任一行带非空 words 即 true）；客户端显式
 *   传入的 wordTimed 与实际不一致时拒绝，暴露客户端 bug 而非静默改写。
 */
export function validateLyricsPayload(body: unknown): LyricsValidationResult {
  if (!isRecord(body)) return { ok: false, message: "body must be an object" };
  if (!Array.isArray(body.lines)) return { ok: false, message: "lines must be an array" };
  if (body.lines.length > MAX_LINES) {
    return { ok: false, message: `lines must have at most ${MAX_LINES} entries` };
  }
  if (body.wordTimed !== undefined && typeof body.wordTimed !== "boolean") {
    return { ok: false, message: "wordTimed must be a boolean" };
  }

  const lines: LyricLine[] = [];
  for (let i = 0; i < body.lines.length; i++) {
    const raw: unknown = body.lines[i];
    if (!isRecord(raw)) return { ok: false, message: `lines[${i}] must be an object` };
    const startMs = normMs(raw.startMs);
    const endMs = normMs(raw.endMs);
    if (startMs === null || endMs === null) {
      return { ok: false, message: `lines[${i}].startMs/endMs must be non-negative numbers` };
    }
    if (endMs < startMs) {
      return { ok: false, message: `lines[${i}].endMs must be >= startMs` };
    }
    if (typeof raw.text !== "string" || raw.text.length > MAX_TEXT_LENGTH) {
      return { ok: false, message: `lines[${i}].text must be a string (<=${MAX_TEXT_LENGTH} chars)` };
    }
    const line: LyricLine = { startMs, endMs, text: raw.text };

    if (raw.translation !== undefined) {
      if (typeof raw.translation !== "string" || raw.translation.length > MAX_TEXT_LENGTH) {
        return {
          ok: false,
          message: `lines[${i}].translation must be a string (<=${MAX_TEXT_LENGTH} chars)`,
        };
      }
      line.translation = raw.translation;
    }

    if (raw.words !== undefined) {
      if (!Array.isArray(raw.words) || raw.words.length > MAX_WORDS_PER_LINE) {
        return {
          ok: false,
          message: `lines[${i}].words must be an array (<=${MAX_WORDS_PER_LINE} entries)`,
        };
      }
      const words: LyricWord[] = [];
      for (let j = 0; j < raw.words.length; j++) {
        const rawWord: unknown = raw.words[j];
        if (!isRecord(rawWord)) {
          return { ok: false, message: `lines[${i}].words[${j}] must be an object` };
        }
        const wStart = normMs(rawWord.startMs);
        const wEnd = normMs(rawWord.endMs);
        if (wStart === null || wEnd === null || wEnd < wStart) {
          return {
            ok: false,
            message: `lines[${i}].words[${j}] startMs/endMs must be non-negative with endMs >= startMs`,
          };
        }
        if (
          typeof rawWord.text !== "string" ||
          rawWord.text.length === 0 ||
          rawWord.text.length > MAX_WORD_TEXT_LENGTH
        ) {
          return {
            ok: false,
            message: `lines[${i}].words[${j}].text must be a non-empty string (<=${MAX_WORD_TEXT_LENGTH} chars)`,
          };
        }
        words.push({ text: rawWord.text, startMs: wStart, endMs: wEnd });
      }
      if (words.length > 0) line.words = words;
    }

    lines.push(line);
  }

  lines.sort((a, b) => a.startMs - b.startMs || a.endMs - b.endMs);
  const wordTimed = lines.some((line) => line.words !== undefined && line.words.length > 0);
  if (body.wordTimed !== undefined && body.wordTimed !== wordTimed) {
    return {
      ok: false,
      message: `wordTimed=${String(body.wordTimed)} does not match lines (wordTimed=${wordTimed})`,
    };
  }
  return { ok: true, lyrics: { lines, wordTimed } };
}

/**
 * fix50 入库写歌词（下载入库/判重回填共用）：校验后 upsert 并回填
 * recordings.lyric_id；空/非法歌词返回 false 不抛错，不阻断下载入库。
 */
export function storeLyrics(
  db: DatabaseSync,
  recordingId: string,
  payload: unknown,
): boolean {
  const validated = validateLyricsPayload(payload);
  if (!validated.ok || validated.lyrics.lines.length === 0) return false;
  const { lines, wordTimed } = validated.lyrics;
  const id = lyricIdFor(recordingId);
  const ts = new Date().toISOString();
  db.prepare(
    `INSERT INTO lyrics (id, recording_id, lines_json, word_timed, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?)
     ON CONFLICT(id) DO UPDATE SET
       recording_id = excluded.recording_id,
       lines_json = excluded.lines_json,
       word_timed = excluded.word_timed,
       updated_at = excluded.updated_at`,
  ).run(id, recordingId, JSON.stringify(lines), wordTimed ? 1 : 0, ts, ts);
  db.prepare("UPDATE recordings SET lyric_id = ? WHERE id = ?")
    .run(id, recordingId);
  return true;
}

/** 确定性歌词行 id，与 index.ts hashId 同格式（前缀 + sha256 前 24 位）。 */
export function lyricIdFor(recordingId: string): string {
  return "lyr_" + createHash("sha256").update(recordingId).digest("hex").slice(0, 24);
}

export interface LyricsContext {
  db: DatabaseSync;
  sendJson: (res: ServerResponse, status: number, body: unknown) => void;
  /** 返回用户 id；需要认证且未通过时已发送 401 并返回 null。缺省不校验。 */
  requireAuth?: (req: IncomingMessage, res: ServerResponse) => string | null;
  readJsonBody: (req: IncomingMessage, limitBytes: number) => Promise<unknown>;
}

type Row = Record<string, unknown>;

function recordingExists(db: DatabaseSync, recordingId: string): boolean {
  const row = db
    .prepare("SELECT id FROM recordings WHERE id = ? AND deleted = 0")
    .get(recordingId) as Row | undefined;
  return row !== undefined;
}

/** GET /api/lyrics/:recordingId。读接口与 library/stream 一致不要求认证。 */
export function handleGetLyrics(
  _req: IncomingMessage,
  res: ServerResponse,
  ctx: LyricsContext,
  recordingId: string,
): void {
  if (!recordingExists(ctx.db, recordingId)) {
    ctx.sendJson(res, 404, {
      ok: false,
      error: { code: "not_found", message: "recording not found" },
    });
    return;
  }
  const row = (ctx.db
    .prepare("SELECT * FROM lyrics WHERE id = ? AND recording_id = ?")
    .get(lyricIdFor(recordingId), recordingId) ??
    ctx.db
      .prepare(
        "SELECT * FROM lyrics WHERE recording_id = ? ORDER BY updated_at DESC, id DESC LIMIT 1",
      )
      .get(recordingId)) as Row | undefined;
  if (!row) {
    ctx.sendJson(res, 404, {
      ok: false,
      error: { code: "not_found", message: "lyrics not found" },
    });
    return;
  }

  let parsed: unknown;
  try {
    parsed = JSON.parse(String(row.lines_json ?? "[]")) as unknown;
  } catch {
    ctx.sendJson(res, 500, {
      ok: false,
      error: { code: "lyrics_corrupt", message: "stored lines_json is not valid JSON" },
    });
    return;
  }
  // 存量数据也过同一校验/归一化，坏数据明确 500 而非把脏结构透传给客户端
  const validated = validateLyricsPayload({ lines: parsed });
  if (!validated.ok) {
    ctx.sendJson(res, 500, {
      ok: false,
      error: { code: "lyrics_corrupt", message: `stored lyrics invalid: ${validated.message}` },
    });
    return;
  }

  ctx.sendJson(res, 200, {
    ok: true,
    recordingId,
    lines: validated.lyrics.lines,
    // 以行内实际 words 为准，word_timed 列仅作索引/筛选冗余
    wordTimed: validated.lyrics.wordTimed,
    updatedAt: String(row.updated_at),
  });
}

/**
 * PUT /api/lyrics/:recordingId。写接口与 downloads 一致走 requireAuth
 * （设置占位密码时需 Bearer token）。整表替换、幂等；空 lines 清空歌词
 * （行保留，GET 返回空数组，与「无歌词 404」可区分）。
 */
export async function handlePutLyrics(
  req: IncomingMessage,
  res: ServerResponse,
  ctx: LyricsContext,
  recordingId: string,
): Promise<void> {
  if (ctx.requireAuth && !ctx.requireAuth(req, res)) return;
  if (!recordingExists(ctx.db, recordingId)) {
    req.resume();
    ctx.sendJson(res, 404, {
      ok: false,
      error: { code: "not_found", message: "recording not found" },
    });
    return;
  }

  const body = await ctx.readJsonBody(req, 2 * 1024 * 1024);
  const validated = validateLyricsPayload(body);
  if (!validated.ok) {
    ctx.sendJson(res, 400, {
      ok: false,
      error: { code: "bad_request", message: validated.message },
    });
    return;
  }

  const { lines, wordTimed } = validated.lyrics;
  const id = lyricIdFor(recordingId);
  const ts = new Date().toISOString();
  ctx.db
    .prepare(
      `INSERT INTO lyrics (id, recording_id, lines_json, word_timed, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?)
       ON CONFLICT(id) DO UPDATE SET
         recording_id = excluded.recording_id,
         lines_json = excluded.lines_json,
         word_timed = excluded.word_timed,
         updated_at = excluded.updated_at`,
    )
    .run(id, recordingId, JSON.stringify(lines), wordTimed ? 1 : 0, ts, ts);
  ctx.db
    .prepare("UPDATE recordings SET lyric_id = ? WHERE id = ?")
    .run(id, recordingId);

  ctx.sendJson(res, 200, { ok: true, recordingId, lines, wordTimed, updatedAt: ts });
}

/**
 * Subsonic getLyrics 降级视图：按 title 精确 + artist 包含匹配 Recording，
 * 命中后把结构化 lines 的 text 以 \n 拼接为纯文本（跳过空行/间奏行；
 * 译文不拼，Subsonic value 无双语结构）。未命中返回空串（Subsonic 惯例
 * 不报错）。匹配大小写不敏感、去首尾空白；多命中取歌词更新最新者。
 */
export function plainLyricsFor(db: DatabaseSync, artist: string, title: string): string {
  const t = title.trim().toLowerCase();
  if (!t) return "";
  const a = artist.trim().toLowerCase();
  const rows = db.prepare(
    `SELECT r.artists_json AS artists_json, l.lines_json AS lines_json
     FROM recordings r JOIN lyrics l ON l.recording_id = r.id
     WHERE r.deleted = 0 AND lower(trim(r.title)) = ?
     ORDER BY l.updated_at DESC`,
  ).all(t) as Array<Record<string, unknown>>;
  for (const row of rows) {
    let artists: string[] = [];
    try {
      const parsed = JSON.parse(String(row.artists_json ?? "[]")) as unknown;
      if (Array.isArray(parsed)) artists = parsed.map(String);
    } catch { /* artists_json 损坏按无歌手处理 */ }
    if (a && artists.length > 0 &&
        !artists.some((x) => x.trim().toLowerCase() === a)) continue;
    try {
      const lines = JSON.parse(String(row.lines_json ?? "[]")) as unknown;
      if (!Array.isArray(lines)) continue;
      const text = lines
        .map((l) => (l && typeof l === "object" ? String((l as Record<string, unknown>).text ?? "") : ""))
        .map((x) => x.trim())
        .filter((x) => x.length > 0)
        .join("\n");
      if (text) return text;
    } catch { /* lines_json 损坏跳过该行 */ }
  }
  return "";
}
