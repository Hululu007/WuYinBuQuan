import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

// 版本 v0.5.62/fix242 全仓一致
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.62"') && b.includes('?: 562000'), 'version 0.5.62');
ok(s.includes('"0.5.62"') && s.includes('"fix242"'), 'server version fix242');

// 1) 可视化下移：歌词区底部预留波形带（经典+舞台两处），
//    关可视化/矮屏不预留；效果本体不动
const player = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok((player.match(/fix242 歌词区底部预留波形带|fix242 同经典：底部预留波形带/g) || []).length === 2,
   'lyric bottom reserve both layouts');
ok((player.match(/\(vizHeight \+ 4\)\.dp/g) || []).length === 2,
   'reserve vizHeight+4');
ok(player.includes('visualizerEnabled && vizHeight > 0') &&
   player.includes('else 0.dp'),
   'no reserve when disabled');

// 2) 插件与音源三段可折叠胶囊：默认展开第一段，状态持久记住
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('"fix242-expandAppModules", defaultExpanded = true'),
   'app modules default expanded');
ok(mine.includes('"fix242-expandSceneModes"') &&
   mine.includes('"fix242-expandPluginSources"'),
   'scene/sources persisted expand');
ok(mine.includes('CollapsibleTitle(\n                    "应用模块", expandAppModules') &&
   mine.includes('"场景模式一键组合", expandSceneModes') &&
   mine.includes('"音源插件", expandPluginSources'),
   'three collapsible titles');
ok(mine.includes('if (expandAppModules) {') &&
   mine.includes('if (expandSceneModes) {') &&
   mine.includes('if (expandPluginSources) {'),
   'three sections gated');
// 向导指路进插件页自动展开音源插件段
ok(mine.includes('expandPluginSources = true\n            highlightItem'),
   'wizard jump expands sources');
// 「收藏」改「喜爱」已取消，文案不动
ok(!mine.includes('我的喜爱') && mine.includes('我的收藏') ||
   !mine.includes('我的喜爱'), 'favorite label unchanged');

// 3) 关于路线图：小版本节点 + 当前段放大链接色 + 计数 30/20
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('RoadmapEntry("v0.1→v0.2 发现识曲")') &&
   mp.includes('RoadmapEntry("v0.2→v0.4 界面NAS车载")'),
   'roadmap small version nodes');
ok(mp.includes('TOTAL_DONE = 30') && mp.includes('TOTAL_TASKS = 175'),
   'total 30/175');
ok(mp.includes('MilestoneProgress("v0.5", "模块化+发现听歌", 20, 107)'),
   'v0.5 20/107');
ok((30 * 100 / 175).toFixed(1) === '17.1' &&
   (20 * 100 / 107).toFixed(1) === '18.7', '17.1 and 18.7');
ok(mine.includes('MilestoneRoadmap.roadmapEntries') &&
   mine.includes('color = tokens.primary') &&
   mine.includes('fontSize =\n                                                tokens.bodySize') &&
   mine.includes('"（当前）")'),
   'current segment enlarged link color');

// 4) 向导跳过向导只放右上角（标题行），底部移除，口径不变
const wizard = r('android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt');
ok((wizard.match(/Text\("跳过向导"\)/g) || []).length === 1 &&
   wizard.indexOf('Text("跳过向导")') <
     wizard.indexOf('dismissButton'),
   'wizard skip top-right only');
ok(wizard.includes('Text("跳过本步")') &&
   wizard.includes('Text("上一步")') &&
   wizard.includes('Text("下一步")'),
   'wizard bottom buttons kept');
ok(wizard.includes('onFinish(false)'), 'skip still onFinish false');

console.log('fix242-verify', n, 'ok');
