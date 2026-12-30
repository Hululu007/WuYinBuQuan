/** fix213：fix212编译修复+本地扫描刷新+下载去重弹窗+格式纠正。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.76"') &&
  read("android/app/build.gradle.kts").includes("?: 576000"), "version 0.5.33/548000");
ok(read("server/src/version.ts").includes('"0.5.76"') &&
  read("server/src/version.ts").includes('"fix256"'), "期望服务器 v0.5.33/fix213");
const ds = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(ds.includes("androidx.compose.ui.unit.Velocity") &&
  !ds.includes("geometry.Velocity") &&
  ds.includes("override suspend fun onPreFling"),
  "Velocity为unit包签名匹配");
const lib = read("android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt");
ok(lib.includes("onLocalTabShown") && lib.includes("扫描下载目录") &&
  lib.includes("刷新列表"), "本地页扫描刷新入口+进页自动");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("scanLocalNow") && nav.includes("DIRECTORY_DOWNLOADS") &&
  nav.includes("scanDirectory(pubDir)"), "扫描默认下载目录");
ok(nav.includes("duplicatePrompt") && nav.includes("已存在这首歌") &&
  nav.includes("仍下载") && nav.includes("force: Boolean = false"),
  "下载去重弹窗取消/仍下载");
ok(nav.includes("urlExt") && nav.includes("实际文件") &&
  nav.includes('format = urlExt ?: "mp3"'), "格式按直链扩展名不假标FLAC");
const bk = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginBackup.kt");
ok(bk.includes("CURRENT_VERSION = 2") &&
  bk.includes("wuyinbuquan-plugin-backup-encrypted") &&
  bk.includes("AES/GCM/NoPadding"), "备份格式v2加密未改");
const wiz = read("android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt");
ok(wiz.includes('"场景模式", "导入插件 / 订阅地址", "外观主题"') &&
  wiz.includes('"设备连接", "NAS / 备份还原（可选）", "配置摘要"') &&
  wiz.includes("onFinish"), "向导六步顺序链路未回归");
ok(nav.includes("oneKeyBackup") && nav.includes("backupInFlight"),
  "一键备份还原入口防重保留");
console.log(`fix213-verify ${n} 项全过`);
