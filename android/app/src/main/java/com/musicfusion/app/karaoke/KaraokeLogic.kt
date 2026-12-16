package com.musicfusion.app.karaoke

import com.musicfusion.app.plugin.AccompanimentCandidate
import com.musicfusion.app.plugin.AccompanimentTier
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
* 三期 K 歌纯逻辑 Android 镜像（静态代码，未编译验证）：
* 点歌队列状态机、伴奏候选合并去重/可信度、逐句打分与增量
* 打分管线，语义与 protocol/src/karaoke.ts 逐条对齐（该 TS 实现
* 有 Node 实跑断言 tools/karaoke-verify.mjs /
* karaoke-queue-verify.mjs / karaoke-scoring-verify.mjs，
* 改逻辑须两边同步，同 player/MvSync.kt 先例）。
* 归一化复刻 protocol/src/merge.ts normalizeText/normalizeArtists
* （NFKC→小写→去括号注记→去 feat 段→去标点空白；繁简不转换）。
*/

// ---- 归一化（merge.ts 镜像） ----

private val BRACKET_RE = Regex("""\([^)]*\)|（[^）]*）|【[^】]*】|\[[^\]]*]""")
private val FEAT_RE = Regex("""\b(feat\.?|ft\.?|featuring)\b.*$""", RegexOption.IGNORE_CASE)
private val PUNCT_RE = Regex("""[\s\-_·・.,，。:：;；'"“”‘’!！?？/\\|&+*~～]""")
private val ARTIST_SPLIT_RE =
Regex("""[/、,&＆+]|\bfeat\.?\b|\bft\.?\b|\bwith\b""", RegexOption.IGNORE_CASE)

fun normalizeText(raw: String): String {
var s = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase()
s = BRACKET_RE.replace(s, " ")
s = FEAT_RE.replace(s, " ")
s = PUNCT_RE.replace(s, "")
return s.trim()
}

fun normalizeArtists(artists: List<String>): List<String> =
artists.flatMap { it.split(ARTIST_SPLIT_RE)}
.map { normalizeText(it)}
.filter { it.isNotEmpty()}
.distinct()
.sorted()

// ---- 伴奏候选（karaoke.ts 镜像） ----

/** 原唱/伴唱模式，与 protocol VocalMode 对齐。 */
enum class VocalMode { ORIGINAL, ACCOMPANIMENT, MIX}

const val KEY_SHIFT_MIN = -6
const val KEY_SHIFT_MAX = 6

fun clampKeyShift(semitones: Int): Int =
min(KEY_SHIFT_MAX, max(KEY_SHIFT_MIN, semitones))

/**
* 候选有效 tier 等级（越小越优先）：dual_track 但确无人声轨时
* 降为二级；hasVocalTrack 未知不降级。tier.ordinal 即等级-1。
*/
fun effectiveAccompanimentTierRank(candidate: AccompanimentCandidate): Int =
if (candidate.tier == AccompanimentTier.DUAL_TRACK &&
candidate.hasVocalTrack == false
) AccompanimentTier.ACCOMPANIMENT_ONLY.ordinal
else candidate.tier.ordinal

/** 候选排序比较：有效 tier → 可信度降序（缺省 0）→ |时长差| 升序。 */
fun compareAccompanimentCandidates(
a: AccompanimentCandidate,
b: AccompanimentCandidate,
): Int {
val tier = effectiveAccompanimentTierRank(a) -
effectiveAccompanimentTierRank(b)
if (tier!= 0) return tier
val conf = (b.matchConfidence?: 0.0).compareTo(a.matchConfidence?: 0.0)
if (conf!= 0) return conf
val da = a.durationDiffMs?.let { abs(it)}?: Long.MAX_VALUE
val db = b.durationDiffMs?.let { abs(it)}?: Long.MAX_VALUE
return da.compareTo(db)
}

fun chooseAccompanimentCandidate(
candidates: List<AccompanimentCandidate>,
): AccompanimentCandidate? {
var best: AccompanimentCandidate? = null
for (c in candidates) {
if (best == null || compareAccompanimentCandidates(c, best!!) < 0) best = c
}
return best
}

private val ACCOMPANIMENT_TITLE_SUFFIXES = listOf(
"伴奏版", "纯音乐版", "伴奏", "纯音乐", "karaoke", "instrumental", "offvocal",
)

/** 伴奏标题归一化：normalizeText 后剥尾缀伴奏标记（剥空则不剥）。 */
fun normalizeAccompanimentTitle(title: String): String {
var s = normalizeText(title)
var stripped = true
while (stripped) {
stripped = false
for (suffix in ACCOMPANIMENT_TITLE_SUFFIXES) {
if (s.length > suffix.length && s.endsWith(suffix)) {
s = s.dropLast(suffix.length)
stripped = true
}
}
}
return s
}

private fun artistsOverlap(a: List<String>, b: List<String>): Boolean {
val setB = normalizeArtists(b).toSet()
return normalizeArtists(a).any { it in setB}
}

private val DISTINGUISHING_VERSION_TAGS = listOf(
"live", "remix", "acoustic", "现场", "翻唱", "cover", "demo",
"sped up", "slowed", "nightcore",
)

private fun distinguishingVersionTag(title: String): String? {
val lower = Normalizer.normalize(title, Normalizer.Form.NFKC).lowercase()
return DISTINGUISHING_VERSION_TAGS.firstOrNull { lower.contains(it)}
}

/**
* 宿主给伴奏候选补 matchConfidence（插件未给时用，0..1）：
* 歌名相等 0.55/包含 0.30 + 歌手交集 0.30/未知 0.10 +
* 时长差档位 0.15/0.10/0.05；歌名不沾边封顶 0.20、
* 歌手确不交集封顶 0.50、版本标记不一致或时长差 >15s 封顶 0.60。
* durationDiffMs 为候选-原曲（带符号），缺省由双方时长现算。
*/
fun accompanimentConfidence(
candidate: AccompanimentCandidate,
trackTitle: String,
trackArtists: List<String>,
trackDurationMs: Long?,
): Double {
val candTitle = normalizeAccompanimentTitle(candidate.title)
val normTrackTitle = normalizeAccompanimentTitle(trackTitle)
val titleEqual = candTitle.isNotEmpty() && candTitle == normTrackTitle
val titleContains =!titleEqual && candTitle.isNotEmpty() &&
normTrackTitle.isNotEmpty() &&
(candTitle.contains(normTrackTitle) || normTrackTitle.contains(candTitle))
var score = when {
titleEqual -> 0.55
titleContains -> 0.3
else -> 0.0
}
val candArtists = normalizeArtists(candidate.artists)
val normTrackArtists = normalizeArtists(trackArtists)
val artistKnown = candArtists.isNotEmpty() && normTrackArtists.isNotEmpty()
val artistMatch = artistKnown &&
artistsOverlap(candidate.artists, trackArtists)
score += when {
artistMatch -> 0.3
artistKnown -> 0.0
else -> 0.1
}
val durationDiffMs = candidate.durationDiffMs
?: if (candidate.durationMs!= null && trackDurationMs!= null)
candidate.durationMs - trackDurationMs else null
val absDiff = durationDiffMs?.let { abs(it)}
score += when {
absDiff == null -> 0.05
absDiff <= 2_000 -> 0.15
absDiff <= 5_000 -> 0.1
absDiff <= 10_000 -> 0.05
else -> 0.0
}
if (!titleEqual &&!titleContains) score = min(score, 0.2)
if (artistKnown &&!artistMatch) score = min(score, 0.5)
if (distinguishingVersionTag(candidate.title)!=
distinguishingVersionTag(trackTitle)
) score = min(score, 0.6)
if (absDiff!= null && absDiff > 15_000) score = min(score, 0.6)
return (min(1.0, max(0.0, score)) * 1000).roundToInt() / 1000.0
}

const val ACCOMPANIMENT_MERGE_DURATION_TOLERANCE_MS = 3_000L

/** 一组同插件伴奏候选：pluginId 由宿主标注，覆盖候选自带值。 */
data class AccompanimentCandidateGroup(
val pluginId: String,
val candidates: List<AccompanimentCandidate>,
)

private fun isSameAccompanimentCandidate(
a: AccompanimentCandidate,
b: AccompanimentCandidate,
durationToleranceMs: Long,
): Boolean {
if (a.candidateId.isNotEmpty() && a.candidateId == b.candidateId &&
a.pluginId == b.pluginId
) return true
if (effectiveAccompanimentTierRank(a)!=
effectiveAccompanimentTierRank(b)
) return false
val titleA = normalizeAccompanimentTitle(a.title)
if (titleA.isEmpty() || titleA!= normalizeAccompanimentTitle(b.title)) {
return false
}
if (distinguishingVersionTag(a.title)!=
distinguishingVersionTag(b.title)
) return false
if (!artistsOverlap(a.artists, b.artists)) return false
if (a.durationMs == null || b.durationMs == null) return false
return abs(a.durationMs - b.durationMs) <= durationToleranceMs
}

/**
* 伴奏候选合并去重（protocol mergeAccompanimentCandidates 镜像）：
* 同源（pluginId+candidateId）无条件判同；跨插件须有效 tier 相同
* + 歌名归一相等 + 版本标记一致 + 歌手交集 + 时长差 ≤ 容差，
* 证据不足不合并。判同时保留更优者（同分先到），输出按候选
* 比较器排序，[0] 即三级策略选择。
*/
fun mergeAccompanimentCandidates(
groups: List<AccompanimentCandidateGroup>,
durationToleranceMs: Long = ACCOMPANIMENT_MERGE_DURATION_TOLERANCE_MS,
): List<AccompanimentCandidate> {
val flat = groups.flatMap { group ->
group.candidates.map { it.copy(pluginId = group.pluginId)}
}
val kept = mutableListOf<AccompanimentCandidate>()
for (candidate in flat) {
val idx = kept.indexOfFirst {
isSameAccompanimentCandidate(it, candidate, durationToleranceMs)
}
if (idx < 0) {
kept += candidate
} else if (compareAccompanimentCandidates(candidate, kept[idx]) < 0) {
kept[idx] = candidate
}
}
return kept.withIndex()
.sortedWith { x, y ->
val c = compareAccompanimentCandidates(x.value, y.value)
if (c!= 0) c else x.index - y.index
}
.map { it.value}
}

// ---- 点歌队列（karaoke.ts 镜像） ----

enum class KaraokeQueueStatus { QUEUED, PLAYING, DONE, SKIPPED}

data class KaraokeQueueItem(
val id: String,
val recordingId: String,
val title: String,
val artists: List<String>,
val requestedBy: String? = null,
val status: KaraokeQueueStatus,
val accompanimentSourceId: String? = null,
val vocalMode: VocalMode = VocalMode.ACCOMPANIMENT,
val keyShiftSemitones: Int = 0,
val enqueuedAt: String,
)

/**
* 点歌队列状态（不可变）：至多一项 PLAYING 且 currentId 与之相等；
* 无操作返回原状态引用，调用方可用 === 判断未变化。
*/
data class KaraokeQueueState(
val items: List<KaraokeQueueItem> = emptyList(),
val currentId: String? = null,
)

data class EnqueueKaraokeInput(
val id: String,
val recordingId: String,
val title: String,
val artists: List<String>,
val requestedBy: String? = null,
val accompanimentSourceId: String? = null,
val vocalMode: VocalMode = VocalMode.ACCOMPANIMENT,
val keyShiftSemitones: Int = 0,
val enqueuedAt: String,
)

data class EnqueueKaraokeResult(
val state: KaraokeQueueState,
val item: KaraokeQueueItem,
val duplicate: Boolean,
)

private fun withQueueItems(items: List<KaraokeQueueItem>): KaraokeQueueState {
val current = items.firstOrNull { it.status == KaraokeQueueStatus.PLAYING}
return KaraokeQueueState(items, current?.id)
}

fun currentKaraokeItem(state: KaraokeQueueState): KaraokeQueueItem? =
state.items.firstOrNull {
it.id == state.currentId && it.status == KaraokeQueueStatus.PLAYING
}?: state.items.firstOrNull { it.status == KaraokeQueueStatus.PLAYING}

fun nextUpKaraokeItem(state: KaraokeQueueState): KaraokeQueueItem? =
state.items.firstOrNull { it.status == KaraokeQueueStatus.QUEUED}

/**
* 点歌入队：同 recordingId + 同 requestedBy（缺省/空串同归本机）
* 且 queued/playing 时重复拒绝；不同人点同歌各排一首；
* done/skipped 后可重点；id 冲突同样拒绝。空闲入队即开唱，
* 已有待唱无当前曲时只排队不插队。
*/
fun enqueueKaraoke(
state: KaraokeQueueState,
input: EnqueueKaraokeInput,
): EnqueueKaraokeResult {
state.items.firstOrNull { it.id == input.id}?.let {
return EnqueueKaraokeResult(state, it, duplicate = true)
}
state.items.firstOrNull {
(it.status == KaraokeQueueStatus.QUEUED ||
it.status == KaraokeQueueStatus.PLAYING) &&
it.recordingId == input.recordingId &&
(it.requestedBy?: "") == (input.requestedBy?: "")
}?.let { return EnqueueKaraokeResult(state, it, duplicate = true)}

val idle = state.items.none { it.status == KaraokeQueueStatus.PLAYING} &&
state.items.none { it.status == KaraokeQueueStatus.QUEUED}
val item = KaraokeQueueItem(
id = input.id,
recordingId = input.recordingId,
title = input.title,
artists = input.artists,
requestedBy = input.requestedBy?.takeIf { it.isNotEmpty()},
status = if (idle) KaraokeQueueStatus.PLAYING
else KaraokeQueueStatus.QUEUED,
accompanimentSourceId = input.accompanimentSourceId,
vocalMode = input.vocalMode,
keyShiftSemitones = clampKeyShift(input.keyShiftSemitones),
enqueuedAt = input.enqueuedAt,
)
return EnqueueKaraokeResult(
withQueueItems(state.items + item), item, duplicate = false)
}

data class RemoveKaraokeResult(
val state: KaraokeQueueState,
val removed: Boolean,
)

/** 删歌：queued/历史可删，playing 不可删（须切歌/播完）。 */
fun removeKaraokeItem(
state: KaraokeQueueState,
id: String,
): RemoveKaraokeResult {
val target = state.items.firstOrNull { it.id == id}
if (target == null || target.status == KaraokeQueueStatus.PLAYING) {
return RemoveKaraokeResult(state, removed = false)
}
return RemoveKaraokeResult(
withQueueItems(state.items.filter { it.id!= id}), removed = true)
}

/** 顶歌：queued 项移到 queued 段队首，playing 与历史不受影响。 */
fun pinKaraokeItemToTop(
state: KaraokeQueueState,
id: String,
): KaraokeQueueState {
val idx = state.items.indexOfFirst { it.id == id}
val item = state.items.getOrNull(idx)?: return state
if (item.status!= KaraokeQueueStatus.QUEUED) return state
val firstQueuedIdx = state.items.indexOfFirst {
it.status == KaraokeQueueStatus.QUEUED
}
if (idx == firstQueuedIdx) return state
val items = state.items.toMutableList()
items.removeAt(idx)
items.add(firstQueuedIdx, item)
return withQueueItems(items)
}

private fun finishCurrentKaraokeItem(
state: KaraokeQueueState,
finishedStatus: KaraokeQueueStatus,
): KaraokeQueueState {
val current = currentKaraokeItem(state)
val next = nextUpKaraokeItem(state)
if (current == null && next == null) return state
val items = state.items.map { item ->
when {
current!= null && item.id == current.id ->
item.copy(status = finishedStatus)
next!= null && item.id == next.id ->
item.copy(status = KaraokeQueueStatus.PLAYING)
else -> item
}
}
return withQueueItems(items)
}

/** 切歌：当前 → SKIPPED，下一 queued → PLAYING；无当前有待唱则开唱队首。 */
fun skipCurrentKaraokeItem(state: KaraokeQueueState): KaraokeQueueState =
finishCurrentKaraokeItem(state, KaraokeQueueStatus.SKIPPED)

/** 播完切下一：当前 → DONE，其余语义同切歌。 */
fun advanceKaraokeQueue(state: KaraokeQueueState): KaraokeQueueState =
finishCurrentKaraokeItem(state, KaraokeQueueStatus.DONE)

private fun updateKaraokeQueueItem(
state: KaraokeQueueState,
id: String,
patch: (KaraokeQueueItem) -> KaraokeQueueItem,
): KaraokeQueueState {
val target = state.items.firstOrNull { it.id == id}?: return state
if (target.status!= KaraokeQueueStatus.QUEUED &&
target.status!= KaraokeQueueStatus.PLAYING
) return state
val patched = patch(target)
if (patched == target) return state
return withQueueItems(
state.items.map { if (it.id == id) patched else it})
}

/** 设原唱/伴唱模式：仅 queued/playing 项可设。 */
fun setKaraokeVocalMode(
state: KaraokeQueueState,
id: String,
vocalMode: VocalMode,
): KaraokeQueueState = updateKaraokeQueueItem(state, id) {
if (it.vocalMode == vocalMode) it else it.copy(vocalMode = vocalMode)
}

/** 设升降调（半音，钳制 ±6）：仅 queued/playing 项可设。 */
fun setKaraokeKeyShift(
state: KaraokeQueueState,
id: String,
semitones: Int,
): KaraokeQueueState {
val clamped = clampKeyShift(semitones)
return updateKaraokeQueueItem(state, id) {
if (it.keyShiftSemitones == clamped) it
else it.copy(keyShiftSemitones = clamped)
}
}

// ---- 打分与打分管线（karaoke.ts 镜像） ----

/** 音高线点：hz 缺省/voiced=false 为清音/停顿帧。 */
data class PitchPoint(
val timeMs: Long,
val hz: Double? = null,
val confidence: Double? = null,
val voiced: Boolean,
)

data class LineScore(
val lineIndex: Int,
val score: Double,
val matchedPoints: Int,
val referencePoints: Int,
val coverage: Double,
val meanAbsCents: Double?,
)

enum class KaraokeGrade { S, A, B, C, D}

data class KaraokeScore(
val totalScore: Double,
val grade: KaraokeGrade,
val lines: List<LineScore>,
val meanAbsCents: Double?,
val coverage: Double,
)

fun gradeForScore(totalScore: Double): KaraokeGrade = when {
totalScore >= 90 -> KaraokeGrade.S
totalScore >= 80 -> KaraokeGrade.A
totalScore >= 65 -> KaraokeGrade.B
totalScore >= 50 -> KaraokeGrade.C
else -> KaraokeGrade.D
}

data class ScoreLineOptions(
val maxTimeDeltaMs: Long = 150,
val fullScoreCents: Double = 50.0,
val zeroScoreCents: Double = 200.0,
val keyShiftSemitones: Int = 0,
)

/**
* 逐句打分：每个标准有声点在 ±maxTimeDeltaMs 内找最近演唱点，
* cents 偏差（八度折叠）满分/零分门限间线性，漏唱零分。
*/
fun scoreKaraokeLine(
lineIndex: Int,
reference: List<PitchPoint>,
sung: List<PitchPoint>,
opts: ScoreLineOptions = ScoreLineOptions(),
): LineScore {
val zero = max(opts.fullScoreCents + 1, opts.zeroScoreCents)
val shift = clampKeyShift(opts.keyShiftSemitones)
val sungVoiced = sung.filter { it.voiced && (it.hz?: 0.0) > 0}
val refVoiced = reference.filter { it.voiced && (it.hz?: 0.0) > 0}
var matched = 0
var pointScoreSum = 0.0
var absCentsSum = 0.0
for (ref in refVoiced) {
var best: PitchPoint? = null
var bestDelta = Long.MAX_VALUE
for (s in sungVoiced) {
val delta = abs(s.timeMs - ref.timeMs)
if (delta < bestDelta) {
bestDelta = delta
best = s
}
}
if (best == null || bestDelta > opts.maxTimeDeltaMs) continue
val refHz = ref.hz!! * 2.0.pow(shift / 12.0)
val absCents = abs(PitchDetector.centsDeviation(best.hz!!, refHz))
matched++
absCentsSum += absCents
pointScoreSum += if (absCents <= opts.fullScoreCents) 1.0
else max(0.0, 1 - (absCents - opts.fullScoreCents) /
(zero - opts.fullScoreCents))
}
val total = refVoiced.size
return LineScore(
lineIndex = lineIndex,
score = if (total == 0) 0.0 else pointScoreSum / total * 100,
matchedPoints = matched,
referencePoints = total,
coverage = if (total == 0) 0.0 else matched.toDouble() / total,
meanAbsCents = if (matched == 0) null else absCentsSum / matched,
)
}

/** 总分汇总：逐句按参考点数加权。 */
fun scoreKaraoke(lines: List<LineScore>): KaraokeScore {
var weighted = 0.0
var weightTotal = 0
var matched = 0
var reference = 0
var centsWeighted = 0.0
var centsWeight = 0
for (line in lines) {
weighted += line.score * line.referencePoints
weightTotal += line.referencePoints
matched += line.matchedPoints
reference += line.referencePoints
if (line.meanAbsCents!= null && line.matchedPoints > 0) {
centsWeighted += line.meanAbsCents * line.matchedPoints
centsWeight += line.matchedPoints
}
}
val totalScore = if (weightTotal == 0) 0.0 else weighted / weightTotal
return KaraokeScore(
totalScore = totalScore,
grade = gradeForScore(totalScore),
lines = lines,
meanAbsCents = if (centsWeight == 0) null
else centsWeighted / centsWeight,
coverage = if (reference == 0) 0.0
else matched.toDouble() / reference,
)
}

/** 标准音高参考行：一句歌词时间窗内的标准音高点。 */
data class KaraokeReferenceLine(
val lineIndex: Int,
val startMs: Long,
val endMs: Long,
val points: List<PitchPoint>,
val text: String? = null,
val translation: String? = null,
)

data class ScoringPipelineOptions(
val score: ScoreLineOptions = ScoreLineOptions(),
/** 无线麦/采集延迟校准：喂点时 timeMs 先减此值。 */
val latencyOffsetMs: Long = 0,
/** 中值平滑窗口（1=不平滑），缺省 3。 */
val smoothingWindow: Int = 3,
)

/**
* 演唱音高点中值平滑（下中位数，偶数个有声点不取平均防野点
* 拉偏）；清音点原样保留。
*/
fun smoothPitchPoints(
points: List<PitchPoint>,
window: Int = 3,
): List<PitchPoint> {
val w = max(1, window)
if (w <= 1 || points.isEmpty()) return points.map { it.copy()}
val half = w / 2
return points.mapIndexed { i, point ->
if (!point.voiced || point.hz == null) return@mapIndexed point.copy()
val voicedHz = mutableListOf<Double>()
for (j in max(0, i - half)..min(points.size - 1, i + half)) {
val p = points[j]
if (p.voiced && p.hz!= null) voicedHz += p.hz
}
if (voicedHz.size < 2) return@mapIndexed point.copy()
voicedHz.sort()
point.copy(hz = voicedHz[(voicedHz.size - 1) / 2])
}
}

data class ScoringPipelineState(
val referenceLines: List<KaraokeReferenceLine>,
val opts: ScoringPipelineOptions = ScoringPipelineOptions(),
val sungPoints: List<PitchPoint> = emptyList(),
val nextLinePos: Int = 0,
val completedLines: List<LineScore> = emptyList(),
val finished: Boolean = false,
)

fun createScoringPipeline(
referenceLines: List<KaraokeReferenceLine>,
opts: ScoringPipelineOptions = ScoringPipelineOptions(),
): ScoringPipelineState = ScoringPipelineState(
referenceLines = referenceLines.sortedBy { it.startMs},
opts = opts,
)

data class ScoringPipelineStep(
val state: ScoringPipelineState,
val completed: List<LineScore>,
)

private fun settleLines(
state: ScoringPipelineState,
upToTimeMs: Long,
flushAll: Boolean,
): ScoringPipelineStep {
val maxDelta = state.opts.score.maxTimeDeltaMs
val sung = smoothPitchPoints(state.sungPoints, state.opts.smoothingWindow)
var nextLinePos = state.nextLinePos
val completed = mutableListOf<LineScore>()
while (nextLinePos < state.referenceLines.size) {
val line = state.referenceLines[nextLinePos]
if (!flushAll && upToTimeMs < line.endMs + maxDelta) break
completed += scoreKaraokeLine(
line.lineIndex, line.points, sung, state.opts.score)
nextLinePos++
}
if (completed.isEmpty() &&!flushAll) {
return ScoringPipelineStep(state, completed)
}
val nextLine = state.referenceLines.getOrNull(nextLinePos)
val keepFrom = if (flushAll || nextLine == null) Long.MAX_VALUE
else nextLine.startMs - maxDelta
return ScoringPipelineStep(
state.copy(
sungPoints = state.sungPoints.filter { it.timeMs >= keepFrom},
nextLinePos = nextLinePos,
completedLines = state.completedLines + completed,
finished = flushAll,
),
completed,
)
}

/** 喂一个演唱音高点（歌曲进度口径），延迟校准后结算已结束行。 */
fun pushSungPitchPoint(
state: ScoringPipelineState,
point: PitchPoint,
): ScoringPipelineStep {
if (state.finished) return ScoringPipelineStep(state, emptyList())
val corrected = point.copy(
timeMs = point.timeMs - state.opts.latencyOffsetMs)
return settleLines(
state.copy(sungPoints = state.sungPoints + corrected),
corrected.timeMs,
flushAll = false,
)
}

fun pushSungPitchPoints(
state: ScoringPipelineState,
points: List<PitchPoint>,
): ScoringPipelineStep {
var current = state
val completed = mutableListOf<LineScore>()
for (point in points) {
val step = pushSungPitchPoint(current, point)
current = step.state
completed += step.completed
}
return ScoringPipelineStep(current, completed)
}

data class FinishScoringResult(
val state: ScoringPipelineState,
val completed: List<LineScore>,
val score: KaraokeScore,
)

/** 唱完/切歌收尾：结算全部剩余行并汇总总分。 */
fun finishScoringPipeline(
state: ScoringPipelineState,
): FinishScoringResult {
val step = if (state.finished) ScoringPipelineStep(state, emptyList())
else settleLines(state, Long.MAX_VALUE, flushAll = true)
return FinishScoringResult(
step.state, step.completed, scoreKaraoke(step.state.completedLines))
}

/** 已结算部分的阶段总分（演唱中实时显示）。 */
fun interimScoringTotal(state: ScoringPipelineState): KaraokeScore =
scoreKaraoke(state.completedLines)

/** 双轨音量（原唱全开/跟唱人声垫底/伴唱人声静音），protocol 镜像。 */
fun dualTrackVolumes(
mode: VocalMode,
mixVocalVolume: Float = 0.35f,
): Pair<Float, Float> = when (mode) {
VocalMode.ORIGINAL -> 1f to 1f
VocalMode.MIX -> 1f to mixVocalVolume.coerceIn(0f, 1f)
VocalMode.ACCOMPANIMENT -> 1f to 0f
}

// ---- 标准音高参考行生成 + 双行对齐（protocol karaoke.ts 镜像） ----

/** 逐字歌词行（与 protocol LyricLine 同构，karaoke 包内自持避免依赖 ui）。 */
data class KaraokeLyricWord(val text: String, val startMs: Long, val endMs: Long)

data class KaraokeLyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<KaraokeLyricWord> = emptyList(),
    val translation: String? = null,
)

/** 参考音高轨采样（hz/midi 二选一，hz 优先；voiced 缺省按有无音高判定）。 */
data class ReferencePitchSample(
    val timeMs: Long,
    val hz: Double? = null,
    val midi: Double? = null,
    val voiced: Boolean? = null,
    val confidence: Double? = null,
)

data class BuildReferenceLinesOptions(
    val sampleIntervalMs: Long = 100,
    val maxSampleDeltaMs: Long = 120,
    val minConfidence: Double = 0.5,
    val gapFillMs: Long = 300,
)

data class ReferenceLinesSummary(
    val lineCount: Int,
    val linesWithPitch: Int,
    val voicedPoints: Int,
    val totalPoints: Int,
    val coverage: Double,
)

private data class NormalizedReferenceSample(
    val timeMs: Long,
    val hz: Double,
    val confidence: Double,
)

private fun midiToHz(midi: Double): Double =
    440.0 * 2.0.pow((midi - 69.0) / 12.0)

private fun hzToMidiValue(hz: Double): Double =
    69.0 + 12.0 * (kotlin.math.ln(hz / 440.0) / kotlin.math.ln(2.0))

/**
 * 逐字歌词 + 参考音高轨生成标准参考行（protocol
 * buildKaraokeReferenceLines 镜像）：词窗内采样、词间停顿无点、
 * 最近采样超窗清音、短缺口 midi 插值、lineIndex 保原下标。
 */
fun buildKaraokeReferenceLines(
    lyrics: List<KaraokeLyricLine>,
    track: List<ReferencePitchSample>,
    opts: BuildReferenceLinesOptions = BuildReferenceLinesOptions(),
): List<KaraokeReferenceLine> {
    val interval = opts.sampleIntervalMs.coerceIn(20, 1000)
    val maxDelta = max(0L, opts.maxSampleDeltaMs)
    val minConfidence = opts.minConfidence.coerceIn(0.0, 1.0)
    val gapFill = max(0L, opts.gapFillMs)
    val byTime = mutableMapOf<Long, NormalizedReferenceSample>()
    for (sample in track) {
        if (sample.timeMs < 0 || sample.voiced == false) continue
        val hz = sample.hz?.takeIf { it > 0 && it.isFinite() }
            ?: sample.midi?.takeIf { it.isFinite() }?.let { midiToHz(it) }
            ?: continue
        val confidence = sample.confidence ?: 1.0
        if (!confidence.isFinite() || confidence < minConfidence) continue
        val existing = byTime[sample.timeMs]
        if (existing == null || confidence > existing.confidence) {
            byTime[sample.timeMs] =
                NormalizedReferenceSample(sample.timeMs, hz, confidence)
        }
    }
    val normalized = byTime.values.sortedBy { it.timeMs }

    fun referenceAt(timeMs: Long): PitchPoint {
        var lo = 0
        var hi = normalized.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (normalized[mid].timeMs < timeMs) lo = mid + 1 else hi = mid
        }
        val next = normalized.getOrNull(lo)
        val prev = normalized.getOrNull(lo - 1)
        val nearest = listOfNotNull(prev, next)
            .minByOrNull { abs(it.timeMs - timeMs) }
        if (nearest != null && abs(nearest.timeMs - timeMs) <= maxDelta) {
            return PitchPoint(
                timeMs = timeMs, hz = nearest.hz,
                confidence = nearest.confidence, voiced = true,
            )
        }
        if (gapFill > 0 && prev != null && next != null &&
            next.timeMs - prev.timeMs <= gapFill &&
            timeMs > prev.timeMs && timeMs < next.timeMs
        ) {
            val ratio = (timeMs - prev.timeMs).toDouble() /
                (next.timeMs - prev.timeMs)
            val midi = hzToMidiValue(prev.hz) +
                (hzToMidiValue(next.hz) - hzToMidiValue(prev.hz)) * ratio
            return PitchPoint(
                timeMs = timeMs, hz = midiToHz(midi),
                confidence = min(prev.confidence, next.confidence) / 2,
                voiced = true,
            )
        }
        return PitchPoint(timeMs = timeMs, voiced = false)
    }

    return lyrics.withIndex()
        .filter { (_, line) ->
            line.endMs > line.startMs &&
                (line.text.isNotBlank() || line.words.isNotEmpty())
        }
        .sortedWith(compareBy({ it.value.startMs }, { it.index }))
        .map { (index, line) ->
            val times = sortedSetOf<Long>()
            val words = line.words.filter { it.endMs > it.startMs }
            if (words.isNotEmpty()) {
                for (word in words) {
                    var t = word.startMs
                    while (t < word.endMs) {
                        times += t
                        t += interval
                    }
                    if (times.none { it >= word.startMs && it < word.endMs }) {
                        times += word.startMs
                    }
                }
            } else {
                var t = line.startMs
                while (t < line.endMs) {
                    times += t
                    t += interval
                }
                if (times.isEmpty()) times += line.startMs
            }
            KaraokeReferenceLine(
                lineIndex = index,
                startMs = line.startMs,
                endMs = line.endMs,
                points = times.map { referenceAt(it) },
                text = line.text,
                translation = line.translation,
            )
        }
}

fun summarizeReferenceLines(
    lines: List<KaraokeReferenceLine>,
): ReferenceLinesSummary {
    var linesWithPitch = 0
    var voicedPoints = 0
    var totalPoints = 0
    for (line in lines) {
        val voiced = line.points.count { it.voiced && it.hz != null }
        if (voiced > 0) linesWithPitch++
        voicedPoints += voiced
        totalPoints += line.points.size
    }
    return ReferenceLinesSummary(
        lineCount = lines.size,
        linesWithPitch = linesWithPitch,
        voicedPoints = voicedPoints,
        totalPoints = totalPoints,
        coverage = if (totalPoints == 0) 0.0
        else voicedPoints.toDouble() / totalPoints,
    )
}

data class KaraokeDualLyric(
    val currentIndex: Int,
    val current: KaraokeLyricLine?,
    val next: KaraokeLyricLine?,
    val progress: Float,
    val currentWordIndex: Int,
    val wordProgress: Float,
)

/** 双行歌词对齐（protocol karaokeDualLyricAt 镜像）。 */
fun karaokeDualLyricAt(
    lyrics: List<KaraokeLyricLine>,
    positionMs: Long,
): KaraokeDualLyric {
    val sorted = lyrics.withIndex()
        .filter { it.value.endMs > it.value.startMs }
        .sortedWith(compareBy({ it.value.startMs }, { it.index }))
    if (sorted.isEmpty() || positionMs < sorted.first().value.startMs) {
        return KaraokeDualLyric(
            currentIndex = -1, current = null,
            next = sorted.firstOrNull()?.value,
            progress = 0f, currentWordIndex = -1, wordProgress = 0f,
        )
    }
    var pos = 0
    for (i in sorted.indices) {
        if (sorted[i].value.startMs <= positionMs) pos = i else break
    }
    val current = sorted[pos]
    val span = current.value.endMs - current.value.startMs
    val progress = if (span > 0) {
        ((positionMs - current.value.startMs).toFloat() / span)
            .coerceIn(0f, 1f)
    } else 1f
    var wordIndex = -1
    var wordProgress = 0f
    for ((i, word) in current.value.words.withIndex()) {
        if (positionMs >= word.startMs && positionMs < word.endMs) {
            wordIndex = i
            val wordSpan = word.endMs - word.startMs
            wordProgress = if (wordSpan > 0) {
                (positionMs - word.startMs).toFloat() / wordSpan
            } else 1f
            break
        }
    }
    return KaraokeDualLyric(
        currentIndex = current.index,
        current = current.value,
        next = sorted.getOrNull(pos + 1)?.value,
        progress = progress,
        currentWordIndex = wordIndex,
        wordProgress = wordProgress,
    )
}
