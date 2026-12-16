/**
 * 三期 K 歌骨架：伴奏候选/来源、点歌队列、音高检测与打分（纯逻辑，无 IO）。
 *
 * 伴奏三级策略（按优先级，见 chooseAccompanimentCandidate）：
 * 1. dual_track 双轨混音：伴奏轨 + 原唱人声轨分离，可调原唱/伴唱混音比；
 * 2. accompaniment_only 伴奏单轨：插件/NAS/本地的纯伴奏轨，无人声轨可混；
 * 3. vocal_reduction 降人声兜底：只有原曲时实时降人声（中置消除/AI 分离），
 *    效果最差但保证任何歌都能唱。
 * 打分：麦克风帧经 estimatePitchHz（自相关基频估计）得音高线点，
 * 与标准音高线逐句比对 cents 偏差（八度折叠，唱高/低八度不扣分），
 * 逐句分按参考点数加权汇总总分。标准线来源：原唱人声轨 PCM 经
 * analyzeReferencePitchTrack 离线逐帧分析成 ReferencePitchSample[]，
 * 再由 buildKaraokeReferenceLines 对齐逐字歌词生成参考行。
 * 无线麦延迟校准见 docs/wireless-mic.md：
 * 调用方先把 sung 点时间轴平移校准偏移，再喂 scoreKaraokeLine。
 * 点歌队列（enqueue/remove/pin/skip/advance 等）与伴奏候选合并去重
 * （mergeAccompanimentCandidates / accompanimentConfidence）亦为纯逻辑：
 * 全部不可变、返回新状态，id 与 enqueuedAt 由调用方传入（不生成随机/时间）。
 * 导入方向：karaoke -> merge（归一化复用，运行时边）；merge -> plugin、
 * plugin -> karaoke 均为 import type（编译后擦除）；karaoke -> mv 为运行时边
 * （双轨漂移复用 decideDriftCorrection），mv 只依赖 recording，无循环。
 */
import type { Source } from "./recording.js";
import type { LyricLine } from "./plugin.js";
import { normalizeArtists, normalizeText } from "./merge.js";
import type { TrackLike } from "./merge.js";
import { decideDriftCorrection } from "./mv.js";

// ---------------------------------------------------------------------------
// 伴奏候选与来源
// ---------------------------------------------------------------------------

export type AccompanimentTier =
  /** 一级：伴奏+人声双轨，可调混音比（原唱/伴唱/跟唱）。 */
  | "dual_track"
  /** 二级：纯伴奏单轨（插件伴奏/NAS 伴奏文件/本地伴奏）。 */
  | "accompaniment_only"
  /** 三级：原曲降人声兜底（实时处理，无独立伴奏轨）。 */
  | "vocal_reduction";

export const ACCOMPANIMENT_TIER_RANK: Record<AccompanimentTier, number> = {
  dual_track: 1,
  accompaniment_only: 2,
  vocal_reduction: 3,
};

/** 原唱/伴唱模式：original=只放原唱，accompaniment=纯伴奏，mix=双轨混音跟唱。 */
export type VocalMode = "original" | "accompaniment" | "mix";

/** 插件/NAS/本地搜到的伴奏候选（尚未取链/入库，宿主合并去重后用户自选）。 */
export interface AccompanimentCandidate {
  /** 候选 id（插件内 id 或文件路径哈希），与 pluginId 组合定位。 */
  candidateId: string;
  tier: AccompanimentTier;
  title: string;
  artists: string[];
  pluginId?: string;
  durationMs?: number;
  /** 与原曲时长差（ms，候选-原曲），对齐可信度粗判；未知缺省。 */
  durationDiffMs?: number;
  /** 匹配可信度 0..1（歌名/歌手/时长归并评分），同级排序用。 */
  matchConfidence?: number;
  /** dual_track 时是否确有人声轨（false 则实际只能按伴奏单轨用）。 */
  hasVocalTrack?: boolean;
  quality?: string;
  format?: string;
}

/**
 * 伴奏来源模型：Source(kind="accompaniment") 的细化。
 * locator 定位伴奏轨；dual_track 的人声轨在 vocalLocator，
 * vocal_reduction 的 locator 即原曲来源定位（播放时实时降人声）。
 */
export interface AccompanimentSource extends Source {
  kind: "accompaniment";
  tier: AccompanimentTier;
  vocalLocator?: string;
  /** 相对原曲的时间偏移：accompanimentPosition = songPosition + offsetMs。 */
  offsetMs?: number;
  matchConfidence?: number;
}

/**
 * 候选有效 tier 等级（越小越优先）：dual_track 但确无人声轨
 * （hasVocalTrack === false）时实际只能当伴奏单轨用，降为二级看待；
 * hasVocalTrack 缺省（未知）不降级。选源/合并排序共用此口径。
 */
export function effectiveAccompanimentTierRank(
  c: Pick<AccompanimentCandidate, "tier" | "hasVocalTrack">,
): number {
  return c.tier === "dual_track" && c.hasVocalTrack === false
    ? ACCOMPANIMENT_TIER_RANK.accompaniment_only
    : ACCOMPANIMENT_TIER_RANK[c.tier];
}

/**
 * 伴奏候选排序比较（负数 a 优先）：有效 tier 等级升序 →
 * matchConfidence 降序（缺省 0）→ |durationDiffMs| 升序（缺省视为无穷大）。
 * 全等返回 0，调用方以稳定排序/先到优先兜底。
 */
export function compareAccompanimentCandidates(
  a: AccompanimentCandidate,
  b: AccompanimentCandidate,
): number {
  return (
    effectiveAccompanimentTierRank(a) - effectiveAccompanimentTierRank(b) ||
    (b.matchConfidence ?? 0) - (a.matchConfidence ?? 0) ||
    Math.abs(a.durationDiffMs ?? Number.MAX_SAFE_INTEGER) -
      Math.abs(b.durationDiffMs ?? Number.MAX_SAFE_INTEGER)
  );
}

/**
 * 三级策略选源（纯函数）：按 compareAccompanimentCandidates 取第一
 * （同分先到优先）；无候选返回 null（调用方再决定是否对原曲走
 * vocal_reduction 兜底）。
 */
export function chooseAccompanimentCandidate(
  candidates: readonly AccompanimentCandidate[],
): AccompanimentCandidate | null {
  let best: AccompanimentCandidate | null = null;
  for (const c of candidates) {
    if (!best || compareAccompanimentCandidates(c, best) < 0) best = c;
  }
  return best;
}

/**
 * 伴奏标题归一化：normalizeText 后再剥尾缀伴奏标记
 * （伴奏/伴奏版/纯音乐/karaoke/instrumental/offvocal），使
 * 「歌名（伴奏）」「歌名 伴奏」「歌名」归一为同一键；剥到只剩标记本身时不剥。
 */
const ACCOMPANIMENT_TITLE_SUFFIXES = [
  "伴奏版",
  "纯音乐版",
  "伴奏",
  "纯音乐",
  "karaoke",
  "instrumental",
  "offvocal",
] as const;

export function normalizeAccompanimentTitle(title: string): string {
  let s = normalizeText(title);
  let stripped = true;
  while (stripped) {
    stripped = false;
    for (const suffix of ACCOMPANIMENT_TITLE_SUFFIXES) {
      if (s.length > suffix.length && s.endsWith(suffix)) {
        s = s.slice(0, -suffix.length);
        stripped = true;
      }
    }
  }
  return s;
}

function artistsOverlap(a: readonly string[], b: readonly string[]): boolean {
  const setB = new Set(normalizeArtists([...b]));
  return normalizeArtists([...a]).some((x) => setB.has(x));
}

/**
 * 宿主给伴奏候选补 matchConfidence（插件未给时用，纯函数，0..1）：
 * 歌名归一相等 0.55（一方包含另一方 0.30）+ 歌手有交集 0.30
 * （一方歌手未知 0.10 中性）+ 时长差 ≤2s 0.15 / ≤5s 0.10 /
 * ≤10s 0.05 / 未知 0.05 / 更大 0；再设上限防误判：
 * 歌名不沾边封顶 0.20、歌手确不交集封顶 0.50（疑似翻唱伴奏）、
 * 区分版本标记不一致（Live/Remix 等）或时长差 >15s 封顶 0.60
 * （疑似不同版本）。时长差优先取
 * candidate.durationDiffMs，缺省时由双方 durationMs 现算。
 */
export function accompanimentConfidence(
  candidate: Pick<
    AccompanimentCandidate,
    "title" | "artists" | "durationMs" | "durationDiffMs"
  >,
  track: TrackLike,
): number {
  const candTitle = normalizeAccompanimentTitle(candidate.title);
  const trackTitle = normalizeAccompanimentTitle(track.title);
  const titleEqual = candTitle !== "" && candTitle === trackTitle;
  const titleContains =
    !titleEqual &&
    candTitle !== "" &&
    trackTitle !== "" &&
    (candTitle.includes(trackTitle) || trackTitle.includes(candTitle));
  let score = titleEqual ? 0.55 : titleContains ? 0.3 : 0;

  const candArtists = normalizeArtists(candidate.artists);
  const trackArtists = normalizeArtists(track.artists);
  const artistKnown = candArtists.length > 0 && trackArtists.length > 0;
  const artistMatch = artistKnown && artistsOverlap(candidate.artists, track.artists);
  score += artistMatch ? 0.3 : artistKnown ? 0 : 0.1;

  const durationDiffMs =
    candidate.durationDiffMs ??
    (candidate.durationMs !== undefined && track.durationMs !== undefined
      ? candidate.durationMs - track.durationMs
      : undefined);
  const absDiff =
    durationDiffMs === undefined ? undefined : Math.abs(durationDiffMs);
  score +=
    absDiff === undefined
      ? 0.05
      : absDiff <= 2_000
        ? 0.15
        : absDiff <= 5_000
          ? 0.1
          : absDiff <= 10_000
            ? 0.05
            : 0;

  if (!titleEqual && !titleContains) score = Math.min(score, 0.2);
  if (artistKnown && !artistMatch) score = Math.min(score, 0.5);
  if (
    distinguishingVersionTag(candidate.title) !==
    distinguishingVersionTag(track.title)
  ) {
    score = Math.min(score, 0.6);
  }
  if (absDiff !== undefined && absDiff > 15_000) score = Math.min(score, 0.6);
  return Math.round(Math.min(1, Math.max(0, score)) * 1000) / 1000;
}

/** 跨插件判同候选的时长容差缺省值（ms）：伴奏版片头/尾奏差容忍到 3s。 */
export const ACCOMPANIMENT_MERGE_DURATION_TOLERANCE_MS = 3_000;

/** 一组同插件伴奏候选：pluginId 由宿主标注（插件自报值不采信，覆盖候选自带值）。 */
export interface AccompanimentCandidateGroup {
  pluginId: string;
  candidates: readonly AccompanimentCandidate[];
}

export interface MergeAccompanimentOptions {
  /** 跨插件判同的时长容差 ms，缺省 ACCOMPANIMENT_MERGE_DURATION_TOLERANCE_MS。 */
  durationToleranceMs?: number;
}

/**
 * 区分版本的标记词：Live/Remix/翻唱等与原版伴奏不可互换，判同时须一致；
 * 「伴奏/karaoke/纯音乐」只是伴奏描述、不区分版本，不在此列
 * （故不直接用 merge.extractVersionTag，它会先命中「伴奏」掩盖「现场」）。
 */
const DISTINGUISHING_VERSION_TAGS = [
  "live",
  "remix",
  "acoustic",
  "现场",
  "翻唱",
  "cover",
  "demo",
  "sped up",
  "slowed",
  "nightcore",
] as const;

function distinguishingVersionTag(title: string): string | undefined {
  const lower = title.normalize("NFKC").toLowerCase();
  return DISTINGUISHING_VERSION_TAGS.find((tag) => lower.includes(tag));
}

/**
 * 两候选是否同一伴奏（合并去重判同）：
 * - 同源：pluginId + candidateId 全等（candidateId 非空；pluginId 缺省
 *   归入本地/NAS 空桶）——插件重复返回同一候选，无条件判同；
 * - 跨插件：有效 tier 等级相同（双轨与单轨功能不同，不合并、留用户自选）
 *   + 歌名归一相等（剥伴奏尾缀）+ 区分版本标记一致 + 歌手归一有交集
 *   + 双方时长已知且差 ≤ 容差。歌手/时长任一未知则证据不足，不跨插件
 *   合并（宁可多留一条给用户选，不误吞不同版本）。
 */
function isSameAccompanimentCandidate(
  a: AccompanimentCandidate,
  b: AccompanimentCandidate,
  durationToleranceMs: number,
): boolean {
  if (
    a.candidateId !== "" &&
    a.candidateId === b.candidateId &&
    (a.pluginId ?? "") === (b.pluginId ?? "")
  ) {
    return true;
  }
  if (effectiveAccompanimentTierRank(a) !== effectiveAccompanimentTierRank(b)) {
    return false;
  }
  const titleA = normalizeAccompanimentTitle(a.title);
  if (titleA === "" || titleA !== normalizeAccompanimentTitle(b.title)) {
    return false;
  }
  if (distinguishingVersionTag(a.title) !== distinguishingVersionTag(b.title)) {
    return false;
  }
  if (!artistsOverlap(a.artists, b.artists)) return false;
  if (a.durationMs === undefined || b.durationMs === undefined) return false;
  return Math.abs(a.durationMs - b.durationMs) <= durationToleranceMs;
}

/**
 * 伴奏候选合并去重（纯函数）：输入可为扁平候选数组（pluginId 已标注，
 * 本地/NAS 缺省）或按插件分组（宿主以组 pluginId 覆盖标注）。
 * 逐条与已保留候选判同（isSameAccompanimentCandidate 口径），判同时按
 * compareAccompanimentCandidates 保留更优者（同级可信度高者胜，全等先到
 * 优先），位置取首次出现处；输出按同一比较器排序（同分保持保留顺序），
 * 供候选列表直接渲染、[0] 即 chooseAccompanimentCandidate 的选择。
 * 返回新数组与候选副本，不改输入。判同只与保留代表比对（不做传递闭包，
 * 时长链式漂移的极端情形可能多留一条，用户自选兜底）。
 */
export function mergeAccompanimentCandidates(
  input:
    | readonly AccompanimentCandidate[]
    | readonly AccompanimentCandidateGroup[],
  opts: MergeAccompanimentOptions = {},
): AccompanimentCandidate[] {
  const tolerance =
    opts.durationToleranceMs ?? ACCOMPANIMENT_MERGE_DURATION_TOLERANCE_MS;
  const flat: AccompanimentCandidate[] = [];
  for (const entry of input as readonly (
    | AccompanimentCandidate
    | AccompanimentCandidateGroup
  )[]) {
    if ("candidates" in entry) {
      for (const c of entry.candidates) {
        flat.push({ ...c, artists: [...c.artists], pluginId: entry.pluginId });
      }
    } else {
      flat.push({ ...entry, artists: [...entry.artists] });
    }
  }
  const kept: AccompanimentCandidate[] = [];
  for (const candidate of flat) {
    const idx = kept.findIndex((k) =>
      isSameAccompanimentCandidate(k, candidate, tolerance),
    );
    if (idx === -1) {
      kept.push(candidate);
    } else if (
      compareAccompanimentCandidates(candidate, kept[idx] as AccompanimentCandidate) < 0
    ) {
      kept[idx] = candidate;
    }
  }
  return kept
    .map((candidate, index) => ({ candidate, index }))
    .sort(
      (x, y) =>
        compareAccompanimentCandidates(x.candidate, y.candidate) ||
        x.index - y.index,
    )
    .map(({ candidate }) => candidate);
}

/** 升降调范围（半音），钳制后返回；伴奏与标准音高线同步平移。 */
export const KEY_SHIFT_MIN = -6;
export const KEY_SHIFT_MAX = 6;
export function clampKeyShift(semitones: number): number {
  return Math.min(KEY_SHIFT_MAX, Math.max(KEY_SHIFT_MIN, Math.round(semitones)));
}

// ---------------------------------------------------------------------------
// 点歌队列
// ---------------------------------------------------------------------------

export type KaraokeQueueStatus = "queued" | "playing" | "done" | "skipped";

/** 点歌队列项：同歌同队列语义下 K 歌队列独立于听歌队列（扫码点歌多人场景）。 */
export interface KaraokeQueueItem {
  id: string;
  recordingId: string;
  title: string;
  artists: string[];
  /** 点歌人昵称（扫码点歌的手机端标识），本机点歌缺省。 */
  requestedBy?: string;
  status: KaraokeQueueStatus;
  /** 已选伴奏来源 id，未选（开唱前现选/兜底降人声）缺省。 */
  accompanimentSourceId?: string;
  vocalMode: VocalMode;
  /** 升降调半音数（-6..+6，见 clampKeyShift）。 */
  keyShiftSemitones: number;
  enqueuedAt: string;
}

/**
 * 点歌队列状态（纯逻辑，不可变）：items 按队列顺序排列
 * （已唱历史在前、playing 其次、queued 在后，顶歌只在 queued 段内移动）；
 * currentId 为当前 playing 项 id，无当前曲时缺省。
 * 不变量（本节函数维护）：至多一项 playing，且 currentId 与之相等；
 * id 在队列生命周期内唯一。全部函数返回新状态、不改入参；
 * 无操作（非法/无变化）返回原状态引用，调用方可用 === 判断未变化。
 */
export interface KaraokeQueueState {
  items: KaraokeQueueItem[];
  currentId?: string;
}

export function emptyKaraokeQueueState(): KaraokeQueueState {
  return { items: [] };
}

/** 点歌入参：id / enqueuedAt 调用方给（纯逻辑不生成随机/时间）。 */
export interface EnqueueKaraokeInput {
  id: string;
  recordingId: string;
  title: string;
  artists: string[];
  requestedBy?: string;
  accompanimentSourceId?: string;
  /** 缺省 "accompaniment"（纯伴奏开唱）。 */
  vocalMode?: VocalMode;
  /** 缺省 0，入队时经 clampKeyShift 钳制到 -6..+6。 */
  keyShiftSemitones?: number;
  enqueuedAt: string;
}

export interface EnqueueKaraokeResult {
  state: KaraokeQueueState;
  /** 入队项；duplicate 时为已存在的重复项。 */
  item: KaraokeQueueItem;
  duplicate: boolean;
}

export interface RemoveKaraokeResult {
  state: KaraokeQueueState;
  removed: boolean;
}

function withQueueItems(items: KaraokeQueueItem[]): KaraokeQueueState {
  const current = items.find((i) => i.status === "playing");
  return current ? { items, currentId: current.id } : { items };
}

/** 当前演唱项，无则 null（currentId 与状态不一致时以 playing 项为准）。 */
export function currentKaraokeItem(
  state: KaraokeQueueState,
): KaraokeQueueItem | null {
  const byId = state.items.find(
    (i) => i.id === state.currentId && i.status === "playing",
  );
  return byId ?? state.items.find((i) => i.status === "playing") ?? null;
}

/** 下一首待唱（queued 段队首），无则 null。 */
export function nextUpKaraokeItem(
  state: KaraokeQueueState,
): KaraokeQueueItem | null {
  return state.items.find((i) => i.status === "queued") ?? null;
}

/**
 * 点歌入队。重复点歌语义：同 recordingId + 同 requestedBy
 * （缺省/空串同归本机点歌）且已在 queued/playing 时视为重复，
 * 返回原状态 + duplicate=true + 已有项，不重复入队；不同人点同歌
 * 允许各排一首；已 done/skipped 后可重新点。id 与已有项冲突
 * （含历史项）同样按 duplicate 拒绝，保 id 唯一不变量。
 * 空闲（无 playing 且无 queued 待唱）时入队即开唱（直接 playing 并设
 * currentId）；已有待唱但无当前曲时只排队，不插队抢唱。
 */
export function enqueueKaraoke(
  state: KaraokeQueueState,
  input: EnqueueKaraokeInput,
): EnqueueKaraokeResult {
  const sameId = state.items.find((i) => i.id === input.id);
  if (sameId) return { state, item: sameId, duplicate: true };
  const duplicate = state.items.find(
    (i) =>
      (i.status === "queued" || i.status === "playing") &&
      i.recordingId === input.recordingId &&
      (i.requestedBy ?? "") === (input.requestedBy ?? ""),
  );
  if (duplicate) return { state, item: duplicate, duplicate: true };

  const idle =
    !state.items.some((i) => i.status === "playing") &&
    !state.items.some((i) => i.status === "queued");
  const item: KaraokeQueueItem = {
    id: input.id,
    recordingId: input.recordingId,
    title: input.title,
    artists: [...input.artists],
    ...(input.requestedBy ? { requestedBy: input.requestedBy } : {}),
    status: idle ? "playing" : "queued",
    ...(input.accompanimentSourceId
      ? { accompanimentSourceId: input.accompanimentSourceId }
      : {}),
    vocalMode: input.vocalMode ?? "accompaniment",
    keyShiftSemitones: clampKeyShift(input.keyShiftSemitones ?? 0),
    enqueuedAt: input.enqueuedAt,
  };
  return {
    state: withQueueItems([...state.items, item]),
    item,
    duplicate: false,
  };
}

/**
 * 删歌：queued 项可删（取消点歌），done/skipped 项可删（清历史）；
 * playing 项不可删（removed=false、原状态返回），结束当前曲须走
 * skipCurrentKaraokeItem / advanceKaraokeQueue，避免误删正在唱的歌
 * 且 done/skipped 语义不明。id 不存在同样 removed=false。
 */
export function removeKaraokeItem(
  state: KaraokeQueueState,
  id: string,
): RemoveKaraokeResult {
  const target = state.items.find((i) => i.id === id);
  if (!target || target.status === "playing") {
    return { state, removed: false };
  }
  return {
    state: withQueueItems(state.items.filter((i) => i.id !== id)),
    removed: true,
  };
}

/**
 * 顶歌：queued 项移到 queued 段队首（下一首就唱它），其余 queued
 * 相对顺序不变，playing 项与历史不受影响。已是队首、非 queued
 * 或 id 不存在时返回原状态。
 */
export function pinKaraokeItemToTop(
  state: KaraokeQueueState,
  id: string,
): KaraokeQueueState {
  const idx = state.items.findIndex((i) => i.id === id);
  const item = state.items[idx];
  if (!item || item.status !== "queued") return state;
  const firstQueuedIdx = state.items.findIndex((i) => i.status === "queued");
  if (idx === firstQueuedIdx) return state;
  const items = [...state.items];
  items.splice(idx, 1);
  items.splice(firstQueuedIdx, 0, item);
  return withQueueItems(items);
}

function finishCurrentKaraokeItem(
  state: KaraokeQueueState,
  finishedStatus: "done" | "skipped",
): KaraokeQueueState {
  const current = currentKaraokeItem(state);
  const next = nextUpKaraokeItem(state);
  if (!current && !next) return state;
  const items = state.items.map((i) => {
    if (current && i.id === current.id) return { ...i, status: finishedStatus };
    if (next && i.id === next.id) return { ...i, status: "playing" as const };
    return i;
  });
  return withQueueItems(items);
}

/**
 * 切歌：当前 playing → skipped，下一 queued → playing 并更新 currentId；
 * 无下一首时回落无 current（队列空闲）。无当前曲但有待唱时直接开唱
 * 队首（等同开始）；空队列/无待唱无当前时返回原状态。
 */
export function skipCurrentKaraokeItem(
  state: KaraokeQueueState,
): KaraokeQueueState {
  return finishCurrentKaraokeItem(state, "skipped");
}

/**
 * 播完切下一：当前 playing → done，其余语义同 skipCurrentKaraokeItem
 * （无当前曲但有待唱时开唱队首，空队列返回原状态）。
 */
export function advanceKaraokeQueue(
  state: KaraokeQueueState,
): KaraokeQueueState {
  return finishCurrentKaraokeItem(state, "done");
}

function updateKaraokeQueueItem(
  state: KaraokeQueueState,
  id: string,
  patch: (item: KaraokeQueueItem) => KaraokeQueueItem,
): KaraokeQueueState {
  const target = state.items.find((i) => i.id === id);
  // 已唱历史（done/skipped）不可改；不存在同样无操作。
  if (!target || (target.status !== "queued" && target.status !== "playing")) {
    return state;
  }
  const patched = patch(target);
  if (patched === target) return state;
  return withQueueItems(
    state.items.map((i) => (i.id === id ? patched : i)),
  );
}

/** 设原唱/伴唱模式：仅 queued/playing 项可设，值未变返回原状态。 */
export function setKaraokeVocalMode(
  state: KaraokeQueueState,
  id: string,
  vocalMode: VocalMode,
): KaraokeQueueState {
  return updateKaraokeQueueItem(state, id, (item) =>
    item.vocalMode === vocalMode ? item : { ...item, vocalMode },
  );
}

/** 设升降调（半音）：经 clampKeyShift 钳制取整，仅 queued/playing 项可设。 */
export function setKaraokeKeyShift(
  state: KaraokeQueueState,
  id: string,
  semitones: number,
): KaraokeQueueState {
  const keyShiftSemitones = clampKeyShift(semitones);
  return updateKaraokeQueueItem(state, id, (item) =>
    item.keyShiftSemitones === keyShiftSemitones
      ? item
      : { ...item, keyShiftSemitones },
  );
}

// ---------------------------------------------------------------------------
// 音高线与打分类型
// ---------------------------------------------------------------------------

/** 音高线点：标准线与演唱线共用；hz 缺省/voiced=false 为清音/停顿帧。 */
export interface PitchPoint {
  timeMs: number;
  hz?: number;
  /** 检测可信度 0..1（自相关清晰度），标准线缺省视为 1。 */
  confidence?: number;
  voiced: boolean;
}

export interface LineScore {
  lineIndex: number;
  /** 逐句分 0..100。 */
  score: number;
  /** 命中的参考点数 / 参考有声点总数。 */
  matchedPoints: number;
  referencePoints: number;
  /** 覆盖率 matched/reference，0..1（漏唱直接拉低逐句分）。 */
  coverage: number;
  /** 命中点平均绝对 cents 偏差（八度折叠后），无命中为 null。 */
  meanAbsCents: number | null;
}

export type KaraokeGrade = "S" | "A" | "B" | "C" | "D";

export interface KaraokeScore {
  /** 总分 0..100（逐句按参考点数加权）。 */
  totalScore: number;
  grade: KaraokeGrade;
  lines: LineScore[];
  meanAbsCents: number | null;
  coverage: number;
}

export function gradeForScore(totalScore: number): KaraokeGrade {
  if (totalScore >= 90) return "S";
  if (totalScore >= 80) return "A";
  if (totalScore >= 65) return "B";
  if (totalScore >= 50) return "C";
  return "D";
}

// ---------------------------------------------------------------------------
// 基频估计：归一化自相关 + 抛物线插值（纯逻辑，帧级调用）
// ---------------------------------------------------------------------------

export interface PitchEstimateOptions {
  /** 搜索下限 Hz，缺省 70（男低音下限附近）。 */
  minHz?: number;
  /** 搜索上限 Hz，缺省 1000（女高音常用区上限）。 */
  maxHz?: number;
  /** RMS 静音门限（样本归一化到 [-1,1] 口径），缺省 0.01。 */
  silenceRms?: number;
  /** 自相关清晰度门限 0..1，低于视为噪声/清音，缺省 0.6。 */
  minClarity?: number;
}

export interface PitchEstimate {
  hz: number;
  /** 自相关峰值清晰度 0..1。 */
  clarity: number;
  rms: number;
}

/**
 * 自相关基频估计：去均值 → RMS 静音门 → 归一化自相关在
 * [sampleRate/maxHz, sampleRate/minHz] lag 区间找峰 →
 * 取不低于峰值 90% 的最小 lag 局部峰（防倍周期/低八度误判）→
 * 抛物线插值细化周期。静音/噪声/样本太短返回 null。
 * 样本为单声道 PCM（Float32Array 或普通数组，[-1,1] 口径）。
 */
export function estimatePitch(
  samples: ArrayLike<number>,
  sampleRate: number,
  opts: PitchEstimateOptions = {},
): PitchEstimate | null {
  const minHz = opts.minHz ?? 70;
  const maxHz = opts.maxHz ?? 1000;
  const silenceRms = opts.silenceRms ?? 0.01;
  const minClarity = opts.minClarity ?? 0.6;
  const n = samples.length;
  if (n < 64 || sampleRate <= 0 || minHz <= 0 || maxHz <= minHz) return null;

  let mean = 0;
  for (let i = 0; i < n; i++) mean += samples[i] ?? 0;
  mean /= n;
  const x = new Float64Array(n);
  let energy = 0;
  for (let i = 0; i < n; i++) {
    const v = (samples[i] ?? 0) - mean;
    x[i] = v;
    energy += v * v;
  }
  const rms = Math.sqrt(energy / n);
  if (rms < silenceRms) return null;

  const minLag = Math.max(2, Math.floor(sampleRate / maxHz));
  const maxLag = Math.min(n - 2, Math.ceil(sampleRate / minHz));
  if (maxLag <= minLag) return null;

  // 归一化自相关：r(lag) = Σx[i]x[i+lag] / sqrt(Σx[i]²·Σx[i+lag]²)，值域 [-1,1]。
  const corr = new Float64Array(maxLag + 2);
  for (let lag = minLag; lag <= maxLag + 1; lag++) {
    let num = 0;
    let denA = 0;
    let denB = 0;
    const limit = n - lag;
    for (let i = 0; i < limit; i++) {
      const a = x[i] ?? 0;
      const b = x[i + lag] ?? 0;
      num += a * b;
      denA += a * a;
      denB += b * b;
    }
    const den = Math.sqrt(denA * denB);
    corr[lag] = den > 0 ? num / den : 0;
  }

  let peakLag = -1;
  let peakVal = -Infinity;
  for (let lag = minLag; lag <= maxLag; lag++) {
    const v = corr[lag] ?? 0;
    if (v > peakVal) {
      peakVal = v;
      peakLag = lag;
    }
  }
  if (peakLag < 0 || peakVal < minClarity) return null;

  // 防低八度：周期整数倍处相关同样高，取首个达到峰值 90% 的局部峰。
  let lag = peakLag;
  for (let l = minLag + 1; l < peakLag; l++) {
    const v = corr[l] ?? 0;
    if (v >= peakVal * 0.9 && v >= (corr[l - 1] ?? 0) && v >= (corr[l + 1] ?? 0)) {
      lag = l;
      break;
    }
  }

  // 抛物线插值细化到亚采样周期。
  const y0 = corr[lag - 1] ?? 0;
  const y1 = corr[lag] ?? 0;
  const y2 = corr[lag + 1] ?? 0;
  const denom = y0 - 2 * y1 + y2;
  const shift = denom !== 0 ? 0.5 * (y0 - y2) / denom : 0;
  const period = lag + Math.max(-1, Math.min(1, shift));
  if (period <= 0) return null;
  return { hz: sampleRate / period, clarity: y1, rms };
}

/** estimatePitch 的 Hz-only 便捷版：无可信基频返回 null。 */
export function estimatePitchHz(
  samples: ArrayLike<number>,
  sampleRate: number,
  opts: PitchEstimateOptions = {},
): number | null {
  return estimatePitch(samples, sampleRate, opts)?.hz ?? null;
}

// ---------------------------------------------------------------------------
// cents 偏差与逐句打分（纯函数）
// ---------------------------------------------------------------------------

export function hzToMidi(hz: number): number {
  return 69 + 12 * Math.log2(hz / 440);
}

export function midiToHz(midi: number): number {
  return 440 * Math.pow(2, (midi - 69) / 12);
}

/**
 * cents 偏差：正=唱高、负=唱低，100 cents = 1 半音。
 * octaveFold 缺省 true：折叠到 [-600,600]，高/低八度唱不算跑调。
 */
export function centsDeviation(
  measuredHz: number,
  referenceHz: number,
  opts: { octaveFold?: boolean } = {},
): number {
  const raw = 1200 * Math.log2(measuredHz / referenceHz);
  if (opts.octaveFold === false) return raw;
  return ((raw + 600) % 1200 + 1200) % 1200 - 600;
}

export interface ScoreLineOptions {
  /** 参考点找演唱点的最大时间差 ms，缺省 150。 */
  maxTimeDeltaMs?: number;
  /** 此偏差内满分（cents），缺省 50（半个半音）。 */
  fullScoreCents?: number;
  /** 此偏差及以上零分（cents），缺省 200（两个半音），之间线性衰减。 */
  zeroScoreCents?: number;
  /** 升降调半音数：标准线先平移再比对，缺省 0。 */
  keyShiftSemitones?: number;
}

/**
 * 逐句打分：每个标准有声点在 ±maxTimeDeltaMs 内找最近演唱有声点，
 * 按 cents 偏差给点分（满分/零分门限间线性），漏唱点零分；
 * 逐句分 = 点分均值 × 100（覆盖率已含在内）。
 */
export function scoreKaraokeLine(
  lineIndex: number,
  reference: readonly PitchPoint[],
  sung: readonly PitchPoint[],
  opts: ScoreLineOptions = {},
): LineScore {
  const maxDelta = opts.maxTimeDeltaMs ?? 150;
  const full = opts.fullScoreCents ?? 50;
  const zero = Math.max(full + 1, opts.zeroScoreCents ?? 200);
  const shift = clampKeyShift(opts.keyShiftSemitones ?? 0);
  const sungVoiced = sung.filter((p) => p.voiced && p.hz && p.hz > 0);
  const refVoiced = reference.filter((p) => p.voiced && p.hz && p.hz > 0);

  let matched = 0;
  let pointScoreSum = 0;
  let absCentsSum = 0;
  for (const ref of refVoiced) {
    let bestPoint: PitchPoint | null = null;
    let bestDelta = Infinity;
    for (const s of sungVoiced) {
      const delta = Math.abs(s.timeMs - ref.timeMs);
      if (delta < bestDelta) {
        bestDelta = delta;
        bestPoint = s;
      }
    }
    if (!bestPoint || bestDelta > maxDelta || !bestPoint.hz || !ref.hz) continue;
    const refHz = ref.hz * Math.pow(2, shift / 12);
    const absCents = Math.abs(centsDeviation(bestPoint.hz, refHz));
    matched++;
    absCentsSum += absCents;
    pointScoreSum +=
      absCents <= full ? 1 : Math.max(0, 1 - (absCents - full) / (zero - full));
  }
  const total = refVoiced.length;
  return {
    lineIndex,
    score: total === 0 ? 0 : (pointScoreSum / total) * 100,
    matchedPoints: matched,
    referencePoints: total,
    coverage: total === 0 ? 0 : matched / total,
    meanAbsCents: matched === 0 ? null : absCentsSum / matched,
  };
}

/** 总分汇总：逐句按参考点数加权（长句权重高），无参考点总分 0。 */
export function scoreKaraoke(lines: readonly LineScore[]): KaraokeScore {
  let weighted = 0;
  let weightTotal = 0;
  let matched = 0;
  let reference = 0;
  let centsWeighted = 0;
  let centsWeight = 0;
  for (const line of lines) {
    weighted += line.score * line.referencePoints;
    weightTotal += line.referencePoints;
    matched += line.matchedPoints;
    reference += line.referencePoints;
    if (line.meanAbsCents !== null && line.matchedPoints > 0) {
      centsWeighted += line.meanAbsCents * line.matchedPoints;
      centsWeight += line.matchedPoints;
    }
  }
  const totalScore = weightTotal === 0 ? 0 : weighted / weightTotal;
  return {
    totalScore,
    grade: gradeForScore(totalScore),
    lines: [...lines],
    meanAbsCents: centsWeight === 0 ? null : centsWeighted / centsWeight,
    coverage: reference === 0 ? 0 : matched / reference,
  };
}

// ---------------------------------------------------------------------------
// 伴奏取链与双轨漂移（仿 mvUrl / mv.ts 漂移逻辑）
// ---------------------------------------------------------------------------

/**
 * 插件伴奏取链结果（accompanimentUrl 返回，仿 MvUrlResult）。
 * url 恒为伴奏轨（dual_track 时为人声分离后的伴奏轨，
 * accompaniment_only 为纯伴奏，vocal_reduction 为原曲待降人声）；
 * vocalUrl 仅 dual_track 时有人声轨，缺省表示无独立人声轨
 * （宿主按伴奏单轨处理，原唱/跟唱不可用）。
 * offsetMs：伴奏轨相对原曲偏移，accompanimentPosition =
 * songPosition + offsetMs；vocalOffsetMs 人声轨相对伴奏轨偏移，
 * 缺省 0（双轨同源通常严格对齐）。
 */
export interface AccompanimentUrlResult {
  url: string;
  headers?: Record<string, string>;
  vocalUrl?: string;
  vocalHeaders?: Record<string, string>;
  tier?: AccompanimentTier;
  quality?: string;
  format?: string;
  /** 地址过期时间（ISO 8601）。 */
  expiresAt?: string;
  offsetMs?: number;
  vocalOffsetMs?: number;
  matchConfidence?: number;
  hasVocalTrack?: boolean;
}

export type DualTrackDriftAction =
  | { type: "none" }
  /** 微调人声轨倍速追赶/等待（伴奏轨为进度真源，不动）。 */
  | { type: "adjust_vocal_speed"; rate: number }
  /** 漂移过大，直接 seek 人声轨到目标位置。 */
  | { type: "seek_vocal"; targetMs: number };

export interface DualTrackDriftInput {
  /** 伴奏轨当前位置（真源）。 */
  accompanimentPositionMs: number;
  vocalPositionMs: number;
  /** 人声轨相对伴奏轨偏移，缺省 0。 */
  vocalOffsetMs?: number;
  vocalDurationMs?: number;
  toleranceMs?: number;
  seekThresholdMs?: number;
}

/**
 * 双轨漂移校正判定：复用 mv.ts decideDriftCorrection 三档口径
 * （容忍内不动 / 中等调倍速 ±10% / 过大 seek），把歌曲/MV
 * 映射为伴奏/人声。双轨同源起播后漂移主要来自缓冲差异，
 * 500ms 周期调用即可（对照 ElegantMusicDesktop 双轨对齐）。
 */
export function decideDualTrackDrift(
  input: DualTrackDriftInput,
): DualTrackDriftAction {
  const action = decideDriftCorrection({
    songPositionMs: input.accompanimentPositionMs,
    mvPositionMs: input.vocalPositionMs,
    offsetMs: input.vocalOffsetMs ?? 0,
    ...(input.vocalDurationMs !== undefined
      ? { mvDurationMs: input.vocalDurationMs }
      : {}),
    ...(input.toleranceMs !== undefined
      ? { toleranceMs: input.toleranceMs }
      : {}),
    ...(input.seekThresholdMs !== undefined
      ? { seekThresholdMs: input.seekThresholdMs }
      : {}),
  });
  switch (action.type) {
    case "none":
      return { type: "none" };
    case "adjust_speed":
      return { type: "adjust_vocal_speed", rate: action.rate };
    case "seek_mv":
      return { type: "seek_vocal", targetMs: action.targetMs };
  }
}

/**
 * 原唱/跟唱/伴唱的双轨音量（0..1）：original 双轨全开还原原曲，
 * mix 伴奏全开 + 人声垫底跟唱（缺省 0.35），accompaniment 人声静音。
 * 单轨（无 vocalUrl）时人声音量无意义，宿主只用 accompanimentVolume；
 * vocal_reduction 单轨三模式音量相同，差异在降人声处理强度（播放层）。
 */
export function dualTrackVolumes(
  mode: VocalMode,
  mixVocalVolume = 0.35,
): { accompanimentVolume: number; vocalVolume: number } {
  switch (mode) {
    case "original":
      return { accompanimentVolume: 1, vocalVolume: 1 };
    case "mix":
      return {
        accompanimentVolume: 1,
        vocalVolume: Math.min(1, Math.max(0, mixVocalVolume)),
      };
    case "accompaniment":
      return { accompanimentVolume: 1, vocalVolume: 0 };
  }
}

// ---------------------------------------------------------------------------
// 打分管线：参考行 + 演唱音高流 -> 逐句/总分（纯逻辑，增量喂点）
// ---------------------------------------------------------------------------

/** 标准音高参考行：一句歌词时间窗内的标准音高点。 */
export interface KaraokeReferenceLine {
  lineIndex: number;
  startMs: number;
  endMs: number;
  points: PitchPoint[];
  /** 对应歌词行文本/译文（buildKaraokeReferenceLines 回填，双行对齐用）。 */
  text?: string;
  translation?: string;
}

export interface ScoringPipelineOptions extends ScoreLineOptions {
  /**
   * 演唱点时间轴校准偏移 ms：无线麦/采集链路延迟使演唱点
   * 到达时刻晚于实际发声，喂入时 timeMs 先减此值再比对
   * （docs/wireless-mic.md 延迟校准）。缺省 0（本机 USB 麦近似）。
   */
  latencyOffsetMs?: number;
  /** 演唱点中值平滑窗口（奇数，1=不平滑），缺省 3，滤单帧野点。 */
  smoothingWindow?: number;
}

/**
 * 演唱音高点中值平滑：仅对有声点 hz 做滑动中值（窗口内有声点
 * 不足半数时保留原值），清音点原样保留。单帧倍频/野点被邻居
 * 中值压掉，持续滑音不被抹平（窗口小）。返回新数组。
 */
export function smoothPitchPoints(
  points: readonly PitchPoint[],
  window = 3,
): PitchPoint[] {
  const w = Math.max(1, Math.round(window));
  if (w <= 1 || points.length === 0) return points.map((p) => ({ ...p }));
  const half = Math.floor(w / 2);
  return points.map((point, i) => {
    if (!point.voiced || !point.hz) return { ...point };
    const voicedHz: number[] = [];
    for (let j = Math.max(0, i - half); j <= Math.min(points.length - 1, i + half); j++) {
      const p = points[j] as PitchPoint;
      if (p.voiced && p.hz) voicedHz.push(p.hz);
    }
    if (voicedHz.length < 2) return { ...point };
    voicedHz.sort((a, b) => a - b);
    // 下中位数而非两中点平均：偶数个有声点时平均会被野点拉偏
    // （如 [440, 880] 平均 660），取实际样本值更稳。
    const median = voicedHz[Math.floor((voicedHz.length - 1) / 2)] as number;
    return { ...point, hz: median };
  });
}

export interface ScoringPipelineState {
  /** 参考行（按 startMs 升序，创建时排序副本）。 */
  referenceLines: KaraokeReferenceLine[];
  opts: ScoringPipelineOptions;
  /** 已喂入的演唱点（已做延迟校准，未平滑；完成行后修剪）。 */
  sungPoints: PitchPoint[];
  /** 下一待结算行在 referenceLines 中的下标。 */
  nextLinePos: number;
  completedLines: LineScore[];
  finished: boolean;
}

export function createScoringPipeline(
  referenceLines: readonly KaraokeReferenceLine[],
  opts: ScoringPipelineOptions = {},
): ScoringPipelineState {
  return {
    referenceLines: [...referenceLines].sort((a, b) => a.startMs - b.startMs),
    opts: { ...opts },
    sungPoints: [],
    nextLinePos: 0,
    completedLines: [],
    finished: false,
  };
}

export interface ScoringPipelineStep {
  state: ScoringPipelineState;
  /** 本次喂点后新结算的逐句分（可能多行/零行）。 */
  completed: LineScore[];
}

function settleLines(
  state: ScoringPipelineState,
  upToTimeMs: number,
  flushAll: boolean,
): ScoringPipelineStep {
  const maxDelta = state.opts.maxTimeDeltaMs ?? 150;
  const sung = smoothPitchPoints(
    state.sungPoints,
    state.opts.smoothingWindow ?? 3,
  );
  let nextLinePos = state.nextLinePos;
  const completed: LineScore[] = [];
  while (nextLinePos < state.referenceLines.length) {
    const line = state.referenceLines[nextLinePos] as KaraokeReferenceLine;
    // 行尾 + 匹配窗都已过去才结算，避免句尾演唱点未到先判漏唱。
    if (!flushAll && upToTimeMs < line.endMs + maxDelta) break;
    completed.push(
      scoreKaraokeLine(line.lineIndex, line.points, sung, state.opts),
    );
    nextLinePos++;
  }
  if (completed.length === 0 && !flushAll) {
    return { state, completed };
  }
  // 修剪已结算行时间窗之前的演唱点，防长歌缓冲无限增长；
  // 保留下一行 startMs - maxDelta 之后（其匹配窗可能用到）。
  const nextLine = state.referenceLines[nextLinePos];
  const keepFrom = flushAll
    ? Number.POSITIVE_INFINITY
    : nextLine
      ? nextLine.startMs - maxDelta
      : Number.POSITIVE_INFINITY;
  return {
    state: {
      ...state,
      sungPoints: state.sungPoints.filter((p) => p.timeMs >= keepFrom),
      nextLinePos,
      completedLines: [...state.completedLines, ...completed],
      finished: flushAll,
    },
    completed,
  };
}

/**
 * 喂一个演唱音高点（麦克风帧 PitchDetector 产出，timeMs 为
 * 歌曲进度口径）：先减 latencyOffsetMs 校准，再按当前时刻
 * 结算已结束的参考行。乱序点（timeMs 早于已结算行）仍入缓冲
 * 但不再影响已结算分数。finished 后喂点无操作。
 */
export function pushSungPitchPoint(
  state: ScoringPipelineState,
  point: PitchPoint,
): ScoringPipelineStep {
  if (state.finished) return { state, completed: [] };
  const corrected: PitchPoint = {
    ...point,
    timeMs: point.timeMs - (state.opts.latencyOffsetMs ?? 0),
  };
  const withPoint: ScoringPipelineState = {
    ...state,
    sungPoints: [...state.sungPoints, corrected],
  };
  return settleLines(withPoint, corrected.timeMs, false);
}

/** 批量喂点（离线/mock 验证与录音回放打分）。 */
export function pushSungPitchPoints(
  state: ScoringPipelineState,
  points: readonly PitchPoint[],
): ScoringPipelineStep {
  let current = state;
  const completed: LineScore[] = [];
  for (const point of points) {
    const step = pushSungPitchPoint(current, point);
    current = step.state;
    completed.push(...step.completed);
  }
  return { state: current, completed };
}

/** 唱完/切歌时收尾：结算全部剩余行并汇总总分。 */
export function finishScoringPipeline(
  state: ScoringPipelineState,
): { state: ScoringPipelineState; completed: LineScore[]; score: KaraokeScore } {
  const step = state.finished
    ? { state, completed: [] as LineScore[] }
    : settleLines(state, Number.POSITIVE_INFINITY, true);
  return {
    state: step.state,
    completed: step.completed,
    score: scoreKaraoke(step.state.completedLines),
  };
}

/** 当前已结算部分的阶段总分（演唱中实时显示，未结算行不计）。 */
export function interimScoringTotal(
  state: ScoringPipelineState,
): KaraokeScore {
  return scoreKaraoke(state.completedLines);
}

// ---------------------------------------------------------------------------
// 标准音高参考行生成：逐字歌词时间轴 + 参考音高轨 -> KaraokeReferenceLine[]
// ---------------------------------------------------------------------------

/**
 * 参考音高轨采样点（原唱人声轨离线分析/插件参考轨/本地分析产出）。
 * hz 与 midi 二选一（都给时 hz 优先）；voiced 缺省按有无有效音高判定；
 * confidence 为检测可信度，低于选项门限的点按清音处理。
 */
export interface ReferencePitchSample {
  timeMs: number;
  hz?: number;
  midi?: number;
  voiced?: boolean;
  confidence?: number;
}

export interface BuildReferenceLinesOptions {
  /** 参考点采样间隔 ms（钳制 20..1000），缺省 100。 */
  sampleIntervalMs?: number;
  /**
   * 采样时刻找最近参考采样的最大时间差 ms，缺省 120
   * （与打分匹配窗同量级；参考轨稀疏时可调大）。
   */
  maxSampleDeltaMs?: number;
  /** 参考采样可信度门限 0..1，低于按清音，缺省 0.5。 */
  minConfidence?: number;
  /**
   * 短缺口插值上限 ms：相邻有声采样间隔不超过此值时，缺口内
   * 采样时刻按 midi 线性插值（检测丢帧兜底，置信度折半标记）；
   * 更长缺口视为真实停顿/换气，不插值。缺省 300，0 关闭。
   */
  gapFillMs?: number;
}

interface NormalizedReferenceSample {
  timeMs: number;
  hz: number;
  confidence: number;
}

function normalizeReferenceTrack(
  track: readonly ReferencePitchSample[],
  minConfidence: number,
): NormalizedReferenceSample[] {
  const byTime = new Map<number, NormalizedReferenceSample>();
  for (const sample of track) {
    if (!Number.isFinite(sample.timeMs) || sample.timeMs < 0) continue;
    const hz =
      sample.hz !== undefined && Number.isFinite(sample.hz) && sample.hz > 0
        ? sample.hz
        : sample.midi !== undefined && Number.isFinite(sample.midi)
          ? midiToHz(sample.midi)
          : undefined;
    if (hz === undefined) continue;
    if (sample.voiced === false) continue;
    const confidence = sample.confidence ?? 1;
    if (!Number.isFinite(confidence) || confidence < minConfidence) continue;
    const timeMs = Math.round(sample.timeMs);
    const existing = byTime.get(timeMs);
    if (!existing || confidence > existing.confidence) {
      byTime.set(timeMs, { timeMs, hz, confidence });
    }
  }
  return [...byTime.values()].sort((a, b) => a.timeMs - b.timeMs);
}

/** 二分找 timeMs 处最近采样及前后邻居（track 已排序）。 */
function referenceAt(
  track: readonly NormalizedReferenceSample[],
  timeMs: number,
  maxDeltaMs: number,
  gapFillMs: number,
): PitchPoint {
  let lo = 0;
  let hi = track.length;
  while (lo < hi) {
    const mid = (lo + hi) >> 1;
    if ((track[mid] as NormalizedReferenceSample).timeMs < timeMs) lo = mid + 1;
    else hi = mid;
  }
  const next = track[lo];
  const prev = track[lo - 1];
  let nearest: NormalizedReferenceSample | undefined;
  let nearestDelta = Number.POSITIVE_INFINITY;
  for (const candidate of [prev, next]) {
    if (!candidate) continue;
    const delta = Math.abs(candidate.timeMs - timeMs);
    if (delta < nearestDelta) {
      nearestDelta = delta;
      nearest = candidate;
    }
  }
  if (nearest && nearestDelta <= maxDeltaMs) {
    return {
      timeMs,
      hz: nearest.hz,
      confidence: nearest.confidence,
      voiced: true,
    };
  }
  // 短缺口插值：前后都有声且间隔不长（检测丢帧），midi 线性过渡。
  if (
    gapFillMs > 0 &&
    prev &&
    next &&
    next.timeMs - prev.timeMs <= gapFillMs &&
    timeMs > prev.timeMs &&
    timeMs < next.timeMs
  ) {
    const ratio = (timeMs - prev.timeMs) / (next.timeMs - prev.timeMs);
    const midi =
      hzToMidi(prev.hz) + (hzToMidi(next.hz) - hzToMidi(prev.hz)) * ratio;
    return {
      timeMs,
      hz: midiToHz(midi),
      confidence: Math.min(prev.confidence, next.confidence) / 2,
      voiced: true,
    };
  }
  return { timeMs, voiced: false };
}

/**
 * 由逐字歌词 + 参考音高轨生成标准音高参考行（纯函数）：
 * - 歌词行按 startMs 排序，lineIndex 保留原数组下标（与歌词 UI
 *   行号对齐）；空文本且无逐字词的行（间奏标记）跳过，
 *   endMs<=startMs 的坏行跳过；
 * - 有逐字词的行只在词时间窗内采样（词间停顿不生成参考点，
 *   避免把换气判成漏唱），每词至少一个采样点（词首）；
 *   无逐字词的行在整行时间窗内均匀采样；
 * - 每采样时刻取最近参考采样（超 maxSampleDeltaMs 为清音点），
 *   短缺口按 gapFillMs 插值；无参考轨时全部清音点，
 *   调用方以 summarizeReferenceLines 的 coverage 判定能否打分
 *   （coverage=0 只画歌词不打分，不冒充标准线）。
 * 输出可直接喂 createScoringPipeline；升降调由打分选项平移，
 * 生成时不预平移。
 */
export function buildKaraokeReferenceLines(
  lyrics: readonly LyricLine[],
  track: readonly ReferencePitchSample[],
  opts: BuildReferenceLinesOptions = {},
): KaraokeReferenceLine[] {
  const interval = Math.min(
    1000,
    Math.max(20, Math.round(opts.sampleIntervalMs ?? 100)),
  );
  const maxDelta = Math.max(0, opts.maxSampleDeltaMs ?? 120);
  const minConfidence = Math.min(1, Math.max(0, opts.minConfidence ?? 0.5));
  const gapFill = Math.max(0, opts.gapFillMs ?? 300);
  const normalized = normalizeReferenceTrack(track, minConfidence);

  const sorted = lyrics
    .map((line, index) => ({ line, index }))
    .filter(
      ({ line }) =>
        Number.isFinite(line.startMs) &&
        Number.isFinite(line.endMs) &&
        line.endMs > line.startMs &&
        (line.text.trim() !== "" || (line.words?.length ?? 0) > 0),
    )
    .sort((a, b) => a.line.startMs - b.line.startMs || a.index - b.index);

  return sorted.map(({ line, index }) => {
    const times = new Set<number>();
    const words = (line.words ?? []).filter(
      (w) =>
        Number.isFinite(w.startMs) &&
        Number.isFinite(w.endMs) &&
        w.endMs > w.startMs,
    );
    if (words.length > 0) {
      for (const word of words) {
        for (let t = word.startMs; t < word.endMs; t += interval) {
          times.add(Math.round(t));
        }
        if (![...times].some((t) => t >= word.startMs && t < word.endMs)) {
          times.add(Math.round(word.startMs));
        }
      }
    } else {
      for (let t = line.startMs; t < line.endMs; t += interval) {
        times.add(Math.round(t));
      }
      if (times.size === 0) times.add(Math.round(line.startMs));
    }
    const points = [...times]
      .sort((a, b) => a - b)
      .map((t) => referenceAt(normalized, t, maxDelta, gapFill));
    return {
      lineIndex: index,
      startMs: line.startMs,
      endMs: line.endMs,
      points,
      text: line.text,
      ...(line.translation ? { translation: line.translation } : {}),
    };
  });
}

export interface ReferenceLinesSummary {
  lineCount: number;
  /** 至少一个有声参考点的行数。 */
  linesWithPitch: number;
  voicedPoints: number;
  totalPoints: number;
  /** 有声点占比 0..1；0 表示无标准线来源，不应打分。 */
  coverage: number;
}

export function summarizeReferenceLines(
  lines: readonly KaraokeReferenceLine[],
): ReferenceLinesSummary {
  let linesWithPitch = 0;
  let voicedPoints = 0;
  let totalPoints = 0;
  for (const line of lines) {
    const voiced = line.points.filter((p) => p.voiced && p.hz).length;
    if (voiced > 0) linesWithPitch++;
    voicedPoints += voiced;
    totalPoints += line.points.length;
  }
  return {
    lineCount: lines.length,
    linesWithPitch,
    voicedPoints,
    totalPoints,
    coverage: totalPoints === 0 ? 0 : voicedPoints / totalPoints,
  };
}

// ---------------------------------------------------------------------------
// 参考音高轨离线分析：原唱人声轨 PCM -> ReferencePitchSample[]（纯逻辑）
// ---------------------------------------------------------------------------

export interface AnalyzeReferencePitchTrackOptions {
  /**
   * 分析帧长（采样点），缺省 2048。非法（非有限/<=0）回落缺省，
   * 否则取整钳制到 [64, 262144]。帧长决定最低可检基频与时间分辨率：
   * 16kHz 下 2048 点 = 128ms 窗，44.1kHz 下约 46ms。
   */
  frameSize?: number;
  /**
   * 帧移（采样点），缺省 512。非法回落缺省，否则取整且至少 1；
   * 可大于 frameSize（帧间留空，一般不建议）。16kHz 下 512 点 = 32ms 步进。
   */
  hopSize?: number;
  /**
   * 轨在歌曲时间轴上的起点偏移 ms，缺省 0：人声轨文件若与歌曲
   * 起点不对齐（如裁过片头），以此平移全部采样时刻。非有限回落 0。
   */
  startOffsetMs?: number;
  /**
   * 声道数，缺省 1。>1 时样本按交织排列（LRLR…）逐采样点平均
   * 下混单声道，尾部不足一帧声道的残样丢弃。非法回落 1，上限 32。
   */
  channels?: number;
  /** 基频搜索下限 Hz，透传 estimatePitch，缺省 70。 */
  minHz?: number;
  /** 基频搜索上限 Hz，透传 estimatePitch，缺省 1000。 */
  maxHz?: number;
  /** RMS 静音门限，透传 estimatePitch，缺省 0.01。 */
  silenceRms?: number;
  /** 自相关清晰度门限，透传 estimatePitch，缺省 0.6。 */
  minClarity?: number;
  /**
   * 有声 hz 中值滤波窗口（帧），缺省 5；0/1 关闭，偶数向上取奇数，
   * 上限 31。仅窗口内有声点参与，清音点不被填出声。
   */
  medianWindow?: number;
  /**
   * 短清音缺口插值上限（帧），缺省 1：不超过此帧数、且两侧都有声
   * 的清音段按 midi 线性插值填为有声（confidence 折半标记为推测值）；
   * 0 关闭，负数按 0，上限 50。更长缺口视为真实停顿/换气，不填。
   */
  fillShortGapFrames?: number;
  /**
   * 孤立有声段清理门限（帧），缺省 2：连续有声帧数少于此值的段
   * 整体清音化（滤单帧误检/噪声尖峰）；<=1 关闭，上限 1000。
   */
  minVoicedRunFrames?: number;
}

export interface ReferencePitchTrackSummary {
  frameCount: number;
  voicedFrames: number;
  /** 有声帧占比 0..1。 */
  voicedRatio: number;
  /** 首末采样时刻跨度 ms（单帧/空轨为 0）。 */
  durationMs: number;
  /** 有声帧 hz 极值/中位数，无有声帧时缺省。 */
  minHz?: number;
  maxHz?: number;
  medianHz?: number;
}

function clampAnalyzeInt(
  value: number | undefined,
  fallback: number,
  min: number,
  max: number,
): number {
  if (value === undefined || !Number.isFinite(value)) return fallback;
  return Math.min(max, Math.max(min, Math.round(value)));
}

/** frame/hop/channels 专用：非正值无关闭语义，视为非法回落缺省。 */
function clampPositiveAnalyzeInt(
  value: number | undefined,
  fallback: number,
  min: number,
  max: number,
): number {
  if (value === undefined || !Number.isFinite(value) || value <= 0) {
    return fallback;
  }
  return Math.min(max, Math.max(min, Math.round(value)));
}

/** midi 域中位数（偶数个取两中点几何均值），入参非空。 */
function medianHzOf(values: readonly number[]): number {
  const sorted = [...values].sort((a, b) => a - b);
  const mid = Math.floor(sorted.length / 2);
  const hi = sorted[mid] as number;
  if (sorted.length % 2 === 1) return hi;
  return Math.sqrt((sorted[mid - 1] as number) * hi);
}

/**
 * 原唱人声轨 PCM 离线批量分析为参考音高轨（纯函数，无 IO）：
 * 逐帧切窗（帧中心为采样时刻）跑 estimatePitch 判有声/清音，
 * 每帧产出一个 ReferencePitchSample（有声带 hz 与
 * confidence=clarity，清音 voiced=false 不带 hz），可直接喂
 * buildKaraokeReferenceLines。尾部不足一帧的残样丢弃，不补零帧
 * （补零会把句尾误判成清音段）。
 *
 * 后处理顺序（每步基于上一步结果、判定读快照防级联）：
 * 1. 孤立倍频/半频折叠：前后相邻帧都有声且彼此接近（<=100 cents）
 *    而本帧约为其 2 倍/0.5 倍（偏差 <=150 cents）时折回——只修孤立
 *    单帧，持续真实八度跳的邻居彼此不接近，不误修；
 * 2. 中值滤波（medianWindow）：压剩余单帧野点/抖动，阶跃式换音
 *    不被抹平（中值保边），清音不填；
 * 3. 孤立有声段清理（minVoicedRunFrames）：先去掉伪有声段，
 *    免得下一步插值把伪段与真段连成一片；
 * 4. 短缺口插值（fillShortGapFrames）：在存活有声段之间填检测
 *    丢帧，midi 线性过渡、confidence 取两侧较小者折半。
 *
 * 坏输入不抛错：sampleRate 非有限/<=0、样本短于一帧返回空数组；
 * frame/hop/channels 等非法选项钳制回落；NaN/Infinity 样本在
 * 下混时清洗为 0，不污染自相关。样本为 [-1,1] 口径 PCM。
 * 性能：estimatePitch 为 O(frameSize × lag 区间) 自相关，长轨
 * 建议先降采样到 16kHz 左右并在 worker/后台线程跑（见选项注释
 * 的帧长/步进换算）；可用性先看 summarizeReferencePitchTrack。
 */
export function analyzeReferencePitchTrack(
  samples: ArrayLike<number>,
  sampleRate: number,
  opts: AnalyzeReferencePitchTrackOptions = {},
): ReferencePitchSample[] {
  if (!samples || !Number.isFinite(sampleRate) || sampleRate <= 0) return [];
  const frameSize = clampPositiveAnalyzeInt(opts.frameSize, 2048, 64, 262144);
  const hopSize = clampPositiveAnalyzeInt(opts.hopSize, 512, 1, 262144);
  const channels = clampPositiveAnalyzeInt(opts.channels, 1, 1, 32);
  const startOffsetMs =
    opts.startOffsetMs !== undefined && Number.isFinite(opts.startOffsetMs)
      ? opts.startOffsetMs
      : 0;
  const monoLength = Math.floor(samples.length / channels);
  if (monoLength < frameSize) return [];

  // 下混 + 清洗：非有限样本归零，避免 NaN 污染整帧自相关。
  const mono = new Float32Array(monoLength);
  for (let i = 0; i < monoLength; i++) {
    let sum = 0;
    for (let ch = 0; ch < channels; ch++) {
      const v = samples[i * channels + ch] ?? 0;
      sum += Number.isFinite(v) ? v : 0;
    }
    mono[i] = sum / channels;
  }

  const pitchOpts: PitchEstimateOptions = {
    ...(opts.minHz !== undefined ? { minHz: opts.minHz } : {}),
    ...(opts.maxHz !== undefined ? { maxHz: opts.maxHz } : {}),
    ...(opts.silenceRms !== undefined ? { silenceRms: opts.silenceRms } : {}),
    ...(opts.minClarity !== undefined ? { minClarity: opts.minClarity } : {}),
  };
  const frameCount = Math.floor((monoLength - frameSize) / hopSize) + 1;
  const timesMs = new Array<number>(frameCount);
  // hz[i] 为 null 即清音帧；confidence 与有声帧一一对应。
  const hz = new Array<number | null>(frameCount).fill(null);
  const confidence = new Array<number>(frameCount).fill(0);
  for (let f = 0; f < frameCount; f++) {
    const frameStart = f * hopSize;
    timesMs[f] = Math.round(
      startOffsetMs + ((frameStart + frameSize / 2) / sampleRate) * 1000,
    );
    const estimate = estimatePitch(
      mono.subarray(frameStart, frameStart + frameSize),
      sampleRate,
      pitchOpts,
    );
    if (estimate && Number.isFinite(estimate.hz) && estimate.hz > 0) {
      hz[f] = estimate.hz;
      confidence[f] = Math.min(1, Math.max(0, estimate.clarity));
    }
  }

  // 1) 孤立倍频/半频折叠：邻居彼此接近且本帧约 2 倍/0.5 倍才折回。
  const beforeFold = [...hz];
  for (let i = 1; i < frameCount - 1; i++) {
    const prev = beforeFold[i - 1];
    const current = beforeFold[i];
    const next = beforeFold[i + 1];
    if (prev == null || current == null || next == null) continue;
    if (Math.abs(centsDeviation(next, prev, { octaveFold: false })) > 100) {
      continue;
    }
    const reference = Math.sqrt(prev * next);
    const deviation = centsDeviation(current, reference, {
      octaveFold: false,
    });
    if (Math.abs(deviation - 1200) <= 150) hz[i] = current / 2;
    else if (Math.abs(deviation + 1200) <= 150) hz[i] = current * 2;
  }

  // 2) 中值滤波：仅窗口内有声点参与，清音点原样保留。
  let medianWindow = clampAnalyzeInt(opts.medianWindow, 5, 0, 31);
  if (medianWindow > 1 && medianWindow % 2 === 0) medianWindow += 1;
  if (medianWindow > 1) {
    const half = Math.floor(medianWindow / 2);
    const beforeMedian = [...hz];
    for (let i = 0; i < frameCount; i++) {
      if (beforeMedian[i] == null) continue;
      const voiced: number[] = [];
      for (
        let j = Math.max(0, i - half);
        j <= Math.min(frameCount - 1, i + half);
        j++
      ) {
        const v = beforeMedian[j];
        if (v != null) voiced.push(v);
      }
      if (voiced.length >= 2) hz[i] = medianHzOf(voiced);
    }
  }

  // 3) 孤立有声段清理：连续有声帧不足门限的段整体清音化。
  const minVoicedRun = clampAnalyzeInt(opts.minVoicedRunFrames, 2, 0, 1000);
  if (minVoicedRun > 1) {
    let i = 0;
    while (i < frameCount) {
      if (hz[i] == null) {
        i++;
        continue;
      }
      let end = i;
      while (end + 1 < frameCount && hz[end + 1] != null) end++;
      if (end - i + 1 < minVoicedRun) {
        for (let j = i; j <= end; j++) hz[j] = null;
      }
      i = end + 1;
    }
  }

  // 4) 短缺口插值：两侧都有声的短清音段 midi 线性过渡，置信度折半。
  const fillGap = clampAnalyzeInt(opts.fillShortGapFrames, 1, 0, 50);
  if (fillGap > 0) {
    let i = 0;
    while (i < frameCount) {
      if (hz[i] != null) {
        i++;
        continue;
      }
      let end = i;
      while (end + 1 < frameCount && hz[end + 1] == null) end++;
      const leftHz = i > 0 ? hz[i - 1] : null;
      const rightHz = end + 1 < frameCount ? hz[end + 1] : null;
      if (leftHz != null && rightHz != null && end - i + 1 <= fillGap) {
        const leftMidi = hzToMidi(leftHz);
        const rightMidi = hzToMidi(rightHz);
        const span = end - i + 2;
        const filledConfidence =
          Math.min(confidence[i - 1] ?? 0, confidence[end + 1] ?? 0) / 2;
        for (let j = i; j <= end; j++) {
          hz[j] = midiToHz(leftMidi + ((rightMidi - leftMidi) * (j - i + 1)) / span);
          confidence[j] = filledConfidence;
        }
      }
      i = end + 1;
    }
  }

  return timesMs.map((timeMs, i) => {
    const value = hz[i];
    return value != null
      ? { timeMs, hz: value, voiced: true, confidence: confidence[i] ?? 0 }
      : { timeMs, voiced: false };
  });
}

/**
 * 参考音高轨可用性摘要：调用方据 voicedRatio 判这条轨能不能当
 * 标准线——真实歌曲含前奏/间奏/换气，占比本就不会接近 1，但若
 * 低到个位数百分比（多半是纯伴奏/噪声轨或门限不对），应明示
 * 无标准线、只画歌词不打分，而不是拿稀疏野点冒充参考线。
 * 有声判定与 buildKaraokeReferenceLines 同口径（voiced=false 或
 * 无有效 hz/midi 为清音；confidence 不参与，门限由调用方另判）。
 */
export function summarizeReferencePitchTrack(
  track: readonly ReferencePitchSample[],
): ReferencePitchTrackSummary {
  const voicedHz: number[] = [];
  let minTime = Number.POSITIVE_INFINITY;
  let maxTime = Number.NEGATIVE_INFINITY;
  for (const sample of track) {
    if (Number.isFinite(sample.timeMs)) {
      minTime = Math.min(minTime, sample.timeMs);
      maxTime = Math.max(maxTime, sample.timeMs);
    }
    if (sample.voiced === false) continue;
    const value =
      sample.hz !== undefined && Number.isFinite(sample.hz) && sample.hz > 0
        ? sample.hz
        : sample.midi !== undefined && Number.isFinite(sample.midi)
          ? midiToHz(sample.midi)
          : undefined;
    if (value !== undefined) voicedHz.push(value);
  }
  const frameCount = track.length;
  let minHz = Number.POSITIVE_INFINITY;
  let maxHz = Number.NEGATIVE_INFINITY;
  for (const value of voicedHz) {
    minHz = Math.min(minHz, value);
    maxHz = Math.max(maxHz, value);
  }
  return {
    frameCount,
    voicedFrames: voicedHz.length,
    voicedRatio: frameCount === 0 ? 0 : voicedHz.length / frameCount,
    durationMs:
      Number.isFinite(minTime) && Number.isFinite(maxTime)
        ? Math.max(0, Math.round(maxTime - minTime))
        : 0,
    ...(voicedHz.length > 0
      ? { minHz, maxHz, medianHz: medianHzOf(voicedHz) }
      : {}),
  };
}

// ---------------------------------------------------------------------------
// 双行歌词对齐：当前行/下一行/行内与逐字进度（纯函数，K 歌页双行显示）
// ---------------------------------------------------------------------------

export interface KaraokeDualLyric {
  /** 当前行在原歌词数组中的下标，未开唱（首行之前）为 -1。 */
  currentIndex: number;
  current: LyricLine | null;
  next: LyricLine | null;
  /** 当前行进度 0..1（间奏期停在 1 直到下一行开始）。 */
  progress: number;
  /** 当前逐字词下标（无逐字/未到词窗为 -1）。 */
  currentWordIndex: number;
  /** 当前词进度 0..1。 */
  wordProgress: number;
}

/**
 * 按歌曲进度对齐双行歌词：当前行 = 最后一个 startMs<=positionMs
 * 的行（间奏期保持上一行、progress=1，下一行预告）；首行之前
 * current=null、next=首行；末行之后 next=null。歌词可未排序，
 * 内部按 startMs 排序后以原下标回传（与参考行 lineIndex 一致）。
 */
export function karaokeDualLyricAt(
  lyrics: readonly LyricLine[],
  positionMs: number,
): KaraokeDualLyric {
  const sorted = lyrics
    .map((line, index) => ({ line, index }))
    .filter(
      ({ line }) =>
        Number.isFinite(line.startMs) &&
        Number.isFinite(line.endMs) &&
        line.endMs > line.startMs,
    )
    .sort((a, b) => a.line.startMs - b.line.startMs || a.index - b.index);
  if (sorted.length === 0 || positionMs < (sorted[0]?.line.startMs ?? 0)) {
    return {
      currentIndex: -1,
      current: null,
      next: sorted[0]?.line ?? null,
      progress: 0,
      currentWordIndex: -1,
      wordProgress: 0,
    };
  }
  let pos = 0;
  for (let i = 0; i < sorted.length; i++) {
    if ((sorted[i] as { line: LyricLine }).line.startMs <= positionMs) pos = i;
    else break;
  }
  const current = sorted[pos] as { line: LyricLine; index: number };
  const next = sorted[pos + 1]?.line ?? null;
  const span = current.line.endMs - current.line.startMs;
  const progress =
    span > 0
      ? Math.min(1, Math.max(0, (positionMs - current.line.startMs) / span))
      : 1;
  let currentWordIndex = -1;
  let wordProgress = 0;
  const words = current.line.words ?? [];
  for (let i = 0; i < words.length; i++) {
    const word = words[i] as { startMs: number; endMs: number };
    if (positionMs >= word.startMs && positionMs < word.endMs) {
      currentWordIndex = i;
      const wordSpan = word.endMs - word.startMs;
      wordProgress =
        wordSpan > 0 ? (positionMs - word.startMs) / wordSpan : 1;
      break;
    }
  }
  return {
    currentIndex: current.index,
    current: current.line,
    next,
    progress,
    currentWordIndex,
    wordProgress,
  };
}

// ---------------------------------------------------------------------------
// 扫码点歌信令 payload 契约（signaling queue 类型，手机页 <-> 电视 host）
// ---------------------------------------------------------------------------

/**
 * queue 信令 payload（手机扫码页发、电视 host 收；host 回 ack/state）：
 * - enqueue：点歌请求，recordingId 有则为 NAS 曲库曲，无则手动
 *   歌名/歌手（host 以插件聚合搜索解析，解析不到回 ack rejected）；
 * - pin/remove/skip：队列操作（itemId 为 host 队列项 id，
 *   skip 无 itemId 表示切当前曲，host 可按权限拒绝）；
 * - ack：host 对 enqueue 的回执（定向回点歌手机）；
 * - state：host 广播的队列全量状态（新成员加入后 host 应重播，
 *   广播不补发迟到者，见 signaling.ts 投递语义）。
 */
export type KaraokeQueueSignalPayload =
  | {
      action: "enqueue";
      requestId: string;
      recordingId?: string;
      title: string;
      artists: string[];
      requestedBy?: string;
    }
  | { action: "pin" | "remove"; itemId: string }
  | { action: "skip" }
  | {
      action: "ack";
      requestId: string;
      status: "queued" | "duplicate" | "rejected";
      itemId?: string;
      message?: string;
    }
  | {
      action: "state";
      items: KaraokeQueueItem[];
      currentId?: string;
    };

function isRecordValue(value: unknown): value is Record<string, unknown> {
  return typeof value === "object" && value !== null && !Array.isArray(value);
}

function optionalSignalText(
  value: unknown,
  maxLength: number,
): string | undefined | null {
  if (value === undefined || value === null || value === "") return undefined;
  if (typeof value !== "string" || value.length > maxLength) return null;
  return value;
}

/**
 * 校验/归一 queue 信令 payload（纯函数）：形状合法返回归一副本
 * （剥未知字段、限长），非法返回 null（host/手机页直接丢弃，
 * 不让畸形 payload 进队列状态机）。state.items 逐项校验
 * KaraokeQueueItem 必需字段，任一坏项整包拒绝（全量状态宁缺勿错）。
 */
export function parseKaraokeQueueSignal(
  payload: unknown,
): KaraokeQueueSignalPayload | null {
  if (!isRecordValue(payload)) return null;
  switch (payload.action) {
    case "enqueue": {
      const requestId = optionalSignalText(payload.requestId, 128);
      const title = optionalSignalText(payload.title, 200);
      const recordingId = optionalSignalText(payload.recordingId, 256);
      const requestedBy = optionalSignalText(payload.requestedBy, 32);
      if (!requestId || !title || recordingId === null || requestedBy === null) {
        return null;
      }
      if (
        payload.artists !== undefined &&
        (!Array.isArray(payload.artists) ||
          payload.artists.length > 16 ||
          payload.artists.some(
            (a) => typeof a !== "string" || a.length > 100,
          ))
      ) {
        return null;
      }
      return {
        action: "enqueue",
        requestId,
        ...(recordingId ? { recordingId } : {}),
        title,
        artists: [...((payload.artists as string[] | undefined) ?? [])],
        ...(requestedBy ? { requestedBy } : {}),
      };
    }
    case "pin":
    case "remove": {
      const itemId = optionalSignalText(payload.itemId, 256);
      if (!itemId) return null;
      return { action: payload.action, itemId };
    }
    case "skip":
      return { action: "skip" };
    case "ack": {
      const requestId = optionalSignalText(payload.requestId, 128);
      const itemId = optionalSignalText(payload.itemId, 256);
      const message = optionalSignalText(payload.message, 200);
      if (!requestId || itemId === null || message === null) return null;
      if (
        payload.status !== "queued" &&
        payload.status !== "duplicate" &&
        payload.status !== "rejected"
      ) {
        return null;
      }
      return {
        action: "ack",
        requestId,
        status: payload.status,
        ...(itemId ? { itemId } : {}),
        ...(message ? { message } : {}),
      };
    }
    case "state": {
      if (!Array.isArray(payload.items) || payload.items.length > 200) {
        return null;
      }
      const items: KaraokeQueueItem[] = [];
      for (const raw of payload.items) {
        if (!isRecordValue(raw)) return null;
        const id = optionalSignalText(raw.id, 256);
        const recordingId = optionalSignalText(raw.recordingId, 256);
        const title = optionalSignalText(raw.title, 200);
        const requestedBy = optionalSignalText(raw.requestedBy, 32);
        const accompanimentSourceId = optionalSignalText(
          raw.accompanimentSourceId,
          256,
        );
        if (
          !id ||
          !recordingId ||
          !title ||
          requestedBy === null ||
          accompanimentSourceId === null ||
          !Array.isArray(raw.artists) ||
          raw.artists.some((a) => typeof a !== "string" || a.length > 100) ||
          (raw.status !== "queued" &&
            raw.status !== "playing" &&
            raw.status !== "done" &&
            raw.status !== "skipped") ||
          (raw.vocalMode !== "original" &&
            raw.vocalMode !== "accompaniment" &&
            raw.vocalMode !== "mix") ||
          typeof raw.keyShiftSemitones !== "number" ||
          !Number.isFinite(raw.keyShiftSemitones) ||
          typeof raw.enqueuedAt !== "string" ||
          raw.enqueuedAt.length > 64
        ) {
          return null;
        }
        items.push({
          id,
          recordingId,
          title,
          artists: [...(raw.artists as string[])],
          ...(requestedBy ? { requestedBy } : {}),
          status: raw.status,
          ...(accompanimentSourceId ? { accompanimentSourceId } : {}),
          vocalMode: raw.vocalMode,
          keyShiftSemitones: clampKeyShift(raw.keyShiftSemitones),
          enqueuedAt: raw.enqueuedAt,
        });
      }
      const currentId = optionalSignalText(payload.currentId, 256);
      if (currentId === null) return null;
      return {
        action: "state",
        items,
        ...(currentId ? { currentId } : {}),
      };
    }
    default:
      return null;
  }
}

// ---------------------------------------------------------------------------
// 录音混音与混响参数（录制伴奏+人声混音文件，服务端录音管理共用形状）
// ---------------------------------------------------------------------------

export type ReverbPreset = "dry" | "room" | "ktv" | "stage";

export interface ReverbSettings {
  preset: ReverbPreset;
  /** 房间大小 0..1（延迟线长度/衰减）。 */
  roomSize: number;
  /** 高频阻尼 0..1（越大越闷）。 */
  damping: number;
  /** 湿声比例 0..1（0=干声）。 */
  wetLevel: number;
  /** 预延迟 ms（0..200）。 */
  preDelayMs: number;
}

export const REVERB_PRESETS: Record<ReverbPreset, ReverbSettings> = {
  dry: { preset: "dry", roomSize: 0, damping: 0.5, wetLevel: 0, preDelayMs: 0 },
  room: {
    preset: "room",
    roomSize: 0.35,
    damping: 0.55,
    wetLevel: 0.18,
    preDelayMs: 12,
  },
  ktv: {
    preset: "ktv",
    roomSize: 0.65,
    damping: 0.45,
    wetLevel: 0.32,
    preDelayMs: 28,
  },
  stage: {
    preset: "stage",
    roomSize: 0.9,
    damping: 0.35,
    wetLevel: 0.45,
    preDelayMs: 55,
  },
};

/** 混响参数钳制（纯函数）：非法/缺省字段回落 preset 缺省，preset 非法回落 ktv。 */
export function clampReverbSettings(
  input: Partial<ReverbSettings> | null | undefined,
): ReverbSettings {
  const preset: ReverbPreset =
    input?.preset === "dry" ||
    input?.preset === "room" ||
    input?.preset === "ktv" ||
    input?.preset === "stage"
      ? input.preset
      : "ktv";
  const base = REVERB_PRESETS[preset];
  const clamp01 = (value: number | undefined, fallback: number) =>
    value === undefined || !Number.isFinite(value)
      ? fallback
      : Math.min(1, Math.max(0, value));
  return {
    preset,
    roomSize: clamp01(input?.roomSize, base.roomSize),
    damping: clamp01(input?.damping, base.damping),
    wetLevel: clamp01(input?.wetLevel, base.wetLevel),
    preDelayMs:
      input?.preDelayMs === undefined || !Number.isFinite(input.preDelayMs)
        ? base.preDelayMs
        : Math.min(200, Math.max(0, Math.round(input.preDelayMs))),
  };
}

/** 录音混音设置（随录音文件存服务端 mix 字段，多端回放/再混音用）。 */
export interface KaraokeRecordingMix {
  /** 伴奏轨音量 0..1.5。 */
  accompanimentVolume: number;
  /** 人声轨音量 0..1.5。 */
  vocalVolume: number;
  reverb: ReverbSettings;
  vocalMode: VocalMode;
  keyShiftSemitones: number;
}

export function clampRecordingMix(
  input: Partial<KaraokeRecordingMix> | null | undefined,
): KaraokeRecordingMix {
  const clampVolume = (value: number | undefined) =>
    value === undefined || !Number.isFinite(value)
      ? 1
      : Math.min(1.5, Math.max(0, value));
  return {
    accompanimentVolume: clampVolume(input?.accompanimentVolume),
    vocalVolume: clampVolume(input?.vocalVolume),
    reverb: clampReverbSettings(input?.reverb),
    vocalMode:
      input?.vocalMode === "original" ||
      input?.vocalMode === "accompaniment" ||
      input?.vocalMode === "mix"
        ? input.vocalMode
        : "accompaniment",
    keyShiftSemitones: clampKeyShift(input?.keyShiftSemitones ?? 0),
  };
}
