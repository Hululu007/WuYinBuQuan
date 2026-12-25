import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const workflow = read(".github/workflows/android.yml");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.13"') && gradle.includes("?: 413000"),
  "version 0.4.13/413000");
ok(workflow.includes("versionName"),
  "artifact 名动态读 versionName 与 APK 同名含版本");

// 计数口径：只删 subscriptionUrl 明确等于该订阅，
// sourceUrl 命中但归属不明确的保留计数
ok(store.includes("object SubscriptionDeleteLogic") &&
  store.includes("it.subscriptionUrl == subscription") &&
  store.includes("it.subscriptionUrl != subscription") &&
  store.includes("it.sourceUrl == subscription"),
  "只删归属明确插件 来源不明确保留计数");
ok(store.includes("宁可少删不可误删"),
  "多来源无法区分时最安全口径注明");
ok(store.includes("suspend fun removeSubscriptionPlugins") &&
  store.includes("for (id in plan.deleteIds) remove(id)"),
  "连带删除逐个卸载删记录");

// 弹窗：确认框、勾选默认关、计数、保留注明、收藏提醒、取消不改动
ok(mine.includes('title = { Text("删除订阅") }') &&
  mine.includes("var alsoDeletePlugins by remember(sub)") &&
  mine.includes("mutableStateOf(false)"),
  "删除确认框 勾选默认不勾");
ok(mine.includes("同时删除该订阅导入的") &&
  mine.includes("plan.deleteCount") &&
  mine.includes("enabled = plan.deleteCount > 0"),
  "勾选项带可删插件计数 无成员禁用");
ok(mine.includes("也被其他来源导入") &&
  mine.includes("plan.retainedCount"),
  "保留个数注明");
ok(mine.includes("收藏与歌单不会删除") &&
  mine.includes("重新导入插件即可恢复"),
  "收藏歌单不删 删后暂时播不了提醒");
ok(mine.includes("onDismissRequest = { deletingSub = null }") &&
  mine.includes('Text("取消")'),
  "取消/点外关闭不改动");
ok(mine.includes("subscriptionTokens =\n") &&
  mine.includes(".subscriptionTokens - sub"),
  "删订阅一并删令牌 fix91 不回归");
ok(mine.includes("if (alsoDeletePlugins &&") &&
  mine.includes("onRemoveSubscriptionPlugins(sub)"),
  "仅勾选时连带删插件 不勾只删订阅");

// AppNav 接线：删后刷新来源、结果提示
ok(appNav.includes("onRemoveSubscriptionPlugins = { sub ->") &&
  appNav.includes(".removeSubscriptionPlugins(sub)") &&
  appNav.includes(".refreshSources()"),
  "AppNav 接线 删后刷新发现页来源不留幽灵");

console.log(`fix92-verify ${n} 项通过`);
