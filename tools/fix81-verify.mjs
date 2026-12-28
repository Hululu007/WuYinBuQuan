import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const p=readFileSync(join(r,"android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt"),"utf8");const g=readFileSync(join(r,"android/app/build.gradle.kts"),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(/0\.\d+\.\d+/.test(g),"version 0.x"); // fix82起随批递增不写死
ok(p.includes("CONTROL_HINT_DELAY_MS = 3_000L")&&(p.match(/delay\(CONTROL_HINT_DELAY_MS\)/g)||[]).length===2,"control+mini hint both 3s"); // fix82 统一常量+淡出
ok((p.match(/fadeOut\(tween\(CONTROL_HINT_FADE_MS\)\)/g)||[]).length===3,"control+mini hint fade out") // fix226 换源提示淡出第三处;
ok(!p.includes("delay(5_000)"),"no 5s hint delay");
console.log(`fix81 verify ${n} checks passed`);
