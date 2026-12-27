#!/usr/bin/env node
/** fix133：一键备份与还原（设置一级入口，双落点+合并冲突明示）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0; const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const g = read("android/app/build.gradle.kts");
ok(g.includes('?: "0.4.92"') && g.includes("?: 492000"), "version 0.4.92/492000");
ok(g.includes('archivesName.set("wuyinbuquan-v$appVersionName")'), "APK名带v");
const m = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(m.indexOf('"新手向导"') < m.indexOf('"备份与还原"'), "备份与还原在新手向导之下设置一级");
ok(m.includes("onOneKeyBackup") && m.includes("onOneKeyRestore"), "一键备份/还原回调");
ok(m.includes('"一键备份"') && m.includes('"一键还原"'), "一键按钮文案");
ok(m.includes("高级选项（原入口保留）") && m.includes('"插件备份与还原"') && m.includes('"服务器同步"'), "高级保留原入口");
ok(m.includes('SettingsEntry("备份与还原"'), "设置搜索可达备份与还原");
const a = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(a.includes("val exportPluginBackup"), "导出逻辑共用不复制");
ok(a.includes("onExportPluginBackup = { exportPluginBackup(false) }"), "高级原入口同逻辑");
ok(a.includes("一键备份：正在同步到服务器") && a.includes("未连接服务器，仅本地加密备份"), "备份双落点未连接明示");
ok(a.includes("oneKeyRestorePending") && a.includes("本地备份已合并，正在与服务器同步"), "还原后自动同步合并");
ok(a.includes("已取消一键还原，未做任何更改"), "取消还原明示");
ok(a.includes("未连接服务器，仅本地还原"), "未连接还原明示");
console.log(`fix133 verify ${n} checks passed`);
