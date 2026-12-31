import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const ui = f => r('android/app/src/main/java/com/musicfusion/app/ui/' + f);
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.84"') && b.includes('?: 584000'), 'version 0.5.84');
ok(s.includes('"0.5.84"') && s.includes('"fix264"'), 'server fix264');
const mp = ui('MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175 unchanged');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107 unchanged');

const ds = ui('DiscoverScreen.kt');
const dvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
const player = ui('PlayerScreen.kt');
const theatre = ui('MvTheatreScreen.kt');
const detail = ui('CollectionDetailScreen.kt');
const mine = ui('MineScreen.kt');
const nav = ui('AppNav.kt');
const dss = r('android/app/src/main/java/com/musicfusion/app/settings/DiscoverSourceSettingsStore.kt');
const navStore = r('android/app/src/main/java/com/musicfusion/app/settings/NavSettingsStore.kt');
const priority = r('android/app/src/main/java/com/musicfusion/app/settings/SearchPriority.kt');
const batchTest = r('android/app/src/test/java/com/musicfusion/app/ui/DiscoverBatchTest.kt');
const priorityTest = r('android/app/src/test/java/com/musicfusion/app/settings/SearchPriorityTest.kt');

// 1 专题封面自定义：三选+横幅来源/展示+自制图六母题+持久化
ok(dss.includes('enum class TopicDetailCoverMode') &&
  dss.includes('CUSTOM_ART("自制固定图")') &&
  dss.includes('enum class TopicBannerCoverSource') &&
  dss.includes('enum class TopicBannerCoverDisplay') &&
  dss.includes('KEY_TOPIC_DETAIL_COVER') &&
  dss.includes('KEY_TOPIC_BANNER_SOURCE') &&
  dss.includes('KEY_TOPIC_BANNER_DISPLAY'),
  'topic cover settings persisted');
ok(ds.includes('fun TopicCoverArt(') &&
  ds.includes('"daily" ->') && ds.includes('"classic" ->') &&
  ds.includes('日出') && ds.includes('黑胶') &&
  ds.includes('showLabel = false'),
  'topic custom art six motifs');
ok(detail.includes('TopicCoverArt(') &&
  detail.includes('lockedFirstCover') &&
  detail.includes('RANDOM_TRACK') &&
  detail.includes('delay(\n                                        4_000)') &&
  detail.includes('detail.topicId'),
  'detail cover three modes');
ok(ds.includes('state.topicFirstCovers[banner.id]') &&
  ds.includes('.TopicBannerCoverDisplay.BACKGROUND') &&
  ds.includes('背景图暗色渐变罩') &&
  dvm.includes('rememberTopicFirstCover(') &&
  dvm.includes('TOPIC_FIRST_COVERS_KEY') &&
  dvm.includes('topicId = banner.id'),
  'banner cover source/display + first cover cache');
ok(mine.includes('"专题封面"') &&
  mine.includes('topicDetailCoverMode') &&
  nav.includes('topicDetailCoverMode ='),
  'topic cover settings ui + wiring');

// 2 专题匹配过滤：只 hot/douyin/artists，单测正反例
ok(ds.includes('fun isTopicTitleMismatch(') &&
  ds.includes('fun isTopicArtistMismatch(') &&
  ds.includes('setOf("hot", "douyin", "artists")') &&
  ds.includes('TOPIC_GENERIC_SUFFIX'),
  'topic mismatch logic scoped');
ok(dvm.includes('isTopicTitleMismatch(') &&
  dvm.includes('isTopicArtistMismatch(') &&
  batchTest.includes('topicMismatchFilterHotDouyinArtists'),
  'topic filter applied + tests');

// 3 胶囊自定义：两行默认/标注开关/高度不变/持久化
ok(navStore.includes('capsuleTwoLine: Boolean = true') &&
  navStore.includes('capsuleBadgeVisible: Boolean = true') &&
  navStore.includes('KEY_CAPSULE_TWO_LINE'),
  'capsule settings persisted defaults');
ok(player.includes('twoLine: Boolean = true') &&
  player.includes('badgeVisible: Boolean = true') &&
  player.includes('if (badgeVisible)') &&
  player.includes('if (twoLine)') &&
  player.includes('capsuleTitle.length > 26'),
  'capsule two line + badge toggle + shrink');
ok(mine.includes('"播放胶囊"') &&
  mine.includes('onCapsuleTwoLineChange') &&
  nav.includes('twoLine = navSettings.capsuleTwoLine'),
  'capsule settings ui + wiring');

// 4 MV横竖屏图标重画：左当前右目标箭头指右
const rotLand = r('android/app/src/main/res/drawable/ic_screen_rotation_to_landscape.xml');
const rotPort = r('android/app/src/main/res/drawable/ic_screen_rotation.xml');
ok(rotLand.includes('左手机竖着') && rotLand.includes('右手机横着') &&
  rotLand.includes('M3.7,6.5h4.6') && rotLand.includes('M13.2,9h7.6'),
  'portrait state icon left portrait right landscape');
ok(rotPort.includes('左手机横着') && rotPort.includes('右手机竖着') &&
  rotPort.includes('M3.2,9h7.6') && rotPort.includes('M16.7,6.5h4.6'),
  'landscape state icon mirrored');
ok(theatre.includes('fix264 重画') &&
  theatre.includes('ic_screen_rotation_to_landscape'),
  'theatre uses redrawn icons, rest frozen');

// 5 下拉不回弹：finishPull 三路兜底+回弹动画，门槛冻结
ok(ds.includes('fun finishPull()') &&
  ds.includes('onPostFling') &&
  ds.includes('PointerEventType') &&
  ds.includes('tween(220)') &&
  ds.includes('下拉不回弹根因'),
  'pull rebound finishPull all paths');
ok(ds.includes('const val PULL_HOLD_MS = 350L') &&
  ds.includes('(pullDistance * 1.6f).toDp()') &&
  ds.includes('36.dp.toPx()'),
  'pull distance and 350ms gate frozen');

// 6 平台下拉排序：四表面同规则+设置+单测
ok(priority.includes('object PluginDropdownSort') &&
  priority.includes('commonParticipates') &&
  dss.includes('enum class PluginDropdownSortMode') &&
  dss.includes('pluginDropdownCommonParticipates: Boolean = false'),
  'dropdown sort logic + settings');
ok(dvm.includes('fun dropdownSorted(') &&
  (dvm.match(/dropdownSorted\(/g) || []).length >= 8 &&
  dvm.includes('installedAtMs') &&
  dvm.includes('resortDropdownNames()'),
  'dropdown sort all vm paths + import time');
// 审查B2 主路径切片断言：loadOnlineSection 三名单
// 必须走 dropdownSorted，不许旧 sortedBy 板块序
const loadSection = dvm.slice(
  dvm.indexOf('fun loadOnlineSection('),
  dvm.indexOf('fun onSelectOnlinePlugin(') > 0
    ? dvm.indexOf('fun onSelectOnlinePlugin(')
    : dvm.indexOf('fun loadOnlineSection(') + 20000);
ok(loadSection.includes('playlistPlugins = dropdownSorted(') &&
  loadSection.includes('chartPlugins = dropdownSorted(') &&
  loadSection.includes('mvSectionPlugins = dropdownSorted(') &&
  !loadSection.includes('.sortedBy { playlistOrder') &&
  !loadSection.includes('.sortedBy { chartOrder') &&
  !loadSection.includes('.sortedBy { mvOrder'),
  'B2 loadOnlineSection dropdownSorted main path');
ok((dvm.match(/searchCommonNames = sectionFavorites\(/g) || [])
    .length >= 3 &&
  dvm.includes('导入时间异步到达后'),
  'B2 searchCommonNames synced + import time resort');
// 审查B1 全限定扩展调用零残留
ok(!ds.includes('.androidx.compose.ui.input.pointer') &&
  !detail.includes('.androidx.compose.ui.draw.clip') &&
  ds.includes('import androidx.compose.ui.input.pointer.pointerInput') &&
  detail.includes('import androidx.compose.ui.draw.clip'),
  'B1 no fully qualified extension calls');
ok(ds.includes('PluginDropdownSort.sort(') &&
  ds.includes('state.searchCommonNames'),
  'search results dropdown sorted');
ok(mine.includes('"平台下拉排序"') &&
  mine.includes('pluginDropdownSortMode') &&
  priorityTest.includes('pluginDropdownSortCommonFirstByName') &&
  priorityTest.includes('pluginDropdownSortByImportTime'),
  'dropdown sort settings ui + tests');

// 7 搜索返回直达发现页，清空回空白态保持
ok(ds.includes('结果/历史/联想任一态返回直达发现页') &&
  !ds.includes('searchMode = SearchPageMode.HISTORY\n                } else {\n                    searchOpen = false'),
  'search back direct to discover');
ok(ds.includes('清搜索词（×/删空）回空词态'),
  'clear keyword back to blank kept');

// 8 步调面板美化：160dp/标题不截断/按钮完整/×保留
ok(player.includes('Modifier.width(160.dp)') &&
  player.includes('面板加宽后标题完整显示不截断') &&
  player.includes('关闭歌词步调面板') &&
  player.includes('buttonSize = 48.dp, iconSize = 28.dp'),
  'pace panel beautified');

console.log('fix264-verify', n, 'ok');
