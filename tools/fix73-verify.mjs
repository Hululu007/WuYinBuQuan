import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(new URL(p,import.meta.url),"utf8");
const player=read("../android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const mine=read("../android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const nav=read("../android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const store=read("../android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt");
const gradle=read("../android/app/build.gradle.kts");
let n=0;const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
for(const e of ["ORIGINAL","VINYL","GRAMOPHONE","SPEAKER","DJ","GLOW","HIDDEN"]) ok(store.includes(e),"cover "+e);
ok(!store.includes("ControlBarStyle"),"fix74 whole-area skin removed");
ok(store.includes("APPEARANCE_COMBOS")&&store.includes("原型频谱")&&store.includes("复古留声机")&&store.includes("清新音响")&&store.includes("舞台打碟"),"combos");
ok(store.includes("theme.binding.")&&store.includes("applyBinding"),"binding persist+apply");
ok(player.includes("CoverEffectView(state, tokens, coverSize")&&player.includes("220.dp"),"cover original position classic"); // fix82 自适应尺寸
ok(player.includes("180.dp"),"cover original position stage"); // fix82 自适应尺寸
ok((player.match(/PlayerVisualizerStrip\(/g)||[]).length>=3,"viz strip detail+stage"); // fix75 全屏收起
ok(player.indexOf("PlayerVisualizerStrip(")<player.indexOf("PlayerControls(\n            state"),"viz above controls");
ok(!player.includes("舞台页封面下方频谱条"),"old viz position gone");
ok(!player.includes("ControlBarStyle"),"fix74 no control bar skin");
ok(mine.includes("AppearanceEditor")&&mine.includes("绑定封面")&&mine.includes("绑定可视化")&&mine.includes("绑定进度条形状")&&mine.includes("一键组合"),"settings editor");
ok(nav.includes("applyThemeWithBinding")&&nav.includes("onApplyAppearanceCombo"),"nav wiring");
ok(/0\.[2-9]\./.test(gradle),"version >=0.2");
console.log(`fix73 verify ${n} checks ok`);
