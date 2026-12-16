# android

Kotlin + Compose + Media3 原生客户端，手机/平板/电视一套代码（电视 leanback 焦点导航布局），内嵌 QuickJS 跑音源插件。

一期界面（原型已确认）：底部四入口 **发现 / 曲库 / 电台 / 我的**，独立模式优先（不连服务端装插件即可播放），MV/K 歌在播放页模式切换中预留（二三期启用）。

当前为静态骨架代码，**未编译验证**：本机无 Android SDK，不安装、不本地编译；建仓后由 GitHub Actions CI 验证。依赖版本为占位声明，CI 首跑时按当时稳定版校准。

- 电视布局（`ui/tv/TvLayout.kt`，静态未编译）：UiMode 判定电视设备后左侧大图标栏替代底部导航（D-pad 焦点放大描边、确认键选中），展开播放走环境模式（封面+大字歌词+最小控件）；Manifest 已声明 leanback/touchscreen uses-feature 非必需。不引入 leanback 依赖，Compose focusable 实现一期焦点导航。
