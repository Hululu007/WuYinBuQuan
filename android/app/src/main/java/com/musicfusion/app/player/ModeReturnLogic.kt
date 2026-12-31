package com.musicfusion.app.player

/**
 * fix254 模式返回判定（纯逻辑 JVM 单测覆盖）。
 *
 * 三入口全枚举（用户 2026-12-30）：
 * - 听歌起切 MV 再切听歌：回歌曲详情继续播，再切 MV
 *   直接回刚才 MV 详情继续播，不重新搜索候选；
 * - MV 起切 K歌返回：回 MV 详情继续播；切听歌接播后
 *   再切 MV 同样回保留详情；
 * - K歌起（底部页）返回：有当前曲回听歌详情继续播，
 *   无当前曲回发现页不假播。
 * 保留 MV 只在与当前曲同歌名时恢复；切新歌后歌名不
 * 一致不恢复，走正常候选搜索，防串上一支。
 */
object ModeReturnLogic {

    enum class KaraokeReturnTarget { MV_DETAIL, MUSIC_DETAIL, DISCOVER }

    fun karaokeReturnTarget(
        returnToMv: Boolean,
        hasCurrentTrack: Boolean,
    ): KaraokeReturnTarget = when {
        returnToMv -> KaraokeReturnTarget.MV_DETAIL
        hasCurrentTrack -> KaraokeReturnTarget.MUSIC_DETAIL
        else -> KaraokeReturnTarget.DISCOVER
    }

    /**
     * fix262 返回路线记忆栈（纯逻辑）：听歌/MV 互切压入
     * 来源面，返回逐级弹栈——发现→MV详情→切听歌→返回
     * 回 MV详情→再返回回发现；听歌进详情切 MV 同理。
     * K歌链路为样板不入栈（K歌返回走 karaokeReturnTarget
     * 分流，栈原样保留，回来后继续逐级弹）。
     * 连续同面不重复压栈；栈深上限 8，超限丢最旧，
     * 防来回切换无限增长。栈空弹栈回 null=收起回发现。
     */
    enum class Route { MUSIC, MV }

    fun pushRoute(stack: List<String>, route: String):
        List<String> {
        if (route !in setOf("MUSIC", "MV")) return stack
        if (stack.lastOrNull() == route) return stack
        return (stack + route).takeLast(8)
    }

    fun popRoute(stack: List<String>):
        Pair<Route?, List<String>> {
        val top = stack.lastOrNull() ?: return null to stack
        val route = Route.entries.firstOrNull {
            it.name == top
        } ?: return null to emptyList()
        return route to stack.dropLast(1)
    }

    /** 保留 MV 可否直接恢复：同歌名（归一后）才恢复。 */
    fun canRestoreRetainedMv(
        retainedTitle: String?,
        currentTitle: String?,
    ): Boolean {
        fun norm(title: String?) = ArtistMatchLogic.normalize(
            (title ?: "").replace(
                // fix254 小修 Live 后缀同歌恢复：《相依为命
                // (Live)》MV 切听歌歌名无 Live，旧归一保留
                // live 判不一致走重新搜索候选
                Regex(
                    "\\s*([(（\\[【]\\s*)?(live(\\s*版)?|现场版|" +
                        "mv|official video|官方mv)" +
                        "\\s*([)）\\]】])?\\s*$",
                    RegexOption.IGNORE_CASE), ""))
        val retained = norm(retainedTitle)
        val current = norm(currentTitle)
        return retained.isNotEmpty() && retained == current
    }
}
