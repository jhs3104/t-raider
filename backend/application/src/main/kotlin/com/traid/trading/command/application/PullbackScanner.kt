package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.service.PullbackDetectorService
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.PullbackResult
import com.traid.trading.command.domain.vo.RuleSet
import java.time.Duration

/** 백테스트 전용이다(ADR-0033 2단계). [Backtester]만 만든다. 운영 엔진은 이 클래스를 만들지 않으므로 눌림목 신호로 주문하지 않는다. */
class PullbackScanner(
    rules: RuleSet,
    quotes: QuoteSource,
    calendar: TradingCalendar,
    batchPerCycle: Int = rules.breakout.scanBatchPerCycle,
    wallBudget: Duration = Duration.ofSeconds(8),
    nanoTime: () -> Long = System::nanoTime,
) : DailyBarScanner<PullbackHit>(rules, quotes, calendar, batchPerCycle, wallBudget, nanoTime) {
    override val enabled: Boolean get() = rules.pullback.enabled
    override val lookbackBars: Int get() = rules.pullback.lookbackBars
    override val label: String get() = "pullback"

    override fun detect(
        member: IndexMember,
        market: Market,
        candles: List<DailyCandle>,
    ): Scanned<PullbackHit> =
        when (val r = PullbackDetectorService.detect(rules.pullback, rules.levelExits, member.symbol, market, member.name, candles)) {
            is PullbackResult.Hit -> Scanned.Hit(r.hit)
            is PullbackResult.Rejected -> Scanned.Rejected(r.reason)
        }
}
