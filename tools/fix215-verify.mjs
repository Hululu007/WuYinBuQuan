/** fix215：只有全能型我的默认关，其余我的默认开居中。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.63"') &&
  read("android/app/build.gradle.kts").includes("?: 563000"), "version 0.5.48/548000");
ok(read("server/src/version.ts").includes('"0.5.63"') &&
  read("server/src/version.ts").includes('"fix243"'), "期望服务器 v0.5.48/fix215");
const wiz = read("android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt");
ok(wiz.includes('"全能型"') && wiz.includes("library = false"), "全能型我的默认关");
ok((wiz.match(/library = true/g) || []).length === 6, "其余六场景我的默认开");
ok(wiz.includes('"discover", "library", "mv"') &&
  wiz.includes('"performance", "library", "writesong"'), "我的居中底部序");
ok(wiz.includes("visibleTabsLabel") && wiz.includes("tabOrder.forEach"), "摘要按底部序明示");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("setTabOrder(scene.tabOrder)"), "向导场景同步底部序");
const mine = read("android/app/src/main/java/com/musicfusion/app/ui/MineScreen.kt");
ok((mine.match(/scene\.tabOrder\.mapNotNull/g) || []).length === 2, "设置应用模块场景同步底部序");
console.log(`fix215-verify ${n} 项全过`);
