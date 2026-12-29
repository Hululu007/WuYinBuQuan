package com.musicfusion.app.library

/**
 * fix240 本地扫描权限与结果分类纯逻辑（无 Android 依赖，JVM 可测）。
 *
 * 背景：READ_MEDIA_AUDIO 此前只在 Manifest 声明、全仓无运行时
 * 申请，卸载重装后权限未授，MediaStore 查不到、公共下载目录
 * 直扫被分区存储挡下，扫描静默报「共 0 首」，用户无从知道是
 * 没权限。本文件只管三件事：按系统版本选要申请的权限名、
 * 把扫描结果分类、生成用户可见文案。申请动作与扫描执行在
 * AppNav，入库去重口径在 LocalLibraryImporter，均不在此改。
 */
object LocalScanLogic {

    /** Android 13（API 33）起音频读取权限。 */
    const val PERMISSION_MEDIA_AUDIO =
        "android.permission.READ_MEDIA_AUDIO"

    /** Android 12（API 32）及以下存储读取权限（Manifest 已限 maxSdk 32）。 */
    const val PERMISSION_EXTERNAL_STORAGE =
        "android.permission.READ_EXTERNAL_STORAGE"

    /** 按 SDK 版本选运行时要申请的音频读取权限名。 */
    fun permissionForSdk(sdkInt: Int): String =
        if (sdkInt >= 33) PERMISSION_MEDIA_AUDIO
        else PERMISSION_EXTERNAL_STORAGE

    /** 公共下载目录（Download/五音不全）可读状态。 */
    enum class DownloadDirState {
        /** 目录存在且可列举。 */
        READABLE,

        /** 目录不存在（从未下载到本机属正常）。 */
        MISSING,

        /** 目录存在但列举不了（分区存储/权限挡下）。 */
        UNREADABLE,
    }

    /** 扫描结果分类：文案与是否明示都按分类走，不静默报 0。 */
    enum class Outcome {
        /** 没授予音频读取权限：系统媒体库查不到，必须明示去授权。 */
        NO_PERMISSION,

        /** 已授权但下载目录读不了且一首没扫到：明示目录不可读。 */
        DIR_UNREADABLE,

        /** 已授权、目录可读（或不存在）仍 0 首：真 0 首。 */
        EMPTY,

        /** 扫到歌曲（含全部合并、无新增）。 */
        FOUND,
    }

    fun classify(
        hasPermission: Boolean,
        downloadDir: DownloadDirState,
        scanned: Int,
    ): Outcome = when {
        !hasPermission -> Outcome.NO_PERMISSION
        scanned > 0 -> Outcome.FOUND
        downloadDir == DownloadDirState.UNREADABLE ->
            Outcome.DIR_UNREADABLE
        else -> Outcome.EMPTY
    }

    /**
     * 扫描结果文案。返回 null 表示不打扰用户（仅自动扫描已找到
     * 且无新增/合并时）；没权限、目录不可读、真 0 首一律明示，
     * 不再静默报「共 0 首」。
     */
    fun message(
        manual: Boolean,
        hasPermission: Boolean,
        downloadDir: DownloadDirState,
        scanned: Int,
        added: Int,
        merged: Int,
        skipped: Int,
    ): String? = when (classify(hasPermission, downloadDir, scanned)) {
        Outcome.NO_PERMISSION ->
            if (scanned > 0)
                "已扫到 $scanned 首，但未授予音频读取权限，" +
                    "系统媒体库里的歌曲扫不到；授权后重新扫描可补全"
            else
                "未授予音频读取权限，扫不到本机歌曲；" +
                    "请授权后再扫描（不是本机没有歌）"
        Outcome.DIR_UNREADABLE ->
            "下载目录（Download/五音不全）读不了，" +
                "一首也没扫到；请确认目录可访问后重新扫描"
        Outcome.EMPTY ->
            "扫描完成：本机暂未找到歌曲（共 0 首）"
        Outcome.FOUND ->
            if (!manual && added == 0 && merged == 0) null
            else "扫描完成：共 $scanned 首，新增 $added，合并 $merged" +
                if (skipped > 0) "，跳过 $skipped" else ""
    }

    /** 权限被拒绝时的明示文案（申请回调与扫描分类同口径）。 */
    fun permissionDeniedMessage(): String =
        "未授予音频读取权限，扫不到本机歌曲；" +
            "请授权后再扫描（不是本机没有歌）"
}
