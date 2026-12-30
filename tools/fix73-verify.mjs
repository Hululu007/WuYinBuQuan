import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(new URL(p,import.meta.url),"utf8");
const player=read("../android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const mine=read("../android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const nav=read("../android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const store=read("../android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt");
const gradle=read("../android/app/build.gradle.kts");
let n=0;const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
for(const e of ["ORIGINAL","VINYL","GLOW","SPEAKER","HIDDEN"]) ok(store.includes(e),"cover "+e);
for(const e of ["GRAMOPHONE","老式留声机","打碟"]) ok(!store.includes(e)&&!player.includes(e)&&!mine.includes(e),"fix197 removed "+e); // fix203 音响振动补回
ok(!store.includes("ControlBarStyle"),"fix74 whole-area skin removed");
// fix258 一键组合/绑定编辑取消，旧绑定只作迁移读取
ok(!store.includes("APPEARANCE_COMBOS"),"combos removed fix258");
ok(store.includes("theme.binding."),"binding migration read kept");
ok(player.includes("CoverStyleView(state, tokens, coverSize")&&player.includes("196.dp"),"cover original position classic"); // fix82 自适应尺寸
ok(player.includes("160.dp"),"cover original position stage"); // fix82 自适应尺寸
ok((player.match(/PlayerVisualizerOverlay\(/g)||[]).length>=3,"viz strip detail+stage"); // fix75 全屏收起
ok(player.indexOf("PlayerVisualizerOverlay(")<player.indexOf("PlayerControls(\n            state"),"viz above controls");
ok(!player.includes("舞台页封面下方频谱条"),"old viz position gone");
ok(!player.includes("ControlBarStyle"),"fix74 no control bar skin");
ok(mine.includes("PlayerAppearanceEditor(")&&mine.includes("播放页外观"),"settings editor fix258");
ok(nav.includes("applyThemeBundle"),"nav wiring fix258");
ok(/0\.[2-9]\./.test(gradle),"version >=0.2");
console.log(`fix73 verify ${n} checks ok`);
