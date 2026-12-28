/** fix216：应用模块手动开关全部底部菜单（设置固定），拖放排序保留。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.43"') &&
  read("android/app/build.gradle.kts").includes("?: 543000"), "version 0.5.43/543000");
ok(read("server/src/version.ts").includes('"0.5.43"') &&
  read("server/src/version.ts").includes('"fix223"'), "期望服务器 v0.5.43/fix216");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
for (const tab of ["DISCOVER", "LIBRARY", "MV", "KARAOKE", "PERFORMANCE", "WRITESONG", "RADIO"]) {
  ok(mine.includes(`Tab.${tab} to`), `应用模块含 ${tab} 手动开关`);
}
ok(mine.includes("onToggle = onNavTabToggle") &&
  mine.includes("都可手动开启关闭"), "手动开关接线与说明");
ok(mine.includes('"设", "设置", "固定最后 · 不可开关排序"') &&
  mine.includes("enabled = true, switchEnabled = false"), "设置固定不可开关");
ok(mine.includes("detectDragGesturesAfterLongPress") &&
  mine.includes("onOrderChange(localOrder)") &&
  mine.includes("dragHandle = true"), "拖放排序保留不改动");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
for (const fn of ["setDiscoverEnabled", "setLibraryEnabled", "setMvEnabled",
  "setKaraokeEnabled", "setPerformanceEnabled", "setWriteSongEnabled", "setRadioEnabled"]) {
  ok(nav.includes(fn), `开关持久化 ${fn}`);
}
ok(nav.includes("Tab.MINE -> Unit // 设置固定不可关") &&
  nav.includes("} + Tab.MINE"), "设置固定最后常驻");
const store = read("android/app/src/main/java/com/musicfusion/app/settings/NavSettingsStore.kt");
ok(store.includes('"nav.tab_order"') && store.includes("fun setTabOrder"), "顺序持久化");
console.log(`fix216-verify ${n} 项全过`);
