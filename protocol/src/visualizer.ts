/**
 * 增强项可视化引擎纯逻辑（独立可视化窗口 / 可视化屏保 / 舞台主题频谱，
 * 纯逻辑，无 IO）：FFT 幅度谱 → 对数频带分箱 → dB 归一化 → 平滑
 * （attack/release）+ 峰值保持衰落，及 PCM 波形 min/max 包络与电平。
 * 效果数不作硬指标（参考 ElegantMusicDesktop 多效果，本项目先落地
 * bars / mirror_bars / wave / circular 四种，新增效果只加枚举与绘制）。
 *
 * 数据口径（宿主喂帧时须对齐，Android 侧见 player/VisualizerLogic.kt
 * 同语义镜像 + player/VisualizerAudioSource.kt 的字节转换）：
 * - 幅度谱 magnitudes 为半谱线性幅度数组，长度 N 覆盖 0..Nyquist
 *   （含两端），第 k 个 bin 中心频率 = k/(N-1) * sampleRateHz/2；
 *   Android Visualizer.getFft 转换后即此口径（长度 captureSize/2+1）。
 *   幅度以 1 为满幅参考（0 dB），宿主按自身 FFT 缩放归一后喂入。
 * - PCM 为单声道归一化样本 [-1,1]（立体声由宿主先混单声道）。
 * - 未接真实音频数据时宿主应喂空帧/零帧呈现静默态，不得用本模块
 *   伪造跳动数据冒充真实频谱（演示模式须由 UI 明确标注、默认关）。
 *
 * 全部纯函数、不可变（状态步进返回新状态）；坏输入安全回落：
 * 空数组 → 零值输出，NaN/Infinity/负幅度 → 0，坏参数 → 缺省/钳制，
 * 不抛错（UI 帧循环竞态友好，同 mv.ts/karaoke.ts 口径）。
 * Android 镜像：player/VisualizerLogic.kt，改逻辑须两边同步，
 * 断言见 tools/visualizer-verify.mjs。
 */

// ---------------------------------------------------------------------------
// 效果与参数
// ---------------------------------------------------------------------------

/** 可视化效果：bars 频谱柱 / mirror_bars 上下镜像柱 / wave 波形包络 / circular 环形柱。 */
export type VisualizerEffect = "bars" | "mirror_bars" | "wave" | "circular";

export const VISUALIZER_EFFECTS: readonly VisualizerEffect[] = [
  "bars",
  "mirror_bars",
  "wave",
  "circular",
];

export function isVisualizerEffect(value: unknown): value is VisualizerEffect {
  return (
    value === "bars" ||
    value === "mirror_bars" ||
    value === "wave" ||
    value === "circular"
  );
}

/** dB 下限地板：magnitudeToDb / 电平 dB 不低于此值（静音即此值，避免 -Infinity 进 UI）。 */
export const VISUALIZER_DB_FLOOR = -120;

export interface VisualizerParams {
  effect: VisualizerEffect;
  /** 频带数（柱数），钳制 4..128，缺省 48。 */
  bandCount: number;
  /** 分箱下限频率 Hz，钳制 20..4000，缺省 40（以下低频隆隆声不画）。 */
  minFrequencyHz: number;
  /** 分箱上限频率 Hz，钳制 100..24000 且须大于 minFrequencyHz，缺省 16000。 */
  maxFrequencyHz: number;
  /** dB 映射下限（≤ 此值柱高 0），钳制 -120..-6，缺省 -60。 */
  minDb: number;
  /** dB 映射上限（≥ 此值柱高 1），钳制 -60..12 且须大于 minDb，缺省 0。 */
  maxDb: number;
  /**
   * 上升平滑系数 0..1（每帧，宿主帧率下）：value += (target-value)*attack。
   * 1=瞬时跟上，越小越迟缓；缺省 0.65。
   */
  attack: number;
  /** 下落平滑系数 0..1（每帧），缺省 0.18（比 attack 慢，柱体回落有拖尾）。 */
  release: number;
  /** 峰值标记保持时长 ms，钳制 0..10000，缺省 600。 */
  peakHoldMs: number;
  /** 峰值保持期后衰落速率（归一化柱高/秒），钳制 0..4，缺省 0.45。 */
  peakDecayPerSecond: number;
  /** 是否绘制峰值标记（绘制层读，纯逻辑步进始终维护峰值）。缺省 true。 */
  showPeaks: boolean;
  /** 幅度增益（进 dB 前乘），钳制 0..4，缺省 1；0=视觉静音。 */
  gain: number;
  /** 柱间隙占柱槽宽比例 0..0.9（绘制层读），缺省 0.35。 */
  barGapRatio: number;
}

export const DEFAULT_VISUALIZER_PARAMS: VisualizerParams = {
  effect: "bars",
  bandCount: 48,
  minFrequencyHz: 40,
  maxFrequencyHz: 16_000,
  minDb: -60,
  maxDb: 0,
  attack: 0.65,
  release: 0.18,
  peakHoldMs: 600,
  peakDecayPerSecond: 0.45,
  showPeaks: true,
  gain: 1,
  barGapRatio: 0.35,
};

function finiteOr(value: number | undefined, fallback: number): number {
  return value !== undefined && Number.isFinite(value) ? value : fallback;
}

function clamp(value: number, min: number, max: number): number {
  return Math.min(max, Math.max(min, value));
}

/**
 * 参数钳制（纯函数）：缺省/NaN/Infinity 字段回落缺省值，数值字段钳制
 * 到 VisualizerParams 注明的范围，未知 effect 回落 "bars"；
 * maxFrequencyHz ≤ minFrequencyHz 时抬到 minFrequencyHz*2，
 * maxDb ≤ minDb 时抬到 minDb+6（保证映射区间非空）。
 * 设置恢复/用户配置入口先过本函数再喂帧步进。
 */
export function clampVisualizerParams(
  input?: Partial<VisualizerParams> | null,
): VisualizerParams {
  const d = DEFAULT_VISUALIZER_PARAMS;
  const src: Partial<VisualizerParams> = input ?? {};
  const minFrequencyHz = clamp(
    finiteOr(src.minFrequencyHz, d.minFrequencyHz),
    20,
    4_000,
  );
  let maxFrequencyHz = clamp(
    finiteOr(src.maxFrequencyHz, d.maxFrequencyHz),
    100,
    24_000,
  );
  if (maxFrequencyHz <= minFrequencyHz) {
    maxFrequencyHz = minFrequencyHz * 2;
  }
  const minDb = clamp(finiteOr(src.minDb, d.minDb), VISUALIZER_DB_FLOOR, -6);
  let maxDb = clamp(finiteOr(src.maxDb, d.maxDb), -60, 12);
  if (maxDb <= minDb) maxDb = minDb + 6;
  return {
    effect: isVisualizerEffect(src.effect) ? src.effect : d.effect,
    bandCount: Math.round(
      clamp(finiteOr(src.bandCount, d.bandCount), 4, 128),
    ),
    minFrequencyHz,
    maxFrequencyHz,
    minDb,
    maxDb,
    attack: clamp(finiteOr(src.attack, d.attack), 0, 1),
    release: clamp(finiteOr(src.release, d.release), 0, 1),
    peakHoldMs: clamp(finiteOr(src.peakHoldMs, d.peakHoldMs), 0, 10_000),
    peakDecayPerSecond: clamp(
      finiteOr(src.peakDecayPerSecond, d.peakDecayPerSecond),
      0,
      4,
    ),
    showPeaks: src.showPeaks ?? d.showPeaks,
    gain: clamp(finiteOr(src.gain, d.gain), 0, 4),
    barGapRatio: clamp(finiteOr(src.barGapRatio, d.barGapRatio), 0, 0.9),
  };
}

// ---------------------------------------------------------------------------
// 频谱柱变换：对数频带分箱 + dB 映射/归一化
// ---------------------------------------------------------------------------

export interface SpectrumBandOptions {
  /** 频带数，钳制 1..512（参数层再收紧到 4..128），缺省 48。 */
  bandCount?: number;
  /** 采样率 Hz，坏值回落 44100。 */
  sampleRateHz?: number;
  /** 分箱下限 Hz，缺省 40；坏值/越界口径同 clampVisualizerParams。 */
  minFrequencyHz?: number;
  /** 分箱上限 Hz，缺省 16000；超过 Nyquist 的频带取最近 bin（见分箱说明）。 */
  maxFrequencyHz?: number;
}

function resolveBandOptions(opts: SpectrumBandOptions): {
  bandCount: number;
  sampleRateHz: number;
  minFrequencyHz: number;
  maxFrequencyHz: number;
} {
  const params = clampVisualizerParams({
    ...(opts.minFrequencyHz !== undefined
      ? { minFrequencyHz: opts.minFrequencyHz }
      : {}),
    ...(opts.maxFrequencyHz !== undefined
      ? { maxFrequencyHz: opts.maxFrequencyHz }
      : {}),
  });
  const sampleRateHz =
    opts.sampleRateHz !== undefined &&
    Number.isFinite(opts.sampleRateHz) &&
    opts.sampleRateHz > 0
      ? opts.sampleRateHz
      : 44_100;
  return {
    bandCount: Math.round(
      clamp(finiteOr(opts.bandCount, DEFAULT_VISUALIZER_PARAMS.bandCount), 1, 512),
    ),
    sampleRateHz,
    minFrequencyHz: params.minFrequencyHz,
    maxFrequencyHz: params.maxFrequencyHz,
  };
}

/**
 * 对数（几何）频带边缘频率，长度 bandCount+1：
 * edges[i] = minFrequencyHz * (maxFrequencyHz/minFrequencyHz)^(i/bandCount)，
 * 相邻边缘比恒定（每带等比宽，低频细、高频粗，合听觉对数尺度）。
 * 坏参数口径同 clampVisualizerParams / SpectrumBandOptions。
 */
export function logBandEdges(opts: SpectrumBandOptions = {}): number[] {
  const { bandCount, minFrequencyHz, maxFrequencyHz } =
    resolveBandOptions(opts);
  const ratio = maxFrequencyHz / minFrequencyHz;
  const edges: number[] = [];
  for (let i = 0; i <= bandCount; i++) {
    edges.push(minFrequencyHz * Math.pow(ratio, i / bandCount));
  }
  return edges;
}

/** 坏幅度（NaN/Infinity/负值）一律按 0（幅度按定义非负，负值是坏数据不取绝对值）。 */
function sanitizeMagnitude(value: number | undefined): number {
  return value !== undefined && Number.isFinite(value) && value > 0
    ? value
    : 0;
}

/**
 * FFT 幅度谱 → 对数频带幅度（纯函数，长度恒为 bandCount）：
 * - bin 中心频率落入 [edges[i], edges[i+1]) 归该带（末带含上限），
 *   带内取最大幅度（峰值保持口径，窄带正弦不被宽带平均稀释）；
 * - minFrequencyHz 以下 / maxFrequencyHz 以上的 bin 不参与
 *   （DC 与超声不画）；
 * - 无 bin 落入的带（低频带比 bin 间隔还窄，或上限超 Nyquist）
 *   取距带几何中心频率最近的 bin 幅度，避免柱体出现空洞；
 * - 空输入/单 bin（只有 DC）→ 全零；坏幅度按 0。
 */
export function binMagnitudesToLogBands(
  magnitudes: ArrayLike<number>,
  opts: SpectrumBandOptions = {},
): number[] {
  const { bandCount, sampleRateHz } = resolveBandOptions(opts);
  const bands = new Array<number>(bandCount).fill(0);
  const n = magnitudes.length;
  if (n < 2) return bands;
  const nyquist = sampleRateHz / 2;
  const edges = logBandEdges(opts);
  const filled = new Array<boolean>(bandCount).fill(false);
  for (let k = 0; k < n; k++) {
    const freq = (k / (n - 1)) * nyquist;
    if (freq < (edges[0] as number) || freq > (edges[bandCount] as number)) {
      continue;
    }
    // 二分找 freq 所在带：最大的 i 使 edges[i] <= freq，钳制到末带。
    let lo = 0;
    let hi = bandCount;
    while (lo < hi) {
      const mid = (lo + hi + 1) >> 1;
      if ((edges[mid] as number) <= freq) lo = mid;
      else hi = mid - 1;
    }
    const band = Math.min(lo, bandCount - 1);
    const magnitude = sanitizeMagnitude(magnitudes[k]);
    if (!filled[band] || magnitude > (bands[band] as number)) {
      bands[band] = magnitude;
      filled[band] = true;
    }
  }
  for (let i = 0; i < bandCount; i++) {
    if (filled[i]) continue;
    const center = Math.sqrt(
      (edges[i] as number) * (edges[i + 1] as number),
    );
    const nearestBin = clamp(
      Math.round((center / nyquist) * (n - 1)),
      0,
      n - 1,
    );
    bands[i] = sanitizeMagnitude(magnitudes[nearestBin]);
  }
  return bands;
}

/**
 * 线性幅度 → dB（20*log10(magnitude/reference)），地板
 * VISUALIZER_DB_FLOOR：幅度 ≤0/坏值/极小一律回落地板，
 * reference 坏值（≤0/NaN）回落 1。
 */
export function magnitudeToDb(magnitude: number, reference = 1): number {
  const ref =
    Number.isFinite(reference) && reference > 0 ? reference : 1;
  const m = sanitizeMagnitude(magnitude);
  if (m <= 0) return VISUALIZER_DB_FLOOR;
  return Math.max(VISUALIZER_DB_FLOOR, 20 * Math.log10(m / ref));
}

/** dB → 线性幅度（magnitudeToDb 的逆，坏 dB 按地板处理）。 */
export function dbToMagnitude(db: number, reference = 1): number {
  const ref =
    Number.isFinite(reference) && reference > 0 ? reference : 1;
  const value = Number.isFinite(db) ? Math.max(db, VISUALIZER_DB_FLOOR) : VISUALIZER_DB_FLOOR;
  return ref * Math.pow(10, value / 20);
}

/**
 * dB → 归一化柱高 0..1：[minDb,maxDb] 线性映射、两端钳制。
 * 坏区间（maxDb≤minDb）口径同 clampVisualizerParams 先修正；
 * db 为 NaN → 0，+Infinity → 1，-Infinity → 0。
 */
export function normalizeDb(
  db: number,
  minDb: number = DEFAULT_VISUALIZER_PARAMS.minDb,
  maxDb: number = DEFAULT_VISUALIZER_PARAMS.maxDb,
): number {
  if (Number.isNaN(db)) return 0;
  const params = clampVisualizerParams({ minDb, maxDb });
  return clamp(
    (db - params.minDb) / (params.maxDb - params.minDb),
    0,
    1,
  );
}

export interface MagnitudeNormalizeOptions {
  minDb?: number;
  maxDb?: number;
  /** 满幅参考（0 dB 对应幅度），坏值回落 1。 */
  reference?: number;
  /** 进 dB 前增益，NaN 回落 1，负值按 0（视觉静音）。 */
  gain?: number;
}

/** 单幅度 → 归一化柱高 0..1（增益 → dB → 区间映射）。坏幅度 → 0。 */
export function magnitudeToNormalized(
  magnitude: number,
  opts: MagnitudeNormalizeOptions = {},
): number {
  const gain =
    opts.gain === undefined || Number.isNaN(opts.gain)
      ? 1
      : Math.max(0, opts.gain);
  const scaled = sanitizeMagnitude(magnitude) * gain;
  return normalizeDb(
    magnitudeToDb(scaled, opts.reference ?? 1),
    opts.minDb ?? DEFAULT_VISUALIZER_PARAMS.minDb,
    opts.maxDb ?? DEFAULT_VISUALIZER_PARAMS.maxDb,
  );
}

/** 幅度数组逐个归一化（长度不变，坏值 → 0）。 */
export function normalizeMagnitudes(
  magnitudes: ArrayLike<number>,
  opts: MagnitudeNormalizeOptions = {},
): number[] {
  const out: number[] = [];
  for (let i = 0; i < magnitudes.length; i++) {
    out.push(magnitudeToNormalized(magnitudes[i] as number, opts));
  }
  return out;
}

/**
 * 一帧幅度谱 → 归一化柱高（分箱 + dB 归一化，无状态）：
 * 宿主每帧调用后喂 stepSpectrumFrame 做平滑/峰值，
 * 或直接用 processSpectrumFrame 一步完成。
 */
export function spectrumBarsFromMagnitudes(
  magnitudes: ArrayLike<number>,
  sampleRateHz: number,
  params: VisualizerParams = DEFAULT_VISUALIZER_PARAMS,
): number[] {
  const p = clampVisualizerParams(params);
  const bands = binMagnitudesToLogBands(magnitudes, {
    bandCount: p.bandCount,
    sampleRateHz,
    minFrequencyHz: p.minFrequencyHz,
    maxFrequencyHz: p.maxFrequencyHz,
  });
  return normalizeMagnitudes(bands, {
    minDb: p.minDb,
    maxDb: p.maxDb,
    gain: p.gain,
  });
}

// ---------------------------------------------------------------------------
// 帧状态步进：平滑（attack/release）+ 峰值保持与衰落
// ---------------------------------------------------------------------------

/**
 * 频谱帧状态（纯逻辑，不可变）：values 为平滑后柱高 0..1，
 * peaks 为峰值标记柱高 0..1（恒 ≥ values），peakHoldUntilMs
 * 为各带峰值保持到期时刻（与宿主传入 nowMs 同一单调时钟）。
 */
export interface SpectrumFrameState {
  values: number[];
  peaks: number[];
  peakHoldUntilMs: number[];
}

export function createSpectrumFrameState(
  bandCount: number = DEFAULT_VISUALIZER_PARAMS.bandCount,
): SpectrumFrameState {
  const count = Math.round(
    clamp(finiteOr(bandCount, DEFAULT_VISUALIZER_PARAMS.bandCount), 1, 512),
  );
  return {
    values: new Array<number>(count).fill(0),
    peaks: new Array<number>(count).fill(0),
    peakHoldUntilMs: new Array<number>(count).fill(0),
  };
}

/** 平滑吸附阈值：与目标差小于此值直接吸附，避免渐近尾巴永不归零（静默态须真零）。 */
const SMOOTH_SNAP_EPSILON = 0.001;

/**
 * 步进一帧（纯函数，返回新状态，不改入参）：
 * - 平滑：target 高于当前用 attack 系数、低于用 release 系数
 *   （每帧系数，与 dtMs 无关，宿主以固定帧率调用）；
 *   与目标差 < 0.001 直接吸附到目标；
 * - 峰值：平滑值 ≥ 峰值时峰值跟上并刷新保持期
 *   （holdUntil = nowMs + peakHoldMs）；保持期内峰值不动；
 *   过期后按 peakDecayPerSecond * dtMs/1000 线性衰落，
 *   但不低于当前平滑值；
 * - target 长度与状态不一致：缺的带按 0（衰落到静默），
 *   多的截断；状态为空而 target 非空时按 target 长度建状态；
 * - target 坏值按 0、超 1 钳制；nowMs 坏值按 0，
 *   dtMs 坏值/负值按 0（本帧不衰落）。
 * 无真实数据时宿主喂全零 target，柱体与峰值自然衰落到静默，
 * 不得改喂伪造数据（演示模式除外且须 UI 标注）。
 */
export function stepSpectrumFrame(
  state: SpectrumFrameState,
  target: ArrayLike<number>,
  nowMs: number,
  dtMs: number,
  params: VisualizerParams = DEFAULT_VISUALIZER_PARAMS,
): SpectrumFrameState {
  const p = clampVisualizerParams(params);
  const base =
    state.values.length > 0
      ? state
      : createSpectrumFrameState(Math.max(1, target.length));
  const now = Number.isFinite(nowMs) ? nowMs : 0;
  const dt = Number.isFinite(dtMs) && dtMs > 0 ? dtMs : 0;
  const count = base.values.length;
  const values = new Array<number>(count);
  const peaks = new Array<number>(count);
  const peakHoldUntilMs = new Array<number>(count);
  for (let i = 0; i < count; i++) {
    const prev = clamp(finiteOr(base.values[i], 0), 0, 1);
    const goal = clamp(
      i < target.length ? finiteOr(target[i], 0) : 0,
      0,
      1,
    );
    const coeff = goal > prev ? p.attack : p.release;
    let value = prev + (goal - prev) * coeff;
    if (Math.abs(goal - value) < SMOOTH_SNAP_EPSILON) value = goal;
    value = clamp(value, 0, 1);
    values[i] = value;

    const prevPeak = clamp(finiteOr(base.peaks[i], 0), 0, 1);
    const prevHoldUntil = finiteOr(base.peakHoldUntilMs[i], 0);
    if (value >= prevPeak) {
      peaks[i] = value;
      peakHoldUntilMs[i] = now + p.peakHoldMs;
    } else if (now < prevHoldUntil) {
      peaks[i] = prevPeak;
      peakHoldUntilMs[i] = prevHoldUntil;
    } else {
      peaks[i] = Math.max(
        value,
        prevPeak - (p.peakDecayPerSecond * dt) / 1000,
      );
      peakHoldUntilMs[i] = prevHoldUntil;
    }
  }
  return { values, peaks, peakHoldUntilMs };
}

/**
 * 一帧幅度谱全管线：分箱 → dB 归一化 → 平滑/峰值步进。
 * 状态带数与 params.bandCount 不一致时按 params 重建状态
 * （切效果参数/柱数时宿主无需手动重置）。
 */
export function processSpectrumFrame(
  state: SpectrumFrameState,
  magnitudes: ArrayLike<number>,
  sampleRateHz: number,
  nowMs: number,
  dtMs: number,
  params: VisualizerParams = DEFAULT_VISUALIZER_PARAMS,
): SpectrumFrameState {
  const p = clampVisualizerParams(params);
  const base =
    state.values.length === p.bandCount
      ? state
      : createSpectrumFrameState(p.bandCount);
  const bars = spectrumBarsFromMagnitudes(magnitudes, sampleRateHz, p);
  return stepSpectrumFrame(base, bars, nowMs, dtMs, p);
}

// ---------------------------------------------------------------------------
// 波形变换：PCM min/max 包络降采样 + RMS/峰值电平
// ---------------------------------------------------------------------------

/** 波形包络点：一个降采样桶内的最小/最大样本与 RMS，均为 [-1,1] 口径（rms 非负）。 */
export interface WaveformEnvelopePoint {
  min: number;
  max: number;
  rms: number;
}

/** 坏 PCM 样本（NaN/Infinity）按 0，超幅钳制到 [-1,1]。 */
function sanitizePcmSample(value: number | undefined): number {
  return value !== undefined && Number.isFinite(value)
    ? clamp(value, -1, 1)
    : 0;
}

/**
 * PCM → min/max 包络降采样（纯函数，长度恒为 pointCount）：
 * 样本按 [floor(i*n/count), floor((i+1)*n/count)) 均匀分桶，
 * 每桶取 min/max/rms（波形绘制画 min..max 竖线，峰值不被平均抹掉）。
 * pointCount 钳制 1..4096（非有限回落 64）；pointCount > 样本数时
 * 空桶取最近样本（min=max=该样本）；空 PCM → 全零包络（静默态）。
 */
export function waveformEnvelope(
  pcm: ArrayLike<number>,
  pointCount: number,
): WaveformEnvelopePoint[] {
  const count = Math.round(
    clamp(finiteOr(pointCount, 64), 1, 4_096),
  );
  const n = pcm.length;
  const out: WaveformEnvelopePoint[] = [];
  for (let i = 0; i < count; i++) {
    if (n === 0) {
      out.push({ min: 0, max: 0, rms: 0 });
      continue;
    }
    const start = Math.floor((i * n) / count);
    const end = Math.floor(((i + 1) * n) / count);
    if (end <= start) {
      const sample = sanitizePcmSample(pcm[Math.min(start, n - 1)]);
      out.push({ min: sample, max: sample, rms: Math.abs(sample) });
      continue;
    }
    let min = Infinity;
    let max = -Infinity;
    let energy = 0;
    for (let j = start; j < end; j++) {
      const sample = sanitizePcmSample(pcm[j]);
      if (sample < min) min = sample;
      if (sample > max) max = sample;
      energy += sample * sample;
    }
    out.push({ min, max, rms: Math.sqrt(energy / (end - start)) });
  }
  return out;
}

/** 音频电平：rms/peak 为线性 0..1，rmsDb/peakDb 以满幅 1 为 0 dB、地板 -120。 */
export interface AudioLevel {
  rms: number;
  peak: number;
  rmsDb: number;
  peakDb: number;
}

/**
 * PCM 电平（纯函数）：RMS 与峰值（绝对值最大样本）。
 * 空 PCM/全坏样本 → 全零电平、dB 为地板（静默口径，不冒充有声）。
 */
export function audioLevel(pcm: ArrayLike<number>): AudioLevel {
  const n = pcm.length;
  if (n === 0) {
    return {
      rms: 0,
      peak: 0,
      rmsDb: VISUALIZER_DB_FLOOR,
      peakDb: VISUALIZER_DB_FLOOR,
    };
  }
  let energy = 0;
  let peak = 0;
  for (let i = 0; i < n; i++) {
    const sample = sanitizePcmSample(pcm[i]);
    energy += sample * sample;
    const abs = Math.abs(sample);
    if (abs > peak) peak = abs;
  }
  const rms = Math.sqrt(energy / n);
  return {
    rms,
    peak,
    rmsDb: magnitudeToDb(rms),
    peakDb: magnitudeToDb(peak),
  };
}
