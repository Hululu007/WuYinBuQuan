package com.musicfusion.app.karaoke

import com.musicfusion.app.sync.KaraokeMemberInfo
import com.musicfusion.app.sync.KaraokeRoomCreated
import com.musicfusion.app.sync.ServerClient
import com.musicfusion.app.sync.ServerException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * 三期扫码点歌 host 信令会话（静态代码，未编译验证）：
 * 电视/手机 host 建房 -> 以 host 角色 join（验 hostToken）->
 * 500ms 轮询收信（since 游标推进，轮询兼作心跳保活）+
 * 约 5s 查房看成员变化 -> 关房 DELETE。
 * 服务端契约见 server/src/signaling.ts 与 protocol/src/karaoke.ts
 * KaraokeQueueSignalPayload；手机扫码页见 server karaoke-join-page.ts。
 *
 * 职责边界：本类只管信令会话与投递，不持有队列状态——queue
 * 信令原样（payload JSONObject + 发送者）回调给 ViewModel
 * 处理并回 ack/state；offer/ice/bye 回调给 ViewModel 转交
 * WebRtcMicHost 建连（answer/ice/bye 经 sendRtcSignal 定向回）。
 * 协程 scope 由外部传入（AppContainer 传 appScope，回调在
 * 主线程更新 StateFlow）；关房请求走内部 IO scope 发出，
 * 保证 ViewModel.onCleared（viewModelScope 已取消）时也能关房。
 */
class KaraokeHostClient(
    private val client: ServerClient,
    private val scope: CoroutineScope,
    private val listener: Listener,
) {
    interface Listener {
        /** 建房+host join 成功：created 含 joinPath（拼 origin 进二维码）。 */
        fun onRoomReady(
            created: KaraokeRoomCreated,
            members: List<KaraokeMemberInfo>,
        )

        /**
         * 成员列表变化（约 5s 查房比对 memberId 集合）；
         * joined 为新加入成员（广播 state 不补发迟到者，
         * ViewModel 应在 joined 非空时重播队列 state）。
         */
        fun onMembersChanged(
            members: List<KaraokeMemberInfo>,
            joined: List<KaraokeMemberInfo>,
        )

        /** queue 信令（点歌/顶歌/删歌/切歌），payload 契约见 protocol。 */
        fun onQueueSignal(
            payload: JSONObject,
            fromMemberId: String,
            fromNickname: String,
        )

        /**
         * offer/ice/bye 信令通知（answer 为 host 发出方向，
         * 收到亦回调由接收方忽略）。ViewModel 转交
         * WebRtcMicHost.handleSignal 建连/缓冲/关路，
         * 契约见 docs/wireless-mic.md 第八节。
         */
        fun onRtcSignal(
            type: String,
            payload: JSONObject?,
            fromMemberId: String,
            fromNickname: String,
            fromRole: String,
        )

        /** 信箱超限丢弃过信令（truncated），应重播队列 state 兜底。 */
        fun onSignalsTruncated()

        /**
         * 房间失效：410 已过期 / 404 不存在（已关或墓碑清理）/
         * 401 memberToken 失效（成员被懒清理）。会话已停止，
         * ViewModel 清 host 状态、提示重新开房。
         */
        fun onRoomInvalid(message: String)

        /**
         * 错误通知：fatal=true 为开房失败（会话未建立）；
         * fatal=false 为轮询/查房的持续失败（已节流通知，
         * 退避重试中，恢复后不再通知）。
         */
        fun onHostError(message: String, fatal: Boolean)
    }

    /** 会话是否已建立（建房+join 成功且轮询中）。 */
    val isActive: Boolean get() = memberToken != null && !closed

    private var roomId: String? = null
    private var hostToken: String? = null
    private var memberToken: String? = null
    private var memberId: String? = null

    /** 轮询游标：已收最大 seq（服务端 nextSince 推进）。 */
    private var since: Long = 0

    private var job: Job? = null
    private var closed = false

    /** 代次：close/start 后旧协程回调一律作废，防竞态串话。 */
    private var generation = 0

    private var knownMemberIds: Set<String> = emptySet()

    /**
     * 开房：建房 -> host join -> 轮询循环。重复调用（已开房/
     * 开房中）直接忽略；失败经 onHostError(fatal=true) 通知，
     * 已建房但 join 失败时尽力关掉刚建的房不留孤儿房。
     */
    fun start(hostName: String? = null) {
        if (job?.isActive == true || isActive) return
        closed = false
        val gen = ++generation
        job = scope.launch {
            val created = try {
                client.createKaraokeRoom(hostName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) {
                    listener.onHostError(
                        "开房失败：${e.message ?: "服务端无响应"}",
                        fatal = true,
                    )
                }
                return@launch
            }
            if (created.room.roomId.isBlank() ||
                created.hostToken.isBlank()
            ) {
                if (gen == generation) {
                    listener.onHostError(
                        "开房失败：服务端建房响应缺少房间信息", fatal = true)
                }
                return@launch
            }
            val joined = try {
                client.joinKaraokeRoom(
                    roomId = created.room.roomId,
                    token = created.hostToken,
                    role = "host",
                    nickname = hostName,
                )
            } catch (e: CancellationException) {
                closeRoomQuietly(created.room.roomId, created.hostToken)
                throw e
            } catch (e: Exception) {
                closeRoomQuietly(created.room.roomId, created.hostToken)
                if (gen == generation) {
                    listener.onHostError(
                        "开房失败（host 加入）：${e.message ?: "服务端无响应"}",
                        fatal = true,
                    )
                }
                return@launch
            }
            if (gen != generation || closed) {
                // 开房途中已被关房：关掉刚建的房，不进轮询。
                closeRoomQuietly(created.room.roomId, created.hostToken)
                return@launch
            }
            roomId = created.room.roomId
            hostToken = created.hostToken
            memberToken = joined.memberToken
            memberId = joined.member.memberId
            since = 0
            knownMemberIds = joined.room.members.map { it.memberId }.toSet()
            listener.onRoomReady(created, joined.room.members)
            pollLoop(gen)
        }
    }

    /**
     * 关房：停轮询 + DELETE 房间（尽力而为，失败不重试——
     * 服务端房间有 TTL 过期兜底）。可重复调用。
     */
    fun close() {
        generation++
        closed = true
        job?.cancel()
        job = null
        val id = roomId
        val token = hostToken
        roomId = null
        hostToken = null
        memberToken = null
        memberId = null
        knownMemberIds = emptySet()
        if (id != null && token != null) closeRoomQuietly(id, token)
    }

    /**
     * 定向回点歌 ack（protocol queue ack 形状）：
     * status 为 queued/duplicate/rejected。发送失败（客人已
     * 离开 404 等）返回 false 不抛错，队列状态以 state 广播为准。
     */
    suspend fun sendQueueAck(
        toMemberId: String,
        requestId: String,
        status: String,
        itemId: String? = null,
        message: String? = null,
    ): Boolean {
        val payload = JSONObject()
            .put("action", "ack")
            .put("requestId", requestId.take(128))
            .put("status", status)
        itemId?.takeIf { it.isNotBlank() }?.let {
            payload.put("itemId", it.take(256))
        }
        message?.takeIf { it.isNotBlank() }?.let {
            payload.put("message", it.take(200))
        }
        return postQueueSignal(toMemberId, payload)
    }

    /**
     * 广播/定向队列全量 state（protocol queue state 形状）：
     * items 须为严格对齐 KaraokeQueueItem 的 JSONArray
     * （手机页坏项整包拒绝，组装责任在 ViewModel）；
     * to="*" 广播全部客人，定向 memberId 用于拒绝操作后
     * 给单个客人重播校准。currentId 无当前曲时省略。
     */
    suspend fun sendQueueState(
        items: JSONArray,
        currentId: String?,
        to: String = "*",
    ): Boolean {
        val payload = JSONObject()
            .put("action", "state")
            .put("items", items)
        currentId?.takeIf { it.isNotBlank() }?.let {
            payload.put("currentId", it.take(256))
        }
        return postQueueSignal(to, payload)
    }

    /**
     * 定向回 WebRTC 信令（answer/ice/bye，payload 契约见
     * docs/wireless-mic.md 第八节）：to 为 mic 的 memberId。
     * 发送失败返回 false 不抛错（客人已离开等），
     * 调用方串行化发送保证 answer/ice 顺序。
     */
    suspend fun sendRtcSignal(
        toMemberId: String,
        type: String,
        payload: JSONObject,
    ): Boolean = postSignal(toMemberId, type, payload)

    private suspend fun postQueueSignal(
        to: String,
        payload: JSONObject,
    ): Boolean = postSignal(to, "queue", payload)

    private suspend fun postSignal(
        to: String,
        type: String,
        payload: JSONObject,
    ): Boolean {
        val id = roomId ?: return false
        val token = memberToken ?: return false
        return try {
            client.postKaraokeSignal(id, token, to, type, payload)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /**
     * 轮询循环：500ms 一轮收信分发；每约 5s 查房比对成员；
     * 410/404/401 判定房间失效停会话；其余错误指数退避
     * （500ms 起翻倍、上限 5s），持续失败节流通知。
     */
    private suspend fun pollLoop(gen: Int) {
        var backoffMs = POLL_INTERVAL_MS
        var errorStreak = 0
        var lastMemberCheckMs = System.currentTimeMillis()
        while (gen == generation && !closed) {
            val id = roomId ?: return
            val token = memberToken ?: return
            try {
                val result = client.pollKaraokeSignals(id, token, since)
                if (gen != generation || closed) return
                if (result.truncated) listener.onSignalsTruncated()
                // 先推进游标再分发：分发回调抛错不重复投递。
                since = maxOf(since, result.nextSince)
                for (signal in result.signals) {
                    if (gen != generation || closed) return
                    dispatch(signal.type, signal.payload,
                        signal.from, signal.fromNickname, signal.fromRole)
                }
                errorStreak = 0
                backoffMs = POLL_INTERVAL_MS

                val nowMs = System.currentTimeMillis()
                if (nowMs - lastMemberCheckMs >= MEMBER_CHECK_INTERVAL_MS) {
                    lastMemberCheckMs = nowMs
                    checkMembers(gen, id, token)
                    if (gen != generation || closed) return
                }
                delay(POLL_INTERVAL_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ServerException) {
                if (gen != generation || closed) return
                when (e.httpStatus) {
                    410 -> return roomInvalid("扫码房间已过期，请重新开房")
                    404 -> return roomInvalid("扫码房间不存在（已关闭），请重新开房")
                    401 -> return roomInvalid("扫码房间成员凭据失效，请重新开房")
                    else -> {
                        errorStreak++
                        notifyTransient(e, errorStreak)
                        delay(backoffMs)
                        backoffMs = minOf(backoffMs * 2, MAX_BACKOFF_MS)
                    }
                }
            } catch (e: Exception) {
                if (gen != generation || closed) return
                errorStreak++
                notifyTransient(e, errorStreak)
                delay(backoffMs)
                backoffMs = minOf(backoffMs * 2, MAX_BACKOFF_MS)
            }
        }
    }

    private fun dispatch(
        type: String,
        payload: JSONObject?,
        fromMemberId: String,
        fromNickname: String,
        fromRole: String,
    ) {
        when (type) {
            "queue" -> payload?.let {
                listener.onQueueSignal(it, fromMemberId, fromNickname)
            }
            "offer", "answer", "ice", "bye" -> listener.onRtcSignal(
                type, payload, fromMemberId, fromNickname, fromRole)
            // 未知类型忽略（服务端已限定五种，容错未来扩展）。
        }
    }

    /** 查房比对成员集合；查房失败不判失效（轮询才是失效判定源）。 */
    private suspend fun checkMembers(gen: Int, roomId: String, token: String) {
        val room = try {
            client.getKaraokeRoom(roomId, token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (gen != generation || closed) return
        val ids = room.members.map { it.memberId }.toSet()
        if (ids == knownMemberIds) return
        val joined = room.members.filter {
            it.memberId !in knownMemberIds && it.memberId != memberId
        }
        knownMemberIds = ids
        listener.onMembersChanged(room.members, joined)
    }

    private fun roomInvalid(message: String) {
        // 房间已失效：清会话凭据（不 DELETE，房已不存在/过期），
        // 通知 ViewModel 清 host UI 状态。
        closed = true
        roomId = null
        hostToken = null
        memberToken = null
        memberId = null
        knownMemberIds = emptySet()
        listener.onRoomInvalid(message)
    }

    private fun notifyTransient(e: Exception, streak: Int) {
        // 连续失败 3 次起通知，之后约每 20 次（退避上限 5s
        // 约 100s）再提醒，避免提示行刷屏。
        if (streak == 3 || (streak > 3 && streak % 20 == 0)) {
            listener.onHostError(
                "扫码信令连接异常，正在重试：${e.message ?: "网络不可达"}",
                fatal = false,
            )
        }
    }

    private fun closeRoomQuietly(roomId: String, hostToken: String) {
        // 内部 IO scope：外部 scope（viewModelScope/appScope）
        // 已取消时关房请求仍能发出；失败静默（TTL 兜底）。
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { client.closeKaraokeRoom(roomId, hostToken) }
        }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 500L
        private const val MEMBER_CHECK_INTERVAL_MS = 5_000L
        private const val MAX_BACKOFF_MS = 5_000L
    }
}
