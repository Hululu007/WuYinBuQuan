import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.85"') && b.includes('?: 585000'), 'version 0.5.85');
ok(s.includes('"0.5.85"') && s.includes('"fix265"'), 'server fix261');
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175 unchanged');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107 unchanged');
// 1 本地路径去重合并
const key = r('android/app/src/main/java/com/musicfusion/app/library/LocalFileKey.kt');
ok(key.includes('object LocalFileKey') && key.includes('fun canonical('), 'canonical file key');
ok(key.includes('primary:') && key.includes('nameSizeKey'), 'document id + name-size key');
const lib = r('android/app/src/main/java/com/musicfusion/app/library/LocalLibrary.kt');
ok(lib.includes('findByFileKey(locator, sizeBytes)'), 'ingest file-key match first');
ok(lib.includes('suspend fun dedupeLocalDuplicates()'), 'stock dedupe merge');
ok(key.includes('fun <T> duplicateGroups(') &&
  lib.includes('LocalFileKey.duplicateGroups('),
  'stock dedupe union grouping canonical or name-size');
ok(lib.includes('KEY_MERGE_TOMBSTONES'), 'merge tombstones recorded');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok((nav.match(/dedupeLocalDuplicates\(\)/g) || []).length >= 2, 'dedupe after scan + entering mine');
const sync = r('android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt');
ok(sync.includes('KEY_MERGE_TOMBSTONES') && sync.includes('.put("deleted", true)'), 'tombstone deleted envelopes sync');
// 2 表格网格对齐
const ls = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
ok(ls.includes('height(IntrinsicSize.Max)') && ls.includes('fillMaxHeight()'), 'table row equal height');
ok(ls.includes('colWeights'), 'table column weights by content');
const logic = r('android/app/src/main/java/com/musicfusion/app/sync/NasCompareLogic.kt');
ok(logic.includes('"数量相同"') && !logic.includes('本机与服务器数量相同'), 'reason short');
ok(!logic.includes('点「立即同步全部」'), 'reason no long action text');
// 3 下拉真换一批
const ds = r('android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt');
ok(ds.includes('fun <T> windowBatch(') && ds.includes('object DiscoverBatchLogic'), 'window batch logic');
ok(!ds.includes('rotatedBatch'), 'old rotate-only batch removed');
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
// fix261 步进环绕+逐段首卡必变，池先换后重拉
ok(vm.includes('sectionBatchPeriod(') && vm.includes('findNextBatch('), 'pool first then reload');
ok(vm.includes('已是全部'), 'exhausted message');
// 4 整页滚动（fix260 改口径：页眉固定，搜索/分类整页滚）
ok(ds.includes('item(key = "discover-search")'), 'search scrolls with page');
ok(ds.includes('nestedScroll(pullConnection)'), 'pull gesture kept at top');
for (const [f,k] of [['MvChannelScreen.kt','mv-search'],['PerformanceScreen.kt','performance-search'],['WriteSongScreen.kt','write-search'],['RadioScreen.kt','radio-search'],['LibraryScreen.kt','library-search']]) {
  const src = r('android/app/src/main/java/com/musicfusion/app/ui/' + f);
  ok(src.includes('item(key = "' + k + '")'), 'search scrolls ' + k);
  ok(src.includes('includeSearch = false'), 'fixed header ' + f);
}
const karaoke = r('android/app/src/main/java/com/musicfusion/app/ui/KaraokeScreen.kt');
ok(karaoke.includes('.verticalScroll(rememberScrollState())'), 'karaoke content scrolls');
// 5 历史词删除态
ok(ds.includes('historyDeleteMode') && ds.includes('onLongClick'), 'long press clear enters delete mode');
ok(ds.includes('"清空"') && ds.includes('"完成"'), 'clear/finish exit delete mode');
console.log('fix259-verify', n, 'ok');
