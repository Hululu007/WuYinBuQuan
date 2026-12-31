#!/usr/bin/env node
/** fix129：可视化弹窗实底+动态背景立即生效+音频可视化显示。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.84"') && gradle.includes("?: 584000"), "version 0.5.6/548000");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt")+read("android/app/src/main/java/com/musicfusion/app/ui/PlayerAppearanceEditor.kt");
ok(player.includes("containerColor = tokens.dialogSurface"), "可视化弹窗实底与其他弹窗一致 dialogSurface");
ok(player.includes("import com.musicfusion.app.ui.theme.dialogSurface"), "dialogSurface 导入");
ok(player.includes("if (enabled && heightDp > 0)"), "可视化启用即占位显示不整条消失");
ok(player.includes("自动搜索候选，选定即生效"), "动态背景文案自动搜索");
ok(!player.includes("未加载 MV 时先点 MV 选候选"), "旧手动加载文案去除");
const viz = read("android/app/src/main/java/com/musicfusion/app/ui/VisualizerView.kt");
ok(viz.includes("音频可视化需录音权限读取真实频谱"), "无帧源明示权限原因");
const nav = read("android/app/src/main/java/com/musicfusion/app/ui/AppNav.kt");
ok(nav.includes("vizPermissionAsked") && nav.includes("visualizerPermissionLauncher.launch"), "播放页启用可视化自动请求录音权限");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/PlayerViewModel.kt");
// fix261小修 启动背景统一 startDynamicBackground：纯听歌
// 无保留待命自动搜 MV 候选（双开关共用）
// fix263 显式开动态背景仍自动搜 MV；进歌词面静默
// 启动 allowPicker=false 不串 MV 搜索页
ok(vm.includes("fun startDynamicBackground(") && vm.includes("restoreRetainedMv(targetBackground = true)") && vm.includes("enterMv()") && vm.includes("allowPicker = false"), "动态背景纯听歌态打开自动搜 MV");
ok((vm.match(/maybeApplyDynamicBackground\(\)/g) || []).length >= 3, "候选选定自动进背景双路径");
ok(player.includes("ic_lyric_up") && player.includes("ic_lyric_down"), "歌词偏移右侧竖排后退上前进下");
ok(player.includes("width(160.dp)"), "歌词偏移右栏宽160(fix264美化)");
ok((player.match(/tokens\.dialogSurface/g)||[]).length>=2, "自定义抽屉+歌词偏移栏实底统一");
console.log(`fix129 verify ${n} checks passed`);
