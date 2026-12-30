import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.78"') && b.includes('?: 578000'), 'version 0.5.71');
ok(s.includes('"0.5.78"') && s.includes('"fix258"'), 'server fix248');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 38/175 28/107');

const player = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt') + r('android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt');
// 1 歌词全屏从这句播
ok(player.includes('▶ 从这句播') && player.includes('onPlayFromLine'),
   'play from line button');
ok(player.includes('lyricCountdownRemainingMs') &&
   player.includes('lyricCountdownFraction') &&
   player.includes('countdownRemainingMs'),
   'countdown bar logic');
ok(player.includes('onDragStart') && player.includes('dragging = true'),
   'hold pauses countdown');
ok(player.includes('manualCenter') &&
   player.includes('当前句始终高亮'),
   'center outline current highlight');
ok(player.includes('lyricSeekTargetMs(') &&
   player.includes('if (!state.isPlaying) onTogglePlay()'),
   'seek and resume when paused');
// 2 封面样式与特效
const store = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt');
for (const t of ['enum class CoverStyle', 'CIRCLE("圆形")', 'VINYL("黑胶旋转")',
  'TURNTABLE("唱片机")', 'SQUARE("方形")', 'FULLSCREEN("全屏背景")',
  'LYRICS_ONLY("纯歌词")', 'enum class CoverFx', 'GLOW("光晕")',
  'RIPPLE("水波粼粼")', 'SPECTRUM("频谱条")', 'PARTICLES("粒子")',
  'SPEAKER("音响振动")', 'migrateLegacyCoverEffect',
  'KEY_COVER_STYLE', 'KEY_COVER_FX']) {
  ok(store.includes(t), 'cover store ' + t);
}
ok(!store.includes('enum class CoverEffect'), 'old cover effect enum gone');
for (const t of ['CoverStyleView', 'TurntableCover', '长针只',
  '同心圆纹路', '光晕加浓', 'fxGradient?.glow',
  '"封面样式"', '"封面特效"']) {
  ok(player.includes(t), 'player cover ' + t);
}
// 面板序：背景 < 封面样式 < 封面特效 < 歌词展现特效
const panelStart = player.indexOf('"可视化特效自定义"');
const order = ['"背景"', '"封面样式"', '"封面特效"', '"歌词展现特效"',
  '"音频可视化"'].map(t => player.indexOf(t, panelStart));
ok(order.every((v, i) => v > panelStart &&
  (i === 0 || v > order[i - 1])), 'panel order by page');
// 原黑胶不变：黑圆+中心封面旋转
ok(player.includes('原黑胶旋转保留不变') &&
   player.includes('Color(0xFF101116)'), 'vinyl unchanged');
// 3 MV 并行加载
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vm.includes('preloadMvSections') && vm.includes('mvSectionsCache'),
   'mv sections preload');
ok(!vm.includes('相关/作者更多延后'), 'no 1.5s delay for sections');
const preloadCalls = vm.split('preloadMvSections(').length - 1;
ok(preloadCalls >= 4, 'preload at candidate/detail/setDetail');
ok(vm.includes('moreError') && vm.includes('relatedError'),
   'mv sections failure distinguished');
const mv = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
for (const t of ['MvMoreSkeleton', 'MvRelatedSkeleton',
  '正在加载作者的更多 MV', '正在加载同歌名相关推荐',
  '动作行按钮一次出齐', 'sectionsApplicable',
  '无插件推荐来源']) {
  ok(mv.includes(t), 'mv detail ' + t);
}
ok(!mv.includes('if (detail.moreByArtist.isNotEmpty())') &&
   !mv.includes('if (detail.related.isNotEmpty()) {'),
   'mv sections not blank-hidden');
// 4 NAS 表格 + 同步全部
const lib = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
for (const t of ['NasCompareTable', 'NasCompareLogic.columns',
  '立即同步全部', '绝不下载服务器']) {
  ok(lib.includes(t), 'library ' + t);
}
ok(!lib.includes('立即同步歌单收藏'), 'old sync label gone');
const logic = r('android/app/src/main/java/com/musicfusion/app/sync/NasCompareLogic.kt');
for (const t of ['"歌单"', '"收藏"', '"本地"', '"NAS曲库"', '"下载任务"',
  '服务器多', '口径不同', '本机镜像 vs 服务器扫描',
  '只同步清单不传文件']) {
  ok(logic.includes(t), 'nas compare ' + t);
}
const sync = r('android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt');
for (const t of ['local-list:', 'downloadRecords', 'SyncBreakdown',
  '仅同步记录，文件未下载到本机', '绝不下载服务器歌曲文件']) {
  ok(sync.includes(t), 'sync all ' + t);
}
ok(!sync.includes('.put("url", row.url)'),
   'download records no url upload');
const idx = r('server/src/index.ts');
for (const t of ['client_download_records', 'localListCount',
  'downloadRecordCount', 'nasFileCount', 'downloadRecords']) {
  ok(idx.includes(t), 'server ' + t);
}
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('立即同步全部') && mine.includes('PlayerAppearanceEditor('),
   'mine sync label + cover editors');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('同步全部完成') && nav.includes('breakdown.playlists'),
   'sync result breakdown');

// 阻断小修四项
// fix258 绑定只读迁移，newKeysWritten 防旧绑定复活
ok(store.includes('newKeysWritten'),
   'unbind clears legacy cover key, no migration resurrection');
ok(sync.includes('!it.id.startsWith("sync:")') &&
   sync.includes('downloadRecordTombstones') &&
   sync.includes('KEY_DOWNLOAD_TOMBSTONES') &&
   sync.includes('knownRecordIds - presentRecordIds') &&
   sync.includes('remoteId in recordTombstones'),
   'download records exclude sync rows + tombstones');
ok(idx.includes('downloadRecordTombstones') &&
   idx.includes('recordId.startsWith("sync:")') &&
   idx.includes("id LIKE 'sync:%'"),
   'server tombstone delete + no sync proliferation');
ok(vm.includes('result.moreError == null') &&
   vm.includes('result.relatedError == null'),
   'mv sections failure not cached, retryable');
ok(player.includes('PointerEventPass.Initial') &&
   player.includes('var holding') &&
   player.includes('dragging || holding'),
   'lyric static hold pauses countdown');

ok(player.includes('实际音质纯文本（不可点') &&
   player.includes('state.actualQuality?.let') &&
   player.includes('播放行五钮') &&
   player.includes('prefix = ""') &&
   player.includes('actualFirst = false') &&
   player.includes('删中间 -10/睡眠/+10 行'),
   'top actual quality plain, selector capsule in controls');
const titleBlock = player.slice(player.indexOf('private fun PlayerTitleBlock'),
  player.indexOf('private fun FullscreenLyricPlayer'));
ok(!titleBlock.includes('QualityDropdown('),
   'title block no quality dropdown');

console.log(`fix247-verify ${n} ok`);
