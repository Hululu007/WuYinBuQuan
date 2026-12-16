/**
 * Web 迷你播放页 + 桌面歌词模式（GET /mini，内嵌单页零依赖、
 * 无外部资源，模式同 karaoke-join-page.ts；路由与 CSP 在 index.ts）。
 *
 * 定位：桌面小窗常驻（浏览器「小窗打开」window.open 定宽高，
 * 或手动拖窄窗口），与 /player 全功能页共用接口：
 * 曲库/搜索 GET /api/library[/search]、播放 GET /api/stream/:id
 * （Range 拖动）、歌词 GET /api/lyrics/:id（结构化逐字行）。
 * 迷你模式：封面占位块 + 歌名/歌手 + 当前/下一行歌词 +
 * 上一首/播放暂停/下一首 + 进度条 + 音量，曲库列表可折叠。
 * 桌面歌词模式：只留大字当前行（逐字高亮）+ 下一行弱化 +
 * 最小控件，字号可调，适合贴边小窗/副屏常驻。
 * 快捷键：空格播放暂停、左右方向键快退/快进 5s、上下音量、
 * N 下一首、L 切桌面歌词模式（输入框聚焦时不拦截）。
 * MediaSession 元数据/媒体键（浏览器支持时）；动态文本 esc 转义。
 * 注意：模板字符串内不得出现反引号与美元花括号序列，
 * 内嵌 JS 只用字符串拼接。
 */
export const MINI_PLAYER_HTML = `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>五音不全 · 迷你播放</title>
<style>
  * { box-sizing: border-box; }
  body { font-family: system-ui, -apple-system, "Segoe UI", sans-serif; margin: 0; background: #10141d; color: #e8ecf3; }
  main { max-width: 440px; margin: 0 auto; padding: 14px; display: grid; gap: 12px; }
  .card { background: #171d2a; border: 1px solid #263048; border-radius: 14px; padding: 16px; display: grid; gap: 10px; }
  .row { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
  .grow { flex: 1 1 auto; min-width: 0; }
  #cover { width: 64px; height: 64px; border-radius: 10px; background: linear-gradient(135deg, #2563eb, #7c3aed); display: flex; align-items: center; justify-content: center; font-size: 26px; flex: none; }
  #now-title { font-size: 18px; font-weight: 700; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  .muted { color: #93a1b8; font-size: 13px; }
  .error { color: #f08a80; }
  #lyric-current { font-size: 20px; font-weight: 700; line-height: 1.5; min-height: 30px; overflow-wrap: anywhere; }
  #lyric-next, .muted, .error { overflow-wrap: anywhere; }
  button:disabled { opacity: .55; cursor: default; }
  #lyric-current .sung { color: #7dd3fc; }
  #lyric-next { color: #93a1b8; font-size: 15px; min-height: 22px; }
  button { background: #2563eb; color: #fff; border: 0; border-radius: 8px; padding: 8px 14px; cursor: pointer; font-size: 15px; }
  button.secondary { background: #263048; color: #e8ecf3; }
  button.small { padding: 4px 10px; font-size: 13px; }
  input[type="text"], input:not([type]) { padding: 8px 12px; border: 1px solid #33415e; border-radius: 8px; font-size: 14px; background: #0d1119; color: #e8ecf3; flex: 1 1 auto; min-width: 0; }
  input[type="range"] { flex: 1 1 auto; accent-color: #2563eb; }
  ul.plain { list-style: none; margin: 0; padding: 0; display: grid; gap: 6px; max-height: 300px; overflow-y: auto; }
  ul.plain li { border: 1px solid #263048; border-radius: 8px; padding: 8px 10px; cursor: pointer; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
  ul.plain li:hover { border-color: #3b4f7d; }
  ul.plain li.playing { border-color: #2563eb; background: #16233f; }
  .badge { display: inline-block; padding: 1px 8px; border-radius: 999px; background: #263048; font-size: 12px; margin-left: 6px; }
  a { color: #9db8e8; }
  [hidden] { display: none !important; }
  /* 桌面歌词模式：大字当前行贴边常驻，其余弱化隐藏 */
  body.desktop-lyric main { max-width: none; padding: 10px 18px; }
  body.desktop-lyric #library-card, body.desktop-lyric #cover,
  body.desktop-lyric #volume-row, body.desktop-lyric #links-row { display: none; }
  body.desktop-lyric #lyric-current { font-size: var(--lyric-size, 34px); text-align: center; }
  body.desktop-lyric #lyric-next { font-size: calc(var(--lyric-size, 34px) * 0.55); text-align: center; }
  body.desktop-lyric #now-title { font-size: 14px; text-align: center; }
  body.desktop-lyric #now-artist { text-align: center; }
</style>
</head>
<body data-mini-player-page="music-fusion">
<main>
  <section class="card" id="player-card">
    <div class="row">
      <div id="cover">♪</div>
      <div class="grow">
        <div id="now-title">未播放</div>
        <div id="now-artist" class="muted">从曲库选一首开始</div>
      </div>
    </div>
    <div id="lyric-current"><span class="muted">歌词将在播放后显示</span></div>
    <div id="lyric-next"></div>
    <div class="row">
      <span id="time-current" class="muted">0:00</span>
      <input id="seek-bar" type="range" min="0" max="1000" value="0" aria-label="进度">
      <span id="time-total" class="muted">0:00</span>
    </div>
    <div class="row" style="justify-content:center">
      <button id="prev-btn" type="button" class="secondary">⏮</button>
      <button id="play-btn" type="button">▶ 播放</button>
      <button id="next-btn" type="button" class="secondary">⏭</button>
    </div>
    <div class="row" id="volume-row">
      <span class="muted">音量</span>
      <input id="volume-bar" type="range" min="0" max="100" value="90" aria-label="音量">
    </div>
    <div class="row" id="mode-row">
      <button id="desktop-lyric-btn" type="button" class="secondary small">桌面歌词模式 (L)</button>
      <button id="lyric-smaller-btn" type="button" class="secondary small" hidden>字号−</button>
      <button id="lyric-bigger-btn" type="button" class="secondary small" hidden>字号＋</button>
      <button id="popup-btn" type="button" class="secondary small">小窗打开</button>
    </div>
    <div class="row muted" id="links-row">
      <a href="/player">完整播放页</a><a href="/admin">管理后台</a>
      <span>空格播放/暂停 · ←/→ 快退快进 · N 下一首</span>
    </div>
  </section>
  <section class="card" id="library-card">
    <form id="search-form" class="row">
      <input id="search-input" placeholder="搜索歌名 / 歌手 / 专辑" autocomplete="off">
      <button id="search-btn" type="submit" class="small">搜索</button>
      <button id="show-all-btn" type="button" class="secondary small">全部</button>
    </form>
    <p id="library-status" class="muted" style="margin:0">加载中…</p>
    <div id="track-list"></div>
  </section>
</main>
<audio id="mini-audio" preload="metadata"></audio>
<script>
(function () {
  'use strict';
  var tracks = [];
  var currentIndex = -1;
  var lyricLines = [];
  var lyricSize = 34;
  var seeking = false;
  var currentTrackId = '';
  var lastTrackQuery = '';
  var trackLoadSeq = 0;
  var lyricLoadSeq = 0;

  function $(id) { return document.getElementById(id); }
  function esc(value) {
    return String(value == null ? '' : value)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function fmtTime(sec) {
    if (!isFinite(sec) || sec < 0) sec = 0;
    var m = Math.floor(sec / 60);
    var s = Math.floor(sec % 60);
    return m + ':' + (s < 10 ? '0' : '') + s;
  }
  function playable(rec) {
    return (rec.sources || []).some(function (s) {
      return s.kind === 'nas_file' && s.availability === 'available';
    });
  }

  function renderTracks() {
    if (!tracks.length) {
      $('track-list').innerHTML = '<span class="muted">' +
        (lastTrackQuery ? '无匹配曲目，换个关键词试试。'
          : '曲库为空，请先在管理后台扫描曲库。') + '</span>';
      return;
    }
    $('track-list').innerHTML = '<ul class="plain">' + tracks.map(function (rec, i) {
      var artists = (rec.artists || []).join(' / ') || '未知歌手';
      var cls = rec.id === currentTrackId ? ' class="playing"' : '';
      var badge = playable(rec) ? '' : '<span class="badge">不可播</span>';
      return '<li' + cls + ' data-track-index="' + i + '"><strong>' +
        esc(rec.title) + '</strong> <span class="muted">' + esc(artists) +
        '</span>' + badge + '</li>';
    }).join('') + '</ul>';
  }

  function loadTracks(query) {
    var seq = ++trackLoadSeq;
    var path = query
      ? '/api/library/search?q=' + encodeURIComponent(query)
      : '/api/library';
    $('library-status').textContent = '加载中…';
    $('search-btn').disabled = true;
    $('show-all-btn').disabled = true;
    return fetch(path).then(function (res) {
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return res.json();
    }).then(function (data) {
      if (seq !== trackLoadSeq) return; // 旧搜索慢响应不得覆盖新结果
      tracks = data.recordings || [];
      lastTrackQuery = query || '';
      // 按在播曲目 id 重定位下标，避免搜索后高亮/上下首错位到另一首。
      currentIndex = -1;
      for (var i = 0; i < tracks.length; i++) {
        if (tracks[i].id === currentTrackId) { currentIndex = i; break; }
      }
      $('library-status').textContent = '共 ' + tracks.length + ' 首' +
        (query ? '（搜索：' + query + '）' : '') + '，点击播放。';
      renderTracks();
    }).catch(function (err) {
      if (seq !== trackLoadSeq) return;
      $('library-status').innerHTML =
        '<span class="error">加载失败：' + esc(err.message || err) + '</span>';
    }).then(function () {
      if (seq === trackLoadSeq) {
        $('search-btn').disabled = false;
        $('show-all-btn').disabled = false;
      }
    });
  }

  function loadLyrics(recordingId) {
    var seq = ++lyricLoadSeq;
    lyricLines = [];
    renderLyricAt(0);
    fetch('/api/lyrics/' + encodeURIComponent(recordingId)).then(function (res) {
      if (res.status === 404) return null;
      if (!res.ok) throw new Error('HTTP ' + res.status);
      return res.json();
    }).then(function (data) {
      if (seq !== lyricLoadSeq) return; // 已切歌，旧歌词不得覆盖
      lyricLines = data && data.lines ? data.lines : [];
      renderLyricAt($('mini-audio').currentTime * 1000);
    }).catch(function () {
      if (seq !== lyricLoadSeq) return;
      lyricLines = [];
      $('lyric-current').innerHTML =
        '<span class="error">歌词加载失败（播放不受影响）</span>';
      $('lyric-next').textContent = '';
    });
  }

  // 当前行逐字高亮：words 有字级时间戳时已唱部分 .sung，
  // 无 words 整行显示（伪逐字由客户端生成，Web 迷你页不伪造进度）
  function renderLyricAt(positionMs) {
    var current = null;
    var next = null;
    for (var i = 0; i < lyricLines.length; i++) {
      if (lyricLines[i].startMs <= positionMs) current = lyricLines[i];
      else { next = lyricLines[i]; break; }
    }
    if (!current) {
      $('lyric-current').innerHTML = lyricLines.length
        ? '<span class="muted">♪</span>'
        : '<span class="muted">暂无歌词</span>';
      $('lyric-next').textContent = next ? next.text : '';
      return;
    }
    if (current.words && current.words.length) {
      $('lyric-current').innerHTML = current.words.map(function (word) {
        var cls = word.endMs <= positionMs ? ' class="sung"' : '';
        return '<span' + cls + '>' + esc(word.text) + '</span>';
      }).join('');
    } else {
      $('lyric-current').textContent = current.text;
    }
    var nextText = next ? next.text : '';
    if (current.translation) nextText = current.translation +
      (nextText ? ' · ' + nextText : '');
    $('lyric-next').textContent = nextText;
  }

  function playAt(index) {
    if (index < 0 || index >= tracks.length) return;
    var rec = tracks[index];
    if (!playable(rec)) {
      $('library-status').innerHTML =
        '<span class="error">该曲无可用 NAS 来源，无法播放。</span>';
      return;
    }
    currentIndex = index;
    currentTrackId = rec.id;
    var audio = $('mini-audio');
    audio.src = '/api/stream/' + encodeURIComponent(rec.id);
    $('now-title').textContent = rec.title || '未知歌名';
    $('now-artist').textContent =
      ((rec.artists || []).join(' / ') || '未知歌手') +
      (rec.album ? ' · ' + rec.album : '');
    document.title = (rec.title || '迷你播放') + ' · 五音不全';
    if (navigator.mediaSession && window.MediaMetadata) {
      navigator.mediaSession.metadata = new MediaMetadata({
        title: rec.title || '',
        artist: (rec.artists || []).join(' / '),
        album: rec.album || '',
      });
    }
    renderTracks();
    loadLyrics(rec.id);
    var played = audio.play();
    if (played && played.catch) {
      played.catch(function (err) {
        $('library-status').innerHTML = '<span class="error">' +
          (err && err.name === 'NotAllowedError'
            ? '浏览器拦截了自动播放，请点播放按钮。'
            : '播放失败：' + esc(err && err.message ? err.message : err)) + '</span>';
      });
    }
  }

  function togglePlay() {
    var audio = $('mini-audio');
    if (!audio.src) {
      if (tracks.length) playAt(0);
      else $('library-status').textContent = '曲库为空或仍在加载，暂无可播放曲目。';
      return;
    }
    if (audio.paused) {
      var played = audio.play();
      if (played && played.catch) {
        played.catch(function (err) {
          $('library-status').innerHTML = '<span class="error">播放失败：' +
            esc(err && err.message ? err.message : err) + '</span>';
        });
      }
    } else {
      audio.pause();
    }
  }
  function stepTrack(delta) {
    if (!currentTrackId) {
      $('library-status').textContent = '尚未播放，先点一首歌。';
      return;
    }
    if (currentIndex < 0) {
      $('library-status').textContent =
        '当前歌曲不在当前列表中（搜索过滤后），点列表中的歌切换。';
      return;
    }
    var next = currentIndex + delta;
    if (next < 0) {
      $('library-status').textContent = '已经是列表第一首。';
      return;
    }
    if (next >= tracks.length) {
      $('library-status').textContent = '已经是列表最后一首。';
      return;
    }
    playAt(next);
  }

  function syncPlayButton() {
    $('play-btn').textContent = $('mini-audio').paused ? '▶ 播放' : '⏸ 暂停';
  }

  $('track-list').addEventListener('click', function (event) {
    var li = event.target;
    while (li && !(li.getAttribute &&
      li.getAttribute('data-track-index') !== null)) {
      li = li.parentNode;
    }
    if (li) playAt(Number(li.getAttribute('data-track-index')));
  });
  $('search-form').addEventListener('submit', function (event) {
    event.preventDefault();
    loadTracks($('search-input').value.trim());
  });
  $('show-all-btn').addEventListener('click', function () {
    $('search-input').value = '';
    loadTracks('');
  });
  $('play-btn').addEventListener('click', togglePlay);
  $('prev-btn').addEventListener('click', function () { stepTrack(-1); });
  $('next-btn').addEventListener('click', function () { stepTrack(1); });
  $('volume-bar').addEventListener('input', function () {
    $('mini-audio').volume = Number($('volume-bar').value) / 100;
  });
  $('seek-bar').addEventListener('input', function () { seeking = true; });
  $('seek-bar').addEventListener('change', function () {
    var audio = $('mini-audio');
    if (isFinite(audio.duration) && audio.duration > 0) {
      audio.currentTime =
        Number($('seek-bar').value) / 1000 * audio.duration;
    }
    seeking = false;
  });

  var audio = $('mini-audio');
  audio.volume = 0.9;
  audio.addEventListener('play', syncPlayButton);
  audio.addEventListener('pause', syncPlayButton);
  audio.addEventListener('error', function () {
    if (!audio.src || !currentTrackId) return;
    $('library-status').innerHTML =
      '<span class="error">音频加载失败（文件可能已移除或格式不受浏览器支持），请换一首或刷新曲库。</span>';
  });
  audio.addEventListener('ended', function () {
    if (currentIndex >= 0) playAt(currentIndex + 1);
  });
  audio.addEventListener('timeupdate', function () {
    $('time-current').textContent = fmtTime(audio.currentTime);
    $('time-total').textContent = fmtTime(audio.duration);
    if (!seeking && isFinite(audio.duration) && audio.duration > 0) {
      $('seek-bar').value =
        String(Math.round(audio.currentTime / audio.duration * 1000));
    }
    renderLyricAt(audio.currentTime * 1000);
  });
  if (navigator.mediaSession && navigator.mediaSession.setActionHandler) {
    navigator.mediaSession.setActionHandler('play', togglePlay);
    navigator.mediaSession.setActionHandler('pause', togglePlay);
    navigator.mediaSession.setActionHandler('previoustrack', function () {
      stepTrack(-1);
    });
    navigator.mediaSession.setActionHandler('nexttrack', function () {
      stepTrack(1);
    });
  }

  function setDesktopLyric(on) {
    document.body.classList.toggle('desktop-lyric', on);
    $('lyric-smaller-btn').hidden = !on;
    $('lyric-bigger-btn').hidden = !on;
    $('desktop-lyric-btn').textContent =
      on ? '退出桌面歌词 (L)' : '桌面歌词模式 (L)';
  }
  $('desktop-lyric-btn').addEventListener('click', function () {
    setDesktopLyric(!document.body.classList.contains('desktop-lyric'));
  });
  function applyLyricSize() {
    document.body.style.setProperty('--lyric-size', lyricSize + 'px');
  }
  $('lyric-smaller-btn').addEventListener('click', function () {
    lyricSize = Math.max(20, lyricSize - 4);
    applyLyricSize();
  });
  $('lyric-bigger-btn').addEventListener('click', function () {
    lyricSize = Math.min(64, lyricSize + 4);
    applyLyricSize();
  });
  $('popup-btn').addEventListener('click', function () {
    window.open('/mini', 'music-fusion-mini',
      'width=440,height=680,menubar=no,toolbar=no,location=no,status=no');
  });

  document.addEventListener('keydown', function (event) {
    var tag = event.target && event.target.tagName;
    if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return;
    // 焦点在按钮上时空格走按钮原生激活，避免与全局播放/暂停双重触发。
    if (event.code === 'Space' && tag === 'BUTTON') return;
    if (event.code === 'Space') {
      event.preventDefault();
      togglePlay();
    } else if (event.key === 'ArrowRight') {
      audio.currentTime = Math.min(
        audio.duration || 0, audio.currentTime + 5);
    } else if (event.key === 'ArrowLeft') {
      audio.currentTime = Math.max(0, audio.currentTime - 5);
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      audio.volume = Math.min(1, audio.volume + 0.1);
      $('volume-bar').value = String(Math.round(audio.volume * 100));
    } else if (event.key === 'ArrowDown') {
      event.preventDefault();
      audio.volume = Math.max(0, audio.volume - 0.1);
      $('volume-bar').value = String(Math.round(audio.volume * 100));
    } else if (event.key === 'n' || event.key === 'N') {
      stepTrack(1);
    } else if (event.key === 'l' || event.key === 'L') {
      setDesktopLyric(!document.body.classList.contains('desktop-lyric'));
    }
  });

  loadTracks('');
})();
</script>
</body>
</html>
`;
