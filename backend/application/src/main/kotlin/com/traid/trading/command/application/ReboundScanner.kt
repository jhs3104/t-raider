package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.service.ReboundDetectorService
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.ReboundResult
import com.traid.trading.command.domain.vo.RuleSet
import java.time.Duration

/** 백테스트 전용이다(ADR-0024 2절). [Backtester]만 만든다. 운영 엔진은 이 클래스를 만들지 않으므로 반등 신호로 주문하지 않는다. 엔진에 연결하려면 기준을 넘은 뒤 ADR을 따로 쓴다. */
class ReboundScanner(
    rules: RuleSet,
    quotes: QuoteSource,
    calendar: TradingCalendar,
    batchPerCycle: Int = rules.breakout.scanBatchPerCycle,
    wallBudget: Duration = Duration.ofSeconds(8),
    nanoTime: () -> Long = System::nanoTime,
) : DailyBarScanner<ReboundHit>(rules, quotes, calendar, batchPerCycle, wallBudget, nanoTime) {
    override val enabled: Boolean get() = rules.rebound.enabled
    override val lookbackBars: Int get() = rules.rebound.lookbackBars
    override val label: String get() = "rebound"

    override fun detect(
        member: IndexMember,
        market: Market,
        candles: List<DailyCandle>,
    ): Scanned<ReboundHit> =
        when (val r = ReboundDetectorService.detect(rules.rebound, member.symbol, market, member.name, candles)) {
            is ReboundResult.Hit -> Scanned.Hit(r.hit)
            is ReboundResult.Rejected -> Scanned.Rejected(r.reason)
        }
}
