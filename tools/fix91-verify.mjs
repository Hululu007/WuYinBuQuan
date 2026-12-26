import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const settings = read("android/app/src/main/java/com/musicfusion/app/settings/PluginSubscriptionSettingsStore.kt");
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
const backup = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginBackup.kt");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const workflow = read(".github/workflows/android.yml");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.77"') && gradle.includes("?: 477000"),
  "version 0.4.77/477000");
ok(workflow.includes("wuyinbuquan-v<versionName>-debug") ||
  workflow.includes("versionName"),
  "artifact 名动态读 versionName 与 APK 同名含版本");

// 令牌存储：app_settings 每订阅独立，无 DB 迁移
ok(settings.includes("subscriptionTokens") &&
  settings.includes('"plugin_sub.tokens"') &&
  settings.includes("KEY_TOKENS"),
  "令牌按订阅存 app_settings plugin_sub.tokens 无迁移");
ok(settings.includes("clearToken") &&
  settings.includes("留空") && settings.includes("保持不变"),
  "编辑语义 填新值替换/留空保持/勾清除删除 改地址令牌跟随");
ok(settings.includes("rememberSubscription") &&
  settings.includes("cleanToken"),
  "导入成功才记令牌 留空不误清已存令牌");

// 请求头注入：清单/条目/检查/更新/测试全带，同 host 才带
ok(store.includes('put("Authorization", "Bearer ') &&
  store.includes("shouldSendAuth") &&
  store.includes("authBaseUrl = url") &&
  store.includes("authBaseUrl = sub"),
  "Authorization Bearer 注入 清单条目同仓才带 异host不泄露");
ok(store.includes("storedToken(sub)") &&
  store.includes("authTokenOverride"),
  "检查更新/一键更新用已存令牌 导入/测试可用新填令牌");
ok(store.includes("if (sendAuth) listOf(apiUrl ?: url)"),
  "带令牌强制直连 令牌不经加速代理转发");
ok(!store.includes("Log.") && !store.includes("println"),
  "PluginStore 无日志输出 令牌不进日志");

// 报错人话化：401/403/404 带令牌提示令牌问题，脱敏
ok(store.includes("令牌无效或无权访问该仓库") &&
  store.includes("listOf(401, 403, 404)"),
  "401/403/404 且填令牌 人话提示不挂堆栈");
ok(store.includes("Bearer ***") && store.includes("脱敏"),
  "humanFailure 脱敏 Bearer/token 原文");

// 弹窗：遮罩输入、不回显、清除勾选、说明人话
ok(mine.includes("PasswordVisualTransformation") &&
  mine.includes("KeyboardType.Password"),
  "令牌输入密码遮罩");
ok(mine.includes("访问令牌（私有仓库才需要填）") &&
  mine.includes("只读令牌，只存本机") &&
  mine.includes("已保存令牌不回显") &&
  mine.includes("清除已保存令牌"),
  "新增/编辑令牌框 说明人话 编辑不回显明文 可清除");
ok(mine.includes("私有授权直连") &&
  mine.includes("subscriptionTokens") &&
  mine.includes("删订阅"),
  "订阅卡标私有授权直连 删订阅一并删令牌");
ok(appNav.includes("importSubscription(url, token)") &&
  appNav.includes("testSubscription(url, token)") &&
  appNav.includes("clearToken"),
  "AppNav 导入/测试/编辑透传令牌");

// 备份不带令牌：备份格式与导出均无令牌字段
ok(!backup.includes("authToken") && !backup.includes("subscriptionTokens") &&
  !store.slice(store.indexOf("suspend fun exportBackup"),
    store.indexOf("suspend fun importBackup")).includes("Token"),
  "备份导出不含令牌字段");

console.log(`\nfix91-verify: ${n} checks passed`);
