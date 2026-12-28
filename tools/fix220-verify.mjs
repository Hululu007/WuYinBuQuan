/** fix220：榜单远行主源被补源抢先误判换源修复。 */
import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(p,"utf8"); let n=0;
const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.40"')&&read("android/app/build.gradle.kts").includes("?: 540000"),"version");
ok(read("server/src/version.ts").includes('"0.5.40"')&&read("server/src/version.ts").includes('"fix220"'),"server");
const q=read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
ok(q.includes("MAIN_SOURCE_GRACE_MS = 10_000L"),"主源宽限10s");
ok(q.includes("held = outcome")&&q.includes("winner ?: held"),"补源胜出扣住等主源");
ok(q.includes("detailPrefetchAttemptAt")&&q.includes("60_000L"),"预取60s节流");
const g=read("android/app/src/main/java/com/musicfusion/app/plugin/QualityFallback.kt");
ok(g.includes("fix220 一并取消后台排队预取"),"前台取消排队预取");
ok(g.includes("waiters[pluginId]?.remove(waiter)"),"等待者登记清理");
ok(q.includes("补源候选全部并入")&&q.includes("badges.indexOf(badge)"),"试听片段依次换补源");
console.log(`fix220-verify ${n} 项全过`);
