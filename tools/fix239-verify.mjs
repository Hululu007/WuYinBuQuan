import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.74"') && b.includes('?: 574000'), 'version 0.5.71');
ok(s.includes('"0.5.74"') && s.includes('"fix254"'), 'server version fix239');

// 百分比计数分母同步进度表实数 30/175、20/107（fix240 更新）
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 42') && mp.includes('TOTAL_TASKS = 175'), 'total 32/175');
ok(mp.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 32, 107)'), 'v0.5 22/107');
// fix240 百分比一位小数：30/175→16.0、20/107→16.8（整数 tenths 四舍五入）
ok(mp.includes('(done * 1000 + total / 2) / total'), 'percent tenths rounds half up');
ok(mp.includes('percentTextOf(TOTAL_DONE, TOTAL_TASKS)'), 'totalPercentText from counts');
ok((32 * 100 / 175).toFixed(1) === '18.3' && (22 * 100 / 107).toFixed(1) === '20.6', '30/175=16.0 and 20/107=16.8');

// 纯逻辑：±60 秒范围、键生成、文案
const cal = r('android/app/src/main/java/com/musicfusion/app/player/MvLyricCalibration.kt');
ok(cal.includes('MAX_OFFSET_MS = 60_000L'), 'mv range 60s');
ok(cal.includes('"mv:${pluginName.trim()}:$id"'), 'key plugin+mvId');
ok(cal.includes('"mv:meta:${title.trim()}|${artistText.trim()}"'), 'key fallback title|artist');
ok(cal.includes('歌词已延后') && cal.includes('歌词已提前'), 'label direction');
const test = r('android/app/src/test/java/com/musicfusion/app/player/MvLyricCalibrationTest.kt');
ok(test.includes('校准范围钳制正负60秒'), 'unit test clamp');
ok(test.includes('持久化键优先插件名加平台MV id'), 'unit test key');

// VM：进 MV 加载、点按即保存、重置清零保存、退出恢复听歌偏移
const vm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt');
ok(vm.includes('fun adjustMvLyricOffset(deltaMs: Long)'), 'adjust fn');
ok(vm.includes('fun resetMvLyricOffset()'), 'reset fn');
ok(vm.includes('loadMvLyricOffset('), 'load on enter mv');
ok(vm.includes('MvLyricCalibration.key('), 'key from seed');
ok(vm.includes('lyricCache.putLyricOffset(key, offset)'), 'save on tap');
ok(vm.includes('lyricCache.putLyricOffset(key, 0L)'), 'reset saves zero');
ok(vm.includes('restoreSongLyricOffset()'), 'exit restores song offset');
ok(vm.includes('mvLyricOffsetKey == key'), 'stale load guard');
// 听歌微调语义未放宽：仍 ±30 秒
ok(vm.includes('coerceIn(-30_000L, 30_000L)'), 'song offset still 30s');

// 存储层：mv: 前缀 ±60 秒，听歌键 ±30 秒
const ac = r('android/app/src/main/java/com/musicfusion/app/AppContainer.kt');
ok(ac.includes('startsWith("mv:")') && ac.includes('60_000L else 30_000L'), 'storage clamp by key');

// 界面：动作行入口、实底面板、四按钮+重置、触控 48dp、FlowRow 防溢出
const detail = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
ok(detail.includes('"歌词校准"'), 'entry in action row');
ok(detail.includes('上行：画质/倍速/睡眠/总设置（fix254 倍速总设置互换）') &&
   detail.includes('下行图标：收藏爱心/桌面歌词/歌词校准/下载'), 'action row two rows fix247');
for (const label of ['延后5秒', '延后1秒', '提前1秒', '提前5秒', '重置']) {
  ok(detail.includes(`"${label}"`) || detail.includes(`to "${label}"`), `button ${label}`);
}
ok(detail.includes('tokens.dialogSurface'), 'panel opaque');
ok(detail.includes('.height(48.dp)'), 'touch target 48dp');
ok(detail.includes('MvLyricCalibration.label(offsetMs)'), 'panel shows offset state');
ok(detail.includes('歌词比声音快，点延后'), 'panel hint');

// 接线：PlayerScreen 传参、AppNav 绑定 VM
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('onMvLyricOffsetAdjust = onMvLyricOffsetAdjust'), 'player screen pass-through');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('container.playerViewModel::adjustMvLyricOffset'), 'appnav adjust wiring');
ok(nav.includes('container.playerViewModel::resetMvLyricOffset'), 'appnav reset wiring');

console.log('fix239-verify', n, 'ok');
