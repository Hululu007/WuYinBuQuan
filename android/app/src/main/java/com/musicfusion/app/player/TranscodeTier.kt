package com.musicfusion.app.player

/**
 * 客户端转码档位选择（静态代码未编译；语义镜像 protocol/src/transcode-tier.ts，
 * 该 TS 实现有 Node 实跑断言 tools/transcode-tier-verify.mjs，改逻辑须两边同步）。
 * 网络类型由 ConnectivityManager 映射（接线步补）：WIFI/ETHERNET→wifi/ethernet，
 * 蜂窝按 TelephonyManager 网络制式分 5g/4g/slow，无网→offline。
 */
enum class NetworkKind { WIFI, ETHERNET, CELLULAR_5G, CELLULAR_4G, CELLULAR_SLOW, OFFLINE, UNKNOWN }
enum class DataSaverMode { OFF, AUTO, ON }

/**
 * fix201 切歌预缓冲模式（零等待 Z2）：当前曲播放时提前把下一首
 * 音频开头约 1MB 缓进播放缓存，切歌点击只剩出声。
 * OFF 不预缓冲；WIFI 仅 Wi-Fi/有线（默认，蜂窝不耗流量）；
 * ALWAYS 所有网络（用户自愿用流量换秒切）。
 */
enum class PrebufferMode { OFF, WIFI, ALWAYS }
enum class SourceLocation { LOCAL, NAS, ONLINE }

data class TranscodeDecision(
    val transcode: Boolean,
    val format: String, // mp3 | aac | opus，与服务端白名单对齐
    val bitrateKbps: Int, // transcode=false 时为 0
    val reason: String,
)

object TranscodeTier {
    private val LADDER = intArrayOf(320, 256, 192, 128, 96, 64, 32)

    /** 手动码率档位表（kbps 降序），设置页 chips 与校验同源于此。 */
    val LADDER_KBPS: List<Int> = LADDER.toList()

    fun clampBitrate(kbps: Int): Int = kbps.coerceIn(32, 320)

    fun snapToLadder(targetKbps: Int): Int {
        val t = clampBitrate(targetKbps)
        return LADDER.firstOrNull { it <= t } ?: 32
    }

    private fun networkCapKbps(network: NetworkKind): Int = when (network) {
        NetworkKind.WIFI, NetworkKind.ETHERNET -> 320
        NetworkKind.CELLULAR_5G -> 256
        NetworkKind.CELLULAR_4G -> 128
        NetworkKind.CELLULAR_SLOW -> 64
        NetworkKind.OFFLINE -> 0
        NetworkKind.UNKNOWN -> 128
    }

    fun choose(
        network: NetworkKind,
        dataSaver: DataSaverMode,
        source: SourceLocation,
        sourceBitrateKbps: Int?,
        manualBitrateKbps: Int?,
        supportsOpus: Boolean,
    ): TranscodeDecision {
        val format = if (supportsOpus) "opus" else "mp3"
        if (source == SourceLocation.LOCAL) {
            return TranscodeDecision(false, format, 0, "local file plays directly")
        }
        if (network == NetworkKind.OFFLINE) {
            return TranscodeDecision(false, format, 0, "offline: only local sources playable")
        }
        if (manualBitrateKbps != null) {
            val kbps = snapToLadder(manualBitrateKbps)
            if (sourceBitrateKbps != null && kbps >= sourceBitrateKbps) {
                return TranscodeDecision(false, format, 0, "manual tier >= source bitrate")
            }
            return TranscodeDecision(true, format, kbps, "manual override")
        }
        var cap = networkCapKbps(network)
        if (dataSaver == DataSaverMode.ON) cap = minOf(cap, 96)
        else if (dataSaver == DataSaverMode.AUTO && network.name.startsWith("CELLULAR")) {
            cap = minOf(cap, 128)
        }
        if ((network == NetworkKind.WIFI || network == NetworkKind.ETHERNET) &&
            dataSaver == DataSaverMode.OFF
        ) {
            return TranscodeDecision(false, format, 0, "unmetered network, direct stream")
        }
        val kbps = snapToLadder(cap)
        if (sourceBitrateKbps != null && kbps >= sourceBitrateKbps) {
            return TranscodeDecision(false, format, 0, "source already at/below cap")
        }
        return TranscodeDecision(true, format, kbps, "network cap ${cap}kbps")
    }
}
