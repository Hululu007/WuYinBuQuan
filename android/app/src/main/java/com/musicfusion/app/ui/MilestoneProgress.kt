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
 * fix242 完成数同步（本地扫描真机通过转完成）：
 * 总 30/175=17.1%、v0.5 内 20/107=18.7%；路线图补
 * 小版本节点，当前段放大+链接色突出（MineScreen 富文本）。
 * fix243 完成数同步（fix241 真机通过转完成）：
 * 总 31/175=17.7%、v0.5 内 21/107=19.6%。
 * fix244 完成数同步（fix242 真机通过转完成）：
 * 总 32/175=18.3%、v0.5 内 22/107=20.6%。
 * fix245 完成数同步（fix243 真机部分通过转完成）：
 * 总 33/175=18.9%、v0.5 内 23/107=21.5%；路线图小版本
 * 文案按实际记录改（v0.2 发现页与播放外观、v0.3 NAS
 * 曲库与设备连接、v0.4 插件取链与下载音质）。
 * fix246 完成数同步（fix245 真机通过转完成）：
 * 总 34/175=19.4%、v0.5 内 24/107=22.4%。
 * fix249 完成数同步（fix248 真机通过转完成）：
 * 总 37/175=21.1%、v0.5 内 27/107=25.2%。
 * fix251 完成数同步（fix250 真机通过转完成）：
 * 总 39/175=22.3%、v0.5 内 29/107=27.1%。
 * fix252 完成数同步（fix251 真机通过转完成）：
 * 总 40/175=22.9%、v0.5 内 30/107=28.0%。
 * fix253 完成数同步（fix252 真机通过转完成）：
 * 总 41/175=23.4%、v0.5 内 31/107=29.0%；
 * 路线图 v0.5 名按用户原话改模块化/发现听歌识曲。
 * fix254 完成数同步（fix253 真机通过转完成）：
 * 总 42/175=24.0%、v0.5 内 32/107=29.9%。
 * fix255 完成数同步（fix254 真机通过转完成）：
 * 总 43/175=24.6%、v0.5 内 33/107=30.8%。
 * fix256 完成数同步（fix255 真机通过转完成）：
 * 总 44/175=25.1%、v0.5 内 34/107=31.8%。
 * fix257 完成数同步（fix256 真机通过转完成）：
 * 总 45/175=25.7%、v0.5 内 35/107=32.7%。
 * fix258 完成数同步进度表口径（fix257 真机通过转完成）：
 * 总 46/175=26.3%、v0.5 内 36/107=33.6%。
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
    // 进度表快照 2026-12-31（fix258 同步）：全部 175 项，已完成 46 项。
    const val TOTAL_DONE = 46
    const val TOTAL_TASKS = 175

    /** 总进度一位小数百分比文本（不含 %），如 "16.6"。 */
    val totalPercentText: String
        get() = MilestoneProgress.percentTextOf(TOTAL_DONE, TOTAL_TASKS)

    val milestones = listOf(
        MilestoneProgress("v0.5", "模块化/发现听歌识曲", 36, 107),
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

    /** fix242 路线图条目：小版本历史节点 + 里程碑。
     *  milestoneVersion 非空的条目与当前里程碑比对高亮。 */
    data class RoadmapEntry(
        val label: String,
        val milestoneVersion: String? = null,
    )

    val roadmapEntries: List<RoadmapEntry> =
        listOf(
            RoadmapEntry("v0.1 主骨架与界面原型"),
            RoadmapEntry("v0.2 发现页与播放外观"),
            RoadmapEntry("v0.3 NAS曲库与设备连接"),
            RoadmapEntry("v0.4 插件取链与下载音质"),
        ) + milestones.map {
            RoadmapEntry("${it.version} ${it.name}", it.version)
        }

    fun roadmapLine(current: MilestoneProgress): String =
        roadmapEntries.joinToString(" → ") {
            if (it.milestoneVersion == current.version)
                "${it.label}（当前）"
            else it.label
        }
}
