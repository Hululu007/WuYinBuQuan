# 五音不全 · 工程化文档索引

所有工程化文档归类存放于 `docs/`。需求拍板先记入 `decisions.md`，
再同步原型、跟踪表、代码、verify 脚本、黄金路径与本索引（见 process.md「数据同步」）。

## 流程与决策

- [process.md](process.md) — 十阶段工程流程、已定版设计要点、数据同步规则
- [decisions.md](decisions.md) — 需求拍板日志（按日期，含作废标注）
- [golden-paths.md](golden-paths.md) — 黄金路径回归清单（真机已验证路径，每包必过）

## 产品与规格

- [phase1-checklist.md](phase1-checklist.md) — 一期功能清单与完成状态
- 原型空间「手机App功能界面设计原型」— 六页界面原型（开发前依据，不在仓库内）
- 进度跟踪表「四类音乐融合项目开发进度跟踪」— 排期事实源（不在仓库内）

## 技术

- [plugin-formats.md](plugin-formats.md) — MusicFree/LX 插件格式研究
- [builtin-shims.md](builtin-shims.md) — QuickJS 内置垫片（axios/cheerio/crypto-js 等）
- [wireless-mic.md](wireless-mic.md) — K歌无线麦信令与 WebRTC
- [toolchain-upgrade.md](toolchain-upgrade.md) — 工具链升级评估（结论：暂不升级）

## 部署与发布

- [deploy.md](deploy.md) — 服务端 Docker 部署
- [publish-guide.md](publish-guide.md) — 仓库发布指南
- [release-signing.md](release-signing.md) — Release 签名（keystore/Secrets，未启用）
- [legal-disclaimer.md](legal-disclaimer.md) — 法律免责声明全文（应用内关于页）
