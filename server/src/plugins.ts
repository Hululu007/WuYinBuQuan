/**
 * 插件清单管理（服务端只存清单、供多端同步；插件本体仍在客户端
 * 沙箱执行，服务端不存储、不运行插件代码）。路由与鉴权接线在
 * index.ts（requireAuth，与 downloads/sync 一致：登录用户可读写，
 * 开放模式放行），本文件只管 plugins 表读写与入参校验，
 * 模式同 users.ts / library-admin.ts。类型对齐 protocol PluginManifest
 * （id/name/version/format/author/description/capabilities）+ 清单
 * 同步扩展字段 sourceUrl（插件来源地址）/ enabled（启停状态）。
 *
 * 语义：
 * - registerPlugin 为清单 upsert：name/version/format/capabilities/
 *   author/description/sourceUrl 以请求为准全量替换（省略的可选字段
 *   视为无，落 NULL；capabilities 省略视为 []）；enabled 是状态而非
 *   清单字段，省略时保留已有值（新登记默认 true），避免客户端重登
 *   记清单时把管理员停用的插件悄悄重新启用。
 * - updatePlugin 为 PATCH 部分更新：只改请求中出现的字段，
 *   author/description/sourceUrl 传 null 或空串可清空；
 *   无可更新字段返回 400。
 * - capabilities 校验为七项子集并去重，输出按七项固定顺序，
 *   保证多端清单比对稳定。
 */
import type { DatabaseSync } from "node:sqlite";

export type PluginFormat = "musicfree" | "lx";
export type PluginCapability =
  | "search"
  | "play"
  | "lyric"
  | "download"
  | "mv"
  | "accompaniment"
  | "radio";

export const PLUGIN_FORMATS: readonly PluginFormat[] = ["musicfree", "lx"];
export const PLUGIN_CAPABILITIES: readonly PluginCapability[] = [
  "search",
  "play",
  "lyric",
  "download",
  "mv",
  "accompaniment",
  "radio",
];

export interface PluginView {
  id: string;
  name: string;
  version: string;
  format: PluginFormat;
  author?: string;
  description?: string;
  sourceUrl?: string;
  capabilities: PluginCapability[];
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
}

export interface PluginsContext {
  db: DatabaseSync;
  nowIso: () => string;
}

type Row = Record<string, unknown>;

export type PluginResult =
  | { ok: true; plugin: PluginView; created: boolean }
  | { ok: false; status: number; code: string; message: string };

function badRequest(message: string): PluginResult {
  return { ok: false, status: 400, code: "bad_request", message };
}

function pluginView(row: Row): PluginView {
  let capabilities: PluginCapability[] = [];
  try {
    const parsed = JSON.parse(String(row.capabilities_json ?? "[]")) as unknown;
    if (Array.isArray(parsed)) {
      capabilities = PLUGIN_CAPABILITIES.filter((cap) => parsed.includes(cap));
    }
  } catch {
    capabilities = [];
  }
  const view: PluginView = {
    id: String(row.id),
    name: String(row.name),
    version: String(row.version),
    format: String(row.format) === "lx" ? "lx" : "musicfree",
    capabilities,
    enabled: Number(row.enabled ?? 1) !== 0,
    createdAt: String(row.created_at),
    updatedAt: String(row.updated_at),
  };
  if (row.author != null && String(row.author)) view.author = String(row.author);
  if (row.description != null && String(row.description)) {
    view.description = String(row.description);
  }
  if (row.source_url != null && String(row.source_url)) {
    view.sourceUrl = String(row.source_url);
  }
  return view;
}

export function getPlugin(db: DatabaseSync, id: string): PluginView | null {
  const row = db.prepare("SELECT * FROM plugins WHERE id = ?").get(id) as
    | Row
    | undefined;
  return row ? pluginView(row) : null;
}

export function listPlugins(db: DatabaseSync): PluginView[] {
  const rows = db
    .prepare("SELECT * FROM plugins ORDER BY created_at, id")
    .all() as Row[];
  return rows.map(pluginView);
}

// id 会进 URL 路径与 Source.locator（`${pluginId}:${songId}`），
// 故限字母数字开头、后续 [A-Za-z0-9._-]，不含冒号/斜杠/空白。
const PLUGIN_ID_RE = /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/;

interface PluginFields {
  name?: string;
  version?: string;
  format?: PluginFormat;
  author?: string | null;
  description?: string | null;
  sourceUrl?: string | null;
  capabilities?: PluginCapability[];
  enabled?: boolean;
}

type FieldsResult =
  | { ok: true; fields: PluginFields }
  | { ok: false; message: string };

function optionalText(
  value: unknown,
  field: string,
  maxLength: number,
): { ok: true; value: string | null } | { ok: false; message: string } {
  if (value === undefined || value === null) return { ok: true, value: null };
  if (typeof value !== "string") {
    return { ok: false, message: `${field} must be a string` };
  }
  const trimmed = value.trim();
  if (trimmed.length > maxLength) {
    return { ok: false, message: `${field} must be at most ${maxLength} chars` };
  }
  return { ok: true, value: trimmed ? trimmed : null };
}

/**
 * 校验清单字段。partial=false（登记）时 name/version/format 必填，
 * capabilities 省略为 []、可选文本省略为 null；
 * partial=true（PATCH）时只校验出现的字段。
 */
function validatePluginFields(
  body: Record<string, unknown>,
  partial: boolean,
): FieldsResult {
  const fields: PluginFields = {};
  const requiredText = (
    field: "name" | "version",
    maxLength: number,
  ): string | null => {
    const value = body[field];
    if (value === undefined) {
      if (partial) return null;
      return `${field} is required`;
    }
    if (typeof value !== "string" || !value.trim()) {
      return `${field} must be a non-empty string`;
    }
    if (value.trim().length > maxLength) {
      return `${field} must be at most ${maxLength} chars`;
    }
    fields[field] = value.trim();
    return null;
  };
  const nameError = requiredText("name", 128);
  if (nameError) return { ok: false, message: nameError };
  const versionError = requiredText("version", 64);
  if (versionError) return { ok: false, message: versionError };

  if (body.format === undefined) {
    if (!partial) return { ok: false, message: "format is required" };
  } else if (body.format !== "musicfree" && body.format !== "lx") {
    return { ok: false, message: "format must be 'musicfree' or 'lx'" };
  } else {
    fields.format = body.format;
  }

  if (body.capabilities === undefined) {
    if (!partial) fields.capabilities = [];
  } else {
    if (!Array.isArray(body.capabilities)) {
      return { ok: false, message: "capabilities must be an array" };
    }
    for (const cap of body.capabilities) {
      if (
        typeof cap !== "string" ||
        !(PLUGIN_CAPABILITIES as readonly string[]).includes(cap)
      ) {
        return {
          ok: false,
          message: `capabilities must be a subset of ${PLUGIN_CAPABILITIES.join("/")}`,
        };
      }
    }
    const wanted = new Set(body.capabilities as string[]);
    fields.capabilities = PLUGIN_CAPABILITIES.filter((cap) => wanted.has(cap));
  }

  if (body.enabled !== undefined) {
    if (typeof body.enabled !== "boolean") {
      return { ok: false, message: "enabled must be a boolean" };
    }
    fields.enabled = body.enabled;
  }

  for (const [field, maxLength] of [
    ["author", 128],
    ["description", 1024],
  ] as const) {
    if (partial && body[field] === undefined) continue;
    const parsed = optionalText(body[field], field, maxLength);
    if (!parsed.ok) return parsed;
    fields[field] = parsed.value;
  }
  if (!(partial && body.sourceUrl === undefined)) {
    const parsed = optionalText(body.sourceUrl, "sourceUrl", 2048);
    if (!parsed.ok) return parsed;
    if (parsed.value !== null) {
      let url: URL;
      try {
        url = new URL(parsed.value);
      } catch {
        return { ok: false, message: "sourceUrl must be a valid http/https URL" };
      }
      if (url.protocol !== "http:" && url.protocol !== "https:") {
        return { ok: false, message: "sourceUrl must be http/https" };
      }
    }
    fields.sourceUrl = parsed.value;
  }
  return { ok: true, fields };
}

/** 登记/更新插件清单（upsert，语义见文件头）。 */
export function registerPlugin(
  ctx: PluginsContext,
  body: Record<string, unknown>,
): PluginResult {
  const id = typeof body.id === "string" ? body.id.trim() : "";
  if (!PLUGIN_ID_RE.test(id)) {
    return badRequest("id must match [A-Za-z0-9][A-Za-z0-9._-]{0,127}");
  }
  const validated = validatePluginFields(body, false);
  if (!validated.ok) return badRequest(validated.message);
  const fields = validated.fields;
  const existing = ctx.db.prepare("SELECT * FROM plugins WHERE id = ?").get(id) as
    | Row
    | undefined;
  const ts = ctx.nowIso();
  if (!existing) {
    ctx.db
      .prepare(
        `INSERT INTO plugins (id, name, version, format, author, description, source_url,
           capabilities_json, enabled, created_at, updated_at)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
      )
      .run(
        id,
        fields.name,
        fields.version,
        fields.format,
        fields.author ?? null,
        fields.description ?? null,
        fields.sourceUrl ?? null,
        JSON.stringify(fields.capabilities ?? []),
        fields.enabled === false ? 0 : 1,
        ts,
        ts,
      );
    return { ok: true, plugin: getPlugin(ctx.db, id) as PluginView, created: true };
  }
  ctx.db
    .prepare(
      `UPDATE plugins SET name = ?, version = ?, format = ?, author = ?,
         description = ?, source_url = ?, capabilities_json = ?,
         enabled = ?, updated_at = ? WHERE id = ?`,
    )
    .run(
      fields.name,
      fields.version,
      fields.format,
      fields.author ?? null,
      fields.description ?? null,
      fields.sourceUrl ?? null,
      JSON.stringify(fields.capabilities ?? []),
      fields.enabled === undefined
        ? Number(existing.enabled ?? 1)
        : fields.enabled
          ? 1
          : 0,
      ts,
      id,
    );
  return { ok: true, plugin: getPlugin(ctx.db, id) as PluginView, created: false };
}

/** PATCH 部分更新（enabled 等）；插件不存在 404，无可更新字段 400。 */
export function updatePlugin(
  ctx: PluginsContext,
  id: string,
  body: Record<string, unknown>,
): PluginResult {
  const existing = getPlugin(ctx.db, id);
  if (!existing) {
    return { ok: false, status: 404, code: "not_found", message: "plugin not found" };
  }
  if (body.id !== undefined && body.id !== id) {
    return badRequest("id cannot be changed");
  }
  const validated = validatePluginFields(body, true);
  if (!validated.ok) return badRequest(validated.message);
  const fields = validated.fields;
  const columnOf: Record<keyof PluginFields, string> = {
    name: "name",
    version: "version",
    format: "format",
    author: "author",
    description: "description",
    sourceUrl: "source_url",
    capabilities: "capabilities_json",
    enabled: "enabled",
  };
  const sets: string[] = [];
  const values: Array<string | number | null> = [];
  for (const key of Object.keys(columnOf) as Array<keyof PluginFields>) {
    if (fields[key] === undefined) continue;
    sets.push(`${columnOf[key]} = ?`);
    if (key === "capabilities") values.push(JSON.stringify(fields.capabilities));
    else if (key === "enabled") values.push(fields.enabled ? 1 : 0);
    else values.push(fields[key] as string | null);
  }
  if (sets.length === 0) {
    return badRequest(
      "nothing to update (name/version/format/author/description/sourceUrl/capabilities/enabled)",
    );
  }
  sets.push("updated_at = ?");
  values.push(ctx.nowIso(), id);
  ctx.db.prepare(`UPDATE plugins SET ${sets.join(", ")} WHERE id = ?`).run(...values);
  return { ok: true, plugin: getPlugin(ctx.db, id) as PluginView, created: false };
}

/** 启停插件；不存在返回 null。 */
export function setPluginEnabled(
  ctx: PluginsContext,
  id: string,
  enabled: boolean,
): PluginView | null {
  const result = updatePlugin(ctx, id, { enabled });
  return result.ok ? result.plugin : null;
}

/** 删除插件清单；不存在返回 false。 */
export function deletePlugin(db: DatabaseSync, id: string): boolean {
  const result = db.prepare("DELETE FROM plugins WHERE id = ?").run(id);
  return Number(result.changes ?? 0) > 0;
}
