#!/usr/bin/env node
/** fix108：常用插件拖放排序无效修复。
 * 根因：拖放行无 key()，交换顺序时位置组合使
 * pointerInput(name) 键变化、手势被取消，
 * onDragCancel 又回滚 localOrder，用户看就是拖不动。
 * 修复：三处拖放行 key() 绑定身份、取消时保存当前序、
 * 拖动行 zIndex 置顶。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.75"') && gradle.includes("?: 475000"),
  "version 0.4.75/475000");
const mine = read(
  "android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes("import androidx.compose.runtime.key"),
  "key 导入");
ok(mine.includes("localOrder.forEach { name -> key(name) {"),
  "常用插件编辑器行 key(name)（搜索常用+榜单常用共用）");
ok(mine.includes("localOrder.forEach { tab -> key(tab) {"),
  "底部菜单拖放行 key(tab) 同类修复");
ok(mine.includes("localOrder.forEach { key -> key(key) {"),
  "发现来源拖放行 key(key) 同类修复");
ok(!mine.includes("localOrder = favorites") &&
   !mine.includes("localOrder = order") &&
   !mine.includes("localOrder = settings.order"),
  "拖放取消不再回滚顺序");
ok((mine.match(/onDragCancel/g) || []).length === 3 &&
   mine.includes("save(localOrder)") &&
   mine.includes("onOrderChange(localOrder)"),
  "取消/结束均保存当前序落盘");
ok((mine.match(/\.zIndex\(if \(isDragging\) 1f else 0f\)/g) || [])
     .length === 3,
  "拖动行置顶跟随");
ok(mine.includes("常用插件（搜索优先）") &&
   mine.includes("榜单常用平台") &&
   mine.includes("恢复默认常用"),
  "勾选搜索加入恢复默认保留");
ok(mine.includes("private fun CollapsibleTitle") &&
   mine.includes('if (expanded) "▾" else "▸"'),
  "板块伸缩标题左侧按钮+标题行点按");
ok(mine.includes("expandFavPlugins") &&
   mine.includes('rememberPersistedExpand("fix135-expandFavPlugins")'),
  "常用插件默认收起且状态记住");
ok(mine.includes("expandChartFav") &&
   mine.includes("if (expandChartFav)"),
  "榜单常用默认收起");
ok(mine.includes("expandSubscription") &&
   mine.includes("expandProxy") &&
   mine.includes("expandUpdate") &&
   mine.includes("expandBackup") &&
   mine.includes("expandPluginList"),
  "订阅/代理/更新/备份/插件清单均可伸缩");
ok(mine.includes("if (expandPluginList) items(state.plugins)"),
  "插件清单收起隐藏列表");
ok(mine.includes("等 ${it.size} 个"),
  "收起显示已选摘要");
console.log(`fix108-verify ${n}/${n} 通过`);
