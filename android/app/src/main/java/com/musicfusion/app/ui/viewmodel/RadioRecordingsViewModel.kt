package com.musicfusion.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.musicfusion.app.data.db.RadioStationRow
import com.musicfusion.app.radio.RadioStreamUrl
import com.musicfusion.app.sync.RadioRecordingInfo
import com.musicfusion.app.sync.ServerClient
import com.musicfusion.app.sync.ServerErrorKind
import com.musicfusion.app.sync.ServerException
import com.musicfusion.app.ui.RadioRecordingsUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 电台录制 ViewModel（静态代码，未编译验证）：
 * 录制在服务端拉流存文件（radio-recordings.ts），客户端只下单/
 * 查状态/停止/删除/回放；未连接服务端（独立模式）整区不可用，
 * 不冒充本机录制。进入电台页拉取列表，有 scheduled/recording
 * 时 5 秒轮询刷新（nowPlaying/大小/终态），离开页面停轮询；
 * 另有手动刷新。错误按 httpStatus 区分：401 登录失效、
 * 404 不存在（他人录制同 404）、409 并发超限/录制中删除、
 * 400 参数不合法。刷新带代次守卫：轮询/手动/操作后刷新并发时
 * 旧响应不覆盖新列表；轮询静默刷新不清操作反馈消息。
 */
class RadioRecordingsViewModel(
    private val clientProvider: () -> ServerClient?,
    private val serverConnected: () -> Boolean = { false },
) : ViewModel() {

    private val _state = MutableStateFlow(RadioRecordingsUiState())
    val state: StateFlow<RadioRecordingsUiState> = _state

    private var pollJob: Job? = null

    /** 是否在电台页内（离页后异步完成不再重启轮询）。 */
    private var entered = false

    /**
     * 刷新代次：每次 refresh/本地增删改成功都递增，迟到的旧
     * 列表响应按代次丢弃。否则轮询请求在创建录制前发出、
     * 创建后才返回，会把刚建的录制从列表里抹掉（甚至让
     * 轮询误判无进行中而停掉），删除后旧列表也会让录制复活。
     */
    private var refreshGeneration = 0

    /** 进入电台页：拉取 + 按需轮询（重复调用幂等）。 */
    fun onEnter() {
        entered = true
        refresh()
        startPolling()
    }

    /** 离开电台页：停轮询（录制在服务端继续，不受影响）。 */
    fun onLeave() {
        entered = false
        pollJob?.cancel()
        pollJob = null
        // 在途刷新结果作废，避免离页后还改状态/弹旧消息
        refreshGeneration++
        _state.update { it.copy(loading = false) }
    }

    fun refresh() = refreshInternal(silent = false)

    /**
     * [silent] 轮询/操作失败后对齐用：不清操作反馈消息。
     * 旧实现轮询每 5 秒成功刷新就清 message，「开始录制」
     * 提示转瞬即逝；操作失败后为对齐状态触发的刷新更会
     * 把刚写的失败原因直接抹掉，用户只看到列表变了。
     */
    private fun refreshInternal(silent: Boolean) {
        val client = clientProvider()
        if (client == null) {
            refreshGeneration++
            _state.update {
                // 断开后不留旧列表/旧消息/卡住的提交中状态
                it.copy(serverConnected = false, recordings = emptyList(),
                    loading = false, creating = false,
                    busyIds = emptySet(), message = null)
            }
            return
        }
        val generation = ++refreshGeneration
        _state.update { it.copy(serverConnected = true, loading = true) }
        viewModelScope.launch {
            runCatching { client.listRadioRecordings() }
                .onSuccess { recordings ->
                    if (generation != refreshGeneration) return@onSuccess
                    _state.update {
                        it.copy(
                            loading = false,
                            // 服务端若返回重复 id，列表 key 会撞，
                            // 入口先去重保序
                            recordings = recordings.distinctBy { r -> r.id },
                            message = if (silent) it.message else null,
                        )
                    }
                }
                .onFailure { err ->
                    if (generation != refreshGeneration) return@onFailure
                    // 失败保留旧列表，只记消息（401 时提示重新登录）
                    _state.update {
                        it.copy(loading = false,
                            serverConnected = serverConnected(),
                            message = "录制列表加载失败：${describe(err)}")
                    }
                }
        }
    }

    /** 立即录制当前台（durationMinutes 分钟，服务端上限 6 小时）。 */
    fun recordNow(station: RadioStationRow, durationMinutes: Int) =
        create(station, durationMinutes, startAtIso = null)

    /** 定时录制：startAtIso 为 ISO 时间（未来 ≤7 天，服务端校验）。 */
    fun schedule(station: RadioStationRow, startAtIso: String,
                 durationMinutes: Int) =
        create(station, durationMinutes, startAtIso = startAtIso)

    private fun create(station: RadioStationRow, durationMinutes: Int,
                       startAtIso: String?) {
        val client = clientProvider() ?: run {
            _state.update {
                it.copy(serverConnected = false,
                    message = "未连接服务端，电台录制不可用（独立模式无本机录制）")
            }
            return
        }
        if (_state.value.creating) return
        // 客户端先校验（与服务端上限同口径）：不合法直接明示，
        // 不发一趟注定 400 的请求再翻译错误码
        if (durationMinutes !in 1..360) {
            _state.update {
                it.copy(message = "录制时长须为 1..360 分钟")
            }
            return
        }
        if (!RadioStreamUrl.isValid(station.streamUrl)) {
            _state.update {
                it.copy(message = "该电台流地址不合法，无法录制：" +
                    station.name.ifBlank { "未命名电台" })
            }
            return
        }
        _state.update { it.copy(creating = true, message = null) }
        viewModelScope.launch {
            runCatching {
                client.createRadioRecording(
                    streamUrl = station.streamUrl.trim(),
                    durationSec = durationMinutes * 60,
                    stationName = station.name.ifBlank { "未命名电台" },
                    startAtIso = startAtIso,
                )
            }.onSuccess { recording ->
                // 本地列表已含新录制，在途旧刷新作废防覆盖
                refreshGeneration++
                _state.update {
                    it.copy(
                        creating = false,
                        recordings = listOf(recording) +
                            it.recordings.filterNot { r -> r.id == recording.id },
                        message = if (recording.status == "scheduled")
                            "已预约录制：${station.name}（${recording.startAt} 开始）"
                        else "开始录制：${station.name}",
                    )
                }
                // 已离页则不重启轮询（回页 onEnter 会再拉取）
                if (entered) startPolling()
            }.onFailure { err ->
                _state.update {
                    it.copy(creating = false,
                        message = "创建录制失败：${describe(err)}")
                }
            }
        }
    }

    /** 停止（scheduled→已取消，recording→已完成保留已录部分）。 */
    fun stop(recording: RadioRecordingInfo) =
        mutate(recording.id, "停止") { client ->
            val updated = client.stopRadioRecording(recording.id)
            _state.update {
                it.copy(recordings = it.recordings.map { r ->
                    if (r.id == updated.id) updated else r
                }, message = if (updated.status == "cancelled")
                    "已取消预约录制" else "已停止录制，可回放已录部分")
            }
        }

    /** 删除（录制中服务端 409，UI 已置灰，此处仍按错误码提示）。 */
    fun delete(recording: RadioRecordingInfo) =
        mutate(recording.id, "删除") { client ->
            client.deleteRadioRecording(recording.id)
            _state.update {
                it.copy(
                    recordings = it.recordings.filterNot { r ->
                        r.id == recording.id
                    },
                    message = "已删除录制",
                )
            }
        }

    private fun mutate(id: String, label: String,
                       block: suspend (ServerClient) -> Unit) {
        val client = clientProvider() ?: run {
            _state.update {
                it.copy(serverConnected = false,
                    message = "未连接服务端，无法$label" + "录制")
            }
            return
        }
        if (id in _state.value.busyIds) return
        _state.update { it.copy(busyIds = it.busyIds + id, message = null) }
        viewModelScope.launch {
            runCatching { block(client) }
                .onSuccess {
                    // 本地列表已按操作结果更新，在途旧刷新作废，
                    // 防删除的录制被旧列表带回来
                    refreshGeneration++
                }
                .onFailure { err ->
                    _state.update {
                        it.copy(message = "$label" + "录制失败：${describe(err)}")
                    }
                    // 404/409 多为状态已变，静默刷新对齐服务端
                    // （不清刚写的失败原因）
                    if ((err as? ServerException)?.httpStatus in listOf(404, 409))
                        refreshInternal(silent = true)
                }
            _state.update { it.copy(busyIds = it.busyIds - id) }
        }
    }

    /**
     * 轮询：仅当有进行中（scheduled/recording）录制时每 5 秒
     * 静默刷新，无进行中即停（手动刷新兜底）。已有轮询不重复起。
     */
    private fun startPolling() {
        if (!entered || pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (true) {
                delay(POLL_INTERVAL_MS)
                if (!entered || clientProvider() == null) break
                if (!_state.value.loading &&
                    _state.value.recordings.none { it.isActive }) break
                refreshInternal(silent = true)
            }
        }
    }

    /** 错误文案：按 httpStatus 区分，服务端 message 透传补充。 */
    private fun describe(err: Throwable): String {
        val server = err as? ServerException
        val detail = err.message?.takeIf { it.isNotBlank() }
        return when (server?.httpStatus) {
            401, 403 -> "登录已失效，请在「我的」重新连接服务端" +
                (detail?.let { "（$it）" } ?: "")
            404 -> "录制不存在或无权访问" + (detail?.let { "（$it）" } ?: "")
            409 -> "与当前状态冲突（如并发录制已达上限、录制中需先停止）" +
                (detail?.let { "（$it）" } ?: "")
            400 -> "参数不合法" + (detail?.let { "：$it" } ?: "")
            else -> when (server?.kind) {
                ServerErrorKind.UNREACHABLE -> "服务端不可达（独立模式功能不受影响）"
                ServerErrorKind.AUTH -> "认证失败，请重新登录"
                else -> detail ?: "未知错误"
            }
        }
    }

    companion object {
        const val POLL_INTERVAL_MS = 5_000L
    }
}
