#!/usr/bin/env node
/** fix111：插件与音源页整理（用户 2026-12-25 19:31 拍板）。
 * 仅在线订阅地址/插件清单默认展开；订阅第一项；备份改名加胶囊；
 * 导入URL合并进订阅板块双模式；导入文件胶囊。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.16"') && gradle.includes("?: 516000"),
  "version 0.5.6/516000");
const mine = read(
  "android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
// 默认展开口径
ok(mine.includes('rememberPersistedExpand("fix135-expandSubscription")') &&
   mine.includes('rememberPersistedExpand("fix135-expandPluginList")'),
  "在线订阅地址与插件清单默认收起记住(fix135)");
for (const v of ["expandFavPlugins", "expandChartFav",
  "expandProxy", "expandUpdate", "expandBackup"]) {
  ok(mine.includes('rememberPersistedExpand("fix135-' + v + '")'),
    v + " 默认收起记住");
}
ok(mine.includes('rememberPersistedExpand("fix135-expandProxy")'),
  "新默认覆盖旧伸缩状态");
// 板块顺序：订阅第一
// fix123 常用/榜单常用移界面与导航，插件页只留导入启停备份
// fix133 设置一级备份卡也有「插件备份与还原」高级入口，
// 板块顺序从插件页「在线订阅地址」起查，不被一级入口干扰
const pluginPage = mine.slice(mine.indexOf('"在线订阅地址"'));
const order = ["在线订阅地址", "GitHub 国内加速代理",
  "一键更新与自动更新", "插件备份与还原", "插件清单"]
  .map((t) => t === "插件清单"
    ? pluginPage.indexOf('"插件清单",') : pluginPage.indexOf('"' + t));
ok(order.every((i) => i >= 0) &&
   order.every((v, i) => i === 0 || order[i - 1] < v),
  "板块顺序 订阅第一/代理/更新/备份/清单（常用已移界面与导航）");
// 备份改名+胶囊卡片
ok(mine.includes('"插件备份与还原"') &&
   !mine.includes('"插件备份",'),
  "插件备份改名插件备份与还原");
ok(/插件备份与还原[\s\S]{0,400}onExportPluginBackup/.test(mine) &&
   mine.includes("onImportPluginBackup"),
  "备份导出/还原入口保留");
// 导入URL合并双模式
ok(mine.includes('"订阅清单地址"') &&
   mine.includes('"单个插件 URL"') &&
   mine.includes("singleUrlMode"),
  "订阅板块双模式切换");
ok(mine.includes("onImportPluginUrl(singlePluginUrl.trim())"),
  "单个插件URL走原导入逻辑");
ok(!mine.includes('"导入 URL"') && !mine.includes("showImport)"),
  "旧导入URL按钮与弹窗已移除");
ok(mine.includes("onImportSubscription(") &&
   mine.includes("已保存订阅（"),
  "订阅清单导入与已保存列表保留");
// 导入文件胶囊
ok(mine.includes('CollapsibleTitle(\n                        "本地音源插件", expandLocalPlugin,') &&
   mine.includes("showImportFileChooser = true"),
  "本地音源插件胶囊可收缩板块（fix182）");
// 黄金路径
ok(mine.includes("onUpdateSubscription(sub)") &&
   mine.includes("onSyncPlugins") &&
   mine.includes("if (expandPluginList) items(state.plugins)"),
  "更新此订阅/同步清单/插件列表保留");
ok(mine.includes('"插件清单",') && mine.includes("（共 ${state.plugins.size} 个，"),
  "插件清单标题行精简统计下移一行");
ok(mine.includes("收起态标题与摘要说明分两行") &&
   mine.includes("padding(start = 24.dp, top = 2.dp)"),
  "收起标题摘要两行标题不挤压");
console.log(`fix111-verify ${n}/${n} 通过`);
