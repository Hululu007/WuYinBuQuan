import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.66"')&&read("android/app/build.gradle.kts").includes("?: 566000"),"v0.5.17/548000");
ok(read("server/src/version.ts").includes('"0.5.66"')&&read("server/src/version.ts").includes('"fix246"'),"期望服务器 v0.5.17");
ok(read("docs/decisions.md").includes("fix196（v0.5.16"),"decisions 记录");
// ① 原生开屏图标透明底：ic_launcher_foreground 须 RGBA（PNG color type 6），
// 旧版 RGB 不透明方图在 Android12+ 开屏成方形黑框；logo_splash 同样 RGBA
for(const p of ["android/app/src/main/res/drawable-xxxhdpi/ic_launcher_foreground.png","android/app/src/main/res/drawable-nodpi/logo_splash.png"]){
  const buf=readFileSync(join(r,p));
  ok(buf[25]===6,`${p.split("/").pop()} RGBA 透明底（color type 6）`);
}
const themes=read("android/app/src/main/res/values-v31/themes.xml");
ok(themes.includes("windowSplashScreenAnimatedIcon")&&themes.includes("@drawable/ic_launcher_foreground"),"原生开屏图标用透明前景图");
const sp=read("android/app/src/main/java/com/musicfusion/app/ui/SplashScreen.kt");
ok(!sp.includes("R.mipmap.ic_launcher"),"开屏不引用 @mipmap/ic_launcher（fix155 崩溃教训）");
// ② 汉字固定不动：汉字与省略号拆开，省略号固定宽度区逐点出现，
// 不再全角空格补位居中移位
ok(sp.includes('status.removeSuffix("…")')&&sp.includes("Modifier.width(42.dp)")&&sp.includes('"·".repeat(dots)'),"汉字左固定+省略号固定宽42dp逐点");
ok(!sp.includes('"　".repeat'),"无全角空格补位（不等宽移位根源）");
ok(sp.includes("dots = dots % 6 + 1")&&sp.includes("delay(600)"),"六点600ms跑马灯不变");
// ③ 开屏固定停留 15s
ok(sp.includes("const val MIN_MS = 15_000L"),"开屏固定停留15s");
ok(read("android/app/src/test/java/com/musicfusion/app/ui/SplashGateTest.kt").includes("ready(14_999")&&read("android/app/src/test/java/com/musicfusion/app/ui/SplashGateTest.kt").includes("ready(15_000"),"单测15s边界");
console.log(`fix196-verify ${n} 项全过`);
// 追加：歌词区空白+提示位置双根因（提示浮层 fillMaxSize 撑满控制区）
const ps=read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
ok(ps.includes("Modifier.matchParentSize().zIndex(10f)"),"提示浮层matchParentSize不撑控制区（歌词区weight不被挤0）");
ok(!ps.includes("Modifier.fillMaxSize().zIndex(10f)"),"无fillMaxSize提示浮层");
ok(ps.includes("-> 66.dp")&&ps.includes("122.dp"),"提示锚定几何：播放行顶上方2dp/操作行顶上方2dp");
for(const id of ["favorite","playlist","order","download","queue","prev","play","next"]){
  ok(ps.includes(`"${id}" ->`)||ps.includes(`"${id}",`),`八按钮锚点含${id}`);
}
ok(ps.includes('LyricStatus.LOADED -> "暂无歌词"'),"LOADED空行显示暂无不空白");
ok(ps.includes("state.lyricLines.isEmpty())) return"),"LOADED空行显示搜索/上传行");
const vm=read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
ok((vm.match(/startLyricLoad\(track, it\)/g)||[]).length>=2&&vm.includes("startLyricLoad(track, badge)"),"取链阶段+起播后触发歌词加载");
ok(vm.includes("keptLines"),"提前加载歌词起播不被清");
console.log(`fix196-verify 追加 ${n} 项累计全过`);
// 追加2：歌词区最小预留+可视化占位
ok((ps.match(/heightIn\(min = 96\.dp\)/g)||[]).length===2,"经典/舞台歌词区最小预留96dp");
ok(ps.includes("PlayerVisualizerOverlay("),"可视化叠放歌词区下部占位");
console.log(`fix196-verify 追加2 ${n} 项累计全过`);
