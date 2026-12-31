import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.84"')&&read("android/app/build.gradle.kts").includes("?: 584000"),"v0.5.17/548000");
ok(read("server/src/version.ts").includes('"0.5.84"')&&read("server/src/version.ts").includes('"fix264"'),"期望服务器 v0.5.17");
ok(read("docs/decisions.md").includes("fix197（v0.5.17"),"decisions 记录");
const ps=read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const store=read("android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt");
const mine=read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const panel=read("android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt");
// 卡片面板结构：分类标题+右侧当前值、选项卡片、选中描边打勾、恢复默认/完成
ok(read("android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt").includes("private fun CustomizeCategoryHeader("),"分类标题行组件");
ok(panel.includes("private fun CustomizeOptionCard("),"选项卡片组件");
ok(panel.includes('Text("恢复默认")')&&panel.includes('Text("完成")'),"底部恢复默认/完成");
ok(panel.includes("2.dp, tokens.onSurface, RoundedCornerShape(14.dp)"),"选中卡片描边");
for(const fn of ["CoverStylePreview","LyricEffectPreview","VisualizerPreview","ProgressStylePreview","ProgressDynamicPreview","ProgressThumbPreview"])
  ok(panel.includes(`private fun ${fn}(`),`小预览图 ${fn}`);
// 分类顺序按播放详情页从上到下
const order=["设置图标特效","背景特效","封面样式","封面特效","歌词展现特效","音频可视化","进度条样式（形状）","进度条样式（动态）","进度条样式（滑块）"];
let prev=-1;
for(const label of order){
  const idx=panel.indexOf(`"${label}"`);
  ok(idx>prev,`分类顺序含且递增：${label}`);
  prev=idx;
}
// 现有设置项一个不丢
for(const token of ["onDynamicBackgroundChange","CoverStyle.entries","LyricEffect.entries","VisualizerEffect.BARS","VisualizerEffect.WAVE","VisualizerEffect.CIRCULAR","pickVisualizerEffect(null)","ProgressStyle.entries","ProgressDynamic.entries","ProgressThumbStyle.entries"])
  ok(panel.includes(token),`设置项保留 ${token}`);
// fix203 音响振动按用户新要求补回，只禁留声机/打碟
for(const bad of ["GRAMOPHONE","CoverEffect.DJ","老式留声机","复古留声机","舞台打碟"])
  ok(!store.includes(bad)&&!ps.includes(bad)&&!mine.includes(bad),`旧特效清零 ${bad}`);
ok(store.includes('SPEAKER("音响振动")'),"fix203 音响振动补回");
ok(!mine.includes("留声机")&&!mine.includes("打碟"),"设置搜索关键词清零");
for(const e of ["CIRCLE","VINYL","TURNTABLE","SQUARE","FULLSCREEN","LYRICS_ONLY","GLOW","RIPPLE","SPECTRUM","PARTICLES","SPEAKER"])
  ok(store.includes(`${e}(`),`保留封面效果 ${e}`);
// 存量回退：读不到枚举回退默认/不绑定
ok(store.includes('dao.get(key("cover_effect"))')&&store.includes("migrateLegacyCoverEffect"),"存量封面旧值迁移不丢");
// 恢复默认口径与各 store 默认一致
for(const token of ["onDynamicBackgroundChange(false)","onCoverStyleChange(CoverStyle.SQUARE)","onLyricEffectChange(LyricEffect.SWEEP)","pickVisualizerEffect(VisualizerEffect.BARS)","progressStyle = ProgressStyle.SLIM","progressDynamic = ProgressDynamic.STATIC","thumbStyle = ProgressThumbStyle.DOT"])
  ok(panel.includes(token),`恢复默认 ${token}`);
console.log(`fix197-verify ${n} 项全过`);
