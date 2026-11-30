package com.traid.judgment.infra.persistence

import com.traid.common.Exchange
import com.traid.common.Market
import com.traid.common.Symbol
import com.traid.evaluation.command.domain.entity.ChartOutcome
import com.traid.evaluation.command.domain.repository.ChartOutcomeRepository
import com.traid.evaluation.query.ChartAccuracyQuery
import com.traid.judgment.command.domain.entity.ChartJudgment
import com.traid.judgment.command.domain.repository.ChartJudgmentRepository
import com.traid.judgment.command.domain.vo.ChartDirection
import com.traid.judgment.query.ChartJudgmentQuery
import com.traid.support.DbTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChartJudgmentRepositoryJpaTest : DbTest() {
    @Autowired lateinit var repository: ChartJudgmentRepository

    @Autowired lateinit var query: ChartJudgmentQuery

    @Autowired lateinit var outcomes: ChartOutcomeRepository

    @Autowired lateinit var accuracy: ChartAccuracyQuery

    private val day = LocalDate.parse("2026-11-06")

    private fun judgment(
        symbol: String,
        asOf: LocalDate = day,
        model: String = "ollama:test",
        version: String = "chart-v1",
        probability: String = "0.7",
    ) = ChartJudgment(
        UUID.randomUUID(),
        Symbol(symbol),
        Market.KR,
        Exchange.KOSDAQ,
        "1d",
        asOf,
        model,
        version,
        ChartDirection.DOWN,
        BigDecimal(probability),
        listOf("추세선 이탈", "거래량 증가"),
        71200.5,
        """{"symbol":"$symbol","user_drawings":[]}""",
        Instant.parse("2026-11-06T08:00:00Z"),
    )

    @Autowired lateinit var jpa: com.traid.judgment.infra.persistence.ChartJudgmentJpaRepository

    @Autowired lateinit var txManager: org.springframework.transaction.PlatformTransactionManager

    @Test
    fun aSavedChartJudgmentIsNeverRewrittenByJpa() {
        val j = judgment("CJINS1")
        assertTrue(repository.saveIfAbsent(j))
        org.springframework.transaction.support
            .TransactionTemplate(txManager)
            .execute {
                val e = jpa.findById(j.id).get()
                e.direction = "UP"
                e.probability = BigDecimal("0.1")
                jpa.flush()
            }
        val back = assertNotNull(repository.find(j.symbol, day, "ollama:test", "chart-v1"))
        assertEquals(ChartDirection.DOWN, back.direction)
        assertEquals(0, BigDecimal("0.7").compareTo(back.probability))
    }

    @Test
    fun roundTripsAllFields() {
        val j = judgment("CJRT01")
        assertTrue(repository.saveIfAbsent(j))
        val found = assertNotNull(repository.find(j.symbol, day, "ollama:test", "chart-v1"))
        assertEquals(j.id, found.id)
        assertEquals(Exchange.KOSDAQ, found.exchange)
        assertEquals(ChartDirection.DOWN, found.direction)
        assertEquals(0, j.probability.compareTo(found.probability))
        assertEquals(listOf("추세선 이탈", "거래량 증가"), found.reasons)
        assertEquals(71200.5, found.keyLevel)
        assertEquals(j.inputSnapshot, found.inputSnapshot)
        assertEquals(j.judgedAt, found.judgedAt)
    }

    @Test
    fun sameInputsAreStoredOnlyOnce() {
        val first = judgment("CJUQ01")
        assertTrue(repository.saveIfAbsent(first))
        assertFalse(repository.saveIfAbsent(judgment("CJUQ01")))
        assertEquals(first.id, repository.find(first.symbol, day, "ollama:test", "chart-v1")!!.id)
        assertEquals(1, query.forSymbol(first.symbol, 10).size)
    }

    @Test
    fun otherBarModelOrPromptVersionIsANewRow() {
        assertTrue(repository.saveIfAbsent(judgment("CJNW01")))
        assertTrue(repository.saveIfAbsent(judgment("CJNW01", asOf = day.plusDays(3))))
        assertTrue(repository.saveIfAbsent(judgment("CJNW01", model = "ollama:other")))
        assertTrue(repository.saveIfAbsent(judgment("CJNW01", version = "chart-v2")))
        assertEquals(4, query.forSymbol(Symbol("CJNW01"), 10).size)
        assertNull(repository.find(Symbol("CJNW01"), day.plusDays(9), "ollama:test", "chart-v1"))
    }

    @Test
    fun queryMarksWithheldBelowThreshold() {
        repository.saveIfAbsent(judgment("CJWH01", probability = "0.55"))
        repository.saveIfAbsent(judgment("CJWH02", probability = "0.60"))
        assertTrue(query.forSymbol(Symbol("CJWH01"), 1).single().withheld)
        assertFalse(query.forSymbol(Symbol("CJWH02"), 1).single().withheld)
    }

    @Test
    fun outcomesAreSavedOnceAndSummarizedByModelWithoutWithheld() {
        val model = "ollama:acc-test"

        fun outcome(
            hit: Boolean,
            withheld: Boolean,
        ) = ChartOutcome(
            UUID.randomUUID(),
            model,
            Market.KR,
            BigDecimal("0.7"),
            withheld,
            day,
            day.plusDays(7),
            BigDecimal("0.05"),
            BigDecimal("0.01"),
            BigDecimal("0.04"),
            hit,
            Instant.parse("2026-11-14T00:00:00Z"),
        )
        val first = outcome(hit = true, withheld = false)
        listOf(first, outcome(true, false), outcome(false, false), outcome(true, true)).forEach { outcomes.save(it) }
        outcomes.save(first.copy(hit = false)) // 이미 채점한 판정은 덮어쓰지 않는다
        assertEquals(setOf(first.judgmentId), outcomes.evaluatedIds(listOf(first.judgmentId, UUID.randomUUID())))
        val row = accuracy.byModel().single { it.modelId == model }
        assertEquals(3, row.judged)
        assertEquals(2, row.hits)
        assertEquals(1, row.withheld)
        assertEquals(0, BigDecimal("0.6667").compareTo(row.hitRate))
    }
}
