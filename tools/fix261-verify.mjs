import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const ui = f => r('android/app/src/main/java/com/musicfusion/app/ui/' + f);
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.85"') && b.includes('?: 585000'), 'version 0.5.85');
ok(s.includes('"0.5.85"') && s.includes('"fix265"'), 'server fix261');
const mp = ui('MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175 unchanged');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107 unchanged');

// 1 下拉换一批根因：步进2环绕 + 三段首卡必变 + 逐段报数
const ds = ui('DiscoverScreen.kt');
ok(ds.includes('const val STEP = 2') && ds.includes('fun period('),
  'step by visible cards');
ok(ds.includes('indexed.drop(offset) + indexed.take(offset)'),
  'wrap rotate pool');
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
ok(vm.includes('fun findNextBatch(') && vm.includes('sectionFirsts'),
  'per-section first-card guarantee');
ok(ds.includes('换了" + changed[i] + "张') &&
  ds.includes('pools[i] <= STEP'), 'per-section changed/exhausted message');
// fix261小修 B1：计数按可见前两张逐位变化，不按窗口6
// 集合（池3-6集合恒不变否决首卡必变、误报已是全部）
ok(ds.includes('frontIdentities(') &&
  ds.includes('windowBatch(list, batch, STEP)') &&
  !ds.includes('visibleIdentities'),
  'front-two identity counting');
// fix263 计数改常用池口径 frontIdentitiesCommon
ok(vm.includes('logic.windowIdentitiesCommon(') &&
  vm.includes('logic.refreshMessage(pools, changed, time)'),
  'vm counts front-two + refresh wording');
const nav = ui('AppNav.kt');
ok(nav.includes('discoverRefreshMessage'), 'message above capsule');
const batchTest = r('android/app/src/test/java/com/musicfusion/app/ui/DiscoverBatchTest.kt');
ok(batchTest.includes('firstTwoVisibleAlwaysChange'), 'batch first-two test');
ok(batchTest.includes('poolsThreeToSixAllSectionCombosChange') &&
  batchTest.includes('batchMessageMixedPoolsWording') &&
  batchTest.includes('listOf(18, 6, 20)'),
  'pool 3-6 combos + mixed wording tests');

// 2 NAS专题全幅banner自动滚动按住暂停+锚点+默认模板+去关键词行
ok(ds.includes('fun DiscoverTopicBanner(') &&
  ds.includes('HorizontalPager') &&
  ds.includes('collectIsPressedAsState') &&
  ds.includes('delay(3_500)'), 'banner auto-scroll press pause');
ok(ds.includes('DEFAULT_BANNERS') && ds.includes('"抖音热歌"') &&
  ds.includes('"经典老歌"'), 'default banner templates');
ok(!ds.includes('DiscoverRecommendRow('), 'keyword row removed');
for (const a of ['BEFORE_CONTINUE', 'BEFORE_PLAYLIST', 'BEFORE_MV',
  'BEFORE_CHART', 'BEFORE_RECENT']) {
  ok(ds.includes('DiscoverBannerAnchor.' + a) ||
    ds.includes('.' + a), 'banner anchor ' + a);
}
const dss = r('android/app/src/main/java/com/musicfusion/app/settings/DiscoverSourceSettingsStore.kt');
ok(dss.includes('enum class DiscoverBannerAnchor') &&
  dss.includes('BEFORE_CHART("榜单上")') &&
  dss.includes('discover.banner_anchor'), 'banner anchor setting persisted');
const mine = ui('MineScreen.kt');
ok(mine.includes('专题横幅') && mine.includes('横幅位置'),
  'banner anchor settings UI');
ok(nav.includes('bannerAnchor =\n                        discoverSourceSettings.bannerAnchor') ||
  nav.includes('discoverSourceSettings.bannerAnchor'),
  'banner anchor wired');

// 3 MV卡加宽16:9，宽度递进 132<240<全幅
// fix262 MV/歌单宽度模式化：横卡240封面16:9、方卡132保留
ok(ds.includes('DiscoverCardWidthMode.WIDE -> 240.dp') &&
  ds.includes('aspectRatio(16f / 9f)'), 'mv card 240dp 16:9');
ok(ds.includes('DiscoverCardWidthMode.SQUARE -> 132.dp'),
  'playlist square card 132dp');

// 4 睡眠/步调两端停靠不遮歌词，面板开隐藏睡眠左歌词右调整
const player = ui('PlayerScreen.kt');
ok(player.includes('贴两端停靠成栏') &&
  player.includes('!lyricPaceOpen'), 'rails + pace hides sleep');
ok(!player.includes('Alignment.CenterStart') ||
  player.indexOf('贴两端停靠') > 0, 'no overlay rails');

// 5 歌词全屏设置补全顺序+完全独立存储
const editor = ui('PlayerAppearanceEditor.kt');
const invoke = editor.slice(editor.indexOf('if (lyricMode) {'));
const order = ['sectionDisplay()', 'sectionIconFx()',
  'sectionCoverLyric()', 'sectionVisualizer()',
  'sectionProgress()', 'sectionTiming()',
  'sectionBackground()'].map(x => invoke.indexOf(x));
ok(order.every((v, i) => v >= 0 && (i === 0 || v > order[i - 1])),
  'lyric settings order');
ok(player.includes('lyricMode = true') &&
  player.includes('歌词全屏设置'), 'lyric settings full editor');
const container = r('android/app/src/main/java/com/musicfusion/app/AppContainer.kt');
ok(container.includes('lyricAppearanceSettingsStore') &&
  container.includes('lyricVisualizerSettingsStore') &&
  container.includes('keyPrefix = "lyric."'), 'lyric independent stores');
const control = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerControlSettingsStore.kt');
ok(!control.includes('dao.get("player." + name)'),
  'lyric control no fallback to detail');
ok(nav.includes('lyricAppearanceSettingsStore::setCoverStyle') ||
  nav.includes('.lyricAppearanceSettingsStore::setCoverStyle'),
  'lyric appearance wired separate');

// 6 计时第三档，详情/歌词各管各
ok(control.includes('BELOW_ALIGNED_SEEK10("进度条下方与±10s垂直对齐")'),
  'time label third option');
ok(player.includes('TimeLabelPosition.BELOW_ALIGNED_SEEK10'),
  'player controls third position');
ok(editor.includes('BELOW_ALIGNED_SEEK10'), 'editor preview third');

// 7 关键词行去掉后继续听与音源行间距
// fix263 追加：发现页范围行整行去掉（原 bottomPadding
// 收距口径作废），范围行只留搜索结果页一处
ok(!ds.includes('bottomPadding') &&
  (ds.match(/DiscoverScopeChips\(/g) || []).length === 2,
  'discover scope row removed in fix263');

// 8 fix261小修 I1 歌词动态背景真独立：双开关各管一面，
// 歌词开关独立启停状态机（详情关歌词开能播、歌词关停
// 背景保留待命不后台续播）
const mvSync = r('android/app/src/main/java/com/musicfusion/app/player/MvSync.kt');
ok(mvSync.includes('object DynamicBackgroundLogic') &&
  mvSync.includes('lyricSurfaceActive'),
  'dynamic background dual-switch logic');
const pvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(pvm.includes('fun setLyricDynamicBackground(') &&
  pvm.includes('fun setLyricSurfaceActive(') &&
  pvm.includes('desiredDynamicBackground()') &&
  pvm.includes('restoreRetainedMv(targetBackground = true)'),
  'lyric switch drives state machine');
ok(player.includes('onLyricSurfaceChange(lyricFullscreen)') &&
  nav.includes('::setLyricSurfaceActive') &&
  nav.includes('setLyricDynamicBackground('),
  'lyric surface + switch wired');
const bgTest = r('android/app/src/test/java/com/musicfusion/app/player/DynamicBackgroundLogicTest.kt');
ok(bgTest.includes('详情关歌词开在歌词面能播') &&
  bgTest.includes('歌词关在歌词面停背景不后台续播'),
  'dynamic background logic tests');
// AppContainer 注释漂移：歌词控制设置不回落详情份
ok(!container.includes('首次回落详情份迁移') &&
  container.includes('不回落读详情份'),
  'appcontainer comment aligned');

console.log('fix261-verify', n, 'ok');
