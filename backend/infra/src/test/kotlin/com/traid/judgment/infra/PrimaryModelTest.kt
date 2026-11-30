package com.traid.judgment.infra

import com.traid.judgment.command.application.CallCounterStore
import com.traid.judgment.command.application.DecisionModel
import com.traid.judgment.command.application.JudgmentInput
import com.traid.judgment.command.application.ModelAnswer
import com.traid.judgment.command.domain.vo.ThresholdPolicy
import com.traid.judgment.infra.adapter.DecisionModelRegistry
import com.traid.judgment.infra.persistence.JudgmentJpaRepository
import com.traid.judgment.infra.persistence.JudgmentQueryJpa
import com.traid.support.config.TraidProperties
import com.traid.support.config.TraidProperties.ModelProps
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Clock
import kotlin.test.assertEquals

class PrimaryModelTest {
    private class Stub(
        override val modelId: String,
        override val enabled: Boolean,
    ) : DecisionModel {
        override val promptVersion = "v1"

        override fun judge(input: JudgmentInput): ModelAnswer = error("not called")
    }

    private fun query(
        configured: String,
        registry: DecisionModelRegistry,
    ) = JudgmentQueryJpa(
        mockk<JudgmentJpaRepository>(),
        ThresholdPolicy(BigDecimal("0.6")),
        TraidProperties(judgment = TraidProperties.Judgment(primaryModel = configured)),
        registry,
        mockk<CallCounterStore>(),
        Clock.systemUTC(),
    )

    @Test
    fun disabledPrimaryFallsBackToFirstEnabledInConfigOrder() {
        val registry = DecisionModelRegistry(listOf(Stub("jev", false), Stub("kev", true), Stub("laya", true)))
        assertEquals("kev", query("jev", registry).primaryModelId())
    }

    @Test
    fun enabledPrimaryIsKept() {
        val registry = DecisionModelRegistry(listOf(Stub("jev", true), Stub("kev", true)))
        assertEquals("jev", query("jev", registry).primaryModelId())
        assertEquals("kev", query("kev", registry).primaryModelId())
    }

    @Test
    fun noEnabledModelKeepsConfiguredValue() {
        val registry = DecisionModelRegistry(listOf(Stub("jev", false), Stub("kev", false)))
        assertEquals("jev", query("jev", registry).primaryModelId())
    }

    @Test
    fun ollamaConfigKeyResolvesToItsModelId() {
        val props =
            TraidProperties(
                ollama = TraidProperties.Ollama("http://desk:11434", "qwen3:8b"),
                judgment =
                    TraidProperties.Judgment(
                        models =
                            linkedMapOf(
                                "jev" to ModelProps(baseUrl = ""),
                                "kev" to ModelProps(baseUrl = "http://kev.local"),
                                "ollama" to ModelProps(type = "ollama"),
                            ),
                    ),
            )
        val registry = DecisionModelRegistry.from(props)
        assertEquals("ollama:qwen3:8b", query("ollama", registry).primaryModelId())
        assertEquals("ollama:qwen3:8b", query("ollama:qwen3:8b", registry).primaryModelId())
    }
}
