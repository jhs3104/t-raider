package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.service.ReboundDetectorService
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.IndexMember
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.ReboundResult
import com.traid.trading.command.domain.vo.RuleSet
import java.time.Duration

/**
 * 반등 신호 훑기 (ADR-0024 2절). **백테스트 전용이다**: [Backtester]만 만들어서 순환에 넘긴다. 운영 엔진의 조립(engine 모듈)은 이 클래스를 만들지 않으므로
 * 엔진의 순환은 반등 신호를 훑지도, 그 경로로 주문하지도 않는다. 엔진에 연결하는 일은 기준을 넘은 뒤 ADR을 따로 써서 정한다.
 * 대상과 훑는 방식은 돌파 경로와 같다([DailyBarScanner]): 지수 구성 종목(비중 순 `breakout.scanMaxPerMarket`개), 마지막 완결 일봉, 하루 한 번.
 */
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
