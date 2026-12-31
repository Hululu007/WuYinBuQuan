import fs from 'node:fs';
const r = p => fs.readFileSync(p, 'utf8');
let n = 0;
const ok = (c, m) => { n++; if (!c) { console.error('FAIL', m); process.exit(1); } };
const b = r('android/app/build.gradle.kts');
const s = r('server/src/version.ts');
ok(b.includes('?: "0.5.85"') && b.includes('?: 585000'), 'version 0.5.72');
ok(s.includes('"0.5.85"') && s.includes('"fix265"'), 'server fix261');
const mile = r('android/app/src/main/java/com/musicfusion/app/ui/MilestoneProgress.kt');
ok(mile.includes('TOTAL_DONE = 46') &&
   mile.includes('MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107)'),
   'counts 41/175 31/107');
// 1 胶囊跟随封面反差：令牌配色，无写死深蓝/绿
const ps = r('android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt');
ok(ps.includes('胶囊跟随封面反差') &&
   ps.includes('val capsuleBg = (tokens.navigationBar ?: tokens.surface)') &&
   ps.includes('val capsuleAccent = tokens.primary'),
   'capsule tokens follow cover');
ok(!ps.includes('0xE61A2038') && !ps.includes('tint = Color(0xFF7EE0C3)'),
   'capsule no hardcoded navy/green');
// 2 全自动主题派生 + 设置第一第二 + 双选中
const theme = r('android/app/src/main/java/com/musicfusion/app/ui/theme/Theme.kt');
ok(theme.includes('enum class CoverThemePreset') &&
   theme.includes('AUTO_ALL("全自动搭配"') &&
   theme.includes('AUTO_PLAYER_ONLY(') &&
   theme.includes('"仅播放页自动"') &&
   theme.includes('fun isSelected(followGlobal: Boolean, followPlayer: Boolean)'),
   'cover theme preset derived');
const mine = r('android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt');
const bundle252 = r('android/app/src/main/java/com/musicfusion/app/settings/ThemeBundle.kt');
ok(bundle252.indexOf('CoverThemePreset.AUTO_ALL') <
     bundle252.indexOf('CoverThemePreset.AUTO_PLAYER_ONLY') &&
   bundle252.indexOf('CoverThemePreset.AUTO_PLAYER_ONLY') <
     bundle252.indexOf('"原型推荐"') &&
   mine.includes('presets.chunked(2)'),
   'settings auto presets first');
ok(mine.includes('pickThemeBundle(preset.bundle)') &&
   bundle252.includes('followGlobal = true') &&
   bundle252.includes('followPlayer = true'),
   'settings auto pick wiring');
// 3 向导默认全自动 + 摘要
const wiz = r('android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt');
ok(wiz.includes('推荐全自动搭配') &&
   wiz.includes('CoverThemePreset.entries.forEach') &&
   wiz.indexOf('CoverThemePreset.entries.forEach') <
     wiz.indexOf('Triple("原型推荐"'),
   'wizard auto presets first default');
const nav = r('android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt');
ok(nav.includes('向导全自动主题两开关同状态源') &&
   nav.includes('container.themeStore.setCoverFollowGlobal(enabled)'),
   'wizard auto wiring');
// 4 识曲历史 + 预确认并行
const rec = r('android/app/src/main/java/com/musicfusion/app/ui/RecognitionScreen.kt');
ok(rec.includes('预确认并行') &&
   rec.includes('val engineJob = async') &&
   rec.includes('if (!engineJob.await()) return@async') &&
   rec.includes('engineBlocked.get()'),
   'recognition parallel pre-confirm');
ok(rec.includes('正在确认识曲服务…这一段已在录，确认后自动上传'),
   'recognition confirming copy');
ok(rec.includes('识曲历史（成功/失败）') &&
   rec.includes('recordHistory(RecognitionHistoryEntry(') &&
   rec.includes('success = true') &&
   rec.includes('title = "未识别到歌曲"') &&
   rec.includes('"recognition_history"'),
   'recognition history record+list');
const hist = r('android/app/src/main/java/com/musicfusion/app/ui/RecognitionHistory.kt');
ok(hist.includes('object RecognitionHistoryLogic') &&
   hist.includes('const val MAX_ENTRIES = 50'),
   'history logic cap 50');
const htest = r('android/app/src/test/java/com/musicfusion/app/ui/RecognitionHistoryTest.kt');
ok(htest.includes('历史成功失败编解码往返') &&
   htest.includes('全自动主题派生选中'),
   'history+preset tests');
// 5 歌词微调步进对比
ok(ps.includes('步进自绘胶囊显数字') &&
   ps.includes('if (selected) tokens.primary') &&
   ps.includes('if (selected) tokens.background') &&
   ps.includes('tokens.card.compositeOver(tokens.background)'),
   'lyric step chip contrast');
ok(ps.includes('fun MvPlaybackControlOverlay') &&
   ps.includes('"MV 播放控制"') &&
   ps.includes('不用听歌可视化/封面样式面板'),
   'mv control panel not listening panel');
const mvDetail = r('android/app/src/main/java/com/musicfusion/app/ui/MvDetailScreen.kt');
const mvTheatre = r('android/app/src/main/java/com/musicfusion/app/ui/MvTheatreScreen.kt');
ok(mvDetail.includes('description = "MV播放控制"') &&
   mvTheatre.includes('description = "MV播放控制"'),
   'mv settings button label');
// 6 向导新装默认原型推荐深色全自动，已存键优先不强改
ok(theme.includes('val themeStyle: ThemeStyle = ThemeStyle.PROTOTYPE') &&
   theme.includes('val themeMode: ThemeMode = ThemeMode.DARK') &&
   theme.includes('新装默认原型推荐深色'),
   'new install default prototype dark');
ok(theme.includes('dao.get(KEY_THEME_STYLE)') &&
   theme.includes('?: ThemeStyle.PROTOTYPE') &&
   theme.includes('dao.get(KEY_THEME_MODE)') &&
   theme.includes('?: ThemeMode.DARK') &&
   theme.includes('有已存键原样恢复'),
   'saved theme keys win over default');
ok(htest.includes('新装默认原型推荐深色全自动'),
   'new install default test');
console.log(`fix252-verify ${n} ok`);
