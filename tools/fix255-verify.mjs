import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.75"') && b.includes('?: 575000'), 'version 0.5.75');
ok(s.includes('"0.5.75"') && s.includes('"fix255"'), 'server fix255');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 43') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 33, 107)'),
   'counts 43/175 33/107');
// 1 K歌三切换 + 底部清空
const ks = r('android/app/src/main/java/com/musicfusion/app/ui/KaraokeScreen.kt');
ok(ks.includes('K歌详情三切换') && ks.includes('PlayMode.entries.forEach') &&
   ks.includes('onSwitchPlayMode'), 'karaoke mode switcher');
ok(ks.includes('底部点歌页不显带入'), 'karaoke bottom no carried title');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('clearBroughtInState()') &&
   nav.includes('onSwitchPlayMode = { mode ->'), 'nav clear + switch wiring');
const kvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/KaraokeViewModel.kt');
ok(kvm.includes('fun clearBroughtInState()') &&
   kvm.includes('queueState = KaraokeQueueState()'), 'clear brought in');
// 2 返回崩溃硬化
ok(kvm.includes('双轨无条件停') &&
   kvm.includes('runCatching { karaokePlayer?.pause() }'),
   'pause accompaniment hardening');
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vm.includes('resumeAfterKaraokeInternal') &&
   vm.includes('PlaybackSessionMode.SONG') &&
   vm.includes('返回播放失败，请再点播放重试'), 'resume hardening');
// 3 伴奏错歌
const am = r('android/app/src/main/java/com/musicfusion/app/player/ArtistMatchLogic.kt');
ok(am.includes('fun isAccompanimentOnly'), 'accompaniment logic');
const pq = r('android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt');
ok(pq.includes('isAccompanimentOnly') && pq.includes('是伴奏版（无人声），已拒绝'),
   'queue reject accompaniment');
const dv = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
ok(dv.includes('isAccompanimentOnly') && dv.includes('trackAlbum = hit.album'),
   'rescue reject accompaniment');
// 4 MV 四等分
const mvD = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
ok(mvD.includes('两行同四等分格') &&
   (mvD.match(/Modifier\.weight\(1f\),\n            contentAlignment = Alignment\.Center,/g) || []).length >= 8,
   'mv actions four equal');
// 5 下载更多回已下载
const lib = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
ok(lib.includes('动作行可换行') && lib.includes('FlowRow(') &&
   lib.includes('task.status == "deleted"') &&
   lib.includes('"彻底删除"'), 'download more visible deleted purge');
// 6 画质下拉全列
const ql = r('android/app/src/main/java/com/musicfusion/app/plugin/MvQualityLabel.kt');
ok(ql.includes('fun mvQualityOptions') &&
   ql.includes('MV_QUALITY_STANDARD_HEIGHTS'), 'quality options logic');
ok(mvD.includes('mvQualityOptions(') && mvD.includes('画质全列') &&
   mvD.includes('enabled = !detail.switchingQuality'),
   'quality dropdown full list');
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('mvQualityOptions(') && ps.includes('画质全列同下拉口径'),
   'quality panel full list');
// 7 下载弹窗画质胶囊
const sheet = r('android/app/src/main/java/com/musicfusion/app/ui/DownloadQualitySheet.kt');
ok(sheet.includes('MvQualityCapsules') && sheet.includes('画质胶囊平铺') &&
   sheet.includes('selectedQuality'), 'mv download quality capsules');
ok(nav.includes('qualities = mvDetailState.qualities') &&
   nav.includes('plugin.mvUrl(candidate, quality)') &&
   nav.includes('mvQuality = mvQuality'), 'download quality wiring');
// 8 胶囊/底部菜单全局跟随变色
const cp = r('android/app/src/main/java/com/musicfusion/app/ui/theme/CoverPalette.kt');
ok(cp.includes('胶囊/底部菜单全局跟随变色') &&
   cp.includes('minOf(s + 0.10f, 0.52f), 0.15f'), 'nav hue visible dark');
const tv = r('android/app/src/main/java/com/musicfusion/app/ui/tv/TvLayout.kt');
ok(tv.includes('tokens.navigationBar ?: tokens.surface'), 'tv rail follows');
console.log(`fix255-verify ${n} ok`);
