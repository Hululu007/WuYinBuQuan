import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const ui = f => r('android/app/src/main/java/com/musicfusion/app/ui/' + f);
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.84"') && b.includes('?: 584000'), 'version 0.5.84');
ok(s.includes('"0.5.84"') && s.includes('"fix264"'), 'server fix263');
const mp = ui('MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175 unchanged');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107 unchanged');

const ds = ui('DiscoverScreen.kt');
const dvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
const pvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
const player = ui('PlayerScreen.kt');
const theatre = ui('MvTheatreScreen.kt');
const detail = ui('CollectionDetailScreen.kt');
const adapters = r('android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt');
const batchTest = r('android/app/src/test/java/com/musicfusion/app/ui/DiscoverBatchTest.kt');

// 1 专题封面与歌名行：交错取数+占位清理+同曲封面回填+每日推荐第二行只歌手
const topicFn = dvm.slice(dvm.indexOf('fun onOpenTopic('),
  dvm.indexOf('fun onOpenChart('));
ok(topicFn.includes('val byPlugin = mutableMapOf') &&
  topicFn.includes('val interleaved = interleave(') &&
  !topicFn.includes('accumulated +='),
  'topic interleaved by plugin order not arrival buckets');
ok(ds.includes('fun isTopicPlaceholder(') &&
  dvm.includes('isTopicPlaceholder(') &&
  dvm.includes('artistOnlySubtitle =\n                            banner.id == "daily"'),
  'topic placeholder cleaned, daily artist-only subtitle');
ok(ds.includes('fun <T> backfillCovers(') &&
  dvm.includes('logic.backfillCovers('),
  'topic cover backfill from same song other source');
ok(detail.includes('artistOnlySubtitle') &&
  detail.includes('if (artistOnlySubtitle) track.artistText'),
  'daily card second line artist only');
ok(adapters.includes('is JSONObject -> innerAliases') &&
  adapters.includes('"singer", "author", "artistName"') &&
  adapters.includes('fun nameOf(key: String)'),
  'cover object value + title/artist alias mapping');
ok(batchTest.includes('topicCoverBackfillAndPlaceholderClean'),
  'cover backfill tests');

// 2 热门歌手两级：歌手列表→点歌手进热门歌
ok(ds.includes('data class TopicArtistGroupUi') &&
  ds.includes('fun <T> artistGroups(') &&
  ds.includes('val artistGroups: List<TopicArtistGroupUi>'),
  'artist groups data');
ok(dvm.includes('logic.artistGroups(') &&
  dvm.includes('artistGroups = artistGroups') &&
  dvm.includes('"点歌手看其热门歌"'),
  'topic publishes artist groups');
ok(detail.includes('var selectedArtist') &&
  detail.includes('detail.artistGroups') &&
  detail.includes('首热门歌') &&
  detail.includes('selectedArtist = group.name') &&
  detail.includes('selectedArtist = null'),
  'artist list then artist hot songs, back to list');
ok(batchTest.includes('topicArtistGroupsTwoLevel'),
  'artist groups tests');

// 3 胶囊模式标注最左侧竖向+强调色+长歌名不省略标注
ok(player.includes('模式标注移胶囊最左侧竖向') &&
  player.includes('color = capsuleAccent') &&
  player.includes('softWrap = false') &&
  !player.includes('" · " + (session?.badge'),
  'capsule badge left vertical accent, not title suffix');

// 4 MV全屏三调：图标随状态/横屏缩矮/歌名胶囊 insets 上移
const rotLand = r('android/app/src/main/res/drawable/ic_screen_rotation_to_landscape.xml');
const rotPort = r('android/app/src/main/res/drawable/ic_screen_rotation.xml');
ok(theatre.includes('ic_screen_rotation_to_landscape') &&
  theatre.includes('if (landscape)\n                        R.drawable.ic_screen_rotation'),
  'rotation icon by state indicates target');
ok(rotLand.includes('左手机竖着') &&
  rotLand.includes('右手机横着') &&
  rotPort.includes('左手机横着') &&
  rotPort.includes('右手机竖着'),
  'rotation icons redrawn left current right target fix264');
ok(theatre.includes('横屏控制区+进度条缩矮') &&
  theatre.includes('Modifier.height(28.dp)') &&
  theatre.includes('buttonSize = if (landscape) 44.dp else 56.dp'),
  'landscape controls shrink');
ok(theatre.includes('WindowInsets.statusBars.getTop') &&
  theatre.includes('top = statusBarTop + 4.dp') &&
  !theatre.includes('.statusBarsPadding().padding(tokens.screenPadding)) {'),
  'title capsule up with status bar insets');

// 5 下拉防误触：按住时长门槛+底部不累计，跟手/1.6倍不变
ok(ds.includes('const val PULL_HOLD_MS = 350L') &&
  ds.includes('heldMs >= PULL_HOLD_MS') &&
  ds.includes('按住片刻，松手换一批'),
  'pull hold duration gate');
ok(ds.split('lastScrolledAt >= 250L').length - 1 === 2 &&
  ds.includes('底部防误触时间窗'),
  'bottom pull does not accumulate');
ok(ds.includes('(pullDistance * 1.6f).toDp()') &&
  ds.includes('36.dp.toPx()'),
  'pull follow distance and 1.6x unchanged');

// 6 刷新保常用与慢源+换批常用池内轮换
ok(dvm.includes('val oldPlaylistSources = playlistSources') &&
  dvm.includes('oldChartByName') &&
  dvm.includes('oldPlaylistByName') &&
  dvm.includes('mergedMvAcc'),
  'refresh keeps old cards for slow/empty sources');
ok(ds.includes('fun <T> windowBatchCommon(') &&
  ds.includes('fun <T> effectivePoolSize(') &&
  ds.includes('playlistCommonNames') &&
  ds.includes('mvCommonNames') &&
  ds.includes('chartCommonNames'),
  'batch rotates only inside common pool');
ok(dvm.includes('frontIdentitiesCommon(') &&
  dvm.includes('firstIdentityCommon(') &&
  dvm.includes('effectivePoolSize(st.recommendedPlaylists)'),
  'vm batch judgement same common window as ui');
ok(batchTest.includes('windowBatchCommonRotatesOnlyCommonPool'),
  'common pool rotation tests');
// 6追加 发现页范围行去掉，搜索页范围行保留（共用 scope 状态不动）
ok((ds.match(/DiscoverScopeChips\(/g) || []).length === 2 &&
  ds.indexOf('DiscoverScopeChips(state, onScopeChange)') >
    ds.indexOf('private fun SearchResultsContent(') &&
  ds.includes('发现页搜索框下范围行去掉') &&
  !ds.includes('bottomPadding'),
  'discover scope row removed, search scope row kept');
ok(ds.includes('onScopeChange = onScopeChange') &&
  dvm.includes('fun onScopeChange('),
  'search scope state/callback retained');

// 7 MV卡宽首次切换即生效：宽度模式进 LazyRow/item key
ok(ds.includes('key(state.discoverBatch, cardWidthMv)') &&
  ds.includes('cardWidthMv.name') &&
  ds.includes('key(state.discoverBatch,\n                                    cardWidthPlaylist)'),
  'card width mode in lazy row keys');

// 8 点歌词直达不串 MV 搜索页+步调面板关闭图标
ok(pvm.includes('applyDynamicBackgroundDesired(allowPicker = false)') &&
  pvm.includes('else if (allowPicker)') &&
  pvm.includes('if (active && _mvPicker.value.visible)'),
  'lyric surface silent background, no mv picker');
ok(player.includes('R.drawable.ic_close') &&
  player.includes('关闭歌词步调面板'),
  'pace panel close icon');
ok(fs.existsSync('android/app/src/main/res/drawable/ic_close.xml'),
  'close icon resource');

// 独立审查 B1-B3 + 建议1-3
ok(dvm.includes('val poolSizes = sectionPoolSizes(st)') &&
  dvm.includes('playlistPool = poolSizes[0]') &&
  dvm.includes('mvPool = poolSizes[1]') &&
  dvm.includes('chartPool = poolSizes[2]') &&
  !dvm.includes('playlistPool = st.recommendedPlaylists.size'),
  'B1 poolExhausted uses common effective pool');
ok(batchTest.includes('poolExhaustedUsesCommonEffectivePool'),
  'B1 pool exhausted test');
ok(adapters.includes('fun nameOf(key: String)') &&
  adapters.includes('album = nameOf("album")') &&
  adapters.includes('val innerAliases = listOf("url", "src") + aliases') &&
  !adapters.includes('album = item.optStringOrNull("album")'),
  'B2 album/artist object first, cover inner url/src');
ok(dvm.includes('val currentPluginIds = plugins') &&
  dvm.split('in currentPluginIds').length - 1 === 3,
  'B3 old cards filtered by current plugin ids');
const nav = ui('AppNav.kt');
ok(detail.includes('val scopedTracks = remember(visibleIndexed)') &&
  detail.includes('onPlayAll(false, scopedTracks)') &&
  detail.includes('onCollect(scopedTitle, scopedTracks)') &&
  detail.includes('val prefetchTracks = remember(') &&
  nav.includes('onDetailPlayAll = { shuffle, scopedTracks ->'),
  'suggestion1 artist scope buttons/header/prefetch');
ok(player.includes('标题防折行') &&
  player.includes('softWrap = false,\n                overflow = TextOverflow.Ellipsis,\n                modifier = Modifier.weight(1f),'),
  'suggestion2 pace title no wrap');
ok(ds.includes('key(cardWidthContinue)') &&
  ds.includes('cardWidthChart.name + "|"') &&
  ds.split('discover-banner|').length - 1 === 5,
  'suggestion3 card width keys continue/chart/banner');

console.log('fix263-verify', n, 'ok');
