// App 模块（骨架占位，未编译验证；依赖版本 CI 首跑时校准）
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.musicfusion.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.musicfusion.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    // 固定 debug 签名（2026-12-16 真机反馈修复）：CI 每轮随机生成
    // debug keystore 导致签名不一致、无法覆盖升级、卸载丢插件数据。
    // debug-signing.p12 为 debug 专用固定签名，密码 android 公开写明，
    // 仅用于调试包；release 签名另行管理，绝不复用此文件。
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug-signing.p12")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
            storeType = "PKCS12"
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    buildFeatures {
        compose = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.activity:activity-compose:1.9.3")
    // ActivityResultContracts（AppNav 文件选择）直接 import，不靠传递依赖
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    // 以下为代码直接 import、此前只靠传递依赖的工件（CI 首跑前审计补显式声明，
    // 版本由 Compose BOM 管理，与现有锁定口径一致）：
    // foundation（layout/lazy/Canvas/clickable）、animation（animateFloatAsState）
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    // rememberSaveable（AppNav/VisualizerHost）直接 import，BOM 管理版本
    implementation("androidx.compose.runtime:runtime-saveable")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    // ContextCompat（ui/VisualizerHost.kt 权限检查）直接依赖 core；
    // 1.15.0 与 compileSdk 35 / activity-compose 1.9.3 同期（占位，CI 首跑校准）
    implementation("androidx.core:core-ktx:1.15.0")

    // Media3：播放器（后台播放、队列、换源）
    val media3 = "1.5.1"
    // common/datasource 被播放器代码直接 import，显式声明不靠 exoplayer 传递
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-datasource:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-session:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    // DefaultMediaSourceFactory 靠反射找 HLS/DASH 工厂，缺工件时 .m3u8/.mpd
    // 运行时播放失败（电台/MV 常见）；与 exoplayer 同版本锁定
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")

    // 本地数据库（与服务端同构模型，独立模式 + 同步合并）
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    // viewModelScope 扩展（5 个 ViewModel 直接 import）显式声明，不靠传递依赖
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    // ViewModel 基类被 6 个 ViewModel 直接 import，显式声明
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.8.7")

    // 协程（插件引擎 suspend API、播放队列换源）
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // QuickJS 插件引擎：选型 dokar3/quickjs-kt（见 docs/plugin-formats.md）。
    // 版本锁定 alpha13 的原因（2026-12-16 CI 首跑后逐版核 AAR/pom）：
    // 此前误写的 1.0.0-alpha14 从未发布（alpha 线止于 alpha13），致首跑解析失败；
    // 现行版 1.1.3 的 AAR 要求 minCompileSdk=37 且以 Kotlin 2.4 编译，
    // 与本工程 compileSdk 35 / AGP 8.7.3 / Kotlin 2.0.21 不兼容
    // （1.0.7 起才有 evaluationTimeoutMillis/interruptEvaluation，
    // 但 1.0.1 起全部要求 compileSdk>=36 + Kotlin>=2.3）。
    // alpha13（Kotlin 2.0.0 编译、minCompileSdk=1）是唯一与现工具链兼容的版本；
    // 代价：无 evaluationTimeoutMillis/interruptEvaluation，超时只靠协程
    // withTimeout 约束等待、打不断忙循环 JS（见 QuickJsPluginEngine 注释）。
    // 升级 quickjs-kt 必须与 compileSdk/AGP/Kotlin/KSP 整套工具链一起升。
    implementation("io.github.dokar3:quickjs-kt:1.0.0-alpha13")

    // cheerio 宿主桥接：纯 JS 选择器子集不支持时转调 Jsoup 解析/查询
    // （见 assets/shims/cheerio.js 与 QuickJsPluginEngine htmlSelect 绑定）。
    // 版本占位，未编译验证，CI 首跑校准。
    implementation("org.jsoup:jsoup:1.18.1")

    // 封面图加载 + 取色（舞台主题氛围色）：Coil 加载在线 pic/NAS 封面接口，
    // Palette 从 Bitmap 提取主色/辅色。版本 CI 首跑锁定（Coil 2.x 稳定线）。
    implementation("io.coil-kt:coil-compose:2.7.0")
    // ImageLoader/ImageRequest（CoverImage）与 Palette 本体直接 import
    implementation("io.coil-kt:coil-base:2.7.0")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("androidx.palette:palette:1.0.0")

    // 手机无线麦 WebRTC host 本体（karaoke/WebRtcMicHost.kt）。
    // 坐标核实（2026-12-16 实测 Maven Central）：org.webrtc:
    // google-webrtc 在 Maven Central 无此工件（metadata 与 AAR
    // 均 404），改用社区维护的 io.github.webrtc-sdk:android
    // （webrtc-sdk/android，BSD-3，pom 无传递依赖）。
    // 版本选 125.6422.07 而非最新线（metadata latest
    // 150.7871.10）：125 线与本工程工具链同期
    // （compileSdk 35 / AGP 8.7.3 / Kotlin 2.0.21），
    // 且实测其 AAR：无 aar-metadata.properties（不触发
    // checkAarMetadata 的 minCompileSdk 门槛）、manifest
    // minSdk 21、classes.jar 字节码 major 61（Java 17）、
    // jni 含 arm64-v8a/armeabi-v7a/x86/x86_64 四 ABI
    // （老盒子 armeabi-v7a 可用）；137/144/150 线晚于现
    // 工具链、未经核实不冒进，升级须整套工具链一起升。
    // 注意 AAR 约 43.7MB（四 ABI native 库），APK 体积
    // 显著增大，CI/发布步评估 abiFilters 或 ABI splits。
    implementation("io.github.webrtc-sdk:android:125.6422.07")

    // 扫码点歌二维码生成（ui/QrCodeImage.kt MultiFormatWriter）。
    // 版本占位，未编译验证，CI 首跑校准。
    implementation("com.google.zxing:core:3.5.3")
}
