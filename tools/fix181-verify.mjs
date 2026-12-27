import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
const g=read("android/app/build.gradle.kts");
ok(g.includes('?: "0.5.19"')&&g.includes("?: 519000"),"v0.5.2/519000");
ok(g.includes('archivesName.set("wuyinbuquan-v$appVersionName")'),"包名 wuyinbuquan-v0.5.6-debug.apk");
const mine=read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
for(const s of ['ThemePreset("原型推荐", "圆角•背景光晕", ThemeStyle.PROTOTYPE, ThemeMode.DARK)',
'ThemePreset("魔幻暗黑", "圆角•暗黑色系", ThemeStyle.ROUNDED, ThemeMode.DARK)',
'ThemePreset("清新明亮", "圆角•明亮白色", ThemeStyle.ROUNDED, ThemeMode.LIGHT)',
'ThemePreset("经典浅白", "方角•明亮白色", ThemeStyle.CLASSIC, ThemeMode.LIGHT)',
'ThemePreset("经典深黑", "方角•深黑色系", ThemeStyle.CLASSIC, ThemeMode.DARK)',
'ThemePreset("舞台沉浸", "歌词舞台 · 黑夜", ThemeStyle.STAGE, ThemeMode.DARK)'])
 ok(mine.includes(s),"预设 "+s.slice(13,17));
for(const old of ["原型主题","圆角暗黑","清新白天","经典浅色"])
 ok(!mine.includes(old),"旧名已清 "+old);
// 存量映射：风格/模式枚举名不变
const theme=read("android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt");
for(const e of ["CLASSIC","ROUNDED","PROTOTYPE","STAGE"]) ok(theme.includes(e+"("),"风格id不变 "+e);
ok(theme.includes("ClassicDarkTokens")&&theme.includes("ThemeStyle.CLASSIC -> if (dark) ClassicDarkTokens"),"经典深黑复用深黑令牌");
ok(read("docs/decisions.md").includes("fix181（v0.5.1"),"decisions 记录");
const health=read("server/src/index.ts");
ok(health.includes("version: SERVER_VERSION")&&health.includes("commit: SERVER_COMMIT")&&health.includes("buildTime: SERVER_BUILD_TIME"),"health 自报版本");
ok(read("server/src/version.ts").includes('"0.5.19"')&&read("server/src/version.ts").includes('"fix199"'),"服务器版本常量");
ok(read("server/Dockerfile").includes("ARG SERVER_COMMIT"),"构建注入 commit");
ok(read("android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt").includes("还没更新到 v"),"App 未更新明示先别测");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt").includes("serverVersionLabel"),"NAS 卡显示服务器版本");
console.log(`fix181-verify ${n} 项全过`);
