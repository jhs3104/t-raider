package com.traid.agent.command.domain.service

import com.traid.agent.command.domain.vo.AgentMessageInput
import com.traid.agent.command.domain.vo.IndicatorPoint
import com.traid.agent.command.domain.vo.InputKind
import com.traid.agent.command.domain.vo.MoodLlmReading
import com.traid.agent.command.domain.vo.MoodReadings
import com.traid.agent.command.domain.vo.MoodState
import com.traid.agent.command.domain.vo.NumericMood
import com.traid.agent.command.domain.vo.TriggerKind
import com.traid.common.Market
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MoodScoreServiceTest {
    private val at = Instant.parse("2026-11-24T23:30:00Z")
    private val usClose = Instant.parse("2026-11-24T21:00:00Z")
    private val nightWindow = Instant.parse("2026-11-24T09:00:00Z") to Instant.parse("2026-11-24T22:00:00Z")
    private val threshold = BigDecimal("0.6")

    private fun p(
        id: String,
        observedAt: Instant,
        value: String,
        rate: String? = null,
    ) = IndicatorPoint(id, observedAt, BigDecimal(value), rate?.let(::BigDecimal))

    private fun krReadings(
        nasdaqRate: String = "-0.015",
        nightRate: String = "-0.010",
        vix: String = "24",
        fxNow: String = "1407",
        fxAgo: String = "1400",
    ) = MoodReadings(
        nasdaq = p(MoodScoreService.NASDAQ, usClose.plusSeconds(60), "17000", nasdaqRate),
        lastUsCloseAt = usClose,
        nightFutures = p(MoodScoreService.NIGHT_FUTURES, Instant.parse("2026-11-24T21:59:00Z"), "330", nightRate),
        nightWindow = nightWindow,
        vix = p(MoodScoreService.VIX, Instant.parse("2026-11-24T21:00:00Z"), vix),
        usdKrwNow = p(MoodScoreService.USD_KRW, at.minus(Duration.ofMinutes(5)), fxNow),
        usdKrwDayAgo = p(MoodScoreService.USD_KRW, at.minus(Duration.ofHours(24)).minus(Duration.ofMinutes(10)), fxAgo),
    )

    private fun llm(
        d: MoodState,
        prob: String,
    ) = MoodLlmReading(d, BigDecimal(prob), emptyList(), emptyList())

    @Test
    fun theFirstAdrExampleIsRiskOff() {
        val n = MoodScoreService.numeric(Market.KR, at, krReadings())
        assertEquals(listOf(-0.75, -0.666667, -0.4, -0.5), n.components.map { it.normalized })
        assertEquals(1.0, n.availableWeight)
        assertEquals(-0.63, n.score!!, 0.005)
        val r = MoodScoreService.combine(n, llm(MoodState.NEUTRAL, "0.7"), threshold)
        assertEquals(-0.44, r.combinedScore!!, 0.005)
        assertEquals(MoodState.RISK_OFF, r.state)
        assertEquals(MoodState.RISK_OFF, r.numericState)
        assertEquals(MoodState.NEUTRAL, r.llmState)
        assertEquals(0.94, r.probability.toDouble(), 0.005)
    }

    @Test
    fun theSecondAdrExampleIsRiskOn() {
        val n = MoodScoreService.numeric(Market.KR, at, krReadings("0.01", "0.006", "15", "1397.2", "1400"))
        assertEquals(0.42, n.score!!, 0.005)
        val r = MoodScoreService.combine(n, null, threshold)
        assertEquals(0.29, r.combinedScore!!, 0.005)
        assertEquals(MoodState.RISK_ON, r.state)
        assertNull(r.llmState)
    }

    @Test
    fun neutralProbabilityShrinksWithTheScoreAndTheLlmAloneNeedsP084ToCross() {
        val flat = NumericMood(0.0, 1.0, emptyList())
        assertEquals(MoodState.NEUTRAL, MoodScoreService.combine(flat, llm(MoodState.RISK_OFF, "0.83"), threshold).state)
        assertEquals(MoodState.RISK_OFF, MoodScoreService.combine(flat, llm(MoodState.RISK_OFF, "0.84"), threshold).state)
        val up = NumericMood(0.5, 1.0, emptyList())
        assertEquals(MoodState.NEUTRAL, MoodScoreService.combine(up, llm(MoodState.RISK_OFF, "1"), threshold).state)
        assertEquals(MoodState.RISK_ON, MoodScoreService.combine(up, null, threshold).state)
        val r = MoodScoreService.combine(NumericMood(0.2, 1.0, emptyList()), null, threshold)
        assertEquals(0.14, r.combinedScore!!, 1e-9)
        assertEquals(0.72, r.probability.toDouble(), 1e-6)
    }

    @Test
    fun anLlmBelowTheThresholdCountsAsZero() {
        val flat = NumericMood(0.0, 1.0, emptyList())
        val r = MoodScoreService.combine(flat, llm(MoodState.RISK_OFF, "0.55"), threshold)
        assertEquals(0.0, r.llmScore)
        assertEquals(MoodState.NEUTRAL, r.llmState)
    }

    @Test
    fun staleOrMissingComponentsAreDroppedAndWeightsRedistributed() {
        val r =
            krReadings().copy(
                vix = p(MoodScoreService.VIX, at.minus(Duration.ofDays(5)), "40"),
                usdKrwDayAgo = p(MoodScoreService.USD_KRW, at.minus(Duration.ofHours(27)), "1400"),
            )
        val n = MoodScoreService.numeric(Market.KR, at, r)
        assertEquals(0.7, n.availableWeight, 1e-9)
        assertEquals((-0.75 * 0.35 + -0.666667 * 0.35) / 0.7, n.score!!, 1e-4)
        assertFalse(n.components.first { it.name == "vix" }.used)
        assertEquals("older than 4 days", n.components.first { it.name == "vix" }.note)
        assertFalse(n.components.first { it.name == "usdKrw" }.used)
    }

    @Test
    fun aNasdaqValueFromBeforeTheLastSessionCloseIsNotUsed() {
        val r = krReadings().copy(nasdaq = p(MoodScoreService.NASDAQ, usClose.minus(Duration.ofHours(10)), "17000", "-0.015"))
        val n = MoodScoreService.numeric(Market.KR, at, r)
        assertFalse(n.components.first { it.name == "nasdaq" }.used)
        assertEquals(0.65, n.availableWeight, 1e-9)
    }

    @Test
    fun nightFuturesOutsideTheSessionOrWithAnOddUnitAreNotUsed() {
        val outside =
            krReadings().copy(
                nightFutures = p(MoodScoreService.NIGHT_FUTURES, Instant.parse("2026-11-24T05:00:00Z"), "330", "-0.01"),
            )
        assertFalse(
            MoodScoreService
                .numeric(Market.KR, at, outside)
                .components
                .first { it.name == "nightFutures" }
                .used,
        )
        val percent = krReadings(nightRate = "-1.0")
        val c = MoodScoreService.numeric(Market.KR, at, percent).components.first { it.name == "nightFutures" }
        assertFalse(c.used)
        assertEquals("unit check failed", c.note)
    }

    @Test
    fun belowSixTenthsOfTheWeightTheMoodIsUnknownAndTheLlmCannotDecideAlone() {
        val usAt = Instant.parse("2026-11-25T13:30:00Z")
        val n =
            MoodScoreService.numeric(
                Market.US,
                usAt,
                MoodReadings(p(MoodScoreService.NASDAQ, usClose.plusSeconds(60), "17000", "0.02"), usClose, vix = null),
            )
        assertNull(n.score)
        assertEquals(0.5, n.availableWeight)
        val r = MoodScoreService.combine(n, llm(MoodState.RISK_ON, "0.99"), threshold)
        assertEquals(MoodState.UNKNOWN, r.state)
        assertEquals(0, r.probability.signum())
        assertEquals(MoodState.RISK_ON, r.llmState)
        val m =
            MarketMoodService.message(
                UUID.randomUUID(),
                Market.US,
                LocalDate.parse("2026-11-25"),
                "ollama:qwen3:30b",
                n,
                llm(MoodState.RISK_ON, "0.99"),
                threshold,
                Instant.parse("2026-11-25T14:30:00Z"),
                TriggerKind.SCHEDULE,
                emptyList(),
                emptyMap(),
                null,
                usAt,
            )
        assertEquals("unknown", m.label)
        assertTrue(m.withheld)
        assertFalse(m.late)
        assertEquals(MoodScoreService.RULE_VERSION, m.ruleVersion)
    }

    @Test
    fun aMoodMadeAfterTheRegularOpenIsLateAndLinksItsObservations() {
        val n = MoodScoreService.numeric(Market.KR, at, krReadings())
        val article = UUID.randomUUID()
        val cluster = UUID.randomUUID()
        val m =
            MarketMoodService.message(
                UUID.randomUUID(),
                Market.KR,
                LocalDate.parse("2026-11-25"),
                "ollama:qwen3:30b",
                n,
                null,
                threshold,
                at.minusSeconds(1),
                TriggerKind.CATCH_UP,
                listOf(cluster to article),
                mapOf("market" to "KR"),
                null,
                at,
            )
        assertTrue(m.late)
        assertTrue(m.inputs.any { it.kind == InputKind.INDICATOR && it.ref.startsWith("NASDAQ_COMPOSITE@") })
        assertTrue(m.inputs.contains(AgentMessageInput.of(InputKind.CLUSTER, cluster)))
        assertTrue(m.inputs.contains(AgentMessageInput.of(InputKind.ARTICLE, article)))
        assertEquals("risk_off", m.payload["numericState"])
        assertEquals(null, m.payload["llm"])
    }
}
