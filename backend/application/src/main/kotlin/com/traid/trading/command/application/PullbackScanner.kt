package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.service.PullbackDetectorService
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.PullbackResult
import com.traid.trading.command.domain.vo.RuleSet
import java.time.Duration

/** ADR-0033에서 측정에 쓰고, ADR-0035 2단계부터 규칙이 눌림목 경로를 켜면 모의 엔진의 순환도 쓴다. 훑기 상한은 돌파와 같은 값이다. */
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
