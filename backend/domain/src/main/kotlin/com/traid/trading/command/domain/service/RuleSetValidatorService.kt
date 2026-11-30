package com.traid.trading.command.domain.service

import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingScope
import java.math.BigDecimal

/** 규칙 묶음과 한도를 함께 보고 앞뒤가 맞지 않는 곳을 찾는다. 하나라도 있으면 엔진은 시작하지 않는다(fail closed). */
object RuleSetValidatorService {
    fun problems(
        rules: RuleSet,
        limits: TradingLimits,
        /**
         * 백테스트가 한 번의 실행에만 쓰는 사본을 검사하는가. 반등 경로(ADR-0024)는 이때만 켤 수 있다.
         * 운영 규칙 파일을 읽을 때는 false이고, 그때 `rebound.enabled: true`는 문제다(엔진은 시작하지 않는다).
         */
        backtestVariant: Boolean = false,
    ): List<String> {
        val out = mutableListOf<String>()
        if (rules.exit.stopLossPct.signum() >= 0) out += "exit.stopLossPct must be negative"
        rules.exit.takeProfitPct?.let { if (it.signum() <= 0) out += "exit.takeProfitPct must be positive" }
        if (rules.pricing.sellOffsetPct.signum() < 0) out += "pricing.sellOffsetPct must not be negative"
        if (rules.pricing.buyOffsetPct.signum() < 0) out += "pricing.buyOffsetPct must not be negative"
        if (rules.pricing.sellOffsetPct > limits.priceBandPct) out += "pricing.sellOffsetPct exceeds limits.priceBandPct"
        if (rules.pricing.buyOffsetPct > limits.priceBandPct) out += "pricing.buyOffsetPct exceeds limits.priceBandPct"
        if (rules.sizing.targetAmountKrw > limits.perSymbolMaxKrw) out += "sizing.targetAmountKrw exceeds limits.perSymbolMaxKrw"
        val halving = rules.sizing.nasdaqHalving
        if (halving.factor.signum() <= 0 || halving.factor > BigDecimal.ONE) out += "sizing.nasdaqHalving.factor must be in (0, 1]"
        if (rules.costs.roundTripKrPct.signum() < 0 || rules.costs.roundTripUsPct.signum() < 0) out += "costs must not be negative"
        rules.exit.negativeJudgmentMinProbability?.let {
            if (it.signum() <= 0 || it > BigDecimal.ONE) out += "exit.negativeJudgmentMinProbability must be in (0, 1]"
        }
        // 규칙 ID는 주문 기록과 경로별 성적의 열쇠다. 둘이 같으면 경로를 갈라 잴 수 없으므로 읽을 때 실패한다.
        val ids =
            listOf(
                rules.entry.id,
                rules.breakout.id,
                rules.opinion.id,
                rules.rebound.id,
                RuleEvaluatorService.STOP_LOSS,
                RuleEvaluatorService.TAKE_PROFIT,
                RuleEvaluatorService.NEGATIVE_JUDGMENT,
                RuleEvaluatorService.MAX_HOLDING,
                RuleEvaluatorService.PROTECTIVE,
                RuleEvaluatorService.LEVEL_STOP,
                RuleEvaluatorService.TRAILING_STOP,
                RuleEvaluatorService.LEVEL_TARGET,
                RuleEvaluatorService.PROTECTIVE_LEVEL,
                RuleEvaluatorService.PROTECTIVE_TRAILING,
            )
        ids.groupBy { it }.filter { it.value.size > 1 }.keys.forEach {
            out +=
                "rule id '$it' is used more than once (entry, breakout, opinion, rebound, exit and protective ids must be distinct)"
        }
        out += opinionProblems(rules)
        out += moodGateProblems(rules)
        if (rules.breakout.enabled && rules.scope != TradingScope.INDEX_MEMBERS) {
            out += "breakout.enabled requires scope INDEX_MEMBERS (the breakout candidates are index members)"
        }
        if (rules.rebound.enabled && !backtestVariant) {
            out +=
                "rebound.enabled is backtest-only: the engine does not trade the rebound path (ADR-0024). " +
                "Leave it off in the rules file and pick 'entry.rebound' per backtest run"
        }
        if (rules.rebound.enabled && rules.scope != TradingScope.INDEX_MEMBERS) {
            out += "rebound.enabled requires scope INDEX_MEMBERS (the rebound candidates are index members)"
        }
        if (rules.usesLevelExits && rules.levelExits.riskBudgetKrw > limits.dailyLossKrw) {
            out += "exits.riskBudgetKrw exceeds limits.dailyLossKrw (one stop-out would breach the daily loss limit)"
        }
        if (rules.usesLevelExits && rules.levelExits.riskBudgetKrw > limits.perSymbolMaxKrw) {
            out += "exits.riskBudgetKrw exceeds limits.perSymbolMaxKrw"
        }
        return out
    }

    /** 의견 경로의 설정 (ADR-0021 10절, fail closed). */
    private fun opinionProblems(rules: RuleSet): List<String> {
        val o = rules.opinion
        val out = mutableListOf<String>()
        if (o.id.isBlank()) out += "opinion.id must not be empty"
        if (o.minProbability.signum() <= 0 || o.minProbability > BigDecimal.ONE) out += "opinion.minProbability must be in (0, 1]"
        if (o.enabled && o.model.isBlank()) out += "opinion.enabled requires opinion.model (the model_id of the opinion messages)"
        if (o.enabled && o.promptVersion.isBlank()) out += "opinion.enabled requires opinion.promptVersion"
        return out
    }

    /** 분위기 관문의 설정 (ADR-0021 10절, fail closed). 나스닥 반감과 함께 켜면 같은 나스닥 등락으로 두 번 줄이므로 시작하지 않는다. */
    private fun moodGateProblems(rules: RuleSet): List<String> {
        val g = rules.moodGate
        val out = mutableListOf<String>()
        // 관문은 지금 의견 경로에만 연결돼 있다. 다른 경로를 적으면 문구와 달리 막지 못하므로(fail open) 시작하지 않는다.
        // 다른 경로에 붙이는 일은 새 version으로 따로 정한다(ADR-0021 10절).
        val gated = setOf(rules.opinion.id)
        if (g.paths.isEmpty()) out += "moodGate.paths must not be empty"
        g.paths.filter { it !in gated }.forEach {
            out += "moodGate.paths may only list the opinion path '${rules.opinion.id}', not '${it.take(40)}'"
        }
        if (g.paths.size != g.paths.toSet().size) out += "moodGate.paths has duplicates"
        if (g.neutralFactor.signum() <= 0 || g.neutralFactor > BigDecimal.ONE) out += "moodGate.neutralFactor must be in (0, 1]"
        if (g.enabled && g.promptVersion.isBlank()) out += "moodGate.enabled requires moodGate.promptVersion"
        if (g.enabled && rules.sizing.nasdaqHalving.enabled) {
            out += "moodGate.enabled and sizing.nasdaqHalving.enabled cannot both be on (the Nasdaq move is already in the mood score)"
        }
        return out
    }

    /**
     * 의견 경로의 진입 확률 기준이 의견에 저장된 판단 보류 기준값보다 낮으면 문제를 돌려준다(ADR-0021 10절 실행 중 확인).
     * 시작을 막지 않는다. 그 경로의 신규 진입만 끈다.
     */
    fun opinionThresholdProblem(
        rules: RuleSet,
        threshold: BigDecimal,
    ): String? =
        if (rules.opinion.minProbability < threshold) {
            "opinion.minProbability ${rules.opinion.minProbability.toPlainString()} is below the withhold threshold " +
                "${threshold.toPlainString()} stored on the opinions of ${rules.opinion.model}"
        } else {
            null
        }

    /**
     * 진입 확률 기준이 주 판정자의 판단 보류 기준값보다 낮으면 문제를 돌려준다(판단 보류인 판정으로 사게 된다).
     * 기준값은 app이 정하므로 규칙 파일을 읽는 시점이 아니라 기준값을 알 때(엔진이 시작할 때와 실행 중) 확인한다.
     * 이 문제는 엔진을 시작하지 못하게 하지 않는다. 신규 진입만 막고 청산과 보호 주문은 계속 돈다.
     */
    fun thresholdProblem(
        rules: RuleSet,
        threshold: BigDecimal,
    ): String? =
        if (rules.entry.minProbability < threshold) {
            "entry.minProbability ${rules.entry.minProbability.toPlainString()} is below the withhold threshold " +
                "${threshold.toPlainString()} of ${rules.primaryModel}"
        } else {
            null
        }
}
