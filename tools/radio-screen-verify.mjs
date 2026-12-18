#!/usr/bin/env node
/**
 * 电台页真机前检查验证（静态断言 + 纯逻辑镜像，不编译 Android）。
 * 运行：node tools/radio-screen-verify.mjs
 * 覆盖：自定义台流地址校验（UI/仓库/录制共用口径）、最近播放
 * 去重上限、收藏原子切换与删除确认、睡眠定时上限、播放同台
 * 不重连/结束重试/错误文案、录制刷新代次与静默刷新保消息、
 * 列表 key、TV 焦点描边、空态文案。
 */
import fs from "node:fs";
import assert from "node:assert";
import path from "node:path";
import { fileURLToPath } from "node:url";

const root = path.join(path.dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => fs.readFileSync(path.join(root, p), "utf8");
let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log("ok - " + name);
};

const screen = read(
  "android/app/src/main/java/com/musicfusion/app/ui/RadioScreen.kt");
const radio = read(
  "android/app/src/main/java/com/musicfusion/app/radio/Radio.kt");
const vm = read(
  "android/app/src/main/java/com/musicfusion/app/ui/viewmodel/" +
    "RadioRecordingsViewModel.kt");

// ---------- 源码断言：校验共用口径 ----------
check("流地址校验单一实现 RadioStreamUrl",
  radio.includes("object RadioStreamUrl") &&
  screen.includes("RadioStreamUrl.isValid(trimmedUrl)") &&
  radio.includes("require(RadioStreamUrl.isValid(url))") &&
  vm.includes("RadioStreamUrl.isValid(station.streamUrl)"));
check("旧小写前缀校验已移除",
  !screen.includes('trimmedUrl.startsWith("http://")'));
check("自定义台查重-建行串行化防双行",
  radio.includes("customMutex.withLock"));
check("导入单条不合法跳过不中断整批",
  radio.includes("if (!RadioStreamUrl.isValid(url)) return@forEach"));
check("PLS 空 Title 回落地址/无效 File 丢弃",
  radio.includes("titles[idx]?.ifBlank { null }") &&
  radio.includes("filterValues { RadioStreamUrl.isValid(it) }"));

// ---------- 源码断言：收藏/最近/删除 ----------
check("收藏原子切换不靠旧快照",
  radio.includes("suspend fun toggleFavorite") &&
  radio.includes("database.radioStations().byId(id)?.isFavorite"));
check("删除电台先确认且按 id 查当前列表",
  screen.includes("pendingDeleteStationId") &&
  screen.includes('Text("删除电台")') &&
  screen.includes("将同时移出最近播放") &&
  !screen.includes("onClick = { onRemoveStation(station) }"));
check("最近播放 LazyRow 带 key 且去重防撞 key",
  // fix37：最近播放先经页眉搜索过滤 visibleRecent
  screen.includes("visibleRecent.distinctBy { it.id }") &&
  screen.includes("key = { it.id }"));
check("最近播放三态标记与台列表一致",
  (screen.match(/playbackError != null -> "⚠ "/g) || []).length >= 2);

// ---------- 源码断言：播放/暂停/错误/睡眠 ----------
check("同台同地址重播不重连、暂停续播到直播边缘",
  radio.includes("current?.id == station.id") &&
  radio.includes("player.seekToDefaultPosition()"));
check("流结束/出错可重试而非假继续播放",
  radio.includes("Player.STATE_ENDED") &&
  radio.includes("player.prepare()") &&
  screen.includes('"重试播放"'));
check("录制回放错误文案与电台流分开",
  radio.includes("录制回放失败：文件不可达或格式不支持"));
check("睡眠定时非正取消且上限 24 小时",
  radio.includes("minutes == null || minutes <= 0") &&
  radio.includes("coerceAtMost(24 * 60)"));
check("睡眠档位 LazyRow 带 key",
  screen.includes('key = { "sleep-$it" }') &&
  screen.includes('item(key = "sleep-cancel")'));

// ---------- 源码断言：录制入口/VM 竞态 ----------
check("有效录制台行内标记与录制区一致且可预选",
  screen.includes("val recordTarget =") &&
  screen.includes("recordTarget?.id == station.id") &&
  !screen.includes("enabled = recordingsState.serverConnected,\n" +
    "                                onClick = { recordStationId"));
check("刷新代次守卫丢弃迟到旧列表",
  vm.includes("refreshGeneration") &&
  vm.includes("if (generation != refreshGeneration) return@onSuccess"));
check("轮询静默刷新不清操作消息",
  vm.includes("refreshInternal(silent = true)") &&
  vm.includes("message = if (silent) it.message else null"));
check("离页后创建完成不重启轮询",
  vm.includes("if (entered) startPolling()") &&
  vm.includes("if (!entered || pollJob?.isActive == true) return"));
check("录制创建客户端校验时长与流地址",
  vm.includes("durationMinutes !in 1..360") &&
  vm.includes("该电台流地址不合法，无法录制"));
check("录制行 key(id) 且删除按 id 查",
  screen.includes("key(recording.id)") &&
  screen.includes("pendingDeleteId"));
check("定时录制严格日期解析不静默改日",
  screen.includes("ResolverStyle.STRICT") &&
  screen.includes('"uuuu-MM-dd HH:mm"'));

// ---------- 源码断言：空态/key/TV 焦点 ----------
check("空态与录制区 item 带 key 不丢区内状态",
  screen.includes('item(key = "radio-empty")') &&
  screen.includes('item(key = "radio-recordings")') &&
  screen.includes("暂无电台：添加自定义流地址") &&
  screen.includes("暂无收藏台：点台名旁的「☆ 收藏」"));
check("全部按钮走 TV 焦点描边包装",
  screen.includes("private fun RadioTextButton") &&
  screen.includes("onFocusChanged { focused = it.isFocused }") &&
  // 除包装内层外不应再有裸 TextButton 调用
  (screen.match(/(?<!Radio)TextButton\(/g) || []).length === 1);
check("旋钮左右键有无障碍描述",
  screen.includes('contentDescription = "上一个收藏台"') &&
  screen.includes('contentDescription = "下一个收藏台"'));
check("长台名不挤操作按钮（weight+省略）",
  screen.includes("Column(modifier = Modifier.weight(1f))") &&
  screen.includes("TextOverflow.Ellipsis"));

// ---------- 纯逻辑镜像：流地址校验（与 RadioStreamUrl 同规则） ----------
function isValidRadioStreamUrl(raw) {
  const url = raw.trim();
  if (!url || /\s/.test(url)) return false;
  const schemeEnd = url.indexOf("://");
  if (schemeEnd <= 0) return false;
  const scheme = url.substring(0, schemeEnd).toLowerCase();
  if (scheme !== "http" && scheme !== "https") return false;
  const authority = url.substring(schemeEnd + 3)
    .split("/")[0].split("?")[0].split("#")[0];
  const hostPort = authority.substring(authority.lastIndexOf("@") + 1);
  if (!hostPort) return false;
  let host, port = null;
  if (hostPort.startsWith("[")) {
    const close = hostPort.indexOf("]");
    if (close <= 1) return false;
    host = hostPort.substring(1, close);
    const rest = hostPort.substring(close + 1);
    if (rest && !rest.startsWith(":")) return false;
    if (rest === ":") return false;
    port = rest ? rest.substring(1) : null;
  } else {
    host = hostPort.split(":")[0];
    port = hostPort.includes(":")
      ? hostPort.substring(hostPort.indexOf(":") + 1) : null;
  }
  if (!host) return false;
  if (port !== null) {
    if (!/^\d+$/.test(port)) return false;
    const n = Number(port);
    if (n < 1 || n > 65535) return false;
  }
  return true;
}
const urlCases = [
  ["https://example.com/stream.mp3", true],
  ["http://radio.example.com:8080/live", true],
  ["HTTP://EXAMPLE.COM/live", true],          // 大写 scheme 合法
  ["  https://example.com/s  ", true],        // 首尾空格 trim
  ["https://user:pass@example.com/s", true],
  ["http://[::1]:8080/s", true],
  ["http://", false],                          // 无主机名（旧口径放行）
  ["http:///path", false],
  ["http://a b/stream", false],                // 地址内空格
  ["https://example.com/a b", false],
  ["http://host:abc/s", false],                // 非数字端口
  ["http://host:0/s", false],
  ["http://host:65536/s", false],
  ["http://host:/s", false],
  ["rtsp://example.com/s", false],
  ["example.com/s", false],
  ["", false],
  ["   ", false],
];
for (const [url, expected] of urlCases) {
  check(`流地址校验 ${JSON.stringify(url)} -> ${expected}`,
    isValidRadioStreamUrl(url) === expected);
}

// ---------- 纯逻辑镜像：最近播放（RadioRecentLogic） ----------
const MAX = 20;
const sanitize = (ids) =>
  [...new Set(ids.map((i) => i.trim()).filter(Boolean))].slice(0, MAX);
const pushRecent = (ids, id) =>
  id.trim() ? sanitize([id, ...ids]) : sanitize(ids);
let recent = [];
for (let i = 1; i <= 25; i++) recent = pushRecent(recent, "s" + i);
check("最近播放上限 20 且最近在前",
  recent.length === 20 && recent[0] === "s25" && recent[19] === "s6");
recent = pushRecent(recent, "s10");
check("重播移到最前不重复",
  recent[0] === "s10" && recent.filter((i) => i === "s10").length === 1);
check("空 id 不入最近播放",
  pushRecent(recent, "  ").join() === recent.join());

// ---------- 纯逻辑镜像：刷新代次 + 静默保消息 ----------
class RecordingsModel {
  constructor() {
    this.generation = 0;
    this.recordings = [];
    this.message = null;
  }
  beginRefresh() { return ++this.generation; }
  applyRefresh(gen, list, silent) {
    if (gen !== this.generation) return "discarded";
    this.recordings = [...new Map(list.map((r) => [r.id, r])).values()];
    if (!silent) this.message = null;
    return "applied";
  }
  localCreate(rec) {
    this.generation++; // 在途旧刷新作废
    this.recordings = [rec, ...this.recordings.filter((r) => r.id !== rec.id)];
    this.message = "开始录制：" + rec.id;
  }
}
const m = new RecordingsModel();
const staleGen = m.beginRefresh();       // 轮询请求先发出
m.localCreate({ id: "r1" });             // 创建先完成
check("迟到旧列表不抹掉刚建录制",
  m.applyRefresh(staleGen, [], true) === "discarded" &&
  m.recordings.length === 1 && m.recordings[0].id === "r1");
const pollGen = m.beginRefresh();
check("轮询静默刷新保留操作消息",
  m.applyRefresh(pollGen, [{ id: "r1" }, { id: "r1" }], true) === "applied" &&
  m.message === "开始录制：r1" && m.recordings.length === 1);
const manualGen = m.beginRefresh();
m.applyRefresh(manualGen, [{ id: "r1" }], false);
check("手动刷新清消息", m.message === null);

console.log(`radio-screen-verify: ${passed} checks passed`);
