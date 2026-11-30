package com.traid.trading.command.domain.repository

import com.traid.trading.command.domain.entity.PendingFxSettlement
import com.traid.trading.command.domain.vo.FxSettled
import com.traid.trading.command.domain.vo.OrderId
import com.traid.trading.command.domain.vo.UnsettledFx

interface PendingFxRepository {
    /** 같은 주문의 줄이 이미 있으면 실패한다(덮어쓰지 않는다). */
    fun save(pending: PendingFxSettlement)

    fun findAll(): List<PendingFxSettlement>

    /** 지운다. 정확히 한 줄이 지워졌을 때만 true다. 동시에 확정하려는 둘 중 하나만 true를 받는다. */
    fun take(orderId: OrderId): Boolean

    fun recordSettled(settled: FxSettled)

    fun unsettled(): UnsettledFx = UnsettledFx.of(findAll())
}
