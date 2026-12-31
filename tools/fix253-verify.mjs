import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.80"') && b.includes('?: 580000'), 'version 0.5.80');
ok(s.includes('"0.5.80"') && s.includes('"fix260"'), 'server fix254');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 42/175 32/107');
// 1 收藏同步一致：服务端全量下行+按用户+引用补齐，客户端墓碑
const server = r('server/src/index.ts');
ok(server.includes('fix253 收藏全量下行') &&
   server.includes('"SELECT * FROM favorites WHERE user_id = ? ORDER BY sync_seq"') &&
   server.includes('seenRecordingIds'),
   'server favorites full pull user scoped');
ok(server.includes('WHERE deleted = 0 AND user_id = ?'),
   'server favorite count user scoped');
const sync = r('android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt');
ok(sync.includes('KEY_FAVORITE_TOMBSTONES') &&
   sync.includes('.updatedTombstones(') &&
   sync.includes('.put("deleted", true)') &&
   sync.includes('shouldApplyRemote') &&
   sync.includes('KEY_FAVORITE_KNOWN'),
   'client favorite tombstones');
const favLogic = r('android/app/src/main/java/com/musicfusion/app/sync/FavoriteSyncLogic.kt');
ok(favLogic.includes('known - present') &&
   favLogic.includes('shouldApplyRemote'),
   'favorite logic diff');
const favTest = r('android/app/src/test/java/com/musicfusion/app/sync/FavoriteSyncLogicTest.kt');
ok(favTest.includes('首次无快照不误判删除') &&
   favTest.includes('快照差集判取消收藏记墓碑'),
   'favorite logic tests');
// 2 向导七字 + 关于文案用户原话
const wiz = r('android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt');
ok((wiz.match(/搜\/听\/看\/唱\/演\/写\/存都在一个应用里/g) || []).length >= 2,
   'wizard seven words step5+6');
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('五音不全•搜歌、听歌(发现)/看MV(MV)/KTV式唱歌(K歌)/搜谱、学习演奏(演奏)/人与AI创作(写歌)/听收音机(电台)六模块统一融合播放器'),
   'about six modules user wording');
ok(mine.includes('已可用主功能：文字/语音搜索、听歌、识曲、看MV、') &&
   mine.includes('服务器端NAS曲库与备份还原') &&
   mine.includes('(各里程碑功能做全后逐个标注完成)'),
   'about main functions user wording');
// 3 微调步进数字+输入
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('步进自绘胶囊显数字') &&
   ps.includes('500L to "0.5秒"') &&
   ps.includes('步进秒数可输入自定义') &&
   ps.includes('KeyboardType.Decimal'),
   'lyric step numbers + input');
// 4 扫光对比
const pal = r('android/app/src/main/java/com/musicfusion/app/ui/theme/CoverPalette.kt');
ok(pal.includes('fix253 扫光对比') &&
   pal.includes('hslColor(hue, 0.12f'),
   'sweep unsung desaturated');
ok(ps.includes('已唱字同色光晕'), 'sweep sung glow');
// 5 MV 详情位置
const mv = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
const mvRow = mv.slice(mv.indexOf('private fun MvDetailActionRow'));
const mvOrder = ['mvQualityShortLabel', 'MvSpeedButton', 'MvSleepTimerButton',
  'ic_visualizer', 'ic_player_favorite', 'description = "桌面歌词"',
  'ic_lyric_adjust', 'ic_player_download'].map(x => mvRow.indexOf(x));
ok(mvOrder.every((v, i) => v >= 0 && (i === 0 || v > mvOrder[i - 1])),
   'mv detail row order fix254 swap');
const mvVideo = mv.slice(mv.indexOf('private fun MvDetailVideoArea'),
  mv.indexOf('internal fun MvSpeedButton'));
ok(!mvVideo.includes('MvSleepTimerButton') &&
   !mvVideo.includes('MvSpeedButton'),
   'mv detail content no sleep speed');
// 6 MV 全屏位置 + 退出图标 + 横竖屏图标
const th = r('android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt');
ok(th.includes('全屏倍速设置互换：总设置放右上角') &&
   th.indexOf('全屏倍速设置互换：总设置放右上角') <
     th.indexOf('Box(modifier = Modifier.weight(1f))'),
   'theatre speed top right fix254');
ok(!th.includes('MvSleepTimerButton') &&
   th.includes('全屏倍速设置互换：倍速放±10行左端'),
   'theatre no sleep settings left fix254');
const exitIcon = r('android/app/src/main/res/drawable/ic_player_fullscreen_exit.xml');
ok(exitIcon.includes('fix254 退出全屏方向修'),
   'exit fullscreen icon inward fix254');
const rotIcon = r('android/app/src/main/res/drawable/ic_screen_rotation.xml');
ok(rotIcon.includes('横屏手机（左下）与竖屏手机（右上）') &&
   rotIcon.includes('轴心圆点') &&
   (rotIcon.match(/A10,10/g) || []).length >= 4,
   'rotation icon overlap axis dashed route');
// 小修：舞台未唱低饱和/墓碑时间比较/步进小数点
ok(pal.includes('舞台未唱色低饱和') &&
   pal.includes('hslColor(dominantHue, 0.12f, inactiveLightness)') &&
   !pal.includes('lerp(mid, lyric, 0.55f)'),
   'stage unsung desaturated fix253 small');
ok(favLogic.includes('remoteUpdatedAt') &&
   favLogic.includes('shouldApplyRemoteDeletion') &&
   sync.includes('favoriteTombstones.remove(recordingId)') &&
   favTest.includes('墓碑时间比较重新收藏复活'),
   'favorite tombstone time compare revival');
ok(ps.includes('步进输入小数点') &&
   ps.includes('var stepText by rememberSaveable {') &&
   !ps.includes('rememberSaveable(stepMs)') &&
   ps.includes('kotlin.math.round(it * 1000)'),
   'lyric step decimal point kept');
console.log(`fix253-verify ${n} ok`);
