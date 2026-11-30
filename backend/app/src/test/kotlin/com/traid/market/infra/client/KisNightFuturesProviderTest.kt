package com.traid.market.infra.client

import com.traid.common.SessionStatus
import com.traid.market.command.application.IndexQuoteProvider
import com.traid.market.command.domain.vo.GlobalIndicatorId
import com.traid.market.command.domain.vo.IndexId
import com.traid.market.command.domain.vo.IndicatorGroup
import com.traid.market.infra.persistence.NightFuturesTickStore
import com.traid.support.DbTest
import com.traid.support.kis.NightFuturesTick
import com.traid.testsupport.MutableClock
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KisNightFuturesProviderTest : DbTest() {
    @Autowired lateinit var store: NightFuturesTickStore

    @Autowired lateinit var providers: List<IndexQuoteProvider>

    private val night = Instant.parse("2026-11-06T16:30:00Z")

    @Test
    fun lastTickSurvivesRestart() {
        store.accept(
            NightFuturesTick("A01612", LocalTime.of(1, 29, 58), BigDecimal("-1.25"), BigDecimal("-0.0045"), BigDecimal("345.60")),
            night,
        )
        store.accept(
            NightFuturesTick("A01612", LocalTime.of(1, 29, 59), BigDecimal("-1.30"), BigDecimal("-0.0047"), BigDecimal("345.55")),
            night.plusSeconds(1),
        )
        val morning = KisNightFuturesProvider(store, MutableClock(Instant.parse("2026-11-06T23:30:00Z")))
        val q = morning.quote(IndexId.KOSPI200_NIGHT_FUTURES)
        assertEquals(0, BigDecimal("345.55").compareTo(q.value))
        assertEquals(0, BigDecimal("-1.30").compareTo(q.change))
        assertEquals(0, BigDecimal("-0.0047").compareTo(q.changeRate))
        assertEquals(Instant.parse("2026-11-06T16:29:59Z"), q.asOf)
        assertEquals(SessionStatus.CLOSED, q.status)
        assertEquals("한국투자증권 (실시간)", q.source)
        assertTrue(q.configured)
    }

    @Test
    fun tradedAtBeforeMidnightIsPreviousDay() {
        store.accept(
            NightFuturesTick("A01612", LocalTime.of(23, 59, 59), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal("340.00")),
            Instant.parse("2026-11-06T15:00:02Z"),
        )
        val q = KisNightFuturesProvider(store, MutableClock(night)).quote(IndexId.KOSPI200_NIGHT_FUTURES)
        assertEquals(Instant.parse("2026-11-06T14:59:59Z"), q.asOf)
    }

    @Test
    fun nightSessionStatus() {
        fun status(utc: String) =
            KisNightFuturesProvider(store, MutableClock(Instant.parse(utc))).quote(IndexId.KOSPI200_NIGHT_FUTURES).status
        assertEquals(SessionStatus.OPEN, status("2026-11-07T09:00:00Z"))
        assertEquals(SessionStatus.OPEN, status("2026-11-06T20:59:59Z"))
        assertEquals(SessionStatus.CLOSED, status("2026-11-06T21:00:00Z"))
        assertEquals(SessionStatus.CLOSED, status("2026-11-07T08:59:59Z"))
        assertEquals(SessionStatus.OPEN, status("2026-11-07T14:00:00Z"))
    }

    @Test
    fun noTickMeansNoValue() {
        val empty = KisNightFuturesProvider(mockk<NightFuturesTickStore> { every { latest() } returns null }, MutableClock(night))
        val q = empty.quote(IndexId.KOSPI200_NIGHT_FUTURES)
        assertNull(q.value)
        assertTrue(q.configured)
        assertTrue(empty.supports(IndexId.KOSPI200_NIGHT_FUTURES))
        assertFalse(empty.supports(IndexId.KOSPI))
    }

    @Test
    fun unconfiguredWithoutKeys() {
        assertTrue(providers.none { it is KisNightFuturesProvider })
        val q = providers.first { it.supports(IndexId.KOSPI200_NIGHT_FUTURES) }.quote(IndexId.KOSPI200_NIGHT_FUTURES)
        assertFalse(q.configured)
        assertEquals("출처 미설정", q.source)
    }

    @Test
    fun ewyAppearsInKrIndexGroup() {
        val ids = GlobalIndicatorId.entries
        assertEquals(IndicatorGroup.KR_INDEX, GlobalIndicatorId.KOREA_ETF.group)
        assertEquals(ids.indexOf(GlobalIndicatorId.KOSDAQ) + 1, ids.indexOf(GlobalIndicatorId.KOREA_ETF))
        assertEquals("한국 ETF (EWY)", GlobalIndicatorId.KOREA_ETF.label)
        assertEquals("$", GlobalIndicatorId.KOREA_ETF.unit)
    }
}
