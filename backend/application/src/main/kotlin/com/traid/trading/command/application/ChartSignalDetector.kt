package com.traid.trading.command.application

import com.traid.common.Instrument
import com.traid.trading.command.domain.service.BreakoutDetectorService
import com.traid.trading.command.domain.service.PullbackDetectorService
import com.traid.trading.command.domain.service.ReboundDetectorService
import com.traid.trading.command.domain.vo.BreakoutResult
import com.traid.trading.command.domain.vo.ChartSignal
import com.traid.trading.command.domain.vo.ChartSignalKind
import com.traid.trading.command.domain.vo.DailyCandle
import com.traid.trading.command.domain.vo.PullbackResult
import com.traid.trading.command.domain.vo.ReboundResult
import com.traid.trading.command.domain.vo.RuleSet

/** 신호 채점이 날마다 돌리는 탐지기. [detect]에는 그날까지의 완결 일봉 [lookbackBars]개만 넘긴다. */
interface ChartSignalDetector {
    val kind: ChartSignalKind
    val ruleId: String
    val lookbackBars: Int

    fun detect(
        target: Instrument,
        candles: List<DailyCandle>,
    ): ChartSignal?

    companion object {
        /** 규칙 파일에서 켜져 있는지와 상관없이 모든 차트 신호를 잰다. 순서는 [ChartSignalKind]와 같다. */
        fun all(rules: RuleSet): List<ChartSignalDetector> = listOf(Breakout(rules), Pullback(rules), Rebound(rules))
    }

    /** 운영의 BreakoutScanner와 같은 탐지기, 같은 일봉 수다. */
    class Breakout(
        private val rules: RuleSet,
    ) : ChartSignalDetector {
        override val kind: ChartSignalKind get() = ChartSignalKind.BREAKOUT
        override val ruleId: String get() = rules.breakout.id
        override val lookbackBars: Int get() = rules.breakout.lookbackBars

        override fun detect(
            target: Instrument,
            candles: List<DailyCandle>,
        ): ChartSignal? =
            when (
                val r =
                    BreakoutDetectorService.detect(rules.breakout, rules.levelExits, target.symbol, target.market, target.name, candles)
            ) {
                is BreakoutResult.Hit -> ChartSignal.Breakout(r.hit)
                is BreakoutResult.Rejected -> null
            }
    }

    /** 백테스트의 PullbackScanner와 같은 탐지기, 같은 일봉 수다. */
    class Pullback(
        private val rules: RuleSet,
    ) : ChartSignalDetector {
        override val kind: ChartSignalKind get() = ChartSignalKind.PULLBACK
        override val ruleId: String get() = rules.pullback.id
        override val lookbackBars: Int get() = rules.pullback.lookbackBars

        override fun detect(
            target: Instrument,
            candles: List<DailyCandle>,
        ): ChartSignal? =
            when (
                val r =
                    PullbackDetectorService.detect(rules.pullback, rules.levelExits, target.symbol, target.market, target.name, candles)
            ) {
                is PullbackResult.Hit -> ChartSignal.Pullback(r.hit)
                is PullbackResult.Rejected -> null
            }
    }

    /** 백테스트의 ReboundScanner와 같은 탐지기, 같은 일봉 수다. */
    class Rebound(
        private val rules: RuleSet,
    ) : ChartSignalDetector {
        override val kind: ChartSignalKind get() = ChartSignalKind.REBOUND
        override val ruleId: String get() = rules.rebound.id
        override val lookbackBars: Int get() = rules.rebound.lookbackBars

        override fun detect(
            target: Instrument,
            candles: List<DailyCandle>,
        ): ChartSignal? =
            when (val r = ReboundDetectorService.detect(rules.rebound, target.symbol, target.market, target.name, candles)) {
                is ReboundResult.Hit -> ChartSignal.Rebound(r.hit)
                is ReboundResult.Rejected -> null
            }
    }
}
