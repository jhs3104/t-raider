package com.traid.trading.command.domain.vo

import com.traid.common.Market
import com.traid.common.Symbol
import java.math.BigDecimal
import java.time.LocalDate

/** 신호 채점(ADR-0033)이 따라가는 차트 신호의 종류. 순서는 같은 날 겹칠 때 먼저 사는 순서다(설계 3.2). */
enum class ChartSignalKind { BREAKOUT, PULLBACK, REBOUND }

/** 가격만으로 낸 신호다(AI 판단이 아니다). */
sealed interface ChartSignal {
    val kind: ChartSignalKind
    val hitId: String
    val symbol: Symbol
    val market: Market
    val barDate: LocalDate
    val atr: Double

    data class Breakout(
        val hit: BreakoutHit,
    ) : ChartSignal {
        override val kind: ChartSignalKind get() = ChartSignalKind.BREAKOUT
        override val hitId: String get() = hit.id
        override val symbol: Symbol get() = hit.symbol
        override val market: Market get() = hit.market
        override val barDate: LocalDate get() = hit.barDate
        override val atr: Double get() = hit.atr
    }

    data class Pullback(
        val hit: PullbackHit,
    ) : ChartSignal {
        override val kind: ChartSignalKind get() = ChartSignalKind.PULLBACK
        override val hitId: String get() = hit.id
        override val symbol: Symbol get() = hit.symbol
        override val market: Market get() = hit.market
        override val barDate: LocalDate get() = hit.barDate
        override val atr: Double get() = hit.atr
    }

    data class Rebound(
        val hit: ReboundHit,
    ) : ChartSignal {
        override val kind: ChartSignalKind get() = ChartSignalKind.REBOUND
        override val hitId: String get() = hit.id
        override val symbol: Symbol get() = hit.symbol
        override val market: Market get() = hit.market
        override val barDate: LocalDate get() = hit.barDate
        override val atr: Double get() = hit.atr
    }
}

/** 일봉 안에서 가격을 보는 두 시점. 일중 고저는 보지 않는다(Backtester와 같은 가정). */
enum class PricePoint { OPEN, CLOSE }

sealed interface SignalOutcome {
    /** 수익률은 퍼센트다(1.5 = 1.5%). [netReturnPct]는 왕복 비용을 뺀 값이다. */
    data class Closed(
        val entryDate: LocalDate,
        val entryPrice: BigDecimal,
        val plan: LevelPlan,
        val exitDate: LocalDate,
        val exitPoint: PricePoint,
        val exitPrice: BigDecimal,
        val exitRuleId: String,
        val heldTradingDays: Int,
        val grossReturnPct: BigDecimal,
        val netReturnPct: BigDecimal,
    ) : SignalOutcome

    /** 엔진도 주문하지 않았을 신호다(손익비 부족 등). 사유는 [REASONS]의 [Rejection] 값만 받는다. */
    data class NotEntered(
        val reason: String,
    ) : SignalOutcome {
        init {
            require(reason in REASONS) { "not a signal-scoring rejection: $reason" }
        }

        companion object {
            val REASONS = setOf(Rejection.NO_ROOM, Rejection.BELOW_REBOUND_LOW, Rejection.BELOW_PULLBACK_LOW, Rejection.NOT_FILLED_AT_OPEN)
        }
    }

    /** 같은 종류·같은 종목의 앞 채점용 거래가 청산되는 날(그날 포함)까지 난 신호다. 엔진은 보유 중에 다시 사지 않으므로 채점하지 않는다. */
    data object Overlapping : SignalOutcome

    /** 일봉이 끝날 때까지 청산되지 않았거나 다음 거래일 봉이 없다. 채점하지 않는다. */
    data object Unfinished : SignalOutcome
}

/**
 * [excessOverMembersPct] = 비용을 뺀 수익률 - [membersReturnPct](같은 기간 같은 시장 채점 대상 종목을 똑같이 나눠 든 수익률).
 * 지수 대비인 판정의 초과수익(excess)과 기준이 다르다.
 */
data class ScoredSignal(
    val kind: ChartSignalKind,
    val hitId: String,
    val symbol: Symbol,
    val market: Market,
    val barDate: LocalDate,
    val outcome: SignalOutcome.Closed,
    val membersReturnPct: BigDecimal,
) {
    val excessOverMembersPct: BigDecimal get() = outcome.netReturnPct.subtract(membersReturnPct)
}
