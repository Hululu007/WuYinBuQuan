#!/usr/bin/env node
/** fix103：插件与音源页版式分区（已保存订阅/插件清单标题+统计）。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const mine = read(
  "android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.26"') && gradle.includes("?: 426000"),
  "version 0.4.26/426000");

// 1 输入区与已保存列表分区
ok(mine.includes("HorizontalDivider(color = tokens.outline)") &&
  mine.includes('"已保存订阅（${savedSubscriptions.size}）"'),
  "已保存订阅分隔线+小标题带计数");
ok(mine.indexOf("已保存订阅（") <
  mine.indexOf("savedSubscriptions.forEach"),
  "小标题在已保存列表之前");

// 2 插件清单醒目标题+统计，同步按钮单行
ok(mine.includes('"（共 ${state.plugins.size} 个，"') &&
  mine.includes('"已启用 ${state.plugins.count { it.enabled }} 个）"'),
  "插件清单标题带共N已启用M实时统计");
ok(mine.includes("fontSize = tokens.sectionTitleSize") &&
  mine.includes('Text("同步清单", maxLines = 1)'),
  "清单标题 sectionTitleSize，同步按钮单行");
ok(mine.indexOf("（共 ${state.plugins.size}") <
  mine.indexOf("插件清单与服务端同步"),
  "标题在同步说明之前，说明降 caption 独占一行");
ok(!mine.includes('modifier = Modifier.padding(top = tokens.cardPadding),\n                    )\n                    TextButton(onClick = onSyncPlugins)'),
  "旧版说明占行挤按钮布局已移除");

// 3 板块标题层级统一
ok(mine.includes('"插件备份与还原"') &&
  mine.includes('"在线订阅地址"') &&
  mine.includes('"一键更新与自动更新"'),
  "插件备份/在线订阅/自动更新标题齐全");

// 黄金路径入口保留
ok(mine.includes("onImportSubscription(") &&
  mine.includes("onUpdateSubscription(sub)") &&
  mine.includes("deletingSub = sub") &&
  mine.includes("onTogglePlugin(plugin, it)") &&
  mine.includes("onSyncPlugins"),
  "订阅导入更新删除/插件启停/同步清单入口保留");

console.log(`fix103-verify ${n}/${n} passed`);
