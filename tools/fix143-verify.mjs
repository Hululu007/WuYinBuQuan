import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
const g=read("android/app/build.gradle.kts");ok(g.includes('?: "0.4.87"')&&g.includes("?: 487000"),"内部测试版 version 0.4.87/487000");
ok(487000>455000,"versionCode 大于已交付 fix140 的 455000 可覆盖安装（fix142 的 457000 未交付）");
ok(g.includes('archivesName.set("wuyinbuquan-v$appVersionName")'),"APK名带v wuyinbuquan-v0.4.87-debug.apk");
const d=read("docs/decisions.md");ok(d.includes("fix143（合并重推·内部测试版）")&&d.includes("v0.4.56"),"decisions 记录合并定版");
console.log(`fix143 verify ${n} checks passed`);
