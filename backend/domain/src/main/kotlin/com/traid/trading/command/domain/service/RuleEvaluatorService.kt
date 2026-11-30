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
import com.traid.trading.command.domain.vo.MoodDecision
import com.traid.trading.command.domain.vo.OpinionAction
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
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

/**
 * 규칙 평가. 입력만 보고 주문 의도를 돌려주는 순수 함수다. 운영 엔진과 백테스트가 같은 코드를 쓴다.
 * AI는 판단 재료(판정)만 준다. 주문은 여기 규칙이 정한다 (ADR-0005).
 */
object RuleEvaluatorService {
    const val STOP_LOSS = "exit.stop_loss"
    const val TAKE_PROFIT = "exit.take_profit"
    const val NEGATIVE_JUDGMENT = "exit.negative_judgment"
    const val MAX_HOLDING = "exit.max_holding"
    const val PROTECTIVE = "protective.stop_loss"

    /** 지지선 손절·추적 손절·저항선 목표 (ADR-0020). 추적이 시작된 뒤의 손절은 TRAILING_STOP으로 따로 센다. */
    const val LEVEL_STOP = "exit.level_stop"
    const val TRAILING_STOP = "exit.trailing_stop"
    const val LEVEL_TARGET = "exit.level_target"

    /** 새 정책(LEVEL) 종목의 보호 주문 규칙 ID. 옛 종목의 [PROTECTIVE]와 갈라서 정책마다 성적을 따로 잰다. */
    const val PROTECTIVE_LEVEL = "protective.level_stop"
    const val PROTECTIVE_TRAILING = "protective.trailing_stop"

    private val HUNDRED = BigDecimal(100)

    /** 평가 결과: 주문 의도와, 진입을 하지 못한 후보의 사유별 건수. */
    data class Evaluation(
        val intents: List<OrderIntent>,
        /** 판정 경로(A)의 탈락 사유. */
        val entryRejections: Map<String, Int>,
        /** 돌파 경로(B)의 주문 단계 탈락 사유. 훑을 때의 탈락은 스캐너가 센다. */
        val breakoutRejections: Map<String, Int> = emptyMap(),
        /** 의견 경로(C)의 탈락 사유(분위기 관문 포함). */
        val opinionRejections: Map<String, Int> = emptyMap(),
        /** 의견 경로(C)가 본 분위기 관문 결과(시장별). 관문이 꺼져 있으면 비어 있다. */
        val moodDecisions: Map<Market, MoodDecision> = emptyMap(),
        /** 반등 경로(백테스트 전용)의 주문 단계 탈락 사유. 운영 엔진에서는 늘 비어 있다. */
        val reboundRejections: Map<String, Int> = emptyMap(),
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
        /** 수량을 종목당 한도에 맞출 때 쓴다(지지선 손절 정책). 한도 검사는 주문 게이트가 따로 한다. */
        limits: TradingLimits = TradingLimits(),
    ): Evaluation {
        val usable = usableJudgments(rules, inputs, now)
        val rejections = linkedMapOf<String, Int>()
        val breakoutRejections = linkedMapOf<String, Int>()
        val opinionRejections = linkedMapOf<String, Int>()
        val moods = linkedMapOf<Market, MoodDecision>()
        val reboundRejections = linkedMapOf<String, Int>()
        // 청산과 보호 주문은 시세만으로 돈다. 판정이 낡았으면 판정에 기대는 청산만 조용히 빠진다.
        // 청산과 보호 주문은 에이전트 메시지(의견, 분위기)를 읽지 않는다(ADR-0021 13절).
        val out =
            exits(rules, snapshot, usable, portfolio, now) +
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
                )
        return Evaluation(out, rejections, breakoutRejections, opinionRejections, moods, reboundRejections)
    }

    /** 시점 기준 입력: 주 판정자의 매매 가능 판정 중 now 이전이고 기준 시간보다 낡지 않은 것. */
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

    /** 매매에 쓸 수 있는 판정의 종류: 주 판정자, 판단 보류·늦은 판정·소급이 아니고 매매 가능 판정. 시점은 따지지 않는다. */
    fun tradable(
        rules: RuleSet,
        j: JudgmentInput,
    ): Boolean = j.modelId == rules.primaryModel && !j.withheld && !j.late && !j.backfill && j.actionable

    /** 진입 조건을 채운 판정: [tradable]이고 호재이며 확률이 진입 기준 이상. 진입 후보와 백테스트 대상 선정이 같은 정의를 쓴다. */
    fun entryQualifying(
        rules: RuleSet,
        j: JudgmentInput,
    ): Boolean = tradable(rules, j) && j.direction == JudgmentDirection.POSITIVE && j.probability >= rules.entry.minProbability

    fun protectiveOrderPrice(
        rules: RuleSet,
        position: Position,
    ): BigDecimal =
        // 새로 연 종목(LEVEL)은 자기 손절 가격을 따른다. 그 밖의 종목은 옛 고정 규칙이고 다시 계획하지 않는다.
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

    /** 살아 있는 보호 주문 하나(제출했거나 응답을 모르는 상태). */
    data class LiveProtective(
        val id: OrderId,
        val unknown: Boolean,
        val limitPrice: BigDecimal,
    )

    /** 보호 주문을 어떻게 할지. 응용은 이 결과를 실행만 한다. */
    sealed interface ProtectiveAction {
        /** 그대로 둔다. [cancel]은 겹쳐서 살아 있는 여분의 보호 주문(가장 높은 발동 가격 하나만 남긴다). */
        data class Keep(
            val cancel: List<OrderId> = emptyList(),
        ) : ProtectiveAction

        /** 살아 있는 보호 주문이 없다: 새로 낸다. */
        data object Place : ProtectiveAction

        /** 손절이 올랐다: 새 주문을 먼저 내고, 받아들여진 뒤에만 [cancel]을 취소한다. */
        data class Replace(
            val cancel: List<OrderId>,
        ) : ProtectiveAction
    }

    /**
     * 보호 주문 정책. 옛 종목(FIXED)은 다시 계획하지 않는다. 응답을 모르는(UNKNOWN) 주문이 있으면 대사가 풀 때까지 아무것도 하지 않는다.
     * LEVEL 종목은 살아 있는 주문 가운데 손절 가격 이상인 것이 있으면 그대로 두고(나머지 여분은 취소), 모두 낮으면 교체한다.
     */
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

    /** 보유 종목의 손절 보호 주문 의도. 발동 가격은 [protectiveOrderPrice]다. */
    fun protectiveOrder(
        rules: RuleSet,
        position: Position,
        lastPrice: BigDecimal,
        /** 환율. 보호 주문(매도)은 환율을 몰라도 낼 수 있으므로 null을 받는다. */
        fx: BigDecimal?,
        now: Instant,
    ): OrderIntent {
        val stop = protectiveOrderPrice(rules, position)
        return OrderIntent(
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
        portfolio: Portfolio,
        now: Instant,
    ): List<OrderIntent> {
        val out = mutableListOf<OrderIntent>()
        for (position in portfolio.positions.sortedBy { it.symbol.value }) {
            val snap = snapshot.symbols[position.symbol] ?: continue
            // 청산 주문과 대사 대상은 보유 행의 코드로 만들어지므로 정확히 같은 코드로 본다(다른 모양의 옛 행이 가리지 않게).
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

            // 이 종목의 청산 정책은 연 때 정해졌다. 옛 종목(FIXED)은 고정 손절·익절 그대로이고, 새 종목(LEVEL)은 자기 손절·목표를 따른다.
            val level = position.exitPolicy == ExitPolicy.LEVEL && position.stopPrice != null
            val maxHolding = position.maxHoldingTradingDays ?: rules.exit.maxHoldingTradingDays
            val fired = mutableListOf<String>()
            if (level) {
                if (last <= position.stopPrice!!) fired += if (position.trailing) TRAILING_STOP else LEVEL_STOP
            } else if (returnPct <= rules.exit.stopLossPct) {
                fired += STOP_LOSS
            }
            if (negative.isNotEmpty()) fired += NEGATIVE_JUDGMENT
            if (level) {
                if (position.targetPrice != null && last >= position.targetPrice) fired += LEVEL_TARGET
            } else if (rules.exit.takeProfitPct != null && returnPct >= rules.exit.takeProfitPct) {
                fired += TAKE_PROFIT
            }
            if (maxHolding != null && heldDays >= maxHolding) fired += MAX_HOLDING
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
            out +=
                OrderIntent(
                    ruleId = ruleId,
                    kind = OrderKind.EXIT,
                    symbol = position.symbol,
                    market = position.market,
                    side = Side.SELL,
                    quantity = position.quantity,
                    limitPrice = limit,
                    lastPrice = last,
                    notionalKrw = snapshot.fx(position.market)?.let { notional(position.quantity, limit, it) },
                    snapshot = InputSnapshot(now, values, negative.map { it.id }),
                )
        }
        return out
    }

    /**
     * 진입. 경로 A(판정)의 후보를 확률 순으로, 그다음 경로 B(돌파)의 후보를 거래량 비율 순으로, 마지막으로 경로 C(의견)를 낸다. 모든 경로가 같은 한도와 주문 게이트를 쓴다.
     * 반등 경로(백테스트 전용)는 신호가 들어왔을 때만 돌파 경로 뒤에 낸다.
     */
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
    ): List<OrderIntent> {
        val out = mutableListOf<OrderIntent>()
        if (rules.entry.enabled) out += judgmentEntries(rules, limits, snapshot, inputs, usable, portfolio, now, rejections)
        if (rules.breakout.enabled) {
            val taken = out.map { it.symbol }.toSet()
            out += breakoutEntries(rules, limits, snapshot, inputs, portfolio, now, taken, breakoutRejections)
        }
        // 반등 경로(백테스트 전용, ADR-0024). 신호는 백테스트만 넣는다: 운영 엔진의 순환은 넣지 않으므로 이 경로로 주문이 나가지 않는다.
        if (rules.rebound.enabled && inputs.rebounds.isNotEmpty()) {
            val taken = out.map { it.symbol }.toSet()
            out += reboundEntries(rules, limits, snapshot, inputs, portfolio, now, taken, reboundRejections)
        }
        // 의견 경로는 맨 뒤다. 한 종목이 여러 경로에 걸리면 앞의 경로만 산다. 가격만 쓰는 변형에서는 꺼진다.
        if (rules.opinion.enabled && !rules.priceOnly) {
            val taken = out.map { it.symbol }.toSet()
            out += opinionEntries(rules, limits, snapshot, inputs, portfolio, now, taken, opinionRejections, moods)
        }
        return out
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
            // 의견 경로만이 후보로 올린 종목은 판정 경로의 후보가 아니다(의견 경로를 켜도 판정 경로가 고르는 종목은 그대로다).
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
            // 차트 거름망 (ADR-0024 1절). 꺼져 있으면(코드 기본값) 아무것도 보지 않는다. 사는 것을 줄이기만 하고 수량과 지정가는 그대로다.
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
            // 판정 경로의 청산 정책(entry.exitPolicy)이 LEVEL이면 일봉으로 손절과 목표를 계획하고 수량을 위험 예산에 맞춘다. 일봉이 모자라면 계획할 수 없으므로 진입하지 않는다. FIXED(출고 기본)면 계획 없이 목표 금액으로 산다.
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

    /** 돌파 경로(B)의 진입. 신호는 마지막 완결된 일봉에서 나온 것이고, 손절과 목표는 지금의 진입가로 다시 계획한다. */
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
                            val plan = LevelPlannerService.plan(rules.levelExits, hit.market, limit, hit.atr, hit.levels)
                            if (LevelPlannerService.hasRoom(plan, rule)) Planned(plan, null) else Planned(null, Rejection.NO_ROOM)
                        },
                        values =
                            mapOf(
                                PlanKeys.PATH to "breakout",
                                "barDate" to hit.barDate.toString(),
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

    /**
     * 반등 경로의 진입 (ADR-0024 2절, 백테스트 전용). 신호는 [RuleInputs.rebounds]로만 들어오고, 운영 엔진의 순환은 그것을 채우지 않는다.
     * 손절의 기준은 반등의 저점이다(저점 - stopAtr x ATR, 진입가의 -minStopPct ~ -maxStopPct% 안). 가격이 저점 이하로 내려와 있으면 사지 않는다.
     * 그다음은 돌파 경로와 같은 주문 단계다(보유·주문 중, 같은 신호 다시 사지 않기, 시세 신선도, 환율, 수량, 계획 기록).
     */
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
                            if (limit <= BigDecimal.valueOf(hit.swingLow)) {
                                Planned(null, Rejection.BELOW_REBOUND_LOW)
                            } else {
                                // 지지선은 반등의 저점 하나만 쓴다. 저항선(목표)은 진입가 위의 선이다.
                                val levels = hit.levels.filter { BigDecimal.valueOf(it) > limit } + hit.swingLow
                                Planned(LevelPlannerService.plan(rules.levelExits, hit.market, limit, hit.atr, levels), null)
                            }
                        },
                        values =
                            mapOf(
                                PlanKeys.PATH to "rebound",
                                "barDate" to hit.barDate.toString(),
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

    /** 가격 신호 경로(돌파, 반등) 하나의 주문 단계 설정. */
    private class PriceSignalPath(
        val ruleId: String,
        val exitPolicy: ExitPolicy,
        val maxHoldingTradingDays: Int,
        val takenReason: String,
        val usedReason: String,
    )

    /** 지금의 진입가로 세운 계획. 계획할 수 없으면 [plan]이 null이고 [rejection]에 사유가 있다. */
    private class Planned(
        val plan: LevelPlan?,
        val rejection: String?,
    )

    /** 마지막 완결된 일봉에서 나온 가격 신호 하나(돌파, 반등)의 주문 단계 입력. */
    private class PriceSignal(
        val symbol: Symbol,
        val market: Market,
        /** 같은 신호로 다시 사지 않는 기준([PlanKeys.HIT_ID]). */
        val id: String,
        val atr: Double,
        val plan: (limit: BigDecimal) -> Planned,
        /** 주문 기록에 남기는 경로별 값. */
        val values: Map<String, String>,
    )

    /** 가격 신호 경로의 공통 주문 단계. 신호는 이미 우선순위대로 줄 세워져 온다. 그다음은 다른 경로와 같은 한도 검사, 비상 정지, 단일 주문 게이트다. */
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
            val limit =
                snap.lastPrice
                    .multiply(BigDecimal.ONE.add(rules.pricing.buyOffsetPct.divide(HUNDRED, MathContext.DECIMAL64)))
                    .roundTo(market, RoundingMode.UP)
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
            // 경로의 청산 정책이 FIXED여도 계획한 손절과 목표는 기록한다(돌파 경로의 손익비 거름망이 쓴 값). 그때 청산은 고정 규칙이 맡는다.
            putPlan(values, rules, path.exitPolicy, plan, signal.atr, path.maxHoldingTradingDays)
            out +=
                OrderIntent(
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

    /**
     * 의견 경로(C)의 진입 (ADR-0021 10절). 후보 의견은 [RuleInputs.opinions](이미 모델·프롬프트 버전·buy·확률·기간으로 거른 것)이다.
     * 의견은 어느 종목인지만 정한다: 분위기 관문, 기술 조건(이동평균), 보유·주문 중 여부, 시세 신선도, 환율, 같은 의견 ID로 다시 사지 않기를
     * 거친 뒤 수량을 정하고, 그다음은 다른 경로와 같은 한도 검사, 비상 정지, 단일 주문 게이트다.
     */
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
            // 방어: 앞 단계(CandidateSelectorService.usableOpinions)가 거른 것만 와야 하지만, 걸러지지 않은 의견이 와도 사지 않는다.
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
            // 실행 중 확인: 의견에 저장된 기준값이 진입 확률 기준보다 높으면(판단 보류였을 의견을 사게 된다) 그 경로의 진입을 하지 않는다.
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
            // 관문이 걸린 경로는 분위기 배수를 쓴다(늘리지 않는다). 관문이 없으면 다른 경로와 같은 선택 규칙(나스닥 반감)을 따른다.
            // 둘을 함께 켜는 설정은 시작할 때 거절된다(RuleSetValidatorService).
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
                    ruleId = rule.id,
                    kind = OrderKind.ENTRY,
                    symbol = symbol,
                    market = market,
                    side = Side.BUY,
                    quantity = qty,
                    limitPrice = limit,
                    lastPrice = snap.lastPrice,
                    notionalKrw = notional(qty, limit, fx),
                    // 판정 ID 목록은 비워 둔다. 의견이 쓴 판정은 의견의 입력 링크로 찾는다.
                    snapshot = InputSnapshot(at = now, values = values, agentMessageIds = listOfNotNull(op.id, mood?.id)),
                )
        }
        return out
    }

    /**
     * 계획한 손절·목표·ATR을 주문 기록에 남긴다. 진입한 경로의 청산 정책([policy])이 LEVEL이면 이 값이 보유 종목의 계획이 되고(체결 때 [PositionBookService]이 옮긴다),
     * FIXED면 `level*` 이름으로 참고용으로만 남고 보유 종목은 옛 고정 규칙(FIXED)을 따른다.
     */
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

    /**
     * 차트 거름망이 본 값을 주문 기록에 남긴다 (ADR-0024 1절). 이름은 모두 `chart`로 시작하고 청산 계획의 이름([PlanKeys])과 겹치지 않는다:
     * 이 값은 기록일 뿐이고 보유 종목의 청산 정책을 바꾸지 않는다.
     */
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

    /** 가격만 쓰는 변형의 진입 후보: 후보 종목마다 하루 한 번만 나오는 가짜 입력. 판정이 아니다. */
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

    /** 보유한 거래일 수. 진입한 날은 세지 않고, 끝난 일봉과 오늘을 센다. */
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

/** 가격 칸 수는 시장별로 둔다(국내 원 단위, 미국 센트). 호가 단위 규칙은 infra가 더한다. */
internal fun BigDecimal.roundTo(
    market: Market,
    mode: RoundingMode,
): BigDecimal = setScale(if (market == Market.KR) 0 else 2, mode)
