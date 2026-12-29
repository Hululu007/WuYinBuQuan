/** fix218：向导从备份还原留在向导内，成功自动下一步/摘要。 */
import { readFileSync } from "node:fs";
const read = (p) => readFileSync(p, "utf8");
let n = 0; const ok = (c, m) => { if (!c) throw new Error(m); n++; };
ok(read("android/app/build.gradle.kts").includes('?: "0.5.60"') &&
  read("android/app/build.gradle.kts").includes("?: 560000"), "version 0.5.48/548000");
ok(read("server/src/version.ts").includes('"0.5.60"') &&
  read("server/src/version.ts").includes('"fix240"'), "期望服务器 v0.5.48/fix218");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
const wiz = read("android/app/src/main/java/com/musicfusion/app/ui/OnboardingWizard.kt");
const importBackup = nav.slice(nav.indexOf("onImportBackup = {"));
ok(importBackup.includes("wizardOpen = true") &&
  importBackup.includes("wizardRestorePending = true") &&
  !importBackup.slice(0, 600).includes("finishWizard()") &&
  !importBackup.slice(0, 600).includes("current = Tab.MINE"),
  "向导还原不关向导不切设置页");
ok(nav.includes("wizardRestoreMessage = \"正在导入插件备份…\"") &&
  nav.includes("wizardRestoreMessage = restoreResult"),
  "还原进度与结果回显向导");
ok(nav.includes("已取消从备份还原，可重试或点下一步继续"),
  "取消选文件留在向导");
ok(nav.includes("wizardRestoreDoneNonce++") &&
  nav.includes("!restoreResult.startsWith(\"备份导入失败\")"),
  "成功才发自动继续信号");
ok(wiz.includes("restoreMessage: String?") &&
  wiz.includes("WizardBodyText(restoreMessage)"),
  "向导弹窗内显示还原进度");
ok(wiz.includes("LaunchedEffect(restoreDoneNonce)") &&
  wiz.includes("step < lastStep) onStepChange(step + 1)"),
  "还原成功自动进下一步/摘要");
ok(nav.includes("restoreMessage = wizardRestoreMessage") &&
  nav.includes("restoreDoneNonce = wizardRestoreDoneNonce"),
  "AppNav 向向导传进度与成功信号");
console.log(`fix218-verify ${n} 项全过`);
