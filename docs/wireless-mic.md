# 手机无线麦延迟原型方案（三期 K 歌，提前验证）

> 状态：方案 + Node 算法原型（`tools/wireless-mic-verify.mjs` 实跑）；
> 信令服务端接口已落地（`server/src/signaling.ts`：建房/扫码加入/
> SDP·ICE·点歌信令普通轮询转发/心跳，内存态房间，普通轮询不用 WS
> 因零依赖约束，`tools/karaoke-signaling-verify.mjs` 28 项实跑），
> 手机无线麦 WebRTC 页骨架已落地（`GET /karaoke/mic`，
> `server/src/karaoke-mic-page.ts`，见第八节；Android host 侧
> WebRTC 本体已接静态代码 `karaoke/WebRtcMicHost.kt`
> （依赖 io.github.webrtc-sdk:android:125.6422.07，CI 编译通过、
> 真浏览器/真机延迟未测），
> Android 音高检测 Kotlin 镜像已落静态代码
> （`karaoke/PitchDetector.kt`，CI 编译通过、真人声调参待真机）。
> 已定决策：手机无线麦为主、USB 麦兼容，两者共用混音/混响/打分链路；
> USB 麦先行保底，手机麦原型并行验证延迟，达标再正式接入。
> 本文档只定原型路线与达标线，不写 Android 实现代码。

## 一、场景与拓扑

- 电视/盒子 App 放伴奏并混音输出到音箱；手机扫码（电视显示二维码，
  含局域网地址+会话令牌）连接，手机麦克风收音回传电视。
- 手机同时是点歌遥控器（已定扫码点歌），麦克风与点歌共用同一连接，
  避免客人扫两次码；手机扬声器强制静音防串音。
- 多人：每台手机一条上行音频流，电视侧逐路混音/混响/打分；
  一期原型只验证单路，多路为三期正式版范围。

## 二、传输协议选型

| 方案 | 延迟 | 实现成本 | 风险 |
|---|---|---|---|
| **WebRTC（推荐原型先行）** | 局域网典型 50–120ms（采集+Opus+抖动缓冲+播放） | 中：Android 有现成库，信令走局域网 HTTP/WS 交换 SDP 即可，无需公网 STUN/TURN | 抖动缓冲策略不透明，低延迟调参空间有限；老盒子编解码性能需实测 |
| UDP 自定义（Opus/RTP 裸包） | 可压到 30–80ms，缓冲可控 | 高：丢包隐藏、抖动缓冲、时钟同步、拥塞全自研 | 维护成本高，WiFi 抖动下易爆音 |
| TCP/HTTP 分片 | 200ms+，队头阻塞 | 低 | 延迟不可接受，排除 |

**结论**：原型用 WebRTC 验证端到端延迟与音质下限；若实测 >150ms
且调参无解，再评估 UDP 自定义。音频编码 Opus 48kHz 单声道 32–64kbps，
关闭 WebRTC 默认的长抖动缓冲倾向（优先低延迟、容忍少量丢包隐藏）。

## 三、延迟预算拆解（目标端到端 ≤150ms，优秀 ≤100ms）

| 环节 | 预算 | 说明 |
|---|---|---|
| 手机采集（AudioRecord 低延迟模式） | 10–30ms | `VOICE_COMMUNICATION` 源带系统 AEC/降噪；小 buffer（帧 10ms） |
| 编码 Opus | 5–15ms | 10ms 帧长、低复杂度模式 |
| 局域网传输 | 2–20ms | 同 WiFi 5GHz 优先；2.4GHz 拥堵时抖动放大 |
| 抖动缓冲（电视侧） | 20–60ms | 自适应，目标水位 30ms，超限丢帧追赶 |
| 解码+混音+混响 | 5–15ms | 混响用短卷积/算法混响，避免大 FFT 块 |
| 电视音频输出 | 20–80ms | **最大变量**：电视扬声器/回音壁/蓝牙音箱差异大，蓝牙输出直接放弃低延迟承诺并提示用户 |
| **合计** | **约 60–220ms** | 达标线按有线/电视扬声器输出测，蓝牙单独标注 |

唱歌可接受阈值经验值：≤100ms 跟手，100–150ms 可唱需适应，
>200ms 明显拖拍。打分不依赖绝对延迟（见第五节校准），
延迟主要影响演唱体感与回声啸叫风险。

## 四、回声消除与啸叫抑制

- 手机侧：`VOICE_COMMUNICATION` 音频源启用系统 AEC/NS/AGC；
  手机扬声器静音，参考信号缺失时 AEC 效果有限，主要防手机自身串音。
- 电视侧：伴奏信号为已知参考，做自适应回声抑制（NLMS 类）对
  麦克风回传流做回声抵消，抑制音箱→手机麦的声学回路；
  原型先用增益上限+高通+啸叫频点陷波保底，AEC 为正式版项。
- 增益管理：每路麦自动增益到目标电平，混音总线限幅防削波；
  混响干湿比默认克制，湿声过大加重啸叫。
- Node 原型验证了对齐前提：回声抵消与打分都依赖“回传流相对
  伴奏的时间偏移”估计，交叉相关对齐在 mock 信号上可精确到采样级
  （见验证脚本），真实环境需带通+包络相关抗混响。

## 五、打分校准（延迟不污染分数）

- 打分比较的是音高轨迹与节奏落点，不是绝对到达时间：
  开唱前或首句用交叉相关估计本路延迟偏移（伴奏参考 vs 回传包络），
  打分时间轴整体平移该偏移后再与标准音高线比对。
- 偏移估计每首歌重测一次（网络/输出链路变化会漂移）；
  估计置信度低时回落到设备历史偏移中位数。
- USB 麦延迟近零，同一校准流程自动得到 ~0 偏移，两路共用打分代码。
- Node 原型断言：已知延迟 mock 信号经对齐后残差 ≤1ms 量级、
  校准后音高落点误差显著小于未校准（见验证脚本）。

## 六、原型验证步骤与达标线

1. **桌面算法验证（本步已做）**：交叉相关对齐、延迟模拟、
   校准前后打分误差对比，`node tools/wireless-mic-verify.mjs` 全过。
2. **真机链路原型**（待做；CI 已绿、debug APK 已产出）：电视 App 最小页 + 手机扫码连接，
   WebRTC 单路上行，电视混音输出；用拍手/节拍器测端到端延迟
   （手机发声→音箱出声，录音波形量间隔），5GHz/2.4GHz 各测一组。
3. **达标线**：5GHz + 电视扬声器输出端到端 ≤150ms（目标 ≤100ms），
   连续唱 3 首无断流爆音，啸叫可控（正常握持距离不自激）。
4. **不达标处置**：先调抖动缓冲水位与帧长；仍 >150ms 则评估
   UDP 自定义；再不行手机麦降级为“点歌遥控+打分收音”（本地打分
   不回传混音），K 歌混音以 USB 麦为主——方案已留此保底。
5. **多路与正式版**：单路达标后再扩多手机、AEC、录音混响保存。

## 七、未决项

- WebRTC Android 库选型已定（io.github.webrtc-sdk:android:125.6422.07，四 ABI 含 armeabi-v7a，CI 编译通过）；老盒子真机可用性与延迟待实测。
- 二维码会话令牌已定（joinToken 进二维码、hostToken 只给电视、
  memberToken 按成员发放，见 `server/src/signaling.ts` 文件头）；
  局域网发现（mDNS vs 手输 IP）仍未定，电视拼二维码 origin 时需
  本机局域网地址。
- 手机端是独立小 App 还是主 App 内模式：倾向主 App 内
  “K 歌麦克风”模式，客人装主 App 即可，免维护第二个包。
  （第八节的 Web 页是免装 App 的骨架/原型入口，不替代此决策。）

## 八、手机无线麦页（GET /karaoke/mic，已落地骨架）

`server/src/karaoke-mic-page.ts` 内嵌单页零依赖、无外部资源，
路由与 CSP 在 `server/src/index.ts`（同扫码点歌页口径复用
`sendHtmlPage`，GET/HEAD）。扫码点歌页 `/karaoke/join` 加入区有
「打开无线麦页」链接，透传同一组 `room`/`token` 参数；点歌页里
选 mic 角色仍只是占位加入，真正开麦走本页。

### 流程

1. URL 带 `room` + `token`（joinToken）→ 填昵称（与点歌页共用
   localStorage 昵称）→ 点「加入并开麦」。
2. 先查安全上下文（见下），不满足直接明示、不占 mic 席位；
   满足则以 `role=mic` 调 `POST /api/karaoke/rooms/:id/join`
   换 memberToken，存 sessionStorage
   （`mf-karaoke-mic-member-<room>`，与点歌页成员 key 分开，
   防 remote/mic 身份串用）。刷新后恢复成员身份、点按钮再开麦，
   不自动采集；开麦前先排空信箱旧信令推进 `since` 游标，避免
   上次会话的 answer/ice 误用到新连接，成员已被清理（401）则
   自动重新加入。
3. `getUserMedia({audio:{echoCancellation, noiseSuppression,
   autoGainControl, channelCount:{ideal:1}}})` 采集，三项处理
   各有开关（默认全开；唱歌觉得人声被压可关降噪/自动增益，
   开麦后改开关走 `track.applyConstraints` 即时应用）。
4. `RTCPeerConnection` + `addTrack` → `createOffer
   ({offerToReceiveAudio:false})`（纯上行，手机不收音频）→
   offer 经信令 `to=host` 发出；`onicecandidate` 逐条经信令
   发出；500ms 轮询 `GET .../signals?since=` 收 answer/ice/bye
   （轮询兼心跳保活）。ice 在 remoteDescription 就绪前先缓冲、
   answer 到达后 flush。
5. 页面展示连接状态（new/connecting/connected/disconnected/
   failed/closed + ICE 状态）、电平表（AnalyserNode 时域 RMS，
   100ms 刷新）、静音（`track.enabled` 切换）、重新连接（同一
   成员新建 PC 再发一轮 offer）、挂断（发 bye + 停轨 + 关 PC；
   成员身份保留，重新开麦复用同一 mic 席位）。页面隐藏/关闭
   （pagehide）尽力补发 bye。开麦时尝试 WakeLock 防息屏
   （不支持则忽略）。

`iceServers` 默认空数组：同局域网靠 host candidate 直连，不
依赖公网 STUN/TURN。跨网段时改页面内 `ICE_SERVERS` 常量，或
URL 加 `?ice=stun:<host>:<port>[,turn:...]` 临时覆盖；TURN
账号密码本页暂不支持（骨架阶段）。

### HTTPS / 安全上下文要求（硬限制）

`getUserMedia` 只在安全上下文（secure context）可用：HTTPS，
或 localhost/127.0.0.1。局域网 `http://192.168.x.x:<port>`
不是安全上下文，`navigator.mediaDevices` 为 undefined——点歌
页能用、无线麦页开不了麦。页面检测到非安全上下文会显示警告
区并禁用开麦按钮，明示原因。解决办法（任一）：

- 给服务端套 HTTPS 反向代理：域名 + 受信任证书（如
  Let's Encrypt），或自建 CA（mkcert 类）并在每台手机上安装
  信任；电视拼二维码时改拼 https origin（joinPath 本身是相对
  路径，origin 由电视决定）；
- 开发调试：Chrome `insecure-origins-treated-as-secure` 标志
  把局域网地址临时当安全上下文（仅调试，勿让客人长期用）；
- 主 App 内原生麦克风模式（第七节未决项），原生采集不受此限。

注意自签证书未被手机信任时同样不算安全上下文，扫码会先撞
证书警告页，客人场景应优先受信任证书或已装 CA。

### 与 Android host 的对接契约（host 已接静态代码，以页面实现为准）

信令走既有接口：`POST /api/karaoke/rooms/:id/signals`
（`{memberToken, to, type, payload}`）与
`GET .../signals?memberToken=&since=` 轮询。payload 形状：

| type | 方向 | to | payload |
|---|---|---|---|
| `offer` | mic → host | `"host"` | `{type:"offer", sdp:"..."}`（RTCSessionDescriptionInit 形状，可直接 `setRemoteDescription(payload)`） |
| `answer` | host → mic | mic 的 memberId（offer 信令的 `from`） | `{type:"answer", sdp:"..."}` |
| `ice` | 双向 | 对端（mic 发 `"host"`，host 发 mic memberId） | RTCIceCandidateInit 扁平形状 `{candidate, sdpMid, sdpMLineIndex, usernameFragment}`（`candidate.toJSON()` 原样）；`candidate:null`（`{candidate:null, sdpMid:null, sdpMLineIndex:null}`）表示候选收集结束 |
| `bye` | 双向 | 对端 | `{reason:"hangup"\|"pagehide"\|"host-ended"}`，仅通知关 PC/停混音，成员靠心跳超时清理 |

host 侧接线要点（Android `onRtcSignal` 已转交 `WebRtcMicHost.handleSignal` 实现，CI 编译通过、待真机联调）：

- 按信令 `from`（memberId）维护每路 mic 的 PeerConnection；
  收到 offer → `setRemoteDescription` → `createAnswer` →
  `setLocalDescription` → 以 `type=answer` 定向回该 memberId；
  本地 ICE 候选逐条 `type=ice` 定向回，收集结束补发
  `candidate:null` 一条。
- host 收到 ice 时若该路 remoteDescription 未就绪应先缓冲
  （页面侧对 host 的 ice 同样缓冲，双方对称）。
- 同一 memberId 再次收到 offer = 手机点了重新连接：关旧 PC、
  以新 offer 重建该路，不要当新成员。
- 收到 bye → 关该路 PC、停该路混音/打分；host 结束 K 歌时
  可向各 mic 定向发 `bye{reason:"host-ended"}`，页面会停轨
  并回到加入区。
- host 未加入时手机先发的 offer/ice 进待投信箱，host 加入后
  合并交付（signaling.ts 既有语义），host 无需特殊处理，
  但应尽快轮询处理，避免手机侧长时间 connecting。
- 音频为单路上行 Opus（浏览器协商结果），手机不接收音频；
  多路 mic（上限 8）逐路独立 PC，混音/打分在 host 侧。

验证：`node tools/karaoke-mic-verify.mjs`（页面标记/CSP/HEAD/
脚本可编译 + 上表 payload 形状的信令闭环 mock + 隔离断言）。
Android host 实现要点（`WebRtcMicHost.kt`）：每 member 一 PC、
同 member 新 offer 关旧重建、ice 双向缓冲、bye 关路、关房向
各 mic 发 bye{reason:"host-ended"}；远端轨 AudioTrackSink
旁路 tap 转单声道 float PCM（4096 窗/2048 hop 同 MicCapture
口径）喂 PitchDetector 打分（多路仅最早接入的主唱路产音高
点）与 KaraokeRecorder 录音混音；实时出声靠 WebRTC ADM
默认播放通路，自研实时混音/混响/啸叫抑制未做。
未验证：真浏览器 getUserMedia/RTCPeerConnection 行为、Android
host 应答后的真实音频通路与端到端延迟（第六节真机原型步）。
