import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const p=readFileSync(join(r,"android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt"),"utf8");const g=readFileSync(join(r,"android/app/build.gradle.kts"),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(g.includes('?: "0.3.6"')&&g.includes("?: 306000"),"version 0.3.6/306000");
ok((p.match(/delay\(3_000\)/g)||[]).length===2,"control+mini hint both 3s");
ok(!p.includes("delay(5_000)"),"no 5s hint delay");
console.log(`fix81 verify ${n} checks passed`);
