#!/usr/bin/env node
/** fix95：订阅测试/编辑小修静态断言。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.21"') && gradle.includes("?: 421000"),
  "version 0.4.21/421000");

// 测试结果行内下一行 + 自动消失
ok(mine.includes("onTestSubscription: suspend") &&
  mine.includes("onTestGithubProxy: suspend") &&
  mine.includes("subTestResult?.let") &&
  mine.includes("editTestResult?.let") &&
  mine.includes("proxyTestResult?.first == proxy"),
  "订阅/编辑弹窗/代理测速结果均行内下一行显示");
ok((mine.match(/delay\(4000\)/g) || []).length >= 3 &&
  mine.includes("subTestSeq == seq") &&
  mine.includes("proxyTestSeq == seq"),
  "结果 4 秒自动消失，序号防旧结果清新结果");
ok(!appNav.includes('mineMessage = "正在测试订阅地址') &&
  !appNav.includes('mineMessage = "正在测试加速代理'),
  "测试结果不再挂页面顶部提示");

// 取消编辑
ok(mine.includes("editingProxy") &&
  mine.includes('Text("取消编辑")') &&
  mine.includes("\"保存编辑\"") &&
  mine.includes("editingProxy = proxy"),
  "代理编辑有取消编辑/保存编辑，编辑不先删原代理");
ok(mine.includes('}) { Text("取消编辑") }'),
  "订阅编辑弹窗取消改取消编辑，恢复原值不保存");

// 404 人话 + 令牌直连口径
ok(store.includes("lastStatus == 404") &&
  store.includes("Contents 只读") &&
  store.includes("wuyinbuquan-plugins.json") &&
  store.includes("不是 blob 网页链接"),
  "404 提示查 raw 清单地址与只读令牌");
ok(store.includes("val candidates = if (sendAuth) listOf(apiUrl ?: url)"),
  "带令牌强制直连不经加速代理（fix91 不回归）");

// 黄金路径不回归
ok(mine.includes("alsoDeletePlugins") &&
  mine.includes("onRemoveSubscriptionPlugins") &&
  mine.includes("onImportSubscription("),
  "删除勾选/订阅导入不回归");

console.log(`\nfix95 verify: ${n} 项全过`);
