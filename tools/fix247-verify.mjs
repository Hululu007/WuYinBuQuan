import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.84"') && b.includes('?: 584000'), 'version 0.5.71');
ok(s.includes('"0.5.84"') && s.includes('"fix264"'), 'server fix261');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 38/175 28/107');

const player = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
// 1 音质去前缀上一首左侧、倍速下一首右侧、中间胶囊去掉
ok(!player.includes('prefix = "音质 "'), 'no quality prefix anywhere');
ok(player.includes('中间居中音质胶囊去掉'), 'center quality capsule removed');
ok(player.includes('播放行五钮：音质/上一首/播放/下一首/倍速'),
   'five button play row');
const rowStart = player.indexOf('播放行五钮');
const order = ['QualityDropdown(', '"上一首"', '"播放"',
  '"下一首"', 'SpeedDropdown(']
  .map(t => player.indexOf(t, rowStart));
ok(order.every((v, i) => v > rowStart &&
  (i === 0 || v > order[i - 1])), 'play row order quality prev play next speed');
ok(player.includes('PLAYBACK_SPEEDS') &&
   player.includes('listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)'),
   'speed options');
ok(player.includes('playbackSpeedLabel'), 'speed label');
// 4 全屏删快捷行音质、五钮共用 PlayerControls
ok(player.includes('删中间 -10/睡眠/+10 行'),
   'fullscreen shortcut quality removed');
ok((player.match(/playbackSpeed = playbackSpeed/g) || []).length >= 4,
   'speed wired classic stage fullscreen controls');

// 3 歌词空档/可视化下多行/扫光
ok(player.includes('lyricInGap') && player.includes('♪ 间奏 · 下一句即将开始'),
   'gap preview');
ok(player.includes('空白文本行不占当前句'), 'blank lines filtered');
ok(player.includes('pseudoLyricWords') &&
   player.includes('当前句放大逐字扫光恢复'), 'pseudo word sweep');
ok(player.includes('.take(if (expanded) 7 else 8)'),
   'detail next eight lines under visualizer fix249');
ok(!player.includes('(vizHeight + 24).dp'),
   'visualizer reserve removed');

// 2 队列标题行快捷入口 + 倍速真实变速接线
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('标题行最右：播放方式第二个快捷入口'), 'queue title shortcuts');
ok(nav.includes('cyclePlayOrder()') &&
   nav.includes('ic_sleep_alarm'), 'queue order and sleep icons');
ok(nav.includes('onPlaybackSpeedChange') &&
   nav.includes('setPlaybackSpeed(rate)'), 'speed wiring');
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vm.includes('fun setPlaybackSpeed(rate: Float)') &&
   vm.includes('queue.setSpeed(rate)'), 'real speed change');
ok(vm.includes('退出 MV 恢复用户听歌倍速'), 'mv exit restores speed');


// 阻断小修1 五钮等宽居中 + 胶囊去实际小字
const fiveRow = player.slice(rowStart,
  player.indexOf('ControlHintOverlay(', rowStart));
ok((fiveRow.match(/Modifier\.weight\(1f\)/g) || []).length === 5 &&
   !fiveRow.includes('118.dp') && !fiveRow.includes('82.dp'),
   'five row equal weight boxes narrowed');
ok((fiveRow.match(/Modifier\.size\(44\.dp\)/g) || []).length === 2,
   'prev next equal width play centered');
ok(fiveRow.includes('showActualNote = false') &&
   fiveRow.includes('compact = true'),
   'quality capsule no actual note');
const qd = r('android/app/src/main/java/com/musicfusion/app/ui/QualityDropdown.kt');
ok(qd.includes('showActualNote: Boolean = true') &&
   qd.includes('if (showActualNote && actual != null'),
   'actual note guarded');
// 阻断小修2 间奏空档伪逐字封顶判定 + 普通行单测
ok(player.includes('fun pseudoLyricEndMs(') &&
   player.includes('else -> pseudoLyricEndMs(current, next.startMs)'),
   'gap uses pseudo capped end');
const gapTest = r('android/app/src/test/java/com/musicfusion/app/ui/LyricGapSpeedTest.kt');
ok(gapTest.includes('普通行endMs等于下一句开始也判间奏空档') &&
   gapTest.includes('真结束与真逐字空档判定不被封顶提前'),
   'gap ordinary line unit tests');
// 追加 MV 详情两行：画质/倍速/桌面歌词/歌词校准；爱心/下载/分享
const mv = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
const mvRow = mv.slice(mv.indexOf('private fun MvDetailActionRow'));
const mvOrder = ['mvQualityShortLabel', 'MvSpeedButton', 'MvSleepTimerButton',
  'ic_visualizer', 'ic_player_favorite', 'description = "桌面歌词"',
  'ic_lyric_adjust', 'ic_player_download'].map(s => mvRow.indexOf(s));
ok(mvOrder.every((v, i) => v >= 0 &&
  (i === 0 || v > mvOrder[i - 1])),
  'mv action order quality speed sleep settings fav lrc calibration download fix254');
ok(mvRow.includes('"LRC"') &&
   mvRow.includes('description = "下载 MV"') &&
   !mvRow.includes('Text(\n                        "下载 MV"') &&
   mvRow.includes('下载到本地（离线）') &&
   mvRow.includes('下载到 NAS 服务器'),
   'mv download icon dropdown kept, no text button');
ok(nav.includes('val toggleDesktopLyric') &&
   nav.includes('onToggleDesktopLyric = toggleDesktopLyric') &&
   player.includes('desktopLyricOn = desktopLyricOn'),
   'desktop lyric shared toggle threaded to mv detail');


// 追加 MV 队列上下支/自动连播
const vmq = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vmq.includes('fun setMvQueue(') &&
   vmq.includes('fun playPreviousMv()') &&
   vmq.includes('fun playNextMv()') &&
   vmq.includes('fun onMvEnded()') &&
   vmq.includes('playMvQueueAt(next, autoSkip = true)'),
   'mv queue prev next auto advance');
ok(nav.includes('mvQueueSources()') &&
   nav.includes('queueList.mapNotNull'),
   'discover and channel lists enqueue in order');
const chan = r('android/app/src/main/java/com/musicfusion/app/ui/MvChannelScreen.kt');
ok(chan.includes('onPlayCandidate(candidate, state.candidates)') &&
   chan.includes('onPlayCandidate(candidate, state.recommended)'),
   'channel search recommend queue order');
const mvPlayer = r('android/app/src/main/java/com/musicfusion/app/player/MvPlayer.kt');
ok(mvPlayer.includes('Player.STATE_ENDED) onEnded()'),
   'mv ended callback');
const mvOrder2 = ['"上一支"', '"暂停" else "播放"',
  '"下一支"'].map(s => mv.indexOf(s));
ok(mvOrder2.every((v, i) => v >= 0 &&
  (i === 0 || v > mvOrder2[i - 1])),
  'prev next around play pause in progress row');
ok(mv.includes('queueIndex > 0') &&
   mv.includes('queueIndex < queueSize - 1'),
   'queue ends disabled');


const theatre = r('android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt');
ok(theatre.includes('onNextMv') && theatre.includes('onPreviousMv') &&
   theatre.includes('"上一支"') && theatre.includes('"下一支"') &&
   !theatre.includes('onNext: () -> Unit'),
   'theatre prev next mv queue only');
ok(player.includes('onNextMv = onPlayNextMv') &&
   player.includes('onPreviousMv = onPlayPreviousMv') &&
   !player.includes('onNext = onNext, onPrevious = onPrevious'),
   'theatre not wired to song queue');
ok(vmq.includes('wasTheatre') &&
   vmq.includes('applyMvEvent(MvEvent.ToggleTheatre)'),
   'queue switch keeps theatre fullscreen');

console.log(`fix247-verify ${n} ok`);
