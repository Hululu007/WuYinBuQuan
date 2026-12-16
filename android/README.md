# android

Kotlin + Compose + Media3 原生客户端，手机/平板/电视一套代码，内嵌 QuickJS（quickjs-kt 1.0.0-alpha13，锁定原因见 `docs/plugin-formats.md`）跑音源插件。

## 界面与功能（代码现状）

- **六入口导航**：发现 / 曲库 / MV / K歌 / 电台 / 我的（`ui/AppNav.kt`，矢量图标 `res/drawable/ic_tab_*.xml`）；电视设备走左侧大图标栏 + D-pad 焦点（`ui/tv/TvLayout.kt`，Compose focusable，不引入 leanback 依赖；Manifest leanback/touchscreen uses-feature 非必需），展开播放为环境模式（封面+大字歌词+最小控件）。
- **双界面主题**：经典（MusicFree 风，浅色高密度）/ 歌词舞台（Folia 风，深色沉浸大字），工具页共用布局只换令牌，播放页可独立选风格（`ui/theme/Theme.kt`）；封面 Coil 加载 + Palette 取色喂舞台氛围渐变。
- **独立模式优先**：不连服务端装插件（MusicFree/LX 双格式，LX 只作换源取链）即可聚合搜索、播放、逐字/双语/伪逐字歌词、下载到本机、播放本地文件（Room 本地库 + 本地扫描）；连服务端后启用 NAS 曲库、下载入库到 NAS、同步合并、转码档位选源，不可达自动降级。
- **MV**：剧院同频切换/漂移校正/动态背景（`ui/MvTheatreScreen.kt`、`player/MvPlayer.kt`、`player/MvSync.kt`）+ MV 频道候选选择与下载入库（`ui/MvChannelScreen.kt`）。
- **K 歌**：点歌队列、伴奏候选合并、双轨播放与升降调（`player/KaraokePlayer.kt`；降人声处理未做，原样播放并标记）、麦克风音高打分（`karaoke/PitchDetector.kt`）、录音混响与伴奏 PCM 旁路混音上传（`karaoke/KaraokeRecorder.kt`）、host 信令扫码点歌（`karaoke/KaraokeHostClient.kt` 建房/zxing 二维码/轮询收 queue 信令回 ack/state）、无线麦 WebRTC host（`karaoke/WebRtcMicHost.kt`，io.github.webrtc-sdk:android:125.6422.07，每路一 PeerConnection，远端轨 tap 喂打分/录音；自研实时混音/啸叫抑制未做）。
- **电台**：目录/收藏/自定义流导入/直播流 + 服务端定时录制 UI（`ui/RadioScreen.kt`、`ui/viewmodel/RadioRecordingsViewModel.kt`；HLS 录制服务端明确不支持）。
- **增强项**：可视化真实数据接线（播放器音频会话 + RECORD_AUDIO 权限，舞台频谱条与独立全屏窗口共用数据源，无数据静默占位明示）、桌面悬浮歌词（`ui/DesktopLyricOverlay.kt`，悬浮窗权限引导/拖动移位）、插件备份导出/导入（`plugin/PluginBackup.kt`，单 JSON 含脚本与启停、不含 Cookie/plugin_kv，SAF 选位置）。
- **未做**：Android 识曲 UI（服务端识曲 command/AcoustID 已实跑，见 server/README）、车机布局、平板/折叠屏专项打磨。

## 构建与签名

- 本机不装 SDK、不本地编译；构建由 GitHub Actions `android.yml` 执行（JDK 17 + setup-gradle 8.9，暂无 Gradle Wrapper；lint 为非阻断占位）。2026-12-16 CI 已绿，首个 debug APK 在 CI 的 `android-debug` artifact。**编译通过 ≠ 真机可用**：以上功能均待真机逐项冒烟（真实插件、TV 焦点、无线麦延迟等）。
- 工具链锁定：compileSdk/targetSdk 35、minSdk 26、AGP 8.7.3、Kotlin 2.0.21、Compose BOM 2024.12.01、Media3 1.5.1（整套升级评估见 `docs/toolchain-upgrade.md`，结论暂不升）。
- **固定 debug 签名**：`app/debug-signing.p12`（密码 `android` 公开、仅调试），CI 每轮同签名，debug 包可覆盖升级不丢插件数据。
- **release 签名**：只从环境变量/GitHub Secrets 注入（keystore 永不入库），未配置时只产 unsigned、绝不回落 debug 签名；手动触发 `release.yml` 出包+验签。尚未生成真实 keystore、未出过正式包，流程见 `docs/release-signing.md`。
