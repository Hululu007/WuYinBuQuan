/**
 * 多用户最小实现（一期）：用户表 CRUD 的存储层 + 密码哈希。
 * 路由与鉴权接线在 index.ts（requireUser/requireAdmin），本文件只管
 * users 表读写与校验纯函数，模式同 lyrics.ts / transcode.ts。
 *
 * 密码：scrypt（node:crypto 内置，零依赖），格式
 *   scrypt$N$r$p$<salt base64>$<hash base64>
 * 明文永不落库、永不回传（userView 不含 password_hash）。
 * 旧占位行 password_hash='' 表示无密码（default 系统行、旧版 login
 * 自动建的行），这类账号不能用密码登录，只能走 env 引导或管理员重置。
 *
 * 角色：admin / user 两级（schema CHECK 对齐）。
 * - admin：用户管理、扫描曲库、管理后台统计；
 * - user：同步、下载入库、转码、歌词写入等日常接口。
 * 曲库浏览/流式/歌词读取与一期既有行为一致不要求登录
 * （Web 播放页 <audio> 无法带 Authorization 头，靠此放行；
 *  公网暴露时应置于反向代理鉴权之后，见 server/README）。
 */
import { randomBytes, randomUUID, scryptSync, timingSafeEqual } from "node:crypto";
import type { DatabaseSync } from "node:sqlite";

export type UserRole = "admin" | "user";

export interface UserView {
  id: string;
  username: string;
  role: UserRole;
  createdAt: string;
  updatedAt: string;
}

type Row = Record<string, unknown>;

const SCRYPT_N = 16384;
const SCRYPT_R = 8;
const SCRYPT_P = 1;
const KEY_LEN = 64;

export function hashPassword(password: string): string {
  const salt = randomBytes(16);
  const hash = scryptSync(password, salt, KEY_LEN, {
    N: SCRYPT_N,
    r: SCRYPT_R,
    p: SCRYPT_P,
  });
  return [
    "scrypt",
    String(SCRYPT_N),
    String(SCRYPT_R),
    String(SCRYPT_P),
    salt.toString("base64"),
    hash.toString("base64"),
  ].join("$");
}

/** 校验明文与存储哈希；空哈希/格式损坏一律 false（不抛错）。 */
export function verifyPassword(password: string, stored: string): boolean {
  if (!stored) return false;
  const parts = stored.split("$");
  if (parts.length !== 6 || parts[0] !== "scrypt") return false;
  const n = Number(parts[1]);
  const r = Number(parts[2]);
  const p = Number(parts[3]);
  if (!Number.isInteger(n) || !Number.isInteger(r) || !Number.isInteger(p)) return false;
  // 参数上限收口：防被篡改的哈希行触发巨量计算
  if (n < 1024 || n > 262144 || r < 1 || r > 32 || p < 1 || p > 16) return false;
  try {
    const salt = Buffer.from(parts[4], "base64");
    const expected = Buffer.from(parts[5], "base64");
    if (salt.length === 0 || expected.length === 0 || expected.length > 256) return false;
    const actual = scryptSync(password, salt, expected.length, { N: n, r, p });
    return actual.length === expected.length && timingSafeEqual(actual, expected);
  } catch {
    return false;
  }
}

export function userView(row: Row): UserView {
  return {
    id: String(row.id),
    username: String(row.username),
    role: String(row.role) === "admin" ? "admin" : "user",
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
}

export function getUserById(db: DatabaseSync, id: string): Row | undefined {
  return db.prepare("SELECT * FROM users WHERE id = ?").get(id) as Row | undefined;
}

export function getUserByUsername(db: DatabaseSync, username: string): Row | undefined {
  return db
    .prepare("SELECT * FROM users WHERE username = ? COLLATE NOCASE")
    .get(username) as Row | undefined;
}

export function listUsers(db: DatabaseSync): UserView[] {
  const rows = db
    .prepare("SELECT * FROM users ORDER BY created_at, username")
    .all() as Row[];
  return rows.map(userView);
}

/** 是否已有可密码登录的管理员（首个管理员引导的判据）。 */
export function hasPasswordAdmin(db: DatabaseSync): boolean {
  const row = db
    .prepare(
      "SELECT COUNT(*) AS n FROM users WHERE role = 'admin' AND password_hash != ''",
    )
    .get() as Row;
  return Number(row.n) > 0;
}

/** 是否已有任一可密码登录的账号（决定鉴权是否开启）。 */
export function hasPasswordUser(db: DatabaseSync): boolean {
  const row = db
    .prepare("SELECT COUNT(*) AS n FROM users WHERE password_hash != ''")
    .get() as Row;
  return Number(row.n) > 0;
}

export function countAdmins(db: DatabaseSync): number {
  const row = db
    .prepare("SELECT COUNT(*) AS n FROM users WHERE role = 'admin'")
    .get() as Row;
  return Number(row.n);
}

export type UserInputResult =
  | { ok: true; username: string; password: string; role: UserRole }
  | { ok: false; message: string };

const USERNAME_RE = /^[A-Za-z0-9_.\-]{2,32}$/;

/** 新建用户入参校验：用户名 2-32 位字母数字_.-，密码至少 6 位，角色枚举。 */
export function validateCreateUser(body: Record<string, unknown>): UserInputResult {
  const username = typeof body.username === "string" ? body.username.trim() : "";
  if (!USERNAME_RE.test(username)) {
    return { ok: false, message: "username must be 2-32 chars of [A-Za-z0-9_.-]" };
  }
  if (username.toLowerCase() === "default") {
    return { ok: false, message: "username 'default' is reserved" };
  }
  const password = typeof body.password === "string" ? body.password : "";
  if (password.length < 6 || password.length > 256) {
    return { ok: false, message: "password must be 6-256 chars" };
  }
  const role = body.role === undefined ? "user" : body.role;
  if (role !== "admin" && role !== "user") {
    return { ok: false, message: "role must be 'admin' or 'user'" };
  }
  return { ok: true, username, password, role };
}

export function createUser(
  db: DatabaseSync,
  input: { username: string; password: string; role: UserRole },
  nowIso: string,
): UserView {
  const id = "usr_" + randomUUID();
  db.prepare(
    `INSERT INTO users (id, username, password_hash, role, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?)`,
  ).run(id, input.username, hashPassword(input.password), input.role, nowIso, nowIso);
  return userView(getUserById(db, id) as Row);
}
