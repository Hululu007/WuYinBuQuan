import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(new URL(p,import.meta.url),"utf8");
const player=read("../android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const nav=read("../android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const mine=read("../android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const appearance=read("../android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt");
const icon=read("../android/app/src/main/res/drawable/ic_visualizer.xml");
const gradle=read("../android/app/build.gradle.kts");
let n=0;const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
// 1 计时与进度条同行两端，不再单独一行
ok(player.includes("计时与进度条合并一行"),"timer merged row");
ok(player.includes("padding(end = 2.dp)")&&player.includes("padding(start = 2.dp)"),"timer both ends");
ok(!player.includes("Arrangement.SpaceBetween,\n        ) {\n            Text(\n                formatMs"),"no separate timer row");
// 2 可视化按钮 K歌最右侧 + 原型圆角律动柱图标 + 面板
ok(icon.includes("strokeLineCap=\"round\"")&&icon.includes("M3.6,9.5v5"),"prototype rounded bars icon");
ok(player.includes("「K歌」标签最右侧"),"button rightmost after karaoke");
ok(player.includes("CustomizePanel")&&player.includes("可视化特效自定义"),"customize panel");
for(const t of ["音频可视化（播放控制条正上方）","播放封面（原位置不动，只换呈现）","歌词展现特效","进度条样式（形状）","进度条样式（动态）","进度条样式（滑块）"])
  ok(player.includes(t),"panel section "+t);
ok(!player.includes("onOpenVisualizer"),"no jump-to-settings visualizer");
ok(nav.includes("onVisualizerEffectChange")&&nav.includes("setLyricEffect"),"nav panel wiring");
// 歌词特效枚举+持久化+绑定+渲染
for(const e of ["SWEEP","LINE","FOCUS","GLOW","BOUNCE","PLAIN"]) {
  ok(appearance.includes(e),"lyric effect "+e);
  ok(player.includes("LyricEffect."+e),"lyric render "+e);
}
ok(appearance.includes("player.lyric_effect")&&appearance.includes("lyric_effect"),"lyric persist+binding");
ok(mine.includes("绑定歌词特效")&&mine.includes("onLyricEffectChange"),"settings lyric sync");
// 3 歌词全屏只留歌词+设置+快捷
ok(player.includes("歌词全屏只留歌词+歌词设置+播放快捷"),"fullscreen scope");
ok(player.includes("ic_seek_back_10")&&player.includes("ic_seek_forward_10")&&player.includes("ic_sleep_alarm"),"fullscreen shortcuts icons fix157");
const fs=player.slice(player.indexOf("private fun FullscreenLyricPlayer"),player.indexOf("private fun PlayerVisualizerOverlay"));
ok(!fs.includes("PlayerVisualizerOverlay(")&&!fs.includes("CoverEffectView")&&!fs.includes("CustomizePanel"),"fullscreen no cover/viz/panel");
ok(fs.includes("showActions = false"),"fullscreen no action row");
ok(/0\.\d+\.\d+/.test(gradle),"version 0.x");
console.log(`fix75 verify ${n} checks ok`);
