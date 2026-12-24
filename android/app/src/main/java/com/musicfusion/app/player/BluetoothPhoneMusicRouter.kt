package com.musicfusion.app.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * fix84 蓝牙电话音乐路由器（自研实现，不用 QPlay 私有协议）：
 * 只有通话通道（HFP）、没有媒体音频（A2DP）的老车（如实测
 * SGM 车机），歌曲默认走媒体音频通道所以连上也不出声；本路由
 * 把音频切到通话通道（SCO）放歌，与 QQ音乐「蓝牙电话音乐」
 * 同原理：单声道、音质像打电话、音量走通话音量。
 *
 * 做法（标准安卓公开 API，需 MODIFY_AUDIO_SETTINGS，清单已声明）：
 * - AudioManager.mode 切 MODE_IN_COMMUNICATION；
 * - API 31+ 用 setCommunicationDevice 选 TYPE_BLUETOOTH_SCO
 *   设备，旧版用 startBluetoothSco + isBluetoothScoOn；
 * - 播放器侧须同时切 USAGE_VOICE_COMMUNICATION 音频属性
 *   （PlaybackQueue 负责），否则媒体流仍不进 SCO；
 * - 申请通话用途音频焦点，来电抢焦点时经 [onYieldForCall]
 *   暂停让行、焦点回来经 [onResumeAfterCall] 恢复；
 * - SCO 已连通后又断开（车载断开）同样暂停，避免突然外放。
 *
 * 拦截规则：已有 A2DP 媒体音频输出时拒绝启用（有媒体通道就
 * 不该降级通话通道）；没有 SCO 设备（仅通话车载未连接）也
 * 拒绝，避免通话属性把声音送进听筒。引用计数：播放队列播放
 * 中持有一份，设置页测试音临时借一份，互不误关。
 */
object BluetoothPhoneMusicRouter {
    private var refCount = 0
    private var active = false
    private var previousMode = AudioManager.MODE_NORMAL
    private var receiver: BroadcastReceiver? = null
    private var focusRequest: AudioFocusRequest? = null
    private var yieldedForCall = false

    /** SCO 是否已真正连通（广播实测，不假装）。 */
    @Volatile
    var scoConnected: Boolean = false
        private set

    /**
     * 来电/SCO 断开让行回调：返回 true 表示确实暂停了正在播放
     * 的歌曲，焦点回来时才自动恢复。由 PlaybackQueue 注册，
     * 直接 player.pause() 不释放路由（通话中路由保持，挂断后
     * 焦点回来即可续播）。
     */
    var onYieldForCall: (() -> Boolean)? = null

    /** 音频焦点回来且此前因来电暂停时恢复播放。 */
    var onResumeAfterCall: (() -> Unit)? = null

    val isActive: Boolean get() = active

    /** 是否已有 A2DP 媒体音频输出（有则拦截通话通道放歌）。 */
    fun hasA2dpOutput(context: Context): Boolean = runCatching {
        val audio = audioManager(context) ?: return false
        audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
    }.getOrDefault(false)

    /** 是否有可用的 SCO 通话设备（仅通话车载已连接）。 */
    @Suppress("DEPRECATION")
    fun hasScoDevice(context: Context): Boolean = runCatching {
        val audio = audioManager(context) ?: return false
        if (Build.VERSION.SDK_INT >= 31) {
            audio.availableCommunicationDevices
                .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        } else {
            audio.isBluetoothScoAvailableOffCall &&
                audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
        }
    }.getOrDefault(false)

    /**
     * 启用通话通道路由（引用计数 +1）。
     * 返回 false 表示被拦截：已有 A2DP 媒体音频、或无 SCO
     * 设备、或系统拒绝；调用方应保持媒体音频属性正常播放。
     */
    fun acquire(context: Context): Boolean {
        if (active) {
            refCount++
            return true
        }
        if (hasA2dpOutput(context)) return false
        if (!hasScoDevice(context)) return false
        val audio = audioManager(context) ?: return false
        return runCatching {
            previousMode = audio.mode
            registerScoReceiver(context)
            requestCallFocus(audio)
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            val routed = if (Build.VERSION.SDK_INT >= 31) {
                val sco = audio.availableCommunicationDevices
                    .firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
                    }
                if (sco != null) {
                    audio.setCommunicationDevice(sco)
                } else {
                    startLegacySco(audio)
                }
            } else {
                startLegacySco(audio)
            }
            if (!routed) {
                // 路由没切成：回滚模式/焦点/广播，不留半开状态
                teardown(context, audio)
                return false
            }
            active = true
            refCount = 1
            true
        }.getOrDefault(false)
    }

    /** 释放一份引用；归零时真正关闭 SCO 并恢复原音频模式。 */
    fun release(context: Context) {
        if (!active) return
        refCount--
        if (refCount > 0) return
        val audio = audioManager(context)
        if (audio != null) {
            runCatching { teardown(context, audio) }
        } else {
            unregisterScoReceiver(context)
        }
        active = false
        refCount = 0
        scoConnected = false
        yieldedForCall = false
    }

    @Suppress("DEPRECATION")
    private fun teardown(context: Context, audio: AudioManager) {
        if (Build.VERSION.SDK_INT >= 31) {
            runCatching { audio.clearCommunicationDevice() }
        }
        runCatching {
            audio.isBluetoothScoOn = false
            audio.stopBluetoothSco()
        }
        focusRequest?.let { request ->
            runCatching { audio.abandonAudioFocusRequest(request) }
        }
        focusRequest = null
        audio.mode = if (previousMode == AudioManager.MODE_IN_COMMUNICATION) {
            AudioManager.MODE_NORMAL
        } else {
            previousMode
        }
        unregisterScoReceiver(context)
    }

    @Suppress("DEPRECATION")
    private fun startLegacySco(audio: AudioManager): Boolean {
        return runCatching {
            audio.startBluetoothSco()
            audio.isBluetoothScoOn = true
            true
        }.getOrDefault(false)
    }

    private fun requestCallFocus(audio: AudioManager) {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener { change ->
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                        // 来电/导航抢焦点：暂停让行，不与通话抢 SCO
                        if (!yieldedForCall) {
                            yieldedForCall =
                                onYieldForCall?.invoke() == true
                        }
                    }
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        if (yieldedForCall) {
                            yieldedForCall = false
                            onResumeAfterCall?.invoke()
                        }
                    }
                }
            }
            .build()
        focusRequest = request
        runCatching { audio.requestAudioFocus(request) }
    }

    private fun registerScoReceiver(context: Context) {
        if (receiver != null) return
        val appContext = context.applicationContext
        val scoReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action !=
                    AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED
                ) return
                val state = intent.getIntExtra(
                    AudioManager.EXTRA_SCO_AUDIO_STATE,
                    AudioManager.SCO_AUDIO_STATE_ERROR,
                )
                when (state) {
                    AudioManager.SCO_AUDIO_STATE_CONNECTED ->
                        scoConnected = true
                    AudioManager.SCO_AUDIO_STATE_DISCONNECTED -> {
                        // 只在曾连通后断开才暂停：启动初期可能先报
                        // 未连通，误判会把刚起播的歌立刻暂停。
                        val wasConnected = scoConnected
                        scoConnected = false
                        if (wasConnected && active && !yieldedForCall) {
                            yieldedForCall =
                                onYieldForCall?.invoke() == true
                        }
                    }
                }
            }
        }
        receiver = scoReceiver
        runCatching {
            appContext.registerReceiver(
                scoReceiver,
                IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED),
            )
        }
    }

    private fun unregisterScoReceiver(context: Context) {
        val scoReceiver = receiver ?: return
        receiver = null
        runCatching {
            context.applicationContext.unregisterReceiver(scoReceiver)
        }
    }

    private fun audioManager(context: Context): AudioManager? =
        context.applicationContext
            .getSystemService(Context.AUDIO_SERVICE) as? AudioManager
}
