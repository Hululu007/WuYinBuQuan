package com.musicfusion.app.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import android.net.Uri
import com.musicfusion.app.radio.RadioPlayer

/** fix204 五模式媒体会话：当前出声模式接管锁屏/通知栏。 */
enum class PlaybackSessionMode { SONG, MV, KARAOKE, RADIO, PERFORMANCE }

/**
 * fix77 后台保活：Media3 1.5.1 [MediaSessionService] 前台服务。
 *
 * 职责只有三件：挂媒体通知进前台保活、把 [PlaybackQueue.player]
 * 以 MediaSession 暴露给系统（通知栏/锁屏/蓝牙/耳机线控）、
 * 把会话的上/下一首命令转发回队列的换源语义。播放器本体与
 * 队列仍归 [PlaybackQueue] 所有，服务不创建/不释放播放器。
 *
 * 装配方式（AppContainer 不感知本服务）：[PlaybackQueue] init 时
 * [attach] 把自己登记到 companion 桥接，起播成功 / togglePlay
 * 恢复播放时经 [ensureStarted] 启动本服务，onGetSession 再从
 * 桥接取队列建会话。进程被杀后系统若单独拉起本服务（媒体按钮
 * 恢复等），桥接为空、onGetSession 返回 null，服务无会话可挂
 * 会自行停下——冷启动恢复播放不在本包范围。
 *
 * 通知权限：POST_NOTIFICATIONS 已在 Manifest 声明，fix245
 * 起首次有当前曲时运行时申请一次；未授权时 Android 13+
 * 通知不展示、后台保活易被回收，故必须申请。
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private var sessionQueue: PlaybackQueue? = null
    private var wrappers =
        mutableMapOf<PlaybackSessionMode, ForwardingPlayer>()
    private var wrapperOwners =
        mutableMapOf<PlaybackSessionMode, Any>()

    override fun onCreate() {
        super.onCreate()
        instance = this
        // startForegroundService 拉起时没有控制器连接，
        // 只靠 onGetSession 懒建会话不会挂媒体通知进前台，
        // 会触发 FGS 未及时 startForeground 被系统杀；
        // 故 onCreate 即建会话并 addSession，库据此自动
        // 展示媒体通知并 startForeground 保活。
        if (ensureSession() == null) stopSelf()
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo,
    ): MediaSession? = ensureSession()

    private fun ensureSession(): MediaSession? {
        val queue = attachedQueue ?: return null
        // 同一队列复用已建会话；队列实例换了（理论上单例不会，
        // 防御性处理）则释放旧会话按新队列重建，避免会话还
        // 包装着旧队列的已释放播放器。
        session?.let { existing ->
            if (sessionQueue === queue) return existing
            existing.release()
            session = null
            sessionQueue = null
        }
        // 队列是归并曲目 + 换源语义，ExoPlayer 里只有一个
        // MediaItem，原生命令集没有上/下一首；ForwardingPlayer
        // 声明 COMMAND_SEEK_TO_NEXT/PREVIOUS 并把 seekToNext/
        // Previous 转发 queue.next()/previous()，通知栏与锁屏
        // 才会出现上/下一首按钮且走换源逻辑而非 ExoPlayer
        // 内部的单曲 seek。isCommandAvailable 与
        // getAvailableCommands 都要补：前者默认转发被包装者，
        // 只补后者时会话侧命令可用性判断仍为不可用。
        val builder = MediaSession.Builder(this, wrapperFor(queue))
        // 点通知回到 App（启动 Intent，包名以运行时为准，
        // 不硬编码 applicationId）。
        sessionActivityPendingIntent()?.let { builder.setSessionActivity(it) }
        return builder.build().also {
            session = it
            sessionQueue = queue
            addSession(it)
        }
    }

    /**
     * fix204 会话播放器选择（五模式统一）：当前出声模式接管
     * 媒体会话，锁屏/通知栏标题/歌手或台名/封面/进度/播放
     * 状态与胶囊同源，切换不残留上一模式。听歌/MV 上/下一首
     * 转发队列换源；K歌播放暂停双轨同控；电台播放走 toggle
     * （直播续播跳直播边缘）；演奏无独立播放器，挂歌曲播放器
     * 但元数据覆盖为演奏曲目（暂停态与胶囊一致）。
     */
    private fun wrapperFor(queue: PlaybackQueue): ForwardingPlayer {
        val mode = sessionMode
        val delegate: Player = when (mode) {
            PlaybackSessionMode.MV -> attachedMvPlayer?.player ?: queue.player
            PlaybackSessionMode.KARAOKE ->
                attachedKaraokePlayer?.sessionPlayer ?: queue.player
            PlaybackSessionMode.RADIO ->
                attachedRadioPlayer?.sessionPlayer ?: queue.player
            PlaybackSessionMode.SONG, PlaybackSessionMode.PERFORMANCE -> queue.player
        }
        wrappers[mode]?.let {
            if (wrapperOwners[mode] === delegate) return it
        }
        val queueNextPrev = mode == PlaybackSessionMode.SONG ||
            mode == PlaybackSessionMode.MV
        val wrapper = object : ForwardingPlayer(delegate) {
            override fun getAvailableCommands(): Player.Commands =
                if (queueNextPrev) super.getAvailableCommands()
                    .buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .build()
                else super.getAvailableCommands()

            override fun isCommandAvailable(command: Int): Boolean =
                (queueNextPrev &&
                    (command == Player.COMMAND_SEEK_TO_NEXT ||
                        command == Player.COMMAND_SEEK_TO_PREVIOUS)) ||
                    super.isCommandAvailable(command)

            override fun seekToNext() =
                if (queueNextPrev) queue.next() else super.seekToNext()
            override fun seekToPrevious() =
                if (queueNextPrev) queue.previous()
                else super.seekToPrevious()
            override fun seekToNextMediaItem() =
                if (queueNextPrev) queue.next()
                else super.seekToNextMediaItem()
            override fun seekToPreviousMediaItem() =
                if (queueNextPrev) queue.previous()
                else super.seekToPreviousMediaItem()

            override fun play() {
                when (mode) {
                    PlaybackSessionMode.KARAOKE ->
                        attachedKaraokePlayer?.play() ?: super.play()
                    PlaybackSessionMode.RADIO -> {
                        val radio = attachedRadioPlayer
                        if (radio != null && !radio.isPlaying) {
                            radio.toggle()
                        } else super.play()
                    }
                    else -> super.play()
                }
            }

            override fun pause() {
                when (mode) {
                    PlaybackSessionMode.KARAOKE ->
                        attachedKaraokePlayer?.pause() ?: super.pause()
                    else -> super.pause()
                }
            }

            override fun getMediaMetadata(): MediaMetadata =
                sessionMetadataFor(mode, super.getMediaMetadata())

            override fun getCurrentMediaItem(): MediaItem? =
                super.getCurrentMediaItem()?.buildUpon()
                    ?.setMediaMetadata(mediaMetadata)?.build()
        }
        wrappers[mode] = wrapper
        wrapperOwners[mode] = delegate
        return wrapper
    }

    /** 各模式会话元数据：与胶囊/桌面歌词同源，不残留上一模式。 */
    private fun sessionMetadataFor(
        mode: PlaybackSessionMode,
        base: MediaMetadata,
    ): MediaMetadata = when (mode) {
        PlaybackSessionMode.MV -> attachedMvPlayer?.sessionMetadata() ?: base
        // fix205 Media3 1.4.1 无 setDisplaySubtitle，歌词行用 subtitle
        PlaybackSessionMode.SONG -> base.buildUpon()
            .setSubtitle(currentLyricLine.takeIf { it.isNotBlank() })
            .build()
        PlaybackSessionMode.KARAOKE, PlaybackSessionMode.RADIO,
        PlaybackSessionMode.PERFORMANCE -> MediaMetadata.Builder()
            .setTitle(sessionTitle.takeIf { it.isNotBlank() })
            .setArtist(sessionArtist.takeIf { it.isNotBlank() })
            .setArtworkUri(sessionArtworkUrl
                ?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) })
            .setSubtitle(
                currentLyricLine.takeIf {
                    it.isNotBlank() && mode == PlaybackSessionMode.KARAOKE
                } ?: sessionSubtitle.takeIf { it.isNotBlank() })
            .build()
    }
    /** MV/听歌形态变化或 MV 元数据更新后刷新会话播放器。 */
    private fun applySessionPlayer() {
        val queue = attachedQueue ?: return
        val current = session ?: return
        runCatching { current.setPlayer(wrapperFor(queue)) }
    }

    private fun sessionActivityPendingIntent(): PendingIntent? {
        val launchIntent =
            packageManager.getLaunchIntentForPackage(packageName)
                ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * fix245 从最近任务划掉 App：正在播放不自杀（媒体
     * 前台服务继续保活出声）；暂停态才停服务释放通知。
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady) {
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        // 只释放会话，不动队列的播放器（生命周期归 PlaybackQueue）。
        session?.release()
        session = null
        sessionQueue = null
        super.onDestroy()
    }

    companion object {
        /**
         * 桥接持有的当前队列（[PlaybackQueue] init 时登记、
         * release 时注销）。队列为 App 级单例，桥接引用不构成
         * 额外泄漏面；@Volatile 防服务线程与主线程可见性问题。
         */
        @Volatile
        private var attachedQueue: PlaybackQueue? = null

        /** fix204 MV 播放器桥接（MvPlayer init 登记）。 */
        @Volatile
        private var attachedMvPlayer: MvPlayer? = null

        /** fix204 五模式会话：当前出声模式接管锁屏/通知栏。 */

        @Volatile
        private var sessionMode: PlaybackSessionMode = PlaybackSessionMode.SONG
        @Volatile private var sessionTitle: String = ""
        @Volatile private var sessionArtist: String = ""
        @Volatile private var sessionSubtitle: String = ""
        @Volatile private var sessionArtworkUrl: String? = null

        @Volatile
        private var attachedKaraokePlayer: KaraokePlayer? = null
        @Volatile
        private var attachedRadioPlayer: RadioPlayer? = null

        fun attachKaraokePlayer(player: KaraokePlayer) {
            attachedKaraokePlayer = player
        }

        fun attachRadioPlayer(player: RadioPlayer) {
            attachedRadioPlayer = player
        }

        /**
         * fix204 模式接管会话：宿主（胶囊同源状态/各播放器）
         * 下发当前模式与标题歌手封面，切换即刷新会话，
         * 不残留上一模式信息。
         */
        fun setSessionMode(
            mode: PlaybackSessionMode,
            title: String = "",
            artist: String = "",
            subtitle: String = "",
            artworkUrl: String? = null,
        ) {
            if (sessionMode == mode && sessionTitle == title &&
                sessionArtist == artist &&
                sessionSubtitle == subtitle &&
                sessionArtworkUrl == artworkUrl) return
            sessionMode = mode
            sessionTitle = title
            sessionArtist = artist
            sessionSubtitle = subtitle
            sessionArtworkUrl = artworkUrl
            instance?.applySessionPlayer()
        }

        /**
         * fix204 MV 出声/回听歌切换（PlayerViewModel 状态机）：
         * 回听歌只在当前确为 MV 会话时生效，不盖 K歌/电台会话。
         */
        fun setMvSessionActive(active: Boolean) {
            if (active) {
                setSessionMode(PlaybackSessionMode.MV)
            } else if (sessionMode == PlaybackSessionMode.MV) {
                setSessionMode(PlaybackSessionMode.SONG)
            }
        }

        @Volatile
        private var instance: PlaybackService? = null

        fun attachMvPlayer(mv: MvPlayer) {
            attachedMvPlayer = mv
        }

        /** fix204 MV 元数据下发后刷新会话（同播放器重设触发更新）。 */
        fun refreshSessionPlayer() {
            instance?.applySessionPlayer()
        }

        /**
         * fix204 当前歌词行（宿主进度轮询下发，听歌/MV 共用）：
         * 作会话元数据副标题，锁屏/通知栏系统支持时随进度滚动；
         * 只在行变化时刷新会话，不每帧打扰通知。
         */
        @Volatile
        var currentLyricLine: String = ""
            private set

        fun setCurrentLyricLine(line: String) {
            if (currentLyricLine == line) return
            currentLyricLine = line
            instance?.applySessionPlayer()
        }

        fun attach(queue: PlaybackQueue) {
            attachedQueue = queue
        }

        fun detach(queue: PlaybackQueue) {
            if (attachedQueue === queue) attachedQueue = null
        }

        /**
         * 启动前台服务（已在跑时重复调用无副作用，系统只投递
         * 一次 onStartCommand）。只应在用户点播起播成功 /
         * 前台恢复播放时调用：Android 14 对后台启动
         * mediaPlayback 前台服务有严格限制，取链期间用户已
         * 切后台时 startForegroundService 可能抛
         * ForegroundServiceStartNotAllowedException——此处捕获
         * 不崩溃，播放本身继续，回前台再点播/toggle 时重试拉起。
         */
        fun ensureStarted(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, PlaybackService::class.java),
                )
            }
        }
    }
}
