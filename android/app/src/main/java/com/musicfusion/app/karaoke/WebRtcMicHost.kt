package com.musicfusion.app.karaoke

import android.content.Context
import org.json.JSONObject
import org.webrtc.AudioTrack
import org.webrtc.AudioTrackSink
import org.webrtc.CandidatePairChangeEvent
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.IceCandidateErrorEvent
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 三期 K 歌手机无线麦 Android host 本体（静态代码，未编译/未真机验证）：
 * 按 docs/wireless-mic.md 第八节契约接手机页 /karaoke/mic 的
 * offer/ice/bye（经 KaraokeHostClient.onRtcSignal 转入），
 * 每 memberId 一条 PeerConnection，回 answer/ice 定向该 memberId；
 * 同 member 新 offer = 手机点重新连接，关旧 PC 以新 offer 重建；
 * ice 在 remoteDescription 就绪前缓冲、就绪后 flush；bye 关该路 PC。
 * iceServers 为空（同局域网 host candidate 直连，与手机页默认一致，
 * 跨网段 STUN/TURN 未接）。
 *
 * 音频通路：远端 AudioTrack 挂 AudioTrackSink 旁路 tap，
 * PCM16 交织帧下混单声道 float，按 MicCapture 同口径
 * （帧长 4096 / hop 2048）切帧：hop 帧经 onPcmFrame 喂录音
 * （KaraokeRecorder.onVocalPcm，多路同时间戳在离线混音时叠加），
 * 4096 窗经 PitchDetector 产 PitchPoint 喂打分
 * （KaraokeViewModel.onSungPitchPoint）。打分管线只有一条，
 * 多路时只有最早接入且仍在线的一路产音高点（主唱路），
 * 其余路只进录音混音，状态回调明示路数。
 * 实时出声靠 WebRTC JavaAudioDeviceModule 默认播放通路
 * （远端轨直接播到电视扬声器，与伴奏在系统混音层叠加）；
 * 自研实时混音/混响/啸叫抑制未做，sink 只是旁路 tap 不影响播放，
 * 回声与延迟真机步实测（docs/wireless-mic.md 第六节达标线）。
 *
 * 线程：handleSignal 在信令轮询线程（appScope 主线程）调用；
 * Observer 回调在 WebRTC 信令线程；sink onData 在 WebRTC 音频
 * 线程，只做 PCM 转换与切帧，音高检测丢单线程 executor
 * （忙时跳过该帧，不阻塞音频线程）；onStatus/onSendSignal
 * 回调线程不限，宿主须自行切线程/串行化发送。
 * PeerConnectionFactory 懒创建（首个 offer 才加载 native 库），
 * initialize 进程内只做一次；closeAllSessions 只关各路 PC
 * （关房后重开房复用 factory），dispose 才释放 factory/ADM。
 */

/** 无线麦单路状态阶段（UI 明示用）。 */
enum class WebRtcMicPhase {
    CONNECTING,
    CONNECTED,
    DISCONNECTED,
    FAILED,
    CLOSED,
    REJECTED,
}

/**
 * 无线麦状态回调载荷：label 为可直接展示的一行中文说明
 * （含昵称），activeCount/connectedCount 为当前全部路数。
 */
data class WebRtcMicStatus(
    val memberId: String,
    val nickname: String,
    val phase: WebRtcMicPhase,
    val label: String,
    val activeCount: Int,
    val connectedCount: Int,
)

class WebRtcMicHost(
    context: Context,
    /** 歌曲当前进度 ms（伴奏播放器位置），音高点/录音帧时间轴对齐用。 */
    private val songPositionMs: () -> Long,
    /** 音高点回调（检测 executor 线程），仅主唱路产出。 */
    private val onPitchPoint: (PitchPoint) -> Unit,
    /**
     * PCM 旁路回调（sink 音频线程）：每 hop 一帧 float 单声道
     * 样本 + 帧起始歌曲进度 ms，全部路都喂（录音混音用）。
     */
    private val onPcmFrame: (FloatArray, Long) -> Unit,
    /**
     * 定向信令发送回调（任意线程）：宿主经 KaraokeHostClient
     * .sendRtcSignal 串行发出，type 为 answer/ice/bye。
     */
    private val onSendSignal: (String, String, JSONObject) -> Unit,
    /** 状态回调（任意线程），宿主更新 UI 明示。 */
    private val onStatus: (WebRtcMicStatus) -> Unit,
    /**
     * 无线麦延迟校准偏移 ms：音高点/录音帧时间戳先减此值
     * （docs/wireless-mic.md 第五节，缺省 0，真机测得后注入）。
     */
    private val latencyOffsetMs: Long = 0L,
) {
    private val appContext: Context = context.applicationContext

    private val lock = Any()
    private val sessions = LinkedHashMap<String, Session>()
    /** offer 到达前先到的 ice（host 晚加入合并交付等），按 member 缓冲。 */
    private val pendingIceByMember =
        mutableMapOf<String, MutableList<IceCandidate>>()
    private var nextSessionSeq = 0L

    private val factoryLock = Any()
    private var factory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null

    /** 音高检测单线程 executor（守护线程，不阻塞进程退出）。 */
    private val pitchExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "webrtc-mic-pitch").apply { isDaemon = true }
    }

    val activeCount: Int get() = synchronized(lock) { sessions.size }

    /**
     * 信令入口（KaraokeHostClient.Listener.onRtcSignal 转入）：
     * offer 建连/重建、ice 缓冲或直加、bye 关路；
     * answer 是 host 发出方向，收到忽略。
     */
    fun handleSignal(
        type: String,
        payload: JSONObject?,
        fromMemberId: String,
        fromNickname: String,
        fromRole: String,
    ) {
        if (fromMemberId.isBlank()) return
        when (type) {
            "offer" -> handleOffer(
                payload, fromMemberId, fromNickname, fromRole)
            "ice" -> handleIce(payload, fromMemberId, fromNickname)
            "bye" -> handleBye(payload, fromMemberId, fromNickname)
            else -> Unit
        }
    }

    /**
     * 关闭全部路（关房/房间失效）：reason 非空时返回待发的
     * bye{reason} 列表（memberId -> payload），宿主须在关信令
     * 会话前发出；reason 为 null 只关 PC 不发 bye（房间已失效
     * 时发不出，成员靠服务端心跳超时清理）。
     */
    fun closeAllSessions(
        reason: String?,
    ): List<Pair<String, JSONObject>> {
        val snapshot: List<Session>
        synchronized(lock) {
            snapshot = sessions.values.toList()
            sessions.clear()
            pendingIceByMember.clear()
        }
        snapshot.forEach { closeSession(it) }
        if (snapshot.isNotEmpty()) {
            emitStatus(
                memberId = "",
                nickname = "",
                phase = WebRtcMicPhase.CLOSED,
                label = "无线麦已全部关闭",
            )
        }
        if (reason == null) return emptyList()
        return snapshot.map { session ->
            session.memberId to JSONObject().put("reason", reason)
        }
    }

    /** 释放全部资源（ViewModel 清理时）：关各路 PC + factory/ADM。 */
    fun dispose() {
        closeAllSessions(reason = null)
        synchronized(factoryLock) {
            runCatching { factory?.dispose() }
            factory = null
            runCatching { audioDeviceModule?.release() }
            audioDeviceModule = null
        }
        pitchExecutor.shutdown()
    }

    // ---- offer / ice / bye ----

    private fun handleOffer(
        payload: JSONObject?,
        memberId: String,
        nickname: String,
        role: String,
    ) {
        val who = nickname.ifBlank { "客人" }
        // 只有 mic 角色开麦（点歌 remote 发 offer 视为误用拒绝）；
        // role 为空容错放行（旧服务端/字段缺失时不误杀）。
        if (role.isNotBlank() && role != "mic") {
            emitStatus(
                memberId, who, WebRtcMicPhase.REJECTED,
                "$who 不是麦克风角色，已拒绝无线麦连接",
            )
            return
        }
        val sdp = payload?.optString("sdp").orEmpty()
        if (payload?.optString("type") != "offer" || sdp.isBlank()) {
            emitStatus(
                memberId, who, WebRtcMicPhase.FAILED,
                "$who 的无线麦 offer 无效（缺 SDP）",
            )
            return
        }
        val peerFactory = ensureFactory()
        if (peerFactory == null) {
            emitStatus(
                memberId, who, WebRtcMicPhase.FAILED,
                "无线麦引擎初始化失败（native 库加载失败？），" +
                    "请改用 USB 麦",
            )
            return
        }

        // 同 member 新 offer 重建：先摘下旧会话并关 PC，
        // 其未应用的缓冲 ice 随旧会话丢弃；无旧会话时
        // offer 前缓冲的 ice 保留给新会话 flush。
        val existing: Session?
        val bufferedIce: List<IceCandidate>
        synchronized(lock) {
            existing = sessions.remove(memberId)
            bufferedIce = if (existing == null) {
                pendingIceByMember.remove(memberId).orEmpty()
            } else {
                pendingIceByMember.remove(memberId)
                emptyList()
            }
            if (existing == null && sessions.size >= MAX_MICS) {
                emitStatusLocked(
                    memberId, who, WebRtcMicPhase.REJECTED,
                    "无线麦已满 $MAX_MICS 路，$who 无法加入",
                )
                return
            }
        }
        existing?.let { closeSession(it) }

        val session = Session(
            memberId = memberId,
            nickname = who,
            seq = synchronized(lock) { ++nextSessionSeq },
        )
        session.pendingIce.addAll(bufferedIce)
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            // 低延迟倾向：抖动缓冲快速加速追赶（真机调参项）。
            audioJitterBufferFastAccelerate = true
        }
        val peerConnection = try {
            peerFactory.createPeerConnection(config, observerOf(session))
        } catch (e: Exception) {
            null
        }
        if (peerConnection == null) {
            emitStatus(
                memberId, who, WebRtcMicPhase.FAILED,
                "$who 的无线麦连接创建失败",
            )
            return
        }
        session.peerConnection = peerConnection
        // 纯接收：不采集本机麦（USB 麦走 MicCapture 独立通路），
        // 远端音频播放开启（ADM 默认通路出声）。
        runCatching { peerConnection.setAudioRecording(false) }
        runCatching { peerConnection.setAudioPlayout(true) }
        synchronized(lock) { sessions[memberId] = session }
        emitStatus(
            memberId, who, WebRtcMicPhase.CONNECTING,
            if (existing != null) "$who 正在重新连接无线麦…"
            else "$who 正在连接无线麦…",
        )

        peerConnection.setRemoteDescription(
            object : SdpObserver {
                override fun onSetSuccess() {
                    if (!isCurrent(session)) return
                    val toFlush: List<IceCandidate>
                    synchronized(session.iceLock) {
                        session.remoteDescriptionSet = true
                        toFlush = session.pendingIce.toList()
                        session.pendingIce.clear()
                    }
                    toFlush.forEach { candidate ->
                        runCatching {
                            peerConnection.addIceCandidate(candidate)
                        }
                    }
                    // 已有远端轨（onTrack 可能先于此回调）补挂 sink。
                    runCatching {
                        peerConnection.receivers.forEach { receiver ->
                            (receiver.track() as? AudioTrack)?.let {
                                attachSink(session, it)
                            }
                        }
                    }
                    createAndSendAnswer(session, peerConnection)
                }

                override fun onSetFailure(error: String?) {
                    if (!isCurrent(session)) return
                    emitStatus(
                        memberId, who, WebRtcMicPhase.FAILED,
                        "$who 的无线麦 offer 处理失败：${error ?: "未知错误"}",
                    )
                    removeAndClose(session)
                }

                override fun onCreateSuccess(description: SessionDescription?) =
                    Unit

                override fun onCreateFailure(error: String?) = Unit
            },
            SessionDescription(SessionDescription.Type.OFFER, sdp),
        )
    }

    private fun createAndSendAnswer(
        session: Session,
        peerConnection: PeerConnection,
    ) {
        // 空约束：unified plan 下 answer 方向由 offer 的
        // sendonly 音频 m-line 协商为 recvonly，不加 legacy 约束。
        peerConnection.createAnswer(
            object : SdpObserver {
                override fun onCreateSuccess(
                    description: SessionDescription?,
                ) {
                    if (!isCurrent(session) || description == null) return
                    peerConnection.setLocalDescription(
                        object : SdpObserver {
                            override fun onSetSuccess() {
                                if (!isCurrent(session)) return
                                // setLocal 成功后再发 answer，
                                // 本地 ICE 收集随之开始逐条回调。
                                onSendSignal(
                                    session.memberId,
                                    "answer",
                                    JSONObject()
                                        .put(
                                            "type",
                                            description.type
                                                .canonicalForm(),
                                        )
                                        .put("sdp", description.description),
                                )
                            }

                            override fun onSetFailure(error: String?) {
                                if (!isCurrent(session)) return
                                emitStatus(
                                    session.memberId, session.nickname,
                                    WebRtcMicPhase.FAILED,
                                    "${session.nickname} 的无线麦" +
                                        "应答设置失败：${error ?: "未知错误"}",
                                )
                                removeAndClose(session)
                            }

                            override fun onCreateSuccess(
                                desc: SessionDescription?,
                            ) = Unit

                            override fun onCreateFailure(error: String?) =
                                Unit
                        },
                        description,
                    )
                }

                override fun onCreateFailure(error: String?) {
                    if (!isCurrent(session)) return
                    emitStatus(
                        session.memberId, session.nickname,
                        WebRtcMicPhase.FAILED,
                        "${session.nickname} 的无线麦应答生成失败：" +
                            (error ?: "未知错误"),
                    )
                    removeAndClose(session)
                }

                override fun onSetSuccess() = Unit
                override fun onSetFailure(error: String?) = Unit
            },
            MediaConstraints(),
        )
    }

    private fun handleIce(
        payload: JSONObject?,
        memberId: String,
        nickname: String,
    ) {
        // 扁平形状 {candidate, sdpMid, sdpMLineIndex,
        // usernameFragment}；candidate 为 null/空 = 收集结束，
        // host 侧无需动作（addIceCandidate 不需要结束标记）。
        val candidateSdp = payload?.optString("candidate").orEmpty()
        if (candidateSdp.isBlank()) return
        val sdpMid = payload?.optString("sdpMid").orEmpty()
        val sdpMLineIndex = payload?.optInt("sdpMLineIndex", -1) ?: -1
        // Android IceCandidate 需 sdpMid；手机页 toJSON 正常带
        // mid，缺失时以 m-line 序号字符串兜底，两者都缺则丢弃。
        val effectiveMid = when {
            sdpMid.isNotBlank() -> sdpMid
            sdpMLineIndex >= 0 -> sdpMLineIndex.toString()
            else -> return
        }
        val candidate = IceCandidate(
            effectiveMid, sdpMLineIndex.coerceAtLeast(0), candidateSdp)
        val session = synchronized(lock) { sessions[memberId] }
        if (session == null) {
            // offer 未到先缓冲（上限防信箱垃圾撑爆内存）。
            synchronized(lock) {
                val list = pendingIceByMember.getOrPut(memberId) {
                    mutableListOf()
                }
                if (list.size < MAX_BUFFERED_ICE) list += candidate
            }
            return
        }
        val ready: Boolean
        synchronized(session.iceLock) {
            ready = session.remoteDescriptionSet
            if (!ready && session.pendingIce.size < MAX_BUFFERED_ICE) {
                session.pendingIce += candidate
            }
        }
        if (ready && !session.closed) {
            runCatching {
                session.peerConnection?.addIceCandidate(candidate)
            }
        }
    }

    private fun handleBye(
        payload: JSONObject?,
        memberId: String,
        nickname: String,
    ) {
        val session: Session?
        synchronized(lock) {
            session = sessions.remove(memberId)
            pendingIceByMember.remove(memberId)
        }
        session?.let { closeSession(it) }
        val who = session?.nickname ?: nickname.ifBlank { "客人" }
        val reason = payload?.optString("reason").orEmpty()
        emitStatus(
            memberId, who, WebRtcMicPhase.CLOSED,
            if (reason == "pagehide") "$who 的无线麦页面已关闭"
            else "$who 已挂断无线麦",
        )
    }

    // ---- PeerConnection Observer ----

    private fun observerOf(session: Session): PeerConnection.Observer =
        object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate == null || !isCurrent(session)) return
                // 扁平形状与手机页 toJSON 对齐；Android 候选无
                // usernameFragment，置 null（页面侧 || undefined）。
                onSendSignal(
                    session.memberId,
                    "ice",
                    JSONObject()
                        .put("candidate", candidate.sdp)
                        .put("sdpMid", candidate.sdpMid ?: JSONObject.NULL)
                        .put("sdpMLineIndex", candidate.sdpMLineIndex)
                        .put("usernameFragment", JSONObject.NULL),
                )
            }

            override fun onIceGatheringChange(
                state: PeerConnection.IceGatheringState?,
            ) {
                if (state != PeerConnection.IceGatheringState.COMPLETE) {
                    return
                }
                if (!isCurrent(session)) return
                if (!session.endOfCandidatesSent.compareAndSet(
                        false, true)
                ) {
                    return
                }
                // 收集结束标记（契约形状，candidate 为 null）。
                onSendSignal(
                    session.memberId,
                    "ice",
                    JSONObject()
                        .put("candidate", JSONObject.NULL)
                        .put("sdpMid", JSONObject.NULL)
                        .put("sdpMLineIndex", JSONObject.NULL)
                        .put("usernameFragment", JSONObject.NULL),
                )
            }

            override fun onIceConnectionChange(
                state: PeerConnection.IceConnectionState?,
            ) {
                if (!isCurrent(session)) return
                when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> {
                        val firstConnect = !session.connected
                        session.connected = true
                        if (firstConnect) {
                            emitStatus(
                                session.memberId, session.nickname,
                                WebRtcMicPhase.CONNECTED,
                                "${session.nickname} 的无线麦已连接",
                            )
                        }
                    }
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        session.connected = false
                        emitStatus(
                            session.memberId, session.nickname,
                            WebRtcMicPhase.DISCONNECTED,
                            "${session.nickname} 的无线麦连接中断，" +
                                "等待恢复或手机重连",
                        )
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        // 不主动关 PC：手机点重新连接发新 offer
                        // 时同 member 重建，bye/关房亦可清理。
                        session.connected = false
                        emitStatus(
                            session.memberId, session.nickname,
                            WebRtcMicPhase.FAILED,
                            "${session.nickname} 的无线麦连接失败，" +
                                "请在手机上点重新连接",
                        )
                    }
                    PeerConnection.IceConnectionState.CLOSED -> {
                        removeAndClose(session)
                    }
                    else -> Unit
                }
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                if (!isCurrent(session)) return
                (transceiver?.receiver?.track() as? AudioTrack)?.let {
                    attachSink(session, it)
                }
            }

            override fun onAddTrack(
                receiver: RtpReceiver?,
                mediaStreams: Array<MediaStream>?,
            ) {
                // unified plan 下与 onTrack 可能重复触发，
                // attachSink 按轨 id 去重。
                if (!isCurrent(session)) return
                (receiver?.track() as? AudioTrack)?.let {
                    attachSink(session, it)
                }
            }

            override fun onRemoveTrack(receiver: RtpReceiver?) = Unit
            override fun onSignalingChange(
                state: PeerConnection.SignalingState?,
            ) = Unit

            override fun onStandardizedIceConnectionChange(
                state: PeerConnection.IceConnectionState?,
            ) = Unit

            override fun onConnectionChange(
                state: PeerConnection.PeerConnectionState?,
            ) = Unit

            override fun onIceConnectionReceivingChange(
                receiving: Boolean,
            ) = Unit

            override fun onIceCandidateError(
                event: IceCandidateErrorEvent?,
            ) = Unit

            override fun onIceCandidatesRemoved(
                candidates: Array<IceCandidate>?,
            ) = Unit

            override fun onSelectedCandidatePairChanged(
                event: CandidatePairChangeEvent?,
            ) = Unit

            override fun onAddStream(stream: MediaStream?) = Unit
            override fun onRemoveStream(stream: MediaStream?) = Unit
            override fun onDataChannel(channel: DataChannel?) = Unit
            override fun onRenegotiationNeeded() = Unit
        }

    // ---- 远端音频 tap ----

    private fun attachSink(session: Session, track: AudioTrack) {
        val trackId = runCatching { track.id() }.getOrNull() ?: return
        synchronized(session.trackLock) {
            if (session.tracks.containsKey(trackId)) return
            session.tracks[trackId] = track
        }
        runCatching { track.setEnabled(true) }
        runCatching { track.setVolume(1.0) }
        runCatching { track.addSink(session.sink) }
    }

    /**
     * sink 帧转单声道 float 并切帧（音频线程）：
     * PCM16 交织（小端）下混声道、/32768 归一化；
     * 累满 hop 发 onPcmFrame，4096 窗满且为主唱路时
     * 丢 executor 做音高检测（忙则跳帧）。
     */
    private fun onSinkData(
        session: Session,
        audioData: ByteBuffer,
        bitsPerSample: Int,
        sampleRate: Int,
        numberOfChannels: Int,
        numberOfFrames: Int,
    ) {
        if (session.closed || bitsPerSample != 16 ||
            sampleRate <= 0 || numberOfChannels <= 0 ||
            numberOfFrames <= 0
        ) {
            return
        }
        val buffer = audioData.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val frames = minOf(
            numberOfFrames,
            buffer.remaining() / (2 * numberOfChannels),
        )
        if (frames <= 0) return
        val mono = FloatArray(frames)
        for (i in 0 until frames) {
            var sum = 0
            for (channel in 0 until numberOfChannels) {
                sum += buffer.short.toInt()
            }
            mono[i] = sum.toFloat() / numberOfChannels / 32768f
        }
        appendPcm(session, mono, sampleRate)
    }

    private fun appendPcm(
        session: Session,
        samples: FloatArray,
        sampleRate: Int,
    ) {
        // 切帧输出收集后在锁外回调，避免回调重入堵音频线程。
        val hopFrames = mutableListOf<FloatArray>()
        var pitchFrame: FloatArray? = null
        synchronized(session.pcmLock) {
            if (session.pcmSampleRate != sampleRate) {
                // 采样率变化（重协商等）重置切帧缓冲防错位。
                session.pcmSampleRate = sampleRate
                session.hopFilled = 0
                session.ringFilled = 0
            }
            var offset = 0
            while (offset < samples.size) {
                val take = minOf(
                    HOP_SIZE - session.hopFilled, samples.size - offset)
                System.arraycopy(
                    samples, offset,
                    session.hopBuffer, session.hopFilled, take,
                )
                session.hopFilled += take
                offset += take
                if (session.hopFilled == HOP_SIZE) {
                    session.hopFilled = 0
                    val hop = session.hopBuffer.copyOf()
                    hopFrames += hop
                    // 4096 滑动窗：满后每 hop 左移 hop 再补入。
                    if (session.ringFilled + HOP_SIZE <= FRAME_SIZE) {
                        System.arraycopy(
                            hop, 0, session.ring, session.ringFilled,
                            HOP_SIZE,
                        )
                        session.ringFilled += HOP_SIZE
                    } else {
                        val shift =
                            session.ringFilled + HOP_SIZE - FRAME_SIZE
                        System.arraycopy(
                            session.ring, shift, session.ring, 0,
                            session.ringFilled - shift,
                        )
                        session.ringFilled -= shift
                        System.arraycopy(
                            hop, 0, session.ring, session.ringFilled,
                            HOP_SIZE,
                        )
                        session.ringFilled += HOP_SIZE
                    }
                    if (session.ringFilled == FRAME_SIZE) {
                        pitchFrame = session.ring.copyOf()
                    }
                }
            }
        }
        val hopDurationMs = HOP_SIZE * 1000L / sampleRate
        hopFrames.forEachIndexed { index, hop ->
            // 帧起始进度：现读进度减本批剩余时长与延迟校准。
            val startMs = (songPositionMs() - latencyOffsetMs -
                hopDurationMs * (hopFrames.size - index))
                .coerceAtLeast(0)
            onPcmFrame(hop, startMs)
        }
        val frame = pitchFrame ?: return
        if (!isPrimary(session)) return
        if (!session.pitchBusy.compareAndSet(false, true)) return
        val halfFrameMs = FRAME_SIZE * 1000L / sampleRate / 2
        pitchExecutor.execute {
            try {
                if (session.closed) return@execute
                val estimate = PitchDetector.estimatePitch(frame, sampleRate)
                val timeMs = (songPositionMs() - latencyOffsetMs -
                    halfFrameMs).coerceAtLeast(0)
                onPitchPoint(
                    if (estimate == null) {
                        PitchPoint(timeMs = timeMs, voiced = false)
                    } else {
                        PitchPoint(
                            timeMs = timeMs,
                            hz = estimate.hz,
                            confidence = estimate.clarity,
                            voiced = true,
                        )
                    },
                )
            } finally {
                session.pitchBusy.set(false)
            }
        }
    }

    /** 主唱路 = 最早接入且仍在会话表中的一路（打分只吃一路）。 */
    private fun isPrimary(session: Session): Boolean =
        synchronized(lock) {
            sessions.values.minByOrNull { it.seq } === session
        }

    // ---- 会话管理 ----

    private fun isCurrent(session: Session): Boolean =
        !session.closed && synchronized(lock) {
            sessions[session.memberId] === session
        }

    private fun removeAndClose(session: Session) {
        synchronized(lock) {
            if (sessions[session.memberId] === session) {
                sessions.remove(session.memberId)
            }
        }
        closeSession(session)
    }

    private fun closeSession(session: Session) {
        if (session.closed) return
        session.closed = true
        session.connected = false
        val tracks: List<AudioTrack>
        synchronized(session.trackLock) {
            tracks = session.tracks.values.toList()
            session.tracks.clear()
        }
        tracks.forEach { track ->
            runCatching { track.removeSink(session.sink) }
        }
        // 远端轨归 PC 所有，只摘 sink 不 dispose 轨本身。
        runCatching { session.peerConnection?.close() }
        runCatching { session.peerConnection?.dispose() }
        session.peerConnection = null
    }

    private fun emitStatus(
        memberId: String,
        nickname: String,
        phase: WebRtcMicPhase,
        label: String,
    ) {
        val active: Int
        val connected: Int
        synchronized(lock) {
            active = sessions.size
            connected = sessions.values.count { it.connected }
        }
        onStatus(
            WebRtcMicStatus(
                memberId = memberId,
                nickname = nickname,
                phase = phase,
                label = label,
                activeCount = active,
                connectedCount = connected,
            ),
        )
    }

    /** 已持有 lock 时的状态回调（路数现算，避免重复加锁）。 */
    private fun emitStatusLocked(
        memberId: String,
        nickname: String,
        phase: WebRtcMicPhase,
        label: String,
    ) {
        onStatus(
            WebRtcMicStatus(
                memberId = memberId,
                nickname = nickname,
                phase = phase,
                label = label,
                activeCount = sessions.size,
                connectedCount = sessions.values.count { it.connected },
            ),
        )
    }

    // ---- factory ----

    private fun ensureFactory(): PeerConnectionFactory? {
        factory?.let { return it }
        synchronized(factoryLock) {
            factory?.let { return it }
            // native 库加载失败（ABI 不符等）返回 null 明示，
            // 不让 UnsatisfiedLinkError 崩掉 K 歌页。
            return runCatching {
                ensureInitialized(appContext)
                val adm = JavaAudioDeviceModule.builder(appContext)
                    // 48k 与 MicCapture/KaraokeRecorder 口径对齐，
                    // sink 帧采样率随之稳定（设备原生率不同由
                    // WebRTC ADM 重采样，真机验证）。
                    .setInputSampleRate(SAMPLE_RATE)
                    .setOutputSampleRate(SAMPLE_RATE)
                    // host 不采集本机麦，硬件 AEC/NS 无对象，
                    // 关掉避免 ADM 抢占音频路由；手机侧 AEC
                    // 由浏览器 getUserMedia 约束负责。
                    .setUseHardwareAcousticEchoCanceler(false)
                    .setUseHardwareNoiseSuppressor(false)
                    .setUseStereoInput(false)
                    .setUseLowLatency(true)
                    .createAudioDeviceModule()
                audioDeviceModule = adm
                PeerConnectionFactory.builder()
                    .setAudioDeviceModule(adm)
                    .createPeerConnectionFactory()
                    .also { factory = it }
            }.getOrNull()
        }
    }

    /** 单路会话状态（PC + 缓冲 + 切帧缓冲）。 */
    private inner class Session(
        val memberId: String,
        val nickname: String,
        val seq: Long,
    ) {
        @Volatile var peerConnection: PeerConnection? = null
        @Volatile var closed = false
        @Volatile var connected = false

        val iceLock = Any()
        var remoteDescriptionSet = false
        val pendingIce = mutableListOf<IceCandidate>()
        val endOfCandidatesSent = AtomicBoolean(false)

        val trackLock = Any()
        val tracks = mutableMapOf<String, AudioTrack>()

        val pcmLock = Any()
        var pcmSampleRate = 0
        val hopBuffer = FloatArray(HOP_SIZE)
        var hopFilled = 0
        val ring = FloatArray(FRAME_SIZE)
        var ringFilled = 0
        val pitchBusy = AtomicBoolean(false)

        val sink: AudioTrackSink = object : AudioTrackSink {
            override fun onData(
                audioData: ByteBuffer,
                bitsPerSample: Int,
                sampleRate: Int,
                numberOfChannels: Int,
                numberOfFrames: Int,
                timestamp: Long,
            ) {
                onSinkData(
                    this@Session, audioData, bitsPerSample,
                    sampleRate, numberOfChannels, numberOfFrames,
                )
            }
        }
    }

    companion object {
        /** 与服务端 mic 上限一致（signaling.ts 满 8 路 409）。 */
        private const val MAX_MICS = 8
        private const val MAX_BUFFERED_ICE = 100
        private const val SAMPLE_RATE = 48_000
        /** 与 MicCapture 同口径：4096 窗 / 2048 hop。 */
        private const val FRAME_SIZE = 4096
        private const val HOP_SIZE = 2048

        private val initLock = Any()
        @Volatile private var initialized = false

        /** PeerConnectionFactory.initialize 进程内只做一次。 */
        private fun ensureInitialized(context: Context) {
            if (initialized) return
            synchronized(initLock) {
                if (initialized) return
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions
                        .builder(context)
                        .createInitializationOptions(),
                )
                initialized = true
            }
        }
    }
}
