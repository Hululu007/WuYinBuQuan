import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.79"') && b.includes('?: 579000'), 'version 0.5.79');
ok(s.includes('"0.5.79"') && s.includes('"fix259"'), 'server fix254');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 42/175 32/107');
// 1 模式返回三入口：保留 MV + K歌返回续播
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vm.includes('fix254 保留 MV') && vm.includes('fun retainMv()') &&
   vm.includes('fun restoreRetainedMv()') &&
   vm.includes('if (!restoreRetainedMv()) enterMv()'),
   'retained mv restore no research');
ok(vm.includes('switchToMusicRetainingMv()') &&
   !vm.includes('else -> exitMv()\n        }\n    }\n\n    /** fix254'),
   'mv to music retains');
ok(vm.includes('fun resumeAfterKaraoke(returnToMv: Boolean)') &&
   vm.includes('ModeReturnLogic.karaokeReturnTarget'),
   'karaoke return resume');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok((nav.match(/resumeAfterKaraoke\(karaokeReturnToMv\)/g) || []).length === 2 &&
   (nav.match(/pauseAccompanimentForTakeover\(\)/g) || []).length >= 2,
   'karaoke back both paths resume');
const logic = r('android/app/src/main/java/com/musicfusion/app/player/ModeReturnLogic.kt');
ok(logic.includes('canRestoreRetainedMv') &&
   logic.includes('KaraokeReturnTarget'), 'mode return logic');
// 2 播放行五等分对齐
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('fix254 上行五图标同下行五等分格') &&
   (ps.match(/Modifier\.weight\(1f\)\.height\(52\.dp\)/g) || []).length === 5 &&
   !ps.includes('Modifier.size(width = 56.dp, height = 52.dp)'),
   'actions row five equal');
// 3 错歌校验
const pq = r('android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt');
ok(pq.includes('isWrongTrackDuration') &&
   pq.includes('疑似错歌') && pq.includes('titleMatches') &&
   pq.includes('originalTitle'), 'wrong track reject');
const am = r('android/app/src/main/java/com/musicfusion/app/player/ArtistMatchLogic.kt');
ok(am.includes('fun isWrongTrackDuration') &&
   am.includes('fun titleMatches'), 'wrong track logic');
// 4 下载文件丢失 + 移除/删除区别
const dl = r('android/app/src/main/java/com/musicfusion/app/download/LocalDownload.kt');
ok(dl.includes('fix254 本机已完成但文件被手动删除') &&
   dl.includes('文件已不在本机（可能被手动删除）') &&
   dl.includes('publishedExists'), 'missing file deleted');
const lib = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
ok(lib.includes('移除记录：只移记录、文件保留') &&
   lib.includes('移除记录（文件保留）') &&
   lib.includes('deleteLabel = when'), 'remove vs delete labels');
const tca = r('android/app/src/main/java/com/musicfusion/app/ui/TrackCardActions.kt');
ok(tca.includes('deleteLabel: String = "删除"') &&
   tca.includes('Text(deleteLabel'), 'more menu delete label');
// 5 追加 MV 倍速与总设置互换
const mvD = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
ok(mvD.includes('上行：画质/倍速/睡眠/总设置（fix254 倍速总设置互换）'),
   'mv detail speed settings swap');
const mvT = r('android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt');
ok(mvT.includes('全屏倍速设置互换：总设置放右上角') &&
   mvT.includes('全屏倍速设置互换：倍速放±10行左端'),
   'mv theatre speed settings swap');
// 6 追加全屏图标右上/退出方向/进度倍速行互换
ok(mvD.includes('fix254 全屏图标移播放内容区右上角') &&
   mvD.includes('Alignment.TopEnd'), 'fullscreen icon top right');
const exitIcon = r('android/app/src/main/res/drawable/ic_player_fullscreen_exit.xml');
ok(exitIcon.includes('四角箭头向中心收拢'), 'exit icon inward');
const mvTail = mvT.slice(mvT.indexOf('fix254 进度行与倍速行'));
ok(mvTail.length > 0 &&
   mvTail.indexOf('MvSeek10Button') < mvTail.indexOf('androidx.compose.material3.Slider'),
   'theatre progress speed rows swapped');
// 7 小修：保留取消取链防叠播 / Live 后缀 / 倍速下拉
ok(vm.includes('fun cancelMvResolveJobs()') &&
   vm.includes('mvDetailResolveJob?.cancel()') &&
   vm.includes('mvQualityJob?.cancel()') &&
   vm.includes('mvQueueGeneration++') &&
   (vm.match(/cancelMvResolveJobs\(\)/g) || []).length >= 3,
   'retain cancel resolve jobs');
ok(vm.includes('保留态下外部取链迟到完成不唤醒 MV') &&
   vm.includes('新 MV 入口清旧保留'),
   'stale resolve no overlap');
ok(logic.includes('live(\\\\s*版)?') &&
   logic.includes('Live 后缀同歌恢复'),
   'live suffix restore');
ok(vm.includes('fun setMvSpeed(rate: Float)') &&
   !vm.includes('fun cycleMvSpeed()') &&
   mvD.includes('MV 倍速下拉直选') &&
   mvD.includes('PLAYBACK_SPEEDS.forEach') &&
   mvD.includes('"$label ▾"') &&
   mvT.includes('onMenuOpenChange') &&
   ps.includes('倍速直选档位，不再点按循环'),
   'mv speed dropdown');
console.log(`fix254-verify ${n} ok`);
