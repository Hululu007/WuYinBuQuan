#!/usr/bin/env node
// fix38 验证：设置层级归类 + 识曲入口 + 法律声明页 + NAS 直达弹窗。
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(root, p), "utf8");
const ui = "android/app/src/main/java/com/musicfusion/app/ui/";
const mine = read(ui + "MineScreen.kt");
const discover = read(ui + "DiscoverScreen.kt");
const nav = read(ui + "AppNav.kt");
const recognition = read(ui + "RecognitionScreen.kt");
const legal = read(ui + "LegalDisclaimer.kt");
const legalDoc = read("docs/legal-disclaimer.md");
const store = read(
  "android/app/src/main/java/com/musicfusion/app/settings/" +
    "DiscoverSourceSettingsStore.kt",
);

let failures = 0;
const check = (name, cond) => {
  console.log(`${cond ? "ok  " : "FAIL"} ${name}`);
  if (!cond) failures++;
};

// 1) 设置一级目录五类 + 子页
for (const label of ["界面与导航", "插件与音源", "曲库与存储", "播放", "关于"]) {
  check(`一级目录「${label}」`, mine.includes(`"${label}"`));
}
check("子页状态机", mine.includes("enum class SettingsPage") &&
  mine.includes("SettingsPage.UI_NAV") && mine.includes("SettingsPage.LEGAL"));
check("子页返回行", mine.includes("‹ 返回"));

// 2) 界面与导航子页：发现页（MV预览+来源）/主题与播放控制；底部菜单开关 fix182 移应用模块
check("底部菜单开关保留在应用模块", mine.includes("AppModuleOrderEditor") &&
  mine.includes("Tab.MV") && mine.includes("Tab.KARAOKE") &&
  mine.includes("Tab.RADIO"));
check("MV预览开关+持久化", mine.includes('"MV预览"') &&
  mine.includes("mvPreviewEnabled") &&
  store.includes("discover.mv_preview"));
check("发现页 MV推荐受开关控制", discover.includes("mvPreviewEnabled &&"));
check("搜索来源编辑保留", mine.includes("DiscoverSourceEditor("));
check("主题/可视化/播放控制保留", mine.includes("RecommendedThemes(") &&
  mine.includes("VisualizerSettingsEditor(") &&
  mine.includes("PlayerControlEditor("));
check("插件/备份/NAS/存储/播放设置保留", mine.includes("onImportPluginFile") &&
  mine.includes("onExportPluginBackup") && mine.includes('"NAS服务器"') &&
  mine.includes('"存储管理"') && mine.includes("DataSaverChips(") &&
  mine.includes("SleepTimerChips("));

// 3) 设置搜索跨层级标路径直达高亮
check("搜索路径标层级", mine.includes("设置 › 界面与导航") &&
  mine.includes("设置 › 关于 › 法律声明"));
check("搜索点按直达子页高亮", mine.includes("settingsPage = entry.page") &&
  mine.includes("highlightItem(entry.index)"));

// 4) 识曲入口：发现页标题行右侧波形胶囊 → 识曲界面三态，未配置不造假
check("发现页识曲胶囊", discover.includes("onOpenRecognition") &&
  discover.includes("RecognitionEntryIcon") &&
  !discover.includes('"识曲"'));
check("AppNav 接线识曲页", nav.includes("RecognitionScreen(") &&
  nav.includes("recognitionOpen"));
check("识曲真实链路+未连未配明示", recognition.includes("正在聆听") &&
  recognition.includes("识别中") &&
  recognition.includes("服务端识曲未配置") &&
  recognition.includes("未连接服务端"));

// 5) 关于：版本与更新/开源许可/法律声明；全文十条+隐私，与 docs 同步
check("关于三项", mine.includes('"版本与更新"') &&
  mine.includes('"开源许可"') && mine.includes('"法律声明"'));
for (let i = 1; i <= 10; i++) {
  check(`免责第${i}条在应用内`, legal.includes(`"${i}. `));
}
check("隐私说明独立节", legal.includes('"隐私说明"'));
check("法律全文关键句与 docs 一致",
  legal.includes("不内置任何音乐版权音源文件") &&
  legalDoc.includes("不内置任何音乐版权音源文件") &&
  legal.includes("AGPL-3.0"));

// 6) NAS 直达填写弹窗：fix76 直达设置三选一表单
check("AppNav 全局连接弹窗", nav.includes("highlightNasNonce++") &&
  mine.includes('title = { Text("配置NAS服务器") }') &&
  mine.includes("NasServerKind.entries"));
check("设置页 NAS 直达弹窗", mine.includes("showConnect = true") &&
  mine.includes("SettingsPage.LIBRARY"));
check("我的提示卡共用同入口", nav.includes("onNasStatusClick = onNasStatusClick"));

check("fix42设置提示3秒自动消失", nav.includes("LaunchedEffect(mineMessage)") &&
  nav.includes("kotlinx.coroutines.delay(3000)"));
console.log(failures ? `\n${failures} 项失败` : "\nsettings-hierarchy-verify 全过");
process.exit(failures ? 1 : 0);
