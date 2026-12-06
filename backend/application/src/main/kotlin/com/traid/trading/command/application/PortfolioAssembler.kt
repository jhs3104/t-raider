package com.traid.trading.command.application

import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.PlanKeys
import com.traid.trading.command.domain.vo.Portfolio
import com.traid.trading.command.domain.vo.Side
import java.time.Duration
import java.time.Instant

class PortfolioAssembler(
    private val positions: PositionRepository,
    private val orders: OrderRepository,
    /** 같은 판정으로 다시 주문하지 않으려고 거슬러 보는 기간. */
    private val usedJudgmentLookback: Duration = Duration.ofDays(2),
) {
    fun load(
        book: PaperBook,
        now: Instant,
    ): Portfolio {
        val open = orders.findByStatus(book, OrderStatus.entries.filter { it.open }.toSet())
        val recent = orders.findCreatedSince(book, now.minus(usedJudgmentLookback)).filter { it.kind == OrderKind.ENTRY }
        return Portfolio(
            book = book,
            positions = positions.findAll(book),
            openBuySymbols = open.filter { it.side == Side.BUY }.map { it.symbol }.toSet(),
            openSellSymbols = open.filter { it.kind == OrderKind.EXIT }.map { it.symbol }.toSet(),
            usedJudgmentIds = recent.flatMap { it.inputSnapshot.judgmentIds }.toSet(),
            usedBreakoutHitIds = recent.mapNotNull { it.inputSnapshot.values[PlanKeys.HIT_ID] }.toSet(),
            // 의견 ID는 판정 ID와 섞지 않는다(ADR-0021).
            usedOpinionIds = recent.mapNotNull { it.inputSnapshot.values[PlanKeys.OPINION_ID]?.takeIf { id -> id.isNotBlank() } }.toSet(),
            pendingBuyNative =
                open
                    .filter { it.side == Side.BUY }
                    .groupBy { it.symbol }
                    .mapValues { (_, list) ->
                        list.fold(java.math.BigDecimal.ZERO) { acc, o -> acc.add(o.limitPrice.multiply(java.math.BigDecimal(o.quantity))) }
                    },
            unresolvedSymbols = open.filter { it.status == OrderStatus.UNKNOWN }.map { it.symbol }.toSet(),
        )
    }
}
