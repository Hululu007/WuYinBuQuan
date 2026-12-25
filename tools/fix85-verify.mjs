import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const screen = read(
  "android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
const vm = read(
  "android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.24"') && gradle.includes("?: 424000"),
  "version 0.4.24/424000 (fix89 bump)");

// 根因修复一：结果页点选范围按新范围真搜，不只改选中态
ok(vm.includes("val before = _state.value") &&
  vm.includes("before.searchPageOpen") &&
  vm.includes("before.hasSearched") &&
  vm.includes(") onSearch()"),
  "scope change on results page re-searches");
ok(vm.includes("DiscoverScope.LOCAL -> setOf(\"local_file\")") &&
  vm.includes("DiscoverScope.NAS -> setOf(\"nas_file\")"),
  "local/nas search only own source kinds");
ok(vm.includes("scope == com.musicfusion.app.ui.DiscoverScope.ONLINE ||"),
  "online only for online/all scope");

// 本地/NAS 空结果不叠换关键词提示（结果页明示共0条）
ok(vm.includes("本地/NAS 真实空由结果页明示"),
  "local/nas empty message owned by results page");

// 根因修复二：结果按范围过滤，本地/NAS 只列自有来源
ok(screen.includes("DiscoverScope.LOCAL -> track.sources.any") &&
  screen.includes("it.kind == BadgeKind.LOCAL_FILE"),
  "local scope lists local_file only");
ok(screen.includes("DiscoverScope.NAS -> track.sources.any") &&
  screen.includes("it.kind == BadgeKind.NAS_FILE"),
  "nas scope lists nas_file only (incl jellyfin)");
ok(screen.includes("DiscoverScope.ALL -> true"),
  "all scope aggregate unchanged");

// 在线+子分类不动（用户确认有效）
ok(screen.includes("DiscoverScope.ONLINE -> track.sources.any { src ->") &&
  screen.includes("src.kind == BadgeKind.ONLINE") &&
  screen.includes("src.label == state.searchPluginFilter") &&
  screen.includes("该插件暂无结果，换「全部插件」看看"),
  "online subfilter unchanged");
ok(screen.includes("state.scope == DiscoverScope.ONLINE &&\n            onlinePluginNames.isNotEmpty()"),
  "subfilter row only in online scope");

// 真实空文案：共0条+不拿在线充数，NAS 三态分开说
for (const text of ["本地音乐中共 0 条", "本地曲库里没有这首歌",
  "NAS曲库中共 0 条", "服务器中没有这首歌",
  "NAS曲库暂不可用：NAS服务器", "未配置，共 0 条",
  "已断开，共 0 条", "不会拿在线音乐结果充数"])
  ok(screen.includes(text), `true-empty ui ${text}`);
ok(screen.includes("NasConnectionState.CONNECTED") &&
  screen.includes("NasConnectionState.UNCONFIGURED") &&
  screen.includes("NasConnectionState.DISCONNECTED"),
  "nas empty wording by connection state");
ok(screen.includes("visibleResults.isEmpty() && !state.searching") &&
  screen.includes("state.hasSearched"),
  "empty block only after searched, not while searching");

// NAS 未连接也可点选看到暂不可用，不再置灰点不动
ok(!screen.includes("enabled = !nasUnavailable") &&
  screen.includes("onClick = { onScopeChange(scope) }") &&
  screen.includes('"NAS曲库（未连接）"'),
  "nas chip tappable when unavailable, label kept");

console.log(`fix85-verify: ${n} 项全过`);
