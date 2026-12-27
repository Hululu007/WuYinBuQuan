import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.14"')&&read("android/app/build.gradle.kts").includes("?: 514000"),"v0.5.14/514000");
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
ok(read("server/src/version.ts").includes('"0.5.14"')&&read("server/src/version.ts").includes('"fix194"'),"期望服务器 v0.5.14");
ok(read("docs/decisions.md").includes("fix194（v0.5.14"),"decisions 记录");
console.log(`fix194-verify ${n} 项全过`);
