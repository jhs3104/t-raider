package com.traid.market.infra

import com.traid.market.command.application.ThrottledIndicatorRecorder
import com.traid.market.command.domain.IndicatorObservation
import com.traid.market.infra.persistence.IndicatorObservationStore
import com.traid.market.query.IndicatorHistoryQuery
import com.traid.support.DbTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IndicatorObservationStoreTest : DbTest() {
    @Autowired lateinit var store: IndicatorObservationStore

    @Autowired lateinit var query: IndicatorHistoryQuery

    @Autowired lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun clean() {
        jdbc.update("delete from indicator_observation")
    }

    private fun obs(
        at: String,
        value: String,
        id: String = "KOSPI",
    ) = IndicatorObservation(id, Instant.parse(at), BigDecimal(value), BigDecimal("0.0100"), "test")

    @Test
    fun pointInTimeReturnsLatestAtOrBefore() {
        store.save(obs("2026-11-09T00:00:00Z", "2500"))
        store.save(obs("2026-11-09T00:05:00Z", "2510"))
        store.save(obs("2026-11-09T00:10:00Z", "2520"))
        store.save(obs("2026-11-09T00:07:00Z", "9", id = "SP500"))

        assertNull(query.latestAtOrBefore("KOSPI", Instant.parse("2026-11-08T23:59:59Z")))
        assertEquals(0, BigDecimal("2500").compareTo(query.latestAtOrBefore("KOSPI", Instant.parse("2026-11-09T00:04:59Z"))!!.value))
        assertEquals(0, BigDecimal("2510").compareTo(query.latestAtOrBefore("KOSPI", Instant.parse("2026-11-09T00:05:00Z"))!!.value))
        assertEquals(0, BigDecimal("2520").compareTo(query.latestAtOrBefore("KOSPI", Instant.parse("2026-11-10T00:00:00Z"))!!.value))
        assertNull(query.latestAtOrBefore("NASDAQ100", Instant.parse("2026-11-10T00:00:00Z")))
    }

    @Test
    fun betweenIsInclusiveAndOrdered() {
        store.save(obs("2026-11-09T00:10:00Z", "3"))
        store.save(obs("2026-11-09T00:00:00Z", "1"))
        store.save(obs("2026-11-09T00:05:00Z", "2"))
        val rows = query.between("KOSPI", Instant.parse("2026-11-09T00:00:00Z"), Instant.parse("2026-11-09T00:05:00Z"))
        assertEquals(listOf("1", "2"), rows.map { it.value.stripTrailingZeros().toPlainString() })
    }

    @Test
    fun duplicatePointIsIgnoredAndLatestFindsNewest() {
        store.save(obs("2026-11-09T00:00:00Z", "1"))
        store.save(obs("2026-11-09T00:00:00Z", "2"))
        assertEquals(1, query.between("KOSPI", Instant.EPOCH, Instant.parse("2027-01-01T00:00:00Z")).size)
        assertEquals(0, BigDecimal("1").compareTo(store.latest("KOSPI")!!.value))
    }

    @Test
    fun recorderThrottlesAgainstStoredRows() {
        val recorder = ThrottledIndicatorRecorder(store)
        recorder.record(listOf(obs("2026-11-09T00:00:00Z", "1")))
        recorder.record(listOf(obs("2026-11-09T00:00:30Z", "2"), obs("2026-11-09T00:00:00Z", "1")))
        recorder.record(listOf(obs("2026-11-09T00:01:00Z", "2")))
        assertEquals(
            listOf("1", "2"),
            query.between("KOSPI", Instant.EPOCH, Instant.parse("2027-01-01T00:00:00Z")).map {
                it.value.stripTrailingZeros().toPlainString()
            },
        )
    }
}
