#!/usr/bin/env node
/**
 * fix37 验证（静态断言，不编译 Android）：
 * 六页统一页眉（问候+NAS三态+标题+搜索范围随页面）/
 * 电台命名统一「电台」无复合词 / App 桌面名「五音不全」/
 * 印戳卡片回正、歌曲列表行 -12° 最底层水印。
 * 运行：node tools/page-header-verify.mjs
 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const root = join(here, "..");
const app = join(root, "android/app/src/main/java/com/musicfusion/app");
const read = (p) => readFileSync(join(app, p), "utf8");
const header = read("ui/PageHeader.kt");
const stamp = read("ui/SourceStamp.kt");
const discover = read("ui/DiscoverScreen.kt");
const library = read("ui/LibraryScreen.kt");
const mv = read("ui/MvChannelScreen.kt");
const karaoke = read("ui/KaraokeScreen.kt");
const karaokeVm = read("ui/viewmodel/KaraokeViewModel.kt");
const radio = read("ui/RadioScreen.kt");
const mine = read("ui/MineScreen.kt");
const nav = read("ui/AppNav.kt");
const detail = read("ui/CollectionDetailScreen.kt");
const manifest = readFileSync(
  join(root, "android/app/src/main/AndroidManifest.xml"), "utf8");

let passed = 0;
const check = (name, cond) => {
  assert(cond, name);
  passed++;
  console.log(`ok - ${name}`);
};

// 1) 统一页眉组件：问候+NAS三态可点+标题+搜索框
check("页眉问候四时段", ["夜深了", "早上好", "下午好", "晚上好"]
  .every((g) => header.includes(g)));
check("页眉 NAS 三态可点", header.includes("NasStatusRow(nasState, onNasStatusClick)"));
check("页眉搜索框圆角+搜索动作", header.includes("RoundedCornerShape(16.dp)") &&
  header.includes("ImeAction.Search"));

// 2) 六页接入 + 搜索范围随页面
check("发现页页眉+聚合搜索", discover.includes("PageHeader(") &&
  discover.includes('title = "发现音乐"'));
check("我的页页眉+搜曲库", library.includes("PageHeader(") &&
  library.includes('searchPlaceholder = "搜索歌单、收藏、本地、NAS"') &&
  library.includes("visiblePlaylists") && library.includes("visibleFavorites") &&
  library.includes("visibleLocal") && library.includes("visibleNas") &&
  library.includes("visibleDownloads"));
check("我的角标保持总量", library.includes("state.playlists.size") &&
  library.includes("state.favorites.size"));
check("MV页页眉+搜MV过滤本机NAS", mv.includes("PageHeader(") &&
  mv.includes('title = "MV"') && mv.includes("visibleLocalMvs") &&
  mv.includes("visibleNasMvs"));
check("K歌页页眉+搜歌点歌", karaoke.includes("PageHeader(") &&
  karaoke.includes('searchPlaceholder = "搜索歌曲点歌"') &&
  karaoke.includes("onEnqueueSongResult"));
check("K歌搜歌插件并行+去重+无插件明示",
  karaokeVm.includes("pluginManager.searchPlugins()") &&
  karaokeVm.includes("没有可搜索的插件") &&
  karaokeVm.includes("enqueueSongResult"));
check("电台页页眉+搜电台", radio.includes("PageHeader(") &&
  radio.includes('title = "电台"') &&
  radio.includes('searchPlaceholder = "搜索电台名称或分类"') &&
  radio.includes("visibleStations"));
check("设置页页眉+搜设置项定位高亮", mine.includes("PageHeader(") &&
  mine.includes('searchPlaceholder = "搜索设置项"') &&
  mine.includes("settingsEntries") && mine.includes("highlightItem(entry.index)"));
check("AppNav 三页接线 NAS 状态", (nav.match(/nasState = nasState/g) || [])
  .length >= 6 && nav.includes("onSongSearch = container.karaokeViewModel::searchSongs"));

// 3) 电台命名：无复合词，收音机仅隐喻
const uiAll = [discover, library, mv, karaoke, radio, mine, nav].join("\n");
check("无「电台收音机」复合词", !uiAll.includes("电台收音机"));
check("收音机仅设备隐喻描述", radio.includes("收音机旋钮调台示意（设备隐喻）"));

// 4) App 桌面名称
check("桌面名五音不全", manifest.includes('android:label="五音不全"') &&
  !manifest.includes('android:label="MusicFusion"'));

// 5) 印戳：卡片回正 / 列表行 -12° 最底层水印
check("卡片印戳水平无旋转", stamp.includes("fun SourceStampCard") &&
  !stamp.split("SourceStampRowWatermark")[0].includes("rotate("));
check("行印戳 -12° 最底层", stamp.includes("rotationZ = -12f") &&
  stamp.includes("zIndex(0f)") && stamp.includes("Alignment.TopEnd"));
check("搜索结果行水印", discover.includes("SourceStampRowWatermark(") &&
  !discover.includes("rotate(-8f)"));
check("推荐歌单/MV/榜单卡水平印戳",
  (discover.match(/SourceStampCard\(/g) || []).length >= 3);
check("详情头图水平+歌曲行水印", detail.includes("SourceStampCard(detail.sourceLabel)") &&
  detail.includes("SourceStampRowWatermark("));
check("本地歌曲行水印", library.includes('stampLabel = "本地音乐"'));
check("MV候选卡水平印戳", mv.includes("SourceStampCard("));
check("K歌结果行水印", karaoke.includes("SourceStampRowWatermark(result.pluginName)"));

console.log(`\npage-header-verify: ${passed} 项全过`);
