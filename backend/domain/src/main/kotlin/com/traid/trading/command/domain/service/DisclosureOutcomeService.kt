package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.DisclosureExit
import com.traid.trading.command.domain.vo.DisclosureOutcome
import com.traid.trading.command.domain.vo.DisclosureSignal
import com.traid.trading.command.domain.vo.PricePoint
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate

/**
 * 공시 신호 하나를 ADR-0034 2절(세부는 변경 2026-12-06)의 계획대로 끝까지 따라간다. 한도와 보유 수는 보지 않는다.
 * 접수일 뒤 시장의 첫 거래일 시가에 산다. 접수 시각이 없으므로 접수일 봉은 어느 값도 쓰지 않는다(미래 정보).
 * 그 종목에 그날 봉이 없으면 사지 않는다. 일중 고저는 보지 않고 시가·종가에서만 손절이 발동하고, 진입한 시가에서는 보지 않는다. 목표가는 없다.
 */
object DisclosureOutcomeService {
    /** ADR-0034 2절에 미리 정한 숫자. 결과를 보고 바꾸지 않는다. */
    val STOP_LOSS_PCT: BigDecimal = BigDecimal("-5")

    /** 진입일을 첫날로 세어 이 수째 거래일의 종가에 판다(ADR-0034 2절, 변경 2026-12-06). 진입 뒤로는 그 종목의 봉으로 센다. */
    const val MAX_HOLDING_TRADING_DAYS = 20

    private val HUNDRED = BigDecimal(100)

    /** [candles]는 그 종목의 일봉 전체이고, [marketDays]는 그 시장의 완결 거래일이다. */
    fun follow(
        signal: DisclosureSignal,
        candles: List<DailyCandle>,
        marketDays: List<LocalDate>,
        roundTripCostPct: BigDecimal,
    ): DisclosureOutcome {
        val entryDay = marketDays.filter { it.isAfter(signal.receivedOn) }.minOrNull() ?: return DisclosureOutcome.Unfinished
        val held = candles.filter { !it.date.isBefore(entryDay) }.sortedBy { it.date }
        val entryBar = held.firstOrNull()?.takeIf { it.date == entryDay } ?: return DisclosureOutcome.EntryMissing
        val entry = entryBar.open
        val stop = entry.multiply(HUNDRED.add(STOP_LOSS_PCT)).divide(HUNDRED, MathContext.DECIMAL64)
        for ((i, bar) in held.take(MAX_HOLDING_TRADING_DAYS).withIndex()) {
            val day = i + 1
            val points = if (i == 0) listOf(PricePoint.CLOSE) else listOf(PricePoint.OPEN, PricePoint.CLOSE)
            for (point in points) {
                val price = if (point == PricePoint.OPEN) bar.open else bar.close
                val exit =
                    when {
                        price <= stop -> DisclosureExit.STOP_LOSS
                        point == PricePoint.CLOSE && day == MAX_HOLDING_TRADING_DAYS -> DisclosureExit.MAX_HOLDING
                        else -> continue
                    }
                val gross = price.subtract(entry).multiply(HUNDRED).divide(entry, MathContext.DECIMAL64)
                return DisclosureOutcome.Closed(
                    entryDate = entryBar.date,
                    entryPrice = entry,
                    stopPrice = stop,
                    exitDate = bar.date,
                    exitPoint = point,
                    exitPrice = price,
                    exit = exit,
                    heldTradingDays = day,
                    grossReturnPct = gross,
                    netReturnPct = gross.subtract(roundTripCostPct),
                )
            }
        }
        return DisclosureOutcome.Unfinished
    }

    /**
     * 한 종목·한 종류의 공시를 접수일, 접수 번호 순으로 채점한다. 앞 채점용 거래가 청산되는 날(그날 포함)까지 접수된 공시는
     * [DisclosureOutcome.Overlapping]이고, 끝나지 않은 거래는 끝까지 막는다. 사지 못한 공시([DisclosureOutcome.EntryMissing])는 막지 않는다.
     * [SignalOutcomeService.followInTurn]과 같은 규칙이다.
     */
    fun followInTurn(
        signals: List<DisclosureSignal>,
        candles: List<DailyCandle>,
        marketDays: List<LocalDate>,
        roundTripCostPct: BigDecimal,
    ): List<Pair<DisclosureSignal, DisclosureOutcome>> {
        require(signals.distinctBy { it.kind to it.symbol }.size <= 1) { "one symbol and one kind at a time" }
        var heldThrough: LocalDate? = null
        return signals.sortedWith(compareBy<DisclosureSignal> { it.receivedOn }.thenBy { it.rceptNo }).map { signal ->
            val held = heldThrough
            if (held != null && !signal.receivedOn.isAfter(held)) return@map signal to DisclosureOutcome.Overlapping
            val outcome = follow(signal, candles, marketDays, roundTripCostPct)
            when (outcome) {
                is DisclosureOutcome.Closed -> heldThrough = outcome.exitDate
                DisclosureOutcome.Unfinished -> heldThrough = LocalDate.MAX
                DisclosureOutcome.Overlapping, DisclosureOutcome.EntryMissing -> Unit
            }
            signal to outcome
        }
    }
}
