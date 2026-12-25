#!/usr/bin/env node
/**
 * 插件备份导出/导入 Node 验证脚本（虚构 mock 插件，不含真实音源）。
 *
 * 镜像 Android 侧 plugin/PluginBackup.kt 的 PluginBackupCodec
 * 组装/解析/校验纯逻辑（字段契约一致），并 mock 镜像
 * PluginManager.importBackup 的恢复循环语义（逐个隔离试运行、
 * 单个失败不中断、新增/覆盖区分、按备份 enabled 启停）。
 *
 * 备份格式 v1：
 * { format: "wuyinbuquan-plugin-backup", version: 1,
 *   exportedAtMs, plugins: [{ id, name, version,
 *   format: "musicfree"|"lx", author?, sourceUrl?, enabled,
 *   script }] }
 * 硬性边界：绝不包含 plugin_kv 内容（Cookie/账号配置）——
 * 组装只写白名单字段，解析只读白名单字段。
 *
 * 运行：node tools/plugin-backup-verify.mjs
 */
import assert from "node:assert";

/* ---------- 与 PluginBackupCodec 同契约的镜像实现 ---------- */
const FORMAT_ID = "wuyinbuquan-plugin-backup";
const CURRENT_VERSION = 2;

class PluginBackupError extends Error {}

/** 组装备份 JSON：只写白名单字段，kv/Cookie 永不进备份。 */
function encodeBackup(entries, exportedAtMs) {
  const plugins = entries.map((entry) => {
    const obj = {
      id: entry.id,
      name: entry.name,
      version: entry.version,
      format: entry.format,
      enabled: entry.enabled,
      script: entry.script,
    };
    if (entry.author != null) obj.author = entry.author;
    if (entry.sourceUrl != null) obj.sourceUrl = entry.sourceUrl;
    return obj;
  });
  return JSON.stringify(
    { format: FORMAT_ID, version: CURRENT_VERSION, exportedAtMs, plugins },
    null,
    2,
  );
}

function optionalString(obj, key) {
  const raw = obj[key];
  if (raw == null) return { ok: true, value: null };
  if (typeof raw === "string") return { ok: true, value: raw };
  return { ok: false, value: null };
}

/** 校验单个条目：合格返回 {entry}，不合格返回 {failure}。 */
function parseEntry(obj, index) {
  const reject = (reason) => ({
    failure: {
      id: typeof obj.id === "string" && obj.id.trim() ? obj.id : null,
      name:
        typeof obj.name === "string" && obj.name.trim()
          ? obj.name
          : `第 ${index + 1} 个插件`,
      reason,
    },
  });
  if (typeof obj.id !== "string" || !obj.id.trim())
    return reject("缺少插件 id");
  if (typeof obj.name !== "string" || !obj.name.trim())
    return reject("缺少插件名称（name）");
  if (typeof obj.version !== "string")
    return reject("缺少插件版本（version）");
  if (obj.format !== "musicfree" && obj.format !== "lx")
    return reject(
      `插件格式非法（format=${typeof obj.format === "string" ? obj.format.slice(0, 32) : "缺失"}，应为 musicfree 或 lx）`,
    );
  if (typeof obj.script !== "string" || !obj.script.trim())
    return reject("缺少脚本内容（script 为空，无法恢复）");
  let enabled = true;
  if (obj.enabled != null) {
    if (typeof obj.enabled !== "boolean")
      return reject("启停状态非法（enabled 应为 true/false）");
    enabled = obj.enabled;
  }
  const author = optionalString(obj, "author");
  if (!author.ok) return reject("作者字段非法（author 应为字符串）");
  const sourceUrl = optionalString(obj, "sourceUrl");
  if (!sourceUrl.ok) return reject("来源地址字段非法（sourceUrl 应为字符串）");
  return {
    entry: {
      id: obj.id,
      name: obj.name,
      version: obj.version,
      format: obj.format,
      author: author.value,
      sourceUrl: sourceUrl.value,
      enabled,
      script: obj.script,
    },
  };
}

/**
 * 解析并校验备份 JSON：文件级错误抛 PluginBackupError 整份拒绝；
 * 条目级错误进 failures，其余条目正常返回。
 */
function parseBackup(json) {
  let root;
  try {
    root = JSON.parse(json);
  } catch {
    throw new PluginBackupError(
      "备份文件不是有效的 JSON 对象（文件可能已损坏或选错了文件）",
    );
  }
  if (root == null || typeof root !== "object" || Array.isArray(root)) {
    throw new PluginBackupError(
      "备份文件不是有效的 JSON 对象（文件可能已损坏或选错了文件）",
    );
  }
  if (root.format !== FORMAT_ID) {
    throw new PluginBackupError(
      `不是五音不全插件备份文件（format=${typeof root.format === "string" ? root.format.slice(0, 64) : "缺失"}）`,
    );
  }
  if (typeof root.version !== "number") {
    throw new PluginBackupError("备份文件缺少版本号（version）");
  }
  if (root.version < 1) {
    throw new PluginBackupError(`备份版本号无效（version=${root.version}）`);
  }
  if (root.version > CURRENT_VERSION) {
    throw new PluginBackupError(
      `备份版本 v${root.version} 不受支持（本版 App 支持 v${CURRENT_VERSION}），请升级 App 后再导入`,
    );
  }
  if (!Array.isArray(root.plugins)) {
    throw new PluginBackupError("备份文件缺少插件列表（plugins）");
  }
  const entries = [];
  const failures = [];
  root.plugins.forEach((obj, i) => {
    if (obj == null || typeof obj !== "object" || Array.isArray(obj)) {
      failures.push({
        id: null,
        name: `第 ${i + 1} 个插件`,
        reason: "条目不是 JSON 对象",
      });
      return;
    }
    const { entry, failure } = parseEntry(obj, i);
    if (entry) entries.push(entry);
    if (failure) failures.push(failure);
  });
  return { entries, failures, exportedAtMs: root.exportedAtMs ?? null };
}

/**
 * mock 镜像 PluginManager.importBackup 恢复循环：
 * 逐个经 importFromText（此处 mock）隔离试运行恢复，单个失败
 * 不中断其余；同 id 已存在覆盖更新；恢复后按备份 enabled 启停
 * （导入默认启用，备份停用的要停用）。
 * store: Map<id, {id, name, enabled, script}> 模拟本机已装插件。
 */
function importBackupMock(json, store, importFromText) {
  const parsed = parseBackup(json);
  const existingIds = new Set(store.keys());
  const added = [];
  const overwritten = [];
  const failures = [...parsed.failures];
  for (const entry of parsed.entries) {
    try {
      const plugin = importFromText(entry.script, entry.sourceUrl);
      const wasExisting = existingIds.has(plugin.id);
      existingIds.add(plugin.id);
      store.set(plugin.id, { ...plugin, enabled: true });
      if (!entry.enabled) store.get(plugin.id).enabled = false;
      const restored = { ...plugin, enabled: entry.enabled };
      (wasExisting ? overwritten : added).push(restored);
    } catch (e) {
      failures.push({ id: entry.id, name: entry.name, reason: e.message });
    }
  }
  return { added, overwritten, failures };
}

/* ---------- 虚构 mock 插件条目 ---------- */
const MF_SCRIPT =
  "module.exports = { platform: '虚构音源A', version: '1.0.0', " +
  "async search() { return { isEnd: true, data: [] }; } }; // \"引号\" 与\n换行";
const LX_SCRIPT =
  "/**\n * @name 虚构LX源\n * @version 2.0.0\n */\n" +
  "const { EVENT_NAMES, on } = globalThis.lx;\non(EVENT_NAMES.request, async () => '');";
const ENTRIES = [
  {
    id: "mock-a",
    name: "虚构音源A",
    version: "1.0.0",
    format: "musicfree",
    author: "mock",
    sourceUrl: "https://example.invalid/mock-a.js",
    enabled: true,
    script: MF_SCRIPT,
  },
  {
    id: "mock-lx",
    name: "虚构LX源",
    version: "2.0.0",
    format: "lx",
    author: null,
    sourceUrl: null,
    enabled: false, // 停用状态必须原样保留
    script: LX_SCRIPT,
  },
];

/* ---------- 往返一致 ---------- */
const json = encodeBackup(ENTRIES, 1765881600000);
const root = JSON.parse(json);
assert.equal(root.format, FORMAT_ID);
assert.equal(root.version, 2);
assert.equal(root.exportedAtMs, 1765881600000);
assert.equal(root.plugins.length, 2);
assert.ok(!("author" in root.plugins[1]), "无作者信息时不写 author 键");
assert.ok(!("sourceUrl" in root.plugins[1]), "无来源时不写 sourceUrl 键");

const parsed = parseBackup(json);
assert.equal(parsed.failures.length, 0);
assert.deepEqual(parsed.entries, ENTRIES, "往返后条目与原文逐字段一致");
assert.equal(parsed.entries[0].script, MF_SCRIPT, "脚本含引号/换行原样往返");
assert.equal(parsed.entries[1].enabled, false, "停用状态保留");
assert.equal(parsed.exportedAtMs, 1765881600000);
console.log("往返一致（含停用状态、脚本原文）OK");

/* ---------- kv / Cookie 永不进备份 ---------- */
const withKv = ENTRIES.map((e) => ({
  ...e,
  plugin_kv: { cookie: "SECRET-COOKIE-VALUE", account: "someone" },
  kv: { token: "SECRET-TOKEN" },
  cookie: "SECRET-COOKIE-VALUE",
}));
const kvJson = encodeBackup(withKv, 1765881600000);
assert.ok(!kvJson.includes("SECRET-COOKIE-VALUE"), "Cookie 值不进备份");
assert.ok(!kvJson.includes("SECRET-TOKEN"), "kv token 不进备份");
assert.ok(!kvJson.includes("plugin_kv"), "plugin_kv 键不进备份");
assert.ok(!kvJson.includes('"kv"'), "kv 键不进备份");
assert.ok(!kvJson.includes('"cookie"'), "cookie 键不进备份");
// 手工往备份文件里塞 kv，解析也只读白名单、带不回来
const tampered = JSON.parse(json);
tampered.plugins[0].plugin_kv = { cookie: "SECRET-COOKIE-VALUE" };
tampered.plugin_kv = { cookie: "SECRET-COOKIE-VALUE" };
const tamperedParsed = parseBackup(JSON.stringify(tampered));
assert.ok(
  !JSON.stringify(tamperedParsed.entries).includes("SECRET-COOKIE-VALUE"),
  "解析忽略文件里混入的 plugin_kv",
);
console.log("plugin_kv/Cookie 不进备份、解析不带回 OK");

/* ---------- 文件级校验：坏 JSON / 错标识 / 版本不支持 ---------- */
assert.throws(() => parseBackup("{这不是 JSON"), /不是有效的 JSON 对象/);
assert.throws(() => parseBackup("[1,2,3]"), /不是有效的 JSON 对象/);
assert.throws(
  () => parseBackup(JSON.stringify({ format: "别的备份", version: 1, plugins: [] })),
  /不是五音不全插件备份文件/,
);
assert.throws(
  () => parseBackup(JSON.stringify({ version: 1, plugins: [] })),
  /不是五音不全插件备份文件（format=缺失）/,
);
assert.throws(
  () =>
    parseBackup(
      JSON.stringify({ format: FORMAT_ID, version: 3, plugins: [] }),
    ),
  /备份版本 v3 不受支持.*请升级 App/,
);
assert.throws(
  () => parseBackup(JSON.stringify({ format: FORMAT_ID, plugins: [] })),
  /缺少版本号/,
);
assert.throws(
  () =>
    parseBackup(
      JSON.stringify({ format: FORMAT_ID, version: 0, plugins: [] }),
    ),
  /版本号无效/,
);
assert.throws(
  () => parseBackup(JSON.stringify({ format: FORMAT_ID, version: 1 })),
  /缺少插件列表/,
);
console.log("文件级校验（坏 JSON/错标识/版本）OK");

/* ---------- 条目级校验：缺脚本等不中断其余 ---------- */
const mixed = JSON.stringify({
  format: FORMAT_ID,
  version: 1,
  exportedAtMs: 1765881600000,
  plugins: [
    ENTRIES[0],
    { ...ENTRIES[1], id: "no-script", name: "缺脚本插件", script: "" },
    { ...ENTRIES[1], id: "blank-script", name: "空白脚本", script: "   \n" },
    { name: "缺 id", version: "1", format: "lx", script: LX_SCRIPT },
    { ...ENTRIES[1], id: "bad-format", name: "格式非法", format: "unknown" },
    { ...ENTRIES[1], id: "bad-enabled", name: "启停非法", enabled: "yes" },
    "不是对象",
    ENTRIES[1],
  ],
});
const mixedParsed = parseBackup(mixed);
assert.equal(mixedParsed.entries.length, 2, "合格条目照常返回");
assert.equal(mixedParsed.failures.length, 6, "不合格条目逐条进失败明细");
const reasons = mixedParsed.failures.map((f) => `${f.name}:${f.reason}`);
assert.ok(reasons.some((r) => r.includes("缺脚本插件") && r.includes("缺少脚本内容")));
assert.ok(reasons.some((r) => r.includes("空白脚本") && r.includes("缺少脚本内容")));
assert.ok(reasons.some((r) => r.includes("缺少插件 id")));
assert.ok(reasons.some((r) => r.includes("格式非法") && r.includes("插件格式非法")));
assert.ok(reasons.some((r) => r.includes("启停非法") && r.includes("启停状态非法")));
assert.ok(reasons.some((r) => r.includes("条目不是 JSON 对象")));
console.log("条目级校验（缺脚本等明确报错、不中断其余）OK", reasons);

/* ---------- enabled 缺省默认启用；空备份合法 ---------- */
const noEnabled = parseBackup(
  JSON.stringify({
    format: FORMAT_ID,
    version: 1,
    plugins: [{ ...ENTRIES[0], enabled: undefined }],
  }),
);
assert.equal(noEnabled.entries[0].enabled, true, "enabled 缺省默认启用");
const empty = parseBackup(encodeBackup([], 1765881600000));
assert.equal(empty.entries.length, 0);
assert.equal(empty.failures.length, 0);
console.log("enabled 缺省/空备份 OK");

/* ---------- 恢复循环：新增/覆盖/失败不中断/停用落地 ---------- */
// mock 隔离试运行：脚本含 platform 标记的给 id，坏脚本抛错
function mockImportFromText(script) {
  if (script.includes("虚构音源A"))
    return { id: "mock-a", name: "虚构音源A", script };
  if (script.includes("虚构LX源"))
    return { id: "mock-lx", name: "虚构LX源", script };
  throw new Error("无法识别插件格式（需 MusicFree 或 LX 自定义源）");
}
const store = new Map([
  ["mock-a", { id: "mock-a", name: "虚构音源A", enabled: true, script: "旧脚本" }],
]);
const restoreJson = encodeBackup(
  [
    ENTRIES[0], // 已存在 -> 覆盖
    ENTRIES[1], // 新增且备份里停用 -> 落地停用
    {
      id: "broken",
      name: "坏插件",
      version: "0.1",
      format: "musicfree",
      author: null,
      sourceUrl: null,
      enabled: true,
      script: "这不是插件脚本",
    },
    ENTRIES[0], // 同备份内重复 id -> 第二次算覆盖
  ],
  1765881600000,
);
const result = importBackupMock(restoreJson, store, mockImportFromText);
assert.equal(result.added.length, 1, "新增 1 个");
assert.equal(result.added[0].id, "mock-lx");
assert.equal(result.overwritten.length, 2, "覆盖 2 个（已存在 + 备份内重复）");
assert.equal(result.failures.length, 1, "坏插件进失败明细、不中断其余");
assert.equal(result.failures[0].name, "坏插件");
assert.match(result.failures[0].reason, /无法识别插件格式/);
assert.equal(store.get("mock-a").script, MF_SCRIPT, "覆盖更新脚本");
assert.equal(store.get("mock-a").enabled, true);
assert.equal(store.get("mock-lx").enabled, false, "备份停用状态落地停用");
assert.ok(!store.has("broken"), "试运行失败不落盘");
console.log(
  "恢复循环（新增/覆盖/失败不中断/停用落地）OK",
  `新增 ${result.added.length}，覆盖 ${result.overwritten.length}，失败 ${result.failures.length}`,
);

console.log("ALL CHECKS PASSED");
