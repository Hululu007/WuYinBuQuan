import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const ui = f => r('android/app/src/main/java/com/musicfusion/app/ui/' + f);
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.83"') && b.includes('?: 583000'), 'version 0.5.83');
ok(s.includes('"0.5.83"') && s.includes('"fix263"'), 'server fix261');
const mp = ui('MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175 unchanged');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107 unchanged');

// 1 同步进度胶囊上方常驻 + NAS 对比文案
const sync = r('android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt');
ok(sync.includes('val isSyncing') && sync.includes('_syncing.value = true') &&
  sync.includes('finally'), 'syncing state with finally clear');
const nav = ui('AppNav.kt');
ok(nav.includes('capsuleAboveBar') && nav.includes('正在同步…歌单/收藏'),
  'sync progress above capsule');
ok((nav.match(/capsuleAboveBar\(\)/g) || []).length >= 2,
  'sync bar discover + other pages');
const logic = r('android/app/src/main/java/com/musicfusion/app/sync/NasCompareLogic.kt');
ok(!logic.includes('"口径不同"'), 'no k径不同 label');
ok(logic.includes('本地按扫描实际文件计数，服务器按历史清单记录计数'),
  'caliber reason only');
ok(!logic.includes('含他机清单，正常'), 'no fake other-device reason');
const logicTest = r('android/app/src/test/java/com/musicfusion/app/sync/NasCompareLogicTest.kt');
ok(logicTest.includes('扫描实际文件') && !logicTest.includes('"口径不同"'),
  'nas compare test synced');

// 2 下拉换一批可见卡必换 + 胶囊上方报张数
const ds = ui('DiscoverScreen.kt');
// fix261小修 B1 计数改按可见前两张身份（frontIdentities），
// 窗口6集合计数池3-6恒0已废
ok(ds.includes('fun changedCount(') && ds.includes('frontIdentities'),
  'changed count logic');
// fix263 row key 带卡宽模式，换批回首+首切重测
ok((ds.match(/key\(state\.discoverBatch,/g) || []).length >= 2,
  'playlist/mv rows reset to first on batch');
ok(ds.includes('visibleChartIndexed') && ds.includes('onOpenChart(iv.index)'),
  'chart click original index');
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
// fix261 逐段报换了几张（fix261小修 文案纯逻辑移 DiscoverBatchLogic）
ok(ds.includes('换了" + changed[i] + "张'), 'report changed count per section');
// fix261小修 已是全部只对全池≤步进（refreshMessage 纯逻辑）
ok(ds.includes('"已是全部 · 歌单') &&
   ds.includes('pools.all { it <= STEP }'), 'exhausted explicit');
ok(vm.includes('refreshBeforeFirsts'), 'reload compare before/after');
ok(nav.includes('discoverRefreshMessage'), 'refresh message above capsule');
const batchTest = r('android/app/src/test/java/com/musicfusion/app/ui/DiscoverBatchTest.kt');
ok(batchTest.includes('changedCountCountsOnlyNewVisibleCards'), 'batch test');

// 3 页眉固定，搜索/分类整页滚（全底部页枚举）
const header = ui('PageHeader.kt');
ok(header.includes('includeSearch') && header.includes('fun PageSearchBar('),
  'header/search split');
for (const f of ['MvChannelScreen.kt', 'KaraokeScreen.kt',
  'PerformanceScreen.kt', 'WriteSongScreen.kt', 'RadioScreen.kt',
  'LibraryScreen.kt', 'MineScreen.kt']) {
  const src = ui(f);
  ok(src.includes('includeSearch = false') && src.includes('PageSearchBar('),
    'fixed header + scrolling search ' + f);
}
ok(ds.includes('item(key = "discover-search")') &&
  ds.includes('nestedScroll(pullConnection)'),
  'discover search scrolls, pull at top');
const mine = ui('MineScreen.kt');
ok(mine.includes('sectionBase') && mine.includes('highlightItem(entry.index)'),
  'settings anchor indices kept');

// 4 搜索历史删除态
ok(ds.includes('historySelected') && ds.includes('删除所选'),
  'batch select delete');
ok(ds.includes('confirmClearHistory') && ds.includes('清空全部搜索历史？'),
  'clear all confirm');
ok(ds.includes('onLongClick = {\n                                        historyDeleteMode = true'),
  'long press history word enters delete mode');
ok(ds.includes('回空词态') && ds.includes('searchMode = SearchPageMode.HISTORY'),
  'clear keyword back to empty state');
ok(vm.includes('fun deleteSearchHistories('), 'vm batch delete');

// 5 ±10s 文字默认第一 + 计时位置选项
const store = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerControlSettingsStore.kt');
ok(store.indexOf('TEXT_10S("±10s文字")') <
  store.indexOf('CIRCLE_ICON("带圈图标")'), 'text option first');
ok(store.includes('Seek10DisplayStyle.TEXT_10S') &&
  store.includes('enum class TimeLabelPosition'), 'text default + time position');
ok(store.includes('SAME_ROW_AS_SEEK10("与±10s同行对齐")') &&
  store.includes('BELOW_PROGRESS("进度条下方")'), 'time position options');
const editor = ui('PlayerAppearanceEditor.kt');
ok(editor.includes('计时数字位置'), 'editor time position category');
const player = ui('PlayerScreen.kt');
ok(player.includes('SAME_ROW_AS_SEEK10'), 'player controls same-row time');

// 6 歌词全屏
// fix261 睡眠/步调两端停靠成栏不遮歌词
ok(player.includes('贴两端停靠成栏') &&
  player.includes('!lyricPaceOpen'), 'sleep/pace docked rails');
ok(player.includes('lyricPaceOpen') && player.includes('ic_lyric_adjust'),
  'pace tap opens panel');
ok(editor.includes('显示睡眠定时按钮') && editor.includes('显示歌词步调按钮'),
  'lyric display switches present'); // fix261 设置补全整套
ok(!player.includes('title = "播放页外观",\n                scrollable = false'),
  'lyric settings no appearance editor');
ok(store.includes('keyPrefix') && nav.includes('lyricControlSettings'),
  'lyric control settings separate');
const container = r('android/app/src/main/java/com/musicfusion/app/AppContainer.kt');
ok(container.includes('lyricControlSettingsStore') &&
  container.includes('keyPrefix = "lyric."'), 'lyric store prefix');
ok(editor.includes('CoverStyle.LYRICS_ONLY') &&
  editor.includes('pickVisualizerEffect(null)'),
  'pure lyric turns visualizer off');
ok(!editor.includes('"歌词全屏显示可视化"'), 'no separate viz switch');
ok(player.includes('appearance.coverStyle != CoverStyle.LYRICS_ONLY'),
  'pure lyric clears viz placeholder');

// 7 继续听与音源行间距收小
ok(ds.includes('音源行与继续听间距收小'), 'section header spacing reduced');

console.log('fix260-verify', n, 'ok');
