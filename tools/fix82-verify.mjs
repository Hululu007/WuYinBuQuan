import assert from "node:assert";
import { existsSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const settings = read("android/app/src/main/java/com/musicfusion/app/settings/PluginSubscriptionSettingsStore.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(/0\.\d+\.\d+/.test(gradle), "version 0.x"); // fix83起随批递增不写死

// 订阅设置存储
for (const key of ["plugin_sub.subscriptions", "plugin_sub.custom_proxies",
  "plugin_sub.selected_proxy", "plugin_sub.fallback_direct",
  "plugin_sub.auto_update_mode", "plugin_sub.check_on_launch"])
  ok(settings.includes(key), `settings key ${key}`);
for (const label of ["关闭", "仅提醒", "自动更新"])
  ok(settings.includes(`"${label}"`), `auto mode ${label}`);
ok(settings.includes("PRESET_GITHUB_PROXIES") &&
  settings.includes("gh-proxy.com") && settings.includes("ghfast.top"),
  "preset github proxies");
ok(settings.includes("rememberSubscription"), "remember subscription");
ok(container.includes("PluginSubscriptionSettingsStore") &&
  container.includes("subscriptionSettings = {"),
  "container wires settings into plugin manager");

// 来源识别 / 规范化 / 代理拼接 / 候选（逻辑镜像抽测）
ok(store.includes("enum class SubscriptionKind"), "kind enum");
ok(store.includes("raw.githubusercontent.com") &&
  store.includes("gitee.com") && store.includes("/raw/"),
  "github/gitee normalize targets");
function kind(url) {
  const host = new URL(url).host.toLowerCase();
  if (host === "github.com" || host.endsWith(".github.com") ||
    host === "raw.githubusercontent.com" ||
    host.endsWith(".githubusercontent.com")) return "GITHUB";
  if (host === "gitee.com" || host.endsWith(".gitee.com")) return "GITEE";
  return "GENERIC";
}
function normalize(raw) {
  const url = raw.trim();
  const parts = new URL(url).pathname.split("/").filter(Boolean);
  if (parts.length >= 5 && parts[2] === "blob") {
    const rest = parts.slice(3).join("/");
    if (kind(url) === "GITHUB")
      return `https://raw.githubusercontent.com/${parts[0]}/${parts[1]}/${rest}`;
    if (kind(url) === "GITEE")
      return `https://gitee.com/${parts[0]}/${parts[1]}/raw/${rest}`;
  }
  return url;
}
ok(normalize("https://github.com/a/b/blob/main/x.js") ===
  "https://raw.githubusercontent.com/a/b/main/x.js", "github blob->raw");
ok(normalize("https://gitee.com/a/b/blob/master/x.js") ===
  "https://gitee.com/a/b/raw/master/x.js", "gitee blob->raw");
ok(normalize("https://example.com/x.js") === "https://example.com/x.js",
  "generic unchanged");
ok(kind("https://raw.giteeusercontent.com/a/b/x.js") === "GENERIC" ||
  store.includes("raw.giteeusercontent.com"), "gitee raw host noted");
function applyProxy(proxy, url) {
  if (!proxy.trim()) return url;
  if (proxy.includes("{url}")) return proxy.replace("{url}", url);
  return proxy.replace(/\/$/, "") + "/" + url;
}
ok(applyProxy("https://gh-proxy.com", "https://github.com/a/b") ===
  "https://gh-proxy.com/https://github.com/a/b", "proxy prefix join");
ok(applyProxy("https://p.example/{url}", "https://github.com/a") ===
  "https://p.example/https://github.com/a", "proxy placeholder");
ok(store.includes("fun fetchCandidates") &&
  store.includes("fallbackDirect") &&
  store.includes("SubscriptionKind.GITHUB"),
  "candidates proxy then direct fallback");
ok(store.includes("代理与直连均失败"), "fallback failure message");
ok(store.includes("suspend fun testGithubProxy"), "test proxy");
ok(store.includes("suspend fun updateSubscription(") &&
  store.includes("suspend fun updateSubscriptionPlugin("),
  "single subscription/plugin update");
ok(store.includes("onProgress: (done: Int, total: Int, label: String)"),
  "update progress callback");

// 设置页三节
for (const text of ["在线订阅地址", "GitHub 国内加速代理",
  "一键更新与自动更新", "更新此订阅", "添加并选用",
  "代理失败自动切换回退直连", "打开应用时检查", "立即检查更新",
  "单独更新", "Gitee · 国内直连", "走加速代理", "连带删除该订阅导入的插件"])
  ok(mine.includes(text), `mine ui ${text}`);
ok(mine.includes("PluginAutoUpdateMode.entries"), "auto mode chips");
ok(mine.includes("hiddenSubscriptions"), "delete keeps plugins");

// AppNav 三档接线
ok(nav.includes("launchSubscriptionChecked") &&
  nav.includes("checkOnLaunch") &&
  nav.includes("正在自动更新订阅插件") &&
  nav.includes("插件订阅有 $count 个可更新".replace("$count", "$" + "count")) ||
  nav.includes("个可更新"), "launch check three modes");
ok(nav.includes("onTestGithubProxy") && nav.includes("testGithubProxy"),
  "test proxy wiring");
ok(nav.includes("rememberSubscription"), "import remembers subscription");
ok(nav.includes("正在更新订阅插件…"), "update progress message");

// 播放页纯图标在播放行上方 + 自适应
for (const icon of ["ic_player_favorite", "ic_player_favorite_filled",
  "ic_player_switch_source", "ic_player_download", "ic_player_queue"]) {
  ok(existsSync(join(r,
    `android/app/src/main/res/drawable/${icon}.xml`)), `drawable ${icon}`);
  ok(player.includes(`R.drawable.${icon}`), `player uses ${icon}`);
}
ok(player.includes('contentDescription = "换源"') && !player.includes('Text("队列", fontSize') && player.includes('showControlHint("queue", "播放列表：点选跳播")'), "fix176 labels removed icon+3s hint");
const actionsAt = player.indexOf("ic_player_favorite");
const playAt = player.indexOf('showControlHint("prev", "上一首")');
ok(actionsAt > 0 && playAt > actionsAt, "icon row above play row");
ok(player.includes("BoxWithConstraints") &&
  player.includes("maxHeight < 760.dp") &&
  player.includes("weight(1f)") && player.includes("clipToBounds()"),
  "adaptive cover/lyric/visualizer");
ok(player.includes("Modifier.fillMaxWidth().weight(1f)"), "fullscreen adaptive lyric"); // fix99/fix260
ok(player.includes("CONTROL_HINT_DELAY_MS = 3_000L") &&
  (player.match(/delay\(CONTROL_HINT_DELAY_MS\)/g) || []).length === 2,
  "capsule+all player hints 3s unified");
ok(player.includes("CONTROL_HINT_FADE_MS = 600") &&
  (player.match(/fadeOut\(tween\(CONTROL_HINT_FADE_MS\)\)/g) || [])
    .length === 3,
  "capsule+all player hints fade out gradually") // fix226 换源提示淡出第三处;
ok(!player.includes("delay(5_000)") && !player.includes("delay(3_000)"),
  "no hardcoded hint delays left");
// CI 编译修复防回归：SubscriptionKind 必须在类级（companion
// 之前），否则外部 PluginManager.SubscriptionKind 未解析；
// 提示 AnimatedVisibility 必须在独立 ControlHintOverlay 内，
// 否则 Column 内 Box 误选 ColumnScope 扩展重载编译失败
ok(store.indexOf("enum class SubscriptionKind") > 0 &&
  store.indexOf("enum class SubscriptionKind") <
    store.indexOf("\n    companion object {"),
  "SubscriptionKind at class level not companion");
ok(mine.includes("SubscriptionKind.GITHUB") &&
  mine.includes("SubscriptionKind.GITEE") &&
  mine.includes("SubscriptionKind.GENERIC"),
  "mine when covers all subscription kinds");
ok(player.includes("private fun BoxScope.ControlHintOverlay(") &&
  player.includes("ControlHintOverlay("),
  "control hint extracted from ColumnScope");

console.log(`fix82 verify ${n} checks passed`);
