package com.musicfusion.app.sync

/**
 * NAS 服务器三态（fix36，原型定版，替代「独立模式」文案）：
 * - UNCONFIGURED 未配置（灰灯）：从没配过，在线/本地音乐可直接用；
 * - CONNECTED 已连接（绿灯）：配过且服务端可达；
 * - DISCONNECTED 已断开（红灯）：配过但当前连不上。
 * 状态由 SyncManager 维护（启动健康检查/连接/同步结果驱动），
 * 三态均可点跳设置「曲库与存储」配置位置。
 */
/**
 * fix250 小修 自动重连退避（秒）：升级重启/闲置服务器唤醒
 * 常超单次 5 秒健康检查，旧口径一次失败即定「已断开」
 * 且永不重试（顶部红灯，手动同步才恢复）。退避重试约
 * 9 分钟封顶，连接成功/断开配置即停。
 */
fun nasReconnectDelaySeconds(attempt: Int): Long =
    when {
        attempt <= 0 -> 5L
        attempt == 1 -> 10L
        attempt == 2 -> 20L
        else -> 30L
    }

const val NAS_RECONNECT_MAX_ATTEMPTS = 20

enum class NasConnectionState(val label: String) {
    UNCONFIGURED("NAS服务器未配置"),
    CONNECTED("NAS服务器已连接"),
    DISCONNECTED("NAS服务器已断开"),
}
