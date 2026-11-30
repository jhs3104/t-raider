package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.service.BreakoutDetectorService
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.BreakoutResult
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.RuleSet
import java.time.Duration

/**
 * 돌파 신호를 하루 한 번(시장마다, 그 시장의 장이 끝난 뒤) 훑는다 (ADR-0020). 훑는 틀은 [DailyBarScanner]이고 여기서는 신호 판단만 정한다.
 * 한 순환에 받는 일봉은 `scanBatchPerCycle`개이고 [wallBudget]을 넘으면 멈춘다. 나머지는 다음 순환이 이어서 한다.
 */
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
