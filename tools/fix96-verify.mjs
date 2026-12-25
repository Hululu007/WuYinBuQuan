#!/usr/bin/env node
/** fix96：私有订阅 api.github.com 通道+超时提示静态断言。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const test = read("android/app/src/test/java/com/musicfusion/app/plugin/SubscriptionAuthLogicTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.23"') && gradle.includes("?: 423000"),
  "version 0.4.23/423000");

// raw -> api contents 转换
ok(store.includes("fun githubApiContentsUrl") &&
  store.includes('"https://api.github.com/repos/$owner/$repo"') &&
  store.includes('"/contents/$path?ref=$ref"') &&
  store.includes('"raw.githubusercontent.com"'),
  "GitHub raw 地址转 api.github.com contents 通道");
ok(store.includes("val apiUrl = if (sendAuth) githubApiContentsUrl(url) else null"),
  "只有带令牌才转 API 通道，无令牌公开订阅不变");
ok(store.includes('put("Accept", "application/vnd.github.raw+json")') &&
  store.includes('put("Authorization", "Bearer ${authToken!!.trim()}")'),
  "API 通道带 Bearer + Accept 原始内容头");
ok(store.includes("val candidates = if (sendAuth) listOf(apiUrl ?: url)") &&
  store.includes("else fetchCandidates(url, settings)"),
  "带令牌只直连一个候选，令牌不经加速代理；无令牌照常代理口径");

// 同 host/同仓才带令牌，条目同仓转换
ok(store.includes("authBaseUrl = url") &&
  store.includes("authBaseUrl = sub") &&
  store.includes("fun githubRepoOf") &&
  store.includes("repo == baseRepo"),
  "清单条目同仓才带令牌，异仓不泄露");

// 全路径一致：测试/导入/更新/检查更新都走 fetchText
ok((store.match(/fetchText\(/g) || []).length >= 7 &&
  store.includes("suspend fun testSubscription") &&
  store.includes("suspend fun importSubscription") &&
  store.includes("suspend fun checkSubscriptionUpdates") &&
  store.includes("private suspend fun updateSubscriptions"),
  "测试/导入/更新/检查更新全路径走同一 fetchText 通道");

// 失败提示区分
ok(store.includes("fun isNetworkError") &&
  store.includes("网络直连不通") &&
  store.includes("检查 VPN 是否放行本应用或稍后重试"),
  "超时/连不上提示网络直连不通查 VPN 放行");
ok(store.includes("令牌无效或无权访问该仓库") &&
  store.includes("lastStatus == 404"),
  "401/403/404 仍提示令牌/地址问题");

// 令牌不进代理 URL/日志/报错
ok(!store.includes("applyGithubProxy(proxy, apiUrl") &&
  store.includes('replace(Regex("(?i)bearer\\\\s+\\\\S+"), "Bearer ***")'),
  "令牌不进代理 URL，报错脱敏不回归");

// 单测覆盖
ok(test.includes("raw地址转api contents通道") &&
  test.includes("非raw地址不转换") &&
  test.includes("同 raw host 异仓不带令牌") &&
  test.includes("网络错误与状态错误分开判定"),
  "单测覆盖转换/不转/异仓/网络判定");

console.log(`\nfix96 verify: ${n} 项全过`);
