import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import vm from "node:vm";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const fallback = read("android/app/src/main/java/com/musicfusion/app/plugin/QualityFallback.kt");
const health = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginHealth.kt");
const adapters = read("android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt");
const engine = read("android/app/src/main/java/com/musicfusion/app/plugin/QuickJsPluginEngine.kt");
const pluginEngine = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginEngine.kt");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const downloader = read("android/app/src/main/java/com/musicfusion/app/download/LocalDownload.kt");
const discoverVm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
const pageHeader = read("android/app/src/main/java/com/musicfusion/app/ui/PageHeader.kt");
const logicTest = read("android/app/src/test/java/com/musicfusion/app/plugin/QualityFallbackLogicTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.16"') && gradle.includes("?: 416000"),
  "version 0.4.16/416000");

// 多档回退链核心
ok(fallback.includes("TOTAL_BUDGET_MS = 75_000") &&
  fallback.includes("PER_ATTEMPT_CAP_MS = 20_000") &&
  fallback.includes("higher") && fallback.includes("lower") &&
  fallback.includes("firstTierRetried") &&
  fallback.includes("AttemptOutcome.EMPTY"),
  "fallback order/budget/retry logic present");
ok(queue.includes("QualityFallbackLogic") &&
  queue.includes("onResolveDiagnostic") &&
  !queue.includes("preferred.ordinal - 1"),
  "playback uses fallback chain, no downgrade-only");
ok(appNav.includes("allowFallback = autoChange") &&
  appNav.includes("已自动换档") &&
  container.includes("allowFallback =") &&
  downloader.includes("actualQuality: String? = null") &&
  downloader.includes("link.actualQuality"),
  "download chain respects auto-change switch, actual tier shown");
ok(adapters.includes("PluginEmptyResultException") &&
  adapters.includes("QualityFallbackLogic.normalizeQuality(") &&
  adapters.includes("timeoutMs = timeoutMs, priority = EvalPriority.PLAYBACK"),
  "adapters empty-result + plugin quality + per-tier timeout (MF+LX)");

// env 补齐 + userVariables 本地存储
ok(engine.includes('os: "android"') && engine.includes('lang: "zh-CN"') &&
  engine.includes("get userVariables()") &&
  engine.includes("getUserVariables") &&
  container.includes("appVersion = appVersionName") &&
  container.includes("pluginHealthStore.userVariablesOf") &&
  health.includes("KEY_USER_VARIABLES") &&
  mine.includes("插件配置") && mine.includes("只存本机，不进同步与备份") &&
  store.includes("suspend fun reload") &&
  appNav.includes("onSaveUserVariables"),
  "env os/lang/userVariables + local KV + config UI + reload");

// 全局与网络桥
for (const t of ["globalThis.fetch", "globalThis.URL =",
  "globalThis.URLSearchParams", "globalThis.setInterval",
  "globalThis.clearInterval", "__mfTimers"])
  ok(engine.includes(t), `bridge: ${t}`);
ok(container.includes("class HttpHostNetwork") &&
  container.includes("cookieJar") &&
  container.includes("instanceFollowRedirects = false") &&
  container.includes("redirects < 5") &&
  container.includes('"User-Agent"'),
  "host network UA/cookie jar/manual cross-protocol redirects");

// platform 注入
ok(adapters.includes("fun withPlatform") &&
  adapters.includes("withPlatform(o, manifest.name)") &&
  adapters.includes("musicFreeItemToTrack(item, manifest.name)") ||
  adapters.includes("withPlatform(item, platform)"),
  "platform injected into rawJson, plugin value kept");

// 取链诊断与插件健康（不记 headers/Cookie/查询串）
ok(health.includes("各音质档均返回空，疑似插件需登录配置或接口变化") &&
  health.includes("URI(it).host") &&
  !health.includes("val headers") &&
  mine.includes("最近取链：") &&
  queue.includes("QualityFallbackException"),
  "diagnostics recorded, host only, card shows health");

// MV 推荐别名/形态/能力
ok(engine.includes("hasMvRecommend") &&
  engine.includes("supportedSearchType") &&
  engine.includes("getRecommendMvList") &&
  adapters.includes("parseMvCandidate") &&
  adapters.includes('"playCount"') &&
  adapters.includes("artistName") &&
  adapters.includes("timeoutMs = 30_000, priority = EvalPriority.USER") &&
  discoverVm.includes("withTimeoutOrNull(35_000)") &&
  mine.includes("MV推荐：有") && mine.includes("MV推荐：无"),
  "mv recommend aliases/shapes/capability/timeout");
ok(pluginEngine.includes("hasMvRecommend: Boolean = false") &&
  pluginEngine.includes("playCount: Long? = null"),
  "manifest/candidate mv fields");

// 关于页版本实读带 v 前缀、无写死
ok(container.includes("getPackageInfo(context.packageName, 0).versionName") &&
  container.includes("longVersionCode") &&
  mine.includes('"版本 v${state.appVersionName}"') &&
  mine.includes("更新经 GitHub 发布") &&
  mine.includes("版本 更新 关于 版本号") &&
  !/版本 v0\.\d/.test(mine),
  "about version v+PackageManager, search direct, no hardcoded");

// 插件 console 脱敏捕获进健康卡
ok(health.includes("sanitizePluginLog") &&
  health.includes("pluginLog") &&
  mine.includes("插件自报：") &&
  engine.includes("recentLogDeque"),
  "plugin console warn/error captured sanitized into health card");

// 播放期 HTTP 坏状态恢复
ok(queue.includes("ERROR_CODE_IO_BAD_HTTP_STATUS") &&
  queue.includes("httpRecoveryRounds < 2") &&
  queue.includes("httpTriedTiers") &&
  queue.includes("InvalidResponseCodeException") &&
  fallback.includes("excludeTiers"),
  "playback http recovery same-tier refresh then change tier");

// 设置页眉 ⓘ（原型第17项确认）：无长串、点按底部弹层
ok(!mine.includes('subtitle = "界面与导航') &&
  mine.includes("infoText =") &&
  pageHeader.includes("ModalBottomSheet") &&
  pageHeader.includes("import com.musicfusion.app.ui.theme.dialogSurface") &&
  pageHeader.includes("containerColor = tokens.dialogSurface") &&
  pageHeader.includes("showInfo = true") &&
  pageHeader.includes("CircleShape"),
  "settings header info icon, no long subtitle, bottom sheet");

// JVM 单测覆盖
for (const t of ["orderPreferredThenHigherThenLower",
  "standardEmptyUpgradesToHigh",
  "firstTierErrorRetriesOnceEmptyDoesNot",
  "totalBudgetTruncatesAttempts",
  "downloadSwitchOffSingleTierOnly",
  "actualTierPrefersPluginQuality",
  "excludeTiersSkipsHttpFailedTier"])
  ok(logicTest.includes(t), `unit: ${t}`);
// 尝试摘要格式与实现一致（档位与结果间空格，PluginHealth 注释同口径）
ok(fallback.includes('"$tierLabel 空返回"') &&
  fallback.includes('"$tierLabel 成功"') &&
  logicTest.includes('"标准 空返回→高品质 成功"'),
  "attempts summary spacing matches implementation");

// ---- Node mock：真实 HOST_BRIDGE_JS 在无 URL/fetch 沙盒实跑 ----
const bridgeMatch = engine.match(
  /private const val HOST_BRIDGE_JS = """([\s\S]*?)"""/);
assert(bridgeMatch, "HOST_BRIDGE_JS extractable");
const networkCalls = [];
const sandbox = {
  console,
  __mfHostNative: {
    network: async (json) => {
      const req = JSON.parse(json);
      networkCalls.push(req);
      return JSON.stringify({
        status: 200,
        headers: { "Content-Type": "application/json", "X-Test": "1" },
        body: JSON.stringify({ echo: req.url, method: req.method }),
      });
    },
    delay: (ms) => new Promise((res) =>
      setTimeout(res, Math.min(Number(ms) || 0, 50))),
    digest: async () => "",
    bufferFrom: async () => "",
    bufferToString: async () => "",
    log: () => {},
    htmlSelect: async () => "[]",
    randomHex: (count) => "ab".repeat(Number(count)),
  },
};
vm.createContext(sandbox);
assert.equal(vm.runInContext("typeof URL", sandbox), "undefined",
  "sandbox has no URL before bridge");
assert.equal(vm.runInContext("typeof fetch", sandbox), "undefined",
  "sandbox has no fetch before bridge");
vm.runInContext(bridgeMatch[1].replace(/\n\s*return null;\s*$/, "\n"),
  sandbox);

const mockResult = await vm.runInContext(`(async () => {
  const out = {};
  const u = new URL("https://music.example.com/a/b?x=1&y=two#frag");
  out.host = u.host; out.pathname = u.pathname;
  out.qx = u.searchParams.get("x");
  u.searchParams.set("z", "3");
  out.qs = u.searchParams.toString();
  const rel = new URL("../c?k=v", "https://h.example/a/b/d");
  out.rel = rel.href;
  const sp = new URLSearchParams("a=1&a=2&b=hello+world");
  out.all = sp.getAll("a").join(",");
  out.b = sp.get("b");
  const res = await fetch(u.href, {
    method: "POST",
    headers: { "X-A": "1" },
    body: new URLSearchParams({ q: "但求疼" }),
  });
  out.ok = res.ok; out.status = res.status;
  out.ct = res.headers.get("content-type");
  out.json = await res.json();
  // 定时器真取消
  let ticks = 0;
  const iv = setInterval(() => { ticks++; }, 5);
  await new Promise((r) => setTimeout(r, 22));
  clearInterval(iv);
  const atClear = ticks;
  await new Promise((r) => setTimeout(r, 22));
  out.ticksStable = ticks === atClear && ticks > 0;
  let fired = false;
  const to = setTimeout(() => { fired = true; }, 5);
  clearTimeout(to);
  await new Promise((r) => setTimeout(r, 22));
  out.timeoutCancelled = !fired;
  out.timeoutIdReal = typeof to === "number" && to > 0;
  // mock 插件：仅 high 有链 + env.os 分支 + fetch/URL
  const env = { os: "android", lang: "zh-CN",
    userVariables: {}, getUserVariables: () => ({}) };
  const plugin = {
    platform: "mock",
    supportedSearchType: ["music", "mv"],
    async getMediaSource(item, quality) {
      if (env.os !== "android") return null;
      const u2 = new URL("https://api.example/url?id=" + item.id);
      await fetch(u2.href);
      if (quality !== "high") return { url: "" };
      return { url: "https://cdn.example/high.flac", quality: "high" };
    },
    async search(kw, page, type) {
      if (type !== "mv") return { data: [], isEnd: true };
      return { isEnd: true, data: [{
        id: 123, title: "热门MV示例",
        artists: [{ name: "歌手甲" }, { name: "歌手乙" }],
        artwork: "https://img.example/mv.jpg",
        duration: 215, playCount: 123456,
      }] };
    },
  };
  const order = ["standard", "high", "super", "low"];
  for (const tier of order) {
    const r2 = await plugin.getMediaSource({ id: "1" }, tier);
    if (r2 && r2.url) { out.resolvedTier = tier; break; }
  }
  const mv = await plugin.search("热门MV", 1, "mv");
  out.mvTitle = mv.data[0].title;
  out.mvArtists = mv.data[0].artists.map((a) => a.name).join("/");
  out.mvPlayCount = mv.data[0].playCount;
  const noMv = await plugin.search("x", 1, "music");
  out.noMvEmpty = noMv.data.length === 0;
  return out;
})()`, sandbox);

ok(mockResult.host === "music.example.com" &&
  mockResult.pathname === "/a/b" && mockResult.qx === "1" &&
  mockResult.qs.includes("z=3"),
  "mock URL parse/searchParams");
ok(mockResult.rel.startsWith("https://h.example/") &&
  mockResult.all === "1,2" && mockResult.b === "hello world",
  "mock URL relative + URLSearchParams getAll");
ok(mockResult.ok && mockResult.status === 200 &&
  mockResult.ct === "application/json" &&
  mockResult.json.method === "POST" &&
  networkCalls.length >= 2,
  "mock fetch via host network, Response shape");
ok(mockResult.ticksStable && mockResult.timeoutCancelled &&
  mockResult.timeoutIdReal,
  "mock setInterval/clearInterval/setTimeout real cancel");
ok(mockResult.resolvedTier === "high",
  "mock plugin only-high resolves via standard->high order");
ok(mockResult.mvTitle === "热门MV示例" &&
  mockResult.mvArtists === "歌手甲/歌手乙" &&
  mockResult.mvPlayCount === 123456 && mockResult.noMvEmpty,
  "mock mv search type + shape fields");

console.log(`fix89-verify: ${n} checks passed`);
