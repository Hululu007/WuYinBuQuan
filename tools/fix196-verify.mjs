import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.82"')&&read("android/app/build.gradle.kts").includes("?: 582000"),"v0.5.17/548000");
ok(read("server/src/version.ts").includes('"0.5.82"')&&read("server/src/version.ts").includes('"fix262"'),"期望服务器 v0.5.17");
ok(read("docs/decisions.md").includes("fix196（v0.5.16"),"decisions 记录");
const ps=read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
// 标题改名：面板标题 + 顶栏图标 contentDescription 同步，旧名在代码中清零
ok(ps.includes('"可视化特效自定义",'),"面板标题「可视化特效自定义」");
ok(ps.includes('contentDescription = "播放界面功能开关"'),"顶栏图标无障碍同名");
ok(!ps.includes("可视化与界面自定义"),"旧标题在 PlayerScreen 清零");
// 顺序：按播放详情页从上到下 动态背景→播放封面→歌词展现特效→音频可视化→进度条样式
const panel=read("android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt");
const order=["设置图标特效","背景特效","封面样式","封面特效","歌词展现特效","音频可视化","进度条样式（形状）","进度条样式（动态）","进度条样式（滑块）"];
let prev=-1;
for(const label of order){
  const idx=label==="背景特效"?panel.indexOf('"背景特效"'):panel.indexOf(`CustomizeCategoryHeader(\n                    tokens, "${label}"`);
  ok(idx>prev,`面板顺序含且递增：${label}`);
  prev=idx;
}
// 只改标题与顺序：各设置项选项/回调不变
for(const token of ["VisualizerEffect.BARS","VisualizerEffect.WAVE","VisualizerEffect.CIRCULAR","CoverStyle.entries","LyricEffect.entries","ProgressStyle.entries","ProgressDynamic.entries","ProgressThumbStyle.entries","onDynamicBackgroundChange","pickVisualizerEffect(null)"]){
  ok(panel.includes(token),`设置项保留 ${token}`);
}
// fix195 编译修复：matchParentSize 是 BoxScope 成员扩展，ControlHintOverlay 须 BoxScope 接收者
ok(ps.includes("private fun BoxScope.ControlHintOverlay("),"ControlHintOverlay BoxScope 接收者");
ok(ps.includes("import androidx.compose.foundation.layout.BoxScope"),"BoxScope import");
ok(ps.includes("Modifier.matchParentSize()"),"浮层保持 matchParentSize 不占尺寸");
console.log(`fix196-verify ${n} 项全过`);
