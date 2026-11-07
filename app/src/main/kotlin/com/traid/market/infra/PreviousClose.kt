package com.traid.market.infra

import com.traid.support.toss.TossCandle
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneId

/**
 * 현재가가 속한 날짜(zone 기준)보다 앞선 가장 최근 일봉의 종가. candles는 최신 봉부터다.
 * 휴장·장 시작 전에는 현재가가 직전 거래일 종가이므로, "오늘"이 아니라 현재가의 날짜를 기준으로 삼아야 등락이 0이 되지 않는다.
 */
internal fun previousCloseBefore(
    candles: List<TossCandle>,
    priceDate: LocalDate,
    zone: ZoneId,
): BigDecimal? =
    candles
        .firstOrNull {
            it.timestamp
                .atZoneSameInstant(zone)
                .toLocalDate()
                .isBefore(priceDate)
        }?.close
