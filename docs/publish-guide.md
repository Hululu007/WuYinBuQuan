# 五音不全 · 建仓推送指引（已建仓，本文保留作历史记录）

> 状态更新（2026-12-16 晚）：**已建仓并推送**——公开仓库
> https://github.com/shanmuxin86/WuYinBuQuan ，许可证选定
> **AGPL-3.0**（根目录 `LICENSE`），server/android 双 CI 已绿，
> 首个 debug APK 在 android CI 的 `android-debug` artifact，
> 真机冒烟进行中。下文盘点与步骤为建仓前实测记录，数字已过期
> （现 tools/ 验证脚本 42 个、Android 60 个 .kt、含固定 debug
> 签名 `android/app/debug-signing.p12`），仅作历史参考；
> 日常推送直接 commit/push 即可，发布走 docs/release-signing.md。

## 打包盘点（2026-12-16 建仓前实测，历史）

| 项 | 数值 |
|---|---|
| 文件总数 | 149 |
| 总体积 | 约 1,889,000 字节（约 1.8 MB） |
| android/ | 70 文件，802,571 字节（58 个 .kt） |
| server/ | 21 文件，479,708 字节 |
| tools/ | 32 文件，394,690 字节（32 个 Node 验证脚本） |
| protocol/ | 15 文件，168,523 字节 |
| docs/ + web/ + .github/ | 9 文件，约 33 KB |
| 最大单文件 | < 500 KB（无大文件，**不需要 Git LFS**） |

敏感项核查：无 `.env`（只有模板 `server/.env.example`，占位符）、
无数据库、无 keystore、无 APK/AAB、无 node_modules/dist、
无本地绝对路径、无真实音源插件与版权曲库（验证数据全虚构）。

## .gitignore 核对结论

已补齐并分组注释：Node 产物、服务端运行时数据
（`*.db*`/`server/data/`/`server/music/`/`*.part`）、
环境与密钥（`.env.*` 但保留 `!.env.example`、keystore）、
Android/Gradle 产物、IDE/系统文件。推送前仍建议
`git status` 人工扫一遍待提交清单再 commit。

## 许可证（已拍板：AGPL-3.0）

项目为自研新项目（不 fork），但兼容 MusicFree/LX 插件格式、
借鉴功能设计。建仓时选定 AGPL-3.0，LICENSE 全文已放仓库根目录。
当时候选（历史）：

- **AGPL-3.0**：与 MusicFree 生态（AGPL-3.0）一致，
  服务端自托管场景防闭源 SaaS 化，社区接受度高；
- **GPL-3.0**：强 copyleft 但不覆盖网络服务；
- **MIT/Apache-2.0**：最宽松，利于传播但可被闭源商用。

选定后把 LICENSE 全文放仓库根目录，并在 README 标注；
未选定前不要公开推送（默认版权保留，他人无权使用/贡献）。

## 建仓步骤（历史记录，已执行完毕）

1. GitHub 新建空仓库（建议名 `wuyin-buquan` 或 `music-fusion`；
   **不要**勾选 README/.gitignore/LICENSE 模板，避免首推冲突；
   公开/私有按用户意愿）。
2. 本地初始化并首推（在项目根目录执行）：

   ```bash
   git init
   git add .
   git status            # 人工核对待提交清单（应约 149 文件）
   git commit -m "五音不全：听歌/MV/K歌/收音机四类融合，一至三期骨架"
   git branch -M main
   git remote add origin https://github.com/<账号>/<仓库名>.git
   git push -u origin main
   ```

3. 推送后 CI 自动触发（`.github/workflows/` 已备）：
   - `server.yml`：Node 24 + ffmpeg，protocol 类型校验 +
     32 个验证脚本全跑（本机已全过，预期绿）；
   - `android.yml`：JDK 17 + Gradle 8.9 `assembleDebug`
     （暂无 Gradle Wrapper，CI 用 setup-gradle）。
     **Android 代码至今未编译，首跑大概率红**——这是预期内
     的校准环节，不是事故：按日志逐项修依赖版本/API 漂移
     （quickjs-kt、Compose、Room、Media3、zxing、Coil/Palette
     均为占位版本），校准清单见 `docs/phase1-checklist.md`。
4. Android 首跑通过后：生成并提交 Gradle Wrapper
   （`gradle wrapper` 后提交 `gradlew` + `gradle/wrapper/`），
   workflow 改用 `./gradlew`；lint 去掉 `continue-on-error`
   建立基线。
5. 签名与发布：方案已落地（2026-12-16），见 `docs/release-signing.md`
   （版本策略、ABI 取舍、keystore 本机生成与双备份、Secrets 命名）；
   `.github/workflows/release.yml` 手动触发出已签名 APK（Secrets 缺失
   明确失败、不回落 debug 签名）。剩项目所有者本机生成真实 keystore
   并配置四个 Secrets 后即可首发。

## 推送前最后检查清单

- [x] 账号与仓库名拍板（shanmuxin86/WuYinBuQuan），许可证选定 AGPL-3.0 并放 LICENSE
- [ ] 每次推送前 `git status` 清单无 `.env`/数据库/曲库/密钥（release keystore 永不入库）
- [x] README 状态段与实际进度一致（2026-12-16 文档总同步）
- [ ] 42 个验证脚本全过（server CI 已全跑并绿）：
      `for f in tools/*-verify.mjs; do node "$f"; done`
      （转码类需 ffmpeg；merge-verify 需先编译 protocol）
- [x] 首推后 server/android 双 CI 已绿；后续推送保持双绿，真机冒烟清单见 docs/phase1-checklist.md
