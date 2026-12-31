package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverBatchTest {
    @Test fun windowBatchStepsByVisibleCards() {
        // fix261 步进2：每批换掉可见前两张，窗口6可横滑
        val list = (0 until 18).toList()
        assertEquals((0 until 6).toList(),
            windowBatch(list, 0).map { it.value })
        assertEquals((2 until 8).toList(),
            windowBatch(list, 1).map { it.value })
        assertEquals((4 until 10).toList(),
            windowBatch(list, 2).map { it.value })
        // 原索引保留供点卡映射
        assertEquals(windowBatch(list, 1).map { it.value },
            windowBatch(list, 1).map { it.index })
    }

    @Test fun firstTwoVisibleAlwaysChange() {
        // 池>2 时任意相邻批次首卡与第二张都不同
        for (size in 3..20) {
            val list = (0 until size).toList()
            for (batch in 0 until DiscoverBatchLogic.period(size)) {
                val cur = windowBatch(list, batch)
                    .take(2).map { it.value }
                val next = windowBatch(list, batch + 1)
                    .take(2).map { it.value }
                if (batch + 1 < DiscoverBatchLogic.period(size)) {
                    assertTrue(cur[0] != next[0])
                    assertTrue(cur[1] != next[1] || size == 3)
                }
            }
        }
    }

    @Test fun poolWithinStepShowsAllUnchanged() {
        assertEquals(listOf(0, 1),
            windowBatch(listOf(0, 1), 1).map { it.value })
        assertEquals(emptyList<Int>(),
            windowBatch(emptyList<Int>(), 3).map { it.value })
        // 池3步进2：偏移2环绕，首卡必变
        assertEquals(listOf(2, 0, 1),
            windowBatch(listOf(0, 1, 2), 1).map { it.value })
    }

    @Test fun changedCountCountsOnlyNewVisibleCards() {
        val list = (0 until 18).map { "card$it" }
        val before = DiscoverBatchLogic.frontIdentities(
            list, 0) { it }
        val after = DiscoverBatchLogic.frontIdentities(
            list, 1) { it }
        assertEquals(listOf("card0", "card1"), before)
        assertEquals(listOf("card2", "card3"), after)
        assertEquals(2, DiscoverBatchLogic.changedCount(
            before, after))
        // 池中重复卡：下一批身份与当前相同，换了 0 张
        val dup = List(12) { "same" }
        assertEquals(0, DiscoverBatchLogic.changedCount(
            DiscoverBatchLogic.frontIdentities(dup, 0) { it },
            DiscoverBatchLogic.frontIdentities(dup, 1) { it }))
        assertEquals("card2", DiscoverBatchLogic.firstIdentity(
            list, 1, 6) { it })
    }

    @Test fun poolsThreeToSixAllSectionCombosChange() {
        // fix261小修 B1：池 3–6 窗口 6 集合整池不变，
        // 旧计数恒 0 否决首卡必变、误报已是全部；
        // 改按可见前两张逐位计数后三段全组合每段必换
        for (pl in 3..6) for (mv in 3..6) for (ch in 3..6) {
            val pools = listOf(pl, mv, ch)
            val sections = pools.map { size ->
                (0 until size).map { "card$it" }
            }
            val maxPeriod = pools.maxOf {
                DiscoverBatchLogic.period(it)
            }
            for (batch in 0 until maxPeriod) {
                val changed = sections.map { list ->
                    DiscoverBatchLogic.changedCount(
                        DiscoverBatchLogic.frontIdentities(
                            list, batch) { it },
                        DiscoverBatchLogic.frontIdentities(
                            list, batch + 1) { it })
                }
                // 每段首卡必变、前两张逐位全变，不被计数否决
                assertEquals(listOf(2, 2, 2), changed)
                val msg = DiscoverBatchLogic.batchMessage(
                    pools, changed)
                assertEquals(
                    "已换一批：歌单换了2张 · MV换了2张" +
                        " · 榜单换了2张", msg)
                assertFalse(msg.contains("已是全部"))
            }
        }
    }

    @Test fun batchMessageMixedPoolsWording() {
        // fix261小修 混合池 [18,6,20]：池 6 的 MV 段
        // 同样报换了几张，不报已是全部
        assertEquals(
            "已换一批：歌单换了2张 · MV换了2张 · 榜单换了2张",
            DiscoverBatchLogic.batchMessage(
                listOf(18, 6, 20), listOf(2, 2, 2)))
        // 已是全部只对池≤2 的段
        assertEquals(
            "已换一批：歌单换了2张 · MV已是全部 · 榜单换了2张",
            DiscoverBatchLogic.batchMessage(
                listOf(18, 2, 20), listOf(2, 0, 2)))
        // 池>2 但身份重复没换出新卡：报无新卡不冒充见底
        assertEquals(
            "已换一批：歌单换了2张 · MV无新卡 · 榜单换了2张",
            DiscoverBatchLogic.batchMessage(
                listOf(18, 6, 20), listOf(2, 0, 2)))
        // 空段不报
        assertEquals(
            "已换一批：歌单换了2张 · 榜单已是全部",
            DiscoverBatchLogic.batchMessage(
                listOf(18, 0, 1), listOf(2, 0, 0)))
    }

    @Test fun refreshMessageExhaustedOnlyWhenAllPoolsSmall() {
        // 三段全池≤2 才报已是全部
        assertEquals(
            "已是全部 · 歌单2 MV1 榜单0",
            DiscoverBatchLogic.refreshMessage(
                listOf(2, 1, 0), listOf(0, 0, 0), "12:00:00"))
        // 池 3–6 重拉首卡未变：如实报首卡未变
        assertEquals(
            "已重新拉取 12:00:00 · 首卡未变" +
                "（歌单6 MV3 榜单20）",
            DiscoverBatchLogic.refreshMessage(
                listOf(6, 3, 20), listOf(0, 0, 0), "12:00:00"))
        // 有换卡走逐段报数+重拉时间
        assertEquals(
            "已换一批：歌单换了2张 · MV换了2张" +
                " · 榜单换了2张 · 已重新拉取 12:00:00",
            DiscoverBatchLogic.refreshMessage(
                listOf(18, 6, 20), listOf(2, 2, 2), "12:00:00"))
    }

    @Test fun poolExhaustedOnlyWhenAllPeriodsShown() {
        assertTrue(DiscoverBatchLogic.hasNextBatch(18, 0, 6))
        assertFalse(DiscoverBatchLogic.hasNextBatch(18, 8, 6))
        assertFalse(DiscoverBatchLogic.hasNextBatch(2, 0, 6))
        assertTrue(DiscoverBatchLogic.hasNextBatch(3, 0, 6))
        assertFalse(DiscoverBatchLogic.poolExhausted(
            playlistPool = 18, mvPool = 3, chartPool = 4,
            chartWindow = 4, batch = 0))
        assertTrue(DiscoverBatchLogic.poolExhausted(
            playlistPool = 2, mvPool = 2, chartPool = 2,
            chartWindow = 4, batch = 0))
    }

    @Test fun topicTemplatesSixWithCopyAndKind() {
        // fix262 六专题模板：标题/文案/取歌词齐全，
        // 热门歌手为歌手分组形态，其余歌曲列表
        val banners = DiscoverBannerLogic.DEFAULT_BANNERS
        assertEquals(
            listOf("每日推荐", "新歌速递", "热门歌曲",
                "热门歌手", "抖音热歌", "经典老歌"),
            banners.map { it.word })
        assertTrue(banners.all {
            it.copy.isNotBlank() &&
                it.searchKeyword.isNotBlank() &&
                it.id.isNotBlank()
        })
        assertEquals(
            DiscoverTopicKind.ARTISTS,
            banners.first { it.word == "热门歌手" }.kind)
        assertTrue(banners.filter { it.word != "热门歌手" }
            .all { it.kind == DiscoverTopicKind.SONGS })
        // NAS 自定义套同一模板：custom 标记+详情取歌词
        val custom = DiscoverBannerLogic.banners(
            listOf("专题·粤语金曲", "专题·粤语金曲"))
        assertEquals(1, custom.size)
        assertTrue(custom[0].custom)
        assertEquals("粤语金曲", custom[0].searchKeyword)
        // 无自定义回六模板
        assertEquals(banners, DiscoverBannerLogic.banners(
            emptyList()))
    }

    @Test fun topicArtistsGroupedSingerThenHotSongs() {
        // 热门歌手：歌手→其热门歌相邻，出现多者在前
        val songs = listOf(
            "甲-1", "乙-1", "甲-2", "丙-1", "乙-2", "甲-3")
        val grouped = DiscoverBannerLogic.groupByArtist(
            songs) { it.substringBefore("-") }
        assertEquals(
            listOf("甲-1", "甲-2", "甲-3",
                "乙-1", "乙-2", "丙-1"),
            grouped)
    }

    @Test fun windowBatchCommonRotatesOnlyCommonPool() {
        // fix263 换批只在常用池内轮换：常用固定排前
        // 换新面，后面插件只补位永不顶到前排
        val cards = listOf(
            "网易云1", "酷狗1", "QQ1", "汽水1",
            "网易云2", "酷狗2", "冷门1", "冷门2",
            "冷门3", "冷门4")
        val common = setOf("网易云", "酷狗", "QQ", "汽水")
        fun isCommon(c: String) =
            common.any { c.startsWith(it) }
        val batch0 = DiscoverBatchLogic.windowBatchCommon(
            cards, 0, isCommon = ::isCommon)
            .map { it.value }
        assertEquals(cards.take(6), batch0)
        val batch1 = DiscoverBatchLogic.windowBatchCommon(
            cards, 1, isCommon = ::isCommon)
            .map { it.value }
        // 前两张换成常用池下一批，冷门仍只在尾部补位
        assertEquals(
            listOf("QQ1", "汽水1", "网易云2", "酷狗2",
                "网易云1", "酷狗1"),
            batch1)
        assertTrue(batch1.none { it.startsWith("冷门") })
        // 有效池只数常用
        assertEquals(6, DiscoverBatchLogic
            .effectivePoolSize(cards, ::isCommon))
        // 无常用信息回落整池轮换
        assertEquals(
            windowBatch(cards, 1).map { it.value },
            DiscoverBatchLogic.windowBatchCommon(
                cards, 1, isCommon = { false })
                .map { it.value })
        // 常用池≤步进：常用固定排前+后面补位不轮换
        val few = listOf("网易云1", "冷门1", "冷门2", "冷门3")
        assertEquals(few, DiscoverBatchLogic
            .windowBatchCommon(few, 1, isCommon = ::isCommon)
            .map { it.value })
    }

    @Test fun topicCoverBackfillAndPlaceholderClean() {
        // fix263 同曲任一来源有封面即回填；同名不同
        // 歌手封面不一时不按歌名猜；真无封面保留空
        data class Row(
            val title: String, val artist: String,
            val cover: String?,
        )
        val rows = listOf(
            Row("晴天", "周杰伦", null),
            Row("晴天", "周杰伦", "cover-qingtian"),
            Row("同名歌", "甲", null),
            Row("同名歌", "乙", "cover-yi"),
            Row("同名歌", "丙", "cover-bing"),
            Row("无封面歌", "丁", null),
        )
        val filled = DiscoverBannerLogic.backfillCovers(
            rows,
            titleOf = { it.title },
            artistOf = { it.artist },
            coverOf = { it.cover },
            withCover = { row, cover ->
                row.copy(cover = cover)
            },
        )
        assertEquals("cover-qingtian", filled[0].cover)
        assertEquals(null, filled[2].cover)
        assertEquals(null, filled[5].cover)
        // 专题词占位判定（每日推荐第二行去占位）
        assertTrue(DiscoverBannerLogic.isTopicPlaceholder(
            "每日推荐", "每日推荐", "每日推荐"))
        assertFalse(DiscoverBannerLogic.isTopicPlaceholder(
            "周杰伦", "每日推荐", "每日推荐"))
        assertFalse(DiscoverBannerLogic.isTopicPlaceholder(
            null, "每日推荐", "每日推荐"))
    }

    @Test fun topicArtistGroupsTwoLevel() {
        // fix263 热门歌手一级列表：名+头像+首数，
        // 首数多者在前，头像取首曲封面
        data class Row(
            val artist: String, val cover: String?,
        )
        val groups = DiscoverBannerLogic.artistGroups(
            listOf(
                Row("周杰伦", null),
                Row("林俊杰", "cover-lin"),
                Row("周杰伦", "cover-zhou"),
                Row("周杰伦", "cover-zhou2"),
                Row("", "cover-x"),
            ),
            artistOf = { it.artist },
            coverOf = { it.cover },
        )
        assertEquals(2, groups.size)
        assertEquals("周杰伦", groups[0].name)
        assertEquals(3, groups[0].trackCount)
        assertEquals("cover-zhou", groups[0].coverUrl)
        assertEquals("林俊杰", groups[1].name)
        assertEquals(1, groups[1].trackCount)
    }

    @Test fun poolExhaustedUsesCommonEffectivePool() {
        // fix263审查B1 见底判定传常用有效池：全池
        // 很大但常用池≤步进时已见底（转重拉），
        // 不拿全池 size 误判未见底
        val cards = listOf("网易云1", "酷狗1") +
            (1..20).map { "冷门$it" }
        fun isCommon(c: String) =
            c.startsWith("网易云") || c.startsWith("酷狗")
        val effective = DiscoverBatchLogic
            .effectivePoolSize(cards, ::isCommon)
        assertEquals(2, effective)
        assertTrue(DiscoverBatchLogic.poolExhausted(
            playlistPool = effective, mvPool = effective,
            chartPool = effective, chartWindow = 4,
            batch = 0))
        assertFalse(DiscoverBatchLogic.poolExhausted(
            playlistPool = cards.size, mvPool = cards.size,
            chartPool = cards.size, chartWindow = 4,
            batch = 0))
    }

    @Test fun topicMismatchFilterHotDouyinArtists() {
        // fix264 主题名冒充歌名剔除（正例）
        for (title in listOf(
            "#热门歌曲", "热门歌曲", "热门歌曲合集",
            "热门歌曲精选推荐", "抖音热歌", "抖音热歌2025",
            "热门歌手", "热歌榜", "＃抖音热歌 串烧",
        )) {
            assertTrue(title, DiscoverBannerLogic
                .isTopicTitleMismatch(title, "hot"))
            assertTrue(title, DiscoverBannerLogic
                .isTopicTitleMismatch(title, "douyin"))
        }
        // 真歌不误杀（反例）：余下有实义/普通歌名
        for (title in listOf(
            "热门歌曲里的你", "抖音热歌串烧版",
            "晴天", "热歌", "抖音里的歌",
        )) {
            assertFalse(title, DiscoverBannerLogic
                .isTopicTitleMismatch(title, "hot"))
        }
        // 每日推荐/新歌速递/经典老歌不生效不误杀
        for (id in listOf("daily", "new", "classic")) {
            assertFalse(DiscoverBannerLogic
                .isTopicTitleMismatch("热门歌曲", id))
            assertFalse(DiscoverBannerLogic
                .isTopicArtistMismatch("热门歌曲", id))
        }
        // 歌手名冒充
        assertTrue(DiscoverBannerLogic
            .isTopicArtistMismatch("热门歌曲", "artists"))
        assertTrue(DiscoverBannerLogic
            .isTopicArtistMismatch("#抖音热歌", "douyin"))
        assertFalse(DiscoverBannerLogic
            .isTopicArtistMismatch("周杰伦", "artists"))
        assertFalse(DiscoverBannerLogic
            .isTopicArtistMismatch("热门乐队", "artists"))
    }
}
