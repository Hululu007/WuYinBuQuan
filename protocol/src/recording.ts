/**
 * 统一歌曲身份模型。
 * 同一首录音为一个 Recording 实体，挂多种 Source 来源；
 * 听歌 / MV / K 歌三模式同歌、同队列、同进度切换的地基。
 */

/** 来源类型：一期实现 nas_file / local_file / online，mv / accompaniment 预留枚举（二三期）。 */
export type SourceKind =
  | "nas_file"
  | "local_file"
  | "online"
  | "mv"
  | "accompaniment";

export type SourceAvailability = "available" | "unavailable" | "unknown";

/** 一首录音（统一歌曲身份）。 */
export interface Recording {
  id: string;
  title: string;
  /** 歌手，可多位。 */
  artists: string[];
  album?: string;
  /** 发行年份（标签提取/文件名解析），未知为 undefined。 */
  year?: number;
  /** 时长，毫秒；未知为 undefined。 */
  durationMs?: number;
  /** 国际标准录音代码，匹配第一优先键。 */
  isrc?: string;
  /** 音频指纹，匹配第二优先键。 */
  fingerprint?: string;
  coverUrl?: string;
  /** 歌词引用（Lyric.id）。 */
  lyricId?: string;
  createdAt: string;
  updatedAt: string;
}

/** Recording 的一个具体来源。 */
export interface Source {
  id: string;
  recordingId: string;
  kind: SourceKind;
  /**
   * 定位：文件类为路径；在线类为 `${pluginId}:${platformSongId}`；
   * MV / 伴奏类同理按插件或文件定位。
   */
  locator: string;
  /** 在线来源所属插件 id（kind=online/mv/accompaniment 且来自插件时）。 */
  pluginId?: string;
  /** 音质描述，如 "320k" / "flac" / "hires"。 */
  quality?: string;
  /** 容器/编码格式，如 "mp3" / "flac" / "m4a"。 */
  format?: string;
  /** 文件大小，字节。 */
  sizeBytes?: number;
  availability: SourceAvailability;
  createdAt: string;
  updatedAt: string;
}

/** Recording 连同其全部来源（聚合搜索归并、播放换源用）。 */
export interface RecordingWithSources {
  recording: Recording;
  sources: Source[];
}

/** 归并匹配的置信度分级：低于阈值进人工确认队列，不自动合并。 */
export type MatchConfidence = "exact" | "high" | "low";

/** 匹配键：ISRC 精确 → 指纹 → 时长±2s + 歌名/歌手归一化模糊。 */
export interface MatchKeys {
  isrc?: string;
  fingerprint?: string;
  normalizedTitle: string;
  normalizedArtists: string[];
  durationMs?: number;
}
