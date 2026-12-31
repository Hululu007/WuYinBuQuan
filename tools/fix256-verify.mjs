import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.82"') && b.includes('?: 582000'), 'version 0.5.82');
ok(s.includes('"0.5.82"') && s.includes('"fix262"'), 'server fix261');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 45/175 35/107');
// 1 K歌页签一行
const ks = r('android/app/src/main/java/com/musicfusion/app/ui/KaraokeScreen.kt');
ok(ks.includes('fix256 页签一行') &&
   ks.includes('maxLines = 1, softWrap = false') &&
   ks.includes('Box(Modifier.width(56.dp))') &&
   !ks.includes('Box(Modifier.width(88.dp))'), 'karaoke tab one line');
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('fix256 页签一行不换行'), 'player tab one line');
// 2 胶囊边框轮廓
ok(ps.includes('fix256 胶囊边框轮廓') &&
   ps.includes('capsuleInk.copy(alpha = 0.38f)'), 'capsule border');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('fix256 底栏轮廓') &&
   nav.includes('tokens.onBackground\n                            .copy(alpha = 0.22f)'),
   'nav divider outline');
// 3 主题点选取消关联开关
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
// fix258 命名主题快照 follow=false，成套应用即取消关联
const bundle256 = r('android/app/src/main/java/com/musicfusion/app/settings/ThemeBundle.kt');
ok(bundle256.includes('"原型推荐"') &&
   !bundle256.slice(bundle256.indexOf('"原型推荐"'))
     .includes('followGlobal = true'),
   'theme pick cancels follow switches');
const wiz = r('android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt');
ok(wiz.includes('fix256 主题点选取消关联开关（同设置）') &&
   wiz.includes('onCoverFollowGlobalChange(false)'),
   'wizard theme pick cancels follow');
// 4 自动预设独立不绑原型
ok(bundle256.includes('自动主题不吃绑定') &&
   !mine.includes('CoverThemePreset.BASE_STYLE)'),
   'auto preset independent settings');
ok(wiz.includes('fix256 自动预设独立不绑原型（同设置）') &&
   !wiz.includes('CoverThemePreset.BASE_STYLE'),
   'auto preset independent wizard');
const th = r('android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt');
ok(th.includes('其他页保持当前主题'), 'auto player only description');
// 5 插件卡默认收起展开详情
ok(mine.includes('fix256 插件卡默认收起') &&
   mine.includes('expandedPluginIds') &&
   mine.includes('if (pluginExpanded) {'),
   'plugin card collapsed by default');
// 6 小修：插件收起常显/主题单选描边/NAS 显示
ok(mine.includes('fix256 小修 插件收起常显功能') &&
   mine.indexOf('fix256 小修 插件收起常显功能') <
   mine.indexOf('"设为常用优先"') &&
   mine.includes('plugin.subscriptionUrl'),
   'plugin collapsed always functions');
ok(mine.includes('val selected = if (isAuto)') &&
   mine.includes('!current.followGlobal'),
   'theme single border settings');
ok(wiz.includes('fix256 小修 主题单选描边') &&
   wiz.includes('!autoSelected'),
   'theme single border wizard');
const sync = r('android/app/src/main/java/com/musicfusion/app/sync/SyncManager.kt');
const client = r('android/app/src/main/java/com/musicfusion/app/sync/ServerClient.kt');
const srv = r('server/src/index.ts');
const ver = r('server/src/version.ts');
ok(mine.includes('服务器地址：${state.serverUrl}') &&
   mine.includes('上次同步时间：') &&
   mine.includes('"歌单", "收藏", "本地"') &&
   mine.includes('nasCounts?.downloadRecordCount'),
   'nas address sync table');
ok(sync.includes('服务器端版本号：') &&
   sync.includes('最低支持客户端版本号') &&
   client.includes('minClientVersion') &&
   srv.includes('minClientVersion: MIN_CLIENT_VERSION') &&
   ver.includes('MIN_CLIENT_VERSION'),
   'nas server version support');
ok(mine.includes('fix256 小修 识曲胶囊错行') &&
   mine.includes('"shazam" to "Shazam（实验）"'),
   'recognition chips flow row');
const theme = r('android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt');
ok(theme.includes('fix256 小修 设置胶囊细分边界') &&
   theme.includes('chipOutline') &&
   theme.includes('outline = chipOutline'),
   'settings chip fine border');
ok(wiz.includes('fix256 小修 向导车载开关') &&
   wiz.includes('settings.carLyricSync') &&
   wiz.includes('settings.duckOnCallNav'),
   'wizard car switches');
console.log(`fix256-verify ${n} ok`);
