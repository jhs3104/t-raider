package com.traid.support.kis

import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KisMessagesTest {
    /** 49개 필드 한 레코드. 1~6번째만 의미가 있고 나머지는 자리 채움이다. */
    private fun record(
        code: String = "A01612",
        hour: String = "180001",
        change: String = "1.25",
        sign: String = "2",
        rate: String = "0.45",
        price: String = "345.60",
    ) = (listOf(code, hour, change, sign, rate, price) + List(43) { "0" }).joinToString("^")

    private fun frame(vararg records: String) = "0|H0MFCNT0|${records.size}|${records.joinToString("^")}"

    @Test
    fun parsesSingleAndMultipleRecords() {
        val one = KisMessages.parseTicks(frame(record()))
        assertEquals(1, one.size)
        assertEquals("A01612", one[0].code)
        assertEquals(LocalTime.of(18, 0, 1), one[0].tradedAt)
        assertEquals(0, BigDecimal("345.60").compareTo(one[0].price))
        assertEquals(0, BigDecimal("1.25").compareTo(one[0].change))

        val two = KisMessages.parseTicks(frame(record(hour = "180002", price = "345.70"), record(hour = "180003", price = "345.80")))
        assertEquals(listOf(LocalTime.of(18, 0, 2), LocalTime.of(18, 0, 3)), two.map { it.tradedAt })
        assertEquals(0, BigDecimal("345.80").compareTo(two[1].price))
    }

    @Test
    fun signCodeAppliesToChange() {
        val falling = KisMessages.parseTicks(frame(record(change = "1.25", sign = "5", rate = "0.45")))[0]
        assertEquals(0, BigDecimal("-1.25").compareTo(falling.change))
        assertEquals(0, BigDecimal("-0.0045").compareTo(falling.changeRate))
        val limitDown = KisMessages.parseTicks(frame(record(change = "3.00", sign = "4", rate = "1.00")))[0]
        assertEquals(0, BigDecimal("-3.00").compareTo(limitDown.change))
        // 이미 음수로 오면 그대로 둔다.
        val alreadyNegative = KisMessages.parseTicks(frame(record(change = "-1.25", sign = "5", rate = "-0.45")))[0]
        assertEquals(0, BigDecimal("-1.25").compareTo(alreadyNegative.change))
        assertEquals(0, BigDecimal("-0.0045").compareTo(alreadyNegative.changeRate))
        val rising = KisMessages.parseTicks(frame(record(change = "1.25", sign = "2", rate = "0.45")))[0]
        assertEquals(0, BigDecimal("1.25").compareTo(rising.change))
        val flat = KisMessages.parseTicks(frame(record(change = "0.00", sign = "3", rate = "0.00")))[0]
        assertEquals(0, flat.change.signum())
    }

    @Test
    fun changeRateIsRatio() {
        val t = KisMessages.parseTicks(frame(record(rate = "0.45")))[0]
        assertEquals(0, BigDecimal("0.0045").compareTo(t.changeRate))
    }

    @Test
    fun ignoresNonDataFrames() {
        assertTrue(KisMessages.parseTicks("""{"header":{"tr_id":"H0MFCNT0"},"body":{"rt_cd":"0","msg1":"SUBSCRIBE SUCCESS"}}""").isEmpty())
        assertTrue(KisMessages.parseTicks("1|H0MFCNT0|1|암호문").isEmpty())
        assertTrue(KisMessages.parseTicks("0|H0STCNT0|1|005930^090000").isEmpty())
        assertTrue(KisMessages.parseTicks("0|H0MFCNT0|1|A01612^짧음").isEmpty())
        assertTrue(KisMessages.parseTicks("0|H0MFCNT0|x|a").isEmpty())
        assertTrue(KisMessages.parseTicks("").isEmpty())
        // 숫자가 깨진 레코드는 건너뛰고 나머지는 살린다.
        val mixed = KisMessages.parseTicks(frame(record(price = "abc"), record(hour = "180009")))
        assertEquals(listOf(LocalTime.of(18, 0, 9)), mixed.map { it.tradedAt })
    }

    @Test
    fun detectsPingPong() {
        assertTrue(KisMessages.isPingPong("""{"header":{"tr_id":"PINGPONG","datetime":"20261107180000"}}"""))
        assertFalse(KisMessages.isPingPong("""{"header":{"tr_id":"H0MFCNT0"}}"""))
        assertFalse(KisMessages.isPingPong("0|H0MFCNT0|1|a"))
        assertFalse(KisMessages.isPingPong("{깨진"))
    }
}
