#!/usr/bin/env node
/** fix101：列表来源印戳官方主色 + 右上角对齐标题避让。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const ui = "android/app/src/main/java/com/musicfusion/app/ui/";
const gradle = read("android/app/build.gradle.kts");
const stamp = read(ui + "SourceStamp.kt");
const discover = read(ui + "DiscoverScreen.kt");
const library = read(ui + "LibraryScreen.kt");
const collection = read(ui + "CollectionDetailScreen.kt");
const karaoke = read(ui + "KaraokeScreen.kt");
const mvChannel = read(ui + "MvChannelScreen.kt");
const mvDetail = read(ui + "MvDetailScreen.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.24"') && gradle.includes("?: 424000"),
  "version 0.4.24/424000");

// 2026-12-25 用户拍板色表
for (const [name, hex] of [
  ["NETEASE_RED", "0xFFD33A31"], ["QQ_YELLOW", "0xFFC99700"],
  ["QISHUI_GREEN", "0xFF00A86B"], ["YINYUETAI_LIME", "0xFF7AC70C"],
  ["KUGOU_BLUE", "0xFF1E88E5"], ["KUWO_ORANGE", "0xFFFF7A00"],
  ["MIGU_PINK", "0xFFFF2E7E"], ["BILIBILI_PURPLE", "0xFF8E44AD"],
  ["LOCAL_TEAL", "0xFF00838F"], ["NAS_INDIGO", "0xFF3F51B5"],
  ["ONLINE_GREY", "0xFF78909C"],
]) ok(stamp.includes(`${name} = ${hex}`), `色表 ${name}=${hex}`);

// 关键词映射（汽水绿非紫、B站紫咪咕粉红区分）
ok(stamp.includes('"汽水" in name -> QISHUI_GREEN') &&
  stamp.includes('"qq" in lower -> QQ_YELLOW') &&
  stamp.includes('"b站" in lower') &&
  stamp.includes("BILIBILI_PURPLE") &&
  stamp.includes('"咪咕" in name -> MIGU_PINK'),
  "关键词映射：QQ黄/汽水绿/B站紫/咪咕粉红");
ok(!stamp.includes("tokens.primary"),
  "印戳不再全走主题主色（全绿回归根除）");
ok(stamp.includes("fallbackPalette") &&
  stamp.includes("name.hashCode()"),
  "其他插件哈希备用色板同名恒定");

// 标题避让：全部行表面逐处预留右距
ok(discover.includes("sourceStampReserve(\n                                stampLabels"),
  "搜索结果行标题避让印戳");
ok(discover.includes("sourceLabels[row.id].orEmpty())"),
  "最近播放/推荐紧凑行标题避让印戳");
ok(discover.includes("sourceStampReserve(card.pluginName)"),
  "榜单大卡标题避让印戳");
ok(collection.includes("sourceStampReserve(") &&
  collection.includes("track.sources.map { it.label }"),
  "歌单详情行标题避让印戳");
ok((library.match(/sourceStampReserve\(stampLabel\)/g) || []).length >= 3,
  "本地/NAS/Jellyfin 行标题避让印戳");
ok(karaoke.includes("sourceStampReserve(\n                                        result.pluginName)"),
  "K歌搜索行标题避让印戳");
ok(library.includes("SourceStampColors.argbFor("),
  "下载卡目标标记与印戳同色表");

// 卡片印戳表面（颜色集中映射自动覆盖，行内右对齐不压标题）
ok(mvChannel.includes("SourceStampCard(") &&
  mvDetail.includes("SourceStampCard(detail.pluginName)") &&
  mvDetail.includes("SourceStampCard(candidate.pluginName)"),
  "MV候选/MV详情/相关推荐印戳走统一色表");

// 单测覆盖
const test = read(
  "android/app/src/test/java/com/musicfusion/app/ui/SourceStampColorsTest.kt");
ok(test.includes("officialBrandColors") &&
  test.includes("miguAndBilibiliDistinct") &&
  test.includes("reserveScalesAndCaps"),
  "SourceStampColorsTest 覆盖色表/区分/避让预留");

console.log(`fix101-verify ${n}/${n} 通过`);
