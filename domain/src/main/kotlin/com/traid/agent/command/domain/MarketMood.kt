package com.traid.agent.command.domain

import com.traid.common.Market
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** 시장 분위기 (용어집). [UNKNOWN]은 지표가 모자라 숫자 점수를 만들 수 없을 때다. */
enum class MoodState(
    val wire: String,
) {
    RISK_ON("risk_on"),
    NEUTRAL("neutral"),
    RISK_OFF("risk_off"),
    UNKNOWN("unknown"),
    ;

    companion object {
        fun fromWire(s: String?): MoodState? = entries.firstOrNull { it.wire == s }
    }
}

/** 지표 이력 한 점(시장 컨텍스트의 조회에서 옮긴 값). [changeRate]는 소수 비율이다. */
data class IndicatorPoint(
    val indicatorId: String,
    val observedAt: Instant,
    val value: BigDecimal,
    val changeRate: BigDecimal?,
)

/** 분위기 점수의 입력: 지표 점과, 그 점이 쓸 수 있는지 판단할 시각들(거래일 판단은 응용이 해서 넘긴다). */
data class MoodReadings(
    val nasdaq: IndicatorPoint?,
    /** 마지막으로 끝난 미국 정규장의 마감 시각. */
    val lastUsCloseAt: Instant,
    val nightFutures: IndicatorPoint? = null,
    /** 직전 국내 거래일 18:00(서울)부터 당일 07:00까지. 국내 분위기만. */
    val nightWindow: Pair<Instant, Instant>? = null,
    val vix: IndicatorPoint?,
    val usdKrwNow: IndicatorPoint? = null,
    val usdKrwDayAgo: IndicatorPoint? = null,
)

/** 성분 하나의 기록(payload의 `components`). */
data class MoodComponent(
    val name: String,
    val indicatorId: String,
    val value: Double?,
    val normalized: Double?,
    val weight: Double,
    val observedAt: Instant?,
    val used: Boolean,
    /** 쓰지 않은 이유(표시용, 코드가 정한 짧은 말). */
    val note: String?,
    /** 이 성분이 기댄 지표 관측(입력 링크). */
    val observations: List<IndicatorPoint>,
) {
    fun payload(): Map<String, Any?> =
        mapOf(
            "name" to name,
            "indicatorId" to indicatorId,
            "value" to value,
            "normalized" to normalized,
            "weight" to weight,
            "observedAt" to observedAt,
            "used" to used,
            "note" to note,
        )
}

/** 숫자 점수 S의 결과. [score]는 쓸 수 있는 가중치 합 [availableWeight]가 0.6 미만이면 null이다. */
data class NumericMood(
    val score: Double?,
    val availableWeight: Double,
    val components: List<MoodComponent>,
)

/** LLM 부분(`mood-v1`)의 검증된 출력. [reasons]는 표시용이다. */
data class MoodLlmReading(
    val direction: MoodState,
    val probability: BigDecimal,
    val drivers: List<String>,
    val reasons: List<String>,
) {
    init {
        require(direction != MoodState.UNKNOWN) { "llm direction" }
    }

    fun payload(): Map<String, Any?> =
        mapOf("direction" to direction.wire, "probability" to probability, "drivers" to drivers, "reasons" to reasons)

    companion object {
        fun from(valid: Validation.Valid): MoodLlmReading {
            val v = valid.values
            return MoodLlmReading(
                MoodState.fromWire(v["direction"] as String)!!,
                v["probability"] as BigDecimal,
                (v["drivers"] as List<*>).map { it as String },
                (v["reasons"] as List<*>).map { it as String },
            )
        }
    }
}

/**
 * 분위기 점수 `mood-score-v1` (ADR-0021 7절). 규칙이 계산하는 숫자이며 AI 판단이 아니다. 순수 함수다.
 * 성분마다 [-1, 1]로 자른 값 c와 가중치 w로 S = Σ(w x c) / W. W(쓸 수 있는 성분의 가중치 합) < 0.6이면 S를 만들 수 없다.
 */
object MoodScore {
    const val RULE_VERSION = "mood-score-v1"
    const val NASDAQ = "NASDAQ_COMPOSITE"
    const val NIGHT_FUTURES = "KOSPI200_NIGHT_FUTURES"
    const val VIX = "global:VIX"
    const val USD_KRW = "global:USD_KRW"
    const val MIN_WEIGHT = 0.6
    const val THRESHOLD = 0.25
    const val NUMERIC_WEIGHT = 0.7
    const val LLM_WEIGHT = 0.3

    /** 야간선물 change_rate의 단위를 확인하기 전의 안전장치: 절댓값이 이보다 크면 단위가 다르다고 보고 쓰지 않는다. */
    const val NIGHT_UNIT_GUARD = 0.3
    val NASDAQ_BEFORE_CLOSE: Duration = Duration.ofMinutes(30)
    val VIX_MAX_AGE: Duration = Duration.ofDays(4)
    val FX_TOLERANCE: Duration = Duration.ofHours(2)

    private val WEIGHTS: Map<Market, Map<String, Double>> =
        mapOf(
            Market.KR to mapOf(NASDAQ to 0.35, NIGHT_FUTURES to 0.35, VIX to 0.15, USD_KRW to 0.15),
            Market.US to mapOf(NASDAQ to 0.50, VIX to 0.50),
        )

    fun clip(x: Double): Double = max(-1.0, min(1.0, x))

    fun numeric(
        market: Market,
        at: Instant,
        r: MoodReadings,
    ): NumericMood {
        val w = WEIGHTS.getValue(market)
        val components = mutableListOf<MoodComponent>()

        // 나스닥: 마지막으로 끝난 미국 정규장의 등락률, 그 정규장 마감 30분 전 이후 관측된 값.
        components +=
            component("nasdaq", NASDAQ, w.getValue(NASDAQ), r.nasdaq, at) { p ->
                val rate = p.changeRate?.toDouble() ?: return@component Skip("no change rate")
                if (p.observedAt.isBefore(r.lastUsCloseAt.minus(NASDAQ_BEFORE_CLOSE))) return@component Skip("not from the last session")
                Use(rate, clip(rate / 0.02))
            }
        if (market == Market.KR) {
            // 야간선물: 직전 국내 거래일 18:00 ~ 당일 07:00(서울)에 관측된 마지막 등락률.
            components +=
                component("nightFutures", NIGHT_FUTURES, w.getValue(NIGHT_FUTURES), r.nightFutures, at) { p ->
                    val window = r.nightWindow ?: return@component Skip("no night session")
                    if (p.observedAt.isBefore(window.first) || p.observedAt.isAfter(window.second)) {
                        return@component Skip("outside the night session")
                    }
                    val rate = p.changeRate?.toDouble() ?: return@component Skip("no change rate")
                    if (abs(rate) > NIGHT_UNIT_GUARD) return@component Skip("unit check failed")
                    Use(rate, clip(rate / 0.015))
                }
        }
        // VIX: 가장 최근 값(수준), 만드는 시각에서 4일 안.
        components +=
            component("vix", VIX, w.getValue(VIX), r.vix, at) { p ->
                if (Duration.between(p.observedAt, at) > VIX_MAX_AGE) return@component Skip("older than 4 days")
                val v = p.value.toDouble()
                Use(v, clip((20.0 - v) / 10.0))
            }
        if (market == Market.KR) {
            // 원/달러: 24시간 변화율. 두 점이 각각 t와 t - 24h에서 2시간 안. 오르면(원화 약세) 국내에 나쁜 쪽.
            val now = r.usdKrwNow
            val ago = r.usdKrwDayAgo
            val weight = w.getValue(USD_KRW)
            components +=
                when {
                    now == null || ago == null ->
                        MoodComponent("usdKrw", USD_KRW, null, null, weight, now?.observedAt, false, "missing", listOfNotNull(now, ago))
                    Duration.between(now.observedAt, at).abs() > FX_TOLERANCE ||
                        Duration.between(ago.observedAt, at.minus(Duration.ofHours(24))).abs() > FX_TOLERANCE ||
                        ago.value.signum() <= 0 ->
                        MoodComponent(
                            "usdKrw",
                            USD_KRW,
                            null,
                            null,
                            weight,
                            now.observedAt,
                            false,
                            "points too far apart",
                            listOf(now, ago),
                        )
                    else -> {
                        val rate = now.value.toDouble() / ago.value.toDouble() - 1.0
                        MoodComponent(
                            "usdKrw",
                            USD_KRW,
                            rate,
                            round6(clip(-rate / 0.01)),
                            weight,
                            now.observedAt,
                            true,
                            null,
                            listOf(now, ago),
                        )
                    }
                }
        }
        val used = components.filter { it.used }
        val available = used.sumOf { it.weight }
        val score = if (available + 1e-9 < MIN_WEIGHT) null else used.sumOf { it.weight * it.normalized!! } / available
        return NumericMood(score?.let(::round6), round6(available), components)
    }

    /** 문턱 0.25로 상태를 정한다. */
    fun stateOf(x: Double): MoodState =
        when {
            x >= THRESHOLD -> MoodState.RISK_ON
            x <= -THRESHOLD -> MoodState.RISK_OFF
            else -> MoodState.NEUTRAL
        }

    /** LLM 부분 L = d x p. 확률이 기준값보다 낮거나 없으면 0. */
    fun llmScore(
        llm: MoodLlmReading?,
        threshold: BigDecimal,
    ): Double {
        if (llm == null || llm.probability < threshold) return 0.0
        val d =
            when (llm.direction) {
                MoodState.RISK_ON -> 1.0
                MoodState.RISK_OFF -> -1.0
                else -> 0.0
            }
        return d * llm.probability.toDouble()
    }

    /**
     * 합치기 (고정). C = 0.7 x S + 0.3 x L, LLM이 없으면 C = 0.7 x S(가중치를 다시 나누지 않는다).
     * 확률(보정되지 않은 강도): 위험 선호·회피는 min(1, 0.5 + |C|), 중립은 1 - 2|C|. S를 만들 수 없으면 unknown, 확률 0.
     */
    fun combine(
        numeric: NumericMood,
        llm: MoodLlmReading?,
        threshold: BigDecimal,
    ): MoodResult {
        val l = llmScore(llm, threshold)
        val llmState = llm?.let { stateOf(l) }
        val s = numeric.score ?: return MoodResult(MoodState.UNKNOWN, BigDecimal.ZERO, null, MoodState.UNKNOWN, llmState, null, l)
        val c = round6(NUMERIC_WEIGHT * s + LLM_WEIGHT * l)
        val state = stateOf(c)
        val p = if (state == MoodState.NEUTRAL) 1.0 - 2.0 * abs(c) else min(1.0, 0.5 + abs(c))
        return MoodResult(state, BigDecimal(max(0.0, p)).setScale(8, RoundingMode.HALF_UP), s, stateOf(s), llmState, c, l)
    }

    private fun round6(x: Double) = BigDecimal(x).setScale(6, RoundingMode.HALF_UP).toDouble()

    private sealed interface Read

    private data class Use(
        val value: Double,
        val normalized: Double,
    ) : Read

    private data class Skip(
        val why: String,
    ) : Read

    private fun component(
        name: String,
        id: String,
        weight: Double,
        point: IndicatorPoint?,
        at: Instant,
        read: (IndicatorPoint) -> Read,
    ): MoodComponent {
        if (point == null) return MoodComponent(name, id, null, null, weight, null, false, "missing", emptyList())
        if (point.observedAt.isAfter(
                at,
            )
        ) {
            return MoodComponent(name, id, null, null, weight, point.observedAt, false, "from the future", listOf(point))
        }
        return when (val r = read(point)) {
            is Use -> MoodComponent(name, id, r.value, round6(r.normalized), weight, point.observedAt, true, null, listOf(point))
            is Skip -> MoodComponent(name, id, null, null, weight, point.observedAt, false, r.why, listOf(point))
        }
    }
}

/** 분위기 계산 결과. [numericState]는 S에, [llmState]는 L에 같은 문턱을 건 상태다(LLM이 없으면 null). */
data class MoodResult(
    val state: MoodState,
    val probability: BigDecimal,
    val numericScore: Double?,
    val numericState: MoodState,
    val llmState: MoodState?,
    val combinedScore: Double?,
    val llmScore: Double,
)

/** 시장 분위기 메시지를 만든다 (ADR-0021 7절). */
object MarketMood {
    const val PROMPT_VERSION = "mood-v1"

    fun message(
        id: UUID,
        market: Market,
        sessionDate: LocalDate,
        modelId: String,
        numeric: NumericMood,
        llm: MoodLlmReading?,
        threshold: BigDecimal,
        /** 그 매매일의 정규장 시작. 이 뒤에 만든 분위기는 늦음이다. */
        regularOpen: Instant,
        triggerKind: TriggerKind,
        news: List<Pair<UUID, UUID>>,
        inputSnapshot: Map<String, Any?>,
        latencyMs: Int?,
        createdAt: Instant,
    ): AgentMessage {
        val r = MoodScore.combine(numeric, llm, threshold)
        val payload =
            mapOf(
                "state" to r.state.wire,
                "probability" to r.probability,
                "numericScore" to r.numericScore,
                "numericState" to r.numericState.wire,
                // 확률이 기준값보다 낮은 LLM 출력은 보류로 적고 L = 0으로 셈한다.
                "llm" to llm?.let { it.payload() + ("withheld" to AgentMessage.withheld(it.probability, threshold)) },
                "llmState" to r.llmState?.wire,
                "llmScore" to r.llmScore,
                "combinedScore" to r.combinedScore,
                "components" to numeric.components.map { it.payload() },
                "availableWeight" to numeric.availableWeight,
            )
        val links =
            numeric.components
                .flatMap { it.observations }
                .map { AgentMessageInput.indicator(it.indicatorId, it.observedAt) } +
                news.flatMap { (cluster, article) ->
                    listOf(AgentMessageInput.of(InputKind.CLUSTER, cluster), AgentMessageInput.of(InputKind.ARTICLE, article))
                }
        return AgentMessage(
            id = id,
            agent = AgentKind.MARKET_MOOD,
            modelId = modelId,
            promptVersion = PROMPT_VERSION,
            ruleVersion = MoodScore.RULE_VERSION,
            market = market,
            symbol = null,
            sessionDate = sessionDate,
            subjectArticleId = null,
            triggerClusterId = null,
            label = r.state.wire,
            probability = r.probability,
            threshold = threshold,
            withheld = r.state == MoodState.UNKNOWN || AgentMessage.withheld(r.probability, threshold),
            late = createdAt.isAfter(regularOpen),
            payload = payload,
            inputSnapshot = inputSnapshot,
            triggerKind = triggerKind,
            latencyMs = latencyMs,
            createdAt = createdAt,
            // 지표도 뉴스도 없으면 링크가 없다. 그때는 무엇을 보고 unknown이 됐는지(아무것도 없음)를 시장 자체로 남긴다.
            inputs = links.distinct().ifEmpty { listOf(AgentMessageInput(InputKind.INDICATOR, "none@$createdAt")) },
        )
    }
}
