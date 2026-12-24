package com.musicfusion.app.player

import android.bluetooth.BluetoothManager
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper

/**
 * fix86 车载音频路由纯逻辑（无平台依赖，JVM 单测覆盖）：
 * 车载类别判定 + 连接自动播放 / 断开自动暂停 / 音频焦点
 * 管理三组开关的动作决策。平台侧监听在 [CarAudioRouteMonitor]，
 * 播放动作在 PlaybackQueue，本对象只回答「该不该动作」。
 */
object CarAudioLogic {
    /**
     * BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO：车载音响
     * 类别。写字面量避免纯逻辑依赖 Android 桩类，数值与
     * 平台常量一致（改动须与 BluetoothClass 核对）。
     */
    const val CLASS_CAR_AUDIO = 0x0420

    /** BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE：车载免提类别。 */
    const val CLASS_HANDSFREE = 0x0408

    /**
     * 是否可识别为车载蓝牙设备。只认车载音响 / 车载免提两类；
     * 普通耳机（WEARABLE_HEADSET 0x0404 / HEADPHONES 0x0418）、
     * 音箱（LOUDSPEAKER 0x0414）、类别未知一律不算车载，
     * 不触发自动播放/暂停，手动播放走系统 A2DP 路由不受影响。
     */
    fun isCarBluetoothClass(deviceClass: Int): Boolean =
        deviceClass == CLASS_CAR_AUDIO || deviceClass == CLASS_HANDSFREE

    /**
     * 车载连上是否自动接着播（carAutoPlay）：开关开、队列有
     * 当前曲且已有媒体项、未播完、当前没在播（含缓冲）、不
     * 在切歌取链中（取链完成自会起播）才动作。无队列/已播完
     * 不凭空起播。
     */
    fun shouldAutoPlayOnCarConnected(
        enabled: Boolean,
        hasCurrentMedia: Boolean,
        ended: Boolean,
        alreadyPlayWhenReady: Boolean,
        switchingTrack: Boolean,
    ): Boolean = enabled && hasCurrentMedia && !ended &&
        !alreadyPlayWhenReady && !switchingTrack

    /**
     * 车载断开是否自动暂停（carAutoPause）：开关开且正在播放/
     * 缓冲（playWhenReady 且有媒体项、未播完）才暂停，避免
     * 切回手机扬声器外放；本来就暂停时不干预、不记自动暂停。
     */
    fun shouldAutoPauseOnCarDisconnected(
        enabled: Boolean,
        playWhenReady: Boolean,
        hasCurrentMedia: Boolean,
        ended: Boolean,
    ): Boolean = enabled && playWhenReady && hasCurrentMedia && !ended

    /**
     * 普通媒体播放是否交给 ExoPlayer 做音频焦点管理
     * （duckOnCallNav：导航短暂焦点压低、来电焦点丢失暂停/
     * 恢复）。蓝牙电话音乐 SCO 路由持有期间由路由器管理
     * 通话用途焦点，播放器侧不重复管理，避免双焦点打架。
     */
    fun shouldHandleAudioFocus(
        duckEnabled: Boolean,
        phoneMusicRouteHeld: Boolean,
    ): Boolean = duckEnabled && !phoneMusicRouteHeld
}

/**
 * fix86 车载蓝牙音频设备监听：AudioDeviceCallback 监听 A2DP /
 * SCO 音频设备增删，按已配对 BluetoothDevice 的 bluetoothClass
 * 判定是否车载（[CarAudioLogic.isCarBluetoothClass]），只对
 * 可识别为车载的设备回调连接/断开。普通蓝牙耳机/音箱、类别
 * 未知、蓝牙权限不足（API 31+ 未授 BLUETOOTH_CONNECT 读不到
 * 已配对设备）一律不触发、安全降级，不假装已识别。
 *
 * 同一车载设备的 A2DP 与 SCO 两个音频设备合并计数：首个
 * 出现算连上、全部消失才算断开，通话结束 SCO 单独消失而
 * A2DP 还在时不误报断开。启动时已连着的车载只登记不回调，
 * 避免 App 冷启动就自动起播。
 */
class CarAudioRouteMonitor(
    context: Context,
    private val onCarConnected: () -> Unit,
    private val onCarDisconnected: () -> Unit,
) {
    private val appContext: Context = context.applicationContext

    /** 已识别车载设备键 → 当前在场的音频设备类型集（A2DP/SCO）。 */
    private val carDeviceTypes = mutableMapOf<String, MutableSet<Int>>()
    private var callback: AudioDeviceCallback? = null

    fun start() {
        if (callback != null) return
        val audio = audioManager() ?: return
        // 启动时已连着的车载只登记不回调（冷启动不自动起播）
        runCatching {
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .forEach { device -> carKeyOf(device)?.let { key ->
                    carDeviceTypes.getOrPut(key) { mutableSetOf() }
                        .add(device.type)
                } }
        }
        val deviceCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(
                addedDevices: Array<out AudioDeviceInfo>,
            ) {
                var connected = false
                addedDevices.forEach { device ->
                    val key = carKeyOf(device) ?: return@forEach
                    val types = carDeviceTypes.getOrPut(key) {
                        mutableSetOf()
                    }
                    if (types.isEmpty()) connected = true
                    types.add(device.type)
                }
                if (connected) onCarConnected()
            }

            override fun onAudioDevicesRemoved(
                removedDevices: Array<out AudioDeviceInfo>,
            ) {
                var disconnected = false
                removedDevices.forEach { device ->
                    if (!isBluetoothAudioType(device.type)) {
                        return@forEach
                    }
                    // 断开时已配对信息可能已读不到，按登记键匹配：
                    // 先用地址/名称算键，算不出再按类型从登记表找
                    val key = deviceKey(device)
                    val types = key?.let { carDeviceTypes[it] }
                        ?: return@forEach
                    types.remove(device.type)
                    if (types.isEmpty()) {
                        carDeviceTypes.remove(key)
                        disconnected = true
                    }
                }
                if (disconnected) onCarDisconnected()
            }
        }
        callback = deviceCallback
        runCatching {
            audio.registerAudioDeviceCallback(
                deviceCallback, Handler(Looper.getMainLooper()))
        }.onFailure { callback = null }
    }

    fun stop() {
        val deviceCallback = callback ?: return
        callback = null
        carDeviceTypes.clear()
        runCatching {
            audioManager()?.unregisterAudioDeviceCallback(deviceCallback)
        }
    }

    private fun isBluetoothAudioType(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO

    /**
     * 音频设备 → 登记键（蓝牙地址优先，API 28+；旧版用产品名）。
     * 非蓝牙音频设备返回 null。
     */
    private fun deviceKey(device: AudioDeviceInfo): String? {
        if (!isBluetoothAudioType(device.type)) return null
        if (Build.VERSION.SDK_INT >= 28) {
            runCatching { device.address }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { return "addr:$it" }
        }
        val name = runCatching { device.productName?.toString() }
            .getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return "name:$name"
    }

    /**
     * 音频设备确认为车载时返回登记键，否则 null：已配对设备
     * 按地址（API 28+）或名称匹配，bluetoothClass 判车载。
     * 权限不足/读不到已配对列表时返回 null（不触发、不崩溃）。
     */
    private fun carKeyOf(device: AudioDeviceInfo): String? {
        val key = deviceKey(device) ?: return null
        val address = if (Build.VERSION.SDK_INT >= 28) {
            runCatching { device.address }.getOrNull()
        } else {
            null
        }
        val productName = runCatching { device.productName?.toString() }
            .getOrNull()
        val bonded = runCatching {
            val manager = appContext
                .getSystemService(Context.BLUETOOTH_SERVICE)
                as? BluetoothManager
            manager?.adapter?.bondedDevices.orEmpty()
        }.getOrDefault(emptySet())
        val matched = bonded.firstOrNull { bondedDevice ->
            when {
                !address.isNullOrBlank() ->
                    runCatching { bondedDevice.address }.getOrNull() ==
                        address
                !productName.isNullOrBlank() ->
                    runCatching { bondedDevice.name }.getOrNull() ==
                        productName
                else -> false
            }
        } ?: return null
        val deviceClass = runCatching {
            matched.bluetoothClass?.deviceClass
        }.getOrNull() ?: return null
        return if (CarAudioLogic.isCarBluetoothClass(deviceClass)) {
            key
        } else {
            null
        }
    }

    private fun audioManager(): AudioManager? =
        appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
}
