package com.traid.evaluation.infra

import com.traid.common.Market
import com.traid.evaluation.command.domain.entity.Outcome
import com.traid.evaluation.command.domain.repository.OutcomeRepository
import com.traid.evaluation.query.AccuracyQuery
import com.traid.support.DbTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AccuracyQueryTest : DbTest() {
    @Autowired lateinit var outcomes: OutcomeRepository

    @Autowired lateinit var query: AccuracyQuery

    @Autowired lateinit var jdbc: JdbcTemplate

    @BeforeEach
    fun clean() {
        jdbc.update("delete from outcome")
    }

    private fun save(
        probability: String,
        hit: Boolean?,
        model: String = "jev",
        market: Market = Market.KR,
        withheld: Boolean = false,
        late: Boolean = false,
        hit1d: Boolean? = hit,
        actionable: Boolean? = null,
    ) = outcomes.save(
        Outcome(
            judgmentId = UUID.randomUUID(),
            modelId = model,
            market = market,
            probability = BigDecimal(probability),
            withheld = withheld,
            late = late,
            referenceDay = LocalDate.parse("2026-11-06"),
            referencePrice = BigDecimal("100"),
            return1d = BigDecimal("0.01"),
            return5d = null,
            excess1d = BigDecimal("0.01"),
            excess5d = null,
            hit1d = hit1d,
            hit5d = hit,
            evaluatedAt = Instant.parse("2026-11-12T00:00:00Z"),
            actionable = actionable,
        ),
    )

    @Test
    fun excludesLateWhenAsked() {
        save("0.8", true)
        save("0.8", false, late = true)
        val withLate = query.summary(5, includeLate = true).byModel.single()
        assertEquals(2, withLate.judged)
        assertEquals(1, withLate.hits)
        assertEquals(0, BigDecimal("0.5").compareTo(withLate.hitRate))
        val without = query.summary(5, includeLate = false).byModel.single()
        assertEquals(1, without.judged)
        assertEquals(1, without.hits)
    }

    @Test
    fun bucketsByProbability() {
        save("0.50", true)
        save("0.599", false)
        save("0.60", true)
        save("0.95", true)
        save("1.0", false)
        save("0.3", true)
        val rows = query.summary(5, true).byProbabilityBucket.associateBy { it.key }
        assertEquals(
            listOf(
                "0.0-0.5",
                "0.5-0.6",
                "0.6-0.7",
                "0.7-0.8",
                "0.8-0.9",
                "0.9-1.0",
            ),
            query.summary(5, true).byProbabilityBucket.map {
                it.key
            },
        )
        assertEquals(2, rows.getValue("0.5-0.6").judged)
        assertEquals(1, rows.getValue("0.5-0.6").hits)
        assertEquals(1, rows.getValue("0.6-0.7").judged)
        assertEquals(0, rows.getValue("0.7-0.8").judged)
        assertNull(rows.getValue("0.7-0.8").hitRate)
        assertEquals(2, rows.getValue("0.9-1.0").judged)
        assertEquals(1, rows.getValue("0.0-0.5").judged)
    }

    @Test
    fun bucketsIncludeWithheldButModelRowsDoNot() {
        save("0.55", true, withheld = true)
        save("0.8", true)
        save("0.8", false, market = Market.US)
        val s = query.summary(5, true)
        assertEquals(2, s.byModel.single().judged)
        assertEquals(listOf("KR", "US"), s.byMarket.map { it.key })
        assertEquals(1, s.byMarket.first().judged)
        assertEquals(1, s.byProbabilityBucket.first { it.key == "0.5-0.6" }.judged)
    }

    @Test
    fun unfilledHorizonIsNotCounted() {
        save("0.8", null, hit1d = true)
        assertEquals(0, query.summary(5, true).byModel.size)
        assertEquals(
            1,
            query
                .summary(1, true)
                .byModel
                .single()
                .judged,
        )
    }

    @Test
    fun actionableStatsCountOnlyActionableJudgments() {
        save("0.8", true, actionable = true)
        save("0.8", false, actionable = false)
        save("0.8", true) // 옛 행: null
        save("0.8", true, model = "kev", actionable = true, withheld = true)
        val s = query.summary(5, true)
        assertEquals(3, s.byModel.single { it.key == "jev" }.judged)
        val row = s.actionableByModel.single()
        assertEquals("jev", row.key)
        assertEquals(1, row.judged)
        assertEquals(1, row.hits)
    }
}
