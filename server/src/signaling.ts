/**
 * 三期 K 歌手机无线麦 WebRTC 信令（逻辑层，路由与账号鉴权接线在
 * index.ts，模式同 plugins.ts / users.ts：纯逻辑 + ctx 注入）。
 * 场景见 docs/wireless-mic.md：电视建房显示二维码（含局域网地址 +
 * 会话令牌），手机扫码加入，同一连接兼作麦克风与点歌遥控；
 * SDP offer/answer 与 ICE candidate 经本接口在局域网内交换，
 * 音频本体走 WebRTC（Opus 48kHz），不经服务端。
 *
 * 内存态、不落库：房间是临时会话（默认 TTL 2 小时），服务端重启即
 * 全部失效，电视重新建房扫码即可；不写 SQLite，避免临时令牌与
 * SDP 进持久层。过期房间保留 10 分钟墓碑以便返回 410（而非与
 * 不存在混同的 404），之后懒清理（建房/访问时扫）。
 *
 * 令牌语义（三种，互不通用）：
 * - joinToken：进二维码（joinPath），手机以 mic/remote 角色加入用；
 * - hostToken：只回给建房的电视、不进二维码，host 角色加入与
 *   关房用——扫码客人拿不到，无法冒充电视抢 host 位；
 * - memberToken：加入后按成员发放，信令收发/心跳/查房用，
 *   客人无需服务端账号（账号鉴权只管建房，见 index.ts）。
 * 查房响应不回任何令牌明文。
 *
 * 传输选普通轮询 + since 游标，不用 WebSocket：服务端零运行时
 * 依赖约束下 WS 需自研帧协议/心跳/背压，而信令量极小（建连时
 * 一次 offer/answer + 若干 ICE，之后仅点歌消息），手机 250–500ms
 * 轮询对建连延迟无感；轮询本身兼作心跳。真机若证明显著拖慢
 * 建连，再评估长轮询/WS（接口 seq 语义可平移）。
 *
 * 投递语义：每条信令带房间内单调递增 seq，入收件人信箱
 * （定向 to=memberId / to="host" / 广播 to="*"，广播不回发
 * 发送者本人）。to="host" 而 host 尚未加入时先进待投信箱，
 * host 加入后合并——手机可先发 offer，电视随后加入照样收到；
 * 广播只投当时在房成员，迟到者不补（host 应在新成员加入后
 * 重播点歌队列状态，queue 类型 payload 建议带全量状态）。
 * 轮询不删信（since 游标即 ack，客户端自行推进），每成员信箱
 * 保留上限 200 条、超限丢最旧，响应 truncated=true 提示有丢失
 * （信令场景应重新协商而非补收）。成员 30 秒无活动标离线
 * （查询时判定），5 分钟无活动懒清理（memberToken 随之失效，
 * 重新扫码加入）；信令收发与轮询都刷新活动时间，心跳接口供
 * 只点歌不轮询的 remote 保活。
 *
 * 容量定值：mic 角色上限 8 路（多路混音/打分上限）、成员总数
 * 上限 16、host 仅 1 个；payload 上限 64KB（SDP/ICE 远小于此）。
 */
import { randomBytes, timingSafeEqual } from "node:crypto";

/** 房间默认 TTL：2 小时（一场 K 歌量级；env KARAOKE_ROOM_TTL_MS 可调）。 */
export const KARAOKE_ROOM_TTL_MS = 2 * 60 * 60 * 1000;
/** mic 角色上限（路数）。 */
export const KARAOKE_MAX_MIC_MEMBERS = 8;
/** 成员总数上限（host + mic + remote）。 */
export const KARAOKE_MAX_MEMBERS = 16;
/** 每成员信箱保留上限，超限丢最旧。 */
export const KARAOKE_MAX_SIGNALS_PER_MEMBER = 200;
/** 单条信令 payload 序列化上限（字节）。 */
export const KARAOKE_MAX_PAYLOAD_BYTES = 64 * 1024;
/** 成员无活动超过此值标离线（查询时判定）。 */
export const KARAOKE_MEMBER_ONLINE_MS = 30 * 1000;
/** 成员无活动超过此值懒清理（memberToken 失效）。 */
export const KARAOKE_MEMBER_PRUNE_MS = 5 * 60 * 1000;
/** 建议心跳/轮询保活间隔（响应回给客户端参考）。 */
export const KARAOKE_HEARTBEAT_INTERVAL_MS = 10 * 1000;
/** 过期房间墓碑保留（期内访问 410，期后清理为 404）。 */
const EXPIRED_ROOM_RETENTION_MS = 10 * 60 * 1000;

export type KaraokeRole = "mic" | "remote" | "host";
export type KaraokeSignalType = "offer" | "answer" | "ice" | "bye" | "queue";

export const KARAOKE_ROLES: readonly KaraokeRole[] = ["mic", "remote", "host"];
export const KARAOKE_SIGNAL_TYPES: readonly KaraokeSignalType[] = [
  "offer",
  "answer",
  "ice",
  "bye",
  "queue",
];

export interface KaraokeMemberView {
  memberId: string;
  nickname: string;
  role: KaraokeRole;
  joinedAt: string;
  lastSeenAt: string;
  online: boolean;
}

export interface KaraokeRoomView {
  roomId: string;
  hostName?: string;
  status: "open";
  createdAt: string;
  expiresAt: string;
  memberCount: number;
  onlineCount: number;
  /** 累计接受的信令条数（= 当前最大 seq）。 */
  signalCount: number;
  /** 各信箱现保留条数之和（含 host 待投）。 */
  retainedSignalCount: number;
  members: KaraokeMemberView[];
}

export interface KaraokeSignalView {
  seq: number;
  from: string;
  fromNickname: string;
  fromRole: KaraokeRole;
  /** memberId / "host" / "*"（广播），原样回显发送时寻址。 */
  to: string;
  type: KaraokeSignalType;
  payload: unknown;
  createdAt: string;
}

interface Member {
  memberId: string;
  memberToken: string;
  nickname: string;
  role: KaraokeRole;
  joinedAtMs: number;
  lastSeenMs: number;
  inbox: KaraokeSignalView[];
  /** 因信箱上限被丢弃的最大 seq（轮询 truncated 判定）。 */
  droppedUpToSeq: number;
}

interface Room {
  roomId: string;
  joinToken: string;
  hostToken: string;
  hostName?: string;
  createdAtMs: number;
  expiresAtMs: number;
  members: Map<string, Member>;
  /** host 未加入时 to="host" 的待投信箱。 */
  pendingHostInbox: KaraokeSignalView[];
  pendingHostDroppedUpToSeq: number;
  lastSeq: number;
}

export interface SignalingStoreOptions {
  /** 房间 TTL，缺省 KARAOKE_ROOM_TTL_MS，钳制 [1, 24h]。 */
  ttlMs?: number;
  /** 时钟注入（验证脚本假时钟用），缺省 Date.now。 */
  now?: () => number;
  maxMicMembers?: number;
  maxMembers?: number;
  maxSignalsPerMember?: number;
  memberOnlineMs?: number;
  memberPruneMs?: number;
}

export interface SignalingStore {
  rooms: Map<string, Room>;
  ttlMs: number;
  now: () => number;
  maxMicMembers: number;
  maxMembers: number;
  maxSignalsPerMember: number;
  memberOnlineMs: number;
  memberPruneMs: number;
}

export function createSignalingStore(
  options: SignalingStoreOptions = {},
): SignalingStore {
  const ttl = options.ttlMs;
  return {
    rooms: new Map(),
    ttlMs:
      typeof ttl === "number" && Number.isFinite(ttl) && ttl > 0
        ? Math.min(24 * 60 * 60 * 1000, Math.max(1, Math.floor(ttl)))
        : KARAOKE_ROOM_TTL_MS,
    now: options.now ?? Date.now,
    maxMicMembers: options.maxMicMembers ?? KARAOKE_MAX_MIC_MEMBERS,
    maxMembers: options.maxMembers ?? KARAOKE_MAX_MEMBERS,
    maxSignalsPerMember:
      options.maxSignalsPerMember ?? KARAOKE_MAX_SIGNALS_PER_MEMBER,
    memberOnlineMs: options.memberOnlineMs ?? KARAOKE_MEMBER_ONLINE_MS,
    memberPruneMs: options.memberPruneMs ?? KARAOKE_MEMBER_PRUNE_MS,
  };
}

type SignalingError = { ok: false; status: number; code: string; message: string };
export type CreateRoomResult =
  | {
      ok: true;
      room: KaraokeRoomView;
      joinToken: string;
      hostToken: string;
      /** 相对路径，电视拼上局域网 origin（http://<lan-ip>:<port>）生成二维码。 */
      joinPath: string;
      /** 同 joinPath（相对路径别名，客户端拼 origin 后即完整 URL）。 */
      joinUrl: string;
    }
  | SignalingError;
export type RoomResult = { ok: true; room: KaraokeRoomView } | SignalingError;
export type CloseRoomResult = { ok: true; closed: string } | SignalingError;
export type JoinRoomResult =
  | {
      ok: true;
      member: KaraokeMemberView;
      memberToken: string;
      room: KaraokeRoomView;
    }
  | SignalingError;
export type PostSignalResult =
  | {
      ok: true;
      signal: { seq: number; to: string; type: KaraokeSignalType; createdAt: string };
      /** 实际入信箱数（host 待投计 1；广播为其余成员数）。 */
      deliveredTo: number;
    }
  | SignalingError;
export type PollSignalsResult =
  | {
      ok: true;
      signals: KaraokeSignalView[];
      /** 下次轮询 since 传此值（已推进到房间当前最大 seq）。 */
      nextSince: number;
      /** since 之后有信令因信箱上限被丢弃，客户端应重新协商。 */
      truncated: boolean;
      roomExpiresAt: string;
    }
  | SignalingError;
export type HeartbeatResult =
  | {
      ok: true;
      member: KaraokeMemberView;
      roomExpiresAt: string;
      heartbeatIntervalMs: number;
      memberOnlineMs: number;
    }
  | SignalingError;
export type MemberAuthResult =
  | { ok: true; member: KaraokeMemberView }
  | SignalingError;

function fail(status: number, code: string, message: string): SignalingError {
  return { ok: false, status, code, message };
}
function badRequest(message: string): SignalingError {
  return fail(400, "bad_request", message);
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function randomId(prefix: string): string {
  return prefix + randomBytes(9).toString("base64url");
}
function randomToken(): string {
  return randomBytes(24).toString("base64url");
}

function tokenEquals(expected: string, given: unknown): boolean {
  if (typeof given !== "string") return false;
  const a = Buffer.from(expected);
  const b = Buffer.from(given);
  return a.length === b.length && timingSafeEqual(a, b);
}

/** 可选文本字段：省略/null/空串 → undefined；类型错或超长 → 错误消息。 */
function optionalText(
  value: unknown,
  field: string,
  maxLength: number,
): { ok: true; value?: string } | { ok: false; message: string } {
  if (value === undefined || value === null) return { ok: true };
  if (typeof value !== "string") return { ok: false, message: `${field} must be a string` };
  const trimmed = value.trim();
  if (trimmed.length > maxLength) {
    return { ok: false, message: `${field} must be at most ${maxLength} chars` };
  }
  return trimmed ? { ok: true, value: trimmed } : { ok: true };
}

/** 必填令牌字段形状校验（内容比对在各接口内做，形状错 400、内容错 401）。 */
function requiredToken(
  value: unknown,
  field: string,
): { ok: true; value: string } | { ok: false; message: string } {
  if (typeof value !== "string" || !value || value.length > 128) {
    return { ok: false, message: `${field} must be a non-empty string` };
  }
  return { ok: true, value };
}

function iso(ms: number): string {
  return new Date(ms).toISOString();
}

/** 懒清理：过期墓碑超保留期删房；房内久未活动成员移除。 */
function sweepStore(store: SignalingStore, nowMs: number): void {
  for (const [roomId, room] of store.rooms) {
    if (nowMs > room.expiresAtMs + EXPIRED_ROOM_RETENTION_MS) {
      store.rooms.delete(roomId);
    }
  }
}

function pruneMembers(store: SignalingStore, room: Room, nowMs: number): void {
  for (const [memberId, member] of room.members) {
    if (nowMs - member.lastSeenMs > store.memberPruneMs) {
      room.members.delete(memberId);
    }
  }
}

type RoomLookup = { ok: true; room: Room } | SignalingError;

/** 查房：不存在 404、已过期（墓碑期内）410；allowExpired 时过期房也返回（关房清理用）。 */
function lookupRoom(
  store: SignalingStore,
  roomId: string,
  nowMs: number,
  allowExpired = false,
): RoomLookup {
  sweepStore(store, nowMs);
  const room = store.rooms.get(roomId);
  if (!room) return fail(404, "not_found", "karaoke room not found");
  if (!allowExpired && nowMs >= room.expiresAtMs) {
    return fail(410, "room_expired", "karaoke room expired, create a new room");
  }
  return { ok: true, room };
}

function memberView(store: SignalingStore, member: Member, nowMs: number): KaraokeMemberView {
  return {
    memberId: member.memberId,
    nickname: member.nickname,
    role: member.role,
    joinedAt: iso(member.joinedAtMs),
    lastSeenAt: iso(member.lastSeenMs),
    online: nowMs - member.lastSeenMs <= store.memberOnlineMs,
  };
}

function roomView(store: SignalingStore, room: Room, nowMs: number): KaraokeRoomView {
  pruneMembers(store, room, nowMs);
  const members = [...room.members.values()]
    .sort((a, b) => a.joinedAtMs - b.joinedAtMs)
    .map((m) => memberView(store, m, nowMs));
  let retained = room.pendingHostInbox.length;
  for (const m of room.members.values()) retained += m.inbox.length;
  const view: KaraokeRoomView = {
    roomId: room.roomId,
    status: "open",
    createdAt: iso(room.createdAtMs),
    expiresAt: iso(room.expiresAtMs),
    memberCount: members.length,
    onlineCount: members.filter((m) => m.online).length,
    signalCount: room.lastSeq,
    retainedSignalCount: retained,
    members,
  };
  if (room.hostName) view.hostName = room.hostName;
  return view;
}

/** 建房（账号鉴权在 index.ts requireAuth，本函数只管入参）。 */
export function createKaraokeRoom(
  store: SignalingStore,
  body: unknown,
): CreateRoomResult {
  if (!isRecord(body)) return badRequest("body must be an object");
  const hostName = optionalText(body.hostName, "hostName", 64);
  if (!hostName.ok) return badRequest(hostName.message);
  const nowMs = store.now();
  sweepStore(store, nowMs);
  let roomId = randomId("room_");
  while (store.rooms.has(roomId)) roomId = randomId("room_");
  const room: Room = {
    roomId,
    joinToken: randomToken(),
    hostToken: randomToken(),
    hostName: hostName.value,
    createdAtMs: nowMs,
    expiresAtMs: nowMs + store.ttlMs,
    members: new Map(),
    pendingHostInbox: [],
    pendingHostDroppedUpToSeq: 0,
    lastSeq: 0,
  };
  store.rooms.set(roomId, room);
  const joinPath =
    `/karaoke/join?room=${encodeURIComponent(roomId)}` +
    `&token=${encodeURIComponent(room.joinToken)}`;
  return {
    ok: true,
    room: roomView(store, room, nowMs),
    joinToken: room.joinToken,
    hostToken: room.hostToken,
    joinPath,
    joinUrl: joinPath,
  };
}

/** 查房状态（成员/信令计数，不回令牌）；鉴权在 index.ts（账号或 memberToken）。 */
export function getKaraokeRoom(store: SignalingStore, roomId: string): RoomResult {
  const nowMs = store.now();
  const found = lookupRoom(store, roomId, nowMs);
  if (!found.ok) return found;
  return { ok: true, room: roomView(store, found.room, nowMs) };
}

/**
 * 关房：hostToken 或 host 角色 memberToken 任一正确即可；
 * 两者都未提供时须 index.ts 已做 requireAuth（authorized=true）。
 * 提供了令牌但不对 → 401（不回落账号鉴权，避免语义含糊）。
 * 过期房可关（清理墓碑），关后一切访问 404。
 */
export function closeKaraokeRoom(
  store: SignalingStore,
  roomId: string,
  credentials: { hostToken?: string; memberToken?: string; authorized?: boolean },
): CloseRoomResult {
  const nowMs = store.now();
  const found = lookupRoom(store, roomId, nowMs, true);
  if (!found.ok) return found;
  const room = found.room;
  if (credentials.hostToken !== undefined || credentials.memberToken !== undefined) {
    const hostMember = [...room.members.values()].find((m) => m.role === "host");
    const ok =
      tokenEquals(room.hostToken, credentials.hostToken) ||
      (hostMember !== undefined &&
        tokenEquals(hostMember.memberToken, credentials.memberToken));
    if (!ok) return fail(401, "unauthorized", "invalid host token");
  } else if (!credentials.authorized) {
    return fail(401, "unauthorized", "host token or login required");
  }
  store.rooms.delete(roomId);
  return { ok: true, closed: roomId };
}

const DEFAULT_NICKNAMES: Record<KaraokeRole, string> = {
  host: "电视",
  mic: "手机麦",
  remote: "遥控器",
};

/**
 * 扫码加入：mic/remote 验 joinToken，host 验 hostToken（见文件头）。
 * 检查顺序：房存在 404 → 未过期 410 → 字段形状 400 → 令牌 401 →
 * 容量 409（mic 满 / 总数满 / host 已有）。
 */
export function joinKaraokeRoom(
  store: SignalingStore,
  roomId: string,
  body: unknown,
): JoinRoomResult {
  const nowMs = store.now();
  const found = lookupRoom(store, roomId, nowMs);
  if (!found.ok) return found;
  const room = found.room;
  if (!isRecord(body)) return badRequest("body must be an object");
  const token = requiredToken(body.token, "token");
  if (!token.ok) return badRequest(token.message);
  const roleRaw = body.role === undefined ? "mic" : body.role;
  if (roleRaw !== "mic" && roleRaw !== "remote" && roleRaw !== "host") {
    return badRequest(`role must be one of ${KARAOKE_ROLES.join("/")}`);
  }
  const role = roleRaw as KaraokeRole;
  const nickname = optionalText(body.nickname, "nickname", 32);
  if (!nickname.ok) return badRequest(nickname.message);

  const expected = role === "host" ? room.hostToken : room.joinToken;
  if (!tokenEquals(expected, token.value)) {
    return fail(401, "unauthorized", "invalid join token");
  }

  pruneMembers(store, room, nowMs);
  if (role === "host" && [...room.members.values()].some((m) => m.role === "host")) {
    return fail(409, "host_exists", "room already has a host member");
  }
  if (
    role === "mic" &&
    [...room.members.values()].filter((m) => m.role === "mic").length >=
      store.maxMicMembers
  ) {
    return fail(409, "room_full", `mic members full (max ${store.maxMicMembers})`);
  }
  if (room.members.size >= store.maxMembers) {
    return fail(409, "room_full", `room members full (max ${store.maxMembers})`);
  }

  let memberId = randomId("mem_");
  while (room.members.has(memberId)) memberId = randomId("mem_");
  const member: Member = {
    memberId,
    memberToken: randomToken(),
    nickname: nickname.value ?? DEFAULT_NICKNAMES[role],
    role,
    joinedAtMs: nowMs,
    lastSeenMs: nowMs,
    inbox: [],
    droppedUpToSeq: 0,
  };
  if (role === "host") {
    // 合并待投信箱：手机先发的 offer 等在此刻交付。
    member.inbox = room.pendingHostInbox;
    member.droppedUpToSeq = room.pendingHostDroppedUpToSeq;
    room.pendingHostInbox = [];
    room.pendingHostDroppedUpToSeq = 0;
  }
  room.members.set(memberId, member);
  return {
    ok: true,
    member: memberView(store, member, nowMs),
    memberToken: member.memberToken,
    room: roomView(store, room, nowMs),
  };
}

type MemberLookup = { ok: true; room: Room; member: Member } | SignalingError;

/** memberToken 鉴权（信令/心跳/查房共用）；成功即刷新活动时间（touch=false 时不刷）。 */
function authenticateMember(
  store: SignalingStore,
  roomId: string,
  memberToken: unknown,
  nowMs: number,
  touch = true,
): MemberLookup {
  const found = lookupRoom(store, roomId, nowMs);
  if (!found.ok) return found;
  const room = found.room;
  pruneMembers(store, room, nowMs);
  const member = [...room.members.values()].find((m) =>
    tokenEquals(m.memberToken, memberToken),
  );
  if (!member) {
    return fail(401, "unauthorized", "invalid memberToken (rejoin the room)");
  }
  if (touch) member.lastSeenMs = nowMs;
  return { ok: true, room, member };
}

/** 供 index.ts 查房时以 memberToken 代替账号鉴权（不刷新活动时间，查房不算保活）。 */
export function authenticateKaraokeMember(
  store: SignalingStore,
  roomId: string,
  memberToken: unknown,
): MemberAuthResult {
  const nowMs = store.now();
  const auth = authenticateMember(store, roomId, memberToken, nowMs, false);
  if (!auth.ok) return auth;
  return { ok: true, member: memberView(store, auth.member, nowMs) };
}

function pushInbox(
  store: SignalingStore,
  inbox: KaraokeSignalView[],
  signal: KaraokeSignalView,
): number {
  inbox.push(signal);
  let droppedUpTo = 0;
  while (inbox.length > store.maxSignalsPerMember) {
    const dropped = inbox.shift() as KaraokeSignalView;
    droppedUpTo = Math.max(droppedUpTo, dropped.seq);
  }
  return droppedUpTo;
}

/**
 * 发信令：to 为 memberId / "host" / "*"（广播，不回发本人）；
 * type offer/answer/ice/queue 须带 payload（SDP/ICE/点歌 JSON），
 * bye 可省略 payload（仅通知，成员不因此移除，靠心跳超时清理）。
 * 检查顺序：房 404/410 → 字段形状 400 → memberToken 401 →
 * 收件人不存在 404 → payload 超限 413。
 */
export function postKaraokeSignal(
  store: SignalingStore,
  roomId: string,
  body: unknown,
): PostSignalResult {
  const nowMs = store.now();
  const found = lookupRoom(store, roomId, nowMs);
  if (!found.ok) return found;
  if (!isRecord(body)) return badRequest("body must be an object");
  const memberToken = requiredToken(body.memberToken, "memberToken");
  if (!memberToken.ok) return badRequest(memberToken.message);
  if (typeof body.to !== "string" || !body.to || body.to.length > 128) {
    return badRequest('to must be a memberId, "host" or "*"');
  }
  const to = body.to;
  if (
    body.type !== "offer" &&
    body.type !== "answer" &&
    body.type !== "ice" &&
    body.type !== "bye" &&
    body.type !== "queue"
  ) {
    return badRequest(`type must be one of ${KARAOKE_SIGNAL_TYPES.join("/")}`);
  }
  const type = body.type as KaraokeSignalType;
  if (type !== "bye" && body.payload === undefined) {
    return badRequest(`payload is required for type ${type}`);
  }

  const auth = authenticateMember(store, roomId, memberToken.value, nowMs);
  if (!auth.ok) return auth;
  const { room, member } = auth;

  if (to === member.memberId) return badRequest("cannot signal yourself");
  let recipients: Member[] = [];
  let toPendingHost = false;
  if (to === "*") {
    recipients = [...room.members.values()].filter(
      (m) => m.memberId !== member.memberId,
    );
  } else if (to === "host") {
    const host = [...room.members.values()].find((m) => m.role === "host");
    if (host && host.memberId === member.memberId) {
      return badRequest("cannot signal yourself");
    }
    if (host) recipients = [host];
    else toPendingHost = true;
  } else {
    const target = room.members.get(to);
    if (!target) return fail(404, "member_not_found", "recipient member not found");
    recipients = [target];
  }

  const payload = body.payload === undefined ? null : body.payload;
  let payloadBytes: number;
  try {
    payloadBytes = Buffer.byteLength(JSON.stringify(payload) ?? "null", "utf8");
  } catch {
    return badRequest("payload must be JSON-serializable");
  }
  if (payloadBytes > KARAOKE_MAX_PAYLOAD_BYTES) {
    return fail(
      413,
      "payload_too_large",
      `payload must be at most ${KARAOKE_MAX_PAYLOAD_BYTES} bytes`,
    );
  }

  room.lastSeq++;
  const signal: KaraokeSignalView = {
    seq: room.lastSeq,
    from: member.memberId,
    fromNickname: member.nickname,
    fromRole: member.role,
    to,
    type,
    payload,
    createdAt: iso(nowMs),
  };
  let deliveredTo = 0;
  if (toPendingHost) {
    const dropped = pushInbox(store, room.pendingHostInbox, signal);
    room.pendingHostDroppedUpToSeq = Math.max(
      room.pendingHostDroppedUpToSeq,
      dropped,
    );
    deliveredTo = 1;
  }
  for (const recipient of recipients) {
    const dropped = pushInbox(store, recipient.inbox, signal);
    recipient.droppedUpToSeq = Math.max(recipient.droppedUpToSeq, dropped);
    deliveredTo++;
  }
  return {
    ok: true,
    signal: { seq: signal.seq, to, type, createdAt: signal.createdAt },
    deliveredTo,
  };
}

/**
 * 轮询收信：只回自己信箱中 seq > since 的信令（定向给自己、
 * 广播、host 的待投合并都已在入箱时分好，天然隔离）。
 * since 省略为 0（从头收保留期内全部）；须为非负整数。
 * 轮询兼作心跳（刷新活动时间）。
 */
export function pollKaraokeSignals(
  store: SignalingStore,
  roomId: string,
  memberToken: unknown,
  sinceRaw: string | null,
): PollSignalsResult {
  const nowMs = store.now();
  const found = lookupRoom(store, roomId, nowMs);
  if (!found.ok) return found;
  let since = 0;
  if (sinceRaw !== null && sinceRaw !== "") {
    if (!/^\d+$/.test(sinceRaw)) {
      return badRequest("since must be a non-negative integer seq");
    }
    since = Number(sinceRaw);
    if (!Number.isSafeInteger(since)) {
      return badRequest("since must be a non-negative integer seq");
    }
  }
  const token = requiredToken(memberToken, "memberToken");
  if (!token.ok) return badRequest(token.message);
  const auth = authenticateMember(store, roomId, token.value, nowMs);
  if (!auth.ok) return auth;
  const { room, member } = auth;
  return {
    ok: true,
    signals: member.inbox.filter((s) => s.seq > since),
    nextSince: Math.max(since, room.lastSeq),
    truncated: member.droppedUpToSeq > since,
    roomExpiresAt: iso(room.expiresAtMs),
  };
}

/** 心跳保活（只点歌不轮询的 remote 用；轮询/发信令已自动保活）。 */
export function heartbeatKaraokeRoom(
  store: SignalingStore,
  roomId: string,
  body: unknown,
): HeartbeatResult {
  const nowMs = store.now();
  const found = lookupRoom(store, roomId, nowMs);
  if (!found.ok) return found;
  if (!isRecord(body)) return badRequest("body must be an object");
  const memberToken = requiredToken(body.memberToken, "memberToken");
  if (!memberToken.ok) return badRequest(memberToken.message);
  const auth = authenticateMember(store, roomId, memberToken.value, nowMs);
  if (!auth.ok) return auth;
  return {
    ok: true,
    member: memberView(store, auth.member, nowMs),
    roomExpiresAt: iso(auth.room.expiresAtMs),
    heartbeatIntervalMs: KARAOKE_HEARTBEAT_INTERVAL_MS,
    memberOnlineMs: store.memberOnlineMs,
  };
}
