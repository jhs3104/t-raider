package com.traid.trading.command.domain

import com.traid.common.Market
import com.traid.common.MarketSessions
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant

/**
 * 규칙 평가. 입력만 보고 주문 의도를 돌려주는 순수 함수다. 운영 엔진과 백테스트가 같은 코드를 쓴다.
 * AI는 판단 재료(판정)만 준다. 주문은 여기 규칙이 정한다 (ADR-0005).
 */
object RuleEvaluator {
    const val STOP_LOSS = "exit.stop_loss"
    const val TAKE_PROFIT = "exit.take_profit"
    const val NEGATIVE_JUDGMENT = "exit.negative_judgment"
    const val MAX_HOLDING = "exit.max_holding"
    const val PROTECTIVE = "protective.stop_loss"

    private val HUNDRED = BigDecimal(100)

    /** 평가 결과: 주문 의도와, 진입을 하지 못한 후보의 사유별 건수. */
    data class Evaluation(
        val intents: List<OrderIntent>,
        val entryRejections: Map<String, Int>,
    )

    fun evaluate(
        rules: RuleSet,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
    ): List<OrderIntent> = evaluateDetailed(rules, snapshot, inputs, portfolio, now).intents

    fun evaluateDetailed(
        rules: RuleSet,
        snapshot: MarketSnapshot,
        inputs: RuleInputs,
        portfolio: Portfolio,
        now: Instant,
    ): Evaluation {
        val usable = usableJudgments(rules, inputs, now)
        val rejections = linkedMapOf<String, Int>()
        // 청산과 보호 주문은 시세만으로 돈다. 판정이 낡았으면 판정에 기대는 청산만 조용히 빠진다.
        val out = exits(rules, snapshot, usable, portfolio, now) + entries(rules, snapshot, inputs, usable, portfolio, now, rejections)
        return Evaluation(out, rejections)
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
        position.avgCost
            .multiply(BigDecimal.ONE.add(rules.exit.stopLossPct.divide(HUNDRED, MathContext.DECIMAL64)))
            .roundTo(position.market, RoundingMode.DOWN)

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
            ruleId = PROTECTIVE,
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
                    ),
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
                                SymbolForm.same(position.market, it.symbol, position.symbol) &&
                                    it.direction == JudgmentDirection.NEGATIVE &&
                                    it.probability >= min &&
                                    it.decidedAt.isAfter(position.openedAt)
                            }.sortedWith(compareByDescending<JudgmentInput> { it.probability }.thenBy { it.id })
                    }.orEmpty()

            val fired = mutableListOf<String>()
            if (returnPct <= rules.exit.stopLossPct) fired += STOP_LOSS
            if (negative.isNotEmpty()) fired += NEGATIVE_JUDGMENT
            if (rules.exit.takeProfitPct != null && returnPct >= rules.exit.takeProfitPct) fired += TAKE_PROFIT
            if (rules.exit.maxHoldingTradingDays != null && heldDays >= rules.exit.maxHoldingTradingDays) fired += MAX_HOLDING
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
            rules.exit.takeProfitPct?.let { values["takeProfitPct"] = it.toPlainString() }
            rules.exit.maxHoldingTradingDays?.let { values["maxHoldingTradingDays"] = it.toString() }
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

    private fun entries(
        rules: RuleSet,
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
            if (symbol !in snapshot.entryCandidates) {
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
            val targetKrw = rules.sizing.targetAmountKrw.multiply(factor)
            val qty = targetKrw.divide(limit.multiply(fx), 0, RoundingMode.DOWN).toInt()
            if (qty < 1) {
                reject(Rejection.TOO_SMALL)
                continue
            }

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
                    snapshot =
                        InputSnapshot(
                            at = now,
                            values =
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
                                ),
                            judgmentIds = listOf(judgment.id),
                        ),
                )
        }
        return out
    }

    /** 가격만 쓰는 변형의 진입 후보: 후보 종목마다 하루 한 번만 나오는 가짜 입력. 판정이 아니다. */
    private fun priceOnlyCandidates(
        snapshot: MarketSnapshot,
        now: Instant,
    ): List<JudgmentInput> =
        snapshot.entryCandidates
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
