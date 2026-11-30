package com.traid.judgment.infra.adapter

import com.traid.judgment.command.application.DecisionModel
import com.traid.judgment.infra.client.OllamaDecisionModel
import com.traid.judgment.infra.client.SystemOneDecisionModel
import com.traid.support.config.TraidProperties
import com.traid.support.ollama.LocalLlmGate
import java.math.BigDecimal
import java.time.Duration

class DecisionModelRegistry(
    val models: List<DecisionModel>,
    val limits: Map<String, Int> = emptyMap(),
    val thresholds: Map<String, BigDecimal> = emptyMap(),
    val aliases: Map<String, String> = emptyMap(),
) {
    fun primaryModelId(configured: String): String {
        val id = aliases[configured] ?: configured
        if (models.any { it.modelId == id && it.enabled }) return id
        return models.firstOrNull { it.enabled }?.modelId ?: id
    }

    companion object {
        fun from(
            props: TraidProperties,
            systemOneTimeout: Duration = SystemOneDecisionModel.DEFAULT_TIMEOUT,
            gate: LocalLlmGate = LocalLlmGate(),
        ): DecisionModelRegistry {
            val models = mutableListOf<DecisionModel>()
            val limits = linkedMapOf<String, Int>()
            val thresholds = linkedMapOf<String, BigDecimal>()
            val aliases = linkedMapOf<String, String>()
            for ((key, entry) in props.judgment.models) {
                val model =
                    when (entry.type) {
                        "systemone" -> SystemOneDecisionModel(key, entry.baseUrl, entry.apiKey, systemOneTimeout, entry.model)
                        "ollama" ->
                            OllamaDecisionModel(
                                entry.baseUrl.ifBlank { props.ollama.baseUrl },
                                props.ollama.model,
                                gate = gate,
                            )
                        else -> throw IllegalArgumentException("unknown model type '${entry.type}' for '$key'")
                    }
                models += model
                limits[model.modelId] = entry.monthlyCallLimit
                entry.threshold?.let { thresholds[model.modelId] = it }
                aliases[key] = model.modelId
            }
            return DecisionModelRegistry(models, limits, thresholds, aliases)
        }
    }
}
