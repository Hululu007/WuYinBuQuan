import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.82"') && b.includes('?: 582000'), 'version 0.5.82');
ok(s.includes('"0.5.82"') && s.includes('"fix262"'), 'server fix261');
const mp = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mp.includes('TOTAL_DONE = 46') && mp.includes('46/175=26.3%'), 'about 46/175');
ok(mp.includes(', 36, 107)') && mp.includes('36/107=33.6%'), 'about 36/107');
const ds = r('android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt');
// 1 独立搜索页
ok(ds.includes('private fun SearchPage(') && ds.includes('enum class SearchPageMode'), 'search one page three modes');
ok(ds.includes('openSearchPage') && ds.includes('SearchPageMode.RESULTS'), 'search box opens one page');
ok(!ds.includes('SearchInputPage(') && !ds.includes('SearchResultsPage('), 'two search pages merged away');
ok(ds.includes('"历史记录"') && ds.includes('"快速搜索"'), 'history + quick picks sections');
ok(ds.includes('includeHot = false'), 'suggest excludes hot categories');
ok(ds.includes('quickPicks('), 'quick picks logic wired');
// 2 发现一行去重复前缀
// fix261 关键词行合并进专题banner，旧行去掉
ok(ds.includes('DiscoverBannerLogic') && !ds.includes('DiscoverRecommendRow('), 'keyword row merged into banner');
ok(!ds.includes('SearchSuggestRow('), 'old suggest row removed');
// 3 页签去计数
ok(!ds.includes('"${entry.label} $count"'), 'tab label no count');
ok(ds.includes('共 $currentCount 条'), 'count in status line');
ok(ds.includes('搜索中不拿旧数冒充总数'), 'searching no stale count');
// 4 界面与导航默认全收起
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
for (const k of ['fix258-expandThemeCard', 'fix258-expandAppearanceCard',
  'fix258-expandDiscoverPage', 'fix258-expandMvPage',
  'fix258-expandKaraokePage', 'fix258-expandPerformancePage',
  'fix258-expandWriteSongPage', 'fix258-expandRadioPage'])
  ok(mine.includes(k), 'default collapsed ' + k);
ok(mine.includes('搜设置定位到的项自动展开'), 'settings search auto expand');
// 5 主题成套 + 播放页外观合并
const tb = r('android/app/src/main/java/com/musicfusion/app/settings/ThemeBundle.kt');
ok(tb.includes('THEME_BUNDLE_PRESETS') && tb.includes('ThemeApplyScope'), 'theme bundle presets + scope');
ok(tb.includes('withMigratedBinding'), 'binding migration');
ok(tb.includes('已自定义'), 'customized status label');
ok(mine.includes('"播放页外观", expandAppearanceCard'), 'appearance card merged');
ok(!mine.includes('"播放可视化", expandVisualizerCard'), 'viz card merged away');
ok(!mine.includes('绑定到主题（切主题自动切换已绑定项）'), 'binding editor removed');
ok(!mine.includes('一键组合（主题+封面+可视化+进度条成套切换）'), 'combo editor removed');
ok(mine.includes('保存为我的主题（存当前整套搭配）'), 'save my theme whole bundle');
ok(mine.includes('undoThemeBundle'), 'theme switch undo');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('applyThemeBundle'), 'bundle apply wired');
ok(nav.includes('ThemeApplyScope.FULL'), 'scope full default apply');
// 6 详情面板同套编辑器
const editor = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt');
ok(editor.includes('fun PlayerAppearanceEditor('), 'shared appearance editor');
ok(editor.includes('可视化柱数') && editor.includes('显示时间标签') &&
  editor.includes('控件点击文字提示'), 'editor full item set');
const player = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(player.includes('PlayerAppearanceEditor('), 'detail panel uses shared editor');
ok(mine.includes('PlayerAppearanceEditor('), 'settings uses shared editor');
ok(mine.includes('不反向改这里的默认'), 'quality default vs queue wording');
ok(mine.includes('本次设定'), 'sleep timer this-time wording');
// 7 K歌点歌相关性过滤
const kf = r('android/app/src/main/java/com/musicfusion/app/karaoke/KaraokeSearchFilter.kt');
ok(kf.includes('isNonSongPlugin') && kf.includes('MAX_DURATION_MS'), 'karaoke filter logic');
const kvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/KaraokeViewModel.kt');
ok(kvm.includes('KaraokeSearchFilter.accepts'), 'karaoke search filtered');
ok(kvm.includes('已过滤有声/FM 等非歌曲结果'), 'karaoke empty message honest');
// 6b 设置图标特效
const fx = r('android/app/src/main/java/com/musicfusion/app/ui/SettingIconFx.kt');
ok(fx.includes('SettingIconFxBox') && fx.includes('呼吸光晕'), 'icon fx shared box');
ok(editor.includes('"设置图标特效"') && editor.includes('开启设置图标特效'), 'editor icon fx first section');
ok(editor.indexOf('"设置图标特效"') < editor.indexOf('"背景"'), 'icon fx before background');
ok(player.includes('SettingIconFxBox('), 'top bar icon fx wired');
ok(tb.includes('settingIconFx'), 'theme bundle includes icon fx');
ok(fx.includes('resolveSettingIconFx'), 'sync cover resolve wired');
const store = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt');
ok(store.includes('SYNC_COVER("同步封面特效")'), 'sync cover option');
ok(store.includes('settingIconSyncCoverImage'), 'sync cover image state');
ok(editor.includes('"同步封面图片"'), 'editor sync cover image switch');
ok(player.includes('settingIconSyncCoverImage'), 'top bar sync cover image');
const viz = r('android/app/src/main/java/com/musicfusion/app/ui/VisualizerView.kt');
ok(!viz.includes('baselineColor, Offset') && !viz.includes('color = baselineColor'),
  'visualizer no reference line');

// 小修1 重复命名参数静态检查（PlayerScreen 三遍同名参数防再犯）：
// 扫全部 main .kt，同一调用括号内同名命名参数出现两次即失败
{
  const path = await import('node:path');
  const strip = src => {
    let out = '', i = 0;
    while (i < src.length) {
      const c = src[i], n = src[i + 1] || '';
      if (c == '/' && n == '/') {
        while (i < src.length && src[i] != '\n') { out += ' '; i++; }
      } else if (c == '/' && n == '*') {
        out += '  '; i += 2;
        while (i < src.length &&
          !(src[i] == '*' && src[i + 1] == '/')) {
          out += src[i] == '\n' ? '\n' : ' '; i++;
        }
        out += '  '; i += 2;
      } else if (c == '"' && src.startsWith('"""', i)) {
        out += '   '; i += 3;
        while (i < src.length && !src.startsWith('"""', i)) {
          out += src[i] == '\n' ? '\n' : ' '; i++;
        }
        out += '   '; i += 3;
      } else if (c == '"') {
        out += ' '; i++;
        while (i < src.length && src[i] != '"' && src[i] != '\n') {
          if (src[i] == '\\') { out += '  '; i += 2; }
          else { out += ' '; i++; }
        }
        out += ' '; i++;
      } else if (c == "'") {
        const m = src.slice(i).match(/^'(\\.|[^'\\\n])'/);
        if (m) { out += ' '.repeat(m[0].length); i += m[0].length; }
        else { out += c; i++; }
      } else { out += c; i++; }
    }
    return out;
  };
  const dupNamedArgs = file => {
    const src = strip(r(file));
    const toks = [];
    const re = /[A-Za-z_][A-Za-z0-9_]*|==|!=|>=|<=|->|[(),={}\[\]:<>?]/g;
    let m;
    while ((m = re.exec(src))) toks.push(m[0]);
    const stack = [], bad = [];
    for (let k = 0; k < toks.length; k++) {
      const t = toks[k];
      if (t == '(') stack.push(new Set());
      else if (t == ')') stack.pop();
      else if (/^[A-Za-z_]/.test(t) && toks[k + 1] == '=' &&
        stack.length &&
        (toks[k - 1] == '(' || toks[k - 1] == ',')) {
        const top = stack[stack.length - 1];
        if (top.has(t)) bad.push(t);
        top.add(t);
      }
    }
    return bad;
  };
  const ktFiles = [];
  const walk = d => {
    for (const e of fs.readdirSync(d, { withFileTypes: true })) {
      const f = path.join(d, e.name);
      if (e.isDirectory()) walk(f);
      else if (e.name.endsWith('.kt')) ktFiles.push(f);
    }
  };
  walk('android/app/src/main/java');
  const dupFiles = ktFiles.filter(f => dupNamedArgs(f).length);
  ok(dupFiles.length == 0,
    'no duplicate named args: ' + dupFiles.join(','));
  // 最终小修1 孤行逗号静态检查（歌曲卡加 border 时
  // 机械插入留双逗号孤行 24 处防再犯）：扫全部 main
  // .kt，整行只有逗号即失败（Kotlin 双逗号编译错误）
  const orphanFiles = ktFiles.filter(f =>
    r(f).split('\n').some(l => /^\s*,\s*$/.test(l)));
  ok(orphanFiles.length == 0,
    'no orphan comma lines: ' + orphanFiles.join(','));
}
// 小修2 类型行上移 + 预选带入
ok(ds.includes('private fun SearchTypeRow('), 'shared search type row');
ok((ds.match(/SearchTypeRow\(/g) || []).length >= 2,
  'type row fixed in one search page');
const dvm = r('android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt');
ok(dvm.includes('fun onSearchPreservingTab()'),
  'preselected tab search preserves tab');
ok(nav.includes('onSearchPreservingTab'), 'preselect wired in AppNav');
ok(ds.indexOf('SearchTypeRow(state.searchTab') <
  ds.indexOf('DiscoverScopeChips(state, onScopeChange)',
    ds.indexOf('private fun SearchResultsContent(')),
  'type row above search box, scope below');
// 小修3 历史分类词过滤
ok(ds.includes('fun isCategoryWord(') &&
  ds.includes('fun sanitizeHistory('), 'history category filter');
ok(dvm.includes('sanitizeHistory(') &&
  dvm.includes('_state.value.customSuggestWords)'),
  'history load/record filter wired');
// 小修4 主题快照可视化细项
ok(tb.includes('vizBandCount') && tb.includes('vizGain') &&
  tb.includes('vizHeightDp') && tb.includes('vizShowPeaks'),
  'theme bundle viz fine items');
ok(nav.includes('bandCount = bundle.vizBandCount') &&
  nav.includes('setHeightDp(bundle.vizHeightDp)'),
  'theme apply viz fine items');
ok(mine.includes('vizBandCount ='), 'current bundle collects viz fine');

// 第8子项 进度行 ±10s + 计时下移 + 高度压紧
ok(player.includes('Seek10Button(') &&
  player.includes('ic_seek_back_10') &&
  player.includes('ic_seek_forward_10') &&
  player.includes('Seek10DisplayStyle.TEXT_10S'),
  'seek10 icon default text optional');
ok(player.includes('fun seekByMs(') &&
  player.includes('seekByMs(') &&
  player.includes('-10_000L') && player.includes('10_000L'),
  'seekByMs clamped wired both ways');
// fix261 第三档计时贴两端，第二档内缩44
ok(player.includes('0.dp else 44.dp'),
  'time labels below progress aligned to ends');
ok(player.includes('Modifier.fillMaxWidth().height(40.dp)'),
  'progress row compacted to 40dp');
const seekTest = r('android/app/src/test/java/com/musicfusion/app/ui/SeekByTest.kt');
ok(seekTest.includes('边界钳制0与总时长'), 'seek clamp unit test');

ok(player.includes('ProgressRowMode.CLASSIC_TIME_SIDES') &&
  player.includes('ProgressRowMode.SEEK10_TIME_BELOW'),
  'progress row mode both layouts');
ok(editor.includes('"进度行显示模式"') &&
  editor.includes('ProgressRowMode.entries'),
  'editor progress row mode option');
const pcs = r('android/app/src/main/java/com/musicfusion/app/settings/PlayerControlSettingsStore.kt');
ok(pcs.includes('enum class ProgressRowMode') &&
  pcs.includes('player.progress_row_mode'),
  'progress row mode persisted default seek10');
ok(tb.includes('progressRowMode') &&
  tb.includes('progressRowMode == other.progressRowMode'),
  'theme bundle progress row mode + customized');
ok(nav.includes('progressRowMode = bundle.progressRowMode') &&
  mine.includes('progressRowMode ='),
  'theme apply/collect progress row mode');

ok(player.includes('PlayerSettingIconButton(') &&
  player.includes('SleepTimerButton('),
  'fullscreen top bar sleep + fx setting icon');
// fix261 歌词全屏设置补全整套，显示开关在编辑器首项
ok(player.includes('"歌词全屏设置"') &&
  player.includes('lyricMode = true'),
  'fullscreen settings full editor');
ok(player.includes('ic_lyric_adjust'),
  'lyric pace icon right center');
// 最终小修2 模式②经典式歌词全屏恢复一行 ±10（不带
// 睡眠，睡眠顶栏）；模式①进度行已有 ±10 不显此行
ok(player.includes('classicSeek10Row: Boolean = false') &&
  player.includes('classicSeek10Row = true') &&
  (player.match(/classicSeek10Row = true/g) || []).length == 1,
  'classic seek10 row fullscreen only');
ok(player.includes('if (classicSeek10Row &&') &&
  player.includes('ProgressRowMode.CLASSIC_TIME_SIDES) Row('),
  'classic seek10 row only in classic mode');

// fix260 纯歌词控制可视化，删单独开关
ok(!editor.includes('"歌词全屏显示可视化"') &&
  editor.includes('pickVisualizerEffect(null)'),
  'pure lyric controls viz, no separate switch');
ok(player.includes('heightDp = visualizerHeightDp') &&
  player.includes('CoverStyle.LYRICS_ONLY'),
  'fullscreen viz normal height, pure lyric clears');
ok(tb.includes('lyricFullscreenVisualizer') &&
  nav.includes('setLyricFullscreenVisualizer') &&
  mine.includes('lyricFullscreenVisualizer ='),
  'theme bundle lyric fullscreen viz');

ok(editor.includes('"前进/后退显示方式"') &&
  tb.includes('seek10DisplayStyle'),
  'seek10 display style option + bundle');

// 歌曲卡全枚举：色差底 + 38% 前景描边
const cardFiles = ['DiscoverScreen','LibraryScreen',
  'CollectionDetailScreen','MvChannelScreen','KaraokeScreen',
  'PlaylistDetailScreen','MvDetailScreen','AppNav'];
for (const f of cardFiles) {
  const src = r('android/app/src/main/java/com/musicfusion/' +
    'app/ui/' + f + '.kt');
  ok(src.includes('songCardBackground') &&
    src.includes('songCardBorderColor'),
    'song card contrast+border ' + f);
  ok(!src.includes('containerColor = tokens.card'),
    'no plain card container ' + f);
}
const theme = r('android/app/src/main/java/com/musicfusion/' +
  'app/ui/theme/Theme.kt');
ok(theme.includes('val songCardBackground') &&
  theme.includes('lerp(background, onBackground, 0.14f)') &&
  theme.includes('onSurface.copy(alpha = 0.38f)'),
  'song card tokens contrast formula');

console.log(`fix258-verify ${n} ok`);
