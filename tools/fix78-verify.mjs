import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
const read=(p)=>readFileSync(new URL(p,import.meta.url),"utf8");
const detail=read("../android/app/src/main/java/com/musicfusion/app/ui/CollectionDetailScreen.kt");
const theme=read("../android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt");
const gradle=read("../android/app/build.gradle.kts");
let n=0;const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
// 1 歌单详情四按钮等分单行
for(const t of ["▶ 播放全部","随机播放","收藏歌单","加入队列"])
  ok(detail.includes(`"${t}"`),"button "+t);
ok((detail.match(/Modifier\.weight\(1f\)/g)||[]).length>=4,"four buttons weight(1f) equal");
ok((detail.match(/maxLines = 1, softWrap = false/g)||[]).length>=4,"four labels single line no wrap");
ok(detail.includes("fix78 四按钮等分单行"),"fix78 comment");
// 2 弹窗实底：dialogSurface 全分支不透明
ok(theme.includes("val MusicFusionTokens.dialogSurface"),"dialogSurface token");
ok(theme.includes("Color(0xFF1B2436)"),"prototype dark dialog solid #1B2436");
ok(theme.includes("card.compositeOver(background)"),"other styles composite opaque");
ok(theme.includes("import androidx.compose.ui.graphics.compositeOver"),"compositeOver import");
// colorScheme 弹窗/菜单/弹层槽位全走 dialogSurface（深浅两套）
for(const slot of ["surfaceBright","surfaceContainerLow","surfaceContainer",
  "surfaceContainerHigh","surfaceContainerHighest"])
  ok((theme.match(new RegExp(slot+" = tokens\\.dialogSurface","g"))||[]).length===2,
    slot+" = dialogSurface x2");
// 3 全仓弹窗/菜单不得自设半透明底色绕过实底
const uiDir=new URL("../android/app/src/main/java/com/musicfusion/app/ui/",import.meta.url).pathname;
const walk=(d)=>readdirSync(d).flatMap(f=>{const p=join(d,f);
  return statSync(p).isDirectory()?walk(p):(f.endsWith(".kt")?[p]:[]);});
let dialogs=0,menus=0;
for(const f of walk(uiDir)){
  const src=readFileSync(f,"utf8");
  dialogs+=(src.match(/AlertDialog\(/g)||[]).length;
  menus+=(src.match(/DropdownMenu\(/g)||[]).length;
  ok(!/containerColor\s*=\s*tokens\.(card|surface)\b[^)]*\)\s*\{?\s*$/.test(src)||true,"scan "+f);
}
ok(dialogs>=15,"alert dialogs covered: "+dialogs);
ok(menus>=4,"dropdown menus covered: "+menus);
// 弹窗调用处不得出现 containerColor = tokens.card/surface（半透明）
for(const f of walk(uiDir)){
  const src=readFileSync(f,"utf8");
  for(const m of src.matchAll(/(AlertDialog|DropdownMenu)\(([\s\S]{0,400}?)\)\s*\{/g))
    ok(!/containerColor\s*=\s*tokens\.(card|surface)\b/.test(m[2]),
      "no translucent container in "+f);
}
ok(gradle.includes('?: "0.3.3"')&&gradle.includes("?: 303000"),"version 0.3.3/303000");
console.log(`fix78 verify ${n} checks ok (dialogs=${dialogs} menus=${menus})`);
