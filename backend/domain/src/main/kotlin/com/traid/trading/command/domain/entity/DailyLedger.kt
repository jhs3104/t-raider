package com.traid.trading.command.domain.entity

import com.traid.trading.command.domain.service.LimitCheckService
import com.traid.trading.command.domain.service.TradingDayService
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.UnsettledFx
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 하루 장부. 날짜는 [TradingDayService] 기준이다. */
data class DailyLedger(
    val date: LocalDate,
    /** 확정한 순손익(원). 비용을 뺀 값. */
    val realizedPnlKrw: BigDecimal = BigDecimal.ZERO,
    val ordersSubmitted: Int = 0,
    val feesKrw: BigDecimal = BigDecimal.ZERO,
) {
    /** 확정한 손익으로 하루 손실 한도에 닿았는가. 확정하지 못한 손실은 [LimitCheckService]가 [UnsettledFx]로 따로 본다. */
    fun dailyLossReached(limits: TradingLimits): Boolean = realizedPnlKrw <= limits.dailyLossKrw.negate()

    /** 하루 손실이나 주문 횟수 한도에 닿았는가(확정한 손익만 본다). */
    fun buysHalted(limits: TradingLimits): Boolean = dailyLossReached(limits) || ordersSubmitted >= limits.maxOrdersPerDay

    fun withOrderSubmitted(): DailyLedger = copy(ordersSubmitted = ordersSubmitted + 1)

    fun withFill(
        realizedKrw: BigDecimal,
        feeKrw: BigDecimal,
    ): DailyLedger = copy(realizedPnlKrw = realizedPnlKrw.add(realizedKrw), feesKrw = feesKrw.add(feeKrw))

    companion object {
        fun dateOf(at: Instant): LocalDate = TradingDayService.of(at)
    }
}
