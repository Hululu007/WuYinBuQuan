package com.musicfusion.app.sync

/**
 * NAS 服务器三态（fix36，原型定版，替代「独立模式」文案）：
 * - UNCONFIGURED 未配置（灰灯）：从没配过，在线/本地音乐可直接用；
 * - CONNECTED 已连接（绿灯）：配过且服务端可达；
 * - DISCONNECTED 已断开（红灯）：配过但当前连不上。
 * 状态由 SyncManager 维护（启动健康检查/连接/同步结果驱动），
 * 三态均可点跳设置「曲库与存储」配置位置。
 */
enum class NasConnectionState(val label: String) {
    UNCONFIGURED("NAS服务器未配置"),
    CONNECTED("NAS服务器已连接"),
    DISCONNECTED("NAS服务器已断开"),
}
