package com.musicfusion.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** fix253 收藏墓碑：取消收藏同步删除、不复活。 */
class FavoriteSyncLogicTest {

    @Test
    fun `首次无快照不误判删除`() {
        val out = FavoriteSyncLogic.updatedTombstones(
            known = emptySet(), present = setOf("a"),
            existing = emptyMap(), nowIso = "2026-12-30T09:00:00Z")
        assertEquals(emptyMap<String, String>(), out)
    }

    @Test
    fun `快照差集判取消收藏记墓碑`() {
        val out = FavoriteSyncLogic.updatedTombstones(
            known = setOf("a", "b"), present = setOf("a"),
            existing = emptyMap(), nowIso = "2026-12-30T09:00:00Z")
        assertEquals(mapOf("b" to "2026-12-30T09:00:00Z"), out)
        assertFalse(FavoriteSyncLogic.shouldApplyRemote(
            "b", out, "2026-12-30T08:00:00Z"))
        assertTrue(FavoriteSyncLogic.shouldApplyRemote(
            "a", out, "2026-12-30T08:00:00Z"))
    }

    @Test
    fun `重新收藏清墓碑既有墓碑保留原时刻`() {
        val out = FavoriteSyncLogic.updatedTombstones(
            known = setOf("a"), present = setOf("a", "b"),
            existing = mapOf(
                "b" to "2026-12-29T09:00:00Z",
                "c" to "2026-12-28T09:00:00Z"),
            nowIso = "2026-12-30T09:00:00Z")
        assertEquals(mapOf("c" to "2026-12-28T09:00:00Z"), out)
    }

    @Test
    fun `墓碑时间比较重新收藏复活旧信封不复活`() {
        // fix253 小修：删除时刻 09:00，删除前残留信封
        // （08:00/09:00）不复活，删除后重新收藏
        // （10:00）允许复活
        val tombstones = mapOf("b" to "2026-12-30T09:00:00Z")
        assertFalse(FavoriteSyncLogic.shouldApplyRemote(
            "b", tombstones, "2026-12-30T08:00:00Z"))
        assertFalse(FavoriteSyncLogic.shouldApplyRemote(
            "b", tombstones, "2026-12-30T09:00:00Z"))
        assertTrue(FavoriteSyncLogic.shouldApplyRemote(
            "b", tombstones, "2026-12-30T10:00:00Z"))
        // 旧删除信封不删删除后重新收藏的本地行；
        // 本地无收藏/收藏旧于删除时刻照常应用删除
        assertFalse(FavoriteSyncLogic.shouldApplyRemoteDeletion(
            "2026-12-30T10:00:00Z", "2026-12-30T09:00:00Z"))
        assertTrue(FavoriteSyncLogic.shouldApplyRemoteDeletion(
            null, "2026-12-30T09:00:00Z"))
        assertTrue(FavoriteSyncLogic.shouldApplyRemoteDeletion(
            "2026-12-30T08:00:00Z", "2026-12-30T09:00:00Z"))
    }
}
