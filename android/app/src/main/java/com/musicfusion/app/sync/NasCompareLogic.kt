package com.musicfusion.app.sync

/**
 * fix246 NAS 对比表格纯逻辑：列=歌单/收藏/本地/NAS曲库/
 * 下载任务，行=本机/服务器端/是否一致/原因。
 * 口径如实不造假：本地列本机=本机文件数、服务器=已同步
 * 本地清单数（只同步清单不传文件，含其他设备清单时服务器
 * 可多于本机）；NAS曲库本机=本机镜像、服务器=服务器扫描；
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
                "服务器多 $diff 个歌单，是服务器有本机未同步" +
                    "的歌单，点「立即同步全部」拉取"
            },
            localMoreReason = { diff ->
                "本机多 $diff 个歌单尚未同步到服务器，" +
                    "点「立即同步全部」上报合并"
            },
        ),
        syncedColumn(
            label = "收藏", unit = "首", local = favoriteLocal,
            serverCount = server?.favoriteCount,
            serverMoreReason = { diff ->
                "服务器多 $diff 首收藏，是服务器有本机未同步" +
                    "的收藏，点「立即同步全部」拉取"
            },
            localMoreReason = { diff ->
                "本机多 $diff 首收藏尚未同步到服务器，" +
                    "点「立即同步全部」上报合并"
            },
        ),
        localColumn(localFileLocal, server),
        nasColumn(nasMirrorLocal, server),
        syncedColumn(
            label = "下载任务", unit = "条", local = downloadLocal,
            serverCount = server?.downloadRecordCount,
            serverMoreReason = { diff ->
                "服务器多 $diff 条下载记录本机未同步，" +
                    "点「立即同步全部」拉记录（不下载文件）"
            },
            localMoreReason = { diff ->
                "本机多 $diff 条下载记录尚未上报服务器，" +
                    "点「立即同步全部」同步记录（不传文件）"
            },
            serverMissingReason =
                "服务器旧版未提供下载记录数，更新服务器后核对",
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
            "服务器计数暂未获取，点「立即同步全部」后核对",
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
                "一致", "本机与服务器数量相同",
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
                    "服务器计数暂未获取，点「立即同步全部」后核对"
                else
                    "服务器旧版未提供本地清单数，更新服务器后核对",
            )
        }
        return when {
            serverCount == local -> NasCompareColumn(
                "本地", "$local 首", "$serverCount 首", "一致",
                "本机文件与服务器已同步本地清单数量相同" +
                    "（只同步清单，不传文件）",
            )
            serverCount > local -> NasCompareColumn(
                "本地", "$local 首", "$serverCount 首", "口径不同",
                "服务器清单比本机文件多 ${serverCount - local} 首：" +
                    "清单含其他设备同步的本地歌名（只清单不传" +
                    "文件），本机没有这些文件属正常",
            )
            else -> NasCompareColumn(
                "本地", "$local 首", "$serverCount 首", "不一致",
                "本机有 ${local - serverCount} 首本地歌曲清单" +
                    "未同步，点「立即同步全部」上报清单" +
                    "（不传文件）",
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
                reason = "服务器计数暂未获取，" +
                    "点「立即同步全部」后核对",
            )
        }
        val legacyNote = if (server?.nasFileCount == null)
            "（服务器旧版口径为全部曲目数）" else ""
        return when {
            serverCount == local -> NasCompareColumn(
                "NAS曲库", "镜像 $local 首",
                "扫描 $serverCount 首", "一致",
                "本机镜像与服务器扫描数量相同$legacyNote",
            )
            serverCount > local -> NasCompareColumn(
                "NAS曲库", "镜像 $local 首",
                "扫描 $serverCount 首", "不一致",
                "服务器扫描比本机镜像多 ${serverCount - local} 首，" +
                    "点「立即同步全部」拉曲库清单" +
                    "（不下载歌曲文件）$legacyNote",
            )
            else -> NasCompareColumn(
                "NAS曲库", "镜像 $local 首",
                "扫描 $serverCount 首", "不一致",
                "本机镜像比服务器扫描多 ${local - serverCount} 首：" +
                    "口径为本机镜像 vs 服务器扫描，文件可能" +
                    "已删或服务器未扫到，同步后以服务器" +
                    "扫描为准核对$legacyNote",
            )
        }
    }
}
