import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.73"') && b.includes('?: 573000'), 'version 0.5.71');
ok(s.includes('"0.5.73"') && s.includes('"fix253"'), 'server fix249');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 41') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 31, 107)'),
   'counts 38/175 28/107');
// 1 队列标题第二行
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('正在播放第') && nav.includes('共 ${queueTracks.size} 首'),
   'queue title second line');
ok(!nav.includes('播放列表（${queueTracks.size} 首）'), 'queue title no bracket count');
// 2 封面取色全局跟随
const pal = r('android/app/src/main/java/com/musicfusion/app/ui/theme/CoverPalette.kt');
ok(pal.includes('synthesizeCoverBase') && pal.includes('hueDistance'),
   'hue cluster synthesize');
ok(pal.includes('GRAY_COVER_FALLBACK_HUE'), 'gray cover fallback hue');
ok(pal.includes('immersivePaletteFrom'), 'immersive palette');
const img = r('android/app/src/main/java/com/musicfusion/app/ui/theme/CoverImage.kt');
ok(img.includes('synthesizeCoverBase(') && img.includes('CoverSwatchSample'),
   'extractor uses cluster base');
const theme = r('android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt');
ok(theme.includes('coverPalette: CoverPalette?') &&
   theme.includes('animateColorAsState') && theme.includes('tween<Color>(700)'),
   'theme global follow crossfade 700ms');
ok(theme.includes('Brush.verticalGradient'), 'theme gradient background');
ok(nav.includes('coverPalette = if (themeSettings.coverFollowGlobal)') && nav.includes('coverPalette = if (themeSettings.coverFollowPlayer)'), 'appnav hoisted palette gated fix250');
// 3 MV 控制层
const mv = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
ok(mv.includes('MvSeek10Button') && mv.includes('MvSleepTimerButton'),
   'mv seek10 sleep buttons');
ok(mv.includes('控制行缩窄拉长进度条'), 'mv compact control row');
ok(mv.includes('睡眠定时/全屏同行两端'),
   'mv sleep fullscreen row ends fix250');
const th = r('android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt');
ok(th.includes('SCREEN_ORIENTATION_LANDSCAPE') &&
   !th.includes('SCREEN_ORIENTATION_SENSOR_LANDSCAPE') &&
   th.includes('SCREEN_ORIENTATION_UNSPECIFIED'),
   'theatre deterministic landscape restore');
ok(th.includes('screenWidthDp > configuration.screenHeightDp') &&
   th.includes('mutableStateOf(windowLandscape)'),
   'theatre landscape init from window');
ok(pal.includes('hslColorForContrast') &&
   pal.includes('contrastRatio(base, text) >= 4.5f'),
   'immersive contrast clamp 4.5');
const covTest = r('android/app/src/test/java/com/musicfusion/app/ui/CoverImmersiveTest.kt');
ok(covTest.includes('全色相沉浸调色文字对比度达标') &&
   covTest.includes('0 until 360 step 5'),
   'all hues contrast test');
ok(r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/KaraokeViewModel.kt').includes('歌名+歌手定位') &&
   r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/KaraokeViewModel.kt').includes('normalizeArtists(itemArtists) == targetArtists'),
   'karaoke locate by title and artists');
const ps249 = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps249.includes('去方形外框') && !ps249.includes('唱机底座'),
   'turntable no square frame');
ok(th.includes('歌名/歌手/音源·画质分行'), 'theatre info lines');
ok(th.includes('MvSeek10Button') && th.includes('MvSpeedButton') &&
   !th.includes('MvSleepTimerButton'),
   'theatre seek10 speed no sleep fix253');
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('detail = mvDetail') &&
   ps.includes('coverPalette = coverPalette'),
   'player wiring mv detail palette');
// 追加 MV 桌面歌词手动匹配
ok(mv.includes('桌面歌词未匹配') && mv.includes('MvManualLyricRow'),
   'mv manual lyric row unmatched only');
ok(mv.includes('state.lyricLines.isEmpty()'), 'mv manual row hides when matched');
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vm.includes('bindManualMvLyric') && vm.includes('lyricPickerMvTitle'),
   'mv manual lyric bind target');
ok(vm.includes('手动绑定优先'), 'mv manual lyric priority on reenter');
ok(ps.includes('MV 未匹配手动歌词搜索弹层'), 'mv lyric dialog in mv branch');
ok(vm.includes('任一形态切 K歌都带当前 MV') &&
   vm.includes('exitMv(resumeSong = false)'),
   'mv to karaoke seed stop mv');
const kv = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/KaraokeViewModel.kt');
ok(kv.includes('fun enterFromMv') && kv.includes('pinToTop(item.id)'),
   'karaoke enter from mv becomes current');
ok(nav.includes('enterFromMv('), 'appnav karaoke from mv wiring');


const fxStore = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt');
ok(fxStore.indexOf('WAVE("海浪翻滚")') < fxStore.indexOf('NONE("无")'),
   'cover fx none last');
ok(ps249.includes('else -> 196.dp') && ps249.includes('else -> 160.dp') &&
   ps249.includes('take(if (expanded) 7 else 8)'),
   'cover shrink lyric more lines');
ok(ps249.includes('封面-歌词间距缩小') &&
   ps249.includes('标题-封面间距缩小'),
   'cover lyric spacing shrink');
console.log(`fix249-verify ${n} ok`);
