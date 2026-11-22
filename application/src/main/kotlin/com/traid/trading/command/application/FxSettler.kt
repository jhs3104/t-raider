package com.traid.trading.command.application

import com.traid.trading.command.domain.ClosedTradeRepository
import com.traid.trading.command.domain.DailyLedgerRepository
import com.traid.trading.command.domain.PendingFxRepository
import org.slf4j.LoggerFactory

/**
 * 환율을 몰라서 미뤄 둔 체결([com.traid.trading.command.domain.PendingFxSettlement])의 원화 금액을 환율이 오면 확정한다.
 * 확정 하나(거래 기록, 하루 장부, 대기 기록 삭제)는 한 트랜잭션이라서 멱등이다: 도중에 죽으면 대기 기록이 남아 다시 하고,
 * 끝났으면 대기 기록이 없어서 다시 하지 않는다. 환율은 확정 시점의 값을 쓴다.
 */
class FxSettler(
    private val pending: PendingFxRepository,
    private val quotes: QuoteSource,
    private val ledgers: DailyLedgerRepository,
    private val trades: ClosedTradeRepository,
    private val tx: TransactionRunner = TransactionRunner.PassThrough,
) {
    private val log = LoggerFactory.getLogger(FxSettler::class.java)

    /** 확정한 건수. 대기가 없으면 환율을 묻지도 않는다. 환율을 못 받으면 0이다. */
    fun settle(): Int {
        val waiting = pending.findAll()
        if (waiting.isEmpty()) return 0
        val fx = runCatching { quotes.usdKrw() }.getOrNull() ?: return 0
        var done = 0
        for (p in waiting) {
            tx.inTransaction {
                p.tradeIn(fx)?.let(trades::save)
                ledgers.save(p.settleInto(ledgers.get(p.ledgerDate), fx))
                pending.delete(p.fillId)
            }
            done++
        }
        log.info("settled {} fill(s) that were waiting for the exchange rate", done)
        return done
    }

    /** 확정하지 못한 건수. */
    fun waiting(): Int = pending.findAll().size
}
