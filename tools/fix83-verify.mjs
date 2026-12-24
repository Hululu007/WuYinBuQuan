import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const section = read(
  "android/app/src/main/java/com/musicfusion/app/ui/DeviceConnectionSection.kt");
const store = read(
  "android/app/src/main/java/com/musicfusion/app/settings/DeviceConnectionSettingsStore.kt");
const queue = read(
  "android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(/\?: "0\.\d+\.\d+"/.test(gradle),
  "version present (exact batch in latest fix verify)");

// 老车一节与三通道文案（原型口径）
for (const text of ["老式车载音响兼容", "检测三通道", "不走 QPlay 私有协议",
  "媒体音频 A2DP", "按键 AVRCP", "通话 HFP",
  "只有通话通道", "蓝牙接收器 + AUX", "FM 发射器",
  "老车兼容模式", "上车四步兼容测试",
  "第一步 配对", "第二步 听到歌", "第三步 按键切歌", "第四步 显示歌名",
  "播放测试音", "重新测试", "测试结论：完全兼容"])
  ok(section.includes(text), `old car ui ${text}`);

// 三通道判定实现：profile 代理实测 + 服务 UUID
ok(section.includes("BluetoothProfile.A2DP") &&
  section.includes("BluetoothProfile.HEADSET") &&
  section.includes("getProfileProxy") &&
  section.includes("closeProfileProxy"),
  "a2dp/hfp profile proxies with cleanup");
ok(section.includes("is BluetoothA2dp") &&
  section.includes("is BluetoothHeadset") &&
  section.includes("connectedDevices"),
  "connected devices from proxies");
for (const uuid of ["110B", "110C", "110E", "111E", "1108"])
  ok(section.includes(`has("${uuid}")`), `service uuid ${uuid}`);
ok(section.includes("DisposableEffect(btGranted)"),
  "proxies bound to permission/lifecycle");
ok(section.includes("ToneGenerator.TONE_PROP_BEEP") &&
  section.includes("AudioManager.STREAM_MUSIC"),
  "test tone on music stream");
ok(section.includes("testAnswers.all { it != null }"),
  "conclusion only after four answers");

// 兼容模式落盘 + 元数据减负接线
ok(store.includes("oldCarCompatMode: Boolean = false") &&
  store.includes('"device.old_car_compat"'),
  "compat mode persisted default off");
ok(queue.includes("private val oldCarCompatMode: () -> Boolean") &&
  queue.includes("track.title.take(32)") &&
  queue.includes("val oldCar = oldCarCompatMode()"),
  "queue metadata slimming");
const slimAt = queue.indexOf("val oldCar = oldCarCompatMode()");
const artworkAt = queue.indexOf("setArtworkUri", slimAt);
ok(slimAt > 0 && artworkAt > slimAt &&
  queue.slice(slimAt, artworkAt).includes("if (oldCar)"),
  "artwork only in non-compat branch");
ok(container.includes("deviceConnectionSettingsStore.state.value.oldCarCompatMode"),
  "container wires compat mode into queue");

// 结论逻辑镜像抽测
function conclusion(a) {
  if (a[0] === false) return "pair-fail";
  if (a[1] === false) return "no-audio";
  if (a[2] && a[3]) return "full";
  if (!a[3]) return "title-issue";
  return "key-issue";
}
ok(conclusion([true, true, true, true]) === "full", "logic full");
ok(conclusion([false, false, false, false]) === "pair-fail", "logic pair");
ok(conclusion([true, false, true, true]) === "no-audio", "logic no audio");
ok(conclusion([true, true, false, false]) === "title-issue", "logic title");
ok(conclusion([true, true, false, true]) === "key-issue", "logic key");

console.log(`fix83 verify ${n} checks ok`);
