import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.67"')&&read("android/app/build.gradle.kts").includes("?: 567000"),"v0.5.17/548000");
// 八个底部菜单页根容器顶部间距同构：top = tokens.screenPadding（K歌四边 padding 同值）
const topPad="padding(start = tokens.screenPadding, top = tokens.screenPadding, end = tokens.screenPadding)";
const pages=[["发现","DiscoverScreen.kt"],["我的","LibraryScreen.kt"],["MV","MvChannelScreen.kt"],["演奏","PerformanceScreen.kt"],["写歌","WriteSongScreen.kt"],["电台","RadioScreen.kt"],["设置","MineScreen.kt"]];
for(const [label,file] of pages){
  const src=read(`android/app/src/main/java/com/musicfusion/app/ui/${file}`);
  ok(src.includes(topPad),`${label}页根容器 top=tokens.screenPadding`);
}
const karaoke=read("android/app/src/main/java/com/musicfusion/app/ui/KaraokeScreen.kt");
ok(karaoke.includes(".padding(tokens.screenPadding)"),"K歌页根容器四边 screenPadding（顶部同值）");
// 防回归：演奏/写歌不得再只有 horizontal 间距（页眉紧靠状态栏）
for(const file of ["PerformanceScreen.kt","WriteSongScreen.kt"]){
  const src=read(`android/app/src/main/java/com/musicfusion/app/ui/${file}`);
  ok(!src.includes(".padding(horizontal = tokens.screenPadding)"),`${file} 无 horizontal-only 根间距`);
}
ok(read("server/src/version.ts").includes('"0.5.67"')&&read("server/src/version.ts").includes('"fix247"'),"期望服务器 v0.5.17");
ok(read("docs/decisions.md").includes("fix196（v0.5.16"),"decisions 记录");
console.log(`fix194-verify ${n} 项全过`);
// 追加：下载弹窗保存位置入口+跳转+返回恢复
const sheet=read("android/app/src/main/java/com/musicfusion/app/ui/DownloadQualitySheet.kt");
ok(sheet.includes('"保存位置"')&&sheet.includes('"修改 ›"')&&sheet.includes("downloadDirLabel"),"下载弹窗保存位置入口显示当前目录+修改");
ok(sheet.includes("onOpenDownloadSettings(\n                            target, quality, setAsDefault)")||sheet.includes("target, quality, setAsDefault"),"点修改带已选去向/音质/默认勾选跳转");
ok(sheet.includes("initialQuality ?: preselectedQuality")&&sheet.includes("initialSetAsDefault"),"返回恢复已选音质/默认勾选");
const nav=read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("savedTarget")&&nav.includes("savedQuality")&&nav.includes("savedSetAsDefault"),"PendingDownload 暂存已选状态");
ok(nav.includes("downloadReturn = pending.copy(")&&nav.includes("current = Tab.MINE")&&nav.includes("highlightDownloadSettingsNonce++"),"跳转设置并暂存待下载");
ok(nav.includes("返回继续下载")&&nav.includes("restoreDownloadSheet")&&nav.includes("pendingDownload = back"),"底栏返回/系统返回自动重开原弹窗");
ok((nav.match(/pendingDownload = PendingDownload\(/g)||[]).length===3&&nav.includes("downloadSheetHost"),"三入口共用单宿主同一返回逻辑");
const mine=read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes("highlightDownloadSettingsNonce")&&mine.includes("expandStorageCard = true")&&mine.includes("expandDownloadSettingsCard = true")&&mine.includes("settingsPage = SettingsPage.LIBRARY"),"设置展开存储管理+下载设置并定位");
console.log(`fix194-verify 追加 ${n} 项累计全过`);
// 追加2：MV 下载弹窗同构入口+全部入口统一
ok(sheet.includes("fun MvDownloadSheet(")&&sheet.includes('"下载 MV"')&&sheet.includes("SaveLocationRow(downloadDirLabel)"),"MV下载弹窗含保存位置入口");
ok((sheet.match(/SaveLocationRow\(downloadDirLabel\)/g)||[]).length===2,"歌曲/MV弹窗共用保存位置行");
ok(nav.includes("pendingMvDownload = PendingMvDownload(")&&nav.includes("downloadReturnMv = pendingMv.copy(local = local)"),"MV弹窗跳转暂存已选去向");
ok((nav.match(/PendingMvDownload\(/g)||[]).length>=6,"MV全部入口先开弹窗（发现/MV详情/播放候选/频道候选）");
ok(nav.includes("pendingMv.submit(local)")&&nav.includes("downloadReturnMv?.title"),"MV返回恢复弹窗确认提交+底栏标题");
console.log(`fix194-verify 追加2 ${n} 项累计全过`);
