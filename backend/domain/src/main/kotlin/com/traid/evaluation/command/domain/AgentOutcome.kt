package com.traid.evaluation.command.domain

import com.traid.common.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** 채점하는 에이전트 (ADR-0021 9절). agent 컨텍스트의 enum을 가져오지 않고 evaluation이 따로 둔다. 표에는 [name]이 남는다. */
enum class ScoredAgent { DISCLOSURE, MARKET_MOOD, TRADE_OPINION }

/**
 * 채점 변형. 분위기는 합친 상태, 숫자만, LLM만을 따로 잰다. 협의의 초안은 [DRAFT]로 따로 재고 최종은 [MAIN]이다(ADR-0022 4절).
 * 나머지는 [MAIN]. 표에는 [wire]가 남는다.
 */
enum class ScoredVariant(
    val wire: String,
) {
    MAIN("main"),
    COMBINED("combined"),
    NUMERIC("numeric"),
    LLM("llm"),
    DRAFT("draft"),
}

/** 분위기의 상태. evaluation이 따로 둔다. 표의 label에는 [wire]가 남는다. */
enum class ScoredMood(
    val wire: String,
) {
    RISK_ON("risk_on"),
    NEUTRAL("neutral"),
    RISK_OFF("risk_off"),
    UNKNOWN("unknown"),
}

/**
 * 에이전트 메시지 하나의 (변형, 지평) 채점 결과. 한 번만 넣고 고치지 않는다. 해당 일봉이 생길 때까지 넣지 않는다.
 * 집계가 agent를 다시 부르지 않도록 모델·프롬프트 버전·시장·종목·라벨·확률·보류·늦음을 같이 담는다. 수익률은 소수 비율이다.
 */
data class AgentOutcome(
    val messageId: UUID,
    val variant: ScoredVariant,
    val horizonDays: Int,
    val agent: ScoredAgent,
    val modelId: String,
    val promptVersion: String,
    val market: Market,
    /** 시장 전체(분위기)는 빈 문자열. */
    val symbol: String,
    val label: String,
    val probability: BigDecimal,
    val withheld: Boolean,
    val late: Boolean,
    val referenceDay: LocalDate,
    val referencePrice: BigDecimal,
    val endDay: LocalDate,
    val returnValue: BigDecimal?,
    val benchmarkReturn: BigDecimal?,
    val excess: BigDecimal?,
    /** 적중. unknown 분위기는 채점하지 않으므로 null이다. */
    val hit: Boolean?,
    val actionable: Boolean,
    val evaluatedAt: Instant,
) {
    init {
        require(horizonDays > 0) { "horizon" }
    }

    val key: Triple<UUID, ScoredVariant, Int> get() = Triple(messageId, variant, horizonDays)
}

/**
 * 분위기 적중 (ADR-0021 9절): 위험 선호는 지수 수익 > 0, 위험 회피는 < 0, 중립은 ±0.5% 안. unknown은 채점하지 않는다(null).
 * 중립 구간이 기사 판정(±1%)보다 좁은 것은 지수 하루 움직임에 ±1%를 쓰면 대부분의 날이 중립 적중이 되기 때문이다.
 */
object MoodHitRule {
    private val NEUTRAL_BAND = BigDecimal("0.005")

    fun hit(
        mood: ScoredMood,
        indexReturn: BigDecimal,
    ): Boolean? =
        when (mood) {
            ScoredMood.RISK_ON -> indexReturn.signum() > 0
            ScoredMood.RISK_OFF -> indexReturn.signum() < 0
            ScoredMood.NEUTRAL -> indexReturn.abs() <= NEUTRAL_BAND
            ScoredMood.UNKNOWN -> null
        }
}

interface AgentOutcomeRepository {
    /** 넣었으면 true. 이미 같은 (메시지, 변형, 지평)이 있으면 false이고 기존 줄은 그대로다. */
    fun insert(outcome: AgentOutcome): Boolean

    /** 이 메시지들의 이미 채점한 (메시지, 변형, 지평). */
    fun scoredKeys(messageIds: Collection<UUID>): Set<Triple<UUID, ScoredVariant, Int>>
}

/**
 * 판정 경로와 의견 경로의 비교 표본 규칙 (ADR-0021 9절). 비교 화면과 채점이 같은 정의를 쓰도록 한 곳에 둔다.
 * 확률 기준은 실거래 통과 기준 2a·2b(ADR-0016)와 같은 0.8이고, 비교 기간은 첫 의견 프롬프트 버전을 처음 저장한 날부터다.
 */
object PathComparisonPolicy {
    val MIN_PROBABILITY: BigDecimal = BigDecimal("0.8")
    const val FIRST_OPINION_PROMPT_VERSION = "opinion-v1"

    /** 비교 표본에 넣는가: 판단 보류·늦음이 아니고, 확률이 기준 이상이고, 채점됐다. */
    fun inSample(
        withheld: Boolean,
        late: Boolean,
        probability: BigDecimal,
        scored: Boolean,
    ): Boolean = !withheld && !late && probability >= MIN_PROBABILITY && scored
}
