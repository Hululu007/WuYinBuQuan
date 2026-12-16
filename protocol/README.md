# @music-fusion/protocol

共享协议包：一期开工第一步定稿，服务端/Web 直接引用 TypeScript 类型，Android 为手写同构 Kotlin 模型靠语义对齐（OpenAPI/JSON Schema 代码生成未做）。校验：`npx tsc --noEmit`（或 `npm run typecheck`），server CI 含此步并已绿。

- `src/recording.ts`：统一歌曲身份 Recording / Source 与匹配键。
- `src/plugin.ts`：插件能力声明（search/play/lyric/download/mv/accompaniment/radio）与插件统一接口、宿主注入 API。
- `src/adapters.ts`：MusicFree/LX 双格式适配语义（LX 无 search，只作换源取链）。
- `src/merge.ts`：聚合搜索归并、换源排序、匹配置信度。
- `src/api.ts`：客户端 ↔ 服务端 API 请求/响应类型（含歌词适配 LRC offset/多时间戳/译文对齐/lxlyric）。
- `src/sync.ts`：独立模式本地数据与服务端的同步合并模型（LWW/歌单并集/墓碑）。
- `src/transcode-tier.ts`：客户端转码档位选择逻辑。
- `src/mv.ts`：二期 MV 同频状态机、漂移校正、音轨接管判定。
- `src/karaoke.ts`：三期 K 歌点歌队列、伴奏候选合并、音高检测/参考行/打分、扫码点歌 queue 信令契约、录音混响参数。
- `src/recognition.ts`：听歌识曲任务/引擎接口（command/AcoustID 适配的服务端类型对齐）。
- `src/visualizer.ts`：可视化引擎纯逻辑（FFT 频带分箱/归一化/平滑）。
- `src/index.ts`：统一导出。

纯逻辑均有对应 Node 验证脚本（tools/ 共 40 个，清单见根 README 验证表）。
