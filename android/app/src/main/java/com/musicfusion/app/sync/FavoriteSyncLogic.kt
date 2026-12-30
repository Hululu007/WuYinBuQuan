package com.musicfusion.app.sync

/**
 * fix253 收藏墓碑纯逻辑：known=上次同步后本机应有的
 * 收藏 recordingId 快照；本次缺失即本机已取消收藏，
 * 记墓碑（id→删除时刻）上行 deleted 信封，服务器
 * LWW 应用后不再下行复活。首次无快照不误判删除，
 * 服务器多出的收藏先拉回本机一致。
 */
object FavoriteSyncLogic {
    /** 差集判删除并合并既有墓碑；重新收藏的清墓碑。 */
    fun updatedTombstones(
        known: Set<String>,
        present: Set<String>,
        existing: Map<String, String>,
        nowIso: String,
    ): Map<String, String> {
        val out = existing.toMutableMap()
        (known - present).forEach { id ->
            if (id !in out) out[id] = nowIso
        }
        present.forEach { out.remove(it) }
        // 封顶保留最近 500 条（按删除时刻序），防无限膨胀
        return out.entries.sortedBy { it.value }
            .takeLast(500).associate { it.key to it.value }
    }

    /**
     * 下行存活收藏是否应落本地（fix253 小修 时间比较）：
     * 无墓碑照常落；有墓碑时只有远端更新时刻严格新于
     * 删除时刻才算删除之后重新收藏、允许复活，旧于或
     * 等于墓碑的是删除前的残留信封，不复活。
     */
    fun shouldApplyRemote(
        recordingId: String,
        tombstones: Map<String, String>,
        remoteUpdatedAt: String,
    ): Boolean {
        val deletedAt = tombstones[recordingId] ?: return true
        return isAfter(remoteUpdatedAt, deletedAt)
    }

    /**
     * 下行删除信封是否应删本地（fix253 小修 时间比较）：
     * 本地无收藏照常应用（记墓碑防残留复活）；本地收藏
     * 创建时刻严格新于删除时刻的是删除后重新收藏，
     * 旧删除信封不许把它删掉。
     */
    fun shouldApplyRemoteDeletion(
        localCreatedAt: String?,
        remoteDeletedAt: String,
    ): Boolean =
        localCreatedAt == null ||
            !isAfter(localCreatedAt, remoteDeletedAt)

    /** ISO 时刻比较：能解析按 Instant，否则按字符串序。 */
    fun isAfter(a: String, b: String): Boolean {
        val ia = runCatching { java.time.Instant.parse(a) }.getOrNull()
        val ib = runCatching { java.time.Instant.parse(b) }.getOrNull()
        return if (ia != null && ib != null) ia.isAfter(ib) else a > b
    }
}
