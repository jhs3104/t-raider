package com.traid.judgment.infra

import com.traid.judgment.command.application.DecisionModel
import com.traid.judgment.infra.ollama.OllamaDecisionModel
import com.traid.judgment.infra.systemone.SystemOneDecisionModel
import com.traid.support.config.TraidProperties
import java.math.BigDecimal
import java.time.Duration

/** traid.judgment.models 항목마다 모델을 하나씩 만든다. 한도와 기준값은 모델 ID로 키를 맞춘다. */
class DecisionModelRegistry(
    val models: List<DecisionModel>,
    val limits: Map<String, Int> = emptyMap(),
    val thresholds: Map<String, BigDecimal> = emptyMap(),
) {
    companion object {
        fun from(
            props: TraidProperties,
            systemOneTimeout: Duration = SystemOneDecisionModel.DEFAULT_TIMEOUT,
        ): DecisionModelRegistry {
            val models = mutableListOf<DecisionModel>()
            val limits = linkedMapOf<String, Int>()
            val thresholds = linkedMapOf<String, BigDecimal>()
            for ((key, entry) in props.judgment.models) {
                val model =
                    when (entry.type) {
                        "systemone" -> SystemOneDecisionModel(key, entry.baseUrl, entry.apiKey, systemOneTimeout)
                        "ollama" ->
                            OllamaDecisionModel(
                                entry.baseUrl.ifBlank { props.ollama.baseUrl },
                                props.ollama.model,
                            )
                        else -> throw IllegalArgumentException("unknown model type '${entry.type}' for '$key'")
                    }
                models += model
                limits[model.modelId] = entry.monthlyCallLimit
                entry.threshold?.let { thresholds[model.modelId] = it }
            }
            return DecisionModelRegistry(models, limits, thresholds)
        }
    }
}
