#!/usr/bin/env node
/** fix116：新手向导首包（用户 2026-12-25 21:44 确认原型）。
 * 六步欢迎/场景/来源/设备/主题/摘要，每步可跳过保留默认，
 * 完成/跳过落 app_settings wizard.done 不再自动弹（无迁移），
 * 设置一级可重跑，替代 fix112 无插件弹窗保留备份/本地包入口。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.20"') && gradle.includes("?: 520000"),
  "version 0.5.6/520000");
const wizard = read(
  "android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt");
for (const title of ["场景模式", "导入插件 / 订阅地址", "外观主题",
    "设备连接", "NAS / 备份还原（可选）", "配置摘要"]) {
  ok(wizard.includes(`"${title}"`), `六步含「${title}」`);
}
ok(wizard.includes("跳过本步") && wizard.includes("跳过，本地使用") &&
   wizard.includes("开始使用") && wizard.includes("上一步"),
  "每步可跳过保留默认 + 摘要开始使用");
ok(wizard.includes("登录 NAS 服务器还原") &&
   wizard.includes("云同步") && wizard.includes("下一批接入"),
  "欢迎步登录指路 NAS 设置 + 云同步下一批明示");
for (const scene of ["全功能", "听歌", "MV", "K歌", "收音机"]) {
  ok(wizard.includes(`"${scene}"`), `场景含「${scene}」`);
}
ok(/LISTEN\([\s\S]{0,200}mv = false/.test(wizard) &&
   /RADIO\([\s\S]{0,200}radio = true/.test(wizard) &&
   wizard.includes("将自动启用对应底部菜单"),
  "场景落底部菜单开关，未启用隐藏");
ok(wizard.includes("演奏写歌") && wizard.includes("PERFORMANCE_WRITE("),
  "fix124 演奏场景可选（旧未上线口径作废）");
ok(wizard.includes("填订阅地址导入") &&
   wizard.includes("批量导入本地包") &&
   wizard.includes("从备份还原") &&
   wizard.includes("settings.copy(showLocal = it)") &&
   wizard.includes("settings.copy(showNas = it)"),
  "来源步订阅指路/本地包/备份 + 本地 NAS 开关");
ok(wizard.includes("settings.copy(carAutoPlay = it)") &&
   wizard.includes("settings.copy(carAutoPause = it)") &&
   wizard.includes("默认用本机扬声器播放"),
  "设备步连接自动播放/断开自动暂停 + 都关明示本机扬声器");
ok(wizard.includes("ThemeStyle.entries") &&
   wizard.includes("ThemeMode.entries") &&
   wizard.includes("点选即时预览"),
  "主题步落现有主题设置即时预览");
ok(wizard.includes('const val WIZARD_DONE_KEY = "wizard.done"'),
  "完成标记 app_settings 键 wizard.done");
const nav = read(
  "android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("OnboardingWizardDialog(") &&
   !nav.includes("firstLaunchDismissed"),
  "向导替代 fix112 无插件弹窗");
ok(nav.includes(".observe(WIZARD_DONE_KEY)") &&
   nav.includes("AppSettingRow(WIZARD_DONE_KEY, \"1\")") &&
   nav.includes("installedPluginCount == 0"),
  "未完成且无插件自动弹，完成/跳过持久化不再弹");
ok(nav.includes("setDiscoverEnabled(scene.discover)") &&
   nav.includes("setLibraryEnabled(scene.library)") &&
   nav.includes("setMvEnabled(scene.mv)") &&
   nav.includes("setKaraokeEnabled(scene.karaoke)") &&
   nav.includes("setRadioEnabled(scene.radio)"),
  "场景五开关落 NavSettingsStore");
ok(nav.includes("localBundleLauncher.launch") &&
   nav.includes("pluginBackupImportLauncher.launch") &&
   nav.includes("highlightNasNonce++") &&
   nav.includes("highlightPluginsNonce++"),
  "复用现有 launchers + NAS/插件设置指路");
ok(nav.includes("discoverSourceSettingsStore::set") &&
   nav.includes("deviceConnectionSettingsStore::set") &&
   nav.includes("applyThemeWithBinding"),
  "复用现有 stores，不新建配置存储");
const mine = read(
  "android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes('SettingsEntry("新手向导"') &&
   mine.includes("onOpenWizard: () -> Unit") &&
   mine.includes('"场景模式 · 导入插件/订阅 · 主题 · NAS/备份可选"'),
  "设置一级新手向导重跑入口 + 搜索可达");
const db = read(
  "android/app/src/main/java/com/musicfusion/app/data/db/AppDatabase.kt");
ok(db.includes("version = 4"), "无 DB 迁移（version 仍 4）");
const test = read(
  "android/app/src/test/java/com/musicfusion/app/ui/WizardSceneTest.kt");
ok(test.includes("WizardScene.LISTEN") &&
   test.includes("fromNavRoundTripAndFallback"),
  "场景映射单测在位");
console.log(`fix116-verify ${n}/${n} 通过`);
