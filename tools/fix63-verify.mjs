#!/usr/bin/env node
// fix63：播放页歌词兜底（搜索选词/本地上传绑定复用）+ 插件在线订阅
// （单文件/清单导入、一键更新、来源与版本对比）。静态断言 + 纯逻辑镜像。
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const here = dirname(fileURLToPath(import.meta.url));
const app = join(here, "..", "android/app/src/main/java/com/musicfusion/app");
const read = (p) => readFileSync(join(app, p), "utf8");
const player = read("ui/PlayerScreen.kt");
const vm = read("ui/viewmodel/PlayerViewModel.kt");
const nav = read("ui/AppNav.kt");
const mine = read("ui/MineScreen.kt");
const store = read("plugin/PluginStore.kt");
const backup = read("plugin/PluginBackup.kt");
const entities = read("data/db/Entities.kt");
const db = read("data/db/AppDatabase.kt");
const container = read("AppContainer.kt");
let n = 0;
const check = (name, c) => { assert(c, name); n++; console.log(`ok - ${name}`); };

// 歌词兜底 UI
check("暂无歌词两按钮", player.includes('"搜索歌词"') && player.includes('"上传本地歌词"'));
check("已有歌词小字入口", player.includes("歌词不对？"));
check("手动来源标注", player.includes("lyricSourceLabel") && player.includes("歌词 · $label"));
check("搜索弹层候选", player.includes("LyricSearchDialog") && player.includes("使用 ${cand.pluginName} 的歌词"));
check("本地文件选择器", player.includes("OpenDocument()") && player.includes("DISPLAY_NAME"));
check("三布局同入口", (player.match(/LyricFallbackActions\(state/g) || []).length >= 3);
check("AppNav接线", nav.includes("lyricPickerState") && nav.includes("uploadLyric(name, text)"));

// 歌词兜底逻辑
check("跨插件并行搜词", vm.includes("searchPlugins()") && vm.includes("PluginCapability.LYRIC") && vm.includes("awaitAll()"));
check("点选绑定", vm.includes("pickLyricCandidate") && vm.includes("手动搜索匹配"));
check("LRC解析", vm.includes("parseLocalLyricText") && vm.includes("[offset:"));
check("TXT均分", vm.includes("plain.size * 4_000L"));
check("手动绑定优先复用", vm.indexOf("getManual(lyricTrackKey(track))") < vm.indexOf("本地缓存命中"));
check("稳定键含在线locator", vm.includes('"online:${it.locator}"'));
check("绑定落app_settings", container.includes("lyric_manual:$trackKey"));

// LRC 纯逻辑镜像（与 Kotlin parseLocalLyricText 同口径抽查）
function parseLrc(text) {
  const stamp = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]/g;
  const rows = [];
  for (const line of text.split("\n")) {
    const stamps = [...line.matchAll(stamp)];
    const content = line.replace(stamp, "").trim();
    if (!stamps.length || !content) continue;
    for (const m of stamps)
      rows.push([(+m[1] * 60 + +m[2]) * 1000 + +(m[3] || "0").padEnd(3, "0"), content]);
  }
  return rows.sort((a, b) => a[0] - b[0]);
}
const rows = parseLrc("[ti:歌名]\n[00:01.50]第一行\n[00:03][00:05]重复行");
check("LRC镜像多戳排序", rows.length === 3 && rows[0][0] === 1500 && rows[2][1] === "重复行");

// 插件订阅
check("订阅导入单文件/清单", store.includes("importSubscription") && store.includes("parseSubscriptionManifest"));
check("清单形态兼容", ["plugins", "items", "list", "data"].every((k) => store.includes(`"${k}"`)));
check("相对地址解析", store.includes("URL(URL(base), raw)"));
check("一键更新全部", store.includes("updateAllSubscriptions") && mine.includes("一键更新全部"));
check("检查更新回写远程版本", store.includes("checkSubscriptionUpdates") && store.includes("persistRemoteVersion"));
check("版本对比", store.includes("compareVersions") && mine.includes("可更新 $remote"));
check("更新保留启停", store.includes("existing?.enabled ?: true") && store.includes("unloadPlugin(record.id)"));
check("订阅来源保留", store.includes("subscriptionUrl = subscriptionUrl ?: existing?.subscriptionUrl"));
check("设置订阅卡", mine.includes('"在线订阅地址"') && mine.includes('"订阅导入"')); // fix82 三节
check("进页静默检查", nav.includes("checkSubscriptionUpdates()"));
check("DB迁移加列不丢数据", db.includes("version = 3") && db.includes("MIGRATION_1_2") && entities.includes("subscription_url"));
check("备份含订阅来源", backup.includes('"subscriptionUrl"'));

// 版本比较镜像
function cmp(a, b) {
  const pa = a.replace(/^v/i, "").split(/[.\-_]/), pb = b.replace(/^v/i, "").split(/[.\-_]/);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
    const x = pa[i] ?? "0", y = pb[i] ?? "0";
    const d = /^\d+$/.test(x) && /^\d+$/.test(y) ? +x - +y : x.localeCompare(y);
    if (d) return Math.sign(d);
  }
  return 0;
}
check("版本镜像", cmp("1.6.3", "1.6.2") > 0 && cmp("v2.0", "2.0.0") === 0 && cmp("1.9", "1.10") < 0);

console.log(`fix63 verify ${n} checks passed`);
