import{readFileSync}from"node:fs";const r=p=>readFileSync(new URL(p,import.meta.url),"utf8");
const s=r("../android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt"),g=r("../android/app/build.gradle.kts");let n=0;const ok=(c,m)=>{if(!c)throw Error(m);n++};
ok(s.includes("fix79 照原型"),"comment");ok(s.includes(".background(tokens.card, RoundedCornerShape(12.dp))"),"card original alpha");
ok(!s.includes("tokens.card.copy(alpha = 0.6f)"),"no grey block alpha override");
ok(s.includes(".border(1.dp, tokens.outline, RoundedCornerShape(12.dp))"),"outline");
ok((s.match(/fontSize = tokens\.captionSize, color = tokens\.(onSurfaceMuted|primary), maxLines = 1/g)||[]).length>=3,"three same size");
ok(s.includes("Arrangement.spacedBy(14.dp)")&&s.includes("verticalAlignment = Alignment.CenterVertically"),"aligned");
ok(g.includes('?: "0.3.6"')&&g.includes("?: 306000"),"version");
console.log(`fix79 verify ${n} checks ok`);
