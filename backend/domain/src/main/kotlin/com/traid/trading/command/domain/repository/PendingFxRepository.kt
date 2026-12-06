package com.traid.trading.command.domain.repository

import com.traid.trading.command.domain.entity.PendingFxSettlement
import com.traid.trading.command.domain.vo.FxSettled
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.UnsettledFx

interface PendingFxRepository {
    /** 같은 주문의 줄이 이미 있으면 실패한다(덮어쓰지 않는다). */
    fun save(pending: PendingFxSettlement)

    /** 두 장부의 대기 줄을 모두 돌려준다. 확정은 장부와 상관없이 한다. */
    fun findAll(): List<PendingFxSettlement>

    /** 정확히 한 줄이 지워졌을 때만 true다. 동시에 확정하려는 둘 중 하나만 true를 받는다. */
    fun take(orderId: OrderId): Boolean

    fun recordSettled(settled: FxSettled)

    fun unsettled(book: PaperBook): UnsettledFx = UnsettledFx.of(findAll().filter { it.book == book })
}
