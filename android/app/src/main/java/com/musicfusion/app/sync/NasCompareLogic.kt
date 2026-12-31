package com.musicfusion.app.sync

/**
 * fix246 NAS 对比表格纯逻辑：列=歌单/收藏/本地/NAS曲库/
 * 下载任务，行=本机/服务器端/是否一致/原因。
 * 口径如实不造假：本地列本机=扫描实际文件数、服务器=
 * 历史清单记录数（只同步清单不传文件，旧记录未修正时
 * 两边可不一致）；NAS曲库本机=本机镜像、服务器=服务器扫描；
 * 下载任务服务器=已同步下载记录+服务器任务数。
 */
data class NasCompareColumn(
    val label: String,
    val localText: String,
    val serverText: String,
    val consistentText: String,
    val reason: String,
)

object NasCompareLogic {

    /** fix260 本地列不一致的口径原因（两方向同文案）。 */
    const val LOCAL_CALIBER_REASON =
        "本地按扫描实际文件计数，服务器按历史清单记录计数，" +
            "旧记录未修正"

    fun columns(
        playlistLocal: Int,
        favoriteLocal: Int,
        localFileLocal: Int,
        nasMirrorLocal: Int,
        downloadLocal: Int,
        server: ServerSyncCounts?,
    ): List<NasCompareColumn> = listOf(
        syncedColumn(
            label = "歌单", unit = "个", local = playlistLocal,
            serverCount = server?.playlistCount,
            serverMoreReason = { diff ->
                "服务器多 $diff 个，同步拉取"
            },
            localMoreReason = { diff ->
                "本机多 $diff 个，同步上报"
            },
        ),
        syncedColumn(
            label = "收藏", unit = "首", local = favoriteLocal,
            serverCount = server?.favoriteCount,
            serverMoreReason = { diff ->
                "服务器多 $diff 首，同步拉取"
            },
            localMoreReason = { diff ->
                "本机多 $diff 首，同步上报"
            },
        ),
        localColumn(localFileLocal, server),
        nasColumn(nasMirrorLocal, server),
        syncedColumn(
            label = "下载任务", unit = "条", local = downloadLocal,
            serverCount = server?.downloadRecordCount,
            serverMoreReason = { diff ->
                "服务器多 $diff 条，同步拉记录"
            },
            localMoreReason = { diff ->
                "本机多 $diff 条，同步上报"
            },
            serverMissingReason =
                "服务器旧版无此数",
        ),
    )

    private fun syncedColumn(
        label: String,
        unit: String,
        local: Int,
        serverCount: Int?,
        serverMoreReason: (Int) -> String,
        localMoreReason: (Int) -> String,
        serverMissingReason: String =
            "暂未获取，同步后核对",
    ): NasCompareColumn {
        if (serverCount == null || serverCount < 0) {
            return NasCompareColumn(
                label = label,
                localText = "$local $unit",
                serverText = "暂未获取",
                consistentText = "待核对",
                reason = serverMissingReason,
            )
        }
        return when {
            serverCount == local -> NasCompareColumn(
                label, "$local $unit", "$serverCount $unit",
                "一致", "数量相同",
            )
            serverCount > local -> NasCompareColumn(
                label, "$local $unit", "$serverCount $unit",
                "不一致", serverMoreReason(serverCount - local),
            )
            else -> NasCompareColumn(
                label, "$local $unit", "$serverCount $unit",
                "不一致", localMoreReason(local - serverCount),
            )
        }
    }

    private fun localColumn(
        local: Int, server: ServerSyncCounts?,
    ): NasCompareColumn {
        val serverCount = server?.localListCount
        if (serverCount == null || serverCount < 0) {
            return NasCompareColumn(
                label = "本地",
                localText = "$local 首",
                serverText = "暂未获取",
                consistentText = "待核对",
                reason = if (server == null)
                    "暂未获取，同步后核对"
                else
                    "服务器旧版无此数",
            )
        }
        return when {
            serverCount == local -> NasCompareColumn(
                "本地", "$local 首", "$serverCount 首", "一致",
                "清单数量相同（不传文件）",
            )
            // fix260 不一致只写「不一致」，原因只写口径
            // 导致原因，不编「多几首/含他机清单」假原因
            serverCount > local -> NasCompareColumn(
                "本地", "$local 首", "$serverCount 首", "不一致",
                LOCAL_CALIBER_REASON,
            )
            else -> NasCompareColumn(
                "本地", "$local 首", "$serverCount 首", "不一致",
                LOCAL_CALIBER_REASON,
            )
        }
    }

    private fun nasColumn(
        local: Int, server: ServerSyncCounts?,
    ): NasCompareColumn {
        // 新服务端报 nasFileCount（nas_file 来源曲目数），
        // 旧服务端只有 nasTrackCount（全部曲目数）兜底并注明
        val serverCount = server?.nasFileCount
            ?: server?.nasTrackCount
        if (serverCount == null || serverCount < 0) {
            return NasCompareColumn(
                label = "NAS曲库",
                localText = "镜像 $local 首",
                serverText = "暂未获取",
                consistentText = "待核对",
                reason = "暂未获取，同步后核对",
            )
        }
        val legacyNote = if (server?.nasFileCount == null)
            "（旧版口径）" else ""
        return when {
            serverCount == local -> NasCompareColumn(
                "NAS曲库", "镜像 $local 首",
                "扫描 $serverCount 首", "一致",
                "镜像与扫描相同$legacyNote",
            )
            serverCount > local -> NasCompareColumn(
                "NAS曲库", "镜像 $local 首",
                "扫描 $serverCount 首", "不一致",
                "服务器多 ${serverCount - local} 首，同步拉清单$legacyNote",
            )
            else -> NasCompareColumn(
                "NAS曲库", "镜像 $local 首",
                "扫描 $serverCount 首", "不一致",
                "本机镜像多 ${local - serverCount} 首，同步后以扫描为准$legacyNote",
            )
        }
    }
}
