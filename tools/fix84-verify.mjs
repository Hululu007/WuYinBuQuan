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
const router = read(
  "android/app/src/main/java/com/musicfusion/app/player/BluetoothPhoneMusicRouter.kt");
const queue = read(
  "android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const container = read("android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const manifest = read("android/app/src/main/AndroidManifest.xml");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(/\?: "0\.\d+\.\d+"/.test(gradle),
  "version present (exact batch in latest fix verify)");

// 设置落盘：电话音乐默认关、提示默认开
ok(store.includes("bluetoothPhoneMusic: Boolean = false") &&
  store.includes('"device.bluetooth_phone_music"'),
  "phone music persisted default off");
ok(store.includes("promptHfpOnlyCar: Boolean = true") &&
  store.includes('"device.prompt_hfp_only_car"'),
  "hfp-only prompt persisted default on");

// UI 口径（原型）：开关/门控/提示/测试音/单声道与通话音量明示
for (const text of ["蓝牙电话音乐", "连上仅通话车载时提示开启",
  "检测到仅通话车载已连接", "开启蓝牙电话音乐",
  "播放通话通道测试音", "单声道", "音量走通话音量",
  "来电自动暂停让行", "已有媒体音频通道（A2DP），无需通话通道放歌",
  "仅通话车载连上后可开启"])
  ok(section.includes(text), `phone music ui ${text}`);
ok(section.includes("val hfpOnlyConnected") &&
  section.includes("enabled = settings.bluetoothPhoneMusic || hfpOnlyConnected"),
  "switch gated to hfp-only, always closable");
ok(section.includes("settings.promptHfpOnlyCar") &&
  section.includes("settings.copy(bluetoothPhoneMusic = true)"),
  "prompt one-tap enable");
ok(section.includes("AudioManager.STREAM_VOICE_CALL") &&
  section.includes("BluetoothPhoneMusicRouter.acquire(context)") &&
  section.includes("BluetoothPhoneMusicRouter.release(context)"),
  "test tone borrows sco route on voice-call stream");
// switchRow enabled 必须在 onChange 之前（尾随 lambda 兼容）
ok(section.indexOf("enabled: Boolean = true") <
  section.indexOf("onChange: (Boolean) -> Unit"),
  "switchRow enabled before onChange");

// 路由器：标准 API、A2DP 拦截、无 SCO 拒绝、引用计数、焦点让行
ok(router.includes("object BluetoothPhoneMusicRouter"),
  "router singleton");
ok(router.includes("AudioManager.MODE_IN_COMMUNICATION") &&
  router.includes("setCommunicationDevice") &&
  router.includes("clearCommunicationDevice") &&
  router.includes("TYPE_BLUETOOTH_SCO"),
  "api31 communication device sco");
ok(router.includes("startBluetoothSco") &&
  router.includes("stopBluetoothSco") &&
  router.includes("isBluetoothScoOn"),
  "legacy sco fallback");
ok(router.includes("if (hasA2dpOutput(context)) return false") &&
  router.includes("if (!hasScoDevice(context)) return false"),
  "a2dp intercept and no-sco refuse");
ok(router.includes("refCount++") && router.includes("refCount--") &&
  router.includes("if (refCount > 0) return"),
  "refcounted acquire/release");
ok(router.includes("AUDIOFOCUS_LOSS_TRANSIENT") &&
  router.includes("onYieldForCall") &&
  router.includes("onResumeAfterCall") &&
  router.includes("USAGE_VOICE_COMMUNICATION"),
  "call focus yield and resume");
ok(router.includes("ACTION_SCO_AUDIO_STATE_UPDATED") &&
  router.includes("SCO_AUDIO_STATE_CONNECTED") &&
  router.includes("val wasConnected = scoConnected"),
  "sco state broadcast, disconnect yield only after connected");
ok(manifest.includes("MODIFY_AUDIO_SETTINGS"),
  "manifest modify audio settings declared");

// 播放队列接线：通话属性、即时生效、切歌/让行保持、播完归还
ok(queue.includes("private val bluetoothPhoneMusic: () -> Boolean"),
  "queue reads setting lambda");
ok(queue.includes("C.USAGE_VOICE_COMMUNICATION") &&
  queue.includes("C.AUDIO_CONTENT_TYPE_SPEECH") &&
  queue.includes("C.USAGE_MEDIA"),
  "voice vs media audio attributes");
ok(queue.includes("BluetoothPhoneMusicRouter.acquire(appContext)") &&
  queue.includes("BluetoothPhoneMusicRouter.release(appContext)") &&
  queue.includes("fun applyBluetoothPhoneMusicSetting()"),
  "queue holds/releases route, setting applies live");
ok(queue.includes("phoneMusicYielded") && queue.includes("switchingTrack") &&
  queue.includes("onPlayWhenReadyChanged"),
  "yield/switch keep route, notification pause aligns");
ok(container.includes(
  "deviceConnectionSettingsStore.state.value.bluetoothPhoneMusic") &&
  container.includes("playbackQueue.applyBluetoothPhoneMusicSetting()"),
  "container wires setting into queue live");

// 门控逻辑镜像抽测
function canEnable(hfpConnected, a2dpConnected, alreadyOn) {
  return alreadyOn || (hfpConnected && !a2dpConnected);
}
ok(canEnable(true, false, false) === true, "logic hfp-only can enable");
ok(canEnable(true, true, false) === false, "logic a2dp blocks enable");
ok(canEnable(false, false, false) === false, "logic no car cannot enable");
ok(canEnable(false, true, true) === true, "logic already on can close");

console.log(`fix84 verify ${n} checks ok`);
