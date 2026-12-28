/** fix220：榜单远行主源被补源抢先误判换源修复。 */
import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(p,"utf8"); let n=0;
const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.43"')&&read("android/app/build.gradle.kts").includes("?: 543000"),"version");
ok(read("server/src/version.ts").includes('"0.5.43"')&&read("server/src/version.ts").includes('"fix223"'),"server");
const q=read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
ok(q.includes("MAIN_SOURCE_GRACE_MS = 10_000L"),"主源宽限10s");
ok(q.includes("held = outcome")&&q.includes("winner ?: held"),"补源胜出扣住等主源");
ok(q.includes("detailPrefetchAttemptAt")&&q.includes("60_000L"),"预取60s节流");
const g=read("android/app/src/main/java/com/musicfusion/app/plugin/QualityFallback.kt");
ok(g.includes("fix223 恢复 v0.5.39 成功口径"),"不取消排队者恢复成功率");
ok(g.includes("waiters[pluginId]?.remove(waiter)"),"等待者登记清理");
ok(q.includes("补源候选全部并入")&&q.includes("badges.indexOf(badge)"),"试听片段依次换补源");
console.log(`fix220-verify ${n} 项全过`);
