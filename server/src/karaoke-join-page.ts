/**
 * 三期 K 歌扫码点歌手机页（GET /karaoke/join，电视二维码 joinPath 落点）。
 * 内嵌单页零依赖、无外部资源（模式同 index.ts 的 ADMIN_HTML/PLAYER_HTML，
 * 独立成文件避免 index.ts 继续膨胀；路由与 CSP 头在 index.ts）。
 *
 * 流程：URL 带 room + joinToken（signaling.ts createKaraokeRoom 的
 * joinPath）→ 填昵称选角色（remote 点歌为主，mic 在本页仅占位
 * 加入；真正的无线麦在 /karaoke/mic，加入区链接透传 room/token
 * 跳转，见 karaoke-mic-page.ts）→ POST /api/karaoke/rooms/:id/join
 * 换 memberToken（存 sessionStorage，刷新可恢复轮询；成员被清理后
 * 401 提示重新加入）→ 搜 NAS 曲库（GET /api/library/search 只读放行）
 * 或手动填歌名/歌手（host 以插件聚合搜索解析）→ 点歌经信令
 * POST .../signals type=queue to=host，payload 契约见 protocol
 * KaraokeQueueSignalPayload（action=enqueue/pin/remove/skip，
 * host 回 ack 定向、state 广播全量队列）。
 * 队列查看靠 2s 轮询 GET .../signals?since=（兼心跳保活），
 * 只渲染 host 广播的 state 与自己的 ack；host 未广播前显示
 * 「等待电视同步队列」。顶歌/删除只对自己点的歌显示按钮，
 * 切歌按钮人人可见、host 可拒绝（ack/状态为准）。
 * 动态文本一律 esc() 转义；token 只进请求体/查询参数不渲染。
 */
export const KARAOKE_JOIN_HTML = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>五音不全 · 扫码点歌</title>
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
  button.small { padding: 4px 10px; font-size: 13px; }
  button:disabled { opacity: .5; cursor: default; }
  input, select { padding: 9px 12px; border: 1px solid #33415e; border-radius: 8px; font-size: 15px; background: #0d1119; color: #e8ecf3; max-width: 100%; min-width: 0; }
  .row { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
  .row input[type="text"], .row input:not([type]) { flex: 1 1 160px; }
  .muted { color: #93a1b8; font-size: 13px; }
  .error { color: #f08a80; }
  a { color: #7db3ff; }
  ul.plain { list-style: none; margin: 0; padding: 0; display: grid; gap: 6px; }
  ul.plain li { border: 1px solid #263048; border-radius: 8px; padding: 10px 12px; display: flex; gap: 10px; align-items: center; }
  ul.plain li .grow { flex: 1 1 auto; min-width: 0; overflow-wrap: anywhere; }
  ul.plain li button { flex: none; }
  .muted, .error { overflow-wrap: anywhere; }
  ul.plain li.playing { border-color: #2563eb; background: #16233f; }
  .badge { display: inline-block; padding: 1px 8px; border-radius: 999px; background: #263048; font-size: 12px; margin-left: 6px; }
  [hidden] { display: none !important; }
</style>
</head>
<body data-karaoke-join-page="music-fusion">
<header><h1>五音不全 · 扫码点歌</h1></header>
<main>
  <section id="join-section">
    <h2>加入 K 歌房</h2>
    <div class="row">
      <input id="nickname-input" placeholder="你的昵称" maxlength="32" autocomplete="off">
      <select id="role-select">
        <option value="remote" selected>点歌遥控</option>
        <option value="mic">无线麦克风</option>
      </select>
      <button id="join-btn" type="button">加入</button>
    </div>
    <p class="muted">用手机当无线麦？<a id="mic-page-link" href="/karaoke/mic">打开无线麦页</a>
    （需 HTTPS 安全上下文，局域网 http 下浏览器不给麦克风权限；本页选「无线麦克风」仅占位加入）。</p>
    <p id="join-status" class="muted">扫码后填昵称加入，即可点歌。</p>
  </section>
  <section id="search-section" hidden>
    <h2>点歌</h2>
    <form id="search-form" class="row">
      <input id="search-input" placeholder="搜 NAS 曲库：歌名 / 歌手 / 专辑" autocomplete="off">
      <button id="search-btn" type="submit">搜索</button>
      <button id="show-all-btn" type="button" class="secondary">全部</button>
    </form>
    <p id="search-status" class="muted"></p>
    <div id="track-list"></div>
    <h2 style="margin-top:20px">手动点歌（在线歌曲）</h2>
    <div class="row">
      <input id="manual-title" placeholder="歌名" maxlength="200" autocomplete="off">
      <input id="manual-artist" placeholder="歌手（可选）" maxlength="100" autocomplete="off">
      <button id="manual-btn" type="button">点这首</button>
    </div>
    <p class="muted">手动点歌由电视端用音源插件搜索解析，找不到会回提示。</p>
    <p id="request-status" class="muted"></p>
  </section>
  <section id="queue-section" hidden>
    <div class="row">
      <h2 style="flex:1 1 auto;margin:0">点歌队列</h2>
      <button id="skip-btn" type="button" class="secondary small">切歌</button>
    </div>
    <p id="queue-status" class="muted">等待电视同步队列…</p>
    <div id="queue-list"></div>
    <p id="room-status" class="muted"></p>
  </section>
</main>
<script>
(function () {
  'use strict';
  var params = new URLSearchParams(window.location.search);
  var roomId = params.get('room') || '';
  var joinToken = params.get('token') || '';
  var memberToken = '';
  var memberId = '';
  var nickname = '';
  var since = 0;
  var pollTimer = null;
  var queueItems = [];
  var currentId = '';
  var myRequests = {}; // requestId -> {title, status}
  var tracks = [];
  var pollInFlight = false;
  var trackLoadSeq = 0;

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

  function join() {
    if ($('join-btn').disabled) return;
    if (!roomId || !joinToken) {
      setJoinStatus('二维码链接不完整，请重新扫电视上的二维码。', true);
      return;
    }
    nickname = $('nickname-input').value.trim() || '客人';
    try { window.localStorage.setItem('mf-karaoke-nickname', nickname); } catch (e) {}
    $('join-btn').disabled = true;
    setJoinStatus('加入中…');
    api(roomPath('/join'), {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        token: joinToken,
        role: $('role-select').value,
        nickname: nickname,
      }),
    }).then(function (data) {
      memberToken = data.memberToken;
      memberId = data.member && data.member.memberId ? data.member.memberId : '';
      // 新成员身份从头收信令：沿用旧游标会漏掉新信箱里的 state/ack。
      since = 0;
      queueItems = [];
      currentId = '';
      try {
        window.sessionStorage.setItem('mf-karaoke-member-' + roomId,
          JSON.stringify({ memberToken: memberToken, memberId: memberId, nickname: nickname }));
      } catch (e) {}
      onJoined(data.room);
    }).catch(function (err) {
      $('join-btn').disabled = false;
      var hint = err.status === 410 ? '房间已过期，请让电视重新建房扫码。'
        : err.status === 401 ? '二维码已失效，请重新扫码。'
        : err.status === 409 ? '房间已满，稍后再试。'
        : '加入失败：' + err.message;
      setJoinStatus(hint, true);
    });
  }

  function onJoined(room) {
    $('join-section').hidden = true;
    $('search-section').hidden = false;
    $('queue-section').hidden = false;
    if (room) renderRoom(room);
    loadTracks('');
    pollSignals();
    if (pollTimer) window.clearInterval(pollTimer);
    pollTimer = window.setInterval(pollSignals, 2000);
  }

  function renderRoom(room) {
    var members = room.members || [];
    $('room-status').textContent = '房内 ' + members.length + ' 人' +
      (room.hostName ? ' · 电视：' + room.hostName : '') +
      ' · 你是 ' + nickname;
  }

  function sendQueue(payload) {
    return api(roomPath('/signals'), {
      method: 'POST',
      headers: { 'content-type': 'application/json' },
      body: JSON.stringify({
        memberToken: memberToken, to: 'host', type: 'queue', payload: payload,
      }),
    });
  }

  function requestSong(recordingId, title, artists) {
    var requestId = 'req_' + Date.now().toString(36) + '_' +
      Math.random().toString(36).slice(2, 8);
    myRequests[requestId] = { title: title, status: '已发送，等待电视确认…' };
    renderRequestStatus();
    var payload = {
      action: 'enqueue', requestId: requestId, title: title,
      artists: artists || [], requestedBy: nickname,
    };
    if (recordingId) payload.recordingId = recordingId;
    return sendQueue(payload).then(function () {
      return true;
    }, function (err) {
      myRequests[requestId].status = '发送失败：' + err.message;
      renderRequestStatus();
      return false;
    });
  }

  function renderRequestStatus() {
    var lines = Object.keys(myRequests).slice(-3).map(function (id) {
      var req = myRequests[id];
      return '「' + req.title + '」' + req.status;
    });
    $('request-status').textContent = lines.join('；');
  }

  function renderTracks() {
    if (!tracks.length) {
      $('track-list').innerHTML = '<span class="muted">无匹配曲目，可用下方手动点歌。</span>';
      return;
    }
    $('track-list').innerHTML = '<ul class="plain">' + tracks.map(function (rec, i) {
      var artists = (rec.artists || []).join(' / ') || '未知歌手';
      return '<li><span class="grow"><strong>' + esc(rec.title) + '</strong> ' +
        '<span class="muted">' + esc(artists) +
        (rec.album ? ' · ' + esc(rec.album) : '') + '</span></span>' +
        '<button type="button" class="small" data-request-index="' + i + '">点歌</button></li>';
    }).join('') + '</ul>';
  }

  function loadTracks(query) {
    var seq = ++trackLoadSeq;
    var path = query
      ? '/api/library/search?q=' + encodeURIComponent(query) + '&limit=100'
      : '/api/library/search?limit=100';
    $('search-status').textContent = '加载中…';
    $('search-btn').disabled = true;
    $('show-all-btn').disabled = true;
    api(path).then(function (data) {
      if (seq !== trackLoadSeq) return; // 旧搜索慢响应不得覆盖新结果
      tracks = data.recordings || [];
      $('search-status').textContent = '共 ' + tracks.length + ' 首' +
        (query ? '（搜索：' + query + '）' : '') + '。';
      renderTracks();
    }).catch(function (err) {
      if (seq !== trackLoadSeq) return;
      $('search-status').innerHTML =
        '<span class="error">曲库加载失败：' + esc(err.message) + '</span>';
    }).then(function () {
      if (seq === trackLoadSeq) {
        $('search-btn').disabled = false;
        $('show-all-btn').disabled = false;
      }
    });
  }

  function statusLabel(status) {
    return status === 'playing' ? '正在唱' : status === 'queued' ? '排队中'
      : status === 'done' ? '已唱' : status === 'skipped' ? '已切' : status;
  }

  function renderQueue() {
    var active = queueItems.filter(function (item) {
      return item.status === 'playing' || item.status === 'queued';
    });
    if (!active.length) {
      $('queue-list').innerHTML = '<span class="muted">队列为空，点一首吧。</span>';
      return;
    }
    $('queue-list').innerHTML = '<ul class="plain">' + active.map(function (item) {
      var mine = item.requestedBy === nickname;
      var artists = (item.artists || []).join(' / ');
      var badges = '<span class="badge">' + esc(statusLabel(item.status)) + '</span>' +
        (item.requestedBy ? '<span class="badge">' + esc(item.requestedBy) + '</span>' : '');
      var actions = '';
      if (mine && item.status === 'queued') {
        actions = '<button type="button" class="small secondary" data-pin-id="' +
          esc(item.id) + '">顶歌</button>' +
          '<button type="button" class="small secondary" data-remove-id="' +
          esc(item.id) + '">删除</button>';
      }
      return '<li' + (item.id === currentId || item.status === 'playing'
        ? ' class="playing"' : '') + '><span class="grow"><strong>' +
        esc(item.title) + '</strong> <span class="muted">' + esc(artists) +
        '</span>' + badges + '</span>' + actions + '</li>';
    }).join('') + '</ul>';
  }

  function handleQueuePayload(payload) {
    if (!payload || typeof payload !== 'object') return;
    if (payload.action === 'state' && Array.isArray(payload.items)) {
      queueItems = payload.items;
      currentId = payload.currentId || '';
      $('queue-status').textContent = '队列已同步（' + queueItems.length + ' 首记录）。';
      renderQueue();
    } else if (payload.action === 'ack' && myRequests[payload.requestId]) {
      var req = myRequests[payload.requestId];
      req.status = payload.status === 'queued' ? '已加入队列'
        : payload.status === 'duplicate' ? '已在队列中（重复点歌）'
        : '电视未能加入' + (payload.message ? '：' + payload.message : '');
      renderRequestStatus();
    }
  }

  function pollSignals() {
    if (!memberToken || pollInFlight) return;
    // 2s 轮询在慢网下会重叠：并发请求同 since、旧响应后到会把游标
    // 倒退并重复处理 ack/state。在途时跳过本轮，下一轮自然补上。
    pollInFlight = true;
    api(roomPath('/signals') + '?memberToken=' +
      encodeURIComponent(memberToken) + '&since=' + since)
      .then(function (data) {
        since = data.nextSince;
        if (data.truncated) {
          $('queue-status').innerHTML =
            '<span class="error">信令有丢失（信箱超限），队列可能不完整，电视下次同步后恢复。</span>';
        }
        (data.signals || []).forEach(function (signal) {
          if (signal.type === 'queue') handleQueuePayload(signal.payload);
        });
      }).catch(function (err) {
        if (err.status === 401 || err.status === 410 || err.status === 404) {
          if (pollTimer) window.clearInterval(pollTimer);
          pollTimer = null;
          memberToken = '';
          memberId = '';
          try { window.sessionStorage.removeItem('mf-karaoke-member-' + roomId); } catch (e) {}
          // 回到加入区可直接重新加入，不必刷新页面（刷新还会恢复坏身份）。
          $('search-section').hidden = true;
          $('queue-section').hidden = true;
          $('join-section').hidden = false;
          $('join-btn').disabled = false;
          setJoinStatus(err.status === 410
            ? '房间已过期，请让电视重新建房扫码。'
            : '连接已失效，请重新加入。', true);
        }
        // 其它错误（断网/500）静默等下一轮轮询自愈，不刷屏。
      }).then(function () { pollInFlight = false; });
  }

  $('join-btn').addEventListener('click', join);
  $('nickname-input').addEventListener('keydown', function (event) {
    if (event.key === 'Enter') join();
  });
  $('search-form').addEventListener('submit', function (event) {
    event.preventDefault();
    loadTracks($('search-input').value.trim());
  });
  $('show-all-btn').addEventListener('click', function () {
    $('search-input').value = '';
    loadTracks('');
  });
  $('manual-btn').addEventListener('click', function () {
    var title = $('manual-title').value.trim();
    if (!title) {
      $('request-status').textContent = '先填歌名再点歌。';
      return;
    }
    var artist = $('manual-artist').value.trim();
    $('manual-btn').disabled = true;
    requestSong('', title, artist ? [artist] : []).then(function (sent) {
      $('manual-btn').disabled = false;
      // 发送失败保留输入，用户可直接重试，不必重打歌名。
      if (sent) {
        $('manual-title').value = '';
        $('manual-artist').value = '';
      }
    });
  });
  $('skip-btn').addEventListener('click', function () {
    $('skip-btn').disabled = true;
    sendQueue({ action: 'skip' }).then(function () {
      $('queue-status').textContent = '切歌已发送，等待电视确认…';
    }).catch(function (err) {
      $('queue-status').innerHTML =
        '<span class="error">切歌发送失败：' + esc(err.message) + '</span>';
    }).then(function () { $('skip-btn').disabled = false; });
  });
  document.addEventListener('click', function (event) {
    var target = event.target;
    if (!target || !target.getAttribute) return;
    var requestIndex = target.getAttribute('data-request-index');
    if (requestIndex !== null && tracks[Number(requestIndex)]) {
      var rec = tracks[Number(requestIndex)];
      target.disabled = true;
      requestSong(rec.id, rec.title, rec.artists || []).then(function () {
        target.disabled = false;
      });
      return;
    }
    var pinId = target.getAttribute('data-pin-id');
    if (pinId) {
      target.disabled = true;
      sendQueue({ action: 'pin', itemId: pinId }).catch(function (err) {
        $('queue-status').innerHTML =
          '<span class="error">顶歌发送失败：' + esc(err.message) + '</span>';
      }).then(function () { target.disabled = false; });
      return;
    }
    var removeId = target.getAttribute('data-remove-id');
    if (removeId) {
      target.disabled = true;
      sendQueue({ action: 'remove', itemId: removeId }).catch(function (err) {
        $('queue-status').innerHTML =
          '<span class="error">删除发送失败：' + esc(err.message) + '</span>';
      }).then(function () { target.disabled = false; });
    }
  });

  if (roomId && joinToken) {
    $('mic-page-link').href = '/karaoke/mic?room=' +
      encodeURIComponent(roomId) + '&token=' + encodeURIComponent(joinToken);
  }
  try {
    var savedNickname = window.localStorage.getItem('mf-karaoke-nickname');
    if (savedNickname) $('nickname-input').value = savedNickname;
    var saved = window.sessionStorage.getItem('mf-karaoke-member-' + roomId);
    if (saved && roomId) {
      var parsed = JSON.parse(saved);
      if (parsed && parsed.memberToken) {
        memberToken = parsed.memberToken;
        memberId = parsed.memberId || '';
        nickname = parsed.nickname || '客人';
        onJoined(null);
      }
    }
  } catch (e) {}
  if (!roomId || !joinToken) {
    setJoinStatus('请扫电视上的二维码进入本页（链接需带房间信息）。', true);
    $('join-btn').disabled = true;
  }
})();
</script>
</body>
</html>
`;
