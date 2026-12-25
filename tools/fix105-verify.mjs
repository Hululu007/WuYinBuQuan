#!/usr/bin/env node
/** fix105：所有歌曲列表印戳靠卡片胶囊最右端对齐。
 * 根因：行印戳父 Box 裸写只包内容宽，TopEnd 只对齐到
 * 标题/副标题内容右端，印戳停在标题附近、右边缘参差。
 * 修复：全部水印父 Box + 榜单卡 Box 撑满卡片宽。 */
import assert from "node:assert";
import { readFileSync, readdirSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const ui = "android/app/src/main/java/com/musicfusion/app/ui/";
const gradle = read("android/app/build.gradle.kts");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.23"') && gradle.includes("?: 423000"),
  "version 0.4.23/423000");

// 枚举全部水印调用点：父 Box 必须 fillMaxWidth
const files = readdirSync(join(r, ui)).filter((f) => f.endsWith(".kt"));
let watermarkSites = 0;
for (const f of files) {
  const src = read(ui + f);
  const lines = src.split("\n");
  lines.forEach((line, i) => {
    if (!line.includes("SourceStampRowWatermark(")) return;
    if (line.includes("fun BoxScope")) return;
    watermarkSites++;
    const before = lines.slice(Math.max(0, i - 8), i).join("\n");
    ok(/Box\(Modifier\.fillMaxWidth\(\)\)/.test(before),
      `${f}:${i + 1} 水印父 Box 撑满卡片宽`);
  });
}
ok(watermarkSites === 7, `水印调用点共 7 处（实测 ${watermarkSites}）`);

// 榜单大卡印戳 TopEnd 的父 Box 同样撑满
const discover = read(ui + "DiscoverScreen.kt");
ok((discover.match(/Box\(Modifier\.fillMaxWidth\(\)\)/g) || []).length >= 3,
  "发现页搜索/最近/榜单三处 Box 撑满");

// 印戳组件口径不变：TopEnd + 右距 12dp + 支点右上角 + 分色
const stamp = read(ui + "SourceStamp.kt");
ok(stamp.includes("Modifier.align(Alignment.TopEnd)") &&
  stamp.includes(".padding(end = 12.dp, top = 10.dp)") &&
  stamp.includes("TransformOrigin(1f, 0f)"),
  "印戳 TopEnd 右距12dp 支点右上角");
ok(stamp.includes("NETEASE_RED") && stamp.includes("QQ_YELLOW") &&
  stamp.includes("QISHUI_GREEN") && stamp.includes("BILIBILI_PURPLE"),
  "定版色表保留");

// 最近播放副标题避让右端印戳
ok(discover.includes("fix105 副标题同样避让右端印戳"),
  "最近播放副标题避让");

// 卡片印戳（封面角/Row 右端）本就在最右端，入口保留
ok(read(ui + "MvChannelScreen.kt").includes("SourceStampCard(") &&
  read(ui + "MvDetailScreen.kt").includes("SourceStampCard("),
  "MV 列表/详情卡片印戳保留");

// 长页面进度就近显示：一键更新/订阅导入/同步清单
const mine = read(ui + "MineScreen.kt");
ok(mine.includes("isUpdateNotice") && mine.includes("isSubscriptionNotice") &&
  mine.includes("isSyncNotice") && mine.includes("inlineNotice"),
  "插件进度消息分流谓词");
ok(mine.includes("state.message != null && inlineNotice == null"),
  "就近消息不再挂页面顶部");
ok((mine.match(/inlineNotice\?\.takeIf/g) || []).length === 3,
  "三板块标题上方就近显示");

// suno 接口不兼容根因：axios 无 default，TS 插件 .default.get 抛 TypeError
const axiosShim = read("android/app/src/main/assets/shims/axios.js");
ok(axiosShim.includes("instance.default = instance"),
  "axios default 自引用（suno 兼容）");
// 网易云下载流中断自动重试一次
const store = read("android/app/src/main/java/com/musicfusion/app/plugin/PluginStore.kt");
ok(store.includes("unexpected end of stream") && store.includes("for (attempt in 0..1)"),
  "订阅下载网络流中断重试一次");

// 子分类下拉：空资源过滤 + 下拉内搜索
const vm = read(ui + "viewmodel/DiscoverViewModel.kt");
ok(vm.includes("chartPlugins = ordered") &&
  vm.includes("playlistPlugins = ordered") &&
  vm.includes("mvSectionPlugins = ordered"),
  "三段下拉只列有资源插件");
ok(discover.includes("搜索平台") && discover.includes("无匹配平台") &&
  discover.includes("state.playlistPlugins") &&
  discover.includes("state.mvSectionPlugins") &&
  discover.includes("state.chartPlugins"),
  "三处下拉搜索过滤一致");

console.log(`fix105-verify ${n}/${n} passed`);
