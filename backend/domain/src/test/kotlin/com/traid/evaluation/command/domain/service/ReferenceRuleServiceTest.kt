package com.traid.evaluation.command.domain.service

import com.traid.common.Market
import com.traid.evaluation.command.domain.vo.PriceBar
import com.traid.evaluation.command.domain.vo.Reference
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReferenceRuleServiceTest {
    private fun bar(
        date: String,
        open: String,
        close: String,
    ) = PriceBar(LocalDate.parse(date), BigDecimal(open), BigDecimal(close))

    // 2026-11-06 금, 11-09 월. 11-07, 11-08은 주말이라 일봉이 없다.
    private val krBars =
        listOf(
            bar("2026-11-05", "100", "101"),
            bar("2026-11-06", "102", "103"),
            bar("2026-11-09", "104", "105"),
            bar("2026-11-10", "106", "107"),
        )

    @Test
    fun beforeOpenUsesSameDayOpen() {
        val ref = assertNotNull(ReferenceRuleService.reference(Instant.parse("2026-11-05T23:30:00Z"), Market.KR, krBars)) // KST 11-06 08:30
        assertEquals(LocalDate.parse("2026-11-06"), ref.day)
        assertEquals(Reference.Kind.OPEN, ref.kind)
        assertEquals(0, BigDecimal("102").compareTo(ref.price))
    }

    @Test
    fun duringSessionUsesSameDayClose() {
        val ref = assertNotNull(ReferenceRuleService.reference(Instant.parse("2026-11-06T01:00:00Z"), Market.KR, krBars)) // KST 10:00
        assertEquals(LocalDate.parse("2026-11-06"), ref.day)
        assertEquals(Reference.Kind.CLOSE, ref.kind)
        assertEquals(0, BigDecimal("103").compareTo(ref.price))
    }

    @Test
    fun afterCloseUsesNextTradingDayOpen() {
        val ref = assertNotNull(ReferenceRuleService.reference(Instant.parse("2026-11-06T07:00:00Z"), Market.KR, krBars)) // KST 금 16:00
        assertEquals(LocalDate.parse("2026-11-09"), ref.day)
        assertEquals(Reference.Kind.OPEN, ref.kind)
        assertEquals(0, BigDecimal("104").compareTo(ref.price))
    }

    @Test
    fun referenceDaySkipsHolidaysUsingBars() {
        // 11-05 16:00 KST 발행, 다음날 11-06 일봉이 없으면(휴장) 그 다음 거래일 11-09.
        val bars = krBars.filter { it.date != LocalDate.parse("2026-11-06") }
        val ref = assertNotNull(ReferenceRuleService.reference(Instant.parse("2026-11-05T07:00:00Z"), Market.KR, bars))
        assertEquals(LocalDate.parse("2026-11-09"), ref.day)
        assertEquals(Reference.Kind.OPEN, ref.kind)
    }

    @Test
    fun usArticleUsesNewYorkSession() {
        val bars = listOf(bar("2026-07-01", "200", "205"), bar("2026-07-02", "206", "207"))
        // 2026-07-01T23:00+09:00 = 뉴욕 10:00 (서머타임)
        val ref = assertNotNull(ReferenceRuleService.reference(Instant.parse("2026-07-01T14:00:00Z"), Market.US, bars))
        assertEquals(LocalDate.parse("2026-07-01"), ref.day)
        assertEquals(Reference.Kind.CLOSE, ref.kind)
        assertEquals(0, BigDecimal("205").compareTo(ref.price))
    }

    @Test
    fun noReferenceWhenNoBarFollowsPublication() {
        assertNull(ReferenceRuleService.reference(Instant.parse("2026-11-10T07:00:00Z"), Market.KR, krBars))
    }

    @Test
    fun horizonNullUntilBarsExist() {
        val r = LocalDate.parse("2026-11-06")
        assertEquals(LocalDate.parse("2026-11-09"), ReferenceRuleService.horizonDate(krBars, r, 1))
        assertNull(ReferenceRuleService.horizonDate(krBars, r, 5))
        assertEquals(LocalDate.parse("2026-11-10"), ReferenceRuleService.horizonDate(krBars, r, 2))
        val more = krBars + (11..14).map { bar("2026-11-$it", "1", "${it}0") }
        assertEquals(LocalDate.parse("2026-11-13"), ReferenceRuleService.horizonDate(more, r, 5))
    }

    private fun ref(
        day: String,
        kind: Reference.Kind,
    ) = Reference(LocalDate.parse(day), BigDecimal("100"), kind)

    @Test
    fun preOpenJudgmentIsActionableForOpenReference() {
        val r = ref("2026-11-06", Reference.Kind.OPEN) // KST 09:00 = 00:00Z
        assertEquals(Instant.parse("2026-11-06T00:00:00Z"), ReferenceRuleService.referencePriceTime(Market.KR, r))
        assertTrue(ReferenceRuleService.actionable(Instant.parse("2026-11-05T23:59:00Z"), Market.KR, r))
        assertFalse(ReferenceRuleService.actionable(Instant.parse("2026-11-06T00:00:00Z"), Market.KR, r))
    }

    @Test
    fun inSessionJudgmentIsActionableOnlyBeforeClose() {
        val r = ref("2026-11-06", Reference.Kind.CLOSE) // KST 15:30 = 06:30Z
        assertTrue(ReferenceRuleService.actionable(Instant.parse("2026-11-06T01:00:00Z"), Market.KR, r))
        assertFalse(ReferenceRuleService.actionable(Instant.parse("2026-11-06T06:30:00Z"), Market.KR, r))
    }

    @Test
    fun afterCloseJudgmentForNextOpenIsActionableOnlyIfDoneBeforeNextOpen() {
        val r = ref("2026-11-09", Reference.Kind.OPEN)
        assertTrue(ReferenceRuleService.actionable(Instant.parse("2026-11-06T09:00:00Z"), Market.KR, r))
        assertFalse(ReferenceRuleService.actionable(Instant.parse("2026-11-09T00:30:00Z"), Market.KR, r))
    }

    @Test
    fun usSessionTimesFollowDaylightSaving() {
        val summer = ref("2026-07-01", Reference.Kind.OPEN) // EDT 09:30 = 13:30Z
        assertEquals(Instant.parse("2026-07-01T13:30:00Z"), ReferenceRuleService.referencePriceTime(Market.US, summer))
        assertEquals(
            Instant.parse("2026-07-01T20:00:00Z"),
            ReferenceRuleService.referencePriceTime(Market.US, ref("2026-07-01", Reference.Kind.CLOSE)),
        )
        val winter = ref("2026-11-09", Reference.Kind.OPEN) // EST 09:30 = 14:30Z
        assertEquals(Instant.parse("2026-11-09T14:30:00Z"), ReferenceRuleService.referencePriceTime(Market.US, winter))
        assertTrue(ReferenceRuleService.actionable(Instant.parse("2026-11-09T14:00:00Z"), Market.US, winter))
        assertFalse(
            ReferenceRuleService.actionable(
                Instant.parse("2026-11-09T14:00:00Z"),
                Market.US,
                summer.copy(day = LocalDate.parse("2026-07-01")),
            ),
        )
    }
}
