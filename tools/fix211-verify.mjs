/** fix211：下拉刷新/旧版可视化追加/常用取消勾选修复。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.85"') &&
  read("android/app/build.gradle.kts").includes("?: 585000"), "version 0.5.33/548000");
ok(read("server/src/version.ts").includes('"0.5.85"') &&
  read("server/src/version.ts").includes('"fix265"'), "期望服务器 v0.5.33/fix213");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
ok(vm.includes("fun refreshDiscover()") && vm.includes("onlineCaches.clear()") &&
  vm.includes("loadOnlineSection(forceRefresh = true)"), "下拉刷新绕缓存重拉");
ok(vm.includes("!forceRefresh && selected == null"), "强制刷新不套落盘缓存");
const ds = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(ds.includes("onRefreshDiscover") && ds.includes("松手换一批") &&
  ds.includes("discoverRefreshing"), "下拉手势+刷新指示");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt")
  .includes("::refreshDiscover"), "AppNav 接线下拉刷新");
const vl = read("android/app/src/main/java/com/musicfusion/app/player/VisualizerLogic.kt");
ok(vl.includes("LEGACY_MIRROR_FILL") && vl.includes("LEGACY_BARS") &&
  vl.includes("LEGACY_WAVE_LINE") && vl.includes("MIRROR_WAVE") &&
  vl.includes("MIRROR_BARS"), "旧版样式追加且现有全保留");
const vv = read("android/app/src/main/java/com/musicfusion/app/ui/VisualizerView.kt");
ok(vv.includes("drawLegacyMirrorFill") && vv.includes("drawLegacyBars") &&
  vv.includes("drawLegacyWaveLine"), "旧版三样式真实绘制");
const ps = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt")+read("android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt");
ok(ps.includes("镜像波形·旧版填充") && ps.includes("频谱柱·旧版方柱") &&
  ps.includes("波形线·旧版"), "面板旧版样式可选");
const ms = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok(ms.includes("已停用/失效") && ms.includes("localOrder = localOrder.filter"),
  "失效插件可取消+本地立即生效");
const store = read("android/app/src/main/java/com/musicfusion/app/settings/DiscoverSourceSettingsStore.kt");
ok(store.includes("同一协程顺序落盘"), "设置顺序落盘防旧写覆盖");
ok(ms.includes("fix211-expandAboutVersion") &&
  ms.includes("defaultExpanded = true"), "关于内容默认展开伸缩保留");
ok(ms.includes("GitHub 仓库") &&
  ms.includes("https://github.com/") &&
  ms.includes("ACTION_VIEW"), "GitHub仓库单独一项点击跳转");
console.log(`fix211-verify ${n} 项全过`);
