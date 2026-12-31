import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.84"') && b.includes('?: 584000'), 'version 0.5.71');
ok(s.includes('"0.5.84"') && s.includes('"fix264"'), 'server fix261');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 38/175 28/107');
// 1 识曲新口径
const net = r('server/src/recognition-netease.ts');
ok(net.includes('boxDownsample16kTo8k') && net.includes('takeLast3Seconds8k'),
   'box downsample last3s');
ok(net.includes('24000'), '24000 samples');
ok(net.includes('duration') && net.includes('decrypt'), 'duration decrypt params');
ok(net.includes('0123456789abcdef'), 'fixed session');
const logic = r('android/app/src/main/java/com/musicfusion/app/ui/RecognitionLogic.kt');
ok(!logic.includes('rmsGain'), 'no rms gain');
// 2 关于
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
ok(mine.includes('安装包与更新下载'), 'release download row');
ok(mine.includes('WuYinBuQuan/releases'), 'release url');
ok(mine.includes('fix248-expandAboutRelease'), 'about release collapsible');
// 3 封面
const store = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt');
for (const t of ['黑胶旋转', 'CD光盘', '磁带', '海浪翻滚', '音响振动'])
  ok(store.includes(t), 'cover ' + t);
// 4 搜索五页签
const disc = r('android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt');
ok(disc.includes('enum class SearchResultTab'), 'search tabs');
for (const t of ['单曲', '专辑', '作者', '歌单', 'MV'])
  ok(disc.includes(t), 'tab ' + t);
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('onPlaySearchMv') && nav.includes('onSearchTabChange'),
   'search tab wiring');
const idx = r('server/src/index.ts');
ok(idx.includes('client_download_tombstones'), 'download tombstones server');
ok(idx.includes('服务器下载任务同为下载记录下行落行'), 'server tasks pull as records');
const lib = r('android/app/src/main/java/com/musicfusion/app/ui/LibraryScreen.kt');
ok(lib.includes('表格适配屏宽等分列，不横滑、左列不被裁'), 'nas table fits width');
ok(lib.includes('下载三类：进行中/已完成/已删除'), 'download three groups');
ok(lib.includes('去 NAS 列表播放') && lib.includes('彻底删除'), 'download group actions');
const qd = r('android/app/src/main/java/com/musicfusion/app/ui/QualityDropdown.kt');
ok(qd.includes('音质胶囊（compact）只显短名'), 'quality capsule short name');
console.log(`fix248-verify ${n} ok`);
