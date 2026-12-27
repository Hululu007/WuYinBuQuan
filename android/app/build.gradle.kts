// App 模块（骨架占位，未编译验证；依赖版本 CI 首跑时校准）
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// ===== 版本 / 签名 / ABI 发布策略（全文见 docs/release-signing.md）=====
// versionName：语义化 MAJOR.MINOR.PATCH（可带 -beta.1 等后缀），给人看；
// versionCode：单调递增整数，给系统比大小决定能否覆盖升级。正式发布码
// 由 versionName + 同版本重发序号 BUILD(0..99) 推导（MINOR/PATCH 均 <=99）：
//   base        = MAJOR*1_000_000 + MINOR*10_000 + PATCH*100 + BUILD
//   versionCode = base*10 + ABI 偏移（universal=0，splits 时见下方偏移表）
// 例：0.1.0 BUILD=0 -> 100000；0.1.0 重发 BUILD=1 -> 100010；
//     0.2.0 -> 200000；1.0.0 -> 10000000。已发布过的码绝不复用/回退，
//     否则老用户无法覆盖升级（同版本修复也要 BUILD+1 或 PATCH+1）。
// 注入方式（优先级：Gradle property > 环境变量 > 本地缺省）：
//   gradle :app:assembleRelease -PversionName=0.2.0 -PversionCode=200000
//   或 VERSION_NAME=0.2.0 VERSION_CODE=200000 gradle :app:assembleRelease
// 缺省 0.4.4 / 404000 供本地与 debug CI（fix89，每批递增）（现有 android.yml 不传参，行为不变）；
// 正式发布由 .github/workflows/release.yml 按上式算码后注入，不要手填错位。
fun gradlePropertyOrEnv(name: String, envName: String): String? =
    (project.findProperty(name) as String?)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envName)?.takeIf { it.isNotBlank() }

val appVersionName: String =
    gradlePropertyOrEnv("versionName", "VERSION_NAME") ?: "0.5.12"
val appVersionCode: Int =
    gradlePropertyOrEnv("versionCode", "VERSION_CODE")?.let { raw ->
        raw.toIntOrNull()
            ?: throw GradleException(
                "versionCode 必须是正整数，收到 \"$raw\"" +
                    "（-PversionCode 或环境变量 VERSION_CODE，推导公式见 docs/release-signing.md）"
            )
    } ?: 512000
if (appVersionCode <= 0) {
    throw GradleException("versionCode 必须 > 0，收到 $appVersionCode")
}
if (!Regex("""\d+\.\d+\.\d+([-.+][0-9A-Za-z.-]+)?""").matches(appVersionName)) {
    throw GradleException(
        "versionName 必须是语义化版本 MAJOR.MINOR.PATCH（可带 -beta.1 后缀），收到 \"$appVersionName\""
    )
}

// ABI 策略（评估与推荐见 docs/release-signing.md「ABI 取舍」）：
// 缺省两者都不开 = 现状 universal 全 ABI（debug CI / 模拟器行为不变）。
// -PabiFilters=arm64-v8a,armeabi-v7a：单 universal 包只留 ARM 双 ABI，
//   砍掉 x86/x86_64 的 WebRTC native 库（release 推荐档，TV 盒子
//   armeabi-v7a 必须保留，老盒子多为 32 位 userspace）。
// -PabiSplits=true：按 ABI 拆包（arm64-v8a / armeabi-v7a / universal），
//   此时 versionCode 必须是 universal 码（末位 0），拆包码 = 它 + 偏移。
// 两者互斥，同时传直接报错，避免产出预期外的包。
val supportedAbis = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
val abiFiltersProp: List<String> =
    gradlePropertyOrEnv("abiFilters", "ABI_FILTERS")
        ?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        ?: emptyList()
val abiSplitsEnabled: Boolean =
    when (val raw = gradlePropertyOrEnv("abiSplits", "ABI_SPLITS")?.lowercase()) {
        null, "false" -> false
        "true" -> true
        else -> throw GradleException("abiSplits 只能是 true/false，收到 \"$raw\"")
    }
if (abiFiltersProp.any { it !in supportedAbis }) {
    throw GradleException(
        "abiFilters 含不支持的 ABI：$abiFiltersProp（支持 $supportedAbis）"
    )
}
if (abiSplitsEnabled && abiFiltersProp.isNotEmpty()) {
    throw GradleException("abiSplits 与 abiFilters 互斥，只能选一种（见 docs/release-signing.md）")
}
if (abiSplitsEnabled && appVersionCode % 10 != 0) {
    throw GradleException(
        "启用 abiSplits 时 versionCode 必须是 universal 码（末位 0），当前 $appVersionCode；" +
            "例：-PversionName=0.1.0 -PversionCode=100000 -PabiSplits=true"
    )
}

// Release 签名：只从环境变量读（密码不走 -P，避免进 shell 历史/进程列表），
// keystore 文件本身永不入库（.gitignore 已挡，生成与备份见 docs/release-signing.md）。
// 四项齐全才接 release signingConfig；一项都没有 = release 无签名
// （assembleRelease 产出 unsigned，绝不回落 debug 签名）；只配一半直接报错。
// 发布 CI 另传 -PrequireReleaseSigning=true，缺签名在配置阶段就明确失败。
val releaseStoreFile: String? = System.getenv("RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() }
val releaseStorePassword: String? = System.getenv("RELEASE_STORE_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseKeyAlias: String? = System.getenv("RELEASE_KEY_ALIAS")?.takeIf { it.isNotBlank() }
val releaseKeyPassword: String? = System.getenv("RELEASE_KEY_PASSWORD")?.takeIf { it.isNotBlank() }
val releaseStoreType: String =
    System.getenv("RELEASE_STORE_TYPE")?.takeIf { it.isNotBlank() } ?: "PKCS12"
val releaseSigningConfigured: Boolean =
    listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
        .all { it != null }
val requireReleaseSigning: Boolean =
    when (val raw = gradlePropertyOrEnv("requireReleaseSigning", "REQUIRE_RELEASE_SIGNING")?.lowercase()) {
        null, "false" -> false
        "true" -> true
        else -> throw GradleException("requireReleaseSigning 只能是 true/false，收到 \"$raw\"")
    }
if (!releaseSigningConfigured &&
    listOf(releaseStoreFile, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
        .any { it != null }
) {
    throw GradleException(
        "release 签名只配了一半：RELEASE_STORE_FILE / RELEASE_STORE_PASSWORD / " +
            "RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD 必须四项齐全（见 docs/release-signing.md）"
    )
}
if (requireReleaseSigning && !releaseSigningConfigured) {
    throw GradleException(
        "requireReleaseSigning=true 但 release 签名未配置（RELEASE_STORE_FILE 等四项环境变量）；" +
            "拒绝回落 debug 签名出发布包（见 docs/release-signing.md）"
    )
}
if (releaseSigningConfigured && !file(releaseStoreFile!!).exists()) {
    throw GradleException("RELEASE_STORE_FILE 指向的 keystore 不存在：$releaseStoreFile")
}

android {
    namespace = "com.musicfusion.app"
    compileSdk = 35

    defaultConfig {
        // 包名定版（2026-12-18 用户拍板）：手机版 .android.mobile，
        // 以后电视 .android.tv / 平板 .android.tablet 区分多版本。
        // namespace 保持 com.musicfusion.app（代码包名，用户无感知，
        // 改它全仓 Kotlin 包与 R 类大 churn 无收益）；Manifest
        // .MainActivity 相对名靠 namespace 解析，不受 applicationId
        // 影响。改 applicationId = 新应用，旧版数据不迁移。
        applicationId = "com.wuyinbuquan.music.android.mobile"
        minSdk = 26
        targetSdk = 35
        // 缺省 1 / "0.1.0"（本地与 debug CI）；发布由 CI 注入，见文件头策略注释
        versionCode = appVersionCode
        versionName = appVersionName
        // 缺省不设 abiFilters = 全 ABI（现状）；-PabiFilters=... 时才裁剪
        if (abiFiltersProp.isNotEmpty()) {
            ndk {
                abiFilters.addAll(abiFiltersProp)
            }
        }
    }

    // 缺省不开 splits（单 universal 包，现状）；-PabiSplits=true 才拆包，
    // 拆包 versionCode 偏移在文件下方 androidComponents 里加。
    // 只拆 ARM 双 ABI：x86/x86_64 只有模拟器用，发布包不单独出，
    // universal 包也只含这两个 ABI（模拟器请用 debug 包）。
    if (abiSplitsEnabled) {
        splits {
            abi {
                isEnable = true
                reset()
                include("arm64-v8a", "armeabi-v7a")
                isUniversalApk = true
            }
        }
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
        // release 签名只在环境变量四项齐全时创建（CI 从 GitHub Secrets
        // 注入，keystore 永不入库）；未配置时不存在此配置，release 构建
        // 产出 unsigned 包，绝不回落上面的 debug 签名。
        if (releaseSigningConfigured) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
                storeType = releaseStoreType
            }
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
        getByName("release") {
            // minify/shrink 暂关：尚无 proguard-rules 且未真机验证
            // QuickJS 桥/反射路径，开启须单独任务 + 全功能回归后再开。
            isMinifyEnabled = false
            isShrinkResources = false
            if (releaseSigningConfigured) {
                signingConfig = signingConfigs.getByName("release")
            }
            // 未配置 release 签名时 signingConfig 保持为空（unsigned），
            // 发布 CI 以 -PrequireReleaseSigning=true 在配置阶段拦截。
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

// fix50 APK 输出名：AGP 8.7 新 Variant API 的 VariantOutput 没有
// 输出文件名属性（unresolved），改用 Gradle base 插件的 archivesName：
// 默认 APK 名为 <archivesName>-<buildType>.apk，archivesName 带
// 现有 versionName，即 debug 输出 wuyinbuquan-v<versionName>-debug.apk
// （如 wuyinbuquan-v0.4.48-debug.apk，fix130 用户定版带 v）；ABI splits 时 AGP 自动在名中
// 带 ABI 段防同名覆盖。
base {
    archivesName.set("wuyinbuquan-v$appVersionName")
}

// ABI splits 的 versionCode 偏移（仅 -PabiSplits=true 时生效）：
// 注入的 appVersionCode 是 universal 码（末位 0），拆包在其上加偏移。
// arm64 偏移 > armeabi：arm64 设备两种包都能装，系统/更新器按
// versionCode 大者优先，保证它拿到 arm64 包而不是 32 位包；
// universal 偏移 0 最低，只作兜底（拿不准 ABI 时装它不会错）。
// 例：0.1.0 -> universal 100000 / armeabi-v7a 100001 / arm64-v8a 100002。
if (abiSplitsEnabled) {
    val abiVersionCodeOffsets = mapOf(
        "armeabi-v7a" to 1,
        "arm64-v8a" to 2,
        "x86" to 3,
        "x86_64" to 4,
    )
    androidComponents {
        onVariants { variant ->
            variant.outputs.forEach { output ->
                val abi = output.filters.find {
                    it.filterType ==
                        com.android.build.api.variant.FilterConfiguration.FilterType.ABI
                }?.identifier
                if (abi != null) {
                    output.versionCode.set(
                        appVersionCode + (abiVersionCodeOffsets[abi] ?: 0)
                    )
                }
            }
        }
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
    // 以下为代码直接 import、此前只靠传递依赖的工件（CI 首跑前审计补显式声明，
    // 版本由 Compose BOM 管理，与现有锁定口径一致）：
    // foundation（layout/lazy/Canvas/clickable）、animation（animateFloatAsState）
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")
    // rememberSaveable（AppNav/VisualizerHost）直接 import，BOM 管理版本
    implementation("androidx.compose.runtime:runtime-saveable")
    // ContextCompat（ui/VisualizerHost.kt 权限检查）直接依赖 core；
    // 1.15.0 与 compileSdk 35 / activity-compose 1.9.3 同期（占位，CI 首跑校准）
    implementation("androidx.core:core-ktx:1.15.0")

    // Media3：播放器（队列、换源）。fix66 审计删未用依赖：
    // navigation-compose/ui-tooling-preview/lifecycle-runtime-compose
    // 代码零引用；media3-session 于 fix77 后台保活接入时加回（见下）。
    val media3 = "1.5.1"
    // common/datasource 被播放器代码直接 import，显式声明不靠 exoplayer 传递
    implementation("androidx.media3:media3-common:$media3")
    implementation("androidx.media3:media3-datasource:$media3")
    implementation("androidx.media3:media3-exoplayer:$media3")
    // fix77 后台保活：MediaSessionService 前台服务 + 媒体通知/会话
    // （player/PlaybackService.kt），与 exoplayer 同版本锁定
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
    // 显著增大。发布 ABI 策略已定（docs/release-signing.md）：
    // debug 保持全 ABI universal；release 推荐 -PabiFilters 只留
    // arm64-v8a+armeabi-v7a 的单 universal 包，splits 为可选档。
    implementation("io.github.webrtc-sdk:android:125.6422.07")

    // 扫码点歌二维码生成（ui/QrCodeImage.kt MultiFormatWriter）。
    // 版本占位，未编译验证，CI 首跑校准。
    implementation("com.google.zxing:core:3.5.3")

    // 纯逻辑单元测试（工程化门禁：CI 必跑 testDebugUnitTest，
    // 见 docs/golden-paths.md）。只测无 Android 依赖的逻辑。
    testImplementation("junit:junit:4.13.2")
}
