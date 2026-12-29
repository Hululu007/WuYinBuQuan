package com.musicfusion.app.ui

/**
 * fix238 版本说明里程碑进度。
 *
 * 口径（2026-12-29 按项目进度表任务实数）：总进度 = 全部任务
 * 已完成数 / 全部任务数；版本内小进度 = 当前里程碑排期任务
 * 已完成数 / 该里程碑任务数。进行中不计入完成，避免虚高。
 * 进入 v0.6.x 后自动按 v0.6 排期算，依此类推；每版发布时
 * 同步更新下方计数（与进度表一致）。
 */
data class MilestoneProgress(
    val version: String,
    val name: String,
    val done: Int,
    val total: Int,
) {
    val percent: Int get() = if (total == 0) 0 else (done * 100 + total / 2) / total
}

object MilestoneRoadmap {
    // 进度表快照 2026-12-29：全部 167 项，已完成 28 项。
    const val TOTAL_DONE = 28
    const val TOTAL_TASKS = 167
    val totalPercent: Int get() = (TOTAL_DONE * 100 + TOTAL_TASKS / 2) / TOTAL_TASKS

    val milestones = listOf(
        MilestoneProgress("v0.5", "模块化+发现听歌", 18, 104),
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
