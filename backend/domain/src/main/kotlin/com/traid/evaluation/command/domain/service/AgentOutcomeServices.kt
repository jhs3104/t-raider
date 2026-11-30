package com.traid.evaluation.command.domain.service

import com.traid.evaluation.command.domain.vo.ScoredMood
import java.math.BigDecimal

/**
 * 분위기 적중 (ADR-0021 9절): 위험 선호는 지수 수익 > 0, 위험 회피는 < 0, 중립은 ±0.5% 안. unknown은 채점하지 않는다(null).
 * 중립 구간이 기사 판정(±1%)보다 좁은 것은 지수 하루 움직임에 ±1%를 쓰면 대부분의 날이 중립 적중이 되기 때문이다.
 */
object MoodHitRuleService {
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

/**
 * 판정 경로와 의견 경로의 비교 표본 규칙 (ADR-0021 9절). 비교 화면과 채점이 같은 정의를 쓰도록 한 곳에 둔다.
 * 확률 기준은 실거래 통과 기준 2a·2b(ADR-0016)와 같은 0.8이고, 비교 기간은 첫 의견 프롬프트 버전을 처음 저장한 날부터다.
 */
object PathComparisonPolicyService {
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
