package com.musicfusion.app.settings

import com.musicfusion.app.data.db.AppSettingDao
import com.musicfusion.app.data.db.AppSettingRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * fix80 设备连接设置（原型确认）：车载蓝牙四开关默认全开 +
 * DLNA 投放开关，存 app_settings device.* 键。
 * - carAutoPlay：连上车载蓝牙自动播放；
 * - carAutoPause：断开车载自动暂停（不外放）；
 * - carLyricSync：车载歌词同步到车机屏（经媒体会话元数据）；
 * - duckOnCallNav：来电/导航播报压低音量（音频焦点 duck）；
 * - dlnaCast：允许 DLNA 投放到电视/音箱；
 * - oldCarCompatMode：fix83 老车兼容模式（默认关），开启后
 *   媒体会话只发歌名/歌手短文本、不发专辑与封面，给老车机减负。
 * Android Auto 为规划中（原型置灰），不在此落盘。
 */
data class DeviceConnectionSettings(
    val carAutoPlay: Boolean = true,
    val carAutoPause: Boolean = true,
    val carLyricSync: Boolean = true,
    val duckOnCallNav: Boolean = true,
    val dlnaCast: Boolean = true,
    val oldCarCompatMode: Boolean = false,
)

class DeviceConnectionSettingsStore(
    private val dao: AppSettingDao,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DeviceConnectionSettings())
    val state: StateFlow<DeviceConnectionSettings> = _state.asStateFlow()

    @Volatile private var userChanged = false

    init {
        scope.launch { load() }
    }

    suspend fun load() {
        suspend fun flag(key: String, default: Boolean): Boolean =
            dao.get(key)?.let { it == "1" } ?: default
        val loaded = DeviceConnectionSettings(
            carAutoPlay = flag(KEY_CAR_AUTO_PLAY, true),
            carAutoPause = flag(KEY_CAR_AUTO_PAUSE, true),
            carLyricSync = flag(KEY_CAR_LYRIC_SYNC, true),
            duckOnCallNav = flag(KEY_DUCK, true),
            dlnaCast = flag(KEY_DLNA, true),
            oldCarCompatMode = flag(KEY_OLD_CAR_COMPAT, false),
        )
        if (!userChanged) _state.value = loaded
    }

    fun set(next: DeviceConnectionSettings) {
        userChanged = true
        _state.value = next
        scope.launch {
            runCatching {
                dao.put(AppSettingRow(KEY_CAR_AUTO_PLAY, bit(next.carAutoPlay)))
                dao.put(AppSettingRow(KEY_CAR_AUTO_PAUSE, bit(next.carAutoPause)))
                dao.put(AppSettingRow(KEY_CAR_LYRIC_SYNC, bit(next.carLyricSync)))
                dao.put(AppSettingRow(KEY_DUCK, bit(next.duckOnCallNav)))
                dao.put(AppSettingRow(KEY_DLNA, bit(next.dlnaCast)))
                dao.put(AppSettingRow(KEY_OLD_CAR_COMPAT, bit(next.oldCarCompatMode)))
            }
        }
    }

    private fun bit(value: Boolean): String = if (value) "1" else "0"

    companion object {
        const val KEY_CAR_AUTO_PLAY = "device.car_auto_play"
        const val KEY_CAR_AUTO_PAUSE = "device.car_auto_pause"
        const val KEY_CAR_LYRIC_SYNC = "device.car_lyric_sync"
        const val KEY_DUCK = "device.duck_call_nav"
        const val KEY_DLNA = "device.dlna_cast"
        const val KEY_OLD_CAR_COMPAT = "device.old_car_compat"
    }
}
