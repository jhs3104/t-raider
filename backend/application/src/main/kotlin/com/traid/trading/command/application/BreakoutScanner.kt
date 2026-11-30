package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.service.BreakoutDetectorService
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutResult
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.RuleSet
import java.time.Duration

/** ADR-0020: 시장마다 장이 끝난 뒤 하루 한 번 훑는다. */
class BreakoutScanner(
    rules: RuleSet,
    quotes: QuoteSource,
    calendar: TradingCalendar,
    batchPerCycle: Int = rules.breakout.scanBatchPerCycle,
    wallBudget: Duration = Duration.ofSeconds(8),
    nanoTime: () -> Long = System::nanoTime,
) : DailyBarScanner<BreakoutHit>(rules, quotes, calendar, batchPerCycle, wallBudget, nanoTime) {
    override val enabled: Boolean get() = rules.breakout.enabled
    override val lookbackBars: Int get() = rules.breakout.lookbackBars
    override val label: String get() = "breakout"

    override fun detect(
        member: IndexMember,
        market: Market,
        candles: List<DailyCandle>,
    ): Scanned<BreakoutHit> =
        when (val r = BreakoutDetectorService.detect(rules.breakout, rules.levelExits, member.symbol, market, member.name, candles)) {
            is BreakoutResult.Hit -> Scanned.Hit(r.hit)
            is BreakoutResult.Rejected -> Scanned.Rejected(r.reason)
        }
}
