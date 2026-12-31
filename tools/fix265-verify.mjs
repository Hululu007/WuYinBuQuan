import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const ui = f => r('android/app/src/main/java/com/musicfusion/app/ui/' + f);
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.85"') && b.includes('?: 585000'), 'version 0.5.85');
ok(s.includes('"0.5.85"') && s.includes('"fix265"'), 'server fix265');
const mp = ui('MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175 unchanged');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107 unchanged');

const ds = ui('DiscoverScreen.kt');
const dvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
const player = ui('PlayerScreen.kt');
const theatre = ui('MvTheatreScreen.kt');
const detail = ui('CollectionDetailScreen.kt');
const mine = ui('MineScreen.kt');
const dss = r('android/app/src/main/java/com/musicfusion/app/settings/DiscoverSourceSettingsStore.kt');
const batchTest = r('android/app/src/test/java/com/musicfusion/app/ui/DiscoverBatchTest.kt');

// 1 专题封面随机动态：详情/横幅三选+避同张+池缓存回落
ok(dss.includes('RANDOM_TRACK("随机动态")') &&
  (dss.match(/RANDOM_TRACK\("随机动态"\)/g) || []).length === 2,
  'detail+banner random dynamic options');
ok(ds.includes('object TopicRandomCoverMemory') &&
  ds.includes('上次随机封面') &&
  detail.includes('TopicRandomCoverMemory') &&
  !detail.includes('4_000'),
  'random dynamic pick once avoid last, no 4s rotation');
ok(ds.includes('topicCoverPools[banner.id]') &&
  ds.includes('TopicBannerCoverSource.RANDOM_TRACK') &&
  dvm.includes('rememberTopicCoverPool(') &&
  dvm.includes('TOPIC_COVER_POOLS_KEY') &&
  mine.includes('"专题封面"'),
  'banner random pool cache + settings entry');

// 2 过滤强化：包含专题词/时长0/黑名单人数式+单测
ok(ds.includes('TOPIC_PHRASES.any { t.contains(it) }') &&
  ds.includes('durationMs == 0L') &&
  ds.includes('ARTIST_GENERIC_BLACKLIST') &&
  ds.includes('ARTIST_HEADCOUNT') &&
  dvm.includes('track.durationMs)'),
  'topic filter strengthened');
ok(batchTest.includes('"200万人"') &&
  batchTest.includes('"DJ Snake"') &&
  batchTest.includes('isTopicTitleMismatch("海屿你", "douyin", 0L)'),
  'topic filter tests positive/negative');

// 3 封面兜底：缓存同歌+异步跨插件搜+不阻塞
ok(dvm.includes('backfillTopicCoversAsync(') &&
  dvm.includes('已缓存同歌') &&
  dvm.includes('plugin.search(keyword)') &&
  dvm.includes('take(12)') &&
  dvm.includes('generation != detailGeneration'),
  'topic cover fallback async cached+search');

// 4 MV图标：旧版恢复+同矢量旋转90+提示
const rotLand = r('android/app/src/main/res/drawable/ic_screen_rotation.xml');
const rotPort = r('android/app/src/main/res/drawable/ic_screen_rotation_to_landscape.xml');
ok(rotLand.includes('M5,11h8.5') && rotLand.includes('M11.5,4h3') &&
  rotLand.includes('M18.9,4.1L16.2,3.1L17.1,0.9z') &&
  rotLand.includes('恢复旧版'),
  'landscape icon restored old overlapping phones');
ok(rotPort.includes('android:rotation="90"') &&
  rotPort.includes('android:pivotX="12"') &&
  rotPort.includes('M5,11h8.5') && rotPort.includes('M11.5,4h3'),
  'portrait icon same vector rotated 90 CW');
ok(theatre.includes('description = if (landscape) "切换竖屏" else "切换横屏"') &&
  theatre.includes('fix265 横屏态图标恢复旧版'),
  'rotation tips portrait/landscape');

// 5 下拉加严：72dp+500ms+速度门+回弹保持
ok(ds.includes('const val PULL_HOLD_MS = 500L') &&
  ds.includes('const val PULL_THRESHOLD_DP = 72') &&
  ds.includes('object PullTriggerLogic') &&
  ds.includes('PULL_MAX_RELEASE_VELOCITY_DP_S = 300f') &&
  ds.includes('tween(220)') &&
  ds.includes('(pullDistance * 1.6f).toDp()'),
  'pull strict double gate + velocity + rebound');
ok(batchTest.includes('pullTriggerStrictDoubleGate'),
  'pull trigger tests');

// 6 换批常用保留：平台位固定+单卡保持+见底重拉
ok(ds.includes('commonRank: (T) -> Int') &&
  ds.includes('换批常用保留') &&
  ds.includes('fun <T> batchPeriod(') &&
  dvm.includes('sectionBatchPeriod(') &&
  dvm.includes('不拿其他插件顶替常用位'),
  'batch keeps common platform slots');
ok(batchTest.includes('windowBatchCommonKeepsCommonPlatformSlots') &&
  batchTest.includes('"网易云2", "酷狗2", "QQ2", "汽水2"'),
  'batch common slots tests');

// 7 步调面板新布局：左三档右箭头重置+底部保存关闭
ok(player.includes('左侧竖排步进三档') &&
  player.includes('右侧竖排上箭头/下箭头/重置') &&
  player.includes('最下面 √保存与 ×关闭') &&
  player.includes('偏移文字两行') &&
  player.includes('fillMaxWidth(0.84f)') &&
  player.includes('"歌词同步微调"'),
  'pace panel new layout');

// 阶段2小修 A/B：全窗口落批判定+封面严格全等
ok(ds.includes('fun <T> windowIdentitiesCommon(') &&
  dvm.includes('logic.windowIdentitiesCommon(') &&
  dvm.includes('st.chartCards, batch, chartWindowOf(st)') &&
  batchTest.includes('windowIdentitiesCommonFrontSingleCardsStillBatch'),
  'batch judgement full window identities');
ok(!dvm.includes('(artist.isBlank() ||') &&
  dvm.includes('严格歌名+歌手'),
  'cover fallback strict title+artist equality');

console.log('fix265-verify', n, 'ok');
