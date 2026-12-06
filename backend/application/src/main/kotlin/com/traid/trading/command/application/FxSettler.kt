package com.traid.trading.command.application

import com.traid.trading.command.domain.repository.ClosedTradeRepository
import com.traid.trading.command.domain.repository.DailyLedgerRepository
import com.traid.trading.command.domain.repository.PendingFxRepository
import com.traid.trading.command.domain.service.FxService
import com.traid.trading.command.domain.vo.FxSettled
import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Duration

/** 신선한 환율로만 확정한다. 대기 줄을 먼저 지워서 정확히 한 줄이 지워졌을 때만 장부와 거래에 반영하므로, 두 곳에서 동시에 확정해도 한 번만 반영한다(멱등). */
class FxSettler(
    private val pending: PendingFxRepository,
    private val quotes: QuoteSource,
    private val ledgers: DailyLedgerRepository,
    private val trades: ClosedTradeRepository,
    private val clock: Clock,
    private val tx: TransactionRunner = TransactionRunner.PassThrough,
    private val maxFxAge: Duration = Duration.ofSeconds(60),
) {
    private val log = LoggerFactory.getLogger(FxSettler::class.java)

    fun settle(): Int = settle(pending.findAll())

    internal fun settle(waiting: List<com.traid.trading.command.domain.entity.PendingFxSettlement>): Int {
        if (waiting.isEmpty()) return 0
        val quote = runCatching { quotes.usdKrwQuote() }.getOrNull() ?: return 0
        val now = clock.instant()
        if (Duration.between(quote.at, now) > maxFxAge) {
            log.warn("exchange rate is older than {}; settlement waits", maxFxAge)
            return 0
        }
        var done = 0
        for (p in waiting) {
            val booked =
                tx.inTransaction {
                    if (!pending.take(p.orderId)) return@inTransaction false
                    p.trade?.settle(quote.price)?.let(trades::save)
                    ledgers.save(p.settleInto(ledgers.get(p.book, p.ledgerDate), quote.price))
                    pending.recordSettled(
                        FxSettled(
                            p.book,
                            p.orderId,
                            quote.price,
                            quote.at,
                            now,
                            FxService.toKrw(p.realizedNative, quote.price),
                            FxService.toKrw(p.feeNative, quote.price),
                        ),
                    )
                    true
                }
            if (booked) done++
        }
        if (done > 0) log.info("settled {} fill(s) that were waiting for the exchange rate", done)
        return done
    }

    fun waiting(): Int = pending.findAll().size
}
