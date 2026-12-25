#!/usr/bin/env node
/** fix94：MV 详情页与三种状态切换静态断言。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const sync = read("android/app/src/main/java/com/musicfusion/app/player/MvSync.kt");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
const detail = read("android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt");
const theatre = read("android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const appNav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const adapters = read("android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt");
const engine = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginEngine.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.16"') && gradle.includes("?: 416000"),
  "version 0.4.16/416000");

// 三种状态分清：详情/影院/动态背景开关
ok(sync.includes("MV_DETAIL") && sync.includes("ToggleTheatre") &&
  sync.includes("MvMode.MV_DETAIL -> state.copy(mode = MvMode.MV_THEATRE)"),
  "状态机 MV详情<->影院，取链成功落详情");
ok(player.includes("MvMode.MV_DETAIL") && player.includes("MvDetailScreen(") &&
  player.includes("CustomizeOverlay") && player.includes("动态背景"),
  "播放页分发 MV详情，动态背景开关在可视化面板（fix98 移入）");
ok(theatre.includes("退出全屏") && !theatre.includes("TheatreButton(\"动态背景\""),
  "影院退出回详情，不再叠动态背景按钮");

// MV详情页结构
ok(detail.includes("aspectRatio(16f / 9f)") &&
  detail.includes("CONTROLS_AUTO_HIDE_MS") &&
  detail.includes("作者的更多 MV") && detail.includes("相关推荐") &&
  detail.includes("SourceStampCard"),
  "详情 16:9 固定视频区/控制层自动隐藏/更多MV/相关推荐/印戳");
ok(detail.includes("detail.qualities.size > 1") &&
  detail.includes("canDownload") && detail.includes("canFavorite") &&
  detail.includes("moreByArtist.isNotEmpty()") &&
  detail.includes("related.isNotEmpty()"),
  "画质多档才出现，取不到区块整段隐藏");
ok(detail.includes("playCount") && detail.includes("publishDate") &&
  detail.includes("description") && detail.includes("expanded"),
  "播放量/日期/简介插件给了才显示，简介可展开");

// 数据来源
ok(engine.includes("relatedMvs") && adapters.includes("getRelatedMv") &&
  vm.includes("plugin.relatedMvs(candidate)") &&
  vm.includes('"$artist MV"'),
  "相关推荐 getRelatedMv，作者更多 mvSearch 歌手词");
ok(vm.includes("fun playMvDetailCandidate") &&
  vm.includes("fun selectMvQuality") && vm.includes("fun cycleMvSpeed"),
  "点卡本页切换/画质切换/倍速");

// 入口落详情 + 进度同步 + 声音只有一个
ok(vm.includes("setMvDetail(") && appNav.includes("MvDetailSeed") &&
  vm.includes("fun onMusicModeSelected") &&
  vm.includes("fun setDynamicBackground"),
  "发现/频道/NAS/本地入口带种子落详情，听歌页签按动态背景开关");
ok(vm.includes("songToMvPositionMs(") && vm.includes("queue.setSpeed(next)") &&
  vm.includes("hasSongAudio = current != null"),
  "seek 音画同位置，倍速同速，fix93 接管判定不回归");

// 无 MV 置灰
ok(player.includes("mode == PlayMode.MV && !state.hasMv"),
  "无 MV 来源 MV 标签置灰，点按开候选弹层给原因不进空白页");

console.log(`\nfix94 verify: ${n} 项全过`);
