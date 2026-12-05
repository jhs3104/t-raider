package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 뉴스 관문을 막은 판정이나 의견. 판정의 프롬프트 버전은 계약 뷰 trading_judgment_v에 없어서 null이다. */
data class NewsGateEvidence(
    val id: String,
    val modelId: String,
    val promptVersion: String?,
    val probability: BigDecimal,
    val decidedAt: Instant,
)

/**
 * 뉴스 관문이 한 종목에 내린 결정.
 * [judgmentIds]·[opinionIds]는 관문이 본(거르는 조건을 지난) 판정·의견이고, 통과한 진입 주문의 입력 스냅샷에 남는다(설계 6절).
 */
data class NewsGateDecision(
    val reason: String?,
    val evidence: NewsGateEvidence?,
    val judgmentIds: List<String>,
    val opinionIds: List<String>,
) {
    init {
        require(evidence == null || reason != null) { "a passing news gate decision has no evidence" }
    }

    val blocked: Boolean get() = reason != null

    companion object {
        fun unknown(): NewsGateDecision = NewsGateDecision(Rejection.NEWS_GATE_UNKNOWN, null, emptyList(), emptyList())
    }
}

/**
 * 뉴스 관문에 막힌 진입 후보(ADR-0035 3단계). [intent]는 막지 않았다면 냈을 진입 주문이고 계획(손절·목표)을 담는다.
 * [barDate]는 차트 신호의 완결 일봉 날짜이고, 일봉 신호가 없는 경로는 그 시장의 마지막 완결 일봉 날짜다.
 */
data class NewsGateBlock(
    val at: Instant,
    val intent: OrderIntent,
    val barDate: LocalDate,
    val reason: String,
    val evidence: NewsGateEvidence,
    val rulesVersion: String,
) {
    init {
        require(reason == Rejection.NEWS_NEGATIVE || reason == Rejection.OPINION_SELL) { "news gate block reason" }
        require(intent.kind == OrderKind.ENTRY) { "only entries are blocked by the news gate" }
    }
}

/** 저장된 뉴스 관문 차단의 열쇠. 시장·종목·완결일마다 하나다. */
data class NewsGateBlockedCandidate(
    val market: Market,
    val symbol: Symbol,
    val barDate: LocalDate,
    val reason: String,
)
