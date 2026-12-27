#!/usr/bin/env node
/** fix48 播放回归断言：取链挂起不永久卡死插件/界面。
 * 真机：fix47 后搜索/歌单详情/榜单详情点歌停在「正在取链」0:00。
 * 根因面：eval 超时锁移交无限等待 deferred，残留 JS 永不回调则
 * evalMutex 永占，该插件后续全部排队干等（等锁上限曾达 40s）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, "..", "android/app/src/main/java/com/musicfusion/app");
const read = (p) => readFileSync(join(app, p), "utf8");
const engine = read("plugin/QuickJsPluginEngine.kt");
const queue = read("player/PlaybackQueue.kt");
let passed = 0;
const check = (n, c) => { assert(c, n); passed++; console.log(`ok - ${n}`); };
check("锁移交宽限封顶不毒化下一来源(fix145取链500ms)", engine.includes("priority >= 10 -> 500")&&engine.includes("else -> 3_000"));
check("超宽限强制放锁", engine.includes("plugin eval abandoned") &&
  engine.includes("evalUnlock()"));
check("等锁上限30s不误杀慢网络取链", engine.includes("minOf(timeoutMs + 20_000, 30_000)"));
check("无无限等锁旧写法", !engine.includes("withTimeout(timeoutMs + 20_000) { evalMutex.lock() }"));
check("单来源取链总超时55s大于内层总和", queue.includes("RESOLVE_TIMEOUT_MS = 70_000L") &&
  queue.includes("withTimeoutOrNull(RESOLVE_TIMEOUT_MS)"));
check("取链超时有可见报错", queue.includes("取链超时，请重试或换源"));
check("取链失败仍上报不静默跳歌", queue.includes("onAllSourcesFailed"));
// NAS 去重（同批）
const server = readFileSync(join(here, "..", "server/src/index.ts"), "utf8");
const dedup = readFileSync(join(here, "..", "server/src/dedup.ts"), "utf8");
const syncMgr = read("sync/SyncManager.kt");
check("判重三级口径", dedup.includes("title-artist-duration") &&
  dedup.includes("4000") && dedup.includes("hashFile"));
check("下载前判重不建任务", server.includes("duplicate: true") &&
  server.includes("nasDedupCandidates()"));
check("入库哈希兜底删重复文件", server.includes("曲库已存在相同文件") &&
  server.includes("content_hash"));
check("存量清理接口dryRun默认", server.includes("/api/admin/dedup-cleanup") &&
  server.includes("dedupCleanup(dryRun)"));
check("客户端已存在提示", syncMgr.includes("duplicate:") &&
  read("ui/AppNav.kt").includes("NAS 曲库已存在，未重复下载"));

const adapters = read("plugin/Adapters.kt");
check("播放直链http升https防cleartext拦截", adapters.includes('"https://" + url.removePrefix("http://")'));
check("播放器错误详情透传不吞", queue.includes("errorCodeName"));
console.log(`playback fix48 verify ${passed} checks passed`);
// fix54 取链优先级
check("取链eval高优先级插队", adapters.includes("priority = EvalPriority.PLAYBACK") && engine.includes("evalLock(priority)"));
check("歌词eval中优先级不被后台饿死", adapters.includes("timeoutMs = 20_000, priority = EvalPriority.LYRIC") && adapters.includes("const val BACKGROUND = -5"));
check("取链单档预算下发容插件多次请求（fix89回退链封顶）", adapters.includes("timeoutMs = timeoutMs, priority = EvalPriority.PLAYBACK"));
check("外层取链70s大于内层", queue.includes("RESOLVE_TIMEOUT_MS = 70_000L"));
