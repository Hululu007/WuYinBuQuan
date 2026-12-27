#!/usr/bin/env node
/** fix126：来源标签具体平台+副标题去重+播放标题两行。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.89"') && gradle.includes("?: 489000"),
  "version 0.4.89/489000");
const vm = read("android/app/src/main/java/com/musicfusion/app/ui/viewmodel/DiscoverViewModel.kt");
ok(vm.includes("RecordingSourceLabels")&&read("android/app/src/main/java/com/musicfusion/app/ui/SourceStamp.kt").includes("pluginNames[it.pluginId]"), "最近播放印戳具体平台（fix170共用解析）");
ok(vm.includes("pluginNames[src.pluginId]"), "详情行来源具体平台");
const app = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
ok(app.includes("pluginNames[src.pluginId]"), "播放来源具体平台");
const disc = read("android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
ok(disc.includes("来源只留印戳一处"), "最近播放副标题去重");
const coll = read("android/app/src/main/java/com/musicfusion/app/ui/CollectionDetailScreen.kt");
ok(coll.includes("来源只留印戳一处"), "集合详情副标题去重");
const player = read("android/app/src/main/java/com/musicfusion/app/ui/PlayerScreen.kt");
ok(player.includes("歌名一行、歌手一行"), "播放标题两行");
ok(!player.includes("alignByBaseline"), "无同行基线挤压");
console.log(`fix126-verify: ${n} passed`);
