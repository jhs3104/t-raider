package com.traid.trading.command.application

import com.traid.trading.command.domain.DailyLedger
import com.traid.trading.command.domain.DailyLedgerRepository
import com.traid.trading.command.domain.LimitCheck
import com.traid.trading.command.domain.LimitDecision
import com.traid.trading.command.domain.Order
import com.traid.trading.command.domain.OrderIntent
import com.traid.trading.command.domain.OrderRepository
import com.traid.trading.command.domain.RejectReason
import com.traid.trading.command.domain.TradingLimits
import com.traid.trading.command.domain.TradingMode
import org.slf4j.LoggerFactory
import java.time.Clock

sealed interface SubmitOutcome {
    val order: Order

    /** 증권사가 받았다. 체결은 나중에 조회로 확인한다. */
    data class Sent(
        override val order: Order,
    ) : SubmitOutcome

    /** 비상 정지나 한도가 막았다. 증권사에는 가지 않았고, 거절 기록은 남는다. */
    data class Refused(
        override val order: Order,
        val reason: RejectReason,
        val detail: String,
    ) : SubmitOutcome

    data class BrokerRejected(
        override val order: Order,
    ) : SubmitOutcome

    /** 응답이 없거나 예외가 났다. UNKNOWN으로 두고 대사로 푼다. 다시 보내지 않는다. */
    data class Unknown(
        override val order: Order,
    ) : SubmitOutcome
}

/**
 * 주문 의도가 증권사로 가는 유일한 길이다. 이 클래스만 [Broker.submit]을 부른다.
 * 모든 주문은 비상 정지 확인과 [LimitCheck]를 거친다. 거절한 의도도 사유와 함께 기록한다.
 */
class OrderGateway(
    private val broker: Broker,
    private val killSwitch: KillSwitch,
    private val orders: OrderRepository,
    private val ledgers: DailyLedgerRepository,
    private val portfolios: PortfolioAssembler,
    private val limits: TradingLimits,
    private val ids: OrderIdGenerator,
    private val clock: Clock,
    private val mode: TradingMode = TradingMode.PAPER,
) {
    private val log = LoggerFactory.getLogger(OrderGateway::class.java)

    fun submit(intent: OrderIntent): SubmitOutcome {
        val now = clock.instant()
        val portfolio = portfolios.load(now)
        val ledger = ledgers.get(DailyLedger.dateOf(now))
        val state = LimitCheck.stateOf(intent, portfolio, ledger, limits)
        val id = ids.next()
        val created = Order.create(intent, id, state, now, mode)

        // 정지 상태를 읽지 못하면 정지로 본다.
        val stopped = runCatching { killSwitch.state().stopped }.getOrDefault(true)
        if (stopped) return refuse(created, RejectReason.KILL_SWITCH, "kill switch is on")

        val decision = LimitCheck.check(intent, portfolio, ledger, limits)
        if (decision is LimitDecision.Rejected) return refuse(created, decision.reason, decision.detail)

        orders.save(created)
        // 보내기 전에 SUBMITTED로 저장한다. 보낸 뒤 죽어도 기록이 남아 대사로 풀 수 있다.
        val submitted = created.submit(now)
        orders.save(submitted)
        ledgers.save(ledger.withOrderSubmitted())

        val request =
            BrokerOrderRequest(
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
