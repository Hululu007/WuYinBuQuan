package com.musicfusion.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.musicfusion.app.ui.AppNav
import java.io.File

/**
 * 入口 Activity（骨架，未编译验证）。
 * 独立模式优先：不连服务端，装插件即可播放；服务端为可选增强。
 * 主题由 AppNav 内 MusicFusionTheme 按 ThemeStore 设置包裹，
 * 此处不再套裸 MaterialTheme。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 封面磁盘缓存（fix45）：显式配置 Coil 全局 loader，
        // 二次打开封面秒出、不重复下载；忽略源站 no-cache 头
        Coil.setImageLoader(
            ImageLoader.Builder(applicationContext)
                .memoryCache {
                    MemoryCache.Builder(applicationContext)
                        .maxSizePercent(0.25).build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(cacheDir, "cover_cache"))
                        .maxSizeBytes(256L * 1024 * 1024)
                        .build()
                }
                .respectCacheHeaders(false)
                .build(),
        )
        // 全屏沉浸：内容延伸到状态栏/导航栏后，底部菜单背景贴到
        // 屏幕最底边（消除系统导航区白边），安全区由 Compose insets 处理
        enableEdgeToEdge()
        setContent {
            val container = remember { AppContainer(applicationContext) }
            AppNav(container)
        }
    }
}
