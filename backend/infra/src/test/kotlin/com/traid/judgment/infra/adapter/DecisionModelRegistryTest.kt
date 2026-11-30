package com.traid.judgment.infra.adapter

import com.traid.judgment.infra.fake.FakeDecisionModel
import com.traid.support.config.TraidProperties
import com.traid.support.config.TraidProperties.ModelProps
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DecisionModelRegistryTest {
    private fun registry(
        ollama: TraidProperties.Ollama = TraidProperties.Ollama(),
        models: Map<String, ModelProps>,
    ) = DecisionModelRegistry.from(TraidProperties(ollama = ollama, judgment = TraidProperties.Judgment(models = models)))

    @Test
    fun registryDisablesModelWithBlankUrl() {
        val r =
            registry(
                models =
                    mapOf(
                        "jev" to ModelProps(baseUrl = "http://jev.local", apiKey = "k"),
                        "kev" to ModelProps(baseUrl = ""),
                    ),
            )
        val byId = r.models.associateBy { it.modelId }
        assertTrue(byId.getValue("jev").enabled)
        assertFalse(byId.getValue("kev").enabled)
    }

    @Test
    fun ollamaUsesEntryUrlElseGlobalAndNeedsModelName() {
        val entry = ModelProps(type = "ollama", baseUrl = "")
        val global = TraidProperties.Ollama("http://desk:11434", "qwen3:8b")
        val a = registry(global, mapOf("ollama" to entry)).models.single()
        assertEquals("ollama:qwen3:8b", a.modelId)
        assertTrue(a.enabled)
        assertFalse(registry(TraidProperties.Ollama("http://desk:11434", ""), mapOf("ollama" to entry)).models.single().enabled)
        assertFalse(registry(TraidProperties.Ollama("", "qwen3:8b"), mapOf("ollama" to entry)).models.single().enabled)
    }

    @Test
    fun limitsAndThresholdsAreKeyedByModelId() {
        val r =
            registry(
                TraidProperties.Ollama("http://d", "m"),
                mapOf(
                    "jev" to ModelProps(baseUrl = "http://j", monthlyCallLimit = 10, threshold = BigDecimal("0.7")),
                    "ollama" to ModelProps(type = "ollama", monthlyCallLimit = 5),
                ),
            )
        assertEquals(mapOf("jev" to 10, "ollama:m" to 5), r.limits)
        assertEquals(mapOf("jev" to BigDecimal("0.7")), r.thresholds)
    }

    @Test
    fun fakeModelsAreDeterministicAndSpreadAcrossVerdicts() {
        val fake = FakeDecisionModel("fake")
        val llm = FakeDecisionModel("fake-llm", withReason = true)
        val titles = (1..60).map { "기사 제목 $it" }
        val inputs =
            titles.map {
                com.traid.judgment.command.application.JudgmentInput(
                    it,
                    "s",
                    null,
                    java.time.Instant.EPOCH,
                    "005930",
                    com.traid.judgment.command.application.InputLanguage.KO,
                )
            }
        val answers = inputs.map(fake::judge)
        assertEquals(answers, inputs.map(fake::judge))
        assertEquals(3, answers.map { it.verdict }.toSet().size)
        assertTrue(answers.all { it.probabilities.getValue(it.verdict) in BigDecimal("0.55")..BigDecimal("0.95") })
        assertTrue(answers.any { it.probabilities.getValue(it.verdict) < BigDecimal("0.6") })
        assertTrue(answers.all { it.reason == null })
        assertTrue(inputs.map(llm::judge).all { !it.reason.isNullOrBlank() })
    }
}
