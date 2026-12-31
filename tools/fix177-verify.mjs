import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.81"')&&read("android/app/build.gradle.kts").includes("?: 581000"),"version 0.5.6/548000");
const voice=read("android/app/src/main/java/com/musicfusion/app/ui/VoiceSearchButton.kt");
ok(voice.includes("ACTION_RECOGNIZE_SPEECH")&&voice.includes("VoiceMicIcon(color = tokens.primary)"),"共用语音按钮绿色图标");
ok(voice.includes("if (!text.isNullOrBlank()) onResult(text)"),"取消失败不回调不清空");
const header=read("android/app/src/main/java/com/musicfusion/app/ui/PageHeader.kt");
ok(header.includes("VoiceSearchButton(prompt = searchPlaceholder)"),"PageHeader搜索框语音覆盖六页");
ok(header.includes("onSearchValueChange(text)")&&header.includes("onSearch()"),"识别填入并触发搜索");
for(const f of ["MvChannelScreen.kt","KaraokeScreen.kt","PerformanceScreen.kt","RadioScreen.kt","LibraryScreen.kt","MineScreen.kt"]){
  ok(read(`android/app/src/main/java/com/musicfusion/app/ui/${f}`).includes("searchPlaceholder"),`${f} 走PageHeader搜索框`);
}
const discover=read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok((discover.match(/VoiceSearchButton\(/g)||[]).length===2,"发现页入口+一页三态搜索框共用语音按钮");
ok(!discover.includes("private fun VoiceMicIcon"),"发现页旧私有图标已抽共用");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/MvChannelScreen.kt").includes("MV 重搜框同加语音输入"),"MV重搜框语音");
ok(read("docs/decisions.md").includes("fix177"),"decisions fix177");
console.log(`fix177 verify ${n} checks passed`);
