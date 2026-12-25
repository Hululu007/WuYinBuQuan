#!/usr/bin/env node
/** fix104：推荐歌单全来源 + 订阅更新补齐缺失 + 结果常驻。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const adapters = read("android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt");
const engine = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginEngine.kt");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const notice = read("android/app/src/main/java/com/musicfusion/app/ui/TransientNotice.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.23"') && gradle.includes("?: 423000"),
  "version 0.4.23/423000");

// A 推荐歌单/榜单/标签升 USER，不再 BACKGROUND 等锁超时吞空
ok(!adapters.includes("priority = EvalPriority.BACKGROUND"),
  "Adapters 无 BACKGROUND 发现段");
ok((adapters.match(/timeoutMs = 15_000, priority = EvalPriority\.USER/g) || []).length >= 2,
  "榜单/标签 USER 15s");
ok(engine.includes("priority: Int = EvalPriority.USER"),
  "推荐歌单默认 USER 优先级");

// B 订阅更新补齐缺失成员
ok(store.includes("object SubscriptionUpdateLogic") &&
  store.includes("missingEntries"),
  "缺失成员纯逻辑");
ok(store.includes("val added: List<InstalledPlugin> = emptyList()"),
  "更新结果含新增计数");
ok(store.includes("settings.subscriptions.map") &&
  store.includes("hiddenSubscriptions"),
  "一键更新覆盖已保存订阅（含零成员）");
ok(store.includes("正在读取订阅清单") &&
  store.includes("plan.missing"),
  "更新先读清单定总数再逐个处理");
ok(!store.includes("清单新增插件不擅自安装"),
  "旧只更新已装口径已移除");
ok(store.includes("Semaphore(6)"),
  "补齐成员 6 路并发预取");

// 过程/结果可见：进度含新增，结果常驻点按关闭
ok(nav.includes("订阅更新完成：新增 ") &&
  nav.includes("r.added + r.updated"),
  "结果文案含新增，新增插件同步 manifest");
ok(notice.includes('!message.startsWith("订阅更新完成")') &&
  nav.includes('!msg.startsWith("订阅更新完成")'),
  "订阅结果常驻不 3 秒消失");

// 黄金路径入口保留
ok(store.includes("suspend fun importSubscription") &&
  store.includes("suspend fun updateSubscriptionPlugin") &&
  nav.includes("onUpdateAllSubscriptions"),
  "订阅导入/单插件更新/一键更新入口保留");

// 首屏加载感知 + 印戳右边缘统一
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
const screen = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
const stamp = read("android/app/src/main/java/com/musicfusion/app/ui/SourceStamp.kt");
ok(vm.includes("逐插件到达即上屏") && vm.includes("chartsLoading") &&
  vm.includes("mvsLoading"), "三段逐插件上屏+加载态");
ok(screen.includes("正在加载各平台推荐歌单") &&
  screen.includes("正在加载各平台榜单") &&
  screen.includes("正在加载各平台 MV 推荐"),
  "三段加载占位不整段隐藏");
ok(stamp.includes("TransformOrigin(1f, 0f)") &&
  stamp.includes("rotationZ = -12f"),
  "印戳旋转支点钉右上角右边缘统一");

console.log(`fix104-verify ${n}/${n} passed`);
