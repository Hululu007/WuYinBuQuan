import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

// 版本 v0.5.61/fix241 全仓一致（fix241 同步）
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.61"') && b.includes('?: 561000'), 'version 0.5.61');
ok(s.includes('"0.5.61"') && s.includes('"fix241"'), 'server version fix241');

// 1) 本地扫描权限：纯逻辑按 SDK 选权限、结果分类不静默报 0
const logic = r('android/app/src/main/java/com/musicfusion/app/library/LocalScanLogic.kt');
ok(logic.includes('sdkInt >= 33') &&
   logic.includes('android.permission.READ_MEDIA_AUDIO') &&
   logic.includes('android.permission.READ_EXTERNAL_STORAGE'),
   'permission by sdk');
ok(logic.includes('NO_PERMISSION') && logic.includes('DIR_UNREADABLE') &&
   logic.includes('EMPTY') && logic.includes('FOUND'),
   'scan outcome classify');
ok(logic.includes('未授予音频读取权限') && logic.includes('不是本机没有歌'),
   'no-permission message explicit');
ok(logic.includes('读不了') && logic.includes('共 0 首'),
   'dir unreadable / true empty message');
const logicTest = r('android/app/src/test/java/com/musicfusion/app/library/LocalScanLogicTest.kt');
ok(logicTest.includes('没权限扫到0首分类为没权限不静默报0'), 'unit test no permission');
ok(logicTest.includes('已授权目录不可读且0首分类为目录不可读'), 'unit test dir unreadable');
ok(logicTest.includes('已授权目录可读仍0首是真0首'), 'unit test true empty');

// AppNav 接线：权限 launcher、入口先申请、授权后自动扫描、拒绝明示
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('val audioPermissionLauncher = rememberLauncherForActivityResult'),
   'audio permission launcher');
ok(nav.includes('LocalScanLogic.permissionForSdk(') &&
   nav.includes('android.os.Build.VERSION.SDK_INT'),
   'request permission by sdk');
ok(nav.includes('val requestLocalScan: (Boolean) -> Unit'), 'requestLocalScan entry');
ok(nav.includes('onScanLocal = { requestLocalScan(true) }') &&
   nav.includes('onLocalTabShown = { requestLocalScan(false) }'),
   'local tab/manual scan via permission');
ok(nav.includes('libraryMessage = LocalScanLogic.permissionDeniedMessage()'),
   'denied explicit message');
ok(nav.includes('LaunchedEffect(localScanRequestNonce)') &&
   nav.includes('scanLocalNow(manual)'),
   'granted auto scan bridge');
ok(nav.includes('LocalScanLogic.message(') &&
   nav.includes('hasPermission =\n                                            hasAudioReadPermission()') ||
   nav.includes('hasAudioReadPermission(),'),
   'scan result classified message');
ok(nav.includes('DownloadDirState.UNREADABLE') &&
   nav.includes('pubDir.listFiles() != null'),
   'download dir readable check');
// 向导结束申请权限（授权后自动扫描）
ok(nav.includes('// fix240 向导结束申请音频权限') &&
   nav.includes('requestLocalScan(false)'),
   'wizard finish requests permission');
// 去重口径未改：同歌合并挂来源、疑似重复不自动删（验证现状）
const lib = r('android/app/src/main/java/com/musicfusion/app/library/LocalLibrary.kt');
ok(lib.includes('matchByTitleArtist') && lib.includes('IngestResult.MERGED'),
   'dedup merge unchanged');
const libScreen = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
ok(libScreen.includes('疑似重复') && libScreen.includes('不自动删'),
   'duplicate marked not auto deleted');

// 2) 向导重开：还原信号只消费一次、手动打开清旧提示、自动同步保留
const wiz = r('android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt');
ok(wiz.includes('onRestoreDoneConsumed: () -> Unit'), 'consume callback param');
ok(wiz.includes('LaunchedEffect(restoreDoneNonce)') &&
   wiz.includes('step < lastStep) onStepChange(step + 1)') &&
   wiz.includes('onRestoreDoneConsumed()'),
   'restore signal consumed once');
ok(nav.includes('onRestoreDoneConsumed = { wizardRestoreDoneNonce = 0 }'),
   'appnav clears nonce after consume');
ok(nav.includes('// fix240 手动重开清旧还原提示与信号') &&
   nav.includes('wizardRestoreMessage = null') &&
   nav.includes('wizardRestoreDoneNonce = 0'),
   'manual reopen clears stale restore state');
// 自动连接服务器同步保留（用户真机确认），不许删
ok(nav.includes('val launchWizardAutoSync') && nav.includes('launchWizardAutoSync()'),
   'wizard finish auto sync kept');
ok(nav.includes('正在自动连接NAS服务器并同步…'), 'auto sync message kept');

// 3) 关于页百分比：分母 29/175、19/107，一位小数 16.6%/17.8%
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 29') && mp.includes('TOTAL_TASKS = 175'), 'total 29/175');
ok(mp.includes('MilestoneProgress("v0.5", "模块化+发现听歌", 19, 107)'), 'v0.5 19/107');
ok(mp.includes('(done * 1000 + total / 2) / total'), 'percent tenths rounds half up');
ok(mp.includes('val totalPercentText') && mp.includes('val percentText'),
   'one decimal percent text');
ok((29 * 100 / 175).toFixed(1) === '16.6' &&
   (19 * 100 / 107).toFixed(1) === '17.8', '16.6 and 17.8 distinguishable');
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('总进度 ${MilestoneRoadmap.totalPercentText}%'), 'about total one decimal');
ok(mine.includes('${milestone.percentText}%'), 'about milestone one decimal');
const mpTest = r('android/app/src/test/java/com/musicfusion/app/ui/MilestoneProgressTest.kt');
ok(mpTest.includes('总进度与v05内进度一位小数可区分'), 'unit test one decimal');
ok(mpTest.includes('"16.6"') && mpTest.includes('"17.8"'), 'unit test values');

console.log('fix240-verify', n, 'ok');
