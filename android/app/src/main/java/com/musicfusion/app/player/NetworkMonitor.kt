package com.musicfusion.app.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager

/**
 * 当前网络类型探测（静态代码未编译），映射到 TranscodeTier.NetworkKind：
 * WiFi/以太网直出优先，蜂窝按制式分档（5G/4G/慢速），无网 offline。
 * 一期播放时现查（不注册回调监听），切网后下一首/换源时生效。
 * 需 ACCESS_NETWORK_STATE 权限（Manifest 已声明则免运行时申请）。
 */
class NetworkMonitor(context: Context) {
    private val connectivity =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val telephony =
        context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    fun currentKind(): NetworkKind {
        val network = connectivity.activeNetwork ?: return NetworkKind.OFFLINE
        val caps = connectivity.getNetworkCapabilities(network)
            ?: return NetworkKind.UNKNOWN
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return NetworkKind.OFFLINE
        }
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkKind.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ->
                NetworkKind.ETHERNET
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> cellularKind()
            else -> NetworkKind.UNKNOWN
        }
    }

    @Suppress("DEPRECATION") // dataNetworkType 一期够用，CI 校准权限/替代 API
    private fun cellularKind(): NetworkKind = when (telephony?.dataNetworkType) {
        TelephonyManager.NETWORK_TYPE_NR -> NetworkKind.CELLULAR_5G
        TelephonyManager.NETWORK_TYPE_LTE,
        TelephonyManager.NETWORK_TYPE_IWLAN -> NetworkKind.CELLULAR_4G
        TelephonyManager.NETWORK_TYPE_UNKNOWN, null -> NetworkKind.CELLULAR_4G
        else -> NetworkKind.CELLULAR_SLOW // 3G 及以下
    }
}
