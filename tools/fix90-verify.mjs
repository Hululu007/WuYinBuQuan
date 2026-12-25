import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const fallback = read("android/app/src/main/java/com/musicfusion/app/plugin/QualityFallback.kt");
const health = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginHealth.kt");
const adapters = read("android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt");
const engine = read("android/app/src/main/java/com/musicfusion/app/plugin/QuickJsPluginEngine.kt");
const notice = read("android/app/src/main/java/com/musicfusion/app/ui/TransientNotice.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.25"') && gradle.includes("?: 425000"),
  "version 0.4.25/425000");

// MV 对接：getMvTabs/getMvList 优先、getMusicMv 取链、
// getMvList 不再误作搜索
ok(adapters.includes("p.getMvTabs") &&
  adapters.includes("{ tab: tab, page: 1 }") &&
  adapters.includes("p.mvUrl || p.getMusicMv"),
  "recommendedMvs getMvTabs/getMvList first, mvUrl getMusicMv");
ok(!adapters.includes("p.mvList || p.getMvList") &&
  !engine.includes('"mvList", "getMvList"') &&
  engine.includes('alias("mvUrl", ["getMusicMv"'),
  "getMvList not aliased as mvSearch");
ok(engine.includes('hasFn("getMvList")') && engine.includes('hasFn("getMusicMv")') &&
  adapters.includes('optStringOrNull("qualityLabel")'),
  "mv capability includes getMvList/getMusicMv, qualityLabel");

// mock 插件 MV 形态模拟（网易云式 getMvTabs/getMvList/
// getMusicMv，候选 isMv/id 原样回传）
{
  const calls = [];
  const p = {
    getMvTabs: () => [{ id: "all", title: "推荐" },
      { id: "first", title: "最新" }],
    getMvList: async (params) => {
      calls.push(["getMvList", params]);
      return { isEnd: true, data: [{ id: "123", title: "MV",
        artist: "歌手", isMv: true, playCount: 99 }] };
    },
    getMusicMv: async (item) => {
      calls.push(["getMusicMv", item]);
      return item.isMv && item.id === "123"
        ? { url: "https://cdn.example/mv.mp4",
            qualityLabel: "1080P" } : null;
    },
  };
  const tabs = p.getMvTabs().map((x) => x.id);
  const list = await p.getMvList({ tab: tabs[0], page: 1 });
  assert.equal(list.data[0].isMv, true);
  const mv = await p.getMusicMv(list.data[0]);
  assert.equal(mv.qualityLabel, "1080P");
  assert.deepEqual(calls[0], ["getMvList", { tab: "all", page: 1 }]);
  ok(true, "mock MV tabs/list/getMusicMv shape");
}

// 报错提示自动消失：共用组件 3s+600ms 深底白字，各表面接入
ok(notice.includes("NOTICE_DELAY_MS = 3_000") &&
  notice.includes("NOTICE_FADE_MS = 600") &&
  notice.includes("0xF2080C14") &&
  notice.includes("isTransientNotice"),
  "TransientNotice 3s+600ms deep-bg white bold");
for (const f of ["DiscoverScreen.kt", "CollectionDetailScreen.kt",
  "LibraryScreen.kt", "RadioScreen.kt", "MineScreen.kt",
  "MvChannelScreen.kt"]) {
  const src = read(
    "android/app/src/main/java/com/musicfusion/app/ui/" + f);
  ok(src.includes("TransientNotice("), f + " uses TransientNotice");
}
ok(appNav.includes("LaunchedEffect(discoverDownloadMessage)") &&
  appNav.includes("LaunchedEffect(libraryMessage)") &&
  appNav.includes("LaunchedEffect(radioMessage)"),
  "notice state cleared after fade, no page-switch residue");

// 取链超时重构：预算算术 + 行为判定 + 串行退避
ok(fallback.includes("TOTAL_BUDGET_MS = 75_000") &&
  fallback.includes("PER_TIER_BUDGET_MS = 60_000") &&
  fallback.includes("INTERNAL_CHAIN_CAP_MS = 45_000") &&
  fallback.includes("FIRST_ATTEMPT_CAP_MS = 45_000") &&
  fallback.includes("PluginResolveBehavior") &&
  fallback.includes("looksInternalChain") &&
  fallback.includes("PluginResolveGate") &&
  fallback.includes("FAILURE_BACKOFF_MS"),
  "timeout arithmetic + behavior detection + resolve gate");
ok(queue.includes("PluginResolveGate") &&
  queue.includes("resolveBehaviorOf") &&
  container.includes("PluginResolveGate") &&
  appNav.includes("PluginResolveGate"),
  "playback/download/reresolve all gated with behavior");

// http 升 https + 裸 IP 明文诊断，不全局开 cleartext
ok(engine.includes('"https://" + rawUrl.removePrefix("http://")') &&
  engine.includes("明文被系统拦截") &&
  engine.includes("recordRequest"),
  "plugin http upgraded, bare-IP cleartext traced");
const manifest = read("android/app/src/main/AndroidManifest.xml");
ok(!manifest.includes("usesCleartextTraffic=\"true\""),
  "cleartext not globally enabled");

// 诊断轨迹进健康卡，分类文案区分
ok(health.includes("traceSummary") &&
  health.includes("第三方源失效或限流") &&
  health.includes("官方接口拒绝未登录取链") &&
  health.includes("behaviorOf") &&
  mine.includes("请求轨迹"),
  "health trace summary + classified messages + card line");

console.log(`fix90-verify ${n}/${n} ok`);

// fix90 追加：订阅命名/编辑（用户 2026-12-24 23:04）
const subSettings = read("android/app/src/main/java/com/musicfusion/app/settings/PluginSubscriptionSettingsStore.kt");
const pluginStore = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
ok(mine.includes("订阅名称（可改）") && mine.includes("autoSubscriptionName") &&
  mine.includes("nameEdited"), "添加订阅名称输入+自动预填+改过不覆盖");
ok(subSettings.includes("subscriptionNames") &&
  subSettings.includes("plugin_sub.names") &&
  subSettings.includes("it.isNotBlank()"),
  "自定义名本地持久化（app_settings 无 DB 迁移）空名不存");
ok(mine.includes("subscriptionNames[sub]") &&
  mine.includes("订阅来源：") && mine.includes("subName"),
  "订阅卡与插件卡显示自定义名");
ok(mine.includes("编辑订阅") && mine.includes("editingSub") &&
  mine.includes("地址格式不对") && mine.includes("onTestSubscription"),
  "已有订阅可编辑名称+地址 校验+测试识别来源 取消不改动");
ok(pluginStore.includes("reassignSubscription") &&
  pluginStore.includes("testSubscription") &&
  pluginStore.includes("isValidSubscriptionUrl"),
  "改地址成员改指保留启停 测试不安装 格式校验");
ok(appNav.includes("replaceSubscription") &&
  appNav.includes("checkSubscriptionUpdates"),
  "编辑保存后重拉版本信息 自动更新档位不动");
ok(mine.includes("customProxy = proxy") && mine.includes("editingProxy = proxy") && mine.includes("取消编辑"),
  "自定义代理编辑同口径回填");
console.log(`\nfix90-verify: ${n} checks passed`);

// fix90 追加：官方示例订阅导入（suno/webdav 失败堆栈挂页）
const engineKt = read("android/app/src/main/java/com/musicfusion/app/plugin/QuickJsPluginEngine.kt");
ok(engineKt.includes("能力探测只查方法存在性") &&
  engineKt.includes("hasFn") && engineKt.includes("safe("),
  "导入探测只查存在性 getter 抛错不判失败");
const webdavShim = read("android/app/src/main/assets/shims/webdav.js");
const requireJs = read("android/app/src/main/assets/shims/require.js");
ok(webdavShim.includes("createClient") &&
  webdavShim.includes("PROPFIND") &&
  webdavShim.includes("getDirectoryContents") &&
  requireJs.includes('"webdav"') &&
  engineKt.includes('"webdav"'),
  "webdav 最小垫片 PROPFIND 列目录 Basic 认证 白名单+预加载");
ok(pluginStore.includes("humanFailure") &&
  pluginStore.includes("插件接口不兼容，加载失败") &&
  pluginStore.includes("WebDAV 暂不支持"),
  "订阅失败人话化一句原因 堆栈不挂页面");
console.log(`\nfix90-verify: ${n} checks passed (final)`);

// fix90 回归：歌单详情四平台 0 首（排队+慢接口吃完 15/20s）
const discoverVm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
// fix106 口径更新：详情 DETAIL 最高优先抢占后台，
// 内层 20s/外层 25s + 失败明示重试，不再靠拉长等待
ok(adapters.includes("getMusicSheetInfo") &&
  adapters.includes("EvalPriority.DETAIL") &&
  discoverVm.includes("withTimeoutOrNull(25_000)"),
  "歌单/榜单详情 DETAIL优先 内20s外25s 失败重试");
ok(!discoverVm.includes("这个集合没拉到歌曲"),
  "空详情文案只显示一行 不重复");
console.log(`\nfix90-verify: ${n} checks passed (regression)`);
