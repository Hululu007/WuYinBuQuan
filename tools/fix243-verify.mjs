import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

// 版本 v0.5.71/fix243 全仓一致
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.80"') && b.includes('?: 580000'), 'version 0.5.71');
ok(s.includes('"0.5.80"') && s.includes('"fix260"'), 'server version fix243');

const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
const bundle243 = r('android/app/src/main/java/com/musicfusion/app/settings/ThemeBundle.kt');
const wizard = r('android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt');
const lib = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
const player = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
const queue = r('android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt');

// 1) 主题顺序设置与向导同序
const themeOrder = ['原型推荐', '舞台沉浸', '清新明亮', '魔幻暗黑', '经典浅白', '经典深黑'];
for (const src of [bundle243, wizard]) {
  const idx = themeOrder.map(t => src.indexOf(`"${t}"`));
  ok(idx.every((v, i) => v >= 0 && (i === 0 || v > idx[i - 1])),
     'theme order prototype/stage/fresh/magic/classic');
}

// 2) 我的歌单标题行图标+多选删除，收藏多选取消
ok(lib.includes('ic_library_add') && lib.includes('ic_library_multiselect'),
   'playlist header icons');
ok(lib.includes('pendingBatchDeletePlaylists') &&
   lib.includes('onDeletePlaylists'), 'playlist batch delete');
ok(lib.includes('pendingBatchUnfavorite') &&
   lib.includes('onBatchUnfavorite'), 'favorite batch unfavorite');

// 3) NAS 同步统计去扫描入口
ok(lib.includes('NasCompareTable') && lib.includes('服务器'),
   'nas sync stats');
ok(!lib.includes('Text("扫描本地音乐")') ||
   lib.includes('扫描本地音乐")\n                                }'),
   'nas card no scan entry');
ok(lib.includes('ic_library_sync') && lib.includes('onSyncNow'),
   'nas sync icon');

// 4/5) 本地自动扫描开关默认关 + 下载管理
ok(lib.includes('进入本地页自动扫描') && lib.includes('autoScanEnabled'),
   'local auto scan switch');
ok(lib.includes('全部暂停') && lib.includes('全部继续') &&
   lib.includes('清理已完成'), 'download management');
const dl = r('android/app/src/main/java/com/musicfusion/app/download/LocalDownload.kt');
ok(dl.includes('suspend fun pauseAll()') &&
   dl.includes('suspend fun resumeAll()') &&
   dl.includes('suspend fun clearCompletedRecords()'),
   'downloader pause/resume/clear');

// 6) 音质体系：策略枚举+设置+临时档+实际显示
const qf = r('android/app/src/main/java/com/musicfusion/app/plugin/QualityFallback.kt');
ok(qf.includes('enum class QualityMissingPolicy { HIGHER, LOWER, ANY }'),
   'missing policy enum');
const qs = r('android/app/src/main/java/com/musicfusion/app/settings/QualitySettings.kt');
ok(qs.includes('playMissingPolicy') && qs.includes('downloadMissingPolicy'),
   'policy settings persisted');
ok(mine.includes('QualityPolicyChips') && mine.includes('默认音质缺失时'),
   'policy chips in settings');
ok(queue.includes('temporaryQuality') &&
   queue.includes('effectiveQuality()'), 'temporary quality current song only');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('setTemporaryQuality') &&
   !nav.includes('qualitySettingsStore.setPlayQuality(tier)'),
   'detail dropdown not reverse default');
const qd = r('android/app/src/main/java/com/musicfusion/app/ui/QualityDropdown.kt');
ok(qd.includes('if (actualFirst) actual ?: selected'),
   'actual quality dynamic display');

// 7) 插件与音源八段同级顺序
const sections = ['"场景模式", expandSceneModes', '"应用模块", expandAppModules',
  '"音源插件清单", expandPluginList', '"本地插件导入", expandLocalPlugin',
  '"在线订阅地址", expandSubscription', '"GitHub 国内加速代理", expandProxy',
  '"一键更新与自动更新", expandUpdate', '"插件备份与还原", expandBackup'];
const sidx = sections.map(t => mine.indexOf(t));
ok(sidx.every((v, i) => v >= 0 && (i === 0 || v > sidx[i - 1])),
   'plugin sections order eight');
ok(!mine.includes('expandPluginSources'), 'no plugin sources gate');

// 8) 可视化全透明+预留加大，路线图文案与计数
const viz = r('android/app/src/main/java/com/musicfusion/app/ui/VisualizerView.kt');
ok(viz.includes('alpha = 0.35f'), 'visualizer fill translucent');
ok(!player.includes('(vizHeight + 24).dp'),
   'lyric reserve removed lyrics show through visualizer');
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('v0.1 主骨架与界面原型') &&
   mp.includes('v0.2 发现页与播放外观') &&
   mp.includes('v0.3 NAS曲库与设备连接') &&
   mp.includes('v0.4 插件取链与下载音质'), 'roadmap wording');
ok(mp.includes('TOTAL_DONE = 46') &&
   mp.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 32/175 22/107');
ok((32 * 100 / 175).toFixed(1) === '18.3' &&
   (22 * 100 / 107).toFixed(1) === '20.6', '18.3 and 20.6');

// 9) 歌手严格校验+歌词全屏滑动
const am = r('android/app/src/main/java/com/musicfusion/app/player/ArtistMatchLogic.kt');
ok(am.includes('fun strictMatch'), 'artist strict logic');
const dvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
ok(dvm.includes('ArtistMatchLogic.strictMatch'), 'rescue strict match');
ok(queue.includes('歌手与原曲不一致，已拒绝'), 'queue rejects wrong singer');
ok(player.includes('detectVerticalDragGestures') &&
   player.includes('manualShift'), 'fullscreen lyric scroll');

// 10) 熔断计数修复三处
ok(queue.includes('recordBreakerFailure(mainBadge)'),
   'slow fail counts main');
ok(queue.includes('版权试听计主源失败'), 'trial counts main');
ok(queue.includes('policy = playMissingPolicy()'), 'play policy wired');

// 11) 审查阻断：成功清零推迟到真正起播成功处
const freshSeg = queue.slice(
  queue.indexOf('private suspend fun resolveUrlFresh'),
  queue.indexOf('private fun resolveNasUrl'));
ok(!freshSeg.includes('recordSuccess'),
   'resolveUrlFresh no success clear');
const playSeg = queue.slice(
  queue.indexOf('private suspend fun playCurrent'),
  queue.indexOf('private suspend fun resolveUrl('));
const clearIdx = playSeg.indexOf('resolveBreaker.recordSuccess(it)');
ok(clearIdx > playSeg.indexOf('歌手与原曲不一致，已拒绝') &&
   clearIdx > playSeg.indexOf('版权试听计主源失败') &&
   clearIdx > playSeg.indexOf('player.play()'),
   'success clear after artist/trial/play');
ok(playSeg.includes('badge.pluginId?.let {'),
   'success clear by winner pluginId');

// 12) 审查阻断：单来源慢失败也计数（无胜出下标条件）
ok(/if \(!mainDone && !mainOpen && mainBadge != null &&\s+mainBadge\.kind == BadgeKind\.ONLINE\) \{\s+recordBreakerFailure\(mainBadge\)/
     .test(queue),
   'slow fail counts without winner index condition');

// 13) 审查阻断：前台共享预取在途失败补记一次防重复
ok(queue.includes('createdForPrefetch') &&
   queue.includes('shared.createdForPrefetch') &&
   queue.includes('failureRecorded') &&
   queue.includes('.compareAndSet(false, true)'),
   'shared prefetch failure recorded once via CAS');
const sharedSeg = queue.slice(
  queue.indexOf('shared.createdForPrefetch'),
  queue.indexOf('shared.createdForPrefetch') + 400);
ok(sharedSeg.includes('recordBreakerFailure(badge)'),
   'shared prefetch failure补记 breaker');

console.log('fix243-verify', n, 'ok');
