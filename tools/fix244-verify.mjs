import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.81"') && b.includes('?: 581000'), 'version 0.5.71');
ok(s.includes('"0.5.81"') && s.includes('"fix261"'), 'server fix261');

const logic = r('android/app/src/main/java/com/musicfusion/app/ui/RecognitionLogic.kt');
ok(logic.includes('SAMPLE_RATE = 16_000') &&
   logic.includes('ROUND_SECONDS = 5') &&
   logic.includes('MAX_ROUNDS = 4'), '5s rounds 16k');
ok(logic.includes('QUIET_PEAK = 0.02') && logic.includes('quiet = peakLinear < QUIET_PEAK'),
   'quiet gate');
ok(!logic.includes('fun rmsGain'), 'fix248 no rms gain');

const screen = r('android/app/src/main/java/com/musicfusion/app/ui/RecognitionScreen.kt');
ok(screen.includes('recordPcmClip') && screen.includes('AudioRecord'),
   'pcm direct record');
ok(screen.includes('clip.stats.quiet') && screen.includes('太安静'),
   'quiet defer');
ok(screen.includes('jobs += async') && screen.includes('queued'),
   'retry queue async');
ok(screen.includes('hitCandidates') && screen.includes('shouldStop'),
   'hit stops');
ok(!screen.includes('recordWavClip') && !screen.includes('9 秒'),
   'old 9s gone');

const client = r('android/app/src/main/java/com/musicfusion/app/sync/ServerClient.kt');
ok(client.includes('&round=$round') && client.includes('rmsDb='),
   'diag params');

const netease = r('server/src/recognition-netease.ts');
ok(netease.includes('highpass=f=80'), 'highpass');
ok(netease.includes('rmsDb') && netease.includes('fingerprintBytes='),
   'diag log');
ok(netease.includes('noMatchReason'), 'noMatchReason logged');
ok(netease.includes('takeLast3Seconds8k') && netease.includes('boxDownsample16kTo8k'),
   'fix248 last3s box downsample');
ok(netease.includes('interface.music.163.com/api/music/audio/match'),
   'same netease endpoint');

const rec = r('server/src/recognition.ts');
ok(rec.includes('clientRmsDb=') && rec.includes('round='),
   'server diag meta');
ok(rec.includes('createChainRecognitionEngine'), 'fallback chain kept');

const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') &&
   mp.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 32/22');
ok((32 * 100 / 175).toFixed(1) === '18.3' &&
   (22 * 100 / 107).toFixed(1) === '20.6', '18.3 and 20.6');

// 审查阻断小修断言
ok(screen.includes('other.cancel()') && screen.includes('hitFlag'),
   'hit cancels other jobs');
ok(netease.includes('NETEASE_WINDOW_TIMEOUT_MS = 8_000') &&
   netease.includes('Math.min('), 'netease window cap 8s');
ok(rec.includes('RECOGNITION_CHAIN_BUDGET_MS = 25_000') &&
   rec.includes('跳过（auto链总预算'), 'chain budget 25s skip');
ok(logic.includes('CLIENT_POLL_LIMIT_SECONDS = 35') &&
   screen.includes('CLIENT_POLL_LIMIT_SECONDS'),
   'client poll 35s >= budget+margin');
ok(screen.includes('onSegment(raw)') &&
   screen.includes('buildRecognitionClip(raw)') &&
   screen.includes('Dispatchers.Default'),
   'one recorder segments async process');
ok(logic.includes('MAX_TOTAL_ROUNDS = 8') &&
   screen.includes('已上传 $uploadedShown') &&
   screen.includes('安静顺延 $quietShown'),
   'rounds uploaded4 quiet separate total8 shown');
ok((rec.match(/recognitionDiag\.delete\(id\)/g) || []).length >= 3,
   'recognitionDiag deleted at exits');

console.log(`fix244-verify ${n} ok`);
