#!/usr/bin/env node
/**
 * 发现页歌曲下载下拉菜单统一验证（静态断言，不编译 Android）。
 * 运行：node tools/discover-download-menu-verify.mjs
 * 覆盖：搜索结果行内「下载 ▾」DropdownMenu（与 MV 候选行内下载统一）/
 *       歌曲与 MV 分组四项齐全（本地离线 / NAS 服务器）/
 *       NAS 未连接置灰标注、提交中置灰标注 / 长按同开菜单 /
 *       旧长按 AlertDialog 弹层已移除 / AppNav 防重复提交键 +
 *       发现页内提交中/成功/失败反馈 / downloadTrack 所有出口
 *       onFinished 必回调 / 本地 MV 代码块归位 submitMvDownload
 *       （原错拼进 downloadTrack NAS 分支引用未定义变量）。
 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const ui = join(here, "..", "android/app/src/main/java/com/musicfusion/app/ui");
const discover = readFileSync(join(ui, "DiscoverScreen.kt"), "utf8");
const nav = readFileSync(join(ui, "AppNav.kt"), "utf8");

let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log(`ok - ${name}`);
};

/** 截取顶层函数体（从签名到下一个顶层 private fun / 文件尾）。 */
function fnBody(src, signature) {
  const start = src.indexOf(signature);
  assert(start >= 0, `未找到 ${signature}`);
  const rest = src.slice(start + signature.length);
  const next = rest.search(/\nprivate (suspend )?fun |\n\/\*\*/);
  return next >= 0 ? rest.slice(0, next) : rest;
}

// ---- DiscoverScreen：行内下拉菜单 ----
check("行内下载图标 + DropdownMenu(fix152)", discover.includes("TrackCardIconActions") &&
  discover.includes("DropdownMenu(") &&
  discover.includes("downloadMenuExpanded = true"));
check("长按卡片同样打开下载菜单", discover.includes("onLongClick = { downloadMenuExpanded = true }"));
// fix31 起发现页 AlertDialog 只用于继续听信息图标提示，
// 旧长按下载弹层仍须不存在（以 downloadFor/旧文案判定）
check("旧长按下载 AlertDialog 弹层已移除",
  (discover.match(/AlertDialog/g) || []).length === 3 &&
  discover.includes("showInfo") &&
  !discover.includes("downloadFor") &&
  !discover.includes('"存本机"') && !discover.includes('"存 NAS'));
check("歌曲分组两项：本地离线 / NAS 服务器", discover.includes('"下载歌曲到本地（离线）"') &&
  discover.includes('"下载歌曲到 NAS 服务器"') &&
  discover.includes("DownloadTarget.DEVICE") &&
  discover.includes("DownloadTarget.NAS"));
check("MV 分组两项保留：本地离线 / NAS 服务器", discover.includes('"下载 MV 到本地（离线）"') &&
  discover.includes('"下载 MV 到 NAS 服务器"') &&
  discover.includes("DownloadTarget.MV_LOCAL") &&
  discover.includes("DownloadTarget.MV"));
check("歌曲/MV 分组标题同菜单", discover.includes('Text("歌曲"') &&
  discover.includes('Text("MV"'));
check("NAS 未连接文案标注（歌曲+MV）",
  discover.includes('"下载歌曲到 NAS 服务器（未连接）"') &&
  discover.includes('"下载 MV 到 NAS 服务器（未连接）"'));
check("NAS 项未连接置灰、提交中置灰标注",
  discover.includes("enabled = available && !submitting") &&
  discover.includes("(!needsServer || serverConnected)") &&
  discover.includes("（提交中…）") &&
  discover.includes("inFlight = inFlight"));
check("下载反馈在发现页内展示", discover.includes("TransientNotice(") && discover.includes("state.downloadMessage") &&
  discover.includes("val downloadMessage") &&
  discover.includes("val downloadingKeys"));
check("防重复键按歌曲+目标生成", discover.includes("fun discoverDownloadKey") &&
  discover.includes("${target.name}") &&
  discover.includes("it.locator"));

// ---- AppNav：防重复 + 反馈接线 ----
check("AppNav 注入下载状态/反馈到发现页",
  nav.includes("downloadMessage = discoverDownloadMessage") &&
  nav.includes("downloadingKeys = discoverDownloadingKeys"));
check("同曲同目标在途只提示不重复提交",
  nav.includes("if (key in discoverDownloadingKeys)") &&
  nav.includes("正在提交下载，请勿重复点击"));
check("提交开始即给发现页反馈并登记在途键",
  nav.includes("discoverDownloadingKeys + key") &&
  nav.includes("正在提交下载：${track.title}"));
check("完成回调解除在途键、结果回显发现页+我的页",
  nav.includes("discoverDownloadingKeys - key") &&
  nav.includes("discoverDownloadMessage = message") &&
  nav.includes("mineMessage = message"));

const downloadTrack = fnBody(nav, "private fun downloadTrack(");
check("downloadTrack 歌曲本地/NAS 双路保留",
  downloadTrack.includes("container.downloader.enqueue") &&
  downloadTrack.includes("已加入本机下载") &&
  downloadTrack.includes("createNasDownload") &&
  downloadTrack.includes("已提交 NAS 下载入库"));
check("downloadTrack 无错拼 MV 本地块（无未定义变量引用）",
  !downloadTrack.includes("isMv = true") &&
  !downloadTrack.includes("candidate.") &&
  !downloadTrack.includes("if (local)"));
check("downloadTrack 无来源/无插件/取链失败均有反馈",
  downloadTrack.includes("该歌曲没有可下载的来源") &&
  downloadTrack.includes("该来源无在线音乐插件") &&
  downloadTrack.includes("解析下载地址失败") &&
  downloadTrack.includes("下载提交失败"));
check("downloadTrack 各出口 onFinished 必回调（拦截4+finally）",
  (downloadTrack.match(/onFinished\(\)/g) || []).length >= 5 &&
  downloadTrack.includes("finally {"));

const downloadTrackMv = fnBody(nav, "private fun downloadTrackMv(");
check("downloadTrackMv 本地/NAS 分发 + onFinished 透传",
  downloadTrackMv.includes("local = local") &&
  (downloadTrackMv.match(/onFinished\(\)/g) || []).length >= 3 &&
  downloadTrackMv.includes("未找到 MV 候选"));

const submitMv = fnBody(nav, "private suspend fun submitMvDownload(");
check("submitMvDownload 本地 MV 入本机队列（isMv）、NAS 入库保留",
  submitMv.includes("if (local)") &&
  submitMv.includes("isMv = true") &&
  submitMv.includes("已加入本机 MV 下载（离线）") &&
  submitMv.includes("createNasDownload") &&
  submitMv.indexOf("if (local)") < submitMv.indexOf("createNasDownload"));

// 括号平衡粗检（字符串模板 ${} 自平衡，注释不含失衡括号时成立）
for (const [name, src] of [["DiscoverScreen.kt", discover], ["AppNav.kt", nav]]) {
  const open = (src.match(/\{/g) || []).length;
  const close = (src.match(/\}/g) || []).length;
  check(`${name} 花括号平衡 (${open}/${close})`, open === close);
}

console.log(`\ndiscover-download-menu-verify: ${passed} checks passed`);
