import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.81"') && b.includes('?: 581000'), 'version 0.5.71');
ok(s.includes('"0.5.81"') && s.includes('"fix261"'), 'server fix261');

// 1 常用优先去重
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('SectionPriorityEditor'), 'section editor');
ok(mine.includes('跟随全局') && mine.includes('恢复跟随全局'),
   'follow global default');
ok(!mine.includes('常用插件（搜索优先）'), 'old global list gone');
ok(mine.includes('长按拖序') || mine.includes('拖序'),
   'plugin card drag order');
const prio = r('android/app/src/main/java/com/musicfusion/app/settings/SearchPriority.kt');
ok(prio.includes('object SectionPriority') &&
   prio.includes('enum class DiscoverSection'), 'section priority logic');
const store = r('android/app/src/main/java/com/musicfusion/app/settings/DiscoverSourceSettingsStore.kt');
ok(store.includes('searchSectionCustom') &&
   store.includes('chartSectionCustom'), 'section settings persisted');

// 2 NAS 统计对比
const idx = r('server/src/index.ts');
ok(idx.includes('/api/sync/counts') &&
   idx.includes('playlistCount') &&
   idx.includes('favoriteCount') &&
   idx.includes('nasTrackCount'), 'server counts endpoint');
const lib = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
const nasLogic = r('android/app/src/main/java/com/musicfusion/app/sync/NasCompareLogic.kt');
ok(lib.includes('NasCompareTable') && lib.includes('服务器') &&
   nasLogic.includes('暂未获取'), 'nas compare ui honest');

// 3 音质管队列
const queue = r('android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt');
ok(!queue.includes('if (target != index) temporaryQuality = null'),
   'quality not reset on next');
ok(queue.includes('val qualityTier = effectiveQuality()'),
   'prefetch uses queue quality');
ok(queue.includes('temporaryQuality = null // fix245 新队列恢复默认音质'),
   'new queue resets quality');

// 4 路线图与计数
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('v0.2 发现页与播放外观') &&
   mile.includes('v0.3 NAS曲库与设备连接') &&
   mile.includes('v0.4 插件取链与下载音质'), 'roadmap wording');
ok(mile.includes('TOTAL_DONE = 46'), 'total done 33');

// 5 歌词窗口
const player = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(player.includes('if (expanded) 7 else 8'), 'detail next eight lines fix249');
ok(player.includes('lyricCurrentSize.value + 4'), 'current enlarged');

// 6 进度间距
ok(player.includes('padding(end = 2.dp)') &&
   player.includes('padding(start = 2.dp)'), 'progress spacing 2dp');

// 追加 后台停播与详情空壳
const stateStore = r('android/app/src/main/java/com/musicfusion/app/player/PlaybackStateStore.kt');
ok(stateStore.includes('object PlaybackStateStore') &&
   stateStore.includes('rawTracks'), 'playback persisted with raw');
ok(queue.includes('restorePlaybackState()') &&
   queue.includes('resumeMs = restoredPositionMs') &&
   queue.includes('maybePersistPosition'), 'queue restore resume');
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vm.includes('restorePersistedIfNeeded'), 'vm restore detail');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('restorePersistedIfNeeded()') &&
   nav.includes('POST_NOTIFICATIONS') &&
   nav.includes('详情空壳兜底'), 'nav guard + notification perm');
const svc = r('android/app/src/main/java/com/musicfusion/app/player/PlaybackService.kt');
ok(svc.includes('onTaskRemoved') &&
   svc.includes('playWhenReady'), 'task removed keep playing');

// 阻断小修 插件卡拖序最新状态（防拖过一位翻回/旧settings覆盖）
ok(mine.includes(
  'import androidx.compose.runtime.rememberUpdatedState'),
  'rememberUpdatedState imported');
ok(mine.includes('val latestGlobalFavs by') &&
   mine.includes('rememberUpdatedState(globalFavs)'),
   'latest globalFavs held');
ok(mine.includes('val latestSettings by rememberUpdatedState(') &&
   mine.includes('state.discoverSourceSettings)'),
   'latest settings held');
const dragStart = mine.indexOf('.pointerInput(plugin.name)');
const dragEnd = mine.indexOf('Row {', dragStart);
const drag = mine.slice(dragStart, dragEnd);
ok(dragStart >= 0 && dragEnd > dragStart, 'drag handler located');
ok(drag.includes('val idx = latestGlobalFavs') &&
   drag.includes('latestGlobalFavs') &&
   drag.includes('.lastIndex') &&
   drag.includes('latestGlobalFavs\n                                                        .toMutableList()'),
   'drag swaps from latest order');
ok(drag.includes('latestSettings\n                                                        .copy('),
   'drag writes from latest settings');
ok(!drag.includes('globalFavs') &&
   !drag.includes('state\n                                                        .discoverSourceSettings'),
   'drag handler captures no stale favs/settings');

// 追加 开屏内容层 Logo 绿色圆角方框，背景大 Logo 不加框
const splash = r('android/app/src/main/java/com/musicfusion/app/ui/SplashScreen.kt');
ok(splash.includes('import androidx.compose.foundation.border'),
   'splash border imported');
const bgStart = splash.indexOf('// 图标作背景');
const contentStart = splash.indexOf('Column(', bgStart);
const bgLogo = splash.slice(bgStart, contentStart);
ok(bgStart >= 0 && contentStart > bgStart &&
   bgLogo.includes('.size(420.dp)') &&
   !bgLogo.includes('.border('),
   'background big logo no border unchanged');
const topLogoStart = splash.indexOf('contentDescription = "五音不全"');
const topLogoEnd = splash.indexOf('Spacer(Modifier.height(18.dp))',
  topLogoStart);
const topLogo = splash.slice(topLogoStart, topLogoEnd);
ok(topLogoStart >= 0 && topLogoEnd > topLogoStart &&
   topLogo.includes('.size(104.dp)') &&
   topLogo.includes('.clip(RoundedCornerShape(24.dp))') &&
   topLogo.includes('.border(2.dp, Color(0xFF2FD6A3),') &&
   topLogo.includes('RoundedCornerShape(24.dp))') &&
   topLogo.includes('.padding(8.dp)'),
   'top content logo green rounded square border');

console.log(`fix245-verify ${n} ok`);
