package com.traid.trading.command.application

import com.traid.trading.command.domain.repository.OrderRepository
import com.traid.trading.command.domain.repository.PositionRepository
import com.traid.trading.command.domain.vo.OrderKind
import com.traid.trading.command.domain.vo.OrderStatus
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
    fun load(now: Instant): Portfolio {
        val open = orders.findByStatus(OrderStatus.entries.filter { it.open }.toSet())
        return Portfolio(
            positions = positions.findAll(),
            openBuySymbols = open.filter { it.side == Side.BUY }.map { it.symbol }.toSet(),
            openSellSymbols = open.filter { it.kind == OrderKind.EXIT }.map { it.symbol }.toSet(),
            usedJudgmentIds =
                orders
                    .findCreatedSince(now.minus(usedJudgmentLookback))
                    .filter { it.kind == OrderKind.ENTRY }
                    .flatMap { it.inputSnapshot.judgmentIds }
                    .toSet(),
            usedBreakoutHitIds =
                orders
                    .findCreatedSince(now.minus(usedJudgmentLookback))
                    .filter { it.kind == OrderKind.ENTRY }
                    .mapNotNull { it.inputSnapshot.values[PlanKeys.HIT_ID] }
                    .toSet(),
            // 의견 ID는 판정 ID와 섞지 않는다(ADR-0021).
            usedOpinionIds =
                orders
                    .findCreatedSince(now.minus(usedJudgmentLookback))
                    .filter { it.kind == OrderKind.ENTRY }
                    .mapNotNull { it.inputSnapshot.values[PlanKeys.OPINION_ID]?.takeIf { id -> id.isNotBlank() } }
                    .toSet(),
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
