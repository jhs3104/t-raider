package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.trading.command.domain.vo.MoodDecision
import com.traid.trading.command.domain.vo.MoodGate
import com.traid.trading.command.domain.vo.MoodInput
import com.traid.trading.command.domain.vo.MoodState
import com.traid.trading.command.domain.vo.Rejection
import java.math.BigDecimal
import java.time.Instant

/**
 * 분위기 관문 (ADR-0021 10절). 순수 함수다. 관문이 켜져 있고 진입 경로가 `paths`에 있으면, 그 종목 시장의 오늘 분위기로:
 * 위험 선호는 1배, 중립은 `neutralFactor`배, 위험 회피는 신규 매수 없음(`mood_risk_off`),
 * unknown·오늘 것 없음·읽기 실패·프롬프트 버전이 다름은 신규 매수 없음(`mood_unavailable`). 늘리지는 않는다.
 * 신선도: 지금 그 시장의 매매일과 `session_date`가 같고 저장 시각이 지금 이전인 분위기만 쓴다.
 */
object MoodGatePolicyService {
    fun decide(
        gate: MoodGate,
        pathId: String,
        market: Market,
        moods: List<MoodInput>,
        now: Instant,
    ): MoodDecision {
        if (!gate.enabled || pathId !in gate.paths) return MoodDecision(false, BigDecimal.ONE, null, null)
        val today = MarketSessions.tradingDateOf(market, now)
        val mood =
            moods
                .filter {
                    it.market == market &&
                        it.sessionDate == today &&
                        !it.decidedAt.isAfter(now) &&
                        it.promptVersion == gate.promptVersion
                }.maxWithOrNull(compareBy<MoodInput> { it.decidedAt }.thenBy { it.id })
                ?: return MoodDecision(true, BigDecimal.ZERO, Rejection.MOOD_UNAVAILABLE, null)
        return when (mood.state) {
            MoodState.RISK_ON -> MoodDecision(true, BigDecimal.ONE, null, mood)
            MoodState.NEUTRAL -> MoodDecision(true, gate.neutralFactor.min(BigDecimal.ONE), null, mood)
            MoodState.RISK_OFF -> MoodDecision(true, BigDecimal.ZERO, Rejection.MOOD_RISK_OFF, mood)
            MoodState.UNKNOWN -> MoodDecision(true, BigDecimal.ZERO, Rejection.MOOD_UNAVAILABLE, mood)
        }
    }
}
