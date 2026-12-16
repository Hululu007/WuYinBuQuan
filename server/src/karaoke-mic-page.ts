/**
 * 三期 K 歌手机无线麦 WebRTC 页（GET /karaoke/mic，内嵌单页零依赖、
 * 无外部资源，模式同 karaoke-join-page.ts；路由与 CSP 头在 index.ts，
 * CSP 同口径复用 sendHtmlPage）。
 *
 * 流程：URL 带 room + joinToken（与扫码点歌页同一二维码参数，可从
 * /karaoke/join 的无线麦链接透传进入）→ 填昵称 → 以 mic 角色
 * POST /api/karaoke/rooms/:id/join 换 memberToken（存 sessionStorage，
 * key 与点歌页分开 mf-karaoke-mic-member-<room>，避免 remote/mic
 * 成员身份串用；刷新后恢复身份、点按钮再开麦，不自动采集）→
 * getUserMedia 采集（echoCancellation/noiseSuppression/
 * autoGainControl 三开关，采集后改开关走 track.applyConstraints）→
 * RTCPeerConnection addTrack → createOffer 经信令 to=host 发送 →
 * 500ms 轮询 GET .../signals?since= 收 answer/ice/bye（轮询兼心跳
 * 保活），onicecandidate 经信令逐条发送。连接状态、电平表
 * （AnalyserNode RMS）、静音/重新连接/挂断（bye + 停轨 + 关 PC）。
 *
 * 信令 payload 契约（本页实现为准，Android host 待接同一契约，
 * 详见 docs/wireless-mic.md 手机页一节）：
 * - offer（mic→host，to="host"）：payload = {type:"offer", sdp}
 *   即 RTCSessionDescriptionInit 形状，host 可直接
 *   setRemoteDescription(payload) 后 createAnswer；
 * - answer（host→mic，to=mic 的 memberId，即 offer 信令的 from）：
 *   payload = {type:"answer", sdp}，本页 setRemoteDescription；
 * - ice（双向）：payload = RTCIceCandidateInit 形状
 *   {candidate, sdpMid, sdpMLineIndex, usernameFragment}
 *   （candidate.toJSON() 原样）；candidate=null 表示候选收集结束
 *   （end-of-candidates）。本页收 ice 时 remoteDescription 未就绪
 *   先缓冲、answer 到达后 flush；也容忍 payload.candidate 为对象
 *   的嵌套形状，但发送端一律用上面的扁平形状；
 * - bye（双向）：payload = {reason:"hangup"|"pagehide"|"host-ended"}
 *   仅通知，对端关 PC/停混音；成员本身靠心跳超时清理（signaling.ts）。
 * 重新连接 = 同一成员新建 PC 再发一轮 offer，host 应以新 offer
 * 替换该 memberId 的旧 PeerConnection。
 *
 * iceServers 默认空数组：同局域网靠 host candidate 直连，不依赖
 * 公网 STUN/TURN；跨网段时改下方 ICE_SERVERS 或在 URL 加
 * ?ice=stun:<host>:<port>[,turn:...] 覆盖（TURN 账号密码本页
 * 不支持，骨架阶段不做）。
 *
 * 安全上下文硬限制：getUserMedia 只在 HTTPS 或 localhost 等安全
 * 上下文可用，局域网 http://<lan-ip> 下 navigator.mediaDevices
 * 为 undefined，页面明示原因与解决办法（见页内警告区与文档）。
 * 动态文本一律 esc() 转义或 textContent；token 只进请求体/查询
 * 参数不渲染。注意模板字符串内不得出现反引号与美元花括号序列，
 * 内嵌 JS 只用字符串拼接（同 karaoke-join-page.ts）。
 */
export const KARAOKE_MIC_HTML = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>五音不全 · 无线麦克风</title>
<style>
  * { box-sizing: border-box; }
  body { font-family: system-ui, -apple-system, "Segoe UI", sans-serif; margin: 0; background: #10141d; color: #e8ecf3; }
  header { padding: 16px 20px; }
  header h1 { font-size: 20px; margin: 0; }
  main { max-width: 640px; margin: 0 auto; padding: 0 16px 40px; display: grid; gap: 16px; }
  section { background: #171d2a; border: 1px solid #263048; border-radius: 12px; padding: 16px; }
  section h2 { font-size: 16px; margin: 0 0 12px; }
  button { background: #2563eb; color: #fff; border: 0; border-radius: 6px; padding: 8px 14px; cursor: pointer; font-size: 14px; }
  button.secondary { background: #263048; color: #e8ecf3; }
  button.danger { background: #b3261e; color: #fff; }
  button:disabled { opacity: .5; cursor: default; }
  input { padding: 9px 12px; border: 1px solid #33415e; border-radius: 8px; font-size: 15px; background: #0d1119; color: #e8ecf3; max-width: 100%; min-width: 0; }
  .muted, .error { overflow-wrap: anywhere; }
  .row { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
  .row input[type="text"], .row input:not([type]) { flex: 1 1 160px; }
  .muted { color: #93a1b8; font-size: 13px; }
  .error { color: #f08a80; }
  .warn { border-color: #8a6d1d; background: #241d0d; }
  .warn h2 { color: #f2c94c; }
  .options { display: flex; flex-wrap: wrap; gap: 14px; margin: 12px 0; font-size: 14px; }
  .options label { display: flex; gap: 6px; align-items: center; cursor: pointer; }
  .level-track { height: 14px; border: 1px solid #33415e; border-radius: 999px; background: #0d1119; overflow: hidden; }
  .level-bar { height: 100%; width: 0%; background: #22c55e; transition: width .08s linear; }
  .badge { display: inline-block; padding: 1px 8px; border-radius: 999px; background: #263048; font-size: 12px; margin-left: 6px; }
  [hidden] { display: none !important; }
</style>
</head>
<body data-karaoke-mic-page="music-fusion">
<header><h1>五音不全 · 无线麦克风</h1></header>
<main>
  <section id="secure-warning" class="warn" hidden>
    <h2>当前页面拿不到麦克风权限（非安全上下文）</h2>
    <p class="muted">浏览器只在 <strong>HTTPS</strong> 或 localhost 等安全上下文
    （secure context）下开放 getUserMedia 麦克风采集；用局域网
    http 地址（如 http://192.168.x.x:端口）打开本页时
    navigator.mediaDevices 不可用，点歌可以、开麦不行。这不是房间
    或令牌的问题，换下面任一方式即可：</p>
    <ul class="muted">
      <li>给服务端套一层 HTTPS 反向代理（域名 + 受信任证书，或自建
      CA 并在手机上安装信任），二维码改拼 https 地址再扫；</li>
      <li>开发调试时用 Chrome 的 insecure-origins-treated-as-secure
      标志把局域网地址临时当安全上下文（仅调试、勿长期用）；</li>
      <li>或改用主 App 内的 K 歌麦克风模式（原生采集不受此限）。</li>
    </ul>
  </section>
  <section id="join-section">
    <h2>加入并开启麦克风</h2>
    <div class="row">
      <input id="nickname-input" placeholder="你的昵称" maxlength="32" autocomplete="off">
      <button id="start-btn" type="button">加入并开麦</button>
    </div>
    <div class="options">
      <label><input type="checkbox" id="opt-echo" checked> 回声消除</label>
      <label><input type="checkbox" id="opt-noise" checked> 降噪</label>
      <label><input type="checkbox" id="opt-gain" checked> 自动增益</label>
    </div>
    <p class="muted">唱歌时若觉得人声被压，可关掉降噪/自动增益再试；
    开麦后改开关会即时应用到采集轨。手机扬声器请保持静音防串音。</p>
    <p id="join-status" class="muted">填昵称后点「加入并开麦」，浏览器会询问麦克风权限。</p>
  </section>
  <section id="mic-section" hidden>
    <h2>麦克风<span id="conn-badge" class="badge">new</span></h2>
    <p id="conn-status" class="muted">连接状态：未连接（new）</p>
    <div class="level-track"><div id="level-bar" class="level-bar"></div></div>
    <p id="level-text" class="muted">电平 0%</p>
    <div class="row">
      <button id="mute-btn" type="button" class="secondary">静音</button>
      <button id="restart-btn" type="button" class="secondary">重新连接</button>
      <button id="hangup-btn" type="button" class="danger">挂断</button>
    </div>
    <p id="mic-status" class="muted"></p>
    <p id="room-status" class="muted"></p>
  </section>
</main>
<script>
(function () {
  'use strict';
  // ICE 服务器：默认空 = 只用局域网 host candidate 直连（同 WiFi
  // 场景不需要公网 STUN/TURN）。跨网段时改这里，例如：
  // var ICE_SERVERS = [{ urls: 'stun:stun.example.com:3478' }];
  // 也可在 URL 加 ?ice=stun:host:3478 临时覆盖（逗号分隔多个，
  // TURN 账号密码暂不支持）。
  var ICE_SERVERS = [];

  var params = new URLSearchParams(window.location.search);
  var roomId = params.get('room') || '';
  var joinToken = params.get('token') || '';
  var memberToken = '';
  var memberId = '';
  var nickname = '';
  var since = 0;
  var pollTimer = null;
  var stream = null;
  var pc = null;
  var audioCtx = null;
  var analyser = null;
  var levelTimer = null;
  var muted = false;
  var active = false;
  var pendingRemoteIce = [];
  var wakeLock = null;
  var pollInFlight = false;
  var pollGeneration = 0;
  var connectSeq = 0;

  function $(id) { return document.getElementById(id); }
  function esc(value) {
    return String(value == null ? '' : value)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function api(path, options) {
    return fetch(path, options).then(function (res) {
      return res.json().catch(function () { return null; }).then(function (data) {
        if (!res.ok || !data || data.ok === false) {
          var message = data && data.error && data.error.message
            ? data.error.message : 'HTTP ' + res.status;
          var err = new Error(message);
          err.status = res.status;
          throw err;
        }
        return data;
      });
    });
  }
  function roomPath(suffix) {
    return '/api/karaoke/rooms/' + encodeURIComponent(roomId) + suffix;
  }
  function setJoinStatus(text, isError) {
    $('join-status').innerHTML = isError
      ? '<span class="error">' + esc(text) + '</span>' : esc(text);
  }
  function setMicStatus(text, isError) {
    $('mic-status').innerHTML = isError
      ? '<span class="error">' + esc(text) + '</span>' : esc(text);
  }

  function iceServers() {
    var raw = params.get('ice') || '';
    if (!raw) return ICE_SERVERS;
    var urls = raw.split(',').map(function (u) { return u.trim(); })
      .filter(function (u) { return /^(stun|turn|turns):/i.test(u); });
    return urls.length ? [{ urls: urls }] : ICE_SERVERS;
  }

  function audioConstraints() {
    return {
      audio: {
        echoCancellation: $('opt-echo').checked,
        noiseSuppression: $('opt-noise').checked,
        autoGainControl: $('opt-gain').checked,
        channelCount: { ideal: 1 },
      },
      video: false,
    };
  }

  function secureContextOk() {
    return !!window.isSecureContext &&
      !!(navigator.mediaDevices && navigator.mediaDevices.getUserMedia) &&
      typeof window.RTCPeerConnection === 'function';
  }

  function saveMember() {
    try {
      window.sessionStorage.setItem('mf-karaoke-mic-member-' + roomId,
        JSON.stringify({ memberToken: memberToken, memberId: memberId, nickname: nickname }));
    } catch (e) {}
  }
  function clearMember() {
    memberToken = '';
    memberId = '';
    since = 0;
    try { window.sessionStorage.removeItem('mf-karaoke-mic-member-' + roomId); } catch (e) {}
  }

  function joinRoom() {
    nickname = $('nickname-input').value.trim() || '手机麦';
    try { window.localStorage.setItem('mf-karaoke-nickname', nickname); } catch (e) {}
    return api(roomPath('/join'), {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({ token: joinToken, role: 'mic', nickname: nickname }),
    }).then(function (data) {
      memberToken = data.memberToken;
      memberId = data.member && data.member.memberId ? data.member.memberId : '';
      since = 0;
      saveMember();
      if (data.room) renderRoom(data.room);
    });
  }

  // 开麦前先把信箱里旧信令（上次会话的 answer/ice）排空推进游标，
  // 避免误用到新 PeerConnection 上；成员已被清理（401）则重新加入。
  function drainSignals() {
    return api(roomPath('/signals') + '?memberToken=' +
      encodeURIComponent(memberToken) + '&since=' + since)
      .then(function (data) { since = data.nextSince; });
  }
  function ensureJoined() {
    if (!memberToken) return joinRoom();
    nickname = $('nickname-input').value.trim() || nickname || '手机麦';
    return drainSignals().catch(function (err) {
      if (err.status === 401 || err.status === 404) {
        clearMember();
        return joinRoom();
      }
      throw err;
    });
  }

  function renderRoom(room) {
    var members = room.members || [];
    $('room-status').textContent = '房内 ' + members.length + ' 人' +
      (room.hostName ? ' · 电视：' + room.hostName : '') +
      ' · 你是 ' + nickname + '（无线麦）';
  }

  function sendSignal(type, payload, keepalive) {
    return api(roomPath('/signals'), {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        memberToken: memberToken, to: 'host', type: type, payload: payload,
      }),
      keepalive: !!keepalive,
    });
  }

  function stateLabel(state) {
    return state === 'new' ? '未连接'
      : state === 'connecting' ? '连接中'
      : state === 'connected' ? '已连接，电视应能听到你'
      : state === 'disconnected' ? '已断开，可点重新连接'
      : state === 'failed' ? '连接失败，检查是否同一 WiFi 后点重新连接'
      : state === 'closed' ? '已关闭'
      : state === 'checking' ? '检查网络路径中'
      : state === 'completed' ? '已连接（路径检查完成）'
      : state;
  }
  function renderConnState() {
    var state = pc ? pc.connectionState : 'closed';
    var iceState = pc ? pc.iceConnectionState : 'closed';
    $('conn-badge').textContent = state;
    $('conn-status').textContent = '连接状态：' + stateLabel(state) +
      '（' + state + ' / ICE ' + iceState + '）';
  }

  function normalizeIce(payload) {
    // 返回 RTCIceCandidateInit；null = end-of-candidates。
    if (!payload) return null;
    if (typeof payload === 'string') return { candidate: payload };
    if (payload.candidate && typeof payload.candidate === 'object') {
      return payload.candidate;
    }
    if (payload.candidate == null) return null;
    return {
      candidate: payload.candidate,
      sdpMid: payload.sdpMid != null ? payload.sdpMid : null,
      sdpMLineIndex: typeof payload.sdpMLineIndex === 'number'
        ? payload.sdpMLineIndex : null,
      usernameFragment: payload.usernameFragment || undefined,
    };
  }

  function addRemoteIce(init) {
    if (!pc) return;
    pc.addIceCandidate(init).catch(function (err) {
      // end-of-candidates 与过期候选的报错不打扰用户，只记状态行。
      if (init) setMicStatus('ICE 候选应用失败（可忽略或重新连接）：' + err.message);
    });
  }
  function handleRemoteIce(payload) {
    var init = normalizeIce(payload);
    if (!pc || !pc.remoteDescription) {
      pendingRemoteIce.push(init);
      return;
    }
    addRemoteIce(init);
  }
  function handleAnswer(payload) {
    if (!pc || !payload || !payload.sdp) return;
    if (pc.remoteDescription && pc.signalingState === 'stable') return;
    pc.setRemoteDescription({ type: payload.type || 'answer', sdp: payload.sdp })
      .then(function () {
        var queued = pendingRemoteIce;
        pendingRemoteIce = [];
        queued.forEach(addRemoteIce);
        setMicStatus('电视已应答，等待音频通道连通…');
      })
      .catch(function (err) {
        setMicStatus('应用电视应答失败：' + err.message + '，可点重新连接。', true);
      });
  }

  function pollSignals() {
    if (!memberToken || pollInFlight) return;
    // 500ms 轮询在慢网下必重叠：并发同 since、旧响应后到倒退游标、
    // 重复 answer/ice。在途跳过本轮；generation 让挂断后迟到的
    // 响应不再处理（避免旧 answer/ice 落到新连接上）。
    pollInFlight = true;
    var generation = pollGeneration;
    api(roomPath('/signals') + '?memberToken=' +
      encodeURIComponent(memberToken) + '&since=' + since)
      .then(function (data) {
        if (generation !== pollGeneration) return;
        since = data.nextSince;
        if (data.truncated) {
          setMicStatus('信令有丢失（信箱超限），建议点重新连接。', true);
        }
        (data.signals || []).forEach(function (signal) {
          if (signal.type === 'answer') handleAnswer(signal.payload);
          else if (signal.type === 'ice') handleRemoteIce(signal.payload);
          else if (signal.type === 'bye') {
            teardown(false);
            setJoinStatus('电视已结束无线麦，可重新开麦。');
          }
          // queue 等点歌信令本页不处理（点歌走 /karaoke/join 页）。
        });
      }).catch(function (err) {
        if (generation !== pollGeneration) return;
        if (err.status === 401 || err.status === 410 || err.status === 404) {
          teardown(false);
          clearMember();
          setJoinStatus(err.status === 410
            ? '房间已过期，请让电视重新建房扫码。'
            : '连接已失效，请重新加入。', true);
        }
        // 其它错误（断网/500）等下一轮轮询自愈，不刷屏。
      }).then(function () { pollInFlight = false; });
  }
  function startPolling() {
    if (pollTimer) window.clearInterval(pollTimer);
    pollTimer = window.setInterval(pollSignals, 500);
  }
  function stopPolling() {
    if (pollTimer) window.clearInterval(pollTimer);
    pollTimer = null;
  }

  function setupLevelMeter() {
    var AudioCtor = window.AudioContext || window.webkitAudioContext;
    if (!AudioCtor || !stream) return;
    try {
      audioCtx = new AudioCtor();
      if (audioCtx.resume) audioCtx.resume();
      var source = audioCtx.createMediaStreamSource(stream);
      analyser = audioCtx.createAnalyser();
      analyser.fftSize = 2048;
      source.connect(analyser);
    } catch (e) {
      analyser = null;
      return;
    }
    var buffer = new Uint8Array(analyser.fftSize);
    if (levelTimer) window.clearInterval(levelTimer);
    levelTimer = window.setInterval(function () {
      if (!analyser) return;
      analyser.getByteTimeDomainData(buffer);
      var sum = 0;
      for (var i = 0; i < buffer.length; i++) {
        var v = (buffer[i] - 128) / 128;
        sum += v * v;
      }
      var rms = Math.sqrt(sum / buffer.length);
      var pct = muted ? 0 : Math.min(100, Math.round(rms * 250));
      $('level-bar').style.width = pct + '%';
      $('level-text').textContent = muted ? '电平 0%（静音中）' : '电平 ' + pct + '%';
    }, 100);
  }

  function connect() {
    // generation 防竞态：连点重新连接/连接中挂断时，旧一轮的
    // createOffer 迟到不得把旧 offer 发出或 setLocalDescription 到新 PC。
    var seq = ++connectSeq;
    if (pc) { pc.close(); pc = null; }
    pendingRemoteIce = [];
    pc = new RTCPeerConnection({ iceServers: iceServers() });
    var myPc = pc;
    stream.getAudioTracks().forEach(function (track) {
      myPc.addTrack(track, stream);
    });
    myPc.onicecandidate = function (event) {
      if (pc !== myPc) return;
      var payload = event.candidate ? event.candidate.toJSON()
        : { candidate: null, sdpMid: null, sdpMLineIndex: null };
      sendSignal('ice', payload).catch(function (err) {
        setMicStatus('ICE 候选发送失败：' + err.message, true);
      });
    };
    myPc.onconnectionstatechange = renderConnState;
    myPc.oniceconnectionstatechange = renderConnState;
    renderConnState();
    return myPc.createOffer({ offerToReceiveAudio: false })
      .then(function (offer) {
        if (seq !== connectSeq || pc !== myPc) return null;
        return myPc.setLocalDescription(offer).then(function () { return offer; });
      })
      .then(function (offer) {
        if (!offer || seq !== connectSeq || pc !== myPc) return null;
        return sendSignal('offer', { type: offer.type, sdp: offer.sdp });
      })
      .then(function () {
        if (seq !== connectSeq || pc !== myPc) return;
        setMicStatus('已向电视发出连接请求，等待应答…（电视未开 K 歌时请求会排队）');
      });
  }

  function requestWakeLock() {
    try {
      if (navigator.wakeLock && navigator.wakeLock.request) {
        navigator.wakeLock.request('screen').then(function (lock) {
          wakeLock = lock;
        }).catch(function () {});
      }
    } catch (e) {}
  }

  function start() {
    if (active) return;
    if (!roomId || !joinToken) {
      setJoinStatus('二维码链接不完整，请重新扫电视上的二维码。', true);
      return;
    }
    if (!secureContextOk()) {
      $('secure-warning').hidden = false;
      setJoinStatus('当前为非安全上下文（局域网 http），浏览器不开放麦克风，见上方解决办法。', true);
      return;
    }
    $('start-btn').disabled = true;
    setJoinStatus('加入房间中…');
    ensureJoined()
      .then(function () {
        setJoinStatus('请求麦克风权限中…');
        return navigator.mediaDevices.getUserMedia(audioConstraints());
      })
      .then(function (mediaStream) {
        stream = mediaStream;
        active = true;
        muted = false;
        $('mute-btn').textContent = '静音';
        $('join-section').hidden = true;
        $('mic-section').hidden = false;
        setMicStatus('');
        setupLevelMeter();
        requestWakeLock();
        startPolling();
        return connect();
      })
      .catch(function (err) {
        teardown(false);
        var hint = err && err.name === 'NotAllowedError'
          ? '麦克风权限被拒绝，请在浏览器站点设置里允许麦克风后重试。'
          : err && err.name === 'NotFoundError'
            ? '没有找到麦克风设备。'
            : err && err.name === 'NotReadableError'
              ? '麦克风被其他应用占用，关掉占用它的应用后重试。'
              : err && err.status === 410
                ? '房间已过期，请让电视重新建房扫码。'
                : err && err.status === 401
                  ? '二维码已失效，请重新扫码。'
                  : err && err.status === 409
                    ? '无线麦路数已满，稍后再试。'
                    : '开麦失败：' + (err && err.message ? err.message : err);
        setJoinStatus(hint, true);
      });
  }

  function teardown(sendBye, reason) {
    pollGeneration++;
    connectSeq++;
    if (sendBye && memberToken && (pc || stream)) {
      sendSignal('bye', { reason: reason || 'hangup' }, true)
        .catch(function () {});
    }
    stopPolling();
    if (levelTimer) window.clearInterval(levelTimer);
    levelTimer = null;
    analyser = null;
    if (audioCtx && audioCtx.close) audioCtx.close().catch(function () {});
    audioCtx = null;
    if (pc) { pc.close(); pc = null; }
    if (stream) {
      stream.getTracks().forEach(function (t) { t.stop(); });
      stream = null;
    }
    if (wakeLock && wakeLock.release) wakeLock.release().catch(function () {});
    wakeLock = null;
    pendingRemoteIce = [];
    active = false;
    muted = false;
    $('level-bar').style.width = '0%';
    $('level-text').textContent = '电平 0%';
    $('mic-section').hidden = true;
    $('join-section').hidden = false;
    $('start-btn').disabled = !secureContextOk() || !roomId || !joinToken;
    // 成员身份保留在 sessionStorage，重新开麦复用同一 mic 席位。
  }

  $('start-btn').addEventListener('click', start);
  $('mute-btn').addEventListener('click', function () {
    if (!stream) return;
    muted = !muted;
    stream.getAudioTracks().forEach(function (t) { t.enabled = !muted; });
    $('mute-btn').textContent = muted ? '取消静音' : '静音';
  });
  $('restart-btn').addEventListener('click', function () {
    if (!active || !stream) return;
    $('restart-btn').disabled = true;
    setMicStatus('重新连接中…');
    connect().catch(function (err) {
      setMicStatus('重新连接失败：' + err.message, true);
    }).then(function () { $('restart-btn').disabled = false; });
  });
  $('hangup-btn').addEventListener('click', function () {
    teardown(true, 'hangup');
    setJoinStatus('已挂断。重新开麦将复用本机席位。');
  });
  ['opt-echo', 'opt-noise', 'opt-gain'].forEach(function (id) {
    $(id).addEventListener('change', function () {
      if (!stream) return;
      var track = stream.getAudioTracks()[0];
      if (track && track.applyConstraints) {
        track.applyConstraints(audioConstraints().audio).catch(function (err) {
          setMicStatus('采集开关应用失败：' +
            (err && err.message ? err.message : err), true);
        });
      }
    });
  });
  window.addEventListener('pagehide', function () {
    if (active && memberToken) {
      sendSignal('bye', { reason: 'pagehide' }, true).catch(function () {});
    }
  });

  try {
    var savedNickname = window.localStorage.getItem('mf-karaoke-nickname');
    if (savedNickname) $('nickname-input').value = savedNickname;
    var saved = window.sessionStorage.getItem('mf-karaoke-mic-member-' + roomId);
    if (saved && roomId) {
      var parsed = JSON.parse(saved);
      if (parsed && parsed.memberToken) {
        memberToken = parsed.memberToken;
        memberId = parsed.memberId || '';
        nickname = parsed.nickname || '';
        if (nickname && !$('nickname-input').value) {
          $('nickname-input').value = nickname;
        }
        setJoinStatus('已恢复无线麦成员身份，点「加入并开麦」开启麦克风。');
      }
    }
  } catch (e) {}
  if (!secureContextOk()) {
    $('secure-warning').hidden = false;
    $('start-btn').disabled = true;
    setJoinStatus('当前为非安全上下文（局域网 http），浏览器不开放麦克风，见上方解决办法。', true);
  }
  if (!roomId || !joinToken) {
    setJoinStatus('请扫电视上的二维码进入本页（链接需带房间信息）。', true);
    $('start-btn').disabled = true;
  }
})();
</script>
</body>
</html>
`;
