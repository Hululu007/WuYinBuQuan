/** fix217：下拉刷新跟手+完成明示，榜单首曲预取缓存保留。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.85"') &&
  read("android/app/build.gradle.kts").includes("?: 585000"), "version 0.5.48/548000");
ok(read("server/src/version.ts").includes('"0.5.85"') &&
  read("server/src/version.ts").includes('"fix265"'), "期望服务器 v0.5.48/fix217");
const screen = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
// fix262 下拉位移跟手放大1.6倍、阈值行程缩短36dp短拉触发
ok(screen.includes("(pullDistance * 1.6f).toDp()") &&
  screen.includes(".offset(y ="),
  "下拉内容跟随手指移动");
ok(screen.includes("PULL_THRESHOLD_DP.dp.toPx()") && screen.includes("pullThresholdPx * 2.4f") &&
  screen.includes("onPreScroll"),
  "下拉阈值与可拉距离");
ok(screen.includes("discoverRefreshMessage"), "刷新完成提示显示");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
// fix261小修 完成文案纯逻辑移 DiscoverBatchLogic.refreshMessage
// （时间+三段数量/逐段换张，已是全部只对全池≤步进）
const ds217 = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(vm.includes("finishDiscoverRefresh") &&
  vm.includes("logic.refreshMessage(pools, changed, time)") &&
  ds217.includes("已重新拉取 $time") &&
  ds217.includes("歌单${pools[0]}"), "完成明示时间三段数量");
const queue = read("android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
ok(!queue.includes("if (urlCache.size > 64) urlCache.clear()") &&
  queue.includes("minByOrNull { it.value.atMs }"), "直链缓存只淘汰最旧不整表清空");
ok(queue.includes("prefetchDetailOne(tracks.first()") &&
  queue.includes("priority = true"), "榜单首曲优先预取保留");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt")
  .includes("tracks.take(20)"), "歌词预取前20行含第12首");
ok(queue.includes("补源前3个来源并行竞速") && queue.includes("delay(4_000)"),
  "远行取链失败补源竞速提前多源");
ok(queue.includes("rest.chunked"), "可见行预取恢复分片串行成功口径");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt")
  .includes("ArtistMatchLogic.strictMatch"), "补源歌手严格校验（fix243）");
ok(queue.includes("badge.trackArtists") && queue.includes("badge.trackCoverUrl"),
  "换源标题歌手封面同步实际来源");
ok(read("android/app/src/main/java/com/musicfusion/app/settings/SearchPriority.kt")
  .includes('"网易云", "酷狗", "QQ", "汽水"'),
  "默认常用6个同序恢复默认");
ok(read("android/app/src/main/java/com/musicfusion/app/plugin/QuickJsPluginEngine.kt")
  .includes('hasFn("getMvSource")'), "酷狗别名MV取链探测");
console.log(`fix217-verify ${n} 项全过`);
