import { readFileSync } from "node:fs";
const read=(p)=>readFileSync(new URL(p,import.meta.url),"utf8");
const mine=read("../android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
const player=read("../android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
const nav=read("../android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const discover=read("../android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
const vm=read("../android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
const container=read("../android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const daos=read("../android/app/src/main/java/com/musicfusion/app/data/db/Daos.kt");
const appearance=read("../android/app/src/main/java/com/musicfusion/app/settings/PlayerAppearanceSettingsStore.kt");
const control=read("../android/app/src/main/java/com/musicfusion/app/settings/PlayerControlSettingsStore.kt");
const gradle=read("../android/app/build.gradle.kts");
let n=0;const ok=(c,m)=>{if(!c)throw new Error(m);n++;};
// 1 发现来源拖放去上移下移
ok(mine.includes("DiscoverSourceEditor")&&mine.includes("全部（固定首位）"),"discover source fixed all");
ok((mine.match(/detectDragGesturesAfterLongPress/g)||[]).length>=2,"drag reorder nav+discover");
ok(!mine.includes('Text("上移"')&&!mine.includes('Text("下移"'),"no up/down buttons");
ok(mine.includes("长按拖放排序"),"drag hint copy");
// 2 进度条形状+动态，删整区换肤
for(const e of ["SLIM","THICK","WAVE","SEGMENT","CAPSULE"]) ok(control.includes(e)&&player.includes("ProgressStyle."+e),"shape "+e);
for(const e of ["STATIC","FLOW","BREATH","BEAT"]) ok(control.includes(e),"dynamic "+e);
for(const e of ["FLOW","BREATH","BEAT"]) ok(player.includes("ProgressDynamic."+e),"dynamic render "+e);
ok(control.includes("player.progress_dynamic"),"dynamic persist");
ok(!appearance.includes("ControlBarStyle")&&!player.includes("ControlBarStyle")&&!mine.includes("ControlBarStyle")&&!nav.includes("ControlBarStyle"),"whole-area skin gone");
ok(read("../android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt").includes("进度条样式（形状）"),"settings shape+dynamic");
// fix258 绑定编辑取消，旧绑定迁移进主题成套搭配
ok(mine.includes("THEME_BUNDLE_PRESETS"),"bind migrated to theme bundle");
ok(appearance.includes("progress_shape")&&appearance.includes("progress_dynamic"),"binding persist");
ok(nav.includes("bundle.progressStyle")&&nav.includes("bundle.progressDynamic"),"nav apply theme bundle");
// 3 最近/收藏提速
ok(daos.includes("ofRecordings")&&daos.includes("observeFavoritesLimit")&&daos.includes("observeLocalRecordingsLimit"),"dao batch+limit");
ok(vm.includes("ofRecordings(rows.map")&&vm.includes("observeFavoritesLimit(\"local\", 10)")&&vm.includes("observeLocalRecordingsLimit(10)"),"vm batch+limit");
ok(container.includes("ofRecordings(recordings.map"),"play queue batch sources");
// 搜索子分类保持：全部不显示，在线才显示
ok(discover.includes("state.scope == DiscoverScope.ONLINE &&"),"subcategory online only");
ok(/0\.[3-9]\./.test(gradle),"version >=0.3");
console.log(`fix74 verify ${n} checks ok`);
