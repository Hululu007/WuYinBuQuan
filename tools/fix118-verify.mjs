#!/usr/bin/env node
/** fix118：下载目录自定义（SAF + 持久授权 + 恢复默认）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.80"') && gradle.includes("?: 480000"),
  "version 0.4.80/480000");
const store = read(
  "android/app/src/main/java/com/musicfusion/app/settings/" +
  "DownloadDirSettingsStore.kt");
ok(store.includes("download.custom_dir_uri") &&
   store.includes("Download/五音不全（默认）") &&
   store.includes("clearCustom"),
  "设置存 app_settings 两键 + 恢复默认");
const dl = read(
  "android/app/src/main/java/com/musicfusion/app/download/LocalDownload.kt");
ok(dl.includes("publishToCustom") &&
   dl.includes("DocumentsContract.createDocument") &&
   dl.includes("customDirTreeUri"),
  "新下载落 SAF 自定义目录");
ok(dl.includes("publishToPublic") &&
   dl.includes("migrateLegacyDownloads"),
  "默认公共目录与存量迁移保留（不强制迁移）");
const nav = read(
  "android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("OpenDocumentTree") &&
   nav.includes("takePersistableUriPermission"),
  "SAF 选择文件夹 + 持久授权");
ok(nav.includes("scanTree"), "扫描本地合并自定义目录");
const mine = read(
  "android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes("自定义目录") && mine.includes("恢复默认") &&
   mine.includes("displayLabel"),
  "存储卡显示当前目录 + 自定义/恢复默认");
const lib = read(
  "android/app/src/main/java/com/musicfusion/app/library/LocalLibrary.kt");
ok(lib.includes("scanTree") &&
   lib.includes("buildChildDocumentsUriUsingTree"),
  "自定义树递归扫描入库");
const sm = read(
  "android/app/src/main/java/com/musicfusion/app/download/StorageManager.kt");
ok(sm.includes("DocumentsContract.deleteDocument"),
  "存储清理兼容 SAF 文档");
console.log(`fix118 verify ${n} checks passed`);
