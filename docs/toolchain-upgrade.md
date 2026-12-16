# 工具链整体升级评估（compileSdk 37 / Kotlin 2.4 / quickjs 新版）

> 评估日期：2026-12-16。结论先行：**不要现在升**。现工具链刚在 CI
> 跑通、真机冒烟进行中；升级是一次动 6+ 变量的整套迁移，收益
> （quickjs 中断能力、新依赖线）不抵当前回归风险。等一期真机
> 闭环稳定后，按本文分阶段路线单独立项、单独分支推进。

## 现状（已锁定，CI 实跑通过）

| 组件 | 现版本 | 锁定原因 |
|---|---|---|
| compileSdk / targetSdk / minSdk | 35 / 35 / 26 | AGP 8.7.3 最高推荐 35 |
| AGP | 8.7.3 | 与 Gradle 8.9 / JDK 17 同期 |
| Gradle（CI setup-gradle，无 Wrapper） | 8.9 | AGP 8.7.3 最低要求 |
| Kotlin / Compose 编译器插件 | 2.0.21 | KSP 2.0.21-1.0.28 同步锁定 |
| KSP | 2.0.21-1.0.28 | Room 2.6.1 注解处理 |
| Compose BOM | 2024.12.01（material3 1.3.1） | 与 Kotlin 2.0.21 同期 |
| Media3 | 1.5.1 | 同期稳定线 |
| quickjs-kt | **1.0.0-alpha13** | 唯一兼容现工具链的版本（见下） |
| webrtc-sdk android | 125.6422.07 | 与现工具链同期，未冒进新线 |
| Room / lifecycle / core-ktx | 2.6.1 / 2.8.7 / 1.15.0 | 同期线 |

quickjs-kt 逐版实测（2026-12-16，AAR metadata + pom）：
alpha01–alpha13 的 minCompileSdk=1、Kotlin 2.0 编译；1.0.1–1.0.15
要求 compileSdk ≥36 且 Kotlin ≥2.3；1.0.16–1.1.3 要求
compileSdk ≥37 且以 Kotlin 2.4 编译。现行版 1.1.3 因此被
`checkDebugAarMetadata` 拦截（CI 第二轮实测报错）。

alpha13 的已知代价：无 `evaluationTimeoutMillis` /
`interruptEvaluation`（1.0.7 起才有），插件超时只靠协程
`withTimeout` 约束等待，**打不断忙循环 JS**（如 `while(true){}`），
不可信插件存在 CPU DoS 面，靠 64MB `memoryLimit` 限内存兜底。
这是升级的主要收益点，但不是功能阻塞项。

## 升级目标形态（整套一起升，不可单点）

compileSdk 37 的最低门槛（Android 官方兼容表，2026-12 核对）：
AGP ≥9.1.1、Gradle ≥9.3.1、JDK 17。Kotlin 2.4.21（2026-10
稳定版）支持 Gradle 至 9.7、AGP 8.5.2–9.3.1；KSP 自 2.3.0 起
版本号与 Kotlin 解耦，Kotlin 2.4 需 KSP ≥2.3.10。Compose 1.12+
要求 compileSdk 37 + AGP 9.2+。

建议目标组合（升级立项时再逐项核实当时最新补丁版）：

| 组件 | 目标 | 说明 |
|---|---|---|
| AGP | 9.2.x（或当时 9.x 稳定线） | 9.1.1 是 compileSdk 37 门槛，9.2 起 Compose 1.12 可用 |
| Gradle | 与 AGP 配套（9.2→9.4.1） | 顺带生成并提交 Gradle Wrapper，CI 改用 `./gradlew` |
| compileSdk | 37 | 只升 compileSdk 不升 targetSdk，无运行时行为变更 |
| targetSdk | 先保持 35，另行评估 36/37 | target 升级有行为变更面（权限/后台/预测返回等），与工具链升级解耦 |
| Kotlin / Compose 编译器 | 2.4.21 | AGP 9 内置 Kotlin：删 `org.jetbrains.kotlin.android` 插件，`kotlinOptions` 迁 `kotlin { compilerOptions }` |
| KSP | 2.3.x 最新 | Room 注解处理；kapt 不可用（本工程已是 KSP，无迁移成本） |
| Compose BOM | 与 compileSdk 37 同期线 | material3 API 漂移需逐处校准（Slider 等） |
| Room / lifecycle / core / navigation / activity | 同期线逐个核 AAR metadata | 新线普遍要求 compileSdk 36/37，升级后才解锁 |
| Media3 | 同期线 | TeeAudioProcessor/AudioSink 等 UnstableApi 漂移重点核 |
| quickjs-kt | 1.1.3（或当时最新） | 恢复 evaluationTimeoutMillis/interruptEvaluation，删 alpha13 注释与 withTimeout 兜底口径 |
| webrtc-sdk | 评估 137+ 线 | AAR 体积/ABI/minSdk 重新核实 |

## 为什么不能分步小升

- **只升 compileSdk 36**（AGP 8.9.1+/Gradle 8.11.1）：quickjs
  只能到 1.0.15，且其以 Kotlin 2.4.10 编译，Kotlin 2.0.21
  编译器读不了新 metadata——仍须升 Kotlin，收益只剩一半。
- **只升 Kotlin 2.4**：KSP/Compose 编译器必须同步，AGP 8.7.3
  与 KGP 2.4 的兼容上限需核实，且 compileSdk 35 仍挡 quickjs
  新版——白动三个变量不解锁目标。
- **只升 AGP 9**：内置 Kotlin 与现 `org.jetbrains.kotlin.android`
  插件冲突、DSL 变更（kotlinOptions、compileSdk 块式写法、
  manifest package 属性等），不升 compileSdk 则无收益。

结论：要么不升，要么整套升并接受一轮 CI 校准期。

## 风险清单

| 风险 | 影响 | 缓解 |
|---|---|---|
| AGP 9 内置 Kotlin 迁移 | 插件冲突、DSL 报错、构建脚本改写 | 按官方迁移指南逐项改；单独分支、annotation 机制看报错 |
| Compose/material3 API 漂移 | 编译错误集中爆发（已有 Slider activeRange 前例） | 升级前通读改动面 API；CI annotation 逐条修 |
| Room/KSP 新线 | 注解处理、schema 导出、迁移代码行为 | 保留 schema 版本与迁移测试；真机覆盖升级验数据保留 |
| Media3 UnstableApi 漂移 | TeeAudioProcessor/AudioSink/RenderersFactory 签名变化 | 升级时核对伴奏 PCM 旁路与播放队列两处 |
| quickjs-kt 1.1.x API | binding/evaluate 语义变化（alpha13→1.1 跨大版本） | 按新版源码逐符号核对 QuickJsPluginEngine；插件导入/搜索/取链真机回归 |
| 依赖连锁要求 | core/lifecycle 等新线反过来要求更高 compileSdk/AGP | 逐个核 AAR metadata，不盲目追最新 |
| targetSdk 误升 | 运行时行为变更混入工具链升级，问题难定位 | 本轮只升 compileSdk，targetSdk 单独评估 |
| CI 环境 | Gradle 9/JDK/SDK platform 37 安装、缓存失效 | workflow 同步改 setup-gradle 版本与 SDK 预装；首跑预期红 |
| APK 体积 | WebRTC 新线 AAR 更大 | 评估 ABI splits / 只保留 arm64+armeabi |

## 分阶段路线（立项后执行）

1. **准备**：真机冒烟闭环完成、现版本打 tag 作为回滚点；
   升级在独立分支进行，不与功能改动混推。
2. **构建层**：Gradle Wrapper 生成提交 → AGP 9.2 + Gradle 配套
   + compileSdk 37（targetSdk 不动）→ 内置 Kotlin 迁移
   （删 kotlin-android 插件、kotlinOptions 迁移）→ Kotlin
   2.4.21 + Compose 编译器 + KSP 2.3.x。CI 绿为阶段门槛。
3. **依赖层**：Compose BOM / Room / lifecycle / core /
   navigation / activity / Media3 逐个升同期线，每组一推、
   CI 绿再下一组，报错可归因。
4. **quickjs 层**：quickjs-kt 升 1.1.3，恢复
   evaluationTimeoutMillis/interruptEvaluation，更新
   QuickJsPluginEngine 注释口径；真机回归插件导入/搜索/
   播放/歌词/忙循环超时中断。
5. **收尾**：webrtc-sdk 新线评估、lint 基线收紧（去掉
   continue-on-error）、targetSdk 36/37 行为变更单独评估、
   文档与 README 版本表同步。

每阶段验收：android+server 双 CI 绿、真机覆盖升级数据保留
（固定 debug 签名不变）、核心冒烟清单（导入插件/搜索播放/
歌词/MV 入口/K 歌队列/电台）过一遍。

## 触发升级的时机

满足任一即可立项：① 一期真机闭环稳定且有整块时间做校准；
② 出现必须用新依赖线的功能（如某库只发 compileSdk 37 版）；
③ 插件忙循环 DoS 在真机实际发生；④ 准备上架/分发需要
targetSdk 合规（与本升级解耦但可合并规划）。在此之前，
alpha13 + 现工具链是已验证的稳定组合，不动。
