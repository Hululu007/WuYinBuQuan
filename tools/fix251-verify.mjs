import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.74"') && b.includes('?: 574000'), 'version 0.5.71');
ok(s.includes('"0.5.74"') && s.includes('"fix254"'), 'server fix251');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 42') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 32, 107)'),
   'counts 41/175 31/107');
// 1 图标+3秒提示共用组件
const tip = r('android/app/src/main/java/com/musicfusion/app/ui/ControlIconTip.kt');
ok(tip.includes('fun ControlIconTipButton') &&
   tip.includes('delay(3_000L)') &&
   tip.includes('fadeOut(tween(600))') &&
   tip.includes('offset(y = (-30).dp)'),
   'icon tip 3s fade above');
// 2 MV 全屏图标化+退出去重
const theatre = r('android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt');
ok(theatre.includes('ic_player_fullscreen_exit') &&
   !theatre.includes('"MV 详情"') &&
   theatre.includes('退出全屏/MV详情重复只留一个'),
   'theatre exit dedup icon');
ok(theatre.includes('ic_screen_rotation') &&
   theatre.includes('ic_player_prev') &&
   theatre.includes('ic_player_next') &&
   !theatre.includes('TheatreButton('),
   'theatre controls all icons');
// 3 MV 详情分享右上/来源印戳/画质胶囊简化
const mv = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
ok(mv.includes('右上分享图标') &&
   mv.includes('fun shareMv(') &&
   (mv.match(/ic_share/g) || []).length === 1,
   'mv share top only');
ok(mv.includes('来源名称换印戳显示') &&
   mv.includes('SourceStampCard(detail.pluginName)'),
   'mv source stamp row');
ok(mv.includes('mvQualityShortLabel(it)') &&
   mv.includes('胶囊简化描述，下拉具体分辨率') &&
   mv.includes('detail.qualityLabelOf(quality)'),
   'mv quality capsule short dropdown detailed');
ok(mv.includes('ic_player_fullscreen') &&
   mv.includes('ic_lyric_adjust'),
   'mv fullscreen/calibration icons');
const qlabel = r('android/app/src/main/java/com/musicfusion/app/plugin/MvQualityLabel.kt');
ok(qlabel.includes('fun mvQualityShortLabel') &&
   qlabel.includes('height >= 1080 -> "超清"'),
   'quality short label logic');
const qtest = r('android/app/src/test/java/com/musicfusion/app/plugin/MvQualityLabelTest.kt');
ok(qtest.includes('胶囊简化下拉具体'), 'quality short test');
// 4 歌词微调面板图标化
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('ic_lyric_up') && ps.includes('ic_lyric_down') &&
   ps.includes('ic_lyric_reset') && ps.includes('ic_lyric_save'),
   'lyric panel icons');
ok(ps.includes('步进自绘胶囊显数字') &&
   ps.includes('tokens.card.compositeOver(tokens.background)'),
   'lyric panel step row + contrast bg fix252');
ok(!ps.includes('Text("歌词后退 ↑")') &&
   !ps.includes('Text("保存生效")'),
   'lyric panel no text buttons');
// 5 上下首拉开与上行对齐
ok(ps.includes('五等分格与上行五图标同列对齐') &&
   ps.includes('"prev" -> -0.4f') &&
   ps.includes('"next" -> 0.4f'),
   'prev next aligned five cells');
// 6 K歌返回来源
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('karaokeReturnToMv') &&
   nav.includes('"返回 MV 详情"') &&
   nav.includes('MvMode.MV_DETAIL'),
   'karaoke return origin wiring');
const kar = r('android/app/src/main/java/com/musicfusion/app/ui/KaraokeScreen.kt');
ok(kar.includes('backLabel') && kar.includes('‹ $backLabel'),
   'karaoke back label by origin');
const pvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(pvm.includes('只暂停保留 MV 详情/队列/位置') &&
   pvm.includes('mvPlayer?.pause()'),
   'karaoke from mv pause retain detail');
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('开源许可 GitHub 仓库文字链接跳转') &&
   mine.includes('TextDecoration.Underline') &&
   mine.includes('append("GitHub 仓库")'),
   'license github text link');

// 7 小修 K歌会话优先于保留 MV 防叠播
ok(nav.indexOf('mode = NowPlayingMode.KARAOKE') <
   nav.indexOf('mode = NowPlayingMode.MV') &&
   nav.includes('K歌全屏/伴奏会话优先级高于保留 MV'),
   'karaoke session before retained mv');
ok(nav.indexOf('desktopKaraokeActive ->') <
   nav.indexOf('desktopMvActive ->'),
   'desktop lyric karaoke before mv');
const kvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/KaraokeViewModel.kt');
ok(kvm.includes('onAccompanimentPlaybackStarted') &&
   kvm.includes('pauseAccompanimentForTakeover'),
   'karaoke accompaniment takeover gates');
const cont = r('android/app/src/main/java/com/musicfusion/app/AppContainer.kt');
ok(cont.includes('karaokeViewModel.onAccompanimentPlaybackStarted') &&
   cont.includes('playerViewModel.pause()') &&
   cont.includes('pauseAccompanimentForTakeover()'),
   'container mutual pause wiring');
// 8 小修 MV详情/全屏全部控制图标提示+自动隐藏重置
ok(tip.includes('onInteraction') &&
   tip.includes('centerOverlayText') &&
   tip.includes('badgeText'),
   'tip button interaction overlay badge');
ok(mv.includes('底行控制全图标+3秒提示+重置隐藏') &&
   mv.includes('桌面歌词图标+3秒提示') &&
   mv.includes('controlsInteractionSeq') &&
   !mv.includes('sleepMenuOpen') &&
   mv.includes('onValueChangeFinished = resetControlsAutoHide'),
   'mv detail controls tip auto-hide reset');
ok(theatre.includes('controlsInteractionSeq') &&
   !theatre.includes('sleepMenuOpen') &&
   theatre.includes('onValueChangeFinished = resetControlsAutoHide') &&
   (theatre.match(/onInteraction = resetControlsAutoHide/g) || []).length >= 8,
   'mv theatre controls tip auto-hide reset');
ok(mv.includes('internal fun MvSeek10Button') &&
   mv.includes('centerOverlayText = "10"') &&
   mv.includes('badgeText = remainingMinutes'),
   'seek10 sleep use tip button');


// 9 追加 播放层同色遮罩/全屏全图标/右上总设置
ok(mv.includes('播放层文字/图标统一白色') &&
   mv.includes('Brush.verticalGradient') &&
   theatre.includes('播放层文字/图标统一白色') &&
   theatre.includes('Brush.verticalGradient'),
   'mv overlay same color scrim contrast');
ok(!theatre.includes('TextButton(') &&
   theatre.includes('倍速与总设置互换：倍速放右上角') &&
   theatre.includes('description = "MV播放控制"'),
   'theatre all icon functions settings top right');
ok(ps.includes('mvCustomizeOpen') &&
   ps.includes('onOpenCustomize = { mvCustomizeOpen = true }') &&
   mv.includes('showCustomize = false') && mv.includes('倍速与总设置互换：倍速放总设置原位置') && mv.includes('internal fun MvSpeedButton') && theatre.includes('MvSpeedButton('),
   'mv detail theatre customize overlay wiring');

console.log(`fix251-verify ${n} ok`);
