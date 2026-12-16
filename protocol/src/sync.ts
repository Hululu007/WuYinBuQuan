/**
 * 同步合并模型：客户端独立模式本地数据 ↔ 服务端。
 * 本地库与服务端同构；连接服务端后按 Recording 匹配键合并，
 * 冲突以最近修改为准，歌单取并集；服务端不可达自动降级独立模式。
 */
import type { Favorite, Playlist } from "./api.js";
import type { Recording, Source } from "./recording.js";

/** 可同步实体的通用信封：带版本与修改时间，删除用墓碑标记。 */
export interface SyncEnvelope<T> {
  entity: T;
  /** 单调递增版本号（每实体）。 */
  version: number;
  updatedAt: string;
  deleted?: boolean;
}

/** 一次播放历史（跨端同步；recordingId 引用统一歌曲身份）。 */
export interface PlayHistoryEntry {
  id: string;
  recordingId: string;
  /** 开始播放时间，ISO 8601。 */
  playedAt: string;
  /** 播放到的位置，毫秒；未知为 undefined。 */
  positionMs?: number;
  /** 本次实际播放时长，毫秒；未知为 undefined。 */
  durationMs?: number;
}

export interface SyncPushRequest {
  recordings: Array<SyncEnvelope<Recording>>;
  sources: Array<SyncEnvelope<Source>>;
  playlists: Array<SyncEnvelope<Playlist>>;
  favorites: Array<SyncEnvelope<Favorite>>;
  /** 播放历史（可选，向后兼容旧客户端不传）。 */
  history?: Array<SyncEnvelope<PlayHistoryEntry>>;
  /** 客户端上次同步到的服务端游标。 */
  cursor?: string;
}

export interface SyncPullResponse {
  recordings: Array<SyncEnvelope<Recording>>;
  sources: Array<SyncEnvelope<Source>>;
  playlists: Array<SyncEnvelope<Playlist>>;
  favorites: Array<SyncEnvelope<Favorite>>;
  /** 播放历史（可选，向后兼容旧客户端忽略）。 */
  history?: Array<SyncEnvelope<PlayHistoryEntry>>;
  /** 本次同步后的新游标。 */
  cursor: string;
  /** 低置信匹配、需人工确认的条目数（Web 后台处理）。 */
  pendingMatches: number;
}

/** 合并策略声明（实现须遵守，类型层固定语义）。 */
export interface MergePolicy {
  /** Recording 按 ISRC → 指纹 → 模糊键匹配合并。 */
  recordingMatch: "isrc_then_fingerprint_then_fuzzy";
  /** 字段冲突以最近修改为准。 */
  conflict: "last_write_wins";
  /** 歌单成员取并集。 */
  playlistMembers: "union";
}
