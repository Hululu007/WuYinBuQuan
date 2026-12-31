import assert from "node:assert";import{readFileSync,existsSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.81"')&&read("android/app/build.gradle.kts").includes("?: 581000"),"version 0.5.6/548000");
const ne=read("server/src/recognition-netease.ts");
ok(ne.includes("interface.music.163.com/api/music/audio/match")&&ne.includes("shazam_v2"),"网易云audio/match接口");
ok(ne.includes("takeLast3Seconds8k"),"fix248最后3秒单窗");
ok(ne.includes("parseNeteaseMatchResponse")&&ne.includes('provider: "netease"'),"结果解析标注来源");
ok(existsSync(join(r,"server/tools/vendor/afp.js"))&&existsSync(join(r,"server/tools/vendor/afp-wasm.js")),"AFP vendor在仓");
ok(read("server/tools/vendor/afp.js").includes("MIT")&&read("server/tools/vendor/afp.js").includes("LGPL"),"vendor许可标注保留");
const rec=read("server/src/recognition.ts");
ok(rec.includes('id: "netease", label: "网易云音乐"'),"providers含网易云");
ok(rec.indexOf('id: "netease"')<rec.indexOf('id: "shazam"'),"自动顺序网易云在Shazam前");
ok(rec.includes("NETEASE_RECOGNITION")&&rec.includes("autoNoExperimental"),"可关+实验开关只跳Shazam");
ok(rec.includes('"auto", "netease", "shazam", "acoustid"'),"provider校验含netease");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt").includes('"netease" to "网易云音乐"'),"设置可指定网易云");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/RecognitionScreen.kt").includes('"netease" -> "网易云音乐"'),"结果来源中文名");
ok(read("docs/decisions.md").includes("fix178"),"decisions fix178");
const perf=read("android/app/src/main/java/com/musicfusion/app/ui/PerformanceScreen.kt");
ok(perf.includes("Modifier.fillMaxSize()")&&perf.includes('item(key = "performance-search")')&&perf.includes("includeSearch = false"),"演奏页页眉固定搜索随滚 fix260");
ok(perf.includes("Modifier.weight(1f).fillMaxWidth()"),"演奏内容区占剩余空间");
for(const f of ["MvChannelScreen.kt","KaraokeScreen.kt","RadioScreen.kt","LibraryScreen.kt","MineScreen.kt","DiscoverScreen.kt"]){
  ok(read(`android/app/src/main/java/com/musicfusion/app/ui/${f}`).includes("fillMaxSize"),`${f} 占满高度页眉不移位`);
}
const mine=read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(mine.includes('"的设置项", "的设置"')&&mine.includes("听歌识别"),"设置搜索去后缀+同义词");
ok(mine.includes("terms.any"),"设置搜索分词任一命中");
ok(mine.includes('SettingsEntry("场景模式"')&&mine.includes("独立入口开发中"),"场景模式搜索命中明示向导入口");
ok(mine.includes('"场景模式选择" to listOf'),"场景模式同义词");
console.log(`fix178 verify ${n} checks passed`);
