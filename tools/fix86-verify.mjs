import assert from "node:assert";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
const r = join(dirname(fileURLToPath(import.meta.url)), "..");
const read = (p) => readFileSync(join(r, p), "utf8");
const gradle = read("android/app/build.gradle.kts");
const queue = read(
  "android/app/src/main/java/com/musicfusion/app/player/PlaybackQueue.kt");
const monitor = read(
  "android/app/src/main/java/com/musicfusion/app/player/CarAudioRouteMonitor.kt");
const router = read(
  "android/app/src/main/java/com/musicfusion/app/player/BluetoothPhoneMusicRouter.kt");
const container = read(
  "android/app/src/main/java/com/musicfusion/app/AppContainer.kt");
const test = read(
  "android/app/src/test/java/com/musicfusion/app/player/CarAudioLogicTest.kt");
let n = 0;
const ok = (c, m) => { assert(c, m); n++; console.log("ok -", m); };

ok(gradle.includes('?: "0.4.18"') && gradle.includes("?: 418000"),
  "version 0.4.18/418000 (fix89 bump)");

// 车载判定：只认 CAR_AUDIO/HANDSFREE，耳机/音箱/未知不触发
ok(monitor.includes("const val CLASS_CAR_AUDIO = 0x0420") &&
  monitor.includes("const val CLASS_HANDSFREE = 0x0408") &&
  monitor.includes("deviceClass == CLASS_CAR_AUDIO || deviceClass == CLASS_HANDSFREE"),
  "car class only car-audio/handsfree");
ok(monitor.includes("TYPE_BLUETOOTH_A2DP") &&
  monitor.includes("TYPE_BLUETOOTH_SCO") &&
  monitor.includes("registerAudioDeviceCallback") &&
  monitor.includes("bondedDevices") &&
  monitor.includes("bluetoothClass?.deviceClass"),
  "monitor watches a2dp/sco and checks bonded bluetoothClass");
ok(monitor.includes("getOrDefault(emptySet())") &&
  monitor.includes("启动时已连着的车载只登记不回调"),
  "permission degrade + no cold-start autoplay");
ok(monitor.includes("全部消失才算断开"),
  "a2dp+sco merged, sco-only drop is not disconnect");

// 连接自动播放 / 断开自动暂停决策与接线
ok(queue.includes("shouldAutoPlayOnCarConnected") &&
  queue.includes("enabled = carAutoPlay()") &&
  queue.includes("switchingTrack = switchingTrack"),
  "car connected autoplay decision wired");
ok(queue.includes("shouldAutoPauseOnCarDisconnected") &&
  queue.includes("enabled = carAutoPause()") &&
  queue.includes("autoPausedByCarDisconnect = true"),
  "car disconnected autopause wired + recorded");
ok(queue.includes("carAudioMonitor.start()") &&
  queue.includes("carAudioMonitor.stop()"),
  "monitor lifecycle follows queue");

// 来电/导航压低：媒体属性焦点管理，通话路由不双管
ok(queue.includes(".setAudioAttributes(MEDIA_ATTRIBUTES, duckOnCallNav())"),
  "builder media focus handling from duck switch");
ok(queue.includes("shouldHandleAudioFocus") &&
  queue.includes("if (phoneMusicRouteHeld) return"),
  "duck alignment skips phone-music route");
ok(!queue.includes("setAudioAttributes(MEDIA_ATTRIBUTES, false)"),
  "no hardcoded focus-off media attributes left");
ok(router.includes("onYieldForCall") &&
  router.includes("USAGE_VOICE_COMMUNICATION"),
  "fix84 sco router yield untouched");

// AppContainer 三开关现读 + collect 对齐
for (const key of ["carAutoPlay", "carAutoPause", "duckOnCallNav"])
  ok(container.includes(`deviceConnectionSettingsStore.state.value.${key}`),
    `container wires ${key}`);
ok(container.includes("playbackQueue.applyDeviceConnectionSettings()") &&
  queue.includes("fun applyDeviceConnectionSettings()"),
  "settings collect aligns route + duck");

// carLyricSync 本批不接线、不宣称生效；DLNA 不动
ok(queue.includes("carLyricSync\n     * 本批未接线") ||
  queue.includes("carLyricSync") && queue.includes("本批未接线"),
  "carLyricSync explicitly not wired this batch");

// 纯逻辑单测覆盖
for (const t of ["onlyCarClassesAreCar",
  "autoPlayOnlyWithCurrentUnfinishedPausedTrack",
  "autoPauseOnlyWhilePlayingOrBuffering",
  "duckFocusManagedOnlyForMediaRoute"])
  ok(test.includes(t), `unit test ${t}`);

console.log(`fix86-verify: ${n} checks passed`);
