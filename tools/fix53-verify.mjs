import { readFileSync } from "node:fs";
const k = readFileSync("android/app/src/main/java/com/musicfusion/app/ui/KaraokeScreen.kt","utf8");
let n=0; const ok=(c,m)=>{ if(!c) throw new Error(m); n++; };
ok(!k.includes("background(tokens.background)"),"no outer Box background");
ok(k.includes("Arrangement.spacedBy(tokens.itemSpacing)"),"itemSpacing like other pages");
ok(!k.includes("spacedBy(tokens.sectionSpacing)"),"no sectionSpacing blank");
ok(k.includes("padding(tokens.screenPadding)"),"screenPadding unified");
console.log(`fix53-verify ${n} checks passed`);
