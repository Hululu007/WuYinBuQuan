#!/usr/bin/env node
/** fix132：发现页设置归类。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n=0; const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m);};
const g=read("android/app/build.gradle.kts");
ok(g.includes('?: "0.4.86"')&&g.includes("?: 486000"),"version 0.4.86/486000");
ok(g.includes('archivesName.set("wuyinbuquan-v$appVersionName")'),"APK名带v");
const m=read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const order=["搜索","继续听","推荐歌单","MV歌单","榜单","最近播放"].map(x=>m.indexOf(`DiscoverSubTitle("${x}")`));
ok(order.every(x=>x>=0)&&order.every((x,i)=>i===0||x>order[i-1]),"子板块顺序搜索继续听推荐MV榜单最近");
ok(m.indexOf('DiscoverSubTitle("搜索")')<m.indexOf("FavoritePluginsEditor(")&&m.indexOf("FavoritePluginsEditor(")<m.indexOf('DiscoverSubTitle("继续听")'),"常用插件归搜索子板块");
ok(m.indexOf('DiscoverSubTitle("榜单")')<m.indexOf("ChartFavoritesEditor(")&&m.indexOf("ChartFavoritesEditor(")<m.indexOf('DiscoverSubTitle("最近播放")'),"榜单常用归榜单子板块");
ok((m.match(/CollapsibleTitle\(\s*"发现页"/g)||[]).length===1,"发现页一卡");
ok(m.includes("设置 › 界面与导航 › 发现页 › 搜索")&&m.includes("设置 › 界面与导航 › 发现页 › 榜单"),"设置搜索直达发现页子板块");
ok(m.includes("private fun DiscoverSubTitle"),"子板块标题组件");
console.log(`fix132 verify ${n} checks passed`);
