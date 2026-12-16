/**
 * ffprobe 可选接入（二期 MV）：探测本地 MV 文件的时长/分辨率/音视频轨，
 * 喂 MV 来源元数据与 offset 粗估（protocol estimateOffsetMs 同语义）。
 *
 * 可选口径（与 metadata.ts 的 music-metadata 一致）：
 * - ffprobe 缺失（ENOENT）/超时/非零退出/输出不可解析一律回落 null，
 *   调用方用插件声明或时长差粗估，不阻断下载入库与扫描。
 * - 路径：FFPROBE_PATH 环境变量优先，缺省 "ffprobe"（PATH 查找）；
 *   Docker 镜像已装 ffmpeg（含 ffprobe），NAS 裸机部署需自装。
 * - 只探测服务端本地文件（MV 下载入库落盘后、扫描 enrich 时），
 *   不探测在线 URL（插件候选时长由插件声明）。
 * - 参数数组 spawn 无 shell，文件路径不经 shell 解释。
 */
import { execFile } from "node:child_process";

export type MvQuality = "360p" | "480p" | "720p" | "1080p" | "4k";

export interface MediaProbe {
  /** 容器时长（format.duration 优先，缺失取流时长最大值）。 */
  durationMs?: number;
  width?: number;
  height?: number;
  videoCodec?: string;
  audioCodec?: string;
  /** 是否含音轨（无音轨 MV 音轨接管不可用）。 */
  hasAudioTrack: boolean;
  /** 由高度推导的清晰度档位（与 protocol MvQuality 同口径）。 */
  quality?: MvQuality;
}

/** 高度 -> 清晰度档位：>=2160 4k / >=1080 1080p / >=720 720p / >=480 480p / 其余 360p。 */
export function qualityFromHeight(height: number | undefined): MvQuality | undefined {
  if (!height || !Number.isFinite(height) || height <= 0) return undefined;
  if (height >= 2160) return "4k";
  if (height >= 1080) return "1080p";
  if (height >= 720) return "720p";
  if (height >= 480) return "480p";
  return "360p";
}

function numOrUndefined(value: unknown): number | undefined {
  const n = typeof value === "string" ? Number(value) : value;
  return typeof n === "number" && Number.isFinite(n) && n > 0 ? n : undefined;
}

function strOrUndefined(value: unknown): string | undefined {
  return typeof value === "string" && value.trim() ? value.trim() : undefined;
}

/**
 * 解析 ffprobe -show_format -show_streams -of json 输出（纯函数，可单测）。
 * 无视频流视为非 MV 返回 null；时长/分辨率缺失时对应字段省略，
 * hasAudioTrack 恒有值（有无 audio 流）。
 */
export function parseFfprobeJson(text: string): MediaProbe | null {
  let parsed: unknown;
  try {
    parsed = JSON.parse(text);
  } catch {
    return null;
  }
  if (typeof parsed !== "object" || parsed === null) return null;
  const root = parsed as Record<string, unknown>;
  const streams = Array.isArray(root.streams) ? root.streams : [];
  let video: Record<string, unknown> | null = null;
  let audio: Record<string, unknown> | null = null;
  let streamDurationMs: number | undefined;
  for (const raw of streams) {
    if (typeof raw !== "object" || raw === null) continue;
    const stream = raw as Record<string, unknown>;
    const dur = numOrUndefined(stream.duration);
    if (dur != null) {
      const ms = Math.round(dur * 1000);
      if (streamDurationMs == null || ms > streamDurationMs) streamDurationMs = ms;
    }
    if (stream.codec_type === "video" && video == null) {
      // attached_pic（封面图流）不算视频轨，跳过继续找真视频流
      const disposition = stream.disposition;
      const attachedPic =
        typeof disposition === "object" && disposition !== null &&
        (disposition as Record<string, unknown>).attached_pic === 1;
      if (!attachedPic) video = stream;
    } else if (stream.codec_type === "audio" && audio == null) {
      audio = stream;
    }
  }
  if (video == null) return null;
  const format =
    typeof root.format === "object" && root.format !== null
      ? (root.format as Record<string, unknown>)
      : {};
  const formatDuration = numOrUndefined(format.duration);
  const durationMs =
    formatDuration != null ? Math.round(formatDuration * 1000) : streamDurationMs;
  const width = numOrUndefined(video.width);
  const height = numOrUndefined(video.height);
  const probe: MediaProbe = { hasAudioTrack: audio != null };
  if (durationMs != null) probe.durationMs = durationMs;
  if (width != null) probe.width = Math.round(width);
  if (height != null) probe.height = Math.round(height);
  const videoCodec = strOrUndefined(video.codec_name);
  if (videoCodec) probe.videoCodec = videoCodec;
  const audioCodec = audio ? strOrUndefined(audio.codec_name) : undefined;
  if (audioCodec) probe.audioCodec = audioCodec;
  const quality = qualityFromHeight(probe.height);
  if (quality) probe.quality = quality;
  return probe;
}

/** ffprobe 参数组装（纯函数）。 */
export function ffprobeArgs(filePath: string): string[] {
  return [
    "-v", "error",
    "-show_format",
    "-show_streams",
    "-of", "json",
    filePath,
  ];
}

export interface ProbeOptions {
  /** 缺省读 FFPROBE_PATH 环境变量，再缺省 "ffprobe"。 */
  ffprobeBin?: string;
  timeoutMs?: number;
}

/**
 * 探测本地文件；任何失败（缺失/超时/非零退出/解析失败/无视频流）
 * 回落 null，不抛错。超时默认 10s 并杀进程。
 */
export function probeMediaFile(
  filePath: string,
  options: ProbeOptions = {},
): Promise<MediaProbe | null> {
  const bin = options.ffprobeBin ?? process.env.FFPROBE_PATH ?? "ffprobe";
  const timeoutMs = options.timeoutMs ?? 10_000;
  return new Promise((resolvePromise) => {
    execFile(
      bin,
      ffprobeArgs(filePath),
      { timeout: timeoutMs, maxBuffer: 4 * 1024 * 1024, windowsHide: true },
      (err: Error | null, stdout: string | Buffer) => {
        if (err) {
          resolvePromise(null);
          return;
        }
        resolvePromise(parseFfprobeJson(String(stdout ?? "")));
      },
    );
  });
}

/**
 * offset 粗估（与 protocol/src/mv.ts estimateOffsetMs 同语义，服务端镜像）：
 * MV 更长多为片头，差值记为正偏移；差过大视为不同版本返回 null。
 */
export function estimateOffsetMs(
  songDurationMs: number | undefined | null,
  mvDurationMs: number | undefined | null,
  maxDiffMs = 30_000,
): number | null {
  if (!songDurationMs || !mvDurationMs) return null;
  const diff = mvDurationMs - songDurationMs;
  if (Math.abs(diff) > maxDiffMs) return null;
  return diff;
}
