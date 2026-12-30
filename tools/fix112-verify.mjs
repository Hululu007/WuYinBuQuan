#!/usr/bin/env node
/** fix112：本地音源插件批量导入包（用户 2026-12-25 19:41）。
 * zip/manifest.json 一次性批量导入，逐个进度与计数，
 * 与在线订阅互补；单文件导入保留。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.72"') && gradle.includes("?: 572000"),
  "version 0.5.6/548000");
const store = read(
  "android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
ok(store.includes("suspend fun importLocalBundle(") &&
   store.includes("data class LocalBundleItem("),
  "PluginManager 本地包批量导入");
ok(/importLocalBundle[\s\S]{0,2000}importFromText\(/.test(store),
  "逐个走 importFromText（fix102 混淆识别复用）");
ok(store.includes("文件校验失败（哈希不一致）") &&
   store.includes('getInstance("SHA-256")'),
  "清单 sha256 校验");
ok(/importLocalBundle[\s\S]{0,2000}existingIds/.test(store) &&
   store.includes("onProgress(index, items.size, item.name)"),
  "已存在更新不重复 + 逐个进度回调");
ok(store.includes("suspend fun importSubscription("),
  "在线订阅导入保留不回归");
const nav = read(
  "android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("localBundleLauncher") &&
   nav.includes("readLocalBundle(context, uri)"),
  "AppNav 本地包选择器");
ok(nav.includes("ZipInputStream") &&
   nav.includes('it == "manifest.json"') &&
   nav.includes("清单 json 未内嵌脚本，请改选 zip 本地包"),
  "zip 清单解析 + json 内嵌脚本两路");
ok(nav.includes("正在批量导入本地插件…$done/$total") &&
   nav.includes("本地包导入完成：新增 "),
  "进度与新增/更新/失败汇总回显");
ok(nav.includes("pluginFileLauncher") &&
   nav.includes("launchPluginFilePicker"),
  "单文件导入（系统/MT/MP）保留兼容");
const mine = read(
  "android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes('"本地插件导入", expandLocalPlugin,') &&
   mine.includes("onImportLocalBundle"),
  "本地插件导入胶囊可收缩入口（fix243 改名）");
ok(mine.includes("批量导入本地包（zip / 清单 json）") &&
   mine.includes("单个插件文件（系统文件选择器）"),
  "批量优先 + 单文件保留");
const backup = read(
  "android/app/src/main/java/com/musicfusion/app/plugin/PluginBackup.kt");
ok(backup.includes("AES/GCM/NoPadding") &&
   backup.includes("PBKDF2WithHmacSHA256") &&
   backup.includes("wuyinbuquan-plugin-backup-encrypted"),
  "备份 AES-GCM 加密 PBKDF2 派生");
ok(backup.includes("data class PluginBackupSettings(") &&
   backup.includes("nasToken") && backup.includes("jellyfinToken"),
  "备份含订阅/NAS 令牌设置");
const wizard = read(
  "android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt");
ok(wizard.includes("从备份还原") && wizard.includes("导入插件 / 订阅地址") &&
   nav.includes("OnboardingWizardDialog"),
  "首次启动还原入口（fix116 向导替代无插件弹窗）");
ok(mine.includes("含令牌") && mine.includes("请勿公开分享"),
  "备份含令牌警告文案");
console.log(`fix112-verify ${n}/${n} 通过`);
