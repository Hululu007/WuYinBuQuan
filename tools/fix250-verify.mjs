import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.83"') && b.includes('?: 583000'), 'version 0.5.71');
ok(s.includes('"0.5.83"') && s.includes('"fix263"'), 'server fix261');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 38/175 28/107');
// 1 颜色对比最佳方案
const pal = r('android/app/src/main/java/com/musicfusion/app/ui/theme/CoverPalette.kt');
ok(pal.includes('fun complementaryAccent') &&
   pal.includes('listOf(180f, 150f, 210f)'),
   'complementary candidates');
ok(pal.includes('fun ensureContrastAgainst') &&
   pal.includes('自动检测对比度不足'),
   'auto contrast adjust');
ok(pal.includes('背景饱和降一档、明度压暗') &&
   pal.includes('hslColorForContrast(hue, s, 0.26f'),
   'background darken desaturate');
ok(pal.includes('val primary: Color') &&
   pal.includes('lyricActive = primary'),
   'immersive foreground derived');
ok(pal.includes('darkenTo(0.08f)') &&
   pal.includes('前景互补高对比：歌词已唱色'),
   'stage gradient complementary lyric');
const theme = r('android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt');
ok(theme.includes('primary = primaryColor') &&
   theme.includes('lyricActive = lyricActiveColor') &&
   theme.includes('onSurfaceMuted = mutedColor'),
   'theme tokens foreground override');
ok(theme.includes('ensureContrastAgainst(\n                accentTokens.primary'),
   'custom accent contrast adjust');
ok(theme.includes('COVER_GLOW_ALPHA_DARK') &&
   pal.includes('COVER_GLOW_ALPHA_DARK = 0.35f'),
   'glow alpha lowered');
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt') + r('android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt');
ok(ps.includes('特效色互补 ensured') &&
   !ps.includes('val glowColor = coverPalette?.accent'),
   'cover fx ensured color');
const viz = r('android/app/src/main/java/com/musicfusion/app/ui/VisualizerView.kt');
ok(viz.includes('val barEnd = coverGradient?.glow'),
   'visualizer ensured end color');
// 2 两开关独立 + 两处入口同状态源
ok(theme.includes('val coverFollowGlobal: Boolean = true') &&
   theme.includes('val coverFollowPlayer: Boolean = true'),
   'switches default on');
ok(theme.includes('KEY_COVER_FOLLOW_GLOBAL') &&
   theme.includes('KEY_COVER_FOLLOW_PLAYER') &&
   theme.includes('fun setCoverFollowGlobal') &&
   theme.includes('fun setCoverFollowPlayer'),
   'switches persisted');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('coverPalette = if (themeSettings.coverFollowGlobal)'),
   'global gate top theme');
ok(nav.includes('coverPalette = if (themeSettings.coverFollowPlayer)'),
   'player gate local');
ok(nav.includes('container.themeStore::setCoverFollowGlobal') &&
   nav.includes('container.themeStore::setCoverFollowPlayer'),
   'appnav switch wiring');
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('全局页面跟随封面') &&
   mine.includes('播放页跟随封面') &&
   mine.includes('checked = state.coverFollowGlobal') &&
   mine.includes('checked = state.coverFollowPlayer'),
   'settings theme switches');
ok(ps.includes('全局页面跟随封面') &&
   ps.includes('播放页跟随封面') &&
   ps.includes('checked = coverFollowGlobal') &&
   ps.includes('checked = coverFollowPlayer'),
   'player panel switches');
const covTest = r('android/app/src/test/java/com/musicfusion/app/ui/CoverImmersiveTest.kt');
ok(covTest.includes('全色相前景互补高对比达标') &&
   covTest.includes('红背景前景互补且舞台歌词达标'),
   'contrast unit tests');
// 3 追加识曲跳转 + 加载缓存
const rec = r('android/app/src/main/java/com/musicfusion/app/ui/RecognitionScreen.kt');
ok(rec.includes('去听歌播放') && rec.includes('onPlayCandidate(c)'),
   'recognition play button');
ok(rec.includes('RecognitionEngineCache') &&
   rec.includes('TTL_MS = 5 * 60 * 1000L'),
   'recognition engine client cache');
ok(nav.includes('pendingRecognitionPlay') &&
   nav.includes('严格匹配点播展开播放详情') &&
   nav.includes('playerExpanded = true'),
   'recognition jump player detail');
const net = r('server/src/recognition-netease.ts');
ok(net.includes('export function warmupNeteaseAfp') &&
   net.includes('afpModulePromise'),
   'afp warmup singleton cache');
const idx = r('server/src/index.ts');
ok(idx.includes('warmupNeteaseAfp();'),
   'server warmup on startup');
// 4 小修：光晕合成背景纳入对比度确保
ok(pal.includes('textBackgrounds') &&
   pal.includes('compositeOver(top)') &&
   pal.includes('compositeOver(bottom)') &&
   pal.includes('光晕合成背景纳入对比度确保'),
   'glow composite backgrounds ensured');
ok(pal.includes('光晕明度钳制') &&
   covTest.includes('黄封面光晕合成背景白字达标') &&
   covTest.includes('pal.textBackgrounds'),
   'glow lightness clamp + tests');
ok(theme.includes('it.textBackgrounds'),
   'custom accent vs composite backgrounds');
// 5 小修：升级后服务器自动重连
const sync = r('android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt');
ok(sync.includes('scheduleNasReconnect') &&
   sync.includes('nasReconnectDelaySeconds') &&
   sync.includes('healthInfo(readTimeoutMs = 10_000)'),
   'nas auto reconnect retry');
const nasState = r('android/app/src/main/java/com/musicfusion/app/sync/NasConnectionState.kt');
ok(nasState.includes('NAS_RECONNECT_MAX_ATTEMPTS'),
   'reconnect backoff bounded');
// 6 小修：MV 睡眠/全屏与 ±10 同行两端
const mvDetail = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
ok(mvDetail.includes('睡眠/倍速移总设置行'),
   'mv detail sleep speed settings row fix253');
const mvTheatre = r('android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt');
ok(mvTheatre.includes('倍速左端/横竖屏右端'),
   'mv theatre settings landscape row ends fix254');
// 7 小修：MV 取链慢排查（两段降优先级让取链抢占+结果缓存）
const adapters = r('android/app/src/main/java/com/musicfusion/app/plugin/Adapters.kt');
ok(adapters.includes('const val MV_SECTIONS = 5') &&
   adapters.includes('mvUrlCache'),
   'mv sections priority + mvUrl cache');
const pvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(pvm.includes('EvalPriority.MV_SECTIONS'),
   'preload sections low priority');
// 8 小修：MV 画质详细标注实际分辨率
const qlabel = r('android/app/src/main/java/com/musicfusion/app/plugin/MvQualityLabel.kt');
ok(qlabel.includes('fun mvQualityDisplayLabel') &&
   qlabel.includes('"超清" in label -> "1080P"') &&
   qlabel.includes('"高清" in label'),
   'mv quality resolution label');
ok(mvDetail.includes('qualityLabelOf') &&
   mvTheatre.includes('qualityLabelOf') &&
   adapters.includes('qualityLabels'),
   'mv quality label ui + candidate dims');
console.log(`fix250-verify ${n} ok`);
