import assert from "node:assert";import{readFileSync,readdirSync,statSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
const g=read("android/app/build.gradle.kts");
ok(g.includes('?: "0.5.0"')&&g.includes("?: 500000"),"v0.5.0/500000 里程碑版");
ok(!g.includes("0.4."+"92")&&!g.includes("492"+"000"),"旧 v0.4.92 已清");
for(const p of ["README.md","docs/decisions.md"]){const t=read(p);
 ok(t.includes("v0.5.0")&&t.includes("v0.6 MV")&&t.includes("v0.10 电台")&&t.includes("v1.0 全模块齐"),p+" 里程碑路线");
 ok(t.includes("贯穿式修改")&&t.includes("主骨架功能优先"),p+" 排期原则");}
ok(read("docs/decisions.md").includes("fix178（v0.4.91"),"fix178 版本号纠正");
// 拦截同类：单测引用的 WizardScene 枚举成员必须在主源码存在（fix179 compileDebugUnitTestKotlin 根因）
const wiz=read("android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt");
const members=new Set([...wiz.matchAll(/^\s{4}([A-Z][A-Z_]+)\(/gm)].map(m=>m[1]));
ok(members.has("PERFORMANCE_WRITE")&&members.has("CUSTOM"),"场景枚举成员解析");
function walk(d){return readdirSync(join(r,d)).flatMap(x=>{const p=join(d,x);return statSync(join(r,p)).isDirectory()?walk(p):[p]})}
for(const f of walk("android/app/src/test").filter(x=>x.endsWith(".kt"))){
 for(const m of read(f).matchAll(/WizardScene\.([A-Z][A-Z_]+)/g))
  ok(members.has(m[1]),`${f} WizardScene.${m[1]} 存在`);}
const test=read("android/app/src/test/java/com/musicfusion/app/ui/WizardSceneTest.kt");
ok(!test.includes("WizardScene.PERFORMANCE.")&&test.includes("writeSongEnabled = false"),"单测同步写歌口径");
console.log(`fix180-verify ${n} 项全过`);
