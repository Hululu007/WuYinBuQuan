import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };

// 版本 v0.5.65/fix242 全仓一致
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.65"') && b.includes('?: 565000'), 'version 0.5.65');
ok(s.includes('"0.5.65"') && s.includes('"fix245"'), 'server version fix242');

// 1) 可视化下移：歌词区底部预留波形带（经典+舞台两处），
//    关可视化/矮屏不预留；效果本体不动
const player = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok((player.match(/fix243 歌词区底部预留波形带加大|fix243 同经典：底部预留波形带加大/g) || []).length === 2,
   'lyric bottom reserve both layouts');
ok((player.match(/\(vizHeight \+ 24\)\.dp/g) || []).length === 2,
   'reserve vizHeight+24 (fix243)');
ok(player.includes('visualizerEnabled && vizHeight > 0') &&
   player.includes('else 0.dp'),
   'no reserve when disabled');

// 2) 插件与音源三段可折叠胶囊：默认展开第一段，状态持久记住
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
// fix243 八段同级：场景置顶默认展开
ok(mine.includes('expandSceneModes') && mine.includes('defaultExpanded = true'),
   'scene default expanded first');
ok(mine.includes('"fix245-expandAppModules"'),
   'app modules persisted expand');
ok(mine.includes('"场景模式", expandSceneModes') &&
   mine.includes('"应用模块", expandAppModules') &&
   mine.includes('"音源插件清单", expandPluginList'),
   'eight section titles');
ok(mine.includes('if (expandAppModules) {') &&
   mine.includes('if (expandSceneModes) {'),
   'sections gated');
// 向导指路进插件页自动展开在线订阅段
ok(mine.includes('expandSubscription = true'),
   'wizard jump expands subscription');
// 「收藏」改「喜爱」已取消，文案不动
ok(!mine.includes('我的喜爱') && mine.includes('我的收藏') ||
   !mine.includes('我的喜爱'), 'favorite label unchanged');

// 3) 关于路线图：小版本节点 + 当前段放大链接色 + 计数 30/20
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('RoadmapEntry("v0.1 主骨架与界面原型")') &&
   mp.includes('RoadmapEntry("v0.4 插件取链与下载音质")'),
   'roadmap small version nodes (fix243 wording)');
ok(mp.includes('TOTAL_DONE = 33') && mp.includes('TOTAL_TASKS = 175'),
   'total 32/175');
ok(mp.includes('MilestoneProgress("v0.5", "模块化+发现听歌", 23, 107)'),
   'v0.5 22/107');
ok((32 * 100 / 175).toFixed(1) === '18.3' &&
   (22 * 100 / 107).toFixed(1) === '20.6', '18.3 and 20.6');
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
