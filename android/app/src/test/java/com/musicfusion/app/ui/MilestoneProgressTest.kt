package com.musicfusion.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** fix240：关于页进度分母与一位小数百分比纯逻辑。 */
class MilestoneProgressTest {

    @Test
    fun `总进度与v05内进度一位小数可区分`() {
        // 进度表快照（fix245）：总 33/175≈18.9%，v0.5 内 23/107≈21.5%
        assertEquals("18.9", MilestoneRoadmap.totalPercentText)
        val v05 = MilestoneRoadmap.currentFor("0.5.64")
        assertEquals("v0.5", v05.version)
        assertEquals(23, v05.done)
        assertEquals(107, v05.total)
        assertEquals("21.5", v05.percentText)
        assertEquals(33, MilestoneRoadmap.TOTAL_DONE)
        assertEquals(175, MilestoneRoadmap.TOTAL_TASKS)
    }

    @Test
    fun `一位小数四舍五入`() {
        assertEquals("16.0", MilestoneProgress.percentTextOf(28, 175))
        assertEquals("16.8", MilestoneProgress.percentTextOf(18, 107))
        // 1/6=16.666…→16.7；2/3=66.666…→66.7；1/8=12.5
        assertEquals("16.7", MilestoneProgress.percentTextOf(1, 6))
        assertEquals("66.7", MilestoneProgress.percentTextOf(2, 3))
        assertEquals("12.5", MilestoneProgress.percentTextOf(1, 8))
        assertEquals("100.0", MilestoneProgress.percentTextOf(7, 7))
        assertEquals("0.0", MilestoneProgress.percentTextOf(0, 7))
        assertEquals("0.0", MilestoneProgress.percentTextOf(3, 0))
    }

    @Test
    fun `路线图含小版本节点且当前段标注`() {
        val line = MilestoneRoadmap.roadmapLine(
            MilestoneRoadmap.currentFor("0.5.64"))
        assertEquals(
            "v0.1 主骨架与界面原型 → v0.2 发现页搜歌/听歌/识曲 → " +
                "v0.3 模块化/NAS服务端 → " +
                "v0.4 界面优化与车载设备连接 → " +
                "v0.5 模块化+发现听歌（当前） → v0.6 MV → " +
                "v0.7 K歌 → v0.8 演奏 → v0.9 写歌 → " +
                "v0.10 电台 → v1.0 全模块齐",
            line,
        )
    }

    @Test
    fun `按版本号选里程碑不变`() {
        assertEquals("v0.6", MilestoneRoadmap.currentFor("0.6.1").version)
        assertEquals("v1.0", MilestoneRoadmap.currentFor("1.0.0").version)
    }
}
