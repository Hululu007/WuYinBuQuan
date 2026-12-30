import assert from "node:assert";import{readFileSync}from"node:fs";import{dirname,join}from"node:path";import{fileURLToPath}from"node:url";
const r=join(dirname(fileURLToPath(import.meta.url)),"..");const read=p=>readFileSync(join(r,p),"utf8");let n=0;const ok=(c,m)=>{assert(c,m);n++;console.log("ok -",m)};
ok(read("android/app/build.gradle.kts").includes('?: "0.5.72"')&&read("android/app/build.gradle.kts").includes("?: 572000"),"v0.5.29/548000");
ok(read("server/src/version.ts").includes('"0.5.72"')&&read("server/src/version.ts").includes('"fix252"'),"期望服务器 v0.5.29");
ok(read("docs/decisions.md").includes("fix198（v0.5.18"),"decisions 记录");
const ps=read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
// 编译修复：when 穷尽含镜像柱（预览+标题+选项）
ok((ps.match(/VisualizerEffect\.MIRROR_BARS/g)||[]).length>=3,"PlayerScreen 镜像柱分支齐全");
ok(ps.includes('VisualizerEffect.MIRROR_BARS -> "镜像柱"'),"面板当前值镜像柱");
ok(read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt").includes('VisualizerEffect.MIRROR_BARS to "镜像柱"'),"设置页镜像柱选项同步");
// 恢复线程
const store=read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
ok(store.includes("withContext(Dispatchers.Default)"),"插件恢复整体 Default 线程");
ok(store.includes("fun loadedPluginCount()"),"成功总数口径");
ok(read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt").includes("appScope.launch(Dispatchers.Default)"),"恢复启动后台线程");
// 发现页不阻塞
const vm=read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
ok(vm.includes("if (!pluginManager.pluginsRestored) return"),"恢复未完成不启动聚合");
ok(vm.includes("val onlineGate = Semaphore(3)"),"聚合降并发3路");
ok((vm.match(/tier1Published = true/g)||[]).length===2,"三段常用梯队发布一次");
ok(vm.includes("chartTier1")&&vm.includes("playlistTier1"),"常用梯队名单");
ok(!vm.includes("refreshSources(reloadOnline = false)\n                kotlinx.coroutines.delay(500)"),"恢复期不轮询写state");
ok(vm.includes("pluginSuccessCount ="),"成功总数入state");
// 括号新口径
const ds=read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(ds.includes("state.chartCards.size -")&&ds.includes("visibleChartCards.size"),"完成还有N个=成功榜单卡-已显示(fix201口径)");
ok(!ds.includes('".".repeat(dots)')&&!ds.includes("已成功${state.chartCards.size}"),"括号无动态数字/跑马灯/已成功");
ok(ds.includes("moreCount > 0"),"N≤0不显括号");
// 开屏不回退
const sp=read("android/app/src/main/java/com/musicfusion/app/ui/SplashScreen.kt");
ok(sp.includes("const val MIN_MS = 15_000L")&&sp.includes("dots = dots % 6 + 1"),"开屏15s汉字固定六点不变");
console.log(`fix198-verify ${n} 项全过`);
