package com.traid.trading.command.domain.entity

import com.traid.trading.command.domain.service.LimitCheckService
import com.traid.trading.command.domain.service.TradingDayService
import com.traid.trading.command.domain.vo.PaperBook
import com.traid.trading.command.domain.vo.TradingLimits
import com.traid.trading.command.domain.vo.UnsettledFx
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** 장부마다 하루 한 줄이다. 한도는 같은 장부의 줄만 본다(ADR-0037). */
data class DailyLedger(
    val book: PaperBook,
    val date: LocalDate,
    val realizedPnlKrw: BigDecimal = BigDecimal.ZERO,
    val ordersSubmitted: Int = 0,
    val feesKrw: BigDecimal = BigDecimal.ZERO,
) {
    /** 확정한 손익만 본다. 확정하지 못한 손실은 [LimitCheckService]가 [UnsettledFx]로 따로 본다. */
    fun dailyLossReached(limits: TradingLimits): Boolean = realizedPnlKrw <= limits.dailyLossKrw.negate()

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
