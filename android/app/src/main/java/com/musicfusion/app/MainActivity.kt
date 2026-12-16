package com.musicfusion.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import com.musicfusion.app.ui.AppNav

/**
 * 入口 Activity（骨架，未编译验证）。
 * 独立模式优先：不连服务端，装插件即可播放；服务端为可选增强。
 * 主题由 AppNav 内 MusicFusionTheme 按 ThemeStore 设置包裹，
 * 此处不再套裸 MaterialTheme。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val container = remember { AppContainer(applicationContext) }
            AppNav(container)
        }
    }
}
