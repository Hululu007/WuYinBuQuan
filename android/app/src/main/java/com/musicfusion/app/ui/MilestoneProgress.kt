package com.musicfusion.app.ui

/**
 * fix238 版本说明里程碑进度。
 *
 * 口径（2026-12-29 按项目进度表任务实数）：总进度 = 全部任务
 * 已完成数 / 全部任务数；版本内小进度 = 当前里程碑排期任务
 * 已完成数 / 该里程碑任务数。进行中不计入完成，避免虚高。
 * 进入 v0.6.x 后自动按 v0.6 排期算，依此类推；每版发布时
 * 同步更新下方计数（与进度表一致）。
 *
 * fix240 分母同步进度表新快照（总 175 项、v0.5 内 107 项）；
 * 百分比改一位小数显示：整数显示时总进度与版本内进度容易
 * 撞成同一个数（如同显 17%），一位小数可区分。
 * fix241 完成数同步（MV 歌词校准真机通过转完成）：
 * 总 29/175=16.6%、v0.5 内 19/107=17.8%。
 */
data class MilestoneProgress(
    val version: String,
    val name: String,
    val done: Int,
    val total: Int,
) {
    /** 一位小数百分比文本（不含 %），整数 tenths 四舍五入。 */
    val percentText: String get() = percentTextOf(done, total)

    companion object {
        /** done/total 的一位小数百分比文本，如 29/175→"16.6"。 */
        fun percentTextOf(done: Int, total: Int): String {
            if (total <= 0) return "0.0"
            val tenths = (done * 1000 + total / 2) / total
            return "${tenths / 10}.${tenths % 10}"
        }
    }
}

object MilestoneRoadmap {
    // 进度表快照 2026-12-29（fix241 同步）：全部 175 项，已完成 29 项。
    const val TOTAL_DONE = 29
    const val TOTAL_TASKS = 175

    /** 总进度一位小数百分比文本（不含 %），如 "16.6"。 */
    val totalPercentText: String
        get() = MilestoneProgress.percentTextOf(TOTAL_DONE, TOTAL_TASKS)

    val milestones = listOf(
        MilestoneProgress("v0.5", "模块化+发现听歌", 19, 107),
        MilestoneProgress("v0.6", "MV", 2, 14),
        MilestoneProgress("v0.7", "K歌", 0, 16),
        MilestoneProgress("v0.8", "演奏", 0, 6),
        MilestoneProgress("v0.9", "写歌", 0, 3),
        MilestoneProgress("v0.10", "电台", 0, 9),
        MilestoneProgress("v1.0", "全模块齐", 0, 2),
    )

    /** 按当前版本号选里程碑：0.5.x→v0.5，0.6.x→v0.6，1.x→v1.0。 */
    fun currentFor(versionName: String): MilestoneProgress {
        val parts = versionName.removePrefix("v").split(".")
        val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
        val minor = parts.getOrNull(1)?.toIntOrNull() ?: 5
        val key = if (major >= 1) "v1.0" else "v0.$minor"
        return milestones.firstOrNull { it.version == key }
            ?: milestones.first()
    }

    fun roadmapLine(current: MilestoneProgress): String =
        milestones.joinToString(" → ") {
            if (it == current) "${it.version} ${it.name}（当前）"
            else "${it.version} ${it.name}"
        }
}
