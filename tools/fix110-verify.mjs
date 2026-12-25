#!/usr/bin/env node
/** fix110：继续听卡片顺序（用户 2026-12-25 19:18）。
 * 最近播放/我的收藏/我的歌单/本地歌曲，本地歌曲移到我的歌单之后。 */
import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };
const gradle = read("android/app/build.gradle.kts");
ok(gradle.includes('?: "0.4.25"') && gradle.includes("?: 425000"),
  "version 0.4.25/425000");
const discover = read(
  "android/app/src/main/java/com/musicfusion/app/ui/DiscoverScreen.kt");
const entries = discover.slice(
  discover.indexOf("val entries = buildList"),
  discover.indexOf('title = "继续听"'));
const order = ["最近播放", "我的收藏", "我的歌单", "本地歌曲"]
  .map((t) => entries.indexOf(`title = "${t}"`));
ok(order.every((i) => i >= 0) &&
   order[0] < order[1] && order[1] < order[2] && order[2] < order[3],
  "继续听顺序 最近播放/我的收藏/我的歌单/本地歌曲");
ok(entries.includes('onOpenContinue("local")') &&
   entries.includes('onOpenContinue("playlists")') &&
   entries.includes('onOpenContinue("favorite")'),
  "各卡点击入口不变");
ok(discover.includes("我的歌单/本地歌曲"),
  "继续听说明文案顺序同步");
console.log(`fix110-verify ${n}/${n} 通过`);
