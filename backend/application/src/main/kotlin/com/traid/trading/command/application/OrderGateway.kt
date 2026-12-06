package com.traid.trading.command.application

import com.traid.common.Market
import com.traid.trading.command.domain.entity.DailyLedger
import com.traid.trading.command.domain.entity.Order
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.service.LimitCheckService
import com.traid.trading.command.domain.vo.KillLevel
import com.traid.trading.command.domain.vo.LimitDecision
import com.traid.trading.command.domain.vo.OrderIntent
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.RejectReason
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.TradingMode
import org.slf4j.LoggerFactory
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration

sealed interface SubmitOutcome {
    val order: Order

    data class Sent(
        override val order: Order,
    ) : SubmitOutcome

    /** 증권사에는 가지 않았고, 거절 기록은 남는다. */
    data class Refused(
        override val order: Order,
        val reason: RejectReason,
        val detail: String,
    ) : SubmitOutcome

    data class BrokerRejected(
        override val order: Order,
    ) : SubmitOutcome

    /** UNKNOWN으로 두고 대사로 푼다. 다시 보내지 않는다. */
    data class Unknown(
        override val order: Order,
    ) : SubmitOutcome
}

/**
 * 주문이 증권사로 가는 유일한 길이다. 이 클래스만 [Broker.submit]을 부르고, 모든 주문은 비상 정지와 [LimitCheckService]를 거친다.
 * 한도 검사는 호출자가 넘긴 가격을 믿지 않고 주문 순간에 시세와 환율을 새로 받는다.
 * 시세가 없거나 [maxQuoteAge]보다 오래되면 진입은 거절한다. 청산과 보호 주문은 마지막 가격으로 나가되 그 사실을 기록한다.
 */
class OrderGateway(
    private val broker: Broker,
    private val killSwitch: KillSwitch,
    private val orders: OrderRepository,
    private val ledgers: DailyLedgerRepository,
    /** 손실이 있으면 매수는 거절한다. */
    private val pendingFx: PendingFxRepository,
    private val portfolios: PortfolioAssembler,
    private val limits: TradingLimits,
    private val quotes: QuoteSource,
    private val ids: OrderIdGenerator,
    private val clock: Clock,
    val mode: TradingMode = TradingMode.PAPER,
    private val tx: TransactionRunner = TransactionRunner.PassThrough,
    private val maxQuoteAge: Duration = Duration.ofSeconds(60),
    /** 이보다 오래된 환율이면 미국 진입은 거절한다. 청산과 보호 주문은 나가되 기록한다. */
    private val maxFxAge: Duration = Duration.ofSeconds(60),
) {
    private val log = LoggerFactory.getLogger(OrderGateway::class.java)

    fun submit(intent: OrderIntent): SubmitOutcome {
        val now = clock.instant()
        // 한도는 주문의 장부 안에서만 센다. 비상 정지는 장부와 상관없이 건다(ADR-0037).
        val portfolio = portfolios.load(intent.book, now)
        val ledger = ledgers.get(intent.book, DailyLedger.dateOf(now))
        val unsettled = pendingFx.unsettled(intent.book)

        val quote = runCatching { quotes.lastPrice(intent.symbol, intent.market) }.getOrNull()
        val ageSeconds = quote?.let { Duration.between(it.at, now).seconds }
        val quoteFresh = quote != null && Duration.between(quote.at, now) <= maxQuoteAge
        val fxQuote = if (intent.market == Market.US) runCatching { quotes.usdKrwQuote() }.getOrNull() else null
        val fxFresh = intent.market != Market.US || (fxQuote != null && Duration.between(fxQuote.at, now) <= maxFxAge)
        // 환율을 모르면 null로 둔다(1로 채워 원화라고 부르지 않는다). 청산·보호 주문은 나가고 fxMissing이 남는다.
        val fx: BigDecimal? = if (intent.market == Market.US) fxQuote?.price else BigDecimal.ONE
        val checked = intent.copy(lastPrice = quote?.price ?: intent.lastPrice)

        val stale = !quoteFresh || !fxFresh
        val state =
            LimitCheckService
                .stateOf(
                    checked,
                    portfolio,
                    ledger,
                    limits,
                    fx,
                    unsettled,
                ).copy(quoteStale = stale, quoteAgeSeconds = ageSeconds)
        val id = ids.next()
        val created = Order.create(intent, id, state, now, mode)

        // 종류와 방향이 맞지 않는 의도는 정지·시세 검사 전에 거절한다(아래 검사는 검증된 종류를 믿는다).
        intent.kindSideProblem()?.let { return refuse(created, RejectReason.INVALID_ORDER, it) }

        // TEAM 장부는 모의 전용이다(ADR-0037). 실거래 모드가 생겨도 TEAM 주문은 여기서 막힌다.
        if (intent.book == PaperBook.TEAM && mode != TradingMode.PAPER) {
            return refuse(created, RejectReason.INVALID_ORDER, "the TEAM book trades in paper mode only (ADR-0037)")
        }
        // 정지 상태를 읽지 못하면 전체 정지로 본다.
        val level = runCatching { killSwitch.state().level }.getOrDefault(KillLevel.HALT)
        if (level == KillLevel.HALT) return refuse(created, RejectReason.KILL_SWITCH, "kill switch HALT")
        if (level == KillLevel.PAUSE_ENTRIES && intent.kind == OrderKind.ENTRY) {
            return refuse(created, RejectReason.KILL_SWITCH, "kill switch PAUSE_ENTRIES: no new buys")
        }
        // 진입은 신선한 시세와 환율이 있어야 한다. 청산과 보호 주문은 마지막으로 안 값으로 나갈 수 있다.
        if (intent.kind == OrderKind.ENTRY && stale) {
            return refuse(created, RejectReason.QUOTE_STALE, "no fresh quote or fx (quote age=${ageSeconds}s, fx fresh=$fxFresh)")
        }

        val decision = LimitCheckService.check(checked, portfolio, ledger, limits, fx, unsettled)
        if (decision is LimitDecision.Rejected) {
            return refuse(
                created.copy(limitsState = decision.state.copy(quoteStale = stale, quoteAgeSeconds = ageSeconds)),
                decision.reason,
                decision.detail,
            )
        }

        // 보내기 전에 SUBMITTED로 저장한다. 보낸 뒤 죽어도 대사로 풀 수 있다.
        // 주문 기록과 하루 주문 횟수는 한 트랜잭션이다(ADR-0018).
        val submitted = created.submit(now)
        tx.inTransaction {
            orders.save(created)
            orders.save(submitted)
            ledgers.save(ledger.withOrderSubmitted())
        }

        val request =
            BrokerOrderRequest(
                book = intent.book,
                orderId = id,
                symbol = intent.symbol,
                market = intent.market,
                side = intent.side,
                quantity = intent.quantity,
                limitPrice = intent.limitPrice,
                kind = intent.kind,
            )
        val result = runCatching { broker.submit(request) }.getOrElse { BrokerSubmitResult.Timeout }
        return when (result) {
            BrokerSubmitResult.Accepted -> SubmitOutcome.Sent(submitted)
            is BrokerSubmitResult.Rejected -> {
                val rejected = submitted.reject(clock.instant(), result.reason)
                orders.save(rejected)
                SubmitOutcome.BrokerRejected(rejected)
            }
            BrokerSubmitResult.Timeout -> {
                log.warn("order {} has no response; marked UNKNOWN (no retry)", id)
                val unknown = submitted.markUnknown(clock.instant(), "no response from broker")
                orders.save(unknown)
                SubmitOutcome.Unknown(unknown)
            }
        }
    }

    private fun refuse(
        created: Order,
        reason: RejectReason,
        detail: String,
    ): SubmitOutcome {
        val rejected = created.reject(clock.instant(), "$reason: $detail")
        orders.save(rejected)
        return SubmitOutcome.Refused(rejected, reason, detail)
    }
}
