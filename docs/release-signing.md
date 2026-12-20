# 五音不全 · 版本 / Release 签名 / ABI 发布方案

> 状态：2026-12-16 落地（debug 构建 CI 已绿、固定 debug 签名已实跑覆盖升级口径；release workflow 未实跑——尚无真实 keystore/Secrets，未出过正式包；本机不装 SDK、不本地打包）。
> 代码侧已接线：`android/app/build.gradle.kts`（版本注入、release 签名
> 环境变量接线、ABI 可选属性）+ `.github/workflows/release.yml`
> （手动触发）。**尚未生成真实 release keystore**——那一步只能由
> 项目所有者在本机做（见「生成 keystore」），任何人/Agent 都不要
> 代生成后提交仓库或贴进聊天。
>
> 现状基线：`versionCode=1` / `versionName=0.1.0`（本地缺省值）、
> 固定 debug 签名 `android/app/debug-signing.p12`（密码公开、仅调试）、
> WebRTC AAR 约 43.7MB（arm64-v8a / armeabi-v7a / x86 / x86_64 四 ABI）。

## 三条红线

1. **release keystore 永不入库、永不贴聊天/Issue**。`.gitignore` 已挡
   `*.keystore` / `*.jks` / `*.p12` / `*.pfx` / keystore 的 base64 文本
   （唯一例外是公开密码的 debug 签名）。推送前 `git status` 人工扫一遍。
2. **发布包绝不回落 debug 签名**。Secrets 缺失时 release workflow 在
   构建前明确失败；Gradle 侧 `-PrequireReleaseSigning=true` 在配置阶段
   拦截；未配置签名时 release 只产出 `*-unsigned.apk`，workflow 验签步
   会拒绝它。debug 签名包只能叫调试包，不能冒充正式版分发。
3. **已发布过的 versionCode 绝不复用、绝不回退**。系统只允许
   versionCode 不小于已装版本时覆盖升级；回退 = 所有老用户装不上，
   只能卸载重装丢数据。

## 版本策略

### versionName（给人看）：语义化版本

格式 `MAJOR.MINOR.PATCH`，可带 `-beta.1` / `-rc.1` 后缀；
`MINOR`、`PATCH` 各自不超过 99（versionCode 公式预留两位，见下）。

| 段 | 何时递增 | 例 |
|---|---|---|
| MAJOR | 不兼容的大改版（数据格式/插件协议破坏性变更）、或正式版里程碑 | 0.x → 1.0.0（缺演奏的「五音不全」正式发布起点，2026-12-21 定版；演奏 1.0 后补齐，是否更名「五音齐全」待定） |
| MINOR | 新功能（新频道、新能力、新平台形态） | 0.1.0 → 0.2.0 |
| PATCH | 修 bug、小优化，无新功能 | 0.2.0 → 0.2.1 |
| 后缀 | 预发布：`-beta.N` / `-rc.N`，正式版去掉后缀 | 0.2.0-beta.1 → 0.2.0 |

1.0 之前（0.x）MINOR 可以带不兼容变更，但要在 Release 说明里写明；
1.0 之后严格按上表。Git tag 与 versionName 对齐：`v0.2.0`。

### versionCode（给系统比大小）：由 versionName 推导，单调递增

```
base        = MAJOR*1_000_000 + MINOR*10_000 + PATCH*100 + BUILD
versionCode = base*10 + ABI 偏移      （universal 偏移 0，见 ABI 一节）
```

`BUILD` 是**同 versionName 重发序号**（0..99）：同一版本发出去后发现
打包问题要重发、或 beta→正式版共用核心版本号时递增；正常新版本
BUILD 归 0。例：

| versionName | BUILD | versionCode（universal） |
|---|---|---|
| 0.1.0 | 0 | 100000 |
| 0.1.0（重发） | 1 | 100010 |
| 0.2.0-beta.1 | 0 | 200000 |
| 0.2.0 | 1 | 200010 |
| 0.2.1 | 0 | 201000 |
| 1.0.0 | 0 | 10000000 |

注意 beta 与正式版若核心号相同，必须靠 BUILD 拉开（上表 0.2.0 正式版
BUILD=1），否则 beta 用户装不上正式版。Android 上限 2100000000，
本公式 MAJOR 到 209 都够用；MINOR/PATCH/BUILD 超 99 时进位到更高段，
不要硬塞（workflow 会拦截超限）。

### 注入方式（已落地 build.gradle.kts）

优先级：**Gradle property > 环境变量 > 本地缺省**。

```bash
# 方式一：property（版本号不是秘密，可走命令行）
gradle :app:assembleRelease -PversionName=0.2.0 -PversionCode=200000

# 方式二：环境变量（release workflow 用这种，算码后写入 GITHUB_ENV）
VERSION_NAME=0.2.0 VERSION_CODE=200000 gradle :app:assembleRelease
```

- 缺省 `0.1.0` / `1` 只供本地与 debug CI：现有 `android.yml` 不传参，
  行为与改动前完全一致（debug 包同 versionCode + 同固定签名可反复
  覆盖安装，不丢插件数据）。
- 格式不合法（versionName 非语义化、versionCode 非正整数）配置阶段
  直接报错，不会默默产出怪包。
- 正式发布不要手填 versionCode：release workflow 按公式从
  `version_name` + `build_number` 输入算码注入，手填容易错位撞码。

## ABI 取舍（WebRTC 43.7MB 四 ABI 的去留）

### 问题

WebRTC AAR 约 43.7MB 含四 ABI native 库，QuickJS 等也有 native 库；
全 ABI universal 包体积显著膨胀（具体 APK 大小以 CI 实测为准）。
手机/平板/电视真实设备几乎全是 ARM，x86/x86_64 只对模拟器有意义；
但电视盒子有大量 **armeabi-v7a（32 位）** 存量——不少盒子 SoC 是
64 位、系统却是 32 位 userspace，只装得下 armeabi-v7a 包。
砍 armeabi-v7a = 把这类盒子用户整体挡在门外，与「电视是主客户端」
的定位冲突，**必须保留**。

### 三种方案对比

| | universal 全 ABI（现状） | universal 只留 ARM 双 ABI（推荐） | ABI splits 拆包 |
|---|---|---|---|
| 做法 | 不设 abiFilters | `-PabiFilters=arm64-v8a,armeabi-v7a` | `-PabiSplits=true`，出 arm64 / armeabi / universal 三包 |
| 包体积 | 最大（含 x86 双份 WebRTC） | 中（砍掉 x86 约半数 native 库） | 单包最小（只含一份 native 库） |
| 用户选包 | 不用选，一个包全设备 | 不用选，一个包全 ARM 设备 | 要选对 ABI，选错装不上；TV 遥控器操作下选错成本高 |
| versionCode | 单码 | 单码 | 每包不同码（偏移方案见下），更新检查要按 ABI 匹配 |
| 模拟器 | 可装 | 装不了（用 debug 包开发） | universal 包也只含 ARM，同样装不了 |
| 维护成本 | 最低 | 低（一个开关） | 最高（三包测试矩阵、发布说明、下载页都要分 ABI） |

注：若将来上 Google Play，正确形态是 AAB（商店按设备下发），
splits 只是自托管/GitHub Release 分发下的手动等价物；本项目当前
是 GitHub Release 侧载分发，暂不需要 AAB。

### 推荐（已按此落地为可选属性，缺省不改变 debug 构建）

- **debug CI / 本地：保持现状**全 ABI universal（模拟器、真机通吃，
  `android.yml` 不传任何 ABI 参数，零回归）。
- **release 默认档 `universal-arm`**：单 universal 包 +
  `abiFilters=arm64-v8a,armeabi-v7a`。一个包覆盖手机/平板/电视盒子，
  不用用户选包，体积砍掉 x86 部分。代价：x86 模拟器/ChromeOS 装不了
  正式版（开发用 debug 包即可，可接受）。
- **可选档 `splits-arm`**：体积再成问题（或要给低存储盒子减负）时
  启用拆包；**`universal-all`** 保留给确需 x86 的特殊分发。
- 三档都已在 `build.gradle.kts` 以 property 实现
  （`-PabiFilters=...` / `-PabiSplits=true`，互斥、传错报错），
  release workflow 的 `abi_mode` 输入直接映射，默认 `universal-arm`。

### splits 的 versionCode 偏移方案

拆包时注入的 versionCode 必须是 universal 码（末位 0），各包加偏移：

| 包 | 偏移 | 例（0.1.0） |
|---|---|---|
| universal | +0 | 100000 |
| armeabi-v7a | +1 | 100001 |
| arm64-v8a | +2 | 100002 |
| x86 / x86_64（当前不拆，预留） | +3 / +4 | — |

arm64 偏移大于 armeabi 是关键：arm64 设备两种包都能装，系统与
更新器按 versionCode 大者优先，保证它拿到 64 位包。universal 最低，
只作「拿不准 ABI 时装它不会错」的兜底。偏移由
`build.gradle.kts` 的 `androidComponents` 在拆包时自动加，
workflow/人工都不用手算拆包码。

## Release 签名

### 生成 keystore（项目所有者本机，一次性）

在**自己的电脑**上生成（需 JDK 的 `keytool`），不要在 CI、不要让
Agent 代生成、不要生成在仓库目录里：

```bash
# 放仓库外的私人目录，如 ~/keys/（Windows 用自己的私人目录）
mkdir -p ~/keys && cd ~/keys
keytool -genkeypair -v \
  -keystore wuyinbuquan-release.p12 -storetype PKCS12 \
  -alias wuyinbuquan-release \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=WuYinBuQuan, O=shanmuxin86, C=CN"
```

- 密码：keystore 密码与 key 密码**设成同一个**强密码（PKCS12 现代
  工具链下两者本就趋同，分开设只增加记错概率）；用密码管理器生成
  并保存，不要用生日/项目名。
- `-validity 10000`（约 27 年）：签名证书过期后无法再给老用户出
  覆盖升级包，有效期要覆盖项目整个生命周期。
- alias 固定 `wuyinbuquan-release`，以后所有版本都用同一把钥匙。
- 生成后立刻记录证书指纹（发布时核对 workflow 摘要用）：

```bash
keytool -list -v -keystore wuyinbuquan-release.p12 -alias wuyinbuquan-release
# 记下 SHA256 指纹，填到本文末尾「指纹记录」并同步到密码管理器备注
```

### GitHub Secrets 配置

仓库 `Settings -> Secrets and variables -> Actions -> New repository secret`，
共四个（名字与 workflow / build.gradle.kts 严格一致，改名要三处一起改）：

| Secret 名 | 内容 |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | keystore 文件的 base64 全文（单行） |
| `RELEASE_STORE_PASSWORD` | keystore 密码 |
| `RELEASE_KEY_ALIAS` | `wuyinbuquan-release` |
| `RELEASE_KEY_PASSWORD` | key 密码（与上同值） |

base64 编码（在本机 keystore 所在目录执行，输出直接粘进 Secret，
不要存成文件放仓库、不要贴聊天）：

```bash
# Linux / macOS / Termux
base64 -w0 wuyinbuquan-release.p12        # macOS 无 -w0 时用 base64 -i 文件 | tr -d '\n'
# Windows PowerShell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("wuyinbuquan-release.p12")) | Set-Clipboard
```

CI 侧流程（`release.yml` 已实现）：先查四个 Secret 齐全（缺失明确
失败、只报名字不报值）→ base64 解码到 runner 临时目录
`$RUNNER_TEMP/release-signing.p12`（chmod 600，job 结束即销毁，
不进仓库目录）→ 以环境变量 `RELEASE_STORE_FILE` /
`RELEASE_STORE_PASSWORD` / `RELEASE_KEY_ALIAS` / `RELEASE_KEY_PASSWORD`
注入 Gradle（密码不走 `-P`，避免进进程列表）→
`assembleRelease -PrequireReleaseSigning=true` → `apksigner verify`
逐包验签（unsigned 或 debug 签名直接失败）→ 摘要输出每包
versionCode/Name、证书 SHA-256、文件 SHA-256 → 上传 artifact。
workflow 只手动触发、只读仓库权限、**不自动建 GitHub Release**；
人工核对摘要与真机覆盖升级后，再把 artifact 里的 APK 发到 Release，
tag 用 `v<versionName>`。

本地出 release 包（可选，一般走 CI）：同样四项环境变量指向本机
keystore 即可，命令见上「注入方式」（keystore 格式缺省 PKCS12，
旧 JKS 格式另设环境变量 `RELEASE_STORE_TYPE=JKS`；按本文命令
生成的就是 PKCS12，不用设）；不要把密码写进
`gradle.properties` / `keystore.properties` 提交（已被 .gitignore 挡，
但也别在本机仓库目录里留明文）。

### 签名一致性与覆盖升级

Android 覆盖升级（保留数据）三条件：**applicationId 相同
（`com.wuyinbuquan.music.android.mobile`，2026-12-18 定版；namespace 代码包名仍 com.musicfusion.app）+ 签名证书相同 + 新 versionCode >= 已装**。

- **release → release**：同一把钥匙 + versionCode 递增，覆盖升级
  保留插件、歌单、下载等全部数据。这是正式分发的主路径。
- **debug → release（或反之）**：签名不同，**不能覆盖**，必须先
  卸载（数据全丢）。迁移前先在 App「我的」页导出插件备份 JSON
  （已实现，含插件脚本与启停状态；Cookie/账号配置不进备份，
  恢复后需重新配置），装好正式版再导入。给早期测试用户发正式版
  时要在说明里写清这一步。
- **splits 包之间**：同签名、versionCode 按偏移不同；arm64 设备
  装了 armeabi 包后可被 arm64 包覆盖（码更大），反向不行；
  universal 包码最低，装过拆包的用户不能再覆盖回同版本 universal，
  只能等下一版本。所以一旦某版本发了 splits，同版本不要再补发
  universal 冒充更新。
- 换 applicationId / 换签名 = 系统眼里的另一个 App，老用户无法
  升级，只能双装迁移——非生死关头不要动这两样。

### 备份警告（最重要的一节）

**keystore 丢失或密码遗忘 = 永远无法再给已装用户出覆盖升级包。**
没有找回渠道：Google/GitHub 都帮不了你，新钥匙签的包老用户装不上
（签名不一致），只能改包名当新 App 重新分发、老用户卸载重装丢数据。

- 至少**两份离线备份**：如密码管理器附件 + 加密 U 盘/移动硬盘，
  放在不同物理位置；密码与 keystore 文件分开存（密码进密码管理器，
  文件备份不附带明文密码）。
- **GitHub Secrets 不是备份**：Secret 只能写不能读回，仓库没了/
  账号出问题就全没了；它只是 CI 的注入通道。
- 定期验证备份可用：`keytool -list -keystore <备份文件>` 能打开、
  指纹与记录一致，再放心。
- keystore 泄露（误提交、误发）的后果同样严重：任何人都能签出
  「官方升级包」。一旦泄露且已有用户安装，没有干净的补救——
  只能换钥匙并接受老用户迁移成本。所以红线 1 没有例外。

## 发布前清单

- [ ] versionName 按语义化递增，BUILD 正确（重发才递增），
      推导 versionCode 大于上一个已发布版本（查上次 Release 说明）
- [ ] 四个 Secrets 已配置（首次发布前），keystore 双备份已验证
- [ ] 手动触发 `release` workflow，`abi_mode` 选定（默认 universal-arm）
- [ ] workflow 摘要核对：versionCode/Name 正确、证书 SHA-256 与
      下方指纹记录一致、每包 SHA-256 已记录
- [ ] 真机覆盖升级实测：手机（arm64）+ 电视盒子（armeabi-v7a 如有）
      从上一正式版直接覆盖安装，插件/歌单数据保留、能正常播放
- [ ] 建 GitHub Release：tag `v<versionName>`，上传 APK，
      说明写清更新内容、ABI 选包（splits 时）、debug 迁移提醒（如适用）

## 指纹记录（生成 keystore 后填写）

| 项 | 值 |
|---|---|
| alias | `wuyinbuquan-release` |
| 证书 SHA-256 指纹 | （待生成后填入，格式 `AA:BB:...`；指纹是公开信息，可入库） |
| 生成日期 / 有效期至 | （待填） |
