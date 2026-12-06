package com.traid.trading.command.domain.service

import com.traid.common.Market
import com.traid.common.MarketSessions
import com.traid.common.Symbol
import com.traid.trading.command.domain.entity.Position
import com.traid.trading.command.domain.vo.BreakoutHit
import com.traid.trading.command.domain.vo.ChartFilterReading
import com.traid.trading.command.domain.vo.ChartFilterResult
import com.traid.trading.command.domain.vo.ChartFilterRule
import com.traid.trading.command.domain.vo.ExitPolicy
import com.traid.trading.command.domain.vo.InputSnapshot
import com.traid.trading.command.domain.vo.JudgmentDirection
import com.traid.trading.command.domain.vo.JudgmentInput
import com.traid.trading.command.domain.vo.LevelPlan
import com.traid.trading.command.domain.vo.MarketSnapshot
import com.traid.trading.command.domain.vo.MarketTrendDecision
import com.traid.trading.command.domain.vo.MoodDecision
import com.traid.trading.command.domain.vo.NewsGateBlock
import com.traid.trading.command.domain.vo.NewsGateDecision
import com.traid.trading.command.domain.vo.NewsGateEvidence
import com.traid.trading.command.domain.vo.NewsGateInputs
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OpinionInput
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.PullbackHit
import com.traid.trading.command.domain.vo.ReboundHit
import com.traid.trading.command.domain.vo.Rejection
import com.traid.trading.command.domain.vo.RuleInputs
import com.traid.trading.command.domain.vo.RuleSet
import com.traid.trading.command.domain.vo.Side
import com.traid.trading.command.domain.vo.SymbolSnapshot
import com.traid.trading.command.domain.vo.TradingLimits
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** 주문은 이 규칙이 정한다. AI는 판단 재료만 준다(ADR-0005). 운영 엔진과 백테스트가 같은 코드를 쓴다. */
object RuleEvaluatorService {
    const val STOP_LOSS = "exit.stop_loss"
    const val TAKE_PROFIT = "exit.take_profit"
    const val NEGATIVE_JUDGMENT = "exit.negative_judgment"
    const val MAX_HOLDING = "exit.max_holding"

    /** ADR-0032. 모의 모드에서 따로 재려고 둔 규칙이다. */
    const val OPINION_SELL = "exit.opinion_sell"
    const val PROTECTIVE = "protective.stop_loss"

    /** ADR-0020. 추적이 시작된 뒤의 손절은 TRAILING_STOP으로 따로 센다. */
    const val LEVEL_STOP = "exit.level_stop"
    const val TRAILING_STOP = "exit.trailing_stop"
    const val LEVEL_TARGET = "exit.level_target"

    /** 옛 종목의 PROTECTIVE와 갈라서 정책마다 성적을 따로 잰다. */
    const val PROTECTIVE_LEVEL = "protective.level_stop"
    const val PROTECTIVE_TRAILING = "protective.trailing_stop"

    private val HUNDRED = BigDecimal(100)

    data class Evaluation(
        val intents: List<OrderIntent>,
        val entryRejections: Map<String, Int>,
        val breakoutRejections: Map<String, Int> = emptyMap(),
        val opinionRejections: Map<String, Int> = emptyMap(),
        val moodDecisions: Map<Market, MoodDecision> = emptyMap(),
        val reboundRejections: Map<String, Int> = emptyMap(),
        val pullbackRejections: Map<String, Int> = emptyMap(),
        val newsGateBlocks: List<NewsGateBlock> = emptyList(),
        /** 뉴스 관문이 한 진입을 정하다 난 예외. 그 진입만 news_gate_unknown이 된다. */
        val newsGateErrors: List<String> = emptyList(),
    )

    fun evaluate(
        rules: RuleSet,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
        limits: TradingLimits = TradingLimits(),
    ): List<OrderIntent> = evaluateDetailed(rules, snapshot, inputs, portfolio, now, limits).intents

    fun evaluateDetailed(
        rules: RuleSet,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
        /** 수량을 종목당 한도에 맞출 때만 쓴다. 한도 검사는 주문 게이트가 따로 한다. */
        limits: TradingLimits = TradingLimits(),
    ): Evaluation {
        // 이 규칙은 RULES 장부의 전략이다. TEAM 장부는 팀이 정하고 규칙은 울타리만 친다(ADR-0037 1절).
        require(portfolio.book == PaperBook.RULES) { "the rule set trades the RULES book, not ${portfolio.book}" }
        val usable = usableJudgments(rules, inputs, now)
        val rejections = linkedMapOf<String, Int>()
        val breakoutRejections = linkedMapOf<String, Int>()
        val opinionRejections = linkedMapOf<String, Int>()
        val moods = linkedMapOf<Market, MoodDecision>()
        val reboundRejections = linkedMapOf<String, Int>()
        val pullbackRejections = linkedMapOf<String, Int>()
        val newsGateBlocks = mutableListOf<NewsGateBlock>()
        val newsGateErrors = mutableListOf<String>()
        // 보호 주문과 손절·익절은 시세만으로 돈다. 청산이 읽는 에이전트 메시지는 sell 의견뿐이고, 없으면 그 규칙만 발동하지 않는다(ADR-0021 13절, ADR-0032).
        val out =
            exits(rules, snapshot, usable, inputs.exitOpinions, portfolio, now) +
                entries(
                    rules,
                    limits,
                    snapshot,
                    inputs,
                    usable,
                    portfolio,
                    now,
                    rejections,
                    breakoutRejections,
                    opinionRejections,
                    moods,
                    reboundRejections,
                    pullbackRejections,
                    newsGateBlocks,
                    newsGateErrors,
                )
        return Evaluation(
            out,
            rejections,
            breakoutRejections,
            opinionRejections,
            moods,
            reboundRejections,
            pullbackRejections,
            newsGateBlocks,
            newsGateErrors,
        )
    }

    fun usableJudgments(
        rules: RuleSet,
        inputs: RuleInputs,
        now: Instant,
    ): List<JudgmentInput> =
        inputs.judgments.filter {
            tradable(rules, it) &&
                !it.decidedAt.isAfter(now) &&
                Duration.between(it.decidedAt, now) <= rules.staleness
        }

    fun tradable(
        rules: RuleSet,
        j: JudgmentInput,
    ): Boolean = j.modelId == rules.primaryModel && !j.withheld && !j.late && !j.backfill && j.actionable

    fun entryQualifying(
        rules: RuleSet,
        j: JudgmentInput,
    ): Boolean = tradable(rules, j) && j.direction == JudgmentDirection.POSITIVE && j.probability >= rules.entry.minProbability

    /** 가격 신호 경로의 진입 지정가. 계획(손절·목표)은 이 가격으로 세운다. */
    fun entryLimitPrice(
        rules: RuleSet,
        market: Market,
        lastPrice: BigDecimal,
    ): BigDecimal =
        lastPrice
            .multiply(BigDecimal.ONE.add(rules.pricing.buyOffsetPct.divide(HUNDRED, MathContext.DECIMAL64)))
            .roundTo(market, RoundingMode.UP)

    fun protectiveOrderPrice(
        rules: RuleSet,
        position: Position,
    ): BigDecimal =
        // 옛 고정 규칙 종목은 다시 계획하지 않는다.
        if (position.exitPolicy == ExitPolicy.LEVEL && position.stopPrice != null) {
            position.stopPrice
        } else {
            position.avgCost
                .multiply(BigDecimal.ONE.add(rules.exit.stopLossPct.divide(HUNDRED, MathContext.DECIMAL64)))
                .roundTo(position.market, RoundingMode.DOWN)
        }

    fun protectiveRuleId(position: Position): String =
        when {
            position.exitPolicy != ExitPolicy.LEVEL || position.stopPrice == null -> PROTECTIVE
            position.trailing -> PROTECTIVE_TRAILING
            else -> PROTECTIVE_LEVEL
        }

    data class LiveProtective(
        val id: OrderId,
        val unknown: Boolean,
        val limitPrice: BigDecimal,
    )

    sealed interface ProtectiveAction {
        data class Keep(
            val cancel: List<OrderId> = emptyList(),
        ) : ProtectiveAction

        data object Place : ProtectiveAction

        /** 새 주문을 먼저 내고, 받아들여진 뒤에만 cancel을 취소한다. */
        data class Replace(
            val cancel: List<OrderId>,
        ) : ProtectiveAction
    }

    /** UNKNOWN 주문이 있으면 대사가 풀 때까지 아무것도 하지 않는다. 옛 종목(FIXED)은 다시 계획하지 않는다. */
    fun protectiveAction(
        rules: RuleSet,
        position: Position,
        live: List<LiveProtective>,
    ): ProtectiveAction {
        if (live.isEmpty()) return ProtectiveAction.Place
        if (live.any { it.unknown }) return ProtectiveAction.Keep()
        val best = live.sortedWith(compareByDescending<LiveProtective> { it.limitPrice }.thenBy { it.id.value }).first()
        val extras = live.filter { it.id != best.id }.map { it.id }
        if (position.exitPolicy != ExitPolicy.LEVEL) return ProtectiveAction.Keep(extras)
        val desired = protectiveOrderPrice(rules, position)
        return if (best.limitPrice >= desired) ProtectiveAction.Keep(extras) else ProtectiveAction.Replace(live.map { it.id })
    }

    fun protectiveOrder(
        rules: RuleSet,
        position: Position,
        lastPrice: BigDecimal,
        /** 보호 주문(매도)은 환율을 몰라도 낼 수 있다. */
        fx: BigDecimal?,
        now: Instant,
    ): OrderIntent {
        val stop = protectiveOrderPrice(rules, position)
        return OrderIntent(
            book = position.book,
            ruleId = protectiveRuleId(position),
            kind = OrderKind.PROTECTIVE,
            symbol = position.symbol,
            market = position.market,
            side = Side.SELL,
            quantity = position.quantity,
            limitPrice = stop,
            lastPrice = lastPrice,
            notionalKrw = fx?.let { stop.multiply(BigDecimal(position.quantity)).multiply(it) },
            snapshot =
                InputSnapshot(
                    now,
                    sortedMapOf(
                        "avgCost" to position.avgCost.toPlainString(),
                        "stopPrice" to stop.toPlainString(),
                        "stopLossPct" to rules.exit.stopLossPct.toPlainString(),
                        "protects" to position.entryOrderId.value,
                        "ruleSetVersion" to rules.version,
                    ).also {
                        if (position.exitPolicy == ExitPolicy.LEVEL) {
                            it[PlanKeys.EXIT_POLICY] = ExitPolicy.LEVEL.name
                            it["trailing"] = position.trailing.toString()
                            position.highestClose?.let { h -> it["highestClose"] = h.toPlainString() }
                            position.targetPrice?.let { t -> it[PlanKeys.TARGET_PRICE] = t.toPlainString() }
                        }
                    },
                ),
            protects = position.entryOrderId,
        )
    }

    private fun exits(
        rules: RuleSet,
        snapshot: MarketSnapshot,
        usable: List<JudgmentInput>,
        opinions: List<OpinionInput>,
        portfolio: Portfolio,
        now: Instant,
    ): List<OrderIntent> {
        val out = mutableListOf<OrderIntent>()
        val sellOpinions = usableSellOpinions(rules, opinions, now)
        for (position in portfolio.positions.sortedBy { it.symbol.value }) {
            val snap = snapshot.symbols[position.symbol] ?: continue
            if (position.symbol in portfolio.openSellSymbols || position.symbol in portfolio.unresolvedSymbols) continue
            val last = snap.lastPrice
            val returnPct = last.subtract(position.avgCost).multiply(HUNDRED).divide(position.avgCost, MathContext.DECIMAL64)
            val heldDays = tradingDaysHeld(position, snap, now)
            val negative =
                rules.exit.negativeJudgmentMinProbability
                    ?.let { min ->
                        usable
                            .filter {
                                Symbol.same(position.market, it.symbol, position.symbol) &&
                                    it.direction == JudgmentDirection.NEGATIVE &&
                                    it.probability >= min &&
                                    it.decidedAt.isAfter(position.openedAt)
                            }.sortedWith(compareByDescending<JudgmentInput> { it.probability }.thenBy { it.id })
                    }.orEmpty()
            val sellOpinion =
                sellOpinions.firstOrNull {
                    it.market == position.market &&
                        Symbol.same(position.market, it.symbol, position.symbol) &&
                        it.decidedAt.isAfter(position.openedAt)
                }

            val level = position.exitPolicy == ExitPolicy.LEVEL && position.stopPrice != null
            val maxHolding = position.maxHoldingTradingDays ?: rules.exit.maxHoldingTradingDays
            val fired =
                firedExitRules(
                    rules,
                    position,
                    last,
                    heldDays,
                    between =
                        listOfNotNull(
                            NEGATIVE_JUDGMENT.takeIf { negative.isNotEmpty() },
                            OPINION_SELL.takeIf { sellOpinion != null },
                        ),
                )
            val ruleId = fired.firstOrNull() ?: continue

            val limit =
                last
                    .multiply(BigDecimal.ONE.subtract(rules.pricing.sellOffsetPct.divide(HUNDRED, MathContext.DECIMAL64)))
                    .roundTo(position.market, RoundingMode.DOWN)
            val values =
                sortedMapOf(
                    "avgCost" to position.avgCost.toPlainString(),
                    "lastPrice" to last.toPlainString(),
                    "returnPct" to returnPct.setScale(4, RoundingMode.HALF_UP).toPlainString(),
                    "heldTradingDays" to heldDays.toString(),
                    "stopLossPct" to rules.exit.stopLossPct.toPlainString(),
                    "alsoTriggered" to fired.drop(1).joinToString(","),
                    "ruleSetVersion" to rules.version,
                )
            if (level) {
                values[PlanKeys.EXIT_POLICY] = ExitPolicy.LEVEL.name
                values[PlanKeys.STOP_PRICE] = position.stopPrice!!.toPlainString()
                position.targetPrice?.let { values[PlanKeys.TARGET_PRICE] = it.toPlainString() }
                values["trailing"] = position.trailing.toString()
            } else {
                rules.exit.takeProfitPct?.let { values["takeProfitPct"] = it.toPlainString() }
            }
            maxHolding?.let { values["maxHoldingTradingDays"] = it.toString() }
            negative.firstOrNull()?.let { values["negativeProbability"] = it.probability.toPlainString() }
            sellOpinion?.let {
                values["opinionSellProbability"] = it.probability.toPlainString()
                values["opinionSellModelId"] = it.modelId
                values["opinionSellPromptVersion"] = it.promptVersion
                values["opinionSellDecidedAt"] = it.decidedAt.toString()
                values["opinionSellMinProbability"] = rules.exit.opinionSellMinProbability!!.toPlainString()
            }
            out +=
                OrderIntent(
                    book = position.book,
                    ruleId = ruleId,
                    kind = OrderKind.EXIT,
                    symbol = position.symbol,
                    market = position.market,
                    side = Side.SELL,
                    quantity = position.quantity,
                    limitPrice = limit,
                    lastPrice = last,
                    notionalKrw = snapshot.fx(position.market)?.let { notional(position.quantity, limit, it) },
                    snapshot = InputSnapshot(now, values, negative.map { it.id }, listOfNotNull(sellOpinion?.id)),
                )
        }
        return out
    }

    /**
     * 가격 [price]에서 발동하는 청산 규칙을 발동 순서대로 낸다: 손절, [between](악재 판정·의견 매도), 목표·익절, 최대 보유.
     * 지지선 청산 보유 종목은 손절·목표 가격을, 옛 고정 규칙 종목은 퍼센트 손절·익절을 본다. 신호 채점(SignalOutcomeService)도 이 순서를 쓴다.
     */
    fun firedExitRules(
        rules: RuleSet,
        position: Position,
        price: BigDecimal,
        heldDays: Int,
        between: List<String> = emptyList(),
    ): List<String> {
        val level = position.exitPolicy == ExitPolicy.LEVEL && position.stopPrice != null
        val maxHolding = position.maxHoldingTradingDays ?: rules.exit.maxHoldingTradingDays
        val returnPct = price.subtract(position.avgCost).multiply(HUNDRED).divide(position.avgCost, MathContext.DECIMAL64)
        val fired = mutableListOf<String>()
        if (level) {
            if (price <= position.stopPrice!!) fired += if (position.trailing) TRAILING_STOP else LEVEL_STOP
        } else if (returnPct <= rules.exit.stopLossPct) {
            fired += STOP_LOSS
        }
        fired += between
        if (level) {
            if (position.targetPrice != null && price >= position.targetPrice) fired += LEVEL_TARGET
        } else if (rules.exit.takeProfitPct != null && returnPct >= rules.exit.takeProfitPct) {
            fired += TAKE_PROFIT
        }
        if (maxHolding != null && heldDays >= maxHolding) fired += MAX_HOLDING
        return fired
    }

    /** ADR-0032. 진입 경로(C)와 같은 모델·프롬프트 버전의 의견만 믿는다. 엔진이 꺼져 있던 동안의 의견으로 나중에 팔지 않게 staleness 안의 것만 쓴다. */
    private fun usableSellOpinions(
        rules: RuleSet,
        opinions: List<OpinionInput>,
        now: Instant,
    ): List<OpinionInput> {
        val min = rules.exit.opinionSellMinProbability ?: return emptyList()
        return opinions
            .filter {
                it.action == OpinionAction.SELL &&
                    it.modelId == rules.opinion.model &&
                    it.promptVersion == rules.opinion.promptVersion &&
                    !it.withheld &&
                    !it.late &&
                    it.probability >= min &&
                    // 저장된 기준값이 더 높으면 판단 보류였을 의견으로 팔게 된다(진입의 opinionThresholdProblem과 같은 이유).
                    it.threshold <= min &&
                    !it.decidedAt.isAfter(now) &&
                    Duration.between(it.decidedAt, now) <= rules.staleness
            }.sortedWith(compareByDescending<OpinionInput> { it.probability }.thenBy { it.id })
    }

    private fun entries(
        rules: RuleSet,
        limits: TradingLimits,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        usable: List<JudgmentInput>,
        portfolio: Portfolio,
        now: Instant,
        rejections: MutableMap<String, Int>,
        breakoutRejections: MutableMap<String, Int>,
        opinionRejections: MutableMap<String, Int>,
        moods: MutableMap<Market, MoodDecision>,
        reboundRejections: MutableMap<String, Int>,
        pullbackRejections: MutableMap<String, Int>,
        newsGateBlocks: MutableList<NewsGateBlock>,
        newsGateErrors: MutableList<String>,
    ): List<OrderIntent> {
        val trendClosed = trendClosedMarkets(rules, inputs)
        // 뉴스 관문이 막은 종목은 뒤 경로에서 고른 것으로 본다. 후보 종목마다 결정과 기록이 하나다.
        val newsStopped = mutableSetOf<Symbol>()

        // 관문(설계 4절)은 시장 추세, 뉴스 순서이고 진입 주문만 줄인다. 청산과 보호 주문은 exits()와 protectiveOrder()에서 따로 나오므로 닿지 않는다.
        // 통과한 진입에는 관문이 본 값을 남긴다(설계 6절).
        fun gated(
            intents: List<OrderIntent>,
            pathRejections: MutableMap<String, Int>,
        ): List<OrderIntent> =
            intents.mapNotNull { intent ->
                val trendReason = trendClosed[intent.market]
                if (trendReason != null) {
                    pathRejections[trendReason] = (pathRejections[trendReason] ?: 0) + 1
                    return@mapNotNull null
                }
                val passed = withTrendInputs(rules, inputs, intent)
                if (!rules.entryNewsGate.enabled) return@mapNotNull passed
                // 한 진입을 정하다 난 예외는 그 진입만 닫는다. 같은 평가의 청산과 다른 후보는 그대로 나온다(모르면 사지 않는다).
                val (news, barDate) =
                    try {
                        newsGateFor(rules, inputs.newsGate, passed, now)
                    } catch (e: Exception) {
                        newsGateErrors += "${intent.symbol.value}: ${e.javaClass.simpleName}"
                        NewsGateDecision.unknown() to null
                    }
                val newsReason = news.reason ?: return@mapNotNull withNewsGateInputs(rules, passed, news)
                pathRejections[newsReason] = (pathRejections[newsReason] ?: 0) + 1
                newsStopped += intent.symbol
                val evidence = news.evidence
                if (evidence != null && barDate != null) {
                    newsGateBlocks += NewsGateBlock(now, passed, barDate, newsReason, evidence, rules.version)
                }
                null
            }
        val out = mutableListOf<OrderIntent>()
        // 경로 순서는 설계 3.2다. 한 종목은 앞 경로가 고르면 뒤 경로가 사지 않는다.
        if (rules.entry.enabled) {
            out +=
                gated(judgmentEntries(rules, limits, snapshot, inputs, usable, portfolio, now, rejections), rejections)
        }
        if (rules.breakout.enabled) {
            val taken = out.map { it.symbol }.toSet() + newsStopped
            out += gated(breakoutEntries(rules, limits, snapshot, inputs, portfolio, now, taken, breakoutRejections), breakoutRejections)
        }
        if (rules.pullback.enabled && inputs.pullbacks.isNotEmpty()) {
            val taken = out.map { it.symbol }.toSet() + newsStopped
            out += gated(pullbackEntries(rules, limits, snapshot, inputs, portfolio, now, taken, pullbackRejections), pullbackRejections)
        }
        // 반등 신호는 백테스트만 넣는다(ADR-0024).
        if (rules.rebound.enabled && inputs.rebounds.isNotEmpty()) {
            val taken = out.map { it.symbol }.toSet() + newsStopped
            out += gated(reboundEntries(rules, limits, snapshot, inputs, portfolio, now, taken, reboundRejections), reboundRejections)
        }
        if (rules.opinion.enabled && !rules.priceOnly) {
            val taken = out.map { it.symbol }.toSet() + newsStopped
            out +=
                gated(opinionEntries(rules, limits, snapshot, inputs, portfolio, now, taken, opinionRejections, moods), opinionRejections)
        }
        return out
    }

    /**
     * 뉴스 관문(ADR-0033, 0035 3단계, 설계 4절). 그 종목에 [now] 전 [EntryNewsGate.windowHours]시간 안의
     * 주 판정자 악재 판정(판단 보류·늦음·소급 아님)이나 고정 모델·프롬프트의 sell 의견(판단 보류·늦음 아님)이 기준 확률 이상이면 막는다.
     * 둘 다 있으면 판정이 사유다. 입력을 읽지 못했으면([inputs]가 null) 막는다(모르면 사지 않는다).
     * 기준 가격 시각(actionable)은 보지 않는다: 그것은 채점의 표본을 고르는 조건이고, 관문은 사는 것을 줄이기만 한다.
     */
    fun newsGate(
        rules: RuleSet,
        inputs: NewsGateInputs?,
        market: Market,
        symbol: Symbol,
        now: Instant,
    ): NewsGateDecision {
        if (inputs == null) return NewsGateDecision.unknown()
        val gate = rules.entryNewsGate

        fun inWindow(at: Instant) = !at.isAfter(now) && Duration.between(at, now) <= gate.window
        val judgments =
            inputs.judgments.filter {
                it.market == market &&
                    Symbol.same(market, it.symbol, symbol) &&
                    it.modelId == rules.primaryModel &&
                    !it.withheld &&
                    !it.late &&
                    !it.backfill &&
                    inWindow(it.decidedAt)
            }
        val opinions =
            inputs.opinions.filter {
                it.market == market &&
                    Symbol.same(market, it.symbol, symbol) &&
                    it.modelId == rules.opinion.model &&
                    it.promptVersion == rules.opinion.promptVersion &&
                    !it.withheld &&
                    !it.late &&
                    inWindow(it.decidedAt)
            }
        val negative =
            judgments
                .filter { it.direction == JudgmentDirection.NEGATIVE && it.probability >= gate.negativeJudgmentMinProbability }
                .sortedWith(compareByDescending<JudgmentInput> { it.probability }.thenByDescending { it.decidedAt }.thenBy { it.id })
                .firstOrNull()
        val sell =
            opinions
                .filter { it.action == OpinionAction.SELL && it.probability >= gate.opinionSellMinProbability }
                .sortedWith(compareByDescending<OpinionInput> { it.probability }.thenByDescending { it.decidedAt }.thenBy { it.id })
                .firstOrNull()
        val seenJudgments = judgments.map { it.id }
        val seenOpinions = opinions.map { it.id }
        return when {
            negative != null ->
                NewsGateDecision(
                    Rejection.NEWS_NEGATIVE,
                    NewsGateEvidence(negative.id, negative.modelId, null, negative.probability, negative.decidedAt),
                    seenJudgments,
                    seenOpinions,
                )
            sell != null ->
                NewsGateDecision(
                    Rejection.OPINION_SELL,
                    NewsGateEvidence(sell.id, sell.modelId, sell.promptVersion, sell.probability, sell.decidedAt),
                    seenJudgments,
                    seenOpinions,
                )
            else -> NewsGateDecision(null, null, seenJudgments, seenOpinions)
        }
    }

    /**
     * 진입 하나에 대한 뉴스 관문 결정과 그 후보의 완결일. 이미 막혀 저장된 후보(같은 시장·종목·완결일)는 창과 상관없이 막고,
     * 다시 저장하지 않도록 증거를 두지 않는다. 완결일을 정할 수 없으면 예외이고 부르는 쪽이 그 진입을 닫는다.
     */
    private fun newsGateFor(
        rules: RuleSet,
        inputs: NewsGateInputs?,
        intent: OrderIntent,
        now: Instant,
    ): Pair<NewsGateDecision, LocalDate?> {
        if (inputs == null) return NewsGateDecision.unknown() to null
        val barDate =
            intent.snapshot.values[PlanKeys.BAR_DATE]?.let { LocalDate.parse(it) }
                ?: checkNotNull(inputs.completedBarDates[intent.market]) { "no completed bar date for ${intent.market}" }
        val earlier =
            inputs.blocked.firstOrNull {
                it.market == intent.market && it.barDate == barDate && Symbol.same(intent.market, it.symbol, intent.symbol)
            }
        if (earlier != null) return NewsGateDecision(earlier.reason, null, emptyList(), emptyList()) to barDate
        return newsGate(rules, inputs, intent.market, intent.symbol, now) to barDate
    }

    /** 관문이 본 ID는 values에만 둔다. InputSnapshot.judgmentIds에 넣으면 판정 경로가 "쓴 판정"으로 센다. */
    private fun withNewsGateInputs(
        rules: RuleSet,
        intent: OrderIntent,
        decision: NewsGateDecision,
    ): OrderIntent {
        val gate = rules.entryNewsGate
        val values =
            intent.snapshot.values +
                mapOf(
                    "newsGateJudgmentIds" to decision.judgmentIds.joinToString(","),
                    "newsGateOpinionIds" to decision.opinionIds.joinToString(","),
                    "newsGateWindowHours" to gate.windowHours.toString(),
                    "newsGateNegativeMinProbability" to gate.negativeJudgmentMinProbability.toPlainString(),
                    "newsGateOpinionSellMinProbability" to gate.opinionSellMinProbability.toPlainString(),
                )
        return intent.copy(snapshot = intent.snapshot.copy(values = values))
    }

    private fun withTrendInputs(
        rules: RuleSet,
        inputs: RuleInputs,
        intent: OrderIntent,
    ): OrderIntent {
        if (!rules.marketTrendGate.enabled) return intent
        val d = inputs.marketTrend[intent.market] ?: return intent
        val values =
            intent.snapshot.values +
                mapOf(
                    "marketTrendOpen" to d.open.toString(),
                    "marketTrendBarDate" to d.barDate?.toString().orEmpty(),
                    "marketTrendIndexClose" to d.close?.toPlainString().orEmpty(),
                    "marketTrendSma" to d.sma?.toPlainString().orEmpty(),
                    "marketTrendSmaDays" to rules.marketTrendGate.smaDays.toString(),
                )
        return intent.copy(snapshot = intent.snapshot.copy(values = values))
    }

    /** 관문이 꺼져 있으면 비어 있다. 켜져 있으면 결정이 없거나 열리지 않은 시장마다 그 사유다(모르면 사지 않는다). */
    private fun trendClosedMarkets(
        rules: RuleSet,
        inputs: RuleInputs,
    ): Map<Market, String> {
        if (!rules.marketTrendGate.enabled) return emptyMap()
        return Market.entries
            .mapNotNull { m -> (inputs.marketTrend[m] ?: MarketTrendDecision.unknown()).reason?.let { m to it } }
            .toMap()
    }

    private fun judgmentEntries(
        rules: RuleSet,
        limits: TradingLimits,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        usable: List<JudgmentInput>,
        portfolio: Portfolio,
        now: Instant,
        rejections: MutableMap<String, Int>,
    ): List<OrderIntent> {
        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
        val rule = rules.entry
        val best =
            if (rules.priceOnly) {
                priceOnlyCandidates(snapshot, now)
            } else {
                usable
                    .filter { it.direction == JudgmentDirection.POSITIVE && it.probability >= rule.minProbability }
                    .groupBy { it.symbol }
                    .mapValues { (_, list) ->
                        list
                            .sortedWith(
                                compareByDescending<JudgmentInput> { it.probability }
                                    .thenByDescending { it.decidedAt }
                                    .thenBy { it.id },
                            ).first()
                    }.values
                    .sortedWith(compareByDescending<JudgmentInput> { it.probability }.thenBy { it.symbol.value })
            }

        val out = mutableListOf<OrderIntent>()
        for (judgment in best) {
            val symbol = judgment.symbol
            if (symbol !in snapshot.entryCandidates || symbol in snapshot.opinionSymbols) {
                reject(Rejection.NOT_CANDIDATE)
                continue
            }
            val snap = snapshot.symbols[symbol]
            if (snap == null) {
                reject(Rejection.NO_QUOTE)
                continue
            }
            if (snap.market != judgment.market) {
                reject(Rejection.MARKET_MISMATCH)
                continue
            }
            val market = judgment.market
            if (portfolio.position(market, symbol) != null ||
                portfolio.hasOpenBuy(market, symbol) ||
                portfolio.hasOpenSell(market, symbol) ||
                portfolio.isUnresolved(market, symbol)
            ) {
                reject(Rejection.ALREADY_HELD_OR_OPEN)
                continue
            }
            if (judgment.id in portfolio.usedJudgmentIds) {
                reject(Rejection.JUDGMENT_USED)
                continue
            }
            // 시세가 낡았으면 그 가격으로 지정가를 낼 수 없다.
            if (snap.lastPriceAt.isAfter(now) || Duration.between(snap.lastPriceAt, now) > rules.staleness) {
                reject(Rejection.STALE_QUOTE)
                continue
            }
            if (snap.closes.size < rule.smaDays) {
                reject(Rejection.SHORT_HISTORY)
                continue
            }
            val window = snap.closes.takeLast(rule.smaDays)
            val sma = window.fold(BigDecimal.ZERO) { a, c -> a.add(c.close) }.divide(BigDecimal(rule.smaDays), MathContext.DECIMAL64)
            val lastClose = snap.closes.last().close
            if (lastClose <= sma) {
                reject(Rejection.NOT_ABOVE_SMA)
                continue
            }
            // 차트 거름망(ADR-0024 1절). 사는 것을 줄이기만 하고 수량과 지정가는 그대로다.
            var chart: ChartFilterReading? = null
            if (rule.chartFilter.enabled) {
                when (val checked = ChartFilterService.check(rule.chartFilter, snap.lastPrice, snap.candles)) {
                    is ChartFilterResult.Rejected -> {
                        reject(checked.reason)
                        continue
                    }
                    is ChartFilterResult.Passed -> chart = checked.reading
                }
            }

            val halved = isHalved(rules, inputs, judgment.market, now)
            val factor = if (halved) rules.sizing.nasdaqHalving.factor else BigDecimal.ONE
            val fx = snapshot.fx(snap.market)
            if (fx == null) { // 환율을 모르면 금액을 정할 수 없으므로 진입하지 않는다
                reject(Rejection.NO_FX)
                continue
            }
            val limit =
                snap.lastPrice
                    .multiply(BigDecimal.ONE.add(rules.pricing.buyOffsetPct.divide(HUNDRED, MathContext.DECIMAL64)))
                    .roundTo(snap.market, RoundingMode.UP)
            // 일봉이 모자라 계획할 수 없으면 진입하지 않는다.
            val planned =
                if (rules.judgmentPlansLevels) {
                    LevelPlannerService.planFromCandles(rules.levelExits, snap.market, limit, snap.candles)
                } else {
                    null
                }
            if (rules.judgmentPlansLevels && planned == null) {
                reject(Rejection.NO_LEVEL_DATA)
                continue
            }
            val targetKrw = rules.sizing.targetAmountKrw.multiply(factor)
            val qty =
                if (planned != null) {
                    LevelPlannerService.quantity(rules.levelExits, limits, planned.first, fx, factor)
                } else {
                    targetKrw.divide(limit.multiply(fx), 0, RoundingMode.DOWN).toInt()
                }
            if (qty < 1) {
                reject(Rejection.TOO_SMALL)
                continue
            }

            val values =
                sortedMapOf(
                    "modelId" to judgment.modelId,
                    "probability" to judgment.probability.toPlainString(),
                    "minProbability" to rule.minProbability.toPlainString(),
                    "decidedAt" to judgment.decidedAt.toString(),
                    "lastPrice" to snap.lastPrice.toPlainString(),
                    "lastClose" to lastClose.toPlainString(),
                    "sma${rule.smaDays}" to sma.setScale(4, RoundingMode.HALF_UP).toPlainString(),
                    "targetKrw" to targetKrw.toPlainString(),
                    "sizingFactor" to factor.toPlainString(),
                    "fx" to fx.toPlainString(),
                    "ruleSetVersion" to rules.version,
                )
            if (planned != null) {
                values[PlanKeys.PATH] = "judgment"
                putPlan(values, rules, ExitPolicy.LEVEL, planned.first, planned.second, rules.exit.maxHoldingTradingDays)
            }
            if (chart != null) putChart(values, rule.chartFilter, chart)
            out +=
                OrderIntent(
                    book = PaperBook.RULES,
                    ruleId = rule.id,
                    kind = OrderKind.ENTRY,
                    symbol = symbol,
                    market = snap.market,
                    side = Side.BUY,
                    quantity = qty,
                    limitPrice = limit,
                    lastPrice = snap.lastPrice,
                    notionalKrw = notional(qty, limit, fx),
                    snapshot = InputSnapshot(at = now, values = values, judgmentIds = listOf(judgment.id)),
                )
        }
        return out
    }

    private fun breakoutEntries(
        rules: RuleSet,
        limits: TradingLimits,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
        taken: Set<Symbol>,
        rejections: MutableMap<String, Int>,
    ): List<OrderIntent> {
        val rule = rules.breakout
        val signals =
            inputs.breakouts
                .distinctBy { it.market to it.symbol }
                .sortedWith(compareByDescending<BreakoutHit> { it.volumeRatio }.thenBy { it.symbol.value })
                .map { hit ->
                    PriceSignal(
                        symbol = hit.symbol,
                        market = hit.market,
                        id = hit.id,
                        atr = hit.atr,
                        plan = { limit ->
                            LevelPlannerService.breakoutPlan(rules.levelExits, rule, hit, limit)?.let { Planned(it, null) }
                                ?: Planned(null, Rejection.NO_ROOM)
                        },
                        values =
                            mapOf(
                                PlanKeys.PATH to "breakout",
                                PlanKeys.BAR_DATE to hit.barDate.toString(),
                                "breakoutKind" to hit.kind.name,
                                "levelPrice" to hit.levelPrice.fmt(),
                                "touches" to hit.touches.toString(),
                                "barClose" to hit.close.fmt(),
                                "volumeRatio" to hit.volumeRatio.fmt(),
                                "sma${rule.smaDays}" to hit.sma.fmt(),
                                "minTouches" to rule.minTouches.toString(),
                                "breakoutAtr" to rule.breakoutAtr.toPlainString(),
                                "minVolumeRatio" to rule.minVolumeRatio.toPlainString(),
                                "minRewardRisk" to rule.minRewardRisk.toPlainString(),
                            ),
                    )
                }
        val path =
            PriceSignalPath(rule.id, rule.exitPolicy, rule.maxHoldingTradingDays, Rejection.TAKEN_BY_OTHER_PATH, Rejection.BREAKOUT_USED)
        return priceSignalEntries(rules, limits, snapshot, inputs, portfolio, now, taken, rejections, path, signals)
    }

    /** ADR-0033, 0035 2단계. */
    private fun pullbackEntries(
        rules: RuleSet,
        limits: TradingLimits,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
        taken: Set<Symbol>,
        rejections: MutableMap<String, Int>,
    ): List<OrderIntent> {
        val rule = rules.pullback
        val signals =
            inputs.pullbacks
                .distinctBy { it.market to it.symbol }
                .sortedWith(compareByDescending<PullbackHit> { it.pullbackAtr }.thenBy { it.symbol.value })
                .map { hit ->
                    PriceSignal(
                        symbol = hit.symbol,
                        market = hit.market,
                        id = hit.id,
                        atr = hit.atr,
                        plan = { limit ->
                            when {
                                limit <= BigDecimal.valueOf(hit.pullbackLow) -> Planned(null, Rejection.BELOW_PULLBACK_LOW)
                                else ->
                                    LevelPlannerService.pullbackPlan(rules.levelExits, rule, hit, limit)?.let { Planned(it, null) }
                                        ?: Planned(null, Rejection.NO_ROOM)
                            }
                        },
                        values =
                            mapOf(
                                PlanKeys.PATH to "pullback",
                                PlanKeys.BAR_DATE to hit.barDate.toString(),
                                "barClose" to hit.close.fmt(),
                                "peakClose" to hit.peakClose.fmt(),
                                "pullbackLowClose" to hit.pullbackLowClose.fmt(),
                                "pullbackLow" to hit.pullbackLow.fmt(),
                                "pullbackAtr" to hit.pullbackAtr.fmt(),
                                "sma${rule.trendSmaDays}" to hit.trendSma.fmt(),
                                "sma${rule.pullbackSmaDays}" to hit.pullbackSma.fmt(),
                                "sma${rule.resumeSmaDays}" to hit.resumeSma.fmt(),
                                "minPullbackAtr" to rule.minPullbackAtr.toPlainString(),
                                "touchAtr" to rule.touchAtr.toPlainString(),
                                "minRewardRisk" to rule.minRewardRisk.toPlainString(),
                            ),
                    )
                }
        val path =
            PriceSignalPath(rule.id, rule.exitPolicy, rule.maxHoldingTradingDays, Rejection.TAKEN_BY_EARLIER_PATH, Rejection.PULLBACK_USED)
        return priceSignalEntries(rules, limits, snapshot, inputs, portfolio, now, taken, rejections, path, signals)
    }

    /** ADR-0024 2절, 백테스트 전용. 운영 엔진의 순환은 RuleInputs.rebounds를 채우지 않는다. */
    private fun reboundEntries(
        rules: RuleSet,
        limits: TradingLimits,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
        taken: Set<Symbol>,
        rejections: MutableMap<String, Int>,
    ): List<OrderIntent> {
        val rule = rules.rebound
        val signals =
            inputs.rebounds
                .distinctBy { it.market to it.symbol }
                .sortedWith(compareByDescending<ReboundHit> { it.drawdownAtr }.thenBy { it.symbol.value })
                .map { hit ->
                    PriceSignal(
                        symbol = hit.symbol,
                        market = hit.market,
                        id = hit.id,
                        atr = hit.atr,
                        plan = { limit ->
                            LevelPlannerService.reboundPlan(rules.levelExits, hit, limit)?.let { Planned(it, null) }
                                ?: Planned(null, Rejection.BELOW_REBOUND_LOW)
                        },
                        values =
                            mapOf(
                                PlanKeys.PATH to "rebound",
                                PlanKeys.BAR_DATE to hit.barDate.toString(),
                                "barClose" to hit.close.fmt(),
                                "peakClose" to hit.peakClose.fmt(),
                                "troughClose" to hit.troughClose.fmt(),
                                "swingLow" to hit.swingLow.fmt(),
                                "drawdownAtr" to hit.drawdownAtr.fmt(),
                                "bounceAtr" to hit.bounceAtr.fmt(),
                                "sma${rule.smaDays}" to hit.sma.fmt(),
                                "lookbackBars" to rule.lookbackBars.toString(),
                                "minDrawdownAtr" to rule.minDrawdownAtr.toPlainString(),
                                "minBounceAtr" to rule.minBounceAtr.toPlainString(),
                            ),
                    )
                }
        val path =
            PriceSignalPath(rule.id, rule.exitPolicy, rule.maxHoldingTradingDays, Rejection.TAKEN_BY_EARLIER_PATH, Rejection.REBOUND_USED)
        return priceSignalEntries(rules, limits, snapshot, inputs, portfolio, now, taken, rejections, path, signals)
    }

    private class PriceSignalPath(
        val ruleId: String,
        val exitPolicy: ExitPolicy,
        val maxHoldingTradingDays: Int,
        val takenReason: String,
        val usedReason: String,
    )

    private class Planned(
        val plan: LevelPlan?,
        val rejection: String?,
    )

    private class PriceSignal(
        val symbol: Symbol,
        val market: Market,
        val id: String,
        val atr: Double,
        val plan: (limit: BigDecimal) -> Planned,
        val values: Map<String, String>,
    )

    /** 다른 경로와 같은 한도 검사, 비상 정지, 단일 주문 게이트를 지난다. */
    private fun priceSignalEntries(
        rules: RuleSet,
        limits: TradingLimits,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
        taken: Set<Symbol>,
        rejections: MutableMap<String, Int>,
        path: PriceSignalPath,
        signals: List<PriceSignal>,
    ): List<OrderIntent> {
        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
        val out = mutableListOf<OrderIntent>()
        for (signal in signals) {
            val symbol = signal.symbol
            val market = signal.market
            if (symbol in taken) {
                reject(path.takenReason)
                continue
            }
            if (symbol !in snapshot.entryCandidates) {
                reject(Rejection.NOT_CANDIDATE)
                continue
            }
            val snap = snapshot.symbols[symbol]
            if (snap == null) {
                reject(Rejection.NO_QUOTE)
                continue
            }
            if (snap.market != market) {
                reject(Rejection.MARKET_MISMATCH)
                continue
            }
            if (portfolio.position(market, symbol) != null ||
                portfolio.hasOpenBuy(market, symbol) ||
                portfolio.hasOpenSell(market, symbol) ||
                portfolio.isUnresolved(market, symbol)
            ) {
                reject(Rejection.ALREADY_HELD_OR_OPEN)
                continue
            }
            if (signal.id in portfolio.usedBreakoutHitIds) {
                reject(path.usedReason)
                continue
            }
            if (snap.lastPriceAt.isAfter(now) || Duration.between(snap.lastPriceAt, now) > rules.staleness) {
                reject(Rejection.STALE_QUOTE)
                continue
            }
            val fx = snapshot.fx(market)
            if (fx == null) {
                reject(Rejection.NO_FX)
                continue
            }
            val factor = if (isHalved(rules, inputs, market, now)) rules.sizing.nasdaqHalving.factor else BigDecimal.ONE
            val limit = entryLimitPrice(rules, market, snap.lastPrice)
            val planned = signal.plan(limit)
            val plan = planned.plan
            if (plan == null) {
                reject(planned.rejection ?: Rejection.NO_LEVEL_DATA)
                continue
            }
            val targetKrw = rules.sizing.targetAmountKrw.multiply(factor)
            val qty =
                if (path.exitPolicy == ExitPolicy.LEVEL) {
                    LevelPlannerService.quantity(rules.levelExits, limits, plan, fx, factor)
                } else {
                    targetKrw.divide(limit.multiply(fx), 0, RoundingMode.DOWN).toInt()
                }
            if (qty < 1) {
                reject(Rejection.TOO_SMALL)
                continue
            }
            val values =
                sortedMapOf(
                    PlanKeys.HIT_ID to signal.id,
                    "lastPrice" to snap.lastPrice.toPlainString(),
                    "targetKrw" to targetKrw.toPlainString(),
                    "sizingFactor" to factor.toPlainString(),
                    "fx" to fx.toPlainString(),
                    "ruleSetVersion" to rules.version,
                )
            values.putAll(signal.values)
            putPlan(values, rules, path.exitPolicy, plan, signal.atr, path.maxHoldingTradingDays)
            out +=
                OrderIntent(
                    book = PaperBook.RULES,
                    ruleId = path.ruleId,
                    kind = OrderKind.ENTRY,
                    symbol = symbol,
                    market = market,
                    side = Side.BUY,
                    quantity = qty,
                    limitPrice = limit,
                    lastPrice = snap.lastPrice,
                    notionalKrw = notional(qty, limit, fx),
                    snapshot = InputSnapshot(at = now, values = values),
                )
        }
        return out
    }

    /** 의견 경로(C)의 진입(ADR-0021 10절). 의견은 종목만 정하고, 수량·한도·비상 정지·주문 게이트는 다른 경로와 같다. */
    private fun opinionEntries(
        rules: RuleSet,
        limits: TradingLimits,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
        taken: Set<Symbol>,
        rejections: MutableMap<String, Int>,
        moods: MutableMap<Market, MoodDecision>,
    ): List<OrderIntent> {
        fun reject(reason: String) {
            rejections[reason] = (rejections[reason] ?: 0) + 1
        }
        val rule = rules.opinion
        val out = mutableListOf<OrderIntent>()
        for (op in inputs.opinions.distinctBy { it.market to it.symbol }) {
            val symbol = op.symbol
            val market = op.market
            // 방어: 앞 단계가 거른 것만 와야 하지만, 걸러지지 않은 의견이 와도 사지 않는다.
            if (op.modelId != rule.model ||
                op.promptVersion != rule.promptVersion ||
                op.action != OpinionAction.BUY ||
                op.withheld ||
                op.late ||
                op.probability < rule.minProbability
            ) {
                reject(Rejection.OPINION_NOT_USABLE)
                continue
            }
            // 의견에 저장된 기준값이 진입 확률 기준보다 높으면 판단 보류였을 의견을 사게 되므로 진입하지 않는다.
            if (RuleSetValidatorService.opinionThresholdProblem(rules, op.threshold) != null) {
                reject(Rejection.OPINION_THRESHOLD)
                continue
            }
            if (symbol in taken) {
                reject(Rejection.TAKEN_BY_EARLIER_PATH)
                continue
            }
            if (symbol !in snapshot.entryCandidates) {
                reject(Rejection.NOT_CANDIDATE)
                continue
            }
            val snap = snapshot.symbols[symbol]
            if (snap == null) {
                reject(Rejection.NO_QUOTE)
                continue
            }
            if (snap.market != market) {
                reject(Rejection.MARKET_MISMATCH)
                continue
            }
            val gate = MoodGatePolicyService.decide(rules.moodGate, rule.id, market, inputs.moods, now)
            if (gate.applied) moods.putIfAbsent(market, gate)
            if (gate.blocked) {
                reject(gate.reason!!)
                continue
            }
            if (portfolio.position(market, symbol) != null ||
                portfolio.hasOpenBuy(market, symbol) ||
                portfolio.hasOpenSell(market, symbol) ||
                portfolio.isUnresolved(market, symbol)
            ) {
                reject(Rejection.ALREADY_HELD_OR_OPEN)
                continue
            }
            if (op.id in portfolio.usedOpinionIds) {
                reject(Rejection.OPINION_USED)
                continue
            }
            if (snap.lastPriceAt.isAfter(now) || Duration.between(snap.lastPriceAt, now) > rules.staleness) {
                reject(Rejection.STALE_QUOTE)
                continue
            }
            if (snap.closes.size < rule.smaDays) {
                reject(Rejection.SHORT_HISTORY)
                continue
            }
            val sma =
                snap.closes
                    .takeLast(rule.smaDays)
                    .fold(BigDecimal.ZERO) { a, c -> a.add(c.close) }
                    .divide(BigDecimal(rule.smaDays), MathContext.DECIMAL64)
            val lastClose = snap.closes.last().close
            if (lastClose <= sma) {
                reject(Rejection.NOT_ABOVE_SMA)
                continue
            }
            val fx = snapshot.fx(market)
            if (fx == null) {
                reject(Rejection.NO_FX)
                continue
            }
            // 분위기 배수는 늘리지 않는다. 나스닥 반감과 함께 켜는 설정은 시작할 때 거절된다(RuleSetValidatorService).
            val factor =
                if (gate.applied) {
                    gate.factor
                } else if (isHalved(rules, inputs, market, now)) {
                    rules.sizing.nasdaqHalving.factor
                } else {
                    BigDecimal.ONE
                }
            val limit =
                snap.lastPrice
                    .multiply(BigDecimal.ONE.add(rules.pricing.buyOffsetPct.divide(HUNDRED, MathContext.DECIMAL64)))
                    .roundTo(market, RoundingMode.UP)
            val planned =
                if (rules.opinionNeedsCandles) {
                    LevelPlannerService.planFromCandles(
                        rules.levelExits,
                        market,
                        limit,
                        snap.candles,
                    )
                } else {
                    null
                }
            if (rules.opinionNeedsCandles && planned == null) {
                reject(Rejection.NO_LEVEL_DATA)
                continue
            }
            val targetKrw = rules.sizing.targetAmountKrw.multiply(factor)
            val qty =
                if (planned != null) {
                    LevelPlannerService.quantity(rules.levelExits, limits, planned.first, fx, factor)
                } else {
                    targetKrw.divide(limit.multiply(fx), 0, RoundingMode.DOWN).toInt()
                }
            if (qty < 1) {
                reject(Rejection.TOO_SMALL)
                continue
            }
            val mood = gate.mood
            val values =
                sortedMapOf(
                    PlanKeys.PATH to "opinion",
                    PlanKeys.OPINION_ID to op.id,
                    "opinionModelId" to op.modelId,
                    "opinionProbability" to op.probability.toPlainString(),
                    "opinionPromptVersion" to op.promptVersion,
                    "opinionTriggerClusterId" to (op.triggerClusterId ?: ""),
                    "opinionDecidedAt" to op.decidedAt.toString(),
                    "minProbability" to rule.minProbability.toPlainString(),
                    "moodMessageId" to (mood?.id ?: ""),
                    "moodState" to (mood?.state?.name ?: if (gate.applied) "UNAVAILABLE" else "NOT_GATED"),
                    "moodSessionDate" to (mood?.sessionDate?.toString() ?: ""),
                    "moodFactor" to factor.toPlainString(),
                    "lastPrice" to snap.lastPrice.toPlainString(),
                    "lastClose" to lastClose.toPlainString(),
                    "sma${rule.smaDays}" to sma.setScale(4, RoundingMode.HALF_UP).toPlainString(),
                    "targetKrw" to targetKrw.toPlainString(),
                    "sizingFactor" to factor.toPlainString(),
                    "fx" to fx.toPlainString(),
                    "ruleSetVersion" to rules.version,
                )
            if (planned != null) putPlan(values, rules, ExitPolicy.LEVEL, planned.first, planned.second, rules.exit.maxHoldingTradingDays)
            out +=
                OrderIntent(
                    book = PaperBook.RULES,
                    ruleId = rule.id,
                    kind = OrderKind.ENTRY,
                    symbol = symbol,
                    market = market,
                    side = Side.BUY,
                    quantity = qty,
                    limitPrice = limit,
                    lastPrice = snap.lastPrice,
                    notionalKrw = notional(qty, limit, fx),
                    snapshot = InputSnapshot(at = now, values = values, agentMessageIds = listOfNotNull(op.id, mood?.id)),
                )
        }
        return out
    }

    /** LEVEL이면 이 값이 보유 종목의 계획이 되고, FIXED면 level* 이름으로 참고용으로만 남는다. */
    private fun putPlan(
        values: MutableMap<String, String>,
        rules: RuleSet,
        policy: ExitPolicy,
        plan: LevelPlan,
        atr: Double,
        maxHolding: Int?,
    ) {
        val on = policy == ExitPolicy.LEVEL
        values[PlanKeys.EXIT_POLICY] = if (on) ExitPolicy.LEVEL.name else ExitPolicy.FIXED.name
        values[if (on) PlanKeys.STOP_PRICE else "levelStop"] = plan.stop.toPlainString()
        values[if (on) PlanKeys.TARGET_PRICE else "levelTarget"] = plan.target.toPlainString()
        values[PlanKeys.ATR] = atr.fmt()
        plan.supportUsed?.let { values["support"] = it.toPlainString() }
        plan.resistanceUsed?.let { values["resistance"] = it.toPlainString() }
        plan.rewardRisk?.let { values["rewardRisk"] = it.setScale(2, RoundingMode.HALF_UP).toPlainString() }
        if (on) values["riskBudgetKrw"] = rules.levelExits.riskBudgetKrw.toPlainString()
        maxHolding?.let { values[PlanKeys.MAX_HOLDING] = it.toString() }
    }

    /** 기록일 뿐이고 보유 종목의 청산 정책을 바꾸지 않는다. 그래서 이름이 PlanKeys와 겹치지 않게 chart로 시작한다. */
    private fun putChart(
        values: MutableMap<String, String>,
        rule: ChartFilterRule,
        reading: ChartFilterReading,
    ) {
        values["chartFilter"] = "on"
        values["chartAtr"] = reading.atr.fmt()
        values["chartResistance"] = reading.resistance?.fmt() ?: "none"
        values["chartRoomAtr"] = reading.roomAtr?.fmt() ?: "none"
        values["chartMinRoomAtr"] = rule.minRoomAtr.toPlainString()
        values["chartFallingTrendline"] = (reading.fallingTrendline != null).toString()
        reading.fallingTrendline?.let {
            values["chartTrendlinePrice"] = it.fmt()
            values["chartBelowFallingTrendline"] = reading.belowFallingTrendline.toString()
        }
        values["chartRejectBelowFallingTrendline"] = rule.rejectBelowFallingTrendline.toString()
    }

    private fun Double.fmt(): String = BigDecimal.valueOf(this).setScale(4, RoundingMode.HALF_UP).toPlainString()

    /** 판정이 아니라 가격만 쓰는 변형의 가짜 입력이다. */
    private fun priceOnlyCandidates(
        snapshot: MarketSnapshot,
        now: Instant,
    ): List<JudgmentInput> =
        (snapshot.entryCandidates - snapshot.breakoutSymbols)
            .sortedBy { it.value }
            .mapNotNull { symbol ->
                val snap = snapshot.symbols[symbol] ?: return@mapNotNull null
                JudgmentInput(
                    id = "price-only:${symbol.value}:${MarketSessions.tradingDateOf(snap.market, now)}",
                    symbol = symbol,
                    market = snap.market,
                    direction = JudgmentDirection.POSITIVE,
                    probability = BigDecimal.ONE,
                    modelId = "price-only",
                    decidedAt = now,
                    withheld = false,
                    late = false,
                    backfill = false,
                    actionable = true,
                )
            }

    private fun isHalved(
        rules: RuleSet,
        inputs: RuleInputs,
        market: Market,
        now: Instant,
    ): Boolean {
        val h = rules.sizing.nasdaqHalving
        val reading = inputs.nasdaqChangePct ?: return false
        if (!h.enabled || market != Market.KR) return false
        if (reading.observedAt.isAfter(now) || Duration.between(reading.observedAt, now) > rules.indicatorStaleness) return false
        return reading.value < h.thresholdPct
    }

    /** 진입한 날은 세지 않고, 끝난 일봉과 오늘을 센다. */
    fun tradingDaysHeld(
        position: Position,
        snap: SymbolSnapshot,
        now: Instant,
    ): Int {
        val today = MarketSessions.tradingDateOf(position.market, now)
        val entryDate = position.openedOn()
        if (!today.isAfter(entryDate)) return 0
        return snap.closes.count { it.date.isAfter(entryDate) && it.date.isBefore(today) } + 1
    }

    private fun notional(
        qty: Int,
        price: BigDecimal,
        fx: BigDecimal,
    ): BigDecimal = price.multiply(BigDecimal(qty)).multiply(fx)
}

/** 호가 단위 규칙은 infra가 더한다. */
internal fun BigDecimal.roundTo(
    market: Market,
    mode: RoundingMode,
): BigDecimal = setScale(if (market == Market.KR) 0 else 2, mode)
