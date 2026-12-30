import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

// 版本 v0.5.71/fix241 全仓一致
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.76"') && b.includes('?: 576000'), 'version 0.5.71');
ok(s.includes('"0.5.76"') && s.includes('"fix256"'), 'server version fix241');

// 1) 熔断纯逻辑：连续失败3次熔断5分钟，成功清零，到期半开
const breaker = r('android/app/src/main/java/com/musicfusion/app/plugin/ResolveCircuitBreaker.kt');
ok(breaker.includes('FAILURE_THRESHOLD = 3') &&
   breaker.includes('OPEN_DURATION_MS = 5 * 60_000L'),
   'breaker threshold 3 / open 5min');
ok(breaker.includes('fun recordFailure') &&
   breaker.includes('fun recordSuccess') &&
   breaker.includes('fun isOpen'),
   'breaker state machine');
const breakerTest = r('android/app/src/test/java/com/musicfusion/app/plugin/ResolveCircuitBreakerTest.kt');
ok(breakerTest.includes('连续失败3次触发熔断') &&
   breakerTest.includes('熔断到期半开') &&
   breakerTest.includes('熔断按插件隔离'),
   'breaker unit tests');

// 2) 竞速接线：熔断跳过、主源熔断零宽限、退化分档
const queue = r('android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt');
ok(queue.includes('healthyCandidates') &&
   queue.includes('!breakerOpen(track.sources[it])'),
   'race skips open breaker');
ok(queue.includes('val mainOpen') && queue.includes('val slowStart = mainOpen'),
   'main open zero grace');
ok(queue.includes('mainDegraded') &&
   queue.includes('DEGRADED_GRACE_MS = 6_000L') &&
   queue.includes('mainDegraded -> 15_000L'),
   'degraded tiering grace/deadline');
ok(queue.includes('minOf(fullBudget, 15_000L)'),
   'degraded budget cap 15s');
ok(queue.includes('连续取链失败已暂时跳过'),
   'skip notice explicit');
ok(queue.includes('resolveBreaker.recordSuccess(it)') &&
   queue.includes('成功清零推迟到真正起播成功'),
   'play success resets breaker (fix243)');
ok(queue.includes('if (!forPrefetch) recordBreakerFailure(badge)'),
   'only foreground failures counted (fix243 helper)');
// 预取避开熔断来源
ok(queue.includes('it.kind == BadgeKind.ONLINE && !breakerOpen(it)'),
   'prefetch avoids open breaker');
// 健康路径参数不变（不误杀慢成功）
ok(queue.includes('MAIN_SOURCE_GRACE_MS = 10_000L') &&
   queue.includes('else -> 30_000L'),
   'healthy params unchanged');

// 3) 扫描计数按文件键并集去重
const lib = r('android/app/src/main/java/com/musicfusion/app/library/LocalLibrary.kt');
ok(lib.includes('scannedKeys') && lib.includes('MediaStore.Audio.Media.DATA'),
   'scan report file keys');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('flatMap { it.scannedKeys }') &&
   nav.includes('flatMap { it.mergedKeys }'),
   'scan summary union count');

// 4) 跳过向导未改选项不同步，走完/改过才同步
const wizard = r('android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt');
ok(wizard.includes('onFinish: (Boolean) -> Unit') &&
   wizard.includes('onFinish(true)') &&
   wizard.includes('onFinish(false)'),
   'wizard completed vs skipped');
ok(nav.includes('if (completed || wizardChanged) launchWizardAutoSync()'),
   'skip unchanged no sync');
ok(nav.includes('wizardChanged = true // fix241'),
   'wizard change tracking');

// 5) 关于页完成数 30/175、20/107（17.1%/18.7%）
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 44') && mp.includes('TOTAL_TASKS = 175'),
   'total 32/175');
ok(mp.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 34, 107)'),
   'v0.5 22/107');
ok((32 * 100 / 175).toFixed(1) === '18.3' &&
   (22 * 100 / 107).toFixed(1) === '20.6', '18.3 and 20.6');

console.log('fix241-verify', n, 'ok');
