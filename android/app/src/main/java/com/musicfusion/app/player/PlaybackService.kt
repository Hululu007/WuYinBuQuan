package com.musicfusion.app.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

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
 * 通知权限：POST_NOTIFICATIONS 已在 Manifest 声明，但运行时
 * 申请不在本包（后续包在首次点播时申请）；未授权时 Android 13+
 * 通知不展示，前台服务与媒体会话本身仍运行、后台播放不受影响，
 * 只是用户看不到通知栏控制入口。
 */
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private var sessionQueue: PlaybackQueue? = null

    override fun onCreate() {
        super.onCreate()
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
        val forwardingPlayer = object : ForwardingPlayer(queue.player) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean =
                command == Player.COMMAND_SEEK_TO_NEXT ||
                    command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                    super.isCommandAvailable(command)

            override fun seekToNext() = queue.next()
            override fun seekToPrevious() = queue.previous()
            override fun seekToNextMediaItem() = queue.next()
            override fun seekToPreviousMediaItem() = queue.previous()
        }
        val builder = MediaSession.Builder(this, forwardingPlayer)
        // 点通知回到 App（启动 Intent，包名以运行时为准，
        // 不硬编码 applicationId）。
        sessionActivityPendingIntent()?.let { builder.setSessionActivity(it) }
        return builder.build().also {
            session = it
            sessionQueue = queue
            addSession(it)
        }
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

    override fun onDestroy() {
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
