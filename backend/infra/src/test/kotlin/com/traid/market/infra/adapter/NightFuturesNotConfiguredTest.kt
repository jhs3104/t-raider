package com.traid.market.infra.adapter

import com.traid.market.command.domain.vo.IndexId
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NightFuturesNotConfiguredTest {
    @Test
    fun reportsUnconfigured() {
        val p = NightFuturesNotConfigured()
        assertTrue(p.supports(IndexId.KOSPI200_NIGHT_FUTURES))
        assertFalse(p.supports(IndexId.KOSPI))
        val q = p.quote(IndexId.KOSPI200_NIGHT_FUTURES)
        assertFalse(q.configured)
        assertEquals("출처 미설정", q.source)
        assertNull(q.value)
        assertNull(q.change)
    }
}
