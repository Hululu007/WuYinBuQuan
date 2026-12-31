import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const ui = f => r('android/app/src/main/java/com/musicfusion/app/ui/' + f);
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.83"') && b.includes('?: 583000'), 'version 0.5.83');
ok(s.includes('"0.5.83"') && s.includes('"fix263"'), 'server fix262');
const mp = ui('MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175 unchanged');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107 unchanged');

const ds = ui('DiscoverScreen.kt');
const dss = r('android/app/src/main/java/com/musicfusion/app/settings/DiscoverSourceSettingsStore.kt');
const dvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
const nav = ui('AppNav.kt');
const mine = ui('MineScreen.kt');
const player = ui('PlayerScreen.kt');

// 1 专题六模板：封面+文案+歌曲列表详情页，默认继续听上
for (const t of ['每日推荐', '新歌速递', '热门歌曲', '热门歌手', '抖音热歌', '经典老歌']) {
  ok(ds.includes('"' + t + '"'), 'topic template ' + t);
}
ok(ds.includes('enum class DiscoverTopicKind') &&
  ds.includes('val searchKeyword') && ds.includes('val coverUrl') &&
  ds.includes('val custom'), 'topic extensible structure');
ok(ds.includes('DiscoverTopicKind.ARTISTS') &&
  ds.includes('fun <T> groupByArtist('), 'artist grouping logic');
ok(ds.includes('onOpenTopic: (DiscoverBanner) -> Unit') &&
  ds.split('DiscoverTopicBanner(\n                            state, cardWidthBanner, onOpenTopic)').length - 1 === 5,
  'banner opens detail not search');
ok(dvm.includes('fun onOpenTopic(') &&
  dvm.includes('CollectionDetailUi(') &&
  dvm.includes('banner.searchKeyword') &&
  dvm.includes('groupByArtist(') &&
  dvm.includes('description = banner.copy'),
  'topic detail loads songs with copy');
ok(nav.includes('onOpenTopic =\n                        container.discoverViewModel::onOpenTopic') ||
  nav.includes('discoverViewModel::onOpenTopic'), 'topic wired');
ok(dss.includes('DiscoverBannerAnchor.BEFORE_CONTINUE') &&
  dss.includes('KEY_BANNER_ANCHOR_FIX262') &&
  dss.includes('enum class DiscoverBannerAnchor'),
  'banner default continue + migration, five anchors kept');
for (const a of ['BEFORE_CONTINUE', 'BEFORE_PLAYLIST', 'BEFORE_MV', 'BEFORE_CHART', 'BEFORE_RECENT']) {
  ok(dss.includes(a), 'anchor kept ' + a);
}
const batchTest = r('android/app/src/test/java/com/musicfusion/app/ui/DiscoverBatchTest.kt');
ok(batchTest.includes('topicTemplatesSixWithCopyAndKind') &&
  batchTest.includes('topicArtistsGroupedSingerThenHotSongs'),
  'topic logic tests');

// 2 MV全屏布局
const theatre = ui('MvTheatreScreen.kt');
ok(theatre.includes('合并成一个胶囊背景') &&
  theatre.includes('±10s 垂直居中贴两端大间距防误触') &&
  theatre.includes('Arrangement.SpaceBetween') &&
  theatre.includes('.padding(horizontal = 32.dp)'),
  'theatre seek10 ends centered');
const progressRow = theatre.slice(theatre.indexOf('合并成一个胶囊背景'));
ok(progressRow.includes('共用上方胶囊底，本行不再单独有底') &&
  progressRow.indexOf('Slider(') <
    progressRow.indexOf('共用上方胶囊底'),
  'progress+control one capsule bg');
const bottomRow = theatre.slice(theatre.indexOf('倍速左端/横竖屏右端'));
ok(bottomRow.includes('MvSpeedButton(') &&
  bottomRow.includes('ic_screen_rotation') &&
  bottomRow.indexOf('MvSpeedButton(') <
    bottomRow.indexOf('ic_player_prev') &&
  bottomRow.indexOf('ic_screen_rotation') >
    bottomRow.indexOf('ic_player_next'),
  'speed/rotation at play row ends evenly');

// 3 卡片宽度模式每段可选，旧尺寸保留，默认新递进
ok(dss.includes('enum class DiscoverCardWidthMode') &&
  dss.includes('SQUARE("方卡")') && dss.includes('WIDE("横卡")') &&
  dss.includes('FULL("全幅")'), 'card width modes');
for (const f of ['cardWidthContinue', 'cardWidthPlaylist', 'cardWidthMv',
  'cardWidthChart', 'cardWidthBanner']) {
  ok(dss.includes(f) && ds.includes(f) && mine.includes(f) &&
    nav.includes(f), 'card width section ' + f);
}
ok(dss.includes('cardWidthChart: DiscoverCardWidthMode =\n        DiscoverCardWidthMode.SQUARE'),
  'chart two-column default');
ok(ds.includes('原一次显两个半的旧尺寸') &&
  ds.includes('DiscoverCardWidthMode.SQUARE -> 132.dp') &&
  ds.includes('DiscoverCardWidthMode.WIDE -> 240.dp'),
  'mv old square kept, wide default');
ok(mine.includes('卡片宽度') && mine.includes('DiscoverCardWidthMode.entries'),
  'card width settings UI');

// 4 下拉换批拉不动修复
ok(ds.includes('36.dp.toPx()') && ds.includes('onPreScroll') &&
  ds.includes('(pullDistance * 1.6f).toDp()') &&
  ds.includes('短拉触发'), 'pull short threshold amplified follow');

// 5 计时对齐档真居中+默认第一，歌词独立，删重复标题
const control = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerControlSettingsStore.kt');
const enumBlock = control.slice(control.indexOf('enum class TimeLabelPosition'));
ok(enumBlock.indexOf('BELOW_ALIGNED_SEEK10') <
    enumBlock.indexOf('SAME_ROW_AS_SEEK10') &&
  enumBlock.indexOf('SAME_ROW_AS_SEEK10') <
    enumBlock.indexOf('BELOW_PROGRESS'),
  'aligned option first');
ok(control.includes('val timeLabelPosition: TimeLabelPosition =\n        TimeLabelPosition.BELOW_ALIGNED_SEEK10') &&
  control.includes('time_label_position_fix262'),
  'aligned default + migration');
ok(player.includes('计时数字中心与 ±10s 中心同一垂直线') &&
  player.includes('Modifier.width(44.dp)'),
  'timing true center in 44dp box');
const editor = ui('PlayerAppearanceEditor.kt');
ok(!editor.includes('"歌词样式特效"') &&
  editor.includes('"歌词展现特效"'),
  'duplicate lyric style header removed');
ok(editor.includes('TimeLabelPosition.entries.forEach'),
  'editor same options, lyric store independent via prefix');
ok(control.includes('keyPrefix') &&
  !control.includes('dao.get("player." + name)'),
  'lyric timing independent store');

// 6 歌词全屏睡眠/步调贴边，面板开双隐藏，关闭/保存恢复
ok(player.includes('图标贴左右屏幕边缘') &&
  player.includes('.offset(x = -tokens.screenPadding)') &&
  player.includes('.offset(x = tokens.screenPadding)'),
  'sleep/pace edge docked');
ok(player.includes('appearance.showLyricSleepButton &&\n                !lyricPaceOpen') &&
  player.includes('appearance.showLyricPaceButton &&\n                !lyricPaceOpen'),
  'pace panel hides both icons');
ok(player.includes('onClose = { lyricPaceOpen = false }') &&
  player.includes('onClick = { onSave(); onClose() }'),
  'close/save restores icons');

// 7 点歌词直达全屏 + 返回路线逐级回，K歌样板不破坏
ok(player.includes('点播放详情歌词直达歌词全屏') &&
  player.includes('onOpenLyrics = { lyricFullscreen = true }'),
  'lyric tap fullscreen');
const pvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(pvm.includes('inMvSurface') && pvm.includes('串到 MV 搜索'),
  'lyric search not routed to mv from music detail');
const modeLogic = r('android/app/src/main/java/com/musicfusion/app/player/ModeReturnLogic.kt');
ok(modeLogic.includes('fun pushRoute(') && modeLogic.includes('fun popRoute(') &&
  modeLogic.includes('K歌链路为样板不入栈'), 'route stack logic');
ok(nav.includes('playerRouteStack') && nav.includes('pushPlayerRoute("MV")') &&
  nav.includes('pushPlayerRoute("MUSIC")') &&
  nav.includes('ModeReturnLogic.popRoute'),
  'route stack wired both directions');
ok(nav.includes('karaokeReturnToMv') && nav.includes('resumeAfterKaraoke'),
  'karaoke return sample kept');
const modeTest = r('android/app/src/test/java/com/musicfusion/app/player/ModeReturnLogicTest.kt');
ok(modeTest.includes('返回路线逐级弹栈发现MV听歌'), 'route stack test');

// 8 胶囊听歌标注（fix263 移最左侧竖向）
ok(player.includes('模式标注移胶囊最左侧竖向') &&
  player.includes('?: "听歌"'), 'capsule music badge');

console.log('fix262-verify', n, 'ok');
