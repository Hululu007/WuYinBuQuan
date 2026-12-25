#!/usr/bin/env node
/** fix109：推荐卡片精简（用户 2026-12-25 19:01 拍板）。
 * 推荐歌单卡只留封面+印戳+标题，作者/播放量/歌曲数移详情页；
 * MV 卡只留歌手，榜单卡去掉简介副行（详情已有简介）；
 * 继续听卡首数是核心信息，明确排除保留。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.28"') && gradle.includes("?: 428000"),
  "version 0.4.28/428000");
const discover = read(
  "android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
const playlistCard = discover.slice(
  discover.indexOf("private fun PlaylistCard"),
  discover.indexOf("private fun MvRecommendCard"));
ok(!playlistCard.includes("playCountText") &&
   playlistCard.includes("SourceStampCard") &&
   playlistCard.includes("card.title"),
  "歌单卡只留标题+印戳，无作者/播放量底行");
const mvCard = discover.slice(
  discover.indexOf("private fun MvRecommendCard"),
  discover.indexOf("private fun ChartCard"));
ok(mvCard.includes("card.artistText") &&
   !mvCard.includes("card.playCountText") &&
   mvCard.includes("card.durationText"),
  "MV卡只留歌手+时长徽标，无播放量/插件名底行");
const chartCard = discover.slice(
  discover.indexOf("private fun ChartCard"),
  discover.indexOf("private fun androidx.compose.foundation.lazy"));
ok(!chartCard.includes("subtitle") &&
   chartCard.includes("card.chartTitle"),
  "榜单卡只留榜名+印戳，无简介副行");
ok(discover.includes("entry.subtitle"),
  "继续听卡首数保留（明确排除）");
ok(discover.includes("val metaText: String? = null"),
  "详情数据带 metaText（无数据不占位）");
const detail = read(
  "android/app/src/main/java/com/musicfusion/app/ui/CollectionDetailScreen.kt");
ok(detail.includes("detail.metaText") &&
   detail.includes("detail.description"),
  "详情页显示作者/播放量统计与简介");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/" +
  "viewmodel/DiscoverViewModel.kt");
ok(vm.includes("sheet.author") && vm.includes("sheet.playCountText") &&
   vm.includes("sheet.trackCount") && vm.includes("metaText = d.metaText"),
  "歌单详情组装作者/播放/共N首，失败重试保留");
ok(!vm.includes("subtitle"),
  "榜单缓存/卡片不再带 subtitle");
const adapters = read(
  "android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt");
ok(adapters.includes('o.optStringOrNull("author")') &&
   adapters.includes('o.optStringOrNull("creator")'),
  "插件歌单作者字段解析");
const rec = read(
  "android/app/src/main/java/com/musicfusion/app/ui/RecognitionScreen.kt");
ok(rec.includes("0xFF7EE0C3") && rec.includes("0xFF8AB8FF") &&
   rec.includes("size(172.dp)") && rec.includes("RecShazamIcon(\n                    64.dp") ||
   rec.includes("64.dp, if (matching)"),
  "识曲页原型色值+172光球+64图标");
ok(rec.includes("3.5f to (10f to 14f)") &&
   rec.includes("11.5f to (4.5f to 19.5f)"),
  "i-shazam 路径原样移植");
ok(rec.includes("正在聆听周围的音乐…") && rec.includes("取消识别") &&
   rec.includes("已采集音频片段") && rec.includes("再识一首"),
  "聆听/识别中三步/再识一首文案与原型一致");
ok(rec.includes("repeat(24)") && rec.includes("暂未识别"),
  "24根波形条；未配置结果明示不伪造");
const stamp = read(
  "android/app/src/main/java/com/musicfusion/app/ui/SourceStamp.kt");
ok(stamp.includes("topInsetDp") && stamp.includes("displayLabel") &&
   stamp.includes("alpha(0.95f)") &&
   stamp.includes("tokens.card.copy(alpha = 0.88f)"),
  "印戳防裁切上内缩+长名截断缩字+不透明衬底");
ok(!stamp.includes("alpha(0.65f)"),
  "旧低透明度水印去除（全部列表共用组件一处覆盖）");
ok(discover.includes("private fun PluginFilterDropdown") &&
   discover.includes("plugins = onlinePluginNames") &&
   discover.includes("state.scope == DiscoverScope.ONLINE"),
  "搜索子分类改下拉+搜索定位，仅在线范围显示");
ok(!discover.includes("items(onlinePluginNames)"),
  "搜索页横滑 chips 长排已去掉");
const player = read(
  "android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
ok((player.match(/PlayerTitleBlock\(/g) || []).length === 4 &&
   player.includes("alignByBaseline") &&
   player.includes("state.sourceLabel"),
  "歌名歌手同行居中基线对齐，来源音质下一行，三处共用");
ok(!player.includes('"${state.artistText} · ${state.sourceLabel}"'),
  "旧歌手·来源同行拆分");
ok(!player.includes("centered = false") &&
   (player.match(/centered = true/g) || []).length >= 6,
  "播放详情歌词行+搜索歌词胶囊居中，歌词全屏一致");
console.log(`fix109-verify ${n}/${n} 通过`);
