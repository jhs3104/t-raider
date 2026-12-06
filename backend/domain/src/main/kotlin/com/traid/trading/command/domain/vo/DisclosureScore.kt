package com.traid.trading.command.domain.vo

import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.LocalDate

/** 채점할 국내 공시 한 건(ADR-0034 2절). DART는 접수 시각을 주지 않아 접수일([receivedOn])만 있다. AI 판단이 아니고 주문도 아니다. */
data class DisclosureSignal(
    val rceptNo: String,
    val kind: DisclosureSignalKind,
    val symbol: Symbol,
    val receivedOn: LocalDate,
)

enum class DisclosureExit { STOP_LOSS, MAX_HOLDING }

sealed interface DisclosureOutcome {
    /** 수익률은 퍼센트다. [netReturnPct]는 왕복 비용을 뺀 값이다. [heldTradingDays]는 진입일을 1로 센다(ADR-0034 변경 2026-12-06). */
    data class Closed(
        val entryDate: LocalDate,
        val entryPrice: BigDecimal,
        val stopPrice: BigDecimal,
        val exitDate: LocalDate,
        val exitPoint: PricePoint,
        val exitPrice: BigDecimal,
        val exit: DisclosureExit,
        val heldTradingDays: Int,
        val grossReturnPct: BigDecimal,
        val netReturnPct: BigDecimal,
    ) : DisclosureOutcome

    /** 같은 종류·같은 종목의 앞 채점용 거래가 청산되는 날(그날 포함)까지 접수된 공시다. 채점하지 않고 센다. */
    data object Overlapping : DisclosureOutcome

    /** 일봉이 끝날 때까지 청산되지 않았거나 접수일 뒤 시장의 거래일이 아직 없다. 채점하지 않는다. */
    data object Unfinished : DisclosureOutcome

    /** 시장의 다음 거래일에 그 종목 봉이 없다(거래 정지 등). 사지 않았으므로 다음 공시를 막지 않는다. 채점하지 않고 센다. */
    data object EntryMissing : DisclosureOutcome
}

/** [excessOverMembersPct] = 비용을 뺀 수익률 - [membersReturnPct](같은 기간 국내 구성 종목을 똑같이 나눠 든 수익률). */
data class ScoredDisclosure(
    val signal: DisclosureSignal,
    val outcome: DisclosureOutcome.Closed,
    val membersReturnPct: BigDecimal,
) {
    val excessOverMembersPct: BigDecimal get() = outcome.netReturnPct.subtract(membersReturnPct)
}
