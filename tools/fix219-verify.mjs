/** fix219：网易云听歌/MV取链宿主归属修复。 */
import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(p,"utf8"); let n=0;
const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.75"')&&read("android/app/build.gradle.kts").includes("?: 575000"),"version");
ok(read("server/src/version.ts").includes('"0.5.75"')&&read("server/src/version.ts").includes('"fix255"'),"server");
const a=read("android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt");
ok(a.includes("fix219 插件抛错不整轮失败")&&a.includes("__error"),"playUrl兜底");
ok(a.includes('for (const qq of [$q, "480p", null])'),"mv逐档重试");
const q=read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
ok(q.includes("delay(4_000) // fix219 主源宽限"),"主源宽限");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt").includes("MV_SEARCH_TIMEOUT_MS = 35_000L"),"MV外层超时");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt").includes("fix219 直播 MV 接管先停旧音频"),"MV接管停旧音频");
console.log(`fix219-verify ${n} 项全过`);
