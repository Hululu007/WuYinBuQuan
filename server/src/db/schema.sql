-- 四类音乐融合项目服务端 SQLite schema（骨架，一期表集）
-- 统一歌曲身份：recordings 为实体，sources 挂五种来源（mv/accompaniment 预留枚举）。
-- 本地客户端库与本 schema 同构，支撑独立模式与同步合并。

PRAGMA journal_mode = WAL;
PRAGMA foreign_keys = ON;

CREATE TABLE IF NOT EXISTS recordings (
  id            TEXT PRIMARY KEY,
  title         TEXT NOT NULL,
  artists_json  TEXT NOT NULL DEFAULT '[]',
  album         TEXT,
  year          INTEGER,
  duration_ms   INTEGER,
  isrc          TEXT,
  fingerprint   TEXT,
  cover_url     TEXT,
  lyric_id      TEXT,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL,
  -- 同步：墓碑 / 每实体版本 / 服务端增量游标序号（旧库由 index.ts 幂等补列）
  deleted       INTEGER NOT NULL DEFAULT 0,
  version       INTEGER NOT NULL DEFAULT 1,
  sync_seq      INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_recordings_isrc ON recordings(isrc);
CREATE INDEX IF NOT EXISTS idx_recordings_fingerprint ON recordings(fingerprint);

CREATE TABLE IF NOT EXISTS sources (
  id            TEXT PRIMARY KEY,
  recording_id  TEXT NOT NULL REFERENCES recordings(id) ON DELETE CASCADE,
  kind          TEXT NOT NULL CHECK (kind IN ('nas_file','local_file','online','mv','accompaniment')),
  locator       TEXT NOT NULL,
  plugin_id     TEXT,
  quality       TEXT,
  -- 二期 MV 来源元数据（kind='mv' 用；ffprobe 探测优先、插件声明兜底，
  -- 旧库由 index.ts ensureColumns 补列）
  width             INTEGER,
  height            INTEGER,
  video_codec       TEXT,
  audio_codec       TEXT,
  has_audio_track   INTEGER,
  duration_ms       INTEGER,
  offset_ms         INTEGER,
  align_confidence  REAL,
  format        TEXT,
  size_bytes    INTEGER,
  -- 内容哈希 sha256（fix48 去重：下载入库/清理时回填，旧库 ensureColumns 补列）
  content_hash  TEXT,
  availability  TEXT NOT NULL DEFAULT 'unknown' CHECK (availability IN ('available','unavailable','unknown')),
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL,
  deleted       INTEGER NOT NULL DEFAULT 0,
  version       INTEGER NOT NULL DEFAULT 1,
  sync_seq      INTEGER NOT NULL DEFAULT 0,
  UNIQUE (kind, locator)
);
CREATE INDEX IF NOT EXISTS idx_sources_recording ON sources(recording_id);

CREATE TABLE IF NOT EXISTS users (
  id            TEXT PRIMARY KEY,
  username      TEXT NOT NULL UNIQUE,
  password_hash TEXT NOT NULL,
  role          TEXT NOT NULL DEFAULT 'user' CHECK (role IN ('admin','user')),
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS playlists (
  id            TEXT PRIMARY KEY,
  name          TEXT NOT NULL,
  owner_id      TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL,
  deleted       INTEGER NOT NULL DEFAULT 0,
  version       INTEGER NOT NULL DEFAULT 1,
  sync_seq      INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS playlist_items (
  playlist_id   TEXT NOT NULL REFERENCES playlists(id) ON DELETE CASCADE,
  recording_id  TEXT NOT NULL REFERENCES recordings(id) ON DELETE CASCADE,
  position      INTEGER NOT NULL,
  added_at      TEXT NOT NULL,
  PRIMARY KEY (playlist_id, recording_id)
);

CREATE TABLE IF NOT EXISTS favorites (
  user_id       TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  recording_id  TEXT NOT NULL REFERENCES recordings(id) ON DELETE CASCADE,
  created_at    TEXT NOT NULL,
  updated_at    TEXT,
  deleted       INTEGER NOT NULL DEFAULT 0,
  version       INTEGER NOT NULL DEFAULT 1,
  sync_seq      INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, recording_id)
);

-- 播放历史（同步实体；recording_id 不设 FK，墓碑 Recording 下历史仍可传播）
CREATE TABLE IF NOT EXISTS play_history (
  id            TEXT PRIMARY KEY,
  user_id       TEXT NOT NULL DEFAULT 'default',
  recording_id  TEXT NOT NULL,
  played_at     TEXT NOT NULL,
  position_ms   INTEGER,
  duration_ms   INTEGER,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL,
  deleted       INTEGER NOT NULL DEFAULT 0,
  version       INTEGER NOT NULL DEFAULT 1,
  sync_seq      INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX IF NOT EXISTS idx_play_history_recording ON play_history(recording_id);

-- 同步服务端序号计数器（key='seq'，单调递增，pull 游标即序号字符串）
CREATE TABLE IF NOT EXISTS sync_meta (
  key           TEXT PRIMARY KEY,
  value         TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS download_tasks (
  id            TEXT PRIMARY KEY,
  -- 'nas' 音频入库 / 'mv' MV 入库（二期，落 kind='mv' 来源）
  target        TEXT NOT NULL DEFAULT 'nas' CHECK (target IN ('nas','mv')),
  -- MV 入库附加元数据 JSON（recordingId/songDurationMs/mv 声明，见 protocol）
  meta_json     TEXT,
  source_id     TEXT,
  -- fix88 音频下载实际音质档记录（low/standard/high/super，旧任务为空）
  quality       TEXT,
  status        TEXT NOT NULL DEFAULT 'pending'
                CHECK (status IN ('pending','downloading','ingesting','done','failed')),
  title         TEXT NOT NULL,
  artists_json  TEXT NOT NULL DEFAULT '[]',
  album         TEXT,
  isrc          TEXT,
  cover_url     TEXT,
  url           TEXT NOT NULL,
  headers_json  TEXT,
  progress      REAL NOT NULL DEFAULT 0,
  recording_id  TEXT REFERENCES recordings(id),
  error         TEXT,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

-- 插件清单（服务端只存清单供多端同步，插件本体在客户端执行；
-- 旧库由 index.ts ensureColumns 补 author/description/source_url）
CREATE TABLE IF NOT EXISTS plugins (
  id            TEXT PRIMARY KEY,
  name          TEXT NOT NULL,
  version       TEXT NOT NULL,
  format        TEXT NOT NULL CHECK (format IN ('musicfree','lx')),
  author        TEXT,
  description   TEXT,
  source_url    TEXT,
  capabilities_json TEXT NOT NULL DEFAULT '[]',
  enabled       INTEGER NOT NULL DEFAULT 1,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS radio_stations (
  id            TEXT PRIMARY KEY,
  name          TEXT NOT NULL,
  stream_url    TEXT NOT NULL,
  country       TEXT,
  language      TEXT,
  tags_json     TEXT NOT NULL DEFAULT '[]',
  favicon_url   TEXT,
  origin        TEXT NOT NULL DEFAULT 'custom' CHECK (origin IN ('radio_browser','custom')),
  is_favorite   INTEGER NOT NULL DEFAULT 0,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS lyrics (
  id            TEXT PRIMARY KEY,
  recording_id  TEXT REFERENCES recordings(id) ON DELETE CASCADE,
  -- 逐字时间轴 JSON（LyricLine[]，见 protocol 包）
  lines_json    TEXT NOT NULL DEFAULT '[]',
  word_timed    INTEGER NOT NULL DEFAULT 0,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

-- 三期 K 歌录音（伴奏+人声混音文件，文件落 DATA_DIR/karaoke-recordings/，
-- file_name 为服务端生成的 <id>.<ext>，不存客户端路径防穿越；
-- recording_id 不设 FK，在线曲录音无 NAS Recording 亦可存）
CREATE TABLE IF NOT EXISTS karaoke_recordings (
  id            TEXT PRIMARY KEY,
  owner_id      TEXT NOT NULL,
  recording_id  TEXT,
  title         TEXT NOT NULL,
  artists_json  TEXT NOT NULL DEFAULT '[]',
  singer        TEXT,
  duration_ms   INTEGER,
  score         INTEGER,
  grade         TEXT,
  format        TEXT NOT NULL,
  size_bytes    INTEGER NOT NULL DEFAULT 0,
  file_name     TEXT NOT NULL,
  mix_json      TEXT,
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_karaoke_recordings_owner
  ON karaoke_recordings(owner_id, created_at);

-- 电台定时录制（逻辑 radio-recordings.ts，文件落 DATA_DIR/radio-recordings/，
-- file_name 为服务端生成的 <id>.<ext>，不存客户端路径防穿越；
-- headers_json 存拉流请求头，Authorization/Cookie 类敏感头入库前剥离）
CREATE TABLE IF NOT EXISTS radio_recordings (
  id                   TEXT PRIMARY KEY,
  owner_id             TEXT NOT NULL,
  station_name         TEXT,
  stream_url           TEXT NOT NULL,
  title                TEXT,
  status               TEXT NOT NULL DEFAULT 'scheduled'
                       CHECK (status IN ('scheduled','recording','done','failed','cancelled')),
  start_at             TEXT NOT NULL,
  started_at           TEXT,
  ended_at             TEXT,
  duration_sec         INTEGER,
  planned_duration_sec INTEGER NOT NULL,
  size_bytes           INTEGER NOT NULL DEFAULT 0,
  format               TEXT,
  content_type         TEXT,
  file_name            TEXT,
  headers_json         TEXT,
  now_playing          TEXT,
  error                TEXT,
  created_at           TEXT NOT NULL,
  updated_at           TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_radio_recordings_owner
  ON radio_recordings(owner_id, created_at);
CREATE INDEX IF NOT EXISTS idx_radio_recordings_status
  ON radio_recordings(status, start_at);

-- 低置信匹配人工确认队列
CREATE TABLE IF NOT EXISTS match_queue (
  id            TEXT PRIMARY KEY,
  candidate_json TEXT NOT NULL,
  recording_id  TEXT REFERENCES recordings(id),
  confidence    TEXT NOT NULL DEFAULT 'low',
  status        TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','confirmed','rejected')),
  created_at    TEXT NOT NULL,
  updated_at    TEXT NOT NULL
);

-- 听歌识曲任务（逻辑 recognition.ts，片段文件落 DATA_DIR/recognition/，
-- file_name 为服务端生成的 <id>.<ext>，不存客户端路径防穿越；
-- source=radio 时 station_*/now_playing 对齐电台录制命名共用一条链；
-- 未配置引擎 status='unconfigured' 明示，candidates_json 不伪造）
CREATE TABLE IF NOT EXISTS recognition_tasks (
  id                 TEXT PRIMARY KEY,
  owner_id           TEXT NOT NULL,
  source             TEXT NOT NULL DEFAULT 'mic'
                     CHECK (source IN ('mic','radio','file')),
  status             TEXT NOT NULL DEFAULT 'queued'
                     CHECK (status IN ('queued','running','done','failed','unconfigured')),
  format             TEXT NOT NULL,
  size_bytes         INTEGER NOT NULL DEFAULT 0,
  duration_ms        INTEGER,
  station_id         TEXT,
  station_name       TEXT,
  now_playing        TEXT,
  radio_recording_id TEXT,
  engine             TEXT,
  mock               INTEGER NOT NULL DEFAULT 0,
  candidates_json    TEXT NOT NULL DEFAULT '[]',
  fingerprint        TEXT,
  error              TEXT,
  error_code         TEXT,
  file_name          TEXT NOT NULL,
  created_at         TEXT NOT NULL,
  updated_at         TEXT NOT NULL,
  started_at         TEXT,
  finished_at        TEXT
);
CREATE INDEX IF NOT EXISTS idx_recognition_tasks_owner
  ON recognition_tasks(owner_id, created_at);
CREATE INDEX IF NOT EXISTS idx_recognition_tasks_status
  ON recognition_tasks(status, created_at);
