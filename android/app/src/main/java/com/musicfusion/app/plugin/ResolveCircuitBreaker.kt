package com.musicfusion.app.plugin

/**
 * fix241 插件取链熔断（纯逻辑 JVM 单测覆盖）。
 *
 * 真机证据（2026-12-29）：网易云插件解析源时段退化，推荐
 * 歌单前十首大半取链失败换源、成功等待长；回退旧版同表现，
 * 定性插件时段问题。宿主对策是少等快换：同一插件前台取链
 * 连续失败 [FAILURE_THRESHOLD] 次即会话内熔断
 * [OPEN_DURATION_MS]，竞速时跳过熔断中插件、主源熔断不等
 * 宽限直接换源；任一次成功立即清零恢复，熔断到期自动半开
 * （下一次失败重新熔断、成功清零）。参考插件静态经验同为
 * 解析源连续失败会话内跳过。
 *
 * 只记前台取链失败：预取短预算失败不计数（预算掐断不等于
 * 解析源坏）、预取成功不清零。fix243：主源慢失败被换源、
 * 版权试听都计主源失败，换源成功只清成功源自身——旧口径
 * 三处漏计致真机前23首连续失败熔断从未触发。
 * 时间由调用方传入，状态机可单测；线程安全（竞速多协程
 * 并发记录）。
 */
class ResolveCircuitBreaker(
    private val failureThreshold: Int = FAILURE_THRESHOLD,
    private val openDurationMs: Long = OPEN_DURATION_MS,
) {
    private data class State(
        var consecutiveFailures: Int = 0,
        var openUntilMs: Long = 0L,
    )

    private val states = HashMap<String, State>()

    /** 熔断中（到期自动半开，返回 false 放行一次试探）。 */
    @Synchronized
    fun isOpen(pluginId: String, nowMs: Long): Boolean {
        val state = states[pluginId] ?: return false
        return nowMs < state.openUntilMs
    }

    /** 连续失败次数（退化分档判定：>=1 即已证退化）。 */
    @Synchronized
    fun consecutiveFailures(pluginId: String): Int =
        states[pluginId]?.consecutiveFailures ?: 0

    /**
     * 记录一次前台取链失败。返回 true 表示本次失败刚触发
     * 熔断（调用方打日志/提示用）；已熔断中再失败（半开
     * 试探失败）重新计时熔断，同样返回 true。
     */
    @Synchronized
    fun recordFailure(pluginId: String, nowMs: Long): Boolean {
        val state = states.getOrPut(pluginId) { State() }
        state.consecutiveFailures++
        if (state.consecutiveFailures >= failureThreshold) {
            state.openUntilMs = nowMs + openDurationMs
            return true
        }
        return false
    }

    /** 取链成功：清零失败计数并解除熔断。 */
    @Synchronized
    fun recordSuccess(pluginId: String) {
        states.remove(pluginId)
    }

    companion object {
        /** 连续失败熔断阈值：1 次可能是单曲无源，3 次为解析源退化。 */
        const val FAILURE_THRESHOLD = 3

        /** 熔断时长：5 分钟（时段退化通常持续数分钟以上）。 */
        const val OPEN_DURATION_MS = 5 * 60_000L
    }
}
