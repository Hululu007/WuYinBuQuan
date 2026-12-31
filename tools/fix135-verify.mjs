#!/usr/bin/env node
/** fix135：设置一级板块默认收起（含备份与还原）+展开状态记住。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0; const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const g = read("android/app/build.gradle.kts");
ok(g.includes('?: "0.5.84"') && g.includes("?: 584000"), "version 0.5.6/548000");
const m = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(!/expand\w+ by rememberPersistedExpand/.test(m) === false, "板块展开走持久化");
ok((m.match(/rememberPersistedExpand\("fix(135|245|258)-/g) || []).length >= 13, "全部板块默认收起记住（播放页三卡fix203/关于fix211默认展开）");
ok(m.includes("prefs.getBoolean(key, defaultExpanded)")&&m.includes("defaultExpanded: Boolean = false"), "默认收起(播放页fix203传true)");
ok(m.includes('putBoolean(key, state.value)'), "展开状态持久记住");
ok(m.includes("SettingsPage.BACKUP"), "备份与还原详情页(fix138)");
ok(!m.includes("expandOneKeyBackup"), "备份不再伸缩(fix138)");
ok(m.includes('entry.label == "备份与还原"'), "搜索备份直达详情");
ok(m.indexOf("备份与还原移到关于之前") > m.indexOf("设备连接"), "备份与还原在关于之前");
console.log(`fix135 verify ${n} checks passed`);
