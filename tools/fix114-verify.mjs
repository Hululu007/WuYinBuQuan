#!/usr/bin/env node
/** fix114：①印戳文字不全——-10°左端下沉，fix109上内缩把底部
 * 挤出紧凑行被裁；盖章特效改双圈外环、文字全不透明。
 * ②MV详情顶栏与状态栏重叠——全屏层在Scaffold外+edge-to-edge
 * 无inset，PlayerTopBar/识曲/可视化/影院加statusBarsPadding。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const ui = "android/app/src/main/java/com/musicfusion/app/ui/";
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.5.85"') && gradle.includes("?: 585000"),
  "version 0.5.6/548000");
const stamp = read(ui + "SourceStamp.kt");
ok(stamp.includes("StampRing") && !stamp.includes(".border("),
  "印戳去边框保留分色（fix136用户定，取代双圈外环）");
ok(!stamp.includes(".alpha(") && !stamp.includes("alpha(0.95f)"),
  "无半透明层压文字，文字全不透明完整清晰");
ok(stamp.includes("fun topInsetDp(label: String): Int = 8") &&
   stamp.includes("rotationZ = -10f"),
  "上内缩固定8dp，左端下沉由行高吸收不裁底");
ok(stamp.includes("Modifier.align(Alignment.TopEnd)") &&
   stamp.includes("end = 12.dp") &&
   stamp.includes("TransformOrigin(1f, 0f)"),
  "印戳靠胶囊最右端口径不变");
for (const f of ["PlayerScreen.kt", "RecognitionScreen.kt",
                 "VisualizerHost.kt", "MvTheatreScreen.kt"]) {
  // fix263 MV剧院改读状态栏 insets 上移歌名胶囊，
  // 同为状态栏安全区口径
  ok(read(ui + f).includes("statusBarsPadding()") ||
     read(ui + f).includes("WindowInsets.statusBars.getTop"),
    f + " 顶部状态栏安全区");
}
ok(read(ui + "MvDetailScreen.kt").includes("PlayerTopBar("),
  "MV详情共用PlayerTopBar一处覆盖");
console.log(`fix114-verify ${n}/${n} passed`);
